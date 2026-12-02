package com.concept.music

import com.concept.music.service.BackgroundKeepAliveAdapter
import com.concept.music.service.BackgroundKeepAliveHealthLevel
import com.concept.music.widget.WidgetHostRom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BackgroundKeepAliveTest {

    private fun resolveProjectRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        repeat(5) {
            if (dir != null && File(dir, "app/src/main/AndroidManifest.xml").exists()) return dir!!
            dir = dir?.parentFile
        }
        return File(".")
    }

    @Test
    fun evaluateDiagnosticsProducesAccurateHealthLevelAcrossAospAndOemRoms() {
        // 1. 原生 Android 全项就绪 -> READY
        val aospReady = BackgroundKeepAliveAdapter.evaluateDiagnostics(
            rom = WidgetHostRom.AOSP_OTHER,
            isAppKeepAliveSwitchEnabled = true,
            isBackgroundGuardianEnabled = true,
            isNotificationMediaAppEnabled = true,
            hasPostNotificationsPermission = true,
            areSystemNotificationsEnabled = true,
            isMediaChannelEnabled = true,
            isIgnoringBatteryOptimizations = true,
            isBackgroundRestricted = false
        )
        assertEquals(BackgroundKeepAliveHealthLevel.READY, aospReady.healthLevel)
        assertTrue(aospReady.isNotificationReady)
        assertTrue(aospReady.isBatteryReady)

        // 2. ColorOS 通知与原生电池白名单均已开 -> 仍提示 NEEDS_OEM_POLICY_AND_LOCK（明确告知还需完全后台行为 + 自启动 + 加锁）
        val colorOsPartial = BackgroundKeepAliveAdapter.evaluateDiagnostics(
            rom = WidgetHostRom.COLOR_OS,
            isAppKeepAliveSwitchEnabled = true,
            isBackgroundGuardianEnabled = true,
            isNotificationMediaAppEnabled = true,
            hasPostNotificationsPermission = true,
            areSystemNotificationsEnabled = true,
            isMediaChannelEnabled = true,
            isIgnoringBatteryOptimizations = true,
            isBackgroundRestricted = false
        )
        assertEquals(BackgroundKeepAliveHealthLevel.NEEDS_OEM_POLICY_AND_LOCK, colorOsPartial.healthLevel)
        assertTrue(colorOsPartial.summaryDetail.contains("ColorOS"))
        assertTrue(colorOsPartial.summaryDetail.contains("加锁"))

        // 3. Android 13+ 未授予 POST_NOTIFICATIONS -> NEEDS_PERMISSION_OR_TOGGLE
        val missingPostNotif = BackgroundKeepAliveAdapter.evaluateDiagnostics(
            rom = WidgetHostRom.AOSP_OTHER,
            isAppKeepAliveSwitchEnabled = true,
            isBackgroundGuardianEnabled = true,
            isNotificationMediaAppEnabled = true,
            hasPostNotificationsPermission = false,
            areSystemNotificationsEnabled = true,
            isMediaChannelEnabled = true,
            isIgnoringBatteryOptimizations = true,
            isBackgroundRestricted = false
        )
        assertEquals(BackgroundKeepAliveHealthLevel.NEEDS_PERMISSION_OR_TOGGLE, missingPostNotif.healthLevel)
        assertFalse(missingPostNotif.isNotificationReady)
        assertTrue(missingPostNotif.summaryDetail.contains("系统通知权限"))

        // 4. 媒体通知渠道被关闭 -> NEEDS_PERMISSION_OR_TOGGLE
        val blockedChannel = BackgroundKeepAliveAdapter.evaluateDiagnostics(
            rom = WidgetHostRom.HYPER_OS_MIUI,
            isAppKeepAliveSwitchEnabled = true,
            isBackgroundGuardianEnabled = true,
            isNotificationMediaAppEnabled = true,
            hasPostNotificationsPermission = true,
            areSystemNotificationsEnabled = true,
            isMediaChannelEnabled = false,
            isIgnoringBatteryOptimizations = true,
            isBackgroundRestricted = false
        )
        assertEquals(BackgroundKeepAliveHealthLevel.NEEDS_PERMISSION_OR_TOGGLE, blockedChannel.healthLevel)
        assertFalse(blockedChannel.isNotificationReady)

        // 5. 系统标记后台受限 (isBackgroundRestricted = true) -> RESTRICTED_BY_SYSTEM 最高优先级警告
        val restricted = BackgroundKeepAliveAdapter.evaluateDiagnostics(
            rom = WidgetHostRom.COLOR_OS,
            isAppKeepAliveSwitchEnabled = true,
            isBackgroundGuardianEnabled = true,
            isNotificationMediaAppEnabled = true,
            hasPostNotificationsPermission = true,
            areSystemNotificationsEnabled = true,
            isMediaChannelEnabled = true,
            isIgnoringBatteryOptimizations = false,
            isBackgroundRestricted = true
        )
        assertEquals(BackgroundKeepAliveHealthLevel.RESTRICTED_BY_SYSTEM, restricted.healthLevel)
        assertFalse(restricted.isBatteryReady)
    }

    @Test
    fun allEightRomsProvideCompleteGuidanceAndSafeOemIntentTargets() {
        for (rom in WidgetHostRom.entries) {
            val guidance = BackgroundKeepAliveAdapter.buildOemKeepAliveGuidance(rom)
            assertTrue("${rom.name} 应有清晰标题", guidance.title.isNotBlank())
            assertTrue("${rom.name} 应有划卡机制说明", guidance.swipeKillExplanation.isNotBlank())
            assertTrue("${rom.name} 应提供至少 3 步配置清单", guidance.checklistSteps.size >= 3)
            assertTrue("${rom.name} 电池按钮文案不应为空", guidance.batteryButtonLabel.isNotBlank())
        }

        // ColorOS 重点校验
        val colorOsBatteryTargets = BackgroundKeepAliveAdapter.batteryStrategyTargetsFor(WidgetHostRom.COLOR_OS)
        val colorOsAutoStartTargets = BackgroundKeepAliveAdapter.autoStartTargetsFor(WidgetHostRom.COLOR_OS)
        assertTrue(colorOsBatteryTargets.any { it.packageName == "com.oplus.battery" })
        assertTrue(colorOsAutoStartTargets.any { it.packageName == "com.oplus.safecenter" })
        val colorOsGuide = BackgroundKeepAliveAdapter.buildOemKeepAliveGuidance(WidgetHostRom.COLOR_OS)
        assertTrue(colorOsGuide.checklistSteps.any { it.contains("完全后台行为") })
        assertTrue(colorOsGuide.checklistSteps.any { it.contains("自启动") })
        assertTrue(colorOsGuide.checklistSteps.any { it.contains("锁定") })

        // 主流国产 ROM 均应配置直达目标候选
        for (rom in listOf(
            WidgetHostRom.HYPER_OS_MIUI,
            WidgetHostRom.ORIGIN_OS,
            WidgetHostRom.HARMONY_EMUI,
            WidgetHostRom.MAGIC_OS,
            WidgetHostRom.FLYME
        )) {
            assertTrue("${rom.name} 应配置电池策略目标", BackgroundKeepAliveAdapter.batteryStrategyTargetsFor(rom).isNotEmpty())
            assertTrue("${rom.name} 应配置自启动目标", BackgroundKeepAliveAdapter.autoStartTargetsFor(rom).isNotEmpty())
        }
        assertTrue(BackgroundKeepAliveAdapter.batteryStrategyTargetsFor(WidgetHostRom.ONE_UI).isNotEmpty())
    }

    @Test
    fun manifestServiceAndRuntimeNotificationContractsAreHardened() {
        val root = resolveProjectRoot()
        val manifest = File(root, "app/src/main/AndroidManifest.xml").readText(Charsets.UTF_8)
        assertTrue(
            "PlaybackService 必须显式声明 android:stopWithTask=\"false\"",
            manifest.contains("""android:stopWithTask="false"""")
        )
        for (pkg in listOf(
            "com.oplus.battery",
            "com.oplus.safecenter",
            "com.miui.securitycenter",
            "com.miui.powerkeeper",
            "com.vivo.permissionmanager",
            "com.huawei.systemmanager",
            "com.hihonor.systemmanager",
            "com.samsung.android.lool",
            "com.meizu.safe"
        )) {
            assertTrue("AndroidManifest <queries> 应声明 $pkg", manifest.contains("""android:name="$pkg""""))
        }

        val serviceCode = File(root, "app/src/main/java/com/concept/music/service/PlaybackService.kt")
            .readText(Charsets.UTF_8)
        assertTrue("PlaybackService 应创建专用媒体通知渠道", serviceCode.contains("MEDIA_NOTIFICATION_CHANNEL_ID"))
        assertTrue("PlaybackService 应使用标准单色小图标 ic_notif_breeze_small", serviceCode.contains("R.drawable.ic_notif_breeze_small"))
        assertTrue("PlaybackService 应监听 onForegroundServiceStartNotAllowedException", serviceCode.contains("onForegroundServiceStartNotAllowedException"))
        assertTrue("PlaybackService 应在非保活退出时调用 pauseAllPlayersAndStopSelf()", serviceCode.contains("pauseAllPlayersAndStopSelf()"))
        assertTrue("PlaybackService 应检查后台切歌解析态避免误停", serviceCode.contains("PlaybackCoordinator.isResolvingTrackInBackground"))
        assertTrue("PlaybackService 应对手机/平板按 BACKGROUND_GUARDIAN 启用 WAKE_MODE_NETWORK", serviceCode.contains("AppPermissionType.BACKGROUND_GUARDIAN") && serviceCode.contains("C.WAKE_MODE_NETWORK"))

        val notifIconXml = File(root, "app/src/main/res/drawable/ic_notif_breeze_small.xml").readText(Charsets.UTF_8)
        assertTrue("通知小图标必须为 24dp 矢量图", notifIconXml.contains("""android:width="24dp""""))
        assertFalse("通知小图标不得包含渐变避免状态栏纯白方块", notifIconXml.contains("<gradient"))

        val scaffoldCode = File(root, "app/src/main/java/com/concept/music/ui/navigation/MainAppScaffold.kt")
            .readText(Charsets.UTF_8)
        assertTrue(
            "MainAppScaffold 应在 Android 13+ 动态申请 POST_NOTIFICATIONS",
            scaffoldCode.contains("POST_NOTIFICATIONS") && scaffoldCode.contains("RequestPermission()")
        )

        val vmCode = File(root, "app/src/main/java/com/concept/music/ui/viewmodel/MusicPlayerViewModel.kt")
            .readText(Charsets.UTF_8)
        assertTrue(
            "MusicPlayerViewModel 前台起播应调用 ensurePlaybackServiceStarted 确保服务进入 Started 态",
            vmCode.contains("PlaybackService.ensurePlaybackServiceStarted")
        )
        assertTrue(
            "MusicPlayerViewModel.onCleared 在划卡保活继续播放时不得误按手动停止结算",
            vmCode.contains("continuingInBackground")
        )
    }
}
