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


@Composable
internal fun PlaylistDetailDialogsHost(
    viewModel: LibraryViewModel,
    context: android.content.Context,
    coroutineScope: kotlinx.coroutines.CoroutineScope,
    currentPlaylist: Playlist?,
    playlists: List<Playlist>,
    filteredAndSortedSongs: List<Song>,
    isCustomCreated: Boolean,
    isPureLocalPlaylist: Boolean,
    isMultiSelectMode: Boolean,
    selectedSongIds: Set<String>,
    showBatchRemoveDialog: Boolean,
    isBatchRemoving: Boolean,
    showBatchAddToPlaylistDialog: Boolean,
    showDeletePlaylistDialog: Boolean,
    showUncollectPlaylistDialog: Boolean,
    selectedSongForMenu: Song?,
    songToAddToPlaylist: Song?,
    showCreateDialogFromAdd: Boolean,
    showEditPlaylistDialog: Boolean,
    onSetBatchRemoving: (Boolean) -> Unit,
    onDismissBatchRemove: () -> Unit,
    onDismissBatchAdd: () -> Unit,
    onDismissDeletePlaylist: () -> Unit,
    onDismissUncollectPlaylist: () -> Unit,
    onDismissSongMenu: () -> Unit,
    onRequestAddSongToPlaylist: (Song) -> Unit,
    onDismissAddSongToPlaylist: () -> Unit,
    onOpenCreateDialogFromAdd: () -> Unit,
    onDismissCreateDialogFromAdd: () -> Unit,
    onDismissEditPlaylist: () -> Unit,
    onClearMultiSelect: () -> Unit,
    onBack: () -> Unit
) {
    // 批量移出自建歌单二次确认
    if (showBatchRemoveDialog && isCustomCreated && currentPlaylist != null) {
        val chosenSongs = filteredAndSortedSongs.filter { selectedSongIds.contains(it.selectionKey()) }
        AlertDialog(
            onDismissRequest = { if (!isBatchRemoving) onDismissBatchRemove() },
            title = { Text("批量移出歌曲") },
            text = { Text("确定要从歌单「${currentPlaylist.title}」中移出已选的 ${chosenSongs.size} 首歌曲吗？") },
            confirmButton = {
                TextButton(
                    enabled = !isBatchRemoving && chosenSongs.isNotEmpty(),
                    onClick = {
                        onSetBatchRemoving(true)
                        viewModel.removeSongsFromPlaylistBatch(currentPlaylist, chosenSongs) { ok, msg ->
                            onSetBatchRemoving(false)
                            onDismissBatchRemove()
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            if (ok) {
                                onClearMultiSelect()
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
                    onClick = { onDismissBatchRemove() }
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
                    onDismissBatchAdd()
                    viewModel.addSongsToPlaylistBatch(targetPl, chosenSongs) { _, msg ->
                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    }
                    onClearMultiSelect()
                },
                onCreateNewPlaylist = {
                    onDismissBatchAdd()
                    onOpenCreateDialogFromAdd()
                },
                onDismiss = { onDismissBatchAdd() }
            )
        }
    }

    // 删除自建歌单二次确认
    if (showDeletePlaylistDialog && currentPlaylist != null) {
        AlertDialog(
            onDismissRequest = { onDismissDeletePlaylist() },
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
                        onDismissDeletePlaylist()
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
                TextButton(onClick = { onDismissDeletePlaylist() }) {
                    Text("取消")
                }
            }
        )
    }

    // 取消收藏歌单二次确认
    if (showUncollectPlaylistDialog && currentPlaylist != null) {
        AlertDialog(
            onDismissRequest = { onDismissUncollectPlaylist() },
            title = { Text("取消收藏") },
            text = { Text("确定要取消收藏歌单「${currentPlaylist.title}」吗？") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDismissUncollectPlaylist()
                        viewModel.deletePlaylist(currentPlaylist) { _, msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                ) {
                    Text("取消收藏")
                }
            },
            dismissButton = {
                TextButton(onClick = { onDismissUncollectPlaylist() }) {
                    Text("保留")
                }
            }
        )
    }

    // 单曲更多操作备用抽屉（统一迁移至零抖动 ConceptAdaptiveBottomSheetContainer）
    if (selectedSongForMenu != null) {
        val targetSong = selectedSongForMenu
        ConceptAdaptiveBottomSheetContainer(
            onDismiss = { onDismissSongMenu() },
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
                            onDismissSongMenu()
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
                            onDismissSongMenu()
                            onRequestAddSongToPlaylist(s)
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
                                onDismissSongMenu()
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
        val s = songToAddToPlaylist
        AddToPlaylistDialog(
            song = s,
            playlists = playlists,
            headerSubtitleOverride = if (s.isLocalSong) "本地歌曲仅本机保存，不会同步至云端" else null,
            createPlaylistHint = if (s.isLocalSong) "创建纯本地歌单（不同步歌单名至云端）" else null,
            onSelectPlaylist = { targetPl ->
                onDismissAddSongToPlaylist()
                viewModel.addSongToPlaylist(targetPl, s) { _, msg ->
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            },
            onCreateNewPlaylist = {
                onOpenCreateDialogFromAdd()
            },
            onDismiss = { onDismissAddSongToPlaylist() }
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
            onDismiss = { onDismissCreateDialogFromAdd() },
            onConfirmWithCallback = { name, onComplete ->
                if (isPureLocalCreate) {
                    viewModel.createLocalOnlyPlaylist(
                        name = name,
                        initialSongs = pendingAll,
                        onResult = { success, msg ->
                            if (success) {
                                onDismissAddSongToPlaylist()
                                if (pendingBatch.isNotEmpty()) {
                                    onClearMultiSelect()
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
                                        onDismissAddSongToPlaylist()
                                        viewModel.addSongToPlaylist(createdPl, pendingSingle) { _, addMsg ->
                                            Toast.makeText(context, addMsg, Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                    pendingBatch.isNotEmpty() -> {
                                        onClearMultiSelect()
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
            onDismiss = { onDismissEditPlaylist() },
            onSave = { newName, newIntro, onDone ->
                viewModel.updatePlaylistMeta(currentPlaylist, newName, newIntro) { ok, msg ->
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                    onDone(ok)
                    if (ok) onDismissEditPlaylist()
                }
            }
        )
    }
}
