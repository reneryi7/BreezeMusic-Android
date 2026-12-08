package com.concept.music.service

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import com.concept.music.data.kugou.today
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicLong

enum class FocusPreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val minutes: Int,
    val sceneId: String,
    val ambientSceneKey: String
) {
    POMODORO_25("pomo_25", "25分钟 · 标准专注", "心流轻音 · 雨夜窗台", 25, "STUDY", "rain_study"),
    DEEP_STUDY_45("deep_45", "45分钟 · 深度研习", "自愈旋律 · 黑胶底噪", 45, "HEALING", "retro_vinyl"),
    NIGHT_READ_30("night_30", "30分钟 · 静读伴眠", "晚安纯音 · 深海潮汐", 30, "SLEEP", "deep_ocean"),
    CAFE_FLOW_60("cafe_60", "60分钟 · 慢调漫游", "慵懒爵士 · 林间篝火", 60, "CAFE", "camp_night")
}

data class FocusPodState(
    val isRunning: Boolean = false,
    val selectedPreset: FocusPreset = FocusPreset.POMODORO_25,
    val remainingSeconds: Long = 25 * 60L,
    val totalSeconds: Long = 25 * 60L,
    val autoMixAmbient: Boolean = true,
    val autoPlaySceneMusic: Boolean = true,
    val completedPodsToday: Int = 0,
    val totalFocusMinutesToday: Int = 0,
    val activeTracks: List<String> = emptyList()
) {
    val progressFraction: Float
        get() = if (totalSeconds > 0L) {
            ((totalSeconds - remainingSeconds).toFloat() / totalSeconds.toFloat()).coerceIn(0f, 1f)
        } else 0f

    val formattedRemaining: String
        get() {
            val mins = remainingSeconds / 60L
            val secs = remainingSeconds % 60L
            return String.format(java.util.Locale.getDefault(), "%02d:%02d", mins, secs)
        }
}

object FocusPodManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val podLock = Any()
    private val podSessionSeq = AtomicLong(0L)
    private var prefs: SharedPreferences? = null

    @Volatile
    private var timerJob: Job? = null

    @Volatile
    private var ambientObserverJob: Job? = null

    @Volatile
    private var currentStatsDay: String = ""

    @Volatile
    private var previousSyncWithMusicBeforePod: Boolean? = null

    @Volatile
    private var prePodAmbientMasterEnabled: Boolean? = null

    @Volatile
    private var ambientTakenOverByPod: Boolean = false

    private val _state = MutableStateFlow(FocusPodState())
    val state = _state.asStateFlow()

    init {
        ensureAmbientTracksObserver()
    }

    private fun extractActiveAmbientTrackNames(amb: AmbientMixerState): List<String> {
        if (!amb.masterEnabled) return emptyList()
        return AmbientSoundChannel.entries.mapNotNull { ch ->
            if (amb.levelFor(ch) > 0.02f) ch.title else null
        }
    }

    private fun ensureAmbientTracksObserver() {
        synchronized(podLock) {
            if (ambientObserverJob?.isActive == true) return
            ambientObserverJob = scope.launch {
                AmbientSoundManager.state.collect { amb ->
                    val names = extractActiveAmbientTrackNames(amb)
                    _state.update { cur ->
                        if (cur.activeTracks == names) cur else cur.copy(activeTracks = names)
                    }
                }
            }
        }
    }

    private fun nowElapsedMs(): Long =
        runCatching { SystemClock.elapsedRealtime() }.getOrDefault(0L).takeIf { it > 0L } ?: System.currentTimeMillis()

    /**
     * 校验当前日期是否跨午夜进入新一天；若跨日则推进内存追踪日期并返回 true（由调用方归零昨日统计并落盘）。
     */
    private fun checkAndAdvanceStatsDay(currentDay: String = today()): Boolean = synchronized(podLock) {
        val savedDay = currentStatsDay.ifBlank { prefs?.getString("stats_day", "").orEmpty() }
        val rolledOver = savedDay.isNotBlank() && savedDay != currentDay
        currentStatsDay = currentDay
        rolledOver
    }

    fun init(context: Context) {
        ensureAmbientTracksObserver()
        runCatching { AmbientSoundManager.init(context) }
        synchronized(podLock) {
            if (prefs != null) return
            val p = context.applicationContext.getSharedPreferences("concept_focus_pod", Context.MODE_PRIVATE)
            prefs = p
            val savedDay = p.getString("stats_day", "") ?: ""
            val currentDay = today()
            currentStatsDay = currentDay
            val podsToday = if (savedDay == currentDay) p.getInt("pods_today", 0) else 0
            val minsToday = if (savedDay == currentDay) p.getInt("mins_today", 0) else 0
            val autoAmbient = p.getBoolean("auto_ambient", true)
            val autoScene = p.getBoolean("auto_scene_music", true)
            val savedPresetName = p.getString("selected_preset", FocusPreset.POMODORO_25.name)
            val savedPreset = runCatching { FocusPreset.valueOf(savedPresetName ?: FocusPreset.POMODORO_25.name) }
                .getOrDefault(FocusPreset.POMODORO_25)
            val activeTrackNames = extractActiveAmbientTrackNames(AmbientSoundManager.state.value)

            _state.value = FocusPodState(
                selectedPreset = savedPreset,
                remainingSeconds = savedPreset.minutes * 60L,
                totalSeconds = savedPreset.minutes * 60L,
                autoMixAmbient = autoAmbient,
                autoPlaySceneMusic = autoScene,
                completedPodsToday = podsToday,
                totalFocusMinutesToday = minsToday,
                activeTracks = activeTrackNames
            )
            if (savedDay.isNotBlank() && savedDay != currentDay) {
                saveStats(pods = 0, mins = 0, statsDay = currentDay)
            }
        }
    }

    fun selectPreset(preset: FocusPreset) {
        if (_state.value.isRunning) return
        prefs?.edit()?.putString("selected_preset", preset.name)?.apply()
        _state.update {
            it.copy(
                selectedPreset = preset,
                remainingSeconds = preset.minutes * 60L,
                totalSeconds = preset.minutes * 60L
            )
        }
    }

    fun setAutoMixAmbient(enabled: Boolean) {
        _state.update { it.copy(autoMixAmbient = enabled) }
        prefs?.edit()?.putBoolean("auto_ambient", enabled)?.apply()
    }

    fun setAutoPlaySceneMusic(enabled: Boolean) {
        _state.update { it.copy(autoPlaySceneMusic = enabled) }
        prefs?.edit()?.putBoolean("auto_scene_music", enabled)?.apply()
    }

    fun startFocusPod(onPlaySceneRequested: ((String) -> Unit)? = null) {
        val startDay = today()
        val rolledOverAtStart = checkAndAdvanceStatsDay(startDay)
        val myPodSession: Long
        val preset: FocusPreset
        val durationSec: Long
        val shouldAutoMixAmbient: Boolean
        val shouldAutoPlaySceneMusic: Boolean

        synchronized(podLock) {
            myPodSession = podSessionSeq.incrementAndGet()
            timerJob?.cancel()
            timerJob = null
            val currentSnap = _state.value
            preset = currentSnap.selectedPreset
            durationSec = preset.minutes * 60L
            shouldAutoMixAmbient = currentSnap.autoMixAmbient
            shouldAutoPlaySceneMusic = currentSnap.autoPlaySceneMusic

            _state.update { cur ->
                cur.copy(
                    isRunning = true,
                    totalSeconds = durationSec,
                    remainingSeconds = durationSec,
                    completedPodsToday = if (rolledOverAtStart) 0 else cur.completedPodsToday,
                    totalFocusMinutesToday = if (rolledOverAtStart) 0 else cur.totalFocusMinutesToday
                )
            }

            if (shouldAutoMixAmbient && !ambientTakenOverByPod) {
                val ambSnap = AmbientSoundManager.state.value
                previousSyncWithMusicBeforePod = ambSnap.syncWithMusic
                prePodAmbientMasterEnabled = ambSnap.masterEnabled
                ambientTakenOverByPod = true
            }
        }

        if (rolledOverAtStart) {
            saveStats(pods = 0, mins = 0, statsDay = startDay)
        }
        if (shouldAutoMixAmbient) {
            AmbientSoundManager.setCoexistWithAppMusic(shouldAutoPlaySceneMusic)
            AmbientSoundManager.setSyncWithMusic(false)
            AmbientSoundManager.applyQuickScene(preset.ambientSceneKey)
        }
        if (shouldAutoPlaySceneMusic) {
            onPlaySceneRequested?.invoke(preset.sceneId)
        }

        synchronized(podLock) {
            if (podSessionSeq.get() != myPodSession) return
            timerJob = scope.launch {
                val startMs = nowElapsedMs()
                val endMs = startMs + durationSec * 1000L
                var recordedMinutes = 0L
                var lastPersistedMinutes = 0L
                var cachedDay = today()
                var nextMidnightWallMs = computeNextChinaMidnightWallMs()

                while (isActive && podSessionSeq.get() == myPodSession && _state.value.remainingSeconds > 0L) {
                    val uiVisible = isAppForegroundForUi &&
                        SystemLyricBridge.isScreenInteractiveCached &&
                        _state.subscriptionCount.value > 0
                    val currentNow = nowElapsedMs()
                    val currentRemMs = (endMs - currentNow).coerceAtLeast(0L)
                    val stepDelayMs = if (uiVisible || currentRemMs <= 2_000L) {
                        1_000L
                    } else {
                        val msToMidnight = (nextMidnightWallMs - System.currentTimeMillis()).coerceAtLeast(1_000L)
                        minOf(currentRemMs, msToMidnight, 60_000L).coerceAtLeast(1_000L)
                    }
                    if (stepDelayMs <= 1_000L) {
                        delay(stepDelayMs)
                    } else {
                        kotlinx.coroutines.withTimeoutOrNull(stepDelayMs) { timerWakeSignal.receive() }
                    }
                    if (!isActive || podSessionSeq.get() != myPodSession) return@launch
                    val now = nowElapsedMs()
                    val nextRem = if (now > startMs) {
                        ((endMs - now + 999L) / 1000L).coerceIn(0L, durationSec)
                    } else {
                        (_state.value.remainingSeconds - 1L).coerceAtLeast(0L)
                    }
                    val elapsedMinutes = (durationSec - nextRem) / 60L
                    val deltaMinutes = (elapsedMinutes - recordedMinutes).coerceAtLeast(0L).toInt()
                    if (deltaMinutes > 0) {
                        recordedMinutes = elapsedMinutes
                    }
                    val nowWall = System.currentTimeMillis()
                    if (nowWall >= nextMidnightWallMs) {
                        cachedDay = today()
                        nextMidnightWallMs = computeNextChinaMidnightWallMs(nowWall)
                    }
                    val tickDay = cachedDay
                    val rolledOverOnTick = checkAndAdvanceStatsDay(tickDay)
                    var statsToPersist: Pair<Int, Int>? = null
                    val shouldBatchPersist = rolledOverOnTick || (recordedMinutes - lastPersistedMinutes) >= 5L
                    _state.update { cur ->
                        val basePods = if (rolledOverOnTick) 0 else cur.completedPodsToday
                        val baseMins = if (rolledOverOnTick) 0 else cur.totalFocusMinutesToday
                        val newMins = baseMins + deltaMinutes
                        if (shouldBatchPersist && (rolledOverOnTick || deltaMinutes > 0)) {
                            statsToPersist = basePods to newMins
                        }
                        cur.copy(
                            remainingSeconds = nextRem,
                            completedPodsToday = basePods,
                            totalFocusMinutesToday = newMins
                        )
                    }
                    // 写盘副作用移出 _state.update lambda；运行期每 5 分钟或跨午夜批量落盘（停止/结束时即时补刷）
                    statsToPersist?.let { (pods, mins) ->
                        lastPersistedMinutes = recordedMinutes
                        hasUnsavedMinuteDelta = false
                        saveStats(pods = pods, mins = mins, statsDay = tickDay)
                    } ?: run {
                        if (deltaMinutes > 0) hasUnsavedMinuteDelta = true
                    }
                }

                if (!isActive || podSessionSeq.get() != myPodSession) return@launch
                val finishDay = today()
                val rolledOverOnFinish = checkAndAdvanceStatsDay(finishDay)
                var finishStatsToPersist: Pair<Int, Int>? = null
                _state.update { cur ->
                    val basePods = if (rolledOverOnFinish) 0 else cur.completedPodsToday
                    val baseMins = if (rolledOverOnFinish) 0 else cur.totalFocusMinutesToday
                    val newPods = basePods + 1
                    finishStatsToPersist = newPods to baseMins
                    cur.copy(
                        isRunning = false,
                        remainingSeconds = preset.minutes * 60L,
                        completedPodsToday = newPods,
                        totalFocusMinutesToday = baseMins
                    )
                }
                finishStatsToPersist?.let { (pods, mins) ->
                    hasUnsavedMinuteDelta = false
                    saveStats(pods = pods, mins = mins, statsDay = finishDay)
                }
                synchronized(podLock) {
                    if (podSessionSeq.get() == myPodSession) {
                        timerJob = null
                    }
                }
                releasePodAmbientTakeover()
            }
        }
    }

    private val timerWakeSignal = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    @Volatile
    internal var isAppForegroundForUi: Boolean = true
    @Volatile
    private var hasUnsavedMinuteDelta: Boolean = false

    fun wakeUpForVisibleSync() {
        if (timerJob?.isActive == true) {
            timerWakeSignal.trySend(Unit)
        }
    }

    private fun computeNextChinaMidnightWallMs(nowWallMs: Long = System.currentTimeMillis()): Long {
        return runCatching {
            val zone = java.time.ZoneId.of("Asia/Shanghai")
            val instant = java.time.Instant.ofEpochMilli(nowWallMs)
            val nextDate = instant.atZone(zone).toLocalDate().plusDays(1)
            nextDate.atStartOfDay(zone).toInstant().toEpochMilli()
        }.getOrElse { nowWallMs + 60_000L }
    }

    fun stopFocusPod() {
        synchronized(podLock) {
            podSessionSeq.incrementAndGet()
            timerJob?.cancel()
            timerJob = null
        }
        val curSnap = _state.value
        if (hasUnsavedMinuteDelta) {
            hasUnsavedMinuteDelta = false
            saveStats(
                pods = curSnap.completedPodsToday,
                mins = curSnap.totalFocusMinutesToday,
                statsDay = today()
            )
        }
        val preset = curSnap.selectedPreset
        _state.update {
            it.copy(
                isRunning = false,
                remainingSeconds = preset.minutes * 60L
            )
        }
        releasePodAmbientTakeover()
    }

    private fun releasePodAmbientTakeover() {
        val restoreSync: Boolean?
        val restoreMaster: Boolean
        synchronized(podLock) {
            if (!ambientTakenOverByPod) return
            ambientTakenOverByPod = false
            restoreSync = previousSyncWithMusicBeforePod
            previousSyncWithMusicBeforePod = null
            restoreMaster = prePodAmbientMasterEnabled ?: false
            prePodAmbientMasterEnabled = null
        }
        AmbientSoundManager.setCoexistWithAppMusic(false)
        restoreSync?.let { AmbientSoundManager.setSyncWithMusic(it) }
        AmbientSoundManager.setMasterEnabled(restoreMaster)
    }

    private fun saveStats(pods: Int, mins: Int, statsDay: String = today()) {
        prefs?.edit()
            ?.putString("stats_day", statsDay)
            ?.putInt("pods_today", pods)
            ?.putInt("mins_today", mins)
            ?.apply()
    }
}
