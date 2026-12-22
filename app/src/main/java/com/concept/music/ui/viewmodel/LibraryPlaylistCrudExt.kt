package com.concept.music.ui.viewmodel

import androidx.lifecycle.viewModelScope
import com.concept.music.data.kugou.*
import com.concept.music.data.model.Playlist
import com.concept.music.data.model.Song
import com.concept.music.data.vip.VipManager
import kotlinx.coroutines.*

/**
 * 新建纯本地音乐歌单（绝不同步歌单名与曲目至酷狗云端，离线/未登录亦可使用）
 */
internal fun LibraryViewModel.createLocalOnlyPlaylistImpl(
    name: String,
    initialSongs: List<Song> = emptyList(),
    onCreatedPlaylist: ((Playlist?) -> Unit)? = null,
    onResult: (Boolean, String) -> Unit = { _, _ -> }
) {
    val trimmed = name.trim()
    if (trimmed.isBlank()) {
        onCreatedPlaylist?.invoke(null)
        onResult(false, "歌单名称不能为空")
        return
    }
    viewModelScope.launch {
        val created = withContext(Dispatchers.IO) {
            VipManager.localPlaylists.createLocalPlaylist(
                title = trimmed,
                initialSongs = initialSongs
            )
        }
        refreshMergedPlaylistsFromLocalStore()
        onCreatedPlaylist?.invoke(created)
        val msg = if (created.trackCount > 0) {
            "已新建本地歌单「${created.title}」并加入 ${created.trackCount} 首歌曲（仅本机保存）"
        } else {
            "已新建本地歌单「${created.title}」（仅本机保存）"
        }
        onResult(true, msg)
    }
}

private fun resolvePlaylistSongCacheKeys(
    playlist: Playlist,
    activeSection: String
): Set<String> {
    val keys = LinkedHashSet<String>()
    playlist.id.trim().takeIf { it.isNotEmpty() }?.let(keys::add)
    playlist.globalCollectionId.trim().takeIf { it.isNotEmpty() }?.let(keys::add)
    playlist.listCreateGid.trim().takeIf { it.isNotEmpty() }?.let(keys::add)
    playlist.specialId.trim().takeIf { it.isNotEmpty() && it != "0" }?.let(keys::add)
    playlist.listId.takeIf { it > 0L }?.toString()?.let(keys::add)
    val effListId = playlist.resolveEffectiveListId()
    if (effListId > 0L) keys.add(effListId.toString())
    if (activeSection.startsWith("歌单:")) {
        val activeId = activeSection.removePrefix("歌单:").trim()
        if (activeId.isNotEmpty() && playlist.matchesIdentifier(activeId)) {
            keys.add(activeId)
        }
    }
    return keys
}

private fun LibraryViewModel.isViewingPlaylistId(playlistId: Long): Boolean {
    val section = _librarySection.value
    if (!section.startsWith("歌单:")) return false
    val activeId = section.removePrefix("歌单:").trim()
    if (activeId == playlistId.toString()) return true
    val matched = latestCloudPlaylists.firstOrNull {
        !it.isPureLocalPlaylist && (it.listId == playlistId || it.resolveEffectiveListId() == playlistId)
    }
    return matched != null && matched.matchesIdentifier(activeId)
}

internal fun LibraryViewModel.createPlaylistImpl(
    name: String,
    onCreatedPlaylist: ((Playlist?) -> Unit)? = null,
    onResult: (Boolean, String) -> Unit = { _, _ -> }
) {
    val trimmed = name.trim()
    if (trimmed.isBlank()) {
        onCreatedPlaylist?.invoke(null)
        onResult(false, "歌单名称不能为空")
        return
    }
    val uid = accountState.value.currentId
    val gen = accountGeneration.get()
    if (uid == null) {
        onCreatedPlaylist?.invoke(null)
        onResult(false, "请先登录酷狗账号")
        return
    }
    viewModelScope.launch {
        val success = suspendRunCatching { VipManager.music.createPlaylist(trimmed) }.getOrDefault(false)
        if (!isSameAccountContext(uid, gen)) {
            onCreatedPlaylist?.invoke(null)
            return@launch
        }
        if (success) {
            val updatedLists = suspendRunCatching { VipManager.music.userPlaylists() }.getOrDefault(emptyList())
            if (!isSameAccountContext(uid, gen)) {
                onCreatedPlaylist?.invoke(null)
                return@launch
            }
            if (updatedLists.isNotEmpty()) {
                publishCloudPlaylists(uid, updatedLists, persistToCache = true)
            } else {
                loadMusicLibrary()
            }
            val created = latestCloudPlaylists.firstOrNull { it.isCreatedByMe && it.title == trimmed }
                ?: latestCloudPlaylists.firstOrNull { it.isCreatedByMe && !it.isLiked }
            onCreatedPlaylist?.invoke(created)
            onResult(true, "新建歌单成功")
        } else {
            onCreatedPlaylist?.invoke(null)
            onResult(false, "新建歌单失败，请稍后重试")
        }
    }
}

