package com.concept.music.data.kugou

import com.concept.music.data.model.SearchResult
import com.concept.music.data.model.Song
import com.google.gson.JsonElement
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.util.Locale

private val SUB_VERSION_BRACKET_TAG_REGEX = Regex("[（(\\[【]([^）)\\]】]{1,12})[）)\\]】]")
private val FULL_BRACKET_CONTENT_REGEX = Regex("[（(\\[【]([^）)\\]】]+)[）)\\]】]")
private val WHITESPACE_COLLAPSE_REGEX = Regex("\\s+")
private val LRC_INLINE_TIME_TAG_REGEX = Regex("""\[\d{1,2}:\d{2}(?:\.\d{1,3})?]""")
private val LYRIC_CREDIT_HEADER_REGEX = Regex("""(?:词|曲|编曲|制作人)\s*[:：]""")
private val CJK_CHAR_REGEX = Regex("""[\u4e00-\u9fa5]""")
private val ASCII_WORD_REGEX = Regex("""[A-Za-z]+""")
private val SENTENCE_PAUSE_REGEX = Regex("""[\s，,。！？!?、]+""")

private fun isWordCharAscii(c: Char): Boolean =
    c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_'

private fun containsAsciiWordIgnoreCase(s: String, word: String): Boolean {
    val wLen = word.length
    val sLen = s.length
    if (sLen < wLen) return false
    var i = 0
    val limit = sLen - wLen
    val firstLower = word[0]
    val firstUpper = firstLower.uppercaseChar()
    while (i <= limit) {
        val c = s[i]
        if ((c == firstLower || c == firstUpper) &&
            s.regionMatches(i, word, 0, wLen, ignoreCase = true)
        ) {
            val leftOk = i == 0 || !isWordCharAscii(s[i - 1])
            val rightOk = i + wLen == sLen || !isWordCharAscii(s[i + wLen])
            if (leftOk && rightOk) return true
        }
        i++
    }
    return false
}

private fun matchesLiveFast(text: String): Boolean {
    if (text.isEmpty()) return false
    if (containsAsciiWordIgnoreCase(text, "live") ||
        text.contains("现场") || text.contains("演唱会") ||
        text.contains("音乐节") || text.contains("巡演") ||
        text.contains("音乐会") || text.contains("跨年晚会") ||
        text.contains("纯享现场")
    ) return true
    return text.contains("unplugged", ignoreCase = true)
}

private fun matchesCoverOrRemixFast(text: String): Boolean {
    if (text.isEmpty()) return false
    if (containsAsciiWordIgnoreCase(text, "dj") ||
        containsAsciiWordIgnoreCase(text, "cover") ||
        text.contains("翻唱") || text.contains("慢摇") || text.contains("串烧") ||
        text.contains("加速") || text.contains("慢速") || text.contains("降调") ||
        text.contains("升调") || text.contains("烟嗓") || text.contains("女声版") ||
        text.contains("男声版") || text.contains("童声版") || text.contains("喊麦")
    ) return true
    // 仅当包含 '.' 且后面有 'x'/'X' 时才校验 0.[6-9]x / 1.[1-5]x
    val dot = text.indexOf('.')
    if (dot in 1 until text.length - 2) {
        val prev = text[dot - 1]
        val d = text[dot + 1]
        val x = text[dot + 2]
        if ((x == 'x' || x == 'X') &&
            ((prev == '0' && d in '6'..'9') || (prev == '1' && d in '1'..'5'))
        ) return true
    }
    return false
}

private fun matchesAccompanyFast(text: String): Boolean {
    if (text.isEmpty()) return false
    if (text.contains("伴奏")) return true
    return containsAsciiWordIgnoreCase(text, "instrumental") || containsAsciiWordIgnoreCase(text, "karaoke")
}

private fun extractFirstBracketTagFast(title: String): String {
    val len = title.length
    var i = 0
    while (i < len) {
        val c = title[i]
        if (c == '(' || c == '（' || c == '[' || c == '【') {
            var j = i + 1
            val maxJ = (i + 13).coerceAtMost(len - 1)
            while (j <= maxJ) {
                val cc = title[j]
                if (cc == ')' || cc == '）' || cc == ']' || cc == '】') {
                    return if (j > i + 1) title.substring(i + 1, j).trim() else ""
                }
                j++
            }
        }
        i++
    }
    return ""
}

internal fun inferSongVersionTag(title: String, rawRemark: String = "", rawTag: String = ""): String {
    if (matchesAccompanyFast(rawTag) || matchesAccompanyFast(rawRemark) || matchesAccompanyFast(title)) return "伴奏"
    if (matchesLiveFast(rawTag) || matchesLiveFast(rawRemark) || matchesLiveFast(title)) return "Live"
    val hasExtra = rawTag.isNotEmpty() || rawRemark.isNotEmpty()
    val combined = if (hasExtra) "$rawTag $rawRemark $title".trim() else title
    return when {
        combined.contains("dj", ignoreCase = true) || combined.contains("remix", ignoreCase = true) -> "DJ/Remix"
        combined.contains("翻唱") || combined.contains("cover", ignoreCase = true) -> "翻唱"
        combined.contains("重制") || combined.contains("remaster", ignoreCase = true) -> "重制版"
        combined.contains("原声") || combined.contains("ost", ignoreCase = true) || combined.contains("影视") || combined.contains("主题曲") || combined.contains("插曲") -> "影视原声"
        combined.contains("剧场") -> "剧场版"
        combined.contains("不插电") || combined.contains("木吉他") || combined.contains("钢琴") -> "器乐编曲"
        combined.contains("纯音乐") -> "纯音乐"
        combined.contains("合唱") || combined.contains("对唱") -> "合唱"
        combined.contains("降调") || combined.contains("加速") || combined.contains("sped", ignoreCase = true) -> "变速/调"
        rawTag.isNotBlank() && rawTag.length <= 10 -> rawTag.trim()
        else -> ""
    }
}

