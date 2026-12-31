package com.concept.music.service.usb

import android.media.AudioDeviceInfo
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.AuxEffectInfo
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.audio.AudioOffloadSupport
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import com.concept.music.service.AudioRhythmTelemetry
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sqrt

/**
 * 零开销可切换 Media3 `AudioSink` 路由器（`UsbRoutingAudioSink`）：
 * 1. **非 USB 独占态（99% 常规听歌场景）**：单次 `@Volatile Boolean` 判定直通 `DefaultAudioSink`，
 *    零拷贝、零缓冲、零锁、零额外线程，完整保留 64-bit DSP、双轨交叉淡变与熄屏 Audio Offload；
 * 2. **完整 Media3 `play() -> configure() / flush() -> handleBuffer()` 生命周期状态机**：
 *    持久化 `playRequested` 标志，彻底根治 `FfmpegAudioRenderer.onStarted()` 早于 `configure()` 调用 `play()`
 *    导致原生引擎 `isPlaying_` 停留在 `false` 永远输出全零静音包的致命 Bug；
 * 3. **全 Deck 换槽无缝门控**：仅当前主 Deck (`isDeckPrimaryProvider() == true`) 路由至 USB DAC，
 *    `DualDeckCrossfadePlayer` 乒乓换槽后新主 Deck 仍具备完整 USB 硬件独占能力；
 * 4. **硬件切流失败安全归还**：若原生 `configureStream()` 返回负错误码，立即回调归还内核 `snd-usb-audio` 驱动，
 *    再交由 `delegate.configure()` 恢复系统出声，绝不落入无声死锁。
 */
