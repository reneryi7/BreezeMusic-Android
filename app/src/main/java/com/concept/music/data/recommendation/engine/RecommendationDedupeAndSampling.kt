package com.concept.music.data.recommendation

import com.concept.music.data.kugou.LocalBlacklistFilter
import com.concept.music.data.kugou.MusicApiRepository
import com.concept.music.data.kugou.fetchUserListenRank
import com.concept.music.data.kugou.fetchYouthSingleCardRecommend
import com.concept.music.data.kugou.fetchYouthTagCardRecommend
import com.concept.music.data.kugou.isAccompanimentSong
import com.concept.music.data.kugou.isCoverOrRemixSong
import com.concept.music.data.kugou.isLiveVersionSong
import com.concept.music.data.kugou.suspendRunCatching
import com.concept.music.data.model.Song
import com.concept.music.data.model.stripKnownAudioFileExtension
import com.concept.music.data.repository.LocalListenStatsRepository
import com.concept.music.data.repository.SongIdentityIndex
import com.concept.music.data.repository.isSameMusicTrack
import com.concept.music.util.BoundedLruCache
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withPermit
import java.util.EnumSet
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random


/**
 * 计算尝鲜模式应主动探索的「不常听人声语种」（排除屏蔽、降权与已显式加大的语种），
 * 按历史亲和度由低到高并结合 [batchIdx] 轮转，避免每次刷新困在单一舒适区语种。
 */
internal fun resolveDiscoveryExploreLanguageCodesHelper(
    preference: StructuredListeningPreference,
    snapshot: TasteScoringSnapshot,
    batchIdx: Int,
    maxCount: Int = 2,
    excludeCodes: Set<String> = emptySet()
): List<String> {
    if (maxCount <= 0) return emptyList()
    val eligible = SongLangTag.languageTags
        .asSequence()
        .filter { it != SongLangTag.INSTRUMENTAL }
        .filter { preference.weightFor(it) >= PreferenceIntensity.DEFAULT.weight }
        .map { it.code }
        .filterNot { it in excludeCodes }
        .toList()
    if (eligible.isEmpty()) return emptyList()

    val safeBatch = batchIdx.coerceAtLeast(0)
    if (snapshot.languageAffinity.isEmpty()) {
        val rotated = (0 until eligible.size).map { i -> eligible[(safeBatch + i) % eligible.size] }
        return rotated.take(maxCount)
    }

    val maxAff = snapshot.languageAffinity.values.maxOrNull() ?: 0.0
    val threshold = maxOf(0.35, maxAff * 0.45)
    val lowAff = eligible.filter { (snapshot.languageAffinity[it] ?: 0.0) < threshold }
    val pool = when {
        lowAff.isNotEmpty() -> lowAff
        eligible.size > 1 -> {
            val dominant = eligible.maxByOrNull { snapshot.languageAffinity[it] ?: 0.0 }
            eligible.filterNot { it == dominant }
        }
        else -> eligible
    }
    if (pool.size <= maxCount) {
        return pool.sortedBy { snapshot.languageAffinity[it] ?: 0.0 }
    }
    // 先按亲和度分桶排序，再按 batchIdx 轮转，保证多个低亲和语种（如英/粤/日/韩）轮流登场
    val ordered = pool.sortedWith(
        compareBy<String> { ((snapshot.languageAffinity[it] ?: 0.0) * 10.0).toInt() }
            .thenBy { eligible.indexOf(it) }
    )
    val offset = safeBatch % ordered.size
    return (0 until maxCount).map { i -> ordered[(offset + i) % ordered.size] }
}

