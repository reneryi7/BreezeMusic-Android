package com.concept.music

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import com.concept.music.data.kugou.*
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.LyricLine
import com.concept.music.data.model.Song
import com.concept.music.data.repository.LocalListenStatsRepository
import com.concept.music.data.repository.PlaybackHistoryRepository
import com.concept.music.data.vip.VipManager
import com.concept.music.service.AudioCacheManager
import com.concept.music.service.AudioEffectManager
import com.concept.music.service.AudioRhythmTelemetry
import com.concept.music.service.ConceptMasteringAudioProcessor
import com.concept.music.service.EffectPreset
import com.concept.music.service.PlaybackCoordinator
import com.concept.music.service.PlaybackService
import com.concept.music.ui.viewmodel.LibraryViewModel
import com.concept.music.ui.viewmodel.MAX_PERSONAL_FM_QUEUE_SIZE
import com.concept.music.ui.viewmodel.MusicPlayerViewModel
import com.concept.music.ui.viewmodel.PlayMode
import com.concept.music.ui.viewmodel.SavedPlayQueue
import com.concept.music.ui.viewmodel.maybeTriggerPersonalFmInfiniteRefill
import com.google.gson.JsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * 冷启动性能去阻塞、DSP 零杂音软限幅/淡入、VBR 缓存窗口校验、
 * 无版权自动跳过防死循环、猜你喜欢 6 大断点与全站通用队列源追踪原子追加专项回归测试。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackCoreOptimizationRegressionTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var fakePlayerHolder: FakePlayerHolder
    private lateinit var viewModel: MusicPlayerViewModel
    private lateinit var musicRepo: MusicApiRepository
    private lateinit var accountRepo: AccountRepository
    private lateinit var historyRepo: PlaybackHistoryRepository
    private lateinit var listenStatsRepo: LocalListenStatsRepository
    private lateinit var inMemoryPrefs: InMemorySharedPreferences

    private fun makeSong(
        index: Int,
        title: String = "测试曲目$index",
        copyrightUnavailable: Boolean = false
    ): Song = Song(
        id = "core_song_$index",
        hash = index.toString().padStart(32, 'c'),
        title = title,
        artist = "歌手$index",
        durationMs = 210_000L,
        availableQualities = listOf(AudioQuality.STANDARD, AudioQuality.HIGH, AudioQuality.LOSSLESS),
        copyrightUnavailable = copyrightUnavailable
    )

    private fun seedPlayable(song: Song, url: String = "http://audio.kugou.com/${song.id}.mp3") {
        val h = song.hash.lowercase()
        for (q in listOf(AudioQuality.STANDARD, AudioQuality.HIGH, AudioQuality.LOSSLESS, AudioQuality.HI_RES)) {
            musicRepo.putPlaybackCacheForTest(
                "${h}_${q.apiValue}",
                PlaybackResult(url = url, actualQuality = q, bitrateKbps = 320, fileSizeByte = 8_000_000L, resolvedHash = song.hash)
            )
        }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        inMemoryPrefs = InMemorySharedPreferences()
        val app = TestApplication(inMemoryPrefs)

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
        accountRepo = AccountRepository(dummyStore, authRepo, dummyTransport)
        accountRepo.select("user_core")
        val verification = VerificationCoordinator(dummyTransport)
        val vipRepo = VipRepository(dummyTransport, accountRepo, verification)
        val lyricRepo = LyricRepository(dummyTransport)
        musicRepo = MusicApiRepository(dummyTransport, accountRepo) { dummyStore.device() }
        historyRepo = PlaybackHistoryRepository(null)
        listenStatsRepo = LocalListenStatsRepository(null)

        VipManager.initializeForTest(
            accounts = accountRepo,
            auth = authRepo,
            vip = vipRepo,
            verification = verification,
            music = musicRepo,
            lyric = lyricRepo,
            history = historyRepo,
            listenStats = listenStatsRepo
        )

        fakePlayerHolder = FakePlayerHolder()
        viewModel = MusicPlayerViewModel(app)
        viewModel.playerOverride = fakePlayerHolder.player
    }

    @After
    fun tearDown() {
        AudioEffectManager.resetForTest()
        PlaybackService.audioFocusDuckGain = 1.0f
        runCatching {
            androidx.lifecycle.ViewModel::class.java.declaredMethods
                .firstOrNull { it.name.startsWith("clear") }
                ?.apply { isAccessible = true }
                ?.invoke(viewModel)
        }
        Dispatchers.resetMain()
    }

    // ==================== 1. DSP 零爆音软限幅器、起播淡入与热切换干湿过渡 ====================

    @Test
    fun testFastVolNormPathUsesSmoothSoftLimiterEnvelopeWithoutHardClipping() {
        AudioEffectManager.resetForTest()
        AudioEffectManager.setPreset(EffectPreset.OFF)
        AudioEffectManager.setEqualLoudnessCompensation(false)
        AudioEffectManager.setVolumeNormalizationEnabled(true)
        AudioEffectManager.setAntiClippingEnabled(true)
        PlaybackService.audioFocusDuckGain = 1.0f

        val processor = ConceptMasteringAudioProcessor()
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        processor.flush()

        // 先喂入轻柔前奏使响度增益 normG 平滑抬升，再突遇高电平副歌 1kHz 正弦波触发快路径包络软限幅器
        val introFrames = 8192
        val introInput = ByteBuffer.allocateDirect(introFrames * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until introFrames) {
            val v = (sin(2.0 * PI * 440.0 * i / 48_000.0) * 3_500.0).toInt().toShort()
            introInput.putShort(v)
            introInput.putShort(v)
        }
        introInput.flip()
        processor.queueInput(introInput)
        val introOut = processor.output
        introOut.position(introOut.limit())

        val frames = 4096
        val input = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) {
            val v = (sin(2.0 * PI * 1000.0 * i / 48_000.0) * 31_000.0).toInt().coerceIn(-32767, 32767).toShort()
            input.putShort(v)
            input.putShort(v)
        }
        input.flip()

        processor.queueInput(input)
        val out = processor.output.order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(frames * 4, out.remaining())

        val hardClipCeiling = (0.96f * 32767f).toInt()
        var flatHardClipRun = 0
        var maxFlatHardClipRun = 0
        var maxAbsSample = 0
        for (i in 0 until frames) {
            val l = abs(out.short.toInt())
            out.short
            if (l > maxAbsSample) maxAbsSample = l
            if (abs(l - hardClipCeiling) <= 1) {
                flatHardClipRun++
                if (flatHardClipRun > maxFlatHardClipRun) maxFlatHardClipRun = flatHardClipRun
            } else {
                flatHardClipRun = 0
            }
        }
        assertTrue("输出幅值应受到软限幅保护且低于满量程硬削波 ($maxAbsSample)", maxAbsSample in 20_000..32_700)
        assertTrue("快路径不应出现 0.96 硬削波方波平台 (maxRun=$maxFlatHardClipRun)", maxFlatHardClipRun < 4)
        assertTrue("软限幅包络应记录非零增益衰减 (${AudioRhythmTelemetry.limiterGainReductionDb})", AudioRhythmTelemetry.limiterGainReductionDb < 0f)
    }

    @Test
    fun testAntiPopFadeInSmoothlyRampsHighAmplitudeStartupAndReturnsToBitPerfect() {
        AudioEffectManager.resetForTest()
        AudioEffectManager.setPreset(EffectPreset.OFF)
        AudioEffectManager.setVolumeNormalizationEnabled(false)
        PlaybackService.audioFocusDuckGain = 1.0f

        val processor = ConceptMasteringAudioProcessor()
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        AudioEffectManager.requestAntiPopFadeIn(durationMs = 80)
        processor.flush()

        // 喂入 5000 帧持续高电平直流/副歌起播信号（80ms @ 48kHz = 3840 帧）
        val frames = 5000
        val input = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until frames) {
            input.putShort(28_000.toShort())
            input.putShort((-28_000).toShort())
        }
        input.flip()

        processor.queueInput(input)
        val out = processor.output.order(ByteOrder.LITTLE_ENDIAN)
        val leftSamples = ShortArray(frames)
        for (i in 0 until frames) {
            leftSamples[i] = out.short
            out.short
        }

        assertTrue("第 0 帧应从 0 平滑起音消除 DC 爆音 (actual=${leftSamples[0]})", abs(leftSamples[0].toInt()) < 200)
        assertTrue("中段 (~40ms) 幅度应接近半增益平滑上升 (actual=${leftSamples[1920]})", leftSamples[1920].toInt() in 11_000..17_000)
        assertEquals("80ms 淡入结束后应立即恢复 100% Bit-Perfect 原值", 28_000.toShort(), leftSamples[4200])
        assertFalse("淡入完成后 antiPop 状态应自动退出", processor.isAntiPopFadeActiveForTest())
    }

    @Test
    fun testPipelineHotSwitchBypassToFullDspAndBackTransitionsSmoothly() {
        AudioEffectManager.resetForTest()
        AudioEffectManager.setPreset(EffectPreset.OFF)
        AudioEffectManager.setVolumeNormalizationEnabled(false)
        PlaybackService.audioFocusDuckGain = 1.0f

        val processor = ConceptMasteringAudioProcessor()
        processor.configure(AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        processor.flush()

        fun makeSineBuffer(frames: Int, startIndex: Int): ByteBuffer {
            val bb = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until frames) {
                val s = (sin(2.0 * PI * 440.0 * (startIndex + i) / 48_000.0) * 14_000.0).toInt().toShort()
                bb.putShort(s)
                bb.putShort(s)
            }
            bb.flip()
            return bb
        }

        // 1. 先在纯直通态运行 512 帧
        processor.queueInput(makeSineBuffer(512, 0))
        val outBypass = processor.output
        outBypass.position(outBypass.limit())
        assertEquals(0.0, processor.currentWetMixForTest(), 1e-6)

        // 2. 运行中途热开启 VIPER_3D（含立体声拓宽器与 PEQ），应启动 64ms 干湿平滑过渡
        AudioEffectManager.setPreset(EffectPreset.VIPER_3D)
        processor.queueInput(makeSineBuffer(1024, 512)) // ~21ms < 64ms
        val midWet = processor.currentWetMixForTest()
        val outMid = processor.output
        outMid.position(outMid.limit())
        assertTrue("热切入完整母带 21ms 时应处于干湿过渡中间态 (wet=$midWet)", midWet in 0.15..0.60)

        // 继续喂入 3072 帧（~64ms），干湿比应收敛到 1.0
        processor.queueInput(makeSineBuffer(3072, 1536))
        val outFull = processor.output
        outFull.position(outFull.limit())
        assertEquals("热切入 64ms 后应收敛至纯湿声 1.0", 1.0, processor.currentWetMixForTest(), 1e-4)

        // 3. 运行中途热关闭音效切回直通，应先 64ms 平滑淡出再归零直通
        AudioEffectManager.setEnabled(false)
        processor.queueInput(makeSineBuffer(1024, 4608))
        val fadeOutMid = processor.currentWetMixForTest()
        val outFadeMid = processor.output
        outFadeMid.position(outFadeMid.limit())
        assertTrue("热关闭音效 21ms 时应平滑淡出而非瞬断 (wet=$fadeOutMid)", fadeOutMid in 0.40..0.85)

        processor.queueInput(makeSineBuffer(3072, 5632))
        val outDone = processor.output
        outDone.position(outDone.limit())
        assertEquals("热关闭 64ms 后应平滑归零释放直通", 0.0, processor.currentWetMixForTest(), 1e-4)
    }

    // ==================== 2. AudioCacheManager VBR 无损断点缓存窗口严格校验 ====================

    @Test
    fun testEvaluatePlayableResumeWindowRejectsVbrFlacFragmentsButAcceptsContinuousRanges() {
        val mb = 1024L * 1024L
        val flacTotal = 35L * mb
        val durationMs = 240_000L
        val seekHalfMs = 120_000L // 线性估算偏移 17.5MB

        // 1. 未知流总长（metaLen <= 0）一律拒绝
        assertFalse(
            AudioCacheManager.evaluatePlayableResumeWindow(
                metaContentLength = -1L,
                seekPositionMs = seekHalfMs,
                durationMs = durationMs,
                cachedBytesAt = { _, len -> len }
            )
        )

        // 2. VBR FLAC 仅命中流头 + 断点附近 512KB 孤立碎片（旧代码会误判命中导致播半秒卡顿）→ 必须拒绝
        val fragStart = 17L * mb
        val fragEnd = fragStart + 512L * 1024L
        assertFalse(
            "VBR 无损仅命中 512KB 碎片必须拒绝误判离线命中",
            AudioCacheManager.evaluatePlayableResumeWindow(
                metaContentLength = flacTotal,
                seekPositionMs = seekHalfMs,
                durationMs = durationMs,
                cachedBytesAt = { start, len ->
                    when {
                        start == 0L && len <= 64L * 1024L -> len
                        start >= fragStart && start < fragEnd -> minOf(len, fragEnd - start)
                        else -> 0L
                    }
                }
            )
        )

        // 3. 流头仅命中 8KB 未覆盖完整 64KB FLAC 元数据头 → 必须拒绝
        assertFalse(
            AudioCacheManager.evaluatePlayableResumeWindow(
                metaContentLength = flacTotal,
                seekPositionMs = 0L,
                durationMs = durationMs,
                cachedBytesAt = { start, len -> if (start == 0L) minOf(len, 8L * 1024L) else 0L }
            )
        )

        // 4. 从 0 连续缓存覆盖至 50% + 12% VBR 余量（21.7MB）→ 放行零网络快播
        val continuousFromStartEnd = (flacTotal * 0.65).toLong()
        assertTrue(
            "从头连续覆盖断点及 12% VBR 余量应安全放行",
            AudioCacheManager.evaluatePlayableResumeWindow(
                metaContentLength = flacTotal,
                seekPositionMs = seekHalfMs,
                durationMs = durationMs,
                cachedBytesAt = { start, len ->
                    if (start < continuousFromStartEnd) minOf(len, continuousFromStartEnd - start) else 0L
                }
            )
        )

        // 5. 完整落盘 35MB → 100% 放行
        assertTrue(
            AudioCacheManager.evaluatePlayableResumeWindow(
                metaContentLength = flacTotal,
                seekPositionMs = seekHalfMs,
                durationMs = durationMs,
                cachedBytesAt = { start, len -> minOf(len, (flacTotal - start).coerceAtLeast(0L)) }
            )
        )
    }

    // ==================== 3. 冷启动 isPendingStartupAutoPlay 防震荡守卫 ====================

    @Test
    fun testPendingStartupAutoPlayGuardPreventsSyncPlayerOscillationAndCancelsOnPause() = runTest(testDispatcher) {
        val s1 = makeSong(1)
        viewModel.isPendingStartupAutoPlay = true
        viewModel.mutableState.value = viewModel.mutableState.value.copy(
            currentSong = s1,
            playlistQueue = listOf(s1),
            currentIndex = 0,
            currentPositionMs = 54_000L,
            durationMs = s1.durationMs,
            isPlaying = true,
            loading = true,
            autoPlayOnStartup = true
        )
        viewModel.updatePositionSnapshot(positionMs = 54_000L, durationMs = s1.durationMs, isPlaying = true)

        // MediaController 刚连接时尚未 setMediaItem（mediaItemCount == 0, isPlaying == false）触发 syncPlayer
        fakePlayerHolder.isPlaying = false
        fakePlayerHolder.mediaItems.clear()
        viewModel.syncPlayer()

        assertTrue("冷启动待续播守卫期间 syncPlayer 绝不可将乐观 isPlaying 刷回 false", viewModel.uiState.value.isPlaying)
        assertTrue("冷启动待续播守卫期间 loading 应保持 true", viewModel.uiState.value.loading)
        assertEquals("待续播阶段平滑进度必须锚定在断点 54s 不虚走", 54_000L, viewModel.currentSmoothPositionMs())

        // 用户在等待期间主动点击暂停：立即解除守卫并干净落回暂停态
        viewModel.togglePlayPause()
        assertFalse(viewModel.isPendingStartupAutoPlay)
        assertFalse(viewModel.uiState.value.isPlaying)
        assertFalse(viewModel.uiState.value.loading)
    }

    // ==================== 4. 无版权自动跳过、递增 errorEventId 与防死循环 ====================

    @Test
    fun testUnavailableSongsAutoSkipToPlayableTrackAndIncrementErrorEventId() = runTest(testDispatcher) {
        val noCopy1 = makeSong(1, title = "无版权甲", copyrightUnavailable = true)
        val noCopy2 = makeSong(2, title = "无版权乙", copyrightUnavailable = true)
        val playable3 = makeSong(3, title = "可播放丙", copyrightUnavailable = false)
        seedPlayable(playable3)
        VipManager.lyric.putCacheForTest(playable3.id, LyricData(listOf(LyricLine(0L, 4000L, "可播歌词"))))

        val queue = listOf(noCopy1, noCopy2, playable3)
        viewModel.playSong(noCopy1, queue)
        var waitLoops = 0
        while (waitLoops < 120 && (viewModel.uiState.value.currentSong?.id != playable3.id || fakePlayerHolder.currentMediaItem?.mediaId != playable3.id)) {
            Thread.sleep(25)
            testScheduler.advanceUntilIdle()
            waitLoops++
        }
        testScheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertEquals("应连续自动跳过两首无版权曲目并成功起播第三首", playable3.id, state.currentSong?.id)
        assertEquals(2, state.currentIndex)
        assertTrue(state.isPlaying)
        assertEquals(playable3.id, fakePlayerHolder.currentMediaItem?.mediaId)
        assertTrue("连续跳过提示应包含被跳过歌名", state.error?.contains("暂无版权") == true)
        assertTrue("连续两首无版权应使 errorEventId 至少递增 2 次 (actual=${state.errorEventId})", state.errorEventId >= 2L)
        assertTrue(state.playlistQueue[0].copyrightUnavailable)
        assertTrue(state.playlistQueue[1].copyrightUnavailable)

        // clearError() 清空提示文案但不回退事件序号；同类错误再次发生时 errorEventId 严格继续递增
        val prevEventId = state.errorEventId
        viewModel.clearError()
        assertNull(viewModel.uiState.value.error)
        assertEquals(prevEventId, viewModel.uiState.value.errorEventId)

        viewModel.postError("《测试》暂无版权，已自动跳过")
        assertTrue("同类错误再次触发时 errorEventId 必须严格递增", viewModel.uiState.value.errorEventId > prevEventId)
    }

    @Test
    fun testAllUnavailableQueueStopsSafelyAtSkipCapWithoutInfiniteLoop() = runTest(testDispatcher) {
        val unavailableQueue = (1..12).map { makeSong(it, title = "下架曲$it", copyrightUnavailable = true) }
        viewModel.playSong(unavailableQueue.first(), unavailableQueue)
        var waitLoops = 0
        while (waitLoops < 160 && viewModel.uiState.value.error != "当前队列暂无可播放曲目") {
            Thread.sleep(25)
            testScheduler.advanceUntilIdle()
            waitLoops++
        }
        testScheduler.advanceUntilIdle()

        val state = viewModel.uiState.value
        assertFalse("全队列无版权达到上限后必须安全停播", state.isPlaying)
        assertFalse(state.loading)
        assertEquals("当前队列暂无可播放曲目", state.error)
        assertEquals("全队列均无版权不应误向播放器送入任何可播 MediaItem", 0, fakePlayerHolder.setMediaItemCalls)
        assertTrue("应触发防死循环上限且不再保留活跃跳过计数", viewModel.consecutiveAutoSkipCount == 0)
    }

    @Test
    fun testTransientNetworkErrorIsNotMisclassifiedAsCopyrightUnavailable() {
        val normalSong = makeSong(9, title = "正常歌曲", copyrightUnavailable = false)
        assertFalse(
            PlaybackCoordinator.isCopyrightOrUnavailablePlaybackError(
                song = normalSong,
                errorMessage = "Unable to resolve host \"gateway.kugou.com\": No address associated with hostname"
            )
        )
        assertFalse(
            PlaybackCoordinator.isCopyrightOrUnavailablePlaybackError(
                song = normalSong,
                errorMessage = "已关闭「网络访问与网络状态检测」权限，离线隔离模式已阻断请求"
            )
        )
        assertTrue(
            PlaybackCoordinator.isCopyrightOrUnavailablePlaybackError(
                song = normalSong,
                errorMessage = "该歌曲在酷狗暂无播放版权或已下架"
            )
        )
        assertTrue(
            PlaybackCoordinator.isCopyrightOrUnavailablePlaybackError(
                song = normalSong,
                errorMessage = "音频流请求失败 (HTTP 403)"
            )
        )
    }

    @Test
    fun testOnPlayerErrorRetryPreservesFmSourceAndAutoSkipsOnHttp403() = runTest(testDispatcher) {
        val fm1 = makeSong(11, title = "FM曲1")
        val fm2 = makeSong(12, title = "FM曲2")
        seedPlayable(fm1)
        seedPlayable(fm2)

        viewModel.playSong(fm1, listOf(fm1, fm2), isPersonalFm = true)
        testScheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.isPersonalFmQueue)
        assertEquals("personal_fm", viewModel.uiState.value.activeQueueSourceKey)

        // 1. 模拟一般解码错误触发第一次重试：isPersonalFmQueue 与 activeQueueSourceKey 必须完整保留
        val decodeErr = PlaybackException("decoder transient error", null, PlaybackException.ERROR_CODE_DECODING_FAILED)
        viewModel.listener.onPlayerError(decodeErr)
        testScheduler.advanceUntilIdle()
        assertEquals(fm1.id, viewModel.uiState.value.currentSong?.id)
        assertTrue("错误重试不得丢失 isPersonalFmQueue 标志", viewModel.uiState.value.isPersonalFmQueue)
        assertEquals("personal_fm", viewModel.uiState.value.activeQueueSourceKey)

        // 2. 模拟 HTTP 403 版权/鉴权拒绝：直接自动跳过到 fm2 并继续保持 FM 标志
        val http403Err = PlaybackException("HTTP 403 Forbidden", null, PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)
        viewModel.listener.onPlayerError(http403Err)
        testScheduler.advanceUntilIdle()
        assertEquals("HTTP 403 不可播时应自动切播下一首", fm2.id, viewModel.uiState.value.currentSong?.id)
        assertTrue(viewModel.uiState.value.isPersonalFmQueue)
        assertEquals("personal_fm", viewModel.uiState.value.activeQueueSourceKey)
    }

    // ==================== 5. 猜你喜欢断点修复 & 通用队列源追踪原子追加引擎 ====================

    @Test
    fun testSyncOrAppendSourceQueueAtomicDeduplicationAndConcurrentResolveSafety() = runTest(testDispatcher) {
        val s1 = makeSong(21, title = "歌单曲1")
        val s2 = makeSong(22, title = "歌单曲2")
        val s3 = makeSong(23, title = "歌单曲3")
        val s4 = makeSong(24, title = "歌单曲4")
        val s5 = makeSong(25, title = "歌单曲5")
        listOf(s1, s2, s3, s4, s5).forEach { seedPlayable(it) }

        // 1. 以 playlist:pl_888 为来源起播 [s1, s2]，在 resolveJob 尚未完成前并发追加新分页 [s2, s3, s4, s3]
        viewModel.playSong(s1, listOf(s1, s2), queueSourceKey = "playlist:pl_888")
        assertEquals("playlist:pl_888", viewModel.uiState.value.activeQueueSourceKey)

        // 不匹配来源的追加必须被忽略
        viewModel.syncOrAppendSourceQueue("playlist:other_999", listOf(s5))
        assertEquals(2, viewModel.uiState.value.playlistQueue.size)

        // 匹配来源在 resolveJob 进行中并发追加：去重且完成后绝不被 resolveJob 旧快照覆盖
        viewModel.syncOrAppendSourceQueue("playlist:pl_888", listOf(s1, s2, s3, s4, s3))
        assertEquals(listOf(s1.id, s2.id, s3.id, s4.id), viewModel.uiState.value.playlistQueue.map { it.id })

        // 推进 resolveJob 完成：s3、s4 必须依然完整保留在 playlistQueue 与 songsByMediaId 中
        testScheduler.advanceUntilIdle()
        val afterResolve = viewModel.uiState.value
        assertEquals("resolveJob 完成后绝不可覆写并发追加的新歌", listOf(s1.id, s2.id, s3.id, s4.id), afterResolve.playlistQueue.map { it.id })
        assertNotNull("追加曲目必须同步注册到 songsByMediaId", viewModel.songsByMediaId[s3.id])
        assertNotNull(viewModel.songsByMediaId[s4.id])
        assertEquals("playlist:pl_888", afterResolve.recentQueues.firstOrNull()?.sourceKey)
    }

    @Test
    fun testPersonalFmQueueFlagsSurviveRecentSwitchAndRefillTriggersInShuffleAndTail() = runTest(testDispatcher) {
        val fmSongs = (31..35).map { makeSong(it, title = "FM曲$it").also(::seedPlayable) }
        val normalSongs = (41..42).map { makeSong(it, title = "普通曲$it").also(::seedPlayable) }

        var refillRequests = 0
        viewModel.onPersonalFmQueueNeedsRefill = { refillRequests++ }

        // 1. 直接点播 FM 队列倒数第 2 首（落位队尾）：playSong 应立即触发一次预补拉
        viewModel.playSong(fmSongs[3], fmSongs, isPersonalFm = true)
        testScheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.isPersonalFmQueue)
        assertEquals("personal_fm", viewModel.uiState.value.activeQueueSourceKey)
        assertEquals("playSong 直接落位 FM 队尾应触发预补拉", 1, refillRequests)

        val fmRecentId = viewModel.uiState.value.activeQueueId
        assertTrue("SavedPlayQueue 应记录 isPersonalFm=true", viewModel.uiState.value.recentQueues.first { it.id == fmRecentId }.isPersonalFm)

        // 2. 切音质仍保持 FM 标志
        viewModel.setPreferredQuality(AudioQuality.LOSSLESS)
        testScheduler.advanceUntilIdle()
        assertTrue(viewModel.uiState.value.isPersonalFmQueue)
        assertEquals("personal_fm", viewModel.uiState.value.activeQueueSourceKey)

        // 3. 切到普通队列，再通过 switchToRecentQueue 切回 FM 队列：必须恢复 isPersonalFmQueue 与 sourceKey
        viewModel.playSong(normalSongs.first(), normalSongs, queueSourceKey = "rank:8888")
        testScheduler.advanceUntilIdle()
        assertFalse(viewModel.uiState.value.isPersonalFmQueue)
        assertEquals("rank:8888", viewModel.uiState.value.activeQueueSourceKey)

        viewModel.switchToRecentQueue(fmRecentId)
        testScheduler.advanceUntilIdle()
        assertTrue("从历史队列切回 FM 必须恢复 isPersonalFmQueue", viewModel.uiState.value.isPersonalFmQueue)
        assertEquals("personal_fm", viewModel.uiState.value.activeQueueSourceKey)

        // 4. 随机模式下即使 currentIndex 在队首，当未播曲目 <= 3 时也必须触发 FM 补拉
        viewModel.cyclePlayMode() // REPEAT_ONE
        viewModel.cyclePlayMode() // SHUFFLE
        assertEquals(PlayMode.SHUFFLE, viewModel.uiState.value.playMode)
        viewModel.lastPersonalFmRefillRequestAtMs = 0L
        viewModel.playedFmSongIdsInSession.addAll(fmSongs.take(3).map { it.id })
        viewModel.maybeTriggerPersonalFmInfiniteRefill(fmSongs, currentIndex = 0, isPersonalFm = true)
        assertEquals("随机模式下未播数 <= 3 即使在队首也应触发 FM 预补拉", 2, refillRequests)

        // 5. SavedPlayQueue 兼容旧版 JSON 反序列化（缺失 isPersonalFm / sourceKey 字段不崩溃）
        val legacyQueueJson = """[{"id":"q_legacy","title":"旧队列","songs":[],"currentIndex":0,"updatedAtMs":123456}]"""
        val type = object : com.google.gson.reflect.TypeToken<List<SavedPlayQueue>>() {}.type
        val parsed: List<SavedPlayQueue> = KugouSigner.gson.fromJson(legacyQueueJson, type)
        assertEquals(1, parsed.size)
        assertFalse(parsed.first().isPersonalFm)
    }

    @Test
    fun testPersonalFmAutoAppendDisabledBlocksRefillAcrossPlaySongShuffleAndTailLoop() = runTest(testDispatcher) {
        val fmSongs = (61..65).map { makeSong(it, title = "开关FM曲$it").also(::seedPlayable) }
        var refillRequests = 0
        var tailRefillRequests = 0
        viewModel.onPersonalFmQueueNeedsRefill = { refillRequests++ }
        viewModel.onPersonalFmTailExhaustedRefill = { _, onResult ->
            tailRefillRequests++
            onResult(emptyList())
        }

        assertTrue("猜你喜欢自动续播默认应为开启状态", viewModel.uiState.value.personalFmAutoAppendEnabled)
        viewModel.setPersonalFmAutoAppendEnabled(false)
        assertFalse(viewModel.uiState.value.personalFmAutoAppendEnabled)

        // 1. 关闭开关后 playSong 直落 FM 队尾不得触发预补拉
        viewModel.playSong(fmSongs.last(), fmSongs, isPersonalFm = true)
        testScheduler.advanceUntilIdle()
        assertEquals("关闭自动续播后 playSong 不应触发预补拉", 0, refillRequests)

        // 2. 关闭开关后显式调用 maybeTriggerPersonalFmInfiniteRefill(forceAtTail=true) 也不得触发
        viewModel.lastPersonalFmRefillRequestAtMs = 0L
        viewModel.maybeTriggerPersonalFmInfiniteRefill(
            queue = fmSongs,
            currentIndex = fmSongs.lastIndex,
            isPersonalFm = true,
            forceAtTail = true
        )
        assertEquals("关闭自动续播后 forceAtTail 也不应触发预补拉", 0, refillRequests)

        // 3. 关闭开关后在队尾 onTrackEnded 与 skipToNext 均不触发队尾续拉，直接循环回第 0 首
        viewModel.onTrackEnded()
        testScheduler.advanceUntilIdle()
        assertEquals("关闭自动续播后 onTrackEnded 不应触发队尾续拉", 0, tailRefillRequests)
        assertEquals("关闭自动续播后播完队尾应回到第 0 首循环", fmSongs.first().id, viewModel.uiState.value.currentSong?.id)
        assertEquals(0, viewModel.uiState.value.currentIndex)

        viewModel.playSong(fmSongs.last(), fmSongs, isPersonalFm = true)
        testScheduler.advanceUntilIdle()
        viewModel.skipToNext()
        testScheduler.advanceUntilIdle()
        assertEquals("关闭自动续播后 skipToNext 不应触发队尾续拉", 0, tailRefillRequests)
        assertEquals("关闭自动续播后队尾切下一首应回到第 0 首循环", fmSongs.first().id, viewModel.uiState.value.currentSong?.id)

        // 4. 关闭开关后随机播放耗尽未播曲目也不触发续播
        viewModel.cyclePlayMode() // REPEAT_ONE
        viewModel.cyclePlayMode() // SHUFFLE
        assertEquals(PlayMode.SHUFFLE, viewModel.uiState.value.playMode)
        viewModel.lastPersonalFmRefillRequestAtMs = 0L
        viewModel.playedFmSongIdsInSession.addAll(fmSongs.map { it.id })
        viewModel.maybeTriggerPersonalFmInfiniteRefill(fmSongs, currentIndex = 0, isPersonalFm = true)
        assertEquals("关闭自动续播后 SHUFFLE 耗尽也不应触发预补拉", 0, refillRequests)

        // 5. 由 false -> true 且处于活跃 FM 队列（非单曲循环）时立即触发一次补拉
        viewModel.lastPersonalFmRefillRequestAtMs = 0L
        viewModel.setPersonalFmAutoAppendEnabled(true)
        assertEquals("重新开启自动续播应立即为活跃 FM 队列触发补拉", 1, refillRequests)
    }

    @Test
    fun testPersonalFmRefillSkippedInRepeatOneMode() = runTest(testDispatcher) {
        val fmSongs = (71..74).map { makeSong(it, title = "单曲循环FM$it").also(::seedPlayable) }
        var refillRequests = 0
        var tailRefillRequests = 0
        viewModel.onPersonalFmQueueNeedsRefill = { refillRequests++ }
        viewModel.onPersonalFmTailExhaustedRefill = { _, onResult ->
            tailRefillRequests++
            onResult(emptyList())
        }

        viewModel.cyclePlayMode() // REPEAT_ONE
        assertEquals(PlayMode.REPEAT_ONE, viewModel.uiState.value.playMode)

        viewModel.playSong(fmSongs.last(), fmSongs, isPersonalFm = true)
        testScheduler.advanceUntilIdle()
        viewModel.lastPersonalFmRefillRequestAtMs = 0L
        viewModel.maybeTriggerPersonalFmInfiniteRefill(
            queue = fmSongs,
            currentIndex = fmSongs.lastIndex,
            isPersonalFm = true,
            forceAtTail = true
        )
        viewModel.onTrackEnded()
        testScheduler.advanceUntilIdle()

        assertEquals("单曲循环模式下不应误触发 FM 预补拉", 0, refillRequests)
        assertEquals("单曲循环模式下不应误触发 FM 队尾续拉", 0, tailRefillRequests)
        assertEquals(fmSongs.last().id, viewModel.uiState.value.currentSong?.id)
    }

    @Test
    fun testPersonalFmTailExhaustedRefillsAndPlaysNewlyAppendedTrackOnEndAndSkipNext() = runTest(testDispatcher) {
        val initialFm = (81..83).map { makeSong(it, title = "初始FM$it").also(::seedPlayable) }
        val batch1 = (84..85).map { makeSong(it, title = "续播甲$it").also(::seedPlayable) }
        val batch2 = (86..87).map { makeSong(it, title = "续播乙$it").also(::seedPlayable) }

        var tailRefillCalls = 0
        viewModel.onPersonalFmTailExhaustedRefill = { _, onResult ->
            tailRefillCalls++
            when (tailRefillCalls) {
                1 -> onResult(batch1)
                2 -> onResult(batch2)
                else -> onResult(emptyList())
            }
        }

        // 1. 播放初始 FM 队尾曲目后自然播完：应触发队尾兜底续拉并直接续播 batch1 首曲
        viewModel.playSong(initialFm.last(), initialFm, isPersonalFm = true)
        testScheduler.advanceUntilIdle()
        assertEquals(2, viewModel.uiState.value.currentIndex)

        viewModel.onTrackEnded()
        testScheduler.advanceUntilIdle()
        val afterFirstRefill = viewModel.uiState.value
        assertEquals("onTrackEnded 在 FM 队尾应触发 1 次队尾续拉", 1, tailRefillCalls)
        assertEquals(5, afterFirstRefill.playlistQueue.size)
        assertEquals("队尾续拉成功后应无缝续播新追加的第一首", batch1.first().id, afterFirstRefill.currentSong?.id)
        assertEquals(3, afterFirstRefill.currentIndex)
        assertTrue(afterFirstRefill.isPersonalFmQueue)
        assertEquals("personal_fm", afterFirstRefill.activeQueueSourceKey)

        // 2. 切到 batch1 末首（非队尾切歌不触发队尾续拉），到达新队尾后再 skipToNext 触发第 2 次续拉
        viewModel.skipToNext()
        testScheduler.advanceUntilIdle()
        assertEquals(batch1.last().id, viewModel.uiState.value.currentSong?.id)
        assertEquals(4, viewModel.uiState.value.currentIndex)
        assertEquals("非队尾切下一首不应提前触发队尾续拉", 1, tailRefillCalls)

        viewModel.skipToNext()
        testScheduler.advanceUntilIdle()
        val afterSecondRefill = viewModel.uiState.value
        assertEquals("skipToNext 在 FM 队尾应触发第 2 次队尾续拉", 2, tailRefillCalls)
        assertEquals(7, afterSecondRefill.playlistQueue.size)
        assertEquals("skipToNext 队尾续拉应直接播放 batch2 第一首而非绕回第 0 首", batch2.first().id, afterSecondRefill.currentSong?.id)
        assertEquals(5, afterSecondRefill.currentIndex)
        assertTrue(afterSecondRefill.isPersonalFmQueue)
    }

    @Test
    fun testPersonalFmTailExhaustedGracefullyFallsBackToIndexZeroOnEmptyOrTimeout() = runTest(testDispatcher) {
        val fmSongs = (91..93).map { makeSong(it, title = "降级FM$it").also(::seedPlayable) }

        // 1. 队尾续拉返回空列表：静默降级循环回第 0 首且不弹错
        var emptyCalls = 0
        viewModel.onPersonalFmTailExhaustedRefill = { _, onResult ->
            emptyCalls++
            onResult(emptyList())
        }
        viewModel.playSong(fmSongs.last(), fmSongs, isPersonalFm = true)
        testScheduler.advanceUntilIdle()

        viewModel.onTrackEnded()
        testScheduler.advanceUntilIdle()
        assertEquals(1, emptyCalls)
        assertEquals("续拉返回空时应优雅降级循环回第 0 首", fmSongs.first().id, viewModel.uiState.value.currentSong?.id)
        assertEquals(0, viewModel.uiState.value.currentIndex)
        assertNull("降级循环不得向用户弹出错误提示", viewModel.uiState.value.error)
        assertTrue(viewModel.uiState.value.isPersonalFmQueue)

        // 2. 队尾续拉网络挂死超时（>6s）：自动超时保护并静默降级循环回第 0 首
        var timeoutCalls = 0
        viewModel.onPersonalFmTailExhaustedRefill = { _, _ ->
            timeoutCalls++
            // 故意不调用 onResult 模拟弱网挂死
        }
        viewModel.playSong(fmSongs.last(), fmSongs, isPersonalFm = true)
        testScheduler.advanceUntilIdle()

        viewModel.skipToNext()
        testScheduler.runCurrent()
        assertEquals(1, timeoutCalls)
        assertTrue("挂起等待期间 personalFmTailRefillJob 应处于活跃态", viewModel.personalFmTailRefillJob?.isActive == true)

        testScheduler.advanceTimeBy(6_100L)
        testScheduler.advanceUntilIdle()
        assertNull("超时完成后 personalFmTailRefillJob 应自动清理", viewModel.personalFmTailRefillJob)
        assertEquals("超时降级后应循环回第 0 首", fmSongs.first().id, viewModel.uiState.value.currentSong?.id)
        assertEquals(0, viewModel.uiState.value.currentIndex)
        assertNull("超时降级不得弹错中断用户", viewModel.uiState.value.error)
    }

    @Test
    fun testPersonalFmAutoAppendSwitchPersistsAcrossRestoreAndSurvivesClearQueue() = runTest(testDispatcher) {
        val fmSong = makeSong(98, title = "持久化FM").also(::seedPlayable)
        assertTrue(viewModel.uiState.value.personalFmAutoAppendEnabled)

        viewModel.setPersonalFmAutoAppendEnabled(false)
        var waitLoops = 0
        while (waitLoops < 40 && inMemoryPrefs.getBoolean("personal_fm_auto_append_enabled", true)) {
            Thread.sleep(20)
            waitLoops++
        }
        assertFalse("开关关闭状态必须持久化到 personal_fm_auto_append_enabled", inMemoryPrefs.getBoolean("personal_fm_auto_append_enabled", true))

        // 清空队列后开关值必须完整保留
        viewModel.playSong(fmSong, listOf(fmSong), isPersonalFm = true)
        testScheduler.advanceUntilIdle()
        viewModel.clearQueue()
        testScheduler.advanceUntilIdle()
        assertFalse("clearQueue() 重建状态时必须保留 personalFmAutoAppendEnabled", viewModel.uiState.value.personalFmAutoAppendEnabled)

        // 冷启动新建 ViewModel 应从 SharedPreferences 恢复为 false
        val restoredVmFalse = MusicPlayerViewModel(TestApplication(inMemoryPrefs))
        try {
            assertFalse("重建 ViewModel 应恢复持久化的关闭状态", restoredVmFalse.uiState.value.personalFmAutoAppendEnabled)
        } finally {
            runCatching {
                androidx.lifecycle.ViewModel::class.java.declaredMethods
                    .firstOrNull { it.name.startsWith("clear") }
                    ?.apply { isAccessible = true }
                    ?.invoke(restoredVmFalse)
            }
        }

        // 重新打开开关后也应持久化并可恢复
        viewModel.setPersonalFmAutoAppendEnabled(true)
        waitLoops = 0
        while (waitLoops < 40 && !inMemoryPrefs.getBoolean("personal_fm_auto_append_enabled", false)) {
            Thread.sleep(20)
            waitLoops++
        }
        assertTrue(inMemoryPrefs.getBoolean("personal_fm_auto_append_enabled", false))
        val restoredVmTrue = MusicPlayerViewModel(TestApplication(inMemoryPrefs))
        try {
            assertTrue("重建 ViewModel 应恢复持久化的开启状态", restoredVmTrue.uiState.value.personalFmAutoAppendEnabled)
        } finally {
            runCatching {
                androidx.lifecycle.ViewModel::class.java.declaredMethods
                    .firstOrNull { it.name.startsWith("clear") }
                    ?.apply { isAccessible = true }
                    ?.invoke(restoredVmTrue)
            }
        }
    }

    @Test
    fun testPersonalFmQueueRollingTrimEnforces160CapWhilePreservingCurrentTrackAndHistory() = runTest(testDispatcher) {
        val base150 = (101..250).map { makeSong(it, title = "滚动FM$it").also(::seedPlayable) }
        val extra20A = (251..270).map { makeSong(it, title = "追加A$it").also(::seedPlayable) }
        val extra20B = (271..290).map { makeSong(it, title = "追加B$it").also(::seedPlayable) }
        val extra20C = (291..310).map { makeSong(it, title = "追加C$it").also(::seedPlayable) }

        // 1. 当前播放靠近队尾（index = 148 > 40）：追加 20 首后精确裁剪队首 10 首保持 160 上限，且 currentIndex 同步减 10
        val tailAnchor = base150[148]
        viewModel.playSong(tailAnchor, base150, isPersonalFm = true)
        testScheduler.advanceUntilIdle()
        viewModel.appendPersonalFmQueueSongs(extra20A)

        val trimmedState = viewModel.uiState.value
        assertEquals("FM 队列超限时应滚动裁剪至 MAX_PERSONAL_FM_QUEUE_SIZE", MAX_PERSONAL_FM_QUEUE_SIZE, trimmedState.playlistQueue.size)
        assertEquals("裁剪后 currentSong 必须保持不变", tailAnchor.id, trimmedState.currentSong?.id)
        assertEquals("裁剪 10 首后 currentIndex 应同步递减为 138", 138, trimmedState.currentIndex)
        assertEquals(tailAnchor.id, trimmedState.playlistQueue[trimmedState.currentIndex].id)
        assertEquals("队首应从原第 11 首（index 10）开始", base150[10].id, trimmedState.playlistQueue.first().id)
        assertEquals("队尾应包含最新追加曲目", extra20A.last().id, trimmedState.playlistQueue.last().id)

        // 2. 当前播放处于前 40 首内（index = 19 <= 40）：不允许裁剪队首，完整保护回溯历史与当前曲
        val headAnchor = base150[19]
        viewModel.playSong(headAnchor, base150, isPersonalFm = true)
        testScheduler.advanceUntilIdle()
        viewModel.appendPersonalFmQueueSongs(extra20B)

        val protectedState = viewModel.uiState.value
        assertEquals("safeIdx <= 40 时不得裁剪队首", 170, protectedState.playlistQueue.size)
        assertEquals(headAnchor.id, protectedState.currentSong?.id)
        assertEquals(19, protectedState.currentIndex)
        assertEquals(headAnchor.id, protectedState.playlistQueue[protectedState.currentIndex].id)

        // 3. 当前播放处于 index = 45：最多只能裁剪 safeIdx - 40 = 5 首，保证保留至少 40 首历史
        val midAnchor = base150[45]
        viewModel.playSong(midAnchor, base150, isPersonalFm = true)
        testScheduler.advanceUntilIdle()
        viewModel.appendPersonalFmQueueSongs(extra20C)

        val midState = viewModel.uiState.value
        assertEquals("safeIdx = 45 时最多裁剪 5 首，队列长度应为 165", 165, midState.playlistQueue.size)
        assertEquals(midAnchor.id, midState.currentSong?.id)
        assertEquals("裁剪后必须保留 40 首前置历史", 40, midState.currentIndex)
        assertEquals(midAnchor.id, midState.playlistQueue[midState.currentIndex].id)
    }

    // ==================== 6. LibraryViewModel 异步最近历史与累计播放次数契约 ====================

    @Test
    fun testLibraryViewModelExposesRecentHistoryAndTotalPlayCountStateFlows() = runTest(testDispatcher) {
        val s1 = makeSong(51, title = "历史曲1")
        val s2 = makeSong(52, title = "历史曲2")
        historyRepo.add("user_core", s1)
        historyRepo.add("user_core", s2)
        listenStatsRepo.recordPlay("user_core", s1, playedMs = 90_000L)
        listenStatsRepo.recordPlay("user_core", s2, playedMs = 120_000L)

        val libVm = LibraryViewModel(accounts = accountRepo)
        libVm.refreshLocalStatsAndHistory()
        var waitLoops = 0
        while ((libVm.recentHistorySongs.value.size < 2 || libVm.totalListenPlayCount.value < 2) && waitLoops < 40) {
            Thread.sleep(25)
            testScheduler.advanceUntilIdle()
            waitLoops++
        }

        assertEquals(2, libVm.recentHistorySongs.value.size)
        assertEquals(2, libVm.totalListenPlayCount.value)
        runCatching {
            androidx.lifecycle.ViewModel::class.java.declaredMethods
                .firstOrNull { it.name.startsWith("clear") }
                ?.apply { isAccessible = true }
                ?.invoke(libVm)
        }
    }

    private class TestSessionStore : SessionStore {
        var rows = listOf(SavedAccount("user_core"))
        var activeKey: String? = "user_core"
        val sessions = mutableMapOf("user_core" to KugouSession("user_core", "token_core"))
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

    private class InMemorySharedPreferences : SharedPreferences {
        private val map = java.util.concurrent.ConcurrentHashMap<String, Any>()
        override fun getAll(): MutableMap<String, *> = map.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? = (key?.let { map[it] } as? String) ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (key?.let { map[it] } as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = (key?.let { map[it] } as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (key?.let { map[it] } as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (key?.let { map[it] } as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (key?.let { map[it] } as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = key != null && map.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = linkedMapOf<String, Any?>()
            private var clearAll = false
            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) pending[key] = values }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
            override fun clear() = apply { clearAll = true }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                if (clearAll) map.clear()
                pending.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
            }
        }
    }

    private class TestApplication(private val prefs: SharedPreferences) : Application() {
        override fun getApplicationContext(): Context = this
        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
        override fun getPackageName(): String = "com.concept.music"
    }

    private class FakePlayerHolder {
        var isPlaying = false
        var playWhenReady = false
        var playbackState = Player.STATE_READY
        var currentMediaItemIndex = 0
        val mediaItems = mutableListOf<MediaItem>()
        var currentPosition = 0L
        var duration = 210_000L
        var bufferedPosition = 0L
        var repeatMode = Player.REPEAT_MODE_OFF
        var setMediaItemCalls = 0
        val listeners = mutableListOf<Player.Listener>()

        val currentMediaItem: MediaItem?
            get() = mediaItems.getOrNull(currentMediaItemIndex)

        val player: Player = Proxy.newProxyInstance(
            Player::class.java.classLoader,
            arrayOf(Player::class.java)
        ) { proxy, method, args ->
            when (method.name) {
                "equals" -> args != null && args.isNotEmpty() && args[0] === proxy
                "isPlaying" -> isPlaying
                "getPlayWhenReady" -> playWhenReady
                "getPlaybackState" -> playbackState
                "getCurrentMediaItemIndex" -> currentMediaItemIndex
                "getCurrentMediaItem" -> currentMediaItem
                "getMediaItemCount" -> mediaItems.size
                "getMediaItemAt" -> mediaItems.getOrNull(args[0] as Int)
                "hasNextMediaItem" -> currentMediaItemIndex < mediaItems.size - 1
                "getCurrentPosition" -> currentPosition
                "getDuration" -> duration
                "getBufferedPosition" -> bufferedPosition
                "getRepeatMode" -> repeatMode
                "setRepeatMode" -> { repeatMode = args[0] as Int; null }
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
                    if (args != null && args.isNotEmpty()) currentPosition = args[0] as Long
                    null
                }
                "setMediaItem" -> {
                    val item = args[0] as MediaItem
                    setMediaItemCalls += 1
                    mediaItems.clear()
                    mediaItems.add(item)
                    currentMediaItemIndex = 0
                    if (args.size >= 2 && args[1] is Long) currentPosition = args[1] as Long
                    listeners.toList().forEach { it.onMediaItemTransition(item, Player.MEDIA_ITEM_TRANSITION_REASON_SEEK) }
                    null
                }
                "addMediaItem" -> { mediaItems.add(args[0] as MediaItem); null }
                "removeMediaItem" -> {
                    val idx = args[0] as Int
                    if (idx in mediaItems.indices) mediaItems.removeAt(idx)
                    null
                }
                "clearMediaItems" -> { mediaItems.clear(); currentMediaItemIndex = 0; null }
                "stop" -> { isPlaying = false; playWhenReady = false; null }
                "addListener" -> { listeners.add(args[0] as Player.Listener); null }
                "removeListener" -> { listeners.remove(args[0] as Player.Listener); null }
                "toString" -> "FakePlayerCoreProxy"
                "hashCode" -> 77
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
