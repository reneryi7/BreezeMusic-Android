package com.concept.music.data.kugou

import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.Song
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.concurrent.atomic.AtomicReference

private val PLAYBACK_BRACKET_CAPTURE_REGEX = Regex("""[（(\[【]([^）)\]】]+)[）)\]】]""")
private val PLAYBACK_STANDARD_DESC_BRACKET_REGEX = Regex(
    """(?:主题曲|插曲|片尾曲|片头曲|推广曲|影视原声|原声|ost|电影|电视剧|网剧|动画|游戏|正式版|原版|录音室版|完整版|标准版|官方版)""",
    RegexOption.IGNORE_CASE
)
private val PLAYBACK_VARIANT_MODIFIER_REGEX = Regex(
    """(?:新版|旧版|说唱|重制|remaster|dj|remix|live|现场|演唱会|伴奏|inst|翻唱|cover|降调|加速|慢速|0\.\d+x|1\.\d+x|催泪|烟嗓|女声|男声|童声|吉他|钢琴|不插电|合唱|独唱|纯音乐|片段|铃声|氛围|剧场|粤语|国语|英文|日语|acoustic|demo|mix|edit|ver|version|edition|版)""",
    RegexOption.IGNORE_CASE
)

private fun MusicApiRepository.extractStrictVersionModifiers(title: String): Set<String> {
    val modifiers = LinkedHashSet<String>()
    PLAYBACK_BRACKET_CAPTURE_REGEX.findAll(title).forEach { match ->
        val rawInner = match.groupValues[1].trim()
        if (rawInner.isBlank()) return@forEach
        val isDescriptiveOnly = PLAYBACK_STANDARD_DESC_BRACKET_REGEX.containsMatchIn(rawInner) &&
            !PLAYBACK_VARIANT_MODIFIER_REGEX.containsMatchIn(
                rawInner.replace(PLAYBACK_STANDARD_DESC_BRACKET_REGEX, "")
            )
        if (isDescriptiveOnly) return@forEach
        val norm = normalizeSearchToken(rawInner)
        if (norm.isNotBlank()) modifiers.add(norm)
    }
    return modifiers
}

/**
 * 严格判定候选曲目是否为原曲的「同歌手、同歌名、同版本、时长一致且具备酷狗有效版权」的合法迁移替身：
 * - 严禁跨歌手替身（如 `海洋Bo - 普通人生` 绝不可替换为 `海洋计划 - 普通人生 (说唱新版)`）；
 * - 严禁跨版本替身（原版绝不可替换为说唱新版 / 费烟催泪版 / Live / DJ / 伴奏等）；
 * - 当双曲均具备有效时长 (>= 15s) 时，要求时长偏差在 ±15 秒内。
 */
internal fun MusicApiRepository.isStrictSameTrackReplacement(original: Song, candidate: Song): Boolean {
    if (!candidate.hasCopyright) return false
    if (candidate.hash.isBlank()) return false
    if (candidate.hash.equals(original.hash, ignoreCase = true)) return false

    val origArtist = original.artist.trim()
    if (origArtist.isBlank() || origArtist == "未知歌手" || origArtist == "群星") return false
    if (!isSameOriginalArtist(original, candidate)) return false

    val origBaseTitle = extractBaseSongTitle(original.title)
    val candBaseTitle = extractBaseSongTitle(candidate.title)
    if (origBaseTitle.isBlank() || origBaseTitle != candBaseTitle) return false

    if (isLiveVersionSong(original) != isLiveVersionSong(candidate)) return false
    if (isCoverOrRemixSong(original) != isCoverOrRemixSong(candidate)) return false
    if (isAccompanimentSong(original) != isAccompanimentSong(candidate)) return false

    val origModifiers = extractStrictVersionModifiers(original.title)
    val candModifiers = extractStrictVersionModifiers(candidate.title)
    if (origModifiers != candModifiers) return false

    if (original.durationMs >= 15_000L && candidate.durationMs >= 15_000L) {
        val durationDiffMs = kotlin.math.abs(original.durationMs - candidate.durationMs)
        if (durationDiffMs > 15_000L) return false
    }

    return true
}

