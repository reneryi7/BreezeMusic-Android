package com.concept.music.ui.components

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.Song
import com.concept.music.data.vip.VipManager
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.MusicDownloadManager
import com.concept.music.ui.theme.*

/**
 * 单曲多音质下载选择弹窗（参考 lisalee23042605/kgmusicbot & MakcRe/KuGouMusicApi）：
 * 1. 自动异步查询 `/v2/get_res_privilege/lite` 补全该歌曲所有真实可用音质档位（Hi-Res / SQ 无损 FLAC / 高品 320K / 标准 128K）；
 * 2. 展示当前「下载保存路径」、「歌词保存路径」及无边框色阶胶囊「高清封面内嵌 / 歌词内嵌 / 独立 .lrc 保存」开关；
 * 3. 采用 `ConceptAnimatedOverlaySheet(isLandscape = true)` 弹性绽放弹出动效。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SongDownloadDialog(
    song: Song,
    onDismiss: () -> Unit,
    onDismissStart: () -> Unit = {},
    onOpenDownloadSettings: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val downloadConfig by MusicDownloadManager.config.collectAsState()
    val isCloudOriginal = song.isCloudSong
    var enrichedSong by remember(song.id, song.hash) { mutableStateOf(song) }
    var resolvingQualities by remember(song.id, song.hash) { mutableStateOf(!isCloudOriginal) }

    LaunchedEffect(song.id, song.hash, isCloudOriginal) {
        if (isCloudOriginal) {
            resolvingQualities = false
            return@LaunchedEffect
        }
        resolvingQualities = true
        val fetched = runCatching {
            VipManager.music.enrichSongsPrivilegeLite(listOf(song)).firstOrNull()
        }.getOrNull()
        if (fetched != null) {
            enrichedSong = fetched
        }
        resolvingQualities = false
    }

    val availableQualities = remember(enrichedSong) {
        val list = enrichedSong.effectiveQualities
        if (list.isEmpty()) listOf(AudioQuality.STANDARD, AudioQuality.HIGH, AudioQuality.LOSSLESS, AudioQuality.HI_RES)
        else list.sortedByDescending { it.ordinal }
    }

    var userHasPickedQuality by remember(song.id, song.hash) { mutableStateOf(false) }
    var isSubmitting by remember(song.id, song.hash) { mutableStateOf(false) }
    var selectedQuality by remember(song.id, song.hash, downloadConfig.defaultDownloadQuality, isCloudOriginal) {
        val pref = if (isCloudOriginal) {
            enrichedSong.actualPlayQuality ?: enrichedSong.highestQuality
        } else {
            downloadConfig.defaultDownloadQuality
        }
        mutableStateOf(
            if (pref in availableQualities) pref else availableQualities.firstOrNull() ?: AudioQuality.HIGH
        )
    }
    LaunchedEffect(availableQualities, isCloudOriginal, downloadConfig.defaultDownloadQuality) {
        if (!userHasPickedQuality) {
            val pref = if (isCloudOriginal) {
                enrichedSong.actualPlayQuality ?: enrichedSong.highestQuality
            } else {
                downloadConfig.defaultDownloadQuality
            }
            val resolved = if (pref in availableQualities) pref else availableQualities.firstOrNull() ?: AudioQuality.HIGH
            selectedQuality = resolved
        }
    }

    var pendingQualityAfterPerm by remember { mutableStateOf<AudioQuality?>(null) }
    val storagePermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { resultMap ->
        val allGranted = resultMap.values.all { it }
        val targetQ = pendingQualityAfterPerm ?: selectedQuality
        pendingQualityAfterPerm = null
        if (allGranted || AppPermissionManager.hasMusicDownloadStoragePermission(context)) {
            MusicDownloadManager.enqueueDownload(context, enrichedSong, targetQ)
            onDismiss()
        } else {
            Toast.makeText(
                context,
                "未授予存储权限，将尝试通过系统 MediaStore 保存至公共音乐目录",
                Toast.LENGTH_SHORT
            ).show()
            MusicDownloadManager.enqueueDownload(context, enrichedSong, targetQ)
            onDismiss()
        }
    }

    val configuration = LocalConfiguration.current
    val maxDialogHeight = (configuration.screenHeightDp.dp * 0.88f).coerceAtLeast(240.dp)
    val baseSheetBg = conceptSheetContainerColor()
    val textPrimary = MaterialTheme.colorScheme.onSurface
    val textSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val panelShape = RoundedCornerShape(26.dp)

    ConceptAnimatedOverlaySheet(
        onDismiss = onDismiss,
        onDismissStart = onDismissStart,
        isLandscape = true,
        scrimAlpha = 0.56f,
        zIndex = 92f
    ) {
        Surface(
            shape = panelShape,
            color = baseSheetBg.copy(alpha = 0.98f),
            contentColor = textPrimary,
            shadowElevation = 24.dp,
            modifier = Modifier
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .widthIn(max = 430.dp)
                .fillMaxWidth()
                .heightIn(max = maxDialogHeight)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 标题栏
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(ConceptPrimary.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = null,
                                tint = ConceptPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "下载歌曲到本地",
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 16.5.sp,
                                color = textPrimary
                            )
                            Text(
                                text = "${enrichedSong.artist} - ${enrichedSong.title}",
                                fontSize = 12.sp,
                                color = textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    IconButton(onClick = requestDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = textSecondary, modifier = Modifier.size(18.dp))
                    }
                }

                // 音质档位选择区（云盘歌曲采用原文件直下展示卡，在线歌曲展示多档位单选）
                if (isCloudOriginal) {
                    val cloudFormatLabel = enrichedSong.cloudExtName.trim().uppercase(java.util.Locale.ROOT)
                        .ifBlank {
                            when (selectedQuality) {
                                AudioQuality.HI_RES, AudioQuality.LOSSLESS -> "FLAC"
                                else -> "MP3"
                            }
                        }
                    val cloudSizeLabel = if (enrichedSong.fileSizeByte > 0L) {
                        com.concept.music.data.model.CloudDiskQueryEngine.formatBytes(enrichedSong.fileSizeByte)
                    } else ""
                    val cloudSpecText = buildList {
                        add(cloudFormatLabel)
                        if (enrichedSong.bitrateKbps >= 32) add("${enrichedSong.bitrateKbps}kbps")
                        if (cloudSizeLabel.isNotBlank()) add(cloudSizeLabel)
                    }.joinToString(" · ")
                    val cyanAccent = conceptCyanAccentColor()
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = cyanAccent.copy(alpha = 0.12f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(cyanAccent.copy(alpha = 0.18f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CloudDownload,
                                    contentDescription = null,
                                    tint = cyanAccent,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "云盘原文件直下",
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = textPrimary
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(5.dp),
                                        color = cyanAccent.copy(alpha = 0.20f)
                                    ) {
                                        Text(
                                            text = selectedQuality.shortBadge,
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = cyanAccent,
                                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = if (cloudSpecText.isNotBlank()) "$cloudSpecText · 保持上传原始音质（直链受限时自动无损补位）"
                                    else "直接下载云盘原文件，保持上传原始音质",
                                    fontSize = 11.2.sp,
                                    color = textSecondary,
                                    lineHeight = 15.5.sp
                                )
                            }
                        }
                    }
                } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "选择下载音质（无该档位时自动平滑降级）",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = textSecondary
                        )
                        if (resolvingQualities) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(13.dp),
                                strokeWidth = 1.8.dp,
                                color = ConceptPrimary
                            )
                        }
                    }

                    listOf(
                        AudioQuality.HI_RES,
                        AudioQuality.LOSSLESS,
                        AudioQuality.HIGH,
                        AudioQuality.STANDARD
                    ).forEach { quality ->
                        val isAvailable = quality in availableQualities
                        val isSelected = selectedQuality == quality
                        val dlGoldAccent = com.concept.music.ui.theme.conceptGoldAccentColor()
                        val (titleText, descText, badgeColor) = when (quality) {
                            AudioQuality.HI_RES -> Triple(
                                "Hi-Res 高解析度无损",
                                if (enrichedSong.hashHiRes.isNotBlank()) "24bit / 96kHz FLAC · 概念版母带音质" else "优先请求 Hi-Res，若无则自动降级 SQ 无损",
                                dlGoldAccent
                            )
                            AudioQuality.LOSSLESS -> Triple(
                                "SQ 无损音质 (FLAC)",
                                if (enrichedSong.hashFlac.isNotBlank() || enrichedSong.isLossless) "16bit / 44.1kHz FLAC · CD 级无损" else "优先请求 FLAC 无损，若无则降级 320K",
                                ConceptPrimary
                            )
                            AudioQuality.HIGH -> Triple(
                                "HQ 高品音质 (320K)",
                                "320kbps MP3 · 高清压缩音质",
                                ConceptMintAccent
                            )
                            AudioQuality.STANDARD -> Triple(
                                "标准音质 (128K)",
                                "128kbps MP3/OGG · 省空间流畅音质",
                                textSecondary
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSelected) ConceptPrimary.copy(alpha = 0.14f) else textPrimary.copy(alpha = 0.045f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .softCardClickable(shape = RoundedCornerShape(14.dp)) {
                                    userHasPickedQuality = true
                                    selectedQuality = quality
                                }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 56.dp)
                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = {
                                        userHasPickedQuality = true
                                        selectedQuality = quality
                                    },
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = titleText,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isSelected) ConceptPrimary else textPrimary
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        if (isAvailable) {
                                            Surface(
                                                shape = RoundedCornerShape(5.dp),
                                                color = badgeColor.copy(alpha = 0.16f)
                                            ) {
                                                Text(
                                                    text = quality.label,
                                                    fontSize = 9.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = badgeColor,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp)
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = descText,
                                        fontSize = 11.sp,
                                        color = textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.heightIn(min = 16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
                }

                // 元数据、高清封面内嵌与歌词保存快捷开关（全面采用无边框色阶胶囊）
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = textPrimary.copy(alpha = 0.045f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "元数据与歌词内嵌选项",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = ConceptPrimary
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            DownloadOptionTonalPill(
                                selected = downloadConfig.embedHdCover,
                                label = "内嵌高清封面",
                                icon = Icons.Rounded.Image,
                                onClick = { MusicDownloadManager.setEmbedHdCover(!downloadConfig.embedHdCover) }
                            )
                            DownloadOptionTonalPill(
                                selected = downloadConfig.embedLyrics,
                                label = "内嵌歌词",
                                icon = Icons.Rounded.Lyrics,
                                onClick = { MusicDownloadManager.setEmbedLyrics(!downloadConfig.embedLyrics) }
                            )
                            DownloadOptionTonalPill(
                                selected = downloadConfig.saveStandaloneLrcFile,
                                label = "独立保存 .lrc",
                                icon = Icons.Rounded.Description,
                                onClick = { MusicDownloadManager.setSaveStandaloneLrcFile(!downloadConfig.saveStandaloneLrcFile) }
                            )
                        }
                        Text(
                            text = "音频保存至：${downloadConfig.downloadDirectoryPath}" +
                                if (downloadConfig.saveStandaloneLrcFile) "\n歌词保存至：${downloadConfig.lyricDirectoryPath}" else "",
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            color = textSecondary,
                            lineHeight = 14.5.sp
                        )
                    }
                }

                // 底部操作按钮
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (onOpenDownloadSettings != null) {
                        TextButton(
                            onClick = {
                                requestDismiss()
                                onOpenDownloadSettings()
                            }
                        ) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("路径设置", fontSize = 12.5.sp)
                        }
                    } else {
                        Spacer(modifier = Modifier.width(4.dp))
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = requestDismiss) {
                            Text("取消")
                        }
                        Button(
                            enabled = !isSubmitting,
                            onClick = {
                                if (isSubmitting) return@Button
                                isSubmitting = true
                                var requestedPermission = false
                                MusicDownloadManager.enqueueDownload(
                                    context = context,
                                    song = enrichedSong,
                                    quality = selectedQuality,
                                    onPermissionRequired = { perms ->
                                        requestedPermission = true
                                        pendingQualityAfterPerm = selectedQuality
                                        runCatching { storagePermLauncher.launch(perms) }
                                            .onFailure { isSubmitting = false }
                                    }
                                )
                                // Android 9 及以下首次需要动态申请存储权限时暂不关闭弹窗，等待 storagePermLauncher 回调入队后再关闭
                                if (!requestedPermission) {
                                    requestDismiss()
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ConceptPrimary,
                                contentColor = Color.White
                            )
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("立即下载", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}

/**
 * 批量多选下载轻量确认弹窗（仅在「设置 -> 权限管理」手动开启音乐下载权限后触发）：
 * - 支持一键选定本次批量下载的目标音质（无该档位时单曲自动平滑降级）；
 * - 快捷切换高清封面内嵌、歌词内嵌、独立 .lrc 与跳过本地已有，确认后通过有界并发队列静默排队下载。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BatchSongDownloadDialog(
    songs: List<Song>,
    sourceTitle: String = "",
    onDismiss: () -> Unit,
    onDismissStart: () -> Unit = {},
    onOpenDownloadSettings: (() -> Unit)? = null,
    onEnqueued: (Int) -> Unit = {}
) {
    val context = LocalContext.current
    val downloadConfig by MusicDownloadManager.config.collectAsState()
    val allCloudSongs = remember(songs) { songs.isNotEmpty() && songs.all { it.isCloudSong } }
    val totalCloudBytes = remember(songs) { songs.sumOf { it.fileSizeByte.coerceAtLeast(0L) } }
    var selectedQuality by remember(downloadConfig.defaultDownloadQuality) {
        mutableStateOf(downloadConfig.defaultDownloadQuality)
    }

    var isSubmitting by remember { mutableStateOf(false) }
    var pendingQualityAfterPerm by remember { mutableStateOf<AudioQuality?>(null) }
    val storagePermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { resultMap ->
        val allGranted = resultMap.values.all { it }
        val targetQ = pendingQualityAfterPerm ?: selectedQuality
        pendingQualityAfterPerm = null
        if (!allGranted && !AppPermissionManager.hasMusicDownloadStoragePermission(context)) {
            Toast.makeText(
                context,
                "未授予存储权限，将尝试通过系统 MediaStore 保存至公共音乐目录",
                Toast.LENGTH_SHORT
            ).show()
        }
        val count = MusicDownloadManager.enqueueBatchDownload(context, songs, targetQ)
        onEnqueued(count)
        onDismiss()
    }

    val configuration = LocalConfiguration.current
    val maxDialogHeight = (configuration.screenHeightDp.dp * 0.88f).coerceAtLeast(240.dp)
    val baseSheetBg = conceptSheetContainerColor()
    val textPrimary = MaterialTheme.colorScheme.onSurface
    val textSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val panelShape = RoundedCornerShape(26.dp)

    ConceptAnimatedOverlaySheet(
        onDismiss = onDismiss,
        onDismissStart = onDismissStart,
        isLandscape = true,
        scrimAlpha = 0.56f,
        zIndex = 92f
    ) {
        Surface(
            shape = panelShape,
            color = baseSheetBg.copy(alpha = 0.98f),
            contentColor = textPrimary,
            shadowElevation = 24.dp,
            modifier = Modifier
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .widthIn(max = 430.dp)
                .fillMaxWidth()
                .heightIn(max = maxDialogHeight)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(ConceptMintAccent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = null,
                                tint = ConceptMintAccent,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "批量下载 ${songs.size} 首歌曲",
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 16.5.sp,
                                color = textPrimary
                            )
                            Text(
                                text = if (sourceTitle.isNotBlank()) "来自「$sourceTitle」· 后台限流排队下载" else "后台双通道排队，无目标音质时自动平滑降级",
                                fontSize = 12.sp,
                                color = textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    IconButton(onClick = requestDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = textSecondary, modifier = Modifier.size(18.dp))
                    }
                }

                if (allCloudSongs) {
                    val cyanAccent = conceptCyanAccentColor()
                    val sizeSummary = if (totalCloudBytes > 0L) {
                        " · 约 ${com.concept.music.data.model.CloudDiskQueryEngine.formatBytes(totalCloudBytes)}"
                    } else ""
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = cyanAccent.copy(alpha = 0.12f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(cyanAccent.copy(alpha = 0.18f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CloudDownload,
                                    contentDescription = null,
                                    tint = cyanAccent,
                                    modifier = Modifier.size(21.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "云盘原文件批量直下 (${songs.size} 首$sizeSummary)",
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = textPrimary
                                )
                                Text(
                                    text = "后台双通道按原文件音质顺序下载，遇限流曲目自动无损补位并保留原有内嵌封面",
                                    fontSize = 11.2.sp,
                                    color = textSecondary,
                                    lineHeight = 15.5.sp
                                )
                            }
                        }
                    }
                } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "优先下载音质（单曲缺失时自动平滑降级）",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = textSecondary
                    )

                    listOf(
                        AudioQuality.HI_RES,
                        AudioQuality.LOSSLESS,
                        AudioQuality.HIGH,
                        AudioQuality.STANDARD
                    ).forEach { quality ->
                        val isSelected = selectedQuality == quality
                        val (titleText, descText, badgeColor) = when (quality) {
                            AudioQuality.HI_RES -> Triple("Hi-Res 高解析度无损", "优先 24bit 母带 FLAC，自动回退 SQ/320K", VipGold)
                            AudioQuality.LOSSLESS -> Triple("SQ 无损音质 (FLAC)", "优先 16bit CD 级 FLAC，自动回退 320K", ConceptPrimary)
                            AudioQuality.HIGH -> Triple("HQ 高品音质 (320K)", "320kbps MP3 · 体积与听感均衡", ConceptMintAccent)
                            AudioQuality.STANDARD -> Triple("标准音质 (128K)", "128kbps MP3/OGG · 省空间极速下载", textSecondary)
                        }
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSelected) ConceptPrimary.copy(alpha = 0.14f) else textPrimary.copy(alpha = 0.045f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .softCardClickable(shape = RoundedCornerShape(14.dp)) {
                                    selectedQuality = quality
                                }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = { selectedQuality = quality },
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = titleText,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isSelected) ConceptPrimary else textPrimary
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Surface(
                                            shape = RoundedCornerShape(5.dp),
                                            color = badgeColor.copy(alpha = 0.16f)
                                        ) {
                                            Text(
                                                text = quality.shortBadge,
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = badgeColor,
                                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp)
                                            )
                                        }
                                    }
                                    Text(text = descText, fontSize = 11.sp, color = textSecondary)
                                }
                            }
                        }
                    }
                }
                }

                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = textPrimary.copy(alpha = 0.045f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "元数据、歌词与去重选项",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = ConceptPrimary
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            DownloadOptionTonalPill(
                                selected = downloadConfig.embedHdCover,
                                label = "内嵌高清封面",
                                icon = Icons.Rounded.Image,
                                onClick = { MusicDownloadManager.setEmbedHdCover(!downloadConfig.embedHdCover) }
                            )
                            DownloadOptionTonalPill(
                                selected = downloadConfig.embedLyrics,
                                label = "内嵌歌词",
                                icon = Icons.Rounded.Lyrics,
                                onClick = { MusicDownloadManager.setEmbedLyrics(!downloadConfig.embedLyrics) }
                            )
                            DownloadOptionTonalPill(
                                selected = downloadConfig.saveStandaloneLrcFile,
                                label = "独立保存 .lrc",
                                icon = Icons.Rounded.Description,
                                onClick = { MusicDownloadManager.setSaveStandaloneLrcFile(!downloadConfig.saveStandaloneLrcFile) }
                            )
                            DownloadOptionTonalPill(
                                selected = downloadConfig.skipExistingFiles,
                                label = "跳过本地已有",
                                icon = Icons.Rounded.CheckCircleOutline,
                                onClick = { MusicDownloadManager.setSkipExistingFiles(!downloadConfig.skipExistingFiles) }
                            )
                        }
                        Text(
                            text = "音频保存至：${downloadConfig.downloadDirectoryPath}" +
                                if (downloadConfig.saveStandaloneLrcFile) "\n歌词保存至：${downloadConfig.lyricDirectoryPath}" else "",
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            color = textSecondary,
                            lineHeight = 14.5.sp
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (onOpenDownloadSettings != null) {
                        TextButton(
                            onClick = {
                                requestDismiss()
                                onOpenDownloadSettings()
                            }
                        ) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("路径设置", fontSize = 12.5.sp)
                        }
                    } else {
                        Spacer(modifier = Modifier.width(4.dp))
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = requestDismiss) {
                            Text("取消")
                        }
                        Button(
                            enabled = songs.isNotEmpty() && !isSubmitting,
                            onClick = {
                                if (isSubmitting) return@Button
                                isSubmitting = true
                                var requestedPermission = false
                                val enqueued = MusicDownloadManager.enqueueBatchDownload(
                                    context = context,
                                    songs = songs,
                                    quality = selectedQuality,
                                    onPermissionRequired = { perms ->
                                        requestedPermission = true
                                        pendingQualityAfterPerm = selectedQuality
                                        runCatching { storagePermLauncher.launch(perms) }
                                            .onFailure { isSubmitting = false }
                                    }
                                )
                                if (!requestedPermission) {
                                    if (enqueued > 0) {
                                        onEnqueued(enqueued)
                                    }
                                    requestDismiss()
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ConceptPrimary,
                                contentColor = Color.White
                            )
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("开始下载 (${songs.size})", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadOptionTonalPill(
    selected: Boolean,
    label: String,
    icon: ImageVector,
    onClick: () -> Unit
) {
    val bg = if (selected) {
        ConceptPrimary.copy(alpha = 0.18f)
    } else {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
    }
    val fg = if (selected) {
        ConceptPrimary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(11.dp),
        color = bg,
        modifier = Modifier.softCardClickable(shape = RoundedCornerShape(11.dp), onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(imageVector = icon, contentDescription = null, tint = fg, modifier = Modifier.size(14.dp))
            Spacer(modifier = Modifier.width(5.dp))
            Text(
                text = label,
                fontSize = 11.2.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = fg
            )
        }
    }
}
