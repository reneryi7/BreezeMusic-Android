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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

enum class UsbExclusiveActiveMode {
    INACTIVE,
    BIT_PERFECT_API34,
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
    val connectedUsbDevice: UsbDacDeviceSnapshot? = null,
    val activeMode: UsbExclusiveActiveMode = UsbExclusiveActiveMode.INACTIVE,
    val negotiatedSampleRateHz: Int = 0,
    val negotiatedEncodingLabel: String = "",
    val trackSampleRateHz: Int = 0,
    val trackEncodingLabel: String = "",
    val statusReason: String = "",
    val isDspBypassedByUsb: Boolean = false
) {
    val isExclusiveActive: Boolean
        get() = isSupportedOnFlavor && activeMode != UsbExclusiveActiveMode.INACTIVE && connectedUsbDevice != null
}

/**
 * 纯 Kotlin 系统级 USB DAC 独占播放管理器（零 NDK · 车机独立版物理隔离）：
 * - Android 14+ (API 34+)：通过 `AudioManager.getSupportedMixerAttributes` + `setPreferredMixerAttributes`
 *   请求 `MIXER_BEHAVIOR_BIT_PERFECT`，配合 `ExoPlayer.setPreferredAudioDevice` 直通外接 USB DAC；
 * - Android 8–13 或厂商 Audio HAL 未开放 `BIT_PERFECT`（如部分国产 ROM）：平滑回退为「USB 专属路由优先 + 高精度直连」，
 *   并向界面透明反馈当前真实工作模式与硬件能力；
 * - 生效期间自动非破坏性旁路 64-bit DSP 音效、音量均衡、双轨交叉淡入淡出与熄屏 Offload，
 *   拔出 USB 或关闭开关后瞬时无感恢复用户原有设置。
 */
object UsbExclusiveAudioManager {
    private const val PREFS_NAME = "concept_usb_exclusive_prefs"
    private const val KEY_ENABLED = "usb_exclusive_enabled_v1"

