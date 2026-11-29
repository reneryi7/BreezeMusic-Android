package com.concept.music.service

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.AuxEffectInfo
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioTrackBufferSizeProvider
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.concept.music.MainActivity
import com.concept.music.R
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 64-bit 双精度系数双二阶滤波器 (Direct Form II Transposed Biquad Filter)
 * 用于 10 段参量均衡器 (PEQ)、重低音截止谐振 (45/60/85Hz)、人声通透激励与胆机温暖度塑形
 */
internal class BiquadStereoFilter {
    private var b0 = 1.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0

    var isBypass: Boolean = true
        private set

    // 采用 Direct Form I 状态变量（直接存储真实历史输入/输出采样 x1,x2,y1,y2），
    // 当用户在播放途中实时拖动 PEQ 推杆、修改 Q 值或切换音效预设时，系数更新不会引发内部状态阶跃爆音 (Zero-Zipper Noise)
    private var x1L = 0.0
    private var x2L = 0.0
    private var y1L = 0.0
    private var y2L = 0.0

    private var x1R = 0.0
    private var x2R = 0.0
    private var y1R = 0.0
    private var y2R = 0.0

    fun resetState() {
        x1L = 0.0; x2L = 0.0; y1L = 0.0; y2L = 0.0
        x1R = 0.0; x2R = 0.0; y1R = 0.0; y2R = 0.0
    }

    fun setBypass() {
        b0 = 1.0
        b1 = 0.0
        b2 = 0.0
        a1 = 0.0
        a2 = 0.0
        isBypass = true
    }

    fun configurePeaking(freqHz: Double, sampleRate: Int, gainDb: Double, q: Double = 1.414) {
        if (abs(gainDb) < 0.04 || sampleRate <= 0) {
            setBypass()
            return
        }
        val nyquist = sampleRate * 0.475
        val fc = freqHz.coerceIn(18.0, nyquist)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * fc / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q.coerceIn(0.25, 10.0))

