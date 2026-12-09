package com.concept.music.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.concept.music.data.model.Playlist
import com.concept.music.data.model.Song
import com.concept.music.data.vip.VipManager
import com.concept.music.ui.theme.ConceptAnimatedOverlaySheet
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.conceptCyanAccentColor
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.isConceptDarkTheme
import com.concept.music.ui.theme.rememberCoverColorRoles
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable

@Composable
fun AddToPlaylistDialog(
    song: Song,
    playlists: List<Playlist>,
    onSelectPlaylist: (Playlist) -> Unit,
    onCreateNewPlaylist: () -> Unit,
    onDismiss: () -> Unit,
    onDismissStart: () -> Unit = {},
    modifier: Modifier = Modifier,
    batchCount: Int = 1,
    headerSubtitleOverride: String? = null,
    createPlaylistHint: String? = null,
    isPlayerStyle: Boolean = false,
    accentColor: Color = ConceptPrimary,
    secondaryAccentColor: Color = ConceptCyanAccent
) {
    val isDark = isConceptDarkTheme()
    val baseBg = conceptSheetContainerColor()
    val roles = rememberCoverColorRoles(if (isPlayerStyle) accentColor else ConceptPrimary)
    val secondaryRoles = rememberCoverColorRoles(if (isPlayerStyle) secondaryAccentColor else ConceptCyanAccent)
    val panelShape = RoundedCornerShape(24.dp)

    val panelBrush = remember(isPlayerStyle, isDark, baseBg, roles, secondaryRoles) {
        if (isPlayerStyle) {
            val topColor = if (isDark) {
                roles.primaryContainer.copy(alpha = 0.56f).compositeOver(baseBg.copy(alpha = 0.96f))
            } else {
                roles.primaryContainer.copy(alpha = 0.72f).compositeOver(baseBg.copy(alpha = 0.97f))
            }
            val midColor = if (isDark) {
                secondaryRoles.primaryContainer.copy(alpha = 0.22f).compositeOver(baseBg.copy(alpha = 0.97f))
            } else {
                secondaryRoles.primaryContainer.copy(alpha = 0.28f).compositeOver(baseBg.copy(alpha = 0.98f))
            }
            Brush.verticalGradient(listOf(topColor, midColor, baseBg.copy(alpha = 0.99f)))
        } else {
            null
        }
    }
    val innerStrokeBrush = remember(isPlayerStyle, isDark, roles) {
        if (!isPlayerStyle) {
            null
        } else if (isDark) {
            Brush.verticalGradient(
                listOf(
                    roles.primary.copy(alpha = 0.22f),
                    Color.White.copy(alpha = 0.05f),
                    Color.Transparent
                )
            )
        } else {
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = 0.88f),
                    roles.primary.copy(alpha = 0.12f),
                    Color.Transparent
                )
            )
        }
    }
    val closeBtnBg = when {
        !isPlayerStyle -> Color.Transparent
        isDark -> Color.White.copy(alpha = 0.08f)
        else -> roles.secondaryContainer.copy(alpha = 0.55f)
    }
    val summaryCardBg = when {
        !isPlayerStyle -> conceptElevatedSurfaceColor()
        isDark -> Color.White.copy(alpha = 0.06f).compositeOver(baseBg.copy(alpha = 0.90f))
        else -> Color.White.copy(alpha = 0.74f).compositeOver(roles.primaryContainer.copy(alpha = 0.22f))
    }
    val placeholderBg = if (isPlayerStyle) roles.secondaryContainer else MaterialTheme.colorScheme.surfaceVariant
    val placeholderTint = if (isPlayerStyle) roles.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
    val createRowBg = when {
        !isPlayerStyle -> Color.Transparent
        isDark -> roles.primaryContainer.copy(alpha = 0.36f)
        else -> roles.primaryContainer.copy(alpha = 0.44f)
    }
    val createIconBoxBg = when {
        !isPlayerStyle -> MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
        isDark -> roles.secondaryContainer
        else -> roles.primaryContainer
    }
    val createIconTint = when {
        !isPlayerStyle -> MaterialTheme.colorScheme.primary
        isDark -> roles.onSecondaryContainer
        else -> roles.onPrimaryContainer
    }
    val createTextColor = if (isPlayerStyle) roles.primary else MaterialTheme.colorScheme.primary
    val dividerColor = if (isPlayerStyle) {
        roles.primary.copy(alpha = 0.12f)
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
    }
    val localBadgeColor = if (isPlayerStyle) secondaryRoles.primary else conceptCyanAccentColor()
    val scrimAlpha = when {
        !isPlayerStyle -> 0.54f
        isDark -> 0.56f
        else -> 0.52f
    }

    // 仅保留用户自建的歌单（排除“我喜欢”和历史，排除收藏的他人歌单），并实时叠加本机自定义封面覆盖
    val coverOverrides by VipManager.playlistCoverOverrides.overrides.collectAsState()
    val currentUserId = runCatching { VipManager.accounts.state.value.currentId }.getOrNull()
    val customPlaylists = remember(playlists, coverOverrides, currentUserId) {
        playlists.filter { it.isCreatedByMe && !it.isLiked && !it.isDefaultCollect && it.id != "like" && it.id != "history" }
            .map { pl ->
                val overrideCover = VipManager.playlistCoverOverrides.resolveOverrideCoverUri(
                    userId = currentUserId,
                    playlist = pl,
                    snapshot = coverOverrides
                )
                if (!overrideCover.isNullOrBlank() && overrideCover != pl.coverUrl) {
                    pl.copy(coverUrl = overrideCover)
                } else {
                    pl
                }
            }
    }
    var selectedPendingPlaylist by remember { mutableStateOf<Playlist?>(null) }

    ConceptAnimatedOverlaySheet(
        onDismiss = {
            val chosen = selectedPendingPlaylist
            selectedPendingPlaylist = null
            if (chosen != null) {
                onSelectPlaylist(chosen)
            } else {
                onDismiss()
            }
        },
        onDismissStart = onDismissStart,
        isLandscape = true,
        scrimAlpha = scrimAlpha,
        zIndex = 92f
    ) {
        val adaptiveInfo = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current
        val configuration = LocalConfiguration.current
        val maxDialogWidth = if (adaptiveInfo.isLargeScreenDevice) 328.dp else 368.dp
        val maxDialogHeight = (configuration.screenHeightDp.dp * 0.86f).coerceAtLeast(240.dp)
        val containerShadowColor = if (isPlayerStyle && !isDark) {
            roles.palette.tone30.copy(alpha = 0.22f)
        } else {
            Color.Black
        }
        Box(
            // 关键：widthIn(max = ...) 必须置于 fillMaxWidth(...) 之前，否则 fillMaxWidth 会先把 minWidth 撑满父容器导致 widthIn 失效！
            modifier = modifier
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .widthIn(max = maxDialogWidth)
                .fillMaxWidth(0.88f)
                .wrapContentHeight()
                .heightIn(max = maxDialogHeight)
                .shadow(
                    elevation = if (isPlayerStyle && isDark) 28.dp else 24.dp,
                    shape = panelShape,
                    ambientColor = containerShadowColor,
                    spotColor = containerShadowColor
                )
                .clip(panelShape)
                .then(
                    if (panelBrush != null) Modifier.background(panelBrush)
                    else Modifier.background(baseBg)
                )
                .then(
                    if (innerStrokeBrush != null) Modifier.border(0.6.dp, innerStrokeBrush, panelShape)
                    else Modifier
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .wrapContentHeight()
                    .padding(vertical = 12.dp)
            ) {
                // 顶栏
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "添加到歌单",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    IconButton(
                        onClick = requestDismiss,
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(closeBtnBg)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "关闭",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                // 目标歌曲概要卡片（无边框色阶容器）
                Surface(
                    color = summaryCardBg,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val headerSongCoverModel = rememberOptimizedAsyncImageModel(
                            rawUrl = song.coverUrl,
                            sizePx = 128,
                            targetCdnSize = "150"
                        )
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(placeholderBg),
                            contentAlignment = Alignment.Center
                        ) {
                            if (headerSongCoverModel != null) {
                                AsyncImage(
                                    model = headerSongCoverModel,
                                    contentDescription = song.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize()
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.MusicNote,
                                    contentDescription = null,
                                    tint = placeholderTint,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(10.dp))

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (batchCount > 1) "已选 $batchCount 首歌曲 · ${song.title}" else song.title,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = headerSubtitleOverride ?: if (batchCount > 1) {
                                    "共 $batchCount 首曲目将加入所选歌单"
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
                }

                // 新建歌单快捷入口
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(createRowBg)
                        .softCardClickable(
                            shape = RoundedCornerShape(14.dp),
                            onClick = onCreateNewPlaylist
                        )
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = createIconBoxBg,
                        modifier = Modifier.size(42.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = "新建歌单",
                                tint = createIconTint,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "新建歌单",
                            style = MaterialTheme.typography.bodyLarge.copy(
                                fontWeight = FontWeight.Bold,
                                color = createTextColor
                            )
                        )
                        if (!createPlaylistHint.isNullOrBlank()) {
                            Text(
                                text = createPlaylistHint,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                HorizontalDivider(
                    color = dividerColor,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )

                // 歌单列表（紧凑自适应高度，不再使用 weight(1f) 撑大弹窗空白区）
                if (customPlaylists.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "暂无自建歌单，点击上方新建",
                            style = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(max = if (adaptiveInfo.isLargeScreenDevice) 220.dp else 260.dp)
                    ) {
                        itemsIndexed(customPlaylists, key = { idx, pl -> "add_pl_${pl.id}_${pl.listId}_$idx" }) { _, pl ->
                            val isSelected = selectedPendingPlaylist?.let { it.id == pl.id && it.listId == pl.listId } == true
                            val rowBg = when {
                                isSelected && isPlayerStyle -> roles.primaryContainer
                                isSelected -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                else -> Color.Transparent
                            }
                            val titleColor = when {
                                isSelected && isPlayerStyle -> roles.onPrimaryContainer
                                isSelected -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.onSurface
                            }
                            val subtitleColor = when {
                                isSelected && isPlayerStyle -> roles.onPrimaryContainerSubtle
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 1.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(rowBg)
                                    .softClickable {
                                        selectedPendingPlaylist = pl
                                        requestDismiss()
                                    }
                                    .padding(horizontal = 8.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(42.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(placeholderBg),
                                    contentAlignment = Alignment.Center
                                ) {
                                    val plCoverModel = rememberOptimizedAsyncImageModel(
                                        rawUrl = pl.coverUrl,
                                        sizePx = 128,
                                        targetCdnSize = "150"
                                    )
                                    if (plCoverModel != null) {
                                        AsyncImage(
                                            model = plCoverModel,
                                            contentDescription = pl.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.QueueMusic,
                                            contentDescription = null,
                                            tint = placeholderTint,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.width(12.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = pl.title,
                                            style = MaterialTheme.typography.bodyLarge.copy(
                                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                                color = titleColor
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (pl.isPureLocalPlaylist) {
                                            BadgeTag(text = "本地", color = localBadgeColor)
                                        }
                                    }
                                    Text(
                                        text = if (pl.isPureLocalPlaylist) "${pl.trackCount} 首 · 仅本机保存" else "${pl.trackCount} 首",
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = subtitleColor
                                        )
                                    )
                                }
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = if (isPlayerStyle) roles.onPrimaryContainer else MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
            }
        }
    }
}
