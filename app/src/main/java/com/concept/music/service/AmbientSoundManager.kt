package com.concept.music.service

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Process
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * 「心流环境音混音舱」实时程序化 DSP 合成引擎 ([INNOV-04])
 * 无需外部音频资源文件，使用 AudioTrack + 数字信号处理滤波算法实时合成 4 路高拟真白噪音环境声，
 * 可与主播放器音乐叠加混音播放，或独立用于专注/助眠场景。
 */
enum class AmbientSoundChannel(
    val id: String,
    val title: String,
    val subtitle: String
) {
    RAIN("rain", "雨夜窗台", "柔和粉红噪底 + 屋檐細雨微脉冲"),
    VINYL("vinyl", "黑胶底噪", "温暖模拟磁带底噪 + 复古黑胶炒豆声"),
    CAMPFIRE("campfire", "林间篝火", "低频暖流烘托 + 松木火星爆裂声"),
    OCEAN("ocean", "深海潮汐", "0.12Hz 慢呼吸海浪涌动与退潮包络")
}

data class AmbientMixerState(
    val masterEnabled: Boolean = false,
    val syncWithMusic: Boolean = true,
    val rainLevel: Float = 0.45f,
    val vinylLevel: Float = 0.25f,
    val campfireLevel: Float = 0.0f,
    val oceanLevel: Float = 0.0f
) {
    val hasActiveChannel: Boolean
        get() = rainLevel > 0.01f || vinylLevel > 0.01f || campfireLevel > 0.01f || oceanLevel > 0.01f

    fun levelFor(channel: AmbientSoundChannel): Float = when (channel) {
        AmbientSoundChannel.RAIN -> rainLevel
        AmbientSoundChannel.VINYL -> vinylLevel
        AmbientSoundChannel.CAMPFIRE -> campfireLevel
        AmbientSoundChannel.OCEAN -> oceanLevel
    }
}

object AmbientSoundManager {
    // 阻塞 AudioTrack.write() 下沉至 IO 线程池，避免长期占满 Dispatchers.Default CPU 计算核
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private const val WRITE_CHUNK_SAMPLES = 4096 // 24kHz mono 16-bit = 8192B ≈ 170.7ms/写，唤醒降低 4×
    private val engineLock = Any()
    private val engineGeneration = AtomicLong(0L)
    private val focusWakeSignal = Channel<Unit>(Channel.CONFLATED)
    private var appContext: Context? = null
    private var prefs: SharedPreferences? = null

    @Volatile
    private var synthJob: Job? = null

    @Volatile
    private var savePrefsDebounceJob: Job? = null

    @Volatile
    private var activeTrack: AudioTrack? = null

    @Volatile
    private var hasStandaloneAudioFocus: Boolean = false

    @Volatile
    private var isMusicCurrentlyPlaying: Boolean = false

    @Volatile
    private var appMusicStartingUntilMs: Long = 0L

    @Volatile
    private var focusPaused: Boolean = false

    @Volatile
    private var focusDucked: Boolean = false

    @Volatile
    private var coexistWithAppMusic: Boolean = false

