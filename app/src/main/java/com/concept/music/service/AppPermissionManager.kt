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
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.runtime.Immutable
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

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
        purposeDescription = "用于端侧直连酷狗概念版接口加载在线音频流、KRC 逐字歌词、高清专辑封面、歌单评论与账号登录鉴权；同时识别 Wi-Fi 与移动数据网络状态，以执行移动网络省流策略及检查 GitHub 版本更新。",
        privacyCommitment = "采用纯端侧直连架构，无任何第三方中转服务器，绝不上传您的个人隐私数据。",
        disabledImpactDescription = "关闭后将进入应用内离线隔离模式：无法播放未缓存的在线音乐、无法搜索或刷新推荐、无法加载评论与检查更新。"
    ),
    NOTIFICATION_MEDIA(
        key = "perm_notification_media",
        title = "通知栏媒体控制与前台播放服务",
        badge = "系统通知",
        manifestPermissionName = "POST_NOTIFICATIONS · FOREGROUND_SERVICE_MEDIA_PLAYBACK",
        purposeDescription = "用于在系统通知栏与锁屏界面展示当前播放曲目、封面、进度及上下首切歌按钮，并维持 AndroidX Media3 后台音频播放服务稳定运行。",
        privacyCommitment = "仅用于展示实时音乐播放控制器，绝不推送任何商业广告、营销弹窗或无关消息。",
        disabledImpactDescription = "关闭后将停用通知栏媒体控制扩展按钮与锁屏通知栏自定义交互。"
    ),
    SYSTEM_OVERLAY(
        key = "perm_system_overlay",
        title = "跨应用全局悬浮窗（桌面歌词）",
        badge = "桌面歌词",
        manifestPermissionName = "SYSTEM_ALERT_WINDOW",
        purposeDescription = "用于在退回手机桌面或切换至其他应用时，在屏幕上方常驻渲染可拖拽、可调色及支持穿透锁定的「KRC 逐字桌面歌词」。",
        privacyCommitment = "仅在您主动开启桌面歌词时绘制歌词视图，绝不读取屏幕内容或记录任何输入信息。",
        disabledImpactDescription = "关闭后将立即隐藏并禁止开启跨应用全局桌面悬浮歌词与内嵌桌面歌词胶囊。"
    ),
    STORAGE_EXPORT(
        key = "perm_storage_export",
        title = "存储读写与相册导出",
        badge = "存储权限",
        manifestPermissionName = "WRITE_EXTERNAL_STORAGE · READ_MEDIA_AUDIO · MANAGE_EXTERNAL_STORAGE · MediaStore",
        purposeDescription = "用于申请与管理手机存储读写权限，支持将高清歌曲封面、专辑封面、歌单封面、歌手头像、2K 超清歌词海报及登录二维码图片导出保存至系统相册或手机存储。",
        privacyCommitment = "仅在您主动触发封面/头像保存、海报导出或本地文件保存时向目标路径写入文件，绝不扫描、读取或上传您手机中的私人照片与无关文件。",
        disabledImpactDescription = "关闭后将无法向手机存储或系统相册保存高清歌曲/专辑/歌单封面、歌手头像、歌词海报及登录二维码等本地导出文件。"
    ),
    LOCAL_AUDIO_IMPORT(
        key = "perm_local_audio_import",
        title = "本地音乐与歌词目录读取",
        badge = "本地曲库",
        manifestPermissionName = "READ_MEDIA_AUDIO · READ_EXTERNAL_STORAGE · SAF DocumentTree",
        purposeDescription = "用于通过系统文件夹选择器（SAF）与音频读取权限扫描您主动选定的本地音乐文件夹与独立歌词目录，离线解析 FLAC / WAV / Hi-Res / ALAC / MP3 / AAC 的真实采样率、位深、内嵌封面与歌词。",
        privacyCommitment = "仅访问您主动选定授权的文件夹与歌词文件，所有音频扫描、解码与封面提取均在设备端纯离线完成，绝不上传任何本地文件信息。",
        disabledImpactDescription = "关闭后将暂停新增扫描与导入本地音乐文件夹或独立歌词目录（已导入索引保持可见，重新开启后即可继续导入与刷新）。"
    ),
    MUSIC_DOWNLOAD(
        key = "perm_music_download",
        title = "音乐下载与歌词保存",
        badge = "独立开关 · 默认关闭",
        manifestPermissionName = "Local Audio & LRC Export (需手动开启并授权存储权限)",
        purposeDescription = "独立控制单曲多音质音频文件下载、歌曲详细信息与高清封面内嵌、歌词内嵌及独立 .lrc 歌词文件保存功能。项目默认关闭此开关，必须由您手动开启后才能正常使用。",
        privacyCommitment = "默认处于关闭状态且不在设置页展示；仅在您手动开启此开关后，设置页才会显示独立的「下载」设置项并开放歌曲下载能力。",
        disabledImpactDescription = "关闭后设置页将自动隐藏「下载」设置项，同时歌曲更多菜单与播放页中的音乐下载及歌词保存功能也将停用隐藏。"
    ),
    BACKGROUND_GUARDIAN(
        key = "perm_background_guardian",
        title = "息屏唤醒锁与 VIP 自动守护",
        badge = "后台守护",
        manifestPermissionName = "WAKE_LOCK · REQUEST_IGNORE_BATTERY_OPTIMIZATIONS · RECEIVE_BOOT_COMPLETED",
        purposeDescription = "用于在手机息屏状态下保持音频解码不断流，并通过系统 JobScheduler 定时在后台静默完成概念版每日 VIP 签到与权益续期。",
        privacyCommitment = "后台任务仅在满足网络条件时轻量触发概念版 VIP 签到接口，不进行任何无关后台唤醒。",
        disabledImpactDescription = "关闭后将停用每日自动领 VIP 后台守护任务与息屏网络唤醒锁，且不发起电池优化白名单请求。"
    ),
    MOTION_ORIENTATION(
        key = "perm_motion_orientation",
        title = "设备动作与方向传感器",
        badge = "传感交互",
        manifestPermissionName = "OrientationEventListener (Sensor)",
        purposeDescription = "在打开全屏封面播放页时检测手机横竖握持倾角，当横放手机且系统开启自动旋转时，自动平滑进入全屏横屏播放模式。",
        privacyCommitment = "仅在全屏封面播放页前台展示期间临时监听倾角，离开播放页立即注销监听，不保存任何传感器数据。",
        disabledImpactDescription = "关闭后将停用方向传感器监听，横放手机时不再自动切换至横屏播放页。"
    ),
    AUDIO_HARDWARE(
        key = "perm_audio_hardware",
        title = "外设音频检测与耳机线控",
        badge = "外设控制",
        manifestPermissionName = "AudioManager · MEDIA_BUTTON",
        purposeDescription = "用于识别有线耳机、蓝牙耳机与 USB DAC 连接状态，支持拔出耳机自动暂停、连接耳机自动续播、蓝牙歌词延迟自动补偿及有线耳机中键双击/三击切歌。",
        privacyCommitment = "仅监听音频输出路由变化与耳机按键事件，绝不调用麦克风录音或获取蓝牙位置信息。",
        disabledImpactDescription = "关闭后将停用有线耳机双击/三击切歌、拔插耳机自动暂停/播放及蓝牙音频歌词延迟自动补偿。"
    ),
    CLIPBOARD_ACCESS(
        key = "perm_clipboard_access",
        title = "剪贴板读取与写入",
        badge = "分享口令识别与复制",
        manifestPermissionName = "ClipboardManager · READ/WRITE_CLIPBOARD",
        purposeDescription = "用于将歌曲/歌单分享链接、歌曲特征码 Hash 及诊断信息写入系统剪贴板，并在应用切回前台或打开搜索/歌单导入面板时自动识别剪贴板中的酷狗音乐与概念版分享链接。",
        privacyCommitment = "仅在您主动点击复制按钮，或应用处于前台且开启本权限时检测是否存在「kugou.com / kugouyouth://」音乐分享链接；绝不后台轮询、绝不上传或留存任何非音乐链接的私人剪贴板文本。",
        disabledImpactDescription = "关闭后将禁止应用读取剪贴板识别音乐分享口令，同时停用应用内一键复制分享链接与复制特征码功能（您仍可通过系统原生分享面板发送文本）。"
    ),
    BLUETOOTH_CAR_INTERCONNECT(
        key = "perm_bluetooth_car",
        title = "车载蓝牙识别与车机列表",
        badge = "车载互联",
        manifestPermissionName = "BLUETOOTH_CONNECT (neverForLocation) · AudioDeviceInfo",
        purposeDescription = "用于识别已连接的车载蓝牙音响名称、车载音频硬件类别码（CAR_AUDIO），并支持在未上车时离线浏览和管理手机「已配对车机蓝牙列表」，自动挂载 64-bit 座舱声学与车载蓝牙歌词。",
        privacyCommitment = "严格声明 neverForLocation 零定位标记，绝不扫描附近未配对蓝牙设备或推导物理位置；未授予系统蓝牙权限时自动降级为通过零权限音频输出路由识别当前设备。",
        disabledImpactDescription = "关闭后将停止读取蓝牙配对列表与车载硬件类别码，且不再通过蓝牙特征自动触发车载模式。"
    ),
    MICROPHONE_RECOGNITION(
        key = "perm_microphone_recognition",
        title = "麦克风拾音（听歌识曲）",
        badge = "听歌识曲",
        manifestPermissionName = "RECORD_AUDIO",
        purposeDescription = "用于在您主动点击「听歌识曲」时临时采集 3–12 秒环境音频片段（8000 Hz 单声道 PCM），直连酷狗官方音频指纹网关匹配当前周围播放的歌曲。",
        privacyCommitment = "仅在您主动停留在听歌识曲页面并点击拾音期间临时调用麦克风，音频片段仅驻留内存用于当次匹配、绝不落盘保存录音文件；识别完成、退出页面或切回后台瞬间立即释放麦克风硬件句柄。",
        disabledImpactDescription = "关闭后将禁止听歌识曲功能调用系统麦克风拾音（您仍可正常浏览此前的本地识曲历史记录）。"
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
        get() = AppPermissionType.entries.count { isEnabled(it) }

    val totalCount: Int
        get() = AppPermissionType.entries.size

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

    private val _state = MutableStateFlow(AppPermissionState())
    val state = _state.asStateFlow()

    var onMotionPermissionSyncedCallback: ((Boolean) -> Unit)? = null

    fun init(context: Context) {
        if (prefs != null) return
        val appCtx = context.applicationContext ?: context
        val p = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = p
        lastHandledClipboardSignature = p.getInt(KEY_LAST_HANDLED_CLIPBOARD_SIG, 0)

        val legacyMotionEnabled = if (runCatching { p.contains(AppPermissionType.MOTION_ORIENTATION.key) }.getOrDefault(false)) {
            true
        } else {
            val playerPrefs = appCtx.getSharedPreferences("concept_player_prefs", Context.MODE_PRIVATE)
            playerPrefs.getBoolean("motion_orientation_sensor_enabled", true)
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
        val updated = _state.value.withPermission(type, enabled)
        _state.value = updated
        prefs?.edit()?.putBoolean(type.key, enabled)?.apply()

        when (type) {
            AppPermissionType.SYSTEM_OVERLAY -> {
                if (!enabled) {
                    runCatching { SystemLyricBridge.setFloatingCapsuleEnabled(false) }
                }
            }
            AppPermissionType.BACKGROUND_GUARDIAN -> {
                runCatching { PlaybackService.updateBackgroundGuardianWakeMode(enabled) }
                if (!enabled) {
                    if (context != null) {
                        runCatching { VipGuardianManager.setEnabled(context, false) }
                    } else {
                        runCatching { VipGuardianManager.syncAutoClaimPreference(false) }
                    }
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
    }

    fun resetForTest() {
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
                    Environment.isExternalStorageManager() ||
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.READ_MEDIA_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                }
                else -> {
                    Environment.isExternalStorageManager() ||
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.READ_EXTERNAL_STORAGE
                        ) == PackageManager.PERMISSION_GRANTED
                }
            }
        }.getOrDefault(true)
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
                    safCount > 0 -> "已通过 SAF 授权 $safCount 个目录"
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
                        !enabled -> "默认关闭 · 需手动开启"
                        allFilesGranted -> "已开启 · 全盘存储已授权"
                        granted -> "已开启 · 存储读写已就绪"
                        else -> "已开启 · 待在系统设置授权存储"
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
                        "附近设备(蓝牙连接)已授权 · 完整车机列表可用"
                    } else {
                        "零权限音频路由兜底中 · 授权后支持离线配对列表"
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
            Toast.makeText(
                context,
                "已在「设置 - 权限管理」中关闭剪贴板读写权限",
                Toast.LENGTH_SHORT
            ).show()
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
                Toast.makeText(context, toastMessage, Toast.LENGTH_SHORT).show()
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
                Toast.makeText(
                    context,
                    "已在「设置 - 权限管理」中关闭剪贴板读写权限",
                    Toast.LENGTH_SHORT
                ).show()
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
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
                    openAllFilesAccessSettings(context)
                } else {
                    openAppDetailsSettings(context)
                }
            }
            AppPermissionType.BACKGROUND_GUARDIAN -> {
                if (!isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)) {
                    Toast.makeText(context, "请先开启「息屏唤醒锁与 VIP 自动守护」权限开关", Toast.LENGTH_SHORT).show()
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
            Toast.makeText(context, "无法打开系统应用设置页面", Toast.LENGTH_SHORT).show()
        }
    }
}
