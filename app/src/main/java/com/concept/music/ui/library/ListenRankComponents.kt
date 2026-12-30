package com.concept.music.ui.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.concept.music.data.model.ArtistListenRankItem
import com.concept.music.data.model.ListenRankItem
import com.concept.music.data.model.Song
import com.concept.music.ui.components.BadgeTag
import com.concept.music.ui.components.FloatingLocateCurrentSongButton
import com.concept.music.ui.components.FloatingScrollToTopButton
import com.concept.music.ui.components.LibraryShortcutGlyph
import com.concept.music.ui.components.RefinedShortcutBadge
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.components.smoothFastScrollToItem
import com.concept.music.ui.theme.ConceptPagerMotionStyle
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.conceptBackdropSource
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.conceptGoldAccentColor
import com.concept.music.ui.theme.conceptPagerPageMotion
import com.concept.music.ui.theme.rememberCategorySwitchGraphicModifier
import com.concept.music.ui.theme.rememberConceptBackdropState
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import kotlinx.coroutines.launch
import java.util.Locale

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ListenRankContentStage(
    pagerState: PagerState,
    snapshotForScope: (ListenRankScope) -> ListenRankScopeSnapshot,
    dimension: ListenRankDimension,
    ascending: Boolean,
    currentPlayingSongId: String?,
    isPlaying: Boolean,
    goldAccent: Color,
    elevatedBg: Color,
    isDark: Boolean,
    showHeroInsideList: Boolean,
    heroContent: @Composable (ListenRankScopeSnapshot) -> Unit,
    horizontalPadding: Dp = 0.dp,
    onPlaySong: (Song, List<Song>) -> Unit,
    onOpenArtist: (String, String, List<Song>) -> Unit,
    onOpenSongMore: (Song) -> Unit,
    onTopScrolledChanged: (Boolean) -> Unit = {}
) {
    val scopes = ListenRankScope.entries
    val reducedMotion = LocalReducedMotionEnabled.current
    val scrollScope = rememberCoroutineScope()
    val rankBackdropState = rememberConceptBackdropState()
    val pageListStates = remember { mutableStateMapOf<Int, LazyListState>() }

    // 切换「常听歌曲 / 最常听歌手」维度时，仅轻移下方领奖台与列表，绝不把 Hero 卡及其内部的胶囊按钮本身滑走
    val dimensionSwitchAnimMod = rememberCategorySwitchGraphicModifier(
        selectedIndex = dimension.ordinal
    )

    val currentPageIndex = pagerState.currentPage
    val activeScopeForControls = scopes.getOrElse(currentPageIndex) { DEFAULT_LISTEN_RANK_SCOPE }
    val activeSnapshotForControls = snapshotForScope(activeScopeForControls)
    val activePageListState = pageListStates[currentPageIndex]

    // 三周期横滑切换时立即同步顶栏滚动分隔线状态
    LaunchedEffect(currentPageIndex, activePageListState) {
        if (activePageListState == null) {
            onTopScrolledChanged(false)
            return@LaunchedEffect
        }
        snapshotFlow { activePageListState.canScrollBackward }
            .collect { onTopScrolledChanged(it) }
    }

    val showRankScrollToTop by remember(activePageListState) {
        derivedStateOf {
            val st = activePageListState ?: return@derivedStateOf false
            st.firstVisibleItemIndex > 1 ||
                (st.firstVisibleItemIndex == 1 && st.firstVisibleItemScrollOffset > 120)
        }
    }
    val playingRankSongIndex = remember(dimension, activeSnapshotForControls.sortedSongs, currentPlayingSongId) {
        if (dimension != ListenRankDimension.SONGS || currentPlayingSongId.isNullOrBlank()) {
            -1
        } else {
            activeSnapshotForControls.sortedSongs.indexOfFirst { item ->
                item.song.id == currentPlayingSongId ||
                    (item.song.hash.isNotBlank() && currentPlayingSongId.contains(item.song.hash.take(8), ignoreCase = true))
            }
        }
    }
    val showRankLocateButton = dimension == ListenRankDimension.SONGS && playingRankSongIndex >= 0

    Box(modifier = Modifier.fillMaxSize()) {
        // 原生 HorizontalPager 1:1 实时跟手滑动 + 第一梯队微景深呼吸动效（零离屏 FBO、三周期独立快照互不串数据）
        HorizontalPager(
            state = pagerState,
            beyondBoundsPageCount = 1,
            pageSpacing = 12.dp,
            key = { idx -> scopes.getOrElse(idx) { DEFAULT_LISTEN_RANK_SCOPE }.key },
            modifier = Modifier
                .fillMaxSize()
                .clipToBounds()
                .conceptBackdropSource(
                    state = rankBackdropState,
                    enabled = showRankScrollToTop || showRankLocateButton
                )
        ) { pageIndex ->
            val activeScope = scopes.getOrElse(pageIndex) { DEFAULT_LISTEN_RANK_SCOPE }
            val pageSnapshot = snapshotForScope(activeScope)
            val sortedSongs = pageSnapshot.sortedSongs
            val sortedArtists = pageSnapshot.sortedArtists
            val songQueue = pageSnapshot.songQueue
            val maxSongPlays = pageSnapshot.maxSongPlays
            val maxArtistPlays = pageSnapshot.maxArtistPlays

            val listState = rememberLazyListState()
            DisposableEffect(pageIndex, listState) {
                pageListStates[pageIndex] = listState
                onDispose {
                    if (pageListStates[pageIndex] === listState) {
                        pageListStates.remove(pageIndex)
                    }
                }
            }
            val activeDim = dimension
            val isEmpty = if (activeDim == ListenRankDimension.SONGS) sortedSongs.isEmpty() else sortedArtists.isEmpty()
            val showSongPodium = activeDim == ListenRankDimension.SONGS && !ascending && sortedSongs.size >= 3
            val showArtistPodium = activeDim == ListenRankDimension.ARTISTS && !ascending && sortedArtists.size >= 3

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .conceptPagerPageMotion(
                        pagerState = pagerState,
                        page = pageIndex,
                        style = ConceptPagerMotionStyle.BREEZE_DEPTH,
                        reducedMotion = reducedMotion
                    ),
                contentPadding = PaddingValues(bottom = 128.dp)
            ) {
                if (showHeroInsideList) {
                    item(key = "rank_hero_${activeScope.key}", contentType = "rank_hero") {
                        heroContent(pageSnapshot)
                    }
                }

                if (isEmpty) {
                    item(key = "rank_empty_item", contentType = "rank_empty") {
                        ListenRankEmptyPlaceholder(
                            scope = activeScope,
                            goldAccent = goldAccent,
                            modifier = Modifier
                                .then(dimensionSwitchAnimMod)
                                .padding(horizontal = horizontalPadding, vertical = 28.dp)
                        )
                    }
                } else if (activeDim == ListenRankDimension.SONGS) {
                    if (showSongPodium) {
                        item(key = "rank_song_podium", contentType = "rank_podium") {
                            SongTopThreePodium(
                                topThree = sortedSongs.take(3),
                                goldAccent = goldAccent,
                                isDark = isDark,
                                onSongClick = { song -> onPlaySong(song, songQueue) },
                                modifier = Modifier
                                    .then(dimensionSwitchAnimMod)
                                    .padding(horizontal = horizontalPadding, vertical = 10.dp)
                            )
                        }
                    }
                    val listSongs = if (showSongPodium) sortedSongs.drop(3) else sortedSongs
                    itemsIndexed(
                        items = listSongs,
                        key = { idx, item -> "rank_song_${activeScope.key}_${item.song.hash.ifBlank { item.song.id }}_$idx" },
                        contentType = { _, _ -> "rank_song_row" }
                    ) { idx, item ->
                        val isCurrent = currentPlayingSongId != null &&
                            (item.song.id == currentPlayingSongId ||
                                (item.song.hash.isNotBlank() && currentPlayingSongId.contains(item.song.hash.take(8), ignoreCase = true)))
                        OpenListenRankSongRow(
                            item = item,
                            maxPlays = maxSongPlays,
                            isCurrent = isCurrent,
                            isPlaying = isCurrent && isPlaying,
                            goldAccent = goldAccent,
                            elevatedBg = elevatedBg,
                            onClick = { onPlaySong(item.song, songQueue) },
                            onMoreClick = { onOpenSongMore(item.song) },
                            modifier = Modifier
                                .then(dimensionSwitchAnimMod)
                                .padding(horizontal = horizontalPadding)
                        )
                        if (idx < listSongs.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = horizontalPadding + 60.dp, end = horizontalPadding + 12.dp),
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
                            )
                        }
                    }
                } else {
                    if (showArtistPodium) {
                        item(key = "rank_artist_podium", contentType = "rank_artist_podium") {
                            ArtistTopThreePodium(
                                topThree = sortedArtists.take(3),
                                goldAccent = goldAccent,
                                isDark = isDark,
                                onArtistClick = { artist ->
                                    onOpenArtist(artist.artistId, artist.artistName, artist.songs)
                                },
                                modifier = Modifier
                                    .then(dimensionSwitchAnimMod)
                                    .padding(horizontal = horizontalPadding, vertical = 10.dp)
                            )
                        }
                    }
                    val listArtists = if (showArtistPodium) sortedArtists.drop(3) else sortedArtists
                    itemsIndexed(
                        items = listArtists,
                        key = { idx, item -> "rank_artist_${activeScope.key}_${item.artistName}_$idx" },
                        contentType = { _, _ -> "rank_artist_row" }
                    ) { idx, artist ->
                        OpenListenRankArtistRow(
                            artist = artist,
                            maxPlays = maxArtistPlays,
                            goldAccent = goldAccent,
                            elevatedBg = elevatedBg,
                            onClick = { onOpenArtist(artist.artistId, artist.artistName, artist.songs) },
                            modifier = Modifier
                                .then(dimensionSwitchAnimMod)
                                .padding(horizontal = horizontalPadding)
                        )
                        if (idx < listArtists.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = horizontalPadding + 60.dp, end = horizontalPadding + 12.dp),
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
                            )
                        }
                    }
                }
            }
        }

        // 右下角统一悬浮返回顶部与定位当前播放按钮（兼容 Top 3 领奖台与普通列表偏移量）
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 18.dp, bottom = 104.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FloatingScrollToTopButton(
                visible = showRankScrollToTop,
                accentColor = goldAccent,
                backdropState = rankBackdropState,
                onClick = {
                    activePageListState?.let { st ->
                        scrollScope.launch { st.smoothFastScrollToItem(0) }
                    }
                }
            )
            FloatingLocateCurrentSongButton(
                visible = showRankLocateButton,
                accentColor = goldAccent,
                backdropState = rankBackdropState,
                onClick = {
                    val st = activePageListState ?: return@FloatingLocateCurrentSongButton
                    if (playingRankSongIndex >= 0) {
                        val heroOffset = if (showHeroInsideList) 1 else 0
                        val hasSongPodium = !ascending && activeSnapshotForControls.sortedSongs.size >= 3
                        val targetLazyIndex = when {
                            hasSongPodium && playingRankSongIndex < 3 -> heroOffset
                            hasSongPodium -> (heroOffset + 1 + (playingRankSongIndex - 3) - 2).coerceAtLeast(0)
                            else -> (heroOffset + playingRankSongIndex - 2).coerceAtLeast(0)
                        }
                        scrollScope.launch {
                            st.smoothFastScrollToItem(targetLazyIndex)
                        }
                    }
                }
            )
        }
    }
}

