package com.concept.music.service

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.widget.Toast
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
import java.io.File
import java.util.Locale

/**
 * 酷狗概念版多音质音乐下载与元数据/高清封面/歌词内嵌管理器
 * 参考实现：lisalee23042605/kgmusicbot & MakcRe/KuGouMusicApi
 *
 * 核心特性：
 * 1. 多音质自动解析与平滑降级：支持 Hi-Res (res_hash) -> SQ 无损 FLAC (sq_hash) -> 高品 320K (hq_hash) -> 标准 128K；
 * 2. 歌曲详细信息自动内嵌：标题、歌手、专辑名、发行日期、音质与 Hash 备注写入 ID3v2.3 / FLAC Vorbis Comment；
 * 3. 高清封面默认内嵌：优先升级酷狗封面 URL 为 1000x1000 高清大图（或通过 album_id 查询专辑封面），内嵌至 APIC / FLAC Picture；
 * 4. 歌词默认内嵌 + 可选独立保存 `.lrc` 文件：自动获取 LRC/KRC 双语时间轴歌词，默认内嵌至 USLT / LYRICS + UNSYNCEDLYRICS，
 *    当开启「同时独立保存 .lrc 歌词文件」时，自动写入用户自定义的歌词保存路径；
 * 5. 自定义下载保存路径与歌词保存路径：支持预设目录、手动输入路径与系统文件夹选择器 (SAF Tree Uri 转换)，兼容 Android Scoped Storage 与 MediaStore。
 */
object MusicDownloadManager {
    private const val PREFS_NAME = "concept_download_prefs"
    private const val KEY_AUDIO_DIR = "download_audio_dir"
    private const val KEY_LYRIC_DIR = "download_lyric_dir"
    private const val KEY_DEFAULT_QUALITY = "download_default_quality"
    private const val KEY_EMBED_HD_COVER = "download_embed_hd_cover"
    private const val KEY_EMBED_LYRICS = "download_embed_lyrics"
    private const val KEY_SAVE_STANDALONE_LRC = "download_save_standalone_lrc"
    private const val KEY_INCLUDE_TRANSLATION_LRC = "download_include_translation_lrc"
    private const val KEY_SKIP_EXISTING = "download_skip_existing"
    private const val KEY_HISTORY_JSON = "download_tasks_history_json"

    const val DEFAULT_AUDIO_DOWNLOAD_PATH = "/storage/emulated/0/Music/BreezeMusic"
    const val DEFAULT_LYRIC_DOWNLOAD_PATH = "/storage/emulated/0/Music/BreezeMusic/Lyrics"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // 有界并发信号量：限制同时最多 2 路音频流下载与标签内嵌，避免批量下载数十首时触发接口限流或内存抖动
    private val downloadSemaphore = Semaphore(permits = 2)
    private val initLock = Any()
    @Volatile
    private var isInitialized: Boolean = false
    @Volatile
    private var configMutatedBeforeInit: Boolean = false
    private var prefs: SharedPreferences? = null
    private var appContext: Context? = null

    private val _config = MutableStateFlow(MusicDownloadConfig())
    val config = _config.asStateFlow()

    private val _tasks = MutableStateFlow<List<DownloadTaskItem>>(emptyList())
    val tasks = _tasks.asStateFlow()

    private val _shortcutBadgeState = MutableStateFlow(DownloadShortcutBadgeState())
    val shortcutBadgeState = _shortcutBadgeState.asStateFlow()

    private val sessionTrackedTaskIds = java.util.Collections.synchronizedSet(LinkedHashSet<String>())

    /**
     * Gson 在反序列化旧版混淆/残缺 JSON 时会通过 Unsafe 绕过 Kotlin 构造器写入 null 到非空字段；
     * 经由泛型擦除包装读取，避免触发 Kotlin Intrinsics.checkNotNull 导致 NPE。
     */
    private fun <T> asRuntimeNullable(value: T): T? = value

    internal fun isActiveStatus(status: DownloadTaskStatus?): Boolean =
        status == DownloadTaskStatus.QUEUED ||
            status == DownloadTaskStatus.RESOLVING ||
            status == DownloadTaskStatus.DOWNLOADING ||
            status == DownloadTaskStatus.EMBEDDING

    internal fun sanitizeRestoredTaskItem(
        raw: DownloadTaskItem?,
        normalizeStaleActiveToFailed: Boolean = true
    ): Pair<DownloadTaskItem?, Boolean> {
        if (raw == null) return null to true
        val safeTaskId = asRuntimeNullable(raw.taskId)?.trim()
        val safeSong = asRuntimeNullable(raw.song)
        val safeStatus = asRuntimeNullable(raw.status)
        val safeRequestedQuality = asRuntimeNullable(raw.requestedQuality)
        if (safeTaskId.isNullOrBlank() || safeSong == null || safeStatus == null || safeRequestedQuality == null) {
            return null to true
        }
        val safeTitle = asRuntimeNullable(safeSong.title)
        val safeArtist = asRuntimeNullable(safeSong.artist)
        val safeId = asRuntimeNullable(safeSong.id)
        val safeHash = asRuntimeNullable(safeSong.hash)
        if (safeTitle == null || safeArtist == null || safeId == null || safeHash == null) {
            return null to true
        }

        val rawActualQuality = asRuntimeNullable(raw.actualQuality)
        val safeActualQuality = rawActualQuality ?: safeRequestedQuality
        val rawFileName = asRuntimeNullable(raw.fileName)
        val rawSavedAudioPath = asRuntimeNullable(raw.savedAudioPath)
        val rawSavedLrcPath = asRuntimeNullable(raw.savedLrcPath)

        var modified = rawActualQuality == null ||
            rawFileName == null ||
            rawSavedAudioPath == null ||
            rawSavedLrcPath == null

        // 上次应用进程退出时遗留的进行中任务不会自动续传，仅在冷启动磁盘恢复阶段归一化为失败态
        val normalizedStatus = if (normalizeStaleActiveToFailed && isActiveStatus(safeStatus)) {
            modified = true
            DownloadTaskStatus.FAILED
        } else {
            safeStatus
        }
        val normalizedError = if (normalizedStatus == DownloadTaskStatus.FAILED && raw.errorMessage.isNullOrBlank()) {
            modified = true
            "上次下载因应用退出中断，请重试"
        } else {
            raw.errorMessage
        }
        val safeProgress = if (raw.progress.isFinite()) raw.progress.coerceIn(0f, 1f) else {
            modified = true
            0f
        }
        val normalized = DownloadTaskItem(
            taskId = safeTaskId,
            song = safeSong,
            requestedQuality = safeRequestedQuality,
            actualQuality = safeActualQuality,
            status = normalizedStatus,
            progress = safeProgress,
            downloadedBytes = raw.downloadedBytes.coerceAtLeast(0L),
            totalBytes = raw.totalBytes.coerceAtLeast(0L),
            fileName = rawFileName.orEmpty(),
            savedAudioPath = rawSavedAudioPath.orEmpty(),
            savedLrcPath = rawSavedLrcPath.orEmpty(),
            embeddedCover = raw.embeddedCover,
            embeddedLyric = raw.embeddedLyric,
            embeddedMetadata = raw.embeddedMetadata,
            errorMessage = normalizedError,
            createdAtMs = raw.createdAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        )
        return normalized to modified
    }

