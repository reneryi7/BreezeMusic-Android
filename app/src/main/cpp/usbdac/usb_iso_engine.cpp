#include "usb_iso_engine.h"

#include <android/log.h>
#include <errno.h>
#include <linux/usb/ch9.h>
#include <linux/usbdevice_fs.h>
#include <poll.h>
#include <sys/ioctl.h>
#include <sys/resource.h>
#include <unistd.h>

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdlib>
#include <cstring>

#ifndef USBDEVFS_GET_SPEED
#define USBDEVFS_GET_SPEED _IO('U', 31)
#endif

namespace breeze::usbdac {

namespace {

constexpr const char* kLogTag = "BreezeUsbDac";

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, kLogTag, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, kLogTag, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, kLogTag, __VA_ARGS__)

// USB Audio Class control request constants
constexpr uint8_t kReqTypeClassIntfOut = 0x21;
constexpr uint8_t kReqTypeClassIntfIn = 0xA1;
constexpr uint8_t kReqTypeClassEpOut = 0x22;

// UAC2 bRequest
constexpr uint8_t kUac2Cur = 0x01;
constexpr uint8_t kUac2Range = 0x02;

// UAC1 bRequest
constexpr uint8_t kUac1SetCur = 0x01;
constexpr uint8_t kUac1GetCur = 0x81;
constexpr uint8_t kUac1GetMin = 0x82;
constexpr uint8_t kUac1GetMax = 0x83;
constexpr uint8_t kUac1GetRes = 0x84;

// Control selectors
constexpr uint8_t kCsSamFreqControl = 0x01;
constexpr uint8_t kCxClockSelectorControl = 0x01;
constexpr uint8_t kFuMuteControl = 0x01;
constexpr uint8_t kFuVolumeControl = 0x02;
constexpr uint8_t kEpSamFreqControl = 0x01;

inline uint16_t readLe16(const uint8_t* p) {
    return static_cast<uint16_t>(p[0]) | (static_cast<uint16_t>(p[1]) << 8);
}

inline int16_t readLe16Signed(const uint8_t* p) {
    return static_cast<int16_t>(readLe16(p));
}

inline uint32_t readLe24(const uint8_t* p) {
    return static_cast<uint32_t>(p[0]) |
           (static_cast<uint32_t>(p[1]) << 8) |
           (static_cast<uint32_t>(p[2]) << 16);
}

inline uint32_t readLe32(const uint8_t* p) {
    return static_cast<uint32_t>(p[0]) |
           (static_cast<uint32_t>(p[1]) << 8) |
           (static_cast<uint32_t>(p[2]) << 16) |
           (static_cast<uint32_t>(p[3]) << 24);
}

inline void writeLe16(uint8_t* p, uint16_t v) {
    p[0] = static_cast<uint8_t>(v & 0xFFu);
    p[1] = static_cast<uint8_t>((v >> 8) & 0xFFu);
}

inline void writeLe24(uint8_t* p, uint32_t v) {
    p[0] = static_cast<uint8_t>(v & 0xFFu);
    p[1] = static_cast<uint8_t>((v >> 8) & 0xFFu);
    p[2] = static_cast<uint8_t>((v >> 16) & 0xFFu);
}

inline void writeLe32(uint8_t* p, uint32_t v) {
    p[0] = static_cast<uint8_t>(v & 0xFFu);
    p[1] = static_cast<uint8_t>((v >> 8) & 0xFFu);
    p[2] = static_cast<uint8_t>((v >> 16) & 0xFFu);
    p[3] = static_cast<uint8_t>((v >> 24) & 0xFFu);
}

inline bool isFatalUsbErrno(int err) {
    return err == ENODEV || err == ESHUTDOWN || err == EBADF || err == ENOENT || err == EPROTO;
}

inline size_t nextPowerOfTwo(size_t v) {
    if (v <= 1024) return 1024;
    size_t p = 1;
    while (p < v && p < (1u << 22)) {
        p <<= 1;
    }
    return p;
}

inline uint32_t bytesPerInputSample(int enc) {
    switch (enc) {
        case kEncPcm16: return 2;
        case kEncPcm24: return 3;
        case kEncPcm32: return 4;
        case kEncPcmFloat: return 4;
        default: return 2;
    }
}

// Bit-exact sample conversion into target DAC subslot (2, 3, or 4 bytes LE, MSB-aligned)
inline void writeSampleToDac(uint8_t* dst, int32_t s32, uint8_t subslotSize) {
    if (subslotSize == 4) {
        writeLe32(dst, static_cast<uint32_t>(s32));
    } else if (subslotSize == 3) {
        // 24-bit LE packed from bits 31..8 of s32
        uint32_t u = static_cast<uint32_t>(s32 >> 8);
        dst[0] = static_cast<uint8_t>(u & 0xFFu);
        dst[1] = static_cast<uint8_t>((u >> 8) & 0xFFu);
        dst[2] = static_cast<uint8_t>((u >> 16) & 0xFFu);
    } else {
        // 16-bit LE from bits 31..16
        int16_t s16 = static_cast<int16_t>(s32 >> 16);
        writeLe16(dst, static_cast<uint16_t>(s16));
    }
}

inline int32_t readInputSampleAsS32(const uint8_t* src, int inputEncoding, uint8_t targetBitRes) {
    switch (inputEncoding) {
        case kEncPcm16: {
            int16_t s16 = readLe16Signed(src);
            return static_cast<int32_t>(s16) << 16;
        }
        case kEncPcm24: {
            int32_t s24 = static_cast<int32_t>(src[0]) |
                          (static_cast<int32_t>(src[1]) << 8) |
                          (static_cast<int32_t>(static_cast<int8_t>(src[2])) << 16);
            return s24 << 8;
        }
        case kEncPcm32: {
            return static_cast<int32_t>(readLe32(src));
        }
        case kEncPcmFloat: {
            float f = 0.0f;
            std::memcpy(&f, src, sizeof(float));
            if (!std::isfinite(f)) return 0;
            if (targetBitRes <= 16) {
                double d = static_cast<double>(f) * 32768.0;
                int64_t q = std::llround(d);
                if (q < -32768) q = -32768;
                if (q > 32767) q = 32767;
                return static_cast<int32_t>(q) << 16;
            } else if (targetBitRes <= 24) {
                // Bit-exact recovery of FFmpeg 24-bit FLAC float (s24 / 8388608.0f)
                double d = static_cast<double>(f) * 8388608.0;
                int64_t q = std::llround(d);
                if (q < -8388608) q = -8388608;
                if (q > 8388607) q = 8388607;
                return static_cast<int32_t>(q) << 8;
            } else {
                double d = static_cast<double>(f) * 2147483648.0;
                int64_t q = std::llround(d);
                if (q < INT32_MIN) q = INT32_MIN;
                if (q > INT32_MAX) q = INT32_MAX;
                return static_cast<int32_t>(q);
            }
        }
        default:
            return 0;
    }
}

struct IsoUrbSlot {
    usbdevfs_urb* urb = nullptr;
    uint8_t* dataBuf = nullptr;
    size_t bufCapacity = 0;
    uint32_t audioFrames = 0;
    bool inFlight = false;
    bool isFeedback = false;
};

usbdevfs_urb* allocIsoUrb(int numPackets) {
    size_t bytes = sizeof(usbdevfs_urb) + static_cast<size_t>(numPackets) * sizeof(usbdevfs_iso_packet_desc);
    return static_cast<usbdevfs_urb*>(std::calloc(1, bytes));
}

} // namespace

// ============================================================================
// SpscAudioRingBuffer
// ============================================================================

