package com.concept.music.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.data.model.SongDetailInfo
import com.concept.music.data.vip.VipManager
import com.concept.music.service.AppPermissionManager
import com.concept.music.ui.theme.ConceptAnimatedOverlaySheet
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.CoverColorRoles
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.rememberCoverColorRoles
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.theme.toCoverColorRoles

@Immutable
internal data class SongDetailSheetPalette(
    val panelTopColor: Color,
    val panelMidColor: Color,
    val panelBottomColor: Color,
    val dragHandleColor: Color,
    val headerIconBg: Color,
    val headerIconTint: Color,
    val closeButtonBg: Color,
    val closeButtonTint: Color,
    val cardBg: Color,
    val rankingCardBg: Color,
    val rankingIconTint: Color,
    val rankingTitleColor: Color,
    val rankingBadgeBg: Color,
    val rankingBadgeText: Color,
    val highlightValueColor: Color,
    val hashActionColor: Color
)

internal fun resolveSongDetailSheetPalette(
    isPlayerStyle: Boolean,
    isDark: Boolean,
    baseBg: Color,
    elevatedSurfaceColor: Color,
    onSurfaceVariantColor: Color,
    primaryRoles: CoverColorRoles,
    secondaryRoles: CoverColorRoles,
    goldRoles: CoverColorRoles
): SongDetailSheetPalette {
    val goldCardBg = goldRoles.primaryContainer.copy(alpha = if (isDark) 0.42f else 0.46f).compositeOver(baseBg)
    val goldBadgeBg = goldRoles.secondaryContainer.copy(alpha = if (isDark) 0.82f else 0.90f).compositeOver(goldCardBg)
    if (!isPlayerStyle) {
        return SongDetailSheetPalette(
            panelTopColor = baseBg,
            panelMidColor = baseBg,
            panelBottomColor = baseBg,
            dragHandleColor = onSurfaceVariantColor.copy(alpha = 0.28f),
            headerIconBg = ConceptPrimary.copy(alpha = 0.14f).compositeOver(baseBg),
            headerIconTint = ConceptPrimary,
            closeButtonBg = Color.Transparent,
            closeButtonTint = onSurfaceVariantColor,
            cardBg = elevatedSurfaceColor,
            rankingCardBg = goldCardBg,
            rankingIconTint = if (isDark) VipGold else Color(0xFFB77B14),
            rankingTitleColor = if (isDark) VipGold else Color(0xFF935F09),
            rankingBadgeBg = goldBadgeBg,
            rankingBadgeText = if (isDark) Color(0xFFFFE4A3) else Color(0xFF7B4E04),
            highlightValueColor = if (isDark) VipGold else Color(0xFFB87900),
            hashActionColor = ConceptPrimary
        )
    }

    val panelTopColor = primaryRoles.primaryContainer
        .copy(alpha = if (isDark) 0.56f else 0.72f)
        .compositeOver(baseBg)
    val panelMidColor = secondaryRoles.primaryContainer
        .copy(alpha = if (isDark) 0.22f else 0.28f)
        .compositeOver(baseBg)
    val cardBg = if (isDark) {
        Color.White.copy(alpha = 0.06f)
            .compositeOver(primaryRoles.secondaryContainer.copy(alpha = 0.24f).compositeOver(baseBg))
    } else {
        primaryRoles.primaryContainer.copy(alpha = 0.34f).compositeOver(baseBg)
    }
    return SongDetailSheetPalette(
        panelTopColor = panelTopColor,
        panelMidColor = panelMidColor,
        panelBottomColor = baseBg,
        dragHandleColor = primaryRoles.primary.copy(alpha = if (isDark) 0.45f else 0.36f),
        headerIconBg = primaryRoles.secondaryContainer,
        headerIconTint = primaryRoles.onSecondaryContainer,
        closeButtonBg = if (isDark) {
            Color.White.copy(alpha = 0.08f).compositeOver(panelTopColor)
        } else {
            primaryRoles.secondaryContainer.copy(alpha = 0.62f).compositeOver(panelTopColor)
        },
        closeButtonTint = if (isDark) onSurfaceVariantColor else primaryRoles.onSecondaryContainer,
        cardBg = cardBg,
        rankingCardBg = goldCardBg,
        rankingIconTint = goldRoles.onPrimaryContainer,
        rankingTitleColor = goldRoles.onPrimaryContainer,
        rankingBadgeBg = goldBadgeBg,
        rankingBadgeText = goldRoles.onSecondaryContainer,
        highlightValueColor = goldRoles.primary,
        hashActionColor = primaryRoles.primary
    )
}

