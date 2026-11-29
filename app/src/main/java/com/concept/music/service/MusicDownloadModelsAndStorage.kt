package com.concept.music.service

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.runtime.Immutable
import com.concept.music.data.kugou.NetworkClientProvider
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.Song
import com.concept.music.data.vip.VipManager
import com.concept.music.util.SecurityGuards
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale

enum class DownloadTaskStatus(val label: String) {
    QUEUED("排队中"),
    RESOLVING("解析音源..."),
    DOWNLOADING("下载音频..."),
    EMBEDDING("内嵌封面与歌词..."),
    COMPLETED("已完成"),
    SKIPPED_EXISTING("本地已存在"),
    FAILED("下载失败")
}

@Immutable
data class DownloadTaskItem(
    val taskId: String,
    val song: Song,
    val requestedQuality: AudioQuality,
    val actualQuality: AudioQuality = requestedQuality,
    val status: DownloadTaskStatus = DownloadTaskStatus.QUEUED,
    val progress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val fileName: String = "",
    val savedAudioPath: String = "",
    val savedLrcPath: String = "",
    val embeddedCover: Boolean = false,
    val embeddedLyric: Boolean = false,
    val embeddedMetadata: Boolean = false,
    val errorMessage: String? = null,
    val createdAtMs: Long = System.currentTimeMillis()
)

@Immutable
data class DownloadShortcutBadgeState(
    val activeCount: Int = 0,
    val overallProgress: Float = 0f,
    val completedInSessionCount: Int = 0,
    val failedInSessionCount: Int = 0,
    val hasUnseenSessionCompletion: Boolean = false
)

@Immutable
data class MusicDownloadConfig(
    val downloadDirectoryPath: String = MusicDownloadManager.DEFAULT_AUDIO_DOWNLOAD_PATH,
    val lyricDirectoryPath: String = MusicDownloadManager.DEFAULT_LYRIC_DOWNLOAD_PATH,
    val defaultDownloadQuality: AudioQuality = AudioQuality.HI_RES,
    val embedHdCover: Boolean = true,
    val embedLyrics: Boolean = true,
    val saveStandaloneLrcFile: Boolean = false,
    val includeTranslationInLyric: Boolean = true,
    val skipExistingFiles: Boolean = true
)


internal val ILLEGAL_DOWNLOAD_FILENAME_CHARS_REGEX = Regex("""[/\\:*?"<>|\u0000-\u001F]+""")
private val MEDIASTORE_SEGMENT_CLEAN_REGEX = Regex("""[:*?"<>|]""")

internal fun MusicDownloadManager.downloadAudioStreamToFileImpl(
    url: String,
    destFile: File,
    expectedSize: Long,
    allowEntryLoopbackForTest: Boolean = false,
    onProgress: (Long, Long) -> Unit
) {
    if (!SecurityGuards.isSafeExternalMediaUrl(url, allowLoopbackForTest = allowEntryLoopbackForTest)) {
        throw SecurityException("拒绝下载非公网或不安全的音频流地址")
    }
    SecurityGuards.executeSafeExternalMediaGet(
        baseClient = NetworkClientProvider.baseClient,
        initialUrl = url,
        headers = mapOf(
            "User-Agent" to "Android15-1070-11440-46-0-DiscoveryDRADProtocol-wifi",
            "Referer" to "https://www.kugou.com/"
        ),
        maxRedirects = 5,
        allowEntryLoopbackForTest = allowEntryLoopbackForTest
    ).use { resp ->
        if (!resp.isSuccessful) {
            throw IllegalStateException("音频下载响应异常 (HTTP ${resp.code})")
        }
        val body = resp.body ?: throw IllegalStateException("音频响应体为空")
        val contentLength = body.contentLength()
        if (contentLength > SecurityGuards.MAX_AUDIO_STREAM_BYTES) {
            throw IOException("音频响应大小异常 (${contentLength} bytes)，已阻断写入")
        }
        val total = contentLength.takeIf { it > 0L } ?: expectedSize
        var downloaded = 0L
        var lastNotifyBytes = 0L
        destFile.parentFile?.mkdirs()
        body.byteStream().use { input ->
            FileOutputStream(destFile).use { output ->
                val buffer = ByteArray(32 * 1024)
                var read: Int
                while (input.read(buffer).also { read = it } != -1) {
                    if (read == 0) continue
                    if (downloaded + read > SecurityGuards.MAX_AUDIO_STREAM_BYTES) {
                        throw IOException("音频流超出最大允许体积上限，已中止下载")
                    }
                    output.write(buffer, 0, read)
                    downloaded += read
                    if (downloaded - lastNotifyBytes >= 128 * 1024L || downloaded == total) {
                        lastNotifyBytes = downloaded
                        onProgress(downloaded, total)
                    }
                }
                output.flush()
            }
        }
    }
}