bool SpscAudioRingBuffer::allocate(size_t minBytes) {
    size_t clamped = std::max<size_t>(minBytes, 64u * 1024u);
    clamped = std::min<size_t>(clamped, 2u * 1024u * 1024u);
    size_t cap = nextPowerOfTwo(clamped);
    buffer_.assign(cap, 0);
    capacity_ = cap;
    mask_ = cap - 1u;
    writePos_.store(0, std::memory_order_relaxed);
    readPos_.store(0, std::memory_order_relaxed);
    return true;
}

void SpscAudioRingBuffer::release() {
    std::vector<uint8_t>().swap(buffer_);
    capacity_ = 0;
    mask_ = 0;
    writePos_.store(0, std::memory_order_relaxed);
    readPos_.store(0, std::memory_order_relaxed);
}

void SpscAudioRingBuffer::resetPositions() {
    uint64_t w = writePos_.load(std::memory_order_acquire);
    readPos_.store(w, std::memory_order_release);
}

size_t SpscAudioRingBuffer::availableToRead() const {
    if (capacity_ == 0) return 0;
    uint64_t w = writePos_.load(std::memory_order_acquire);
    uint64_t r = readPos_.load(std::memory_order_relaxed);
    return (w >= r) ? static_cast<size_t>(w - r) : 0;
}

size_t SpscAudioRingBuffer::availableToWrite() const {
    if (capacity_ == 0) return 0;
    uint64_t w = writePos_.load(std::memory_order_relaxed);
    uint64_t r = readPos_.load(std::memory_order_acquire);
    uint64_t used = (w >= r) ? (w - r) : 0;
    return (used < capacity_) ? (capacity_ - static_cast<size_t>(used)) : 0;
}

size_t SpscAudioRingBuffer::write(const uint8_t* src, size_t bytes) {
    if (!src || bytes == 0 || capacity_ == 0) return 0;
    uint64_t w = writePos_.load(std::memory_order_relaxed);
    uint64_t r = readPos_.load(std::memory_order_acquire);
    size_t freeSpace = (w >= r && (w - r) < capacity_) ? (capacity_ - static_cast<size_t>(w - r)) : 0;
    size_t toWrite = std::min(bytes, freeSpace);
    if (toWrite == 0) return 0;

    size_t idx = static_cast<size_t>(w) & mask_;
    size_t first = std::min(toWrite, capacity_ - idx);
    std::memcpy(buffer_.data() + idx, src, first);
    if (toWrite > first) {
        std::memcpy(buffer_.data(), src + first, toWrite - first);
    }
    writePos_.store(w + toWrite, std::memory_order_release);
    return toWrite;
}

size_t SpscAudioRingBuffer::read(uint8_t* dst, size_t bytes) {
    if (!dst || bytes == 0 || capacity_ == 0) return 0;
    uint64_t w = writePos_.load(std::memory_order_acquire);
    uint64_t r = readPos_.load(std::memory_order_relaxed);
    size_t avail = (w >= r) ? static_cast<size_t>(w - r) : 0;
    size_t toRead = std::min(bytes, avail);
    if (toRead == 0) return 0;

    size_t idx = static_cast<size_t>(r) & mask_;
    size_t first = std::min(toRead, capacity_ - idx);
    std::memcpy(dst, buffer_.data() + idx, first);
    if (toRead > first) {
        std::memcpy(dst + first, buffer_.data(), toRead - first);
    }
    readPos_.store(r + toRead, std::memory_order_release);
    return toRead;
}

// ============================================================================
// UsbIsoEngine
// ============================================================================

UsbIsoEngine::~UsbIsoEngine() {
    closeDevice();
}

int UsbIsoEngine::controlTransfer(
    uint8_t requestType,
    uint8_t request,
    uint16_t value,
    uint16_t index,
    void* data,
    uint16_t length,
    uint32_t timeoutMs
) {
    if (fd_ < 0 || deviceFaulted_.load(std::memory_order_acquire)) {
        return -ENODEV;
    }
    usbdevfs_ctrltransfer ctrl{};
    ctrl.bRequestType = requestType;
    ctrl.bRequest = request;
    ctrl.wValue = value;
    ctrl.wIndex = index;
    ctrl.wLength = length;
    ctrl.timeout = timeoutMs;
    ctrl.data = data;

    int ret = ioctl(fd_, USBDEVFS_CONTROL, &ctrl);
    if (ret < 0) {
        int err = errno;
        lastErrorCode_.store(err, std::memory_order_release);
        if (isFatalUsbErrno(err)) {
            deviceFaulted_.store(true, std::memory_order_release);
        }
        return -err;
    }
    return ret;
}

bool UsbIsoEngine::detectBusHighSpeed(int hint) {
    if (hint == 0) return false;
    if (hint == 1) return true;

    int speed = ioctl(fd_, USBDEVFS_GET_SPEED, 0);
    if (speed > 0) {
        // USB_SPEED_FULL=2, USB_SPEED_HIGH=3, USB_SPEED_SUPER=5, USB_SPEED_SUPER_PLUS=6
        if (speed == USB_SPEED_LOW || speed == USB_SPEED_FULL) {
            return false;
        }
        if (speed >= USB_SPEED_HIGH) {
            return true;
        }
    }

    if (parsed_.descriptorIndicatesHighSpeed) {
        return true;
    }
    // UAC2 devices default to High-Speed unless explicitly Full-Speed
    return parsed_.uacVersion == 2;
}

bool UsbIsoEngine::detachAndClaimInterface(uint8_t intfNum) {
    if (std::find(claimedInterfaces_.begin(), claimedInterfaces_.end(), intfNum) != claimedInterfaces_.end()) {
        return true;
    }

    // Detach Linux kernel driver (e.g. snd-usb-audio) if bound
    usbdevfs_ioctl disconnectCmd{};
    disconnectCmd.ifno = intfNum;
    disconnectCmd.ioctl_code = USBDEVFS_DISCONNECT;
    disconnectCmd.data = nullptr;
    int discRet = ioctl(fd_, USBDEVFS_IOCTL, &disconnectCmd);
    if (discRet == 0) {
        detachedInterfaces_.push_back(intfNum);
    } else if (errno != ENODATA && errno != ENOENT) {
        LOGW("USBDEVFS_DISCONNECT intf=%u errno=%d", intfNum, errno);
    }

    unsigned int claimIntf = intfNum;
    int claimRet = ioctl(fd_, USBDEVFS_CLAIMINTERFACE, &claimIntf);
    if (claimRet < 0) {
        int err = errno;
        lastErrorCode_.store(err, std::memory_order_release);
        LOGE("USBDEVFS_CLAIMINTERFACE intf=%u failed errno=%d", intfNum, err);
        return false;
    }

    claimedInterfaces_.push_back(intfNum);
    return true;
}

void UsbIsoEngine::releaseAndReattachInterfaces() {
    if (fd_ < 0) {
        claimedInterfaces_.clear();
        detachedInterfaces_.clear();
        return;
    }

    // Always put streaming interfaces back to AltSetting 0 to stop DAC clocks & free bus bandwidth
    std::vector<uint8_t> asIntfs;
    for (const auto& alt : parsed_.outAltSettings) {
        if (std::find(asIntfs.begin(), asIntfs.end(), alt.interfaceNum) == asIntfs.end()) {
            asIntfs.push_back(alt.interfaceNum);
        }
    }
    if (!deviceFaulted_.load(std::memory_order_acquire)) {
        for (uint8_t asIntf : asIntfs) {
            if (std::find(claimedInterfaces_.begin(), claimedInterfaces_.end(), asIntf) != claimedInterfaces_.end()) {
                setInterfaceAlt(asIntf, 0);
            }
        }
    }

    for (auto it = claimedInterfaces_.rbegin(); it != claimedInterfaces_.rend(); ++it) {
        unsigned int intf = *it;
        ioctl(fd_, USBDEVFS_RELEASEINTERFACE, &intf);
    }
    claimedInterfaces_.clear();

    // Immediately re-bind Linux snd-usb-audio so system audio works without unplugging dongle
    if (!deviceFaulted_.load(std::memory_order_acquire)) {
        for (uint8_t intf : detachedInterfaces_) {
            usbdevfs_ioctl connectCmd{};
            connectCmd.ifno = intf;
            connectCmd.ioctl_code = USBDEVFS_CONNECT;
            connectCmd.data = nullptr;
            int r = ioctl(fd_, USBDEVFS_IOCTL, &connectCmd);
            if (r < 0) {
                LOGW("USBDEVFS_CONNECT intf=%u errno=%d", intf, errno);
            }
        }
    }
    detachedInterfaces_.clear();
}

