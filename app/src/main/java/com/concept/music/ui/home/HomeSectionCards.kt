package com.concept.music.ui.home

import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import com.concept.music.data.kugou.AuthState
import com.concept.music.data.kugou.extractIsoDateFromText
import com.concept.music.data.kugou.formatChineseHistoryDisplayTitle
import com.concept.music.data.model.DailyHistoryEntry
import com.concept.music.data.model.FmChannel
import com.concept.music.data.model.RankItem
import com.concept.music.data.model.Song
import androidx.compose.ui.graphics.FilterQuality
import com.concept.music.ui.components.AudioMatchEntryIconButton
import com.concept.music.ui.components.BadgeTag
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.viewmodel.PersonalFmDislikeUndoToken
import com.concept.music.ui.components.FloatingScrollToTopButton
import com.concept.music.ui.components.rememberProgressiveSongList
import com.concept.music.ui.components.smoothFastScrollToItem
import com.concept.music.ui.components.SongItemRow
import com.concept.music.ui.theme.ConceptAnimatedOverlaySheet
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptAmberAccent
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptMintAccent
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptPrimaryDark
import com.concept.music.ui.theme.ConceptStageBackground
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.conceptGoldAccentColor
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.ConceptCategoryTabItem
import com.concept.music.ui.theme.ConceptFluidRefreshIcon
import com.concept.music.ui.theme.conceptCategoryContentTransition
import com.concept.music.ui.theme.horizontalCategorySwipe
import com.concept.music.ui.theme.ConceptSlidingCategoryTabs
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.theme.softRowClickable
import com.concept.music.ui.viewmodel.HomeViewModel
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

private val RANK_SONG_INDEX_PREFIX_REGEX = Regex("^\\d+\\.\\s*")

/**
 * 发现页顶部标题栏（去除时段胶囊背景，采用多彩呼吸圆点 + 开放式副标题）
 */
