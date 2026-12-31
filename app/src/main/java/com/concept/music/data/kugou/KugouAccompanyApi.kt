package com.concept.music.data.kugou

import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.Song
import com.google.gson.JsonObject
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/**
 * 酷狗云端三层官方伴奏高精度解析引擎（彻底根治 Issue #11）：
 * - **Tier 1（VIP 魔法多轨）**：`hash_multitrack` + `/v5/url?quality=magic_acappella` → `.mkv` 双音轨（Track 0=离线 AI 伴奏，0ms 歌词偏移）；
 * - **Tier 2（官方曲库原版/KTV版高品伴奏）**：保留英文空格检索词 + 严格量化打分（`原版伴奏 > KTV版伴奏 > 官方伴奏`、`FLAC > 320 > 128`、严拒消音/变调/纯器乐翻弹/Live串版/`|Δdur| > 6s`）；
 * - **Tier 3（酷狗唱唱白名单伴奏池）**：`mp3Hash128` 优先 + 保留空格 `fileName` + 白名单门禁（仅放行 `song_type in {0, 6}`，严拒 `song_type=3` 劣质消音/自制/Live/错时长）+ 直走 `cmd=25` 多 CDN 遍历 + 3s `Range: bytes=0-63` 探活过滤 403/404 死链；
 * - **严防串回原唱**：全链路校验 `resolvedHash !in originalHashes`，无高质官方伴奏时干净抛出 `NoOfficialAccompanyAvailableException`，绝不静默伪装成伴奏。
 */
internal object KugouAccompanyMatcher {

    private const val NSONGACSING_SIGN_SALT = "*s&iN#G70*"
    private const val TRACKER_CMD25_KEY_SALT = "kgcloudv2"
    private const val MAX_ALLOWED_DURATION_DIFF_MS = 6_000L

    private val DESCRIPTIVE_TRAILING_BRACKET_REGEX = Regex(
        """\s*[（(\[【][^）)\]】]{1,40}[）)\]】]\s*$"""
    )

    private val ACCOMPANY_TITLE_STRIP_REGEX = Regex(
        """(?:[（(\[【]\s*(?:(?:原版|官方|高品|无损|高清|和声|纯)?(?:ktv版?)?伴奏(?:版|带)?|原版ktv伴奏|instrumental|inst\.?|karaoke|off\s*vocal)\s*[）)\]】]|\s*[-–—]\s*(?:(?:原版|官方|高品|无损|高清|和声|纯)?(?:ktv版?)?伴奏(?:版|带)?|instrumental|inst\.?|karaoke|off\s*vocal)|\s+(?:(?:原版|官方|高品|无损|高清|和声|纯)?(?:ktv版?)?伴奏(?:版|带)?|instrumental|inst\.?|karaoke|off\s*vocal)\b)""",
        RegexOption.IGNORE_CASE
    )

    private val WHITESPACE_RUN_REGEX = Regex("""\s+""")

    private val ARTIST_SPLIT_REGEX = Regex(
        """[、/,&+，]|\s+(?:feat\.?|ft\.?|&|x)\s+""",
        RegexOption.IGNORE_CASE
    )

    private val ACCOMPANY_POSITIVE_MARKER_REGEX = Regex(
        """(?:伴奏|instrumental|\binst\b|karaoke|off\s*vocal|backing\s*track)""",
        RegexOption.IGNORE_CASE
    )

    private val DISQUALIFYING_ACCOMPANY_KEYWORDS = listOf(
        "消音", "降调", "升调", "变调", "降key", "升key",
        "钢琴", "吉他", "古筝", "小提琴", "大提琴", "笛子", "箫", "萨克斯", "唢呐", "二胡", "琵琶", "尤克里里", "八音盒", "口琴",
        "自制", "翻唱", "清唱", "串烧", "铃声", "片段", "dj", "remix", "mashup", "慢摇", "加快", "0.8x", "1.2x"
    )

    private val LIVE_VERSION_KEYWORDS = listOf(
        "live", "现场", "演唱会", "音乐节", "巡演", "unplugged", "不插电"
    )

    private val NSONG_REMARK_REJECT_KEYWORDS = listOf(
        "消音", "自制", "翻唱", "纯音乐", "降调", "升调", "变调", "钢琴", "吉他", "小提琴", "古筝", "笛子", "萨克斯", "dj", "remix"
    )

    private val HEX_32_REGEX = Regex("^[0-9a-fA-F]{32}$")

    internal fun isValidHexHash(hash: String?): Boolean =
        !hash.isNullOrBlank() && HEX_32_REGEX.matches(hash.trim())

    /**
     * 收集原曲自身全部关联 Hash（小写集合），用于严防伴奏接口误返原唱 Hash。
     */
    internal fun collectOriginalSongHashes(song: Song): Set<String> {
        val set = HashSet<String>(8)
        fun add(raw: String?) {
            val h = raw?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (isValidHexHash(h)) set.add(h)
        }
        add(song.hash)
        add(song.hash128)
        add(song.mp3Hash128)
        add(song.hash320)
        add(song.hashFlac)
        add(song.hashHiRes)
        return set
    }