internal fun LibraryViewModel.collectPlaylistImpl(playlist: Playlist, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
    if (accountState.value.auth != AuthState.READY) {
        onResult(false, "请先登录酷狗账号")
        return
    }
    val uid = accountState.value.currentId
    val gen = accountGeneration.get()
    val prevCloud = latestCloudPlaylists
    val optimisticPl = playlist.copy(
        isFavorite = true,
        isCreatedByMe = false,
        trackCount = if (playlist.trackCount > 0) playlist.trackCount else _librarySongs.value.size
    )
    VipManager.music.cacheCollectedPlaylistMeta(optimisticPl)
    // 乐观即时更新：点击收藏瞬间切换为「已收藏」状态，且绝不清空当前详情页正在展示的歌曲列表 _librarySongs
    val hadMatch = prevCloud.any { it.isSamePlaylistAs(optimisticPl) }
    val optimisticCloud = if (hadMatch) {
        prevCloud.map { existing ->
            if (existing.isSamePlaylistAs(optimisticPl)) {
                existing.copy(
                    isFavorite = true,
                    isCreatedByMe = false,
                    coverUrl = existing.coverUrl.ifBlank { optimisticPl.coverUrl },
                    trackCount = if (existing.trackCount > 0) existing.trackCount else optimisticPl.trackCount,
                    description = existing.description.ifBlank { optimisticPl.description },
                    creatorName = existing.creatorName.ifBlank { optimisticPl.creatorName }
                )
            } else existing
        }
    } else {
        prevCloud + optimisticPl
    }
    publishCloudPlaylists(uid, optimisticCloud, persistToCache = false)

    viewModelScope.launch {
        val success = suspendRunCatching { VipManager.music.collectPlaylist(optimisticPl) }.getOrDefault(false)
        if (!isSameAccountContext(uid, gen)) return@launch
        if (success) {
            onResult(true, "已成功收藏歌单")
            // 后台静默同步云端最新 listId 与歌单列表，保持当前详情页已收藏标记与曲目稳定不闪烁
            val cloudLists = suspendRunCatching { VipManager.music.userPlaylists() }.getOrDefault(emptyList())
            if (cloudLists.isNotEmpty() && isSameAccountContext(uid, gen)) {
                val cloudMatched = cloudLists.firstOrNull { it.isFavorite && it.isSamePlaylistAs(optimisticPl) }
                val mergedCloud = if (cloudMatched != null) {
                    cloudLists.map { item ->
                        if (item.isSamePlaylistAs(optimisticPl)) {
                            item.copy(
                                isFavorite = true,
                                isCreatedByMe = false,
                                coverUrl = item.coverUrl.ifBlank { optimisticPl.coverUrl },
                                trackCount = if (item.trackCount > 0) item.trackCount else optimisticPl.trackCount,
                                description = item.description.ifBlank { optimisticPl.description },
                                creatorName = item.creatorName.ifBlank { optimisticPl.creatorName }
                            )
                        } else item
                    }
                } else {
                    cloudLists + optimisticPl
                }
                publishCloudPlaylists(uid, mergedCloud, persistToCache = true)
            }
        } else {
            if (isSameAccountContext(uid, gen)) {
                publishCloudPlaylists(uid, prevCloud, persistToCache = false)
            }
            onResult(false, "收藏歌单失败，请稍后重试")
        }
    }
}