internal fun collectUnfamiliarLanguageSetHelper(
    preference: StructuredListeningPreference,
    snapshot: TasteScoringSnapshot
): Set<String> {
    val eligible = SongLangTag.languageTags
        .asSequence()
        .filter { it != SongLangTag.INSTRUMENTAL }
        .filter { preference.weightFor(it) == PreferenceIntensity.DEFAULT.weight }
        .map { it.code }
        .toList()
    if (eligible.isEmpty()) return emptySet()
    if (snapshot.languageAffinity.isEmpty()) return eligible.toHashSet()
    val maxAff = snapshot.languageAffinity.values.maxOrNull() ?: 0.0
    if (maxAff <= 0.05) return eligible.toHashSet()
    val threshold = maxOf(0.35, maxAff * 0.45)
    val lowAff = eligible.filter { (snapshot.languageAffinity[it] ?: 0.0) < threshold }
    return if (lowAff.isNotEmpty()) {
        lowAff.toHashSet()
    } else if (eligible.size > 1) {
        val dominant = eligible.maxByOrNull { snapshot.languageAffinity[it] ?: 0.0 }
        eligible.filterNot { it == dominant }.toHashSet()
    } else {
        emptySet()
    }
}

internal val PRECISION_SOURCES: Set<PersonalRecommendationEngine.CandidateSource> = EnumSet.of(
    PersonalRecommendationEngine.CandidateSource.AI_CF_SEED,
    PersonalRecommendationEngine.CandidateSource.PERSONAL_FM,
    PersonalRecommendationEngine.CandidateSource.YOUTH_PERSONAL,
    PersonalRecommendationEngine.CandidateSource.ARTIST_DEEP_CUT,
    PersonalRecommendationEngine.CandidateSource.RELATED_SEED_DIFFUSION
)

/**
 * 纯 Kotlin 标准正态采样（Box-Muller 变换，支持注入确定性 Random）。
 */
internal fun sampleStandardNormal(random: Random): Double {
    val u1 = random.nextDouble().coerceIn(1e-12, 1.0 - 1e-12)
    val u2 = random.nextDouble()
    return sqrt(-2.0 * ln(u1)) * cos(2.0 * PI * u2)
}

/**
 * Marsaglia-Tsang (2000) 精确 Gamma(shape, 1) 采样器（shape < 1 自动升阶变换）。
 */
internal fun sampleGammaHelper(shape: Double, random: Random): Double {
    val k = shape.coerceAtLeast(1e-3)
    if (k < 1.0) {
        val u = random.nextDouble().coerceIn(1e-12, 1.0 - 1e-12)
        return sampleGammaHelper(k + 1.0, random) * u.pow(1.0 / k)
    }
    val d = k - 1.0 / 3.0
    val c = 1.0 / sqrt(9.0 * d)
    for (attempt in 0 until 64) {
        var x: Double
        var v: Double
        do {
            x = sampleStandardNormal(random)
            v = 1.0 + c * x
        } while (v <= 0.0)
        v = v * v * v
        val u = random.nextDouble().coerceIn(1e-12, 1.0 - 1e-12)
        val x2 = x * x
        if (u < 1.0 - 0.0331 * x2 * x2) return d * v
        if (ln(u) < 0.5 * x2 + d * (1.0 - v + ln(v))) return d * v
    }
    return k
}

/**
 * 折扣汤普森采样（DS-TS）Beta(alpha, beta) 后验抽样，返回 `(0, 1)` 区间内的探索期望值。
 */
internal fun sampleBetaHelper(alpha: Double, beta: Double, random: Random = Random.Default): Double {
    val safeA = alpha.takeIf { it.isFinite() && it > 0.0 } ?: PersonalTasteProfileRepository.BANDIT_PRIOR_ALPHA
    val safeB = beta.takeIf { it.isFinite() && it > 0.0 } ?: PersonalTasteProfileRepository.BANDIT_PRIOR_BETA
    val x = sampleGammaHelper(safeA, random)
    val y = sampleGammaHelper(safeB, random)
    val sum = x + y
    if (!sum.isFinite() || sum <= 0.0) return (safeA / (safeA + safeB)).coerceIn(0.01, 0.99)
    return (x / sum).coerceIn(0.001, 0.999)
}

/**
 * 为多个「加大」语种分配动态保底席位：
 * 融合用户权重强度、逆历史亲和度（防止高亲和国语挤压低亲和日/韩语）以及 Beta 汤普森采样探索增益。
 */
