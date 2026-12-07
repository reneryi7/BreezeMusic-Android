package com.concept.music.service

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Looper
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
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
        private const val ZERO_READ_TIMEOUT_NANOS = 1_500_000_000L // 连续 0 字节读取超过 1.5s 判定硬件异常退出
        private const val ZERO_READ_BACKOFF_MS = 20L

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

    private class RecordingSession(
        val id: Long,
        val record: AudioRecord
    ) {
        private val recordLock = Any()

        @Volatile
        var stopped: Boolean = false

        @Volatile
        private var released: Boolean = false

        /**
         * 仅发停录信号并打断阻塞的 JNI read()，绝不调用 release()，消除与工作线程 JNI read() 并发崩溃。
         */
        fun requestStop() {
            stopped = true
            synchronized(recordLock) {
                if (!released) {
                    runCatching {
                        if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                            record.stop()
                        }
                    }
                }
            }
        }

        /**
         * 由持有该句柄的工作线程（或在启动失败时由 start()）按专属引用执行幂等释放。
         */
        fun releaseOwned() {
            stopped = true
            synchronized(recordLock) {
                if (!released) {
                    released = true
                    runCatching {
                        if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                            record.stop()
                        }
                    }
                    runCatching { record.release() }
                }
            }
        }
    }

    private val recordingFlag = AtomicBoolean(false)
    private val sessionIdGen = AtomicLong(0L)
    private val lifecycleLock = Any()
    private val openLock = Any()
    private val bufferLock = Any()
    private val pcmBuffer = ByteArrayOutputStream(TARGET_SAMPLE_RATE * BYTES_PER_SAMPLE * 6)

    @Volatile
    private var activeSession: RecordingSession? = null

    @Volatile
    private var workerThread: Thread? = null

    @Volatile
    private var smoothedLevel: Float = 0f

    val isRecording: Boolean
        get() = recordingFlag.get()

    private fun isMainThread(): Boolean = runCatching {
        val mainLooper = Looper.getMainLooper()
        mainLooper != null && Looper.myLooper() == mainLooper
    }.getOrDefault(false)

    /**
     * 非阻塞快速停录信号：递增 sessionId 以立即打断耗时 openBestAudioRecord()，
     * 并对当前句柄调用 stop() + interrupt() 打断阻塞 read()，绝不在主线程执行 join() 或越权 release()。
     */
    fun signalStopNonBlocking() {
        val prevSession: RecordingSession?
        val prevThread: Thread?
        synchronized(lifecycleLock) {
            sessionIdGen.incrementAndGet()
            recordingFlag.set(false)
            prevSession = activeSession
            activeSession = null
            prevThread = workerThread
            workerThread = null
        }
        prevSession?.requestStop()
        if (prevThread != null && prevThread !== Thread.currentThread()) {
            prevThread.interrupt()
        }
        smoothedLevel = 0f
    }

    /**
     * 启动麦克风采集；成功返回 true，硬件初始化失败或被并发停录打断返回 false。
     */
    @SuppressLint("MissingPermission")
    fun start(
        onAudioLevel: (Float) -> Unit,
        onMaxDurationReached: () -> Unit,
        onHardwareError: (String) -> Unit
    ): Boolean {
        val mySessionId: Long
        val prevSession: RecordingSession?
        val prevThread: Thread?
        synchronized(lifecycleLock) {
            mySessionId = sessionIdGen.incrementAndGet()
            recordingFlag.set(false)
            prevSession = activeSession
            activeSession = null
            prevThread = workerThread
            workerThread = null
        }

        prevSession?.requestStop()
        if (prevThread != null && prevThread !== Thread.currentThread()) {
            prevThread.interrupt()
        }

        // 串行化硬件打开与启动，防止并发连点同时占用麦克风；stopAndRelease() 不等待此锁可随时递增 sessionId 打断
        synchronized(openLock) {
            if (prevThread != null && prevThread !== Thread.currentThread() && !isMainThread()) {
                runCatching { prevThread.join(250L) }
            }
            if (sessionIdGen.get() != mySessionId) {
                return false
            }

            synchronized(bufferLock) {
                pcmBuffer.reset()
            }
            smoothedLevel = 0f

            val initResult = openBestAudioRecord(mySessionId)
            if (sessionIdGen.get() != mySessionId) {
                initResult?.first?.let { rec -> runCatching { rec.release() } }
                return false
            }
            if (initResult == null) {
                onHardwareError("无法初始化麦克风，请检查系统录音权限或确认麦克风未被其他应用占用")
                return false
            }

            val (record, sampleRate, minBufBytes) = initResult
            val session = RecordingSession(id = mySessionId, record = record)

            val chunkSamples = (sampleRate / 25).coerceAtLeast(320) // ~40ms 帧粒度
            val readShorts = ShortArray(chunkSamples.coerceAtLeast(minBufBytes / 4))

            val thread = Thread({
                var hitMax = false
                var consecutiveZeroStartNs = 0L
                try {
                    while (recordingFlag.get() && !session.stopped && sessionIdGen.get() == mySessionId) {
                        val read = record.read(readShorts, 0, readShorts.size)
                        if (read > 0) {
                            consecutiveZeroStartNs = 0L
                            val energy = computeNormalizedEnergy(readShorts, read)
                            val prev = smoothedLevel
                            val alpha = if (energy > prev) 0.42f else 0.18f
                            val next = (prev + (energy - prev) * alpha).coerceIn(0f, 1f)
                            smoothedLevel = if (abs(next) < 0.002f) 0f else next
                            if (sessionIdGen.get() == mySessionId) {
                                onAudioLevel(smoothedLevel)
                            }

                            val pcmChunk = downsampleMono16BitTo8kHzBytes(readShorts, read, sampleRate)
                            var currentSize = -1
                            synchronized(bufferLock) {
                                if (sessionIdGen.get() == mySessionId) {
                                    val remain = (MAX_PCM_BYTES - pcmBuffer.size()).coerceAtLeast(0)
                                    if (remain > 0 && pcmChunk.isNotEmpty()) {
                                        pcmBuffer.write(pcmChunk, 0, minOf(remain, pcmChunk.size))
                                    }
                                    currentSize = pcmBuffer.size()
                                }
                            }
                            if (currentSize < 0) {
                                break
                            }
                            if (currentSize >= MAX_PCM_BYTES) {
                                hitMax = true
                                session.stopped = true
                                if (sessionIdGen.get() == mySessionId) {
                                    recordingFlag.set(false)
                                }
                                break
                            }
                        } else if (read == 0) {
                            if (!recordingFlag.get() || session.stopped || sessionIdGen.get() != mySessionId) {
                                break
                            }
                            val nowNs = System.nanoTime()
                            if (consecutiveZeroStartNs == 0L) {
                                consecutiveZeroStartNs = nowNs
                            } else if (nowNs - consecutiveZeroStartNs >= ZERO_READ_TIMEOUT_NANOS) {
                                session.stopped = true
                                if (sessionIdGen.get() == mySessionId) {
                                    recordingFlag.set(false)
                                    onHardwareError("麦克风长时间无音频数据输入，可能已被系统静音或其他应用占用")
                                }
                                break
                            }
                            Thread.sleep(ZERO_READ_BACKOFF_MS)
                        } else {
                            // 覆盖全部 read < 0 错误码（含 ERROR_DEAD_OBJECT(-6)、ERROR(-1)、ERROR_INVALID_OPERATION(-3)、ERROR_BAD_VALUE(-2)）
                            val stillActive = recordingFlag.get() && !session.stopped && sessionIdGen.get() == mySessionId
                            session.stopped = true
                            if (stillActive) {
                                recordingFlag.set(false)
                                val errMsg = when (read) {
                                    AudioRecord.ERROR_DEAD_OBJECT -> "音频采集通道已失效，请重新尝试识曲"
                                    else -> "音频流读取中断（错误码 $read），请重试"
                                }
                                onHardwareError(errMsg)
                            }
                            break
                        }
                    }
                } catch (_: InterruptedException) {
                    // 主动取消
                } catch (t: Throwable) {
                    val stillActive = recordingFlag.get() && !session.stopped && sessionIdGen.get() == mySessionId
                    session.stopped = true
                    if (stillActive) {
                        recordingFlag.set(false)
                        onHardwareError(t.message?.takeIf { it.isNotBlank() } ?: "录音过程中出现异常")
                    }
                } finally {
                    releaseHardwareLocked(session)
                    synchronized(lifecycleLock) {
                        if (activeSession === session) {
                            activeSession = null
                        }
                        if (workerThread === Thread.currentThread()) {
                            workerThread = null
                        }
                        if (sessionIdGen.get() == mySessionId) {
                            recordingFlag.set(false)
                        }
                    }
                    if (sessionIdGen.get() == mySessionId) {
                        smoothedLevel = 0f
                        onAudioLevel(0f)
                        if (hitMax) {
                            onMaxDurationReached()
                        }
                    }
                }
            }, "BreezeAudioRecognizeThread").apply {
                isDaemon = true
                priority = Thread.NORM_PRIORITY + 1
            }

            var startErrorMessage: String? = null
            val startedOk = synchronized(lifecycleLock) {
                if (sessionIdGen.get() != mySessionId) {
                    false
                } else {
                    try {
                        record.startRecording()
                        if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                            startErrorMessage = "麦克风启动失败，可能正被通话或其他录音应用占用"
                            false
                        } else {
                            activeSession = session
                            workerThread = thread
                            recordingFlag.set(true)
                            thread.start()
                            true
                        }
                    } catch (t: Throwable) {
                        activeSession = null
                        workerThread = null
                        recordingFlag.set(false)
                        startErrorMessage = t.message?.takeIf { it.isNotBlank() } ?: "麦克风启动异常"
                        false
                    }
                }
            }

            if (!startedOk) {
                releaseHardwareLocked(session)
                if (startErrorMessage != null && sessionIdGen.get() == mySessionId) {
                    onHardwareError(startErrorMessage!!)
                }
                return false
            }
            return true
        }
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
     * 幂等停止录音并安全通知工作线程释放麦克风资源：
     * - 立即递增 sessionId 打断耗时中的 openBestAudioRecord()；
     * - 通过 session.requestStop() + interrupt() 打断阻塞中的 read()；
     * - 仅在非主线程短暂等待工作线程自然退出；绝不在超时后对仍在 JNI read() 的句柄直接调用 release()。
     */
    fun stopAndRelease() {
        val prevSession: RecordingSession?
        val prevThread: Thread?
        synchronized(lifecycleLock) {
            sessionIdGen.incrementAndGet()
            recordingFlag.set(false)
            prevSession = activeSession
            activeSession = null
            prevThread = workerThread
            workerThread = null
        }
        prevSession?.requestStop()
        if (prevThread != null && prevThread !== Thread.currentThread()) {
            prevThread.interrupt()
            if (!isMainThread()) {
                runCatching { prevThread.join(250L) }
            }
        }
        smoothedLevel = 0f
    }

    private fun releaseHardwareLocked(expectedSession: RecordingSession) {
        expectedSession.releaseOwned()
    }

    @SuppressLint("MissingPermission")
    private fun openBestAudioRecord(expectedSessionId: Long): Triple<AudioRecord, Int, Int>? {
        for (source in CANDIDATE_AUDIO_SOURCES) {
            for (rate in CANDIDATE_SAMPLE_RATES) {
                if (sessionIdGen.get() != expectedSessionId) return null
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
                if (sessionIdGen.get() != expectedSessionId) {
                    runCatching { candidate.release() }
                    return null
                }
                if (candidate.state == AudioRecord.STATE_INITIALIZED) {
                    return Triple(candidate, rate, bufSize)
                }
                runCatching { candidate.release() }
            }
        }
        return null
    }
}
