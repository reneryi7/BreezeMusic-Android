package com.concept.music.ui.library

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Comment
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import com.concept.music.data.kugou.fetchResourceComments
import com.concept.music.data.model.CommentTargetType
import com.concept.music.data.model.Playlist
import com.concept.music.data.model.Song
import com.concept.music.data.vip.VipManager
import com.concept.music.ui.components.DetailCoverPaletteState
import com.concept.music.ui.components.DetailScrollRevealedMarqueeTitle
import com.concept.music.ui.components.detailAmbientHeaderWash
import com.concept.music.ui.components.formatSongsTotalDurationLabel
import com.concept.music.ui.components.rememberDetailAmbientAccentColor
import com.concept.music.ui.components.rememberDetailCoverPalette
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.components.resolveContrastInkOnAccent
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionType
import com.concept.music.ui.components.AddToPlaylistDialog
import com.concept.music.ui.components.ArtworkDownloadCategory
import com.concept.music.ui.components.ArtworkSaveResult
import com.concept.music.ui.components.BatchSongDownloadDialog
import com.concept.music.ui.components.ConceptAdaptiveBottomSheetContainer
import com.concept.music.ui.components.ConceptListDragReorderState
import com.concept.music.ui.components.ConceptSoftFloatingVisibility
import com.concept.music.ui.components.conceptSoftPopupShadow
import com.concept.music.ui.components.CoverSquareCropDialog
import com.concept.music.ui.components.CreatePlaylistDialog
import com.concept.music.ui.components.FloatingLocateCurrentSongButton
import com.concept.music.ui.components.FloatingScrollToTopButton
import com.concept.music.ui.components.HdArtworkPreviewDialog
import com.concept.music.ui.components.HdArtworkSaver
import com.concept.music.ui.components.SongItemRow
import com.concept.music.ui.components.rememberProgressiveSongList
import com.concept.music.ui.components.smoothFastScrollToItem
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptFluidRefreshIcon
import com.concept.music.ui.theme.ConceptMintAccent
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptPrimaryDark
import com.concept.music.ui.theme.ConceptStageBackground
import com.concept.music.ui.theme.FrostedGlassVariant
import com.concept.music.ui.theme.LocalConceptAdaptiveInfo
import com.concept.music.ui.theme.LocalGlobalOverlayCoversNavContent
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.colorOsFrostedGlass
import com.concept.music.ui.theme.conceptBackdropSource
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.rememberCategorySwitchGraphicModifier
import com.concept.music.ui.theme.rememberConceptBackdropState
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.LibraryViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.Collator
import java.util.Locale

/**
 * 歌单内排序模式（6 项竖向弹窗展示，无门槛直接标配；「我喜欢」与自建歌单云端自定义排序保存后直接作为「默认排序」呈现）
 */
private fun Song.selectionKey(): String = when {
    fileId > 0L -> "fid_${fileId}_${id}_${hash}"
    albumAudioId > 0L -> "aaid_${albumAudioId}_${id}_${hash}"
    else -> "${id}_${hash}"
}

enum class PlaylistSortMode(val label: String) {
    DEFAULT("默认排序"),
    ADDED_NEWEST("从新到旧"),
    ADDED_OLDEST("从旧到新"),
    TITLE_AZ("歌名 A-Z"),
    ARTIST_AZ("歌手名"),
    DURATION_DESC("时长最长")
}

private val PLAYLIST_ZH_COLLATOR_TL: java.lang.ThreadLocal<Collator> =
    java.lang.ThreadLocal.withInitial { Collator.getInstance(Locale.CHINA) }

private fun isLeadingSortPunctuation(ch: Char): Boolean {
    if (ch.isWhitespace()) return true
    return when (ch) {
        '《', '》', '〈', '〉', '「', '」', '『', '』', '【', '】',
        '(', ')', '（', '）', '[', ']', '"', '\'', '“', '”', '‘', '’',
        '·', '-', '_', ':', '：' -> true
        else -> false
    }
}

private fun normalizeSortText(raw: String): String {
    val len = raw.length
    var start = 0
    while (start < len && raw[start].isWhitespace()) start++
    var end = len
    while (end > start && raw[end - 1].isWhitespace()) end--
    if (start >= end) return ""
    var strippedStart = start
    while (strippedStart < end && isLeadingSortPunctuation(raw[strippedStart])) strippedStart++
    return if (strippedStart < end) {
        if (strippedStart == 0 && end == len) raw else raw.substring(strippedStart, end)
    } else {
        if (start == 0 && end == len) raw else raw.substring(start, end)
    }
}

internal fun sortPlaylistSongs(songs: List<Song>, sortMode: PlaylistSortMode): List<Song> {
    if (songs.size <= 1) return songs
    return when (sortMode) {
        PlaylistSortMode.DEFAULT -> songs
        PlaylistSortMode.ADDED_NEWEST -> {
            val hasTimeOrFileId = songs.any { it.addTimeSec > 0L || it.fileId > 0L }
            if (!hasTimeOrFileId) {
                songs
            } else {
                songs.withIndex()
                    .sortedWith(
                        compareByDescending<IndexedValue<Song>> { it.value.addTimeSec }
                            .thenByDescending { it.value.fileId }
                            .thenBy { it.index }
                    )
                    .map { it.value }
            }
        }
        PlaylistSortMode.ADDED_OLDEST -> {
            val hasTimeOrFileId = songs.any { it.addTimeSec > 0L || it.fileId > 0L }
            if (!hasTimeOrFileId) {
                songs.asReversed()
            } else {
                songs.withIndex()
                    .sortedWith(
                        compareBy<IndexedValue<Song>> {
                            if (it.value.addTimeSec > 0L) it.value.addTimeSec else Long.MAX_VALUE
                        }
                            .thenBy {
                                if (it.value.fileId > 0L) it.value.fileId else Long.MAX_VALUE
                            }
                            .thenByDescending { it.index }
                    )
                    .map { it.value }
            }
        }
        PlaylistSortMode.TITLE_AZ -> {
            // Schwartzian 预计算 CollationKey：将 O(N log N) 次中文排序键解析与正则清洗压缩至 O(N)
            val collator = PLAYLIST_ZH_COLLATOR_TL.get() ?: Collator.getInstance(Locale.CHINA)
            val keyed = Array(songs.size) { i ->
                val s = songs[i]
                Triple(
                    collator.getCollationKey(normalizeSortText(s.title)),
                    collator.getCollationKey(normalizeSortText(s.artist)),
                    s
                )
            }
            keyed.sortWith { a, b ->
                val cmp = a.first.compareTo(b.first)
                if (cmp != 0) cmp else a.second.compareTo(b.second)
            }
            ArrayList<Song>(keyed.size).apply {
                for (entry in keyed) add(entry.third)
            }
        }
        PlaylistSortMode.ARTIST_AZ -> {
            val collator = PLAYLIST_ZH_COLLATOR_TL.get() ?: Collator.getInstance(Locale.CHINA)
            val keyed = Array(songs.size) { i ->
                val s = songs[i]
                Triple(
                    collator.getCollationKey(normalizeSortText(s.artist)),
                    collator.getCollationKey(normalizeSortText(s.title)),
                    s
                )
            }
            keyed.sortWith { a, b ->
                val cmp = a.first.compareTo(b.first)
                if (cmp != 0) cmp else a.second.compareTo(b.second)
            }
            ArrayList<Song>(keyed.size).apply {
                for (entry in keyed) add(entry.third)
            }
        }
        PlaylistSortMode.DURATION_DESC -> songs.sortedByDescending { it.durationMs }
    }
}

private val playlistCommentCountSessionCache = com.concept.music.util.BoundedLruCache<String, Int>(48)

