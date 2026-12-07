package com.concept.music.ui.viewmodel

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.concept.music.data.kugou.AudioMatchCandidate
import com.concept.music.data.kugou.recognizeAudioPcm
import com.concept.music.data.repository.RecognizedSongRecord
import com.concept.music.data.vip.VipManager
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionType
import com.concept.music.service.AudioRecognitionRecorder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

enum class AudioRecognizePhase {
    IDLE,
    PERMISSION_REQUIRED,
    PERMISSION_DISABLED_IN_APP,
    LISTENING,
    MATCHING,
    MATCHED,
    NO_MATCH,
    ERROR
}

@Immutable
data class AudioRecognizeUiState(
    val phase: AudioRecognizePhase = AudioRecognizePhase.IDLE,
    val elapsedMs: Long = 0L,
    val maxDurationMs: Long = AudioRecognitionRecorder.MAX_RECORD_SECONDS * 1_000L,
    val statusHint: String = "轻点声纹按钮，开始聆听周围旋律",
    val subHint: String = "请将手机靠近音源，保持周围相对清晰",
    val candidates: List<AudioMatchCandidate> = emptyList(),
    val serverTimeMs: Int = 0,
    val errorMessage: String = "",
    val recentHistory: List<RecognizedSongRecord> = emptyList()
) {
    val bestMatch: AudioMatchCandidate?
        get() = candidates.firstOrNull()

    val isRecognizingActive: Boolean
        get() = phase == AudioRecognizePhase.LISTENING || phase == AudioRecognizePhase.MATCHING
}

/**
 * 听歌识曲状态机与流式分段匹配调度器：
 * - 录音期间在 3.6s / 6.6s / 9.6s 自动静默发起同一 fpid 会话递进匹配，命中高分结果即刻停录出歌；
 * - 实时音量振幅通过独立 [audioLevelFlow] 派发，避免 25fps RMS 采样触发整页重组；
 * - 严格在退出页面、切后台或 ViewModel 销毁时释放系统麦克风资源。
 */
class AudioRecognizeViewModel : ViewModel() {

    companion object {
        private const val MIN_MANUAL_MATCH_MS = 2_200L
        internal const val PROGRESSIVE_EARLY_STOP_CONFIDENCE = 68
        private val PROGRESSIVE_CHECKPOINTS_MS = longArrayOf(3_600L, 6_600L, 9_600L)
    }

    private val recorder = AudioRecognitionRecorder()
    private val recorderMutex = Mutex()
    private val recorderIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sessionSeq = AtomicLong(0L)
    private val activeSessionFpid = AtomicLong(0L)
    private val matchInFlight = AtomicBoolean(false)

    private var startJob: Job? = null
    private var timerJob: Job? = null
    private var matchJob: Job? = null

    private val _uiState = MutableStateFlow(AudioRecognizeUiState())
    val uiState: StateFlow<AudioRecognizeUiState> = _uiState.asStateFlow()

    private val _audioLevelFlow = MutableStateFlow(0f)
    val audioLevelFlow: StateFlow<Float> = _audioLevelFlow.asStateFlow()

    // 独立高频 12.5Hz 计时流，与主 uiState 解耦以消除录制期间整页 1320 行重组
    private val _elapsedMsFlow = MutableStateFlow(0L)
    val elapsedMsFlow: StateFlow<Long> = _elapsedMsFlow.asStateFlow()

    init {
        viewModelScope.launch {
            VipManager.recognizeHistoryRepo.records.collect { records ->
                _uiState.update { it.copy(recentHistory = records) }
            }
        }
        // 将磁盘历史首次水合下沉至 Dispatchers.IO，杜绝构造 ViewModel 阻塞主线程
        viewModelScope.launch(Dispatchers.IO) {
            val loaded = runCatching { VipManager.recognizeHistoryRepo.get() }.getOrDefault(emptyList())
            _uiState.update { cur ->
                if (cur.recentHistory == loaded) cur else cur.copy(recentHistory = loaded)
            }
        }
    }

    fun resetPermissionRequiredToIdle() {
        _uiState.update { state ->
            if (state.phase == AudioRecognizePhase.PERMISSION_REQUIRED) {
                state.copy(
                    phase = AudioRecognizePhase.IDLE,
                    elapsedMs = 0L,
                    statusHint = "轻点声纹按钮，开始聆听周围旋律",
                    subHint = "请将手机靠近音源，保持周围相对清晰",
                    errorMessage = ""
                )
            } else {
                state
            }
        }
    }

