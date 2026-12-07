package com.concept.music.service

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.runtime.Immutable
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.concept.music.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 项目中声明、获取或调用的系统权限与硬件能力枚举：
 * 公开透明展示每项权限的获取用途、系统权限标识、隐私保护承诺，以及关闭开关后对具体功能的影响。
 */
enum class AppPermissionType(
    val key: String,
    val title: String,
    val badge: String,
    val manifestPermissionName: String,
    val purposeDescription: String,
    val privacyCommitment: String,
    val disabledImpactDescription: String
) {
    NETWORK_ACCESS(
        key = "perm_network_access",
        title = "网络访问与网络状态检测",
        badge = "核心通信",
        manifestPermissionName = "INTERNET · ACCESS_NETWORK_STATE",
        purposeDescription = "用于直接连接酷狗音乐服务，加载在线歌曲、逐字同步与双语歌词、高清专辑封面、歌曲评论与账号信息；同时判断当前是 Wi-Fi 还是移动网络，方便按需省流及检查新版本。",
        privacyCommitment = "应用直接连接官方音乐服务，不经过任何第三方中转服务器，绝不收集或上传您的个人隐私。",
        disabledImpactDescription = "关闭后将进入离线模式：仅可收听本地音乐和已缓存内容，无法在线听歌、搜索、刷推荐或查看评论。"
    ),
    NOTIFICATION_MEDIA(
        key = "perm_notification_media",
        title = "通知栏媒体控制与后台播放",
        badge = "系统通知",
        manifestPermissionName = "POST_NOTIFICATIONS · FOREGROUND_SERVICE_MEDIA_PLAYBACK",
        purposeDescription = "用于在锁屏与通知栏显示当前播放歌曲、封面、实时歌词和切歌按钮，并维持切到后台时音乐稳定播放不中断。",
        privacyCommitment = "仅用于展示实时音乐播控卡片与歌词，绝不推送任何广告、营销弹窗或无关消息。",
        disabledImpactDescription = "关闭后将停用通知栏及锁屏的播控扩展与实时歌词显示。"
    ),
    SYSTEM_OVERLAY(
        key = "perm_system_overlay",
        title = "全局悬浮窗（桌面歌词）",
        badge = "桌面歌词",
        manifestPermissionName = "SYSTEM_ALERT_WINDOW",
        purposeDescription = "用于在返回手机桌面或使用其他应用时，在屏幕上方悬浮显示可拖动、可调色且支持防误触锁定的桌面歌词。",
        privacyCommitment = "仅在您主动开启桌面歌词时绘制歌词条，绝不读取屏幕内容或记录任何输入信息。",
        disabledImpactDescription = "关闭后将立即隐藏并禁止开启桌面悬浮歌词。"
    ),
    STORAGE_EXPORT(
        key = "perm_storage_export",
        title = "存储读写与相册导出",
        badge = "存储权限",
        manifestPermissionName = "WRITE_EXTERNAL_STORAGE · READ_MEDIA_AUDIO · MANAGE_EXTERNAL_STORAGE · MediaStore",
        purposeDescription = "用于申请与管理手机存储读写权限，支持将高清歌曲封面、专辑封面、歌单封面、歌手头像、歌词海报及登录二维码保存到系统相册或手机存储。",
        privacyCommitment = "仅在您主动触发保存封面/头像、海报导出或本地文件保存时写入目标目录，绝不扫描或读取您手机中的私人照片与无关文件。",
        disabledImpactDescription = "关闭后将无法向手机存储或系统相册保存高清封面、歌手头像、歌词海报及登录二维码。"
    ),
    LOCAL_AUDIO_IMPORT(
        key = "perm_local_audio_import",
        title = "本地音乐与歌词目录读取",
        badge = "本地曲库",
        manifestPermissionName = "READ_MEDIA_AUDIO · READ_EXTERNAL_STORAGE · SAF DocumentTree",
        purposeDescription = "用于扫描您主动选定的本地音乐文件夹与歌词文件夹，离线识别无损及常见音频文件的音质信息、内嵌封面和歌词。",
        privacyCommitment = "仅访问您手动选定的音乐与歌词目录，全部扫描和解析均在手机本机离线完成，绝不上传任何本地文件信息。",
        disabledImpactDescription = "关闭后将暂停扫描与导入新的本地音乐或歌词文件夹（已导入的歌曲仍可正常查看和播放）。"
    ),
    MUSIC_DOWNLOAD(
        key = "perm_music_download",
        title = "音乐下载与歌词保存",
        badge = "默认隐藏 · 手动开启",
        manifestPermissionName = "本地音频与 .lrc 歌词保存（开启后在设置页显示「下载」入口）",
        purposeDescription = "打开此开关后，设置首页会显示「下载」管理入口，歌曲更多菜单与播放页也会开放单曲多音质下载、自动写入高清封面/歌词及保存独立 .lrc 歌词文件功能。",
        privacyCommitment = "出于精简与合规考虑，下载入口默认隐藏关闭；仅在您手动开启此开关并授权存储权限后才会展示并开放下载能力。",
        disabledImpactDescription = "关闭后，设置首页的「下载」入口以及歌曲菜单、播放页里的下载按钮都会自动隐藏停用。"
    ),
    BACKGROUND_GUARDIAN(
        key = "perm_background_guardian",
        title = "后台播放保护与每日 VIP 签到",
        badge = "后台守护",
        manifestPermissionName = "WAKE_LOCK · REQUEST_IGNORE_BATTERY_OPTIMIZATIONS · RECEIVE_BOOT_COMPLETED",
        purposeDescription = "用于在手机息屏后保持音乐持续解码不断流，并在联网时定时静默完成概念版每日 VIP 领取与续期。",
        privacyCommitment = "后台仅用于维持播放稳定与每日 VIP 签到，不进行任何无关的后台唤醒。",
        disabledImpactDescription = "关闭后将停用每日自动领 VIP 与息屏播放保活，息屏听歌时可能较容易被系统暂停。"
    ),
    MOTION_ORIENTATION(
        key = "perm_motion_orientation",
        title = "横放手机自动横屏（方向感应）",
        badge = "横屏感应",
        manifestPermissionName = "OrientationEventListener (Sensor)",
        purposeDescription = "与「外设与播放控制 → 横放手机自动进入横屏播放」同步联动。打开全屏播放页时检测手机是否横放，配合系统自动旋转平滑切换横屏播放。",
        privacyCommitment = "仅在播放页前台展示期间临时检测手机朝向，离开播放页立即停止检测，绝不保存或上传任何感应数据。",
        disabledImpactDescription = "关闭后，在播放页横放手机时不再自动切换横屏（仍可点击屏幕旋转按钮手动切换）。"
    ),
    AUDIO_HARDWARE(
        key = "perm_audio_hardware",
        title = "耳机连接检测与线控切歌",
        badge = "外设控制",
        manifestPermissionName = "AudioManager · MEDIA_BUTTON",
        purposeDescription = "用于识别有线耳机、蓝牙耳机与外接解码器的插拔状态，支持拔出耳机自动暂停、连接耳机自动续播、蓝牙歌词延迟校准及耳机按键双击/三击切歌。",
        privacyCommitment = "仅监听耳机连接变化与按键操作，绝不调用麦克风录音或获取定位信息。",
        disabledImpactDescription = "关闭后将停用有线耳机双击/三击切歌、拔插耳机自动暂停/续播及蓝牙歌词延迟校准。"
    ),
    CLIPBOARD_ACCESS(
        key = "perm_clipboard_access",
        title = "剪贴板读取与写入",
        badge = "口令识别与复制",
        manifestPermissionName = "ClipboardManager · READ/WRITE_CLIPBOARD",
        purposeDescription = "用于一键复制歌曲或歌单分享链接与反馈模板，并在切回应用或打开搜索/歌单导入面板时自动识别剪贴板里的酷狗音乐分享口令。",
        privacyCommitment = "仅在您主动点击复制或应用处于前台时检测是否为音乐分享链接，绝不后台偷看、不留存也不上传任何其他剪贴板内容。",
        disabledImpactDescription = "关闭后将不再自动识别剪贴板里的音乐口令，同时停用应用内一键复制功能（仍可通过系统分享发送）。"
    ),
    BLUETOOTH_CAR_INTERCONNECT(
        key = "perm_bluetooth_car",
        title = "车载蓝牙识别与车机列表",
        badge = "车载互联",
        manifestPermissionName = "BLUETOOTH_CONNECT (neverForLocation) · AudioDeviceInfo",
        purposeDescription = "用于自动区分蓝牙耳机、音箱、手表与车载蓝牙，并支持在未上车时查看和管理已配对蓝牙设备，连接车机时自动开启车载音效与车机中控同步。",
        privacyCommitment = "仅用于识别已配对蓝牙设备类型，声明零定位权限，绝不扫描附近陌生设备或获取物理位置；未授予系统蓝牙权限时也能自动兼容使用。",
        disabledImpactDescription = "关闭后将停止读取已配对蓝牙设备列表，且不再通过蓝牙自动触发车载模式。"
    ),
    MICROPHONE_RECOGNITION(
        key = "perm_microphone_recognition",
        title = "麦克风拾音（听歌识曲）",
        badge = "听歌识曲",
        manifestPermissionName = "RECORD_AUDIO",
        purposeDescription = "仅在您主动打开「听歌识曲」并点击开始识别时，临时采集 3–12 秒周围音乐片段用于匹配当前正在播放的歌曲。",
        privacyCommitment = "音频片段仅驻留内存用于当次识曲，绝不保存到手机本地；识别结束、退出页面或切回后台时会立即释放麦克风。",
        disabledImpactDescription = "关闭后听歌识曲将无法调用麦克风拾音（此前的识曲历史记录仍可正常查看）。"
    )
}

