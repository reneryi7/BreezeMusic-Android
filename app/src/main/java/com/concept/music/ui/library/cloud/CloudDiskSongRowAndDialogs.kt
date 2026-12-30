package com.concept.music.ui.library

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.CloudDiskQueryEngine
import com.concept.music.data.model.CloudDiskSortOption
import com.concept.music.data.model.CloudDiskSummary
import com.concept.music.data.model.CloudSongItem
import com.concept.music.data.model.Song
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionType
import com.concept.music.ui.components.AddToPlaylistDialog
import com.concept.music.ui.components.BadgeTag
import com.concept.music.ui.components.BatchSongDownloadDialog
import com.concept.music.ui.components.ConceptAnchoredPopup
import com.concept.music.ui.components.ConceptPopupMenuItemRow
import com.concept.music.ui.components.ConceptSoftFloatingVisibility
import com.concept.music.ui.components.CreatePlaylistDialog
import com.concept.music.ui.components.LibraryShortcutGlyph
import com.concept.music.ui.components.PlayingAudioWaveIndicator
import com.concept.music.ui.components.RefinedShortcutBadge
import com.concept.music.ui.components.conceptDragRangeSelectHost
import com.concept.music.ui.components.rememberConceptDragRangeSelectState
import com.concept.music.ui.components.SongDownloadDialog
import com.concept.music.ui.components.conceptSoftPopupShadow
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.theme.ConceptBackdropState
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptFluidRefreshIcon
import com.concept.music.ui.theme.ConceptMintAccent
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.FrostedGlassVariant
import com.concept.music.ui.theme.LocalConceptAdaptiveInfo
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.colorOsFrostedGlass
import com.concept.music.ui.theme.conceptBackdropSource
import com.concept.music.ui.theme.conceptCyanAccentColor
import com.concept.music.ui.theme.rememberConceptBackdropState
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.conceptGoldAccentColor
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.LibraryViewModel
import java.util.Locale