@OptIn(UnstableApi::class)
class UsbRoutingAudioSink(
    private val delegate: DefaultAudioSink,
    private val deckSlotId: Int = 0,
    private val isDeckPrimaryProvider: () -> Boolean = { true },
    private val isUsbExclusiveReadyProvider: () -> Boolean = { UsbHostExclusiveSession.isSessionOpenAndReady() },
    private val configureStreamAction: (sampleRateHz: Int, media3Encoding: Int, channels: Int) -> NativeUsbStreamConfig = { sr, enc, ch ->
        UsbHostExclusiveSession.configureStream(sr, enc, ch)
    },
    private val startStreamAction: () -> Int = { UsbHostExclusiveSession.startStream() },
    private val pauseStreamAction: () -> Int = { UsbHostExclusiveSession.pauseStream() },
    private val flushStreamAction: () -> Int = { UsbHostExclusiveSession.flushStream() },
    private val stopStreamAction: () -> Int = { UsbHostExclusiveSession.stopStream() },
    private val writeDirectBufferAction: (ByteBuffer, Int, Int) -> Int = { buf, off, len ->
        UsbHostExclusiveSession.writeDirectBuffer(buf, off, len)
    },
    private val readStreamStatsAction: (LongArray) -> Boolean = { out ->
        UsbHostExclusiveSession.readStreamStatsInto(out)
    },
    private val setPlayerVolumeAction: (Float) -> Unit = { gain ->
        UsbHostExclusiveSession.setPlayerVolume(gain)
    },
    private val onStreamConfigureFailedAction: (statusCode: Int, sampleRateHz: Int) -> Unit = { code, sr ->
        UsbHostExclusiveSession.onStreamConfigureFailed(code, sr)
    },
    private val onNativeDeviceFaultedAction: (errorCode: Int) -> Unit = { code ->
        UsbHostExclusiveSession.onNativeDeviceFaulted(code)
    },
    private val onTrackFormatConfigured: ((sampleRateHz: Int, media3PcmEncoding: Int) -> Unit)? = null
) : AudioSink {

    @Volatile
    private var usbActiveForConfig: Boolean = false

    /** 故障隔离标志：硬件热拔或总线错误后，在重新 configure()/reset() 前绝不向未配置的 delegate 转发帧，根除崩溃 */
    @Volatile
    private var usbFaultedForConfig: Boolean = false

    /** 严格对齐 Media3 `DefaultAudioSink.playing` 语义，跨越 `play() -> configure() / flush()` 生命周期持久保存 */
    @Volatile
    private var playRequested: Boolean = false

    private var listener: AudioSink.Listener? = null
    private var audioAttributes: AudioAttributes = AudioAttributes.DEFAULT
    private var playbackParameters: PlaybackParameters = PlaybackParameters.DEFAULT
    private var skipSilenceEnabled: Boolean = false
    private var playerVolumeGain: Float = 1.0f
    private var configuredSampleRateHz: Int = 48_000
    private var configuredEncoding: Int = C.ENCODING_PCM_16BIT
    private var configuredChannels: Int = 2
    private var configuredNativeSampleRateHz: Int = 48_000

    private var startPresentationTimeUs: Long = C.TIME_UNSET
    private var clockBaseFramesCompleted: Long = 0L
    private var lastReportedPositionUs: Long = 0L
    private var positionAdvancingSignaled: Boolean = false
    private var endOfStreamSignaled: Boolean = false
    private var isPlayingUsb: Boolean = false
    private var lastTelemetrySyncMs: Long = 0L

    private val statsScratch = LongArray(UsbDacNativeBridge.STATS_ARRAY_SIZE)
    private var directStagingBuffer: ByteBuffer? = null
    private val rhythmSampler = UsbReadOnlyRhythmSampler()

    val isCurrentlyRoutingToUsb: Boolean
        get() = usbActiveForConfig

    internal val isPlayRequestedState: Boolean
        get() = playRequested

    private fun shouldPreferUsbPath(): Boolean = isDeckPrimaryProvider() && isUsbExclusiveReadyProvider()

    override fun setListener(listener: AudioSink.Listener) {
        this.listener = listener
        delegate.setListener(listener)
    }

    override fun setPlayerId(playerId: PlayerId?) {
        delegate.setPlayerId(playerId)
    }

    override fun setClock(clock: Clock) {
        delegate.setClock(clock)
    }

    override fun supportsFormat(format: Format): Boolean {
        return getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED
    }

    override fun getFormatSupport(format: Format): Int {
        if (shouldPreferUsbPath()) {
            // 用户态 USB DAC 独占仅接收未压缩 PCM（自动禁止压缩 Audio Offload），且所有高精度 PCM 均直通不降位深
            if (MimeTypes.AUDIO_RAW == format.sampleMimeType &&
                format.channelCount in 1..8 &&
                format.sampleRate in 8_000..768_000 &&
                (format.pcmEncoding == C.ENCODING_PCM_16BIT ||
                    format.pcmEncoding == C.ENCODING_PCM_24BIT ||
                    format.pcmEncoding == C.ENCODING_PCM_32BIT ||
                    format.pcmEncoding == C.ENCODING_PCM_FLOAT)
            ) {
                return AudioSink.SINK_FORMAT_SUPPORTED_DIRECTLY
            }
            return AudioSink.SINK_FORMAT_UNSUPPORTED
        }
        return delegate.getFormatSupport(format)
    }

    override fun getFormatOffloadSupport(format: Format): AudioOffloadSupport {
        if (shouldPreferUsbPath()) {
            return AudioOffloadSupport.DEFAULT_UNSUPPORTED
        }
        return delegate.getFormatOffloadSupport(format)
    }

    override fun configure(inputFormat: Format, specifiedBufferSize: Int, outputChannels: IntArray?) {
        val sr = inputFormat.sampleRate.takeIf { it > 0 } ?: 48_000
        val enc = inputFormat.pcmEncoding.takeIf { it != Format.NO_VALUE } ?: C.ENCODING_PCM_16BIT
        val ch = inputFormat.channelCount.takeIf { it > 0 } ?: 2
        usbFaultedForConfig = false

        if (shouldPreferUsbPath() && MimeTypes.AUDIO_RAW == inputFormat.sampleMimeType) {
            val nativeCfg = configureStreamAction(sr, enc, ch)
            if (nativeCfg.isSuccess) {
                if (!usbActiveForConfig) {
                    runCatching { delegate.pause(); delegate.flush() }
                }
                usbActiveForConfig = true
                configuredSampleRateHz = sr
                configuredNativeSampleRateHz = nativeCfg.sampleRateHz.takeIf { it > 0 } ?: sr
                configuredEncoding = enc
                configuredChannels = ch
                startPresentationTimeUs = C.TIME_UNSET
                clockBaseFramesCompleted = 0L
                lastReportedPositionUs = 0L
                positionAdvancingSignaled = false
                endOfStreamSignaled = false
                rhythmSampler.reset()
                setPlayerVolumeAction(playerVolumeGain)
                // 若 ExoPlayer 渲染器已在 onStarted() 中提前调用过 play()，立即拉起原生播放态，绝不静默发送全零包
                if (playRequested) {
                    isPlayingUsb = true
                    startStreamAction()
                } else {
                    isPlayingUsb = false
                }
                UsbHostExclusiveSession.recordSinkTelemetry(deckSlotId, playRequested, nonZeroBuffer = false)
                onTrackFormatConfigured?.invoke(sr, enc)
                return
            }

            // 硬件切流或首包 URB 提交失败：立即释放独占并归还 snd-usb-audio；
            // 先上报当前曲目采样率避免熔断器漏记，并置 usbFaultedForConfig=true 施压暂停消费，
            // 等待 UsbExclusiveAudioManager 检测到内核 USB 声卡回归并绑定 preferredDevice 后统一热重绑出声，杜绝短暂扬声器公放漏音！
            usbActiveForConfig = false
            usbFaultedForConfig = true
            isPlayingUsb = false
            onTrackFormatConfigured?.invoke(sr, enc)
            onStreamConfigureFailedAction(nativeCfg.status, sr)
            return
        } else if (usbActiveForConfig) {
            stopStreamAction()
            usbActiveForConfig = false
            isPlayingUsb = false
        }

        delegate.configure(inputFormat, specifiedBufferSize, outputChannels)
        if (playRequested) {
            delegate.play()
        }
    }

    override fun play() {
        playRequested = true
        if (usbFaultedForConfig) return
        if (!usbActiveForConfig) {
            delegate.play()
            return
        }
        isPlayingUsb = true
        startStreamAction()
        UsbHostExclusiveSession.recordSinkTelemetry(deckSlotId, playRequested = true, nonZeroBuffer = false)
    }

    override fun pause() {
        playRequested = false
        if (usbFaultedForConfig) return
        if (!usbActiveForConfig) {
            delegate.pause()
            return
        }
        isPlayingUsb = false
        pauseStreamAction()
        UsbHostExclusiveSession.recordSinkTelemetry(deckSlotId, playRequested = false, nonZeroBuffer = false)
    }

    override fun handleDiscontinuity() {
        if (usbFaultedForConfig) return
        if (!usbActiveForConfig) {
            delegate.handleDiscontinuity()
            return
        }
        // 同格式无缝切歌不经 flush() 时，必须以当前已提交帧 (framesSubmitted = statsScratch[0]) 作为新段时钟基准，
        // 避免旧曲仍残留在环形缓冲/在飞 URB 中的 ~200ms 音频完成时导致新曲时钟与歌词瞬间前跳，并清除旧曲 EOS 标志
        clockBaseFramesCompleted = if (readStreamStatsAction(statsScratch)) {
            maxOf(statsScratch[0], statsScratch[1]).coerceAtLeast(0L)
        } else {
            0L
        }
        startPresentationTimeUs = C.TIME_UNSET
        lastReportedPositionUs = 0L
        positionAdvancingSignaled = false
        endOfStreamSignaled = false
    }

    override fun handleBuffer(
        buffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int
    ): Boolean {
        if (usbFaultedForConfig) {
            // 故障/切流等待内核驱动归还期施加背压返回 false，保持当前播放位置不吞帧，杜绝数百倍速播完误跳下一首
            return false
        }
        if (!usbActiveForConfig) {
            return delegate.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        }
        val remaining = buffer.remaining()
        if (remaining <= 0) return true

        // 新数据到达即退出旧曲 EOS 态，并确保 Seek/flush 后若仍处于 playRequested 则立即恢复推流
        endOfStreamSignaled = false
        if (playRequested && !isPlayingUsb) {
            isPlayingUsb = true
            startStreamAction()
        }

        if (startPresentationTimeUs == C.TIME_UNSET) {
            startPresentationTimeUs = presentationTimeUs.coerceAtLeast(0L)
            lastReportedPositionUs = startPresentationTimeUs
        }

        val startPos = buffer.position()
        val consumed: Int = if (buffer.isDirect) {
            writeDirectBufferAction(buffer, startPos, remaining)
        } else {
            val staging = ensureDirectStagingBuffer(remaining)
            staging.clear()
            staging.put(buffer)
            buffer.position(startPos)
            writeDirectBufferAction(staging, 0, remaining)
        }

        if (consumed < 0) {
            usbFaultedForConfig = true
            usbActiveForConfig = false
            isPlayingUsb = false
            onNativeDeviceFaultedAction(consumed)
            return false
        }

        if (consumed > 0) {
            // 仅对本次实际被消费的字节区间做非零探查与律动遥测，彻底消除背压重试期重复采样浪费与波形失真
            val hasNonZero = probeBufferNonZeroReadOnly(buffer, startPos, consumed)
            UsbHostExclusiveSession.recordSinkTelemetry(deckSlotId, playRequested, nonZeroBuffer = hasNonZero)
            if (AudioRhythmTelemetry.telemetrySamplingEnabled) {
                rhythmSampler.sampleReadOnly(buffer, startPos, consumed, configuredEncoding, configuredChannels, configuredSampleRateHz)
            }
            if (!positionAdvancingSignaled && playRequested) {
                positionAdvancingSignaled = true
                runCatching { listener?.onPositionAdvancing(System.currentTimeMillis()) }
            }
            buffer.position((startPos + consumed).coerceAtMost(buffer.limit()))
        }
        return !buffer.hasRemaining()
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        if (usbFaultedForConfig) {
            return lastReportedPositionUs
        }
        if (!usbActiveForConfig) {
            return delegate.getCurrentPositionUs(sourceEnded)
        }
        if (startPresentationTimeUs == C.TIME_UNSET) {
            return AudioSink.CURRENT_POSITION_NOT_SET
        }
        val ok = readStreamStatsAction(statsScratch)
        if (!ok) {
            return lastReportedPositionUs
        }
        val framesCompleted = statsScratch[1].coerceAtLeast(0L)
        val underruns = statsScratch[2].coerceAtLeast(0L)
        val asyncActive = statsScratch[4] != 0L
        val faulted = statsScratch[5] != 0L
        val errCode = statsScratch[6].toInt()

        if (faulted) {
            usbFaultedForConfig = true
            usbActiveForConfig = false
            isPlayingUsb = false
            onNativeDeviceFaultedAction(errCode)
            return lastReportedPositionUs
        }

        val nowMs = System.currentTimeMillis()
        if (nowMs - lastTelemetrySyncMs >= 500L) {
            lastTelemetrySyncMs = nowMs
            UsbHostExclusiveSession.syncRuntimeTelemetry(asyncActive, underruns)
        }

        val relativeCompleted = (framesCompleted - clockBaseFramesCompleted).coerceAtLeast(0L)
        val computed = computeMonotonicUsbPositionUs(
            startPresentationTimeUs = startPresentationTimeUs,
            framesCompleted = relativeCompleted,
            sampleRateHz = configuredNativeSampleRateHz,
            previousPositionUs = lastReportedPositionUs
        )
        lastReportedPositionUs = computed
        return computed
    }

    override fun playToEndOfStream() {
        if (usbFaultedForConfig) {
            endOfStreamSignaled = true
            return
        }
        if (!usbActiveForConfig) {
            delegate.playToEndOfStream()
            return
        }
        if (playRequested && !isPlayingUsb) {
            isPlayingUsb = true
            startStreamAction()
        }
        endOfStreamSignaled = true
    }

    override fun isEnded(): Boolean {
        if (usbFaultedForConfig) {
            return endOfStreamSignaled
        }
        if (!usbActiveForConfig) {
            return delegate.isEnded()
        }
        return endOfStreamSignaled && !hasPendingData()
    }

    override fun hasPendingData(): Boolean {
        if (usbFaultedForConfig) {
            return false
        }
        if (!usbActiveForConfig) {
            return delegate.hasPendingData()
        }
        if (!readStreamStatsAction(statsScratch)) {
            return false
        }
        val ringBuffered = statsScratch[3]
        val faulted = statsScratch[5] != 0L
        // 优先使用原生精确在飞音频帧计数 (statsScratch[12])：即便个别 ISO 包异常也不会造成 submitted>completed 歌尾永久卡死
        val framesInFlight = statsScratch[12].coerceAtLeast(0L)
        return !faulted && (ringBuffered > 0L || framesInFlight > 0L)
    }

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        this.playbackParameters = playbackParameters
        delegate.setPlaybackParameters(playbackParameters)
    }

    override fun getPlaybackParameters(): PlaybackParameters {
        return if (usbActiveForConfig) PlaybackParameters.DEFAULT else delegate.playbackParameters
    }

    override fun setSkipSilenceEnabled(skipSilenceEnabled: Boolean) {
        this.skipSilenceEnabled = skipSilenceEnabled
        delegate.setSkipSilenceEnabled(skipSilenceEnabled)
    }

    override fun getSkipSilenceEnabled(): Boolean {
        return if (usbActiveForConfig) false else delegate.skipSilenceEnabled
    }

    override fun setAudioAttributes(audioAttributes: AudioAttributes) {
        this.audioAttributes = audioAttributes
        delegate.setAudioAttributes(audioAttributes)
    }

    override fun getAudioAttributes(): AudioAttributes? {
        return if (usbActiveForConfig) audioAttributes else delegate.audioAttributes
    }

    override fun setAudioSessionId(audioSessionId: Int) {
        delegate.setAudioSessionId(audioSessionId)
    }

    override fun setAuxEffectInfo(auxEffectInfo: AuxEffectInfo) {
        delegate.setAuxEffectInfo(auxEffectInfo)
    }

    override fun setPreferredDevice(audioDeviceInfo: AudioDeviceInfo?) {
        delegate.setPreferredDevice(audioDeviceInfo)
    }

    override fun setOutputStreamOffsetUs(outputStreamOffsetUs: Long) {
        delegate.setOutputStreamOffsetUs(outputStreamOffsetUs)
    }

    override fun enableTunnelingV21() {
        delegate.enableTunnelingV21()
    }

    override fun disableTunneling() {
        delegate.disableTunneling()
    }

    override fun setOffloadMode(offloadMode: Int) {
        delegate.setOffloadMode(if (shouldPreferUsbPath()) AudioSink.OFFLOAD_MODE_DISABLED else offloadMode)
    }

    override fun setOffloadDelayPadding(delayInFrames: Int, paddingInFrames: Int) {
        delegate.setOffloadDelayPadding(delayInFrames, paddingInFrames)
    }

    override fun setVolume(volume: Float) {
        val safe = if (volume.isFinite()) volume.coerceIn(0f, 1f) else 1f
        playerVolumeGain = safe
        if (usbActiveForConfig) {
            setPlayerVolumeAction(safe)
        }
        delegate.setVolume(safe)
    }

    override fun flush() {
        if (usbFaultedForConfig) {
            startPresentationTimeUs = C.TIME_UNSET
            clockBaseFramesCompleted = 0L
            lastReportedPositionUs = 0L
            positionAdvancingSignaled = false
            endOfStreamSignaled = false
            isPlayingUsb = false
            rhythmSampler.reset()
            return
        }
        if (usbActiveForConfig) {
            flushStreamAction()
            startPresentationTimeUs = C.TIME_UNSET
            clockBaseFramesCompleted = 0L
            lastReportedPositionUs = 0L
            positionAdvancingSignaled = false
            endOfStreamSignaled = false
            // 注意：绝不清空 playRequested！Media3 Seek 时只 flush 不重调 play()，
            // 首帧到达 handleBuffer() 时会依据 playRequested 重新拉起 startStreamAction()
            isPlayingUsb = false
            rhythmSampler.reset()
        } else {
            delegate.flush()
        }
    }

    override fun reset() {
        playRequested = false
        usbFaultedForConfig = false
        if (usbActiveForConfig) {
            stopStreamAction()
            usbActiveForConfig = false
            startPresentationTimeUs = C.TIME_UNSET
            clockBaseFramesCompleted = 0L
            lastReportedPositionUs = 0L
            positionAdvancingSignaled = false
            endOfStreamSignaled = false
            isPlayingUsb = false
            directStagingBuffer = null
            rhythmSampler.reset()
        }
        delegate.reset()
    }

    override fun release() {
        reset()
        delegate.release()
    }

    private fun probeBufferNonZeroReadOnly(buf: ByteBuffer, startPos: Int, length: Int): Boolean {
        val rem = length.coerceAtMost(buf.limit() - startPos)
        if (rem <= 0) return false
        val p0 = startPos
        val p1 = startPos + rem / 3
        val p2 = startPos + (rem * 2) / 3
        val p3 = (startPos + rem - 1).coerceAtLeast(startPos)
        return buf.get(p0).toInt() != 0 ||
            buf.get(p1).toInt() != 0 ||
            buf.get(p2).toInt() != 0 ||
            buf.get(p3).toInt() != 0
    }

    private fun ensureDirectStagingBuffer(minBytes: Int): ByteBuffer {
        val cur = directStagingBuffer
        if (cur != null && cur.capacity() >= minBytes) return cur
        val nextCap = maxOf(minBytes, 16_384)
        return ByteBuffer.allocateDirect(nextCap).order(ByteOrder.LITTLE_ENDIAN).also {
            directStagingBuffer = it
        }
    }

    companion object {
        internal fun computeMonotonicUsbPositionUs(
            startPresentationTimeUs: Long,
            framesCompleted: Long,
            sampleRateHz: Int,
            previousPositionUs: Long
        ): Long {
            if (startPresentationTimeUs == C.TIME_UNSET || sampleRateHz <= 0) {
                return previousPositionUs.coerceAtLeast(0L)
            }
            val safeFrames = framesCompleted.coerceAtLeast(0L)
            val playedUs = (safeFrames * 1_000_000L) / sampleRateHz.toLong()
            val candidate = startPresentationTimeUs + playedUs
            return maxOf(candidate, previousPositionUs.coerceAtLeast(0L))
        }
    }
}