/**
 * Top 3 歌曲错落领奖台（No.2 左 · No.1 中高 · No.3 右）
 */
@Composable
private fun SongTopThreePodium(
    topThree: List<ListenRankItem>,
    goldAccent: Color,
    isDark: Boolean,
    onSongClick: (Song) -> Unit,
    modifier: Modifier = Modifier
) {
    if (topThree.size < 3) return
    val first = topThree[0]
    val second = topThree[1]
    val third = topThree[2]
    val silverColor = if (isDark) Color(0xFFC8D4E6) else Color(0xFF7B8CA3)
    val bronzeColor = if (isDark) Color(0xFFE09E6D) else Color(0xFFB86B35)

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        PodiumSongColumn(
            rankNo = 2,
            item = second,
            medalColor = silverColor,
            coverSize = 64.dp,
            topOffset = 14.dp,
            isDark = isDark,
            onClick = { onSongClick(second.song) },
            modifier = Modifier.weight(1f)
        )
        PodiumSongColumn(
            rankNo = 1,
            item = first,
            medalColor = goldAccent,
            coverSize = 80.dp,
            topOffset = 0.dp,
            isDark = isDark,
            onClick = { onSongClick(first.song) },
            modifier = Modifier.weight(1.16f)
        )
        PodiumSongColumn(
            rankNo = 3,
            item = third,
            medalColor = bronzeColor,
            coverSize = 64.dp,
            topOffset = 18.dp,
            isDark = isDark,
            onClick = { onSongClick(third.song) },
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun PodiumSongColumn(
    rankNo: Int,
    item: ListenRankItem,
    medalColor: Color,
    coverSize: Dp,
    topOffset: Dp,
    isDark: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val coverModel = rememberOptimizedAsyncImageModel(item.song.coverUrl, sizePx = 220, targetCdnSize = "240")
    val bgBrush = Brush.verticalGradient(
        colors = listOf(
            medalColor.copy(alpha = if (isDark) 0.16f else 0.14f),
            medalColor.copy(alpha = if (isDark) 0.04f else 0.03f)
        )
    )
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = Color.Transparent,
        modifier = modifier
            .padding(top = topOffset)
            .softCardClickable(shape = RoundedCornerShape(22.dp), onClick = onClick)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(bgBrush)
                .padding(horizontal = 10.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "NO.$rankNo",
                color = medalColor,
                fontSize = if (rankNo == 1) 12.sp else 11.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 0.8.sp
            )
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .size(coverSize)
                    .shadow(if (rankNo == 1) 10.dp else 4.dp, RoundedCornerShape(18.dp))
                    .clip(RoundedCornerShape(18.dp))
                    .background(medalColor.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                if (coverModel != null) {
                    AsyncImage(
                        model = coverModel,
                        contentDescription = item.song.title,
                        contentScale = ContentScale.Crop,
                        filterQuality = FilterQuality.Low,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = medalColor,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = item.song.title,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = if (rankNo == 1) 13.5.sp else 12.5.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = item.song.artist,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(6.dp))
            Surface(
                shape = CircleShape,
                color = medalColor.copy(alpha = if (isDark) 0.22f else 0.16f)
            ) {
                Text(
                    text = "${item.playCount} 次",
                    color = medalColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 2.5.dp)
                )
            }
        }
    }
}

/**
 * Top 3 歌手错落领奖台
 */
@Composable
private fun ArtistTopThreePodium(
    topThree: List<ArtistListenRankItem>,
    goldAccent: Color,
    isDark: Boolean,
    onArtistClick: (ArtistListenRankItem) -> Unit,
    modifier: Modifier = Modifier
) {
    if (topThree.size < 3) return
    val silverColor = if (isDark) Color(0xFFC8D4E6) else Color(0xFF7B8CA3)
    val bronzeColor = if (isDark) Color(0xFFE09E6D) else Color(0xFFB86B35)

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        PodiumArtistColumn(
            rankNo = 2,
            artist = topThree[1],
            medalColor = silverColor,
            avatarSize = 62.dp,
            topOffset = 14.dp,
            isDark = isDark,
            onClick = { onArtistClick(topThree[1]) },
            modifier = Modifier.weight(1f)
        )
        PodiumArtistColumn(
            rankNo = 1,
            artist = topThree[0],
            medalColor = goldAccent,
            avatarSize = 78.dp,
            topOffset = 0.dp,
            isDark = isDark,
            onClick = { onArtistClick(topThree[0]) },
            modifier = Modifier.weight(1.16f)
        )
        PodiumArtistColumn(
            rankNo = 3,
            artist = topThree[2],
            medalColor = bronzeColor,
            avatarSize = 62.dp,
            topOffset = 18.dp,
            isDark = isDark,
            onClick = { onArtistClick(topThree[2]) },
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun PodiumArtistColumn(
    rankNo: Int,
    artist: ArtistListenRankItem,
    medalColor: Color,
    avatarSize: Dp,
    topOffset: Dp,
    isDark: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val avatarModel = rememberOptimizedAsyncImageModel(artist.avatarUrl, sizePx = 220, targetCdnSize = "240")
    val bgBrush = Brush.verticalGradient(
        colors = listOf(
            medalColor.copy(alpha = if (isDark) 0.16f else 0.14f),
            medalColor.copy(alpha = if (isDark) 0.04f else 0.03f)
        )
    )
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = Color.Transparent,
        modifier = modifier
            .padding(top = topOffset)
            .softCardClickable(shape = RoundedCornerShape(22.dp), onClick = onClick)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(bgBrush)
                .padding(horizontal = 10.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = "NO.$rankNo",
                color = medalColor,
                fontSize = if (rankNo == 1) 12.sp else 11.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 0.8.sp
            )
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .size(avatarSize)
                    .shadow(if (rankNo == 1) 10.dp else 4.dp, CircleShape)
                    .clip(CircleShape)
                    .background(medalColor.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                if (avatarModel != null) {
                    AsyncImage(
                        model = avatarModel,
                        contentDescription = artist.artistName,
                        contentScale = ContentScale.Crop,
                        filterQuality = FilterQuality.Low,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(
                        text = artist.artistName.take(1).uppercase(Locale.ROOT),
                        color = medalColor,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Black
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = artist.artistName,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = if (rankNo == 1) 13.5.sp else 12.5.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "${artist.trackCount} 首上榜",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp,
                maxLines = 1
            )
            Spacer(Modifier.height(6.dp))
            Surface(
                shape = CircleShape,
                color = medalColor.copy(alpha = if (isDark) 0.22f else 0.16f)
            ) {
                Text(
                    text = "${artist.totalPlayCount} 次",
                    color = medalColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 2.5.dp)
                )
            }
        }
    }
}

/**
 * 开放式无框歌曲排行行（去除厚重黑盒与突兀底部横线，信息呼吸通透）
 */
@Composable
private fun OpenListenRankSongRow(
    item: ListenRankItem,
    maxPlays: Int,
    isCurrent: Boolean,
    isPlaying: Boolean,
    goldAccent: Color,
    elevatedBg: Color,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val song = item.song
    val coverModel = rememberOptimizedAsyncImageModel(song.coverUrl, sizePx = 144, targetCdnSize = "150")
    val ratio = (item.playCount.toFloat() / maxPlays.coerceAtLeast(1).toFloat()).coerceIn(0.10f, 1f)
    val rankColor = when (item.rank) {
        1 -> goldAccent
        2 -> ConceptPrimary
        3 -> Color(0xFFE09E6D)
        else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (isCurrent) ConceptPrimary.copy(alpha = 0.10f) else Color.Transparent)
            .softClickable(pressScale = 0.985f, onClick = onClick)
            .padding(start = 6.dp, end = 2.dp, top = 9.dp, bottom = 9.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = item.rank.toString().padStart(2, '0'),
            color = if (isCurrent) ConceptPrimary else rankColor,
            fontSize = 13.5.sp,
            fontWeight = if (item.rank <= 3 || isCurrent) FontWeight.Black else FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(30.dp)
        )

        Spacer(Modifier.width(8.dp))

        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(elevatedBg),
            contentAlignment = Alignment.Center
        ) {
            if (coverModel != null) {
                AsyncImage(
                    model = coverModel,
                    contentDescription = song.title,
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.Low,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.MusicNote,
                    contentDescription = null,
                    tint = goldAccent.copy(alpha = 0.8f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = song.title,
                    color = if (isCurrent) ConceptPrimary else MaterialTheme.colorScheme.onSurface,
                    fontSize = 14.5.sp,
                    fontWeight = if (isCurrent) FontWeight.ExtraBold else FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (song.isHiRes) {
                    BadgeTag(text = "Hi-Res", color = conceptGoldAccentColor())
                } else if (song.isLossless) {
                    BadgeTag(text = "SQ", color = ConceptPrimary)
                }
            }
            Text(
                text = if (song.album.isNotBlank() && song.album != "单曲" && song.album != "未知专辑") {
                    "${song.artist} · ${song.album}"
                } else song.artist,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(Modifier.width(8.dp))

        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "${item.playCount} 次",
                color = if (isCurrent) ConceptPrimary else goldAccent,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Box(
                modifier = Modifier
                    .width(42.dp)
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(ratio)
                        .clip(CircleShape)
                        .background(
                            Brush.horizontalGradient(listOf(goldAccent.copy(alpha = 0.55f), goldAccent))
                        )
                )
            }
        }

        IconButton(onClick = onMoreClick, modifier = Modifier.size(34.dp)) {
            Icon(
                imageVector = Icons.Rounded.MoreVert,
                contentDescription = "更多操作",
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/**
 * 开放式无框歌手排行行
 */
@Composable
private fun OpenListenRankArtistRow(
    artist: ArtistListenRankItem,
    maxPlays: Int,
    goldAccent: Color,
    elevatedBg: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val avatarModel = rememberOptimizedAsyncImageModel(artist.avatarUrl, sizePx = 144, targetCdnSize = "150")
    val ratio = (artist.totalPlayCount.toFloat() / maxPlays.coerceAtLeast(1).toFloat()).coerceIn(0.10f, 1f)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .softClickable(pressScale = 0.985f, onClick = onClick)
            .padding(start = 6.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = artist.rank.toString().padStart(2, '0'),
            color = if (artist.rank <= 3) goldAccent else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
            fontSize = 13.5.sp,
            fontWeight = if (artist.rank <= 3) FontWeight.Black else FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(30.dp)
        )

        Spacer(Modifier.width(8.dp))

        Box(
            modifier = Modifier
                .size(46.dp)
                .clip(CircleShape)
                .background(elevatedBg),
            contentAlignment = Alignment.Center
        ) {
            if (avatarModel != null) {
                AsyncImage(
                    model = avatarModel,
                    contentDescription = artist.artistName,
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.Low,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Text(
                    text = artist.artistName.take(1).uppercase(Locale.ROOT),
                    color = goldAccent,
                    fontWeight = FontWeight.Black,
                    fontSize = 17.sp
                )
            }
        }

        Spacer(Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = artist.artistName,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = buildString {
                    append("${artist.trackCount} 首上榜")
                    if (artist.topSongTitle.isNotBlank()) {
                        append(" · 常听《${artist.topSongTitle}》")
                    }
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(Modifier.width(8.dp))

        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = "${artist.totalPlayCount} 次",
                color = goldAccent,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Box(
                modifier = Modifier
                    .width(42.dp)
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(ratio)
                        .clip(CircleShape)
                        .background(
                            Brush.horizontalGradient(listOf(goldAccent.copy(alpha = 0.55f), goldAccent))
                        )
                )
            }
        }

        Spacer(Modifier.width(4.dp))
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
            modifier = Modifier.size(19.dp)
        )
    }
}

@Composable
private fun ListenRankEmptyPlaceholder(
    scope: ListenRankScope,
    goldAccent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = conceptFloatingCardColor(),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            RefinedShortcutBadge(
                glyph = LibraryShortcutGlyph.LISTEN_RANK,
                accentColor = goldAccent,
                size = 56.dp
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "${scope.label}暂无微风听歌记录",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 16.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Text(
                text = "在微风音乐有效收听单曲满 50% 或 4 分钟（短曲播完），即可自动统计到本机周榜、月榜与总排行",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 12.5.sp,
                textAlign = TextAlign.Center,
                lineHeight = 19.sp
            )
        }
    }
}