        val a0 = 1.0 + alpha / a
        b0 = (1.0 + alpha * a) / a0
        b1 = (-2.0 * cosW0) / a0
        b2 = (1.0 - alpha * a) / a0
        a1 = (-2.0 * cosW0) / a0
        a2 = (1.0 - alpha / a) / a0
        isBypass = false
    }

    fun configureLowShelf(freqHz: Double, sampleRate: Int, gainDb: Double, slope: Double = 0.90) {
        if (abs(gainDb) < 0.04 || sampleRate <= 0) {
            setBypass()
            return
        }
        val nyquist = sampleRate * 0.475
        val fc = freqHz.coerceIn(18.0, nyquist)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * fc / sampleRate
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val s = slope.coerceIn(0.35, 2.5)
        val alpha = (sinW0 / 2.0) * sqrt((a + 1.0 / a) * (1.0 / s - 1.0) + 2.0)
        val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

        val a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
        b0 = (a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)) / a0
        b1 = (2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)) / a0
        b2 = (a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)) / a0
        a1 = (-2.0 * ((a - 1.0) + (a + 1.0) * cosW0)) / a0
        a2 = ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0
        isBypass = false
    }

    fun configureHighShelf(freqHz: Double, sampleRate: Int, gainDb: Double, slope: Double = 0.85) {
        if (abs(gainDb) < 0.04 || sampleRate <= 0) {
            setBypass()
            return
        }
        val nyquist = sampleRate * 0.475
        val fc = freqHz.coerceIn(200.0, nyquist)
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * fc / sampleRate
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)
        val s = slope.coerceIn(0.35, 2.5)
        val alpha = (sinW0 / 2.0) * sqrt((a + 1.0 / a) * (1.0 / s - 1.0) + 2.0)
        val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

        val a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
        b0 = (a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha)) / a0
        b1 = (-2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)) / a0
        b2 = (a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha)) / a0
        a1 = (2.0 * ((a - 1.0) - (a + 1.0) * cosW0)) / a0
        a2 = ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0
        isBypass = false
    }

    fun configureNotch(freqHz: Double, sampleRate: Int, gainDb: Double, q: Double = 2.5) {
        if (sampleRate <= 0) {
            setBypass()
            return
        }
        val cutDb = if (gainDb < -0.5) gainDb else -10.0
        configurePeaking(freqHz, sampleRate, cutDb, (q * 2.2).coerceIn(1.8, 10.0))
    }

    fun configureLowPass(freqHz: Double, sampleRate: Int, q: Double = 0.7071) {
        if (sampleRate <= 0) {
            setBypass()
            return
        }
        val nyquist = sampleRate * 0.475
        val fc = freqHz.coerceIn(20.0, nyquist)
        val w0 = 2.0 * PI * fc / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q.coerceIn(0.4, 4.0))

        val a0 = 1.0 + alpha
        b0 = ((1.0 - cosW0) * 0.5) / a0
        b1 = (1.0 - cosW0) / a0
        b2 = ((1.0 - cosW0) * 0.5) / a0
        a1 = (-2.0 * cosW0) / a0
        a2 = (1.0 - alpha) / a0
        isBypass = false
    }

    fun configureHighPass(freqHz: Double, sampleRate: Int, q: Double = 0.7071) {
        if (sampleRate <= 0) {
            setBypass()
            return
        }
        val nyquist = sampleRate * 0.475
        val fc = freqHz.coerceIn(16.0, nyquist)
        val w0 = 2.0 * PI * fc / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q.coerceIn(0.4, 4.0))

        val a0 = 1.0 + alpha
        b0 = ((1.0 + cosW0) * 0.5) / a0
        b1 = -(1.0 + cosW0) / a0
        b2 = ((1.0 + cosW0) * 0.5) / a0
        a1 = (-2.0 * cosW0) / a0
        a2 = (1.0 - alpha) / a0
        isBypass = false
    }

    fun configureBandPass(freqHz: Double, sampleRate: Int, q: Double = 1.0) {
        if (sampleRate <= 0) {
            setBypass()
            return
        }
        val nyquist = sampleRate * 0.475
        val fc = freqHz.coerceIn(25.0, nyquist)
        val w0 = 2.0 * PI * fc / sampleRate
        val cosW0 = cos(w0)
        val alpha = sin(w0) / (2.0 * q.coerceIn(0.35, 6.0))

        val a0 = 1.0 + alpha
        b0 = alpha / a0
        b1 = 0.0
        b2 = -alpha / a0
        a1 = (-2.0 * cosW0) / a0
        a2 = (1.0 - alpha) / a0
        isBypass = false
    }

    fun processLeft(x: Float): Float {
        if (isBypass) return x
        val inD = x.toDouble()
        val y = b0 * inD + b1 * x1L + b2 * x2L - a1 * y1L - a2 * y2L
        x2L = x1L
        x1L = inD
        y2L = y1L
        y1L = if (y.isFinite()) y.coerceIn(-4.0, 4.0) else 0.0
        return y1L.toFloat()
    }

    fun processRight(x: Float): Float {
        if (isBypass) return x
        val inD = x.toDouble()
        val y = b0 * inD + b1 * x1R + b2 * x2R - a1 * y1R - a2 * y2R
        x2R = x1R
        x1R = inD
        y2R = y1R
        y1R = if (y.isFinite()) y.coerceIn(-4.0, 4.0) else 0.0
        return y1R.toFloat()
    }
}


/**
 * 频带净化立体声 Schroeder/Freeverb 房间/大厅混响网络（4 并联阻尼梳状滤波器 + 2 级全通扩散器 + 0~80ms 独立预延迟）
 */
internal class StereoSchroederReverb {
    private val reverbInputHpf = BiquadStereoFilter()
    private val reverbInputLpf = BiquadStereoFilter()

    private val maxPreDelaySamples = 8192
    private val preDelayBuffer = FloatArray(maxPreDelaySamples)
    private var preDelayWriteIdx = 0
    private var activePreDelaySamples = 790

