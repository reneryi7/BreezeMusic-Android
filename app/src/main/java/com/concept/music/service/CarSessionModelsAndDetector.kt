package com.concept.music.service

import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.media.AudioDeviceInfo
import androidx.compose.runtime.Immutable
import com.concept.music.data.kugou.KugouSigner
import com.google.gson.JsonParser
import com.google.gson.annotations.SerializedName
import java.util.Locale

/**
 * 车载座舱专属声学模式（仅在手机端确认连接车机后动态挂载，断开车机后自动无感还原）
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
        shortBadge = "主驾皇帝位",
        subtitle = "专为左舵驾驶位调校，让人声稳居仪表台正前方，并柔和补偿行车胎噪",
        leftItdDelayMs = 2.25f,
        rightDistanceTrimDb = 1.40f,
        stageLiftDb = 2.60f,
        roadNoiseSubBoostDb = 3.20f,
        doorAntiBoomCutDb = -2.00f,
        stereoWidthBoost = 0.18f
    ),
    FULL_CABIN_SURROUND(
        label = "全车均衡环绕",
        shortBadge = "全车环绕",
        subtitle = "前后排均衡宽广听感，柔和补偿行车路噪，适合多人同乘",
        leftItdDelayMs = 0f,
        rightDistanceTrimDb = 0f,
        stageLiftDb = 2.40f,
        roadNoiseSubBoostDb = 3.00f,
        doorAntiBoomCutDb = -1.80f,
        stereoWidthBoost = 0.34f
    ),
    CAR_SUBWOOFER(
        label = "车载重低音炮",
        shortBadge = "重低音炮",
        subtitle = "增强鼓点与低音下潜弹性，同时减少车门内饰板闷响共振",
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
        subtitle = "不做额外声场修饰，直接由原车音响系统原生输出",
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
 * 蓝牙音频外设多维自动识别分类：
 * 结合 BluetoothClass 精确硬件类别码、AudioDeviceInfo LE Audio 路由类型与多维词库自动区分 4 类设备及兜底未知外设。
 */
enum class BluetoothDeviceCategory(
    val label: String,
    val badgeText: String
) {
    HEADPHONE("蓝牙耳机", "耳机"),
    SPEAKER("蓝牙音箱", "音箱"),
    WATCH_WEARABLE("手表 / 穿戴", "手表"),
    CAR_HEAD_UNIT("车载蓝牙", "车机"),
    UNKNOWN_PERIPHERAL("普通蓝牙外设", "普通外设")
}

@Immutable
data class BluetoothDeviceClassificationResult(
    val category: BluetoothDeviceCategory,
    val reason: String = ""
)

enum class CarInterludeStyle(val label: String, val subtitle: String) {
    BREATHING_NOTES("♪  •••  ♪ 音符呼吸", "超过 5 秒纯音乐间奏时显示灵动音符，避免车机屏幕空白"),
    SONG_TITLE_NOTES("♪  歌名  ♪", "超过 5 秒纯音乐间奏时显示带音符的歌曲原名")
}

@Immutable
data class CarBluetoothDeviceRecord(
    @SerializedName("deviceKey") val deviceKey: String = "",
    @SerializedName("displayName") val displayName: String = "",
    @SerializedName("macAddress") val macAddress: String = "",
    @SerializedName("classification") val classification: CarDeviceClassification = CarDeviceClassification.IGNORED_NON_CAR,
    @SerializedName("updatedAtMs") val updatedAtMs: Long = System.currentTimeMillis()
)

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
    val bluetoothDeviceClass: Int? = null,
    val audioDeviceType: Int? = null,
    val detectedCategory: BluetoothDeviceCategory = classifyBluetoothDeviceInternal(
        displayName = displayName,
        isHardwareCarAudioClass = isHardwareCarAudioClass,
        bluetoothDeviceClass = bluetoothDeviceClass,
        audioDeviceType = audioDeviceType
    ).category,
    val detectedReason: String = classifyBluetoothDeviceInternal(
        displayName = displayName,
        isHardwareCarAudioClass = isHardwareCarAudioClass,
        bluetoothDeviceClass = bluetoothDeviceClass,
        audioDeviceType = audioDeviceType
    ).reason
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
    @SerializedName("audioFocusModeName") val audioFocusModeName: String = AudioFocusMode.EXCLUSIVE.name,
    @SerializedName("activeSourceTypeName") val activeSourceTypeName: String? = null,
    @SerializedName("activeOfficialEffectJson") val activeOfficialEffectJson: String? = null,
    @SerializedName("activeCustomEffectId") val activeCustomEffectId: String? = null,
    @SerializedName("irsWetMix") val irsWetMix: Int? = null
)

