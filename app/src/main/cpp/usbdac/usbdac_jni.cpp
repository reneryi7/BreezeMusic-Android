#include "usb_iso_engine.h"

#include <jni.h>

#include <atomic>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>
#include <unordered_map>

using namespace breeze::usbdac;

namespace {

std::mutex gHandleMutex;
std::unordered_map<jlong, std::shared_ptr<UsbIsoEngine>> gEngines;
std::atomic<jlong> gNextHandle{1};

std::shared_ptr<UsbIsoEngine> findEngine(jlong handle) {
    if (handle <= 0) return nullptr;
    std::lock_guard<std::mutex> lock(gHandleMutex);
    auto it = gEngines.find(handle);
    return (it != gEngines.end()) ? it->second : nullptr;
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_concept_music_service_usb_UsbDacNativeBridge_nativeOpenDevice(
    JNIEnv* env,
    jobject /* thiz */,
    jint fd,
    jbyteArray rawDescriptors,
    jint isHighSpeedHint,
    jint vendorId,
    jint productId
) {
    if (fd < 0 || !rawDescriptors) {
        return -22; // -EINVAL
    }
    jsize len = env->GetArrayLength(rawDescriptors);
    if (len < 9) {
        return -22;
    }
    jbyte* bytes = env->GetByteArrayElements(rawDescriptors, nullptr);
    if (!bytes) {
        return -12; // -ENOMEM
    }

    auto engine = std::make_shared<UsbIsoEngine>();
    int ret = engine->openDevice(
        static_cast<int>(fd),
        reinterpret_cast<const uint8_t*>(bytes),
        static_cast<size_t>(len),
        static_cast<int>(isHighSpeedHint),
        static_cast<int>(vendorId),
        static_cast<int>(productId)
    );
    env->ReleaseByteArrayElements(rawDescriptors, bytes, JNI_ABORT);

    if (ret < 0) {
        return static_cast<jlong>(ret);
    }

    jlong handle = gNextHandle.fetch_add(1, std::memory_order_relaxed);
    {
        std::lock_guard<std::mutex> lock(gHandleMutex);
        gEngines.emplace(handle, std::move(engine));
    }
    return handle;
}

/**
 * Packed capabilities IntArray layout:
 * [0] uacVersion (1 or 2)
 * [1] isHighSpeed (0/1)
 * [2] maxBitDepth (16/24/32)
 * [3] maxChannels
 * [4] hasAsyncEndpoint (0/1)
 * [5] volumeSupported (0/1)
 * [6] muteSupported (0/1)
 * [7] volMinUnit256Db
 * [8] volMaxUnit256Db
 * [9] volResUnit256Db
 * [10] volCurUnit256Db
 * [11] numSampleRates
 * [12..] sampleRatesHz...
 */
JNIEXPORT jintArray JNICALL
Java_com_concept_music_service_usb_UsbDacNativeBridge_nativeGetCapabilities(
    JNIEnv* env,
    jobject /* thiz */,
    jlong handle
) {
    auto engine = findEngine(handle);
    if (!engine) return nullptr;

    UsbDeviceCapabilities caps = engine->getCapabilities();
    const jsize nRates = static_cast<jsize>(caps.supportedSampleRates.size());
    const jsize totalLen = 12 + nRates;
    jintArray arr = env->NewIntArray(totalLen);
    if (!arr) return nullptr;

    std::vector<jint> packed(static_cast<size_t>(totalLen), 0);
    packed[0] = caps.uacVersion;
    packed[1] = caps.isHighSpeed ? 1 : 0;
    packed[2] = static_cast<jint>(caps.maxBitDepth);
    packed[3] = static_cast<jint>(caps.maxChannels);
    packed[4] = caps.hasAsyncEndpoint ? 1 : 0;
    packed[5] = caps.volumeRange.supported ? 1 : 0;
    packed[6] = caps.volumeRange.muteSupported ? 1 : 0;
    packed[7] = caps.volumeRange.minUnit256Db;
    packed[8] = caps.volumeRange.maxUnit256Db;
    packed[9] = caps.volumeRange.resUnit256Db;
    packed[10] = caps.volumeRange.curUnit256Db;
    packed[11] = nRates;
    for (jsize i = 0; i < nRates; ++i) {
        packed[static_cast<size_t>(12 + i)] = static_cast<jint>(caps.supportedSampleRates[static_cast<size_t>(i)]);
    }

    env->SetIntArrayRegion(arr, 0, totalLen, packed.data());
    return arr;
}

/**
 * Packed stream config result IntArray(6):
 * [0] status (0 = OK, negative = error)
 * [1] actualSampleRateHz
 * [2] dacBitDepth
 * [3] dacSubslotBytes
 * [4] altSetting
 * [5] isAsyncFeedback (0/1)
 */
JNIEXPORT jintArray JNICALL
Java_com_concept_music_service_usb_UsbDacNativeBridge_nativeConfigureStream(
    JNIEnv* env,
    jobject /* thiz */,
    jlong handle,
    jint sampleRateHz,
    jint inputEncoding,
    jint inputChannels
) {
    auto engine = findEngine(handle);
    if (!engine) return nullptr;

    UsbStreamConfigResult res = engine->configureStream(
        static_cast<uint32_t>(sampleRateHz > 0 ? sampleRateHz : 48000),
        static_cast<int>(inputEncoding),
        static_cast<int>(inputChannels)
    );

    jintArray arr = env->NewIntArray(6);
    if (!arr) return nullptr;
    jint out[6] = {
        res.status,
        static_cast<jint>(res.sampleRateHz),
        static_cast<jint>(res.dacBitDepth),
        static_cast<jint>(res.dacSubslotBytes),
        static_cast<jint>(res.altSetting),
        res.isAsyncFeedback ? 1 : 0
    };
    env->SetIntArrayRegion(arr, 0, 6, out);
    return arr;
}

JNIEXPORT jint JNICALL
Java_com_concept_music_service_usb_UsbDacNativeBridge_nativeStartStream(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handle
) {
    auto engine = findEngine(handle);
    return engine ? engine->startStream() : -19; // -ENODEV
}

JNIEXPORT jint JNICALL
Java_com_concept_music_service_usb_UsbDacNativeBridge_nativePauseStream(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handle
) {
    auto engine = findEngine(handle);
    return engine ? engine->pauseStream() : -19;
}

JNIEXPORT jint JNICALL
Java_com_concept_music_service_usb_UsbDacNativeBridge_nativeFlushStream(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handle
) {
    auto engine = findEngine(handle);
    return engine ? engine->flushStream() : -19;
}

JNIEXPORT jint JNICALL
Java_com_concept_music_service_usb_UsbDacNativeBridge_nativeStopStream(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handle
) {
    auto engine = findEngine(handle);
    return engine ? engine->stopStream() : -19;
}

JNIEXPORT jint JNICALL
Java_com_concept_music_service_usb_UsbDacNativeBridge_nativeWriteDirectBuffer(
    JNIEnv* env,
    jobject /* thiz */,
    jlong handle,
    jobject directBuffer,
    jint offset,
    jint length
) {
    auto engine = findEngine(handle);
    if (!engine) return -19;
    if (!directBuffer || offset < 0 || length <= 0) return 0;

    auto* base = static_cast<const uint8_t*>(env->GetDirectBufferAddress(directBuffer));
    jlong cap = env->GetDirectBufferCapacity(directBuffer);
    if (!base || cap < static_cast<jlong>(offset) + static_cast<jlong>(length)) {
        return -22;
    }

    return engine->writePcm(base + offset, static_cast<size_t>(length));
}

JNIEXPORT jboolean JNICALL
Java_com_concept_music_service_usb_UsbDacNativeBridge_nativeGetStreamStats(
    JNIEnv* env,
    jobject /* thiz */,
    jlong handle,
    jlongArray outStats
) {
    auto engine = findEngine(handle);
    if (!engine || !outStats) {
        return JNI_FALSE;
    }
    jsize len = env->GetArrayLength(outStats);
    if (len < 7) {
        return JNI_FALSE;
    }
    UsbStreamStats s = engine->getStats();
    jlong buf[13] = {
        static_cast<jlong>(s.framesSubmitted),
        static_cast<jlong>(s.framesCompleted),
        static_cast<jlong>(s.underrunCount),
        static_cast<jlong>(s.ringBufferedBytes),
        s.asyncFeedbackActive ? 1L : 0L,
        s.deviceFaulted ? 1L : 0L,
        static_cast<jlong>(s.lastErrorCode),
        static_cast<jlong>(s.urbSubmitted),
        static_cast<jlong>(s.urbCompletedOk),
        static_cast<jlong>(s.urbFailed),
        static_cast<jlong>(s.lastUrbErrno),
        static_cast<jlong>(s.nonZeroPcmFrames),
        static_cast<jlong>(s.framesInFlight)
    };
    jsize copyLen = (len >= 13) ? 13 : ((len >= 12) ? 12 : 7);
    env->SetLongArrayRegion(outStats, 0, copyLen, buf);
    return JNI_TRUE;
}

JNIEXPORT jstring JNICALL
Java_com_concept_music_service_usb_UsbDacNativeBridge_nativeGetDiagnosticsString(
    JNIEnv* env,
    jobject /* thiz */,
    jlong handle
) {
    auto engine = findEngine(handle);
    if (!engine) return nullptr;
    std::string diag = engine->getDiagnosticsString();
    return env->NewStringUTF(diag.c_str());
}

JNIEXPORT jint JNICALL
Java_com_concept_music_service_usb_UsbDacNativeBridge_nativeSetHardwareVolume(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handle,
    jint unit256Db
) {
    auto engine = findEngine(handle);
    return engine ? engine->setHardwareVolume(static_cast<int32_t>(unit256Db)) : -19;
}

JNIEXPORT jint JNICALL
Java_com_concept_music_service_usb_UsbDacNativeBridge_nativeSetHardwareMute(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handle,
    jboolean muted
) {
    auto engine = findEngine(handle);
    return engine ? engine->setHardwareMute(muted == JNI_TRUE) : -19;
}

JNIEXPORT void JNICALL
Java_com_concept_music_service_usb_UsbDacNativeBridge_nativeSetSoftwareGain(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handle,
    jfloat linearGain
) {
    auto engine = findEngine(handle);
    if (engine) {
        engine->setSoftwareGain(static_cast<float>(linearGain));
    }
}

JNIEXPORT void JNICALL
Java_com_concept_music_service_usb_UsbDacNativeBridge_nativeSetPlayerVolume(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handle,
    jfloat linearGain
) {
    auto engine = findEngine(handle);
    if (engine) {
        engine->setPlayerVolume(static_cast<float>(linearGain));
    }
}

JNIEXPORT void JNICALL
Java_com_concept_music_service_usb_UsbDacNativeBridge_nativeCloseDevice(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handle
) {
    if (handle <= 0) return;
    std::shared_ptr<UsbIsoEngine> engine;
    {
        std::lock_guard<std::mutex> lock(gHandleMutex);
        auto it = gEngines.find(handle);
        if (it != gEngines.end()) {
            engine = std::move(it->second);
            gEngines.erase(it);
        }
    }
    if (engine) {
        engine->closeDevice();
    }
}

} // extern "C"
