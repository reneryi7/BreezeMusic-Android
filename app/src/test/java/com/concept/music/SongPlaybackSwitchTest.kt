package com.concept.music

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.concept.music.data.kugou.*
import com.concept.music.data.model.*
import com.concept.music.data.repository.PlaybackHistoryRepository
import com.concept.music.data.vip.VipManager
import com.concept.music.ui.viewmodel.MusicPlayerViewModel
import com.concept.music.ui.viewmodel.PlayMode
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.lang.reflect.Proxy

@OptIn(ExperimentalCoroutinesApi::class)
class SongPlaybackSwitchTest {

    private val testDispatcher = StandardTestDispatcher()

    private val song1 = Song(
        id = "song_1",
        hash = "hash_1",
        title = "第一首歌",
        artist = "歌手A",
        durationMs = 200_000L,
        availableQualities = listOf(AudioQuality.STANDARD, AudioQuality.LOSSLESS)
    )

    private val song2 = Song(
        id = "song_2",
        hash = "hash_2",
        title = "第二首歌",
        artist = "歌手B",
        durationMs = 180_000L,
        availableQualities = listOf(AudioQuality.STANDARD, AudioQuality.HIGH, AudioQuality.HI_RES)
    )

    private val song3 = Song(
        id = "song_3",
        hash = "hash_3",
        title = "第三首歌",
        artist = "歌手C",
        durationMs = 240_000L,
        availableQualities = listOf(AudioQuality.STANDARD)
    )

    private val lyricData1 = LyricData(
        lines = listOf(
            LyricLine(startTimeMs = 0L, durationMs = 5000L, text = "第一首歌歌词 第一行"),
            LyricLine(startTimeMs = 5000L, durationMs = 5000L, text = "第一首歌歌词 第二行")
        )
    )

    private val lyricData2 = LyricData(
        lines = listOf(
            LyricLine(startTimeMs = 0L, durationMs = 4000L, text = "第二首歌歌词 第一行"),
            LyricLine(startTimeMs = 4000L, durationMs = 6000L, text = "第二首歌歌词 第二行")
        )
    )

    private val lyricData3 = LyricData(
        lines = listOf(
            LyricLine(startTimeMs = 0L, durationMs = 3000L, text = "第三首歌歌词 第一行")
        )
    )

