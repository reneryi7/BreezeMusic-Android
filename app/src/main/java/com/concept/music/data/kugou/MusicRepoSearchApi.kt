package com.concept.music.data.kugou

import com.concept.music.data.model.AlbumItem
import com.concept.music.data.model.ArtistItem
import com.concept.music.data.model.ComplexSearchResult
import com.concept.music.data.model.Playlist
import com.concept.music.data.model.PlaylistItem
import com.concept.music.data.model.SearchIntent
import com.concept.music.data.model.SearchResult
import com.concept.music.data.model.Song
import com.google.gson.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private val SEARCH_TOKEN_CLEAN_REGEX = Regex("""[\s《》〈〉「」『』【】()（）\[\]"'“”‘’·\-_:：,，.。!！?？/\\]+""")
private val SEARCH_BRACKET_STRIP_REGEX = Regex("""[（(\[【][^）)\]】]*[）)\]】]""")
private val SEARCH_BRACKET_CAPTURE_REGEX = Regex("""[（(\[【]([^）)\]】]+)[）)\]】]""")
private val SEARCH_LATIN_PREFIX_CJK_BODY_REGEX = Regex("""^([a-z0-9][a-z0-9.\-_·\s]*?)\s*([\u4e00-\u9fa5]{2,})$""", RegexOption.IGNORE_CASE)
private val SEARCH_CJK_BODY_SPACED_LATIN_REGEX = Regex("""^([\u4e00-\u9fa5]{2,})\s+([a-z0-9][a-z0-9.\-_·\s]{1,})$""", RegexOption.IGNORE_CASE)
private val SEARCH_LATIN_SEP_REGEX = Regex("""[.\-_·\s]+""")
private val GENERIC_ARTIST_LATIN_TOKENS = setOf(
    "dj", "mc", "official", "music", "studio", "band", "feat", "ft", "vs", "tv", "ost", "live"
)
private val SEARCH_BOOK_TITLE_REGEX = Regex("""《([^》]+)》""")
private val SEARCH_ALBUM_EDITION_BRACKET_REGEX = Regex(
    """[（(\[【][^）)\]】]*(?:deluxe|edition|version|正式版|数字专辑|专辑|典藏版|纪念版|豪华版|标准版|重制版|remaster|ep|ost|原声|live|现场)[^）)\]】]*[）)\]】]""",
    RegexOption.IGNORE_CASE
)
private val SEARCH_TRAILING_BRACKET_REGEX = Regex("""[（(\[【][^）)\]】]*[）)\]】]$""")
private val SEARCH_SONG_MODIFIER_BRACKET_REGEX = Regex(
    """[（(\[【][^）)\]】]*(?:live|现场|伴奏|inst|remix|版|dj|cover|翻唱|合唱|独唱|0\.\d+x|1\.\d+x|加速|慢速|降调|升调|氛围|片段|纯享|原声|ost|medals)[^）)\]】]*[）)\]】]""",
    RegexOption.IGNORE_CASE
)
private val SEARCH_WHITESPACE_SPLIT_REGEX = Regex("""\s+""")

private fun splitSearchSongArtists(artistStr: String): List<String> =
    artistStr.split("、", "/", "&", ",", "，", "feat.", "Feat.", "FT.")
        .map { it.trim() }
        .filter { it.isNotBlank() && it != "未知歌手" && it != "群星" }

/**
 * 对已通过版权校验的搜索单曲执行「官方原唱优先 + 尊重官方热度与相关性」精排：
 * 1. 严禁无版权曲目进入结果；
 * 2. 官方认证原唱 (`isOriginal == true`) 且歌名/歌手命中搜索词稳居最前列，消除带正当后缀原唱（如 `普通人生 (说唱新版)`、`起风了 (旧版)`）被无括号翻唱反超的顽疾；
 * 3. 综合酷狗官方热度 (`heatLevel`/`ownerCount`)、正版曲库标识 (`!isLegacyCopyright`) 与原始相关性排位，温和控制音质加权，合理压低翻唱/DJ/变速/伴奏及低质山寨 UGC。
 */