internal fun LibraryViewModel.deletePlaylistImpl(playlist: Playlist, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
    // 纯本地歌单完全在端侧删除，绝不请求云端
    if (playlist.isPureLocalPlaylist) {
        val uid = accountState.value.currentId
        val gen = accountGeneration.get()
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                val deleted = VipManager.localPlaylists.deleteLocalPlaylist(playlist.id)
                if (deleted) {
                    VipManager.playlistCoverOverrides.clearOverrideCover(
                        userId = uid,
                        playlist = playlist,
                        fallbackPlaylistId = playlist.id
                    )
                }
                deleted
            }
            if (ok) {
                if (isSameAccountContext(uid, gen) && _librarySection.value == "歌单:${playlist.id}") {
                    _librarySongs.value = emptyList()
                }
                refreshMergedPlaylistsFromLocalStore()
                onResult(true, "已删除本地歌单")
            } else {
                onResult(false, "删除本地歌单失败")
            }
        }
        return
    }
    if (accountState.value.auth != AuthState.READY) {
        onResult(false, "请先登录酷狗账号")
        return
    }
    val uid = accountState.value.currentId
    val gen = accountGeneration.get()
    val prevCloud = latestCloudPlaylists
    val currentSection = _librarySection.value
    val activeDetailId = if (currentSection.startsWith("歌单:")) currentSection.removePrefix("歌单:") else null
    val isViewingThisExternalPlaylist = !playlist.isCreatedByMe &&
        activeDetailId != null &&
        playlist.matchesIdentifier(activeDetailId)

    // 乐观更新：若当前正在外部歌单详情页内点击「已收藏」取消收藏，立即将状态切回未收藏（isFavorite = false），同时保留详情头部信息与曲目列表
    if (!playlist.isCreatedByMe) {
        val nextCloud = if (isViewingThisExternalPlaylist) {
            prevCloud.map { existing ->
                if (existing.isSamePlaylistAs(playlist)) {
                    existing.copy(isFavorite = false, listId = 0L)
                } else existing
            }
        } else {
            prevCloud.filterNot { it.isSamePlaylistAs(playlist) }
        }
        publishCloudPlaylists(uid, nextCloud, persistToCache = false)
    }

    viewModelScope.launch {
        val success = suspendRunCatching { VipManager.music.deleteOrUncollectPlaylist(playlist) }.getOrDefault(false)
        if (!isSameAccountContext(uid, gen)) return@launch
        if (success) {
            if (playlist.isCreatedByMe) {
                withContext(Dispatchers.IO) {
                    VipManager.localPlaylists.clearCloudPlaylistAttachments(uid, playlist)
                }
                if (!isSameAccountContext(uid, gen)) return@launch
                publishCloudPlaylists(uid, prevCloud.filterNot { it.isSamePlaylistAs(playlist) }, persistToCache = true)
                onResult(true, "歌单已删除")
            } else {
                VipManager.music.cacheCollectedPlaylistMeta(playlist.copy(isFavorite = false, listId = 0L))
                onResult(true, "已取消收藏歌单")
                val cloudLists = suspendRunCatching { VipManager.music.userPlaylists() }.getOrDefault(emptyList())
                if (!isSameAccountContext(uid, gen)) return@launch
                if (cloudLists.isNotEmpty()) {
                    val cleanedCloud = cloudLists.filterNot { it.isFavorite && it.isSamePlaylistAs(playlist) }
                    val displayCloud = if (isViewingThisExternalPlaylist) {
                        cleanedCloud + playlist.copy(isFavorite = false, isCreatedByMe = false, listId = 0L)
                    } else {
                        cleanedCloud
                    }
                    latestCloudPlaylists = displayCloud
                    _playlists.value = mergePlaylistsWithLocalStore(uid, displayCloud)
                    VipManager.discoverCache.saveUserPlaylists(uid, cleanedCloud)
                } else {
                    VipManager.discoverCache.saveUserPlaylists(uid, latestCloudPlaylists.filter { it.isCreatedByMe || it.isFavorite })
                }
            }
        } else {
            if (isSameAccountContext(uid, gen)) {
                publishCloudPlaylists(uid, prevCloud, persistToCache = false)
            }
            onResult(false, if (playlist.isCreatedByMe) "删除歌单失败，请稍后重试" else "取消收藏失败，请稍后重试")
        }
    }
}

