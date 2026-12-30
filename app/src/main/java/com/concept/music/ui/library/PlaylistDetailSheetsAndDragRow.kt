package com.concept.music.ui.library

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.concept.music.data.model.Playlist
import com.concept.music.data.model.Song
import com.concept.music.ui.components.ConceptAdaptiveBottomSheetContainer
import com.concept.music.ui.components.ConceptListDragReorderState
import com.concept.music.ui.components.SongItemRow
import com.concept.music.ui.theme.ConceptMintAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable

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
    val latestSaving by rememberUpdatedState(saving)
    val latestResolveLiveIndex by rememberUpdatedState(onResolveLiveIndex)
    val latestOnHapticStart by rememberUpdatedState(onHapticStart)

    val pinnableContainer = LocalPinnableContainer.current
    DisposableEffect(isDragged, pinnableContainer) {
        val handle = if (isDragged) pinnableContainer?.pin() else null
        onDispose { handle?.release() }
    }
    LaunchedEffect(saving) {
        if (saving && isDragged) {
            reorderState.cancelDrag()
        }
    }

    // 对标 PlayQueueBottomSheet：每行独立 Animatable 弹簧平滑让位，告别生硬阶跃
    val reducedMotion = LocalReducedMotionEnabled.current
    val neighborOffsetAnim = remember(entry.stableKey) {
        Animatable(0f, visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD)
    }
    LaunchedEffect(isActiveReorder, targetNeighborShiftPx, reducedMotion) {
        if (!isActiveReorder) {
            neighborOffsetAnim.snapTo(0f)
        } else if (reducedMotion) {
            neighborOffsetAnim.animateTo(targetNeighborShiftPx, tween(90))
        } else {
            neighborOffsetAnim.animateTo(
                targetValue = targetNeighborShiftPx,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                    visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                )
            )
        }
    }

    val dragScaleState = animateFloatAsState(
        targetValue = if (isDragged && !reorderState.isSettlingDrop && !reducedMotion) 1.028f else 1f,
        animationSpec = if (reducedMotion) {
            tween(durationMillis = 80)
        } else {
            spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMedium,
                visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
            )
        },
        label = "playlistInlineDragScale"
    )
    // 使用零透底的 conceptSoftPopupShadow 替代硬件 shadowElevation，根治浅色主题下半透明行叠加 HWUI 阴影产生的灰底与横向长条伪影
    val dragLiftProgressState = animateFloatAsState(
        targetValue = if (isDragged && !reorderState.isSettlingDrop) 1f else 0f,
        animationSpec = if (reducedMotion) {
            tween(durationMillis = 80)
        } else {
            spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMedium,
                visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
            )
        },
        label = "playlistInlineDragLiftProgress"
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
                val s = dragScaleState.value
                scaleX = s
                scaleY = s
                shadowElevation = 0f
                clip = false
            }
            .semantics {
                contentDescription = "${song.title}，${song.artist}，第 ${displayOrderIdx + 1} 首，共 $totalCount 首"
                customActions = buildList {
                    if (!saving && idx > 0) {
                        add(CustomAccessibilityAction("置顶") { onMoveItem(idx, 0); true })
                        add(CustomAccessibilityAction("上移一位") { onMoveItem(idx, idx - 1); true })
                    }
                    if (!saving && idx < totalCount - 1) {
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
            dragLiftProgressProvider = { dragLiftProgressState.value },
            dragHandleModifier = Modifier.pointerInput(entry.stableKey, saving) {
                if (saving) return@pointerInput
                detectDragGestures(
                    onDragStart = {
                        if (!latestSaving) {
                            val liveIdx = latestResolveLiveIndex(entry.stableKey)
                            if (liveIdx >= 0) {
                                latestOnHapticStart()
                                reorderState.startDrag(liveIdx)
                            }
                        }
                    },
                    onDrag = { change, dragAmount ->
                        if (!latestSaving) {
                            change.consume()
                            reorderState.onDragDelta(dragAmount.y)
                        }
                    },
                    onDragEnd = { reorderState.finishDrag() },
                    onDragCancel = { reorderState.finishDrag() }
                )
            },
            rowLongPressDragModifier = Modifier.pointerInput(entry.stableKey, saving) {
                if (saving) return@pointerInput
                detectDragGesturesAfterLongPress(
                    onDragStart = {
                        if (!latestSaving) {
                            val liveIdx = latestResolveLiveIndex(entry.stableKey)
                            if (liveIdx >= 0) {
                                latestOnHapticStart()
                                reorderState.startDrag(liveIdx)
                            }
                        }
                    },
                    onDrag = { change, dragAmount ->
                        if (!latestSaving) {
                            change.consume()
                            reorderState.onDragDelta(dragAmount.y)
                        }
                    },
                    onDragEnd = { reorderState.finishDrag() },
                    onDragCancel = { reorderState.finishDrag() }
                )
            },
            trailingActionContent = if (idx > 0 && !isActiveReorder) {
                {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.055f))
                            .softClickable(enabled = !saving, onClick = { onMoveItem(idx, 0) }),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VerticalAlignTop,
                            contentDescription = "移至顶部",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.80f),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            } else {
                null
            }
        )
    }
}

/**
 * 纯本地 O(N) 自建歌单重复歌曲检测：
 * - 优先按非空音频 hash 判重，其次按规范化后的「歌名 + 歌手」判重；
 * - 严格保留每组重复歌曲的首条记录，返回可安全清理的多余副本列表。
 */