    internal fun parseAndSanitizeTaskHistoryJson(historyJson: String?): Pair<List<DownloadTaskItem>, Boolean> {
        if (historyJson.isNullOrBlank()) return emptyList<DownloadTaskItem>() to false
        return runCatching {
            val type = object : TypeToken<List<DownloadTaskItem?>>() {}.type
            val restored: List<DownloadTaskItem?>? = com.concept.music.data.kugou.KugouSigner.gson.fromJson(historyJson, type)
            if (restored == null) {
                emptyList<DownloadTaskItem>() to true
            } else {
                var needsRepair = false
                val cleaned = ArrayList<DownloadTaskItem>(restored.size.coerceAtMost(100))
                val seenIds = HashSet<String>()
                for (entry in restored) {
                    val (safeItem, itemModified) = sanitizeRestoredTaskItem(entry)
                    if (itemModified) needsRepair = true
                    if (safeItem != null && seenIds.add(safeItem.taskId)) {
                        cleaned.add(safeItem)
                        if (cleaned.size >= 100) break
                    } else {
                        needsRepair = true
                    }
                }
                cleaned to needsRepair
            }
        }.getOrElse {
            emptyList<DownloadTaskItem>() to true
        }
    }

    private fun refreshShortcutBadgeState(triggerUnseenOnIdle: Boolean = false) {
        val allTasks = _tasks.value.filter {
            asRuntimeNullable(it.status) != null && asRuntimeNullable(it.taskId) != null
        }
        val activeTasks = allTasks.filter { isActiveStatus(asRuntimeNullable(it.status)) }
        val activeCount = activeTasks.size
        val avgProgress = if (activeTasks.isNotEmpty()) {
            activeTasks.map { it.progress.takeIf { p -> p.isFinite() }?.coerceIn(0f, 1f) ?: 0f }
                .average()
                .toFloat()
                .coerceIn(0f, 1f)
        } else {
            0f
        }
        val trackedSnapshot = synchronized(sessionTrackedTaskIds) { sessionTrackedTaskIds.toSet() }
        val sessionTasks = if (trackedSnapshot.isEmpty()) emptyList() else allTasks.filter { it.taskId in trackedSnapshot }
        val completedCnt = sessionTasks.count {
            val st = asRuntimeNullable(it.status)
            st == DownloadTaskStatus.COMPLETED || st == DownloadTaskStatus.SKIPPED_EXISTING
        }
        val failedCnt = sessionTasks.count { asRuntimeNullable(it.status) == DownloadTaskStatus.FAILED }
        val prevUnseen = _shortcutBadgeState.value.hasUnseenSessionCompletion
        val nextUnseen = when {
            activeCount > 0 -> false
            trackedSnapshot.isEmpty() -> false
            triggerUnseenOnIdle && (completedCnt > 0 || failedCnt > 0) -> true
            else -> prevUnseen && (completedCnt > 0 || failedCnt > 0)
        }
        _shortcutBadgeState.value = DownloadShortcutBadgeState(
            activeCount = activeCount,
            overallProgress = avgProgress,
            completedInSessionCount = completedCnt,
            failedInSessionCount = failedCnt,
            hasUnseenSessionCompletion = nextUnseen
        )
    }

    fun markDownloadQueueViewed() {
        val activeIds = _tasks.value
            .filter { isActiveStatus(asRuntimeNullable(it.status)) }
            .mapNotNull { asRuntimeNullable(it.taskId) }
            .toHashSet()
        synchronized(sessionTrackedTaskIds) {
            sessionTrackedTaskIds.retainAll(activeIds)
        }
        refreshShortcutBadgeState(triggerUnseenOnIdle = false)
    }

    private val KUGOU_THUMB_SIZE_REGEX = Regex("""/(100|120|150|200|240|300|400|480)/""")

