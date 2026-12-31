package com.concept.music.service.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbManager
import android.media.AudioManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.concept.music.BuildConfig
import java.nio.ByteBuffer
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.pow

enum class UsbPermissionState {
    NOT_NEEDED,
    WAITING_PERMISSION,
    GRANTED,
    DENIED
}

enum class UsbExclusiveEngineMode {
    /** 路线 B · 用户态 UAC1/UAC2 硬件直管独占（推荐，全机型绕过系统 SRC） */
    HARDWARE_EXCLUSIVE,
    /** 系统路由直连（保留来电/微信通知音，仍自动旁路软件 DSP） */
    SYSTEM_DIRECT_ONLY
}

/**
 * USB 硬件独占音量控制兼容模式：
 * - [AUTO_HARDWARE]：默认推荐，通过 DAC 硬件 Feature Unit 无损调音（100% Bit-Perfect，含首次接管 -12 dB 防炸耳上限）；
 * - [FIXED_0DB_SOFTWARE_VOL]：兼容模式，将 DAC 硬件增益固定于 0 dB 并解静音，由高精 64-bit 引擎执行软件衰减（用于绕过个别固件 FU 寄存器静音死锁）；
 * - [FIXED_0DB_LOCK]：台放/耳放专用，锁定 DAC 0 dB 满幅直出且不衰减（需二次安全确认）。
 */
enum class UsbHardwareVolumeMode {
    AUTO_HARDWARE,
    FIXED_0DB_SOFTWARE_VOL,
    FIXED_0DB_LOCK
}

data class UsbHostSessionSnapshot(
    val detectedDeviceId: Int = 0,
    val detectedDeviceName: String = "",
    val vendorId: Int = 0,
    val productId: Int = 0,
    val permissionState: UsbPermissionState = UsbPermissionState.NOT_NEEDED,
    val isHardwareClaimed: Boolean = false,
    val capabilities: NativeUsbDacCapabilities? = null,
    val activeStreamConfig: NativeUsbStreamConfig? = null,
    val hardwareVolumePercent: Float = 0.5f,
    val hardwareVolumeUnit256Db: Int = 0,
    val hardwareVolumeMode: UsbHardwareVolumeMode = UsbHardwareVolumeMode.AUTO_HARDWARE,
    val isUsingSoftwareVolumeFallback: Boolean = false,
    val isAsyncFeedbackActive: Boolean = false,
    val underrunCount: Long = 0L,
    val lastErrorReason: String = ""
)

/**
 * Android USB Host 权限授权、外设探测、原生引擎托管与防炸耳硬件音量会话管理器（兼容 Android 8–17 / API 26–37）：
 * - 车机独立版 (`IS_CAR_FLAVOR`) 零操作物理隔离；
 * - 未开启开关或处于 `SYSTEM_DIRECT_ONLY` 时零原生库加载、零权限打扰；
 * - 所有接口剥离/占领/AltSetting 切换均统一交由 C++17 `usbdevfs` 原生引擎在 `ctrlMutex_`、15ms 淡出与停线程屏障内原子执行，
 *   彻底杜绝 Kotlin 抢先 `setInterface` 砍死在飞 URB 或盲目 `claimInterface` 导致退出时麦克风/音频接口未归还的隐患；
 * - 内置硬件切流故障熔断器与单曲采样率不支持追踪，彻底杜绝「抢占→失败→归还→重枚举→再抢占」无限震荡死循环；
 * - 当 DAC 无硬件 Feature Unit 音量寄存器时，自动启用 64-bit 原生软件防炸耳调音（默认 -12 dB 上限），防止满幅炸耳与音量键失灵。
 */
object UsbHostExclusiveSession {
    const val ACTION_USB_PERMISSION = "com.concept.music.action.USB_DAC_PERMISSION"
    private const val ERRNO_ENOTSUP = -95

    private fun resolvePermissionAction(ctx: Context): String {
        val pkg = ctx.packageName.orEmpty().ifBlank { "com.concept.music" }
        return "$pkg.action.USB_DAC_PERMISSION"
    }

    private val sessionLock = Any()
    private val permissionReqSeq = AtomicInteger(4100)
    private val deniedDeviceIds: MutableSet<Int> = Collections.newSetFromMap(ConcurrentHashMap())
    private val circuitBrokenDeviceIds: MutableSet<Int> = Collections.newSetFromMap(ConcurrentHashMap())
    private val unsupportedRatesByDeviceId: ConcurrentHashMap<Int, MutableSet<Int>> = ConcurrentHashMap()