/**
 * 获取歌曲高清专辑封面图片字节（优先 1000x1000 原图，其次 480x480，若 Song 缺少 coverUrl 则通过 albumId 查询专辑详情，对齐 kgmusicbot get_album_cover）
 */
internal suspend fun MusicDownloadManager.fetchHighDefCoverBytesImpl(song: Song): ByteArray? = withContext(Dispatchers.IO) {
    var baseCoverUrl = song.coverUrl.trim()
    if (baseCoverUrl.isBlank() && song.albumId.isNotBlank() && song.albumId != "0") {
        baseCoverUrl = runCatching {
            VipManager.music.albumDetail(song.albumId)?.coverUrl.orEmpty()
        }.getOrDefault("")
    }
    val candidates = buildHighDefCoverUrlCandidates(baseCoverUrl)
    for (url in candidates) {
        if (!SecurityGuards.isSafeExternalMediaUrl(url)) continue
        val bytes = runCatching {
            SecurityGuards.executeSafeExternalMediaGet(
                baseClient = NetworkClientProvider.baseClient,
                initialUrl = url,
                headers = mapOf(
                    "User-Agent" to "Mozilla/5.0 (Linux; Android 14)",
                    "Referer" to "https://www.kugou.com/"
                ),
                maxRedirects = 4
            ).use { resp ->
                if (resp.isSuccessful) {
                    SecurityGuards.readBoundedBytes(resp.body, SecurityGuards.MAX_COVER_IMAGE_BYTES)
                        .takeIf { it.size > 512 && SecurityGuards.isSafeImagePayload(it) }
                } else null
            }
        }.getOrNull()
        if (bytes != null) return@withContext bytes
    }
    null
}

/**
 * 将临时文件导出到用户自定义的保存路径：
 * 1. 优先尝试直接通过 `java.io.File` 写入目标自定义目录并通知系统 `MediaScannerConnection` 扫描入库；
 * 2. 若在 Android 10+ 未授予全盘文件访问且直接写入受 Scoped Storage 限制，则自动映射 `RELATIVE_PATH` 通过 `MediaStore` 写入对应目录。
 */
internal fun MusicDownloadManager.exportFileToTargetDirectoryImpl(
    context: Context,
    sourceFile: File,
    targetDirPath: String,
    fileName: String,
    mimeType: String,
    isAudio: Boolean
): String {
    val defaultDir = if (isAudio) DEFAULT_AUDIO_DOWNLOAD_PATH else DEFAULT_LYRIC_DOWNLOAD_PATH
    val safeTargetDirPath = SecurityGuards.sanitizeSafeExportDirectoryPath(
        rawPath = targetDirPath,
        defaultPath = defaultDir,
        appDataDirPath = runCatching { context.applicationInfo?.dataDir }.getOrNull()
    )
    val targetDir = File(safeTargetDirPath)
    val targetFile = SecurityGuards.resolveSafeChildFile(targetDir, fileName)
    val safeLeafFileName = targetFile.name

    // 1. 尝试直接文件系统写入
    val directSuccess = runCatching {
        if (!targetDir.exists()) {
            targetDir.mkdirs()
        }
        sourceFile.copyTo(targetFile, overwrite = true)
        targetFile.exists() && targetFile.length() > 0L
    }.getOrDefault(false)

    if (directSuccess) {
        runCatching {
            MediaScannerConnection.scanFile(
                context,
                arrayOf(targetFile.absolutePath),
                arrayOf(mimeType),
                null
            )
        }
        return targetFile.absolutePath
    }

    // 2. Android 10+ (API 29+) MediaStore 兜底写入（将自定义路径映射为公共目录相对路径）
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val relativePath = resolveMediaStoreRelativePath(safeTargetDirPath, isAudio = isAudio)
        val musicRoot = Environment.DIRECTORY_MUSIC ?: "Music"
        val resolver = context.contentResolver
        val collection = if (isAudio && relativePath.startsWith(musicRoot)) {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Downloads.EXTERNAL_CONTENT_URI
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, safeLeafFileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values)
        if (uri != null) {
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    sourceFile.inputStream().use { input ->
                        input.copyTo(out)
                    }
                } ?: error("无法打开 MediaStore 输出流")
                resolver.update(
                    uri,
                    ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                    null,
                    null
                )
                return "/storage/emulated/0/$relativePath/$safeLeafFileName".replace("//", "/")
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        }
    }

    // 3. 最终兜底：应用专属外部 Music 目录（免任何权限 100% 可写）
    val musicRoot = Environment.DIRECTORY_MUSIC ?: "Music"
    val appExternalDir = File(context.getExternalFilesDir(musicRoot), "BreezeMusic").apply { mkdirs() }
    val fallbackFile = SecurityGuards.resolveSafeChildFile(appExternalDir, safeLeafFileName)
    sourceFile.copyTo(fallbackFile, overwrite = true)
    return fallbackFile.absolutePath
}

