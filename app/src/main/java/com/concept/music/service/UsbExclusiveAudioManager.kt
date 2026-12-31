package com.concept.music.service

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes as PlatformAudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioMixerAttributes
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Immutable
import androidx.media3.common.C
import com.concept.music.BuildConfig
import com.concept.music.service.usb.UacDescriptorModel
import com.concept.music.service.usb.UsbExclusiveEngineMode
import com.concept.music.service.usb.UsbHardwareVolumeMode
import com.concept.music.service.usb.UsbHostExclusiveSession
import com.concept.music.service.usb.UsbPermissionState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

enum class UsbExclusiveActiveMode {
    INACTIVE,
    /** 路线 B · 用户态 UAC1/UAC2 USB 硬件真独占（Android 8–17 全机型绕过系统 SRC 与混音） */
    USB_HOST_UAC_EXCLUSIVE,
    /** Android 14+ 系统级 Bit-Perfect AudioMixerAttributes 独占 */
    BIT_PERFECT_API34,
    /** 系统路由高精度直连 + 自动旁路软件 DSP */
    USB_DIRECT_FALLBACK
}

data class UsbMixerCandidate(
    val sampleRateHz: Int,
    val encoding: Int,
    val channelMask: Int,
    val isBitPerfect: Boolean
)

data class UsbMixerSelection(
    val mode: UsbExclusiveActiveMode,
    val selectedCandidate: UsbMixerCandidate?,
    val negotiatedSampleRateHz: Int,
    val negotiatedEncoding: Int,
    val reason: String
)

@Immutable
data class UsbDacDeviceSnapshot(
    val deviceId: Int,
    val productName: String,
    val deviceType: Int,
    val supportedSampleRates: List<Int> = emptyList(),
    val supportedEncodings: List<Int> = emptyList(),
    val supportsHardwareBitPerfect: Boolean = false
)

@Immutable
data class UsbExclusiveAudioState(
    val isSupportedOnFlavor: Boolean = !BuildConfig.IS_CAR_FLAVOR,
    val isPreferenceEnabled: Boolean = false,
    val engineMode: UsbExclusiveEngineMode = UsbExclusiveEngineMode.HARDWARE_EXCLUSIVE,
    val volumeFixedFullScale: Boolean = false,
    val hardwareVolumeMode: UsbHardwareVolumeMode = UsbHardwareVolumeMode.AUTO_HARDWARE,
    val connectedUsbDevice: UsbDacDeviceSnapshot? = null,
    val activeMode: UsbExclusiveActiveMode = UsbExclusiveActiveMode.INACTIVE,
    val isHardwareStreamActive: Boolean = false,
    val permissionState: UsbPermissionState = UsbPermissionState.NOT_NEEDED,
    val uacVersionLabel: String = "",
    val hardwareVolumeSupported: Boolean = false,
    val isSoftwareVolumeFallback: Boolean = false,
    val hardwareVolumePercent: Float = 0.5f,
    val hardwareVolumeDbLabel: String = "",
    val dacBitDepth: Int = 0,
    val dacSubslotBytes: Int = 0,
    val isAsyncFeedbackActive: Boolean = false,
    val underrunCount: Long = 0L,
    val negotiatedSampleRateHz: Int = 0,
    val negotiatedEncodingLabel: String = "",
    val trackSampleRateHz: Int = 0,
    val trackEncodingLabel: String = "",
    val statusReason: String = "",
    val isDspBypassedByUsb: Boolean = false
) {
    val isExclusiveActive: Boolean
        get() = isSupportedOnFlavor && activeMode != UsbExclusiveActiveMode.INACTIVE && connectedUsbDevice != null

    val isUserSpaceHardwareExclusiveActive: Boolean
        get() = isSupportedOnFlavor && activeMode == UsbExclusiveActiveMode.USB_HOST_UAC_EXCLUSIVE

    val isWaitingOrDeniedUsbPermission: Boolean
        get() = isSupportedOnFlavor &&
            isPreferenceEnabled &&
            engineMode == UsbExclusiveEngineMode.HARDWARE_EXCLUSIVE &&
            connectedUsbDevice != null &&
            (permissionState == UsbPermissionState.WAITING_PERMISSION || permissionState == UsbPermissionState.DENIED)

    val shouldShowPlayerTopBarCapsule: Boolean
        get() = isExclusiveActive || isWaitingOrDeniedUsbPermission
}

@Immutable
data class UsbPlayerTopBarUiSlice(
    val shouldShowCapsule: Boolean = false,
    val activeMode: UsbExclusiveActiveMode = UsbExclusiveActiveMode.INACTIVE,
    val isWaitingOrDeniedUsbPermission: Boolean = false,
    val capsuleText: String = "",
    val deviceName: String = "",
    val statusReason: String = ""
)

/**
 * USB DAC 独占输出总控中心（路线 B 用户态 UAC1/UAC2 真独占 + 系统直连双模式 · 车机独立版物理隔离）：
 * - **硬件直管独占（默认推荐）**：通过 Android `UsbManager` 显式授权 + 惰性加载的纯 C++17 `usbdevfs` UAC1/UAC2 引擎，
 *   在 Android 8–17 全机型绕过系统 AudioFlinger 重采样与通知音混音，真 24/32-bit 源码输出、自动切采样率与硬件音量防炸耳保护；
 * - **系统路由直连（可选/兜底）**：保留来电/微信通知音，Android 14+ 优先请求系统 `MIXER_BEHAVIOR_BIT_PERFECT`，
 *   否则走 USB 专属直连并自动旁路软件 DSP；
 * - **零负作用不变量**：未开启开关或未接入 USB DAC 时不加载原生 `.so`、不弹窗、不额外占用线程与内存。
 */
object UsbExclusiveAudioManager {
    private const val PREFS_NAME = "concept_usb_exclusive_prefs"
    private const val KEY_ENABLED = "usb_exclusive_enabled_v1"
    private const val KEY_ENGINE_MODE = "usb_exclusive_engine_mode_v2"
    private const val KEY_FIXED_FULL_SCALE = "usb_volume_fixed_full_scale_v1"
    private const val KEY_HARDWARE_VOLUME_MODE = "usb_hardware_volume_mode_v1"

    private val lock = Any()
    // 惰性初始化单线程串行执行器：未开启开关且无 USB DAC 接入时零常驻后台线程
    private val usbSerialExecutor by lazy {
        Executors.newSingleThreadExecutor { r ->
            Thread(r, "breeze-usb-audio-serial").apply { isDaemon = true }
        }
    }
    private val evaluationGen = AtomicLong(0L)
    // 防止 reevaluateSerial() 主动调用 closeSession()/ensureSessionForDevice() 同步回调 onUsbHostSessionUpdated 自杀式递增 evaluationGen
    private val isInsideReevaluateSerial = ThreadLocal.withInitial { false }
    /**
     * 粘性重绑标志：凡发生用户态硬件独占进出切换或 API 34 混音器变更，均置为 `true`，
     * 直到真正派发 `onRoutingStateChanged(..., requiresAudioTrackRebind = true)` 才原子清零。
     * 彻底免疫 `USBDEVFS_DISCONNECT` 触发 `AudioDeviceCallback` 打断评估或 `refreshConnectedDevices(allowHotRebind=false)` 吞掉重绑的竞态。
     */
    private val pendingAudioTrackRebind = AtomicBoolean(false)
    private var prefs: SharedPreferences? = null
    @Volatile
    private var initialized = false
    @Volatile
    private var activeUsbDeviceInfo: AudioDeviceInfo? = null
    @Volatile
    private var appliedMixerDeviceInfo: AudioDeviceInfo? = null
    @Volatile
    private var appliedMixerSignature: String = ""
    @Volatile
    private var lastTrackSampleRateHz: Int = 0
    @Volatile
    private var lastTrackPcmEncoding: Int = AudioFormat.ENCODING_INVALID
    @Volatile
    private var lastUserSpaceActiveFlag: Boolean = false

    private val _state = MutableStateFlow(UsbExclusiveAudioState())
    val state = _state.asStateFlow()

    /**
     * 路由与旁路变更回调（由 `PlaybackService` 注册）：
     * - `preferredDevice`: 系统音频直连模式下需绑定给 ExoPlayer 的 USB 设备（用户态硬件独占或退出时为 `null`）；
     * - `exclusiveActive`: 当前是否处于 USB 独占生效态（用于门控交叉淡入淡出与熄屏 Offload）；
     * - `requiresAudioTrackRebind`: 模式发生实质切换（进出用户态 USB 独占或 API 34 硬件混音器切换）需轻量重绑 AudioSink。
     */
    @Volatile
    var onRoutingStateChanged: ((preferredDevice: AudioDeviceInfo?, exclusiveActive: Boolean, requiresAudioTrackRebind: Boolean) -> Unit)? = null

