package com.concept.music

import com.concept.music.data.kugou.FastModelTypeAdapters
import com.concept.music.data.kugou.mapOfficialRankCategory
import com.concept.music.data.kugou.parseRankVolumeYearGroups
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.LyricLine
import com.concept.music.data.model.LyricWord
import com.concept.music.data.model.RankItem
import com.concept.music.data.model.Song
import com.concept.music.service.CarAvrcpLyricFormatter
import com.concept.music.ui.lyric.LyricMotionEngine
import com.concept.music.ui.lyric.LyricMotionSpec
import com.concept.music.ui.theme.perceptualLuminance
import com.concept.music.ui.theme.wcagContrastRatio
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class Wave1And2OptimizationTest {

    private fun colorChannelMaxDiff(c0: Int, c1: Int): Int {
        val da = abs(((c0 ushr 24) and 0xFF) - ((c1 ushr 24) and 0xFF))
        val dr = abs(((c0 ushr 16) and 0xFF) - ((c1 ushr 16) and 0xFF))
        val dg = abs(((c0 ushr 8) and 0xFF) - ((c1 ushr 8) and 0xFF))
        val db = abs((c0 and 0xFF) - (c1 and 0xFF))
        return maxOf(da, dr, dg, db)
    }

    @Test
    fun `LyricMotionEngine 起止边界连续无50pct硬跳且词间共享短语流光`() {
        val words = listOf(
            LyricWord(1_000L, 400L, "rise "),
            LyricWord(1_400L, 450L, "from "),
            LyricWord(1_850L, 600L, "ashes")
        )
        val lefts = floatArrayOf(0f, 90f, 190f)
        val widths = floatArrayOf(90f, 100f, 120f)
        val glyphs = floatArrayOf(78f, 88f, 120f)
        val spec = LyricMotionSpec.DESKTOP_OVERLAY
        val runs = LyricMotionEngine.computePhraseRuns(words, lefts, widths, glyphs, spec)
        assertEquals("gap=0ms 的连续英文词应合并为同一个 PhraseRun", 1, runs.size)

        val run = runs.first()
        val startC = 0xFFFF9852.toInt()
        val endC = 0xFFFFF2A6.toInt()
        val unplayedC = 0xE8FFFFFF.toInt()
        val fontSizePx = 60f

        // 起点 t=1000ms -> t=1002ms 左缘不应出现旧版 50% 硬跳
        val sweepBefore = LyricMotionEngine.evaluatePhraseSweep(run, words, lefts, widths, glyphs, 1_000L, fontSizePx, spec)
        val sweepJustIn = LyricMotionEngine.evaluatePhraseSweep(run, words, lefts, widths, glyphs, 1_002L, fontSizePx, spec)
        val cBefore = LyricMotionEngine.sampleSweepColorAtX(0f, sweepBefore, startC, endC, unplayedC)
        val cJustIn = LyricMotionEngine.sampleSweepColorAtX(0f, sweepJustIn, startC, endC, unplayedC)
        assertEquals(unplayedC, cBefore)
        assertTrue("起唱 2ms 后左缘色差应极小，实际 diff=${colorChannelMaxDiff(cBefore, cJustIn)}", colorChannelMaxDiff(cBefore, cJustIn) <= 12)

        // 终点 t=end+tail-2ms -> t=end+tail 右缘不应出现旧版 50% 硬切
        val finishMs = run.endTimeMs + run.tailSweepMs
        val sweepNearEnd = LyricMotionEngine.evaluatePhraseSweep(run, words, lefts, widths, glyphs, finishMs - 2L, fontSizePx, spec)
        val sweepAfter = LyricMotionEngine.evaluatePhraseSweep(run, words, lefts, widths, glyphs, finishMs, fontSizePx, spec)
        val cNearEnd = LyricMotionEngine.sampleSweepColorAtX(run.rightPx, sweepNearEnd, startC, endC, unplayedC)
        val cAfter = LyricMotionEngine.sampleSweepColorAtX(run.rightPx, sweepAfter, startC, endC, unplayedC)
        assertEquals(startC, cAfter)
        assertTrue("尾翼推出结束前 2ms 右缘色差应极小，实际 diff=${colorChannelMaxDiff(cNearEnd, cAfter)}", colorChannelMaxDiff(cNearEnd, cAfter) <= 16)
    }

    @Test
    fun `LyricMotionEngine 桌面歌词上抬克制且长音700ms邻域连续无硬切`() {
        val density = 3f
        val fontSizePx = 20f * density
        val spec = LyricMotionSpec.DESKTOP_OVERLAY
        val wShort = LyricWord(1_000L, 699L, "ashes")
        val wLong = LyricWord(1_000L, 701L, "ashes")

        val kShort = LyricMotionEngine.evaluateWordKinetic(wShort, 1_350L, fontSizePx, density, spec)
        val kLong = LyricMotionEngine.evaluateWordKinetic(wLong, 1_350L, fontSizePx, density, spec)
        assertTrue("桌面歌词上抬应与播放页统一并保持克制（<=${spec.maxLiftDp}dp），实际=${-kShort.liftOffsetYPx / density}dp", -kShort.liftOffsetYPx <= spec.maxLiftDp * density + 0.01f)
        assertTrue("桌面歌词 20sp 上抬应约 1.1dp（远小于旧版 2.4dp）", -kShort.liftOffsetYPx / density < 1.3f)
        assertTrue("699ms 与 701ms 辉光 alpha 应平滑连续无硬切", abs(kShort.glowAlpha - kLong.glowAlpha) < 0.02f)

        // 逐字辉光必须仅在唱诵过程中亮起，唱完瞬间 (posMs >= wEnd) 严格归零，绝不延迟附加在已唱完的旧词上
        val wFast = LyricWord(1_000L, 140L, "to")
        val kFastMid = LyricMotionEngine.evaluateWordKinetic(wFast, 1_060L, fontSizePx, density, spec)
        val kFastAtEnd = LyricMotionEngine.evaluateWordKinetic(wFast, 1_140L, fontSizePx, density, spec)
        val kFastAfter = LyricMotionEngine.evaluateWordKinetic(wFast, 1_200L, fontSizePx, density, spec)
        assertTrue("短词逐字过程中应平滑点亮辉光，实际=${kFastMid.glowAlpha}", kFastMid.glowAlpha > 0.15f)
        assertEquals("逐字结束瞬间辉光必须精确归零，禁止结束后附加拖尾", 0f, kFastAtEnd.glowAlpha, 0.0001f)
        assertEquals("逐字结束后辉光必须保持为 0", 0f, kFastAfter.glowAlpha, 0.0001f)

        val kShortAtEnd = LyricMotionEngine.evaluateWordKinetic(wShort, 1_000L + 699L, fontSizePx, density, spec)
        assertEquals("中长词唱完瞬间辉光亦必须收敛为 0", 0f, kShortAtEnd.glowAlpha, 0.0001f)

        // 词尾释放窗口内上抬平滑回落至 0
        val kTail = LyricMotionEngine.evaluateWordKinetic(wShort, 1_000L + 699L + spec.releaseTailAfterEndMs, fontSizePx, density, spec)
        assertEquals(0f, kTail.liftOffsetYPx, 0.001f)
        assertEquals(0f, kTail.glowAlpha, 0.001f)
    }

    @Test
    fun `LyricMotionEngine 英文音节团簇与中文避头标点原子分组`() {
        val words = listOf(
            LyricWord(0L, 100L, "re"),
            LyricWord(100L, 100L, "mem"),
            LyricWord(200L, 100L, "ber "),
            LyricWord(300L, 100L, "你"),
            LyricWord(400L, 100L, "，"),
            LyricWord(500L, 100L, "我")
        )
        val clusters = LyricMotionEngine.groupWordsIntoAtomicClusters(words)
        assertEquals(3, clusters.size)
        assertEquals(0..2, clusters[0].startWordIndex..clusters[0].endWordIndexInclusive)
        assertEquals(3..4, clusters[1].startWordIndex..clusters[1].endWordIndexInclusive)
        assertEquals(5..5, clusters[2].startWordIndex..clusters[2].endWordIndexInclusive)
    }

    @Test
    fun `锁屏歌词严格间奏区间无末150ms闪回且KRC超长句智能分段`() {
        val song = Song(id = "s_close", title = "Close", artist = "Conro")
        val longWords = listOf(
            LyricWord(10_000L, 400L, "When "),
            LyricWord(10_400L, 300L, "I "),
            LyricWord(10_700L, 400L, "was "),
            LyricWord(11_100L, 700L, "tumbling "),
            LyricWord(11_800L, 500L, "into "),
            LyricWord(12_300L, 400L, "the "),
            LyricWord(12_700L, 800L, "dark")
        )
        val lyric = LyricData(
            isKrc = true,
            lines = listOf(
                LyricLine(10_000L, 3_500L, "When I was tumbling into the dark", words = longWords),
                LyricLine(20_000L, 2_500L, "In the dark", words = listOf(LyricWord(20_000L, 2_500L, "In the dark")))
            )
        )
        // 超长句分段：前半句与后半句按真实 KRC 时间戳切分且不断词
        val segs = CarAvrcpLyricFormatter.computeNotificationLyricSegments(lyric.lines.first())
        assertEquals("33 字符 / 3.5s 的 KRC 长句应拆为 2 段", 2, segs.size)
        assertEquals("When I was tumbling", segs[0].second)
        assertEquals("into the dark", segs[1].second)
        assertEquals(11_800L, CarAvrcpLyricFormatter.findNextNotificationSegmentStartMs(lyric.lines.first(), 10_500L))

        // 间奏末尾 -100ms（19_900ms）：严禁闪回旧歌词，必须保持原歌名
        val nearNextSnap = CarAvrcpLyricFormatter.formatNotificationCardSnapshot(song, lyric, 19_900L, isPlaying = true)
        assertEquals("Close", nearNextSnap.notificationTitle)
        assertEquals("Conro", nearNextSnap.notificationArtist)
    }

    @Test
    fun `官方5大classify映射与按年嵌套rank_vol解析及kmr无x_router回归校验`() {
        assertEquals("曲风流派", mapOfficialRankCategory(5, "ACG新歌榜"))
        assertEquals("特色热榜", mapOfficialRankCategory(3, "80后热歌榜"))
        assertEquals("全球权威", mapOfficialRankCategory(4, "小语种热歌榜"))
        assertEquals("地区语种", mapOfficialRankCategory(2, "JOOX香港热歌榜"))
        assertEquals("官方热榜", mapOfficialRankCategory(1, "在听热度榜"))

        val nestedJson = JsonParser.parseString(
            """{"status":1,"data":{"info":[{"year":"2026","vols":[{"volid":99123,"volname":"第342期","date":"2026-12-08"}]},{"year":"2025","vols":[{"volid":88001,"volname":"第1期"}]}]}}"""
        ).asJsonObject
        val nestedGroups = parseRankVolumeYearGroups(nestedJson)
        assertEquals(2, nestedGroups.size)
        assertEquals("2026", nestedGroups[0].year)
        assertEquals(99123, nestedGroups[0].volumes[0].volId)

        val flatJson = JsonParser.parseString(
            """{"status":1,"data":{"info":[{"volid":77777,"volname":"第10期"}]}}"""
        ).asJsonObject
        assertEquals(77777, parseRankVolumeYearGroups(flatJson).first().volumes.first().volId)

        // FastModelTypeAdapters.rankItemAdapter 扩展字段往返一致
        val fastGson = GsonBuilder().registerTypeAdapter(RankItem::class.java, FastModelTypeAdapters.rankItemAdapter).create()
        val bareGson = Gson()
        val extended = RankItem(
            rankId = 119413,
            rankName = "在听热度榜",
            coverUrl = "https://imge.kugou.com/c.jpg",
            updateFrequency = "实时更新",
            topSongsPreview = listOf("A - B"),
            rankType = 1,
            category = "官方热榜",
            totalSongs = 100,
            apiRankType = 1,
            intro = "按实时在听人数排序",
            isVol = true,
            latestVolId = 99123,
            publishDate = "2026-12-08",
            isCityRank = true,
            playTimes = 123456789L
        )
        assertEquals(extended, fastGson.fromJson(fastGson.toJson(extended), RankItem::class.java))
        assertEquals(extended, fastGson.fromJson(bareGson.toJson(extended), RankItem::class.java))

        // 确保 /openapi/kmr/v2/rank/audio 不再错误传递 x-router: openapi.kugou.com
        val root = generateSequence(File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
            .first { File(it, "app/src/main/java/com/concept/music/data/kugou/MusicRepoDiscoverAndRankApi.kt").exists() }
        val apiCode = File(root, "app/src/main/java/com/concept/music/data/kugou/MusicRepoDiscoverAndRankApi.kt").readModuleSourceText(Charsets.UTF_8)
        val rankAudioIdx = apiCode.indexOf("\"/openapi/kmr/v2/rank/audio\"")
        assertTrue(rankAudioIdx > 0)
        val rankAudioBlock = apiCode.substring(rankAudioIdx, (rankAudioIdx + 700).coerceAtMost(apiCode.length))
        assertFalse(
            "/openapi/kmr/v2/rank/audio 严禁传 x-router: openapi.kugou.com（否则网关必返 502）",
            rankAudioBlock.contains("\"x-router\" to \"openapi.kugou.com\"")
        )
    }

    @Test
    fun wave3_lyricSettings2x2AndZeroFlymeSuperLyricResidual() {
        assertTrue(com.concept.music.service.ExternalLyricEcosystemBridge.isNotificationLiveLyricEnabled)
        val root = generateSequence(File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
            .first { File(it, "app/src/main/java/com/concept/music/ui/components/LyricSettingsSheet.kt").exists() }
        val sheetSrc = File(root, "app/src/main/java/com/concept/music/ui/components/LyricSettingsSheet.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(sheetSrc.contains("\"逐字流光\""))
        assertTrue(sheetSrc.contains("\"实时歌词\""))
        assertTrue(sheetSrc.contains("\"阶梯景深虚化\""))
        assertTrue(sheetSrc.contains("\"播放页屏幕常亮\""))
        assertFalse("Flyme 状态栏歌词必须彻底删除", sheetSrc.contains("Flyme"))
        assertFalse("SuperLyric 推送必须彻底删除", sheetSrc.contains("SuperLyric"))

        val bridgeSrc = File(root, "app/src/main/java/com/concept/music/service/ExternalLyricEcosystemBridge.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse(bridgeSrc.contains("publishFlymeTickerLyric"))
        assertFalse(bridgeSrc.contains("publishSuperLyricTrack"))
        assertFalse(bridgeSrc.contains("isMeizuOrFlymeRom"))

        val serviceSrc = File(root, "app/src/main/java/com/concept/music/service/PlaybackService.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse(serviceSrc.contains("syncExternalLyricEcosystem"))
        assertFalse(serviceSrc.contains("clearFlymeTickerLyric"))
        assertFalse(serviceSrc.contains("clearSuperLyric"))
        assertTrue(serviceSrc.contains("ExternalLyricEcosystemBridge.isNotificationLiveLyricEnabled"))
    }

    @Test
    fun wave3_multiSelectDocksUseLocalBackdropPreventSelfRecursion() {
        val root = generateSequence(File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
            .first { File(it, "app/src/main/java/com/concept/music/ui/theme/ColorOsFrostedGlass.kt").exists() }
        val files = listOf(
            "app/src/main/java/com/concept/music/ui/library/PlaylistDetailScreen.kt",
            "app/src/main/java/com/concept/music/ui/library/AlbumDetailScreen.kt",
            "app/src/main/java/com/concept/music/ui/library/LocalMusicTabContent.kt",
            "app/src/main/java/com/concept/music/ui/library/CloudDiskComponents.kt",
            "app/src/main/java/com/concept/music/ui/library/CloudDiskScreen.kt"
        )
        files.forEach { rel ->
            val src = File(root, rel).readModuleSourceText(Charsets.UTF_8)
            assertTrue("$rel 必须使用局部 rememberConceptBackdropState()", src.contains("rememberConceptBackdropState()"))
            assertFalse("$rel 严禁引用全局 LocalConceptBackdropState 以防自递归", src.contains("LocalConceptBackdropState"))
        }
    }

    @Test
    fun discoverCuration_tabsSongRankingAndLiveSchemaParsersContract() {
        val tabs = com.concept.music.data.model.DiscoverCurationTab.entries
        assertEquals(2, tabs.size)
        assertEquals(listOf("精选", "场景"), tabs.map { it.label })
        assertEquals(com.concept.music.data.model.DiscoverCurationTab.PLAYLISTS, com.concept.music.data.model.DiscoverCurationTab.fromKey("playlists"))
        assertEquals(com.concept.music.data.model.DiscoverCurationTab.SCENES, com.concept.music.data.model.DiscoverCurationTab.fromKey("SCENES"))
        assertEquals(com.concept.music.data.model.DiscoverCurationTab.PLAYLISTS, com.concept.music.data.model.DiscoverCurationTab.fromKey("unknown"))

        // 1. 单曲成绩单免登录概要解析（同时覆盖真实酷狗官方 schema 与兼容 mock schema，供歌曲详情页使用）
        val raw = com.google.gson.JsonParser.parseString(
            """{"status":1,"data":{"rank_count":5,"list":[{"rank_name":"酷狗TOP500","rank":12},{"rank_name":"飙升榜","rank":3}]}}"""
        ).asJsonObject
        val summary = com.concept.music.data.kugou.parseSongRankingSummary(raw)
        assertTrue(summary.hasRanking)
        assertEquals(3, summary.bestRank)
        assertEquals("飙升榜", summary.topRankName)
        assertEquals(5, summary.rankCount)
        assertTrue(summary.badges.any { it.contains("TOP500") })

        val officialRaw = com.google.gson.JsonParser.parseString(
            """{"status":1,"data":{"album_audio_id":32100650,"platform_num":3,"platform_total":17,"title1":"已上榜 3/17","info":[{"platform":1,"platform_name":"酷狗音乐","last_time":"2026-12-08","ranking_num":12,"ranking_times":6548}]}}"""
        ).asJsonObject
        val officialSummary = com.concept.music.data.kugou.parseSongRankingSummary(officialRaw)
        assertTrue(officialSummary.hasRanking)
        assertTrue(officialSummary.headline.contains("已上榜 3/17"))
        assertEquals(6548, officialSummary.rankCount)
        assertTrue(officialSummary.badges.any { it.contains("酷狗音乐") && it.contains("12榜") })

        // 2. playlist_tags JsonArray data + son[]
        val tagsJson = JsonParser.parseString(
            """{"status":1,"data":[{"tag_id":"5","tag_name":"场景","son":[{"tag_id":"587","tag_name":"学习"},{"tag_id":"588","tag_name":"助眠"}]}]}"""
        ).asJsonObject
        val tags = com.concept.music.data.kugou.parsePlaylistTagsFromJson(tagsJson)
        assertTrue(tags.size >= 4)
        assertTrue(tags.any { it.id == 587 && it.name == "学习" && it.category == "场景" })

        // 3. playlist item 规范全局 ID 与播放量解析
        val plJson = JsonParser.parseString(
            """{"global_collection_id":"collection_3_100_200_0","specialname":"深夜漫游歌单","imgurl":"http://imge.kugou.com/{size}/p.jpg","playcount":128500,"songcount":32,"nickname":"官方精选"}"""
        ).asJsonObject
        val parsedPl = com.concept.music.data.kugou.parsePlaylistItemFromJson(plJson)
        assertNotNull(parsedPl)
        assertEquals("collection_3_100_200_0", parsedPl!!.id)
        assertEquals("深夜漫游歌单", parsedPl.name)
        assertEquals(128500L, parsedPl.playCount)
        assertEquals(32, parsedPl.trackCount)
        assertTrue(parsedPl.coverUrl.startsWith("https://"))

        // 4. rank_vol 真实日期字段 volname2 / voltime
        val volJson = JsonParser.parseString(
            """{"status":1,"data":{"info":[{"year":2026,"vols":[{"volid":999,"volname":"342期","volname2":"12月8日","voltime":"2026-12-08 08:30:01"}]}]}}"""
        ).asJsonObject
        assertEquals("12月8日", parseRankVolumeYearGroups(volJson)[0].volumes[0].dateText)

        // 5. 榜单广场彻底移除不留痕迹，「灵感歌单」位于发现页电台模块正下方
        val root = generateSequence(File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
            .first { File(it, "app/src/main/java/com/concept/music/ui/home/HomeScreen.kt").exists() }
        assertFalse("RankPlazaScreen.kt 应已彻底删除", File(root, "app/src/main/java/com/concept/music/ui/home/RankPlazaScreen.kt").exists())
        assertFalse("ExtendedRankModels.kt 应已清理", File(root, "app/src/main/java/com/concept/music/data/model/ExtendedRankModels.kt").exists())
        assertFalse("MusicRepoExtendedRankApi.kt 应已清理", File(root, "app/src/main/java/com/concept/music/data/kugou/MusicRepoExtendedRankApi.kt").exists())

        val homeSrc = File(root, "app/src/main/java/com/concept/music/ui/home/HomeScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("发现页严禁残留榜单广场入口", homeSrc.contains("榜单广场") || homeSrc.contains("onOpenRankPlaza"))
        val fmIdx = homeSrc.indexOf("discover_fm_channels")
        val curationIdx = homeSrc.indexOf("discoverCurationSectionItems(")
        assertTrue("发现页应保留精选场景电台并在其下方挂载灵感歌单模块", fmIdx > 0 && curationIdx > fmIdx)

        val scaffoldSrc = File(root, "app/src/main/java/com/concept/music/ui/navigation/MainAppScaffold.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("主导航图严禁残留 rank_plaza 路由与 RankPlazaScreen 引用", scaffoldSrc.contains("rank_plaza") || scaffoldSrc.contains("RankPlazaScreen"))

        val rankDetailSrc = File(root, "app/src/main/java/com/concept/music/ui/home/RankAndNewSongScreens.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("巅峰榜单详情页严禁残留榜单广场入口", rankDetailSrc.contains("榜单广场") || rankDetailSrc.contains("onOpenRankPlaza"))
        assertTrue("巅峰榜单详情页顶栏应保留全部榜单入口", rankDetailSrc.contains("text = \"全部榜单\""))
    }

    @Test
    fun optimizationWave_iconsFrostedFloatingButtonsAndStandaloneInspirationContract() {
        val root = generateSequence(File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
            .first { File(it, "app/src/main/java/com/concept/music/ui/components/RefinedFeatureIcons.kt").exists() }

        // 1. 心流舱图标统一接入 RefinedShortcutBadge(FOCUS_POD)，发现页「全部榜单」改为纯 UI 图标
        val refinedIconsSrc = File(root, "app/src/main/java/com/concept/music/ui/components/RefinedFeatureIcons.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(refinedIconsSrc.contains("FOCUS_POD"))
        assertTrue(refinedIconsSrc.contains("fun BreezeAllChartsIcon("))
        assertTrue(refinedIconsSrc.contains("fun AllChartsEntryIconButton("))

        val libSrc = File(root, "app/src/main/java/com/concept/music/ui/library/LibraryScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("我的页心流舱应统一使用 RefinedShortcutBadge(FOCUS_POD)", libSrc.contains("LibraryShortcutGlyph.FOCUS_POD"))
        assertFalse("我的页心流舱不应再残留旧版单薄 SelfImprovement 图标", libSrc.contains("Icons.Rounded.SelfImprovement"))

        val focusSheetSrc = File(root, "app/src/main/java/com/concept/music/ui/components/FocusPodBottomSheet.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("心流舱抽屉标题图标应统一使用 RefinedShortcutBadge(FOCUS_POD)", focusSheetSrc.contains("LibraryShortcutGlyph.FOCUS_POD"))
        assertFalse("心流舱抽屉不应再残留旧版单薄 SelfImprovement 图标", focusSheetSrc.contains("Icons.Rounded.SelfImprovement"))

        val homeSrc = File(root, "app/src/main/java/com/concept/music/ui/home/HomeScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("发现页巅峰排行榜应使用纯 UI 图标按钮 AllChartsEntryIconButton", homeSrc.contains("AllChartsEntryIconButton("))
        assertFalse("发现页不应再以文字展示「全部榜单」", homeSrc.contains("text = \"全部榜单\""))

        // 2. 定位与返回顶部悬浮按钮统一升级为实时磨砂玻璃，各宿主页面均挂载局部 backdrop 严防自递归
        val floatingBtnSrc = File(root, "app/src/main/java/com/concept/music/ui/components/FloatingScrollToTopButton.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "FloatingScrollToTopButton 与 FloatingLocateCurrentSongButton 均应接入 colorOsFrostedGlass",
            floatingBtnSrc.split("colorOsFrostedGlass(").size >= 3
        )
        listOf(
            "app/src/main/java/com/concept/music/ui/home/HomeScreen.kt",
            "app/src/main/java/com/concept/music/ui/home/DailyRecommendScreen.kt",
            "app/src/main/java/com/concept/music/ui/home/RankAndNewSongScreens.kt",
            "app/src/main/java/com/concept/music/ui/home/NewSongExpressScreen.kt",
            "app/src/main/java/com/concept/music/ui/home/RadioScreen.kt",
            "app/src/main/java/com/concept/music/ui/home/InspirationPlaylistScreen.kt",
            "app/src/main/java/com/concept/music/ui/library/PlaylistDetailScreen.kt",
            "app/src/main/java/com/concept/music/ui/library/AlbumDetailScreen.kt",
            "app/src/main/java/com/concept/music/ui/library/ArtistDetailScreen.kt",
            "app/src/main/java/com/concept/music/ui/search/SearchScreen.kt"
        ).forEach { rel ->
            val src = File(root, rel).readModuleSourceText(Charsets.UTF_8)
            assertTrue("$rel 应挂载局部 rememberConceptBackdropState()", src.contains("rememberConceptBackdropState()"))
            assertTrue("$rel 应挂载 conceptBackdropSource(", src.contains("conceptBackdropSource("))
            assertFalse("$rel 严禁引用全局 LocalConceptBackdropState 以防自递归", src.contains("LocalConceptBackdropState"))
        }

        // 3. 灵感歌单独立页路由与按时段场景排序验证
        val scaffoldSrc = File(root, "app/src/main/java/com/concept/music/ui/navigation/MainAppScaffold.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(scaffoldSrc.contains("inspiration_playlists?tab={tab}&sceneId={sceneId}"))
        assertTrue(scaffoldSrc.contains("currentRoute.startsWith(\"inspiration_playlists\")"))

        val sampleScenes = listOf(
            com.concept.music.data.model.SceneCategoryItem(id = "s1", name = "运动", subtitle = "燃脂节奏"),
            com.concept.music.data.model.SceneCategoryItem(id = "s2", name = "学习", subtitle = "专注高效"),
            com.concept.music.data.model.SceneCategoryItem(id = "s3", name = "助眠", subtitle = "深夜轻缓"),
            com.concept.music.data.model.SceneCategoryItem(id = "s4", name = "通勤", subtitle = "早安伴行")
        )
        assertEquals("s4", com.concept.music.ui.home.sortSceneCategoriesForTimeOfDay(sampleScenes, hour = 8).first().id)
        assertEquals("s2", com.concept.music.ui.home.sortSceneCategoriesForTimeOfDay(sampleScenes, hour = 14).first().id)
        assertEquals("s1", com.concept.music.ui.home.sortSceneCategoriesForTimeOfDay(sampleScenes, hour = 19).first().id)
        assertEquals("s3", com.concept.music.ui.home.sortSceneCategoriesForTimeOfDay(sampleScenes, hour = 23).first().id)
    }

    @Test
    fun immersiveFadeCover_adaptiveContrastAndBgExclusion() {
        // 模拟 Rooftop 风格封面：上缘柔粉紫（深底白字）+ 下缘晴空蓝（浅底深墨字）+ 玫粉封面动态主色
        val rooftopInk = com.concept.music.ui.components.resolveImmersiveInkPalette(
            topColor = androidx.compose.ui.graphics.Color(0xFFBE6F9A),
            bottomColor = androidx.compose.ui.graphics.Color(0xFFA6BFE4),
            bottomDeepColor = androidx.compose.ui.graphics.Color(0xFF9ED5F0),
            accentPrimary = androidx.compose.ui.graphics.Color(0xFFE03A9D),
            accentSecondary = androidx.compose.ui.graphics.Color(0xFF42A5F5)
        )
        assertFalse("柔粉紫顶栏应使用白色前景", rooftopInk.useDarkTopInk)
        assertTrue("晴空蓝底区应使用深色前景", rooftopInk.useDarkBottomInk)
        assertTrue(
            "浅底动态取色主色应满足 WCAG AA >= 4.5:1 对比度",
            rooftopInk.bottomAccentPrimary.wcagContrastRatio(rooftopInk.bottomColorRef) >= 4.5f
        )
        assertTrue(
            "浅底动态取色渐变播放键内部图标应高对比清晰",
            rooftopInk.playButtonIconTint.wcagContrastRatio(rooftopInk.playButtonPrimary) >= 4.5f
        )

        // 模拟深海夜色封面：上下均使用白色前景 + 清亮封面动态主色
        val nightInk = com.concept.music.ui.components.resolveImmersiveInkPalette(
            topColor = androidx.compose.ui.graphics.Color(0xFF1F2F45),
            bottomColor = androidx.compose.ui.graphics.Color(0xFF162231),
            bottomDeepColor = androidx.compose.ui.graphics.Color(0xFF0E1824),
            accentPrimary = androidx.compose.ui.graphics.Color(0xFF3898FF),
            accentSecondary = androidx.compose.ui.graphics.Color(0xFF00E5FF)
        )
        assertFalse(nightInk.useDarkTopInk)
        assertFalse(nightInk.useDarkBottomInk)
        assertTrue(
            "深底动态取色主色应满足 WCAG AA >= 4.5:1 对比度",
            nightInk.bottomAccentPrimary.wcagContrastRatio(nightInk.bottomColorRef) >= 4.5f
        )

        // 像素取色提取上下边缘融色
        val pixels = IntArray(16 * 16) { idx ->
            val y = idx / 16
            if (y < 4) 0xFFBE6F9A.toInt() else 0xFF9ED5F0.toInt()
        }
        val palette = com.concept.music.ui.components.extractCoverMeshColorsFromPixels(pixels, 16, 16)
        assertTrue(palette != null)
        assertTrue(palette!!.immersiveBottomColor.blue > palette.immersiveBottomColor.red)
        assertTrue(palette.immersiveTopColor.red > palette.immersiveTopColor.green)

        // 确认持久化恢复使用 valueOf 支持 IMMERSIVE，且更多抽屉/设置页存在背景动效互斥隐藏逻辑
        val root = generateSequence(File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
            .first { File(it, "app/src/main/java/com/concept/music/ui/components/PlayerMoreControlSheet.kt").exists() }
        val extSrc = File(root, "app/src/main/java/com/concept/music/ui/viewmodel/MusicPlayerQueueAndHistoryExt.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(extSrc.contains("CoverStyle.valueOf(raw)"))
        val moreSrc = File(root, "app/src/main/java/com/concept/music/ui/components/PlayerMoreControlSheet.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(moreSrc.contains("coverStyle != CoverStyle.IMMERSIVE"))
        val settingsSrc = File(root, "app/src/main/java/com/concept/music/ui/settings/SettingsScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(settingsSrc.contains("coverStyle != CoverStyle.IMMERSIVE"))

        // 确认沉浸渐变样式回归微风原创图标与动态取色体系、封面下移居中且彻底删除顶部双页指示点
        val immSrc = File(root, "app/src/main/java/com/concept/music/ui/components/ImmersiveFadeCoverStage.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("顶栏不得再出现酷狗双页指示点", immSrc.contains("双页指示"))
        assertFalse("顶栏不得再使用原生 MoreVert 替代微风手绘三点", immSrc.contains("Icons.Rounded.MoreVert"))
        assertFalse("封面不得再贴顶 Alignment.TopCenter 渲染", immSrc.contains(".align(Alignment.TopCenter)"))
        assertTrue("封面必须按屏幕比例下移居中定位", immSrc.contains(".offset(y = artTop)"))
        assertTrue("必须接入微风手绘横屏图标", immSrc.contains("PlumpLandscapeModeCanvasIcon("))
        assertTrue("必须接入微风手绘桌词图标", immSrc.contains("PlumpDesktopLyricCanvasIcon("))
        assertTrue("必须接入微风手绘音效波纹图标", immSrc.contains("PlumpAudioWaveCanvasIcon("))
        assertTrue("必须接入微风手绘加歌单图标", immSrc.contains("PlumpPlaylistAddCanvasIcon("))
        assertTrue("必须接入微风手绘歌词海报图标", immSrc.contains("PlumpPosterSparkleCanvasIcon("))
        assertTrue("必须接入微风手绘更多三点图标", immSrc.contains("PlumpMoreDotsCanvasIcon("))
        assertTrue("必须接入微风自然光学彗星拖尾进度条", immSrc.contains("CometTailProgressBar("))
        assertTrue("居中播放键必须恢复微风动态封面渐变与呼吸光环（softCircleFill = null）", immSrc.contains("softCircleFill = null"))
    }

    @Test
    fun polish_frostedGlassDesktopMotionAndHeartCommandExtrasRegression() {
        val root = generateSequence(File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
            .first { File(it, "app/src/main/java/com/concept/music/ui/theme/ColorOsFrostedGlass.kt").exists() }

        // 1. 磨砂玻璃：严禁 Rec.709 蓝色系数 0.7220 错写、严禁 AGSL 1.0 不存在的 cbrt()、必须含正确 0.0722 与 OKLab + 先模糊后提饱和
        val glassSrc = File(root, "app/src/main/java/com/concept/music/ui/theme/ColorOsFrostedGlass.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("AGSL 严禁再出现 Rec.709 蓝色系数错写 0.7220", glassSrc.contains("0.7220"))
        assertFalse("AGSL 1.0 不支持内置 cbrt()，必须使用 pow(max(x, 0.0), 1/3)", glassSrc.contains("cbrt("))
        assertTrue("AGSL 必须使用精确 Rec.709 (0.2126, 0.7152, 0.0722)", glassSrc.contains("0.2126, 0.7152, 0.0722"))
        assertTrue("API 31-32 必须先 blur 再 saturation", glassSrc.contains("createChainEffect(satEffect, blurEffect)"))

        // 2. 桌面歌词动效 100% 统一为独立歌词页参数 + 硬件加速不丢失 + 贝塞尔曲线端点严格连续
        assertEquals(LyricMotionSpec.DEDICATED_PAGE, LyricMotionSpec.DESKTOP_OVERLAY)
        assertEquals(0f, LyricMotionEngine.cubicBezierSmoothScroll(0f), 1e-4f)
        assertEquals(1f, LyricMotionEngine.cubicBezierSmoothScroll(1f), 1e-4f)
        assertTrue(LyricMotionEngine.cubicBezierSmoothScroll(0.5f) > 0.80f)
        val bridgeSrc = File(root, "app/src/main/java/com/concept/music/service/SystemLyricBridge.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "applyOverlayLockFlags 必须保留 FLAG_HARDWARE_ACCELERATED 防止辉光 Pass 1 消失",
            bridgeSrc.substringAfter("private fun applyOverlayLockFlags()").contains("FLAG_HARDWARE_ACCELERATED")
        )

        // 3. ColorOS / Media3 兼容心形语义图标 extras 与槽位预留常量锁定
        assertEquals(59517, com.concept.music.service.PlaybackService.MEDIA3_ICON_HEART_UNFILLED)
        assertEquals(1042557, com.concept.music.service.PlaybackService.MEDIA3_ICON_HEART_FILLED)
        val psSrc = File(root, "app/src/main/java/com/concept/music/service/PlaybackService.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(psSrc.contains("androidx.media3.session.EXTRAS_KEY_COMMAND_BUTTON_ICON_COMPAT"))
        assertTrue(psSrc.contains("ALWAYS_RESERVE_SPACE_FOR.ACTION_SKIP_TO_PREVIOUS"))
        assertTrue(psSrc.contains("ALWAYS_RESERVE_SPACE_FOR.ACTION_SKIP_TO_NEXT"))
    }

    @Test
    fun desktopLyricGlowMatchesDedicatedPage_strictSingleWordNoPostGlowAndShaderShadowIsolation() {
        val spec = LyricMotionSpec.DESKTOP_OVERLAY
        assertEquals("桌面歌词与独立歌词页必须 100% 共用同一套 LyricMotionSpec", LyricMotionSpec.DEDICATED_PAGE, spec)

        val density = 3f
        val fontSizePx = 20f * density
        val sentenceWords = listOf(
            LyricWord(1_000L, 380L, "Brick "),
            LyricWord(1_380L, 260L, "by "),
            LyricWord(1_640L, 420L, "brick "),
            LyricWord(2_060L, 320L, "you "),
            LyricWord(2_380L, 460L, "build "),
            LyricWord(2_840L, 300L, "your "),
            LyricWord(3_140L, 620L, "walls")
        )

        // 1. 全句逐毫秒（每 10ms）采样，包括尾翼扫光窗口 (3760..3960ms)：
        //    任意时刻最多仅 1 个当前唱诵单词发光，所有已唱完词与未唱词辉光严格为 0
        for (posMs in 950L..4_000L step 10L) {
            var glowingCount = 0
            for (word in sentenceWords) {
                val k = LyricMotionEngine.evaluateWordKinetic(word, posMs, fontSizePx, density, spec)
                val wEnd = word.startTimeMs + word.durationMs
                if (posMs <= word.startTimeMs || posMs >= wEnd) {
                    assertEquals(
                        "非唱诵区间词 '${word.text}' 在 posMs=$posMs 严禁残留光晕",
                        0f,
                        k.glowAlpha,
                        0.0001f
                    )
                }
                if (k.glowAlpha > 0f) glowingCount++
            }
            assertTrue("posMs=$posMs 时同时发光单词数不得超过 1，实际=$glowingCount", glowingCount <= 1)
        }

        // 2. 单词长句（如 "Anymore"）在唱完进入 phraseTailSweepMs 期间辉光必须严格归 0，绝不唱完复燃
        val singleWord = LyricWord(10_000L, 1_400L, "Anymore")
        val kMid = LyricMotionEngine.evaluateWordKinetic(singleWord, 10_700L, fontSizePx, density, spec)
        val kLateFade = LyricMotionEngine.evaluateWordKinetic(singleWord, 11_360L, fontSizePx, density, spec)
        val kDoneTail = LyricMotionEngine.evaluateWordKinetic(singleWord, 11_420L, fontSizePx, density, spec)
        assertTrue("长音唱诵中段应柔和发光", kMid.glowAlpha > 0.45f)
        assertTrue("唱完前尾段应平滑衰减至极低值", kLateFade.glowAlpha in 0.001f..(kMid.glowAlpha * 0.35f))
        assertEquals("唱完瞬间及尾翼扫光期内辉光必须精确归零", 0f, kDoneTail.glowAlpha, 0.0001f)

        // 3. 桌面可读性暗影在活跃词发光时平滑让渡、唱完回归完整暗影且透明度严格 < 1f
        val fullShadowA = LyricMotionEngine.computeDesktopReadabilityShadowAlpha(0f, 1f, spec)
        val midShadowA = LyricMotionEngine.computeDesktopReadabilityShadowAlpha(spec.shortGlowMaxAlpha * 0.5f, 1f, spec)
        val peakShadowA = LyricMotionEngine.computeDesktopReadabilityShadowAlpha(spec.shortGlowMaxAlpha, 1f, spec)
        assertEquals(LyricMotionEngine.DESKTOP_SHADOW_MAX_ALPHA, fullShadowA, 0.0001f)
        assertTrue("暗影随辉光上升必须严格单调让渡: full=$fullShadowA mid=$midShadowA peak=$peakShadowA", fullShadowA > midShadowA && midShadowA > peakShadowA)
        assertTrue("满辉光时保留 28% 保底可读性暗影以配合微描边防白底消失且不吞噬光晕", peakShadowA in 0.22f..0.34f)
        assertEquals(0f, LyricMotionEngine.computeDesktopReadabilityShadowAlpha(0f, 0f, spec), 0.0001f)

        // 4. 结构性源码回归守卫：全端共用 drawKaraokePhraseRun 且彻底禁止 Shader 与 ShadowLayer 共存于同一 Paint
        val root = generateSequence(File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
            .first { File(it, "app/src/main/java/com/concept/music/ui/lyric/LyricMotionEngine.kt").exists() }
        val engineSrc = File(root, "app/src/main/java/com/concept/music/ui/lyric/LyricMotionEngine.kt").readModuleSourceText(Charsets.UTF_8)
        val drawRunBlock = engineSrc.substringAfter("internal fun drawKaraokePhraseRun(").substringBefore("fun sampleSweepColorAtX(")
        assertTrue("drawKaraokePhraseRun 必须显式清空 textPaint 阴影层", drawRunBlock.contains("textPaint.clearShadowLayer()"))
        assertFalse("drawKaraokePhraseRun 严禁对携带 Shader 的 textPaint 调用 setShadowLayer", drawRunBlock.contains("textPaint.setShadowLayer("))

        val nativeDesktopSrc = File(root, "app/src/main/java/com/concept/music/service/NativeDesktopLyricView.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("NativeDesktopLyricView 必须复用 LyricMotionEngine.drawKaraokePhraseRun", nativeDesktopSrc.contains("LyricMotionEngine.drawKaraokePhraseRun("))
        val dotsBlock = nativeDesktopSrc.substringAfter("private fun drawInterludeBreathingDots(").substringBefore("private fun ellipsizeToWidth(")
        assertTrue("drawInterludeBreathingDots 必须对带 Shader 的 dotBodyPaint 清除 ShadowLayer", dotsBlock.contains("dotBodyPaint.clearShadowLayer()"))
        assertFalse("drawInterludeBreathingDots 严禁对 dotBodyPaint 设置 ShadowLayer", dotsBlock.contains("dotBodyPaint.setShadowLayer("))

        val floatingSrc = File(root, "app/src/main/java/com/concept/music/ui/components/FloatingLyricOverlay.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("FloatingLyricOverlay 必须复用 LyricMotionEngine.drawKaraokePhraseRun", floatingSrc.contains("LyricMotionEngine.drawKaraokePhraseRun("))
        assertFalse("FloatingLyricOverlay 严禁对 textPaint 设置 ShadowLayer", floatingSrc.contains("textPaint.setShadowLayer("))
    }

    @Test
    fun inspirationCuration_coverProtocolSceneTagCleaningBalancedQuickTagsAndContextLine() {
        // 1. 场景封面保留多级 bssdl HTTP，修正官方缺失点号域名，同时单级 imge 维持 HTTPS
        assertEquals(
            "http://mobileservice.bssdl.kugou.com/abc.jpg",
            com.concept.music.data.kugou.normalizeCurationCoverUrl("http://mobileservice.bssdl.kugou.com/abc.jpg")
        )
        assertEquals(
            "http://mobileservice.bssdl.kugou.com/mood.jpg",
            com.concept.music.data.kugou.normalizeCurationCoverUrl("http://mobileservicebssdl.kugou.com/mood.jpg")
        )
        assertEquals(
            "https://imge.kugou.com/soft/collection/400/p.jpg",
            com.concept.music.data.kugou.normalizeCurationCoverUrl("http://imge.kugou.com/soft/collection/{SIZE}/p.jpg")
        )

        // 2. global_specialid (mobilecdnbj 公开 CDN 回退格式) 正确解析为规范歌单 ID
        val cdnPl = com.concept.music.data.kugou.parsePlaylistItemFromJson(
            JsonParser.parseString(
                """{"specialid":9975262,"global_specialid":"collection_3_1844277488_127_0","specialname":"伤感烟嗓","imgurl":"http://c1.kgimg.com/custom/{size}/a.jpg","playcount":1000,"username":"love9"}"""
            ).asJsonObject
        )
        assertNotNull(cdnPl)
        assertEquals("collection_3_1844277488_127_0", cdnPl!!.id)

        // 3. 排序参数归一化：过滤 /v2/special_recommend 固定空回的 sort=2
        assertEquals(1, com.concept.music.data.kugou.normalizeSpecialPlaylistSort(1))
        assertEquals(1, com.concept.music.data.kugou.normalizeSpecialPlaylistSort(2))
        assertEquals(3, com.concept.music.data.kugou.normalizeSpecialPlaylistSort(3))
        assertEquals(5, com.concept.music.data.kugou.normalizeSpecialPlaylistSort(5))

        // 4. 店铺专区：吸收 42379 官方总池、正牌 42383/42467 合并快捷位 42834/42843、餐饮店下「全部」重命名为「餐饮全部」
        val shopRaw = JsonParser.parseString(
            """{
                "content": {
                    "music": [
                        {"module_id": 713, "module_style": 9, "title": "", "extra": [
                            {"content_type": 1, "tag_id": 42834, "tag_name": "服装店"},
                            {"content_type": 1, "tag_id": 42385, "tag_name": "咖啡厅"},
                            {"content_type": 1, "tag_id": 42843, "tag_name": "奶茶店"}
                        ]},
                        {"module_id": 61, "module_style": 8, "title": "店铺精选", "extra": [
                            {"content_type": 1, "tag_id": 42379, "tag_name": "全部"}
                        ]},
                        {"module_id": 63, "module_style": 8, "title": "服装店", "extra": [
                            {"content_type": 1, "tag_id": 42383, "tag_name": "服装店"}
                        ]},
                        {"module_id": 65, "module_style": 8, "title": "餐饮店", "extra": [
                            {"content_type": 1, "tag_id": 42583, "tag_name": "全部"},
                            {"content_type": 1, "tag_id": 42385, "tag_name": "咖啡厅"},
                            {"content_type": 1, "tag_id": 42467, "tag_name": "奶茶店"}
                        ]}
                    ]
                }
            }"""
        ).asJsonObject
        val shopCatalog = com.concept.music.data.kugou.parseSceneSubTagCatalogFromJson(shopRaw, sceneTitle = "店铺专区")
        assertEquals(listOf(42379), shopCatalog.officialAllTagIds)
        assertTrue("不应残留孤立的「全部」二级标签", shopCatalog.subTags.none { it.name == "全部" })
        val clothing = shopCatalog.subTags.single { it.name == "服装店" }
        assertEquals(42383, clothing.tagId)
        assertEquals(listOf(42383, 42834), clothing.aliasTagIds)
        val milkTea = shopCatalog.subTags.single { it.name == "奶茶店" }
        assertEquals(42467, milkTea.tagId)
        assertEquals(listOf(42467, 42843), milkTea.aliasTagIds)
        val diningAll = shopCatalog.subTags.single { it.tagId == 42583 }
        assertEquals("餐饮全部", diningAll.name)
        assertEquals("餐饮店", diningAll.groupName)

        // 5. 运动/车载/婚礼专区：43 字 SEO 垃圾名替换、日期前后缀剥离、跑步限定词前缀与双国风合并
        val sportRaw = JsonParser.parseString(
            """{"content":{"music":[
                {"module_id":860,"module_style":8,"title":"跑步音乐","extra":[{"content_type":1,"tag_id":43230,"tag_name":"英文"}]},
                {"module_id":861,"module_style":8,"title":"跑步音乐","extra":[]},
                {"module_id":862,"module_style":8,"title":"跑步音乐","extra":[
                    {"content_type":1,"tag_id":43231,"tag_name":"中文"},
                    {"content_type":1,"tag_id":43232,"tag_name":"日韩"}
                ]},
                {"module_id":866,"module_style":8,"title":"平板支撑","extra":[
                    {"content_type":1,"tag_id":42690,"tag_name":"平板撑平板支撑音乐腹肌训练音乐核心训练音乐平板撑语音包"}
                ]},
                {"module_id":513,"module_style":8,"title":"劲爆重低音","extra":[
                    {"content_type":1,"tag_id":43130,"tag_name":"1103车载劲爆重低音"}
                ]},
                {"module_id":161,"module_style":8,"title":"歌单推荐","extra":[
                    {"content_type":1,"tag_id":43221,"tag_name":"中式婚礼0210"}
                ]}
            ]}}"""
        ).asJsonObject
        val sportCatalog = com.concept.music.data.kugou.parseSceneSubTagCatalogFromJson(sportRaw, sceneTitle = "运动专区")
        assertEquals("平板支撑", sportCatalog.subTags.single { it.tagId == 42690 }.name)
        assertEquals("劲爆重低音", sportCatalog.subTags.single { it.tagId == 43130 }.name)
        assertEquals("中式婚礼", sportCatalog.subTags.single { it.tagId == 43221 }.name)
        val runCn = sportCatalog.subTags.single { it.tagId == 43231 }
        assertEquals("中文", runCn.name)
        assertEquals("跑步·中文", runCn.chipLabel)

        // 6. 主题歌单类型映射补全与 show_tm 跨午夜时段置顶
        assertEquals("年代记忆", com.concept.music.data.kugou.mapThemeTypeLabel("years"))
        assertEquals("人声与人群", com.concept.music.data.kugou.mapThemeTypeLabel("persona"))
        assertEquals("热门专题", com.concept.music.data.kugou.mapThemeTypeLabel("issiues"))
        val tMorning = com.concept.music.data.model.ThemePlaylistItem(id = "1", title = "清晨唤醒", showTimeWindows = listOf(420 to 540))
        val tLateNight = com.concept.music.data.model.ThemePlaylistItem(id = "2", title = "午夜漂流", showTimeWindows = listOf(1320 to 120))
        assertEquals("2", com.concept.music.ui.home.sortThemePlaylistsForTimeOfDay(listOf(tMorning, tLateNight), hour = 23, minute = 30).first().id)
        assertEquals("2", com.concept.music.ui.home.sortThemePlaylistsForTimeOfDay(listOf(tMorning, tLateNight), hour = 1, minute = 0).first().id)

        // 7. 跨大类快捷标签均衡筛选
        val skewedTags = listOf(
            com.concept.music.data.model.PlaylistTagItem(0, "推荐", "精选"),
            com.concept.music.data.model.PlaylistTagItem(11292, "Hi-Res", "精选")
        ) + (1..10).map { com.concept.music.data.model.PlaylistTagItem(100 + it, "场景$it", "场景") } + listOf(
            com.concept.music.data.model.PlaylistTagItem(84, "国语", "语种"),
            com.concept.music.data.model.PlaylistTagItem(9, "流行", "风格"),
            com.concept.music.data.model.PlaylistTagItem(1107, "怀旧", "心情")
        )
        val quick = com.concept.music.ui.home.selectBalancedQuickPlaylistTags(skewedTags, limit = 6)
        assertTrue(quick.take(3).map { it.name }.containsAll(listOf("国语", "流行", "怀旧")))

        // 8. 场景上下文小字随二级分类即时联动
        val shopScene = com.concept.music.data.model.SceneCategoryItem(id = "7", name = "店铺专区", subtitle = "咖啡厅/服装店")
        val allLine = com.concept.music.ui.home.formatSceneContextLine(shopScene, null, playlistCount = 50, hasMore = true, isLoading = false)
        assertTrue(allLine.contains("咖啡厅/服装店") && allLine.contains("50+"))
        val subLine = com.concept.music.ui.home.formatSceneContextLine(shopScene, milkTea, playlistCount = 95, hasMore = false, isLoading = false)
        assertTrue("选中餐饮店下的奶茶店应联动显示分组与子标签名: $subLine", subLine.contains("餐饮店") && subLine.contains("奶茶店") && subLine.contains("95"))

        // 9. 源码守卫：新增专区全览抽屉与细分分组抽屉，并消除抽屉 24.dp 硬件阴影
        val root = generateSequence(File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
            .first { File(it, "app/src/main/java/com/concept/music/ui/home/DiscoverPlaylistCurationSection.kt").exists() }
        val curationSrc = File(root, "app/src/main/java/com/concept/music/ui/home/DiscoverPlaylistCurationSection.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(curationSrc.contains("fun DiscoverSceneCategoryPickerSheet("))
        assertTrue(curationSrc.contains("fun DiscoverSceneSubTagPickerSheet("))
        assertTrue(curationSrc.contains("fun DiscoverCurationLoadMoreFooter("))
        assertFalse("灵感歌单抽屉严禁残留 shadowElevation = 24.dp 硬件阴影", curationSrc.contains("shadowElevation = 24.dp"))
    }

    @Test
    fun `testOklab3dCoverPaletteExtractorAccuracyMonochromeSingleMultiAndEdgeMode`() {
        fun hueDist(h1: Float, h2: Float): Float {
            val d = kotlin.math.abs(((h1 - h2) % 360f + 360f) % 360f)
            return minOf(d, 360f - d)
        }

        val w = 32
        val h = 32

        // 1. 纯黑白线稿封面：必须走忠实中性银灰炭黑通道，严禁回退品牌电光蓝
        val bwPixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if ((x + y) % 7 == 0) 0xFF141414.toInt() else 0xFFF7F7F7.toInt()
        }
        val bwPal = com.concept.music.ui.components.extractCoverMeshColorsFromPixels(bwPixels, w, h)!!
        assertTrue("纯黑白主强调色应保持极低中性彩度", com.concept.music.ui.theme.composeColorToOklch(bwPal.dominantAccent)[1] < 0.01f)
        assertTrue("纯黑白暗底应保持极低中性彩度", com.concept.music.ui.theme.composeColorToOklch(bwPal.meshPrimary)[1] < 0.01f)

        // 2. 低彩灰暗雪景/微偏色噪点封面（模拟《最后的温柔》《VACUUM》）：不得被放大为荧光黄绿/橘红
        val noisySnow = IntArray(w * h) { idx ->
            val y = idx / w
            if (y < h / 2) 0xFF302E26.toInt() else 0xFFDCE0E4.toInt()
        }
        val snowPal = com.concept.music.ui.components.extractCoverMeshColorsFromPixels(noisySnow, w, h)!!
        assertTrue("低彩黑白雪景不应爆彩", com.concept.music.ui.theme.composeColorToOklch(snowPal.dominantAccent)[1] < 0.015f)
        assertTrue("低彩黑白雪景副色不应爆彩", com.concept.music.ui.theme.composeColorToOklch(snowPal.secondaryAccent)[1] < 0.015f)

        // 3. 单色猩红黑底封面（模拟《某时某刻》）：主/副/三色均忠实保持红系，严禁捏造 +36° 土黄或 +288° 亮紫
        val crimsonPixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if (x in 8..23 && y in 8..23) 0xFFC81E2B.toInt() else 0xFF0D0D0F.toInt()
        }
        val crimsonPal = com.concept.music.ui.components.extractCoverMeshColorsFromPixels(crimsonPixels, w, h)!!
        val h0Red = com.concept.music.ui.theme.composeColorToOklch(crimsonPal.dominantAccent)[2]
        val h1Red = com.concept.music.ui.theme.composeColorToOklch(crimsonPal.secondaryAccent)[2]
        val h2Red = com.concept.music.ui.theme.composeColorToOklch(crimsonPal.tertiaryAccent)[2]
        assertTrue("单色红封面主副色相不应偏离超过 15°: h0=$h0Red, h1=$h1Red", hueDist(h0Red, h1Red) <= 15f)
        assertTrue("单色红封面主三色相不应偏离超过 15°: h0=$h0Red, h2=$h2Red", hueDist(h0Red, h2Red) <= 15f)

        // 4. 双色撞色封面（模拟《You belong to me》翠绿外框 + 珊瑚橘粉内底）：双主色必须完整保留
        val dualPixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            val isBorder = x < 5 || x >= w - 5 || y < 5 || y >= h - 5
            if (isBorder) 0xFF1F9D6B.toInt() else 0xFFE89B82.toInt()
        }
        val dualPal = com.concept.music.ui.components.extractCoverMeshColorsFromPixels(dualPixels, w, h)!!
        val h0Dual = com.concept.music.ui.theme.composeColorToOklch(dualPal.dominantAccent)[2]
        val h1Dual = com.concept.music.ui.theme.composeColorToOklch(dualPal.secondaryAccent)[2]
        assertTrue("双色撞色封面主副色相距应 >= 60°（翠绿+珊瑚粉）: h0=$h0Dual, h1=$h1Dual", hueDist(h0Dual, h1Dual) >= 60f)

        // 5. 沉浸渐变顶边缘含白色标题文字干扰（约 20% 纯白像素 + 80% 深海蓝底）：众数聚类应剔除白字污染
        val edgeTextPixels = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if (y < 6 && x in 10..15) 0xFFFFFFFF.toInt() else 0xFF143A66.toInt()
        }
        val edgePal = com.concept.music.ui.components.extractCoverMeshColorsFromPixels(edgeTextPixels, w, h)!!
        assertTrue(
            "沉浸顶边缘 2-簇众数应剔除白字干扰，保持深海蓝本色而非发白发灰: top=${edgePal.immersiveTopColor}",
            edgePal.immersiveTopColor.blue > edgePal.immersiveTopColor.red * 1.6f &&
                edgePal.immersiveTopColor.perceptualLuminance() < 0.15f
        )
    }
}