internal fun LibraryViewModel.toggleFavoriteImpl(song: Song, onResult: (Boolean, Boolean, String) -> Unit = { _, _, _ -> }) {
    if (accountState.value.auth != AuthState.READY) {
        onResult(false, false, "请先登录酷狗账号")
        return
    }
    val uid = accountState.value.currentId
    val gen = accountGeneration.get()
    val trackKey = (song.hash.trim().ifBlank { song.id.trim() }).lowercase(java.util.Locale.ROOT)
    if (trackKey.isNotBlank() && !favoriteToggleInFlightKeys.add(trackKey)) {
        return
    }
    viewModelScope.launch {
        try {
            val likedPl = latestCloudPlaylists.firstOrNull { it.isLiked }
                ?: suspendRunCatching {
                    VipManager.music.userPlaylists().also {
                        if (isSameAccountContext(uid, gen)) {
                            publishCloudPlaylists(uid, it, persistToCache = true)
                        }
                    }.firstOrNull { it.isLiked }
                }.getOrNull()

            if (!isSameAccountContext(uid, gen)) return@launch
            if (likedPl == null || likedPl.listId <= 0L) {
                onResult(false, false, "未找到「我喜欢」歌单，请稍后重试")
                return@launch
            }

            val currentlyLiked = isSongLiked(song)
            val prevLikedList = _likedSongs.value
            if (currentlyLiked) {
                val matchedInLiked = prevLikedList.firstOrNull { isSameSong(it, song) } ?: song
                _likedSongs.value = prevLikedList.filterNot { isSameSong(it, song) }
                if (_librarySection.value == "我喜欢") {
                    _librarySongs.value = _librarySongs.value.filterNot { isSameSong(it, song) }
                }
                val success = suspendRunCatching { VipManager.music.removeSongFromPlaylist(likedPl.listId, matchedInLiked) }.getOrDefault(false)
                if (!isSameAccountContext(uid, gen)) return@launch
                if (success) {
                    val newLikedCount = (likedPl.trackCount - 1).coerceAtLeast(0)
                    val updatedCloud = latestCloudPlaylists.map {
                        if (it.isLiked) it.copy(trackCount = newLikedCount) else it
                    }
                    publishCloudPlaylists(uid, updatedCloud, persistToCache = true)
                    VipManager.discoverCache.saveLikedSongs(uid, _likedSongs.value)
                    VipManager.discoverCache.saveLikedSyncStamp(
                        uid,
                        updateSyncStampAfterLocalMutation(
                            previous = VipManager.discoverCache.getLikedSyncStamp(uid),
                            newTrackCount = newLikedCount,
                            newCachedSongCount = _likedSongs.value.size
                        )
                    )
                    syncCloudPlaylistCoverAfterTrackRemoval(
                        uid = uid,
                        targetPlaylist = likedPl,
                        removedCloudSongs = listOf(matchedInLiked),
                        remainingCloudTracks = _likedSongs.value
                    )
                    val inFmPool = VipManager.discoverCache.getPersonalFm(uid).any { isSameSong(it, song) }
                    com.concept.music.data.recommendation.PersonalFmFeedbackBridge.onFavoriteToggled(
                        song = song,
                        isLikedNow = false,
                        isFromPersonalFm = inFmPool
                    )
                    onResult(true, false, "已从「我喜欢的音乐」中移除")
                } else {
                    _likedSongs.value = prevLikedList
                    if (_librarySection.value == "我喜欢") {
                        _librarySongs.value = prevLikedList
                    }
                    onResult(false, true, "取消喜欢失败，请稍后重试")
                }
            } else {
                val addedSong = song.copy(
                    isFavorite = true,
                    addTimeSec = if (song.addTimeSec > 0L) song.addTimeSec else System.currentTimeMillis() / 1000L
                )
                _likedSongs.value = listOf(addedSong) + prevLikedList
                if (_librarySection.value == "我喜欢") {
                    _librarySongs.value = listOf(addedSong) + _librarySongs.value
                }
                val addRes = suspendRunCatching {
                    VipManager.music.addSongToPlaylistDetailed(likedPl.listId, song)
                }.getOrDefault(AddPlaylistSongResult(success = false))
                if (!isSameAccountContext(uid, gen)) return@launch
                if (addRes.success) {
                    val finalAddedSong = if (addRes.fileId > 0L && addRes.fileId != addedSong.fileId) {
                        addedSong.copy(fileId = addRes.fileId)
                    } else {
                        addedSong
                    }
                    if (finalAddedSong !== addedSong) {
                        _likedSongs.value = _likedSongs.value.map { cur ->
                            if (isSameSong(cur, finalAddedSong) && cur.fileId <= 0L) finalAddedSong else cur
                        }
                        if (_librarySection.value == "我喜欢") {
                            _librarySongs.value = _librarySongs.value.map { cur ->
                                if (isSameSong(cur, finalAddedSong) && cur.fileId <= 0L) finalAddedSong else cur
                            }
                        }
                    }
                    val newLikedCount = likedPl.trackCount + 1
                    val updatedCloud = latestCloudPlaylists.map {
                        if (it.isLiked) {
                            it.copy(
                                trackCount = newLikedCount,
                                listVersion = if (addRes.listVersion > 0L) addRes.listVersion else it.listVersion
                            )
                        } else it
                    }
                    publishCloudPlaylists(uid, updatedCloud, persistToCache = true)
                    VipManager.discoverCache.saveLikedSongs(uid, _likedSongs.value)
                    VipManager.discoverCache.saveLikedSyncStamp(
                        uid,
                        updateSyncStampAfterLocalMutation(
                            previous = VipManager.discoverCache.getLikedSyncStamp(uid),
                            newTrackCount = newLikedCount,
                            newCachedSongCount = _likedSongs.value.size,
                            newListVersion = addRes.listVersion
                        )
                    )
                    syncCloudPlaylistAutoCoverIfNeeded(
                        uid = uid,
                        targetPlaylist = likedPl,
                        candidateSongs = listOf(finalAddedSong),
                        onlyWhenBlank = false
                    )
                    val inFmPool = VipManager.discoverCache.getPersonalFm(uid).any { isSameSong(it, song) }
                    com.concept.music.data.recommendation.PersonalFmFeedbackBridge.onFavoriteToggled(
                        song = finalAddedSong,
                        isLikedNow = true,
                        isFromPersonalFm = inFmPool
                    )
                    // 彻底消除收藏单曲后全量拉取整张「我喜欢」（数千首歌单 × privilege_lite 流量风暴）：
                    // 已即时完成本地乐观前置插入 + fileId/listVersion 精确回填 + 同步戳更新，无需整表重拉。
                    onResult(true, true, "已收藏到「我喜欢的音乐」")
                } else {
                    _likedSongs.value = prevLikedList
                    if (_librarySection.value == "我喜欢") {
                        _librarySongs.value = prevLikedList
                    }
                    onResult(false, false, "收藏失败，请稍后重试")
                }
            }
        } finally {
            if (trackKey.isNotBlank()) {
                favoriteToggleInFlightKeys.remove(trackKey)
            }
        }
    }
}

internal fun LibraryViewModel.addSongToPlaylistImpl(
    targetPlaylist: Playlist,
    song: Song,
    onResult: (Boolean, String) -> Unit = { _, _ -> }
) {
    addSongsToPlaylistBatch(targetPlaylist, listOf(song)) { added, msg ->
        onResult(added > 0, msg)
    }
}