internal fun isLiveVersionSong(song: Song): Boolean {
    if (matchesLiveFast(song.title)) return true
    return song.versionTag.isNotEmpty() && matchesLiveFast(song.versionTag)
}

internal fun isCoverOrRemixSong(song: Song): Boolean {
    if (matchesCoverOrRemixFast(song.title)) return true
    return song.versionTag.isNotEmpty() && matchesCoverOrRemixFast(song.versionTag)
}

internal fun isAccompanimentSong(song: Song): Boolean {
    if (matchesAccompanyFast(song.title)) return true
    return song.versionTag.isNotEmpty() && matchesAccompanyFast(song.versionTag)
}

private fun hasSingerListDelim(s: String): Boolean {
    for (i in 0 until s.length) {
        when (s[i]) {
            '、', '/', ',', '&', '，' -> return true
        }
    }
    return false
}

/**
 * 判断候选版本是否与主曲属于同一原唱歌手（拒绝他人翻唱或混入陌生翻唱者，兼容 G.E.M.邓紫棋 <-> 邓紫棋 等艺名变体）
 */
internal fun MusicApiRepository.isSameOriginalArtist(primary: Song, candidate: Song): Boolean {
    val pRaw = primary.artist.trim()
    val cRaw = candidate.artist.trim()
    if (pRaw.isEmpty() || cRaw.isEmpty() || pRaw == "未知歌手" || pRaw == "群星" || cRaw == "未知歌手" || cRaw == "群星") {
        return false
    }
    val pMulti = hasSingerListDelim(pRaw)
    val cMulti = hasSingerListDelim(cRaw)
    // 90%+ 单歌手零分配快路径：优先比对有效 artistId，其次直接比对规范名
    if (!pMulti && !cMulti) {
        val pHasValidId = primary.artistId.isNotBlank() && primary.artistId != "0"
        val cHasValidId = candidate.artistId.isNotBlank() && candidate.artistId != "0"
        if (pHasValidId && cHasValidId) {
            return primary.artistId == candidate.artistId
        }
        if (pRaw.equals(cRaw, ignoreCase = true)) return true
        val pVars = extractArtistNameVariants(pRaw)
        val cVars = extractArtistNameVariants(cRaw)
        if (pVars.isEmpty() || cVars.isEmpty()) return false
        return cVars.any { it in pVars }
    }

    val pSingers = pRaw.split("、", "/", ",", "&", "，")
        .map { it.trim() }
        .filter { it.isNotBlank() && it != "未知歌手" && it != "群星" }
    val cSingers = cRaw.split("、", "/", ",", "&", "，")
        .map { it.trim() }
        .filter { it.isNotBlank() && it != "未知歌手" && it != "群星" }
    if (pSingers.isEmpty() || cSingers.isEmpty()) return false
    if (pSingers.size != cSingers.size) return false

    val pHasValidId = primary.artistId.isNotBlank() && primary.artistId != "0"
    val cHasValidId = candidate.artistId.isNotBlank() && candidate.artistId != "0"
    if (pSingers.size == 1 && pHasValidId && cHasValidId) {
        return primary.artistId == candidate.artistId
    }

    val pVariantSets = pSingers.map { extractArtistNameVariants(it) }
    val cVariantSets = cSingers.map { extractArtistNameVariants(it) }
    if (pVariantSets.any { it.isEmpty() } || cVariantSets.any { it.isEmpty() }) {
        return pSingers.map { it.lowercase(Locale.ROOT) }.toSet() ==
            cSingers.map { it.lowercase(Locale.ROOT) }.toSet()
    }
    // 每位候选歌手都必须与原曲某位歌手命中艺名变体，且原曲每位歌手都被覆盖
    val allCandidateMatched = cVariantSets.all { cSet -> pVariantSets.any { pSet -> cSet.any { it in pSet } } }
    val allPrimaryMatched = pVariantSets.all { pSet -> cVariantSets.any { cSet -> pSet.any { it in cSet } } }
    return allCandidateMatched && allPrimaryMatched
}

/**
 * 零临时集合判断两首歌是否共享任一非空哈希。
 */
private fun sharesAnyHash(a: Song, b: Song): Boolean {
    fun eqNonBlank(h1: String, h2: String): Boolean =
        h1.isNotEmpty() && h2.isNotEmpty() && h1.trim().equals(h2.trim(), ignoreCase = true)

    fun matchesSong(h: String, target: Song): Boolean {
        val clean = h.trim()
        if (clean.isEmpty()) return false
        return eqNonBlank(clean, target.hash) ||
            eqNonBlank(clean, target.hash128) ||
            eqNonBlank(clean, target.mp3Hash128) ||
            eqNonBlank(clean, target.hash320) ||
            eqNonBlank(clean, target.hashFlac) ||
            eqNonBlank(clean, target.hashHiRes)
    }

    return matchesSong(a.hash, b) ||
        matchesSong(a.hash128, b) ||
        matchesSong(a.mp3Hash128, b) ||
        matchesSong(a.hash320, b) ||
        matchesSong(a.hashFlac, b) ||
        matchesSong(a.hashHiRes, b)
}

