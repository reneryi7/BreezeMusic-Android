package com.concept.music.data.recommendation

import androidx.compose.runtime.Immutable
import com.concept.music.data.model.BlacklistEntry
import com.concept.music.data.model.UserListeningPreference
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import java.util.Locale

/**
 * 猜你喜欢推荐模式（严格对齐酷狗云端 user_conf.mode: 0 默认平衡 / 1 偏好熟悉 / 2 更多尝鲜）
 */
enum class RecommendationMode(
    val code: Int,
    val label: String,
    val shortDesc: String
) {
    BALANCED(0, "平衡", "少量已收藏搭配更多新歌，兼顾熟悉与新鲜感"),
    FAMILIAR(1, "熟悉", "贴近常听歌手与曲风，适量穿插已收藏曲目"),
    DISCOVERY(2, "尝鲜", "跳过已收藏，探索不常听的语种与曲风");

    companion object {
        fun fromCode(code: Int): RecommendationMode = when (code) {
            1 -> FAMILIAR
            2 -> DISCOVERY
            else -> BALANCED
        }
    }
}

/**
 * 官方 song_lang 推荐强度四档（兼容云端任意 0..100 权重值）
 */
enum class PreferenceIntensity(val weight: Int, val label: String) {
    BLOCKED(0, "屏蔽"),
    REDUCED(25, "减少"),
    DEFAULT(50, "默认"),
    BOOSTED(100, "加大");

    companion object {
        fun fromWeight(weight: Int): PreferenceIntensity = when {
            weight <= 0 -> BLOCKED
            weight < 50 -> REDUCED
            weight > 50 -> BOOSTED
            else -> DEFAULT
        }
    }
}

/**
 * 酷狗官方偏好设置 song_lang 支持的 10 个强度标签（6 大语种 + 4 类内容形态）
 */
enum class SongLangTag(
    val code: String,
    val label: String,
    val isLanguage: Boolean,
    val cloudLangId: String = "",
    val everydayTagIds: List<String> = emptyList(),
    val curatedFmChannelIds: List<String> = emptyList(),
    val playlistCategoryId: Int = 0,
    val officialRankIds: List<Int> = emptyList()
) {
    MANDARIN(
        code = "L1",
        label = "国语",
        isLanguage = true,
        cloudLangId = "1",
        everydayTagIds = listOf("S14", "L1"),
        curatedFmChannelIds = listOf("mandarin"),
        playlistCategoryId = 84,
        officialRankIds = listOf(31308, 8888)
    ),
    CANTONESE(
        code = "L5",
        label = "粤语",
        isLanguage = true,
        cloudLangId = "2",
        everydayTagIds = listOf("S15", "L5"),
        curatedFmChannelIds = listOf("canton", "canton_classic"),
        playlistCategoryId = 19,
        officialRankIds = listOf(31313, 33165)
    ),
    ENGLISH(
        code = "L2",
        label = "英语",
        isLanguage = true,
        cloudLangId = "4",
        everydayTagIds = listOf("S18", "L2"),
        curatedFmChannelIds = listOf("english", "english_classic"),
        playlistCategoryId = 20,
        officialRankIds = listOf(31310, 4681)
    ),
    JAPANESE(
        code = "L3",
        label = "日语",
        isLanguage = true,
        cloudLangId = "5",
        everydayTagIds = listOf("S17", "L3"),
        curatedFmChannelIds = listOf("japanese", "japanese_classic", "acg"),
        playlistCategoryId = 21,
        officialRankIds = listOf(31312, 4673, 33162)
    ),
    KOREAN(
        code = "L4",
        label = "韩语",
        isLanguage = true,
        cloudLangId = "6",
        everydayTagIds = listOf("S16", "L4"),
        curatedFmChannelIds = listOf("korean", "korean_classic"),
        playlistCategoryId = 23,
        officialRankIds = listOf(31311, 38623)
    ),
    INSTRUMENTAL(
        code = "L6",
        label = "纯音乐",
        isLanguage = true,
        cloudLangId = "",
        everydayTagIds = listOf("S20"),
        curatedFmChannelIds = listOf("light_music", "piano_inst"),
        playlistCategoryId = 34,
        officialRankIds = emptyList()
    ),
    LIVE("N2", "现场 Live", false),
    COVER("T1", "翻唱", false),
    DJ("S9", "DJ", false),
    AI_SONG("S28", "AI 歌曲", false);

    companion object {
        val languageTags: List<SongLangTag> = entries.filter { it.isLanguage }
        val contentTags: List<SongLangTag> = entries.filterNot { it.isLanguage }
        private val byCode = entries.associateBy { it.code.uppercase(Locale.ROOT) }

        fun fromCode(code: String?): SongLangTag? =
            code?.trim()?.uppercase(Locale.ROOT)?.let { byCode[it] }
    }
}

