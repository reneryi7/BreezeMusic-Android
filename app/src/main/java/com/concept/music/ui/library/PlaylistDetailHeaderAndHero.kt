package com.concept.music.ui.library

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Comment
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.*
import com.concept.music.ui.components.DETAIL_HERO_COVER_CORNER
import com.concept.music.ui.components.DetailExpandableInlineSearchBar
import com.concept.music.ui.components.DetailPrimaryPlayAllPill
import com.concept.music.ui.components.DetailSecondaryActionPill
import com.concept.music.ui.components.formatCompactBadgeCount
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.concept.music.data.model.Playlist
import com.concept.music.data.repository.PlaylistCoverOverrideRepository
import com.concept.music.ui.components.ConceptAnchoredPopup
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptMintAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptPrimaryDark
import com.concept.music.ui.theme.conceptCyanAccentColor
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
internal fun PlaylistToolbarSection(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    searchExpanded: Boolean,
    onSearchExpandedChange: (Boolean) -> Unit,
    sortMode: PlaylistSortMode,
    onSortModeChange: (PlaylistSortMode) -> Unit,
    totalSongCount: Int,
    filteredSongCount: Int,
    totalDurationLabel: String = "",
    canCustomSortTracks: Boolean,
    isPureLocalPlaylist: Boolean = false,
    onEnterCustomSort: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val isEn = com.concept.music.util.LocalIsEnglishUi.current
            val summaryText = when {
                searchQuery.isNotBlank() -> if (isEn) "$filteredSongCount / $totalSongCount tracks" else "找到 $filteredSongCount / $totalSongCount 首"
                totalSongCount > 0 && totalDurationLabel.isNotEmpty() ->
                    if (isEn) "$totalSongCount tracks · $totalDurationLabel" else "共 $totalSongCount 首 · $totalDurationLabel"
                totalSongCount > 0 -> if (isEn) "$totalSongCount tracks" else "共 $totalSongCount 首曲目"
                else -> ""
            }
            Text(
                text = summaryText,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(end = 8.dp)
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val searchActive = searchExpanded || searchQuery.isNotBlank()
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (searchActive) ConceptPrimary.copy(alpha = 0.14f) else conceptFloatingCardColor(),
                    modifier = Modifier
                        .height(32.dp)
                        .softCardClickable(shape = RoundedCornerShape(12.dp)) {
                            if (searchExpanded) {
                                onSearchQueryChange("")
                                onSearchExpandedChange(false)
                            } else {
                                onSearchExpandedChange(true)
                            }
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = "搜索歌单内歌曲",
                            tint = if (searchActive) ConceptPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.5.dp)
                        )
                        Text(
                            text = if (isEn) "Search" else "搜索",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (searchActive) ConceptPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }

                PlaylistSortPopupButton(
                    sortMode = sortMode,
                    onSortModeChange = onSortModeChange,
                    canCustomSortTracks = canCustomSortTracks,
                    isPureLocalPlaylist = isPureLocalPlaylist,
                    onEnterCustomSort = onEnterCustomSort
                )
            }
        }

        DetailExpandableInlineSearchBar(
            visible = searchExpanded,
            query = searchQuery,
            placeholder = com.concept.music.util.breezeText("搜索歌单内歌曲 / 歌手 / 专辑...", "Search in playlist..."),
            onQueryChange = onSearchQueryChange,
            onCollapse = {
                onSearchQueryChange("")
                onSearchExpandedChange(false)
            }
        )
    }
}

private fun PlaylistSortMode.menuIcon() = when (this) {
    PlaylistSortMode.DEFAULT -> Icons.AutoMirrored.Rounded.Sort
    PlaylistSortMode.ADDED_NEWEST -> Icons.Rounded.Schedule
    PlaylistSortMode.ADDED_OLDEST -> Icons.Rounded.History
    PlaylistSortMode.TITLE_AZ -> Icons.Rounded.SortByAlpha
    PlaylistSortMode.ARTIST_AZ -> Icons.Rounded.Person
    PlaylistSortMode.DURATION_DESC -> Icons.Rounded.Timer
}

/**
 * 右侧无框纯色排序按钮 + 丝滑灵动锚点小窗：
 * - 无外框纯色质感按钮，默认显示「默认排序」，切换后以轻盈垂直淡入动画更新当前标签；
 * - 点击以 `ConceptMotion.floatingPopupSpring()` 从按钮右上角锚点弹性绽放，竖向呈现全部 6 种排序；
 * - 弹窗内配备流体滑动高亮胶囊与弹性勾选动效，点击后先完成约 220ms 选中过渡动画再柔顺收拢，绝不瞬间切换；
 * - 针对「我喜欢」与自建歌单，在底部以极细分隔线统一收纳「自定义默认排序」入口。
 */
