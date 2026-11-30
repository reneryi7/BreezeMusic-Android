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

// ==================== Tier 1 #2: 歌单编辑与云端排序 ====================

internal fun LibraryViewModel.updatePlaylistMetaImpl(
    playlist: Playlist,
    newName: String,
    newIntro: String,
    onResult: (Boolean, String) -> Unit = { _, _ -> }
) {
    val trimmedName = newName.trim()
    if (trimmedName.isBlank()) {
        onResult(false, "歌单名称不能为空")
        return
    }
    // 纯本地歌单仅更新本机记录，绝不触发云端同步
    if (playlist.isPureLocalPlaylist) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = VipManager.localPlaylists.updateLocalPlaylistMeta(
                playlistId = playlist.id,
                newTitle = trimmedName,
                newDescription = newIntro.trim()
            )
            withContext(Dispatchers.Main) {
                if (ok) refreshMergedPlaylistsFromLocalStore()
                onResult(ok, if (ok) "本地歌单信息已保存" else "更新本地歌单信息失败")
            }
        }
        return
    }
    if (accountState.value.auth != AuthState.READY) {
        onResult(false, "请先登录酷狗账号")
        return
    }
    val uid = accountState.value.currentId
    viewModelScope.launch(Dispatchers.IO) {
        val result = suspendRunCatching {
            VipManager.music.updatePlaylistInfo(
                playlist = playlist,
                newName = trimmedName,
                newIntro = newIntro.trim()
            )
        }
        val ok = result.getOrDefault(false)
        if (ok && accountState.value.currentId == uid) {
            val updatedCloud = latestCloudPlaylists.map { pl ->
                if (pl.isSamePlaylistAs(playlist)) {
                    pl.copy(title = trimmedName, description = newIntro.trim())
                } else pl
            }
            publishCloudPlaylists(uid, updatedCloud, persistToCache = true)
        }
        val errMsg = result.exceptionOrNull()?.message
        withContext(Dispatchers.Main) {
            onResult(ok, if (ok) "歌单信息已更新" else (errMsg ?: "更新歌单信息失败，请稍后重试"))
        }
    }
}

internal fun LibraryViewModel.hasCustomPlaylistCoverImpl(
    playlist: Playlist?,
    fallbackPlaylistId: String = "",
    overrides: Map<String, String> = customCoverOverrides.value
): Boolean {
    if (VipManager.playlistCoverOverrides.hasOverrideCover(
            userId = accountState.value.currentId,
            playlist = playlist,
            fallbackPlaylistId = fallbackPlaylistId,
            snapshot = overrides
        )
    ) {
        return true
    }
    val authoritative = playlist?.let { pl ->
        latestCloudPlaylists.firstOrNull { it.isSamePlaylistAs(pl) }
    } ?: playlist
    return authoritative?.isCustomCoverApplied == true
}

/**
 * 当自建云端歌单（含「我喜欢」）未设置自定义封面时，自动将最新歌曲的标准封面同步至本地状态、磁盘缓存与酷狗云端 (`/v1/modify_list_pic`)：
 * - 已设置本机或云端自定义封面时严格保护、绝不覆盖；
 * - 纯本地歌单或无登录态时绝不发起云端请求；
 * - 候选歌曲已带有效封面时 0ms 即时刷新本地状态，并异步完成封面补全与云端同步。
 */