internal fun MusicApiRepository.rankSongsByOriginalPriority(
    songs: List<Song>,
    keyword: String,
    respectArtistQueryOrder: Boolean = false
): List<Song> {
    val playableSongs = songs.filter { it.hasCopyright }
    if (playableSongs.size <= 1) return playableSongs

    val cleanKw = keyword.trim()
    val normKw = normalizeSearchToken(cleanKw)
    if (normKw.isEmpty()) return playableSongs

    val kwLower = cleanKw.lowercase()
    val queryParts = cleanKw.split(SEARCH_WHITESPACE_SPLIT_REGEX)
        .map { normalizeSearchToken(it) }
        .filter { it.isNotBlank() }

    // 当处于单曲搜索页且输入明显为纯歌手名（前排绝大多数曲目均为该歌手作品且歌名各异）时，尊重歌手热门代表作排序并轻微优待原唱
    if (respectArtistQueryOrder && queryParts.size == 1) {
        val sample = playableSongs.take(8)
        val artistHitCount = sample.count { s ->
            splitSearchSongArtists(s.artist).any { a -> normKw in extractArtistNameVariants(a) }
        }
        val titleHitCount = sample.count { s ->
            val nt = normalizeSearchToken(s.title)
            val bt = extractBaseSongTitle(s.title)
            nt == normKw || bt == normKw
        }
        if (artistHitCount >= 4 && titleHitCount <= 1) {
            return playableSongs.withIndex()
                .sortedWith(
                    compareByDescending<IndexedValue<Song>> { iv ->
                        val s = iv.value
                        val isArtistHit = splitSearchSongArtists(s.artist).any { a -> normKw in extractArtistNameVariants(a) }
                        var sc = 0
                        if (isArtistHit) sc += 400
                        if (s.isOriginal && !isAccompanimentSong(s) && !isCoverOrRemixSong(s)) sc += 140
                        if (!s.isLegacyCopyright) sc += 30
                        if (isAccompanimentSong(s)) sc -= 320
                        if (isCoverOrRemixSong(s)) sc -= 180
                        sc - iv.index * 18
                    }.thenBy { it.index }
                )
                .map { it.value }
        }
    }

    val kwAsksLive = kwLower.contains("live") || kwLower.contains("现场") || kwLower.contains("演唱会")
    val kwAsksAccompany = kwLower.contains("伴奏") || kwLower.contains("inst") || kwLower.contains("消音")
    val kwAsksDerivative = kwLower.contains("dj") || kwLower.contains("remix") || kwLower.contains("翻唱") ||
        kwLower.contains("cover") || kwLower.contains("0.8x") || kwLower.contains("0.9x") ||
        kwLower.contains("1.1x") || kwLower.contains("1.2x") || kwLower.contains("加速") ||
        kwLower.contains("降调") || kwLower.contains("3d")

    val hasAnyExplicitOriginalFlag = playableSongs.any { it.isOriginal }
    // 兼容极简接口或缺少 IsOriginal 字段时的回退主唱推断（优先酷狗前 5 位精准命中歌名的主唱）
    val fallbackDominantArtistNorm = if (!hasAnyExplicitOriginalFlag) {
        playableSongs.take(8)
            .filter { s ->
                val nt = normalizeSearchToken(s.title)
                val bt = extractBaseSongTitle(s.title)
                nt == normKw || bt == normKw
            }
            .flatMapIndexed { idx, s ->
                val rankWeight = (6 - idx).coerceAtLeast(1) * 2
                val qualityWeight = (if (s.isHiRes) 3 else if (s.isLossless) 2 else 1) +
                    (if (s.isVip) 2 else 0) +
                    (if (normalizeSearchToken(s.title) == normKw) 2 else 0)
                splitSearchSongArtists(s.artist).map { normalizeSearchToken(it) to (rankWeight + qualityWeight) }
            }
            .groupBy({ it.first }, { it.second })
            .mapValues { it.value.sum() }
            .maxByOrNull { it.value }?.key.orEmpty()
    } else ""

    fun songRankScore(s: Song, originalIndex: Int): Int {
        val normTitle = normalizeSearchToken(s.title)
        val baseTitle = extractBaseSongTitle(s.title)
        val songArtists = splitSearchSongArtists(s.artist)
        val songArtistVariants = songArtists.flatMap { extractArtistNameVariants(it) }.toSet()
        val isSingleArtistPartMatched = queryParts.any { p -> p.length >= 2 && p in songArtistVariants }
        val isArtistDirectlyInQuery = normKw in songArtistVariants ||
            isSingleArtistPartMatched ||
            songArtistVariants.any { v -> v.length >= 2 && normKw.contains(v) }
        val isTitlePartExactInComposite = queryParts.size >= 2 &&
            baseTitle.isNotBlank() &&
            queryParts.any { p -> p.length >= 2 && (normTitle == p || baseTitle == p) }
        val isQueryInArtistAndTitle = isArtistDirectlyInQuery &&
            baseTitle.isNotBlank() &&
            (normKw.contains(baseTitle) || isTitlePartExactInComposite)

        val titleLower = s.title.lowercase()
        val isAccompany = isAccompanimentSong(s) || titleLower.contains("伴奏") || titleLower.contains("inst")
        val isLive = isLiveVersionSong(s) || titleLower.contains("live") || titleLower.contains("现场") ||
            titleLower.contains("演唱会") || titleLower.contains("音乐节") || titleLower.contains("音乐会") ||
            titleLower.contains("盛典")
        val isDerivative = isCoverOrRemixSong(s) ||
            titleLower.contains("0.8x") || titleLower.contains("0.9x") ||
            titleLower.contains("1.1x") || titleLower.contains("1.2x") ||
            titleLower.contains("dj") || titleLower.contains("remix") ||
            titleLower.contains("铃声") || titleLower.contains("片段") ||
            titleLower.contains("3d环绕") || titleLower.contains("网友改编") ||
            titleLower.contains("催泪版") || titleLower.contains("吉他弹唱") ||
            titleLower.contains("童声版") || titleLower.contains("氛围感")

        val isExactTitle = normTitle == normKw
        val isBaseTitleExact = baseTitle.isNotBlank() && baseTitle == normKw
        val isTitleContains = normKw.length >= 2 && (normTitle.startsWith(normKw) || baseTitle.contains(normKw) || normTitle.contains(normKw))
        val isTitleHit = isExactTitle || isBaseTitleExact || isQueryInArtistAndTitle || isTitlePartExactInComposite || isTitleContains

        var score = 0
        when {
            isQueryInArtistAndTitle -> score += 640
            isExactTitle -> score += 600
            isBaseTitleExact -> {
                score += if (s.isOriginal || (!isDerivative && !isLive && !isAccompany)) 560 else 420
            }
            isTitlePartExactInComposite -> score += 520
            isTitleContains -> score += 260
            isArtistDirectlyInQuery -> score += 200
            else -> score += 120
        }

        // 官方原唱强优先（歌名或歌手命中时稳居榜首，关联曲目给温和加权避免压过同名原唱）
        if (s.isOriginal && !isAccompany && !isDerivative) {
            score += if (isTitleHit || isArtistDirectlyInQuery) 480 else 120
        } else if (!hasAnyExplicitOriginalFlag && fallbackDominantArtistNorm.isNotBlank()) {
            val isFallbackDom = songArtistVariants.contains(fallbackDominantArtistNorm)
            if (isFallbackDom && isTitleHit && !isAccompany && !isDerivative) {
                score += if (isLive) 140 else 240
            }
        }

        // 酷狗官方权威热度与正版曲库权重
        score += s.heatLevel.coerceIn(0, 6) * 35
        if (s.ownerCount > 0) {
            score += (kotlin.math.ln(s.ownerCount.toDouble() + 1.0) * 18.0).toInt().coerceAtMost(260)
        }
        if (!s.isLegacyCopyright) score += 60

        // 温和音质与封面微调（避免无名翻唱仅靠 Hi-Res 标签反超官方原唱）
        if (s.isHiRes) score += 20
        else if (s.isLossless) score += 12
        if (s.coverUrl.isNotBlank()) score += 10

        // 衍生/伴奏/Live/低热山寨 UGC 降权（用户显式检索对应词时豁免）
        if (isAccompany && !kwAsksAccompany) score -= 450
        if (isDerivative && !kwAsksDerivative) score -= 320
        if (isLive && !kwAsksLive) score -= 120
        if (s.isLegacyCopyright && !s.isOriginal && s.heatLevel == 0 && s.ownerCount in 1..300) {
            score -= 180
        }

        // 尊重酷狗官方综合相关性排序梯度
        score -= originalIndex * 16
        return score
    }

    return playableSongs.mapIndexed { idx, s -> Triple(s, songRankScore(s, idx), idx) }
        .sortedWith(compareByDescending<Triple<Song, Int, Int>> { it.second }.thenBy { it.third })
        .map { it.first }
}

internal suspend fun MusicApiRepository.searchSongsImpl(keyword: String, page: Int = 1, pageSize: Int = 50): SearchResult {
    if (keyword.isBlank()) return SearchResult(page = page, pageSize = pageSize)
    val session = accounts.context()?.session

    fun finalizeSearchSongs(rawEnriched: List<Song>): List<Song> {
        val playable = rawEnriched.filter { it.hasCopyright }
        return if (page == 1) {
            rankSongsByOriginalPriority(playable, keyword, respectArtistQueryOrder = true)
        } else {
            playable
        }
    }

    var gatewayHadRawSongs = false
    val gatewayResult = suspendRunCatching {
        val response = transport.callAdvanced(
            path = "/v2/search/song",
            session = session,
            query = mapOf(
                "keyword" to keyword,
                "page" to page.toString(),
                "pagesize" to pageSize.toString(),
                "platform" to "AndroidFilter",
                "albumhide" to "0",
                "nocollect" to "0",
                "iscorrection" to "1",
                "privilegefilter" to "0",
                "area_code" to "1",
                "dopicfull" to "1",
                "style_id" to "1"
            ),
            headers = mapOf(
                "x-router" to "complexsearch.kugou.com"
            ),
            sign = true,
            includeDefaultParams = true
        ).requireSuccess()
        val dataObj = response.data.obj("data") ?: response.data
        val rawSongs = parseSongs(response.data)
        gatewayHadRawSongs = rawSongs.isNotEmpty()
        val enriched = suspendRunCatching { enrichSongsPrivilegeLite(rawSongs) }.getOrDefault(rawSongs)
        val songs = finalizeSearchSongs(enriched)
        val total = if (rawSongs.isNotEmpty() && songs.isEmpty()) 0 else (dataObj.number("total") ?: songs.size)
        SearchResult(songs = songs, total = total, page = page, pageSize = pageSize)
    }.getOrNull()

    if (gatewayResult != null && (gatewayResult.songs.isNotEmpty() || gatewayHadRawSongs)) {
        if (page == 1 && isLikelyLyricQuery(keyword)) {
            val normKw = normalizeSearchToken(keyword)
            val exactHits = gatewayResult.songs.take(8).count { s ->
                normalizeSearchToken(s.title) == normKw || extractBaseSongTitle(s.title) == normKw
            }
            if (exactHits == 0) {
                val fused = suspendRunCatching {
                    fuseLyricSearchIntoSongs(
                        keyword = keyword,
                        primarySongs = gatewayResult.songs,
                        songTitleExactHits = 0,
                        hasDirectArtistHit = false
                    )
                }.getOrDefault(gatewayResult.songs).filter { it.hasCopyright }
                return gatewayResult.copy(songs = fused, total = maxOf(gatewayResult.total, fused.size))
            }
        }
        return gatewayResult
    }

    currentCoroutineContext().ensureActive()
    val webResult = suspendRunCatching {
        val response = transport.callAdvanced(
            path = "/song_search_v2",
            host = "https://songsearch.kugou.com",
            query = mapOf(
                "keyword" to keyword,
                "page" to page.toString(),
                "pagesize" to pageSize.toString(),
                "platform" to "WebFilter",
                "privilegefilter" to "0",
                "iscorrection" to "1"
            ),
            sign = false,
            includeDefaultParams = false
        ).requireSuccess()
        val dataObj = response.data.obj("data") ?: response.data
        val rawSongs = parseSongs(response.data)
        val enriched = suspendRunCatching { enrichSongsPrivilegeLite(rawSongs) }.getOrDefault(rawSongs)
        val songs = finalizeSearchSongs(enriched)
        val total = if (rawSongs.isNotEmpty() && songs.isEmpty()) 0 else (dataObj.number("total") ?: songs.size)
        SearchResult(songs = songs, total = total, page = page, pageSize = pageSize)
    }.getOrNull()

    if (webResult != null && webResult.songs.isNotEmpty()) return webResult

    currentCoroutineContext().ensureActive()
    return suspendRunCatching {
        val response = transport.callAdvanced(
            path = "/api/v3/search/song",
            host = "http://mobilecdnbj.kugou.com",
            query = mapOf(
                "version" to "9108",
                "keyword" to keyword,
                "page" to page.toString(),
                "pagesize" to pageSize.toString(),
                "plat" to "0",
                "area_code" to "1"
            ),
            sign = false,
            includeDefaultParams = false
        ).requireSuccess()
        val dataObj = response.data.obj("data") ?: response.data
        val rawSongs = parseSongs(response.data)
        val enriched = suspendRunCatching { enrichSongsPrivilegeLite(rawSongs) }.getOrDefault(rawSongs)
        val songs = finalizeSearchSongs(enriched)
        val total = if (rawSongs.isNotEmpty() && songs.isEmpty()) 0 else (dataObj.number("total") ?: songs.size)
        SearchResult(songs = songs, total = total, page = page, pageSize = pageSize)
    }.getOrElse {
        SearchResult(page = page, pageSize = pageSize)
    }
}

