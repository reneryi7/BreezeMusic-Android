#include "uac_descriptor_parser.h"

#include <algorithm>
#include <array>
#include <unordered_map>
#include <unordered_set>

namespace breeze::usbdac {

namespace {

constexpr uint8_t kDtDevice = 0x01;
constexpr uint8_t kDtConfig = 0x02;
constexpr uint8_t kDtInterface = 0x04;
constexpr uint8_t kDtEndpoint = 0x05;
constexpr uint8_t kDtCsInterface = 0x24;
constexpr uint8_t kDtCsEndpoint = 0x25;
constexpr uint8_t kDtSsEndpointCompanion = 0x30;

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
constexpr uint8_t kAcEffectUnit = 0x07;      // UAC2 Effect Unit / UAC1 Processing Unit
constexpr uint8_t kAcProcessingUnit = 0x08;  // UAC2 Processing Unit / UAC1 Extension Unit
constexpr uint8_t kAcExtensionUnit = 0x09;   // UAC2 Extension Unit
constexpr uint8_t kAcClockSource = 0x0A;
constexpr uint8_t kAcClockSelector = 0x0B;
constexpr uint8_t kAcClockMultiplier = 0x0C;

// Class-specific AS subtypes
constexpr uint8_t kAsGeneral = 0x01;
constexpr uint8_t kAsFormatType = 0x02;

constexpr uint16_t kTerminalUsbStreaming = 0x0101;

constexpr std::array<uint32_t, 15> kStandardAudioRatesWith352 = {
    8000, 11025, 16000, 22050, 32000, 44100, 48000,
    88200, 96000, 176400, 192000, 352800, 384000, 705600, 768000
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

struct AcClockSourceInfo {
    uint8_t id = 0;
    uint8_t attributes = 0;
    uint8_t controls = 0;
    bool isFreqWritable() const { return (controls & 0x03u) == 0x03u; }
    bool isInternalClock() const { return (attributes & 0x03u) != 0x00u; }
    bool isInternalProgrammable() const { return (attributes & 0x03u) == 0x03u; }
};

struct AcClockSelectorInfo {
    uint8_t id = 0;
    std::vector<uint8_t> pinSourceIds;
};

struct AcClockMultiplierInfo {
    uint8_t id = 0;
    uint8_t sourceId = 0;
};

struct ConfigParseState {
    uint8_t configValue = 1;
    bool hasAc = false;
    int uacVersion = 0;
    uint8_t acInterface = 0;
    bool indicatesHighSpeed = false;
    bool indicatesFullSpeed = false;

    std::vector<AcInputTerminalInfo> inputTerminals;
    std::vector<AcOutputTerminalInfo> outputTerminals;
    std::vector<AcRoutingUnitInfo> routingUnits;
    std::vector<UacFeatureUnitSummary> featureUnits;
    std::vector<AcClockSourceInfo> clockSources;
    std::vector<AcClockSelectorInfo> clockSelectors;
    std::vector<AcClockMultiplierInfo> clockMultipliers;
    std::vector<UacAltSetting> outAltSettings;
    std::vector<UacInAltSetting> inAltSettings;

    // Pending AS alt-setting state
    bool inAsCandidate = false;
    bool pendingIsPcm = false;
    UacAltSetting pendingAlt{};
    UacInAltSetting pendingInAlt{};
    uint8_t pendingSynchAddress = 0;
    uint8_t pendingSmallInAddr = 0;
    uint16_t pendingSmallInMaxPkt = 0;
    uint8_t pendingSmallInInterval = 1;
    // Track last parsed endpoint target so SuperSpeed Companion (0x30) updates the right endpoint
    enum class LastEpTarget { NONE, OUT_DATA, EXPLICIT_FB, IN_DATA, SMALL_IN };
    LastEpTarget lastEpTarget = LastEpTarget::NONE;

    void flushPendingAlt() {
        if (inAsCandidate &&
            pendingIsPcm &&
            pendingAlt.altSetting > 0 &&
            pendingAlt.channels >= 1 &&
            pendingAlt.channels <= 8 &&
            (pendingAlt.subslotSize == 2 || pendingAlt.subslotSize == 3 || pendingAlt.subslotSize == 4)) {
            uint8_t effBits = pendingAlt.bitResolution;
            if (effBits == 0 || effBits > pendingAlt.subslotSize * 8) {
                effBits = static_cast<uint8_t>(pendingAlt.subslotSize * 8);
            }
            // Pair small ISO IN endpoint (3..8 bytes) as explicit feedback regardless of descriptor order
            if (pendingAlt.epOutAddress != 0 &&
                pendingAlt.epFeedbackAddress == 0 &&
                pendingSmallInAddr != 0) {
                pendingAlt.epFeedbackAddress = pendingSmallInAddr;
                pendingAlt.epFeedbackMaxPacket = pendingSmallInMaxPkt;
                pendingAlt.epFeedbackInterval = (pendingSmallInInterval == 0) ? 1 : pendingSmallInInterval;
            }
            if (pendingAlt.epOutAddress != 0) {
                pendingAlt.bitResolution = effBits;
                if (pendingAlt.epOutInterval == 0) {
                    pendingAlt.epOutInterval = 1;
                }
                if (pendingAlt.epFeedbackMaxPacket == 4) {
                    indicatesHighSpeed = true;
                } else if (pendingAlt.epFeedbackMaxPacket == 3) {
                    indicatesFullSpeed = true;
                }
                outAltSettings.push_back(pendingAlt);
            } else if (pendingInAlt.epInAddress != 0 && pendingInAlt.epInMaxPacket > 8) {
                pendingInAlt.interfaceNum = pendingAlt.interfaceNum;
                pendingInAlt.altSetting = pendingAlt.altSetting;
                pendingInAlt.channels = pendingAlt.channels;
                pendingInAlt.subslotSize = pendingAlt.subslotSize;
                pendingInAlt.bitResolution = effBits;
                pendingInAlt.terminalLink = pendingAlt.terminalLink;
                if (pendingInAlt.epInInterval == 0) {
                    pendingInAlt.epInInterval = 1;
                }
                inAltSettings.push_back(pendingInAlt);
            }
        }
        inAsCandidate = false;
        pendingIsPcm = false;
        pendingAlt = UacAltSetting{};
        pendingInAlt = UacInAltSetting{};
        pendingSynchAddress = 0;
        pendingSmallInAddr = 0;
        pendingSmallInMaxPkt = 0;
        pendingSmallInInterval = 1;
        lastEpTarget = LastEpTarget::NONE;
    }

    UacParsedDevice finalize() {
        flushPendingAlt();
        UacParsedDevice out;
        out.uacVersion = uacVersion;
        out.configValue = configValue;
        out.acInterface = acInterface;
        out.descriptorIndicatesHighSpeed = indicatesHighSpeed;
        out.descriptorIndicatesFullSpeed = !indicatesHighSpeed && indicatesFullSpeed;
        out.outAltSettings = std::move(outAltSettings);
        out.inAltSettings = std::move(inAltSettings);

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

        // Exact per-branch reachability check from entity -> playback USB Input Terminal.
        // Prevents Mixer/Selector microphone sidetone FUs (e.g. ALC4050/4080 headset dongles)
        // from being misclassified as playback FUs and unmuted to 0 dB full-scale feedback howl.
        std::unordered_map<uint8_t, int> reachMemo; // 0=unknown, 1=visiting, 2=reachable, 3=unreachable
        auto canReachPlaybackInput = [&](uint8_t entityId) -> bool {
            auto dfs = [&](auto&& self, uint8_t cur) -> bool {
                if (cur == 0) return false;
                if (playbackInputTerminals.count(cur) > 0) return true;
                auto it = reachMemo.find(cur);
                if (it != reachMemo.end()) {
                    return it->second == 2;
                }
                reachMemo[cur] = 1; // cycle guard
                bool ok = false;
                for (const auto& fu : featureUnits) {
                    if (fu.id == cur) {
                        ok = self(self, fu.sourceId);
                        reachMemo[cur] = ok ? 2 : 3;
                        return ok;
                    }
                }
                for (const auto& ru : routingUnits) {
                    if (ru.id == cur) {
                        for (uint8_t src : ru.sourceIds) {
                            if (self(self, src)) {
                                ok = true;
                                break;
                            }
                        }
                        reachMemo[cur] = ok ? 2 : 3;
                        return ok;
                    }
                }
                reachMemo[cur] = 3;
                return false;
            };
            return dfs(dfs, entityId);
        };

        auto collectFeaturesOnPath = [&](uint8_t startEntity, std::vector<UacFeatureUnitSummary>& foundFus) -> bool {
            if (!canReachPlaybackInput(startEntity)) return false;
            std::vector<uint8_t> stack;
            std::unordered_set<uint8_t> visited;
            stack.push_back(startEntity);
            bool anyAdded = false;

            while (!stack.empty()) {
                uint8_t cur = stack.back();
                stack.pop_back();
                if (cur == 0 || !visited.insert(cur).second) continue;
                if (playbackInputTerminals.count(cur) > 0) continue;

                bool matched = false;
                for (const auto& fu : featureUnits) {
                    if (fu.id == cur) {
                        if (canReachPlaybackInput(fu.sourceId)) {
                            bool dup = false;
                            for (const auto& existing : foundFus) {
                                if (existing.id == fu.id) {
                                    dup = true;
                                    break;
                                }
                            }
                            if (!dup) {
                                foundFus.push_back(fu);
                                anyAdded = true;
                            }
                            stack.push_back(fu.sourceId);
                        }
                        matched = true;
                        break;
                    }
                }
                if (matched) continue;

                for (const auto& ru : routingUnits) {
                    if (ru.id == cur) {
                        // Push in reverse order so Pin 1 (primary playback) is popped before higher pins
                        for (auto it = ru.sourceIds.rbegin(); it != ru.sourceIds.rend(); ++it) {
                            if (canReachPlaybackInput(*it)) {
                                stack.push_back(*it);
                            }
                        }
                        break;
                    }
                }
            }
            return anyAdded;
        };

        std::vector<UacFeatureUnitSummary> playbackFus;
        for (const auto& ot : outputTerminals) {
            if (ot.terminalType == kTerminalUsbStreaming) continue;
            collectFeaturesOnPath(ot.sourceId, playbackFus);
        }
        if (playbackFus.empty()) {
            // Fallback: pick Feature Units directly fed by a playback USB Input Terminal
            for (const auto& fu : featureUnits) {
                if (playbackInputTerminals.count(fu.sourceId) > 0) {
                    playbackFus.push_back(fu);
                }
            }
        }
        out.playbackFeatureUnits = playbackFus;

        // Choose primary controllable Feature Unit (prefer one with volume control, else mute control)
        const UacFeatureUnitSummary* primaryFu = nullptr;
        for (const auto& fu : out.playbackFeatureUnits) {
            if (fu.hasMasterVolume || fu.hasChannelVolume) {
                primaryFu = &fu;
                break;
            }
        }
        if (!primaryFu) {
            for (const auto& fu : out.playbackFeatureUnits) {
                if (fu.hasMasterMute || fu.hasChannelMute) {
                    primaryFu = &fu;
                    break;
                }
            }
        }
        if (primaryFu) {
            out.featureUnitId = primaryFu->id;
            out.hasMasterVolume = primaryFu->hasMasterVolume;
            out.hasChannelVolume = primaryFu->hasChannelVolume;
            out.hasMasterMute = primaryFu->hasMasterMute;
            out.hasChannelMute = primaryFu->hasChannelMute;
        }

        // Resolve UAC2 Clock Source (direct, through Clock Multiplier, or through Clock Selector)
        // Prefer Internal Programmable > Internal > Writable External > any valid clock source so
        // unconnected SPDIF/ADAT external clock pins are never chosen over the internal oscillator.
        if (out.uacVersion == 2) {
            struct ResolvedClock {
                uint8_t sourceId = 0;
                uint8_t selectorId = 0;
                uint8_t selectorPin = 1;
                bool freqWritable = false;
            };

            auto findCsBehind = [&](uint8_t pinTarget, AcClockSourceInfo& outCs) -> bool {
                uint8_t cur = pinTarget;
                std::unordered_set<uint8_t> seen;
                while (cur != 0 && seen.insert(cur).second) {
                    for (const auto& cs : clockSources) {
                        if (cs.id == cur) {
                            outCs = cs;
                            return true;
                        }
                    }
                    bool moved = false;
                    for (const auto& mul : clockMultipliers) {
                        if (mul.id == cur) {
                            cur = mul.sourceId;
                            moved = true;
                            break;
                        }
                    }
                    if (!moved) break;
                }
                return false;
            };

            auto scoreClockSource = [](const AcClockSourceInfo& cs) -> int {
                int s = 0;
                if (cs.isInternalProgrammable()) s += 40;
                else if (cs.isInternalClock()) s += 20;
                if (cs.isFreqWritable()) s += 30;
                return s;
            };

            auto resolveClockEntity = [&](uint8_t startEntity, ResolvedClock& rc) -> bool {
                uint8_t entityId = startEntity;
                std::unordered_set<uint8_t> visitedClock;
                while (entityId != 0 && visitedClock.insert(entityId).second) {
                    for (const auto& cs : clockSources) {
                        if (cs.id == entityId) {
                            rc.sourceId = cs.id;
                            rc.selectorId = 0;
                            rc.selectorPin = 1;
                            rc.freqWritable = cs.isFreqWritable();
                            return true;
                        }
                    }
                    bool steppedMultiplier = false;
                    for (const auto& mul : clockMultipliers) {
                        if (mul.id == entityId) {
                            entityId = mul.sourceId;
                            steppedMultiplier = true;
                            break;
                        }
                    }
                    if (steppedMultiplier) continue;

                    for (const auto& sel : clockSelectors) {
                        if (sel.id == entityId && !sel.pinSourceIds.empty()) {
                            int bestPinScore = -1;
                            size_t bestPinIdx = 0;
                            AcClockSourceInfo bestCs{};
                            bool foundPin = false;
                            for (size_t i = 0; i < sel.pinSourceIds.size(); ++i) {
                                AcClockSourceInfo cs{};
                                if (findCsBehind(sel.pinSourceIds[i], cs)) {
                                    int pinScore = scoreClockSource(cs);
                                    if (!foundPin || pinScore > bestPinScore) {
                                        bestPinScore = pinScore;
                                        bestPinIdx = i;
                                        bestCs = cs;
                                        foundPin = true;
                                    }
                                }
                            }
                            if (foundPin) {
                                rc.selectorId = sel.id;
                                rc.selectorPin = static_cast<uint8_t>(bestPinIdx + 1);
                                rc.sourceId = bestCs.id;
                                rc.freqWritable = bestCs.isFreqWritable();
                                return true;
                            }
                        }
                    }
                    break;
                }
                return false;
            };

            // Attach per-AltSetting clock domain from linked Input Terminal
            for (auto& alt : out.outAltSettings) {
                if (alt.terminalLink == 0) continue;
                for (const auto& it : inputTerminals) {
                    if (it.id == alt.terminalLink) {
                        ResolvedClock rc{};
                        if (resolveClockEntity(it.clockSourceId, rc)) {
                            alt.clockSourceId = rc.sourceId;
                            alt.clockSelectorId = rc.selectorId;
                            alt.clockSelectorPin = rc.selectorPin;
                            alt.clockFreqWritable = rc.freqWritable;
                        }
                        break;
                    }
                }
            }
            // Attach clock domain to AS IN AltSettings (for implicit feedback domain verification)
            for (auto& inAlt : out.inAltSettings) {
                if (inAlt.terminalLink == 0) continue;
                for (const auto& ot : outputTerminals) {
                    if (ot.id == inAlt.terminalLink) {
                        ResolvedClock rc{};
                        if (resolveClockEntity(ot.clockSourceId, rc)) {
                            inAlt.clockSourceId = rc.sourceId;
                        }
                        break;
                    }
                }
                if (inAlt.clockSourceId == 0) {
                    for (const auto& it : inputTerminals) {
                        if (it.id == inAlt.terminalLink) {
                            ResolvedClock rc{};
                            if (resolveClockEntity(it.clockSourceId, rc)) {
                                inAlt.clockSourceId = rc.sourceId;
                            }
                            break;
                        }
                    }
                }
            }

            ResolvedClock devClock{};
            bool clockResolved = false;
            for (const auto& alt : out.outAltSettings) {
                if (alt.clockSourceId != 0) {
                    devClock.sourceId = alt.clockSourceId;
                    devClock.selectorId = alt.clockSelectorId;
                    devClock.selectorPin = alt.clockSelectorPin;
                    devClock.freqWritable = alt.clockFreqWritable;
                    clockResolved = true;
                    break;
                }
            }
            if (!clockResolved) {
                for (const auto& it : inputTerminals) {
                    if (playbackInputTerminals.count(it.id) > 0 && resolveClockEntity(it.clockSourceId, devClock)) {
                        clockResolved = true;
                        break;
                    }
                }
            }
            if (!clockResolved) {
                for (const auto& ot : outputTerminals) {
                    if (ot.terminalType != kTerminalUsbStreaming && resolveClockEntity(ot.clockSourceId, devClock)) {
                        clockResolved = true;
                        break;
                    }
                }
            }
            if (!clockResolved && !clockSources.empty()) {
                const AcClockSourceInfo* best = &clockSources.front();
                int bestS = scoreClockSource(*best);
                for (size_t i = 1; i < clockSources.size(); ++i) {
                    int s = scoreClockSource(clockSources[i]);
                    if (s > bestS) {
                        bestS = s;
                        best = &clockSources[i];
                    }
                }
                devClock.sourceId = best->id;
                devClock.freqWritable = best->isFreqWritable();
                clockResolved = true;
            }
            if (clockResolved) {
                out.clockSourceId = devClock.sourceId;
                out.clockSelectorId = devClock.selectorId;
                out.clockSelectorPin = devClock.selectorPin;
                out.clockFreqWritable = devClock.freqWritable;
            }
        }

        return out;
    }
};

} // namespace

UacParsedDevice parseUacDescriptors(const uint8_t* data, size_t length, uint8_t preferredConfigValue) {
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
                    curCfg.inAsCandidate = true;
                    curCfg.pendingAlt = UacAltSetting{};
                    curCfg.pendingAlt.interfaceNum = intfNum;
                    curCfg.pendingAlt.altSetting = altSet;
                    curCfg.pendingInAlt = UacInAltSetting{};
                    curCfg.pendingInAlt.interfaceNum = intfNum;
                    curCfg.pendingInAlt.altSetting = altSet;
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
                    } else if ((subtype == kAcMixerUnit || subtype == kAcSelectorUnit) && bLen >= 7) {
                        // Reserve mandatory trailing fields (UAC2 Mixer: >=7B tail, Selector: >=2B bmControls+iSelector)
                        const size_t tailBytes = (subtype == kAcMixerUnit) ? 7u : 2u;
                        const size_t maxPins = (bLen > 5u + tailBytes) ? (bLen - 5u - tailBytes) : 0u;
                        AcRoutingUnitInfo ru;
                        ru.id = d[3];
                        uint8_t nrIn = d[4];
                        for (uint8_t i = 0; i < nrIn && static_cast<size_t>(i) < maxPins; ++i) {
                            ru.sourceIds.push_back(d[5 + i]);
                        }
                        curCfg.routingUnits.push_back(std::move(ru));
                    } else if (subtype == kAcEffectUnit && bLen >= 7) {
                        // UAC2 Effect Unit: [3]bUnitID [4..5]wEffectType [6]bSourceID
                        AcRoutingUnitInfo ru;
                        ru.id = d[3];
                        ru.sourceIds.push_back(d[6]);
                        curCfg.routingUnits.push_back(std::move(ru));
                    } else if ((subtype == kAcProcessingUnit || subtype == kAcExtensionUnit) && bLen >= 10) {
                        // UAC2 Processing/Extension Unit: [3]bUnitID [4..5]wType/Code [6]bNrInPins [7..]baSourceID + >=2B tail
                        const size_t maxPins = (bLen > 9u) ? (bLen - 9u) : 0u;
                        AcRoutingUnitInfo ru;
                        ru.id = d[3];
                        uint8_t nrIn = d[6];
                        for (uint8_t i = 0; i < nrIn && static_cast<size_t>(i) < maxPins; ++i) {
                            ru.sourceIds.push_back(d[7 + i]);
                        }
                        curCfg.routingUnits.push_back(std::move(ru));
                    } else if (subtype == kAcFeatureUnit && bLen >= 10) {
                        // UAC2 Feature Unit (Audio 2.0 Table 4-13):
                        // [0]bLength [1]0x24 [2]0x06 [3]bUnitID [4]bSourceID [5..]bmaControls(ch)*4 [end]iFeature
                        UacFeatureUnitSummary fu;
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
                        // UAC2 Clock Selector: [3]bClockID [4]bNrInPins [5..5+p-1]baCSourceID [end-2]bmControls [end-1]iClockSelector
                        // Accept standard (7+p) and quirk firmwares omitting trailing iClockSelector (6+p),
                        // while capping malformed oversized bNrInPins to (bLen - 7) so control/string bytes are never read as pins.
                        AcClockSelectorInfo sel;
                        sel.id = d[3];
                        uint8_t nrPins = d[4];
                        const size_t safeMaxPins = (static_cast<size_t>(5u + nrPins + 1u) == bLen)
                            ? static_cast<size_t>(nrPins)
                            : ((bLen > 7u) ? (bLen - 7u) : 0u);
                        for (uint8_t i = 0; i < nrPins && static_cast<size_t>(i) < safeMaxPins; ++i) {
                            sel.pinSourceIds.push_back(d[5 + i]);
                        }
                        curCfg.clockSelectors.push_back(std::move(sel));
                    } else if (subtype == kAcClockMultiplier && bLen >= 7) {
                        AcClockMultiplierInfo mul;
                        mul.id = d[3];
                        mul.sourceId = d[4];
                        curCfg.clockMultipliers.push_back(mul);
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
                    } else if ((subtype == kAcMixerUnit || subtype == kAcSelectorUnit) && bLen >= 7) {
                        // Reserve mandatory trailing fields (UAC1 Mixer: >=5B tail, Selector: 1B iSelector)
                        const size_t tailBytes = (subtype == kAcMixerUnit) ? 5u : 1u;
                        const size_t maxPins = (bLen > 5u + tailBytes) ? (bLen - 5u - tailBytes) : 0u;
                        AcRoutingUnitInfo ru;
                        ru.id = d[3];
                        uint8_t nrIn = d[4];
                        for (uint8_t i = 0; i < nrIn && static_cast<size_t>(i) < maxPins; ++i) {
                            ru.sourceIds.push_back(d[5 + i]);
                        }
                        curCfg.routingUnits.push_back(std::move(ru));
                    } else if ((subtype == kAcEffectUnit || subtype == kAcProcessingUnit) && bLen >= 10) {
                        // UAC1 Processing (0x07) / Extension (0x08) Unit: [3]bUnitID [4..5]wType [6]bNrInPins [7..]baSourceID + >=2B tail
                        const size_t maxPins = (bLen > 9u) ? (bLen - 9u) : 0u;
                        AcRoutingUnitInfo ru;
                        ru.id = d[3];
                        uint8_t nrIn = d[6];
                        for (uint8_t i = 0; i < nrIn && static_cast<size_t>(i) < maxPins; ++i) {
                            ru.sourceIds.push_back(d[7 + i]);
                        }
                        curCfg.routingUnits.push_back(std::move(ru));
                    } else if (subtype == kAcFeatureUnit && bLen >= 8) {
                        // UAC1 Feature Unit: [3]bUnitID [4]bSourceID [5]bControlSize [6..]bmaControls [end]iFeature
                        UacFeatureUnitSummary fu;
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
            } else if (curIntfIsAs && curCfg.inAsCandidate) {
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
        } else if (bType == kDtEndpoint && bLen >= 7 && curIntfIsAs && curCfg.inAsCandidate) {
            uint8_t epAddr = d[2];
            uint8_t bmAttr = d[3];
            uint16_t rawMaxPkt = readLe16(d + 4);
            uint8_t interval = d[6];
            uint8_t synchAddr = (bLen >= 9) ? d[8] : 0;

            bool isIso = (bmAttr & 0x03u) == 0x01u;
            curCfg.lastEpTarget = ConfigParseState::LastEpTarget::NONE;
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
                        curCfg.lastEpTarget = ConfigParseState::LastEpTarget::OUT_DATA;
                    }
                } else {
                    // Explicit feedback IN endpoint (usageType == 1, or matches bSynchAddress, or small feedback packet 3..8B)
                    uint8_t usageType = static_cast<uint8_t>((bmAttr >> 4) & 0x03u);
                    bool explicitFbTag = (usageType == 1) ||
                                         (curCfg.pendingSynchAddress != 0 && epAddr == curCfg.pendingSynchAddress);
                    bool smallInPacket = (effMaxPkt >= 3 && effMaxPkt <= 8);
                    if (explicitFbTag || (curCfg.pendingAlt.epOutAddress != 0 && smallInPacket)) {
                        if (curCfg.pendingAlt.epFeedbackAddress == 0) {
                            curCfg.pendingAlt.epFeedbackAddress = epAddr;
                            curCfg.pendingAlt.epFeedbackMaxPacket = effMaxPkt;
                            curCfg.pendingAlt.epFeedbackInterval = (interval == 0) ? 1 : interval;
                            curCfg.lastEpTarget = ConfigParseState::LastEpTarget::EXPLICIT_FB;
                        }
                    } else if (smallInPacket) {
                        // Feedback endpoint appeared before OUT endpoint; defer pairing to flushPendingAlt()
                        if (curCfg.pendingSmallInAddr == 0) {
                            curCfg.pendingSmallInAddr = epAddr;
                            curCfg.pendingSmallInMaxPkt = effMaxPkt;
                            curCfg.pendingSmallInInterval = (interval == 0) ? 1 : interval;
                            curCfg.lastEpTarget = ConfigParseState::LastEpTarget::SMALL_IN;
                        }
                    } else if (curCfg.pendingInAlt.epInAddress == 0 && effMaxPkt > 8) {
                        // Audio Streaming IN data endpoint (usable for implicit feedback if validated)
                        curCfg.pendingInAlt.epInAddress = epAddr;
                        curCfg.pendingInAlt.epInMaxPacket = effMaxPkt;
                        curCfg.pendingInAlt.epInInterval = (interval == 0) ? 1 : interval;
                        curCfg.pendingInAlt.epInSyncType = static_cast<uint8_t>((bmAttr >> 2) & 0x03u);
                        curCfg.pendingInAlt.epInUsageType = usageType;
                        curCfg.lastEpTarget = ConfigParseState::LastEpTarget::IN_DATA;
                    }
                }
            }
        } else if (bType == kDtSsEndpointCompanion && bLen >= 6 && curIntfIsAs && curCfg.inAsCandidate) {
            // USB 3.0 SuperSpeed Endpoint Companion: wBytesPerInterval (offset 4..5) is the authoritative per-interval limit
            uint16_t bytesPerInterval = readLe16(d + 4);
            if (bytesPerInterval > 0) {
                curCfg.indicatesHighSpeed = true;
                switch (curCfg.lastEpTarget) {
                    case ConfigParseState::LastEpTarget::OUT_DATA:
                        curCfg.pendingAlt.epOutMaxPacket = bytesPerInterval;
                        break;
                    case ConfigParseState::LastEpTarget::EXPLICIT_FB:
                        curCfg.pendingAlt.epFeedbackMaxPacket = bytesPerInterval;
                        break;
                    case ConfigParseState::LastEpTarget::SMALL_IN:
                        curCfg.pendingSmallInMaxPkt = bytesPerInterval;
                        break;
                    case ConfigParseState::LastEpTarget::IN_DATA:
                        curCfg.pendingInAlt.epInMaxPacket = bytesPerInterval;
                        break;
                    case ConfigParseState::LastEpTarget::NONE:
                        break;
                }
            }
        } else if (bType == kDtCsEndpoint && bLen >= 4 && curIntfIsAs && curCfg.inAsCandidate) {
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

    // When caller specifies the active USB configuration (via GET_CONFIGURATION), strictly use it
    // if it exposes valid UAC PCM interfaces so we never address inactive-configuration interfaces.
    if (preferredConfigValue != 0) {
        for (size_t i = 0; i < configs.size(); ++i) {
            if (configs[i].configValue == preferredConfigValue) {
                return configs[i];
            }
        }
    }

    // Otherwise prefer highest UAC version (first valid wins on tie)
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

IsoUrbPipelineConfig computeIsoUrbPipeline(uint32_t intervalsPerSec) {
    IsoUrbPipelineConfig cfg{};
    if (intervalsPerSec >= 8000u) {
        // High-Speed bInterval=1 (125us): 16 pkts/URB (2ms) x 16 URBs = 32ms total buffer depth
        cfg.packetsPerUrb = 16;
        cfg.numOutUrbs = 16;
    } else if (intervalsPerSec >= 4000u) {
        // High-Speed bInterval=2 (250us): 8 pkts/URB (2ms) x 16 URBs = 32ms
        cfg.packetsPerUrb = 8;
        cfg.numOutUrbs = 16;
    } else if (intervalsPerSec >= 2000u) {
        // High-Speed bInterval=3 (500us): 4 pkts/URB (2ms) x 16 URBs = 32ms
        cfg.packetsPerUrb = 4;
        cfg.numOutUrbs = 16;
    } else if (intervalsPerSec >= 1000u) {
        // Full-Speed / 1ms interval: 4 pkts/URB (4ms) x 8 URBs = 32ms
        cfg.packetsPerUrb = 4;
        cfg.numOutUrbs = 8;
    } else {
        cfg.packetsPerUrb = 2;
        cfg.numOutUrbs = 8;
    }
    return cfg;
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

int findImplicitFeedbackInAlt(
    const UacParsedDevice& device,
    const UacAltSetting& outAlt,
    uint32_t sampleRateHz,
    bool isHighSpeed
) {
    if (outAlt.epOutSyncType != kIsoSyncAsync || outAlt.epFeedbackAddress != 0) {
        return -1;
    }
    const uint8_t outClockId = (outAlt.clockSourceId != 0) ? outAlt.clockSourceId : device.clockSourceId;
    int bestIdx = -1;
    int bestScore = -1;
    for (size_t i = 0; i < device.inAltSettings.size(); ++i) {
        const auto& inAlt = device.inAltSettings[i];
        if (inAlt.interfaceNum == outAlt.interfaceNum) continue;
        if (inAlt.epInAddress == 0 || inAlt.epInMaxPacket <= 8 || inAlt.channels == 0 || inAlt.subslotSize == 0) continue;

        const bool explicitImplicitTag = (inAlt.epInUsageType == 2u);
        // Bandwidth check: never open a 16/48kHz voice microphone endpoint during 96-384kHz playback
        if (sampleRateHz >= 8000u) {
            uint32_t inIntervals = computeIntervalsPerSec(inAlt.epInInterval, isHighSpeed);
            uint32_t strictNominalInBytes = ((sampleRateHz + inIntervals - 1u) / inIntervals) *
                                            static_cast<uint32_t>(inAlt.channels) *
                                            static_cast<uint32_t>(inAlt.subslotSize);
            if (inAlt.epInMaxPacket < strictNominalInBytes) {
                continue;
            }
        }
        // Clock domain check on UAC2: if both endpoints report a clock source, they must share it
        if (device.uacVersion == 2 && outClockId != 0 && inAlt.clockSourceId != 0 && inAlt.clockSourceId != outClockId) {
            continue;
        }
        // Without explicit USB 2.0 Implicit Feedback usage tag (0x20), require matching channel count
        // & interval to avoid mistakenly enabling mono headphone mic interfaces on USB-C dongles.
        if (!explicitImplicitTag) {
            if (inAlt.channels != outAlt.channels || inAlt.epInInterval != outAlt.epOutInterval) {
                continue;
            }
        }

        int score = 0;
        if (explicitImplicitTag) score += 200;
        if (inAlt.epInInterval == outAlt.epOutInterval) score += 100;
        if (inAlt.epInSyncType == kIsoSyncAsync || inAlt.epInSyncType == kIsoSyncSync) score += 30;
        if (inAlt.subslotSize == outAlt.subslotSize) score += 20;
        if (inAlt.channels == outAlt.channels) score += 10;
        if (score > bestScore) {
            bestScore = score;
            bestIdx = static_cast<int>(i);
        }
    }
    return bestIdx;
}

} // namespace breeze::usbdac