internal suspend fun MusicApiRepository.resolvePlaybackImpl(
    song: Song,
    preferredQuality: AudioQuality = song.highestQuality,
    useAccompaniment: Boolean = false
): PlaybackResult {
    if (song.isLocalSong) {
        val resolvedUri = song.localUri.ifBlank { song.playUrl }
        if (resolvedUri.isBlank()) {
            throw IllegalStateException("本地音频文件路径已失效，请重新扫描文件夹")
        }
        val nativeQuality = song.actualPlayQuality ?: when {
            song.isHiRes -> AudioQuality.HI_RES
            song.isLossless -> AudioQuality.LOSSLESS
            song.bitrateKbps >= 256 || song.quality == "320" -> AudioQuality.HIGH
            else -> AudioQuality.STANDARD
        }
        return PlaybackResult(
            url = resolvedUri,
            actualQuality = nativeQuality,
            bitrateKbps = song.bitrateKbps,
            fileSizeByte = song.fileSizeByte,
            resolvedHash = song.id
        )
    }
    if (song.isCloudSong) {
        val lockedCloudCtx = accounts.context()
        val cloudScope = lockedCloudCtx?.session?.userId ?: "guest"
        val isSameCloudScope: () -> Boolean = {
            if (lockedCloudCtx != null) accounts.isCurrent(lockedCloudCtx) else accounts.context() == null
        }
        val cloudCacheKey = "cloud_${cloudScope}_${song.hash.trim().lowercase()}_${preferredQuality.apiValue}"
        getValidCachedPlayback(cloudCacheKey)?.let { return it }
        val cloudDeferred = inFlightPlayback.computeIfAbsent(cloudCacheKey) {
            inFlightScope.async(start = CoroutineStart.LAZY) {
                val cloudResult = resolveUserCloudPlayback(
                    song = song,
                    preferredQuality = preferredQuality,
                    allowCatalogFallback = true
                )
                if (isSameCloudScope()) {
                    putCachedPlayback(cloudCacheKey, cloudResult)
                }
                cloudResult
            }.also { created ->
                created.invokeOnCompletion {
                    inFlightPlayback.remove(cloudCacheKey, created)
                }
            }
        }
        cloudDeferred.start()
        return cloudDeferred.await()
    }
    if (useAccompaniment) {
        return resolveOfficialAccompanimentImpl(song, preferredQuality)
    }

    val effectiveSong = song

    val targetHash = effectiveSong.hashForQuality(preferredQuality).ifBlank { effectiveSong.hash }
    val modeSuffix = ""
    val lockedCtx = accounts.context()
    val session = lockedCtx?.session
    val userScope = session?.userId ?: "guest"
    val isSameAccountScope: () -> Boolean = {
        if (lockedCtx != null) accounts.isCurrent(lockedCtx) else accounts.context() == null
    }
    val legacyKey = "${targetHash.lowercase()}_${preferredQuality.apiValue}$modeSuffix"
    val cacheKey = "${userScope}_$legacyKey"
    val baseSongHashAliasKey = if (effectiveSong.hash.isNotBlank() && !effectiveSong.hash.equals(targetHash, ignoreCase = true)) {
        "${userScope}_${effectiveSong.hash.lowercase()}_${preferredQuality.apiValue}$modeSuffix"
    } else ""
    getValidCachedPlayback(cacheKey, legacyKey)?.let { return it }
    if (baseSongHashAliasKey.isNotBlank()) {
        getValidCachedPlayback(baseSongHashAliasKey)?.let { return it }
    }

    val deferred = inFlightPlayback.computeIfAbsent(cacheKey) {
        inFlightScope.async(start = CoroutineStart.LAZY) {
            getValidCachedPlayback(cacheKey, legacyKey)?.let { return@async it }
            if (baseSongHashAliasKey.isNotBlank()) {
                getValidCachedPlayback(baseSongHashAliasKey)?.let { return@async it }
            }

            var latestKnownNoCopyright = effectiveSong.copyrightUnavailable
            var activeSession = session
            var sessionRefreshAttempted = false

            suspend fun attemptResolveWithSessionAutoRefresh(targetSong: Song): PlaybackResult? {
                val invalidFlag = java.util.concurrent.atomic.AtomicBoolean(false)
                val firstTry = suspendRunCatching {
                    resolvePlaybackInternal(targetSong, activeSession, preferredQuality, invalidSessionFlag = invalidFlag)
                }.getOrNull()
                if (firstTry != null && firstTry.url.isNotBlank() && !firstTry.isFreePart) {
                    return firstTry
                }
                if (invalidFlag.get() && !sessionRefreshAttempted && lockedCtx != null && isSameAccountScope()) {
                    sessionRefreshAttempted = true
                    val refreshed = suspendRunCatching {
                        accounts.refreshSession(lockedCtx, onInvalidSession = true)
                    }.getOrNull()
                    if (refreshed != null && refreshed.token.isNotBlank()) {
                        activeSession = refreshed
                        val retryTry = suspendRunCatching {
                            resolvePlaybackInternal(targetSong, activeSession, preferredQuality)
                        }.getOrNull()
                        if (retryTry != null && retryTry.url.isNotBlank()) {
                            return retryTry
                        }
                    }
                }
                return firstTry
            }

            // 第一阶段：使用当前已知曲目 Hash 走概念版 VIP 专属通道 (/v6/priv_url) 与多级回退 (/v5/url)
            val directAttempt = attemptResolveWithSessionAutoRefresh(effectiveSong)
                ?.let { if (it.resolvedHash.isBlank()) it.copy(resolvedHash = targetHash) else it }
            if (directAttempt != null && directAttempt.url.isNotBlank()) {
                if (isSameAccountScope()) {
                    putCachedPlayback(cacheKey, directAttempt, baseSongHashAliasKey)
                }
                return@async directAttempt
            }

            // 第二阶段：若歌曲缺少概念版 ogg_128_hash / relate_goods 多档位 Hash，主动向 /v2/get_res_privilege/lite 补全音源规格后再试
            if (!useAccompaniment) {
                val enrichedSong = suspendRunCatching {
                    enrichSongsPrivilegeLite(listOf(effectiveSong)).firstOrNull()
                }.getOrNull()
                if (enrichedSong != null) {
                    latestKnownNoCopyright = enrichedSong.copyrightUnavailable
                }
                val hasNewHashes = enrichedSong != null && (
                    !enrichedSong.hash.equals(effectiveSong.hash, ignoreCase = true) ||
                        !enrichedSong.hash128.equals(effectiveSong.hash128, ignoreCase = true) ||
                        !enrichedSong.hash320.equals(effectiveSong.hash320, ignoreCase = true) ||
                        !enrichedSong.hashFlac.equals(effectiveSong.hashFlac, ignoreCase = true) ||
                        !enrichedSong.hashHiRes.equals(effectiveSong.hashHiRes, ignoreCase = true)
                    )
                if (enrichedSong != null && enrichedSong.hasCopyright && hasNewHashes) {
                    val enrichedAttempt = attemptResolveWithSessionAutoRefresh(enrichedSong)
                        ?.let { if (it.resolvedHash.isBlank()) it.copy(resolvedHash = enrichedSong.hash.ifBlank { targetHash }) else it }
                    if (enrichedAttempt != null && enrichedAttempt.url.isNotBlank()) {
                        if (isSameAccountScope()) {
                            putCachedPlayback(cacheKey, enrichedAttempt, baseSongHashAliasKey)
                        }
                        return@async enrichedAttempt
                    }
                }

                // 第三阶段：仅在原曲 Hash 迁移失效时，严格检索「同歌手、同歌名、同版本、时长一致且有版权」的合法替身；绝不跨歌手或跨版本偷梁换柱
                if (effectiveSong.title.isNotBlank() && effectiveSong.title != "未知歌曲" &&
                    effectiveSong.artist.isNotBlank() && effectiveSong.artist != "未知歌手" && effectiveSong.artist != "群星"
                ) {
                    val rematchedAttempt = suspendRunCatching {
                        val cleanTitle = extractBaseSongTitle(effectiveSong.title).ifBlank { effectiveSong.title }
                        val cleanArtist = effectiveSong.artist.trim()
                        val queryKw = "$cleanArtist $cleanTitle".trim()
                        val searchRes = searchSongs(queryKw, page = 1, pageSize = 8)
                        val strictCandidates = searchRes.songs
                            .filter { cand -> isStrictSameTrackReplacement(effectiveSong, cand) }
                            .take(3)
                        var resolved: PlaybackResult? = null
                        for (altCandidate in strictCandidates) {
                            val candidateRes = suspendRunCatching {
                                resolvePlaybackInternal(altCandidate, activeSession, preferredQuality)
                            }.getOrNull()?.let {
                                if (it.resolvedHash.isBlank()) it.copy(resolvedHash = altCandidate.hash.ifBlank { targetHash }) else it
                            }
                            if (candidateRes != null && candidateRes.url.isNotBlank()) {
                                resolved = candidateRes
                                break
                            }
                        }
                        resolved
                    }.getOrNull()
                    if (rematchedAttempt != null && rematchedAttempt.url.isNotBlank()) {
                        if (isSameAccountScope()) {
                            putCachedPlayback(cacheKey, rematchedAttempt, baseSongHashAliasKey)
                        }
                        return@async rematchedAttempt
                    }
                }
            }

            if (latestKnownNoCopyright) {
                throw ApiFailure(null, "该歌曲在酷狗暂无播放版权或已下架")
            }
            throw ApiFailure(null, "该歌曲暂未获取到播放链接")
        }.also { created ->
            created.invokeOnCompletion {
                inFlightPlayback.remove(cacheKey, created)
            }
        }
    }
    deferred.start()
    return deferred.await()
}

