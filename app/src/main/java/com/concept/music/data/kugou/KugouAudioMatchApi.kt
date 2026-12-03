package com.concept.music.data.kugou

import androidx.compose.runtime.Immutable
import com.concept.music.data.model.Song
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.roundToInt

/**
 * 听歌识曲单条匹配候选曲目
 */
@Immutable
data class AudioMatchCandidate(
    val song: Song,
    val confidencePercent: Int = 0,
    val rawDist: Float = 0f,
    val versionSuffix: String = "",
    val hitScore: Int = 0
)

private const val MIN_VALID_TOTAL_HIT = 32
private const val MIN_VALID_FP_HIT = 12
private const val MIN_VALID_PEAK_HIT = 22

/**
 * 听歌识曲网关响应模型
 */
@Immutable
data class AudioMatchResponse(
    val candidates: List<AudioMatchCandidate> = emptyList(),
    val serverTimeMs: Int = 0,
    val pcmSeconds: Int = 0
)

/**
 * 对齐 MakcRe/KuGouMusicApi module/audio_match.js：
 * 端侧直连酷狗听歌识曲指纹网关 POST /fingerprint.service/v1/music_trackid_mulit
 * - 音频格式：8000 Hz · 单声道 · 16-bit Signed Little-Endian 裸 PCM (application/octet-stream)
 * - 概念版 appid=3116 / clientver=11440 原生免登录可用，支持同一 fpid 递进分段匹配
 */
suspend fun MusicApiRepository.recognizeAudioPcm(
    pcmBytes: ByteArray,
    fpid: Long = System.currentTimeMillis(),
    enrichMetadata: Boolean = true
): AudioMatchResponse = withContext(Dispatchers.IO) {
    if (pcmBytes.size < 8_000) {
        return@withContext AudioMatchResponse()
    }
    val session = accounts.context()?.session
    val useId = session?.userId?.takeIf { it.isNotBlank() } ?: "0"
    val query = linkedMapOf(
        "fpid" to fpid.toString(),
        "area_code" to "1",
        "include_unpublish" to "1",
        "useid" to useId,
        "multi_result" to "1"
    )
    val rawResponse = transport.requestBinaryBytes(
        path = "/fingerprint.service/v1/music_trackid_mulit",
        session = session,
        query = query,
        rawBodyBytes = pcmBytes,
        host = "https://gateway.kugou.com",
        method = "POST",
        headers = mapOf(
            "Content-Type" to "application/octet-stream",
            "User-Agent" to "KuGou/11490 (Android)"
        ),
        sign = true,
        includeDefaultParams = true
    )

    val parsed = parseAudioMatchResponseJson(String(rawResponse, Charsets.UTF_8))
    if (parsed.candidates.isEmpty() || !enrichMetadata) {
        return@withContext parsed
    }

    // 1. 若部分候选条目缺有效播放 hash，对前 3 条执行轻量搜索兜底补全，保证点击即可播放
    val hydratedCandidates = coroutineScope {
        parsed.candidates.mapIndexed { idx, candidate ->
            async {
                val song = candidate.song
                val hasUsableHash = isValidHash(song.hash) || isValidHash(song.hash128) ||
                    isValidHash(song.hash320) || isValidHash(song.hashFlac)
                if (hasUsableHash || idx >= 3) {
                    candidate
                } else {
                    val kw = "${song.title} ${song.artist}".trim()
                    val matched = suspendRunCatching {
                        searchSongs(kw, page = 1, pageSize = 5).songs.firstOrNull { s ->
                            s.title.equals(song.title, ignoreCase = true) ||
                                s.title.contains(song.title, ignoreCase = true)
                        } ?: searchSongs(kw, page = 1, pageSize = 3).songs.firstOrNull()
                    }.getOrNull()
                    if (matched != null) {
                        candidate.copy(
                            song = matched.copy(
                                coverUrl = matched.coverUrl.ifBlank { song.coverUrl },
                                album = matched.album.ifBlank { song.album }
                            )
                        )
                    } else {
                        candidate
                    }
                }
            }
        }.map { it.await() }
    }

    // 2. 批量调用 privilege_lite 补全高解析 HQ / SQ / Hi-Res 音质与封面
    val enrichedSongs = suspendRunCatching {
        enrichSongsPrivilegeLite(hydratedCandidates.map { it.song })
    }.getOrNull()

    val finalCandidates = if (enrichedSongs != null && enrichedSongs.size == hydratedCandidates.size) {
        hydratedCandidates.mapIndexed { idx, c -> c.copy(song = enrichedSongs[idx]) }
    } else {
        hydratedCandidates
    }

    parsed.copy(candidates = finalCandidates)
}