    /**
     * 在即将通过 `USBDEVFS_DISCONNECT` 剥离内核 `snd-usb-audio` 驱动前触发，
     * 供 `PlaybackService` 临时暂停 `ACTION_AUDIO_BECOMING_NOISY` 误暂停保护。
     */
    @Volatile
    var onBeforeClaimUsbHostHardware: (() -> Unit)? = null

    /**
     * USB DAC 物理热拔出或硬件总线异常时回调，供 `PlaybackService` 依用户设置优雅暂停播放。
     */
    @Volatile
    var onUsbHostDetachedPauseRequested: ((deviceName: String, wasActive: Boolean) -> Unit)? = null

    fun isFlavorSupported(): Boolean = !BuildConfig.IS_CAR_FLAVOR

    fun isUsbAudioOutputDeviceType(type: Int): Boolean =
        type == AudioDeviceInfo.TYPE_USB_DEVICE || type == AudioDeviceInfo.TYPE_USB_HEADSET

    fun init(context: Context) {
        if (!isFlavorSupported()) return
        if (initialized) return
        synchronized(lock) {
            if (initialized) return
            val appCtx = context.applicationContext
            val p = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = p
            val enabled = p.getBoolean(KEY_ENABLED, false)
            val savedModeName = p.getString(KEY_ENGINE_MODE, UsbExclusiveEngineMode.HARDWARE_EXCLUSIVE.name)
            val mode = runCatching { UsbExclusiveEngineMode.valueOf(savedModeName ?: "") }
                .getOrDefault(UsbExclusiveEngineMode.HARDWARE_EXCLUSIVE)
            val fixedFull = p.getBoolean(KEY_FIXED_FULL_SCALE, false)
            val savedVolModeName = p.getString(KEY_HARDWARE_VOLUME_MODE, null)
            val volMode = if (!savedVolModeName.isNullOrBlank()) {
                runCatching { UsbHardwareVolumeMode.valueOf(savedVolModeName) }
                    .getOrDefault(if (fixedFull) UsbHardwareVolumeMode.FIXED_0DB_LOCK else UsbHardwareVolumeMode.AUTO_HARDWARE)
            } else {
                if (fixedFull) UsbHardwareVolumeMode.FIXED_0DB_LOCK else UsbHardwareVolumeMode.AUTO_HARDWARE
            }
            UsbHostExclusiveSession.setHardwareVolumeModePreference(volMode)
            UsbHostExclusiveSession.onSessionStateChanged = { snap ->
                onUsbHostSessionUpdated(appCtx, snap)
            }
            UsbHostExclusiveSession.onUsbAudioDeviceAttached = { _ ->
                onUsbHostDeviceAttached(appCtx)
            }
            UsbHostExclusiveSession.onHardwareDetachedOrFaulted = { devName, wasActive ->
                onUsbHostHardwareDetached(appCtx, devName, wasActive)
            }
            UsbHostExclusiveSession.onStreamConfigureFailedFallback = { _, failedSampleRateHz, reason ->
                if (failedSampleRateHz in 8_000..768_000) {
                    lastTrackSampleRateHz = failedSampleRateHz
                }
                onUsbHostStreamConfigureFailed(appCtx, reason)
            }
            _state.update {
                it.copy(
                    isSupportedOnFlavor = true,
                    isPreferenceEnabled = enabled,
                    engineMode = mode,
                    volumeFixedFullScale = volMode == UsbHardwareVolumeMode.FIXED_0DB_LOCK,
                    hardwareVolumeMode = volMode
                )
            }
            initialized = true
        }
    }

    fun setPreferenceEnabled(context: Context, enabled: Boolean) {
        if (!isFlavorSupported()) return
        val appCtx = context.applicationContext
        if (enabled) {
            UsbHostExclusiveSession.clearCircuitBreaker()
        }
        _state.update { it.copy(isSupportedOnFlavor = true, isPreferenceEnabled = enabled) }
        val gen = evaluationGen.incrementAndGet()
        usbSerialExecutor.execute {
            runCatching {
                init(appCtx)
                prefs?.edit()?.putBoolean(KEY_ENABLED, enabled)?.apply()
                _state.update { it.copy(isPreferenceEnabled = enabled) }
                reevaluateSerial(appCtx, expectedGen = gen, allowHotRebind = true, userInitiatedPermission = enabled)
            }
        }
    }

    fun setEngineMode(context: Context, mode: UsbExclusiveEngineMode) {
        if (!isFlavorSupported()) return
        val appCtx = context.applicationContext
        if (mode == UsbExclusiveEngineMode.HARDWARE_EXCLUSIVE) {
            UsbHostExclusiveSession.clearCircuitBreaker()
        }
        _state.update { it.copy(isSupportedOnFlavor = true, engineMode = mode) }
        val gen = evaluationGen.incrementAndGet()
        usbSerialExecutor.execute {
            runCatching {
                init(appCtx)
                prefs?.edit()?.putString(KEY_ENGINE_MODE, mode.name)?.apply()
                _state.update { it.copy(engineMode = mode) }
                reevaluateSerial(
                    appCtx,
                    expectedGen = gen,
                    allowHotRebind = true,
                    userInitiatedPermission = (mode == UsbExclusiveEngineMode.HARDWARE_EXCLUSIVE)
                )
            }
        }
    }

    fun setVolumeFixedFullScale(context: Context, enabled: Boolean) {
        val next = if (enabled) {
            UsbHardwareVolumeMode.FIXED_0DB_LOCK
        } else if (_state.value.hardwareVolumeMode == UsbHardwareVolumeMode.FIXED_0DB_LOCK) {
            UsbHardwareVolumeMode.AUTO_HARDWARE
        } else {
            _state.value.hardwareVolumeMode
        }
        setHardwareVolumeMode(context, next)
    }

    fun setHardwareVolumeMode(context: Context, mode: UsbHardwareVolumeMode) {
        if (!isFlavorSupported()) return
        val appCtx = context.applicationContext
        val isLocked = mode == UsbHardwareVolumeMode.FIXED_0DB_LOCK
        _state.update {
            it.copy(
                volumeFixedFullScale = isLocked,
                hardwareVolumeMode = mode,
                hardwareVolumeSupported = if (it.isUserSpaceHardwareExclusiveActive) {
                    !isLocked
                } else it.hardwareVolumeSupported,
                isSoftwareVolumeFallback = if (it.isUserSpaceHardwareExclusiveActive) {
                    mode == UsbHardwareVolumeMode.FIXED_0DB_SOFTWARE_VOL ||
                        (mode == UsbHardwareVolumeMode.AUTO_HARDWARE &&
                            UsbHostExclusiveSession.currentCapabilities()?.volumeRange?.supported != true)
                } else false
            )
        }
        usbSerialExecutor.execute {
            runCatching {
                init(appCtx)
                prefs?.edit()
                    ?.putBoolean(KEY_FIXED_FULL_SCALE, isLocked)
                    ?.putString(KEY_HARDWARE_VOLUME_MODE, mode.name)
                    ?.apply()
                UsbHostExclusiveSession.setHardwareVolumeModePreference(mode)
                val snap = UsbHostExclusiveSession.snapshot
                _state.update { cur ->
                    val canAdjust = cur.isUserSpaceHardwareExclusiveActive && !isLocked
                    cur.copy(
                        volumeFixedFullScale = isLocked,
                        hardwareVolumeMode = mode,
                        hardwareVolumeSupported = canAdjust,
                        isSoftwareVolumeFallback = if (cur.isUserSpaceHardwareExclusiveActive) snap.isUsingSoftwareVolumeFallback else false,
                        hardwareVolumePercent = snap.hardwareVolumePercent,
                        hardwareVolumeDbLabel = if (canAdjust) {
                            UacDescriptorModel.formatUnit256DbLabel(snap.hardwareVolumeUnit256Db)
                        } else ""
                    )
                }
            }
        }
    }