internal suspend fun MusicApiRepository.resolvePlaybackInternal(
    song: Song,
    session: KugouSession?,
    preferredQuality: AudioQuality,
    invalidSessionFlag: java.util.concurrent.atomic.AtomicBoolean? = null
): PlaybackResult {
    // 对齐 MakcRe/KuGouMusicApi song_url_new.js：无论是否已登录均优先尝试 /v6/priv_url 概念版直连解析
    val privResult = suspendRunCatching { resolveVipPrivResult(song, session, preferredQuality, invalidSessionFlag) }.getOrNull()
    if (privResult != null && privResult.url.isNotBlank() && !privResult.isFreePart) {
        return privResult
    }
    return resolveFallbackResult(song, session, preferredQuality, previewFallback = privResult, invalidSessionFlag = invalidSessionFlag)
}

internal suspend fun MusicApiRepository.matchAccompanyHashImpl(song: Song): String {
    if (isValidHash(song.accompanyHash)) return song.accompanyHash
    val originalHashes = KugouAccompanyMatcher.collectOriginalSongHashes(song)
    val cleanTitle = KugouAccompanyMatcher.cleanQueryTitleForAccompany(song.title)
    val cleanArtist = song.artist.trim().takeUnless { it == "未知歌手" || it == "群星" }.orEmpty()
    if (cleanTitle.isBlank()) return ""
    val keyword = "$cleanArtist $cleanTitle 伴奏".trim()
    val matched = suspendRunCatching {
        val res = searchSongs(keyword, page = 1, pageSize = 10)
        res.songs
            .mapNotNull { cand ->
                KugouAccompanyMatcher.scoreOfficialCatalogAccompanyCandidate(song, cand, originalHashes)?.let { cand to it }
            }
            .maxByOrNull { it.second }
            ?.first
            ?.let { it.hashFlac.ifBlank { it.hash320.ifBlank { it.hash128.ifBlank { it.hash } } } }
    }.getOrNull().orEmpty()
    return matched
}

