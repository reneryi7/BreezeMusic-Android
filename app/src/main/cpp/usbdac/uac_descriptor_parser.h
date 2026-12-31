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

struct UacFeatureUnitSummary {
    uint8_t id = 0;
    uint8_t sourceId = 0;
    bool hasMasterVolume = false;
    bool hasChannelVolume = false;
    bool hasMasterMute = false;
    bool hasChannelMute = false;
};

struct UacAltSetting {
    uint8_t interfaceNum = 0;
    uint8_t altSetting = 0;
    uint8_t channels = 0;
    uint8_t subslotSize = 0;     // 2, 3, or 4 bytes per sample
    uint8_t bitResolution = 0;   // 16, 24, or 32 effective bits
    uint8_t terminalLink = 0;
    uint8_t clockSourceId = 0;   // Per-Alt resolved UAC2 clock source (0 = fallback to device default)
    uint8_t clockSelectorId = 0;
    uint8_t clockSelectorPin = 1;
    bool clockFreqWritable = false;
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

struct UacInAltSetting {
    uint8_t interfaceNum = 0;
    uint8_t altSetting = 0;
    uint8_t channels = 0;
    uint8_t subslotSize = 0;
    uint8_t bitResolution = 0;
    uint8_t terminalLink = 0;
    uint8_t clockSourceId = 0;
    uint8_t epInAddress = 0;
    uint16_t epInMaxPacket = 0;
    uint8_t epInInterval = 1;
    uint8_t epInSyncType = 0;
    uint8_t epInUsageType = 0;   // 0=Data, 1=Feedback, 2=Implicit feedback Data
};

struct IsoUrbPipelineConfig {
    int packetsPerUrb = 8;
    int numOutUrbs = 8;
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
    bool descriptorIndicatesFullSpeed = false;
    std::vector<UacFeatureUnitSummary> playbackFeatureUnits;
    std::vector<UacAltSetting> outAltSettings;
    std::vector<UacInAltSetting> inAltSettings;

    bool isValid() const {
        return (uacVersion == 1 || uacVersion == 2) && !outAltSettings.empty();
    }
};

/**
 * Stateless USB Audio Class 1.0 / 2.0 raw descriptor parser.
 * Accepts raw descriptors buffer from Android UsbDeviceConnection.getRawDescriptors().
 * When `preferredConfigValue` > 0 (queried via GET_CONFIGURATION), strictly prefers the
 * currently active USB configuration so multi-config devices never mismatch interfaces.
 */
UacParsedDevice parseUacDescriptors(
    const uint8_t* data,
    size_t length,
    uint8_t preferredConfigValue = 0
);

/**
 * Parse UAC2 Layout 3 CS_SAM_FREQ_CONTROL RANGE response into sorted, deduplicated
 * standard audio sample rates (Hz).
 */
std::vector<uint32_t> parseUac2ClockRateRange(const uint8_t* data, size_t length);

/**
 * Select the best Audio Streaming OUT alternate setting for the requested stream format.
 * Returns index into device.outAltSettings, or -1 if none can carry the stream.
 * `skipMask` is a bitmask of already-failed alt setting indices (for -ENOSPC/submit fallback).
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
 * Find a matching AS IN alternate setting for implicit feedback when an Async OUT endpoint
 * has no explicit feedback IN endpoint. Requires strict bandwidth, channel, and clock-domain
 * compatibility so consumer headphone microphone endpoints (1ch / 48kHz) are never mistakenly
 * opened during Hi-Res 96-384kHz playback. Returns index into device.inAltSettings or -1.
 */
int findImplicitFeedbackInAlt(
    const UacParsedDevice& device,
    const UacAltSetting& outAlt,
    uint32_t sampleRateHz = 0,
    bool isHighSpeed = true
);

/**
 * Compute USB transfer intervals per second for an ISO endpoint.
 */
uint32_t computeIntervalsPerSec(uint8_t bInterval, bool isHighSpeed);

/**
 * Compute dynamic ISO URB pipeline geometry targeting ~32-40ms total in-flight depth
 * to absorb mobile OS scheduler jitter (e.g. HyperOS big/little core migration) without underruns.
 */
IsoUrbPipelineConfig computeIsoUrbPipeline(uint32_t intervalsPerSec);

/**
 * Minimum effective bit depth corresponding to Media3/Kotlin PCM encoding.
 */
uint8_t requiredBitDepthForEncoding(int inputEncoding);

} // namespace breeze::usbdac

#endif // BREEZE_USBDAC_UAC_DESCRIPTOR_PARSER_H
