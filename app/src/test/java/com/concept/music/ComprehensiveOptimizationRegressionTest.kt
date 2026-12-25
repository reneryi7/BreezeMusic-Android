package com.concept.music

import com.concept.music.data.kugou.*
import com.concept.music.data.model.Song
import com.concept.music.service.*
import com.concept.music.ui.library.findDuplicateSongsInPlaylist
import com.concept.music.ui.settings.SettingsCategory
import com.concept.music.ui.settings.SettingsSearchCatalog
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
}