internal fun resolveSongDetailSheetPaletteFromSeeds(
    isPlayerStyle: Boolean,
    isDark: Boolean,
    accentColor: Color = ConceptPrimary,
    secondaryAccentColor: Color = ConceptCyanAccent,
    baseBg: Color = if (isDark) Color(0xFF111826) else Color(0xFFF8FBFF),
    elevatedSurfaceColor: Color = if (isDark) Color(0xFF1C263B) else Color(0xFFE8F1FC),
    onSurfaceVariantColor: Color = if (isDark) Color(0xFF94A3B8) else Color(0xFF526580)
): SongDetailSheetPalette {
    val primaryRoles = (if (isPlayerStyle) accentColor else ConceptPrimary)
        .toCoverColorRoles(isDark = isDark, baseSurface = baseBg)
    val secondaryRoles = (if (isPlayerStyle) secondaryAccentColor else ConceptCyanAccent)
        .toCoverColorRoles(isDark = isDark, baseSurface = baseBg)
    val goldRoles = VipGold.toCoverColorRoles(isDark = isDark, baseSurface = baseBg)
    return resolveSongDetailSheetPalette(
        isPlayerStyle = isPlayerStyle,
        isDark = isDark,
        baseBg = baseBg,
        elevatedSurfaceColor = elevatedSurfaceColor,
        onSurfaceVariantColor = onSurfaceVariantColor,
        primaryRoles = primaryRoles,
        secondaryRoles = secondaryRoles,
        goldRoles = goldRoles
    )
}

