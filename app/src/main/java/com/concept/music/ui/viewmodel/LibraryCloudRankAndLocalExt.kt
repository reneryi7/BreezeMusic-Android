package com.concept.music.ui.viewmodel

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.viewModelScope
import com.concept.music.data.kugou.*
import com.concept.music.data.model.CloudDiskSummary
import com.concept.music.data.model.CloudSongItem
import com.concept.music.data.model.CloudUploadStage
import com.concept.music.data.model.CloudUploadTaskItem
import com.concept.music.data.model.ListenRankItem
import com.concept.music.data.model.LocalAudioTrack
import com.concept.music.data.model.stripKnownAudioFileExtension
import com.concept.music.data.repository.LocalListenStatsRepository
import com.concept.music.data.vip.VipManager
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionType
import com.concept.music.service.LocalAudioMetadataParser
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.update
import java.io.IOException
import java.util.Locale

private val ARTIST_NORM_CLEAN_REGEX = Regex("[.\\s·]+")

// ==================== 个人音乐云盘（本地秒开 + 无上限全量流式加载 + 后台静默补封面 + 云端真删） ====================

private fun sanitizeAndOverlayLocalUploadedCovers(summary: CloudDiskSummary): CloudDiskSummary {
    val appCtx = VipManager.appContext
    val localTracksSnapshot = runCatching { VipManager.localMusic.tracks.value }.getOrDefault(emptyList())
    // O(L) 预建本地封面双索引（按 title+artist 与按 title），彻底消除 O(C·L) 嵌套扫描
    var localCoverByTitleArtist: HashMap<String, String>? = null
    var localCoverByTitle: HashMap<String, String>? = null
    if (localTracksSnapshot.isNotEmpty() && summary.songs.any { !isValidCloudCoverUrl(it.coverUrl) }) {
        val byTa = HashMap<String, String>(localTracksSnapshot.size * 2)
        val byT = HashMap<String, String>(localTracksSnapshot.size * 2)
        for (lt in localTracksSnapshot) {
            val cover = lt.coverModelUrl
            if (cover.isBlank()) continue
            val tKey = lt.title.trim().lowercase(Locale.ROOT)
            if (tKey.isEmpty()) continue
            byT.putIfAbsent(tKey, cover)
            val aKey = lt.artist.trim().lowercase(Locale.ROOT)
            if (aKey.isNotEmpty()) {
                byTa.putIfAbsent("$tKey\u0000$aKey", cover)
            }
        }
        localCoverByTitleArtist = byTa
        localCoverByTitle = byT
    }

    var anyChanged = false
    val updatedSongs = summary.songs.map { item ->
        val validExisting = item.coverUrl.takeIf { isValidCloudCoverUrl(it) }.orEmpty()
        if (validExisting.isNotBlank()) {
            if (validExisting == item.coverUrl) item else {
                anyChanged = true
                item.copy(coverUrl = validExisting)
            }
        } else {
            val persistedLocalCover = CloudUploadedCoverStore.resolveCoverUriForHash(appCtx, item.hash)
            val matchedLibraryCover = if (persistedLocalCover.isBlank() && localCoverByTitle != null) {
                val tKey = item.title.trim().lowercase(Locale.ROOT)
                val aKey = item.artist.trim().takeIf { it != "云盘曲目" && it != "未知歌手" }?.lowercase(Locale.ROOT).orEmpty()
                if (aKey.isNotEmpty()) {
                    localCoverByTitleArtist?.get("$tKey\u0000$aKey").orEmpty()
                } else {
                    localCoverByTitle[tKey].orEmpty()
                }
            } else ""
            val resolved = persistedLocalCover.ifBlank { matchedLibraryCover }
            if (resolved != item.coverUrl) {
                anyChanged = true
                item.copy(coverUrl = resolved)
            } else item
        }
    }
    return if (!anyChanged) summary else summary.copy(songs = updatedSongs)
}

internal fun LibraryViewModel.scheduleCloudDiskCoverEnrichment(uid: String?, items: List<CloudSongItem>) {
    if (items.none { !isValidCloudCoverUrl(it.coverUrl) }) return
    cloudDiskCoverFillJob?.cancel()
    cloudDiskCoverFillJob = viewModelScope.launch(Dispatchers.IO) {
        delay(280L)
        if (accountState.value.currentId != uid) return@launch
        suspendRunCatching {
            VipManager.music.fillMissingCloudDiskCovers(items, maxBatchCount = 48) { patches ->
                if (accountState.value.currentId != uid || patches.isEmpty()) return@fillMissingCloudDiskCovers
                val cur = _cloudDiskSummary.value
                var changed = false
                val updatedSongs = cur.songs.map { item ->
                    val key = if (item.kvId > 0L) "kv:${item.kvId}" else "h:${item.hash.lowercase()}"
                    val patch = patches[key]
                    val currentValidCover = item.coverUrl.takeIf { isValidCloudCoverUrl(it) }.orEmpty()
                    val patchValidCover = patch?.first?.takeIf { isValidCloudCoverUrl(it) }.orEmpty()
                    if (patch != null && ((currentValidCover.isBlank() && patchValidCover.isNotBlank()) || (item.album.isBlank() && patch.second.isNotBlank()))) {
                        changed = true
                        item.copy(
                            coverUrl = currentValidCover.ifBlank { patchValidCover },
                            album = item.album.ifBlank { patch.second }
                        )
                    } else item
                }
                if (changed) {
                    val updatedSummary = cur.copy(songs = updatedSongs)
                    _cloudDiskSummary.value = updatedSummary
                    VipManager.discoverCache.saveCloudDiskSummary(uid, updatedSummary)
                }
            }
        }
    }
}