internal fun allocateBoostedLanguageQuotasHelper(
    boostedLangCodes: List<String>,
    availableByLang: Map<String, Int>,
    totalQuota: Int,
    mode: RecommendationMode,
    preference: StructuredListeningPreference,
    snapshot: TasteScoringSnapshot,
    sampledLangBandit: Map<String, Double> = emptyMap()
): Map<String, Int> {
    if (totalQuota <= 0 || boostedLangCodes.isEmpty()) return emptyMap()
    val active = boostedLangCodes.filter { (availableByLang[it] ?: 0) > 0 }
    if (active.isEmpty()) return emptyMap()

    val weights = LinkedHashMap<String, Double>(active.size)
    for (code in active) {
        val baseBoost = ((preference.weightForCode(code) - 50.0) / 50.0).coerceIn(0.2, 1.0)
        val histAff = (snapshot.languageAffinity[code] ?: 0.0).coerceIn(0.0, 1.0)
        val rarityFactor = when (mode) {
            RecommendationMode.DISCOVERY -> 1.70 - 1.15 * histAff
            RecommendationMode.BALANCED -> 1.38 - 0.72 * histAff
            RecommendationMode.FAMILIAR -> 1.12 - 0.30 * histAff
        }
        val banditDraw = (sampledLangBandit[code] ?: 0.5).coerceIn(0.05, 0.95)
        val banditFactor = 0.78 + 0.44 * banditDraw
        weights[code] = (baseBoost * rarityFactor * banditFactor).coerceAtLeast(0.05)
    }

    val totalAvailable = active.sumOf { availableByLang[it] ?: 0 }
    val effectiveTotal = totalQuota.coerceAtMost(totalAvailable)
    if (effectiveTotal <= 0) return emptyMap()

    val quotas = LinkedHashMap<String, Int>(active.size)
    val sortedByWeight = active.sortedByDescending { weights[it] ?: 0.0 }
    var remaining = effectiveTotal

    // 先保障每个有候选的加大语种至少拿到 1 个探索席位（优先低历史亲和高权重语种）
    for (code in sortedByWeight) {
        if (remaining <= 0) break
        quotas[code] = 1
        remaining--
    }

    // 剩余席位按权重最大余数法分配，并受各自可用候选数约束
    if (remaining > 0) {
        val weightSum = active.sumOf { weights[it] ?: 0.0 }.takeIf { it > 0.0 } ?: 1.0
        val remainders = ArrayList<Pair<String, Double>>(active.size)
        var distributed = 0
        for (code in active) {
            val cap = availableByLang[code] ?: 0
            val cur = quotas[code] ?: 0
            val headroom = (cap - cur).coerceAtLeast(0)
            val exact = remaining * ((weights[code] ?: 0.0) / weightSum)
            val add = exact.toInt().coerceAtMost(headroom)
            quotas[code] = cur + add
            distributed += add
            remainders.add(code to (exact - add))
        }
        var leftover = (remaining - distributed).coerceAtLeast(0)
        if (leftover > 0) {
            val orderedRem = remainders.sortedWith(
                compareByDescending<Pair<String, Double>> { it.second }
                    .thenByDescending { weights[it.first] ?: 0.0 }
            )
            var progressed = true
            while (leftover > 0 && progressed) {
                progressed = false
                for ((code, _) in orderedRem) {
                    if (leftover <= 0) break
                    val cap = availableByLang[code] ?: 0
                    val cur = quotas[code] ?: 0
                    if (cur < cap) {
                        quotas[code] = cur + 1
                        leftover--
                        progressed = true
                    }
                }
            }
        }
    }
    return quotas.filterValues { it > 0 }
}

