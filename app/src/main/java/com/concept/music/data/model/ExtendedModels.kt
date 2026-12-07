package com.concept.music.data.model

import androidx.compose.runtime.Immutable

/**
 * 历史每日推荐日期批次条目
 */
@Immutable
data class DailyHistoryEntry(
    val historyName: String,
    val dateLabel: String,
    val displayTitle: String = dateLabel,
    val compactDate: String = dateLabel.replace("-", "")
)

/**
 * 统一评论池目标类型（复用现有楼中楼评论页支持单曲 / 歌单 / 专辑）
 */
enum class CommentTargetType(val label: String) {
    SONG("歌曲"),
    PLAYLIST("歌单"),
    ALBUM("专辑")
}

/**
 * 酷狗个人音乐云盘单曲条目
 */
@Immutable
data class CloudSongItem(
    val kvId: Long,
    val hash: String,
    val name: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val albumId: String = "",
    val fileSize: Long = 0L,
    val durationMs: Long = 0L,
    val bitrate: Int = 0,
    val extName: String = "",
    val albumAudioId: Long = 0L,
    val audioId: Long = 0L,
    val coverUrl: String = "",
    val addTime: String = "",
    val addTimestampSec: Long = 0L,
    val resolvedQuality: AudioQuality? = null
) {
    val effectiveQuality: AudioQuality
        get() = resolvedQuality ?: when {
            (extName.equals("flac", ignoreCase = true) || bitrate >= 700) && bitrate >= 1450 -> AudioQuality.HI_RES
            extName.equals("flac", ignoreCase = true) || extName.equals("ape", ignoreCase = true) ||
                extName.equals("wav", ignoreCase = true) || bitrate >= 700 -> AudioQuality.LOSSLESS
            bitrate >= 256 -> AudioQuality.HIGH
            else -> AudioQuality.STANDARD
        }

    val qualityBadgeLabel: String
        get() = when (effectiveQuality) {
            AudioQuality.HI_RES -> "Hi-Res"
            AudioQuality.LOSSLESS -> "SQ"
            AudioQuality.HIGH -> "HQ"
            AudioQuality.STANDARD -> "标准"
        }

    val formattedSize: String
        get() {
            if (fileSize <= 0L) return ""
            val mb = fileSize.toDouble() / (1024.0 * 1024.0)
            return if (mb >= 1.0) String.format(java.util.Locale.US, "%.1f MB", mb)
            else String.format(java.util.Locale.US, "%.0f KB", fileSize.toDouble() / 1024.0)
        }

    /**
     * 规范化的格式与码率展示文案（杜绝将酷狗内部品质枚举码 1..10 误展示为 4kbps / 3kbps）
     */
    val formattedCodecAndBitrate: String
        get() {
            val fmt = extName.trim().uppercase(java.util.Locale.ROOT)
            val validKbps = bitrate.takeIf { it >= 32 } ?: 0
            return when {
                fmt.isNotBlank() && validKbps > 0 -> "$fmt ${validKbps}kbps"
                fmt.isNotBlank() -> fmt
                validKbps > 0 -> "${validKbps}kbps"
                else -> ""
            }
        }

    fun toSong(): Song {
        val eq = effectiveQuality
        val isHiRes = eq == AudioQuality.HI_RES
        val isFlac = isHiRes || eq == AudioQuality.LOSSLESS
        val qualityStr = when (eq) {
            AudioQuality.HI_RES -> "high"
            AudioQuality.LOSSLESS -> "flac"
            AudioQuality.HIGH -> "320"
            AudioQuality.STANDARD -> "128"
        }
        return Song(
            id = "cloud_${kvId}_${hash.take(8).lowercase()}",
            hash = hash,
            hash128 = hash,
            hash320 = if (eq.ordinal >= AudioQuality.HIGH.ordinal) hash else "",
            hashFlac = if (isFlac) hash else "",
            hashHiRes = if (isHiRes) hash else "",
            title = title.ifBlank { name },
            artist = artist.ifBlank { "云盘曲目" },
            album = album.ifBlank { "我的音乐云盘" },
            albumId = albumId,
            coverUrl = coverUrl,
            durationMs = durationMs,
            isLossless = isFlac,
            isHiRes = isHiRes,
            albumAudioId = albumAudioId,
            audioId = audioId,
            mixSongId = albumAudioId.takeIf { it > 0L }?.toString()
                ?: audioId.takeIf { it > 0L }?.toString().orEmpty(),
            quality = qualityStr,
            availableQualities = listOf(eq),
            actualPlayQuality = eq,
            bitrateKbps = bitrate,
            fileSizeByte = fileSize,
            cloudKvId = kvId,
            cloudExtName = extName
        )
    }

    @Suppress("USELESS_CAST", "USELESS_ELVIS", "SENSELESS_COMPARISON")
    fun sanitizeFromJson(): CloudSongItem = CloudSongItem(
        kvId = kvId,
        hash = ((hash as Any?) as? String) ?: "",
        name = ((name as Any?) as? String) ?: "",
        title = ((title as Any?) as? String) ?: "",
        artist = ((artist as Any?) as? String) ?: "",
        album = ((album as Any?) as? String) ?: "",
        albumId = ((albumId as Any?) as? String) ?: "",
        fileSize = fileSize,
        durationMs = durationMs,
        bitrate = bitrate,
        extName = ((extName as Any?) as? String) ?: "",
        albumAudioId = albumAudioId,
        audioId = audioId,
        coverUrl = ((coverUrl as Any?) as? String) ?: "",
        addTime = ((addTime as Any?) as? String) ?: "",
        addTimestampSec = addTimestampSec,
        resolvedQuality = (resolvedQuality as Any?) as? AudioQuality
    )
}

