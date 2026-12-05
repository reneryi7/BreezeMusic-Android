package com.concept.music.service

import android.annotation.SuppressLint
import android.app.UiModeManager
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import com.concept.music.BuildConfig
import com.concept.music.data.kugou.KugouSigner
import com.google.gson.JsonParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * 手机端车载互联、蓝牙四分类自动识别与上下车状态快照自愈协调中心：
 * 1. 严格限制在 `phone` 构建变体生效（`tablet` 变体全程静默旁路，`car` 变体保持独立座舱直连）；
 * 2. 结合精确硬件类别码（仅 AUDIO_VIDEO_CAR_AUDIO / TYPE_BUS）、LE Audio 音频路由类型与多维词库自动区分
 *    耳机 / 音箱 / 手表 / 车机 / 未知普通外设；
 * 3. 明确耳机/音箱/手表与未知杂牌蓝牙默认安全走常规蓝牙外设（零弹窗打扰）；明确车机、车联投屏或用户手动标记车机自动生效；
 * 4. 上车原子落盘日常音效与音频焦点快照，下车或进程重启冷启动自动无感还原。
 */
object CarSessionManager {
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    const val CAR_LYRIC_OFFSET_MIN_MS = -5_000L
    const val CAR_LYRIC_OFFSET_MAX_MS = 5_000L

    private const val PREFS_NAME = "concept_car_interconnect_prefs"
    private const val KEY_FEATURE_ENABLED = "car_feature_enabled"
    private const val KEY_CABIN_MODE = "car_cabin_acoustic_mode"
    private const val KEY_SMART_DUCK_ENABLED = "car_smart_nav_duck_enabled"
    private const val KEY_NAV_DUCK_GAIN = "car_nav_duck_target_gain"
    private const val KEY_SPECTRAL_DUCK_ENABLED = "car_nav_spectral_duck_enabled"
    private const val KEY_BT_LYRIC_ENABLED = "car_bt_lyric_enabled"
    private const val KEY_INTERLUDE_STYLE = "car_lyric_interlude_style"
    private const val KEY_CAR_LYRIC_OFFSET_MS = "car_lyric_offset_ms"
    private const val KEY_AUTO_PLAY_CAR = "car_auto_play_on_connect"
    private const val KEY_STEERING_ZERO_LATENCY = "car_steering_zero_latency"
    private const val KEY_KNOWN_DEVICES_JSON = "car_known_devices_json"
    private const val KEY_PENDING_SNAPSHOT_JSON = "car_pending_everyday_snapshot_json"

    internal var isTabletFlavorOverrideForTest: Boolean? = null
    internal var isCarFlavorOverrideForTest: Boolean? = null

    fun isStandaloneCarFlavor(): Boolean {
        return isCarFlavorOverrideForTest ?: BuildConfig.IS_CAR_FLAVOR
    }

    fun isPhoneCarFeatureSupported(): Boolean {
        val isTablet = isTabletFlavorOverrideForTest ?: BuildConfig.IS_TABLET_FLAVOR
        return !isTablet
    }

    private var prefs: SharedPreferences? = null
    @Volatile
    private var isInitialized: Boolean = false
    private val activeProjectionCounts = LinkedHashMap<String, Int>()
    private val temporarilyDismissedBluetoothKeys = LinkedHashSet<String>()
    private var temporarilyDismissedProjection: Boolean = false
    private var pendingSnapshotCache: PreCarEverydaySnapshot? = null

    @Volatile
    private var isUiModeCar: Boolean = false

    var onCarModeChangedCallback: ((isActive: Boolean) -> Unit)? = null
    var onApplyAudioFocusModeCallback: ((AudioFocusMode) -> Unit)? = null
    var onTriggerCarAutoPlayCallback: ((Context) -> Unit)? = null

    private val _state = MutableStateFlow(CarInterconnectState())
    val state: StateFlow<CarInterconnectState> = _state.asStateFlow()

    fun classifyBluetoothDevice(
        displayName: String,
        isHardwareCarAudioClass: Boolean = false,
        bluetoothDeviceClass: Int? = null,
        audioDeviceType: Int? = null
    ): BluetoothDeviceClassificationResult =
        classifyBluetoothDeviceImpl(displayName, isHardwareCarAudioClass, bluetoothDeviceClass, audioDeviceType)

    fun isSuspectedCarDevice(displayName: String, isHardwareCarAudioClass: Boolean = false): Pair<Boolean, String> =
        isSuspectedCarDeviceImpl(displayName, isHardwareCarAudioClass)

    fun isSinkEffectiveCar(
        sink: ConnectedBluetoothAudioSink,
        knownDevices: List<CarBluetoothDeviceRecord> = _state.value.knownDevices
    ): Boolean {
        val matchedRecord = knownDevices.firstOrNull { matchesDeviceRecord(it, sink) }
        return when (matchedRecord?.classification) {
            CarDeviceClassification.CONFIRMED_CAR -> true
            CarDeviceClassification.IGNORED_NON_CAR -> false
            null -> sink.detectedCategory == BluetoothDeviceCategory.CAR_HEAD_UNIT
        }
    }

    fun normalizeDeviceKey(macAddress: String?, displayName: String): String =
        normalizeDeviceKeyImpl(macAddress, displayName)

    private fun resolveEverydayFocusModeFallback(): AudioFocusMode {
        val rawName = pendingSnapshotCache?.audioFocusModeName?.trim().orEmpty()
        if (rawName.isNotBlank()) {
            runCatching { AudioFocusMode.valueOf(rawName) }.getOrNull()?.let { return it }
        }
        return AudioFocusMode.EXCLUSIVE
    }

