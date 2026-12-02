package com.concept.music.ui.viewmodel

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.concept.music.data.kugou.*
import com.concept.music.data.model.AlbumItem
import com.concept.music.data.model.ArtistListenRankItem
import com.concept.music.data.model.BlacklistEntry
import com.concept.music.data.model.CloudDiskSummary
import com.concept.music.data.model.CloudSongItem
import com.concept.music.data.model.CloudUploadStage
import com.concept.music.data.model.CloudUploadTaskItem
import com.concept.music.data.model.FollowedArtist
import com.concept.music.data.model.ListenRankItem
import com.concept.music.data.model.LocalAudioTrack
import com.concept.music.data.model.LoginDeviceItem
import com.concept.music.data.model.Playlist
import com.concept.music.data.model.PurchasedAlbumItem
import com.concept.music.data.model.PurchasedSongItem
import com.concept.music.data.model.Song
import com.concept.music.data.model.UserGradeInfo
import com.concept.music.data.model.UserListeningPreference
import com.concept.music.data.model.stripKnownAudioFileExtension
import com.concept.music.data.repository.LocalListenStatsRepository
import com.concept.music.data.repository.LocalPlaylistRepository
import com.concept.music.data.repository.deduplicateAndMergeSongs
import com.concept.music.data.repository.isSameMusicTrack
import com.concept.music.data.vip.ListeningGradeManager
import com.concept.music.data.vip.VipManager
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionType
import com.concept.music.service.LocalAudioMetadataParser
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.io.IOException
import java.util.Locale

import com.concept.music.data.repository.SongIdentityIndex

private val ARTIST_NORM_CLEAN_REGEX = Regex("[.\\s·]+")

// ==================== 个人音乐云盘（本地秒开 + 无上限全量流式加载 + 后台静默补封面 + 云端真删） ====================

