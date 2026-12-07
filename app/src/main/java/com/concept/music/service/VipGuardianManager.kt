package com.concept.music.service

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import com.concept.music.data.kugou.AuthState
import com.concept.music.data.kugou.ClaimOutcome
import com.concept.music.data.kugou.today
import com.concept.music.data.vip.VipManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

data class VipGuardianState(
    val enabled: Boolean = true,
    val autoReportEightSongs: Boolean = false,
    val running: Boolean = false,
    val lastRunDay: String = "",
    val lastRunTimeFormatted: String = "尚未执行",
    val lastResultSummary: String = "待触发每日自动领 VIP"
)

object VipGuardianManager {
    private const val JOB_ID_VIP_GUARDIAN = 311601
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val initLock = Any()
    private var prefs: SharedPreferences? = null
    @Volatile
    private var appContext: Context? = null
    @Volatile
    private var initialized: Boolean = false
    @Volatile
    private var startupAutoClaimJob: Job? = null
    @Volatile
    private var activeAutoGuardianJob: Job? = null
    private val guardianRunningGuard = AtomicBoolean(false)

    private val _state = MutableStateFlow(VipGuardianState())
    val state = _state.asStateFlow()

    fun init(context: Context, scheduleStartupCheck: Boolean = true) {
        val appCtx = context.applicationContext ?: context
        val (firstInit, effectiveEnabled) = synchronized(initLock) {
            appContext = appCtx
            if (initialized && prefs != null) {
                return@synchronized false to _state.value.enabled
            }
            val p = appCtx.getSharedPreferences("concept_vip_guardian", Context.MODE_PRIVATE)
            prefs = p
            val accountAutoClaim = runCatching { VipManager.accounts.state.value.current?.autoClaim }.getOrNull()
            val enabled = accountAutoClaim ?: p.getBoolean("guardian_enabled", true)
            if (accountAutoClaim != null) {
                p.edit().putBoolean("guardian_enabled", accountAutoClaim).apply()
            }
            val lastDay = p.getString("last_run_day", "") ?: ""
            val lastTime = p.getString("last_run_time", "尚未执行") ?: "尚未执行"
            val lastSummary = p.getString("last_summary", "待触发每日自动领 VIP") ?: "待触发每日自动领 VIP"

            _state.value = VipGuardianState(
                enabled = enabled,
                autoReportEightSongs = false,
                running = guardianRunningGuard.get(),
                lastRunDay = lastDay,
                lastRunTimeFormatted = lastTime,
                lastResultSummary = lastSummary
            )
            initialized = true
            true to enabled
        }

        if (!firstInit) return

        val permAllowed = AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)
        if (effectiveEnabled && permAllowed) {
            schedulePeriodicJob(appCtx)
            if (scheduleStartupCheck) {
                startupAutoClaimJob?.cancel()
                startupAutoClaimJob = scope.launch {
                    delay(1800L)
                    if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)) {
                        return@launch
                    }
                    var waitAttempts = 0
                    while (waitAttempts < 10 &&
                        runCatching { VipManager.accounts.state.value.auth == AuthState.RESTORING }.getOrDefault(false)
                    ) {
                        delay(500L)
                        waitAttempts++
                    }
                    if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)) {
                        return@launch
                    }
                    val currentAcc = runCatching { VipManager.accounts.state.value.current }.getOrNull()
                    val currentDay = today()
                    if (currentAcc != null && currentAcc.autoClaim && currentAcc.completedDay != currentDay) {
                        triggerGuardianNow(appCtx, isManual = false)
                    }
                }
            }
        } else {
            cancelScheduledPeriodicJob(appCtx)
        }
    }

    private fun cancelScheduledPeriodicJob(context: Context?) {
        val ctx = context?.applicationContext ?: appContext ?: return
        runCatching {
            val scheduler = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler
            scheduler?.cancel(JOB_ID_VIP_GUARDIAN)
        }
    }

    /**
     * 当用户关闭「后台播放保护与每日 VIP 签到」权限时立即取消所有待执行/进行中的自动守护任务与系统 Job。
     */
    fun cancelPendingAutoGuardian(context: Context? = null) {
        startupAutoClaimJob?.cancel()
        startupAutoClaimJob = null
        activeAutoGuardianJob?.cancel()
        activeAutoGuardianJob = null
        cancelScheduledPeriodicJob(context)
    }

    /**
     * 当用户在权限中心重新恢复「后台播放保护与每日 VIP 签到」权限时，按用户既有自动领 VIP 偏好复核并重新调度周期守护 Job。
     */
    fun resyncAfterPermissionRestored(context: Context) {
        val appCtx = context.applicationContext ?: context
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)) return
        if (_state.value.enabled) {
            schedulePeriodicJob(appCtx)
        }
    }

    fun recordAutoClaimSuccess(day: String, summary: String = "今日概念版 VIP 已激活") {
        val nowStr = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date())
        prefs?.edit()
            ?.putString("last_run_day", day)
            ?.putString("last_run_time", nowStr)
            ?.putString("last_summary", summary)
            ?.apply()
        _state.update {
            it.copy(
                running = false,
                lastRunDay = day,
                lastRunTimeFormatted = nowStr,
                lastResultSummary = summary
            )
        }
    }

    fun syncAutoClaimPreference(enabled: Boolean) {
        _state.update { it.copy(enabled = enabled) }
        prefs?.edit()?.putBoolean("guardian_enabled", enabled)?.apply()
        if (!enabled) {
            cancelPendingAutoGuardian()
        }
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        val appCtx = context.applicationContext ?: context
        appContext = appCtx
        val effectiveEnabled = enabled && AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)
        _state.update { it.copy(enabled = effectiveEnabled) }
        prefs?.edit()?.putBoolean("guardian_enabled", effectiveEnabled)?.apply()
        runCatching { VipManager.accounts.setAuto(effectiveEnabled) }
        if (effectiveEnabled) {
            schedulePeriodicJob(appCtx)
            triggerGuardianNow(appCtx, isManual = false)
        } else {
            cancelPendingAutoGuardian(appCtx)
        }
    }

    fun schedulePeriodicJob(context: Context) {
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)) return
        runCatching {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            val existing = scheduler.allPendingJobs.any { it.id == JOB_ID_VIP_GUARDIAN }
            if (existing) return
            val component = ComponentName(context, VipGuardianJobService::class.java)
            val builder = JobInfo.Builder(JOB_ID_VIP_GUARDIAN, component)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(6 * 60 * 60 * 1000L)
            runCatching { builder.setPersisted(true) }
            scheduler.schedule(builder.build())
        }
    }

    fun triggerGuardianNow(
        context: Context,
        isManual: Boolean = false,
        onComplete: ((String) -> Unit)? = null
    ): Job? {
        if (!isManual && !AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)) {
            onComplete?.invoke("后台守护权限已关闭")
            return null
        }
        if (!guardianRunningGuard.compareAndSet(false, true)) {
            onComplete?.invoke("正在领取中，请稍候")
            return null
        }
        val appCtx = context.applicationContext ?: context
        appContext = appCtx
        _state.update { it.copy(running = true) }
        val callbackDispatched = AtomicBoolean(false)
        val launchedJob = try {
            scope.launch {
                val nowStr = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date())
                val currentDay = today()
                var finalSummary = "已取消"
                try {
                    finalSummary = try {
                        if (!isManual && !AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)) {
                            "后台守护权限已关闭"
                        } else {
                            VipManager.initialize(appCtx)
                            val accountCtx = VipManager.accounts.context()
                            if (accountCtx == null) {
                                "未登录账号"
                            } else if (!isManual && !(VipManager.accounts.state.value.current?.autoClaim ?: _state.value.enabled)) {
                                "自动领取已关闭"
                            } else {
                                var busyWait = 0
                                while (busyWait < 6 && VipManager.vip.state.value.busy) {
                                    delay(1000L)
                                    busyWait++
                                }
                                if (!isManual && !AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)) {
                                    "后台守护权限已关闭"
                                } else {
                                    val refreshedAcc = VipManager.accounts.state.value.current
                                    if (!isManual && refreshedAcc?.completedDay == currentDay && VipManager.vip.state.value.snapshot.isVip) {
                                        prefs?.edit()?.putString("last_run_day", currentDay)?.apply()
                                        "今日概念版 VIP 已激活"
                                    } else if (VipManager.vip.state.value.busy) {
                                        "正在同步 VIP 权益"
                                    } else {
                                        val claimRes = VipManager.vip.claim(accountCtx, automatic = !isManual)
                                        when (claimRes.outcome) {
                                            ClaimOutcome.SUCCESS, ClaimOutcome.ALREADY_DONE -> {
                                                prefs?.edit()?.putString("last_run_day", currentDay)?.apply()
                                                "今日概念版 VIP 已激活"
                                            }
                                            else -> claimRes.message
                                        }
                                    }
                                }
                            }
                        }
                    } catch (c: CancellationException) {
                        finalSummary = "后台守护任务已取消"
                        throw c
                    } catch (e: Exception) {
                        "暂缓：${e.message ?: "网络波动"}"
                    }

                    val updatedDay = if (finalSummary.contains("已激活")) currentDay else _state.value.lastRunDay
                    prefs?.edit()
                        ?.putString("last_run_time", nowStr)
                        ?.putString("last_summary", finalSummary)
                        ?.apply()

                    _state.update {
                        it.copy(
                            running = false,
                            lastRunDay = updatedDay,
                            lastRunTimeFormatted = nowStr,
                            lastResultSummary = finalSummary
                        )
                    }
                    runCatching { ConceptMusicWidgetUpdater.requestUpdate(appCtx) }
                    if (onComplete != null && callbackDispatched.compareAndSet(false, true)) {
                        withContext(Dispatchers.Main) {
                            onComplete(finalSummary)
                        }
                    }
                } finally {
                    guardianRunningGuard.set(false)
                    _state.update { it.copy(running = false) }
                    if (onComplete != null && callbackDispatched.compareAndSet(false, true)) {
                        withContext(NonCancellable + Dispatchers.Main) {
                            runCatching { onComplete(finalSummary) }
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            guardianRunningGuard.set(false)
            _state.update { it.copy(running = false) }
            if (onComplete != null && callbackDispatched.compareAndSet(false, true)) {
                runCatching { onComplete("守护任务启动失败") }
            }
            throw t
        }
        if (!isManual) {
            activeAutoGuardianJob = launchedJob
            launchedJob.invokeOnCompletion {
                if (activeAutoGuardianJob === launchedJob) {
                    activeAutoGuardianJob = null
                }
            }
        }
        return launchedJob
    }
}

class VipGuardianJobService : JobService() {
    @Volatile
    private var activeJob: Job? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        if (params == null) return false
        val jobFinishedOnce = AtomicBoolean(false)
        fun finishSafely() {
            if (jobFinishedOnce.compareAndSet(false, true)) {
                runCatching { jobFinished(params, false) }
            }
        }
        return try {
            VipGuardianManager.init(applicationContext, scheduleStartupCheck = false)
            if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN) ||
                !VipGuardianManager.state.value.enabled
            ) {
                finishSafely()
                return false
            }
            val job = VipGuardianManager.triggerGuardianNow(applicationContext, isManual = false) {
                finishSafely()
            }
            if (job == null) {
                finishSafely()
                false
            } else {
                activeJob = job
                job.invokeOnCompletion {
                    if (activeJob === job) {
                        activeJob = null
                    }
                    finishSafely()
                }
                true
            }
        } catch (_: Throwable) {
            finishSafely()
            false
        }
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        activeJob?.cancel()
        activeJob = null
        return false
    }
}