internal suspend fun MusicApiRepository.searchHotImpl(): List<String> {
    // 对齐 MakcRe/KuGouMusicApi module/search_hot.js (/api/v3/search/hot_tab, x-router: msearch.kugou.com) + /v3/search/hot 双通道
    val hotTabKeywords = suspendRunCatching {
        val response = transport.callAdvanced(
            path = "/api/v3/search/hot_tab",
            query = mapOf(
                "signature" to "ee44edb9d7155821412d220bcaf509dd",
                "appid" to "1005",
                "clientver" to "10026",
                "plat" to "0"
            ),
            headers = mapOf("x-router" to "msearch.kugou.com"),
            sign = false,
            includeDefaultParams = false
        ).requireSuccess()
        val lists = response.data.objects("list").flatMap { it.objects("keywords") }
        lists.mapNotNull { it.text("keyword") ?: it.text("name") }.filter { it.isNotBlank() }
    }.getOrNull()
    if (!hotTabKeywords.isNullOrEmpty()) return hotTabKeywords.distinct()
    currentCoroutineContext().ensureActive()
    val cdnHotKeywords = suspendRunCatching {
        val resp = transport.callAdvanced(
            path = "/api/v3/search/hot_tab",
            host = "http://msearchcdn.kugou.com",
            query = mapOf("signature" to "ee44edb9d7155821412d220bcaf509dd", "appid" to "1005", "clientver" to "10026", "plat" to "0"),
            sign = false,
            includeDefaultParams = false
        ).requireSuccess()
        resp.data.objects("list").flatMap { it.objects("keywords") }
            .mapNotNull { it.text("keyword") ?: it.text("name") }
            .filter { it.isNotBlank() }
    }.getOrNull()
    if (!cdnHotKeywords.isNullOrEmpty()) return cdnHotKeywords.distinct()
    currentCoroutineContext().ensureActive()
    val rankHotSongs = suspendRunCatching {
        rankSongs(6666, page = 1, pageSize = 20).ifEmpty { rankSongs(8888, page = 1, pageSize = 20) }
            .map { it.title.trim() }.filter { it.isNotBlank() && it != "未知歌曲" }.distinct()
    }.getOrNull()
    if (!rankHotSongs.isNullOrEmpty()) return rankHotSongs

    currentCoroutineContext().ensureActive()
    return try {
        val response = transport.callAdvanced(
            path = "/v3/search/hot",
            query = mapOf("plat" to "0", "count" to "20"),
            sign = false,
            includeDefaultParams = true
        ).requireSuccess()
        response.data.objects("info").mapNotNull { it.text("keyword") ?: it.text("tagname") }
            .ifEmpty { defaultHotKeywords() }
    } catch (c: CancellationException) {
        throw c
    } catch (_: Exception) {
        defaultHotKeywords()
    }
}

internal suspend fun MusicApiRepository.searchSuggestImpl(keyword: String): List<String> {
    if (keyword.isBlank()) return emptyList()
    // 优先对齐 MakcRe/KuGouMusicApi module/search_suggest.js (/v2/getSearchTip, x-router: searchtip.kugou.com)
    val v2Tips = suspendRunCatching {
        val response = transport.callAdvanced(
            path = "/v2/getSearchTip",
            query = mapOf(
                "keyword" to keyword,
                "MusicTipCount" to "8",
                "AlbumTipCount" to "2",
                "CorrectTipCount" to "1",
                "MVTipCount" to "0",
                "radiotip" to "1"
            ),
            headers = mapOf("x-router" to "searchtip.kugou.com"),
            sign = true,
            includeDefaultParams = true
        ).requireSuccess()
        val candidates = response.data.objects("data").flatMap { it.objects("RecordDatas") }
        candidates.mapNotNull { it.text("HintInfo") }.filter { it.isNotBlank() }.distinct()
    }.getOrNull()
    if (!v2Tips.isNullOrEmpty()) return v2Tips

    currentCoroutineContext().ensureActive()
    return try {
        val response = transport.callAdvanced(
            path = "/getSearchTip",
            host = "https://searchtip.kugou.com",
            query = mapOf("keyword" to keyword),
            sign = false,
            includeDefaultParams = false
        ).requireSuccess()
        val candidates = response.data.objects("data").flatMap { it.objects("RecordDatas") }
        candidates.mapNotNull { it.text("HintInfo") }.filter { it.isNotBlank() }.distinct()
    } catch (c: CancellationException) {
        throw c
    } catch (_: Exception) {
        emptyList()
    }
}

private fun isSearchTokenCleanChar(ch: Char): Boolean {
    if (ch.isWhitespace()) return true
    return when (ch) {
        '《', '》', '〈', '〉', '「', '」', '『', '』', '【', '】',
        '(', ')', '（', '）', '[', ']', '"', '\'', '“', '”', '‘', '’',
        '·', '-', '_', ':', '：', ',', '，', '.', '。', '!', '！', '?', '？', '/', '\\' -> true
        else -> false
    }
}

internal fun MusicApiRepository.normalizeSearchTokenImpl(raw: String): String {
    val len = raw.length
    if (len == 0) return ""
    val sb = StringBuilder(len)
    for (i in 0 until len) {
        val ch = raw[i]
        if (!isSearchTokenCleanChar(ch)) {
            sb.append(ch.lowercaseChar())
        }
    }
    return sb.toString()
}

/**
 * 提取歌手名称的严格多维别名集合：
 * 1. 完整归一化名称（如 "gem邓紫棋"）
 * 2. 括号内外主名与英文名/本名（如 "周深 (Charlie)" -> "周深", "charlie"）
 * 3. 双语前缀型艺名（拉丁艺名前缀 + 紧跟中文名，如 "G.E.M.邓紫棋"、"A-Lin黄丽玲"、"JJ 林俊杰"、"Kirsty刘瑾睿"、"LBI利比"）
 * 4. 空格分隔的中文名 + 英文艺名（如 "周杰伦 Jay"）
 * 严禁将紧贴后缀型艺名（如 "海洋Bo"、"海洋bor"、"海洋Ao"）无条件拆成 "海洋"，杜绝不同歌手错误折叠。
 */