/**
 * 酷狗官方偏好设置 style 基础曲风标签（对齐标准版安卓标签 ID 表）
 */
enum class StylePrefTag(
    val id: String,
    val label: String,
    val everydayTagId: String = ""
) {
    POP("1", "流行", "S14"),
    ROCK("2", "摇滚", "S11"),
    ELECTRONIC("3", "电子", "S3"),
    CLASSICAL("4", "古典乐", "S12"),
    DANCE("5", "舞曲", "M6"),
    HIPHOP("6", "嘻哈", "S4"),
    JAZZ("7", "爵士", "S6"),
    PURE_MUSIC("9", "纯音乐", "S20"),
    FOLK("10", "民谣", "S5"),
    COUNTRY("12", "乡村", "S8"),
    RNB("14", "R&B", "S7"),
    DJ("15", "DJ", "S9"),
    ACG("16", "ACG", "S10"),
    GUOFENG("21", "国风", "S2"),
    TRADITIONAL_FOLK("23", "传统民歌", "S5");

    companion object {
        private val byId = entries.associateBy { it.id }
        fun fromId(id: String): StylePrefTag? = byId[id.trim()]

        private fun isAsciiAlphaNum(ch: Char): Boolean =
            ch in 'a'..'z' || ch in '0'..'9' || ch == '_'

        private fun containsAsciiToken(textLower: String, tokenLower: String): Boolean {
            val tLen = tokenLower.length
            val sLen = textLower.length
            if (sLen < tLen) return false
            var idx = textLower.indexOf(tokenLower)
            while (idx >= 0) {
                val leftOk = idx == 0 || !isAsciiAlphaNum(textLower[idx - 1])
                val rightOk = idx + tLen == sLen || !isAsciiAlphaNum(textLower[idx + tLen])
                if (leftOk && rightOk) return true
                idx = textLower.indexOf(tokenLower, idx + 1)
            }
            return false
        }

        fun matchLabelsFromRawTags(rawTags: Collection<String>): Set<String> {
            if (rawTags.isEmpty()) return emptySet()
            val joined = rawTags.joinToString(" ").lowercase(Locale.ROOT)
            val hits = LinkedHashSet<String>()
            if (joined.contains("流行") || containsAsciiToken(joined, "pop") ||
                containsAsciiToken(joined, "j-pop") || containsAsciiToken(joined, "k-pop") ||
                containsAsciiToken(joined, "c-pop") || containsAsciiToken(joined, "jpop") ||
                containsAsciiToken(joined, "kpop")
            ) hits.add(POP.id)
            if (joined.contains("摇滚") || containsAsciiToken(joined, "rock") ||
                joined.contains("朋克") || joined.contains("金属乐") || joined.contains("乐队")
            ) hits.add(ROCK.id)
            if (joined.contains("电子") || joined.contains("电音") ||
                containsAsciiToken(joined, "electronic") || containsAsciiToken(joined, "edm") ||
                containsAsciiToken(joined, "synthwave")
            ) hits.add(ELECTRONIC.id)
            if (joined.contains("古典") || joined.contains("交响") || containsAsciiToken(joined, "classical")) hits.add(CLASSICAL.id)
            if (joined.contains("舞曲") || containsAsciiToken(joined, "dance") || containsAsciiToken(joined, "disco")) hits.add(DANCE.id)
            if (joined.contains("嘻哈") || joined.contains("说唱") ||
                containsAsciiToken(joined, "rap") || containsAsciiToken(joined, "hiphop") ||
                containsAsciiToken(joined, "hip-hop")
            ) hits.add(HIPHOP.id)
            if (joined.contains("爵士") || containsAsciiToken(joined, "jazz") || containsAsciiToken(joined, "bossa")) hits.add(JAZZ.id)
            if (joined.contains("纯音乐") || joined.contains("轻音乐") || joined.contains("钢琴曲") || joined.contains("器乐")) hits.add(PURE_MUSIC.id)
            if (joined.contains("民谣") || containsAsciiToken(joined, "folk") || joined.contains("独立民谣")) hits.add(FOLK.id)
            if (joined.contains("乡村") || containsAsciiToken(joined, "country")) hits.add(COUNTRY.id)
            if (joined.contains("r&b") || joined.contains("节奏布鲁斯") || containsAsciiToken(joined, "soul") || joined.contains("蓝调")) hits.add(RNB.id)
            if (containsAsciiToken(joined, "dj") || joined.contains("慢摇") || joined.contains("串烧")) hits.add(DJ.id)
            if (containsAsciiToken(joined, "acg") || joined.contains("二次元") || joined.contains("动漫") ||
                joined.contains("番剧") || containsAsciiToken(joined, "anime") || containsAsciiToken(joined, "vocaloid")
            ) hits.add(ACG.id)
            if (joined.contains("国风") || joined.contains("古风") || joined.contains("戏腔") || joined.contains("中国风")) hits.add(GUOFENG.id)
            if (joined.contains("民歌") || joined.contains("戏曲")) hits.add(TRADITIONAL_FOLK.id)
            return hits
        }

        /**
         * 仅从单曲标题/版本/专辑文本提取高置信显式曲风线索，避免普通英文词根或泛化词汇误标流派。
         */
        fun matchExplicitTrackStyleHints(title: String, album: String, versionTag: String): Set<String> {
            val parts = listOf(title, album, versionTag).filter { it.isNotBlank() }
            if (parts.isEmpty()) return emptySet()
            val joined = parts.joinToString(" ").lowercase(Locale.ROOT)
            val hits = LinkedHashSet<String>()
            if (containsAsciiToken(joined, "dj") || joined.contains("慢摇") || joined.contains("串烧")) hits.add(DJ.id)
            if (containsAsciiToken(joined, "acg") || joined.contains("二次元") || joined.contains("动漫") ||
                joined.contains("番剧") || joined.contains("动画") || containsAsciiToken(joined, "anime") ||
                containsAsciiToken(joined, "vocaloid")
            ) hits.add(ACG.id)
            if (joined.contains("纯音乐") || joined.contains("轻音乐") || joined.contains("钢琴曲") ||
                containsAsciiToken(joined, "instrumental")
            ) hits.add(PURE_MUSIC.id)
            if (joined.contains("国风") || joined.contains("古风") || joined.contains("戏腔")) hits.add(GUOFENG.id)
            if (joined.contains("交响") || joined.contains("古典")) hits.add(CLASSICAL.id)
            if (joined.contains("爵士") || containsAsciiToken(joined, "jazz") || containsAsciiToken(joined, "bossa")) hits.add(JAZZ.id)
            if (joined.contains("民谣")) hits.add(FOLK.id)
            if (joined.contains("摇滚")) hits.add(ROCK.id)
            if (joined.contains("说唱") || joined.contains("嘻哈") || containsAsciiToken(joined, "hip-hop")) hits.add(HIPHOP.id)
            if (joined.contains("电音") || containsAsciiToken(joined, "edm")) hits.add(ELECTRONIC.id)
            if (joined.contains("r&b") || joined.contains("节奏布鲁斯")) hits.add(RNB.id)
            if (joined.contains("戏曲") || joined.contains("民歌")) hits.add(TRADITIONAL_FOLK.id)
            return hits
        }
    }
}

