package com.concept.music.service.usb

import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class UacFeatureUnitModel(
    val id: Int,
    val sourceId: Int,
    val hasMasterVolume: Boolean,
    val hasChannelVolume: Boolean,
    val hasMasterMute: Boolean,
    val hasChannelMute: Boolean
)

data class UacAltSettingModel(
    val interfaceNum: Int,
    val altSetting: Int,
    val channels: Int,
    val subslotSize: Int,
    val bitResolution: Int,
    val terminalLink: Int,
    val epOutAddress: Int,
    val epOutMaxPacket: Int,
    val epOutInterval: Int,
    val epOutSyncType: Int,
    val epFeedbackAddress: Int = 0,
    val epFeedbackMaxPacket: Int = 0,
    val epFeedbackInterval: Int = 1,
    val uac1HasSamFreqCtrl: Boolean = false,
    val uac1SampleRates: List<Int> = emptyList(),
    val clockSourceId: Int = 0,
    val clockSelectorId: Int = 0,
    val clockSelectorPin: Int = 1,
    val clockFreqWritable: Boolean = false
)

data class UacInAltSettingModel(
    val interfaceNum: Int,
    val altSetting: Int,
    val channels: Int,
    val subslotSize: Int,
    val bitResolution: Int,
    val epInAddress: Int,
    val epInMaxPacket: Int,
    val epInInterval: Int,
    val epInSyncType: Int,
    val terminalLink: Int = 0,
    val clockSourceId: Int = 0,
    val epInUsageType: Int = 0
)

data class IsoUrbPipelineModel(
    val packetsPerUrb: Int,
    val numOutUrbs: Int
)

data class UacParsedDescriptorModel(
    val uacVersion: Int = 0,
    val configValue: Int = 1,
    val acInterface: Int = 0,
    val clockSourceId: Int = 0,
    val clockSelectorId: Int = 0,
    val clockSelectorPin: Int = 1,
    val clockFreqWritable: Boolean = false,
    val featureUnitId: Int = 0,
    val hasMasterVolume: Boolean = false,
    val hasChannelVolume: Boolean = false,
    val hasMasterMute: Boolean = false,
    val hasChannelMute: Boolean = false,
    val descriptorIndicatesHighSpeed: Boolean = false,
    val descriptorIndicatesFullSpeed: Boolean = false,
    val playbackFeatureUnits: List<UacFeatureUnitModel> = emptyList(),
    val outAltSettings: List<UacAltSettingModel> = emptyList(),
    val inAltSettings: List<UacInAltSettingModel> = emptyList()
) {
    val isValid: Boolean get() = (uacVersion == 1 || uacVersion == 2) && outAltSettings.isNotEmpty()
}

/**
 * 纯 Kotlin 可单测 UAC1/UAC2 核心算法与防炸耳安全策略模块（与 C++17 原生引擎算法严格镜像一致）：
 * - UAC1 / UAC2 原始 USB 描述符字节流解析（含 Clock Source 0x0A、Feature Unit 0x06、AS AltSetting、异步反馈端点）；
 * - UAC2 CS_SAM_FREQ_CONTROL Layout 3 RANGE 采样率解析；
 * - 采样率/位深/带宽最优 AltSetting 匹配算法；
 * - 24-bit Float → Int24 无损恢复与 3B / 4B MSB-aligned 打包；
 * - 硬件音量感知 dB 曲线映射与首次接管防炸耳安全上限计算；
 * - 异步反馈端点 16.16 (High-Speed) / 10.14 (Full-Speed) 速率解析与 ±2% 异常值钳位。
 */
object UacDescriptorModel {

    const val ISO_SYNC_ASYNC = 1
    const val ISO_SYNC_ADAPTIVE = 2
    const val ISO_SYNC_SYNC = 3

    /** 首次接管硬件音量时的默认防炸耳安全上限（-12.0 dB，约满幅 25% 电压幅值） */
    const val DEFAULT_SAFE_INITIAL_CEILING_DB = -12.0

    /** 感知音量曲线有效最小动态下限（dB），避免极宽范围 (-128 dB) 下滑块前半程几乎无声 */
    private const val PERCEPTUAL_MIN_FLOOR_DB = -60.0

    private val STANDARD_AUDIO_RATES = intArrayOf(
        8_000, 11_025, 16_000, 22_050, 32_000, 44_100, 48_000,
        88_200, 96_000, 176_400, 192_000, 352_800, 384_000, 705_600, 768_000
    )

    private fun u8(data: ByteArray, idx: Int): Int = data[idx].toInt() and 0xFF
    private fun le16(data: ByteArray, idx: Int): Int = u8(data, idx) or (u8(data, idx + 1) shl 8)
    private fun le24(data: ByteArray, idx: Int): Int =
        u8(data, idx) or (u8(data, idx + 1) shl 8) or (u8(data, idx + 2) shl 16)
    private fun le32(data: ByteArray, idx: Int): Long =
        u8(data, idx).toLong() or
            (u8(data, idx + 1).toLong() shl 8) or
            (u8(data, idx + 2).toLong() shl 16) or
            (u8(data, idx + 3).toLong() shl 24)
    private fun leN(data: ByteArray, idx: Int, n: Int): Long {
        var acc = 0L
        val cnt = n.coerceIn(1, 4)
        for (i in 0 until cnt) {
            acc = acc or (u8(data, idx + i).toLong() shl (i * 8))
        }
        return acc
    }

