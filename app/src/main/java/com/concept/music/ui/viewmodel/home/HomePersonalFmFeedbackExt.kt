package com.concept.music.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.concept.music.data.kugou.AuthState
import com.concept.music.data.kugou.LocalBlacklistFilter
import com.concept.music.data.kugou.MAX_PAST_DAILY_HISTORY_DAYS
import com.concept.music.data.kugou.fetchDailyRecommendHistoryList
import com.concept.music.data.kugou.fetchDailyRecommendHistorySongs
import com.concept.music.data.kugou.sendPersonalFmFeedback
import com.concept.music.data.kugou.suspendRunCatching
import com.concept.music.data.kugou.today
import com.concept.music.data.model.BlacklistEntry
import com.concept.music.data.model.DailyHistoryEntry
import com.concept.music.data.model.FmChannel
import com.concept.music.data.model.PlaylistItem
import com.concept.music.data.model.RankItem
import com.concept.music.data.model.Song
import com.concept.music.data.recommendation.PersonalRecommendationEngine
import com.concept.music.data.recommendation.PersonalTasteProfileRepository
import com.concept.music.data.recommendation.RecommendationMode
import com.concept.music.data.repository.isSameMusicTrack
import com.concept.music.data.vip.VipManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap


internal fun HomeViewModel.dislikeSongJobKey(song: Song): String =
    "song:" + song.hash.ifBlank { song.mixSongId.ifBlank { song.id } }.trim().lowercase()

internal fun HomeViewModel.dislikeArtistJobKey(artistKey: String): String =
    "artist:" + artistKey.trim().lowercase()

/**
 * 猜你喜欢负反馈 — 「不听这首歌」：
 * 1. 立即同步剔除本地队列并毫秒级切歌；
 * 2. 异步向酷狗私人 FM 引擎上报 action="garbage" 并写入猜你喜欢专属云端黑名单（KG-TID=474）；
 * 3. 若剩余待播曲目不足 4 首，后台自动按当前模式静默续池。
 */
internal fun HomeViewModel.dislikeCurrentPersonalFmSongImpl(
    song: Song,
    onNextPlay: (Song, List<Song>) -> Unit = { _, _ -> },
    onFeedbackMessage: (String) -> Unit = {}
): PersonalFmDislikeUndoToken {
    val uid = accountState.value.currentId
    val gen = accountGeneration.get()
    val isLoggedIn = accountState.value.auth == AuthState.READY
    val prevList = _personalFmSongs.value
    val prevIndex = _personalFmIndex.value
    val remaining = prevList.filterNot {
        it.id == song.id || (song.hash.isNotBlank() && it.hash.equals(song.hash, ignoreCase = true))
    }
    LocalBlacklistFilter.addSong(song)
    _personalFmSongs.value = remaining
    val nextIdx = prevIndex.coerceIn(0, (remaining.size - 1).coerceAtLeast(0))
    _personalFmIndex.value = nextIdx
    VipManager.discoverCache.savePersonalFm(uid, remaining)

    val immediateNext = remaining.getOrNull(nextIdx) ?: remaining.firstOrNull()
    if (immediateNext != null) {
        onNextPlay(immediateNext, remaining)
    }
    onFeedbackMessage(
        if (isLoggedIn) "已减少《${song.title}》及同类推荐" else "已跳过《${song.title}》并减少本机推送"
    )

    val initPref = VipManager.recommendationPrefs.currentPreference(uid)
    val initMeta = VipManager.songTagCache.resolveFast(song, loadDiskIfNeeded = false)
    val wasReducedProbe = initPref.mode == RecommendationMode.DISCOVERY &&
        initMeta.languageCode.isNotBlank() &&
        initPref.weightForCode(initMeta.languageCode) in 1..49

    val jobKey = dislikeSongJobKey(song)
    fmDislikeJobs.remove(jobKey)?.cancel()
    val dislikeJob = viewModelScope.launch(Dispatchers.IO) {
        val selfJob = coroutineContext[Job]
        try {
            val poolId = _fmSongPoolId.value
            val pref = VipManager.recommendationPrefs.currentPreference(uid)
            val meta = VipManager.songTagCache.resolveFast(song)
            val isReducedProbe = wasReducedProbe || (pref.mode == RecommendationMode.DISCOVERY &&
                meta.languageCode.isNotBlank() &&
                pref.weightForCode(meta.languageCode) in 1..49)
            if (!isActive || accountState.value.currentId != uid || accountGeneration.get() != gen) return@launch
            VipManager.tasteProfile.recordExplicitDislike(
                userId = uid,
                song = song,
                meta = meta,
                isArtistDislike = false,
                isReducedLanguageProbe = isReducedProbe
            )

            val feedbackSongs = suspendRunCatching {
                VipManager.music.sendPersonalFmFeedback(
                    action = "garbage",
                    song = song,
                    songPoolId = poolId
                )
            }.getOrDefault(emptyList())

            if (!isActive || accountState.value.currentId != uid || accountGeneration.get() != gen) return@launch
            VipManager.recommendationPrefs.addBlockedSong(
                userId = uid,
                song = song,
                musicRepo = VipManager.music,
                isLoggedIn = isLoggedIn,
                moduleId = 474
            )

            if (isActive && accountState.value.currentId == uid && accountGeneration.get() == gen && _personalFmSongs.value.size < 4) {
                val replenished = fetchPersonalizedFmBatch(
                    userId = uid,
                    modeCode = poolId,
                    size = 20
                ).ifEmpty {
                    feedbackSongs.filterNot { s ->
                        VipManager.recommendationPrefs.isHardBlocked(s, VipManager.songTagCache.resolveFast(s), pref)
                    }
                }
                if (replenished.isNotEmpty() && accountState.value.currentId == uid && accountGeneration.get() == gen) {
                    val cur = _personalFmSongs.value
                    val curHashes = cur.map { (it.hash.ifBlank { it.id }).lowercase() }.toHashSet()
                    val merged = cur + replenished.filter { (it.hash.ifBlank { it.id }).lowercase() !in curHashes }
                    _personalFmSongs.value = merged
                    mergePersonalFmReasons(replenished, replaceAll = false)
                    VipManager.discoverCache.savePersonalFm(uid, merged)
                    if (cur.isEmpty()) {
                        val first = merged.first()
                        _personalFmIndex.value = 0
                        VipManager.tasteProfile.markSingleTrackExposed(uid, first)
                        withContext(Dispatchers.Main) {
                            onNextPlay(first, merged)
                        }
                    }
                }
            }
        } finally {
            if (selfJob != null) {
                fmDislikeJobs.remove(jobKey, selfJob)
            }
        }
    }
    fmDislikeJobs[jobKey] = dislikeJob
    return PersonalFmDislikeUndoToken(
        dislikedSong = song,
        isArtistDislike = false,
        previousQueue = prevList,
        previousIndex = prevIndex,
        isReducedLanguageProbe = wasReducedProbe
    )
}