/**
 * 独立保存 `.lrc` 歌词文件到用户自定义的歌词保存路径
 */
internal fun MusicDownloadManager.saveStandaloneLrcFileImpl(
    context: Context,
    lyricDirPath: String,
    safeBaseName: String,
    lrcText: String
): String {
    if (lrcText.isBlank()) return ""
    val sanitizedBase = safeBaseName
        .replace('/', '_')
        .replace('\\', '_')
        .replace('\u0000', '_')
        .replace("..", "_")
        .trim()
        .ifBlank { "BreezeMusic_${System.currentTimeMillis()}" }
    val lrcFileName = "$sanitizedBase.lrc"
    val tempDir = File(context.cacheDir, "music_downloads_staging").apply { mkdirs() }
    val tempLrc = SecurityGuards.resolveSafeChildFile(tempDir, "tmp_$lrcFileName")
    return try {
        tempLrc.writeText(lrcText, Charsets.UTF_8)
        exportFileToTargetDirectory(
            context = context,
            sourceFile = tempLrc,
            targetDirPath = lyricDirPath,
            fileName = lrcFileName,
            mimeType = "application/octet-stream",
            isAudio = false
        )
    } catch (_: Exception) {
        ""
    } finally {
        runCatching { tempLrc.delete() }
    }
}

internal fun MusicDownloadManager.resolveMediaStoreRelativePathImpl(rawPath: String, isAudio: Boolean): String {
    val musicRoot = Environment.DIRECTORY_MUSIC ?: "Music"
    val downloadsRoot = Environment.DIRECTORY_DOWNLOADS ?: "Download"
    val documentsRoot = Environment.DIRECTORY_DOCUMENTS ?: "Documents"
    val podcastsRoot = Environment.DIRECTORY_PODCASTS ?: "Podcasts"
    val defaultRelative = if (isAudio) "$musicRoot/BreezeMusic" else "$downloadsRoot/BreezeMusic/Lyrics"

    if (rawPath.any { it == '\u0000' || it.code < 0x20 }) {
        return defaultRelative
    }

    val normalized = rawPath.trim()
        .replace('\\', '/')
        .removePrefix("/storage/emulated/0/")
        .removePrefix("/sdcard/")
        .trim('/')

    if (normalized.isBlank()) {
        return defaultRelative
    }

    val rawSegments = normalized.split('/').filter { it.isNotEmpty() }
    // 遵循 OWASP MediaStore 防穿越规范：一旦包含 "." / ".." 穿越段或指向系统/应用沙盒目录，立即拒绝并回退默认安全相对路径
    if (rawSegments.isEmpty() || rawSegments.any { it == "." || it == ".." }) {
        return defaultRelative
    }
    val firstSegmentLower = rawSegments.first().lowercase(Locale.ROOT)
    if (firstSegmentLower in setOf("android", "data", "proc", "sys", "dev", "system", "etc", "apex", "vendor")) {
        return defaultRelative
    }

    val safeSegments = rawSegments.map { seg ->
        seg.replace(MEDIASTORE_SEGMENT_CLEAN_REGEX, "_").trim().ifBlank { "BreezeMusic" }
    }
    val cleaned = safeSegments.joinToString("/")

    val allowedRoots = listOf(musicRoot, downloadsRoot, documentsRoot, podcastsRoot)
    if (allowedRoots.any { root ->
            cleaned.equals(root, ignoreCase = true) || cleaned.startsWith("$root/", ignoreCase = true)
        }
    ) {
        return cleaned
    }
    return if (isAudio) {
        "$musicRoot/$cleaned"
    } else {
        "$downloadsRoot/$cleaned"
    }
}