/**
 * 四个自然听歌时段（用于轻度 ±10% 时段精排微调）
 */
enum class ListenTimeSlot(val key: String, val label: String) {
    MORNING("MORNING", "清晨/上午"),
    AFTERNOON("AFTERNOON", "午后/下午"),
    EVENING("EVENING", "傍晚/晚间"),
    LATE_NIGHT("LATE_NIGHT", "深夜");

    companion object {
        fun fromHour(hourOfDay: Int): ListenTimeSlot = when (hourOfDay) {
            in 5..11 -> MORNING
            in 12..17 -> AFTERNOON
            in 18..22 -> EVENING
            else -> LATE_NIGHT
        }
    }
}

/**
 * 曲目语种、内容形态与流派元信息
 */
@Immutable
data class SongTagMeta(
    val languageCode: String = "",
    val isInferredLanguage: Boolean = false,
    val contentFlags: Set<String> = emptySet(),
    val styleIds: Set<String> = emptySet(),
    val rawLanguage: String = "",
    val updatedAtMs: Long = 0L
) {
    fun hasConfirmedLanguage(): Boolean = languageCode.isNotBlank() && !isInferredLanguage
}

/**
 * 官方偏好强度的合法性校验结果
 */
data class PreferenceValidationResult(
    val valid: Boolean,
    val message: String = "",
    val cloudSynced: Boolean = true
)

