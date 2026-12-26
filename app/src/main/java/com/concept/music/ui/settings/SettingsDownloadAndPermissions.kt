package com.concept.music.ui.settings

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.data.model.AudioQuality
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionType
import com.concept.music.service.DownloadPathUpdateOutcome
import com.concept.music.service.MusicDownloadManager
import com.concept.music.service.DownloadTaskStatus
import com.concept.music.ui.theme.*
import kotlinx.coroutines.launch

/**
 * 独立「下载」二级页面（仅在权限管理中手动开启「音乐下载与歌词保存」后可见）：
 * 采用清晰、整洁的模块化四卡片分组设计，并将「最近下载记录」独立为二级子页面进入。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DownloadSettingsSectionContent(
    context: Context,
    refreshTick: Int,
    onOpenDownloadHistory: () -> Unit
) {
    val config by MusicDownloadManager.config.collectAsStateWithLifecycle()
    val tasks by MusicDownloadManager.tasks.collectAsStateWithLifecycle()

    var storageGrantStatus by remember {
        mutableStateOf(
            com.concept.music.service.SystemPermissionGrantStatus(
                statusLabel = "检测中",
                isSystemGranted = true
            )
        )
    }
    var allFilesGranted by remember { mutableStateOf(false) }
    LaunchedEffect(context, refreshTick) {
        val (grant, allFiles) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val s = AppPermissionManager.querySystemGrantStatus(context, AppPermissionType.STORAGE_EXPORT)
            val af = runCatching {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && Environment.isExternalStorageManager()
            }.getOrDefault(false)
            s to af
        }
        storageGrantStatus = grant
        allFilesGranted = allFiles
    }

    var showCustomDownloadPathDialog by remember { mutableStateOf(false) }
    var customDownloadPathInput by remember(config.downloadDirectoryPath) {
        mutableStateOf(config.downloadDirectoryPath)
    }

    var showCustomLyricPathDialog by remember { mutableStateOf(false) }
    var customLyricPathInput by remember(config.lyricDirectoryPath) {
        mutableStateOf(config.lyricDirectoryPath)
    }

    val downloadDirPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            val resolvedPath = MusicDownloadManager.resolveTreeUriToFilePath(context, treeUri)
            if (!resolvedPath.isNullOrBlank()) {
                val outcome = MusicDownloadManager.setDownloadDirectoryPathWithOutcome(context, resolvedPath)
                val toastMsg = if (outcome == DownloadPathUpdateOutcome.APPLIED) {
                    "音乐保存路径已更新：$resolvedPath"
                } else {
                    "路径无效或无访问权限，已安全回退默认目录"
                }
                Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "所选目录无法映射为本地路径，请使用手动输入", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val lyricDirPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            val resolvedPath = MusicDownloadManager.resolveTreeUriToFilePath(context, treeUri)
            if (!resolvedPath.isNullOrBlank()) {
                val outcome = MusicDownloadManager.setLyricDirectoryPathWithOutcome(context, resolvedPath)
                val toastMsg = if (outcome == DownloadPathUpdateOutcome.APPLIED) {
                    "歌词保存路径已更新：$resolvedPath"
                } else {
                    "路径无效或无访问权限，已安全回退默认目录"
                }
                Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "所选目录无法映射为本地路径，请使用手动输入", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val completedCount = remember(tasks) {
        tasks.count { it.status == DownloadTaskStatus.COMPLETED || it.status == DownloadTaskStatus.SKIPPED_EXISTING }
    }
    val activeCount = remember(tasks) {
        tasks.count {
            it.status == DownloadTaskStatus.QUEUED ||
                it.status == DownloadTaskStatus.RESOLVING ||
                it.status == DownloadTaskStatus.DOWNLOADING ||
                it.status == DownloadTaskStatus.EMBEDDING
        }
    }

    val isEnDl = com.concept.music.util.LocalIsEnglishUi.current
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        // 卡片 1：存储权限授权（直跳系统权限页）与「最近下载记录」二级菜单入口
        SettingsSectionCard(
            title = if (isEnDl) "Storage & History" else "存储授权与下载记录",
            icon = Icons.Rounded.Download
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (allFilesGranted || storageGrantStatus.isSystemGranted) {
                                    ConceptMintAccent.copy(alpha = 0.14f)
                                } else {
                                    ConceptAmberAccent.copy(alpha = 0.14f)
                                }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (allFilesGranted || storageGrantStatus.isSystemGranted) {
                                Icons.Rounded.VerifiedUser
                            } else {
                                Icons.Rounded.FolderOff
                            },
                            contentDescription = null,
                            tint = if (allFilesGranted || storageGrantStatus.isSystemGranted) ConceptMintAccent else ConceptAmberAccent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column {
                        Text(
                            text = if (isEnDl) "Storage Permission" else "手机存储读写权限",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = storageGrantStatus.statusLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (allFilesGranted) ConceptMintAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 11.8.sp
                        )
                    }
                }

                ConceptTonalActionButton(
                    text = if (isEnDl) "Open Settings" else "存储权限设置",
                    icon = Icons.AutoMirrored.Rounded.OpenInNew,
                    accentColor = ConceptPrimary,
                    onClick = {
                        AppPermissionManager.openSystemPermissionSetting(context, AppPermissionType.STORAGE_EXPORT)
                    }
                )
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
            )

            // 二级菜单入口：最近下载记录
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f),
                modifier = Modifier
                    .fillMaxWidth()
                    .softCardClickable(shape = RoundedCornerShape(16.dp), onClick = onOpenDownloadHistory)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(ConceptPrimary.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.History,
                                contentDescription = null,
                                tint = ConceptPrimary,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "最近下载记录",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = when {
                                    activeCount > 0 -> "正在下载 $activeCount 首 · 已完成 $completedCount 首"
                                    tasks.isNotEmpty() -> "共 ${tasks.size} 条记录 · 已完成 $completedCount 首"
                                    else -> "查看下载队列、内嵌状态与本地文件位置"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.8.sp
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = "进入最近下载记录",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // 卡片 2：默认下载音质档位（整洁的 2x2 对称网格卡片）
        SettingsSectionCard(
            title = "默认下载音质",
            icon = Icons.Rounded.HighQuality
        ) {
            Text(
                text = "优先按所选音质下载，若该歌曲暂无此音质会自动选择最接近的可用音质",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.8.sp,
                lineHeight = 17.sp
            )
            Spacer(modifier = Modifier.height(10.dp))

            val qualityRows = listOf(
                listOf(
                    Triple(AudioQuality.HI_RES, "Hi-Res 高解析", "高解析无损 (FLAC)"),
                    Triple(AudioQuality.LOSSLESS, "SQ 无损音质", "CD 级无损 (FLAC)")
                ),
                listOf(
                    Triple(AudioQuality.HIGH, "HQ 高品 320K", "高品音质 (MP3)"),
                    Triple(AudioQuality.STANDARD, "标准 128K", "流畅标准 (MP3)")
                )
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                qualityRows.forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowItems.forEach { (qOption, qTitle, qSpec) ->
                            val isSelected = config.defaultDownloadQuality == qOption
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (isSelected) {
                                    ConceptMintAccent.copy(alpha = 0.16f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f)
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .softCardClickable(shape = RoundedCornerShape(14.dp)) {
                                        MusicDownloadManager.setDefaultDownloadQuality(qOption)
                                        Toast.makeText(context, "默认下载音质已设为 ${qOption.label}", Toast.LENGTH_SHORT).show()
                                    }
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = qTitle,
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                            color = if (isSelected) ConceptMintAccent else MaterialTheme.colorScheme.onSurface,
                                            fontSize = 13.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (isSelected) {
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Icon(
                                                imageVector = Icons.Rounded.CheckCircle,
                                                contentDescription = null,
                                                tint = ConceptMintAccent,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                    Text(
                                        text = qSpec,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 卡片 3：自定义保存路径设置（音乐下载路径 + 独立 .lrc 歌词保存路径）
        SettingsSectionCard(
            title = "保存路径设置",
            icon = Icons.Rounded.Folder
        ) {
            // 1. 音乐下载保存路径
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "音乐保存路径",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .align(Alignment.CenterVertically)
                        .padding(end = 8.dp)
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.align(Alignment.CenterVertically)
                ) {
                    TextButton(
                        onClick = { runCatching { downloadDirPickerLauncher.launch(null) } },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.heightIn(min = 32.dp)
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("选择文件夹", fontSize = 11.5.sp, maxLines = 1, softWrap = false)
                    }
                    TextButton(
                        onClick = {
                            customDownloadPathInput = config.downloadDirectoryPath
                            showCustomDownloadPathDialog = true
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.heightIn(min = 32.dp)
                    ) {
                        Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("手动输入", fontSize = 11.5.sp, maxLines = 1, softWrap = false)
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Folder,
                        contentDescription = null,
                        tint = ConceptAmberAccent,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = config.downloadDirectoryPath,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 11.8.sp,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
            )

            // 2. 独立 .lrc 歌词保存路径
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "歌词保存路径 (.lrc)",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .align(Alignment.CenterVertically)
                        .padding(end = 8.dp)
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.align(Alignment.CenterVertically)
                ) {
                    TextButton(
                        onClick = { runCatching { lyricDirPickerLauncher.launch(null) } },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.heightIn(min = 32.dp)
                    ) {
                        Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("选择文件夹", fontSize = 11.5.sp, maxLines = 1, softWrap = false)
                    }
                    TextButton(
                        onClick = {
                            customLyricPathInput = config.lyricDirectoryPath
                            showCustomLyricPathDialog = true
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        modifier = Modifier.heightIn(min = 32.dp)
                    ) {
                        Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(14.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("手动输入", fontSize = 11.5.sp, maxLines = 1, softWrap = false)
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Lyrics,
                        contentDescription = null,
                        tint = ConceptCyanAccent,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = config.lyricDirectoryPath,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 11.8.sp,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TextButton(
                    onClick = {
                        val outcome = MusicDownloadManager.setLyricDirectoryPathWithOutcome(context, config.downloadDirectoryPath)
                        val toastMsg = if (outcome == DownloadPathUpdateOutcome.APPLIED) {
                            "已将歌词路径设为与音乐目录相同"
                        } else {
                            "路径无效或无访问权限，已安全回退默认目录"
                        }
                        Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier.heightIn(min = 32.dp)
                ) {
                    Text(
                        text = "歌词与音乐同目录",
                        fontSize = 11.5.sp,
                        color = ConceptCyanAccent,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                TextButton(
                    onClick = {
                        MusicDownloadManager.resetDirectoriesToDefault()
                        Toast.makeText(context, "已恢复默认下载与歌词目录", Toast.LENGTH_SHORT).show()
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier.heightIn(min = 32.dp)
                ) {
                    Text(
                        text = "恢复默认路径",
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        // 卡片 4：音频标签内嵌与歌词导出选项
        SettingsSectionCard(
            title = "封面与歌词写入选项",
            icon = Icons.Rounded.Lyrics
        ) {
            SettingToggleRow(
                title = "写入高清封面与歌曲信息",
                subtitle = "自动写入高清专辑封面、歌名、歌手、专辑和发行年份",
                checked = config.embedHdCover,
                onCheckedChange = { MusicDownloadManager.setEmbedHdCover(it) },
                thumbColor = ConceptPrimary
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 10.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
            )

            SettingToggleRow(
                title = "将歌词写入音频文件",
                subtitle = "自动把同步歌词写入音频文件内，其他本地播放器也能直接读取显示",
                checked = config.embedLyrics,
                onCheckedChange = { MusicDownloadManager.setEmbedLyrics(it) },
                thumbColor = ConceptCyanAccent
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 10.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
            )

            SettingToggleRow(
                title = "独立保存 .lrc 歌词文件",
                subtitle = "下载歌曲时同步在「歌词保存路径」下生成同名 .lrc 文件",
                checked = config.saveStandaloneLrcFile,
                onCheckedChange = { MusicDownloadManager.setSaveStandaloneLrcFile(it) },
                thumbColor = ConceptMintAccent
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 10.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
            )

            SettingToggleRow(
                title = "歌词包含双语翻译",
                subtitle = "外语歌曲有中文翻译时，保存歌词时一并写入双语内容",
                checked = config.includeTranslationInLyric,
                onCheckedChange = { MusicDownloadManager.setIncludeTranslationInLyric(it) },
                thumbColor = ConceptVioletAccent
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 10.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)
            )

            SettingToggleRow(
                title = "跳过已存在的同名歌曲",
                subtitle = "目标路径下已存在同名音频文件时自动跳过，避免重复下载",
                checked = config.skipExistingFiles,
                onCheckedChange = { MusicDownloadManager.setSkipExistingFiles(it) },
                thumbColor = ConceptAmberAccent
            )
        }
    }

    if (showCustomDownloadPathDialog) {
        AlertDialog(
            onDismissRequest = { showCustomDownloadPathDialog = false },
            title = { Text("自定义音乐保存路径", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "请输入手机存储内的目录路径（不存在将自动创建）：",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = customDownloadPathInput,
                        onValueChange = { customDownloadPathInput = it },
                        singleLine = true,
                        label = { Text("音乐保存目录路径") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            "/storage/emulated/0/Music/BreezeMusic",
                            "/storage/emulated/0/Download/BreezeMusic",
                            "/storage/emulated/0/Music"
                        ).forEach { preset ->
                            ConceptBorderlessChoicePill(
                                selected = customDownloadPathInput == preset,
                                label = preset.removePrefix("/storage/emulated/0/"),
                                accentColor = ConceptCyanAccent,
                                onClick = { customDownloadPathInput = preset }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = customDownloadPathInput.trim()
                        if (trimmed.isNotEmpty()) {
                            val outcome = MusicDownloadManager.setDownloadDirectoryPathWithOutcome(context, trimmed)
                            val toastMsg = if (outcome == DownloadPathUpdateOutcome.APPLIED) {
                                "音乐保存路径已更新"
                            } else {
                                "路径无效或无访问权限，已安全回退默认目录"
                            }
                            Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
                        }
                        showCustomDownloadPathDialog = false
                    }
                ) {
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCustomDownloadPathDialog = false }) {
                    Text("取消")
                }
            }
        )
    }

    if (showCustomLyricPathDialog) {
        AlertDialog(
            onDismissRequest = { showCustomLyricPathDialog = false },
            title = { Text("自定义歌词保存路径 (.lrc)", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "请输入独立 .lrc 歌词文件的保存目录路径：",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = customLyricPathInput,
                        onValueChange = { customLyricPathInput = it },
                        singleLine = true,
                        label = { Text("歌词保存目录路径") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf(
                            "/storage/emulated/0/Music/BreezeMusic/Lyrics",
                            "/storage/emulated/0/Download/BreezeMusic/Lyrics",
                            config.downloadDirectoryPath
                        ).distinct().forEach { preset ->
                            ConceptBorderlessChoicePill(
                                selected = customLyricPathInput == preset,
                                label = preset.removePrefix("/storage/emulated/0/"),
                                accentColor = ConceptCyanAccent,
                                onClick = { customLyricPathInput = preset }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = customLyricPathInput.trim()
                        if (trimmed.isNotEmpty()) {
                            val outcome = MusicDownloadManager.setLyricDirectoryPathWithOutcome(context, trimmed)
                            val toastMsg = if (outcome == DownloadPathUpdateOutcome.APPLIED) {
                                "歌词保存路径已更新"
                            } else {
                                "路径无效或无访问权限，已安全回退默认目录"
                            }
                            Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
                        }
                        showCustomLyricPathDialog = false
                    }
                ) {
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCustomLyricPathDialog = false }) {
                    Text("取消")
                }
            }
        )
    }
}

/**
 * 独立全屏「下载队列」页面（供「我的」页顶栏动态下载快捷图标一键直达）：
 * 直接复用 `DownloadHistorySubPageContent()`，支持手机与平板居中自适应排版，进入及退出时自动清除已完成小红点宽限状态。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloadQueueScreen(
    onBack: () -> Unit
) {
    val adaptive = LocalConceptAdaptiveInfo.current
    val horizontalPad = if (adaptive.isLargeScreenDevice) adaptive.horizontalContentPadding else 16.dp

    LaunchedEffect(Unit) {
        MusicDownloadManager.markDownloadQueueViewed()
    }
    DisposableEffect(Unit) {
        onDispose {
            MusicDownloadManager.markDownloadQueueViewed()
        }
    }

    ConceptStageBackground(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = "下载队列",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 18.sp
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "返回"
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
                )
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentAlignment = Alignment.TopCenter
            ) {
                LazyColumn(
                    modifier = Modifier
                        .widthIn(max = 840.dp)
                        .fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = horizontalPad,
                        end = horizontalPad,
                        top = 6.dp,
                        bottom = 132.dp
                    )
                ) {
                    item(key = "download_queue_body") {
                        DownloadHistorySubPageContent()
                    }
                }
            }
        }
    }
}

/**
 * 「最近下载记录」独立二级子页面：
 * 展示全部下载任务状态、进度、已内嵌标签详情与保存文件路径，支持一键清理已完成记录。
 */