private fun trimCloudUploadQueuePreservingActive(
    incoming: List<CloudUploadTaskItem>,
    existing: List<CloudUploadTaskItem>,
    maxTotalOrFinishedCap: Int = 40
): List<CloudUploadTaskItem> {
    val combined = incoming + existing
    val active = combined.filter { it.stage.isActive }
    val finishedAllowance = (maxTotalOrFinishedCap - active.size).coerceAtLeast(0)
    val finished = combined.filterNot { it.stage.isActive }.take(finishedAllowance)
    return active + finished
}

internal fun LibraryViewModel.preloadCloudDiskSummarySilentlyImpl() {
    if (accountState.value.auth != AuthState.READY) return
    if (cloudDiskJob?.isActive == true || _cloudDiskLoading.value || _cloudDiskDeleting.value) return
    val uid = accountState.value.currentId
    val gen = accountGeneration.get()
    // 先尝试从磁盘缓存秒读云盘摘要，使「我的」页瞬间显示准确总数
    if (_cloudDiskSummary.value.songs.isEmpty()) {
        val cached = VipManager.discoverCache.getCloudDiskSummary(uid)
        if (cached != null && cached.songs.isNotEmpty() && isSameAccountContext(uid, gen)) {
            _cloudDiskSummary.value = sanitizeAndOverlayLocalUploadedCovers(cached)
        }
    }
    if (_cloudDiskLoading.value || cloudDiskJob?.isActive == true || _cloudDiskDeleting.value) return
    // 仅以单次极轻请求 (page=1, pageSize=1, enrichMetadata=false) 核验云盘曲目总数与容量，
    // 完整云盘列表与 48 张封面补全延后至用户真正点击进入「本地/云盘」页时流式加载，彻底消除冷启动后台大流与 enrich 风暴。
    cloudDiskPreloadJob?.cancel()
    cloudDiskPreloadJob = viewModelScope.launch(Dispatchers.IO) {
        delay(600L)
        if (!isSameAccountContext(uid, gen) || accountState.value.auth != AuthState.READY) return@launch
        if (_cloudDiskLoading.value || cloudDiskJob?.isActive == true || _cloudDiskDeleting.value) return@launch
        suspendRunCatching {
            VipManager.music.fetchUserCloudDisk(page = 1, pageSize = 1, enrichMetadata = false)
        }.onSuccess { probe ->
            if (!isSameAccountContext(uid, gen) || cloudDiskJob?.isActive == true || _cloudDiskDeleting.value) return@onSuccess
            if (probe.totalCount >= 0) {
                val cur = _cloudDiskSummary.value
                // 已加载完整云盘列表时绝不覆写已加载全量列表或破坏 hasMore 状态
                if (cur.songs.isNotEmpty() && !cur.hasMore) return@onSuccess
                _cloudDiskSummary.value = cur.copy(
                    totalCount = if (probe.totalCount > 0) probe.totalCount else cur.totalCount,
                    usedBytes = if (probe.usedBytes > 0L) probe.usedBytes else cur.usedBytes,
                    maxBytes = if (probe.maxBytes > 0L) probe.maxBytes else cur.maxBytes,
                    hasMore = cur.songs.size < probe.totalCount
                )
            }
        }
    }
}

internal fun LibraryViewModel.loadCloudDiskImpl(force: Boolean = false) {
    if (accountState.value.auth != AuthState.READY) return
    val uid = accountState.value.currentId
    val gen = accountGeneration.get()
    if (_cloudDiskSummary.value.songs.isEmpty()) {
        val cached = VipManager.discoverCache.getCloudDiskSummary(uid)
        if (cached != null && cached.songs.isNotEmpty() && isSameAccountContext(uid, gen)) {
            val overlaidCached = sanitizeAndOverlayLocalUploadedCovers(cached)
            _cloudDiskSummary.value = overlaidCached
            if (!force && !overlaidCached.hasMore && overlaidCached.songs.any { !isValidCloudCoverUrl(it.coverUrl) }) {
                scheduleCloudDiskCoverEnrichment(uid, overlaidCached.songs)
            }
        }
    }
    if (!force && _cloudDiskSummary.value.songs.isNotEmpty() && !_cloudDiskSummary.value.hasMore) return
    if (_cloudDiskLoading.value && !force) return
    cloudDiskPreloadJob?.cancel()
    cloudDiskJob?.cancel()
    cloudDiskCoverFillJob?.cancel()
    cloudDiskJob = viewModelScope.launch(Dispatchers.IO) {
        val selfJob = coroutineContext[Job]
        val hadCached = _cloudDiskSummary.value.songs.isNotEmpty()
        _cloudDiskLoading.value = !hadCached || force
        _cloudDiskLoadingMore.value = hadCached && !force
        _cloudDiskError.value = null
        try {
            val result = suspendRunCatching {
                VipManager.music.fetchAllUserCloudDisk(pageSize = 100, enrichMetadata = true) { partial ->
                    if (isSameAccountContext(uid, gen)) {
                        _cloudDiskSummary.value = sanitizeAndOverlayLocalUploadedCovers(partial)
                        _cloudDiskLoading.value = false
                        _cloudDiskLoadingMore.value = partial.hasMore
                    }
                }
            }
            if (isSameAccountContext(uid, gen)) {
                result.onSuccess { full ->
                    val overlaid = sanitizeAndOverlayLocalUploadedCovers(full)
                    _cloudDiskSummary.value = overlaid
                    _cloudDiskError.value = null
                    VipManager.discoverCache.saveCloudDiskSummary(uid, overlaid)
                    scheduleCloudDiskCoverEnrichment(uid, overlaid.songs)
                }.onFailure { err ->
                    if (_cloudDiskSummary.value.songs.isEmpty()) {
                        _cloudDiskError.value = err.message ?: "加载音乐云盘失败，请检查网络后重试"
                    }
                }
            }
        } finally {
            if (isSameAccountContext(uid, gen) && cloudDiskJob === selfJob) {
                _cloudDiskLoading.value = false
                _cloudDiskLoadingMore.value = false
            }
        }
    }
}

