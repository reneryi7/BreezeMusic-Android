package com.concept.music.service.usb

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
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
    val isAsyncFeedbackActive: Boolean = false,
    val underrunCount: Long = 0L,
    val lastErrorReason: String = ""
)

/**
 * Android USB Host 权限授权、外设探测、原生引擎托管与防炸耳硬件音量会话管理器（兼容 Android 8–17 / API 26–37）：
 * - 车机独立版 (`IS_CAR_FLAVOR`) 零操作物理隔离；
 * - 未开启开关或处于 `SYSTEM_DIRECT_ONLY` 时零原生库加载、零权限打扰；
 * - 打开设备时协同 Android `UsbDeviceConnection.claimInterface(intf, true)` + `setInterface(alt)` 激活高通/Android xHCI 周期带宽；
 * - 音频流配置失败时立刻关闭会话并经 C++ `USBDEVFS_CONNECT` 归还内核 `snd-usb-audio` 驱动，杜绝独占假活与无声死锁。
 */
object UsbHostExclusiveSession {
    const val ACTION_USB_PERMISSION = "com.concept.music.action.USB_DAC_PERMISSION"

    private val sessionLock = Any()
    private val permissionReqSeq = AtomicInteger(4100)
    private val deniedDeviceIds: MutableSet<Int> = Collections.newSetFromMap(ConcurrentHashMap())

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
    private const val NO_PENDING_VOLUME_UNITS = Int.MIN_VALUE
    private val pendingVolumeUnits = AtomicInteger(NO_PENDING_VOLUME_UNITS)
    @Volatile
    private var pendingVolumeMute: Boolean = false
    private val volumeDrainScheduled = AtomicBoolean(false)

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
    private var activeParsedModel: UacParsedDescriptorModel? = null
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

    // Kotlin 侧轻量诊断探针（仅按需读取，0 后台线程）
    @Volatile
    private var lastSinkDeckSlotId: Int = -1
    @Volatile
    private var lastSinkPlayRequested: Boolean = false
    private val sinkConfigureAttempts = AtomicInteger(0)
    private val sinkNonZeroCalls = AtomicLong(0L)
    @Volatile
    private var lastAndroidSetInterfaceSummary: String = "none"

    @Volatile
    private var _snapshot: UsbHostSessionSnapshot = UsbHostSessionSnapshot()
    val snapshot: UsbHostSessionSnapshot get() = _snapshot

    @Volatile
    var onSessionStateChanged: ((UsbHostSessionSnapshot) -> Unit)? = null

    @Volatile
    var onHardwareDetachedOrFaulted: ((deviceName: String, wasActive: Boolean) -> Unit)? = null

