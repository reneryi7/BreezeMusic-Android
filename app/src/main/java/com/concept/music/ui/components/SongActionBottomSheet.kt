package com.concept.music.ui.components

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Comment
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.concept.music.data.model.Song
import com.concept.music.data.vip.VipManager
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionType
import com.concept.music.ui.theme.ConceptAnimatedOverlaySheet
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptMintAccent
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.softCardClickable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val songCoverSaveScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

@Composable
fun SongActionBottomSheet(
    song: Song,
    isFavorite: Boolean,
    onDismiss: () -> Unit,
    onDismissStart: () -> Unit = {},
    zIndex: Float = 88f,
    onPlayNow: () -> Unit,
    onPlayNext: () -> Unit,
    onToggleFavorite: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onShareSong: (() -> Unit)? = null,
    onSaveSongCover: (() -> Unit)? = null,
    onDownloadSong: (() -> Unit)? = null,
    onOpenComments: (() -> Unit)? = null,
    onOpenArtist: (() -> Unit)? = null,
    onOpenAlbum: (() -> Unit)? = null,
    onOpenSongDetail: (() -> Unit)? = null,
    onRemoveFromCurrentPlaylist: (() -> Unit)? = null,
    onBindLocalLyric: (() -> Unit)? = null,
    onRemoveLocalSong: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.screenWidthDp > configuration.screenHeightDp
    var pendingActionAfterDismiss by remember { mutableStateOf<(() -> Unit)?>(null) }
    var suppressDismissStartForChainedOverlay by remember { mutableStateOf(false) }

    val initialAlbumName = remember(song) {
        runCatching { VipManager.music.peekCachedAlbumName(song) }.getOrDefault(song.album.trim())
    }
    var resolvedAlbumName by remember(song.id, song.hash, song.album, song.albumId) {
        mutableStateOf(initialAlbumName)
    }
    var resolvedAlbumId by remember(song.id, song.hash, song.albumId) {
        mutableStateOf(song.albumId.trim().takeIf { it != "0" }.orEmpty())
    }

    LaunchedEffect(song.id, song.hash, song.album, song.albumId, song.albumAudioId, song.audioId) {
        if (!song.isLocalSong && resolvedAlbumName.isBlank()) {
            val (fetchedName, fetchedId) = runCatching {
                VipManager.music.resolveSongAlbumMeta(song)
            }.getOrDefault("" to resolvedAlbumId)
            if (fetchedName.isNotBlank()) {
                resolvedAlbumName = fetchedName
            }
            if (resolvedAlbumId.isBlank() && fetchedId.isNotBlank()) {
                resolvedAlbumId = fetchedId
            }
        }
    }

    val defaultSaveSongCoverAction: () -> Unit = {
        val appCtx = context.applicationContext
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.STORAGE_EXPORT)) {
            Toast.makeText(
                appCtx,
                "已在权限管理中关闭「存储读写与相册导出」权限，请先在设置-权限管理中开启",
                Toast.LENGTH_LONG
            ).show()
        } else {
            Toast.makeText(appCtx, "正在保存《${song.title}》高清封面...", Toast.LENGTH_SHORT).show()
            songCoverSaveScope.launch {
                val res = withContext(Dispatchers.IO) {
                    HdArtworkSaver.saveArtworkToGallery(
                        context = appCtx,
                        rawUrl = song.coverUrl,
                        category = ArtworkDownloadCategory.SONG_COVER,
                        title = song.title,
                        subtitle = song.artist,
                        songForFallback = song
                    )
                }
                when (res) {
                    is ArtworkSaveResult.Success -> Toast.makeText(appCtx, res.message, Toast.LENGTH_SHORT).show()
                    is ArtworkSaveResult.PermissionDisabled -> Toast.makeText(appCtx, res.message, Toast.LENGTH_LONG).show()
                    is ArtworkSaveResult.Failure -> Toast.makeText(appCtx, res.message, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    val panelShape = if (isLandscape) {
        RoundedCornerShape(26.dp)
    } else {
        RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    }

    val sheetAdaptive = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current
    ConceptAnimatedOverlaySheet(
        onDismiss = {
            suppressDismissStartForChainedOverlay = false
            onDismiss()
            pendingActionAfterDismiss?.invoke()
            pendingActionAfterDismiss = null
        },
        onDismissStart = {
            if (!suppressDismissStartForChainedOverlay) {
                onDismissStart()
            }
        },
        isLandscape = isLandscape || sheetAdaptive.isLargeScreenDevice,
        zIndex = zIndex
    ) {
        val dismissWithAction: (Boolean, () -> Unit) -> Unit = { chainsToOverlay, action ->
            suppressDismissStartForChainedOverlay = chainsToOverlay
            pendingActionAfterDismiss = action
            requestDismiss()
        }

        val adaptiveInfo = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current
        val useCenteredCompactDialog = isLandscape || adaptiveInfo.isLargeScreenDevice
        Surface(
            shape = if (useCenteredCompactDialog) RoundedCornerShape(24.dp) else panelShape,
            color = conceptSheetContainerColor(),
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = 24.dp,
            modifier = (if (useCenteredCompactDialog) {
                Modifier
                    .padding(horizontal = 20.dp, vertical = 14.dp)
                    .widthIn(max = 388.dp)
                    .fillMaxWidth()
                    .wrapContentHeight()
                    .heightIn(max = (configuration.screenHeightDp * 0.84f).dp)
            } else {
                Modifier
                    .widthIn(max = 460.dp)
                    .fillMaxWidth()
                    .wrapContentHeight()
                    .heightIn(max = (configuration.screenHeightDp * 0.82f).dp)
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
            ) {
                // 顶部跟手拖拽横条与歌曲名片头部（支持直接下拉关闭，复刻播放队列抽屉丝滑手感）
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .sheetVerticalDragGesture()
                        .padding(horizontal = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (!isLandscape) {
                        Surface(
                            modifier = Modifier
                                .padding(top = 12.dp, bottom = 10.dp)
                                .width(40.dp)
                                .height(4.dp),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f)
                        ) {}
                    } else {
                        Spacer(modifier = Modifier.height(14.dp))
                    }

                    // 1. 歌曲头部名片（右上角为分享按钮，替换原有的重复收藏按钮）
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val sheetSongCoverModel = rememberOptimizedAsyncImageModel(
                            rawUrl = song.coverUrl,
                            sizePx = 162,
                            targetCdnSize = "240"
                        )
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center
                        ) {
                            if (sheetSongCoverModel != null) {
                                AsyncImage(
                                    model = sheetSongCoverModel,
                                    contentDescription = song.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.MusicNote,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(14.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = song.title,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 16.sp
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val sheetGoldAccent = com.concept.music.ui.theme.conceptGoldAccentColor()
                                if (song.isLocalSong) {
                                    BadgeTag(
                                        text = song.localQualityBadgeLabel,
                                        color = if (song.isHiRes) sheetGoldAccent else if (song.isLossless) ConceptCyanAccent else ConceptPrimary
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                } else if (song.isHiRes) {
                                    BadgeTag(text = "Hi-Res", color = sheetGoldAccent)
                                    Spacer(modifier = Modifier.width(4.dp))
                                } else if (song.isLossless) {
                                    BadgeTag(text = "SQ", color = ConceptPrimary)
                                    Spacer(modifier = Modifier.width(4.dp))
                                }
                                if (song.isVip && !song.isLocalSong) {
                                    BadgeTag(text = "VIP", color = sheetGoldAccent)
                                    Spacer(modifier = Modifier.width(4.dp))
                                }
                                Text(
                                    text = if (song.isLocalSong && song.localFolderName.isNotBlank()) {
                                        "${song.artist} · ${song.localFolderName}"
                                    } else if (resolvedAlbumName.isNotBlank()) {
                                        "${song.artist} · $resolvedAlbumName"
                                    } else {
                                        song.artist
                                    },
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        if (!song.isLocalSong) {
                            IconButton(
                                onClick = {
                                    if (onShareSong != null) {
                                        dismissWithAction(true) { onShareSong() }
                                    } else {
                                        val payload = com.concept.music.data.share.KugouShareManager.buildSongSharePayload(song)
                                        dismissWithAction(false) {
                                            com.concept.music.data.share.KugouShareManager.shareViaSystemSheet(context, payload)
                                        }
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Share,
                                    contentDescription = "分享歌曲",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))
                }

                // 2. 操作菜单项列表（不含播放页更多按钮，专属歌曲列表更多操作）
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 6.dp)
                ) {
                    val isEnAct = com.concept.music.util.LocalIsEnglishUi.current
                    SongActionMenuItem(
                        icon = Icons.Rounded.PlayCircleOutline,
                        title = if (isEnAct) "Play Now" else "立即播放",
                        tint = ConceptPrimary,
                        onClick = { dismissWithAction(false) { onPlayNow() } }
                    )

                    SongActionMenuItem(
                        icon = Icons.Rounded.QueuePlayNext,
                        title = if (isEnAct) "Play Next" else "下一首播放",
                        onClick = { dismissWithAction(false) { onPlayNext() } }
                    )

                    if (song.isLocalSong) {
                        SongActionMenuItem(
                            icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                            title = if (isEnAct) "Add to Playlist" else "添加到歌单...",
                            onClick = { dismissWithAction(true) { onAddToPlaylist() } }
                        )
                        if (onBindLocalLyric != null) {
                            SongActionMenuItem(
                                icon = Icons.Rounded.Lyrics,
                                title = if (isEnAct) "Link Lyrics (.lrc / .krc)" else "绑定独立歌词文件 (.lrc / .krc)",
                                tint = ConceptCyanAccent,
                                onClick = { dismissWithAction(false) { onBindLocalLyric() } }
                            )
                        }
                        if (song.coverUrl.isNotBlank()) {
                            SongActionMenuItem(
                                icon = Icons.Rounded.Image,
                                title = if (isEnAct) "Save Cover" else "保存内嵌高清封面",
                                tint = ConceptMintAccent,
                                onClick = {
                                    dismissWithAction(false) {
                                        (onSaveSongCover ?: defaultSaveSongCoverAction).invoke()
                                    }
                                }
                            )
                        }
                        if (onOpenSongDetail != null) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f),
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                            SongActionMenuItem(
                                icon = Icons.Rounded.Info,
                                title = if (isEnAct) "Details" else "音频技术参数与文件信息",
                                onClick = { dismissWithAction(true) { onOpenSongDetail() } }
                            )
                        }
                        if (onRemoveFromCurrentPlaylist != null) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f),
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                            SongActionMenuItem(
                                icon = Icons.Rounded.DeleteOutline,
                                title = if (isEnAct) "Remove from Playlist" else "从当前歌单中移除",
                                tint = MaterialTheme.colorScheme.error,
                                textColor = MaterialTheme.colorScheme.error,
                                onClick = { dismissWithAction(false) { onRemoveFromCurrentPlaylist() } }
                            )
                        } else if (onRemoveLocalSong != null) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f),
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                            SongActionMenuItem(
                                icon = Icons.Rounded.DeleteOutline,
                                title = if (isEnAct) "Remove from Library" else "从本地曲库列表移除（不删源文件）",
                                tint = MaterialTheme.colorScheme.error,
                                textColor = MaterialTheme.colorScheme.error,
                                onClick = { dismissWithAction(false) { onRemoveLocalSong() } }
                            )
                        }
                    } else {
                        val permissionState by AppPermissionManager.state.collectAsState()
                        if (onDownloadSong != null && permissionState.musicDownloadEnabled) {
                            SongActionMenuItem(
                                icon = Icons.Rounded.Download,
                                title = if (isEnAct) "Download" else "下载歌曲",
                                tint = ConceptMintAccent,
                                onClick = { dismissWithAction(true) { onDownloadSong() } }
                            )
                        }

                        SongActionMenuItem(
                            icon = Icons.Rounded.Image,
                            title = if (isEnAct) "Save Cover" else "保存歌曲封面",
                            tint = ConceptCyanAccent,
                            onClick = {
                                dismissWithAction(false) {
                                    (onSaveSongCover ?: defaultSaveSongCoverAction).invoke()
                                }
                            }
                        )

                        SongActionMenuItem(
                            icon = if (isFavorite) Icons.Rounded.HeartBroken else Icons.Rounded.FavoriteBorder,
                            title = if (isEnAct) {
                                if (isFavorite) "Remove from Liked" else "Add to Liked"
                            } else {
                                if (isFavorite) "从「我喜欢的音乐」移除" else "收藏到「我喜欢的音乐」"
                            },
                            tint = if (isFavorite) Color(0xFFFF5252) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                            onClick = { dismissWithAction(false) { onToggleFavorite() } }
                        )

                        SongActionMenuItem(
                            icon = Icons.AutoMirrored.Rounded.PlaylistAdd,
                            title = if (isEnAct) "Add to Playlist" else "添加到其他歌单...",
                            onClick = { dismissWithAction(true) { onAddToPlaylist() } }
                        )

                        val hasDiscoveryGroup = onOpenComments != null ||
                            (onOpenArtist != null && song.artist.isNotBlank()) ||
                            onOpenAlbum != null
                        if (hasDiscoveryGroup) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f),
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                        }

                        if (onOpenComments != null) {
                            SongActionMenuItem(
                                icon = Icons.AutoMirrored.Rounded.Comment,
                                title = if (isEnAct) "Comments" else "查看歌曲评论",
                                onClick = { dismissWithAction(true) { onOpenComments() } }
                            )
                        }

                        if (onOpenArtist != null && song.artist.isNotBlank()) {
                            val artistNames = remember(song.artist) { parseSongArtistNames(song.artist) }
                            SongActionMenuItem(
                                icon = Icons.Rounded.Person,
                                title = if (isEnAct) {
                                    "Artist: ${artistNames.joinToString(" / ").ifBlank { song.artist }}"
                                } else if (artistNames.size >= 2) {
                                    "查看歌手 (${artistNames.size}位)：${artistNames.joinToString(" / ")}"
                                } else {
                                    "查看歌手：${song.artist}"
                                },
                                onClick = { dismissWithAction(artistNames.size >= 2) { onOpenArtist() } }
                            )
                        }

                        if (onOpenAlbum != null) {
                            SongActionMenuItem(
                                icon = Icons.Rounded.Album,
                                title = if (isEnAct) {
                                    "Album: ${resolvedAlbumName.ifBlank { "Unknown" }}"
                                } else {
                                    "查看专辑：${resolvedAlbumName.ifBlank { "未知专辑" }}"
                                },
                                onClick = { dismissWithAction(false) { onOpenAlbum() } }
                            )
                        }

                        if (onOpenSongDetail != null) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f),
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                            SongActionMenuItem(
                                icon = Icons.Rounded.Info,
                                title = if (isEnAct) "Details" else "音频技术参数与特征码",
                                onClick = { dismissWithAction(true) { onOpenSongDetail() } }
                            )
                        }

                        if (onRemoveFromCurrentPlaylist != null) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f),
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                            SongActionMenuItem(
                                icon = Icons.Rounded.DeleteOutline,
                                title = if (isEnAct) "Remove from Playlist" else "从当前歌单中移除",
                                tint = MaterialTheme.colorScheme.error,
                                textColor = MaterialTheme.colorScheme.error,
                                onClick = { dismissWithAction(false) { onRemoveFromCurrentPlaylist() } }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                }
            }
        }
    }
}

@Composable
private fun SongActionMenuItem(
    icon: ImageVector,
    title: String,
    tint: Color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .softCardClickable(
                shape = RoundedCornerShape(12.dp),
                onClick = onClick
            )
            .padding(horizontal = 8.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = title,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.bodyLarge.copy(
                color = textColor,
                fontWeight = FontWeight.Medium
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