internal fun MusicApiRepository.deduceQualityImpl(
    url: String,
    bitrateRaw: Long?,
    fileSizeBytes: Long,
    durationMs: Long,
    extName: String?,
    requestedQuality: AudioQuality? = null,
    knownSpecs: Map<AudioQuality, SongStreamSpec> = emptyMap(),
    responseQuality: String? = null
): Pair<AudioQuality, Int> {
    val durationSec = (durationMs / 1000.0).coerceAtLeast(1.0)
    val computedKbps = if (fileSizeBytes > 0 && durationMs >= 15_000L) {
        ((fileSizeBytes * 8.0) / durationSec / 1000.0).toInt()
    } else 0

    val reportedKbps = when {
        bitrateRaw == null || bitrateRaw <= 0L -> 0
        bitrateRaw > 50000L -> (bitrateRaw / 1000L).toInt()
        else -> bitrateRaw.toInt()
    }

    // 1. 优先与 /v2/get_res_privilege/lite 缓存的各档位精确字节数或响应明确标注的 quality 比对，消除 24bit/48kHz Hi-Res 与 16bit SQ 的误判
    if (fileSizeBytes > 0L && knownSpecs.isNotEmpty()) {
        val matchedEntry = knownSpecs.entries.firstOrNull { (_, spec) ->
            spec.sizeBytes > 0L && kotlin.math.abs(spec.sizeBytes - fileSizeBytes) <= 65_536L
        }
        if (matchedEntry != null) {
            val matchedKbps = matchedEntry.value.bitrateKbps.takeIf { it > 0 }
                ?: computedKbps.takeIf { it > 0 }
                ?: reportedKbps
            return matchedEntry.key to matchedKbps
        }
    }

    val respQ = responseQuality?.trim()?.lowercase().orEmpty()
    if (respQ.isNotBlank()) {
        when (respQ) {
            "high", "hires", "hi-res", "res" -> {
                val k = computedKbps.takeIf { it in 400..6500 } ?: reportedKbps.takeIf { it in 400..6500 } ?: 2304
                return AudioQuality.HI_RES to k
            }
            "flac", "sq", "lossless" -> {
                val k = computedKbps.takeIf { it in 350..1850 } ?: reportedKbps.takeIf { it in 350..1850 } ?: 920
                return AudioQuality.LOSSLESS to k
            }
            "320", "hq" -> return AudioQuality.HIGH to (reportedKbps.takeIf { it in 220..400 } ?: 320)
            "128" -> return AudioQuality.STANDARD to (reportedKbps.takeIf { it in 64..200 } ?: 128)
        }
    }

    val urlLower = url.lowercase()
    val extLower = (extName ?: "").lowercase()
    val isExplicitLossy = extLower.contains("mp3") || extLower.contains("m4a") || extLower.contains("aac") || extLower.contains("ogg") ||
        urlLower.endsWith(".mp3") || urlLower.contains(".mp3?") || urlLower.endsWith(".m4a") || urlLower.contains(".m4a?") ||
        urlLower.endsWith(".ogg") || urlLower.contains(".ogg?")
    val isExplicitFlac = extLower.contains("flac") || extLower.contains("wav") || extLower.contains("ape") ||
        urlLower.contains(".flac") || urlLower.contains(".wav")

    // 对于 FLAC 无损流，酷狗 tracker 常返回静态枚举 bitRate (如 320 / 999 / 2000)，优先采用真实文件大小与时长反推的实际码率
    val finalKbps = when {
        (isExplicitFlac || fileSizeBytes >= 7_500_000L) && computedKbps in 350..6500 -> computedKbps
        reportedKbps in 64..450 && isExplicitLossy -> reportedKbps
        computedKbps in 64..6500 -> computedKbps
        reportedKbps > 0 -> reportedKbps
        else -> 0
    }

    val quality = when {
        isExplicitLossy -> {
            when {
                requestedQuality == AudioQuality.STANDARD -> AudioQuality.STANDARD
                requestedQuality == AudioQuality.HIGH && finalKbps >= 190 -> AudioQuality.HIGH
                finalKbps >= 220 -> AudioQuality.HIGH
                else -> AudioQuality.STANDARD
            }
        }
        isExplicitFlac -> {
            val sqSpecSize = knownSpecs[AudioQuality.LOSSLESS]?.sizeBytes ?: 0L
            val resSpecSize = knownSpecs[AudioQuality.HI_RES]?.sizeBytes ?: 0L
            when {
                resSpecSize > 0L && fileSizeBytes > 0L && kotlin.math.abs(fileSizeBytes - resSpecSize) < kotlin.math.abs(fileSizeBytes - sqSpecSize) -> AudioQuality.HI_RES
                sqSpecSize > 0L && fileSizeBytes > 0L && fileSizeBytes <= sqSpecSize + 65_536L -> AudioQuality.LOSSLESS
                requestedQuality == AudioQuality.HI_RES -> AudioQuality.HI_RES
                requestedQuality == AudioQuality.LOSSLESS -> AudioQuality.LOSSLESS
                else -> if (finalKbps >= 1150 || reportedKbps >= 1150) AudioQuality.HI_RES else AudioQuality.LOSSLESS
            }
        }
        requestedQuality == AudioQuality.HI_RES && (finalKbps >= 400 || fileSizeBytes >= 7_500_000L) -> AudioQuality.HI_RES
        requestedQuality == AudioQuality.LOSSLESS && (finalKbps >= 350 || fileSizeBytes >= 4_500_000L) -> AudioQuality.LOSSLESS
        (finalKbps >= 1150 || reportedKbps >= 1150) && fileSizeBytes >= 10_000_000L -> AudioQuality.HI_RES
        finalKbps >= 500 || fileSizeBytes >= 7_500_000L -> AudioQuality.LOSSLESS
        finalKbps >= 220 -> AudioQuality.HIGH
        else -> AudioQuality.STANDARD
    }

    return quality to finalKbps
}