    fun parseRawDescriptors(data: ByteArray, preferredConfigValue: Int = 0): UacParsedDescriptorModel {
        if (data.size < 9) return UacParsedDescriptorModel()

        data class InTerm(val id: Int, val type: Int, val clockId: Int)
        data class OutTerm(val id: Int, val type: Int, val sourceId: Int, val clockId: Int)
        data class RouteUnit(val id: Int, val sources: List<Int>)
        data class FeatUnit(
            val id: Int,
            val sourceId: Int,
            val masterVol: Boolean,
            val chVol: Boolean,
            val masterMute: Boolean,
            val chMute: Boolean
        )
        data class ClockSrc(val id: Int, val attributes: Int, val controls: Int) {
            val writable: Boolean get() = (controls and 0x03) == 0x03
            val isInternal: Boolean get() = (attributes and 0x03) != 0
            val isInternalProg: Boolean get() = (attributes and 0x03) == 0x03
        }
        data class ClockSel(val id: Int, val pins: List<Int>)
        data class ClockMul(val id: Int, val sourceId: Int)
        data class ResolvedClock(val sourceId: Int, val selectorId: Int, val selectorPin: Int, val writable: Boolean)

        class PendingAlt {
            var active = false
            var isPcm = false
            var intf = 0
            var alt = 0
            var ch = 0
            var subslot = 0
            var bits = 0
            var termLink = 0
            var epOut = 0
            var epOutMaxPkt = 0
            var epOutInterval = 1
            var epOutSync = 0
            var epFb = 0
            var epFbMaxPkt = 0
            var epFbInterval = 1
            var epIn = 0
            var epInMaxPkt = 0
            var epInInterval = 1
            var epInSync = 0
            var epInUsage = 0
            var smallInAddr = 0
            var smallInMaxPkt = 0
            var smallInInterval = 1
            var synchAddr = 0
            var lastEpTarget = 0 // 1=OUT, 2=FB, 3=IN, 4=SMALL_IN
            var uac1SamCtrl = false
            val uac1Rates = mutableListOf<Int>()
        }

        val configs = mutableListOf<UacParsedDescriptorModel>()

        var inConfig = false
        var configValue = 1
        var hasAc = false
        var uacVersion = 0
        var acIntf = 0
        var indicatesHs = false
        var indicatesFs = false
        var curIntfIsAc = false
        var curIntfIsAs = false
        var curIntfVer = 0

        val inTerms = mutableListOf<InTerm>()
        val outTerms = mutableListOf<OutTerm>()
        val routeUnits = mutableListOf<RouteUnit>()
        val featUnits = mutableListOf<FeatUnit>()
        val clockSources = mutableListOf<ClockSrc>()
        val clockSelectors = mutableListOf<ClockSel>()
        val clockMultipliers = mutableListOf<ClockMul>()
        val altSettings = mutableListOf<UacAltSettingModel>()
        val inAltSettings = mutableListOf<UacInAltSettingModel>()
        var pending = PendingAlt()

        fun flushPending() {
            if (pending.active && pending.isPcm && pending.alt > 0 &&
                pending.ch in 1..8 && pending.subslot in setOf(2, 3, 4)
            ) {
                val effBits = if (pending.bits == 0 || pending.bits > pending.subslot * 8) {
                    pending.subslot * 8
                } else pending.bits
                if (pending.epOut != 0 && pending.epFb == 0 && pending.smallInAddr != 0) {
                    pending.epFb = pending.smallInAddr
                    pending.epFbMaxPkt = pending.smallInMaxPkt
                    pending.epFbInterval = pending.smallInInterval
                }
                if (pending.epOut != 0) {
                    if (pending.epFbMaxPkt == 4) indicatesHs = true
                    else if (pending.epFbMaxPkt == 3) indicatesFs = true
                    altSettings += UacAltSettingModel(
                        interfaceNum = pending.intf,
                        altSetting = pending.alt,
                        channels = pending.ch,
                        subslotSize = pending.subslot,
                        bitResolution = effBits,
                        terminalLink = pending.termLink,
                        epOutAddress = pending.epOut,
                        epOutMaxPacket = pending.epOutMaxPkt,
                        epOutInterval = pending.epOutInterval.coerceAtLeast(1),
                        epOutSyncType = pending.epOutSync,
                        epFeedbackAddress = pending.epFb,
                        epFeedbackMaxPacket = pending.epFbMaxPkt,
                        epFeedbackInterval = pending.epFbInterval.coerceAtLeast(1),
                        uac1HasSamFreqCtrl = pending.uac1SamCtrl,
                        uac1SampleRates = pending.uac1Rates.distinct().sorted()
                    )
                } else if (pending.epIn != 0 && pending.epInMaxPkt > 8) {
                    inAltSettings += UacInAltSettingModel(
                        interfaceNum = pending.intf,
                        altSetting = pending.alt,
                        channels = pending.ch,
                        subslotSize = pending.subslot,
                        bitResolution = effBits,
                        epInAddress = pending.epIn,
                        epInMaxPacket = pending.epInMaxPkt,
                        epInInterval = pending.epInInterval.coerceAtLeast(1),
                        epInSyncType = pending.epInSync,
                        terminalLink = pending.termLink,
                        epInUsageType = pending.epInUsage
                    )
                }
            }
            pending = PendingAlt()
        }

        fun finalizeConfig() {
            if (!inConfig) return
            flushPending()
            if ((uacVersion == 1 || uacVersion == 2) && altSettings.isNotEmpty()) {
                val playbackInIds = altSettings.mapNotNull { it.terminalLink.takeIf { id -> id != 0 } }.toMutableSet()
                if (playbackInIds.isEmpty()) {
                    inTerms.filter { it.type == 0x0101 }.forEach { playbackInIds += it.id }
                }

                // 记忆化逐支路精确可达性判定：严禁把 Mixer/Selector 上的麦克风侧音 FU 误收进播放链路导致 0 dB 啸叫
                val reachMemo = HashMap<Int, Int>() // 1=visiting, 2=reachable, 3=unreachable
                fun canReachPlaybackInput(entityId: Int): Boolean {
                    if (entityId == 0) return false
                    if (entityId in playbackInIds) return true
                    val cached = reachMemo[entityId]
                    if (cached != null) return cached == 2
                    reachMemo[entityId] = 1
                    val fu = featUnits.firstOrNull { it.id == entityId }
                    if (fu != null) {
                        val ok = canReachPlaybackInput(fu.sourceId)
                        reachMemo[entityId] = if (ok) 2 else 3
                        return ok
                    }
                    val ru = routeUnits.firstOrNull { it.id == entityId }
                    if (ru != null) {
                        val ok = ru.sources.any { canReachPlaybackInput(it) }
                        reachMemo[entityId] = if (ok) 2 else 3
                        return ok
                    }
                    reachMemo[entityId] = 3
                    return false
                }

                val collectedFus = mutableListOf<FeatUnit>()
                fun collectFeaturesOnPath(startId: Int) {
                    if (!canReachPlaybackInput(startId)) return
                    val stack = ArrayDeque<Int>()
                    val visited = HashSet<Int>()
                    stack.addLast(startId)
                    while (stack.isNotEmpty()) {
                        val cur = stack.removeLast()
                        if (cur == 0 || !visited.add(cur)) continue
                        if (cur in playbackInIds) continue
                        val fu = featUnits.firstOrNull { it.id == cur }
                        if (fu != null) {
                            if (canReachPlaybackInput(fu.sourceId)) {
                                if (collectedFus.none { it.id == fu.id }) collectedFus += fu
                                stack.addLast(fu.sourceId)
                            }
                            continue
                        }
                        routeUnits.firstOrNull { it.id == cur }?.sources?.asReversed()?.forEach { src ->
                            if (canReachPlaybackInput(src)) stack.addLast(src)
                        }
                    }
                }

                outTerms.filter { it.type != 0x0101 }.forEach { collectFeaturesOnPath(it.sourceId) }
                if (collectedFus.isEmpty()) {
                    featUnits.filter { it.sourceId in playbackInIds }.forEach { collectedFus += it }
                }

                val chosenFu = collectedFus.firstOrNull { it.masterVol || it.chVol }
                    ?: collectedFus.firstOrNull { it.masterMute || it.chMute }

                var csId = 0
                var selId = 0
                var selPin = 1
                var csWritable = false
                var resolvedOutAlts = altSettings.toList()
                var resolvedInAlts = inAltSettings.toList()
                if (uacVersion == 2) {
                    fun scoreClock(cs: ClockSrc): Int {
                        var s = 0
                        if (cs.isInternalProg) s += 40
                        else if (cs.isInternal) s += 20
                        if (cs.writable) s += 30
                        return s
                    }
                    fun findCsBehind(pinEntity: Int): ClockSrc? {
                        var cur = pinEntity
                        val seen = HashSet<Int>()
                        while (cur != 0 && seen.add(cur)) {
                            clockSources.firstOrNull { it.id == cur }?.let { return it }
                            val mul = clockMultipliers.firstOrNull { it.id == cur } ?: break
                            cur = mul.sourceId
                        }
                        return null
                    }
                    fun resolveClock(startEntity: Int): ResolvedClock? {
                        var entityId = startEntity
                        val seen = HashSet<Int>()
                        while (entityId != 0 && seen.add(entityId)) {
                            clockSources.firstOrNull { it.id == entityId }?.let {
                                return ResolvedClock(it.id, 0, 1, it.writable)
                            }
                            val mul = clockMultipliers.firstOrNull { it.id == entityId }
                            if (mul != null) {
                                entityId = mul.sourceId
                                continue
                            }
                            clockSelectors.firstOrNull { it.id == entityId }?.let { sel ->
                                var bestPinIdx = -1
                                var bestScore = -1
                                var bestCs: ClockSrc? = null
                                sel.pins.forEachIndexed { idx, pinSrc ->
                                    val cs = findCsBehind(pinSrc)
                                    if (cs != null) {
                                        val sc = scoreClock(cs)
                                        if (sc > bestScore) {
                                            bestScore = sc
                                            bestPinIdx = idx
                                            bestCs = cs
                                        }
                                    }
                                }
                                bestCs?.let { cs ->
                                    return ResolvedClock(cs.id, sel.id, bestPinIdx + 1, cs.writable)
                                }
                            }
                            break
                        }
                        return null
                    }

                    resolvedOutAlts = resolvedOutAlts.map { alt ->
                        val it = inTerms.firstOrNull { it.id == alt.terminalLink }
                        val rc = it?.let { resolveClock(it.clockId) }
                        if (rc != null) {
                            alt.copy(
                                clockSourceId = rc.sourceId,
                                clockSelectorId = rc.selectorId,
                                clockSelectorPin = rc.selectorPin,
                                clockFreqWritable = rc.writable
                            )
                        } else alt
                    }
                    resolvedInAlts = resolvedInAlts.map { inAlt ->
                        val ot = outTerms.firstOrNull { it.id == inAlt.terminalLink }
                        val rc = ot?.let { resolveClock(it.clockId) }
                            ?: inTerms.firstOrNull { it.id == inAlt.terminalLink }?.let { resolveClock(it.clockId) }
                        if (rc != null) inAlt.copy(clockSourceId = rc.sourceId) else inAlt
                    }

                    val devRc = resolvedOutAlts.firstOrNull { it.clockSourceId != 0 }?.let {
                        ResolvedClock(it.clockSourceId, it.clockSelectorId, it.clockSelectorPin, it.clockFreqWritable)
                    } ?: inTerms.firstOrNull { it.id in playbackInIds }?.let { resolveClock(it.clockId) }
                        ?: outTerms.firstOrNull { it.type != 0x0101 }?.let { resolveClock(it.clockId) }
                        ?: clockSources.maxByOrNull { scoreClock(it) }?.let { ResolvedClock(it.id, 0, 1, it.writable) }
                    if (devRc != null) {
                        csId = devRc.sourceId
                        selId = devRc.selectorId
                        selPin = devRc.selectorPin
                        csWritable = devRc.writable
                    }
                }

                configs += UacParsedDescriptorModel(
                    uacVersion = uacVersion,
                    configValue = configValue,
                    acInterface = acIntf,
                    clockSourceId = csId,
                    clockSelectorId = selId,
                    clockSelectorPin = selPin,
                    clockFreqWritable = csWritable,
                    featureUnitId = chosenFu?.id ?: 0,
                    hasMasterVolume = chosenFu?.masterVol == true,
                    hasChannelVolume = chosenFu?.chVol == true,
                    hasMasterMute = chosenFu?.masterMute == true,
                    hasChannelMute = chosenFu?.chMute == true,
                    descriptorIndicatesHighSpeed = indicatesHs,
                    descriptorIndicatesFullSpeed = !indicatesHs && indicatesFs,
                    playbackFeatureUnits = collectedFus.map {
                        UacFeatureUnitModel(
                            id = it.id,
                            sourceId = it.sourceId,
                            hasMasterVolume = it.masterVol,
                            hasChannelVolume = it.chVol,
                            hasMasterMute = it.masterMute,
                            hasChannelMute = it.chMute
                        )
                    },
                    outAltSettings = resolvedOutAlts,
                    inAltSettings = resolvedInAlts
                )
            }
            inTerms.clear()
            outTerms.clear()
            routeUnits.clear()
            featUnits.clear()
            clockSources.clear()
            clockSelectors.clear()
            clockMultipliers.clear()
            altSettings.clear()
            inAltSettings.clear()
            configValue = 1
            hasAc = false
            uacVersion = 0
            acIntf = 0
            indicatesHs = false
            indicatesFs = false
            curIntfIsAc = false
            curIntfIsAs = false
            curIntfVer = 0
        }

        var off = 0
        while (off + 2 <= data.size) {
            val bLen = u8(data, off)
            val bType = u8(data, off + 1)
            if (bLen < 2 || off + bLen > data.size) break

            when (bType) {
                0x02 -> if (bLen >= 9) { // CONFIGURATION
                    finalizeConfig()
                    inConfig = true
                    configValue = u8(data, off + 5)
                }
                0x04 -> if (bLen >= 9) { // INTERFACE
                    if (!inConfig) inConfig = true
                    flushPending()
                    val intfNum = u8(data, off + 2)
                    val altSet = u8(data, off + 3)
                    val cls = u8(data, off + 5)
                    val sub = u8(data, off + 6)
                    val proto = u8(data, off + 7)
                    curIntfIsAc = cls == 0x01 && sub == 0x01
                    curIntfIsAs = cls == 0x01 && sub == 0x02
                    if (curIntfIsAc) {
                        val ver = if (proto == 0x20) 2 else 1
                        curIntfVer = ver
                        if (!hasAc || ver > uacVersion) {
                            hasAc = true
                            uacVersion = ver
                            acIntf = intfNum
                        }
                    } else if (curIntfIsAs) {
                        val ver = if (proto == 0x20) 2 else if (uacVersion != 0) uacVersion else 1
                        curIntfVer = ver
                        if (uacVersion == 0) uacVersion = ver
                        if (altSet > 0) {
                            pending = PendingAlt().apply {
                                active = true
                                intf = intfNum
                                alt = altSet
                            }
                        }
                    } else {
                        curIntfVer = 0
                    }
                }
                0x24 -> if (bLen >= 3) { // CS_INTERFACE
                    val subtype = u8(data, off + 2)
                    if (curIntfIsAc) {
                        if (curIntfVer == 2) {
                            when {
                                subtype == 0x02 && bLen >= 17 ->
                                    inTerms += InTerm(u8(data, off + 3), le16(data, off + 4), u8(data, off + 7))
                                subtype == 0x03 && bLen >= 12 ->
                                    outTerms += OutTerm(u8(data, off + 3), le16(data, off + 4), u8(data, off + 7), u8(data, off + 8))
                                (subtype == 0x04 || subtype == 0x05) && bLen >= 7 -> {
                                    val tailBytes = if (subtype == 0x04) 7 else 2
                                    val maxPins = (bLen - 5 - tailBytes).coerceAtLeast(0)
                                    val nrIn = u8(data, off + 4).coerceAtMost(maxPins)
                                    val srcs = (0 until nrIn).map { i -> u8(data, off + 5 + i) }
                                    routeUnits += RouteUnit(u8(data, off + 3), srcs)
                                }
                                subtype == 0x07 && bLen >= 7 -> {
                                    // UAC2 Effect Unit
                                    routeUnits += RouteUnit(u8(data, off + 3), listOf(u8(data, off + 6)))
                                }
                                (subtype == 0x08 || subtype == 0x09) && bLen >= 10 -> {
                                    // UAC2 Processing / Extension Unit (reserve >=2B trailing fields)
                                    val maxPins = (bLen - 9).coerceAtLeast(0)
                                    val nrIn = u8(data, off + 6).coerceAtMost(maxPins)
                                    val srcs = (0 until nrIn).map { i -> u8(data, off + 7 + i) }
                                    routeUnits += RouteUnit(u8(data, off + 3), srcs)
                                }
                                subtype == 0x06 && bLen >= 10 -> {
                                    val entries = (bLen - 6) / 4
                                    var mMute = false; var mVol = false; var cMute = false; var cVol = false
                                    if (entries >= 1) {
                                        val c0 = le32(data, off + 5)
                                        mMute = (c0 and 0x03L) == 0x03L
                                        mVol = ((c0 shr 2) and 0x03L) == 0x03L
                                    }
                                    if (entries >= 3) {
                                        val c1 = le32(data, off + 9)
                                        val c2 = le32(data, off + 13)
                                        cMute = ((c1 and 0x03L) == 0x03L) && ((c2 and 0x03L) == 0x03L)
                                        cVol = (((c1 shr 2) and 0x03L) == 0x03L) && (((c2 shr 2) and 0x03L) == 0x03L)
                                    }
                                    featUnits += FeatUnit(u8(data, off + 3), u8(data, off + 4), mVol, cVol, mMute, cMute)
                                }
                                subtype == 0x0A && bLen >= 8 ->
                                    clockSources += ClockSrc(u8(data, off + 3), u8(data, off + 4), u8(data, off + 5))
                                subtype == 0x0B && bLen >= 7 -> {
                                    val rawPins = u8(data, off + 4)
                                    val safeMaxPins = if (5 + rawPins + 1 == bLen) rawPins else (bLen - 7).coerceAtLeast(0)
                                    val nPins = rawPins.coerceAtMost(safeMaxPins)
                                    val pins = (0 until nPins).map { i -> u8(data, off + 5 + i) }
                                    clockSelectors += ClockSel(u8(data, off + 3), pins)
                                }
                                subtype == 0x0C && bLen >= 7 -> {
                                    clockMultipliers += ClockMul(u8(data, off + 3), u8(data, off + 4))
                                }
                            }
                        } else {
                            when {
                                subtype == 0x02 && bLen >= 12 ->
                                    inTerms += InTerm(u8(data, off + 3), le16(data, off + 4), 0)
                                subtype == 0x03 && bLen >= 9 ->
                                    outTerms += OutTerm(u8(data, off + 3), le16(data, off + 4), u8(data, off + 7), 0)
                                (subtype == 0x04 || subtype == 0x05) && bLen >= 7 -> {
                                    val tailBytes = if (subtype == 0x04) 5 else 1
                                    val maxPins = (bLen - 5 - tailBytes).coerceAtLeast(0)
                                    val nrIn = u8(data, off + 4).coerceAtMost(maxPins)
                                    val srcs = (0 until nrIn).map { i -> u8(data, off + 5 + i) }
                                    routeUnits += RouteUnit(u8(data, off + 3), srcs)
                                }
                                (subtype == 0x07 || subtype == 0x08) && bLen >= 10 -> {
                                    val maxPins = (bLen - 9).coerceAtLeast(0)
                                    val nrIn = u8(data, off + 6).coerceAtMost(maxPins)
                                    val srcs = (0 until nrIn).map { i -> u8(data, off + 7 + i) }
                                    routeUnits += RouteUnit(u8(data, off + 3), srcs)
                                }
                                subtype == 0x06 && bLen >= 8 -> {
                                    val ctrlSize = u8(data, off + 5)
                                    if (ctrlSize in 1..4 && bLen >= 7 + ctrlSize) {
                                        val entries = (bLen - 7) / ctrlSize
                                        var mMute = false; var mVol = false; var cMute = false; var cVol = false
                                        if (entries >= 1) {
                                            val c0 = leN(data, off + 6, ctrlSize)
                                            mMute = (c0 and 0x01L) != 0L
                                            mVol = (c0 and 0x02L) != 0L
                                        }
                                        if (entries >= 3) {
                                            val c1 = leN(data, off + 6 + ctrlSize, ctrlSize)
                                            val c2 = leN(data, off + 6 + ctrlSize * 2, ctrlSize)
                                            cMute = ((c1 and 0x01L) != 0L) && ((c2 and 0x01L) != 0L)
                                            cVol = ((c1 and 0x02L) != 0L) && ((c2 and 0x02L) != 0L)
                                        }
                                        featUnits += FeatUnit(u8(data, off + 3), u8(data, off + 4), mVol, cVol, mMute, cMute)
                                    }
                                }
                            }
                        }
                    } else if (curIntfIsAs && pending.active) {
                        if (curIntfVer == 2) {
                            if (subtype == 0x01 && bLen >= 16) {
                                pending.termLink = u8(data, off + 3)
                                val fmtType = u8(data, off + 5)
                                val bmFormats = le32(data, off + 6)
                                pending.ch = u8(data, off + 10)
                                pending.isPcm = fmtType == 1 && (bmFormats and 0x01L) != 0L
                            } else if (subtype == 0x02 && bLen >= 6 && u8(data, off + 3) == 1) {
                                pending.subslot = u8(data, off + 4)
                                pending.bits = u8(data, off + 5)
                            }
                        } else {
                            if (subtype == 0x01 && bLen >= 7) {
                                pending.termLink = u8(data, off + 3)
                                pending.isPcm = le16(data, off + 5) == 0x0001
                            } else if (subtype == 0x02 && bLen >= 8 && u8(data, off + 3) == 1) {
                                pending.ch = u8(data, off + 4)
                                pending.subslot = u8(data, off + 5)
                                pending.bits = u8(data, off + 6)
                                val samType = u8(data, off + 7)
                                pending.uac1Rates.clear()
                                if (samType == 0 && bLen >= 14) {
                                    val minHz = le24(data, off + 8)
                                    val maxHz = le24(data, off + 11)
                                    STANDARD_AUDIO_RATES.filter { it in minHz..maxHz }.forEach { pending.uac1Rates += it }
                                } else {
                                    for (i in 0 until samType) {
                                        val pos = 8 + i * 3
                                        if (pos + 3 > bLen) break
                                        val hz = le24(data, off + pos)
                                        if (hz in 8_000..768_000) pending.uac1Rates += hz
                                    }
                                }
                            }
                        }
                    }
                }
                0x05 -> if (bLen >= 7 && curIntfIsAs && pending.active) { // ENDPOINT
                    val epAddr = u8(data, off + 2)
                    val bmAttr = u8(data, off + 3)
                    val rawMaxPkt = le16(data, off + 4)
                    val interval = u8(data, off + 6)
                    val synchAddr = if (bLen >= 9) u8(data, off + 8) else 0
                    pending.lastEpTarget = 0
                    if ((bmAttr and 0x03) == 0x01) {
                        val baseMax = rawMaxPkt and 0x07FF
                        val extraTx = (rawMaxPkt shr 11) and 0x03
                        val effMax = baseMax * (1 + extraTx)
                        if (extraTx > 0 || baseMax > 1023) indicatesHs = true
                        if ((epAddr and 0x80) == 0) {
                            if (pending.epOut == 0) {
                                pending.epOut = epAddr
                                pending.epOutMaxPkt = effMax
                                pending.epOutInterval = interval.coerceAtLeast(1)
                                pending.epOutSync = (bmAttr shr 2) and 0x03
                                pending.synchAddr = synchAddr
                                pending.lastEpTarget = 1
                            }
                        } else {
                            val usageType = (bmAttr shr 4) and 0x03
                            val explicitFb = usageType == 1 ||
                                (pending.synchAddr != 0 && epAddr == pending.synchAddr)
                            val smallIn = effMax in 3..8
                            if (explicitFb || (pending.epOut != 0 && smallIn)) {
                                if (pending.epFb == 0) {
                                    pending.epFb = epAddr
                                    pending.epFbMaxPkt = effMax
                                    pending.epFbInterval = interval.coerceAtLeast(1)
                                    pending.lastEpTarget = 2
                                }
                            } else if (smallIn) {
                                if (pending.smallInAddr == 0) {
                                    pending.smallInAddr = epAddr
                                    pending.smallInMaxPkt = effMax
                                    pending.smallInInterval = interval.coerceAtLeast(1)
                                    pending.lastEpTarget = 4
                                }
                            } else if (pending.epIn == 0 && effMax > 8) {
                                pending.epIn = epAddr
                                pending.epInMaxPkt = effMax
                                pending.epInInterval = interval.coerceAtLeast(1)
                                pending.epInSync = (bmAttr shr 2) and 0x03
                                pending.epInUsage = usageType
                                pending.lastEpTarget = 3
                            }
                        }
                    }
                }
                0x30 -> if (bLen >= 6 && curIntfIsAs && pending.active) { // SS_ENDPOINT_COMPANION
                    val bytesPerInterval = le16(data, off + 4)
                    if (bytesPerInterval > 0) {
                        indicatesHs = true
                        when (pending.lastEpTarget) {
                            1 -> pending.epOutMaxPkt = bytesPerInterval
                            2 -> pending.epFbMaxPkt = bytesPerInterval
                            3 -> pending.epInMaxPkt = bytesPerInterval
                            4 -> pending.smallInMaxPkt = bytesPerInterval
                        }
                    }
                }
                0x25 -> if (bLen >= 4 && curIntfIsAs && pending.active && curIntfVer == 1 && u8(data, off + 2) == 0x01) {
                    pending.uac1SamCtrl = (u8(data, off + 3) and 0x01) != 0
                }
            }
            off += bLen
        }

        finalizeConfig()
        if (preferredConfigValue != 0) {
            configs.firstOrNull { it.configValue == preferredConfigValue }?.let { return it }
        }
        return configs.maxByOrNull { it.uacVersion } ?: UacParsedDescriptorModel()
    }

