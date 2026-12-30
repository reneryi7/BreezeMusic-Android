#include "uac_descriptor_parser.h"

#include <algorithm>
#include <array>
#include <unordered_set>

namespace breeze::usbdac {

namespace {

constexpr uint8_t kDtDevice = 0x01;
constexpr uint8_t kDtConfig = 0x02;
constexpr uint8_t kDtInterface = 0x04;
constexpr uint8_t kDtEndpoint = 0x05;
constexpr uint8_t kDtCsInterface = 0x24;
constexpr uint8_t kDtCsEndpoint = 0x25;

constexpr uint8_t kUsbClassAudio = 0x01;
constexpr uint8_t kUsbSubClassAc = 0x01;
constexpr uint8_t kUsbSubClassAs = 0x02;
constexpr uint8_t kUacProtocolV2 = 0x20;

// Class-specific AC subtypes
constexpr uint8_t kAcInputTerminal = 0x02;
constexpr uint8_t kAcOutputTerminal = 0x03;
constexpr uint8_t kAcMixerUnit = 0x04;
constexpr uint8_t kAcSelectorUnit = 0x05;
constexpr uint8_t kAcFeatureUnit = 0x06;
constexpr uint8_t kAcClockSource = 0x0A;
constexpr uint8_t kAcClockSelector = 0x0B;

// Class-specific AS subtypes
constexpr uint8_t kAsGeneral = 0x01;
constexpr uint8_t kAsFormatType = 0x02;

constexpr uint16_t kTerminalUsbStreaming = 0x0101;

constexpr std::array<uint32_t, 13> kStandardAudioRatesWith352 = {
    8000, 11025, 16000, 22050, 32000, 44100, 48000,
    88200, 96000, 176400, 192000, 352800, 384000
};

inline uint16_t readLe16(const uint8_t* p) {
    return static_cast<uint16_t>(p[0]) | (static_cast<uint16_t>(p[1]) << 8);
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

inline uint32_t readLeN(const uint8_t* p, uint8_t n) {
    uint32_t val = 0;
    for (uint8_t i = 0; i < n && i < 4; ++i) {
        val |= static_cast<uint32_t>(p[i]) << (8u * i);
    }
    return val;
}

struct AcInputTerminalInfo {
    uint8_t id = 0;
    uint16_t terminalType = 0;
    uint8_t clockSourceId = 0;
};

struct AcOutputTerminalInfo {
    uint8_t id = 0;
    uint16_t terminalType = 0;
    uint8_t sourceId = 0;
    uint8_t clockSourceId = 0;
};

struct AcRoutingUnitInfo {
    uint8_t id = 0;
    std::vector<uint8_t> sourceIds;
};

struct AcFeatureUnitInfo {
    uint8_t id = 0;
    uint8_t sourceId = 0;
    bool hasMasterVolume = false;
    bool hasChannelVolume = false;
    bool hasMasterMute = false;
    bool hasChannelMute = false;
};

struct AcClockSourceInfo {
    uint8_t id = 0;
    uint8_t attributes = 0;
    uint8_t controls = 0;
    bool isFreqWritable() const { return (controls & 0x03u) == 0x03u; }
};

struct AcClockSelectorInfo {
    uint8_t id = 0;
    std::vector<uint8_t> pinSourceIds;
};

struct ConfigParseState {
    uint8_t configValue = 1;
    bool hasAc = false;
    int uacVersion = 0;
    uint8_t acInterface = 0;
    bool indicatesHighSpeed = false;

    std::vector<AcInputTerminalInfo> inputTerminals;
    std::vector<AcOutputTerminalInfo> outputTerminals;
    std::vector<AcRoutingUnitInfo> routingUnits;
    std::vector<AcFeatureUnitInfo> featureUnits;
    std::vector<AcClockSourceInfo> clockSources;
    std::vector<AcClockSelectorInfo> clockSelectors;
    std::vector<UacAltSetting> outAltSettings;

    // Pending AS alt-setting state
    bool inAsOutCandidate = false;
    bool pendingIsPcm = false;
    UacAltSetting pendingAlt{};
    uint8_t pendingSynchAddress = 0;

    void flushPendingAlt() {
        if (inAsOutCandidate &&
            pendingIsPcm &&
            pendingAlt.altSetting > 0 &&
            pendingAlt.epOutAddress != 0 &&
            pendingAlt.channels >= 1 &&
            pendingAlt.channels <= 8 &&
            (pendingAlt.subslotSize == 2 || pendingAlt.subslotSize == 3 || pendingAlt.subslotSize == 4)) {
            if (pendingAlt.bitResolution == 0 || pendingAlt.bitResolution > pendingAlt.subslotSize * 8) {
                pendingAlt.bitResolution = static_cast<uint8_t>(pendingAlt.subslotSize * 8);
            }
            if (pendingAlt.epOutInterval == 0) {
                pendingAlt.epOutInterval = 1;
            }
            if (pendingAlt.epFeedbackMaxPacket == 4) {
                indicatesHighSpeed = true;
            }
            outAltSettings.push_back(pendingAlt);
        }
        inAsOutCandidate = false;
        pendingIsPcm = false;
        pendingAlt = UacAltSetting{};
        pendingSynchAddress = 0;
    }

    UacParsedDevice finalize() {
        flushPendingAlt();
        UacParsedDevice out;
        out.uacVersion = uacVersion;
        out.configValue = configValue;
        out.acInterface = acInterface;
        out.descriptorIndicatesHighSpeed = indicatesHighSpeed;
        out.outAltSettings = std::move(outAltSettings);

        if (!out.isValid()) {
            return out;
        }

        // Collect all terminal IDs linked by our OUT Audio Streaming interfaces
        std::unordered_set<uint8_t> playbackInputTerminals;
        for (const auto& alt : out.outAltSettings) {
            if (alt.terminalLink != 0) {
                playbackInputTerminals.insert(alt.terminalLink);
            }
        }
        if (playbackInputTerminals.empty()) {
            for (const auto& it : inputTerminals) {
                if (it.terminalType == kTerminalUsbStreaming) {
                    playbackInputTerminals.insert(it.id);
                }
            }
        }

        // Walk backward from each non-USB Output Terminal to find Feature Units on playback path
        auto findFeatureOnPath = [&](uint8_t startEntity, AcFeatureUnitInfo& foundFu) -> bool {
            std::vector<uint8_t> stack;
            std::unordered_set<uint8_t> visited;
            stack.push_back(startEntity);
            bool reachedUsbIn = false;
            bool hasCandidateFu = false;
            AcFeatureUnitInfo bestFu{};

            while (!stack.empty()) {
                uint8_t cur = stack.back();
                stack.pop_back();
                if (cur == 0 || !visited.insert(cur).second) continue;

                if (playbackInputTerminals.count(cur) > 0) {
                    reachedUsbIn = true;
                    continue;
                }

                bool matched = false;
                for (const auto& fu : featureUnits) {
                    if (fu.id == cur) {
                        if (!hasCandidateFu && (fu.hasMasterVolume || fu.hasChannelVolume || fu.hasMasterMute || fu.hasChannelMute)) {
                            bestFu = fu;
                            hasCandidateFu = true;
                        }
                        stack.push_back(fu.sourceId);
                        matched = true;
                        break;
                    }
                }
                if (matched) continue;

                for (const auto& ru : routingUnits) {
                    if (ru.id == cur) {
                        for (uint8_t src : ru.sourceIds) {
                            stack.push_back(src);
                        }
                        break;
                    }
                }
            }

            if (reachedUsbIn && hasCandidateFu) {
                foundFu = bestFu;
                return true;
            }
            return false;
        };

        AcFeatureUnitInfo chosenFu{};
        bool fuFound = false;
        for (const auto& ot : outputTerminals) {
            if (ot.terminalType == kTerminalUsbStreaming) continue;
            if (findFeatureOnPath(ot.sourceId, chosenFu)) {
                fuFound = true;
                break;
            }
        }
        if (!fuFound) {
            // Fallback: pick a Feature Unit directly fed by a playback USB Input Terminal
            for (const auto& fu : featureUnits) {
                if (playbackInputTerminals.count(fu.sourceId) > 0 &&
                    (fu.hasMasterVolume || fu.hasChannelVolume || fu.hasMasterMute || fu.hasChannelMute)) {
                    chosenFu = fu;
                    fuFound = true;
                    break;
                }
            }
        }
        if (fuFound) {
            out.featureUnitId = chosenFu.id;
            out.hasMasterVolume = chosenFu.hasMasterVolume;
            out.hasChannelVolume = chosenFu.hasChannelVolume;
            out.hasMasterMute = chosenFu.hasMasterMute;
            out.hasChannelMute = chosenFu.hasChannelMute;
        }

        // Resolve UAC2 Clock Source (direct or through Clock Selector)
        if (out.uacVersion == 2) {
            auto resolveClockEntity = [&](uint8_t entityId) -> bool {
                if (entityId == 0) return false;
                for (const auto& cs : clockSources) {
                    if (cs.id == entityId) {
                        out.clockSourceId = cs.id;
                        out.clockFreqWritable = cs.isFreqWritable();
                        return true;
                    }
                }
                for (const auto& sel : clockSelectors) {
                    if (sel.id == entityId && !sel.pinSourceIds.empty()) {
                        // Prefer writable clock source pin
                        for (size_t i = 0; i < sel.pinSourceIds.size(); ++i) {
                            uint8_t pinCsId = sel.pinSourceIds[i];
                            for (const auto& cs : clockSources) {
                                if (cs.id == pinCsId && cs.isFreqWritable()) {
                                    out.clockSelectorId = sel.id;
                                    out.clockSelectorPin = static_cast<uint8_t>(i + 1);
                                    out.clockSourceId = cs.id;
                                    out.clockFreqWritable = true;
                                    return true;
                                }
                            }
                        }
                        // Otherwise pick first pin matching any clock source
                        for (size_t i = 0; i < sel.pinSourceIds.size(); ++i) {
                            uint8_t pinCsId = sel.pinSourceIds[i];
                            for (const auto& cs : clockSources) {
                                if (cs.id == pinCsId) {
                                    out.clockSelectorId = sel.id;
                                    out.clockSelectorPin = static_cast<uint8_t>(i + 1);
                                    out.clockSourceId = cs.id;
                                    out.clockFreqWritable = cs.isFreqWritable();
                                    return true;
                                }
                            }
                        }
                    }
                }
                return false;
            };

            bool clockResolved = false;
            for (const auto& it : inputTerminals) {
                if (playbackInputTerminals.count(it.id) > 0 && resolveClockEntity(it.clockSourceId)) {
                    clockResolved = true;
                    break;
                }
            }
            if (!clockResolved) {
                for (const auto& ot : outputTerminals) {
                    if (ot.terminalType != kTerminalUsbStreaming && resolveClockEntity(ot.clockSourceId)) {
                        clockResolved = true;
                        break;
                    }
                }
            }
            if (!clockResolved) {
                for (const auto& cs : clockSources) {
                    if (cs.isFreqWritable()) {
                        out.clockSourceId = cs.id;
                        out.clockFreqWritable = true;
                        clockResolved = true;
                        break;
                    }
                }
            }
            if (!clockResolved && !clockSources.empty()) {
                out.clockSourceId = clockSources.front().id;
                out.clockFreqWritable = clockSources.front().isFreqWritable();
            }
        }

        return out;
    }
};

} // namespace

UacParsedDevice parseUacDescriptors(const uint8_t* data, size_t length) {
    if (!data || length < 9) {
        return UacParsedDevice{};
    }

    std::vector<UacParsedDevice> configs;
    ConfigParseState curCfg;
    bool inConfig = false;
    bool curIntfIsAc = false;
    bool curIntfIsAs = false;
    int curIntfUacVersion = 0;

    size_t offset = 0;
    while (offset + 2 <= length) {
        uint8_t bLen = data[offset];
        uint8_t bType = data[offset + 1];
        if (bLen < 2 || offset + bLen > length) {
            break;
        }
        const uint8_t* d = data + offset;

        if (bType == kDtDevice) {
            // Skip device descriptor header
        } else if (bType == kDtConfig && bLen >= 9) {
            if (inConfig) {
                UacParsedDevice finished = curCfg.finalize();
                if (finished.isValid()) {
                    configs.push_back(std::move(finished));
                }
            }
            curCfg = ConfigParseState{};
            curCfg.configValue = d[5];
            inConfig = true;
            curIntfIsAc = false;
            curIntfIsAs = false;
            curIntfUacVersion = 0;
        } else if (bType == kDtInterface && bLen >= 9) {
            if (!inConfig) {
                // Handle callers passing a raw config block without leading CONFIG descriptor
                curCfg = ConfigParseState{};
                inConfig = true;
            }
            curCfg.flushPendingAlt();
            uint8_t intfNum = d[2];
            uint8_t altSet = d[3];
            uint8_t intfClass = d[5];
            uint8_t intfSubClass = d[6];
            uint8_t intfProto = d[7];

            curIntfIsAc = (intfClass == kUsbClassAudio && intfSubClass == kUsbSubClassAc);
            curIntfIsAs = (intfClass == kUsbClassAudio && intfSubClass == kUsbSubClassAs);

            if (curIntfIsAc) {
                int ver = (intfProto == kUacProtocolV2) ? 2 : 1;
                curIntfUacVersion = ver;
                if (!curCfg.hasAc || ver > curCfg.uacVersion) {
                    curCfg.hasAc = true;
                    curCfg.uacVersion = ver;
                    curCfg.acInterface = intfNum;
                }
            } else if (curIntfIsAs) {
                int ver = (intfProto == kUacProtocolV2) ? 2 : (curCfg.uacVersion != 0 ? curCfg.uacVersion : 1);
                curIntfUacVersion = ver;
                if (curCfg.uacVersion == 0) {
                    curCfg.uacVersion = ver;
                }
                if (altSet > 0) {
                    curCfg.inAsOutCandidate = true;
                    curCfg.pendingAlt = UacAltSetting{};
                    curCfg.pendingAlt.interfaceNum = intfNum;
                    curCfg.pendingAlt.altSetting = altSet;
                }
            } else {
                curIntfUacVersion = 0;
            }
        } else if (bType == kDtCsInterface && bLen >= 3) {
            uint8_t subtype = d[2];
            if (curIntfIsAc) {
                if (curIntfUacVersion == 2) {
                    if (subtype == kAcInputTerminal && bLen >= 17) {
                        AcInputTerminalInfo it;
                        it.id = d[3];
                        it.terminalType = readLe16(d + 4);
                        it.clockSourceId = d[7];
                        curCfg.inputTerminals.push_back(it);
                    } else if (subtype == kAcOutputTerminal && bLen >= 12) {
                        AcOutputTerminalInfo ot;
                        ot.id = d[3];
                        ot.terminalType = readLe16(d + 4);
                        ot.sourceId = d[7];
                        ot.clockSourceId = d[8];
                        curCfg.outputTerminals.push_back(ot);
                    } else if ((subtype == kAcMixerUnit || subtype == kAcSelectorUnit) && bLen >= 6) {
                        AcRoutingUnitInfo ru;
                        ru.id = d[3];
                        uint8_t nrIn = d[4];
                        for (uint8_t i = 0; i < nrIn && static_cast<size_t>(5 + i) < bLen; ++i) {
                            ru.sourceIds.push_back(d[5 + i]);
                        }
                        curCfg.routingUnits.push_back(std::move(ru));
                    } else if (subtype == kAcFeatureUnit && bLen >= 10) {
                        // UAC2 Feature Unit (Audio 2.0 Table 4-13):
                        // [0]bLength [1]0x24 [2]0x06 [3]bUnitID [4]bSourceID [5..]bmaControls(ch)*4 [end]iFeature
                        AcFeatureUnitInfo fu;
                        fu.id = d[3];
                        fu.sourceId = d[4];
                        size_t ctrlBytes = (bLen >= 6) ? static_cast<size_t>(bLen - 6) : 0;
                        size_t numEntries = ctrlBytes / 4;
                        if (numEntries >= 1) {
                            uint32_t c0 = readLe32(d + 5);
                            fu.hasMasterMute = (c0 & 0x03u) == 0x03u;
                            fu.hasMasterVolume = ((c0 >> 2) & 0x03u) == 0x03u;
                        }
                        if (numEntries >= 3) {
                            uint32_t c1 = readLe32(d + 9);
                            uint32_t c2 = readLe32(d + 13);
                            fu.hasChannelMute = ((c1 & 0x03u) == 0x03u) && ((c2 & 0x03u) == 0x03u);
                            fu.hasChannelVolume = (((c1 >> 2) & 0x03u) == 0x03u) && (((c2 >> 2) & 0x03u) == 0x03u);
                        }
                        curCfg.featureUnits.push_back(fu);
                    } else if (subtype == kAcClockSource && bLen >= 8) {
                        AcClockSourceInfo cs;
                        cs.id = d[3];
                        cs.attributes = d[4];
                        cs.controls = d[5];
                        curCfg.clockSources.push_back(cs);
                    } else if (subtype == kAcClockSelector && bLen >= 7) {
                        AcClockSelectorInfo sel;
                        sel.id = d[3];
                        uint8_t nrPins = d[4];
                        for (uint8_t i = 0; i < nrPins && static_cast<size_t>(5 + i) < bLen; ++i) {
                            sel.pinSourceIds.push_back(d[5 + i]);
                        }
                        curCfg.clockSelectors.push_back(std::move(sel));
                    }
                } else {
                    // UAC1 AC descriptors
                    if (subtype == kAcInputTerminal && bLen >= 12) {
                        AcInputTerminalInfo it;
                        it.id = d[3];
                        it.terminalType = readLe16(d + 4);
                        curCfg.inputTerminals.push_back(it);
                    } else if (subtype == kAcOutputTerminal && bLen >= 9) {
                        AcOutputTerminalInfo ot;
                        ot.id = d[3];
                        ot.terminalType = readLe16(d + 4);
                        ot.sourceId = d[7];
                        curCfg.outputTerminals.push_back(ot);
                    } else if ((subtype == kAcMixerUnit || subtype == kAcSelectorUnit) && bLen >= 6) {
                        AcRoutingUnitInfo ru;
                        ru.id = d[3];
                        uint8_t nrIn = d[4];
                        for (uint8_t i = 0; i < nrIn && static_cast<size_t>(5 + i) < bLen; ++i) {
                            ru.sourceIds.push_back(d[5 + i]);
                        }
                        curCfg.routingUnits.push_back(std::move(ru));
                    } else if (subtype == kAcFeatureUnit && bLen >= 8) {
                        // UAC1 Feature Unit: [3]bUnitID [4]bSourceID [5]bControlSize [6..]bmaControls [end]iFeature
                        AcFeatureUnitInfo fu;
                        fu.id = d[3];
                        fu.sourceId = d[4];
                        uint8_t ctrlSize = d[5];
                        if (ctrlSize >= 1 && ctrlSize <= 4 && bLen >= 7 + ctrlSize) {
                            size_t numEntries = static_cast<size_t>(bLen - 7) / ctrlSize;
                            if (numEntries >= 1) {
                                uint32_t c0 = readLeN(d + 6, ctrlSize);
                                fu.hasMasterMute = (c0 & 0x01u) != 0;
                                fu.hasMasterVolume = (c0 & 0x02u) != 0;
                            }
                            if (numEntries >= 3) {
                                uint32_t c1 = readLeN(d + 6 + ctrlSize, ctrlSize);
                                uint32_t c2 = readLeN(d + 6 + ctrlSize * 2, ctrlSize);
                                fu.hasChannelMute = ((c1 & 0x01u) != 0) && ((c2 & 0x01u) != 0);
                                fu.hasChannelVolume = ((c1 & 0x02u) != 0) && ((c2 & 0x02u) != 0);
                            }
                            curCfg.featureUnits.push_back(fu);
                        }
                    }
                }
            } else if (curIntfIsAs && curCfg.inAsOutCandidate) {
                if (curIntfUacVersion == 2) {
                    if (subtype == kAsGeneral && bLen >= 16) {
                        curCfg.pendingAlt.terminalLink = d[3];
                        uint8_t fmtType = d[5];
                        uint32_t bmFormats = readLe32(d + 6);
                        curCfg.pendingAlt.channels = d[10];
                        curCfg.pendingIsPcm = (fmtType == 1) && ((bmFormats & 0x01u) != 0);
                    } else if (subtype == kAsFormatType && bLen >= 6) {
                        uint8_t fmtType = d[3];
                        if (fmtType == 1) {
                            curCfg.pendingAlt.subslotSize = d[4];
                            curCfg.pendingAlt.bitResolution = d[5];
                        }
                    }
                } else {
                    // UAC1 AS descriptors
                    if (subtype == kAsGeneral && bLen >= 7) {
                        curCfg.pendingAlt.terminalLink = d[3];
                        uint16_t formatTag = readLe16(d + 5);
                        curCfg.pendingIsPcm = (formatTag == 0x0001u);
                    } else if (subtype == kAsFormatType && bLen >= 8) {
                        uint8_t fmtType = d[3];
                        if (fmtType == 1) {
                            curCfg.pendingAlt.channels = d[4];
                            curCfg.pendingAlt.subslotSize = d[5];
                            curCfg.pendingAlt.bitResolution = d[6];
                            uint8_t samFreqType = d[7];
                            curCfg.pendingAlt.uac1SampleRates.clear();
                            if (samFreqType == 0 && bLen >= 14) {
                                uint32_t minHz = readLe24(d + 8);
                                uint32_t maxHz = readLe24(d + 11);
                                for (uint32_t r : kStandardAudioRatesWith352) {
                                    if (r >= minHz && r <= maxHz) {
                                        curCfg.pendingAlt.uac1SampleRates.push_back(r);
                                    }
                                }
                            } else {
                                for (uint8_t i = 0; i < samFreqType; ++i) {
                                    size_t pos = 8u + static_cast<size_t>(i) * 3u;
                                    if (pos + 3u > bLen) break;
                                    uint32_t hz = readLe24(d + pos);
                                    if (hz >= 8000u && hz <= 768000u) {
                                        curCfg.pendingAlt.uac1SampleRates.push_back(hz);
                                    }
                                }
                            }
                            std::sort(curCfg.pendingAlt.uac1SampleRates.begin(), curCfg.pendingAlt.uac1SampleRates.end());
                            curCfg.pendingAlt.uac1SampleRates.erase(
                                std::unique(curCfg.pendingAlt.uac1SampleRates.begin(), curCfg.pendingAlt.uac1SampleRates.end()),
                                curCfg.pendingAlt.uac1SampleRates.end()
                            );
                        }
                    }
                }
            }
        } else if (bType == kDtEndpoint && bLen >= 7 && curIntfIsAs && curCfg.inAsOutCandidate) {
            uint8_t epAddr = d[2];
            uint8_t bmAttr = d[3];
            uint16_t rawMaxPkt = readLe16(d + 4);
            uint8_t interval = d[6];
            uint8_t synchAddr = (bLen >= 9) ? d[8] : 0;

            bool isIso = (bmAttr & 0x03u) == 0x01u;
            if (isIso) {
                uint16_t baseMaxPkt = static_cast<uint16_t>(rawMaxPkt & 0x07FFu);
                uint16_t extraTx = static_cast<uint16_t>((rawMaxPkt >> 11) & 0x03u);
                uint16_t effMaxPkt = static_cast<uint16_t>(baseMaxPkt * (1u + extraTx));
                if (extraTx > 0 || baseMaxPkt > 1023u) {
                    curCfg.indicatesHighSpeed = true;
                }

                bool isIn = (epAddr & 0x80u) != 0;
                if (!isIn) {
                    if (curCfg.pendingAlt.epOutAddress == 0) {
                        curCfg.pendingAlt.epOutAddress = epAddr;
                        curCfg.pendingAlt.epOutMaxPacket = effMaxPkt;
                        curCfg.pendingAlt.epOutInterval = (interval == 0) ? 1 : interval;
                        curCfg.pendingAlt.epOutSyncType = static_cast<uint8_t>((bmAttr >> 2) & 0x03u);
                        curCfg.pendingSynchAddress = synchAddr;
                    }
                } else {
                    // Explicit feedback IN endpoint (usageType == 1, or matches bSynchAddress, or small feedback packet <= 8)
                    uint8_t usageType = static_cast<uint8_t>((bmAttr >> 4) & 0x03u);
                    bool looksLikeFeedback = (usageType == 1) ||
                                             (curCfg.pendingSynchAddress != 0 && epAddr == curCfg.pendingSynchAddress) ||
                                             (curCfg.pendingAlt.epOutAddress != 0 && effMaxPkt >= 3 && effMaxPkt <= 8);
                    if (looksLikeFeedback && curCfg.pendingAlt.epFeedbackAddress == 0) {
                        curCfg.pendingAlt.epFeedbackAddress = epAddr;
                        curCfg.pendingAlt.epFeedbackMaxPacket = effMaxPkt;
                        curCfg.pendingAlt.epFeedbackInterval = (interval == 0) ? 1 : interval;
                    }
                }
            }
        } else if (bType == kDtCsEndpoint && bLen >= 4 && curIntfIsAs && curCfg.inAsOutCandidate) {
            if (curIntfUacVersion == 1 && d[2] == 0x01u) {
                curCfg.pendingAlt.uac1HasSamFreqCtrl = (d[3] & 0x01u) != 0;
            }
        }

        offset += bLen;
    }

    if (inConfig) {
        UacParsedDevice finished = curCfg.finalize();
        if (finished.isValid()) {
            configs.push_back(std::move(finished));
        }
    }

    if (configs.empty()) {
        return UacParsedDevice{};
    }

    // Prefer first configuration if it is already valid UAC2; otherwise pick highest UAC version
    size_t bestIdx = 0;
    for (size_t i = 1; i < configs.size(); ++i) {
        if (configs[i].uacVersion > configs[bestIdx].uacVersion) {
            bestIdx = i;
        }
    }
    return configs[bestIdx];
}

std::vector<uint32_t> parseUac2ClockRateRange(const uint8_t* data, size_t length) {
    std::vector<uint32_t> rates;
    if (!data || length < 2) return rates;

    uint16_t numSubRanges = readLe16(data);
    size_t pos = 2;
    for (uint16_t i = 0; i < numSubRanges; ++i) {
        if (pos + 12 > length) break;
        uint32_t minHz = readLe32(data + pos);
        uint32_t maxHz = readLe32(data + pos + 4);
        uint32_t resHz = readLe32(data + pos + 8);
        pos += 12;

        if (minHz < 8000u || maxHz < minHz || minHz > 768000u) continue;
        if (minHz == maxHz || resHz == 0) {
            rates.push_back(minHz);
            if (maxHz != minHz && maxHz <= 768000u) {
                rates.push_back(maxHz);
            }
        } else {
            // Expand standard audio sample rates falling cleanly inside [minHz, maxHz]
            bool addedAny = false;
            for (uint32_t stdRate : kStandardAudioRatesWith352) {
                if (stdRate >= minHz && stdRate <= maxHz && ((stdRate - minHz) % resHz == 0)) {
                    rates.push_back(stdRate);
                    addedAny = true;
                }
            }
            if (!addedAny) {
                rates.push_back(minHz);
                if (maxHz <= 768000u) rates.push_back(maxHz);
            }
        }
    }

    std::sort(rates.begin(), rates.end());
    rates.erase(std::unique(rates.begin(), rates.end()), rates.end());
    return rates;
}

uint32_t computeIntervalsPerSec(uint8_t bInterval, bool isHighSpeed) {
    uint32_t clamped = (bInterval < 1) ? 1u : (bInterval > 16 ? 16u : static_cast<uint32_t>(bInterval));
    uint32_t shift = clamped - 1u;
    uint32_t base = isHighSpeed ? 8000u : 1000u;
    uint32_t res = (shift < 16u) ? (base >> shift) : 1u;
    return res > 0u ? res : 1u;
}

uint8_t requiredBitDepthForEncoding(int inputEncoding) {
    switch (inputEncoding) {
        case kEncPcm16:
            return 16;
        case kEncPcm24:
        case kEncPcmFloat:
            return 24;
        case kEncPcm32:
            return 32;
        default:
            return 16;
    }
}

int selectBestAltSetting(
    const UacParsedDevice& device,
    uint32_t sampleRateHz,
    int inputEncoding,
    int inputChannels,
    bool isHighSpeed,
    uint64_t skipMask
) {
    if (device.outAltSettings.empty() || sampleRateHz < 8000u) {
        return -1;
    }

    const uint8_t targetBits = requiredBitDepthForEncoding(inputEncoding);
    const uint8_t targetCh = (inputChannels <= 2) ? 2 : static_cast<uint8_t>(inputChannels);

    int bestIdx = -1;
    int64_t bestScore = -1000000000LL;

    for (size_t i = 0; i < device.outAltSettings.size(); ++i) {
        if (i < 64 && ((skipMask & (1ULL << i)) != 0)) continue;
        const UacAltSetting& alt = device.outAltSettings[i];

        // UAC1: require sample rate support if explicit table exists
        if (device.uacVersion == 1 && !alt.uac1SampleRates.empty()) {
            bool hasRate = std::find(alt.uac1SampleRates.begin(), alt.uac1SampleRates.end(), sampleRateHz) != alt.uac1SampleRates.end();
            if (!hasRate) continue;
        }

        // Bandwidth validation: nominal packet + 1 extra frame margin must fit wMaxPacketSize
        uint32_t intervalsPerSec = computeIntervalsPerSec(alt.epOutInterval, isHighSpeed);
        uint32_t maxFramesPerInterval = (sampleRateHz + intervalsPerSec - 1u) / intervalsPerSec + 1u;
        uint32_t neededPacketBytes = maxFramesPerInterval * static_cast<uint32_t>(alt.channels) * static_cast<uint32_t>(alt.subslotSize);
        // Allow tight descriptors where nominal ceiling fits exact wMaxPacketSize without +1 margin
        uint32_t strictNominalBytes = ((sampleRateHz + intervalsPerSec - 1u) / intervalsPerSec) *
                                      static_cast<uint32_t>(alt.channels) *
                                      static_cast<uint32_t>(alt.subslotSize);
        if (alt.epOutMaxPacket < strictNominalBytes) {
            continue;
        }

        int64_t score = 0;

        // 1. Strongly prefer stereo (2ch)
        if (alt.channels == targetCh) {
            score += 100000;
        } else if (alt.channels == 2) {
            score += 90000;
        } else if (alt.channels > targetCh) {
            score += 20000 - static_cast<int64_t>(alt.channels) * 500;
        } else {
            score -= 50000;
        }

        // 2. Lossless bit depth accommodation (never truncate 24-bit if 24/32-bit is available)
        if (alt.bitResolution >= targetBits) {
            score += 50000;
            // Exact bit match preferred, then smallest lossless container (e.g. 24-bit in 32-bit or 24-bit packed)
            int diff = static_cast<int>(alt.bitResolution) - static_cast<int>(targetBits);
            score -= static_cast<int64_t>(diff) * 40;
            // Prefer 32-bit aligned subslot slightly on modern UAC2 HS DACs when bit depth matches
            if (alt.bitResolution == 24 && alt.subslotSize == 4 && isHighSpeed) {
                score += 25;
            }
        } else {
            // Penalize truncation, prefer highest available resolution
            score += static_cast<int64_t>(alt.bitResolution) * 500;
        }

        // 3. Prefer Async ISO endpoint (explicit feedback or UAC2 async)
        if (alt.epOutSyncType == kIsoSyncAsync) {
            score += 4000;
            if (alt.epFeedbackAddress != 0) {
                score += 1500;
            }
        } else if (alt.epOutSyncType == kIsoSyncAdaptive) {
            score += 1000;
        }

        // 4. Bandwidth safety margin bonus
        if (alt.epOutMaxPacket >= neededPacketBytes) {
            score += 800;
        }

        // 5. Lower bus bandwidth waste when tied (smaller subslot wins for 16-bit)
        if (targetBits == 16 && alt.subslotSize == 2) {
            score += 300;
        }

        if (score > bestScore) {
            bestScore = score;
            bestIdx = static_cast<int>(i);
        }
    }

    return bestIdx;
}

} // namespace breeze::usbdac