internal fun buildReasonLabelHelper(
    mode: RecommendationMode,
    meta: SongTagMeta,
    source: PersonalRecommendationEngine.CandidateSource,
    isFamiliarRediscovery: Boolean,
    isReducedLanguageProbe: Boolean,
    isBoostedLanguage: Boolean,
    isHabitualArtist: Boolean,
    matchedExplicitStyleIds: Set<String>,
    langAff: Double,
    banditBonus: Double,
    channelHitCount: Int
): String {
    val langLabel = SongLangTag.fromCode(meta.languageCode)?.label.orEmpty()
    val primaryStyleLabel = matchedExplicitStyleIds.firstOrNull()?.let { StylePrefTag.fromId(it)?.label }.orEmpty()
    return when {
        isFamiliarRediscovery -> if (isBoostedLanguage && langLabel.isNotBlank()) "${langLabel} · 回味" else "久违回味"
        isReducedLanguageProbe -> if (langLabel.isNotBlank()) "${langLabel}破圈" else "跨界尝鲜"
        isBoostedLanguage && langLabel.isNotBlank() -> when {
            primaryStyleLabel.isNotBlank() -> "$langLabel · $primaryStyleLabel"
            source == PersonalRecommendationEngine.CandidateSource.RELATED_SEED_DIFFUSION -> "$langLabel · 相似旋律"
            mode == RecommendationMode.DISCOVERY -> "${langLabel}探索"
            else -> "${langLabel}偏好"
        }
        primaryStyleLabel.isNotBlank() -> "偏好 $primaryStyleLabel"
        source == PersonalRecommendationEngine.CandidateSource.RELATED_SEED_DIFFUSION || source == PersonalRecommendationEngine.CandidateSource.AI_CF_SEED -> "相似旋律"
        source == PersonalRecommendationEngine.CandidateSource.ARTIST_DEEP_CUT -> "歌手遗珠"
        banditBonus >= 0.06 -> if (langLabel.isNotBlank()) "${langLabel}升温" else "探索升温"
        channelHitCount >= 3 -> "多路精选"
        isHabitualArtist -> "常听偏爱"
        mode == RecommendationMode.DISCOVERY -> {
            if (langLabel.isNotBlank() && langAff < 0.25) "${langLabel}新发现" else "跨流派惊喜"
        }
        langLabel.isNotBlank() -> "${langLabel}推荐"
        else -> ""
    }
}

internal val ASCII_VERSION_DASH_KEYWORDS = arrayOf(
    "live", "remix", "remaster", "remastered", "version", "ver",
    "edit", "acoustic", "instrumental", "karaoke", "dj", "cover",
    "ost", "radio", "demo", "unplugged", "mono", "stereo", "mix"
)

internal val CJK_VERSION_DASH_KEYWORDS = arrayOf(
    "伴奏", "现场", "重制", "精选", "纯音乐", "翻唱", "合唱",
    "原声", "主题曲", "插曲", "片尾曲", "片头曲", "版"
)
internal val SHORT_SNIPPET_TITLE_REGEX = Regex(
    "(?:\\d{1,2}\\s*秒[^()（）\\[\\]【】]{0,6}片段|片段版|高潮片段|试听片段|铃声版)",
    RegexOption.IGNORE_CASE
)

internal fun isShortSnippetTrackHelper(song: Song): Boolean {
    if (song.durationMs in 1L..44_999L) return true
    val title = song.title
    // 快路径：SHORT_SNIPPET_TITLE_REGEX 全部分支均包含「片段」或「铃声」，跳过 99.9% 无关曲目的正则开销
    if (!title.contains("片段") && !title.contains("铃声")) return false
    return SHORT_SNIPPET_TITLE_REGEX.containsMatchIn(title)
}

/**
 * 通道内局部相对排名归一化：避免后合并通道受前序通道总长度压制。
 */
internal fun computeSourceRankRatioHelper(localIdx: Int, channelSize: Int): Double =
    (1.0 - (localIdx.toDouble() / (channelSize.coerceAtLeast(1) * 1.4))).coerceIn(0.30, 1.0)

/**
 * 判定候选曲目是否明显无版权或不可播（本地音频不受在线 hash 约束）。
 */
