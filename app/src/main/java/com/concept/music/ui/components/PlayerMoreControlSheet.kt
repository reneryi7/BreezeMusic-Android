package com.concept.music.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.concept.music.data.kugou.AccompanySourceType
import com.concept.music.data.model.Song
import com.concept.music.ui.theme.ConceptAnimatedOverlaySheet
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptOverlaySheetScope
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.CoverColorRoles
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.isConceptDarkTheme
import com.concept.music.ui.theme.rememberAnimatedCoverColorRoles
import com.concept.music.ui.theme.rememberOklabAnimatedColorState
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.toCoverColorRoles
import com.concept.music.ui.viewmodel.CoverStyle
import com.concept.music.ui.viewmodel.PlayerBackgroundStyle
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

@Immutable
internal data class PlayerMoreControlSheetPalette(
    val panelTopColor: Color,
    val panelMidColor: Color,
    val panelBottomColor: Color,
    val dragHandleColor: Color,
    val groupCardBg: Color,
    val innerSlotBg: Color,
    val sectionLabelColor: Color,
    val chevronTint: Color,
    val dividerColor: Color,
    val inactiveTileIconTint: Color,
    val hintIconTint: Color
)

internal fun resolvePlayerMoreControlSheetPalette(
    isDark: Boolean,
    baseBg: Color,
    onSurfaceColor: Color,
    primaryRoles: CoverColorRoles,
    secondaryRoles: CoverColorRoles
): PlayerMoreControlSheetPalette {
    val panelTopColor = primaryRoles.primaryContainer
        .copy(alpha = if (isDark) 0.54f else 0.70f)
        .compositeOver(baseBg)
    val panelMidColor = secondaryRoles.primaryContainer
        .copy(alpha = if (isDark) 0.20f else 0.26f)
        .compositeOver(baseBg)
    val groupCardBg = if (isDark) {
        Color.White.copy(alpha = 0.06f)
            .compositeOver(primaryRoles.secondaryContainer.copy(alpha = 0.24f).compositeOver(baseBg))
    } else {
        primaryRoles.primaryContainer.copy(alpha = 0.34f).compositeOver(baseBg)
    }
    val innerSlotBg = if (isDark) {
        baseBg.copy(alpha = 0.68f).compositeOver(groupCardBg)
    } else {
        Color.White.copy(alpha = 0.78f).compositeOver(groupCardBg)
    }
    return PlayerMoreControlSheetPalette(
        panelTopColor = panelTopColor,
        panelMidColor = panelMidColor,
        panelBottomColor = baseBg,
        dragHandleColor = primaryRoles.primary.copy(alpha = if (isDark) 0.45f else 0.36f),
        groupCardBg = groupCardBg,
        innerSlotBg = innerSlotBg,
        sectionLabelColor = primaryRoles.primary,
        chevronTint = primaryRoles.primary.copy(alpha = if (isDark) 0.74f else 0.68f),
        dividerColor = primaryRoles.primary.copy(alpha = if (isDark) 0.14f else 0.12f),
        inactiveTileIconTint = onSurfaceColor.copy(alpha = 0.86f),
        hintIconTint = primaryRoles.primary
    )
}

internal fun resolvePlayerMoreControlSheetPaletteFromSeeds(
    isDark: Boolean,
    accentColor: Color = ConceptPrimary,
    secondaryAccentColor: Color = ConceptCyanAccent,
    baseBg: Color = if (isDark) Color(0xFF111826) else Color(0xFFF8FBFF),
    onSurfaceColor: Color = if (isDark) Color(0xFFEEF3FA) else Color(0xFF0F1D33)
): PlayerMoreControlSheetPalette {
    val primaryRoles = accentColor.toCoverColorRoles(isDark = isDark, baseSurface = baseBg)
    val secondaryRoles = secondaryAccentColor.toCoverColorRoles(isDark = isDark, baseSurface = baseBg)
    return resolvePlayerMoreControlSheetPalette(
        isDark = isDark,
        baseBg = baseBg,
        onSurfaceColor = onSurfaceColor,
        primaryRoles = primaryRoles,
        secondaryRoles = secondaryRoles
    )
}

