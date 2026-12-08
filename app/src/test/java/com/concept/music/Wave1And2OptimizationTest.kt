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
    fun wave3_externalLyricEcosystemFlagsRomAndSuperLyricPayload() {
        assertEquals(0x01000000, com.concept.music.service.ExternalLyricEcosystemBridge.FLAG_ALWAYS_SHOW_TICKER)
        assertEquals(0x02000000, com.concept.music.service.ExternalLyricEcosystemBridge.FLAG_ONLY_UPDATE_TICKER)
        assertTrue(com.concept.music.service.ExternalLyricEcosystemBridge.isMeizuOrFlymeRom("Meizu", "meizu", "Flyme 11"))
        assertTrue(com.concept.music.service.ExternalLyricEcosystemBridge.isMeizuOrFlymeRom("Xingji", "polestar", "Flyme Auto 1.6"))
        assertFalse(com.concept.music.service.ExternalLyricEcosystemBridge.isMeizuOrFlymeRom("OPPO", "OPPO", "PGFM10_16.0.5"))

        val song = com.concept.music.data.model.Song(
            id = "s_1",
            title = "From The Ashes",
            artist = "ILLENIUM",
            album = "ILLENIUM",
            durationMs = 253_000L,
            hash = "ABC123"
        )
        val lyric = LyricData(
            lines = listOf(
                LyricLine(
                    startTimeMs = 10_000L,
                    durationMs = 3_200L,
                    text = "And I will rise",
                    translation = "我将浴火重生",
                    words = listOf(
                        LyricWord(10_000L, 400L, "And "),
                        LyricWord(10_400L, 400L, "I "),
                        LyricWord(10_800L, 600L, "will "),
                        LyricWord(11_400L, 1_800L, "rise")
                    )
                )
            ),
            isKrc = true
        )
        val doc = com.concept.music.service.ExternalLyricEcosystemBridge.buildSuperLyricDocPayload(song, lyric, 253_000L)
        assertEquals("ABC123", doc.lyricId)
        assertEquals(1, doc.lines.size)
        assertEquals(4, doc.lines[0].words.size)
        assertEquals(13_200L, doc.lines[0].words[3].endMs)
        assertEquals("我将浴火重生", doc.lines[0].translation)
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

        // 验证单曲成绩单免登录概要解析
        val raw = com.google.gson.JsonParser.parseString(
            """{"status":1,"data":{"rank_count":5,"list":[{"rank_name":"酷狗TOP500","rank":12},{"rank_name":"飙升榜","rank":3}]}}"""
        ).asJsonObject
        val summary = com.concept.music.data.kugou.parseSongRankingSummary(raw)
        assertTrue(summary.hasRanking)
        assertEquals(3, summary.bestRank)
        assertEquals("飙升榜", summary.topRankName)
        assertEquals(5, summary.rankCount)
        assertTrue(summary.badges.any { it.contains("TOP500") })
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