/**
 * 沉浸式无框云盘曲目行：
 * - 常规态完全透明融入舞台背景，彻底告别套框卡片感；
 * - 选中态 / 当前播放态通过 drawBehind 渲染 16dp 圆角柔润色阶高亮；
 * - 左侧 2 位编号或声波指示器 / 多选勾选框，中间封面 + 歌名 + 单行音质元数据，右侧 Anchored 菜单。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CloudSongRow(
    index: Int,
    item: CloudSongItem,
    isCurrent: Boolean,
    isPlaying: Boolean,
    selectionMode: Boolean,
    selected: Boolean,
    downloadEnabled: Boolean,
    cyanAccent: Color,
    goldAccent: Color,
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onDownload: () -> Unit,
    onMoreActions: (() -> Unit)?,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    val coverModel = rememberOptimizedAsyncImageModel(item.coverUrl, sizePx = 144, targetCdnSize = "150")
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant
    var menuExpanded by remember { mutableStateOf(false) }

    val badgeColor = when (item.effectiveQuality) {
        AudioQuality.HI_RES -> goldAccent
        AudioQuality.LOSSLESS -> cyanAccent
        AudioQuality.HIGH -> ConceptPrimary
        AudioQuality.STANDARD -> subText
    }
    val activeHighlight = if (item.effectiveQuality == AudioQuality.HI_RES) goldAccent else ConceptPrimary
    val highlightBg = when {
        selectionMode && selected -> cyanAccent.copy(alpha = if (isDark) 0.16f else 0.11f)
        isCurrent -> activeHighlight.copy(alpha = if (isDark) 0.14f else 0.10f)
        else -> Color.Transparent
    }

    val metaParts = remember(item) {
        buildList {
            if (item.artist.isNotBlank()) add(item.artist)
            if (item.album.isNotBlank() && item.album != "我的音乐云盘") add(item.album)
            val codecBr = item.formattedCodecAndBitrate
            if (codecBr.isNotBlank()) add(codecBr)
            if (item.formattedSize.isNotBlank()) add(item.formattedSize)
        }.joinToString(" · ")
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                if (highlightBg.alpha > 0f) {
                    val r = 16.dp.toPx()
                    drawRoundRect(
                        color = highlightBg,
                        cornerRadius = CornerRadius(r, r)
                    )
                }
            }
            .softClickable(
                pressScale = 0.985f,
                pressAlpha = 0.88f,
                onLongClick = onLongPress,
                onClick = onClick
            )
            .padding(start = 6.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 左侧：多选态展示勾选图标，当前播放态展示动态声波，常规态展示两位精致编号
        Box(
            modifier = Modifier.width(30.dp),
            contentAlignment = Alignment.Center
        ) {
            when {
                selectionMode -> {
                    Icon(
                        imageVector = if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                        contentDescription = if (selected) "已选中" else "未选中",
                        tint = if (selected) cyanAccent else subText.copy(alpha = 0.55f),
                        modifier = Modifier.size(21.dp)
                    )
                }
                isCurrent -> {
                    PlayingAudioWaveIndicator(
                        color = activeHighlight,
                        isPlaying = isPlaying,
                        modifier = Modifier.size(16.dp)
                    )
                }
                else -> {
                    Text(
                        text = String.format(Locale.US, "%02d", index),
                        fontSize = 12.5.sp,
                        fontWeight = if (index in 1..3) FontWeight.Bold else FontWeight.SemiBold,
                        color = if (index in 1..3) ConceptPrimary else subText.copy(alpha = 0.82f),
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum")
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(4.dp))

        // 封面缩略图
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(13.dp))
                .background(cyanAccent.copy(alpha = if (isDark) 0.14f else 0.11f)),
            contentAlignment = Alignment.Center
        ) {
            if (coverModel != null) {
                AsyncImage(
                    model = coverModel,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.Medium,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Album,
                    contentDescription = null,
                    tint = cyanAccent.copy(alpha = 0.78f),
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        Spacer(modifier = Modifier.width(12.dp))

        // 精简双行内容（标题 + 单行徽章与音频规格）
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.5.dp)
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                    fontSize = 15.sp
                ),
                color = if (isCurrent) activeHighlight else primaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                BadgeTag(
                    text = item.qualityBadgeLabel,
                    color = badgeColor
                )
                Text(
                    text = metaParts.ifBlank { "未知歌手" },
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.8.sp),
                    color = subText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (!selectionMode) {
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "云盘歌曲操作",
                        tint = subText,
                        modifier = Modifier.size(19.dp)
                    )
                }
                ConceptAnchoredPopup(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    width = 186.dp,
                    alignment = Alignment.TopEnd,
                    anchorOffsetY = 38.dp,
                    cornerRadius = 18.dp
                ) { requestAnimatedDismiss ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        ConceptPopupMenuItemRow(
                            text = "下一首播放",
                            icon = Icons.Rounded.QueuePlayNext,
                            onClick = {
                                requestAnimatedDismiss { onPlayNext() }
                            }
                        )
                        ConceptPopupMenuItemRow(
                            text = "添加到歌单",
                            icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                            onClick = {
                                requestAnimatedDismiss { onAddToPlaylist() }
                            }
                        )
                        if (downloadEnabled) {
                            ConceptPopupMenuItemRow(
                                text = "下载到本地",
                                icon = Icons.Rounded.Download,
                                iconTint = ConceptPrimary,
                                onClick = {
                                    requestAnimatedDismiss { onDownload() }
                                }
                            )
                        }
                        if (onMoreActions != null) {
                            ConceptPopupMenuItemRow(
                                text = "更多歌曲详情",
                                icon = Icons.Rounded.Info,
                                onClick = {
                                    requestAnimatedDismiss { onMoreActions() }
                                }
                            )
                        }
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
                        )
                        ConceptPopupMenuItemRow(
                            text = "从云盘永久删除",
                            icon = Icons.Rounded.DeleteOutline,
                            tint = ConceptCoralAccent,
                            iconTint = ConceptCoralAccent,
                            onClick = {
                                requestAnimatedDismiss { onDelete() }
                            }
                        )
                    }
                }
            }
        }
    }
}

/**
 * 底部无框圆角悬浮批量多选 Dock（与本地音乐页共用 LocalMultiSelectDockAction 交互规范，自动避让 MiniPlayerBar）
 */