    fun init(context: Context) {
        val ctx = context.applicationContext
        if (isInitialized && prefs != null) return
        synchronized(initLock) {
            if (isInitialized && prefs != null) return
            appContext = ctx
            val p = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = p

            val defaultAudioPath = resolveDefaultPublicMusicDir("BreezeMusic")
            val defaultLyricPath = resolveDefaultPublicMusicDir("BreezeMusic/Lyrics")
            val appDataDir = runCatching { ctx.dataDir?.absolutePath }.getOrNull()

            if (configMutatedBeforeInit) {
                val memCfg = _config.value
                p.edit()
                    .putString(KEY_AUDIO_DIR, memCfg.downloadDirectoryPath)
                    .putString(KEY_LYRIC_DIR, memCfg.lyricDirectoryPath)
                    .putString(KEY_DEFAULT_QUALITY, memCfg.defaultDownloadQuality.name)
                    .putBoolean(KEY_EMBED_HD_COVER, memCfg.embedHdCover)
                    .putBoolean(KEY_EMBED_LYRICS, memCfg.embedLyrics)
                    .putBoolean(KEY_SAVE_STANDALONE_LRC, memCfg.saveStandaloneLrcFile)
                    .putBoolean(KEY_INCLUDE_TRANSLATION_LRC, memCfg.includeTranslationInLyric)
                    .putBoolean(KEY_SKIP_EXISTING, memCfg.skipExistingFiles)
                    .apply()
            } else {
                val savedAudioDir = SecurityGuards.sanitizeSafeExportDirectoryPath(
                    rawPath = p.getString(KEY_AUDIO_DIR, defaultAudioPath),
                    defaultPath = defaultAudioPath,
                    appDataDirPath = appDataDir
                )
                val savedLyricDir = SecurityGuards.sanitizeSafeExportDirectoryPath(
                    rawPath = p.getString(KEY_LYRIC_DIR, defaultLyricPath),
                    defaultPath = defaultLyricPath,
                    appDataDirPath = appDataDir
                )
                val savedQuality = runCatching {
                    AudioQuality.valueOf(p.getString(KEY_DEFAULT_QUALITY, AudioQuality.HI_RES.name) ?: AudioQuality.HI_RES.name)
                }.getOrDefault(AudioQuality.HI_RES)
                val savedEmbedCover = p.getBoolean(KEY_EMBED_HD_COVER, true)
                val savedEmbedLyrics = p.getBoolean(KEY_EMBED_LYRICS, true)
                val savedStandaloneLrc = p.getBoolean(KEY_SAVE_STANDALONE_LRC, false)
                val savedIncludeTrans = p.getBoolean(KEY_INCLUDE_TRANSLATION_LRC, true)
                val savedSkipExisting = p.getBoolean(KEY_SKIP_EXISTING, true)

                _config.value = MusicDownloadConfig(
                    downloadDirectoryPath = savedAudioDir,
                    lyricDirectoryPath = savedLyricDir,
                    defaultDownloadQuality = savedQuality,
                    embedHdCover = savedEmbedCover,
                    embedLyrics = savedEmbedLyrics,
                    saveStandaloneLrcFile = savedStandaloneLrc,
                    includeTranslationInLyric = savedIncludeTrans,
                    skipExistingFiles = savedSkipExisting
                )
            }

            val historyJson = p.getString(KEY_HISTORY_JSON, null)
            val (restoredTasks, needsRepair) = parseAndSanitizeTaskHistoryJson(historyJson)
            val inMemoryTasks = _tasks.value
            val mergedTasks = if (inMemoryTasks.isEmpty()) {
                restoredTasks.take(100)
            } else {
                val seenIds = inMemoryTasks.mapNotNull { asRuntimeNullable(it.taskId) }.toHashSet()
                (inMemoryTasks + restoredTasks.filter { it.taskId !in seenIds }).take(100)
            }
            _tasks.value = mergedTasks
            isInitialized = true
            if (needsRepair || inMemoryTasks.isNotEmpty()) {
                persistTasksHistory()
            }
            refreshShortcutBadgeState(triggerUnseenOnIdle = false)
        }
    }

    fun resetForTest() {
        synchronized(initLock) {
            isInitialized = false
            configMutatedBeforeInit = false
            prefs = null
            appContext = null
        }
        _config.value = MusicDownloadConfig()
        _tasks.value = emptyList()
        synchronized(sessionTrackedTaskIds) { sessionTrackedTaskIds.clear() }
        _shortcutBadgeState.value = DownloadShortcutBadgeState()
    }

    internal fun applyTasksForTest(
        tasks: List<DownloadTaskItem>,
        trackedIds: Set<String> = emptySet(),
        triggerUnseenOnIdle: Boolean = false
    ) {
        _tasks.value = tasks
        synchronized(sessionTrackedTaskIds) {
            sessionTrackedTaskIds.clear()
            sessionTrackedTaskIds.addAll(trackedIds)
        }
        refreshShortcutBadgeState(triggerUnseenOnIdle = triggerUnseenOnIdle)
    }

    private fun resolveDefaultPublicMusicDir(subFolder: String): String {
        return runCatching {
            val pubMusic = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
            if (pubMusic != null && pubMusic.absolutePath.isNotBlank()) {
                File(pubMusic, subFolder).absolutePath
            } else {
                "/storage/emulated/0/Music/$subFolder"
            }
        }.getOrDefault("/storage/emulated/0/Music/$subFolder")
    }

    /**
     * 将系统文件夹选择器 (`ActivityResultContracts.OpenDocumentTree`) 返回的 `content://` Tree Uri
     * 解析为可读写的手机存储文件夹路径（如 `/storage/emulated/0/Music/MySongs`），并过滤路径穿越与系统目录
     */
    fun resolveTreeUriToFilePath(context: Context, treeUri: Uri): String? {
        return runCatching {
            val docId = DocumentsContract.getTreeDocumentId(treeUri)
            val split = docId.split(":")
            if (split.isNotEmpty()) {
                val type = split[0].trim()
                if (!type.matches(Regex("^[a-zA-Z0-9_-]{1,32}$"))) return@runCatching null
                val relativePath = if (split.size > 1) split[1].trimStart('/') else ""
                val baseRoot = if (type.equals("primary", ignoreCase = true)) {
                    runCatching { Environment.getExternalStorageDirectory().absolutePath }
                        .getOrNull()
                        ?.takeIf { it.isNotBlank() }
                        ?: "/storage/emulated/0"
                } else {
                    "/storage/$type"
                }
                val rawResolved = if (relativePath.isBlank()) baseRoot else "$baseRoot/$relativePath"
                val sanitized = SecurityGuards.sanitizeSafeExportDirectoryPath(
                    rawPath = rawResolved,
                    defaultPath = "",
                    appDataDirPath = runCatching { context.dataDir?.absolutePath }.getOrNull()
                )
                sanitized.takeIf { it.isNotBlank() }
            } else null
        }.getOrNull()
    }

    fun setDownloadDirectoryPath(path: String) {
        val cleaned = SecurityGuards.sanitizeSafeExportDirectoryPath(
            rawPath = path,
            defaultPath = DEFAULT_AUDIO_DOWNLOAD_PATH,
            appDataDirPath = runCatching { appContext?.dataDir?.absolutePath }.getOrNull()
        )
        if (!isInitialized) configMutatedBeforeInit = true
        _config.update { it.copy(downloadDirectoryPath = cleaned) }
        prefs?.edit()?.putString(KEY_AUDIO_DIR, cleaned)?.apply()
    }