internal fun LibraryViewModel.addSongsToPlaylistBatchImpl(
    targetPlaylist: Playlist,
    songs: List<Song>,
    onResult: (Int, String) -> Unit = { _, _ -> }
) {
    if (songs.isEmpty()) {
        onResult(0, "未选择需要添加的歌曲")
        return
    }
    val uid = accountState.value.currentId
    val gen = accountGeneration.get()
    val targetName = targetPlaylist.title

    // 情况 1：纯本地歌单 -> 100% 本机保存，绝不同步云端，免登录
    if (targetPlaylist.isPureLocalPlaylist) {
        viewModelScope.launch {
            val added = withContext(Dispatchers.IO) {
                VipManager.localPlaylists.addSongsToLocalPlaylist(targetPlaylist.id, songs)
            }
            refreshMergedPlaylistsFromLocalStore()
            if (_librarySection.value == "歌单:${targetPlaylist.id}") {
                _librarySongs.value = VipManager.localPlaylists.getLocalPlaylistTracks(
                    playlistId = targetPlaylist.id,
                    localMusicRepo = VipManager.localMusic
                )
            }
            if (added > 0) {
                val tip = if (songs.size == 1) {
                    "已添加到本地歌单「$targetName」（仅本机保存）"
                } else {
                    "已将 $added 首歌曲加入本地歌单「$targetName」（仅本机保存）"
                }
                onResult(added, tip)
            } else {
                onResult(0, "所选歌曲均已存在于「$targetName」")
            }
        }
        return
    }

    // 情况 2：现有云端自建歌单 -> 严格按本地曲目 vs 云端曲目分流，本地歌曲绝不发往云端！
    val localSongs = songs.filter { it.isLocalSong }
    val cloudSongs = songs.filterNot { it.isLocalSong }

    if (cloudSongs.isNotEmpty() && accountState.value.auth != AuthState.READY) {
        onResult(0, "请先登录酷狗账号")
        return
    }

    viewModelScope.launch {
        val localAdded = if (localSongs.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                VipManager.localPlaylists.attachLocalSongsToCloudPlaylist(uid, targetPlaylist, localSongs)
            }
        } else 0

        val cloudListId = targetPlaylist.resolveEffectiveListId()
        val cloudAdded = if (cloudSongs.isNotEmpty() && cloudListId > 0L) {
            suspendRunCatching {
                if (cloudSongs.size == 1) {
                    if (VipManager.music.addSongToPlaylist(cloudListId, cloudSongs.first())) 1 else 0
                } else {
                    VipManager.music.addSongsToPlaylistBatch(cloudListId, cloudSongs)
                }
            }.getOrDefault(0)
        } else 0

        if (!isSameAccountContext(uid, gen)) return@launch

        val totalAdded = localAdded + cloudAdded
        if (cloudAdded > 0) {
            val updatedCloud = latestCloudPlaylists.map {
                if (it.isSamePlaylistAs(targetPlaylist)) it.copy(trackCount = it.trackCount + cloudAdded) else it
            }
            publishCloudPlaylists(uid, updatedCloud, persistToCache = true)
            val cacheKeys = resolvePlaylistSongCacheKeys(targetPlaylist, _librarySection.value)
            var canonicalUpdatedCache: List<Song>? = null
            for (key in cacheKeys) {
                val cached = VipManager.discoverCache.getPlaylistSongs(key)
                if (cached.isNotEmpty()) {
                    val cachedIdx = com.concept.music.data.repository.SongIdentityIndex.fromSongs(cached)
                    val newOnes = cloudSongs.filter { s -> !cachedIdx.contains(s) }
                    val mergedCache = if (newOnes.isNotEmpty()) newOnes + cached else cached
                    if (canonicalUpdatedCache == null || mergedCache.size > canonicalUpdatedCache.size) {
                        canonicalUpdatedCache = mergedCache
                    }
                }
            }
            if (canonicalUpdatedCache != null) {
                val updatedTrackCount = targetPlaylist.trackCount + cloudAdded
                for (key in cacheKeys) {
                    VipManager.discoverCache.savePlaylistSongs(key, canonicalUpdatedCache)
                    VipManager.discoverCache.savePlaylistSyncStamp(
                        key,
                        updateSyncStampAfterLocalMutation(
                            previous = VipManager.discoverCache.getPlaylistSyncStamp(key),
                            newTrackCount = updatedTrackCount,
                            newCachedSongCount = canonicalUpdatedCache.size
                        )
                    )
                }
            }
            syncCloudPlaylistAutoCoverIfNeeded(
                uid = uid,
                targetPlaylist = targetPlaylist,
                candidateSongs = cloudSongs,
                onlyWhenBlank = false
            )
        } else if (localAdded > 0) {
            refreshMergedPlaylistsFromLocalStore(uid)
        }

        if (totalAdded > 0 && _librarySection.value.startsWith("歌单:") &&
            targetPlaylist.matchesIdentifier(_librarySection.value.removePrefix("歌单:"))
        ) {
            val curCloudOnly = _librarySongs.value.filterNot { it.isLocalSong }
            val newCloudOnes = if (cloudAdded > 0) {
                val curCloudIdx = com.concept.music.data.repository.SongIdentityIndex.fromSongs(curCloudOnly)
                cloudSongs.filter { s -> !curCloudIdx.contains(s) }
            } else emptyList()
            val updatedCloudTracks = newCloudOnes + curCloudOnly
            _librarySongs.value = VipManager.localPlaylists.mergeCloudAndAttachedLocalTracks(
                userId = uid,
                playlist = targetPlaylist,
                cloudTracks = updatedCloudTracks,
                localMusicRepo = VipManager.localMusic
            )
        }

        val tip = when {
            localAdded > 0 && cloudAdded > 0 ->
                "已添加 $cloudAdded 首云端歌曲与 $localAdded 首本地歌曲至「$targetName」（本地歌曲仅本机保存）"
            localAdded > 0 && cloudSongs.isEmpty() ->
                if (localSongs.size == 1) "已将本地歌曲添加到「$targetName」（仅本机保存，不同步云端）"
                else "已将 $localAdded 首本地歌曲添加到「$targetName」（仅本机保存，不同步云端）"
            localAdded == 0 && cloudSongs.isEmpty() ->
                "所选本地歌曲均已存在于「$targetName」"
            cloudAdded > 0 ->
                if (songs.size == 1) {
                    if (targetName.isNotBlank()) "已成功添加到「$targetName」" else "已成功添加到歌单"
                } else {
                    if (targetName.isNotBlank()) "已将 $cloudAdded 首歌曲加入「$targetName」" else "已成功添加 $cloudAdded 首歌曲到歌单"
                }
            else -> "添加到歌单失败，请重试"
        }
        onResult(totalAdded, tip)
    }
}