    fun parseUac2SampleRateRange(data: ByteArray): List<Int> {
        if (data.size < 2) return emptyList()
        val numSubRanges = le16(data, 0)
        val rates = mutableListOf<Int>()
        var pos = 2
        for (i in 0 until numSubRanges) {
            if (pos + 12 > data.size) break
            val minHz = le32(data, pos)
            val maxHz = le32(data, pos + 4)
            val resHz = le32(data, pos + 8)
            pos += 12
            if (minHz < 8_000L || maxHz < minHz || minHz > 768_000L) continue
            if (minHz == maxHz || resHz == 0L) {
                rates += minHz.toInt()
                if (maxHz != minHz && maxHz <= 768_000L) rates += maxHz.toInt()
            } else {
                var added = false
                for (r in STANDARD_AUDIO_RATES) {
                    val rl = r.toLong()
                    if (rl in minHz..maxHz && ((rl - minHz) % resHz == 0L)) {
                        rates += r
                        added = true
                    }
                }
                if (!added) {
                    rates += minHz.toInt()
                    if (maxHz <= 768_000L) rates += maxHz.toInt()
                }
            }
        }
        return rates.distinct().sorted()
    }

    fun computeIntervalsPerSec(bInterval: Int, isHighSpeed: Boolean): Int {
        val clamped = bInterval.coerceIn(1, 16)
        val shift = clamped - 1
        val base = if (isHighSpeed) 8_000 else 1_000
        return (base ushr shift).coerceAtLeast(1)
    }