/**
 * 判断候选曲目是否可作为搜索结果行内展开的「同歌手同曲其他版本」：
 * - 必须是同一首歌（核心歌名一致）；
 * - 必须是同一原唱歌手（排除他人翻唱）；
 * - 严格排除 Live / 现场 / 演唱会版本与 DJ 变速翻唱；
 * - 允许官方伴奏版与不同录音室/母带/OST/器乐编曲版。
 */
internal fun MusicApiRepository.isEligibleSameSingerVersion(primary: Song, candidate: Song): Boolean {
    if (sharesAnyHash(primary, candidate)) return false
    if (primary.albumAudioId > 0L && candidate.albumAudioId > 0L &&
        primary.albumAudioId == candidate.albumAudioId &&
        !isAccompanimentSong(candidate)
    ) {
        return false
    }
    val basePrimary = extractBaseSongTitle(primary.title)
    val baseCandidate = extractBaseSongTitle(candidate.title)
    if (basePrimary.isBlank() || basePrimary != baseCandidate) return false
    if (isLiveVersionSong(candidate)) return false
    if (isCoverOrRemixSong(candidate)) return false
    if (!isSameOriginalArtist(primary, candidate)) return false
    return true
}

/**
 * 同桶快速校验（调用方已确认 baseTitle 一致、非 Live/Cover 且属于同一原唱歌手，免去二次重复计算）。
 */
private fun isEligibleSameBucketVersion(primary: Song, candidate: Song, candidateIsAcc: Boolean): Boolean {
    if (sharesAnyHash(primary, candidate)) return false
    if (primary.albumAudioId > 0L && candidate.albumAudioId > 0L &&
        primary.albumAudioId == candidate.albumAudioId &&
        !candidateIsAcc
    ) {
        return false
    }
    return true
}

internal fun decorateSubVersionDisplayTag(primary: Song, candidate: Song): Song {
    val inferred = inferSongVersionTag(candidate.title, rawTag = candidate.versionTag)
    if (inferred.isNotBlank()) {
        return candidate.copy(versionTag = inferred)
    }
    val bracketMatch = extractFirstBracketTagFast(candidate.title)
    val cleanTag = when {
        bracketMatch.isNotBlank() -> bracketMatch
        candidate.album.isNotBlank() && !candidate.album.equals(primary.album, ignoreCase = true) -> "专辑版"
        candidate.isHiRes && !primary.isHiRes -> "Hi-Res 母带"
        else -> "其他版本"
    }
    return candidate.copy(versionTag = cleanTag)
}

private fun addSongHashesToSet(song: Song, set: HashSet<String>) {
    fun addOne(raw: String) {
        val c = raw.trim()
        if (c.isNotEmpty()) set.add(c.lowercase(Locale.ROOT))
    }
    addOne(song.hash)
    addOne(song.hash128)
    addOne(song.mp3Hash128)
    addOne(song.hash320)
    addOne(song.hashFlac)
    addOne(song.hashHiRes)
}

private fun songAnyHashInSet(song: Song, set: HashSet<String>): Boolean {
    fun hit(raw: String): Boolean {
        val c = raw.trim()
        return c.isNotEmpty() && c.lowercase(Locale.ROOT) in set
    }
    return hit(song.hash) || hit(song.hash128) || hit(song.mp3Hash128) ||
        hit(song.hash320) || hit(song.hashFlac) || hit(song.hashHiRes)
}

/**
 * 对单曲搜索列表按「原唱主版本 + 可展开同歌手非Live子版本（含伴奏）」进行原地归并：
 * - 若同一首歌、同一原唱在搜索结果中出现原版 + 伴奏/重制版/不同录音室版，自动选录音室原版作为主展示行，其余归入 versions；
 * - Live 版与他人翻唱保持各自独立（绝不混入原唱的更多版本展开列表）。
 */