bool UsbIsoEngine::setInterfaceAlt(uint8_t intfNum, uint8_t altSetting) {
    if (fd_ < 0 || deviceFaulted_.load(std::memory_order_acquire)) return false;
    usbdevfs_setinterface si{};
    si.interface = intfNum;
    si.altsetting = altSetting;
    int ret = ioctl(fd_, USBDEVFS_SETINTERFACE, &si);
    if (ret < 0) {
        int err = errno;
        lastErrorCode_.store(err, std::memory_order_release);
        if (isFatalUsbErrno(err)) {
            deviceFaulted_.store(true, std::memory_order_release);
        }
        LOGW("USBDEVFS_SETINTERFACE intf=%u alt=%u failed errno=%d", intfNum, altSetting, err);
        return false;
    }
    return true;
}

void UsbIsoEngine::probeSampleRates() {
    caps_.supportedSampleRates.clear();
    if (parsed_.uacVersion == 2 && parsed_.clockSourceId != 0) {
        // Select clock selector pin first if present
        if (parsed_.clockSelectorId != 0) {
            uint8_t pin = parsed_.clockSelectorPin;
            controlTransfer(
                kReqTypeClassIntfOut,
                kUac2Cur,
                static_cast<uint16_t>(kCxClockSelectorControl << 8),
                static_cast<uint16_t>((parsed_.clockSelectorId << 8) | parsed_.acInterface),
                &pin,
                1
            );
        }

        // Query wNumSubRanges first (2 bytes), then full RANGE table
        uint8_t headerBuf[2] = {0, 0};
        int hRet = controlTransfer(
            kReqTypeClassIntfIn,
            kUac2Range,
            static_cast<uint16_t>(kCsSamFreqControl << 8),
            static_cast<uint16_t>((parsed_.clockSourceId << 8) | parsed_.acInterface),
            headerBuf,
            2
        );
        if (hRet >= 2) {
            uint16_t nSub = readLe16(headerBuf);
            if (nSub > 0 && nSub <= 64) {
                uint16_t totalLen = static_cast<uint16_t>(2u + nSub * 12u);
                std::vector<uint8_t> rangeBuf(totalLen, 0);
                int rRet = controlTransfer(
                    kReqTypeClassIntfIn,
                    kUac2Range,
                    static_cast<uint16_t>(kCsSamFreqControl << 8),
                    static_cast<uint16_t>((parsed_.clockSourceId << 8) | parsed_.acInterface),
                    rangeBuf.data(),
                    totalLen
                );
                if (rRet >= 14) {
                    caps_.supportedSampleRates = parseUac2ClockRateRange(rangeBuf.data(), static_cast<size_t>(rRet));
                }
            }
        }
        // Fallback: query current clock frequency if GET_RANGE failed
        if (caps_.supportedSampleRates.empty()) {
            uint8_t curBuf[4] = {0};
            int cRet = controlTransfer(
                kReqTypeClassIntfIn,
                kUac2Cur,
                static_cast<uint16_t>(kCsSamFreqControl << 8),
                static_cast<uint16_t>((parsed_.clockSourceId << 8) | parsed_.acInterface),
                curBuf,
                4
            );
            if (cRet == 4) {
                uint32_t curHz = readLe32(curBuf);
                if (curHz >= 8000u && curHz <= 768000u) {
                    caps_.supportedSampleRates.push_back(curHz);
                }
            }
        }
    } else {
        // UAC1: merge rates across all OUT alt-settings
        for (const auto& alt : parsed_.outAltSettings) {
            for (uint32_t r : alt.uac1SampleRates) {
                caps_.supportedSampleRates.push_back(r);
            }
        }
        std::sort(caps_.supportedSampleRates.begin(), caps_.supportedSampleRates.end());
        caps_.supportedSampleRates.erase(
            std::unique(caps_.supportedSampleRates.begin(), caps_.supportedSampleRates.end()),
            caps_.supportedSampleRates.end()
        );
    }

    if (caps_.supportedSampleRates.empty()) {
        caps_.supportedSampleRates = {44100u, 48000u};
    }
}

void UsbIsoEngine::probeVolumeCapabilities() {
    UsbVolumeRange vr;
    if (parsed_.featureUnitId == 0) {
        caps_.volumeRange = vr;
        return;
    }

    const uint16_t wIndex = static_cast<uint16_t>((parsed_.featureUnitId << 8) | parsed_.acInterface);
    vr.muteSupported = parsed_.hasMasterMute || parsed_.hasChannelMute;
    vr.muteUseChannelControl = !parsed_.hasMasterMute && parsed_.hasChannelMute;

    if (!parsed_.hasMasterVolume && !parsed_.hasChannelVolume) {
        caps_.volumeRange = vr;
        return;
    }

    auto queryChannelRange = [&](uint8_t ch) -> bool {
        const uint16_t wValue = static_cast<uint16_t>((kFuVolumeControl << 8) | ch);
        if (parsed_.uacVersion == 2) {
            // UAC2 Layout 2 RANGE: [wNumSubRanges(2)] + N * [wMIN(2), wMAX(2), wRES(2)]
            uint8_t buf[2 + 6 * 4] = {0};
            int ret = controlTransfer(kReqTypeClassIntfIn, kUac2Range, wValue, wIndex, buf, sizeof(buf));
            if (ret >= 8) {
                uint16_t nSub = readLe16(buf);
                if (nSub >= 1) {
                    int16_t minV = readLe16Signed(buf + 2);
                    int16_t maxV = readLe16Signed(buf + 4);
                    uint16_t resV = readLe16(buf + 6);
                    // Merge across subranges if multiple
                    for (uint16_t i = 1; i < nSub && static_cast<size_t>(2 + (i + 1) * 6) <= static_cast<size_t>(ret); ++i) {
                        int16_t sMin = readLe16Signed(buf + 2 + i * 6);
                        int16_t sMax = readLe16Signed(buf + 4 + i * 6);
                        if (sMin < minV) minV = sMin;
                        if (sMax > maxV) maxV = sMax;
                    }
                    if (maxV > minV) {
                        vr.minUnit256Db = minV;
                        vr.maxUnit256Db = maxV;
                        vr.resUnit256Db = (resV == 0) ? 128 : static_cast<int32_t>(resV);
                        uint8_t curBuf[2] = {0};
                        if (controlTransfer(kReqTypeClassIntfIn, kUac2Cur, wValue, wIndex, curBuf, 2) == 2) {
                            vr.curUnit256Db = readLe16Signed(curBuf);
                        } else {
                            vr.curUnit256Db = maxV;
                        }
                        return true;
                    }
                }
            }
            return false;
        } else {
            // UAC1: GET_MIN / GET_MAX / GET_RES / GET_CUR
            uint8_t minB[2] = {0}, maxB[2] = {0}, resB[2] = {0}, curB[2] = {0};
            if (controlTransfer(kReqTypeClassIntfIn, kUac1GetMin, wValue, wIndex, minB, 2) == 2 &&
                controlTransfer(kReqTypeClassIntfIn, kUac1GetMax, wValue, wIndex, maxB, 2) == 2) {
                int16_t minV = readLe16Signed(minB);
                int16_t maxV = readLe16Signed(maxB);
                if (maxV > minV) {
                    uint16_t resV = 256;
                    if (controlTransfer(kReqTypeClassIntfIn, kUac1GetRes, wValue, wIndex, resB, 2) == 2) {
                        uint16_t r = readLe16(resB);
                        if (r > 0) resV = r;
                    }
                    vr.minUnit256Db = minV;
                    vr.maxUnit256Db = maxV;
                    vr.resUnit256Db = static_cast<int32_t>(resV);
                    if (controlTransfer(kReqTypeClassIntfIn, kUac1GetCur, wValue, wIndex, curB, 2) == 2) {
                        vr.curUnit256Db = readLe16Signed(curB);
                    } else {
                        vr.curUnit256Db = maxV;
                    }
                    return true;
                }
            }
            return false;
        }
    };

    if (parsed_.hasMasterVolume && queryChannelRange(0)) {
        vr.supported = true;
        vr.useChannelControl = false;
    } else if (parsed_.hasChannelVolume && queryChannelRange(1)) {
        vr.supported = true;
        vr.useChannelControl = true;
    }

    caps_.volumeRange = vr;
}

