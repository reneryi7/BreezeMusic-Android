package com.concept.music.service.usb

import androidx.media3.common.C
import com.concept.music.BuildConfig
import java.nio.ByteBuffer

data class NativeUsbVolumeRange(
    val supported: Boolean = false,
    val muteSupported: Boolean = false,
    val minUnit256Db: Int = -128 * 256,
    val maxUnit256Db: Int = 0,
    val resUnit256Db: Int = 256,
    val curUnit256Db: Int = 0
)

data class NativeUsbDacCapabilities(
    val uacVersion: Int = 0,
    val isHighSpeed: Boolean = false,
    val maxBitDepth: Int = 16,
    val maxChannels: Int = 2,
    val hasAsyncEndpoint: Boolean = false,
    val volumeRange: NativeUsbVolumeRange = NativeUsbVolumeRange(),
    val supportedSampleRates: List<Int> = emptyList()
) {
    val uacVersionLabel: String
        get() = when (uacVersion) {
            2 -> "UAC 2.0"
            1 -> "UAC 1.0"
            else -> ""
        }
}

data class NativeUsbStreamConfig(
    val status: Int,
    val sampleRateHz: Int,
    val dacBitDepth: Int,
    val dacSubslotBytes: Int,
    val altSetting: Int,
    val isAsyncFeedback: Boolean
) {
    val isSuccess: Boolean get() = status == 0 && sampleRateHz > 0
}

data class NativeUsbStreamStats(
    val framesSubmitted: Long = 0L,
    val framesCompleted: Long = 0L,
    val underrunCount: Long = 0L,
    val ringBufferedBytes: Long = 0L,
    val isAsyncFeedbackActive: Boolean = false,
    val deviceFaulted: Boolean = false,
    val lastErrorCode: Int = 0,
    val urbSubmitted: Long = 0L,
    val urbCompletedOk: Long = 0L,
    val urbFailed: Long = 0L,
    val lastUrbErrno: Int = 0,
    val nonZeroPcmFrames: Long = 0L,
    val framesInFlight: Long = 0L
)

/**
 * 极薄 JNI 桥接层（惰性加载 `libbreeze_usbdac.so`）：
 * - 未开启 USB 独占或未接入 USB DAC 时永不触发 `System.loadLibrary`，保证冷启动 0ms 增量与 0 常驻内存；
 * - 车机独立版 (`IS_CAR_FLAVOR`) 直接短路返回 `false`，绝不尝试加载任何 `.so`；
 * - 捕获 `UnsatisfiedLinkError` / JVM 单测环境异常，确保任何异常设备零崩溃。
 */
object UsbDacNativeBridge {
    const val ENC_PCM_16 = 1
    const val ENC_PCM_24 = 2
    const val ENC_PCM_32 = 3
    const val ENC_PCM_FLOAT = 4

    const val STATS_ARRAY_SIZE = 13

    private val loadLock = Any()
    @Volatile
    private var loadAttempted = false
    @Volatile
    private var libraryLoaded = false

    fun isLoaded(): Boolean = libraryLoaded

    fun ensureLoaded(): Boolean {
        if (BuildConfig.IS_CAR_FLAVOR) return false
        if (libraryLoaded) return true
        if (loadAttempted) return false
        synchronized(loadLock) {
            if (libraryLoaded) return true
            if (loadAttempted) return false
            loadAttempted = true
            libraryLoaded = try {
                System.loadLibrary("breeze_usbdac")
                true
            } catch (_: UnsatisfiedLinkError) {
                false
            } catch (_: Throwable) {
                false
            }
            return libraryLoaded
        }
    }

    fun mapMedia3EncodingToNative(media3Encoding: Int): Int = when (media3Encoding) {
        C.ENCODING_PCM_16BIT -> ENC_PCM_16
        C.ENCODING_PCM_24BIT -> ENC_PCM_24
        C.ENCODING_PCM_32BIT -> ENC_PCM_32
        C.ENCODING_PCM_FLOAT -> ENC_PCM_FLOAT
        else -> ENC_PCM_16
    }

