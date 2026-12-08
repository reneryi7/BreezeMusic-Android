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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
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
            if (accountAutoClaim != null &&
                (!p.contains("guardian_enabled") || p.getBoolean("guardian_enabled", true) != accountAutoClaim)
            ) {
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
            val accState = runCatching { VipManager.accounts.state.value }.getOrNull()
            val immediateAcc = accState?.current
            if (immediateAcc != null && immediateAcc.autoClaim) {
                schedulePeriodicJob(appCtx, claimedToday = immediateAcc.completedDay == today())
            } else if (accState != null && accState.auth != AuthState.RESTORING) {
                // 未登录账号或已关闭自动领取时取消常驻 Job，避免每 6 小时冷启整个进程
                cancelScheduledPeriodicJob(appCtx)
            }
            if (scheduleStartupCheck) {
                startupAutoClaimJob?.cancel()
                startupAutoClaimJob = scope.launch {
                    delay(1800L)
                    if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)) {
                        return@launch
                    }
                    if (runCatching { VipManager.accounts.state.value.auth == AuthState.RESTORING }.getOrDefault(false)) {
                        withTimeoutOrNull(5_000L) {
                            VipManager.accounts.state.first { it.auth != AuthState.RESTORING }
                        }
                    }
                    if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)) {
                        return@launch
                    }
                    val currentAcc = runCatching { VipManager.accounts.state.value.current }.getOrNull()
                    val currentDay = today()
                    if (currentAcc == null || !currentAcc.autoClaim) {
                        cancelScheduledPeriodicJob(appCtx)
                    } else if (currentAcc.completedDay != currentDay) {
                        schedulePeriodicJob(appCtx, claimedToday = false)
                        triggerGuardianNow(appCtx, isManual = false)
                    } else {
                        schedulePeriodicJob(appCtx, claimedToday = true)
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
        val ctx = appContext
        if (ctx != null && _state.value.enabled &&
            AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)
        ) {
            schedulePeriodicJob(ctx, claimedToday = day == today(), forceReschedule = true)
        }
    }

    fun onAccountStateChanged(context: Context? = null) {
        val ctx = context?.applicationContext ?: appContext ?: return
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)) {
            cancelScheduledPeriodicJob(ctx)
            return
        }
        val acc = runCatching { VipManager.accounts.state.value.current }.getOrNull()
        if (acc != null && acc.autoClaim && _state.value.enabled) {
            schedulePeriodicJob(ctx, claimedToday = acc.completedDay == today(), forceReschedule = true)
        } else {
            cancelScheduledPeriodicJob(ctx)
        }
    }

    fun syncAutoClaimPreference(enabled: Boolean) {
        _state.update { it.copy(enabled = enabled) }
        val p = prefs
        if (p != null && (!p.contains("guardian_enabled") || p.getBoolean("guardian_enabled", true) != enabled)) {
            p.edit().putBoolean("guardian_enabled", enabled).apply()
        }
        if (!enabled) {
            cancelPendingAutoGuardian()
        } else {
            val ctx = appContext
            if (ctx != null && AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)) {
                val acc = runCatching { VipManager.accounts.state.value.current }.getOrNull()
                if (acc != null) {
                    schedulePeriodicJob(ctx, claimedToday = acc.completedDay == today())
                }
            }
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

    private fun computeMillisUntilNextDailyWindow(): Long {
        val zone = ZoneId.of("Asia/Shanghai")
        val now = ZonedDateTime.now(zone)
        val nextDayTarget = LocalDate.now(zone).plusDays(1).atTime(0, 20).atZone(zone)
        val delta = nextDayTarget.toInstant().toEpochMilli() - now.toInstant().toEpochMilli()
        return delta.coerceIn(60L * 60L * 1000L, 26L * 60L * 60L * 1000L)
    }

    internal fun shouldReplacePendingGuardianJob(
        isPeriodic: Boolean,
        requiresBatteryNotLow: Boolean,
        forceReschedule: Boolean
    ): Boolean = forceReschedule || isPeriodic || !requiresBatteryNotLow

    fun schedulePeriodicJob(
        context: Context,
        claimedToday: Boolean = false,
        forceReschedule: Boolean = false
    ) {
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)) return
        val hasAccount = runCatching { VipManager.accounts.state.value.current != null }.getOrDefault(false)
        val isRestoring = runCatching { VipManager.accounts.state.value.auth == AuthState.RESTORING }.getOrDefault(false)
        if (!hasAccount && !isRestoring) {
            cancelScheduledPeriodicJob(context)
            return
        }
        runCatching {
            val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            val existing = scheduler.getPendingJob(JOB_ID_VIP_GUARDIAN)
            val isLegacyJob = existing != null && (existing.isPeriodic || !existing.isRequireBatteryNotLow)
            if (existing != null &&
                !shouldReplacePendingGuardianJob(
                    isPeriodic = existing.isPeriodic,
                    requiresBatteryNotLow = existing.isRequireBatteryNotLow,
                    forceReschedule = forceReschedule
                )
            ) {
                return
            }
            // 旧版本升级留存的 6h PERIODIC 或未设 batteryNotLow 任务需先 cancel，确保 Android 完整切换为一次性 MIN_LATENCY 任务
            if (isLegacyJob) {
                scheduler.cancel(JOB_ID_VIP_GUARDIAN)
            }
            val component = ComponentName(context, VipGuardianJobService::class.java)
            val minLatencyMs = if (claimedToday) {
                computeMillisUntilNextDailyWindow()
            } else {
                6L * 60L * 60L * 1000L
            }
            val builder = JobInfo.Builder(JOB_ID_VIP_GUARDIAN, component)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setRequiresBatteryNotLow(true)
                .setMinimumLatency(minLatencyMs)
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
                var didVipStatusChange = false
                var claimedTodayNow = false
                var shouldCancelJobAfterRun = false
                try {
                    finalSummary = try {
                        if (!isManual && !AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)) {
                            shouldCancelJobAfterRun = true
                            "后台守护权限已关闭"
                        } else {
                            VipManager.initialize(appCtx)
                            val accountCtx = VipManager.accounts.context()
                            if (accountCtx == null) {
                                shouldCancelJobAfterRun = true
                                "未登录账号"
                            } else if (!isManual && !(VipManager.accounts.state.value.current?.autoClaim ?: _state.value.enabled)) {
                                shouldCancelJobAfterRun = true
                                "自动领取已关闭"
                            } else {
                                if (VipManager.vip.state.value.busy) {
                                    withTimeoutOrNull(6_000L) {
                                        VipManager.vip.state.first { !it.busy }
                                    }
                                }
                                if (!isManual && !AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)) {
                                    shouldCancelJobAfterRun = true
                                    "后台守护权限已关闭"
                                } else {
                                    val refreshedAcc = VipManager.accounts.state.value.current
                                    if (!isManual && refreshedAcc?.completedDay == currentDay && VipManager.vip.state.value.snapshot.isVip) {
                                        claimedTodayNow = true
                                        if (prefs?.getString("last_run_day", "") != currentDay) {
                                            prefs?.edit()?.putString("last_run_day", currentDay)?.apply()
                                        }
                                        "今日概念版 VIP 已激活"
                                    } else if (VipManager.vip.state.value.busy) {
                                        "正在同步 VIP 权益"
                                    } else {
                                        val claimRes = VipManager.vip.claim(accountCtx, automatic = !isManual)
                                        when (claimRes.outcome) {
                                            ClaimOutcome.SUCCESS -> {
                                                didVipStatusChange = true
                                                claimedTodayNow = true
                                                prefs?.edit()?.putString("last_run_day", currentDay)?.apply()
                                                "今日概念版 VIP 已激活"
                                            }
                                            ClaimOutcome.ALREADY_DONE -> {
                                                claimedTodayNow = true
                                                if (prefs?.getString("last_run_day", "") != currentDay) {
                                                    prefs?.edit()?.putString("last_run_day", currentDay)?.apply()
                                                }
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

                    val prevState = _state.value
                    val updatedDay = if (finalSummary.contains("已激活")) currentDay else prevState.lastRunDay
                    val unchangedNoOp = !isManual && !didVipStatusChange &&
                        prevState.lastRunDay == updatedDay &&
                        prevState.lastResultSummary == finalSummary
                    if (!unchangedNoOp) {
                        prefs?.edit()
                            ?.putString("last_run_time", nowStr)
                            ?.putString("last_summary", finalSummary)
                            ?.apply()
                    }

                    _state.update {
                        it.copy(
                            running = false,
                            lastRunDay = updatedDay,
                            lastRunTimeFormatted = if (unchangedNoOp) it.lastRunTimeFormatted else nowStr,
                            lastResultSummary = finalSummary
                        )
                    }
                    // 仅在 VIP 权益实际新领取成功时按熄屏感知方式刷新小组件，绝不在凌晨熄屏/无变更时强刷全部小组件
                    if (didVipStatusChange) {
                        runCatching {
                            com.concept.music.widget.BreezeWidgetManager.requestRefreshRespectingScreen(appCtx)
                        }
                    }
                    if (!isManual) {
                        if (shouldCancelJobAfterRun) {
                            cancelScheduledPeriodicJob(appCtx)
                        } else if (_state.value.enabled &&
                            AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)
                        ) {
                            schedulePeriodicJob(appCtx, claimedToday = claimedTodayNow, forceReschedule = true)
                        }
                    }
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