/**
 * 云盘曲目多维排序选项
 */
enum class CloudDiskSortOption(
    val key: String,
    val label: String,
    val shortHint: String
) {
    LATEST("latest", "最新上传", "按上传时间从新到旧"),
    FILE_SIZE("file_size", "文件大小", "按文件体积从大到小"),
    TITLE("title", "歌名", "按歌曲名称 A-Z"),
    ARTIST("artist", "歌手", "按歌手名称 A-Z")
}

/**
 * 云盘曲目纯函数查询、筛选、排序与体积统计引擎（零 Android 依赖，供 UI 与单测共用）
 */
object CloudDiskQueryEngine {
    private val CHINA_COLLATOR_TL: ThreadLocal<java.text.Collator> = ThreadLocal.withInitial {
        java.text.Collator.getInstance(java.util.Locale.CHINA).apply {
            strength = java.text.Collator.PRIMARY
        }
    }

    fun filterAndSort(
        items: List<CloudSongItem>,
        searchQuery: String = "",
        sortOption: CloudDiskSortOption = CloudDiskSortOption.LATEST
    ): List<CloudSongItem> {
        val kw = searchQuery.trim()
        val filtered = if (kw.isEmpty()) {
            items
        } else {
            items.filter { item ->
                item.title.contains(kw, ignoreCase = true) ||
                    item.artist.contains(kw, ignoreCase = true) ||
                    item.album.contains(kw, ignoreCase = true) ||
                    item.extName.contains(kw, ignoreCase = true) ||
                    item.name.contains(kw, ignoreCase = true)
            }
        }
        val n = filtered.size
        if (n <= 1 || sortOption == CloudDiskSortOption.LATEST) return filtered
        val collator = CHINA_COLLATOR_TL.get()!!
        return when (sortOption) {
            CloudDiskSortOption.LATEST -> filtered
            CloudDiskSortOption.FILE_SIZE -> {
                val titleKeys = arrayOfNulls<java.text.CollationKey>(n)
                val order = Array(n) { it }
                order.sortWith { ia, ib ->
                    val cmp = filtered[ib].fileSize.compareTo(filtered[ia].fileSize)
                    if (cmp != 0) cmp else {
                        val ka = titleKeys[ia] ?: collator.getCollationKey(filtered[ia].title).also { titleKeys[ia] = it }
                        val kb = titleKeys[ib] ?: collator.getCollationKey(filtered[ib].title).also { titleKeys[ib] = it }
                        ka.compareTo(kb)
                    }
                }
                List(n) { filtered[order[it]] }
            }
            CloudDiskSortOption.TITLE -> {
                val titleKeys = Array(n) { collator.getCollationKey(filtered[it].title) }
                val order = Array(n) { it }
                order.sortWith { ia, ib ->
                    val cmp = titleKeys[ia].compareTo(titleKeys[ib])
                    if (cmp != 0) cmp else filtered[ib].addTimestampSec.compareTo(filtered[ia].addTimestampSec)
                }
                List(n) { filtered[order[it]] }
            }
            CloudDiskSortOption.ARTIST -> {
                val artistKeys = Array(n) { collator.getCollationKey(filtered[it].artist) }
                val titleKeys = Array(n) { collator.getCollationKey(filtered[it].title) }
                val order = Array(n) { it }
                order.sortWith { ia, ib ->
                    val cmp = artistKeys[ia].compareTo(artistKeys[ib])
                    if (cmp != 0) cmp else titleKeys[ia].compareTo(titleKeys[ib])
                }
                List(n) { filtered[order[it]] }
            }
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 MB"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format(java.util.Locale.US, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(java.util.Locale.US, "%.1f MB", bytes / mb)
            else -> String.format(java.util.Locale.US, "%.0f KB", (bytes / kb).coerceAtLeast(1.0))
        }
    }
}

