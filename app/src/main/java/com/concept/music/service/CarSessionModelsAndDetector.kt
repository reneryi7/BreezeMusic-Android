package com.concept.music.service

import androidx.compose.runtime.Immutable
import com.concept.music.data.kugou.KugouSigner
import com.google.gson.JsonParser
import com.google.gson.annotations.SerializedName
import java.util.Locale

/**
 * 64-bit 车载座舱专属声学模式（仅在手机端确认连接车机后动态挂载，断开车机后自动无感还原）
 */
enum class CarCabinAcousticMode(
    val label: String,
    val shortBadge: String,
    val subtitle: String,
    val leftItdDelayMs: Float,
    val rightDistanceTrimDb: Float,
    val stageLiftDb: Float,
    val roadNoiseSubBoostDb: Float,
    val doorAntiBoomCutDb: Float,
    val stereoWidthBoost: Float
) {
    DRIVER_SWEET_SPOT(
        label = "主驾皇帝位",
        shortBadge = "主驾居中",
        subtitle = "人声向驾驶位聚拢，行车降噪更清晰，适合单人驾车",
        leftItdDelayMs = 2.25f,
        rightDistanceTrimDb = 1.40f,
        stageLiftDb = 2.60f,
        roadNoiseSubBoostDb = 3.20f,
        doorAntiBoomCutDb = -2.00f,
        stereoWidthBoost = 0.18f
    ),
    FULL_CABIN_SURROUND(
        label = "全车均衡环绕",
        shortBadge = "全车均衡",
        subtitle = "前后排听感对称自然，人声清亮，适合多人同乘",
        leftItdDelayMs = 0f,
        rightDistanceTrimDb = 0f,
        stageLiftDb = 2.40f,
        roadNoiseSubBoostDb = 3.00f,
        doorAntiBoomCutDb = -1.80f,
        stereoWidthBoost = 0.34f
    ),
    CAR_SUBWOOFER(
        label = "车载重低音炮",
        shortBadge = "低音增强",
        subtitle = "增强鼓点与低音弹性，同时减少车门闷响共振",
        leftItdDelayMs = 0f,
        rightDistanceTrimDb = 0f,
        stageLiftDb = 1.80f,
        roadNoiseSubBoostDb = 5.20f,
        doorAntiBoomCutDb = -2.60f,
        stereoWidthBoost = 0.22f
    ),
    DIRECT_BYPASS(
        label = "原车音响直通",
        shortBadge = "原音直通",
        subtitle = "不加额外调音染色，直接交给原厂音响处理",
        leftItdDelayMs = 0f,
        rightDistanceTrimDb = 0f,
        stageLiftDb = 0f,
        roadNoiseSubBoostDb = 0f,
        doorAntiBoomCutDb = 0f,
        stereoWidthBoost = 0f
    )
}

enum class CarConnectionSource(val label: String) {
    NONE("未连接车机"),
    STANDALONE_CAR_UNIT("智能座舱原生直连"),
    PROJECTION_HOST("车联投屏互联"),
    CONFIRMED_BLUETOOTH("车载蓝牙直连"),
    MANUAL_PREVIEW("手动车载预览")
}

enum class CarDeviceClassification {
    @SerializedName("CONFIRMED_CAR")
    CONFIRMED_CAR,

    @SerializedName("IGNORED_NON_CAR")
    IGNORED_NON_CAR
}

/**
 * 蓝牙外设四类智能自动识别类型（无感区分车机、耳机、音箱与手表，各自给出恰当响应）：
 * - CAR_AUDIO：自动进入车载模式（座舱声学 + 导航不打断 + 方向盘直通 + 中控歌词）
 * - HEADPHONE_EARBUD：保持日常音效 + 支持蓝牙耳机自动续播/断开暂停 + 支持蓝牙设备歌词
 * - BLUETOOTH_SPEAKER：保持日常音效 + 默认不突兀自动播放 + 支持带屏音箱蓝牙歌词
 * - WATCH_WEARABLE：静默不抢自动播放、不误弹车机 + 支持手表媒体卡片同步歌词
 */
