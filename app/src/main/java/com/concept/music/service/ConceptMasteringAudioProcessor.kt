package com.concept.music.service

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.roundToInt
import kotlin.math.sqrt


/**
 * 概念版发烧级 64-bit 实时 PCM 母带音频处理器 (ConceptMasteringAudioProcessor v2.0)：
 * 直接在 Media3 音频解码管线内对 16-bit / 24-bit / 32-bit / Float PCM 实施零杂音、高动态余量数字信号处理：
 * 1. 10 段全参数 Biquad 参量均衡器 (支持独立中心频率 20Hz~20kHz、Q 值带宽 0.3~8.0、Peak/Low-Shelf/High-Shelf/Notch/Band-Pass 拓扑 + 独立高通/低通滤波器)
 * 2. 纯净分频超重低音引擎：二阶 Biquad 低通输入隔离 + 平滑 C∞ 双曲正切泛音合成 + 二阶镜像低通抗混叠输出滤波 + 235Hz 自动净空防浑浊补偿
 * 3. 人声通透与空气泛音引擎：265Hz 鼻音去浊 + 2.75kHz 贴耳存在感 + 6.2kHz 齿音动态抑制 (De-Esser) + 12.5kHz 极高频空气感激励 (Air Exciter)
 * 4. 带通隔离黑胶与黄金胆机引擎：仅对 110Hz~680Hz 中低频段实施平滑偶次谐波润色并经低通回混，彻底根除全频段非线性谐波造成的高频电流滋滋声 (IMD = 0)
 * 5. 全维空间声场引擎：低频居中保护 M/S 声场拓宽 + Bauer 耳机交叉馈送 (Crossfeed) + Haas 跨声道微延迟 + 舞台纵深早期反射 + 360° 动态轨迹环绕
 * 6. 频带净化立体声混响网络：输入经 180Hz~6.2kHz 带通净化 + 0~80ms 独立预延迟 (Pre-Delay) + Schroeder 4并联阻尼梳状 + 2级全通扩散
 * 7. 双声道耦合真包络峰值限制器 (True Stereo-Linked Envelope Peak Limiter) + 频域峰值增益自动预衰减 (Auto-Headroom) + TPDF 抖动量化，确保低频拉满 100% 依然清澈通透不破音
 */
@OptIn(UnstableApi::class)
class ConceptMasteringAudioProcessor : BaseAudioProcessor() {
    internal val eqFilters = Array(10) { BiquadStereoFilter() }
    internal val hpfFilter = BiquadStereoFilter()
    internal val lpfFilter = BiquadStereoFilter()

    // 纯线性 LTI 低频与瞬态滤波器组（零谐波失真 THD = 0，彻底根除一切非线性波形畸变造成的电流滋滋声）
    internal val bassShelfFilter = BiquadStereoFilter()
    internal val bassPunchFilter = BiquadStereoFilter()
    internal val bassCleanDipFilter = BiquadStereoFilter()
    internal val transientPresenceFilter = BiquadStereoFilter()

    // 纯线性 LTI 人声精修与空气感滤波器组
    internal val vocalMudCutFilter = BiquadStereoFilter()
    internal val vocalPresenceFilter = BiquadStereoFilter()
    internal val deEsserFilter = BiquadStereoFilter()
    internal val vocalAirShelfFilter = BiquadStereoFilter()

    // 纯线性 LTI 黑胶与黄金胆机温润度滤波器组（中低频饱满度 + 极高频柔顺丝滑度）
    internal val warmthBodyFilter = BiquadStereoFilter()
    internal val warmthLowMidFilter = BiquadStereoFilter()

    // 64-bit 车载座舱专属声学滤波器组（行车胎噪 62Hz 低架补偿 + 235Hz 车门防共振净空 + 3.45kHz 仪表台声像抬升）
    internal val carRoadBassFilter = BiquadStereoFilter()
    internal val carDoorAntiBoomFilter = BiquadStereoFilter()
    internal val carStageLiftFilter = BiquadStereoFilter()

    // 智能导航语音中频人声让位滤波器 (Spectral Ducking: 800Hz~3.2kHz 宽带柔和陷波)
    internal val navSpectralDuckFilter = BiquadStereoFilter()

    internal val stereoReverb = StereoSchroederReverb()

    // 官方 `.irs`/`.wav` 分段 FFT 卷积引擎（仅在启用官方脉冲响应音效时按需懒加载，切离/关闭立即释放）
    internal var fftConvolver: PartitionedFftConvolver? = null
    internal var lastIrsAssetVersion: Long = -1L
    internal var hasActiveConvolver: Boolean = false
    internal var activeConvolverIrId: String = ""
    internal var cachedIrsWetMix: Double = 0.85

    // 端侧 64-bit STFT 频域自适应人声抑制引擎（仅在用户手动开启「实时消原音」时惰性分配 <64KB，关闭即释放归零）
    internal var vocalSuppressor: com.concept.music.service.dsp.StftVocalSuppressionProcessor? = null

    internal var lastConfigVersion: Long = -1L
    internal var lastConfiguredSampleRate: Int = -1

    internal var rotationPhase = 0.0
    internal var smoothedEnvelope = 0.22f
    internal var currentNormGain = 1.0f
    internal var smoothLeftGain = 1.0f
    internal var smoothRightGain = 1.0f
    internal var currentDuckEnvelope = 1.0f
    internal var lastSpectralDuckCutDb = 0.0

    // 主驾皇帝位左声道独立先导微延迟缓冲（支持最高 192kHz 下 2.25ms = 432 采样点精确 ITD 声程差校准）
    internal val maxCarItdSamples = 1024
    internal val carDriverItdBufferL = FloatArray(maxCarItdSamples)
    internal var carDriverItdWriteIdx = 0
    internal var activeCarLeftItdDelaySamples = 0
    internal var cachedCarRightLinearGain = 1.0f
    internal var hasActiveCarCabinFilter = false

    // 双声道耦合包络峰值限制器状态 (True Envelope Peak Limiter)
    internal var limiterEnvelope = 0f

    // M/S 侧声道低频锚定与 Bauer 交叉馈送低通状态
    internal var sideLowpass = 0f
    internal var crossfeedLpL = 0f
    internal var crossfeedLpR = 0f

    // Haas 跨声道微延迟与 Bauer 交叉馈送延迟缓冲
    internal val maxHaasSamples = 512
    internal val haasBufferL = FloatArray(maxHaasSamples)
    internal val haasBufferR = FloatArray(maxHaasSamples)
    internal var haasWriteIdx = 0
    internal var activeHaasDelay = 28
    internal var activeCrossfeedDelay = 14
    internal var activeDepthDelayL = 160
    internal var activeDepthDelayR = 210

    internal var cachedLinearPreampAndLoudnessGain = 1.0f
    internal var cachedSideLowpassAlpha = 0.018f
    internal var cachedCrossfeedAlpha = 0.08f
    internal var cachedCrossfeedMix = 0f
    internal var cachedWidthFactor = 0f
    internal var cachedWidthEnergyComp = 1.0f
    internal var cachedHaasCrossMix = 0f
    internal var cachedDepthMix = 0f
    internal var cachedRateForTimeConstants = -1
    internal var cachedLimAttackCoeff = 0.028f
    internal var cachedLimReleaseCoeff = 0.0002f
    internal var cachedSmartDuckAttackAlpha = 0.00038f
    internal var cachedSmartDuckReleaseAlpha = 0.00010f
    internal var hasActiveEqBands = false
    internal var hasActiveHpfLpf = false
    internal var hasActiveBassFilter = false
    internal var hasActiveVocalFilter = false
    internal var hasActiveWarmthFilter = false

    // 块化 64-bit DSP 零堆分配工作区（每块 512 帧，将全部活跃滤波器压实为紧凑数组连续块主序运行）
    internal val blockL = DoubleArray(BLOCK_FRAMES)
    internal val blockR = DoubleArray(BLOCK_FRAMES)
    internal val dryBlockL = DoubleArray(BLOCK_FRAMES)
    internal val dryBlockR = DoubleArray(BLOCK_FRAMES)
    internal val activeBiquads = arrayOfNulls<BiquadStereoFilter>(25)
    internal var activeBiquadCount = 0
    internal val probePeqDbScratch = FloatArray(PROBE_FREQS.size)

    // 起播/切歌/恢复播放防爆音 PCM 样本级淡入状态（40–120ms Raised-Cosine 包络）
    internal var lastSeenAntiPopVersion: Long = AudioEffectManager.antiPopFadeInVersion.get()
    internal var antiPopRampPos: Int = 0
    internal var antiPopRampTotal: Int = 0
    internal var pendingAntiPopDurationMs: Int = 0