    /**
     * 构造伴奏查询用歌曲名：**完整保留英文单词间空格与原始大小写**（修复 `Cruel Summer` 被压成 `cruelsummer` 导致匹配落空），
     * 仅剔除末尾附加括号注释。
     */
    internal fun cleanQueryTitleForAccompany(rawTitle: String): String {
        var cur = rawTitle.trim()
        // 先去除已有伴奏尾缀
        cur = ACCOMPANY_TITLE_STRIP_REGEX.replace(cur, " ").trim()
        // 最多剥离 2 层末尾描述性括号（如 "(《大鱼海棠》印象曲)"），避免把主歌名误删空
        repeat(2) {
            val next = DESCRIPTIVE_TRAILING_BRACKET_REGEX.replace(cur, "").trim()
            if (next.isNotBlank() && next != cur) {
                cur = next
            }
        }
        return cur.replace(WHITESPACE_RUN_REGEX, " ").trim().ifBlank { rawTitle.trim() }
    }

    /**
     * 构造酷狗唱唱伴奏池查询 Seed Hash 序列：
     * 严格按 **`mp3Hash128 → hash128 → hash320 → hash → hashFlac → hashHiRes`** 去重排序，
     * 确保 KTV 库主索引键 128k MP3 Hash 永远优先命中。
     */
    internal fun buildAccompanySeedHashes(song: Song): List<String> {
        val ordered = LinkedHashSet<String>(6)
        fun add(raw: String?) {
            val h = raw?.trim()?.uppercase(Locale.ROOT).orEmpty()
            if (isValidHexHash(h)) ordered.add(h)
        }
        add(song.mp3Hash128)
        add(song.hash128)
        add(song.hash320)
        add(song.hash)
        add(song.hashFlac)
        add(song.hashHiRes)
        return ordered.toList()
    }

    /**
     * 酷狗唱唱伴奏接口 `optimal_matching_accompany_2_listen.do` 签名算法：
     * 严格对齐官方协议：`md5(sorted_key=value_joined_by_& + "*s&iN#G70*").substring(8, 24)`
     */
    internal fun buildNsongacsingSign(params: Map<String, String>): String {
        val sorted = params.toSortedMap().entries.joinToString("&") { "${it.key}=${it.value}" }
        val md5 = KugouSigner.md5("$sorted$NSONGACSING_SIGN_SALT")
        return if (md5.length >= 24) md5.substring(8, 24) else md5
    }

    internal fun buildTrackerCmd25Key(hash: String): String {
        return KugouSigner.md5("${hash.trim().lowercase(Locale.ROOT)}$TRACKER_CMD25_KEY_SALT")
    }

    private fun normalizeForCoreTitleCompare(raw: String): String {
        val stripped = cleanQueryTitleForAccompany(raw)
            .lowercase(Locale.ROOT)
        val sb = StringBuilder(stripped.length)
        for (ch in stripped) {
            if (ch.isLetterOrDigit()) sb.append(ch)
        }
        return sb.toString()
    }

    private fun isSameArtistForAccompany(primary: Song, candidate: Song): Boolean {
        val pRaw = primary.artist.trim()
        val cRaw = candidate.artist.trim()
        if (pRaw.isEmpty() || cRaw.isEmpty() || pRaw == "未知歌手" || pRaw == "群星" || cRaw == "未知歌手" || cRaw == "群星") {
            return false
        }
        val pId = primary.artistId.trim()
        val cId = candidate.artistId.trim()
        if (pId.isNotEmpty() && pId != "0" && cId.isNotEmpty() && cId != "0" && pId == cId) {
            return true
        }
        if (pRaw.equals(cRaw, ignoreCase = true)) return true
        val pTokens = pRaw.split(ARTIST_SPLIT_REGEX).map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.toSet()
        val cTokens = cRaw.split(ARTIST_SPLIT_REGEX).map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.toSet()
        if (pTokens.isEmpty() || cTokens.isEmpty()) return false
        return pTokens.any { it in cTokens }
    }

    private fun containsAnyKeyword(textLower: String, keywords: List<String>): Boolean {
        for (kw in keywords) {
            if (textLower.contains(kw)) return true
        }
        return false
    }