internal fun MusicApiRepository.extractArtistNameVariantsImpl(rawName: String): Set<String> {
    val cleaned = rawName.replace("<em>", "").replace("</em>", "").trim()
    if (cleaned.isBlank() || cleaned == "未知歌手" || cleaned == "群星") return emptySet()
    val variants = LinkedHashSet<String>()

    val fullNorm = normalizeSearchToken(cleaned)
    if (fullNorm.isNotBlank()) variants.add(fullNorm)

    // 1. 提取括号外主名称与括号内别名
    val outsideBrackets = cleaned.replace(SEARCH_BRACKET_STRIP_REGEX, "").trim()
    val outsideNorm = normalizeSearchToken(outsideBrackets)
    if (outsideNorm.isNotBlank()) variants.add(outsideNorm)

    SEARCH_BRACKET_CAPTURE_REGEX.findAll(cleaned).forEach { m ->
        val insideNorm = normalizeSearchToken(m.groupValues[1])
        if (insideNorm.length >= 2 && insideNorm !in GENERIC_ARTIST_LATIN_TOKENS) {
            variants.add(insideNorm)
        }
    }

    val coreTarget = outsideBrackets.ifBlank { cleaned }

    // 2. 仅对「拉丁前缀 + 中文名」（如 G.E.M.邓紫棋 / A-Lin黄丽玲 / JJ 林俊杰 / LBI利比）提取双语别名
    SEARCH_LATIN_PREFIX_CJK_BODY_REGEX.matchEntire(coreTarget)?.let { match ->
        val latinAlias = match.groupValues[1].replace(SEARCH_LATIN_SEP_REGEX, "").lowercase()
        val cjkBody = match.groupValues[2].trim()
        if (latinAlias.length >= 2 && latinAlias !in GENERIC_ARTIST_LATIN_TOKENS) {
            variants.add(latinAlias)
            if (cjkBody.length >= 2) variants.add(cjkBody)
        }
    }

    // 3. 仅对「中文名 + 空格 + 拉丁艺名」（如 周杰伦 Jay）提取双语别名，不拆分 "海洋Bo"/"海洋bor"/"海洋Ao"
    SEARCH_CJK_BODY_SPACED_LATIN_REGEX.matchEntire(coreTarget)?.let { match ->
        val cjkBody = match.groupValues[1].trim()
        val latinSuffix = match.groupValues[2].replace(SEARCH_LATIN_SEP_REGEX, "").lowercase()
        if (latinSuffix.length >= 2 && latinSuffix !in GENERIC_ARTIST_LATIN_TOKENS) {
            if (cjkBody.length >= 2) variants.add(cjkBody)
            variants.add(latinSuffix)
        }
    }

    return variants
}

/**
 * 提取专辑的核心名称（剥离 Deluxe / 正式版 / 数字专辑 / 典藏版 / 纪念版 等括号后缀）
 */

internal fun MusicApiRepository.extractBaseAlbumNameImpl(rawAlbumName: String): String {
    val cleaned = rawAlbumName.replace("<em>", "").replace("</em>", "").trim()
    val bookMatch = SEARCH_BOOK_TITLE_REGEX.find(cleaned)
    val candidate = if (bookMatch != null && bookMatch.groupValues[1].isNotBlank()) {
        bookMatch.groupValues[1]
    } else {
        cleaned
    }
    val stripped = candidate
        .replace(SEARCH_ALBUM_EDITION_BRACKET_REGEX, "")
        .replace(SEARCH_TRAILING_BRACKET_REGEX, "")
        .trim()
    return normalizeSearchToken(stripped.ifBlank { candidate })
}

internal fun MusicApiRepository.extractBaseSongTitleImpl(rawTitle: String): String {
    val len = rawTitle.length
    if (len == 0) return ""

    // 1. 书名号提取（仅含 '《' 时才扫描，零正则）
    var candStart = 0
    var candEnd = len
    val bookOpen = rawTitle.indexOf('《')
    if (bookOpen >= 0) {
        val bookClose = rawTitle.indexOf('》', bookOpen + 1)
        if (bookClose > bookOpen + 1) {
            var hasNonWs = false
            for (k in (bookOpen + 1) until bookClose) {
                if (!rawTitle[k].isWhitespace()) {
                    hasNonWs = true
                    break
                }
            }
            if (hasNonWs) {
                candStart = bookOpen + 1
                candEnd = bookClose
            }
        }
    }

    // 2. 单遍剥除括号段并直接归一化为搜索 token（合并 3 个正则 + 多次字符串分配为 1 次 StringBuilder 扫描）
    val sb = StringBuilder(candEnd - candStart)
    var i = candStart
    while (i < candEnd) {
        val ch = rawTitle[i]
        if (ch == '(' || ch == '（' || ch == '[' || ch == '【') {
            var closeIdx = -1
            var j = i + 1
            while (j < candEnd) {
                val c = rawTitle[j]
                if (c == ')' || c == '）' || c == ']' || c == '】') {
                    closeIdx = j
                    break
                }
                j++
            }
            if (closeIdx >= 0) {
                i = closeIdx + 1
                continue
            }
        }
        if (!isSearchTokenCleanChar(ch)) {
            sb.append(ch.lowercaseChar())
        }
        i++
    }
    if (sb.isNotEmpty()) return sb.toString()
    // 若整标题皆位于括号内，则退回对 baseCandidate 做直接归一化
    for (k in candStart until candEnd) {
        val ch = rawTitle[k]
        if (!isSearchTokenCleanChar(ch)) sb.append(ch.lowercaseChar())
    }
    return sb.toString()
}