    @Volatile
    var onStreamConfigureFailedFallback: ((reason: String) -> Unit)? = null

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
            when (action) {
                ACTION_USB_PERMISSION -> {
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
                    }
                    onSessionStateChanged?.invoke(_snapshot)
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
            val filter = IntentFilter().apply {
                addAction(ACTION_USB_PERMISSION)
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
                _snapshot = _snapshot.copy(hardwareVolumeMode = mode)
                onSessionStateChanged?.invoke(_snapshot)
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
                UsbDacNativeBridge.setSoftwareGain(handle, 1.0f)
                if (vr != null && vr.supported) {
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
                }
            }
            UsbHardwareVolumeMode.FIXED_0DB_SOFTWARE_VOL -> {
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
                val safePct = lastNonFixedVolumePercent.coerceIn(0.12f, 0.65f)
                val swUnits = softwarePercentToUnit256Db(safePct)
                currentVolumePercent = safePct
                currentVolumeUnit256Db = swUnits
                UsbDacNativeBridge.setSoftwareGain(handle, unit256DbToLinearGain(swUnits))
            }
            UsbHardwareVolumeMode.FIXED_0DB_LOCK -> {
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
        return list.firstOrNull { isUsbAudioOutputCapableDevice(it) }
    }

    internal fun isUsbAudioOutputCapableDevice(device: UsbDevice): Boolean {
        var hasAudioControl = false
        var hasAudioStreamOut = false
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            if (intf.interfaceClass != UsbConstants.USB_CLASS_AUDIO) continue
            if (intf.interfaceSubclass == 1) {
                hasAudioControl = true
            } else if (intf.interfaceSubclass == 2) {
                for (e in 0 until intf.endpointCount) {
                    val ep = intf.getEndpoint(e)
                    val isIso = (ep.type == UsbConstants.USB_ENDPOINT_XFER_ISOC)
                    val isOut = (ep.direction == UsbConstants.USB_DIR_OUT)
                    if (isIso && isOut) {
                        hasAudioStreamOut = true
                        break
                    }
                }
            }
        }
        return hasAudioStreamOut || (hasAudioControl && device.interfaceCount >= 2)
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
        if (BuildConfig.IS_CAR_FLAVOR) return _snapshot
        val ctx = context.applicationContext
        registerLifecycle(ctx)

        if (device == null) {
            closeSession(isDetached = false)
            return _snapshot
        }

        val usbMgr = runCatching {
            ctx.getSystemService(Context.USB_SERVICE) as? UsbManager
        }.getOrNull() ?: return _snapshot

        synchronized(sessionLock) {
            if (activeNativeHandle > 0L && activeUsbDevice?.deviceId == device.deviceId) {
                return _snapshot
            }
            if (activeNativeHandle > 0L) {
                closeSessionLocked(isDetached = false)
            }

            val devName = resolveUsbDeviceDisplayName(device)
            if (usbMgr.hasPermission(device)) {
                deniedDeviceIds.remove(device.deviceId)
                pendingPermissionDeviceId = -1
                openAndClaimLocked(ctx, usbMgr, device)
                return _snapshot
            }

            if (!userInitiated && device.deviceId in deniedDeviceIds) {
                _snapshot = UsbHostSessionSnapshot(
                    detectedDeviceId = device.deviceId,
                    detectedDeviceName = devName,
                    vendorId = device.vendorId,
                    productId = device.productId,
                    permissionState = UsbPermissionState.DENIED,
                    isHardwareClaimed = false,
                    hardwareVolumeMode = hardwareVolumeMode,
                    lastErrorReason = "已取消 USB 硬件直管授权，点击「授权访问 DAC」可重新启用独占"
                )
                onSessionStateChanged?.invoke(_snapshot)
                return _snapshot
            }

            if (requestPermissionIfMissing) {
                if (userInitiated) {
                    deniedDeviceIds.remove(device.deviceId)
                }
                if (pendingPermissionDeviceId != device.deviceId || userInitiated) {
                    pendingPermissionDeviceId = device.deviceId
                    val permIntent = Intent(ACTION_USB_PERMISSION).setPackage(ctx.packageName)
                    val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                    } else {
                        PendingIntent.FLAG_UPDATE_CURRENT
                    }
                    val pi = PendingIntent.getBroadcast(ctx, permissionReqSeq.incrementAndGet(), permIntent, flags)
                    runCatching { usbMgr.requestPermission(device, pi) }
                }
                _snapshot = UsbHostSessionSnapshot(
                    detectedDeviceId = device.deviceId,
                    detectedDeviceName = devName,
                    vendorId = device.vendorId,
                    productId = device.productId,
                    permissionState = UsbPermissionState.WAITING_PERMISSION,
                    isHardwareClaimed = false,
                    hardwareVolumeMode = hardwareVolumeMode,
                    lastErrorReason = "等待您在系统弹窗中允许访问 $devName 以启用真·硬件独占"
                )
                onSessionStateChanged?.invoke(_snapshot)
                return _snapshot
            }

            _snapshot = UsbHostSessionSnapshot(
                detectedDeviceId = device.deviceId,
                detectedDeviceName = devName,
                vendorId = device.vendorId,
                productId = device.productId,
                permissionState = UsbPermissionState.WAITING_PERMISSION,
                isHardwareClaimed = false,
                hardwareVolumeMode = hardwareVolumeMode
            )
            onSessionStateChanged?.invoke(_snapshot)
            return _snapshot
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
                _snapshot = UsbHostSessionSnapshot(
                    detectedDeviceId = target.deviceId,
                    detectedDeviceName = resolveUsbDeviceDisplayName(target),
                    vendorId = target.vendorId,
                    productId = target.productId,
                    permissionState = UsbPermissionState.DENIED,
                    isHardwareClaimed = false,
                    hardwareVolumeMode = hardwareVolumeMode,
                    lastErrorReason = "您拒绝了 USB 硬件访问权限，已回退为系统音频直连"
                )
                onSessionStateChanged?.invoke(_snapshot)
            }
        }
    }

    private fun claimAndroidAudioInterfacesLocked(conn: UsbDeviceConnection, device: UsbDevice) {
        val claimedIds = HashSet<Int>()
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            if (intf.interfaceClass != UsbConstants.USB_CLASS_AUDIO) continue
            if (claimedIds.add(intf.id)) {
                runCatching { conn.claimInterface(intf, true) }
            }
        }
    }

    private fun findAndroidUsbInterface(device: UsbDevice, interfaceNum: Int, altSetting: Int): UsbInterface? {
        for (i in 0 until device.interfaceCount) {
            val intf = device.getInterface(i)
            if (intf.id == interfaceNum && intf.alternateSetting == altSetting) {
                return intf
            }
        }
        return null
    }

    private fun openAndClaimLocked(ctx: Context, usbMgr: UsbManager, device: UsbDevice) {
        val devName = resolveUsbDeviceDisplayName(device)
        if (!UsbDacNativeBridge.ensureLoaded()) {
            _snapshot = UsbHostSessionSnapshot(
                detectedDeviceId = device.deviceId,
                detectedDeviceName = devName,
                vendorId = device.vendorId,
                productId = device.productId,
                permissionState = UsbPermissionState.GRANTED,
                isHardwareClaimed = false,
                hardwareVolumeMode = hardwareVolumeMode,
                lastErrorReason = "当前构建环境未载入原生 USB 驱动库，已自动回退为系统音频直连"
            )
            onSessionStateChanged?.invoke(_snapshot)
            return
        }

        val conn = runCatching { usbMgr.openDevice(device) }.getOrNull()
        val fd = conn?.fileDescriptor ?: -1
        val rawDesc = conn?.rawDescriptors
        if (conn == null || fd < 0 || rawDesc == null || rawDesc.size < 9) {
            runCatching { conn?.close() }
            _snapshot = UsbHostSessionSnapshot(
                detectedDeviceId = device.deviceId,
                detectedDeviceName = devName,
                vendorId = device.vendorId,
                productId = device.productId,
                permissionState = UsbPermissionState.GRANTED,
                isHardwareClaimed = false,
                hardwareVolumeMode = hardwareVolumeMode,
                lastErrorReason = "打开 USB 设备描述符失败，已自动回退为系统音频直连"
            )
            onSessionStateChanged?.invoke(_snapshot)
            return
        }

        // 先通过 Android 框架同步剥离并 claim 全部 Audio 接口，协助高通/Android xHCI 驱动同步状态
        claimAndroidAudioInterfacesLocked(conn, device)

        val handle = UsbDacNativeBridge.openDevice(
            fd = fd,
            rawDescriptors = rawDesc,
            isHighSpeedHint = -1,
            vendorId = device.vendorId,
            productId = device.productId
        )
        if (handle <= 0L) {
            runCatching { conn.close() }
            _snapshot = UsbHostSessionSnapshot(
                detectedDeviceId = device.deviceId,
                detectedDeviceName = devName,
                vendorId = device.vendorId,
                productId = device.productId,
                permissionState = UsbPermissionState.GRANTED,
                isHardwareClaimed = false,
                hardwareVolumeMode = hardwareVolumeMode,
                lastErrorReason = "未能识别标准 UAC1/UAC2 PCM 音频接口 (code=$handle)，已回退系统直连"
            )
            onSessionStateChanged?.invoke(_snapshot)
            return
        }

        val caps = UsbDacNativeBridge.getCapabilities(handle)
        activeConnection = conn
        activeUsbDevice = device
        activeNativeHandle = handle
        activeCapabilities = caps
        activeParsedModel = runCatching { UacDescriptorModel.parseRawDescriptors(rawDesc) }.getOrNull()
        activeStreamConfig = null
        sinkConfigureAttempts.set(0)
        sinkNonZeroCalls.set(0L)
        lastAndroidSetInterfaceSummary = "claimed"

        val vr = caps?.volumeRange
        val sysFraction = readSystemMediaVolumeFraction(ctx)
        lastNonFixedVolumePercent = sysFraction.coerceIn(0.15f, 0.85f)

        when (hardwareVolumeMode) {
            UsbHardwareVolumeMode.AUTO_HARDWARE -> {
                UsbDacNativeBridge.setSoftwareGain(handle, 1.0f)
                if (vr != null && vr.supported) {
                    val safeUnits = UacDescriptorModel.computeSafeInitialHardwareVolumeUnit256Db(
                        systemVolumeFraction = sysFraction,
                        minUnit256Db = vr.minUnit256Db,
                        maxUnit256Db = vr.maxUnit256Db,
                        resUnit256Db = vr.resUnit256Db,
                        fixedFullScale = false
                    )
                    UsbDacNativeBridge.setHardwareMute(handle, false)
                    UsbDacNativeBridge.setHardwareVolume(handle, safeUnits)
                    currentVolumeUnit256Db = safeUnits
                    currentVolumePercent = UacDescriptorModel.unit256DbToPercent(safeUnits, vr.minUnit256Db, vr.maxUnit256Db)
                    lastNonFixedVolumePercent = currentVolumePercent
                } else {
                    currentVolumeUnit256Db = 0
                    currentVolumePercent = 1f
                }
            }
            UsbHardwareVolumeMode.FIXED_0DB_SOFTWARE_VOL,
            UsbHardwareVolumeMode.FIXED_0DB_LOCK -> {
                applyVolumeModeToActiveHandleLocked(handle, vr, hardwareVolumeMode)
            }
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

            // 协同 Android UsbDeviceConnection.setInterface(alt)：在部分高通/Android xHCI 内核上可确保周期带宽表正确注册
            val dev = activeUsbDevice
            val conn = activeConnection
            val parsed = activeParsedModel
            val caps = activeCapabilities
            if (dev != null && conn != null && parsed != null && parsed.isValid) {
                val candAlt = UacDescriptorModel.selectBestAltSetting(
                    device = parsed,
                    sampleRateHz = sampleRateHz,
                    nativeEncoding = nativeEnc,
                    inputChannels = channels,
                    isHighSpeed = caps?.isHighSpeed ?: (parsed.uacVersion == 2)
                )
                if (candAlt != null) {
                    val usbIntf = findAndroidUsbInterface(dev, candAlt.interfaceNum, candAlt.altSetting)
                    if (usbIntf != null) {
                        val setOk = runCatching { conn.setInterface(usbIntf) }.getOrDefault(false)
                        lastAndroidSetInterfaceSummary = "intf=${candAlt.interfaceNum}:alt=${candAlt.altSetting}(ok=$setOk)"
                    }
                }
            }

            val res = UsbDacNativeBridge.configureStream(handle, sampleRateHz, nativeEnc, channels)
            if (res.isSuccess) {
                activeStreamConfig = res
                publishSnapshotLocked()
            }
            return res
        }
    }

    /**
     * 当 `UsbRoutingAudioSink.configure()` 遇到硬件切钟或首包 URB 提交失败时，
     * 立即释放原生句柄并通过 `USBDEVFS_CONNECT` 归还内核 `snd-usb-audio` 驱动，
     * 防止出现“驱动被剥离但 ExoPlayer 落回已死 AudioTrack 彻底无声”的僵死状态。
     */
    fun onStreamConfigureFailed(statusCode: Int, sampleRateHz: Int) {
        val reason = "USB 硬件切流失败 (rate=${sampleRateHz}Hz, code=$statusCode)，已立即归还系统音频驱动确保出声"
        synchronized(sessionLock) {
            if (activeNativeHandle <= 0L) return
            closeSessionLocked(isDetached = false, reason = reason)
        }
        onStreamConfigureFailedFallback?.invoke(reason)
    }

    fun recordSinkTelemetry(deckSlotId: Int, playRequested: Boolean, nonZeroBuffer: Boolean) {
        lastSinkDeckSlotId = deckSlotId
        lastSinkPlayRequested = playRequested
        if (nonZeroBuffer) {
            sinkNonZeroCalls.incrementAndGet()
        }
    }

    fun buildDiagnosticsReport(): String {
        val snap = _snapshot
        val handle = activeNativeHandle
        val nativeDiag = if (handle > 0L) UsbDacNativeBridge.getDiagnosticsString(handle) else ""
        return buildString {
            appendLine("=== BreezeMusic USB DAC Diagnostics ===")
            appendLine("Device: ${snap.detectedDeviceName.ifBlank { "none" }} (${String.format(Locale.US, "%04X:%04X", snap.vendorId, snap.productId)})")
            appendLine("Session: claimed=${snap.isHardwareClaimed} perm=${snap.permissionState} volMode=${snap.hardwareVolumeMode}")
            appendLine("AndroidSetInterface: $lastAndroidSetInterfaceSummary")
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

    fun isAdjustableVolumeAvailable(): Boolean {
        val handle = activeNativeHandle
        if (handle <= 0L) return false
        return when (hardwareVolumeMode) {
            UsbHardwareVolumeMode.FIXED_0DB_LOCK -> false
            UsbHardwareVolumeMode.FIXED_0DB_SOFTWARE_VOL -> true
            UsbHardwareVolumeMode.AUTO_HARDWARE -> activeCapabilities?.volumeRange?.supported == true
        }
    }

    /**
     * 120Hz UI / 实体音量键专用的无阻塞最新值合并（Coalescing）音量调节：
     * - 兼容 `AUTO_HARDWARE`（走 DAC Feature Unit）与 `FIXED_0DB_SOFTWARE_VOL`（走 64-bit 原生软件衰减）。
     */
    fun setHardwareVolumeNormalizedAsync(percent: Float): Pair<Float, String>? {
        val handle = activeNativeHandle
        if (handle <= 0L) return null
        val clamped = percent.coerceIn(0f, 1f)

        if (hardwareVolumeMode == UsbHardwareVolumeMode.FIXED_0DB_LOCK) return null
        if (hardwareVolumeMode == UsbHardwareVolumeMode.FIXED_0DB_SOFTWARE_VOL) {
            val units = softwarePercentToUnit256Db(clamped)
            val snappedPct = UacDescriptorModel.unit256DbToPercent(units, -60 * 256, 0)
            val dbLabel = UacDescriptorModel.formatUnit256DbLabel(units)
            currentVolumeUnit256Db = units
            currentVolumePercent = snappedPct
            lastNonFixedVolumePercent = snappedPct
            UsbDacNativeBridge.setSoftwareGain(handle, unit256DbToLinearGain(units))
            return snappedPct to dbLabel
        }

        val vr = activeCapabilities?.volumeRange ?: return null
        if (!vr.supported) return null

        val units = UacDescriptorModel.percentToUnit256Db(clamped, vr.minUnit256Db, vr.maxUnit256Db, vr.resUnit256Db)
        val snappedPercent = UacDescriptorModel.unit256DbToPercent(units, vr.minUnit256Db, vr.maxUnit256Db)
        val dbLabel = UacDescriptorModel.formatUnit256DbLabel(units)

        currentVolumeUnit256Db = units
        currentVolumePercent = snappedPercent
        lastNonFixedVolumePercent = snappedPercent
        pendingVolumeMute = clamped <= 0.001f
        pendingVolumeUnits.set(units)
        scheduleVolumeDrain()
        return snappedPercent to dbLabel
    }

    fun adjustHardwareVolumeByStepAsync(deltaPercent: Float): Pair<Float, String>? {
        if (!isAdjustableVolumeAvailable()) return null
        val next = (currentVolumePercent + deltaPercent).coerceIn(0f, 1f)
        return setHardwareVolumeNormalizedAsync(next)
    }

    private fun scheduleVolumeDrain() {
        if (!volumeDrainScheduled.compareAndSet(false, true)) return
        usbVolumeExecutor.execute {
            try {
                while (true) {
                    val targetUnits = pendingVolumeUnits.getAndSet(NO_PENDING_VOLUME_UNITS)
                    if (targetUnits == NO_PENDING_VOLUME_UNITS) break
                    val shouldMute = pendingVolumeMute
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
                if (pendingVolumeUnits.get() != NO_PENDING_VOLUME_UNITS) {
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
            if (hardwareVolumeMode == UsbHardwareVolumeMode.FIXED_0DB_SOFTWARE_VOL) {
                val units = softwarePercentToUnit256Db(clamped)
                currentVolumeUnit256Db = units
                currentVolumePercent = UacDescriptorModel.unit256DbToPercent(units, -60 * 256, 0)
                lastNonFixedVolumePercent = currentVolumePercent
                UsbDacNativeBridge.setSoftwareGain(handle, unit256DbToLinearGain(units))
                publishSnapshotLocked()
                return true
            }
            val vr = activeCapabilities?.volumeRange ?: return false
            if (!vr.supported) return false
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
        val cur = _snapshot
        if (cur.isAsyncFeedbackActive != isAsyncActive || cur.underrunCount != underrunCount) {
            _snapshot = cur.copy(
                isAsyncFeedbackActive = isAsyncActive,
                underrunCount = underrunCount
            )
            onSessionStateChanged?.invoke(_snapshot)
        }
    }

    fun onNativeDeviceFaulted(errorCode: Int) {
        val wasActive: Boolean
        val devName: String
        synchronized(sessionLock) {
            wasActive = activeNativeHandle > 0L
            devName = _snapshot.detectedDeviceName
            if (!wasActive) return
            closeSessionLocked(isDetached = true, reason = "USB DAC 连接中断 ($errorCode)，已安全暂停并恢复系统路由")
        }
        onHardwareDetachedOrFaulted?.invoke(devName, wasActive)
    }

    private fun handleDeviceDetached(device: UsbDevice) {
        val wasActive: Boolean
        val devName: String
        synchronized(sessionLock) {
            val matchesActive = activeUsbDevice?.deviceId == device.deviceId ||
                _snapshot.detectedDeviceId == device.deviceId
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

    private fun closeSessionLocked(isDetached: Boolean, reason: String = "") {
        val handle = activeNativeHandle
        val conn = activeConnection
        pendingVolumeUnits.set(NO_PENDING_VOLUME_UNITS)
        activeNativeHandle = 0L
        activeConnection = null
        activeUsbDevice = null
        activeCapabilities = null
        activeParsedModel = null
        activeStreamConfig = null
        pendingPermissionDeviceId = -1

        if (handle > 0L) {
            UsbDacNativeBridge.closeDevice(handle)
        }
        if (conn != null) {
            runCatching { conn.close() }
        }

        _snapshot = UsbHostSessionSnapshot(
            permissionState = UsbPermissionState.NOT_NEEDED,
            isHardwareClaimed = false,
            hardwareVolumeMode = hardwareVolumeMode,
            lastErrorReason = reason
        )
        onSessionStateChanged?.invoke(_snapshot)
    }

    private fun publishSnapshotLocked() {
        val dev = activeUsbDevice
        val caps = activeCapabilities
        _snapshot = UsbHostSessionSnapshot(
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
            isAsyncFeedbackActive = activeStreamConfig?.isAsyncFeedback == true || _snapshot.isAsyncFeedbackActive,
            underrunCount = _snapshot.underrunCount,
            lastErrorReason = ""
        )
        onSessionStateChanged?.invoke(_snapshot)
    }

    internal fun resetForTest() {
        synchronized(sessionLock) {
            pendingVolumeUnits.set(NO_PENDING_VOLUME_UNITS)
            activeNativeHandle = 0L
            activeConnection = null
            activeUsbDevice = null
            activeCapabilities = null
            activeParsedModel = null
            activeStreamConfig = null
            pendingPermissionDeviceId = -1
            hardwareVolumeMode = UsbHardwareVolumeMode.AUTO_HARDWARE
            currentVolumePercent = 0.5f
            currentVolumeUnit256Db = 0
            lastSinkDeckSlotId = -1
            lastSinkPlayRequested = false
            sinkConfigureAttempts.set(0)
            sinkNonZeroCalls.set(0L)
            lastAndroidSetInterfaceSummary = "none"
            deniedDeviceIds.clear()
            _snapshot = UsbHostSessionSnapshot()
        }
    }
}