internal fun LibraryViewModel.addSongToPlaylistImpl(playlistId: Long, song: Song, playlistName: String = "", onResult: (Boolean, String) -> Unit = { _, _ -> }) {
    val matched = _playlists.value.firstOrNull {
        !it.isPureLocalPlaylist && (it.listId == playlistId || it.resolveEffectiveListId() == playlistId)
    }
    if (matched != null) {
        addSongToPlaylist(matched, song, onResult)
        return
    }
    if (song.isLocalSong) {
        onResult(false, "未找到目标歌单，请重新选择")
        return
    }
    if (accountState.value.auth != AuthState.READY) {
        onResult(false, "请先登录酷狗账号")
        return
    }
    val uid = accountState.value.currentId
    val gen = accountGeneration.get()
    viewModelScope.launch {
        val success = suspendRunCatching { VipManager.music.addSongToPlaylist(playlistId, song) }.getOrDefault(false)
        if (!isSameAccountContext(uid, gen)) return@launch
        if (success) {
            val updatedCloud = latestCloudPlaylists.map {
                if (it.listId == playlistId) it.copy(trackCount = it.trackCount + 1) else it
            }
            publishCloudPlaylists(uid, updatedCloud, persistToCache = true)
            val fallbackPl = updatedCloud.firstOrNull { it.listId == playlistId }
                ?: Playlist(id = playlistId.toString(), title = playlistName, listId = playlistId, isCreatedByMe = true)
            syncCloudPlaylistAutoCoverIfNeeded(
                uid = uid,
                targetPlaylist = fallbackPl,
                candidateSongs = listOf(song),
                onlyWhenBlank = false
            )
            val tip = if (playlistName.isNotBlank()) "已成功添加到「$playlistName」" else "已成功添加到歌单"
            onResult(true, tip)
        } else {
            onResult(false, "添加到歌单失败，请重试")
        }
    }
}

internal fun LibraryViewModel.addSongsToPlaylistBatchImpl(playlistId: Long, songs: List<Song>, playlistName: String = "", onResult: (Int, String) -> Unit = { _, _ -> }) {
    val matched = _playlists.value.firstOrNull {
        !it.isPureLocalPlaylist && (it.listId == playlistId || it.resolveEffectiveListId() == playlistId)
    }
    if (matched != null) {
        addSongsToPlaylistBatch(matched, songs, onResult)
        return
    }
    val cloudOnly = songs.filterNot { it.isLocalSong }
    if (cloudOnly.isEmpty()) {
        onResult(0, "未找到目标歌单，本地歌曲未上传云端")
        return
    }
    if (accountState.value.auth != AuthState.READY) {
        onResult(0, "请先登录酷狗账号")
        return
    }
    val uid = accountState.value.currentId
    val gen = accountGeneration.get()
    viewModelScope.launch {
        val addedCount = suspendRunCatching { VipManager.music.addSongsToPlaylistBatch(playlistId, cloudOnly) }.getOrDefault(0)
        if (!isSameAccountContext(uid, gen)) return@launch
        if (addedCount > 0) {
            val updatedCloud = latestCloudPlaylists.map {
                if (it.listId == playlistId) it.copy(trackCount = it.trackCount + addedCount) else it
            }
            publishCloudPlaylists(uid, updatedCloud, persistToCache = true)
            val fallbackPl = updatedCloud.firstOrNull { it.listId == playlistId }
                ?: Playlist(id = playlistId.toString(), title = playlistName, listId = playlistId, isCreatedByMe = true)
            syncCloudPlaylistAutoCoverIfNeeded(
                uid = uid,
                targetPlaylist = fallbackPl,
                candidateSongs = cloudOnly,
                onlyWhenBlank = false
            )
            val tip = if (playlistName.isNotBlank()) {
                "已将 $addedCount 首歌曲加入「$playlistName」"
            } else {
                "已成功添加 $addedCount 首歌曲到歌单"
            }
            onResult(addedCount, tip)
        } else {
            onResult(0, "批量添加到歌单失败，请重试")
        }
    }
}

internal fun LibraryViewModel.removeSongFromPlaylistImpl(
    targetPlaylist: Playlist,
    song: Song,
    onResult: (Boolean, String) -> Unit = { _, _ -> }
) {
    removeSongsFromPlaylistBatch(targetPlaylist, listOf(song), onResult)
}