fun MusicApiRepository.groupSearchSongsWithInlineVersions(songs: List<Song>): List<SearchSongGroupBucket> {
    if (songs.isEmpty()) return emptyList()
    val buckets = ArrayList<SearchSongGroupBucket>(songs.size)
    // 按归一化核心歌名 baseTitle 建立 O(1) 倒排桶，将跨歌名扫描从 O(N²) 降至 O(N)
    val bucketsByBaseTitle = HashMap<String, MutableList<Int>>(songs.size * 2)
    val bucketSubHashes = ArrayList<HashSet<String>?>(songs.size)

    for (i in 0 until songs.size) {
        val song = songs[i]
        if (!song.hasCopyright) continue
        if (isLiveVersionSong(song) || isCoverOrRemixSong(song)) {
            buckets.add(SearchSongGroupBucket(primary = song, subVersions = mutableListOf()))
            bucketSubHashes.add(null)
            continue
        }
        val baseTitle = extractBaseSongTitle(song.title)
        var matchedBucketIdx = -1
        if (baseTitle.isNotEmpty()) {
            val candidateBucketIndices = bucketsByBaseTitle[baseTitle]
            if (candidateBucketIndices != null) {
                for (k in 0 until candidateBucketIndices.size) {
                    val bIdx = candidateBucketIndices[k]
                    if (isSameOriginalArtist(buckets[bIdx].primary, song)) {
                        matchedBucketIdx = bIdx
                        break
                    }
                }
            }
        }
        if (matchedBucketIdx < 0) {
            val newIdx = buckets.size
            buckets.add(SearchSongGroupBucket(primary = song, subVersions = mutableListOf()))
            bucketSubHashes.add(null)
            if (baseTitle.isNotEmpty()) {
                bucketsByBaseTitle.getOrPut(baseTitle) { ArrayList(2) }.add(newIdx)
            }
        } else {
            val bucket = buckets[matchedBucketIdx]
            val songIsAcc = isAccompanimentSong(song)
            val primaryIsAcc = isAccompanimentSong(bucket.primary)
            // 若当前 bucket.primary 为伴奏或非官方原唱，而新遇到的是人声原版/官方原唱，则提拔为主行
            val shouldPromoteNewPrimary = (primaryIsAcc && !songIsAcc) ||
                (song.isOriginal && !bucket.primary.isOriginal && !songIsAcc)
            if (shouldPromoteNewPrimary) {
                val oldPrimary = bucket.primary
                if (isEligibleSameBucketVersion(song, oldPrimary, primaryIsAcc)) {
                    val decoratedOld = decorateSubVersionDisplayTag(song, oldPrimary)
                    val updatedSubs = ArrayList<Song>(bucket.subVersions.size + 1)
                    val seenKeys = HashSet<String>((bucket.subVersions.size + 2) * 2)
                    val oldKey = (decoratedOld.hash.ifBlank { decoratedOld.id }).lowercase(Locale.ROOT)
                    if (seenKeys.add(oldKey)) updatedSubs.add(decoratedOld)
                    for (sub in bucket.subVersions) {
                        val dec = decorateSubVersionDisplayTag(song, sub)
                        val key = (dec.hash.ifBlank { dec.id }).lowercase(Locale.ROOT)
                        if (seenKeys.add(key)) updatedSubs.add(dec)
                    }
                    buckets[matchedBucketIdx] = SearchSongGroupBucket(primary = song, subVersions = updatedSubs)
                    bucketSubHashes[matchedBucketIdx] = null
                }
            } else if (isEligibleSameBucketVersion(bucket.primary, song, songIsAcc)) {
                val decorated = decorateSubVersionDisplayTag(bucket.primary, song)
                val existingHashes = bucketSubHashes[matchedBucketIdx] ?: HashSet<String>(8).also { set ->
                    for (sub in bucket.subVersions) addSongHashesToSet(sub, set)
                    bucketSubHashes[matchedBucketIdx] = set
                }
                if (!songAnyHashInSet(decorated, existingHashes)) {
                    bucket.subVersions.add(decorated)
                    addSongHashesToSet(decorated, existingHashes)
                }
            }
        }
    }
    return buckets
}

class SearchSongGroupBucket(
    val primary: Song,
    val subVersions: MutableList<Song>
) {
    fun toGroup(): SearchSongVersionGroup = SearchSongVersionGroup(
        primary = primary,
        versions = subVersions.toList()
    )
}

private val lyricMetadataLineRegex = Regex(
    """^(?:[\[\(【]?)(?:词|作词|曲|作曲|编曲|制作人|制作|混音|和声|合声|伴唱|吉他|贝斯|鼓|弦乐|钢琴|录音|母带|出品|发行|监制|统筹|策划|原唱|演唱|翻唱|人声|声乐|配唱|混音师|母带师|录音室|词曲|OP|SP|Lyricist|Composer|Arranger|Producer|Vocal)\s*[:：]""",
    RegexOption.IGNORE_CASE
)
private val lyricEmTagRegex = Regex("""<em>(.*?)</em>""", RegexOption.IGNORE_CASE)
private val lyricPunctuationCleanRegex = Regex("""[，,。！？!?、；;：:“”"'《》【】\[\]()（）~～—…·]+""")

/**
 * 精准提取真实唱词正文命中片段（对齐酷狗 `/v1/search/lyric?tag=em` 响应结构）：
 * 1. 自动剥离「歌名 - 歌手」首行与「词/曲/编曲/制作人」元信息行，彻底解决截图 8 中只展示制作人头的问题；
 * 2. 优先围绕服务端 `<em>` 高亮标记（或关键词匹配位置）截取 1~2 句连贯正文唱词，并做优雅省略号收尾；
 * 3. 返回 `(snippet, isBodyHit)`，若仅命中头部元信息行而非唱词正文，则 `isBodyHit = false` 且返回空串。
 */