enum class BluetoothAudioDeviceCategory(
    val label: String,
    val shortLabel: String,
    val description: String
) {
    CAR_AUDIO("车载音响", "车机", "自动开启车载音效、导航不打断与中控歌词"),
    HEADPHONE_EARBUD("蓝牙耳机", "耳机", "保持日常音效、支持插拔控播与蓝牙歌词"),
    BLUETOOTH_SPEAKER("蓝牙音箱", "音箱", "保持日常音效、防止通电误播、支持蓝牙歌词"),
    WATCH_WEARABLE("智能手表 / 手环", "手表", "静默不触发自动播与车载模式")
}

enum class CarInterludeStyle(val label: String, val subtitle: String) {
    BREATHING_NOTES("♪  •••  ♪ 音符呼吸", "超过 5 秒器乐间奏时展示柔和音符，避免屏幕空白"),
    SONG_TITLE_NOTES("♪  歌名  ♪", "超过 5 秒器乐间奏时展示带音符的歌曲原名")
}

@Immutable
data class CarBluetoothDeviceRecord(
    @SerializedName("deviceKey") val deviceKey: String = "",
    @SerializedName("displayName") val displayName: String = "",
    @SerializedName("macAddress") val macAddress: String = "",
    @SerializedName("classification") val classification: CarDeviceClassification = CarDeviceClassification.IGNORED_NON_CAR,
    @SerializedName("preferredCategory") val preferredCategory: BluetoothAudioDeviceCategory? = null,
    @SerializedName("updatedAtMs") val updatedAtMs: Long = System.currentTimeMillis()
) {
    fun resolvedCategory(): BluetoothAudioDeviceCategory {
        preferredCategory?.let { return it }
        return if (classification == CarDeviceClassification.CONFIRMED_CAR) {
            BluetoothAudioDeviceCategory.CAR_AUDIO
        } else {
            BluetoothAudioDeviceCategory.HEADPHONE_EARBUD
        }
    }
}

@Immutable
data class PendingCarPromptCandidate(
    val deviceKey: String,
    val displayName: String,
    val macAddress: String = "",
    val matchedReason: String = ""
)

@Immutable
data class ConnectedBluetoothAudioSink(
    val deviceKey: String,
    val displayName: String,
    val macAddress: String = "",
    val isHardwareCarAudioClass: Boolean = false,
    val deviceCategory: BluetoothAudioDeviceCategory = if (isHardwareCarAudioClass) {
        BluetoothAudioDeviceCategory.CAR_AUDIO
    } else {
        BluetoothAudioDeviceCategory.HEADPHONE_EARBUD
    },
    val isScoOnly: Boolean = false
)

/**
 * 持久化保存上车前的手机日常音效、声道平衡、响度均衡与音频焦点快照：
 * 即使行车途中进程被系统回收或手机重启，下车后再次启动也能 100% 自愈还原日常状态。
 */
