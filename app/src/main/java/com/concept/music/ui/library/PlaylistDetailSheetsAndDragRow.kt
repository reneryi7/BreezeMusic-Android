package com.concept.music.ui.library

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Comment
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import com.concept.music.data.model.Playlist
import com.concept.music.data.model.Song
import com.concept.music.data.repository.PlaylistCoverOverrideRepository
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionType
import com.concept.music.ui.components.AddToPlaylistDialog
import com.concept.music.ui.components.ArtworkDownloadCategory
import com.concept.music.ui.components.ArtworkSaveResult
import com.concept.music.ui.components.BatchSongDownloadDialog
import com.concept.music.ui.components.ConceptAdaptiveBottomSheetContainer
import com.concept.music.ui.components.ConceptListDragReorderState
import com.concept.music.ui.components.CoverSquareCropDialog
import com.concept.music.ui.components.CreatePlaylistDialog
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
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptPrimaryDark
import com.concept.music.ui.theme.ConceptStageBackground
import com.concept.music.ui.theme.LocalConceptAdaptiveInfo
import com.concept.music.ui.theme.conceptCyanAccentColor
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.rememberCategorySwitchGraphicModifier
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.LibraryViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.Collator
import java.util.Locale

@Composable
internal fun MultiSelectDockAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val effectiveTint = if (enabled) tint else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .softClickable(enabled = enabled, pressScale = 0.94f, onClick = onClick)
            .padding(vertical = 7.dp, horizontal = 4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = effectiveTint,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = label,
            color = effectiveTint,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

@Composable
internal fun InlineDraggableSongRow(
    idx: Int,
    totalCount: Int,
    entry: SortableTrackEntry,
    saving: Boolean,
    reorderState: ConceptListDragReorderState,
    onResolveLiveIndex: (String) -> Int,
    onMoveItem: (Int, Int) -> Unit,
    onHapticStart: () -> Unit
) {
    val song = entry.song
    val isActiveReorder = reorderState.isDragging
    val isDragged = isActiveReorder && reorderState.dragStartIndex == idx
    val targetNeighborShiftPx = reorderState.targetNeighborShiftPxForIndex(idx)
    val displayOrderIdx = reorderState.displayOrderIndexFor(idx)

    // 对标 PlayQueueBottomSheet：每行独立 Animatable 弹簧平滑让位，告别生硬阶跃
    val neighborOffsetAnim = remember(entry.stableKey) { Animatable(0f) }
    LaunchedEffect(isActiveReorder, targetNeighborShiftPx) {
        if (!isActiveReorder) {
            neighborOffsetAnim.snapTo(0f)
        } else {
            neighborOffsetAnim.animateTo(
                targetValue = targetNeighborShiftPx,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow
                )
            )
        }
    }

    val dragScale by animateFloatAsState(
        targetValue = if (isDragged && !reorderState.isSettlingDrop) 1.028f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "playlistInlineDragScale"
    )
    val dragElevation by animateDpAsState(
        targetValue = if (isDragged && !reorderState.isSettlingDrop) 14.dp else 0.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "playlistInlineDragElevation"
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .zIndex(if (isDragged) 12f else 0f)
            .graphicsLayer {
                translationY = when {
                    !isActiveReorder -> 0f
                    isDragged -> reorderState.activeDragTranslationY()
                    else -> neighborOffsetAnim.value
                }
                scaleX = dragScale
                scaleY = dragScale
                shadowElevation = dragElevation.toPx()
                shape = RoundedCornerShape(16.dp)
                clip = false
            }
            .semantics {
                contentDescription = "${song.title}，${song.artist}，第 ${displayOrderIdx + 1} 首，共 $totalCount 首"
                customActions = buildList {
                    if (idx > 0) {
                        add(CustomAccessibilityAction("置顶") { onMoveItem(idx, 0); true })
                        add(CustomAccessibilityAction("上移一位") { onMoveItem(idx, idx - 1); true })
                    }
                    if (idx < totalCount - 1) {
                        add(CustomAccessibilityAction("下移一位") { onMoveItem(idx, idx + 1); true })
                    }
                }
            }
    ) {
        SongItemRow(
            song = song,
            onClick = {},
            orderIndex = displayOrderIdx + 1,
            isReorderMode = true,
            isDraggingRow = isDragged,
            dragHandleModifier = Modifier.pointerInput(entry.stableKey, totalCount, saving) {
                if (saving) return@pointerInput
                detectDragGestures(
                    onDragStart = {
                        val liveIdx = onResolveLiveIndex(entry.stableKey)
                        if (liveIdx >= 0) {
                            onHapticStart()
                            reorderState.startDrag(liveIdx)
                        }
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        reorderState.onDragDelta(dragAmount.y)
                    },
                    onDragEnd = { reorderState.finishDrag() },
                    onDragCancel = { reorderState.finishDrag() }
                )
            },
            trailingActionContent = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "#${(displayOrderIdx + 1).toString().padStart(2, '0')}",
                        color = if (isDragged) ConceptPrimary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                        fontSize = 11.5.sp,
                        fontWeight = if (isDragged) FontWeight.ExtraBold else FontWeight.SemiBold,
                        modifier = Modifier.padding(end = 2.dp)
                    )
                    if (idx > 0 && !isActiveReorder) {
                        IconButton(
                            enabled = !saving,
                            onClick = { onMoveItem(idx, 0) },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.VerticalAlignTop,
                                contentDescription = "移至顶部",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        )
    }
}

@Composable
internal fun PlaylistManageBottomSheet(
    playlist: Playlist,
    isCustomCreated: Boolean,
    isPureLocalPlaylist: Boolean = false,
    canShare: Boolean,
    isRefreshing: Boolean,
    onShare: () -> Unit,
    onRefresh: () -> Unit,
    onDeletePlaylist: () -> Unit,
    onDismissStart: () -> Unit,
    onDismiss: () -> Unit
) {
    val cardBg = conceptElevatedSurfaceColor()
    val textPrimary = MaterialTheme.colorScheme.onSurface
    val textSecondary = MaterialTheme.colorScheme.onSurfaceVariant

    ConceptAdaptiveBottomSheetContainer(
        onDismiss = onDismiss,
        onDismissStart = onDismissStart,
        zIndex = 90f,
        portraitMinHeight = 160.dp,
        portraitMaxHeight = 460.dp,
        wrapContentHeight = true
    ) { _ ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .sheetVerticalDragGesture(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("歌单管理", fontSize = 17.5.sp, fontWeight = FontWeight.ExtraBold, color = textPrimary)
                Text(playlist.title, fontSize = 12.sp, color = textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Surface(
                shape = CircleShape,
                color = cardBg,
                modifier = Modifier
                    .size(38.dp)
                    .softClickable(onClick = requestDismiss)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = textSecondary, modifier = Modifier.size(18.dp))
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (canShare) {
                PlaylistManageActionItem(
                    icon = Icons.Rounded.Share,
                    iconTint = ConceptMintAccent,
                    title = "分享歌单",
                    subtitle = "生成精美的分享卡片或复制链接",
                    cardBg = cardBg,
                    onClick = onShare
                )
            }
            PlaylistManageActionItem(
                icon = Icons.Rounded.Refresh,
                iconTint = textSecondary,
                title = if (isRefreshing) "正在刷新歌单..." else "刷新歌单曲目",
                subtitle = if (isPureLocalPlaylist) "刷新本机曲目封面与歌词信息" else "从云端重新同步最新歌曲列表",
                cardBg = cardBg,
                onClick = onRefresh
            )
            if (isCustomCreated) {
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 2.dp),
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                )
                PlaylistManageActionItem(
                    icon = Icons.Rounded.DeleteOutline,
                    iconTint = MaterialTheme.colorScheme.error,
                    title = if (isPureLocalPlaylist) "删除本地歌单" else "删除歌单",
                    subtitle = if (isPureLocalPlaylist) "仅删除本机歌单记录，不删除手机原文件" else "永久删除此自建歌单，云端不可恢复",
                    titleColor = MaterialTheme.colorScheme.error,
                    cardBg = MaterialTheme.colorScheme.error.copy(alpha = 0.08f),
                    onClick = onDeletePlaylist
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun PlaylistManageActionItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    cardBg: Color,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = cardBg,
        modifier = Modifier
            .fillMaxWidth()
            .softCardClickable(shape = RoundedCornerShape(16.dp), onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(iconTint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(19.dp))
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = titleColor, fontSize = 14.5.sp, fontWeight = FontWeight.Bold)
                Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.5.sp)
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
internal fun EditPlaylistMetaDialog(
    playlist: Playlist,
    onDismiss: () -> Unit,
    onSave: (String, String, (Boolean) -> Unit) -> Unit
) {
    var name by remember(playlist) { mutableStateOf(playlist.title) }
    var intro by remember(playlist) { mutableStateOf(playlist.description) }
    var saving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("编辑歌单信息", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { if (it.length <= 40) name = it },
                    singleLine = true,
                    enabled = !saving,
                    label = { Text("歌单名称") },
                    supportingText = { Text("${name.length}/40") },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = intro,
                    onValueChange = { if (it.length <= 300) intro = it },
                    minLines = 3,
                    maxLines = 6,
                    enabled = !saving,
                    label = { Text("歌单简介") },
                    placeholder = { Text("写一句关于这个歌单的心情或说明...") },
                    supportingText = { Text("${intro.length}/300") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = !saving && name.trim().isNotEmpty(),
                onClick = {
                    saving = true
                    onSave(name.trim(), intro.trim()) { _ -> saving = false }
                }
            ) {
                Text(
                    text = if (saving) "保存中..." else if (playlist.isPureLocalPlaylist) "保存" else "保存同步",
                    color = ConceptPrimary,
                    fontWeight = FontWeight.Bold
                )
            }
        },
        dismissButton = {
            TextButton(enabled = !saving, onClick = onDismiss) { Text("取消") }
        }
    )
}