internal fun LibraryViewModel.deleteCloudSongsBatchImpl(
    items: List<CloudSongItem>,
    onResult: (Boolean, String) -> Unit = { _, _ -> }
) {
    if (accountState.value.auth != AuthState.READY) {
        onResult(false, "请先登录酷狗账号")
        return
    }
    val validItems = items.filter { it.kvId > 0L }.distinctBy { it.kvId }
    if (validItems.isEmpty()) {
        onResult(false, "所选云盘曲目缺少有效云端文件 ID")
        return
    }
    if (!cloudDiskDeletingFlag.compareAndSet(false, true)) {
        onResult(false, "正在删除云盘曲目，请稍候")
        return
    }
    val uid = accountState.value.currentId
    val gen = accountGeneration.get()
    cloudDiskJob?.cancel()
    cloudDiskPreloadJob?.cancel()
    cloudDiskCoverFillJob?.cancel()
    _cloudDiskLoading.value = false
    _cloudDiskLoadingMore.value = false
    _cloudDiskDeleting.value = true
    viewModelScope.launch(Dispatchers.IO) {
        try {
            val result = suspendRunCatching { VipManager.music.deleteUserCloudSongsBatchDetailed(validItems) }
            val detail = result.getOrNull()
            val deletedKvIds = detail?.deletedKvIds.orEmpty()
            val failedCount = detail?.failedKvIds?.size ?: validItems.size
            val ok = deletedKvIds.isNotEmpty()
            if (ok && isSameAccountContext(uid, gen)) {
                val deletedBytes = validItems.filter { it.kvId in deletedKvIds }.sumOf { it.fileSize }
                val cur = _cloudDiskSummary.value
                val remaining = cur.songs.filterNot { it.kvId in deletedKvIds }
                val updatedSummary = cur.copy(
                    songs = remaining,
                    totalCount = remaining.size,
                    usedBytes = (cur.usedBytes - deletedBytes).coerceAtLeast(0L)
                )
                _cloudDiskSummary.value = updatedSummary
                VipManager.discoverCache.saveCloudDiskSummary(uid, updatedSummary)
                // 后台静默向酷狗云端复核一次最新容量与曲目总数，确保云端读数一致
                launch {
                    suspendRunCatching {
                        VipManager.music.fetchUserCloudDisk(page = 1, pageSize = 20, enrichMetadata = false)
                    }.onSuccess { verified ->
                        if (isSameAccountContext(uid, gen)) {
                            val live = _cloudDiskSummary.value
                            val next = live.copy(
                                totalCount = if (verified.totalCount > 0 && verified.totalCount <= live.songs.size + 5) {
                                    verified.totalCount
                                } else {
                                    live.songs.size
                                },
                                usedBytes = if (verified.usedBytes > 0L) verified.usedBytes else live.usedBytes,
                                maxBytes = if (verified.maxBytes > 0L) verified.maxBytes else live.maxBytes
                            )
                            _cloudDiskSummary.value = next
                            VipManager.discoverCache.saveCloudDiskSummary(uid, next)
                        }
                    }
                }
            }
            val errMsg = result.exceptionOrNull()?.message ?: detail?.errorMessage
            val feedback = when {
                detail?.allSucceeded == true -> "已同步从酷狗云盘永久移除 ${deletedKvIds.size} 首歌曲"
                deletedKvIds.isNotEmpty() -> "已同步移除 ${deletedKvIds.size} 首，另有 $failedCount 首删除失败"
                else -> errMsg ?: "删除云盘文件失败，请检查网络后重试"
            }
            withContext(NonCancellable + Dispatchers.Main) {
                onResult(detail?.allSucceeded == true, feedback)
            }
        } finally {
            cloudDiskDeletingFlag.set(false)
            if (isSameAccountContext(uid, gen)) {
                _cloudDiskDeleting.value = false
            }
        }
    }
}

// ==================== 本地音频上传至酷狗个人云盘（双来源入口 + 流式分片/秒传队列） ====================

private fun queryUriDisplayNameAndSize(context: Context, uri: Uri): Pair<String, Long> {
    var name = ""
    var size = 0L
    runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) name = cursor.getString(nameIdx).orEmpty()
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx).coerceAtLeast(0L)
            }
        }
    }
    if (name.isBlank()) {
        name = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':').orEmpty()
            .ifBlank { "audio_${System.currentTimeMillis()}.mp3" }
    }
    return name to size
}