@Immutable
data class PreCarEverydaySnapshot(
    @SerializedName("effectEnabled") val effectEnabled: Boolean = false,
    @SerializedName("presetName") val presetName: String = EffectPreset.OFF.name,
    @SerializedName("bassBoost") val bassBoost: Int = 0,
    @SerializedName("bassPunch") val bassPunch: Int = 0,
    @SerializedName("bassCutoffHz") val bassCutoffHz: Int = 60,
    @SerializedName("virt") val virt: Int = 0,
    @SerializedName("depth") val depth: Int = 0,
    @SerializedName("crossfeed") val crossfeed: Int = 0,
    @SerializedName("clarity") val clarity: Int = 0,
    @SerializedName("deEsser") val deEsser: Int = 0,
    @SerializedName("air") val air: Int = 0,
    @SerializedName("warmth") val warmth: Int = 0,
    @SerializedName("transientAttack") val transientAttack: Int = 0,
    @SerializedName("rotSpeed") val rotSpeed: Int = 0,
    @SerializedName("loudness") val loudness: Int = 0,
    @SerializedName("preampDb") val preampDb: Float = 0f,
    @SerializedName("channelBalance") val channelBalance: Float = 0f,
    @SerializedName("antiClip") val antiClip: Boolean = true,
    @SerializedName("eqLoudness") val eqLoudness: Boolean = false,
    @SerializedName("volumeNormalization") val volumeNormalization: Boolean = true,
    @SerializedName("reverbName") val reverbName: String = ReverbMode.NONE.name,
    @SerializedName("reverbWet") val reverbWet: Int = 0,
    @SerializedName("reverbPreDelay") val reverbPreDelay: Int = 0,
    @SerializedName("reverbDamp") val reverbDamp: Int = 0,
    @SerializedName("bandLevels") val bandLevels: List<Int> = listOf(0, 0, 0, 0, 0),
    @SerializedName("tenBandLevels") val tenBandLevels: List<Int> = List(10) { 0 },
    @SerializedName("tenBandQFactors") val tenBandQFactors: List<Float> = AudioEffectManager.DEFAULT_TEN_BAND_Q,
    @SerializedName("tenBandCenterHz") val tenBandCenterHz: List<Float> = AudioEffectManager.DEFAULT_TEN_BAND_HZ,
    @SerializedName("tenBandFilterTypeNames") val tenBandFilterTypeNames: List<String> = List(10) { PeqFilterType.PEAK.name },
    @SerializedName("highPassCutoffHz") val highPassCutoffHz: Int = 0,
    @SerializedName("lowPassCutoffHz") val lowPassCutoffHz: Int = 20000,
    @SerializedName("audioFocusModeName") val audioFocusModeName: String = AudioFocusMode.EXCLUSIVE.name
)

@Immutable
data class CarInterconnectState(
    val featureEnabled: Boolean = true,
    val isCarModeActive: Boolean = false,
    val activeConnectionSource: CarConnectionSource = CarConnectionSource.NONE,
    val activeCarDeviceName: String = "",
    val activeBluetoothDeviceName: String = "",
    val activeBluetoothCategory: BluetoothAudioDeviceCategory? = null,
    val manualPreviewActive: Boolean = false,
    val pendingPromptCandidate: PendingCarPromptCandidate? = null,
    val currentBluetoothSinks: List<ConnectedBluetoothAudioSink> = emptyList(),
    val pairedBluetoothDevices: List<ConnectedBluetoothAudioSink> = emptyList(),
    val knownDevices: List<CarBluetoothDeviceRecord> = emptyList(),
    val cabinAcousticMode: CarCabinAcousticMode = CarCabinAcousticMode.DRIVER_SWEET_SPOT,
    val smartNavDuckingEnabled: Boolean = true,
    val navDuckingTargetGain: Float = 0.28f,
    val navSpectralDuckingEnabled: Boolean = true,
    val carBluetoothLyricEnabled: Boolean = true,
    val carInterludeStyle: CarInterludeStyle = CarInterludeStyle.BREATHING_NOTES,
    val carLyricOffsetMs: Long = -250L,
    val autoPlayOnCarConnect: Boolean = false,
    val steeringWheelZeroLatencyEnabled: Boolean = true
) {
    val confirmedCarCount: Int
        get() = knownDevices.count { it.classification == CarDeviceClassification.CONFIRMED_CAR }
}

private val CAR_WORD_SPLIT_REGEX = Regex("[^a-z0-9\\u4e00-\\u9fa5]+")
private val MAC_ADDRESS_REGEX = Regex("^([0-9A-F]{2}:){5}[0-9A-F]{2}$")