    fun setLyricDirectoryPath(path: String) {
        val cleaned = SecurityGuards.sanitizeSafeExportDirectoryPath(
            rawPath = path,
            defaultPath = DEFAULT_LYRIC_DOWNLOAD_PATH,
            appDataDirPath = runCatching { appContext?.dataDir?.absolutePath }.getOrNull()
        )
        if (!isInitialized) configMutatedBeforeInit = true
        _config.update { it.copy(lyricDirectoryPath = cleaned) }
        prefs?.edit()?.putString(KEY_LYRIC_DIR, cleaned)?.apply()
    }

    fun resetDirectoriesToDefault() {
        val defaultAudio = resolveDefaultPublicMusicDir("BreezeMusic")
        val defaultLyric = resolveDefaultPublicMusicDir("BreezeMusic/Lyrics")
        if (!isInitialized) configMutatedBeforeInit = true
        _config.update {
            it.copy(
                downloadDirectoryPath = defaultAudio,
                lyricDirectoryPath = defaultLyric
            )
        }
        prefs?.edit()
            ?.putString(KEY_AUDIO_DIR, defaultAudio)
            ?.putString(KEY_LYRIC_DIR, defaultLyric)
            ?.apply()
    }

    fun setDefaultDownloadQuality(quality: AudioQuality) {
        if (!isInitialized) configMutatedBeforeInit = true
        _config.update { it.copy(defaultDownloadQuality = quality) }
        prefs?.edit()?.putString(KEY_DEFAULT_QUALITY, quality.name)?.apply()
    }

    fun setEmbedHdCover(enabled: Boolean) {
        if (!isInitialized) configMutatedBeforeInit = true
        _config.update { it.copy(embedHdCover = enabled) }
        prefs?.edit()?.putBoolean(KEY_EMBED_HD_COVER, enabled)?.apply()
    }

    fun setEmbedLyrics(enabled: Boolean) {
        if (!isInitialized) configMutatedBeforeInit = true
        _config.update { it.copy(embedLyrics = enabled) }
        prefs?.edit()?.putBoolean(KEY_EMBED_LYRICS, enabled)?.apply()
    }

    fun setSaveStandaloneLrcFile(enabled: Boolean) {
        if (!isInitialized) configMutatedBeforeInit = true
        _config.update { it.copy(saveStandaloneLrcFile = enabled) }
        prefs?.edit()?.putBoolean(KEY_SAVE_STANDALONE_LRC, enabled)?.apply()
    }

    fun setIncludeTranslationInLyric(enabled: Boolean) {
        if (!isInitialized) configMutatedBeforeInit = true
        _config.update { it.copy(includeTranslationInLyric = enabled) }
        prefs?.edit()?.putBoolean(KEY_INCLUDE_TRANSLATION_LRC, enabled)?.apply()
    }

    fun setSkipExistingFiles(enabled: Boolean) {
        if (!isInitialized) configMutatedBeforeInit = true
        _config.update { it.copy(skipExistingFiles = enabled) }
        prefs?.edit()?.putBoolean(KEY_SKIP_EXISTING, enabled)?.apply()
    }

    fun clearCompletedTasks() {
        _tasks.update { list ->
            list.filter { isActiveStatus(asRuntimeNullable(it.status)) }
        }
        persistTasksHistory()
        refreshShortcutBadgeState(triggerUnseenOnIdle = false)
    }

    private fun persistTasksHistory() {
        val p = prefs ?: return
        runCatching {
            val snapshot = _tasks.value.take(60)
            val json = com.concept.music.data.kugou.KugouSigner.gson.toJson(snapshot)
            p.edit().putString(KEY_HISTORY_JSON, json).apply()
        }
    }

    /**
     * 生成安全规范的「歌手 - 歌名」基础文件名（过滤非法字符、路径穿越段并限制 UTF-8 文件名长度防 ENAMETOOLONG）
     */
    internal fun buildSafeBaseFileName(artist: String, title: String): String {
        val cleanArtist = artist.trim().ifBlank { "未知歌手" }.take(32)
        val cleanTitle = title.trim().ifBlank { "未知歌曲" }.take(44)
        val raw = "$cleanArtist - $cleanTitle"
        return raw
            .replace(ILLEGAL_DOWNLOAD_FILENAME_CHARS_REGEX, "_")
            .replace("、", "_")
            .replace("..", "_")
            .trim()
            .trimEnd('.')
            .take(80)
            .ifBlank { "BreezeMusic_Track_${System.currentTimeMillis()}" }
    }

    /**
     * 将酷狗封面地址升级为高清封面 URL（优先 1000px，回退 480px，对齐 kgmusicbot 的 get_album_cover 逻辑与项目海报高清策略）
     */
    internal fun buildHighDefCoverUrlCandidates(rawCoverUrl: String): List<String> {
        val trimmed = rawCoverUrl.trim()
        if (trimmed.isBlank()) return emptyList()
        val url1000 = trimmed.replace("{size}", "1000").let { u ->
            if (KUGOU_THUMB_SIZE_REGEX.containsMatchIn(u)) KUGOU_THUMB_SIZE_REGEX.replace(u, "/1000/") else u
        }
        val url480 = trimmed.replace("{size}", "480").let { u ->
            if (KUGOU_THUMB_SIZE_REGEX.containsMatchIn(u)) KUGOU_THUMB_SIZE_REGEX.replace(u, "/480/") else u
        }
        return listOf(url1000, url480, trimmed)
            .distinct()
            .filter { SecurityGuards.isSafeExternalMediaUrl(it) }
    }

    /**
     * 根据解析出的播放 URL、云盘原始扩展名与实际音质推断文件扩展名（.flac / .mp3 / .ogg / .m4a / .wav / .ape）
     */
    internal fun deduceAudioFileExtension(
        url: String,
        actualQuality: AudioQuality,
        preferredExt: String = ""
    ): String {
        val cleanPath = url.substringBefore('?').lowercase(Locale.ROOT)
        val urlExt = when {
            cleanPath.endsWith(".flac") -> ".flac"
            cleanPath.endsWith(".mp3") -> ".mp3"
            cleanPath.endsWith(".ogg") -> ".ogg"
            cleanPath.endsWith(".m4a") -> ".m4a"
            cleanPath.endsWith(".aac") -> ".aac"
            cleanPath.endsWith(".wav") -> ".wav"
            cleanPath.endsWith(".ape") -> ".ape"
            else -> ""
        }
        if (urlExt.isNotEmpty()) return urlExt
        val hint = preferredExt.trim().trimStart('.').lowercase(Locale.ROOT)
        val hintExt = when (hint) {
            "flac", "mp3", "ogg", "m4a", "aac", "wav", "ape", "opus" -> ".$hint"
            else -> ""
        }
        if (hintExt.isNotEmpty()) return hintExt
        return if (actualQuality == AudioQuality.HI_RES || actualQuality == AudioQuality.LOSSLESS) ".flac" else ".mp3"
    }