internal fun LibraryViewModel.enqueueCloudUploadFromUrisImpl(
    context: Context,
    uris: List<Uri>,
    onSummary: (String) -> Unit = {}
) {
    if (uris.isEmpty()) return
    if (accountState.value.auth != AuthState.READY) {
        onSummary("请先登录酷狗账号后再上传到音乐云盘")
        return
    }
    if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.LOCAL_AUDIO_IMPORT)) {
        onSummary("已在「设置 - 权限管理」中关闭本地音频读取权限，无法选择手机音频上传")
        return
    }
    if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.NETWORK_ACCESS)) {
        onSummary("已在「设置 - 权限管理」中关闭网络访问权限，无法上传")
        return
    }
    val appCtx = context.applicationContext
    val uid = accountState.value.currentId
    viewModelScope.launch(Dispatchers.IO) {
        val activeUris = _cloudUploadTasks.value
            .filter { it.stage.isActive }
            .map { it.sourceUri }
            .toHashSet()
        val prepared = mutableListOf<CloudUploadTaskItem>()
        var unsupportedCount = 0
        var duplicateQueuedCount = 0
        val baseTs = System.currentTimeMillis()

        uris.forEachIndexed { idx, uri ->
            val uriStr = uri.toString()
            if (uriStr in activeUris) {
                duplicateQueuedCount++
                return@forEachIndexed
            }
            val (rawName, rawSize) = queryUriDisplayNameAndSize(appCtx, uri)
            val mime = runCatching { appCtx.contentResolver.getType(uri).orEmpty() }.getOrDefault("")
            val isSupported = LocalAudioMetadataParser.isSupportedAudioFileName(rawName) ||
                mime.startsWith("audio/", ignoreCase = true)
            if (!isSupported) {
                unsupportedCount++
                return@forEachIndexed
            }
            val parsed = runCatching {
                LocalAudioMetadataParser.parseFromContentUri(appCtx, uri, rawName, rawSize)
            }.getOrNull()
            val inferredExt = rawName.substringAfterLast('.', "")
                .lowercase(Locale.ROOT)
                .takeIf { it in LocalAudioMetadataParser.SUPPORTED_AUDIO_EXTENSIONS }
                ?: parsed?.format?.lowercase(Locale.ROOT)?.takeIf { it.isNotBlank() }
                ?: when {
                    mime.contains("flac", ignoreCase = true) -> "flac"
                    mime.contains("wav", ignoreCase = true) -> "wav"
                    mime.contains("mp4", ignoreCase = true) || mime.contains("m4a", ignoreCase = true) -> "m4a"
                    mime.contains("ogg", ignoreCase = true) -> "ogg"
                    else -> "mp3"
                }
            val title = parsed?.title?.takeIf { it.isNotBlank() }
                ?: stripKnownAudioFileExtension(rawName).ifBlank { rawName }
            val artist = parsed?.artist?.takeIf { it.isNotBlank() && it != "未知歌手" }.orEmpty()
            val taskId = "cu_${baseTs}_$idx"
            val extractedCoverPath = parsed?.coverBytes?.takeIf { it.isNotEmpty() }?.let { bytes ->
                CloudUploadedCoverStore.saveCoverBytesForKeys(appCtx, listOf("task_$taskId"), bytes)
            }.orEmpty()
            prepared.add(
                CloudUploadTaskItem(
                    taskId = taskId,
                    sourceUri = uriStr,
                    fileName = rawName,
                    title = title,
                    artist = artist,
                    extName = inferredExt,
                    fileSizeBytes = rawSize,
                    durationMs = parsed?.durationMs ?: 0L,
                    bitrateKbps = parsed?.bitrateKbps ?: 0,
                    stage = CloudUploadStage.QUEUED,
                    localCoverFilePath = extractedCoverPath,
                    createdAtMs = baseTs + idx
                )
            )
            activeUris.add(uriStr)
        }

        if (prepared.isEmpty()) {
            val msg = when {
                duplicateQueuedCount > 0 -> "所选音频均已在上传队列中"
                unsupportedCount > 0 -> "未检测到支持的音频文件格式（支持 FLAC/MP3/WAV/M4A/OGG/AAC/APE）"
                else -> "未选择可上传的音频文件"
            }
            withContext(Dispatchers.Main) { onSummary(msg) }
            return@launch
        }

        if (accountState.value.currentId != uid) return@launch
        _cloudUploadTasks.update { trimCloudUploadQueuePreservingActive(prepared, it, maxTotalOrFinishedCap = 40) }
        val startNote = buildString {
            append("已添加 ${prepared.size} 首本地音频至云盘上传队列")
            if (unsupportedCount > 0) append("（已跳过 $unsupportedCount 个非音频文件）")
        }
        withContext(Dispatchers.Main) { onSummary(startNote) }
        ensureCloudUploadQueueRunning(appCtx, uid, onSummary)
    }
}

internal fun LibraryViewModel.enqueueCloudUploadFromLocalTracksImpl(
    context: Context,
    tracks: List<LocalAudioTrack>,
    onSummary: (String) -> Unit = {}
) {
    if (tracks.isEmpty()) return
    if (accountState.value.auth != AuthState.READY) {
        onSummary("请先登录酷狗账号后再上传到音乐云盘")
        return
    }
    if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.NETWORK_ACCESS)) {
        onSummary("已在「设置 - 权限管理」中关闭网络访问权限，无法上传")
        return
    }
    val appCtx = context.applicationContext
    val uid = accountState.value.currentId
    val activeUris = _cloudUploadTasks.value
        .filter { it.stage.isActive }
        .map { it.sourceUri }
        .toHashSet()
    val baseTs = System.currentTimeMillis()
    val prepared = tracks.mapIndexedNotNull { idx, t ->
        if (t.uri.isBlank() || t.uri in activeUris) return@mapIndexedNotNull null
        activeUris.add(t.uri)
        val ext = t.fileName.substringAfterLast('.', "")
            .lowercase(Locale.ROOT)
            .takeIf { it in LocalAudioMetadataParser.SUPPORTED_AUDIO_EXTENSIONS }
            ?: t.format.lowercase(Locale.ROOT).ifBlank { "mp3" }
        CloudUploadTaskItem(
            taskId = "cu_loc_${baseTs}_$idx",
            sourceUri = t.uri,
            fileName = t.fileName.ifBlank { "${t.title}.$ext" },
            title = t.title.ifBlank { stripKnownAudioFileExtension(t.fileName) },
            artist = t.artist.takeIf { it.isNotBlank() && it != "未知歌手" }.orEmpty(),
            extName = ext,
            fileSizeBytes = t.fileSizeBytes,
            durationMs = t.durationMs,
            bitrateKbps = t.bitrateKbps,
            stage = CloudUploadStage.QUEUED,
            localCoverFilePath = t.coverFilePath.trim(),
            createdAtMs = baseTs + idx
        )
    }
    if (prepared.isEmpty()) {
        onSummary("所选本地曲目均已在上传队列中")
        return
    }
    _cloudUploadTasks.update { trimCloudUploadQueuePreservingActive(prepared, it, maxTotalOrFinishedCap = 40) }
    onSummary("已将 ${prepared.size} 首本地曲目加入云盘上传队列")
    ensureCloudUploadQueueRunning(appCtx, uid, onSummary)
}