@Immutable
data class SystemPermissionGrantStatus(
    val statusLabel: String,
    val isSystemGranted: Boolean,
    val actionButtonLabel: String? = null
)

@Immutable
data class AppPermissionState(
    val networkAccessEnabled: Boolean = true,
    val notificationMediaEnabled: Boolean = true,
    val systemOverlayEnabled: Boolean = true,
    val storageExportEnabled: Boolean = true,
    val localAudioImportEnabled: Boolean = true,
    val musicDownloadEnabled: Boolean = false,
    val backgroundGuardianEnabled: Boolean = true,
    val motionOrientationEnabled: Boolean = true,
    val audioHardwareEnabled: Boolean = true,
    val clipboardAccessEnabled: Boolean = true,
    val bluetoothCarEnabled: Boolean = true,
    val microphoneRecognitionEnabled: Boolean = true
) {
    fun isEnabled(type: AppPermissionType): Boolean = when (type) {
        AppPermissionType.NETWORK_ACCESS -> networkAccessEnabled
        AppPermissionType.NOTIFICATION_MEDIA -> notificationMediaEnabled
        AppPermissionType.SYSTEM_OVERLAY -> systemOverlayEnabled
        AppPermissionType.STORAGE_EXPORT -> storageExportEnabled
        AppPermissionType.LOCAL_AUDIO_IMPORT -> localAudioImportEnabled
        AppPermissionType.MUSIC_DOWNLOAD -> musicDownloadEnabled
        AppPermissionType.BACKGROUND_GUARDIAN -> backgroundGuardianEnabled
        AppPermissionType.MOTION_ORIENTATION -> motionOrientationEnabled
        AppPermissionType.AUDIO_HARDWARE -> audioHardwareEnabled
        AppPermissionType.CLIPBOARD_ACCESS -> clipboardAccessEnabled
        AppPermissionType.BLUETOOTH_CAR_INTERCONNECT -> bluetoothCarEnabled
        AppPermissionType.MICROPHONE_RECOGNITION -> microphoneRecognitionEnabled
    }

    val enabledCount: Int
        get() = AppPermissionManager.visiblePermissions().count { isEnabled(it) }

    val totalCount: Int
        get() = AppPermissionManager.visiblePermissions().size

    val coreDisabledCount: Int
        get() = AppPermissionManager.visiblePermissions()
            .count { it != AppPermissionType.MUSIC_DOWNLOAD && !isEnabled(it) }

    fun withPermission(type: AppPermissionType, enabled: Boolean): AppPermissionState = when (type) {
        AppPermissionType.NETWORK_ACCESS -> copy(networkAccessEnabled = enabled)
        AppPermissionType.NOTIFICATION_MEDIA -> copy(notificationMediaEnabled = enabled)
        AppPermissionType.SYSTEM_OVERLAY -> copy(systemOverlayEnabled = enabled)
        AppPermissionType.STORAGE_EXPORT -> copy(storageExportEnabled = enabled)
        AppPermissionType.LOCAL_AUDIO_IMPORT -> copy(localAudioImportEnabled = enabled)
        AppPermissionType.MUSIC_DOWNLOAD -> copy(musicDownloadEnabled = enabled)
        AppPermissionType.BACKGROUND_GUARDIAN -> copy(backgroundGuardianEnabled = enabled)
        AppPermissionType.MOTION_ORIENTATION -> copy(motionOrientationEnabled = enabled)
        AppPermissionType.AUDIO_HARDWARE -> copy(audioHardwareEnabled = enabled)
        AppPermissionType.CLIPBOARD_ACCESS -> copy(clipboardAccessEnabled = enabled)
        AppPermissionType.BLUETOOTH_CAR_INTERCONNECT -> copy(bluetoothCarEnabled = enabled)
        AppPermissionType.MICROPHONE_RECOGNITION -> copy(microphoneRecognitionEnabled = enabled)
    }
}

