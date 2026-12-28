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
import com.concept.music.ui.components.ConceptMultiSelectCheckboxIcon
import com.concept.music.ui.components.DetailCoverPaletteState
import com.concept.music.ui.components.DetailScrollRevealedMarqueeTitle
import com.concept.music.ui.components.DetailTopBarCollapsedPlayPill
import com.concept.music.ui.components.conceptDragRangeSelectHost
import com.concept.music.ui.components.detailAmbientHeaderWash
import com.concept.music.ui.components.formatSongsTotalDurationLabel
import com.concept.music.ui.components.rememberConceptDragRangeSelectState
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
internal fun Song.selectionKey(): String = when {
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

internal val playlistCommentCountSessionCache = com.concept.music.util.BoundedLruCache<String, Int>(48)

internal data class SortableTrackEntry(
    val stableKey: String,
    val song: Song
)