// 智能手表/手环词库（最高优先级防误判）
private val WATCH_WEARABLE_KEYWORDS = listOf(
    "watch", "band", "mi band", "smartwatch", "garmin", "fitbit", "amazfit",
    "gt 2", "gt 3", "gt 4", "gt 5", "gt2", "gt3", "gt4", "gt5",
    "手表", "手环", "腕表", "eyewear", "智能眼镜"
)

// 蓝牙音箱/家庭音响词库（防止误当车机或通电突兀自动播）
private val SPEAKER_KEYWORDS = listOf(
    "speaker", "soundbar", "soundlink", "sound joy", "sound x", "homepod", "echo dot",
    "jbl", "marshall", "harman", "kardon", "bose sound", "sonos", "b&o", "beosound", "beoplay",
    "小爱音箱", "小爱同学", "天猫精灵", "小度", "音箱", "音响", "低音炮"
)

// 明确的耳机/个人穿戴设备排除词库（优先排除，绝不误判车机）
private val HEADPHONE_EXCLUSION_KEYWORDS = listOf(
    "airpods", "earpods", "galaxy buds", "buds pro", "buds2", "buds3", "buds fe", "buds live",
    "freebuds", "freelace", "enco", "flipbuds", "redmi buds", "xiaomi buds", "vivo tws", "iqoo tws",
    "wh-1000x", "wf-1000x", "linkbuds", "wi-1000x", "ult wear",
    "quietcomfort", "bose qc", "bose 700", "soundwear",
    "beats", "powerbeats", "solo3", "solo4", "studio3", "studio pro",
    "sennheiser", "momentum", "accentum", "shokz", "aftershokz", "openrun", "openfit", "openswim",
    "nothing ear", "cmf buds", "edifier", "漫步者", "jabra", "anker", "soundcore", "space a40", "liberty ",
    "fiio", "moondrop", "水月雨", "hiby", "shure", "akg ", "marshall major", "marshall minor", "marshall motif",
    "headphone", "earphone", "earbud", "headset", "neckband", "耳机", "骨传导"
)

// 高纯度主流原厂车机、后装中控与车载蓝牙模块特征词库（已剔除容易误伤家用音箱的宽泛词如 huawei / mini / sync）
private val CAR_BLUETOOTH_KEYWORDS = listOf(
    "car audio", "car multimedia", "car bt", "carkit", "car kit", "carplay", "my car", "my_car", "my-car",
    "handsfree", "hands-free", "hft", "uconnect", "ford sync", "mylink", "intellilink", "entune", "carwings",
    "mb bluetooth", "mercedes", "bmw", "mini cooper", "audi", "vw ", "volkswagen", "porsche", "skoda",
    "toyota", "lexus", "honda", "acura", "nissan", "infiniti", "mazda", "subaru", "mitsubishi", "suzuki",
    "tesla", "byd", "dilink", "仰望", "腾势", "denza", "方程豹",
    "geely", "吉利", "lynk", "领克", "zeekr", "极氪", "flyme auto", "polestar", "volvo",
    "xiaomi su", "xiaomi yu", "小米汽车", "huawei hicar", "huawei car", "hicar", "aito", "问界", "智界", "享界", "尊界", "harmonyos cockpit",
    "li auto", "理想", "nio", "蔚来", "onvo", "乐道", "xpeng", "小鹏", "leapmotor", "零跑", "avatr", "阿维塔", "deepal", "深蓝",
    "changan", "长安", "gac", "广汽", "aion", "埃安", "trumpchi", "传祺", "chery", "奇瑞", "icar", "星途", "捷途",
    "haval", "哈弗", "tank", "坦克", "wey", "魏牌", "ora", "欧拉", "great wall", "roewe", "荣威", "mg ", "名爵",
    "hongqi", "红旗", "voyah", "岚图", "im motors", "智己", "arcfox", "极狐", "baic", "wuling", "五菱", "baojun", "宝骏",
    "ford", "lincoln", "chevrolet", "buick", "cadillac", "jeep", "dodge", "hyundai", "kia", "genesis",
    "peugeot", "citroen", "renault", "land rover", "jaguar", "maserati", "alfa romeo",
    "pioneer", "kenwood", "alpine", "jvc ", "sony xav", "车载", "车机", "行车", "汽车"
)