@Composable
internal fun DownloadHistorySubPageContent() {
    val tasks by MusicDownloadManager.tasks.collectAsStateWithLifecycle()
    val completedCount = remember(tasks) {
        tasks.count { it.status == DownloadTaskStatus.COMPLETED || it.status == DownloadTaskStatus.SKIPPED_EXISTING }
    }
    val activeCount = remember(tasks) {
        tasks.count {
            it.status == DownloadTaskStatus.QUEUED ||
                it.status == DownloadTaskStatus.RESOLVING ||
                it.status == DownloadTaskStatus.DOWNLOADING ||
                it.status == DownloadTaskStatus.EMBEDDING
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SettingsSectionCard(
            title = "下载队列概览",
            icon = Icons.Rounded.History
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "共 ${tasks.size} 条下载记录",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold)
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "已完成 $completedCount 首 · 进行中 $activeCount 首",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp
                    )
                }
                if (tasks.isNotEmpty()) {
                    ConceptTonalActionButton(
                        text = "清理已完成",
                        icon = Icons.Rounded.CleaningServices,
                        accentColor = ConceptPrimary,
                        onClick = { MusicDownloadManager.clearCompletedTasks() }
                    )
                }
            }
        }

        if (tasks.isEmpty()) {
            SettingsSectionCard(
                title = "暂无记录",
                icon = Icons.Rounded.DownloadDone
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.LibraryMusic,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.size(38.dp)
                    )
                    Text(
                        text = "暂无最近下载记录",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "在歌曲更多菜单或播放页点击「下载歌曲」即可将音频与歌词保存至本地",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        fontSize = 11.5.sp
                    )
                }
            }
        } else {
            tasks.forEach { task ->
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = conceptFloatingCardColor(),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                Text(
                                    text = task.song.title,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = task.song.artist,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    fontSize = 11.8.sp
                                )
                            }
                            val statusColor = when (task.status) {
                                DownloadTaskStatus.COMPLETED, DownloadTaskStatus.SKIPPED_EXISTING -> ConceptMintAccent
                                DownloadTaskStatus.FAILED -> ConceptRoseAccent
                                else -> ConceptPrimary
                            }
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = statusColor.copy(alpha = 0.14f)
                            ) {
                                Text(
                                    text = "${task.actualQuality.shortBadge} · ${task.status.label}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = statusColor,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }

                        if (task.status == DownloadTaskStatus.DOWNLOADING ||
                            task.status == DownloadTaskStatus.EMBEDDING ||
                            task.status == DownloadTaskStatus.RESOLVING
                        ) {
                            LinearProgressIndicator(
                                progress = { task.progress.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(CircleShape),
                                color = ConceptPrimary
                            )
                        }

                        if (task.status == DownloadTaskStatus.COMPLETED || task.status == DownloadTaskStatus.SKIPPED_EXISTING) {
                            val tagsSummary = buildList {
                                if (task.embeddedMetadata) add("歌曲信息已内嵌")
                                if (task.embeddedCover) add("高清封面已内嵌")
                                if (task.embeddedLyric) add("歌词已内嵌")
                                if (task.savedLrcPath.isNotBlank()) add("独立 .lrc 已保存")
                            }.joinToString(" · ").ifBlank { "文件已保存" }
                            Text(
                                text = tagsSummary,
                                style = MaterialTheme.typography.labelSmall,
                                color = ConceptMintAccent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (task.savedAudioPath.isNotBlank()) {
                                Text(
                                    text = task.savedAudioPath,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 10.5.sp,
                                    lineHeight = 14.sp
                                )
                            }
                        } else if (task.status == DownloadTaskStatus.FAILED && !task.errorMessage.isNullOrBlank()) {
                            Text(
                                text = task.errorMessage,
                                style = MaterialTheme.typography.labelSmall,
                                color = ConceptRoseAccent,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
        }
    }
}
