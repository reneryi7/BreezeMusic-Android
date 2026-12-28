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


internal fun ConceptMasteringAudioProcessor.updateDspCoefficientsIfNeeded(
    versionSnapshot: Long,
    irsVersionSnapshot: Long,
    state: AudioEffectState,
    carOverlay: CarCabinDspOverlay,
    sampleRate: Int
) {
    if (versionSnapshot == lastConfigVersion &&
        irsVersionSnapshot == lastIrsAssetVersion &&
        sampleRate == lastConfiguredSampleRate
    ) return
    lastConfigVersion = versionSnapshot
    lastIrsAssetVersion = irsVersionSnapshot
    lastConfiguredSampleRate = sampleRate

    val sr = sampleRate.coerceIn(8000, 384000)
    val hasOfficialOnline = state.activeSourceType == SoundEffectSourceType.OFFICIAL_ONLINE && state.activeOfficialEffect != null
    val dspActive = state.isEnabled && (state.currentPreset != EffectPreset.OFF || hasOfficialOnline) && !state.isAbBypassActive
    val carCabinActive = carOverlay.active && !state.isAbBypassActive

    // 官方 `.irs` 分段 FFT 卷积引擎按需挂载与即时释放（原子读取 ActiveIrBundle，频域预计算与 FDL 均在后台完成，音频线程 O(1) 零分配零阻塞切换）
    val irBundle = if (dspActive && hasOfficialOnline) AudioEffectManager.activeIrBundle else null
    val activeIrId = irBundle?.effectId.orEmpty()
    if (irBundle != null && activeIrId.isNotEmpty() && activeIrId == state.activeOfficialEffect?.effectId) {
        val conv = fftConvolver ?: PartitionedFftConvolver().also { fftConvolver = it }
        if (!conv.isConfiguredFor(activeIrId, sr)) {
            val precomputed = AudioEffectManager.getPrecomputedIrSpectra(activeIrId, sr)
            if (precomputed != null) {
                val configured = conv.configureFromPrecomputed(precomputed)
                hasActiveConvolver = configured
                activeConvolverIrId = if (configured) activeIrId else ""
                if (isTelemetryPrimary) {
                    AudioEffectManager.currentConvolverFdlCapacityBins = if (configured) conv.fdlCapacityBins else 0
                    if (configured && !AudioEffectManager.dualDeckCrossfadeActiveHint) {
                        precomputed.trimUnusedWorkspaces()
                    }
                }
                if (configured && hasProcessedFramesSinceFlush) {
                    // 播放中途切入/切换官方卷积核：从 0.0 湿声沿卷积器自身 512 帧对齐干声平滑升起，零梳状滤波、零 10.7ms 跌落
                    conv.primeWetMix(0.0)
                }
            } else {
                hasActiveConvolver = false
                activeConvolverIrId = ""
                AudioEffectManager.requestPrecomputeActiveIrForSampleRate(sr)
            }
        } else {
            hasActiveConvolver = conv.isReady
            activeConvolverIrId = if (conv.isReady) activeIrId else ""
        }
        cachedIrsWetMix = (state.irsWetMix / 1000.0).coerceIn(0.0, 1.0)
    } else {
        if (fftConvolver != null) {
            fftConvolver?.release()
            fftConvolver = null
            if (isTelemetryPrimary) {
                AudioEffectManager.currentConvolverFdlCapacityBins = 0
            }
        }
        hasActiveConvolver = false
        activeConvolverIrId = ""
        cachedIrsWetMix = 0.0
    }

    if (!dspActive && !carCabinActive && !state.equalLoudnessCompensation) {
        eqFilters.forEach { it.setBypass() }
        hpfFilter.setBypass()
        lpfFilter.setBypass()
        bassShelfFilter.setBypass()
        bassPunchFilter.setBypass()
        bassCleanDipFilter.setBypass()
        transientPresenceFilter.setBypass()
        vocalMudCutFilter.setBypass()
        vocalPresenceFilter.setBypass()
        deEsserFilter.setBypass()
        vocalAirShelfFilter.setBypass()
        warmthBodyFilter.setBypass()
        warmthLowMidFilter.setBypass()
        carRoadBassFilter.setBypass()
        carRoadBassFilter.resetState()
        carDoorAntiBoomFilter.setBypass()
        carDoorAntiBoomFilter.resetState()
        carStageLiftFilter.setBypass()
        carStageLiftFilter.resetState()
        if (activeCarLeftItdDelaySamples != 0) {
            carDriverItdBufferL.fill(0f)
            carDriverItdWriteIdx = 0
        }
        activeCarLeftItdDelaySamples = 0
        cachedCarRightLinearGain = 1.0f
        hasActiveCarCabinFilter = false
        stereoReverb.setBypass()
        cachedLinearPreampAndLoudnessGain = 1.0f
        cachedWidthFactor = 0f
        cachedWidthEnergyComp = 1.0f
        cachedHaasCrossMix = 0f
        cachedCrossfeedMix = 0f
        cachedDepthMix = 0f
        haasBufferL.fill(0f)
        haasBufferR.fill(0f)
        haasWriteIdx = 0
        sideLowpass = 0f
        crossfeedLpL = 0f
        crossfeedLpR = 0f
        hasActiveEqBands = false
        hasActiveHpfLpf = false
        hasActiveBassFilter = false
        hasActiveVocalFilter = false
        hasActiveWarmthFilter = false
        activeBiquadCount = 0
        if (isTelemetryPrimary) {
            AudioRhythmTelemetry.headroomGainDb = 0f
        }
        return
    }

    // 1. 配置 10 段全参数均衡器 Biquad 级联 (支持独立频点、Q 值与 5 种滤波器拓扑)
    val tenBands = state.tenBandLevels
    val tenQs = state.tenBandQFactors
    val tenCenters = state.tenBandCenterHz
    val tenTypes = state.tenBandFilterTypes
    for (i in 0 until 10) {
        val freq = (tenCenters.getOrElse(i) { AudioEffectManager.DEFAULT_TEN_BAND_HZ[i] }).toDouble()
        val qVal = (tenQs.getOrElse(i) { 1.20f }).toDouble().coerceIn(0.30, 8.0)
        val fType = tenTypes.getOrElse(i) { PeqFilterType.PEAK }
        val rawMb = if (dspActive && i < tenBands.size) tenBands[i] else 0
        val gainDb = (rawMb / 100.0).coerceIn(-12.0, 12.0)

        when (fType) {
            PeqFilterType.PEAK -> eqFilters[i].configurePeaking(freq, sr, gainDb, q = qVal)
            PeqFilterType.LOW_SHELF -> eqFilters[i].configureLowShelf(freq, sr, gainDb, slope = (qVal / 1.2).coerceIn(0.4, 2.2))
            PeqFilterType.HIGH_SHELF -> eqFilters[i].configureHighShelf(freq, sr, gainDb, slope = (qVal / 1.2).coerceIn(0.4, 2.2))
            PeqFilterType.NOTCH -> {
                if (dspActive) eqFilters[i].configureNotch(freq, sr, gainDb, q = qVal)
                else eqFilters[i].setBypass()
            }
            PeqFilterType.BAND_PASS -> {
                if (dspActive) {
                    val focusDb = if (abs(gainDb) >= 0.5) gainDb.coerceIn(-8.0, 8.0) else 3.0
                    eqFilters[i].configurePeaking(freq, sr, focusDb, q = (qVal * 1.35).coerceIn(0.5, 8.0))
                } else {
                    eqFilters[i].setBypass()
                }
            }
        }
    }

    // 高通 (HPF) 与低通 (LPF) 边界滤波器配置（超 Nyquist 安全旁路）
    if (dspActive && state.highPassCutoffHz in 20..120 && state.highPassCutoffHz.toDouble() < sr * 0.45) {
        hpfFilter.configureHighPass(state.highPassCutoffHz.toDouble(), sr, q = 0.7071)
    } else {
        hpfFilter.setBypass()
    }
    if (dspActive && state.lowPassCutoffHz in 8000 until 19500 && state.lowPassCutoffHz.toDouble() < sr * 0.45) {
        lpfFilter.configureLowPass(state.lowPassCutoffHz.toDouble(), sr, q = 0.7071)
    } else {
        lpfFilter.setBypass()
    }

    // 计算当前 10 段 EQ 在低频/中高频已有的增益，防止预设同时开启 10 段 EQ 与声场调音时产生双重叠加过载
    val existingLowEqDb = if (dspActive && tenBands.size >= 2) {
        maxOf(0.0, ((tenBands[0] + tenBands[1]) / 200.0))
    } else 0.0
    val existingVocalEqDb = if (dspActive && tenBands.size >= 8) {
        maxOf(0.0, ((tenBands[6] + tenBands[7]) / 200.0))
    } else 0.0
    val existingHighEqDb = if (dspActive && tenBands.size >= 10) {
        maxOf(0.0, ((tenBands[8] + tenBands[9]) / 200.0))
    } else 0.0

    val lowOverlapScale = (1.0 - (existingLowEqDb / 14.0)).coerceIn(0.48, 1.0)
    val vocalOverlapScale = (1.0 - (existingVocalEqDb / 14.0)).coerceIn(0.50, 1.0)
    val highOverlapScale = (1.0 - (existingHighEqDb / 14.0)).coerceIn(0.50, 1.0)

    // 2. 配置纯线性 LTI 分频重低音与瞬态引擎：低架下潜 + 瞬态冲击 + 235Hz 防浑浊净空 + 3.15kHz 瞬态咬字清晰度
    val bassNorm = if (dspActive) (state.bassBoostStrength / 1000.0).coerceIn(0.0, 1.0) else 0.0
    val punchNorm = if (dspActive) (state.bassPunchStrength / 1000.0).coerceIn(0.0, 1.0) else 0.0
    val transientNorm = if (dspActive) (state.transientAttackStrength / 1000.0).coerceIn(0.0, 1.0) else 0.0
    val cutoffHz = state.bassCutoffHz.coerceIn(40, 120).toDouble()
    val loudnessLowDb = if (state.equalLoudnessCompensation) 3.0 else 0.0

    val shelfGainDb = (bassNorm * (if (cutoffHz <= 50.0) 5.2 else if (cutoffHz <= 65.0) 4.6 else 4.0) * lowOverlapScale) + loudnessLowDb
    val punchGainDb = ((punchNorm * 3.2 + bassNorm * 0.9 + transientNorm * 1.1) * lowOverlapScale)
    val punchFreq = (cutoffHz * 1.32).coerceIn(52.0, 138.0)
    val cleanMudCutDb = -((bassNorm * 1.3) + (punchNorm * 0.8)).coerceIn(0.0, 1.9)

    bassShelfFilter.configureLowShelf(cutoffHz * 1.05, sr, shelfGainDb, slope = 0.88)
    bassPunchFilter.configurePeaking(punchFreq, sr, punchGainDb, q = 1.28)
    bassCleanDipFilter.configurePeaking(235.0, sr, cleanMudCutDb, q = 1.40)
    transientPresenceFilter.configurePeaking(3150.0, sr, transientNorm * 2.4 * vocalOverlapScale, q = 1.45)

    cachedSideLowpassAlpha = ((2.0 * PI * 140.0) / sr).coerceIn(0.005, 0.06).toFloat()
    cachedCrossfeedAlpha = ((2.0 * PI * 720.0) / sr).coerceIn(0.02, 0.18).toFloat()

    // 3. 配置纯线性 LTI 人声通透度、齿音柔化 (De-Esser) 与极高频空气泛音 (Air Shelf)
    val clarityNorm = if (dspActive) (state.vocalClarityStrength / 1000.0).coerceIn(0.0, 1.0) else 0.0
    val deEsserNorm = if (dspActive) (state.deEsserStrength / 1000.0).coerceIn(0.0, 1.0) else 0.0
    val airNorm = if (dspActive) (state.trebleAirStrength / 1000.0).coerceIn(0.0, 1.0) else 0.0
    val warmthNorm = if (dspActive) (state.analogWarmthStrength / 1000.0).coerceIn(0.0, 1.0) else 0.0
    val loudnessHighDb = if (state.equalLoudnessCompensation) 2.4 else 0.0

    vocalMudCutFilter.configurePeaking(265.0, sr, -clarityNorm * 1.6, q = 1.20)
    val vocalPresenceDb = clarityNorm * 3.6 * vocalOverlapScale
    vocalPresenceFilter.configurePeaking(2750.0, sr, vocalPresenceDb, q = 1.08)
    val netDeEssDb = -(deEsserNorm * 3.4 + clarityNorm * 0.6).coerceIn(0.0, 4.0)
    deEsserFilter.configurePeaking(6200.0, sr, netDeEssDb, q = 2.20)

    val netAirShelfDb = ((clarityNorm * 2.2 + airNorm * 4.2) * highOverlapScale) + loudnessHighDb - (warmthNorm * 1.8)
    vocalAirShelfFilter.configureHighShelf(11500.0, sr, netAirShelfDb, slope = 0.80)

    // 4. 配置纯线性 LTI 黑胶与黄金胆机温暖度（170Hz 饱满醇厚基音 + 350Hz 丝绒中低频润色，100% 零非线性失真）
    warmthBodyFilter.configurePeaking(170.0, sr, warmthNorm * 2.8 * lowOverlapScale, q = 0.85)
    warmthLowMidFilter.configurePeaking(350.0, sr, warmthNorm * 1.8, q = 1.05)

    // 5. 配置 3D 环绕声场宽度、Bauer 交叉馈送、舞台纵深与车载座舱声学矩阵
    val virtNorm = if (dspActive) (state.virtualizerStrength / 1000f).coerceIn(0f, 1f) else 0f
    val depthNorm = if (dspActive) (state.soundstageDepthStrength / 1000f).coerceIn(0f, 1f) else 0f
    val crossfeedNorm = if (dspActive && !carCabinActive) (state.crossfeedStrength / 1000f).coerceIn(0f, 1f) else 0f
    val carWidthExtra = if (carCabinActive) carOverlay.stereoWidthBoost.coerceIn(0f, 0.50f) else 0f

    cachedWidthFactor = (virtNorm * 1.05f + carWidthExtra).coerceIn(0f, 1.25f)
    cachedWidthEnergyComp = if (cachedWidthFactor > 0.01f) {
        1f / sqrt(1f + cachedWidthFactor * 0.25f)
    } else {
        1.0f
    }
    cachedHaasCrossMix = virtNorm * 0.20f + carWidthExtra * 0.16f
    cachedCrossfeedMix = crossfeedNorm * 0.28f
    cachedDepthMix = (depthNorm * 0.20f + if (carCabinActive && carOverlay.stageLiftDb > 0.1f) 0.05f else 0f).coerceIn(0f, 0.24f)

    if (carCabinActive) {
        carRoadBassFilter.configureLowShelf(62.0, sr, carOverlay.roadNoiseSubBoostDb.toDouble() * lowOverlapScale, slope = 0.85)
        carDoorAntiBoomFilter.configurePeaking(235.0, sr, carOverlay.doorAntiBoomCutDb.toDouble(), q = 1.65)
        carStageLiftFilter.configurePeaking(3450.0, sr, carOverlay.stageLiftDb.toDouble() * vocalOverlapScale, q = 1.15)
        val rawItdSamples = (carOverlay.leftChannelItdDelayMs / 1000f) * sr
        activeCarLeftItdDelaySamples = if (carOverlay.leftChannelItdDelayMs.isFinite() &&
            carOverlay.leftChannelItdDelayMs > 0.05f &&
            rawItdSamples.isFinite()
        ) {
            rawItdSamples.roundToInt().coerceIn(0, maxCarItdSamples - 4)
        } else 0
        cachedCarRightLinearGain = if (carOverlay.rightDistanceTrimDb.isFinite() && abs(carOverlay.rightDistanceTrimDb) > 0.05f) {
            (10.0.pow(carOverlay.rightDistanceTrimDb.toDouble() / 20.0)).toFloat().let {
                if (it.isFinite()) it.coerceIn(0.75f, 1.35f) else 1.0f
            }
        } else 1.0f
        hasActiveCarCabinFilter = !carRoadBassFilter.isBypass || !carDoorAntiBoomFilter.isBypass || !carStageLiftFilter.isBypass
    } else {
        carRoadBassFilter.setBypass()
        carRoadBassFilter.resetState()
        carDoorAntiBoomFilter.setBypass()
        carDoorAntiBoomFilter.resetState()
        carStageLiftFilter.setBypass()
        carStageLiftFilter.resetState()
        if (activeCarLeftItdDelaySamples != 0) {
            carDriverItdBufferL.fill(0f)
            carDriverItdWriteIdx = 0
        }
        activeCarLeftItdDelaySamples = 0
        cachedCarRightLinearGain = 1.0f
        hasActiveCarCabinFilter = false
    }

    activeHaasDelay = ((0.00058f * sr).toInt()).coerceIn(12, maxHaasSamples - 4)
    activeCrossfeedDelay = ((0.00028f * sr).toInt()).coerceIn(6, maxHaasSamples - 4)
    activeDepthDelayL = ((0.0036f * sr).toInt()).coerceIn(48, maxHaasSamples - 4)
    activeDepthDelayR = ((0.0047f * sr).toInt()).coerceIn(64, maxHaasSamples - 4)

    // 6. 配置空间混响房间尺寸、预延迟、干湿比与高频阻尼
    val newReverb = if (dspActive) state.reverbMode else ReverbMode.NONE
    stereoReverb.configure(sr, newReverb, state)

    // 7. 智能动态余量校准 (Smart Transparent Headroom Calibration)：
    // 仅在频段综合增益超出安全阈值时执行温和预衰减（最高不超过 -3.2 dB），既避免低频满载破音，又绝不造成预设音量骤降
    var maxCascadeBoostDb = 0.0
    if (dspActive || carCabinActive) {
        if (dspActive) {
            AudioEffectManager.evaluatePeqMagnitudesBatch(ConceptMasteringAudioProcessor.PROBE_FREQS, state, sr.toDouble(), probePeqDbScratch)
        }
        for (idx in ConceptMasteringAudioProcessor.PROBE_FREQS.indices) {
            val pf = ConceptMasteringAudioProcessor.PROBE_FREQS[idx]
            val peqDb = if (dspActive) probePeqDbScratch[idx].toDouble() else 0.0
            val extraBassDb = if (pf <= 110.0) (shelfGainDb * 0.70 + punchGainDb * 0.55) else 0.0
            val extraVocalDb = if (pf in 2000.0..4500.0) (vocalPresenceDb * 0.75) else if (pf >= 9000.0) maxOf(0.0, netAirShelfDb * 0.65) else 0.0
            val extraWarmthDb = if (pf in 120.0..380.0) (warmthNorm * 2.2) else 0.0
            val extraCarDb = if (carCabinActive) {
                val carSub = if (pf <= 95.0) carOverlay.roadNoiseSubBoostDb * 0.75 else 0.0
                val carStage = if (pf in 2400.0..4600.0) carOverlay.stageLiftDb * 0.75 else 0.0
                val carRightTrim = maxOf(0.0, carOverlay.rightDistanceTrimDb.toDouble())
                carSub + carStage + carRightTrim
            } else 0.0
            val combinedDb = peqDb + extraBassDb + extraVocalDb + extraWarmthDb + extraCarDb
            if (combinedDb > maxCascadeBoostDb) {
                maxCascadeBoostDb = combinedDb
            }
        }
    } else if (state.equalLoudnessCompensation) {
        maxCascadeBoostDb = 3.0
    }

    val preampDb = if (dspActive && state.preampGainDb.isFinite()) state.preampGainDb.toDouble().coerceIn(-12.0, 12.0) else 0.0
    val loudnessDb = if (dspActive) (state.loudnessGainMb / 100.0).coerceIn(0.0, 15.0) * 0.45 else 0.0
    val totalBoostPeakDb = maxCascadeBoostDb + maxOf(0.0, preampDb)
    val headroomPadDb = if (state.antiClippingEnabled && totalBoostPeakDb > 3.2) {
        -((totalBoostPeakDb - 3.2) * 0.36).coerceIn(0.0, 3.2)
    } else 0.0
    if (isTelemetryPrimary) {
        AudioRhythmTelemetry.headroomGainDb = headroomPadDb.toFloat()
    }

    val netGainDb = (preampDb + loudnessDb + headroomPadDb).coerceIn(-12.0, 9.0)
    cachedLinearPreampAndLoudnessGain = (10.0.pow(netGainDb / 20.0)).toFloat()

    hasActiveEqBands = eqFilters.any { !it.isBypass }
    hasActiveHpfLpf = !hpfFilter.isBypass || !lpfFilter.isBypass
    hasActiveBassFilter = !bassShelfFilter.isBypass || !bassPunchFilter.isBypass || !bassCleanDipFilter.isBypass || !transientPresenceFilter.isBypass
    hasActiveVocalFilter = !vocalMudCutFilter.isBypass || !vocalPresenceFilter.isBypass || !deEsserFilter.isBypass || !vocalAirShelfFilter.isBypass
    hasActiveWarmthFilter = !warmthBodyFilter.isBypass || !warmthLowMidFilter.isBypass

    // 压实活跃 64-bit Biquad 滤波器列表，音频块处理期间零无效分支判断
    var nActive = 0
    fun addIfActive(f: BiquadStereoFilter) {
        if (!f.isBypass) activeBiquads[nActive++] = f
    }
    addIfActive(hpfFilter)
    addIfActive(lpfFilter)
    for (i in 0 until 10) addIfActive(eqFilters[i])
    addIfActive(bassShelfFilter)
    addIfActive(bassPunchFilter)
    addIfActive(bassCleanDipFilter)
    addIfActive(transientPresenceFilter)
    addIfActive(vocalMudCutFilter)
    addIfActive(vocalPresenceFilter)
    addIfActive(deEsserFilter)
    addIfActive(vocalAirShelfFilter)
    addIfActive(warmthBodyFilter)
    addIfActive(warmthLowMidFilter)
    addIfActive(carRoadBassFilter)
    addIfActive(carDoorAntiBoomFilter)
    addIfActive(carStageLiftFilter)
    activeBiquadCount = nActive
}