int UsbIsoEngine::openDevice(int fd, const uint8_t* rawDescriptors, size_t descLength, int isHighSpeedHint) {
    std::lock_guard<std::mutex> lock(ctrlMutex_);
    if (isOpen_) {
        stopWorkerThreadLocked();
        {
            std::unique_lock<std::shared_mutex> ulock(streamBufferMutex_);
            streamConfigured_.store(false, std::memory_order_release);
            ringBuffer_.release();
            std::vector<uint8_t>().swap(packScratch_);
        }
        releaseAndReattachInterfaces();
        isOpen_ = false;
        fd_ = -1;
    }

    if (fd < 0 || !rawDescriptors || descLength < 9) {
        lastErrorCode_.store(EINVAL, std::memory_order_release);
        return -EINVAL;
    }

    deviceFaulted_.store(false, std::memory_order_release);
    lastErrorCode_.store(0, std::memory_order_release);
    asyncFeedbackActive_.store(false, std::memory_order_release);

    parsed_ = parseUacDescriptors(rawDescriptors, descLength);
    if (!parsed_.isValid()) {
        LOGE("No valid UAC1/UAC2 PCM OUT descriptors found (len=%zu)", descLength);
        lastErrorCode_.store(ENODEV, std::memory_order_release);
        return -ENODEV;
    }

    fd_ = fd;
    isHighSpeed_ = detectBusHighSpeed(isHighSpeedHint);

    // Detach snd-usb-audio and claim AC interface + all OUT AS interfaces
    if (!detachAndClaimInterface(parsed_.acInterface)) {
        releaseAndReattachInterfaces();
        fd_ = -1;
        return -EBUSY;
    }
    for (const auto& alt : parsed_.outAltSettings) {
        if (!detachAndClaimInterface(alt.interfaceNum)) {
            releaseAndReattachInterfaces();
            fd_ = -1;
            return -EBUSY;
        }
    }

    // Populate capabilities
    caps_ = UsbDeviceCapabilities{};
    caps_.uacVersion = parsed_.uacVersion;
    caps_.isHighSpeed = isHighSpeed_;
    uint32_t maxBits = 16;
    uint32_t maxCh = 2;
    bool hasAsync = false;
    for (const auto& alt : parsed_.outAltSettings) {
        if (alt.bitResolution > maxBits) maxBits = alt.bitResolution;
        if (alt.channels > maxCh) maxCh = alt.channels;
        if (alt.epOutSyncType == kIsoSyncAsync || alt.epFeedbackAddress != 0) hasAsync = true;
    }
    caps_.maxBitDepth = maxBits;
    caps_.maxChannels = maxCh;
    caps_.hasAsyncEndpoint = hasAsync;

    probeSampleRates();
    probeVolumeCapabilities();

    isOpen_ = true;
    LOGI(
        "Opened UAC%d DAC (HS=%d, alts=%zu, rates=%zu, hwVol=%d, maxBit=%u)",
        caps_.uacVersion,
        caps_.isHighSpeed ? 1 : 0,
        parsed_.outAltSettings.size(),
        caps_.supportedSampleRates.size(),
        caps_.volumeRange.supported ? 1 : 0,
        caps_.maxBitDepth
    );
    return 0;
}

UsbDeviceCapabilities UsbIsoEngine::getCapabilities() const {
    std::lock_guard<std::mutex> lock(ctrlMutex_);
    return caps_;
}

bool UsbIsoEngine::setUac2ClockSampleRate(uint32_t sampleRateHz) {
    if (parsed_.clockSourceId == 0) return false;
    uint8_t rateBuf[4];
    writeLe32(rateBuf, sampleRateHz);
    const uint16_t wValue = static_cast<uint16_t>(kCsSamFreqControl << 8);
    const uint16_t wIndex = static_cast<uint16_t>((parsed_.clockSourceId << 8) | parsed_.acInterface);

    int ret = controlTransfer(kReqTypeClassIntfOut, kUac2Cur, wValue, wIndex, rateBuf, 4, 500);
    if (ret < 0) {
        LOGW("UAC2 SET_CUR clock %u Hz failed: %d", sampleRateHz, ret);
        return false;
    }

    // Verify via GET_CUR (tolerate devices that don't implement GET_CUR cleanly)
    uint8_t readBack[4] = {0};
    int verifyRet = controlTransfer(kReqTypeClassIntfIn, kUac2Cur, wValue, wIndex, readBack, 4, 300);
    if (verifyRet == 4) {
        uint32_t actual = readLe32(readBack);
        if (actual != sampleRateHz) {
            LOGW("UAC2 clock readback mismatch: wanted=%u got=%u", sampleRateHz, actual);
            return false;
        }
    }
    return true;
}

bool UsbIsoEngine::setUac1EndpointSampleRate(uint8_t epAddress, uint32_t sampleRateHz) {
    uint8_t rateBuf[3];
    writeLe24(rateBuf, sampleRateHz);
    int ret = controlTransfer(
        kReqTypeClassEpOut,
        kUac1SetCur,
        static_cast<uint16_t>(kEpSamFreqControl << 8),
        epAddress,
        rateBuf,
        3,
        500
    );
    return ret >= 0;
}