internal fun LibraryViewModel.syncCloudPlaylistAutoCoverIfNeeded(
    uid: String?,
    targetPlaylist: Playlist,
    candidateSongs: List<Song>,
    onlyWhenBlank: Boolean = false
) {
    if (targetPlaylist.isPureLocalPlaylist) return
    if (!targetPlaylist.isCreatedByMe && !targetPlaylist.isLiked) return
    val authoritative = latestCloudPlaylists.firstOrNull { it.isSamePlaylistAs(targetPlaylist) } ?: targetPlaylist
    val fallbackId = if (authoritative.isLiked) "like" else authoritative.id
    if (hasCustomPlaylistCover(authoritative, fallbackPlaylistId = fallbackId)) return
    if (onlyWhenBlank && authoritative.coverUrl.isNotBlank()) return

    val cloudCandidates = candidateSongs.filterNot { it.isLocalSong }
    if (cloudCandidates.isEmpty()) return

    val immediateCover = cloudCandidates.firstNotNullOfOrNull { song ->
        normalizeKugouStdMusicPicPath(song.coverUrl)?.let { imageUrl(song.coverUrl) }
    }
    if (!immediateCover.isNullOrBlank() && !immediateCover.equals(authoritative.coverUrl, ignoreCase = true)) {
        val updatedCloud = latestCloudPlaylists.map { pl ->
            if (pl.isSamePlaylistAs(authoritative) && !pl.isCustomCoverApplied) {
                pl.copy(coverUrl = immediateCover, hasCustomCover = false)
            } else pl
        }
        if (updatedCloud != latestCloudPlaylists) {
            publishCloudPlaylists(uid, updatedCloud, persistToCache = true)
        }
    }

    if (uid == null || accountState.value.auth != AuthState.READY) return
    if (authoritative.resolveEffectiveListId() <= 0L) return

    viewModelScope.launch(Dispatchers.IO) {
        val resolvedCover = immediateCover
            ?: suspendRunCatching {
                VipManager.music.resolveLatestCloudSongCoverForPlaylistSync(cloudCandidates)
            }.getOrNull()
            ?: return@launch

        if (accounts.state.value.currentId != uid) return@launch
        val latestTarget = latestCloudPlaylists.firstOrNull { it.isSamePlaylistAs(authoritative) } ?: authoritative
        if (hasCustomPlaylistCover(latestTarget, fallbackPlaylistId = fallbackId)) return@launch
        if (onlyWhenBlank && latestTarget.coverUrl.isNotBlank() &&
            !latestTarget.coverUrl.equals(resolvedCover, ignoreCase = true)
        ) {
            return@launch
        }

        if (!resolvedCover.equals(latestTarget.coverUrl, ignoreCase = true)) {
            val updatedCloud = latestCloudPlaylists.map { pl ->
                if (pl.isSamePlaylistAs(latestTarget) && !pl.isCustomCoverApplied) {
                    pl.copy(coverUrl = resolvedCover, hasCustomCover = false)
                } else pl
            }
            if (accounts.state.value.currentId == uid) {
                publishCloudPlaylists(uid, updatedCloud, persistToCache = true)
            }
        }

        suspendRunCatching {
            VipManager.music.syncPlaylistSongCoverOnCloud(latestTarget, resolvedCover)
        }
    }
}

/**
 * 当非自定义封面的云端自建歌单移出曲目后，若被移出的是当前封面对应的顶部歌曲或歌单清空，
 * 自动同步为剩余最新歌曲封面（清空时同步置空本地封面）。
 */
internal fun LibraryViewModel.syncCloudPlaylistCoverAfterTrackRemoval(
    uid: String?,
    targetPlaylist: Playlist,
    removedCloudSongs: List<Song>,
    remainingCloudTracks: List<Song>
) {
    if (targetPlaylist.isPureLocalPlaylist) return
    if (!targetPlaylist.isCreatedByMe && !targetPlaylist.isLiked) return
    val authoritative = latestCloudPlaylists.firstOrNull { it.isSamePlaylistAs(targetPlaylist) } ?: targetPlaylist
    val fallbackId = if (authoritative.isLiked) "like" else authoritative.id
    if (hasCustomPlaylistCover(authoritative, fallbackPlaylistId = fallbackId)) return

    if (remainingCloudTracks.isEmpty()) {
        if (authoritative.trackCount <= 0 && authoritative.coverUrl.isNotBlank()) {
            val updatedCloud = latestCloudPlaylists.map { pl ->
                if (pl.isSamePlaylistAs(authoritative) && !pl.isCustomCoverApplied) {
                    pl.copy(coverUrl = "", hasCustomCover = false)
                } else pl
            }
            publishCloudPlaylists(uid, updatedCloud, persistToCache = true)
        }
        return
    }

    val currentPicKey = normalizeKugouStdMusicPicPath(authoritative.coverUrl)
    val removedMatchesCurrentCover = currentPicKey == null || removedCloudSongs.any { removed ->
        normalizeKugouStdMusicPicPath(removed.coverUrl).equals(currentPicKey, ignoreCase = true)
    }
    if (removedMatchesCurrentCover) {
        syncCloudPlaylistAutoCoverIfNeeded(
            uid = uid,
            targetPlaylist = authoritative,
            candidateSongs = remainingCloudTracks,
            onlyWhenBlank = false
        )
    }
}

