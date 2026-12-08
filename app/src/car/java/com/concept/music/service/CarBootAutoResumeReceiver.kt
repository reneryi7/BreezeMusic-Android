package com.concept.music.service

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * 车机独立包受控点火/开机自启续播接收器：
 * - 响应 AOSP 受保护系统广播 `BOOT_COMPLETED` 与国产车机快速冷启广播 `QUICKBOOT_POWERON`；
 * - 对非受保护的 `QUICKBOOT_POWERON` 强制双重防伪护栏（开机 180 秒时间窗口 + 基于 `BOOT_COUNT` / 内核 `boot_id` /
 *   启动窗口标识的每次冷启单次幂等触发），彻底封堵运行期三方应用伪造广播唤醒与签发内部 IPC 令牌；
 * - 严格检查用户「点火/启动自动续播」偏好与后台守护权限；API 26–33 附带 `EXTRA_STARTED_AS_FGS = true`
 *   闭环满足 5 秒 FGS 契约，API 34+ 写入待恢复标记交由 `MediaLibraryService.onPlaybackResumption` 或打开 App 承接。
 */
class CarBootAutoResumeReceiver : BroadcastReceiver() {

    companion object {
        internal const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
        internal const val ACTION_HTC_QUICKBOOT_POWERON = "com.htc.intent.action.QUICKBOOT_POWERON"
        internal const val QUICKBOOT_MAX_UPTIME_MS = 180_000L
        internal const val KEY_LAST_HANDLED_BOOT_COUNT = "car_boot_resume_last_boot_count"
        internal const val KEY_LAST_HANDLED_BOOT_ID = "car_boot_resume_last_boot_id"
        internal const val KEY_LAST_HANDLED_ELAPSED_MS = "car_boot_resume_last_elapsed_ms"
        internal const val KEY_LAST_HANDLED_WALL_MS = "car_boot_resume_last_wall_ms"
        internal const val KEY_PENDING_API34_BOOT_RESUME = "car_boot_resume_pending_api34"
        internal const val KEY_PENDING_API34_BOOT_RESUME_TS = "car_boot_resume_pending_api34_ts"

        private val handledInCurrentProcess = AtomicBoolean(false)

        private fun readKernelBootIdOrNull(): String? {
            return runCatching {
                val f = File("/proc/sys/kernel/random/boot_id")
                if (f.canRead()) f.readText(Charsets.US_ASCII).trim().takeIf { it.isNotBlank() } else null
            }.getOrNull()
        }

        /**
         * 双重防伪与单次开机幂等判定（纯逻辑抽取便于 JVM 单测直接覆盖）：
         * 1. `QUICKBOOT_POWERON` 必须在冷启后 180s 内到达，彻底阻断运行期三方应用伪造；
         * 2. 优先依据 `Settings.Global.BOOT_COUNT`（异常或不可用时依次回退内核 `boot_id` 与本次启动时间窗口标识），
         *    确保每次冷启最多触发一次。
         */
        internal fun checkAndRecordBootTriggerEligible(
            action: String,
            prefs: SharedPreferences,
            elapsedRealtimeMs: Long,
            nowWallMs: Long,
            bootCount: Int,
            kernelBootId: String?
        ): Boolean {
            val isQuickBoot = action == ACTION_QUICKBOOT_POWERON || action == ACTION_HTC_QUICKBOOT_POWERON
            if (isQuickBoot) {
                if (elapsedRealtimeMs < 0L || elapsedRealtimeMs >= QUICKBOOT_MAX_UPTIME_MS) {
                    return false
                }
            }

            if (bootCount > 0) {
                val lastBootCount = prefs.getInt(KEY_LAST_HANDLED_BOOT_COUNT, -1)
                if (lastBootCount == bootCount) {
                    return false
                }
                prefs.edit()
                    .putInt(KEY_LAST_HANDLED_BOOT_COUNT, bootCount)
                    .putLong(KEY_LAST_HANDLED_ELAPSED_MS, elapsedRealtimeMs.coerceAtLeast(0L))
                    .putLong(KEY_LAST_HANDLED_WALL_MS, nowWallMs)
                    .apply()
                return true
            }

            if (!kernelBootId.isNullOrBlank()) {
                val lastBootId = prefs.getString(KEY_LAST_HANDLED_BOOT_ID, null)
                if (lastBootId == kernelBootId) {
                    return false
                }
                prefs.edit()
                    .putString(KEY_LAST_HANDLED_BOOT_ID, kernelBootId)
                    .putLong(KEY_LAST_HANDLED_ELAPSED_MS, elapsedRealtimeMs.coerceAtLeast(0L))
                    .putLong(KEY_LAST_HANDLED_WALL_MS, nowWallMs)
                    .apply()
                return true
            }

            // 极端兜底：既无 BOOT_COUNT 也无 /proc boot_id 时，结合本次启动窗口标识（开机时刻 + 单调时钟）防同一启动周期重复触发
            val lastElapsed = prefs.getLong(KEY_LAST_HANDLED_ELAPSED_MS, -1L)
            val lastWall = prefs.getLong(KEY_LAST_HANDLED_WALL_MS, -1L)
            if (lastElapsed >= 0L && elapsedRealtimeMs >= lastElapsed) {
                val prevBootOrigin = lastWall - lastElapsed
                val curBootOrigin = nowWallMs - elapsedRealtimeMs
                if (abs(curBootOrigin - prevBootOrigin) < 60_000L || (nowWallMs - lastWall) in 0L..QUICKBOOT_MAX_UPTIME_MS) {
                    return false
                }
            }
            prefs.edit()
                .putLong(KEY_LAST_HANDLED_ELAPSED_MS, elapsedRealtimeMs.coerceAtLeast(0L))
                .putLong(KEY_LAST_HANDLED_WALL_MS, nowWallMs)
                .apply()
            return true
        }
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != ACTION_QUICKBOOT_POWERON &&
            action != ACTION_HTC_QUICKBOOT_POWERON
        ) {
            return
        }
        val isQuickBoot = action == ACTION_QUICKBOOT_POWERON || action == ACTION_HTC_QUICKBOOT_POWERON
        val elapsedMs = runCatching { SystemClock.elapsedRealtime() }.getOrDefault(Long.MAX_VALUE)
        if (isQuickBoot && (elapsedMs < 0L || elapsedMs >= QUICKBOOT_MAX_UPTIME_MS)) {
            return
        }