    fun markPermissionRequired(message: String = "需要麦克风录音权限，用于临时采集周围旋律进行曲库比对") {
        stopListeningInternal(resetToIdle = false)
        _uiState.update {
            it.copy(
                phase = AudioRecognizePhase.PERMISSION_REQUIRED,
                elapsedMs = 0L,
                statusHint = "需要麦克风权限",
                subHint = message,
                errorMessage = ""
            )
        }
    }

    fun markDisabledInAppPermission() {
        stopListeningInternal(resetToIdle = false)
        _uiState.update {
            it.copy(
                phase = AudioRecognizePhase.PERMISSION_DISABLED_IN_APP,
                elapsedMs = 0L,
                statusHint = "麦克风拾音开关已关闭",
                subHint = "您已在「设置 → 权限管理」关闭了听歌识曲麦克风权限，重新开启后即可使用",
                errorMessage = ""
            )
        }
    }

    fun startListening() {
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.MICROPHONE_RECOGNITION)) {
            markDisabledInAppPermission()
            return
        }
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.NETWORK_ACCESS)) {
            stopListeningInternal(resetToIdle = false)
            _uiState.update {
                it.copy(
                    phase = AudioRecognizePhase.ERROR,
                    statusHint = "网络访问已关闭",
                    subHint = "请先在「设置 → 权限管理」中开启网络访问权限",
                    errorMessage = "已关闭「网络访问与网络状态检测」权限"
                )
            }
            return
        }

        // 先打断旧会话并递增 sessionSeq，避免连点重入与主线程同步 join() 阻塞
        startJob?.cancel()
        startJob = null
        timerJob?.cancel()
        timerJob = null
        matchJob?.cancel()
        matchJob = null
        val currentSession = sessionSeq.incrementAndGet()
        val fpid = System.currentTimeMillis()
        activeSessionFpid.set(fpid)
        matchInFlight.set(false)
        recorder.signalStopNonBlocking()
        _audioLevelFlow.value = 0f
        _elapsedMsFlow.value = 0L

        _uiState.update {
            it.copy(
                phase = AudioRecognizePhase.LISTENING,
                elapsedMs = 0L,
                statusHint = "正在聆听周围旋律…",
                subHint = "请将手机靠近音源，保持环境清晰",
                candidates = emptyList(),
                serverTimeMs = 0,
                errorMessage = ""
            )
        }

        startJob = viewModelScope.launch {
            val hardwareErrorReported = AtomicBoolean(false)
            val started = withContext(Dispatchers.IO) {
                recorderMutex.withLock {
                    if (sessionSeq.get() != currentSession) {
                        return@withLock false
                    }
                    recorder.start(
                        onAudioLevel = { level ->
                            if (sessionSeq.get() == currentSession) {
                                _audioLevelFlow.value = level
                            }
                        },
                        onMaxDurationReached = {
                            viewModelScope.launch {
                                if (sessionSeq.get() == currentSession && _uiState.value.phase == AudioRecognizePhase.LISTENING) {
                                    val fullPcm = recorder.snapshotPcmBytes()
                                    triggerFinalMatch(currentSession, fpid, fullPcm)
                                }
                            }
                        },
                        onHardwareError = { errMsg ->
                            hardwareErrorReported.set(true)
                            viewModelScope.launch {
                                if (sessionSeq.get() == currentSession) {
                                    stopListeningInternal(resetToIdle = false)
                                    _uiState.update {
                                        it.copy(
                                            phase = AudioRecognizePhase.ERROR,
                                            statusHint = "麦克风启动受阻",
                                            subHint = errMsg,
                                            errorMessage = errMsg
                                        )
                                    }
                                }
                            }
                        }
                    )
                }
            }

            if (sessionSeq.get() != currentSession) return@launch
            if (!started) {
                if (!hardwareErrorReported.get()) {
                    _uiState.update { state ->
                        if (state.phase == AudioRecognizePhase.LISTENING) {
                            state.copy(
                                phase = AudioRecognizePhase.ERROR,
                                elapsedMs = 0L,
                                statusHint = "麦克风启动受阻",
                                subHint = "未能初始化麦克风录音，请重试或检查录音权限",
                                errorMessage = "未能初始化麦克风录音"
                            )
                        } else {
                            state
                        }
                    }
                }
                return@launch
            }

            val startTimeMs = System.currentTimeMillis()
            val triggeredCheckpoints = BooleanArray(PROGRESSIVE_CHECKPOINTS_MS.size)
            val maxMs = AudioRecognitionRecorder.MAX_RECORD_SECONDS * 1_000L

            timerJob = viewModelScope.launch {
                while (isActive && sessionSeq.get() == currentSession && recorder.isRecording) {
                    val elapsed = (System.currentTimeMillis() - startTimeMs).coerceIn(0L, maxMs)
                    _elapsedMsFlow.value = elapsed
                    val hint = when {
                        elapsed < 3_600L -> "正在聆听周围旋律…"
                        elapsed < 6_600L -> "正在提取声纹特征…"
                        elapsed < 9_600L -> "正在精准比对曲库…"
                        else -> "正在进行深度识别…"
                    }
                    val cur = _uiState.value
                    if (cur.phase == AudioRecognizePhase.LISTENING && cur.statusHint != hint) {
                        _uiState.update { state ->
                            if (state.phase == AudioRecognizePhase.LISTENING && state.statusHint != hint) {
                                state.copy(statusHint = hint)
                            } else {
                                state
                            }
                        }
                    }

                    for (i in PROGRESSIVE_CHECKPOINTS_MS.indices) {
                        if (!triggeredCheckpoints[i] && elapsed >= PROGRESSIVE_CHECKPOINTS_MS[i]) {
                            triggeredCheckpoints[i] = true
                            if (matchInFlight.compareAndSet(false, true)) {
                                val snapshot = recorder.snapshotPcmBytes()
                                launchProgressiveMatch(currentSession, fpid, snapshot)
                            }
                        }
                    }
                    delay(80L)
                }
            }
        }
    }

    /**
     * 用户在拾音中途主动点击“立即识别”或“停止”
     */
    fun finishEarlyAndMatch(): Boolean {
        val state = _uiState.value
        if (state.phase != AudioRecognizePhase.LISTENING) return false
        val recordedMs = recorder.recordedDurationMs()
        if (recordedMs < MIN_MANUAL_MATCH_MS) {
            return false
        }
        val currentSession = sessionSeq.get()
        val sessionFpid = activeSessionFpid.get().takeIf { it > 0L } ?: System.currentTimeMillis()
        val pcm = recorder.snapshotPcmBytes()
        startJob?.cancel()
        startJob = null
        timerJob?.cancel()
        timerJob = null
        stopRecorderInBackground(expectedSession = currentSession)
        _audioLevelFlow.value = 0f
        triggerFinalMatch(currentSession, sessionFpid, pcm)
        return true
    }

    fun stopListening(resetToIdle: Boolean = true) {
        stopListeningInternal(resetToIdle = resetToIdle)
    }

    fun removeHistoryRecord(record: RecognizedSongRecord) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { VipManager.recognizeHistoryRepo.removeRecord(record) }
        }
    }

    fun clearHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { VipManager.recognizeHistoryRepo.clear() }
        }
    }

    private fun stopRecorderInBackground(expectedSession: Long) {
        recorder.signalStopNonBlocking()
        recorderIoScope.launch {
            recorderMutex.withLock {
                if (sessionSeq.get() == expectedSession) {
                    recorder.stopAndRelease()
                }
            }
        }
    }

    private fun launchProgressiveMatch(sessionId: Long, fpid: Long, pcmBytes: ByteArray) {
        if (pcmBytes.size < 16_000) {
            matchInFlight.set(false)
            return
        }
        matchJob?.cancel()
        matchJob = viewModelScope.launch {
            try {
                val resp = VipManager.music.recognizeAudioPcm(pcmBytes = pcmBytes, fpid = fpid)
                if (sessionSeq.get() != sessionId) return@launch
                val topConfidence = resp.candidates.firstOrNull()?.confidencePercent ?: 0
                if (resp.candidates.isNotEmpty() && topConfidence >= PROGRESSIVE_EARLY_STOP_CONFIDENCE) {
                    onMatchedSuccess(sessionId, resp.candidates, resp.serverTimeMs)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                // 分段探测遇瞬时抖动静默忽略，等待下一轮或最终完整 12 秒提交
            } finally {
                matchInFlight.set(false)
            }
        }
    }

    private fun triggerFinalMatch(sessionId: Long, fpid: Long, pcmBytes: ByteArray) {
        if (sessionSeq.get() != sessionId) return
        startJob?.cancel()
        startJob = null
        timerJob?.cancel()
        timerJob = null
        // 必须在任何早退分支之前先取消在途分段匹配并复位 matchInFlight，防旧结果覆写 NO_MATCH
        matchJob?.cancel()
        matchJob = null
        matchInFlight.set(false)
        stopRecorderInBackground(expectedSession = sessionId)
        _audioLevelFlow.value = 0f

        if (pcmBytes.size < 16_000) {
            _uiState.update {
                it.copy(
                    phase = AudioRecognizePhase.NO_MATCH,
                    statusHint = "声音片段过短",
                    subHint = "未采集到足够清晰的音乐信号，请靠近音源再试一次"
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                phase = AudioRecognizePhase.MATCHING,
                statusHint = "正在最终匹配曲库…",
                subHint = "即将揭晓识别结果"
            )
        }

        matchJob = viewModelScope.launch {
            try {
                val resp = VipManager.music.recognizeAudioPcm(pcmBytes = pcmBytes, fpid = fpid)
                if (sessionSeq.get() != sessionId) return@launch
                if (resp.candidates.isNotEmpty()) {
                    onMatchedSuccess(sessionId, resp.candidates, resp.serverTimeMs)
                } else {
                    _uiState.update {
                        it.copy(
                            phase = AudioRecognizePhase.NO_MATCH,
                            statusHint = "暂未识别到匹配歌曲",
                            subHint = "环境嘈杂、人声干扰或纯清唱可能影响声纹命中，建议靠近扬声器重试",
                            candidates = emptyList(),
                            serverTimeMs = resp.serverTimeMs
                        )
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                if (sessionSeq.get() != sessionId) return@launch
                val msg = t.message?.takeIf { it.isNotBlank() } ?: "网络连接异常，请稍后重试"
                _uiState.update {
                    it.copy(
                        phase = AudioRecognizePhase.ERROR,
                        statusHint = "识别暂时失败",
                        subHint = msg,
                        errorMessage = msg
                    )
                }
            }
        }
    }

    private fun onMatchedSuccess(
        sessionId: Long,
        candidates: List<AudioMatchCandidate>,
        serverTimeMs: Int
    ) {
        if (sessionSeq.get() != sessionId) return
        startJob?.cancel()
        startJob = null
        timerJob?.cancel()
        timerJob = null
        stopRecorderInBackground(expectedSession = sessionId)
        _audioLevelFlow.value = 0f

        val top = candidates.firstOrNull()
        if (top != null) {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching {
                    VipManager.recognizeHistoryRepo.addRecord(
                        song = top.song,
                        confidencePercent = top.confidencePercent
                    )
                }
            }
        }
        _uiState.update {
            it.copy(
                phase = AudioRecognizePhase.MATCHED,
                candidates = candidates,
                serverTimeMs = serverTimeMs,
                statusHint = "识别成功",
                subHint = if (candidates.size > 1) "为你找到 ${candidates.size} 个匹配版本" else "已精准锁定曲库原声",
                errorMessage = ""
            )
        }
    }

    private fun stopListeningInternal(resetToIdle: Boolean) {
        val stopSeq = sessionSeq.incrementAndGet()
        activeSessionFpid.set(0L)
        startJob?.cancel()
        startJob = null
        timerJob?.cancel()
        timerJob = null
        matchJob?.cancel()
        matchJob = null
        matchInFlight.set(false)
        stopRecorderInBackground(expectedSession = stopSeq)
        _audioLevelFlow.value = 0f
        if (resetToIdle) {
            _elapsedMsFlow.value = 0L
            _uiState.update { state ->
                if (state.phase == AudioRecognizePhase.LISTENING || state.phase == AudioRecognizePhase.MATCHING) {
                    state.copy(
                        phase = AudioRecognizePhase.IDLE,
                        elapsedMs = 0L,
                        statusHint = "轻点声纹按钮，开始聆听周围旋律",
                        subHint = "请将手机靠近音源，保持周围相对清晰"
                    )
                } else {
                    state
                }
            }
        }
    }

    override fun onCleared() {
        stopListeningInternal(resetToIdle = false)
        super.onCleared()
    }
}