    private val lock = Any()
    private val usbSerialExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "breeze-usb-audio-serial").apply { isDaemon = true }
    }
    private val evaluationGen = AtomicLong(0L)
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

    private val _state = MutableStateFlow(UsbExclusiveAudioState())
    val state = _state.asStateFlow()

    /**
     * 路由与旁路变更回调（由 `PlaybackService` 注册）：
     * - `preferredDevice`: 需绑定给 ExoPlayer 的 USB 音频设备（退出独占时为 `null` 恢复系统自动路由）；
     * - `exclusiveActive`: 当前是否处于 USB 独占生效态（用于门控交叉淡入淡出与熄屏 Offload）；
     * - `requiresAudioTrackRebind`: Android 14+ 硬件 `AudioMixerAttributes` 发生实质切换，需要轻量重配 `AudioTrack` 立即生效。
     */
    @Volatile
    var onRoutingStateChanged: ((preferredDevice: AudioDeviceInfo?, exclusiveActive: Boolean, requiresAudioTrackRebind: Boolean) -> Unit)? = null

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
            _state.update {
                it.copy(
                    isSupportedOnFlavor = true,
                    isPreferenceEnabled = enabled
                )
            }
            initialized = true
        }
    }

    fun setPreferenceEnabled(context: Context, enabled: Boolean) {
        if (!isFlavorSupported()) return
        val appCtx = context.applicationContext
        // 乐观即时更新开关态供 UI 零延迟反馈，磁盘持久化与 AudioManager Binder IPC 全部串行下沉至专用单线程执行器
        _state.update { it.copy(isSupportedOnFlavor = true, isPreferenceEnabled = enabled) }
        val gen = evaluationGen.incrementAndGet()
        usbSerialExecutor.execute {
            runCatching {
                init(appCtx)
                prefs?.edit()?.putBoolean(KEY_ENABLED, enabled)?.apply()
                _state.update { it.copy(isPreferenceEnabled = enabled) }
                reevaluateSerial(appCtx, expectedGen = gen, allowHotRebind = true)
            }
        }
    }

    fun onAudioDevicesChanged(context: Context, outputs: Array<AudioDeviceInfo>?) {
        if (!isFlavorSupported()) return
        val appCtx = context.applicationContext
        val matched = selectPreferredUsbOutputDevice(outputs)
        val gen = evaluationGen.incrementAndGet()
        usbSerialExecutor.execute {
            runCatching {
                init(appCtx)
                synchronized(lock) {
                    activeUsbDeviceInfo = matched
                }
                reevaluateSerial(appCtx, expectedGen = gen, allowHotRebind = true)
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
                }.getOrNull() ?: return@runCatching
                val outputs = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull()
                val matched = selectPreferredUsbOutputDevice(outputs)
                synchronized(lock) {
                    activeUsbDeviceInfo = matched
                }
                reevaluateSerial(appCtx, expectedGen = gen, allowHotRebind = false)
            }
        }
    }

    fun onTrackAudioFormatChanged(
        context: Context,
        sampleRateHz: Int,
        media3PcmEncoding: Int
    ) {
        if (!isFlavorSupported()) return
        val safeRate = if (sampleRateHz in 8_000..384_000) sampleRateHz else 0
        val platformEnc = mapMedia3EncodingToPlatformEncoding(media3PcmEncoding)
        if (safeRate == lastTrackSampleRateHz && platformEnc == lastTrackPcmEncoding) return
        lastTrackSampleRateHz = safeRate
        lastTrackPcmEncoding = platformEnc
        val appCtx = context.applicationContext
        if (_state.value.isPreferenceEnabled && activeUsbDeviceInfo != null) {
            val gen = evaluationGen.incrementAndGet()
            usbSerialExecutor.execute {
                runCatching {
                    init(appCtx)
                    reevaluateSerial(appCtx, expectedGen = gen, allowHotRebind = true)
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

    fun releaseAndClear(context: Context?) {
        if (!isFlavorSupported()) return
        val appCtx = context?.applicationContext
        // 立即递增代数使所有在途异步重评估失效，先发布非激活态再关闭硬件旁路与路由回调
        evaluationGen.incrementAndGet()
        val prevMixerDevice: AudioDeviceInfo?
        synchronized(lock) {
            prevMixerDevice = appliedMixerDeviceInfo
            appliedMixerDeviceInfo = null
            appliedMixerSignature = ""
            activeUsbDeviceInfo = null
            lastTrackSampleRateHz = 0
            lastTrackPcmEncoding = AudioFormat.ENCODING_INVALID
        }
        _state.update {
            it.copy(
                connectedUsbDevice = null,
                activeMode = UsbExclusiveActiveMode.INACTIVE,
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
        // 优先 TYPE_USB_DEVICE（专业 USB DAC / 小尾巴），其次 TYPE_USB_HEADSET
        return usbSinks.firstOrNull { it.type == AudioDeviceInfo.TYPE_USB_DEVICE } ?: usbSinks.first()
    }

    /**
     * 严格运行在 `usbSerialExecutor` 单线程中：
     * - 杜绝跨 5 线程并发覆写 `usbExclusiveHardwareBypass` 或向已拔出设备写入混音器；
     * - 严格执行「先 `_state.update` 发布最新激活态，再触发 DSP 旁路与 `onRoutingStateChanged` 回调」，
     *   确保主线程同步检测 `syncDynamicAudioOffloadInternal()` 时 100% 读到最新 `isExclusiveActive`。
     */
    private fun reevaluateSerial(
        appCtx: Context,
        expectedGen: Long,
        allowHotRebind: Boolean
    ) {
        if (!isFlavorSupported() || evaluationGen.get() != expectedGen) return
        val am = runCatching {
            appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        }.getOrNull()

        val currentDevice: AudioDeviceInfo?
        val previousMixerDevice: AudioDeviceInfo?
        val previousSignature: String
        synchronized(lock) {
            currentDevice = activeUsbDeviceInfo
            previousMixerDevice = appliedMixerDeviceInfo
            previousSignature = appliedMixerSignature
        }
        val prefEnabled = _state.value.isPreferenceEnabled
        val trackRate = lastTrackSampleRateHz
        val trackEnc = lastTrackPcmEncoding

        // 若此前绑定过其它 USB 设备或即将关闭独占，先清理旧设备的系统混音器偏好
        var clearedOldMixer = false
        if (am != null &&
            previousMixerDevice != null &&
            (!prefEnabled || currentDevice == null || previousMixerDevice.id != currentDevice.id) &&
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

        if (currentDevice == null) {
            _state.update {
                it.copy(
                    connectedUsbDevice = null,
                    activeMode = UsbExclusiveActiveMode.INACTIVE,
                    negotiatedSampleRateHz = 0,
                    negotiatedEncodingLabel = "",
                    trackSampleRateHz = trackRate,
                    trackEncodingLabel = formatPcmEncodingShortLabel(trackEnc),
                    statusReason = if (prefEnabled) "已开启等待接入 USB DAC / 耳机" else "未检测到外接 USB 音频设备",
                    isDspBypassedByUsb = false
                )
            }
            AudioEffectManager.setUsbExclusiveHardwareBypass(false)
            onRoutingStateChanged?.invoke(null, false, allowHotRebind && clearedOldMixer)
            return
        }

        val candidates = if (am != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            Api34UsbMixerBridge.queryCandidates(am, currentDevice)
        } else {
            emptyList()
        }
        if (evaluationGen.get() != expectedGen) return

        val hasHardwareBitPerfect = candidates.any { it.isBitPerfect }
        val hwRates = runCatching { currentDevice.sampleRates.toList().filter { it > 0 }.distinct().sorted() }
            .getOrDefault(emptyList())
        val hwEncodings = runCatching { currentDevice.encodings.toList().distinct() }
            .getOrDefault(emptyList())
        val deviceName = runCatching { currentDevice.productName?.toString()?.trim().orEmpty() }
            .getOrDefault("")
            .ifBlank { if (currentDevice.type == AudioDeviceInfo.TYPE_USB_DEVICE) "USB DAC 设备" else "USB 耳机" }

        val deviceSnapshot = UsbDacDeviceSnapshot(
            deviceId = currentDevice.id,
            productName = deviceName,
            deviceType = currentDevice.type,
            supportedSampleRates = hwRates,
            supportedEncodings = hwEncodings,
            supportsHardwareBitPerfect = hasHardwareBitPerfect
        )

        if (!prefEnabled) {
            _state.update {
                it.copy(
                    connectedUsbDevice = deviceSnapshot,
                    activeMode = UsbExclusiveActiveMode.INACTIVE,
                    negotiatedSampleRateHz = 0,
                    negotiatedEncodingLabel = "",
                    trackSampleRateHz = trackRate,
                    trackEncodingLabel = formatPcmEncodingShortLabel(trackEnc),
                    statusReason = if (hasHardwareBitPerfect) {
                        "已识别支持原生 Bit-Perfect 的 USB DAC，开启开关即可源码直通"
                    } else {
                        "已识别外接 USB 音频设备，开启后可启用 USB 专属直连并旁路软件音效"
                    },
                    isDspBypassedByUsb = false
                )
            }
            AudioEffectManager.setUsbExclusiveHardwareBypass(false)
            onRoutingStateChanged?.invoke(null, false, allowHotRebind && clearedOldMixer)
            return
        }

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
        var appliedReason = selection.reason
        var mixerBindingChanged = false

        if (am != null &&
            selection.selectedCandidate != null &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
        ) {
            val cand = selection.selectedCandidate
            val nextSig = "${currentDevice.id}_${cand.sampleRateHz}_${cand.encoding}_${cand.channelMask}_${cand.isBitPerfect}"
            if (nextSig != previousSignature) {
                val appliedOk = Api34UsbMixerBridge.applyPreferredMixer(am, currentDevice, cand)
                if (appliedOk) {
                    synchronized(lock) {
                        appliedMixerDeviceInfo = currentDevice
                        appliedMixerSignature = nextSig
                    }
                    mixerBindingChanged = true
                } else if (appliedMode == UsbExclusiveActiveMode.BIT_PERFECT_API34) {
                    appliedMode = UsbExclusiveActiveMode.USB_DIRECT_FALLBACK
                    appliedRate = effectiveTrackRate
                    appliedEnc = effectiveTrackEnc
                    appliedReason = "系统拒绝切换 Bit-Perfect 独占混音器，已自动回退至 USB 专属高精度直连"
                }
            }
        }

        if (evaluationGen.get() != expectedGen) return

        // 先原子发布最新激活状态，再旁路软件 DSP 与通知 PlaybackService，保证 Offload / UI 读到严格一致状态
        _state.update {
            it.copy(
                connectedUsbDevice = deviceSnapshot,
                activeMode = appliedMode,
                negotiatedSampleRateHz = appliedRate,
                negotiatedEncodingLabel = formatPcmEncodingShortLabel(appliedEnc),
                trackSampleRateHz = trackRate,
                trackEncodingLabel = formatPcmEncodingShortLabel(trackEnc),
                statusReason = appliedReason,
                isDspBypassedByUsb = true
            )
        }
        AudioEffectManager.setUsbExclusiveHardwareBypass(true)
        onRoutingStateChanged?.invoke(currentDevice, true, allowHotRebind && mixerBindingChanged)
    }

    internal fun resetForTest() {
        evaluationGen.incrementAndGet()
        synchronized(lock) {
            activeUsbDeviceInfo = null
            appliedMixerDeviceInfo = null
            appliedMixerSignature = ""
            lastTrackSampleRateHz = 0
            lastTrackPcmEncoding = AudioFormat.ENCODING_INVALID
        }
        _state.value = UsbExclusiveAudioState(isSupportedOnFlavor = isFlavorSupported())
        AudioEffectManager.setUsbExclusiveHardwareBypass(false)
    }

    /**
     * 纯函数：根据当前系统 API 版本、USB DAC 支持的混音器候选列表与当前音轨原始采样率/位深，
     * 决策最优混音器配置（优先 Bit-Perfect 源码精确匹配，其次最高位深同采样率/整倍数，不支持时优雅回退）。
     */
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
        AudioFormat.ENCODING_PCM_FLOAT -> "32-bit Float"
        else -> ""
    }

    internal fun formatSampleRateShortLabel(sampleRateHz: Int): String {
        if (sampleRateHz <= 0) return ""
        return if (sampleRateHz % 1000 == 0) {
            "${sampleRateHz / 1000}kHz"
        } else {
            String.format(Locale.US, "%.1fkHz", sampleRateHz / 1000.0)
        }
    }

    internal fun buildPlayerTopBarCapsuleText(state: UsbExclusiveAudioState, isEnglish: Boolean): String {
        val rateText = formatSampleRateShortLabel(state.negotiatedSampleRateHz.takeIf { it > 0 } ?: state.trackSampleRateHz)
        val prefix = when (state.activeMode) {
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