/**
 * 猜你喜欢负反馈 — 「少推该歌手」：
 * 1. 立即清空当前猜你喜欢队列中该歌手的所有曲目并切歌；
 * 2. 上报私人 FM garbage + black_singer 负反馈 + 云端黑名单 singer (KG-TID=474) + 追加合并 inactive_singerlist；
 * 3. 后台立即补拉不含该歌手的新推荐池。
 */
internal fun HomeViewModel.dislikeCurrentPersonalFmArtistImpl(
    song: Song,
    onNextPlay: (Song, List<Song>) -> Unit = { _, _ -> },
    onFeedbackMessage: (String) -> Unit = {}
): PersonalFmDislikeUndoToken {
    val uid = accountState.value.currentId
    val gen = accountGeneration.get()
    val isLoggedIn = accountState.value.auth == AuthState.READY
    val primaryArtist = song.artist.split("、", "/", ",", "&").firstOrNull()?.trim().orEmpty().ifBlank { song.artist.trim() }
    val artistKey = song.artistId.trim().takeIf { it.isNotBlank() && it != "0" } ?: primaryArtist
    val prevList = _personalFmSongs.value
    val prevIndex = _personalFmIndex.value

    LocalBlacklistFilter.addArtist(artistId = artistKey, artistName = primaryArtist)
    val remaining = LocalBlacklistFilter.filterSongs(prevList)
    _personalFmSongs.value = remaining
    val nextIdx = prevIndex.coerceIn(0, (remaining.size - 1).coerceAtLeast(0))
    _personalFmIndex.value = nextIdx
    VipManager.discoverCache.savePersonalFm(uid, remaining)

    val immediateNext = remaining.getOrNull(nextIdx) ?: remaining.firstOrNull()
    if (immediateNext != null) {
        onNextPlay(immediateNext, remaining)
    }
    onFeedbackMessage(
        if (primaryArtist.isNotBlank()) "已减少推荐歌手「$primaryArtist」的作品" else "已减少该歌手推荐"
    )

    val initPref = VipManager.recommendationPrefs.currentPreference(uid)
    val initMeta = VipManager.songTagCache.resolveFast(song, loadDiskIfNeeded = false)
    val wasReducedProbe = initPref.mode == RecommendationMode.DISCOVERY &&
        initMeta.languageCode.isNotBlank() &&
        initPref.weightForCode(initMeta.languageCode) in 1..49

    val jobKey = dislikeArtistJobKey(artistKey)
    fmDislikeJobs.remove(jobKey)?.cancel()
    val dislikeJob = viewModelScope.launch(Dispatchers.IO) {
        val selfJob = coroutineContext[Job]
        try {
            val poolId = _fmSongPoolId.value
            val pref = VipManager.recommendationPrefs.currentPreference(uid)
            val meta = VipManager.songTagCache.resolveFast(song)
            val isReducedProbe = wasReducedProbe || (pref.mode == RecommendationMode.DISCOVERY &&
                meta.languageCode.isNotBlank() &&
                pref.weightForCode(meta.languageCode) in 1..49)
            if (!isActive || accountState.value.currentId != uid || accountGeneration.get() != gen) return@launch
            VipManager.tasteProfile.recordExplicitDislike(
                userId = uid,
                song = song,
                meta = meta,
                isArtistDislike = true,
                isReducedLanguageProbe = isReducedProbe
            )

            val feedbackSongs = suspendRunCatching {
                VipManager.music.sendPersonalFmFeedback(
                    action = "garbage",
                    song = song,
                    songPoolId = poolId
                )
            }.getOrDefault(emptyList())

            if (!isActive || accountState.value.currentId != uid || accountGeneration.get() != gen) return@launch
            VipManager.recommendationPrefs.addBlockedArtist(
                userId = uid,
                artistId = artistKey,
                artistName = primaryArtist,
                sampleSong = song,
                musicRepo = VipManager.music,
                isLoggedIn = isLoggedIn,
                moduleId = 474
            )

            if (isActive && accountState.value.currentId == uid && accountGeneration.get() == gen && _personalFmSongs.value.size < 5) {
                val freshBatch = fetchPersonalizedFmBatch(
                    userId = uid,
                    modeCode = poolId,
                    size = 20
                ).ifEmpty {
                    feedbackSongs.filterNot { s ->
                        VipManager.recommendationPrefs.isHardBlocked(s, VipManager.songTagCache.resolveFast(s), pref)
                    }
                }
                if (freshBatch.isNotEmpty() && accountState.value.currentId == uid && accountGeneration.get() == gen) {
                    val cur = _personalFmSongs.value
                    val curHashes = cur.map { (it.hash.ifBlank { it.id }).lowercase() }.toHashSet()
                    val merged = cur + freshBatch.filter { (it.hash.ifBlank { it.id }).lowercase() !in curHashes }
                    _personalFmSongs.value = merged
                    mergePersonalFmReasons(freshBatch, replaceAll = false)
                    VipManager.discoverCache.savePersonalFm(uid, merged)
                    if (cur.isEmpty()) {
                        val first = merged.first()
                        _personalFmIndex.value = 0
                        VipManager.tasteProfile.markSingleTrackExposed(uid, first)
                        withContext(Dispatchers.Main) {
                            onNextPlay(first, merged)
                        }
                    }
                }
            }
        } finally {
            if (selfJob != null) {
                fmDislikeJobs.remove(jobKey, selfJob)
            }
        }
    }
    fmDislikeJobs[jobKey] = dislikeJob
    return PersonalFmDislikeUndoToken(
        dislikedSong = song,
        isArtistDislike = true,
        targetArtistName = primaryArtist,
        targetArtistKey = artistKey,
        previousQueue = prevList,
        previousIndex = prevIndex,
        isReducedLanguageProbe = wasReducedProbe
    )
}