/**
 * 云盘曲库上传前匹配信息（对齐 MakcRe/KuGouMusicApi user_cloud_match.js）
 */
@Immutable
data class CloudTrackMatchInfo(
    val albumAudioId: Long = 0L,
    val audioId: Long = 0L,
    val hashStd: String = "",
    val authorName: String = "",
    val audioName: String = "",
    val albumName: String = "",
    val coverUrl: String = ""
)

/**
 * 本地音频上传至酷狗个人云盘的任务阶段
 */
enum class CloudUploadStage(val label: String) {
    QUEUED("等待上传"),
    HASHING("计算指纹..."),
    MATCHING("匹配曲库..."),
    AUTHORIZING("获取云盘授权..."),
    UPLOADING("分片上传中"),
    COMMITTING("同步至云盘..."),
    COMPLETED("上传完成"),
    INSTANT_COMPLETED("极速秒传成功"),
    SKIPPED_DUPLICATE("云盘已存在"),
    FAILED("上传失败"),
    CANCELLED("已取消");

    val isActive: Boolean
        get() = this == QUEUED || this == HASHING || this == MATCHING ||
            this == AUTHORIZING || this == UPLOADING || this == COMMITTING

    val isSuccess: Boolean
        get() = this == COMPLETED || this == INSTANT_COMPLETED || this == SKIPPED_DUPLICATE
}

/**
 * 云盘本地上传单曲任务条目
 */
@Immutable
data class CloudUploadTaskItem(
    val taskId: String,
    val sourceUri: String,
    val fileName: String,
    val title: String,
    val artist: String,
    val extName: String,
    val fileSizeBytes: Long = 0L,
    val durationMs: Long = 0L,
    val bitrateKbps: Int = 0,
    val stage: CloudUploadStage = CloudUploadStage.QUEUED,
    val progress: Float = 0f,
    val uploadedBytes: Long = 0L,
    val uploadedParts: Int = 0,
    val totalParts: Int = 0,
    val isInstantUpload: Boolean = false,
    val matchedOfficialTrack: Boolean = false,
    val localCoverFilePath: String = "",
    val errorMessage: String? = null,
    val createdAtMs: Long = System.currentTimeMillis()
)

/**
 * 单首本地音频上传至酷狗个人云盘的协议层返回结果
 */
@Immutable
data class CloudUploadResult(
    val hash: String,
    val localMd5: String,
    val hashStd: String,
    val audioId: Long = 0L,
    val albumAudioId: Long = 0L,
    val kvId: Long = 0L,
    val fileSize: Long = 0L,
    val instantUpload: Boolean = false,
    val matchedOfficial: Boolean = false,
    val displayName: String = ""
)