internal fun MusicApiRepository.parseAudioMatchResponseJson(rawJson: String): AudioMatchResponse {
    if (rawJson.isBlank()) return AudioMatchResponse()
    val rootEl = runCatching { JsonParser.parseString(rawJson) }.getOrNull()
        ?: throw IOException("听歌识曲响应解析失败")
    if (!rootEl.isJsonObject) throw IOException("听歌识曲返回了无法识别的响应")

    val root = rootEl.asJsonObject
    val status = root.number("status") ?: 0
    val errorCode = root.number("error_code") ?: root.number("errcode") ?: 0
    val serverTimeMs = root.number("server_time") ?: 0
    val pcmSeconds = root.text("pcm_second")?.toIntOrNull() ?: 0

    if (status != 1 && errorCode != 0) {
        val msg = root.text("error") ?: root.text("errmsg") ?: root.text("msg")
            ?: "听歌识曲服务暂时不可用（错误码 $errorCode）"
        throw IOException(msg)
    }

    // 关键细节：未匹配到歌曲时服务端返回 "data": {}（JsonObject），匹配成功时为 JsonArray
    val dataArr = root.arr("data") ?: return AudioMatchResponse(
        candidates = emptyList(),
        serverTimeMs = serverTimeMs,
        pcmSeconds = pcmSeconds
    )

    val candidates = mutableListOf<AudioMatchCandidate>()
    for (el in dataArr) {
        if (!el.isJsonObject) continue
        val item = el.asJsonObject
        val candidate = parseAudioMatchItem(item) ?: continue
        candidates.add(candidate)
    }

    // 依据指纹置信度与原始声纹命中点降序去重（优先保留同曲高分正版版本）
    val deduped = LinkedHashMap<String, AudioMatchCandidate>()
    candidates
        .sortedWith(
            compareByDescending<AudioMatchCandidate> { it.confidencePercent }
                .thenByDescending { it.hitScore }
        )
        .forEach { cand ->
            val key = cand.song.hash.takeIf { it.isNotBlank() }?.lowercase()
                ?: "${cand.song.title.lowercase()}|${cand.song.artist.lowercase()}|${cand.versionSuffix.lowercase()}"
            deduped.putIfAbsent(key, cand)
        }

    return AudioMatchResponse(
        candidates = deduped.values.toList(),
        serverTimeMs = serverTimeMs,
        pcmSeconds = pcmSeconds
    )
}

internal fun computeAcousticHitConfidence(
    fpHit: Int,
    peakHit: Int,
    totalHit: Int
): Int {
    val strength = if (fpHit > 0 || peakHit > 0) {
        fpHit * 1.4 + peakHit * 0.6
    } else {
        totalHit * 0.85
    }
    if (strength <= 0.0) return 0
    val normalized = strength / (strength + 52.0)
    return (28.0 + normalized * 82.0).roundToInt().coerceIn(35, 99)
}