internal suspend fun MusicApiRepository.resolveVipPrivResult(
    song: Song,
    session: KugouSession?,
    preferredQuality: AudioQuality,
    invalidSessionFlag: java.util.concurrent.atomic.AtomicBoolean? = null
): PlaybackResult? {
    val d = device()
    val effectiveDfid = resolveEffectiveDfid()

    val cachedSpecs = listOf(song.id, song.hash, song.hash128, song.hash320, song.hashFlac, song.hashHiRes)
        .map { it.trim().lowercase() }
        .firstNotNullOfOrNull { if (it.isNotBlank()) songTechMetaCache[it]?.specs else null }
        .orEmpty()

    // 构建按请求音质从高到低排列的候选 Hash 队列，避免因单一高音质 Hash 受限导致整个 /v6/priv_url 通道放弃
    val tierOrder = when (preferredQuality) {
        AudioQuality.HI_RES -> listOf(AudioQuality.HI_RES, AudioQuality.LOSSLESS, AudioQuality.HIGH, AudioQuality.STANDARD)
        AudioQuality.LOSSLESS -> listOf(AudioQuality.LOSSLESS, AudioQuality.HIGH, AudioQuality.STANDARD)
        AudioQuality.HIGH -> listOf(AudioQuality.HIGH, AudioQuality.STANDARD)
        AudioQuality.STANDARD -> listOf(AudioQuality.STANDARD, AudioQuality.HIGH)
    }
    val candidateTiers = LinkedHashMap<String, AudioQuality>()
    for (tier in tierOrder) {
        val h = song.hashForQuality(tier).ifBlank { cachedSpecs[tier]?.hash.orEmpty() }.trim().lowercase()
        if (h.isNotBlank()) {
            candidateTiers.putIfAbsent(h, tier)
        }
        if (tier == AudioQuality.STANDARD) {
            val mp3Fallback = song.mp3Hash128.trim().lowercase()
            if (mp3Fallback.isNotBlank()) {
                candidateTiers.putIfAbsent(mp3Fallback, AudioQuality.STANDARD)
            }
        }
    }
    if (song.hash.isNotBlank()) {
        candidateTiers.putIfAbsent(song.hash.trim().lowercase(), preferredQuality)
    }

    val userId = session?.userId?.takeIf { it.isNotBlank() } ?: "0"
    val token = session?.token.orEmpty()
    val effectiveVipToken = session?.vipToken?.takeIf { it.isNotBlank() } ?: token
    val vipLevel = if (token.isNotBlank()) 6 else 0
    val privVipType = if (token.isNotBlank()) "6" else "0"
    val salt = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
    var bestPreviewFallback: PlaybackResult? = null

    for ((targetHash, tierQuality) in candidateTiers) {
        currentCoroutineContext().ensureActive()
        val clientTimeMs = System.currentTimeMillis()
        val keyRaw = "${targetHash.lowercase()}185672dd44712f60bb1736df5a377e823116${d.mid}$userId"
        val trackerKey = KugouSigner.md5(keyRaw)

        val targetQualities = when (tierQuality) {
            AudioQuality.STANDARD -> listOf("128", "320")
            AudioQuality.HIGH -> listOf("320", "128")
            AudioQuality.LOSSLESS -> listOf("flac", "320", "128")
            AudioQuality.HI_RES -> listOf("high", "flac", "320", "128")
        }

        val qualitiesArr = JsonArray().apply {
            targetQualities.forEach { add(it) }
        }

        val resource = JsonObject().apply {
            addProperty("album_audio_id", song.albumAudioId)
            addProperty("collect_list_id", "3")
            addProperty("collect_time", clientTimeMs)
            addProperty("hash", targetHash.lowercase())
            addProperty("id", 0)
            addProperty("page_id", 1)
            addProperty("type", "audio")
        }

        val trackerParam = JsonObject().apply {
            addProperty("all_m", 1)
            addProperty("auth", "")
            addProperty("is_free_part", 0)
            addProperty("key", trackerKey)
            addProperty("module_id", 0)
            addProperty("need_climax", 1)
            addProperty("need_xcdn", 1)
            addProperty("open_time", "")
            addProperty("pid", "411")
            addProperty("pidversion", "3001")
            addProperty("priv_vip_type", privVipType)
            addProperty("viptoken", effectiveVipToken)
        }

        val body = JsonObject().apply {
            addProperty("area_code", "1")
            addProperty("behavior", "play")
            add("qualities", qualitiesArr)
            add("resource", resource)
            addProperty("token", token)
            add("tracker_param", trackerParam)
            addProperty("userid", userId)
            addProperty("vip", vipLevel)
            addProperty("vip_type", vipLevel)
            addProperty("vip_token", effectiveVipToken)
            addProperty("key", trackerKey)
        }

        val query = linkedMapOf(
            "appid" to "3116",
            "clientver" to "11440",
            "mid" to d.mid,
            "dfid" to effectiveDfid,
            "clienttime" to (clientTimeMs / 1000).toString(),
            "token" to token,
            "userid" to userId
        )
        val bodyStr = KugouSigner.gson.toJson(body)
        val sortedParams = query.toSortedMap().entries.joinToString("") { "${it.key}=${it.value}" }
        query["signature"] = KugouSigner.md5("$salt$sortedParams$bodyStr$salt")

        val reqHeaders = mapOf(
            "x-router" to "tracker.kugou.com",
            "dfid" to effectiveDfid,
            "mid" to d.mid,
            "clienttime" to (clientTimeMs / 1000).toString(),
            "content-type" to "application/json; charset=utf-8"
        )

        val gatewayPrivResp = suspendRunCatching {
            transport.callAdvanced(
                path = "/v6/priv_url",
                host = "https://gateway.kugou.com",
                method = "POST",
                query = query,
                body = body,
                session = session,
                headers = reqHeaders,
                sign = false,
                includeDefaultParams = false,
                idempotent = true
            )
        }.getOrNull()?.also {
            if (it.code in SESSION_EXPIRED_ERROR_CODES) invalidSessionFlag?.set(true)
        }
        val response = gatewayPrivResp?.takeIf { extractPlayUrl(it.data) != null } ?: suspendRunCatching {
            transport.callAdvanced(
                path = "/v6/priv_url",
                host = "https://tracker.kugou.com",
                method = "POST",
                query = query,
                body = body,
                session = session,
                headers = reqHeaders,
                sign = false,
                includeDefaultParams = false,
                idempotent = true
            )
        }.getOrNull()?.also {
            if (it.code in SESSION_EXPIRED_ERROR_CODES) invalidSessionFlag?.set(true)
        } ?: continue

        val data = response.data
        val playUrl = extractPlayUrl(data) ?: continue
        val bitrate = (data.number("bitrate") ?: data.number("bitRate") ?: 0).toLong()
        val extName = data.text("extname") ?: data.text("extName")
        val respQualityStr = data.text("quality") ?: data.obj("ext_info")?.text("quality")
        val respDurSec = (data.number("timeLength") ?: data.number("timelength") ?: 0).toLong()
        val effectiveDurMs = song.durationMs.takeIf { it > 0L } ?: if (respDurSec in 1..10000) respDurSec * 1000L else respDurSec
        val fileSize = data.longVal("file_size") ?: data.longVal("fileSize") ?: 0L

        val expectedVipQuality = when {
            tierQuality == AudioQuality.HI_RES && song.hashHiRes.isNotBlank() && targetHash.equals(song.hashHiRes, ignoreCase = true) -> AudioQuality.HI_RES
            tierQuality >= AudioQuality.LOSSLESS && song.hashFlac.isNotBlank() && targetHash.equals(song.hashFlac, ignoreCase = true) -> AudioQuality.LOSSLESS
            tierQuality >= AudioQuality.HIGH && song.hash320.isNotBlank() && targetHash.equals(song.hash320, ignoreCase = true) -> AudioQuality.HIGH
            else -> tierQuality
        }
        val (actualQuality, kbps) = deduceQuality(
            url = playUrl,
            bitrateRaw = bitrate,
            fileSizeBytes = fileSize,
            durationMs = effectiveDurMs,
            extName = extName,
            requestedQuality = expectedVipQuality,
            knownSpecs = cachedSpecs,
            responseQuality = respQualityStr
        )
        val (climaxStart, climaxEnd) = extractClimaxRange(data)

        val privStatus = data.number("priv_status") ?: -1
        val failProcess = data.arr("fail_process")
        val isFreePartStream = data.obj("ext_info")?.number("is_free_part") == 1 ||
            data.number("is_free_part") == 1 ||
            privStatus == 0 ||
            (failProcess != null && failProcess.size() > 0) ||
            (fileSize in 1 until 200 * 1024)

        if (isFreePartStream) {
            if (bestPreviewFallback == null) {
                bestPreviewFallback = PlaybackResult(
                    url = playUrl,
                    actualQuality = actualQuality,
                    bitrateKbps = kbps,
                    fileSizeByte = fileSize,
                    climaxStartMs = climaxStart,
                    climaxEndMs = climaxEnd,
                    isFreePart = true,
                    resolvedHash = targetHash.lowercase()
                )
            }
            continue
        }

        return PlaybackResult(
            url = playUrl,
            actualQuality = actualQuality,
            bitrateKbps = kbps,
            fileSizeByte = fileSize,
            climaxStartMs = climaxStart,
            climaxEndMs = climaxEnd,
            resolvedHash = targetHash.lowercase()
        )
    }
    return bestPreviewFallback
}

