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


internal inline fun sanitizeSample(v: Float): Float = if (v.isFinite()) v.coerceIn(-1f, 1f) else 0f

internal inline fun sanitizeSampleDouble(v: Double): Double = if (v.isFinite()) v.coerceIn(-1.0, 1.0) else 0.0

internal fun ConceptMasteringAudioProcessor.readBlockNormalized(
    buf: ByteBuffer,
    encoding: Int,
    channels: Int,
    dstL: DoubleArray,
    dstR: DoubleArray,
    frames: Int
) {
    when (encoding) {
        C.ENCODING_PCM_16BIT -> {
            if (channels == 2) {
                var i = 0
                while (i < frames) {
                    dstL[i] = buf.short.toDouble() * ConceptMasteringAudioProcessor.INV_32768
                    dstR[i] = buf.short.toDouble() * ConceptMasteringAudioProcessor.INV_32768
                    i++
                }
            } else {
                var i = 0
                while (i < frames) {
                    val v = buf.short.toDouble() * ConceptMasteringAudioProcessor.INV_32768
                    dstL[i] = v
                    dstR[i] = v
                    i++
                }
            }
        }
        C.ENCODING_PCM_FLOAT -> {
            if (channels == 2) {
                var i = 0
                while (i < frames) {
                    dstL[i] = sanitizeSample(buf.float).toDouble()
                    dstR[i] = sanitizeSample(buf.float).toDouble()
                    i++
                }
            } else {
                var i = 0
                while (i < frames) {
                    val v = sanitizeSample(buf.float).toDouble()
                    dstL[i] = v
                    dstR[i] = v
                    i++
                }
            }
        }
        C.ENCODING_PCM_24BIT -> {
            if (channels == 2) {
                var i = 0
                while (i < frames) {
                    val l0 = buf.get().toInt() and 0xFF
                    val l1 = buf.get().toInt() and 0xFF
                    val l2 = buf.get().toInt()
                    dstL[i] = ((l2 shl 16) or (l1 shl 8) or l0).toDouble() * ConceptMasteringAudioProcessor.INV_8388608
                    val r0 = buf.get().toInt() and 0xFF
                    val r1 = buf.get().toInt() and 0xFF
                    val r2 = buf.get().toInt()
                    dstR[i] = ((r2 shl 16) or (r1 shl 8) or r0).toDouble() * ConceptMasteringAudioProcessor.INV_8388608
                    i++
                }
            } else {
                var i = 0
                while (i < frames) {
                    val b0 = buf.get().toInt() and 0xFF
                    val b1 = buf.get().toInt() and 0xFF
                    val b2 = buf.get().toInt()
                    val v = ((b2 shl 16) or (b1 shl 8) or b0).toDouble() * ConceptMasteringAudioProcessor.INV_8388608
                    dstL[i] = v
                    dstR[i] = v
                    i++
                }
            }
        }
        C.ENCODING_PCM_32BIT -> {
            if (channels == 2) {
                var i = 0
                while (i < frames) {
                    dstL[i] = buf.int.toDouble() * ConceptMasteringAudioProcessor.INV_2147483648
                    dstR[i] = buf.int.toDouble() * ConceptMasteringAudioProcessor.INV_2147483648
                    i++
                }
            } else {
                var i = 0
                while (i < frames) {
                    val v = buf.int.toDouble() * ConceptMasteringAudioProcessor.INV_2147483648
                    dstL[i] = v
                    dstR[i] = v
                    i++
                }
            }
        }
        else -> {
            var i = 0
            while (i < frames) {
                val l = buf.short.toDouble() * ConceptMasteringAudioProcessor.INV_32768
                dstL[i] = l
                dstR[i] = if (channels == 2) buf.short.toDouble() * ConceptMasteringAudioProcessor.INV_32768 else l
                i++
            }
        }
    }
}