/**
 * 封面播放页「更多功能控制台 (PlayerMoreControlSheet)」深度重构：
 * 1. 新增「歌手主页」与「专辑详情」双快捷直达入口胶囊卡片；
 * 2. 整合曲目名片与「音频参数详情」快捷按钮；
 * 3. 将封面样式、智能动态取色与 5 款播放页背景效果整合为统一高定视觉面板，布局紧凑优雅。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerMoreControlSheet(
    song: Song,
    coverStyle: CoverStyle,
    playerBackgroundStyle: PlayerBackgroundStyle,
    dynamicCoverAccentEnabled: Boolean,
    currentQualityLabel: String,
    climaxModeEnabled: Boolean,
    accompanyModeEnabled: Boolean,
    accompanyProbing: Boolean = false,
    accompanySourceType: AccompanySourceType = AccompanySourceType.NONE,
    playbackSpeed: Float,
    playbackPitch: Float = 1.0f,
    sleepTimerRemainingSec: Long,
    sleepStopAfterCurrentSong: Boolean,
    sleepPendingStopAtTrackEnd: Boolean,
    accentColor: Color = ConceptPrimary,
    secondaryAccentColor: Color = ConceptCyanAccent,
    onSelectCoverStyle: (CoverStyle) -> Unit,
    onSelectPlayerBackgroundStyle: (PlayerBackgroundStyle) -> Unit,
    onSetDynamicCoverAccentEnabled: (Boolean) -> Unit,
    onToggleClimaxMode: () -> Unit,
    onToggleAccompanyMode: () -> Unit,
    onOpenSpeedPitch: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onOpenQualitySelect: () -> Unit,
    onOpenSongDetail: () -> Unit,
    onOpenArtist: () -> Unit = {},
    onOpenAlbum: () -> Unit = {},
    onDownloadSong: () -> Unit = {},
    onDismiss: () -> Unit,
    onDismissStart: () -> Unit = {},
    externalScrimManaged: Boolean = false,
    onExternalScrimDragDecayChanged: ((Float) -> Unit)? = null,
    onPrepareHandoff: ((keepSharedScrim: Boolean) -> Unit)? = null
) {
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.screenWidthDp > configuration.screenHeightDp

    val isDark = isConceptDarkTheme()
    val sheetBg = conceptSheetContainerColor()
    val textPrimary = MaterialTheme.colorScheme.onSurface
    val textSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val targetPrimaryRoles = remember(accentColor, isDark, sheetBg) {
        accentColor.toCoverColorRoles(isDark = isDark, baseSurface = sheetBg)
    }
    val targetSecondaryRoles = remember(secondaryAccentColor, isDark, sheetBg) {
        secondaryAccentColor.toCoverColorRoles(isDark = isDark, baseSurface = sheetBg)
    }
    val targetPanelPalette = remember(isDark, sheetBg, textPrimary, targetPrimaryRoles, targetSecondaryRoles) {
        resolvePlayerMoreControlSheetPalette(
            isDark = isDark,
            baseBg = sheetBg,
            onSurfaceColor = textPrimary,
            primaryRoles = targetPrimaryRoles,
            secondaryRoles = targetSecondaryRoles
        )
    }
    val panelTopColorState = rememberOklabAnimatedColorState(
        targetColor = targetPanelPalette.panelTopColor,
        durationMs = 480,
        label = "moreSheetPanelTop"
    )
    val panelMidColorState = rememberOklabAnimatedColorState(
        targetColor = targetPanelPalette.panelMidColor,
        durationMs = 480,
        label = "moreSheetPanelMid"
    )
    val panelBottomColorState = rememberOklabAnimatedColorState(
        targetColor = targetPanelPalette.panelBottomColor,
        durationMs = 480,
        label = "moreSheetPanelBottom"
    )
    var resolvedAlbumName by remember(song.id, song.hash, song.album, song.albumId) {
        mutableStateOf(
            runCatching { com.concept.music.data.vip.VipManager.music.peekCachedAlbumName(song) }
                .getOrDefault(song.album.trim())
        )
    }
    LaunchedEffect(song.id, song.hash, song.album, song.albumId, song.albumAudioId, song.audioId) {
        if (resolvedAlbumName.isBlank()) {
            val (fetchedName, _) = runCatching {
                com.concept.music.data.vip.VipManager.music.resolveSongAlbumMeta(song)
            }.getOrDefault("" to "")
            if (fetchedName.isNotBlank()) {
                resolvedAlbumName = fetchedName
            }
        }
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
        scrimAlpha = if (isDark) 0.56f else 0.52f,
        zIndex = 88f,
        externalScrimManaged = externalScrimManaged,
        onExternalScrimDragDecayChanged = onExternalScrimDragDecayChanged,
        useSoftLeadingEntrance = true
    ) {
        val dismissThen: (keepSharedScrim: Boolean, actionAfterHide: () -> Unit) -> Unit = { keepSharedScrim, actionAfterHide ->
            onPrepareHandoff?.invoke(keepSharedScrim)
            requestFastHandoffDismiss(actionAfterHide)
        }

        Box(
            modifier = (if (isLandscape) {
                Modifier
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 14.dp)
                    .widthIn(max = 540.dp)
                    .fillMaxWidth()
                    .wrapContentHeight()
            } else {
                Modifier
                    .widthIn(max = 540.dp)
                    .fillMaxWidth()
                    .wrapContentHeight()
            })
                .conceptSoftPopupShadow(
                    cornerRadius = if (isLandscape) 26.dp else 28.dp,
                    isDark = isDark,
                    ambientAlphaMultiplier = if (isDark) 1.0f else 0.88f,
                    preferFastGpuLayerShadow = true,
                    progressProvider = shadowProgressProvider
                )
                .clip(panelShape)
                .drawBehind {
                    drawRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                panelTopColorState.value,
                                panelMidColorState.value,
                                panelBottomColorState.value
                            )
                        )
                    )
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            PlayerMoreControlSheetBody(
                song = song,
                resolvedAlbumName = resolvedAlbumName,
                isLandscape = isLandscape,
                isDark = isDark,
                sheetBg = sheetBg,
                textPrimary = textPrimary,
                textSecondary = textSecondary,
                coverStyle = coverStyle,
                playerBackgroundStyle = playerBackgroundStyle,
                dynamicCoverAccentEnabled = dynamicCoverAccentEnabled,
                currentQualityLabel = currentQualityLabel,
                climaxModeEnabled = climaxModeEnabled,
                accompanyModeEnabled = accompanyModeEnabled,
                accompanyProbing = accompanyProbing,
                accompanySourceType = accompanySourceType,
                playbackSpeed = playbackSpeed,
                playbackPitch = playbackPitch,
                sleepTimerRemainingSec = sleepTimerRemainingSec,
                sleepPendingStopAtTrackEnd = sleepPendingStopAtTrackEnd,
                accentColor = accentColor,
                secondaryAccentColor = secondaryAccentColor,
                targetPrimaryRoles = targetPrimaryRoles,
                targetPanelPalette = targetPanelPalette,
                sheetScope = this@ConceptAnimatedOverlaySheet,
                dismissThen = dismissThen,
                onSelectCoverStyle = onSelectCoverStyle,
                onSelectPlayerBackgroundStyle = onSelectPlayerBackgroundStyle,
                onSetDynamicCoverAccentEnabled = onSetDynamicCoverAccentEnabled,
                onToggleClimaxMode = onToggleClimaxMode,
                onToggleAccompanyMode = onToggleAccompanyMode,
                onOpenSpeedPitch = onOpenSpeedPitch,
                onOpenSleepTimer = onOpenSleepTimer,
                onOpenQualitySelect = onOpenQualitySelect,
                onOpenSongDetail = onOpenSongDetail,
                onOpenArtist = onOpenArtist,
                onOpenAlbum = onOpenAlbum,
                onDownloadSong = onDownloadSong
            )
        }
    }
}

@Composable
private fun PlayerMoreControlSheetBody(
    song: Song,
    resolvedAlbumName: String,
    isLandscape: Boolean,
    isDark: Boolean,
    sheetBg: Color,
    textPrimary: Color,
    textSecondary: Color,
    coverStyle: CoverStyle,
    playerBackgroundStyle: PlayerBackgroundStyle,
    dynamicCoverAccentEnabled: Boolean,
    currentQualityLabel: String,
    climaxModeEnabled: Boolean,
    accompanyModeEnabled: Boolean,
    accompanyProbing: Boolean,
    accompanySourceType: AccompanySourceType,
    playbackSpeed: Float,
    playbackPitch: Float,
    sleepTimerRemainingSec: Long,
    sleepPendingStopAtTrackEnd: Boolean,
    accentColor: Color,
    secondaryAccentColor: Color,
    targetPrimaryRoles: CoverColorRoles,
    targetPanelPalette: PlayerMoreControlSheetPalette,
    sheetScope: ConceptOverlaySheetScope,
    dismissThen: (keepSharedScrim: Boolean, actionAfterHide: () -> Unit) -> Unit,
    onSelectCoverStyle: (CoverStyle) -> Unit,
    onSelectPlayerBackgroundStyle: (PlayerBackgroundStyle) -> Unit,
    onSetDynamicCoverAccentEnabled: (Boolean) -> Unit,
    onToggleClimaxMode: () -> Unit,
    onToggleAccompanyMode: () -> Unit,
    onOpenSpeedPitch: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onOpenQualitySelect: () -> Unit,
    onOpenSongDetail: () -> Unit,
    onOpenArtist: () -> Unit,
    onOpenAlbum: () -> Unit,
    onDownloadSong: () -> Unit
) {
    val isEn = com.concept.music.util.LocalIsEnglishUi.current
    val reducedMotion = LocalReducedMotionEnabled.current
    val roles = rememberAnimatedCoverColorRoles(
        targetSeedColor = accentColor,
        isDark = isDark,
        baseSurfaceColor = sheetBg,
        durationMs = 480
    )
    val secondaryRoles = rememberAnimatedCoverColorRoles(
        targetSeedColor = secondaryAccentColor,
        isDark = isDark,
        baseSurfaceColor = sheetBg,
        durationMs = 480
    )
    val palette = remember(isDark, sheetBg, textPrimary, roles, secondaryRoles) {
        resolvePlayerMoreControlSheetPalette(
            isDark = isDark,
            baseBg = sheetBg,
            onSurfaceColor = textPrimary,
            primaryRoles = roles,
            secondaryRoles = secondaryRoles
        )
    }
    val tileBg = palette.groupCardBg
    val innerSlotBg = palette.innerSlotBg

    val toggleBgColor by rememberOklabAnimatedColorState(
        targetColor = if (dynamicCoverAccentEnabled) targetPrimaryRoles.primaryContainer else targetPanelPalette.innerSlotBg,
        durationMs = 480,
        label = "moreSheetDynamicToggleBg"
    )
    val toggleDotColor by rememberOklabAnimatedColorState(
        targetColor = if (dynamicCoverAccentEnabled) targetPrimaryRoles.onPrimaryContainer else textSecondary,
        durationMs = 480,
        label = "moreSheetDynamicToggleDot"
    )
    val toggleTextColor by rememberOklabAnimatedColorState(
        targetColor = if (dynamicCoverAccentEnabled) targetPrimaryRoles.onPrimaryContainer else textSecondary,
        durationMs = 480,
        label = "moreSheetDynamicToggleText"
    )
    val toggleDotPulse = remember { Animatable(1f) }
    var hasSyncedDynamicToggle by remember { mutableStateOf(false) }
    LaunchedEffect(dynamicCoverAccentEnabled, reducedMotion) {
        if (!hasSyncedDynamicToggle) {
            hasSyncedDynamicToggle = true
            return@LaunchedEffect
        }
        if (reducedMotion) {
            toggleDotPulse.snapTo(1f)
        } else {
            toggleDotPulse.snapTo(if (dynamicCoverAccentEnabled) 1.32f else 0.76f)
            toggleDotPulse.animateTo(
                targetValue = 1f,
                animationSpec = ConceptMotion.expressiveSpring(
                    visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
                )
            )
        }
    }

    with(sheetScope) {
            CompositionLocalProvider(LocalContentColor provides textPrimary) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 4.dp)
                        .then(if (!isLandscape) Modifier.navigationBarsPadding() else Modifier)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (!isLandscape) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .sheetVerticalDragGesture()
                                .padding(top = 8.dp, bottom = 2.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(40.dp)
                                    .height(4.dp)
                                    .sheetDragHandleExpand()
                                    .clip(CircleShape)
                                    .background(palette.dragHandleColor)
                            )
                        }
                    } else {
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                // 1. 顶部一体化曲目名片 + 「歌手主页」「专辑详情」双快捷入口
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = tileBg,
                    contentColor = textPrimary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .sheetStaggeredSection(order = 0, offsetYDp = 12.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .sheetHeaderIconBloom(rotateFromDeg = 0f, scaleFrom = 0.88f, offsetYDp = 3.dp)
                                    .clip(RoundedCornerShape(13.dp))
                                    .background(roles.secondaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                if (song.coverUrl.isNotBlank()) {
                                    AsyncImage(
                                        model = rememberOptimizedAsyncImageModel(rawUrl = song.coverUrl, sizePx = 156, targetCdnSize = "150"),
                                        contentDescription = song.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                } else {
                                    Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = roles.onSecondaryContainer)
                                }
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = song.title,
                                    color = textPrimary,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 15.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${song.artist} · ${resolvedAlbumName.ifBlank { if (isEn) "Unknown Album" else "未知专辑" }}",
                                    color = textSecondary,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            // 右侧快捷查看歌曲技术参数胶囊（无边框线，采用色阶容器分离）
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = roles.secondaryContainer,
                                modifier = Modifier
                                    .softCardClickable(
                                        shape = RoundedCornerShape(10.dp),
                                        onClick = { dismissThen(true, onOpenSongDetail) }
                                    )
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Info,
                                        contentDescription = if (isEn) "Details" else "音频参数",
                                        tint = roles.onSecondaryContainer,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = if (isEn) "Info" else "音频详情",
                                        color = roles.onSecondaryContainer,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        // 歌手主页 & 专辑详情 双快捷入口卡片
                        val moreArtistList = remember(song.artist) { parseSongArtistNames(song.artist) }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = innerSlotBg,
                                modifier = Modifier
                                    .weight(1f)
                                    .softCardClickable(
                                        shape = RoundedCornerShape(14.dp),
                                        onClick = { dismissThen(moreArtistList.size >= 2, onOpenArtist) }
                                    )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 11.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = roles.secondaryContainer,
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Rounded.PersonSearch,
                                                contentDescription = "歌手主页",
                                                tint = roles.onSecondaryContainer,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (isEn) {
                                                if (moreArtistList.size >= 2) "Artists (${moreArtistList.size})" else "Artist"
                                            } else {
                                                if (moreArtistList.size >= 2) "歌手主页 (${moreArtistList.size}位)" else "歌手主页"
                                            },
                                            color = roles.primary,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = if (moreArtistList.size >= 2) moreArtistList.joinToString(" / ") else song.artist.ifBlank { if (isEn) "Unknown Artist" else "未知歌手" },
                                            color = textPrimary,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.Rounded.ChevronRight,
                                        contentDescription = null,
                                        tint = palette.chevronTint,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = innerSlotBg,
                                modifier = Modifier
                                    .weight(1f)
                                    .softCardClickable(
                                        shape = RoundedCornerShape(14.dp),
                                        onClick = { dismissThen(false, onOpenAlbum) }
                                    )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 11.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = roles.secondaryContainer,
                                        modifier = Modifier.size(30.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Rounded.Album,
                                                contentDescription = "专辑详情",
                                                tint = roles.onSecondaryContainer,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = if (isEn) "Album" else "所属专辑",
                                            color = roles.primary,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = resolvedAlbumName.ifBlank { if (isEn) "Unknown Album" else "未知专辑" },
                                            color = textPrimary,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.Rounded.ChevronRight,
                                        contentDescription = null,
                                        tint = palette.chevronTint,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // 2. 播放控制与声学工具矩阵（置顶高频操作；3×2 均衡矩阵，保留纯云端官方三层 KTV 伴奏）
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .sheetStaggeredSection(order = 1, offsetYDp = 13.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = if (isEn) "Playback & Audio" else "声学与播放工具",
                            color = palette.sectionLabelColor,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold
                        )

                        // Row 1: 副歌速刷 + 云端官方 KTV 伴奏 + 音质规格
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            BentoControlTile(
                                icon = Icons.Rounded.Whatshot,
                                title = if (isEn) "Chorus" else "副歌速刷",
                                subtitle = if (isEn) {
                                    if (climaxModeEnabled) "On" else "30s Preview"
                                } else {
                                    if (climaxModeEnabled) "高潮连播中" else "30秒精华"
                                },
                                active = climaxModeEnabled,
                                activeColor = VipGold,
                                inactiveBg = tileBg,
                                inactiveIconTint = palette.inactiveTileIconTint,
                                onClick = onToggleClimaxMode,
                                modifier = Modifier.weight(1f)
                            )
                            val cloudAccSubtitle = when {
                                accompanyProbing -> if (isEn) "Matching..." else "匹配伴奏中..."
                                accompanyModeEnabled -> when (accompanySourceType) {
                                    AccompanySourceType.MAGIC_MULTITRACK -> if (isEn) "AI Multi-Track" else "AI 多轨伴奏"
                                    AccompanySourceType.OFFICIAL_CATALOG -> if (isEn) "Official Inst." else "官方高品伴奏"
                                    AccompanySourceType.KTV_SING_POOL -> if (isEn) "KTV Studio" else "KTV 原版伴奏"
                                    AccompanySourceType.NONE -> if (isEn) "Active" else "云端伴奏中"
                                }
                                else -> if (isEn) "Cloud Official" else "云端官方伴奏"
                            }
                            BentoControlTile(
                                icon = Icons.Rounded.Mic,
                                title = if (isEn) "KTV Inst." else "KTV 伴奏",
                                subtitle = cloudAccSubtitle,
                                active = accompanyModeEnabled || accompanyProbing,
                                activeColor = accentColor,
                                resolvedRoles = roles,
                                inactiveBg = tileBg,
                                inactiveIconTint = palette.inactiveTileIconTint,
                                onClick = onToggleAccompanyMode,
                                modifier = Modifier.weight(1f)
                            )
                            val displayQualityLabel = if (isEn) {
                                when {
                                    currentQualityLabel.contains("Hi-Res", ignoreCase = true) -> "Hi-Res"
                                    currentQualityLabel.contains("SQ", ignoreCase = true) || currentQualityLabel.contains("无损") -> "Lossless"
                                    currentQualityLabel.contains("HQ", ignoreCase = true) || currentQualityLabel.contains("高品") -> "High"
                                    currentQualityLabel.contains("标准") -> "Standard"
                                    else -> currentQualityLabel
                                }
                            } else currentQualityLabel
                            BentoControlTile(
                                icon = Icons.Rounded.HighQuality,
                                title = if (isEn) "Quality" else "音质规格",
                                subtitle = displayQualityLabel,
                                active = true,
                                activeColor = accentColor,
                                resolvedRoles = roles,
                                inactiveBg = tileBg,
                                inactiveIconTint = palette.inactiveTileIconTint,
                                onClick = { dismissThen(true, onOpenQualitySelect) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    // Row 2: 倍速与变调 + 睡眠定时 + 下载歌曲
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .sheetStaggeredSection(order = 2, offsetYDp = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val speedPitchActive = abs(playbackSpeed - 1.0f) > 0.01f || abs(playbackPitch - 1.0f) > 0.01f
                        val speedPitchSubtitle = if (isEn) {
                            when {
                                abs(playbackPitch - 1.0f) > 0.01f && abs(playbackSpeed - 1.0f) > 0.01f ->
                                    String.format(Locale.getDefault(), "%.2fx · P%.2f", playbackSpeed, playbackPitch)
                                abs(playbackPitch - 1.0f) > 0.01f ->
                                    String.format(Locale.getDefault(), "Pitch %.2fx", playbackPitch)
                                else -> String.format(Locale.getDefault(), "%.2fx", playbackSpeed)
                            }
                        } else {
                            when {
                                abs(playbackPitch - 1.0f) > 0.01f && abs(playbackSpeed - 1.0f) > 0.01f ->
                                    String.format(Locale.getDefault(), "%.2fx·调%.2f", playbackSpeed, playbackPitch)
                                abs(playbackPitch - 1.0f) > 0.01f ->
                                    String.format(Locale.getDefault(), "音调 %.2fx", playbackPitch)
                                else -> String.format(Locale.getDefault(), "%.2fx 播放", playbackSpeed)
                            }
                        }
                        BentoControlTile(
                            icon = Icons.Rounded.Speed,
                            title = if (isEn) "Speed" else "倍速与变调",
                            subtitle = speedPitchSubtitle,
                            active = speedPitchActive,
                            activeColor = accentColor,
                            resolvedRoles = roles,
                            inactiveBg = tileBg,
                            inactiveIconTint = palette.inactiveTileIconTint,
                            onClick = { dismissThen(true, onOpenSpeedPitch) },
                            modifier = Modifier.weight(1f)
                        )
                        val sleepActive = sleepTimerRemainingSec > 0L || sleepPendingStopAtTrackEnd
                        val sleepDesc = when {
                            sleepTimerRemainingSec > 0L -> formatDialogDuration(sleepTimerRemainingSec * 1000L)
                            sleepPendingStopAtTrackEnd -> if (isEn) "End of track" else "播完本首停"
                            else -> if (isEn) "Off" else "定时关闭"
                        }
                        BentoControlTile(
                            icon = Icons.Rounded.Bedtime,
                            title = if (isEn) "Sleep Timer" else "睡眠定时",
                            subtitle = sleepDesc,
                            active = sleepActive,
                            activeColor = accentColor,
                            resolvedRoles = roles,
                            inactiveBg = tileBg,
                            inactiveIconTint = palette.inactiveTileIconTint,
                            onClick = { dismissThen(true, onOpenSleepTimer) },
                            modifier = Modifier.weight(1f)
                        )
                        val permState by com.concept.music.service.AppPermissionManager.state.collectAsStateWithLifecycle()
                        if (permState.musicDownloadEnabled) {
                            BentoControlTile(
                                icon = Icons.Rounded.Download,
                                title = if (isEn) "Download" else "下载歌曲",
                                subtitle = if (isEn) "Offline" else "保存至本地",
                                active = false,
                                activeColor = accentColor,
                                resolvedRoles = roles,
                                inactiveBg = tileBg,
                                inactiveIconTint = palette.inactiveTileIconTint,
                                onClick = { dismissThen(true, onDownloadSong) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                // 3. 整合式视觉舞台控制台（封面样式 + 智能取色 + 4款背景效果，无边框线，采用 13 级色阶角色分离）
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = tileBg,
                    contentColor = textPrimary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .sheetStaggeredSection(order = 3, offsetYDp = 15.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Palette,
                                    contentDescription = null,
                                    tint = roles.primary,
                                    modifier = Modifier
                                        .size(16.dp)
                                        .sheetHeaderIconBloom(rotateFromDeg = -14f, scaleFrom = 0.80f, offsetYDp = 3.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (isEn) "Cover Style" else "封面样式与智能取色",
                                    color = textPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            // 紧凑型智能取色开关胶囊（无边框线，采用色阶容器分离；容器色 / 圆点色 / 文案色 480ms OKLab 同步丝滑过渡）
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = toggleBgColor,
                                modifier = Modifier
                                    .softCardClickable(shape = RoundedCornerShape(10.dp)) {
                                        onSetDynamicCoverAccentEnabled(!dynamicCoverAccentEnabled)
                                    }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(7.dp)
                                            .graphicsLayer {
                                                val s = toggleDotPulse.value
                                                scaleX = s
                                                scaleY = s
                                            }
                                            .clip(CircleShape)
                                            .background(toggleDotColor)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    AnimatedContent(
                                        targetState = dynamicCoverAccentEnabled,
                                        transitionSpec = {
                                            fadeIn(tween(durationMillis = 220, easing = FastOutSlowInEasing))
                                                .togetherWith(fadeOut(tween(durationMillis = 160, easing = FastOutSlowInEasing)))
                                        },
                                        label = "dynamicAccentToggleLabel"
                                    ) { enabled ->
                                        Text(
                                            text = if (isEn) {
                                                if (enabled) "Dynamic: On" else "Dynamic: Off"
                                            } else {
                                                if (enabled) "智能取色 · 已开启" else "智能取色 · 已关闭"
                                            },
                                            color = toggleTextColor,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        // 三款封面样式切换（无描边，色阶容器分离 + 平滑选中微动效）
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CoverStyle.entries.forEach { style ->
                                val selected = coverStyle == style
                                val icon = when (style) {
                                    CoverStyle.VINYL -> Icons.Rounded.Album
                                    CoverStyle.SQUARE -> Icons.Rounded.CropSquare
                                    CoverStyle.IMMERSIVE -> Icons.Rounded.Gradient
                                }
                                val styleLabel = if (isEn) {
                                    when (style) {
                                        CoverStyle.VINYL -> "Vinyl"
                                        CoverStyle.SQUARE -> "Square"
                                        CoverStyle.IMMERSIVE -> "Immersive"
                                    }
                                } else style.label
                                val desc = when (style) {
                                    CoverStyle.VINYL -> "拟真唱盘旋转"
                                    CoverStyle.SQUARE -> "静态圆角方图"
                                    CoverStyle.IMMERSIVE -> "全屏氛围融合"
                                }
                                val styleBgColor by animateColorAsState(
                                    targetValue = if (selected) roles.primaryContainer else innerSlotBg,
                                    animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                                    label = "coverStyleBg_${style.name}"
                                )
                                val styleIconScale = animateFloatAsState(
                                    targetValue = if (selected && !reducedMotion) 1.09f else 1f,
                                    animationSpec = ConceptMotion.expressiveSpring(
                                        visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
                                    ),
                                    label = "coverStyleIconScale_${style.name}"
                                )
                                val styleIconRotation = animateFloatAsState(
                                    targetValue = if (selected && !reducedMotion && style == CoverStyle.VINYL) 24f else 0f,
                                    animationSpec = ConceptMotion.expressiveSpring(
                                        visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
                                    ),
                                    label = "coverStyleIconRot_${style.name}"
                                )
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = styleBgColor,
                                    modifier = Modifier
                                        .weight(1f)
                                        .softCardClickable(shape = RoundedCornerShape(14.dp)) {
                                            onSelectCoverStyle(style)
                                        }
                                ) {
                                    Column(
                                        modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Icon(
                                            imageVector = icon,
                                            contentDescription = styleLabel,
                                            tint = if (selected) roles.onPrimaryContainer else textSecondary,
                                            modifier = Modifier
                                                .size(19.dp)
                                                .graphicsLayer {
                                                    val s = styleIconScale.value
                                                    scaleX = s
                                                    scaleY = s
                                                    rotationZ = styleIconRotation.value
                                                }
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = styleLabel,
                                            color = if (selected) roles.onPrimaryContainer else textPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (!isEn) {
                                            Text(
                                                text = desc,
                                                color = if (selected) roles.onPrimaryContainerSubtle else textSecondary,
                                                fontSize = 9.5.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // 「沉浸渐变」封面自带全屏融色氛围背景，与背景动效互斥：
                        // 使用单容器平滑高度形变切换 (`ConceptSmoothHeightSwap`)，消除双 AnimatedVisibility 打架与末帧间距跳动
                        val showBgEffectPicker = coverStyle != CoverStyle.IMMERSIVE
                        com.concept.music.ui.theme.ConceptSmoothHeightSwap(
                            showPrimary = showBgEffectPicker,
                            hasSecondaryContent = !isEn,
                            modifier = Modifier.fillMaxWidth(),
                            primaryContent = {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    HorizontalDivider(color = palette.dividerColor)

                                    Text(
                                        text = if (isEn) "Background" else "播放页背景动效",
                                        color = palette.sectionLabelColor,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        PlayerBackgroundStyle.entries.forEach { bgStyle ->
                                            val selected = playerBackgroundStyle == bgStyle
                                            val bgLabel = if (isEn) {
                                                when (bgStyle) {
                                                    PlayerBackgroundStyle.COVER_BLUR -> "Cover Blur"
                                                    PlayerBackgroundStyle.FLUID_AURORA -> "Aurora"
                                                    PlayerBackgroundStyle.RHYTHM_HALO -> "Rhythm Halo"
                                                    PlayerBackgroundStyle.STARLIGHT_NEBULA -> "Starlight"
                                                }
                                            } else bgStyle.label
                                            val bgCardColor by animateColorAsState(
                                                targetValue = if (selected) roles.primaryContainer else innerSlotBg,
                                                animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
                                                label = "bgStyleCardBg_${bgStyle.name}"
                                            )
                                            val dotProgress = animateFloatAsState(
                                                targetValue = if (selected) 1f else 0f,
                                                animationSpec = if (reducedMotion) {
                                                    tween(durationMillis = 90)
                                                } else {
                                                    ConceptMotion.expressiveSpring(
                                                        visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
                                                    )
                                                },
                                                label = "bgStyleDot_${bgStyle.name}"
                                            )
                                            Surface(
                                                shape = RoundedCornerShape(14.dp),
                                                color = bgCardColor,
                                                modifier = Modifier
                                                    .width(if (isEn) 108.dp else 106.dp)
                                                    .softCardClickable(shape = RoundedCornerShape(14.dp)) {
                                                        onSelectPlayerBackgroundStyle(bgStyle)
                                                    }
                                            ) {
                                                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp)) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Text(
                                                            text = bgLabel,
                                                            color = if (selected) roles.onPrimaryContainer else textPrimary,
                                                            fontSize = 12.sp,
                                                            fontWeight = FontWeight.ExtraBold,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        Box(
                                                            modifier = Modifier
                                                                .size(6.dp)
                                                                .graphicsLayer {
                                                                    val p = dotProgress.value.coerceIn(0f, 1.15f)
                                                                    scaleX = p
                                                                    scaleY = p
                                                                    alpha = p.coerceIn(0f, 1f)
                                                                    compositingStrategy = CompositingStrategy.ModulateAlpha
                                                                }
                                                                .clip(CircleShape)
                                                                .background(roles.onPrimaryContainer)
                                                        )
                                                    }
                                                    if (!isEn) {
                                                        Spacer(modifier = Modifier.height(2.dp))
                                                        Text(
                                                            text = bgStyle.subtitle,
                                                            color = if (selected) roles.onPrimaryContainerSubtle else textSecondary,
                                                            fontSize = 9.5.sp,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            },
                            secondaryContent = {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(innerSlotBg)
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.AutoAwesome,
                                            contentDescription = null,
                                            tint = palette.hintIconTint,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Text(
                                            text = "沉浸渐变自带封面融色背景，切回黑胶或方形可自定义背景动效",
                                            color = textSecondary,
                                            fontSize = 11.sp,
                                            maxLines = 2
                                        )
                                    }
                                }
                            }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(if (isLandscape) 12.dp else 6.dp))
                }
            }
    }
}

@Composable
internal fun BentoControlTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    active: Boolean,
    activeColor: Color = ConceptPrimary,
    inactiveBg: Color = conceptElevatedSurfaceColor(),
    inactiveIconTint: Color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.82f),
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    resolvedRoles: CoverColorRoles? = null
) {
    val textPrimary = MaterialTheme.colorScheme.onSurface
    val textSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val isDark = isConceptDarkTheme()
    val reducedMotion = LocalReducedMotionEnabled.current
    val sheetBg = conceptSheetContainerColor()
    val roles = resolvedRoles ?: rememberAnimatedCoverColorRoles(
        targetSeedColor = activeColor,
        isDark = isDark,
        baseSurfaceColor = sheetBg,
        durationMs = 480
    )
    val animatedContainerColor by animateColorAsState(
        targetValue = if (active) roles.primaryContainer else inactiveBg,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "bentoTileBg"
    )
    val animatedIconTint by animateColorAsState(
        targetValue = if (active) roles.onPrimaryContainer else inactiveIconTint,
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "bentoTileIconTint"
    )
    val iconPulse = remember { Animatable(1f) }
    val iconTilt = remember { Animatable(0f) }
    var hasInitializedActive by remember { mutableStateOf(false) }
    LaunchedEffect(active, reducedMotion) {
        if (!hasInitializedActive) {
            hasInitializedActive = true
            return@LaunchedEffect
        }
        if (reducedMotion) {
            iconPulse.snapTo(1f)
            iconTilt.snapTo(0f)
        } else {
            iconPulse.snapTo(if (active) 1.16f else 0.88f)
            iconTilt.snapTo(if (active) -7f else 5f)
            coroutineScope {
                launch {
                    iconPulse.animateTo(
                        targetValue = 1f,
                        animationSpec = ConceptMotion.expressiveSpring(
                            visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
                        )
                    )
                }
                launch {
                    iconTilt.animateTo(
                        targetValue = 0f,
                        animationSpec = ConceptMotion.expressiveSpring(
                            visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
                        )
                    )
                }
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = animatedContainerColor,
        contentColor = textPrimary,
        modifier = modifier
            .softCardClickable(shape = RoundedCornerShape(16.dp), onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = animatedIconTint,
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer {
                        val s = iconPulse.value
                        scaleX = s
                        scaleY = s
                        rotationZ = iconTilt.value
                    }
            )
            val isEnTile = com.concept.music.util.LocalIsEnglishUi.current
            Text(
                text = title,
                color = if (active) roles.onPrimaryContainer else textPrimary,
                fontSize = 12.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.Bold,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                maxLines = if (isEnTile) 2 else 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = if (active) roles.onPrimaryContainerSubtle else textSecondary,
                fontSize = 10.sp,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