@Composable
internal fun DiscoverTopHeader(
    onSearchClick: () -> Unit,
    onRecognizeClick: () -> Unit = {}
) {
    val timeGreeting = remember {
        val now = runCatching { LocalTime.now(DISCOVER_CHINA_ZONE) }.getOrElse { LocalTime.now() }
        val minutes = now.hour * 60 + now.minute
        when (minutes) {
            in (5 * 60) until (8 * 60) -> Triple("早晨", "晨光微熹 · 用第一缕旋律唤醒耳朵", ConceptMintAccent)
            in (8 * 60) until (11 * 60 + 30) -> Triple("上午", "清风伴读 · 轻快节拍开启元气上午", ConceptCyanAccent)
            in (11 * 60 + 30) until (14 * 60) -> Triple("午间", "午间小憩 · 卸下忙碌享片刻松弛", ConceptAmberAccent)
            in (14 * 60) until (17 * 60) -> Triple("下午", "午后漫游 · 一杯咖啡与恰到好处的律动", ConceptCoralAccent)
            in (17 * 60) until (19 * 60) -> Triple("傍晚", "暮色微醺 · 晚风与落日余晖皆入歌", ConceptCoralAccent)
            in (19 * 60) until (22 * 60 + 30) -> Triple("晚上", "夜幕微蓝 · 卸下喧嚣沉浸私人旋律", ConceptPrimary)
            else -> Triple("深夜", "深夜静谧 · 耳机里的温柔陪你入眠", ConceptVioletAccent)
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "发现",
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    letterSpacing = 0.5.sp
                )
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(timeGreeting.third)
                )
                Spacer(modifier = Modifier.width(7.dp))
                Text(
                    text = timeGreeting.second,
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        letterSpacing = 0.2.sp,
                        fontSize = 12.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(modifier = Modifier.width(8.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AudioMatchEntryIconButton(
                onClick = onRecognizeClick,
                containerSize = 36.dp,
                iconSize = 20.dp
            )

            Surface(
                shape = CircleShape,
                color = conceptFloatingCardColor(),
                shadowElevation = 0.dp,
                modifier = Modifier
                    .height(36.dp)
                    .softCardClickable(shape = CircleShape, onClick = onSearchClick)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = "搜索",
                        tint = ConceptPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(5.dp))
                    Text(
                        text = "搜索",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

/**
 * 新歌速递发现页模块（彻底去盒子化 · 开放式杂志排版）：
 * - 消除此前「日期胶囊 + 刷新圆按钮 + 86首胶囊 + 分类分段框 + 全播胶囊 + 三行歌曲大黑框」共 6 处圆角盒子的密集感
 * - 标题栏采用「新歌速递  / 10.12 - 10.18」纯排版层次 + 右侧无框文字链「全部 86 首 >」
 * - 语种栏采用开放式文字 Tab + 底部 3dp 鸢尾紫指示条
 * - 三行横向新歌流直接悬浮于画布，不包裹外层深色卡片框，视野开阔通透
 */
@Composable
internal fun NewSongExpressSectionCard(
    selectedPeriod: String,
    songs: List<Song>,
    loading: Boolean,
    currentSong: Song?,
    onSelectPeriod: (String) -> Unit,
    onRefreshPeriod: () -> Unit,
    onOpenFullScreen: () -> Unit,
    onPlayAll: () -> Unit,
    onPlaySong: (Song) -> Unit,
    onSongMoreClick: (Song) -> Unit = {}
) {
    val isDark = LocalIsDarkTheme.current
    val violetAccent = if (isDark) Color(0xFF9688FF) else ConceptVioletAccent
    val windowRangeStr = remember {
        val end = runCatching { LocalDate.now(DISCOVER_CHINA_ZONE) }.getOrElse { LocalDate.now() }
        val start = end.minusDays(6)
        String.format("%02d.%02d - %02d.%02d", start.monthValue, start.dayOfMonth, end.monthValue, end.dayOfMonth)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        // 1. 开放式标题栏（无任何胶囊框包裹）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = "新歌速递",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 18.sp
                    )
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "/ $windowRangeStr",
                    color = violetAccent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(bottom = 1.5.dp)
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                var nsSectionSpin by remember { mutableIntStateOf(0) }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(40.dp)
                        .softClickable(
                            enabled = !loading,
                            onClick = {
                                nsSectionSpin += 1
                                onRefreshPeriod()
                            }
                        )
                ) {
                    ConceptFluidRefreshIcon(
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        isRefreshing = loading,
                        spinTrigger = nsSectionSpin,
                        modifier = Modifier.size(16.dp)
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .softClickable(onClick = onOpenFullScreen)
                        .padding(horizontal = 2.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = "查看全部",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        // 2. 开放式极简语种栏（单色左右滑动横条动画）+ 右侧无框全播文字动作
        val periodTabItems = remember(violetAccent) {
            NEW_SONG_PERIOD_TABS.map { tab ->
                ConceptCategoryTabItem(
                    key = tab.key,
                    label = tab.label,
                    accentColor = violetAccent
                )
            }
        }
        ConceptSlidingCategoryTabs(
            tabs = periodTabItems,
            selectedKey = selectedPeriod,
            onSelectTab = onSelectPeriod,
            itemSpacing = 22.dp,
            fontSize = 13.5.sp,
            indicatorWidth = 18.dp,
            trailingContent = {
                if (songs.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .padding(bottom = 4.dp)
                            .softClickable(onClick = onPlayAll)
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = violetAccent,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(2.dp))
                        Text(
                            text = "全播",
                            color = violetAccent,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        )

        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
            modifier = Modifier.padding(bottom = 14.dp)
        )

        // 3. 无外框通透横向三行新歌流（加入平滑分类切换过渡动画）
        AnimatedContent(
            targetState = selectedPeriod,
            transitionSpec = {
                val initialIdx = NEW_SONG_PERIOD_TABS.indexOfFirst { it.key == initialState }.coerceAtLeast(0)
                val targetIdx = NEW_SONG_PERIOD_TABS.indexOfFirst { it.key == targetState }.coerceAtLeast(0)
                val direction = if (targetIdx >= initialIdx) 1 else -1
                conceptCategoryContentTransition(direction)
            },
            label = "newSongPeriodTransition"
        ) { _ ->
            val newSongPhase = when {
                loading && songs.isEmpty() -> 0
                songs.isEmpty() -> 1
                else -> 2
            }
            Crossfade(
                targetState = newSongPhase,
                animationSpec = tween(durationMillis = 200),
                label = "homeNewSongsPhaseCrossfade"
            ) { phase ->
            when (phase) {
            0 -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = violetAccent, strokeWidth = 2.5.dp, modifier = Modifier.size(24.dp))
                }
            }
            1 -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("正在同步近期发行新歌...", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                }
            }
            else -> {
                val columns = remember(songs) { songs.take(18).chunked(3) }
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(22.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                itemsIndexed(columns, key = { colIdx, group -> "ns_col_${colIdx}_${group.firstOrNull()?.id}" }, contentType = { _, _ -> "new_song_column" }) { _, group ->
                    Column(
                        modifier = Modifier.width(292.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        group.forEachIndexed { rowIdx, song ->
                            val isThisPlaying = currentSong != null && (
                                currentSong.id == song.id ||
                                    (currentSong.hash.isNotBlank() && currentSong.hash.equals(song.hash, ignoreCase = true))
                                )
                            val shortDate = song.publishDate.takeIf { it.length >= 10 }?.substring(5) ?: song.publishDate

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(
                                        if (isThisPlaying) violetAccent.copy(alpha = 0.10f)
                                        else Color.Transparent
                                    )
                                    .softRowClickable { onPlaySong(song) }
                                    .padding(vertical = 7.dp, horizontal = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(52.dp)
                                        .clip(RoundedCornerShape(13.dp))
                                        .background(Brush.linearGradient(listOf(ConceptVioletAccent, ConceptPrimaryDark))),
                                    contentAlignment = Alignment.Center
                                ) {
                                    val nsThumbModel = rememberOptimizedAsyncImageModel(rawUrl = song.coverUrl, sizePx = 144, targetCdnSize = "150")
                                    if (nsThumbModel != null) {
                                        AsyncImage(
                                            model = nsThumbModel,
                                            contentDescription = song.title,
                                            contentScale = ContentScale.Crop,
                                            filterQuality = FilterQuality.Low,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Rounded.MusicNote,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }

                                    if (isThisPlaying) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(Color.Black.copy(alpha = 0.36f)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.GraphicEq,
                                                contentDescription = "正在播放",
                                                tint = Color.White,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    } else if (shortDate.isNotBlank()) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.BottomStart)
                                                .clip(RoundedCornerShape(topEnd = 7.dp))
                                                .background(Color.Black.copy(alpha = 0.62f))
                                                .padding(horizontal = 4.dp, vertical = 1.dp)
                                        ) {
                                            Text(
                                                text = shortDate,
                                                color = Color.White,
                                                fontSize = 8.5.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.width(12.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = song.title,
                                        style = MaterialTheme.typography.titleSmall.copy(
                                            fontWeight = FontWeight.Bold,
                                            color = if (isThisPlaying) violetAccent else MaterialTheme.colorScheme.onSurface,
                                            fontSize = 14.5.sp
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.height(3.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        val rowGoldAccent = conceptGoldAccentColor()
                                        if (song.isHiRes) {
                                            BadgeTag(text = "Hi-Res", color = rowGoldAccent)
                                            Spacer(modifier = Modifier.width(4.dp))
                                        } else if (song.isLossless) {
                                            BadgeTag(text = "SQ", color = ConceptPrimary)
                                            Spacer(modifier = Modifier.width(4.dp))
                                        }
                                        if (song.isVip) {
                                            BadgeTag(text = "VIP", color = rowGoldAccent)
                                            Spacer(modifier = Modifier.width(4.dp))
                                        }
                                        Text(
                                            text = song.artist,
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                fontSize = 12.sp
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                Spacer(modifier = Modifier.width(4.dp))

                                // 右侧改为独立可交互的「更多操作」按钮（44dp 舒适触控热区，视觉图标不变）
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(CircleShape)
                                        .softClickable { onSongMoreClick(song) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.MoreVert,
                                        contentDescription = "更多操作",
                                        tint = if (isThisPlaying) violetAccent else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.62f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            if (rowIdx < group.lastIndex) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(start = 66.dp),
                                    thickness = 0.5.dp,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f)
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
}

/**
 * 精选场景电台画廊式无外框卡片（去除外层圆角卡片盒，封面直接悬浮于通透画布，文字自然排布于封面下方）
 */
@Composable
internal fun FmChannelCardView(
    channel: FmChannel,
    fallbackCoverUrl: String,
    index: Int,
    onCardClick: () -> Unit,
    onPlayFmChannel: () -> Unit
) {
    val effectiveCover = channel.coverUrl.takeIf { it.isNotBlank() && !it.contains("20210519") } ?: fallbackCoverUrl
    val freqText = remember(channel.id, index) {
        val base = 88.6 + ((channel.id.hashCode().and(0x7fffffff) % 180) * 0.1)
        String.format("FM %.1f", base)
    }
    val categoryAccent = remember(channel.category, index) {
        when {
            channel.category.contains("年代") || channel.category.contains("语种") -> ConceptCoralAccent
            channel.category.contains("曲风") || channel.category.contains("流派") -> ConceptVioletAccent
            channel.category.contains("心情") || channel.category.contains("场景") -> ConceptMintAccent
            else -> ConceptCyanAccent
        }
    }
    val fallbackBrush = remember(index) {
        when (index % 4) {
            0 -> Brush.linearGradient(listOf(Color(0xFF163A5F), Color(0xFF0E2138)))
            1 -> Brush.linearGradient(listOf(Color(0xFF1A3E4C), Color(0xFF0E242E)))
            2 -> Brush.linearGradient(listOf(Color(0xFF282B54), Color(0xFF141730)))
            else -> Brush.linearGradient(listOf(Color(0xFF33264D), Color(0xFF181228)))
        }
    }

    val fmCardAdaptive = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current
    val coverSize = if (fmCardAdaptive.isLargeScreenDevice) 168.dp else 148.dp

    Column(
        modifier = Modifier
            .width(coverSize)
            .softCardClickable(clip = false, onClick = onCardClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(coverSize)
                .clip(RoundedCornerShape(if (fmCardAdaptive.isLargeScreenDevice) 24.dp else 22.dp))
                .background(fallbackBrush)
        ) {
            val fmCoverModel = rememberOptimizedAsyncImageModel(rawUrl = effectiveCover, sizePx = 240, targetCdnSize = "240")
            if (fmCoverModel != null) {
                AsyncImage(
                    model = fmCoverModel,
                    contentDescription = channel.name,
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.Low,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.Radio,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.45f),
                    modifier = Modifier
                        .size(46.dp)
                        .align(Alignment.Center)
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.Black.copy(alpha = 0.28f),
                                Color.Transparent,
                                Color.Black.copy(alpha = 0.52f)
                            )
                        )
                    )
            )

            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(categoryAccent)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = freqText,
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(4.dp)
                    .size(44.dp)
                    .softClickable(pressScale = 0.88f, onClick = onPlayFmChannel)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(34.dp)
                        .shadow(4.dp, CircleShape)
                        .clip(CircleShape)
                        .background(categoryAccent)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "播放电台",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = channel.name,
            style = MaterialTheme.typography.titleSmall.copy(
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 14.sp
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp)
        )

        Spacer(modifier = Modifier.height(2.dp))

        Text(
            text = channel.description.ifBlank { "随心漫游精选旋律" },
            style = MaterialTheme.typography.bodySmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.5.sp
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp)
        )
    }
}

/**
 * 每日推荐主页横幅卡片（极简概念版设计 + 暖珊瑚日落渐变点缀）
 */
@Composable
internal fun DailyRecommendBanner(
    songs: List<Song>,
    onCardClick: () -> Unit,
    onPlayAll: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val today = remember { runCatching { LocalDate.now(DISCOVER_CHINA_ZONE) }.getOrElse { LocalDate.now() } }
    val dateText = remember(today) { String.format("%02d/%02d", today.monthValue, today.dayOfMonth) }

    val bgBrush = if (isDark) {
        Brush.linearGradient(
            colors = listOf(
                Color(0xFF281A28),
                Color(0xFF1B1C30),
                Color(0xFF141C2E)
            )
        )
    } else {
        Brush.linearGradient(
            colors = listOf(
                Color(0xFFFFEAE4),
                Color(0xFFFFF4F0),
                Color(0xFFF3F8FF)
            )
        )
    }

    val titleColor = if (isDark) Color.White else Color(0xFF141C2B)
    val subColor = if (isDark) Color.White.copy(alpha = 0.72f) else Color(0xFF52637A)

    // 与「我的页」头像名片卡一致的 3D 边缘光晕层次效果（无边框线，通过 clip = false 完整保留 Surface 柔和外阴影）
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = conceptFloatingCardColor(),
        shadowElevation = if (isDark) 0.dp else 5.dp,
        modifier = Modifier
            .fillMaxWidth()
            .height(146.dp)
            .softCardClickable(
                shape = RoundedCornerShape(28.dp),
                clip = false,
                onClick = onCardClick
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .background(bgBrush)
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            StaggeredThreeCovers(songs = songs.take(3))

            Spacer(modifier = Modifier.width(12.dp))

            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = dateText,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.ExtraBold,
                        color = ConceptCoralAccent,
                        fontSize = 13.sp,
                        letterSpacing = 1.2.sp
                    ),
                    textAlign = TextAlign.Center,
                    maxLines = 1
                )

                Spacer(modifier = Modifier.height(2.dp))

                Text(
                    text = "每日推荐",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.ExtraBold,
                        color = titleColor,
                        fontSize = 20.5.sp,
                        letterSpacing = 0.8.sp
                    ),
                    textAlign = TextAlign.Center,
                    maxLines = 1
                )

                Spacer(modifier = Modifier.height(5.dp))

                Text(
                    text = "懂你的今日专属旋律",
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = subColor,
                        fontSize = 11.5.sp
                    ),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            FilledIconButton(
                onClick = onPlayAll,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = ConceptCoralAccent
                ),
                modifier = Modifier
                    .size(48.dp)
                    .shadow(
                        elevation = 8.dp,
                        shape = CircleShape,
                        ambientColor = ConceptCoralAccent,
                        spotColor = ConceptCoralAccent
                    )
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "播放每日推荐",
                    tint = Color.White,
                    modifier = Modifier.size(26.dp)
                )
            }
        }
    }
}

/**
 * 前三首歌曲封面错位层叠组件
 */
@Composable
internal fun StaggeredThreeCovers(
    songs: List<Song>,
    primarySize: Dp = 96.dp,
    secondarySize: Dp = 84.dp,
    tertiarySize: Dp = 72.dp
) {
    val cover1 = songs.getOrNull(0)?.coverUrl.orEmpty()
    val cover2 = songs.getOrNull(1)?.coverUrl?.takeIf { it.isNotBlank() } ?: cover1
    val cover3 = songs.getOrNull(2)?.coverUrl?.takeIf { it.isNotBlank() } ?: cover2
    val cover1Model = rememberOptimizedAsyncImageModel(rawUrl = cover1, sizePx = 240, targetCdnSize = "240")
    val cover2Model = rememberOptimizedAsyncImageModel(rawUrl = cover2, sizePx = 200, targetCdnSize = "240")
    val cover3Model = rememberOptimizedAsyncImageModel(rawUrl = cover3, sizePx = 160, targetCdnSize = "150")

    Box(
        modifier = Modifier
            .width(primarySize + 40.dp)
            .height(primarySize + 12.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .size(tertiarySize)
                .offset(x = 42.dp, y = 5.dp)
                .graphicsLayer {
                    rotationZ = 14f
                    alpha = 0.72f
                }
                .shadow(5.dp, RoundedCornerShape(16.dp))
                .clip(RoundedCornerShape(16.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF3A5A8C), Color(0xFF1F3252))))
        ) {
            if (cover3Model != null) {
                AsyncImage(
                    model = cover3Model,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.Low,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        Box(
            modifier = Modifier
                .size(secondarySize)
                .offset(x = 22.dp, y = 2.dp)
                .graphicsLayer {
                    rotationZ = 7f
                    alpha = 0.88f
                }
                .shadow(6.dp, RoundedCornerShape(18.dp))
                .clip(RoundedCornerShape(18.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF284B7E), Color(0xFF182A49))))
        ) {
            if (cover2Model != null) {
                AsyncImage(
                    model = cover2Model,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.Low,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        Box(
            modifier = Modifier
                .size(primarySize)
                .graphicsLayer {
                    rotationZ = -3f
                }
                .shadow(10.dp, RoundedCornerShape(22.dp))
                .clip(RoundedCornerShape(22.dp))
                .background(
                    Brush.linearGradient(
                        listOf(ConceptCoralAccent, ConceptPrimaryDark)
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            if (cover1Model != null) {
                AsyncImage(
                    model = cover1Model,
                    contentDescription = "今日推荐封面",
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.Low,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(36.dp)
                )
            }
        }
    }
}

/**
 * 巅峰排行榜卡片（去内嵌盒子化：消除内部嵌套的灰底预览盒，采用单层多彩微渐变 + 极细分割线）
 */
@Composable
internal fun RankCardView(
    rank: RankItem,
    onCardClick: () -> Unit,
    onPlayRank: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val accent = remember(rank) { rankAccentColor(rank) }
    val cardBrush = if (isDark) {
        Brush.linearGradient(
            listOf(
                accent.copy(alpha = 0.16f),
                Color(0xFF141C2B),
                Color(0xFF141C2B)
            )
        )
    } else {
        Brush.linearGradient(
            listOf(
                accent.copy(alpha = 0.10f),
                Color(0xFFFFFFFF),
                Color(0xFFFFFFFF)
            )
        )
    }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = conceptFloatingCardColor(),
        shadowElevation = 0.dp,
        modifier = Modifier
            .width(268.dp)
            .softCardClickable(shape = RoundedCornerShape(24.dp), onClick = onCardClick)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(cardBrush)
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(54.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Brush.linearGradient(listOf(accent, ConceptPrimaryDark)))
                ) {
                    val rankCoverModel = rememberOptimizedAsyncImageModel(rawUrl = rank.coverUrl, sizePx = 160, targetCdnSize = "150")
                    if (rankCoverModel != null) {
                        AsyncImage(
                            model = rankCoverModel,
                            contentDescription = rank.rankName,
                            contentScale = ContentScale.Crop,
                            filterQuality = FilterQuality.Low,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Leaderboard,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier
                                .size(24.dp)
                                .align(Alignment.Center)
                        )
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = rank.rankName,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            fontSize = 15.5.sp
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = "${rank.category.ifBlank { "热榜" }} · ${rank.updateFrequency.ifBlank { "每日更新" }}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = accent,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                IconButton(
                    onClick = onPlayRank,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayCircleFilled,
                        contentDescription = "播放榜单",
                        tint = accent,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            if (rank.topSongsPreview.isNotEmpty()) {
                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
                )
                Spacer(modifier = Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    rank.topSongsPreview.take(3).forEachIndexed { idx, line ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "${idx + 1}",
                                color = if (idx == 0) VipGold else accent,
                                fontWeight = FontWeight.Black,
                                fontSize = 12.sp,
                                modifier = Modifier.width(18.dp)
                            )
                            Text(
                                text = line.replace(RANK_SONG_INDEX_PREFIX_REGEX, ""),
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                                fontSize = 12.sp,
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
