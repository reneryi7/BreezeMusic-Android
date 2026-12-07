package com.concept.music.widget

import android.app.Activity
import android.app.AppOpsManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import android.widget.RemoteViews
import com.concept.music.util.SecurityGuards
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

/**
 * 主流国产与原生 Android ROM 识别枚举（用于桌面小组件一键添加适配与权限引导）
 */
enum class WidgetHostRom(val displayName: String) {
    COLOR_OS("ColorOS / OPPO · 一加 · 真我"),
    HYPER_OS_MIUI("小米澎湃OS / MIUI"),
    ORIGIN_OS("vivo OriginOS / iQOO"),
    HARMONY_EMUI("华为 HarmonyOS / EMUI"),
    MAGIC_OS("荣耀 MagicOS"),
    ONE_UI("三星 One UI"),
    FLYME("魅族 Flyme"),
    AOSP_OTHER("Android 桌面")
}

enum class WidgetPinPermissionState {
    GRANTED,
    DENIED,
    UNKNOWN
}

enum class WidgetPinAttemptStatus {
    /** 已成功向桌面发出请求（通常弹出系统确认框，需结合 ID 集合增量或回调核实结果） */
    REQUESTED_AWAIT_CONFIRM,
    /** 澎湃OS/MIUI 等系统可能不弹窗直接静默添加 */
    REQUESTED_MAY_PIN_SILENTLY,
    /** 检测到「创建桌面快捷方式」权限被系统拒绝 */
    BLOCKED_BY_PERMISSION,
    /** OriginOS 等官方明确限定侧载 APK 须通过桌面经典小组件库手动添加，直接展示清晰引导（同时允许手动强试） */
    OEM_MANUAL_RECOMMENDED,
    /** 当前桌面声明不支持或直接拒绝了原生添加请求 */
    LAUNCHER_UNSUPPORTED
}

enum class WidgetPinStrategy(val label: String) {
    /** 零载荷标准通道：extras=null（由桌面直接读取静态 previewImage/previewLayout）+ 显式签名 FLAG_MUTABLE 回调（保留 EXTRA_APPWIDGET_ID） */
    STANDARD_CLEAN("标准零载荷通道"),
    /** 极简直通通道：extras=null 且 successCallback=null（纯原生 AOSP 最小调用，配合 ID 差值与 Provider onUpdate 确认落地） */
    MINIMAL_NO_CALLBACK("极简直通通道")
}

data class WidgetPinAttemptResult(
    val status: WidgetPinAttemptStatus,
    val rom: WidgetHostRom,
    val launcherPackage: String,
    val beforeWidgetCount: Int,
    val requestAccepted: Boolean,
    val isSupported: Boolean = requestAccepted,
    val strategy: WidgetPinStrategy = WidgetPinStrategy.STANDARD_CLEAN,
    val beforeWidgetIds: Set<Int> = emptySet()
)

data class OemWidgetPinGuidance(
    val rom: WidgetHostRom,
    val title: String,
    val subtitle: String,
    val permissionTip: String,
    val manualSteps: List<String>,
    val supportsDirectPermissionJump: Boolean,
    val desktopToastHint: String = ""
)

/**
 * 全厂商桌面小组件添加适配器：
 * 1. 自动解包前台 Activity 上下文调用 AppWidgetManager.requestPinAppWidget；
 * 2. 默认传递 extras = null（规避多图 RemoteViews Binder 过载），交由桌面读取轻量 previewLayout / 静态 WebP previewImage；
 * 3. 回调使用显式 Component + 256-bit 令牌签名 + FLAG_MUTABLE（Android 14–16 合法且保留系统回传的 EXTRA_APPWIDGET_ID），
 *    同时提供「极简直通通道（null, null）」供用户手动二次验证；
 * 4. 针对 ColorOS（含 ColorOS 15/16 OplusLauncher 策略拦截实测）、澎湃OS、OriginOS、HarmonyOS、MagicOS、One UI、Flyme 提供精准权限探测、跳转与引导。
 */