internal fun MusicApiRepository.extractClimaxRange(data: JsonObject): Pair<Long, Long> {
    val climaxObj = data.obj("climax_info")
        ?: data.objects("climax_info").firstOrNull()
        ?: data.obj("trans_param")?.obj("climax_info")
        ?: data.objects("trans_param").firstOrNull()?.obj("climax_info")
    if (climaxObj != null) {
        val rawStart = (climaxObj.number("start_time") ?: climaxObj.number("starttime") ?: 0).toLong()
        val rawEnd = (climaxObj.number("end_time") ?: climaxObj.number("endtime") ?: 0).toLong()
        val rawDur = (climaxObj.number("timelength") ?: 0).toLong()
        val startMs = if (rawStart in 1..600) rawStart * 1000L else rawStart
        val endMs = when {
            rawEnd in 1..600 -> rawEnd * 1000L
            rawEnd > 600 -> rawEnd
            rawDur > 0 -> startMs + (if (rawDur in 1..120) rawDur * 1000L else rawDur)
            else -> 0L
        }
        if (startMs > 0L && endMs > startMs + 5_000L) {
            return startMs to endMs
        }
    }
    return 0L to 0L
}

internal fun MusicApiRepository.normalizeStreamUrl(raw: String?): String? {
    if (raw.isNullOrBlank()) return null
    val trimmed = raw.trim()
    return when {
        trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
        trimmed.startsWith("//") -> "https:$trimmed"
        else -> null
    }
}

internal fun MusicApiRepository.extractPlayUrl(obj: JsonObject): String? {
    normalizeStreamUrl(obj.text("url"))?.let { return it }
    normalizeStreamUrl(obj.text("play_url"))?.let { return it }
    normalizeStreamUrl(obj.text("playUrl"))?.let { return it }

    val urlArr = obj.get("url")?.takeIf { it.isJsonArray }?.asJsonArray
    if (urlArr != null) {
        for (el in urlArr) {
            if (el.isJsonPrimitive) {
                normalizeStreamUrl(el.asString)?.let { return it }
            }
        }
    }

    obj.objects("trans_param").forEach { tp ->
        normalizeStreamUrl(tp.text("url"))?.let { return it }
    }
    obj.obj("trans_param")?.let { tp ->
        normalizeStreamUrl(tp.text("url"))?.let { return it }
    }

    normalizeStreamUrl(obj.text("backup_url"))?.let { return it }
    normalizeStreamUrl(obj.text("backupUrl"))?.let { return it }
    for (backupKey in listOf("backup_url", "backupUrl")) {
        val backupArr = obj.get(backupKey)?.takeIf { it.isJsonArray }?.asJsonArray
        if (backupArr != null) {
            for (el in backupArr) {
                if (el.isJsonPrimitive) {
                    normalizeStreamUrl(el.asString)?.let { return it }
                }
            }
        }
    }
    return null
}

