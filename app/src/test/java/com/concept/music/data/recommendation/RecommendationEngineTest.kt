package com.concept.music.data.recommendation

import com.concept.music.readModuleSourceText
import com.concept.music.data.kugou.LocalBlacklistFilter
import com.concept.music.data.model.BlacklistEntry
import com.concept.music.data.model.Song
import com.concept.music.data.model.UserListeningPreference
import com.concept.music.data.repository.LocalListenStatsRepository
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import kotlin.random.Random

class RecommendationEngineTest {

    @Before
    fun setUp() {
        LocalBlacklistFilter.clear()
    }

    @After
    fun tearDown() {
        LocalBlacklistFilter.clear()
    }

    @Test
    fun officialSongLangValidationEnforcesAllLanguageFloorAndDjCoverRule() {
        // 1. 6 项语种全为 0 必须被拦截
        val allZeroLang = SongLangTag.languageTags.associate { it.code to 0 }
        val resAllZero = StructuredListeningPreference.validateSongLangWeights(allZeroLang)
        assertFalse("语种不可全部屏蔽", resAllZero.valid)

        // 2. 至少保留 1 项语种 > 0 应通过
        val oneLeft = allZeroLang.toMutableMap().apply { put(SongLangTag.MANDARIN.code, 50) }
        assertTrue(StructuredListeningPreference.validateSongLangWeights(oneLeft).valid)

        // 3. 加大 DJ (100) 且屏蔽翻唱 (0) 必须被拦截
        val djConflict = mapOf(
            SongLangTag.MANDARIN.code to 100,
            SongLangTag.DJ.code to 100,
            SongLangTag.COVER.code to 0
        )
        val resConflict = StructuredListeningPreference.validateSongLangWeights(djConflict)
        assertFalse("加大 DJ 时不可同时屏蔽翻唱", resConflict.valid)

        // 4. 加大 DJ (100) 且翻唱为减少 (25) 允许通过
        val djAllowed = djConflict.toMutableMap().apply { put(SongLangTag.COVER.code, 25) }
        assertTrue(StructuredListeningPreference.validateSongLangWeights(djAllowed).valid)
    }

    @Test
    fun structuredPreferenceRoundTripsOfficialJsonAndAppendsInactiveSingersWithoutOverwriting() {
        val raw = UserListeningPreference(
            mode = 2,
            songLangRaw = """{"L1":100,"L4":0,"N2":25,"X99":75}""",
            styleRaw = """{"1":100,"10":100,"3":50}""",
            inactiveSingerList = "歌手甲,歌手乙"
        )
        val structured = StructuredListeningPreference.fromRaw(raw)
        assertEquals(RecommendationMode.DISCOVERY, structured.mode)
        assertEquals(100, structured.weightFor(SongLangTag.MANDARIN))
        assertEquals(0, structured.weightFor(SongLangTag.KOREAN))
        assertEquals(25, structured.weightFor(SongLangTag.LIVE))
        assertEquals(50, structured.weightFor(SongLangTag.ENGLISH))
        assertEquals(setOf("1", "10"), structured.enabledStyleIds)
        assertEquals(listOf("歌手甲", "歌手乙"), structured.inactiveSingers)

        // 未知云端扩展 key 无损保留
        val songLangJson = structured.toSongLangJson()
        assertTrue(songLangJson.contains("\"X99\":75"))
        assertTrue(songLangJson.contains("\"L4\":0"))

        // 追加新屏蔽歌手不会覆盖旧列表
        val repo = RecommendationPreferenceRepository(context = null)
        repo.activateUser("u1", isLoggedIn = false)
        kotlinx.coroutines.runBlocking {
            repo.addBlockedArtist("u1", "id_a", "歌手甲", null, null, isLoggedIn = false)
            repo.addBlockedArtist("u1", "id_b", "歌手乙", null, null, isLoggedIn = false)
            val prefAfterAdd = repo.currentPreference("u1")
            assertEquals(listOf("歌手甲", "歌手乙"), prefAfterAdd.inactiveSingers)

            // 移除一个后仅剩另一个
            repo.removeBlacklistEntry(
                userId = "u1",
                entry = BlacklistEntry(key = "id_a", name = "歌手甲", label = "singer"),
                musicRepo = null,
                isLoggedIn = false
            )
            assertEquals(listOf("歌手乙"), repo.currentPreference("u1").inactiveSingers)
        }
    }

    @Test
    fun hardBlockedLanguageAndContentNeverLeakIntoAnyModeIncludingDiscovery() {
        val prefRepo = RecommendationPreferenceRepository(null)
        val tasteRepo = PersonalTasteProfileRepository(null)
        val statsRepo = LocalListenStatsRepository(null)
        val tagCache = SongTagMetadataCache(null)
        val engine = PersonalRecommendationEngine()

        // 屏蔽韩语(L4=0)、现场(N2=0)、DJ(S9=0)
        val pref = StructuredListeningPreference(
            mode = RecommendationMode.DISCOVERY,
            songLangWeights = mapOf(
                SongLangTag.MANDARIN.code to 100,
                SongLangTag.KOREAN.code to 0,
                SongLangTag.LIVE.code to 0,
                SongLangTag.DJ.code to 0
            )
        )
        val snapshot = tasteRepo.buildScoringSnapshot(
            userId = "u_hard",
            listenStats = statsRepo,
            likedSongs = emptyList(),
            recentHistory = emptyList(),
            tagCache = tagCache,
            preference = pref
        )

        val candidates = mutableListOf<Pair<Song, PersonalRecommendationEngine.CandidateSource>>()
        val metaMap = HashMap<String, SongTagMeta>()

        // 注入 10 首屏蔽曲目（韩语 / Live / DJ）
        for (i in 1..4) {
            val s = Song(id = "kr_$i", hash = String.format("%032x", 100 + i), title = "韩语歌_$i", artist = "韩团_$i")
            candidates.add(s to PersonalRecommendationEngine.CandidateSource.YOUTH_DISCOVERY)
            metaMap[s.id] = SongTagMeta(languageCode = "L4", isInferredLanguage = false)
        }
        for (i in 1..3) {
            val s = Song(id = "live_$i", hash = String.format("%032x", 200 + i), title = "演唱会现场 (Live)_$i", artist = "现场歌手_$i")
            candidates.add(s to PersonalRecommendationEngine.CandidateSource.PERSONAL_FM)
            metaMap[s.id] = SongTagMeta(languageCode = "L1", isInferredLanguage = false, contentFlags = setOf("N2"))
        }
        for (i in 1..3) {
            val s = Song(id = "dj_$i", hash = String.format("%032x", 300 + i), title = "夜店串烧 (DJ版)_$i", artist = "DJ手_$i")
            candidates.add(s to PersonalRecommendationEngine.CandidateSource.YOUTH_TAG_BLIND_BOX)
            metaMap[s.id] = SongTagMeta(languageCode = "L1", isInferredLanguage = false, contentFlags = setOf("S9"))
        }
        // 注入 24 首正常国语曲目
        for (i in 1..24) {
            val s = Song(id = "cn_$i", hash = String.format("%032x", 400 + i), title = "正常好歌_$i", artist = "独立歌手_$i")
            candidates.add(s to PersonalRecommendationEngine.CandidateSource.YOUTH_DISCOVERY)
            metaMap[s.id] = SongTagMeta(languageCode = "L1", isInferredLanguage = false)
        }

        for (mode in RecommendationMode.entries) {
            val picked = engine.rankAndSelectCandidates(
                candidates = candidates,
                metaResolver = { s -> metaMap[s.id] ?: SongTagMeta(languageCode = "L1") },
                mode = mode,
                size = 20,
                preference = pref.copy(mode = mode),
                preferenceRepo = prefRepo,
                snapshot = snapshot,
                random = Random(42)
            )
            assertEquals("模式 ${mode.label} 应返回完整 20 首", 20, picked.size)
            assertTrue(
                "模式 ${mode.label} 绝不能泄露任何屏蔽韩语/Live/DJ曲目",
                picked.none { it.id.startsWith("kr_") || it.id.startsWith("live_") || it.id.startsWith("dj_") }
            )
        }
    }

    @Test
    fun discoveryModeLimitsReducedLanguageProbeAndConvergesAfterQuickSkips() {
        val prefRepo = RecommendationPreferenceRepository(null)
        val tasteRepo = PersonalTasteProfileRepository(null)
        val statsRepo = LocalListenStatsRepository(null)
        val tagCache = SongTagMetadataCache(null)
        val engine = PersonalRecommendationEngine()

        // 英语手动降低为 25（1..49 软降权），国语默认 50
        val pref = StructuredListeningPreference(
            mode = RecommendationMode.DISCOVERY,
            songLangWeights = mapOf(
                SongLangTag.MANDARIN.code to 50,
                SongLangTag.ENGLISH.code to 25
            )
        )

        val candidates = mutableListOf<Pair<Song, PersonalRecommendationEngine.CandidateSource>>()
        val metaMap = HashMap<String, SongTagMeta>()
        for (i in 1..22) {
            val s = Song(id = "cn_$i", hash = String.format("%032x", 1000 + i), title = "华语探索_$i", artist = "陌生歌手_$i")
            candidates.add(s to PersonalRecommendationEngine.CandidateSource.YOUTH_DISCOVERY)
            metaMap[s.id] = SongTagMeta(languageCode = "L1", isInferredLanguage = false)
        }
        for (i in 1..8) {
            val s = Song(id = "en_$i", hash = String.format("%032x", 2000 + i), title = "English Track $i", artist = "Indie Western $i")
            candidates.add(s to PersonalRecommendationEngine.CandidateSource.YOUTH_TAG_BLIND_BOX)
            metaMap[s.id] = SongTagMeta(languageCode = "L2", isInferredLanguage = false)
        }

        // 1. 初始状态（0 次拒绝）：平衡/熟悉模式 0 首降权探针；尝鲜模式最多 2 首（<= 15%）
        val initSnap = tasteRepo.buildScoringSnapshot("u_probe", statsRepo, emptyList(), emptyList(), tagCache, pref)
        val balancedPicked = engine.rankAndSelectCandidates(
            candidates, { metaMap[it.id]!! }, RecommendationMode.BALANCED, 20, pref.copy(mode = RecommendationMode.BALANCED), prefRepo, initSnap, random = Random(7)
        )
        assertEquals("平衡模式不应主动推出手动降权语种", 0, balancedPicked.count { it.id.startsWith("en_") })

        val discoveryPicked = engine.rankAndSelectCandidates(
            candidates, { metaMap[it.id]!! }, RecommendationMode.DISCOVERY, 20, pref, prefRepo, initSnap, random = Random(7)
        )
        val probeCount = discoveryPicked.count { it.id.startsWith("en_") }
        assertTrue("尝鲜模式初始应允许 1~2 首受控跨语种探针，实际=$probeCount", probeCount in 1..2)
        // 验证尝鲜模式单批无重复歌手
        assertEquals(discoveryPicked.size, discoveryPicked.map { it.artist }.distinct().size)

        // 2. 连续 3 次在猜你喜欢中秒切（<15s）英语探针 -> 探针自动收敛至 0
        for (k in 1..3) {
            val skippedSong = Song(id = "skip_en_$k", hash = String.format("%032x", 3000 + k), title = "Skip $k", artist = "Skip Artist $k", durationMs = 210_000L)
            tasteRepo.recordListenSignal(
                userId = "u_probe",
                song = skippedSong,
                meta = SongTagMeta(languageCode = "L2", isInferredLanguage = false),
                playedMs = 6_000L,
                durationMs = 210_000L,
                isFromPersonalFm = true,
                isNaturalComplete = false,
                isRepeat = false,
                isManualSkip = true,
                isReducedLanguageProbe = true
            )
        }
        val convergedSnap = tasteRepo.buildScoringSnapshot("u_probe", statsRepo, emptyList(), emptyList(), tagCache, pref)
        assertTrue("画像摘要应展示英语探针已自动收紧", convergedSnap.summary.tightenedProbeLanguages.contains("英语"))
        val convergedDiscovery = engine.rankAndSelectCandidates(
            candidates, { metaMap[it.id]!! }, RecommendationMode.DISCOVERY, 20, pref, prefRepo, convergedSnap, random = Random(7)
        )
        assertEquals("连续 3 次秒切后，该降权语种探针应自动收敛为 0", 0, convergedDiscovery.count { it.id.startsWith("en_") })

        // 3. 重置本地隐式权重后，探针收敛计数清零
        tasteRepo.resetImplicitWeights("u_probe")
        val afterResetSnap = tasteRepo.buildScoringSnapshot("u_probe", statsRepo, emptyList(), emptyList(), tagCache, pref)
        assertTrue(afterResetSnap.summary.tightenedProbeLanguages.isEmpty())
        assertEquals(0, afterResetSnap.summary.quickSkipCount)
    }

