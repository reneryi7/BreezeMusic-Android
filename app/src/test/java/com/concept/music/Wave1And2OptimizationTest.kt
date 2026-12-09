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
import com.concept.music.ui.theme.wcagContrastRatio
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        val apiCode = File(root, "app/src/main/java/com/concept/music/data/kugou/MusicRepoDiscoverAndRankApi.kt").readText(Charsets.UTF_8)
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
        val sheetSrc = File(root, "app/src/main/java/com/concept/music/ui/components/LyricSettingsSheet.kt").readText(Charsets.UTF_8)
        assertTrue(sheetSrc.contains("\"逐字流光\""))
        assertTrue(sheetSrc.contains("\"实时歌词\""))
        assertTrue(sheetSrc.contains("\"阶梯景深虚化\""))
        assertTrue(sheetSrc.contains("\"播放页屏幕常亮\""))
        assertFalse("Flyme 状态栏歌词必须彻底删除", sheetSrc.contains("Flyme"))
        assertFalse("SuperLyric 推送必须彻底删除", sheetSrc.contains("SuperLyric"))

        val bridgeSrc = File(root, "app/src/main/java/com/concept/music/service/ExternalLyricEcosystemBridge.kt").readText(Charsets.UTF_8)
        assertFalse(bridgeSrc.contains("publishFlymeTickerLyric"))
        assertFalse(bridgeSrc.contains("publishSuperLyricTrack"))
        assertFalse(bridgeSrc.contains("isMeizuOrFlymeRom"))

        val serviceSrc = File(root, "app/src/main/java/com/concept/music/service/PlaybackService.kt").readText(Charsets.UTF_8)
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
            "app/src/main/java/com/concept/music/ui/library/LocalMusicTabContent.kt",
            "app/src/main/java/com/concept/music/ui/library/CloudDiskComponents.kt",
            "app/src/main/java/com/concept/music/ui/library/CloudDiskScreen.kt"
        )
        files.forEach { rel ->
            val src = File(root, rel).readText(Charsets.UTF_8)
            assertTrue("$rel 必须使用局部 rememberConceptBackdropState()", src.contains("rememberConceptBackdropState()"))
            assertFalse("$rel 严禁引用全局 LocalConceptBackdropState 以防自递归", src.contains("LocalConceptBackdropState"))
        }
    }

    @Test
    fun wave4_rankPlazaTabOrderingPrioritizesCoreAndDefersSecondary() {
        val tabs = com.concept.music.data.model.RankPlazaTab.entries
        assertEquals(8, tabs.size)
        // 前 4 核心优先
        assertEquals(
            listOf("单曲榜", "歌手榜", "新碟·专辑", "精选歌单"),
            tabs.take(4).map { it.label }
        )
        assertTrue(tabs.take(4).none { it.isSecondary })
        // 后 4 后置不优先
        assertEquals(
            listOf("场景热榜", "IP 专区", "听书榜", "曲谱榜"),
            tabs.drop(4).map { it.label }
        )
        assertTrue(tabs.drop(4).all { it.isSecondary })

        // 验证单曲成绩单免登录概要解析（同时覆盖真实酷狗官方 schema 与兼容 mock schema）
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
    }

    @Test
    fun rankPlaza_officialKugouLiveSchemaParsersAndButtonOrder() {
        // 1. top_album 分语种桶 chn/eur/jpn/kor
        val newAlbumJson = JsonParser.parseString(
            """{"status":1,"data":{"chn":[{"albumid":101,"albumname":"新歌A","singername":"歌手甲","publishtime":"2026-12-09 00:00:00","imgurl":"http://imge.kugou.com/{size}/a.jpg"}],"jpn":[{"albumid":102,"albumname":"新歌J","singername":"YOASOBI","publishtime":"2026-12-08 00:00:00"}]}}"""
        ).asJsonObject
        val albums = com.concept.music.data.kugou.parseNewAlbumsFromJson(newAlbumJson)
        assertEquals(2, albums.size)
        assertEquals("华语", albums[0].company)
        assertEquals("日本", albums[1].company)
        assertEquals("2026-12-09", albums[0].publishDate)

        // 2. album_shop 单对象 album_list + media_id + price(分)
        val shopJson = JsonParser.parseString(
            """{"status":1,"data":{"title":"最新上架","has_more":1,"album_list":[{"media_id":217090226,"album_name":"WINDMILL","singer_name":"Mark Lee","price":2600,"pic":"https://ep.kugou.com/cover.png"}]}}"""
        ).asJsonObject
        val shopSections = com.concept.music.data.kugou.parseAlbumShopFromJson(shopJson)
        assertEquals(1, shopSections.size)
        assertEquals("最新上架", shopSections[0].title)
        assertEquals("217090226", shopSections[0].albums[0].id)
        assertTrue(shopSections[0].albums[0].intro.contains("¥26"))

        // 3. playlist_tags JsonArray data + son[]
        val tagsJson = JsonParser.parseString(
            """{"status":1,"data":[{"tag_id":"5","tag_name":"场景","son":[{"tag_id":"587","tag_name":"学习"},{"tag_id":"588","tag_name":"助眠"}]}]}"""
        ).asJsonObject
        val tags = com.concept.music.data.kugou.parsePlaylistTagsFromJson(tagsJson)
        assertTrue(tags.size >= 4)
        assertTrue(tags.any { it.id == 587 && it.name == "学习" && it.category == "场景" })

        // 4. singer_list 仅取 "热门" 分组，不混入 A~Z 字母目录，区分 heat/fanscount/sortoffset
        val singerJson = JsonParser.parseString(
            """{"status":1,"data":{"info":[{"title":"热门","singer":[{"singerid":3520,"singername":"周杰伦","heat":57097,"fanscount":26048511,"sortoffset":19}]},{"title":"A","singer":[{"singerid":9999,"singername":"A-Lin"}]}]}}"""
        ).asJsonObject
        val singers = com.concept.music.data.kugou.parseSingerRankFromJson(singerJson)
        assertEquals(1, singers.size)
        assertEquals("周杰伦", singers[0].name)
        assertTrue(singers[0].intro.contains("热度"))
        assertTrue(singers[0].intro.contains("粉丝"))
        assertTrue(singers[0].intro.contains("↑19"))

        // 5. longaudio JsonArray data + albums[]
        val longAudioJson = JsonParser.parseString(
            """{"status":1,"data":[{"rank_name":"免费小说","albums":[{"album_id":216925825,"album_name":"剑来第十季","author_name":"声娱文化","play_count":81612,"audio_total":31,"publish_date":"2026-11-30","sizable_cover_source":"http://imge.kugou.com/{size}/x.jpg"}]}]}"""
        ).asJsonObject
        val longSections = com.concept.music.data.kugou.parseLongAudioRanksFromJson(longAudioJson)
        assertEquals(1, longSections.size)
        assertEquals("剑来第十季", longSections[0].items[0].title)
        assertTrue(longSections[0].items[0].playCountText.contains("31集"))

        // 6. sheet_rank song_cover + 嵌套 list[0].opern_id / display_count / original_tune / date
        val sheetJson = JsonParser.parseString(
            """{"status":1,"data":{"date":"2026-12-09","list":[{"song_name":"晴天","singer_name":"周杰伦","song_cover":"http://imge.kugou.com/{size}/q.jpg","opern_nums":6,"list":[{"opern_id":"32100650_7_332349","display_count":60829,"opern_type_name":"AI弹唱谱","original_tune":"G"}]}]}}"""
        ).asJsonObject
        val sheets = com.concept.music.data.kugou.parseSheetMusicRanksFromJson(sheetJson, "吉他", "中级")
        assertEquals(1, sheets.size)
        assertEquals("32100650_7_332349", sheets[0].id)
        assertEquals(60829L, sheets[0].playCount)
        assertEquals(6, sheets[0].sheetCount)
        assertEquals("G", sheets[0].tune)
        assertEquals("2026-12-09", sheets[0].updateDate)
        assertTrue(sheets[0].coverUrl.startsWith("https://"))

        // 7. rank_vol 真实日期字段 volname2 / voltime
        val volJson = JsonParser.parseString(
            """{"status":1,"data":{"info":[{"year":2026,"vols":[{"volid":999,"volname":"342期","volname2":"12月8日","voltime":"2026-12-08 08:30:01"}]}]}}"""
        ).asJsonObject
        assertEquals("12月8日", parseRankVolumeYearGroups(volJson)[0].volumes[0].dateText)

        // 8. 巅峰排行榜按钮顺序：「全部榜单」纯 UI 图标在左，「榜单广场」在右
        val root = generateSequence(File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
            .first { File(it, "app/src/main/java/com/concept/music/ui/home/HomeScreen.kt").exists() }
        val homeSrc = File(root, "app/src/main/java/com/concept/music/ui/home/HomeScreen.kt").readText(Charsets.UTF_8)
        val peakStart = homeSrc.indexOf("text = \"巅峰排行榜\"")
        val peakBlock = homeSrc.substring(peakStart, (peakStart + 2800).coerceAtMost(homeSrc.length))
        val gridIdx = peakBlock.indexOf("Icons.Rounded.GridView")
        val plazaIdx = peakBlock.indexOf("text = \"榜单广场\"")
        assertTrue("全部榜单应改为 GridView 图标按钮", gridIdx > 0)
        assertTrue("榜单广场入口应保留", plazaIdx > 0)
        assertTrue("全部榜单图标按钮必须在榜单广场左侧", gridIdx < plazaIdx)
        assertFalse("全部榜单不再以文字显示", peakBlock.contains("text = \"全部榜单\""))

        val rankDetailSrc = File(root, "app/src/main/java/com/concept/music/ui/home/RankAndNewSongScreens.kt").readText(Charsets.UTF_8)
        val detailStart = rankDetailSrc.indexOf("text = \"巅峰榜单\"")
        val detailBlock = rankDetailSrc.substring(detailStart, (detailStart + 4200).coerceAtMost(rankDetailSrc.length))
        val detailGridIdx = detailBlock.indexOf("Icons.Rounded.GridView")
        val detailPlazaIdx = detailBlock.indexOf("Icons.Rounded.Explore")
        assertTrue(detailGridIdx > 0 && detailPlazaIdx > 0 && detailGridIdx < detailPlazaIdx)
        assertFalse("巅峰榜单详情页顶栏全部榜单不再显示文字", detailBlock.contains("text = \"全部榜单\""))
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
        val extSrc = File(root, "app/src/main/java/com/concept/music/ui/viewmodel/MusicPlayerQueueAndHistoryExt.kt").readText(Charsets.UTF_8)
        assertTrue(extSrc.contains("CoverStyle.valueOf(raw)"))
        val moreSrc = File(root, "app/src/main/java/com/concept/music/ui/components/PlayerMoreControlSheet.kt").readText(Charsets.UTF_8)
        assertTrue(moreSrc.contains("coverStyle != CoverStyle.IMMERSIVE"))
        val settingsSrc = File(root, "app/src/main/java/com/concept/music/ui/settings/SettingsScreen.kt").readText(Charsets.UTF_8)
        assertTrue(settingsSrc.contains("coverStyle != CoverStyle.IMMERSIVE"))

        // 确认沉浸渐变样式回归微风原创图标与动态取色体系、封面下移居中且彻底删除顶部双页指示点
        val immSrc = File(root, "app/src/main/java/com/concept/music/ui/components/ImmersiveFadeCoverStage.kt").readText(Charsets.UTF_8)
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
        val glassSrc = File(root, "app/src/main/java/com/concept/music/ui/theme/ColorOsFrostedGlass.kt").readText(Charsets.UTF_8)
        assertFalse("AGSL 严禁再出现 Rec.709 蓝色系数错写 0.7220", glassSrc.contains("0.7220"))
        assertFalse("AGSL 1.0 不支持内置 cbrt()，必须使用 pow(max(x, 0.0), 1/3)", glassSrc.contains("cbrt("))
        assertTrue("AGSL 必须使用精确 Rec.709 (0.2126, 0.7152, 0.0722)", glassSrc.contains("0.2126, 0.7152, 0.0722"))
        assertTrue("API 31-32 必须先 blur 再 saturation", glassSrc.contains("createChainEffect(satEffect, blurEffect)"))

        // 2. 桌面歌词动效 100% 统一为独立歌词页参数 + 硬件加速不丢失 + 贝塞尔曲线端点严格连续
        assertEquals(LyricMotionSpec.DEDICATED_PAGE, LyricMotionSpec.DESKTOP_OVERLAY)
        assertEquals(0f, LyricMotionEngine.cubicBezierSmoothScroll(0f), 1e-4f)
        assertEquals(1f, LyricMotionEngine.cubicBezierSmoothScroll(1f), 1e-4f)
        assertTrue(LyricMotionEngine.cubicBezierSmoothScroll(0.5f) > 0.80f)
        val bridgeSrc = File(root, "app/src/main/java/com/concept/music/service/SystemLyricBridge.kt").readText(Charsets.UTF_8)
        assertTrue(
            "applyOverlayLockFlags 必须保留 FLAG_HARDWARE_ACCELERATED 防止辉光 Pass 1 消失",
            bridgeSrc.substringAfter("private fun applyOverlayLockFlags()").contains("FLAG_HARDWARE_ACCELERATED")
        )

        // 3. ColorOS / Media3 兼容心形语义图标 extras 与槽位预留常量锁定
        assertEquals(59517, com.concept.music.service.PlaybackService.MEDIA3_ICON_HEART_UNFILLED)
        assertEquals(1042557, com.concept.music.service.PlaybackService.MEDIA3_ICON_HEART_FILLED)
        val psSrc = File(root, "app/src/main/java/com/concept/music/service/PlaybackService.kt").readText(Charsets.UTF_8)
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
        assertTrue("满辉光时保留微弱可读性暗影且不吞噬光晕", peakShadowA in 0.08f..0.22f)
        assertEquals(0f, LyricMotionEngine.computeDesktopReadabilityShadowAlpha(0f, 0f, spec), 0.0001f)

        // 4. 结构性源码回归守卫：全端共用 drawKaraokePhraseRun 且彻底禁止 Shader 与 ShadowLayer 共存于同一 Paint
        val root = generateSequence(File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
            .first { File(it, "app/src/main/java/com/concept/music/ui/lyric/LyricMotionEngine.kt").exists() }
        val engineSrc = File(root, "app/src/main/java/com/concept/music/ui/lyric/LyricMotionEngine.kt").readText(Charsets.UTF_8)
        val drawRunBlock = engineSrc.substringAfter("internal fun drawKaraokePhraseRun(").substringBefore("fun sampleSweepColorAtX(")
        assertTrue("drawKaraokePhraseRun 必须显式清空 textPaint 阴影层", drawRunBlock.contains("textPaint.clearShadowLayer()"))
        assertFalse("drawKaraokePhraseRun 严禁对携带 Shader 的 textPaint 调用 setShadowLayer", drawRunBlock.contains("textPaint.setShadowLayer("))

        val nativeDesktopSrc = File(root, "app/src/main/java/com/concept/music/service/NativeDesktopLyricView.kt").readText(Charsets.UTF_8)
        assertTrue("NativeDesktopLyricView 必须复用 LyricMotionEngine.drawKaraokePhraseRun", nativeDesktopSrc.contains("LyricMotionEngine.drawKaraokePhraseRun("))
        val dotsBlock = nativeDesktopSrc.substringAfter("private fun drawInterludeBreathingDots(").substringBefore("private fun ellipsizeToWidth(")
        assertTrue("drawInterludeBreathingDots 必须对带 Shader 的 dotBodyPaint 清除 ShadowLayer", dotsBlock.contains("dotBodyPaint.clearShadowLayer()"))
        assertFalse("drawInterludeBreathingDots 严禁对 dotBodyPaint 设置 ShadowLayer", dotsBlock.contains("dotBodyPaint.setShadowLayer("))

        val floatingSrc = File(root, "app/src/main/java/com/concept/music/ui/components/FloatingLyricOverlay.kt").readText(Charsets.UTF_8)
        assertTrue("FloatingLyricOverlay 必须复用 LyricMotionEngine.drawKaraokePhraseRun", floatingSrc.contains("LyricMotionEngine.drawKaraokePhraseRun("))
        assertFalse("FloatingLyricOverlay 严禁对 textPaint 设置 ShadowLayer", floatingSrc.contains("textPaint.setShadowLayer("))
    }
}