/**
 * 轻量只读音频律动遥测采样器（用于 USB 用户态独占路径，绝不改动 ByteBuffer 任何字节与指针状态）。
 */
private class UsbReadOnlyRhythmSampler {
    private var lpBass = 0f
    private var lpMid = 0f
    private var smoothBass = 0f
    private var smoothMid = 0f
    private var smoothHigh = 0f
    private var prevBass = 0f
    private var beatImpulse = 0f
    private val binsScratch = FloatArray(10)

    fun reset() {
        lpBass = 0f
        lpMid = 0f
        smoothBass = 0f
        smoothMid = 0f
        smoothHigh = 0f
        prevBass = 0f
        beatImpulse = 0f
    }

    fun sampleReadOnly(buf: ByteBuffer, startPos: Int, length: Int, encoding: Int, channels: Int, sampleRate: Int) {
        val bps = when (encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> 2
        }
        val frameSize = bps * channels.coerceAtLeast(1)
        val clampedLen = length.coerceAtMost(buf.limit() - startPos)
        val totalFrames = clampedLen / frameSize
        if (totalFrames <= 0) return
        val basePos = startPos

        val savedOrder = buf.order()
        if (savedOrder != ByteOrder.LITTLE_ENDIAN) {
            buf.order(ByteOrder.LITTLE_ENDIAN)
        }
        try {
            val stride = (totalFrames / 64).coerceAtLeast(1)
            val sr = sampleRate.coerceIn(8_000, 384_000)
            val alphaBass = ((2.0 * PI * 130.0 * stride) / sr).coerceIn(0.02, 0.45).toFloat()
            val alphaMid = ((2.0 * PI * 1800.0 * stride) / sr).coerceIn(0.08, 0.75).toFloat()

            var sumBassSq = 0f
            var sumMidSq = 0f
            var sumHighSq = 0f
            var count = 0
            var curLpBass = lpBass
            var curLpMid = lpMid

            var frameIdx = 0
            while (frameIdx < totalFrames) {
                val pos = basePos + frameIdx * frameSize
                val sL = readSampleNormalized(buf, pos, encoding)
                val sR = if (channels >= 2) readSampleNormalized(buf, pos + bps, encoding) else sL
                val mono = (sL + sR) * 0.5f

                curLpBass += alphaBass * (mono - curLpBass)
                curLpMid += alphaMid * (mono - curLpMid)
                val b = curLpBass
                val m = curLpMid - curLpBass
                val h = mono - curLpMid

                sumBassSq += b * b
                sumMidSq += m * m
                sumHighSq += h * h
                count++
                frameIdx += stride
            }

            lpBass = if (curLpBass.isFinite()) curLpBass else 0f
            lpMid = if (curLpMid.isFinite()) curLpMid else 0f
            if (count <= 0) return

            val rawBass = (sqrt((sumBassSq / count).coerceAtLeast(0f)) * 4.2f).let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0f }
            val rawMid = (sqrt((sumMidSq / count).coerceAtLeast(0f)) * 4.8f).let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0f }
            val rawHigh = (sqrt((sumHighSq / count).coerceAtLeast(0f)) * 6.5f).let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0f }

            smoothBass += (if (rawBass > smoothBass) 0.42f else 0.14f) * (rawBass - smoothBass)
            smoothMid += (if (rawMid > smoothMid) 0.38f else 0.16f) * (rawMid - smoothMid)
            smoothHigh += (if (rawHigh > smoothHigh) 0.45f else 0.18f) * (rawHigh - smoothHigh)

            val bassDelta = (rawBass - prevBass).coerceAtLeast(0f)
            prevBass = rawBass * 0.7f + prevBass * 0.3f
            beatImpulse = if (bassDelta > 0.06f) {
                (beatImpulse * 0.5f + bassDelta * 2.6f).coerceIn(0f, 1f)
            } else {
                (beatImpulse * 0.84f).coerceAtLeast(0f)
            }

            AudioRhythmTelemetry.bassEnergy = smoothBass
            AudioRhythmTelemetry.midEnergy = smoothMid
            AudioRhythmTelemetry.highEnergy = smoothHigh
            AudioRhythmTelemetry.overallLevel = (smoothBass * 0.45f + smoothMid * 0.35f + smoothHigh * 0.20f).coerceIn(0f, 1f)
            AudioRhythmTelemetry.beatImpulse = beatImpulse
            AudioRhythmTelemetry.limiterGainReductionDb = 0f
            AudioRhythmTelemetry.lastUpdateMs = System.currentTimeMillis()

            binsScratch[0] = (smoothBass * 0.95f + beatImpulse * 0.15f).coerceIn(0f, 1f)
            binsScratch[1] = (smoothBass * 1.02f + beatImpulse * 0.12f).coerceIn(0f, 1f)
            binsScratch[2] = (smoothBass * 0.72f + smoothMid * 0.32f).coerceIn(0f, 1f)
            binsScratch[3] = (smoothBass * 0.38f + smoothMid * 0.65f).coerceIn(0f, 1f)
            binsScratch[4] = (smoothMid * 0.92f).coerceIn(0f, 1f)
            binsScratch[5] = (smoothMid * 1.00f).coerceIn(0f, 1f)
            binsScratch[6] = (smoothMid * 0.75f + smoothHigh * 0.30f).coerceIn(0f, 1f)
            binsScratch[7] = (smoothMid * 0.42f + smoothHigh * 0.64f).coerceIn(0f, 1f)
            binsScratch[8] = (smoothHigh * 0.92f).coerceIn(0f, 1f)
            binsScratch[9] = (smoothHigh * 0.78f).coerceIn(0f, 1f)
            AudioRhythmTelemetry.updateBins(binsScratch)
        } finally {
            if (savedOrder != ByteOrder.LITTLE_ENDIAN) {
                buf.order(savedOrder)
            }
        }
    }

    private fun readSampleNormalized(buf: ByteBuffer, pos: Int, encoding: Int): Float = when (encoding) {
        C.ENCODING_PCM_16BIT -> buf.getShort(pos).toFloat() / 32768f
        C.ENCODING_PCM_24BIT -> {
            val b0 = buf.get(pos).toInt() and 0xFF
            val b1 = buf.get(pos + 1).toInt() and 0xFF
            val b2 = buf.get(pos + 2).toInt()
            ((b2 shl 16) or (b1 shl 8) or b0).toFloat() / 8388608f
        }
        C.ENCODING_PCM_32BIT -> (buf.getInt(pos).toDouble() / 2147483648.0).toFloat()
        C.ENCODING_PCM_FLOAT -> {
            val f = buf.getFloat(pos)
            if (f.isFinite()) f.coerceIn(-1f, 1f) else 0f
        }
        else -> buf.getShort(pos).toFloat() / 32768f
    }
}