internal suspend fun MusicApiRepository.searchComplexImpl(keyword: String): ComplexSearchResult = coroutineScope {
    if (keyword.isBlank()) return@coroutineScope ComplexSearchResult()

    val songsDeferred = async { suspendRunCatching { searchSongs(keyword, page = 1, pageSize = 35) }.getOrNull() }
    val albumsDeferred = async { suspendRunCatching { searchAlbums(keyword, page = 1, pageSize = 15) }.getOrNull() }
    val playlistsDeferred = async { suspendRunCatching { searchPlaylists(keyword, page = 1, pageSize = 15) }.getOrNull() }
    val artistsDeferred = async { suspendRunCatching { searchArtists(keyword, page = 1, pageSize = 12, allowSongFallback = false) }.getOrNull() }

    val rawSongs = (songsDeferred.await()?.songs ?: emptyList()).filter { it.hasCopyright }
    val rawAlbums = albumsDeferred.await() ?: emptyList()
    val rawPlaylists = (playlistsDeferred.await() ?: emptyList())
        .filter { it.id.isNotBlank() }
        .distinctBy { it.id.trim() }
    val rawArtists = artistsDeferred.await() ?: emptyList()

    val cleanKw = keyword.trim()
    val normKw = normalizeSearchToken(cleanKw)
    if (normKw.isEmpty()) {
        return@coroutineScope ComplexSearchResult(
            songs = rawSongs,
            albums = rawAlbums,
            playlists = rawPlaylists,
            artists = emptyList(),
            intent = SearchIntent.SONG
        )
    }

    // 支持多词组合检索拆分（如 "邓紫棋 摩天动物园"、"周杰伦 范特西"、"邓紫棋 泡沫"）
    val queryParts = cleanKw.split(SEARCH_WHITESPACE_SPLIT_REGEX).map { normalizeSearchToken(it) }.filter { it.isNotBlank() }

    // 统计前 10 首歌曲中各歌手（含所有中英文别名变体）出现的频次与曲目名、专辑名匹配情况
    val top10Songs = rawSongs.take(10)
    fun splitArtists(artistStr: String): List<String> =
        artistStr.split("、", "/", "&", ",", "，", "feat.", "Feat.", "FT.")
            .map { it.trim() }
            .filter { it.isNotBlank() && it != "未知歌手" && it != "群星" }

    val artistAppearanceCount = HashMap<String, Int>()
    for (s in top10Songs) {
        val seenVariantsInSong = HashSet<String>()
        for (a in splitArtists(s.artist)) {
            for (variant in extractArtistNameVariants(a)) {
                if (variant.isNotBlank() && seenVariantsInSong.add(variant)) {
                    artistAppearanceCount[variant] = (artistAppearanceCount[variant] ?: 0) + 1
                }
            }
        }
    }

    // 统计前 10 首歌曲中歌名（或核心歌名）与搜索词匹配的曲目数
    val songTitleMatchCount = top10Songs.count { s ->
        val normTitle = normalizeSearchToken(s.title)
        val baseTitle = extractBaseSongTitle(s.title)
        normTitle == normKw || baseTitle == normKw ||
            (normKw.length >= 2 && (normTitle.startsWith(normKw) || baseTitle.contains(normKw)))
    }

    // 统计前 10 首歌曲中所属专辑 (song.album) 与搜索词精确匹配的不同曲目数（用于识别《范特西》《叶惠美》《摩天动物园》等专辑搜索）
    val distinctAlbumTrackTitles = top10Songs.filter { s ->
        val normSongAlb = normalizeSearchToken(s.album)
        val baseSongAlb = extractBaseAlbumName(s.album)
        normSongAlb.isNotBlank() && (
            normSongAlb == normKw || baseSongAlb == normKw ||
                (queryParts.size >= 2 && queryParts.any { p -> p.length >= 2 && (normSongAlb == p || baseSongAlb == p) })
            )
    }.map { extractBaseSongTitle(it.title).ifBlank { normalizeSearchToken(it.title) } }.toSet()
    val distinctAlbumTrackCount = distinctAlbumTrackTitles.size

    // 构建候选歌手池（合并接口返回歌手与前排歌曲的主唱歌手）
    val candidatePool = mutableListOf<ArtistItem>()
    candidatePool.addAll(rawArtists.filter { it.id.isNotBlank() && it.id != "0" })
    for (song in top10Songs) {
        if (song.artistId.isNotBlank() && song.artistId != "0") {
            val primaryName = splitArtists(song.artist).firstOrNull().orEmpty()
            val primaryVariants = extractArtistNameVariants(primaryName)
            if (primaryName.isNotBlank() && candidatePool.none { existing ->
                    existing.id == song.artistId || extractArtistNameVariants(existing.name).intersect(primaryVariants).isNotEmpty()
                }
            ) {
                candidatePool.add(
                    ArtistItem(
                        id = song.artistId,
                        name = primaryName,
                        avatarUrl = song.coverUrl
                    )
                )
            }
        }
    }

    // 识别搜索词是否直接命中知名歌手本人（支持“邓紫棋”命中“G.E.M.邓紫棋”，同时排除搜索“勋章”时单曲数为5且不在前排唱歌的同名冷门账号）
    val verifiedDirectArtists = candidatePool.mapNotNull { artist ->
        val variants = extractArtistNameVariants(artist.name)
        if (variants.isEmpty()) return@mapNotNull null
        val appearances = variants.maxOfOrNull { artistAppearanceCount[it] ?: 0 } ?: 0
        val isCatalogRich = artist.songCount >= 20 || artist.albumCount >= 2
        val isExactOrCoreName = normKw in variants
        val isContainedMatch = normKw.length >= 2 && variants.any { v ->
            v.contains(normKw) || (v.length >= 2 && normKw.contains(v) && queryParts.size == 1)
        }

        // 核心防误判规则：若歌手名虽然等于搜索词（如“勋章”），但前排热门单曲没有一首是TA唱的，且前排单曲歌名本身就是“勋章”，
        // 说明用户搜的是歌曲《勋章》，该歌手只是撞名冷门账号，必须剔除！
        if (appearances == 0 && songTitleMatchCount >= 2) {
            return@mapNotNull null
        }
        if (appearances == 0 && !isCatalogRich) {
            return@mapNotNull null
        }

        val score = when {
            isExactOrCoreName && appearances >= 3 -> 130 + appearances * 5
            isExactOrCoreName && isCatalogRich && songTitleMatchCount == 0 -> 115
            isExactOrCoreName && appearances >= 1 && isCatalogRich -> 100
            isContainedMatch && appearances >= 4 -> 96 + appearances * 3
            isContainedMatch && isCatalogRich && songTitleMatchCount == 0 && appearances >= 2 -> 92
            else -> 0
        }
        if (score >= 90) artist to score else null
    }
        .sortedWith(compareByDescending<Pair<ArtistItem, Int>> { it.second }.thenByDescending { it.first.songCount })
        .map { it.first }
        .distinctBy { extractArtistNameVariants(it.name).firstOrNull() ?: normalizeSearchToken(it.name) }
        .toMutableList()

    // 判断显式意图后缀或特征词
    val explicitPlaylistQuery = cleanKw.endsWith("歌单") || cleanKw.endsWith("合集") || cleanKw.endsWith("精选集") ||
        cleanKw.contains("歌单") || cleanKw.contains("必听") || cleanKw.contains("全歌曲") ||
        cleanKw.contains("背景音乐") || cleanKw.contains("助眠") || cleanKw.contains("车载")
    val explicitAlbumQuery = cleanKw.endsWith("专辑") || cleanKw.endsWith("原声带") || cleanKw.endsWith("OST", ignoreCase = true)

    // 匹配专辑（支持完整专辑名、剥离版本后缀的核心专辑名、以及“歌手 + 专辑名”组合检索）
    val exactAlbumMatch = rawAlbums.firstOrNull { alb ->
        val normAlb = normalizeSearchToken(alb.name)
        val baseAlb = extractBaseAlbumName(alb.name)
        val albArtistVariants = extractArtistNameVariants(alb.artist)
        val isDirectAlbumName = (normAlb == normKw || baseAlb == normKw) && normAlb.isNotBlank()
        val isCompositeArtistAlbum = queryParts.size >= 2 &&
            queryParts.any { p -> p in albArtistVariants } &&
            queryParts.any { p -> p.length >= 2 && (normAlb == p || baseAlb == p) }
        val isNotSingleTrack = alb.songCount == 0 || alb.songCount >= 2
        (isDirectAlbumName || isCompositeArtistAlbum) && isNotSingleTrack
    }

    // 识别“歌手 + 专辑名”或纯专辑名搜索信号：
    // 1. 存在精确匹配专辑且无同名主打歌 (songTitleMatchCount == 0，如《范特西》《叶惠美》)
    // 2. 存在精确匹配专辑且前10首单曲中包含该专辑的 >= 2 首不同曲目（如搜《摩天动物园》《新的心跳》《启示录》）
    // 3. 用户输入了“歌手 + 专辑名”复合词且命中该歌手的专辑
    val isCompositeAlbumHit = exactAlbumMatch != null && queryParts.size >= 2 &&
        queryParts.any { p -> p in extractArtistNameVariants(exactAlbumMatch.artist) }
    val isStrongAlbumIntent = exactAlbumMatch != null && (
        explicitAlbumQuery ||
            isCompositeAlbumHit ||
            songTitleMatchCount == 0 ||
            distinctAlbumTrackCount >= 2 ||
            (exactAlbumMatch.songCount >= 5 && songTitleMatchCount <= 1)
        )

    // 严格约束歌单意图匹配：仅当歌单名与搜索词精确相等或以较长搜索词开头（绝不用宽泛的 contains 劫持歌手/专辑搜索）
    val exactPlaylistMatch = rawPlaylists.firstOrNull { pl ->
        val normPl = normalizeSearchToken(pl.name)
        (normPl == normKw || (normKw.length >= 4 && normPl.startsWith(normKw))) && pl.trackCount >= 5
    }

    // 综合判定用户的真实搜索意图 SearchIntent
    val topArtistAppearances = verifiedDirectArtists.firstOrNull()?.let { art ->
        extractArtistNameVariants(art.name).maxOfOrNull { artistAppearanceCount[it] ?: 0 } ?: 0
    } ?: 0

    val searchIntent: SearchIntent = when {
        explicitPlaylistQuery && rawPlaylists.isNotEmpty() -> SearchIntent.PLAYLIST
        explicitAlbumQuery && rawAlbums.isNotEmpty() -> SearchIntent.ALBUM
        // 若用户搜的是单词歌手名（如“邓紫棋”、“G.E.M.邓紫棋”、“GEM”、“鹿晗”），且命中直接歌手
        verifiedDirectArtists.isNotEmpty() && queryParts.size == 1 && !isStrongAlbumIntent && (
            topArtistAppearances >= 3 || songTitleMatchCount <= 1
            ) -> SearchIntent.ARTIST
        // 若命中高置信度专辑（如《范特西》《叶惠美》《摩天动物园》或“周杰伦 范特西”），优先判定为专辑意图 ALBUM
        isStrongAlbumIntent -> SearchIntent.ALBUM
        // 若单词直接命中知名歌手且非专辑/单曲
        verifiedDirectArtists.isNotEmpty() && queryParts.size == 1 && songTitleMatchCount <= 1 -> SearchIntent.ARTIST
        // 若前排有多首同名歌曲及翻唱/Live版本（如搜“勋章”、“光年之外”），判定为单曲意图 SONG
        songTitleMatchCount >= 2 -> SearchIntent.SONG
        exactAlbumMatch != null -> SearchIntent.ALBUM
        exactPlaylistMatch != null && verifiedDirectArtists.isEmpty() && songTitleMatchCount == 0 -> SearchIntent.PLAYLIST
        verifiedDirectArtists.isNotEmpty() -> SearchIntent.ARTIST
        else -> SearchIntent.SONG
    }

    // 根据搜索意图对单曲进行精细化优先级重排
    val rankedSongs = when {
        searchIntent == SearchIntent.SONG -> {
            rankSongsByOriginalPriority(rawSongs, cleanKw, respectArtistQueryOrder = false)
        }
        searchIntent == SearchIntent.ARTIST && verifiedDirectArtists.isNotEmpty() -> {
            val targetVariants = extractArtistNameVariants(verifiedDirectArtists.first().name)
            rawSongs.withIndex()
                .sortedWith(
                    compareByDescending<IndexedValue<Song>> { iv ->
                        splitArtists(iv.value.artist).any { a -> extractArtistNameVariants(a).intersect(targetVariants).isNotEmpty() }
                    }.thenBy { it.index }
                )
                .map { it.value }
        }
        searchIntent == SearchIntent.ALBUM && exactAlbumMatch != null -> {
            val targetAlbNorm = normalizeSearchToken(exactAlbumMatch.name)
            val targetAlbBase = extractBaseAlbumName(exactAlbumMatch.name)
            rawSongs.withIndex()
                .sortedWith(
                    compareByDescending<IndexedValue<Song>> { iv ->
                        val sAlb = normalizeSearchToken(iv.value.album)
                        val sAlbBase = extractBaseAlbumName(iv.value.album)
                        iv.value.albumId == exactAlbumMatch.id ||
                            (sAlb.isNotBlank() && (sAlb == targetAlbNorm || sAlbBase == targetAlbBase))
                    }.thenBy { it.index }
                )
                .map { it.value }
        }
        else -> rawSongs
    }

    // 智能歌词搜歌融合：当输入为歌词句或单曲意图无精确歌名/歌手命中时，并发融合 /v1/search/lyric 与 /v3/search/mixed 精准定位原唱
    val finalRankedSongs = if (searchIntent == SearchIntent.SONG && verifiedDirectArtists.isEmpty()) {
        val exactTitleHits = rankedSongs.take(8).count { s ->
            normalizeSearchToken(s.title) == normKw || extractBaseSongTitle(s.title) == normKw
        }
        suspendRunCatching {
            fuseLyricSearchIntoSongs(
                keyword = cleanKw,
                primarySongs = rankedSongs,
                songTitleExactHits = exactTitleHits,
                hasDirectArtistHit = false
            )
        }.getOrDefault(rankedSongs).filter { it.hasCopyright }
    } else {
        rankedSongs
    }

    // 解析原唱歌手、主歌手或专辑创作者信息
    var primaryArtistItem: ArtistItem? = null
    val finalArtists: List<ArtistItem> = when (searchIntent) {
        SearchIntent.ARTIST -> {
            if (verifiedDirectArtists.isNotEmpty()) {
                val first = verifiedDirectArtists[0]
                val enrichedFirst = if (first.id.isNotBlank() && (first.avatarUrl.isBlank() || (first.songCount == 0 && first.albumCount == 0))) {
                    suspendRunCatching { artistDetail(first.id) }.getOrNull()?.let { detailed ->
                        first.copy(
                            name = detailed.name.ifBlank { first.name },
                            avatarUrl = detailed.avatarUrl.ifBlank { first.avatarUrl },
                            songCount = if (detailed.songCount > 0) detailed.songCount else first.songCount,
                            albumCount = if (detailed.albumCount > 0) detailed.albumCount else first.albumCount,
                            intro = detailed.intro.ifBlank { first.intro }
                        )
                    } ?: first
                } else first
                verifiedDirectArtists[0] = enrichedFirst
                primaryArtistItem = enrichedFirst
            }
            verifiedDirectArtists.take(3)
        }
        SearchIntent.SONG, SearchIntent.ALBUM -> {
            val topHit = finalRankedSongs.firstOrNull()
            val targetArtistName = if (searchIntent == SearchIntent.ALBUM && exactAlbumMatch != null && exactAlbumMatch.artist.isNotBlank() && exactAlbumMatch.artist != "未知歌手" && exactAlbumMatch.artist != "群星") {
                splitArtists(exactAlbumMatch.artist).firstOrNull().orEmpty()
            } else {
                topHit?.let { splitArtists(it.artist).firstOrNull() }.orEmpty()
            }
            val targetVariants = extractArtistNameVariants(targetArtistName)
            if (targetVariants.isNotEmpty()) {
                val fromPool = candidatePool.firstOrNull { extractArtistNameVariants(it.name).intersect(targetVariants).isNotEmpty() }
                val baseOrig = fromPool ?: if (topHit != null && topHit.artistId.isNotBlank() && topHit.artistId != "0") {
                    ArtistItem(
                        id = topHit.artistId,
                        name = targetArtistName,
                        avatarUrl = topHit.coverUrl
                    )
                } else null
                if (baseOrig != null && baseOrig.id.isNotBlank() && baseOrig.id != "0") {
                    primaryArtistItem = if (baseOrig.songCount == 0 && baseOrig.albumCount == 0) {
                        suspendRunCatching { artistDetail(baseOrig.id) }.getOrNull()?.let { detailed ->
                            baseOrig.copy(
                                name = detailed.name.ifBlank { baseOrig.name },
                                avatarUrl = detailed.avatarUrl.ifBlank { baseOrig.avatarUrl },
                                songCount = if (detailed.songCount > 0) detailed.songCount else baseOrig.songCount,
                                albumCount = if (detailed.albumCount > 0) detailed.albumCount else baseOrig.albumCount,
                                intro = detailed.intro.ifBlank { baseOrig.intro }
                            )
                        } ?: baseOrig
                    } else baseOrig
                }
            }
            if (searchIntent == SearchIntent.ALBUM && primaryArtistItem != null) listOf(primaryArtistItem) else emptyList()
        }
        else -> emptyList()
    }

    // 对齐综合搜索体验：按相关性排序专辑与歌单，仅在单曲意图下剔除毫无关联的噪音歌单/专辑，保留同名专辑与关联结果
    val sortedAlbums = rawAlbums.sortedByDescending { alb ->
        val normAlb = normalizeSearchToken(alb.name)
        val baseAlb = extractBaseAlbumName(alb.name)
        when {
            normAlb == normKw || baseAlb == normKw -> 120
            queryParts.size >= 2 && queryParts.any { p -> p.length >= 2 && (normAlb == p || baseAlb == p) } -> 110
            normAlb.startsWith(normKw) -> 85
            normAlb.contains(normKw) -> 65
            else -> 10
        }
    }

    val finalAlbums = when (searchIntent) {
        SearchIntent.ALBUM -> sortedAlbums
        SearchIntent.ARTIST -> {
            val targetVariants = primaryArtistItem?.let { extractArtistNameVariants(it.name) }.orEmpty()
            sortedAlbums.filter { alb ->
                targetVariants.isEmpty() ||
                    extractArtistNameVariants(alb.artist).intersect(targetVariants).isNotEmpty() ||
                    targetVariants.any { v -> normalizeSearchToken(alb.name).contains(v) }
            }.ifEmpty { sortedAlbums.take(6) }
        }
        SearchIntent.SONG -> {
            // 单曲意图下：若存在同名或高度匹配的专辑（如搜《新的心跳》《七里香》《光年之外》），保留展示在综合页！
            sortedAlbums.filter { alb ->
                val normAlb = normalizeSearchToken(alb.name)
                val baseAlb = extractBaseAlbumName(alb.name)
                normAlb == normKw || baseAlb == normKw
            }.take(4)
        }
        SearchIntent.PLAYLIST -> sortedAlbums.take(4)
    }

    val sortedPlaylists = rawPlaylists.sortedByDescending { pl ->
        val normPl = normalizeSearchToken(pl.name)
        when {
            normPl == normKw -> 100
            normPl.startsWith(normKw) -> 85
            normPl.contains(normKw) -> 70
            else -> 20
        }
    }

    val finalPlaylists = when (searchIntent) {
        SearchIntent.SONG -> {
            // 若是如《勋章》这类纯单曲搜索且歌单与搜索词毫无字面关联，过滤无关噪音歌单；若歌单标题包含该曲名则保留
            sortedPlaylists.filter { pl ->
                normalizeSearchToken(pl.name).contains(normKw)
            }.take(6)
        }
        SearchIntent.ALBUM -> sortedPlaylists.filter { pl ->
            normalizeSearchToken(pl.name).contains(normKw)
        }.take(6)
        SearchIntent.PLAYLIST -> sortedPlaylists
        SearchIntent.ARTIST -> sortedPlaylists
    }.filter { it.id.isNotBlank() }.distinctBy { it.id.trim() }

    ComplexSearchResult(
        songs = finalRankedSongs,
        albums = finalAlbums,
        playlists = finalPlaylists,
        artists = finalArtists,
        intent = searchIntent,
        primaryArtist = primaryArtistItem
    )
}

