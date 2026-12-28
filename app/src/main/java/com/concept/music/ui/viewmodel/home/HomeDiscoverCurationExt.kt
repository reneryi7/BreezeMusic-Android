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


internal fun HomeViewModel.clearDiscoverSessionCaches() {
    rankSongsCache.clear()
    refreshedRanksInSession.clear()
    rankVolumesCache.clear()
    rankVolumeSongsCache.clear()
    playlistTagsCache = null
    topPlaylistsCache.clear()
    themePlaylistsCache = null
    themeSongsCache.clear()
    soundEffectPlaylistsCache = null
    sceneCategoriesCache = null
    sceneSubTagCatalogCache.clear()
    scenePlaylistsPoolCache.clear()
    inFlightCurationLoadMoreKeys.clear()
}

internal fun HomeViewModel.peekCachedPlaylistTagsImpl(): List<com.concept.music.data.model.PlaylistTagItem> =
    playlistTagsCache?.takeIf { it.data.size > 2 }?.data.orEmpty()

internal fun HomeViewModel.peekCachedTopSpecialPageImpl(categoryId: Int = 0, sort: Int = 1): HomeViewModel.PagedPlaylistSnapshot? {
    val safeSort = com.concept.music.data.kugou.normalizeSpecialPlaylistSort(sort)
    return topPlaylistsCache["${categoryId}_${safeSort}"]?.takeIf { it.items.isNotEmpty() }
}

internal fun HomeViewModel.peekCachedTopSpecialPlaylistsImpl(categoryId: Int = 0, sort: Int = 1): List<PlaylistItem> =
    peekCachedTopSpecialPage(categoryId, sort)?.items.orEmpty()

internal fun HomeViewModel.peekCachedThemePlaylistsImpl(): List<com.concept.music.data.model.ThemePlaylistItem> =
    themePlaylistsCache?.data.orEmpty()

internal fun HomeViewModel.peekCachedThemePlaylistSongsImpl(themeId: String): List<Song> =
    themeSongsCache[themeId]?.data.orEmpty()

internal fun HomeViewModel.peekCachedSoundEffectPageImpl(): HomeViewModel.PagedPlaylistSnapshot? =
    soundEffectPlaylistsCache?.takeIf { it.items.isNotEmpty() }

internal fun HomeViewModel.peekCachedSoundEffectPlaylistsImpl(): List<PlaylistItem> =
    peekCachedSoundEffectPage()?.items.orEmpty()

internal fun HomeViewModel.peekCachedSceneCategoriesImpl(): List<com.concept.music.data.model.SceneCategoryItem> =
    sceneCategoriesCache?.data.orEmpty()

internal fun HomeViewModel.peekCachedSceneSubTagCatalogImpl(sceneId: String): com.concept.music.data.model.SceneSubTagCatalog? =
    if (sceneId.isBlank()) null else sceneSubTagCatalogCache[sceneId]?.data

internal fun HomeViewModel.peekCachedSceneSubTagsImpl(sceneId: String): List<com.concept.music.data.model.SceneSubTagItem> =
    peekCachedSceneSubTagCatalog(sceneId)?.subTags.orEmpty()

internal fun HomeViewModel.peekCachedScenePlaylistPoolImpl(sceneId: String, tagId: Int = 0): HomeViewModel.PagedScenePoolSnapshot? =
    if (sceneId.isBlank()) null else scenePlaylistsPoolCache["${sceneId}_${tagId}"]?.takeIf { it.entries.isNotEmpty() }

internal fun HomeViewModel.peekCachedScenePlaylistsImpl(sceneId: String, sort: String = "hot", tagId: Int = 0): List<PlaylistItem> {
    val pool = peekCachedScenePlaylistPool(sceneId, tagId) ?: return emptyList()
    return com.concept.music.data.kugou.sortScenePlaylistEntries(pool.entries, sort)
}

internal suspend fun HomeViewModel.loadPlaylistTagsImpl(forceRefresh: Boolean = false): List<com.concept.music.data.model.PlaylistTagItem> {
    if (!forceRefresh) {
        playlistTagsCache?.takeIf { it.isFresh(curationTagsTtlMs) && it.data.size > 2 }?.let { return it.data }
    }
    return withContext(Dispatchers.IO) {
        val fetched = suspendRunCatching { VipManager.music.playlistTags() }.getOrDefault(emptyList())
        if (fetched.size > 2) {
            playlistTagsCache = HomeViewModel.TimedDiscoverEntry(fetched, System.currentTimeMillis())
            fetched
        } else {
            playlistTagsCache?.data ?: listOf(
                com.concept.music.data.model.PlaylistTagItem(0, "推荐", "精选"),
                com.concept.music.data.model.PlaylistTagItem(11292, "Hi-Res", "精选")
            )
        }
    }
}

