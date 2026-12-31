package com.concept.music.data.model

import androidx.compose.runtime.Immutable

enum class AudioQuality(val apiValue: String, val label: String) {
    STANDARD("128", "标准 128K"),
    HIGH("320", "高品 320K"),
    LOSSLESS("flac", "无损 SQ"),
    HI_RES("high", "Hi-Res");

    val shortBadge: String
        get() = when (this) {
            STANDARD -> "128K"
            HIGH -> "320K"
            LOSSLESS -> "SQ"
            HI_RES -> "Hi-Res"
        }
}

private fun isKnownAudioExtension(s: String, extStart: Int, extLen: Int): Boolean {
    return when (extLen) {
        3 -> s.regionMatches(extStart, "mp3", 0, 3, ignoreCase = true) ||
            s.regionMatches(extStart, "wav", 0, 3, ignoreCase = true) ||
            s.regionMatches(extStart, "m4a", 0, 3, ignoreCase = true) ||
            s.regionMatches(extStart, "aac", 0, 3, ignoreCase = true) ||
            s.regionMatches(extStart, "ogg", 0, 3, ignoreCase = true) ||
            s.regionMatches(extStart, "ape", 0, 3, ignoreCase = true) ||
            s.regionMatches(extStart, "dsf", 0, 3, ignoreCase = true) ||
            s.regionMatches(extStart, "dff", 0, 3, ignoreCase = true) ||
            s.regionMatches(extStart, "wma", 0, 3, ignoreCase = true)
        4 -> s.regionMatches(extStart, "flac", 0, 4, ignoreCase = true) ||
            s.regionMatches(extStart, "alac", 0, 4, ignoreCase = true) ||
            s.regionMatches(extStart, "opus", 0, 4, ignoreCase = true)
        else -> false
    }
}

/**
 * 剥离酷狗私有云歌单/云盘曲目名末尾附带的音频文件扩展名（如 .mp3 / .flac / .wav），
 * 仅作用于末尾已知音频后缀，避免误伤包含英文句点的正常曲名（如 Mr. Brightside、3.14）。
 */
fun stripKnownAudioFileExtension(raw: String): String {
    val trimmed = raw.trim()
    val len = trimmed.length
    if (len == 0) return ""
    val dot = trimmed.lastIndexOf('.')
    if (dot <= 0) return trimmed
    val extLen = len - dot - 1
    if (extLen != 3 && extLen != 4) return trimmed
    if (!isKnownAudioExtension(trimmed, dot + 1, extLen)) return trimmed
    val stripped = trimmed.substring(0, dot).trim()
    return stripped.ifBlank { trimmed }
}