    @Test
    fun familiarBalancedDiscoveryRespectFamiliarRediscoveryGradientAndNonFmSkipsDoNotPenalize() {
        val prefRepo = RecommendationPreferenceRepository(null)
        val tasteRepo = PersonalTasteProfileRepository(null)
        val statsRepo = LocalListenStatsRepository(null)
        val tagCache = SongTagMetadataCache(null)
        val engine = PersonalRecommendationEngine()

        val nowMs = 1_800_000_000_000L
        val oldMs = nowMs - 20L * PersonalTasteProfileRepository.DAY_MS

        // 构造 10 首 20 天前反复听过的久违红心熟歌
        val likedSongs = (1..10).map { i ->
            val s = Song(id = "fam_$i", hash = String.format("%032x", 5000 + i), title = "久违老歌_$i", artist = "老歌手_$i", durationMs = 200_000L)
            statsRepo.recordPlay("u_grad", s, playedMs = 190_000L, nowMs = oldMs)
            statsRepo.recordPlay("u_grad", s, playedMs = 190_000L, nowMs = oldMs + 3600_000L)
            s
        }

        // 在非 FM（例如排行榜试听）连续秒切某歌手 5 次：不应产生 FM 秒切惩罚
        for (i in 1..5) {
            tasteRepo.recordListenSignal(
                userId = "u_grad",
                song = Song(id = "chart_$i", hash = String.format("%032x", 6000 + i), title = "榜单试听_$i", artist = "无辜歌手", durationMs = 200_000L),
                meta = SongTagMeta(languageCode = "L1"),
                playedMs = 4_000L,
                durationMs = 200_000L,
                isFromPersonalFm = false,
                isNaturalComplete = false,
                isRepeat = false,
                isManualSkip = true,
                nowMs = nowMs
            )
        }

        val pref = StructuredListeningPreference()
        val snap = tasteRepo.buildScoringSnapshot("u_grad", statsRepo, likedSongs, emptyList(), tagCache, pref, nowMs = nowMs)
        assertEquals("非 FM 队列秒切绝不能记入 FM 秒切计数", 0, snap.summary.quickSkipCount)
        assertFalse("非 FM 队列秒切绝不能惩罚该歌手", snap.artistPenalty.containsKey("无辜歌手"))

        val candidates = mutableListOf<Pair<Song, PersonalRecommendationEngine.CandidateSource>>()
        likedSongs.forEach { candidates.add(it to PersonalRecommendationEngine.CandidateSource.FAMILIAR_REDISCOVERY) }
        for (i in 1..25) {
            val s = Song(id = "new_$i", hash = String.format("%032x", 7000 + i), title = "新发现_$i", artist = "新歌手_$i")
            candidates.add(s to PersonalRecommendationEngine.CandidateSource.AI_CF_SEED)
        }

        val famOut = engine.rankAndSelectCandidates(candidates, { SongTagMeta(languageCode = "L1") }, RecommendationMode.FAMILIAR, 20, pref, prefRepo, snap, random = Random(1))
        val balOut = engine.rankAndSelectCandidates(candidates, { SongTagMeta(languageCode = "L1") }, RecommendationMode.BALANCED, 20, pref, prefRepo, snap, random = Random(1))
        val disOut = engine.rankAndSelectCandidates(candidates, { SongTagMeta(languageCode = "L1") }, RecommendationMode.DISCOVERY, 20, pref, prefRepo, snap, random = Random(1))

        val famCount = famOut.count { it.id.startsWith("fam_") }
        val balCount = balOut.count { it.id.startsWith("fam_") }
        val disCount = disOut.count { it.id.startsWith("fam_") }

        assertTrue("熟悉模式已收藏回味应克制在 <= 20%（2~4 首），让位于更多未收藏曲目，实际=$famCount", famCount in 2..4)
        assertTrue("平衡模式已收藏回味应克制在 <= 10%（1~2 首），实际=$balCount", balCount in 1..2)
        assertTrue("熟悉模式熟歌数应高于平衡模式，fam=$famCount bal=$balCount", famCount > balCount)
        assertEquals("尝鲜模式应 0% 久违熟歌", 0, disCount)
    }

    @Test
    fun timeDecayFormulaAndCardRenovationSourceInvariantsHold() {
        val w0 = PersonalTasteProfileRepository.computeTimeDecayWeight(0L)
        val w45 = PersonalTasteProfileRepository.computeTimeDecayWeight(45L * PersonalTasteProfileRepository.DAY_MS)
        val w365 = PersonalTasteProfileRepository.computeTimeDecayWeight(365L * PersonalTasteProfileRepository.DAY_MS)
        assertEquals(1.0, w0, 1e-4)
        assertEquals(0.625, w45, 1e-4)
        assertTrue("长期底色下限应维持在 0.25 以上，实际=$w365", w365 >= 0.25 && w365 < 0.28)

        // 探针衰减校验
        assertEquals(1.0, PersonalTasteProfileRepository.computeProbeMultiplier(0), 1e-6)
        assertEquals(0.45, PersonalTasteProfileRepository.computeProbeMultiplier(1), 1e-6)
        assertEquals(0.2025, PersonalTasteProfileRepository.computeProbeMultiplier(2), 1e-6)

        // 源码架构校验：卡片翻新与设置偏好页严格无边框且移除 Sync 循环小图标
        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else dir.parentFile
        }
        val homeCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/home/HomeScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("HomeScreen 应包含迁移自 Windows 的黑胶封套组件 FmSleeveVinylStage", homeCode.contains("private fun FmSleeveVinylStage"))
        assertTrue("HomeScreen 应包含样式 C 极简三模式微点切换器", homeCode.contains("private fun PersonalFmModeMinimalPill"))
        assertFalse("猜你喜欢三模式切换按钮不得再包含 Sync 循环图标", homeCode.contains("Icons.Rounded.Sync"))