internal data class SortableTrackEntry(
    val stableKey: String,
    val song: Song
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistDetailScreen(
    viewModel: LibraryViewModel,
    playlistId: String,
    onBack: () -> Unit,
    onSongClick: (Song, List<Song>) -> Unit,
    onSongClickWithSource: ((Song, List<Song>, String) -> Unit)? = null,
    onSyncActiveQueue: ((sourceKey: String, songs: List<Song>) -> Unit)? = null,
    onShufflePlay: ((List<Song>, String) -> Unit)? = null,
    onAddNextPlay: ((Song) -> Unit)? = null,
    currentSong: Song? = null,
    onSongMoreClick: ((Song, (() -> Unit)?) -> Unit)? = null,
    onSharePlaylist: ((Playlist) -> Unit)? = null,
    onOpenPlaylistComments: ((Playlist) -> Unit)? = null,
    onOpenDownloadSettings: (() -> Unit)? = null,
    onSubSheetOpenChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val adaptiveInfo = LocalConceptAdaptiveInfo.current
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val coroutineScope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val playlists by viewModel.playlists.collectAsStateWithLifecycle()
    val customCoverOverrides by viewModel.customCoverOverrides.collectAsStateWithLifecycle()
    val permissionState by AppPermissionManager.state.collectAsStateWithLifecycle()
    val songs by viewModel.librarySongs.collectAsStateWithLifecycle()
    val loading by viewModel.libraryLoading.collectAsStateWithLifecycle()
    val error by viewModel.libraryError.collectAsStateWithLifecycle()

    val isHistory = playlistId == "history"
    var searchExpanded by remember(playlistId) { mutableStateOf(false) }
    var searchQuery by remember(playlistId) { mutableStateOf("") }
    var sortMode by remember(playlistId) { mutableStateOf(PlaylistSortMode.DEFAULT) }
    var isMultiSelectMode by remember(playlistId) { mutableStateOf(false) }
    var selectedSongIds by remember(playlistId) { mutableStateOf(setOf<String>()) }
    var showBatchAddToPlaylistDialog by remember(playlistId) { mutableStateOf(false) }
    var showBatchRemoveDialog by remember(playlistId) { mutableStateOf(false) }
    var showBatchDownloadDialog by remember(playlistId) { mutableStateOf(false) }
    var isBatchRemoving by remember(playlistId) { mutableStateOf(false) }
    var showDuplicateCleanSheet by remember(playlistId) { mutableStateOf(false) }
    var isCleaningDuplicates by remember(playlistId) { mutableStateOf(false) }
    var showPlaylistCoverPreview by remember(playlistId) { mutableStateOf(false) }
    var pendingCropCoverUri by remember(playlistId) { mutableStateOf<Uri?>(null) }
    var isUpdatingPlaylistCover by remember(playlistId) { mutableStateOf(false) }
    var showEditPlaylistDialog by remember(playlistId) { mutableStateOf(false) }
    var showManageSheet by remember(playlistId) { mutableStateOf(false) }
    var isSubSheetDismissing by remember(playlistId) { mutableStateOf(false) }

    val fallbackCoverPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            pendingCropCoverUri = uri
        }
    }
    val photoCoverPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            pendingCropCoverUri = uri
        }
    }
    val launchCoverPicker: () -> Unit = {
        runCatching {
            photoCoverPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }.onFailure {
            runCatching { fallbackCoverPickerLauncher.launch("image/*") }
                .onFailure {
                    Toast.makeText(context, "无法打开系统相册，请确认系统图库可用", Toast.LENGTH_SHORT).show()
                }
        }
    }

    // 页内直接拖拽排序状态（点击外置「排序」后直接在歌单页内将列表序号变为可拖动手柄，并出现取消/完成按钮）
    var isInlineReorderMode by remember(playlistId) { mutableStateOf(false) }
    var initialReorderEntries by remember(playlistId) { mutableStateOf<List<SortableTrackEntry>>(emptyList()) }
    var workingReorderEntries by remember(playlistId) { mutableStateOf<List<SortableTrackEntry>>(emptyList()) }
    var savingInlineReorder by remember { mutableStateOf(false) }

    val hasInlineOrderChanges = remember(workingReorderEntries, initialReorderEntries) {
        workingReorderEntries.map { it.stableKey } != initialReorderEntries.map { it.stableKey }
    }

    fun moveInlineEntry(fromIdx: Int, toIdx: Int) {
        if (fromIdx == toIdx || fromIdx !in workingReorderEntries.indices || toIdx !in workingReorderEntries.indices) return
        val next = workingReorderEntries.toMutableList()
        val moved = next.removeAt(fromIdx)
        next.add(toIdx, moved)
        workingReorderEntries = next
    }

    fun enterInlineReorderMode() {
        if (songs.size < 2) {
            Toast.makeText(context, "至少包含 2 首歌曲才能调整顺序", Toast.LENGTH_SHORT).show()
            return
        }
        isMultiSelectMode = false
        selectedSongIds = emptySet()
        searchExpanded = false
        searchQuery = ""
        sortMode = PlaylistSortMode.DEFAULT
        val snapshot = songs.mapIndexed { idx, s -> SortableTrackEntry("${idx}_${s.id}_${s.hash}", s) }
        initialReorderEntries = snapshot
        workingReorderEntries = snapshot
        isInlineReorderMode = true
    }

    fun cancelInlineReorderMode() {
        if (savingInlineReorder) return
        workingReorderEntries = initialReorderEntries
        isInlineReorderMode = false
    }

    val isCoveredByGlobalOverlay = LocalGlobalOverlayCoversNavContent.current
    BackHandler(enabled = isInlineReorderMode && !isCoveredByGlobalOverlay) {
        cancelInlineReorderMode()
    }
    BackHandler(enabled = isMultiSelectMode && !isInlineReorderMode && !isCoveredByGlobalOverlay) {
        isMultiSelectMode = false
        selectedSongIds = emptySet()
    }

    // 排序模式下已移除中间横条，双栏右侧列表头为 0 项，单栏列表头仅含 pl_header (1 项)
    val headerCountInList = if (adaptiveInfo.useTwoPaneDetailLayout) 0 else 1
    val latestHeaderCount by rememberUpdatedState(headerCountInList)
    val inlineReorderState = remember(listState, coroutineScope) {
        ConceptListDragReorderState(
            listState = listState,
            scope = coroutineScope,
            defaultRowHeightPx = with(density) { 64.dp.toPx() },
            itemCountProvider = { workingReorderEntries.size },
            onCommitMove = { from, to -> moveInlineEntry(from, to) },
            headerItemCountProvider = { latestHeaderCount },
            onTargetIndexChanged = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) }
        )
    }

    // 默认顺序且无搜索词走零拷贝 O(1) 快路径；切换排序（Collator 中文拼音排序）或搜索过滤下沉 Dispatchers.Default 避免大歌单主线程掉帧
    val filteredAndSortedSongs by produceState(
        initialValue = songs,
        key1 = songs,
        key2 = searchQuery,
        key3 = sortMode
    ) {
        val q = searchQuery.trim()
        if (q.isBlank() && sortMode == PlaylistSortMode.DEFAULT) {
            value = songs
        } else {
            value = withContext(Dispatchers.Default) {
                val filtered = if (q.isBlank()) {
                    songs
                } else {
                    songs.filter { s ->
                        s.title.contains(q, ignoreCase = true) ||
                            s.artist.contains(q, ignoreCase = true) ||
                            s.album.contains(q, ignoreCase = true)
                    }
                }
                sortPlaylistSongs(filtered, sortMode)
            }
        }
    }

    val playlistSourceKey = remember(playlistId, searchQuery, sortMode) {
        val q = searchQuery.trim()
        if (q.isBlank() && sortMode == PlaylistSortMode.DEFAULT) {
            "playlist:$playlistId"
        } else {
            "playlist:$playlistId:${sortMode.name}:$q"
        }
    }
    val playFromPlaylist: (Song, List<Song>) -> Unit = { song, list ->
        if (onSongClickWithSource != null) {
            onSongClickWithSource(song, list, playlistSourceKey)
        } else {
            onSongClick(song, list)
        }
    }
    LaunchedEffect(playlistSourceKey, filteredAndSortedSongs) {
        if (filteredAndSortedSongs.isNotEmpty()) {
            onSyncActiveQueue?.invoke(playlistSourceKey, filteredAndSortedSongs)
        }
    }

    val playingSongIndex = remember(filteredAndSortedSongs, currentSong) {
        if (currentSong == null) -1
        else filteredAndSortedSongs.indexOfFirst { s -> viewModel.isSameSong(s, currentSong) }
    }

    var lastKnownPlaylist by remember(playlistId) { mutableStateOf<Playlist?>(null) }
    val currentPlaylist = remember(playlists, playlistId, songs, lastKnownPlaylist) {
        val matched = when (playlistId) {
            "like" -> playlists.firstOrNull { it.isLiked } ?: Playlist("like", "我喜欢的音乐", isLiked = true)
            "history" -> Playlist("history", "最近播放")
            else -> {
                val directMatch = playlists.firstOrNull { it.matchesIdentifier(playlistId) }
                val fallbackMatch = if (directMatch == null && lastKnownPlaylist != null) {
                    playlists.firstOrNull { it.isSamePlaylistAs(lastKnownPlaylist) }
                } else null
                val chosen = directMatch ?: fallbackMatch
                if (chosen != null && lastKnownPlaylist != null) {
                    val hasAnyTracks = chosen.trackCount > 0 || songs.isNotEmpty()
                    chosen.copy(
                        coverUrl = chosen.coverUrl.ifBlank { if (hasAnyTracks) lastKnownPlaylist!!.coverUrl else "" },
                        description = chosen.description.ifBlank { lastKnownPlaylist!!.description },
                        creatorName = chosen.creatorName.ifBlank { lastKnownPlaylist!!.creatorName },
                        trackCount = if (chosen.trackCount > 0) chosen.trackCount else lastKnownPlaylist!!.trackCount
                    )
                } else {
                    chosen
                        ?: lastKnownPlaylist?.copy(isFavorite = false)
                        ?: viewModel.peekCachedPlaylistMeta(playlistId)?.copy(isFavorite = false, isCreatedByMe = false, listId = 0L)
                }
            }
        }
        if (matched != null && matched.coverUrl.isBlank() && songs.isNotEmpty()) {
            matched.copy(coverUrl = songs.firstOrNull { it.coverUrl.isNotBlank() }?.coverUrl.orEmpty())
        } else {
            matched
        }
    }
    LaunchedEffect(currentPlaylist) {
        if (currentPlaylist != null) {
            lastKnownPlaylist = currentPlaylist
        }
    }

    val isLikedPlaylist = remember(currentPlaylist, playlistId) {
        playlistId == "like" || currentPlaylist?.isLiked == true
    }

    val isCustomCreated = remember(currentPlaylist, playlistId, isHistory) {
        currentPlaylist != null && currentPlaylist.isCreatedByMe && !currentPlaylist.isLiked && playlistId != "like" && !isHistory
    }

    val isPureLocalPlaylist = remember(currentPlaylist, playlistId) {
        currentPlaylist?.isPureLocalPlaylist == true || playlistId.startsWith("local_pl_")
    }

    val canCustomSortTracks = remember(isCustomCreated, isLikedPlaylist, isHistory) {
        (isCustomCreated || isLikedPlaylist) && !isHistory
    }

    val canEditCover = remember(isCustomCreated, isLikedPlaylist, isHistory) {
        (isCustomCreated || isLikedPlaylist) && !isHistory
    }

    val canBatchDownload = permissionState.musicDownloadEnabled && !isHistory && !isPureLocalPlaylist

    val isExternalPlaylist = remember(currentPlaylist, playlistId, isHistory) {
        currentPlaylist != null && !currentPlaylist.isCreatedByMe && playlistId != "like" && !isHistory
    }

    val effectivePlaylistCoverUrl = remember(currentPlaylist, playlistId, songs, customCoverOverrides) {
        viewModel.resolveEffectivePlaylistCover(
            playlist = currentPlaylist,
            fallbackPlaylistId = playlistId,
            fallbackSongCover = songs.firstOrNull { it.coverUrl.isNotBlank() }?.coverUrl.orEmpty(),
            overrides = customCoverOverrides
        )
    }

    val hasCustomPlaylistCover = remember(currentPlaylist, playlistId, customCoverOverrides) {
        viewModel.hasCustomPlaylistCover(
            playlist = currentPlaylist,
            fallbackPlaylistId = playlistId,
            overrides = customCoverOverrides
        )
    }

    val specialPeekCoverUrls = remember(songs, effectivePlaylistCoverUrl, isLikedPlaylist, isHistory) {
        if (!isLikedPlaylist && !isHistory) {
            emptyList()
        } else {
            collectDistinctSpecialPeekCovers(
                songs = songs,
                primaryCoverUrl = effectivePlaylistCoverUrl,
                maxCount = 2
            )
        }
    }

    val commitInlineReorder: () -> Unit = {
        val targetPl = currentPlaylist
        if (targetPl == null || savingInlineReorder) {
            // ignore
        } else if (!hasInlineOrderChanges) {
            sortMode = PlaylistSortMode.DEFAULT
            isInlineReorderMode = false
            Toast.makeText(context, "顺序未变动，已保持默认顺序", Toast.LENGTH_SHORT).show()
        } else {
            savingInlineReorder = true
            val reorderedSongs = workingReorderEntries.map { it.song }
            viewModel.reorderPlaylistSongs(targetPl, reorderedSongs) { ok, msg ->
                savingInlineReorder = false
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                if (ok) {
                    sortMode = PlaylistSortMode.DEFAULT
                    isInlineReorderMode = false
                }
            }
        }
    }

    var showDeletePlaylistDialog by remember(playlistId) { mutableStateOf(false) }
    var showUncollectPlaylistDialog by remember(playlistId) { mutableStateOf(false) }
    var showSharePlaylistSheet by remember(playlistId) { mutableStateOf(false) }
    var selectedSongForMenu by remember(playlistId) { mutableStateOf<Song?>(null) }
    var songToAddToPlaylist by remember(playlistId) { mutableStateOf<Song?>(null) }
    var showCreateDialogFromAdd by remember(playlistId) { mutableStateOf(false) }

    val hasAnySubSheet = showManageSheet || showSharePlaylistSheet || showDuplicateCleanSheet || selectedSongForMenu != null
    LaunchedEffect(hasAnySubSheet, isSubSheetDismissing) {
        if (!hasAnySubSheet) isSubSheetDismissing = false
        onSubSheetOpenChanged(hasAnySubSheet && !isSubSheetDismissing)
    }
    DisposableEffect(Unit) {
        onDispose { onSubSheetOpenChanged(false) }
    }

    val isDarkTheme = com.concept.music.ui.theme.LocalIsDarkTheme.current
    val playlistTotalDurationLabel = remember(songs) { formatSongsTotalDurationLabel(songs) }
    val duplicateSongsInPlaylist = remember(songs, isCustomCreated) {
        if (isCustomCreated) findDuplicateSongsInPlaylist(songs) else emptyList()
    }
    val canCommentPlaylist = !isHistory && !isPureLocalPlaylist && playlistId != "like" && currentPlaylist != null && onOpenPlaylistComments != null
    val commentResourceId = remember(currentPlaylist, playlistId) {
        currentPlaylist?.globalCollectionId?.ifBlank { currentPlaylist.listCreateGid }?.ifBlank { currentPlaylist.id }.orEmpty()
    }
    var playlistCommentCount by remember(commentResourceId) {
        mutableIntStateOf(playlistCommentCountSessionCache[commentResourceId] ?: 0)
    }
    LaunchedEffect(canCommentPlaylist, commentResourceId) {
        if (canCommentPlaylist && commentResourceId.isNotBlank() && playlistCommentCountSessionCache[commentResourceId] == null) {
            val fetched = withContext(Dispatchers.IO) {
                runCatching {
                    VipManager.music.fetchResourceComments(
                        targetType = CommentTargetType.PLAYLIST,
                        resourceId = commentResourceId,
                        type = "hot",
                        page = 1,
                        pageSize = 1,
                        prefetchFloorPreviews = false
                    ).first
                }.getOrDefault(0)
            }
            if (fetched > 0) {
                playlistCommentCountSessionCache[commentResourceId] = fetched
                playlistCommentCount = fetched
            }
        }
    }

    val isOrdinaryPlaylist = !isLikedPlaylist && !isHistory
    val playlistFallbackAccent = when {
        isLikedPlaylist -> ConceptCoralAccent
        isHistory -> ConceptMintAccent
        else -> ConceptPrimary
    }
    // 普通歌单启用完整多色板，特殊歌单（我喜欢/最近播放）仅跑单路主色晕动画，节省 4 路多余颜色动画开销
    val playlistCoverPalette = if (isOrdinaryPlaylist) {
        rememberDetailCoverPalette(
            coverUrl = effectivePlaylistCoverUrl,
            fallbackDominant = playlistFallbackAccent
        )
    } else {
        val singleAmbient = rememberDetailAmbientAccentColor(
            coverUrl = effectivePlaylistCoverUrl,
            fallbackColor = playlistFallbackAccent
        )
        val fallbackSecondary = rememberUpdatedState(if (isLikedPlaylist) Color(0xFFE11D48) else Color(0xFF0EA5E9))
        remember(singleAmbient, fallbackSecondary) {
            DetailCoverPaletteState(
                dominant = singleAmbient,
                secondary = fallbackSecondary,
                tertiary = fallbackSecondary,
                immersiveTop = singleAmbient,
                immersiveBottom = singleAmbient
            )
        }
    }
    val ambientAccentState = playlistCoverPalette.dominant

    val isCoveredByGlobalOverlayForSearch = com.concept.music.ui.theme.LocalGlobalOverlayCoversNavContent.current
    androidx.activity.compose.BackHandler(
        enabled = searchExpanded && !isMultiSelectMode && !isInlineReorderMode && !isCoveredByGlobalOverlayForSearch
    ) {
        searchQuery = ""
        searchExpanded = false
    }

    LaunchedEffect(playlistId) {
        val section = when (playlistId) {
            "like" -> "我喜欢"
            "history" -> "最近"
            else -> "歌单:$playlistId"
        }
        viewModel.openLibrarySection(section)
    }

    val statusBarTopDp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val useImmersiveSinglePane = isOrdinaryPlaylist && !adaptiveInfo.useTwoPaneDetailLayout && !isInlineReorderMode
    val immersiveTitleRevealThresholdPx = with(density) { (statusBarTopDp + 210.dp).toPx() }
    val immersivePlayRevealThresholdPx = with(density) { (statusBarTopDp + 340.dp).toPx() }
    val specialPlayRevealThresholdPx = with(density) { 248.dp.toPx() }

    val isPlaylistTopBarScrolled by remember {
        derivedStateOf { listState.canScrollBackward }
    }
    val showImmersiveTopBarTitle by remember(useImmersiveSinglePane, immersiveTitleRevealThresholdPx) {
        derivedStateOf {
            !useImmersiveSinglePane ||
                listState.firstVisibleItemIndex > 0 ||
                listState.firstVisibleItemScrollOffset > immersiveTitleRevealThresholdPx
        }
    }
    val isTopBarSolid = if (useImmersiveSinglePane) {
        showImmersiveTopBarTitle || isMultiSelectMode
    } else {
        isPlaylistTopBarScrolled
    }
    val showCollapsedPlayInTopBar by remember(
        adaptiveInfo.useTwoPaneDetailLayout,
        isInlineReorderMode,
        isMultiSelectMode,
        useImmersiveSinglePane,
        immersivePlayRevealThresholdPx,
        specialPlayRevealThresholdPx
    ) {
        derivedStateOf {
            !adaptiveInfo.useTwoPaneDetailLayout &&
                !isInlineReorderMode &&
                !isMultiSelectMode &&
                (
                    listState.firstVisibleItemIndex > 0 ||
                        listState.firstVisibleItemScrollOffset > (if (useImmersiveSinglePane) immersivePlayRevealThresholdPx else specialPlayRevealThresholdPx)
                    )
        }
    }
    val showScrollToTop by remember(filteredAndSortedSongs.size, isInlineReorderMode, isMultiSelectMode) {
        derivedStateOf {
            !isInlineReorderMode && !isMultiSelectMode && (
                listState.firstVisibleItemIndex > 2 ||
                    (listState.firstVisibleItemIndex == 2 && listState.firstVisibleItemScrollOffset > 100)
                )
        }
    }
    val showLocateButton = !isInlineReorderMode && !isMultiSelectMode && playingSongIndex >= 0

    val useWhiteOverCoverInk = useImmersiveSinglePane && !isTopBarSolid

    val playlistBackdropState = rememberConceptBackdropState()
    var minVisiblePlaylistSongs by remember(playlistId, sortMode, searchQuery) { mutableIntStateOf(0) }
    val displayedPlaylistSongs by rememberProgressiveSongList(
        sourceSongs = filteredAndSortedSongs,
        listState = listState,
        resetKey = "${playlistId}_${sortMode.name}_$searchQuery",
        initialBatchSize = 20,
        microBatchSize = 15,
        minVisibleCount = minVisiblePlaylistSongs
    )
    Box(modifier = modifier.fillMaxSize()) {
        ConceptStageBackground(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (!useImmersiveSinglePane) {
                        Modifier.detailAmbientHeaderWash(
                            accentColorState = ambientAccentState,
                            isDark = isDarkTheme,
                            maxHeightDp = 330.dp
                        )
                    } else Modifier
                )
                .conceptBackdropSource(
                    state = playlistBackdropState,
                    enabled = (isMultiSelectMode && !isInlineReorderMode) || showScrollToTop || showLocateButton
                )
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                val latestFilteredAndSortedSongs by rememberUpdatedState(filteredAndSortedSongs)
                val curPlaylistPlayingId = currentSong?.id
                val curPlaylistPlayingHash = currentSong?.hash.orEmpty()
                val sortSwitchAnimMod = rememberCategorySwitchGraphicModifier(sortMode.ordinal)

                val onCollectToggle: () -> Unit = {
                    val targetPl = currentPlaylist
                    if (targetPl != null) {
                        if (targetPl.isFavorite) {
                            viewModel.deletePlaylist(targetPl) { _, msg ->
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            viewModel.collectPlaylist(targetPl) { _, msg ->
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }

                if (adaptiveInfo.useTwoPaneDetailLayout) {
                    // 平板横屏 / 宽屏双栏布局：左栏固定歌单信息卡片 + 右栏独立滚动曲目列表
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .padding(top = 56.dp)
                            .padding(horizontal = 24.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(24.dp)
                    ) {
                        PlaylistSideHeroPane(
                            playlist = currentPlaylist,
                            effectiveCoverUrl = effectivePlaylistCoverUrl,
                            peekCoverUrls = specialPeekCoverUrls,
                            hasCustomCover = hasCustomPlaylistCover,
                            songCount = songs.size,
                            totalDurationLabel = playlistTotalDurationLabel,
                            commentCount = playlistCommentCount,
                            isExternal = isExternalPlaylist,
                            isCustomCreated = isCustomCreated,
                            canEditCover = canEditCover,
                            isInlineReorderMode = isInlineReorderMode || isMultiSelectMode,
                            palette = playlistCoverPalette,
                            onPlayAll = {
                                if (filteredAndSortedSongs.isNotEmpty()) {
                                    playFromPlaylist(filteredAndSortedSongs.first(), filteredAndSortedSongs)
                                }
                            },
                            onShufflePlay = if (!isOrdinaryPlaylist && filteredAndSortedSongs.isNotEmpty()) {
                                {
                                    if (onShufflePlay != null) {
                                        onShufflePlay(filteredAndSortedSongs, playlistSourceKey)
                                    } else {
                                        playFromPlaylist(filteredAndSortedSongs.random(), filteredAndSortedSongs)
                                    }
                                }
                            } else null,
                            onCommentsClick = if (canCommentPlaylist) {
                                {
                                    val targetPl = currentPlaylist!!.copy(
                                        coverUrl = effectivePlaylistCoverUrl,
                                        trackCount = if (currentPlaylist.trackCount > 0) currentPlaylist.trackCount else songs.size
                                    )
                                    onOpenPlaylistComments?.invoke(targetPl)
                                }
                            } else null,
                            onCollectClick = onCollectToggle,
                            onEditMetaClick = { showEditPlaylistDialog = true },
                            onCoverClick = {
                                if (!isInlineReorderMode && !isMultiSelectMode && (effectivePlaylistCoverUrl.isNotBlank() || canEditCover)) {
                                    showPlaylistCoverPreview = true
                                }
                            }
                        )

                        LazyColumn(
                            state = listState,
                            userScrollEnabled = !(isInlineReorderMode && inlineReorderState.isDragging),
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            contentPadding = PaddingValues(bottom = if (isMultiSelectMode) 172.dp else 128.dp)
                        ) {
                            if (!isInlineReorderMode) {
                                item(key = "pl_toolbar", contentType = "pl_toolbar") {
                                    PlaylistToolbarSection(
                                        searchQuery = searchQuery,
                                        onSearchQueryChange = { searchQuery = it },
                                        searchExpanded = searchExpanded,
                                        onSearchExpandedChange = { searchExpanded = it },
                                        sortMode = sortMode,
                                        onSortModeChange = { sortMode = it },
                                        totalSongCount = songs.size,
                                        filteredSongCount = filteredAndSortedSongs.size,
                                        totalDurationLabel = playlistTotalDurationLabel,
                                        canCustomSortTracks = canCustomSortTracks && !isMultiSelectMode,
                                        isPureLocalPlaylist = isPureLocalPlaylist,
                                        onEnterCustomSort = { enterInlineReorderMode() }
                                    )
                                }
                            }

                            if (isInlineReorderMode) {
                                itemsIndexed(
                                    items = workingReorderEntries,
                                    key = { _, entry -> entry.stableKey },
                                    contentType = { _, _ -> "reorder_song_row" }
                                ) { idx, entry ->
                                    InlineDraggableSongRow(
                                        idx = idx,
                                        totalCount = workingReorderEntries.size,
                                        entry = entry,
                                        saving = savingInlineReorder,
                                        reorderState = inlineReorderState,
                                        onResolveLiveIndex = { key -> workingReorderEntries.indexOfFirst { it.stableKey == key } },
                                        onMoveItem = { from, to -> moveInlineEntry(from, to) },
                                        onHapticStart = { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
                                    )
                                }
                            } else {
                                if (loading && songs.isEmpty()) {
                                    item {
                                        LinearProgressIndicator(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 16.dp, vertical = 8.dp),
                                            color = ConceptPrimary
                                        )
                                    }
                                }

                                if (error != null) {
                                    item {
                                        Text(
                                            text = error ?: "加载失败",
                                            color = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                        )
                                    }
                                }

                                if (!loading && error == null && filteredAndSortedSongs.isEmpty()) {
                                    item {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .then(sortSwitchAnimMod)
                                                .padding(vertical = 48.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = if (searchQuery.isNotBlank()) "未找到匹配「$searchQuery」的歌曲" else "歌单内暂无歌曲",
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }

                                itemsIndexed(
                                    items = displayedPlaylistSongs,
                                    key = { idx, s -> "${s.id}_${s.hash}_$idx" },
                                    contentType = { _, _ -> "song_row" }
                                ) { index, song ->
                                    val isCurrentTrack = curPlaylistPlayingId != null && (
                                        curPlaylistPlayingId == song.id ||
                                            (curPlaylistPlayingHash.isNotEmpty() && curPlaylistPlayingHash.equals(song.hash, ignoreCase = true))
                                        )
                                    val handleMore: () -> Unit = {
                                        if (onSongMoreClick != null) {
                                            val removeAction: (() -> Unit)? = if (isCustomCreated && currentPlaylist != null) {
                                                {
                                                    viewModel.removeSongFromPlaylist(currentPlaylist, song) { _, msg ->
                                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                            } else null
                                            onSongMoreClick(song, removeAction)
                                        } else {
                                            selectedSongForMenu = song
                                        }
                                    }

                                    if (isMultiSelectMode) {
                                        val songKey = song.selectionKey()
                                        val isSelected = selectedSongIds.contains(songKey)
                                        val toggleSongSelection = {
                                            selectedSongIds = if (isSelected) selectedSongIds - songKey else selectedSongIds + songKey
                                        }
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 4.dp)
                                                .clip(RoundedCornerShape(16.dp))
                                                .background(if (isSelected) ConceptPrimary.copy(alpha = 0.11f) else Color.Transparent)
                                                .then(sortSwitchAnimMod),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            IconButton(
                                                onClick = toggleSongSelection,
                                                modifier = Modifier.size(40.dp)
                                            ) {
                                                Icon(
                                                    imageVector = if (isSelected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                                    contentDescription = if (isSelected) "取消选中" else "选中",
                                                    tint = if (isSelected) ConceptPrimary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }
                                            Box(modifier = Modifier.weight(1f)) {
                                                SongItemRow(
                                                    song = song,
                                                    orderIndex = null,
                                                    isPlaying = isCurrentTrack,
                                                    onClick = toggleSongSelection,
                                                    onMoreClick = null
                                                )
                                            }
                                        }
                                    } else {
                                        val songKey = song.selectionKey()
                                        Box(modifier = sortSwitchAnimMod) {
                                            SongItemRow(
                                                song = song,
                                                orderIndex = index + 1,
                                                isPlaying = isCurrentTrack,
                                                onClick = {
                                                    playFromPlaylist(song, latestFilteredAndSortedSongs)
                                                },
                                                onLongClick = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    isMultiSelectMode = true
                                                    selectedSongIds = setOf(songKey)
                                                },
                                                onMoreClick = handleMore
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // 手机竖屏或平板竖屏/分屏单栏模式（普通歌单封面沉浸延展至顶栏后方，「我喜欢」与「最近播放」保留经典顶距）
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                if (!useImmersiveSinglePane) {
                                    Modifier.statusBarsPadding().padding(top = 56.dp)
                                } else Modifier
                            ),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        LazyColumn(
                            state = listState,
                            userScrollEnabled = !(isInlineReorderMode && inlineReorderState.isDragging),
                            modifier = Modifier
                                .then(
                                    if (adaptiveInfo.singleColumnMaxWidth != Dp.Unspecified) {
                                        Modifier.widthIn(max = adaptiveInfo.singleColumnMaxWidth)
                                    } else Modifier
                                )
                                .fillMaxSize(),
                            contentPadding = PaddingValues(bottom = if (isMultiSelectMode) 176.dp else 128.dp)
                        ) {
                            // 1. 歌单头部 Header：普通歌单采用沉浸封面+定宽简介弹窗+左中右方案 A 新按钮；我喜欢/最近播放保持原经典布局
                            item(key = "pl_header", contentType = "pl_header") {
                                if (isOrdinaryPlaylist) {
                                    PlaylistImmersiveHeaderCard(
                                        playlist = currentPlaylist,
                                        effectiveCoverUrl = effectivePlaylistCoverUrl,
                                        songCount = songs.size,
                                        commentCount = playlistCommentCount,
                                        isExternal = isExternalPlaylist,
                                        isCustomCreated = isCustomCreated,
                                        canEditCover = canEditCover,
                                        isInlineReorderMode = isInlineReorderMode || isMultiSelectMode,
                                        palette = playlistCoverPalette,
                                        statusBarTopDp = if (useImmersiveSinglePane) statusBarTopDp else 0.dp,
                                        scrollOffsetProvider = {
                                            if (listState.firstVisibleItemIndex == 0) listState.firstVisibleItemScrollOffset else 600
                                        },
                                        onPlayAll = {
                                            if (filteredAndSortedSongs.isNotEmpty()) {
                                                playFromPlaylist(filteredAndSortedSongs.first(), filteredAndSortedSongs)
                                            }
                                        },
                                        onCommentsClick = if (canCommentPlaylist) {
                                            {
                                                val targetPl = currentPlaylist!!.copy(
                                                    coverUrl = effectivePlaylistCoverUrl,
                                                    trackCount = if (currentPlaylist.trackCount > 0) currentPlaylist.trackCount else songs.size
                                                )
                                                onOpenPlaylistComments?.invoke(targetPl)
                                            }
                                        } else null,
                                        onCollectClick = onCollectToggle,
                                        onEditMetaClick = { showEditPlaylistDialog = true },
                                        onCoverClick = {
                                            if (!isInlineReorderMode && !isMultiSelectMode && (effectivePlaylistCoverUrl.isNotBlank() || canEditCover)) {
                                                showPlaylistCoverPreview = true
                                            }
                                        }
                                    )
                                } else {
                                    PlaylistSpecialEditorialHeaderCard(
                                        playlist = currentPlaylist,
                                        effectiveCoverUrl = effectivePlaylistCoverUrl,
                                        peekCoverUrls = specialPeekCoverUrls,
                                        hasCustomCover = hasCustomPlaylistCover,
                                        palette = playlistCoverPalette,
                                        songCount = songs.size,
                                        canEditCover = canEditCover,
                                        isInlineReorderMode = isInlineReorderMode || isMultiSelectMode,
                                        scrollOffsetProvider = {
                                            if (listState.firstVisibleItemIndex == 0) listState.firstVisibleItemScrollOffset else 600
                                        },
                                        onPlayAll = {
                                            if (filteredAndSortedSongs.isNotEmpty()) {
                                                playFromPlaylist(filteredAndSortedSongs.first(), filteredAndSortedSongs)
                                            }
                                        },
                                        onShufflePlay = if (filteredAndSortedSongs.isNotEmpty()) {
                                            {
                                                if (onShufflePlay != null) {
                                                    onShufflePlay(filteredAndSortedSongs, playlistSourceKey)
                                                } else {
                                                    playFromPlaylist(filteredAndSortedSongs.random(), filteredAndSortedSongs)
                                                }
                                            }
                                        } else null,
                                        onCoverClick = {
                                            if (!isInlineReorderMode && !isMultiSelectMode && (effectivePlaylistCoverUrl.isNotBlank() || canEditCover)) {
                                                showPlaylistCoverPreview = true
                                            }
                                        }
                                    )
                                }
                            }

                            // 2. 紧凑工具条（默认隐藏搜索框释放首屏，点击「搜索」按需展开）
                            if (!isInlineReorderMode) {
                                item(key = "pl_toolbar", contentType = "pl_toolbar") {
                                    PlaylistToolbarSection(
                                        searchQuery = searchQuery,
                                        onSearchQueryChange = { searchQuery = it },
                                        searchExpanded = searchExpanded,
                                        onSearchExpandedChange = { searchExpanded = it },
                                        sortMode = sortMode,
                                        onSortModeChange = { sortMode = it },
                                        totalSongCount = songs.size,
                                        filteredSongCount = filteredAndSortedSongs.size,
                                        totalDurationLabel = playlistTotalDurationLabel,
                                        canCustomSortTracks = canCustomSortTracks && !isMultiSelectMode,
                                        isPureLocalPlaylist = isPureLocalPlaylist,
                                        onEnterCustomSort = { enterInlineReorderMode() }
                                    )
                                }
                            }

                            if (isInlineReorderMode) {
                                itemsIndexed(
                                    items = workingReorderEntries,
                                    key = { _, entry -> entry.stableKey },
                                    contentType = { _, _ -> "reorder_song_row" }
                                ) { idx, entry ->
                                    InlineDraggableSongRow(
                                        idx = idx,
                                        totalCount = workingReorderEntries.size,
                                        entry = entry,
                                        saving = savingInlineReorder,
                                        reorderState = inlineReorderState,
                                        onResolveLiveIndex = { key -> workingReorderEntries.indexOfFirst { it.stableKey == key } },
                                        onMoveItem = { from, to -> moveInlineEntry(from, to) },
                                        onHapticStart = { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
                                    )
                                }
                            } else {
                                // 3. 状态提示
                                if (loading && songs.isEmpty()) {
                                    item {
                                        LinearProgressIndicator(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 16.dp, vertical = 8.dp),
                                            color = ConceptPrimary
                                        )
                                    }
                                }

                                if (error != null) {
                                    item {
                                        Text(
                                            text = error ?: "加载失败",
                                            color = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                                        )
                                    }
                                }

                                if (!loading && error == null && filteredAndSortedSongs.isEmpty()) {
                                    item {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .then(sortSwitchAnimMod)
                                                .padding(vertical = 40.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = if (searchQuery.isNotBlank()) "未找到匹配「$searchQuery」的歌曲" else "歌单内暂无歌曲",
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }

                                // 4. 歌曲列表
                                itemsIndexed(
                                    items = displayedPlaylistSongs,
                                    key = { idx, s -> "${s.id}_${s.hash}_$idx" },
                                    contentType = { _, _ -> "song_row" }
                                ) { index, song ->
                                    val isCurrentTrack = curPlaylistPlayingId != null && (
                                        curPlaylistPlayingId == song.id ||
                                            (curPlaylistPlayingHash.isNotEmpty() && curPlaylistPlayingHash.equals(song.hash, ignoreCase = true))
                                        )
                                    val handleMore: () -> Unit = {
                                        if (onSongMoreClick != null) {
                                            val removeAction: (() -> Unit)? = if (isCustomCreated && currentPlaylist != null) {
                                                {
                                                    viewModel.removeSongFromPlaylist(currentPlaylist, song) { _, msg ->
                                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                            } else null
                                            onSongMoreClick(song, removeAction)
                                        } else {
                                            selectedSongForMenu = song
                                        }
                                    }

                                    if (isMultiSelectMode) {
                                        val songKey = song.selectionKey()
                                        val isSelected = selectedSongIds.contains(songKey)
                                        val toggleSongSelection = {
                                            selectedSongIds = if (isSelected) selectedSongIds - songKey else selectedSongIds + songKey
                                        }
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 4.dp)
                                                .clip(RoundedCornerShape(16.dp))
                                                .background(if (isSelected) ConceptPrimary.copy(alpha = 0.11f) else Color.Transparent)
                                                .then(sortSwitchAnimMod),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            IconButton(
                                                onClick = toggleSongSelection,
                                                modifier = Modifier.size(40.dp)
                                            ) {
                                                Icon(
                                                    imageVector = if (isSelected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                                    contentDescription = if (isSelected) "取消选中" else "选中",
                                                    tint = if (isSelected) ConceptPrimary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                                                    modifier = Modifier.size(22.dp)
                                                )
                                            }
                                            Box(modifier = Modifier.weight(1f)) {
                                                SongItemRow(
                                                    song = song,
                                                    orderIndex = null,
                                                    isPlaying = isCurrentTrack,
                                                    onClick = toggleSongSelection,
                                                    onMoreClick = null
                                                )
                                            }
                                        }
                                    } else {
                                        val songKey = song.selectionKey()
                                        Box(modifier = sortSwitchAnimMod) {
                                            SongItemRow(
                                                song = song,
                                                orderIndex = index + 1,
                                                isPlaying = isCurrentTrack,
                                                onClick = {
                                                    playFromPlaylist(song, latestFilteredAndSortedSongs)
                                                },
                                                onLongClick = {
                                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                    isMultiSelectMode = true
                                                    selectedSongIds = setOf(songKey)
                                                },
                                                onMoreClick = handleMore
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 顶部悬浮自适应顶栏（将颜色动画限制于独立顶栏重组域内，滚动跨阈值与溶色全程外层 LazyColumn 零重组）
                com.concept.music.ui.theme.ConceptScrollAwareTopBarContainer(
                    isScrolled = isTopBarSolid,
                    matchStageBackdrop = useImmersiveSinglePane,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .zIndex(6f)
                ) {
                    val topBarPrimaryInk by animateColorAsState(
                        targetValue = if (useWhiteOverCoverInk) Color.White else MaterialTheme.colorScheme.onSurface,
                        animationSpec = tween(200),
                        label = "playlistTopBarPrimaryInk"
                    )
                    val topBarSecondaryInk by animateColorAsState(
                        targetValue = if (useWhiteOverCoverInk) Color.White.copy(alpha = 0.92f) else MaterialTheme.colorScheme.onSurfaceVariant,
                        animationSpec = tween(200),
                        label = "playlistTopBarSecondaryInk"
                    )
                    val activeAccentColor = if (isOrdinaryPlaylist) ambientAccentState.value else playlistFallbackAccent
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .height(56.dp)
                            .padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = {
                                when {
                                    isInlineReorderMode -> cancelInlineReorderMode()
                                    isMultiSelectMode -> {
                                        isMultiSelectMode = false
                                        selectedSongIds = emptySet()
                                    }
                                    else -> onBack()
                                }
                            }
                        ) {
                            Icon(
                                imageVector = if (isMultiSelectMode) Icons.Rounded.Close else Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = when {
                                    isInlineReorderMode -> "退出排序"
                                    isMultiSelectMode -> "退出多选"
                                    else -> "返回"
                                },
                                tint = topBarPrimaryInk
                            )
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 6.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            when {
                                isInlineReorderMode -> {
                                    Column {
                                        Text(
                                            text = "自定义默认排序",
                                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = if (hasInlineOrderChanges) {
                                                if (isPureLocalPlaylist) "顺序已修改 · 点击完成保存至本机" else "顺序已修改 · 点击完成同步云端"
                                            } else {
                                                "按住左侧手柄上下拖动 · 共 ${workingReorderEntries.size} 首"
                                            },
                                            fontSize = 11.sp,
                                            color = if (hasInlineOrderChanges) ConceptPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                isMultiSelectMode -> {
                                    Column {
                                        Text(
                                            text = "已选 ${selectedSongIds.size} 首",
                                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "共 ${filteredAndSortedSongs.size} 首 · 点击歌曲行即可勾选",
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                isOrdinaryPlaylist -> {
                                    DetailScrollRevealedMarqueeTitle(
                                        title = currentPlaylist?.title ?: "歌单详情",
                                        visible = showImmersiveTopBarTitle,
                                        color = topBarPrimaryInk,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                else -> {
                                    // 「我喜欢」与「最近播放」左上角常驻主题徽章 + 标题标识（页内大方圆区不再重复标题）
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(26.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    playlistFallbackAccent.copy(alpha = if (isDarkTheme) 0.22f else 0.14f)
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = if (isLikedPlaylist) Icons.Rounded.Favorite else Icons.Rounded.History,
                                                contentDescription = null,
                                                tint = playlistFallbackAccent,
                                                modifier = Modifier.size(14.5.dp)
                                            )
                                        }
                                        Text(
                                            text = currentPlaylist?.title ?: if (isLikedPlaylist) "我喜欢的音乐" else "最近播放",
                                            style = MaterialTheme.typography.titleMedium.copy(
                                                fontWeight = FontWeight.ExtraBold,
                                                fontSize = 17.5.sp
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }

                        if (isInlineReorderMode) {
                            TextButton(
                                enabled = !savingInlineReorder,
                                onClick = { cancelInlineReorderMode() },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = "取消",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.5.sp
                                )
                            }
                            Spacer(modifier = Modifier.width(4.dp))
                            Button(
                                enabled = !savingInlineReorder,
                                onClick = commitInlineReorder,
                                shape = RoundedCornerShape(16.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ConceptPrimary,
                                    contentColor = Color.White
                                ),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .padding(end = 6.dp)
                                    .height(34.dp)
                            ) {
                                if (savingInlineReorder) {
                                    CircularProgressIndicator(
                                        color = Color.White,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("同步中", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                                } else {
                                    Text("完成", fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
                                }
                            }
                        } else if (isMultiSelectMode) {
                            val allSelected = filteredAndSortedSongs.isNotEmpty() &&
                                filteredAndSortedSongs.all { selectedSongIds.contains(it.selectionKey()) }
                            IconButton(
                                onClick = {
                                    selectedSongIds = if (allSelected) {
                                        emptySet()
                                    } else {
                                        filteredAndSortedSongs.map { it.selectionKey() }.toSet()
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = if (allSelected) Icons.Rounded.RemoveDone else Icons.Rounded.DoneAll,
                                    contentDescription = if (allSelected) "取消全选" else "全选",
                                    tint = activeAccentColor
                                )
                            }
                        } else {
                            AnimatedVisibility(
                                visible = showCollapsedPlayInTopBar && filteredAndSortedSongs.isNotEmpty(),
                                enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(180)),
                                exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(140))
                            ) {
                                val miniInk = resolveContrastInkOnAccent(activeAccentColor)
                                Surface(
                                    shape = CircleShape,
                                    color = activeAccentColor,
                                    modifier = Modifier
                                        .padding(end = 4.dp)
                                        .softCardClickable(shape = CircleShape) {
                                            if (filteredAndSortedSongs.isNotEmpty()) {
                                                playFromPlaylist(filteredAndSortedSongs.first(), filteredAndSortedSongs)
                                            }
                                        }
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.5.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.PlayArrow,
                                            contentDescription = "播放全部",
                                            tint = miniInk,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Spacer(modifier = Modifier.width(3.dp))
                                        Text(
                                            text = "播放",
                                            color = miniInk,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.ExtraBold
                                        )
                                    }
                                }
                            }

                            if (songs.isNotEmpty()) {
                                IconButton(
                                    onClick = {
                                        isMultiSelectMode = true
                                        selectedSongIds = emptySet()
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Checklist,
                                        contentDescription = "批量多选",
                                        tint = topBarSecondaryInk
                                    )
                                }
                            }

                            if (isHistory && songs.isNotEmpty()) {
                                IconButton(onClick = viewModel::clearHistory) {
                                    Icon(
                                        imageVector = Icons.Rounded.DeleteOutline,
                                        contentDescription = "清空历史",
                                        tint = MaterialTheme.colorScheme.error.copy(alpha = 0.85f)
                                    )
                                }
                            }

                            if (isHistory) {
                                var plRefreshSpin by remember { mutableIntStateOf(0) }
                                IconButton(
                                    onClick = {
                                        plRefreshSpin += 1
                                        viewModel.refreshCurrentPlaylistOnly("history")
                                    }
                                ) {
                                    ConceptFluidRefreshIcon(
                                        tint = topBarSecondaryInk,
                                        isRefreshing = loading,
                                        spinTrigger = plRefreshSpin,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            } else if (currentPlaylist != null) {
                                IconButton(
                                    onClick = {
                                        isSubSheetDismissing = false
                                        showManageSheet = true
                                    }
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.MoreVert,
                                        contentDescription = "更多管理",
                                        tint = topBarSecondaryInk,
                                        modifier = Modifier.size(21.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

            // 右下角悬浮按钮组（排序与多选态自动让位隐藏，接入与底栏同源的实时磨砂玻璃材质）
            Column(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 18.dp, bottom = 104.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                FloatingScrollToTopButton(
                    visible = showScrollToTop,
                    backdropState = playlistBackdropState,
                    onClick = {
                        coroutineScope.launch {
                            listState.smoothFastScrollToItem(0)
                        }
                    }
                )

                FloatingLocateCurrentSongButton(
                    visible = showLocateButton,
                    accentColor = ConceptPrimary,
                    backdropState = playlistBackdropState,
                    onClick = {
                        if (playingSongIndex >= 0) {
                            coroutineScope.launch {
                                if (playingSongIndex >= displayedPlaylistSongs.size) {
                                    minVisiblePlaylistSongs = maxOf(minVisiblePlaylistSongs, playingSongIndex + 24)
                                    withFrameNanos { }
                                }
                                val headerOffset = if (adaptiveInfo.useTwoPaneDetailLayout) 1 else 2
                                val targetLazyIndex = (headerOffset + playingSongIndex - 2).coerceAtLeast(0)
                                listState.smoothFastScrollToItem(targetLazyIndex)
                            }
                        }
                    }
                )
            }

            if (showPlaylistCoverPreview && (effectivePlaylistCoverUrl.isNotBlank() || canEditCover)) {
                val previewAccent = if (isLikedPlaylist) ConceptCoralAccent else ConceptPrimary
                val previewGradient = if (isLikedPlaylist) {
                    listOf(ConceptCoralAccent, Color(0xFFC2410C))
                } else {
                    listOf(ConceptPrimary, ConceptPrimaryDark)
                }
                HdArtworkPreviewDialog(
                    artworkUrl = effectivePlaylistCoverUrl,
                    title = currentPlaylist?.title ?: if (isLikedPlaylist) "我喜欢的音乐" else "精选歌单",
                    subtitle = currentPlaylist?.creatorName.orEmpty(),
                    category = ArtworkDownloadCategory.PLAYLIST_COVER,
                    iconOnlySaveButton = false,
                    accentColor = previewAccent,
                    canChangeCover = canEditCover,
                    hasCustomCover = hasCustomPlaylistCover,
                    isUpdatingCover = isUpdatingPlaylistCover,
                    onChangeCoverClick = launchCoverPicker,
                    onResetCustomCoverClick = {
                        if (!isUpdatingPlaylistCover) {
                            isUpdatingPlaylistCover = true
                            viewModel.resetPlaylistCustomCover(
                                playlist = currentPlaylist,
                                fallbackPlaylistId = playlistId,
                                fallbackSongs = songs
                            ) { _, msg ->
                                isUpdatingPlaylistCover = false
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    placeholderIcon = if (isLikedPlaylist) Icons.Rounded.Favorite else Icons.Rounded.MusicNote,
                    placeholderGradientColors = previewGradient,
                    onDismiss = { if (!isUpdatingPlaylistCover) showPlaylistCoverPreview = false }
                )
            }

            if (pendingCropCoverUri != null) {
                val targetUri = pendingCropCoverUri!!
                val cropAccent = if (isLikedPlaylist) ConceptCoralAccent else ConceptPrimary
                CoverSquareCropDialog(
                    imageUri = targetUri,
                    title = if (isLikedPlaylist) "裁剪「我喜欢」封面" else "裁剪歌单封面",
                    accentColor = cropAccent,
                    onDismiss = { pendingCropCoverUri = null },
                    onConfirmCroppedJpeg = { croppedJpeg ->
                        pendingCropCoverUri = null
                        isUpdatingPlaylistCover = true
                        viewModel.updatePlaylistCover(
                            playlist = currentPlaylist,
                            fallbackPlaylistId = playlistId,
                            croppedJpegBytes = croppedJpeg
                        ) { _, msg ->
                            isUpdatingPlaylistCover = false
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        }
                    }
                )
            }

            if (showSharePlaylistSheet && currentPlaylist != null) {
                com.concept.music.ui.components.ShareMusicBottomSheet(
                    playlist = currentPlaylist.copy(
                        coverUrl = effectivePlaylistCoverUrl,
                        trackCount = if (currentPlaylist.trackCount > 0) currentPlaylist.trackCount else songs.size
                    ),
                    onDismiss = {
                        showSharePlaylistSheet = false
                        isSubSheetDismissing = false
                    }
                )
            }

            if (showManageSheet && currentPlaylist != null) {
                PlaylistManageBottomSheet(
                    playlist = currentPlaylist,
                    isCustomCreated = isCustomCreated,
                    isPureLocalPlaylist = isPureLocalPlaylist,
                    canShare = !isHistory && !isPureLocalPlaylist,
                    isRefreshing = loading,
                    duplicateCount = duplicateSongsInPlaylist.size,
                    onCheckDuplicates = if (isCustomCreated && songs.size >= 2) {
                        {
                            showManageSheet = false
                            isSubSheetDismissing = false
                            if (duplicateSongsInPlaylist.isEmpty()) {
                                Toast.makeText(context, "太棒了，当前歌单没有重复歌曲", Toast.LENGTH_SHORT).show()
                            } else {
                                showDuplicateCleanSheet = true
                            }
                        }
                    } else null,
                    onShare = {
                        showManageSheet = false
                        isSubSheetDismissing = false
                        val shareTarget = currentPlaylist.copy(
                            coverUrl = effectivePlaylistCoverUrl,
                            trackCount = if (currentPlaylist.trackCount > 0) currentPlaylist.trackCount else songs.size
                        )
                        if (onSharePlaylist != null) {
                            onSharePlaylist(shareTarget)
                        } else {
                            showSharePlaylistSheet = true
                        }
                    },
                    onRefresh = {
                        showManageSheet = false
                        isSubSheetDismissing = false
                        viewModel.refreshCurrentPlaylistOnly(playlistId)
                    },
                    onDeletePlaylist = {
                        showManageSheet = false
                        isSubSheetDismissing = false
                        showDeletePlaylistDialog = true
                    },
                    onDismissStart = { isSubSheetDismissing = true },
                    onDismiss = {
                        showManageSheet = false
                        isSubSheetDismissing = false
                    }
                )
            }

            if (showDuplicateCleanSheet && currentPlaylist != null) {
                PlaylistDuplicateCleanSheet(
                    playlistTitle = currentPlaylist.title,
                    duplicates = duplicateSongsInPlaylist,
                    isCleaning = isCleaningDuplicates,
                    onConfirmClean = {
                        if (!isCleaningDuplicates && duplicateSongsInPlaylist.isNotEmpty()) {
                            isCleaningDuplicates = true
                            val targets = duplicateSongsInPlaylist
                            viewModel.removeSongsFromPlaylistBatch(currentPlaylist, targets) { _, msg ->
                                isCleaningDuplicates = false
                                showDuplicateCleanSheet = false
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    onDismiss = {
                        if (!isCleaningDuplicates) showDuplicateCleanSheet = false
                    }
                )
            }

            // 底部常驻悬浮多选操作条（随滚动常驻可见，自动避让迷你播放栏，一步完成播放/下一首/加歌单/移出）
            ConceptSoftFloatingVisibility(
                visible = isMultiSelectMode && !isInlineReorderMode,
                slideOffsetYDp = 24.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 90.dp)
            ) { progressProvider ->
                val chosenSongs = remember(filteredAndSortedSongs, selectedSongIds) {
                    filteredAndSortedSongs.filter { selectedSongIds.contains(it.selectionKey()) }
                }
                val hasSelection = chosenSongs.isNotEmpty()
                val dockDark = LocalIsDarkTheme.current
                Box(
                    modifier = Modifier
                        .widthIn(max = 520.dp)
                        .fillMaxWidth()
                        .conceptSoftPopupShadow(
                            cornerRadius = 24.dp,
                            isDark = dockDark,
                            ambientAlphaMultiplier = 0.92f,
                            progressProvider = progressProvider
                        )
                ) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = Color.Transparent,
                        shadowElevation = 0.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                alpha = (progressProvider() * 1.45f).coerceIn(0f, 1f)
                            }
                            .colorOsFrostedGlass(
                                backdropState = playlistBackdropState,
                                shape = RoundedCornerShape(24.dp),
                                isDark = dockDark,
                                variant = FrostedGlassVariant.FLOATING_CAPSULE,
                                freezeBackdrop = !isMultiSelectMode
                            )
                    ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MultiSelectDockAction(
                            icon = Icons.Rounded.PlayArrow,
                            label = "播放",
                            tint = ConceptPrimary,
                            enabled = hasSelection,
                            onClick = {
                                if (chosenSongs.isNotEmpty()) {
                                    onSongClick(chosenSongs.first(), chosenSongs)
                                    isMultiSelectMode = false
                                    selectedSongIds = emptySet()
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        if (onAddNextPlay != null) {
                            MultiSelectDockAction(
                                icon = Icons.Rounded.QueuePlayNext,
                                label = "下一首",
                                tint = ConceptMintAccent,
                                enabled = hasSelection,
                                onClick = {
                                    if (chosenSongs.isNotEmpty()) {
                                        chosenSongs.asReversed().forEach { onAddNextPlay(it) }
                                        Toast.makeText(context, "已将 ${chosenSongs.size} 首加入下一首播放", Toast.LENGTH_SHORT).show()
                                        isMultiSelectMode = false
                                        selectedSongIds = emptySet()
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        MultiSelectDockAction(
                            icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                            label = "加歌单",
                            tint = MaterialTheme.colorScheme.onSurface,
                            enabled = hasSelection,
                            onClick = { showBatchAddToPlaylistDialog = true },
                            modifier = Modifier.weight(1f)
                        )
                        if (canBatchDownload) {
                            MultiSelectDockAction(
                                icon = Icons.Rounded.Download,
                                label = "下载",
                                tint = ConceptMintAccent,
                                enabled = hasSelection,
                                onClick = { showBatchDownloadDialog = true },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (isCustomCreated && currentPlaylist != null) {
                            MultiSelectDockAction(
                                icon = Icons.Rounded.DeleteOutline,
                                label = if (isBatchRemoving) "移出中" else "移出",
                                tint = MaterialTheme.colorScheme.error,
                                enabled = hasSelection && !isBatchRemoving,
                                onClick = { showBatchRemoveDialog = true },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
                }
            }

            if (showBatchDownloadDialog && canBatchDownload) {
                val chosenSongs = remember(filteredAndSortedSongs, selectedSongIds) {
                    filteredAndSortedSongs.filter { selectedSongIds.contains(it.selectionKey()) && !it.isLocalSong }
                }
                if (chosenSongs.isNotEmpty()) {
                    BatchSongDownloadDialog(
                        songs = chosenSongs,
                        sourceTitle = currentPlaylist?.title ?: if (isLikedPlaylist) "我喜欢的音乐" else "当前歌单",
                        onDismiss = { showBatchDownloadDialog = false },
                        onOpenDownloadSettings = onOpenDownloadSettings,
                        onEnqueued = {
                            isMultiSelectMode = false
                            selectedSongIds = emptySet()
                        }
                    )
                } else {
                    LaunchedEffect(showBatchDownloadDialog) {
                        Toast.makeText(context, "所选曲目均为本地音频，无需重复下载", Toast.LENGTH_SHORT).show()
                        showBatchDownloadDialog = false
                    }
                }
            }
        }

    // 批量移出自建歌单二次确认
    if (showBatchRemoveDialog && isCustomCreated && currentPlaylist != null) {
        val chosenSongs = filteredAndSortedSongs.filter { selectedSongIds.contains(it.selectionKey()) }
        AlertDialog(
            onDismissRequest = { if (!isBatchRemoving) showBatchRemoveDialog = false },
            title = { Text("批量移出歌曲") },
            text = { Text("确定要从歌单「${currentPlaylist.title}」中移出已选的 ${chosenSongs.size} 首歌曲吗？") },
            confirmButton = {
                TextButton(
                    enabled = !isBatchRemoving && chosenSongs.isNotEmpty(),
                    onClick = {
                        isBatchRemoving = true
                        viewModel.removeSongsFromPlaylistBatch(currentPlaylist, chosenSongs) { ok, msg ->
                            isBatchRemoving = false
                            showBatchRemoveDialog = false
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            if (ok) {
                                isMultiSelectMode = false
                                selectedSongIds = emptySet()
                            }
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text(if (isBatchRemoving) "移出中..." else "确认移出")
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !isBatchRemoving,
                    onClick = { showBatchRemoveDialog = false }
                ) {
                    Text("取消")
                }
            }
        )
    }

    // 批量添加到歌单弹窗
    if (showBatchAddToPlaylistDialog) {
        val chosenSongs = filteredAndSortedSongs.filter { selectedSongIds.contains(it.selectionKey()) }
        val lead = chosenSongs.firstOrNull()
        val allLocalBatch = chosenSongs.isNotEmpty() && chosenSongs.all { it.isLocalSong }
        if (lead != null) {
            AddToPlaylistDialog(
                song = lead,
                playlists = playlists,
                batchCount = chosenSongs.size,
                headerSubtitleOverride = if (allLocalBatch) "本地歌曲仅本机保存，不会同步至云端" else null,
                createPlaylistHint = if (allLocalBatch) "创建纯本地歌单（不同步歌单名至云端）" else null,
                onSelectPlaylist = { targetPl ->
                    showBatchAddToPlaylistDialog = false
                    viewModel.addSongsToPlaylistBatch(targetPl, chosenSongs) { _, msg ->
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                    isMultiSelectMode = false
                    selectedSongIds = emptySet()
                },
                onCreateNewPlaylist = {
                    showBatchAddToPlaylistDialog = false
                    showCreateDialogFromAdd = true
                },
                onDismiss = { showBatchAddToPlaylistDialog = false }
            )
        }
    }

    // 删除自建歌单二次确认
    if (showDeletePlaylistDialog && currentPlaylist != null) {
        AlertDialog(
            onDismissRequest = { showDeletePlaylistDialog = false },
            title = { Text(if (isPureLocalPlaylist) "删除本地歌单" else "删除歌单") },
            text = {
                Text(
                    if (isPureLocalPlaylist) {
                        "确定要删除本地歌单「${currentPlaylist.title}」吗？仅删除歌单记录，不会删除手机中的音频文件。"
                    } else {
                        "确定要删除歌单「${currentPlaylist.title}」吗？删除后云端数据不可恢复。"
                    }
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeletePlaylistDialog = false
                        viewModel.deletePlaylist(currentPlaylist) { success, msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            if (success) {
                                onBack()
                            }
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Text("确认删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeletePlaylistDialog = false }) {
                    Text("取消")
                }
            }
        )
    }

    // 取消收藏歌单二次确认
    if (showUncollectPlaylistDialog && currentPlaylist != null) {
        AlertDialog(
            onDismissRequest = { showUncollectPlaylistDialog = false },
            title = { Text("取消收藏") },
            text = { Text("确定要取消收藏歌单「${currentPlaylist.title}」吗？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showUncollectPlaylistDialog = false
                        viewModel.deletePlaylist(currentPlaylist) { _, msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                ) {
                    Text("取消收藏")
                }
            },
            dismissButton = {
                TextButton(onClick = { showUncollectPlaylistDialog = false }) {
                    Text("保留")
                }
            }
        )
    }

    // 单曲更多操作备用抽屉（统一迁移至零抖动 ConceptAdaptiveBottomSheetContainer）
    if (selectedSongForMenu != null) {
        val targetSong = selectedSongForMenu!!
        ConceptAdaptiveBottomSheetContainer(
            onDismiss = { selectedSongForMenu = null },
            zIndex = 92f,
            wrapContentHeight = true,
            containerColor = conceptSheetContainerColor(),
            showDragHandle = true
        ) { _ ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 6.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center
                    ) {
                        val menuCoverModel = rememberOptimizedAsyncImageModel(
                            rawUrl = targetSong.coverUrl,
                            sizePx = 128,
                            targetCdnSize = "150"
                        )
                        if (menuCoverModel != null) {
                            AsyncImage(
                                model = menuCoverModel,
                                contentDescription = targetSong.title,
                                contentScale = ContentScale.Crop,
                                filterQuality = FilterQuality.Low,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.MusicNote,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = targetSong.title,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = targetSong.artist,
                            style = MaterialTheme.typography.bodySmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .softClickable {
                            val s = targetSong
                            selectedSongForMenu = null
                            val appCtx = context.applicationContext
                            if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.STORAGE_EXPORT)) {
                                Toast.makeText(
                                    appCtx,
                                    "已在权限管理中关闭「存储读写与相册导出」权限，请先在设置-权限管理中开启",
                                    Toast.LENGTH_LONG
                                ).show()
                            } else {
                                coroutineScope.launch {
                                    val res = withContext(Dispatchers.IO) {
                                        HdArtworkSaver.saveArtworkToGallery(
                                            context = appCtx,
                                            rawUrl = s.coverUrl,
                                            category = ArtworkDownloadCategory.SONG_COVER,
                                            title = s.title,
                                            subtitle = s.artist,
                                            songForFallback = s
                                        )
                                    }
                                    val msg = when (res) {
                                        is ArtworkSaveResult.Success -> res.message
                                        is ArtworkSaveResult.PermissionDisabled -> res.message
                                        is ArtworkSaveResult.Failure -> res.message
                                    }
                                    Toast.makeText(appCtx, msg, Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                        .padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Image,
                        contentDescription = null,
                        tint = ConceptCyanAccent,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Text(
                        text = "保存歌曲封面",
                        style = MaterialTheme.typography.bodyLarge
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .softClickable {
                            val s = targetSong
                            selectedSongForMenu = null
                            songToAddToPlaylist = s
                        }
                        .padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.PlaylistAdd,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(24.dp)
                    )
                    Spacer(modifier = Modifier.width(16.dp))
                    Text(
                        text = "添加到其他歌单",
                        style = MaterialTheme.typography.bodyLarge
                    )
                }

                if (isCustomCreated && currentPlaylist != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .softClickable {
                                val s = targetSong
                                selectedSongForMenu = null
                                viewModel.removeSongFromPlaylist(currentPlaylist, s) { _, msg ->
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                            }
                            .padding(vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(16.dp))
                        Text(
                            text = "从歌单中移除",
                            style = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.error)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    // 添加到歌单 Dialog
    if (songToAddToPlaylist != null) {
        val s = songToAddToPlaylist!!
        AddToPlaylistDialog(
            song = s,
            playlists = playlists,
            headerSubtitleOverride = if (s.isLocalSong) "本地歌曲仅本机保存，不会同步至云端" else null,
            createPlaylistHint = if (s.isLocalSong) "创建纯本地歌单（不同步歌单名至云端）" else null,
            onSelectPlaylist = { targetPl ->
                songToAddToPlaylist = null
                viewModel.addSongToPlaylist(targetPl, s) { _, msg ->
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            },
            onCreateNewPlaylist = {
                showCreateDialogFromAdd = true
            },
            onDismiss = { songToAddToPlaylist = null }
        )
    }

    if (showCreateDialogFromAdd) {
        val pendingSingle = songToAddToPlaylist
        val pendingBatch = if (isMultiSelectMode) {
            filteredAndSortedSongs.filter { it.selectionKey() in selectedSongIds }
        } else emptyList()
        val pendingAll = if (pendingSingle != null) listOf(pendingSingle) else pendingBatch
        val isPureLocalCreate = pendingAll.isNotEmpty() && pendingAll.all { it.isLocalSong }

        CreatePlaylistDialog(
            title = if (isPureLocalCreate) "新建本地歌单" else "新建歌单",
            subtitle = if (isPureLocalCreate) "纯本地音乐歌单仅保存在本机，不会同步歌单名或曲目至云端" else "输入歌单名称，创建专属音乐集",
            onDismiss = { showCreateDialogFromAdd = false },
            onConfirmWithCallback = { name, onComplete ->
                if (isPureLocalCreate) {
                    viewModel.createLocalOnlyPlaylist(
                        name = name,
                        initialSongs = pendingAll,
                        onResult = { success, msg ->
                            if (success) {
                                songToAddToPlaylist = null
                                if (pendingBatch.isNotEmpty()) {
                                    isMultiSelectMode = false
                                    selectedSongIds = emptySet()
                                }
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            onComplete(success)
                        }
                    )
                } else {
                    viewModel.createPlaylist(
                        name = name,
                        onCreatedPlaylist = { createdPl ->
                            if (createdPl != null) {
                                when {
                                    pendingSingle != null -> {
                                        songToAddToPlaylist = null
                                        viewModel.addSongToPlaylist(createdPl, pendingSingle) { _, addMsg ->
                                            Toast.makeText(context, addMsg, Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    pendingBatch.isNotEmpty() -> {
                                        isMultiSelectMode = false
                                        selectedSongIds = emptySet()
                                        viewModel.addSongsToPlaylistBatch(createdPl, pendingBatch) { _, addMsg ->
                                            Toast.makeText(context, addMsg, Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            }
                        },
                        onResult = { success, msg ->
                            if (!success || (pendingSingle == null && pendingBatch.isEmpty())) {
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                            onComplete(success)
                        }
                    )
                }
            }
        )
    }

    if (showEditPlaylistDialog && currentPlaylist != null) {
        EditPlaylistMetaDialog(
            playlist = currentPlaylist,
            onDismiss = { showEditPlaylistDialog = false },
            onSave = { newName, newIntro, onDone ->
                viewModel.updatePlaylistMeta(currentPlaylist, newName, newIntro) { ok, msg ->
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    onDone(ok)
                    if (ok) showEditPlaylistDialog = false
                }
            }
        )
    }
}
