package com.concept.music.service

import android.annotation.SuppressLint
import android.app.UiModeManager
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import androidx.compose.runtime.Immutable
import com.concept.music.BuildConfig
import com.concept.music.data.kugou.KugouSigner
import com.google.gson.JsonParser
import com.google.gson.annotations.SerializedName
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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
        shortBadge = "主驾皇帝位",
        subtitle = "左声道 2.25ms 先导微延迟 + 右侧声压补偿 + 仪表台声像抬升 + 胎噪低频补偿",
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
        subtitle = "四座对称宽广声场 + 仪表台声像抬升 + 行车胎噪低频补偿，适合多人同乘",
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
        subtitle = "强化 60Hz 深沉胸腔共鸣与鼓点弹性 + 235Hz 车门内饰防共振净空",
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
        subtitle = "零附加车载滤波染色，交由原厂高端多路功放原生解码",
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

enum class CarInterludeStyle(val label: String, val subtitle: String) {
    BREATHING_NOTES("♪  •••  ♪ 音符呼吸", "超过 5 秒器乐间奏时优雅展示呼吸音符，防止车机屏幕空白塌陷"),
    SONG_TITLE_NOTES("♪  歌名  ♪", "超过 5 秒器乐间奏时展示带音符的歌曲原名")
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
    val isHardwareCarAudioClass: Boolean = false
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

// 明确的耳机/个人穿戴设备排除词库（优先排除，绝不误弹车机提示）
private val HEADPHONE_EXCLUSION_KEYWORDS = listOf(
    "airpods", "earpods", "galaxy buds", "buds pro", "buds2", "buds3", "buds fe", "buds live",
    "freebuds", "freelace", "enco", "flipbuds", "redmi buds", "xiaomi buds", "vivo tws", "iqoo tws",
    "wh-1000x", "wf-1000x", "linkbuds", "wi-1000x", "ult wear",
    "quietcomfort", "bose qc", "bose 700", "soundlink", "soundwear",
    "beats", "powerbeats", "solo3", "solo4", "studio3", "studio pro",
    "sennheiser", "momentum", "accentum", "shokz", "aftershokz", "openrun", "openfit", "openswim",
    "nothing ear", "cmf buds", "edifier", "漫步者", "jabra", "anker", "soundcore", "space a40", "liberty ",
    "fiio", "moondrop", "水月雨", "hiby", "shure", "akg ", "marshall major", "marshall minor", "marshall motif",
    "headphone", "earphone", "earbud", "headset", "neckband", "耳机", "骨传导", "watch", "手表", "手环"
)

// 主流原厂车机、后装中控与车载蓝牙模块特征词库
private val CAR_BLUETOOTH_KEYWORDS = listOf(
    "car audio", "car multimedia", "car bt", "carkit", "car kit", "carplay", "my car", "my_car", "my-car",
    "handsfree", "hands-free", "hft", "uconnect", "sync", "mylink", "intellilink", "entune", "carwings",
    "mb bluetooth", "mercedes", "bmw", "mini ", "audi", "vw ", "volkswagen", "porsche", "skoda",
    "toyota", "lexus", "honda", "acura", "nissan", "infiniti", "mazda", "subaru", "mitsubishi", "suzuki",
    "tesla", "byd", "dilink", "仰望", "腾势", "denza", "方程豹",
    "geely", "吉利", "lynk", "领克", "zeekr", "极氪", "flyme auto", "polestar", "volvo",
    "xiaomi su", "xiaomi yu", "小米汽车", "huawei", "hicar", "aito", "问界", "智界", "享界", "尊界", "harmonyos cockpit",
    "li auto", "理想", "nio", "蔚来", "onvo", "乐道", "xpeng", "小鹏", "leapmotor", "零跑", "avatr", "阿维塔", "deepal", "深蓝",
    "changan", "长安", "gac", "广汽", "aion", "埃安", "trumpchi", "传祺", "chery", "奇瑞", "icar", "星途", "捷途",
    "haval", "哈弗", "tank", "坦克", "wey", "魏牌", "ora", "欧拉", "great wall", "roewe", "荣威", "mg ", "名爵",
    "hongqi", "红旗", "voyah", "岚图", "im motors", "智己", "arcfox", "极狐", "baic", "wuling", "五菱", "baojun", "宝骏",
    "ford", "lincoln", "chevrolet", "buick", "cadillac", "jeep", "dodge", "hyundai", "kia", "genesis",
    "peugeot", "citroen", "renault", "land rover", "jaguar", "maserati", "alfa romeo",
    "pioneer", "kenwood", "alpine", "jvc ", "sony xav", "车载", "车机", "行车", "汽车"
)

internal fun CarSessionManager.isSuspectedCarDeviceImpl(
    displayName: String,
    isHardwareCarAudioClass: Boolean = false
): Pair<Boolean, String> {
    val normalized = displayName.trim().lowercase(Locale.ROOT)
    if (normalized.isBlank()) {
        return if (isHardwareCarAudioClass) true to "蓝牙车载音频设备类别 (CAR_AUDIO)" else false to ""
    }
    val hitExclusion = HEADPHONE_EXCLUSION_KEYWORDS.firstOrNull { kw -> normalized.contains(kw) }
    if (hitExclusion != null && !isHardwareCarAudioClass) {
        return false to ""
    }
    if (isHardwareCarAudioClass) {
        return true to "蓝牙车载音响硬件类别码 (CAR_AUDIO)"
    }
    // 精确单词匹配（如 "car" / "auto" 防止误伤普通词根如 "card" / "cartoon"）
    val wordTokens = normalized.split(CAR_WORD_SPLIT_REGEX).filter { it.isNotBlank() }
    if ("car" in wordTokens || "auto" in wordTokens || "vehicle" in wordTokens || "multimedia" in wordTokens) {
        return true to "车载蓝牙名称特征"
    }
    val matchedBrand = CAR_BLUETOOTH_KEYWORDS.firstOrNull { kw -> normalized.contains(kw) }
    if (matchedBrand != null) {
        return true to "匹配车型/车机特征 ($matchedBrand)"
    }
    return false to ""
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