@Composable
internal fun CloudMultiSelectFloatingDock(
    visible: Boolean,
    selectedItems: List<CloudSongItem>,
    deleting: Boolean,
    downloadEnabled: Boolean,
    cyanAccent: Color,
    backdropState: ConceptBackdropState? = null,
    modifier: Modifier = Modifier,
    onPlaySelected: (List<Song>) -> Unit,
    onPlayNextSelected: (List<Song>) -> Unit,
    onAddToPlaylistSelected: (List<Song>) -> Unit,
    onDownloadSelected: (List<Song>) -> Unit,
    onDeleteSelected: (List<CloudSongItem>) -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val chosenSongs = remember(selectedItems) { selectedItems.map { it.toSong() } }
    val hasSelection = chosenSongs.isNotEmpty()

    ConceptSoftFloatingVisibility(
        visible = visible,
        slideOffsetYDp = 24.dp,
        modifier = modifier
    ) { progressProvider ->
        Box(
            modifier = Modifier
                .widthIn(max = 540.dp)
                .fillMaxWidth()
                .conceptSoftPopupShadow(
                    cornerRadius = 24.dp,
                    isDark = isDark,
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
                        backdropState = backdropState,
                        shape = RoundedCornerShape(24.dp),
                        isDark = isDark,
                        variant = FrostedGlassVariant.FLOATING_CAPSULE
                    )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LocalMultiSelectDockAction(
                        icon = Icons.Rounded.PlayArrow,
                        label = "播放",
                        tint = ConceptPrimary,
                        enabled = hasSelection,
                        onClick = { if (chosenSongs.isNotEmpty()) onPlaySelected(chosenSongs) },
                        modifier = Modifier.weight(1f)
                    )
                    LocalMultiSelectDockAction(
                        icon = Icons.Rounded.QueuePlayNext,
                        label = "下一首",
                        tint = ConceptMintAccent,
                        enabled = hasSelection,
                        onClick = { if (chosenSongs.isNotEmpty()) onPlayNextSelected(chosenSongs) },
                        modifier = Modifier.weight(1f)
                    )
                    LocalMultiSelectDockAction(
                        icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                        label = "加歌单",
                        tint = cyanAccent,
                        enabled = hasSelection,
                        onClick = { if (chosenSongs.isNotEmpty()) onAddToPlaylistSelected(chosenSongs) },
                        modifier = Modifier.weight(1f)
                    )
                    if (downloadEnabled) {
                        LocalMultiSelectDockAction(
                            icon = Icons.Rounded.Download,
                            label = "下载",
                            tint = VipGold,
                            enabled = hasSelection,
                            onClick = { if (chosenSongs.isNotEmpty()) onDownloadSelected(chosenSongs) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    LocalMultiSelectDockAction(
                        icon = Icons.Rounded.DeleteOutline,
                        label = if (deleting) "删除中" else "云端删除",
                        tint = MaterialTheme.colorScheme.error,
                        enabled = hasSelection && !deleting,
                        onClick = { if (selectedItems.isNotEmpty()) onDeleteSelected(selectedItems) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
internal fun CloudDiskEmptyPlaceholder(
    isFilteredEmpty: Boolean,
    localLibraryCount: Int,
    cyanAccent: Color,
    cardBg: Color,
    onUploadFromDeviceFiles: () -> Unit,
    onUploadFromLocalLibrary: () -> Unit
) {
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = cardBg,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 46.dp, horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            RefinedShortcutBadge(
                glyph = LibraryShortcutGlyph.CLOUD_DISK,
                accentColor = cyanAccent,
                size = 54.dp
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (!isFilteredEmpty) "个人音乐云盘暂无曲目" else "没有符合筛选条件的云盘歌曲",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = primaryText
            )
            Text(
                text = if (!isFilteredEmpty) {
                    "可直接上传手机音频或本地音乐曲库中的珍藏无损，自动实时同步至酷狗云盘"
                } else {
                    "请尝试更换或清空搜索关键词"
                },
                style = MaterialTheme.typography.bodySmall,
                color = subText,
                textAlign = TextAlign.Center
            )
            if (!isFilteredEmpty) {
                Spacer(Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = onUploadFromDeviceFiles,
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = cyanAccent,
                            contentColor = Color(0xFF06161B)
                        )
                    ) {
                        Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("上传本地文件", fontWeight = FontWeight.ExtraBold, fontSize = 13.sp)
                    }
                    if (localLibraryCount > 0) {
                        FilledTonalButton(
                            onClick = onUploadFromLocalLibrary,
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(Icons.Rounded.LibraryMusic, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("本地曲库选歌", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CloudDeleteConfirmDialog(
    targets: List<CloudSongItem>,
    deleting: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val totalBytes = remember(targets) { targets.sumOf { it.fileSize.coerceAtLeast(0L) } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (targets.size == 1) "从云盘永久删除？" else "批量删除 ${targets.size} 首云盘歌曲？",
                fontWeight = FontWeight.ExtraBold
            )
        },
        text = {
            val sizeNote = if (totalBytes > 0L) "（将释放约 ${CloudDiskQueryEngine.formatBytes(totalBytes)} 云端空间）" else ""
            Text(
                if (targets.size == 1) {
                    "确认将《${targets.first().title}》从酷狗官方云盘中实时永久移除吗？$sizeNote 删除后不可恢复。"
                } else {
                    "确认将所选的 ${targets.size} 首云盘曲目从酷狗官方云盘永久移除吗？$sizeNote 删除操作将实时同步至云端并刷新云盘容量。"
                }
            )
        },
        confirmButton = {
            TextButton(enabled = !deleting, onClick = onConfirm) {
                Text("永久删除", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(enabled = !deleting, onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