/**
 * 撤销刚才在猜你喜欢中触发的「不听这首 / 少推该歌手」操作
 */
internal fun HomeViewModel.undoPersonalFmDislikeImpl(
    token: PersonalFmDislikeUndoToken,
    onRestored: (Song, List<Song>) -> Unit = { _, _ -> }
) {
    val uid = accountState.value.currentId
    val gen = accountGeneration.get()
    val song = token.dislikedSong
    // 先取消并接管在途 dislike 协程，彻底杜绝撤销与在途写入并发造成的时序反转
    val jobKey = if (token.isArtistDislike) {
        dislikeArtistJobKey(token.targetArtistKey)
    } else {
        dislikeSongJobKey(song)
    }
    val pendingDislikeJob = fmDislikeJobs.remove(jobKey)
    pendingDislikeJob?.cancel()

    val entryToRemove = if (token.isArtistDislike) {
        BlacklistEntry(
            key = token.targetArtistKey,
            name = token.targetArtistName,
            label = "singer"
        )
    } else {
        val songKey = song.hash.ifBlank { song.mixSongId }.trim().lowercase()
        BlacklistEntry(
            key = songKey,
            name = "${song.artist} - ${song.title}",
            label = "song",
            mixSongId = song.mixSongId
        )
    }
    if (token.isArtistDislike) {
        LocalBlacklistFilter.removeArtistEntry(entryToRemove)
    } else {
        LocalBlacklistFilter.removeSongEntry(entryToRemove)
    }
    val restoredList = token.previousQueue.ifEmpty {
        (listOf(song) + _personalFmSongs.value).distinctBy { (it.hash.ifBlank { it.id }).lowercase() }
    }
    val restoredIndex = token.previousIndex.coerceIn(0, (restoredList.size - 1).coerceAtLeast(0))
    _personalFmSongs.value = restoredList
    _personalFmIndex.value = restoredIndex
    VipManager.discoverCache.savePersonalFm(uid, restoredList)
    onRestored(song, restoredList)

    val isLoggedIn = accountState.value.auth == AuthState.READY
    viewModelScope.launch(Dispatchers.IO) {
        // 等待在途 dislike 协程彻底收束后再执行黑名单移除，保证严格偏序
        pendingDislikeJob?.join()
        if (accountState.value.currentId != uid || accountGeneration.get() != gen) return@launch
        val meta = VipManager.songTagCache.resolveFast(song)
        val pref = VipManager.recommendationPrefs.currentPreference(uid)
        val effectiveReducedProbe = token.isReducedLanguageProbe || (
            pref.mode == RecommendationMode.DISCOVERY &&
                meta.languageCode.isNotBlank() &&
                pref.weightForCode(meta.languageCode) in 1..49
            )
        VipManager.tasteProfile.rollbackExplicitDislike(
            userId = uid,
            song = song,
            meta = meta,
            isArtistDislike = token.isArtistDislike,
            isReducedLanguageProbe = effectiveReducedProbe
        )
        VipManager.recommendationPrefs.removeBlacklistEntry(
            userId = uid,
            entry = entryToRemove,
            sampleSong = song,
            musicRepo = VipManager.music,
            isLoggedIn = isLoggedIn,
            moduleId = 474
        )
    }
}