/**
 * 结构化用户听歌偏好快照（与酷狗云端 /userpreferservice/v1/get_user_conf & update_user_conf 双向无损对齐）
 */
@Immutable
data class StructuredListeningPreference(
    val mode: RecommendationMode = RecommendationMode.BALANCED,
    val songLangWeights: Map<String, Int> = emptyMap(),
    val enabledStyleIds: Set<String> = emptySet(),
    val extraStyleEntries: Map<String, Int> = emptyMap(),
    val langRaw: String = "",
    val gender: String = "",
    val age: String = "",
    val inactiveSingers: List<String> = emptyList(),
    val syncedFromCloudAtMs: Long = 0L
) {
    fun weightFor(tag: SongLangTag): Int =
        (songLangWeights[tag.code] ?: PreferenceIntensity.DEFAULT.weight).coerceIn(0, 100)

    fun weightForCode(code: String): Int =
        (songLangWeights[code.trim().uppercase(Locale.ROOT)] ?: PreferenceIntensity.DEFAULT.weight).coerceIn(0, 100)

    fun intensityFor(tag: SongLangTag): PreferenceIntensity =
        PreferenceIntensity.fromWeight(weightFor(tag))

    fun blockedCodes(): Set<String> =
        SongLangTag.entries.filter { weightFor(it) <= 0 }.map { it.code }.toSet()

    fun reducedLanguageCodes(): Set<String> =
        SongLangTag.languageTags.filter { weightFor(it) in 1..49 }.map { it.code }.toSet()

    fun boostedLanguageCodes(): List<String> =
        SongLangTag.languageTags.filter { weightFor(it) > 50 }.map { it.code }

    /**
     * 同步生成酷狗云端基础语言偏好 `lang` JSON（映射 L1->1, L5->2, L2->4, L3->5, L4->6），
     * 无损保留已有未知云端键，解决仅更新 `song_lang` 时云端私人 FM 语种池未响应的问题。
     */
    fun toCloudLangJson(): String {
        val merged = LinkedHashMap<String, Int>(parseIntWeightMap(langRaw))
        for (tag in SongLangTag.languageTags) {
            val cid = tag.cloudLangId
            if (cid.isBlank()) continue
            val w = songLangWeights[tag.code] ?: continue
            merged[cid] = w.coerceIn(0, 100)
        }
        if (merged.isEmpty()) return langRaw
        val obj = JsonObject()
        for ((k, v) in merged.entries.sortedBy { it.key.toIntOrNull() ?: Int.MAX_VALUE }) {
            obj.addProperty(k, v.coerceIn(0, 100))
        }
        return obj.toString()
    }

    fun toSongLangJson(): String {
        val obj = JsonObject()
        // 保留已知 10 项（含非默认值及显式设定值）以及来自云端的其他扩展 key
        val keys = (SongLangTag.entries.map { it.code } + songLangWeights.keys).distinct()
        for (k in keys) {
            val w = songLangWeights[k]
            if (w != null) {
                obj.addProperty(k, w.coerceIn(0, 100))
            }
        }
        return if (obj.size() == 0) "" else obj.toString()
    }

    fun toStyleJson(): String {
        val obj = JsonObject()
        for ((k, v) in extraStyleEntries) {
            if (k !in enabledStyleIds && v <= 50) {
                obj.addProperty(k, v)
            }
        }
        for (id in enabledStyleIds.sortedBy { it.toIntOrNull() ?: Int.MAX_VALUE }) {
            obj.addProperty(id, 100)
        }
        return if (obj.size() == 0) "" else obj.toString()
    }

    fun toInactiveSingerListString(): String =
        inactiveSingers.map { it.trim() }.filter { it.isNotBlank() }.distinct().joinToString(",")

    companion object {
        /**
         * 校验官方酷狗偏好互斥规则：
         * 1. 6 项语种（L1~L6）不可全部屏蔽；
         * 2. 加大 DJ（S9 > 50）时不可同时屏蔽翻唱（T1 == 0）。
         */
        fun validateSongLangWeights(weights: Map<String, Int>): PreferenceValidationResult {
            val allLangBlocked = SongLangTag.languageTags.all { tag ->
                (weights[tag.code] ?: PreferenceIntensity.DEFAULT.weight) <= 0
            }
            if (allLangBlocked) {
                return PreferenceValidationResult(false, "至少需要保留 1 项语种，不可全部屏蔽")
            }
            val djWeight = weights[SongLangTag.DJ.code] ?: PreferenceIntensity.DEFAULT.weight
            val coverWeight = weights[SongLangTag.COVER.code] ?: PreferenceIntensity.DEFAULT.weight
            if (djWeight > 50 && coverWeight <= 0) {
                return PreferenceValidationResult(false, "加大「DJ」推荐强度时不可同时屏蔽「翻唱」")
            }
            return PreferenceValidationResult(true)
        }

        fun fromRaw(raw: UserListeningPreference, nowMs: Long = System.currentTimeMillis()): StructuredListeningPreference {
            val parsedSongLang = parseIntWeightMap(raw.songLangRaw)
            val parsedStyleMap = parseIntWeightMap(raw.styleRaw)
            val enabledStyles = parsedStyleMap.filterValues { it > 50 }.keys.toSet()
            val inactiveList = raw.inactiveSingerList
                .split(",", "，", "|", ";")
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
            return StructuredListeningPreference(
                mode = RecommendationMode.fromCode(raw.mode),
                songLangWeights = parsedSongLang,
                enabledStyleIds = enabledStyles,
                extraStyleEntries = parsedStyleMap,
                langRaw = raw.langRaw,
                gender = raw.gender,
                age = raw.age,
                inactiveSingers = inactiveList,
                syncedFromCloudAtMs = nowMs
            )
        }

        internal fun parseIntWeightMap(rawJson: String): Map<String, Int> {
            val trimmed = rawJson.trim()
            if (trimmed.isBlank() || !trimmed.startsWith("{")) return emptyMap()
            return runCatching {
                val obj = JsonParser.parseString(trimmed).asJsonObject
                val map = LinkedHashMap<String, Int>()
                for ((k, v) in obj.entrySet()) {
                    val cleanKey = k.trim()
                    if (cleanKey.isBlank()) continue
                    val num = runCatching {
                        when {
                            v.isJsonPrimitive && v.asJsonPrimitive.isNumber -> v.asInt
                            v.isJsonPrimitive -> v.asString.trim().toDoubleOrNull()?.toInt()
                            else -> null
                        }
                    }.getOrNull()
                    if (num != null) {
                        map[cleanKey] = num.coerceIn(0, 100)
                    }
                }
                map
            }.getOrDefault(emptyMap())
        }
    }
}

