package com.concept.music.data.kugou

import com.concept.music.data.model.ArtistListenRankItem
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.BlacklistEntry
import com.concept.music.data.model.CloudDiskSummary
import com.concept.music.data.model.CloudSongItem
import com.concept.music.data.model.CommentTargetType
import com.concept.music.data.model.DailyHistoryEntry
import com.concept.music.data.model.ListenRankItem
import com.concept.music.data.model.LoginDeviceItem
import com.concept.music.data.model.Playlist
import com.concept.music.data.model.SearchResult
import com.concept.music.data.model.Song
import com.concept.music.data.model.SongComment
import com.concept.music.data.model.UserListeningPreference
import com.concept.music.data.model.stripKnownAudioFileExtension
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionType
import com.concept.music.util.SecurityGuards
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.text.SimpleDateFormat
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit


private val ISO_HYPHEN_DATE_REGEX = Regex("(20\\d{2})[-/.](\\d{1,2})[-/.](\\d{1,2})")
private val COMPACT_8DIGIT_DATE_REGEX = Regex("(?:^|[^0-9])(20\\d{2})(\\d{2})(\\d{2})(?:$|[^0-9])")
private val MONTH_DAY_CN_REGEX = Regex("(\\d{1,2})[-/.月](\\d{1,2})")
private val DAILY_HISTORY_PREFIX_REGEX = Regex("^(.+_)(20\\d{6})$")
private val GENERIC_YYYYMMDD_DETECT_REGEX = Regex("\\d{4}[-/.]?\\d{2}[-/.]?\\d{2}")

internal const val MAX_PAST_DAILY_HISTORY_DAYS = 6

internal fun formatChineseHistoryDisplayTitle(date: LocalDate, todayDate: LocalDate): String {
    val diffDays = java.time.temporal.ChronoUnit.DAYS.between(date, todayDate)
    val mmDd = String.format(Locale.US, "%02d-%02d", date.monthValue, date.dayOfMonth)
    val tag = when (diffDays) {
        0L -> "今天"
        1L -> "昨天"
        2L -> "前天"
        else -> when (date.dayOfWeek) {
            DayOfWeek.MONDAY -> "周一"
            DayOfWeek.TUESDAY -> "周二"
            DayOfWeek.WEDNESDAY -> "周三"
            DayOfWeek.THURSDAY -> "周四"
            DayOfWeek.FRIDAY -> "周五"
            DayOfWeek.SATURDAY -> "周六"
            DayOfWeek.SUNDAY -> "周日"
            else -> ""
        }
    }
    return if (tag.isNotEmpty()) "$mmDd $tag" else mmDd
}

internal fun extractIsoDateFromText(
    raw: String,
    fallbackYear: Int,
    todayDate: LocalDate = LocalDate.now(CHINA_ZONE)
): LocalDate? {
    val clean = raw.trim()
    if (clean.isEmpty()) return null
    ISO_HYPHEN_DATE_REGEX.findAll(clean).toList().asReversed().forEach { m ->
        val parsed = runCatching {
            LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
        }.getOrNull()
        if (parsed != null) return parsed
    }
    // 逆序匹配独立 8 位紧凑日期，避免 RT_<32位MD5>_20261122 哈希中的连续数字提前误截断真实后缀日期
    COMPACT_8DIGIT_DATE_REGEX.findAll(clean).toList().asReversed().forEach { m ->
        val parsed = runCatching {
            LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
        }.getOrNull()
        if (parsed != null) return parsed
    }
    MONTH_DAY_CN_REGEX.findAll(clean).toList().asReversed().forEach { m ->
        val candidate = runCatching {
            LocalDate.of(fallbackYear, m.groupValues[1].toInt(), m.groupValues[2].toInt())
        }.getOrNull()
        if (candidate != null) {
            return if (candidate.isAfter(todayDate)) {
                runCatching { LocalDate.of(fallbackYear - 1, candidate.monthValue, candidate.dayOfMonth) }.getOrNull()
            } else {
                candidate
            }
        }
    }
    return null
}

