package com.concept.music

import com.concept.music.data.kugou.*
import com.concept.music.data.model.Song
import com.concept.music.service.*
import com.concept.music.ui.library.findDuplicateSongsInPlaylist
import com.concept.music.ui.settings.SettingsCategory
import com.concept.music.ui.settings.SettingsSearchCatalog
import com.concept.music.ui.theme.readableOnDarkSurface
import com.concept.music.ui.theme.wcagContrastRatio
import com.google.gson.JsonObject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

/**
 * 综合优化专项回归单测（Phase 1 ~ Phase 5）：
 * 1. F1：UPOLS 离线频域预计算与 Hi-Res 96k/192kHz 自适应分区上限；
 * 2. B1：单曲评论计数多 hash 回退、网络失败 (`null`) 与真实 0 评论区分、新鲜期缓存命中；
 * 3. D1：USB 独占搜索归属迁入 `SettingsCategory.PLAYBACK_CONTROL` 且车机独立版仍物理隔离；
 * 4. F4：自建歌单重复歌曲 O(N) 检测（hash / 规范化歌名+歌手判重，严格保留首条）。
 */
class ComprehensiveOptimizationRegressionTest {

    @Test
    fun testPartitionedFftConvolver_PrecomputeAndHiResAdaptivePartitionCap() {
        assertEquals(96, PartitionedFftConvolver.maxPartitionsForSampleRate(44_100))
        assertEquals(96, PartitionedFftConvolver.maxPartitionsForSampleRate(48_000))
        assertEquals(48, PartitionedFftConvolver.maxPartitionsForSampleRate(96_000))
        assertEquals(32, PartitionedFftConvolver.maxPartitionsForSampleRate(192_000))

        // 构造 1.0 秒 48kHz 长脉冲响应，验证 96kHz 与 192kHz 自动收敛分区上限防 CPU 过载
        val longIr = ParsedImpulseResponse(
            sampleRateHz = 48_000,
            leftTaps = FloatArray(48_000) { if (it == 0) 0.9f else 0.001f },
            rightTaps = FloatArray(48_000) { if (it == 0) 0.9f else 0.001f },
            autoGainScale = 1f
        )
        val spec48 = PartitionedFftConvolver.precompute("ir_long", longIr, 48_000)
        val spec96 = PartitionedFftConvolver.precompute("ir_long", longIr, 96_000)
        val spec192 = PartitionedFftConvolver.precompute("ir_long", longIr, 192_000)
        assertNotNull(spec48)
        assertNotNull(spec96)
        assertNotNull(spec192)
        assertTrue(spec48!!.partitionCount <= 96)
        assertTrue("96kHz 卷积分区必须 <= 48，实际=${spec96!!.partitionCount}", spec96.partitionCount <= 48)
        assertTrue("192kHz 卷积分区必须 <= 32，实际=${spec192!!.partitionCount}", spec192.partitionCount <= 32)

        val conv = PartitionedFftConvolver()
        assertTrue(conv.configureFromPrecomputed(spec96))
        assertTrue(conv.isConfiguredFor("ir_long", 96_000))
    }

    @Test
    fun testUsbExclusiveSearchEntryMovedToPlaybackControlAndCarIsolated() {
        val phoneHits = SettingsSearchCatalog.filter("USB", musicDownloadEnabled = true, isTabletFlavor = false, isCarFlavor = false)
        val usbEntry = phoneHits.firstOrNull { it.id == "usb_exclusive" }
        assertNotNull("手机/平板版应能搜到 usb_exclusive", usbEntry)
        assertEquals(SettingsCategory.PLAYBACK_CONTROL, usbEntry!!.category)
        assertEquals("播放与外设", usbEntry.breadcrumb)

        val carHits = SettingsSearchCatalog.filter("USB", musicDownloadEnabled = true, isTabletFlavor = false, isCarFlavor = true)
        assertFalse("车机独立版必须继续物理隐藏 usb_exclusive", carHits.any { it.id == "usb_exclusive" })
    }