/**
 * 全局权限公开说明与自主开关管控中心：
 * 1. 统一维护应用内各项权限的自主开关状态并持久化至 SharedPreferences；
 * 2. 当用户关闭某项权限开关时，实时联动停用或拦截对应业务功能；
 * 3. 提供系统级授权状态查询与一键跳转系统授权设置页能力。
 */
object AppPermissionManager {
    private const val PREFS_NAME = "concept_permission_prefs"
    private const val KEY_LAST_HANDLED_CLIPBOARD_SIG = "last_handled_clipboard_sig"
    private var prefs: SharedPreferences? = null
    @Volatile
    private var lastSelfCopiedSignature: Int = 0
    @Volatile
    private var lastHandledClipboardSignature: Int = 0

    internal var isTabletFlavorOverrideForTest: Boolean? = null
    internal var isCarFlavorOverrideForTest: Boolean? = null

    private val mainToastHandler: Handler? by lazy {
        runCatching { Looper.getMainLooper()?.let { Handler(it) } }.getOrNull()
    }

    private fun showToastOnMain(context: Context, message: String, duration: Int = Toast.LENGTH_SHORT) {
        val appCtx = context.applicationContext ?: context
        val mainLooper = runCatching { Looper.getMainLooper() }.getOrNull()
        if (mainLooper == null || Looper.myLooper() == mainLooper) {
            runCatching { Toast.makeText(appCtx, message, duration).show() }
        } else {
            (mainToastHandler ?: Handler(mainLooper)).post {
                runCatching { Toast.makeText(appCtx, message, duration).show() }
            }
        }
    }