    private var audioFocusRequest: AudioFocusRequest? = null

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                val appMusicStarting = System.currentTimeMillis() < appMusicStartingUntilMs
                // 仅当是本应用自身播放器启动/播放导致的焦点切换时保留白噪音共存；外部应用抢焦时正常让出
                if (appMusicStarting || isMusicCurrentlyPlaying || PlaybackService.isAppPlaybackActive) {
                    focusPaused = false
                    focusDucked = false
                    requestStandaloneAudioFocusIfNeeded(false)
                    focusWakeSignal.trySend(Unit)
                } else {
                    focusPaused = true
                    focusDucked = false
                    hasStandaloneAudioFocus = false
                    focusWakeSignal.trySend(Unit)
                    setMasterEnabled(false)
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                focusPaused = true
                focusDucked = false
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                focusDucked = true
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                focusPaused = false
                focusDucked = false
                focusWakeSignal.trySend(Unit)
            }
        }
    }

    private val _state = MutableStateFlow(AmbientMixerState())
    val state = _state.asStateFlow()

    fun init(context: Context) {
        synchronized(engineLock) {
            if (prefs != null) return
            val ctx = context.applicationContext
            appContext = ctx
            val p = ctx.getSharedPreferences("concept_ambient_mixer", Context.MODE_PRIVATE)
            prefs = p
            _state.value = AmbientMixerState(
                masterEnabled = p.getBoolean("master_enabled", false),
                syncWithMusic = p.getBoolean("sync_with_music", true),
                rainLevel = p.getFloat("rain_level", 0.45f).coerceIn(0f, 1f),
                vinylLevel = p.getFloat("vinyl_level", 0.25f).coerceIn(0f, 1f),
                campfireLevel = p.getFloat("campfire_level", 0f).coerceIn(0f, 1f),
                oceanLevel = p.getFloat("ocean_level", 0f).coerceIn(0f, 1f)
            )
        }
        evaluateEngineLoop()
    }

    /**
     * 在本应用音乐播放器即将发起播放并向系统申请音频焦点前主动调用：
     * 提前放弃白噪音的独立音频焦点并标记 3 秒保护窗口，防止 ExoPlayer 抢焦触发 AUDIOFOCUS_LOSS 误杀白噪音。
     */
    fun prepareForAppMusicPlayback() {
        synchronized(engineLock) {
            appMusicStartingUntilMs = System.currentTimeMillis() + 3_000L
            requestStandaloneAudioFocusIfNeeded(false)
        }
    }

    fun onMusicPlayStateChanged(isPlaying: Boolean) {
        if (isPlaying) {
            appMusicStartingUntilMs = 0L
        }
        if (isMusicCurrentlyPlaying == isPlaying) return
        isMusicCurrentlyPlaying = isPlaying
        evaluateEngineLoop()
    }

    fun setCoexistWithAppMusic(coexist: Boolean) {
        coexistWithAppMusic = coexist
        evaluateEngineLoop()
    }

    /** 应用定时退出时静默停止环境白噪音合成与音频焦点，不篡改用户已保存的频道与总开关偏好。 */
    fun stopForAppExit() {
        synchronized(engineLock) {
            requestStandaloneAudioFocusIfNeeded(false)
            stopSynthLoopLocked()
        }
    }

    fun setMasterEnabled(enabled: Boolean) {
        _state.update { it.copy(masterEnabled = enabled) }
        savePrefs()
        evaluateEngineLoop()
    }

    fun setSyncWithMusic(sync: Boolean) {
        _state.update { it.copy(syncWithMusic = sync) }
        savePrefs()
        focusWakeSignal.trySend(Unit)
        evaluateEngineLoop()
    }

    fun setChannelLevel(channel: AmbientSoundChannel, level: Float) {
        val clamped = level.coerceIn(0f, 1f)
        _state.update { cur ->
            val updated = when (channel) {
                AmbientSoundChannel.RAIN -> cur.copy(rainLevel = clamped)
                AmbientSoundChannel.VINYL -> cur.copy(vinylLevel = clamped)
                AmbientSoundChannel.CAMPFIRE -> cur.copy(campfireLevel = clamped)
                AmbientSoundChannel.OCEAN -> cur.copy(oceanLevel = clamped)
            }
            if (clamped > 0.02f && !updated.masterEnabled) {
                updated.copy(masterEnabled = true)
            } else {
                updated
            }
        }
        scheduleDebouncedSavePrefs()
        evaluateEngineLoop()
    }

    fun applyQuickScene(sceneName: String) {
        _state.update { cur ->
            when (sceneName) {
                "rain_study" -> cur.copy(
                    masterEnabled = true,
                    rainLevel = 0.55f,
                    vinylLevel = 0.20f,
                    campfireLevel = 0.0f,
                    oceanLevel = 0.0f
                )
                "retro_vinyl" -> cur.copy(
                    masterEnabled = true,
                    rainLevel = 0.0f,
                    vinylLevel = 0.50f,
                    campfireLevel = 0.15f,
                    oceanLevel = 0.0f
                )
                "camp_night" -> cur.copy(
                    masterEnabled = true,
                    rainLevel = 0.20f,
                    vinylLevel = 0.0f,
                    campfireLevel = 0.60f,
                    oceanLevel = 0.0f
                )
                "deep_ocean" -> cur.copy(
                    masterEnabled = true,
                    rainLevel = 0.15f,
                    vinylLevel = 0.0f,
                    campfireLevel = 0.0f,
                    oceanLevel = 0.65f
                )
                else -> cur
            }
        }
        savePrefs()
        evaluateEngineLoop()
    }

    private fun requestStandaloneAudioFocusIfNeeded(standalone: Boolean) {
        synchronized(engineLock) {
            val am = appContext?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            if (standalone) {
                if (hasStandaloneAudioFocus) return
                focusPaused = false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    val req = audioFocusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build()
                        )
                        .setWillPauseWhenDucked(false)
                        .setOnAudioFocusChangeListener(focusChangeListener)
                        .build()
                        .also { audioFocusRequest = it }
                    val res = runCatching { am.requestAudioFocus(req) }.getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
                    hasStandaloneAudioFocus = res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                }
                focusWakeSignal.trySend(Unit)
            } else {
                if (hasStandaloneAudioFocus && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    audioFocusRequest?.let { req -> runCatching { am.abandonAudioFocusRequest(req) } }
                }
                hasStandaloneAudioFocus = false
                focusPaused = false
                focusDucked = false
                focusWakeSignal.trySend(Unit)
            }
        }
    }

    private fun evaluateEngineLoop() {
        synchronized(engineLock) {
            val st = _state.value
            val shouldRun = st.masterEnabled && st.hasActiveChannel && (!st.syncWithMusic || isMusicCurrentlyPlaying)
            if (shouldRun) {
                val needStandaloneFocus = !st.syncWithMusic && !isMusicCurrentlyPlaying && !coexistWithAppMusic && !PlaybackService.isAppPlaybackActive
                requestStandaloneAudioFocusIfNeeded(needStandaloneFocus)
                if (synthJob?.isActive != true) {
                    startSynthLoopLocked()
                }
            } else {
                requestStandaloneAudioFocusIfNeeded(false)
                stopSynthLoopLocked()
            }
        }
    }

    private fun stopSynthLoopLocked() {
        engineGeneration.incrementAndGet()
        val oldTrack = activeTrack
        activeTrack = null
        val oldJob = synthJob
        synthJob = null
        // 停止旧循环前主动 pause/flush/stop 打断可能阻塞在 AudioTrack.write() 的工作协程，杜绝双 AudioTrack 并发与僵尸泄漏
        oldTrack?.let { tr ->
            runCatching { tr.pause() }
            runCatching { tr.flush() }
            runCatching { tr.stop() }
        }
        oldJob?.cancel()
        focusWakeSignal.trySend(Unit)
    }

    private fun buildAudioTrack(sampleRate: Int, minBuf: Int): AudioTrack? {
        val targetBufBytes = maxOf(minBuf * 2, WRITE_CHUNK_SAMPLES * 2 * 2)
        val candidate = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(targetBufBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        setPerformanceMode(AudioTrack.PERFORMANCE_MODE_POWER_SAVING)
                    }
                }
                .build()
        }.getOrNull() ?: return null
        if (candidate.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { candidate.release() }
            return null
        }
        return candidate
    }

    private fun startSynthLoopLocked() {
        stopSynthLoopLocked()
        // 纯 JVM 单测环境无 Android Context / AudioTrack 运行时，不派生必败的硬件合成协程
        if (appContext == null) return
        val myGen = engineGeneration.incrementAndGet()
        synthJob = scope.launch {
            val sampleRate = 24000
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(2048)

            var track: AudioTrack? = null
            var deadObjectRetried = false
            var abortedByError = false
            var pausedForFocus = false
            val prevThreadPriority = runCatching { Process.getThreadPriority(Process.myTid()) }.getOrNull()
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) }

            try {
                val initialTrack = buildAudioTrack(sampleRate, minBuf)
                if (initialTrack == null) {
                    abortedByError = true
                } else {
                    track = initialTrack
                    val registered = synchronized(engineLock) {
                        if (engineGeneration.get() == myGen) {
                            activeTrack = initialTrack
                            true
                        } else {
                            false
                        }
                    }
                    if (registered) {
                        initialTrack.play()
                        val buffer = ShortArray(WRITE_CHUNK_SAMPLES)

                        var b0 = 0f
                        var b1 = 0f
                        var b2 = 0f
                        var rainLp = 0f
                        var dropEnv = 0f
                        var vinylPopEnv = 0f
                        var vinylHissLp = 0f
                        var fireRumble = 0f
                        var fireCrackEnv = 0f
                        var oceanPhase = 0.0
                        var oceanBrown = 0f
                        // 局部寄存器 XorShift32 PRNG，零虚方法调度、比 Random.nextFloat() 快 5x+
                        var rngState = (System.nanoTime().toInt() xor 0x5F3759DF).let { if (it == 0) 0x1234567 else it }
                        val inv24 = 1f / 16777216f
                        val oceanStep = (2.0 * PI * 0.11) / sampleRate
                        val oceanCosStep = kotlin.math.cos(oceanStep)
                        val oceanSinStep = kotlin.math.sin(oceanStep)

                        while (isActive && engineGeneration.get() == myGen) {
                            val s = _state.value
                            if (!s.masterEnabled || !s.hasActiveChannel || (s.syncWithMusic && !isMusicCurrentlyPlaying)) {
                                break
                            }
                            if (focusPaused && !s.syncWithMusic) {
                                if (!pausedForFocus) {
                                    pausedForFocus = true
                                    track?.let { tr -> runCatching { tr.pause() } }
                                }
                                // 纯事件挂起等待焦点恢复，彻底释放 AudioFlinger 输出通路并消除 200ms (5Hz) 忙等
                                focusWakeSignal.receive()
                                continue
                            }
                            if (pausedForFocus) {
                                pausedForFocus = false
                                track?.let { tr -> runCatching { tr.play() } }
                            }

                            val duckScale = if (focusDucked) 0.25f else 1.0f
                            val rGain = s.rainLevel * duckScale
                            val vGain = s.vinylLevel * duckScale
                            val cGain = s.campfireLevel * duckScale
                            val oGain = s.oceanLevel * duckScale
                            val rActive = rGain > 0.01f
                            val vActive = vGain > 0.01f
                            val cActive = cGain > 0.01f
                            val oActive = oGain > 0.01f
                            val needPink = rActive || oActive

                            var oCos = if (oActive) kotlin.math.cos(oceanPhase) else 1.0
                            var oSin = if (oActive) kotlin.math.sin(oceanPhase) else 0.0

                            for (i in buffer.indices) {
                                rngState = rngState xor (rngState shl 13)
                                rngState = rngState xor (rngState ushr 17)
                                rngState = rngState xor (rngState shl 5)
                                val white = ((rngState ushr 8) * inv24) * 2f - 1f

                                var pink = 0f
                                if (needPink) {
                                    b0 = 0.99765f * b0 + white * 0.0990460f
                                    b1 = 0.96300f * b1 + white * 0.2965164f
                                    b2 = 0.57000f * b2 + white * 1.0526913f
                                    pink = (b0 + b1 + b2 + white * 0.1848f) * 0.12f
                                }

                                var sample = 0f

                                if (rActive) {
                                    rainLp = rainLp * 0.82f + pink * 0.18f
                                    rngState = rngState xor (rngState shl 13)
                                    rngState = rngState xor (rngState ushr 17)
                                    rngState = rngState xor (rngState shl 5)
                                    val u = (rngState ushr 8) * inv24
                                    if (u < 0.0022f) {
                                        dropEnv = (u / 0.0022f) * 0.35f
                                    }
                                    dropEnv *= 0.96f
                                    val rainSig = rainLp * 0.85f + white * dropEnv * 0.3f
                                    sample += rainSig * rGain * 0.32f
                                }

                                if (vActive) {
                                    vinylHissLp = vinylHissLp * 0.90f + white * 0.10f
                                    rngState = rngState xor (rngState shl 13)
                                    rngState = rngState xor (rngState ushr 17)
                                    rngState = rngState xor (rngState shl 5)
                                    val u = (rngState ushr 8) * inv24
                                    if (u < 0.0009f) {
                                        vinylPopEnv = 0.45f + (u / 0.0009f) * 0.45f
                                    }
                                    vinylPopEnv *= 0.78f
                                    val vinylSig = vinylHissLp * 0.18f + (white * vinylPopEnv * 0.55f)
                                    sample += vinylSig * vGain * 0.26f
                                }

                                if (cActive) {
                                    fireRumble = (fireRumble + white * 0.04f).coerceIn(-0.6f, 0.6f) * 0.985f
                                    rngState = rngState xor (rngState shl 13)
                                    rngState = rngState xor (rngState ushr 17)
                                    rngState = rngState xor (rngState shl 5)
                                    val u = (rngState ushr 8) * inv24
                                    if (u < 0.0014f) {
                                        fireCrackEnv = 0.5f + (u / 0.0014f) * 0.5f
                                    }
                                    fireCrackEnv *= 0.91f
                                    val fireSig = fireRumble * 0.55f + (white * fireCrackEnv * 0.45f)
                                    sample += fireSig * cGain * 0.30f
                                }

                                if (oActive) {
                                    val nextCos = oCos * oceanCosStep - oSin * oceanSinStep
                                    val nextSin = oSin * oceanCosStep + oCos * oceanSinStep
                                    oCos = nextCos
                                    oSin = nextSin
                                    val waveEnv = ((oSin + 1.0) * 0.5).toFloat()
                                    val shapedEnv = 0.18f + 0.82f * (waveEnv * waveEnv)
                                    oceanBrown = (oceanBrown + pink * 0.16f).coerceIn(-0.8f, 0.8f) * 0.97f
                                    val oceanSig = (oceanBrown * 0.75f + pink * 0.25f * waveEnv) * shapedEnv
                                    sample += oceanSig * oGain * 0.35f
                                }

                                val clamped = sample.coerceIn(-0.75f, 0.75f)
                                buffer[i] = (clamped * Short.MAX_VALUE).toInt().toShort()
                            }
                            if (oActive) {
                                oceanPhase = (oceanPhase + oceanStep * buffer.size) % (2.0 * PI)
                            }

                            val currentTrack = track ?: break
                            val written = currentTrack.write(buffer, 0, buffer.size)
                            if (written < 0) {
                                if (!isActive || engineGeneration.get() != myGen) {
                                    break
                                }
                                if (written == AudioTrack.ERROR_DEAD_OBJECT && !deadObjectRetried) {
                                    deadObjectRetried = true
                                    synchronized(engineLock) {
                                        if (activeTrack === currentTrack) {
                                            activeTrack = null
                                        }
                                    }
                                    track = null
                                    runCatching { currentTrack.pause() }
                                    runCatching { currentTrack.flush() }
                                    runCatching { currentTrack.stop() }
                                    runCatching { currentTrack.release() }
                                    delay(300L)
                                    if (!isActive || engineGeneration.get() != myGen) {
                                        break
                                    }
                                    val rebuilt = buildAudioTrack(sampleRate, minBuf)
                                    if (rebuilt != null) {
                                        track = rebuilt
                                        val rebuiltRegistered = synchronized(engineLock) {
                                            if (engineGeneration.get() == myGen) {
                                                activeTrack = rebuilt
                                                true
                                            } else {
                                                false
                                            }
                                        }
                                        if (!rebuiltRegistered) {
                                            break
                                        }
                                        rebuilt.play()
                                        continue
                                    }
                                }
                                abortedByError = true
                                break
                            } else {
                                deadObjectRetried = false
                            }
                        }
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                if (engineGeneration.get() == myGen) {
                    abortedByError = true
                }
            } finally {
                if (prevThreadPriority != null) {
                    runCatching { Process.setThreadPriority(prevThreadPriority) }
                }
                val trackToRelease = track
                trackToRelease?.let { tr ->
                    runCatching { tr.pause() }
                    runCatching { tr.flush() }
                    runCatching { tr.stop() }
                    runCatching { tr.release() }
                }
                var shouldResetMaster = false
                synchronized(engineLock) {
                    if (activeTrack === trackToRelease) {
                        activeTrack = null
                    }
                    if (engineGeneration.get() == myGen) {
                        synthJob = null
                        requestStandaloneAudioFocusIfNeeded(false)
                        if (abortedByError) {
                            shouldResetMaster = true
                        }
                    }
                }
                if (shouldResetMaster) {
                    _state.update { it.copy(masterEnabled = false) }
                    savePrefs()
                }
            }
        }
    }

    private fun scheduleDebouncedSavePrefs(delayMs: Long = 250L) {
        if (prefs == null) return
        savePrefsDebounceJob?.cancel()
        savePrefsDebounceJob = scope.launch {
            delay(delayMs)
            savePrefs()
        }
    }

    private fun savePrefs() {
        savePrefsDebounceJob?.cancel()
        savePrefsDebounceJob = null
        val p = prefs ?: return
        val s = _state.value
        p.edit()
            .putBoolean("master_enabled", s.masterEnabled)
            .putBoolean("sync_with_music", s.syncWithMusic)
            .putFloat("rain_level", s.rainLevel)
            .putFloat("vinyl_level", s.vinylLevel)
            .putFloat("campfire_level", s.campfireLevel)
            .putFloat("ocean_level", s.oceanLevel)
            .apply()
    }
}
