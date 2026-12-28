package com.concept.music

import com.concept.music.data.kugou.AccountRepository
import com.concept.music.data.kugou.AuthRepository
import com.concept.music.data.kugou.AuthState
import com.concept.music.data.kugou.DeviceIdentity
import com.concept.music.data.kugou.DirectKugouTransport
import com.concept.music.data.kugou.FastModelTypeAdapters
import com.concept.music.data.kugou.KugouSession
import com.concept.music.data.kugou.KugouSigner
import com.concept.music.data.kugou.SavedAccount
import com.concept.music.data.kugou.SessionStore
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.FmChannel
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.LyricLine
import com.concept.music.data.model.LyricWord
import com.concept.music.data.model.Playlist
import com.concept.music.data.model.RankItem
import com.concept.music.data.model.Song
import com.concept.music.data.recommendation.SongLangTag
import com.concept.music.data.recommendation.SongTagMeta
import com.concept.music.data.recommendation.SongTagMetadataCache
import com.concept.music.data.repository.LocalListenEvent
import com.concept.music.data.repository.LocalListenStatsStore
import com.concept.music.data.repository.LocalListenTrackRecord
import com.concept.music.ui.viewmodel.SavedPlayQueue
import com.concept.music.util.AtomicFilePersistence
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class StartupAndSerializationOptimizationTest {

    private fun resolveProjectFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("..", relativePath)
        )
        return candidates.firstOrNull { it.exists() } ?: File(relativePath)
    }

    @Test
    fun fastAdapters_roundTripMatchesLegacyBareGsonWireFormat() {
        val bareGson = Gson()
        val fastGson = KugouSigner.gson

        val sampleSong = Song(
            id = "s_001",
            title = "晴天.flac",
            artist = "周杰伦",
            artistId = "3520",
            album = "叶惠美",
            albumId = "978132",
            coverUrl = "https://imge.kugou.com/stdmusic/400/test.jpg",
            durationMs = 269_000L,
            hash = "0123456789abcdef0123456789abcdef",
            hash128 = "11111111111111111111111111111111",
            hash320 = "22222222222222222222222222222222",
            hashFlac = "33333333333333333333333333333333",
            hashHiRes = "44444444444444444444444444444444",
            isVip = true,
            isLossless = true,
            isHiRes = true,
            albumAudioId = 12345678L,
            audioId = 87654321L,
            mixSongId = "998877",
            quality = "high",
            availableQualities = listOf(AudioQuality.STANDARD, AudioQuality.HIGH, AudioQuality.LOSSLESS, AudioQuality.HI_RES),
            actualPlayQuality = AudioQuality.HI_RES,
            bitrateKbps = 2400,
            fileSizeByte = 42_000_000L,
            climaxStartMs = 62_000L,
            climaxEndMs = 98_000L,
            publishDate = "2003-07-31",
            versionTag = "24bit",
            heatLevel = 95,
            ownerCount = 12000
        )
        val expectedSong = sampleSong.sanitizeFromJson()
        val fastJson = fastGson.toJson(sampleSong)
        val fromFast = fastGson.fromJson(fastJson, Song::class.java)
        val fromBare = bareGson.fromJson(fastJson, Song::class.java).sanitizeFromJson()
        assertEquals(expectedSong, fromFast)
        assertEquals(expectedSong, fromBare)
        assertEquals(expectedSong, FastModelTypeAdapters.parseSongJson(fastJson))

        val sampleMeta = SongTagMeta(
            languageCode = "L1",
            isInferredLanguage = false,
            contentFlags = setOf("N2", "S9"),
            styleIds = setOf("pop", "rock"),
            rawLanguage = "国语",
            updatedAtMs = 1730000000000L
        )
        assertEquals(sampleMeta, fastGson.fromJson(bareGson.toJson(sampleMeta), SongTagMeta::class.java))
        assertEquals(sampleMeta, bareGson.fromJson(fastGson.toJson(sampleMeta), SongTagMeta::class.java))

        val samplePlaylist = Playlist(
            id = "pl_1",
            title = "深夜车机歌单",
            coverUrl = "https://imge.kugou.com/test.jpg",
            trackCount = 42,
            description = "测试简介",
            creatorName = "微风",
            isCreatedByMe = true,
            listId = 55L,
            globalCollectionId = "collection_3_55"
        )
        assertEquals(samplePlaylist, fastGson.fromJson(bareGson.toJson(samplePlaylist), Playlist::class.java))

        val sampleRank = RankItem(
            rankId = 8888,
            rankName = "酷狗TOP500",
            coverUrl = "https://imge.kugou.com/rank.jpg",
            updateFrequency = "每天更新",
            topSongsPreview = listOf("1. 晴天 - 周杰伦", "2. 七里香 - 周杰伦"),
            rankType = 1,
            category = "热门",
            totalSongs = 500
        )
        assertEquals(sampleRank, fastGson.fromJson(bareGson.toJson(sampleRank), RankItem::class.java))

        val sampleFm = FmChannel(id = "fm_1", name = "驾车", coverUrl = "https://imge.kugou.com/fm.jpg", desc = "沿途好歌")
        assertEquals(sampleFm, fastGson.fromJson(bareGson.toJson(sampleFm), FmChannel::class.java))

        val sampleQueue = SavedPlayQueue(
            id = "q_1",
            title = "晴天 等 1 首",
            songs = listOf(expectedSong),
            currentIndex = 0,
            updatedAtMs = 1730000001234L,
            isPersonalFm = true,
            sourceKey = "personal_fm"
        )
        assertEquals(sampleQueue, fastGson.fromJson(bareGson.toJson(sampleQueue), SavedPlayQueue::class.java))

        val sampleStats = LocalListenStatsStore(
            version = 2,
            deviceId = "oppo_pcam00",
            tracks = linkedMapOf(
                "h:0123456789abcdef0123456789abcdef" to LocalListenTrackRecord(
                    songKey = "h:0123456789abcdef0123456789abcdef",
                    song = expectedSong,
                    totalPlayCount = 9,
                    totalPlayedMs = 1_800_000L,
                    lastPlayedAtMs = 1730000005555L
                )
            ),
            events = arrayListOf(
                LocalListenEvent(
                    eventId = "ev_1",
                    songKey = "h:0123456789abcdef0123456789abcdef",
                    timestampMs = 1730000005555L,
                    playedMs = 220_000L,
                    deviceId = "oppo_pcam00",
                    syncSource = "local"
                )
            )
        )
        assertEquals(sampleStats, fastGson.fromJson(bareGson.toJson(sampleStats), LocalListenStatsStore::class.java))

        val sampleLyric = LyricData(
            lines = listOf(
                LyricLine(
                    startTimeMs = 12_000L,
                    durationMs = 4_000L,
                    text = "故事的小黄花",
                    words = listOf(
                        LyricWord(startTimeMs = 0L, durationMs = 1000L, text = "故事"),
                        LyricWord(startTimeMs = 1000L, durationMs = 3000L, text = "的小黄花")
                    ),
                    translation = "The little yellow flower",
                    phonetic = "gu shi de xiao huang hua"
                )
            ),
            rawText = "[00:12.00]故事的小黄花",
            isKrc = true
        )
        assertEquals(sampleLyric, fastGson.fromJson(bareGson.toJson(sampleLyric), LyricData::class.java))

        val accounts = listOf(
            SavedAccount(userId = "2019726419", nickname = "微风用户", avatarUrl = "https://imge.kugou.com/a.jpg", autoClaim = true, completedDay = "2026-12-08", needsLogin = false)
        )
        val accountsJson = bareGson.toJson(accounts)
        assertEquals(accounts, FastModelTypeAdapters.parseSavedAccountsJson(accountsJson))

        val session = KugouSession(userId = "2019726419", token = "tok_abc", t1 = "t1_xyz", vipToken = "vip_123")
        assertEquals(session, fastGson.fromJson(bareGson.toJson(session), KugouSession::class.java))

        val dev = DeviceIdentity(guid = "g1", mid = "m1", dev = "PH12345678", dfid = "dfid_real", brand = "OPPO", model = "PCAM00", flavor = "phone")
        assertEquals(dev, fastGson.fromJson(bareGson.toJson(dev), DeviceIdentity::class.java))
    }

    @Test
    fun fastAdapters_handleNullAndMalformedFieldsWithoutCrash() {
        val fastGson = KugouSigner.gson
        val dirtySong = fastGson.fromJson(
            """{"id":null,"title":null,"artist":null,"availableQualities":[null,"INVALID","HIGH"],"actualPlayQuality":"UNKNOWN","durationMs":"bad"}""",
            Song::class.java
        )
        assertNotNull(dirtySong)
        assertEquals("", dirtySong.id)
        assertEquals("", dirtySong.title)
        assertEquals(listOf(AudioQuality.HIGH), dirtySong.availableQualities)
        assertNull(dirtySong.actualPlayQuality)

        val emptyStats = fastGson.fromJson("""{"version":0,"deviceId":null,"tracks":null,"events":[null,{"eventId":null}]}""", LocalListenStatsStore::class.java)
        assertNotNull(emptyStats)
        assertEquals(1, emptyStats.version)
        assertEquals("local_android", emptyStats.deviceId)
        assertTrue(emptyStats.tracks.isEmpty())
        assertEquals(1, emptyStats.events.size)
        assertTrue(emptyStats.events.first().eventId.isNotBlank())
    }

    @Test
    fun fastAdapters_benchmarkOutperformsReflectionGsonPlusSanitize() {
        val bareGson = Gson()
        val fastGson = KugouSigner.gson
        val songs = List(500) { i ->
            Song(
                id = "id_$i",
                title = "测试曲目 $i",
                artist = "歌手 $i",
                album = "专辑 $i",
                coverUrl = "https://imge.kugou.com/stdmusic/150/cover_$i.jpg",
                durationMs = 210_000L + i * 100L,
                hash = String.format("%032x", i + 1),
                hash128 = String.format("%032x", i + 1001),
                hash320 = String.format("%032x", i + 2001),
                hashFlac = String.format("%032x", i + 3001),
                isLossless = true,
                availableQualities = listOf(AudioQuality.STANDARD, AudioQuality.HIGH, AudioQuality.LOSSLESS)
            )
        }
        val legacyJson = bareGson.toJson(songs)
        val fastSparseJson = fastGson.toJson(songs)
        assertTrue(
            "Sparse Song JSON should shrink payload by >50% (sparse=${fastSparseJson.length} vs legacy=${legacyJson.length})",
            fastSparseJson.length * 2 < legacyJson.length
        )
        val songListType = object : TypeToken<List<Song>>() {}.type

        // Warmup JIT
        repeat(5) {
            bareGson.fromJson<List<Song>>(legacyJson, songListType).map { it.sanitizeFromJson() }
            fastGson.fromJson<List<Song>>(fastSparseJson, songListType)
        }

        val t0 = System.nanoTime()
        repeat(25) {
            val legacy = bareGson.fromJson<List<Song>>(legacyJson, songListType).map { it.sanitizeFromJson() }
            assertEquals(500, legacy.size)
        }
        val legacyMs = (System.nanoTime() - t0) / 1_000_000.0

        val t1 = System.nanoTime()
        repeat(25) {
            val fast = fastGson.fromJson<List<Song>>(fastSparseJson, songListType)
            assertEquals(500, fast.size)
        }
        val fastMs = (System.nanoTime() - t1) / 1_000_000.0
        println("[PerfBench] 25x500 Song parse: legacy full+reflection+sanitize=${"%.2f".format(legacyMs)}ms (${legacyJson.length}B), fast sparse streaming=${"%.2f".format(fastMs)}ms (${fastSparseJson.length}B), speedup=${"%.2f".format(legacyMs / fastMs.coerceAtLeast(0.01))}x")
        assertTrue("FastModelTypeAdapters sparse streaming should be >1.8x faster ($fastMs ms vs $legacyMs ms)", fastMs * 1.8 < legacyMs)
    }

    @Test
    fun accountRepository_initDoesNotInvokeBlockingSessionDecryptOnMainThread() {
        val decryptCalls = AtomicInteger(0)
        val fakeStore = object : SessionStore {
            private var active: String? = "2019726419"
            private var savedAccounts = listOf(SavedAccount("2019726419", "微风用户"))
            private var cached: KugouSession? = null
            private val diskSession = KugouSession("2019726419", "real_token_123")
            private val dev = DeviceIdentity("guid1", "mid1", "PH12345678", dfid = "dfid_ok")

            override fun accounts(): List<SavedAccount> = savedAccounts
            override fun saveAccounts(accounts: List<SavedAccount>) { savedAccounts = accounts }
            override fun activeId(): String? = active
            override fun setActive(id: String?) { active = id }
            override fun peekCachedSession(id: String): KugouSession? = cached?.takeIf { it.userId == id }
            override fun hasSessionRecord(id: String): Boolean = id == diskSession.userId
            override fun session(id: String): KugouSession? {
                decryptCalls.incrementAndGet()
                return diskSession.takeIf { it.userId == id }?.also { cached = it }
            }
            override fun saveSession(session: KugouSession) { cached = session }
            override fun removeSession(id: String) { cached = null }
            override fun device(): DeviceIdentity = dev
            override fun saveDfid(dfid: String) {}
        }

        val transport = DirectKugouTransport(fakeStore::device)
        val auth = AuthRepository(transport, fakeStore)
        val repo = AccountRepository(fakeStore, auth, transport)

        // 构造完成时应直接 READY 且 0 次触发 KeyStore 同步解密！
        assertEquals(AuthState.READY, repo.state.value.auth)
        assertEquals("2019726419", repo.state.value.currentId)
        assertEquals(0, decryptCalls.get())

        // 后台预热触发 1 次解密并缓存进 activeSnapshot；后续 context() 0 次额外解密
        repo.prewarmSession("2019726419")
        assertEquals(1, decryptCalls.get())
        val ctx = repo.context()
        assertNotNull(ctx)
        assertEquals("real_token_123", ctx?.session?.token)
        assertEquals(1, decryptCalls.get())
    }

    @Test
    fun atomicFilePersistence_noFsyncModePreservesAtomicityAndRollbackOnError() {
        val tempDir = Files.createTempDirectory("atomic_nofsync_test").toFile()
        try {
            val target = File(tempDir, "cache.json")
            AtomicFilePersistence.writeJsonAtomically(target, syncToDisk = false) { writer ->
                writer.write("""{"v":1}""")
            }
            assertEquals("""{"v":1}""", target.readModuleSourceText(Charsets.UTF_8))

            var failed = false
            try {
                AtomicFilePersistence.writeJsonAtomically(target, syncToDisk = false) { writer ->
                    writer.write("""{"v":2""")
                    throw IllegalStateException("simulated crash mid-write")
                }
            } catch (_: IllegalStateException) {
                failed = true
            }
            assertTrue(failed)
            assertEquals("""{"v":1}""", target.readModuleSourceText(Charsets.UTF_8))
            assertTrue(tempDir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun songTagMetadataCache_resolveFastWithLoadDiskFalseSkipsDiskReadUntilLoaded() {
        val tempDir = Files.createTempDirectory("song_tag_lazy_test").toFile()
        try {
            val cacheFile = File(tempDir, "song_tag_meta_cache_v1.json")
            val song = Song(id = "s1", title = "Secret Track", artist = "Mystery", hash = "abcdefabcdefabcdefabcdefabcdefab")
            val diskPayload = mapOf(
                "h:abcdefabcdefabcdefabcdefabcdefab" to SongTagMeta(
                    languageCode = SongLangTag.CANTONESE.code,
                    isInferredLanguage = false,
                    rawLanguage = "粤语"
                )
            )
            cacheFile.writeText(KugouSigner.gson.toJson(diskPayload), Charsets.UTF_8)

            val cache = SongTagMetadataCache(context = null, customCacheFile = cacheFile)
            // loadDiskIfNeeded = false 不触发磁盘加载，仅保守本地推断
            val fastNoDisk = cache.resolveFast(song, loadDiskIfNeeded = false)
            assertTrue(fastNoDisk.isInferredLanguage)
            assertFalse(fastNoDisk.languageCode == SongLangTag.CANTONESE.code)

            // 显式加载后立即命中磁盘权威粤语标签
            val withDisk = cache.resolveFast(song, loadDiskIfNeeded = true)
            assertFalse(withDisk.isInferredLanguage)
            assertEquals(SongLangTag.CANTONESE.code, withDisk.languageCode)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun startupArchitectureContracts_baselineProfileDiskPrewarmAndAudioOnlyRenderersPresent() {
        val baselineProfile = resolveProjectFile("app/src/main/baseline-prof.txt")
        assertTrue("baseline-prof.txt must exist for ART speed-profile AOT compilation", baselineProfile.exists())
        val profileContent = baselineProfile.readModuleSourceText(Charsets.UTF_8)
        assertTrue(profileContent.contains("Lcom/concept/music/ConceptMusicApp;"))
        assertTrue(profileContent.contains("FastModelTypeAdapters"))
        assertTrue(profileContent.contains("PullToRefresh"))

        val appFile = resolveProjectFile("app/src/main/java/com/concept/music/ConceptMusicApp.kt").readModuleSourceText(Charsets.UTF_8)
        val onCreateBody = appFile.substringAfter("override fun onCreate()").substringBefore("private suspend fun prewarmStartupResumeTrack")
        val ioLaunchIdx = onCreateBody.indexOf("CoroutineScope(SupervisorJob() + Dispatchers.IO).launch")
        val dnsRegIdx = onCreateBody.indexOf("registerNetworkChangeDnsInvalidation")
        assertTrue("registerNetworkChangeDnsInvalidation must run inside IO coroutine, not synchronously on Main Thread", ioLaunchIdx in 0 until dnsRegIdx)
        assertTrue("Coil DiskLruCache journal should be prewarmed during startup IO", onCreateBody.contains("openSnapshot(\"__breeze_journal_warmup__\")"))

        val playbackSvc = resolveProjectFile("app/src/main/java/com/concept/music/service/PlaybackService.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(playbackSvc.contains("override fun buildVideoRenderers("))
        assertTrue(playbackSvc.contains("override fun buildTextRenderers("))
        assertTrue(playbackSvc.contains("override fun buildCameraMotionRenderers("))
    }
}