    /**
     * Tier 2 官方曲库伴奏候选严格量化打分器（不满足硬门槛返回 `null` 直接淘汰）：
     * - 必须明确带有伴奏标记（或有效独立 `accompanyHash`），且不能与原曲 Hash 重合；
     * - 必须同歌手且核心歌名一致；
     * - 严拒 `消音 / 降调 / 升调 / 钢琴 / 吉他 / 小提琴 / Live(原曲非Live) / 自制 / 翻唱 / DJ / Remix`；
     * - 双方时长 `>= 15s` 时，要求 `|Δdur| <= 6,000ms`（彻底剔除器乐错版、Live 延长版与残缺版）；
     * - 优先级打分：`原版伴奏 > KTV版伴奏 > 官方伴奏 > 伴奏` + 音质加分（`FLAC > 320 > 128`）+ 时长贴合度加分。
     */
    internal fun scoreOfficialCatalogAccompanyCandidate(
        original: Song,
        candidate: Song,
        originalHashes: Set<String> = collectOriginalSongHashes(original)
    ): Int? {
        if (!candidate.hasCopyright) return null
        val candBestHash = candidate.hashFlac.ifBlank {
            candidate.hash320.ifBlank { candidate.hash128.ifBlank { candidate.hash } }
        }.trim().lowercase(Locale.ROOT)
        if (!isValidHexHash(candBestHash)) return null
        val candHashes = collectOriginalSongHashes(candidate)
        if (candBestHash in originalHashes || candHashes.any { it in originalHashes }) return null

        val candTitleLower = candidate.title.lowercase(Locale.ROOT)
        val origTitleLower = original.title.lowercase(Locale.ROOT)

        // 1. 候选必须明确是伴奏曲目
        if (!ACCOMPANY_POSITIVE_MARKER_REGEX.containsMatchIn(candTitleLower)) {
            return null
        }

        // 2. 硬拒绝劣质消音/变调/单乐器翻弹/二创（除非原曲标题本身包含该词）
        for (badKw in DISQUALIFYING_ACCOMPANY_KEYWORDS) {
            if (candTitleLower.contains(badKw) && !origTitleLower.contains(badKw)) {
                return null
            }
        }

        // 3. Live 属性严格一致
        val origIsLive = containsAnyKeyword(origTitleLower, LIVE_VERSION_KEYWORDS) || isLiveVersionSong(original)
        val candIsLive = containsAnyKeyword(candTitleLower, LIVE_VERSION_KEYWORDS) || isLiveVersionSong(candidate)
        if (candIsLive && !origIsLive) return null

        // 4. 歌手与核心主歌名强一致
        val origArtist = original.artist.trim()
        if (origArtist.isNotBlank() && origArtist != "未知歌手" && origArtist != "群星") {
            if (!isSameArtistForAccompany(original, candidate)) return null
        }
        val origCore = normalizeForCoreTitleCompare(original.title)
        val candCore = normalizeForCoreTitleCompare(candidate.title)
        if (origCore.isBlank() || candCore.isBlank()) return null
        if (origCore != candCore) return null

        // 5. 严格时长偏差门禁 (<= 6s)
        var durDiffMs = Long.MAX_VALUE
        if (original.durationMs >= 15_000L && candidate.durationMs >= 15_000L) {
            durDiffMs = abs(candidate.durationMs - original.durationMs)
            if (durDiffMs > MAX_ALLOWED_DURATION_DIFF_MS) return null
        }

        var score = 0
        score += when {
            candTitleLower.contains("原版伴奏") || candTitleLower.contains("原版ktv") -> 120
            candTitleLower.contains("ktv版伴奏") || candTitleLower.contains("ktv伴奏") -> 105
            candTitleLower.contains("官方伴奏") -> 95
            candTitleLower.contains("伴奏") || candTitleLower.contains("instrumental") || candTitleLower.contains("off vocal") -> 70
            else -> 50
        }

        // 音质加分：官方无损 FLAC > 320k HQ > 128k
        score += when {
            isValidHexHash(candidate.hashFlac) || candidate.isLossless -> 40
            isValidHexHash(candidate.hash320) || candidate.quality == "320" -> 25
            else -> 10
        }

        // 时长精准贴合加分
        if (durDiffMs <= 1_500L) score += 20
        else if (durDiffMs <= 3_000L) score += 10

        return score
    }

    /**
     * Tier 3 酷狗唱唱 `nsongacsing` 伴奏池白名单质量门禁：
     * - 仅放行 `song_type in {0, 6}`（原版官方伴奏 / 官方打分伴奏），彻底封杀 `song_type == 3`（128k `_erasur` 糊闷消音）；
     * - `remark` 与 `songname` 不得含 `消音 / 自制 / 翻唱 / 纯音乐 / 变调 / 单乐器` 以及非原曲的 `Live / 现场`；
     * - 有效 32 位 Hash 且不得与原曲 Hash 重合；
     * - 双方时长 `>= 15s` 时 `|Δdur| <= 6,000ms`。
     */
    internal fun parseAndValidateNsongacsingItem(
        original: Song,
        item: JsonObject,
        originalHashes: Set<String> = collectOriginalSongHashes(original)
    ): String? {
        val songType = item.number("song_type") ?: item.number("songType") ?: -1
        if (songType != 0 && songType != 6) return null

        val accHash = (item.text("hash")
            ?: item.text("accompany_hash")
            ?: item.text("file_hash")
            ?: item.text("FileHash")
            ?: "").trim().lowercase(Locale.ROOT)
        if (!isValidHexHash(accHash)) return null
        if (accHash in originalHashes) return null

        val origTitleLower = original.title.lowercase(Locale.ROOT)
        val origIsLive = containsAnyKeyword(origTitleLower, LIVE_VERSION_KEYWORDS) || isLiveVersionSong(original)
        val remarkLower = (item.text("remark") ?: item.text("Remark") ?: "").lowercase(Locale.ROOT)
        val songNameLower = (item.text("songname") ?: item.text("song_name") ?: item.text("filename") ?: "").lowercase(Locale.ROOT)
        val combinedMeta = "$remarkLower $songNameLower"

        if (containsAnyKeyword(combinedMeta, NSONG_REMARK_REJECT_KEYWORDS)) return null
        if (!origIsLive && containsAnyKeyword(combinedMeta, LIVE_VERSION_KEYWORDS)) return null

        // 时长校验
        val rawDur = (item.number("timelength")
            ?: item.number("time_length")
            ?: item.number("duration")
            ?: item.number("play_time")
            ?: 0).toLong()
        val respDurMs = when {
            rawDur in 1L..10_000L -> rawDur * 1000L
            rawDur > 10_000L -> rawDur
            else -> 0L
        }
        if (original.durationMs >= 15_000L && respDurMs >= 15_000L) {
            if (abs(respDurMs - original.durationMs) > MAX_ALLOWED_DURATION_DIFF_MS) {
                return null
            }
        }
        return accHash
    }