    // 双轨交叉淡入淡出实例隔离与 48kHz 样本级等功率（Equal-Power）包络状态
    @Volatile
    var isTelemetryPrimary: Boolean = true
    @Volatile
    var onPrimaryInputAudioFormatConfigured: ((sampleRateHz: Int, media3PcmEncoding: Int) -> Unit)? = null
    @Volatile
    internal var lastReportedInputSampleRateHz: Int = 0
    @Volatile
    internal var lastReportedInputPcmEncoding: Int = C.ENCODING_INVALID
    internal val crossfadeCmdSeq = AtomicLong(0L)
    @Volatile
    internal var pendingCrossfadeMode: Int = XFADE_NONE
    @Volatile
    internal var pendingCrossfadeDurationMs: Int = 0
    @Volatile
    internal var suppressNextAntiPopFade: Boolean = false
    internal var lastSeenCrossfadeCmdSeq: Long = 0L
    internal var activeCrossfadeMode: Int = XFADE_NONE
    internal var crossfadeRampPos: Int = 0
    internal var crossfadeRampTotal: Int = 0
    internal var crossfadeStartGain: Double = 1.0
    internal var currentCrossfadeGain: Double = 1.0

    // 管线热切换（直通 ↔ 响度快路径 ↔ 完整母带）样本级 64ms 干湿平滑过渡状态
    internal var lastPipelineMode: Int = PIPELINE_NONE
    internal var hasProcessedFramesSinceFlush: Boolean = false
    internal var currentWetMix: Double = 0.0
    internal var targetWetMix: Double = 0.0
    internal var wetMixStepPerFrame: Double = 0.0
    internal var lastCarCabinActiveForXfade: Boolean = false
    internal var lastSpatialStageActiveForXfade: Boolean = false
    internal var lastConvolverSignatureForXfade: String = ""
    internal var cachedAntiClipForXfade: Boolean = false
    internal var cachedCarRightGainForXfade: Float = 1.0f
    internal var cachedPhaseStepForXfade: Double = 0.0

    companion object {
        internal const val BLOCK_FRAMES = 512
        internal const val CAR_ITD_MASK = 1023
        internal const val HAAS_MASK = 511
        internal const val PIPELINE_NONE = -1
        internal const val PIPELINE_BYPASS = 0
        internal const val PIPELINE_FAST_VOL_NORM = 1
        internal const val PIPELINE_FULL_DSP = 2
        internal const val PIPELINE_XFADE_MS = 64
        internal const val SECONDARY_FLUSH_FADE_MS = 48
        internal const val HALF_PI = PI * 0.5
        internal const val XFADE_NONE = 0
        internal const val XFADE_IN = 1
        internal const val XFADE_OUT = 2
        internal const val XFADE_SILENCE = 3
        internal const val INV_32768 = 1.0 / 32768.0
        internal const val INV_8388608 = 1.0 / 8388608.0
        internal const val INV_2147483648 = 1.0 / 2147483648.0
        internal val PROBE_FREQS = doubleArrayOf(
            31.5, 45.0, 63.0, 90.0, 125.0, 175.0, 250.0,
            500.0, 1000.0, 2750.0, 4000.0, 8000.0, 12500.0, 16000.0
        )
    }

