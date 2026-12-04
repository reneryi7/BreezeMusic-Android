package com.concept.music.service

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * 端侧听歌识曲 PCM 录音与实时能量采集引擎：
 * - 目标严格锁定酷狗指纹网关格式：8000 Hz · 单声道 · 16-bit Signed Little-Endian PCM；
 * - 优先原生 8000 Hz 采集；若设备麦克风不支持 8000 Hz，自动回退 16000 Hz / 44100 Hz 并执行端侧抗混叠均值降采样；
 * - 内存严格封顶 12 秒（192 KB），支持运行期无阻塞读取累计 PCM 快照以执行 3.5s/6.5s/9.5s/12s 流式递进识别；
 * - 全程无本地录音文件落盘，支持幂等停止与零泄漏硬件释放。
 */
class AudioRecognitionRecorder {

    companion object {
        const val TARGET_SAMPLE_RATE = 8_000
        const val BYTES_PER_SAMPLE = 2
        const val MAX_RECORD_SECONDS = 12
        const val MAX_PCM_BYTES = TARGET_SAMPLE_RATE * BYTES_PER_SAMPLE * MAX_RECORD_SECONDS

        private val CANDIDATE_SAMPLE_RATES = intArrayOf(8_000, 16_000, 44_100)
        // 遵循 Android CDD 规范：优先选用 VOICE_RECOGNITION（100Hz–4kHz 平坦频响，避免激进通话降噪与 AGC 破坏音乐频谱），不支持时回退 MIC
        internal val CANDIDATE_AUDIO_SOURCES = intArrayOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC
        )

        /**
         * 将 16-bit Signed Little-Endian 单声道 PCM 按盒式抗混叠均值降采样至目标 8000 Hz，
         * 输出为标准 Little-Endian 字节数组（每采样 2 字节）。
         */
        internal fun downsampleMono16BitTo8kHzBytes(
            samples: ShortArray,
            sampleCount: Int,
            sourceSampleRate: Int
        ): ByteArray {
            val safeCount = sampleCount.coerceIn(0, samples.size)
            if (safeCount <= 0) return ByteArray(0)
            if (sourceSampleRate <= TARGET_SAMPLE_RATE) {
                return shortsToLittleEndianBytes(samples, safeCount)
            }
            // 最常见的 16kHz -> 8kHz (2:1) 整数快速路径：纯加法右移零浮点转换
            if (sourceSampleRate == TARGET_SAMPLE_RATE * 2) {
                val outCount = (safeCount ushr 1).coerceAtLeast(1)
                val out = ByteArray(outCount * 2)
                var i = 0
                while (i < outCount) {
                    val s0 = samples[i shl 1].toInt()
                    val s1 = if ((i shl 1) + 1 < safeCount) samples[(i shl 1) + 1].toInt() else s0
                    val avg = (s0 + s1) shr 1
                    out[i shl 1] = (avg and 0xFF).toByte()
                    out[(i shl 1) + 1] = ((avg ushr 8) and 0xFF).toByte()
                    i++
                }
                return out
            }
            val ratio = sourceSampleRate.toDouble() / TARGET_SAMPLE_RATE.toDouble()
            val outCount = (safeCount / ratio).toInt().coerceAtLeast(1)
            val out = ByteArray(outCount * 2)
            for (i in 0 until outCount) {
                val start = (i * ratio).toInt().coerceIn(0, safeCount - 1)
                val end = (((i + 1) * ratio).toInt()).coerceIn(start + 1, safeCount)
                var sum = 0L
                for (j in start until end) {
                    sum += samples[j].toLong()
                }
                val avg = (sum / (end - start)).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                out[i * 2] = (avg and 0xFF).toByte()
                out[i * 2 + 1] = ((avg ushr 8) and 0xFF).toByte()
            }
            return out
        }

        internal fun shortsToLittleEndianBytes(samples: ShortArray, count: Int): ByteArray {
            val safeCount = count.coerceIn(0, samples.size)
            val out = ByteArray(safeCount * 2)
            for (i in 0 until safeCount) {
                val v = samples[i].toInt()
                out[i * 2] = (v and 0xFF).toByte()
                out[i * 2 + 1] = ((v ushr 8) and 0xFF).toByte()
            }
            return out
        }