internal fun extractMatchedLyricBodySnippet(
    rawLyric: String,
    keyword: String,
    songTitle: String = "",
    artist: String = ""
): Pair<String, Boolean> {
    if (rawLyric.isBlank()) return "" to false
    val cleanKw = lyricPunctuationCleanRegex.replace(keyword.trim(), " ")
        .replace(WHITESPACE_COLLAPSE_REGEX, " ")
        .trim()
    val kwTokens = cleanKw.split(" ").filter { it.length >= 2 }.distinct()
        .ifEmpty { listOfNotNull(cleanKw.takeIf { it.isNotBlank() }) }
    val compactKw = cleanKw.replace(" ", "").lowercase(Locale.ROOT)
    val normTitle = songTitle.trim().lowercase(Locale.ROOT)
    val normArtist = artist.trim().lowercase(Locale.ROOT)

    val rawLines = rawLyric
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .split('\n')
        .map { it.trim() }
        .filter { it.isNotBlank() }

    data class LyricLineInfo(
        val plainText: String,
        val hasEmTag: Boolean,
        val isMetaHeader: Boolean,
        val compactPlain: String
    )

    val parsedLines = rawLines.mapIndexed { idx, line ->
        val hasEm = lyricEmTagRegex.containsMatchIn(line)
        val plain = htmlTagStripRegex.replace(line, "")
            .replace(LRC_INLINE_TIME_TAG_REGEX, "")
            .replace(WHITESPACE_COLLAPSE_REGEX, " ")
            .trim()
        val lowerPlain = plain.lowercase(Locale.ROOT)
        val isHeaderCredit = lyricMetadataLineRegex.containsMatchIn(plain) ||
            (idx == 0 && plain.contains(" - ") && (
                (normTitle.isNotBlank() && lowerPlain.contains(normTitle)) ||
                    (normArtist.isNotBlank() && lowerPlain.contains(normArtist))
                )) ||
            (idx <= 2 && LYRIC_CREDIT_HEADER_REGEX.containsMatchIn(plain))
        val compact = lyricPunctuationCleanRegex.replace(plain, "")
            .replace(" ", "")
            .lowercase(Locale.ROOT)
        LyricLineInfo(
            plainText = plain,
            hasEmTag = hasEm,
            isMetaHeader = isHeaderCredit,
            compactPlain = compact
        )
    }.filter { it.plainText.isNotBlank() }

    val bodyLines = parsedLines.filterNot { it.isMetaHeader }
    if (bodyLines.isEmpty()) return "" to false

    // 优先定位同时满足真实正文且包含 <em> 或关键词强命中的行索引
    var bestIdx = -1
    var bestLineScore = -1
    bodyLines.forEachIndexed { idx, info ->
        var lineScore = 0
        if (compactKw.length >= 2 && info.compactPlain.contains(compactKw)) {
            lineScore += 200
        }
        val tokenHits = kwTokens.count { t -> info.plainText.contains(t, ignoreCase = true) }
        if (tokenHits > 0) {
            lineScore += tokenHits * 65
        }
        if (info.hasEmTag) {
            lineScore += 90
        }
        if (lineScore > bestLineScore) {
            bestLineScore = lineScore
            bestIdx = idx
        }
    }

    if (bestIdx < 0 || bestLineScore < 65) {
        return "" to false
    }

    // 拼接命中句与紧邻的下一句（若总长合适），并居中优雅截断
    val primaryLine = bodyLines[bestIdx].plainText
    val nextLine = bodyLines.getOrNull(bestIdx + 1)?.plainText?.takeIf {
        it.length in 2..28 && primaryLine.length + it.length + 3 <= 48
    }
    val combined = if (nextLine != null) "$primaryLine · $nextLine" else primaryLine
    val snippet = if (combined.length <= 48) {
        combined
    } else {
        val anchorIdx = kwTokens.firstNotNullOfOrNull { t ->
            val pos = combined.indexOf(t, ignoreCase = true)
            if (pos >= 0) pos else null
        } ?: 0
        val windowStart = (anchorIdx - 12).coerceAtLeast(0)
        val windowEnd = (windowStart + 44).coerceAtMost(combined.length)
        val prefix = if (windowStart > 0) "…" else ""
        val suffix = if (windowEnd < combined.length) "…" else ""
        prefix + combined.substring(windowStart, windowEnd).trim() + suffix
    }
    return snippet to true
}

/**
 * 歌词搜歌「原唱优先 + 正文强匹配 + 双引擎共鸣」评分器：
 * 确保录音室原唱正版稳居第一，强力压低翻唱、Live、伴奏、DJ、加速降调及仅命中制作人头的噪音结果。
 */
internal fun scoreLyricOriginalPriority(
    song: Song,
    cleanKeyword: String,
    originalIndex: Int,
    isBodyHit: Boolean = song.matchedLyricSnippet.isNotBlank(),
    isOriginalFlag: Boolean = song.isOriginal || song.versionTag == "原唱",
    inGeneralEngine: Boolean = false
): Int {
    var score = 1000 - (originalIndex * 10)
    when {
        isCoverOrRemixSong(song) -> score -= 560
        isAccompanimentSong(song) -> score -= 480
        isLiveVersionSong(song) -> score -= 380
    }
    val bracketText = FULL_BRACKET_CONTENT_REGEX.findAll(song.title)
        .joinToString(" ") { it.groupValues[1] }
    if (bracketText.contains("版") && !bracketText.contains("原版") && !bracketText.contains("正式版") && !bracketText.contains("录音室")) {
        score -= 190
    }
    if (isOriginalFlag) score += 160
    if (inGeneralEngine && isBodyHit) score += 320
    if (song.album.isNotBlank() && !song.album.contains("单曲") && !song.album.contains("网络")) {
        score += 50
    }
    if (song.isHiRes) score += 50
    else if (song.isLossless) score += 35

    if (isBodyHit && song.matchedLyricSnippet.isNotBlank()) {
        score += 240
        val compactSnippet = lyricPunctuationCleanRegex.replace(song.matchedLyricSnippet, "")
            .replace(" ", "")
            .lowercase(Locale.ROOT)
        val compactKw = lyricPunctuationCleanRegex.replace(cleanKeyword, "")
            .replace(" ", "")
            .lowercase(Locale.ROOT)
        if (compactKw.length >= 3 && compactSnippet.contains(compactKw)) {
            score += 260
        } else {
            val kwTokens = lyricPunctuationCleanRegex.replace(cleanKeyword, " ")
                .split(WHITESPACE_COLLAPSE_REGEX).filter { it.length >= 2 }
            if (kwTokens.isNotEmpty() && kwTokens.all { song.matchedLyricSnippet.contains(it, ignoreCase = true) }) {
                score += 140
            }
        }
    } else {
        // 未真正命中唱词正文（可能仅命中词曲头），大幅压权
        score -= 220
    }
    return score
}

/**
 * 判断用户输入是否具有「歌词句搜歌」特征（避免对普通短歌名/歌手名产生无谓网络开销）
 */
