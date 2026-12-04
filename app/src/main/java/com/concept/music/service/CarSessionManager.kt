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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

/**
 * 手机端车载互联、蓝牙车机白名单识别与上下车状态快照自愈协调中心：
 * 1. 严格限制在 `phone` 构建变体生效（`tablet` 变体全程静默旁路，保持纯净平板体验）；
 * 2. 支持「零权限系统音频路由名称兜底 + 可选 `BLUETOOTH_CONNECT` 硬件类别码与离线配对列表」双轨识别；
 * 3. 首次命中疑似车载蓝牙时弹出单次底部询问卡，一次决策永久记住（白名单自动挂载 / 忽略名单永不打扰）；
 * 4. 上车原子落盘日常音效与音频焦点快照，下车或进程重启冷启动自动无感还原。
 */
object CarSessionManager {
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
    private const val KEY_AUTO_NOTIFIED_CAR_KEYS = "car_auto_notified_device_keys"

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
    private val notifiedAutoCarKeys = LinkedHashSet<String>()
    private var autoDetectedNoticeSeq: Long = 0L
    private var temporarilyDismissedProjection: Boolean = false
    private var pendingSnapshotCache: PreCarEverydaySnapshot? = null

    @Volatile
    private var isUiModeCar: Boolean = false

    var onCarModeChangedCallback: ((isActive: Boolean) -> Unit)? = null
    var onApplyAudioFocusModeCallback: ((AudioFocusMode) -> Unit)? = null
    var onTriggerCarAutoPlayCallback: ((Context) -> Unit)? = null

    private val _state = MutableStateFlow(CarInterconnectState())
    val state: StateFlow<CarInterconnectState> = _state.asStateFlow()

    /**
     * 首次自动识别新车机并无感进入车载模式时发出的 4 秒轻量顶部提示事件（独立轻量 Flow，避免触发根容器整树重组）。
     */
    private val _autoDetectedCarNotice = MutableStateFlow<Pair<Long, String>?>(null)
    val autoDetectedCarNotice: StateFlow<Pair<Long, String>?> = _autoDetectedCarNotice.asStateFlow()

    fun clearAutoDetectedCarNotice() {
        _autoDetectedCarNotice.value = null
    }

    fun isSuspectedCarDevice(displayName: String, isHardwareCarAudioClass: Boolean = false): Pair<Boolean, String> =
        isSuspectedCarDeviceImpl(displayName, isHardwareCarAudioClass)

    fun classifyBluetoothDevice(
        displayName: String,
        isHardwareCarAudioClass: Boolean = false,
        isHardwareSpeakerClass: Boolean = false,
        isHardwareWatchClass: Boolean = false,
        isScoOnly: Boolean = false
    ): BluetoothAudioDeviceCategory = classifyBluetoothDeviceCategoryImpl(
        displayName = displayName,
        isHardwareCarAudioClass = isHardwareCarAudioClass,
        isHardwareSpeakerClass = isHardwareSpeakerClass,
        isHardwareWatchClass = isHardwareWatchClass,
        isScoOnly = isScoOnly
    ).first

    fun resolveEffectiveCategoryForSink(sink: ConnectedBluetoothAudioSink): BluetoothAudioDeviceCategory {
        val matched = _state.value.knownDevices.firstOrNull { matchesDeviceRecord(it, sink) }
        if (matched != null) {
            return matched.resolvedCategory()
        }
        return if (sink.isHardwareCarAudioClass) {
            BluetoothAudioDeviceCategory.CAR_AUDIO
        } else {
            classifyBluetoothDevice(
                displayName = sink.displayName,
                isHardwareCarAudioClass = sink.isHardwareCarAudioClass,
                isScoOnly = sink.isScoOnly
            ).let { auto ->
                if (sink.deviceCategory != BluetoothAudioDeviceCategory.HEADPHONE_EARBUD) sink.deviceCategory else auto
            }
        }
    }

    fun hasConnectedBluetoothHeadphone(): Boolean {
        return _state.value.currentBluetoothSinks.any { sink ->
            !sink.isScoOnly && resolveEffectiveCategoryForSink(sink) == BluetoothAudioDeviceCategory.HEADPHONE_EARBUD
        }
    }

    fun hasConnectedBluetoothMediaOrCarDevice(): Boolean {
        val st = _state.value
        if (st.isCarModeActive) return true
        return st.currentBluetoothSinks.isNotEmpty()
    }