/**
 * 只读采样当前音频帧的三频能量与节拍脉冲（绝对偏移读取，零 ByteBuffer.duplicate() 堆分配）
 */
internal fun ConceptMasteringAudioProcessor.sampleRhythmTelemetryFromBuffer(buf: ByteBuffer, encoding: Int, channels: Int, sampleRate: Int) {
    val bytesPerSample = when (encoding) {
        C.ENCODING_PCM_16BIT -> 2
        C.ENCODING_PCM_24BIT -> 3
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
        else -> 2
    }
    val frameSize = bytesPerSample * channels
    val basePos = buf.position()
    val totalFrames = (buf.limit() - basePos) / frameSize
    if (totalFrames <= 0) return

    val stride = (totalFrames / 64).coerceAtLeast(1)
    val alphaBass = ((2.0 * PI * 130.0 * stride) / sampleRate).coerceIn(0.02, 0.45).toFloat()
    val alphaMid = ((2.0 * PI * 1800.0 * stride) / sampleRate).coerceIn(0.08, 0.75).toFloat()

    var sumBassSq = 0f
    var sumMidSq = 0f
    var sumHighSq = 0f
    var count = 0
    var lpBass = telLpBass
    var lpMid = telLpMid

    var frameIdx = 0
    while (frameIdx < totalFrames) {
        val pos = basePos + frameIdx * frameSize
        val sL = readNormalizedSampleAt(buf, pos, encoding)
        val sR = if (channels == 2) readNormalizedSampleAt(buf, pos + bytesPerSample, encoding) else sL
        val mono = (sL + sR) * 0.5f

        lpBass += alphaBass * (mono - lpBass)
        lpMid += alphaMid * (mono - lpMid)
        val bassComp = lpBass
        val midComp = lpMid - lpBass
        val highComp = mono - lpMid

        sumBassSq += bassComp * bassComp
        sumMidSq += midComp * midComp
        sumHighSq += highComp * highComp
        count++
        frameIdx += stride
    }
    telLpBass = if (lpBass.isFinite()) lpBass else 0f
    telLpMid = if (lpMid.isFinite()) lpMid else 0f

    if (count > 0) {
        val rawBass = (sqrt((sumBassSq / count).coerceAtLeast(0f)) * 4.2f).let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0f }
        val rawMid = (sqrt((sumMidSq / count).coerceAtLeast(0f)) * 4.8f).let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0f }
        val rawHigh = (sqrt((sumHighSq / count).coerceAtLeast(0f)) * 6.5f).let { if (it.isFinite()) it.coerceIn(0f, 1f) else 0f }

        val bassAttack = if (rawBass > telSmoothBass) 0.42f else 0.14f
        val midAttack = if (rawMid > telSmoothMid) 0.38f else 0.16f
        val highAttack = if (rawHigh > telSmoothHigh) 0.45f else 0.18f

        telSmoothBass += bassAttack * (rawBass - telSmoothBass)
        telSmoothMid += midAttack * (rawMid - telSmoothMid)
        telSmoothHigh += highAttack * (rawHigh - telSmoothHigh)

        val bassDelta = (rawBass - telPrevBass).coerceAtLeast(0f)
        telPrevBass = rawBass * 0.7f + telPrevBass * 0.3f
        telBeatImpulse = if (bassDelta > 0.06f) {
            (telBeatImpulse * 0.5f + bassDelta * 2.6f).coerceIn(0f, 1f)
        } else {
            (telBeatImpulse * 0.84f).coerceAtLeast(0f)
        }

        AudioRhythmTelemetry.bassEnergy = telSmoothBass
        AudioRhythmTelemetry.midEnergy = telSmoothMid
        AudioRhythmTelemetry.highEnergy = telSmoothHigh
        AudioRhythmTelemetry.overallLevel = (telSmoothBass * 0.45f + telSmoothMid * 0.35f + telSmoothHigh * 0.20f).coerceIn(0f, 1f)
        AudioRhythmTelemetry.beatImpulse = telBeatImpulse
        AudioRhythmTelemetry.lastUpdateMs = System.currentTimeMillis()

        telBinsScratch[0] = (telSmoothBass * 0.95f + telBeatImpulse * 0.15f).coerceIn(0f, 1f)
        telBinsScratch[1] = (telSmoothBass * 1.02f + telBeatImpulse * 0.12f).coerceIn(0f, 1f)
        telBinsScratch[2] = (telSmoothBass * 0.72f + telSmoothMid * 0.32f).coerceIn(0f, 1f)
        telBinsScratch[3] = (telSmoothBass * 0.38f + telSmoothMid * 0.65f).coerceIn(0f, 1f)
        telBinsScratch[4] = (telSmoothMid * 0.92f).coerceIn(0f, 1f)
        telBinsScratch[5] = (telSmoothMid * 1.00f).coerceIn(0f, 1f)
        telBinsScratch[6] = (telSmoothMid * 0.75f + telSmoothHigh * 0.30f).coerceIn(0f, 1f)
        telBinsScratch[7] = (telSmoothMid * 0.42f + telSmoothHigh * 0.64f).coerceIn(0f, 1f)
        telBinsScratch[8] = (telSmoothHigh * 0.92f).coerceIn(0f, 1f)
        telBinsScratch[9] = (telSmoothHigh * 0.78f).coerceIn(0f, 1f)
        AudioRhythmTelemetry.updateBins(telBinsScratch)
    }
}

