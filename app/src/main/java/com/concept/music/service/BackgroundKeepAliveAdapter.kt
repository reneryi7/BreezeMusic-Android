package com.concept.music.service

import android.Manifest
import android.app.ActivityManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.runtime.Immutable
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.concept.music.widget.BreezeWidgetPinAdapter
import com.concept.music.widget.WidgetHostRom

/**
 * 后台播放保活实时体检健康分级
 */
enum class BackgroundKeepAliveHealthLevel {
    /** 核心系统权限已就绪，且当前为原生/轻度管控系统 */
    READY,
    /** 通知与电池白名单已就绪，但当前国产定制 ROM 划卡防杀还需叠加「无限制/自启动/多任务加锁」 */
    NEEDS_OEM_POLICY_AND_LOCK,
    /** 缺少通知权限、媒体通知渠道关闭、未加入电池白名单或应用内开关未开启 */
    NEEDS_PERMISSION_OR_TOGGLE,
    /** 系统已在应用设置中明确标记「后台受限 (isBackgroundRestricted)」 */
    RESTRICTED_BY_SYSTEM
}

@Immutable
data class BackgroundKeepAliveDiagnostics(
    val rom: WidgetHostRom,
    val isAppKeepAliveSwitchEnabled: Boolean,
    val isBackgroundGuardianEnabled: Boolean,
    val isNotificationMediaAppEnabled: Boolean,
    val hasPostNotificationsPermission: Boolean,
    val areSystemNotificationsEnabled: Boolean,
    val isMediaChannelEnabled: Boolean,
    val isIgnoringBatteryOptimizations: Boolean,
    val isBackgroundRestricted: Boolean,
    val healthLevel: BackgroundKeepAliveHealthLevel,
    val summaryHeadline: String,
    val summaryDetail: String
) {
    val isNotificationReady: Boolean
        get() = isNotificationMediaAppEnabled &&
            hasPostNotificationsPermission &&
            areSystemNotificationsEnabled &&
            isMediaChannelEnabled

    val isBatteryReady: Boolean
        get() = isIgnoringBatteryOptimizations && !isBackgroundRestricted
}

@Immutable
data class OemSettingsTarget(
    val packageName: String,
    val className: String
)

@Immutable
data class OemBackgroundKeepAliveGuidance(
    val rom: WidgetHostRom,
    val shortRomLabel: String,
    val title: String,
    val subtitle: String,
    val swipeKillExplanation: String,
    val checklistSteps: List<String>,
    val batteryButtonLabel: String,
    val autoStartButtonLabel: String?,
    val supportsAutoStartJump: Boolean,
    val fallbackBatteryToast: String,
    val fallbackAutoStartToast: String = ""
)

/**
 * 全厂商后台播放保活实时体检与系统直达适配中心：
 * 1. 复用全站 8 大 ROM 识别引擎 (`BreezeWidgetPinAdapter.detectCurrentRom`)，覆盖 ColorOS / 澎湃OS / OriginOS /
 *    HarmonyOS / MagicOS / One UI / Flyme / 原生 Android；
 * 2. 实时体检 5 维真实系统状态：`POST_NOTIFICATIONS`、系统通知总开关、媒体通知渠道重要性、
 *    AOSP 电池优化白名单与 Android 9+ `ActivityManager.isBackgroundRestricted`；
 * 3. 针对各家 ROM 划掉最近任务强杀音频进程的策略差异，提供安全验权（检查 exported + 无私有权限）的
 *    多候选 Intent 直达链与清晰准确的手动配置指南。
 */
object BackgroundKeepAliveAdapter {

    fun detectCurrentRom(): WidgetHostRom = BreezeWidgetPinAdapter.detectCurrentRom()

    fun shortLabelFor(rom: WidgetHostRom): String = when (rom) {
        WidgetHostRom.COLOR_OS -> "ColorOS"
        WidgetHostRom.HYPER_OS_MIUI -> "澎湃OS / MIUI"
        WidgetHostRom.ORIGIN_OS -> "OriginOS"
        WidgetHostRom.HARMONY_EMUI -> "HarmonyOS / EMUI"
        WidgetHostRom.MAGIC_OS -> "MagicOS"
        WidgetHostRom.ONE_UI -> "One UI"
        WidgetHostRom.FLYME -> "Flyme"
        WidgetHostRom.AOSP_OTHER -> "原生 Android"
    }