internal fun LibraryViewModel.resolveEffectivePlaylistCoverImpl(
    playlist: Playlist?,
    fallbackPlaylistId: String = "",
    fallbackSongCover: String = "",
    overrides: Map<String, String> = customCoverOverrides.value
): String {
    val localOverride = VipManager.playlistCoverOverrides.resolveOverrideCoverUri(
        userId = accountState.value.currentId,
        playlist = playlist,
        fallbackPlaylistId = fallbackPlaylistId,
        snapshot = overrides
    )
    if (!localOverride.isNullOrBlank()) return localOverride
    return playlist?.coverUrl?.takeIf { it.isNotBlank() }
        ?: fallbackSongCover.takeIf { it.isNotBlank() }
        ?: ""
}

internal fun LibraryViewModel.resetPlaylistCustomCoverImpl(
    playlist: Playlist?,
    fallbackPlaylistId: String = "",
    fallbackSongs: List<Song> = emptyList(),
    onResult: (Boolean, String) -> Unit = { _, _ -> }
) {
    val uid = accountState.value.currentId
    val isLikedTarget = playlist?.isLiked == true || fallbackPlaylistId == "like"
    viewModelScope.launch(Dispatchers.IO) {
        var resolvedPlaylist = playlist
        if (isLikedTarget && (resolvedPlaylist == null || resolvedPlaylist.resolveEffectiveListId() <= 0L)) {
            resolvedPlaylist = latestCloudPlaylists.firstOrNull { it.isLiked } ?: resolvedPlaylist
        } else if (resolvedPlaylist != null && !resolvedPlaylist.isPureLocalPlaylist) {
            resolvedPlaylist = latestCloudPlaylists.firstOrNull { it.isSamePlaylistAs(resolvedPlaylist) } ?: resolvedPlaylist
        }

        VipManager.playlistCoverOverrides.clearOverrideCover(
            userId = uid,
            playlist = resolvedPlaylist,
            fallbackPlaylistId = fallbackPlaylistId
        )

        if (resolvedPlaylist?.isPureLocalPlaylist == true ||
            LocalPlaylistRepository.isPureLocalPlaylistId(fallbackPlaylistId)
        ) {
            val targetId = resolvedPlaylist?.id?.ifBlank { fallbackPlaylistId } ?: fallbackPlaylistId
            VipManager.localPlaylists.refreshLocalPlaylistAutoCover(targetId, VipManager.localMusic)
            refreshMergedPlaylistsFromLocalStore(uid)
            withContext(Dispatchers.Main) {
                onResult(true, "已恢复默认封面，将自动同步最新歌曲封面")
            }
            return@launch
        }

        val targetPlaylist = resolvedPlaylist
        val candidateSongs = fallbackSongs.filterNot { it.isLocalSong }.ifEmpty {
            if (targetPlaylist != null && accountState.value.auth == AuthState.READY) {
                suspendRunCatching { VipManager.music.playlistSongs(targetPlaylist) }.getOrDefault(emptyList())
            } else emptyList()
        }
        val latestSongCover = suspendRunCatching {
            VipManager.music.resolveLatestCloudSongCoverForPlaylistSync(candidateSongs)
        }.getOrNull()

        if (targetPlaylist != null && !latestSongCover.isNullOrBlank()) {
            val cloudSynced = if (accountState.value.auth == AuthState.READY && targetPlaylist.resolveEffectiveListId() > 0L) {
                suspendRunCatching {
                    VipManager.music.syncPlaylistSongCoverOnCloud(targetPlaylist, latestSongCover)
                }.getOrDefault(false)
            } else false

            if (accounts.state.value.currentId == uid) {
                val updatedCloud = latestCloudPlaylists.map { pl ->
                    if ((isLikedTarget && pl.isLiked) || pl.isSamePlaylistAs(targetPlaylist)) {
                        pl.copy(coverUrl = latestSongCover, hasCustomCover = false)
                    } else pl
                }
                publishCloudPlaylists(uid, updatedCloud, persistToCache = true)
            }
            val tip = if (cloudSynced) {
                "已恢复默认封面并同步云端"
            } else {
                "已清除自定义封面，本机已同步最新歌曲封面"
            }
            withContext(Dispatchers.Main) { onResult(true, tip) }
        } else {
            if (targetPlaylist != null && accounts.state.value.currentId == uid) {
                val updatedCloud = latestCloudPlaylists.map { pl ->
                    if ((isLikedTarget && pl.isLiked) || pl.isSamePlaylistAs(targetPlaylist)) {
                        pl.copy(coverUrl = "", hasCustomCover = false)
                    } else pl
                }
                publishCloudPlaylists(uid, updatedCloud, persistToCache = true)
            }
            withContext(Dispatchers.Main) {
                onResult(true, "已清除自定义封面，添加新歌后将自动同步歌曲封面")
            }
        }
    }
}