internal suspend fun MusicApiRepository.searchAlbumsImpl(keyword: String, page: Int = 1, pageSize: Int = 30): List<AlbumItem> {
    if (keyword.isBlank()) return emptyList()
    val session = accounts.context()?.session

    val fromGateway = suspendRunCatching {
        val response = transport.callAdvanced(
            path = "/v1/search/album",
            session = session,
            query = mapOf(
                "keyword" to keyword,
                "page" to page.toString(),
                "pagesize" to pageSize.toString(),
                "platform" to "AndroidFilter",
                "iscorrection" to "1",
                "category" to "1"
            ),
            headers = mapOf(
                "x-router" to "complexsearch.kugou.com",
                "kg-tid" to "1"
            ),
            sign = true,
            includeDefaultParams = true
        )
        parseAlbumItems(response.data)
    }.getOrNull()
    if (!fromGateway.isNullOrEmpty()) return fromGateway

    currentCoroutineContext().ensureActive()
    return suspendRunCatching {
        val response = transport.callAdvanced(
            path = "/api/v3/search/album",
            host = "http://mobilecdnbj.kugou.com",
            query = mapOf(
                "keyword" to keyword,
                "page" to page.toString(),
                "pagesize" to pageSize.toString(),
                "version" to "9108",
                "plat" to "0"
            ),
            sign = false,
            includeDefaultParams = false
        )
        parseAlbumItems(response.data)
    }.getOrDefault(emptyList())
}