    // 惰性后台单线程执行器：常规未接入 USB DAC 时零线程创建、零内存占用
    private val usbEventExecutor by lazy {
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "breeze-usb-host-event").apply { isDaemon = true }
        }
    }
    private val usbVolumeExecutor by lazy {
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "breeze-usb-dac-vol").apply { isDaemon = true }
        }
    }
    private const val NO_PENDING_VOLUME_CMD = Long.MIN_VALUE
    // 原子打包 (units: lower 32 bits, mute: bit 32)，消除音量与静音标志跨线程撕裂
    private val pendingVolumeCmd = AtomicLong(NO_PENDING_VOLUME_CMD)
    private val volumeDrainScheduled = AtomicBoolean(false)

    private fun packVolumeCmd(units: Int, mute: Boolean): Long {
        val low = units.toLong() and 0xFFFF_FFFFL
        return if (mute) (low or (1L shl 32)) else low
    }

    @Volatile
    private var appContext: Context? = null
    @Volatile
    private var receiverRegistered = false

    @Volatile
    private var activeConnection: UsbDeviceConnection? = null
    @Volatile
    private var activeUsbDevice: UsbDevice? = null
    @Volatile
    private var activeNativeHandle: Long = 0L
    @Volatile
    private var activeCapabilities: NativeUsbDacCapabilities? = null
    @Volatile
    private var activeStreamConfig: NativeUsbStreamConfig? = null

    @Volatile
    private var pendingPermissionDeviceId: Int = -1
    @Volatile
    private var currentVolumeUnit256Db: Int = 0
    @Volatile
    private var currentVolumePercent: Float = 0.5f
    @Volatile
    private var lastNonFixedVolumePercent: Float = 0.5f
    @Volatile
    private var hardwareVolumeMode: UsbHardwareVolumeMode = UsbHardwareVolumeMode.AUTO_HARDWARE
    @Volatile
    private var usingSoftwareVolumeFallback: Boolean = false

    // Kotlin 侧轻量诊断探针（仅按需读取，0 后台线程）
    @Volatile
    private var lastSinkDeckSlotId: Int = -1
    @Volatile
    private var lastSinkPlayRequested: Boolean = false
    private val sinkConfigureAttempts = AtomicInteger(0)
    private val sinkNonZeroCalls = AtomicLong(0L)
    @Volatile
    private var lastConfigureSummary: String = "none"

    private val snapshotRef = AtomicReference(UsbHostSessionSnapshot())
    val snapshot: UsbHostSessionSnapshot get() = snapshotRef.get()

    @Volatile
    var onSessionStateChanged: ((UsbHostSessionSnapshot) -> Unit)? = null

    @Volatile
    var onUsbAudioDeviceAttached: ((UsbDevice) -> Unit)? = null

    @Volatile
    var onHardwareDetachedOrFaulted: ((deviceName: String, wasActive: Boolean) -> Unit)? = null

    @Volatile
    var onStreamConfigureFailedFallback: ((statusCode: Int, sampleRateHz: Int, reason: String) -> Unit)? = null

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val ctx = context?.applicationContext ?: appContext ?: return
            val action = intent?.action ?: return
            val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
            }
            val expectedPermAction = resolvePermissionAction(ctx)
            when (action) {
                expectedPermAction, ACTION_USB_PERMISSION -> {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    val pendingResult = runCatching { goAsync() }.getOrNull()
                    usbEventExecutor.execute {
                        try {
                            handlePermissionResult(ctx, device, granted)
                        } finally {
                            runCatching { pendingResult?.finish() }
                        }
                    }
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    if (device != null) {
                        deniedDeviceIds.remove(device.deviceId)
                        circuitBrokenDeviceIds.remove(device.deviceId)
                        unsupportedRatesByDeviceId.remove(device.deviceId)
                        val pendingResult = runCatching { goAsync() }.getOrNull()
                        usbEventExecutor.execute {
                            try {
                                handleDeviceDetached(device)
                            } finally {
                                runCatching { pendingResult?.finish() }
                            }
                        }
                    }
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    if (device != null) {
                        deniedDeviceIds.remove(device.deviceId)
                        circuitBrokenDeviceIds.remove(device.deviceId)
                        unsupportedRatesByDeviceId.remove(device.deviceId)
                        if (isUsbAudioOutputCapableDevice(device)) {
                            onUsbAudioDeviceAttached?.invoke(device)
                        }
                    }
                }
            }
        }
    }

    fun registerLifecycle(context: Context) {
        if (BuildConfig.IS_CAR_FLAVOR) return
        val ctx = context.applicationContext
        appContext = ctx
        synchronized(sessionLock) {
            if (receiverRegistered) return
            val permAction = resolvePermissionAction(ctx)
            val filter = IntentFilter().apply {
                addAction(permAction)
                if (permAction != ACTION_USB_PERMISSION) {
                    addAction(ACTION_USB_PERMISSION)
                }
                addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
                addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
            }
            runCatching {
                ContextCompat.registerReceiver(ctx, usbReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
                receiverRegistered = true
            }
        }
    }

    fun unregisterLifecycle(context: Context?) {
        if (BuildConfig.IS_CAR_FLAVOR) return
        closeSession(isDetached = false)
        val ctx = context?.applicationContext ?: appContext
        synchronized(sessionLock) {
            if (receiverRegistered && ctx != null) {
                runCatching { ctx.unregisterReceiver(usbReceiver) }
                receiverRegistered = false
            }
        }
    }

    fun isSessionOpenAndReady(): Boolean = activeNativeHandle > 0L && activeConnection != null

    fun currentNativeHandle(): Long = activeNativeHandle

    fun currentCapabilities(): NativeUsbDacCapabilities? = activeCapabilities

    fun isDeviceCircuitBroken(deviceId: Int): Boolean = deviceId != 0 && deviceId in circuitBrokenDeviceIds

    fun isSampleRateKnownUnsupported(deviceId: Int, sampleRateHz: Int): Boolean {
        if (deviceId == 0 || sampleRateHz <= 0) return false
        return unsupportedRatesByDeviceId[deviceId]?.contains(sampleRateHz) == true
    }

    fun clearCircuitBreaker(deviceId: Int = -1) {
        if (deviceId <= 0) {
            circuitBrokenDeviceIds.clear()
            unsupportedRatesByDeviceId.clear()
        } else {
            circuitBrokenDeviceIds.remove(deviceId)
            unsupportedRatesByDeviceId.remove(deviceId)
        }
    }

    internal fun recordCircuitBreakerForTest(deviceId: Int, statusCode: Int, sampleRateHz: Int) {
        if (deviceId == 0) return
        if (statusCode == ERRNO_ENOTSUP && sampleRateHz > 0) {
            unsupportedRatesByDeviceId
                .computeIfAbsent(deviceId) { Collections.newSetFromMap(ConcurrentHashMap()) }
                .add(sampleRateHz)
        } else {
            circuitBrokenDeviceIds.add(deviceId)
        }
    }

    fun getHardwareVolumeMode(): UsbHardwareVolumeMode = hardwareVolumeMode

    fun isFixedFullScaleEnabled(): Boolean = hardwareVolumeMode == UsbHardwareVolumeMode.FIXED_0DB_LOCK

    fun setFixedFullScalePreference(enabled: Boolean) {
        val next = when {
            enabled -> UsbHardwareVolumeMode.FIXED_0DB_LOCK
            hardwareVolumeMode == UsbHardwareVolumeMode.FIXED_0DB_LOCK -> UsbHardwareVolumeMode.AUTO_HARDWARE
            else -> hardwareVolumeMode
        }
        setHardwareVolumeModePreference(next)
    }

    fun setHardwareVolumeModePreference(mode: UsbHardwareVolumeMode) {
        hardwareVolumeMode = mode
        synchronized(sessionLock) {
            val handle = activeNativeHandle
            val vr = activeCapabilities?.volumeRange
            if (handle > 0L) {
                applyVolumeModeToActiveHandleLocked(handle, vr, mode)
                publishSnapshotLocked()
            } else {
                val updated = snapshotRef.updateAndGet { it.copy(hardwareVolumeMode = mode) }
                onSessionStateChanged?.invoke(updated)
            }
        }
    }

    private fun applyVolumeModeToActiveHandleLocked(
        handle: Long,
        vr: NativeUsbVolumeRange?,
        mode: UsbHardwareVolumeMode
    ) {
        when (mode) {
            UsbHardwareVolumeMode.AUTO_HARDWARE -> {
                if (vr != null && vr.supported) {
                    usingSoftwareVolumeFallback = false
                    UsbDacNativeBridge.setSoftwareGain(handle, 1.0f)
                    val safeUnits = UacDescriptorModel.computeSafeInitialHardwareVolumeUnit256Db(
                        systemVolumeFraction = lastNonFixedVolumePercent.coerceIn(0.15f, 0.85f),
                        minUnit256Db = vr.minUnit256Db,
                        maxUnit256Db = vr.maxUnit256Db,
                        resUnit256Db = vr.resUnit256Db,
                        fixedFullScale = false
                    )
                    UsbDacNativeBridge.setHardwareMute(handle, false)
                    if (UsbDacNativeBridge.setHardwareVolume(handle, safeUnits) == 0) {
                        currentVolumeUnit256Db = safeUnits
                        currentVolumePercent = UacDescriptorModel.unit256DbToPercent(safeUnits, vr.minUnit256Db, vr.maxUnit256Db)
                    }
                } else {
                    // 无硬件音量 Feature Unit 的 DAC：自动启用 64-bit 原生软件防炸耳上限 (-12 dB)，
                    // 防止首次接入 0 dB 满幅炸耳且手机音量键完全失灵。
                    usingSoftwareVolumeFallback = true
                    val safeUnits = UacDescriptorModel.computeSafeInitialHardwareVolumeUnit256Db(
                        systemVolumeFraction = lastNonFixedVolumePercent.coerceIn(0.15f, 0.85f),
                        minUnit256Db = -60 * 256,
                        maxUnit256Db = 0,
                        resUnit256Db = 128,
                        fixedFullScale = false
                    )
                    currentVolumeUnit256Db = safeUnits
                    currentVolumePercent = UacDescriptorModel.unit256DbToPercent(safeUnits, -60 * 256, 0)
                    UsbDacNativeBridge.setSoftwareGain(handle, unit256DbToLinearGain(safeUnits))
                }
            }
            UsbHardwareVolumeMode.FIXED_0DB_SOFTWARE_VOL -> {
                usingSoftwareVolumeFallback = true
                if (vr != null && vr.supported) {
                    val zeroDbUnits = UacDescriptorModel.snapToVolumeResolution(
                        0.coerceIn(vr.minUnit256Db, vr.maxUnit256Db),
                        vr.minUnit256Db,
                        vr.maxUnit256Db,
                        vr.resUnit256Db
                    )
                    UsbDacNativeBridge.setHardwareMute(handle, false)
                    UsbDacNativeBridge.setHardwareVolume(handle, zeroDbUnits)
                }
                val safeUnits = UacDescriptorModel.computeSafeInitialHardwareVolumeUnit256Db(
                    systemVolumeFraction = lastNonFixedVolumePercent.coerceIn(0.12f, 0.65f),
                    minUnit256Db = -60 * 256,
                    maxUnit256Db = 0,
                    resUnit256Db = 128,
                    fixedFullScale = false
                )
                currentVolumeUnit256Db = safeUnits
                currentVolumePercent = UacDescriptorModel.unit256DbToPercent(safeUnits, -60 * 256, 0)
                UsbDacNativeBridge.setSoftwareGain(handle, unit256DbToLinearGain(safeUnits))
            }
            UsbHardwareVolumeMode.FIXED_0DB_LOCK -> {
                usingSoftwareVolumeFallback = false
                UsbDacNativeBridge.setSoftwareGain(handle, 1.0f)
                if (vr != null && vr.supported) {
                    val zeroDbUnits = UacDescriptorModel.snapToVolumeResolution(
                        0.coerceIn(vr.minUnit256Db, vr.maxUnit256Db),
                        vr.minUnit256Db,
                        vr.maxUnit256Db,
                        vr.resUnit256Db
                    )
                    UsbDacNativeBridge.setHardwareMute(handle, false)
                    UsbDacNativeBridge.setHardwareVolume(handle, zeroDbUnits)
                    currentVolumeUnit256Db = zeroDbUnits
                    currentVolumePercent = UacDescriptorModel.unit256DbToPercent(zeroDbUnits, vr.minUnit256Db, vr.maxUnit256Db)
                } else {
                    currentVolumeUnit256Db = 0
                    currentVolumePercent = 1.0f
                }
            }
        }
    }

    private fun softwarePercentToUnit256Db(percent: Float): Int {
        return UacDescriptorModel.percentToUnit256Db(
            percent = percent.coerceIn(0f, 1f),
            minUnit256Db = -60 * 256,
            maxUnit256Db = 0,
            resUnit256Db = 128
        )
    }

    private fun unit256DbToLinearGain(unit256Db: Int): Float {
        if (unit256Db <= -60 * 256) return 0f
        if (unit256Db >= 0) return 1f
        val db = unit256Db / 256.0
        return 10.0.pow(db / 20.0).toFloat().coerceIn(0f, 1f)
    }

    fun findConnectedUsbAudioDac(context: Context): UsbDevice? {
        if (BuildConfig.IS_CAR_FLAVOR) return null
        val usbMgr = runCatching {
            context.applicationContext.getSystemService(Context.USB_SERVICE) as? UsbManager
        }.getOrNull() ?: return null
        val list = runCatching { usbMgr.deviceList?.values.orEmpty() }.getOrDefault(emptyList())
        // 优先挑选显式暴露 ISO OUT 音频流端点的真 DAC，杜绝纯麦克风/MIDI 键盘遮蔽同 Hub 下的真 DAC
        return list.firstOrNull { hasExplicitIsoAudioOutEndpoint(it) }
            ?: list.firstOrNull { isUsbAudioOutputCapableDevice(it) }
    }

    private fun hasExplicitIsoAudioOutEndpoint(device: UsbDevice): Boolean {
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            if (intf.interfaceClass != UsbConstants.USB_CLASS_AUDIO || intf.interfaceSubclass != 2) continue
            for (e in 0 until intf.endpointCount) {
                val ep = intf.getEndpoint(e)
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_ISOC && ep.direction == UsbConstants.USB_DIR_OUT) {
                    return true
                }
            }
        }
        val cfgCount = runCatching { device.configurationCount }.getOrDefault(0)
        for (c in 0 until cfgCount) {
            val cfg = runCatching { device.getConfiguration(c) }.getOrNull() ?: continue
            for (i in 0 until cfg.interfaceCount) {
                val intf = cfg.getInterface(i)
                if (intf.interfaceClass != UsbConstants.USB_CLASS_AUDIO || intf.interfaceSubclass != 2) continue
                for (e in 0 until intf.endpointCount) {
                    val ep = intf.getEndpoint(e)
                    if (ep.type == UsbConstants.USB_ENDPOINT_XFER_ISOC && ep.direction == UsbConstants.USB_DIR_OUT) {
                        return true
                    }
                }
            }
        }
        return false
    }

    internal fun isUsbAudioOutputCapableDevice(device: UsbDevice): Boolean {
        if (hasExplicitIsoAudioOutEndpoint(device)) return true
        // 部分设备仅在 AltSetting 0 枚举时 endpointCount==0；仅当存在 AudioControl + AudioStreaming 接口且非纯 Capture 麦克风时放行
        var hasAudioControl = false
        var hasAudioStreamingZeroEp = false
        var hasAnyIsoInOnly = false
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            if (intf.interfaceClass != UsbConstants.USB_CLASS_AUDIO) continue
            if (intf.interfaceSubclass == 1) {
                hasAudioControl = true
            } else if (intf.interfaceSubclass == 2) {
                if (intf.endpointCount == 0) {
                    hasAudioStreamingZeroEp = true
                } else {
                    for (e in 0 until intf.endpointCount) {
                        val ep = intf.getEndpoint(e)
                        if (ep.type == UsbConstants.USB_ENDPOINT_XFER_ISOC && ep.direction == UsbConstants.USB_DIR_IN) {
                            hasAnyIsoInOnly = true
                        }
                    }
                }
            }
        }
        return hasAudioControl && hasAudioStreamingZeroEp && !hasAnyIsoInOnly
    }

    internal fun resolveUsbDeviceDisplayName(device: UsbDevice): String {
        val prod = runCatching { device.productName?.trim().orEmpty() }.getOrDefault("")
        val mfg = runCatching { device.manufacturerName?.trim().orEmpty() }.getOrDefault("")
        return when {
            prod.isNotBlank() && mfg.isNotBlank() && !prod.contains(mfg, ignoreCase = true) -> "$mfg $prod"
            prod.isNotBlank() -> prod
            mfg.isNotBlank() -> "$mfg USB DAC"
            else -> "USB DAC (${"%04X:%04X".format(device.vendorId, device.productId)})"
        }
    }

    fun ensureSessionForDevice(
        context: Context,
        device: UsbDevice?,
        requestPermissionIfMissing: Boolean,
        userInitiated: Boolean
    ): UsbHostSessionSnapshot {
        if (BuildConfig.IS_CAR_FLAVOR) return snapshotRef.get()
        val ctx = context.applicationContext
        registerLifecycle(ctx)

        if (device == null) {
            closeSession(isDetached = false)
            return snapshotRef.get()
        }

        val usbMgr = runCatching {
            ctx.getSystemService(Context.USB_SERVICE) as? UsbManager
        }.getOrNull() ?: return snapshotRef.get()

        synchronized(sessionLock) {
            if (activeNativeHandle > 0L && activeUsbDevice?.deviceId == device.deviceId) {
                return snapshotRef.get()
            }
            if (activeNativeHandle > 0L) {
                closeSessionLocked(isDetached = false)
            }

            val devName = resolveUsbDeviceDisplayName(device)
            if (usbMgr.hasPermission(device)) {
                deniedDeviceIds.remove(device.deviceId)
                pendingPermissionDeviceId = -1
                openAndClaimLocked(ctx, usbMgr, device)
                return snapshotRef.get()
            }

            if (!userInitiated && device.deviceId in deniedDeviceIds) {
                val snap = UsbHostSessionSnapshot(
                    detectedDeviceId = device.deviceId,
                    detectedDeviceName = devName,
                    vendorId = device.vendorId,
                    productId = device.productId,
                    permissionState = UsbPermissionState.DENIED,
                    isHardwareClaimed = false,
                    hardwareVolumeMode = hardwareVolumeMode,
                    lastErrorReason = "已取消 USB 硬件直管授权，点击「授权访问 DAC」可重新启用独占"
                )
                snapshotRef.set(snap)
                onSessionStateChanged?.invoke(snap)
                return snap
            }

            if (requestPermissionIfMissing) {
                if (userInitiated) {
                    deniedDeviceIds.remove(device.deviceId)
                    clearCircuitBreaker(device.deviceId)
                }
                if (pendingPermissionDeviceId != device.deviceId || userInitiated) {
                    pendingPermissionDeviceId = device.deviceId
                    val permIntent = Intent(resolvePermissionAction(ctx)).setPackage(ctx.packageName)
                    val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    } else {
                        PendingIntent.FLAG_UPDATE_CURRENT
                    }
                    val pi = PendingIntent.getBroadcast(ctx, permissionReqSeq.incrementAndGet(), permIntent, flags)
                    runCatching { usbMgr.requestPermission(device, pi) }
                }
                val snap = UsbHostSessionSnapshot(
                    detectedDeviceId = device.deviceId,
                    detectedDeviceName = devName,
                    vendorId = device.vendorId,
                    productId = device.productId,
                    permissionState = UsbPermissionState.WAITING_PERMISSION,
                    isHardwareClaimed = false,
                    hardwareVolumeMode = hardwareVolumeMode,
                    lastErrorReason = "等待您在系统弹窗中允许访问 $devName 以启用真·硬件独占"
                )
                snapshotRef.set(snap)
                onSessionStateChanged?.invoke(snap)
                return snap
            }

            val snap = UsbHostSessionSnapshot(
                detectedDeviceId = device.deviceId,
                detectedDeviceName = devName,
                vendorId = device.vendorId,
                productId = device.productId,
                permissionState = UsbPermissionState.WAITING_PERMISSION,
                isHardwareClaimed = false,
                hardwareVolumeMode = hardwareVolumeMode
            )
            snapshotRef.set(snap)
            onSessionStateChanged?.invoke(snap)
            return snap
        }
    }

    fun requestExplicitPermission(context: Context): Boolean {
        if (BuildConfig.IS_CAR_FLAVOR) return false
        val ctx = context.applicationContext
        val dev = findConnectedUsbAudioDac(ctx) ?: return false
        ensureSessionForDevice(ctx, dev, requestPermissionIfMissing = true, userInitiated = true)
        return true
    }

    private fun handlePermissionResult(ctx: Context, device: UsbDevice?, granted: Boolean) {
        val target = device ?: findConnectedUsbAudioDac(ctx) ?: return
        val usbMgr = runCatching {
            ctx.getSystemService(Context.USB_SERVICE) as? UsbManager
        }.getOrNull() ?: return

        synchronized(sessionLock) {
            pendingPermissionDeviceId = -1
            if (granted) {
                deniedDeviceIds.remove(target.deviceId)
                openAndClaimLocked(ctx, usbMgr, target)
            } else {
                deniedDeviceIds.add(target.deviceId)
                val snap = UsbHostSessionSnapshot(
                    detectedDeviceId = target.deviceId,
                    detectedDeviceName = resolveUsbDeviceDisplayName(target),
                    vendorId = target.vendorId,
                    productId = target.productId,
                    permissionState = UsbPermissionState.DENIED,
                    isHardwareClaimed = false,
                    hardwareVolumeMode = hardwareVolumeMode,
                    lastErrorReason = "您拒绝了 USB 硬件访问权限，已回退为系统音频直连"
                )
                snapshotRef.set(snap)
                onSessionStateChanged?.invoke(snap)
            }
        }
    }

    private fun openAndClaimLocked(ctx: Context, usbMgr: UsbManager, device: UsbDevice) {
        val devName = resolveUsbDeviceDisplayName(device)
        if (!UsbDacNativeBridge.ensureLoaded()) {
            val snap = UsbHostSessionSnapshot(
                detectedDeviceId = device.deviceId,
                detectedDeviceName = devName,
                vendorId = device.vendorId,
                productId = device.productId,
                permissionState = UsbPermissionState.GRANTED,
                isHardwareClaimed = false,
                hardwareVolumeMode = hardwareVolumeMode,
                lastErrorReason = "当前构建环境未载入原生 USB 驱动库，已自动回退为系统音频直连"
            )
            snapshotRef.set(snap)
            onSessionStateChanged?.invoke(snap)
            return
        }

        val conn = runCatching { usbMgr.openDevice(device) }.getOrNull()
        val fd = conn?.fileDescriptor ?: -1
        val rawDesc = conn?.rawDescriptors
        if (conn == null || fd < 0 || rawDesc == null || rawDesc.size < 9) {
            runCatching { conn?.close() }
            val snap = UsbHostSessionSnapshot(
                detectedDeviceId = device.deviceId,
                detectedDeviceName = devName,
                vendorId = device.vendorId,
                productId = device.productId,
                permissionState = UsbPermissionState.GRANTED,
                isHardwareClaimed = false,
                hardwareVolumeMode = hardwareVolumeMode,
                lastErrorReason = "打开 USB 设备描述符失败，已自动回退为系统音频直连"
            )
            snapshotRef.set(snap)
            onSessionStateChanged?.invoke(snap)
            return
        }

        // 统一交由 C++17 usbdevfs 引擎精确 detach & claim 实际播放所需的 AC / AS OUT 接口：
        // 避免提前通过 Android 框架盲目 claim 全部 Audio 接口（如麦克风 AS IN）导致失败不归还或退出后麦克风失联。
        val handle = UsbDacNativeBridge.openDevice(
            fd = fd,
            rawDescriptors = rawDesc,
            isHighSpeedHint = -1,
            vendorId = device.vendorId,
            productId = device.productId
        )
        if (handle <= 0L) {
            runCatching { conn.close() }
            circuitBrokenDeviceIds.add(device.deviceId)
            val snap = UsbHostSessionSnapshot(
                detectedDeviceId = device.deviceId,
                detectedDeviceName = devName,
                vendorId = device.vendorId,
                productId = device.productId,
                permissionState = UsbPermissionState.GRANTED,
                isHardwareClaimed = false,
                hardwareVolumeMode = hardwareVolumeMode,
                lastErrorReason = "未能识别标准 UAC1/UAC2 PCM 音频接口 (code=$handle)，已回退系统直连"
            )
            snapshotRef.set(snap)
            onSessionStateChanged?.invoke(snap)
            return
        }

        val caps = UsbDacNativeBridge.getCapabilities(handle)
        activeConnection = conn
        activeUsbDevice = device
        activeNativeHandle = handle
        activeCapabilities = caps
        activeStreamConfig = null
        sinkConfigureAttempts.set(0)
        sinkNonZeroCalls.set(0L)
        lastConfigureSummary = "opened(uac=${caps?.uacVersion ?: 0},rates=${caps?.supportedSampleRates?.size ?: 0})"

        val vr = caps?.volumeRange
        val sysFraction = readSystemMediaVolumeFraction(ctx)
        lastNonFixedVolumePercent = sysFraction.coerceIn(0.15f, 0.85f)
        applyVolumeModeToActiveHandleLocked(handle, vr, hardwareVolumeMode)
        if (hardwareVolumeMode != UsbHardwareVolumeMode.FIXED_0DB_LOCK) {
            lastNonFixedVolumePercent = currentVolumePercent
        }

        publishSnapshotLocked()
    }

    private fun readSystemMediaVolumeFraction(ctx: Context): Float {
        return runCatching {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return@runCatching 0.4f
            val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            (cur.toFloat() / max.toFloat()).coerceIn(0.05f, 1.0f)
        }.getOrDefault(0.4f)
    }

    fun configureStream(sampleRateHz: Int, media3Encoding: Int, channels: Int): NativeUsbStreamConfig {
        synchronized(sessionLock) {
            val handle = activeNativeHandle
            if (handle <= 0L) {
                return NativeUsbStreamConfig(-19, 0, 0, 0, 0, false)
            }
            sinkConfigureAttempts.incrementAndGet()
            val nativeEnc = UsbDacNativeBridge.mapMedia3EncodingToNative(media3Encoding)
            // 严禁在此抢先调用 Android 框架层 setInterface：旧流若仍有 ISO URB 在飞会被内核 devio.c
            // 同步 kill (-ENOENT) 误触发 deviceFaulted_，且会破坏 UAC2 先淡出→停线程→Alt0→切钟→AltN 规范。
            val res = UsbDacNativeBridge.configureStream(handle, sampleRateHz, nativeEnc, channels)
            lastConfigureSummary = "sr=${sampleRateHz}Hz,enc=$nativeEnc,ch=$channels->status=${res.status},alt=${res.altSetting}"
            if (res.isSuccess) {
                activeStreamConfig = res
                publishSnapshotLocked()
            }
            return res
        }
    }

    /**
     * 当 `UsbRoutingAudioSink.configure()` 遇到硬件切钟或首包 URB 提交失败时，
     * 立即记录熔断状态（区分单曲采样率不支持 vs 设备级切流故障，防止无限重抢死循环）
     * 并释放原生句柄，经 C++ `USBDEVFS_CONNECT` 归还内核 `snd-usb-audio` 驱动。
     */
    fun onStreamConfigureFailed(statusCode: Int, sampleRateHz: Int) {
        val reason = if (statusCode == ERRNO_ENOTSUP) {
            "当前 DAC 硬件不原生支持 ${sampleRateHz / 1000.0}kHz，已自动切回系统直连确保正常出声（换播支持采样率曲目将自动恢复独占）"
        } else {
            "USB 硬件切流失败 (rate=${sampleRateHz}Hz, code=$statusCode)，已归还系统音频驱动并停止重复抢占"
        }
        synchronized(sessionLock) {
            if (activeNativeHandle <= 0L) return
            val devId = activeUsbDevice?.deviceId ?: snapshotRef.get().detectedDeviceId
            if (devId != 0) {
                if (statusCode == ERRNO_ENOTSUP && sampleRateHz > 0) {
                    unsupportedRatesByDeviceId
                        .computeIfAbsent(devId) { Collections.newSetFromMap(ConcurrentHashMap()) }
                        .add(sampleRateHz)
                } else {
                    circuitBrokenDeviceIds.add(devId)
                }
            }
            closeSessionLocked(isDetached = false, reason = reason)
        }
        onStreamConfigureFailedFallback?.invoke(statusCode, sampleRateHz, reason)
    }

    fun recordSinkTelemetry(deckSlotId: Int, playRequested: Boolean, nonZeroBuffer: Boolean) {
        lastSinkDeckSlotId = deckSlotId
        lastSinkPlayRequested = playRequested
        if (nonZeroBuffer) {
            sinkNonZeroCalls.incrementAndGet()
        }
    }

    fun buildDiagnosticsReport(): String {
        val snap = snapshotRef.get()
        val handle = activeNativeHandle
        val nativeDiag = if (handle > 0L) UsbDacNativeBridge.getDiagnosticsString(handle) else ""
        return buildString {
            appendLine("=== BreezeMusic USB DAC Diagnostics ===")
            appendLine("Device: ${snap.detectedDeviceName.ifBlank { "none" }} (${String.format(Locale.US, "%04X:%04X", snap.vendorId, snap.productId)})")
            appendLine("Session: claimed=${snap.isHardwareClaimed} perm=${snap.permissionState} volMode=${snap.hardwareVolumeMode} swVolFallback=${snap.isUsingSoftwareVolumeFallback}")
            appendLine("LastConfigure: $lastConfigureSummary")
            appendLine("Sink: deckSlot=$lastSinkDeckSlotId playReq=$lastSinkPlayRequested cfgAttempts=${sinkConfigureAttempts.get()} nonZeroWrites=${sinkNonZeroCalls.get()}")
            if (snap.lastErrorReason.isNotBlank()) {
                appendLine("LastReason: ${snap.lastErrorReason}")
            }
            if (nativeDiag.isNotBlank()) {
                appendLine("--- Native Engine ---")
                appendLine(nativeDiag)
            } else {
                appendLine("Native Engine: inactive")
            }
        }.trim()
    }

    fun startStream(): Int {
        val handle = activeNativeHandle
        return if (handle > 0L) UsbDacNativeBridge.startStream(handle) else -19
    }

    fun pauseStream(): Int {
        val handle = activeNativeHandle
        return if (handle > 0L) UsbDacNativeBridge.pauseStream(handle) else -19
    }

    fun flushStream(): Int {
        val handle = activeNativeHandle
        return if (handle > 0L) UsbDacNativeBridge.flushStream(handle) else -19
    }

    fun stopStream(): Int {
        val handle = activeNativeHandle
        return if (handle > 0L) UsbDacNativeBridge.stopStream(handle) else -19
    }

    fun writeDirectBuffer(directBuffer: ByteBuffer, offset: Int, length: Int): Int {
        val handle = activeNativeHandle
        if (handle <= 0L) return -19
        return UsbDacNativeBridge.writeDirectBuffer(handle, directBuffer, offset, length)
    }

    fun readStreamStatsInto(outStats: LongArray): Boolean {
        val handle = activeNativeHandle
        if (handle <= 0L) return false
        return UsbDacNativeBridge.readStreamStatsInto(handle, outStats)
    }

    fun setPlayerVolume(linearGain: Float) {
        val handle = activeNativeHandle
        if (handle > 0L) {
            UsbDacNativeBridge.setPlayerVolume(handle, linearGain.coerceIn(0f, 1f))
        }
    }

    fun isAdjustableVolumeAvailable(): Boolean {
        val handle = activeNativeHandle
        if (handle <= 0L) return false
        return hardwareVolumeMode != UsbHardwareVolumeMode.FIXED_0DB_LOCK
    }

    /**
     * 120Hz UI / 实体音量键专用的无阻塞最新值合并（Coalescing）音量调节：
     * - 兼容 `AUTO_HARDWARE`（有硬件 FU 走 DAC 硬件调音；无硬件 FU 自动回退 64-bit 原生软件防炸耳调音）
     *   与 `FIXED_0DB_SOFTWARE_VOL`（固定 0 dB + 64-bit 软件高精衰减）。
     */
    fun setHardwareVolumeNormalizedAsync(percent: Float): Pair<Float, String>? {
        val handle = activeNativeHandle
        if (handle <= 0L) return null
        val clamped = percent.coerceIn(0f, 1f)

        if (hardwareVolumeMode == UsbHardwareVolumeMode.FIXED_0DB_LOCK) return null
        val vr = activeCapabilities?.volumeRange
        if (hardwareVolumeMode == UsbHardwareVolumeMode.FIXED_0DB_SOFTWARE_VOL ||
            usingSoftwareVolumeFallback ||
            vr == null || !vr.supported
        ) {
            val units = softwarePercentToUnit256Db(clamped)
            return applyVolumeUnitsAsync(handle, units, -60 * 256, 0, isSoftware = true, muteRequested = clamped <= 0.001f)
        }

        val units = UacDescriptorModel.percentToUnit256Db(clamped, vr.minUnit256Db, vr.maxUnit256Db, vr.resUnit256Db)
        return applyVolumeUnitsAsync(handle, units, vr.minUnit256Db, vr.maxUnit256Db, isSoftware = false, muteRequested = clamped <= 0.001f)
    }

    private fun applyVolumeUnitsAsync(
        handle: Long,
        units: Int,
        minUnits: Int,
        maxUnits: Int,
        isSoftware: Boolean,
        muteRequested: Boolean
    ): Pair<Float, String> {
        val snappedPct = UacDescriptorModel.unit256DbToPercent(units, minUnits, maxUnits)
        val dbLabel = UacDescriptorModel.formatUnit256DbLabel(units)
        currentVolumeUnit256Db = units
        currentVolumePercent = snappedPct
        lastNonFixedVolumePercent = snappedPct
        snapshotRef.updateAndGet { cur ->
            if (!cur.isHardwareClaimed || activeNativeHandle != handle) cur else cur.copy(
                hardwareVolumePercent = snappedPct,
                hardwareVolumeUnit256Db = units,
                isUsingSoftwareVolumeFallback = isSoftware
            )
        }
        if (isSoftware) {
            UsbDacNativeBridge.setSoftwareGain(handle, unit256DbToLinearGain(units))
        } else {
            pendingVolumeCmd.set(packVolumeCmd(units, muteRequested))
            scheduleVolumeDrain()
        }
        return snappedPct to dbLabel
    }

    fun adjustHardwareVolumeByStepAsync(deltaPercent: Float): Pair<Float, String>? {
        val handle = activeNativeHandle
        if (handle <= 0L || hardwareVolumeMode == UsbHardwareVolumeMode.FIXED_0DB_LOCK) return null
        val curPct = currentVolumePercent
        val curUnits = currentVolumeUnit256Db
        val nextPct = (curPct + deltaPercent).coerceIn(0f, 1f)
        val vr = activeCapabilities?.volumeRange
        val isSoftware = hardwareVolumeMode == UsbHardwareVolumeMode.FIXED_0DB_SOFTWARE_VOL ||
            usingSoftwareVolumeFallback || vr == null || !vr.supported
        val minU = if (isSoftware) -60 * 256 else vr!!.minUnit256Db
        val maxU = if (isSoftware) 0 else vr!!.maxUnit256Db
        val resU = if (isSoftware) 128 else vr!!.resUnit256Db.coerceAtLeast(1)

        var targetUnits = UacDescriptorModel.percentToUnit256Db(nextPct, minU, maxU, resU)
        // 防止粗步进 DAC（如 >=3.5 dB/step）在 ±5% 步进时四舍五入吸附回原档位导致音量键完全调不动
        if (targetUnits == curUnits && deltaPercent != 0f) {
            val forced = if (deltaPercent > 0f) {
                (curUnits + resU).coerceAtMost(maxU)
            } else {
                (curUnits - resU).coerceAtLeast(minU)
            }
            targetUnits = UacDescriptorModel.snapToVolumeResolution(forced, minU, maxU, resU)
        }
        val muteReq = targetUnits <= minU && deltaPercent < 0f && nextPct <= 0.001f
        return applyVolumeUnitsAsync(handle, targetUnits, minU, maxU, isSoftware = isSoftware, muteRequested = muteReq)
    }

    private fun scheduleVolumeDrain() {
        if (!volumeDrainScheduled.compareAndSet(false, true)) return
        usbVolumeExecutor.execute {
            try {
                while (true) {
                    val packed = pendingVolumeCmd.getAndSet(NO_PENDING_VOLUME_CMD)
                    if (packed == NO_PENDING_VOLUME_CMD) break
                    val targetUnits = packed.toInt()
                    val shouldMute = (packed and (1L shl 32)) != 0L
                    synchronized(sessionLock) {
                        val handle = activeNativeHandle
                        val vr = activeCapabilities?.volumeRange
                        if (handle > 0L && vr != null && vr.supported && hardwareVolumeMode == UsbHardwareVolumeMode.AUTO_HARDWARE) {
                            if (vr.muteSupported) {
                                UsbDacNativeBridge.setHardwareMute(handle, shouldMute)
                            }
                            UsbDacNativeBridge.setHardwareVolume(handle, targetUnits)
                        }
                    }
                }
            } finally {
                volumeDrainScheduled.set(false)
                if (pendingVolumeCmd.get() != NO_PENDING_VOLUME_CMD) {
                    scheduleVolumeDrain()
                }
            }
        }
    }

    fun setHardwareVolumeNormalized(percent: Float): Boolean {
        if (hardwareVolumeMode == UsbHardwareVolumeMode.FIXED_0DB_LOCK) return false
        synchronized(sessionLock) {
            val handle = activeNativeHandle
            if (handle <= 0L) return false
            val clamped = percent.coerceIn(0f, 1f)
            val vr = activeCapabilities?.volumeRange
            if (hardwareVolumeMode == UsbHardwareVolumeMode.FIXED_0DB_SOFTWARE_VOL ||
                usingSoftwareVolumeFallback || vr == null || !vr.supported
            ) {
                val units = softwarePercentToUnit256Db(clamped)
                currentVolumeUnit256Db = units
                currentVolumePercent = UacDescriptorModel.unit256DbToPercent(units, -60 * 256, 0)
                lastNonFixedVolumePercent = currentVolumePercent
                usingSoftwareVolumeFallback = true
                UsbDacNativeBridge.setSoftwareGain(handle, unit256DbToLinearGain(units))
                publishSnapshotLocked()
                return true
            }
            val units = UacDescriptorModel.percentToUnit256Db(clamped, vr.minUnit256Db, vr.maxUnit256Db, vr.resUnit256Db)
            if (vr.muteSupported) {
                UsbDacNativeBridge.setHardwareMute(handle, clamped <= 0.001f)
            }
            val ret = UsbDacNativeBridge.setHardwareVolume(handle, units)
            if (ret == 0) {
                currentVolumeUnit256Db = units
                currentVolumePercent = UacDescriptorModel.unit256DbToPercent(units, vr.minUnit256Db, vr.maxUnit256Db)
                lastNonFixedVolumePercent = currentVolumePercent
                publishSnapshotLocked()
                return true
            }
            return false
        }
    }

    fun adjustHardwareVolumeByStep(deltaPercent: Float): Float? {
        if (!isAdjustableVolumeAvailable()) return null
        val next = (currentVolumePercent + deltaPercent).coerceIn(0f, 1f)
        return if (setHardwareVolumeNormalized(next)) currentVolumePercent else null
    }

    fun syncRuntimeTelemetry(isAsyncActive: Boolean, underrunCount: Long) {
        val handle = activeNativeHandle
        if (handle <= 0L) return
        val cur = snapshotRef.get()
        if (!cur.isHardwareClaimed) return
        val latestPct = currentVolumePercent
        val latestUnits = currentVolumeUnit256Db
        val latestSwFallback = usingSoftwareVolumeFallback
        if (cur.isAsyncFeedbackActive != isAsyncActive || cur.underrunCount != underrunCount) {
            var didUpdate = false
            val updated = snapshotRef.updateAndGet { prev ->
                if (!prev.isHardwareClaimed || activeNativeHandle != handle) {
                    prev
                } else if (prev.isAsyncFeedbackActive != isAsyncActive || prev.underrunCount != underrunCount) {
                    didUpdate = true
                    prev.copy(
                        hardwareVolumePercent = latestPct,
                        hardwareVolumeUnit256Db = latestUnits,
                        isUsingSoftwareVolumeFallback = latestSwFallback,
                        isAsyncFeedbackActive = isAsyncActive,
                        underrunCount = underrunCount
                    )
                } else {
                    prev
                }
            }
            if (didUpdate) {
                onSessionStateChanged?.invoke(updated)
            }
        }
    }

    fun onNativeDeviceFaulted(errorCode: Int) {
        // 严禁在 ExoPlayer 音频热线程同步阻塞等待 workerThread_.join()（最高 300ms+）；
        // 此处立即原子解绑句柄与通知上层暂停，底层 closeDevice/conn.close 交由 usbEventExecutor 异步安全回收。
        val handleToClose: Long
        val connToClose: UsbDeviceConnection?
        val devName: String
        synchronized(sessionLock) {
            handleToClose = activeNativeHandle
            if (handleToClose <= 0L) return
            connToClose = activeConnection
            devName = snapshotRef.get().detectedDeviceName
            detachSessionStateLocked(reason = "USB DAC 连接中断 ($errorCode)，已安全暂停并恢复系统路由")
        }
        onHardwareDetachedOrFaulted?.invoke(devName, true)
        usbEventExecutor.execute {
            runCatching { UsbDacNativeBridge.closeDevice(handleToClose) }
            runCatching { connToClose?.close() }
        }
    }

    private fun handleDeviceDetached(device: UsbDevice) {
        val wasActive: Boolean
        val devName: String
        synchronized(sessionLock) {
            val matchesActive = activeUsbDevice?.deviceId == device.deviceId ||
                snapshotRef.get().detectedDeviceId == device.deviceId
            if (!matchesActive) return
            wasActive = activeNativeHandle > 0L
            devName = resolveUsbDeviceDisplayName(device)
            closeSessionLocked(isDetached = true, reason = "$devName 已拔出")
        }
        onHardwareDetachedOrFaulted?.invoke(devName, wasActive)
    }

    fun closeSession(isDetached: Boolean = false) {
        synchronized(sessionLock) {
            closeSessionLocked(isDetached = isDetached)
        }
    }

    private fun detachSessionStateLocked(reason: String = "") {
        pendingVolumeCmd.set(NO_PENDING_VOLUME_CMD)
        activeNativeHandle = 0L
        activeConnection = null
        activeUsbDevice = null
        activeCapabilities = null
        activeStreamConfig = null
        pendingPermissionDeviceId = -1
        usingSoftwareVolumeFallback = false
        val snap = UsbHostSessionSnapshot(
            permissionState = UsbPermissionState.NOT_NEEDED,
            isHardwareClaimed = false,
            hardwareVolumeMode = hardwareVolumeMode,
            isUsingSoftwareVolumeFallback = false,
            lastErrorReason = reason
        )
        snapshotRef.set(snap)
        onSessionStateChanged?.invoke(snap)
    }

    private fun closeSessionLocked(isDetached: Boolean, reason: String = "") {
        val handle = activeNativeHandle
        val conn = activeConnection
        pendingVolumeCmd.set(NO_PENDING_VOLUME_CMD)
        activeNativeHandle = 0L
        activeConnection = null
        activeUsbDevice = null
        activeCapabilities = null
        activeStreamConfig = null
        pendingPermissionDeviceId = -1
        usingSoftwareVolumeFallback = false

        if (handle > 0L) {
            UsbDacNativeBridge.closeDevice(handle)
        }
        if (conn != null) {
            runCatching { conn.close() }
        }

        val snap = UsbHostSessionSnapshot(
            permissionState = UsbPermissionState.NOT_NEEDED,
            isHardwareClaimed = false,
            hardwareVolumeMode = hardwareVolumeMode,
            isUsingSoftwareVolumeFallback = false,
            lastErrorReason = reason
        )
        snapshotRef.set(snap)
        onSessionStateChanged?.invoke(snap)
    }

    private fun publishSnapshotLocked() {
        val dev = activeUsbDevice
        val caps = activeCapabilities
        val prev = snapshotRef.get()
        val snap = UsbHostSessionSnapshot(
            detectedDeviceId = dev?.deviceId ?: 0,
            detectedDeviceName = dev?.let { resolveUsbDeviceDisplayName(it) }.orEmpty(),
            vendorId = dev?.vendorId ?: 0,
            productId = dev?.productId ?: 0,
            permissionState = if (dev != null) UsbPermissionState.GRANTED else UsbPermissionState.NOT_NEEDED,
            isHardwareClaimed = activeNativeHandle > 0L,
            capabilities = caps,
            activeStreamConfig = activeStreamConfig,
            hardwareVolumePercent = currentVolumePercent,
            hardwareVolumeUnit256Db = currentVolumeUnit256Db,
            hardwareVolumeMode = hardwareVolumeMode,
            isUsingSoftwareVolumeFallback = usingSoftwareVolumeFallback,
            isAsyncFeedbackActive = activeStreamConfig?.isAsyncFeedback == true || prev.isAsyncFeedbackActive,
            underrunCount = prev.underrunCount,
            lastErrorReason = ""
        )
        snapshotRef.set(snap)
        onSessionStateChanged?.invoke(snap)
    }

    internal fun resetForTest() {
        synchronized(sessionLock) {
            pendingVolumeCmd.set(NO_PENDING_VOLUME_CMD)
            activeNativeHandle = 0L
            activeConnection = null
            activeUsbDevice = null
            activeCapabilities = null
            activeStreamConfig = null
            pendingPermissionDeviceId = -1
            hardwareVolumeMode = UsbHardwareVolumeMode.AUTO_HARDWARE
            usingSoftwareVolumeFallback = false
            currentVolumePercent = 0.5f
            currentVolumeUnit256Db = 0
            lastSinkDeckSlotId = -1
            lastSinkPlayRequested = false
            sinkConfigureAttempts.set(0)
            sinkNonZeroCalls.set(0L)
            lastConfigureSummary = "none"
            deniedDeviceIds.clear()
            circuitBrokenDeviceIds.clear()
            unsupportedRatesByDeviceId.clear()
            snapshotRef.set(UsbHostSessionSnapshot())
        }
    }
}