internal fun LibraryViewModel.retryCloudUploadTaskImpl(
    context: Context,
    taskId: String,
    onSummary: (String) -> Unit = {}
) {
    if (accountState.value.auth != AuthState.READY) {
        onSummary("请先登录酷狗账号")
        return
    }
    if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.NETWORK_ACCESS)) {
        onSummary("已在「设置 - 权限管理」中关闭网络访问权限，无法重试上传")
        return
    }
    val uid = accountState.value.currentId
    var found = false
    _cloudUploadTasks.update { list ->
        list.map { item ->
            if (item.taskId == taskId && (item.stage == CloudUploadStage.FAILED || item.stage == CloudUploadStage.CANCELLED)) {
                found = true
                item.copy(
                    stage = CloudUploadStage.QUEUED,
                    progress = 0f,
                    uploadedBytes = 0L,
                    uploadedParts = 0,
                    totalParts = 0,
                    errorMessage = null,
                    createdAtMs = System.currentTimeMillis()
                )
            } else item
        }
    }
    if (found) {
        ensureCloudUploadQueueRunning(context.applicationContext, uid, onSummary)
    }
}

internal fun LibraryViewModel.cancelCloudUploadTaskImpl(taskId: String) {
    synchronized(cloudUploadRunnerLock) {
        if (cloudUploadActiveTaskId == taskId) {
            cloudUploadCurrentTaskJob?.cancel()
        }
    }
    _cloudUploadTasks.update { list ->
        list.map { item ->
            if (item.taskId == taskId && item.stage.isActive) {
                item.copy(stage = CloudUploadStage.CANCELLED, errorMessage = "已手动取消")
            } else item
        }
    }
}

internal fun LibraryViewModel.cancelAllCloudUploadsImpl() {
    synchronized(cloudUploadRunnerLock) {
        cloudUploadCurrentTaskJob?.cancel()
        cloudUploadRunnerJob?.cancel()
        cloudUploadCurrentTaskJob = null
        cloudUploadRunnerJob = null
        cloudUploadActiveTaskId = null
    }
    _cloudUploadTasks.update { list ->
        list.map { item ->
            if (item.stage.isActive) {
                item.copy(stage = CloudUploadStage.CANCELLED, errorMessage = "已取消")
            } else item
        }
    }
}

internal fun LibraryViewModel.clearFinishedCloudUploadTasksImpl() {
    _cloudUploadTasks.update { list -> list.filter { it.stage.isActive } }
}

private fun LibraryViewModel.updateCloudUploadTask(
    taskId: String,
    transform: (CloudUploadTaskItem) -> CloudUploadTaskItem
) {
    _cloudUploadTasks.update { list ->
        list.map { if (it.taskId == taskId) transform(it) else it }
    }
}