internal fun MusicApiRepository.parseAlbumItems(root: JsonObject): List<AlbumItem> {
    val dataObj = root.obj("data") ?: root
    val array = listOf("lists", "info", "data", "record", "albums", "album_list").asSequence()
        .mapNotNull { dataObj.arr(it) ?: root.arr(it) }.firstOrNull() ?: return emptyList()
    return array.filter { it.isJsonObject }.map { it.asJsonObject }.mapNotNull { o ->
        val id = (o.text("albumid") ?: o.text("album_id") ?: o.text("AlbumID") ?: o.text("id") ?: "").trim()
        if (id.isBlank() || id == "0") return@mapNotNull null
        val name = (o.text("albumname") ?: o.text("album_name") ?: o.text("AlbumName") ?: o.text("name") ?: "精选专辑")
            .replace("<em>", "").replace("</em>", "").trim()
        val singersJoined = listOfNotNull(
            o.objects("authors").takeIf { it.isNotEmpty() },
            o.objects("singers").takeIf { it.isNotEmpty() },
            o.objects("Singers").takeIf { it.isNotEmpty() }
        ).firstOrNull()?.mapNotNull {
            it.text("author_name") ?: it.text("name") ?: it.text("singername")
        }?.filter { it.isNotBlank() }?.joinToString("、")
        val artist = (o.text("singername") ?: o.text("singer") ?: o.text("author_name")
            ?: o.text("SingerName") ?: o.text("singer_name")
            ?: singersJoined?.takeIf { it.isNotBlank() }
            ?: "未知歌手")
            .replace("<em>", "").replace("</em>", "").trim()
        val coverRaw = o.text("img") ?: o.text("pic") ?: o.text("imgurl") ?: o.text("sizable_cover") ?: o.text("album_img") ?: o.text("cover")
        val count = o.number("songcount") ?: o.number("song_count") ?: o.number("audio_count") ?: 0
        val pubDate = (o.text("publishtime") ?: o.text("publish_date") ?: o.text("publish_time") ?: "").take(10)
        val intro = (o.text("intro") ?: "").replace("<em>", "").replace("</em>", "").trim()
        val company = o.text("publish_company") ?: o.text("company") ?: ""
        AlbumItem(
            id = id,
            name = name,
            artist = artist,
            coverUrl = imageUrl(coverRaw),
            songCount = count,
            publishDate = pubDate,
            intro = intro,
            company = company
        )
    }
}

internal suspend fun MusicApiRepository.searchPlaylistsImpl(keyword: String, page: Int = 1, pageSize: Int = 30): List<PlaylistItem> {
    if (keyword.isBlank()) return emptyList()
    val session = accounts.context()?.session

    val fromGateway = suspendRunCatching {
        val response = transport.callAdvanced(
            path = "/v1/search/special",
            session = session,
            query = mapOf(
                "keyword" to keyword,
                "page" to page.toString(),
                "pagesize" to pageSize.toString(),
                "platform" to "AndroidFilter",
                "iscorrection" to "1"
            ),
            headers = mapOf(
                "x-router" to "complexsearch.kugou.com",
                "kg-tid" to "1"
            ),
            sign = true,
            includeDefaultParams = true
        )
        parsePlaylistItems(response.data)
    }.getOrNull()
    if (!fromGateway.isNullOrEmpty()) return fromGateway

    currentCoroutineContext().ensureActive()
    return suspendRunCatching {
        val response = transport.callAdvanced(
            path = "/api/v3/search/special",
            host = "http://mobilecdnbj.kugou.com",
            query = mapOf(
                "keyword" to keyword,
                "page" to page.toString(),
                "pagesize" to pageSize.toString(),
                "version" to "9108",
                "plat" to "0"
            ),
            sign = false,
            includeDefaultParams = false
        )
        parsePlaylistItems(response.data)
    }.getOrDefault(emptyList())
}

internal fun MusicApiRepository.parsePlaylistItems(root: JsonObject): List<PlaylistItem> {
    val dataObj = root.obj("data") ?: root
    val array = listOf("lists", "info", "data", "special").asSequence()
        .mapNotNull { dataObj.arr(it) ?: root.arr(it) }.firstOrNull() ?: return emptyList()
    val seenIds = HashSet<String>()
    return array.filter { it.isJsonObject }.map { it.asJsonObject }.mapNotNull { o ->
        val gid = (o.text("global_collection_id") ?: o.text("gid") ?: "").trim()
        val specialId = (o.text("specialid")?.takeIf { it != "0" } ?: o.text("id")?.takeIf { it != "0" } ?: "").trim()
        val id = gid.ifBlank { specialId }
        if (id.isBlank() || !seenIds.add(id)) return@mapNotNull null
        val parsedGid = Playlist.parseCollectionGid(gid)
        val createUserId = (o.text("suid")?.takeIf { it != "0" }
            ?: o.text("userid")?.takeIf { it != "0" }
            ?: parsedGid?.ownerUid
            ?: "").trim()
        val createListId = (o.text("slid")?.takeIf { it != "0" }
            ?: parsedGid?.ownerListId
            ?: if (parsedGid == null) specialId else "").trim()
        val name = (o.text("specialname") ?: o.text("name") ?: "精选歌单")
            .replace("<em>", "").replace("</em>", "").trim()
        val coverRaw = o.text("img") ?: o.text("pic") ?: o.text("imgurl") ?: o.text("cover") ?: o.text("flexible_cover")
        val playCount = o.text("play_count")?.toLongOrNull()
            ?: o.text("playcount")?.toLongOrNull()
            ?: o.text("total_play_count")?.toLongOrNull()
            ?: 0L
        val trackCount = o.number("song_count") ?: o.number("songcount") ?: o.number("count") ?: 0
        val creator = (o.text("nickname") ?: o.text("username") ?: "酷狗音乐")
            .replace("<em>", "").replace("</em>", "").trim()
        val intro = (o.text("intro") ?: o.text("description") ?: "")
            .replace("<em>", "").replace("</em>", "").trim()
        val resolvedCover = imageUrl(coverRaw)
        cacheCollectedPlaylistMeta(
            Playlist(
                id = id,
                title = name,
                coverUrl = resolvedCover,
                trackCount = trackCount,
                playCount = if (playCount > 0L) playCount.toString() else "",
                description = intro,
                creatorName = creator,
                isCreatedByMe = false,
                isFavorite = false,
                globalCollectionId = gid,
                listCreateUserid = createUserId,
                listCreateListid = createListId,
                listCreateGid = gid,
                specialId = specialId
            )
        )
        PlaylistItem(
            id = id,
            name = name,
            coverUrl = resolvedCover,
            playCount = playCount,
            trackCount = trackCount,
            creatorName = creator,
            intro = intro
        )
    }
}