    fun isStrictSwipeKillRom(rom: WidgetHostRom): Boolean = rom != WidgetHostRom.AOSP_OTHER

    fun hasPostNotificationsPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return runCatching {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    fun areSystemNotificationsEnabled(context: Context): Boolean {
        return runCatching {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }.getOrDefault(true)
    }

    fun isMediaNotificationChannelEnabled(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true
        return runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return true
            val ch = nm.getNotificationChannel(PlaybackService.MEDIA_NOTIFICATION_CHANNEL_ID)
            // 首次起播前渠道尚未创建时视为未被用户禁用
            ch == null || ch.importance != NotificationManager.IMPORTANCE_NONE
        }.getOrDefault(true)
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        return runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
            pm.isIgnoringBatteryOptimizations(context.packageName)
        }.getOrDefault(false)
    }

    fun isSystemBackgroundRestricted(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return false
        return runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
            am.isBackgroundRestricted
        }.getOrDefault(false)
    }

    fun diagnose(
        context: Context,
        keepPlayingOnTaskRemoved: Boolean = PlaybackService.keepPlayingOnTaskRemovedEnabled
    ): BackgroundKeepAliveDiagnostics {
        val rom = detectCurrentRom()
        val appBgGuardian = AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)
        val appNotifMedia = AppPermissionManager.isPermissionEnabled(AppPermissionType.NOTIFICATION_MEDIA)
        val postNotif = hasPostNotificationsPermission(context)
        val sysNotif = areSystemNotificationsEnabled(context)
        val channelOk = isMediaNotificationChannelEnabled(context)
        val batteryIgnored = isIgnoringBatteryOptimizations(context)
        val bgRestricted = isSystemBackgroundRestricted(context)

        return evaluateDiagnostics(
            rom = rom,
            isAppKeepAliveSwitchEnabled = keepPlayingOnTaskRemoved,
            isBackgroundGuardianEnabled = appBgGuardian,
            isNotificationMediaAppEnabled = appNotifMedia,
            hasPostNotificationsPermission = postNotif,
            areSystemNotificationsEnabled = sysNotif,
            isMediaChannelEnabled = channelOk,
            isIgnoringBatteryOptimizations = batteryIgnored,
            isBackgroundRestricted = bgRestricted
        )
    }

    internal fun evaluateDiagnostics(
        rom: WidgetHostRom,
        isAppKeepAliveSwitchEnabled: Boolean,
        isBackgroundGuardianEnabled: Boolean,
        isNotificationMediaAppEnabled: Boolean,
        hasPostNotificationsPermission: Boolean,
        areSystemNotificationsEnabled: Boolean,
        isMediaChannelEnabled: Boolean,
        isIgnoringBatteryOptimizations: Boolean,
        isBackgroundRestricted: Boolean
    ): BackgroundKeepAliveDiagnostics {
        val notifOk = isNotificationMediaAppEnabled &&
            hasPostNotificationsPermission &&
            areSystemNotificationsEnabled &&
            isMediaChannelEnabled

        val level = when {
            isBackgroundRestricted -> BackgroundKeepAliveHealthLevel.RESTRICTED_BY_SYSTEM
            !isAppKeepAliveSwitchEnabled || !isBackgroundGuardianEnabled || !notifOk || !isIgnoringBatteryOptimizations ->
                BackgroundKeepAliveHealthLevel.NEEDS_PERMISSION_OR_TOGGLE
            isStrictSwipeKillRom(rom) -> BackgroundKeepAliveHealthLevel.NEEDS_OEM_POLICY_AND_LOCK
            else -> BackgroundKeepAliveHealthLevel.READY
        }

        val romName = shortLabelFor(rom)
        val (headline, detail) = when (level) {
            BackgroundKeepAliveHealthLevel.RESTRICTED_BY_SYSTEM -> {
                "系统已限制后台运行" to "检测到系统已将微风音乐设为「后台受限」，划卡或熄屏后会立即断播，请点击前往解除电池限制"
            }
            BackgroundKeepAliveHealthLevel.NEEDS_PERMISSION_OR_TOGGLE -> {
                val missing = buildList {
                    if (!isAppKeepAliveSwitchEnabled) add("应用内后台播放开关")
                    if (!isBackgroundGuardianEnabled) add("后台守护权限开关")
                    if (!isNotificationMediaAppEnabled) add("通知媒体控制开关")
                    if (!hasPostNotificationsPermission) add("系统通知权限")
                    else if (!areSystemNotificationsEnabled) add("系统通知总开关")
                    else if (!isMediaChannelEnabled) add("音乐播放通知渠道")
                    if (!isIgnoringBatteryOptimizations) add("电池优化白名单")
                }
                "后台保活待补齐（缺 ${missing.size} 项）" to "待开启：${missing.joinToString("、")}，点击打开 $romName 适配向导一键配置"
            }
            BackgroundKeepAliveHealthLevel.NEEDS_OEM_POLICY_AND_LOCK -> {
                if (rom == WidgetHostRom.COLOR_OS) {
                    "基础权限已就绪 · 建议完成 ColorOS 防划卡配置" to
                        "已获通知与电池白名单；ColorOS 划掉最近任务仍需核对「完全后台行为 + 自启动 + 多任务卡片加锁」，点击查看直达向导"
                } else {
                    "基础权限已就绪 · 建议核对 $romName 防杀策略" to
                        "已获通知与电池白名单；$romName 清理后台时通常还需开启无限制/自启动并在多任务界面加锁卡片，点击查看向导"
                }
            }
            BackgroundKeepAliveHealthLevel.READY -> {
                "后台播放与防杀状态已就绪" to "媒体前台服务、唤醒锁与电池白名单均已生效，划掉最近任务或熄屏听歌将保持不断流"
            }
        }

        return BackgroundKeepAliveDiagnostics(
            rom = rom,
            isAppKeepAliveSwitchEnabled = isAppKeepAliveSwitchEnabled,
            isBackgroundGuardianEnabled = isBackgroundGuardianEnabled,
            isNotificationMediaAppEnabled = isNotificationMediaAppEnabled,
            hasPostNotificationsPermission = hasPostNotificationsPermission,
            areSystemNotificationsEnabled = areSystemNotificationsEnabled,
            isMediaChannelEnabled = isMediaChannelEnabled,
            isIgnoringBatteryOptimizations = isIgnoringBatteryOptimizations,
            isBackgroundRestricted = isBackgroundRestricted,
            healthLevel = level,
            summaryHeadline = headline,
            summaryDetail = detail
        )
    }

    internal fun batteryStrategyTargetsFor(rom: WidgetHostRom): List<OemSettingsTarget> = when (rom) {
        WidgetHostRom.COLOR_OS -> listOf(
            OemSettingsTarget("com.oplus.battery", "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity"),
            OemSettingsTarget("com.oplus.battery", "com.oplus.powermanager.fuelgaue.PowerConsumptionActivity"),
            OemSettingsTarget("com.coloros.oppoguardelf", "com.coloros.powermanager.fuelgaue.PowerUsageModelActivity"),
            OemSettingsTarget("com.coloros.oppoguardelf", "com.coloros.powermanager.fuelgaue.PowerConsumptionActivity")
        )
        WidgetHostRom.HYPER_OS_MIUI -> listOf(
            OemSettingsTarget("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity"),
            OemSettingsTarget("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsContainerManagementActivity")
        )
        WidgetHostRom.ORIGIN_OS -> listOf(
            OemSettingsTarget("com.vivo.abe", "com.vivo.applicationbehaviorengine.ui.ExcessivePowerManagerActivity"),
            OemSettingsTarget("com.iqoo.powersaving", "com.iqoo.powersaving.PowerSavingManagerActivity")
        )
        WidgetHostRom.HARMONY_EMUI -> listOf(
            OemSettingsTarget("com.huawei.systemmanager", "com.huawei.systemmanager.power.ui.HwPowerManagerActivity")
        )
        WidgetHostRom.MAGIC_OS -> listOf(
            OemSettingsTarget("com.hihonor.systemmanager", "com.hihonor.systemmanager.power.ui.HwPowerManagerActivity"),
            OemSettingsTarget("com.huawei.systemmanager", "com.huawei.systemmanager.power.ui.HwPowerManagerActivity")
        )
        WidgetHostRom.ONE_UI -> listOf(
            OemSettingsTarget("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
            OemSettingsTarget("com.samsung.android.sm_cn", "com.samsung.android.sm.battery.ui.BatteryActivity"),
            OemSettingsTarget("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity")
        )
        WidgetHostRom.FLYME -> listOf(
            OemSettingsTarget("com.meizu.safe", "com.meizu.safe.powerui.PowerAppPermissionActivity")
        )
        WidgetHostRom.AOSP_OTHER -> emptyList()
    }

    internal fun autoStartTargetsFor(rom: WidgetHostRom): List<OemSettingsTarget> = when (rom) {
        WidgetHostRom.COLOR_OS -> listOf(
            OemSettingsTarget("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
            OemSettingsTarget("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            OemSettingsTarget("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
            OemSettingsTarget("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity")
        )
        WidgetHostRom.HYPER_OS_MIUI -> listOf(
            OemSettingsTarget("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
        )
        WidgetHostRom.ORIGIN_OS -> listOf(
            OemSettingsTarget("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            OemSettingsTarget("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
            OemSettingsTarget("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity")
        )
        WidgetHostRom.HARMONY_EMUI -> listOf(
            OemSettingsTarget("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            OemSettingsTarget("com.huawei.systemmanager", "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity"),
            OemSettingsTarget("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity")
        )
        WidgetHostRom.MAGIC_OS -> listOf(
            OemSettingsTarget("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            OemSettingsTarget("com.hihonor.systemmanager", "com.hihonor.systemmanager.appcontrol.activity.StartupAppControlActivity"),
            OemSettingsTarget("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity")
        )
        WidgetHostRom.FLYME -> listOf(
            OemSettingsTarget("com.meizu.safe", "com.meizu.safe.permission.SmartBGActivity"),
            OemSettingsTarget("com.meizu.safe", "com.meizu.safe.security.HomeActivity")
        )
        WidgetHostRom.ONE_UI, WidgetHostRom.AOSP_OTHER -> emptyList()
    }

    fun buildOemKeepAliveGuidance(rom: WidgetHostRom): OemBackgroundKeepAliveGuidance = when (rom) {
        WidgetHostRom.COLOR_OS -> OemBackgroundKeepAliveGuidance(
            rom = rom,
            shortRomLabel = "ColorOS",
            title = "ColorOS（OPPO / 一加 / 真我）后台保活适配",
            subtitle = "微风音乐已启用标准 Media3 媒体前台服务、专用通知渠道与防休眠网络唤醒锁；ColorOS 的 Athena 后台管家对侧载包单卡上滑会直接按 UID 强杀进程，即使已忽略原生电池优化也必须配合以下 3 项系统策略。",
            swipeKillExplanation = "为什么看到通知栏播放卡片且已加电池白名单，划掉后台仍会停播？因为 ColorOS 13–16 的任务清理器默认仅对商店白名单头部音乐应用放行单卡上滑；对侧载应用必须「允许完全后台行为 + 允许自启动 + 最近任务卡片加锁」才能在一键清理/退后台时不中断。",
            checklistSteps = listOf(
                "开启「完全后台行为」：点下方「耗电与完全后台」，进入应用信息 → 耗电管理，开启「允许完全后台行为 / 允许后台运行」，关闭「应用速冻」或智能省电优化",
                "开启「允许自启动」：点下方「自启动管理」（或设置 → 应用 → 自启动），找到「微风音乐」开启开关，确保后台自动切歌与蓝牙恢复不被 Hans 冻结",
                "锁定多任务卡片（最关键）：底部上滑停顿进入最近任务，点击微风音乐卡片右上角「⋮」菜单（或下拉卡片）选择「锁定」，出现锁形图标后清理后台绝不停播",
                "保持媒体通知开启：确认系统通知与「音乐播放控制」渠道保持允许，锁屏与流体云播放卡片可随时控制"
            ),
            batteryButtonLabel = "耗电与完全后台",
            autoStartButtonLabel = "自启动管理",
            supportsAutoStartJump = true,
            fallbackBatteryToast = "已打开微风音乐应用信息：请进入「耗电管理」开启「允许完全后台行为 / 允许后台运行」并关闭应用速冻",
            fallbackAutoStartToast = "已打开微风音乐应用信息：请进入「耗电管理 / 权限」或「设置 → 应用 → 自启动」开启微风音乐自启动"
        )
        WidgetHostRom.HYPER_OS_MIUI -> OemBackgroundKeepAliveGuidance(
            rom = rom,
            shortRomLabel = "澎湃OS / MIUI",
            title = "小米澎湃OS / MIUI 后台保活适配",
            subtitle = "澎湃OS / MIUI 的神隐模式（PowerKeeper）会在应用退后台约 10 分钟或清理任务时回收非无限制应用，建议按以下 3 步设为最高保活等级。",
            swipeKillExplanation = "原生 AOSP 电池白名单不会自动同步小米「省电策略」；只有把省电策略改为「无限制」并开启自启动与多任务加锁，清理后台才不会打断听歌。",
            checklistSteps = listOf(
                "设置省电策略为「无限制」：点下方「省电策略无限制」，选择「无限制」（勿选智能限制后台）",
                "开启「自启动」：点下方「自启动管理」，开启「微风音乐」允许后台自启动",
                "最近任务加锁：进入多任务界面，长按微风音乐卡片 → 点击小锁图标锁定卡片，一键清理时自动豁免",
                "允许常驻通知与锁屏显示：确认通知权限与锁屏通知已开启，确保媒体控件持续可见"
            ),
            batteryButtonLabel = "省电策略无限制",
            autoStartButtonLabel = "自启动管理",
            supportsAutoStartJump = true,
            fallbackBatteryToast = "请在应用信息中点击「省电策略」→ 选择「无限制」",
            fallbackAutoStartToast = "请在应用信息中开启「自启动」开关"
        )
        WidgetHostRom.ORIGIN_OS -> OemBackgroundKeepAliveGuidance(
            rom = rom,
            shortRomLabel = "OriginOS",
            title = "vivo OriginOS / iQOO 后台保活适配",
            subtitle = "OriginOS 的 PEM 墓碑与后台高耗电管理策略较激进，需同时允许「后台高耗电」与「自启动」并加锁卡片。",
            swipeKillExplanation = "仅忽略原生电池优化不足以解除 OriginOS 的后台冻结；将耗电管理设为「允许后台高耗电」并下滑锁定任务卡后，熄屏与清理后台即可稳定播放。",
            checklistSteps = listOf(
                "允许后台高耗电：点下方「后台高耗电设置」，将「微风音乐」设为「允许后台高耗电」",
                "开启自启动与关联启动：点下方「自启动管理」，允许「微风音乐」自启动",
                "锁定后台任务卡：进入最近任务界面，下拉微风音乐卡片（或点击右上角图标）点击「锁定」",
                "确认通知栏常驻权限：保持通知权限开启，让系统原子随身听与媒体卡片稳定存活"
            ),
            batteryButtonLabel = "后台高耗电设置",
            autoStartButtonLabel = "自启动管理",
            supportsAutoStartJump = true,
            fallbackBatteryToast = "请进入「耗电 → 后台耗电管理」将微风音乐设为「允许后台高耗电」",
            fallbackAutoStartToast = "请进入「权限 → 自启动」开启微风音乐"
        )
        WidgetHostRom.HARMONY_EMUI -> OemBackgroundKeepAliveGuidance(
            rom = rom,
            shortRomLabel = "HarmonyOS / EMUI",
            title = "华为 HarmonyOS / EMUI 后台保活适配",
            subtitle = "华为手机管家「应用启动管理」默认开启自动管理，会在熄屏或切后台时智能回收进程，需切换为手动管理并全开三项。",
            swipeKillExplanation = "关闭自动管理并打开「允许后台活动」后，配合多任务下拉加锁即可在清理后台时保持持续播放。",
            checklistSteps = listOf(
                "改设为「手动管理」：点下方「应用启动管理」，关闭微风音乐的「自动管理」，打开「允许自启动 / 允许关联启动 / 允许后台活动」",
                "关闭电池优化：点下方「电池白名单」，将微风音乐设为「不允许（忽略电池优化）」",
                "多任务卡片加锁：进入最近任务列表，向下拖动微风音乐卡片出现锁形图标即完成防清理加锁"
            ),
            batteryButtonLabel = "电池与耗电设置",
            autoStartButtonLabel = "应用启动管理",
            supportsAutoStartJump = true,
            fallbackBatteryToast = "请进入「耗电详情 → 应用启动管理」关闭自动管理并允许后台活动",
            fallbackAutoStartToast = "请前往「设置 → 应用和服务 → 应用启动管理」关闭微风音乐自动管理并全开三项"
        )
        WidgetHostRom.MAGIC_OS -> OemBackgroundKeepAliveGuidance(
            rom = rom,
            shortRomLabel = "MagicOS",
            title = "荣耀 MagicOS 后台保活适配",
            subtitle = "荣耀手机管家会在息屏与清理任务时自动托管后台应用，请将「应用启动管理」设为手动并允许后台活动。",
            swipeKillExplanation = "在 MagicOS 中关闭自动管理、允许后台活动并给多任务卡片加锁后，划卡清理与长时间熄屏听歌均不会断流。",
            checklistSteps = listOf(
                "关闭自动管理：点下方「应用启动管理」，关闭微风音乐「自动管理」，同时勾选「允许自启动」「允许后台活动」",
                "确认电池优化白名单：点击下方按钮将微风音乐设为「不优化」",
                "锁定最近任务卡：进入多任务界面，下拉微风音乐卡片上锁，避免一键清理误杀"
            ),
            batteryButtonLabel = "电池与耗电设置",
            autoStartButtonLabel = "应用启动管理",
            supportsAutoStartJump = true,
            fallbackBatteryToast = "请在应用信息中进入「耗电详情 → 应用启动管理」允许后台活动",
            fallbackAutoStartToast = "请前往「手机管家 → 应用启动管理」关闭微风音乐自动管理"
        )
        WidgetHostRom.ONE_UI -> OemBackgroundKeepAliveGuidance(
            rom = rom,
            shortRomLabel = "One UI",
            title = "三星 One UI 后台保活适配",
            subtitle = "三星设备维护的「深度休眠」与「已优化」电池模式会在后台强停音频进程，请将电池模式设为「不受限制」。",
            swipeKillExplanation = "将微风音乐电池用量设为「不受限制」并从休眠应用列表中移除，即可配合多任务「保持打开」稳定后台播放。",
            checklistSteps = listOf(
                "电池模式设为「不受限制」：点下方「电池不受限制」，进入 应用信息 → 电池 → 选择「不受限制」",
                "移出休眠列表：在「设置 → 电池 → 后台使用限制」中确认微风音乐不在休眠/深度休眠列表中，可加入「从不自动休眠」",
                "多任务保持打开：进入最近任务点击顶部微风音乐图标 → 选择「保持打开」防止一键关闭"
            ),
            batteryButtonLabel = "电池不受限制",
            autoStartButtonLabel = null,
            supportsAutoStartJump = false,
            fallbackBatteryToast = "请进入「电池」选择「不受限制」"
        )
        WidgetHostRom.FLYME -> OemBackgroundKeepAliveGuidance(
            rom = rom,
            shortRomLabel = "Flyme",
            title = "魅族 Flyme 后台保活适配",
            subtitle = "Flyme 手机管家默认采用智能后台策略，需将后台管理切换为「允许后台运行」。",
            swipeKillExplanation = "将微风音乐设为「允许后台运行」并在多任务中加锁卡片，可彻底避免划卡停播。",
            checklistSteps = listOf(
                "允许后台运行：点下方「后台管理设置」，将微风音乐设为「允许后台运行」",
                "忽略电池优化：确认已加入系统电池白名单",
                "锁定多任务卡片：在最近任务界面长按或点击微风音乐卡片右上角进行加锁"
            ),
            batteryButtonLabel = "电池优化设置",
            autoStartButtonLabel = "后台管理设置",
            supportsAutoStartJump = true,
            fallbackBatteryToast = "请进入应用权限与电池设置，将微风音乐设为「允许后台运行」",
            fallbackAutoStartToast = "请前往「手机管家 → 权限管理 → 后台管理」允许微风音乐后台运行"
        )
        WidgetHostRom.AOSP_OTHER -> OemBackgroundKeepAliveGuidance(
            rom = rom,
            shortRomLabel = "原生 Android",
            title = "原生 Android 后台播放保活指南",
            subtitle = "微风音乐已启用标准 Media3 `mediaPlayback` 前台服务、`stopWithTask=\"false\"` 与防休眠网络唤醒锁，原生 Android 授权通知与电池不优化后划掉最近任务即可直接保活。",
            swipeKillExplanation = "若仍在划卡或熄屏后停播，请检查系统「应用信息 → 电池」是否误设为「受限制」，以及系统通知权限与「音乐播放控制」渠道是否开启。",
            checklistSteps = listOf(
                "确保「系统通知权限」与「音乐播放控制」通知渠道已开启，通知栏可见媒体卡片",
                "点击下方「电池不受限制」，将电池用量设为「不受限制 / 不优化」",
                "确认「设置 → 播放与常规 → 底部任务栏清理后保持后台播放」开关处于开启状态"
            ),
            batteryButtonLabel = "电池不受限制",
            autoStartButtonLabel = null,
            supportsAutoStartJump = false,
            fallbackBatteryToast = "请在应用信息中进入「电池 / 应用电池用量」设为「不受限制」"
        )
    }

    fun openMediaNotificationSettings(context: Context): Boolean {
        val channelIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = runCatching {
                context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            }.getOrNull()
            val hasChannel = runCatching {
                nm?.getNotificationChannel(PlaybackService.MEDIA_NOTIFICATION_CHANNEL_ID) != null
            }.getOrDefault(false)
            if (hasChannel) {
                Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    putExtra(Settings.EXTRA_CHANNEL_ID, PlaybackService.MEDIA_NOTIFICATION_CHANNEL_ID)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            } else null
        } else null

        if (channelIntent != null && tryStartActivity(context, channelIntent)) {
            return true
        }
        val appNotifIntent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (tryStartActivity(context, appNotifIntent)) {
            return true
        }
        return openAppDetailsSettings(context)
    }

    fun requestIgnoreBatteryOptimizations(context: Context): Boolean {
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)) {
            Toast.makeText(context, "请先在「权限管理」开启后台保活守护权限", Toast.LENGTH_SHORT).show()
            return false
        }
        val directIntent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (tryStartActivity(context, directIntent)) {
            return true
        }
        val listIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (tryStartActivity(context, listIntent)) {
            return true
        }
        return openAppDetailsSettings(context)
    }

    fun openOemBatteryStrategySettings(
        context: Context,
        rom: WidgetHostRom = detectCurrentRom()
    ): Boolean {
        val guidance = buildOemKeepAliveGuidance(rom)
        val targets = batteryStrategyTargetsFor(rom)
        val appLabel = runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(context.applicationInfo).toString()
        }.getOrDefault("微风音乐")

        for (target in targets) {
            val intent = Intent().apply {
                component = ComponentName(target.packageName, target.className)
                putExtra("package_name", context.packageName)
                putExtra("package_label", appLabel)
                putExtra("packageName", context.packageName)
                putExtra("extra_pkgname", context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (isSafeExportedTarget(context, intent) && tryStartActivity(context, intent)) {
                return true
            }
        }
        // ColorOS 14–16 等系统往往对 com.oplus.battery 内部页设为非 exported；
        // 直接落到微风音乐「应用信息」页（内含「耗电管理 → 允许完全后台行为」）并附带清晰指引 Toast
        val opened = openAppDetailsSettings(context)
        if (opened && guidance.fallbackBatteryToast.isNotBlank()) {
            Toast.makeText(context, guidance.fallbackBatteryToast, Toast.LENGTH_LONG).show()
        }
        return opened
    }

    fun openOemAutoStartSettings(
        context: Context,
        rom: WidgetHostRom = detectCurrentRom()
    ): Boolean {
        val guidance = buildOemKeepAliveGuidance(rom)
        val targets = autoStartTargetsFor(rom)
        for (target in targets) {
            val intent = Intent().apply {
                component = ComponentName(target.packageName, target.className)
                putExtra("package_name", context.packageName)
                putExtra("packageName", context.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (isSafeExportedTarget(context, intent) && tryStartActivity(context, intent)) {
                return true
            }
        }
        val opened = openAppDetailsSettings(context)
        if (opened && guidance.fallbackAutoStartToast.isNotBlank()) {
            Toast.makeText(context, guidance.fallbackAutoStartToast, Toast.LENGTH_LONG).show()
        }
        return opened
    }

    fun openAppDetailsSettings(context: Context): Boolean {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return tryStartActivity(context, intent)
    }

    private fun isSafeExportedTarget(context: Context, intent: Intent): Boolean {
        return runCatching {
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.resolveActivity(
                    intent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
            }
            val info = resolved?.activityInfo ?: return false
            info.exported && info.permission.isNullOrBlank()
        }.getOrDefault(false)
    }

    private fun tryStartActivity(context: Context, intent: Intent): Boolean {
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