internal fun isUnplayableCandidateHelper(song: Song): Boolean {
    if (song.copyrightUnavailable) return true
    if (song.isLocalSong) return false
    val hasAnyHash = song.hash.isNotBlank() ||
        song.hash128.isNotBlank() ||
        song.mp3Hash128.isNotBlank() ||
        song.hash320.isNotBlank() ||
        song.hashFlac.isNotBlank() ||
        song.hashHiRes.isNotBlank()
    return !hasAnyHash && song.playUrl.isBlank()
}

internal fun isAsciiWordChar(c: Char): Boolean =
    c in 'a'..'z' || c in '0'..'9' || c == '_'

internal fun containsAsciiWordLower(s: String, wordLower: String): Boolean {
    val wLen = wordLower.length
    val sLen = s.length
    if (sLen < wLen) return false
    var idx = s.indexOf(wordLower)
    while (idx >= 0) {
        val leftOk = idx == 0 || !isAsciiWordChar(s[idx - 1])
        val rightOk = idx + wLen == sLen || !isAsciiWordChar(s[idx + wLen])
        if (leftOk && rightOk) return true
        idx = s.indexOf(wordLower, idx + 1)
    }
    return false
}

internal fun looksLikeVersionSuffix(suffixLower: String): Boolean {
    for (kw in CJK_VERSION_DASH_KEYWORDS) {
        if (suffixLower.contains(kw)) return true
    }
    for (kw in ASCII_VERSION_DASH_KEYWORDS) {
        if (containsAsciiWordLower(suffixLower, kw)) return true
    }
    return false
}

internal fun stripBracketSegmentsAndCollapse(input: String, dropBrackets: Boolean): String {
    val len = input.length
    val sb = StringBuilder(len)
    var i = 0
    var prevSpace = true
    while (i < len) {
        val c = input[i]
        if (dropBrackets && (c == '(' || c == '（' || c == '[' || c == '【')) {
            var closeIdx = -1
            var depth = 1
            var j = i + 1
            while (j < len) {
                val cj = input[j]
                if (cj == '(' || cj == '（' || cj == '[' || cj == '【') {
                    depth++
                } else if (cj == ')' || cj == '）' || cj == ']' || cj == '】') {
                    depth--
                    if (depth == 0) {
                        closeIdx = j
                        break
                    }
                }
                j++
            }
            if (closeIdx >= 0) {
                i = closeIdx + 1
                continue
            }
        }
        if (c == '《' || c == '》') {
            i++
            continue
        }
        if (c <= ' ' || c == '\u3000') {
            if (!prevSpace) {
                sb.append(' ')
                prevSpace = true
            }
        } else {
            val lower = if (c in 'A'..'Z') (c.code + 32).toChar() else c.lowercaseChar()
            sb.append(lower)
            prevSpace = false
        }
        i++
    }
    if (sb.isNotEmpty() && sb[sb.length - 1] == ' ') {
        sb.setLength(sb.length - 1)
    }
    return sb.toString()
}

internal fun trimVersionDashSuffix(normalizedLower: String): String {
    val sepIdx = maxOf(normalizedLower.lastIndexOf(" - "), normalizedLower.lastIndexOf(" — "))
    if (sepIdx <= 0) return normalizedLower
    val suffix = normalizedLower.substring(sepIdx + 3).trim()
    if (suffix.isEmpty()) return normalizedLower
    if (looksLikeVersionSuffix(suffix)) {
        val head = normalizedLower.substring(0, sepIdx).trim()
        if (head.isNotEmpty()) return head
    }
    return normalizedLower
}

/**
 * 规范化曲目标题用于同曲异版去重（剥除括号版本注记与尾部版本修饰，保留核心歌名与数字编号）。
 */