    /**
     * 当前是否连接了适用「普通蓝牙歌词延迟补偿」的蓝牙音频外设（车机/蓝牙耳机/蓝牙音箱）：
     * 显式排除智能手表/手环与纯通话 SCO 通道，避免手表乱开延迟补偿。
     */
    fun hasConnectedBluetoothDelayEligibleDevice(): Boolean {
        val st = _state.value
        if (st.isCarModeActive) return true
        return st.currentBluetoothSinks.any { sink ->
            !sink.isScoOnly && resolveEffectiveCategoryForSink(sink) != BluetoothAudioDeviceCategory.WATCH_WEARABLE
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

    @Synchronized
    fun init(context: Context) {
        if (!isPhoneCarFeatureSupported()) {
            _state.value = CarInterconnectState(featureEnabled = false, isCarModeActive = false)
            AudioEffectManager.clearCarCabinOverlay()
            return
        }
        val appCtx = context.applicationContext ?: context
        // 必须在捕获/还原日常音效快照之前同步确保 AudioEffectManager 已完成磁盘加载，避免冷启动竞态抓到空默认预设
        AudioEffectManager.init(appCtx)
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
            reevaluateActiveConnections(appCtx, newlyAddedBluetooth = false, isInitialBoot = false)
            return
        }
        isInitialized = true
        loadPersistedSettings()
        detectSystemCarUiMode(appCtx)
        reevaluateActiveConnections(appCtx, isInitialBoot = true)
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
        notifiedAutoCarKeys.clear()
        autoDetectedNoticeSeq = 0L
        temporarilyDismissedProjection = false
        pendingSnapshotCache = null
        isUiModeCar = false
        onCarModeChangedCallback = null
        onApplyAudioFocusModeCallback = null
        onTriggerCarAutoPlayCallback = null
        _autoDetectedCarNotice.value = null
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
        notifiedAutoCarKeys.clear()
        autoDetectedNoticeSeq = 0L
        temporarilyDismissedProjection = false
        pendingSnapshotCache = null
        isUiModeCar = false
        _autoDetectedCarNotice.value = null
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

        notifiedAutoCarKeys.clear()
        runCatching {
            p.getStringSet(KEY_AUTO_NOTIFIED_CAR_KEYS, null)?.let { keys ->
                notifiedAutoCarKeys.addAll(keys.filter { it.isNotBlank() })
            }
        }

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
        val mediaTypesByKey = HashMap<String, Boolean>()
        val carClassByKey = HashMap<String, Boolean>()
        val speakerClassByKey = HashMap<String, Boolean>()
        val watchClassByKey = HashMap<String, Boolean>()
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

            val devCls = if (canUseBtApi && matchedBtDev != null) {
                runCatching { matchedBtDev.bluetoothClass?.deviceClass }.getOrNull()
            } else null
            val majorCls = if (canUseBtApi && matchedBtDev != null) {
                runCatching { matchedBtDev.bluetoothClass?.majorDeviceClass }.getOrNull()
            } else null

            // 严格仅将 AUDIO_VIDEO_CAR_AUDIO / TYPE_BUS 视为硬件车机（彻底剔除误伤普通耳机的 AUDIO_VIDEO_HANDSFREE）
            val isCarClass = devCls == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && dev.type == AudioDeviceInfo.TYPE_BUS)
            val isSpeakerClass = devCls == BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER ||
                devCls == BluetoothClass.Device.AUDIO_VIDEO_PORTABLE_AUDIO ||
                devCls == BluetoothClass.Device.AUDIO_VIDEO_HIFI_AUDIO ||
                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && dev.type == AudioDeviceInfo.TYPE_BLE_SPEAKER)
            val isWatchClass = majorCls == BluetoothClass.Device.Major.WEARABLE ||
                devCls == BluetoothClass.Device.WEARABLE_WRIST_WATCH

            val key = normalizeDeviceKey(resolvedMac, resolvedName)
            val isMediaChannel = dev.type != AudioDeviceInfo.TYPE_BLUETOOTH_SCO
            val hadMedia = mediaTypesByKey[key] == true || isMediaChannel
            mediaTypesByKey[key] = hadMedia
            val mergedCarClass = carClassByKey[key] == true || isCarClass
            carClassByKey[key] = mergedCarClass
            val mergedSpeakerClass = speakerClassByKey[key] == true || isSpeakerClass
            speakerClassByKey[key] = mergedSpeakerClass
            val mergedWatchClass = watchClassByKey[key] == true || isWatchClass
            watchClassByKey[key] = mergedWatchClass

            val isScoOnlyNow = !hadMedia
            val (detectedCategory, _) = classifyBluetoothDeviceCategoryImpl(
                displayName = resolvedName,
                isHardwareCarAudioClass = mergedCarClass,
                isHardwareSpeakerClass = mergedSpeakerClass,
                isHardwareWatchClass = mergedWatchClass,
                isScoOnly = isScoOnlyNow
            )