    /**
     * 按当前构建变体返回权限中心可见与统计的权限列表：
     * - 平板版 (`tablet`) 排除 `BLUETOOTH_CAR_INTERCONNECT`；
     * - 车机独立版 (`car`) 排除 Manifest 已移除的 `SYSTEM_OVERLAY` 与 `BLUETOOTH_CAR_INTERCONNECT`；
     * - 手机版 (`phone`) 返回全部 12 项权限。
     */
    fun visiblePermissions(): List<AppPermissionType> {
        val isTablet = isTabletFlavorOverrideForTest ?: BuildConfig.IS_TABLET_FLAVOR
        val isCar = isCarFlavorOverrideForTest ?: BuildConfig.IS_CAR_FLAVOR
        return AppPermissionType.entries.filter { perm ->
            when {
                isCar -> perm != AppPermissionType.SYSTEM_OVERLAY &&
                    perm != AppPermissionType.BLUETOOTH_CAR_INTERCONNECT
                isTablet -> perm != AppPermissionType.BLUETOOTH_CAR_INTERCONNECT
                else -> true
            }
        }
    }

    private val _state = MutableStateFlow(AppPermissionState())
    val state = _state.asStateFlow()

    var onMotionPermissionSyncedCallback: ((Boolean) -> Unit)? = null

    @Synchronized
    fun init(context: Context) {
        if (prefs != null) return
        val appCtx = context.applicationContext ?: context
        val p = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = p
        lastHandledClipboardSignature = p.getInt(KEY_LAST_HANDLED_CLIPBOARD_SIG, 0)

        val hasMotionPrefKey = runCatching { p.contains(AppPermissionType.MOTION_ORIENTATION.key) }.getOrDefault(false)
        val legacyMotionEnabled = if (hasMotionPrefKey) {
            true
        } else {
            val playerPrefs = appCtx.getSharedPreferences("concept_player_prefs", Context.MODE_PRIVATE)
            val migrated = playerPrefs.getBoolean("motion_orientation_sensor_enabled", true)
            // 一次性落盘迁移结果，确保后续每次冷启动 Application.onCreate 零次主线程阻塞读取 concept_player_prefs
            p.edit().putBoolean(AppPermissionType.MOTION_ORIENTATION.key, migrated).apply()
            migrated
        }

        val loaded = AppPermissionState(
            networkAccessEnabled = p.getBoolean(AppPermissionType.NETWORK_ACCESS.key, true),
            notificationMediaEnabled = p.getBoolean(AppPermissionType.NOTIFICATION_MEDIA.key, true),
            systemOverlayEnabled = p.getBoolean(AppPermissionType.SYSTEM_OVERLAY.key, true),
            storageExportEnabled = p.getBoolean(AppPermissionType.STORAGE_EXPORT.key, true),
            localAudioImportEnabled = p.getBoolean(AppPermissionType.LOCAL_AUDIO_IMPORT.key, true),
            musicDownloadEnabled = p.getBoolean(AppPermissionType.MUSIC_DOWNLOAD.key, false),
            backgroundGuardianEnabled = p.getBoolean(AppPermissionType.BACKGROUND_GUARDIAN.key, true),
            motionOrientationEnabled = p.getBoolean(AppPermissionType.MOTION_ORIENTATION.key, legacyMotionEnabled),
            audioHardwareEnabled = p.getBoolean(AppPermissionType.AUDIO_HARDWARE.key, true),
            clipboardAccessEnabled = p.getBoolean(AppPermissionType.CLIPBOARD_ACCESS.key, true),
            bluetoothCarEnabled = p.getBoolean(AppPermissionType.BLUETOOTH_CAR_INTERCONNECT.key, true),
            microphoneRecognitionEnabled = p.getBoolean(AppPermissionType.MICROPHONE_RECOGNITION.key, true)
        )
        _state.value = loaded
    }