private fun LibraryViewModel.ensureCloudUploadQueueRunning(
    appCtx: Context,
    expectedUid: String?,
    onSummary: (String) -> Unit
) {
    synchronized(cloudUploadRunnerLock) {
        if (cloudUploadRunnerJob?.let { !it.isCompleted && !it.isCancelled } == true) return
        val expectedGen = accountGeneration.get()
        val job = viewModelScope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            val selfRunnerJob = coroutineContext[Job]
            var uploadedOkCount = 0
            var instantCount = 0
            var skippedDupCount = 0
            var failedCount = 0

            try {
                while (isActive && isSameAccountContext(expectedUid, expectedGen) && accountState.value.auth == AuthState.READY) {
                    val nextTask = _cloudUploadTasks.value
                        .filter { it.stage == CloudUploadStage.QUEUED }
                        .minByOrNull { it.createdAtMs }
                        ?: break

                    synchronized(cloudUploadRunnerLock) {
                        cloudUploadActiveTaskId = nextTask.taskId
                    }
                    val taskJob = launch taskBlock@{
                        val uri = runCatching { Uri.parse(nextTask.sourceUri) }.getOrNull()
                        if (uri == null) {
                            updateCloudUploadTask(nextTask.taskId) {
                                if (!it.stage.isActive) it
                                else it.copy(stage = CloudUploadStage.FAILED, errorMessage = "音频文件 URI 无效")
                            }
                            failedCount++
                            return@taskBlock
                        }

                        val openStream: () -> java.io.InputStream = {
                            appCtx.contentResolver.openInputStream(uri)
                                ?: throw IOException("无法读取该本地音频文件（请检查文件是否已被移动或删除）")
                        }

                        try {
                            updateCloudUploadTask(nextTask.taskId) {
                                if (!it.stage.isActive) it
                                else it.copy(stage = CloudUploadStage.HASHING, progress = 0.03f, errorMessage = null)
                            }
                            val (fileMd5, actualSize) = computeStreamMd5AndSize(openStream) { hashed ->
                                val frac = if (nextTask.fileSizeBytes > 0L) {
                                    (hashed.toFloat() / nextTask.fileSizeBytes.toFloat()).coerceIn(0f, 1f)
                                } else 0.5f
                                updateCloudUploadTask(nextTask.taskId) {
                                    if (!it.stage.isActive) it else it.copy(progress = 0.03f + frac * 0.07f)
                                }
                            }
                            if (actualSize <= 0L) {
                                throw IOException("所选音频文件大小为 0，无法上传")
                            }
                            updateCloudUploadTask(nextTask.taskId) {
                                if (!it.stage.isActive) it else it.copy(fileSizeBytes = actualSize)
                            }

                            // 若存在内嵌封面或本地曲库封面，先按 fileMd5 持久化绑定（即使后续触发重复跳过，也能补全云盘封面）
                            val effectiveCoverPath = nextTask.localCoverFilePath.ifBlank {
                                runCatching {
                                    LocalAudioMetadataParser.parseFromContentUri(appCtx, uri, nextTask.fileName, actualSize)
                                        .coverBytes
                                        ?.takeIf { it.isNotEmpty() }
                                        ?.let { bytes ->
                                            CloudUploadedCoverStore.saveCoverBytesForKeys(appCtx, listOf(fileMd5), bytes)
                                        }
                                }.getOrNull().orEmpty()
                            }
                            if (effectiveCoverPath.isNotBlank()) {
                                CloudUploadedCoverStore.copyCoverFileForKeys(appCtx, listOf(fileMd5), effectiveCoverPath)
                                if (nextTask.localCoverFilePath.isBlank()) {
                                    updateCloudUploadTask(nextTask.taskId) {
                                        if (!it.stage.isActive) it else it.copy(localCoverFilePath = effectiveCoverPath)
                                    }
                                }
                            }

                            // 前置查重：云盘中已存在相同 MD5 时自动跳过，避免重复占用空间（若旧记录缺封面则立即回填本地封面）
                            val existingHashes = _cloudDiskSummary.value.songs
                                .map { it.hash.trim().lowercase(Locale.ROOT) }
                                .toHashSet()
                            if (fileMd5 in existingHashes) {
                                if (effectiveCoverPath.isNotBlank()) {
                                    _cloudDiskSummary.update { sanitizeAndOverlayLocalUploadedCovers(it) }
                                }
                                var markedDup = false
                                updateCloudUploadTask(nextTask.taskId) {
                                    if (!it.stage.isActive) {
                                        it
                                    } else {
                                        markedDup = true
                                        it.copy(
                                            stage = CloudUploadStage.SKIPPED_DUPLICATE,
                                            progress = 1f,
                                            uploadedBytes = actualSize,
                                            errorMessage = null
                                        )
                                    }
                                }
                                if (markedDup) skippedDupCount++
                                return@taskBlock
                            }

                            // 前置容量提示
                            val curSummary = _cloudDiskSummary.value
                            if (curSummary.maxBytes > 0L && curSummary.usedBytes + actualSize > curSummary.maxBytes) {
                                throw IOException("酷狗音乐云盘剩余容量不足，无法上传该文件")
                            }

                            val uploadRes = VipManager.music.uploadUserCloudTrack(
                                openStream = openStream,
                                fileName = nextTask.fileName,
                                extName = nextTask.extName,
                                title = nextTask.title,
                                artist = nextTask.artist,
                                fileSizeBytes = actualSize,
                                durationMs = nextTask.durationMs,
                                bitrateKbps = nextTask.bitrateKbps,
                                autoMatch = true,
                                preComputedMd5AndSize = fileMd5 to actualSize,
                                onProgress = { stage, prog, uploadedBytes, uploadedParts, totalParts ->
                                    updateCloudUploadTask(nextTask.taskId) {
                                        // 忽略已取消或已进入终态的任务进度回写，严防已取消任务跳回 UPLOADING
                                        if (!it.stage.isActive) it
                                        else it.copy(
                                            stage = stage,
                                            progress = prog,
                                            uploadedBytes = uploadedBytes,
                                            uploadedParts = uploadedParts,
                                            totalParts = totalParts
                                        )
                                    }
                                }
                            )
                            // 将原文件内嵌封面同时绑定至 fileMd5 / 服务端返回 hash / hashStd，确保刷新云盘列表后立刻显示封面
                            if (effectiveCoverPath.isNotBlank()) {
                                CloudUploadedCoverStore.copyCoverFileForKeys(
                                    appCtx,
                                    listOf(fileMd5, uploadRes.hash, uploadRes.hashStd),
                                    effectiveCoverPath
                                )
                            }
                            var markedCompleted = false
                            updateCloudUploadTask(nextTask.taskId) {
                                if (!it.stage.isActive) {
                                    it
                                } else {
                                    markedCompleted = true
                                    it.copy(
                                        stage = if (uploadRes.instantUpload) CloudUploadStage.INSTANT_COMPLETED else CloudUploadStage.COMPLETED,
                                        progress = 1f,
                                        uploadedBytes = uploadRes.fileSize,
                                        isInstantUpload = uploadRes.instantUpload,
                                        matchedOfficialTrack = uploadRes.matchedOfficial,
                                        errorMessage = null
                                    )
                                }
                            }
                            if (markedCompleted) {
                                uploadedOkCount++
                                if (uploadRes.instantUpload) instantCount++
                            }
                        } catch (e: CancellationException) {
                            updateCloudUploadTask(nextTask.taskId) {
                                if (it.stage.isActive) it.copy(stage = CloudUploadStage.CANCELLED, errorMessage = "已取消") else it
                            }
                            throw e
                        } catch (e: Exception) {
                            var markedFailed = false
                            updateCloudUploadTask(nextTask.taskId) {
                                if (!it.stage.isActive) {
                                    it
                                } else {
                                    markedFailed = true
                                    it.copy(
                                        stage = CloudUploadStage.FAILED,
                                        errorMessage = e.message ?: "上传失败，请稍后重试"
                                    )
                                }
                            }
                            if (markedFailed) failedCount++
                        }
                    }
                    synchronized(cloudUploadRunnerLock) {
                        cloudUploadCurrentTaskJob = taskJob
                    }
                    try {
                        taskJob.join()
                    } catch (_: CancellationException) {
                        // 单条任务被手动取消时继续执行队列中的其余待上传项
                    } finally {
                        synchronized(cloudUploadRunnerLock) {
                            if (cloudUploadCurrentTaskJob === taskJob) {
                                cloudUploadCurrentTaskJob = null
                            }
                            if (cloudUploadActiveTaskId == nextTask.taskId) {
                                cloudUploadActiveTaskId = null
                            }
                        }
                    }
                }
            } finally {
                synchronized(cloudUploadRunnerLock) {
                    if (cloudUploadRunnerJob === selfRunnerJob) {
                        cloudUploadCurrentTaskJob = null
                        cloudUploadActiveTaskId = null
                        cloudUploadRunnerJob = null
                    }
                }
                val summaryMsg = if (uploadedOkCount > 0 || skippedDupCount > 0 || failedCount > 0) {
                    buildString {
                        append("云盘上传处理完成：")
                        val parts = mutableListOf<String>()
                        if (uploadedOkCount > 0) {
                            val instantSuffix = if (instantCount > 0) "（含极速秒传 $instantCount 首）" else ""
                            parts.add("成功 $uploadedOkCount 首$instantSuffix")
                        }
                        if (skippedDupCount > 0) parts.add("云盘已存在跳过 $skippedDupCount 首")
                        if (failedCount > 0) parts.add("失败 $failedCount 首")
                        append(parts.joinToString("，"))
                    }
                } else null
                // 统一收口至 NonCancellable + Dispatchers.Main：保证 loadCloudDiskImpl 主线程读写 cloudDiskJob 安全、回调必达，
                // 并结合 cloudUploadRunnerLock 二次原子判定是否需重启唯一 Runner，彻底杜绝双 Runner 竞态与 QUEUED 漏跑
                withContext(NonCancellable + Dispatchers.Main) {
                    if (uploadedOkCount > 0 && isSameAccountContext(expectedUid, expectedGen)) {
                        loadCloudDiskImpl(force = true)
                    }
                    if (summaryMsg != null) {
                        onSummary(summaryMsg)
                    }
                    if (viewModelScope.isActive &&
                        isSameAccountContext(expectedUid, expectedGen) &&
                        accountState.value.auth == AuthState.READY &&
                        _cloudUploadTasks.value.any { it.stage == CloudUploadStage.QUEUED }
                    ) {
                        ensureCloudUploadQueueRunning(appCtx, expectedUid, onSummary)
                    }
                }
            }
        }
        cloudUploadRunnerJob = job
        job.start()
    }
}