    fun initAsync(context: Context, onReady: (() -> Unit)? = null) {
        val appCtx = context.applicationContext ?: context
        ioScope.launch {
            runCatching { init(appCtx) }
            onReady?.invoke()
        }
    }

    fun init(context: Context) {
        if (!isPhoneCarFeatureSupported()) {
            _state.value = CarInterconnectState(featureEnabled = false, isCarModeActive = false)
            AudioEffectManager.clearCarCabinOverlay()
            return
        }
        val appCtx = context.applicationContext ?: context
        // 在无 CarSessionManager 外层锁的前提下预热 AudioEffectManager，避免与 PlaybackService/Application 形成交叉锁争抢
        AudioEffectManager.init(appCtx)
        val firstInit = synchronized(this) {
            if (prefs == null) {
                prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            }
            if (isStandaloneCarFlavor()) {
                if (!isInitialized) {
                    isInitialized = true
                    loadPersistedSettings()
                }
                activateStandaloneCarSessionInternal()
                return
            }
            if (isInitialized) {
                false
            } else {
                isInitialized = true
                loadPersistedSettings()
                true
            }
        }
        // 将系统 UiMode / AudioManager / Bluetooth Binder 扫描保持在同步锁外部执行
        if (firstInit) {
            detectSystemCarUiMode(appCtx)
            reevaluateActiveConnections(appCtx, isInitialBoot = true)
        } else {
            reevaluateActiveConnections(appCtx, newlyAddedBluetooth = false, isInitialBoot = false)
        }
    }

    internal fun resetForTest() {
        prefs = null
        isInitialized = false
        isTabletFlavorOverrideForTest = null
        isCarFlavorOverrideForTest = null
        synchronized(activeProjectionCounts) {
            activeProjectionCounts.clear()
        }
        temporarilyDismissedBluetoothKeys.clear()
        temporarilyDismissedProjection = false
        pendingSnapshotCache = null
        isUiModeCar = false
        onCarModeChangedCallback = null
        onApplyAudioFocusModeCallback = null
        onTriggerCarAutoPlayCallback = null
        _state.value = CarInterconnectState()
        AudioEffectManager.clearCarCabinOverlay()
        PlaybackService.updateSteeringWheelZeroLatency(false)
    }

    internal fun initWithSharedPreferencesForTest(testPrefs: SharedPreferences) {
        prefs = testPrefs
        isInitialized = true
        synchronized(activeProjectionCounts) {
            activeProjectionCounts.clear()
        }
        temporarilyDismissedBluetoothKeys.clear()
        temporarilyDismissedProjection = false
        pendingSnapshotCache = null
        isUiModeCar = false
        _state.value = CarInterconnectState()
        loadPersistedSettings()
        if (!isPhoneCarFeatureSupported()) {
            _state.value = _state.value.copy(featureEnabled = false, isCarModeActive = false)
            AudioEffectManager.clearCarCabinOverlay()
        } else if (isStandaloneCarFlavor()) {
            activateStandaloneCarSessionInternal()
        } else {
            // 冷启动自愈校验：若未连接任何车机但存在遗留快照，立即回滚日常音效与焦点
            restoreEverydaySnapshotIfPending()
        }
    }

    private fun activateStandaloneCarSessionInternal() {
        val wasActive = _state.value.isCarModeActive
        _state.update {
            it.copy(
                featureEnabled = true,
                isCarModeActive = true,
                activeConnectionSource = CarConnectionSource.STANDALONE_CAR_UNIT,
                activeCarDeviceName = "智能座舱原生直连",
                pendingPromptCandidate = null
            )
        }
        syncActiveCarParametersToAudioEngine()
        if (!wasActive) {
            onCarModeChangedCallback?.invoke(true)
        }
    }