internal fun MusicApiRepository.parseAudioMatchItem(item: JsonObject): AudioMatchCandidate? {
    val rawName = (item.text("songname") ?: item.text("song_name") ?: item.text("audio_name")).orEmpty().trim()
    val suffix = (item.text("songNameSuffix") ?: item.text("song_name_suffix") ?: item.text("suffix")).orEmpty().trim()
    val rawArtist = (item.text("singername") ?: item.text("singer_name") ?: item.text("author_name")).orEmpty().trim()
    if (rawName.isBlank() && rawArtist.isBlank()) return null

    val rawDist = item.text("dist")?.toFloatOrNull()
        ?: item.text("score")?.toFloatOrNull()
        ?: item.text("similary")?.toFloatOrNull()
        ?: 0f
    val fpHit = item.number("FpHit") ?: item.number("fp_hit") ?: 0
    val peakHit = item.number("PeakHit") ?: item.number("peak_hit") ?: 0
    val totalHit = item.number("hit") ?: (fpHit + peakHit)
    val source = (item.text("source") ?: "").trim().lowercase()
    val hasAcousticCounters = item.has("hit") || item.has("FpHit") || item.has("fp_hit") ||
        item.has("PeakHit") || item.has("peak_hit")
    val hasExplicitScoreField = item.has("dist") || item.has("score") || item.has("similary")

    // 线上网关在 PCM 声纹模式下 dist/similary 常驻 "0.000"，真实匹配强度由 FpHit / PeakHit / hit 决定：
    // 1. 剔除 source="related" 且 hit=0 的零声纹关联凑数项；
    // 2. 拦截周期性单音/蜂鸣杂音引发的低碰撞假阳性（实测假阳性 hit<=25；强噪远场真歌 hit>=45）。
    if (rawDist <= 0f) {
        if (hasAcousticCounters) {
            val passesAcousticGate = totalHit >= MIN_VALID_TOTAL_HIT &&
                (fpHit >= MIN_VALID_FP_HIT || peakHit >= MIN_VALID_PEAK_HIT)
            if (!passesAcousticGate) return null
        } else if (hasExplicitScoreField || source == "related") {
            return null
        }
    }

    val firstAlbumObj = item.arr("album")
        ?.firstOrNull { it.isJsonObject }
        ?.asJsonObject
        ?: item.obj("album_info")
    val albumNameFromArr = (firstAlbumObj?.text("albumname")
        ?: firstAlbumObj?.text("album_name")
        ?: firstAlbumObj?.text("name")).orEmpty().trim()
    val albumIdFromArr = (firstAlbumObj?.text("albumid")
        ?: firstAlbumObj?.text("album_id")
        ?: firstAlbumObj?.text("id")).orEmpty().trim().takeIf { it != "0" }.orEmpty()
    val albumCoverFromArr = (firstAlbumObj?.text("sizable_cover")
        ?: firstAlbumObj?.text("union_cover")
        ?: firstAlbumObj?.text("img")).orEmpty().trim()

    val normalized = item.deepCopy().apply {
        if (!has("timelength") && has("timelength_128")) {
            add("timelength", get("timelength_128"))
        } else if (!has("timelength") && has("timelength_320")) {
            add("timelength", get("timelength_320"))
        }
        if (!has("album_name") && albumNameFromArr.isNotBlank()) {
            addProperty("album_name", albumNameFromArr)
        }
        if (!has("album_id") && albumIdFromArr.isNotBlank()) {
            addProperty("album_id", albumIdFromArr)
        }
        if (!has("union_cover") && !has("sizable_cover") && albumCoverFromArr.isNotBlank()) {
            addProperty("union_cover", albumCoverFromArr)
        }
        // 若存在后缀（如 Live / 伴奏 / Remix）且歌名中未包含，则拼入完整歌名提高辨识度
        if (rawName.isNotBlank() && suffix.isNotBlank() && !rawName.contains(suffix, ignoreCase = true)) {
            val formattedSuffix = if (suffix.startsWith("(") || suffix.startsWith("（")) suffix else "($suffix)"
            addProperty("songname", "$rawName $formattedSuffix")
        }
    }

    val parsedSong = parseSong(normalized)
    if (parsedSong.title.isBlank() || parsedSong.title == "未知歌曲") return null

    val confidencePercent = when {
        rawDist > 0f && rawDist <= 1.0f -> (rawDist * 100f).roundToInt().coerceIn(1, 100)
        rawDist > 1.0f -> rawDist.roundToInt().coerceIn(1, 100)
        totalHit > 0 || fpHit > 0 || peakHit > 0 -> computeAcousticHitConfidence(
            fpHit = fpHit,
            peakHit = peakHit,
            totalHit = totalHit
        )
        else -> 0
    }

    return AudioMatchCandidate(
        song = parsedSong,
        confidencePercent = confidencePercent,
        rawDist = rawDist,
        versionSuffix = suffix,
        hitScore = totalHit
    )
}