internal fun findDuplicateSongsInPlaylist(songs: List<Song>): List<Song> {
    if (songs.size < 2) return emptyList()
    val seenHashes = HashSet<String>(songs.size)
    val seenTitleArtist = HashSet<String>(songs.size)
    val duplicates = ArrayList<Song>()
    for (song in songs) {
        val cleanHash = song.hash.trim().lowercase(java.util.Locale.ROOT)
        val normTitle = song.title.trim().lowercase(java.util.Locale.ROOT)
        val normArtist = song.artist.trim().lowercase(java.util.Locale.ROOT)
        val taKey = if (normTitle.isNotEmpty()) "$normTitle||$normArtist" else ""
        val isHashDup = cleanHash.isNotEmpty() && !seenHashes.add(cleanHash)
        val isTitleArtistDup = taKey.isNotEmpty() && !seenTitleArtist.add(taKey)
        if (isHashDup || isTitleArtistDup) {
            duplicates.add(song)
        }
    }
    return duplicates
}

@Composable
internal fun PlaylistManageBottomSheet(
    playlist: Playlist,
    isCustomCreated: Boolean,
    isPureLocalPlaylist: Boolean = false,
    canShare: Boolean,
    isRefreshing: Boolean,
    duplicateCount: Int = 0,
    onCheckDuplicates: (() -> Unit)? = null,
    onShare: () -> Unit,
    onRefresh: () -> Unit,
    onDeletePlaylist: () -> Unit,
    onDismissStart: () -> Unit,
    onDismiss: () -> Unit
) {
    val cardBg = conceptElevatedSurfaceColor()
    val textPrimary = MaterialTheme.colorScheme.onSurface
    val textSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    ConceptAdaptiveBottomSheetContainer(
        onDismiss = {
            val action = pendingAction
            pendingAction = null
            onDismiss()
            action?.invoke()
        },
        onDismissStart = onDismissStart,
        zIndex = 90f,
        portraitMinHeight = 160.dp,
        portraitMaxHeight = 460.dp,
        wrapContentHeight = true
    ) { _ ->
        val dismissAndRun: (() -> Unit) -> Unit = { action ->
            if (pendingAction == null) {
                pendingAction = action
                requestDismiss()
            }
        }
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
                    onClick = { dismissAndRun(onShare) }
                )
            }
            PlaylistManageActionItem(
                icon = Icons.Rounded.Refresh,
                iconTint = textSecondary,
                title = if (isRefreshing) "正在刷新歌单..." else "刷新歌单曲目",
                subtitle = if (isPureLocalPlaylist) "刷新本机曲目封面与歌词信息" else "从云端重新同步最新歌曲列表",
                cardBg = cardBg,
                onClick = { dismissAndRun(onRefresh) }
            )
            if (isCustomCreated && onCheckDuplicates != null) {
                PlaylistManageActionItem(
                    icon = Icons.Rounded.CleaningServices,
                    iconTint = if (duplicateCount > 0) ConceptPrimary else textSecondary,
                    title = if (duplicateCount > 0) "清理重复歌曲（发现 $duplicateCount 首）" else "检查重复歌曲",
                    subtitle = if (duplicateCount > 0) {
                        "保留每首歌首次出现记录，一键移除多余重复项"
                    } else {
                        "快速扫描当前歌单是否存在相同曲目"
                    },
                    cardBg = cardBg,
                    onClick = { dismissAndRun(onCheckDuplicates) }
                )
            }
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
                    onClick = { dismissAndRun(onDeletePlaylist) }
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

@Composable
internal fun PlaylistDuplicateCleanSheet(
    playlistTitle: String,
    duplicates: List<Song>,
    isCleaning: Boolean,
    onConfirmClean: () -> Unit,
    onDismiss: () -> Unit
) {
    val cardBg = conceptElevatedSurfaceColor()
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    ConceptAdaptiveBottomSheetContainer(
        onDismiss = { if (!isCleaning) onDismiss() },
        zIndex = 92f,
        portraitMinHeight = 220.dp,
        portraitMaxHeight = 520.dp,
        wrapContentHeight = true
    ) { _ ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .sheetVerticalDragGesture(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = "发现 ${duplicates.size} 首重复歌曲",
                    fontSize = 17.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = primaryText
                )
                Text(
                    text = "将仅移除下方多余副本，每首歌均会保留第一条记录（$playlistTitle）",
                    fontSize = 12.sp,
                    color = subText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Surface(
                shape = CircleShape,
                color = cardBg,
                modifier = Modifier
                    .size(36.dp)
                    .softClickable(enabled = !isCleaning, onClick = requestDismiss)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = subText, modifier = Modifier.size(18.dp))
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 260.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            duplicates.forEachIndexed { idx, song ->
                Surface(
                    shape = RoundedCornerShape(13.dp),
                    color = cardBg,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${idx + 1}",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = subText,
                            modifier = Modifier.width(24.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = song.title,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = primaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = song.artist,
                                fontSize = 11.5.sp,
                                color = subText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = cardBg,
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .softCardClickable(shape = RoundedCornerShape(14.dp), enabled = !isCleaning, onClick = requestDismiss)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text("暂不清理", fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = subText)
                }
            }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = ConceptPrimary,
                modifier = Modifier
                    .weight(1.3f)
                    .height(44.dp)
                    .softCardClickable(shape = RoundedCornerShape(14.dp), enabled = !isCleaning, onClick = onConfirmClean)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = if (isCleaning) "正在清理..." else "一键移除 ${duplicates.size} 首",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = Color.White
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
    }
}
