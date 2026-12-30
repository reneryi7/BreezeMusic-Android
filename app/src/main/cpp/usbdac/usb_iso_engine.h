#ifndef BREEZE_USBDAC_USB_ISO_ENGINE_H
#define BREEZE_USBDAC_USB_ISO_ENGINE_H

#include "uac_descriptor_parser.h"

#include <atomic>
#include <cstdint>
#include <mutex>
#include <shared_mutex>
#include <thread>
#include <vector>

struct usbdevfs_urb;

namespace breeze::usbdac {

struct UsbVolumeRange {
    bool supported = false;
    bool useChannelControl = false; // false = Master ch0, true = ch1 + ch2
    bool muteSupported = false;
    bool muteUseChannelControl = false;
    int32_t minUnit256Db = -128 * 256; // 1/256 dB signed
    int32_t maxUnit256Db = 0;
    int32_t resUnit256Db = 256;        // 1 dB default
    int32_t curUnit256Db = 0;
};

struct UsbDeviceCapabilities {
    int uacVersion = 0;
    bool isHighSpeed = false;
    uint32_t maxBitDepth = 16;
    uint32_t maxChannels = 2;
    bool hasAsyncEndpoint = false;
    UsbVolumeRange volumeRange;
    std::vector<uint32_t> supportedSampleRates;
};

struct UsbStreamConfigResult {
    int status = 0; // 0 = OK, negative = error
    uint32_t sampleRateHz = 0;
    uint32_t dacBitDepth = 0;
    uint32_t dacSubslotBytes = 0;
    uint32_t altSetting = 0;
    bool isAsyncFeedback = false;
};

struct UsbStreamStats {
    uint64_t framesSubmitted = 0;
    uint64_t framesCompleted = 0;
    uint64_t underrunCount = 0;
    uint64_t ringBufferedBytes = 0;
    bool asyncFeedbackActive = false;
    bool deviceFaulted = false;
    int32_t lastErrorCode = 0;
};

/**
 * Lock-free Single-Producer Single-Consumer ring buffer for zero-allocation real-time PCM transfer.
 */
class SpscAudioRingBuffer {
public:
    bool allocate(size_t minBytes);
    void release();
    void resetPositions();

    size_t capacity() const { return capacity_; }
    size_t availableToRead() const;
    size_t availableToWrite() const;

    size_t write(const uint8_t* src, size_t bytes);
    size_t read(uint8_t* dst, size_t bytes);

private:
    std::vector<uint8_t> buffer_;
    size_t capacity_ = 0;
    size_t mask_ = 0;
    std::atomic<uint64_t> writePos_{0};
    std::atomic<uint64_t> readPos_{0};
};

/**
 * Pure C++17 Linux usbdevfs Isochronous Audio Engine for UAC1/UAC2 USB DACs.
 * - Zero third-party library dependencies (direct Linux <linux/usbdevice_fs.h> ioctls).
 * - High-priority real-time ISO worker thread (PRIO -16) with 8 pre-allocated URBs and async feedback.
 * - Immediate USBDEVFS_DISCARDURB on hot-unplug and USBDEVFS_CONNECT kernel driver restoration on close.
 */
class UsbIsoEngine {
public:
    UsbIsoEngine() = default;
    ~UsbIsoEngine();

    UsbIsoEngine(const UsbIsoEngine&) = delete;
    UsbIsoEngine& operator=(const UsbIsoEngine&) = delete;

    /**
     * Open and claim a USB DAC using the file descriptor owned by Android UsbDeviceConnection.
     * Note: UsbIsoEngine does NOT close(fd); Kotlin UsbDeviceConnection.close() owns fd lifecycle.
     * isHighSpeedHint: -1 = auto, 0 = Full-Speed, 1 = High-Speed.
     */
    int openDevice(int fd, const uint8_t* rawDescriptors, size_t descLength, int isHighSpeedHint);

    UsbDeviceCapabilities getCapabilities() const;