internal suspend fun MusicApiRepository.resolveFallbackResult(
    song: Song,
    session: KugouSession?,
    preferredQuality: AudioQuality,
    previewFallback: PlaybackResult? = null,
    invalidSessionFlag: java.util.concurrent.atomic.AtomicBoolean? = null
): PlaybackResult {
    val d = device()
    val effectiveDfid = resolveEffectiveDfid()
    val userId = session?.userId?.takeIf { it.isNotBlank() } ?: "0"
    val token = session?.token.orEmpty()
    val vipToken = session?.vipToken?.takeIf { it.isNotBlank() } ?: token
    val vipType = if (token.isNotBlank()) "6" else "0"
    val clientTime = System.currentTimeMillis() / 1000
    val salt = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"

    val cachedSpecs = listOf(song.id, song.hash, song.hash128, song.hash320, song.hashFlac, song.hashHiRes)
        .map { it.trim().lowercase() }
        .firstNotNullOfOrNull { if (it.isNotBlank()) songTechMetaCache[it]?.specs else null }
        .orEmpty()

    val qualityTiers = when (preferredQuality) {
        AudioQuality.HI_RES -> listOf(AudioQuality.HI_RES, AudioQuality.LOSSLESS, AudioQuality.HIGH, AudioQuality.STANDARD)
        AudioQuality.LOSSLESS -> listOf(AudioQuality.LOSSLESS, AudioQuality.HIGH, AudioQuality.STANDARD)
        AudioQuality.HIGH -> listOf(AudioQuality.HIGH, AudioQuality.STANDARD)
        AudioQuality.STANDARD -> listOf(AudioQuality.STANDARD, AudioQuality.HIGH)
    }

    val candidates = LinkedHashSet<Pair<String, String>>()
    for (tier in qualityTiers) {
        when (tier) {
            AudioQuality.HI_RES -> {
                val h = song.hashHiRes.ifBlank { cachedSpecs[AudioQuality.HI_RES]?.hash.orEmpty() }
                if (h.isNotBlank()) candidates.add(h.lowercase() to "high")
            }
            AudioQuality.LOSSLESS -> {
                val h = song.hashFlac.ifBlank { cachedSpecs[AudioQuality.LOSSLESS]?.hash.orEmpty() }
                if (h.isNotBlank()) candidates.add(h.lowercase() to "flac")
            }
            AudioQuality.HIGH -> {
                val h = song.hash320.ifBlank { cachedSpecs[AudioQuality.HIGH]?.hash.orEmpty() }
                if (h.isNotBlank()) candidates.add(h.lowercase() to "320")
            }
            AudioQuality.STANDARD -> {
                val specStd = cachedSpecs[AudioQuality.STANDARD]?.hash.orEmpty()
                if (specStd.isNotBlank()) candidates.add(specStd.lowercase() to "128")
                val std = song.hash128.ifBlank { song.hash }.lowercase()
                if (std.isNotBlank()) candidates.add(std to "128")
                val mp3Std = song.mp3Hash128.trim().lowercase()
                if (mp3Std.isNotBlank()) candidates.add(mp3Std to "128")
            }
        }
    }
    if (song.hash.isNotBlank()) {
        val primaryLower = song.hash.lowercase()
        val defaultQ = song.quality.ifBlank { "128" }
        candidates.add(primaryLower to defaultQ)
        candidates.add(primaryLower to "128")
    }

    for ((hashLower, qualityParam) in candidates) {
        currentCoroutineContext().ensureActive()
        val keyRaw = "${hashLower}185672dd44712f60bb1736df5a377e823116${d.mid}$userId"
        val key = KugouSigner.md5(keyRaw)

        // 对齐 MakcRe/KuGouMusicApi module/song_url.js：始终携带 userid/token/vip_type/vip_token，确保未登录访客态 key 校验通过
        val query = linkedMapOf(
            "album_id" to (song.albumId.ifBlank { "0" }),
            "area_code" to "1",
            "hash" to hashLower,
            "ssa_flag" to "is_fromtrack",
            "version" to "11440",
            "page_id" to "967177915",
            "quality" to qualityParam,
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
            "vip_type" to vipType,
            "vip_token" to vipToken,
            "key" to key
        )
        if (token.isNotBlank()) {
            query["vipType"] = vipType
            query["vipToken"] = vipToken
        }

        val sortedParams = query.toSortedMap().entries.joinToString("") { "${it.key}=${it.value}" }
        query["signature"] = KugouSigner.md5("$salt$sortedParams$salt")

        val trackerHeaders = mapOf(
            "x-router" to "tracker.kugou.com",
            "dfid" to effectiveDfid,
            "mid" to d.mid,
            "clienttime" to clientTime.toString()
        )
        val cdnHeaders = mapOf(
            "x-router" to "trackercdn.kugou.com",
            "dfid" to effectiveDfid,
            "mid" to d.mid,
            "clienttime" to clientTime.toString()
        )

        val response = suspendRunCatching {
            transport.callAdvanced(
                path = "/v5/url",
                session = session,
                query = query,
                headers = trackerHeaders,
                sign = false,
                includeDefaultParams = false
            )
        }.getOrNull()?.also {
            if (it.code in SESSION_EXPIRED_ERROR_CODES) invalidSessionFlag?.set(true)
        }?.takeIf { extractPlayUrl(it.data) != null } ?: suspendRunCatching {
            transport.callAdvanced(
                path = "/v5/url",
                host = "https://tracker.kugou.com",
                session = session,
                query = query,
                headers = trackerHeaders,
                sign = false,
                includeDefaultParams = false
            )
        }.getOrNull()?.also {
            if (it.code in SESSION_EXPIRED_ERROR_CODES) invalidSessionFlag?.set(true)
        }?.takeIf { extractPlayUrl(it.data) != null } ?: suspendRunCatching {
            transport.callAdvanced(
                path = "/i/v2/",
                host = "http://trackercdn.kugou.com",
                session = session,
                query = query,
                headers = cdnHeaders,
                sign = false,
                includeDefaultParams = false
            )
        }.getOrNull()?.also {
            if (it.code in SESSION_EXPIRED_ERROR_CODES) invalidSessionFlag?.set(true)
        }

        response?.let {
            val url = extractPlayUrl(it.data)
            if (!url.isNullOrBlank()) {
                val fSize = it.data.longVal("fileSize") ?: it.data.longVal("file_size") ?: 0L
                val bRate = (it.data.number("bitRate") ?: it.data.number("bitrate") ?: 0).toLong()
                val ext = it.data.text("extName") ?: it.data.text("extname")
                val respDurRaw = (it.data.number("timeLength") ?: it.data.number("timelength") ?: 0).toLong()
                val respDurMs = if (respDurRaw in 1L..10_000L) respDurRaw * 1000L else respDurRaw
                val effectiveDurMs = song.durationMs.takeIf { it > 0L } ?: respDurMs
                val reqTier = when (qualityParam.lowercase()) {
                    "high", "hires", "res" -> AudioQuality.HI_RES
                    "flac", "sq", "lossless" -> AudioQuality.LOSSLESS
                    "320", "hq" -> AudioQuality.HIGH
                    else -> AudioQuality.STANDARD
                }
                val (q, kbps) = deduceQuality(url, bRate, fSize, effectiveDurMs, ext, reqTier, cachedSpecs)
                val (cStart, cEnd) = extractClimaxRange(it.data)
                val isExplicitFreePart = (it.data.number("is_free_part") ?: it.data.number("IsFreePart") ?: 0) == 1 ||
                    (it.data.number("priv_status") ?: 0) == 5 ||
                    (respDurMs in 1_000L..65_000L && song.durationMs >= 100_000L && respDurMs < song.durationMs / 2L)
                return PlaybackResult(url, q, kbps, fSize, cStart, cEnd, isFreePart = isExplicitFreePart, resolvedHash = hashLower)
            }
        }
    }

    if (previewFallback != null && previewFallback.url.isNotBlank()) {
        return previewFallback
    }

    // 5. 若整轨因版权或数字专辑需要购买限制，平滑降级至试听流 (is_free_part=1 & IsFreePart=1)
    val defaultHash = song.hash128.ifBlank { song.mp3Hash128.ifBlank { song.hash.ifBlank { song.hash320 } } }.lowercase()
    if (defaultHash.isBlank()) {
        throw ApiFailure(null, "该歌曲暂未获取到播放链接")
    }
    val freeKeyRaw = "${defaultHash}185672dd44712f60bb1736df5a377e823116${d.mid}$userId"
    val freePartQuery = linkedMapOf(
        "album_id" to (song.albumId.ifBlank { "0" }),
        "area_code" to "1",
        "hash" to defaultHash,
        "ssa_flag" to "is_fromtrack",
        "version" to "11440",
        "page_id" to "967177915",
        "quality" to "128",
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
        "vip_type" to vipType,
        "vip_token" to vipToken,
        "key" to KugouSigner.md5(freeKeyRaw),
        "is_free_part" to "1",
        "IsFreePart" to "1"
    )
    val freeSorted = freePartQuery.toSortedMap().entries.joinToString("") { "${it.key}=${it.value}" }
    freePartQuery["signature"] = KugouSigner.md5("$salt$freeSorted$salt")
    val freeHeaders = mapOf(
        "x-router" to "tracker.kugou.com",
        "dfid" to effectiveDfid,
        "mid" to d.mid,
        "clienttime" to clientTime.toString()
    )
    val freeResp = suspendRunCatching {
        transport.callAdvanced(
            path = "/v5/url",
            session = session,
            query = freePartQuery,
            headers = freeHeaders,
            sign = false,
            includeDefaultParams = false
        )
    }.getOrNull()?.takeIf { extractPlayUrl(it.data) != null } ?: suspendRunCatching {
        transport.callAdvanced(
            path = "/v5/url",
            host = "https://tracker.kugou.com",
            session = session,
            query = freePartQuery,
            headers = freeHeaders,
            sign = false,
            includeDefaultParams = false
        )
    }.getOrNull()?.takeIf { extractPlayUrl(it.data) != null } ?: suspendRunCatching {
        transport.callAdvanced(
            path = "/i/v2/",
            host = "http://trackercdn.kugou.com",
            session = session,
            query = freePartQuery,
            headers = mapOf("x-router" to "trackercdn.kugou.com", "dfid" to effectiveDfid, "mid" to d.mid, "clienttime" to clientTime.toString()),
            sign = false,
            includeDefaultParams = false
        )
    }.getOrNull() ?: suspendRunCatching {
        transport.callAdvanced(
            path = "/yy/index.php",
            host = "https://wwwapi.kugou.com",
            session = session,
            query = mapOf(
                "r" to "play/getdata",
                "hash" to defaultHash,
                "album_id" to (song.albumId.ifBlank { "0" }),
                "album_audio_id" to song.albumAudioId.toString(),
                "mid" to d.mid,
                "dfid" to effectiveDfid,
                "platid" to "4"
            ),
            sign = false,
            includeDefaultParams = false
        )
    }.getOrNull()

    freeResp?.let {
        val dataObj = it.data.obj("data") ?: it.data
        val freeUrl = extractPlayUrl(dataObj) ?: extractPlayUrl(it.data)
        if (!freeUrl.isNullOrBlank()) {
            val fSize = dataObj.longVal("fileSize") ?: dataObj.longVal("file_size") ?: dataObj.longVal("filesize") ?: 0L
            val bRate = (dataObj.number("bitRate") ?: dataObj.number("bitrate") ?: 0).toLong()
            val ext = dataObj.text("extName") ?: dataObj.text("extname") ?: "mp3"
            val (q, kbps) = deduceQuality(freeUrl, bRate, fSize, song.durationMs, ext, AudioQuality.STANDARD, cachedSpecs)
            val (cStart, cEnd) = extractClimaxRange(dataObj)
            return PlaybackResult(freeUrl, q, kbps, fSize, cStart, cEnd, isFreePart = true, resolvedHash = defaultHash)
        }
    }

    throw ApiFailure(null, "该歌曲暂未获取到播放链接")
}