object BreezeWidgetPinAdapter {

    private const val MIUI_OP_INSTALL_SHORTCUT = 10017
    private const val COLOR_OS_SHORTCUT_SETTINGS_URI =
        "content://settings/secure/launcher_shortcut_permission_settings"

    @Volatile
    private var cachedCurrentRom: WidgetHostRom? = null

    private val systemPropertyCache = ConcurrentHashMap<String, String>()

    private val systemPropertiesGetMethod: Method? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        runCatching {
            Class.forName("android.os.SystemProperties")
                .getMethod("get", String::class.java, String::class.java)
        }.getOrNull()
    }

    private val appOpsCheckOpNoThrowMethod: Method? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        runCatching {
            AppOpsManager::class.java.getMethod(
                "checkOpNoThrow",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                String::class.java
            )
        }.getOrNull()
    }

    fun detectCurrentRom(): WidgetHostRom {
        cachedCurrentRom?.let { return it }
        return detectWidgetHostRom(
            manufacturer = Build.MANUFACTURER.orEmpty(),
            brand = Build.BRAND.orEmpty(),
            display = Build.DISPLAY.orEmpty(),
            fingerprint = Build.FINGERPRINT.orEmpty(),
            oplusProp = readSystemProperty("ro.build.version.oplusrom"),
            oppoProp = readSystemProperty("ro.build.version.opporom"),
            miuiProp = readSystemProperty("ro.miui.ui.version.name"),
            vivoProp = readSystemProperty("ro.vivo.os.version"),
            harmonyProp = readSystemProperty("hw_sc.build.platform.version"),
            emuiProp = readSystemProperty("ro.build.version.emui"),
            magicProp = readSystemProperty("ro.build.version.magic"),
            flymeProp = readSystemProperty("ro.build.display.id")
        ).also { cachedCurrentRom = it }
    }

    internal fun detectWidgetHostRom(
        manufacturer: String,
        brand: String,
        display: String = "",
        fingerprint: String = "",
        oplusProp: String = "",
        oppoProp: String = "",
        miuiProp: String = "",
        vivoProp: String = "",
        harmonyProp: String = "",
        emuiProp: String = "",
        magicProp: String = "",
        flymeProp: String = ""
    ): WidgetHostRom {
        val m = manufacturer.lowercase()
        val b = brand.lowercase()
        val combined = "$m $b ${display.lowercase()} ${fingerprint.lowercase()}"

        return when {
            oplusProp.isNotBlank() || oppoProp.isNotBlank() ||
                m.contains("oppo") || m.contains("oneplus") || m.contains("realme") ||
                b.contains("oppo") || b.contains("oneplus") || b.contains("realme") -> WidgetHostRom.COLOR_OS

            miuiProp.isNotBlank() ||
                m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") ||
                b.contains("xiaomi") || b.contains("redmi") || b.contains("poco") -> WidgetHostRom.HYPER_OS_MIUI

            vivoProp.isNotBlank() ||
                m.contains("vivo") || m.contains("iqoo") ||
                b.contains("vivo") || b.contains("iqoo") -> WidgetHostRom.ORIGIN_OS

            magicProp.isNotBlank() || m.contains("honor") || b.contains("honor") -> WidgetHostRom.MAGIC_OS

            harmonyProp.isNotBlank() || emuiProp.isNotBlank() ||
                m.contains("huawei") || b.contains("huawei") -> WidgetHostRom.HARMONY_EMUI

            m.contains("samsung") || b.contains("samsung") -> WidgetHostRom.ONE_UI

            flymeProp.contains("flyme", ignoreCase = true) ||
                combined.contains("meizu") || combined.contains("flyme") -> WidgetHostRom.FLYME

            else -> WidgetHostRom.AOSP_OTHER
        }
    }

    fun resolveDefaultLauncherPackage(context: Context): String {
        return runCatching {
            val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.resolveActivity(
                    homeIntent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            }
            resolved?.activityInfo?.packageName.orEmpty()
        }.getOrDefault("")
    }

    fun checkShortcutPinPermission(context: Context, rom: WidgetHostRom = detectCurrentRom()): WidgetPinPermissionState {
        return when (rom) {
            WidgetHostRom.HYPER_OS_MIUI -> checkAppOpInt(context, MIUI_OP_INSTALL_SHORTCUT)
            WidgetHostRom.COLOR_OS -> checkColorOsShortcutSetting(context)
            else -> WidgetPinPermissionState.UNKNOWN
        }
    }

    /**
     * ColorOS 快捷方式权限最佳努力弱探测：
     * - 部分历史 ColorOS 版本通过 Settings.Secure 键值记录 `<packageName>,0/1`；
     * - ColorOS 14–16 已收紧该键（通常返回 null），因此仅当明确解析到 `pkg,0` 时才判 DENIED，其余一律回退 UNKNOWN 放行。
     */
    private fun checkColorOsShortcutSetting(context: Context): WidgetPinPermissionState {
        return runCatching {
            val raw = Settings.Secure.getString(context.contentResolver, "launcher_shortcut_permission_settings")
                ?.takeIf { it.isNotBlank() }
                ?: context.contentResolver.query(
                    Uri.parse(COLOR_OS_SHORTCUT_SETTINGS_URI),
                    arrayOf("value"),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
            parseColorOsShortcutSettingValue(raw, context.packageName)
        }.getOrDefault(WidgetPinPermissionState.UNKNOWN)
    }

    internal fun parseColorOsShortcutSettingValue(raw: String?, packageName: String): WidgetPinPermissionState {
        if (raw.isNullOrBlank() || packageName.isBlank()) return WidgetPinPermissionState.UNKNOWN
        val entries = raw.split('/', ';', '|').map { it.trim() }.filter { it.isNotEmpty() }
        for (entry in entries) {
            if (entry.equals("$packageName,0", ignoreCase = false)) {
                return WidgetPinPermissionState.DENIED
            }
            if (entry.equals("$packageName,1", ignoreCase = false)) {
                return WidgetPinPermissionState.GRANTED
            }
        }
        return WidgetPinPermissionState.UNKNOWN
    }

    private fun checkAppOpInt(context: Context, opCode: Int): WidgetPinPermissionState {
        return runCatching {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
                ?: return WidgetPinPermissionState.UNKNOWN
            val method = appOpsCheckOpNoThrowMethod ?: return WidgetPinPermissionState.UNKNOWN
            val mode = method.invoke(appOps, opCode, Process.myUid(), context.packageName) as? Int
            when (mode) {
                AppOpsManager.MODE_ALLOWED -> WidgetPinPermissionState.GRANTED
                AppOpsManager.MODE_IGNORED, AppOpsManager.MODE_ERRORED -> WidgetPinPermissionState.DENIED
                else -> WidgetPinPermissionState.UNKNOWN
            }
        }.getOrDefault(WidgetPinPermissionState.UNKNOWN)
    }

    /**
     * 使用前台 Activity 上下文向系统桌面发起添加小组件请求：
     * - 严禁携带大 Bitmap RemoteViews 进入 EXTRA_APPWIDGET_PREVIEW（避免跨进程 Binder 溢出或被桌面静默丢弃）；
     * - STANDARD_CLEAN：extras = null + 显式签名 FLAG_MUTABLE 回调（保留 EXTRA_APPWIDGET_ID）；
     * - MINIMAL_NO_CALLBACK：extras = null + successCallback = null（纯原生 AOSP 最小直通，配合 ID 集合差值核验）。
     */
    fun requestPinWidgetAdapted(
        context: Context,
        sizeClass: BreezeWidgetSizeClass,
        previewRemoteViews: RemoteViews? = null,
        strategy: WidgetPinStrategy = WidgetPinStrategy.STANDARD_CLEAN
    ): WidgetPinAttemptResult {
        val rom = detectCurrentRom()
        val launcherPkg = resolveDefaultLauncherPackage(context)
        val beforeIds = BreezeWidgetManager.snapshotActiveWidgetIds(context)
        val beforeCount = beforeIds.size
        val hostActivity = findHostActivity(context)
        val effectiveContext = hostActivity ?: context.applicationContext

        val permState = checkShortcutPinPermission(effectiveContext, rom)
        if (permState == WidgetPinPermissionState.DENIED) {
            return WidgetPinAttemptResult(
                status = WidgetPinAttemptStatus.BLOCKED_BY_PERMISSION,
                rom = rom,
                launcherPackage = launcherPkg,
                beforeWidgetCount = beforeCount,
                requestAccepted = false,
                isSupported = true,
                strategy = strategy,
                beforeWidgetIds = beforeIds
            )
        }

        // vivo OriginOS 桌面（com.bbk.launcher2）官方明文限制非原子组件平台过审 APK 端内添加，
        // 首次点击直接返回手动引导避免无响应假死，同时保留引导页内「极简模式重试」供用户自行强试。
        if (rom == WidgetHostRom.ORIGIN_OS && strategy == WidgetPinStrategy.STANDARD_CLEAN) {
            return WidgetPinAttemptResult(
                status = WidgetPinAttemptStatus.OEM_MANUAL_RECOMMENDED,
                rom = rom,
                launcherPackage = launcherPkg,
                beforeWidgetCount = beforeCount,
                requestAccepted = false,
                isSupported = false,
                strategy = strategy,
                beforeWidgetIds = beforeIds
            )
        }

        val manager = runCatching { AppWidgetManager.getInstance(effectiveContext) }.getOrNull()
        val supported = runCatching { manager?.isRequestPinAppWidgetSupported == true }.getOrDefault(false)
        if (manager == null || !supported) {
            return WidgetPinAttemptResult(
                status = WidgetPinAttemptStatus.LAUNCHER_UNSUPPORTED,
                rom = rom,
                launcherPackage = launcherPkg,
                beforeWidgetCount = beforeCount,
                requestAccepted = false,
                isSupported = false,
                strategy = strategy,
                beforeWidgetIds = beforeIds
            )
        }

        val providerClass = BreezeWidgetManager.providerClassFor(sizeClass)
        val component = ComponentName(effectiveContext.applicationContext, providerClass)
        val successCallback = if (strategy == WidgetPinStrategy.MINIMAL_NO_CALLBACK) {
            null
        } else {
            buildPinSuccessPendingIntent(effectiveContext.applicationContext, providerClass, sizeClass)
        }

        val extras = if (strategy == WidgetPinStrategy.MINIMAL_NO_CALLBACK) {
            null
        } else {
            previewRemoteViews?.let { rv ->
                Bundle().apply {
                    putParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW, rv)
                }
            }
        }

        var usedStrategy = strategy
        var accepted = runCatching {
            manager.requestPinAppWidget(component, extras, successCallback)
        }.getOrElse {
            false
        }
        if (!accepted && (extras != null || successCallback != null)) {
            usedStrategy = WidgetPinStrategy.MINIMAL_NO_CALLBACK
            accepted = runCatching {
                manager.requestPinAppWidget(component, null, null)
            }.getOrDefault(false)
        }

        if (!accepted) {
            return WidgetPinAttemptResult(
                status = WidgetPinAttemptStatus.LAUNCHER_UNSUPPORTED,
                rom = rom,
                launcherPackage = launcherPkg,
                beforeWidgetCount = beforeCount,
                requestAccepted = false,
                isSupported = supported,
                strategy = usedStrategy,
                beforeWidgetIds = beforeIds
            )
        }

        val status = when (rom) {
            WidgetHostRom.HYPER_OS_MIUI -> WidgetPinAttemptStatus.REQUESTED_MAY_PIN_SILENTLY
            else -> WidgetPinAttemptStatus.REQUESTED_AWAIT_CONFIRM
        }
        return WidgetPinAttemptResult(
            status = status,
            rom = rom,
            launcherPackage = launcherPkg,
            beforeWidgetCount = beforeCount,
            requestAccepted = true,
            isSupported = supported,
            strategy = usedStrategy,
            beforeWidgetIds = beforeIds
        )
    }

    private fun buildPinSuccessPendingIntent(
        appCtx: Context,
        providerClass: Class<*>,
        sizeClass: BreezeWidgetSizeClass
    ): PendingIntent {
        val callbackIntent = Intent(appCtx, providerClass).apply {
            action = BreezeWidgetActions.ACTION_WIDGET_PINNED
            setPackage(appCtx.packageName)
            putExtra(BreezeWidgetActions.EXTRA_PINNED_SIZE_CLASS, sizeClass.name)
            SecurityGuards.signInternalIntent(appCtx, this)
        }
        // AOSP PendingIntentRecord 在 FLAG_IMMUTABLE 下会跳过 fillIn() 并丢弃桌面回传的 EXTRA_APPWIDGET_ID；
        // 本回调严格为显式 Component + setPackage + 256-bit 令牌签名 Intent，在 Android 14–16 下使用 FLAG_MUTABLE 完全合法安全。
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val reqCode = 45_000 + sizeClass.ordinal
        return PendingIntent.getBroadcast(appCtx, reqCode, callbackIntent, flags)
    }

    /**
     * 针对当前 ROM 生成精准的权限开启说明与手动添加路径
     */
    fun buildOemPinGuidance(
        rom: WidgetHostRom,
        sizeClass: BreezeWidgetSizeClass
    ): OemWidgetPinGuidance {
        val spec = "${sizeClass.gridSpec} ${sizeClass.label}"
        return when (rom) {
            WidgetHostRom.COLOR_OS -> OemWidgetPinGuidance(
                rom = rom,
                title = "ColorOS 桌面添加适配指引",
                subtitle = "OPPO / 一加 / 真我桌面（含 ColorOS 15/16）对非应用商店侧载包或已锁定桌面布局的设备，会在系统确认页直接拦截关闭；直接从桌面「卡片 → 底部插件」放置即可，已全面适配系统硬件圆角与原地展开动画。",
                permissionTip = "如需排查端内拉起条件：① 在「应用信息 → 权限管理 → 创建桌面快捷方式」确认已设为「使用时允许」；② 前往「系统设置 → 桌面与锁屏」确认关闭「锁定桌面布局」。若两项均已就绪仍未弹框，属 ColorOS 桌面策略拦截，请直接按下方步骤手动放置。",
                manualSteps = listOf(
                    "点击下方「一键前往桌面放置」，双指在桌面空白处向内捏合（或长按空白处）进入编辑模式",
                    "点击底部「卡片」，向下滑动到页面最底部进入「插件」分区",
                    "找到「微风音乐」，点击「$spec」即可一步放到桌面",
                    "放好后，长按桌面上的微风小组件点击「设置/编辑」，可随时一键直达本工坊换肤"
                ),
                supportsDirectPermissionJump = true,
                desktopToastHint = "已返回桌面：双指捏合 → 底部「卡片」→ 滑到底部「插件」→ 微风音乐（${sizeClass.gridSpec}）"
            )
            WidgetHostRom.HYPER_OS_MIUI -> OemWidgetPinGuidance(
                rom = rom,
                title = "澎湃OS / MIUI 桌面添加适配指引",
                subtitle = "小米系统要求开启「桌面快捷方式」权限才允许端内添加；授权后澎湃OS/MIUI 通常不弹确认框而直接在桌面静默落地并自动新建分页。",
                permissionTip = "请点击下方按钮前往「其他权限 → 桌面快捷方式」，开启「始终允许」后重试；或直接从桌面小部件库底部手动添加。",
                manualSteps = listOf(
                    "返回桌面双指捏合，点击底部「添加小部件」",
                    "下拉至页面最底部进入「Android 小部件」分区",
                    "找到「微风音乐」，拖放「$spec」到桌面",
                    "放好后，长按小组件可随时点击编辑直达本工坊调样式（已适配澎湃无字模式圆角）"
                ),
                supportsDirectPermissionJump = true,
                desktopToastHint = "已返回桌面：双指捏合 → 「添加小部件」→ 底部「Android 小部件」→ 微风音乐（${sizeClass.gridSpec}）"
            )
            WidgetHostRom.ORIGIN_OS -> OemWidgetPinGuidance(
                rom = rom,
                title = "OriginOS 桌面添加适配指引",
                subtitle = "vivo / iQOO 桌面官方限定仅商店过审原子组件支持应用内一键添加，未上架侧载版调用系统接口会被静默拦截，请直接从系统原子组件库底部放置。",
                permissionTip = "无需反复开启快捷方式权限，直接点击下方「一键前往桌面放置」，从「Android 经典小组件」放入桌面即可。",
                manualSteps = listOf(
                    "点击下方「一键前往桌面放置」，双指捏合（或从底部上滑进入原子组件库）",
                    "滑至页面最底部展开「Android 经典小组件」分区",
                    "找到「微风音乐」，将「$spec」拖放至桌面",
                    "放好后，长按桌面小组件点击编辑可随时直达工坊切换黑胶/流光/水彩风格"
                ),
                supportsDirectPermissionJump = true,
                desktopToastHint = "已返回桌面：双指捏合/上滑 → 底部「Android 经典小组件」→ 微风音乐（${sizeClass.gridSpec}）"
            )
            WidgetHostRom.HARMONY_EMUI, WidgetHostRom.MAGIC_OS -> OemWidgetPinGuidance(
                rom = rom,
                title = "${rom.displayName} 桌面添加指引",
                subtitle = "华为 / 荣耀桌面在当前主屏剩余空间不足时不会自动新建分页，会直接提示空间不足；请先确保当前桌面页留出足够空位。",
                permissionTip = "请先切到有空位的桌面页后重试；若仍未弹框，可检查「创建桌面快捷方式」权限或直接从底部经典小工具手动放置。",
                manualSteps = listOf(
                    "返回桌面并滑动到有足够空位的页面，双指捏合进入编辑模式",
                    "点击底部「服务卡片 / 桌面卡片」，拉至最底部进入「经典小工具 / 窗口小工具」",
                    "找到「微风音乐」，选择「$spec」添加到桌面",
                    "放好后，长按小组件可随时打开编辑直达本工坊定制透明度与歌词"
                ),
                supportsDirectPermissionJump = true,
                desktopToastHint = "已返回桌面：选有空位的页面双指捏合 → 卡片底部「经典小工具」→ 微风音乐（${sizeClass.gridSpec}）"
            )
            WidgetHostRom.ONE_UI -> OemWidgetPinGuidance(
                rom = rom,
                title = "三星 One UI 桌面添加指引",
                subtitle = "若已开启「锁定主屏幕布局」，系统将拦截端内添加；One UI 原生支持将本小组件与同尺寸组件拖动创建 Smart Stack 叠放。",
                permissionTip = "请确认主屏幕设置中未开启「锁定主屏幕布局」，或按下方步骤手动添加。",
                manualSteps = listOf(
                    "长按桌面空白处，点击底部「小组件」",
                    "在列表中展开「微风音乐」",
                    "选择「$spec」并点击「添加」",
                    "支持长按小组件点击「设置」直达工坊，或拖动同尺寸组件创建 Smart Stack 叠放"
                ),
                supportsDirectPermissionJump = true,
                desktopToastHint = "已返回桌面：长按空白处 → 「小组件」→ 微风音乐（${sizeClass.gridSpec}）"
            )
            WidgetHostRom.FLYME, WidgetHostRom.AOSP_OTHER -> OemWidgetPinGuidance(
                rom = rom,
                title = "添加到系统桌面指引",
                subtitle = "当前桌面启动器未响应应用内一键添加请求，可通过系统桌面小组件面板快速放置。",
                permissionTip = "也可先在系统「应用信息 → 权限」中确认已允许桌面快捷方式/插件权限，或确认当前桌面网格可容纳该尺寸。",
                manualSteps = listOf(
                    "返回手机或平板桌面，长按空白区域",
                    "点击「小组件 / 窗口小工具」面板",
                    "找到「微风音乐」，选择「$spec」拖放至桌面",
                    "放好后，长按小组件点击「设置/编辑」即可随时回到本工坊调整外观"
                ),
                supportsDirectPermissionJump = true,
                desktopToastHint = "已返回桌面：长按空白处 → 「小组件」→ 微风音乐（${sizeClass.gridSpec}）"
            )
        }
    }

    /**
     * 一键跳转各家 ROM 的应用权限管理页（优先直达权限页，异常自动安全回退标准应用详情页）
     */
    fun openOemWidgetPermissionSettings(context: Context, rom: WidgetHostRom = detectCurrentRom()): Boolean {
        val candidates = buildList {
            when (rom) {
                WidgetHostRom.HYPER_OS_MIUI -> {
                    add(
                        Intent("miui.intent.action.APP_PERM_EDITOR").apply {
                            putExtra("extra_pkgname", context.packageName)
                        }
                    )
                }
                WidgetHostRom.COLOR_OS -> {
                    add(
                        Intent().apply {
                            component = ComponentName(
                                "com.oplus.securitypermission",
                                "com.oplusos.securitypermission.permission.PermissionGroupsActivity"
                            )
                            putExtra("packageName", context.packageName)
                        }
                    )
                    add(
                        Intent().apply {
                            component = ComponentName(
                                "com.oplus.securitypermission",
                                "com.oplusos.securitypermission.permission.ui.handheld.AppPermissionActivity"
                            )
                            putExtra("packageName", context.packageName)
                        }
                    )
                    add(
                        Intent().apply {
                            component = ComponentName(
                                "com.coloros.securitypermission",
                                "com.coloros.securitypermission.permission.PermissionAppAllPermissionActivity"
                            )
                            putExtra("packageName", context.packageName)
                        }
                    )
                    add(
                        Intent().apply {
                            component = ComponentName(
                                "com.coloros.safecenter",
                                "com.coloros.safecenter.permission.singlepage.PermissionSinglePageActivity"
                            )
                            putExtra("pkgname", context.packageName)
                        }
                    )
                }
                else -> {}
            }
            add(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", context.packageName, null)
                }
            )
        }

        val hostActivity = findHostActivity(context)
        for (intent in candidates) {
            val started = runCatching {
                if (hostActivity != null) {
                    hostActivity.startActivity(intent)
                } else {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                }
                true
            }.getOrDefault(false)
            if (started) return true
        }
        return false
    }

    fun openSystemHomeLauncher(context: Context): Boolean {
        return runCatching {
            val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(homeIntent)
            true
        }.getOrDefault(false)
    }

    internal fun findHostActivity(context: Context): Activity? {
        var cur: Context? = context
        for (depth in 0 until 8) {
            val current = cur ?: return null
            when (current) {
                is Activity -> return current
                is ContextWrapper -> cur = current.baseContext
                else -> return null
            }
        }
        return null
    }

    private fun readSystemProperty(key: String): String {
        return systemPropertyCache.computeIfAbsent(key) { propKey ->
            runCatching {
                val get = systemPropertiesGetMethod ?: return@runCatching ""
                (get.invoke(null, propKey, "") as? String)?.trim().orEmpty()
            }.getOrDefault("")
        }
    }
}