internal fun extractDailyHistoryNamePrefix(entries: List<DailyHistoryEntry>): String? {
    val prefixRegex = DAILY_HISTORY_PREFIX_REGEX
    for (entry in entries) {
        val m = prefixRegex.matchEntire(entry.historyName.trim()) ?: continue
        val prefix = m.groupValues[1]
        if (prefix.isNotBlank()) return prefix
    }
    return null
}

private fun formatCompactDate(date: LocalDate): String =
    String.format(Locale.US, "%04d%02d%02d", date.year, date.monthValue, date.dayOfMonth)

private fun extractCompactDateFromText(raw: String, fallbackYear: Int): String {
    val parsed = extractIsoDateFromText(raw, fallbackYear) ?: return ""
    return formatCompactDate(parsed)
}

private fun collectDailyHistoryEntriesRecursive(
    node: JsonElement?,
    out: MutableList<DailyHistoryEntry>,
    depth: Int = 0
) {
    if (node == null || node.isJsonNull || depth > 5) return
    when {
        node.isJsonArray -> {
            for (el in node.asJsonArray) {
                if (el.isJsonPrimitive && el.asJsonPrimitive.isString) {
                    val raw = el.asString.trim()
                    if (raw.isNotBlank() && (raw.contains("RT_", ignoreCase = true) || GENERIC_YYYYMMDD_DETECT_REGEX.containsMatchIn(raw))) {
                        out.add(DailyHistoryEntry(historyName = raw, dateLabel = raw, displayTitle = raw, compactDate = ""))
                    }
                } else if (el.isJsonObject) {
                    val obj = el.asJsonObject
                    val hName = obj.text("history_name")
                        ?: obj.text("historyName")
                        ?: obj.text("name")
                        ?: obj.text("batch_name")
                        ?: obj.text("rec_id")
                        ?: obj.text("date")
                        ?: obj.text("day")
                    val rawDate = obj.text("date")
                        ?: obj.text("day")
                        ?: obj.text("rec_date")
                        ?: obj.text("show_date")
                        ?: hName
                    if (!hName.isNullOrBlank()) {
                        val title = obj.text("title") ?: obj.text("show_date") ?: rawDate ?: hName
                        out.add(
                            DailyHistoryEntry(
                                historyName = hName.trim(),
                                dateLabel = (rawDate ?: hName).trim(),
                                displayTitle = title.trim(),
                                compactDate = ""
                            )
                        )
                    } else {
                        collectDailyHistoryEntriesRecursive(obj, out, depth + 1)
                    }
                } else if (el.isJsonArray) {
                    collectDailyHistoryEntriesRecursive(el, out, depth + 1)
                }
            }
        }
        node.isJsonObject -> {
            val obj = node.asJsonObject
            val prioritizedKeys = listOf("history_list", "lists", "list", "history_names", "dates", "info", "data", "items", "records")
            val visited = HashSet<String>()
            for (k in prioritizedKeys) {
                if (obj.has(k)) {
                    visited.add(k)
                    collectDailyHistoryEntriesRecursive(obj.get(k), out, depth + 1)
                }
            }
            if (out.isEmpty()) {
                for ((k, v) in obj.entrySet()) {
                    if (k !in visited && (v.isJsonArray || v.isJsonObject)) {
                        collectDailyHistoryEntriesRecursive(v, out, depth + 1)
                    }
                }
            }
        }
    }
}