internal fun HomeViewModel.mergePlaylistSnapshot(
    existing: HomeViewModel.PagedPlaylistSnapshot?,
    pageResp: com.concept.music.data.model.CurationPlaylistPage,
    isAppend: Boolean
): HomeViewModel.PagedPlaylistSnapshot {
    val now = System.currentTimeMillis()
    if (!isAppend || existing == null) {
        if (pageResp.failed) {
            return existing?.copy(failed = true) ?: HomeViewModel.PagedPlaylistSnapshot(failed = true)
        }
        return HomeViewModel.PagedPlaylistSnapshot(
            items = pageResp.items,
            loadedPage = pageResp.page.coerceAtLeast(1),
            hasMore = pageResp.hasMore,
            totalCount = pageResp.totalCount.coerceAtLeast(if (pageResp.hasMore) 0 else pageResp.items.size),
            sessionToken = pageResp.sessionToken,
            sourceChannel = pageResp.sourceChannel,
            cachedAtMs = now,
            failed = false,
            consecutiveNoNew = 0
        )
    }
    if (pageResp.failed) {
        return existing.copy(failed = true)
    }
    val seen = existing.items.asSequence().map { it.id }.toHashSet()
    val added = pageResp.items.filter { seen.add(it.id) }
    val merged = if (added.isEmpty()) existing.items else existing.items + added
    val noNewStreak = if (added.isEmpty()) existing.consecutiveNoNew + 1 else 0
    val effectiveHasMore = pageResp.hasMore && noNewStreak < 2
    val effectiveTotal = maxOf(existing.totalCount, pageResp.totalCount)
        .let { if (!effectiveHasMore && merged.isNotEmpty()) merged.size else it }
    return HomeViewModel.PagedPlaylistSnapshot(
        items = merged,
        loadedPage = pageResp.page.coerceAtLeast(existing.loadedPage + 1),
        hasMore = effectiveHasMore,
        totalCount = effectiveTotal,
        sessionToken = pageResp.sessionToken.ifBlank { existing.sessionToken },
        sourceChannel = pageResp.sourceChannel.ifBlank { existing.sourceChannel },
        cachedAtMs = now,
        failed = false,
        consecutiveNoNew = noNewStreak
    )
}

internal suspend fun HomeViewModel.loadTopSpecialPlaylistsPageImpl(
    categoryId: Int = 0,
    sort: Int = 1,
    loadMore: Boolean = false,
    forceRefresh: Boolean = false
): HomeViewModel.PagedPlaylistSnapshot {
    val safeSort = com.concept.music.data.kugou.normalizeSpecialPlaylistSort(sort)
    val key = "${categoryId}_${safeSort}"
    val existing = topPlaylistsCache[key]
    if (!loadMore && !forceRefresh) {
        existing?.takeIf { it.isFresh(curationCacheTtlMs) && it.items.isNotEmpty() }?.let { return it }
    }
    val lockKey = "special_$key"
    if (loadMore) {
        if (existing == null || !existing.hasMore) return existing ?: HomeViewModel.PagedPlaylistSnapshot()
        if (!inFlightCurationLoadMoreKeys.add(lockKey)) return existing
    }
    return try {
        withContext(Dispatchers.IO) {
            val targetPage = if (loadMore && existing != null) existing.loadedPage + 1 else 1
            val sessionTok = if (loadMore && existing != null) existing.sessionToken else ""
            val prefChannel = if (loadMore && existing != null) existing.sourceChannel else ""
            val resp = suspendRunCatching {
                VipManager.music.topSpecialPlaylistsPage(
                    categoryId = categoryId,
                    sort = safeSort,
                    page = targetPage,
                    pageSize = 30,
                    sessionToken = sessionTok,
                    preferredChannel = prefChannel
                )
            }.getOrElse { com.concept.music.data.model.CurationPlaylistPage(page = targetPage, failed = true) }
            val merged = mergePlaylistSnapshot(existing, resp, isAppend = loadMore)
            if (merged.items.isNotEmpty() && !merged.failed) {
                topPlaylistsCache.put(key, merged)
            }
            merged
        }
    } finally {
        if (loadMore) inFlightCurationLoadMoreKeys.remove(lockKey)
    }
}

internal suspend fun HomeViewModel.loadTopSpecialPlaylistsImpl(
    categoryId: Int = 0,
    sort: Int = 1,
    forceRefresh: Boolean = false
): List<PlaylistItem> = loadTopSpecialPlaylistsPage(
    categoryId = categoryId,
    sort = sort,
    loadMore = false,
    forceRefresh = forceRefresh
).items