internal suspend fun MusicApiRepository.searchArtistsImpl(
    keyword: String,
    page: Int = 1,
    pageSize: Int = 30,
    allowSongFallback: Boolean = true
): List<ArtistItem> = coroutineScope {
    if (keyword.isBlank()) return@coroutineScope emptyList()
    val session = accounts.context()?.session

    val gatewayDef = async {
        suspendRunCatching {
            val response = transport.callAdvanced(
                path = "/v1/search/author",
                session = session,
                query = mapOf(
                    "keyword" to keyword,
                    "page" to page.toString(),
                    "pagesize" to pageSize.toString(),
                    "platform" to "AndroidFilter",
                    "iscorrection" to "1"
                ),
                headers = mapOf(
                    "x-router" to "complexsearch.kugou.com",
                    "kg-tid" to "1"
                ),
                sign = true,
                includeDefaultParams = true
            )
            parseArtistItems(response.data).ifEmpty { parseArtistItems(response.body) }
        }.getOrNull()
    }

    val cdnDef = async {
        suspendRunCatching {
            val response = transport.callAdvanced(
                path = "/api/v3/search/singer",
                host = "http://mobilecdnbj.kugou.com",
                query = mapOf(
                    "version" to "9108",
                    "keyword" to keyword,
                    "page" to page.toString(),
                    "pagesize" to pageSize.toString(),
                    "plat" to "0"
                ),
                sign = false,
                includeDefaultParams = false
            )
            parseArtistItems(response.data).ifEmpty { parseArtistItems(response.body) }
        }.getOrNull()
    }

    val fromGateway = gatewayDef.await().orEmpty()
    val fromCdn = cdnDef.await().orEmpty()

    val mergedRaw = when {
        fromGateway.isNotEmpty() && fromCdn.isNotEmpty() -> {
            val cdnById = fromCdn.associateBy { it.id }
            val cdnByName = fromCdn.associateBy { it.name.lowercase() }
            val combined = fromGateway.map { gw ->
                val cdn = cdnById[gw.id] ?: cdnByName[gw.name.lowercase()]
                if (cdn != null) {
                    gw.copy(
                        avatarUrl = gw.avatarUrl.ifBlank { cdn.avatarUrl },
                        songCount = maxOf(gw.songCount, cdn.songCount),
                        albumCount = maxOf(gw.albumCount, cdn.albumCount),
                        intro = gw.intro.ifBlank { cdn.intro }
                    )
                } else gw
            }.toMutableList()
            val seenIds = combined.map { it.id }.toHashSet()
            fromCdn.forEach { cdn ->
                if (seenIds.add(cdn.id)) combined.add(cdn)
            }
            combined
        }
        fromGateway.isNotEmpty() -> fromGateway
        fromCdn.isNotEmpty() -> fromCdn
        else -> emptyList()
    }

    val baseList = if (mergedRaw.isNotEmpty()) {
        mergedRaw
    } else if (!allowSongFallback) {
        return@coroutineScope emptyList()
    } else {
        suspendRunCatching {
            val songs = searchSongs(keyword, page = 1, pageSize = 20).songs
            val artists = mutableListOf<ArtistItem>()
            val seen = mutableSetOf<String>()
            for (song in songs) {
                val artistId = song.artistId.trim()
                val artistName = song.artist.split("、", "/", "&", ",").firstOrNull()?.trim().orEmpty()
                if (artistId.isNotBlank() && artistId != "0" && artistName.isNotBlank() && artistName != "未知歌手" && seen.add(artistId)) {
                    artists.add(
                        ArtistItem(
                            id = artistId,
                            name = artistName,
                            avatarUrl = song.coverUrl,
                            songCount = 0,
                            albumCount = 0
                        )
                    )
                    if (artists.size >= pageSize) break
                }
            }
            artists
        }.getOrDefault(emptyList())
    }

    // 并发通过 artistDetail 补全前排歌手的头像与单曲/专辑数量（解决歌手分类页部分歌手无头像或作品数为空的问题）
    baseList.mapIndexed { idx, item ->
        async {
            if (idx < 12 && item.id.isNotBlank() && item.id != "0" &&
                (item.avatarUrl.isBlank() || (item.songCount == 0 && item.albumCount == 0))
            ) {
                val detailed = suspendRunCatching { artistDetail(item.id) }.getOrNull()
                val mergedItem = if (detailed != null) {
                    item.copy(
                        name = item.name.ifBlank { detailed.name },
                        avatarUrl = item.avatarUrl.ifBlank { detailed.avatarUrl },
                        songCount = maxOf(item.songCount, detailed.songCount),
                        albumCount = maxOf(item.albumCount, detailed.albumCount),
                        intro = item.intro.ifBlank { detailed.intro }
                    )
                } else item
                if (mergedItem.avatarUrl.isBlank()) {
                    val fallbackCover = suspendRunCatching {
                        artistSongs(item.id, page = 1, pageSize = 3).firstOrNull { it.coverUrl.isNotBlank() }?.coverUrl
                            ?: artistAlbums(item.id, page = 1, pageSize = 3).firstOrNull { it.coverUrl.isNotBlank() }?.coverUrl
                    }.getOrNull().orEmpty()
                    if (fallbackCover.isNotBlank()) mergedItem.copy(avatarUrl = fallbackCover) else mergedItem
                } else mergedItem
            } else item
        }
    }.map { it.await() }
}

internal fun MusicApiRepository.parseArtistItems(root: JsonObject): List<ArtistItem> {
    val dataObj = root.obj("data") ?: root
    val array = listOf("lists", "info", "data", "author", "authors", "singer").asSequence()
        .mapNotNull { dataObj.arr(it) ?: root.arr(it) }.firstOrNull() ?: return emptyList()
    return array.filter { it.isJsonObject }.map { it.asJsonObject }.mapNotNull { o ->
        val baseObj = o.obj("base")
        val extraObj = o.obj("extra")
        val id = (o.text("AuthorID") ?: o.text("AuthorId") ?: o.text("author_id")
            ?: o.text("singerid") ?: o.text("SingerId") ?: o.text("SingerID")
            ?: baseObj?.text("author_id") ?: o.text("id") ?: "").trim()
        if (id.isBlank() || id == "0") return@mapNotNull null
        val rawName = o.text("AuthorName") ?: o.text("author_name")
            ?: o.text("singername") ?: o.text("SingerName")
            ?: baseObj?.text("author_name") ?: o.text("name") ?: return@mapNotNull null
        val name = rawName.replace("<em>", "").replace("</em>", "").trim()
        if (name.isBlank()) return@mapNotNull null
        val avatarRaw = o.text("Avatar") ?: o.text("avatar")
            ?: o.text("SizableAvatar") ?: o.text("sizable_avatar")
            ?: o.text("AuthorPic") ?: o.text("author_pic")
            ?: o.text("ImgUrl") ?: o.text("imgurl") ?: o.text("img") ?: o.text("pic")
            ?: baseObj?.text("sizable_avatar") ?: baseObj?.text("avatar")
        val songCount = o.number("AudioCount") ?: o.number("audio_count")
            ?: o.number("SongCount") ?: o.number("songcount") ?: o.number("song_count")
            ?: o.number("ComplexCount") ?: extraObj?.number("audio_count") ?: baseObj?.number("audio_count") ?: 0
        val albumCount = o.number("AlbumCount") ?: o.number("album_count")
            ?: o.number("albumcount") ?: extraObj?.number("album_count") ?: baseObj?.number("album_count") ?: 0
        val intro = (o.text("intro") ?: extraObj?.text("intro") ?: baseObj?.text("intro") ?: "")
            .replace("<em>", "").replace("</em>", "").trim()
        ArtistItem(
            id = id,
            name = name,
            avatarUrl = imageUrl(avatarRaw),
            songCount = songCount,
            albumCount = albumCount,
            intro = intro
        )
    }
}

// 专辑曲目列表（网关签名 /v1/album_audio/lite + /v2/get_res_privilege/lite 音质补全 + CDN 备用双通道）

internal fun MusicApiRepository.defaultHotKeywords(): List<String> = listOf(
    // 实时热搜榜兜底热歌歌名（不显示写死的歌手名）
)