private fun sanitizeAndOverlayLocalUploadedCovers(summary: CloudDiskSummary): CloudDiskSummary {
    val appCtx = VipManager.appContext
    val localTracksSnapshot = runCatching { VipManager.localMusic.tracks.value }.getOrDefault(emptyList())
    val updatedSongs = summary.songs.map { item ->
        val validExisting = item.coverUrl.takeIf { isValidCloudCoverUrl(it) }.orEmpty()
        if (validExisting.isNotBlank()) {
            if (validExisting == item.coverUrl) item else item.copy(coverUrl = validExisting)
        } else {
            val persistedLocalCover = CloudUploadedCoverStore.resolveCoverUriForHash(appCtx, item.hash)
            val matchedLibraryCover = if (persistedLocalCover.isBlank() && localTracksSnapshot.isNotEmpty()) {
                val tKey = item.title.trim().lowercase(Locale.ROOT)
                val aKey = item.artist.trim().takeIf { it != "云盘曲目" && it != "未知歌手" }?.lowercase(Locale.ROOT).orEmpty()
                localTracksSnapshot.firstOrNull { lt ->
                    lt.coverModelUrl.isNotBlank() &&
                        lt.title.trim().equals(tKey, ignoreCase = true) &&
                        (aKey.isBlank() || lt.artist.trim().equals(aKey, ignoreCase = true))
                }?.coverModelUrl.orEmpty()
            } else ""
            val resolved = persistedLocalCover.ifBlank { matchedLibraryCover }
            if (resolved != item.coverUrl) item.copy(coverUrl = resolved) else item
        }
    }
    return if (updatedSongs == summary.songs) summary else summary.copy(songs = updatedSongs)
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

internal fun LibraryViewModel.preloadCloudDiskSummarySilentlyImpl() {
    if (accountState.value.auth != AuthState.READY) return
    val uid = accountState.value.currentId
    // 先尝试从磁盘缓存秒读全量云盘摘要，使「我的」页瞬间显示准确总数
    if (_cloudDiskSummary.value.songs.isEmpty()) {
        val cached = VipManager.discoverCache.getCloudDiskSummary(uid)
        if (cached != null && cached.songs.isNotEmpty()) {
            _cloudDiskSummary.value = sanitizeAndOverlayLocalUploadedCovers(cached)
        }
    }
    if (_cloudDiskLoading.value) return
    viewModelScope.launch(Dispatchers.IO) {
        delay(360L)
        if (accountState.value.currentId != uid || accountState.value.auth != AuthState.READY) return@launch
        if (_cloudDiskLoading.value) return@launch
        suspendRunCatching {
            VipManager.music.fetchAllUserCloudDisk(pageSize = 100, enrichMetadata = true) { partial ->
                if (accountState.value.currentId == uid) {
                    _cloudDiskSummary.value = sanitizeAndOverlayLocalUploadedCovers(partial)
                }
            }
        }.onSuccess { full ->
            if (accountState.value.currentId == uid) {
                val overlaid = sanitizeAndOverlayLocalUploadedCovers(full)
                _cloudDiskSummary.value = overlaid
                VipManager.discoverCache.saveCloudDiskSummary(uid, overlaid)
                scheduleCloudDiskCoverEnrichment(uid, overlaid.songs)
            }
        }
    }
}

internal fun LibraryViewModel.loadCloudDiskImpl(force: Boolean = false) {
    if (accountState.value.auth != AuthState.READY) return
    val uid = accountState.value.currentId
    if (_cloudDiskSummary.value.songs.isEmpty()) {
        val cached = VipManager.discoverCache.getCloudDiskSummary(uid)
        if (cached != null && cached.songs.isNotEmpty()) {
            val overlaidCached = sanitizeAndOverlayLocalUploadedCovers(cached)
            _cloudDiskSummary.value = overlaidCached
            if (!force && !overlaidCached.hasMore && overlaidCached.songs.any { !isValidCloudCoverUrl(it.coverUrl) }) {
                scheduleCloudDiskCoverEnrichment(uid, overlaidCached.songs)
            }
        }
    }
    if (!force && _cloudDiskSummary.value.songs.isNotEmpty() && !_cloudDiskSummary.value.hasMore) return
    if (_cloudDiskLoading.value && !force) return
    cloudDiskJob?.cancel()
    cloudDiskCoverFillJob?.cancel()
    cloudDiskJob = viewModelScope.launch(Dispatchers.IO) {
        val hadCached = _cloudDiskSummary.value.songs.isNotEmpty()
        _cloudDiskLoading.value = !hadCached || force
        _cloudDiskLoadingMore.value = hadCached && !force
        _cloudDiskError.value = null
        try {
            val result = suspendRunCatching {
                VipManager.music.fetchAllUserCloudDisk(pageSize = 100, enrichMetadata = true) { partial ->
                    if (accountState.value.currentId == uid) {
                        _cloudDiskSummary.value = sanitizeAndOverlayLocalUploadedCovers(partial)
                        _cloudDiskLoading.value = false
                        _cloudDiskLoadingMore.value = partial.hasMore
                    }
                }
            }
            if (accountState.value.currentId == uid) {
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
            if (accountState.value.currentId == uid) {
                _cloudDiskLoading.value = false
                _cloudDiskLoadingMore.value = false
            }
        }
    }
}

internal fun LibraryViewModel.loadMoreCloudDiskImpl() {
    // 已升级为自动无上限全量流式加载；若仍有残留未同步完状态则平滑续拉
    if (_cloudDiskSummary.value.hasMore && !_cloudDiskLoading.value && !_cloudDiskLoadingMore.value) {
        loadCloudDisk(force = true)
    }
}

internal fun LibraryViewModel.deleteCloudSongImpl(
    item: CloudSongItem,
    onResult: (Boolean, String) -> Unit = { _, _ -> }
) {
    deleteCloudSongsBatch(listOf(item)) { ok, msg ->
        onResult(ok, if (ok) "已从酷狗云盘永久删除《${item.title}》" else msg)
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
    val uid = accountState.value.currentId
    viewModelScope.launch(Dispatchers.IO) {
        _cloudDiskDeleting.value = true
        try {
            val result = suspendRunCatching { VipManager.music.deleteUserCloudSongsBatchDetailed(validItems) }
            val detail = result.getOrNull()
            val deletedKvIds = detail?.deletedKvIds.orEmpty()
            val failedCount = detail?.failedKvIds?.size ?: validItems.size
            val ok = deletedKvIds.isNotEmpty()
            if (ok && accountState.value.currentId == uid) {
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
                        if (accountState.value.currentId == uid) {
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
            withContext(Dispatchers.Main) {
                onResult(detail?.allSucceeded == true, feedback)
            }
        } finally {
            if (accountState.value.currentId == uid) {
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
        _cloudUploadTasks.update { prepared + it.take(40) }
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
    _cloudUploadTasks.update { prepared + it.take(40) }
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
    if (cloudUploadActiveTaskId == taskId) {
        cloudUploadCurrentTaskJob?.cancel()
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
    cloudUploadCurrentTaskJob?.cancel()
    cloudUploadRunnerJob?.cancel()
    cloudUploadActiveTaskId = null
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
    if (cloudUploadRunnerJob?.isActive == true) return
    cloudUploadRunnerJob = viewModelScope.launch(Dispatchers.IO) {
        var uploadedOkCount = 0
        var instantCount = 0
        var skippedDupCount = 0
        var failedCount = 0

        try {
            while (isActive && accountState.value.currentId == expectedUid && accountState.value.auth == AuthState.READY) {
                val nextTask = _cloudUploadTasks.value
                    .filter { it.stage == CloudUploadStage.QUEUED }
                    .minByOrNull { it.createdAtMs }
                    ?: break

                cloudUploadActiveTaskId = nextTask.taskId
                val taskJob = launch taskBlock@{
                    val uri = runCatching { Uri.parse(nextTask.sourceUri) }.getOrNull()
                    if (uri == null) {
                        updateCloudUploadTask(nextTask.taskId) {
                            it.copy(stage = CloudUploadStage.FAILED, errorMessage = "音频文件 URI 无效")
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
                            it.copy(stage = CloudUploadStage.HASHING, progress = 0.03f, errorMessage = null)
                        }
                        val (fileMd5, actualSize) = computeStreamMd5AndSize(openStream) { hashed ->
                            val frac = if (nextTask.fileSizeBytes > 0L) {
                                (hashed.toFloat() / nextTask.fileSizeBytes.toFloat()).coerceIn(0f, 1f)
                            } else 0.5f
                            updateCloudUploadTask(nextTask.taskId) {
                                it.copy(progress = 0.03f + frac * 0.07f)
                            }
                        }
                        if (actualSize <= 0L) {
                            throw IOException("所选音频文件大小为 0，无法上传")
                        }
                        updateCloudUploadTask(nextTask.taskId) { it.copy(fileSizeBytes = actualSize) }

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
                                updateCloudUploadTask(nextTask.taskId) { it.copy(localCoverFilePath = effectiveCoverPath) }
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
                            updateCloudUploadTask(nextTask.taskId) {
                                it.copy(
                                    stage = CloudUploadStage.SKIPPED_DUPLICATE,
                                    progress = 1f,
                                    uploadedBytes = actualSize,
                                    errorMessage = null
                                )
                            }
                            skippedDupCount++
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
                                    it.copy(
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
                        updateCloudUploadTask(nextTask.taskId) {
                            it.copy(
                                stage = if (uploadRes.instantUpload) CloudUploadStage.INSTANT_COMPLETED else CloudUploadStage.COMPLETED,
                                progress = 1f,
                                uploadedBytes = uploadRes.fileSize,
                                isInstantUpload = uploadRes.instantUpload,
                                matchedOfficialTrack = uploadRes.matchedOfficial,
                                errorMessage = null
                            )
                        }
                        uploadedOkCount++
                        if (uploadRes.instantUpload) instantCount++
                    } catch (e: CancellationException) {
                        updateCloudUploadTask(nextTask.taskId) {
                            if (it.stage.isActive) it.copy(stage = CloudUploadStage.CANCELLED, errorMessage = "已取消") else it
                        }
                        throw e
                    } catch (e: Exception) {
                        updateCloudUploadTask(nextTask.taskId) {
                            it.copy(
                                stage = CloudUploadStage.FAILED,
                                errorMessage = e.message ?: "上传失败，请稍后重试"
                            )
                        }
                        failedCount++
                    }
                }
                cloudUploadCurrentTaskJob = taskJob
                try {
                    taskJob.join()
                } catch (_: CancellationException) {
                    // 单条任务被手动取消时继续执行队列中的其余待上传项
                } finally {
                    cloudUploadCurrentTaskJob = null
                    cloudUploadActiveTaskId = null
                }
            }
        } finally {
            cloudUploadCurrentTaskJob = null
            cloudUploadActiveTaskId = null
            if (uploadedOkCount > 0 && accountState.value.currentId == expectedUid) {
                loadCloudDiskImpl(force = true)
            }
            if (uploadedOkCount > 0 || skippedDupCount > 0 || failedCount > 0) {
                val summaryMsg = buildString {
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
                withContext(Dispatchers.Main) { onSummary(summaryMsg) }
            }
        }
    }
}

// ==================== 微风本机听歌排行（近一周 0 / 近一月 2 / 总排行 1 + 歌手榜与头像补全） ====================

internal fun LibraryViewModel.refreshLocalListenRanksInternal(uid: String?) {
    val weekSnap = VipManager.listenStats.queryRank(uid, LocalListenStatsRepository.PERIOD_WEEK)
    val monthSnap = VipManager.listenStats.queryRank(uid, LocalListenStatsRepository.PERIOD_MONTH)
    val allSnap = VipManager.listenStats.queryRank(uid, LocalListenStatsRepository.PERIOD_ALL)
    if (accountState.value.currentId != uid) return
    _listenRankWeek.value = weekSnap.songs
    _listenRankMonth.value = monthSnap.songs
    _listenRankAll.value = allSnap.songs
    _listenRankWeekArtists.value = weekSnap.artists
    _listenRankMonthArtists.value = monthSnap.artists
    _listenRankAllArtists.value = allSnap.artists
    _listenRankWeekPlayedMs.value = weekSnap.totalPlayedMs
    _listenRankMonthPlayedMs.value = monthSnap.totalPlayedMs
    _listenRankAllPlayedMs.value = allSnap.totalPlayedMs
    _listenRankError.value = null
    if (allSnap.songs.isNotEmpty()) {
        enrichRankArtistAvatarsAsync(allSnap.songs, uid)
    }
}

internal fun LibraryViewModel.loadListenRankImpl(type: Int = 0, force: Boolean = false) {
    val uid = accountState.value.currentId
    viewModelScope.launch(Dispatchers.IO) {
        refreshLocalListenRanksInternal(uid)
    }
}

internal fun LibraryViewModel.clearLocalListenStatsImpl(onDone: () -> Unit = {}) {
    val uid = accountState.value.currentId
    viewModelScope.launch(Dispatchers.IO) {
        VipManager.listenStats.clear(uid)
        refreshLocalListenRanksInternal(uid)
        withContext(Dispatchers.Main) { onDone() }
    }
}

internal fun LibraryViewModel.enrichRankArtistAvatarsAsync(items: List<ListenRankItem>, expectedUid: String?) {
    if (items.isEmpty()) return
    viewModelScope.launch(Dispatchers.IO) {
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
        val topArtists = aggregateArtistListenRank(items, ascending = false).take(20)
        for (artistItem in topArtists) {
            if (accountState.value.currentId != expectedUid) break
            val norm = artistItem.artistName.trim().lowercase().replace(ARTIST_NORM_CLEAN_REGEX, "")
            if (norm.isEmpty() || currentMap.containsKey(norm)) continue
            val matched = suspendRunCatching {
                VipManager.music.searchArtists(artistItem.artistName, page = 1, pageSize = 3, allowSongFallback = false)
            }.getOrDefault(emptyList()).firstOrNull {
                it.name.contains(artistItem.artistName, ignoreCase = true) ||
                    artistItem.artistName.contains(it.name, ignoreCase = true)
            }
            if (matched != null && (matched.avatarUrl.isNotBlank() || matched.id.isNotBlank())) {
                currentMap[norm] = matched.id.ifBlank { artistItem.artistId } to matched.avatarUrl.ifBlank { artistItem.avatarUrl }
                if (accountState.value.currentId == expectedUid) {
                    _rankArtistMetaCache.value = currentMap.toMap()
                }
            }
            delay(90L)
        }
    }
}

// ==================== Tier 2 #9: 听歌偏好与内容黑名单 ====================

internal fun LibraryViewModel.loadListeningPreferenceAndBlacklistImpl() {
    if (accountState.value.auth != AuthState.READY) return
    val uid = accountState.value.currentId
    preferenceJob?.cancel()
    preferenceJob = viewModelScope.launch(Dispatchers.IO) {
        _preferenceLoading.value = true
        _preferenceError.value = null
        var anyFailed = false
        try {
            supervisorScope {
                val prefJob = launch {
                    suspendRunCatching { VipManager.music.fetchUserListeningPreference() }
                        .onSuccess { pref ->
                            if (accountState.value.currentId == uid && pref != null) {
                                _listeningPreference.value = pref
                            }
                        }
                        .onFailure { anyFailed = true }
                }
                val songBlackJob = launch {
                    suspendRunCatching { VipManager.music.fetchContentBlacklist("song") }
                        .onSuccess { songs ->
                            if (accountState.value.currentId == uid) {
                                _blacklistedSongs.value = songs
                            }
                        }
                        .onFailure { anyFailed = true }
                }
                val singerBlackJob = launch {
                    suspendRunCatching { VipManager.music.fetchContentBlacklist("singer") }
                        .onSuccess { singers ->
                            if (accountState.value.currentId == uid) {
                                _blacklistedSingers.value = singers
                            }
                        }
                        .onFailure { anyFailed = true }
                }
                prefJob.join()
                songBlackJob.join()
                singerBlackJob.join()
            }
            if (accountState.value.currentId == uid) {
                LocalBlacklistFilter.syncFromEntries(_blacklistedSongs.value, _blacklistedSingers.value)
                if (anyFailed && _listeningPreference.value == null &&
                    _blacklistedSongs.value.isEmpty() && _blacklistedSingers.value.isEmpty()
                ) {
                    _preferenceError.value = "加载偏好与屏蔽名单失败，请检查网络后重试"
                }
            }
        } finally {
            if (accountState.value.currentId == uid) {
                _preferenceLoading.value = false
            }
        }
    }
}

internal fun LibraryViewModel.updateListeningModeImpl(
    mode: Int,
    onResult: (Boolean, String) -> Unit = { _, _ -> }
) {
    if (accountState.value.auth != AuthState.READY) {
        onResult(false, "请先登录酷狗账号")
        return
    }
    val uid = accountState.value.currentId
    viewModelScope.launch(Dispatchers.IO) {
        val result = suspendRunCatching { VipManager.music.updateUserListeningPreference(mode = mode) }
        val ok = result.getOrDefault(false)
        if (ok && accountState.value.currentId == uid) {
            _listeningPreference.value = (_listeningPreference.value ?: UserListeningPreference()).copy(mode = mode)
        }
        val errMsg = result.exceptionOrNull()?.message
        withContext(Dispatchers.Main) {
            onResult(ok, if (ok) "推荐听歌偏好已同步云端" else (errMsg ?: "更新推荐偏好失败，请稍后重试"))
        }
    }
}

internal fun LibraryViewModel.blockSongInRecommendationsImpl(
    song: Song,
    onResult: (Boolean, String) -> Unit = { _, _ -> }
) {
    if (accountState.value.auth != AuthState.READY) {
        onResult(false, "请先登录酷狗账号后再屏蔽推荐内容")
        return
    }
    // 与酷狗黑名单协议保持一致：优先使用小写 hash 作为 song_k，mixSongId 放在 v.m
    val key = song.hash.ifBlank { song.mixSongId }.trim().lowercase()
    if (key.isBlank()) {
        onResult(false, "当前歌曲缺少标识，无法屏蔽")
        return
    }
    val uid = accountState.value.currentId
    viewModelScope.launch(Dispatchers.IO) {
        val result = suspendRunCatching {
            VipManager.music.editContentBlacklist(
                label = "song",
                key = key,
                name = "${song.artist} - ${song.title}",
                mixSongId = song.mixSongId,
                isDelete = false
            )
        }
        val ok = result.getOrDefault(false)
        if (ok && accountState.value.currentId == uid) {
            val entry = BlacklistEntry(
                key = key,
                label = "song",
                name = "${song.artist} - ${song.title}",
                mixSongId = song.mixSongId,
                addedAtSec = System.currentTimeMillis() / 1000L
            )
            LocalBlacklistFilter.addSong(song)
            _blacklistedSongs.value = (listOf(entry) + _blacklistedSongs.value).distinctBy { it.key.lowercase() }
        }
        val errMsg = result.exceptionOrNull()?.message
        withContext(Dispatchers.Main) {
            onResult(ok, if (ok) "已屏蔽《${song.title}》，后续将减少推荐" else (errMsg ?: "屏蔽失败，请稍后重试"))
        }
    }
}

internal fun LibraryViewModel.blockArtistInRecommendationsImpl(
    artistId: String,
    artistName: String,
    onResult: (Boolean, String) -> Unit = { _, _ -> }
) {
    if (accountState.value.auth != AuthState.READY) {
        onResult(false, "请先登录酷狗账号后再屏蔽推荐歌手")
        return
    }
    val cleanName = artistName.split("、", "/", ",", "&").firstOrNull()?.trim().orEmpty().ifBlank { artistName.trim() }
    val key = artistId.trim().ifBlank { cleanName }
    if (key.isBlank()) {
        onResult(false, "当前歌手缺少标识，无法屏蔽")
        return
    }
    val uid = accountState.value.currentId
    viewModelScope.launch(Dispatchers.IO) {
        val result = suspendRunCatching {
            VipManager.music.editContentBlacklist(
                label = "singer",
                key = key,
                name = cleanName.ifBlank { key },
                isDelete = false
            )
        }
        val ok = result.getOrDefault(false)
        if (ok && accountState.value.currentId == uid) {
            val entry = BlacklistEntry(
                key = key,
                label = "singer",
                name = cleanName.ifBlank { key },
                addedAtSec = System.currentTimeMillis() / 1000L
            )
            LocalBlacklistFilter.addArtist(artistId = key, artistName = cleanName)
            _blacklistedSingers.value = (listOf(entry) + _blacklistedSingers.value).distinctBy { it.key }
        }
        val errMsg = result.exceptionOrNull()?.message
        withContext(Dispatchers.Main) {
            onResult(ok, if (ok) "已屏蔽歌手「${cleanName.ifBlank { key }}」，后续将减少推荐" else (errMsg ?: "屏蔽歌手失败，请稍后重试"))
        }
    }
}

internal fun LibraryViewModel.removeFromBlacklistImpl(
    entry: BlacklistEntry,
    onResult: (Boolean, String) -> Unit = { _, _ -> }
) {
    if (accountState.value.auth != AuthState.READY) {
        onResult(false, "请先登录酷狗账号")
        return
    }
    val uid = accountState.value.currentId
    viewModelScope.launch(Dispatchers.IO) {
        val result = suspendRunCatching {
            VipManager.music.editContentBlacklist(
                label = entry.label,
                key = entry.key,
                name = entry.name,
                mixSongId = entry.mixSongId,
                isDelete = true
            )
        }
        val ok = result.getOrDefault(false)
        if (ok && accountState.value.currentId == uid) {
            if (entry.label == "singer") {
                LocalBlacklistFilter.removeArtistEntry(entry)
                _blacklistedSingers.value = _blacklistedSingers.value.filterNot { it.key == entry.key }
            } else {
                LocalBlacklistFilter.removeSongEntry(entry)
                _blacklistedSongs.value = _blacklistedSongs.value.filterNot { it.key.equals(entry.key, ignoreCase = true) }
            }
        }
        val errMsg = result.exceptionOrNull()?.message
        withContext(Dispatchers.Main) {
            onResult(ok, if (ok) "已移出屏蔽名单" else (errMsg ?: "移除失败，请稍后重试"))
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
        trackIds.forEach { id ->
            VipManager.localMusic.removeTrack(id)
        }
        onResult("已从本地曲库列表移除 ${trackIds.size} 首歌曲（未删除原文件）")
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