internal suspend fun HomeViewModel.loadThemePlaylistsImpl(forceRefresh: Boolean = false): List<com.concept.music.data.model.ThemePlaylistItem> {
    if (!forceRefresh) {
        themePlaylistsCache?.takeIf { it.isFresh(curationCacheTtlMs) && it.data.isNotEmpty() }?.let { return it.data }
    }
    return withContext(Dispatchers.IO) {
        suspendRunCatching { VipManager.music.themePlaylists() }
            .getOrDefault(emptyList())
            .also { if (it.isNotEmpty()) themePlaylistsCache = HomeViewModel.TimedDiscoverEntry(it, System.currentTimeMillis()) }
    }
}

internal suspend fun HomeViewModel.loadThemePlaylistSongsImpl(themeId: String, forceRefresh: Boolean = false): List<Song> {
    if (!forceRefresh) {
        themeSongsCache[themeId]?.takeIf { it.isFresh(curationCacheTtlMs) && it.data.isNotEmpty() }?.let { return it.data }
    }
    return withContext(Dispatchers.IO) {
        suspendRunCatching { VipManager.music.themePlaylistSongs(themeId) }
            .getOrDefault(emptyList())
            .also { if (it.isNotEmpty()) themeSongsCache.put(themeId, HomeViewModel.TimedDiscoverEntry(it, System.currentTimeMillis())) }
    }
}

internal suspend fun HomeViewModel.loadSoundEffectPlaylistsPageImpl(
    loadMore: Boolean = false,
    forceRefresh: Boolean = false
): HomeViewModel.PagedPlaylistSnapshot {
    val existing = soundEffectPlaylistsCache
    if (!loadMore && !forceRefresh) {
        existing?.takeIf { it.isFresh(curationCacheTtlMs) && it.items.isNotEmpty() }?.let { return it }
    }
    val lockKey = "effect"
    if (loadMore) {
        if (existing == null || !existing.hasMore) return existing ?: HomeViewModel.PagedPlaylistSnapshot()
        if (!inFlightCurationLoadMoreKeys.add(lockKey)) return existing
    }
    return try {
        withContext(Dispatchers.IO) {
            val targetPage = if (loadMore && existing != null) existing.loadedPage + 1 else 1
            val resp = suspendRunCatching {
                VipManager.music.soundEffectPlaylistsPage(page = targetPage, pageSize = 30)
            }.getOrElse { com.concept.music.data.model.CurationPlaylistPage(page = targetPage, failed = true) }
            val merged = mergePlaylistSnapshot(existing, resp, isAppend = loadMore)
            if (merged.items.isNotEmpty() && !merged.failed) {
                soundEffectPlaylistsCache = merged
            }
            merged
        }
    } finally {
        if (loadMore) inFlightCurationLoadMoreKeys.remove(lockKey)
    }
}

internal suspend fun HomeViewModel.loadSoundEffectPlaylistsImpl(forceRefresh: Boolean = false): List<PlaylistItem> =
    loadSoundEffectPlaylistsPage(loadMore = false, forceRefresh = forceRefresh).items

internal suspend fun HomeViewModel.loadSceneCategoriesImpl(forceRefresh: Boolean = false): List<com.concept.music.data.model.SceneCategoryItem> {
    if (!forceRefresh) {
        sceneCategoriesCache?.takeIf { it.isFresh(curationTagsTtlMs) && it.data.isNotEmpty() }?.let { return it.data }
    }
    return withContext(Dispatchers.IO) {
        suspendRunCatching { VipManager.music.sceneRankCategories() }
            .getOrDefault(emptyList())
            .also { if (it.isNotEmpty()) sceneCategoriesCache = HomeViewModel.TimedDiscoverEntry(it, System.currentTimeMillis()) }
    }
}

internal suspend fun HomeViewModel.loadSceneSubTagCatalogImpl(
    sceneId: String,
    sceneTitle: String = "",
    forceRefresh: Boolean = false
): com.concept.music.data.model.SceneSubTagCatalog {
    if (sceneId.isBlank()) return com.concept.music.data.model.SceneSubTagCatalog()
    if (!forceRefresh) {
        sceneSubTagCatalogCache[sceneId]
            ?.takeIf { it.isFresh(curationTagsTtlMs) && (it.data.subTags.isNotEmpty() || it.data.officialAllTagIds.isNotEmpty()) }
            ?.let { return it.data }
    }
    return withContext(Dispatchers.IO) {
        suspendRunCatching {
            VipManager.music.sceneRankSubTagCatalog(sceneId, sceneTitle = sceneTitle, forceRefresh = forceRefresh)
        }.getOrElse {
            sceneSubTagCatalogCache[sceneId]?.data ?: com.concept.music.data.model.SceneSubTagCatalog()
        }.also { cat ->
            if (cat.subTags.isNotEmpty() || cat.officialAllTagIds.isNotEmpty()) {
                sceneSubTagCatalogCache.put(sceneId, HomeViewModel.TimedDiscoverEntry(cat, System.currentTimeMillis()))
            }
        }
    }
}

