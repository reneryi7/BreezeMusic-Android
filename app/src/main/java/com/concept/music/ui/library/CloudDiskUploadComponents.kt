package com.concept.music.ui.library

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.concept.music.data.model.CloudDiskQueryEngine
import com.concept.music.data.model.CloudUploadStage
import com.concept.music.data.model.CloudUploadTaskItem
import com.concept.music.data.model.LocalAudioQualityTier
import com.concept.music.data.model.LocalAudioTrack
import com.concept.music.ui.components.BadgeTag
import com.concept.music.ui.components.ConceptMultiSelectCheckboxIcon
import com.concept.music.ui.components.conceptDragRangeSelectHost
import com.concept.music.ui.components.rememberConceptDragRangeSelectState
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.theme.*
import java.util.Locale

/**
 * 云盘本地音频上传实时进度面板（仅在队列非空时自然展开，支持展开/收起明细、单条取消/重试与清空记录）
 */
@Composable
internal fun CloudUploadQueueCard(
    tasks: List<CloudUploadTaskItem>,
    cyanAccent: Color,
    isDark: Boolean,
    onRetryTask: (String) -> Unit,
    onCancelTask: (String) -> Unit,
    onCancelAll: () -> Unit,
    onClearFinished: () -> Unit
) {
    if (tasks.isEmpty()) return

    var expandedDetails by remember { mutableStateOf(true) }
    val activeTasks = remember(tasks) { tasks.filter { it.stage.isActive } }
    val successCount = remember(tasks) { tasks.count { it.stage.isSuccess } }
    val failedCount = remember(tasks) { tasks.count { it.stage == CloudUploadStage.FAILED } }
    val runningTask = remember(activeTasks) {
        activeTasks.firstOrNull { it.stage != CloudUploadStage.QUEUED } ?: activeTasks.firstOrNull()
    }
    val overallProgress = remember(tasks) {
        if (tasks.isEmpty()) 0f
        else tasks.map {
            when {
                it.stage.isSuccess -> 1f
                it.stage.isActive -> it.progress.coerceIn(0f, 1f)
                else -> 0f
            }
        }.average().toFloat().coerceIn(0f, 1f)
    }

    val containerBg = if (isDark) Color(0xFF132234).copy(alpha = 0.92f) else Color(0xFFEDF6FF)
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = containerBg,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(cyanAccent.copy(alpha = if (isDark) 0.20f else 0.15f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (activeTasks.isNotEmpty()) Icons.Rounded.CloudUpload
                            else if (failedCount > 0 && successCount == 0) Icons.Rounded.CloudOff
                            else Icons.Rounded.CloudDone,
                            contentDescription = null,
                            tint = if (failedCount > 0 && activeTasks.isEmpty() && successCount == 0) MaterialTheme.colorScheme.error else cyanAccent,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        val headerTitle = when {
                            activeTasks.isNotEmpty() -> "正在上传至云盘 (${tasks.size - activeTasks.size}/${tasks.size})"
                            failedCount > 0 -> "上传结束 · 成功 $successCount / 失败 $failedCount"
                            else -> "云盘上传完成 · 共 $successCount 首"
                        }
                        Text(
                            text = headerTitle,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val headerSub = if (runningTask != null) {
                            val pct = (runningTask.progress * 100f).toInt().coerceIn(0, 100)
                            val partText = if (runningTask.stage == CloudUploadStage.UPLOADING && runningTask.totalParts > 0) {
                                " (${runningTask.uploadedParts}/${runningTask.totalParts} 片 · $pct%)"
                            } else ""
                            "${runningTask.title} · ${runningTask.stage.label}$partText"
                        } else {
                            "上传结果已自动与酷狗官方云盘同步"
                        }
                        Text(
                            text = headerSub,
                            fontSize = 11.2.sp,
                            color = subText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (activeTasks.isNotEmpty()) {
                        TextButton(
                            onClick = onCancelAll,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text("全部取消", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        TextButton(
                            onClick = onClearFinished,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text("清除", fontSize = 11.5.sp, color = cyanAccent, fontWeight = FontWeight.Bold)
                        }
                    }
                    IconButton(
                        onClick = { expandedDetails = !expandedDetails },
                        modifier = Modifier.size(30.dp)
                    ) {
                        Icon(
                            imageVector = if (expandedDetails) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                            contentDescription = if (expandedDetails) "收起上传明细" else "展开上传明细",
                            tint = subText,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }
            }

            if (activeTasks.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { overallProgress },
                    color = cyanAccent,
                    trackColor = cyanAccent.copy(alpha = 0.16f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape)
                )
            }

            com.concept.music.ui.theme.ConceptSmoothCollapsible(
                expanded = expandedDetails,
                modifier = Modifier.fillMaxWidth()
            ) {
                // 展开明细窗口严格限定为 4 首曲目高度，超过 4 首可在窗口内顺畅上下滑动浏览全部上传记录
                val maxFourRowsViewportHeight = 252.dp
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (tasks.size <= 4) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            tasks.forEach { task ->
                                CloudUploadTaskRow(
                                    task = task,
                                    cyanAccent = cyanAccent,
                                    isDark = isDark,
                                    onRetry = { onRetryTask(task.taskId) },
                                    onCancel = { onCancelTask(task.taskId) }
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(maxFourRowsViewportHeight),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            contentPadding = PaddingValues(vertical = 2.dp)
                        ) {
                            itemsIndexed(
                                items = tasks,
                                key = { idx, task -> "upload_task_${task.taskId}_$idx" }
                            ) { _, task ->
                                CloudUploadTaskRow(
                                    task = task,
                                    cyanAccent = cyanAccent,
                                    isDark = isDark,
                                    onRetry = { onRetryTask(task.taskId) },
                                    onCancel = { onCancelTask(task.taskId) }
                                )
                            }
                        }
                        Text(
                            text = "共 ${tasks.size} 首 · 可在窗口内上下滑动浏览全部上传记录",
                            fontSize = 11.sp,
                            color = subText,
                            modifier = Modifier.padding(start = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CloudUploadTaskRow(
    task: CloudUploadTaskItem,
    cyanAccent: Color,
    isDark: Boolean,
    onRetry: () -> Unit,
    onCancel: () -> Unit
) {
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant
    val statusColor = when {
        task.stage.isSuccess -> ConceptMintAccent
        task.stage == CloudUploadStage.FAILED -> MaterialTheme.colorScheme.error
        task.stage == CloudUploadStage.CANCELLED -> subText
        else -> cyanAccent
    }

    val statusText = when (task.stage) {
        CloudUploadStage.UPLOADING -> {
            val pct = (task.progress * 100f).toInt().coerceIn(0, 100)
            if (task.totalParts > 1) "上传中 $pct% (${task.uploadedParts}/${task.totalParts})" else "上传中 $pct%"
        }
        CloudUploadStage.FAILED -> task.errorMessage?.take(36)?.ifBlank { "上传失败" } ?: "上传失败"
        CloudUploadStage.INSTANT_COMPLETED -> if (task.matchedOfficialTrack) "极速秒传 · 已匹配曲库" else "极速秒传成功"
        CloudUploadStage.COMPLETED -> if (task.matchedOfficialTrack) "上传完成 · 已匹配曲库" else "上传完成"
        else -> task.stage.label
    }
    val coverUri = remember(task.localCoverFilePath) {
        task.localCoverFilePath.trim().takeIf { it.isNotBlank() }?.let { path ->
            if (path.startsWith("file://") || path.startsWith("content://") || path.startsWith("http")) path
            else "file://$path"
        }.orEmpty()
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 54.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = if (isDark) 0.05f else 0.04f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (coverUri.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)),
                    contentAlignment = Alignment.Center
                ) {
                    AsyncImage(
                        model = rememberOptimizedAsyncImageModel(coverUri, sizePx = 96),
                        contentDescription = task.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = task.title,
                        fontSize = 12.8.sp,
                        fontWeight = FontWeight.Bold,
                        color = primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (task.extName.isNotBlank()) {
                        BadgeTag(text = task.extName.uppercase(Locale.ROOT), color = cyanAccent)
                    }
                }
                val sizeLabel = if (task.fileSizeBytes > 0L) " · ${CloudDiskQueryEngine.formatBytes(task.fileSizeBytes)}" else ""
                Text(
                    text = "$statusText$sizeLabel",
                    fontSize = 11.sp,
                    color = statusColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (task.stage.isActive) {
                IconButton(onClick = onCancel, modifier = Modifier.size(28.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "取消上传",
                        tint = subText,
                        modifier = Modifier.size(16.dp)
                    )
                }
            } else if (task.stage == CloudUploadStage.FAILED || task.stage == CloudUploadStage.CANCELLED) {
                IconButton(onClick = onRetry, modifier = Modifier.size(28.dp)) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "重试上传",
                        tint = cyanAccent,
                        modifier = Modifier.size(17.dp)
                    )
                }
            } else if (task.stage.isSuccess) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "已完成",
                    tint = ConceptMintAccent,
                    modifier = Modifier.size(17.dp)
                )
            }
        }

        if (task.stage.isActive && task.stage != CloudUploadStage.QUEUED) {
            LinearProgressIndicator(
                progress = { task.progress.coerceIn(0.02f, 1f) },
                color = cyanAccent,
                trackColor = cyanAccent.copy(alpha = 0.14f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(CircleShape)
            )
        }
    }
}

/**
 * 从「本地音乐」已扫描曲库中多选曲目一键上传至酷狗云盘的沉浸式独立顶层弹窗选择器：
 * 采用独立透明全屏 Dialog 窗口承载，彻底浮于悬浮播放条（MiniPlayerBar）与页面容器之上，确保底部确认上传栏始终清晰可点。
 */
@Composable
internal fun LocalTracksCloudUploadPickerSheet(
    localTracks: List<LocalAudioTrack>,
    onDismiss: () -> Unit,
    onConfirmUpload: (List<LocalAudioTrack>) -> Unit
) {
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.screenWidthDp > configuration.screenHeightDp
    val adaptive = LocalConceptAdaptiveInfo.current
    val isDark = LocalIsDarkTheme.current
    val cyanAccent = conceptCyanAccentColor()
    val goldAccent = conceptGoldAccentColor()
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    var query by remember { mutableStateOf("") }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    val filteredTracks = remember(localTracks, query) {
        val kw = query.trim().lowercase(Locale.ROOT)
        if (kw.isEmpty()) localTracks
        else localTracks.filter {
            it.title.lowercase(Locale.ROOT).contains(kw) ||
                it.artist.lowercase(Locale.ROOT).contains(kw) ||
                it.album.lowercase(Locale.ROOT).contains(kw) ||
                it.format.lowercase(Locale.ROOT).contains(kw)
        }
    }
    val visibleIds = remember(filteredTracks) { filteredTracks.map { it.id }.toSet() }
    val allVisibleSelected = visibleIds.isNotEmpty() && visibleIds.all { it in selectedIds }
    val selectedTracks = remember(localTracks, selectedIds) {
        localTracks.filter { it.id in selectedIds }
    }
    val selectedBytes = remember(selectedTracks) { selectedTracks.sumOf { it.fileSizeBytes.coerceAtLeast(0L) } }

    val useCompactDialog = isLandscape || adaptive.isLargeScreenDevice

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        val dialogWindow = (androidx.compose.ui.platform.LocalView.current.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
        SideEffect {
            dialogWindow?.setDimAmount(0f)
        }

        ConceptAnimatedOverlaySheet(
            onDismiss = onDismiss,
            isLandscape = useCompactDialog,
            zIndex = 92f
        ) {
            Surface(
                shape = if (useCompactDialog) RoundedCornerShape(24.dp) else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = conceptSheetContainerColor(),
                contentColor = primaryText,
                shadowElevation = 24.dp,
                modifier = (if (useCompactDialog) {
                    Modifier
                        .padding(horizontal = 20.dp, vertical = 14.dp)
                        .widthIn(max = 480.dp)
                        .fillMaxWidth()
                        .heightIn(min = 340.dp, max = (configuration.screenHeightDp * 0.84f).dp)
                } else {
                    Modifier
                        .widthIn(max = 520.dp)
                        .fillMaxWidth()
                        .heightIn(min = 380.dp, max = (configuration.screenHeightDp * 0.84f).dp)
                }).clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding()
                ) {
                    // 顶部把手与标题栏
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .sheetVerticalDragGesture()
                            .padding(horizontal = 18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (!useCompactDialog) {
                            Surface(
                                modifier = Modifier
                                    .padding(top = 12.dp, bottom = 10.dp)
                                    .width(40.dp)
                                    .height(4.dp),
                                shape = CircleShape,
                                color = primaryText.copy(alpha = 0.22f)
                            ) {}
                        } else {
                            Spacer(modifier = Modifier.height(14.dp))
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "从本地曲库上传至云盘",
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = primaryText
                                )
                                Text(
                                    text = if (selectedTracks.isNotEmpty()) {
                                        "已选 ${selectedTracks.size} 首 · ${CloudDiskQueryEngine.formatBytes(selectedBytes)}"
                                    } else {
                                        "共 ${localTracks.size} 首本地曲目 · 点击或沿左侧滑动连选"
                                    },
                                    fontSize = 11.5.sp,
                                    color = if (selectedTracks.isNotEmpty()) cyanAccent else subText
                                )
                            }

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (visibleIds.isNotEmpty()) {
                                    TextButton(
                                        onClick = {
                                            selectedIds = if (allVisibleSelected) selectedIds - visibleIds else selectedIds + visibleIds
                                        },
                                        contentPadding = PaddingValues(horizontal = 8.dp)
                                    ) {
                                        Text(
                                            text = if (allVisibleSelected) "取消全选" else "全选",
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = cyanAccent
                                        )
                                    }
                                }
                                IconButton(onClick = requestDismiss, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = subText, modifier = Modifier.size(19.dp))
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            placeholder = { Text("搜索本地歌名、歌手、专辑或格式...", fontSize = 13.sp) },
                            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = cyanAccent, modifier = Modifier.size(19.dp)) },
                            trailingIcon = {
                                if (query.isNotEmpty()) {
                                    IconButton(onClick = { query = "" }) {
                                        Icon(Icons.Rounded.Clear, contentDescription = "清空", modifier = Modifier.size(18.dp))
                                    }
                                }
                            },
                            shape = RoundedCornerShape(16.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = primaryText.copy(alpha = if (isDark) 0.07f else 0.05f),
                                unfocusedContainerColor = primaryText.copy(alpha = if (isDark) 0.07f else 0.05f),
                                focusedBorderColor = Color.Transparent,
                                unfocusedBorderColor = Color.Transparent
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(8.dp))
                    }

                    // 无框沉浸式本地曲目勾选列表（支持沿左侧勾选列滑动连选，权重自适应填满中间区域，不挤出底部确认栏）
                    val pickerListState = rememberLazyListState()
                    val pickerDragSelectState = rememberConceptDragRangeSelectState()
                    val filteredTrackKeys = remember(filteredTracks) { filteredTracks.map { it.id } }
                    LazyColumn(
                        state = pickerListState,
                        userScrollEnabled = !pickerDragSelectState.isDragSelecting,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .fillMaxWidth()
                            .conceptDragRangeSelectHost(
                                state = pickerDragSelectState,
                                listState = pickerListState,
                                enabled = filteredTrackKeys.isNotEmpty(),
                                isMultiSelectMode = true,
                                orderedKeys = filteredTrackKeys,
                                selectedKeys = selectedIds,
                                onSelectionChange = { selectedIds = it },
                                itemInfoToDataIndex = { info ->
                                    if (info.contentType == "upload_pick_row") {
                                        (info.key as? String)?.substringAfterLast('_')?.toIntOrNull() ?: -1
                                    } else -1
                                }
                            ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        if (filteredTracks.isEmpty()) {
                            item(key = "picker_empty") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 40.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = if (localTracks.isEmpty()) "本地音乐曲库暂无已扫描曲目" else "未找到匹配的本地曲目",
                                        color = subText,
                                        fontSize = 13.sp
                                    )
                                }
                            }
                        } else {
                            itemsIndexed(
                                items = filteredTracks,
                                key = { idx, track -> "upload_pick_${track.id}_$idx" },
                                contentType = { _, _ -> "upload_pick_row" }
                            ) { _, track ->
                                val isSelected = track.id in selectedIds
                                val badgeTint = when (track.qualityTier) {
                                    LocalAudioQualityTier.HI_RES -> goldAccent
                                    LocalAudioQualityTier.LOSSLESS -> cyanAccent
                                    LocalAudioQualityTier.LOSSY -> ConceptPrimary
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .drawBehind {
                                            if (isSelected) {
                                                val r = 14.dp.toPx()
                                                drawRoundRect(
                                                    color = cyanAccent.copy(alpha = if (isDark) 0.16f else 0.11f),
                                                    cornerRadius = CornerRadius(r, r)
                                                )
                                            }
                                        }
                                        .softClickable(pressScale = 0.985f) {
                                            selectedIds = if (isSelected) selectedIds - track.id else selectedIds + track.id
                                        }
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    ConceptMultiSelectCheckboxIcon(
                                        selected = isSelected,
                                        accentColor = cyanAccent,
                                        unselectedTint = subText.copy(alpha = 0.55f),
                                        modifier = Modifier.size(21.dp)
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Box(
                                        modifier = Modifier
                                            .size(42.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (track.coverModelUrl.isNotBlank()) {
                                            AsyncImage(
                                                model = rememberOptimizedAsyncImageModel(track.coverModelUrl, sizePx = 128),
                                                contentDescription = track.title,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Rounded.MusicNote,
                                                contentDescription = null,
                                                tint = badgeTint.copy(alpha = 0.78f),
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(11.dp))
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = track.title,
                                            fontSize = 14.sp,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                            color = primaryText,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                        ) {
                                            BadgeTag(
                                                text = if (track.isHiRes) "Hi-Res" else track.format.uppercase(Locale.ROOT),
                                                color = badgeTint
                                            )
                                            val sizeStr = CloudDiskQueryEngine.formatBytes(track.fileSizeBytes)
                                            Text(
                                                text = "${track.artist.ifBlank { "未知歌手" }} · $sizeStr",
                                                fontSize = 11.2.sp,
                                                color = subText,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = primaryText.copy(alpha = 0.08f)
                    )

                    // 独立底部固定确认操作栏（浮于 MiniPlayerBar 之上，始终清晰可点）
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (selectedTracks.isNotEmpty()) {
                            TextButton(
                                onClick = { selectedIds = emptySet() },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Text("清空", fontWeight = FontWeight.SemiBold, color = subText)
                            }
                        } else {
                            TextButton(
                                onClick = requestDismiss,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                            ) {
                                Text("取消", fontWeight = FontWeight.SemiBold, color = subText)
                            }
                        }
                        Button(
                            enabled = selectedTracks.isNotEmpty(),
                            onClick = {
                                val chosen = selectedTracks
                                requestDismiss()
                                onConfirmUpload(chosen)
                            },
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = cyanAccent,
                                contentColor = Color(0xFF061A1F),
                                disabledContainerColor = primaryText.copy(alpha = if (isDark) 0.12f else 0.09f),
                                disabledContentColor = subText.copy(alpha = 0.72f)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(46.dp)
                        ) {
                            Icon(Icons.Rounded.CloudUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (selectedTracks.isNotEmpty()) "确认上传 (${selectedTracks.size} 首)" else "请先勾选要上传的曲目",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }
                }
            }
        }
    }
}
