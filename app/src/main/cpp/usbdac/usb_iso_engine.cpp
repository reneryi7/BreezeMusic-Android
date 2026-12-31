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
#include <cinttypes>
#include <cmath>
#include <cstdio>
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
constexpr uint8_t kCsClockValidControl = 0x02;
constexpr uint8_t kCxClockSelectorControl = 0x01;
constexpr uint8_t kFuMuteControl = 0x01;
constexpr uint8_t kFuVolumeControl = 0x02;
constexpr uint8_t kEpSamFreqControl = 0x01;

// Known USB Audio bridge vendor IDs requiring Linux QUIRK_FLAG_CTL_MSG_DELAY
// e.g. Comtrue CT7601/CT7602 (0x2fc6, used in DUNU DTC 480 / Moondrop / Tanchjim / iBasso),
// Savitech SA9227/SA9312 & FiiO (0x262a), Realtek ALC4050/5686 (0x0bda), TTGK OEM dongles (0x3302),
// XMOS XU208/316 (0x20b1), Thesycon (0x152a), Apple USB-C Adapter (0x05ac), C-Media (0x0d8c).
inline int resolveCtlMsgDelayMs(int vendorId) {
    switch (vendorId) {
        case 0x2fc6: // Comtrue Inc.
        case 0x262a: // Savitech Corp. / FiiO
        case 0x0bda: // Realtek USB Audio bridges
            return 20;
        case 0x3302: // TTGK / OEM portable CS43131/CS43198 dongles
            return 15;
        case 0x05ac: // Apple USB-C to 3.5mm Adapter
        case 0x0d8c: // C-Media Electronics
        case 0x10d6: // Actions Semiconductor
        case 0x18d1: // Google USB-C audio adapters
        case 0x22d9: // Oppo / OEM dongles
        case 0x31b2: // Cayin / Hidizs / OEM bridges
            return 10;
        case 0x20b1: // XMOS Ltd.
        case 0x152a: // Thesycon System Audio
            return 5;
        default:
            return 2;
    }
}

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

// True physical disconnect / closed-fd errors that immediately invalidate the USB session.
// Note: EPROTO / EPIPE / ENOENT on optional control transfers (e.g. CLOCK_VALID or 2B GET_RANGE)
// frequently represent a benign firmware STALL and must NOT poison deviceFaulted_.
inline bool isDisconnectUsbErrno(int err) {
    return err == ENODEV || err == ESHUTDOWN || err == EBADF;
}