    private val baseCombLengths = intArrayOf(1116, 1188, 1277, 1356)
    private val baseAllpassLengths = intArrayOf(556, 441)
    private val combBuffersL = Array(4) { FloatArray(4096) }
    private val combBuffersR = Array(4) { FloatArray(4096) }
    private val combFilterStoreL = FloatArray(4)
    private val combFilterStoreR = FloatArray(4)
    private val combWriteIdxL = IntArray(4)
    private val combWriteIdxR = IntArray(4)
    private val combEffectiveLenL = IntArray(4) { 1116 }
    private val combEffectiveLenR = IntArray(4) { 1139 }

    private val allpassBuffersL = Array(2) { FloatArray(2048) }
    private val allpassBuffersR = Array(2) { FloatArray(2048) }
    private val allpassWriteIdxL = IntArray(2)
    private val allpassWriteIdxR = IntArray(2)
    private val allpassEffectiveLenL = IntArray(2) { 556 }
    private val allpassEffectiveLenR = IntArray(2) { 579 }

    var cachedReverbMode: ReverbMode = ReverbMode.NONE
        private set
    var cachedReverbWet: Float = 0f
        private set
    private var cachedReverbDamping = 0.35f

    fun resetAll() {
        reverbInputHpf.resetState()
        reverbInputLpf.resetState()
        clearBuffers()
    }

    fun setBypass() {
        reverbInputHpf.setBypass()
        reverbInputLpf.setBypass()
        cachedReverbMode = ReverbMode.NONE
        cachedReverbWet = 0f
    }

    fun clearBuffers() {
        preDelayBuffer.fill(0f)
        preDelayWriteIdx = 0
        for (i in 0 until 4) {
            combBuffersL[i].fill(0f)
            combBuffersR[i].fill(0f)
            combFilterStoreL[i] = 0f
            combFilterStoreR[i] = 0f
            combWriteIdxL[i] = 0
            combWriteIdxR[i] = 0
        }
        for (i in 0 until 2) {
            allpassBuffersL[i].fill(0f)
            allpassBuffersR[i].fill(0f)
            allpassWriteIdxL[i] = 0
            allpassWriteIdxR[i] = 0
        }
    }

    fun configure(sr: Int, newReverb: ReverbMode, state: AudioEffectState) {
        if (newReverb != cachedReverbMode) {
            if (newReverb == ReverbMode.NONE) {
                clearBuffers()
            }
            cachedReverbMode = newReverb
        }
        if (newReverb != ReverbMode.NONE) {
            val srScale = (sr / 44100f) * newReverb.roomScale.coerceIn(0.4f, 1.4f)
            val stereoSpread = (23 * (sr / 44100f)).toInt().coerceAtLeast(11)
            for (i in 0 until 4) {
                combEffectiveLenL[i] = (baseCombLengths[i] * srScale).toInt().coerceIn(128, combBuffersL[i].size - 4)
                combEffectiveLenR[i] = ((baseCombLengths[i] + stereoSpread) * srScale).toInt().coerceIn(128, combBuffersR[i].size - 4)
                if (combWriteIdxL[i] >= combEffectiveLenL[i]) combWriteIdxL[i] = 0
                if (combWriteIdxR[i] >= combEffectiveLenR[i]) combWriteIdxR[i] = 0
            }
            for (i in 0 until 2) {
                allpassEffectiveLenL[i] = (baseAllpassLengths[i] * srScale).toInt().coerceIn(64, allpassBuffersL[i].size - 4)
                allpassEffectiveLenR[i] = ((baseAllpassLengths[i] + stereoSpread) * srScale).toInt().coerceIn(64, allpassBuffersR[i].size - 4)
                if (allpassWriteIdxL[i] >= allpassEffectiveLenL[i]) allpassWriteIdxL[i] = 0
                if (allpassWriteIdxR[i] >= allpassEffectiveLenR[i]) allpassWriteIdxR[i] = 0
            }
            reverbInputHpf.configureHighPass(185.0, sr, q = 0.7071)
            reverbInputLpf.configureLowPass(6200.0, sr, q = 0.7071)
            val userWet = (state.reverbWetMix / 1000f).coerceIn(0f, 1f)
            cachedReverbWet = if (userWet <= 0.001f) {
                0f
            } else {
                (newReverb.wetMix * 0.55f + userWet * 0.45f).coerceIn(0.04f, 0.48f)
            }
            val userDamp = (state.reverbDamping / 1000f).coerceIn(0.05f, 0.90f)
            cachedReverbDamping = (newReverb.damping * 0.4f + userDamp * 0.6f).coerceIn(0.10f, 0.85f)
            val preDelaySamples = ((state.reverbPreDelayMs.coerceIn(0, 80) / 1000f) * sr).toInt()
            activePreDelaySamples = preDelaySamples.coerceIn(1, maxPreDelaySamples - 4)
        } else {
            reverbInputHpf.setBypass()
            reverbInputLpf.setBypass()
            cachedReverbWet = 0f
        }
    }