    fun openDevice(
        fd: Int,
        rawDescriptors: ByteArray,
        isHighSpeedHint: Int = -1,
        vendorId: Int = 0,
        productId: Int = 0
    ): Long {
        if (!ensureLoaded()) return -38L // -ENOSYS
        return try {
            nativeOpenDevice(fd, rawDescriptors, isHighSpeedHint, vendorId, productId)
        } catch (_: Throwable) {
            -38L
        }
    }

    fun getCapabilities(handle: Long): NativeUsbDacCapabilities? {
        if (!libraryLoaded || handle <= 0L) return null
        val packed = try {
            nativeGetCapabilities(handle)
        } catch (_: Throwable) {
            null
        } ?: return null
        if (packed.size < 12) return null
        val nRates = packed[11].coerceAtLeast(0).coerceAtMost(packed.size - 12)
        val rates = ArrayList<Int>(nRates)
        for (i in 0 until nRates) {
            val r = packed[12 + i]
            if (r > 0) rates.add(r)
        }
        return NativeUsbDacCapabilities(
            uacVersion = packed[0],
            isHighSpeed = packed[1] != 0,
            maxBitDepth = packed[2].coerceAtLeast(16),
            maxChannels = packed[3].coerceAtLeast(1),
            hasAsyncEndpoint = packed[4] != 0,
            volumeRange = NativeUsbVolumeRange(
                supported = packed[5] != 0,
                muteSupported = packed[6] != 0,
                minUnit256Db = packed[7],
                maxUnit256Db = packed[8],
                resUnit256Db = packed[9].coerceAtLeast(1),
                curUnit256Db = packed[10]
            ),
            supportedSampleRates = rates
        )
    }

    fun configureStream(
        handle: Long,
        sampleRateHz: Int,
        nativeEncoding: Int,
        channels: Int
    ): NativeUsbStreamConfig {
        if (!libraryLoaded || handle <= 0L) {
            return NativeUsbStreamConfig(-19, 0, 0, 0, 0, false)
        }
        val arr = try {
            nativeConfigureStream(handle, sampleRateHz, nativeEncoding, channels)
        } catch (_: Throwable) {
            null
        } ?: return NativeUsbStreamConfig(-19, 0, 0, 0, 0, false)
        if (arr.size < 6) {
            return NativeUsbStreamConfig(-22, 0, 0, 0, 0, false)
        }
        return NativeUsbStreamConfig(
            status = arr[0],
            sampleRateHz = arr[1],
            dacBitDepth = arr[2],
            dacSubslotBytes = arr[3],
            altSetting = arr[4],
            isAsyncFeedback = arr[5] != 0
        )
    }

    fun startStream(handle: Long): Int {
        if (!libraryLoaded || handle <= 0L) return -19
        return try { nativeStartStream(handle) } catch (_: Throwable) { -19 }
    }

    fun pauseStream(handle: Long): Int {
        if (!libraryLoaded || handle <= 0L) return -19
        return try { nativePauseStream(handle) } catch (_: Throwable) { -19 }
    }

    fun flushStream(handle: Long): Int {
        if (!libraryLoaded || handle <= 0L) return -19
        return try { nativeFlushStream(handle) } catch (_: Throwable) { -19 }
    }

    fun stopStream(handle: Long): Int {
        if (!libraryLoaded || handle <= 0L) return -19
        return try { nativeStopStream(handle) } catch (_: Throwable) { -19 }
    }

    fun writeDirectBuffer(handle: Long, directBuffer: ByteBuffer, offset: Int, length: Int): Int {
        if (!libraryLoaded || handle <= 0L) return -19
        return try {
            nativeWriteDirectBuffer(handle, directBuffer, offset, length)
        } catch (_: Throwable) {
            -19
        }
    }