@Immutable
data class Song(
    val id: String,
    val hash: String = "",
    val hash128: String = "",
    val mp3Hash128: String = "",
    val hash320: String = "",
    val hashFlac: String = "",
    val hashHiRes: String = "",
    val accompanyHash: String = "",
    val hashMultitrack: String = "",
    val fileSize128: Long = 0L,
    val fileSize320: Long = 0L,
    val fileSizeFlac: Long = 0L,
    val title: String,
    val artist: String,
    val artistId: String = "",
    val album: String = "",
    val albumId: String = "",
    val coverUrl: String = "",
    val durationMs: Long = 0,
    val isVip: Boolean = false,
    val isFreePrivilege: Boolean = false,
    val isLossless: Boolean = false,
    val playUrl: String = "",
    val albumAudioId: Long = 0L,
    val audioId: Long = 0L,
    val mixSongId: String = "",
    val quality: String = "320",
    val isHiRes: Boolean = false,
    val isFavorite: Boolean = false,
    val fileId: Long = 0L,
    val availableQualities: List<AudioQuality> = emptyList(),
    val actualPlayQuality: AudioQuality? = null,
    val bitrateKbps: Int = 0,
    val fileSizeByte: Long = 0L,
    val climaxStartMs: Long = 0L,
    val climaxEndMs: Long = 0L,
    val publishDate: String = "",
    val matchedLyricSnippet: String = "",
    val cloudKvId: Long = 0L,
    val cloudExtName: String = "",
    val versionTag: String = "",
    val sourceDeviceLabel: String = "",
    val playCount: Int = 0,
    val addTimeSec: Long = 0L,
    val cloudSortOrder: Long = 0L,
    val localUri: String = "",
    val localFolderId: String = "",
    val localFolderName: String = "",
    val localFormat: String = "",
    val sampleRateHz: Int = 0,
    val bitDepth: Int = 0,
    val localLyricUri: String = "",
    val copyrightUnavailable: Boolean = false,
    val isOriginal: Boolean = false,
    val isLegacyCopyright: Boolean = false,
    val heatLevel: Int = 0,
    val ownerCount: Int = 0,
    val language: String = ""
) {
    val hasCopyright: Boolean
        get() = !copyrightUnavailable

    val isCloudSong: Boolean
        get() = cloudKvId > 0L || id.startsWith("cloud_")

    val isLocalSong: Boolean
        get() = localUri.isNotBlank() || id.startsWith("local_")

    val localQualityBadgeLabel: String
        get() {
            if (!isLocalSong) return highestQuality.shortBadge
            val fmt = localFormat.uppercase(java.util.Locale.ROOT)
            return when {
                isHiRes -> "Hi-Res"
                fmt.isNotBlank() -> fmt
                isLossless -> "SQ"
                else -> highestQuality.shortBadge
            }
        }

    val hasAccompaniment: Boolean
        get() = accompanyHash.isNotBlank()

    /**
     * 有效副歌（高潮）起点毫秒数 ([INNOV-01])
     * 若服务端返回了有效的 climax_info 则优先使用；否则智能截取黄金副歌区间（30% 处起播，持续 28 秒）
     */
    val effectiveClimaxStartMs: Long
        get() {
            if (climaxStartMs > 0L && climaxEndMs > climaxStartMs + 8_000L) {
                return climaxStartMs
            }
            val dur = durationMs.takeIf { it > 45_000L } ?: 180_000L
            return (dur * 30 / 100).coerceIn(25_000L, (dur - 35_000L).coerceAtLeast(25_000L))
        }

    /**
     * 有效副歌（高潮）终点毫秒数 ([INNOV-01])
     */
    val effectiveClimaxEndMs: Long
        get() {
            if (climaxStartMs > 0L && climaxEndMs > climaxStartMs + 8_000L) {
                return climaxEndMs
            }
            val dur = durationMs.takeIf { it > 45_000L } ?: 180_000L
            return (effectiveClimaxStartMs + 28_000L).coerceAtMost((dur - 4_000L).coerceAtLeast(effectiveClimaxStartMs + 15_000L))
        }

    val effectiveQualities: List<AudioQuality>
        get() {
            if (isLocalSong) {
                val nativeQ = actualPlayQuality ?: when {
                    isHiRes -> AudioQuality.HI_RES
                    isLossless -> AudioQuality.LOSSLESS
                    bitrateKbps >= 256 || quality == "320" -> AudioQuality.HIGH
                    else -> AudioQuality.STANDARD
                }
                return listOf(nativeQ)
            }
            if (availableQualities.isNotEmpty()) return availableQualities
            val list = mutableListOf(AudioQuality.STANDARD)
            if (hash320.isNotBlank() || quality == "320" || isLossless || isHiRes) {
                list.add(AudioQuality.HIGH)
            }
            if (hashFlac.isNotBlank() || isLossless || isHiRes) {
                list.add(AudioQuality.LOSSLESS)
            }
            if (hashHiRes.isNotBlank() || isHiRes) {
                list.add(AudioQuality.HI_RES)
            }
            actualPlayQuality?.let { if (it !in list) list.add(it) }
            return list.distinct().sortedBy { it.ordinal }
        }

    val highestQuality: AudioQuality
        get() = effectiveQualities.maxByOrNull { it.ordinal }
            ?: when {
                isHiRes -> AudioQuality.HI_RES
                isLossless -> AudioQuality.LOSSLESS
                quality == "320" -> AudioQuality.HIGH
                else -> AudioQuality.STANDARD
            }

    fun hashForQuality(q: AudioQuality): String = when (q) {
        AudioQuality.HI_RES -> hashHiRes.ifBlank { hashFlac.ifBlank { hash320.ifBlank { hash } } }
        AudioQuality.LOSSLESS -> hashFlac.ifBlank { hash320.ifBlank { hash } }
        AudioQuality.HIGH -> hash320.ifBlank { hash }
        AudioQuality.STANDARD -> hash128.ifBlank { hash }
    }

    val durationFormatted: String
        get() {
            val totalSeconds = durationMs / 1000
            val minutes = totalSeconds / 60
            val seconds = totalSeconds % 60
            return String.format(java.util.Locale.getDefault(), "%02d:%02d", minutes, seconds)
        }

    @Suppress("USELESS_ELVIS", "SENSELESS_COMPARISON")
    fun sanitizeFromJson(): Song {
        val rawMix = (mixSongId as String?)?.trim().orEmpty()
        val resolvedMix = rawMix.ifBlank {
            (albumAudioId.takeIf { it > 0L } ?: audioId.takeIf { it > 0L })?.toString().orEmpty()
        }
        val safeTitleRaw = (title as String?) ?: ""
        val cleanTitle = stripKnownAudioFileExtension(safeTitleRaw)
        // 快路径：已由 Kotlin 正常构造且无缺失/需清洗字段时零分配直接返回 this
        if ((id as String?) != null &&
            (hash as String?) != null &&
            (hash128 as String?) != null &&
            (mp3Hash128 as String?) != null &&
            (hash320 as String?) != null &&
            (hashFlac as String?) != null &&
            (hashHiRes as String?) != null &&
            (accompanyHash as String?) != null &&
            (hashMultitrack as String?) != null &&
            cleanTitle === safeTitleRaw &&
            (artist as String?) != null &&
            (artistId as String?) != null &&
            (album as String?) != null &&
            (albumId as String?) != null &&
            (coverUrl as String?) != null &&
            (playUrl as String?) != null &&
            resolvedMix == (mixSongId as String?) &&
            (quality as String?) != null &&
            (availableQualities as List<AudioQuality?>?) != null &&
            (publishDate as String?) != null &&
            (matchedLyricSnippet as String?) != null &&
            (cloudExtName as String?) != null &&
            (versionTag as String?) != null &&
            (sourceDeviceLabel as String?) != null &&
            (localUri as String?) != null &&
            (localFolderId as String?) != null &&
            (localFolderName as String?) != null &&
            (localFormat as String?) != null &&
            (localLyricUri as String?) != null &&
            (language as String?) != null &&
            heatLevel >= 0 &&
            ownerCount >= 0
        ) {
            var hasNullQuality = false
            val qList = availableQualities as List<AudioQuality?>
            for (qi in 0 until qList.size) {
                if (qList[qi] == null) {
                    hasNullQuality = true
                    break
                }
            }
            if (!hasNullQuality) return this
        }
        return Song(
            id = (id as String?) ?: "",
            hash = (hash as String?) ?: "",
            hash128 = (hash128 as String?) ?: "",
            mp3Hash128 = (mp3Hash128 as String?) ?: "",
            hash320 = (hash320 as String?) ?: "",
            hashFlac = (hashFlac as String?) ?: "",
            hashHiRes = (hashHiRes as String?) ?: "",
            accompanyHash = (accompanyHash as String?) ?: "",
            hashMultitrack = (hashMultitrack as String?) ?: "",
            fileSize128 = fileSize128,
            fileSize320 = fileSize320,
            fileSizeFlac = fileSizeFlac,
            title = cleanTitle,
            artist = (artist as String?) ?: "",
            artistId = (artistId as String?) ?: "",
            album = (album as String?) ?: "",
            albumId = (albumId as String?) ?: "",
            coverUrl = (coverUrl as String?) ?: "",
            durationMs = durationMs,
            isVip = isVip,
            isFreePrivilege = isFreePrivilege,
            isLossless = isLossless,
            playUrl = (playUrl as String?) ?: "",
            albumAudioId = albumAudioId,
            audioId = audioId,
            mixSongId = resolvedMix,
            quality = (quality as String?) ?: "320",
            isHiRes = isHiRes,
            isFavorite = isFavorite,
            fileId = fileId,
            availableQualities = (availableQualities as List<AudioQuality?>?)?.filterNotNull() ?: emptyList(),
            actualPlayQuality = actualPlayQuality,
            bitrateKbps = bitrateKbps,
            fileSizeByte = fileSizeByte,
            climaxStartMs = climaxStartMs,
            climaxEndMs = climaxEndMs,
            publishDate = (publishDate as String?) ?: "",
            matchedLyricSnippet = (matchedLyricSnippet as String?) ?: "",
            cloudKvId = cloudKvId,
            cloudExtName = (cloudExtName as String?) ?: "",
            versionTag = (versionTag as String?) ?: "",
            sourceDeviceLabel = (sourceDeviceLabel as String?) ?: "",
            playCount = playCount,
            addTimeSec = addTimeSec,
            cloudSortOrder = cloudSortOrder,
            localUri = (localUri as String?) ?: "",
            localFolderId = (localFolderId as String?) ?: "",
            localFolderName = (localFolderName as String?) ?: "",
            localFormat = (localFormat as String?) ?: "",
            sampleRateHz = sampleRateHz,
            bitDepth = bitDepth,
            localLyricUri = (localLyricUri as String?) ?: "",
            copyrightUnavailable = copyrightUnavailable,
            isOriginal = isOriginal,
            isLegacyCopyright = isLegacyCopyright,
            heatLevel = heatLevel.coerceAtLeast(0),
            ownerCount = ownerCount.coerceAtLeast(0),
            language = (language as String?) ?: ""
        )
        }
}

@Immutable
data class SearchResult(
    val songs: List<Song> = emptyList(),
    val total: Int = 0,
    val page: Int = 1,
    val pageSize: Int = 50
) {
    val hasMore: Boolean
        get() = songs.isNotEmpty() && page * pageSize < total
}