internal fun LibraryViewModel.updatePlaylistCoverImpl(
    playlist: Playlist?,
    fallbackPlaylistId: String = "",
    croppedJpegBytes: ByteArray,
    onResult: (Boolean, String) -> Unit = { _, _ -> }
) {
    if (croppedJpegBytes.isEmpty() || !com.concept.music.util.SecurityGuards.isSafeImagePayload(croppedJpegBytes)) {
        onResult(false, "所选图片数据无效，请重新选择")
        return
    }
    val uid = accountState.value.currentId
    val isLikedTarget = playlist?.isLiked == true || fallbackPlaylistId == "like"
    viewModelScope.launch(Dispatchers.IO) {
        var resolvedPlaylist = playlist
        if (isLikedTarget && (resolvedPlaylist == null || resolvedPlaylist.resolveEffectiveListId() <= 0L)) {
            val cachedLiked = _playlists.value.firstOrNull { it.isLiked }
            if (cachedLiked != null && cachedLiked.resolveEffectiveListId() > 0L) {
                resolvedPlaylist = cachedLiked
            } else if (accountState.value.auth == AuthState.READY) {
                val freshLists = suspendRunCatching { VipManager.music.userPlaylists() }.getOrDefault(emptyList())
                if (freshLists.isNotEmpty() && accounts.state.value.currentId == uid) {
                    publishCloudPlaylists(uid, freshLists, persistToCache = true)
                }
                freshLists.firstOrNull { it.isLiked }?.let { resolvedPlaylist = it }
            }
        }

        // 1. 先写入本机自定义封面覆盖，确保界面 0ms 即时生效，并作为云端受限/审核期兜底
        val savedLocalUri = VipManager.playlistCoverOverrides.saveOverrideCover(
            userId = uid,
            playlist = resolvedPlaylist,
            fallbackPlaylistId = fallbackPlaylistId,
            jpegBytes = croppedJpegBytes
        )
        if (savedLocalUri.isNullOrBlank()) {
            withContext(Dispatchers.Main) {
                onResult(false, "保存本地封面文件失败，请稍后重试")
            }
            return@launch
        }

        val targetPlaylist = resolvedPlaylist
        if (targetPlaylist?.isPureLocalPlaylist == true ||
            accountState.value.auth != AuthState.READY ||
            targetPlaylist == null ||
            targetPlaylist.resolveEffectiveListId() <= 0L
        ) {
            withContext(Dispatchers.Main) {
                onResult(true, "已保存为本机自定义封面")
            }
            return@launch
        }

        val oldCloudCover = targetPlaylist.coverUrl
        val (cloudOk, uploadedFileName) = suspendRunCatching {
            VipManager.music.updatePlaylistCoverOnCloud(targetPlaylist, croppedJpegBytes)
        }.getOrDefault(false to null)

        if (cloudOk && accounts.state.value.currentId == uid) {
            val refreshedLists = suspendRunCatching { VipManager.music.userPlaylists() }.getOrDefault(emptyList())
            val matchedFresh = refreshedLists.firstOrNull {
                (isLikedTarget && it.isLiked) || it.isSamePlaylistAs(targetPlaylist)
            }
            val cloudCoverRefreshed = matchedFresh != null &&
                matchedFresh.coverUrl.isNotBlank() &&
                (!matchedFresh.coverUrl.equals(oldCloudCover, ignoreCase = true) || matchedFresh.isCustomCoverApplied)
            val markedLists = refreshedLists.map { item ->
                if ((isLikedTarget && item.isLiked) || item.isSamePlaylistAs(targetPlaylist)) {
                    val customUrl = if (cloudCoverRefreshed) {
                        item.coverUrl
                    } else {
                        uploadedFileName?.let { fn ->
                            val path = if (fn.startsWith("custom/", ignoreCase = true)) fn else "custom/$fn"
                            imageUrl(path)
                        } ?: item.coverUrl
                    }
                    item.copy(coverUrl = customUrl, hasCustomCover = true)
                } else item
            }
            if (markedLists.isNotEmpty() && accounts.state.value.currentId == uid) {
                publishCloudPlaylists(uid, markedLists, persistToCache = true)
            }
            if (cloudCoverRefreshed) {
                // 云端已立即回显新封面地址，清掉本机兜底覆盖以直接展示云端同步图
                VipManager.playlistCoverOverrides.clearOverrideCover(
                    userId = uid,
                    playlist = matchedFresh,
                    fallbackPlaylistId = fallbackPlaylistId
                )
            }
            val tip = if (cloudCoverRefreshed) {
                "封面已更新并同步云端"
            } else {
                "封面已上传并同步云端（本机已即时生效）"
            }
            withContext(Dispatchers.Main) { onResult(true, tip) }
        } else {
            val tip = if (isLikedTarget) {
                "已更新「我喜欢」本机自定义封面（云端暂不支持同步）"
            } else {
                "云端暂未同步，已先保存为本机自定义封面"
            }
            withContext(Dispatchers.Main) { onResult(true, tip) }
        }
    }
}

