#ifndef BREEZE_USBDAC_UAC_DESCRIPTOR_PARSER_H
#define BREEZE_USBDAC_UAC_DESCRIPTOR_PARSER_H

#include <cstddef>
#include <cstdint>
#include <vector>

namespace breeze::usbdac {

// Audio input encodings matching Kotlin UsbDacNativeBridge
constexpr int kEncPcm16 = 1;
constexpr int kEncPcm24 = 2;
constexpr int kEncPcm32 = 3;
constexpr int kEncPcmFloat = 4;

// USB synchronization attribute types ((bmAttributes >> 2) & 0x03)
constexpr uint8_t kIsoSyncNone = 0;
constexpr uint8_t kIsoSyncAsync = 1;
constexpr uint8_t kIsoSyncAdaptive = 2;
constexpr uint8_t kIsoSyncSync = 3;

struct UacAltSetting {
    uint8_t interfaceNum = 0;
    uint8_t altSetting = 0;
    uint8_t channels = 0;
    uint8_t subslotSize = 0;     // 2, 3, or 4 bytes per sample
    uint8_t bitResolution = 0;   // 16, 24, or 32 effective bits
    uint8_t terminalLink = 0;
    uint8_t epOutAddress = 0;
    uint16_t epOutMaxPacket = 0; // Effective bytes per (micro)frame interval
    uint8_t epOutInterval = 1;   // bInterval (1..16)
    uint8_t epOutSyncType = 0;
    uint8_t epFeedbackAddress = 0;
    uint16_t epFeedbackMaxPacket = 0;
    uint8_t epFeedbackInterval = 1;
    bool uac1HasSamFreqCtrl = false;
    std::vector<uint32_t> uac1SampleRates;
};

struct UacParsedDevice {
    int uacVersion = 0; // 2 = UAC2, 1 = UAC1, 0 = unsupported
    uint8_t configValue = 1;
    uint8_t acInterface = 0;
    uint8_t clockSourceId = 0;
    uint8_t clockSelectorId = 0;
    uint8_t clockSelectorPin = 1;
    bool clockFreqWritable = false;
    uint8_t featureUnitId = 0;
    bool hasMasterVolume = false;
    bool hasChannelVolume = false;
    bool hasMasterMute = false;
    bool hasChannelMute = false;
    bool descriptorIndicatesHighSpeed = false;
    std::vector<UacAltSetting> outAltSettings;

    bool isValid() const {
        return (uacVersion == 1 || uacVersion == 2) && !outAltSettings.empty();
    }
};

/**
 * Stateless USB Audio Class 1.0 / 2.0 raw descriptor parser.
 * Accepts raw descriptors buffer from Android UsbDeviceConnection.getRawDescriptors().
 */
UacParsedDevice parseUacDescriptors(const uint8_t* data, size_t length);

/**
 * Parse UAC2 Layout 3 CS_SAM_FREQ_CONTROL RANGE response into sorted, deduplicated
 * standard audio sample rates (Hz).
 */
std::vector<uint32_t> parseUac2ClockRateRange(const uint8_t* data, size_t length);

/**
 * Select the best Audio Streaming OUT alternate setting for the requested stream format.
 * Returns index into device.outAltSettings, or -1 if none can carry the stream.
 * `skipMask` is a bitmask of already-failed alt setting indices (for -ENOSPC fallback).
 */
int selectBestAltSetting(
    const UacParsedDevice& device,
    uint32_t sampleRateHz,
    int inputEncoding,
    int inputChannels,
    bool isHighSpeed,
    uint64_t skipMask = 0
);

/**
 * Compute USB transfer intervals per second for an ISO endpoint.
 */
uint32_t computeIntervalsPerSec(uint8_t bInterval, bool isHighSpeed);

/**
 * Minimum effective bit depth corresponding to Media3/Kotlin PCM encoding.
 */
uint8_t requiredBitDepthForEncoding(int inputEncoding);

} // namespace breeze::usbdac

#endif // BREEZE_USBDAC_UAC_DESCRIPTOR_PARSER_H
