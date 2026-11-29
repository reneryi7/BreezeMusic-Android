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


internal const val COMMENT_CODE_SONG = "fc4be23b4e972707f36b8a828a93ba8a"
internal const val COMMENT_CODE_ALBUM = "94f1792ced1df89aa68a7939eaf2efca"
internal const val COMMENT_CODE_PLAYLIST = "ca53b96fe5a1d9c22d71c8f522ef7c4f"

internal val htmlTagStripRegex = Regex("<[^>]+>")
internal val audioExtensionSuffixRegex = Regex(
    "\\.(mp3|flac|wav|m4a|aac|ogg|ape|dsf|dff|wma|alac|opus)$",
    RegexOption.IGNORE_CASE
)
internal val hex32HashRegex = Regex("^[0-9a-fA-F]{32}$")
internal val liveKeywordRegex = Regex(
    "(?:\\blive\\b|现场|演唱会|音乐节|巡演|音乐会|unplugged|跨年晚会|纯享现场)",
    RegexOption.IGNORE_CASE
)
internal val coverOrRemixKeywordRegex = Regex(
    "(?:翻唱|\\bcover\\b|\\bdj\\b|慢摇|串烧|0\\.[6-9]x|1\\.[1-5]x|加速版|加速|慢速|降调|升调|烟嗓|女声版|男声版|童声版|喊麦)",
    RegexOption.IGNORE_CASE
)
internal val accompanyKeywordRegex = Regex(
    "(?:伴奏|\\binstrumental\\b|\\bkaraoke\\b|消音伴奏|原版伴奏)",
    RegexOption.IGNORE_CASE
)

internal fun Song.allLowercaseHashes(): Set<String> = buildSet {
    listOf(hash, hash128, mp3Hash128, hash320, hashFlac, hashHiRes).forEach { h ->
        val clean = h.trim().lowercase(Locale.ROOT)
        if (clean.isNotEmpty()) add(clean)
    }
}

/**
 * 搜索结果中「同一原歌手 · 同一首歌」的可展开多版本分组模型
 */
data class SearchSongVersionGroup(
    val primary: Song,
    val versions: List<Song> = emptyList()
)

/**
 * 猜你喜欢（私人 FM）专属负反馈与屏蔽过滤器：
 * 严格限定作用边界——仅在「猜你喜欢」曲池拉取、跳过与歌手降权中生效，绝不污染搜索、歌单、日推或其他模块。
 */

internal fun stripKnownAudioExtension(raw: String): String =
    audioExtensionSuffixRegex.replace(raw.trim(), "").trim()

internal fun CommentTargetType.commentPoolCode(): String = when (this) {
    CommentTargetType.SONG -> COMMENT_CODE_SONG
    CommentTargetType.PLAYLIST -> COMMENT_CODE_PLAYLIST
    CommentTargetType.ALBUM -> COMMENT_CODE_ALBUM
}

internal fun ApiResponse.errorMsg(fallback: String = "登录已过期"): String =
    body.text("error_msg") ?: body.text("msg") ?: body.text("message") ?: fallback

internal fun JsonObject.longVal(key: String): Long? {
    val el = get(key)?.takeIf { it.isJsonPrimitive } ?: return null
    return runCatching { el.asLong }.getOrNull() ?: el.asString.toLongOrNull()
}

internal fun formatEpochSeconds(sec: Long): String {
    if (sec <= 0L) return ""
    val ms = if (sec > 10_000_000_000L) sec else sec * 1000L
    return runCatching {
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(ms))
    }.getOrDefault("")
}