internal fun classifyBluetoothDeviceCategoryImpl(
    displayName: String,
    isHardwareCarAudioClass: Boolean = false,
    isHardwareSpeakerClass: Boolean = false,
    isHardwareWatchClass: Boolean = false,
    isScoOnly: Boolean = false
): Pair<BluetoothAudioDeviceCategory, String> {
    val normalized = displayName.trim().lowercase(Locale.ROOT)
    // 1. 穿戴/手表优先判定（防手表误自动播放/误判车机）
    if (isHardwareWatchClass || WATCH_WEARABLE_KEYWORDS.any { normalized.contains(it) }) {
        return BluetoothAudioDeviceCategory.WATCH_WEARABLE to "智能穿戴设备"
    }
    if (isScoOnly && !isHardwareCarAudioClass) {
        return BluetoothAudioDeviceCategory.WATCH_WEARABLE to "仅通话信道外设"
    }
    // 2. 明确耳机词库（除非硬件码严格为 AUDIO_VIDEO_CAR_AUDIO）
    if (!isHardwareCarAudioClass && HEADPHONE_EXCLUSION_KEYWORDS.any { normalized.contains(it) }) {
        return BluetoothAudioDeviceCategory.HEADPHONE_EARBUD to "蓝牙耳机"
    }
    // 3. 明确音箱词库（如 HUAWEI Sound Joy / HomePod mini / JBL）
    if (!isHardwareCarAudioClass && SPEAKER_KEYWORDS.any { normalized.contains(it) }) {
        return BluetoothAudioDeviceCategory.BLUETOOTH_SPEAKER to "蓝牙音箱"
    }
    // 4. 硬件严格车机类别码（AUDIO_VIDEO_CAR_AUDIO / TYPE_BUS）
    if (isHardwareCarAudioClass) {
        return BluetoothAudioDeviceCategory.CAR_AUDIO to "车载音响硬件"
    }
    // 5. 高纯度车机名称/词根匹配
    if (normalized.isNotBlank()) {
        val wordTokens = normalized.split(CAR_WORD_SPLIT_REGEX).filter { it.isNotBlank() }
        if ("car" in wordTokens || "auto" in wordTokens || "vehicle" in wordTokens || "multimedia" in wordTokens) {
            return BluetoothAudioDeviceCategory.CAR_AUDIO to "车载蓝牙特征"
        }
        val matchedBrand = CAR_BLUETOOTH_KEYWORDS.firstOrNull { kw -> normalized.contains(kw) }
        if (matchedBrand != null) {
            return BluetoothAudioDeviceCategory.CAR_AUDIO to "车型/车机 ($matchedBrand)"
        }
    }
    // 6. 硬件音箱类别码
    if (isHardwareSpeakerClass) {
        return BluetoothAudioDeviceCategory.BLUETOOTH_SPEAKER to "蓝牙音箱硬件"
    }
    // 7. 其余标准媒体蓝牙设备默认归为蓝牙耳机（保守不打扰，支持手动一键切换）
    return BluetoothAudioDeviceCategory.HEADPHONE_EARBUD to "通用蓝牙音频"
}

internal fun CarSessionManager.isSuspectedCarDeviceImpl(
    displayName: String,
    isHardwareCarAudioClass: Boolean = false
): Pair<Boolean, String> {
    val (cat, reason) = classifyBluetoothDeviceCategoryImpl(
        displayName = displayName,
        isHardwareCarAudioClass = isHardwareCarAudioClass
    )
    return if (cat == BluetoothAudioDeviceCategory.CAR_AUDIO) true to reason else false to ""
}