/**
 * 云端批量删除分片执行结果
 */
@Immutable
data class CloudDeleteBatchResult(
    val deletedKvIds: Set<Long> = emptySet(),
    val failedKvIds: Set<Long> = emptySet(),
    val errorMessage: String? = null
) {
    val allSucceeded: Boolean
        get() = deletedKvIds.isNotEmpty() && failedKvIds.isEmpty()
}

/**
 * 酷狗个人音乐云盘概览与分页结果
 */
@Immutable
data class CloudDiskSummary(
    val songs: List<CloudSongItem> = emptyList(),
    val totalCount: Int = 0,
    val usedBytes: Long = 0L,
    val maxBytes: Long = 0L,
    val hasMore: Boolean = false
) {
    @Suppress("USELESS_CAST", "USELESS_ELVIS", "SENSELESS_COMPARISON")
    fun sanitizeFromJson(): CloudDiskSummary {
        val rawSongs = (songs as Any?) as? Iterable<*>
        return CloudDiskSummary(
            songs = rawSongs?.filterIsInstance<CloudSongItem>()?.map { it.sanitizeFromJson() } ?: emptyList(),
            totalCount = totalCount,
            usedBytes = usedBytes,
            maxBytes = maxBytes,
            hasMore = hasMore
        )
    }
}

/**
 * 个人听歌排行条目（周榜 / 月榜 / 累计总榜）
 */
@Immutable
data class ListenRankItem(
    val rank: Int,
    val song: Song,
    val playCount: Int = 0,
    val playedMs: Long = 0L,
    val lastPlayedAtMs: Long = 0L
)

/**
 * 最常听歌手排行条目（基于所选排行周期聚合歌手总播放次数与上榜曲数）
 */
@Immutable
data class ArtistListenRankItem(
    val rank: Int,
    val artistName: String,
    val artistId: String = "",
    val avatarUrl: String = "",
    val totalPlayCount: Int = 0,
    val trackCount: Int = 0,
    val topSongTitle: String = "",
    val songs: List<Song> = emptyList(),
    val totalPlayedMs: Long = 0L
)

/**
 * 用户听歌偏好配置（mode: 0默认平衡 / 1偏好熟悉 / 2更多尝鲜）
 */
@Immutable
data class UserListeningPreference(
    val mode: Int = 0,
    val gender: String = "",
    val age: String = "",
    val langRaw: String = "",
    val styleRaw: String = "",
    val songLangRaw: String = "",
    val inactiveSingerList: String = "",
    val rawJson: String = ""
) {
    val modeLabel: String
        get() = when (mode) {
            1 -> "偏好熟悉"
            2 -> "更多尝鲜"
            else -> "默认平衡"
        }
}

/**
 * 内容屏蔽/黑名单条目（label: "song" 或 "singer"）
 */
@Immutable
data class BlacklistEntry(
    val key: String,
    val name: String,
    val label: String,
    val mixSongId: String = "",
    val addedAtSec: Long = 0L
) {
    @Suppress("USELESS_CAST", "USELESS_ELVIS", "SENSELESS_COMPARISON")
    fun sanitizeFromJson(): BlacklistEntry = BlacklistEntry(
        key = ((key as Any?) as? String) ?: "",
        name = ((name as Any?) as? String) ?: "",
        label = ((label as Any?) as? String) ?: "",
        mixSongId = ((mixSongId as Any?) as? String) ?: "",
        addedAtSec = addedAtSec
    )
}

/**
 * 账号已登录设备信息
 */
@Immutable
data class LoginDeviceItem(
    val mid: String,
    val deviceName: String,
    val platform: String = "",
    val deviceType: String = "mobile",
    val appId: String = "",
    val clientVer: String = "",
    val loginTime: String = "",
    val loginTimestampSec: Long = 0L,
    val t: String = "",
    val isCurrentDevice: Boolean = false,
    val canKickOut: Boolean = true,
    val detectedViaStandardChannel: Boolean = false
)