    /**
     * 与 C++ `computeIsoUrbPipeline()` 严格镜像：动态规划 32–40ms 总深度 ISO URB 管线，
     * 防止高通/小米 HyperOS 大小核调度抖动下 8ms 浅管线触发 `COMP_RING_UNDERRUN` 静音锁死。
     */
    fun computeIsoUrbPipeline(intervalsPerSec: Int): IsoUrbPipelineModel = when {
        intervalsPerSec >= 8_000 -> IsoUrbPipelineModel(packetsPerUrb = 16, numOutUrbs = 16)
        intervalsPerSec >= 4_000 -> IsoUrbPipelineModel(packetsPerUrb = 8, numOutUrbs = 16)
        intervalsPerSec >= 2_000 -> IsoUrbPipelineModel(packetsPerUrb = 4, numOutUrbs = 16)
        intervalsPerSec >= 1_000 -> IsoUrbPipelineModel(packetsPerUrb = 4, numOutUrbs = 8)
        else -> IsoUrbPipelineModel(packetsPerUrb = 2, numOutUrbs = 8)
    }

    fun findImplicitFeedbackInAlt(
        device: UacParsedDescriptorModel,
        outAlt: UacAltSettingModel,
        sampleRateHz: Int = 0,
        isHighSpeed: Boolean = true
    ): UacInAltSettingModel? {
        if (outAlt.epOutSyncType != ISO_SYNC_ASYNC || outAlt.epFeedbackAddress != 0) return null
        val outClockId = outAlt.clockSourceId.takeIf { it != 0 } ?: device.clockSourceId
        return device.inAltSettings
            .filter { inAlt ->
                if (inAlt.interfaceNum == outAlt.interfaceNum ||
                    inAlt.epInAddress == 0 ||
                    inAlt.epInMaxPacket <= 8 ||
                    inAlt.channels <= 0 ||
                    inAlt.subslotSize <= 0
                ) {
                    return@filter false
                }
                val explicitImplicit = inAlt.epInUsageType == 2
                if (sampleRateHz >= 8_000) {
                    val inIntervals = computeIntervalsPerSec(inAlt.epInInterval, isHighSpeed)
                    val strictNominal = ((sampleRateHz + inIntervals - 1) / inIntervals) * inAlt.channels * inAlt.subslotSize
                    if (inAlt.epInMaxPacket < strictNominal) return@filter false
                }
                if (device.uacVersion == 2 && outClockId != 0 && inAlt.clockSourceId != 0 && inAlt.clockSourceId != outClockId) {
                    return@filter false
                }
                if (!explicitImplicit && (inAlt.channels != outAlt.channels || inAlt.epInInterval != outAlt.epOutInterval)) {
                    return@filter false
                }
                true
            }
            .maxByOrNull { inAlt ->
                var score = 0
                if (inAlt.epInUsageType == 2) score += 200
                if (inAlt.epInInterval == outAlt.epOutInterval) score += 100
                if (inAlt.epInSyncType == ISO_SYNC_ASYNC || inAlt.epInSyncType == ISO_SYNC_SYNC) score += 30
                if (inAlt.subslotSize == outAlt.subslotSize) score += 20
                if (inAlt.channels == outAlt.channels) score += 10
                score
            }
    }