internal fun LibraryViewModel.removeSongsFromPlaylistBatchImpl(
    targetPlaylist: Playlist,
    songs: List<Song>,
    onResult: (Boolean, String) -> Unit = { _, _ -> }
) {
    if (songs.isEmpty()) {
        onResult(false, "请先选择要移出的歌曲")
        return
    }
    val uid = accountState.value.currentId
    val gen = accountGeneration.get()

    // 纯本地歌单：100% 本地移出，零云端调用
    if (targetPlaylist.isPureLocalPlaylist) {
        viewModelScope.launch {
            val removed = withContext(Dispatchers.IO) {
                VipManager.localPlaylists.removeSongsFromLocalPlaylist(targetPlaylist.id, songs)
            }
            if (removed > 0) {
                if (_librarySection.value == "歌单:${targetPlaylist.id}") {
                    _librarySongs.value = VipManager.localPlaylists.getLocalPlaylistTracks(
                        playlistId = targetPlaylist.id,
                        localMusicRepo = VipManager.localMusic
                    )
                }
                refreshMergedPlaylistsFromLocalStore()
                val tip = if (songs.size == 1) "已从本地歌单中移除" else "已从本地歌单移出 $removed 首歌曲"
                onResult(true, tip)
            } else {
                onResult(false, "移除失败，请重试")
            }
        }
        return
    }

    // 云端歌单：本地附加曲目走本机移除，云端曲目走云端移除
    val localSongs = songs.filter { it.isLocalSong }
    val cloudSongs = songs.filterNot { it.isLocalSong }

    viewModelScope.launch {
        val localRemoved = if (localSongs.isNotEmpty()) {
            withContext(Dispatchers.IO) {
                VipManager.localPlaylists.detachLocalSongsFromCloudPlaylist(uid, targetPlaylist, localSongs)
            }
        } else 0

        val cloudListId = targetPlaylist.resolveEffectiveListId()
        val cloudRemovedOk = if (cloudSongs.isNotEmpty() && cloudListId > 0L) {
            suspendRunCatching {
                if (cloudSongs.size == 1) {
                    VipManager.music.removeSongFromPlaylist(cloudListId, cloudSongs.first())
                } else {
                    VipManager.music.removeSongsFromPlaylistBatch(cloudListId, cloudSongs)
                }
            }.getOrDefault(false)
        } else false

        if (!isSameAccountContext(uid, gen)) return@launch

        val localRemoveIdx = if (localRemoved > 0) com.concept.music.data.repository.SongIdentityIndex.fromSongs(localSongs) else com.concept.music.data.repository.SongIdentityIndex.EMPTY
        val cloudRemoveIdx = if (cloudRemovedOk) com.concept.music.data.repository.SongIdentityIndex.fromSongs(cloudSongs) else com.concept.music.data.repository.SongIdentityIndex.EMPTY
        val shouldRemove: (Song) -> Boolean = { candidate ->
            (localRemoved > 0 && localRemoveIdx.contains(candidate)) ||
                (cloudRemovedOk && cloudRemoveIdx.contains(candidate))
        }

        if (localRemoved > 0 || cloudRemovedOk) {
            val isViewingTarget = (_librarySection.value == "我喜欢" && targetPlaylist.isLiked) ||
                (_librarySection.value.startsWith("歌单:") &&
                    targetPlaylist.matchesIdentifier(_librarySection.value.removePrefix("歌单:")))
            if (isViewingTarget) {
                _librarySongs.value = _librarySongs.value.filterNot(shouldRemove)
            }
            if (targetPlaylist.isLiked && cloudRemovedOk) {
                _likedSongs.value = _likedSongs.value.filterNot { c -> cloudRemoveIdx.contains(c) }
                VipManager.discoverCache.saveLikedSongs(uid, _likedSongs.value)
                VipManager.discoverCache.saveLikedSyncStamp(
                    uid,
                    updateSyncStampAfterLocalMutation(
                        previous = VipManager.discoverCache.getLikedSyncStamp(uid),
                        newTrackCount = (targetPlaylist.trackCount - cloudSongs.size).coerceAtLeast(0),
                        newCachedSongCount = _likedSongs.value.size
                    )
                )
            }
            if (cloudRemovedOk) {
                val newCloudCount = (targetPlaylist.trackCount - cloudSongs.size).coerceAtLeast(0)
                val updatedCloud = latestCloudPlaylists.map {
                    if (it.isSamePlaylistAs(targetPlaylist)) {
                        it.copy(trackCount = newCloudCount)
                    } else it
                }
                publishCloudPlaylists(uid, updatedCloud, persistToCache = true)
                val cacheKeys = resolvePlaylistSongCacheKeys(targetPlaylist, _librarySection.value)
                var remainingCached: List<Song>? = null
                for (key in cacheKeys) {
                    val cached = VipManager.discoverCache.getPlaylistSongs(key)
                    if (cached.isNotEmpty()) {
                        val filtered = cached.filterNot { c -> cloudRemoveIdx.contains(c) }
                        if (remainingCached == null || filtered.size > remainingCached.size) {
                            remainingCached = filtered
                        }
                    }
                }
                if (remainingCached != null) {
                    for (key in cacheKeys) {
                        VipManager.discoverCache.savePlaylistSongs(key, remainingCached, allowEmpty = true)
                        VipManager.discoverCache.savePlaylistSyncStamp(
                            key,
                            updateSyncStampAfterLocalMutation(
                                previous = VipManager.discoverCache.getPlaylistSyncStamp(key),
                                newTrackCount = newCloudCount,
                                newCachedSongCount = remainingCached.size
                            )
                        )
                    }
                }
                val remainingCloudTracks = when {
                    targetPlaylist.isLiked -> _likedSongs.value.filterNot { it.isLocalSong }
                    isViewingTarget -> _librarySongs.value.filterNot { it.isLocalSong }
                    else -> remainingCached.orEmpty()
                }
                syncCloudPlaylistCoverAfterTrackRemoval(
                    uid = uid,
                    targetPlaylist = targetPlaylist,
                    removedCloudSongs = cloudSongs,
                    remainingCloudTracks = remainingCloudTracks
                )
            } else {
                refreshMergedPlaylistsFromLocalStore(uid)
            }
            val totalRemoved = localRemoved + if (cloudRemovedOk) cloudSongs.size else 0
            val tip = if (songs.size == 1) "已从歌单中移除" else "已从歌单移出 $totalRemoved 首歌曲"
            onResult(true, tip)
        } else {
            onResult(false, if (songs.size == 1) "移除失败，请重试" else "批量移出失败，请稍后重试")
        }
    }
}