    fun processStereo(inL: Float, inR: Float, mode: ReverbMode, outPair: FloatArray) {
        val cleanL = reverbInputLpf.processLeft(reverbInputHpf.processLeft(inL))
        val cleanR = reverbInputLpf.processRight(reverbInputHpf.processRight(inR))
        val rawMono = (cleanL + cleanR) * 0.24f

        val preDelayReadIdx = (preDelayWriteIdx - activePreDelaySamples + maxPreDelaySamples) % maxPreDelaySamples
        val inputMono = preDelayBuffer[preDelayReadIdx]
        preDelayBuffer[preDelayWriteIdx] = rawMono
        preDelayWriteIdx = (preDelayWriteIdx + 1) % maxPreDelaySamples

        val feedback = mode.decayFeedback.coerceIn(0.25f, 0.84f)
        val damp1 = cachedReverbDamping
        val damp2 = 1f - damp1

        var sumL = 0f
        var sumR = 0f

        for (i in 0 until 4) {
            val bufL = combBuffersL[i]
            val idxL = combWriteIdxL[i]
            val delayedL = bufL[idxL]
            val storeL = delayedL * damp2 + combFilterStoreL[i] * damp1
            combFilterStoreL[i] = storeL
            bufL[idxL] = (inputMono + storeL * feedback).coerceIn(-2.0f, 2.0f)
            val nextIdxL = idxL + 1
            combWriteIdxL[i] = if (nextIdxL >= combEffectiveLenL[i]) 0 else nextIdxL
            sumL += delayedL

            val bufR = combBuffersR[i]
            val idxR = combWriteIdxR[i]
            val delayedR = bufR[idxR]
            val storeR = delayedR * damp2 + combFilterStoreR[i] * damp1
            combFilterStoreR[i] = storeR
            bufR[idxR] = (inputMono + storeR * feedback).coerceIn(-2.0f, 2.0f)
            val nextIdxR = idxR + 1
            combWriteIdxR[i] = if (nextIdxR >= combEffectiveLenR[i]) 0 else nextIdxR
            sumR += delayedR
        }

        var revL = sumL * 0.26f
        var revR = sumR * 0.26f

        for (i in 0 until 2) {
            val apBufL = allpassBuffersL[i]
            val apIdxL = allpassWriteIdxL[i]
            val bufOutL = apBufL[apIdxL]
            val newInL = (revL + bufOutL * 0.5f).coerceIn(-2.0f, 2.0f)
            apBufL[apIdxL] = newInL
            revL = bufOutL - revL * 0.5f
            val nextApL = apIdxL + 1
            allpassWriteIdxL[i] = if (nextApL >= allpassEffectiveLenL[i]) 0 else nextApL

            val apBufR = allpassBuffersR[i]
            val apIdxR = allpassWriteIdxR[i]
            val bufOutR = apBufR[apIdxR]
            val newInR = (revR + bufOutR * 0.5f).coerceIn(-2.0f, 2.0f)
            apBufR[apIdxR] = newInR
            revR = bufOutR - revR * 0.5f
            val nextApR = apIdxR + 1
            allpassWriteIdxR[i] = if (nextApR >= allpassEffectiveLenR[i]) 0 else nextApR
        }

        val wet = cachedReverbWet
        val dry = 1f - wet * 0.22f
        outPair[0] = inL * dry + revL * wet
        outPair[1] = inR * dry + revR * wet
    }
}