internal fun isLikelyLyricQuery(keyword: String): Boolean {
    val clean = keyword.trim()
    if (clean.length < 5) return false
    if (clean.endsWith("歌单") || clean.endsWith("专辑") || clean.endsWith("合集") || clean.endsWith("OST", ignoreCase = true)) {
        return false
    }
    val cjkCount = CJK_CHAR_REGEX.findAll(clean).count()
    val englishWords = ASCII_WORD_REGEX.findAll(clean).count()
    val hasSentencePause = SENTENCE_PAUSE_REGEX.containsMatchIn(clean)
    return cjkCount >= 6 || englishWords >= 4 || (hasSentencePause && (cjkCount >= 4 || englishWords >= 3))
}

suspend fun MusicApiRepository.fetchSameSingerSongVersionsForSearch(
    song: Song,
    existingVersions: List<Song> = emptyList(),
    pageSize: Int = 25
): List<Song> {
    val mixId = song.albumAudioId.takeIf { it > 0L }
        ?: song.audioId.takeIf { it > 0L }
        ?: song.mixSongId.toLongOrNull()?.takeIf { it > 0L }
        ?: 0L

    val session = accounts.context()?.session
    val candidates = mutableListOf<Song>()
    candidates.addAll(existingVersions)

    if (mixId > 0L) {
        val params = linkedMapOf(
            "album_audio_id" to mixId.toString(),
            "appid" to "1005",
            "area_code" to "1",
            "clientver" to "12329",
            "page" to "1",
            "pagesize" to pageSize.coerceIn(1, 40).toString(),
            "show_input" to "1",
            "show_type" to "0",
            "sort" to "1",
            "type" to "0",
            "version" to "1"
        )
        params["signature"] = KugouSigner.signatureStandard(params)

        val resp = suspendRunCatching {
            transport.callAdvanced(
                path = "/v3/album_audio/related",
                host = "https://listkmrp3cdnretry.kugou.com",
                session = session,
                query = params,
                method = "GET",
                sign = false,
                includeDefaultParams = false
            )
        }.getOrNull()

        if (resp != null) {
            candidates.addAll(parseSongs(resp.data))
        }
    }

    val preFiltered = candidates
        .filter { it.hasCopyright && isEligibleSameSingerVersion(song, it) }
        .distinctBy { (it.hash.ifBlank { it.id }).lowercase(Locale.ROOT) }
    if (preFiltered.isEmpty()) return emptyList()

    val enriched = suspendRunCatching { enrichSongsPrivilegeLite(preFiltered) }.getOrDefault(preFiltered)
    val primaryHashes = song.allLowercaseHashes()
    val seenHashes = HashSet<String>(primaryHashes)
    val finalList = mutableListOf<Song>()
    for (item in enriched) {
        if (!item.hasCopyright || !isEligibleSameSingerVersion(song, item)) continue
        val itemHashes = item.allLowercaseHashes()
        if (itemHashes.isNotEmpty() && itemHashes.any { it in seenHashes }) continue
        seenHashes.addAll(itemHashes)
        finalList.add(decorateSubVersionDisplayTag(song, item))
    }
    return finalList
}

// =========================================================================
// 自建歌单云端信息编辑 & 歌单内歌曲自定义排序 & 歌单列表排序
// =========================================================================

private fun collectSongsFromMixedNode(node: JsonElement?, repo: MusicApiRepository, out: MutableList<Song>, depth: Int = 0) {
    if (node == null || node.isJsonNull || depth > 5) return
    when {
        node.isJsonArray -> {
            for (el in node.asJsonArray) {
                collectSongsFromMixedNode(el, repo, out, depth + 1)
            }
        }
        node.isJsonObject -> {
            val obj = node.asJsonObject
            val hasAudioIdentity = obj.has("FileHash") || obj.has("hash") || obj.has("SQFileHash") ||
                obj.has("HQFileHash") || obj.has("ResFileHash") || obj.has("audio_info")
            val hasSongName = obj.has("SongName") || obj.has("songname") || obj.has("song_name") || obj.has("FileName")
            if (hasAudioIdentity && hasSongName) {
                val parsed = repo.parseSong(obj)
                if (parsed.title.isNotBlank() && parsed.title != "未知歌曲" && (parsed.hash.isNotBlank() || parsed.id.isNotBlank())) {
                    out.add(parsed)
                }
            }
            for ((k, v) in obj.entrySet()) {
                if (k != "Grp" && (v.isJsonArray || v.isJsonObject)) {
                    collectSongsFromMixedNode(v, repo, out, depth + 1)
                }
            }
        }
    }
}

/**
 * 酷狗概念版原生混合搜索接口（对齐 MakcRe/KuGouMusicApi module/search_mixed.js lite 协议），
 * 对口语化半句歌词与错别字歌词具有服务端语义纠错与原唱优先能力。
 */
internal suspend fun MusicApiRepository.searchMixedLiteSongs(keyword: String): List<Song> {
    val cleanKeyword = keyword.trim()
    if (cleanKeyword.isEmpty()) return emptyList()
    val session = accounts.context()?.session
    val nowMs = System.currentTimeMillis()
    val resp = suspendRunCatching {
        transport.call(
            path = "/v3/search/mixed",
            session = session,
            method = "GET",
            query = mapOf(
                "keyword" to cleanKeyword,
                "platform" to "AndroidFilter",
                "tag" to "em",
                "area_code" to "1",
                "iscorrection" to "1",
                "cursor" to "0",
                "apiver" to "22",
                "osversion" to "15",
                "ability" to "1",
                "clientver" to "201",
                "vip_status" to "0"
            ),
            headers = mapOf(
                "x-router" to "complexsearch.kugou.com",
                "kg-clienttimems" to nowMs.toString()
            )
        )
    }.getOrNull() ?: return emptyList()

    val collected = mutableListOf<Song>()
    collectSongsFromMixedNode(resp.data, this, collected)
    if (collected.isEmpty()) {
        collectSongsFromMixedNode(resp.body, this, collected)
    }
    return collected
        .filter { it.hasCopyright }
        .distinctBy { (it.hash.ifBlank { it.id }).lowercase(Locale.ROOT) }
        .take(25)
}