    fun requiredBitDepthForNativeEncoding(nativeEncoding: Int): Int = when (nativeEncoding) {
        UsbDacNativeBridge.ENC_PCM_16 -> 16
        UsbDacNativeBridge.ENC_PCM_24, UsbDacNativeBridge.ENC_PCM_FLOAT -> 24
        UsbDacNativeBridge.ENC_PCM_32 -> 32
        else -> 16
    }

    fun selectBestAltSetting(
        device: UacParsedDescriptorModel,
        sampleRateHz: Int,
        nativeEncoding: Int,
        inputChannels: Int,
        isHighSpeed: Boolean
    ): UacAltSettingModel? {
        if (device.outAltSettings.isEmpty() || sampleRateHz < 8_000) return null
        val targetBits = requiredBitDepthForNativeEncoding(nativeEncoding)
        val targetCh = if (inputChannels <= 2) 2 else inputChannels

        var best: UacAltSettingModel? = null
        var bestScore = Long.MIN_VALUE

        for (alt in device.outAltSettings) {
            if (device.uacVersion == 1 && alt.uac1SampleRates.isNotEmpty() && sampleRateHz !in alt.uac1SampleRates) {
                continue
            }
            val intervals = computeIntervalsPerSec(alt.epOutInterval, isHighSpeed)
            val strictNominal = ((sampleRateHz + intervals - 1) / intervals) * alt.channels * alt.subslotSize
            val paddedNominal = (((sampleRateHz + intervals - 1) / intervals) + 1) * alt.channels * alt.subslotSize
            if (alt.epOutMaxPacket < strictNominal) continue

            var score = 0L
            score += when {
                alt.channels == targetCh -> 100_000L
                alt.channels == 2 -> 90_000L
                alt.channels > targetCh -> 20_000L - alt.channels * 500L
                else -> -50_000L
            }
            if (alt.bitResolution >= targetBits) {
                score += 50_000L - (alt.bitResolution - targetBits) * 40L
                if (alt.bitResolution == 24 && alt.subslotSize == 4 && isHighSpeed) score += 25L
            } else {
                score += alt.bitResolution * 500L
            }
            if (alt.epOutSyncType == ISO_SYNC_ASYNC) {
                score += 4_000L
                if (alt.epFeedbackAddress != 0) score += 1_500L
            } else if (alt.epOutSyncType == ISO_SYNC_ADAPTIVE) {
                score += 1_000L
            }
            if (alt.epOutMaxPacket >= paddedNominal) score += 800L
            if (targetBits == 16 && alt.subslotSize == 2) score += 300L

            if (score > bestScore) {
                bestScore = score
                best = alt
            }
        }
        return best
    }