    private lateinit var fakePlayerHolder: FakePlayerHolder
    private lateinit var viewModel: MusicPlayerViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)

        // 1. 设置可读写模拟 SharedPreferences（保留未写入键的既有默认返回值）
        val prefStore = java.util.concurrent.ConcurrentHashMap<String, Any?>()
        val editorProxy = Proxy.newProxyInstance(
            SharedPreferences.Editor::class.java.classLoader,
            arrayOf(SharedPreferences.Editor::class.java)
        ) { proxy, method, args ->
            when (method.name) {
                "putString", "putBoolean", "putFloat", "putInt", "putLong" -> {
                    val key = args?.getOrNull(0) as? String
                    val value = args?.getOrNull(1)
                    if (key != null) {
                        if (value == null) prefStore.remove(key) else prefStore[key] = value
                    }
                    proxy
                }
                "remove" -> {
                    val key = args?.getOrNull(0) as? String
                    if (key != null) prefStore.remove(key)
                    proxy
                }
                "clear" -> {
                    prefStore.clear()
                    proxy
                }
                "commit" -> true
                "apply" -> null
                else -> when (method.returnType) {
                    Boolean::class.javaPrimitiveType -> true
                    Void.TYPE -> null
                    else -> proxy
                }
            }
        } as SharedPreferences.Editor

        val prefsProxy = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java)
        ) { _, method, args ->
            val key = args?.getOrNull(0) as? String
            when (method.name) {
                "getString" -> (if (key != null && prefStore.containsKey(key)) prefStore[key] as? String else null)
                    ?: (args?.getOrNull(1) as? String)
                    ?: "VINYL"
                "getBoolean" -> (if (key != null) prefStore[key] as? Boolean else null)
                    ?: (args?.getOrNull(1) as? Boolean)
                    ?: false
                "getFloat" -> (if (key != null) prefStore[key] as? Float else null)
                    ?: (args?.getOrNull(1) as? Float)
                    ?: 1.0f
                "getInt" -> (if (key != null) prefStore[key] as? Int else null)
                    ?: (args?.getOrNull(1) as? Int)
                    ?: 0
                "getLong" -> (if (key != null) prefStore[key] as? Long else null)
                    ?: (args?.getOrNull(1) as? Long)
                    ?: 0L
                "contains" -> key != null && prefStore.containsKey(key)
                "edit" -> editorProxy
                else -> null
            }
        } as SharedPreferences

        val app = TestApplication(prefsProxy)

        // 2. 初始化 VipManager 用于测试
        val dummyTransport = object : KugouTransport {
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
            ): ApiResponse = ApiResponse(JsonObject())
        }

        val dummyStore = TestSessionStore()
        val authRepo = AuthRepository(dummyTransport, dummyStore)
        val accountRepo = AccountRepository(dummyStore, authRepo, dummyTransport)
        accountRepo.select("user_1")

        val verification = VerificationCoordinator(dummyTransport)
        val vipRepo = VipRepository(dummyTransport, accountRepo, verification)

        // 模拟 LyricRepository，使用 internal 测试辅助方法预填充歌词缓存（零反射）
        val lyricRepo = LyricRepository(dummyTransport)
        lyricRepo.putCacheForTest(song1.id, lyricData1)
        lyricRepo.putCacheForTest(song2.id, lyricData2)
        lyricRepo.putCacheForTest(song3.id, lyricData3)

        val musicRepo = MusicApiRepository(dummyTransport, accountRepo) { dummyStore.device() }

        // 预设音频解析结果缓存（零反射）
        musicRepo.putPlaybackCacheForTest("hash_1_${AudioQuality.LOSSLESS.apiValue}", PlaybackResult("http://audio.kugou.com/1.mp3", AudioQuality.LOSSLESS, 850, 20_000_000L))
        musicRepo.putPlaybackCacheForTest("hash_1_${AudioQuality.HIGH.apiValue}", PlaybackResult("http://audio.kugou.com/1.mp3", AudioQuality.HIGH, 320, 10_000_000L))
        musicRepo.putPlaybackCacheForTest("hash_1_${AudioQuality.STANDARD.apiValue}", PlaybackResult("http://audio.kugou.com/1.mp3", AudioQuality.STANDARD, 128, 5_000_000L))
        musicRepo.putPlaybackCacheForTest("hash_2_${AudioQuality.HI_RES.apiValue}", PlaybackResult("http://audio.kugou.com/2.mp3", AudioQuality.HI_RES, 1500, 40_000_000L))
        musicRepo.putPlaybackCacheForTest("hash_2_${AudioQuality.HIGH.apiValue}", PlaybackResult("http://audio.kugou.com/2.mp3", AudioQuality.HIGH, 320, 10_000_000L))
        musicRepo.putPlaybackCacheForTest("hash_2_${AudioQuality.STANDARD.apiValue}", PlaybackResult("http://audio.kugou.com/2.mp3", AudioQuality.STANDARD, 128, 4_000_000L))
        musicRepo.putPlaybackCacheForTest("hash_3_${AudioQuality.HIGH.apiValue}", PlaybackResult("http://audio.kugou.com/3.mp3", AudioQuality.STANDARD, 128, 6_000_000L))
        musicRepo.putPlaybackCacheForTest("hash_3_${AudioQuality.STANDARD.apiValue}", PlaybackResult("http://audio.kugou.com/3.mp3", AudioQuality.STANDARD, 128, 6_000_000L))

        val historyRepo = PlaybackHistoryRepository(null)

        VipManager.initializeForTest(
            accounts = accountRepo,
            auth = authRepo,
            vip = vipRepo,
            verification = verification,
            music = musicRepo,
            lyric = lyricRepo,
            history = historyRepo
        )

        fakePlayerHolder = FakePlayerHolder()
        viewModel = MusicPlayerViewModel(app)
        viewModel.playerOverride = fakePlayerHolder.player
    }

    @After
    fun tearDown() {
        KugouCsccReporter.eventObserverForTest = null
        runCatching { androidx.lifecycle.ViewModel::class.java.declaredMethods.firstOrNull { it.name.startsWith("clear") }?.apply { isAccessible = true }?.invoke(viewModel) }
        Dispatchers.resetMain()
        runCatching { VipManager.accounts.select("user_1") }
    }

    @Test
    fun testInitialPlayback_SetsCorrectAudioAndLyric() = runTest(testDispatcher) {
        val queue = listOf(song1, song2, song3)
        viewModel.playSong(song1, queue)
        testScheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("第一首歌", state.currentSong?.title)
        assertEquals(0, state.currentIndex)
        assertEquals("第一首歌歌词 第一行", state.currentLyric.lines.firstOrNull()?.text)
        assertEquals("song_1", fakePlayerHolder.currentMediaItem?.mediaId)
    }

    @Test
    fun testSkipToNext_SwitchesAudioAndLyricSynchronously() = runTest(testDispatcher) {
        val queue = listOf(song1, song2, song3)
        viewModel.playSong(song1, queue)
        testScheduler.advanceUntilIdle()

        // 第一次点击下一首：应该切到 song2
        viewModel.skipToNext()
        testScheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("第二首歌", state.currentSong?.title)
        assertEquals(1, state.currentIndex)
        assertEquals("song_2", state.currentSong?.id)
        assertEquals("第二首歌歌词 第一行", state.currentLyric.lines.firstOrNull()?.text)
        assertEquals("song_2", fakePlayerHolder.currentMediaItem?.mediaId)
    }

    @Test
    fun testConsecutiveSkipToNext_AdvancesToThirdSongWithoutRepeatingSecond() = runTest(testDispatcher) {
        val queue = listOf(song1, song2, song3)
        viewModel.playSong(song1, queue)
        testScheduler.advanceUntilIdle()

        // 第一次点下一首：切到 song2
        viewModel.skipToNext()
        testScheduler.advanceUntilIdle()
        assertEquals("第二首歌", viewModel.uiState.value.currentSong?.title)
        assertEquals(1, viewModel.uiState.value.currentIndex)
        assertEquals("第二首歌歌词 第一行", viewModel.uiState.value.currentLyric.lines.firstOrNull()?.text)

        // 第二次点下一首：必须切到 song3，音频与歌词必须同步切换到第三首，绝不会停留在第二首歌词或重复播放第二首
        viewModel.skipToNext()
        testScheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("第三首歌", state.currentSong?.title)
        assertEquals(2, state.currentIndex)
        assertEquals("song_3", state.currentSong?.id)
        assertEquals("第三首歌歌词 第一行", state.currentLyric.lines.firstOrNull()?.text)
        assertEquals("song_3", fakePlayerHolder.currentMediaItem?.mediaId)
    }

    @Test
    fun testSkipToPrevious_SwitchesToPreviousSong() = runTest(testDispatcher) {
        val queue = listOf(song1, song2, song3)
        viewModel.playSong(song2, queue)
        testScheduler.advanceUntilIdle()

        assertEquals("第二首歌", viewModel.uiState.value.currentSong?.title)

        viewModel.skipToPrevious()
        testScheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("第一首歌", state.currentSong?.title)
        assertEquals(0, state.currentIndex)
        assertEquals("第一首歌歌词 第一行", state.currentLyric.lines.firstOrNull()?.text)
    }

    @Test
    fun testSyncPlayer_DoesNotCancelResolutionJobOrRollbackSong() = runTest(testDispatcher) {
        val queue = listOf(song1, song2, song3)
        viewModel.playSong(song1, queue)
        testScheduler.advanceUntilIdle()

        // 开始播放 song2，此时正在解析中
        viewModel.playSong(song2, queue)

        // 模拟 progress updates 周期触发 syncPlayer
        viewModel.syncPlayer()

        // 验证：当前歌曲仍然是 song2，解析任务未被撤销或回滚回 song1
        assertEquals("第二首歌", viewModel.uiState.value.currentSong?.title)
        assertEquals(1, viewModel.uiState.value.currentIndex)

        testScheduler.advanceUntilIdle()
        assertEquals("第二首歌", viewModel.uiState.value.currentSong?.title)
        assertEquals("第二首歌歌词 第一行", viewModel.uiState.value.currentLyric.lines.firstOrNull()?.text)
    }

    @Test
    fun testPlayNext_InsertionMaintainsCurrentIndexCorrectly() = runTest(testDispatcher) {
        val queue = listOf(song1, song2)
        viewModel.playSong(song1, queue)
        testScheduler.advanceUntilIdle()

        viewModel.playNext(song3)

        val updatedQueue = viewModel.uiState.value.playlistQueue
        assertEquals(3, updatedQueue.size)
        assertEquals("song_1", updatedQueue[0].id)
        assertEquals("song_3", updatedQueue[1].id)
        assertEquals("song_2", updatedQueue[2].id)

        // 下一次切歌直接切到插入的 song3
        viewModel.skipToNext()
        testScheduler.advanceUntilIdle()

        assertEquals("第三首歌", viewModel.uiState.value.currentSong?.title)
        assertEquals(1, viewModel.uiState.value.currentIndex)
        assertEquals("第三首歌歌词 第一行", viewModel.uiState.value.currentLyric.lines.firstOrNull()?.text)
    }

    @Test
    fun testAutoTransition_UpdatesStateAndLoadsLyric() = runTest(testDispatcher) {
        val queue = listOf(song1, song2, song3)
        viewModel.playSong(song1, queue)
        testScheduler.advanceUntilIdle()

        // 缓存 song2 到 songsByMediaId
        viewModel.songsByMediaId[song2.id] = song2

        // 模拟 ExoPlayer 自动流转 (reason = MEDIA_ITEM_TRANSITION_REASON_AUTO)
        viewModel.handleSongTransition(song2.id, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
        testScheduler.advanceUntilIdle()

        var retries = 0
        while (viewModel.uiState.value.currentLyric.lines.isEmpty() && retries < 25) {
            Thread.sleep(20)
            testScheduler.advanceUntilIdle()
            retries++
        }

        val state = viewModel.uiState.value
        assertEquals("第二首歌", state.currentSong?.title)
        assertEquals(1, state.currentIndex)
        assertEquals("第二首歌歌词 第一行", state.currentLyric.lines.firstOrNull()?.text)
    }

    @Test
    fun testCopyrightUnavailableTrackAutoSkipsToNextPlayableWithFriendlyToast() = runTest(testDispatcher) {
        viewModel.autoSkipDelayMs = 20L
        val unavailableSong = Song(
            id = "song_no_copyright",
            hash = "hash_no_copyright_403",
            title = "无版权歌曲",
            artist = "歌手X",
            durationMs = 210_000L,
            availableQualities = listOf(AudioQuality.STANDARD)
        )
        val queue = listOf(song1, unavailableSong, song3)
        viewModel.playSong(unavailableSong, queue)
        var retries = 0
        while (viewModel.uiState.value.currentSong?.id != "song_3" && retries < 40) {
            Thread.sleep(25)
            testScheduler.advanceTimeBy(100L)
            testScheduler.advanceUntilIdle()
            retries++
        }

        val state = viewModel.uiState.value
        assertEquals("无版权曲目应自动跳过并起播下一首可播歌曲", "song_3", state.currentSong?.id)
        assertEquals(2, state.currentIndex)
        assertEquals("song_3", fakePlayerHolder.currentMediaItem?.mediaId)
        assertTrue(
            "跳过提示应清晰告知用户已自动跳过无版权曲目: ${state.toastMessage}",
            state.toastMessage?.contains("已自动跳过") == true
        )
    }

    @Test
    fun testAllUnavailableTracksStopSafelyWithoutInfiniteLoop() = runTest(testDispatcher) {
        viewModel.autoSkipDelayMs = 20L
        val bad1 = Song(id = "bad_1", hash = "bad_hash_1", title = "不可播1", artist = "A", durationMs = 180_000L)
        val bad2 = Song(id = "bad_2", hash = "bad_hash_2", title = "不可播2", artist = "B", durationMs = 180_000L)
        viewModel.playSong(bad1, listOf(bad1, bad2))
        var retries = 0
        while ((viewModel.uiState.value.loading || viewModel.uiState.value.error == null) && retries < 60) {
            Thread.sleep(25)
            testScheduler.advanceTimeBy(100L)
            testScheduler.advanceUntilIdle()
            retries++
        }

        val state = viewModel.uiState.value
        assertFalse("队列全部不可播时必须触发防死循环熔断停止加载", state.loading)
        assertFalse("队列全部不可播时必须停止播放", state.isPlaying)
        val msg = state.toastMessage ?: state.error.orEmpty()
        assertTrue(
            "全部不可播时应给出友好收敛提示: $msg",
            msg.contains("暂无版权") || msg.contains("无法播放")
        )
    }

    @Test
    fun testShuffleModeSkipToPreviousBacktracksVisitedHistoryStack() = runTest(testDispatcher) {
        val queue = listOf(song1, song2, song3)
        viewModel.playSong(song1, queue)
        testScheduler.advanceUntilIdle()

        // 切到随机播放（REPEAT_ALL -> REPEAT_ONE -> SHUFFLE）
        viewModel.cyclePlayMode()
        viewModel.cyclePlayMode()
        assertEquals(PlayMode.SHUFFLE, viewModel.uiState.value.playMode)

        // 随机切下一首（记录 song1 入栈）
        viewModel.skipToNext()
        testScheduler.advanceUntilIdle()
        val secondPlayedId = viewModel.uiState.value.currentSong?.id
        assertNotNull(secondPlayedId)
        assertNotEquals("随机切下一首不应原地重复", "song_1", secondPlayedId)

        // 点击上一首必须回溯到真正听过的上一首 song1
        viewModel.skipToPrevious()
        testScheduler.advanceUntilIdle()
        assertEquals("随机模式下点上一首必须精准回溯刚才听过的歌曲", "song_1", viewModel.uiState.value.currentSong?.id)
    }

    @Test
    fun testGuestModePlayback_AllowedWithoutLoginBlock() = runTest(testDispatcher) {
        VipManager.accounts.select(null)
        testScheduler.advanceUntilIdle()
        assertNull(VipManager.accounts.state.value.currentId)
        VipManager.music.putPlaybackCacheForTest("hash_1_${AudioQuality.LOSSLESS.apiValue}", PlaybackResult("http://audio.kugou.com/1.mp3", AudioQuality.LOSSLESS, 850, 20_000_000L))
        VipManager.music.putPlaybackCacheForTest("hash_1_${AudioQuality.HIGH.apiValue}", PlaybackResult("http://audio.kugou.com/1.mp3", AudioQuality.HIGH, 320, 10_000_000L))
        VipManager.music.putPlaybackCacheForTest("hash_1_${AudioQuality.STANDARD.apiValue}", PlaybackResult("http://audio.kugou.com/1.mp3", AudioQuality.STANDARD, 128, 5_000_000L))

        val queue = listOf(song1, song2)
        viewModel.playSong(song1, queue)
        testScheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertNull(state.error)
        assertEquals("第一首歌", state.currentSong?.title)
        assertEquals("song_1", fakePlayerHolder.currentMediaItem?.mediaId)
    }

    @Test
    fun testPlaySongInCurrentQueue_PreservesExistingQueueAndInsertsSong() = runTest(testDispatcher) {
        val queue = listOf(song1, song2)
        viewModel.playSong(song1, queue)
        testScheduler.advanceUntilIdle()

        // 在保持原队列 [song1, song2] 的情况下立即播放队列外的 song3
        viewModel.playSongInCurrentQueue(song3)
        testScheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("第三首歌", state.currentSong?.title)
        assertEquals(3, state.playlistQueue.size)
        assertEquals(listOf("song_1", "song_3", "song_2"), state.playlistQueue.map { it.id })
        assertEquals(1, state.currentIndex)
    }

    @Test
    fun testOpenCommentsForSong_DoesNotInterruptCurrentPlaybackOrWipeQueue() = runTest(testDispatcher) {
        val queue = listOf(song1, song2)
        viewModel.playSong(song1, queue)
        testScheduler.advanceUntilIdle()

        // 查看 song3 的评论，不应打断 song1 的播放或清空队列
        viewModel.openCommentsForSong(song3)
        testScheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("第一首歌", state.currentSong?.title)
        assertEquals(2, state.playlistQueue.size)
        assertEquals("song_3", state.commentTargetSong?.id)
    }

    @Test
    fun testReorderQueueByMoodAndMoveQueueItem_ClearsStalePrefetchedMediaItems() = runTest(testDispatcher) {
        val queue = listOf(song1, song2, song3)
        viewModel.playSong(song1, queue)
        testScheduler.advanceUntilIdle()

        // 模拟 ExoPlayer 队列中存在旧的预加载项 (mediaItems.size == 2)
        val staleNextItem = MediaItem.Builder().setMediaId("stale_song_id").build()
        fakePlayerHolder.mediaItems.add(staleNextItem)
        assertTrue(fakePlayerHolder.mediaItems.any { it.mediaId == "stale_song_id" })

        // 执行拖拽移位，应立即清理旧预加载项并重新预加载
        viewModel.clearPrefetchedPlayerItems()
        assertEquals(1, fakePlayerHolder.mediaItems.size)
        assertEquals("song_1", fakePlayerHolder.mediaItems.first().mediaId)

        fakePlayerHolder.mediaItems.add(staleNextItem)
        viewModel.moveQueueItem(2, 1)
        assertFalse(fakePlayerHolder.mediaItems.any { it.mediaId == "stale_song_id" })
        testScheduler.advanceUntilIdle()
    }

    @Test
    fun testPlaySong_SetsOptimisticPlayingStateImmediately() = runTest(testDispatcher) {
        val queue = listOf(song1, song2)
        viewModel.playSong(song1, queue)

        // 点击歌曲的同一帧（在异步协程完成前），UI 与进度快照应立即呈现播放态
        assertTrue(viewModel.uiState.value.isPlaying)
        assertTrue(viewModel.playbackPositionFlow.value.isPlaying)

        testScheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.isPlaying)
    }

    @Test
    fun testSeekTo_WhileBufferingWithPlayWhenReady_KeepsPlayingStateTrueAndLocksTargetPos() = runTest(testDispatcher) {
        val queue = listOf(song1, song2)
        viewModel.playSong(song1, queue)
        testScheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.isPlaying)

        // 模拟 ExoPlayer 在 seekTo 时进入 STATE_BUFFERING（此时 player.isPlaying 为 false，但 playWhenReady 仍为 true，且底层 position 短暂滞后）
        fakePlayerHolder.simulateBufferingOnSeek = true
        fakePlayerHolder.lagPositionOnSeek = 12_000L

        viewModel.seekTo(85_000L)

        // 验证：播放状态绝不闪变为 false，且当前位置锁定在目标 85_000L 不回弹到 12_000L
        assertTrue("Seek 缓冲期间播放态必须保持为 true，不能跳回暂停", viewModel.uiState.value.isPlaying)
        assertTrue(viewModel.playbackPositionFlow.value.isPlaying)
        assertEquals(85_000L, viewModel.uiState.value.currentPositionMs)
        assertEquals(85_000L, viewModel.playbackPositionFlow.value.positionMs)

        // 缓冲完成后恢复 STATE_READY 并到达目标位置
        fakePlayerHolder.playbackState = Player.STATE_READY
        fakePlayerHolder.isPlaying = true
        fakePlayerHolder.currentPosition = 85_120L
        viewModel.syncPlayer()
        assertTrue(viewModel.uiState.value.isPlaying)
        assertEquals(85_120L, viewModel.playbackPositionFlow.value.positionMs)
        testScheduler.advanceUntilIdle()
    }

    @Test
    fun testBackgroundThrottledTick_DoesNotClipDurationTo2Seconds() = runTest(testDispatcher) {
        var fakeNowMs = 1_000_000L
        viewModel.elapsedRealtimeProviderForTest = { fakeNowMs }
        val recordedEvents = mutableListOf<Triple<String, String, Long>>()
        KugouCsccReporter.eventObserverForTest = { type, song, durMs, _ ->
            recordedEvents += Triple(type, song.id, durMs)
        }

        val queue = listOf(song1, song2)
        viewModel.playSong(song1, queue)
        testScheduler.advanceUntilIdle()
        viewModel.syncPlayer()

        // 模拟后台息屏协程被系统冻结 45 秒后才唤醒一次（旧逻辑 coerceAtMost(2_000L) 会截断为 2000ms）
        fakeNowMs += 45_000L
        fakePlayerHolder.currentPosition = 45_000L
        viewModel.syncPlayer()

        assertEquals(45_000L, viewModel.currentEffectivePlayedMs())

        // 切歌结算，验证完整上报 45_000ms 而非被截断的 2_000ms
        viewModel.skipToNext()
        testScheduler.advanceUntilIdle()

        val endEvents = recordedEvents.filter { it.first == "end" && it.second == "song_1" }
        assertEquals(1, endEvents.size)
        assertEquals(45_000L, endEvents.single().third)
    }

    @Test
    fun testPauseAfter10Seconds_ImmediatelySettlesCsccAndResumeStartsNewSegment() = runTest(testDispatcher) {
        var fakeNowMs = 2_000_000L
        viewModel.elapsedRealtimeProviderForTest = { fakeNowMs }
        val recordedEvents = mutableListOf<Triple<String, String, Long>>()
        KugouCsccReporter.eventObserverForTest = { type, song, durMs, _ ->
            recordedEvents += Triple(type, song.id, durMs)
        }

        val queue = listOf(song1, song2)
        viewModel.playSong(song1, queue)
        testScheduler.advanceUntilIdle()
        viewModel.syncPlayer()

        // 播放 25 秒后点击暂停（如用户暂停去官方酷狗查看时长）
        fakeNowMs += 25_000L
        fakePlayerHolder.currentPosition = 25_000L
        viewModel.togglePlayPause()
        viewModel.syncPlayer()

        val pauseEnds = recordedEvents.filter { it.first == "end" && it.second == "song_1" }
        assertEquals("暂停满 10 秒必须立即结算 CSCC end", 1, pauseEnds.size)
        assertEquals(25_000L, pauseEnds.single().third)

        // 暂停期间经过 30 秒，不应计入播放时长
        fakeNowMs += 30_000L
        viewModel.syncPlayer()
        assertEquals(0L, viewModel.currentEffectivePlayedMs())

        // 恢复播放并再听 18 秒后切歌
        viewModel.togglePlayPause()
        viewModel.syncPlayer()
        val startsForSong1 = recordedEvents.filter { it.first == "start" && it.second == "song_1" }
        assertEquals("从已结算暂停恢复播放时必须重新发送 CSCC start 开启新闭环", 2, startsForSong1.size)

        fakeNowMs += 18_000L
        fakePlayerHolder.currentPosition = 43_000L
        viewModel.skipToNext()
        testScheduler.advanceUntilIdle()

        val allEndsForSong1 = recordedEvents.filter { it.first == "end" && it.second == "song_1" }
        assertEquals(2, allEndsForSong1.size)
        assertEquals(listOf(25_000L, 18_000L), allEndsForSong1.map { it.third })
    }

    @Test
    fun testAutoTransition_ReportsCsccEndExactlyOnceWithoutDuplicate() = runTest(testDispatcher) {
        var fakeNowMs = 3_000_000L
        viewModel.elapsedRealtimeProviderForTest = { fakeNowMs }
        val recordedEvents = mutableListOf<Triple<String, String, Long>>()
        KugouCsccReporter.eventObserverForTest = { type, song, durMs, _ ->
            recordedEvents += Triple(type, song.id, durMs)
        }

        val queue = listOf(song1, song2)
        viewModel.playSong(song1, queue)
        testScheduler.advanceUntilIdle()
        viewModel.syncPlayer()
        viewModel.songsByMediaId[song2.id] = song2

        // 模拟第一首播放 50 秒后由 ExoPlayer 自动切到第二首 (onMediaItemTransition 依次调用 handleSongTransition + syncPlayer)
        fakeNowMs += 50_000L
        val song2Item = MediaItem.Builder().setMediaId(song2.id).build()
        fakePlayerHolder.mediaItems.clear()
        fakePlayerHolder.mediaItems.add(song2Item)
        fakePlayerHolder.currentMediaItemIndex = 0
        viewModel.listener.onMediaItemTransition(song2Item, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
        testScheduler.advanceUntilIdle()

        val endEventsForSong1 = recordedEvents.filter { it.first == "end" && it.second == "song_1" }
        assertEquals("自动切歌时绝不能重复发送两次 CSCC end", 1, endEventsForSong1.size)
        assertEquals(50_000L, endEventsForSong1.single().third)
    }

    @Test
    fun testRepeatOne_StartsNewCsccSegmentOnEachRepeat() = runTest(testDispatcher) {
        var fakeNowMs = 4_000_000L
        viewModel.elapsedRealtimeProviderForTest = { fakeNowMs }
        val recordedEvents = mutableListOf<Triple<String, String, Long>>()
        KugouCsccReporter.eventObserverForTest = { type, song, durMs, _ ->
            recordedEvents += Triple(type, song.id, durMs)
        }

        viewModel.playSong(song1, listOf(song1))
        testScheduler.advanceUntilIdle()
        viewModel.syncPlayer()

        // 第一遍播放 55 秒后触发单曲循环重播
        fakeNowMs += 55_000L
        viewModel.handleSongTransition(song1.id, Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
        viewModel.syncPlayer()

        // 第二遍播放 40 秒后暂停
        fakeNowMs += 40_000L
        viewModel.togglePlayPause()
        viewModel.syncPlayer()

        val startCount = recordedEvents.count { it.first == "start" && it.second == "song_1" }
        val endDurations = recordedEvents.filter { it.first == "end" && it.second == "song_1" }.map { it.third }
        assertEquals("单曲循环每一遍都必须发送 start 事件", 2, startCount)
        assertEquals(listOf(55_000L, 40_000L), endDurations)
    }

    @Test
    fun testSeekToWhilePausedDoesNotAccumulateDurationOrReopenSegment() = runTest(testDispatcher) {
        var fakeNowMs = 5_000_000L
        viewModel.elapsedRealtimeProviderForTest = { fakeNowMs }
        val recordedEvents = mutableListOf<Triple<String, String, Long>>()
        KugouCsccReporter.eventObserverForTest = { event, song, dur, _ ->
            recordedEvents.add(Triple(event, song.id, dur))
        }

        viewModel.playSong(song1, listOf(song1))
        testScheduler.advanceUntilIdle()
        viewModel.syncPlayer()

        // 正常播放 25 秒
        fakeNowMs += 25_000L
        viewModel.syncPlayer()

        // 点击暂停
        viewModel.togglePlayPause()
        testScheduler.advanceUntilIdle()
        viewModel.syncPlayer()

        val eventsAfterPause = recordedEvents.toList()
        assertEquals("应上报 start 与 25s 的 end 事件", 2, eventsAfterPause.size)
        assertEquals(Triple("start", "song_1", 0L), eventsAfterPause[0])
        assertEquals(Triple("end", "song_1", 25_000L), eventsAfterPause[1])

        // 暂停状态下多次拖动进度条
        fakeNowMs += 5_000L
        viewModel.seekTo(10_000L)
        fakeNowMs += 5_000L
        viewModel.seekTo(50_000L)
        fakeNowMs += 10_000L
        viewModel.seekTo(80_000L)
        testScheduler.advanceUntilIdle()
        viewModel.syncPlayer()

        // 验证暂停拖动期间绝不上报新的 start/end 事件，也不虚增时长
        assertEquals("暂停拖拽期间绝不能重新开启 segment 或触发 CSCC 事件", 2, recordedEvents.size)
    }

    @Test
    fun testAllowPlayWithOtherAppsAndWiredHeadsetControlSettingsToggle() = runTest(testDispatcher) {
        if (BuildConfig.IS_CAR_FLAVOR) {
            assertTrue(viewModel.uiState.value.allowPlayWithOtherApps)
            assertEquals(com.concept.music.service.AudioFocusMode.DUCK, viewModel.uiState.value.audioFocusMode)
        } else {
            assertFalse(viewModel.uiState.value.allowPlayWithOtherApps)
            assertEquals(com.concept.music.service.AudioFocusMode.EXCLUSIVE, viewModel.uiState.value.audioFocusMode)
        }

        viewModel.setAudioFocusMode(com.concept.music.service.AudioFocusMode.DUCK)
        assertTrue(viewModel.uiState.value.allowPlayWithOtherApps)
        assertEquals(com.concept.music.service.AudioFocusMode.DUCK, viewModel.uiState.value.audioFocusMode)

        viewModel.setAllowPlayWithOtherApps(false)
        assertFalse(viewModel.uiState.value.allowPlayWithOtherApps)
        assertEquals(com.concept.music.service.AudioFocusMode.EXCLUSIVE, viewModel.uiState.value.audioFocusMode)

        viewModel.setAllowPlayWithOtherApps(true)
        assertTrue(viewModel.uiState.value.allowPlayWithOtherApps)
        assertEquals(com.concept.music.service.AudioFocusMode.MIX, viewModel.uiState.value.audioFocusMode)

        viewModel.setWiredHeadsetControlEnabled(false)
        assertFalse(viewModel.uiState.value.wiredHeadsetControlEnabled)
        assertFalse(com.concept.music.service.PlaybackService.headsetButtonController.multiClickSkipEnabled)

        viewModel.setWiredHeadsetControlEnabled(true)
        assertTrue(viewModel.uiState.value.wiredHeadsetControlEnabled)
        assertTrue(com.concept.music.service.PlaybackService.headsetButtonController.multiClickSkipEnabled)

        viewModel.setSwapHeadsetDoubleTripleClick(true)
        assertTrue(viewModel.uiState.value.swapHeadsetDoubleTripleClick)
        assertTrue(com.concept.music.service.PlaybackService.headsetButtonController.swapDoubleTripleClick)
        viewModel.setSwapHeadsetDoubleTripleClick(false)

        viewModel.setHeadsetClickSensitivity(com.concept.music.service.HeadsetClickSensitivity.RELAXED)
        assertEquals(com.concept.music.service.HeadsetClickSensitivity.RELAXED, viewModel.uiState.value.headsetClickSensitivity)
        assertEquals(450L, com.concept.music.service.PlaybackService.headsetButtonController.multiClickTimeoutMs)
        viewModel.setHeadsetClickSensitivity(com.concept.music.service.HeadsetClickSensitivity.STANDARD)

        viewModel.setAutoPlayOnHeadsetConnect(true)
        assertTrue(viewModel.uiState.value.autoPlayOnHeadsetConnect)
        assertTrue(com.concept.music.service.PlaybackService.autoPlayOnHeadsetConnectEnabled)
        viewModel.setAutoPlayOnWiredConnect(false)
        assertFalse(viewModel.uiState.value.autoPlayOnWiredConnect)
        viewModel.setAutoPlayOnBluetoothConnect(false)
        assertFalse(viewModel.uiState.value.autoPlayOnBluetoothConnect)

        viewModel.setBluetoothLyricOffsetEnabled(true)
        viewModel.setBluetoothLyricOffsetMs(-250L)
        assertTrue(viewModel.uiState.value.bluetoothLyricOffsetEnabled)
        assertEquals(-250L, viewModel.uiState.value.bluetoothLyricOffsetMs)
    }

    @Test
    fun testStartupAutoPlay_SingleEntryDeduplicationAndDisabledGuard() = runTest(testDispatcher) {
        // 1. 关闭「启动时自动续播」时调用 scheduleStartupAutoPlayIfEligible 不得触发自动起播
        viewModel.setAutoPlayOnStartup(false)
        viewModel.mutableState.value = viewModel.mutableState.value.copy(
            currentSong = song1,
            playlistQueue = listOf(song1, song2),
            currentIndex = 0,
            currentPositionMs = 45_000L,
            isPlaying = false
        )
        viewModel.scheduleStartupAutoPlayIfEligible()
        testScheduler.advanceUntilIdle()
        assertEquals(0, fakePlayerHolder.setMediaItemCalls)
        assertFalse(fakePlayerHolder.isPlaying)
        assertFalse(viewModel.hasTriggeredStartupAutoPlay)

        // 2. 开启「启动时自动续播」后，模拟 connectControllerAction 与 restorePersistedPlaybackState 并发触发两次
        viewModel.setAutoPlayOnStartup(true)
        viewModel.scheduleStartupAutoPlayIfEligible()
        viewModel.scheduleStartupAutoPlayIfEligible()
        testScheduler.advanceUntilIdle()

        assertTrue("启动自动续播应标记为已触发", viewModel.hasTriggeredStartupAutoPlay)
        assertEquals("双入口并发触发时仅应起播一次，防止重复建链卡顿", 1, fakePlayerHolder.setMediaItemCalls)
        assertTrue(fakePlayerHolder.isPlaying)
        assertEquals("song_1", fakePlayerHolder.currentMediaItem?.mediaId)
        assertEquals(45_000L, fakePlayerHolder.currentPosition)
    }

    @Test
    fun testCurrentSmoothPositionMs_FreezesWhileLoadingOrBufferingToPreventPhantomAdvanceAndJumpBack() = runTest(testDispatcher) {
        var fakeNowMs = 800_000L
        viewModel.elapsedRealtimeProviderForTest = { fakeNowMs }

        // 1. 发起带断点续播（尚未完成异步解析，loading == true 但乐观 isPlaying == true）
        viewModel.playSong(song1, listOf(song1, song2), seekToPositionMs = 45_000L, isStartupAutoResume = true)
        assertTrue(viewModel.uiState.value.isPlaying)
        assertTrue(viewModel.uiState.value.loading)

        // 模拟解析等待耗时 450ms：平滑进度必须死死锚定在 45_000ms，不得超前空走再倒退
        fakeNowMs += 450L
        assertEquals("URL 解析与缓冲未就绪前不得超前空跑进度", 45_000L, viewModel.currentSmoothPositionMs())

        // 2. 完成解析送入播放器，模拟底层进入 STATE_BUFFERING
        testScheduler.advanceUntilIdle()
        fakePlayerHolder.playbackState = Player.STATE_BUFFERING
        viewModel.syncPlayer()
        assertTrue(viewModel.uiState.value.loading)
        fakeNowMs += 350L
        assertEquals("STATE_BUFFERING 期间进度同样应保持锚定不虚走", 45_000L, viewModel.currentSmoothPositionMs())

        // 3. 缓冲完成进入 STATE_READY 并出声，单调时钟插值立即平滑接管推进
        fakePlayerHolder.playbackState = Player.STATE_READY
        fakePlayerHolder.isPlaying = true
        fakePlayerHolder.currentPosition = 45_000L
        viewModel.syncPlayer()
        assertFalse(viewModel.uiState.value.loading)
        fakeNowMs += 200L
        assertEquals("真正出声后应平滑线性推进 200ms", 45_200L, viewModel.currentSmoothPositionMs())
    }

    @Test
    fun testTogglePlayPause_CancelsPendingResolutionCleanlyWhileLoading() = runTest(testDispatcher) {
        // 发起异步播放（此时 resolveJob 尚未推进完成，处于乐观播放等待态 isPlaying=true, loading=true）
        viewModel.playSong(song1, listOf(song1, song2), seekToPositionMs = 32_000L, isStartupAutoResume = true)
        assertTrue(viewModel.uiState.value.isPlaying)
        assertTrue(viewModel.uiState.value.loading)

        // 用户在缓冲/解析尚未出声前点击暂停按钮，应立即取消解析并落回暂停态，而非重复触发 playSong
        viewModel.togglePlayPause()
        testScheduler.advanceUntilIdle()

        assertFalse("缓冲阶段点击暂停应立即置 isPlaying=false", viewModel.uiState.value.isPlaying)
        assertFalse("缓冲阶段点击暂停应立即清除 loading=false", viewModel.uiState.value.loading)
        assertEquals(32_000L, viewModel.uiState.value.currentPositionMs)
        assertEquals(0, fakePlayerHolder.setMediaItemCalls)
    }

    @Test
    fun testStartupAutoPlay_WarmLaunchWithPausedSurvivingService_FreshUrlResumesDirectly() = runTest(testDispatcher) {
        // 模拟按返回退出后主界面重建，但后台 PlaybackService 仍存活于 PAUSED 状态且链接仍在 15 分钟有效期内
        viewModel.setAutoPlayOnStartup(true)
        viewModel.hasTriggeredStartupAutoPlay = false
        val userScopeKey = viewModel.currentUser ?: "guest"
        viewModel.prefs.edit()
            .putString("saved_last_resolved_song_id_$userScopeKey", song1.id)
            .putLong("saved_last_resolved_at_ms_$userScopeKey", System.currentTimeMillis() - 60_000L)
            .commit()

        fakePlayerHolder.mediaItems.clear()
        fakePlayerHolder.mediaItems.add(MediaItem.Builder().setMediaId(song1.id).setUri("https://cdn.example/1.flac").build())
        fakePlayerHolder.currentMediaItemIndex = 0
        fakePlayerHolder.playbackState = Player.STATE_READY
        fakePlayerHolder.isPlaying = false
        fakePlayerHolder.playWhenReady = false
        fakePlayerHolder.currentPosition = 74_500L

        viewModel.mutableState.value = viewModel.mutableState.value.copy(
            currentSong = song1,
            playlistQueue = listOf(song1, song2),
            currentIndex = 0,
            currentPositionMs = 74_500L,
            isPlaying = false
        )

        viewModel.scheduleStartupAutoPlayIfEligible()
        testScheduler.advanceUntilIdle()

        assertTrue("暖重开且后台服务仍存活于 PAUSED 时必须自动续播", fakePlayerHolder.isPlaying)
        assertEquals("防盗链链接仍有效时应零网络直接 play() 无需重建 MediaItem", 0, fakePlayerHolder.setMediaItemCalls)
        assertEquals(74_500L, fakePlayerHolder.currentPosition)
    }

    @Test
    fun testStartupAutoPlay_WarmLaunchAfterLongIdle_ExpiredUrlReResolvesCleanly() = runTest(testDispatcher) {
        // 模拟长时间静置（2 小时后）暖重开：后台 Service 残留已过期防盗链 URL 的媒体项
        viewModel.setAutoPlayOnStartup(true)
        viewModel.hasTriggeredStartupAutoPlay = false
        val userScopeKey = viewModel.currentUser ?: "guest"
        viewModel.prefs.edit()
            .putString("saved_last_resolved_song_id_$userScopeKey", song1.id)
            .putLong("saved_last_resolved_at_ms_$userScopeKey", System.currentTimeMillis() - 2L * 60L * 60L * 1000L)
            .commit()

        fakePlayerHolder.mediaItems.clear()
        fakePlayerHolder.mediaItems.add(MediaItem.Builder().setMediaId(song1.id).setUri("https://cdn.example/expired.flac").build())
        fakePlayerHolder.currentMediaItemIndex = 0
        fakePlayerHolder.playbackState = Player.STATE_READY
        fakePlayerHolder.isPlaying = false
        fakePlayerHolder.playWhenReady = false
        fakePlayerHolder.currentPosition = 88_000L

        viewModel.mutableState.value = viewModel.mutableState.value.copy(
            currentSong = song1,
            playlistQueue = listOf(song1, song2),
            currentIndex = 0,
            currentPositionMs = 88_000L,
            isPlaying = false
        )

        viewModel.scheduleStartupAutoPlayIfEligible()
        testScheduler.advanceUntilIdle()

        assertTrue("长时间静置暖重开应自动重解析并恢复播放", fakePlayerHolder.isPlaying)
        assertEquals("超过 15 分钟防盗链窗口后必须重新解析新直链而非复用过期 URL", 1, fakePlayerHolder.setMediaItemCalls)
        assertEquals(88_000L, fakePlayerHolder.currentPosition)
    }

    @Test
    fun testTogglePlayPause_IdleOrExpiredUrlAfterLongPause_ReResolvesInsteadOfStalling() = runTest(testDispatcher) {
        // 模拟长时间暂停或任务卡片停止后进入 STATE_IDLE，手动点击播放按钮必须自动重解析新链接并续播
        val userScopeKey = viewModel.currentUser ?: "guest"
        viewModel.prefs.edit()
            .putString("saved_last_resolved_song_id_$userScopeKey", song1.id)
            .putLong("saved_last_resolved_at_ms_$userScopeKey", System.currentTimeMillis() - 3L * 60L * 60L * 1000L)
            .commit()

        fakePlayerHolder.mediaItems.clear()
        fakePlayerHolder.mediaItems.add(MediaItem.Builder().setMediaId(song1.id).setUri("https://cdn.example/stale.flac").build())
        fakePlayerHolder.currentMediaItemIndex = 0
        fakePlayerHolder.playbackState = Player.STATE_IDLE
        fakePlayerHolder.isPlaying = false
        fakePlayerHolder.playWhenReady = false
        fakePlayerHolder.currentPosition = 63_000L

        viewModel.mutableState.value = viewModel.mutableState.value.copy(
            currentSong = song1,
            playlistQueue = listOf(song1, song2),
            currentIndex = 0,
            currentPositionMs = 63_000L,
            isPlaying = false,
            loading = false
        )

        viewModel.togglePlayPause()
        testScheduler.advanceUntilIdle()

        assertTrue("STATE_IDLE 或过期链接下点击播放应成功重解析并起播", fakePlayerHolder.isPlaying)
        assertEquals(1, fakePlayerHolder.setMediaItemCalls)
        assertEquals(63_000L, fakePlayerHolder.currentPosition)
    }

    @Test
    fun testStartupAutoPlay_CrossfadeEnabledDoesNotSlapVolumeDownAtTrackStart() = runTest(testDispatcher) {
        viewModel.setCrossfadeSeconds(4)
        viewModel.playSong(song1, listOf(song1, song2), seekToPositionMs = 200L, isStartupAutoResume = true)
        testScheduler.advanceUntilIdle()

        fakePlayerHolder.playbackState = Player.STATE_READY
        fakePlayerHolder.isPlaying = true
        fakePlayerHolder.currentPosition = 200L
        fakePlayerHolder.duration = 210_000L
        fakePlayerHolder.volume = 1.0f

        viewModel.syncPlayer()
        assertEquals("冷启动自动续播开头 1.5s 不应被交叉淡入逻辑一巴掌把音量打低至 0.35f", 1.0f, fakePlayerHolder.volume, 0.01f)
    }

    @Test
    fun testStartupAutoPlay_TrialFreePartSeekBeyond55sClampsToZeroInsteadOfSkipping() = runTest(testDispatcher) {
        val trialTransport = object : KugouTransport {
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
                if (path.contains("priv_url") || path.contains("/v5/url") || path.contains("/i/v2/") || path.contains("index.php")) {
                    return ApiResponse(
                        JsonObject().apply {
                            addProperty("url", "https://cdn.example/trial_60s.mp3")
                            addProperty("bitRate", 128)
                            addProperty("fileSize", 960_000L)
                            addProperty("extName", "mp3")
                            addProperty("is_free_part", 1)
                            addProperty("priv_status", 0)
                        }
                    )
                }
                return ApiResponse(JsonObject())
            }
        }
        val trialStore = TestSessionStore()
        val trialAuth = AuthRepository(trialTransport, trialStore)
        val trialAccounts = AccountRepository(trialStore, trialAuth, trialTransport)
        trialAccounts.select("user_1")
        val trialMusic = MusicApiRepository(trialTransport, trialAccounts) { trialStore.device() }
        VipManager.initializeForTest(
            accounts = trialAccounts,
            auth = trialAuth,
            vip = VipRepository(trialTransport, trialAccounts, VerificationCoordinator(trialTransport)),
            verification = VerificationCoordinator(trialTransport),
            music = trialMusic,
            lyric = VipManager.lyric,
            history = VipManager.history
        )

        val trialSong = Song(
            id = "trial_song_1",
            hash = "trial_hash_1",
            title = "VIP试听曲",
            artist = "测试歌手",
            durationMs = 240_000L,
            availableQualities = listOf(AudioQuality.STANDARD)
        )

        viewModel.playSong(trialSong, listOf(trialSong, song2), seekToPositionMs = 142_000L, isStartupAutoResume = true)
        val deadlineMs = System.currentTimeMillis() + 3_000L
        while (viewModel.resolveJob?.isActive == true && System.currentTimeMillis() < deadlineMs) {
            testScheduler.advanceUntilIdle()
            Thread.sleep(10L)
        }
        testScheduler.advanceUntilIdle()

        assertTrue("试听片段应安全起播而非越界直接 STATE_ENDED", fakePlayerHolder.isPlaying)
        assertEquals("60s 试听流断点 >= 55s 时应自动归零从头播，杜绝越界误切下一首", 0L, fakePlayerHolder.currentPosition)
        assertEquals("trial_song_1", fakePlayerHolder.currentMediaItem?.mediaId)
    }

    @Test
    fun testStartupAutoPlay_TransientNetworkIoExceptionRetriesAndRecoversWithoutFalseCopyrightSkip() = runTest(testDispatcher) {
        // 模拟长时间息屏唤醒瞬间 Wi-Fi 刚重连：第 1 轮全部直连/回退请求均抛 IOException，第 2 轮网络恢复正常返回音频直链
        val attempts = java.util.concurrent.atomic.AtomicInteger(0)
        val flakyTransport = object : KugouTransport {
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
                if (path.contains("priv_url") || path.contains("/v5/url") || path.contains("/i/v2/") || path.contains("index.php")) {
                    if (attempts.getAndIncrement() < 9) {
                        throw java.io.IOException("Simulated cold-wake DNS/Socket timeout")
                    }
                    return ApiResponse(
                        JsonObject().apply {
                            addProperty("url", "https://cdn.example/recovered_after_wake.flac")
                            addProperty("bitRate", 920)
                            addProperty("fileSize", 24_000_000L)
                            addProperty("extName", "flac")
                        }
                    )
                }
                return ApiResponse(JsonObject())
            }
        }
        val flakyStore = TestSessionStore()
        val flakyAuth = AuthRepository(flakyTransport, flakyStore)
        val flakyAccounts = AccountRepository(flakyStore, flakyAuth, flakyTransport)
        flakyAccounts.select("user_1")
        val flakyMusic = MusicApiRepository(flakyTransport, flakyAccounts) { flakyStore.device() }
        VipManager.initializeForTest(
            accounts = flakyAccounts,
            auth = flakyAuth,
            vip = VipRepository(flakyTransport, flakyAccounts, VerificationCoordinator(flakyTransport)),
            verification = VerificationCoordinator(flakyTransport),
            music = flakyMusic,
            lyric = VipManager.lyric,
            history = VipManager.history
        )

        val wakeSong = Song(
            id = "wake_song_1",
            hash = "wake_hash_1",
            title = "唤醒重连曲",
            artist = "测试歌手",
            durationMs = 210_000L,
            availableQualities = listOf(AudioQuality.STANDARD)
        )
        viewModel.startupNetworkRetryDelaysMs = listOf(10L, 20L)
        viewModel.playSong(wakeSong, listOf(wakeSong, song2), seekToPositionMs = 30_000L, isStartupAutoResume = true)
        val deadlineMs = System.currentTimeMillis() + 3_000L
        while (viewModel.resolveJob?.isActive == true && System.currentTimeMillis() < deadlineMs) {
            testScheduler.advanceUntilIdle()
            Thread.sleep(10L)
        }
        testScheduler.advanceUntilIdle()

        assertTrue("冷启动遇瞬态网络异常应在静默重试后成功起播", fakePlayerHolder.isPlaying)
        assertEquals("绝不应把瞬态网络异常误判为无版权并跳过原曲", "wake_song_1", fakePlayerHolder.currentMediaItem?.mediaId)
        assertEquals(30_000L, fakePlayerHolder.currentPosition)
        assertEquals(0, viewModel.consecutiveAutoSkipCount)
    }

    @Test
    fun testPureNetworkPlaybackExceptionDoesNotAutoSkipAndManualPauseCancelsPendingAutoSkip() = runTest(testDispatcher) {
        viewModel.autoSkipDelayMs = 500L
        val queue = listOf(song1, song2)
        viewModel.playSong(song1, queue)
        testScheduler.advanceUntilIdle()
        assertEquals("song_1", viewModel.uiState.value.currentSong?.id)

        // 1. 纯断网 PlaybackException（ERROR_CODE_IO_NETWORK_CONNECTION_FAILED）不应触发自动连跳
        val netErr = androidx.media3.common.PlaybackException(
            "Source error",
            java.net.UnknownHostException("Unable to resolve host"),
            androidx.media3.common.PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
        )
        assertTrue("应精准识别为纯网络异常", viewModel.isPureNetworkConnectivityError(netErr))
        assertEquals("当前网络不稳定，请检查网络后重试", viewModel.formatFriendlyPlaybackError(netErr))
        // 首次 onPlayerError 会原地重试 song1；二次同类网络错误必须停播提示而非自动跳过到 song2
        viewModel.listener.onPlayerError(netErr)
        testScheduler.advanceUntilIdle()
        viewModel.listener.onPlayerError(netErr)
        testScheduler.advanceTimeBy(1_000L)
        testScheduler.advanceUntilIdle()
        assertEquals("纯网络中断时必须停留在当前歌曲，绝不可连跳下一首", "song_1", viewModel.uiState.value.currentSong?.id)
        assertEquals("当前网络不稳定，请检查网络后重试", viewModel.uiState.value.error)
        assertEquals(0, viewModel.consecutiveAutoSkipCount)

        // 2. 无版权触发待执行的自动跳过时，用户点击 togglePlayPause() 必须立即取消自动跳过
        val noCopyrightSong = Song(
            id = "song_nc_cancel",
            hash = "hash_nc_cancel",
            title = "无版权待取消",
            artist = "歌手Z",
            durationMs = 180_000L,
            copyrightUnavailable = true
        )
        viewModel.playSong(noCopyrightSong, listOf(noCopyrightSong, song2))
        var waitTicks = 0
        while (viewModel.autoSkipJob?.isActive != true && waitTicks < 40) {
            Thread.sleep(15)
            testScheduler.advanceTimeBy(10L)
            waitTicks++
        }
        assertTrue("无版权歌曲应已排入待执行自动跳过任务", viewModel.autoSkipJob?.isActive == true)

        viewModel.togglePlayPause()
        testScheduler.advanceTimeBy(1_500L)
        testScheduler.advanceUntilIdle()
        assertFalse("点击暂停后自动跳过任务必须被取消", viewModel.autoSkipJob?.isActive == true)
        assertEquals("取消自动跳过后绝不能切到下一首", "song_nc_cancel", viewModel.uiState.value.currentSong?.id)
        assertEquals(0, viewModel.consecutiveAutoSkipCount)
    }

    private class TestSessionStore : SessionStore {
        var rows = listOf(SavedAccount("user_1"))
        var activeKey: String? = "user_1"
        val sessions = mutableMapOf("user_1" to KugouSession("user_1", "token_1"))
        override fun accounts(): List<SavedAccount> = rows
        override fun saveAccounts(accounts: List<SavedAccount>) { rows = accounts }
        override fun activeId(): String? = activeKey
        override fun setActive(id: String?) { activeKey = id }
        override fun session(id: String): KugouSession? = sessions[id]
        override fun saveSession(session: KugouSession) { sessions[session.userId] = session }
        override fun removeSession(id: String) { sessions.remove(id) }
        override fun device(): DeviceIdentity = DeviceIdentity("fixture", "1", "device")
        override fun saveDfid(dfid: String) = Unit
    }

    private class TestApplication(private val prefs: SharedPreferences) : Application() {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        override fun getPackageName(): String = "com.concept.music"
    }

    private class FakePlayerHolder {
        var isPlaying = false
        var playWhenReady = false
        var simulateBufferingOnSeek = false
        var lagPositionOnSeek: Long? = null
        var playbackState = Player.STATE_READY
        var currentMediaItemIndex = 0
        val mediaItems = mutableListOf<MediaItem>()
        var currentPosition = 0L
        var duration = 200_000L
        var bufferedPosition = 0L
        var repeatMode = Player.REPEAT_MODE_OFF
        var volume = 1.0f
        var setMediaItemCalls = 0
        val listeners = mutableListOf<Player.Listener>()

        val currentMediaItem: MediaItem?
            get() = mediaItems.getOrNull(currentMediaItemIndex)

        val player: Player = Proxy.newProxyInstance(
            Player::class.java.classLoader,
            arrayOf(Player::class.java)
        ) { proxy, method, args ->
            when (method.name) {
                "isPlaying" -> isPlaying
                "getPlayWhenReady" -> playWhenReady
                "getPlaybackState" -> playbackState
                "getCurrentMediaItemIndex" -> currentMediaItemIndex
                "getCurrentMediaItem" -> currentMediaItem
                "getMediaItemCount" -> mediaItems.size
                "getMediaItemAt" -> {
                    val idx = args[0] as Int
                    mediaItems.getOrNull(idx)
                }
                "hasNextMediaItem" -> currentMediaItemIndex < mediaItems.size - 1
                "getCurrentPosition" -> currentPosition
                "getDuration" -> duration
                "getBufferedPosition" -> bufferedPosition
                "getRepeatMode" -> repeatMode
                "setRepeatMode" -> {
                    repeatMode = args[0] as Int
                    null
                }
                "getVolume" -> volume
                "setVolume" -> {
                    volume = args[0] as Float
                    null
                }
                "play" -> {
                    isPlaying = true
                    playWhenReady = true
                    listeners.toList().forEach { it.onIsPlayingChanged(true) }
                    null
                }
                "pause" -> {
                    isPlaying = false
                    playWhenReady = false
                    listeners.toList().forEach { it.onIsPlayingChanged(false) }
                    null
                }
                "prepare" -> null
                "seekTo" -> {
                    if (args != null && args.isNotEmpty()) {
                        currentPosition = lagPositionOnSeek ?: (args[0] as Long)
                        if (simulateBufferingOnSeek) {
                            playbackState = Player.STATE_BUFFERING
                            isPlaying = false
                        }
                    }
                    null
                }
                "setMediaItem" -> {
                    val item = args[0] as MediaItem
                    setMediaItemCalls += 1
                    mediaItems.clear()
                    mediaItems.add(item)
                    currentMediaItemIndex = 0
                    if (args.size >= 2 && args[1] is Long) {
                        currentPosition = args[1] as Long
                    }
                    listeners.toList().forEach { it.onMediaItemTransition(item, Player.MEDIA_ITEM_TRANSITION_REASON_SEEK) }
                    null
                }
                "addMediaItem" -> {
                    val item = args[0] as MediaItem
                    mediaItems.add(item)
                    null
                }
                "removeMediaItem" -> {
                    val idx = args[0] as Int
                    if (idx in mediaItems.indices) {
                        mediaItems.removeAt(idx)
                    }
                    null
                }
                "clearMediaItems" -> {
                    mediaItems.clear()
                    currentMediaItemIndex = 0
                    null
                }
                "stop" -> {
                    isPlaying = false
                    playWhenReady = false
                    null
                }
                "addListener" -> {
                    listeners.add(args[0] as Player.Listener)
                    null
                }
                "removeListener" -> {
                    listeners.remove(args[0] as Player.Listener)
                    null
                }
                "toString" -> "FakePlayerProxy"
                "hashCode" -> 42
                "equals" -> args != null && args.isNotEmpty() && args[0] === proxy
                else -> when (method.returnType) {
                    Boolean::class.javaPrimitiveType -> false
                    Int::class.javaPrimitiveType -> 0
                    Long::class.javaPrimitiveType -> 0L
                    Float::class.javaPrimitiveType -> 0f
                    Double::class.javaPrimitiveType -> 0.0
                    else -> null
                }
            }
        } as Player
    }
}
