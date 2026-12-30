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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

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
    val isAsyncFeedbackActive: Boolean = false,
    val underrunCount: Long = 0L,
    val lastErrorReason: String = ""
)

/**
 * Android USB Host 权限授权、外设探测、原生引擎托管与防炸耳硬件音量会话管理器（兼容 Android 8–17 / API 26–37）：
 * - 车机独立版 (`IS_CAR_FLAVOR`) 零操作物理隔离；
 * - 未开启开关或处于 `SYSTEM_DIRECT_ONLY` 时零原生库加载、零权限打扰；
 * - 开启硬件独占且接入 USB DAC 时，使用 Android 14–17 显式包名 + `FLAG_MUTABLE` `PendingIntent` 拉起系统 USB 独占授权框；
 * - 退出独占时通过 C++ `USBDEVFS_CONNECT` 秒级归还内核 `snd-usb-audio` 驱动，无需重新拔插小尾巴。
 */
object UsbHostExclusiveSession {
    const val ACTION_USB_PERMISSION = "com.concept.music.action.USB_DAC_PERMISSION"

    private val sessionLock = Any()
    private val permissionReqSeq = AtomicInteger(4100)
    private val deniedDeviceIds: MutableSet<Int> = Collections.newSetFromMap(ConcurrentHashMap())

    // 惰性后台单线程执行器：常规未接入 USB DAC 时零线程创建、零内存占用；
    // 收到系统 USB 广播（权限回调/热拔出）或拖动硬件音量滑块时，彻底避免在主线程阻塞执行 USBDEVFS_CONTROL / thread.join()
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
    private var fixedFullScaleEnabled: Boolean = false

    @Volatile
    private var _snapshot: UsbHostSessionSnapshot = UsbHostSessionSnapshot()
    val snapshot: UsbHostSessionSnapshot get() = _snapshot

    @Volatile
    var onSessionStateChanged: ((UsbHostSessionSnapshot) -> Unit)? = null

    @Volatile
    var onHardwareDetachedOrFaulted: ((deviceName: String, wasActive: Boolean) -> Unit)? = null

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

    fun setFixedFullScalePreference(enabled: Boolean) {
        fixedFullScaleEnabled = enabled
        synchronized(sessionLock) {
            val handle = activeNativeHandle
            val vr = activeCapabilities?.volumeRange
            if (handle > 0L && vr != null && vr.supported) {
                val targetUnits = if (enabled) {
                    UacDescriptorModel.snapToVolumeResolution(
                        0.coerceIn(vr.minUnit256Db, vr.maxUnit256Db),
                        vr.minUnit256Db,
                        vr.maxUnit256Db,
                        vr.resUnit256Db
                    )
                } else {
                    // 退出满幅锁定后安全回落至先前的合理音量（且不超过 -12 dB 防误伤）
                    UacDescriptorModel.computeSafeInitialHardwareVolumeUnit256Db(
                        systemVolumeFraction = lastNonFixedVolumePercent.coerceIn(0.15f, 0.85f),
                        minUnit256Db = vr.minUnit256Db,
                        maxUnit256Db = vr.maxUnit256Db,
                        resUnit256Db = vr.resUnit256Db,
                        fixedFullScale = false
                    )
                }
                if (UsbDacNativeBridge.setHardwareVolume(handle, targetUnits) == 0) {
                    currentVolumeUnit256Db = targetUnits
                    currentVolumePercent = UacDescriptorModel.unit256DbToPercent(targetUnits, vr.minUnit256Db, vr.maxUnit256Db)
                    publishSnapshotLocked()
                }
            }
        }
    }

    fun isFixedFullScaleEnabled(): Boolean = fixedFullScaleEnabled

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

    /**
     * 尝试激活或刷新用户态 USB 硬件独占会话：
     * - 未接入 USB DAC 时关闭已有会话并更新快照；
     * - 已获授权时直接打开并接管 DAC；
     * - 未授权时按 `userInitiated` 门控拉起系统 USB Host 权限授权弹窗。
     */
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
            // 若已接管同一台设备且健康，直接返回当前快照
            if (activeNativeHandle > 0L && activeUsbDevice?.deviceId == device.deviceId) {
                return _snapshot
            }
            // 若更换了另一台 DAC，先安全归还旧设备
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