        val prefScreenCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/settings/SettingsRecommendationPreferenceScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("推荐偏好页严禁使用带边框的 FilterChip", prefScreenCode.contains("FilterChip("))
        assertFalse("推荐偏好页严禁使用 OutlinedButton", prefScreenCode.contains("OutlinedButton("))
        assertFalse("推荐偏好页严禁使用 .border(", prefScreenCode.contains(".border("))
    }

    @Test
    fun dailyRecommendHardBlockFilterDropsBlockedTracksAndPreservesAllowed() = kotlinx.coroutines.runBlocking {
        val prefRepo = RecommendationPreferenceRepository(null)
        val tagCache = SongTagMetadataCache(null)
        val engine = PersonalRecommendationEngine()

        // 屏蔽 DJ (S9=0)、现场 (N2=0)，英语仅降权 (25，不属于硬屏蔽)
        prefRepo.activateUser("u_daily", isLoggedIn = false)
        prefRepo.updateSongLangWeight("u_daily", SongLangTag.DJ, 0, musicRepo = null, isLoggedIn = false)
        prefRepo.updateSongLangWeight("u_daily", SongLangTag.LIVE, 0, musicRepo = null, isLoggedIn = false)
        prefRepo.updateSongLangWeight("u_daily", SongLangTag.ENGLISH, 25, musicRepo = null, isLoggedIn = false)
        prefRepo.addBlockedArtist("u_daily", "artist_blk", "拉黑歌手", musicRepo = null, sampleSong = null, isLoggedIn = false)

        val goodMandarin = Song(id = "d_cn", hash = String.format("%032x", 9001), title = "晴天", artist = "周杰伦")
        val reducedEnglish = Song(id = "d_en", hash = String.format("%032x", 9002), title = "Yellow", artist = "Coldplay")
        val blockedDj = Song(id = "d_dj", hash = String.format("%032x", 9003), title = "夜店狂欢 (DJ版)", artist = "某DJ")
        val blockedLive = Song(id = "d_live", hash = String.format("%032x", 9004), title = "演唱会 (Live)", artist = "某歌手")
        val blockedArtistSong = Song(id = "d_blk", hash = String.format("%032x", 9005), title = "普通歌名", artist = "拉黑歌手")

        val filtered = engine.filterDailyRecommendHardBlocked(
            songs = listOf(goodMandarin, reducedEnglish, blockedDj, blockedLive, blockedArtistSong),
            userId = "u_daily",
            musicRepo = null,
            preferenceRepo = prefRepo,
            tagCache = tagCache
        )

        assertEquals(listOf("d_cn", "d_en"), filtered.map { it.id })

        // 极端全被硬屏蔽时严格返回空列表，绝不向用户兜底放行已屏蔽/拉黑曲目
        val strictEmpty = engine.filterDailyRecommendHardBlocked(
            songs = listOf(blockedDj, blockedLive, blockedArtistSong),
            userId = "u_daily",
            musicRepo = null,
            preferenceRepo = prefRepo,
            tagCache = tagCache
        )
        assertTrue("极端全被硬屏蔽时绝不兜底放行，必须返回空列表", strictEmpty.isEmpty())
    }

    @Test
    fun albumCacheDoesNotPolluteTrackContentFlagsAndDailyRecommendPreservesAllTracks() {
        val tagCache = SongTagMetadataCache(null)
        val prefRepo = RecommendationPreferenceRepository(null)
        prefRepo.activateUser("u_iso", isLoggedIn = false)
        kotlinx.coroutines.runBlocking {
            prefRepo.updateSongLangWeight("u_iso", SongLangTag.LIVE, 0, musicRepo = null, isLoggedIn = false)
            prefRepo.updateSongLangWeight("u_iso", SongLangTag.INSTRUMENTAL, 0, musicRepo = null, isLoggedIn = false)
            prefRepo.updateSongLangWeight("u_iso", SongLangTag.ENGLISH, 0, musicRepo = null, isLoggedIn = false)
        }
        val pref = prefRepo.currentPreference("u_iso")

        // 1. 同专辑内一首 Live 曲写入缓存后，绝不能污染同专辑正常录音室单曲的 contentFlags
        val liveTrack = Song(
            id = "s_live",
            hash = String.format("%032x", 9101),
            title = "晴天 (Live)",
            artist = "周杰伦",
            album = "叶惠美 演唱会版",
            albumId = "alb_shared_01"
        )
        val studioTrack = Song(
            id = "s_studio",
            hash = String.format("%032x", 9102),
            title = "以父之名",
            artist = "周杰伦",
            album = "叶惠美 演唱会版",
            albumId = "alb_shared_01"
        )
        tagCache.put(
            liveTrack,
            SongTagMeta(
                languageCode = SongLangTag.MANDARIN.code,
                isInferredLanguage = false,
                contentFlags = setOf(SongLangTag.LIVE.code),
                rawLanguage = "国语"
            ),
            persist = false
        )
        val studioMeta = tagCache.resolveFast(studioTrack)
        assertEquals(SongLangTag.MANDARIN.code, studioMeta.languageCode)
        assertFalse("同专辑 Live 曲目的 contentFlags 不得串染至同专辑录音室单曲", SongLangTag.LIVE.code in studioMeta.contentFlags)
        assertFalse("专辑名包含演唱会字样的正常录音室单曲不应被硬屏蔽", prefRepo.isHardBlocked(studioTrack, studioMeta, pref))

        // 2. 专辑名或泛化标签包含“钢琴/BGM”的人声曲目不应误判为纯音乐；华语歌手英文标题无权威语种时不应误杀
        val pianoAlbumVocal = Song(
            id = "s_piano_alb",
            hash = String.format("%032x", 9103),
            title = "夜曲",
            artist = "周杰伦",
            album = "十一月的萧邦 钢琴精选"
        )
        val pianoFlags = SongTagMetadataCache.detectContentFlags(pianoAlbumVocal, rawLanguage = "国语", rawTags = listOf("钢琴", "伤感"))
        assertFalse("专辑名或泛标签含钢琴的人声歌曲不得误标纯音乐", SongLangTag.INSTRUMENTAL.code in pianoFlags)

        val chineseSingerEnglishTitle = Song(
            id = "s_gem_en",
            hash = String.format("%032x", 9104),
            title = "Bubble",
            artist = "G.E.M."
        )
        val inferredMeta = tagCache.resolveFast(chineseSingerEnglishTitle)
        assertFalse("未确认权威语种的英文标题华语歌手单曲不应因字符推断遭英语硬屏蔽误杀", prefRepo.isHardBlocked(chineseSingerEnglishTitle, inferredMeta, pref))

        // 3. 源码回归守卫：HomeViewModel 保持每日推荐原始完整 30 首（与桌面端一致），且 MusicRepository 补齐双通道容灾
        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else (dir.parentFile ?: dir)
        }
        val homeVmCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/viewmodel/HomeViewModel.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("HomeViewModel 不应对每日推荐执行客户端硬屏蔽删歌", homeVmCode.contains("filterDailyRecommendHardBlocked"))
        val musicRepoCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/data/kugou/MusicRepository.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("MusicRepository.dailyRecommend 应具备 platform=ios 备选通道", musicRepoCode.contains("\"platform\" to \"ios\""))
        assertTrue("MusicRepository.dailyRecommend 应具备 everyday_style_recommend 容灾通道", musicRepoCode.contains("/everydayrec.service/everyday_style_recommend"))
    }

    @Test
    fun multiChannelConsensusBoostAndLocalChannelRankNormalizationWorkTogether() {
        val prefRepo = RecommendationPreferenceRepository(null)
        val tasteRepo = PersonalTasteProfileRepository(null)
        val statsRepo = LocalListenStatsRepository(null)
        val tagCache = SongTagMetadataCache(null)
        val engine = PersonalRecommendationEngine()
        val pref = StructuredListeningPreference(mode = RecommendationMode.DISCOVERY)
        val snap = tasteRepo.buildScoringSnapshot("u_r1", statsRepo, emptyList(), emptyList(), tagCache, pref)

        // 1. 通道内局部相对排名归一化：后合并通道的第 0 首不受前通道长度（40 首）压制
        assertEquals(1.0, PersonalRecommendationEngine.computeSourceRankRatio(0, 1), 1e-6)
        assertEquals(1.0, PersonalRecommendationEngine.computeSourceRankRatio(0, 30), 1e-6)
        assertTrue(PersonalRecommendationEngine.computeSourceRankRatio(29, 30) >= 0.30)

        val localRankCandidates = mutableListOf<Pair<Song, PersonalRecommendationEngine.CandidateSource>>()
        for (i in 0 until 40) {
            val s = Song(
                id = "yd_$i",
                hash = String.format("%032x", 11000 + i),
                title = "前置通道曲_$i",
                artist = "前置歌手_$i"
            )
            localRankCandidates.add(s to PersonalRecommendationEngine.CandidateSource.YOUTH_DISCOVERY)
        }
        val lateChannelTop = Song(
            id = "style_top",
            hash = String.format("%032x", 11999),
            title = "风格通道榜首",
            artist = "风格歌手"
        )
        localRankCandidates.add(lateChannelTop to PersonalRecommendationEngine.CandidateSource.STYLE_REC)

        val localPicked = engine.rankAndSelectCandidates(
            candidates = localRankCandidates,
            metaResolver = { SongTagMeta(languageCode = "L1") },
            mode = RecommendationMode.DISCOVERY,
            size = 15,
            preference = pref,
            preferenceRepo = prefRepo,
            snapshot = snap,
            random = Random(11)
        )
        assertTrue(
            "后合并 STYLE_REC 通道首曲按通道局部排名归一化后应进入 Top 15，不被前 40 首长度压制",
            localPicked.any { it.id == "style_top" }
        )

        // 2. 多路共识加权：被 3 个通道共同命中的低先验曲目应获得 +0.36 共识加分并稳压单路高先验曲目，且去重只出现 1 次
        val soloHighPrior = Song(
            id = "solo_pfm",
            hash = String.format("%032x", 12001),
            title = "单路高先验",
            artist = "单路歌手"
        )
        val multiChannelHit = Song(
            id = "multi_hit",
            hash = String.format("%032x", 12002),
            title = "多路共识好歌",
            artist = "共识歌手"
        )
        val consensusCandidates = listOf(
            soloHighPrior to PersonalRecommendationEngine.CandidateSource.PERSONAL_FM,
            multiChannelHit to PersonalRecommendationEngine.CandidateSource.STYLE_REC,
            multiChannelHit to PersonalRecommendationEngine.CandidateSource.SINGLE_CARD,
            multiChannelHit to PersonalRecommendationEngine.CandidateSource.CONCEPT_AI
        )
        val top1 = engine.rankAndSelectCandidates(
            candidates = consensusCandidates,
            metaResolver = { SongTagMeta(languageCode = "L1") },
            mode = RecommendationMode.DISCOVERY,
            size = 1,
            preference = pref,
            preferenceRepo = prefRepo,
            snapshot = snap,
            random = Random(99)
        )
        assertEquals("3 路共识加权应使多路命中曲稳居第 1 位", listOf("multi_hit"), top1.map { it.id })

        val topAll = engine.rankAndSelectCandidates(
            candidates = consensusCandidates,
            metaResolver = { SongTagMeta(languageCode = "L1") },
            mode = RecommendationMode.DISCOVERY,
            size = 5,
            preference = pref,
            preferenceRepo = prefRepo,
            snapshot = snap,
            random = Random(99)
        )
        assertEquals("多路共识曲目去重后只能出现 1 次", 1, topAll.count { it.id == "multi_hit" })
        assertEquals(2, topAll.size)
    }

    @Test
    fun sameTrackDifferentHashDedupeAndUnplayableCopyrightFilteringHold() {
        val prefRepo = RecommendationPreferenceRepository(null)
        val tasteRepo = PersonalTasteProfileRepository(null)
        val statsRepo = LocalListenStatsRepository(null)
        val tagCache = SongTagMetadataCache(null)
        val engine = PersonalRecommendationEngine()
        val pref = StructuredListeningPreference(mode = RecommendationMode.BALANCED)
        val snap = tasteRepo.buildScoringSnapshot("u_r3", statsRepo, emptyList(), emptyList(), tagCache, pref)

        // 1. 同曲异版（不同 hash / 精选集括号修饰 / 破折号版本修饰 / Live 版）仅保留 1 首，且不误伤不同歌手同名歌与同歌手不同歌
        val studioOrig = Song(
            id = "qt_orig",
            hash = String.format("%032x", 13001),
            title = "晴天",
            artist = "周杰伦",
            album = "叶惠美"
        )
        val remasterDup = Song(
            id = "qt_remaster",
            hash = String.format("%032x", 13002),
            title = "晴天 (Remastered)",
            artist = "周杰伦",
            album = "周杰伦精选集"
        )
        val dashDup = Song(
            id = "qt_dash",
            hash = String.format("%032x", 13003),
            title = "晴天 - 精选版",
            artist = "周杰伦 / 特邀嘉宾",
            album = "十年精选"
        )
        val liveDup = Song(
            id = "qt_live",
            hash = String.format("%032x", 13004),
            title = "晴天 (Live)",
            artist = "周杰伦",
            album = "地表最强演唱会"
        )
        val diffArtistSameTitle = Song(
            id = "qt_other",
            hash = String.format("%032x", 13005),
            title = "晴天",
            artist = "另一位独立歌手",
            album = "独立单曲"
        )
        val sameArtistDiffSong = Song(
            id = "yq_orig",
            hash = String.format("%032x", 13006),
            title = "夜曲",
            artist = "周杰伦",
            album = "十一月的萧邦"
        )
        val copyrightBlocked = Song(
            id = "no_cr",
            hash = String.format("%032x", 13007),
            title = "无版权灰度曲",
            artist = "版权受限歌手",
            copyrightUnavailable = true
        )
        val emptyHashOnline = Song(
            id = "empty_hash",
            hash = "",
            title = "缺哈希不可播曲",
            artist = "空源歌手",
            playUrl = ""
        )
        val localPlayable = Song(
            id = "local_ok",
            hash = "",
            title = "本地珍藏曲",
            artist = "本地歌手",
            localUri = "content://media/external/audio/media/999"
        )

        val candidates = listOf(
            studioOrig to PersonalRecommendationEngine.CandidateSource.PERSONAL_FM,
            remasterDup to PersonalRecommendationEngine.CandidateSource.AI_CF_SEED,
            dashDup to PersonalRecommendationEngine.CandidateSource.STYLE_REC,
            liveDup to PersonalRecommendationEngine.CandidateSource.CONCEPT_AI,
            diffArtistSameTitle to PersonalRecommendationEngine.CandidateSource.YOUTH_PERSONAL,
            sameArtistDiffSong to PersonalRecommendationEngine.CandidateSource.YOUTH_PERSONAL,
            copyrightBlocked to PersonalRecommendationEngine.CandidateSource.PERSONAL_FM,
            emptyHashOnline to PersonalRecommendationEngine.CandidateSource.PERSONAL_FM,
            localPlayable to PersonalRecommendationEngine.CandidateSource.YOUTH_PERSONAL
        )

        val picked = engine.rankAndSelectCandidates(
            candidates = candidates,
            metaResolver = { SongTagMeta(languageCode = "L1") },
            mode = RecommendationMode.BALANCED,
            size = 10,
            preference = pref,
            preferenceRepo = prefRepo,
            snapshot = snap,
            random = Random(3)
        )

        val jayQtCount = picked.count {
            it.artist.startsWith("周杰伦") && PersonalRecommendationEngine.normalizeTrackTitleForDedupe(it.title) == "晴天"
        }
        assertEquals("同曲异版（不同 hash/括号/精选版/Live）应严格去重为 1 首", 1, jayQtCount)
        assertTrue("不同歌手同名曲不应被误杀", picked.any { it.id == "qt_other" })
        assertTrue("同歌手不同曲目不应被误杀", picked.any { it.id == "yq_orig" })
        assertTrue("无版权曲目应被过滤", picked.none { it.id == "no_cr" })
        assertTrue("非本地且无可用 hash/playUrl 曲目应被过滤", picked.none { it.id == "empty_hash" })
        assertTrue("本地有效音频曲目应被保留", picked.any { it.id == "local_ok" })

        // 2. 开启 Live 硬屏蔽时，先到场的 Live 版不得在去重阶段覆盖误杀后到场的录音室原版
        val prefBlockLive = pref.copy(songLangWeights = mapOf(SongLangTag.LIVE.code to 0))
        val liveFirstPicked = engine.rankAndSelectCandidates(
            candidates = listOf(
                liveDup to PersonalRecommendationEngine.CandidateSource.PERSONAL_FM,
                studioOrig to PersonalRecommendationEngine.CandidateSource.STYLE_REC
            ),
            metaResolver = { s ->
                if (s.id == "qt_live") SongTagMeta(languageCode = "L1", contentFlags = setOf(SongLangTag.LIVE.code))
                else SongTagMeta(languageCode = "L1")
            },
            mode = RecommendationMode.BALANCED,
            size = 5,
            preference = prefBlockLive,
            preferenceRepo = prefRepo,
            snapshot = snap,
            random = Random(5)
        )
        assertEquals("屏蔽 Live 时应过滤 Live 并保留同曲录音室原版", listOf("qt_orig"), liveFirstPicked.map { it.id })

        // 3. enrich 后二次严格过滤无版权/不可播/硬屏蔽条目，支持安全备选补位，且极端全拦截时严格返回空列表（绝不兜底放行）
        val backupOk1 = Song(id = "bak_1", hash = String.format("%032x", 13011), title = "补位好歌1", artist = "补位歌手1")
        val backupOk2 = Song(id = "bak_2", hash = String.format("%032x", 13012), title = "补位好歌2", artist = "补位歌手2")
        val enrichedResult = PersonalRecommendationEngine.filterSafePlayableSongs(
            enriched = listOf(studioOrig, copyrightBlocked, emptyHashOnline, diffArtistSameTitle),
            backupEnriched = listOf(remasterDup, backupOk1, backupOk2),
            targetSize = 4,
            isHardBlockedFn = { false }
        )
        assertEquals(
            "应过滤无版权/无源条目，跳过同曲异版并从备选补足至 4 首",
            listOf("qt_orig", "qt_other", "bak_1", "bak_2"),
            enrichedResult.map { it.id }
        )

        val allUnplayableFiltered = PersonalRecommendationEngine.filterSafePlayableSongs(
            enriched = listOf(copyrightBlocked, emptyHashOnline),
            backupEnriched = emptyList(),
            targetSize = 2,
            isHardBlockedFn = { false }
        )
        assertTrue("极端全不可播时必须严格返回空列表，绝不兜底放行无版权/不可播曲目", allUnplayableFiltered.isEmpty())

        val allHardBlockedFiltered = PersonalRecommendationEngine.filterSafePlayableSongs(
            enriched = listOf(studioOrig, diffArtistSameTitle),
            backupEnriched = emptyList(),
            targetSize = 2,
            isHardBlockedFn = { true }
        )
        assertTrue("极端全命中硬屏蔽时必须严格返回空列表，绝不兜底放行黑名单/屏蔽曲目", allHardBlockedFiltered.isEmpty())
    }

    @Test
    fun diversitySpacingScattersConsecutiveStyleAndSourceAndDiscoveryAvoidsHabitualStyles() {
        val engine = PersonalRecommendationEngine()

        // 1. 轻量流派/来源 MMR 打散：8 首按分数扎堆的同流派/同盲盒源候选应自动交错
        val rockMeta = SongTagMeta(languageCode = "L1", styleIds = setOf(StylePrefTag.ROCK.id))
        val jazzMeta = SongTagMeta(languageCode = "L1", styleIds = setOf(StylePrefTag.JAZZ.id))
        val clustered = buildList {
            for (i in 1..4) {
                val s = Song(
                    id = "rock_$i",
                    hash = String.format("%032x", 14000 + i),
                    title = "摇滚曲_$i",
                    artist = "摇滚乐队_$i",
                    coverUrl = "https://img.example.com/rock_$i.jpg"
                )
                add(
                    PersonalRecommendationEngine.ScoredCandidate(
                        song = s,
                        songKey = PersonalTasteProfileRepository.normalizeSongKey(s),
                        meta = rockMeta,
                        source = PersonalRecommendationEngine.CandidateSource.YOUTH_TAG_BLIND_BOX,
                        score = 2.0 - i * 0.1,
                        isFamiliarRediscovery = false,
                        isReducedLanguageProbe = false,
                        isHabitualArtist = false,
                        artistsLower = listOf("摇滚乐队_$i"),
                        trackDedupeKey = PersonalRecommendationEngine.normalizeTrackDedupeKey(s)
                    )
                )
            }
            for (i in 1..4) {
                val s = Song(
                    id = "jazz_$i",
                    hash = String.format("%032x", 14100 + i),
                    title = "爵士曲_$i",
                    artist = "爵士乐手_$i",
                    coverUrl = "https://img.example.com/jazz_$i.jpg"
                )
                add(
                    PersonalRecommendationEngine.ScoredCandidate(
                        song = s,
                        songKey = PersonalTasteProfileRepository.normalizeSongKey(s),
                        meta = jazzMeta,
                        source = PersonalRecommendationEngine.CandidateSource.YOUTH_DISCOVERY,
                        score = 1.5 - i * 0.1,
                        isFamiliarRediscovery = false,
                        isReducedLanguageProbe = false,
                        isHabitualArtist = false,
                        artistsLower = listOf("爵士乐手_$i"),
                        trackDedupeKey = PersonalRecommendationEngine.normalizeTrackDedupeKey(s)
                    )
                )
            }
        }
        val scattered = engine.enforceDiversitySpacing(clustered, minGap = 5)
        assertEquals(8, scattered.size)
        for (i in 0 until scattered.size - 1) {
            val prevIsRock = scattered[i].id.startsWith("rock_")
            val nextIsRock = scattered[i + 1].id.startsWith("rock_")
            assertNotEquals("相邻两首不应连续出现同流派且同盲盒源曲目 (idx=$i)", prevIsRock, nextIsRock)
        }

        // 1b. 同源降级校验：全部同源但不同流派时，降级允许同源但仍打散连续同流派
        val sameSourceTwoStyles = clustered.map {
            it.copy(source = PersonalRecommendationEngine.CandidateSource.YOUTH_TAG_BLIND_BOX)
        }
        val scatteredSameSource = engine.enforceDiversitySpacing(sameSourceTwoStyles, minGap = 5)
        for (i in 0 until scatteredSameSource.size - 1) {
            assertNotEquals(
                "同源场景应逐级降级并保持相邻曲风打散 (idx=$i)",
                scatteredSameSource[i].id.startsWith("rock_"),
                scatteredSameSource[i + 1].id.startsWith("rock_")
            )
        }

        // 2. 画像驱动曲风召回：平衡/熟悉回退画像 Top2；尝鲜模式排除常听高频 Top2 曲风组并保留 >= 3 组
        val snapshotWithHabitualStyles = TasteScoringSnapshot(
            userId = "u_r4",
            artistAffinity = emptyMap(),
            languageAffinity = mapOf("L1" to 1.0),
            // Top 2 高频：摇滚(2 -> everydayTagId 13)、民谣(10 -> everydayTagId 12)，次高频爵士(7 -> 14)
            styleAffinity = mapOf(
                StylePrefTag.ROCK.id to 1.0,
                StylePrefTag.FOLK.id to 0.85,
                StylePrefTag.JAZZ.id to 0.30
            ),
            currentSlot = ListenTimeSlot.EVENING,
            timeSlotEnabled = false,
            timeSlotDeltaByFeature = emptyMap(),
            artistPenalty = emptyMap(),
            probeRejectStreaks = emptyMap(),
            cooldownSongKeys = emptySet(),
            recentlyPlayed7dKeys = emptySet(),
            familiarRediscoveryCandidates = emptyList(),
            topTasteSeeds = emptyList(),
            habitualTopArtistsLower = emptySet(),
            summary = TasteProfileSummary()
        )

        // 2a. 平衡模式：显式勾选优先
        val explicitPref = StructuredListeningPreference(
            mode = RecommendationMode.BALANCED,
            enabledStyleIds = setOf(StylePrefTag.RNB.id)
        )
        assertEquals(
            "平衡模式应优先使用显式勾选曲风映射的 everydayTagId",
            StylePrefTag.RNB.everydayTagId,
            engine.resolveEverydayStyleTagArg(RecommendationMode.BALANCED, explicitPref, snapshotWithHabitualStyles, 0)
        )

        // 2b. 平衡/熟悉模式未显式勾选时，回退取 snapshot.styleAffinity Top 2（实测官方字母前缀 ID）
        val emptyStylePref = StructuredListeningPreference(mode = RecommendationMode.BALANCED)
        assertEquals(
            "未显式勾选曲风时应回退到画像 Top 2 曲风对应的官方字母 everydayTagId",
            "S11,S5",
            engine.resolveEverydayStyleTagArg(RecommendationMode.BALANCED, emptyStylePref, snapshotWithHabitualStyles, 0)
        )
        assertEquals(
            "熟悉模式未显式勾选曲风时同样应回退到画像 Top 2",
            "S11,S5",
            engine.resolveEverydayStyleTagArg(RecommendationMode.FAMILIAR, emptyStylePref, snapshotWithHabitualStyles, 0)
        )

        // 2c. 尝鲜模式（无显式曲风/加大语种时）避开常听高频 Top 2 组（S11=摇滚, S5=民谣），并遵守纯音乐/DJ 屏蔽
        val discoveryPref = StructuredListeningPreference(
            mode = RecommendationMode.DISCOVERY,
            songLangWeights = mapOf(
                SongLangTag.INSTRUMENTAL.code to 0,
                SongLangTag.DJ.code to 0
            )
        )
        val seenDiscoveryTags = LinkedHashSet<String>()
        for (batch in 0 until 20) {
            val tagArg = engine.resolveEverydayStyleTagArg(
                RecommendationMode.DISCOVERY,
                discoveryPref,
                snapshotWithHabitualStyles,
                batch
            )
            val parts = tagArg.split(",").filter { it.isNotBlank() }
            assertTrue("尝鲜曲风参数不应为空", parts.isNotEmpty())
            assertFalse("尝鲜模式应避开用户常听 Top 1 高频摇滚组(S11)，batch=$batch arg=$tagArg", "S11" in parts)
            assertFalse("尝鲜模式应避开用户常听 Top 2 高频民谣组(S5)，batch=$batch arg=$tagArg", "S5" in parts)
            assertFalse("屏蔽纯音乐时不得召回纯音乐组(S20)", "S20" in parts)
            assertFalse("屏蔽 DJ 时不得召回 DJ 组(S9)", "S9" in parts)
            seenDiscoveryTags.addAll(parts)
        }
        assertTrue("剔除高频舒适区与硬屏蔽后应保留至少 3 个跨流派探索组，实际=$seenDiscoveryTags", seenDiscoveryTags.size >= 3)
    }

    @Test
    fun quickSkipMinThreshold2500MsIgnoresAccidentalTapAnd4000MsTriggersPenaltyAndCooldown() {
        assertEquals(2_500L, PersonalTasteProfileRepository.QUICK_SKIP_MIN_MS)

        val tasteRepo = PersonalTasteProfileRepository(null)
        val statsRepo = LocalListenStatsRepository(null)
        val tagCache = SongTagMetadataCache(null)
        val pref = StructuredListeningPreference(
            mode = RecommendationMode.DISCOVERY,
            songLangWeights = mapOf(SongLangTag.ENGLISH.code to 25)
        )
        val nowMs = 1_850_000_000_000L

        // 1. 1_500ms 误触/快速翻歌：绝不触发秒切计数、歌手惩罚、30 天单曲冷却与探针拒绝收敛
        val accidentalSong = Song(
            id = "tap_skip",
            hash = String.format("%032x", 15001),
            title = "Accidental Tap",
            artist = "误触歌手",
            durationMs = 200_000L
        )
        repeat(3) {
            tasteRepo.recordListenSignal(
                userId = "u_r5",
                song = accidentalSong,
                meta = SongTagMeta(languageCode = SongLangTag.ENGLISH.code, isInferredLanguage = false),
                playedMs = 1_500L,
                durationMs = 200_000L,
                isFromPersonalFm = true,
                isNaturalComplete = false,
                isRepeat = false,
                isManualSkip = true,
                isReducedLanguageProbe = true,
                nowMs = nowMs
            )
        }

        val afterAccidentalSnap = tasteRepo.buildScoringSnapshot("u_r5", statsRepo, emptyList(), emptyList(), tagCache, pref, nowMs = nowMs)
        assertEquals("1.5s 误触切歌不应记入秒切次数", 0, afterAccidentalSnap.summary.quickSkipCount)
        assertFalse("1.5s 误触切歌不应触发歌手惩罚", afterAccidentalSnap.artistPenalty.containsKey("误触歌手"))
        assertFalse(
            "1.5s 误触切歌不应触发 30 天单曲冷却",
            PersonalTasteProfileRepository.normalizeSongKey(accidentalSong) in afterAccidentalSnap.cooldownSongKeys
        )
        assertEquals(0, afterAccidentalSnap.probeRejectStreaks[SongLangTag.ENGLISH.code] ?: 0)

        // 2. 4_000ms 真实主动秒切：正常触发秒切计数、歌手降权、30 天单曲冷却与探针拒绝收敛
        val realSkipSong = Song(
            id = "real_skip",
            hash = String.format("%032x", 15002),
            title = "Real Quick Skip",
            artist = "真实秒切歌手",
            durationMs = 200_000L
        )
        tasteRepo.recordListenSignal(
            userId = "u_r5",
            song = realSkipSong,
            meta = SongTagMeta(languageCode = SongLangTag.ENGLISH.code, isInferredLanguage = false),
            playedMs = 4_000L,
            durationMs = 200_000L,
            isFromPersonalFm = true,
            isNaturalComplete = false,
            isRepeat = false,
            isManualSkip = true,
            isReducedLanguageProbe = true,
            nowMs = nowMs
        )

        val afterRealSkipSnap = tasteRepo.buildScoringSnapshot("u_r5", statsRepo, emptyList(), emptyList(), tagCache, pref, nowMs = nowMs)
        assertEquals("4s 主动秒切应正常记入秒切次数", 1, afterRealSkipSnap.summary.quickSkipCount)
        assertTrue("4s 主动秒切应触发歌手惩罚", (afterRealSkipSnap.artistPenalty["真实秒切歌手"] ?: 0.0) > 0.0)
        assertTrue(
            "4s 主动秒切应触发 30 天单曲冷却",
            PersonalTasteProfileRepository.normalizeSongKey(realSkipSong) in afterRealSkipSnap.cooldownSongKeys
        )
        assertEquals(1, afterRealSkipSnap.probeRejectStreaks[SongLangTag.ENGLISH.code] ?: 0)

        // 3. 校验云端桥接门槛与 2.5s 下限对齐
        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else (dir.parentFile ?: dir)
        }
        val bridgeCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/data/recommendation/PersonalFmFeedbackBridge.kt")
            .readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "PersonalFmFeedbackBridge 云端回传门槛应与 PersonalTasteProfileRepository.QUICK_SKIP_MIN_MS 对齐",
            bridgeCode.contains("PersonalTasteProfileRepository.QUICK_SKIP_MIN_MS")
        )
    }

    @Test
    fun contextAnchorSongAppliesToNonDiscoveryModesAndRespectsBlacklist() {
        val engine = PersonalRecommendationEngine()
        val seedSong = Song(id = "seed_1", hash = String.format("%032x", 16001), title = "长期种子", artist = "常听歌手")
        val contextSong = Song(id = "ctx_1", hash = String.format("%032x", 16002), title = "当前续播曲", artist = "上下文歌手")

        assertEquals(
            "平衡模式应优先使用未拉黑的上下文续播锚点",
            contextSong,
            engine.resolvePersonalFmPrimaryAnchor(RecommendationMode.BALANCED, contextSong, listOf(seedSong))
        )
        assertEquals(
            "熟悉模式应优先使用未拉黑的上下文续播锚点",
            contextSong,
            engine.resolvePersonalFmPrimaryAnchor(RecommendationMode.FAMILIAR, contextSong, listOf(seedSong))
        )
        assertNull(
            "尝鲜模式不应注入上下文锚点",
            engine.resolvePersonalFmPrimaryAnchor(RecommendationMode.DISCOVERY, contextSong, listOf(seedSong))
        )

        LocalBlacklistFilter.addSong(contextSong)
        assertEquals(
            "上下文锚点被拉黑时应自动回退至长期种子首曲",
            seedSong,
            engine.resolvePersonalFmPrimaryAnchor(RecommendationMode.BALANCED, contextSong, listOf(seedSong))
        )
    }

    @Test
    fun boostedMinorityLanguagesMeet50PercentDiscoveryQuotaAndProtectRarityWhenMandarinAlsoBoosted() {
        val prefRepo = RecommendationPreferenceRepository(null)
        val engine = PersonalRecommendationEngine()

        // 模拟重度华语用户（L1=1.0 亲和，L3/L4=0.0 亲和）
        val heavyMandarinSnapshot = TasteScoringSnapshot(
            userId = "u_jpkr",
            artistAffinity = emptyMap(),
            languageAffinity = mapOf("L1" to 1.0, "L3" to 0.0, "L4" to 0.0),
            styleAffinity = mapOf(StylePrefTag.POP.id to 1.0),
            currentSlot = ListenTimeSlot.EVENING,
            timeSlotEnabled = false,
            timeSlotDeltaByFeature = emptyMap(),
            artistPenalty = emptyMap(),
            probeRejectStreaks = emptyMap(),
            cooldownSongKeys = emptySet(),
            recentlyPlayed7dKeys = emptySet(),
            familiarRediscoveryCandidates = emptyList(),
            topTasteSeeds = emptyList(),
            habitualTopArtistsLower = emptySet(),
            summary = TasteProfileSummary()
        )

        val candidates = mutableListOf<PersonalRecommendationEngine.RecallCandidate>()
        val metaMap = HashMap<String, SongTagMeta>()
        // 30 首 4 路共识国语热歌（模拟云端回音室）
        for (i in 1..30) {
            val s = Song(id = "cn_$i", hash = String.format("%032x", 21000 + i), title = "国语热歌_$i", artist = "华语歌手_$i")
            candidates.add(
                PersonalRecommendationEngine.RecallCandidate(
                    song = s,
                    source = PersonalRecommendationEngine.CandidateSource.PERSONAL_FM,
                    sourceRankRatio = 1.0 - i * 0.01,
                    channelHitCount = 4
                )
            )
            metaMap[s.id] = SongTagMeta(languageCode = "L1", isInferredLanguage = false, styleIds = setOf(StylePrefTag.POP.id))
        }
        // 12 首单路定向日语歌 + 12 首单路定向韩语歌
        for (i in 1..12) {
            val jp = Song(id = "jp_$i", hash = String.format("%032x", 22000 + i), title = "brave heart $i", artist = "JP Artist $i")
            candidates.add(
                PersonalRecommendationEngine.RecallCandidate(
                    song = jp,
                    source = PersonalRecommendationEngine.CandidateSource.TARGETED_LANG_REC,
                    sourceRankRatio = 0.65 - i * 0.02,
                    channelHitCount = 1,
                    channelLanguageHint = "L3"
                )
            )
            metaMap[jp.id] = SongTagMeta(languageCode = "L3", isInferredLanguage = false)

            val kr = Song(id = "kr_$i", hash = String.format("%032x", 23000 + i), title = "I NEED U $i", artist = "KR Group $i")
            candidates.add(
                PersonalRecommendationEngine.RecallCandidate(
                    song = kr,
                    source = PersonalRecommendationEngine.CandidateSource.TARGETED_LANG_REC,
                    sourceRankRatio = 0.65 - i * 0.02,
                    channelHitCount = 1,
                    channelLanguageHint = "L4"
                )
            )
            metaMap[kr.id] = SongTagMeta(languageCode = "L4", isInferredLanguage = false)
        }

        // 1. L3=100, L4=100, L1=50：尝鲜模式应保底 >= 10/20 (50%) 日韩，且保留默认国语空间（不退化为 0 首）
        val prefJpKr = StructuredListeningPreference(
            mode = RecommendationMode.DISCOVERY,
            songLangWeights = mapOf("L1" to 50, "L3" to 100, "L4" to 100)
        )
        val pickedDis = engine.rankAndSelectRecallCandidates(
            candidates = candidates,
            metaResolver = { metaMap[it.id]!! },
            mode = RecommendationMode.DISCOVERY,
            size = 20,
            preference = prefJpKr,
            preferenceRepo = prefRepo,
            snapshot = heavyMandarinSnapshot,
            random = Random(2026)
        )
        val jpCount = pickedDis.count { it.id.startsWith("jp_") }
        val krCount = pickedDis.count { it.id.startsWith("kr_") }
        val cnCount = pickedDis.count { it.id.startsWith("cn_") }
        assertEquals(20, pickedDis.size)
        assertTrue("尝鲜模式加大日韩总保底应 >= 10/20 (50%)，实际 jp=$jpCount kr=$krCount", jpCount + krCount >= 10)
        assertTrue("日语与韩语应均衡轮转各 >= 4 首，实际 jp=$jpCount kr=$krCount", jpCount >= 4 && krCount >= 4)
        assertTrue("保留 L1=50 默认时应保留约 30%(>=5) 默认语种听感空间，实际 cn=$cnCount", cnCount >= 5)

        // 验证可解释推荐理由轻标签
        val sampleJp = pickedDis.first { it.id.startsWith("jp_") }
        assertTrue("日语加大探索曲目应生成可读理由标签，实际=${engine.reasonForSong(sampleJp)}", engine.reasonForSong(sampleJp).contains("日语"))

        // 2. 平衡模式应保底 >= 6/20 (30%)，熟悉模式应保底 >= 4/20 (20%)
        val pickedBal = engine.rankAndSelectRecallCandidates(
            candidates = candidates,
            metaResolver = { metaMap[it.id]!! },
            mode = RecommendationMode.BALANCED,
            size = 20,
            preference = prefJpKr.copy(mode = RecommendationMode.BALANCED),
            preferenceRepo = prefRepo,
            snapshot = heavyMandarinSnapshot,
            random = Random(2026)
        )
        assertTrue("平衡模式加大日韩应 >= 6/20 (30%)，实际=${pickedBal.count { !it.id.startsWith("cn_") }}", pickedBal.count { !it.id.startsWith("cn_") } >= 6)

        val pickedFam = engine.rankAndSelectRecallCandidates(
            candidates = candidates,
            metaResolver = { metaMap[it.id]!! },
            mode = RecommendationMode.FAMILIAR,
            size = 20,
            preference = prefJpKr.copy(mode = RecommendationMode.FAMILIAR),
            preferenceRepo = prefRepo,
            snapshot = heavyMandarinSnapshot,
            random = Random(2026)
        )
        assertTrue("熟悉模式加大日韩应 >= 4/20 (20%)，实际=${pickedFam.count { !it.id.startsWith("cn_") }}", pickedFam.count { !it.id.startsWith("cn_") } >= 4)

        // 3. 同时把 L1=100, L3=100, L4=100：逆历史亲和权重必须保护少听语种 L3/L4 不被高亲和 L1 吞没
        val prefAllThree = StructuredListeningPreference(
            mode = RecommendationMode.DISCOVERY,
            songLangWeights = mapOf("L1" to 100, "L3" to 100, "L4" to 100)
        )
        val pickedThree = engine.rankAndSelectRecallCandidates(
            candidates = candidates,
            metaResolver = { metaMap[it.id]!! },
            mode = RecommendationMode.DISCOVERY,
            size = 20,
            preference = prefAllThree,
            preferenceRepo = prefRepo,
            snapshot = heavyMandarinSnapshot,
            random = Random(77)
        )
        val jp3 = pickedThree.count { it.id.startsWith("jp_") }
        val kr3 = pickedThree.count { it.id.startsWith("kr_") }
        assertTrue("L1/L3/L4 同为 100 时少听语种仍应获得显著探索席位，实际 jp=$jp3 kr=$kr3", jp3 >= 4 && kr3 >= 4)
    }

    @Test
    fun officialAlphaTagIdsCloudLangSyncAndMetadataHintGuardHold() {
        // 1. 所有 StylePrefTag.everydayTagId 必须使用官方字母前缀（不再传无效纯数字）
        val alphaRegex = Regex("^[SLMC]\\d+$")
        for (tag in StylePrefTag.entries) {
            assertTrue("曲风 ${tag.label} 的 everydayTagId=${tag.everydayTagId} 应为字母前缀格式", alphaRegex.matches(tag.everydayTagId))
        }

        // 2. toCloudLangJson 正确映射 L1->1, L5->2, L2->4, L3->5, L4->6 且保留未知云端键
        val pref = StructuredListeningPreference(
            mode = RecommendationMode.DISCOVERY,
            songLangWeights = mapOf("L1" to 50, "L3" to 100, "L4" to 100, "L5" to 25, "L2" to 0),
            langRaw = """{"99":80}""",
            enabledStyleIds = setOf(StylePrefTag.ACG.id)
        )
        val langJson = pref.toCloudLangJson()
        assertTrue(langJson.contains("\"1\":50"))
        assertTrue(langJson.contains("\"2\":25"))
        assertTrue(langJson.contains("\"4\":0"))
        assertTrue(langJson.contains("\"5\":100"))
        assertTrue(langJson.contains("\"6\":100"))
        assertTrue("应保留未知云端基础语种键", langJson.contains("\"99\":80"))

        // 3. 尝鲜模式不再跳过显式勾选曲风（如 ACG -> S10）
        val engine = PersonalRecommendationEngine()
        val emptySnap = PersonalTasteProfileRepository(null).buildScoringSnapshot(
            "u_alpha", LocalListenStatsRepository(null), emptyList(), emptyList(), SongTagMetadataCache(null), pref
        )
        val disArg = engine.resolveEverydayStyleTagArg(RecommendationMode.DISCOVERY, pref, emptySnap, batchIdx = 0)
        assertTrue("尝鲜模式应包含显式勾选的 ACG(S10)，实际=$disArg", disArg.split(",").contains("S10"))

        // 4. 词边界防误标：Trap 不应误 hit rap(嘻哈)，Lollipop 不应误 hit pop，Adjust 不应误 hit dj
        assertTrue(StylePrefTag.matchLabelsFromRawTags(listOf("Trap", "Lollipop", "Adjust", "Soulmate")).isEmpty())
        assertTrue(StylePrefTag.HIPHOP.id in StylePrefTag.matchLabelsFromRawTags(listOf("Hip-Hop", "说唱")))
        assertTrue(StylePrefTag.ACG.id in StylePrefTag.matchLabelsFromRawTags(listOf("Anime", "二次元")))

        // 5. SongTagMetadataCache：优先消费随曲 song.language；channelLanguageHint 挽救英文/纯汉字日韩标题；Chinese Ver. 不被误标 L4
        val cache = SongTagMetadataCache(null)
        val embeddedJp = Song(id = "e_jp", hash = String.format("%032x", 24001), title = "Idol", artist = "YOASOBI", language = "日语")
        val embeddedMeta = cache.resolveFast(embeddedJp)
        assertEquals("L3", embeddedMeta.languageCode)
        assertFalse("随曲下发 song.language 应视为已确认权威语种", embeddedMeta.isInferredLanguage)

        val kanjiJp = Song(id = "k_jp", hash = String.format("%032x", 24002), title = "打上花火", artist = "DAOKO")
        val kanjiMeta = cache.resolveFast(kanjiJp, channelLanguageHint = "L3")
        assertEquals("来源先验应挽救纯汉字日语标题不被误判 L1", "L3", kanjiMeta.languageCode)

        val trapCn = Song(id = "trap_cn", hash = String.format("%032x", 24003), title = "Trap (Chinese Ver.)", artist = "Henry")
        val trapMeta = cache.resolveFast(trapCn, channelLanguageHint = "L4")
        assertEquals("显式 (Chinese Ver.) 必须识别为国语 L1，不得被 S16 先验误标韩语", "L1", trapMeta.languageCode)
        assertFalse(trapMeta.isInferredLanguage)
    }

    @Test
    fun dislikeRollbackProbeDecayDiscountedBanditAndMmrLanguageInterleavingHold() {
        val tasteRepo = PersonalTasteProfileRepository(null)
        val statsRepo = LocalListenStatsRepository(null)
        val tagCache = SongTagMetadataCache(null)
        val engine = PersonalRecommendationEngine()
        val nowMs = 1_900_000_000_000L

        val pref = StructuredListeningPreference(
            mode = RecommendationMode.DISCOVERY,
            songLangWeights = mapOf("L2" to 25, "L3" to 100)
        )
        val enSong = Song(id = "rb_en", hash = String.format("%032x", 25001), title = "Roll Me Back", artist = "Undo Artist")
        val enMeta = SongTagMeta(languageCode = "L2", isInferredLanguage = false, styleIds = setOf(StylePrefTag.ROCK.id))

        // 1. 显式不喜欢 -> 365 天冷却 + 歌手惩罚 + 探针拒绝 +2 -> 撤销后完整回滚
        tasteRepo.recordExplicitDislike("u_p2", enSong, enMeta, isArtistDislike = false, isReducedLanguageProbe = true, nowMs = nowMs)
        val afterDislike = tasteRepo.buildScoringSnapshot("u_p2", statsRepo, emptyList(), emptyList(), tagCache, pref, nowMs = nowMs)
        assertTrue(PersonalTasteProfileRepository.normalizeSongKey(enSong) in afterDislike.cooldownSongKeys)
        assertTrue((afterDislike.artistPenalty["undo artist"] ?: 0.0) > 0.0)
        assertEquals(2, afterDislike.probeRejectStreaks["L2"] ?: 0)

        tasteRepo.rollbackExplicitDislike("u_p2", enSong, enMeta, isArtistDislike = false, isReducedLanguageProbe = true, nowMs = nowMs + 1_000L)
        val afterRollback = tasteRepo.buildScoringSnapshot("u_p2", statsRepo, emptyList(), emptyList(), tagCache, pref, nowMs = nowMs + 1_000L)
        assertFalse("撤销不喜欢后应移除 365 天冷却", PersonalTasteProfileRepository.normalizeSongKey(enSong) in afterRollback.cooldownSongKeys)
        assertEquals(0.0, afterRollback.artistPenalty["undo artist"] ?: 0.0, 1e-6)
        assertEquals("撤销不喜欢后探针拒绝计数应回滚", 0, afterRollback.probeRejectStreaks["L2"] ?: 0)

        // 2. 探针连续拒绝每 7 天自然回暖 -1
        assertEquals(3, PersonalTasteProfileRepository.computeDecayedProbeStreak(3, nowMs, nowMs + 6L * PersonalTasteProfileRepository.DAY_MS))
        assertEquals(2, PersonalTasteProfileRepository.computeDecayedProbeStreak(3, nowMs, nowMs + 7L * PersonalTasteProfileRepository.DAY_MS))
        assertEquals(0, PersonalTasteProfileRepository.computeDecayedProbeStreak(3, nowMs, nowMs + 21L * PersonalTasteProfileRepository.DAY_MS))

        // 3. 折扣汤普森采样 Beta 臂：正向完播抬升后验均值，14 天后证据减半回落向均匀先验 (1.5, 1.5)，且 FM 正向记录补齐 styleAffinity
        val jpAcg = Song(id = "jp_acg", hash = String.format("%032x", 25002), title = "夜に駆ける", artist = "YOASOBI", durationMs = 200_000L)
        val jpMeta = SongTagMeta(languageCode = "L3", isInferredLanguage = false, styleIds = setOf(StylePrefTag.ACG.id))
        tagCache.put(jpAcg, jpMeta, persist = false)
        repeat(4) { i ->
            tasteRepo.recordListenSignal(
                userId = "u_p2",
                song = jpAcg,
                meta = jpMeta,
                playedMs = 195_000L,
                durationMs = 200_000L,
                isFromPersonalFm = true,
                isNaturalComplete = true,
                isRepeat = false,
                isManualSkip = false,
                nowMs = nowMs + i * 60_000L
            )
        }
        val warmSnap = tasteRepo.buildScoringSnapshot("u_p2", statsRepo, emptyList(), emptyList(), tagCache, pref, nowMs = nowMs + 300_000L)
        assertTrue("recentFmPositives 必须累加 styleAffinity", (warmSnap.styleAffinity[StylePrefTag.ACG.id] ?: 0.0) > 0.0)
        val jpArm = warmSnap.banditArmParams["lang:L3"]
        assertNotNull("应记录日语 Beta 探索臂", jpArm)
        assertTrue("连续完播后日语 Beta alpha 应显著高于 beta", jpArm!!.first > jpArm.second + 2.0)
        assertTrue("画像摘要应展示探索升温标签", warmSnap.summary.warmingUpExplorations.contains("日语"))

        val armAfter14d = PersonalTasteProfileRepository.computeDiscountedBanditArm(
            BetaBanditArm(alpha = 5.5, beta = 1.5, lastUpdatedMs = nowMs),
            nowMs + 14L * PersonalTasteProfileRepository.DAY_MS
        )
        assertEquals("14 天半衰期后超出先验的证据应衰减为一半 (1.5 + 4.0*0.5 = 3.5)", 3.5, armAfter14d.first, 1e-3)

        val rng = Random(123)
        val highMean = (1..200).map { PersonalRecommendationEngine.sampleBeta(8.0, 1.5, rng) }.average()
        val lowMean = (1..200).map { PersonalRecommendationEngine.sampleBeta(1.5, 8.0, rng) }.average()
        assertTrue("Beta 采样高成功臂均值应显著高于高失败臂，high=$highMean low=$lowMean", highMean > 0.75 && lowMean < 0.25)

        // 4. 四维 MMR 语种连播打散：10 首高分 L1 + 10 首低分 L3 重排后最大连续同语种 <= 2
        val mixedPool = buildList {
            for (i in 1..10) {
                val cn = Song(id = "m_cn_$i", hash = String.format("%032x", 26000 + i), title = "国语_$i", artist = "华语_$i", coverUrl = "https://c/$i.jpg")
                add(
                    PersonalRecommendationEngine.ScoredCandidate(
                        song = cn,
                        songKey = PersonalTasteProfileRepository.normalizeSongKey(cn),
                        meta = SongTagMeta(languageCode = "L1"),
                        source = PersonalRecommendationEngine.CandidateSource.PERSONAL_FM,
                        score = 2.5 - i * 0.02,
                        isFamiliarRediscovery = false,
                        isReducedLanguageProbe = false,
                        isHabitualArtist = false,
                        artistsLower = listOf("华语_$i")
                    )
                )
            }
            for (i in 1..10) {
                val jp = Song(id = "m_jp_$i", hash = String.format("%032x", 27000 + i), title = "日语_$i", artist = "日本_$i", coverUrl = "https://j/$i.jpg")
                add(
                    PersonalRecommendationEngine.ScoredCandidate(
                        song = jp,
                        songKey = PersonalTasteProfileRepository.normalizeSongKey(jp),
                        meta = SongTagMeta(languageCode = "L3"),
                        source = PersonalRecommendationEngine.CandidateSource.TARGETED_LANG_REC,
                        score = 1.6 - i * 0.02,
                        isFamiliarRediscovery = false,
                        isReducedLanguageProbe = false,
                        isHabitualArtist = false,
                        artistsLower = listOf("日本_$i")
                    )
                )
            }
        }
        val mmrOut = engine.enforceMmrDiversitySpacing(mixedPool, minGap = 5, mode = RecommendationMode.DISCOVERY)
        var maxStreak = 1
        var curStreak = 1
        for (i in 1 until mmrOut.size) {
            if (mmrOut[i].meta.languageCode == mmrOut[i - 1].meta.languageCode) {
                curStreak++
                if (curStreak > maxStreak) maxStreak = curStreak
            } else {
                curStreak = 1
            }
        }
        assertTrue("10 L1 + 10 L3 经 MMR 重排后最大连续同语种应 <= 2，实际=$maxStreak", maxStreak <= 2)

        // 5. 关键源码守卫：无硬屏蔽兜底击穿、KG-TID=238、DISCOVERY card_id=4、车机统一主引擎、缓存假命中修复
        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else (dir.parentFile ?: dir)
        }
        val homeVmCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/viewmodel/HomeViewModel.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("HomeViewModel 严禁 .ifEmpty { fallbackRaw } 击穿硬屏蔽", homeVmCode.contains(".ifEmpty { fallbackRaw }"))
        assertFalse("HomeViewModel 严禁 .ifEmpty { cachedFm } 击穿硬屏蔽", homeVmCode.contains(".ifEmpty { cachedFm }"))
        assertFalse("HomeViewModel 严禁 .ifEmpty { fallbackPoolRaw } 击穿硬屏蔽", homeVmCode.contains(".ifEmpty { fallbackPoolRaw }"))

        val prefApiCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/data/kugou/KugouListenRankAndPrefApi.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("/kmr/v2/audio 应使用官方 KG-TID=238", prefApiCode.contains("\"KG-TID\" to \"238\""))

        val tagCacheCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/data/recommendation/SongTagMetadataCache.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("SongTagMetadataCache 不应因 styleIds.isNotEmpty() 跳过未确认语种云端查询", tagCacheCode.contains("cached.hasConfirmedLanguage() || cached.styleIds.isNotEmpty()"))

        val carCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/service/CarMediaLibraryHelper.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("CarMediaLibraryHelper 应统一收口至主推荐引擎", carCode.contains("recommendationEngine.recommendPersonalFm"))

        // 6. 实机回归守卫：5 个人声语种全「加大」仅剩纯音乐「默认」时，纯音乐队尾不超过 2 首；短视频片段降权生效
        assertTrue(PersonalRecommendationEngine.isShortSnippetTrack(Song(id = "sp1", title = "光 (23秒片段)", artist = "某人")))
        assertTrue(PersonalRecommendationEngine.isShortSnippetTrack(Song(id = "sp2", title = "山海 (28秒合唱版片段)", artist = "某人")))
        assertTrue(PersonalRecommendationEngine.isShortSnippetTrack(Song(id = "sp3", title = "正常标题", artist = "某人", durationMs = 25_000L)))
        assertFalse(PersonalRecommendationEngine.isShortSnippetTrack(Song(id = "sp4", title = "正常完整曲", artist = "某人", durationMs = 210_000L)))
        assertFalse(PersonalRecommendationEngine.isShortSnippetTrack(Song(id = "sp5", title = "未知时长", artist = "某人", durationMs = 0L)))

        val prefAllVocalBoosted = StructuredListeningPreference(
            mode = RecommendationMode.DISCOVERY,
            songLangWeights = mapOf("L1" to 100, "L5" to 100, "L2" to 100, "L3" to 100, "L4" to 100, "L6" to 50)
        )
        val vocalAndInstCandidates = mutableListOf<PersonalRecommendationEngine.RecallCandidate>()
        val vocalInstMeta = HashMap<String, SongTagMeta>()
        val vocalLangs = listOf("L1", "L5", "L2", "L3", "L4")
        vocalLangs.forEachIndexed { li, lc ->
            for (i in 1..6) {
                val s = Song(id = "${lc}_$i", hash = String.format("%032x", 28000 + li * 20 + i), title = "${lc}歌_$i", artist = "${lc}歌手_$i")
                vocalAndInstCandidates.add(PersonalRecommendationEngine.RecallCandidate(s, PersonalRecommendationEngine.CandidateSource.TARGETED_LANG_REC, 0.8))
                vocalInstMeta[s.id] = SongTagMeta(languageCode = lc, isInferredLanguage = false)
            }
        }
        for (i in 1..10) {
            val s = Song(id = "L6_$i", hash = String.format("%032x", 29000 + i), title = "纯音乐_$i", artist = "器乐_$i")
            vocalAndInstCandidates.add(PersonalRecommendationEngine.RecallCandidate(s, PersonalRecommendationEngine.CandidateSource.YOUTH_DISCOVERY, 0.9))
            vocalInstMeta[s.id] = SongTagMeta(languageCode = "L6", isInferredLanguage = false)
        }
        val pickedAllVocal = engine.rankAndSelectRecallCandidates(
            candidates = vocalAndInstCandidates,
            metaResolver = { vocalInstMeta[it.id]!! },
            mode = RecommendationMode.DISCOVERY,
            size = 20,
            preference = prefAllVocalBoosted,
            preferenceRepo = RecommendationPreferenceRepository(null),
            snapshot = warmSnap,
            random = Random(31)
        )
        val instCount = pickedAllVocal.count { it.id.startsWith("L6_") }
        assertTrue("5 个人声语种全加大仅剩纯音乐默认时，纯音乐应被限制在 <= 2 首，实际=$instCount", instCount <= 2)
    }

    @Test
    fun tasteResetClearsAllImplicitAndPreResetSignalsAndStartsCleanSlate() {
        val tasteRepo = PersonalTasteProfileRepository(null)
        val statsRepo = LocalListenStatsRepository(null)
        val tagCache = SongTagMetadataCache(null)
        val pref = StructuredListeningPreference()
        val nowMs = 1_850_000_000_000L
        val oldMs = nowMs - 5L * PersonalTasteProfileRepository.DAY_MS

        val oldLiked = (1..5).map { i ->
            val s = Song(id = "old_like_$i", hash = String.format("%032x", 31000 + i), title = "旧日收藏_$i", artist = "旧歌手_$i", durationMs = 210_000L, language = "国语")
            statsRepo.recordPlay("u_reset", s, playedMs = 200_000L, nowMs = oldMs + i * 60_000L)
            statsRepo.recordPlay("u_reset", s, playedMs = 200_000L, nowMs = oldMs + 3600_000L + i * 60_000L)
            tasteRepo.recordListenSignal(
                userId = "u_reset",
                song = s,
                meta = SongTagMeta(languageCode = "L1", styleIds = setOf(StylePrefTag.POP.id), isInferredLanguage = false),
                playedMs = 200_000L,
                durationMs = 210_000L,
                isFromPersonalFm = true,
                isNaturalComplete = true,
                isRepeat = false,
                isManualSkip = false,
                nowMs = oldMs + 7200_000L + i * 60_000L
            )
            s
        }

        val beforeReset = tasteRepo.buildScoringSnapshot("u_reset", statsRepo, oldLiked, emptyList(), tagCache, pref, nowMs = nowMs)
        assertFalse("重置前不应处于清零态", beforeReset.isTasteResetClean)
        assertFalse("重置前摘要不应标记清零态", beforeReset.summary.isResetCleanSlate)
        assertTrue("重置前应有常听歌手总结", beforeReset.summary.topArtists.isNotEmpty())
        assertTrue("重置前应有语种分布", beforeReset.summary.languageShares.isNotEmpty())
        assertTrue("重置前应记录正向习惯次数", beforeReset.summary.trackedPositiveCount > 0)

        val prevResetVersion = tasteRepo.resetVersion.value
        tasteRepo.resetImplicitWeights("u_reset", nowMs = nowMs)
        assertEquals("重置应递增 resetVersion 以通知推荐池刷新", prevResetVersion + 1L, tasteRepo.resetVersion.value)

        val afterReset = tasteRepo.buildScoringSnapshot("u_reset", statsRepo, oldLiked, emptyList(), tagCache, pref, nowMs = nowMs + 1_000L)
        assertTrue("重置后快照应标记为洁净清零态", afterReset.isTasteResetClean)
        assertTrue("重置后摘要应标记 isResetCleanSlate", afterReset.summary.isResetCleanSlate)
        assertTrue("重置后常听歌手应清空", afterReset.summary.topArtists.isEmpty())
        assertTrue("重置后语种总结应清空", afterReset.summary.languageShares.isEmpty())
        assertTrue("重置后探索升温列表应清空", afterReset.summary.warmingUpExplorations.isEmpty())
        assertEquals("重置后正向听歌计数应归零", 0, afterReset.summary.trackedPositiveCount)
        assertEquals("重置后秒切计数应归零", 0, afterReset.summary.quickSkipCount)
        assertTrue("重置后历史歌手亲和权重不得残留", afterReset.artistAffinity.isEmpty())
        assertTrue("重置后历史语种亲和权重不得残留", afterReset.languageAffinity.isEmpty())
        assertTrue("重置后历史曲风亲和权重不得残留", afterReset.styleAffinity.isEmpty())
        assertTrue("重置后历史推荐种子不得残留", afterReset.topTasteSeeds.isEmpty())
        assertTrue("重置后历史久违熟歌池不得残留", afterReset.familiarRediscoveryCandidates.isEmpty())
        assertTrue("重置后探索臂历史不得残留", afterReset.banditArmParams.isEmpty())
        assertEquals("重置后仍须保留完整收藏索引以约束已收藏推送占比", oldLiked.size, afterReset.collectedSongKeys.size)

        // 重置之后的新听歌记录才重新进入口味总结，绝不混入重置前旧歌手
        val newSong = Song(id = "post_reset_1", hash = String.format("%032x", 32001), title = "新旅程", artist = "崭新歌手", durationMs = 200_000L, language = "日语")
        statsRepo.recordPlay("u_reset", newSong, playedMs = 195_000L, nowMs = nowMs + 60_000L)
        tasteRepo.recordListenSignal(
            userId = "u_reset",
            song = newSong,
            meta = SongTagMeta(languageCode = "L3", styleIds = setOf(StylePrefTag.ROCK.id), isInferredLanguage = false),
            playedMs = 195_000L,
            durationMs = 200_000L,
            isFromPersonalFm = true,
            isNaturalComplete = true,
            isRepeat = false,
            isManualSkip = false,
            nowMs = nowMs + 60_000L
        )
        val afterNewListen = tasteRepo.buildScoringSnapshot("u_reset", statsRepo, oldLiked, emptyList(), tagCache, pref, nowMs = nowMs + 120_000L)
        assertFalse("重置后产生新收听记录应退出清零态", afterNewListen.isTasteResetClean)
        assertTrue("新口味总结应记录新歌手", afterNewListen.summary.topArtists.any { it.contains("崭新歌手") })
        assertFalse("新口味总结绝不能回渗重置前旧歌手", afterNewListen.summary.topArtists.any { it.contains("旧歌手") })
        assertTrue("新语种亲和应聚焦新收听的日语而非旧国语", (afterNewListen.languageAffinity["L3"] ?: 0.0) > (afterNewListen.languageAffinity["L1"] ?: 0.0))
    }

    @Test
    fun collectedSongsReturnedFromCloudChannelsAreStillCappedInBalancedAndFamiliarAndZeroInDiscovery() {
        val prefRepo = RecommendationPreferenceRepository(null)
        val tasteRepo = PersonalTasteProfileRepository(null)
        val statsRepo = LocalListenStatsRepository(null)
        val tagCache = SongTagMetadataCache(null)
        val engine = PersonalRecommendationEngine()
        val nowMs = 1_860_000_000_000L
        val oldMs = nowMs - 25L * PersonalTasteProfileRepository.DAY_MS

        val likedSongs = (1..15).map { i ->
            val s = Song(id = "cloud_like_$i", hash = String.format("%032x", 33000 + i), title = "已收藏老歌_$i", artist = "常听歌手_$i", durationMs = 200_000L)
            statsRepo.recordPlay("u_cap", s, playedMs = 195_000L, nowMs = oldMs)
            s
        }
        val pref = StructuredListeningPreference()
        val snap = tasteRepo.buildScoringSnapshot("u_cap", statsRepo, likedSongs, emptyList(), tagCache, pref, nowMs = nowMs)

        // 模拟云端 PERSONAL_FM / AI_CF_SEED 通道混入了大量用户已收藏歌曲，并附带更高排名
        val candidates = mutableListOf<PersonalRecommendationEngine.RecallCandidate>()
        likedSongs.forEachIndexed { idx, s ->
            val src = if (idx % 2 == 0) PersonalRecommendationEngine.CandidateSource.PERSONAL_FM else PersonalRecommendationEngine.CandidateSource.AI_CF_SEED
            candidates.add(PersonalRecommendationEngine.RecallCandidate(s, src, sourceRankRatio = 0.98, channelHitCount = 2))
        }
        for (i in 1..30) {
            val s = Song(id = "uncollected_$i", hash = String.format("%032x", 34000 + i), title = "未收藏新歌_$i", artist = "新发现歌手_$i")
            candidates.add(PersonalRecommendationEngine.RecallCandidate(s, PersonalRecommendationEngine.CandidateSource.YOUTH_DISCOVERY, sourceRankRatio = 0.72, channelHitCount = 1))
        }

        val likedIds = likedSongs.map { it.id }.toSet()
        val famOut = engine.rankAndSelectRecallCandidates(candidates, { SongTagMeta(languageCode = "L1") }, RecommendationMode.FAMILIAR, 20, pref, prefRepo, snap, random = Random(7))
        val balOut = engine.rankAndSelectRecallCandidates(candidates, { SongTagMeta(languageCode = "L1") }, RecommendationMode.BALANCED, 20, pref, prefRepo, snap, random = Random(7))
        val disOut = engine.rankAndSelectRecallCandidates(candidates, { SongTagMeta(languageCode = "L1") }, RecommendationMode.DISCOVERY, 20, pref, prefRepo, snap, random = Random(7))

        val famCollected = famOut.count { it.id in likedIds }
        val balCollected = balOut.count { it.id in likedIds }
        val disCollected = disOut.count { it.id in likedIds }

        assertEquals(20, famOut.size)
        assertEquals(20, balOut.size)
        assertEquals(20, disOut.size)
        assertTrue("熟悉模式即使云端推了大量已收藏，总已收藏占比也必须 <= 20%（<= 4 首），实际=$famCollected", famCollected <= 4)
        assertTrue("平衡模式即使云端推了大量已收藏，总已收藏占比也必须 <= 10%（<= 2 首），实际=$balCollected", balCollected <= 2)
        assertEquals("尝鲜模式必须 0 首已收藏歌曲", 0, disCollected)
        assertTrue("平衡模式至少 90%（>= 18 首）为未收藏新歌", balOut.size - balCollected >= 18)
        assertTrue("熟悉模式至少 80%（>= 16 首）为未收藏新歌", famOut.size - famCollected >= 16)
    }

    @Test
    fun refreshNeverRepeatsPreviousBatchBySongKeyOrTrackDedupeKeyEvenInRelaxedFallback() {
        val prefRepo = RecommendationPreferenceRepository(null)
        val tasteRepo = PersonalTasteProfileRepository(null)
        val statsRepo = LocalListenStatsRepository(null)
        val tagCache = SongTagMetadataCache(null)
        val engine = PersonalRecommendationEngine()
        val pref = StructuredListeningPreference(mode = RecommendationMode.BALANCED)
        val emptySnap = tasteRepo.buildScoringSnapshot("u_dedupe", statsRepo, emptyList(), emptyList(), tagCache, pref, nowMs = 1_860_000_000_000L)

        val batch1Candidates = (1..20).map { i ->
            val s = Song(id = "b1_$i", hash = String.format("%032x", 35000 + i), title = "热门单曲_$i", artist = "歌手_$i")
            PersonalRecommendationEngine.RecallCandidate(s, PersonalRecommendationEngine.CandidateSource.PERSONAL_FM, sourceRankRatio = 0.95 - i * 0.02)
        }
        val batch1 = engine.rankAndSelectRecallCandidates(
            candidates = batch1Candidates,
            metaResolver = { SongTagMeta(languageCode = "L1") },
            mode = RecommendationMode.BALANCED,
            size = 10,
            preference = pref,
            preferenceRepo = prefRepo,
            snapshot = emptySnap,
            random = Random(11)
        )
        assertEquals(10, batch1.size)

        val hardSongKeys = batch1.map { PersonalTasteProfileRepository.normalizeSongKey(it) }.toSet()
        val hardTrackKeys = batch1.mapNotNull { PersonalRecommendationEngine.normalizeTrackDedupeKey(it).takeIf { k -> k.isNotEmpty() } }.toSet()

        // 第二批故意混入：1) batch1 原曲（同 hash），2) batch1 同名同歌手异 hash/精选集版，3) 仅 8 首全新歌（触发 relaxed 补位测试）
        val batch2Candidates = mutableListOf<PersonalRecommendationEngine.RecallCandidate>()
        batch1.forEachIndexed { idx, s ->
            batch2Candidates.add(PersonalRecommendationEngine.RecallCandidate(s, PersonalRecommendationEngine.CandidateSource.PERSONAL_FM, sourceRankRatio = 0.99))
            val altHash = Song(
                id = "alt_${idx + 1}",
                hash = String.format("%032x", 36000 + idx),
                title = "${s.title} (Remastered)",
                artist = s.artist
            )
            batch2Candidates.add(PersonalRecommendationEngine.RecallCandidate(altHash, PersonalRecommendationEngine.CandidateSource.AI_CF_SEED, sourceRankRatio = 0.97))
        }
        for (i in 1..8) {
            val fresh = Song(id = "fresh_$i", hash = String.format("%032x", 37000 + i), title = "全新发现_$i", artist = "新歌手_$i")
            batch2Candidates.add(PersonalRecommendationEngine.RecallCandidate(fresh, PersonalRecommendationEngine.CandidateSource.YOUTH_DISCOVERY, sourceRankRatio = 0.70))
        }

        val batch2 = engine.rankAndSelectRecallCandidates(
            candidates = batch2Candidates,
            metaResolver = { SongTagMeta(languageCode = "L1") },
            mode = RecommendationMode.BALANCED,
            size = 10,
            preference = pref,
            preferenceRepo = prefRepo,
            snapshot = emptySnap,
            extraExcludeKeys = hardSongKeys,
            extraExcludeTrackKeys = hardTrackKeys,
            random = Random(12)
        )

        assertEquals("仅有 8 首非重复新歌时，绝不放行上一批同曲或异版凑数", 8, batch2.size)
        assertTrue(
            "刷新结果不得与上一批存在任何 songKey 重叠",
            batch2.none { PersonalTasteProfileRepository.normalizeSongKey(it) in hardSongKeys }
        )
        assertTrue(
            "刷新结果不得与上一批存在任何同名同歌手（异 hash）重叠",
            batch2.none { PersonalRecommendationEngine.normalizeTrackDedupeKey(it) in hardTrackKeys }
        )
    }

    @Test
    fun discoveryModeSurfacesUnfamiliarLanguagesAndStylesForSingleTasteUser() {
        val prefRepo = RecommendationPreferenceRepository(null)
        val engine = PersonalRecommendationEngine()
        val pref = StructuredListeningPreference(mode = RecommendationMode.DISCOVERY)

        // 模拟长期只听国语(L1)流行(POP)的用户，所有语种均保持默认 50、未显式选曲风
        val singleTasteSnap = TasteScoringSnapshot(
            userId = "u_discovery_fresh",
            artistAffinity = emptyMap(),
            languageAffinity = mapOf("L1" to 1.0),
            styleAffinity = mapOf(StylePrefTag.POP.id to 1.0),
            currentSlot = ListenTimeSlot.EVENING,
            timeSlotEnabled = false,
            timeSlotDeltaByFeature = emptyMap(),
            artistPenalty = emptyMap(),
            probeRejectStreaks = emptyMap(),
            cooldownSongKeys = emptySet(),
            recentlyPlayed7dKeys = emptySet(),
            familiarRediscoveryCandidates = emptyList(),
            topTasteSeeds = emptyList(),
            habitualTopArtistsLower = emptySet(),
            summary = TasteProfileSummary()
        )

        val explore0 = PersonalRecommendationEngine.resolveDiscoveryExploreLanguageCodes(pref, singleTasteSnap, batchIdx = 0, maxCount = 2)
        val explore1 = PersonalRecommendationEngine.resolveDiscoveryExploreLanguageCodes(pref, singleTasteSnap, batchIdx = 1, maxCount = 2)
        assertEquals(2, explore0.size)
        assertFalse("尝鲜探索语种不应选用户最常听的国语 L1", "L1" in explore0)
        assertFalse("尝鲜探索语种不应选用户最常听的国语 L1", "L1" in explore1)
        assertTrue("多次刷新应轮换探索不同不常听语种，b0=$explore0 b1=$explore1", explore0 != explore1)

        val unfamiliarStyleArg = engine.resolveDiscoveryUnfamiliarStyleArg(pref, singleTasteSnap, batchIdx = 0, primaryTagArg = "S14")
        assertNotNull("尝鲜模式应生成独立不常听曲风探索通道", unfamiliarStyleArg)
        assertNotEquals("不常听曲风通道不得与常听流行 S14 重复", "S14", unfamiliarStyleArg!!.first)

        val candidates = mutableListOf<PersonalRecommendationEngine.RecallCandidate>()
        val metaMap = HashMap<String, SongTagMeta>()
        // 15 首高排名国语流行
        for (i in 1..15) {
            val s = Song(id = "cn_pop_$i", hash = String.format("%032x", 38000 + i), title = "华语流行_$i", artist = "华语流行歌手_$i")
            candidates.add(PersonalRecommendationEngine.RecallCandidate(s, PersonalRecommendationEngine.CandidateSource.PERSONAL_FM, sourceRankRatio = 0.96 - i * 0.01))
            metaMap[s.id] = SongTagMeta(languageCode = "L1", styleIds = setOf(StylePrefTag.POP.id), isInferredLanguage = false)
        }
        // 12 首不常听语种 + 不常听曲风（英语摇滚 / 日语ACG / 韩语R&B / 粤语民谣）
        val freshSpecs = listOf(
            Triple("L2", StylePrefTag.ROCK.id, "欧美摇滚"),
            Triple("L3", StylePrefTag.ACG.id, "日语ACG"),
            Triple("L4", StylePrefTag.RNB.id, "韩语RnB"),
            Triple("L5", StylePrefTag.FOLK.id, "粤语民谣")
        )
        freshSpecs.forEachIndexed { gi, (lang, styleId, label) ->
            for (i in 1..4) {
                val s = Song(id = "fresh_${lang}_$i", hash = String.format("%032x", 39000 + gi * 10 + i), title = "${label}_$i", artist = "${label}歌手_$i")
                candidates.add(
                    PersonalRecommendationEngine.RecallCandidate(
                        song = s,
                        source = PersonalRecommendationEngine.CandidateSource.TARGETED_LANG_REC,
                        sourceRankRatio = 0.78,
                        channelLanguageHint = lang,
                        channelStyleHint = styleId
                    )
                )
                metaMap[s.id] = SongTagMeta(languageCode = lang, styleIds = setOf(styleId), isInferredLanguage = false)
            }
        }

        val out = engine.rankAndSelectRecallCandidates(
            candidates = candidates,
            metaResolver = { metaMap[it.id]!! },
            mode = RecommendationMode.DISCOVERY,
            size = 20,
            preference = pref,
            preferenceRepo = prefRepo,
            snapshot = singleTasteSnap,
            random = Random(29)
        )
        assertEquals(20, out.size)
        val unfamiliarLangCount = out.count { metaMap[it.id]?.languageCode != "L1" }
        val unfamiliarStyleCount = out.count { StylePrefTag.POP.id !in (metaMap[it.id]?.styleIds ?: emptySet()) }
        assertTrue("尝鲜模式应推入足够比例的不常听语种（>= 7 首），实际=$unfamiliarLangCount", unfamiliarLangCount >= 7)
        assertTrue("尝鲜模式应推入足够比例的不常听曲风（>= 4 首），实际=$unfamiliarStyleCount", unfamiliarStyleCount >= 4)
    }

    @Test
    fun drawerReasonPillsRemovedResetDialogAlignedAndDiscoverCurationSourceGuards() {
        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else (dir.parentFile ?: dir)
        }

        val homeCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/home/HomeScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("猜你喜欢抽屉不应再渲染 xx回味 / xx偏好 原因标签（personalFmReasons）", homeCode.contains("personalFmReasons"))
        assertFalse("猜你喜欢抽屉单曲行不应再保留 rowReason 标签", homeCode.contains("rowReason"))

        val cardCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/home/PersonalFmStageCard.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("猜你喜欢发现卡片不应再渲染 reasonLabel / personalFmReasons 标签", cardCode.contains("reasonLabel") || cardCode.contains("personalFmReasons"))

        val settingsCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/settings/SettingsScreen.kt").readModuleSourceText(Charsets.UTF_8)
        val resetDlgIdx = settingsCode.indexOf("if (showResetImplicitDialog)")
        assertTrue("SettingsScreen 应存在重置确认弹窗", resetDlgIdx > 0)
        val resetDlgBlock = settingsCode.substring(resetDlgIdx, (resetDlgIdx + 2200).coerceAtMost(settingsCode.length))
        assertTrue("重置确认弹窗应使用 conceptSheetContainerColor()", resetDlgBlock.contains("conceptSheetContainerColor()"))
        assertTrue("重置确认弹窗确认按钮应使用与取消按钮等高的 FilledTonalButton", resetDlgBlock.contains("FilledTonalButton("))
        assertFalse("重置确认弹窗不得再混用不等高的 ConceptTonalActionButton", resetDlgBlock.contains("ConceptTonalActionButton("))

        val recPrefCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/settings/SettingsRecommendationPreferenceScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("推荐偏好页应已移除冗余的绿色「生效范围说明」长文案块", recPrefCode.contains("生效范围说明"))
        assertTrue("推荐偏好页应监听 resetVersion 并支持重置清零空态", recPrefCode.contains("resetVersion") && recPrefCode.contains("isResetCleanSlate"))

        val homeVmCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/viewmodel/HomeViewModel.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("HomeViewModel 应维护会话级零重复去重缓存并监听口味重置自动刷新", homeVmCode.contains("sessionShownFmSongKeys") && homeVmCode.contains("sessionShownFmTrackKeys") && homeVmCode.contains("resetVersion"))

        val curationCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/home/DiscoverPlaylistCurationSection.kt").readModuleSourceText(Charsets.UTF_8)
        val standaloneInspirationCode = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/home/InspirationPlaylistScreen.kt").readModuleSourceText(Charsets.UTF_8)
        listOf(
            "DiscoverPlaylistCurationSection.kt" to curationCode,
            "InspirationPlaylistScreen.kt" to standaloneInspirationCode
        ).forEach { (name, code) ->
            assertFalse("$name 严禁使用 .border(", code.contains(".border("))
            assertFalse("$name 严禁使用 BorderStroke", code.contains("BorderStroke"))
            assertFalse("$name 严禁使用带框 OutlinedTextField / OutlinedButton / FilterChip", code.contains("OutlinedTextField(") || code.contains("OutlinedButton(") || code.contains("FilterChip("))
            assertFalse("$name 严禁使用原生 DropdownMenu / ModalBottomSheet", code.contains("DropdownMenu(") || code.contains("ModalBottomSheet("))
        }
        assertTrue(
            "发现页灵感歌单预览应保留流体分类栏、临界阻尼过渡、平滑折叠、抽屉与刷新右侧独立页入口图标",
            curationCode.contains("ConceptSlidingCategoryTabs(") &&
                curationCode.contains("ConceptMotion.categoryContentSpring(") &&
                curationCode.contains("computeSoftCategoryBlurPx(") &&
                curationCode.contains("DiscoverSmoothCollapsibleContainer(") &&
                curationCode.contains("ConceptAnimatedOverlaySheet(") &&
                curationCode.contains("Icons.Rounded.ArrowOutward")
        )
        assertTrue(
            "灵感歌单独立页应接入流体分类栏、HorizontalPager 零 FBO 灵动过渡、锚点排序菜单、分类与主题抽屉及局部磨砂回顶按钮",
            standaloneInspirationCode.contains("ConceptSlidingCategoryTabs(") &&
                standaloneInspirationCode.contains("HorizontalPager(") &&
                standaloneInspirationCode.contains("conceptPagerPageMotion(") &&
                standaloneInspirationCode.contains("DiscoverSmoothCollapsibleContainer(") &&
                standaloneInspirationCode.contains("ConceptAnchoredPopup(") &&
                standaloneInspirationCode.contains("DiscoverPlaylistTagPickerSheet(") &&
                standaloneInspirationCode.contains("DiscoverThemePlaylistSongsSheet(") &&
                standaloneInspirationCode.contains("FloatingScrollToTopButton(") &&
                standaloneInspirationCode.contains("rememberConceptBackdropState()") &&
                !standaloneInspirationCode.contains("LocalConceptBackdropState")
        )
        assertTrue("发现页应接入回顶按钮与 L2 严密横滑隔离",
            homeCode.contains("FloatingScrollToTopButton(") &&
                homeCode.contains("categoryL2SwipeHost(")
        )
    }
}