            result[key] = ConnectedBluetoothAudioSink(
                deviceKey = key,
                displayName = resolvedName,
                macAddress = resolvedMac,
                isHardwareCarAudioClass = mergedCarClass,
                deviceCategory = detectedCategory,
                isScoOnly = isScoOnlyNow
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
                // 过滤掉纯键鼠/手机/打印机等非音视频与未分类外设，保留音频/车载及通用蓝牙外设
                if (majorCls != null &&
                    majorCls != BluetoothClass.Device.Major.AUDIO_VIDEO &&
                    majorCls != BluetoothClass.Device.Major.UNCATEGORIZED &&
                    majorCls != BluetoothClass.Device.Major.MISC
                ) {
                    return@mapNotNull null
                }
                val devCls = runCatching { dev.bluetoothClass?.deviceClass }.getOrNull()
                val isCarCls = devCls == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO
                val isSpkCls = devCls == BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER ||
                    devCls == BluetoothClass.Device.AUDIO_VIDEO_PORTABLE_AUDIO ||
                    devCls == BluetoothClass.Device.AUDIO_VIDEO_HIFI_AUDIO
                val isWatchCls = majorCls == BluetoothClass.Device.Major.WEARABLE ||
                    devCls == BluetoothClass.Device.WEARABLE_WRIST_WATCH
                val display = name.ifBlank { mac }
                val (detectedCat, _) = classifyBluetoothDeviceCategoryImpl(
                    displayName = display,
                    isHardwareCarAudioClass = isCarCls,
                    isHardwareSpeakerClass = isSpkCls,
                    isHardwareWatchClass = isWatchCls
                )
                ConnectedBluetoothAudioSink(
                    deviceKey = normalizeDeviceKey(mac, display),
                    displayName = display,
                    macAddress = mac,
                    isHardwareCarAudioClass = isCarCls,
                    deviceCategory = detectedCat
                )
            }.sortedWith(
                compareByDescending<ConnectedBluetoothAudioSink> { it.isHardwareCarAudioClass }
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

        // 同步更新当前活跃的普通蓝牙音频设备摘要（供设置页「当前音频设备」卡片直观展示与一键纠偏）
        val primaryBtSink = cur.currentBluetoothSinks.firstOrNull { !it.isScoOnly }
            ?: cur.currentBluetoothSinks.firstOrNull()
        val resolvedActiveBtCategory = primaryBtSink?.let { resolveEffectiveCategoryForSink(it) }
        val resolvedActiveBtName = primaryBtSink?.displayName.orEmpty()
        if (cur.activeBluetoothCategory != resolvedActiveBtCategory ||
            cur.activeBluetoothDeviceName != resolvedActiveBtName
        ) {
            _state.update {
                it.copy(
                    activeBluetoothCategory = resolvedActiveBtCategory,
                    activeBluetoothDeviceName = resolvedActiveBtName
                )
            }
        }

        // 无感自动识别车机：优先命中用户已确认车机，其次高置信度自动识别的 CAR_AUDIO（且未被用户标记为非车机）直接自动进入车载模式，
        // 彻底告别每次连车还要弹窗确认或手动折腾白名单的繁琐流程
        val autoOrConfirmedCarSink = if (AppPermissionManager.isPermissionEnabled(AppPermissionType.BLUETOOTH_CAR_INTERCONNECT)) {
            cur.currentBluetoothSinks.firstOrNull { sink ->
                val matchedRecord = cur.knownDevices.firstOrNull { rec -> matchesDeviceRecord(rec, sink) }
                val isCarTarget = when {
                    matchedRecord != null -> matchedRecord.resolvedCategory() == BluetoothAudioDeviceCategory.CAR_AUDIO
                    else -> resolveEffectiveCategoryForSink(sink) == BluetoothAudioDeviceCategory.CAR_AUDIO
                }
                isCarTarget &&
                    sink.deviceKey !in temporarilyDismissedBluetoothKeys &&
                    (matchedRecord == null || matchedRecord.deviceKey !in temporarilyDismissedBluetoothKeys)
            }
        } else null

        val effectiveProjectionPkg = if (temporarilyDismissedProjection) null else projectionPkg
        val effectiveUiModeCar = isUiModeCar && !temporarilyDismissedProjection

        val (targetSource, targetDeviceName) = when {
            autoOrConfirmedCarSink != null -> CarConnectionSource.CONFIRMED_BLUETOOTH to autoOrConfirmedCarSink.displayName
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
            // 首次自动识别新车机并无感开启车载模式时，发出一次性 4 秒轻量顶部提示（已手动确认或已提示过的设备不重复打扰）
            if (!wasActive &&
                targetSource == CarConnectionSource.CONFIRMED_BLUETOOTH &&
                autoOrConfirmedCarSink != null
            ) {
                val hasKnownRecord = cur.knownDevices.any { matchesDeviceRecord(it, autoOrConfirmedCarSink) }
                if (!hasKnownRecord && notifiedAutoCarKeys.add(autoOrConfirmedCarSink.deviceKey)) {
                    runCatching {
                        prefs?.edit()?.putStringSet(KEY_AUTO_NOTIFIED_CAR_KEYS, notifiedAutoCarKeys.toSet())?.apply()
                    }
                    autoDetectedNoticeSeq += 1L
                    _autoDetectedCarNotice.value = autoDetectedNoticeSeq to
                        "已自动识别「${autoOrConfirmedCarSink.displayName}」为车机并开启车载模式 · 点顶部车载图标可切换"
                }
            }
            if (!wasActive && !isInitialBoot && newlyAddedBluetooth &&
                targetSource == CarConnectionSource.CONFIRMED_BLUETOOTH &&
                _state.value.autoPlayOnCarConnect &&
                context != null
            ) {
                onTriggerCarAutoPlayCallback?.invoke(context)
            }
        } else {
            deactivateCarSessionInternal(clearManualPreview = false, nextPrompt = null)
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

    fun setDeviceCategory(
        context: Context?,
        deviceKey: String,
        displayName: String,
        macAddress: String = "",
        category: BluetoothAudioDeviceCategory,
        triggerAutoPlayIfEligible: Boolean = false
    ) {
        val classification = if (category == BluetoothAudioDeviceCategory.CAR_AUDIO) {
            CarDeviceClassification.CONFIRMED_CAR
        } else {
            CarDeviceClassification.IGNORED_NON_CAR
        }
        val normalizedKey = deviceKey.ifBlank { normalizeDeviceKey(macAddress, displayName) }
        if (classification == CarDeviceClassification.CONFIRMED_CAR) {
            temporarilyDismissedBluetoothKeys.remove(normalizedKey)
            _state.value.currentBluetoothSinks
                .filter { it.deviceKey == normalizedKey || (macAddress.isNotBlank() && it.macAddress.equals(macAddress, ignoreCase = true)) }
                .forEach { temporarilyDismissedBluetoothKeys.remove(it.deviceKey) }
        }
        val newRecord = CarBluetoothDeviceRecord(
            deviceKey = normalizedKey,
            displayName = displayName.trim().ifBlank { "蓝牙音频设备" },
            macAddress = macAddress.trim(),
            classification = classification,
            preferredCategory = category,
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

    fun markActiveCarDeviceAsNonCar(context: Context?, fallbackCategory: BluetoothAudioDeviceCategory = BluetoothAudioDeviceCategory.HEADPHONE_EARBUD) {
        val cur = _state.value
        val activeSink = cur.currentBluetoothSinks.firstOrNull {
            resolveEffectiveCategoryForSink(it) == BluetoothAudioDeviceCategory.CAR_AUDIO
        } ?: cur.currentBluetoothSinks.firstOrNull()
        if (activeSink != null) {
            setDeviceCategory(
                context = context,
                deviceKey = activeSink.deviceKey,
                displayName = activeSink.displayName,
                macAddress = activeSink.macAddress,
                category = fallbackCategory
            )
        } else {
            disconnectCurrentCarSessionTemporarily(context)
        }
    }

    fun setDeviceClassification(
        context: Context?,
        deviceKey: String,
        displayName: String,
        macAddress: String = "",
        classification: CarDeviceClassification,
        triggerAutoPlayIfEligible: Boolean = false
    ) {
        val category = if (classification == CarDeviceClassification.CONFIRMED_CAR) {
            BluetoothAudioDeviceCategory.CAR_AUDIO
        } else {
            BluetoothAudioDeviceCategory.HEADPHONE_EARBUD
        }
        setDeviceCategory(
            context = context,
            deviceKey = deviceKey,
            displayName = displayName,
            macAddress = macAddress,
            category = category,
            triggerAutoPlayIfEligible = triggerAutoPlayIfEligible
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
            val isActiveCarSink = if (matchedRecord != null) {
                matchedRecord.resolvedCategory() == BluetoothAudioDeviceCategory.CAR_AUDIO
            } else {
                resolveEffectiveCategoryForSink(sink) == BluetoothAudioDeviceCategory.CAR_AUDIO
            }
            if (isActiveCarSink) {
                temporarilyDismissedBluetoothKeys.add(sink.deviceKey)
                matchedRecord?.let { temporarilyDismissedBluetoothKeys.add(it.deviceKey) }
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