        /**
         * 计算 16-bit PCM 音频帧的感知归一化能量（0f..1f），供声波涟漪 120fps 顺滑驱动。
         */
        internal fun computeNormalizedEnergy(samples: ShortArray, sampleCount: Int): Float {
            val safeCount = sampleCount.coerceIn(0, samples.size)
            if (safeCount <= 0) return 0f
            // 整数 Long 平方和累加，循环外仅做一次浮点除法，零重复除法与转换
            var sumSqLong = 0L
            for (i in 0 until safeCount) {
                val v = samples[i].toLong()
                sumSqLong += v * v
            }
            val rms = sqrt(sumSqLong.toDouble() / (safeCount.toDouble() * 1073741824.0))
            if (rms <= 1e-5) return 0f
            // 将 -54 dBFS .. -6 dBFS 线性映射至 0f .. 1f，兼顾轻声与大声场景
            val db = 20.0 * log10(rms)
            return ((db + 54.0) / 48.0).toFloat().coerceIn(0f, 1f)
        }
    }

    private val recordingFlag = AtomicBoolean(false)
    private val bufferLock = Any()
    private val pcmBuffer = ByteArrayOutputStream(TARGET_SAMPLE_RATE * BYTES_PER_SAMPLE * 6)

    @Volatile
    private var activeRecord: AudioRecord? = null

    @Volatile
    private var workerThread: Thread? = null

    @Volatile
    private var smoothedLevel: Float = 0f

    val isRecording: Boolean
        get() = recordingFlag.get()

    /**
     * 启动麦克风采集；成功返回 true，硬件初始化失败返回 false。
     */
    @SuppressLint("MissingPermission")
    fun start(
        onAudioLevel: (Float) -> Unit,
        onMaxDurationReached: () -> Unit,
        onHardwareError: (String) -> Unit
    ): Boolean {
        stopAndRelease()
        synchronized(bufferLock) {
            pcmBuffer.reset()
        }
        smoothedLevel = 0f

        val initResult = openBestAudioRecord()
        if (initResult == null) {
            onHardwareError("无法初始化麦克风，请检查系统录音权限或确认麦克风未被其他应用占用")
            return false
        }
        val (record, sampleRate, minBufBytes) = initResult
        activeRecord = record

        try {
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                runCatching { record.release() }
                activeRecord = null
                onHardwareError("麦克风启动失败，可能正被通话或其他录音应用占用")
                return false
            }
        } catch (t: Throwable) {
            runCatching { record.release() }
            activeRecord = null
            onHardwareError(t.message?.takeIf { it.isNotBlank() } ?: "麦克风启动异常")
            return false
        }

        recordingFlag.set(true)
        val chunkSamples = (sampleRate / 25).coerceAtLeast(320) // ~40ms 帧粒度
        val readShorts = ShortArray(chunkSamples.coerceAtLeast(minBufBytes / 4))

        val thread = Thread({
            var hitMax = false
            try {
                while (recordingFlag.get()) {
                    val read = record.read(readShorts, 0, readShorts.size)
                    if (read > 0) {
                        val energy = computeNormalizedEnergy(readShorts, read)
                        val prev = smoothedLevel
                        val alpha = if (energy > prev) 0.42f else 0.18f
                        val next = (prev + (energy - prev) * alpha).coerceIn(0f, 1f)
                        smoothedLevel = if (abs(next) < 0.002f) 0f else next
                        onAudioLevel(smoothedLevel)

                        val pcmChunk = downsampleMono16BitTo8kHzBytes(readShorts, read, sampleRate)
                        var currentSize: Int
                        synchronized(bufferLock) {
                            val remain = (MAX_PCM_BYTES - pcmBuffer.size()).coerceAtLeast(0)
                            if (remain > 0 && pcmChunk.isNotEmpty()) {
                                pcmBuffer.write(pcmChunk, 0, minOf(remain, pcmChunk.size))
                            }
                            currentSize = pcmBuffer.size()
                        }
                        if (currentSize >= MAX_PCM_BYTES) {
                            hitMax = true
                            recordingFlag.set(false)
                            break
                        }
                    } else if (read == AudioRecord.ERROR_INVALID_OPERATION || read == AudioRecord.ERROR_BAD_VALUE) {
                        recordingFlag.set(false)
                        onHardwareError("音频流读取中断，请重试")
                        break
                    }
                }
            } catch (_: InterruptedException) {
                // 主动取消
            } catch (t: Throwable) {
                if (recordingFlag.get()) {
                    recordingFlag.set(false)
                    onHardwareError(t.message ?: "录音过程中出现异常")
                }
            } finally {
                releaseHardwareLocked()
                onAudioLevel(0f)
                if (hitMax) {
                    onMaxDurationReached()
                }
            }
        }, "BreezeAudioRecognizeThread").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY + 1
        }
        workerThread = thread
        thread.start()
        return true
    }

    /**
     * 读取当前已录制的 8000Hz 16-bit 单声道 PCM 字节快照（线程安全，不打断正在进行的录音）
     */
    fun snapshotPcmBytes(): ByteArray = synchronized(bufferLock) {
        pcmBuffer.toByteArray()
    }

    /**
     * 当前累计有效录制时长（毫秒）
     */
    fun recordedDurationMs(): Long = synchronized(bufferLock) {
        (pcmBuffer.size().toLong() * 1000L) / (TARGET_SAMPLE_RATE * BYTES_PER_SAMPLE)
    }

    /**
     * 幂等停止录音并立即释放系统麦克风资源
     */
    fun stopAndRelease() {
        recordingFlag.set(false)
        val rec = activeRecord
        if (rec != null) {
            runCatching {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
            }
        }
        val t = workerThread
        workerThread = null
        if (t != null && t !== Thread.currentThread()) {
            t.interrupt()
            runCatching { t.join(250L) }
        }
        releaseHardwareLocked()
        smoothedLevel = 0f
    }

    @Synchronized
    private fun releaseHardwareLocked() {
        val rec = activeRecord
        activeRecord = null
        if (rec != null) {
            runCatching {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
            }
            runCatching { rec.release() }
        }
    }

    @SuppressLint("MissingPermission")
    private fun openBestAudioRecord(): Triple<AudioRecord, Int, Int>? {
        for (source in CANDIDATE_AUDIO_SOURCES) {
            for (rate in CANDIDATE_SAMPLE_RATES) {
                val minBuf = AudioRecord.getMinBufferSize(
                    rate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                if (minBuf <= 0) continue
                val bufSize = (minBuf * 2).coerceAtLeast(rate / 2)
                val candidate = runCatching {
                    AudioRecord(
                        source,
                        rate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        bufSize
                    )
                }.getOrNull() ?: continue
                if (candidate.state == AudioRecord.STATE_INITIALIZED) {
                    return Triple(candidate, rate, bufSize)
                }
                runCatching { candidate.release() }
            }
        }
        return null
    }
}