/**
 * 切换猜你喜欢推荐模式（0=默认平衡 / 1=偏好熟悉 / 2=更多尝鲜）：
 * 同步持久化并更新酷狗云端用户偏好与私人 FM 曲池，立即按端云混合引擎拉取整批新推荐歌曲。
 */
internal fun HomeViewModel.switchPersonalFmPoolImpl(
    poolId: Int,
    onLoaded: (List<Song>) -> Unit = {}
) {
    val coerced = poolId.coerceIn(0, 2)
    if (_fmSongPoolId.value == coerced && _personalFmSongs.value.isNotEmpty() && !_personalFmRefreshing.value) {
        onLoaded(_personalFmSongs.value)
        return
    }
    val uid = accountState.value.currentId
    val isLoggedIn = accountState.value.auth == AuthState.READY
    val previousBatch = _personalFmSongs.value
    recordSessionShownFm(previousBatch)
    val (hardExcludeKeys, hardExcludeTrackKeys) = buildExcludeKeyPairs(previousBatch)
    val (sessKeys, sessTrackKeys) = snapshotSessionShownFm()
    VipManager.music.seedSeenPersonalFmHashes(previousBatch.mapNotNull { it.hash.takeIf(String::isNotBlank) })
    _fmSongPoolId.value = coerced
    fmPoolJob?.cancel()
    fmPoolJob = viewModelScope.launch(Dispatchers.IO) {
        val selfJob = coroutineContext[Job]
        _personalFmRefreshing.value = true
        try {
            VipManager.recommendationPrefs.updateMode(
                userId = uid,
                mode = RecommendationMode.fromCode(coerced),
                musicRepo = VipManager.music,
                isLoggedIn = isLoggedIn
            )
            val nextBatch = fetchPersonalizedFmBatch(
                userId = uid,
                modeCode = coerced,
                size = 20,
                extraExcludeKeys = hardExcludeKeys,
                extraExcludeTrackKeys = hardExcludeTrackKeys,
                sessionExcludeKeys = sessKeys,
                sessionExcludeTrackKeys = sessTrackKeys,
                hardExcludeSongs = previousBatch
            )
            if (accountState.value.currentId == uid && nextBatch.isNotEmpty()) {
                _personalFmSongs.value = nextBatch
                _personalFmIndex.value = 0
                mergePersonalFmReasons(nextBatch, replaceAll = true)
                recordSessionShownFm(nextBatch)
                VipManager.tasteProfile.markSingleTrackExposed(uid, nextBatch.first())
                VipManager.music.seedSeenPersonalFmHashes(nextBatch.mapNotNull { it.hash.takeIf(String::isNotBlank) })
                VipManager.discoverCache.savePersonalFm(uid, nextBatch)
            }
        } finally {
            if (fmPoolJob === selfJob) {
                _personalFmRefreshing.value = false
            }
        }
        withContext(Dispatchers.Main) {
            onLoaded(_personalFmSongs.value)
        }
    }
}

