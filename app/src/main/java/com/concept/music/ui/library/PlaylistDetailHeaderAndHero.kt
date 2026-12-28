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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Comment
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.*
import com.concept.music.ui.components.DETAIL_HERO_COVER_CORNER
import com.concept.music.ui.components.DetailCenterPlayOrbButton
import com.concept.music.ui.components.DetailCoverPaletteState
import com.concept.music.ui.components.DetailExpandableInlineSearchBar
import com.concept.music.ui.components.DetailIntroAnchoredPopup
import com.concept.music.ui.components.DetailShuffleIconButton
import com.concept.music.ui.components.DetailSoftFlankPillButton
import com.concept.music.ui.components.DetailWidePrimaryPlayButton
import com.concept.music.ui.components.conceptSoftPopupShadow
import com.concept.music.ui.components.formatCompactBadgeCount
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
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
import com.concept.music.ui.theme.LocalConceptAdaptiveInfo
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.conceptCyanAccentColor
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable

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
            .padding(horizontal = 16.dp, vertical = 4.dp)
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
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val searchActive = searchExpanded || searchQuery.isNotBlank()
                Surface(
                    shape = CircleShape,
                    color = if (searchActive) ConceptPrimary.copy(alpha = 0.14f) else conceptFloatingCardColor(),
                    modifier = Modifier
                        .size(32.dp)
                        .softCardClickable(shape = CircleShape) {
                            if (searchExpanded) {
                                onSearchQueryChange("")
                                onSearchExpandedChange(false)
                            } else {
                                onSearchExpandedChange(true)
                            }
                        }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = "搜索歌单内歌曲",
                            tint = if (searchActive) ConceptPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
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

internal fun PlaylistSortMode.menuIcon() = when (this) {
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
internal fun PlaylistSortPopupButton(
    sortMode: PlaylistSortMode,
    onSortModeChange: (PlaylistSortMode) -> Unit,
    canCustomSortTracks: Boolean,
    isPureLocalPlaylist: Boolean = false,
    onEnterCustomSort: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val reducedMotion = LocalReducedMotionEnabled.current
    val cyanAccent = conceptCyanAccentColor()

    var showPopup by remember { mutableStateOf(false) }
    var isClosing by remember { mutableStateOf(false) }
    var displaySelectedMode by remember { mutableStateOf(sortMode) }

    LaunchedEffect(sortMode, showPopup) {
        if (!showPopup) {
            displaySelectedMode = sortMode
        }
    }

    val isExpanded = showPopup && !isClosing
    val arrowRotationState = animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = if (reducedMotion) {
            tween(durationMillis = 90)
        } else {
            ConceptMotion.expressiveSpring(
                visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
            )
        },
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
            shape = CircleShape,
            color = buttonBgColor,
            shadowElevation = 0.dp,
            modifier = Modifier
                .height(32.dp)
                .softCardClickable(shape = CircleShape) {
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
                        .graphicsLayer { rotationZ = arrowRotationState.value }
                )
            }
        }

        ConceptAnchoredPopup(
            expanded = showPopup,
            onDismissRequest = {
                showPopup = false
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
            val highlightOffsetYState = animateDpAsState(
                targetValue = rowHeight * selectedIdx,
                animationSpec = if (reducedMotion) {
                    tween(durationMillis = 80)
                } else {
                    ConceptMotion.expressiveSpring(visibilityThreshold = 0.5.dp)
                },
                label = "playlistSortHighlightSlide"
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp)
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    // 底层流体滑动高亮胶囊：延迟至布局阶段读取位移，避免动画期重组
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(0, highlightOffsetYState.value.roundToPx()) }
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
                                animationSpec = tween(if (reducedMotion) 80 else 180),
                                label = "sortOptionColor_${mode.name}"
                            )
                            val iconTint by animateColorAsState(
                                targetValue = if (isSelected) ConceptPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                animationSpec = tween(if (reducedMotion) 80 else 180),
                                label = "sortOptionIcon_${mode.name}"
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(rowHeight)
                                    .clip(RoundedCornerShape(12.dp))
                                    .softClickable(
                                        enabled = !isClosing,
                                        pressScale = 0.97f
                                    ) {
                                        if (isClosing) return@softClickable
                                        val changed = mode != displaySelectedMode
                                        if (changed) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            displaySelectedMode = mode
                                            onSortModeChange(mode)
                                        }
                                        requestAnimatedDismiss(null)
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
                                    enter = if (reducedMotion) {
                                        fadeIn(tween(80))
                                    } else {
                                        scaleIn(
                                            initialScale = 0.45f,
                                            animationSpec = ConceptMotion.expressiveSpring(
                                                visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
                                            )
                                        ) + fadeIn(tween(150))
                                    },
                                    exit = if (reducedMotion) {
                                        fadeOut(tween(70))
                                    } else {
                                        scaleOut(
                                            targetScale = 0.55f,
                                            animationSpec = tween(110)
                                        ) + fadeOut(tween(100))
                                    }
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
                                enabled = !isClosing,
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
internal fun PlaylistHeroActionDock(
    playlist: Playlist?,
    accentColor: Color,
    secondaryAccentColor: Color = accentColor,
    songCount: Int,
    commentCount: Int = 0,
    isExternal: Boolean,
    isCustomCreated: Boolean,
    isInlineReorderMode: Boolean = false,
    onPlayAll: () -> Unit,
    onCommentsClick: (() -> Unit)? = null,
    onCollectClick: () -> Unit = {},
    onEditMetaClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    val softNeutralBg = if (isDark) {
        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.085f)
    } else {
        conceptElevatedSurfaceColor()
    }
    val hasLeftAction = (isExternal && playlist != null) || isCustomCreated
    val hasRightComment = onCommentsClick != null
    val commentLabel = remember(commentCount) {
        formatCompactBadgeCount(commentCount).ifEmpty { "评论" }
    }

    when {
        // 方案 A 主次分明三键对称：居中 64dp 饱满大圆形播放主角，左右收束为紧凑 36dp 轻盈侧翼胶囊
        hasLeftAction && hasRightComment -> {
            Row(
                modifier = modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isExternal && playlist != null) {
                    val isFavorite = playlist.isFavorite
                    val reducedMotion = LocalReducedMotionEnabled.current
                    val favScaleState = animateFloatAsState(
                        targetValue = if (isFavorite && !reducedMotion) 1.03f else 1f,
                        animationSpec = if (reducedMotion) {
                            tween(durationMillis = 80)
                        } else {
                            ConceptMotion.expressiveSpring(
                                visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
                            )
                        },
                        label = "playlistDockCollectScale"
                    )
                    DetailSoftFlankPillButton(
                        icon = if (isFavorite) Icons.Rounded.BookmarkAdded else Icons.Rounded.BookmarkAdd,
                        label = if (isFavorite) com.concept.music.util.breezeText("已收藏", "Saved") else com.concept.music.util.breezeText("收藏", "Save"),
                        tint = if (isFavorite) accentColor else MaterialTheme.colorScheme.onSurface,
                        containerColor = if (isFavorite) {
                            accentColor.copy(alpha = if (isDark) 0.22f else 0.14f)
                        } else {
                            softNeutralBg
                        },
                        enabled = !isInlineReorderMode,
                        height = 36.dp,
                        iconSize = 15.dp,
                        fontSize = 12.sp,
                        horizontalPadding = 12.dp,
                        iconSpacing = 4.dp,
                        onClick = onCollectClick,
                        modifier = Modifier
                            .widthIn(min = 84.dp, max = 104.dp)
                            .graphicsLayer {
                                val s = favScaleState.value
                                scaleX = s
                                scaleY = s
                            }
                    )
                } else {
                    DetailSoftFlankPillButton(
                        icon = Icons.Rounded.Edit,
                        label = com.concept.music.util.breezeText("编辑歌单", "Edit"),
                        tint = accentColor,
                        containerColor = accentColor.copy(alpha = if (isDark) 0.17f else 0.11f),
                        enabled = !isInlineReorderMode,
                        height = 36.dp,
                        iconSize = 14.5.dp,
                        fontSize = 12.sp,
                        horizontalPadding = 12.dp,
                        iconSpacing = 4.dp,
                        onClick = onEditMetaClick,
                        modifier = Modifier.widthIn(min = 84.dp, max = 108.dp)
                    )
                }

                DetailCenterPlayOrbButton(
                    accentColor = accentColor,
                    secondaryAccentColor = secondaryAccentColor,
                    enabled = songCount > 0 && !isInlineReorderMode,
                    size = 64.dp,
                    onClick = onPlayAll
                )

                DetailSoftFlankPillButton(
                    icon = Icons.AutoMirrored.Rounded.Comment,
                    label = commentLabel,
                    tint = MaterialTheme.colorScheme.onSurface,
                    containerColor = softNeutralBg,
                    enabled = !isInlineReorderMode,
                    height = 36.dp,
                    iconSize = 15.dp,
                    fontSize = 12.sp,
                    horizontalPadding = 12.dp,
                    iconSpacing = 4.dp,
                    contentDescription = "歌单评论",
                    onClick = onCommentsClick!!,
                    modifier = Modifier.widthIn(min = 84.dp, max = 104.dp)
                )
            }
        }

        // 纯本地自建歌单无云端评论时：退化为均衡双键（播放全部 + 编辑歌单），无残缺占位
        hasLeftAction -> {
            Row(
                modifier = modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                DetailWidePrimaryPlayButton(
                    label = com.concept.music.util.breezeText("播放全部", "Play All"),
                    accentColor = accentColor,
                    secondaryAccentColor = secondaryAccentColor,
                    enabled = songCount > 0 && !isInlineReorderMode,
                    onClick = onPlayAll,
                    modifier = Modifier.weight(1.35f)
                )
                if (isCustomCreated) {
                    DetailSoftFlankPillButton(
                        icon = Icons.Rounded.Edit,
                        label = com.concept.music.util.breezeText("编辑歌单", "Edit"),
                        tint = accentColor,
                        containerColor = accentColor.copy(alpha = if (isDark) 0.18f else 0.11f),
                        enabled = !isInlineReorderMode,
                        height = 46.dp,
                        onClick = onEditMetaClick,
                        modifier = Modifier.weight(1f)
                    )
                } else if (isExternal && playlist != null) {
                    val isFavorite = playlist.isFavorite
                    DetailSoftFlankPillButton(
                        icon = if (isFavorite) Icons.Rounded.BookmarkAdded else Icons.Rounded.BookmarkAdd,
                        label = if (isFavorite) "已收藏" else "收藏",
                        tint = if (isFavorite) accentColor else MaterialTheme.colorScheme.onSurface,
                        containerColor = if (isFavorite) accentColor.copy(alpha = if (isDark) 0.22f else 0.14f) else softNeutralBg,
                        enabled = !isInlineReorderMode,
                        height = 46.dp,
                        onClick = onCollectClick,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // 兜底：居中主播放键（可选右侧评论）
        else -> {
            Row(
                modifier = modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                DetailWidePrimaryPlayButton(
                    label = com.concept.music.util.breezeText("播放全部", "Play All"),
                    accentColor = accentColor,
                    secondaryAccentColor = secondaryAccentColor,
                    enabled = songCount > 0 && !isInlineReorderMode,
                    onClick = onPlayAll,
                    modifier = if (hasRightComment) Modifier.weight(1.35f) else Modifier.widthIn(min = 180.dp, max = 240.dp)
                )
                if (hasRightComment) {
                    DetailSoftFlankPillButton(
                        icon = Icons.AutoMirrored.Rounded.Comment,
                        label = commentLabel,
                        tint = MaterialTheme.colorScheme.onSurface,
                        containerColor = softNeutralBg,
                        enabled = !isInlineReorderMode,
                        height = 46.dp,
                        contentDescription = "歌单评论",
                        onClick = onCommentsClick!!,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

/**
 * 普通歌单（他人歌单 / 自建歌单，不含「我喜欢」与「最近播放」）沉浸式大封面头部：
 * - 封面全宽沉浸置顶，延展至状态栏下方并通过 `BlendMode.DstIn` 柔顺消融进背景；
 * - 封面下方居中排布歌单名、创建者与单行简介（点击在标题靠下位置弹出定宽向下延申浮窗）；
 * - 下方采用方案 A 左·中·右对称精简按钮栏（收藏 / 编辑歌单 · 居中柔光圆播放 · 评论），无随机播放与分享按钮。
 */
@Composable
internal fun PlaylistImmersiveHeaderCard(
    playlist: Playlist?,
    effectiveCoverUrl: String = playlist?.coverUrl.orEmpty(),
    songCount: Int,
    commentCount: Int = 0,
    isExternal: Boolean = false,
    isCustomCreated: Boolean = false,
    canEditCover: Boolean = false,
    isInlineReorderMode: Boolean = false,
    palette: DetailCoverPaletteState,
    statusBarTopDp: Dp,
    scrollOffsetProvider: () -> Int = { 0 },
    onPlayAll: () -> Unit,
    onCommentsClick: (() -> Unit)? = null,
    onCollectClick: () -> Unit = {},
    onEditMetaClick: () -> Unit = {},
    onCoverClick: () -> Unit = {}
) {
    val context = LocalContext.current
    val isDark = LocalIsDarkTheme.current
    val reducedMotion = LocalReducedMotionEnabled.current
    val adaptiveInfo = LocalConceptAdaptiveInfo.current
    var showIntroPopup by remember(playlist?.id) { mutableStateOf(false) }

    val localCoverFile = remember(effectiveCoverUrl) {
        PlaylistCoverOverrideRepository.resolveVerifiedManagedCoverFile(context, effectiveCoverUrl)
    }
    val localCoverRequest = remember(context, localCoverFile) {
        localCoverFile?.let { file ->
            coil.request.ImageRequest.Builder(context)
                .data(file)
                .memoryCacheKey("playlist_local_cover_${file.absolutePath}_${file.lastModified()}_720")
                .size(720, 720)
                .precision(coil.size.Precision.INEXACT)
                .allowHardware(android.os.Build.VERSION.SDK_INT < 34)
                .crossfade(false)
                .build()
        }
    }
    val coverZoneHeight = statusBarTopDp + 258.dp
    val introPopupWidth = minOf(304.dp, (adaptiveInfo.widthDp.dp - 64.dp).coerceAtLeast(220.dp))
    val creatorLabel = remember(playlist?.creatorName, isCustomCreated) {
        val raw = playlist?.creatorName?.trim().orEmpty()
        when {
            raw.isNotEmpty() -> raw
            isCustomCreated -> "我的自建歌单"
            else -> "精选歌单"
        }
    }
    val introText = playlist?.description?.trim().orEmpty()

    Column(
        modifier = Modifier.fillMaxWidth()
    ) {
        // 1. 全宽沉浸式顶部封面画布（支持轻视差滚动 + 底部 DstIn 柔化溶入 + 顶部状态栏暗雾护眼）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(coverZoneHeight)
                .clipToBounds()
                .drawBehind {
                    val dominant = palette.dominant.value
                    val bottomTint = palette.immersiveBottom.value
                    drawRect(
                        brush = Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to dominant.copy(alpha = if (isDark) 0.36f else 0.22f),
                                0.62f to bottomTint.copy(alpha = if (isDark) 0.22f else 0.14f),
                                1.0f to Color.Transparent
                            )
                        )
                    )
                }
                .softClickable(
                    enabled = effectiveCoverUrl.isNotBlank() || canEditCover,
                    pressScale = 0.992f,
                    pressAlpha = 0.96f,
                    onClick = onCoverClick
                )
        ) {
            val heroCoverModel = localCoverRequest ?: com.concept.music.ui.components.rememberOptimizedAsyncImageModel(
                rawUrl = effectiveCoverUrl,
                sizePx = 720,
                targetCdnSize = "480"
            )
            // 外层固定不平移的 DstIn 溶边蒙版盒：封面内部做视差下移时底部永远无缝柔化归零，杜绝水平硬切缝
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        compositingStrategy = CompositingStrategy.Offscreen
                    }
                    .drawWithContent {
                        drawContent()
                        // 底部多段平滑淡出蒙版，让封面无接缝融进主题舞台底色
                        drawRect(
                            brush = Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.0f to Color.Black,
                                    0.54f to Color.Black,
                                    0.74f to Color.Black.copy(alpha = 0.66f),
                                    0.89f to Color.Black.copy(alpha = 0.20f),
                                    1.0f to Color.Transparent
                                )
                            ),
                            blendMode = BlendMode.DstIn
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            if (!reducedMotion) {
                                val scrollPx = scrollOffsetProvider().coerceAtLeast(0).toFloat()
                                translationY = (scrollPx * 0.32f).coerceAtMost(140f)
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    if (heroCoverModel != null) {
                        AsyncImage(
                            model = heroCoverModel,
                            contentDescription = playlist?.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .drawBehind {
                                    drawRect(
                                        brush = Brush.linearGradient(
                                            colors = listOf(
                                                palette.dominant.value.copy(alpha = 0.85f),
                                                palette.secondary.value.copy(alpha = 0.65f),
                                                ConceptPrimaryDark.copy(alpha = 0.78f)
                                            )
                                        )
                                    )
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.MusicNote,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.78f),
                                modifier = Modifier.size(64.dp)
                            )
                        }
                    }
                }
            }

            // 顶部护眼暗雾渐变：确保浮于沉浸封面上的白色返回/多选/更多图标在亮色封面上依然高对比清晰
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(statusBarTopDp + 84.dp)
                    .align(Alignment.TopCenter)
                    .drawBehind {
                        drawRect(
                            brush = Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.0f to Color.Black.copy(alpha = 0.42f),
                                    0.55f to Color.Black.copy(alpha = 0.16f),
                                    1.0f to Color.Transparent
                                )
                            )
                        )
                    }
            )
        }

        // 2. 封面下方居中标题、创建者与定宽弹窗简介（将色板动画色读取收拢到局部区域）
        val accentColor = palette.dominant.value
        val secondaryAccentColor = palette.secondary.value
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = playlist?.title ?: "精选歌单",
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontWeight = FontWeight.Black,
                    fontSize = 23.sp,
                    lineHeight = 29.sp,
                    color = MaterialTheme.colorScheme.onSurface
                ),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = if (isCustomCreated) Icons.Rounded.Person else Icons.Rounded.PersonOutline,
                    contentDescription = null,
                    tint = accentColor.copy(alpha = 0.85f),
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = creatorLabel,
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (introText.isNotEmpty()) {
                Spacer(modifier = Modifier.height(7.dp))
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .softClickable { showIntroPopup = !showIntroPopup }
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = introText.replace("\n", " "),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            imageVector = Icons.Rounded.Info,
                            contentDescription = "查看歌单简介",
                            tint = accentColor.copy(alpha = 0.88f),
                            modifier = Modifier.size(14.dp)
                        )
                    }

                    DetailIntroAnchoredPopup(
                        expanded = showIntroPopup,
                        title = playlist?.title ?: "歌单简介",
                        metaLine = creatorLabel,
                        introText = introText,
                        accentColor = accentColor,
                        anchorOffsetY = 30.dp,
                        popupWidth = introPopupWidth,
                        onDismiss = { showIntroPopup = false }
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // 3. 方案 A 精简左·中·右新按钮栏
            PlaylistHeroActionDock(
                playlist = playlist,
                accentColor = accentColor,
                secondaryAccentColor = secondaryAccentColor,
                songCount = songCount,
                commentCount = commentCount,
                isExternal = isExternal,
                isCustomCreated = isCustomCreated,
                isInlineReorderMode = isInlineReorderMode,
                onPlayAll = onPlayAll,
                onCommentsClick = onCommentsClick,
                onCollectClick = onCollectClick,
                onEditMetaClick = onEditMetaClick
            )

            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
            )
        }
    }
}

internal val SPECIAL_EDITORIAL_CORNER = 28.dp
internal val SPECIAL_EDITORIAL_SHAPE = RoundedCornerShape(SPECIAL_EDITORIAL_CORNER)
internal val SPECIAL_COVER_SIZE_SEGMENT_REGEX = Regex("/(?:\\{size\\}|\\d{2,4})/")
internal val SPECIAL_COVER_SCHEME_REGEX = Regex("^https?://", RegexOption.IGNORE_CASE)