    @Test
    fun testSongCommentCount_MultiHashFallbackAndFailureVsZeroDistinction() = runBlocking {
        var simulateNetworkDown = false
        val queriedHashes = mutableListOf<String>()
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
                if (simulateNetworkDown) throw IOException("Doze network restricted")
                if (path == "/index.php" && query["r"] == "comments/getcommentsnum") {
                    val h = query["hash"].orEmpty()
                    if (h.isNotBlank()) queriedHashes += h
                    val resp = JsonObject()
                    // 仅标准 128k hash 命中评论数，模拟高解析/FLAC 主 hash 未建索引的场景
                    if (h == "hash_128_valid") {
                        resp.addProperty(h, 326)
                    }
                    return ApiResponse(resp)
                }
                return ApiResponse(JsonObject())
            }
        }
        val store = MemoryStore()
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts)

        val song = Song(
            id = "s_hi_res_1",
            title = "测试无损曲",
            artist = "测试歌手",
            hash = "hash_flac_unindexed",
            hash128 = "hash_128_valid",
            hash320 = "hash_320_alt"
        )

        // 1. 网络异常（息屏/Doze）必须返回 null，而非静默吞成 0
        simulateNetworkDown = true
        val failedResult = repo.fetchSongCommentCountResult(song)
        assertNull("网络异常时必须返回 null 以触发回前台自愈补拉", failedResult)
        assertNull("失败后不得写入新鲜期缓存", repo.getFreshSongCommentCount(song))

        // 2. 网络恢复后自动从主 hash 回退至 hash128 命中精确计数并写入新鲜期缓存
        simulateNetworkDown = false
        val okResult = repo.fetchSongCommentCountResult(song)
        assertEquals(326, okResult)
        assertEquals(326, repo.getFreshSongCommentCount(song))
        assertTrue(queriedHashes.contains("hash_flac_unindexed"))
        assertTrue(queriedHashes.contains("hash_128_valid"))
    }

    @Test
    fun testFindDuplicateSongsInPlaylist_DetectsHashAndTitleArtistDuplicates() {
        val s1 = Song(id = "1", title = "晴天", artist = "周杰伦", hash = "AAA111")
        val s2 = Song(id = "2", title = "夜曲", artist = "周杰伦", hash = "BBB222")
        val s3DupHash = Song(id = "3", title = "晴天 (Live)", artist = "周杰伦", hash = "aaa111")
        val s4DupTitleArtist = Song(id = "4", title = "  夜曲 ", artist = "周杰伦", hash = "CCC333")
        val s5Unique = Song(id = "5", title = "七里香", artist = "周杰伦", hash = "DDD444")

        val dups = findDuplicateSongsInPlaylist(listOf(s1, s2, s3DupHash, s4DupTitleArtist, s5Unique))
        assertEquals(2, dups.size)
        assertEquals(listOf("3", "4"), dups.map { it.id })
    }

    @Test
    fun testDetailPagesAndSoundCenterUiRefinementContracts() {
        val root = generateSequence(java.io.File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
            .first { java.io.File(it, "app/src/main/java/com/concept/music/ui/components/DetailPageVisualTokens.kt").exists() }

        // 1. 彻底移除新增的「插队」批量动作与入口，随机播放统一为纯 UI 图标 DetailShuffleIconButton（无「随机」文字）
        val detailFiles = listOf(
            "app/src/main/java/com/concept/music/ui/home/DailyRecommendScreen.kt",
            "app/src/main/java/com/concept/music/ui/home/RankAndNewSongScreens.kt",
            "app/src/main/java/com/concept/music/ui/library/PlaylistDetailHeaderAndHero.kt",
            "app/src/main/java/com/concept/music/ui/library/PlaylistDetailScreen.kt",
            "app/src/main/java/com/concept/music/ui/library/AlbumDetailScreen.kt",
            "app/src/main/java/com/concept/music/ui/library/ArtistDetailComponents.kt",
            "app/src/main/java/com/concept/music/ui/library/ArtistDetailScreen.kt"
        )
        detailFiles.forEach { rel ->
            val src = java.io.File(root, rel).readModuleSourceText(Charsets.UTF_8)
            assertFalse("$rel 不应残留「插队」文案", src.contains("\"插队\""))
            assertFalse("$rel 不应残留 onPlayNextBatch/onQueueNextAll", src.contains("onPlayNextBatch") || src.contains("onQueueNextAll"))
            assertFalse("$rel 随机播放不得使用「随机」文字标签", src.contains("label = \"随机\""))
        }

        val vmSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/viewmodel/MusicPlayerViewModel.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("ViewModel 不应残留 playNextBatch 批量插队接口", vmSrc.contains("playNextBatch"))

        // 2. 榜单页播放按钮置于右上（DetailCircularPlayButton），随机纯图标与往期榜单横向排放
        val rankSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/home/RankAndNewSongScreens.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("榜单页应使用右上独立圆形播放按钮 DetailCircularPlayButton", rankSrc.contains("DetailCircularPlayButton("))
        assertTrue("榜单页应使用纯图标随机按钮 DetailShuffleIconButton", rankSrc.contains("DetailShuffleIconButton("))

        // 3. 歌单/专辑操作栏与材质契约：我喜欢/最近播放保留经典纯图标随机按钮；普通歌单采用沉浸顶封 + 方案 A 左中右三键；专辑采用唱片盒炫彩唱片 + 仅限标题区渐变 + 播放/评论双键，且多选悬浮条统一接入实时磨砂玻璃材质
        val playlistHeroSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/library/PlaylistDetailHeaderAndHero.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("我喜欢/最近播放经典歌单头应保留纯图标随机按钮 DetailShuffleIconButton", playlistHeroSrc.contains("DetailShuffleIconButton("))
        assertFalse("歌单页头部按钮不应再使用横向滚动 LazyRow 堆叠胶囊", playlistHeroSrc.contains("LazyRow("))

        val albumSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/library/AlbumDetailScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("专辑页已按要求精简删除随机播放按钮", albumSrc.contains("DetailShuffleIconButton("))
        assertTrue(
            "专辑页多选悬浮条必须统一接入 colorOsFrostedGlass 与 conceptSoftPopupShadow",
            albumSrc.contains("colorOsFrostedGlass(") &&
                albumSrc.contains("FrostedGlassVariant.FLOATING_CAPSULE") &&
                albumSrc.contains("conceptSoftPopupShadow(")
        )
        assertFalse("专辑页多选悬浮条不得使用不透明硬影 shadowElevation = 8.dp", albumSrc.contains("shadowElevation = 8.dp"))

        // 4. 音效中心回归原版调音台骨架并融合新增生态：精薄四维声学条 + 三栏弹性滑动胶囊 + 流派色块预设与社区/耳机卡，零 BorderStroke/ModalBottomSheet/DropdownMenu
        val soundCenterSrc = listOf(
            "app/src/main/java/com/concept/music/ui/components/AudioEffectDialog.kt",
            "app/src/main/java/com/concept/music/ui/components/audioeffect/SoundCenterLibraryTabs.kt",
            "app/src/main/java/com/concept/music/ui/components/audioeffect/SoundCenterSharedCards.kt"
        ).joinToString("\n") { java.io.File(root, it).readText(Charsets.UTF_8) }
        assertTrue(
            "音效中心应回归 SoundCenterConsoleTopBar、精薄四维声学条 CompactAcousticSummaryStrip、三栏滑动胶囊 viperTabSlidingPill 以及流派色块卡片",
            soundCenterSrc.contains("SoundCenterConsoleTopBar(") &&
                soundCenterSrc.contains("CompactAcousticSummaryStrip(") &&
                soundCenterSrc.contains("viperTabSlidingPill") &&
                soundCenterSrc.contains("ViperEffectPresetCard(") &&
                soundCenterSrc.contains("OfficialViperEffectCard(")
        )
        assertTrue(
            "音效库应完整保留精选/内置风格/社区广场/耳机适配/我的与官方热门耳机入口，并移除顶栏搜索",
            soundCenterSrc.contains("\"音效库\"") &&
                soundCenterSrc.contains("\"声场调音\"") &&
                soundCenterSrc.contains("\"参量均衡\"") &&
                soundCenterSrc.contains("\"社区广场\"") &&
                soundCenterSrc.contains("\"耳机适配\"") &&
                soundCenterSrc.contains("\"热门耳机\"") &&
                soundCenterSrc.contains("state.hotEarphoneEffects")
        )
        assertFalse("音效页已移除搜索入口与搜索容器", soundCenterSrc.contains("Icons.Rounded.Search") || soundCenterSrc.contains("SoundCenterSearchHost"))
        assertFalse("音效中心不应使用 BorderStroke", soundCenterSrc.contains("BorderStroke"))
        assertTrue(
            "音效中心主三栏与音效库二级 5 栏均应采用零 FBO HorizontalPager + CONSOLE_PRECISION 精密阻尼微动效，杜绝全屏动态模糊与 fadeIn/fadeOut 离屏显存暴涨",
            soundCenterSrc.contains("HorizontalPager(") &&
                soundCenterSrc.contains("ConceptPagerMotionStyle.CONSOLE_PRECISION") &&
                !soundCenterSrc.contains("horizontalCategorySwipe(") &&
                !soundCenterSrc.contains("conceptCategoryContentTransition(")
        )

        val officialApiSrc = java.io.File(root, "app/src/main/java/com/concept/music/data/kugou/KugouOfficialEffectsApi.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("官方耳机接口应支持拉取 classify=6 热门耳机榜单（含 AirPods 等主流型号）", officialApiSrc.contains("fun MusicApiRepository.fetchHotOfficialEarphoneEffects(") && officialApiSrc.contains("\"airpods\""))

        // 5. 每日推荐页：居中沉浸专辑舞台风 + 玻璃日期邮票 + 删除顶部无意义刷新按钮
        val dailySrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/home/DailyRecommendScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "每日推荐页应使用居中沉浸专辑舞台与玻璃日期邮票",
            dailySrc.contains("DailyCenteredAlbumStageArtwork(") && dailySrc.contains("DailyCoverGlassDateStamp(")
        )
        assertFalse("每日推荐页顶栏不应再包含无意义的刷新图标", dailySrc.contains("ConceptFluidRefreshIcon"))
    }

    @Test
    fun testRankExclusionPreviewBackfillAndHeaderContracts() {
        // 1. 榜单过滤规则：彻底剔除听书/有声书榜与 0 首 H5 壳榜，保留 3 个可播原创榜及常规热榜
        assertTrue(isExcludedNonPlayableRank(rankId = 99999, rankName = "免费听书榜"))
        assertTrue(isExcludedNonPlayableRank(rankId = 99998, rankName = "热门有声书榜"))
        assertTrue(isExcludedNonPlayableRank(rankId = 195303, rankName = "巅峰潮流榜", customType = 18, hasPreviewSongs = false))
        assertTrue(isExcludedNonPlayableRank(rankId = 141931, rankName = "畅销实体榜", customType = 17, hasPreviewSongs = false))
        assertTrue(isExcludedNonPlayableRank(rankId = 33911, rankName = "测试壳榜"))
        assertTrue(isExcludedNonPlayableRank(rankId = 44687, rankName = "测试壳榜2"))

        assertFalse(isExcludedNonPlayableRank(rankId = 124354, rankName = "华语流行音乐原创榜", customType = 11, hasPreviewSongs = false))
        assertFalse(isExcludedNonPlayableRank(rankId = 115076, rankName = "Vemus原创榜", customType = 11, hasPreviewSongs = false))
        assertFalse(isExcludedNonPlayableRank(rankId = 108338, rankName = "中国原创音乐榜", customType = 11, hasPreviewSongs = false))
        assertFalse(isExcludedNonPlayableRank(rankId = 6666, rankName = "酷狗飙升榜", customType = 0, hasPreviewSongs = true))
        assertFalse(isExcludedNonPlayableRank(rankId = 8888, rankName = "酷狗TOP500", customType = 0, hasPreviewSongs = true))

        val root = generateSequence(java.io.File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
            .first { java.io.File(it, "app/src/main/java/com/concept/music/ui/home/RankAndNewSongScreens.kt").exists() }

        // 2. 榜单详情页：已移除页内搜索，采用固定宽度向下延申的 ConceptAnchoredPopup 简介弹窗，并在切榜未命中缓存时清空旧榜单防串歌
        val rankSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/home/RankAndNewSongScreens.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("榜单详情页应已移除页内搜索组件", rankSrc.contains("DetailExpandableInlineSearchBar") || rankSrc.contains("搜索榜单曲目"))
        assertFalse("榜单详情页不应再保留 searchExpanded 状态", rankSrc.contains("searchExpanded"))
        assertTrue(
            "榜单详情页应采用定宽向下延申简介弹窗 RankIntroAnchoredPopup + ConceptAnchoredPopup",
            rankSrc.contains("RankIntroAnchoredPopup(") && rankSrc.contains("ConceptAnchoredPopup(")
        )
        assertTrue(
            "切榜未命中缓存时必须立即清空旧榜单曲目防串歌",
            rankSrc.contains("rankSongs = emptyList()")
        )

        // 3. 发现页榜单接口：自动为所有缺失前 3 首预览的可播榜单并发轻量补齐，并在本地缓存水合时执行过滤清洗
        val apiSrc = java.io.File(root, "app/src/main/java/com/concept/music/data/kugou/MusicRepoDiscoverAndRankApi.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("rankListImpl 应按 missingPreviewIds 为缺预览榜单补齐 1/2/3 首预览", apiSrc.contains("val missingPreviewIds"))
        assertFalse("rankListImpl 不应再硬编码仅补齐前 4 个榜 (idx < 4)", apiSrc.contains("idx < 4"))

        val homeVmSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/viewmodel/HomeViewModel.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("HomeViewModel 本地缓存水合应同步过滤已下线/听书榜单", homeVmSrc.contains("isExcludedNonPlayableRank("))
    }

    @Test
    fun testPlaylistImmersiveAndAlbumJewelCaseRedesignContracts() {
        val root = generateSequence(java.io.File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
            .first { java.io.File(it, "app/src/main/java/com/concept/music/ui/components/DetailPageVisualTokens.kt").exists() }

        // 1. 共用组件：动态滚动跑马灯标题、定宽简介弹窗、方案 A 按钮组与多色板取色，杜绝 fillMaxWidth().basicMarquee 反模式
        val tokensSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/components/DetailPageVisualTokens.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(tokensSrc.contains("fun DetailScrollRevealedMarqueeTitle("))
        assertTrue(tokensSrc.contains("fun DetailIntroAnchoredPopup("))
        assertTrue(tokensSrc.contains("fun DetailCenterPlayOrbButton("))
        assertTrue(tokensSrc.contains("fun DetailSoftFlankPillButton("))
        assertTrue(tokensSrc.contains("fun DetailWidePrimaryPlayButton("))
        assertTrue(tokensSrc.contains("fun rememberDetailCoverPalette("))
        assertFalse("跑马灯标题不得叠加 fillMaxWidth().basicMarquee 冲突约束", Regex("""\.fillMaxWidth\(\)\s*\.basicMarquee""").containsMatchIn(tokensSrc))

        // 2. 普通歌单（不含我喜欢/最近播放）：沉浸顶封 + 左上角滚动跑马灯 + 定宽简介弹窗 + 方案 A 左中右按钮（无随机/无分享，分享保留于更多抽屉）
        val plScreenSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/library/PlaylistDetailScreen.kt").readModuleSourceText(Charsets.UTF_8)
        val plHeroSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/library/PlaylistDetailHeaderAndHero.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("PlaylistDetailScreen 应对普通歌单区分 isOrdinaryPlaylist 并接入 PlaylistImmersiveHeaderCard", plScreenSrc.contains("val isOrdinaryPlaylist = !isLikedPlaylist && !isHistory") && plScreenSrc.contains("PlaylistImmersiveHeaderCard("))
        assertTrue("PlaylistDetailScreen 顶栏应接入滚动渐显跑马灯标题 DetailScrollRevealedMarqueeTitle", plScreenSrc.contains("DetailScrollRevealedMarqueeTitle("))
        assertTrue("PlaylistImmersiveHeaderCard 应接入底部 DstIn 沉浸融色、定宽简介弹窗与方案 A 动作栏", plHeroSrc.contains("BlendMode.DstIn") && plHeroSrc.contains("DetailIntroAnchoredPopup(") && plHeroSrc.contains("fun PlaylistHeroActionDock("))
        assertTrue("自建歌单应以「编辑歌单」替代收藏位", plHeroSrc.contains("\"编辑歌单\""))
        val immersiveSection = plHeroSrc.substring(plHeroSrc.indexOf("fun PlaylistHeroActionDock("), plHeroSrc.indexOf("val SPECIAL_EDITORIAL_CORNER"))
        assertFalse("普通歌单沉浸头与新按钮栏不应包含随机播放或分享按钮", immersiveSection.contains("DetailShuffleIconButton") || immersiveSection.contains("Icons.Rounded.Share"))
        assertTrue("普通歌单三键应放大居中播放键(64dp)并收束左右胶囊(36dp)", immersiveSection.contains("size = 64.dp") && immersiveSection.contains("height = 36.dp"))
        assertFalse("歌单页头组件（含我喜欢/最近播放与普通歌单）均已移除头部分享按钮，分享统一由右上角更多触发", plHeroSrc.contains("Icons.Rounded.Share"))

        // 2b. 「我喜欢」与「最近播放」：真实主封叠影艺术舞台 + 仅保留左上角标识 + 保留纯图标随机播放
        assertTrue(
            "PlaylistDetailHeaderAndHero 应提供真实主封叠影舞台、去重配角叠卡提取与我喜欢/最近播放专属页头",
            plHeroSrc.contains("fun SpecialPlaylistEditorialArtwork(") &&
                plHeroSrc.contains("fun collectDistinctSpecialPeekCovers(") &&
                plHeroSrc.contains("fun SpecialPlaylistActionBar(") &&
                plHeroSrc.contains("fun PlaylistSpecialEditorialHeaderCard(") &&
                plHeroSrc.contains("buildSculptedHeartPath(")
        )
        val artworkSection = plHeroSrc.substring(
            plHeroSrc.indexOf("fun SpecialPlaylistEditorialArtwork("),
            plHeroSrc.indexOf("fun SpecialPlaylistActionBar(")
        )
        assertFalse(
            "SpecialPlaylistEditorialArtwork 不得仅在 hasCustomCover 时才渲染真实封面图片（避免封面与点击预览脱节）",
            artworkSection.contains("isLikedPlaylist && hasCustomCover && effectiveCoverUrl.isNotBlank()")
        )
        assertTrue(
            "SpecialPlaylistEditorialArtwork 应在 effectiveCoverUrl 非空时始终使用 AsyncImage 呈现真实封面",
            artworkSection.contains("if (effectiveCoverUrl.isNotBlank())") && artworkSection.contains("AsyncImage(")
        )
        assertFalse(
            "SpecialPlaylistEditorialArtwork 坚持无框设计，严禁使用 BorderStroke 或 .border(",
            artworkSection.contains("BorderStroke") || artworkSection.contains(".border(")
        )
        assertFalse(
            "SpecialPlaylistEditorialArtwork 封面应保持纯净无右下角角标遮挡",
            artworkSection.contains("Alignment.BottomEnd")
        )
        val specialSection = plHeroSrc.substring(plHeroSrc.indexOf("fun PlaylistSpecialEditorialHeaderCard("), plHeroSrc.indexOf("fun PlaylistSideHeroPane("))
        assertFalse("我喜欢/最近播放艺术页头主体不应重复渲染大标题 Text(", specialSection.contains("Text("))
        assertTrue("PlaylistDetailScreen 应接入 PlaylistSpecialEditorialHeaderCard 并在左上角展示常驻主题标识", plScreenSrc.contains("PlaylistSpecialEditorialHeaderCard("))

        // 3. 专辑页：不做沉浸封面，绘制亚克力唱片盒 + 封面主色调炫彩唱片 + 仅限标题区渐变 + 滚动跑马灯 + 定宽简介弹窗 + 仅播放与评论双键
        val jewelSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/library/AlbumJewelCaseArtwork.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("AlbumJewelCaseArtwork 应提供唱片盒+炫彩唱片组件与仅限标题区渐变", jewelSrc.contains("fun AlbumJewelCaseIridescentDisc(") && jewelSrc.contains("fun Modifier.albumHeaderOnlyGradientBackdrop(") && jewelSrc.contains("deriveIridescentDiscPalette("))
        assertFalse("唱片盒组件坚持无框设计，严禁使用 BorderStroke 或 .border(", jewelSrc.contains("BorderStroke") || jewelSrc.contains(".border("))

        val albumSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/library/AlbumDetailScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("专辑页应接入唱片盒炫彩唱片与仅限标题区渐变", albumSrc.contains("AlbumJewelCaseIridescentDisc(") && albumSrc.contains("albumHeaderOnlyGradientBackdrop("))
        assertFalse("专辑页不应在整页舞台背景施加全局 detailAmbientHeaderWash", albumSrc.contains(".detailAmbientHeaderWash("))
        assertTrue("专辑页顶栏应接入动态滚动跑马灯标题与定宽简介弹窗", albumSrc.contains("DetailScrollRevealedMarqueeTitle(") && albumSrc.contains("DetailIntroAnchoredPopup("))
        assertFalse("专辑页不应再保留旧内联展开简介或随机播放按钮", albumSrc.contains("isIntroExpanded") || albumSrc.contains("DetailShuffleIconButton"))
    }

    @Test
    fun testOptimizationContracts_ProguardCommentsHttpErrorAndUiMotionCompliance() = runBlocking {
        // 1. 评论计数 HTTP 429/500 必须返回 null（不误存 0 评论），真实 0 评论写入新鲜缓存并命中
        var nextHttpCode = 429
        var callCount = 0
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
                callCount++
                return if (nextHttpCode != 200) {
                    ApiResponse(JsonObject().apply { addProperty("err_code", nextHttpCode) }, httpCode = nextHttpCode)
                } else {
                    val h = query["hash"].orEmpty()
                    val obj = JsonObject()
                    if (h.isNotBlank()) obj.addProperty(h, 0)
                    ApiResponse(obj, httpCode = 200)
                }
            }
        }
        val store = MemoryStore()
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts)
        val song = Song(id = "s_zero_1", title = "冷门新曲", artist = "独立音乐人", hash = "hash_zero_1")

        nextHttpCode = 429
        assertNull("HTTP 429 限流应返回 null 而不是 0 评论", repo.fetchSongCommentCountResult(song))
        assertNull("HTTP 429 后不得污染新鲜期评论缓存", repo.getFreshSongCommentCount(song))

        nextHttpCode = 500
        assertNull("HTTP 500 服务端错误应返回 null 而不是 0 评论", repo.fetchSongCommentCountResult(song))
        assertNull("HTTP 500 后不得污染新鲜期评论缓存", repo.getFreshSongCommentCount(song))

        nextHttpCode = 200
        assertEquals("合法 200 返回真实 0 评论应返回 0", 0, repo.fetchSongCommentCountResult(song))
        assertEquals("真实 0 评论应写入 5 分钟新鲜缓存避免重复击穿", 0, repo.getFreshSongCommentCount(song))
        assertTrue(callCount >= 3)

        // 2. ProGuard / 缓存管理 / 动效合规静态契约
        val root = generateSequence(java.io.File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
            .first { java.io.File(it, "app/proguard-rules.pro").exists() }

        val proguard = java.io.File(root, "app/proguard-rules.pro").readModuleSourceText(Charsets.UTF_8)
        assertTrue(proguard.contains("OfficialSoundEffectItem"))
        assertTrue(proguard.contains("OfficialEffectSourceCategory"))
        assertTrue(proguard.contains("SoundEffectSourceType"))
        assertTrue(proguard.contains("SavedCustomSoundEffect"))

        val cacheMgr = java.io.File(root, "app/src/main/java/com/concept/music/service/AudioCacheManager.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("官方音效磁盘缓存目录应纳入统一管理", cacheMgr.contains("\"official_sound_effects\"") && cacheMgr.contains("OfficialEffectAssetStore.clearCache"))

        val tuningSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/components/SoundEffectTuningScreen.kt").readModuleSourceText(Charsets.UTF_8)
        val collapsiblePart = tuningSrc.substring(tuningSrc.indexOf("fun SmoothCollapsibleSectionContainer("))
        val clipIdx = collapsiblePart.indexOf(".clipToBounds()")
        val layoutIdx = collapsiblePart.indexOf(".layout {")
        assertTrue("SmoothCollapsibleSectionContainer 必须先 .clipToBounds() 再 .layout", clipIdx in 0 until layoutIdx)

        val plSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/library/PlaylistDetailScreen.kt").readModuleSourceText(Charsets.UTF_8)
        val albSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/library/AlbumDetailScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("PlaylistDetailScreen 多选磨砂坞应补齐 freezeBackdrop", plSrc.contains("freezeBackdrop = !isMultiSelectMode"))
        assertTrue("AlbumDetailScreen 多选磨砂坞应补齐 freezeBackdrop", albSrc.contains("freezeBackdrop = !isMultiSelectMode"))

        val rankSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/home/RankAndNewSongScreens.kt").readModuleSourceText(Charsets.UTF_8)
        val rankGridPart = rankSrc.substring(rankSrc.indexOf("fun RankGridPickerSheet("))
        assertTrue("RankGridPickerSheet 应使用 conceptSoftPopupShadow", rankGridPart.contains("conceptSoftPopupShadow("))
        assertFalse("RankGridPickerSheet 严禁使用 shadowElevation = 24.dp", rankGridPart.contains("shadowElevation = 24.dp"))

        val popupSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/components/ConceptAnchoredPopup.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("ConceptAnchoredPopup 应监听 LocalGlobalOverlayCoversNavContent 防穿透", popupSrc.contains("LocalGlobalOverlayCoversNavContent"))
    }

    @Test
    fun testNavigationTransitionsCollapsibleSmoothnessListenRankPagerAndImmersiveColorParity() {
        val root = generateSequence(java.io.File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
            .first { java.io.File(it, "app/src/main/java/com/concept/music/ui/navigation/MainAppScaffold.kt").exists() }

        // 1. 悬浮播放条与底栏路由过渡一致性：accounts / login 纳入 isSubDetail 且移除硬卸载 if (showFloatingMiniBar)
        listOf("accounts", "login", "settings", "settings?category=PLAYBACK_CONTROL&direct=true", "vip_center", "viper_effect", "audio_recognize")
            .forEach { route ->
                assertTrue("$route 应归类为二级子页以驱动底栏避让位移平滑收敛", com.concept.music.ui.navigation.isSubDetailRoute(route))
                assertFalse("$route 应隐藏悬浮播放条", com.concept.music.ui.navigation.shouldShowFloatingMiniBarForRoute(route))
            }
        assertFalse(com.concept.music.ui.navigation.isSubDetailRoute("discover"))
        assertFalse(com.concept.music.ui.navigation.isSubDetailRoute("library"))
        assertTrue(com.concept.music.ui.navigation.shouldShowFloatingMiniBarForRoute("discover"))
        assertTrue(com.concept.music.ui.navigation.shouldShowFloatingMiniBarForRoute("playlist_detail/123"))

        val scaffoldSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/navigation/MainAppScaffold.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("严禁使用外层 if (showFloatingMiniBar) 硬卸载 AnimatedVisibility 破坏进出动画", scaffoldSrc.contains("if (showFloatingMiniBar) {"))
        assertTrue("showFloatingMiniBar 必须并入 isMiniBarVisibleOnScreen 由 AnimatedVisibility 统一过渡", scaffoldSrc.contains("val isMiniBarVisibleOnScreen = showFloatingMiniBar &&"))

        // 2. 全项目展开/收起平滑度统一：ConceptSmoothCollapsible + ConceptSmoothHeightSwap，杜绝 spacedBy 末帧跳变与双 AnimatedVisibility 打架
        val motionSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/theme/MotionTokens.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(motionSrc.contains("fun ConceptSmoothCollapsible(") && motionSrc.contains("fun ConceptSmoothHeightSwap("))
        val smoothSection = motionSrc.substring(motionSrc.indexOf("fun ConceptSmoothCollapsible("))
        assertTrue("ConceptSmoothCollapsible 必须先 .clipToBounds() 再 .layout", smoothSection.indexOf(".clipToBounds()") in 0 until smoothSection.indexOf(".layout {"))

        val detailTokensSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/components/DetailPageVisualTokens.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("DetailExpandableInlineSearchBar 应使用 ConceptSmoothCollapsible 并在收起时释放焦点", detailTokensSrc.contains("ConceptSmoothCollapsible(") && detailTokensSrc.contains("focusManager.clearFocus"))

        val moreSheetSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/components/PlayerMoreControlSheet.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("PlayerMoreControlSheet 沉浸渐变 <-> 背景动效应使用 ConceptSmoothHeightSwap 单容器平滑形变", moreSheetSrc.contains("ConceptSmoothHeightSwap("))
        assertFalse("PlayerMoreControlSheet 不应保留两块打架的 expandVertically/shrinkVertically", moreSheetSrc.contains("shrinkVertically"))

        val settingsSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/settings/SettingsScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("SettingsScreen 沉浸渐变 <-> 背景动效应使用 ConceptSmoothHeightSwap", settingsSrc.contains("ConceptSmoothHeightSwap("))
        assertTrue("SettingsScreen 折叠块应使用 ConceptSmoothCollapsible", settingsSrc.contains("ConceptSmoothCollapsible("))
        assertFalse("SettingsScreen 不应保留抖动的 shrinkVertically", settingsSrc.contains("shrinkVertically"))

        listOf(
            "app/src/main/java/com/concept/music/ui/library/LocalAndCloudMusicScreen.kt",
            "app/src/main/java/com/concept/music/ui/library/CloudDiskScreen.kt",
            "app/src/main/java/com/concept/music/ui/library/CloudDiskUploadComponents.kt",
            "app/src/main/java/com/concept/music/ui/library/LocalMusicComponents.kt",
            "app/src/main/java/com/concept/music/ui/components/AudioEffectDialog.kt",
            "app/src/main/java/com/concept/music/ui/components/CarModeOverlays.kt",
            "app/src/main/java/com/concept/music/ui/comment/CommentImageAndComposer.kt",
            "app/src/main/java/com/concept/music/ui/search/SearchComplexAndResultCards.kt",
            "app/src/main/java/com/concept/music/ui/settings/SettingsCarInterconnectScreen.kt",
            "app/src/main/java/com/concept/music/ui/settings/SettingsSharedComponents.kt",
            "app/src/main/java/com/concept/music/ui/settings/SettingsStorageAndPermissionsSection.kt",
            "app/src/main/java/com/concept/music/ui/settings/SettingsChangelogAndAbout.kt",
            "app/src/car/java/com/concept/music/ui/car/CarMinimalSettingsAndQrLogin.kt"
        ).forEach { rel ->
            val src = java.io.File(root, rel).readModuleSourceText(Charsets.UTF_8)
            assertTrue("$rel 应接入 ConceptSmoothCollapsible", src.contains("ConceptSmoothCollapsible("))
            assertFalse("$rel 不应再保留 shrinkVertically", src.contains("shrinkVertically("))
        }

        // 3. 听歌排行：默认「近一周」+ 原生 HorizontalPager 1:1 实时跟手滑动 + 每页独立周期快照
        assertEquals(com.concept.music.ui.library.ListenRankScope.WEEK, com.concept.music.ui.library.DEFAULT_LISTEN_RANK_SCOPE)
        val listenRankSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/library/ListenRankScreen.kt").readModuleSourceText(Charsets.UTF_8)
        val listenRankCompSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/library/ListenRankComponents.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("ListenRankScreen 应使用 rememberPagerState 且默认定位 DEFAULT_LISTEN_RANK_SCOPE", listenRankSrc.contains("rememberPagerState(") && listenRankSrc.contains("DEFAULT_LISTEN_RANK_SCOPE.ordinal"))
        assertTrue("ListenRankScreen 应向 ConceptSlidingCategoryTabs 传递 pagerProgressProvider", listenRankSrc.contains("pagerProgressProvider = pagerProgressProvider"))
        assertTrue("ListenRankComponents 应采用 HorizontalPager 与分周期快照 snapshotForScope", listenRankCompSrc.contains("HorizontalPager(") && listenRankCompSrc.contains("snapshotForScope(activeScope)"))
        assertFalse("ListenRankComponents 不应再使用不跟手且串数据的 horizontalCategorySwipe", listenRankCompSrc.contains("horizontalCategorySwipe("))

        // 4. 播放页沉浸渐变取色与黑胶/圆角封面及歌词页严格同源 + 全播放页组件动态取色覆盖
        val crimsonSeed = androidx.compose.ui.graphics.Color(0xFFE85A6B)
        val skySeed = androidx.compose.ui.graphics.Color(0xFF3898FF)
        val darkNightInk = com.concept.music.ui.components.resolveImmersiveInkPalette(
            topColor = androidx.compose.ui.graphics.Color(0xFF1A1E2B),
            bottomColor = androidx.compose.ui.graphics.Color(0xFF141824),
            bottomDeepColor = androidx.compose.ui.graphics.Color(0xFF0E121C),
            accentPrimary = crimsonSeed,
            accentSecondary = skySeed
        )
        assertEquals(
            "深底沉浸封面页主强调色应与黑胶/圆角封面页及歌词页 readableOnDarkSurface(0.46f) 完全一致",
            crimsonSeed.readableOnDarkSurface(0.46f),
            darkNightInk.bottomAccentPrimary
        )
        assertEquals(
            "深底沉浸封面页副强调色应与黑胶/圆角封面页及歌词页 readableOnDarkSurface(0.50f) 完全一致",
            skySeed.readableOnDarkSurface(0.50f),
            darkNightInk.bottomAccentSecondary
        )
        assertEquals("深底沉浸进度条在对比度充足时应保留与黑胶/方形一致的原味主取色", crimsonSeed, darkNightInk.progressPrimary)

        val warmLightInk = com.concept.music.ui.components.resolveImmersiveInkPalette(
            topColor = androidx.compose.ui.graphics.Color(0xFFF4E6D8),
            bottomColor = androidx.compose.ui.graphics.Color(0xFFF2E2D0),
            bottomDeepColor = androidx.compose.ui.graphics.Color(0xFFEDD8C2),
            accentPrimary = androidx.compose.ui.graphics.Color(0xFFD96B27),
            accentSecondary = androidx.compose.ui.graphics.Color(0xFFE0A42A)
        )
        assertTrue(warmLightInk.useDarkBottomInk)
        assertTrue(
            "暖浅底沉浸主强调色应满足 WCAG AA >= 4.5:1",
            warmLightInk.bottomAccentPrimary.wcagContrastRatio(warmLightInk.bottomColorRef) >= 4.5f
        )
        assertTrue("暖浅底沉浸主强调色应保持暖红橙色相（红通道显著高于蓝通道，不受冷蓝污染）", warmLightInk.bottomAccentPrimary.red > warmLightInk.bottomAccentPrimary.blue + 0.15f)

        val immStageSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/components/ImmersiveFadeCoverStage.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("ImmersiveFadeCoverStage 不应残留硬编码冷蓝 #0B1522 / #0E1B2B", immStageSrc.contains("0xFF0B1522") || immStageSrc.contains("0xFF0E1B2B"))

        val npSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/components/NowPlayingSheet.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("RedesignedTopHeaderBar 应接入动态封面主/辅色", npSrc.contains("val readableTopAccent = remember(accentPrimary)"))
        assertTrue(
            "CarModeQuickControlSheet 应由 NowPlayingSheet 透传动态封面取色",
            Regex("""CarModeQuickControlSheet\(\s*accentColor = targetAccentPrimary""").containsMatchIn(npSrc)
        )
        assertTrue(
            "UsbExclusiveQuickControlSheet 应由 NowPlayingSheet 透传动态封面取色",
            Regex("""UsbExclusiveQuickControlSheet\(\s*accentColor = targetAccentPrimary""").containsMatchIn(npSrc)
        )
    }

    @Test
    fun testImmersiveMistVeilLandscapeIsolationAndDynamicBackgroundUpgrades() {
        val root = generateSequence(java.io.File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
            .first { java.io.File(it, "app/src/main/java/com/concept/music/ui/navigation/MainAppScaffold.kt").exists() }

        // 1. 横屏封面与背景彻底隔离：沉浸渐变进入横屏默认沉浸微澜，独立切换背景/封面均不影响竖屏沉浸渐变
        assertEquals(
            com.concept.music.ui.viewmodel.CoverStyle.SQUARE,
            com.concept.music.ui.viewmodel.normalizeLandscapeCoverStyle(com.concept.music.ui.viewmodel.CoverStyle.IMMERSIVE)
        )
        assertEquals(
            com.concept.music.ui.viewmodel.CoverStyle.VINYL,
            com.concept.music.ui.viewmodel.normalizeLandscapeCoverStyle(com.concept.music.ui.viewmodel.CoverStyle.VINYL)
        )
        val immPortraitBg = com.concept.music.ui.viewmodel.resolveNowPlayingActiveBackground(
            portraitCoverStyle = com.concept.music.ui.viewmodel.CoverStyle.IMMERSIVE,
            playerBackgroundStyle = com.concept.music.ui.viewmodel.PlayerBackgroundStyle.FLUID_AURORA,
            landscapeImmersiveBackgroundStyle = com.concept.music.ui.viewmodel.PlayerBackgroundStyle.STARLIGHT_NEBULA,
            effectiveLandscape = false
        )
        assertTrue("竖屏沉浸渐变不受横屏独立背景覆写影响，必须继续使用沉浸宿主", immPortraitBg.useImmersiveHost)

        val immLandDefaultBg = com.concept.music.ui.viewmodel.resolveNowPlayingActiveBackground(
            portraitCoverStyle = com.concept.music.ui.viewmodel.CoverStyle.IMMERSIVE,
            playerBackgroundStyle = com.concept.music.ui.viewmodel.PlayerBackgroundStyle.FLUID_AURORA,
            landscapeImmersiveBackgroundStyle = null,
            effectiveLandscape = true
        )
        assertTrue("沉浸渐变进入横屏默认保持沉浸微澜背景，不跳回旧背景", immLandDefaultBg.useImmersiveHost)

        val immLandOverrideBg = com.concept.music.ui.viewmodel.resolveNowPlayingActiveBackground(
            portraitCoverStyle = com.concept.music.ui.viewmodel.CoverStyle.IMMERSIVE,
            playerBackgroundStyle = com.concept.music.ui.viewmodel.PlayerBackgroundStyle.COVER_BLUR,
            landscapeImmersiveBackgroundStyle = com.concept.music.ui.viewmodel.PlayerBackgroundStyle.RHYTHM_HALO,
            effectiveLandscape = true
        )
        assertFalse("沉浸渐变在横屏单独选择动效背景时应切至所选背景宿主", immLandOverrideBg.useImmersiveHost)
        assertEquals(com.concept.music.ui.viewmodel.PlayerBackgroundStyle.RHYTHM_HALO, immLandOverrideBg.ambientStyle)

        val vinylLandBg = com.concept.music.ui.viewmodel.resolveNowPlayingActiveBackground(
            portraitCoverStyle = com.concept.music.ui.viewmodel.CoverStyle.VINYL,
            playerBackgroundStyle = com.concept.music.ui.viewmodel.PlayerBackgroundStyle.STARLIGHT_NEBULA,
            landscapeImmersiveBackgroundStyle = com.concept.music.ui.viewmodel.PlayerBackgroundStyle.RHYTHM_HALO,
            effectiveLandscape = true
        )
        assertFalse(vinylLandBg.useImmersiveHost)
        assertEquals(com.concept.music.ui.viewmodel.PlayerBackgroundStyle.STARLIGHT_NEBULA, vinylLandBg.ambientStyle)

        val landscapeSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/components/LandscapePlayerPage.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("横屏右上角沉浸模式下应允许独立切换背景并显示沉浸微澜胶囊", landscapeSrc.contains("沉浸微澜") && landscapeSrc.contains("onSelectLandscapeImmersiveBackgroundStyle"))
        assertFalse("横屏右上角背景按钮不应再在沉浸模式下隐藏", landscapeSrc.contains("if (coverStyle != CoverStyle.IMMERSIVE)"))

        val npSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/components/NowPlayingSheet.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("NowPlayingSheet 应基于横竖屏独立封面样式决定黑胶旋转 isActiveStageVinyl", npSrc.contains("val isActiveStageVinyl = if (effectiveLandscape)"))
        assertTrue("NowPlayingSheet 应通过 resolveNowPlayingActiveBackground 解析当前背景宿主", npSrc.contains("resolveNowPlayingActiveBackground("))

        // 2. 沉浸渐变歌词页「柔雾封面微澜」OKLab 深绒压暗调色板可读性与视觉层次契约
        val velvet = com.concept.music.ui.components.resolveImmersiveVelvetVeilPalette(
            meshPrimary = androidx.compose.ui.graphics.Color(0xFF28143C),
            meshSecondary = androidx.compose.ui.graphics.Color(0xFF162742),
            meshTertiary = androidx.compose.ui.graphics.Color(0xFF1A1E3A),
            bottomDeepColor = androidx.compose.ui.graphics.Color(0xFFF3E2CE),
            accentPrimary = androidx.compose.ui.graphics.Color(0xFFE85A6B),
            accentSecondary = androidx.compose.ui.graphics.Color(0xFF3898FF),
            accentTertiary = androidx.compose.ui.graphics.Color(0xFF9C7AFF),
            lyricDarkScrimAlpha = 0.72f,
            isLandscape = false
        )
        assertTrue("中段深绒压暗应比上下略通透以透出柔雾封面微澜", velvet.midAlpha < velvet.topAlpha && velvet.midAlpha < velvet.bottomAlpha)
        assertTrue("纯白歌词在深绒中段底色上应具备高对比度", androidx.compose.ui.graphics.Color.White.wcagContrastRatio(velvet.midVelvet) >= 10.0f)
        assertTrue("纯白歌词在浅色封面深绒底部上同样应具备高对比度", androidx.compose.ui.graphics.Color.White.wcagContrastRatio(velvet.bottomVelvet) >= 10.0f)

        val immStageSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/components/ImmersiveFadeCoverStage.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("沉浸歌词页应具备镜像高斯模糊封面微雾与抗色带丝绒微粒", immStageSrc.contains("TileMode.MIRROR") && immStageSrc.contains("ImmersiveVelvetGrainCache"))
        assertTrue("沉浸歌词页柔雾云雾动画应严格门控暂停/封面页 0 FPS", immStageSrc.contains("val shouldAnimateMistClouds = !showFullBleedArtwork"))

        // 3. 三款动态背景升级（流体极光丝绸折光+轻呼吸 / 律动光晕光学日冕+带尾波纹 / 暗夜星尘银河AGSL+四芒星芒+高频微闪）
        val bgEngineSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/components/NowPlayingAmbientBackgroundEngine.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("流体极光 AGSL 应含丝绸折光褶皱 silkRidge、轻音乐呼吸 uAudio 与 IGN 抗色带", bgEngineSrc.contains("silkRidge") && bgEngineSrc.contains("uniform float2 uAudio;") && bgEngineSrc.contains("ignDither"))
        assertTrue("律动光晕应升级 SCREEN 光学日冕提纯与带内侧拖尾光带的节拍波纹", bgEngineSrc.contains("enableScreenBlend(shaderPool.rhythmGlowStrokePaint") && bgEngineSrc.contains("tailLagPx"))
        assertTrue("暗夜星尘应含银河丝缕星云 AGSL 与预烘焙四芒星芒精灵", bgEngineSrc.contains("class StarlightNebulaAgslRendererApi33") && bgEngineSrc.contains("bakeFourPointStarSprites"))

        // 仿真验证：流体极光与暗夜星尘接入真实遥测可平滑呼吸，并在暂停后彻底收敛至 0 FPS
        val fluidSim = com.concept.music.ui.components.AmbientBackgroundSimulation(seed = 2026)
        repeat(120) {
            fluidSim.step(
                dtSec = 1f / 60f,
                isPlaying = true,
                style = com.concept.music.ui.viewmodel.PlayerBackgroundStyle.FLUID_AURORA,
                telemetryActive = true,
                rawTelemetryBass = 0.78f,
                rawTelemetryMid = 0.65f,
                rawTelemetryHigh = 0.50f
            )
        }
        assertTrue("流体极光在实时音频下应平滑抬升轻音乐呼吸包络", fluidSim.fluidAudioBloom > 0.25f && fluidSim.fluidBassBreath > 0.35f)
        var fluidRunning = true
        repeat(240) {
            if (fluidRunning) {
                fluidRunning = fluidSim.step(dtSec = 1f / 60f, isPlaying = false, style = com.concept.music.ui.viewmodel.PlayerBackgroundStyle.FLUID_AURORA)
            }
        }
        assertFalse("流体极光暂停后音频呼吸与动量应彻底归零并停帧 0 FPS", fluidRunning)
        assertEquals(0f, fluidSim.fluidAudioBloom, 0.0001f)

        val starSim = com.concept.music.ui.components.AmbientBackgroundSimulation(seed = 2027)
        repeat(90) {
            starSim.step(
                dtSec = 1f / 60f,
                isPlaying = true,
                style = com.concept.music.ui.viewmodel.PlayerBackgroundStyle.STARLIGHT_NEBULA,
                telemetryActive = true,
                rawTelemetryBass = 0.45f,
                rawTelemetryMid = 0.52f,
                rawTelemetryHigh = 0.85f
            )
        }
        assertTrue("暗夜星尘在高频音色下应平滑抬升高频星芒轻闪与银河呼吸包络", starSim.starHighSparkle > 0.40f && starSim.starNebulaBloom > 0.20f)
        var starRunning = true
        repeat(240) {
            if (starRunning) {
                starRunning = starSim.step(dtSec = 1f / 60f, isPlaying = false, style = com.concept.music.ui.viewmodel.PlayerBackgroundStyle.STARLIGHT_NEBULA)
            }
        }
        assertFalse("暗夜星尘暂停后高频星闪与星云呼吸应彻底归零并停帧 0 FPS", starRunning)
        assertEquals(0f, starSim.starHighSparkle, 0.0001f)
    }

    @Test
    fun testZeroVisualLossPerformanceMemoryAndOffloadContracts() {
        val root = generateSequence(java.io.File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
            .first { java.io.File(it, "app/src/main/java/com/concept/music/ui/navigation/MainAppScaffold.kt").exists() }

        // 1. 沉浸柔雾微澜：零每帧 Brush 分配复用池 + 1/4 降采样镜像模糊 + derivedStateOf 零重组挂载 + 30/24 FPS 稳态节流
        val immSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/components/ImmersiveFadeCoverStage.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("沉浸柔雾微澜应使用原生 Shader 复用池 ImmersiveMistVeilDrawPool 实现 Draw-Phase 零分配", immSrc.contains("class ImmersiveMistVeilDrawPool"))
        assertTrue("沉浸背景挂载门控应走 derivedStateOf 消除过渡期 ~50 次重组", immSrc.contains("derivedStateOf { !showFullBleedArtwork || veilProgressState.value > 0.004f }"))
        assertTrue("沉浸全屏封面应在切入歌词/横屏淡出后按需卸载并释放 Offscreen FBO", immSrc.contains("derivedStateOf { showFullBleedArtwork || artworkAlphaState.value > 0.004f }"))
        assertTrue("沉浸柔雾模糊应采用 1/4 分辨率降采样 RenderEffect (mistDownsampleFactor)", immSrc.contains("val mistDownsampleFactor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) 4f else 1f"))
        assertTrue("沉浸超缓云雾漂移应限帧 30/24 FPS 降低 75% 背景 GPU 过绘", immSrc.contains("explicitMaxFps = if (isPowerSaveMode) 24 else 30"))

        // 2. 预热缓存键与沉浸柔雾解码尺寸 100% 对齐，杜绝 400x400 冗余解码
        val overlaySrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/navigation/MainGlobalOverlaysHost.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("沉浸模式封面预热应写入匹配的 _mist_s 内存缓存键", overlaySrc.contains("\${thumb400}_mist_s\$mistDecodeSize"))

        // 3. 动态背景 AGSL 数学化简（去 pow / 去 length 后平方）+ 后台异步精灵烘焙 + Offload 无微顿遥测分层
        val bgSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/components/NowPlayingAmbientBackgroundEngine.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("流体极光 AGSL 应使用代数连乘替代 pow(x, 4.0) 消除超越函数与 0 底数风险", bgSrc.contains("ridgeB2 * ridgeB2") && !bgSrc.contains("pow(max(0.0, 1.0 - abs(foldB))"))
        assertTrue("暗夜星尘 AGSL 应直接计算平方距离 dot(dv0, dv0) 省去 3 次每像素 sqrt", bgSrc.contains("dot(dv0, dv0) / (r0 * r0)"))
        assertTrue("律动光晕与暗夜星尘切歌精灵烘焙应异步下沉 Dispatchers.Default 避免阻塞 120Hz 主线程", bgSrc.contains("ensureRhythmDualSlotPaletteAsync(") && bgSrc.contains("ensureStarlightDualSlotPaletteAsync("))
        assertTrue("流体极光/暗夜星尘遥测应标记非紧急 Offload 退出以消除亮屏音频微顿", bgSrc.contains("val urgentOffloadExit = backgroundStyle == PlayerBackgroundStyle.RHYTHM_HALO"))

        // 4. AudioRhythmTelemetry 分级引用计数契约（线程安全 + 区分紧急/非紧急 Offload 退出）
        com.concept.music.service.AudioRhythmTelemetry.acquireConsumer(urgentOffloadExit = false)
        try {
            assertTrue("轻呼吸遥测应启用采样", com.concept.music.service.AudioRhythmTelemetry.telemetrySamplingEnabled)
            assertFalse("轻呼吸遥测不应触发亮屏强拆 Audio Offload", com.concept.music.service.AudioRhythmTelemetry.requiresImmediateOffloadExit)

            com.concept.music.service.AudioRhythmTelemetry.acquireConsumer(urgentOffloadExit = true)
            try {
                assertTrue("律动光晕/频谱等强实时消费者应要求立即退出 Audio Offload", com.concept.music.service.AudioRhythmTelemetry.requiresImmediateOffloadExit)
            } finally {
                com.concept.music.service.AudioRhythmTelemetry.releaseConsumer(urgentOffloadExit = true)
            }
            assertTrue("释放强实时消费者后若轻呼吸仍在，采样应保持开启", com.concept.music.service.AudioRhythmTelemetry.telemetrySamplingEnabled)
            assertFalse("释放强实时消费者后不应再要求立即退出 Offload", com.concept.music.service.AudioRhythmTelemetry.requiresImmediateOffloadExit)
        } finally {
            com.concept.music.service.AudioRhythmTelemetry.releaseConsumer(urgentOffloadExit = false)
        }
        assertFalse("全部消费者释放后应彻底停采", com.concept.music.service.AudioRhythmTelemetry.telemetrySamplingEnabled)
        assertFalse(com.concept.music.service.AudioRhythmTelemetry.requiresImmediateOffloadExit)
    }
}