internal fun LibraryViewModel.removeSongFromPlaylistImpl(playlistId: Long, song: Song, onResult: (Boolean, String) -> Unit = { _, _ -> }) {
    val matched = _playlists.value.firstOrNull {
        !it.isPureLocalPlaylist && (it.listId == playlistId || it.resolveEffectiveListId() == playlistId)
    }
    if (matched != null) {
        removeSongFromPlaylist(matched, song, onResult)
        return
    }
    if (song.isLocalSong) {
        onResult(false, "未找到目标歌单")
        return
    }
    val uid = accountState.value.currentId
    val gen = accountGeneration.get()
    viewModelScope.launch {
        val success = suspendRunCatching { VipManager.music.removeSongFromPlaylist(playlistId, song) }.getOrDefault(false)
        if (!isSameAccountContext(uid, gen)) return@launch
        if (success) {
            if (isViewingPlaylistId(playlistId)) {
                _librarySongs.value = _librarySongs.value.filterNot { isSameSong(it, song) }
            }
            val updatedCloud = latestCloudPlaylists.map {
                if (it.listId == playlistId) it.copy(trackCount = (it.trackCount - 1).coerceAtLeast(0)) else it
            }
            publishCloudPlaylists(uid, updatedCloud, persistToCache = true)
            val cached = VipManager.discoverCache.getPlaylistSongs(playlistId.toString())
            if (cached.isNotEmpty()) {
                VipManager.discoverCache.savePlaylistSongs(
                    playlistId.toString(),
                    cached.filterNot { isSameSong(it, song) },
                    allowEmpty = true
                )
            }
            onResult(true, "已从歌单中移除")
        } else {
            onResult(false, "移除失败，请重试")
        }
    }
}

/**
 * 批量从自建歌单移出多首歌曲（单次云端请求 + 本地缓存实时同步）
 */
internal fun LibraryViewModel.removeSongsFromPlaylistBatchImpl(
    playlistId: Long,
    songs: List<Song>,
    onResult: (Boolean, String) -> Unit = { _, _ -> }
) {
    val matched = _playlists.value.firstOrNull {
        !it.isPureLocalPlaylist && (it.listId == playlistId || it.resolveEffectiveListId() == playlistId)
    }
    if (matched != null) {
        removeSongsFromPlaylistBatch(matched, songs, onResult)
        return
    }
    val cloudOnly = songs.filterNot { it.isLocalSong }
    if (cloudOnly.isEmpty()) {
        onResult(false, "请先选择要移出的歌曲")
        return
    }
    val uid = accountState.value.currentId
    val gen = accountGeneration.get()
    viewModelScope.launch {
        val success = suspendRunCatching {
            VipManager.music.removeSongsFromPlaylistBatch(playlistId, cloudOnly)
        }.getOrDefault(false)
        if (!isSameAccountContext(uid, gen)) return@launch
        if (success) {
            val shouldRemove: (Song) -> Boolean = { candidate -> cloudOnly.any { isSameSong(it, candidate) } }
            if (isViewingPlaylistId(playlistId)) {
                _librarySongs.value = _librarySongs.value.filterNot(shouldRemove)
            }
            val updatedCloud = latestCloudPlaylists.map {
                if (it.listId == playlistId) it.copy(trackCount = (it.trackCount - cloudOnly.size).coerceAtLeast(0)) else it
            }
            publishCloudPlaylists(uid, updatedCloud, persistToCache = true)
            val cached = VipManager.discoverCache.getPlaylistSongs(playlistId.toString())
            if (cached.isNotEmpty()) {
                VipManager.discoverCache.savePlaylistSongs(
                    playlistId.toString(),
                    cached.filterNot(shouldRemove),
                    allowEmpty = true
                )
            }
            onResult(true, "已从歌单移出 ${cloudOnly.size} 首歌曲")
        } else {
            onResult(false, "批量移出失败，请稍后重试")
        }
    }
}