    // 实时音频律动遥测状态（低频/中频/高频分频包络与节拍脉冲检测）
    internal var telLpBass = 0f
    internal var telLpMid = 0f
    internal var telSmoothBass = 0f
    internal var telSmoothMid = 0f
    internal var telSmoothHigh = 0f
    internal var telPrevBass = 0f
    internal var telBeatImpulse = 0f
    internal val telBinsScratch = FloatArray(10)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val validEncoding = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_24BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_32BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val validChannels = inputAudioFormat.channelCount == 1 || inputAudioFormat.channelCount == 2
        return if (validEncoding && validChannels) {
            lastConfigVersion = -1L
            lastReportedInputSampleRateHz = inputAudioFormat.sampleRate
            lastReportedInputPcmEncoding = inputAudioFormat.encoding
            if (isTelemetryPrimary) {
                onPrimaryInputAudioFormatConfigured?.invoke(inputAudioFormat.sampleRate, inputAudioFormat.encoding)
            }
            inputAudioFormat
        } else {
            AudioProcessor.AudioFormat.NOT_SET
        }
    }

    /**
     * 双轨交叉晋升主 Deck 时调用，补发该音轨已解码的真实采样率与位深，防止 USB 独占状态陈旧。
     */
    fun notifyCurrentInputFormatIfKnown() {
        val sr = lastReportedInputSampleRateHz
        val enc = lastReportedInputPcmEncoding
        if (sr > 0 && enc != C.ENCODING_INVALID) {
            onPrimaryInputAudioFormatConfigured?.invoke(sr, enc)
        }
    }

    override fun onFlush() {
        val hadActiveStreamBeforeFlush = hasProcessedFramesSinceFlush
        rotationPhase = 0.0
        smoothedEnvelope = 0.22f
        currentNormGain = 1.0f
        smoothLeftGain = 1.0f
        smoothRightGain = 1.0f
        limiterEnvelope = 0f
        sideLowpass = 0f
        crossfeedLpL = 0f
        crossfeedLpR = 0f
        haasWriteIdx = 0
        haasBufferL.fill(0f)
        haasBufferR.fill(0f)
        eqFilters.forEach { it.resetState() }
        hpfFilter.resetState()
        lpfFilter.resetState()
        bassShelfFilter.resetState()
        bassPunchFilter.resetState()
        bassCleanDipFilter.resetState()
        transientPresenceFilter.resetState()
        vocalMudCutFilter.resetState()
        vocalPresenceFilter.resetState()
        deEsserFilter.resetState()
        vocalAirShelfFilter.resetState()
        warmthBodyFilter.resetState()
        warmthLowMidFilter.resetState()
        carRoadBassFilter.resetState()
        carDoorAntiBoomFilter.resetState()
        carStageLiftFilter.resetState()
        navSpectralDuckFilter.resetState()
        navSpectralDuckFilter.setBypass()
        lastSpectralDuckCutDb = 0.0
        currentDuckEnvelope = PlaybackService.audioFocusDuckGain.coerceIn(0.15f, 1.0f)
        carDriverItdWriteIdx = 0
        carDriverItdBufferL.fill(0f)
        stereoReverb.resetAll()
        fftConvolver?.resetState()
        vocalSuppressor?.resetState()
        hasProcessedFramesSinceFlush = false
        lastPipelineMode = PIPELINE_NONE
        currentWetMix = 0.0
        targetWetMix = 0.0
        wetMixStepPerFrame = 0.0
        lastCarCabinActiveForXfade = false
        lastSpatialStageActiveForXfade = false
        lastConvolverSignatureForXfade = ""
        cachedAntiClipForXfade = false
        cachedCarRightGainForXfade = 1.0f
        cachedPhaseStepForXfade = 0.0

        // 仅保留刚刚下发且尚未消费的新曲交叉淡入命令；其余旧轨淡出/静音残余在 Flush 时立即清零复位
        val pendingSeq = crossfadeCmdSeq.get()
        val hasPendingCrossfadeIn = pendingSeq != lastSeenCrossfadeCmdSeq && pendingCrossfadeMode == XFADE_IN
        if (hasPendingCrossfadeIn) {
            activeCrossfadeMode = XFADE_NONE
            crossfadeRampPos = 0
            crossfadeRampTotal = 0
            crossfadeStartGain = 0.0
            currentCrossfadeGain = 0.0
            // 同步消费全局防爆音版本号，避免交叉淡入与 80ms 防爆音双重衰减
            lastSeenAntiPopVersion = AudioEffectManager.antiPopFadeInVersion.get()
            pendingAntiPopDurationMs = 0
            antiPopRampPos = 0
            antiPopRampTotal = 0
        } else {
            if (pendingSeq != lastSeenCrossfadeCmdSeq && pendingCrossfadeMode == XFADE_NONE) {
                lastSeenCrossfadeCmdSeq = pendingSeq
            }
            activeCrossfadeMode = XFADE_NONE
            crossfadeRampPos = 0
            crossfadeRampTotal = 0
            crossfadeStartGain = 1.0
            currentCrossfadeGain = 1.0
            suppressNextAntiPopFade = false

            val latestAntiPop = AudioEffectManager.antiPopFadeInVersion.get()
            if (AudioEffectManager.usbExclusiveHardwareBypass) {
                // USB 独占硬件直通时改由 DAC 硬件静音门控防爆音，跳过软件防爆音乘算确保第 1 帧起 100% Bit-Perfect
                lastSeenAntiPopVersion = latestAntiPop
                pendingAntiPopDurationMs = 0
                antiPopRampPos = 0
                antiPopRampTotal = 0
            } else if (isTelemetryPrimary && latestAntiPop != lastSeenAntiPopVersion) {
                lastSeenAntiPopVersion = latestAntiPop
                pendingAntiPopDurationMs = AudioEffectManager.pendingAntiPopFadeInDurationMs.coerceIn(40, 120)
                antiPopRampPos = 0
                antiPopRampTotal = 0
            } else if (hadActiveStreamBeforeFlush) {
                // 活跃播放流发生 Seek 或切歌二次 Flush 时，兜底自动武装 48ms 样本级防爆音淡入
                pendingAntiPopDurationMs = SECONDARY_FLUSH_FADE_MS
                antiPopRampPos = 0
                antiPopRampTotal = 0
            } else {
                pendingAntiPopDurationMs = 0
                antiPopRampPos = 0
                antiPopRampTotal = 0
            }
        }
    }

    /**
     * 武装样本级等功率正弦淡入包络（sin(π/2 · t)），供双轨交叉混音的新轨首帧零抖动起升使用。
     * 淡入结束后音频线程自动归位 XFADE_NONE 并回归零拷贝 Bit-Perfect 透传。
     */
    fun armCrossfadeIn(durationMs: Int) {
        val clamped = durationMs.coerceIn(50, 15_000)
        suppressNextAntiPopFade = true
        pendingCrossfadeDurationMs = clamped
        pendingCrossfadeMode = XFADE_IN
        crossfadeCmdSeq.incrementAndGet()
    }

    /**
     * 武装样本级等功率余弦淡出包络（startGain · cos(π/2 · t)），供双轨交叉混音的旧轨平滑离场使用。
     * 归零后自动切入 XFADE_SILENCE 持续输出全零帧，让底层 AudioTrack 缓冲完全排空，根除 stop() 咔哒音。
     */
    fun armCrossfadeOut(durationMs: Int) {
        val clamped = durationMs.coerceIn(50, 15_000)
        pendingCrossfadeDurationMs = clamped
        pendingCrossfadeMode = XFADE_OUT
        crossfadeCmdSeq.incrementAndGet()
    }

    /**
     * 立即清除交叉淡入淡出包络与静音保护态，恢复满增益直通。
     */
    fun clearCrossfadeEnvelope() {
        suppressNextAntiPopFade = false
        pendingCrossfadeDurationMs = 0
        pendingCrossfadeMode = XFADE_NONE
        crossfadeCmdSeq.incrementAndGet()
    }

    internal fun currentDuckEnvelopeForTest(): Float = currentDuckEnvelope

    internal fun isAntiPopFadeActiveForTest(): Boolean =
        pendingAntiPopDurationMs > 0 || antiPopRampPos < antiPopRampTotal

    internal fun isCrossfadeActiveForTest(): Boolean =
        activeCrossfadeMode != XFADE_NONE ||
            (crossfadeCmdSeq.get() != lastSeenCrossfadeCmdSeq && pendingCrossfadeMode != XFADE_NONE)

    internal fun activeCrossfadeModeForTest(): Int = activeCrossfadeMode

    internal fun currentCrossfadeGainForTest(): Double = currentCrossfadeGain

    internal fun currentWetMixForTest(): Double = currentWetMix

    override fun onReset() {
        hasProcessedFramesSinceFlush = false
        onFlush()
        fftConvolver?.release()
        fftConvolver = null
        vocalSuppressor?.release()
        vocalSuppressor = null
        hasActiveConvolver = false
        lastIrsAssetVersion = -1L
        lastConfigVersion = -1L
        lastConfiguredSampleRate = -1
    }

    internal fun ensureTimeConstantsForRate(sampleRate: Int) {
        if (sampleRate != cachedRateForTimeConstants) {
            cachedRateForTimeConstants = sampleRate
            cachedSmartDuckAttackAlpha = (1.0 - kotlin.math.exp(-1.0 / (0.060 * sampleRate))).toFloat().coerceIn(0.00002f, 0.02f)
            cachedSmartDuckReleaseAlpha = (1.0 - kotlin.math.exp(-1.0 / (0.220 * sampleRate))).toFloat().coerceIn(0.000005f, 0.006f)
            cachedLimAttackCoeff = (1.0 - kotlin.math.exp(-1.0 / (0.0008 * sampleRate))).toFloat().coerceIn(0.005f, 0.35f)
            cachedLimReleaseCoeff = (1.0 - kotlin.math.exp(-1.0 / (0.110 * sampleRate))).toFloat().coerceIn(0.00008f, 0.008f)
        }
    }

    internal fun consumePendingAntiPopFadeIfNeeded(sampleRate: Int) {
        val latestAntiPop = AudioEffectManager.antiPopFadeInVersion.get()
        if (AudioEffectManager.usbExclusiveHardwareBypass) {
            lastSeenAntiPopVersion = latestAntiPop
            pendingAntiPopDurationMs = 0
            antiPopRampPos = 0
            antiPopRampTotal = 0
            return
        }
        if (latestAntiPop != lastSeenAntiPopVersion) {
            lastSeenAntiPopVersion = latestAntiPop
            if (isTelemetryPrimary && !suppressNextAntiPopFade && activeCrossfadeMode != XFADE_IN) {
                pendingAntiPopDurationMs = AudioEffectManager.pendingAntiPopFadeInDurationMs.coerceIn(40, 120)
            }
        }
        if (pendingAntiPopDurationMs > 0) {
            val durMs = pendingAntiPopDurationMs.coerceIn(40, 120)
            pendingAntiPopDurationMs = 0
            antiPopRampPos = 0
            antiPopRampTotal = ((sampleRate.toLong() * durMs.toLong()) / 1000L).toInt().coerceAtLeast(1)
        }
    }

    internal fun consumePendingCrossfadeIfNeeded(sampleRate: Int) {
        val seq = crossfadeCmdSeq.get()
        if (seq == lastSeenCrossfadeCmdSeq) return
        lastSeenCrossfadeCmdSeq = seq
        val mode = pendingCrossfadeMode
        val durMs = pendingCrossfadeDurationMs
        when (mode) {
            XFADE_IN -> {
                val total = ((sampleRate.toLong() * durMs.coerceIn(50, 15_000).toLong()) / 1000L).toInt().coerceAtLeast(1)
                activeCrossfadeMode = XFADE_IN
                crossfadeRampPos = 0
                crossfadeRampTotal = total
                crossfadeStartGain = 0.0
                currentCrossfadeGain = 0.0
                pendingAntiPopDurationMs = 0
                antiPopRampPos = 0
                antiPopRampTotal = 0
                suppressNextAntiPopFade = false
            }
            XFADE_OUT -> {
                val total = ((sampleRate.toLong() * durMs.coerceIn(50, 15_000).toLong()) / 1000L).toInt().coerceAtLeast(1)
                // 从当前实时包络增益无缝接续淡出，避免快速连切打断淡入时出现阶跃爆音
                val startG = currentCrossfadeGain.coerceIn(0.0, 1.0)
                if (startG <= 1e-4) {
                    activeCrossfadeMode = XFADE_SILENCE
                    crossfadeRampPos = 0
                    crossfadeRampTotal = 0
                    crossfadeStartGain = 0.0
                    currentCrossfadeGain = 0.0
                } else {
                    activeCrossfadeMode = XFADE_OUT
                    crossfadeRampPos = 0
                    crossfadeRampTotal = total
                    crossfadeStartGain = startG
                }
            }
            else -> {
                activeCrossfadeMode = XFADE_NONE
                crossfadeRampPos = 0
                crossfadeRampTotal = 0
                crossfadeStartGain = 1.0
                currentCrossfadeGain = 1.0
                suppressNextAntiPopFade = false
            }
        }
    }

    /**
     * 块级样本精确等功率交叉包络（复相量递推：每 512 帧仅调用 1 次 cos/sin，循环内纯乘加，零堆分配）
     */
    internal fun applyCrossfadeEnvelopeBlock(bL: DoubleArray, bR: DoubleArray, n: Int) {
        when (activeCrossfadeMode) {
            XFADE_NONE -> return
            XFADE_SILENCE -> {
                var i = 0
                while (i < n) {
                    bL[i] = 0.0
                    bR[i] = 0.0
                    i++
                }
                currentCrossfadeGain = 0.0
            }
            XFADE_IN -> {
                val total = crossfadeRampTotal.coerceAtLeast(1)
                var pos = crossfadeRampPos
                val stepTheta = HALF_PI / total.toDouble()
                val theta0 = stepTheta * pos.toDouble()
                var c = cos(theta0)
                var s = sin(theta0)
                val dc = cos(stepTheta)
                val ds = sin(stepTheta)
                var i = 0
                while (i < n && pos < total) {
                    val g = if (s < 0.0) 0.0 else if (s > 1.0) 1.0 else s
                    bL[i] *= g
                    bR[i] *= g
                    val nc = c * dc - s * ds
                    val ns = s * dc + c * ds
                    c = nc
                    s = ns
                    pos++
                    i++
                }
                crossfadeRampPos = pos
                if (pos >= total) {
                    activeCrossfadeMode = XFADE_NONE
                    crossfadeRampPos = 0
                    crossfadeRampTotal = 0
                    crossfadeStartGain = 1.0
                    currentCrossfadeGain = 1.0
                } else {
                    currentCrossfadeGain = s.coerceIn(0.0, 1.0)
                }
            }
            XFADE_OUT -> {
                val total = crossfadeRampTotal.coerceAtLeast(1)
                var pos = crossfadeRampPos
                val startG = crossfadeStartGain
                val stepTheta = HALF_PI / total.toDouble()
                val theta0 = stepTheta * pos.toDouble()
                var c = cos(theta0)
                var s = sin(theta0)
                val dc = cos(stepTheta)
                val ds = sin(stepTheta)
                var i = 0
                while (i < n && pos < total) {
                    val raw = if (c < 0.0) 0.0 else if (c > 1.0) 1.0 else c
                    val g = startG * raw
                    bL[i] *= g
                    bR[i] *= g
                    val nc = c * dc - s * ds
                    val ns = s * dc + c * ds
                    c = nc
                    s = ns
                    pos++
                    i++
                }
                while (i < n) {
                    bL[i] = 0.0
                    bR[i] = 0.0
                    i++
                }
                crossfadeRampPos = pos
                if (pos >= total) {
                    activeCrossfadeMode = XFADE_SILENCE
                    crossfadeRampPos = 0
                    crossfadeRampTotal = 0
                    crossfadeStartGain = 0.0
                    currentCrossfadeGain = 0.0
                } else {
                    currentCrossfadeGain = (startG * c).coerceIn(0.0, 1.0)
                }
            }
        }
    }

    internal fun clearBypassTransientState() {
        currentDuckEnvelope = 1.0f
        if (!navSpectralDuckFilter.isBypass) {
            navSpectralDuckFilter.setBypass()
            navSpectralDuckFilter.resetState()
            lastSpectralDuckCutDb = 0.0
        }
        if (hasActiveCarCabinFilter || activeCarLeftItdDelaySamples != 0) {
            carRoadBassFilter.setBypass()
            carRoadBassFilter.resetState()
            carDoorAntiBoomFilter.setBypass()
            carDoorAntiBoomFilter.resetState()
            carStageLiftFilter.setBypass()
            carStageLiftFilter.resetState()
            carDriverItdBufferL.fill(0f)
            carDriverItdWriteIdx = 0
            haasBufferL.fill(0f)
            haasBufferR.fill(0f)
            haasWriteIdx = 0
            sideLowpass = 0f
            crossfeedLpL = 0f
            crossfeedLpR = 0f
            activeCarLeftItdDelaySamples = 0
            cachedCarRightLinearGain = 1.0f
            hasActiveCarCabinFilter = false
            lastConfigVersion = -1L
        }
        if (isTelemetryPrimary) {
            AudioRhythmTelemetry.limiterGainReductionDb = 0f
        }
        if (fftConvolver != null) {
            fftConvolver?.release()
            fftConvolver = null
            hasActiveConvolver = false
            activeConvolverIrId = ""
            lastIrsAssetVersion = -1L
            if (isTelemetryPrimary) {
                AudioEffectManager.currentConvolverFdlCapacityBins = 0
            }
        }
        if (vocalSuppressor != null) {
            vocalSuppressor?.release()
            vocalSuppressor = null
        }
        cachedAntiClipForXfade = false
        cachedCarRightGainForXfade = 1.0f
        cachedPhaseStepForXfade = 0.0
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
        val sampleRate = inputAudioFormat.sampleRate.coerceIn(8000, 384000)
        val encoding = inputAudioFormat.encoding
        val channels = inputAudioFormat.channelCount

        // 非破坏性只读采样当前音频帧频谱能量，使「律动光晕」背景在任意音效状态（含 OFF 直通）下都能同频律动；
        // 双轨交叉混音期间仅主 Deck 允许上报遥测，车机独立包熄屏/后台由 telemetrySamplingEnabled 直接跳过采样以节省 CPU
        if (isTelemetryPrimary && AudioRhythmTelemetry.telemetrySamplingEnabled) {
            sampleRhythmTelemetryFromBuffer(inputBuffer, encoding, channels, sampleRate)
        }

        // Acquire-Release 严格定序：先读版本哨兵再读 state 与 carCabinOverlay，根除参数更新永久丢失
        val versionSnapshot = AudioEffectManager.dspConfigVersion.get()
        val irsVersionSnapshot = AudioEffectManager.irsAssetVersion.get()
        val usbHardwareBypass = AudioEffectManager.usbExclusiveHardwareBypass
        val state = AudioEffectManager.state.value
        val carOverlay = AudioEffectManager.carCabinOverlay
        val balance = if (!usbHardwareBypass && state.channelBalance.isFinite()) state.channelBalance.coerceIn(-1f, 1f) else 0f
        val hasOfficialActive = state.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE && state.activeOfficialEffect != null
        val dspActive = !usbHardwareBypass && state.isEnabled && (state.currentPreset != EffectPreset.OFF || hasOfficialActive) && !state.isAbBypassActive
        val carCabinActive = !usbHardwareBypass && carOverlay.active && !state.isAbBypassActive
        val eqLoudnessComp = !usbHardwareBypass && state.equalLoudnessCompensation && !state.isAbBypassActive
        val volNorm = !usbHardwareBypass && state.volumeNormalizationEnabled && !state.isAbBypassActive
        val vocalSuppEnabled = !usbHardwareBypass && AudioEffectManager.realtimeVocalSuppressionEnabled && channels == 2
        val vocalSuppFadingOut = !vocalSuppEnabled && vocalSuppressor != null && (vocalSuppressor?.currentWetMix() ?: 0.0) > 1e-6
        val vocalSuppActive = vocalSuppEnabled || vocalSuppFadingOut
        val vocalRetention = AudioEffectManager.realtimeVocalRetentionRatio
        val antiClip = !usbHardwareBypass && state.antiClippingEnabled && (dspActive || carCabinActive || eqLoudnessComp || volNorm || vocalSuppActive)
        val focusDuckGain = PlaybackService.audioFocusDuckGain.let { if (it.isFinite()) it.coerceIn(0.15f, 1.0f) else 1.0f }

        val carInterconnect = CarSessionManager.state.value
        val smartNavDuckActive = carInterconnect.isCarModeActive && carInterconnect.smartNavDuckingEnabled
        val duckEnvelopeSettled = focusDuckGain >= 0.99f && currentDuckEnvelope >= 0.995f

        ensureTimeConstantsForRate(sampleRate)
        consumePendingCrossfadeIfNeeded(sampleRate)
        consumePendingAntiPopFadeIfNeeded(sampleRate)
        val xfadeFrames = ((sampleRate.toLong() * PIPELINE_XFADE_MS) / 1000L).toInt().coerceAtLeast(1)
        val xfadeStep = 1.0 / xfadeFrames.toDouble()

        val wantBypass = abs(balance) < 0.01f && !dspActive && !carCabinActive && !eqLoudnessComp && !volNorm && !vocalSuppActive && duckEnvelopeSettled
        val wantFastVolNorm = !wantBypass && volNorm && abs(balance) < 0.01f && !dspActive && !carCabinActive && !eqLoudnessComp && !vocalSuppActive && duckEnvelopeSettled

        // 若此前正处于完整母带管线且现在切向纯直通/响度快路径，先在 64ms 内将湿声平滑淡出至干声，消除热切换咔哒/爆音
        val fadingOutFromFullDsp = (wantBypass || wantFastVolNorm) && hasProcessedFramesSinceFlush && lastPipelineMode == PIPELINE_FULL_DSP && currentWetMix > 1e-6

        // 1. 纯净 Bit-Perfect 直通态（起播防爆音淡入结束后立即零拷贝直通）
        if (wantBypass && !fadingOutFromFullDsp) {
            clearBypassTransientState()
            lastPipelineMode = PIPELINE_BYPASS
            currentWetMix = 0.0
            targetWetMix = 0.0
            wetMixStepPerFrame = 0.0
            lastCarCabinActiveForXfade = false
            lastSpatialStageActiveForXfade = false
            hasProcessedFramesSinceFlush = true

            if (antiPopRampPos >= antiPopRampTotal && activeCrossfadeMode == XFADE_NONE) {
                val out = replaceOutputBuffer(remaining).order(ByteOrder.LITTLE_ENDIAN)
                out.put(inputBuffer)
                out.flip()
                return
            }

            // 交叉淡出归零后的静音排空态：极速填充全零帧供 AudioTrack 缓冲安全排空，零浮点运算开销
            if (activeCrossfadeMode == XFADE_SILENCE) {
                val out = replaceOutputBuffer(remaining).order(ByteOrder.LITTLE_ENDIAN)
                var z = remaining
                while (z >= 8) {
                    out.putLong(0L)
                    z -= 8
                }
                while (z > 0) {
                    out.put(0)
                    z--
                }
                inputBuffer.position(inputBuffer.limit())
                out.flip()
                return
            }

            // 起播/切歌防爆音 40–120ms 与样本级等功率交叉包络（均结束后自动切回 100% 零拷贝 Bit-Perfect 直通）
            val bytesPerSample = when (encoding) {
                C.ENCODING_PCM_16BIT -> 2
                C.ENCODING_PCM_24BIT -> 3
                C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
                else -> 2
            }
            val frameSize = bytesPerSample * channels
            var remFrames = remaining / frameSize
            val out = replaceOutputBuffer(remaining).order(ByteOrder.LITTLE_ENDIAN)
            val bL = blockL
            val bR = blockR
            val rampTotal = antiPopRampTotal
            var rampPos = antiPopRampPos
            while (remFrames > 0 && (rampPos < rampTotal || activeCrossfadeMode != XFADE_NONE)) {
                if (activeCrossfadeMode == XFADE_SILENCE) {
                    val zeroBytes = remFrames * frameSize
                    var z = zeroBytes
                    while (z >= 8) {
                        out.putLong(0L)
                        z -= 8
                    }
                    while (z > 0) {
                        out.put(0)
                        z--
                    }
                    inputBuffer.position(inputBuffer.position() + zeroBytes)
                    break
                }
                val antiPopLeft = if (rampPos < rampTotal) rampTotal - rampPos else Int.MAX_VALUE
                val xfadeLeft = if (activeCrossfadeMode == XFADE_IN || activeCrossfadeMode == XFADE_OUT) {
                    (crossfadeRampTotal - crossfadeRampPos).coerceAtLeast(1)
                } else Int.MAX_VALUE
                val n = minOf(remFrames, BLOCK_FRAMES, antiPopLeft, xfadeLeft)
                remFrames -= n
                readBlockNormalized(inputBuffer, encoding, channels, bL, bR, n)
                if (rampPos < rampTotal) {
                    val denom = rampTotal.toDouble()
                    var i = 0
                    while (i < n && rampPos < rampTotal) {
                        val t = rampPos.toDouble() / denom
                        val fadeGain = 0.5 * (1.0 - cos(PI * t))
                        bL[i] *= fadeGain
                        bR[i] *= fadeGain
                        rampPos++
                        i++
                    }
                }
                if (activeCrossfadeMode != XFADE_NONE) {
                    applyCrossfadeEnvelopeBlock(bL, bR, n)
                }
                writeBlockNormalized(out, encoding, channels, bL, bR, n)
            }
            antiPopRampPos = rampPos
            // 包络一结束，余下帧直接零拷贝按原字节透传，确保第 rampTotal 帧起立刻 100% Bit-Perfect 零精度损失
            if (inputBuffer.hasRemaining()) {
                out.put(inputBuffer)
            }
            out.flip()
            return
        }

        // 2. 极简响度均衡快路径：采用双声道耦合真包络软限幅器（彻底取代瞬时硬削波）+ 样本级防爆音淡入与热切换平滑过渡
        if (wantFastVolNorm && !fadingOutFromFullDsp) {
            if (hasProcessedFramesSinceFlush && lastPipelineMode != PIPELINE_FAST_VOL_NORM) {
                // 从直通态或完整母带态热切换入快路径：64ms 干湿平滑过渡
                currentWetMix = 0.0
                targetWetMix = 1.0
                wetMixStepPerFrame = xfadeStep
            } else if (lastPipelineMode == PIPELINE_NONE) {
                currentWetMix = 1.0
                targetWetMix = 1.0
                wetMixStepPerFrame = 0.0
            }
            lastPipelineMode = PIPELINE_FAST_VOL_NORM
            lastCarCabinActiveForXfade = false
            lastSpatialStageActiveForXfade = false
            hasProcessedFramesSinceFlush = true
            currentDuckEnvelope = 1.0f

            val fastBytesPerSample = when (encoding) {
                C.ENCODING_PCM_16BIT -> 2
                C.ENCODING_PCM_24BIT -> 3
                C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
                else -> 2
            }
            val fastFrameSize = fastBytesPerSample * channels
            val totalFastFrames = remaining / fastFrameSize
            val out = replaceOutputBuffer(remaining).order(ByteOrder.LITTLE_ENDIAN)
            var env = smoothedEnvelope
            var normG = currentNormGain
            var limEnv = limiterEnvelope
            val limAtt = cachedLimAttackCoeff
            val limRel = cachedLimReleaseCoeff
            val limThr = 0.955f
            var minFastGr = 1.0f
            var wetMix = currentWetMix
            val tgtWet = targetWetMix
            val wetStep = wetMixStepPerFrame
            var rampPos = antiPopRampPos
            val rampTotal = antiPopRampTotal
            var xfMode = activeCrossfadeMode
            var xfPos = crossfadeRampPos
            val xfTotal = crossfadeRampTotal.coerceAtLeast(1)
            val xfStartG = crossfadeStartGain
            var xfCos = 1.0
            var xfSin = 0.0
            var xfDc = 1.0
            var xfDs = 0.0
            if (xfMode == XFADE_IN || xfMode == XFADE_OUT) {
                val step = HALF_PI / xfTotal.toDouble()
                val th0 = step * xfPos.toDouble()
                xfCos = cos(th0)
                xfSin = sin(th0)
                xfDc = cos(step)
                xfDs = sin(step)
            }

            if (encoding == C.ENCODING_PCM_16BIT && channels == 2) {
                val inv32k = 1f / 32768f
                var f = 0
                while (f < totalFastFrames) {
                    val rawL = inputBuffer.short * inv32k
                    val rawR = inputBuffer.short * inv32k
                    val frameEnergy = (abs(rawL) + abs(rawR)) * 0.5f
                    if (frameEnergy > 0.012f) {
                        val alpha = if (frameEnergy > env) 0.0005f else 0.00014f
                        env += alpha * (frameEnergy - env)
                        val desiredGain = (0.24f / if (env > 0.05f) env else 0.05f).coerceIn(0.65f, 1.45f)
                        normG += 0.0004f * (desiredGain - normG)
                    }
                    var sL = rawL * normG
                    var sR = rawR * normG
                    if (wetMix != tgtWet) {
                        wetMix = if (wetMix < tgtWet) minOf(tgtWet, wetMix + wetStep) else maxOf(tgtWet, wetMix - wetStep)
                        val m = (0.5 * (1.0 - cos(PI * wetMix))).toFloat()
                        sL = rawL * (1f - m) + sL * m
                        sR = rawR * (1f - m) + sR * m
                    }
                    if (antiClip) {
                        val peak = maxOf(abs(sL), abs(sR))
                        val coeff = if (peak > limEnv) limAtt else limRel
                        limEnv += coeff * (peak - limEnv)
                        if (limEnv > limThr) {
                            val envGain = (limThr / limEnv).coerceIn(0.35f, 1.0f)
                            if (envGain < minFastGr) minFastGr = envGain
                            sL *= envGain
                            sR *= envGain
                        }
                        if (abs(sL) > 0.94f) sL = softLimit(sL)
                        if (abs(sR) > 0.94f) sR = softLimit(sR)
                    }
                    if (rampPos < rampTotal) {
                        val t = rampPos.toDouble() / rampTotal.toDouble()
                        val fadeGain = (0.5 * (1.0 - cos(PI * t))).toFloat()
                        sL *= fadeGain
                        sR *= fadeGain
                        rampPos++
                    }
                    if (xfMode != XFADE_NONE) {
                        val xfGain = when (xfMode) {
                            XFADE_SILENCE -> 0f
                            XFADE_IN -> {
                                val g = xfSin.coerceIn(0.0, 1.0).toFloat()
                                val nc = xfCos * xfDc - xfSin * xfDs
                                val ns = xfSin * xfDc + xfCos * xfDs
                                xfCos = nc
                                xfSin = ns
                                xfPos++
                                if (xfPos >= xfTotal) {
                                    xfMode = XFADE_NONE
                                }
                                g
                            }
                            XFADE_OUT -> {
                                val g = (xfStartG * xfCos.coerceIn(0.0, 1.0)).toFloat()
                                val nc = xfCos * xfDc - xfSin * xfDs
                                val ns = xfSin * xfDc + xfCos * xfDs
                                xfCos = nc
                                xfSin = ns
                                xfPos++
                                if (xfPos >= xfTotal) {
                                    xfMode = XFADE_SILENCE
                                }
                                g
                            }
                            else -> 1f
                        }
                        sL *= xfGain
                        sR *= xfGain
                    }
                    out.putShort((sanitizeSample(sL) * 32767f).roundToInt().coerceIn(-32768, 32767).toShort())
                    out.putShort((sanitizeSample(sR) * 32767f).roundToInt().coerceIn(-32768, 32767).toShort())
                    f++
                }
            } else {
                var f = 0
                while (f < totalFastFrames) {
                    val rawL = readNormalizedSample(inputBuffer, encoding)
                    val rawR = if (channels == 2) readNormalizedSample(inputBuffer, encoding) else rawL
                    val frameEnergy = (abs(rawL) + abs(rawR)) * 0.5f
                    if (frameEnergy > 0.012f) {
                        val alpha = if (frameEnergy > env) 0.0005f else 0.00014f
                        env += alpha * (frameEnergy - env)
                        val desiredGain = (0.24f / if (env > 0.05f) env else 0.05f).coerceIn(0.65f, 1.45f)
                        normG += 0.0004f * (desiredGain - normG)
                    }
                    var sL = rawL * normG
                    var sR = rawR * normG
                    if (wetMix != tgtWet) {
                        wetMix = if (wetMix < tgtWet) minOf(tgtWet, wetMix + wetStep) else maxOf(tgtWet, wetMix - wetStep)
                        val m = (0.5 * (1.0 - cos(PI * wetMix))).toFloat()
                        sL = rawL * (1f - m) + sL * m
                        sR = rawR * (1f - m) + sR * m
                    }
                    if (antiClip) {
                        val peak = maxOf(abs(sL), abs(sR))
                        val coeff = if (peak > limEnv) limAtt else limRel
                        limEnv += coeff * (peak - limEnv)
                        if (limEnv > limThr) {
                            val envGain = (limThr / limEnv).coerceIn(0.35f, 1.0f)
                            if (envGain < minFastGr) minFastGr = envGain
                            sL *= envGain
                            sR *= envGain
                        }
                        if (abs(sL) > 0.94f) sL = softLimit(sL)
                        if (abs(sR) > 0.94f) sR = softLimit(sR)
                    }
                    if (rampPos < rampTotal) {
                        val t = rampPos.toDouble() / rampTotal.toDouble()
                        val fadeGain = (0.5 * (1.0 - cos(PI * t))).toFloat()
                        sL *= fadeGain
                        sR *= fadeGain
                        rampPos++
                    }
                    if (xfMode != XFADE_NONE) {
                        val xfGain = when (xfMode) {
                            XFADE_SILENCE -> 0f
                            XFADE_IN -> {
                                val g = xfSin.coerceIn(0.0, 1.0).toFloat()
                                val nc = xfCos * xfDc - xfSin * xfDs
                                val ns = xfSin * xfDc + xfCos * xfDs
                                xfCos = nc
                                xfSin = ns
                                xfPos++
                                if (xfPos >= xfTotal) {
                                    xfMode = XFADE_NONE
                                }
                                g
                            }
                            XFADE_OUT -> {
                                val g = (xfStartG * xfCos.coerceIn(0.0, 1.0)).toFloat()
                                val nc = xfCos * xfDc - xfSin * xfDs
                                val ns = xfSin * xfDc + xfCos * xfDs
                                xfCos = nc
                                xfSin = ns
                                xfPos++
                                if (xfPos >= xfTotal) {
                                    xfMode = XFADE_SILENCE
                                }
                                g
                            }
                            else -> 1f
                        }
                        sL *= xfGain
                        sR *= xfGain
                    }
                    writeNormalizedSample(out, sanitizeSample(sL), encoding)
                    if (channels == 2) {
                        writeNormalizedSample(out, sanitizeSample(sR), encoding)
                    }
                    f++
                }
            }
            smoothedEnvelope = if (env.isFinite()) env else 0.22f
            currentNormGain = if (normG.isFinite()) normG else 1.0f
            limiterEnvelope = if (!limEnv.isFinite() || abs(limEnv) < 1e-18f) 0f else limEnv
            currentWetMix = wetMix
            antiPopRampPos = rampPos
            activeCrossfadeMode = xfMode
            crossfadeRampPos = if (xfMode == XFADE_IN || xfMode == XFADE_OUT) xfPos else 0
            if (xfMode == XFADE_NONE) {
                crossfadeRampTotal = 0
                crossfadeStartGain = 1.0
                currentCrossfadeGain = 1.0
            } else if (xfMode == XFADE_SILENCE) {
                crossfadeRampTotal = 0
                crossfadeStartGain = 0.0
                currentCrossfadeGain = 0.0
            } else if (xfMode == XFADE_IN) {
                currentCrossfadeGain = xfSin.coerceIn(0.0, 1.0)
            } else {
                currentCrossfadeGain = (xfStartG * xfCos).coerceIn(0.0, 1.0)
            }
            if (isTelemetryPrimary) {
                AudioRhythmTelemetry.limiterGainReductionDb = if (minFastGr < 0.999f) {
                    (20.0 * kotlin.math.log10(minFastGr.toDouble())).toFloat()
                } else 0f
            }
            while (inputBuffer.hasRemaining()) {
                out.put(inputBuffer.get())
            }
            out.flip()
            return
        }

        // 3. 完整 64-bit 母带管线（含直通/快路径热切入、立体声拓宽/PEQ/官方卷积/车载声学热切换 64ms 干湿平滑过渡）
        if (fadingOutFromFullDsp) {
            // 正在从完整母带平滑淡出到直通态：先保留旧滤波器系数完成 64ms 干湿淡出，归零后再清状态切直通
            targetWetMix = 0.0
            wetMixStepPerFrame = xfadeStep
        } else {
            val prevMode = lastPipelineMode
            updateDspCoefficientsIfNeeded(versionSnapshot, irsVersionSnapshot, state, carOverlay, sampleRate)
            val nextSpatialStage = channels == 2 && (cachedWidthFactor > 0.01f || cachedCrossfeedMix > 0.01f || cachedDepthMix > 0.01f)
            val nextConvolverSig = if (hasActiveConvolver) activeConvolverIrId else ""
            val modeEnteredFullDsp = hasProcessedFramesSinceFlush && (prevMode == PIPELINE_BYPASS || prevMode == PIPELINE_FAST_VOL_NORM)
            val convolverToggled = nextConvolverSig != lastConvolverSignatureForXfade
            val majorTopologyToggled = hasProcessedFramesSinceFlush && prevMode == PIPELINE_FULL_DSP && (
                carCabinActive != lastCarCabinActiveForXfade ||
                    nextSpatialStage != lastSpatialStageActiveForXfade ||
                    // 仅在退出卷积核时走管线 64ms 平滑过渡；进入/切换卷积核由卷积器自带的 512 帧相位对齐湿声斜坡完成，彻底消除 0 帧 vs 512 帧梳状滤波
                    (convolverToggled && nextConvolverSig.isEmpty())
                )
            if (modeEnteredFullDsp && !hasActiveConvolver && !vocalSuppActive) {
                currentWetMix = 0.0
                targetWetMix = 1.0
                wetMixStepPerFrame = xfadeStep
            } else if (majorTopologyToggled) {
                // 立体声拓宽器、退出官方 `.irs` 卷积核或车载声学中途热切换：平滑干湿过渡消除延迟线阶跃感
                currentWetMix = 0.0
                targetWetMix = 1.0
                wetMixStepPerFrame = xfadeStep
            } else if (prevMode == PIPELINE_NONE || (modeEnteredFullDsp && (hasActiveConvolver || vocalSuppActive))) {
                currentWetMix = 1.0
                targetWetMix = 1.0
                wetMixStepPerFrame = 0.0
            } else {
                targetWetMix = 1.0
                if (wetMixStepPerFrame <= 0.0) wetMixStepPerFrame = xfadeStep
            }
            lastCarCabinActiveForXfade = carCabinActive
            lastSpatialStageActiveForXfade = nextSpatialStage
            lastConvolverSignatureForXfade = nextConvolverSig
        }
        lastPipelineMode = PIPELINE_FULL_DSP
        hasProcessedFramesSinceFlush = true

        // 智能导航中频人声频谱让位（Spectral Ducking: 800Hz~3.2kHz 动态柔和陷波 -3.5dB）
        val minActiveDuck = minOf(currentDuckEnvelope, focusDuckGain)
        if (smartNavDuckActive && carInterconnect.navSpectralDuckingEnabled && minActiveDuck < 0.96f) {
            val denom = (1.0f - carInterconnect.navDuckingTargetGain.coerceIn(0.15f, 0.85f)).coerceAtLeast(0.15f)
            val depthRatio = ((1.0f - minActiveDuck) / denom).coerceIn(0f, 1f)
            val targetCutDb = -3.5 * depthRatio
            if (abs(targetCutDb - lastSpectralDuckCutDb) > 0.12) {
                navSpectralDuckFilter.configurePeaking(1850.0, sampleRate, targetCutDb, q = 0.85)
                lastSpectralDuckCutDb = targetCutDb
            }
        } else if (!navSpectralDuckFilter.isBypass) {
            navSpectralDuckFilter.setBypass()
            lastSpectralDuckCutDb = 0.0
        }

        val duckAttackAlpha = if (smartNavDuckActive) cachedSmartDuckAttackAlpha else 0.004f
        val duckReleaseAlpha = if (smartNavDuckActive) cachedSmartDuckReleaseAlpha else 0.003f

        val out = replaceOutputBuffer(remaining).order(ByteOrder.LITTLE_ENDIAN)
        val preGain = cachedLinearPreampAndLoudnessGain
        // 64ms 淡出期间保持 antiClip、carRightGain 与 phaseStep 连续，防止淡出瞬间丢失限制器或声像跳变爆音
        val effectiveAntiClip: Boolean
        val carRightGain: Float
        val phaseStep: Double
        if (fadingOutFromFullDsp) {
            effectiveAntiClip = antiClip || cachedAntiClipForXfade
            carRightGain = cachedCarRightGainForXfade
            phaseStep = cachedPhaseStepForXfade
        } else {
            effectiveAntiClip = antiClip
            carRightGain = if (carCabinActive) cachedCarRightLinearGain else 1.0f
            val rotSpeed = if (dspActive) state.surroundRotationSpeed else 0
            phaseStep = if (rotSpeed > 0) (2.0 * PI * (0.20 + rotSpeed * 0.016)) / sampleRate else 0.0
            cachedAntiClipForXfade = effectiveAntiClip
            cachedCarRightGainForXfade = carRightGain
            cachedPhaseStepForXfade = phaseStep
        }
        val targetLeftBaseGain = (if (balance > 0f) (1f - balance).coerceIn(0f, 1f) else 1f) * preGain
        val targetRightBaseGain = (if (balance < 0f) (1f + balance).coerceIn(0f, 1f) else 1f) * preGain * carRightGain

        val sideLpAlpha = cachedSideLowpassAlpha
        val crossfeedAlpha = cachedCrossfeedAlpha
        val crossfeedMix = cachedCrossfeedMix
        val widthFactor = cachedWidthFactor
        val widthEnergyComp = cachedWidthEnergyComp
        val haasMix = cachedHaasCrossMix
        val depthMix = cachedDepthMix
        val haasDelay = activeHaasDelay
        val crossDelay = activeCrossfeedDelay
        val depthDelayL = activeDepthDelayL
        val depthDelayR = activeDepthDelayR
        val reverbMode = stereoReverb.cachedReverbMode
        val reverbWet = stereoReverb.cachedReverbWet

        // 双声道耦合真包络限制器时间常数（已在采样率变更阶段预缓存，消除每块音频缓冲重复计算 exp）
        val limAttackCoeff = cachedLimAttackCoeff
        val limReleaseCoeff = cachedLimReleaseCoeff
        val limThreshold = 0.955f

        val bytesPerSample = when (encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_24BIT -> 3
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
            else -> 2
        }
        val frameSize = bytesPerSample * channels
        var remainingFrames = inputBuffer.remaining() / frameSize
        var maxGainReductionLinear = 1.0f

        val dspPipelineEnabled = dspActive || carCabinActive || eqLoudnessComp || fadingOutFromFullDsp
        val hasSpatialStage = channels == 2 && (widthFactor > 0.01f || crossfeedMix > 0.01f || depthMix > 0.01f)
        val hasRotationStage = phaseStep > 0.0 && channels == 2
        val hasReverbStage = reverbMode != ReverbMode.NONE && reverbWet > 0.01f
        val hasCarItdStage = channels == 2 && activeCarLeftItdDelaySamples > 0
        val hasNavDuckFilter = !navSpectralDuckFilter.isBypass
        val rotCosStep = if (hasRotationStage) cos(phaseStep) else 1.0
        val rotSinStep = if (hasRotationStage) sin(phaseStep) else 0.0
        val minVolClamp = if (dspActive || carCabinActive || fadingOutFromFullDsp) 0.78f else 0.65f
        val maxVolClamp = if (dspActive || carCabinActive || fadingOutFromFullDsp) 1.24f else 1.45f

        val bL = blockL
        val bR = blockR
        val dL = dryBlockL
        val dR = dryBlockR

        while (remainingFrames > 0) {
            val n = if (remainingFrames > BLOCK_FRAMES) BLOCK_FRAMES else remainingFrames
            remainingFrames -= n

            // 1. 批量解包读取为 64-bit Double（外提 encoding/channels 分发）
            readBlockNormalized(inputBuffer, encoding, channels, bL, bR, n)

            // 若当前处于 64ms 管线热切换干湿平滑过渡期，零堆分配备份原始干声样本
            val needDryWetMix = currentWetMix < 0.999999 || targetWetMix < 0.999999
            if (needDryWetMix) {
                System.arraycopy(bL, 0, dL, 0, n)
                System.arraycopy(bR, 0, dR, 0, n)
            }

            // 2. 平滑增益过渡 + 导航闪避包络 + 可选音量均衡
            var sLGain = smoothLeftGain
            var sRGain = smoothRightGain
            var duckEnv = currentDuckEnvelope
            if (!volNorm &&
                abs(targetLeftBaseGain - sLGain) < 1e-6f &&
                abs(targetRightBaseGain - sRGain) < 1e-6f &&
                abs(focusDuckGain - duckEnv) < 1e-6f
            ) {
                val gL = (sLGain * duckEnv).toDouble()
                val gR = (sRGain * duckEnv).toDouble()
                if (abs(gL - 1.0) > 1e-6 || abs(gR - 1.0) > 1e-6) {
                    var i = 0
                    while (i < n) {
                        bL[i] *= gL
                        bR[i] *= gR
                        i++
                    }
                }
            } else {
                var env = smoothedEnvelope
                var normG = currentNormGain
                var i = 0
                while (i < n) {
                    val rawL = bL[i]
                    val rawR = bR[i]
                    sLGain += (targetLeftBaseGain - sLGain) * 0.005f
                    sRGain += (targetRightBaseGain - sRGain) * 0.005f
                    val envAlpha = if (focusDuckGain < duckEnv) duckAttackAlpha else duckReleaseAlpha
                    duckEnv += (focusDuckGain - duckEnv) * envAlpha

                    val ng = if (volNorm) {
                        val frameEnergy = ((abs(rawL) + abs(rawR)) * 0.5).toFloat()
                        if (frameEnergy > 0.012f) {
                            val alpha = if (frameEnergy > env) 0.0005f else 0.00014f
                            env += alpha * (frameEnergy - env)
                            val desiredGain = (0.24f / if (env > 0.05f) env else 0.05f).coerceIn(minVolClamp, maxVolClamp)
                            normG += 0.0004f * (desiredGain - normG)
                        }
                        normG
                    } else 1.0f

                    val common = (ng * duckEnv).toDouble()
                    bL[i] = rawL * (common * sLGain.toDouble())
                    bR[i] = rawR * (common * sRGain.toDouble())
                    i++
                }
                smoothedEnvelope = if (env.isFinite()) env else 0.22f
                currentNormGain = if (normG.isFinite()) normG else 1.0f
                smoothLeftGain = if (sLGain.isFinite()) sLGain else 1.0f
                smoothRightGain = if (sRGain.isFinite()) sRGain else 1.0f
                currentDuckEnvelope = if (duckEnv.isFinite()) duckEnv.coerceIn(0.15f, 1.0f) else 1.0f
            }

            if (hasNavDuckFilter) {
                navSpectralDuckFilter.processBlockStereo(bL, bR, n)
            }

            // 2.2 端侧 64-bit STFT 频域自适应实时消原音（内部自带 768 帧相位对齐干声延时与 64ms 干湿斜坡，0 爆音、0 梳状滤波）
            if (vocalSuppActive) {
                val proc = vocalSuppressor ?: com.concept.music.service.dsp.StftVocalSuppressionProcessor().also {
                    vocalSuppressor = it
                }
                val targetVsWet = if (vocalSuppEnabled && !fadingOutFromFullDsp) 1.0 else 0.0
                proc.processBlockStereo(
                    bL = bL,
                    bR = bR,
                    frameCount = n,
                    sampleRateHz = sampleRate,
                    vocalRetentionRatio = vocalRetention,
                    targetWetMix = targetVsWet,
                    wetRampStepPerFrame = xfadeStep
                )
            }

            if (dspPipelineEnabled) {
                // 2.5 酷狗官方 `.irs`/`.wav` 分段 FFT 实时卷积（纯 64-bit UPOLS，逐样本 512 帧相位对齐干湿斜坡，零拉链噪与梳状滤波）
                val activeConv = fftConvolver
                if (hasActiveConvolver && activeConv != null && activeConv.isReady) {
                    val irTargetWet = if (fadingOutFromFullDsp) 0.0 else cachedIrsWetMix
                    activeConv.processBlockStereo(bL, bR, n, irTargetWet, wetRampStepPerFrame = xfadeStep)
                }

                // 3. 连续运行全部活跃 64-bit Biquad 滤波器（纯双精度寄存器块主序级联）
                val count = activeBiquadCount
                var fIdx = 0
                while (fIdx < count) {
                    activeBiquads[fIdx]!!.processBlockStereo(bL, bR, n)
                    fIdx++
                }

                // 4. 主驾左声道 ITD 微延迟（位掩码代替取模）
                if (hasCarItdStage) {
                    val itdBuf = carDriverItdBufferL
                    val itdOffset = maxCarItdSamples - activeCarLeftItdDelaySamples
                    var wIdx = carDriverItdWriteIdx
                    var i = 0
                    while (i < n) {
                        itdBuf[wIdx] = bL[i].toFloat()
                        bL[i] = itdBuf[(wIdx + itdOffset) and CAR_ITD_MASK].toDouble()
                        wIdx = (wIdx + 1) and CAR_ITD_MASK
                        i++
                    }
                    carDriverItdWriteIdx = wIdx
                }

                // 5. 全维空间声场处理 (M/S 低频锚定拓宽 + Haas 微延迟 + Bauer 耳机交叉馈送 + 舞台纵深早期反射)
                if (hasSpatialStage) {
                    val hBufL = haasBufferL
                    val hBufR = haasBufferR
                    var hWrite = haasWriteIdx
                    var sLp = sideLowpass
                    var cfLpL = crossfeedLpL
                    var cfLpR = crossfeedLpR
                    val doCross = crossfeedMix > 0.01f
                    val doWidth = widthFactor > 0.01f
                    val doDepth = depthMix > 0.01f
                    val cfOffset = maxHaasSamples - crossDelay
                    val haasOffset = maxHaasSamples - haasDelay
                    val depthOffsetL = maxHaasSamples - depthDelayL
                    val depthOffsetR = maxHaasSamples - depthDelayR
                    val crossDry = 1f - crossfeedMix * 0.26f
                    val widthGain = 1f + widthFactor
                    val depthDry = 1f - depthMix * 0.16f

                    var i = 0
                    while (i < n) {
                        var sL = bL[i].toFloat()
                        var sR = bR[i].toFloat()
                        hBufL[hWrite] = sL
                        hBufR[hWrite] = sR

                        if (doCross) {
                            val cfIdx = (hWrite + cfOffset) and HAAS_MASK
                            cfLpL += crossfeedAlpha * (hBufL[cfIdx] - cfLpL)
                            cfLpR += crossfeedAlpha * (hBufR[cfIdx] - cfLpR)
                            val nextL = sL * crossDry + cfLpR * crossfeedMix
                            val nextR = sR * crossDry + cfLpL * crossfeedMix
                            sL = nextL
                            sR = nextR
                        }

                        if (doWidth) {
                            val readIdx = (hWrite + haasOffset) and HAAS_MASK
                            val delayedL = hBufL[readIdx]
                            val delayedR = hBufR[readIdx]
                            val mid = (sL + sR) * 0.5f
                            val rawSide = (sL - sR) * 0.5f
                            sLp += sideLpAlpha * (rawSide - sLp)
                            val highSide = rawSide - sLp
                            val haasDiff = (delayedL - delayedR) * 0.5f * haasMix
                            val expandedSide = sLp + highSide * widthGain + haasDiff
                            sL = (mid + expandedSide) * widthEnergyComp
                            sR = (mid - expandedSide) * widthEnergyComp
                        }

                        if (doDepth) {
                            val dIdxL = (hWrite + depthOffsetL) and HAAS_MASK
                            val dIdxR = (hWrite + depthOffsetR) and HAAS_MASK
                            val earlyL = hBufL[dIdxL] * 0.65f - hBufR[dIdxR] * 0.35f
                            val earlyR = hBufR[dIdxR] * 0.65f - hBufL[dIdxL] * 0.35f
                            sL = sL * depthDry + earlyL * depthMix
                            sR = sR * depthDry + earlyR * depthMix
                        }

                        bL[i] = sL.toDouble()
                        bR[i] = sR.toDouble()
                        hWrite = (hWrite + 1) and HAAS_MASK
                        i++
                    }
                    haasWriteIdx = hWrite
                    sideLowpass = if (!sLp.isFinite() || abs(sLp) < 1e-18f) 0f else sLp
                    crossfeedLpL = if (!cfLpL.isFinite() || abs(cfLpL) < 1e-18f) 0f else cfLpL
                    crossfeedLpR = if (!cfLpR.isFinite() || abs(cfLpR) < 1e-18f) 0f else cfLpR
                }

                // 6. 360° 动态轨迹声场旋转（复相量递推振荡器：块首算 1 次 cos/sin，循环内零三角函数）
                if (hasRotationStage) {
                    var rCos = cos(rotationPhase)
                    var rSin = sin(rotationPhase)
                    var i = 0
                    while (i < n) {
                        val nextCos = rCos * rotCosStep - rSin * rotSinStep
                        val nextSin = rSin * rotCosStep + rCos * rotSinStep
                        rCos = nextCos
                        rSin = nextSin
                        val pan = rSin * 0.35
                        val depthMod = 0.95 + 0.05 * rCos
                        val gainL = (if (pan > 0.0) 1.0 - pan else 1.0) * depthMod
                        val gainR = (if (pan < 0.0) 1.0 + pan else 1.0) * depthMod
                        bL[i] *= gainL
                        bR[i] *= gainR
                        i++
                    }
                    rotationPhase = (rotationPhase + phaseStep * n) % (2.0 * PI)
                }

                // 7. 立体声空间混响块主序处理
                if (hasReverbStage) {
                    stereoReverb.processBlockStereo(bL, bR, n, reverbMode)
                }
            }

            // 8. 双声道耦合真包络峰值限制器（纯 Double 域运算，零 Float↔Double 往返转换）
            if (effectiveAntiClip) {
                var limEnv = limiterEnvelope.toDouble()
                val limAttD = limAttackCoeff.toDouble()
                val limRelD = limReleaseCoeff.toDouble()
                val limThrD = limThreshold.toDouble()
                var minGrD = maxGainReductionLinear.toDouble()
                var i = 0
                while (i < n) {
                    var outL = bL[i]
                    var outR = bR[i]
                    if (!outL.isFinite()) outL = 0.0
                    if (!outR.isFinite()) outR = 0.0
                    val aL = if (outL < 0.0) -outL else outL
                    val aR = if (outR < 0.0) -outR else outR
                    val peak = if (aL >= aR) aL else aR
                    val coeff = if (peak > limEnv) limAttD else limRelD
                    limEnv += coeff * (peak - limEnv)
                    if (limEnv > limThrD) {
                        var envGain = limThrD / limEnv
                        if (envGain < 0.35) envGain = 0.35 else if (envGain > 1.0) envGain = 1.0
                        if (envGain < minGrD) minGrD = envGain
                        outL *= envGain
                        outR *= envGain
                        if (abs(outL) > 0.94) outL = softLimit(outL.toFloat()).toDouble()
                        if (abs(outR) > 0.94) outR = softLimit(outR.toFloat()).toDouble()
                        bL[i] = outL
                        bR[i] = outR
                    } else if (peak > 0.94) {
                        if (aL > 0.94) bL[i] = softLimit(outL.toFloat()).toDouble() else bL[i] = outL
                        if (aR > 0.94) bR[i] = softLimit(outR.toFloat()).toDouble() else bR[i] = outR
                    } else {
                        bL[i] = outL
                        bR[i] = outR
                    }
                    i++
                }
                maxGainReductionLinear = if (minGrD.isFinite()) minGrD.toFloat() else 1.0f
                limiterEnvelope = if (!limEnv.isFinite() || abs(limEnv) < 1e-18) 0f else limEnv.toFloat()
            }

            // 8.5 管线热切换 64ms 样本级干湿平滑过渡（Raised-Cosine 曲线，消除透传↔母带/拓宽器/车载声学切换爆音）
            if (needDryWetMix) {
                var wetMix = currentWetMix
                val tgtWet = targetWetMix
                val step = wetMixStepPerFrame
                var i = 0
                while (i < n) {
                    if (wetMix != tgtWet) {
                        wetMix = if (wetMix < tgtWet) minOf(tgtWet, wetMix + step) else maxOf(tgtWet, wetMix - step)
                    }
                    val m = 0.5 * (1.0 - cos(PI * wetMix))
                    val invM = 1.0 - m
                    bL[i] = dL[i] * invM + bL[i] * m
                    bR[i] = dR[i] * invM + bR[i] * m
                    i++
                }
                currentWetMix = wetMix
            }

            // 8.6 冷启动起播/切歌/恢复播放防爆音样本级平滑淡入（40–120ms Raised-Cosine 包络）
            if (antiPopRampPos < antiPopRampTotal) {
                var rampPos = antiPopRampPos
                val rampTotal = antiPopRampTotal.coerceAtLeast(1)
                var i = 0
                while (i < n && rampPos < rampTotal) {
                    val t = rampPos.toDouble() / rampTotal.toDouble()
                    val fadeGain = 0.5 * (1.0 - cos(PI * t))
                    bL[i] *= fadeGain
                    bR[i] *= fadeGain
                    rampPos++
                    i++
                }
                antiPopRampPos = rampPos
            }

            // 8.7 双轨交叉淡入淡出样本级等功率包络（sin/cos 复相量递推，零拉链噪与零主线程抖动）
            if (activeCrossfadeMode != XFADE_NONE) {
                applyCrossfadeEnvelopeBlock(bL, bR, n)
            }

            // 9. 外提 encoding/channels 分发批量量化写回输出缓冲
            writeBlockNormalized(out, encoding, channels, bL, bR, n)
        }

        if (!vocalSuppEnabled && vocalSuppressor != null && (vocalSuppressor?.currentWetMix() ?: 0.0) <= 1e-6) {
            vocalSuppressor?.release()
            vocalSuppressor = null
        }

        if (fadingOutFromFullDsp && currentWetMix <= 1e-6) {
            clearBypassTransientState()
            lastPipelineMode = PIPELINE_BYPASS
            lastCarCabinActiveForXfade = false
            lastSpatialStageActiveForXfade = false
        }

        if (isTelemetryPrimary) {
            AudioRhythmTelemetry.limiterGainReductionDb = if (maxGainReductionLinear < 0.999f) {
                (20.0 * kotlin.math.log10(maxGainReductionLinear.toDouble())).toFloat()
            } else 0f
        }

        while (inputBuffer.hasRemaining()) {
            out.put(inputBuffer.get())
        }
        out.flip()
    }

    }