suspend fun MusicApiRepository.fetchDailyRecommendHistoryList(): List<DailyHistoryEntry> {
    if (accounts.context()?.session == null) return emptyList()
    val todayDate = LocalDate.now(CHINA_ZONE)
    val todayCompact = formatCompactDate(todayDate)
    val activeUid = accounts.context()?.session?.userId

    val serverEntries = mutableListOf<DailyHistoryEntry>()
    suspendRunCatching {
        auth { ctx ->
            val session = ctx.session
            suspend fun requestList(platform: String, emptyJsonBody: Boolean): ApiResponse? = suspendRunCatching {
                transport.call(
                    path = "/everyday/api/v1/get_history",
                    session = session,
                    method = "POST",
                    query = mapOf("mode" to "list", "platform" to platform),
                    body = if (emptyJsonBody) JsonObject() else null,
                    headers = mapOf("x-router" to "everydayrec.service.kugou.com")
                )
            }.getOrNull()

            val attempts = listOf("ios" to false, "android" to false, "ios" to true, "android" to true)
            var sawInvalidSession = false
            var lastInvalidMsg = ""
            fun distinctPastDateCount(): Int = serverEntries.mapNotNull { e ->
                (extractIsoDateFromText(e.dateLabel, todayDate.year, todayDate)
                    ?: extractIsoDateFromText(e.historyName, todayDate.year, todayDate))
                    ?.takeIf { it.isBefore(todayDate) }
            }.distinct().size

            for ((plat, withBody) in attempts) {
                // 若无 body 通道已拿到数据，不再重复请求带空 body 的兜底通道
                if (withBody && serverEntries.isNotEmpty()) break
                val resp = requestList(plat, withBody) ?: continue
                if (resp.code == 20010) {
                    sawInvalidSession = true
                    lastInvalidMsg = resp.errorMsg()
                    continue
                }
                val beforeSize = serverEntries.size
                collectDailyHistoryEntriesRecursive(resp.data, serverEntries)
                if (serverEntries.size == beforeSize) {
                    collectDailyHistoryEntriesRecursive(resp.body, serverEntries)
                }
                if (distinctPastDateCount() >= MAX_PAST_DAILY_HISTORY_DAYS) break
            }
            if (serverEntries.isEmpty() && sawInvalidSession) {
                throw ApiFailure(20010, lastInvalidMsg.ifBlank { "登录态需刷新" })
            }
        }
    }

    // 保留服务端真实历史批次（严格保留原始 history_name 与 8 位紧凑日期 compactDate，绝不伪造假日期）
    val byIsoDate = LinkedHashMap<LocalDate, DailyHistoryEntry>()
    val unmatchedServerEntries = mutableListOf<DailyHistoryEntry>()
    for (entry in serverEntries) {
        val parsedDate = extractIsoDateFromText(entry.dateLabel, todayDate.year, todayDate)
            ?: extractIsoDateFromText(entry.historyName, todayDate.year, todayDate)
        if (parsedDate != null) {
            if (parsedDate.isBefore(todayDate)) {
                val compact = formatCompactDate(parsedDate)
                byIsoDate.putIfAbsent(
                    parsedDate,
                    entry.copy(
                        historyName = entry.historyName.trim(),
                        dateLabel = parsedDate.toString(),
                        displayTitle = formatChineseHistoryDisplayTitle(parsedDate, todayDate),
                        compactDate = compact
                    )
                )
            }
        } else if (entry.historyName.isNotBlank()) {
            unmatchedServerEntries.add(entry)
        }
    }

    // 融合本机已真实存档过的过去日推快照（仅补充确实有缓存歌曲的真实日期，绝不凭空编造）
    val localDates = runCatching {
        com.concept.music.data.vip.VipManager.discoverCache.listDailyRecommendHistoryDates(activeUid)
    }.getOrDefault(emptyList())
    for (cDate in localDates) {
        if (cDate == todayCompact || cDate.length != 8) continue
        val parsed = extractIsoDateFromText(cDate, todayDate.year, todayDate) ?: continue
        if (!parsed.isBefore(todayDate)) continue
        if (!byIsoDate.containsKey(parsed)) {
            val cachedSongs = runCatching {
                com.concept.music.data.vip.VipManager.discoverCache.getDailyRecommendHistorySnapshot(activeUid, cDate)
            }.getOrDefault(emptyList())
            if (cachedSongs.isNotEmpty()) {
                byIsoDate[parsed] = DailyHistoryEntry(
                    historyName = "local_$cDate",
                    dateLabel = parsed.toString(),
                    displayTitle = formatChineseHistoryDisplayTitle(parsed, todayDate),
                    compactDate = cDate
                )
            }
        }
    }

    // 若服务端 mode=list 仅返回了不足 6 天历史（常见仅返回今日+前5天导致总计仅6天），
    // 利用服务端真实 history_name 前缀对近 6 天窗口内缺失的日期（如第 7 天 d-6）发起真实曲目探测：
    // 仅当服务端 mode=song 确实返回非空真实歌曲时才纳入历史列表并顺手落盘快照，绝不伪造无数据空日期！
    if (byIsoDate.size < MAX_PAST_DAILY_HISTORY_DAYS && serverEntries.isNotEmpty()) {
        val historyPrefix = extractDailyHistoryNamePrefix(serverEntries)
        val missingPastDates = (1L..MAX_PAST_DAILY_HISTORY_DAYS.toLong())
            .map { todayDate.minusDays(it) }
            .filter { it !in byIsoDate }
        if (missingPastDates.isNotEmpty()) {
            val probedEntries = suspendRunCatching {
                auth { ctx ->
                    val session = ctx.session
                    coroutineScope {
                        missingPastDates.map { candidateDate ->
                            async {
                                val compact = formatCompactDate(candidateDate)
                                val probeHistoryName = if (!historyPrefix.isNullOrBlank()) "${historyPrefix}$compact" else ""
                                suspend fun probePlatform(platform: String): List<Song> {
                                    val query = linkedMapOf(
                                        "mode" to "song",
                                        "platform" to platform,
                                        "date" to compact
                                    )
                                    if (probeHistoryName.isNotBlank()) {
                                        query["history_name"] = probeHistoryName
                                    }
                                    val resp = suspendRunCatching {
                                        transport.call(
                                            path = "/everyday/api/v1/get_history",
                                            session = session,
                                            method = "POST",
                                            query = query,
                                            headers = mapOf("x-router" to "everydayrec.service.kugou.com")
                                        )
                                    }.getOrNull() ?: return emptyList()
                                    if (resp.code == 20010) return emptyList()
                                    val fromData = parseSongs(resp.data)
                                    return if (fromData.isNotEmpty()) fromData else parseSongs(resp.body)
                                }

                                val rawSongs = probePlatform("ios").ifEmpty { probePlatform("android") }
                                if (rawSongs.isNotEmpty()) {
                                    val enriched = suspendRunCatching { enrichSongsPrivilegeLite(rawSongs) }.getOrDefault(rawSongs)
                                    runCatching {
                                        com.concept.music.data.vip.VipManager.discoverCache.saveDailyRecommendHistorySnapshot(
                                            activeUid,
                                            compact,
                                            enriched
                                        )
                                    }
                                    candidateDate to DailyHistoryEntry(
                                        historyName = probeHistoryName.ifBlank { compact },
                                        dateLabel = candidateDate.toString(),
                                        displayTitle = formatChineseHistoryDisplayTitle(candidateDate, todayDate),
                                        compactDate = compact
                                    )
                                } else {
                                    null
                                }
                            }
                        }.awaitAll().filterNotNull()
                    }
                }
            }.getOrDefault(emptyList())
            for ((date, entry) in probedEntries) {
                byIsoDate.putIfAbsent(date, entry)
            }
        }
    }

    if (byIsoDate.isEmpty() && unmatchedServerEntries.isNotEmpty()) {
        return unmatchedServerEntries.distinctBy { it.historyName }.take(MAX_PAST_DAILY_HISTORY_DAYS)
    }

    return byIsoDate.entries
        .sortedByDescending { it.key }
        .take(MAX_PAST_DAILY_HISTORY_DAYS)
        .map { it.value }
}