    /**
     * 无损恢复 FFmpeg 24-bit Float PCM (`s24 / 8388608.0f`) 为精确 24-bit 有符号整数（`[-8388608, 8388607]`）。
     */
    fun packFloatSampleToInt24(sample: Float): Int {
        if (!sample.isFinite()) return 0
        val q = (sample.toDouble() * 8_388_608.0).roundToLong()
        return q.coerceIn(-8_388_608L, 8_388_607L).toInt()
    }

    /**
     * 将 24-bit 有符号样本按 USB Audio 2.0 规范打包为 3 字节紧凑 LE 或 4 字节 MSB 左对齐 LE（低 8 位补零）。
     */
    fun packInt24ToSubslotBytes(sample24: Int, subslotBytes: Int): ByteArray {
        val clamped = sample24.coerceIn(-8_388_608, 8_388_607)
        return when (subslotBytes) {
            3 -> byteArrayOf(
                (clamped and 0xFF).toByte(),
                ((clamped shr 8) and 0xFF).toByte(),
                ((clamped shr 16) and 0xFF).toByte()
            )
            4 -> {
                val msb32 = clamped shl 8
                byteArrayOf(
                    (msb32 and 0xFF).toByte(),
                    ((msb32 shr 8) and 0xFF).toByte(),
                    ((msb32 shr 16) and 0xFF).toByte(),
                    ((msb32 shr 24) and 0xFF).toByte()
                )
            }
            else -> {
                val s16 = (clamped shr 8).coerceIn(-32768, 32767)
                byteArrayOf((s16 and 0xFF).toByte(), ((s16 shr 8) and 0xFF).toByte())
            }
        }
    }