internal fun LibraryViewModel.reorderPlaylistSongsImpl(
    playlist: Playlist,
    orderedSongs: List<Song>,
    onResult: (Boolean, String) -> Unit = { _, _ -> }
) {
    if (orderedSongs.size < 2) {
        onResult(false, "曲目数量不足，无需排序")
        return
    }
    val uid = accountState.value.currentId
    // 纯本地歌单：100% 本地保存曲序，绝不同步云端
    if (playlist.isPureLocalPlaylist) {
        viewModelScope.launch(Dispatchers.IO) {
            val ok = VipManager.localPlaylists.reorderLocalPlaylistTracks(playlist.id, orderedSongs)
            withContext(Dispatchers.Main) {
                if (ok && _librarySection.value == "歌单:${playlist.id}") {
                    _librarySongs.value = orderedSongs
                }
                onResult(ok, if (ok) "本地歌单默认排序已保存" else "保存本地顺序失败")
            }
        }
        return
    }
    val cloudOnlyOrdered = orderedSongs.filterNot { it.isLocalSong }
    val hasLocalAttached = orderedSongs.any { it.isLocalSong }
    if (cloudOnlyOrdered.size < 2 && hasLocalAttached) {
        viewModelScope.launch(Dispatchers.IO) {
            VipManager.localPlaylists.saveCloudPlaylistMergedOrder(uid, playlist, orderedSongs)
            withContext(Dispatchers.Main) {
                val sec = _librarySection.value
                if (sec.startsWith("歌单:") && playlist.matchesIdentifier(sec.removePrefix("歌单:"))) {
                    _librarySongs.value = orderedSongs
                }
                onResult(true, "混合歌单曲目顺序已在本机保存")
            }
        }
        return
    }
    if (accountState.value.auth != AuthState.READY) {
        onResult(false, "请先登录酷狗账号")
        return
    }
    viewModelScope.launch(Dispatchers.IO) {
        var resolvedPlaylist = playlist
        if (resolvedPlaylist.isLiked && resolvedPlaylist.resolveEffectiveListId() <= 0L) {
            val matchedLiked = latestCloudPlaylists.firstOrNull { it.isLiked && it.resolveEffectiveListId() > 0L }
                ?: suspendRunCatching { VipManager.music.userPlaylists() }.getOrDefault(emptyList())
                    .also { fresh ->
                        if (fresh.isNotEmpty() && accountState.value.currentId == uid) {
                            publishCloudPlaylists(uid, fresh, persistToCache = true)
                        }
                    }
                    .firstOrNull { it.isLiked && it.resolveEffectiveListId() > 0L }
            if (matchedLiked != null) {
                resolvedPlaylist = matchedLiked
            }
        }

        val result = suspendRunCatching {
            VipManager.music.sortPlaylistTracks(resolvedPlaylist, cloudOnlyOrdered)
        }
        val ok = result.getOrDefault(false)
        if (ok && accountState.value.currentId == uid) {
            // 从权威私有云接口回拉一次最新曲序与真实 fileId，确保后续再次排序或进入页面时与云端 100% 同步
            val refreshedCloudTracks = resolvedPlaylist.resolveEffectiveListId().takeIf { it > 0L }?.let { lid ->
                suspendRunCatching {
                    VipManager.music.fetchCloudPlaylistTracksWithVer(
                        listId = lid,
                        type = if (resolvedPlaylist.isCreatedByMe || resolvedPlaylist.isLiked) 0 else 1
                    ).second
                }.getOrNull()?.takeIf { it.size == cloudOnlyOrdered.size }
            } ?: cloudOnlyOrdered.mapIndexed { idx, s -> s.copy(cloudSortOrder = (idx + 1).toLong()) }

            if (hasLocalAttached) {
                VipManager.localPlaylists.saveCloudPlaylistMergedOrder(uid, resolvedPlaylist, orderedSongs)
            }

            val finalDisplayTracks = if (hasLocalAttached) {
                VipManager.localPlaylists.mergeCloudAndAttachedLocalTracks(
                    userId = uid,
                    playlist = resolvedPlaylist,
                    cloudTracks = refreshedCloudTracks,
                    localMusicRepo = VipManager.localMusic
                )
            } else {
                refreshedCloudTracks
            }

            val sec = _librarySection.value
            val secId = sec.removePrefix("歌单:")
            val matchesCurrentSection = (sec.startsWith("歌单:") && resolvedPlaylist.matchesIdentifier(secId)) ||
                (resolvedPlaylist.isLiked && sec == "我喜欢")
            if (matchesCurrentSection) {
                _librarySongs.value = finalDisplayTracks
            }
            if (resolvedPlaylist.isLiked) {
                _likedSongs.value = refreshedCloudTracks
                VipManager.discoverCache.saveLikedSongs(uid, refreshedCloudTracks)
            } else {
                buildSet {
                    if (resolvedPlaylist.id.isNotBlank()) add(resolvedPlaylist.id.trim())
                    if (resolvedPlaylist.globalCollectionId.isNotBlank()) add(resolvedPlaylist.globalCollectionId.trim())
                    if (resolvedPlaylist.listCreateGid.isNotBlank()) add(resolvedPlaylist.listCreateGid.trim())
                    if (resolvedPlaylist.isCreatedByMe && resolvedPlaylist.listId > 0L) {
                        add(resolvedPlaylist.listId.toString())
                    }
                }.forEach { cacheKey ->
                    VipManager.discoverCache.savePlaylistSongs(cacheKey, refreshedCloudTracks)
                }
            }
        }
        val errMsg = result.exceptionOrNull()?.message
        withContext(Dispatchers.Main) {
            val okTip = if (hasLocalAttached) {
                "云端曲目顺序已同步，本地歌曲顺序已本机保存"
            } else {
                "歌单默认排序已实时同步云端"
            }
            onResult(ok, if (ok) okTip else (errMsg ?: "云端保存顺序失败，请稍后重试"))
        }
    }
}