UsbStreamConfigResult UsbIsoEngine::configureStream(uint32_t sampleRateHz, int inputEncoding, int inputChannels) {
    std::lock_guard<std::mutex> lock(ctrlMutex_);
    UsbStreamConfigResult res;

    if (!isOpen_ || fd_ < 0 || deviceFaulted_.load(std::memory_order_acquire)) {
        res.status = -ENODEV;
        return res;
    }

    // Smooth 15ms fade-out before tearing down an active stream to prevent DAC pop
    if (workerRunning_.load(std::memory_order_acquire) && isPlaying_.load(std::memory_order_acquire)) {
        uint32_t fadeFrames = (activeSampleRateHz_ * 15u) / 1000u;
        if (fadeFrames > 0) {
            fadeOutTotalFrames_.store(fadeFrames, std::memory_order_relaxed);
            fadeOutRemainingFrames_.store(fadeFrames, std::memory_order_release);
            std::this_thread::sleep_for(std::chrono::milliseconds(18));
        }
    }

    stopWorkerThreadLocked();
    if (streamConfigured_.load(std::memory_order_acquire)) {
        uint8_t prevAsIntf = activeAlt_.interfaceNum;
        {
            std::unique_lock<std::shared_mutex> ulock(streamBufferMutex_);
            streamConfigured_.store(false, std::memory_order_release);
        }
        setInterfaceAlt(prevAsIntf, 0);
    }

    // Strict bit-perfect rate check: never silently run a different DAC clock rate without resampling
    // (which would play at wrong pitch/speed). Return -ENOTSUP so UsbRoutingAudioSink falls back cleanly.
    const uint32_t targetRate = sampleRateHz;
    if (!caps_.supportedSampleRates.empty() &&
        std::find(caps_.supportedSampleRates.begin(), caps_.supportedSampleRates.end(), targetRate) ==
            caps_.supportedSampleRates.end()) {
        LOGW(
            "DAC does not natively support %u Hz; returning -ENOTSUP for safe system AudioSink fallback",
            targetRate
        );
        res.status = -ENOTSUP;
        return res;
    }

    uint64_t skipMask = 0;
    int chosenIdx = -1;
    bool configuredOk = false;

    for (int attempt = 0; attempt < 8; ++attempt) {
        chosenIdx = selectBestAltSetting(parsed_, targetRate, inputEncoding, inputChannels, isHighSpeed_, skipMask);
        if (chosenIdx < 0) break;
        if (chosenIdx < 64) {
            skipMask |= (1ULL << chosenIdx);
        }

        const UacAltSetting& cand = parsed_.outAltSettings[static_cast<size_t>(chosenIdx)];
        if (parsed_.uacVersion == 2) {
            // Try clock-before-alt first; if rejected, retry alt-before-clock (handles DAC firmware quirks)
            bool clockOk = !parsed_.clockFreqWritable || setUac2ClockSampleRate(targetRate);
            bool altOk = setInterfaceAlt(cand.interfaceNum, cand.altSetting);
            if (altOk && !clockOk && parsed_.clockFreqWritable) {
                clockOk = setUac2ClockSampleRate(targetRate);
            }
            if (altOk && clockOk) {
                configuredOk = true;
                activeAlt_ = cand;
                break;
            }
            if (altOk) {
                setInterfaceAlt(cand.interfaceNum, 0);
            }
        } else {
            // UAC1: set interface alt first, then set endpoint sampling frequency if supported
            if (setInterfaceAlt(cand.interfaceNum, cand.altSetting)) {
                bool rateOk = !cand.uac1HasSamFreqCtrl ||
                              cand.uac1SampleRates.size() <= 1 ||
                              setUac1EndpointSampleRate(cand.epOutAddress, targetRate);
                if (rateOk) {
                    configuredOk = true;
                    activeAlt_ = cand;
                    break;
                }
                setInterfaceAlt(cand.interfaceNum, 0);
            }
        }

        if (deviceFaulted_.load(std::memory_order_acquire)) {
            break;
        }
    }

    if (!configuredOk) {
        int err = lastErrorCode_.load(std::memory_order_acquire);
        res.status = (err != 0) ? -err : -ENOTSUP;
        LOGE("Failed to configure stream %uHz enc=%d ch=%d (status=%d)", sampleRateHz, inputEncoding, inputChannels, res.status);
        return res;
    }

    {
        std::unique_lock<std::shared_mutex> ulock(streamBufferMutex_);
        activeSampleRateHz_ = targetRate;
        activeInputEncoding_ = inputEncoding;
        activeInputChannels_ = std::max(1, std::min(inputChannels, 8));
        activeDacFrameBytes_ = static_cast<uint32_t>(activeAlt_.channels) * static_cast<uint32_t>(activeAlt_.subslotSize);
        activeInputFrameBytes_ = static_cast<uint32_t>(activeInputChannels_) * bytesPerInputSample(activeInputEncoding_);

        // Allocate ~200ms ring buffer aligned to power of 2
        size_t targetRingBytes = (static_cast<size_t>(activeSampleRateHz_) * activeDacFrameBytes_) / 5u;
        ringBuffer_.allocate(targetRingBytes);
        packScratch_.reserve(16384);

        framesSubmitted_.store(0, std::memory_order_release);
        framesCompleted_.store(0, std::memory_order_release);
        underrunCount_.store(0, std::memory_order_release);
        fadeOutRemainingFrames_.store(0, std::memory_order_release);
        fadeOutTotalFrames_.store(0, std::memory_order_release);
        asyncFeedbackActive_.store(false, std::memory_order_release);
        flushPending_.store(false, std::memory_order_release);
        isPlaying_.store(false, std::memory_order_release);
        streamConfigured_.store(true, std::memory_order_release);
    }

    // Launch real-time ISO worker thread (initially outputs silent keep-alive frames until startStream())
    stopRequested_.store(false, std::memory_order_release);
    workerRunning_.store(true, std::memory_order_release);
    workerThread_ = std::thread(&UsbIsoEngine::isoWorkerLoop, this);

    res.status = 0;
    res.sampleRateHz = activeSampleRateHz_;
    res.dacBitDepth = activeAlt_.bitResolution;
    res.dacSubslotBytes = activeAlt_.subslotSize;
    res.altSetting = activeAlt_.altSetting;
    res.isAsyncFeedback = (activeAlt_.epFeedbackAddress != 0) || (activeAlt_.epOutSyncType == kIsoSyncAsync);
    LOGI(
        "Configured stream: %uHz, DAC %u-bit (%uB subslot, %uch, alt=%u, epOut=0x%02x, epFb=0x%02x)",
        res.sampleRateHz,
        res.dacBitDepth,
        res.dacSubslotBytes,
        activeAlt_.channels,
        res.altSetting,
        activeAlt_.epOutAddress,
        activeAlt_.epFeedbackAddress
    );
    return res;
}

int UsbIsoEngine::startStream() {
    if (deviceFaulted_.load(std::memory_order_acquire)) return -ENODEV;
    if (!streamConfigured_.load(std::memory_order_acquire)) return -EINVAL;
    fadeOutRemainingFrames_.store(0, std::memory_order_release);
    isPlaying_.store(true, std::memory_order_release);
    return 0;
}

int UsbIsoEngine::pauseStream() {
    isPlaying_.store(false, std::memory_order_release);
    return 0;
}

int UsbIsoEngine::flushStream() {
    isPlaying_.store(false, std::memory_order_release);
    flushPending_.store(true, std::memory_order_release);
    // Spin briefly (max ~25ms) for worker thread to consume flush so framesSubmitted/Completed reset cleanly
    for (int i = 0; i < 25 && flushPending_.load(std::memory_order_acquire); ++i) {
        if (!workerRunning_.load(std::memory_order_acquire)) {
            ringBuffer_.resetPositions();
            flushPending_.store(false, std::memory_order_release);
            break;
        }
        std::this_thread::sleep_for(std::chrono::milliseconds(1));
    }
    framesSubmitted_.store(0, std::memory_order_release);
    framesCompleted_.store(0, std::memory_order_release);
    return 0;
}

int UsbIsoEngine::stopStream() {
    std::lock_guard<std::mutex> lock(ctrlMutex_);
    stopWorkerThreadLocked();
    bool wasConfigured = false;
    uint8_t prevAsIntf = 0;
    {
        std::unique_lock<std::shared_mutex> ulock(streamBufferMutex_);
        wasConfigured = streamConfigured_.exchange(false, std::memory_order_acq_rel);
        prevAsIntf = activeAlt_.interfaceNum;
        ringBuffer_.release();
        std::vector<uint8_t>().swap(packScratch_);
    }
    if (wasConfigured && !deviceFaulted_.load(std::memory_order_acquire)) {
        setInterfaceAlt(prevAsIntf, 0);
    }
    return 0;
}