    private fun loadPersistedSettings() {
        val p = prefs ?: return
        val standaloneCar = isStandaloneCarFlavor()
        val enabled = if (standaloneCar) true else p.getBoolean(KEY_FEATURE_ENABLED, true)
        val cabinMode = runCatching {
            CarCabinAcousticMode.valueOf(
                p.getString(KEY_CABIN_MODE, CarCabinAcousticMode.DRIVER_SWEET_SPOT.name)
                    ?: CarCabinAcousticMode.DRIVER_SWEET_SPOT.name
            )
        }.getOrDefault(CarCabinAcousticMode.DRIVER_SWEET_SPOT)
        val smartDuck = p.getBoolean(KEY_SMART_DUCK_ENABLED, true)
        val duckGain = p.getFloat(KEY_NAV_DUCK_GAIN, 0.28f).coerceIn(0.15f, 0.50f)
        val spectralDuck = p.getBoolean(KEY_SPECTRAL_DUCK_ENABLED, true)
        // 车机独立包运行在本机，仪表盘/系统原生卡片歌词推送默认关闭（设置可选）；手机端蓝牙 AVRCP 歌词默认开启
        val btLyric = p.getBoolean(KEY_BT_LYRIC_ENABLED, !standaloneCar)
        val interludeStyle = runCatching {
            CarInterludeStyle.valueOf(
                p.getString(KEY_INTERLUDE_STYLE, CarInterludeStyle.BREATHING_NOTES.name)
                    ?: CarInterludeStyle.BREATHING_NOTES.name
            )
        }.getOrDefault(CarInterludeStyle.BREATHING_NOTES)
        val defaultOffset = if (standaloneCar) 0L else -250L
        val lyricOffset = p.getLong(KEY_CAR_LYRIC_OFFSET_MS, defaultOffset)
            .coerceIn(CAR_LYRIC_OFFSET_MIN_MS, CAR_LYRIC_OFFSET_MAX_MS)
        val autoPlayCar = p.getBoolean(KEY_AUTO_PLAY_CAR, standaloneCar)
        val zeroLatency = p.getBoolean(KEY_STEERING_ZERO_LATENCY, true)

        val knownJson = p.getString(KEY_KNOWN_DEVICES_JSON, null)
        val knownList: List<CarBluetoothDeviceRecord> = if (!knownJson.isNullOrBlank()) {
            runCatching {
                val root = JsonParser.parseString(knownJson)
                if (!root.isJsonArray) return@runCatching emptyList()
                root.asJsonArray.mapNotNull { el ->
                    if (!el.isJsonObject) return@mapNotNull null
                    val obj = el.asJsonObject
                    if (!obj.has("deviceKey") || !obj.has("classification")) return@mapNotNull null
                    val parsed = runCatching {
                        KugouSigner.gson.fromJson(obj, CarBluetoothDeviceRecord::class.java)
                    }.getOrNull()
                    sanitizeKnownDeviceRecord(parsed)
                }
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        val pendingRaw = p.getString(KEY_PENDING_SNAPSHOT_JSON, null)
        pendingSnapshotCache = parseValidEverydaySnapshot(pendingRaw)

        _state.update { cur ->
            cur.copy(
                featureEnabled = enabled && isPhoneCarFeatureSupported(),
                cabinAcousticMode = cabinMode,
                smartNavDuckingEnabled = smartDuck,
                navDuckingTargetGain = duckGain,
                navSpectralDuckingEnabled = spectralDuck,
                carBluetoothLyricEnabled = btLyric,
                carInterludeStyle = interludeStyle,
                carLyricOffsetMs = lyricOffset,
                autoPlayOnCarConnect = autoPlayCar,
                steeringWheelZeroLatencyEnabled = zeroLatency,
                knownDevices = knownList
            )
        }
    }

    private fun saveKnownDevices(list: List<CarBluetoothDeviceRecord>) {
        val p = prefs ?: return
        runCatching {
            p.edit().putString(KEY_KNOWN_DEVICES_JSON, KugouSigner.gson.toJson(list)).apply()
        }
    }

    private fun detectSystemCarUiMode(context: Context) {
        val uiModeMgr = runCatching {
            context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        }.getOrNull()
        isUiModeCar = uiModeMgr?.currentModeType == Configuration.UI_MODE_TYPE_CAR
    }

    fun onProjectionControllerConnected(context: Context?, packageName: String) {
        if (!isPhoneCarFeatureSupported()) return
        val cleanPkg = packageName.trim()
        if (cleanPkg.isBlank()) return
        synchronized(activeProjectionCounts) {
            val prev = activeProjectionCounts[cleanPkg] ?: 0
            activeProjectionCounts[cleanPkg] = prev + 1
            if (prev == 0) {
                temporarilyDismissedProjection = false
            }
        }
        evaluateAndApplyCarSession(context, newlyAddedBluetooth = false, isInitialBoot = false)
    }

    fun onProjectionControllerDisconnected(context: Context?, packageName: String) {
        if (!isPhoneCarFeatureSupported()) return
        val cleanPkg = packageName.trim()
        if (cleanPkg.isBlank()) return
        synchronized(activeProjectionCounts) {
            val prev = activeProjectionCounts[cleanPkg] ?: 0
            if (prev <= 1) {
                activeProjectionCounts.remove(cleanPkg)
            } else {
                activeProjectionCounts[cleanPkg] = prev - 1
            }
        }
        evaluateAndApplyCarSession(context, newlyAddedBluetooth = false, isInitialBoot = false)
    }

    fun onBluetoothCarPermissionDisabled(context: Context?) {
        _state.update { it.copy(pairedBluetoothDevices = emptyList(), pendingPromptCandidate = null) }
        if (context != null) {
            reevaluateActiveConnections(context)
        } else {
            evaluateAndApplyCarSession(null, newlyAddedBluetooth = false, isInitialBoot = false)
        }
    }

    fun reevaluateActiveConnections(
        context: Context,
        newlyAddedBluetooth: Boolean = false,
        isInitialBoot: Boolean = false
    ) {
        if (!isPhoneCarFeatureSupported()) return
        detectSystemCarUiMode(context)
        val sinks = enumerateConnectedBluetoothAudioSinks(context)
        _state.update { it.copy(currentBluetoothSinks = sinks) }
        evaluateAndApplyCarSession(context, newlyAddedBluetooth = newlyAddedBluetooth, isInitialBoot = isInitialBoot)
    }

    /**
     * 供单元测试或 AudioDeviceCallback 直接注入当前连接的蓝牙音频输出设备列表
     */
    internal fun onBluetoothSinksUpdated(
        context: Context?,
        sinks: List<ConnectedBluetoothAudioSink>,
        newlyAddedBluetooth: Boolean,
        isInitialBoot: Boolean = false
    ) {
        if (!isPhoneCarFeatureSupported()) return
        _state.update { it.copy(currentBluetoothSinks = sinks) }
        evaluateAndApplyCarSession(context, newlyAddedBluetooth = newlyAddedBluetooth, isInitialBoot = isInitialBoot)
    }

    @SuppressLint("MissingPermission")
    fun enumerateConnectedBluetoothAudioSinks(context: Context): List<ConnectedBluetoothAudioSink> {
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.AUDIO_HARDWARE)) {
            return emptyList()
        }
        val am = runCatching { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }.getOrNull()
            ?: return emptyList()
        val rawOutputs = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull()
            ?: return emptyList()

        val canUseBtApi = AppPermissionManager.isPermissionEnabled(AppPermissionType.BLUETOOTH_CAR_INTERCONNECT) &&
            AppPermissionManager.hasBluetoothConnectSystemPermission(context)

        val bondedByName = HashMap<String, BluetoothDevice>()
        val bondedByMac = HashMap<String, BluetoothDevice>()
        if (canUseBtApi) {
            runCatching {
                val btMgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                btMgr?.adapter?.bondedDevices?.forEach { dev ->
                    val addr = runCatching { dev.address }.getOrNull().orEmpty()
                    val name = runCatching { dev.name }.getOrNull().orEmpty()
                    if (addr.isNotBlank()) bondedByMac[addr.uppercase(Locale.ROOT)] = dev
                    if (name.isNotBlank()) bondedByName[name.trim().lowercase(Locale.ROOT)] = dev
                }
            }
        }

        val result = LinkedHashMap<String, ConnectedBluetoothAudioSink>()
        for (dev in rawOutputs) {
            if (!dev.isSink) continue
            val isBtType = PlaybackService.isBluetoothAudioDeviceType(dev.type) ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && dev.type == AudioDeviceInfo.TYPE_BUS)
            if (!isBtType) continue

            val rawProdName = runCatching { dev.productName?.toString()?.trim() }.getOrNull().orEmpty()
            val rawAddress = if (canUseBtApi && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                runCatching { dev.address.trim() }.getOrNull().orEmpty()
            } else {
                ""
            }
            val matchedBtDev = if (canUseBtApi) {
                bondedByMac[rawAddress.uppercase(Locale.ROOT)]
                    ?: bondedByName[rawProdName.lowercase(Locale.ROOT)]
            } else null

            val resolvedName = runCatching {
                if (canUseBtApi) matchedBtDev?.name?.trim()?.takeIf { it.isNotBlank() } else null
            }.getOrNull() ?: rawProdName.ifBlank { "蓝牙音频设备" }

            val resolvedMac = runCatching {
                if (canUseBtApi) matchedBtDev?.address?.trim().orEmpty() else ""
            }.getOrNull().orEmpty().ifBlank { rawAddress }

            val devCls: Int? = if (canUseBtApi && matchedBtDev != null) {
                runCatching { matchedBtDev.bluetoothClass?.deviceClass }.getOrNull()
            } else {
                null
            }

            // 修复高危误判：硬件码仅采信精确的 AUDIO_VIDEO_CAR_AUDIO 或车机音频总线 TYPE_BUS，彻底移除 AUDIO_VIDEO_HANDSFREE
            val isCarClass = devCls == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && dev.type == AudioDeviceInfo.TYPE_BUS)

