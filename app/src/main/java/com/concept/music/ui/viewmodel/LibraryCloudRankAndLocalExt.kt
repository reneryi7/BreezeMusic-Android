package com.concept.music.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.concept.music.data.kugou.*
import com.concept.music.data.model.AlbumItem
import com.concept.music.data.model.ArtistListenRankItem
import com.concept.music.data.model.BlacklistEntry
import com.concept.music.data.model.CloudDiskSummary
import com.concept.music.data.model.CloudSongItem
import com.concept.music.data.model.FollowedArtist
import com.concept.music.data.model.ListenRankItem
import com.concept.music.data.model.LoginDeviceItem
import com.concept.music.data.model.Playlist
import com.concept.music.data.model.PurchasedAlbumItem
import com.concept.music.data.model.PurchasedSongItem
import com.concept.music.data.model.Song
import com.concept.music.data.model.UserGradeInfo
import com.concept.music.data.model.UserListeningPreference
import com.concept.music.data.repository.LocalListenStatsRepository
import com.concept.music.data.repository.LocalPlaylistRepository
import com.concept.music.data.repository.deduplicateAndMergeSongs
import com.concept.music.data.repository.isSameMusicTrack
import com.concept.music.data.vip.ListeningGradeManager
import com.concept.music.data.vip.VipManager
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionType
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.MutableStateFlow

import com.concept.music.data.repository.SongIdentityIndex

private val ARTIST_NORM_CLEAN_REGEX = Regex("[.\\s·]+")

// ==================== 个人音乐云盘（本地秒开 + 无上限全量流式加载 + 后台静默补封面 + 云端真删） ====================

internal fun LibraryViewModel.scheduleCloudDiskCoverEnrichment(uid: String?, items: List<CloudSongItem>) {
    if (items.none { it.coverUrl.isBlank() }) return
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
                    if (patch != null && (item.coverUrl.isBlank() || item.album.isBlank())) {
                        changed = true
                        item.copy(
                            coverUrl = item.coverUrl.ifBlank { patch.first },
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
            _cloudDiskSummary.value = cached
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
                    _cloudDiskSummary.value = partial
                }
            }
        }.onSuccess { full ->
            if (accountState.value.currentId == uid) {
                _cloudDiskSummary.value = full
                VipManager.discoverCache.saveCloudDiskSummary(uid, full)
                scheduleCloudDiskCoverEnrichment(uid, full.songs)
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
            _cloudDiskSummary.value = cached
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
                        _cloudDiskSummary.value = partial
                        _cloudDiskLoading.value = false
                        _cloudDiskLoadingMore.value = partial.hasMore
                    }
                }
            }
            if (accountState.value.currentId == uid) {
                result.onSuccess { full ->
                    _cloudDiskSummary.value = full
                    _cloudDiskError.value = null
                    VipManager.discoverCache.saveCloudDiskSummary(uid, full)
                    scheduleCloudDiskCoverEnrichment(uid, full.songs)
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
    val validItems = items.filter { it.kvId > 0L }
    if (validItems.isEmpty()) {
        onResult(false, "所选云盘曲目缺少有效云端文件 ID")
        return
    }
    val uid = accountState.value.currentId
    viewModelScope.launch(Dispatchers.IO) {
        _cloudDiskDeleting.value = true
        try {
            val result = suspendRunCatching { VipManager.music.deleteUserCloudSongs(validItems) }
            val ok = result.getOrDefault(false)
            if (ok && accountState.value.currentId == uid) {
                val deletedKvIds = validItems.map { it.kvId }.toHashSet()
                val deletedBytes = validItems.sumOf { it.fileSize }
                val cur = _cloudDiskSummary.value
                val remaining = cur.songs.filterNot { it.kvId in deletedKvIds }
                val updatedSummary = cur.copy(
                    songs = remaining,
                    totalCount = remaining.size,
                    usedBytes = (cur.usedBytes - deletedBytes).coerceAtLeast(0L)
                )
                _cloudDiskSummary.value = updatedSummary
                VipManager.discoverCache.saveCloudDiskSummary(uid, updatedSummary)
                // 后台静默向酷狗云端复核一次最新容量，确保容量读数准确
                launch {
                    suspendRunCatching {
                        VipManager.music.fetchUserCloudDisk(page = 1, pageSize = 20, enrichMetadata = false)
                    }.onSuccess { verified ->
                        if (accountState.value.currentId == uid) {
                            val next = _cloudDiskSummary.value.copy(
                                usedBytes = if (verified.usedBytes > 0L) verified.usedBytes else _cloudDiskSummary.value.usedBytes,
                                maxBytes = if (verified.maxBytes > 0L) verified.maxBytes else _cloudDiskSummary.value.maxBytes
                            )
                            _cloudDiskSummary.value = next
                            VipManager.discoverCache.saveCloudDiskSummary(uid, next)
                        }
                    }
                }
            }
            val errMsg = result.exceptionOrNull()?.message
            withContext(Dispatchers.Main) {
                onResult(
                    ok,
                    if (ok) "已同步从酷狗云盘移除 ${validItems.size} 首歌曲"
                    else (errMsg ?: "删除云盘文件失败，请检查网络后重试")
                )
            }
        } finally {
            if (accountState.value.currentId == uid) {
                _cloudDiskDeleting.value = false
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