            // 未获 USB Host 权限
            if (!userInitiated && device.deviceId in deniedDeviceIds) {
                _snapshot = UsbHostSessionSnapshot(
                    detectedDeviceId = device.deviceId,
                    detectedDeviceName = devName,
                    vendorId = device.vendorId,
                    productId = device.productId,
                    permissionState = UsbPermissionState.DENIED,
                    isHardwareClaimed = false,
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
                isHardwareClaimed = false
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
                    lastErrorReason = "您拒绝了 USB 硬件访问权限，已回退为系统音频直连"
                )
                onSessionStateChanged?.invoke(_snapshot)
            }
        }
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
                lastErrorReason = "打开 USB 设备描述符失败，已自动回退为系统音频直连"
            )
            onSessionStateChanged?.invoke(_snapshot)
            return
        }

        val handle = UsbDacNativeBridge.openDevice(fd, rawDesc, -1)
        if (handle <= 0L) {
            runCatching { conn.close() }
            _snapshot = UsbHostSessionSnapshot(
                detectedDeviceId = device.deviceId,
                detectedDeviceName = devName,
                vendorId = device.vendorId,
                productId = device.productId,
                permissionState = UsbPermissionState.GRANTED,
                isHardwareClaimed = false,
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
        activeStreamConfig = null

        // 防炸耳安全初始硬件音量映射：在开启任何音频流之前即压低至安全音量上限
        val vr = caps?.volumeRange
        if (vr != null && vr.supported) {
            val sysFraction = readSystemMediaVolumeFraction(ctx)
            val safeUnits = UacDescriptorModel.computeSafeInitialHardwareVolumeUnit256Db(
                systemVolumeFraction = sysFraction,
                minUnit256Db = vr.minUnit256Db,
                maxUnit256Db = vr.maxUnit256Db,
                resUnit256Db = vr.resUnit256Db,
                fixedFullScale = fixedFullScaleEnabled
            )
            UsbDacNativeBridge.setHardwareMute(handle, false)
            UsbDacNativeBridge.setHardwareVolume(handle, safeUnits)
            currentVolumeUnit256Db = safeUnits
            currentVolumePercent = UacDescriptorModel.unit256DbToPercent(safeUnits, vr.minUnit256Db, vr.maxUnit256Db)
            if (!fixedFullScaleEnabled) {
                lastNonFixedVolumePercent = currentVolumePercent
            }
        } else {
            currentVolumeUnit256Db = 0
            currentVolumePercent = 1f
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
            val nativeEnc = UsbDacNativeBridge.mapMedia3EncodingToNative(media3Encoding)
            val res = UsbDacNativeBridge.configureStream(handle, sampleRateHz, nativeEnc, channels)
            if (res.isSuccess) {
                activeStreamConfig = res
                publishSnapshotLocked()
            }
            return res
        }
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

    /**
     * 120Hz UI / 实体音量键专用的无阻塞最新值合并（Coalescing）硬件音量调节：
     * - 主线程仅执行纯内存 dB 映射与量化（0 锁、0 ioctl），立即返回最新 `(percent, dbLabel)` 保证滑块满帧跟手；
     * - 后台单线程循环消费最新目标值并下发 `USBDEVFS_CONTROL`，连续拖动时自动丢弃中间过期值，彻底杜绝主线程卡顿与 ANR。
     */
    fun setHardwareVolumeNormalizedAsync(percent: Float): Pair<Float, String>? {
        if (fixedFullScaleEnabled) return null
        val handle = activeNativeHandle
        val vr = activeCapabilities?.volumeRange ?: return null
        if (handle <= 0L || !vr.supported) return null

        val clamped = percent.coerceIn(0f, 1f)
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
        if (!isSessionOpenAndReady() || fixedFullScaleEnabled) return null
        val vr = activeCapabilities?.volumeRange ?: return null
        if (!vr.supported) return null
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
                        if (handle > 0L && vr != null && vr.supported && !fixedFullScaleEnabled) {
                            if (vr.muteSupported) {
                                UsbDacNativeBridge.setHardwareMute(handle, shouldMute)
                            }
                            UsbDacNativeBridge.setHardwareVolume(handle, targetUnits)
                        }
                    }
                }
            } finally {
                volumeDrainScheduled.set(false)
                // 防竞态：若在退出瞬间刚好又有新值写入，补一次派发确保终态落盘
                if (pendingVolumeUnits.get() != NO_PENDING_VOLUME_UNITS) {
                    scheduleVolumeDrain()
                }
            }
        }
    }

    fun setHardwareVolumeNormalized(percent: Float): Boolean {
        if (fixedFullScaleEnabled) return false
        synchronized(sessionLock) {
            val handle = activeNativeHandle
            val vr = activeCapabilities?.volumeRange ?: return false
            if (handle <= 0L || !vr.supported) return false
            val clamped = percent.coerceIn(0f, 1f)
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
        if (!isSessionOpenAndReady() || fixedFullScaleEnabled) return null
        val vr = activeCapabilities?.volumeRange ?: return null
        if (!vr.supported) return null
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
            activeStreamConfig = null
            pendingPermissionDeviceId = -1
            fixedFullScaleEnabled = false
            currentVolumePercent = 0.5f
            currentVolumeUnit256Db = 0
            deniedDeviceIds.clear()
            _snapshot = UsbHostSessionSnapshot()
        }
    }
}