    /**
     * 提取响应体中的全部候选流地址（主 `url` 数组/字段 + `backup_url` / `backupUrl`），去重保序供逐个 `Range` 探活。
     */
    internal fun extractAllCandidateStreamUrls(obj: JsonObject): List<String> {
        val urls = LinkedHashSet<String>(6)
        fun addNormalized(raw: String?) {
            if (raw.isNullOrBlank()) return
            val trimmed = raw.trim()
            val normalized = when {
                trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
                trimmed.startsWith("//") -> "https:$trimmed"
                else -> null
            }
            if (!normalized.isNullOrBlank()) urls.add(normalized)
        }
        fun addFromKey(target: JsonObject, key: String) {
            val el = target.get(key) ?: return
            when {
                el.isJsonPrimitive -> addNormalized(el.asString)
                el.isJsonArray -> {
                    for (item in el.asJsonArray) {
                        if (item.isJsonPrimitive) addNormalized(item.asString)
                    }
                }
            }
        }

        addFromKey(obj, "url")
        addFromKey(obj, "play_url")
        addFromKey(obj, "playUrl")
        obj.obj("trans_param")?.let { addFromKey(it, "url") }
        obj.objects("trans_param").forEach { addFromKey(it, "url") }
        addFromKey(obj, "backup_url")
        addFromKey(obj, "backupUrl")
        return urls.toList()
    }
}