/**
 * 供设置页与发现页观测的聚合偏好状态
 */
@Immutable
data class RecommendationPreferenceUiState(
    val userId: String? = null,
    val preference: StructuredListeningPreference = StructuredListeningPreference(),
    val blacklistedSongs: List<BlacklistEntry> = emptyList(),
    val blacklistedSingers: List<BlacklistEntry> = emptyList(),
    val isSyncing: Boolean = false,
    val isLoggedIn: Boolean = false
) {
    val blockedPreferenceCount: Int
        get() = preference.blockedCodes().size

    val totalBlacklistCount: Int
        get() = blacklistedSongs.size + blacklistedSingers.size
}

/**
 * 设置页展示的微风本地长期画像摘要
 */
@Immutable
data class TasteProfileSummary(
    val languageShares: List<Pair<String, Float>> = emptyList(),
    val topArtists: List<String> = emptyList(),
    val activeTimeSlot: ListenTimeSlot = ListenTimeSlot.EVENING,
    val timeSlotAdjustmentActive: Boolean = false,
    val activeTimeSlotHint: String = "",
    val tightenedProbeLanguages: List<String> = emptyList(),
    val quickSkipCount: Int = 0,
    val trackedPositiveCount: Int = 0,
    val warmingUpExplorations: List<String> = emptyList(),
    val isResetCleanSlate: Boolean = false
)