internal fun ConceptMasteringAudioProcessor.writeBlockNormalized(
    out: ByteBuffer,
    encoding: Int,
    channels: Int,
    srcL: DoubleArray,
    srcR: DoubleArray,
    frames: Int
) {
    when (encoding) {
        C.ENCODING_PCM_16BIT -> {
            if (channels == 2) {
                var i = 0
                while (i < frames) {
                    val vL = sanitizeSampleDouble(srcL[i])
                    val vR = sanitizeSampleDouble(srcR[i])
                    out.putShort((vL * 32767.0 + if (vL >= 0.0) 0.5 else -0.5).toInt().toShort())
                    out.putShort((vR * 32767.0 + if (vR >= 0.0) 0.5 else -0.5).toInt().toShort())
                    i++
                }
            } else {
                var i = 0
                while (i < frames) {
                    val mono = sanitizeSampleDouble((srcL[i] + srcR[i]) * 0.5)
                    out.putShort((mono * 32767.0 + if (mono >= 0.0) 0.5 else -0.5).toInt().toShort())
                    i++
                }
            }
        }
        C.ENCODING_PCM_FLOAT -> {
            if (channels == 2) {
                var i = 0
                while (i < frames) {
                    out.putFloat(sanitizeSample(srcL[i].toFloat()))
                    out.putFloat(sanitizeSample(srcR[i].toFloat()))
                    i++
                }
            } else {
                var i = 0
                while (i < frames) {
                    out.putFloat(sanitizeSample(((srcL[i] + srcR[i]) * 0.5).toFloat()))
                    i++
                }
            }
        }
        C.ENCODING_PCM_24BIT -> {
            if (channels == 2) {
                var i = 0
                while (i < frames) {
                    val vL = (sanitizeSampleDouble(srcL[i]) * 8388607.0).roundToInt().coerceIn(-8388608, 8388607)
                    out.put((vL and 0xFF).toByte())
                    out.put(((vL shr 8) and 0xFF).toByte())
                    out.put(((vL shr 16) and 0xFF).toByte())
                    val vR = (sanitizeSampleDouble(srcR[i]) * 8388607.0).roundToInt().coerceIn(-8388608, 8388607)
                    out.put((vR and 0xFF).toByte())
                    out.put(((vR shr 8) and 0xFF).toByte())
                    out.put(((vR shr 16) and 0xFF).toByte())
                    i++
                }
            } else {
                var i = 0
                while (i < frames) {
                    val v = (sanitizeSampleDouble((srcL[i] + srcR[i]) * 0.5) * 8388607.0).roundToInt().coerceIn(-8388608, 8388607)
                    out.put((v and 0xFF).toByte())
                    out.put(((v shr 8) and 0xFF).toByte())
                    out.put(((v shr 16) and 0xFF).toByte())
                    i++
                }
            }
        }
        C.ENCODING_PCM_32BIT -> {
            if (channels == 2) {
                var i = 0
                while (i < frames) {
                    out.putInt((sanitizeSampleDouble(srcL[i]) * 2147483647.0).roundToInt().coerceIn(Int.MIN_VALUE, Int.MAX_VALUE))
                    out.putInt((sanitizeSampleDouble(srcR[i]) * 2147483647.0).roundToInt().coerceIn(Int.MIN_VALUE, Int.MAX_VALUE))
                    i++
                }
            } else {
                var i = 0
                while (i < frames) {
                    val mono = sanitizeSampleDouble((srcL[i] + srcR[i]) * 0.5)
                    out.putInt((mono * 2147483647.0).roundToInt().coerceIn(Int.MIN_VALUE, Int.MAX_VALUE))
                    i++
                }
            }
        }
        else -> {
            var i = 0
            while (i < frames) {
                if (channels == 1) {
                    val mono = sanitizeSampleDouble((srcL[i] + srcR[i]) * 0.5)
                    out.putShort((mono * 32767.0).roundToInt().coerceIn(-32768, 32767).toShort())
                } else {
                    out.putShort((sanitizeSampleDouble(srcL[i]) * 32767.0).roundToInt().coerceIn(-32768, 32767).toShort())
                    out.putShort((sanitizeSampleDouble(srcR[i]) * 32767.0).roundToInt().coerceIn(-32768, 32767).toShort())
                }
                i++
            }
        }
    }
}

internal fun ConceptMasteringAudioProcessor.readNormalizedSampleAt(buf: ByteBuffer, pos: Int, encoding: Int): Float = when (encoding) {
    C.ENCODING_PCM_16BIT -> buf.getShort(pos).toFloat() / 32768f
    C.ENCODING_PCM_24BIT -> {
        val b0 = buf.get(pos).toInt() and 0xFF
        val b1 = buf.get(pos + 1).toInt() and 0xFF
        val b2 = buf.get(pos + 2).toInt()
        ((b2 shl 16) or (b1 shl 8) or b0).toFloat() / 8388608f
    }
    C.ENCODING_PCM_32BIT -> (buf.getInt(pos).toDouble() * ConceptMasteringAudioProcessor.INV_2147483648).toFloat()
    C.ENCODING_PCM_FLOAT -> sanitizeSample(buf.getFloat(pos))
    else -> buf.getShort(pos).toFloat() / 32768f
}

internal fun ConceptMasteringAudioProcessor.readNormalizedSample(buf: ByteBuffer, encoding: Int): Float = when (encoding) {
    C.ENCODING_PCM_16BIT -> buf.short.toFloat() / 32768f
    C.ENCODING_PCM_24BIT -> {
        val b0 = buf.get().toInt() and 0xFF
        val b1 = buf.get().toInt() and 0xFF
        val b2 = buf.get().toInt() // sign-extended
        val sample24 = (b2 shl 16) or (b1 shl 8) or b0
        sample24.toFloat() / 8388608f
    }
    C.ENCODING_PCM_32BIT -> (buf.int.toDouble() / 2147483648.0).toFloat()
    C.ENCODING_PCM_FLOAT -> sanitizeSample(buf.float)
    else -> buf.short.toFloat() / 32768f
}

internal fun ConceptMasteringAudioProcessor.writeNormalizedSample(out: ByteBuffer, sample: Float, encoding: Int) {
    val clamped = sanitizeSample(sample)
    when (encoding) {
        C.ENCODING_PCM_16BIT -> {
            out.putShort((clamped * 32767f).roundToInt().coerceIn(-32768, 32767).toShort())
        }
        C.ENCODING_PCM_24BIT -> {
            val v = (clamped * 8388607f).roundToInt().coerceIn(-8388608, 8388607)
            out.put((v and 0xFF).toByte())
            out.put(((v shr 8) and 0xFF).toByte())
            out.put(((v shr 16) and 0xFF).toByte())
        }
        C.ENCODING_PCM_32BIT -> {
            val v = (clamped.toDouble() * 2147483647.0).roundToInt().coerceIn(Int.MIN_VALUE, Int.MAX_VALUE)
            out.putInt(v)
        }
        C.ENCODING_PCM_FLOAT -> {
            out.putFloat(clamped)
        }
        else -> {
            out.putShort((clamped * 32767f).roundToInt().coerceIn(-32768, 32767).toShort())
        }
    }
}

internal fun softLimit(x: Float): Float {
    if (!x.isFinite()) return 0f
    val threshold = 0.94f
    val absX = abs(x)
    if (absX <= threshold) return x
    val sign = if (x >= 0f) 1f else -1f
    val excess = absX - threshold
    val headroom = 0.996f - threshold
    val compressed = threshold + headroom * (excess / (excess + headroom))
    return (sign * compressed).coerceIn(-0.996f, 0.996f)
}