internal fun CarSessionManager.normalizeDeviceKeyImpl(macAddress: String?, displayName: String): String {
    val cleanMac = macAddress?.trim()?.uppercase(Locale.ROOT).orEmpty()
    if (MAC_ADDRESS_REGEX.matches(cleanMac) && cleanMac != "02:00:00:00:00:00") {
        return "MAC|$cleanMac"
    }
    return "NAME|${displayName.trim().lowercase(Locale.ROOT)}"
}

internal fun CarSessionManager.matchesDeviceRecord(record: CarBluetoothDeviceRecord, sink: ConnectedBluetoothAudioSink): Boolean {
    if (record.deviceKey == sink.deviceKey) return true
    if (record.macAddress.isNotBlank() && sink.macAddress.isNotBlank() &&
        record.macAddress.equals(sink.macAddress, ignoreCase = true)
    ) {
        return true
    }
    val recName = record.displayName.trim().lowercase(Locale.ROOT)
    val sinkName = sink.displayName.trim().lowercase(Locale.ROOT)
    return recName.isNotBlank() && recName == sinkName
}

internal fun CarSessionManager.sanitizeKnownDeviceRecord(rec: CarBluetoothDeviceRecord?): CarBluetoothDeviceRecord? {
    if (rec == null) return null
    val rawKey = (rec.deviceKey as String?)?.trim().orEmpty()
    val rawName = (rec.displayName as String?)?.trim().orEmpty()
    val rawMac = (rec.macAddress as String?)?.trim().orEmpty()
    @Suppress("USELESS_ELVIS")
    val rawClass: CarDeviceClassification = rec.classification ?: return null
    val resolvedKey = rawKey.ifBlank {
        if (rawMac.isBlank() && rawName.isBlank()) return null
        normalizeDeviceKey(rawMac, rawName)
    }
    return CarBluetoothDeviceRecord(
        deviceKey = resolvedKey,
        displayName = rawName.ifBlank { rawMac.ifBlank { "车载蓝牙设备" } },
        macAddress = rawMac,
        classification = rawClass,
        preferredCategory = rec.preferredCategory,
        updatedAtMs = if (rec.updatedAtMs > 0L) rec.updatedAtMs else System.currentTimeMillis()
    )
}

internal fun CarSessionManager.isValidEverydaySnapshotJson(rawJson: String?): Boolean {
    if (rawJson.isNullOrBlank()) return false
    return runCatching {
        val root = JsonParser.parseString(rawJson)
        if (!root.isJsonObject) return@runCatching false
        val obj = root.asJsonObject
        // 必须同时存在规范字段键，彻底拦截旧版混淆包残留的 a..F 字段 JSON，避免用默认值误覆写用户日常音效
        obj.has("presetName") && obj.has("audioFocusModeName") && obj.has("tenBandLevels")
    }.getOrDefault(false)
}

internal fun CarSessionManager.parseValidEverydaySnapshot(rawJson: String?): PreCarEverydaySnapshot? {
    if (!isValidEverydaySnapshotJson(rawJson)) return null
    val snapshot = runCatching {
        KugouSigner.gson.fromJson(rawJson, PreCarEverydaySnapshot::class.java)
    }.getOrNull() ?: return null
    return snapshot.takeIf { isValidEverydaySnapshot(it) }
}

internal fun CarSessionManager.isValidEverydaySnapshot(snapshot: PreCarEverydaySnapshot?): Boolean {
    if (snapshot == null) return false
    val presetName = snapshot.presetName as String?
    val reverbName = snapshot.reverbName as String?
    val focusName = snapshot.audioFocusModeName as String?
    val tenBands = snapshot.tenBandLevels as List<*>?
    return !presetName.isNullOrBlank() &&
        !reverbName.isNullOrBlank() &&
        !focusName.isNullOrBlank() &&
        tenBands != null
}