internal suspend fun MusicApiRepository.probeAudioStreamHeader(url: String): com.concept.music.service.AudioStreamHeaderInfo? {
    if (url.isBlank()) return null
    if (!com.concept.music.service.AppPermissionManager.isPermissionEnabled(
            com.concept.music.service.AppPermissionType.NETWORK_ACCESS
        )
    ) {
        return null
    }
    if (!com.concept.music.util.SecurityGuards.isSafeExternalMediaUrl(url)) {
        return null
    }
    val parentJob = currentCoroutineContext()[Job]
    val activeCall = AtomicReference<okhttp3.Call?>(null)
    val cancelHandle = parentJob?.invokeOnCompletion { cause ->
        if (cause != null) {
            activeCall.get()?.cancel()
        }
    }
    return try {
        currentCoroutineContext().ensureActive()
        suspendRunCatching {
            com.concept.music.util.SecurityGuards.executeSafeExternalMediaGet(
                baseClient = NetworkClientProvider.baseClient,
                initialUrl = url,
                headers = mapOf(
                    "Range" to "bytes=0-511",
                    "User-Agent" to "Android15-1070-11440-46-0-DiscoveryDRADProtocol-wifi"
                ),
                maxRedirects = 4,
                onCallCreated = { call ->
                    activeCall.set(call)
                    if (parentJob?.isCancelled == true) {
                        call.cancel()
                    }
                }
            ).use { resp ->
                // 严格要求 HTTP 206 Partial Content；若 CDN 忽略 Range 返回 HTTP 200 全量流，立即取消并关闭响应按无效探测处理
                if (resp.code != 206) {
                    activeCall.get()?.cancel()
                    return@use null
                }
                val bodyStream = resp.body?.byteStream() ?: return@use null
                val buf = ByteArray(512)
                var totalRead = 0
                while (totalRead < buf.size) {
                    val r = bodyStream.read(buf, totalRead, buf.size - totalRead)
                    if (r <= 0) break
                    totalRead += r
                }
                if (totalRead >= 12) {
                    com.concept.music.service.AudioMetadataEmbedder.parseStreamHeader(buf.copyOf(totalRead))
                } else null
            }
        }.getOrNull()
    } finally {
        cancelHandle?.dispose()
    }
}