    /**
     * 将归一化音量 (`0f..1f`) 映射为感知对数 dB 曲线并按 DAC `resUnit256Db` 步进对齐（单位 `1/256 dB`）。
     */
    fun percentToUnit256Db(
        percent: Float,
        minUnit256Db: Int,
        maxUnit256Db: Int,
        resUnit256Db: Int
    ): Int {
        if (maxUnit256Db <= minUnit256Db) return maxUnit256Db
        val p = if (percent.isFinite()) percent.coerceIn(0f, 1f) else 0f
        if (p <= 0.0001f) return minUnit256Db
        if (p >= 0.9999f) return maxUnit256Db

        val minDb = minUnit256Db / 256.0
        val maxDb = maxUnit256Db / 256.0
        val effectiveFloorDb = maxOf(minDb, minOf(maxDb - 6.0, PERCEPTUAL_MIN_FLOOR_DB))
        // 感知平滑指数曲线：令 50% 落在约 -16 dB 左右，低音量段细腻、高音量段无突跳
        val curved = p.toDouble().pow(0.55)
        val targetDb = effectiveFloorDb + (maxDb - effectiveFloorDb) * curved
        val rawUnits = (targetDb * 256.0).roundToInt().coerceIn(minUnit256Db, maxUnit256Db)
        return snapToVolumeResolution(rawUnits, minUnit256Db, maxUnit256Db, resUnit256Db)
    }