// ==================== 微风本机听歌排行（近一周 0 / 近一月 2 / 总排行 1 + 歌手榜与头像补全） ====================

internal fun LibraryViewModel.refreshLocalListenRanksInternal(
    uid: String?,
    enrichAvatars: Boolean = true
) {
    // 仅消费 songs 与 totalPlayedMs，显式关闭 includeArtists 避免冷启动与每次切歌白跑 3 次全量歌手拆分聚合排序
    val weekSnap = VipManager.listenStats.queryRank(uid, LocalListenStatsRepository.PERIOD_WEEK, includeArtists = false)
    val monthSnap = VipManager.listenStats.queryRank(uid, LocalListenStatsRepository.PERIOD_MONTH, includeArtists = false)
    val allSnap = VipManager.listenStats.queryRank(uid, LocalListenStatsRepository.PERIOD_ALL, includeArtists = false)
    if (accountState.value.currentId != uid) return
    _listenRankWeek.value = weekSnap.songs
    _listenRankMonth.value = monthSnap.songs
    _listenRankAll.value = allSnap.songs
    _listenRankWeekPlayedMs.value = weekSnap.totalPlayedMs
    _listenRankMonthPlayedMs.value = monthSnap.totalPlayedMs
    _listenRankAllPlayedMs.value = allSnap.totalPlayedMs
    if (enrichAvatars && allSnap.songs.isNotEmpty()) {
        enrichRankArtistAvatarsAsync(allSnap.songs, uid)
    }
}

internal fun LibraryViewModel.loadListenRankImpl(type: Int = 0, force: Boolean = false) {
    val uid = accountState.value.currentId
    viewModelScope.launch(Dispatchers.IO) {
        refreshLocalListenRanksInternal(uid, enrichAvatars = true)
    }
}

internal fun LibraryViewModel.clearLocalListenStatsImpl(onDone: () -> Unit = {}) {
    val uid = accountState.value.currentId
    viewModelScope.launch(Dispatchers.IO) {
        VipManager.listenStats.clear(uid)
        refreshLocalListenRanksInternal(uid, enrichAvatars = false)
        withContext(Dispatchers.Main) { onDone() }
    }
}

internal fun LibraryViewModel.enrichRankArtistAvatarsAsync(items: List<ListenRankItem>, expectedUid: String?) {
    if (items.isEmpty()) return
    // 单飞取消旧任务 + 有界 4 并发批量补全歌手头像，彻底根除冷启动 40~60 次串行搜索风暴
    rankArtistEnrichJob?.cancel()
    rankArtistEnrichJob = viewModelScope.launch(Dispatchers.IO) {
        val currentMap = _rankArtistMetaCache.value.toMutableMap()
        _followedArtists.value.forEach { fa ->
            val norm = fa.name.trim().lowercase().replace(ARTIST_NORM_CLEAN_REGEX, "")
            if (norm.isNotEmpty() && fa.avatarUrl.isNotBlank()) {
                currentMap.putIfAbsent(norm, fa.id to fa.avatarUrl)
            }
        }
        if (currentMap.size != _rankArtistMetaCache.value.size && accountState.value.currentId == expectedUid) {
            _rankArtistMetaCache.value = currentMap.toMap()
        }
        val missingArtists = aggregateArtistListenRank(items, ascending = false)
            .take(20)
            .mapNotNull { artistItem ->
                val norm = artistItem.artistName.trim().lowercase().replace(ARTIST_NORM_CLEAN_REGEX, "")
                if (norm.isEmpty() || currentMap.containsKey(norm)) null else (norm to artistItem)
            }
        if (missingArtists.isEmpty()) return@launch
        for (batch in missingArtists.chunked(4)) {
            if (accountState.value.currentId != expectedUid) break
            val resolvedBatch = coroutineScope {
                batch.map { (norm, artistItem) ->
                    async {
                        val matched = suspendRunCatching {
                            VipManager.music.searchArtists(artistItem.artistName, page = 1, pageSize = 3, allowSongFallback = false)
                        }.getOrDefault(emptyList()).firstOrNull {
                            it.name.contains(artistItem.artistName, ignoreCase = true) ||
                                artistItem.artistName.contains(it.name, ignoreCase = true)
                        }
                        if (matched != null && (matched.avatarUrl.isNotBlank() || matched.id.isNotBlank())) {
                            norm to (matched.id.ifBlank { artistItem.artistId } to matched.avatarUrl.ifBlank { artistItem.avatarUrl })
                        } else null
                    }
                }.awaitAll().filterNotNull()
            }
            if (resolvedBatch.isNotEmpty()) {
                for ((norm, meta) in resolvedBatch) {
                    currentMap[norm] = meta
                }
                if (accountState.value.currentId == expectedUid) {
                    _rankArtistMetaCache.value = currentMap.toMap()
                }
            }
        }
    }
}