internal fun normalizeTrackTitleForDedupeHelper(rawTitle: String): String {
    val len = rawTitle.length
    if (len == 0) return ""
    var simple = true
    if (rawTitle[0] <= ' ' || rawTitle[len - 1] <= ' ') {
        simple = false
    } else {
        var prevSpace = false
        for (i in 0 until len) {
            val c = rawTitle[i]
            if (c == '(' || c == '（' || c == '[' || c == '【' || c == '《' || c == '》' ||
                c == '-' || c == '—' || c == '.' || c in 'A'..'Z' ||
                c == '\t' || c == '\n' || c == '\r' || c == '\u3000'
            ) {
                simple = false
                break
            }
            if (c == ' ') {
                if (prevSpace) {
                    simple = false
                    break
                }
                prevSpace = true
            } else {
                prevSpace = false
            }
        }
    }
    if (simple) return rawTitle

    val baseInput = if (rawTitle.indexOf('.') >= 0) stripKnownAudioFileExtension(rawTitle) else rawTitle
    val stripped = stripBracketSegmentsAndCollapse(baseInput, dropBrackets = true)
    val candidate = if (stripped.isNotEmpty()) {
        stripped
    } else {
        stripBracketSegmentsAndCollapse(baseInput, dropBrackets = false)
    }
    return trimVersionDashSuffix(candidate)
}

/**
 * 规范化「标题 + 主歌手」去重键（对齐 SongIdentityIndex / isSameMusicTrack 思路，准确拦截精选集/多哈希重复收录版）。
 */
internal fun normalizeTrackDedupeKeyHelper(song: Song, artistsLower: List<String>? = null): String {
    val normTitle = normalizeTrackTitleForDedupeHelper(song.title)
    if (normTitle.isEmpty()) return ""
    val resolvedArtists = artistsLower ?: PersonalTasteProfileRepository.splitNormalizedArtistsLower(song.artist)
    val primaryArtist = resolvedArtists.firstOrNull().orEmpty()
    if (primaryArtist.isEmpty()) return ""
    return "$normTitle\u0000$primaryArtist"
}

internal fun trackVariantBucketHelper(song: Song): Int {
    var mask = 0
    if (isLiveVersionSong(song)) mask = mask or 1
    if (isCoverOrRemixSong(song)) mask = mask or 2
    if (isAccompanimentSong(song)) mask = mask or 4
    return mask
}

/**
 * enrich 后二次安全过滤：严格剔除硬屏蔽与无版权/不可播条目，支持从安全备选补位；
 * 过滤后为空时严格返回空列表，绝不对已拉黑、明确屏蔽（weight == 0）或无版权不可播曲目兜底放行。
 */
internal fun filterSafePlayableSongsHelper(
    enriched: List<Song>,
    backupEnriched: List<Song> = emptyList(),
    targetSize: Int = enriched.size,
    isHardBlockedFn: (Song) -> Boolean = { false },
    hardExcludeSongKeys: Set<String> = emptySet(),
    hardExcludeTrackKeys: Set<String> = emptySet()
): List<Song> {
    if (enriched.isEmpty() && backupEnriched.isEmpty()) return emptyList()
    val cap = targetSize.coerceAtLeast(1)
    val result = ArrayList<Song>(minOf(cap, enriched.size + backupEnriched.size))
    val seenSongKeys = HashSet<String>(cap * 2)
    val seenTrackKeys = HashSet<String>(cap * 2)

    fun tryAdd(song: Song) {
        if (result.size >= cap) return
        if (isUnplayableCandidateHelper(song) || isHardBlockedFn(song)) return
        val sk = PersonalTasteProfileRepository.normalizeSongKey(song)
        if (sk in seenSongKeys || sk in hardExcludeSongKeys) return
        val tk = normalizeTrackDedupeKeyHelper(song)
        if (tk.isNotEmpty() && (tk in seenTrackKeys || tk in hardExcludeTrackKeys)) return
        if (result.any { isSameMusicTrack(it, song) }) return
        seenSongKeys.add(sk)
        if (tk.isNotEmpty()) seenTrackKeys.add(tk)
        result.add(song)
    }

    for (song in enriched) {
        tryAdd(song)
    }
    if (result.size < cap && backupEnriched.isNotEmpty()) {
        for (song in backupEnriched) {
            if (result.size >= cap) break
            tryAdd(song)
        }
    }
    return result
}