    fun buildDiagnosticsReport(): String {
        val st = _state.value
        val hostDiag = UsbHostExclusiveSession.buildDiagnosticsReport()
        return buildString {
            appendLine(hostDiag)
            appendLine("--- Routing Manager ---")
            appendLine("Mode: active=${st.activeMode} streamActive=${st.isHardwareStreamActive} engine=${st.engineMode} pref=${st.isPreferenceEnabled}")
            appendLine("Format: neg=${st.negotiatedSampleRateHz}Hz(${st.negotiatedEncodingLabel}) track=${st.trackSampleRateHz}Hz(${st.trackEncodingLabel})")
            appendLine("PendingRebind: ${pendingAudioTrackRebind.get()} | DspBypass: ${st.isDspBypassedByUsb}")
        }.trim()
    }

    fun requestUsbHostPermission(context: Context) {
        if (!isFlavorSupported()) return
        val appCtx = context.applicationContext
        UsbHostExclusiveSession.clearCircuitBreaker()
        val gen = evaluationGen.incrementAndGet()
        usbSerialExecutor.execute {
            runCatching {
                init(appCtx)
                if (!_state.value.isPreferenceEnabled) {
                    prefs?.edit()?.putBoolean(KEY_ENABLED, true)?.apply()
                    _state.update { it.copy(isPreferenceEnabled = true) }
                }
                if (_state.value.engineMode != UsbExclusiveEngineMode.HARDWARE_EXCLUSIVE) {
                    prefs?.edit()?.putString(KEY_ENGINE_MODE, UsbExclusiveEngineMode.HARDWARE_EXCLUSIVE.name)?.apply()
                    _state.update { it.copy(engineMode = UsbExclusiveEngineMode.HARDWARE_EXCLUSIVE) }
                }
                reevaluateSerial(appCtx, expectedGen = gen, allowHotRebind = true, userInitiatedPermission = true)
            }
        }
    }

    fun setHardwareVolumeNormalized(percent: Float): Boolean {
        if (!isFlavorSupported()) return false
        val st = _state.value
        if (!st.isUserSpaceHardwareExclusiveActive || st.volumeFixedFullScale) {
            return false
        }
        val updated = UsbHostExclusiveSession.setHardwareVolumeNormalizedAsync(percent) ?: return false
        val (snappedPercent, dbLabel) = updated
        _state.update { cur ->
            cur.copy(
                hardwareVolumePercent = snappedPercent,
                hardwareVolumeDbLabel = dbLabel
            )
        }
        return true
    }

    fun adjustHardwareVolumeByStep(deltaPercent: Float): Pair<Float, String>? {
        if (!isFlavorSupported()) return null
        val st = _state.value
        if (!st.isUserSpaceHardwareExclusiveActive || st.volumeFixedFullScale) {
            return null
        }
        val updated = UsbHostExclusiveSession.adjustHardwareVolumeByStepAsync(deltaPercent) ?: return null
        val (snappedPercent, dbLabel) = updated
        _state.update { cur ->
            cur.copy(
                hardwareVolumePercent = snappedPercent,
                hardwareVolumeDbLabel = dbLabel
            )
        }
        return updated
    }

    fun onAudioDevicesChanged(context: Context, outputs: Array<AudioDeviceInfo>?) {
        if (!isFlavorSupported()) return
        val appCtx = context.applicationContext
        val matched = selectPreferredUsbOutputDevice(outputs)
        // 冷启动未开启 USB 独占且从未接入任何 USB DAC 时短路返回，实现零后台线程创建
        if (initialized && !_state.value.isPreferenceEnabled && matched == null && activeUsbDeviceInfo == null && !lastUserSpaceActiveFlag) {
            return
        }
        val gen = evaluationGen.incrementAndGet()
        usbSerialExecutor.execute {
            runCatching {
                init(appCtx)
                synchronized(lock) {
                    activeUsbDeviceInfo = matched
                }
                reevaluateSerial(appCtx, expectedGen = gen, allowHotRebind = true, userInitiatedPermission = false)
            }
        }
    }

