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
 * 2. **24-bit Hi-Res 源码精度保障**：对 `PCM_16 / PCM_24 / PCM_32 / PCM_FLOAT` 声明 `SINK_FORMAT_SUPPORTED_DIRECTLY`，
 *    使 `FfmpegAudioRenderer.shouldOutputFloat()` 返回 `true` 保留 24-bit 完整动态精度；
 * 3. **用户态 USB 硬件独占激活态**：
 *    - `configure()` 内直接切换 DAC 采样率与 AltSetting，切歌无需重建 ExoPlayer；
 *    - `handleBuffer()` 仅做只读律动遥测（零字节修改 PCM），通过 DirectByteBuffer 零拷贝写入 C++ SPSC RingBuffer；
 *    - `getCurrentPositionUs()` 基于原生已完成 USB 帧数构建单调高精度硬件时钟，驱动 KRC 逐字歌词零偏移。
 */
@OptIn(UnstableApi::class)
class UsbRoutingAudioSink(
    private val delegate: DefaultAudioSink,
    private val isUsbExclusiveReadyProvider: () -> Boolean = { UsbHostExclusiveSession.isSessionOpenAndReady() },
    private val onTrackFormatConfigured: ((sampleRateHz: Int, media3PcmEncoding: Int) -> Unit)? = null
) : AudioSink {

    @Volatile
    private var usbActiveForConfig: Boolean = false

    private var listener: AudioSink.Listener? = null
    private var audioAttributes: AudioAttributes = AudioAttributes.DEFAULT
    private var playbackParameters: PlaybackParameters = PlaybackParameters.DEFAULT
    private var skipSilenceEnabled: Boolean = false
    private var configuredSampleRateHz: Int = 48_000
    private var configuredEncoding: Int = C.ENCODING_PCM_16BIT
    private var configuredChannels: Int = 2
    private var configuredNativeSampleRateHz: Int = 48_000

    private var startPresentationTimeUs: Long = C.TIME_UNSET
    private var lastReportedPositionUs: Long = 0L
    private var endOfStreamSignaled: Boolean = false
    private var isPlayingUsb: Boolean = false
    private var lastTelemetrySyncMs: Long = 0L

    private val statsScratch = LongArray(UsbDacNativeBridge.STATS_ARRAY_SIZE)
    private var directStagingBuffer: ByteBuffer? = null
    private val rhythmSampler = UsbReadOnlyRhythmSampler()

    val isCurrentlyRoutingToUsb: Boolean
        get() = usbActiveForConfig

    private fun shouldPreferUsbPath(): Boolean = isUsbExclusiveReadyProvider()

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
        // 非独占态：完整委托 DefaultAudioSink（其已开启 enableFloatOutput = true 保留 24-bit 精度与熄屏 Offload）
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

        if (shouldPreferUsbPath() && MimeTypes.AUDIO_RAW == inputFormat.sampleMimeType) {
            val nativeCfg = UsbHostExclusiveSession.configureStream(sr, enc, ch)
            if (nativeCfg.isSuccess) {
                // 若此前处于默认 AudioTrack 路径，静默复位避免占用音频焦点/残留 AudioTrack
                if (!usbActiveForConfig) {
                    runCatching { delegate.pause(); delegate.flush() }
                }
                usbActiveForConfig = true
                configuredSampleRateHz = sr
                configuredNativeSampleRateHz = nativeCfg.sampleRateHz.takeIf { it > 0 } ?: sr
                configuredEncoding = enc
                configuredChannels = ch
                startPresentationTimeUs = C.TIME_UNSET
                lastReportedPositionUs = 0L
                endOfStreamSignaled = false
                rhythmSampler.reset()
                onTrackFormatConfigured?.invoke(sr, enc)
                return
            }
            // DAC 硬件拒绝此极端格式时平滑回落 DefaultAudioSink，保障绝对不断播
        }

        if (usbActiveForConfig) {
            UsbHostExclusiveSession.stopStream()
            usbActiveForConfig = false
        }
        delegate.configure(inputFormat, specifiedBufferSize, outputChannels)
    }

    override fun play() {
        if (!usbActiveForConfig) {
            delegate.play()
            return
        }
        isPlayingUsb = true
        UsbHostExclusiveSession.startStream()
    }

    override fun pause() {
        if (!usbActiveForConfig) {
            delegate.pause()
            return
        }
        isPlayingUsb = false
        UsbHostExclusiveSession.pauseStream()
    }

    override fun handleDiscontinuity() {
        if (!usbActiveForConfig) {
            delegate.handleDiscontinuity()
            return
        }
        startPresentationTimeUs = C.TIME_UNSET
        lastReportedPositionUs = 0L
    }

    override fun handleBuffer(
        buffer: ByteBuffer,
        presentationTimeUs: Long,
        encodedAccessUnitCount: Int
    ): Boolean {
        if (!usbActiveForConfig) {
            return delegate.handleBuffer(buffer, presentationTimeUs, encodedAccessUnitCount)
        }
        val remaining = buffer.remaining()
        if (remaining <= 0) return true

        if (startPresentationTimeUs == C.TIME_UNSET) {
            startPresentationTimeUs = presentationTimeUs.coerceAtLeast(0L)
            lastReportedPositionUs = startPresentationTimeUs
        }

        // 只读采集律动遥测，零字节修改 PCM，保证 120Hz 律动背景在 USB 独占下照常跟随节拍
        if (AudioRhythmTelemetry.telemetrySamplingEnabled) {
            rhythmSampler.sampleReadOnly(buffer, configuredEncoding, configuredChannels, configuredSampleRateHz)
        }

        val consumed: Int = if (buffer.isDirect) {
            UsbHostExclusiveSession.writeDirectBuffer(buffer, buffer.position(), remaining)
        } else {
            val staging = ensureDirectStagingBuffer(remaining)
            staging.clear()
            val savedPos = buffer.position()
            staging.put(buffer)
            buffer.position(savedPos)
            UsbHostExclusiveSession.writeDirectBuffer(staging, 0, remaining)
        }

        if (consumed < 0) {
            // 硬件热拔出或严重总线故障（如 -ENODEV）：安全通知会话并避免崩溃
            UsbHostExclusiveSession.onNativeDeviceFaulted(consumed)
            usbActiveForConfig = false
            isPlayingUsb = false
            buffer.position(buffer.limit())
            return true
        }

        if (consumed > 0) {
            buffer.position((buffer.position() + consumed).coerceAtMost(buffer.limit()))
        }
        return !buffer.hasRemaining()
    }

    override fun getCurrentPositionUs(sourceEnded: Boolean): Long {
        if (!usbActiveForConfig) {
            return delegate.getCurrentPositionUs(sourceEnded)
        }
        if (startPresentationTimeUs == C.TIME_UNSET) {
            return AudioSink.CURRENT_POSITION_NOT_SET
        }
        val ok = UsbHostExclusiveSession.readStreamStatsInto(statsScratch)
        if (!ok) {
            return lastReportedPositionUs
        }
        val framesCompleted = statsScratch[1].coerceAtLeast(0L)
        val underruns = statsScratch[2].coerceAtLeast(0L)
        val asyncActive = statsScratch[4] != 0L
        val faulted = statsScratch[5] != 0L
        val errCode = statsScratch[6].toInt()

        if (faulted) {
            UsbHostExclusiveSession.onNativeDeviceFaulted(errCode)
            usbActiveForConfig = false
            isPlayingUsb = false
            return lastReportedPositionUs
        }

        val nowMs = System.currentTimeMillis()
        if (nowMs - lastTelemetrySyncMs >= 500L) {
            lastTelemetrySyncMs = nowMs
            UsbHostExclusiveSession.syncRuntimeTelemetry(asyncActive, underruns)
        }

        val computed = computeMonotonicUsbPositionUs(
            startPresentationTimeUs = startPresentationTimeUs,
            framesCompleted = framesCompleted,
            sampleRateHz = configuredNativeSampleRateHz,
            previousPositionUs = lastReportedPositionUs
        )
        lastReportedPositionUs = computed
        return computed
    }

    override fun playToEndOfStream() {
        if (!usbActiveForConfig) {
            delegate.playToEndOfStream()
            return
        }
        endOfStreamSignaled = true
    }

    override fun isEnded(): Boolean {
        if (!usbActiveForConfig) {
            return delegate.isEnded()
        }
        return endOfStreamSignaled && !hasPendingData()
    }

    override fun hasPendingData(): Boolean {
        if (!usbActiveForConfig) {
            return delegate.hasPendingData()
        }
        if (!UsbHostExclusiveSession.readStreamStatsInto(statsScratch)) {
            return false
        }
        val submitted = statsScratch[0]
        val completed = statsScratch[1]
        val ringBuffered = statsScratch[3]
        val faulted = statsScratch[5] != 0L
        return !faulted && (ringBuffered > 0L || submitted > completed)
    }

    override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
        this.playbackParameters = playbackParameters
        delegate.setPlaybackParameters(playbackParameters)
    }

    override fun getPlaybackParameters(): PlaybackParameters {
        // USB 硬件独占下恒定 1.0x 原速 Bit-Perfect 输出，确保硬件时钟推进速率与 ExoPlayer 一致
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
        // 硬件独占路径不经软件数字增益衰减，保证 100% Bit-Perfect（由 DAC 硬件 Feature Unit 控制音量）
        delegate.setVolume(volume)
    }

    override fun flush() {
        if (usbActiveForConfig) {
            UsbHostExclusiveSession.flushStream()
            startPresentationTimeUs = C.TIME_UNSET
            lastReportedPositionUs = 0L
            endOfStreamSignaled = false
            isPlayingUsb = false
            rhythmSampler.reset()
        } else {
            delegate.flush()
        }
    }

    override fun reset() {
        if (usbActiveForConfig) {
            UsbHostExclusiveSession.stopStream()
            usbActiveForConfig = false
            startPresentationTimeUs = C.TIME_UNSET
            lastReportedPositionUs = 0L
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

    private fun ensureDirectStagingBuffer(minBytes: Int): ByteBuffer {
        val cur = directStagingBuffer
        if (cur != null && cur.capacity() >= minBytes) return cur
        val nextCap = maxOf(minBytes, 16_384)
        return ByteBuffer.allocateDirect(nextCap).order(ByteOrder.LITTLE_ENDIAN).also {
            directStagingBuffer = it
        }
    }

    companion object {
        /**
         * 纯函数单调硬件音频时钟计算（供单元测试与运行时共用）：
         * 保证 USB ISO URB 回收间隔内时钟严格单调不倒退，彻底消除 ExoPlayer `UnexpectedDiscontinuityException`。
         */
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

    fun sampleReadOnly(buf: ByteBuffer, encoding: Int, channels: Int, sampleRate: Int) {
        val bps = when (encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> 2
        }
        val frameSize = bps * channels.coerceAtLeast(1)
        val basePos = buf.position()
        val totalFrames = (buf.limit() - basePos) / frameSize
        if (totalFrames <= 0) return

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