    /**
     * 为下载任务构造安全且元数据完整的 Song：
     * - 云盘曲目严格锁定原始 `hash`、`cloudKvId`、`cloudExtName`、`fileSizeByte` 与 `actualPlayQuality`，
     *   绝不被 `/v2/get_res_privilege/lite` 返回的曲库 `primaryHash` 覆盖（避免 `query_musicclound_url` 404 失效）；
     * - 仅安全补全缺失的封面、专辑名、专辑 ID、发行日期与曲库 ID 供高清封面/歌词内嵌及大文件补位通道使用。
     */
    internal fun mergeSongMetadataForDownload(
        initialSong: Song,
        privilegeHint: Song?,
        resolvedAlbumName: String,
        resolvedAlbumId: String
    ): Song {
        if (initialSong.isCloudSong) {
            val cleanResolvedAlbum = resolvedAlbumName.trim().takeIf { it.isNotBlank() && it != "我的音乐云盘" }.orEmpty()
            val cleanInitialAlbum = initialSong.album.trim().takeIf { it.isNotBlank() && it != "我的音乐云盘" }.orEmpty()
            return initialSong.copy(
                album = cleanResolvedAlbum.ifBlank { cleanInitialAlbum },
                albumId = resolvedAlbumId.trim().ifBlank { initialSong.albumId },
                coverUrl = initialSong.coverUrl.ifBlank { privilegeHint?.coverUrl.orEmpty() },
                publishDate = initialSong.publishDate.ifBlank { privilegeHint?.publishDate.orEmpty() },
                albumAudioId = initialSong.albumAudioId.takeIf { it > 0L } ?: (privilegeHint?.albumAudioId ?: 0L),
                audioId = initialSong.audioId.takeIf { it > 0L } ?: (privilegeHint?.audioId ?: 0L),
                durationMs = initialSong.durationMs.takeIf { it > 0L } ?: (privilegeHint?.durationMs ?: 0L)
            )
        }
        val base = privilegeHint ?: initialSong
        return base.copy(
            album = resolvedAlbumName.ifBlank { base.album },
            albumId = resolvedAlbumId.ifBlank { base.albumId }
        )
    }

    internal fun songDownloadDedupeKey(song: Song): String {
        if (song.isCloudSong) {
            val h = song.hash.trim().lowercase(Locale.ROOT)
            return "cloud:${song.cloudKvId}:$h"
        }
        val primaryHash = song.hash.trim().lowercase(Locale.ROOT)
        if (primaryHash.isNotBlank()) return "h:$primaryHash"
        val cleanId = song.id.trim().lowercase(Locale.ROOT)
        if (cleanId.isNotBlank()) return "id:$cleanId"
        return "ta:${song.artist.trim().lowercase(Locale.ROOT)}_${song.title.trim().lowercase(Locale.ROOT)}"
    }

    internal fun filterPendingBatchDownloadSongs(
        requestedSongs: List<Song>,
        existingTasks: List<DownloadTaskItem> = _tasks.value
    ): List<Song> {
        val activeKeys = existingTasks.asSequence()
            .filter {
                isActiveStatus(asRuntimeNullable(it.status)) && asRuntimeNullable(it.song) != null
            }
            .map { songDownloadDedupeKey(it.song) }
            .toHashSet()
        val seenInBatch = HashSet<String>()
        return requestedSongs.filter { song ->
            val key = songDownloadDedupeKey(song)
            key !in activeKeys && seenInBatch.add(key)
        }
    }