    /**
     * Configure DAC sample rate and alternate setting, allocating the lock-free ring buffer.
     * Safe to call while an existing stream is active (smoothly stops & reconfigures).
     */
    UsbStreamConfigResult configureStream(uint32_t sampleRateHz, int inputEncoding, int inputChannels);

    int startStream();
    int pauseStream();
    int flushStream();
    int stopStream();

    /**
     * Pack incoming PCM from DirectByteBuffer directly into the DAC wire format in the ring buffer.
     * Returns input bytes consumed (>= 0), or negative error code (-ENODEV on hot-unplug).
     */
    int writePcm(const uint8_t* inputData, size_t inputBytes);

    UsbStreamStats getStats() const;

    int setHardwareVolume(int32_t unit256Db);
    int setHardwareMute(bool muted);
    int getLastError() const { return lastErrorCode_.load(std::memory_order_acquire); }

    void closeDevice();

private:
    static constexpr int kNumOutUrbs = 8;
    static constexpr int kPacketsPerUrb = 8;
    static constexpr int kNumFbUrbs = 2;

    int controlTransfer(
        uint8_t requestType,
        uint8_t request,
        uint16_t value,
        uint16_t index,
        void* data,
        uint16_t length,
        uint32_t timeoutMs = 400
    );

    bool detectBusHighSpeed(int hint);
    void probeSampleRates();
    void probeVolumeCapabilities();
    bool detachAndClaimInterface(uint8_t intfNum);
    void releaseAndReattachInterfaces();
    bool setInterfaceAlt(uint8_t intfNum, uint8_t altSetting);
    bool setUac2ClockSampleRate(uint32_t sampleRateHz);
    bool setUac1EndpointSampleRate(uint8_t epAddress, uint32_t sampleRateHz);

    void stopWorkerThreadLocked();
    void isoWorkerLoop();

    mutable std::mutex ctrlMutex_;
    int fd_ = -1;
    bool isOpen_ = false;
    bool isHighSpeed_ = true;

    UacParsedDevice parsed_;
    UsbDeviceCapabilities caps_;

    std::vector<uint8_t> claimedInterfaces_;
    std::vector<uint8_t> detachedInterfaces_;

    // Active stream parameters: writes guarded by ctrlMutex_ + unique_lock(streamBufferMutex_);
    // audio-thread reads (writePcm / getStats) acquire shared_lock(streamBufferMutex_) so
    // closeDevice/stopStream can never release ringBuffer_ or packScratch_ concurrently (zero UAF).
    mutable std::shared_mutex streamBufferMutex_;
    std::atomic<bool> streamConfigured_{false};
    UacAltSetting activeAlt_{};
    uint32_t activeSampleRateHz_ = 0;
    int activeInputEncoding_ = kEncPcm16;
    int activeInputChannels_ = 2;
    uint32_t activeDacFrameBytes_ = 4;
    uint32_t activeInputFrameBytes_ = 4;

    SpscAudioRingBuffer ringBuffer_;

    // Worker thread & real-time atomics
    std::thread workerThread_;
    std::atomic<bool> workerRunning_{false};
    std::atomic<bool> stopRequested_{false};
    std::atomic<bool> isPlaying_{false};
    std::atomic<bool> flushPending_{false};
    std::atomic<bool> deviceFaulted_{false};
    std::atomic<bool> asyncFeedbackActive_{false};
    std::atomic<int32_t> lastErrorCode_{0};
    std::atomic<uint64_t> framesSubmitted_{0};
    std::atomic<uint64_t> framesCompleted_{0};
    std::atomic<uint64_t> underrunCount_{0};
    std::atomic<uint32_t> fadeOutRemainingFrames_{0};
    std::atomic<uint32_t> fadeOutTotalFrames_{0};

    // Scratch packing buffer owned exclusively by producer (AudioSink thread)
    std::vector<uint8_t> packScratch_;
};

} // namespace breeze::usbdac

#endif // BREEZE_USBDAC_USB_ISO_ENGINE_H
