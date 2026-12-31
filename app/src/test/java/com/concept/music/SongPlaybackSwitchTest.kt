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

        // 1. 设置模拟 SharedPreferences
        val editorProxy = Proxy.newProxyInstance(
            SharedPreferences.Editor::class.java.classLoader,
            arrayOf(SharedPreferences.Editor::class.java)
        ) { proxy, method, _ ->
            when (method.returnType) {
                Boolean::class.javaPrimitiveType -> true
                Void.TYPE -> null
                else -> proxy
            }
        } as SharedPreferences.Editor

        val prefsProxy = Proxy.newProxyInstance(
            SharedPreferences::class.java.classLoader,
            arrayOf(SharedPreferences::class.java)
        ) { _, method, args ->
            when (method.name) {
                "getString" -> args?.getOrNull(1) ?: "VINYL"
                "getBoolean" -> (args?.getOrNull(1) as? Boolean) ?: false
                "getFloat" -> (args?.getOrNull(1) as? Float) ?: 1.0f
                "getInt" -> (args?.getOrNull(1) as? Int) ?: 0
                "getLong" -> (args?.getOrNull(1) as? Long) ?: 0L
                "contains" -> false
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
    fun testPrefetchedFastSkipToNext_UsesExplicitIndexSeekAndNeverDoubleSkipsInRepeatAll() = runTest(testDispatcher) {
        val queue = listOf(song1, song2, song3)
        viewModel.allowPrefetchedFastSwitchForTest = true
        fakePlayerHolder.player.addListener(viewModel.listener)
        // 模拟 CarLyricForwardingPlayer.seekToNextMediaItem() 拦截并二次回调 skipToNext() 的真机行为
        fakePlayerHolder.onSeekToNextMediaItemIntercepted = {
            viewModel.skipToNext()
        }

        viewModel.playSong(song1, queue)
        testScheduler.advanceUntilIdle()
        var prefetchWait = 0
        while (fakePlayerHolder.mediaItems.size < 2 && prefetchWait < 60) {
            Thread.sleep(10)
            testScheduler.advanceUntilIdle()
            prefetchWait++
        }
        assertEquals(0, viewModel.uiState.value.currentIndex)
        assertEquals(song1.id, viewModel.uiState.value.currentSong?.id)
        assertEquals("预载应已向播放器追加下一首 MediaItem", 2, fakePlayerHolder.mediaItems.size)
        assertEquals(song2.id, fakePlayerHolder.mediaItems[1].mediaId)

        // 顺序循环下手动下一首：必须走 seekTo(nextMediaIndex, 0L) 而非 seekToNextMediaItem()，严格递增 +1 到 song2，绝不跳到 song3
        viewModel.skipToNext()
        testScheduler.advanceUntilIdle()
        assertEquals("严禁调用会被 CarLyricForwardingPlayer 二次拦截的 seekToNextMediaItem()", 0, fakePlayerHolder.seekToNextMediaItemCalls)
        assertEquals("应走显式索引 seekTo(1, 0L) 预载快切", 1, fakePlayerHolder.seekToMediaIndexCalls)
        assertEquals("顺序循环第一次下一首必须落在 song2 而非跳过到 song3", song2.id, viewModel.uiState.value.currentSong?.id)
        assertEquals(1, viewModel.uiState.value.currentIndex)

        // 等待 song3 预载完成后继续第二次手动下一首：严格递增 +1 到 song3
        var secondPrefetchWait = 0
        while (viewModel.prefetchedNextSongKey != "${song3.id}_${song3.hash}" && secondPrefetchWait < 60) {
            Thread.sleep(10)
            testScheduler.advanceUntilIdle()
            secondPrefetchWait++
        }
        viewModel.skipToNext()
        testScheduler.advanceUntilIdle()
        assertEquals(0, fakePlayerHolder.seekToNextMediaItemCalls)
        assertEquals("第二次下一首同样应走显式索引 seekTo 预载快切", 2, fakePlayerHolder.seekToMediaIndexCalls)
        assertEquals("顺序循环第二次下一首必须落在 song3", song3.id, viewModel.uiState.value.currentSong?.id)
        assertEquals(2, viewModel.uiState.value.currentIndex)
    }

    @Test
    fun testSkipToPrevious_UnavailableTrackAutoSkipsBackwardsInsteadOfBouncingForward() = runTest(testDispatcher) {
        val unavailableSong2 = Song(
            id = "song_2_no_copyright",
            hash = "hash_2_no_copyright",
            title = "无版权歌曲",
            artist = "歌手B",
            durationMs = 180_000L,
            copyrightUnavailable = true,
            availableQualities = listOf(AudioQuality.STANDARD)
        )
        val queue = listOf(song1, unavailableSong2, song3)
        viewModel.playSong(song3, queue)
        testScheduler.advanceUntilIdle()
        assertEquals(song3.id, viewModel.uiState.value.currentSong?.id)
        assertEquals(2, viewModel.uiState.value.currentIndex)

        // 从 song3 点上一首，命中无版权 song2 后应沿 -1 方向继续落到 song1，而不是弹回 song3
        viewModel.skipToPrevious()
        testScheduler.advanceUntilIdle()
        var skipWait = 0
        while (viewModel.uiState.value.currentSong?.id != song1.id && skipWait < 60) {
            Thread.sleep(10)
            testScheduler.advanceUntilIdle()
            skipWait++
        }
        assertEquals("上一首命中无版权曲目应继续向后（-1）顺延到 song1", song1.id, viewModel.uiState.value.currentSong?.id)
        assertEquals(0, viewModel.uiState.value.currentIndex)
    }

    @Test
    fun testSyncPlayer_IgnoresStaleMediaIdWithinDispatchedGraceWindow() = runTest(testDispatcher) {
        val queue = listOf(song1, song2, song3)
        viewModel.playSong(song2, queue)
        testScheduler.advanceUntilIdle()
        assertEquals(song2.id, viewModel.uiState.value.currentSong?.id)

        // 模拟刚派发切换 song2 后，在 650ms 确认宽限窗内服务端尚未切完仍上报旧 song1 的 mediaId
        viewModel.markDispatchedMediaId(song2.id)
        fakePlayerHolder.mediaItems.clear()
        fakePlayerHolder.mediaItems.add(MediaItem.Builder().setMediaId(song1.id).build())
        fakePlayerHolder.currentMediaItemIndex = 0

        viewModel.syncPlayer()
        assertEquals("宽限窗内过期 mediaId 不应将 currentSong 倒回旧曲", song2.id, viewModel.uiState.value.currentSong?.id)
        assertEquals(1, viewModel.uiState.value.currentIndex)
    }

    @Test
    fun testAutoTransitionAfterManualPrevious_ResetsDirectionAndSkipsUnavailableForward() = runTest(testDispatcher) {
        val unavailableSong2 = Song(
            id = "song_2_unavailable",
            hash = "hash_2_unavailable",
            title = "无版权歌曲",
            artist = "歌手B",
            durationMs = 180_000L,
            copyrightUnavailable = true,
            availableQualities = listOf(AudioQuality.STANDARD)
        )
        val song0 = Song(
            id = "song_0",
            hash = "hash_0",
            title = "第零首歌",
            artist = "歌手0",
            durationMs = 190_000L,
            availableQualities = listOf(AudioQuality.STANDARD)
        )
        VipManager.music.putPlaybackCacheForTest(
            "hash_0_${AudioQuality.STANDARD.apiValue}",
            PlaybackResult("http://audio.kugou.com/0.mp3", AudioQuality.STANDARD, 128, 4_000_000L)
        )
        VipManager.music.putPlaybackCacheForTest(
            "hash_0_${AudioQuality.HIGH.apiValue}",
            PlaybackResult("http://audio.kugou.com/0.mp3", AudioQuality.STANDARD, 128, 4_000_000L)
        )

        val queue = listOf(song0, song1, unavailableSong2, song3)
        // 1. 先从 song1 手动点上一首切回 song0（此时 lastManualSkipDirection = -1）
        viewModel.playSong(song1, queue)
        testScheduler.advanceUntilIdle()
        viewModel.skipToPrevious()
        testScheduler.advanceUntilIdle()
        assertEquals(song0.id, viewModel.uiState.value.currentSong?.id)
        assertEquals(-1, viewModel.lastManualSkipDirection)

        // 2. song0 正常自动连播进入 song1（同步推进底层媒体项与跨曲 transition，必须将 lastManualSkipDirection 复位回 +1）
        viewModel.songsByMediaId[song1.id] = song1
        fakePlayerHolder.mediaItems.clear()
        fakePlayerHolder.mediaItems.add(MediaItem.Builder().setMediaId(song1.id).build())
        fakePlayerHolder.currentMediaItemIndex = 0
        viewModel.handleSongTransition(song1.id, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
        testScheduler.advanceUntilIdle()
        assertEquals(song1.id, viewModel.uiState.value.currentSong?.id)
        assertEquals("跨曲自动流转必须将 lastManualSkipDirection 复位为 +1", 1, viewModel.lastManualSkipDirection)

        // 3. song1 自然播完触发 STATE_ENDED 顺延进入无版权 unavailableSong2，必须沿正向 (+1) 跳过至 song3，绝不倒跳死循环
        viewModel.listener.onPlaybackStateChanged(Player.STATE_ENDED)
        testScheduler.advanceUntilIdle()
        var wait = 0
        while (viewModel.uiState.value.currentSong?.id != song3.id && wait < 60) {
            Thread.sleep(10)
            testScheduler.advanceUntilIdle()
            wait++
        }
        assertEquals("自动连播遇到无版权曲必须正向跳过至 song3 而非倒跳死循环", song3.id, viewModel.uiState.value.currentSong?.id)
        assertEquals(3, viewModel.uiState.value.currentIndex)
    }

    @Test
    fun testRapidConsecutivePrefetchedFastSkip_AdvancesToThirdSongAndActivatesGraceWindow() = runTest(testDispatcher) {
        val queue = listOf(song1, song2, song3)
        viewModel.allowPrefetchedFastSwitchForTest = true
        fakePlayerHolder.player.addListener(viewModel.listener)

        viewModel.playSong(song1, queue)
        testScheduler.advanceUntilIdle()
        var prefetchWait = 0
        while (fakePlayerHolder.mediaItems.size < 2 && prefetchWait < 60) {
            Thread.sleep(10)
            testScheduler.advanceUntilIdle()
            prefetchWait++
        }
        assertEquals(2, fakePlayerHolder.mediaItems.size)
        assertEquals(song2.id, fakePlayerHolder.mediaItems[1].mediaId)

        // 不等待中间异步收敛，快速连点两次下一首：第一次走预载快切乐观推进到 song2，第二次立即基于新索引推进至 song3
        viewModel.skipToNext()
        assertEquals("首次预载快切后应立即乐观对齐到 song2", song2.id, viewModel.uiState.value.currentSong?.id)
        assertEquals(1, viewModel.uiState.value.currentIndex)

        viewModel.skipToNext()
        testScheduler.advanceUntilIdle()
        assertEquals("快速连点两次下一首必须抵达 song3 绝不重播 song2", song3.id, viewModel.uiState.value.currentSong?.id)
        assertEquals(2, viewModel.uiState.value.currentIndex)
        assertEquals(song3.id, fakePlayerHolder.currentMediaItem?.mediaId)
    }

    @Test
    fun testKtvAccompanyMatcherStrictQualityGateAndThreeTierIsolation() {
        // 1. 英文歌名保留空格（绝不能把 "Cruel Summer" 挤成 "cruelsummer" 导致伴奏接口查空）
        assertEquals("Cruel Summer", KugouAccompanyMatcher.cleanQueryTitleForAccompany("Cruel Summer (Live)"))
        assertEquals("泡沫", KugouAccompanyMatcher.cleanQueryTitleForAccompany("泡沫 (原版伴奏)"))
        assertEquals("大鱼", KugouAccompanyMatcher.cleanQueryTitleForAccompany("大鱼 (官方原版伴奏)"))
        assertEquals("大鱼", KugouAccompanyMatcher.cleanQueryTitleForAccompany("大鱼 - 和声伴奏"))

        // 1.5 酷狗唱唱 nsongacsing 签名必须严格按 & 拼接排序参数 + "*s&iN#G70*" 取 MD5[8..24)
        val nsongParams = mapOf(
            "appid" to "3116",
            "fileName" to "周深 - 大鱼",
            "hash" to "11111111111111111111111111111111",
            "isteen" to "0",
            "mixId" to "123456",
            "platform" to "2",
            "usemkv" to "1",
            "version" to "12375"
        )
        val expectedRaw = nsongParams.toSortedMap().entries.joinToString("&") { "${it.key}=${it.value}" } + "*s&iN#G70*"
        val expectedSign = KugouSigner.md5(expectedRaw).substring(8, 24)
        assertEquals(
            "nsongacsing 签名必须采用 & 拼接对齐官方 audio_accompany_matching 协议",
            expectedSign,
            KugouAccompanyMatcher.buildNsongacsingSign(nsongParams)
        )

        // 2. Seed Hash 严格按 mp3Hash128 -> hash128 -> hash320 -> hash 优先排序（命中 KTV 索引主键）
        val orig = Song(
            id = "s_orig",
            hash = "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
            mp3Hash128 = "11111111111111111111111111111111",
            hash128 = "22222222222222222222222222222222",
            hash320 = "33333333333333333333333333333333",
            hashFlac = "44444444444444444444444444444444",
            title = "大鱼",
            artist = "周深",
            durationMs = 313_000L
        )
        val seeds = KugouAccompanyMatcher.buildAccompanySeedHashes(orig)
        assertEquals("11111111111111111111111111111111", seeds.first())
        assertEquals("22222222222222222222222222222222", seeds[1])

        // 3. Tier 2 官方曲库伴奏打分器：硬拒绝消音/小提琴/Live/+36s 错时长，且原版 FLAC > 320k
        val goodFlac = Song(
            id = "c_flac",
            hash = "55555555555555555555555555555555",
            hashFlac = "55555555555555555555555555555555",
            isLossless = true,
            title = "大鱼 (原版伴奏)",
            artist = "周深",
            durationMs = 313_500L
        )
        val good320 = Song(
            id = "c_320",
            hash = "66666666666666666666666666666666",
            hash320 = "66666666666666666666666666666666",
            title = "大鱼 (伴奏)",
            artist = "周深",
            durationMs = 314_000L
        )
        val badErasure = good320.copy(id = "c_erase", title = "大鱼 (消音伴奏)")
        val badViolin = good320.copy(id = "c_violin", title = "大鱼 (小提琴伴奏)")
        val badLive = good320.copy(id = "c_live", title = "大鱼 (Live伴奏)")
        val badDuration = good320.copy(id = "c_dur", durationMs = 349_000L) // +36s 错版

        val sFlac = KugouAccompanyMatcher.scoreOfficialCatalogAccompanyCandidate(orig, goodFlac)
        val s320 = KugouAccompanyMatcher.scoreOfficialCatalogAccompanyCandidate(orig, good320)
        assertNotNull("官方无损原版伴奏应通过打分", sFlac)
        assertNotNull("官方 320 伴奏应通过打分", s320)
        assertTrue("原版 FLAC 伴奏得分必须高于普通 320 伴奏", sFlac!! > s320!!)
        assertNull("消音伴奏必须被硬拒绝", KugouAccompanyMatcher.scoreOfficialCatalogAccompanyCandidate(orig, badErasure))
        assertNull("单乐器翻弹伴奏必须被硬拒绝", KugouAccompanyMatcher.scoreOfficialCatalogAccompanyCandidate(orig, badViolin))
        assertNull("原曲非 Live 时 Live 伴奏必须被硬拒绝", KugouAccompanyMatcher.scoreOfficialCatalogAccompanyCandidate(orig, badLive))
        assertNull("时长偏差 >6s 错版伴奏必须被硬拒绝", KugouAccompanyMatcher.scoreOfficialCatalogAccompanyCandidate(orig, badDuration))

        // 4. Tier 3 nsongacsing 唱唱白名单质量门禁：仅放行 song_type 0 / 6，拦截 song_type=3 (消音) 与错时长
        val okSingJson = JsonObject().apply {
            addProperty("song_type", 0)
            addProperty("hash", "77777777777777777777777777777777")
            addProperty("songname", "大鱼")
            addProperty("singername", "周深")
            addProperty("remark", "原版伴奏")
            addProperty("duration", 313_200L)
        }
        val badSingErasureJson = JsonObject().apply {
            addProperty("song_type", 3)
            addProperty("hash", "88888888888888888888888888888888")
            addProperty("songname", "大鱼")
            addProperty("singername", "周深")
            addProperty("remark", "消音伴奏")
            addProperty("duration", 313_000L)
        }
        val badSingDurJson = JsonObject().apply {
            addProperty("song_type", 6)
            addProperty("hash", "99999999999999999999999999999999")
            addProperty("songname", "大鱼")
            addProperty("singername", "周深")
            addProperty("remark", "官方打分伴奏")
            addProperty("duration", 349_000L)
        }
        assertNotNull("song_type=0 官方原版伴奏应通过白名单", KugouAccompanyMatcher.parseAndValidateNsongacsingItem(orig, okSingJson))
        assertNull("song_type=3 消音伴奏必须被白名单封杀", KugouAccompanyMatcher.parseAndValidateNsongacsingItem(orig, badSingErasureJson))
        assertNull("时长偏差 >6s 的唱唱伴奏必须被封杀", KugouAccompanyMatcher.parseAndValidateNsongacsingItem(orig, badSingDurJson))

        // 5. AudioOnlyExtractorsFactory 包含 MatroskaExtractor 支持 magic_acappella 双音轨 .mkv，且音频缓存键按 _acc 严格隔离
        val extractors = com.concept.music.service.AudioOnlyExtractorsFactory().createExtractors()
        assertTrue(
            "AudioOnlyExtractorsFactory 必须包含 MatroskaExtractor 以支持 VIP magic_acappella 双音轨伴奏",
            extractors.any { it.javaClass.simpleName == "MatroskaExtractor" }
        )
        val origKey = com.concept.music.service.AudioCacheManager.buildCacheKey("ABCD1234", "320", isAccompaniment = false)
        val accKey = com.concept.music.service.AudioCacheManager.buildCacheKey("ABCD1234", "320", isAccompaniment = true)
        assertTrue("伴奏音频缓存键必须追加 _acc 防止与原唱缓存碰撞", accKey.endsWith("_acc") && accKey != origKey)
    }

    @Test
    fun testCloudAccompanyFeedbackWhenUnavailableAndOnDeviceSuppressionRemoved() = runTest(testDispatcher) {
        val projectRoot = java.io.File(".").canonicalFile.let { dir ->
            if (java.io.File(dir, "app/src/main").exists()) dir else (dir.parentFile ?: dir)
        }
        assertFalse(
            "端侧 STFT 消音处理器文件应已彻底移除",
            java.io.File(projectRoot, "app/src/main/java/com/concept/music/service/dsp/StftVocalSuppressionProcessor.kt").exists()
        )
        val moreSheetSrc = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/components/PlayerMoreControlSheet.kt")
            .readText(Charsets.UTF_8)
        assertFalse("更多控制面板不应再包含端侧实时消原音入口", moreSheetSrc.contains("实时消原音"))

        val queue = listOf(song1, song2, song3)
        viewModel.playSong(song1, queue)
        testScheduler.advanceUntilIdle()
        fakePlayerHolder.isPlaying = true

        // 1. 当前歌曲无云端伴奏（未命中三层接口）：开启伴奏应保持关闭且弹出无伴奏提示
        viewModel.toggleAccompanyMode()
        for (i in 0 until 60) {
            testScheduler.advanceUntilIdle()
            if (!viewModel.uiState.value.accompanyProbing && viewModel.uiState.value.error != null) break
            Thread.sleep(15)
        }
        testScheduler.advanceUntilIdle()
        assertFalse("无云端伴奏时不得误亮伴奏开关", viewModel.uiState.value.accompanyModeEnabled)
        assertFalse("预探结束后 accompanyProbing 必须复位", viewModel.uiState.value.accompanyProbing)
        assertEquals(AccompanySourceType.NONE, viewModel.uiState.value.accompanySourceType)
        assertTrue(
            "无云端伴奏必须给出明确提示反馈，实际=${viewModel.uiState.value.error}",
            viewModel.uiState.value.error?.contains("暂无云端伴奏") == true
        )

        // 2. 暂停态下无云端伴奏同样立即给出提示反馈，不再静默误亮开关
        fakePlayerHolder.isPlaying = false
        viewModel.clearError()
        viewModel.toggleAccompanyMode()
        for (i in 0 until 60) {
            testScheduler.advanceUntilIdle()
            if (!viewModel.uiState.value.accompanyProbing && viewModel.uiState.value.error != null) break
            Thread.sleep(15)
        }
        testScheduler.advanceUntilIdle()
        assertFalse("暂停态无云端伴奏时不得误亮伴奏开关", viewModel.uiState.value.accompanyModeEnabled)
        assertTrue(
            "暂停态无云端伴奏必须立刻给出提示反馈，实际=${viewModel.uiState.value.error}",
            viewModel.uiState.value.error?.contains("暂无云端伴奏") == true
        )

        // 3. 本地歌曲开启伴奏给出明确无云端伴奏提示
        val localSong = Song(
            id = "local_1",
            hash = "local_hash_1",
            title = "本地测试歌",
            artist = "本地歌手",
            localUri = "content://media/external/audio/media/1"
        )
        assertTrue(localSong.isLocalSong)
        viewModel.playSong(localSong, listOf(localSong))
        testScheduler.advanceUntilIdle()
        viewModel.clearError()
        viewModel.toggleAccompanyMode()
        testScheduler.advanceUntilIdle()
        assertFalse(viewModel.uiState.value.accompanyModeEnabled)
        assertTrue(
            "本地歌曲必须提示暂无云端伴奏，实际=${viewModel.uiState.value.error}",
            viewModel.uiState.value.error?.contains("暂无云端伴奏") == true
        )

        // 4. 有云端官方伴奏的歌曲：开启成功并保留切换提示，切到无伴奏歌曲时自动回退原唱并提示无伴奏
        val accRes = PlaybackResult(
            url = "http://audio.kugou.com/1_acc.mp3",
            actualQuality = AudioQuality.LOSSLESS,
            bitrateKbps = 920,
            fileSizeByte = 22_000_000L,
            resolvedHash = "55555555555555555555555555555555",
            accompanySourceType = AccompanySourceType.OFFICIAL_CATALOG
        )
        listOf(AudioQuality.STANDARD, AudioQuality.HIGH, AudioQuality.LOSSLESS, AudioQuality.HI_RES).forEach { q ->
            VipManager.music.putPlaybackCacheForTest("user_1_acc3_hash_1_${q.apiValue}", accRes)
        }
        viewModel.playSong(song1, queue)
        testScheduler.advanceUntilIdle()
        fakePlayerHolder.isPlaying = true
        viewModel.clearError()

        viewModel.toggleAccompanyMode()
        for (i in 0 until 60) {
            testScheduler.advanceUntilIdle()
            if (viewModel.uiState.value.accompanyModeEnabled && !viewModel.uiState.value.accompanyProbing) break
            Thread.sleep(15)
        }
        testScheduler.advanceUntilIdle()
        assertTrue("有云端伴奏的歌曲应成功开启 KTV 伴奏", viewModel.uiState.value.accompanyModeEnabled)
        assertEquals(AccompanySourceType.OFFICIAL_CATALOG, viewModel.uiState.value.accompanySourceType)
        assertTrue(
            "切换云端伴奏成功后的提示不得被 playSongImpl 擦除，实际=${viewModel.uiState.value.error}",
            viewModel.uiState.value.error?.contains("伴奏") == true
        )

        // 切歌到无云端伴奏的 song2：应自动关闭伴奏并提示无云端伴奏已切回原唱
        viewModel.clearError()
        viewModel.skipToNext()
        for (i in 0 until 60) {
            testScheduler.advanceUntilIdle()
            if (!viewModel.uiState.value.accompanyModeEnabled && !viewModel.uiState.value.loading) break
            Thread.sleep(15)
        }
        testScheduler.advanceUntilIdle()
        assertEquals(song2.id, viewModel.uiState.value.currentSong?.id)
        assertFalse("切到无云端伴奏歌曲后必须关闭伴奏开关", viewModel.uiState.value.accompanyModeEnabled)
        assertEquals(AccompanySourceType.NONE, viewModel.uiState.value.accompanySourceType)
        assertTrue(
            "切到无云端伴奏歌曲后必须提示无伴奏并已切回原唱，实际=${viewModel.uiState.value.error}",
            viewModel.uiState.value.error?.contains("暂无云端伴奏") == true
        )

        // 5. 伴奏稳定性与性能源码守卫：IO 切线程防 NetworkOnMainThreadException、单例探活连接池复用、单飞去重与序列号防竞态
        val accApiSrc = java.io.File(projectRoot, "app/src/main/java/com/concept/music/data/kugou/KugouAccompanyApi.kt")
            .readText(Charsets.UTF_8)
        assertTrue(
            "probeAccompanyUrlAlive 必须切入 Dispatchers.IO 并复用单例 accompanyProbeClient",
            accApiSrc.contains("probeAccompanyUrlAlive(url: String): Boolean = withContext(Dispatchers.IO)") &&
                accApiSrc.contains("private val accompanyProbeClient: okhttp3.OkHttpClient by lazy")
        )
        assertTrue(
            "resolveOfficialAccompanimentImpl 必须接入 inFlightPlayback 单飞去重、总超时与负缓存",
            accApiSrc.contains("inFlightPlayback.computeIfAbsent") &&
                accApiSrc.contains("ACCOMPANY_RESOLVE_TOTAL_TIMEOUT_MS") &&
                accApiSrc.contains("isAccompanyNegativeCached")
        )
        val commentsExtSrc = java.io.File(projectRoot, "app/src/main/java/com/concept/music/ui/viewmodel/MusicPlayerCommentsAndSettingsExt.kt")
            .readText(Charsets.UTF_8)
        assertTrue(
            "toggleAccompanyModeImpl 必须使用 accompanyProbeRequestSeq 防旧探测 finally 误清状态且支持点击取消探测",
            commentsExtSrc.contains("accompanyProbeRequestSeq") && commentsExtSrc.contains("已取消伴奏匹配")
        )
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
        var setMediaItemCalls = 0
        var seekToMediaIndexCalls = 0
        var seekToNextMediaItemCalls = 0
        var onSeekToNextMediaItemIntercepted: (() -> Unit)? = null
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
                    if (args != null && args.size == 2 && args[0] is Int && args[1] is Long) {
                        val targetIdx = args[0] as Int
                        val targetPos = args[1] as Long
                        seekToMediaIndexCalls += 1
                        if (targetIdx in mediaItems.indices) {
                            val oldIdx = currentMediaItemIndex
                            val oldItem = mediaItems.getOrNull(oldIdx)
                            val oldPos = currentPosition
                            currentMediaItemIndex = targetIdx
                            currentPosition = targetPos
                            val newItem = mediaItems[targetIdx]
                            val oldPosInfo = Player.PositionInfo(
                                null, oldIdx, oldItem, null, oldIdx, oldPos, oldPos, -1, -1
                            )
                            val newPosInfo = Player.PositionInfo(
                                null, targetIdx, newItem, null, targetIdx, targetPos, targetPos, -1, -1
                            )
                            listeners.toList().forEach {
                                // 与真实 Media3 / DualDeckCrossfadePlayer 保持严格一致：先发 onPositionDiscontinuity，再发 onMediaItemTransition
                                it.onPositionDiscontinuity(oldPosInfo, newPosInfo, Player.DISCONTINUITY_REASON_SEEK)
                                it.onMediaItemTransition(newItem, Player.MEDIA_ITEM_TRANSITION_REASON_SEEK)
                            }
                        }
                    } else if (args != null && args.isNotEmpty() && args[0] is Long) {
                        currentPosition = lagPositionOnSeek ?: (args[0] as Long)
                        if (simulateBufferingOnSeek) {
                            playbackState = Player.STATE_BUFFERING
                            isPlaying = false
                        }
                    }
                    null
                }
                "seekToNextMediaItem" -> {
                    seekToNextMediaItemCalls += 1
                    val nextIdx = currentMediaItemIndex + 1
                    if (nextIdx in mediaItems.indices) {
                        currentMediaItemIndex = nextIdx
                        currentPosition = 0L
                        listeners.toList().forEach {
                            it.onMediaItemTransition(mediaItems[nextIdx], Player.MEDIA_ITEM_TRANSITION_REASON_SEEK)
                        }
                    }
                    onSeekToNextMediaItemIntercepted?.invoke()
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