suspend fun MusicApiRepository.searchByLyric(
    keyword: String,
    page: Int = 1,
    pageSize: Int = 30
): SearchResult {
    val rawKeyword = keyword.trim()
    if (rawKeyword.isEmpty()) return SearchResult(emptyList(), 0, page, pageSize)
    val cleanKeyword = lyricPunctuationCleanRegex.replace(rawKeyword, " ")
        .replace(WHITESPACE_COLLAPSE_REGEX, " ")
        .trim()
        .ifBlank { rawKeyword }
    val session = accounts.context()?.session

    suspend fun queryLyricEndpoint(kw: String): Pair<List<Triple<Song, Boolean, Boolean>>, Int> {
        val resp = suspendRunCatching {
            transport.call(
                path = "/v1/search/lyric",
                session = session,
                method = "GET",
                query = mapOf(
                    "albumhide" to "0",
                    "iscorrection" to "1",
                    "keyword" to kw,
                    "nocollect" to "0",
                    "page" to page.coerceAtLeast(1).toString(),
                    "pagesize" to pageSize.coerceIn(1, 50).toString(),
                    "platform" to "AndroidFilter",
                    "tag" to "em"
                ),
                headers = mapOf("x-router" to "complexsearch.kugou.com")
            )
        }.getOrNull() ?: return emptyList<Triple<Song, Boolean, Boolean>>() to 0

        val dataObj = resp.data.obj("data") ?: resp.data
        val respTotal = dataObj.number("total") ?: resp.data.number("total") ?: resp.body.number("total") ?: 0
        val listsArr = dataObj.arr("lists")
            ?: dataObj.arr("info")
            ?: resp.data.arr("lists")
            ?: resp.data.arr("info")
            ?: resp.body.arr("lists")
            ?: return emptyList<Triple<Song, Boolean, Boolean>>() to respTotal

        val parsed = mutableListOf<Triple<Song, Boolean, Boolean>>()
        for (el in listsArr) {
            if (!el.isJsonObject) continue
            val obj = el.asJsonObject
            val baseSong = parseSong(obj)
            if ((baseSong.title.isBlank() && baseSong.hash.isBlank()) || !baseSong.hasCopyright) continue
            val rawLyric = obj.text("lyrics")
                ?: obj.text("lyric")
                ?: obj.text("Lyric")
                ?: obj.text("Lyrics")
                ?: obj.text("matched_lyric")
                ?: obj.text("highlight_lyric")
                ?: ""
            val (bodySnippet, isBodyHit) = extractMatchedLyricBodySnippet(
                rawLyric = rawLyric,
                keyword = kw,
                songTitle = baseSong.title,
                artist = baseSong.artist
            )
            val isOrig = baseSong.isOriginal || obj.number("is_original") == 1 || obj.number("Original") == 1
            val tag = inferSongVersionTag(baseSong.title, rawRemark = obj.text("remark").orEmpty(), rawTag = baseSong.versionTag)
            val s = baseSong.copy(
                matchedLyricSnippet = if (isBodyHit) bodySnippet else "",
                versionTag = if (isOrig && tag.isBlank()) "原唱" else tag,
                isOriginal = isOrig
            )
            parsed.add(Triple(s, isBodyHit, isOrig))
        }
        return parsed to respTotal
    }

    var (rawTriples, total) = queryLyricEndpoint(cleanKeyword)
    // 若用户粘贴了一大段两三句歌词导致首查为空，自动取最具区分度的前 12 字核心句重查一次
    if (rawTriples.isEmpty() && cleanKeyword.length > 14) {
        val shorter = cleanKeyword.split(" ").firstOrNull { it.length >= 5 }?.take(14)
            ?: cleanKeyword.take(12)
        if (shorter != cleanKeyword) {
            val retry = queryLyricEndpoint(shorter)
            rawTriples = retry.first
            total = maxOf(total, retry.second)
        }
    }

    if (rawTriples.isEmpty()) return SearchResult(emptyList(), 0, page, pageSize)

    val rawSongs = rawTriples.map { it.first }
    val bodyHitByKey = HashMap<String, Boolean>()
    val origByKey = HashMap<String, Boolean>()
    val snippetByAnyHash = HashMap<String, String>()
    val tagByAnyHash = HashMap<String, String>()
    rawTriples.forEach { (s, isBody, isOrig) ->
        val keys = s.allLowercaseHashes() + setOfNotNull(s.id.takeIf { it.isNotBlank() }?.lowercase(Locale.ROOT))
        keys.forEach { k ->
            bodyHitByKey[k] = (bodyHitByKey[k] == true) || isBody
            origByKey[k] = (origByKey[k] == true) || isOrig
            if (s.matchedLyricSnippet.isNotBlank()) snippetByAnyHash.putIfAbsent(k, s.matchedLyricSnippet)
            if (s.versionTag.isNotBlank()) tagByAnyHash.putIfAbsent(k, s.versionTag)
        }
    }

    val enriched = suspendRunCatching { enrichSongsPrivilegeLite(rawSongs) }.getOrDefault(rawSongs)
    val restored = enriched.mapIndexedNotNull { idx, s ->
        if (!s.hasCopyright) return@mapIndexedNotNull null
        val origTuple = rawTriples.getOrNull(idx)
        val keys = s.allLowercaseHashes() + setOfNotNull(s.id.takeIf { it.isNotBlank() }?.lowercase(Locale.ROOT))
        val origSnippet = origTuple?.first?.matchedLyricSnippet?.takeIf { it.isNotBlank() }
            ?: keys.firstNotNullOfOrNull { snippetByAnyHash[it] }
            ?: ""
        val origTag = origTuple?.first?.versionTag?.takeIf { it.isNotBlank() }
            ?: keys.firstNotNullOfOrNull { tagByAnyHash[it] }
            ?: s.versionTag
        val isBody = origTuple?.second == true || keys.any { bodyHitByKey[it] == true }
        val isOrig = s.isOriginal || origTuple?.third == true || keys.any { origByKey[it] == true }
        Triple(
            s.copy(
                matchedLyricSnippet = s.matchedLyricSnippet.ifBlank { origSnippet },
                versionTag = origTag,
                isOriginal = isOrig
            ),
            isBody,
            isOrig
        )
    }

    val rankedSongs = restored
        .mapIndexed { idx, (s, isBody, isOrig) ->
            s to scoreLyricOriginalPriority(
                song = s,
                cleanKeyword = cleanKeyword,
                originalIndex = idx,
                isBodyHit = isBody,
                isOriginalFlag = isOrig,
                inGeneralEngine = false
            )
        }
        .sortedByDescending { it.second }
        .map { it.first }
        .distinctBy { (it.hash.ifBlank { it.id }).lowercase(Locale.ROOT) }

    return SearchResult(
        songs = rankedSongs,
        total = maxOf(total, rankedSongs.size),
        page = page,
        pageSize = pageSize
    )
}