int UsbIsoEngine::writePcm(const uint8_t* inputData, size_t inputBytes) {
    if (deviceFaulted_.load(std::memory_order_acquire)) {
        return -ENODEV;
    }
    std::shared_lock<std::shared_mutex> slock(streamBufferMutex_);
    if (!streamConfigured_.load(std::memory_order_acquire) ||
        !inputData || inputBytes == 0 || activeInputFrameBytes_ == 0 || activeDacFrameBytes_ == 0) {
        return 0;
    }

    const size_t inputFrames = inputBytes / activeInputFrameBytes_;
    if (inputFrames == 0) return 0;

    const size_t freeRingBytes = ringBuffer_.availableToWrite();
    const size_t maxFramesBySpace = freeRingBytes / activeDacFrameBytes_;
    if (maxFramesBySpace == 0) {
        return 0; // Backpressure to ExoPlayer AudioSink
    }

    const size_t framesToPack = std::min(inputFrames, maxFramesBySpace);
    const size_t outBytes = framesToPack * activeDacFrameBytes_;

    // Fast path: 1:1 raw copy when input wire layout matches DAC wire layout identically
    const bool isExactByteMatch =
        (activeInputChannels_ == static_cast<int>(activeAlt_.channels)) &&
        ((activeInputEncoding_ == kEncPcm16 && activeAlt_.subslotSize == 2 && activeAlt_.bitResolution == 16) ||
         (activeInputEncoding_ == kEncPcm24 && activeAlt_.subslotSize == 3 && activeAlt_.bitResolution == 24) ||
         (activeInputEncoding_ == kEncPcm32 && activeAlt_.subslotSize == 4 && activeAlt_.bitResolution == 32));

    if (isExactByteMatch) {
        size_t written = ringBuffer_.write(inputData, outBytes);
        size_t consumedFrames = written / activeDacFrameBytes_;
        framesSubmitted_.fetch_add(consumedFrames, std::memory_order_relaxed);
        return static_cast<int>(consumedFrames * activeInputFrameBytes_);
    }

    if (packScratch_.size() < outBytes) {
        packScratch_.resize(outBytes);
    }

    const uint32_t inSampleBytes = bytesPerInputSample(activeInputEncoding_);
    const uint8_t dacCh = activeAlt_.channels;
    const uint8_t dacSubslot = activeAlt_.subslotSize;
    const uint8_t dacBits = activeAlt_.bitResolution;

    uint8_t* dst = packScratch_.data();
    const uint8_t* src = inputData;

    for (size_t f = 0; f < framesToPack; ++f) {
        int32_t sL = readInputSampleAsS32(src, activeInputEncoding_, dacBits);
        int32_t sR = (activeInputChannels_ >= 2)
                         ? readInputSampleAsS32(src + inSampleBytes, activeInputEncoding_, dacBits)
                         : sL;
        for (uint8_t c = 0; c < dacCh; ++c) {
            int32_t sample = 0;
            if (c == 0) {
                sample = sL;
            } else if (c == 1) {
                sample = sR;
            } else if (c < activeInputChannels_) {
                sample = readInputSampleAsS32(src + c * inSampleBytes, activeInputEncoding_, dacBits);
            }
            writeSampleToDac(dst, sample, dacSubslot);
            dst += dacSubslot;
        }
        src += activeInputFrameBytes_;
    }

    size_t written = ringBuffer_.write(packScratch_.data(), outBytes);
    size_t consumedFrames = written / activeDacFrameBytes_;
    framesSubmitted_.fetch_add(consumedFrames, std::memory_order_relaxed);
    return static_cast<int>(consumedFrames * activeInputFrameBytes_);
}

UsbStreamStats UsbIsoEngine::getStats() const {
    std::shared_lock<std::shared_mutex> slock(streamBufferMutex_);
    UsbStreamStats s;
    s.framesSubmitted = framesSubmitted_.load(std::memory_order_acquire);
    s.framesCompleted = framesCompleted_.load(std::memory_order_acquire);
    s.underrunCount = underrunCount_.load(std::memory_order_acquire);
    s.ringBufferedBytes = streamConfigured_.load(std::memory_order_acquire) ? ringBuffer_.availableToRead() : 0;
    s.asyncFeedbackActive = asyncFeedbackActive_.load(std::memory_order_acquire);
    s.deviceFaulted = deviceFaulted_.load(std::memory_order_acquire);
    s.lastErrorCode = lastErrorCode_.load(std::memory_order_acquire);
    return s;
}

int UsbIsoEngine::setHardwareVolume(int32_t unit256Db) {
    std::lock_guard<std::mutex> lock(ctrlMutex_);
    if (!isOpen_ || !caps_.volumeRange.supported || parsed_.featureUnitId == 0) {
        return -ENOTSUP;
    }

    int32_t clamped = std::max(caps_.volumeRange.minUnit256Db, std::min(unit256Db, caps_.volumeRange.maxUnit256Db));
    if (caps_.volumeRange.resUnit256Db > 1) {
        int32_t steps = (clamped - caps_.volumeRange.minUnit256Db + caps_.volumeRange.resUnit256Db / 2) /
                        caps_.volumeRange.resUnit256Db;
        clamped = caps_.volumeRange.minUnit256Db + steps * caps_.volumeRange.resUnit256Db;
        if (clamped > caps_.volumeRange.maxUnit256Db) clamped = caps_.volumeRange.maxUnit256Db;
    }

    uint8_t buf[2];
    writeLe16(buf, static_cast<uint16_t>(static_cast<int16_t>(clamped)));
    const uint16_t wIndex = static_cast<uint16_t>((parsed_.featureUnitId << 8) | parsed_.acInterface);
    const uint8_t req = (parsed_.uacVersion == 2) ? kUac2Cur : kUac1SetCur;

    int ret = 0;
    if (!caps_.volumeRange.useChannelControl) {
        ret = controlTransfer(kReqTypeClassIntfOut, req, static_cast<uint16_t>((kFuVolumeControl << 8) | 0u), wIndex, buf, 2);
    } else {
        int r1 = controlTransfer(kReqTypeClassIntfOut, req, static_cast<uint16_t>((kFuVolumeControl << 8) | 1u), wIndex, buf, 2);
        int r2 = controlTransfer(kReqTypeClassIntfOut, req, static_cast<uint16_t>((kFuVolumeControl << 8) | 2u), wIndex, buf, 2);
        ret = (r1 >= 0 && r2 >= 0) ? 0 : (r1 < 0 ? r1 : r2);
    }
    if (ret >= 0) {
        caps_.volumeRange.curUnit256Db = clamped;
        return 0;
    }
    return ret;
}

int UsbIsoEngine::setHardwareMute(bool muted) {
    std::lock_guard<std::mutex> lock(ctrlMutex_);
    if (!isOpen_ || !caps_.volumeRange.muteSupported || parsed_.featureUnitId == 0) {
        return -ENOTSUP;
    }
    uint8_t val = muted ? 1u : 0u;
    const uint16_t wIndex = static_cast<uint16_t>((parsed_.featureUnitId << 8) | parsed_.acInterface);
    const uint8_t req = (parsed_.uacVersion == 2) ? kUac2Cur : kUac1SetCur;

    if (!caps_.volumeRange.muteUseChannelControl) {
        int ret = controlTransfer(kReqTypeClassIntfOut, req, static_cast<uint16_t>((kFuMuteControl << 8) | 0u), wIndex, &val, 1);
        return ret >= 0 ? 0 : ret;
    } else {
        int r1 = controlTransfer(kReqTypeClassIntfOut, req, static_cast<uint16_t>((kFuMuteControl << 8) | 1u), wIndex, &val, 1);
        int r2 = controlTransfer(kReqTypeClassIntfOut, req, static_cast<uint16_t>((kFuMuteControl << 8) | 2u), wIndex, &val, 1);
        return (r1 >= 0 && r2 >= 0) ? 0 : (r1 < 0 ? r1 : r2);
    }
}