            val classified = classifyBluetoothDevice(
                displayName = resolvedName,
                isHardwareCarAudioClass = isCarClass,
                bluetoothDeviceClass = devCls,
                audioDeviceType = dev.type
            )
            val key = normalizeDeviceKey(resolvedMac, resolvedName)
            result[key] = ConnectedBluetoothAudioSink(
                deviceKey = key,
                displayName = resolvedName,
                macAddress = resolvedMac,
                isHardwareCarAudioClass = isCarClass,
                bluetoothDeviceClass = devCls,
                audioDeviceType = dev.type,
                detectedCategory = classified.category,
                detectedReason = classified.reason
            )
        }
        return result.values.toList()
    }

    @SuppressLint("MissingPermission")
    fun refreshPairedBluetoothDevices(context: Context): Boolean {
        if (!isPhoneCarFeatureSupported()) return false
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.BLUETOOTH_CAR_INTERCONNECT)) return false
        if (!AppPermissionManager.hasBluetoothConnectSystemPermission(context)) return false

        val list = runCatching {
            val btMgr = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val bonded = btMgr?.adapter?.bondedDevices.orEmpty()
            bonded.mapNotNull { dev ->
                val name = runCatching { dev.name?.trim() }.getOrNull().orEmpty()
                val mac = runCatching { dev.address?.trim() }.getOrNull().orEmpty()
                if (name.isBlank() && mac.isBlank()) return@mapNotNull null
                val majorCls = runCatching { dev.bluetoothClass?.majorDeviceClass }.getOrNull()
                // 过滤掉纯键鼠/手机/打印机等非音视频与非穿戴外设，保留音频/车载/手表穿戴及未分类蓝牙外设
                if (majorCls != null &&
                    majorCls != BluetoothClass.Device.Major.AUDIO_VIDEO &&
                    majorCls != BluetoothClass.Device.Major.WEARABLE &&
                    majorCls != BluetoothClass.Device.Major.UNCATEGORIZED &&
                    majorCls != BluetoothClass.Device.Major.MISC
                ) {
                    return@mapNotNull null
                }
                val devCls = runCatching { dev.bluetoothClass?.deviceClass }.getOrNull()
                // 严格仅采信精确 AUDIO_VIDEO_CAR_AUDIO，彻底移除 AUDIO_VIDEO_HANDSFREE 误判
                val isCarCls = devCls == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO
                val display = name.ifBlank { mac }
                val classified = classifyBluetoothDevice(
                    displayName = display,
                    isHardwareCarAudioClass = isCarCls,
                    bluetoothDeviceClass = devCls,
                    audioDeviceType = null
                )
                ConnectedBluetoothAudioSink(
                    deviceKey = normalizeDeviceKey(mac, display),
                    displayName = display,
                    macAddress = mac,
                    isHardwareCarAudioClass = isCarCls,
                    bluetoothDeviceClass = devCls,
                    audioDeviceType = null,
                    detectedCategory = classified.category,
                    detectedReason = classified.reason
                )
            }.sortedWith(
                compareByDescending<ConnectedBluetoothAudioSink> {
                    it.detectedCategory == BluetoothDeviceCategory.CAR_HEAD_UNIT
                }.thenByDescending { it.isHardwareCarAudioClass }
                    .thenBy { it.displayName.lowercase(Locale.ROOT) }
            )
        }.getOrDefault(emptyList())

        _state.update { it.copy(pairedBluetoothDevices = list) }
        return true
    }

    @Synchronized
    private fun evaluateAndApplyCarSession(
        context: Context?,
        newlyAddedBluetooth: Boolean,
        isInitialBoot: Boolean
    ) {
        if (isStandaloneCarFlavor()) {
            activateStandaloneCarSessionInternal()
            return
        }
        val cur = _state.value
        val wasActive = cur.isCarModeActive

        if (!isPhoneCarFeatureSupported() || !cur.featureEnabled) {
            deactivateCarSessionInternal(clearManualPreview = true)
            return
        }

        val projectionPkg = synchronized(activeProjectionCounts) {
            activeProjectionCounts.entries.firstOrNull { it.value > 0 }?.key
        }
        // 清理已断开连接设备的临时退出标记，确保下次重新上车连接时自动恢复感知
        if (temporarilyDismissedBluetoothKeys.isNotEmpty()) {
            val activeKeysAndNames = buildSet {
                cur.currentBluetoothSinks.forEach { s ->
                    add(s.deviceKey)
                    cur.knownDevices.filter { matchesDeviceRecord(it, s) }.forEach { add(it.deviceKey) }
                }
            }
            temporarilyDismissedBluetoothKeys.retainAll(activeKeysAndNames)
        }
        if (projectionPkg == null && !isUiModeCar) {
            temporarilyDismissedProjection = false
        }

        val activeCarSink = if (AppPermissionManager.isPermissionEnabled(AppPermissionType.BLUETOOTH_CAR_INTERCONNECT)) {
            // 优先匹配已手动认证为车机的设备；其次自动响应明确识别为 CAR_HEAD_UNIT 且未被手动标记为普通外设的设备
            val manuallyConfirmed = cur.currentBluetoothSinks.firstOrNull { sink ->
                val matchedRecord = cur.knownDevices.firstOrNull { rec ->
                    rec.classification == CarDeviceClassification.CONFIRMED_CAR && matchesDeviceRecord(rec, sink)
                }
                matchedRecord != null &&
                    sink.deviceKey !in temporarilyDismissedBluetoothKeys &&
                    matchedRecord.deviceKey !in temporarilyDismissedBluetoothKeys
            }
            manuallyConfirmed ?: cur.currentBluetoothSinks.firstOrNull { sink ->
                val matchedRecord = cur.knownDevices.firstOrNull { rec -> matchesDeviceRecord(rec, sink) }
                matchedRecord == null &&
                    sink.detectedCategory == BluetoothDeviceCategory.CAR_HEAD_UNIT &&
                    sink.deviceKey !in temporarilyDismissedBluetoothKeys
            }
        } else null

        val effectiveProjectionPkg = if (temporarilyDismissedProjection) null else projectionPkg
        val effectiveUiModeCar = isUiModeCar && !temporarilyDismissedProjection

        // 全面取消未知蓝牙与首次连接弹窗打扰：耳机/音箱/手表/未知外设静默按常规外设运行，可在设置页随时一键改标
        val nextPrompt: PendingCarPromptCandidate? = null

        val (targetSource, targetDeviceName) = when {
            activeCarSink != null -> CarConnectionSource.CONFIRMED_BLUETOOTH to activeCarSink.displayName
            effectiveProjectionPkg != null -> CarConnectionSource.PROJECTION_HOST to resolveFriendlyHostName(effectiveProjectionPkg)
            effectiveUiModeCar -> CarConnectionSource.PROJECTION_HOST to "车载系统投屏"
            cur.manualPreviewActive -> CarConnectionSource.MANUAL_PREVIEW to "车载声学预览"
            else -> CarConnectionSource.NONE to ""
        }

        if (targetSource != CarConnectionSource.NONE) {
            activateCarSessionInternal(
                source = targetSource,
                deviceName = targetDeviceName,
                pendingPrompt = null
            )
            if (!wasActive && !isInitialBoot && newlyAddedBluetooth &&
                targetSource == CarConnectionSource.CONFIRMED_BLUETOOTH &&
                _state.value.autoPlayOnCarConnect &&
                context != null
            ) {
                onTriggerCarAutoPlayCallback?.invoke(context)
            }
        } else {
            deactivateCarSessionInternal(clearManualPreview = false, nextPrompt = nextPrompt)
        }
    }

    private fun resolveFriendlyHostName(pkg: String): String = when {
        pkg.contains("gearhead") -> "Android Auto"
        pkg.contains("hicar") -> "华为 HiCar"
        pkg.contains("miui.carlink") -> "小米 CarWith"
        pkg.contains("iccoa") -> "ICCOA Carlink"
        pkg.contains("ocar") -> "OPPO Car+"
        pkg.contains("vivo") -> "vivo Jovi InCar"
        pkg.contains("carlife") -> "百度 CarLife"
        pkg.contains("flymelink") -> "Flyme Auto"
        else -> "车联中控"
    }

    private fun activateCarSessionInternal(
        source: CarConnectionSource,
        deviceName: String,
        pendingPrompt: PendingCarPromptCandidate?
    ) {
        val wasActive = _state.value.isCarModeActive
        captureEverydaySnapshotIfNeeded()

        _state.update {
            it.copy(
                isCarModeActive = true,
                activeConnectionSource = source,
                activeCarDeviceName = deviceName,
                pendingPromptCandidate = pendingPrompt
            )
        }

        syncActiveCarParametersToAudioEngine()
        if (!wasActive) {
            onCarModeChangedCallback?.invoke(true)
        }
    }

    private fun deactivateCarSessionInternal(
        clearManualPreview: Boolean,
        nextPrompt: PendingCarPromptCandidate? = null
    ) {
        val wasActive = _state.value.isCarModeActive
        AudioEffectManager.clearCarCabinOverlay()
        PlaybackService.updateSteeringWheelZeroLatency(false)
        restoreEverydaySnapshotIfPending()

        _state.update {
            it.copy(
                isCarModeActive = false,
                activeConnectionSource = CarConnectionSource.NONE,
                activeCarDeviceName = "",
                manualPreviewActive = if (clearManualPreview) false else it.manualPreviewActive,
                pendingPromptCandidate = nextPrompt
            )
        }
        if (wasActive) {
            onCarModeChangedCallback?.invoke(false)
        }
    }

    private fun syncActiveCarParametersToAudioEngine() {
        val cur = _state.value
        if (!cur.isCarModeActive) {
            AudioEffectManager.clearCarCabinOverlay()
            PlaybackService.updateSteeringWheelZeroLatency(false)
            return
        }
        AudioEffectManager.applyCarCabinOverlay(
            CarCabinDspOverlay(
                active = cur.cabinAcousticMode != CarCabinAcousticMode.DIRECT_BYPASS,
                mode = cur.cabinAcousticMode,
                leftChannelItdDelayMs = cur.cabinAcousticMode.leftItdDelayMs,
                rightDistanceTrimDb = cur.cabinAcousticMode.rightDistanceTrimDb,
                stageLiftDb = cur.cabinAcousticMode.stageLiftDb,
                roadNoiseSubBoostDb = cur.cabinAcousticMode.roadNoiseSubBoostDb,
                doorAntiBoomCutDb = cur.cabinAcousticMode.doorAntiBoomCutDb,
                stereoWidthBoost = cur.cabinAcousticMode.stereoWidthBoost
            )
        )
        // 车载模式下自动启用跨曲目响度均衡（避免行车途中不同音源音量忽大忽小）；切至「原车音响直通」时还原上车前响度开关
        if (cur.cabinAcousticMode != CarCabinAcousticMode.DIRECT_BYPASS) {
            AudioEffectManager.setVolumeNormalizationTransientForCar(true)
        } else {
            val originalVolNorm = pendingSnapshotCache?.volumeNormalization
                ?: AudioEffectManager.state.value.volumeNormalizationEnabled
            AudioEffectManager.setVolumeNormalizationTransientForCar(originalVolNorm)
        }
        if (cur.smartNavDuckingEnabled) {
            onApplyAudioFocusModeCallback?.invoke(AudioFocusMode.DUCK)
                ?: PlaybackService.updateAudioFocusMode(AudioFocusMode.DUCK)
        }
        PlaybackService.updateSteeringWheelZeroLatency(cur.steeringWheelZeroLatencyEnabled)
    }

    private fun captureEverydaySnapshotIfNeeded() {
        val p = prefs ?: return
        val existingRaw = p.getString(KEY_PENDING_SNAPSHOT_JSON, null)
        if (!existingRaw.isNullOrBlank()) {
            // 已有未归还的日常快照（例如车载途中切换了另一个蓝牙或重启恢复），绝不覆盖原始日常快照；若是旧版损坏快照则允许用当前有效状态覆写
            val existingValid = parseValidEverydaySnapshot(existingRaw)
            if (existingValid != null) {
                if (pendingSnapshotCache == null) {
                    pendingSnapshotCache = existingValid
                }
                return
            }
        }
        val dsp = AudioEffectManager.state.value
        val snapshot = PreCarEverydaySnapshot(
            effectEnabled = dsp.isEnabled,
            presetName = dsp.currentPreset.name,
            bassBoost = dsp.bassBoostStrength,
            bassPunch = dsp.bassPunchStrength,
            bassCutoffHz = dsp.bassCutoffHz,
            virt = dsp.virtualizerStrength,
            depth = dsp.soundstageDepthStrength,
            crossfeed = dsp.crossfeedStrength,
            clarity = dsp.vocalClarityStrength,
            deEsser = dsp.deEsserStrength,
            air = dsp.trebleAirStrength,
            warmth = dsp.analogWarmthStrength,
            transientAttack = dsp.transientAttackStrength,
            rotSpeed = dsp.surroundRotationSpeed,
            loudness = dsp.loudnessGainMb,
            preampDb = dsp.preampGainDb,
            channelBalance = dsp.channelBalance,
            antiClip = dsp.antiClippingEnabled,
            eqLoudness = dsp.equalLoudnessCompensation,
            volumeNormalization = dsp.volumeNormalizationEnabled,
            reverbName = dsp.reverbMode.name,
            reverbWet = dsp.reverbWetMix,
            reverbPreDelay = dsp.reverbPreDelayMs,
            reverbDamp = dsp.reverbDamping,
            bandLevels = dsp.bandLevels,
            tenBandLevels = dsp.tenBandLevels,
            tenBandQFactors = dsp.tenBandQFactors,
            tenBandCenterHz = dsp.tenBandCenterHz,
            tenBandFilterTypeNames = dsp.tenBandFilterTypes.map { it.name },
            highPassCutoffHz = dsp.highPassCutoffHz,
            lowPassCutoffHz = dsp.lowPassCutoffHz,
            audioFocusModeName = PlaybackService.currentAudioFocusMode.name
        )
        pendingSnapshotCache = snapshot
        runCatching {
            p.edit().putString(KEY_PENDING_SNAPSHOT_JSON, KugouSigner.gson.toJson(snapshot)).apply()
        }
    }

    private fun restoreEverydaySnapshotIfPending() {
        val p = prefs ?: return
        val rawJson = p.getString(KEY_PENDING_SNAPSHOT_JSON, null)
        if (rawJson.isNullOrBlank()) {
            pendingSnapshotCache = null
            return
        }
        val snapshot = parseValidEverydaySnapshot(rawJson)
        runCatching {
            p.edit().remove(KEY_PENDING_SNAPSHOT_JSON).apply()
        }
        pendingSnapshotCache = null
        if (snapshot != null) {
            runCatching {
                AudioEffectManager.restoreFromEverydaySnapshot(snapshot)
            }
            val restoredFocus = runCatching {
                AudioFocusMode.valueOf((snapshot.audioFocusModeName as String?).orEmpty())
            }.getOrDefault(AudioFocusMode.EXCLUSIVE)
            runCatching {
                onApplyAudioFocusModeCallback?.invoke(restoredFocus)
                    ?: PlaybackService.updateAudioFocusMode(restoredFocus)
            }
        }
    }

    // -------------------------------------------------------------------------
    // 用户交互与设置修改接口
    // -------------------------------------------------------------------------

    fun confirmPendingPromptAsCar(context: Context?) {
        val cand = _state.value.pendingPromptCandidate ?: return
        setDeviceClassification(
            context = context,
            deviceKey = cand.deviceKey,
            displayName = cand.displayName,
            macAddress = cand.macAddress,
            classification = CarDeviceClassification.CONFIRMED_CAR
        )
    }

    fun dismissPendingPromptAsNonCar(context: Context?) {
        val cand = _state.value.pendingPromptCandidate ?: return
        setDeviceClassification(
            context = context,
            deviceKey = cand.deviceKey,
            displayName = cand.displayName,
            macAddress = cand.macAddress,
            classification = CarDeviceClassification.IGNORED_NON_CAR
        )
    }

    fun setDeviceClassification(
        context: Context?,
        deviceKey: String,
        displayName: String,
        macAddress: String = "",
        classification: CarDeviceClassification,
        triggerAutoPlayIfEligible: Boolean = false
    ) {
        val normalizedKey = deviceKey.ifBlank { normalizeDeviceKey(macAddress, displayName) }
        if (classification == CarDeviceClassification.CONFIRMED_CAR) {
            temporarilyDismissedBluetoothKeys.remove(normalizedKey)
            _state.value.currentBluetoothSinks
                .filter { it.deviceKey == normalizedKey || (macAddress.isNotBlank() && it.macAddress.equals(macAddress, ignoreCase = true)) }
                .forEach { temporarilyDismissedBluetoothKeys.remove(it.deviceKey) }
        }
        val newRecord = CarBluetoothDeviceRecord(
            deviceKey = normalizedKey,
            displayName = displayName.trim().ifBlank { "车载蓝牙设备" },
            macAddress = macAddress.trim(),
            classification = classification,
            updatedAtMs = System.currentTimeMillis()
        )
        val updatedList = buildList {
            add(newRecord)
            _state.value.knownDevices.forEach { existing ->
                val sameKey = existing.deviceKey == normalizedKey ||
                    (macAddress.isNotBlank() && existing.macAddress.equals(macAddress, ignoreCase = true))
                if (!sameKey) add(existing)
            }
        }
        _state.update { it.copy(knownDevices = updatedList, pendingPromptCandidate = null) }
        saveKnownDevices(updatedList)
        evaluateAndApplyCarSession(
            context = context,
            newlyAddedBluetooth = triggerAutoPlayIfEligible && classification == CarDeviceClassification.CONFIRMED_CAR,
            isInitialBoot = false
        )
    }

    fun removeKnownDevice(context: Context?, deviceKey: String) {
        temporarilyDismissedBluetoothKeys.remove(deviceKey)
        val updated = _state.value.knownDevices.filterNot { it.deviceKey == deviceKey }
        _state.update { it.copy(knownDevices = updated) }
        saveKnownDevices(updated)
        evaluateAndApplyCarSession(context, newlyAddedBluetooth = false, isInitialBoot = false)
    }

    fun setFeatureEnabled(context: Context?, enabled: Boolean) {
        if (!isPhoneCarFeatureSupported()) return
        if (enabled) {
            temporarilyDismissedBluetoothKeys.clear()
            temporarilyDismissedProjection = false
        }
        prefs?.edit()?.putBoolean(KEY_FEATURE_ENABLED, enabled)?.apply()
        _state.update { it.copy(featureEnabled = enabled) }
        evaluateAndApplyCarSession(context, newlyAddedBluetooth = false, isInitialBoot = false)
    }

    fun setManualPreviewActive(context: Context?, active: Boolean) {
        if (!isPhoneCarFeatureSupported()) return
        _state.update { it.copy(manualPreviewActive = active) }
        evaluateAndApplyCarSession(context, newlyAddedBluetooth = false, isInitialBoot = false)
    }

    /**
     * 临时退出本次车载会话并立即还原手机日常音效与音频焦点：
     * - 手动预览：关闭预览；
     * - 已认证车机蓝牙：仅记录本次连接会话临时跳过，绝不篡改或移除「我的车机」白名单，断开重连后自动恢复感知；
     * - 车联投屏 / 系统车机模式：标记本次投屏会话临时退出，断开投屏重连后自动恢复。
     */
    @Synchronized
    fun disconnectCurrentCarSessionTemporarily(context: Context?) {
        val cur = _state.value
        if (cur.manualPreviewActive) {
            _state.update { it.copy(manualPreviewActive = false) }
        }
        cur.currentBluetoothSinks.forEach { sink ->
            val matchedRecord = cur.knownDevices.firstOrNull { rec -> matchesDeviceRecord(rec, sink) }
            val isManualCar = matchedRecord?.classification == CarDeviceClassification.CONFIRMED_CAR
            val isAutoCar = matchedRecord == null && sink.detectedCategory == BluetoothDeviceCategory.CAR_HEAD_UNIT
            if (isManualCar || isAutoCar) {
                temporarilyDismissedBluetoothKeys.add(sink.deviceKey)
                if (matchedRecord != null) {
                    temporarilyDismissedBluetoothKeys.add(matchedRecord.deviceKey)
                }
            }
        }
        val hasActiveProjection = synchronized(activeProjectionCounts) {
            activeProjectionCounts.values.any { it > 0 }
        }
        if (hasActiveProjection || isUiModeCar) {
            temporarilyDismissedProjection = true
        }
        evaluateAndApplyCarSession(context, newlyAddedBluetooth = false, isInitialBoot = false)
    }

    fun setCabinAcousticMode(mode: CarCabinAcousticMode) {
        prefs?.edit()?.putString(KEY_CABIN_MODE, mode.name)?.apply()
        _state.update { it.copy(cabinAcousticMode = mode) }
        if (_state.value.isCarModeActive) {
            syncActiveCarParametersToAudioEngine()
        }
    }

    fun setSmartNavDuckingEnabled(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_SMART_DUCK_ENABLED, enabled)?.apply()
        _state.update { it.copy(smartNavDuckingEnabled = enabled) }
        if (_state.value.isCarModeActive) {
            if (enabled) {
                onApplyAudioFocusModeCallback?.invoke(AudioFocusMode.DUCK)
                    ?: PlaybackService.updateAudioFocusMode(AudioFocusMode.DUCK)
            } else {
                val restoredFocus = resolveEverydayFocusModeFallback()
                onApplyAudioFocusModeCallback?.invoke(restoredFocus)
                    ?: PlaybackService.updateAudioFocusMode(restoredFocus)
            }
            AudioEffectManager.dspConfigVersion.incrementAndGet()
        }
    }

    fun setNavDuckingTargetGain(gain: Float) {
        val clamped = gain.coerceIn(0.15f, 0.50f)
        prefs?.edit()?.putFloat(KEY_NAV_DUCK_GAIN, clamped)?.apply()
        _state.update { it.copy(navDuckingTargetGain = clamped) }
        val cur = _state.value
        if (cur.isCarModeActive && cur.smartNavDuckingEnabled && PlaybackService.audioFocusDuckGain < 0.99f) {
            PlaybackService.audioFocusDuckGain = clamped
        }
    }

    fun setNavSpectralDuckingEnabled(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_SPECTRAL_DUCK_ENABLED, enabled)?.apply()
        _state.update { it.copy(navSpectralDuckingEnabled = enabled) }
        AudioEffectManager.dspConfigVersion.incrementAndGet()
    }

    fun setCarBluetoothLyricEnabled(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_BT_LYRIC_ENABLED, enabled)?.apply()
        _state.update { it.copy(carBluetoothLyricEnabled = enabled) }
        onCarModeChangedCallback?.invoke(_state.value.isCarModeActive)
    }

    fun setCarInterludeStyle(style: CarInterludeStyle) {
        prefs?.edit()?.putString(KEY_INTERLUDE_STYLE, style.name)?.apply()
        _state.update { it.copy(carInterludeStyle = style) }
        onCarModeChangedCallback?.invoke(_state.value.isCarModeActive)
    }

    fun setCarLyricOffsetMs(offsetMs: Long) {
        val clamped = offsetMs.coerceIn(CAR_LYRIC_OFFSET_MIN_MS, CAR_LYRIC_OFFSET_MAX_MS)
        prefs?.edit()?.putLong(KEY_CAR_LYRIC_OFFSET_MS, clamped)?.apply()
        _state.update { it.copy(carLyricOffsetMs = clamped) }
        onCarModeChangedCallback?.invoke(_state.value.isCarModeActive)
    }

    fun setAutoPlayOnCarConnect(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_AUTO_PLAY_CAR, enabled)?.apply()
        _state.update { it.copy(autoPlayOnCarConnect = enabled) }
    }

    fun setSteeringWheelZeroLatencyEnabled(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_STEERING_ZERO_LATENCY, enabled)?.apply()
        _state.update { it.copy(steeringWheelZeroLatencyEnabled = enabled) }
        if (_state.value.isCarModeActive) {
            PlaybackService.updateSteeringWheelZeroLatency(enabled)
        }
    }
}