    fun isPermissionEnabled(type: AppPermissionType): Boolean {
        return _state.value.isEnabled(type)
    }

    fun setPermissionEnabled(
        context: Context?,
        type: AppPermissionType,
        enabled: Boolean
    ) {
        _state.update { it.withPermission(type, enabled) }
        prefs?.edit()?.putBoolean(type.key, enabled)?.apply()

        when (type) {
            AppPermissionType.SYSTEM_OVERLAY -> {
                if (!enabled) {
                    runCatching { SystemLyricBridge.setFloatingCapsuleEnabled(false) }
                }
            }
            AppPermissionType.MUSIC_DOWNLOAD,
            AppPermissionType.STORAGE_EXPORT -> {
                if (!enabled) {
                    runCatching { MusicDownloadManager.pauseAllByPermissionRevokedIfNeeded(context) }
                }
            }
            AppPermissionType.BACKGROUND_GUARDIAN -> {
                runCatching { PlaybackService.updateBackgroundGuardianWakeMode(enabled) }
                if (!enabled) {
                    runCatching { VipGuardianManager.cancelPendingAutoGuardian(context) }
                    if (context != null) {
                        runCatching { VipGuardianManager.setEnabled(context, false) }
                    } else {
                        runCatching { VipGuardianManager.syncAutoClaimPreference(false) }
                    }
                } else if (context != null) {
                    runCatching { VipGuardianManager.resyncAfterPermissionRestored(context) }
                }
            }
            AppPermissionType.MOTION_ORIENTATION -> {
                context?.applicationContext
                    ?.getSharedPreferences("concept_player_prefs", Context.MODE_PRIVATE)
                    ?.edit()
                    ?.putBoolean("motion_orientation_sensor_enabled", enabled)
                    ?.apply()
                onMotionPermissionSyncedCallback?.invoke(enabled)
            }
            AppPermissionType.BLUETOOTH_CAR_INTERCONNECT -> {
                if (!enabled) {
                    runCatching { CarSessionManager.onBluetoothCarPermissionDisabled(context) }
                } else if (context != null) {
                    runCatching { CarSessionManager.reevaluateActiveConnections(context) }
                }
            }
            else -> {}
        }
    }

    fun enableAllPermissions(context: Context? = null) {
        val allOn = AppPermissionState(musicDownloadEnabled = true)
        _state.value = allOn
        prefs?.edit()?.apply {
            AppPermissionType.entries.forEach { putBoolean(it.key, true) }
            apply()
        }
        context?.applicationContext
            ?.getSharedPreferences("concept_player_prefs", Context.MODE_PRIVATE)
            ?.edit()
            ?.putBoolean("motion_orientation_sensor_enabled", true)
            ?.apply()
        onMotionPermissionSyncedCallback?.invoke(true)
        runCatching { PlaybackService.updateBackgroundGuardianWakeMode(true) }
        if (context != null) {
            runCatching { CarSessionManager.reevaluateActiveConnections(context) }
            runCatching { VipGuardianManager.resyncAfterPermissionRestored(context) }
        }
    }

    /**
     * 恢复除「音乐下载」（默认关闭合规项）外的所有常规权限为开启状态，避免设置页一键恢复误开下载开关。
     */
    fun restoreDefaultCorePermissions(context: Context? = null) {
        val keepDownload = _state.value.musicDownloadEnabled
        val restored = AppPermissionState(musicDownloadEnabled = keepDownload)
        _state.value = restored
        prefs?.edit()?.apply {
            AppPermissionType.entries.forEach { type ->
                if (type != AppPermissionType.MUSIC_DOWNLOAD) {
                    putBoolean(type.key, true)
                }
            }
            apply()
        }
        context?.applicationContext
            ?.getSharedPreferences("concept_player_prefs", Context.MODE_PRIVATE)
            ?.edit()
            ?.putBoolean("motion_orientation_sensor_enabled", true)
            ?.apply()
        onMotionPermissionSyncedCallback?.invoke(true)
        runCatching { PlaybackService.updateBackgroundGuardianWakeMode(true) }
        if (context != null) {
            runCatching { CarSessionManager.reevaluateActiveConnections(context) }
            runCatching { VipGuardianManager.resyncAfterPermissionRestored(context) }
        }
    }