@Composable
private fun PlaylistSortPopupButton(
    sortMode: PlaylistSortMode,
    onSortModeChange: (PlaylistSortMode) -> Unit,
    canCustomSortTracks: Boolean,
    isPureLocalPlaylist: Boolean = false,
    onEnterCustomSort: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val cyanAccent = conceptCyanAccentColor()

    var showPopup by remember { mutableStateOf(false) }
    var isClosing by remember { mutableStateOf(false) }
    var isSelectingTransition by remember { mutableStateOf(false) }
    var displaySelectedMode by remember { mutableStateOf(sortMode) }

    LaunchedEffect(sortMode, showPopup) {
        if (showPopup) {
            isSelectingTransition = false
        }
        if (!showPopup) {
            displaySelectedMode = sortMode
            isSelectingTransition = false
        }
    }

    val isExpanded = showPopup && !isClosing
    val arrowRotation by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = ConceptMotion.expressiveSpring(),
        label = "playlistSortArrowRotate"
    )
    val isAccentActive = sortMode != PlaylistSortMode.DEFAULT || isExpanded
    val buttonBgColor by animateColorAsState(
        targetValue = if (isAccentActive) ConceptPrimary.copy(alpha = 0.14f) else conceptFloatingCardColor(),
        animationSpec = tween(220),
        label = "playlistSortBtnBg"
    )
    val buttonContentColor by animateColorAsState(
        targetValue = if (isAccentActive) ConceptPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(220),
        label = "playlistSortBtnFg"
    )

    Box(contentAlignment = Alignment.CenterEnd) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = buttonBgColor,
            shadowElevation = 0.dp,
            modifier = Modifier
                .height(32.dp)
                .softCardClickable(shape = RoundedCornerShape(12.dp)) {
                    showPopup = !showPopup
                }
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Sort,
                    contentDescription = "切换排序方式",
                    tint = buttonContentColor,
                    modifier = Modifier.size(14.5.dp)
                )
                val isEnSort = com.concept.music.util.LocalIsEnglishUi.current
                val sortDisplayLabel = if (isEnSort) {
                    when (sortMode) {
                        PlaylistSortMode.DEFAULT -> "Default"
                        PlaylistSortMode.ADDED_NEWEST -> "Newest"
                        PlaylistSortMode.ADDED_OLDEST -> "Oldest"
                        PlaylistSortMode.TITLE_AZ -> "Title A-Z"
                        PlaylistSortMode.ARTIST_AZ -> "Artist A-Z"
                        PlaylistSortMode.DURATION_DESC -> "Duration"
                    }
                } else sortMode.label
                AnimatedContent(
                    targetState = sortDisplayLabel,
                    transitionSpec = {
                        (fadeIn(tween(180)) + slideInVertically(tween(200)) { it / 3 }) togetherWith
                            (fadeOut(tween(130)) + slideOutVertically(tween(160)) { -it / 3 })
                    },
                    label = "playlistSortBtnLabel"
                ) { label ->
                    Text(
                        text = label,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = buttonContentColor,
                        maxLines = 1
                    )
                }
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = null,
                    tint = buttonContentColor,
                    modifier = Modifier
                        .size(16.dp)
                        .graphicsLayer { rotationZ = arrowRotation }
                )
            }
        }

        ConceptAnchoredPopup(
            expanded = showPopup,
            onDismissRequest = {
                showPopup = false
                isSelectingTransition = false
            },
            width = if (canCustomSortTracks) 168.dp else 148.dp,
            alignment = Alignment.TopEnd,
            anchorOffsetY = 38.dp,
            transformOrigin = TransformOrigin(0.90f, 0.04f),
            cornerRadius = 18.dp,
            onClosingStateChanged = { isClosing = it }
        ) { requestAnimatedDismiss ->
            val modes = PlaylistSortMode.entries
            val rowHeight = 40.dp
            val selectedIdx = modes.indexOf(displaySelectedMode).coerceAtLeast(0)
            val highlightOffsetY by animateDpAsState(
                targetValue = rowHeight * selectedIdx,
                animationSpec = ConceptMotion.expressiveSpring(),
                label = "playlistSortHighlightSlide"
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp)
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    // 底层流体滑动高亮胶囊：选中切换时弹簧顺滑滑至目标行
                    Box(
                        modifier = Modifier
                            .offset(y = highlightOffsetY)
                            .fillMaxWidth()
                            .height(rowHeight)
                            .clip(RoundedCornerShape(12.dp))
                            .background(ConceptPrimary.copy(alpha = 0.14f))
                    )

                    Column(modifier = Modifier.fillMaxWidth()) {
                        modes.forEach { mode ->
                            val isSelected = mode == displaySelectedMode
                            val itemColor by animateColorAsState(
                                targetValue = if (isSelected) ConceptPrimary else MaterialTheme.colorScheme.onSurface,
                                animationSpec = tween(180),
                                label = "sortOptionColor_${mode.name}"
                            )
                            val iconTint by animateColorAsState(
                                targetValue = if (isSelected) ConceptPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                animationSpec = tween(180),
                                label = "sortOptionIcon_${mode.name}"
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(rowHeight)
                                    .clip(RoundedCornerShape(12.dp))
                                    .softClickable(
                                        enabled = !isClosing && !isSelectingTransition,
                                        pressScale = 0.97f
                                    ) {
                                        if (isSelectingTransition || isClosing) return@softClickable
                                        isSelectingTransition = true
                                        val changed = mode != displaySelectedMode
                                        if (changed) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            displaySelectedMode = mode
                                            onSortModeChange(mode)
                                        }
                                        scope.launch {
                                            delay(if (changed) 145L else 45L)
                                            requestAnimatedDismiss(null)
                                        }
                                    }
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = mode.menuIcon(),
                                    contentDescription = null,
                                    tint = iconTint,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = mode.label,
                                    fontSize = 13.sp,
                                    fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Medium,
                                    color = itemColor,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                AnimatedVisibility(
                                    visible = isSelected,
                                    enter = scaleIn(
                                        initialScale = 0.45f,
                                        animationSpec = ConceptMotion.expressiveSpring()
                                    ) + fadeIn(tween(150)),
                                    exit = scaleOut(
                                        targetScale = 0.55f,
                                        animationSpec = tween(110)
                                    ) + fadeOut(tween(100))
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = "当前已选",
                                        tint = ConceptPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                if (canCustomSortTracks) {
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp),
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(cyanAccent.copy(alpha = 0.10f))
                            .softClickable(
                                enabled = !isClosing && !isSelectingTransition,
                                pressScale = 0.97f
                            ) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                requestAnimatedDismiss { onEnterCustomSort() }
                            }
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SwapVert,
                            contentDescription = "自定义默认排序",
                            tint = cyanAccent,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "自定义默认排序",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = cyanAccent,
                                maxLines = 1
                            )
                            Text(
                                text = if (isPureLocalPlaylist) "拖拽调整 · 本机保存" else "拖拽调整 · 同步云端",
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PlaylistSideHeroPane(
    playlist: Playlist?,
    effectiveCoverUrl: String,
    songCount: Int,
    totalDurationLabel: String = "",
    commentCount: Int = 0,
    isExternal: Boolean,
    isCustomCreated: Boolean = false,
    canEditCover: Boolean = false,
    isInlineReorderMode: Boolean = false,
    onPlayAll: () -> Unit,
    onShufflePlay: (() -> Unit)? = null,
    onQueueNextAll: (() -> Unit)? = null,
    onCommentsClick: (() -> Unit)? = null,
    onShareClick: (() -> Unit)? = null,
    onCollectClick: () -> Unit,
    onEditMetaClick: () -> Unit = {},
    onCoverClick: () -> Unit
) {
    val context = LocalContext.current
    val isLikedPlaylist = playlist?.id == "like" || playlist?.isLiked == true
    val isHistoryPlaylist = playlist?.id == "history"
    val accentColor = when {
        isLikedPlaylist -> ConceptCoralAccent
        isHistoryPlaylist -> ConceptMintAccent
        else -> ConceptPrimary
    }
    val gradientColors = when {
        isLikedPlaylist -> listOf(ConceptCoralAccent, Color(0xFFC2410C))
        isHistoryPlaylist -> listOf(ConceptMintAccent, ConceptPrimaryDark)
        else -> listOf(ConceptPrimary, ConceptPrimaryDark)
    }
    val localCoverFile = remember(effectiveCoverUrl) {
        PlaylistCoverOverrideRepository.resolveVerifiedManagedCoverFile(context, effectiveCoverUrl)
    }
    val localCoverRequest = remember(context, localCoverFile) {
        localCoverFile?.let { file ->
            coil.request.ImageRequest.Builder(context)
                .data(file)
                .size(280, 280)
                .precision(coil.size.Precision.INEXACT)
                .crossfade(false)
                .build()
        }
    }
    val heroBgBrush = remember(gradientColors) { Brush.linearGradient(colors = gradientColors) }
    val heroShadowDp = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) 14.dp else 0.dp

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = conceptFloatingCardColor(),
        modifier = Modifier
            .width(320.dp)
            .fillMaxHeight()
            .padding(bottom = 96.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .size(172.dp)
                    .then(if (heroShadowDp > 0.dp) Modifier.shadow(heroShadowDp, RoundedCornerShape(DETAIL_HERO_COVER_CORNER)) else Modifier)
                    .clip(RoundedCornerShape(DETAIL_HERO_COVER_CORNER))
                    .background(heroBgBrush)
                    .softCardClickable(
                        shape = RoundedCornerShape(DETAIL_HERO_COVER_CORNER),
                        enabled = effectiveCoverUrl.isNotBlank() || canEditCover,
                        onClick = onCoverClick
                    ),
                contentAlignment = Alignment.Center
            ) {
                val heroCoverModel = localCoverRequest ?: com.concept.music.ui.components.rememberOptimizedAsyncImageModel(
                    rawUrl = effectiveCoverUrl,
                    sizePx = 280,
                    targetCdnSize = "240"
                )
                if (heroCoverModel != null) {
                    AsyncImage(
                        model = heroCoverModel,
                        contentDescription = playlist?.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    val icon = when {
                        isLikedPlaylist -> Icons.Rounded.Favorite
                        isHistoryPlaylist -> Icons.Rounded.History
                        else -> Icons.Rounded.MusicNote
                    }
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(64.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Text(
                text = playlist?.title ?: "精选歌单",
                style = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 20.sp
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
            if (!playlist?.creatorName.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = playlist!!.creatorName,
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
            if (songCount > 0) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (totalDurationLabel.isNotEmpty()) "共 $songCount 首 · $totalDurationLabel" else "共 $songCount 首曲目",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = accentColor,
                        fontWeight = FontWeight.Bold
                    )
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            DetailPrimaryPlayAllPill(
                label = com.concept.music.util.breezeText("播放全部", "Play All"),
                accentColor = accentColor,
                enabled = songCount > 0 && !isInlineReorderMode,
                onClick = onPlayAll,
                modifier = Modifier.fillMaxWidth()
            )

            if (onShufflePlay != null || onQueueNextAll != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (onShufflePlay != null) {
                        DetailSecondaryActionPill(
                            icon = Icons.Rounded.Shuffle,
                            label = "随机",
                            enabled = songCount > 0 && !isInlineReorderMode,
                            onClick = onShufflePlay,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (onQueueNextAll != null) {
                        DetailSecondaryActionPill(
                            icon = Icons.AutoMirrored.Rounded.QueueMusic,
                            label = "插队",
                            enabled = songCount > 0 && !isInlineReorderMode,
                            onClick = onQueueNextAll,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            if (onCommentsClick != null || onShareClick != null) {
                Spacer(modifier = Modifier.height(8.dp))
                val cCompact = formatCompactBadgeCount(commentCount)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (onCommentsClick != null) {
                        DetailSecondaryActionPill(
                            icon = Icons.AutoMirrored.Rounded.Comment,
                            label = if (cCompact.isNotEmpty()) "评论 $cCompact" else "评论",
                            tint = accentColor,
                            containerColor = accentColor.copy(alpha = 0.13f),
                            enabled = !isInlineReorderMode,
                            onClick = onCommentsClick,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (onShareClick != null) {
                        DetailSecondaryActionPill(
                            icon = Icons.Rounded.Share,
                            label = "分享",
                            enabled = !isInlineReorderMode,
                            onClick = onShareClick,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            if (isCustomCreated) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = ConceptPrimary.copy(alpha = 0.12f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(38.dp)
                        .softCardClickable(
                            shape = RoundedCornerShape(16.dp),
                            enabled = !isInlineReorderMode,
                            onClick = onEditMetaClick
                        )
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Edit,
                            contentDescription = "编辑歌单信息",
                            tint = ConceptPrimary,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = com.concept.music.util.breezeText("编辑信息", "Edit"),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = ConceptPrimary
                        )
                    }
                }
            }

            if (isExternal && playlist != null) {
                Spacer(modifier = Modifier.height(10.dp))
                val isFavorite = playlist.isFavorite
                val favScale by androidx.compose.animation.core.animateFloatAsState(
                    targetValue = if (isFavorite) 1.02f else 1f,
                    animationSpec = com.concept.music.ui.theme.ConceptMotion.expressiveSpring(),
                    label = "sideHeroCollectScale"
                )
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (isFavorite) accentColor.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                        .graphicsLayer {
                            scaleX = favScale
                            scaleY = favScale
                        }
                        .softCardClickable(
                            shape = RoundedCornerShape(18.dp),
                            onClick = onCollectClick
                        )
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        Icon(
                            imageVector = if (isFavorite) Icons.Rounded.BookmarkAdded else Icons.Rounded.BookmarkAdd,
                            contentDescription = if (isFavorite) "已收藏（再次点击取消收藏）" else "收藏歌单",
                            tint = if (isFavorite) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isFavorite) com.concept.music.util.breezeText("已收藏", "Saved") else com.concept.music.util.breezeText("收藏", "Save"),
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (isFavorite) accentColor else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (!playlist?.description.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(16.dp))
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = playlist!!.description.trim(),
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.88f),
                        lineHeight = 20.sp
                    )
                )
            }
        }
    }
}

@Composable
internal fun PlaylistHeaderCard(
    playlist: Playlist?,
    effectiveCoverUrl: String = playlist?.coverUrl.orEmpty(),
    songCount: Int,
    commentCount: Int = 0,
    isExternal: Boolean = false,
    isCustomCreated: Boolean = false,
    canEditCover: Boolean = false,
    isInlineReorderMode: Boolean = false,
    onPlayAll: () -> Unit,
    onShufflePlay: (() -> Unit)? = null,
    onQueueNextAll: (() -> Unit)? = null,
    onCommentsClick: (() -> Unit)? = null,
    onShareClick: (() -> Unit)? = null,
    onCollectClick: () -> Unit = {},
    onEditMetaClick: () -> Unit = {},
    onCoverClick: () -> Unit = {}
) {
    val context = LocalContext.current
    var isDescExpanded by remember { mutableStateOf(false) }
    val isLikedPlaylist = playlist?.id == "like" || playlist?.isLiked == true
    val isHistoryPlaylist = playlist?.id == "history"
    val accentColor = when {
        isLikedPlaylist -> ConceptCoralAccent
        isHistoryPlaylist -> ConceptMintAccent
        else -> ConceptPrimary
    }
    val gradientColors = when {
        isLikedPlaylist -> listOf(ConceptCoralAccent, Color(0xFFC2410C))
        isHistoryPlaylist -> listOf(ConceptMintAccent, ConceptPrimaryDark)
        else -> listOf(ConceptPrimary, ConceptPrimaryDark)
    }
    val localCoverFile = remember(effectiveCoverUrl) {
        PlaylistCoverOverrideRepository.resolveVerifiedManagedCoverFile(context, effectiveCoverUrl)
    }
    val localCoverRequest = remember(context, localCoverFile) {
        localCoverFile?.let { file ->
            coil.request.ImageRequest.Builder(context)
                .data(file)
                .size(280, 280)
                .precision(coil.size.Precision.INEXACT)
                .crossfade(false)
                .build()
        }
    }
    val headerBgBrush = remember(gradientColors) { Brush.linearGradient(colors = gradientColors) }
    val headerShadowDp = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) 8.dp else 0.dp

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(100.dp)
                    .then(if (headerShadowDp > 0.dp) Modifier.shadow(headerShadowDp, RoundedCornerShape(20.dp)) else Modifier)
                    .clip(RoundedCornerShape(20.dp))
                    .background(headerBgBrush)
                    .softCardClickable(
                        shape = RoundedCornerShape(20.dp),
                        enabled = effectiveCoverUrl.isNotBlank() || canEditCover,
                        onClick = onCoverClick
                    ),
                contentAlignment = Alignment.Center
            ) {
                val heroCoverModel = localCoverRequest ?: com.concept.music.ui.components.rememberOptimizedAsyncImageModel(
                    rawUrl = effectiveCoverUrl,
                    sizePx = 280,
                    targetCdnSize = "240"
                )
                if (heroCoverModel != null) {
                    AsyncImage(
                        model = heroCoverModel,
                        contentDescription = playlist?.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    val icon = when {
                        isLikedPlaylist -> Icons.Rounded.Favorite
                        isHistoryPlaylist -> Icons.Rounded.History
                        else -> Icons.Rounded.MusicNote
                    }
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(42.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(18.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = playlist?.title ?: "精选歌单",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 20.sp
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (!playlist?.creatorName.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = playlist!!.creatorName,
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.5.sp
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (isCustomCreated) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = accentColor.copy(alpha = 0.13f),
                        modifier = Modifier.softCardClickable(
                            shape = RoundedCornerShape(10.dp),
                            enabled = !isInlineReorderMode,
                            onClick = onEditMetaClick
                        )
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = "编辑歌单信息",
                                tint = accentColor,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = com.concept.music.util.breezeText("编辑信息", "Edit"),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = accentColor
                            )
                        }
                    }
                }
            }
        }

        if (!playlist?.description.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(10.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .softClickable { isDescExpanded = !isDescExpanded }
            ) {
                Text(
                    text = playlist!!.description.trim(),
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.88f),
                        lineHeight = 19.sp
                    ),
                    maxLines = if (isDescExpanded) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (playlist.description.length > 45) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (isDescExpanded) "收起简介 ▲" else "展开完整歌单简介 ▼",
                        color = accentColor,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 统一规范轻操作坞：播放全部 + 随机 + 插队 + 收藏 + 评论（带实时总数）+ 分享
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            item(key = "pl_act_play") {
                DetailPrimaryPlayAllPill(
                    label = com.concept.music.util.breezeText("播放全部", "Play All"),
                    accentColor = accentColor,
                    enabled = songCount > 0 && !isInlineReorderMode,
                    onClick = onPlayAll
                )
            }
            if (onShufflePlay != null) {
                item(key = "pl_act_shuffle") {
                    DetailSecondaryActionPill(
                        icon = Icons.Rounded.Shuffle,
                        label = "随机",
                        enabled = songCount > 0 && !isInlineReorderMode,
                        onClick = onShufflePlay
                    )
                }
            }
            if (onQueueNextAll != null) {
                item(key = "pl_act_queue") {
                    DetailSecondaryActionPill(
                        icon = Icons.AutoMirrored.Rounded.QueueMusic,
                        label = "插队",
                        enabled = songCount > 0 && !isInlineReorderMode,
                        onClick = onQueueNextAll
                    )
                }
            }
            if (isExternal && playlist != null) {
                item(key = "pl_act_collect") {
                    val isFavorite = playlist.isFavorite
                    val favScale by androidx.compose.animation.core.animateFloatAsState(
                        targetValue = if (isFavorite) 1.03f else 1f,
                        animationSpec = com.concept.music.ui.theme.ConceptMotion.expressiveSpring(),
                        label = "headerCollectScale"
                    )
                    DetailSecondaryActionPill(
                        icon = if (isFavorite) Icons.Rounded.BookmarkAdded else Icons.Rounded.BookmarkAdd,
                        label = if (isFavorite) com.concept.music.util.breezeText("已收藏", "Saved") else com.concept.music.util.breezeText("收藏", "Save"),
                        tint = if (isFavorite) accentColor else MaterialTheme.colorScheme.onSurface,
                        containerColor = if (isFavorite) accentColor.copy(alpha = 0.16f) else com.concept.music.ui.theme.conceptElevatedSurfaceColor(),
                        enabled = !isInlineReorderMode,
                        onClick = onCollectClick,
                        modifier = Modifier.graphicsLayer {
                            scaleX = favScale
                            scaleY = favScale
                        }
                    )
                }
            }
            if (onCommentsClick != null) {
                item(key = "pl_act_comments") {
                    val cCompact = formatCompactBadgeCount(commentCount)
                    DetailSecondaryActionPill(
                        icon = Icons.AutoMirrored.Rounded.Comment,
                        label = if (cCompact.isNotEmpty()) "评论 $cCompact" else "评论",
                        tint = accentColor,
                        containerColor = accentColor.copy(alpha = 0.14f),
                        enabled = !isInlineReorderMode,
                        onClick = onCommentsClick
                    )
                }
            }
            if (onShareClick != null) {
                item(key = "pl_act_share") {
                    DetailSecondaryActionPill(
                        icon = Icons.Rounded.Share,
                        label = null,
                        contentDescription = "分享歌单",
                        enabled = !isInlineReorderMode,
                        onClick = onShareClick
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
        )
    }
}