    /**
     * 触发多曲批量下载任务（严格受权限管理 MUSIC_DOWNLOAD 开关管控，内置队列去重、2 路有界并发及汇总提示）
     * @return 成功加入下载队列的曲目数量
     */
    fun enqueueBatchDownload(
        context: Context,
        songs: List<Song>,
        quality: AudioQuality = _config.value.defaultDownloadQuality,
        onPermissionRequired: ((Array<String>) -> Unit)? = null
    ): Int {
        if (!isInitialized) init(context)
        if (songs.isEmpty()) return 0
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.NETWORK_ACCESS)) {
            Toast.makeText(context, "已在权限管理中关闭「网络访问」权限，无法下载音乐", Toast.LENGTH_SHORT).show()
            return 0
        }
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.MUSIC_DOWNLOAD)) {
            Toast.makeText(context, "音乐下载默认关闭，请先在「设置 - 权限管理」中手动开启「音乐下载与歌词保存」开关", Toast.LENGTH_LONG).show()
            return 0
        }
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.STORAGE_EXPORT)) {
            Toast.makeText(context, "已在权限管理中关闭「存储读写与相册导出」权限，请先在设置-权限管理中开启", Toast.LENGTH_LONG).show()
            return 0
        }
        if (!AppPermissionManager.hasMusicDownloadStoragePermission(context)) {
            val perms = AppPermissionManager.requiredStorageRuntimePermissions()
            if (onPermissionRequired != null && perms.isNotEmpty()) {
                onPermissionRequired(perms)
                return 0
            }
        }

        val toEnqueue = filterPendingBatchDownloadSongs(songs)
        if (toEnqueue.isEmpty()) {
            Toast.makeText(context, "所选歌曲均已在下载队列中", Toast.LENGTH_SHORT).show()
            return 0
        }

        val batchBaseTs = System.currentTimeMillis()
        val newTasks = toEnqueue.mapIndexed { idx, song ->
            val safeSongToken = SecurityGuards.sanitizeStagingToken(song.id.ifBlank { song.hash }, fallback = "song")
            DownloadTaskItem(
                taskId = "${safeSongToken}_${quality.apiValue}_${batchBaseTs}_$idx",
                song = song,
                requestedQuality = quality,
                status = DownloadTaskStatus.QUEUED,
                createdAtMs = batchBaseTs + idx
            )
        }
        synchronized(sessionTrackedTaskIds) {
            newTasks.forEach { sessionTrackedTaskIds.add(it.taskId) }
        }
        _tasks.update { newTasks + it }
        refreshShortcutBadgeState(triggerUnseenOnIdle = false)
        val allCloudBatch = newTasks.all { it.song.isCloudSong }
        val qualityDesc = if (allCloudBatch) "云盘原文件" else quality.label
        Toast.makeText(
            context,
            "已将 ${newTasks.size} 首歌曲加入下载队列 ($qualityDesc)，可在「我的」页右上角或「设置 → 下载」查看进度",
            Toast.LENGTH_LONG
        ).show()

        val appCtx = context.applicationContext
        scope.launch {
            val outcomes = coroutineScope {
                newTasks.map { task ->
                    async {
                        executeDownloadTask(appCtx, task, silentToasts = true)
                    }
                }.awaitAll()
            }
            val completedCnt = outcomes.count { it == DownloadTaskStatus.COMPLETED }
            val skippedCnt = outcomes.count { it == DownloadTaskStatus.SKIPPED_EXISTING }
            val failedCnt = outcomes.count { it == DownloadTaskStatus.FAILED }
            val summary = buildString {
                append("批量下载完成：")
                val parts = mutableListOf<String>()
                if (completedCnt > 0) parts.add("成功 $completedCnt 首")
                if (skippedCnt > 0) parts.add("已存在跳过 $skippedCnt 首")
                if (failedCnt > 0) parts.add("失败 $failedCnt 首")
                append(parts.joinToString("，").ifBlank { "共处理 ${newTasks.size} 首" })
            }
            withContext(Dispatchers.Main) {
                Toast.makeText(appCtx, summary, Toast.LENGTH_LONG).show()
            }
        }
        return newTasks.size
    }

    /**
     * 触发单曲下载任务（含存储与网络权限检查、多音质解析、音频流下载、高清封面与歌词内嵌、独立 .lrc 保存）
     */
    fun enqueueDownload(
        context: Context,
        song: Song,
        quality: AudioQuality = _config.value.defaultDownloadQuality,
        onPermissionRequired: ((Array<String>) -> Unit)? = null
    ) {
        if (!isInitialized) init(context)
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.NETWORK_ACCESS)) {
            Toast.makeText(context, "已在权限管理中关闭「网络访问」权限，无法下载音乐", Toast.LENGTH_SHORT).show()
            return
        }
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.MUSIC_DOWNLOAD)) {
            Toast.makeText(context, "音乐下载默认关闭，请先在「设置 - 权限管理」中手动开启「音乐下载与歌词保存」开关", Toast.LENGTH_LONG).show()
            return
        }
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.STORAGE_EXPORT)) {
            Toast.makeText(context, "已在权限管理中关闭「存储读写与相册导出」权限，请先在设置-权限管理中开启", Toast.LENGTH_LONG).show()
            return
        }
        if (!AppPermissionManager.hasMusicDownloadStoragePermission(context)) {
            val perms = AppPermissionManager.requiredStorageRuntimePermissions()
            if (onPermissionRequired != null && perms.isNotEmpty()) {
                onPermissionRequired(perms)
                return
            }
        }

        val safeSongToken = SecurityGuards.sanitizeStagingToken(song.id.ifBlank { song.hash }, fallback = "song")
        val taskId = "${safeSongToken}_${quality.apiValue}_${System.currentTimeMillis()}"
        val newTask = DownloadTaskItem(
            taskId = taskId,
            song = song,
            requestedQuality = quality,
            status = DownloadTaskStatus.QUEUED
        )
        synchronized(sessionTrackedTaskIds) {
            sessionTrackedTaskIds.add(newTask.taskId)
        }
        _tasks.update { listOf(newTask) + it }
        refreshShortcutBadgeState(triggerUnseenOnIdle = false)
        val singleQualityDesc = if (song.isCloudSong) "云盘原文件" else quality.label
        Toast.makeText(
            context,
            "已开始下载：《${song.title}》($singleQualityDesc)",
            Toast.LENGTH_SHORT
        ).show()

        scope.launch {
            executeDownloadTask(context.applicationContext, newTask, silentToasts = false)
        }
    }

    private fun updateTask(taskId: String, transform: (DownloadTaskItem) -> DownloadTaskItem) {
        var becameTerminal = false
        _tasks.update { list ->
            list.map { item ->
                if (item.taskId == taskId) {
                    val next = transform(item)
                    if (isActiveStatus(item.status) && !isActiveStatus(next.status)) {
                        becameTerminal = true
                    }
                    next
                } else item
            }
        }
        refreshShortcutBadgeState(triggerUnseenOnIdle = becameTerminal)
    }

    private suspend fun executeDownloadTask(
        context: Context,
        initialTask: DownloadTaskItem,
        silentToasts: Boolean = false
    ): DownloadTaskStatus = downloadSemaphore.withPermit {
        val taskId = initialTask.taskId
        val currentCfg = _config.value
        try {
            updateTask(taskId) { it.copy(status = DownloadTaskStatus.RESOLVING, progress = 0.05f) }

            // 1. 补全歌曲音质规格与真实专辑详情（云盘曲目严格保护原始 Hash 与 kvId 不被覆盖，仅补全缺失封面/专辑/歌词元数据）
            val privilegeHint = runCatching {
                VipManager.music.enrichSongsPrivilegeLite(listOf(initialTask.song)).firstOrNull()
            }.getOrNull()

            val albumLookupTarget = privilegeHint ?: initialTask.song
            val (resolvedAlbumName, resolvedAlbumId) = runCatching {
                VipManager.music.resolveSongAlbumMeta(albumLookupTarget)
            }.getOrDefault(albumLookupTarget.album to albumLookupTarget.albumId)

            val fullSong = mergeSongMetadataForDownload(
                initialSong = initialTask.song,
                privilegeHint = privilegeHint,
                resolvedAlbumName = resolvedAlbumName,
                resolvedAlbumId = resolvedAlbumId
            )

            // 2. 按请求音质解析最佳可用下载流（云盘曲目直走三通道云盘解析，普通曲目支持 Hi-Res -> SQ -> 320K -> 128K 自动降级）
            val effectiveReqQuality = if (fullSong.isCloudSong) {
                fullSong.actualPlayQuality ?: fullSong.highestQuality
            } else {
                initialTask.requestedQuality
            }
            val playbackResult = VipManager.music.resolvePlayback(
                song = fullSong,
                preferredQuality = effectiveReqQuality,
                useAccompaniment = false
            )
            if (playbackResult.url.isBlank()) {
                throw IllegalStateException("未能获取到有效的音频下载链接")
            }

            val actualQuality = playbackResult.actualQuality
            val ext = deduceAudioFileExtension(
                url = playbackResult.url,
                actualQuality = actualQuality,
                preferredExt = fullSong.cloudExtName
            )
            val safeBaseName = buildSafeBaseFileName(fullSong.artist, fullSong.title)
            val audioFileName = "$safeBaseName$ext"
            val appDataDir = runCatching { context.applicationInfo?.dataDir }.getOrNull()
            val safeAudioDirPath = SecurityGuards.sanitizeSafeExportDirectoryPath(
                rawPath = currentCfg.downloadDirectoryPath,
                defaultPath = DEFAULT_AUDIO_DOWNLOAD_PATH,
                appDataDirPath = appDataDir
            )
            val safeLyricDirPath = SecurityGuards.sanitizeSafeExportDirectoryPath(
                rawPath = currentCfg.lyricDirectoryPath,
                defaultPath = DEFAULT_LYRIC_DOWNLOAD_PATH,
                appDataDirPath = appDataDir
            )

            val targetAudioDir = File(safeAudioDirPath)
            val directAudioFile = SecurityGuards.resolveSafeChildFile(targetAudioDir, audioFileName)

            // 检查本地是否已存在同名文件（对齐 kgmusicbot: 本地已存在，跳过下载）
            if (currentCfg.skipExistingFiles && directAudioFile.exists() && directAudioFile.length() > 128 * 1024L) {
                var savedLrcPath = ""
                if (currentCfg.saveStandaloneLrcFile) {
                    val lrcText = runCatching {
                        VipManager.lyric.getLrcTextForExport(fullSong, includeTranslation = currentCfg.includeTranslationInLyric)
                    }.getOrDefault("")
                    if (lrcText.isNotBlank()) {
                        savedLrcPath = saveStandaloneLrcFile(
                            context = context,
                            lyricDirPath = safeLyricDirPath,
                            safeBaseName = safeBaseName,
                            lrcText = lrcText
                        )
                    }
                }
                updateTask(taskId) {
                    it.copy(
                        song = fullSong,
                        actualQuality = actualQuality,
                        status = DownloadTaskStatus.SKIPPED_EXISTING,
                        progress = 1f,
                        fileName = audioFileName,
                        savedAudioPath = directAudioFile.absolutePath,
                        savedLrcPath = savedLrcPath,
                        embeddedCover = currentCfg.embedHdCover,
                        embeddedLyric = currentCfg.embedLyrics,
                        embeddedMetadata = true
                    )
                }
                persistTasksHistory()
                if (!silentToasts) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "本地已存在：《${fullSong.title}》(${actualQuality.label})", Toast.LENGTH_SHORT).show()
                    }
                }
                return@withPermit DownloadTaskStatus.SKIPPED_EXISTING
            }

            // 3. 先下载音频流至应用缓存临时文件，以便高速完成二进制标签、高清封面与歌词内嵌，再落盘至目标自定义路径
            updateTask(taskId) {
                it.copy(
                    song = fullSong,
                    actualQuality = actualQuality,
                    status = DownloadTaskStatus.DOWNLOADING,
                    fileName = audioFileName,
                    progress = 0.10f
                )
            }

            val tempDir = File(context.cacheDir, "music_downloads_staging").apply { mkdirs() }
            val safeTaskToken = SecurityGuards.sanitizeStagingToken(taskId)
            val stagingAudioFile = SecurityGuards.resolveSafeChildFile(tempDir, "${safeTaskToken}_$audioFileName")

            val finalAudioFileName: String
            val finalSavedAudioPath: String
            val hdCoverBytes: ByteArray?
            val lrcText: String
            val embedSuccess: Boolean

            try {
                // 在下载音频流的同时并发预拉高清封面与 LRC 歌词，完全隐藏封面/歌词 RTT 延迟
                val needLyricText = currentCfg.embedLyrics || currentCfg.saveStandaloneLrcFile
                val (prefetchedCover, prefetchedLyric) = coroutineScope {
                    val coverDef = async {
                        if (currentCfg.embedHdCover) runCatching { fetchHighDefCoverBytes(fullSong) }.getOrNull() else null
                    }
                    val lyricDef = async {
                        if (needLyricText) {
                            runCatching {
                                VipManager.lyric.getLrcTextForExport(
                                    song = fullSong,
                                    includeTranslation = currentCfg.includeTranslationInLyric
                                )
                            }.getOrDefault("")
                        } else ""
                    }
                    var lastProgressEmitMs = 0L
                    downloadAudioStreamToFile(
                        url = playbackResult.url,
                        destFile = stagingAudioFile,
                        expectedSize = playbackResult.fileSizeByte
                    ) { downloaded, total ->
                        val nowMs = android.os.SystemClock.elapsedRealtime()
                        if (nowMs - lastProgressEmitMs >= 180L || (total > 0L && downloaded >= total)) {
                            lastProgressEmitMs = nowMs
                            val frac = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0.5f
                            updateTask(taskId) {
                                it.copy(
                                    downloadedBytes = downloaded,
                                    totalBytes = total,
                                    progress = (0.10f + frac * 0.72f).coerceIn(0.10f, 0.82f)
                                )
                            }
                        }
                    }
                    coverDef.await() to lyricDef.await()
                }

                // 根据下载后文件的真实魔数修正扩展名（支持 FLAC/MP3/OGG/WAV/M4A/APE）
                val detectedContainer = AudioMetadataEmbedder.detectFormat(stagingAudioFile, ext)
                val finalExt = when (detectedContainer) {
                    AudioMetadataEmbedder.AudioContainerFormat.FLAC -> ".flac"
                    AudioMetadataEmbedder.AudioContainerFormat.MP3 -> ".mp3"
                    AudioMetadataEmbedder.AudioContainerFormat.OGG -> ".ogg"
                    AudioMetadataEmbedder.AudioContainerFormat.WAV -> ".wav"
                    AudioMetadataEmbedder.AudioContainerFormat.M4A -> ".m4a"
                    AudioMetadataEmbedder.AudioContainerFormat.APE -> ".ape"
                    AudioMetadataEmbedder.AudioContainerFormat.OTHER -> ext
                }
                finalAudioFileName = "$safeBaseName$finalExt"

                updateTask(taskId) {
                    it.copy(
                        status = DownloadTaskStatus.EMBEDDING,
                        fileName = finalAudioFileName,
                        progress = 0.85f
                    )
                }

                // 4 & 5. 复用已与音频流并发预拉完成的高清专辑封面与 LRC 歌词文本
                hdCoverBytes = prefetchedCover
                lrcText = prefetchedLyric

                // 6. 将歌曲详细信息、高清封面、歌词内嵌到音频文件
                val tagMeta = AudioTagMetadata(
                    title = fullSong.title,
                    artist = fullSong.artist,
                    album = fullSong.album,
                    publishDate = fullSong.publishDate,
                    songHash = playbackResult.resolvedHash.ifBlank { fullSong.hash },
                    qualityLabel = actualQuality.label,
                    coverBytes = hdCoverBytes,
                    coverMimeType = AudioMetadataEmbedder.detectImageMimeType(hdCoverBytes),
                    lrcText = if (currentCfg.embedLyrics) lrcText else ""
                )
                embedSuccess = runCatching {
                    AudioMetadataEmbedder.embedMetadata(stagingAudioFile, tagMeta)
                }.getOrDefault(false)

                // 7. 将内嵌完成的音频文件保存到用户设定的下载保存路径
                finalSavedAudioPath = exportFileToTargetDirectory(
                    context = context,
                    sourceFile = stagingAudioFile,
                    targetDirPath = safeAudioDirPath,
                    fileName = finalAudioFileName,
                    mimeType = when (finalExt) {
                        ".flac" -> "audio/flac"
                        ".ogg" -> "audio/ogg"
                        ".wav" -> "audio/wav"
                        ".m4a", ".aac" -> "audio/mp4"
                        ".ape" -> "audio/ape"
                        else -> "audio/mpeg"
                    },
                    isAudio = true
                )
            } finally {
                runCatching { stagingAudioFile.delete() }
            }

            // 8. 若开启了「同时独立保存 .lrc 歌词文件」，将歌词保存到自定义歌词路径
            var finalSavedLrcPath = ""
            if (currentCfg.saveStandaloneLrcFile && lrcText.isNotBlank()) {
                finalSavedLrcPath = saveStandaloneLrcFile(
                    context = context,
                    lyricDirPath = safeLyricDirPath,
                    safeBaseName = safeBaseName,
                    lrcText = lrcText
                )
            }

            updateTask(taskId) {
                it.copy(
                    song = fullSong,
                    actualQuality = actualQuality,
                    status = DownloadTaskStatus.COMPLETED,
                    progress = 1f,
                    fileName = finalAudioFileName,
                    savedAudioPath = finalSavedAudioPath,
                    savedLrcPath = finalSavedLrcPath,
                    embeddedCover = hdCoverBytes != null && hdCoverBytes.isNotEmpty() && embedSuccess,
                    embeddedLyric = currentCfg.embedLyrics && lrcText.isNotBlank() && embedSuccess,
                    embeddedMetadata = embedSuccess
                )
            }
            persistTasksHistory()

            if (!silentToasts) {
                withContext(Dispatchers.Main) {
                    val lrcNote = when {
                        finalSavedLrcPath.isNotBlank() && currentCfg.embedLyrics -> "（封面/歌词已内嵌 + 独立.lrc已保存）"
                        currentCfg.embedLyrics && lrcText.isNotBlank() -> "（高清封面与歌词已内嵌）"
                        else -> ""
                    }
                    Toast.makeText(
                        context,
                        "下载完成：《${fullSong.title}》[${actualQuality.label}] $lrcNote",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            DownloadTaskStatus.COMPLETED
        } catch (e: Exception) {
            updateTask(taskId) {
                it.copy(
                    status = DownloadTaskStatus.FAILED,
                    errorMessage = e.message ?: "下载失败，请检查网络或存储权限"
                )
            }
            persistTasksHistory()
            if (!silentToasts) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        context,
                        "《${initialTask.song.title}》下载失败：${e.message ?: "请检查网络或权限"}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
            DownloadTaskStatus.FAILED
        }
    }

    internal fun downloadAudioStreamToFile(
        url: String,
        destFile: File,
        expectedSize: Long,
        allowEntryLoopbackForTest: Boolean = false,
        onProgress: (Long, Long) -> Unit
    ) = downloadAudioStreamToFileImpl(url, destFile, expectedSize, allowEntryLoopbackForTest, onProgress)

    private suspend fun fetchHighDefCoverBytes(song: Song): ByteArray? = fetchHighDefCoverBytesImpl(song)

    internal fun exportFileToTargetDirectory(
        context: Context,
        sourceFile: File,
        targetDirPath: String,
        fileName: String,
        mimeType: String,
        isAudio: Boolean
    ): String = exportFileToTargetDirectoryImpl(context, sourceFile, targetDirPath, fileName, mimeType, isAudio)

    internal fun saveStandaloneLrcFile(
        context: Context,
        lyricDirPath: String,
        safeBaseName: String,
        lrcText: String
    ): String = saveStandaloneLrcFileImpl(context, lyricDirPath, safeBaseName, lrcText)

    internal fun resolveMediaStoreRelativePath(rawPath: String, isAudio: Boolean): String =
        resolveMediaStoreRelativePathImpl(rawPath, isAudio)

    internal fun resolveMediaStoreTargetBucket(relativePath: String, isAudio: Boolean): MediaStoreTargetBucket =
        resolveMediaStoreTargetBucketImpl(relativePath, isAudio)
}