void UsbIsoEngine::stopWorkerThreadLocked() {
    stopRequested_.store(true, std::memory_order_release);
    isPlaying_.store(false, std::memory_order_release);
    if (workerThread_.joinable()) {
        workerThread_.join();
    }
    workerRunning_.store(false, std::memory_order_release);
}

void UsbIsoEngine::closeDevice() {
    std::lock_guard<std::mutex> lock(ctrlMutex_);
    stopWorkerThreadLocked();
    {
        std::unique_lock<std::shared_mutex> ulock(streamBufferMutex_);
        streamConfigured_.store(false, std::memory_order_release);
        ringBuffer_.release();
        std::vector<uint8_t>().swap(packScratch_);
    }
    if (isOpen_) {
        releaseAndReattachInterfaces();
        isOpen_ = false;
        fd_ = -1;
    }
}

void UsbIsoEngine::isoWorkerLoop() {
    // Elevate native audio I/O thread priority to real-time audio tier
    setpriority(PRIO_PROCESS, 0, -16);

    const uint32_t intervalsPerSec = computeIntervalsPerSec(activeAlt_.epOutInterval, isHighSpeed_);
    const uint32_t nominalFp = static_cast<uint32_t>(
        (static_cast<uint64_t>(activeSampleRateHz_) << 16) / std::max<uint32_t>(intervalsPerSec, 1u)
    );
    const uint32_t minFp = static_cast<uint32_t>((static_cast<uint64_t>(nominalFp) * 98u) / 100u);
    const uint32_t maxFp = static_cast<uint32_t>((static_cast<uint64_t>(nominalFp) * 102u) / 100u);
    uint32_t currentFp = nominalFp;
    uint32_t fracAccum = 0;

    const uint32_t maxPktBytes = std::max<uint32_t>(activeAlt_.epOutMaxPacket, activeDacFrameBytes_);
    const uint32_t maxFramesPerPkt = std::max<uint32_t>(1u, maxPktBytes / activeDacFrameBytes_);
    const uint32_t outUrbBufBytes = kPacketsPerUrb * maxPktBytes;

    // Pre-allocate OUT URB pool (0 malloc inside hot loop)
    std::vector<IsoUrbSlot> outSlots(kNumOutUrbs);
    for (int i = 0; i < kNumOutUrbs; ++i) {
        outSlots[i].urb = allocIsoUrb(kPacketsPerUrb);
        outSlots[i].dataBuf = static_cast<uint8_t*>(std::calloc(1, outUrbBufBytes));
        outSlots[i].bufCapacity = outUrbBufBytes;
        outSlots[i].isFeedback = false;
        if (!outSlots[i].urb || !outSlots[i].dataBuf) {
            deviceFaulted_.store(true, std::memory_order_release);
            lastErrorCode_.store(ENOMEM, std::memory_order_release);
        }
    }

    // Optional IN Feedback URB pool
    const bool useFeedback = (activeAlt_.epFeedbackAddress != 0) &&
                             (activeAlt_.epFeedbackMaxPacket >= 3) &&
                             (activeAlt_.epFeedbackMaxPacket <= 8);
    std::vector<IsoUrbSlot> fbSlots;
    if (useFeedback) {
        fbSlots.resize(kNumFbUrbs);
        for (int i = 0; i < kNumFbUrbs; ++i) {
            fbSlots[i].urb = allocIsoUrb(1);
            fbSlots[i].dataBuf = static_cast<uint8_t*>(std::calloc(1, activeAlt_.epFeedbackMaxPacket));
            fbSlots[i].bufCapacity = activeAlt_.epFeedbackMaxPacket;
            fbSlots[i].isFeedback = true;
        }
    }

    auto submitOutSlot = [&](IsoUrbSlot& slot) -> bool {
        if (!slot.urb || !slot.dataBuf) return false;
        usbdevfs_urb* u = slot.urb;
        std::memset(u, 0, sizeof(usbdevfs_urb));
        u->type = USBDEVFS_URB_TYPE_ISO;
        u->endpoint = activeAlt_.epOutAddress;
        u->flags = USBDEVFS_URB_ISO_ASAP;
        u->buffer = slot.dataBuf;
        u->number_of_packets = kPacketsPerUrb;
        u->usercontext = &slot;

        const bool playing = isPlaying_.load(std::memory_order_acquire);
        uint32_t totalBytes = 0;
        uint32_t realAudioFrames = 0;

        for (int p = 0; p < kPacketsPerUrb; ++p) {
            fracAccum += currentFp;
            uint32_t frames = fracAccum >> 16;
            fracAccum &= 0xFFFFu;
            if (frames > maxFramesPerPkt) frames = maxFramesPerPkt;
            uint32_t pktBytes = frames * activeDacFrameBytes_;

            uint8_t* pktDst = slot.dataBuf + totalBytes;
            if (playing) {
                size_t got = ringBuffer_.read(pktDst, pktBytes);
                if (got < pktBytes) {
                    std::memset(pktDst + got, 0, pktBytes - got);
                    if (framesSubmitted_.load(std::memory_order_relaxed) > framesCompleted_.load(std::memory_order_relaxed)) {
                        underrunCount_.fetch_add(1, std::memory_order_relaxed);
                    }
                }
                realAudioFrames += static_cast<uint32_t>(got / activeDacFrameBytes_);

                // Optional smooth 15ms fade-out during stream teardown
                uint32_t fadeRem = fadeOutRemainingFrames_.load(std::memory_order_acquire);
                if (fadeRem > 0 && got > 0) {
                    uint32_t fadeTot = std::max<uint32_t>(1u, fadeOutTotalFrames_.load(std::memory_order_relaxed));
                    uint32_t gotFrames = static_cast<uint32_t>(got / activeDacFrameBytes_);
                    for (uint32_t f = 0; f < gotFrames; ++f) {
                        float g = (fadeRem > 0) ? (static_cast<float>(fadeRem) / static_cast<float>(fadeTot)) : 0.0f;
                        if (fadeRem > 0) --fadeRem;
                        uint8_t* framePtr = pktDst + f * activeDacFrameBytes_;
                        for (uint8_t c = 0; c < activeAlt_.channels; ++c) {
                            uint8_t* sp = framePtr + c * activeAlt_.subslotSize;
                            if (activeAlt_.subslotSize == 4) {
                                int32_t v = static_cast<int32_t>(readLe32(sp));
                                writeLe32(sp, static_cast<uint32_t>(static_cast<int32_t>(v * g)));
                            } else if (activeAlt_.subslotSize == 3) {
                                int32_t v = static_cast<int32_t>(sp[0]) |
                                            (static_cast<int32_t>(sp[1]) << 8) |
                                            (static_cast<int32_t>(static_cast<int8_t>(sp[2])) << 16);
                                int32_t scaled = static_cast<int32_t>(v * g);
                                writeLe24(sp, static_cast<uint32_t>(scaled));
                            } else {
                                int16_t v = readLe16Signed(sp);
                                writeLe16(sp, static_cast<uint16_t>(static_cast<int16_t>(v * g)));
                            }
                        }
                    }
                    fadeOutRemainingFrames_.store(fadeRem, std::memory_order_release);
                }
            } else {
                std::memset(pktDst, 0, pktBytes);
            }

            u->iso_frame_desc[p].length = pktBytes;
            u->iso_frame_desc[p].actual_length = 0;
            u->iso_frame_desc[p].status = 0;
            totalBytes += pktBytes;
        }

        u->buffer_length = static_cast<int>(totalBytes);
        slot.audioFrames = realAudioFrames;

        int ret = ioctl(fd_, USBDEVFS_SUBMITURB, u);
        if (ret < 0) {
            int err = errno;
            lastErrorCode_.store(err, std::memory_order_release);
            if (isFatalUsbErrno(err)) {
                deviceFaulted_.store(true, std::memory_order_release);
            }
            return false;
        }
        slot.inFlight = true;
        return true;
    };

    auto submitFbSlot = [&](IsoUrbSlot& slot) -> bool {
        if (!slot.urb || !slot.dataBuf) return false;
        usbdevfs_urb* u = slot.urb;
        std::memset(u, 0, sizeof(usbdevfs_urb));
        u->type = USBDEVFS_URB_TYPE_ISO;
        u->endpoint = activeAlt_.epFeedbackAddress;
        u->flags = USBDEVFS_URB_ISO_ASAP;
        u->buffer = slot.dataBuf;
        u->buffer_length = static_cast<int>(activeAlt_.epFeedbackMaxPacket);
        u->number_of_packets = 1;
        u->usercontext = &slot;
        u->iso_frame_desc[0].length = activeAlt_.epFeedbackMaxPacket;
        u->iso_frame_desc[0].actual_length = 0;
        u->iso_frame_desc[0].status = 0;

        int ret = ioctl(fd_, USBDEVFS_SUBMITURB, u);
        if (ret < 0) {
            return false;
        }
        slot.inFlight = true;
        return true;
    };

    auto parseFeedbackAndUpdateRate = [&](const IsoUrbSlot& slot) {
        if (!slot.urb || !slot.dataBuf) return;
        const auto& desc = slot.urb->iso_frame_desc[0];
        if (desc.status != 0 || desc.actual_length < 3) return;

        uint32_t candidateFp = 0;
        if (isHighSpeed_ && desc.actual_length >= 4) {
            uint32_t raw1616 = readLe32(slot.dataBuf);
            uint32_t intervalMul = 1u << std::min<uint32_t>(
                (activeAlt_.epOutInterval > 0 ? activeAlt_.epOutInterval - 1u : 0u), 6u
            );
            uint64_t scaled = static_cast<uint64_t>(raw1616) * intervalMul;
            if (scaled >= minFp && scaled <= maxFp) {
                candidateFp = static_cast<uint32_t>(scaled);
            } else if (raw1616 >= minFp && raw1616 <= maxFp) {
                candidateFp = raw1616;
            }
        } else {
            // Full-Speed 10.14 format -> shift left 2 to 16.16
            uint32_t raw1014 = readLe24(slot.dataBuf);
            uint32_t as1616 = raw1014 << 2;
            if (as1616 >= minFp && as1616 <= maxFp) {
                candidateFp = as1616;
            }
        }

        if (candidateFp >= minFp && candidateFp <= maxFp) {
            // Gentle first-order IIR smoothing
            currentFp = static_cast<uint32_t>((static_cast<uint64_t>(currentFp) * 7u + candidateFp) / 8u);
            asyncFeedbackActive_.store(true, std::memory_order_release);
        }
    };

    // Prime initial URB pipeline
    if (!deviceFaulted_.load(std::memory_order_acquire)) {
        for (auto& slot : outSlots) {
            if (!submitOutSlot(slot)) break;
        }
        for (auto& fb : fbSlots) {
            submitFbSlot(fb);
        }
    }

    int consecutiveNonFatalErrors = 0;

    while (!stopRequested_.load(std::memory_order_acquire) &&
           !deviceFaulted_.load(std::memory_order_acquire)) {
        if (flushPending_.exchange(false, std::memory_order_acq_rel)) {
            ringBuffer_.resetPositions();
        }

        pollfd pfd{};
        pfd.fd = fd_;
        pfd.events = POLLOUT;
        pfd.revents = 0;

        int pr = poll(&pfd, 1, 20);
        if (pr < 0) {
            if (errno == EINTR) continue;
            if (isFatalUsbErrno(errno)) {
                lastErrorCode_.store(errno, std::memory_order_release);
                deviceFaulted_.store(true, std::memory_order_release);
                break;
            }
            continue;
        }
        if ((pfd.revents & (POLLERR | POLLHUP | POLLNVAL)) != 0) {
            lastErrorCode_.store(ENODEV, std::memory_order_release);
            deviceFaulted_.store(true, std::memory_order_release);
            break;
        }
        if (pr == 0) {
            continue;
        }

        // Reap all completed URBs non-blockingly
        while (true) {
            usbdevfs_urb* reaped = nullptr;
            int r = ioctl(fd_, USBDEVFS_REAPURBNDELAY, &reaped);
            if (r < 0) {
                int err = errno;
                if (err == EAGAIN || err == EINTR) {
                    break;
                }
                lastErrorCode_.store(err, std::memory_order_release);
                if (isFatalUsbErrno(err)) {
                    deviceFaulted_.store(true, std::memory_order_release);
                }
                break;
            }
            if (!reaped) break;

            auto* slot = static_cast<IsoUrbSlot*>(reaped->usercontext);
            if (!slot) continue;
            slot->inFlight = false;

            if (reaped->status == -ENODEV || reaped->status == -ESHUTDOWN || reaped->status == -ENOENT) {
                if (!stopRequested_.load(std::memory_order_acquire)) {
                    lastErrorCode_.store(-reaped->status, std::memory_order_release);
                    deviceFaulted_.store(true, std::memory_order_release);
                }
                break;
            }

            if (slot->isFeedback) {
                parseFeedbackAndUpdateRate(*slot);
                if (!stopRequested_.load(std::memory_order_acquire) &&
                    !deviceFaulted_.load(std::memory_order_acquire)) {
                    submitFbSlot(*slot);
                }
            } else {
                if (slot->audioFrames > 0) {
                    framesCompleted_.fetch_add(slot->audioFrames, std::memory_order_release);
                }
                if (!stopRequested_.load(std::memory_order_acquire) &&
                    !deviceFaulted_.load(std::memory_order_acquire)) {
                    if (!submitOutSlot(*slot)) {
                        ++consecutiveNonFatalErrors;
                        if (consecutiveNonFatalErrors >= 8) {
                            deviceFaulted_.store(true, std::memory_order_release);
                            break;
                        }
                    } else {
                        consecutiveNonFatalErrors = 0;
                    }
                }
            }
        }
    }

    // Abort and reap all remaining in-flight URBs before freeing buffers (zero kernel UAF / hang)
    auto discardPool = [&](std::vector<IsoUrbSlot>& pool) {
        for (auto& slot : pool) {
            if (slot.inFlight && slot.urb && fd_ >= 0) {
                ioctl(fd_, USBDEVFS_DISCARDURB, slot.urb);
            }
        }
    };
    discardPool(outSlots);
    discardPool(fbSlots);

    if (fd_ >= 0) {
        for (int tries = 0; tries < 24; ++tries) {
            bool anyLeft = false;
            for (const auto& s : outSlots) if (s.inFlight) anyLeft = true;
            for (const auto& s : fbSlots) if (s.inFlight) anyLeft = true;
            if (!anyLeft) break;

            usbdevfs_urb* reaped = nullptr;
            int r = ioctl(fd_, USBDEVFS_REAPURBNDELAY, &reaped);
            if (r == 0 && reaped && reaped->usercontext) {
                static_cast<IsoUrbSlot*>(reaped->usercontext)->inFlight = false;
                continue;
            }
            if (r < 0 && isFatalUsbErrno(errno)) {
                break;
            }
            std::this_thread::sleep_for(std::chrono::milliseconds(2));
        }
    }

    for (auto& s : outSlots) {
        std::free(s.urb);
        std::free(s.dataBuf);
    }
    for (auto& s : fbSlots) {
        std::free(s.urb);
        std::free(s.dataBuf);
    }

    workerRunning_.store(false, std::memory_order_release);
}

} // namespace breeze::usbdac