inline bool isFatalIsoSubmitErrno(int err) {
    return err == ENODEV || err == ESHUTDOWN || err == EBADF;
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

// O(1) probe on incoming PCM block to verify upstream audio is non-silent
inline bool sampleBufferHasNonZeroBytes(const uint8_t* data, size_t len) {
    if (!data || len == 0) return false;
    const size_t offsets[4] = {
        0,
        len / 3,
        (len * 2) / 3,
        len - 1
    };
    for (size_t off : offsets) {
        size_t end = std::min(len, off + 8u);
        for (size_t i = off; i < end; ++i) {
            if (data[i] != 0) return true;
        }
    }
    return false;
}

// Bit-exact sample conversion into target DAC subslot (2, 3, or 4 bytes LE, MSB-aligned)
inline void writeSampleToDac(uint8_t* dst, int32_t s32, uint8_t subslotSize) {
    if (subslotSize == 4) {
        writeLe32(dst, static_cast<uint32_t>(s32));
    } else if (subslotSize == 3) {
        // 24-bit LE packed from bits 31..8 of s32 (unsigned shift avoids implementation-defined behavior)
        uint32_t u = static_cast<uint32_t>(s32) >> 8;
        dst[0] = static_cast<uint8_t>(u & 0xFFu);
        dst[1] = static_cast<uint8_t>((u >> 8) & 0xFFu);
        dst[2] = static_cast<uint8_t>((u >> 16) & 0xFFu);
    } else {
        // 16-bit LE from bits 31..16
        uint16_t u16 = static_cast<uint16_t>(static_cast<uint32_t>(s32) >> 16);
        writeLe16(dst, u16);
    }
}

inline int32_t scaleSampleS32(int32_t s32, double gain) {
    double scaled = static_cast<double>(s32) * gain;
    if (scaled < static_cast<double>(INT32_MIN)) return INT32_MIN;
    if (scaled > static_cast<double>(INT32_MAX)) return INT32_MAX;
    return static_cast<int32_t>(std::llround(scaled));
}

inline int32_t clampDoubleToS32(double v) {
    if (v < static_cast<double>(INT32_MIN)) return INT32_MIN;
    if (v > static_cast<double>(INT32_MAX)) return INT32_MAX;
    return static_cast<int32_t>(std::llround(v));
}

inline int32_t readInputSampleAsS32(const uint8_t* src, int inputEncoding, uint8_t targetBitRes) {
    switch (inputEncoding) {
        case kEncPcm16: {
            int16_t s16 = readLe16Signed(src);
            return static_cast<int32_t>(static_cast<uint32_t>(static_cast<int32_t>(s16)) << 16);
        }
        case kEncPcm24: {
            uint32_t u24 = static_cast<uint32_t>(src[0]) |
                           (static_cast<uint32_t>(src[1]) << 8) |
                           (static_cast<uint32_t>(src[2]) << 16);
            return static_cast<int32_t>(u24 << 8);
        }
        case kEncPcm32: {
            return static_cast<int32_t>(readLe32(src));
        }
        case kEncPcmFloat: {
            float f = 0.0f;
            std::memcpy(&f, src, sizeof(float));
            if (!std::isfinite(f)) return 0;
            // Clamp to [-1.0, 1.0] before scaling so corrupted frames can never overflow std::llround
            const double clamped = std::max(-1.0, std::min(static_cast<double>(f), 1.0));
            if (targetBitRes <= 16) {
                int64_t q = std::llround(clamped * 32768.0);
                if (q < -32768) q = -32768;
                if (q > 32767) q = 32767;
                return static_cast<int32_t>(static_cast<uint32_t>(static_cast<int32_t>(q)) << 16);
            } else if (targetBitRes <= 24) {
                // Bit-exact recovery of FFmpeg 24-bit FLAC float (s24 / 8388608.0f)
                int64_t q = std::llround(clamped * 8388608.0);
                if (q < -8388608) q = -8388608;
                if (q > 8388607) q = 8388607;
                return static_cast<int32_t>(static_cast<uint32_t>(static_cast<int32_t>(q)) << 8);
            } else {
                int64_t q = std::llround(clamped * 2147483648.0);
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
    uint64_t epoch = 0;
    bool inFlight = false;
    bool isFeedback = false;
    bool isImplicitFeedback = false;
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

uint64_t SpscAudioRingBuffer::currentWritePosition() const {
    return writePos_.load(std::memory_order_acquire);
}

void SpscAudioRingBuffer::advanceReadTo(uint64_t targetWritePos) {
    uint64_t w = writePos_.load(std::memory_order_acquire);
    uint64_t r = readPos_.load(std::memory_order_relaxed);
    uint64_t clamped = std::min(targetWritePos, w);
    if (clamped > r) {
        readPos_.store(clamped, std::memory_order_release);
    }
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

void UsbIsoEngine::ctlDelay() const {
    if (ctlMsgDelayMs_ > 0) {
        std::this_thread::sleep_for(std::chrono::milliseconds(ctlMsgDelayMs_));
    }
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
        if (isDisconnectUsbErrno(err)) {
            deviceFaulted_.store(true, std::memory_order_release);
        }
        return -err;
    }
    return ret;
}

uint8_t UsbIsoEngine::queryActiveConfiguration() {
    uint8_t cfgVal = 0;
    // Standard USB Device GET_CONFIGURATION (bmRequestType=0x80, bRequest=0x08, wLength=1)
    int ret = controlTransfer(0x80, 0x08, 0, 0, &cfgVal, 1, 250);
    return (ret == 1) ? cfgVal : 0;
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
    if (parsed_.descriptorIndicatesFullSpeed) {
        return false;
    }
    // UAC2 devices default to High-Speed unless descriptor explicitly signals Full-Speed
    return parsed_.uacVersion == 2;
}

bool UsbIsoEngine::detachAndClaimInterface(uint8_t intfNum) {
    if (std::find(claimedInterfaces_.begin(), claimedInterfaces_.end(), intfNum) != claimedInterfaces_.end()) {
        return true;
    }

    // Detach Linux kernel driver (e.g. snd-usb-audio) if still bound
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
    for (const auto& inAlt : parsed_.inAltSettings) {
        if (std::find(asIntfs.begin(), asIntfs.end(), inAlt.interfaceNum) == asIntfs.end()) {
            asIntfs.push_back(inAlt.interfaceNum);
        }
    }
    const bool physicallyDisconnected = isDisconnectUsbErrno(lastErrorCode_.load(std::memory_order_acquire));
    if (!physicallyDisconnected) {
        for (uint8_t asIntf : asIntfs) {
            if (std::find(claimedInterfaces_.begin(), claimedInterfaces_.end(), asIntf) != claimedInterfaces_.end()) {
                // Temporarily issue SETINTERFACE(0) directly without being gated by software deviceFaulted_
                usbdevfs_setinterface si{};
                si.interface = asIntf;
                si.altsetting = 0;
                ioctl(fd_, USBDEVFS_SETINTERFACE, &si);
            }
        }
    }

    // Copy claimed interfaces so we re-bind snd-usb-audio even when Java UsbDeviceConnection.claimInterface(force=true)
    // performed the initial kernel driver disconnect before native openDevice().
    std::vector<uint8_t> toReconnect = claimedInterfaces_;
    for (uint8_t intf : detachedInterfaces_) {
        if (std::find(toReconnect.begin(), toReconnect.end(), intf) == toReconnect.end()) {
            toReconnect.push_back(intf);
        }
    }

    for (auto it = claimedInterfaces_.rbegin(); it != claimedInterfaces_.rend(); ++it) {
        unsigned int intf = *it;
        ioctl(fd_, USBDEVFS_RELEASEINTERFACE, &intf);
    }
    claimedInterfaces_.clear();

    // Immediately re-bind Linux snd-usb-audio whenever the device is still physically connected
    // (including software-faulted streams such as 32 consecutive ISO errors) so DAC never goes permanently dark.
    if (!physicallyDisconnected) {
        for (uint8_t intf : toReconnect) {
            usbdevfs_ioctl connectCmd{};
            connectCmd.ifno = intf;
            connectCmd.ioctl_code = USBDEVFS_CONNECT;
            connectCmd.data = nullptr;
            int r = ioctl(fd_, USBDEVFS_IOCTL, &connectCmd);
            if (r < 0 && errno != EBUSY && errno != ENODEV) {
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
        if (isDisconnectUsbErrno(err)) {
            deviceFaulted_.store(true, std::memory_order_release);
        }
        LOGW("USBDEVFS_SETINTERFACE intf=%u alt=%u failed errno=%d", intfNum, altSetting, err);
        return false;
    }
    return true;
}

bool UsbIsoEngine::ensureUac2ClockSelectorLocked(uint8_t selectorId, uint8_t selectorPin) {
    if (parsed_.uacVersion != 2 || selectorId == 0) return true;
    const uint16_t wValue = static_cast<uint16_t>(kCxClockSelectorControl << 8);
    const uint16_t wIndex = static_cast<uint16_t>((selectorId << 8) | parsed_.acInterface);

    uint8_t curPin = 0;
    int getRet = controlTransfer(kReqTypeClassIntfIn, kUac2Cur, wValue, wIndex, &curPin, 1, 300);
    if (getRet == 1 && curPin == selectorPin) {
        return true;
    }

    uint8_t targetPin = selectorPin;
    int setRet = controlTransfer(kReqTypeClassIntfOut, kUac2Cur, wValue, wIndex, &targetPin, 1, 400);
    if (setRet >= 0) {
        ctlDelay();
        return true;
    }
    LOGW("UAC2 clock selector %u pin %u SET_CUR failed: %d (continuing)", selectorId, targetPin, setRet);
    return false;
}

int UsbIsoEngine::checkUac2ClockValidLocked(uint8_t clockSourceId) {
    if (parsed_.uacVersion != 2 || clockSourceId == 0) return -1;
    const uint16_t wValue = static_cast<uint16_t>(kCsClockValidControl << 8);
    const uint16_t wIndex = static_cast<uint16_t>((clockSourceId << 8) | parsed_.acInterface);

    for (int retry = 0; retry < 3; ++retry) {
        uint8_t validByte = 0;
        int ret = controlTransfer(kReqTypeClassIntfIn, kUac2Cur, wValue, wIndex, &validByte, 1, 300);
        if (ret < 0) {
            // Many bridges STALL/EPIPE/EPROTO optional CLOCK_VALID queries; treat as unsupported rather than error
            return -1;
        }
        if (ret == 1 && validByte != 0) {
            return 1;
        }
        if (retry < 2) {
            std::this_thread::sleep_for(std::chrono::milliseconds(15));
        }
    }
    return 0;
}

void UsbIsoEngine::probeSampleRates() {
    caps_.supportedSampleRates.clear();
    if (parsed_.uacVersion == 2 && parsed_.clockSourceId != 0) {
        ensureUac2ClockSelectorLocked(parsed_.clockSelectorId, parsed_.clockSelectorPin);

        const uint16_t wValue = static_cast<uint16_t>(kCsSamFreqControl << 8);
        const uint16_t wIndex = static_cast<uint16_t>((parsed_.clockSourceId << 8) | parsed_.acInterface);

        // Step 1: Try querying wNumSubRanges (2 bytes), then full RANGE table dynamically.
        // Step 2: Some UAC2 firmwares STALL wLength=2 GET_RANGE; fall back immediately to a 194-byte
        // direct GET_RANGE (up to 16 subranges) so sample rate discovery never degrades to [48000] only.
        uint8_t headerBuf[2] = {0, 0};
        int hRet = controlTransfer(kReqTypeClassIntfIn, kUac2Range, wValue, wIndex, headerBuf, 2);
        ctlDelay();
        if (hRet >= 2) {
            uint16_t nSub = readLe16(headerBuf);
            if (nSub > 0 && nSub <= 64) {
                uint16_t totalLen = static_cast<uint16_t>(2u + nSub * 12u);
                std::vector<uint8_t> rangeBuf(totalLen, 0);
                int rRet = controlTransfer(kReqTypeClassIntfIn, kUac2Range, wValue, wIndex, rangeBuf.data(), totalLen);
                if (rRet >= 14) {
                    caps_.supportedSampleRates = parseUac2ClockRateRange(rangeBuf.data(), static_cast<size_t>(rRet));
                }
            }
        }
        if (caps_.supportedSampleRates.empty() && !deviceFaulted_.load(std::memory_order_acquire)) {
            constexpr uint16_t kFallbackSubRanges = 16;
            constexpr uint16_t kFallbackLen = static_cast<uint16_t>(2u + kFallbackSubRanges * 12u);
            std::vector<uint8_t> rangeBuf(kFallbackLen, 0);
            int rRet = controlTransfer(kReqTypeClassIntfIn, kUac2Range, wValue, wIndex, rangeBuf.data(), kFallbackLen);
            if (rRet >= 14) {
                uint16_t reportedSub = readLe16(rangeBuf.data());
                if (reportedSub > kFallbackSubRanges && reportedSub <= 64) {
                    ctlDelay();
                    uint16_t exactLen = static_cast<uint16_t>(2u + reportedSub * 12u);
                    std::vector<uint8_t> fullBuf(exactLen, 0);
                    int fullRet = controlTransfer(kReqTypeClassIntfIn, kUac2Range, wValue, wIndex, fullBuf.data(), exactLen);
                    if (fullRet >= 14) {
                        caps_.supportedSampleRates = parseUac2ClockRateRange(fullBuf.data(), static_cast<size_t>(fullRet));
                    }
                }
                if (caps_.supportedSampleRates.empty()) {
                    caps_.supportedSampleRates = parseUac2ClockRateRange(rangeBuf.data(), static_cast<size_t>(rRet));
                }
            }
        }
        // Fallback: query current clock frequency if GET_RANGE failed
        if (caps_.supportedSampleRates.empty() && !deviceFaulted_.load(std::memory_order_acquire)) {
            uint8_t curBuf[4] = {0};
            int cRet = controlTransfer(kReqTypeClassIntfIn, kUac2Cur, wValue, wIndex, curBuf, 4);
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
            // Dynamically read wNumSubRanges first so >4 subranges are never truncated
            uint8_t hdr[2] = {0, 0};
            uint16_t nSubExpected = 4;
            int hRet = controlTransfer(kReqTypeClassIntfIn, kUac2Range, wValue, wIndex, hdr, 2);
            ctlDelay();
            if (hRet >= 2) {
                uint16_t parsedSub = readLe16(hdr);
                if (parsedSub >= 1 && parsedSub <= 64) {
                    nSubExpected = parsedSub;
                }
            }
            uint16_t totalLen = static_cast<uint16_t>(2u + nSubExpected * 6u);
            std::vector<uint8_t> buf(totalLen, 0);
            int ret = controlTransfer(kReqTypeClassIntfIn, kUac2Range, wValue, wIndex, buf.data(), totalLen);
            if (ret >= 8) {
                uint16_t nSub = readLe16(buf.data());
                if (nSub > nSubExpected && nSub <= 64) {
                    ctlDelay();
                    uint16_t exactLen = static_cast<uint16_t>(2u + nSub * 6u);
                    // Use separate buffer so a firmware STALL on full fetch never wipes the valid initial subranges
                    std::vector<uint8_t> fullBuf(exactLen, 0);
                    int fullRet = controlTransfer(kReqTypeClassIntfIn, kUac2Range, wValue, wIndex, fullBuf.data(), exactLen);
                    if (fullRet >= 8) {
                        buf.swap(fullBuf);
                        ret = fullRet;
                        nSub = readLe16(buf.data());
                    }
                }
                if (nSub >= 1) {
                    // UAC2 spec: 0x8000 (-32768) is reserved for Silence (-infinity dB).
                    // Many DACs report an isolated [0x8000, 0x8000, res=0] subrange followed by the real dB range;
                    // ignore isolated 0x8000 points when computing min/max/res so step size is never corrupted.
                    bool hasRealRange = false;
                    int32_t minV = 0;
                    int32_t maxV = 0;
                    int32_t resV = 0;
                    for (uint16_t i = 0; i < nSub && static_cast<size_t>(2 + (i + 1) * 6) <= static_cast<size_t>(ret); ++i) {
                        int16_t sMin = readLe16Signed(buf.data() + 2 + i * 6);
                        int16_t sMax = readLe16Signed(buf.data() + 4 + i * 6);
                        uint16_t sRes = readLe16(buf.data() + 6 + i * 6);
                        // Skip isolated 0x8000 (-32768) silence-only point
                        if (sMin == INT16_MIN && sMax == INT16_MIN) continue;
                        // Clamp lower bound out of 0x8000 silence sentinel (-32767 = -127.996 dB)
                        int32_t adjMin = (sMin == INT16_MIN) ? (INT16_MIN + 1) : static_cast<int32_t>(sMin);
                        int32_t adjMax = static_cast<int32_t>(sMax);
                        if (adjMax < adjMin) continue;
                        if (!hasRealRange) {
                            minV = adjMin;
                            maxV = adjMax;
                            resV = static_cast<int32_t>(sRes);
                            hasRealRange = true;
                        } else {
                            if (adjMin < minV) minV = adjMin;
                            if (adjMax > maxV) maxV = adjMax;
                            if (sRes > 0 && (resV == 0 || static_cast<int32_t>(sRes) < resV)) {
                                resV = static_cast<int32_t>(sRes);
                            }
                        }
                    }
                    if (hasRealRange && maxV > minV) {
                        vr.minUnit256Db = minV;
                        vr.maxUnit256Db = maxV;
                        vr.resUnit256Db = (resV <= 0) ? 128 : resV;
                        uint8_t curBuf[2] = {0};
                        if (controlTransfer(kReqTypeClassIntfIn, kUac2Cur, wValue, wIndex, curBuf, 2) == 2) {
                            int16_t rawCur = readLe16Signed(curBuf);
                            vr.curUnit256Db = (rawCur == INT16_MIN) ? minV : static_cast<int32_t>(rawCur);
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
                int16_t rawMin = readLe16Signed(minB);
                int16_t rawMax = readLe16Signed(maxB);
                int32_t minV = (rawMin == INT16_MIN) ? (INT16_MIN + 1) : static_cast<int32_t>(rawMin);
                int32_t maxV = static_cast<int32_t>(rawMax);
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
                        int16_t rawCur = readLe16Signed(curB);
                        vr.curUnit256Db = (rawCur == INT16_MIN) ? minV : static_cast<int32_t>(rawCur);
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

void UsbIsoEngine::unmuteAndInitAllFeatureUnitsLocked(bool reapplyPrimaryVolume) {
    if (!isOpen_ || fd_ < 0 || deviceFaulted_.load(std::memory_order_acquire)) return;
    const uint8_t setReq = (parsed_.uacVersion == 2) ? kUac2Cur : kUac1SetCur;
    uint8_t unmuteVal = 0;

    // 1. Unmute and set 0 dB unity on all secondary Feature Units along the playback topology
    for (const auto& fu : parsed_.playbackFeatureUnits) {
        if (fu.id == 0) continue;
        const uint16_t wIndex = static_cast<uint16_t>((fu.id << 8) | parsed_.acInterface);
        const bool isPrimary = (fu.id == parsed_.featureUnitId);

        if (!isPrimary || !lastMutedState_) {
            if (fu.hasMasterMute) {
                controlTransfer(kReqTypeClassIntfOut, setReq, static_cast<uint16_t>((kFuMuteControl << 8) | 0u), wIndex, &unmuteVal, 1, 250);
            }
            if (fu.hasChannelMute) {
                controlTransfer(kReqTypeClassIntfOut, setReq, static_cast<uint16_t>((kFuMuteControl << 8) | 1u), wIndex, &unmuteVal, 1, 250);
                controlTransfer(kReqTypeClassIntfOut, setReq, static_cast<uint16_t>((kFuMuteControl << 8) | 2u), wIndex, &unmuteVal, 1, 250);
            }
        }

        if (!isPrimary && (fu.hasMasterVolume || fu.hasChannelVolume)) {
            // Set secondary FU to 0.0 dB unity so hidden downstream/upstream mixer FUs never silence output
            uint8_t unityBuf[2];
            writeLe16(unityBuf, 0u);
            if (fu.hasMasterVolume) {
                controlTransfer(kReqTypeClassIntfOut, setReq, static_cast<uint16_t>((kFuVolumeControl << 8) | 0u), wIndex, unityBuf, 2, 250);
            }
            if (fu.hasChannelVolume) {
                controlTransfer(kReqTypeClassIntfOut, setReq, static_cast<uint16_t>((kFuVolumeControl << 8) | 1u), wIndex, unityBuf, 2, 250);
                controlTransfer(kReqTypeClassIntfOut, setReq, static_cast<uint16_t>((kFuVolumeControl << 8) | 2u), wIndex, unityBuf, 2, 250);
            }
        }
    }

    // 2. Re-apply primary Feature Unit mute & volume (some DACs reset mute/volume on SET_INTERFACE)
    if (reapplyPrimaryVolume && parsed_.featureUnitId != 0) {
        if (caps_.volumeRange.muteSupported) {
            applyPrimaryFeatureUnitMuteLocked(lastMutedState_);
        }
        if (caps_.volumeRange.supported && hasDesiredVolume_) {
            applyPrimaryFeatureUnitVolumeLocked(desiredVolumeUnit256Db_);
        }
    }
    ctlDelay();
}

int UsbIsoEngine::applyPrimaryFeatureUnitMuteLocked(bool muted) {
    if (!isOpen_ || parsed_.featureUnitId == 0) return -ENOTSUP;
    uint8_t val = muted ? 1u : 0u;
    const uint16_t wIndex = static_cast<uint16_t>((parsed_.featureUnitId << 8) | parsed_.acInterface);
    const uint8_t req = (parsed_.uacVersion == 2) ? kUac2Cur : kUac1SetCur;

    int ret = -ENOTSUP;
    if (parsed_.hasMasterMute) {
        ret = controlTransfer(kReqTypeClassIntfOut, req, static_cast<uint16_t>((kFuMuteControl << 8) | 0u), wIndex, &val, 1);
    }
    // Always also drive ch1/ch2 when channel mute exists so dual-channel firmwares never stay muted
    if (parsed_.hasChannelMute) {
        int r1 = controlTransfer(kReqTypeClassIntfOut, req, static_cast<uint16_t>((kFuMuteControl << 8) | 1u), wIndex, &val, 1);
        int r2 = controlTransfer(kReqTypeClassIntfOut, req, static_cast<uint16_t>((kFuMuteControl << 8) | 2u), wIndex, &val, 1);
        if (ret < 0) {
            ret = (r1 >= 0 && r2 >= 0) ? 0 : (r1 < 0 ? r1 : r2);
        }
    }
    if (ret >= 0) {
        lastMutedState_ = muted;
    }
    return ret >= 0 ? 0 : ret;
}

int UsbIsoEngine::applyPrimaryFeatureUnitVolumeLocked(int32_t unit256Db) {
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
    const uint8_t setReq = (parsed_.uacVersion == 2) ? kUac2Cur : kUac1SetCur;
    const uint8_t getReq = (parsed_.uacVersion == 2) ? kUac2Cur : kUac1GetCur;

    auto writeCh12 = [&]() -> int {
        int r1 = controlTransfer(kReqTypeClassIntfOut, setReq, static_cast<uint16_t>((kFuVolumeControl << 8) | 1u), wIndex, buf, 2);
        int r2 = controlTransfer(kReqTypeClassIntfOut, setReq, static_cast<uint16_t>((kFuVolumeControl << 8) | 2u), wIndex, buf, 2);
        return (r1 >= 0 && r2 >= 0) ? 0 : (r1 < 0 ? r1 : r2);
    };

    int ret = 0;
    if (!caps_.volumeRange.useChannelControl) {
        ret = controlTransfer(kReqTypeClassIntfOut, setReq, static_cast<uint16_t>((kFuVolumeControl << 8) | 0u), wIndex, buf, 2);
        // Verify GET_CUR(ch0); some UAC2 DACs expose a dummy ch0 master while real attenuation lives on ch1+ch2
        uint8_t rb[2] = {0, 0};
        int rbRet = (ret >= 0)
                        ? controlTransfer(kReqTypeClassIntfIn, getReq, static_cast<uint16_t>((kFuVolumeControl << 8) | 0u), wIndex, rb, 2, 250)
                        : -1;
        if (rbRet == 2) {
            int32_t actual = readLe16Signed(rb);
            lastVolReadbackUnit256Db_ = actual;
            lastVolReadbackOk_ = true;
            int32_t diff = std::abs(actual - clamped);
            if (diff > std::max<int32_t>(caps_.volumeRange.resUnit256Db * 2, 512) && parsed_.hasChannelVolume) {
                LOGW("FU ch0 volume readback mismatch (want=%d got=%d), switching to ch1+ch2", clamped, actual);
                caps_.volumeRange.useChannelControl = true;
                ret = writeCh12();
            }
        } else if (ret < 0 && parsed_.hasChannelVolume) {
            caps_.volumeRange.useChannelControl = true;
            ret = writeCh12();
        }
        // Only unstick independent ch1/ch2 when user requested a non-minimum master volume
        // and ch1 readback clearly disagrees with clamped (prevents shared ch0/ch1 DACs from jumping to 0 dB at low volume!)
        if (ret >= 0 &&
            parsed_.hasChannelVolume &&
            !caps_.volumeRange.useChannelControl &&
            clamped > caps_.volumeRange.minUnit256Db + 512) {
            uint8_t ch1Buf[2] = {0, 0};
            if (controlTransfer(kReqTypeClassIntfIn, getReq, static_cast<uint16_t>((kFuVolumeControl << 8) | 1u), wIndex, ch1Buf, 2, 200) == 2) {
                int32_t ch1Val = static_cast<int32_t>(readLe16Signed(ch1Buf));
                if (ch1Val <= caps_.volumeRange.minUnit256Db + 256 && std::abs(ch1Val - clamped) > 512) {
                    uint8_t unity[2];
                    writeLe16(unity, static_cast<uint16_t>(static_cast<int16_t>(std::min<int32_t>(0, caps_.volumeRange.maxUnit256Db))));
                    controlTransfer(kReqTypeClassIntfOut, setReq, static_cast<uint16_t>((kFuVolumeControl << 8) | 1u), wIndex, unity, 2, 200);
                    controlTransfer(kReqTypeClassIntfOut, setReq, static_cast<uint16_t>((kFuVolumeControl << 8) | 2u), wIndex, unity, 2, 200);
                }
            }
        }
    } else {
        ret = writeCh12();
        uint8_t rb[2] = {0, 0};
        if (ret >= 0 &&
            controlTransfer(kReqTypeClassIntfIn, getReq, static_cast<uint16_t>((kFuVolumeControl << 8) | 1u), wIndex, rb, 2, 250) == 2) {
            lastVolReadbackUnit256Db_ = readLe16Signed(rb);
            lastVolReadbackOk_ = true;
        }
    }

    if (ret >= 0) {
        caps_.volumeRange.curUnit256Db = clamped;
        desiredVolumeUnit256Db_ = clamped;
        hasDesiredVolume_ = true;
        return 0;
    }
    return ret;
}

int UsbIsoEngine::openDevice(
    int fd,
    const uint8_t* rawDescriptors,
    size_t descLength,
    int isHighSpeedHint,
    int vendorId,
    int productId
) {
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
    softwareVolumeGain_.store(1.0f, std::memory_order_release);
    playerEnvelopeGain_.store(1.0f, std::memory_order_release);
    clockValidState_ = -1;
    clockReadbackHz_ = 0;
    lastVolReadbackUnit256Db_ = 0;
    lastVolReadbackOk_ = false;
    lastMutedState_ = false;
    hasDesiredVolume_ = false;
    activeImplicitFbEnabled_ = false;

    vendorId_ = vendorId;
    productId_ = productId;
    ctlMsgDelayMs_ = resolveCtlMsgDelayMs(vendorId);

    // Query active USB Configuration before parsing so multi-config (e.g. UAC1+UAC2) devices
    // strictly target the currently active configuration's interfaces & endpoints.
    fd_ = fd;
    uint8_t activeConfigVal = queryActiveConfiguration();

    parsed_ = parseUacDescriptors(rawDescriptors, descLength, activeConfigVal);
    if (!parsed_.isValid()) {
        LOGE("No valid UAC1/UAC2 PCM OUT descriptors found (len=%zu, activeCfg=%u)", descLength, activeConfigVal);
        lastErrorCode_.store(ENODEV, std::memory_order_release);
        fd_ = -1;
        return -ENODEV;
    }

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
    // Unmute & unity all secondary Feature Units up-front
    unmuteAndInitAllFeatureUnitsLocked(false);

    LOGI(
        "Opened UAC%d DAC %04x:%04x (HS=%d, ctlDelay=%dms, alts=%zu, inAlts=%zu, fus=%zu, rates=%zu, hwVol=%d, maxBit=%u)",
        caps_.uacVersion,
        vendorId_,
        productId_,
        caps_.isHighSpeed ? 1 : 0,
        ctlMsgDelayMs_,
        parsed_.outAltSettings.size(),
        parsed_.inAltSettings.size(),
        parsed_.playbackFeatureUnits.size(),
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

bool UsbIsoEngine::readUac2ClockSampleRateLocked(uint8_t clockSourceId, uint32_t& outRateHz) {
    if (clockSourceId == 0) return false;
    const uint16_t wValue = static_cast<uint16_t>(kCsSamFreqControl << 8);
    const uint16_t wIndex = static_cast<uint16_t>((clockSourceId << 8) | parsed_.acInterface);
    uint8_t readBack[4] = {0};
    int verifyRet = controlTransfer(kReqTypeClassIntfIn, kUac2Cur, wValue, wIndex, readBack, 4, 300);
    if (verifyRet == 4) {
        outRateHz = readLe32(readBack);
        clockReadbackHz_ = outRateHz;
        return true;
    }
    return false;
}

bool UsbIsoEngine::verifyUac2ClockSampleRateLocked(uint8_t clockSourceId, uint32_t expectedRateHz) {
    if (clockSourceId == 0) return true;
    uint32_t actual = 0;
    if (readUac2ClockSampleRateLocked(clockSourceId, actual)) {
        if (actual != expectedRateHz) {
            LOGW("UAC2 clock %u readback mismatch: wanted=%u got=%u", clockSourceId, expectedRateHz, actual);
            return false;
        }
    }
    return true;
}

bool UsbIsoEngine::setUac2ClockSampleRate(
    uint8_t clockSourceId,
    uint8_t selectorId,
    uint8_t selectorPin,
    uint32_t sampleRateHz
) {
    if (clockSourceId == 0) return false;
    ensureUac2ClockSelectorLocked(selectorId, selectorPin);

    uint8_t rateBuf[4];
    writeLe32(rateBuf, sampleRateHz);
    const uint16_t wValue = static_cast<uint16_t>(kCsSamFreqControl << 8);
    const uint16_t wIndex = static_cast<uint16_t>((clockSourceId << 8) | parsed_.acInterface);

    int ret = controlTransfer(kReqTypeClassIntfOut, kUac2Cur, wValue, wIndex, rateBuf, 4, 500);
    if (ret < 0) {
        LOGW("UAC2 SET_CUR clock %u -> %u Hz failed: %d", clockSourceId, sampleRateHz, ret);
        return false;
    }

    ctlDelay();
    clockValidState_ = checkUac2ClockValidLocked(clockSourceId);

    if (!verifyUac2ClockSampleRateLocked(clockSourceId, sampleRateHz)) {
        return false;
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
    if (ret >= 0) {
        ctlDelay();
    }
    return ret >= 0;
}

UsbStreamConfigResult UsbIsoEngine::configureStream(uint32_t sampleRateHz, int inputEncoding, int inputChannels) {
    std::lock_guard<std::mutex> lock(ctrlMutex_);
    UsbStreamConfigResult res;

    if (!isOpen_ || fd_ < 0 || deviceFaulted_.load(std::memory_order_acquire)) {
        res.status = -ENODEV;
        return res;
    }

    // Smooth 15ms fade-out + drain in-flight URB pipeline before tearing down an active stream to prevent DAC pop
    if (workerRunning_.load(std::memory_order_acquire) && isPlaying_.load(std::memory_order_acquire)) {
        uint32_t fadeFrames = (activeSampleRateHz_ * 15u) / 1000u;
        if (fadeFrames > 0) {
            fadeOutTotalFrames_.store(fadeFrames, std::memory_order_relaxed);
            fadeOutRemainingFrames_.store(fadeFrames, std::memory_order_release);
            // Wait long enough for 15ms ramp + ~32ms in-flight ISO pipeline to reach wire before DISCARDURB
            std::this_thread::sleep_for(std::chrono::milliseconds(48));
        }
    }

    stopWorkerThreadLocked();
    if (streamConfigured_.load(std::memory_order_acquire)) {
        uint8_t prevAsIntf = activeAlt_.interfaceNum;
        bool prevImplicit = activeImplicitFbEnabled_;
        uint8_t prevInIntf = activeImplicitFbAlt_.interfaceNum;
        {
            std::unique_lock<std::shared_mutex> ulock(streamBufferMutex_);
            streamConfigured_.store(false, std::memory_order_release);
            activeImplicitFbEnabled_ = false;
        }
        setInterfaceAlt(prevAsIntf, 0);
        if (prevImplicit) {
            setInterfaceAlt(prevInIntf, 0);
        }
        ctlDelay();
    }

    // Strict bit-perfect rate check: never silently run a different DAC clock rate without resampling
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
    bool configuredOk = false;
    int lastAttemptErrno = 0;

    for (int attempt = 0; attempt < 8; ++attempt) {
        int chosenIdx = selectBestAltSetting(parsed_, targetRate, inputEncoding, inputChannels, isHighSpeed_, skipMask);
        if (chosenIdx < 0) break;
        if (chosenIdx < 64) {
            skipMask |= (1ULL << chosenIdx);
        }

        const UacAltSetting& cand = parsed_.outAltSettings[static_cast<size_t>(chosenIdx)];
        bool hwLocked = false;
        configuredViaAltFirst_ = false;

        if (parsed_.uacVersion == 2) {
            const uint8_t effClockId = (cand.clockSourceId != 0) ? cand.clockSourceId : parsed_.clockSourceId;
            const uint8_t effSelId = (cand.clockSourceId != 0) ? cand.clockSelectorId : parsed_.clockSelectorId;
            const uint8_t effSelPin = (cand.clockSourceId != 0) ? cand.clockSelectorPin : parsed_.clockSelectorPin;
            const bool effWritable = (cand.clockSourceId != 0) ? cand.clockFreqWritable : parsed_.clockFreqWritable;
            // Even when a buggy firmware marks bmControls read-only while exposing >1 sample rates,
            // attempt SET_CUR and verify readback so we never silently pitch-shift audio at a fixed rate.
            const bool shouldTrySetRate = effWritable || (caps_.supportedSampleRates.size() > 1);

            bool clockOk = false;
            if (effClockId == 0) {
                clockOk = true;
            } else if (shouldTrySetRate) {
                clockOk = setUac2ClockSampleRate(effClockId, effSelId, effSelPin, targetRate);
                if (!clockOk && !effWritable) {
                    // Truly read-only clock: allow only if current hardware clock actually matches targetRate
                    uint32_t hwCur = 0;
                    if (readUac2ClockSampleRateLocked(effClockId, hwCur) && hwCur == targetRate) {
                        clockOk = true;
                    }
                }
            } else {
                // Single fixed-rate clock: verify readback matches targetRate if supported
                uint32_t hwCur = 0;
                clockOk = !readUac2ClockSampleRateLocked(effClockId, hwCur) || (hwCur == targetRate);
            }

            bool altOk = setInterfaceAlt(cand.interfaceNum, cand.altSetting);
            if (altOk) {
                ctlDelay();
                if (!clockOk && effClockId != 0 && shouldTrySetRate) {
                    configuredViaAltFirst_ = true;
                    clockOk = setUac2ClockSampleRate(effClockId, effSelId, effSelPin, targetRate);
                } else if (clockOk && effClockId != 0 && shouldTrySetRate && !verifyUac2ClockSampleRateLocked(effClockId, targetRate)) {
                    // Some bridges reset clock when switching AltSetting; re-apply rate once after Alt lock
                    configuredViaAltFirst_ = true;
                    clockOk = setUac2ClockSampleRate(effClockId, effSelId, effSelPin, targetRate);
                }
            }
            if (altOk && clockOk) {
                hwLocked = true;
            } else if (altOk) {
                setInterfaceAlt(cand.interfaceNum, 0);
            }
        } else {
            // UAC1: set interface alt first, then set endpoint sampling frequency if supported or multi-rate
            if (setInterfaceAlt(cand.interfaceNum, cand.altSetting)) {
                ctlDelay();
                bool rateOk = true;
                if (cand.uac1HasSamFreqCtrl && cand.uac1SampleRates.size() > 1) {
                    rateOk = setUac1EndpointSampleRate(cand.epOutAddress, targetRate);
                } else if (cand.uac1HasSamFreqCtrl && cand.uac1SampleRates.empty()) {
                    rateOk = setUac1EndpointSampleRate(cand.epOutAddress, targetRate);
                } else if (!cand.uac1HasSamFreqCtrl && cand.uac1SampleRates.size() > 1) {
                    // Best-effort for buggy UAC1 firmwares omitting CS_EP bit0 while advertising multiple rates
                    setUac1EndpointSampleRate(cand.epOutAddress, targetRate);
                }
                if (rateOk) {
                    hwLocked = true;
                } else {
                    setInterfaceAlt(cand.interfaceNum, 0);
                }
            }
        }

        if (!hwLocked) {
            lastAttemptErrno = lastErrorCode_.load(std::memory_order_acquire);
            if (deviceFaulted_.load(std::memory_order_acquire)) break;
            continue;
        }

        // Re-apply unmute & volume on all playback FUs after Clock + Alt lock (prevents post-Alt auto-mute)
        unmuteAndInitAllFeatureUnitsLocked(true);

        // Optional implicit feedback IN endpoint activation (strictly guarded against mono/48kHz headphone mics)
        bool implicitOk = false;
        UacInAltSetting chosenInAlt{};
        int implicitIdx = findImplicitFeedbackInAlt(parsed_, cand, targetRate, isHighSpeed_);
        if (implicitIdx >= 0) {
            const UacInAltSetting& inCand = parsed_.inAltSettings[static_cast<size_t>(implicitIdx)];
            if (detachAndClaimInterface(inCand.interfaceNum) &&
                setInterfaceAlt(inCand.interfaceNum, inCand.altSetting)) {
                implicitOk = true;
                chosenInAlt = inCand;
                ctlDelay();
            }
        }

        // Compute dynamic 32-40ms ISO URB pipeline depth & allocate SPSC ring buffer
        uint32_t intervalsPerSec = computeIntervalsPerSec(cand.epOutInterval, isHighSpeed_);
        IsoUrbPipelineConfig urbCfg = computeIsoUrbPipeline(intervalsPerSec);

        {
            std::unique_lock<std::shared_mutex> ulock(streamBufferMutex_);
            activeAlt_ = cand;
            activeImplicitFbEnabled_ = implicitOk;
            activeImplicitFbAlt_ = chosenInAlt;
            activeUrbConfig_ = urbCfg;
            activeSampleRateHz_ = targetRate;
            activeInputEncoding_ = inputEncoding;
            activeInputChannels_ = std::max(1, std::min(inputChannels, 8));
            activeDacFrameBytes_ = static_cast<uint32_t>(activeAlt_.channels) * static_cast<uint32_t>(activeAlt_.subslotSize);
            activeInputFrameBytes_ = static_cast<uint32_t>(activeInputChannels_) * bytesPerInputSample(activeInputEncoding_);

            // Allocate ~250ms ring buffer aligned to power of 2
            size_t targetRingBytes = (static_cast<size_t>(activeSampleRateHz_) * activeDacFrameBytes_) / 4u;
            ringBuffer_.allocate(targetRingBytes);
            packScratch_.reserve(16384);

            streamEpoch_.fetch_add(1, std::memory_order_acq_rel);
            framesSubmitted_.store(0, std::memory_order_release);
            framesCompleted_.store(0, std::memory_order_release);
            framesInFlight_.store(0, std::memory_order_release);
            underrunCount_.store(0, std::memory_order_release);
            urbSubmitted_.store(0, std::memory_order_release);
            urbCompletedOk_.store(0, std::memory_order_release);
            urbFailed_.store(0, std::memory_order_release);
            lastUrbErrno_.store(0, std::memory_order_release);
            fbPacketsOk_.store(0, std::memory_order_release);
            nonZeroPcmFrames_.store(0, std::memory_order_release);
            fadeOutRemainingFrames_.store(0, std::memory_order_release);
            fadeOutTotalFrames_.store(0, std::memory_order_release);
            fadeInRemainingFrames_.store(0, std::memory_order_release);
            fadeInTotalFrames_.store(0, std::memory_order_release);
            asyncFeedbackActive_.store(false, std::memory_order_release);
            flushTargetWritePos_.store(0, std::memory_order_release);
            flushPending_.store(false, std::memory_order_release);
            isPlaying_.store(false, std::memory_order_release);
            streamConfigured_.store(true, std::memory_order_release);
        }

        // Launch real-time ISO worker thread and synchronously wait (<=150ms) for first URB batch verification
        {
            std::lock_guard<std::mutex> slk(startMutex_);
            startReady_ = false;
            initialSubmittedUrbs_ = 0;
            initialSubmitErrno_ = 0;
        }
        stopRequested_.store(false, std::memory_order_release);
        workerRunning_.store(true, std::memory_order_release);
        workerThread_ = std::thread(&UsbIsoEngine::isoWorkerLoop, this);

        int submitted = 0;
        int submitErr = 0;
        {
            std::unique_lock<std::mutex> slk(startMutex_);
            bool signaled = startCv_.wait_for(
                slk,
                std::chrono::milliseconds(150),
                [&]() { return startReady_; }
            );
            if (signaled) {
                submitted = initialSubmittedUrbs_;
                submitErr = initialSubmitErrno_;
            } else {
                submitErr = ETIMEDOUT;
            }
        }

        if (submitted > 0 && !deviceFaulted_.load(std::memory_order_acquire)) {
            configuredOk = true;
            break;
        }

        // First URB submit failed on this AltSetting (e.g. -ENOSPC/-EINVAL xHCI bandwidth reject):
        // tear down worker cleanly and retry next compatible AltSetting instead of silently hanging!
        LOGW(
            "Alt=%u initial ISO URB submit failed (submitted=%d, errno=%d); retrying next compatible AltSetting",
            cand.altSetting,
            submitted,
            submitErr
        );
        lastAttemptErrno = (submitErr != 0) ? submitErr : lastErrorCode_.load(std::memory_order_acquire);
        stopWorkerThreadLocked();
        {
            std::unique_lock<std::shared_mutex> ulock(streamBufferMutex_);
            streamConfigured_.store(false, std::memory_order_release);
            activeImplicitFbEnabled_ = false;
        }
        if (!deviceFaulted_.load(std::memory_order_acquire)) {
            setInterfaceAlt(cand.interfaceNum, 0);
            if (implicitOk) {
                setInterfaceAlt(chosenInAlt.interfaceNum, 0);
            }
        } else {
            break;
        }
    }

    if (!configuredOk) {
        int err = (lastAttemptErrno != 0) ? lastAttemptErrno : lastErrorCode_.load(std::memory_order_acquire);
        res.status = (err != 0) ? -err : -ENOTSUP;
        LOGE("Failed to configure stream %uHz enc=%d ch=%d (status=%d)", sampleRateHz, inputEncoding, inputChannels, res.status);
        return res;
    }

    res.status = 0;
    res.sampleRateHz = activeSampleRateHz_;
    res.dacBitDepth = activeAlt_.bitResolution;
    res.dacSubslotBytes = activeAlt_.subslotSize;
    res.altSetting = activeAlt_.altSetting;
    res.isAsyncFeedback = (activeAlt_.epFeedbackAddress != 0) ||
                          activeImplicitFbEnabled_ ||
                          (activeAlt_.epOutSyncType == kIsoSyncAsync);
    LOGI(
        "Configured stream: %uHz, DAC %u-bit (%uB subslot, %uch, alt=%u, epOut=0x%02x, epFb=0x%02x, implicitFb=%d, urbs=%dx%d)",
        res.sampleRateHz,
        res.dacBitDepth,
        res.dacSubslotBytes,
        activeAlt_.channels,
        res.altSetting,
        activeAlt_.epOutAddress,
        activeAlt_.epFeedbackAddress,
        activeImplicitFbEnabled_ ? 1 : 0,
        activeUrbConfig_.numOutUrbs,
        activeUrbConfig_.packetsPerUrb
    );
    return res;
}

int UsbIsoEngine::startStream() {
    if (deviceFaulted_.load(std::memory_order_acquire)) return -ENODEV;
    if (!streamConfigured_.load(std::memory_order_acquire)) return -EINVAL;
    fadeOutRemainingFrames_.store(0, std::memory_order_release);
    // Gentle 5ms anti-pop fade-in on start/resume
    uint32_t sr = activeSampleRateHz_;
    uint32_t rampFrames = (sr >= 8000u) ? std::max<uint32_t>(1u, (sr * 5u) / 1000u) : 240u;
    fadeInTotalFrames_.store(rampFrames, std::memory_order_relaxed);
    fadeInRemainingFrames_.store(rampFrames, std::memory_order_release);
    {
        std::lock_guard<std::mutex> wlk(pauseWakeMutex_);
        isPlaying_.store(true, std::memory_order_release);
    }
    pauseWakeCv_.notify_all();
    return 0;
}

int UsbIsoEngine::pauseStream() {
    if (isPlaying_.load(std::memory_order_acquire)) {
        uint32_t sr = activeSampleRateHz_;
        uint32_t rampFrames = (sr >= 8000u) ? std::max<uint32_t>(1u, (sr * 5u) / 1000u) : 240u;
        fadeOutTotalFrames_.store(rampFrames, std::memory_order_relaxed);
        fadeOutRemainingFrames_.store(rampFrames, std::memory_order_release);
    }
    isPlaying_.store(false, std::memory_order_release);
    return 0;
}

int UsbIsoEngine::flushStream() {
    isPlaying_.store(false, std::memory_order_release);
    {
        // Serialize with writePcm() so flushTargetWritePos_, framesSubmitted_, and streamEpoch_ advance atomically.
        // Note: isoWorkerLoop() is the sole writer of framesCompleted_ and framesInFlight_ (reset on epoch change),
        // eliminating cross-thread check-then-act races that could strand framesInFlight_ > 0 forever.
        std::shared_lock<std::shared_mutex> slock(streamBufferMutex_);
        std::lock_guard<std::mutex> prodLock(writeProducerMutex_);
        framesSubmitted_.store(0, std::memory_order_release);
        if (streamConfigured_.load(std::memory_order_acquire)) {
            uint64_t targetPos = ringBuffer_.currentWritePosition();
            flushTargetWritePos_.store(targetPos, std::memory_order_release);
            streamEpoch_.fetch_add(1, std::memory_order_acq_rel);
            flushPending_.store(true, std::memory_order_release);
        } else {
            streamEpoch_.fetch_add(1, std::memory_order_acq_rel);
            framesCompleted_.store(0, std::memory_order_release);
            framesInFlight_.store(0, std::memory_order_release);
        }
    }
    pauseWakeCv_.notify_all();

    for (int i = 0; i < 30 && flushPending_.load(std::memory_order_acquire); ++i) {
        if (!workerRunning_.load(std::memory_order_acquire)) {
            std::shared_lock<std::shared_mutex> slock(streamBufferMutex_);
            if (streamConfigured_.load(std::memory_order_acquire)) {
                ringBuffer_.advanceReadTo(flushTargetWritePos_.load(std::memory_order_acquire));
            }
            framesCompleted_.store(0, std::memory_order_release);
            framesInFlight_.store(0, std::memory_order_release);
            flushPending_.store(false, std::memory_order_release);
            break;
        }
        std::this_thread::sleep_for(std::chrono::milliseconds(1));
    }
    return 0;
}

int UsbIsoEngine::stopStream() {
    std::lock_guard<std::mutex> lock(ctrlMutex_);
    stopWorkerThreadLocked();
    bool wasConfigured = false;
    uint8_t prevAsIntf = 0;
    bool prevImplicit = false;
    uint8_t prevInIntf = 0;
    {
        std::unique_lock<std::shared_mutex> ulock(streamBufferMutex_);
        wasConfigured = streamConfigured_.exchange(false, std::memory_order_acq_rel);
        prevAsIntf = activeAlt_.interfaceNum;
        prevImplicit = activeImplicitFbEnabled_;
        prevInIntf = activeImplicitFbAlt_.interfaceNum;
        activeImplicitFbEnabled_ = false;
        ringBuffer_.release();
        std::vector<uint8_t>().swap(packScratch_);
    }
    if (wasConfigured && !deviceFaulted_.load(std::memory_order_acquire)) {
        setInterfaceAlt(prevAsIntf, 0);
        if (prevImplicit) {
            setInterfaceAlt(prevInIntf, 0);
        }
    }
    return 0;
}

int UsbIsoEngine::writePcm(const uint8_t* inputData, size_t inputBytes) {
    if (deviceFaulted_.load(std::memory_order_acquire)) {
        return -ENODEV;
    }
    std::shared_lock<std::shared_mutex> slock(streamBufferMutex_);
    std::lock_guard<std::mutex> prodLock(writeProducerMutex_);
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
    const float swGain = softwareVolumeGain_.load(std::memory_order_relaxed);
    const float envGain = playerEnvelopeGain_.load(std::memory_order_relaxed);
    const double combinedGainD = static_cast<double>(std::max(0.0f, std::min(swGain, 1.0f))) *
                                 static_cast<double>(std::max(0.0f, std::min(envGain, 1.0f)));
    const bool applyGain = (combinedGainD < 0.9999);
    const bool hasSignal = sampleBufferHasNonZeroBytes(inputData, framesToPack * activeInputFrameBytes_);

    // Fast path: 1:1 raw copy when input wire layout matches DAC wire layout identically AND bit-perfect unity gain
    const bool isExactByteMatch =
        !applyGain &&
        (activeInputChannels_ == static_cast<int>(activeAlt_.channels)) &&
        ((activeInputEncoding_ == kEncPcm16 && activeAlt_.subslotSize == 2 && activeAlt_.bitResolution == 16) ||
         (activeInputEncoding_ == kEncPcm24 && activeAlt_.subslotSize == 3 && activeAlt_.bitResolution == 24) ||
         (activeInputEncoding_ == kEncPcm32 && activeAlt_.subslotSize == 4 && activeAlt_.bitResolution == 32));

    if (isExactByteMatch) {
        size_t written = ringBuffer_.write(inputData, outBytes);
        size_t consumedFrames = written / activeDacFrameBytes_;
        framesSubmitted_.fetch_add(consumedFrames, std::memory_order_relaxed);
        if (hasSignal && consumedFrames > 0) {
            nonZeroPcmFrames_.fetch_add(consumedFrames, std::memory_order_relaxed);
        }
        return static_cast<int>(consumedFrames * activeInputFrameBytes_);
    }

    if (packScratch_.size() < outBytes) {
        packScratch_.resize(outBytes);
    }

    const uint32_t inSampleBytes = bytesPerInputSample(activeInputEncoding_);
    const uint8_t dacCh = activeAlt_.channels;
    const uint8_t dacSubslot = activeAlt_.subslotSize;
    const uint8_t dacBits = activeAlt_.bitResolution;
    const bool downmixMultiToStereo = (activeInputChannels_ > 2 && dacCh == 2);

    uint8_t* dst = packScratch_.data();
    const uint8_t* src = inputData;

    for (size_t f = 0; f < framesToPack; ++f) {
        int32_t sL = readInputSampleAsS32(src, activeInputEncoding_, dacBits);
        int32_t sR = (activeInputChannels_ >= 2)
                         ? readInputSampleAsS32(src + inSampleBytes, activeInputEncoding_, dacBits)
                         : sL;
        if (downmixMultiToStereo) {
            // Standard ITU-R BS.775 multi-channel -> stereo folddown preserving center vocals & surrounds
            double accL = static_cast<double>(sL);
            double accR = static_cast<double>(sR);
            constexpr double kCenterMix = 0.70710678;
            constexpr double kSurroundMix = 0.5;
            if (activeInputChannels_ == 4) {
                // Quad layout: FL(0), FR(1), BL(2), BR(3)
                double bl = static_cast<double>(readInputSampleAsS32(src + 2 * inSampleBytes, activeInputEncoding_, dacBits));
                double br = static_cast<double>(readInputSampleAsS32(src + 3 * inSampleBytes, activeInputEncoding_, dacBits));
                accL += bl * kSurroundMix;
                accR += br * kSurroundMix;
            } else {
                if (activeInputChannels_ >= 3) {
                    double c = static_cast<double>(readInputSampleAsS32(src + 2 * inSampleBytes, activeInputEncoding_, dacBits));
                    accL += c * kCenterMix;
                    accR += c * kCenterMix;
                }
                if (activeInputChannels_ >= 6) {
                    // 5.1 layout: FL(0), FR(1), FC(2), LFE(3), SL(4), SR(5)
                    double sl = static_cast<double>(readInputSampleAsS32(src + 4 * inSampleBytes, activeInputEncoding_, dacBits));
                    double sr = static_cast<double>(readInputSampleAsS32(src + 5 * inSampleBytes, activeInputEncoding_, dacBits));
                    accL += sl * kSurroundMix;
                    accR += sr * kSurroundMix;
                    if (activeInputChannels_ >= 8) {
                        double bl = static_cast<double>(readInputSampleAsS32(src + 6 * inSampleBytes, activeInputEncoding_, dacBits));
                        double br = static_cast<double>(readInputSampleAsS32(src + 7 * inSampleBytes, activeInputEncoding_, dacBits));
                        accL += bl * kSurroundMix;
                        accR += br * kSurroundMix;
                    }
                } else if (activeInputChannels_ >= 5) {
                    double sl = static_cast<double>(readInputSampleAsS32(src + 3 * inSampleBytes, activeInputEncoding_, dacBits));
                    double sr = static_cast<double>(readInputSampleAsS32(src + 4 * inSampleBytes, activeInputEncoding_, dacBits));
                    accL += sl * kSurroundMix;
                    accR += sr * kSurroundMix;
                }
            }
            // Headroom scaling (~-3 dB) to prevent clipping when summing coherent channels
            constexpr double kDownmixHeadroom = 0.65;
            sL = clampDoubleToS32(accL * kDownmixHeadroom);
            sR = clampDoubleToS32(accR * kDownmixHeadroom);
        }
        if (applyGain) {
            sL = scaleSampleS32(sL, combinedGainD);
            sR = scaleSampleS32(sR, combinedGainD);
        }
        for (uint8_t c = 0; c < dacCh; ++c) {
            int32_t sample = 0;
            if (c == 0) {
                sample = sL;
            } else if (c == 1) {
                sample = sR;
            } else if (c < activeInputChannels_) {
                sample = readInputSampleAsS32(src + c * inSampleBytes, activeInputEncoding_, dacBits);
                if (applyGain) {
                    sample = scaleSampleS32(sample, combinedGainD);
                }
            }
            writeSampleToDac(dst, sample, dacSubslot);
            dst += dacSubslot;
        }
        src += activeInputFrameBytes_;
    }

    size_t written = ringBuffer_.write(packScratch_.data(), outBytes);
    size_t consumedFrames = written / activeDacFrameBytes_;
    framesSubmitted_.fetch_add(consumedFrames, std::memory_order_relaxed);
    if (hasSignal && consumedFrames > 0) {
        nonZeroPcmFrames_.fetch_add(consumedFrames, std::memory_order_relaxed);
    }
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
    s.urbSubmitted = urbSubmitted_.load(std::memory_order_acquire);
    s.urbCompletedOk = urbCompletedOk_.load(std::memory_order_acquire);
    s.urbFailed = urbFailed_.load(std::memory_order_acquire);
    s.lastUrbErrno = lastUrbErrno_.load(std::memory_order_acquire);
    s.nonZeroPcmFrames = nonZeroPcmFrames_.load(std::memory_order_acquire);
    s.framesInFlight = framesInFlight_.load(std::memory_order_acquire);
    return s;
}

std::string UsbIsoEngine::getDiagnosticsString() const {
    std::lock_guard<std::mutex> lock(ctrlMutex_);
    UsbStreamStats s = getStats();
    char rbBuf[24];
    if (lastVolReadbackOk_) {
        std::snprintf(rbBuf, sizeof(rbBuf), "%d", lastVolReadbackUnit256Db_);
    } else {
        std::snprintf(rbBuf, sizeof(rbBuf), "n/a");
    }
    char out[1024];
    const int n = std::snprintf(
        out,
        sizeof(out),
        "VID:PID=%04X:%04X | UAC%d cfg=%d | Bus=%s | ctlDelay=%dms\n"
        "Clock: src=%d sel=%d(pin %d) writable=%d valid=%d readback=%uHz%s\n"
        "Stream: cfg=%d playing=%d rate=%uHz alt=%d:%d %db/%dB ch=%d epOut=0x%x maxPkt=%u bInt=%d sync=%d\n"
        "Feedback: epFb=0x%x implicit=%d active=%d fbOk=%" PRIu64 "\n"
        "FeatureUnits(%zu): primary=%d mode=%s cur=%d/256dB rb=%s swGain=%.2f envGain=%.2f\n"
        "URB(%ux%u): sub=%" PRIu64 " ok=%" PRIu64 " fail=%" PRIu64 " lastUrbErr=%d underrun=%" PRIu64 "\n"
        "PCM: nonZero=%" PRIu64 " sub=%" PRIu64 " done=%" PRIu64 " inFlight=%" PRIu64 " ringB=%" PRIu64 " fault=%d lastErr=%d",
        vendorId_,
        productId_,
        parsed_.uacVersion,
        static_cast<int>(parsed_.configValue),
        isHighSpeed_ ? "HS" : "FS",
        ctlMsgDelayMs_,
        static_cast<int>(activeAlt_.clockSourceId != 0 ? activeAlt_.clockSourceId : parsed_.clockSourceId),
        static_cast<int>(activeAlt_.clockSourceId != 0 ? activeAlt_.clockSelectorId : parsed_.clockSelectorId),
        static_cast<int>(activeAlt_.clockSourceId != 0 ? activeAlt_.clockSelectorPin : parsed_.clockSelectorPin),
        (activeAlt_.clockSourceId != 0 ? activeAlt_.clockFreqWritable : parsed_.clockFreqWritable) ? 1 : 0,
        clockValidState_,
        clockReadbackHz_,
        configuredViaAltFirst_ ? " [AltFirst]" : "",
        streamConfigured_.load(std::memory_order_acquire) ? 1 : 0,
        isPlaying_.load(std::memory_order_acquire) ? 1 : 0,
        activeSampleRateHz_,
        static_cast<int>(activeAlt_.interfaceNum),
        static_cast<int>(activeAlt_.altSetting),
        static_cast<int>(activeAlt_.bitResolution),
        static_cast<int>(activeAlt_.subslotSize),
        static_cast<int>(activeAlt_.channels),
        static_cast<unsigned int>(activeAlt_.epOutAddress),
        static_cast<unsigned int>(activeAlt_.epOutMaxPacket),
        static_cast<int>(activeAlt_.epOutInterval),
        static_cast<int>(activeAlt_.epOutSyncType),
        static_cast<unsigned int>(activeAlt_.epFeedbackAddress),
        activeImplicitFbEnabled_ ? 1 : 0,
        s.asyncFeedbackActive ? 1 : 0,
        fbPacketsOk_.load(std::memory_order_acquire),
        parsed_.playbackFeatureUnits.size(),
        static_cast<int>(parsed_.featureUnitId),
        caps_.volumeRange.useChannelControl ? "ch1+2" : "master",
        caps_.volumeRange.curUnit256Db,
        rbBuf,
        static_cast<double>(softwareVolumeGain_.load(std::memory_order_relaxed)),
        static_cast<double>(playerEnvelopeGain_.load(std::memory_order_relaxed)),
        static_cast<unsigned int>(activeUrbConfig_.numOutUrbs),
        static_cast<unsigned int>(activeUrbConfig_.packetsPerUrb),
        s.urbSubmitted,
        s.urbCompletedOk,
        s.urbFailed,
        s.lastUrbErrno,
        s.underrunCount,
        s.nonZeroPcmFrames,
        s.framesSubmitted,
        s.framesCompleted,
        s.framesInFlight,
        s.ringBufferedBytes,
        s.deviceFaulted ? 1 : 0,
        s.lastErrorCode
    );
    if (n <= 0) return std::string();
    const size_t len = static_cast<size_t>(n) < sizeof(out) ? static_cast<size_t>(n) : (sizeof(out) - 1);
    return std::string(out, len);
}

int UsbIsoEngine::setHardwareVolume(int32_t unit256Db) {
    std::lock_guard<std::mutex> lock(ctrlMutex_);
    return applyPrimaryFeatureUnitVolumeLocked(unit256Db);
}

int UsbIsoEngine::setHardwareMute(bool muted) {
    std::lock_guard<std::mutex> lock(ctrlMutex_);
    return applyPrimaryFeatureUnitMuteLocked(muted);
}

void UsbIsoEngine::setSoftwareGain(float linearGain) {
    float safe = std::isfinite(linearGain) ? std::max(0.0f, std::min(linearGain, 1.0f)) : 1.0f;
    softwareVolumeGain_.store(safe, std::memory_order_release);
}

void UsbIsoEngine::setPlayerVolume(float linearGain) {
    float safe = std::isfinite(linearGain) ? std::max(0.0f, std::min(linearGain, 1.0f)) : 1.0f;
    playerEnvelopeGain_.store(safe, std::memory_order_release);
}

void UsbIsoEngine::stopWorkerThreadLocked() {
    {
        std::lock_guard<std::mutex> wlk(pauseWakeMutex_);
        stopRequested_.store(true, std::memory_order_release);
        isPlaying_.store(false, std::memory_order_release);
    }
    pauseWakeCv_.notify_all();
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
        activeImplicitFbEnabled_ = false;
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

    const uint32_t intervalsPerSec = std::max<uint32_t>(
        computeIntervalsPerSec(activeAlt_.epOutInterval, isHighSpeed_), 1u
    );
    // Rounded Q16.16 nominal rate for async feedback validation
    const uint32_t nominalFp = static_cast<uint32_t>(
        ((static_cast<uint64_t>(activeSampleRateHz_) << 16) + (intervalsPerSec / 2u)) / intervalsPerSec
    );
    const uint32_t minFp = static_cast<uint32_t>((static_cast<uint64_t>(nominalFp) * 98u) / 100u);
    const uint32_t maxFp = static_cast<uint32_t>((static_cast<uint64_t>(nominalFp) * 102u) / 100u);
    uint32_t currentFp = nominalFp;
    uint32_t fracAccum = 0;
    // Exact 0-ppm Bresenham divider used when no async feedback has locked yet
    bool feedbackLocked = false;
    uint32_t bresenhamRem = 0;
    const uint32_t bresenhamBase = activeSampleRateHz_ / intervalsPerSec;
    const uint32_t bresenhamStep = activeSampleRateHz_ % intervalsPerSec;

    const int numOutUrbs = std::max(4, activeUrbConfig_.numOutUrbs);
    const int packetsPerUrb = std::max(2, activeUrbConfig_.packetsPerUrb);

    const uint32_t maxPktBytes = std::max<uint32_t>(activeAlt_.epOutMaxPacket, activeDacFrameBytes_);
    const uint32_t maxFramesPerPkt = std::max<uint32_t>(1u, maxPktBytes / activeDacFrameBytes_);
    const uint32_t outUrbBufBytes = static_cast<uint32_t>(packetsPerUrb) * maxPktBytes;

    // Pre-allocate OUT URB pool (0 malloc inside hot loop)
    std::vector<IsoUrbSlot> outSlots(static_cast<size_t>(numOutUrbs));
    for (int i = 0; i < numOutUrbs; ++i) {
        outSlots[static_cast<size_t>(i)].urb = allocIsoUrb(packetsPerUrb);
        outSlots[static_cast<size_t>(i)].dataBuf = static_cast<uint8_t*>(std::calloc(1, outUrbBufBytes));
        outSlots[static_cast<size_t>(i)].bufCapacity = outUrbBufBytes;
        outSlots[static_cast<size_t>(i)].isFeedback = false;
        if (!outSlots[static_cast<size_t>(i)].urb || !outSlots[static_cast<size_t>(i)].dataBuf) {
            deviceFaulted_.store(true, std::memory_order_release);
            lastErrorCode_.store(ENOMEM, std::memory_order_release);
        }
    }

    // Optional Explicit or Implicit IN Feedback URB pool
    const bool useExplicitFb = (activeAlt_.epFeedbackAddress != 0) &&
                               (activeAlt_.epFeedbackMaxPacket >= 3) &&
                               (activeAlt_.epFeedbackMaxPacket <= 8);
    const bool useImplicitFb = !useExplicitFb &&
                               activeImplicitFbEnabled_ &&
                               (activeImplicitFbAlt_.epInAddress != 0) &&
                               (activeImplicitFbAlt_.epInMaxPacket > 8);
    const uint32_t implicitInFrameBytes = useImplicitFb
        ? std::max<uint32_t>(1u, static_cast<uint32_t>(activeImplicitFbAlt_.channels) * activeImplicitFbAlt_.subslotSize)
        : 1u;
    // Coalesce high-frequency explicit/implicit feedback packets to ~4ms URB cadence (<=250 IRQ/s)
    // to eliminate 1000-2000 IRQ/s wakeups on mobile CPUs while keeping >=16ms in-flight depth.
    const uint32_t fbIntervalsPerSec = useExplicitFb
        ? std::max<uint32_t>(computeIntervalsPerSec(activeAlt_.epFeedbackInterval, isHighSpeed_), 1u)
        : (useImplicitFb
            ? std::max<uint32_t>(computeIntervalsPerSec(activeImplicitFbAlt_.epInInterval, isHighSpeed_), 1u)
            : 1000u);
    const int explicitFbPacketsPerUrb = useExplicitFb
        ? std::max(1, std::min(32, static_cast<int>(fbIntervalsPerSec / 250u)))
        : 1;
    const int implicitPacketsPerUrb = useImplicitFb
        ? std::max(4, std::min(32, static_cast<int>(fbIntervalsPerSec / 250u)))
        : 4;
    const int numImplicitFbUrbs = useImplicitFb ? 4 : kNumFbUrbs;

    std::vector<IsoUrbSlot> fbSlots;
    if (useExplicitFb) {
        fbSlots.resize(kNumFbUrbs);
        const size_t fbBufBytes = static_cast<size_t>(explicitFbPacketsPerUrb) * activeAlt_.epFeedbackMaxPacket;
        for (int i = 0; i < kNumFbUrbs; ++i) {
            fbSlots[static_cast<size_t>(i)].urb = allocIsoUrb(explicitFbPacketsPerUrb);
            fbSlots[static_cast<size_t>(i)].dataBuf = static_cast<uint8_t*>(std::calloc(1, fbBufBytes));
            fbSlots[static_cast<size_t>(i)].bufCapacity = fbBufBytes;
            fbSlots[static_cast<size_t>(i)].isFeedback = true;
            fbSlots[static_cast<size_t>(i)].isImplicitFeedback = false;
        }
    } else if (useImplicitFb) {
        fbSlots.resize(static_cast<size_t>(numImplicitFbUrbs));
        const size_t inBufBytes = static_cast<size_t>(implicitPacketsPerUrb) * activeImplicitFbAlt_.epInMaxPacket;
        for (int i = 0; i < numImplicitFbUrbs; ++i) {
            fbSlots[static_cast<size_t>(i)].urb = allocIsoUrb(implicitPacketsPerUrb);
            fbSlots[static_cast<size_t>(i)].dataBuf = static_cast<uint8_t*>(std::calloc(1, inBufBytes));
            fbSlots[static_cast<size_t>(i)].bufCapacity = inBufBytes;
            fbSlots[static_cast<size_t>(i)].isFeedback = true;
            fbSlots[static_cast<size_t>(i)].isImplicitFeedback = true;
        }
    }

    int inFlightOutCount = 0;
    int firstSubmitErr = 0;
    // Sole-writer thread-local stream counters (eliminates flushStream/worker framesInFlight_ race)
    uint64_t localEpoch = streamEpoch_.load(std::memory_order_acquire);
    uint64_t localInFlightFrames = 0;
    uint64_t localCompletedFrames = 0;
    bool fbEndpointCircuitBroken = false;
    int consecutiveFbErrors = 0;

    auto findSlotByUrb = [&](usbdevfs_urb* ptr) -> IsoUrbSlot* {
        if (!ptr) return nullptr;
        for (auto& s : outSlots) {
            if (s.urb == ptr) return &s;
        }
        for (auto& s : fbSlots) {
            if (s.urb == ptr) return &s;
        }
        return nullptr;
    };

    auto applySampleGainInPlace = [&](uint8_t* framePtr, double g) {
        for (uint8_t c = 0; c < activeAlt_.channels; ++c) {
            uint8_t* sp = framePtr + c * activeAlt_.subslotSize;
            if (activeAlt_.subslotSize == 4) {
                int32_t v = static_cast<int32_t>(readLe32(sp));
                writeLe32(sp, static_cast<uint32_t>(scaleSampleS32(v, g)));
            } else if (activeAlt_.subslotSize == 3) {
                // Unsigned bit assembly + explicit sign extension avoids C++17 signed left-shift UB
                uint32_t u24 = static_cast<uint32_t>(sp[0]) |
                               (static_cast<uint32_t>(sp[1]) << 8) |
                               (static_cast<uint32_t>(sp[2]) << 16);
                if (u24 & 0x800000u) u24 |= 0xFF000000u;
                int32_t v = static_cast<int32_t>(u24);
                int64_t q = std::llround(static_cast<double>(v) * g);
                if (q < -8388608) q = -8388608;
                if (q > 8388607) q = 8388607;
                writeLe24(sp, static_cast<uint32_t>(static_cast<int32_t>(q)));
            } else {
                int16_t v = readLe16Signed(sp);
                int64_t q = std::llround(static_cast<double>(v) * g);
                if (q < -32768) q = -32768;
                if (q > 32767) q = 32767;
                writeLe16(sp, static_cast<uint16_t>(static_cast<int16_t>(q)));
            }
        }
    };

    auto consumePendingFlush = [&]() {
        uint64_t latestEpoch = streamEpoch_.load(std::memory_order_acquire);
        bool didFlush = flushPending_.exchange(false, std::memory_order_acq_rel);
        if (didFlush) {
            ringBuffer_.advanceReadTo(flushTargetWritePos_.load(std::memory_order_acquire));
            latestEpoch = streamEpoch_.load(std::memory_order_acquire);
        }
        if (didFlush || latestEpoch != localEpoch) {
            localEpoch = latestEpoch;
            localInFlightFrames = 0;
            localCompletedFrames = 0;
            framesInFlight_.store(0, std::memory_order_release);
            framesCompleted_.store(0, std::memory_order_release);
        }
    };

    auto submitOutSlot = [&](IsoUrbSlot& slot) -> bool {
        if (!slot.urb || !slot.dataBuf) return false;
        consumePendingFlush();

        usbdevfs_urb* u = slot.urb;
        std::memset(u, 0, sizeof(usbdevfs_urb));
        u->type = USBDEVFS_URB_TYPE_ISO;
        u->endpoint = activeAlt_.epOutAddress;
        u->flags = USBDEVFS_URB_ISO_ASAP;
        u->buffer = slot.dataBuf;
        u->number_of_packets = packetsPerUrb;
        u->usercontext = nullptr;

        const bool playing = isPlaying_.load(std::memory_order_acquire);
        const uint64_t curEpoch = localEpoch;
        uint32_t totalBytes = 0;
        uint32_t realAudioFrames = 0;

        for (int p = 0; p < packetsPerUrb; ++p) {
            uint32_t frames = 0;
            if (feedbackLocked) {
                fracAccum += currentFp;
                frames = fracAccum >> 16;
                fracAccum &= 0xFFFFu;
            } else {
                frames = bresenhamBase;
                bresenhamRem += bresenhamStep;
                if (bresenhamRem >= intervalsPerSec) {
                    bresenhamRem -= intervalsPerSec;
                    ++frames;
                }
            }
            if (frames > maxFramesPerPkt) frames = maxFramesPerPkt;
            uint32_t pktBytes = frames * activeDacFrameBytes_;

            uint8_t* pktDst = slot.dataBuf + totalBytes;
            uint32_t fadeOutRem = fadeOutRemainingFrames_.load(std::memory_order_acquire);
            if (playing || fadeOutRem > 0) {
                size_t got = ringBuffer_.read(pktDst, pktBytes);
                if (got < pktBytes) {
                    std::memset(pktDst + got, 0, pktBytes - got);
                    if (playing && framesSubmitted_.load(std::memory_order_relaxed) > localCompletedFrames) {
                        underrunCount_.fetch_add(1, std::memory_order_relaxed);
                    }
                }
                uint32_t gotFrames = static_cast<uint32_t>(got / activeDacFrameBytes_);
                if (playing) {
                    realAudioFrames += gotFrames;
                }

                // Smooth 5-15ms anti-pop fade-out on pause or stream teardown
                if (fadeOutRem > 0 && gotFrames > 0) {
                    uint32_t fadeTot = std::max<uint32_t>(1u, fadeOutTotalFrames_.load(std::memory_order_relaxed));
                    for (uint32_t f = 0; f < gotFrames; ++f) {
                        double g = (fadeOutRem > 0) ? (static_cast<double>(fadeOutRem) / static_cast<double>(fadeTot)) : 0.0;
                        if (fadeOutRem > 0) --fadeOutRem;
                        applySampleGainInPlace(pktDst + f * activeDacFrameBytes_, g);
                    }
                    fadeOutRemainingFrames_.store(fadeOutRem, std::memory_order_release);
                } else if (fadeOutRem > 0 && gotFrames == 0) {
                    fadeOutRemainingFrames_.store(0, std::memory_order_release);
                } else if (playing && gotFrames > 0) {
                    // Smooth 5ms anti-pop fade-in on start/resume
                    uint32_t fadeInRem = fadeInRemainingFrames_.load(std::memory_order_acquire);
                    if (fadeInRem > 0) {
                        uint32_t fadeInTot = std::max<uint32_t>(1u, fadeInTotalFrames_.load(std::memory_order_relaxed));
                        for (uint32_t f = 0; f < gotFrames && fadeInRem > 0; ++f) {
                            double g = 1.0 - (static_cast<double>(fadeInRem) / static_cast<double>(fadeInTot));
                            --fadeInRem;
                            applySampleGainInPlace(pktDst + f * activeDacFrameBytes_, g);
                        }
                        fadeInRemainingFrames_.store(fadeInRem, std::memory_order_release);
                    }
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
        slot.epoch = curEpoch;

        int ret = ioctl(fd_, USBDEVFS_SUBMITURB, u);
        if (ret < 0) {
            int err = errno;
            if (firstSubmitErr == 0) firstSubmitErr = err;
            lastErrorCode_.store(err, std::memory_order_release);
            lastUrbErrno_.store(err, std::memory_order_release);
            urbFailed_.fetch_add(1, std::memory_order_relaxed);
            if (isFatalIsoSubmitErrno(err)) {
                deviceFaulted_.store(true, std::memory_order_release);
            }
            return false;
        }
        slot.inFlight = true;
        ++inFlightOutCount;
        if (realAudioFrames > 0) {
            localInFlightFrames += realAudioFrames;
            framesInFlight_.store(localInFlightFrames, std::memory_order_release);
        }
        urbSubmitted_.fetch_add(1, std::memory_order_relaxed);
        return true;
    };

    auto submitFbSlot = [&](IsoUrbSlot& slot) -> bool {
        if (fbEndpointCircuitBroken || !slot.urb || !slot.dataBuf) return false;
        usbdevfs_urb* u = slot.urb;
        std::memset(u, 0, sizeof(usbdevfs_urb));
        u->type = USBDEVFS_URB_TYPE_ISO;
        u->flags = USBDEVFS_URB_ISO_ASAP;
        u->buffer = slot.dataBuf;
        u->usercontext = nullptr;

        if (!slot.isImplicitFeedback) {
            u->endpoint = activeAlt_.epFeedbackAddress;
            u->buffer_length = static_cast<int>(slot.bufCapacity);
            u->number_of_packets = explicitFbPacketsPerUrb;
            for (int p = 0; p < explicitFbPacketsPerUrb; ++p) {
                u->iso_frame_desc[p].length = activeAlt_.epFeedbackMaxPacket;
                u->iso_frame_desc[p].actual_length = 0;
                u->iso_frame_desc[p].status = 0;
            }
        } else {
            u->endpoint = activeImplicitFbAlt_.epInAddress;
            u->buffer_length = static_cast<int>(slot.bufCapacity);
            u->number_of_packets = implicitPacketsPerUrb;
            for (int p = 0; p < implicitPacketsPerUrb; ++p) {
                u->iso_frame_desc[p].length = activeImplicitFbAlt_.epInMaxPacket;
                u->iso_frame_desc[p].actual_length = 0;
                u->iso_frame_desc[p].status = 0;
            }
        }

        int ret = ioctl(fd_, USBDEVFS_SUBMITURB, u);
        if (ret < 0) {
            return false;
        }
        slot.inFlight = true;
        return true;
    };

    auto parseFeedbackAndUpdateRate = [&](const IsoUrbSlot& slot) {
        if (!slot.urb || !slot.dataBuf) return;

        if (slot.isImplicitFeedback) {
            uint64_t totalFrames = 0;
            uint32_t validPkts = 0;
            for (int p = 0; p < slot.urb->number_of_packets; ++p) {
                const auto& d = slot.urb->iso_frame_desc[p];
                if (d.status == 0 && d.actual_length >= implicitInFrameBytes) {
                    totalFrames += d.actual_length / implicitInFrameBytes;
                    ++validPkts;
                }
            }
            if (validPkts == 0) return;
            uint32_t inIntervals = computeIntervalsPerSec(activeImplicitFbAlt_.epInInterval, isHighSpeed_);
            // Convert IN frames/inInterval -> OUT 16.16 frames/outInterval
            uint64_t candidateFp64 = ((totalFrames << 16) * inIntervals) /
                                     (static_cast<uint64_t>(validPkts) * intervalsPerSec);
            if (candidateFp64 >= minFp && candidateFp64 <= maxFp) {
                currentFp = static_cast<uint32_t>((static_cast<uint64_t>(currentFp) * 7u + candidateFp64) / 8u);
                feedbackLocked = true;
                asyncFeedbackActive_.store(true, std::memory_order_release);
                fbPacketsOk_.fetch_add(1, std::memory_order_relaxed);
            }
            return;
        }

        const uint32_t intervalMul = 1u << std::min<uint32_t>(
            (activeAlt_.epOutInterval > 0 ? activeAlt_.epOutInterval - 1u : 0u), 6u
        );
        const uint32_t pktStride = activeAlt_.epFeedbackMaxPacket;
        for (int p = 0; p < slot.urb->number_of_packets; ++p) {
            const auto& desc = slot.urb->iso_frame_desc[p];
            if (desc.status != 0 || desc.actual_length < 3) continue;
            const uint8_t* pktPtr = slot.dataBuf + static_cast<size_t>(p) * pktStride;
            uint32_t candidateFp = 0;

            if (isHighSpeed_ && desc.actual_length >= 4) {
                uint32_t raw1616 = readLe32(pktPtr);
                // 1. Standard USB 2.0 5.12.4.2 HS 16.16 (samples per 125us microframe) * intervalMul
                uint64_t perInterval = static_cast<uint64_t>(raw1616) * intervalMul;
                // 2. Some non-compliant HS bridges report samples per 1ms frame in 16.16 (8x microframe)
                uint64_t fromPerMsFrame = (static_cast<uint64_t>(raw1616) * intervalMul) >> 3;
                if (perInterval >= minFp && perInterval <= maxFp) {
                    candidateFp = static_cast<uint32_t>(perInterval);
                } else if (raw1616 >= minFp && raw1616 <= maxFp) {
                    candidateFp = raw1616;
                } else if (fromPerMsFrame >= minFp && fromPerMsFrame <= maxFp) {
                    candidateFp = static_cast<uint32_t>(fromPerMsFrame);
                }
            } else {
                // 3-byte 10.14 format (samples per 1ms frame) -> Q16.16 scaled to OUT endpoint interval
                uint32_t raw1014 = readLe24(pktPtr);
                uint64_t as1616PerMs = static_cast<uint64_t>(raw1014) << 2;
                uint64_t scaled = isHighSpeed_
                    ? ((as1616PerMs * intervalMul) >> 3)
                    : (as1616PerMs * intervalMul);
                if (scaled >= minFp && scaled <= maxFp) {
                    candidateFp = static_cast<uint32_t>(scaled);
                } else if (as1616PerMs >= minFp && as1616PerMs <= maxFp) {
                    candidateFp = static_cast<uint32_t>(as1616PerMs);
                }
            }

            if (candidateFp >= minFp && candidateFp <= maxFp) {
                currentFp = static_cast<uint32_t>((static_cast<uint64_t>(currentFp) * 7u + candidateFp) / 8u);
                feedbackLocked = true;
                asyncFeedbackActive_.store(true, std::memory_order_release);
                fbPacketsOk_.fetch_add(1, std::memory_order_relaxed);
            }
        }
    };

    // Prime initial URB pipeline
    if (!deviceFaulted_.load(std::memory_order_acquire)) {
        for (auto& slot : outSlots) {
            if (!submitOutSlot(slot)) break;
        }
        if (inFlightOutCount > 0) {
            for (auto& fb : fbSlots) {
                submitFbSlot(fb);
            }
        }
    }

    // Signal configureStream() synchronously with actual initial URB submission count
    {
        std::lock_guard<std::mutex> slk(startMutex_);
        initialSubmittedUrbs_ = inFlightOutCount;
        initialSubmitErrno_ = firstSubmitErr;
        startReady_ = true;
    }
    startCv_.notify_all();

    auto discardAndReapAll = [&](int timeoutMs) -> bool {
        auto discardPool = [&](std::vector<IsoUrbSlot>& pool) {
            for (auto& slot : pool) {
                if (slot.inFlight && slot.urb && fd_ >= 0) {
                    ioctl(fd_, USBDEVFS_DISCARDURB, slot.urb);
                }
            }
        };
        discardPool(outSlots);
        discardPool(fbSlots);

        auto hasInFlight = [&]() -> bool {
            for (const auto& s : outSlots) if (s.inFlight) return true;
            for (const auto& s : fbSlots) if (s.inFlight) return true;
            return false;
        };

        if (fd_ >= 0) {
            const auto deadline = std::chrono::steady_clock::now() + std::chrono::milliseconds(timeoutMs);
            while (hasInFlight() && std::chrono::steady_clock::now() < deadline) {
                usbdevfs_urb* reaped = nullptr;
                int r = ioctl(fd_, USBDEVFS_REAPURBNDELAY, &reaped);
                if (r == 0 && reaped) {
                    IsoUrbSlot* matched = findSlotByUrb(reaped);
                    if (matched) {
                        if (matched->inFlight && !matched->isFeedback && inFlightOutCount > 0) {
                            --inFlightOutCount;
                        }
                        matched->inFlight = false;
                    }
                    continue;
                }
                if (r < 0) {
                    int err = errno;
                    if (isDisconnectUsbErrno(err)) {
                        break;
                    }
                    if (err != EAGAIN && err != EINTR) {
                        break;
                    }
                }
                pollfd wpfd{};
                wpfd.fd = fd_;
                wpfd.events = POLLOUT;
                poll(&wpfd, 1, 20);
            }
        }
        return !hasInFlight();
    };

    int consecutiveSubmitErrors = 0;
    int consecutiveAllFailedUrbs = 0;
    int consecutivePollTimeouts = 0;
    bool pausedTimerActive = false;
    auto pausedSince = std::chrono::steady_clock::now();

    while (!stopRequested_.load(std::memory_order_acquire) &&
           !deviceFaulted_.load(std::memory_order_acquire)) {
        // Low-power pause idle park: after 3s of continuous paused silence, stop ISO URBs and park thread
        // on pauseWakeCv_ (0 IRQ/s, 0 CPU wakeups) instead of firing 250-2000 zero-packet IRQs/sec indefinitely.
        if (!isPlaying_.load(std::memory_order_acquire) &&
            fadeOutRemainingFrames_.load(std::memory_order_acquire) == 0 &&
            localInFlightFrames == 0) {
            if (!pausedTimerActive) {
                pausedTimerActive = true;
                pausedSince = std::chrono::steady_clock::now();
            } else if (std::chrono::steady_clock::now() - pausedSince >= std::chrono::seconds(3)) {
                bool allReaped = discardAndReapAll(250);
                if (!allReaped) {
                    lastErrorCode_.store(ETIMEDOUT, std::memory_order_release);
                    deviceFaulted_.store(true, std::memory_order_release);
                    break;
                }
                inFlightOutCount = 0;
                consecutivePollTimeouts = 0;
                // Wait quietly until startStream(), flushStream(), or stopRequested_ wakes us
                {
                    std::unique_lock<std::mutex> wlk(pauseWakeMutex_);
                    pauseWakeCv_.wait(wlk, [&]() {
                        return stopRequested_.load(std::memory_order_acquire) ||
                               deviceFaulted_.load(std::memory_order_acquire) ||
                               isPlaying_.load(std::memory_order_acquire) ||
                               flushPending_.load(std::memory_order_acquire);
                    });
                }
                consumePendingFlush();
                if (stopRequested_.load(std::memory_order_acquire) ||
                    deviceFaulted_.load(std::memory_order_acquire)) {
                    break;
                }
                if (!isPlaying_.load(std::memory_order_acquire)) {
                    // Woken only for flush while paused: stay parked without restarting ISO URBs
                    continue;
                }
                pausedTimerActive = false;
                // Re-prime ISO pipeline immediately upon playback resume
                for (auto& slot : outSlots) {
                    if (!submitOutSlot(slot)) break;
                }
                if (inFlightOutCount > 0 && !fbEndpointCircuitBroken) {
                    for (auto& fb : fbSlots) {
                        submitFbSlot(fb);
                    }
                }
                continue;
            }
        } else {
            pausedTimerActive = false;
        }

        // Hard guard against silent zero-in-flight hang
        if (inFlightOutCount <= 0) {
            if (lastErrorCode_.load(std::memory_order_acquire) == 0) {
                lastErrorCode_.store(EIO, std::memory_order_release);
            }
            deviceFaulted_.store(true, std::memory_order_release);
            break;
        }

        consumePendingFlush();

        pollfd pfd{};
        pfd.fd = fd_;
        pfd.events = POLLOUT;
        pfd.revents = 0;

        int pr = poll(&pfd, 1, 15);
        if (pr < 0) {
            if (errno == EINTR) continue;
            if (isDisconnectUsbErrno(errno)) {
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
            consumePendingFlush();
            ++consecutivePollTimeouts;
            // Watchdog: >1.5s (100 * 15ms) with zero completed URBs indicates stalled xHCI/DAC endpoint
            if (consecutivePollTimeouts >= 100) {
                LOGE("ISO poll watchdog timeout (>1.5s without URB completion); faulting stream for safe fallback");
                lastErrorCode_.store(ETIMEDOUT, std::memory_order_release);
                deviceFaulted_.store(true, std::memory_order_release);
                break;
            }
            continue;
        }
        consecutivePollTimeouts = 0;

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
                if (isDisconnectUsbErrno(err)) {
                    deviceFaulted_.store(true, std::memory_order_release);
                }
                break;
            }
            if (!reaped) break;

            // Match reaped pointer strictly against current pool (never dereference stale usercontext pointers)
            IsoUrbSlot* slot = findSlotByUrb(reaped);
            if (!slot) continue;
            if (slot->inFlight && !slot->isFeedback) {
                --inFlightOutCount;
            }
            slot->inFlight = false;

            consumePendingFlush();
            const bool sameEpoch = (slot->epoch == localEpoch);
            if (!slot->isFeedback && slot->audioFrames > 0 && sameEpoch) {
                localInFlightFrames = (localInFlightFrames > slot->audioFrames)
                    ? (localInFlightFrames - slot->audioFrames)
                    : 0u;
                framesInFlight_.store(localInFlightFrames, std::memory_order_release);
            }

            if (reaped->status == -ENODEV || reaped->status == -ESHUTDOWN || reaped->status == -ENOENT) {
                if (!stopRequested_.load(std::memory_order_acquire)) {
                    lastErrorCode_.store(-reaped->status, std::memory_order_release);
                    lastUrbErrno_.store(-reaped->status, std::memory_order_release);
                    deviceFaulted_.store(true, std::memory_order_release);
                }
                break;
            }

            if (slot->isFeedback) {
                bool fbAnyOk = false;
                for (int p = 0; p < reaped->number_of_packets; ++p) {
                    if (reaped->iso_frame_desc[p].status == 0 && reaped->iso_frame_desc[p].actual_length >= 3) {
                        fbAnyOk = true;
                        break;
                    }
                }
                if (fbAnyOk) {
                    consecutiveFbErrors = 0;
                    parseFeedbackAndUpdateRate(*slot);
                } else {
                    ++consecutiveFbErrors;
                    if (consecutiveFbErrors >= 64) {
                        // Circuit-break broken feedback endpoint and gracefully fall back to 0-ppm Bresenham clocking
                        fbEndpointCircuitBroken = true;
                        feedbackLocked = false;
                        asyncFeedbackActive_.store(false, std::memory_order_release);
                        LOGW("Feedback ISO endpoint failed 64 consecutive URBs; falling back to 0-ppm Bresenham clock");
                    }
                }
                if (!fbEndpointCircuitBroken &&
                    !stopRequested_.load(std::memory_order_acquire) &&
                    !deviceFaulted_.load(std::memory_order_acquire)) {
                    submitFbSlot(*slot);
                }
            } else {
                // Inspect per-packet ISO completion status for real error visibility
                int pktOk = 0;
                int pktErr = 0;
                int pktLastErr = 0;
                for (int p = 0; p < reaped->number_of_packets; ++p) {
                    int pst = reaped->iso_frame_desc[p].status;
                    if (pst == 0) {
                        ++pktOk;
                    } else {
                        ++pktErr;
                        pktLastErr = (pst < 0) ? -pst : pst;
                    }
                }
                if (reaped->status < 0 && pktLastErr == 0) {
                    pktLastErr = -reaped->status;
                }
                if (pktOk > 0 || (pktErr == 0 && reaped->status == 0)) {
                    consecutiveAllFailedUrbs = 0;
                    urbCompletedOk_.fetch_add(1, std::memory_order_relaxed);
                    if (slot->audioFrames > 0 && sameEpoch) {
                        localCompletedFrames += slot->audioFrames;
                        framesCompleted_.store(localCompletedFrames, std::memory_order_release);
                    }
                } else if (pktErr > 0 || reaped->status < 0) {
                    urbFailed_.fetch_add(1, std::memory_order_relaxed);
                    lastUrbErrno_.store(pktLastErr, std::memory_order_release);
                    ++consecutiveAllFailedUrbs;
                    if (consecutiveAllFailedUrbs >= 32) {
                        LOGE("32 consecutive ISO OUT URBs failed 100%% (lastUrbErr=%d); faulting stream for safe fallback", pktLastErr);
                        lastErrorCode_.store(pktLastErr != 0 ? pktLastErr : EIO, std::memory_order_release);
                        deviceFaulted_.store(true, std::memory_order_release);
                        break;
                    }
                }

                if (!stopRequested_.load(std::memory_order_acquire) &&
                    !deviceFaulted_.load(std::memory_order_acquire)) {
                    if (!submitOutSlot(*slot)) {
                        ++consecutiveSubmitErrors;
                        if (consecutiveSubmitErrors >= 8 || inFlightOutCount <= 0) {
                            deviceFaulted_.store(true, std::memory_order_release);
                            break;
                        }
                    } else {
                        consecutiveSubmitErrors = 0;
                    }
                }
            }
        }
    }

    // Abort and reap ALL remaining in-flight URBs via poll() (up to 300ms) before freeing buffers
    // so the kernel never writes completion status or DMA data into freed user-space memory (zero UAF).
    const bool allCleanlyReaped = discardAndReapAll(300);
    if (!allCleanlyReaped) {
        // Never reuse fd_ with leaked in-flight URBs; fault session so conn.close() destroys all kernel async URBs safely
        deviceFaulted_.store(true, std::memory_order_release);
        if (lastErrorCode_.load(std::memory_order_acquire) == 0) {
            lastErrorCode_.store(EBUSY, std::memory_order_release);
        }
    }

    // Strictly free ONLY reaped (!s.inFlight) slots (or physically disconnected fd where kernel already dropped URBs)
    const bool fdDisconnected = isDisconnectUsbErrno(lastErrorCode_.load(std::memory_order_acquire));
    for (auto& s : outSlots) {
        if (!s.inFlight || fdDisconnected) {
            std::free(s.urb);
            std::free(s.dataBuf);
        }
    }
    for (auto& s : fbSlots) {
        if (!s.inFlight || fdDisconnected) {
            std::free(s.urb);
            std::free(s.dataBuf);
        }
    }

    framesInFlight_.store(0, std::memory_order_release);
    workerRunning_.store(false, std::memory_order_release);
}

} // namespace breeze::usbdac