    fun readStreamStatsInto(handle: Long, outStats: LongArray): Boolean {
        if (!libraryLoaded || handle <= 0L || outStats.size < 7) return false
        return try {
            nativeGetStreamStats(handle, outStats)
        } catch (_: Throwable) {
            false
        }
    }

    fun getStreamStats(handle: Long): NativeUsbStreamStats? {
        val arr = LongArray(STATS_ARRAY_SIZE)
        if (!readStreamStatsInto(handle, arr)) return null
        return NativeUsbStreamStats(
            framesSubmitted = arr[0],
            framesCompleted = arr[1],
            underrunCount = arr[2],
            ringBufferedBytes = arr[3],
            isAsyncFeedbackActive = arr[4] != 0L,
            deviceFaulted = arr[5] != 0L,
            lastErrorCode = arr[6].toInt(),
            urbSubmitted = arr[7],
            urbCompletedOk = arr[8],
            urbFailed = arr[9],
            lastUrbErrno = arr[10].toInt(),
            nonZeroPcmFrames = arr[11],
            framesInFlight = arr[12]
        )
    }

    fun getDiagnosticsString(handle: Long): String {
        if (!libraryLoaded || handle <= 0L) return ""
        return try {
            nativeGetDiagnosticsString(handle).orEmpty()
        } catch (_: Throwable) {
            ""
        }
    }

    fun setHardwareVolume(handle: Long, unit256Db: Int): Int {
        if (!libraryLoaded || handle <= 0L) return -19
        return try { nativeSetHardwareVolume(handle, unit256Db) } catch (_: Throwable) { -19 }
    }

    fun setHardwareMute(handle: Long, muted: Boolean): Int {
        if (!libraryLoaded || handle <= 0L) return -19
        return try { nativeSetHardwareMute(handle, muted) } catch (_: Throwable) { -19 }
    }

    fun setSoftwareGain(handle: Long, linearGain: Float) {
        if (!libraryLoaded || handle <= 0L) return
        try {
            nativeSetSoftwareGain(handle, linearGain.coerceIn(0f, 1f))
        } catch (_: Throwable) {
            // Ignore in JVM tests
        }
    }

    fun setPlayerVolume(handle: Long, linearGain: Float) {
        if (!libraryLoaded || handle <= 0L) return
        try {
            nativeSetPlayerVolume(handle, linearGain.coerceIn(0f, 1f))
        } catch (_: Throwable) {
            // Ignore in JVM tests
        }
    }

    fun closeDevice(handle: Long) {
        if (!libraryLoaded || handle <= 0L) return
        try {
            nativeCloseDevice(handle)
        } catch (_: Throwable) {
            // Safe cleanup guard
        }
    }

    private external fun nativeOpenDevice(
        fd: Int,
        rawDescriptors: ByteArray,
        isHighSpeedHint: Int,
        vendorId: Int,
        productId: Int
    ): Long
    private external fun nativeGetCapabilities(handle: Long): IntArray?
    private external fun nativeConfigureStream(
        handle: Long,
        sampleRateHz: Int,
        inputEncoding: Int,
        inputChannels: Int
    ): IntArray?
    private external fun nativeStartStream(handle: Long): Int
    private external fun nativePauseStream(handle: Long): Int
    private external fun nativeFlushStream(handle: Long): Int
    private external fun nativeStopStream(handle: Long): Int
    private external fun nativeWriteDirectBuffer(
        handle: Long,
        directBuffer: ByteBuffer,
        offset: Int,
        length: Int
    ): Int
    private external fun nativeGetStreamStats(handle: Long, outStats: LongArray): Boolean
    private external fun nativeGetDiagnosticsString(handle: Long): String?
    private external fun nativeSetHardwareVolume(handle: Long, unit256Db: Int): Int
    private external fun nativeSetHardwareMute(handle: Long, muted: Boolean): Int
    private external fun nativeSetSoftwareGain(handle: Long, linearGain: Float)
    private external fun nativeSetPlayerVolume(handle: Long, linearGain: Float)
    private external fun nativeCloseDevice(handle: Long)
}
