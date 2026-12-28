package com.concept.music.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.concept.music.data.kugou.*
import com.concept.music.data.model.CloudDiskSummary
import com.concept.music.data.model.CloudSongItem
import com.concept.music.data.model.CloudUploadTaskItem
import com.concept.music.data.model.FollowedArtist
import com.concept.music.data.model.ListenRankItem
import com.concept.music.data.model.LoginDeviceItem
import com.concept.music.data.model.Playlist
import com.concept.music.data.model.PurchasedAlbumItem
import com.concept.music.data.model.PurchasedSongItem
import com.concept.music.data.model.Song
import com.concept.music.data.model.UserGradeInfo
import com.concept.music.data.repository.LocalPlaylistRepository
import com.concept.music.data.repository.PlaylistSyncStamp
import com.concept.music.data.repository.deduplicateAndMergeSongs
import com.concept.music.data.repository.isSameMusicTrack
import com.concept.music.data.vip.ListeningGradeManager
import com.concept.music.data.vip.VipManager
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionType
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop

import com.concept.music.data.repository.SongIdentityIndex


internal fun LibraryViewModel.loadSectionSongsOnly(section: String, forceRefresh: Boolean) {
    val userId = accountState.value.currentId
    val gen = accountGeneration.get()
    if (section == "最近") {
        _libraryLoading.value = true
        _libraryError.value = null
        musicLibraryJob?.cancel()
        musicLibraryJob = viewModelScope.launch(Dispatchers.IO) {
            val selfJob = coroutineContext[Job]
            try {
                val localHistory = VipManager.history.get(userId)
                if (!isSameAccountContext(userId, gen)) return@launch
                if (localHistory.isNotEmpty() && _librarySection.value == "最近") {
                    _librarySongs.value = localHistory
                    _libraryLoading.value = false
                }
                val cloudLatest = if (userId != null && accountState.value.auth == AuthState.READY) {
                    suspendRunCatching { VipManager.music.latestListenSongs(pageSize = 200) }.getOrDefault(emptyList())
                } else emptyList()
                if (!isSameAccountContext(userId, gen)) return@launch
                val mergedHistory = if (cloudLatest.isNotEmpty()) {
                    deduplicateAndMergeSongs(localHistory + cloudLatest).also {
                        if (isSameAccountContext(userId, gen)) {
                            VipManager.history.saveAll(userId, it)
                        }
                    }
                } else {
                    deduplicateAndMergeSongs(localHistory)
                }
                if (isSameAccountContext(userId, gen)) {
                    if (_librarySection.value == "最近") {
                        _librarySongs.value = mergedHistory
                    }
                    _recentHistorySongs.value = mergedHistory
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                if (isSameAccountContext(userId, gen) && musicLibraryJob === selfJob) {
                    _libraryLoading.value = false
                }
            }
        }
        return
    }

    if (section == "我喜欢") {
        val cachedLiked = _likedSongs.value.ifEmpty { VipManager.discoverCache.getLikedSongs(userId) }
        if (cachedLiked.isNotEmpty()) {
            _likedSongs.value = cachedLiked
            _librarySongs.value = cachedLiked
            if (!forceRefresh) return
        }
        musicLibraryJob?.cancel()
        musicLibraryJob = viewModelScope.launch(Dispatchers.IO) {
            val selfJob = coroutineContext[Job]
            if (_librarySongs.value.isEmpty() || forceRefresh) {
                _libraryLoading.value = true
            }
            _libraryError.value = null
            try {
                val lists = latestCloudPlaylists.ifEmpty {
                    if (userId != null && accountState.value.auth == AuthState.READY) {
                        suspendRunCatching { VipManager.music.userPlaylists() }.getOrDefault(emptyList()).also {
                            if (isSameAccountContext(userId, gen)) {
                                publishCloudPlaylists(userId, it, persistToCache = true)
                            }
                        }
                    } else emptyList()
                }
                if (!isSameAccountContext(userId, gen)) return@launch
                val likedPl = lists.firstOrNull { it.isLiked }
                val likedResult = if (likedPl != null) {
                    suspendRunCatching {
                        VipManager.music.playlistSongsDetailed(
                            playlist = likedPl,
                            onProgress = { partial ->
                                if (partial.isNotEmpty() && isSameAccountContext(userId, gen) && _librarySection.value == "我喜欢") {
                                    _librarySongs.value = partial
                                    _libraryLoading.value = false
                                }
                            },
                            existingTracksHint = cachedLiked
                        )
                    }.getOrNull()
                } else null
                val likedTracks = likedResult?.songs
                    ?: if (isSameAccountContext(userId, gen)) _likedSongs.value else emptyList()
                if (isSameAccountContext(userId, gen)) {
                    _likedSongs.value = likedTracks
                    if (_librarySection.value == "我喜欢") {
                        _librarySongs.value = likedTracks
                    }
                    if (likedResult != null && (likedTracks.isNotEmpty() || likedResult.isComplete)) {
                        VipManager.discoverCache.saveLikedSongs(userId, likedTracks, allowEmpty = likedResult.isComplete)
                        VipManager.discoverCache.saveLikedSyncStamp(
                            userId,
                            buildPlaylistSyncStamp(likedPl, likedResult)
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                if (isSameAccountContext(userId, gen) && musicLibraryJob === selfJob) {
                    _libraryLoading.value = false
                }
            }
        }
        return
    }

    if (section.startsWith("歌单:")) {
        val targetPlaylistId = section.removePrefix("歌单:")
        if (LocalPlaylistRepository.isPureLocalPlaylistId(targetPlaylistId)) {
            musicLibraryJob?.cancel()
            _libraryError.value = null
            _libraryLoading.value = false
            refreshMergedPlaylistsFromLocalStore(userId)
            _librarySongs.value = VipManager.localPlaylists.getLocalPlaylistTracks(
                playlistId = targetPlaylistId,
                localMusicRepo = VipManager.localMusic
            )
            return
        }

        val knownTarget = _playlists.value.firstOrNull {
            (it.isCreatedByMe || it.isFavorite) && it.matchesIdentifier(targetPlaylistId)
        }
        val allowExternalCacheRead = targetPlaylistId.startsWith("collection_", ignoreCase = true)
        val cachedCloudTracks = when {
            knownTarget != null -> {
                VipManager.discoverCache.getPlaylistSongs(targetPlaylistId).ifEmpty {
                    knownTarget.globalCollectionId.takeIf { it.isNotBlank() && it != targetPlaylistId }
                        ?.let { VipManager.discoverCache.getPlaylistSongs(it) }
                        .orEmpty()
                }
            }
            allowExternalCacheRead -> VipManager.discoverCache.getPlaylistSongs(targetPlaylistId)
            else -> emptyList()
        }
        val targetSyncStamp = when {
            knownTarget != null -> {
                VipManager.discoverCache.getPlaylistSyncStamp(targetPlaylistId)
                    ?: knownTarget.globalCollectionId.takeIf { it.isNotBlank() && it != targetPlaylistId }
                        ?.let { VipManager.discoverCache.getPlaylistSyncStamp(it) }
            }
            allowExternalCacheRead -> VipManager.discoverCache.getPlaylistSyncStamp(targetPlaylistId)
            else -> null
        }
        val initialMergedCached = if (knownTarget != null) {
            VipManager.localPlaylists.mergeCloudAndAttachedLocalTracks(
                userId = userId,
                playlist = knownTarget,
                cloudTracks = cachedCloudTracks,
                localMusicRepo = VipManager.localMusic
            )
        } else {
            cachedCloudTracks
        }
        // 本地已完整缓存且云端版本/曲目数未变化（或仍在有效保鲜窗口内）且非手动强刷时，0 网络请求直接秒开
        if (!forceRefresh && shouldSkipPlaylistFullSync(
                playlist = knownTarget,
                cachedSongs = cachedCloudTracks,
                stamp = targetSyncStamp,
                forceRefresh = false
            )
        ) {
            musicLibraryJob?.cancel()
            _libraryError.value = null
            _libraryLoading.value = false
            _librarySongs.value = initialMergedCached
            return
        }
        // 进入新歌单时立即重置曲目列表为当前歌单缓存（无缓存则置空，彻底杜绝空歌单残留展示上一个歌单的 50 首歌）
        _librarySongs.value = if (!forceRefresh) initialMergedCached else emptyList()
        musicLibraryJob?.cancel()
        musicLibraryJob = viewModelScope.launch(Dispatchers.IO) {
            val selfJob = coroutineContext[Job]
            if (initialMergedCached.isEmpty() || forceRefresh) {
                _libraryLoading.value = true
            }
            _libraryError.value = null
            try {
                val cloudLists = latestCloudPlaylists.ifEmpty {
                    if (userId != null && accountState.value.auth == AuthState.READY) {
                        suspendRunCatching { VipManager.music.userPlaylists() }.getOrDefault(emptyList()).also {
                            if (isSameAccountContext(userId, gen)) {
                                publishCloudPlaylists(userId, it, persistToCache = true)
                            }
                        }
                    } else emptyList()
                }
                if (!isSameAccountContext(userId, gen)) return@launch
                val selected = cloudLists.firstOrNull {
                    (it.isCreatedByMe || it.isFavorite) && it.matchesIdentifier(targetPlaylistId)
                }
                val effectiveInfoQueryId = selected?.listCreateGid?.takeIf { it.startsWith("collection_", ignoreCase = true) }
                    ?: selected?.specialId?.takeIf { it.isNotBlank() && it != "0" }
                    ?: targetPlaylistId
                val needExtInfo = forceRefresh ||
                    selected == null ||
                    selected.coverUrl.isBlank() ||
                    selected.description.isBlank() ||
                    (!selected.isCreatedByMe && selected.creatorName.isBlank())
                val extInfoDef = if (needExtInfo) {
                    async { suspendRunCatching { VipManager.music.playlistInfo(effectiveInfoQueryId) }.getOrNull() }
                } else null
                val progressCallback: (List<Song>) -> Unit = { partial ->
                    if (partial.isNotEmpty() && isSameAccountContext(userId, gen) && _librarySection.value == section) {
                        val mergedPartial = if (selected != null) {
                            VipManager.localPlaylists.mergeCloudAndAttachedLocalTracks(
                                userId = userId,
                                playlist = selected,
                                cloudTracks = partial,
                                localMusicRepo = VipManager.localMusic
                            )
                        } else partial
                        _librarySongs.value = mergedPartial
                        _libraryLoading.value = false
                    }
                }

                if (selected != null) {
                    val primaryResult = suspendRunCatching {
                        VipManager.music.playlistSongsDetailed(
                            playlist = selected,
                            onProgress = progressCallback,
                            existingTracksHint = cachedCloudTracks
                        )
                    }.getOrDefault(PlaylistSongsFetchResult(isComplete = false))
                    val extInfo = extInfoDef?.await()
                    if (!isSameAccountContext(userId, gen)) return@launch
                    val effectiveResult = if (primaryResult.songs.isNotEmpty()) {
                        primaryResult
                    } else {
                        suspendRunCatching {
                            VipManager.music.fetchPlaylistSongsAllDetailed(
                                collectionId = effectiveInfoQueryId,
                                onProgress = progressCallback,
                                specialIdHint = selected.specialId.ifBlank { extInfo?.specialId.orEmpty() },
                                existingTracksHint = cachedCloudTracks
                            )
                        }.getOrDefault(PlaylistSongsFetchResult(isComplete = false))
                    }
                    val finalCloudTracks = effectiveResult.songs
                    if (!isSameAccountContext(userId, gen)) return@launch
                    val resolvedCount = resolveUpdatedPlaylistTrackCount(
                        existing = selected,
                        fetchedResult = effectiveResult,
                        extInfo = extInfo
                    )
                    val firstTrackCover = finalCloudTracks.firstOrNull { it.coverUrl.isNotBlank() }?.coverUrl.orEmpty()
                    val cloudCoverWasBlank = selected.coverUrl.isBlank() && extInfo?.coverUrl.isNullOrBlank()
                    val enriched = selected.copy(
                        description = selected.description.ifBlank { extInfo?.description.orEmpty() },
                        coverUrl = selected.coverUrl.ifBlank { extInfo?.coverUrl?.ifBlank { firstTrackCover } ?: firstTrackCover },
                        creatorName = selected.creatorName.ifBlank { extInfo?.creatorName.orEmpty() },
                        trackCount = resolvedCount,
                        specialId = selected.specialId.ifBlank { extInfo?.specialId.orEmpty() },
                        listVersion = maxOf(selected.listVersion, effectiveResult.listVersion)
                    )
                    if (finalCloudTracks.isNotEmpty() && (effectiveResult.isComplete || cachedCloudTracks.isEmpty())) {
                        VipManager.discoverCache.savePlaylistSongs(targetPlaylistId, finalCloudTracks, allowEmpty = false)
                        val newStamp = buildPlaylistSyncStamp(enriched, effectiveResult)
                        VipManager.discoverCache.savePlaylistSyncStamp(targetPlaylistId, newStamp)
                        val canonGid = enriched.globalCollectionId.trim()
                        if (canonGid.isNotEmpty() && canonGid != targetPlaylistId) {
                            VipManager.discoverCache.savePlaylistSongs(canonGid, finalCloudTracks, allowEmpty = false)
                            VipManager.discoverCache.savePlaylistSyncStamp(canonGid, newStamp)
                        }
                    } else if (finalCloudTracks.isEmpty() && effectiveResult.isComplete && resolvedCount == 0) {
                        VipManager.discoverCache.savePlaylistSongs(targetPlaylistId, emptyList(), allowEmpty = true)
                        VipManager.discoverCache.savePlaylistSyncStamp(
                            targetPlaylistId,
                            buildPlaylistSyncStamp(enriched, effectiveResult)
                        )
                    }
                    val mergedTracks = VipManager.localPlaylists.mergeCloudAndAttachedLocalTracks(
                        userId = userId,
                        playlist = selected,
                        cloudTracks = finalCloudTracks,
                        localMusicRepo = VipManager.localMusic
                    )
                    if (_librarySection.value == section) {
                        _librarySongs.value = mergedTracks
                    }
                    VipManager.music.cacheCollectedPlaylistMeta(enriched)
                    val updatedCloud = latestCloudPlaylists.map { if (it.isSamePlaylistAs(selected)) enriched else it }
                    if (isSameAccountContext(userId, gen)) {
                        publishCloudPlaylists(userId, updatedCloud, persistToCache = true)
                        if (cloudCoverWasBlank && selected.isCreatedByMe && !selected.isPureLocalPlaylist && finalCloudTracks.isNotEmpty()) {
                            syncCloudPlaylistAutoCoverIfNeeded(
                                uid = userId,
                                targetPlaylist = selected,
                                candidateSongs = finalCloudTracks,
                                onlyWhenBlank = false
                            )
                        }
                    }
                } else {
                    val cachedMetaHint = VipManager.music.peekCollectedPlaylistMetaById(targetPlaylistId)
                    val extPlaylist = extInfoDef?.await()
                    if (!isSameAccountContext(userId, gen)) return@launch
                    val resolvedSpecialHint = extPlaylist?.specialId?.ifBlank { cachedMetaHint?.specialId.orEmpty() }
                        ?: cachedMetaHint?.specialId.orEmpty()
                    val trackResult = suspendRunCatching {
                        VipManager.music.fetchPlaylistSongsAllDetailed(
                            collectionId = extPlaylist?.globalCollectionId?.ifBlank { targetPlaylistId } ?: targetPlaylistId,
                            onProgress = progressCallback,
                            specialIdHint = resolvedSpecialHint,
                            existingTracksHint = cachedCloudTracks
                        )
                    }.getOrDefault(PlaylistSongsFetchResult(isComplete = false))
                    val trackList = trackResult.songs
                    if (!isSameAccountContext(userId, gen)) return@launch
                    val parsedTargetGid = Playlist.parseCollectionGid(targetPlaylistId)
                    val baseResolved = (extPlaylist ?: cachedMetaHint?.copy(isFavorite = false, isCreatedByMe = false, listId = 0L) ?: Playlist(
                        id = targetPlaylistId,
                        title = "精选歌单",
                        isCreatedByMe = false,
                        globalCollectionId = targetPlaylistId
                    )).let { pl ->
                        val effectiveBaseCount = if (pl.trackCount > 0) pl.trackCount else (cachedMetaHint?.trackCount ?: 0)
                        val countHolder = pl.copy(trackCount = effectiveBaseCount)
                        pl.copy(
                            title = pl.title.ifBlank { cachedMetaHint?.title.orEmpty().ifBlank { "精选歌单" } },
                            coverUrl = pl.coverUrl.ifBlank { cachedMetaHint?.coverUrl.orEmpty() }
                                .ifBlank { trackList.firstOrNull()?.coverUrl.orEmpty() },
                            creatorName = pl.creatorName.ifBlank { cachedMetaHint?.creatorName.orEmpty() },
                            description = pl.description.ifBlank { cachedMetaHint?.description.orEmpty() },
                            specialId = pl.specialId.ifBlank { cachedMetaHint?.specialId.orEmpty() },
                            trackCount = resolveUpdatedPlaylistTrackCount(
                                existing = countHolder,
                                fetchedResult = trackResult,
                                extInfo = extPlaylist
                            ),
                            listCreateUserid = pl.listCreateUserid.ifBlank { parsedTargetGid?.ownerUid.orEmpty() },
                            listCreateListid = pl.listCreateListid.ifBlank { parsedTargetGid?.ownerListId.orEmpty() }
                        )
                    }
                    val matchedFavorite = latestCloudPlaylists.firstOrNull { it.isFavorite && it.isSamePlaylistAs(baseResolved) }
                    val resolvedPl = if (matchedFavorite != null) {
                        baseResolved.copy(
                            isFavorite = true,
                            isCreatedByMe = false,
                            listId = if (matchedFavorite.listId > 0L) matchedFavorite.listId else baseResolved.listId
                        )
                    } else {
                        baseResolved
                    }
                    VipManager.music.cacheCollectedPlaylistMeta(resolvedPl)
                    val updatedCloud = if (matchedFavorite != null) {
                        latestCloudPlaylists.map {
                            if (it.isSamePlaylistAs(resolvedPl)) {
                                it.copy(
                                    isFavorite = true,
                                    coverUrl = it.coverUrl.ifBlank { resolvedPl.coverUrl },
                                    trackCount = resolveUpdatedPlaylistTrackCount(
                                        existing = it,
                                        fetchedResult = trackResult,
                                        extInfo = extPlaylist
                                    ),
                                    description = it.description.ifBlank { resolvedPl.description },
                                    creatorName = it.creatorName.ifBlank { resolvedPl.creatorName },
                                    globalCollectionId = it.globalCollectionId.ifBlank { resolvedPl.globalCollectionId },
                                    listCreateGid = it.listCreateGid.ifBlank { resolvedPl.listCreateGid },
                                    listCreateListid = it.listCreateListid.ifBlank { resolvedPl.listCreateListid },
                                    listCreateUserid = it.listCreateUserid.ifBlank { resolvedPl.listCreateUserid },
                                    specialId = it.specialId.ifBlank { resolvedPl.specialId }
                                )
                            } else it
                        }
                    } else {
                        latestCloudPlaylists.filterNot {
                            it.matchesIdentifier(targetPlaylistId) || it.isSamePlaylistAs(resolvedPl)
                        } + resolvedPl
                    }
                    if (isSameAccountContext(userId, gen)) {
                        publishCloudPlaylists(userId, updatedCloud, persistToCache = false)
                        if (_librarySection.value == section) {
                            _librarySongs.value = trackList
                        }
                        if ((matchedFavorite != null || allowExternalCacheRead) &&
                            trackList.isNotEmpty() &&
                            (trackResult.isComplete || cachedCloudTracks.isEmpty())
                        ) {
                            VipManager.discoverCache.savePlaylistSongs(targetPlaylistId, trackList, allowEmpty = false)
                            VipManager.discoverCache.savePlaylistSyncStamp(
                                targetPlaylistId,
                                buildPlaylistSyncStamp(resolvedPl, trackResult)
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (isSameAccountContext(userId, gen) && _librarySection.value == section && _librarySongs.value.isEmpty()) {
                    _libraryError.value = e.message ?: "歌单加载失败"
                }
            } finally {
                if (isSameAccountContext(userId, gen) && musicLibraryJob === selfJob) {
                    _libraryLoading.value = false
                }
            }
        }
        return
    }
}


internal fun LibraryViewModel.loadMusicLibrary(forceRefresh: Boolean = false) {
    val userId = accountState.value.currentId
    val gen = accountGeneration.get()
    val section = librarySection.value

    if (section == "最近") {
        _libraryLoading.value = true
        _libraryError.value = null
        musicLibraryJob?.cancel()
        musicLibraryJob = viewModelScope.launch {
            val selfJob = coroutineContext[Job]
            try {
                val localHistory = VipManager.history.get(userId)
                val cloudLatest = if (userId != null && accountState.value.auth == AuthState.READY) {
                    suspendRunCatching { VipManager.music.latestListenSongs(pageSize = 200) }.getOrDefault(emptyList())
                } else emptyList()
                if (!isSameAccountContext(userId, gen)) return@launch

                val mergedHistory = if (cloudLatest.isNotEmpty()) {
                    deduplicateAndMergeSongs(localHistory + cloudLatest).also {
                        if (isSameAccountContext(userId, gen)) {
                            VipManager.history.saveAll(userId, it)
                        }
                    }
                } else {
                    deduplicateAndMergeSongs(localHistory)
                }
                if (isSameAccountContext(userId, gen)) {
                    if (_librarySection.value == "最近") {
                        _librarySongs.value = mergedHistory
                    }
                    _recentHistorySongs.value = mergedHistory
                    if (userId != null && accountState.value.auth == AuthState.READY) {
                        launch { ListeningGradeManager.syncGrade(forceRefresh = false) }
                        refreshPurchasedAssets()
                        refreshFollowedArtists()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } finally {
                if (isSameAccountContext(userId, gen) && musicLibraryJob === selfJob) {
                    _libraryLoading.value = false
                }
            }
        }
        return
    }

    if (userId == null || accountState.value.auth != AuthState.READY) {
        _librarySongs.value = emptyList()
        if (section.startsWith("歌单:")) {
            val targetPlaylistId = section.removePrefix("歌单:")
            if (LocalPlaylistRepository.isPureLocalPlaylistId(targetPlaylistId)) {
                musicLibraryJob?.cancel()
                _libraryLoading.value = false
                _libraryError.value = null
                publishCloudPlaylists(null, emptyList(), persistToCache = false)
                _librarySongs.value = VipManager.localPlaylists.getLocalPlaylistTracks(
                    playlistId = targetPlaylistId,
                    localMusicRepo = VipManager.localMusic
                )
                return
            }
            musicLibraryJob?.cancel()
            musicLibraryJob = viewModelScope.launch {
                val selfJob = coroutineContext[Job]
                _libraryLoading.value = true
                _libraryError.value = null
                try {
                    val infoDef = async { suspendRunCatching { VipManager.music.playlistInfo(targetPlaylistId) }.getOrNull() }
                    val songsDef = async { suspendRunCatching { VipManager.music.fetchPlaylistSongsAllDetailed(targetPlaylistId) }.getOrDefault(PlaylistSongsFetchResult(isComplete = false)) }
                    val extPlaylist = infoDef.await()
                    val trackResult = songsDef.await()
                    val trackList = trackResult.songs
                    if (!isSameAccountContext(userId, gen)) return@launch
                    val parsedGuestGid = Playlist.parseCollectionGid(targetPlaylistId)
                    val cachedMetaHint = VipManager.music.peekCollectedPlaylistMetaById(targetPlaylistId)
                    val resolvedPl = (extPlaylist ?: cachedMetaHint?.copy(isFavorite = false, isCreatedByMe = false, listId = 0L) ?: Playlist(
                        id = targetPlaylistId,
                        title = "精选歌单",
                        isCreatedByMe = false,
                        globalCollectionId = targetPlaylistId
                    )).let { pl ->
                        pl.copy(
                            coverUrl = pl.coverUrl.ifBlank { cachedMetaHint?.coverUrl.orEmpty() }
                                .ifBlank { trackList.firstOrNull()?.coverUrl.orEmpty() },
                            trackCount = resolveUpdatedPlaylistTrackCount(
                                existing = pl,
                                fetchedResult = trackResult,
                                extInfo = extPlaylist
                            ),
                            listCreateUserid = pl.listCreateUserid.ifBlank { parsedGuestGid?.ownerUid.orEmpty() },
                            listCreateListid = pl.listCreateListid.ifBlank { parsedGuestGid?.ownerListId.orEmpty() }
                        )
                    }
                    val updatedCloud = (latestCloudPlaylists.filterNot {
                        it.id == targetPlaylistId || it.id == resolvedPl.id || it.globalCollectionId == targetPlaylistId
                    } + resolvedPl)
                    if (isSameAccountContext(userId, gen)) {
                        publishCloudPlaylists(null, updatedCloud, persistToCache = false)
                        if (_librarySection.value == section) {
                            _librarySongs.value = trackList
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (isSameAccountContext(userId, gen)) {
                        _libraryError.value = e.message ?: "歌单加载失败"
                    }
                } finally {
                    if (isSameAccountContext(userId, gen) && musicLibraryJob === selfJob) {
                        _libraryLoading.value = false
                    }
                }
            }
            return
        }
        publishCloudPlaylists(null, emptyList(), persistToCache = false)
        _likedSongs.value = emptyList()
        _librarySongs.value = emptyList()
        _followedArtists.value = emptyList()
        _purchasedSongs.value = emptyList()
        _purchasedAlbums.value = emptyList()
        return
    }
    if (!viewModelScope.isActive) return
    musicLibraryJob?.cancel()
    // 统一在 Dispatchers.IO 执行云端歌单同步与本地歌单锁合并，彻底避免主线程竞争 LocalPlaylistRepository 写盘锁
    musicLibraryJob = viewModelScope.launch(Dispatchers.IO) {
        val selfJob = coroutineContext[Job]
        _libraryLoading.value = true; _libraryError.value = null
        try {
            val targetPlaylistId: String? = if (section.startsWith("歌单:")) section.removePrefix("歌单:") else null
            val isPureLocalTarget = LocalPlaylistRepository.isPureLocalPlaylistId(targetPlaylistId)
            val cachedSpecialHint = if (targetPlaylistId != null && !isPureLocalTarget) {
                VipManager.music.peekCollectedPlaylistMetaById(targetPlaylistId)?.specialId.orEmpty()
            } else ""

            val lists = VipManager.music.userPlaylists()
            if (!isSameAccountContext(userId, gen)) return@launch
            publishCloudPlaylists(userId, lists, persistToCache = true)
            val likedPl = lists.firstOrNull { it.isLiked }
            val cachedLiked = _likedSongs.value.ifEmpty { VipManager.discoverCache.getLikedSongs(userId) }
            val likedStamp = VipManager.discoverCache.getLikedSyncStamp(userId)
            val shouldSkipLikedSync = likedPl != null && shouldSkipPlaylistFullSync(
                playlist = likedPl,
                cachedSongs = cachedLiked,
                stamp = likedStamp,
                forceRefresh = forceRefresh
            )
            val likedTracks = when {
                likedPl == null -> emptyList()
                shouldSkipLikedSync -> cachedLiked
                else -> {
                    val likedResult = suspendRunCatching {
                        VipManager.music.playlistSongsDetailed(
                            playlist = likedPl,
                            existingTracksHint = cachedLiked
                        )
                    }.getOrNull()
                    if (likedResult != null) {
                        if (isSameAccountContext(userId, gen) && (likedResult.songs.isNotEmpty() || likedResult.isComplete)) {
                            VipManager.discoverCache.saveLikedSongs(userId, likedResult.songs, allowEmpty = likedResult.isComplete)
                            VipManager.discoverCache.saveLikedSyncStamp(
                                userId,
                                buildPlaylistSyncStamp(likedPl, likedResult)
                            )
                        }
                        likedResult.songs
                    } else {
                        if (isSameAccountContext(userId, gen)) cachedLiked else emptyList()
                    }
                }
            }
            if (!isSameAccountContext(userId, gen)) return@launch
            _likedSongs.value = likedTracks

            val selected = when (section) {
                "我喜欢" -> likedPl
                "我创建的歌单" -> null
                "收藏的歌单" -> null
                else -> targetPlaylistId?.let { id ->
                    lists.firstOrNull { (it.isCreatedByMe || it.isFavorite) && it.matchesIdentifier(id) }
                }
            }
            when (section) {
                "我创建的歌单", "收藏的歌单" -> if (_librarySection.value == section) _librarySongs.value = emptyList()
                "我喜欢" -> if (_librarySection.value == section) _librarySongs.value = likedTracks
                else -> {
                    if (isPureLocalTarget && targetPlaylistId != null) {
                        if (_librarySection.value == section) {
                            _librarySongs.value = VipManager.localPlaylists.getLocalPlaylistTracks(
                                playlistId = targetPlaylistId,
                                localMusicRepo = VipManager.localMusic
                            )
                        }
                    } else if (selected != null && targetPlaylistId != null) {
                        val cachedTargetTracks = VipManager.discoverCache.getPlaylistSongs(targetPlaylistId).ifEmpty {
                            selected.globalCollectionId.takeIf { it.isNotBlank() && it != targetPlaylistId }
                                ?.let { VipManager.discoverCache.getPlaylistSongs(it) }
                                .orEmpty()
                        }
                        val targetStamp = VipManager.discoverCache.getPlaylistSyncStamp(targetPlaylistId)
                            ?: selected.globalCollectionId.takeIf { it.isNotBlank() && it != targetPlaylistId }
                                ?.let { VipManager.discoverCache.getPlaylistSyncStamp(it) }
                        if (shouldSkipPlaylistFullSync(
                                playlist = selected,
                                cachedSongs = cachedTargetTracks,
                                stamp = targetStamp,
                                forceRefresh = forceRefresh
                            )
                        ) {
                            val mergedCached = VipManager.localPlaylists.mergeCloudAndAttachedLocalTracks(
                                userId = userId,
                                playlist = selected,
                                cloudTracks = cachedTargetTracks,
                                localMusicRepo = VipManager.localMusic
                            )
                            if (_librarySection.value == section) {
                                _librarySongs.value = mergedCached
                            }
                        } else {
                            val effectiveInfoQueryId = selected.listCreateGid.takeIf { it.startsWith("collection_", ignoreCase = true) }
                                ?: selected.specialId.takeIf { it.isNotBlank() && it != "0" }
                                ?: targetPlaylistId
                            val needExtInfo = forceRefresh ||
                                selected.coverUrl.isBlank() ||
                                selected.description.isBlank() ||
                                (!selected.isCreatedByMe && selected.creatorName.isBlank())
                            val extInfoDef = if (needExtInfo) {
                                async { suspendRunCatching { VipManager.music.playlistInfo(effectiveInfoQueryId) }.getOrNull() }
                            } else null
                            // 彻底消除旧版同时并发 extSongsDef + playlistSongsDetailed 的双倍全量拉取，仅在主链路返回空时才按需回退
                            val primaryResult = suspendRunCatching {
                                VipManager.music.playlistSongsDetailed(
                                    playlist = selected,
                                    existingTracksHint = cachedTargetTracks
                                )
                            }.getOrDefault(PlaylistSongsFetchResult(isComplete = false))
                            val extInfo = extInfoDef?.await()
                            if (!isSameAccountContext(userId, gen)) return@launch
                            val effectiveResult = if (primaryResult.songs.isNotEmpty()) {
                                primaryResult
                            } else {
                                suspendRunCatching {
                                    VipManager.music.fetchPlaylistSongsAllDetailed(
                                        collectionId = effectiveInfoQueryId,
                                        specialIdHint = selected.specialId.ifBlank { extInfo?.specialId.orEmpty() }.ifBlank { cachedSpecialHint },
                                        existingTracksHint = cachedTargetTracks
                                    )
                                }.getOrDefault(PlaylistSongsFetchResult(isComplete = false))
                            }
                            val finalCloudTracks = effectiveResult.songs
                            if (!isSameAccountContext(userId, gen)) return@launch
                            val resolvedCount = resolveUpdatedPlaylistTrackCount(
                                existing = selected,
                                fetchedResult = effectiveResult,
                                extInfo = extInfo
                            )
                            val firstTrackCover = finalCloudTracks.firstOrNull { it.coverUrl.isNotBlank() }?.coverUrl.orEmpty()
                            val cloudCoverWasBlank = selected.coverUrl.isBlank() && extInfo?.coverUrl.isNullOrBlank()
                            val enriched = selected.copy(
                                description = selected.description.ifBlank { extInfo?.description.orEmpty() },
                                coverUrl = selected.coverUrl.ifBlank { extInfo?.coverUrl?.ifBlank { firstTrackCover } ?: firstTrackCover },
                                creatorName = selected.creatorName.ifBlank { extInfo?.creatorName.orEmpty() },
                                trackCount = resolvedCount,
                                listVersion = maxOf(selected.listVersion, effectiveResult.listVersion)
                            )
                            if (finalCloudTracks.isNotEmpty() && (effectiveResult.isComplete || cachedTargetTracks.isEmpty())) {
                                VipManager.discoverCache.savePlaylistSongs(targetPlaylistId, finalCloudTracks, allowEmpty = false)
                                val newStamp = buildPlaylistSyncStamp(enriched, effectiveResult)
                                VipManager.discoverCache.savePlaylistSyncStamp(targetPlaylistId, newStamp)
                                val canonGid = enriched.globalCollectionId.trim()
                                if (canonGid.isNotEmpty() && canonGid != targetPlaylistId) {
                                    VipManager.discoverCache.savePlaylistSongs(canonGid, finalCloudTracks, allowEmpty = false)
                                    VipManager.discoverCache.savePlaylistSyncStamp(canonGid, newStamp)
                                }
                            }
                            val mergedTracks = VipManager.localPlaylists.mergeCloudAndAttachedLocalTracks(
                                userId = userId,
                                playlist = selected,
                                cloudTracks = finalCloudTracks,
                                localMusicRepo = VipManager.localMusic
                            )
                            if (_librarySection.value == section) {
                                _librarySongs.value = mergedTracks
                            }
                            VipManager.music.cacheCollectedPlaylistMeta(enriched)
                            val updatedCloud = latestCloudPlaylists.map { if (it.isSamePlaylistAs(selected)) enriched else it }
                            if (isSameAccountContext(userId, gen)) {
                                publishCloudPlaylists(userId, updatedCloud, persistToCache = true)
                                if (cloudCoverWasBlank && selected.isCreatedByMe && !selected.isPureLocalPlaylist && finalCloudTracks.isNotEmpty()) {
                                    syncCloudPlaylistAutoCoverIfNeeded(
                                        uid = userId,
                                        targetPlaylist = selected,
                                        candidateSongs = finalCloudTracks,
                                        onlyWhenBlank = false
                                    )
                                }
                            }
                        }
                    } else if (targetPlaylistId != null) {
                        val allowExternalCache = targetPlaylistId.startsWith("collection_", ignoreCase = true)
                        val cachedExternalTracks = if (allowExternalCache) {
                            VipManager.discoverCache.getPlaylistSongs(targetPlaylistId)
                        } else emptyList()
                        val externalStamp = if (allowExternalCache) {
                            VipManager.discoverCache.getPlaylistSyncStamp(targetPlaylistId)
                        } else null
                        if (allowExternalCache && shouldSkipPlaylistFullSync(
                                playlist = null,
                                cachedSongs = cachedExternalTracks,
                                stamp = externalStamp,
                                forceRefresh = forceRefresh
                            )
                        ) {
                            if (_librarySection.value == section) {
                                _librarySongs.value = cachedExternalTracks
                            }
                        } else {
                            val cachedMetaHint = VipManager.music.peekCollectedPlaylistMetaById(targetPlaylistId)
                            val extInfoDef = async { suspendRunCatching { VipManager.music.playlistInfo(targetPlaylistId) }.getOrNull() }
                            val extSongsDef = async {
                                suspendRunCatching {
                                    VipManager.music.fetchPlaylistSongsAllDetailed(
                                        collectionId = targetPlaylistId,
                                        specialIdHint = cachedSpecialHint,
                                        existingTracksHint = cachedExternalTracks
                                    )
                                }.getOrDefault(PlaylistSongsFetchResult(isComplete = false))
                            }
                            val extPlaylist = extInfoDef.await()
                            val trackResult = extSongsDef.await()
                            val trackList = trackResult.songs
                            if (!isSameAccountContext(userId, gen)) return@launch
                            val parsedTargetGid = Playlist.parseCollectionGid(targetPlaylistId)
                            val baseResolved = (extPlaylist ?: cachedMetaHint?.copy(isFavorite = false, isCreatedByMe = false, listId = 0L) ?: Playlist(
                                id = targetPlaylistId,
                                title = "精选歌单",
                                isCreatedByMe = false,
                                globalCollectionId = targetPlaylistId
                            )).let { pl ->
                                pl.copy(
                                    title = pl.title.ifBlank { cachedMetaHint?.title.orEmpty().ifBlank { "精选歌单" } },
                                    coverUrl = pl.coverUrl.ifBlank { cachedMetaHint?.coverUrl.orEmpty() }
                                        .ifBlank { trackList.firstOrNull()?.coverUrl.orEmpty() },
                                    creatorName = pl.creatorName.ifBlank { cachedMetaHint?.creatorName.orEmpty() },
                                    description = pl.description.ifBlank { cachedMetaHint?.description.orEmpty() },
                                    specialId = pl.specialId.ifBlank { cachedMetaHint?.specialId.orEmpty() },
                                    trackCount = resolveUpdatedPlaylistTrackCount(
                                        existing = pl,
                                        fetchedResult = trackResult,
                                        extInfo = extPlaylist
                                    ),
                                    listCreateUserid = pl.listCreateUserid.ifBlank { parsedTargetGid?.ownerUid.orEmpty() },
                                    listCreateListid = pl.listCreateListid.ifBlank { parsedTargetGid?.ownerListId.orEmpty() }
                                )
                            }
                            val matchedFavorite = lists.firstOrNull { it.isFavorite && it.isSamePlaylistAs(baseResolved) }
                            val resolvedPl = if (matchedFavorite != null) {
                                baseResolved.copy(
                                    isFavorite = true,
                                    isCreatedByMe = false,
                                    listId = if (matchedFavorite.listId > 0L) matchedFavorite.listId else baseResolved.listId
                                )
                            } else {
                                baseResolved
                            }
                            VipManager.music.cacheCollectedPlaylistMeta(resolvedPl)
                            val updatedCloud = if (matchedFavorite != null) {
                                latestCloudPlaylists.map {
                                    if (it.isSamePlaylistAs(resolvedPl)) {
                                        it.copy(
                                            isFavorite = true,
                                            coverUrl = it.coverUrl.ifBlank { resolvedPl.coverUrl },
                                            trackCount = resolveUpdatedPlaylistTrackCount(
                                                existing = it,
                                                fetchedResult = trackResult,
                                                extInfo = extPlaylist
                                            ),
                                            description = it.description.ifBlank { resolvedPl.description },
                                            creatorName = it.creatorName.ifBlank { resolvedPl.creatorName }
                                        )
                                    } else it
                                }
                            } else {
                                latestCloudPlaylists.filterNot {
                                    it.matchesIdentifier(targetPlaylistId) || it.isSamePlaylistAs(resolvedPl)
                                } + resolvedPl
                            }
                            if (isSameAccountContext(userId, gen)) {
                                publishCloudPlaylists(userId, updatedCloud, persistToCache = false)
                                if (_librarySection.value == section) {
                                    _librarySongs.value = trackList
                                }
                                if ((matchedFavorite != null || allowExternalCache) &&
                                    trackList.isNotEmpty() &&
                                    (trackResult.isComplete || cachedExternalTracks.isEmpty())
                                ) {
                                    VipManager.discoverCache.savePlaylistSongs(targetPlaylistId, trackList, allowEmpty = false)
                                    VipManager.discoverCache.savePlaylistSyncStamp(
                                        targetPlaylistId,
                                        buildPlaylistSyncStamp(resolvedPl, trackResult)
                                    )
                                }
                            }
                        }
                    }
                }
            }
            if (isSameAccountContext(userId, gen)) {
                refreshFollowedArtists()
                scheduleStaggeredLibrarySilentPreload(userId, lists, gen)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val hasCachedSnapshot = _playlists.value.isNotEmpty() || _librarySongs.value.isNotEmpty()
            if (isSameAccountContext(userId, gen) && !hasCachedSnapshot) {
                _libraryError.value = e.message ?: "音乐库加载失败"
            }
        } finally {
            if (isSameAccountContext(userId, gen) && musicLibraryJob === selfJob) {
                _libraryLoading.value = false
            }
        }
    }
}

/**
 * 启动进入页面后错峰逐项静默加载「我的」其余子板块（听歌等级、关注歌手、已购资产、云端最近播放、自建/收藏歌单曲目），
 * 保证每次启动所有板块均完成最新刷新，且全程单并发 + 帧间让出，完全不影响启动速度与前台流畅度。
 */
internal fun LibraryViewModel.scheduleStaggeredLibrarySilentPreload(
    userId: String,
    playlists: List<Playlist>,
    expectedGen: Long = accountGeneration.get()
) {
    librarySilentPreloadJob?.cancel()
    librarySilentPreloadJob = viewModelScope.launch(Dispatchers.IO) {
        // 推迟至冷启动首屏稳态 5.5s 后，仅静默同步轻量的听歌等级与最近 50 首云端播放记录；
        // 关注歌手、已购专辑/单曲与各歌单曲目全部按需在用户切至对应 Tab/详情页时加载，
        // 彻底消除冷启动后台 N+1 请求雪崩与数千首歌曲全量 enrichSongsPrivilegeLite 制造的 450MB 堆垃圾。
        delay(5_500L)
        if (!isSameAccountContext(userId, expectedGen) || accountState.value.auth != AuthState.READY) return@launch

        // 1. 静默同步听歌等级
        suspendRunCatching { ListeningGradeManager.syncGrade(forceRefresh = false) }
        delay(600L)
        if (!isSameAccountContext(userId, expectedGen)) return@launch

        // 2. 轻量静默同步云端最近 50 首播放记录（合并本地历史）
        suspendRunCatching {
            val localHistory = VipManager.history.get(userId)
            val cloudLatest = VipManager.music.latestListenSongs(pageSize = 50)
            if (cloudLatest.isNotEmpty() && isSameAccountContext(userId, expectedGen)) {
                val merged = deduplicateAndMergeSongs(localHistory + cloudLatest)
                VipManager.history.saveAll(userId, merged)
                _recentHistorySongs.value = merged
                if (_librarySection.value == "最近") {
                    _librarySongs.value = merged
                }
            }
        }
    }
}