    fun resetForTest() {
        isTabletFlavorOverrideForTest = null
        isCarFlavorOverrideForTest = null
        _state.value = AppPermissionState()
        lastSelfCopiedSignature = 0
        lastHandledClipboardSignature = 0
    }

    /**
     * 检查手机存储与音乐下载权限是否已就绪：
     * - Android 9 及以下 (API <= 28)：需授予 `WRITE_EXTERNAL_STORAGE`
     * - Android 10 (API 29)：若启用 legacyExternalStorage 则检查 `WRITE_EXTERNAL_STORAGE`，或走 MediaStore
     * - Android 11+ (API >= 30)：标准公共目录 `Music/`、`Download/` 通过 `MediaStore` 免运行时权限写入；
     *   若需要访问非标准任意自定义绝对路径，可检查 `Environment.isExternalStorageManager()` 或 `READ_MEDIA_AUDIO`
     */
    fun hasMusicDownloadStoragePermission(context: Context): Boolean {
        return runCatching {
            when {
                Build.VERSION.SDK_INT <= 29 -> {
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE
                    ) == PackageManager.PERMISSION_GRANTED
                }
                Build.VERSION.SDK_INT >= 33 -> {
                    runCatching { Environment.isExternalStorageManager() }.getOrDefault(false) ||
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.READ_MEDIA_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                }
                else -> {
                    runCatching { Environment.isExternalStorageManager() }.getOrDefault(false) ||
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.READ_EXTERNAL_STORAGE
                        ) == PackageManager.PERMISSION_GRANTED
                }
            }
        }.getOrDefault(false)
    }

    /**
     * 返回当前 Android 系统版本下推荐申请的存储运行时权限数组
     */
    fun requiredStorageRuntimePermissions(): Array<String> {
        return when {
            Build.VERSION.SDK_INT <= 29 -> arrayOf(
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
                Manifest.permission.READ_EXTERNAL_STORAGE
            )
            Build.VERSION.SDK_INT >= 33 -> arrayOf(
                Manifest.permission.READ_MEDIA_AUDIO
            )
            else -> arrayOf(
                Manifest.permission.READ_EXTERNAL_STORAGE
            )
        }
    }

    fun openAllFilesAccessSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val intent = Intent(
                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:${context.packageName}")
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }.onFailure {
                runCatching {
                    val fallback = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(fallback)
                }.onFailure {
                    openAppDetailsSettings(context)
                }
            }
        } else {
            openAppDetailsSettings(context)
        }
    }

    fun hasLocalAudioReadPermission(context: Context): Boolean {
        return runCatching {
            when {
                Build.VERSION.SDK_INT >= 33 -> {
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.READ_MEDIA_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                }
                else -> {
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.READ_EXTERNAL_STORAGE
                    ) == PackageManager.PERMISSION_GRANTED
                }
            }
        }.getOrDefault(false)
    }

    fun requiredLocalAudioRuntimePermissions(): Array<String> {
        return if (Build.VERSION.SDK_INT >= 33) {
            arrayOf(Manifest.permission.READ_MEDIA_AUDIO)
        } else {
            arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    fun querySystemGrantStatus(context: Context, type: AppPermissionType): SystemPermissionGrantStatus {
        return when (type) {
            AppPermissionType.NETWORK_ACCESS -> SystemPermissionGrantStatus(
                statusLabel = "系统默认已授权",
                isSystemGranted = true,
                actionButtonLabel = null
            )
            AppPermissionType.NOTIFICATION_MEDIA -> {
                val granted = runCatching {
                    if (Build.VERSION.SDK_INT >= 33) {
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) == PackageManager.PERMISSION_GRANTED &&
                            NotificationManagerCompat.from(context).areNotificationsEnabled()
                    } else {
                        NotificationManagerCompat.from(context).areNotificationsEnabled()
                    }
                }.getOrDefault(true)
                SystemPermissionGrantStatus(
                    statusLabel = if (granted) "系统通知已允许" else "系统通知未开启",
                    isSystemGranted = granted,
                    actionButtonLabel = "系统通知设置"
                )
            }
            AppPermissionType.SYSTEM_OVERLAY -> {
                val canDraw = SystemLyricBridge.canDrawSystemOverlays(context)
                SystemPermissionGrantStatus(
                    statusLabel = if (canDraw) "悬浮窗已授权" else "悬浮窗未授权",
                    isSystemGranted = canDraw,
                    actionButtonLabel = "悬浮窗授权设置"
                )
            }
            AppPermissionType.STORAGE_EXPORT -> {
                val granted = hasMusicDownloadStoragePermission(context)
                val allFilesGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
                } else granted
                SystemPermissionGrantStatus(
                    statusLabel = when {
                        allFilesGranted -> "全盘存储读写已授权"
                        granted -> "媒体存储已就绪"
                        Build.VERSION.SDK_INT >= 29 -> "分区存储就绪 · 可在系统设置授权"
                        else -> "需授予存储写入权限"
                    },
                    isSystemGranted = granted || Build.VERSION.SDK_INT >= 29,
                    actionButtonLabel = "存储权限设置"
                )
            }
            AppPermissionType.LOCAL_AUDIO_IMPORT -> {
                val audioGranted = hasLocalAudioReadPermission(context)
                val safCount = runCatching {
                    com.concept.music.data.vip.VipManager.localMusic.getAuthorizedFolderCount()
                }.getOrDefault(0)
                val statusText = when {
                    audioGranted && safCount > 0 -> "音频权限已授权 · 已选 $safCount 个目录"
                    audioGranted -> "系统音频读取已授权 · 按需选择目录"
                    safCount > 0 -> "已授权 $safCount 个本地文件夹"
                    else -> "按需选择文件夹或授予音频读取权限"
                }
                SystemPermissionGrantStatus(
                    statusLabel = statusText,
                    isSystemGranted = audioGranted || safCount > 0,
                    actionButtonLabel = "系统权限设置"
                )
            }
            AppPermissionType.MUSIC_DOWNLOAD -> {
                val enabled = isPermissionEnabled(AppPermissionType.MUSIC_DOWNLOAD)
                val granted = hasMusicDownloadStoragePermission(context)
                val allFilesGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
                } else granted
                SystemPermissionGrantStatus(
                    statusLabel = when {
                        !enabled -> "默认隐藏 · 开启后显示下载入口"
                        allFilesGranted -> "已开启 · 存储读写已就绪"
                        granted -> "已开启 · 媒体存储已就绪"
                        else -> "已开启 · 请授权存储权限"
                    },
                    isSystemGranted = enabled && (granted || Build.VERSION.SDK_INT >= 29),
                    actionButtonLabel = "存储权限设置"
                )
            }
            AppPermissionType.BACKGROUND_GUARDIAN -> {
                val ignoring = runCatching {
                    val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
                    pm?.isIgnoringBatteryOptimizations(context.packageName) == true
                }.getOrDefault(false)
                SystemPermissionGrantStatus(
                    statusLabel = if (ignoring) "已加入电池白名单" else "未加入电池白名单",
                    isSystemGranted = ignoring,
                    actionButtonLabel = "电池优化设置"
                )
            }
            AppPermissionType.MOTION_ORIENTATION -> {
                val autoRotate = runCatching {
                    Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
                }.getOrDefault(true)
                SystemPermissionGrantStatus(
                    statusLabel = if (autoRotate) "传感器与自动旋转就绪" else "系统自动旋转未开启",
                    isSystemGranted = autoRotate,
                    actionButtonLabel = null
                )
            }
            AppPermissionType.AUDIO_HARDWARE -> SystemPermissionGrantStatus(
                statusLabel = "系统音频外设就绪",
                isSystemGranted = true,
                actionButtonLabel = null
            )
            AppPermissionType.CLIPBOARD_ACCESS -> SystemPermissionGrantStatus(
                statusLabel = "系统剪贴板服务就绪",
                isSystemGranted = true,
                actionButtonLabel = null
            )
            AppPermissionType.BLUETOOTH_CAR_INTERCONNECT -> {
                val btGranted = hasBluetoothConnectSystemPermission(context)
                SystemPermissionGrantStatus(
                    statusLabel = if (btGranted) {
                        "蓝牙连接已授权 · 可管理已配对设备"
                    } else {
                        "已兼容基础识别 · 授权后可管理已配对设备"
                    },
                    isSystemGranted = btGranted,
                    actionButtonLabel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !btGranted) "蓝牙权限设置" else null
                )
            }
            AppPermissionType.MICROPHONE_RECOGNITION -> {
                val micGranted = hasMicrophoneRecordPermission(context)
                SystemPermissionGrantStatus(
                    statusLabel = if (micGranted) {
                        "系统麦克风权限已授权 · 听歌识曲就绪"
                    } else {
                        "按需授权 · 首次使用听歌识曲时申请"
                    },
                    isSystemGranted = micGranted,
                    actionButtonLabel = "麦克风权限设置"
                )
            }
        }
    }

    fun hasMicrophoneRecordPermission(context: Context): Boolean {
        return runCatching {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    fun hasBluetoothConnectSystemPermission(context: Context): Boolean {
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.BLUETOOTH_CONNECT
                ) == PackageManager.PERMISSION_GRANTED
            } else {
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.BLUETOOTH
                ) == PackageManager.PERMISSION_GRANTED
            }
        }.getOrDefault(false)
    }

    fun requiredBluetoothConnectRuntimePermissions(): Array<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            emptyArray()
        }
    }

    /**
     * 受「设置 - 权限管理 - 剪贴板读取与写入」开关管控的统一剪贴板写入方法
     */
    fun copyTextToClipboard(
        context: Context,
        label: String,
        text: String,
        toastMessage: String? = "已复制到剪贴板"
    ): Boolean {
        if (!isPermissionEnabled(AppPermissionType.CLIPBOARD_ACCESS)) {
            showToastOnMain(
                context,
                "已在「设置 - 权限管理」中关闭剪贴板读写权限",
                Toast.LENGTH_SHORT
            )
            return false
        }
        return runCatching {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: return false
            clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
            val sig = text.trim().hashCode()
            lastSelfCopiedSignature = sig
            markClipboardTextHandled(text)
            if (!toastMessage.isNullOrBlank()) {
                showToastOnMain(context, toastMessage, Toast.LENGTH_SHORT)
            }
            true
        }.getOrDefault(false)
    }

    /**
     * 受「设置 - 权限管理 - 剪贴板读取与写入」开关管控的统一剪贴板读取方法
     */
    fun readTextFromClipboard(
        context: Context,
        notifyIfDisabled: Boolean = false
    ): String? {
        if (!isPermissionEnabled(AppPermissionType.CLIPBOARD_ACCESS)) {
            if (notifyIfDisabled) {
                showToastOnMain(
                    context,
                    "已在「设置 - 权限管理」中关闭剪贴板读写权限",
                    Toast.LENGTH_SHORT
                )
            }
            return null
        }
        return runCatching {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                ?: return null
            if (!clipboard.hasPrimaryClip()) return null
            val item = clipboard.primaryClip?.getItemAt(0) ?: return null
            // 安全加固：仅读取纯文本 item.text，严禁调用 item.coerceToText(context)，
            // 防止恶意应用向剪贴板写入 content:// 或 file:// URI 诱导本应用以前台沙盒/存储权限越权读取私有文件（Confused Deputy）
            val plainCharSeq = item.text ?: return null
            plainCharSeq.toString()
                .take(com.concept.music.util.SecurityGuards.MAX_CLIPBOARD_TEXT_CHARS)
                .trim()
                .takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    fun markClipboardTextHandled(text: String) {
        val sig = text.trim().hashCode()
        if (sig == 0) return
        lastHandledClipboardSignature = sig
        prefs?.edit()?.putInt(KEY_LAST_HANDLED_CLIPBOARD_SIG, sig)?.apply()
    }

    fun isClipboardTextAlreadyHandled(text: String): Boolean {
        val sig = text.trim().hashCode()
        if (sig == 0) return true
        return sig == lastSelfCopiedSignature || sig == lastHandledClipboardSignature
    }

    fun openSystemPermissionSetting(context: Context, type: AppPermissionType) {
        when (type) {
            AppPermissionType.NOTIFICATION_MEDIA -> {
                runCatching {
                    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                }.onFailure {
                    openAppDetailsSettings(context)
                }
            }
            AppPermissionType.SYSTEM_OVERLAY -> {
                runCatching {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}")
                    ).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                }.onFailure {
                    openAppDetailsSettings(context)
                }
            }
            AppPermissionType.LOCAL_AUDIO_IMPORT -> {
                openAppDetailsSettings(context)
            }
            AppPermissionType.STORAGE_EXPORT,
            AppPermissionType.MUSIC_DOWNLOAD -> {
                val isAllFilesGranted = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                    runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !isAllFilesGranted) {
                    openAllFilesAccessSettings(context)
                } else {
                    openAppDetailsSettings(context)
                }
            }
            AppPermissionType.BACKGROUND_GUARDIAN -> {
                if (!isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)) {
                    showToastOnMain(context, "请先开启「后台播放保护与每日 VIP 签到」权限开关", Toast.LENGTH_SHORT)
                    return
                }
                runCatching {
                    val directIntent = Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:${context.packageName}")
                    ).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(directIntent)
                }.onFailure {
                    runCatching {
                        val listIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(listIntent)
                    }.onFailure {
                        openAppDetailsSettings(context)
                    }
                }
            }
            else -> openAppDetailsSettings(context)
        }
    }

    fun openAppDetailsSettings(context: Context) {
        runCatching {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }.onFailure {
            showToastOnMain(context, "无法打开系统应用设置页面", Toast.LENGTH_SHORT)
        }
    }
}