internal suspend fun HomeViewModel.loadSceneSubTagsImpl(
    sceneId: String,
    sceneTitle: String = "",
    forceRefresh: Boolean = false
): List<com.concept.music.data.model.SceneSubTagItem> =
    loadSceneSubTagCatalog(sceneId, sceneTitle, forceRefresh).subTags

internal suspend fun HomeViewModel.loadScenePlaylistsPageImpl(
    sceneId: String,
    sceneTitle: String = "",
    tagId: Int = 0,
    loadMore: Boolean = false,
    forceRefresh: Boolean = false
): HomeViewModel.PagedScenePoolSnapshot {
    if (sceneId.isBlank()) return HomeViewModel.PagedScenePoolSnapshot()
    val key = "${sceneId}_${tagId}"
    val existing = scenePlaylistsPoolCache[key]
    if (!loadMore && !forceRefresh) {
        existing?.takeIf { it.isFresh(curationCacheTtlMs) && it.entries.isNotEmpty() }?.let { return it }
    }
    val lockKey = "scene_$key"
    if (loadMore) {
        if (existing == null || !existing.hasMore) return existing ?: HomeViewModel.PagedScenePoolSnapshot()
        if (!inFlightCurationLoadMoreKeys.add(lockKey)) return existing
    }
    return try {
        withContext(Dispatchers.IO) {
            val catalog = loadSceneSubTagCatalog(sceneId, sceneTitle = sceneTitle, forceRefresh = false)
            var accEntries = if (loadMore && existing != null) existing.entries else emptyList()
            val seenIds = accEntries.asSequence().map { it.playlist.id }.toHashSet()
            var groupPages: Map<Int, Int>? = if (loadMore && existing != null) existing.remainingGroupPages else null
            var cursor = if (loadMore && existing != null) existing.nextGroupCursor else 0
            var hasMore = true
            var noNewStreak = if (loadMore && existing != null) existing.consecutiveNoNew else 0
            var failed = false

            // 跨分组衔接时（例如官方总池翻尽转入细分标签）可能命中高度重叠切片，最多自动顺延 2 轮以减少空翻
            val maxRounds = if (loadMore) 3 else 1
            var round = 0
            while (round < maxRounds && hasMore) {
                round += 1
                val pageResp = suspendRunCatching {
                    VipManager.music.sceneRankPlaylistsPage(
                        sceneId = sceneId,
                        sceneTitle = sceneTitle,
                        tagId = tagId,
                        catalogOverride = catalog,
                        remainingGroupPages = groupPages,
                        nextGroupCursor = cursor,
                        orderBase = accEntries.size
                    )
                }.getOrElse { com.concept.music.data.model.ScenePlaylistPage(failed = true) }

                if (pageResp.failed) {
                    failed = true
                    break
                }
                val added = pageResp.entries.filter { seenIds.add(it.playlist.id) }
                if (added.isNotEmpty()) {
                    accEntries = accEntries + added
                    noNewStreak = 0
                } else {
                    noNewStreak += 1
                }
                groupPages = pageResp.remainingGroupPages
                cursor = pageResp.nextGroupCursor
                hasMore = pageResp.hasMore && noNewStreak < 3
                if (added.isNotEmpty()) break
            }

            val snapshot = if (failed && accEntries.isNotEmpty()) {
                (existing ?: HomeViewModel.PagedScenePoolSnapshot(entries = accEntries)).copy(failed = true)
            } else if (failed) {
                HomeViewModel.PagedScenePoolSnapshot(failed = true)
            } else {
                HomeViewModel.PagedScenePoolSnapshot(
                    entries = accEntries,
                    remainingGroupPages = groupPages.orEmpty(),
                    nextGroupCursor = cursor,
                    hasMore = hasMore,
                    cachedAtMs = System.currentTimeMillis(),
                    failed = false,
                    consecutiveNoNew = noNewStreak
                )
            }
            if (snapshot.entries.isNotEmpty() && !snapshot.failed) {
                scenePlaylistsPoolCache.put(key, snapshot)
            }
            snapshot
        }
    } finally {
        if (loadMore) inFlightCurationLoadMoreKeys.remove(lockKey)
    }
}

internal suspend fun HomeViewModel.loadScenePlaylistsImpl(
    sceneId: String,
    sort: String = "hot",
    tagId: Int = 0,
    forceRefresh: Boolean = false
): List<PlaylistItem> {
    val pool = loadScenePlaylistsPage(sceneId = sceneId, tagId = tagId, loadMore = false, forceRefresh = forceRefresh)
    return com.concept.music.data.kugou.sortScenePlaylistEntries(pool.entries, sort)
}