    fun refreshConnectedDevices(context: Context) {
        if (!isFlavorSupported()) return
        val appCtx = context.applicationContext
        val gen = evaluationGen.incrementAndGet()
        usbSerialExecutor.execute {
            runCatching {
                init(appCtx)
                val am = runCatching {
                    appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                }.getOrNull()
                val outputs = am?.let { runCatching { it.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull() }
                val matched = selectPreferredUsbOutputDevice(outputs)
                synchronized(lock) {
                    activeUsbDeviceInfo = matched
                }
                reevaluateSerial(appCtx, expectedGen = gen, allowHotRebind = false, userInitiatedPermission = false)
            }
        }
    }

    fun onTrackAudioFormatChanged(
        context: Context,
        sampleRateHz: Int,
        media3PcmEncoding: Int
    ) {
        if (!isFlavorSupported()) return
        val safeRate = if (sampleRateHz in 8_000..768_000) sampleRateHz else 0
        val platformEnc = mapMedia3EncodingToPlatformEncoding(media3PcmEncoding)
        val changed = safeRate != lastTrackSampleRateHz || platformEnc != lastTrackPcmEncoding
        lastTrackSampleRateHz = safeRate
        lastTrackPcmEncoding = platformEnc
        val appCtx = context.applicationContext
        val curState = _state.value

        // 当用户态 USB 硬件独占已生效时，UsbRoutingAudioSink.configure() 已在原地无缝切钟，无需重新走全量重绑
        if (curState.isUserSpaceHardwareExclusiveActive) {
            val snap = UsbHostExclusiveSession.snapshot
            val cfg = snap.activeStreamConfig
            val streamActive = cfg?.isSuccess == true
            val dacBits = cfg?.dacBitDepth?.takeIf { it > 0 } ?: curState.dacBitDepth
            val dacSubslot = cfg?.dacSubslotBytes?.takeIf { it > 0 } ?: curState.dacSubslotBytes
            val effRate = cfg?.sampleRateHz?.takeIf { it > 0 } ?: safeRate
            val encLabel = formatDacEncodingLabel(dacBits, dacSubslot, platformEnc)
            _state.update {
                it.copy(
                    isHardwareStreamActive = streamActive,
                    negotiatedSampleRateHz = effRate,
                    negotiatedEncodingLabel = encLabel,
                    trackSampleRateHz = safeRate,
                    trackEncodingLabel = formatPcmEncodingShortLabel(platformEnc),
                    dacBitDepth = dacBits,
                    dacSubslotBytes = dacSubslot,
                    isAsyncFeedbackActive = snap.isAsyncFeedbackActive
                )
            }
            return
        }

        if (!changed) return
        if (curState.isPreferenceEnabled && (activeUsbDeviceInfo != null || curState.connectedUsbDevice != null)) {
            val gen = evaluationGen.incrementAndGet()
            usbSerialExecutor.execute {
                runCatching {
                    init(appCtx)
                    reevaluateSerial(appCtx, expectedGen = gen, allowHotRebind = true, userInitiatedPermission = false)
                }
            }
        } else {
            _state.update {
                it.copy(
                    trackSampleRateHz = safeRate,
                    trackEncodingLabel = formatPcmEncodingShortLabel(platformEnc)
                )
            }
        }
    }

    private fun onUsbHostSessionUpdated(appCtx: Context, snap: com.concept.music.service.usb.UsbHostSessionSnapshot) {
        // reevaluateSerial() 内部主动 closeSession()/ensureSessionForDevice() 引发的同步回调由外层统一收口，绝不自杀式递增 evaluationGen
        if (isInsideReevaluateSerial.get() == true) return
        val cur = _state.value
        // 仅在状态发生实质切换（权限获批/拒绝、或运行时硬件信息刷新）时同步
        val justClaimedOrReleased = snap.isHardwareClaimed != lastUserSpaceActiveFlag
        val permissionChanged = snap.permissionState != cur.permissionState
        if (justClaimedOrReleased || permissionChanged) {
            val gen = evaluationGen.incrementAndGet()
            usbSerialExecutor.execute {
                runCatching {
                    reevaluateSerial(appCtx, expectedGen = gen, allowHotRebind = true, userInitiatedPermission = false)
                }
            }
            return
        }
        if (snap.isHardwareClaimed && cur.isUserSpaceHardwareExclusiveActive) {
            val cfg = snap.activeStreamConfig
            val streamActive = cfg?.isSuccess == true
            val dacBits = cfg?.dacBitDepth?.takeIf { it > 0 } ?: cur.dacBitDepth
            val dacSubslot = cfg?.dacSubslotBytes?.takeIf { it > 0 } ?: cur.dacSubslotBytes
            val effRate = cfg?.sampleRateHz?.takeIf { it > 0 } ?: cur.negotiatedSampleRateHz
            val isLocked = snap.hardwareVolumeMode == UsbHardwareVolumeMode.FIXED_0DB_LOCK
            val volSupported = !isLocked
            val uacLabel = snap.capabilities?.uacVersionLabel.orEmpty().ifBlank { cur.uacVersionLabel.ifBlank { "UAC" } }
            val asyncHint = if (snap.isAsyncFeedbackActive || snap.capabilities?.hasAsyncEndpoint == true) " · 异步时钟" else ""
            _state.update {
                it.copy(
                    isHardwareStreamActive = streamActive,
                    negotiatedSampleRateHz = effRate,
                    negotiatedEncodingLabel = formatDacEncodingLabel(dacBits, dacSubslot, lastTrackPcmEncoding),
                    dacBitDepth = dacBits,
                    dacSubslotBytes = dacSubslot,
                    hardwareVolumeSupported = volSupported,
                    isSoftwareVolumeFallback = snap.isUsingSoftwareVolumeFallback,
                    hardwareVolumeMode = snap.hardwareVolumeMode,
                    volumeFixedFullScale = isLocked,
                    hardwareVolumePercent = snap.hardwareVolumePercent,
                    hardwareVolumeDbLabel = if (volSupported) {
                        UacDescriptorModel.formatUnit256DbLabel(snap.hardwareVolumeUnit256Db)
                    } else "",
                    isAsyncFeedbackActive = snap.isAsyncFeedbackActive,
                    underrunCount = snap.underrunCount,
                    statusReason = if (streamActive) {
                        "用户态 $uacLabel 硬件独占直通已激活$asyncHint，已完全绕过系统重采样与通知混音"
                    } else {
                        "已接管 $uacLabel 硬件接口，开始播放或切歌时自动锁定源码时钟并启动 ISO 推流"
                    }
                )
            }
        }
    }

    private fun onUsbHostDeviceAttached(appCtx: Context) {
        if (!isFlavorSupported()) return
        val gen = evaluationGen.incrementAndGet()
        usbSerialExecutor.execute {
            runCatching {
                init(appCtx)
                val am = runCatching {
                    appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                }.getOrNull()
                val outputs = am?.let { runCatching { it.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull() }
                synchronized(lock) {
                    activeUsbDeviceInfo = selectPreferredUsbOutputDevice(outputs)
                }
                reevaluateSerial(appCtx, expectedGen = gen, allowHotRebind = true, userInitiatedPermission = false)
            }
        }
    }

    /**
     * 通过 `USBDEVFS_CONNECT` 将 USB DAC 归还内核 `snd-usb-audio` 后，在后台串行线程短等待系统
     * AudioFlinger 完成 USB 声卡重新枚举（最多 900ms，每 60ms 探测一次，新事件到达立即中断），
     * 防止刚归还驱动就立刻 `rebind` 导致声音短暂切到手机外放扬声器漏音。
     */
    private fun awaitKernelUsbAudioDeviceReady(
        am: AudioManager?,
        expectedGen: Long,
        maxWaitMs: Long = 900L
    ): AudioDeviceInfo? {
        if (am == null) return null
        // 使用单调时钟防墙钟/NTP 回拨导致超长等待
        val nowMono = { runCatching { android.os.SystemClock.elapsedRealtime() }.getOrElse { System.nanoTime() / 1_000_000L } }
        val deadline = nowMono() + maxWaitMs
        while (evaluationGen.get() == expectedGen) {
            val outputs = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull()
            val matched = selectPreferredUsbOutputDevice(outputs)
            if (matched != null) return matched
            val remain = deadline - nowMono()
            if (remain <= 0L) break
            runCatching { Thread.sleep(minOf(60L, remain)) }
        }
        return null
    }

    private fun onUsbHostStreamConfigureFailed(
        appCtx: Context,
        reason: String
    ) {
        val gen = evaluationGen.incrementAndGet()
        pendingAudioTrackRebind.set(true)
        usbSerialExecutor.execute {
            runCatching {
                lastUserSpaceActiveFlag = false
                val am = runCatching {
                    appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                }.getOrNull()
                // 等待内核 snd-usb-audio 重新向 AudioFlinger 注册，绝不在空窗期切到手机外放漏音
                val matched = awaitKernelUsbAudioDeviceReady(am, expectedGen = gen, maxWaitMs = 900L)
                if (evaluationGen.get() != gen) return@runCatching
                synchronized(lock) {
                    activeUsbDeviceInfo = matched
                }
                _state.update { cur ->
                    cur.copy(
                        activeMode = if (matched != null) UsbExclusiveActiveMode.USB_DIRECT_FALLBACK else UsbExclusiveActiveMode.INACTIVE,
                        isHardwareStreamActive = false,
                        isSoftwareVolumeFallback = false,
                        hardwareVolumeSupported = false,
                        hardwareVolumeDbLabel = "",
                        statusReason = reason
                    )
                }
                AudioEffectManager.setUsbExclusiveHardwareBypass(matched != null)
                val shouldRebind = pendingAudioTrackRebind.getAndSet(false)
                onRoutingStateChanged?.invoke(matched, matched != null, shouldRebind)
            }
        }
    }

    private fun onUsbHostHardwareDetached(appCtx: Context, deviceName: String, wasActive: Boolean) {
        val gen = evaluationGen.incrementAndGet()
        if (wasActive) {
            onUsbHostDetachedPauseRequested?.invoke(deviceName, true)
        }
        usbSerialExecutor.execute {
            runCatching {
                val am = runCatching {
                    appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                }.getOrNull()
                val outputs = am?.let { runCatching { it.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull() }
                synchronized(lock) {
                    activeUsbDeviceInfo = selectPreferredUsbOutputDevice(outputs)
                }
                reevaluateSerial(appCtx, expectedGen = gen, allowHotRebind = wasActive, userInitiatedPermission = false)
            }
        }
    }

    fun releaseAndClear(context: Context?) {
        if (!isFlavorSupported()) return
        val appCtx = context?.applicationContext
        evaluationGen.incrementAndGet()
        pendingAudioTrackRebind.set(false)
        val prevMixerDevice: AudioDeviceInfo?
        synchronized(lock) {
            prevMixerDevice = appliedMixerDeviceInfo
            appliedMixerDeviceInfo = null
            appliedMixerSignature = ""
            activeUsbDeviceInfo = null
            lastTrackSampleRateHz = 0
            lastTrackPcmEncoding = AudioFormat.ENCODING_INVALID
            lastUserSpaceActiveFlag = false
        }
        // 异步排空原生会话关闭与 USBDEVFS_CONNECT 归还，绝不在主线程 PlaybackService.onDestroy() 中同步等待 USB 控制锁
        val shouldAsyncClose = UsbHostExclusiveSession.isSessionOpenAndReady() || prevMixerDevice != null
        if (shouldAsyncClose) {
            usbSerialExecutor.execute {
                runCatching { UsbHostExclusiveSession.closeSession(isDetached = false) }
            }
        }
        _state.update {
            it.copy(
                connectedUsbDevice = null,
                activeMode = UsbExclusiveActiveMode.INACTIVE,
                isHardwareStreamActive = false,
                permissionState = UsbPermissionState.NOT_NEEDED,
                uacVersionLabel = "",
                hardwareVolumeSupported = false,
                isSoftwareVolumeFallback = false,
                hardwareVolumeDbLabel = "",
                dacBitDepth = 0,
                dacSubslotBytes = 0,
                isAsyncFeedbackActive = false,
                underrunCount = 0L,
                negotiatedSampleRateHz = 0,
                negotiatedEncodingLabel = "",
                isDspBypassedByUsb = false
            )
        }
        AudioEffectManager.setUsbExclusiveHardwareBypass(false)
        onRoutingStateChanged?.invoke(null, false, false)
        if (appCtx != null && prevMixerDevice != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            usbSerialExecutor.execute {
                val am = runCatching {
                    appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                }.getOrNull()
                if (am != null) {
                    Api34UsbMixerBridge.clearPreferredMixer(am, prevMixerDevice)
                }
            }
        }
    }

    private fun selectPreferredUsbOutputDevice(outputs: Array<AudioDeviceInfo>?): AudioDeviceInfo? {
        if (outputs.isNullOrEmpty()) return null
        val usbSinks = outputs.filter { it.isSink && isUsbAudioOutputDeviceType(it.type) }
        if (usbSinks.isEmpty()) return null
        return usbSinks.firstOrNull { it.type == AudioDeviceInfo.TYPE_USB_DEVICE } ?: usbSinks.first()
    }

    /**
     * 严格运行在 `usbSerialExecutor` 单线程中：
     * - 统筹协调「路线 B 用户态 USB 硬件独占」与「系统音频直连」双模式；
     * - 在剥离内核 `snd-usb-audio` 驱动期间，依据 `UsbManager` 物理设备列表识别连接状态，绝不因 ALSA 节点卸载误判拔出；
     * - 严格执行「先 `_state.update` 发布最新态，再更新 DSP 旁路与 `onRoutingStateChanged` 回调」。
     */
    private fun reevaluateSerial(
        appCtx: Context,
        expectedGen: Long,
        allowHotRebind: Boolean,
        userInitiatedPermission: Boolean
    ) {
        if (!isFlavorSupported() || evaluationGen.get() != expectedGen) return
        val am = runCatching {
            appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        }.getOrNull()

        var mutableAudioDevice: AudioDeviceInfo?
        val previousMixerDevice: AudioDeviceInfo?
        val previousSignature: String
        synchronized(lock) {
            mutableAudioDevice = activeUsbDeviceInfo
            previousMixerDevice = appliedMixerDeviceInfo
            previousSignature = appliedMixerSignature
        }

        val stSnapshot = _state.value
        val prefEnabled = stSnapshot.isPreferenceEnabled
        val engineMode = stSnapshot.engineMode
        val trackRate = lastTrackSampleRateHz
        val trackEnc = lastTrackPcmEncoding
        val wantUserSpaceHardware = prefEnabled && engineMode == UsbExclusiveEngineMode.HARDWARE_EXCLUSIVE

        val usbHostDevice = if (isFlavorSupported()) {
            UsbHostExclusiveSession.findConnectedUsbAudioDac(appCtx)
        } else null

        val wasUserSpaceActive = lastUserSpaceActiveFlag
        val isHardwareCircuitBroken = usbHostDevice != null &&
            !userInitiatedPermission &&
            UsbHostExclusiveSession.isDeviceCircuitBroken(usbHostDevice.deviceId)
        val isTrackRateUnsupportedByHardware = usbHostDevice != null &&
            !userInitiatedPermission &&
            trackRate > 0 &&
            UsbHostExclusiveSession.isSampleRateKnownUnsupported(usbHostDevice.deviceId, trackRate)
        val allowHardwareTakeoverNow = wantUserSpaceHardware &&
            usbHostDevice != null &&
            !isHardwareCircuitBroken &&
            !isTrackRateUnsupportedByHardware

        // 若关闭开关、切换为系统直连模式、物理 USB 设备已拔出、或当前触发熔断/采样率不支持，
        // 立即归还用户态 USB 硬件并重绑内核 snd-usb-audio
        isInsideReevaluateSerial.set(true)
        try {
            if (!allowHardwareTakeoverNow) {
                if (UsbHostExclusiveSession.isSessionOpenAndReady() || wasUserSpaceActive) {
                    UsbHostExclusiveSession.closeSession(isDetached = usbHostDevice == null)
                    lastUserSpaceActiveFlag = false
                    pendingAudioTrackRebind.set(true)
                    // 物理设备仍在连接状态时，等待内核 snd-usb-audio 重新上线后再重绑，杜绝切换瞬间外放漏音
                    if (usbHostDevice != null && mutableAudioDevice == null) {
                        val restored = awaitKernelUsbAudioDeviceReady(am, expectedGen = expectedGen, maxWaitMs = 900L)
                        if (evaluationGen.get() != expectedGen) return
                        if (restored != null) {
                            mutableAudioDevice = restored
                            synchronized(lock) { activeUsbDeviceInfo = restored }
                        }
                    }
                }
            }

            // 若即将切入用户态硬件独占且设备已接入（且未触发熔断）：先清理旧 API 34 系统混音偏好，再走 UsbManager 授权与原生接管
            if (allowHardwareTakeoverNow && usbHostDevice != null) {
                if (am != null && previousMixerDevice != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    Api34UsbMixerBridge.clearPreferredMixer(am, previousMixerDevice)
                    synchronized(lock) {
                        appliedMixerDeviceInfo = null
                        appliedMixerSignature = ""
                    }
                }
                if (!UsbHostExclusiveSession.isSessionOpenAndReady()) {
                    onBeforeClaimUsbHostHardware?.invoke()
                }
                val hostSnap = UsbHostExclusiveSession.ensureSessionForDevice(
                    context = appCtx,
                    device = usbHostDevice,
                    requestPermissionIfMissing = true,
                    userInitiated = userInitiatedPermission
                )
                val transitionedToClaimed = hostSnap.isHardwareClaimed && !wasUserSpaceActive
                // 先记录状态迁移的粘性重绑标志，即使此时被 USBDEVFS_DISCONNECT 触发的 AudioDeviceCallback 递增 evaluationGen 也不丢重绑！
                if (transitionedToClaimed) {
                    pendingAudioTrackRebind.set(true)
                }
                if (evaluationGen.get() != expectedGen) {
                    // 若期间已被 releaseAndClear() 终止而本次刚新占领了硬件，必须立即归还防内核驱动失联
                    if (transitionedToClaimed && _state.value.connectedUsbDevice == null && !lastUserSpaceActiveFlag && !_state.value.isPreferenceEnabled) {
                        UsbHostExclusiveSession.closeSession(isDetached = false)
                    }
                    return
                }

                if (hostSnap.isHardwareClaimed) {
                    val caps = hostSnap.capabilities
                    val cfg = hostSnap.activeStreamConfig
                    val streamActive = cfg?.isSuccess == true
                    val hwRates = caps?.supportedSampleRates.orEmpty()
                    val dacBits = cfg?.dacBitDepth?.takeIf { it > 0 } ?: (caps?.maxBitDepth ?: 24)
                    val dacSubslot = cfg?.dacSubslotBytes?.takeIf { it > 0 } ?: if (dacBits > 16) 4 else 2
                    val effRate = cfg?.sampleRateHz?.takeIf { it > 0 }
                        ?: trackRate.takeIf { it > 0 }
                        ?: hwRates.firstOrNull { it == 48_000 }
                        ?: hwRates.firstOrNull()
                        ?: 48_000
                    val isLocked = hostSnap.hardwareVolumeMode == UsbHardwareVolumeMode.FIXED_0DB_LOCK
                    val volSupported = !isLocked
                    val uacLabel = caps?.uacVersionLabel.orEmpty().ifBlank { "UAC" }
                    val asyncHint = if (hostSnap.isAsyncFeedbackActive || caps?.hasAsyncEndpoint == true) " · 异步时钟" else ""
                    val swFallbackHint = if (hostSnap.isUsingSoftwareVolumeFallback && hostSnap.hardwareVolumeMode == UsbHardwareVolumeMode.AUTO_HARDWARE) {
                        "（该 DAC 无硬件音量寄存器，已自动启用 64-bit 软件防炸耳调音）"
                    } else ""
                    val deviceSnapshot = UsbDacDeviceSnapshot(
                        deviceId = hostSnap.detectedDeviceId,
                        productName = hostSnap.detectedDeviceName.ifBlank { "USB DAC 设备" },
                        deviceType = AudioDeviceInfo.TYPE_USB_DEVICE,
                        supportedSampleRates = hwRates,
                        supportedEncodings = listOf(AudioFormat.ENCODING_PCM_24BIT_PACKED, AudioFormat.ENCODING_PCM_32BIT),
                        supportsHardwareBitPerfect = true
                    )
                    lastUserSpaceActiveFlag = true

                    _state.update {
                        it.copy(
                            connectedUsbDevice = deviceSnapshot,
                            activeMode = UsbExclusiveActiveMode.USB_HOST_UAC_EXCLUSIVE,
                            isHardwareStreamActive = streamActive,
                            permissionState = UsbPermissionState.GRANTED,
                            uacVersionLabel = uacLabel,
                            hardwareVolumeSupported = volSupported,
                            isSoftwareVolumeFallback = hostSnap.isUsingSoftwareVolumeFallback,
                            hardwareVolumeMode = hostSnap.hardwareVolumeMode,
                            volumeFixedFullScale = isLocked,
                            hardwareVolumePercent = hostSnap.hardwareVolumePercent,
                            hardwareVolumeDbLabel = if (volSupported) {
                                UacDescriptorModel.formatUnit256DbLabel(hostSnap.hardwareVolumeUnit256Db)
                            } else "",
                            dacBitDepth = dacBits,
                            dacSubslotBytes = dacSubslot,
                            isAsyncFeedbackActive = hostSnap.isAsyncFeedbackActive || caps?.hasAsyncEndpoint == true,
                            underrunCount = hostSnap.underrunCount,
                            negotiatedSampleRateHz = effRate,
                            negotiatedEncodingLabel = formatDacEncodingLabel(dacBits, dacSubslot, trackEnc),
                            trackSampleRateHz = trackRate,
                            trackEncodingLabel = formatPcmEncodingShortLabel(trackEnc),
                            statusReason = if (streamActive) {
                                "用户态 $uacLabel 硬件独占直通已激活$asyncHint，已完全绕过系统重采样与通知混音$swFallbackHint"
                            } else {
                                "已接管 $uacLabel 硬件接口，开始播放或切歌时自动锁定源码时钟并启动 ISO 推流$swFallbackHint"
                            },
                            isDspBypassedByUsb = true
                        )
                    }
                    AudioEffectManager.setUsbExclusiveHardwareBypass(true)
                    // 发生真实硬件占领迁移时绝不被 allowHotRebind=false 压制重绑，避免内核已剥离但 ExoPlayer 仍滞留旧 DefaultAudioSink
                    val shouldRebind = if (allowHotRebind || transitionedToClaimed) pendingAudioTrackRebind.getAndSet(false) else false
                    onRoutingStateChanged?.invoke(null, true, shouldRebind)
                    return
                }
            }
        } finally {
            isInsideReevaluateSerial.set(false)
        }
        val currentAudioDevice: AudioDeviceInfo? = mutableAudioDevice
        if (allowHardwareTakeoverNow && usbHostDevice != null) {
            val hostSnap = UsbHostExclusiveSession.snapshot

            // 未完成硬件独占（等待授权 / 用户拒绝 / 非标准设备失败）：保持可见状态，若有系统 AudioDevice 则临时以系统直连兜底不断播
            val devName = hostSnap.detectedDeviceName.ifBlank {
                runCatching { currentAudioDevice?.productName?.toString()?.trim().orEmpty() }.getOrDefault("")
                    .ifBlank { "USB DAC 设备" }
            }
            val fallbackSnapshot = UsbDacDeviceSnapshot(
                deviceId = currentAudioDevice?.id ?: hostSnap.detectedDeviceId,
                productName = devName,
                deviceType = currentAudioDevice?.type ?: AudioDeviceInfo.TYPE_USB_DEVICE,
                supportedSampleRates = runCatching {
                    currentAudioDevice?.sampleRates?.toList()?.filter { it > 0 }?.distinct()?.sorted().orEmpty()
                }.getOrDefault(emptyList()),
                supportedEncodings = runCatching { currentAudioDevice?.encodings?.toList()?.distinct().orEmpty() }
                    .getOrDefault(emptyList()),
                supportsHardwareBitPerfect = false
            )
            val fallbackMode = if (currentAudioDevice != null) {
                UsbExclusiveActiveMode.USB_DIRECT_FALLBACK
            } else {
                UsbExclusiveActiveMode.INACTIVE
            }
            val effectiveTrackRate = trackRate.takeIf { it > 0 } ?: 48_000
            val effectiveTrackEnc = trackEnc.takeIf { it != AudioFormat.ENCODING_INVALID } ?: AudioFormat.ENCODING_PCM_16BIT
            _state.update {
                it.copy(
                    connectedUsbDevice = fallbackSnapshot,
                    activeMode = fallbackMode,
                    permissionState = hostSnap.permissionState,
                    uacVersionLabel = "",
                    hardwareVolumeSupported = false,
                    isSoftwareVolumeFallback = false,
                    hardwareVolumeDbLabel = "",
                    dacBitDepth = 0,
                    dacSubslotBytes = 0,
                    isAsyncFeedbackActive = false,
                    underrunCount = 0L,
                    negotiatedSampleRateHz = if (fallbackMode != UsbExclusiveActiveMode.INACTIVE) effectiveTrackRate else 0,
                    negotiatedEncodingLabel = if (fallbackMode != UsbExclusiveActiveMode.INACTIVE) {
                        formatPcmEncodingShortLabel(effectiveTrackEnc)
                    } else "",
                    trackSampleRateHz = trackRate,
                    trackEncodingLabel = formatPcmEncodingShortLabel(trackEnc),
                    statusReason = hostSnap.lastErrorReason.ifBlank {
                        "等待授权访问 $devName 以启用真·硬件独占（当前暂走系统音频直连）"
                    },
                    isDspBypassedByUsb = fallbackMode != UsbExclusiveActiveMode.INACTIVE
                )
            }
            AudioEffectManager.setUsbExclusiveHardwareBypass(fallbackMode != UsbExclusiveActiveMode.INACTIVE)
            if (wasUserSpaceActive) {
                pendingAudioTrackRebind.set(true)
            }
            val shouldRebind = if (allowHotRebind) pendingAudioTrackRebind.getAndSet(false) else false
            onRoutingStateChanged?.invoke(
                currentAudioDevice,
                fallbackMode != UsbExclusiveActiveMode.INACTIVE,
                shouldRebind
            )
            return
        }

        // --- 非用户态硬件独占路径（未开启 / 系统直连模式 / 无 USB Host 音频设备） ---
        var clearedOldMixer = false
        if (am != null &&
            previousMixerDevice != null &&
            (!prefEnabled || currentAudioDevice == null || previousMixerDevice.id != currentAudioDevice.id) &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        ) {
            Api34UsbMixerBridge.clearPreferredMixer(am, previousMixerDevice)
            clearedOldMixer = true
            synchronized(lock) {
                if (appliedMixerDeviceInfo?.id == previousMixerDevice.id) {
                    appliedMixerDeviceInfo = null
                    appliedMixerSignature = ""
                }
            }
        }

        if (evaluationGen.get() != expectedGen) return

        // 未接入任何 USB DAC（既无 AudioDeviceInfo 也无 UsbDevice）
        if (currentAudioDevice == null && usbHostDevice == null) {
            _state.update {
                it.copy(
                    connectedUsbDevice = null,
                    activeMode = UsbExclusiveActiveMode.INACTIVE,
                    permissionState = UsbPermissionState.NOT_NEEDED,
                    uacVersionLabel = "",
                    hardwareVolumeSupported = false,
                    isSoftwareVolumeFallback = false,
                    hardwareVolumeDbLabel = "",
                    dacBitDepth = 0,
                    dacSubslotBytes = 0,
                    isAsyncFeedbackActive = false,
                    underrunCount = 0L,
                    negotiatedSampleRateHz = 0,
                    negotiatedEncodingLabel = "",
                    trackSampleRateHz = trackRate,
                    trackEncodingLabel = formatPcmEncodingShortLabel(trackEnc),
                    statusReason = if (prefEnabled) "已开启，接入 USB DAC / 小尾巴后自动接管" else "未检测到外接 USB 音频设备",
                    isDspBypassedByUsb = false
                )
            }
            AudioEffectManager.setUsbExclusiveHardwareBypass(false)
            if (clearedOldMixer || wasUserSpaceActive) {
                pendingAudioTrackRebind.set(true)
            }
            val shouldRebind = if (allowHotRebind) pendingAudioTrackRebind.getAndSet(false) else false
            onRoutingStateChanged?.invoke(null, false, shouldRebind)
            return
        }

        val candidates = if (am != null && currentAudioDevice != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            Api34UsbMixerBridge.queryCandidates(am, currentAudioDevice)
        } else {
            emptyList()
        }
        if (evaluationGen.get() != expectedGen) return

        val hasHardwareBitPerfect = candidates.any { it.isBitPerfect } || usbHostDevice != null
        val hwRates = runCatching {
            currentAudioDevice?.sampleRates?.toList()?.filter { it > 0 }?.distinct()?.sorted().orEmpty()
        }.getOrDefault(emptyList())
        val hwEncodings = runCatching { currentAudioDevice?.encodings?.toList()?.distinct().orEmpty() }
            .getOrDefault(emptyList())
        val deviceName = runCatching { currentAudioDevice?.productName?.toString()?.trim().orEmpty() }
            .getOrDefault("")
            .ifBlank { usbHostDevice?.let { UsbHostExclusiveSession.resolveUsbDeviceDisplayName(it) }.orEmpty() }
            .ifBlank { if (currentAudioDevice?.type == AudioDeviceInfo.TYPE_USB_DEVICE) "USB DAC 设备" else "USB 耳机" }

        val deviceSnapshot = UsbDacDeviceSnapshot(
            deviceId = currentAudioDevice?.id ?: (usbHostDevice?.deviceId ?: 0),
            productName = deviceName,
            deviceType = currentAudioDevice?.type ?: AudioDeviceInfo.TYPE_USB_DEVICE,
            supportedSampleRates = hwRates,
            supportedEncodings = hwEncodings,
            supportsHardwareBitPerfect = hasHardwareBitPerfect
        )

        if (!prefEnabled) {
            _state.update {
                it.copy(
                    connectedUsbDevice = deviceSnapshot,
                    activeMode = UsbExclusiveActiveMode.INACTIVE,
                    permissionState = UsbPermissionState.NOT_NEEDED,
                    uacVersionLabel = "",
                    hardwareVolumeSupported = false,
                    isSoftwareVolumeFallback = false,
                    hardwareVolumeDbLabel = "",
                    dacBitDepth = 0,
                    dacSubslotBytes = 0,
                    isAsyncFeedbackActive = false,
                    underrunCount = 0L,
                    negotiatedSampleRateHz = 0,
                    negotiatedEncodingLabel = "",
                    trackSampleRateHz = trackRate,
                    trackEncodingLabel = formatPcmEncodingShortLabel(trackEnc),
                    statusReason = "已识别外接 USB DAC「$deviceName」，开启开关即可启用硬件直管独占或系统直连",
                    isDspBypassedByUsb = false
                )
            }
            AudioEffectManager.setUsbExclusiveHardwareBypass(false)
            if (clearedOldMixer || wasUserSpaceActive) {
                pendingAudioTrackRebind.set(true)
            }
            val shouldRebind = if (allowHotRebind) pendingAudioTrackRebind.getAndSet(false) else false
            onRoutingStateChanged?.invoke(null, false, shouldRebind)
            return
        }

        // SYSTEM_DIRECT_ONLY 模式（或无 UsbDevice 句柄时的系统路由直连）
        val effectiveTrackRate = trackRate.takeIf { it > 0 } ?: 48_000
        val effectiveTrackEnc = trackEnc.takeIf { it != AudioFormat.ENCODING_INVALID } ?: AudioFormat.ENCODING_PCM_16BIT
        val selection = resolveBestUsbMixerSelection(
            sdkInt = Build.VERSION.SDK_INT,
            candidates = candidates,
            trackSampleRateHz = effectiveTrackRate,
            trackPcmEncoding = effectiveTrackEnc
        )

        var appliedMode = selection.mode
        var appliedRate = selection.negotiatedSampleRateHz
        var appliedEnc = selection.negotiatedEncoding
        var appliedReason = when {
            isTrackRateUnsupportedByHardware ->
                "当前曲目采样率 (${formatSampleRateShortLabel(trackRate)}) 不在该 DAC 硬件原生支持列表内，已暂走系统直连防变调（切换至支持采样率曲目将自动恢复硬件独占）"
            isHardwareCircuitBroken ->
                "当前 USB DAC 硬件独占切流曾失败，已自动回退系统直连确保稳定出声（重新插拔或重开开关可再次尝试硬件独占）"
            engineMode == UsbExclusiveEngineMode.SYSTEM_DIRECT_ONLY -> {
                if (appliedMode == UsbExclusiveActiveMode.BIT_PERFECT_API34) {
                    "当前为「系统直连」模式：Android 14+ 系统 Bit-Perfect 已生效并自动旁路软件音效"
                } else {
                    "当前为「系统直连（保留通知音）」模式：保留来电/微信提示音，已自动旁路软件音效"
                }
            }
            else -> selection.reason
        }
        var mixerBindingChanged = false

        if (am != null &&
            currentAudioDevice != null &&
            selection.selectedCandidate != null &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        ) {
            val cand = selection.selectedCandidate
            val nextSig = "${currentAudioDevice.id}_${cand.sampleRateHz}_${cand.encoding}_${cand.channelMask}_${cand.isBitPerfect}"
            if (nextSig != previousSignature) {
                val appliedOk = Api34UsbMixerBridge.applyPreferredMixer(am, currentAudioDevice, cand)
                if (appliedOk) {
                    synchronized(lock) {
                        appliedMixerDeviceInfo = currentAudioDevice
                        appliedMixerSignature = nextSig
                    }
                    mixerBindingChanged = true
                } else if (appliedMode == UsbExclusiveActiveMode.BIT_PERFECT_API34) {
                    appliedMode = UsbExclusiveActiveMode.USB_DIRECT_FALLBACK
                    appliedRate = effectiveTrackRate
                    appliedEnc = effectiveTrackEnc
                    appliedReason = "系统拒绝切换 Bit-Perfect 混音器，已自动回退至 USB 系统直连"
                }
            }
        }

        if (evaluationGen.get() != expectedGen) return

        _state.update {
            it.copy(
                connectedUsbDevice = deviceSnapshot,
                activeMode = appliedMode,
                permissionState = UsbPermissionState.NOT_NEEDED,
                uacVersionLabel = "",
                hardwareVolumeSupported = false,
                isSoftwareVolumeFallback = false,
                hardwareVolumeDbLabel = "",
                dacBitDepth = 0,
                dacSubslotBytes = 0,
                isAsyncFeedbackActive = false,
                underrunCount = 0L,
                negotiatedSampleRateHz = appliedRate,
                negotiatedEncodingLabel = formatPcmEncodingShortLabel(appliedEnc),
                trackSampleRateHz = trackRate,
                trackEncodingLabel = formatPcmEncodingShortLabel(trackEnc),
                statusReason = appliedReason,
                isDspBypassedByUsb = true
            )
        }
        AudioEffectManager.setUsbExclusiveHardwareBypass(true)
        if (mixerBindingChanged || wasUserSpaceActive) {
            pendingAudioTrackRebind.set(true)
        }
        val shouldRebind = if (allowHotRebind) pendingAudioTrackRebind.getAndSet(false) else false
        onRoutingStateChanged?.invoke(
            currentAudioDevice,
            true,
            shouldRebind
        )
    }

    internal fun markPendingRebindForTest() {
        pendingAudioTrackRebind.set(true)
    }

    internal fun hasPendingRebindForTest(): Boolean = pendingAudioTrackRebind.get()

    internal fun resetForTest() {
        evaluationGen.incrementAndGet()
        pendingAudioTrackRebind.set(false)
        synchronized(lock) {
            activeUsbDeviceInfo = null
            appliedMixerDeviceInfo = null
            appliedMixerSignature = ""
            lastTrackSampleRateHz = 0
            lastTrackPcmEncoding = AudioFormat.ENCODING_INVALID
            lastUserSpaceActiveFlag = false
        }
        UsbHostExclusiveSession.resetForTest()
        _state.value = UsbExclusiveAudioState(isSupportedOnFlavor = isFlavorSupported())
        AudioEffectManager.setUsbExclusiveHardwareBypass(false)
    }

    internal fun resolveBestUsbMixerSelection(
        sdkInt: Int,
        candidates: List<UsbMixerCandidate>,
        trackSampleRateHz: Int,
        trackPcmEncoding: Int
    ): UsbMixerSelection {
        val targetRate = trackSampleRateHz.takeIf { it > 0 } ?: 48_000
        val targetEnc = trackPcmEncoding.takeIf { it != AudioFormat.ENCODING_INVALID } ?: AudioFormat.ENCODING_PCM_16BIT

        if (sdkInt < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return UsbMixerSelection(
                mode = UsbExclusiveActiveMode.USB_DIRECT_FALLBACK,
                selectedCandidate = null,
                negotiatedSampleRateHz = targetRate,
                negotiatedEncoding = targetEnc,
                reason = "当前系统低于 Android 14（原生 Bit-Perfect 需 Android 14+），已启用 USB 专属直连路由并旁路软件音效"
            )
        }

        val bitPerfectPool = candidates.filter { it.isBitPerfect }
        if (bitPerfectPool.isNotEmpty()) {
            val best = pickBestCandidateForTrack(bitPerfectPool, targetRate, targetEnc)
            return UsbMixerSelection(
                mode = UsbExclusiveActiveMode.BIT_PERFECT_API34,
                selectedCandidate = best,
                negotiatedSampleRateHz = best.sampleRateHz,
                negotiatedEncoding = best.encoding,
                reason = "Android 14+ 原生 Bit-Perfect 源码独占已生效，已自动旁路系统混音与软件音效"
            )
        }

        val fallbackCandidate = if (candidates.isNotEmpty()) {
            pickBestCandidateForTrack(candidates, targetRate, targetEnc)
        } else null

        return UsbMixerSelection(
            mode = UsbExclusiveActiveMode.USB_DIRECT_FALLBACK,
            selectedCandidate = fallbackCandidate,
            negotiatedSampleRateHz = fallbackCandidate?.sampleRateHz ?: targetRate,
            negotiatedEncoding = fallbackCandidate?.encoding ?: targetEnc,
            reason = "当前设备音频 HAL 未开放 Bit-Perfect 独占模式，已启用 USB 专属直连路由并自动旁路软件音效"
        )
    }

    private fun pickBestCandidateForTrack(
        pool: List<UsbMixerCandidate>,
        targetRate: Int,
        targetEnc: Int
    ): UsbMixerCandidate {
        return pool.sortedWith(
            compareByDescending<UsbMixerCandidate> {
                it.channelMask == AudioFormat.CHANNEL_OUT_STEREO || it.channelMask == 0
            }
                .thenByDescending { it.sampleRateHz == targetRate && it.encoding == targetEnc }
                .thenByDescending { it.sampleRateHz == targetRate }
                .thenByDescending {
                    it.sampleRateHz >= targetRate &&
                        targetRate > 0 &&
                        (it.sampleRateHz % targetRate == 0)
                }
                .thenByDescending { it.sampleRateHz >= targetRate }
                .thenBy { abs(it.sampleRateHz - targetRate) }
                .thenByDescending { encodingQualityRank(it.encoding) }
                .thenByDescending { it.sampleRateHz }
        ).first()
    }

    private fun encodingQualityRank(encoding: Int): Int = when (encoding) {
        AudioFormat.ENCODING_PCM_32BIT -> 5
        AudioFormat.ENCODING_PCM_FLOAT -> 4
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> 3
        AudioFormat.ENCODING_PCM_16BIT -> 2
        else -> 1
    }

    internal fun mapMedia3EncodingToPlatformEncoding(media3Encoding: Int): Int = when (media3Encoding) {
        C.ENCODING_PCM_16BIT -> AudioFormat.ENCODING_PCM_16BIT
        C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> AudioFormat.ENCODING_PCM_24BIT_PACKED
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN -> AudioFormat.ENCODING_PCM_32BIT
        C.ENCODING_PCM_FLOAT -> AudioFormat.ENCODING_PCM_FLOAT
        else -> AudioFormat.ENCODING_INVALID
    }

    internal fun formatPcmEncodingShortLabel(encoding: Int): String = when (encoding) {
        AudioFormat.ENCODING_PCM_16BIT -> "16-bit"
        AudioFormat.ENCODING_PCM_24BIT_PACKED -> "24-bit"
        AudioFormat.ENCODING_PCM_32BIT -> "32-bit"
        AudioFormat.ENCODING_PCM_FLOAT -> "24/32-bit Float"
        else -> ""
    }

    internal fun formatDacEncodingLabel(dacBitDepth: Int, dacSubslotBytes: Int, trackPlatformEnc: Int): String {
        if (dacBitDepth <= 0) return formatPcmEncodingShortLabel(trackPlatformEnc)
        val containerBits = dacSubslotBytes * 8
        return if (containerBits > dacBitDepth && containerBits in setOf(24, 32)) {
            "${dacBitDepth}-bit → ${containerBits}-bit"
        } else {
            "${dacBitDepth}-bit"
        }
    }

    internal fun formatSampleRateShortLabel(sampleRateHz: Int): String {
        if (sampleRateHz <= 0) return ""
        return if (sampleRateHz % 1000 == 0) {
            "${sampleRateHz / 1000}kHz"
        } else {
            String.format(Locale.US, "%.1fkHz", sampleRateHz / 1000.0)
        }
    }

    internal fun buildPlayerTopBarSlice(state: UsbExclusiveAudioState, isEnglish: Boolean): UsbPlayerTopBarUiSlice {
        val show = state.shouldShowPlayerTopBarCapsule
        return UsbPlayerTopBarUiSlice(
            shouldShowCapsule = show,
            activeMode = state.activeMode,
            isWaitingOrDeniedUsbPermission = state.isWaitingOrDeniedUsbPermission,
            capsuleText = if (show) buildPlayerTopBarCapsuleText(state, isEnglish) else "",
            deviceName = if (show) state.connectedUsbDevice?.productName.orEmpty().ifBlank { "USB DAC" } else "",
            statusReason = if (show) state.statusReason else ""
        )
    }

    internal fun buildPlayerTopBarCapsuleText(state: UsbExclusiveAudioState, isEnglish: Boolean): String {
        if (state.isWaitingOrDeniedUsbPermission && !state.isUserSpaceHardwareExclusiveActive) {
            return if (isEnglish) "USB Auth Needed" else "待授权 USB"
        }
        val rateText = formatSampleRateShortLabel(state.negotiatedSampleRateHz.takeIf { it > 0 } ?: state.trackSampleRateHz)
        val prefix = when (state.activeMode) {
            UsbExclusiveActiveMode.USB_HOST_UAC_EXCLUSIVE -> {
                if (!state.isHardwareStreamActive) {
                    if (isEnglish) "USB Ready" else "USB 待播切钟"
                } else {
                    val uac = state.uacVersionLabel.replace(" ", "")
                    if (isEnglish) {
                        if (uac.isNotBlank()) "USB $uac" else "USB Exclusive"
                    } else {
                        "USB 硬件独占"
                    }
                }
            }
            UsbExclusiveActiveMode.BIT_PERFECT_API34 -> if (isEnglish) "USB Bit-Perfect" else "USB 独占"
            UsbExclusiveActiveMode.USB_DIRECT_FALLBACK -> if (isEnglish) "USB Direct" else "USB 直连"
            UsbExclusiveActiveMode.INACTIVE -> ""
        }
        return if (rateText.isNotBlank() && prefix.isNotBlank()) "$prefix · $rateText" else prefix
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private object Api34UsbMixerBridge {
        private fun mediaAudioAttributes(): PlatformAudioAttributes =
            PlatformAudioAttributes.Builder()
                .setUsage(PlatformAudioAttributes.USAGE_MEDIA)
                .setContentType(PlatformAudioAttributes.CONTENT_TYPE_MUSIC)
                .build()

        fun queryCandidates(am: AudioManager, device: AudioDeviceInfo): List<UsbMixerCandidate> {
            return runCatching {
                am.getSupportedMixerAttributes(device).mapNotNull { attr ->
                    val fmt = attr.format
                    if (fmt.sampleRate <= 0) return@mapNotNull null
                    UsbMixerCandidate(
                        sampleRateHz = fmt.sampleRate,
                        encoding = fmt.encoding,
                        channelMask = fmt.channelMask,
                        isBitPerfect = attr.mixerBehavior == AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT
                    )
                }
            }.getOrDefault(emptyList())
        }

        fun applyPreferredMixer(
            am: AudioManager,
            device: AudioDeviceInfo,
            candidate: UsbMixerCandidate
        ): Boolean {
            return runCatching {
                val fmt = AudioFormat.Builder()
                    .setSampleRate(candidate.sampleRateHz)
                    .setEncoding(candidate.encoding)
                    .setChannelMask(
                        candidate.channelMask.takeIf { it != 0 } ?: AudioFormat.CHANNEL_OUT_STEREO
                    )
                    .build()
                val mixerAttr = AudioMixerAttributes.Builder(fmt)
                    .setMixerBehavior(
                        if (candidate.isBitPerfect) {
                            AudioMixerAttributes.MIXER_BEHAVIOR_BIT_PERFECT
                        } else {
                            AudioMixerAttributes.MIXER_BEHAVIOR_DEFAULT
                        }
                    )
                    .build()
                am.setPreferredMixerAttributes(mediaAudioAttributes(), device, mixerAttr)
            }.getOrDefault(false)
        }

        fun clearPreferredMixer(am: AudioManager, device: AudioDeviceInfo) {
            runCatching {
                am.clearPreferredMixerAttributes(mediaAudioAttributes(), device)
            }
        }
    }
}