        val appCtx = context.applicationContext ?: context
        val prefs = appCtx.getSharedPreferences("concept_player_prefs", Context.MODE_PRIVATE)
        val enabled = prefs.getBoolean("auto_play_on_startup", true)
        if (!enabled) {
            runCatching {
                val pm = appCtx.packageManager
                val cn = ComponentName(appCtx, CarBootAutoResumeReceiver::class.java)
                if (pm.getComponentEnabledSetting(cn) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
                    pm.setComponentEnabledSetting(
                        cn,
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP
                    )
                }
            }
            return
        }
        runCatching { AppPermissionManager.init(appCtx) }
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)) return

        val bootCount = runCatching {
            Settings.Global.getInt(appCtx.contentResolver, Settings.Global.BOOT_COUNT, -1)
        }.getOrDefault(-1)
        val kernelBootId = if (bootCount <= 0) readKernelBootIdOrNull() else null
        val nowWallMs = System.currentTimeMillis()
        if (!handledInCurrentProcess.compareAndSet(false, true)) {
            return
        }
        val eligible = checkAndRecordBootTriggerEligible(
            action = action,
            prefs = prefs,
            elapsedRealtimeMs = elapsedMs,
            nowWallMs = nowWallMs,
            bootCount = bootCount,
            kernelBootId = kernelBootId
        )
        if (!eligible) {
            return
        }

        runCatching {
            when {
                // Android 14+ (API 34+) 严禁在 BOOT_COMPLETED 直接拉起后台/mediaPlayback 前台服务；
                // 移除后台裸调 startService()，改为落盘待恢复标记，由 MediaLibraryService.onPlaybackResumption 或打开 App 承接。
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
                    prefs.edit()
                        .putBoolean(KEY_PENDING_API34_BOOT_RESUME, true)
                        .putLong(KEY_PENDING_API34_BOOT_RESUME_TS, nowWallMs)
                        .apply()
                }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O -> {
                    val svcIntent = Intent(appCtx, PlaybackService::class.java).apply {
                        this.action = PlaybackService.ACTION_CAR_BOOT_AUTO_RESUME
                        setPackage(appCtx.packageName)
                        putExtra(PlaybackService.EXTRA_STARTED_AS_FGS, true)
                        com.concept.music.util.SecurityGuards.signInternalIntent(appCtx, this)
                    }
                    appCtx.startForegroundService(svcIntent)
                }
                else -> {
                    val svcIntent = Intent(appCtx, PlaybackService::class.java).apply {
                        this.action = PlaybackService.ACTION_CAR_BOOT_AUTO_RESUME
                        setPackage(appCtx.packageName)
                        com.concept.music.util.SecurityGuards.signInternalIntent(appCtx, this)
                    }
                    appCtx.startService(svcIntent)
                }
            }
        }
    }
}