    fun unit256DbToPercent(
        unit256Db: Int,
        minUnit256Db: Int,
        maxUnit256Db: Int
    ): Float {
        if (maxUnit256Db <= minUnit256Db) return 1f
        if (unit256Db <= minUnit256Db) return 0f
        if (unit256Db >= maxUnit256Db) return 1f
        val minDb = minUnit256Db / 256.0
        val maxDb = maxUnit256Db / 256.0
        val effectiveFloorDb = maxOf(minDb, minOf(maxDb - 6.0, PERCEPTUAL_MIN_FLOOR_DB))
        val curDb = (unit256Db / 256.0).coerceIn(effectiveFloorDb, maxDb)
        val span = (maxDb - effectiveFloorDb).coerceAtLeast(0.1)
        val curved = ((curDb - effectiveFloorDb) / span).coerceIn(0.0, 1.0)
        return curved.pow(1.0 / 0.55).toFloat().coerceIn(0f, 1f)
    }

    fun snapToVolumeResolution(
        rawUnit256Db: Int,
        minUnit256Db: Int,
        maxUnit256Db: Int,
        resUnit256Db: Int
    ): Int {
        val clamped = rawUnit256Db.coerceIn(minUnit256Db, maxUnit256Db)
        val step = resUnit256Db.coerceAtLeast(1)
        if (step <= 1) return clamped
        val offset = clamped - minUnit256Db
        val snapped = minUnit256Db + ((offset + step / 2) / step) * step
        return snapped.coerceIn(minUnit256Db, maxUnit256Db)
    }

    /**
     * 防炸耳首次接管初始音量计算：
     * - 未开启「0 dB 满幅直出锁定」时，按当前系统媒体音量比例映射，并严格施加安全上限（默认不超过 -12.0 dB）；
     * - 开启「0 dB 满幅直出锁定」时，直接锁定 DAC `0 dB`（或硬件最大不增益档位）。
     */
    fun computeSafeInitialHardwareVolumeUnit256Db(
        systemVolumeFraction: Float,
        minUnit256Db: Int,
        maxUnit256Db: Int,
        resUnit256Db: Int,
        fixedFullScale: Boolean,
        safetyCeilingDb: Double = DEFAULT_SAFE_INITIAL_CEILING_DB
    ): Int {
        if (maxUnit256Db <= minUnit256Db) return maxUnit256Db
        if (fixedFullScale) {
            val zeroDbUnits = 0.coerceIn(minUnit256Db, maxUnit256Db)
            return snapToVolumeResolution(zeroDbUnits, minUnit256Db, maxUnit256Db, resUnit256Db)
        }
        val mapped = percentToUnit256Db(systemVolumeFraction, minUnit256Db, maxUnit256Db, resUnit256Db)
        val ceilingUnits = (safetyCeilingDb * 256.0).roundToInt().coerceIn(minUnit256Db, maxUnit256Db)
        val capped = minOf(mapped, ceilingUnits)
        return snapToVolumeResolution(capped, minUnit256Db, maxUnit256Db, resUnit256Db)
    }

    fun formatUnit256DbLabel(unit256Db: Int): String {
        val db = unit256Db / 256.0
        val clean = if (abs(db) < 0.05) 0.0 else db
        return String.format(Locale.US, "%.1f dB", clean)
    }

    /**
     * 解析异步反馈端点载荷（High-Speed 16.16 4字节 / Full-Speed 10.14 3字节），
     * 并执行 ±2% 合法范围钳位校验，防止错误固件包引起时钟失步爆音。
     * 返回校验通过的 16.16 定点每间隔样本数，非法值返回 `null`。
     */
    fun parseAsyncFeedbackRateFp(
        payload: ByteArray,
        isHighSpeed: Boolean,
        sampleRateHz: Int,
        bInterval: Int
    ): Int? {
        if (sampleRateHz < 8_000 || payload.size < 3) return null
        val intervalsPerSec = computeIntervalsPerSec(bInterval, isHighSpeed)
        val nominalFp = ((sampleRateHz.toLong() shl 16) + (intervalsPerSec.toLong() / 2L)) / intervalsPerSec.toLong()
        val minFp = (nominalFp * 98L) / 100L
        val maxFp = (nominalFp * 102L) / 100L
        val intervalMul = 1L shl (bInterval.coerceIn(1, 7) - 1)

        val candidate: Long = if (isHighSpeed && payload.size >= 4) {
            val raw1616 = le32(payload, 0)
            val perInterval = raw1616 * intervalMul
            val fromPerMsFrame = (raw1616 * intervalMul) ushr 3
            when {
                perInterval in minFp..maxFp -> perInterval
                raw1616 in minFp..maxFp -> raw1616
                fromPerMsFrame in minFp..maxFp -> fromPerMsFrame
                else -> return null
            }
        } else {
            val raw1014 = le24(payload, 0).toLong()
            val as1616PerMs = raw1014 shl 2
            val scaled = if (isHighSpeed) ((as1616PerMs * intervalMul) ushr 3) else (as1616PerMs * intervalMul)
            when {
                scaled in minFp..maxFp -> scaled
                as1616PerMs in minFp..maxFp -> as1616PerMs
                else -> return null
            }
        }
        return candidate.toInt()
    }
}