suspend fun MusicApiRepository.fetchDailyRecommendHistorySongs(
    historyName: String,
    date: String = ""
): List<Song> {
    val activeUid = accounts.context()?.session?.userId
    val todayYear = LocalDate.now(CHINA_ZONE).year
    val compactDate = extractCompactDateFromText(date, todayYear)
        .ifBlank { extractCompactDateFromText(historyName, todayYear) }
        .ifBlank { date.filter(Char::isDigit).takeIf { it.length == 8 }.orEmpty() }
    val isoDate = extractIsoDateFromText(date, todayYear)?.toString()
        ?: extractIsoDateFromText(historyName, todayYear)?.toString()
        ?: date.trim()

    // 若为本机历史快照条目，直接零延迟读取真实归档歌曲
    if (historyName.startsWith("local_") && compactDate.length == 8) {
        return runCatching {
            com.concept.music.data.vip.VipManager.discoverCache.getDailyRecommendHistorySnapshot(activeUid, compactDate)
        }.getOrDefault(emptyList())
    }

    if (accounts.context()?.session == null) return emptyList()

    val cloudSongs = suspendRunCatching {
        auth { ctx ->
            val session = ctx.session
            var sawInvalidSession = false
            var lastInvalidMsg = ""
            suspend fun requestModeSong(
                platform: String,
                hName: String,
                dateVal: String,
                emptyJsonBody: Boolean = false
            ): List<Song> {
                val query = linkedMapOf(
                    "mode" to "song",
                    "platform" to platform
                )
                if (hName.isNotBlank()) query["history_name"] = hName
                if (dateVal.isNotBlank()) query["date"] = dateVal
                val resp = suspendRunCatching {
                    transport.call(
                        path = "/everyday/api/v1/get_history",
                        session = session,
                        method = "POST",
                        query = query,
                        body = if (emptyJsonBody) JsonObject() else null,
                        headers = mapOf("x-router" to "everydayrec.service.kugou.com")
                    )
                }.getOrNull() ?: return emptyList()
                if (resp.code == 20010) {
                    sawInvalidSession = true
                    lastInvalidMsg = resp.errorMsg()
                    return emptyList()
                }
                val fromData = parseSongs(resp.data)
                return if (fromData.isNotEmpty()) fromData else parseSongs(resp.body)
            }

            // 严格按上游 KuGouMusicApi 契约优先传真实 history_name + 8 位紧凑日期 yyyyMMdd
            val primaryDate = compactDate.ifBlank { date.trim() }
            val candidates = linkedSetOf<Triple<String, String, String>>().apply {
                add(Triple("ios", historyName.trim(), primaryDate))
                add(Triple("android", historyName.trim(), primaryDate))
                if (isoDate.isNotBlank() && isoDate != primaryDate) {
                    add(Triple("ios", historyName.trim(), isoDate))
                    add(Triple("android", historyName.trim(), isoDate))
                }
                if (compactDate.isNotBlank() && compactDate != historyName.trim()) {
                    add(Triple("ios", compactDate, compactDate))
                    add(Triple("android", "", compactDate))
                }
            }

            var resolved: List<Song> = emptyList()
            for ((plat, hName, dVal) in candidates) {
                resolved = requestModeSong(plat, hName, dVal, emptyJsonBody = false)
                if (resolved.isNotEmpty()) break
            }
            if (resolved.isEmpty() && primaryDate.isNotBlank()) {
                resolved = requestModeSong("ios", historyName.trim(), primaryDate, emptyJsonBody = true)
                    .ifEmpty { requestModeSong("android", historyName.trim(), primaryDate, emptyJsonBody = true) }
            }
            if (resolved.isEmpty() && sawInvalidSession) {
                throw ApiFailure(20010, lastInvalidMsg.ifBlank { "登录态需刷新" })
            }
            if (resolved.isEmpty()) emptyList()
            else suspendRunCatching { enrichSongsPrivilegeLite(resolved) }.getOrDefault(resolved)
        }
    }.getOrDefault(emptyList())

    if (cloudSongs.isNotEmpty()) {
        if (compactDate.length == 8) {
            runCatching {
                com.concept.music.data.vip.VipManager.discoverCache.saveDailyRecommendHistorySnapshot(activeUid, compactDate, cloudSongs)
            }
        }
        return cloudSongs
    }

    // 云端未返回时回退到该日期本机真实归档快照
    if (compactDate.length == 8) {
        return runCatching {
            com.concept.music.data.vip.VipManager.discoverCache.getDailyRecommendHistorySnapshot(activeUid, compactDate)
        }.getOrDefault(emptyList())
    }
    return emptyList()
}

// =========================================================================
// 评论删除 + 歌单/专辑评论（对齐 _comment.js extractResolvedResource 资源映射）
// =========================================================================