// 单例懒加载伴奏探活客户端（3s 超时 + 禁自动重定向 + 公网 DNS，直击 SecurityGuards 零分配快路径并复用连接池）
private val accompanyProbeClient: okhttp3.OkHttpClient by lazy {
    NetworkClientProvider.baseClient.newBuilder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .callTimeout(3, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .dns(com.concept.music.util.SecurityGuards.publicOnlyDns)
        .build()
}

private const val ACCOMPANY_RESOLVE_TOTAL_TIMEOUT_MS = 12_000L

/**
 * 对候选伴奏直链执行 3 秒超时的 `Range: bytes=0-63` 探活校验，精准过滤 `fspc` HTTP 403/404 死链：
 * - 强制切入 `Dispatchers.IO` 执行同步探活，彻底杜绝伴奏切歌时主线程抛 `NetworkOnMainThreadException`；
 * - 仅接受 HTTP 206 / 200 且返回有效非空非 HTML 响应体的真实音频直链；
 * - 对 HTTP 206 短范围响应读完剩余几十字节并正常 `close()` 归还连接池，仅对 HTTP 200 大响应或异常状态调 `cancel()`。
 */
internal suspend fun MusicApiRepository.probeAccompanyUrlAlive(url: String): Boolean = withContext(Dispatchers.IO) {
    if (url.isBlank()) return@withContext false
    if (!com.concept.music.service.AppPermissionManager.isPermissionEnabled(
            com.concept.music.service.AppPermissionType.NETWORK_ACCESS
        )
    ) {
        return@withContext false
    }
    if (!com.concept.music.util.SecurityGuards.isSafeExternalMediaUrl(url)) {
        return@withContext false
    }
    val parentJob = currentCoroutineContext()[Job]
    val activeCall = AtomicReference<okhttp3.Call?>(null)
    val cancelHandle = parentJob?.invokeOnCompletion { cause ->
        if (cause != null) activeCall.get()?.cancel()
    }
    try {
        currentCoroutineContext().ensureActive()
        suspendRunCatching {
            com.concept.music.util.SecurityGuards.executeSafeExternalMediaGet(
                baseClient = accompanyProbeClient,
                initialUrl = url,
                headers = mapOf(
                    "Range" to "bytes=0-63",
                    "User-Agent" to "Android15-1070-11440-46-0-DiscoveryDRADProtocol-wifi"
                ),
                maxRedirects = 3,
                onCallCreated = { call ->
                    activeCall.set(call)
                    if (parentJob?.isCancelled == true) call.cancel()
                }
            ).use { resp ->
                if (resp.code != 206 && resp.code != 200) {
                    activeCall.get()?.cancel()
                    return@use false
                }
                val contentType = resp.header("Content-Type").orEmpty().lowercase(Locale.ROOT)
                if (contentType.contains("text/html") || contentType.contains("application/json")) {
                    activeCall.get()?.cancel()
                    return@use false
                }
                val body = resp.body ?: return@use false
                val contentLen = body.contentLength()
                val bodyStream = body.byteStream()
                val probeBytes = ByteArray(64)
                val firstRead = bodyStream.read(probeBytes, 0, 16)
                if (firstRead < 4) {
                    activeCall.get()?.cancel()
                    return@use false
                }
                // 206 小切片（<=256B）顺手耗尽剩余字节让 OkHttp 干净归还 TCP/TLS 连接复用，消除后续 ExoPlayer 重复握手
                if (resp.code == 206 && contentLen in 1L..256L) {
                    var drained = firstRead
                    while (drained < 256) {
                        val n = bodyStream.read(probeBytes)
                        if (n <= 0) break
                        drained += n
                    }
                } else {
                    activeCall.get()?.cancel()
                }
                true
            }
        }.getOrDefault(false)
    } finally {
        cancelHandle?.dispose()
    }
}

/**
 * Tier 1：VIP 官方魔法多轨伴奏（`magic_acappella` `.mkv` 双音轨，Track 0 = 伴奏，0ms 歌词同步）。
 */
internal suspend fun MusicApiRepository.resolveMagicMultiTrackAccompany(
    song: Song,
    session: KugouSession?
): PlaybackResult? {
    val token = session?.token.orEmpty()
    val userId = session?.userId?.takeIf { it.isNotBlank() && it != "0" } ?: return null
    if (token.isBlank()) return null

    var multitrackHash = song.hashMultitrack.trim().lowercase(Locale.ROOT)
    if (!KugouAccompanyMatcher.isValidHexHash(multitrackHash)) {
        // 尝试从 /v2/get_res_privilege/lite 补全 hash_multitrack（仅登录态按需发 1 次轻量请求）
        val enriched = suspendRunCatching { enrichSongsPrivilegeLite(listOf(song)).firstOrNull() }.getOrNull()
        multitrackHash = enriched?.hashMultitrack?.trim()?.lowercase(Locale.ROOT).orEmpty()
    }
    if (!KugouAccompanyMatcher.isValidHexHash(multitrackHash)) return null

    val d = device()
    val effectiveDfid = resolveEffectiveDfid()
    val vipToken = session.vipToken?.takeIf { it.isNotBlank() } ?: token
    val clientTime = System.currentTimeMillis() / 1000
    val salt = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
    val targetHash = song.hash
        .ifBlank { song.hash320 }
        .ifBlank { song.hash128 }
        .ifBlank { song.mp3Hash128 }
        .ifBlank { song.hashFlac }
        .trim().lowercase(Locale.ROOT)
    if (!KugouAccompanyMatcher.isValidHexHash(targetHash)) return null

    val key = KugouSigner.md5("${targetHash}185672dd44712f60bb1736df5a377e823116${d.mid}$userId")
    val query = linkedMapOf(
        "album_id" to (song.albumId.ifBlank { "0" }),
        "area_code" to "1",
        "hash" to targetHash,
        "ssa_flag" to "is_fromtrack",
        "version" to "11440",
        "page_id" to "967177915",
        "quality" to "magic_acappella",
        "album_audio_id" to song.albumAudioId.toString(),
        "behavior" to "play",
        "pid" to "411",
        "cmd" to "26",
        "pidversion" to "3001",
        "ppage_id" to "356753938,823673182,967485191",
        "cdnBackup" to "1",
        "clientver" to "11440",
        "appid" to "3116",
        "mid" to d.mid,
        "dfid" to effectiveDfid,
        "clienttime" to clientTime.toString(),
        "userid" to userId,
        "token" to token,
        "vip_type" to "6",
        "vip_token" to vipToken,
        "vipType" to "6",
        "vipToken" to vipToken,
        "key" to key
    )
    val sortedParams = query.toSortedMap().entries.joinToString("") { "${it.key}=${it.value}" }
    query["signature"] = KugouSigner.md5("$salt$sortedParams$salt")

    val headers = mapOf(
        "x-router" to "tracker.kugou.com",
        "dfid" to effectiveDfid,
        "mid" to d.mid,
        "clienttime" to clientTime.toString()
    )
    val cdnRouterHeaders = mapOf(
        "x-router" to "trackercdn.kugou.com",
        "dfid" to effectiveDfid,
        "mid" to d.mid,
        "clienttime" to clientTime.toString()
    )

    // tracker.kugou.com 主路由本身会经 KugouTransport 自动故障转移至 gateway/gatewayretry，避免重复请求；仅补正交 trackercdn 兜底
    val resp = suspendRunCatching {
        transport.callAdvanced(
            path = "/v5/url",
            host = "https://tracker.kugou.com",
            session = session,
            query = query,
            headers = headers,
            sign = false,
            includeDefaultParams = false
        )
    }.getOrNull()?.takeIf { KugouAccompanyMatcher.extractAllCandidateStreamUrls(it.data).isNotEmpty() }
        ?: suspendRunCatching {
            transport.callAdvanced(
                path = "/v5/url",
                session = session,
                query = query,
                headers = cdnRouterHeaders,
                sign = false,
                includeDefaultParams = false
            )
        }.getOrNull()
        ?: return null

    val data = resp.data
    val isFreePart = (data.number("is_free_part") ?: data.number("IsFreePart") ?: 0) == 1 ||
        (data.number("priv_status") ?: -1) == 0
    if (isFreePart) return null

    val candidateUrls = KugouAccompanyMatcher.extractAllCandidateStreamUrls(data)
    // 严格要求返回容器为 .mkv/.mka 双轨分轨流，避免服务端静默降级返回单轨原唱 .mp3/.flac
    val mkvUrls = candidateUrls.filter { u ->
        val low = u.lowercase(Locale.ROOT)
        low.contains(".mkv") || low.contains(".mka") ||
            (data.text("extName") ?: data.text("extname") ?: "").equals("mkv", ignoreCase = true)
    }
    if (mkvUrls.isEmpty()) return null

    val aliveUrl = mkvUrls.firstOrNull { probeAccompanyUrlAlive(it) } ?: return null
    val fSize = data.longVal("fileSize") ?: data.longVal("file_size") ?: 0L
    val bRate = (data.number("bitRate") ?: data.number("bitrate") ?: 320).toInt().coerceAtLeast(192)
    return PlaybackResult(
        url = aliveUrl,
        actualQuality = AudioQuality.HIGH,
        bitrateKbps = bRate,
        fileSizeByte = fSize,
        isFreePart = false,
        resolvedHash = multitrackHash,
        accompanySourceType = AccompanySourceType.MAGIC_MULTITRACK,
        isMultiTrackMkv = true
    )
}

/**
 * Tier 2：酷狗官方曲库高品/无损原版伴奏精确打分解析（SQ FLAC > 320k HQ > 128k）。
 */
internal suspend fun MusicApiRepository.resolveOfficialCatalogAccompany(
    song: Song,
    session: KugouSession?,
    preferredQuality: AudioQuality,
    originalHashes: Set<String>
): PlaybackResult? {
    val cleanTitle = KugouAccompanyMatcher.cleanQueryTitleForAccompany(song.title)
    val cleanArtist = song.artist.trim().takeUnless { it == "未知歌手" || it == "群星" }.orEmpty()
    if (cleanTitle.isBlank()) return null

    val keyword = "$cleanArtist $cleanTitle 伴奏".trim()
    val searchRes = suspendRunCatching { searchSongs(keyword, page = 1, pageSize = 12) }.getOrNull() ?: return null
    val rankedCandidates = searchRes.songs
        .mapNotNull { cand ->
            val score = KugouAccompanyMatcher.scoreOfficialCatalogAccompanyCandidate(song, cand, originalHashes)
            if (score != null) cand to score else null
        }
        .sortedByDescending { it.second }
        .take(3)

    for ((candSong, _) in rankedCandidates) {
        currentCoroutineContext().ensureActive()
        val accPreferredQuality = when {
            preferredQuality >= AudioQuality.LOSSLESS && KugouAccompanyMatcher.isValidHexHash(candSong.hashFlac) -> AudioQuality.LOSSLESS
            preferredQuality >= AudioQuality.HIGH && KugouAccompanyMatcher.isValidHexHash(candSong.hash320) -> AudioQuality.HIGH
            else -> candSong.highestQuality
        }
        val res = suspendRunCatching {
            resolvePlaybackInternal(candSong, session, accPreferredQuality)
        }.getOrNull() ?: continue
        if (res.url.isBlank() || res.isFreePart) continue

        val resHash = res.resolvedHash.ifBlank { candSong.hashForQuality(res.actualQuality).ifBlank { candSong.hash } }
            .trim().lowercase(Locale.ROOT)
        if (resHash in originalHashes) continue
        if (!probeAccompanyUrlAlive(res.url)) continue

        return res.copy(
            resolvedHash = resHash,
            accompanySourceType = AccompanySourceType.OFFICIAL_CATALOG,
            isMultiTrackMkv = false
        )
    }
    return null
}

/**
 * Tier 3：酷狗唱唱白名单伴奏池 (`nsongacsing`) + `cmd=25` 多 CDN 探活解析。
 */
internal suspend fun MusicApiRepository.resolveNsongacsingAccompany(
    song: Song,
    session: KugouSession?,
    originalHashes: Set<String>
): PlaybackResult? {
    // 1. 若曲目已携带有效 accompanyHash，先直连 cmd=25 验证（命中即省 1 次 nsongacsing 往返；失败后再完整遍历全部 seedHashes）
    val triedHashes = HashSet<String>(4)
    if (KugouAccompanyMatcher.isValidHexHash(song.accompanyHash)) {
        val knownAcc = song.accompanyHash.trim().lowercase(Locale.ROOT)
        if (knownAcc !in originalHashes) {
            triedHashes.add(knownAcc)
            val directCdn = resolveKtvSingAccompanyViaCmd25(knownAcc, song.durationMs, session)
            if (directCdn != null && directCdn.url.isNotBlank()) {
                return directCdn
            }
        }
    }

    val candidateHashes = LinkedHashSet<String>(4)
    val cleanTitle = KugouAccompanyMatcher.cleanQueryTitleForAccompany(song.title)
    val cleanArtist = song.artist.trim().takeUnless { it == "未知歌手" || it == "群星" }.orEmpty()
    val fileName = if (cleanArtist.isNotBlank()) "$cleanArtist - $cleanTitle" else cleanTitle
    val seedHashes = KugouAccompanyMatcher.buildAccompanySeedHashes(song).take(3)

    if (fileName.isNotBlank() && seedHashes.isNotEmpty()) {
        val mixIdStr = song.albumAudioId.coerceAtLeast(0L).toString()
        for (seedHash in seedHashes) {
            currentCoroutineContext().ensureActive()
            // 严格对齐酷狗唱唱官方协议参数（含 & 连接签名）
            val queryParams = linkedMapOf(
                "appid" to "3116",
                "fileName" to fileName,
                "hash" to seedHash,
                "isteen" to "0",
                "mixId" to mixIdStr,
                "platform" to "2",
                "usemkv" to "1",
                "version" to "12375"
            )
            queryParams["sign"] = KugouAccompanyMatcher.buildNsongacsingSign(queryParams)

            val resp = suspendRunCatching {
                transport.callAdvanced(
                    path = "/sing7/accompanywan/json/v2/cdn/optimal_matching_accompany_2_listen.do",
                    host = "https://nsongacsing.kugou.com",
                    session = session,
                    query = queryParams,
                    sign = false,
                    includeDefaultParams = false
                )
            }.getOrNull() ?: continue

            val items = buildList {
                resp.data.obj("data")?.let { add(it) }
                resp.data.arr("data")?.forEach { if (it.isJsonObject) add(it.asJsonObject) }
                resp.data.objects("list").forEach { add(it) }
                resp.data.objects("info").forEach { add(it) }
                if (resp.data.has("hash") || resp.data.has("song_type")) add(resp.data)
            }
            for (item in items) {
                val validAccHash = KugouAccompanyMatcher.parseAndValidateNsongacsingItem(song, item, originalHashes)
                if (validAccHash != null && validAccHash !in triedHashes) {
                    candidateHashes.add(validAccHash)
                }
            }
            if (candidateHashes.isNotEmpty()) break
        }
    }

    for (accHash in candidateHashes) {
        currentCoroutineContext().ensureActive()
        val cdnRes = resolveKtvSingAccompanyViaCmd25(accHash, song.durationMs, session)
        if (cdnRes != null && cdnRes.url.isNotBlank()) {
            return cdnRes
        }
    }
    return null
}

/**
 * 酷狗唱唱伴奏池专属 `cmd=25` CDN 解析（跳过对 KTV 池无效的 `/v6/priv_url`，遍历全部 `url` + `backup_url` 做 3s `Range` 探活）。
 */
internal suspend fun MusicApiRepository.resolveKtvSingAccompanyViaCmd25(
    accompanyHash: String,
    expectedDurationMs: Long,
    session: KugouSession?
): PlaybackResult? {
    val hashLower = accompanyHash.trim().lowercase(Locale.ROOT)
    if (!KugouAccompanyMatcher.isValidHexHash(hashLower)) return null
    val d = device()
    val effectiveDfid = resolveEffectiveDfid()
    val key = KugouAccompanyMatcher.buildTrackerCmd25Key(hashLower)

    val query = linkedMapOf(
        "cmd" to "25",
        "hash" to hashLower,
        "key" to key,
        "pid" to "1",
        "behavior" to "play",
        "mid" to d.mid,
        "dfid" to effectiveDfid,
        "cdnBackup" to "1"
    )
    val resp = suspendRunCatching {
        transport.callAdvanced(
            path = "/i/v2/",
            host = "https://trackercdn.kugou.com",
            session = session,
            query = query,
            sign = false,
            includeDefaultParams = false
        )
    }.getOrNull() ?: suspendRunCatching {
        transport.callAdvanced(
            path = "/i/v2/",
            host = "http://trackercdn.kugou.com",
            session = session,
            query = query,
            sign = false,
            includeDefaultParams = false
        )
    }.getOrNull() ?: return null

    val data = resp.data
    val urls = KugouAccompanyMatcher.extractAllCandidateStreamUrls(data)
    if (urls.isEmpty()) return null

    val aliveUrl = urls.firstOrNull { probeAccompanyUrlAlive(it) } ?: return null
    val fSize = data.longVal("fileSize") ?: data.longVal("file_size") ?: 0L
    val bRateRaw = (data.number("bitRate") ?: data.number("bitrate") ?: 0).toLong()
    val ext = data.text("extName") ?: data.text("extname") ?: "mp3"
    val (q, kbps) = deduceQuality(
        url = aliveUrl,
        bitrateRaw = bRateRaw,
        fileSizeBytes = fSize,
        durationMs = expectedDurationMs,
        extName = ext,
        requestedQuality = AudioQuality.HIGH,
        knownSpecs = emptyMap()
    )
    val extLower = ext.trim().lowercase(Locale.ROOT)
    val urlLower = aliveUrl.lowercase(Locale.ROOT)
    val isMkvStream = extLower == "mkv" || extLower == "mka" || urlLower.contains(".mkv") || urlLower.contains(".mka")
    return PlaybackResult(
        url = aliveUrl,
        actualQuality = q,
        bitrateKbps = kbps,
        fileSizeByte = fSize,
        isFreePart = false,
        resolvedHash = hashLower,
        accompanySourceType = AccompanySourceType.KTV_SING_POOL,
        isMultiTrackMkv = isMkvStream
    )
}

/**
 * 统一三层云端官方伴奏调度入口：
 * Tier 1（VIP 魔法多轨 `.mkv`）→ Tier 2（官方曲库原版/KTV版高品伴奏）→ Tier 3（酷狗唱唱白名单伴奏池 + `cmd=25` 探活）。
 * 若三层均无有效高质伴奏，抛出 `NoOfficialAccompanyAvailableException`，绝不伪装原唱。
 */
internal suspend fun MusicApiRepository.resolveOfficialAccompanimentImpl(
    song: Song,
    preferredQuality: AudioQuality
): PlaybackResult {
    if (song.isLocalSong || song.isCloudSong) {
        throw NoOfficialAccompanyAvailableException("本地或云盘歌曲无云端官方伴奏")
    }
    val lockedCtx = accounts.context()
    val session = lockedCtx?.session
    val userScope = session?.userId ?: "guest"
    val isSameAccountScope: () -> Boolean = {
        if (lockedCtx != null) accounts.isCurrent(lockedCtx) else accounts.context() == null
    }
    val baseHashLower = song.hash
        .ifBlank { song.hash320 }
        .ifBlank { song.hash128 }
        .ifBlank { song.mp3Hash128 }
        .ifBlank { song.hashFlac }
        .trim().lowercase(Locale.ROOT)
    val cacheableHash = baseHashLower.isNotBlank()
    val accCacheKey = if (cacheableHash) "${userScope}_acc3_${baseHashLower}_${preferredQuality.apiValue}" else ""
    val missKey = if (cacheableHash) "${userScope}_acc3_miss_${baseHashLower}" else ""
    if (accCacheKey.isNotBlank()) {
        getValidCachedPlayback(accCacheKey)?.let { cached ->
            if (cached.accompanySourceType != AccompanySourceType.NONE && cached.url.isNotBlank()) {
                return cached
            }
        }
    }
    if (missKey.isNotBlank() && isAccompanyNegativeCached(missKey)) {
        throw NoOfficialAccompanyAvailableException("《${song.title}》暂无云端官方伴奏")
    }

    val singleFlightKey = accCacheKey.ifBlank { "${userScope}_acc3_id_${song.id}_${preferredQuality.apiValue}" }
    val deferred = inFlightPlayback.computeIfAbsent(singleFlightKey) {
        inFlightScope.async(start = CoroutineStart.LAZY) {
            if (accCacheKey.isNotBlank()) {
                getValidCachedPlayback(accCacheKey)?.let { cached ->
                    if (cached.accompanySourceType != AccompanySourceType.NONE && cached.url.isNotBlank()) {
                        return@async cached
                    }
                }
            }
            val originalHashes = KugouAccompanyMatcher.collectOriginalSongHashes(song)
            val resolved = withTimeoutOrNull(ACCOMPANY_RESOLVE_TOTAL_TIMEOUT_MS) {
                // Tier 1: VIP 魔法多轨 (.mkv 双音轨，0ms 歌词同步)
                val tier1 = suspendRunCatching { resolveMagicMultiTrackAccompany(song, session) }.getOrNull()
                if (tier1 != null && tier1.url.isNotBlank()) {
                    return@withTimeoutOrNull tier1
                }

                // Tier 2: 酷狗官方曲库高品/无损原版伴奏
                val tier2 = suspendRunCatching {
                    resolveOfficialCatalogAccompany(song, session, preferredQuality, originalHashes)
                }.getOrNull()
                if (tier2 != null && tier2.url.isNotBlank()) {
                    return@withTimeoutOrNull tier2
                }

                // Tier 3: 酷狗唱唱白名单伴奏池 + cmd=25 多 CDN 探活
                val tier3 = suspendRunCatching {
                    resolveNsongacsingAccompany(song, session, originalHashes)
                }.getOrNull()
                if (tier3 != null && tier3.url.isNotBlank()) {
                    return@withTimeoutOrNull tier3
                }
                null
            }
            if (resolved != null && resolved.url.isNotBlank()) {
                if (isSameAccountScope() && accCacheKey.isNotBlank()) {
                    putCachedPlayback(accCacheKey, resolved)
                    clearAccompanyNegativeCache(missKey)
                }
                return@async resolved
            }
            if (isSameAccountScope() && missKey.isNotBlank()) {
                markAccompanyNegativeCache(missKey)
            }
            throw NoOfficialAccompanyAvailableException("《${song.title}》暂无云端官方伴奏")
        }.also { created ->
            created.invokeOnCompletion {
                inFlightPlayback.remove(singleFlightKey, created)
            }
        }
    }
    deferred.start()
    return deferred.await()
}