internal fun LibraryViewModel.reorderUserPlaylistsImpl(
    isCreatedByMe: Boolean,
    orderedSubset: List<Playlist>,
    onResult: (Boolean, String) -> Unit = { _, _ -> }
) {
    val cloudOnlySubset = orderedSubset.filterNot { it.isPureLocalPlaylist }
    if (accountState.value.auth != AuthState.READY) {
        onResult(false, "请先登录酷狗账号")
        return
    }
    if (cloudOnlySubset.size < 2) {
        onResult(false, "云端歌单数量不足，无需排序")
        return
    }
    val uid = accountState.value.currentId
    viewModelScope.launch(Dispatchers.IO) {
        val result = suspendRunCatching {
            VipManager.music.sortUserPlaylists(cloudOnlySubset, isCreatedByMe = isCreatedByMe)
        }
        val ok = result.getOrDefault(false)
        if (ok && accountState.value.currentId == uid) {
            val subsetIds = cloudOnlySubset.map { it.id }.toSet()
            val others = latestCloudPlaylists.filterNot { it.id in subsetIds }
            val mergedCloud = if (isCreatedByMe) {
                val liked = others.filter { it.isLiked }
                val rest = others.filterNot { it.isLiked }
                liked + cloudOnlySubset + rest
            } else {
                others + cloudOnlySubset
            }
            publishCloudPlaylists(uid, mergedCloud, persistToCache = true)
        }
        val errMsg = result.exceptionOrNull()?.message
        withContext(Dispatchers.Main) {
            onResult(ok, if (ok) "歌单排序已同步云端" else (errMsg ?: "歌单排序失败，请稍后重试"))
        }
    }
}