// ==================== 本地音乐与歌词目录管理 ====================

internal fun LibraryViewModel.setLocalCloudDefaultTabImpl(tab: com.concept.music.data.model.LocalCloudDefaultTab) {
    VipManager.localMusic.setDefaultTab(tab)
}

internal fun LibraryViewModel.setLocalOnlineLyricFallbackImpl(enabled: Boolean) {
    VipManager.localMusic.setOnlineLyricFallbackEnabled(enabled)
}

internal fun LibraryViewModel.importLocalMusicFolderImpl(
    treeUri: android.net.Uri,
    onResult: (Boolean, String) -> Unit = { _, _ -> }
) {
    viewModelScope.launch {
        val res = VipManager.localMusic.addAndScanMusicFolder(treeUri)
        res.onSuccess { folder ->
            val detail = buildString {
                append("已导入「${folder.displayName}」· 共 ${folder.trackCount} 首")
                if (folder.hiResCount > 0 || folder.losslessCount > 0) {
                    append("（${folder.hiResCount} 首 Hi-Res · ${folder.losslessCount} 首无损）")
                }
            }
            onResult(true, detail)
        }.onFailure { err ->
            onResult(false, err.message ?: "导入音乐文件夹失败")
        }
    }
}

internal fun LibraryViewModel.rescanLocalMusicFolderImpl(
    folderId: String,
    onResult: (Boolean, String) -> Unit = { _, _ -> }
) {
    viewModelScope.launch {
        val res = VipManager.localMusic.rescanFolder(folderId)
        res.onSuccess { folder ->
            onResult(true, "已刷新「${folder.displayName}」· ${folder.trackCount} 首歌曲")
        }.onFailure { err ->
            onResult(false, err.message ?: "重新扫描失败")
        }
    }
}

internal fun LibraryViewModel.rescanAllLocalMusicImpl(onResult: (Boolean, String) -> Unit = { _, _ -> }) {
    viewModelScope.launch {
        val res = VipManager.localMusic.rescanAllFolders()
        res.onSuccess { total ->
            onResult(true, "扫描完成 · 共识别 $total 首本地歌曲")
        }.onFailure { err ->
            onResult(false, err.message ?: "扫描本地曲库失败")
        }
    }
}

internal fun LibraryViewModel.removeLocalMusicFolderImpl(
    folderId: String,
    onResult: (String) -> Unit = {}
) {
    viewModelScope.launch {
        VipManager.localMusic.removeMusicFolder(folderId)
        onResult("已移除该本地音乐目录（不会删除手机原文件）")
    }
}

internal fun LibraryViewModel.removeLocalTrackImpl(
    trackId: String,
    onResult: (String) -> Unit = {}
) {
    viewModelScope.launch {
        VipManager.localMusic.removeTrack(trackId)
        onResult("已从本地曲库列表移除")
    }
}

internal fun LibraryViewModel.removeLocalTracksBatchImpl(
    trackIds: Collection<String>,
    onResult: (String) -> Unit = {}
) {
    if (trackIds.isEmpty()) return
    viewModelScope.launch {
        val removed = VipManager.localMusic.removeTracksBatch(trackIds)
        val count = if (removed > 0) removed else trackIds.size
        onResult("已从本地曲库列表移除 $count 首歌曲（未删除原文件）")
    }
}

internal fun LibraryViewModel.importLocalLyricFolderImpl(
    treeUri: android.net.Uri,
    onResult: (Boolean, String) -> Unit = { _, _ -> }
) {
    viewModelScope.launch {
        val res = VipManager.localMusic.addLyricFolder(treeUri)
        res.onSuccess { folder ->
            VipManager.lyric.clearCache()
            onResult(true, "已导入歌词目录「${folder.displayName}」· 索引 ${folder.lyricFileCount} 份歌词")
        }.onFailure { err ->
            onResult(false, err.message ?: "导入歌词目录失败")
        }
    }
}

internal fun LibraryViewModel.removeLocalLyricFolderImpl(
    folderId: String,
    onResult: (String) -> Unit = {}
) {
    viewModelScope.launch {
        VipManager.localMusic.removeLyricFolder(folderId)
        VipManager.lyric.clearCache()
        onResult("已移除独立歌词目录")
    }
}

internal fun LibraryViewModel.bindLocalLyricToSongImpl(
    songId: String,
    lyricUri: android.net.Uri,
    onResult: (Boolean, String) -> Unit = { _, _ -> }
) {
    viewModelScope.launch {
        val ok = VipManager.localMusic.bindManualLyricToTrack(songId, lyricUri)
        if (ok) {
            VipManager.lyric.invalidateSongCache(songId)
            onResult(true, "已为该歌曲绑定独立歌词")
        } else {
            onResult(false, "绑定独立歌词失败，请确认权限已开启")
        }
    }
}