/**
 * 将精准歌词搜歌与概念版混合搜索无缝融合进综合/单曲搜索：
 * - 普通歌名/歌手精确命中时 0 额外网络开销，不打扰原有结果；
 * - 当用户输入一句歌词（或主单曲引擎无精确歌名命中）时，并发召回 `/v1/search/lyric` 与 `/v3/search/mixed`，
 *   提取真实唱词正文并执行「双引擎共鸣 + 原唱优先」精准重排，让歌词找歌一搜即中。
 */
internal suspend fun MusicApiRepository.fuseLyricSearchIntoSongs(
    keyword: String,
    primarySongs: List<Song>,
    songTitleExactHits: Int = 0,
    hasDirectArtistHit: Boolean = false
): List<Song> = coroutineScope {
    val cleanKw = keyword.trim()
    if (cleanKw.length < 4 || hasDirectArtistHit) return@coroutineScope primarySongs
    val shouldActivate = (isLikelyLyricQuery(cleanKw) && songTitleExactHits == 0) ||
        (primarySongs.size < 5 && songTitleExactHits == 0)
    if (!shouldActivate) return@coroutineScope primarySongs

    val lyricDef = async {
        suspendRunCatching { searchByLyric(cleanKw, page = 1, pageSize = 25) }.getOrNull()?.songs.orEmpty()
    }
    val mixedDef = async {
        suspendRunCatching { searchMixedLiteSongs(cleanKw) }.getOrDefault(emptyList())
    }
    val lyricHits = lyricDef.await().filter { it.hasCopyright && it.matchedLyricSnippet.isNotBlank() }
    val mixedHits = mixedDef.await().filter { it.hasCopyright }
    if (lyricHits.isEmpty() && mixedHits.isEmpty()) return@coroutineScope primarySongs

    // 收集常规/混合引擎命中的歌曲集合（按归一化 32 位 Hash 与 核心歌名+歌手 双键识别双引擎共鸣）
    fun trackSignature(s: Song): String =
        "${extractBaseSongTitle(s.title)}|${s.artist.split("、", "/", ",", "&").firstOrNull()?.trim()?.lowercase(Locale.ROOT).orEmpty()}"

    val generalHashes = HashSet<String>()
    val generalSigs = HashSet<String>()
    (primarySongs.take(18) + mixedHits.take(15)).forEach { s ->
        s.allLowercaseHashes().forEach { generalHashes.add(it) }
        val sig = trackSignature(s)
        if (sig.length > 2) generalSigs.add(sig)
    }

    val scoredLyricSongs = lyricHits.mapIndexed { idx, song ->
        val inGeneral = song.allLowercaseHashes().any { it in generalHashes } || trackSignature(song) in generalSigs
        val sc = scoreLyricOriginalPriority(
            song = song,
            cleanKeyword = cleanKw,
            originalIndex = idx,
            isBodyHit = true,
            isOriginalFlag = song.isOriginal || song.versionTag == "原唱",
            inGeneralEngine = inGeneral
        )
        song to sc
    }.sortedByDescending { it.second }.map { it.first }

    // 合并顺序：高置信度正文命中的歌词原唱置顶 -> 混合语义结果 -> 原始单曲结果，按同一首歌 O(N) 哈希去重并保留命中唱词
    val combinedInput = ArrayList<Song>(scoredLyricSongs.size + mixedHits.size + primarySongs.size)
    combinedInput.addAll(scoredLyricSongs)
    combinedInput.addAll(mixedHits)
    combinedInput.addAll(primarySongs)
    com.concept.music.data.repository.SongIdentityIndex.deduplicateAndMergeFast(combinedInput) { prev, candidate ->
        val best = com.concept.music.data.repository.mergeTrackHigherQuality(prev, candidate)
        best.copy(
            matchedLyricSnippet = prev.matchedLyricSnippet.ifBlank { candidate.matchedLyricSnippet },
            versionTag = prev.versionTag.ifBlank { candidate.versionTag }
        )
    }
}