@Immutable
data class CarInterconnectState(
    val featureEnabled: Boolean = true,
    val isCarModeActive: Boolean = false,
    val activeConnectionSource: CarConnectionSource = CarConnectionSource.NONE,
    val activeCarDeviceName: String = "",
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

// 1. 明确的手表/穿戴类型特征词
private val WATCH_EXCLUSION_KEYWORDS = listOf(
    "apple watch", "galaxy watch", "huawei watch", "oppo watch", "xiaomi watch", "redmi watch",
    "pixel watch", "oneplus watch", "vivo watch", "honor watch", "smart watch", "smartwatch",
    "mi band", "huawei band", "oppo band", "redmi band", "smart band", "smartband",
    "amazfit", "garmin", "fitbit", "coros", "suunto", "ticwatch", "小天才",
    "watch", "手表", "手环", "穿戴"
)

// 2. 明确的耳机类型名词（优先于音箱/品牌词，确保“漫步者耳机”“JBL 耳机”“车载蓝牙耳机”精准归类耳机）
private val HEADPHONE_EXPLICIT_NOUN_KEYWORDS = listOf(
    "headphone", "earphone", "earbud", "headset", "neckband", "耳机", "耳麦", "骨传导", "挂耳"
)

// 3. 明确的音箱类型名词（优先于耳机品牌词，确保“漫步者音箱”“Sony Speaker”精准归类音箱）
private val SPEAKER_EXPLICIT_NOUN_KEYWORDS = listOf(
    "speaker", "soundbar", "音箱", "喇叭", "回音壁"
)

// 4. 明确的耳机品牌/型号词库
private val HEADPHONE_BRAND_MODEL_KEYWORDS = listOf(
    "airpods", "earpods", "galaxy buds", "buds pro", "buds2", "buds3", "buds fe", "buds live", "buds air",
    "freebuds", "freelace", "freeclip", "enco", "flipbuds", "redmi buds", "xiaomi buds", "mi buds",
    "vivo tws", "iqoo tws", "oneplus buds", "realme buds", "honor earbuds", "pixel buds",
    "wh-1000x", "wf-1000x", "wh-ch", "wf-c", "linkbuds", "wi-1000x", "ult wear", "inzone buds",
    "quietcomfort", "bose qc", "bose 700", "soundwear",
    "beats", "powerbeats", "solo3", "solo4", "studio3", "studio pro", "studio buds", "beats fit",
    "sennheiser", "momentum", "accentum", "shokz", "aftershokz", "openrun", "openfit", "openswim", "opencomm",
    "nothing ear", "cmf buds", "lollipods", "edifier", "漫步者", "jabra",
    "jbl tune", "jbl live", "jbl tour", "jbl wave", "jbl endurance", "jbl reflect", "jbl quantum",
    "soundcore liberty", "soundcore space", "soundcore life", "space a40", "liberty ",
    "marshall major", "marshall minor", "marshall motif", "marshall monitor",
    "b&o beoplay", "beoplay ex", "beoplay hx", "beoplay h9", "beoplay",
    "fiio", "moondrop", "水月雨", "hiby", "shure", "akg ", "audio-technica", "铁三角", "qcy", "baseus", "倍思",
    "soundcore", "anker"
)

// 5. 明确的音箱品牌/型号词库（补全常见国内外蓝牙音箱，绝不误判为车机）
private val SPEAKER_BRAND_MODEL_KEYWORDS = listOf(
    "soundcore motion", "soundcore boom", "soundcore flare", "soundcore rave",
    "jbl", "harman", "哈曼", "b&o", "beosound", "beolit", "bang & olufsen",
    "sonos", "marshall", "homepod", "sound x", "sound joy", "huawei sound",
    "小爱", "xiaoai", "小度", "xiaodu", "天猫精灵", "tmall genie", "小布音箱", "小艺音箱",
    "soundlink", "bose s1", "bose home", "srs-xb", "srs-xg", "srs-xe", "ult field",
    "echo dot", "echo studio", "echo show", "google home", "nest audio", "nest mini",
    "megaboom", "wonderboom", "ue boom", "tribit", "devialet", "帝瓦雷", "klipsch", "zeppelin", "音响"
)

// 6. 精确收紧的原厂车机、后装中控与车载蓝牙特征词库
// 已移除易误伤音箱/耳机的泛化词："huawei" / "mini " / "handsfree" / "hands-free" / "sync"
// 短字母车企缩写改为词边界匹配（见 CAR_BRAND_WORD_TOKENS），避免 "audio" 命中 "audi"、"nokia" 命中 "kia" 等子串误判
private val CAR_BLUETOOTH_KEYWORDS = listOf(
    "car audio", "car multimedia", "car bt", "carkit", "car kit", "carplay", "my car", "my_car", "my-car",
    "uconnect", "ford sync", "mylink", "intellilink", "entune", "carwings",
    "mb bluetooth", "mercedes", "bmw mini", "mini cooper", "mini countryman", "mini clubman",
    "volkswagen", "porsche", "skoda", "audi mmi",
    "toyota", "lexus", "honda", "acura", "nissan", "infiniti", "mazda", "subaru", "mitsubishi", "suzuki",
    "tesla", "dilink", "仰望", "腾势", "denza", "方程豹",
    "geely", "吉利", "lynk", "领克", "zeekr", "极氪", "flyme auto", "polestar", "volvo",
    "xiaomi su", "xiaomi yu", "小米汽车", "huawei car", "huawei hicar", "hicar", "aito", "问界", "智界", "享界", "尊界",
    "harmonyos cockpit", "li auto", "理想", "蔚来", "onvo", "乐道", "xpeng", "小鹏",
    "leapmotor", "零跑", "avatr", "阿维塔", "deepal", "深蓝",
    "changan", "长安", "广汽", "aion", "埃安", "trumpchi", "传祺", "chery", "奇瑞", "icar", "星途", "捷途",
    "haval", "哈弗", "tank", "坦克", "魏牌", "欧拉", "great wall", "roewe", "荣威", "名爵",
    "hongqi", "红旗", "voyah", "岚图", "im motors", "智己", "arcfox", "极狐", "wuling", "五菱", "baojun", "宝骏",
    "ford", "lincoln", "chevrolet", "buick", "cadillac", "jeep", "dodge", "hyundai", "genesis",
    "peugeot", "citroen", "renault", "land rover", "jaguar", "maserati", "alfa romeo",
    "pioneer", "kenwood", "alpine", "sony xav", "车载", "车机", "行车", "汽车"
)

// 需按完整词边界匹配的车载/车企短词（杜绝 "audio"->"audi"、"cartoon"->"car"、"nokia"->"kia"、"coral"->"ora"）
private val CAR_BRAND_WORD_TOKENS = setOf(
    "car", "auto", "vehicle", "cockpit",
    "bmw", "audi", "vw", "byd", "nio", "kia", "gac", "wey", "ora", "mg", "baic", "hft"
)

private val HEADPHONE_WORD_TOKENS = setOf("tws", "buds")

private fun hasExplicitCarChineseContext(normalized: String): Boolean {
    return normalized.contains("车载") || normalized.contains("车机") || normalized.contains("汽车")
}

private fun isWearableBluetoothDeviceClass(deviceClass: Int): Boolean {
    return deviceClass == BluetoothClass.Device.WEARABLE_WRIST_WATCH ||
        deviceClass == BluetoothClass.Device.WEARABLE_GLASSES ||
        deviceClass == BluetoothClass.Device.WEARABLE_HELMET ||
        deviceClass == BluetoothClass.Device.WEARABLE_JACKET ||
        deviceClass == BluetoothClass.Device.WEARABLE_PAGER ||
        (deviceClass and 0x1F00) == BluetoothClass.Device.Major.WEARABLE
}

/**
 * 蓝牙设备四分类核心判定引擎：
 * 优先级：
 * 1. 精确车载硬件码（仅 AUDIO_VIDEO_CAR_AUDIO / TYPE_BUS，彻底移除高危误判的 AUDIO_VIDEO_HANDSFREE）
 * 2. 精确非车机硬件码与 LE Audio 路由（HEADPHONES / WEARABLE_HEADSET / LOUDSPEAKER / WEARABLE_WRIST_WATCH / TYPE_BLE_HEADSET / TYPE_BLE_SPEAKER）
 * 3. PORTABLE_AUDIO 结合名称细分耳机/手表/音箱
 * 4. 名称多维词库（优先识别手表 -> 耳机名词 -> 音箱名词 -> 耳机/音箱型号词 -> 紧致车机词库）
 * 5. 未命中任何特征的未知杂牌蓝牙一律落入 UNKNOWN_PERIPHERAL（零弹窗、走常规蓝牙外设）
 */
@SuppressLint("InlinedApi")
internal fun classifyBluetoothDeviceInternal(
    displayName: String,
    isHardwareCarAudioClass: Boolean = false,
    bluetoothDeviceClass: Int? = null,
    audioDeviceType: Int? = null
): BluetoothDeviceClassificationResult {
    val normalized = displayName.trim().lowercase(Locale.ROOT)
    val wordTokens = if (normalized.isNotBlank()) {
        normalized.split(CAR_WORD_SPLIT_REGEX).filter { it.isNotBlank() }.toSet()
    } else {
        emptySet()
    }

    // 1. 精确车载硬件码判定（严格不含 AUDIO_VIDEO_HANDSFREE）
    val isExactCarHardware = isHardwareCarAudioClass ||
        bluetoothDeviceClass == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO ||
        audioDeviceType == AudioDeviceInfo.TYPE_BUS
    if (isExactCarHardware) {
        return BluetoothDeviceClassificationResult(
            category = BluetoothDeviceCategory.CAR_HEAD_UNIT,
            reason = "车载音频硬件类型"
        )
    }

    // 2. 精确非车机蓝牙硬件类码与 LE Audio 路由类型
    if (bluetoothDeviceClass != null && isWearableBluetoothDeviceClass(bluetoothDeviceClass)) {
        return BluetoothDeviceClassificationResult(
            category = BluetoothDeviceCategory.WATCH_WEARABLE,
            reason = "手表/穿戴蓝牙硬件类型"
        )
    }
    if (bluetoothDeviceClass == BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES ||
        bluetoothDeviceClass == BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET ||
        audioDeviceType == AudioDeviceInfo.TYPE_BLE_HEADSET ||
        audioDeviceType == AudioDeviceInfo.TYPE_HEARING_AID
    ) {
        return BluetoothDeviceClassificationResult(
            category = BluetoothDeviceCategory.HEADPHONE,
            reason = "蓝牙耳机硬件类型"
        )
    }
    if (bluetoothDeviceClass == BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER ||
        audioDeviceType == AudioDeviceInfo.TYPE_BLE_SPEAKER
    ) {
        return BluetoothDeviceClassificationResult(
            category = BluetoothDeviceCategory.SPEAKER,
            reason = "蓝牙音箱硬件类型"
        )
    }

    if (normalized.isNotBlank()) {
        // 3. 名称特征优先识别穿戴/耳机/音箱（防止如 HUAWEI Sound X / HomePod mini / 小爱音箱 Mini 误伤）
        WATCH_EXCLUSION_KEYWORDS.firstOrNull { normalized.contains(it) }?.let { kw ->
            return BluetoothDeviceClassificationResult(
                category = BluetoothDeviceCategory.WATCH_WEARABLE,
                reason = "穿戴设备特征 ($kw)"
            )
        }
        HEADPHONE_EXPLICIT_NOUN_KEYWORDS.firstOrNull { normalized.contains(it) }?.let { kw ->
            return BluetoothDeviceClassificationResult(
                category = BluetoothDeviceCategory.HEADPHONE,
                reason = "耳机名称特征 ($kw)"
            )
        }
        if (HEADPHONE_WORD_TOKENS.any { it in wordTokens }) {
            return BluetoothDeviceClassificationResult(
                category = BluetoothDeviceCategory.HEADPHONE,
                reason = "无线耳机名称特征"
            )
        }
        SPEAKER_EXPLICIT_NOUN_KEYWORDS.firstOrNull { normalized.contains(it) }?.let { kw ->
            return BluetoothDeviceClassificationResult(
                category = BluetoothDeviceCategory.SPEAKER,
                reason = "音箱名称特征 ($kw)"
            )
        }
        // Soundcore 音箱型号优先于通用 soundcore 耳机品牌词
        SPEAKER_BRAND_MODEL_KEYWORDS.take(4).firstOrNull { normalized.contains(it) }?.let { kw ->
            return BluetoothDeviceClassificationResult(
                category = BluetoothDeviceCategory.SPEAKER,
                reason = "音箱型号特征 ($kw)"
            )
        }
        HEADPHONE_BRAND_MODEL_KEYWORDS.firstOrNull { normalized.contains(it) }?.let { kw ->
            return BluetoothDeviceClassificationResult(
                category = BluetoothDeviceCategory.HEADPHONE,
                reason = "耳机品牌型号 ($kw)"
            )
        }
        val explicitCarContext = hasExplicitCarChineseContext(normalized)
        SPEAKER_BRAND_MODEL_KEYWORDS.firstOrNull { kw ->
            if (kw == "音响" && explicitCarContext) false else normalized.contains(kw)
        }?.let { kw ->
            return BluetoothDeviceClassificationResult(
                category = BluetoothDeviceCategory.SPEAKER,
                reason = "音箱品牌型号 ($kw)"
            )
        }
    }

    // 4. 便携音频硬件码兜底（已在上方排除手表与耳机型号）
    if (bluetoothDeviceClass == BluetoothClass.Device.AUDIO_VIDEO_PORTABLE_AUDIO) {
        return BluetoothDeviceClassificationResult(
            category = BluetoothDeviceCategory.SPEAKER,
            reason = "便携音箱蓝牙硬件类型"
        )
    }

    // 5. 收紧后的车机/车企精准特征识别
    if (normalized.isNotBlank()) {
        val matchedToken = CAR_BRAND_WORD_TOKENS.firstOrNull { it in wordTokens }
        if (matchedToken != null) {
            return BluetoothDeviceClassificationResult(
                category = BluetoothDeviceCategory.CAR_HEAD_UNIT,
                reason = "车载蓝牙名称特征 ($matchedToken)"
            )
        }
        val matchedBrand = CAR_BLUETOOTH_KEYWORDS.firstOrNull { normalized.contains(it) }
        if (matchedBrand != null) {
            return BluetoothDeviceClassificationResult(
                category = BluetoothDeviceCategory.CAR_HEAD_UNIT,
                reason = "车型/车机特征 ($matchedBrand)"
            )
        }
    }

    return BluetoothDeviceClassificationResult(
        category = BluetoothDeviceCategory.UNKNOWN_PERIPHERAL,
        reason = "普通蓝牙音频外设"
    )
}

internal fun CarSessionManager.classifyBluetoothDeviceImpl(
    displayName: String,
    isHardwareCarAudioClass: Boolean = false,
    bluetoothDeviceClass: Int? = null,
    audioDeviceType: Int? = null
): BluetoothDeviceClassificationResult = classifyBluetoothDeviceInternal(
    displayName = displayName,
    isHardwareCarAudioClass = isHardwareCarAudioClass,
    bluetoothDeviceClass = bluetoothDeviceClass,
    audioDeviceType = audioDeviceType
)

internal fun CarSessionManager.isSuspectedCarDeviceImpl(
    displayName: String,
    isHardwareCarAudioClass: Boolean = false,
    bluetoothDeviceClass: Int? = null,
    audioDeviceType: Int? = null
): Pair<Boolean, String> {
    val result = classifyBluetoothDeviceInternal(
        displayName = displayName,
        isHardwareCarAudioClass = isHardwareCarAudioClass,
        bluetoothDeviceClass = bluetoothDeviceClass,
        audioDeviceType = audioDeviceType
    )
    return if (result.category == BluetoothDeviceCategory.CAR_HEAD_UNIT) {
        true to result.reason
    } else {
        false to ""
    }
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