@Composable
fun SongDetailSheet(
    detail: SongDetailInfo,
    onDismiss: () -> Unit,
    onDismissStart: () -> Unit = {},
    isPlayerStyle: Boolean = false,
    accentColor: Color = ConceptPrimary,
    secondaryAccentColor: Color = ConceptCyanAccent,
    externalScrimManaged: Boolean = false
) {
    val context = LocalContext.current
    val isDark = LocalIsDarkTheme.current
    val baseBg = conceptSheetContainerColor()
    val elevatedSurfaceColor = conceptElevatedSurfaceColor()
    val textPrimary = MaterialTheme.colorScheme.onSurface
    val textSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryRoles = rememberCoverColorRoles(if (isPlayerStyle) accentColor else ConceptPrimary)
    val secondaryRoles = rememberCoverColorRoles(if (isPlayerStyle) secondaryAccentColor else ConceptCyanAccent)
    val goldRoles = rememberCoverColorRoles(VipGold)
    val palette = remember(
        isPlayerStyle,
        isDark,
        baseBg,
        elevatedSurfaceColor,
        textSecondary,
        primaryRoles,
        secondaryRoles,
        goldRoles
    ) {
        resolveSongDetailSheetPalette(
            isPlayerStyle = isPlayerStyle,
            isDark = isDark,
            baseBg = baseBg,
            elevatedSurfaceColor = elevatedSurfaceColor,
            onSurfaceVariantColor = textSecondary,
            primaryRoles = primaryRoles,
            secondaryRoles = secondaryRoles,
            goldRoles = goldRoles
        )
    }
    val panelBrush = remember(palette) {
        Brush.verticalGradient(
            colors = listOf(palette.panelTopColor, palette.panelMidColor, palette.panelBottomColor)
        )
    }
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.screenWidthDp > configuration.screenHeightDp
    val liveDetail by produceState(
        initialValue = detail,
        key1 = detail.song.id,
        key2 = detail.song.actualPlayQuality
    ) {
        withFrameNanos { }
        delay(140L)
        value = runCatching { VipManager.music.fetchSongDetail(detail.song) }.getOrDefault(detail)
    }
    val rankingSummary by produceState<com.concept.music.data.model.SongRankingSummary?>(
        initialValue = null,
        key1 = detail.song.albumAudioId,
        key2 = detail.song.mixSongId
    ) {
        withFrameNanos { }
        delay(140L)
        value = runCatching { VipManager.music.songRankingSummary(detail.song) }.getOrNull()
    }

    val panelShape = if (isLandscape) {
        RoundedCornerShape(26.dp)
    } else {
        RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    }

    ConceptAnimatedOverlaySheet(
        onDismiss = onDismiss,
        onDismissStart = onDismissStart,
        isLandscape = isLandscape,
        scrimAlpha = if (isPlayerStyle) (if (isDark) 0.56f else 0.52f) else 0.54f,
        zIndex = 90f,
        externalScrimManaged = externalScrimManaged,
        useSoftLeadingEntrance = true
    ) {
        Box(
            modifier = (if (isLandscape) {
                Modifier
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 16.dp)
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
            } else {
                Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
            })
                .conceptSoftPopupShadow(
                    cornerRadius = if (isLandscape) 26.dp else 28.dp,
                    isDark = isDark,
                    ambientAlphaMultiplier = if (isDark) 1.0f else 0.88f,
                    preferFastGpuLayerShadow = true,
                    progressProvider = shadowProgressProvider
                )
                .clip(panelShape)
                .background(panelBrush)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            CompositionLocalProvider(LocalContentColor provides textPrimary) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 8.dp)
                        .then(if (!isLandscape) Modifier.navigationBarsPadding() else Modifier)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .sheetVerticalDragGesture(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (!isLandscape) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 6.dp, bottom = 12.dp)
                                    .width(42.dp)
                                    .height(4.dp)
                                    .sheetDragHandleExpand()
                                    .clip(CircleShape)
                                    .background(palette.dragHandleColor)
                            )
                        } else {
                            Spacer(modifier = Modifier.height(10.dp))
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier
                                .fillMaxWidth()
                                .sheetStaggeredSection(order = 0, offsetYDp = 10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .sheetHeaderIconBloom(rotateFromDeg = -10f, scaleFrom = 0.78f, offsetYDp = 4.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(palette.headerIconBg),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Info,
                                        contentDescription = null,
                                        tint = palette.headerIconTint,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                                Text(
                                    text = "音乐技术参数与详情",
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontWeight = FontWeight.ExtraBold,
                                        color = textPrimary,
                                        fontSize = 17.sp
                                    )
                                )
                            }
                            Surface(
                                shape = CircleShape,
                                color = palette.closeButtonBg,
                                modifier = Modifier
                                    .size(32.dp)
                                    .softClickable(onClick = requestDismiss)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "关闭",
                                        tint = palette.closeButtonTint,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = palette.cardBg,
                        modifier = Modifier
                            .fillMaxWidth()
                            .sheetStaggeredSection(order = 1, offsetYDp = 12.dp)
                    ) {
                        Column(modifier = Modifier.padding(18.dp)) {
                            Text(
                                text = liveDetail.song.title,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = textPrimary
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "${liveDetail.singerName} · ${liveDetail.albumName}",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = textSecondary
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    rankingSummary?.takeIf { it.hasRanking }?.let { summary ->
                        Spacer(modifier = Modifier.height(10.dp))
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = palette.rankingCardBg,
                            modifier = Modifier
                                .fillMaxWidth()
                                .sheetStaggeredSection(order = 2, offsetYDp = 13.dp)
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Rounded.EmojiEvents,
                                        contentDescription = null,
                                        tint = palette.rankingIconTint,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = summary.headline.ifBlank { "官方在榜成绩单" },
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = palette.rankingTitleColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (summary.badges.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(7.dp))
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        summary.badges.forEach { badge ->
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = palette.rankingBadgeBg
                                            ) {
                                                Text(
                                                    text = badge,
                                                    fontSize = 10.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = palette.rankingBadgeText,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = palette.cardBg,
                        modifier = Modifier
                            .fillMaxWidth()
                            .sheetStaggeredSection(order = 3, offsetYDp = 14.dp)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(13.dp)
                        ) {
                            val isHiResActive = liveDetail.audioQuality.startsWith("Hi-Res")
                            DetailRow(
                                label = "音质规格",
                                value = liveDetail.audioQuality,
                                isHighlight = isHiResActive,
                                highlightColor = palette.highlightValueColor
                            )
                            DetailRow(label = "采样精度", value = liveDetail.sampleRate)
                            DetailRow(label = "音频码率", value = liveDetail.bitRate)
                            DetailRow(label = "文件大小", value = liveDetail.fileSize)
                            if (liveDetail.song.durationMs > 0L) {
                                DetailRow(label = "音频时长", value = liveDetail.song.durationFormatted)
                            }
                            DetailRow(label = "所属专辑", value = liveDetail.albumName)
                            DetailRow(
                                label = "发行时间",
                                value = liveDetail.publishTime.takeIf { it.isNotBlank() && it != "未知日期" } ?: "—"
                            )
                            DetailRow(label = "唱片公司", value = liveDetail.company)

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .softClickable {
                                        AppPermissionManager.copyTextToClipboard(
                                            context = context,
                                            label = "Song Hash",
                                            text = liveDetail.fileHash,
                                            toastMessage = "音频 Hash 已复制到剪贴板"
                                        )
                                    }
                                    .padding(vertical = 2.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "音频特征码",
                                    style = MaterialTheme.typography.bodyMedium.copy(color = textSecondary)
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = if (liveDetail.fileHash.length > 16) liveDetail.fileHash.take(16) + "..." else liveDetail.fileHash,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = palette.hashActionColor,
                                            fontWeight = FontWeight.SemiBold,
                                            fontFeatureSettings = "tnum"
                                        )
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Icon(
                                        imageVector = Icons.Rounded.ContentCopy,
                                        contentDescription = "复制",
                                        tint = palette.hashActionColor,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(if (isLandscape) 18.dp else 24.dp))
                }
            }
        }
    }
}

@Composable
private fun DetailRow(
    label: String,
    value: String,
    isHighlight: Boolean = false,
    highlightColor: Color = VipGold
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            maxLines = 1,
            softWrap = false,
            style = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = value,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = if (isHighlight) FontWeight.Bold else FontWeight.Medium,
                color = if (isHighlight) highlightColor else MaterialTheme.colorScheme.onSurface,
                fontFeatureSettings = "tnum"
            ),
            modifier = Modifier.weight(1f)
        )
    }
}
