package com.concept.music.ui.home

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowOutward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.concept.music.BuildConfig
import com.concept.music.data.kugou.normalizeSpecialPlaylistSort
import com.concept.music.data.kugou.sortScenePlaylistEntries
import com.concept.music.data.model.DiscoverCurationTab
import com.concept.music.data.model.PlaylistItem
import com.concept.music.data.model.PlaylistTagItem
import com.concept.music.data.model.SceneCategoryItem
import com.concept.music.data.model.ScenePlaylistEntry
import com.concept.music.data.model.SceneSubTagItem
import com.concept.music.data.model.Song
import com.concept.music.data.model.ThemePlaylistItem
import com.concept.music.ui.components.SongItemRow
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.components.rememberProgressiveSongList
import com.concept.music.ui.theme.CategoryL2SwipeController
import com.concept.music.ui.theme.ConceptAmberAccent
import com.concept.music.ui.theme.ConceptAnimatedOverlaySheet
import com.concept.music.ui.theme.ConceptCategoryTabItem
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptFluidRefreshIcon
import com.concept.music.ui.theme.ConceptMintAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptSlidingCategoryTabs
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.LocalConceptAdaptiveInfo
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.applyDirectionalMotionBlur
import com.concept.music.ui.theme.computeSoftCategoryBlurPx
import com.concept.music.ui.theme.conceptCyanAccentColor
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.HomeViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal val CURATION_PLAYLIST_SORTS = listOf(
    1 to "最热",
    3 to "推荐",
    5 to "最新"
)

internal val CURATION_SCENE_SORTS = listOf(
    "hot" to "最热",
    "rec" to "推荐",
    "new" to "最新"
)

internal val CHIP_ROW_RIGHT_FADE_BRUSH_COLORS = listOf(Color.Black, Color.Transparent)

internal val CURATION_COVER_SCRIM_BRUSH = Brush.verticalGradient(
    listOf(Color.Transparent, Color.Black.copy(alpha = 0.56f))
)

internal val PREVIEW_GALLERY_SCRIM_BRUSH = Brush.verticalGradient(
    0.00f to Color.Transparent,
    0.42f to Color.Black.copy(alpha = 0.16f),
    1.00f to Color.Black.copy(alpha = 0.78f)
)

internal fun formatCurationPlayCount(count: Long): String =
    com.concept.music.data.kugou.formatCompactCount(count)

@Composable
internal fun discoverCurationTabAccent(tab: DiscoverCurationTab): Color {
    val isDark = LocalIsDarkTheme.current
    return when (tab) {
        DiscoverCurationTab.PLAYLISTS -> conceptCyanAccentColor()
        DiscoverCurationTab.SCENES -> if (isDark) ConceptCoralAccent else Color(0xFFD94B3D)
    }
}

internal fun currentChinaHour(): Int =
    runCatching { ZonedDateTime.now(DISCOVER_CHINA_ZONE).hour }.getOrElse { 12 }

internal fun currentChinaMinute(): Int =
    runCatching { ZonedDateTime.now(DISCOVER_CHINA_ZONE).minute }.getOrElse { 0 }

/**
 * 按当前时刻对场景氛围列表进行人性化重排（早晨优先唤醒/通勤，日间优先专注/学习/咖啡，
 * 傍晚优先运动/下班/兜风，深夜优先助眠/夜晚/独处治愈），保留原列表稳定次序。
 */
internal fun sortSceneCategoriesForTimeOfDay(
    categories: List<SceneCategoryItem>,
    hour: Int = currentChinaHour()
): List<SceneCategoryItem> {
    if (categories.size <= 1) return categories
    val keywords = when (hour) {
        in 5..10 -> listOf("早", "晨", "通勤", "上班", "咖啡", "唤醒", "轻快", "跑步", "开车")
        in 11..17 -> listOf("工作", "学习", "专注", "阅读", "午后", "咖啡", "轻音乐", "开车", "车载", "办公")
        in 18..21 -> listOf("下班", "运动", "健身", "跑步", "通勤", "开车", "放松", "聚会", "夕阳", "夜跑")
        else -> listOf("助眠", "眠", "夜", "深夜", "晚安", "独处", "治愈", "放松", "失眠", "emo", "寂静")
    }
    return categories
        .mapIndexed { idx, item ->
            val hay = "${item.name} ${item.subtitle}".lowercase(Locale.ROOT)
            val hitIdx = keywords.indexOfFirst { kw -> hay.contains(kw) }
            Triple(item, if (hitIdx >= 0) hitIdx else Int.MAX_VALUE, idx)
        }
        .sortedWith(compareBy<Triple<SceneCategoryItem, Int, Int>> { it.second }.thenBy { it.third })
        .map { it.first }
}

internal fun isMinuteInWindow(nowMinutes: Int, startMinutes: Int, endMinutes: Int): Boolean {
    return if (startMinutes <= endMinutes) {
        nowMinutes in startMinutes..endMinutes
    } else {
        // 跨午夜时段（如 22:00-02:00）
        nowMinutes >= startMinutes || nowMinutes <= endMinutes
    }
}

/**
 * 按当前时刻对主题歌单做轻柔时段置顶（优先精确命中接口自带 `show_tm` 展示时段窗，
 * 其次按标题/标签关键词匹配，不丢弃任何官方主题）。
 */
internal fun sortThemePlaylistsForTimeOfDay(
    themes: List<ThemePlaylistItem>,
    hour: Int = currentChinaHour(),
    minute: Int = currentChinaMinute()
): List<ThemePlaylistItem> {
    if (themes.size <= 1) return themes
    val nowMinutes = hour.coerceIn(0, 23) * 60 + minute.coerceIn(0, 59)
    val keywords = when (hour) {
        in 5..10 -> listOf("早", "晨", "通勤", "唤醒", "元气")
        in 11..17 -> listOf("工作", "学习", "午后", "咖啡", "专注")
        in 18..21 -> listOf("下班", "运动", "健身", "傍晚", "放松")
        else -> listOf("夜", "深夜", "助眠", "晚安", "独处", "治愈")
    }
    data class RankedTheme(val item: ThemePlaylistItem, val tier: Int, val subRank: Int, val origIdx: Int)
    return themes
        .mapIndexed { idx, item ->
            val inWindow = item.showTimeWindows.any { (beg, end) -> isMinuteInWindow(nowMinutes, beg, end) }
            if (inWindow) {
                RankedTheme(item, tier = 0, subRank = 0, origIdx = idx)
            } else {
                val hay = "${item.title} ${item.subtitle} ${item.tag}".lowercase(Locale.ROOT)
                val hitIdx = keywords.indexOfFirst { kw -> hay.contains(kw) }
                if (hitIdx >= 0) {
                    RankedTheme(item, tier = 1, subRank = hitIdx, origIdx = idx)
                } else {
                    RankedTheme(item, tier = 2, subRank = Int.MAX_VALUE, origIdx = idx)
                }
            }
        }
        .sortedWith(compareBy<RankedTheme> { it.tier }.thenBy { it.subRank }.thenBy { it.origIdx })
        .map { it.item }
}

internal fun <T> sliceCyclicPreviewBatch(
    items: List<T>,
    batchSize: Int,
    batchIndex: Int
): List<T> {
    if (items.isEmpty() || batchSize <= 0) return emptyList()
    if (items.size <= batchSize) return items
    val start = (batchIndex.coerceAtLeast(0) * batchSize) % items.size
    return List(batchSize) { offset -> items[(start + offset) % items.size] }
}

/**
 * 「灵感歌单」统一状态宿主（同时支撑发现页极简预览态 `isPreviewMode = true` 与独立页完整交互态 `isPreviewMode = false`）
 */
@Stable
internal class DiscoverCurationState(
    val isPreviewMode: Boolean,
    initialTabName: String,
    initialPlaylistMode: String,
    initialTagId: Int,
    initialPlaylistSort: Int,
    initialSceneId: String,
    initialSceneSubTagId: Int,
    initialSceneSort: String,
    private val onPersistTabName: (String) -> Unit,
    private val onPersistPlaylistMode: (String) -> Unit,
    private val onPersistTagId: (Int) -> Unit,
    private val onPersistPlaylistSort: (Int) -> Unit,
    private val onPersistSceneId: (String) -> Unit,
    private val onPersistSceneSubTagId: (Int) -> Unit,
    private val onPersistSceneSort: (String) -> Unit
) {
    var hasEnteredViewport by mutableStateOf(!isPreviewMode)

    var activeTab by mutableStateOf(DiscoverCurationTab.fromKey(initialTabName))
        private set
    var playlistMode by mutableStateOf(initialPlaylistMode)
        private set
    var selectedTagId by mutableIntStateOf(initialTagId)
        private set
    var playlistSort by mutableIntStateOf(normalizeSpecialPlaylistSort(initialPlaylistSort))
        private set
    var selectedSceneId by mutableStateOf(initialSceneId)
        private set
    var selectedSceneSubTagId by mutableIntStateOf(initialSceneSubTagId)
        private set
    var sceneSortKey by mutableStateOf(initialSceneSort)
        private set

    var playlistTags by mutableStateOf<List<PlaylistTagItem>>(emptyList())
    var specialPlaylists by mutableStateOf<List<PlaylistItem>>(emptyList())
    var specialHasMore by mutableStateOf(false)
    var specialTotalCount by mutableIntStateOf(0)
    var themePlaylists by mutableStateOf<List<ThemePlaylistItem>>(emptyList())
    var effectPlaylists by mutableStateOf<List<PlaylistItem>>(emptyList())
    var effectHasMore by mutableStateOf(false)
    var effectTotalCount by mutableIntStateOf(0)

    var playlistsLoading by mutableStateOf(false)
    var playlistsLoadingMore by mutableStateOf(false)
    var playlistsLoadFailed by mutableStateOf(false)
    var playlistsLoadMoreFailed by mutableStateOf(false)

    var sceneCategories by mutableStateOf<List<SceneCategoryItem>>(emptyList())
    var sceneSubTags by mutableStateOf<List<SceneSubTagItem>>(emptyList())
    var sceneHasOfficialAllPool by mutableStateOf(false)
    var sceneRawEntries by mutableStateOf<List<ScenePlaylistEntry>>(emptyList())
    val scenePlaylists: List<PlaylistItem> by derivedStateOf {
        sortScenePlaylistEntries(sceneRawEntries, sceneSortKey)
    }
    var sceneHasMore by mutableStateOf(false)
    var scenesLoading by mutableStateOf(false)
    var scenesLoadingMore by mutableStateOf(false)
    var scenesLoadFailed by mutableStateOf(false)
    var scenesLoadMoreFailed by mutableStateOf(false)

    // 最近选择的歌单分类标签（用于独立页分类抽屉「最近使用」快速回切）
    var recentTagIds by mutableStateOf<List<Int>>(emptyList())
        private set

    // 发现页预览批次游标（点击刷新优先在本地缓存池丝滑换一批，轮完一圈后再触发强制联网刷新）
    var previewPlaylistBatchIndex by mutableIntStateOf(0)
        private set
    var previewSceneBatchIndex by mutableIntStateOf(0)
        private set

    var playlistRefreshTick by mutableIntStateOf(0)
    var sceneRefreshTick by mutableIntStateOf(0)
    var refreshSpin by mutableIntStateOf(0)

    // 触底分页请求回调（由 rememberDiscoverCurationState 绑定，内含跨分类切换竞态校验）
    internal var onRequestLoadMorePlaylists: (() -> Unit)? = null
    internal var onRequestLoadMoreScenes: (() -> Unit)? = null

    // L2 内容区统一方向感知平滑切换令牌
    var contentSwitchSeq by mutableIntStateOf(0)
        private set
    var contentSwitchDirection by mutableIntStateOf(1)
        private set

    val isCurrentTabLoading: Boolean
        get() = when (activeTab) {
            DiscoverCurationTab.PLAYLISTS -> playlistsLoading
            DiscoverCurationTab.SCENES -> scenesLoading
        }

    fun requestLoadMorePlaylists() {
        onRequestLoadMorePlaylists?.invoke()
    }

    fun requestLoadMoreScenes() {
        onRequestLoadMoreScenes?.invoke()
    }

    fun applySpecialSnapshot(snapshot: HomeViewModel.PagedPlaylistSnapshot) {
        specialPlaylists = snapshot.items
        specialHasMore = snapshot.hasMore
        specialTotalCount = snapshot.totalCount
        playlistsLoadFailed = snapshot.failed && snapshot.items.isEmpty()
        playlistsLoadMoreFailed = snapshot.failed && snapshot.items.isNotEmpty()
    }

    fun applyEffectSnapshot(snapshot: HomeViewModel.PagedPlaylistSnapshot) {
        effectPlaylists = snapshot.items
        effectHasMore = snapshot.hasMore
        effectTotalCount = snapshot.totalCount
        playlistsLoadFailed = snapshot.failed && snapshot.items.isEmpty()
        playlistsLoadMoreFailed = snapshot.failed && snapshot.items.isNotEmpty()
    }

    fun applyScenePoolSnapshot(snapshot: HomeViewModel.PagedScenePoolSnapshot) {
        sceneRawEntries = snapshot.entries
        sceneHasMore = snapshot.hasMore
        scenesLoadFailed = snapshot.failed && snapshot.entries.isEmpty()
        scenesLoadMoreFailed = snapshot.failed && snapshot.entries.isNotEmpty()
    }

    fun selectTab(next: DiscoverCurationTab) {
        if (next == activeTab) return
        val dir = if (next.ordinal >= activeTab.ordinal) 1 else -1
        activeTab = next
        onPersistTabName(next.name)
        bumpContentSwitch(dir)
    }

    fun selectPlaylistMode(nextMode: String, directionHint: Int = 1) {
        if (nextMode == playlistMode) return
        playlistMode = nextMode
        playlistsLoadFailed = false
        playlistsLoadMoreFailed = false
        playlistsLoadingMore = false
        onPersistPlaylistMode(nextMode)
        bumpContentSwitch(directionHint)
    }

    fun selectPlaylistTag(tagId: Int, orderedTagIds: List<Int>, recordRecent: Boolean = true) {
        val modeChanged = playlistMode != "special"
        if (!modeChanged && tagId == selectedTagId) return
        val prevIdx = orderedTagIds.indexOf(selectedTagId)
        val nextIdx = orderedTagIds.indexOf(tagId)
        val dir = if (!modeChanged && prevIdx >= 0 && nextIdx >= 0 && nextIdx < prevIdx) -1 else 1
        playlistMode = "special"
        selectedTagId = tagId
        playlistsLoadFailed = false
        playlistsLoadMoreFailed = false
        playlistsLoadingMore = false
        onPersistPlaylistMode("special")
        onPersistTagId(tagId)
        if (recordRecent && tagId > 0) {
            recentTagIds = (listOf(tagId) + recentTagIds.filterNot { it == tagId }).take(6)
        }
        bumpContentSwitch(dir)
    }

    fun selectPlaylistSort(nextSort: Int) {
        val normalized = normalizeSpecialPlaylistSort(nextSort)
        if (normalized == playlistSort) return
        val prevIdx = CURATION_PLAYLIST_SORTS.indexOfFirst { it.first == playlistSort }.coerceAtLeast(0)
        val nextIdx = CURATION_PLAYLIST_SORTS.indexOfFirst { it.first == normalized }.coerceAtLeast(0)
        playlistSort = normalized
        playlistsLoadFailed = false
        playlistsLoadMoreFailed = false
        playlistsLoadingMore = false
        onPersistPlaylistSort(normalized)
        bumpContentSwitch(if (nextIdx >= prevIdx) 1 else -1)
    }

    fun selectSceneCategory(sceneId: String, orderedSceneIds: List<String>) {
        if (sceneId == selectedSceneId) return
        val prevIdx = orderedSceneIds.indexOf(selectedSceneId)
        val nextIdx = orderedSceneIds.indexOf(sceneId)
        val dir = if (prevIdx >= 0 && nextIdx >= 0 && nextIdx < prevIdx) -1 else 1
        selectedSceneId = sceneId
        selectedSceneSubTagId = 0
        scenesLoadFailed = false
        scenesLoadMoreFailed = false
        scenesLoadingMore = false
        onPersistSceneId(sceneId)
        onPersistSceneSubTagId(0)
        bumpContentSwitch(dir)
    }

    internal fun adoptDefaultSceneCategory(sceneId: String) {
        if (selectedSceneId.isBlank() && sceneId.isNotBlank()) {
            selectedSceneId = sceneId
            onPersistSceneId(sceneId)
        }
    }

    fun selectSceneSubTag(tagId: Int, orderedSubTagIds: List<Int>) {
        if (tagId == selectedSceneSubTagId) return
        val prevIdx = orderedSubTagIds.indexOf(selectedSceneSubTagId)
        val nextIdx = orderedSubTagIds.indexOf(tagId)
        val dir = if (prevIdx >= 0 && nextIdx >= 0 && nextIdx < prevIdx) -1 else 1
        selectedSceneSubTagId = tagId
        scenesLoadFailed = false
        scenesLoadMoreFailed = false
        scenesLoadingMore = false
        onPersistSceneSubTagId(tagId)
        bumpContentSwitch(dir)
    }

    internal fun resetSceneSubTagQuietly(tagId: Int) {
        if (selectedSceneSubTagId != tagId) {
            selectedSceneSubTagId = tagId
            onPersistSceneSubTagId(tagId)
        }
    }

    fun selectSceneSort(nextSort: String) {
        if (nextSort == sceneSortKey) return
        val prevIdx = CURATION_SCENE_SORTS.indexOfFirst { it.first == sceneSortKey }.coerceAtLeast(0)
        val nextIdx = CURATION_SCENE_SORTS.indexOfFirst { it.first == nextSort }.coerceAtLeast(0)
        sceneSortKey = nextSort
        onPersistSceneSort(nextSort)
        bumpContentSwitch(if (nextIdx >= prevIdx) 1 else -1)
    }

    fun triggerManualRefresh() {
        if (!isCurrentTabLoading) {
            refreshSpin += 1
            when (activeTab) {
                DiscoverCurationTab.PLAYLISTS -> {
                    previewPlaylistBatchIndex = 0
                    playlistsLoadFailed = false
                    playlistsLoadMoreFailed = false
                    playlistRefreshTick += 1
                }
                DiscoverCurationTab.SCENES -> {
                    previewSceneBatchIndex = 0
                    scenesLoadFailed = false
                    scenesLoadMoreFailed = false
                    sceneRefreshTick += 1
                }
            }
        }
    }

    /**
     * 发现页预览态换一批：若已缓存歌单/场景数量多于单页预览容量，则优先 0ms 轮换下一批封面并伴随轻微过渡；
     * 轮换完整池后自动发起一次强制网络刷新。
     */
    fun triggerPreviewBatchRefresh(previewBatchSize: Int) {
        if (isCurrentTabLoading) return
        refreshSpin += 1
        val safeBatch = previewBatchSize.coerceAtLeast(1)
        when (activeTab) {
            DiscoverCurationTab.PLAYLISTS -> {
                val total = specialPlaylists.size
                val totalBatches = if (total > safeBatch) (total + safeBatch - 1) / safeBatch else 1
                if (totalBatches > 1 && previewPlaylistBatchIndex + 1 < totalBatches) {
                    previewPlaylistBatchIndex += 1
                    bumpContentSwitch(1)
                } else {
                    previewPlaylistBatchIndex = 0
                    playlistRefreshTick += 1
                }
            }
            DiscoverCurationTab.SCENES -> {
                val total = sceneCategories.size
                val totalBatches = if (total > safeBatch) (total + safeBatch - 1) / safeBatch else 1
                if (totalBatches > 1 && previewSceneBatchIndex + 1 < totalBatches) {
                    previewSceneBatchIndex += 1
                    bumpContentSwitch(1)
                } else {
                    previewSceneBatchIndex = 0
                    sceneRefreshTick += 1
                }
            }
        }
    }

    fun triggerExternalRefreshIfLoaded() {
        if (hasEnteredViewport) {
            previewPlaylistBatchIndex = 0
            previewSceneBatchIndex = 0
            playlistRefreshTick += 1
            sceneRefreshTick += 1
        }
    }

    private fun bumpContentSwitch(direction: Int) {
        contentSwitchDirection = if (direction >= 0) 1 else -1
        contentSwitchSeq += 1
    }
}

@Composable
internal fun rememberDiscoverCurationState(
    viewModel: HomeViewModel,
    initialTab: DiscoverCurationTab = DiscoverCurationTab.PLAYLISTS,
    initialSceneId: String = "",
    isPreviewMode: Boolean = false
): DiscoverCurationState {
    var savedTabName by rememberSaveable(initialTab.name, isPreviewMode) {
        mutableStateOf(initialTab.name)
    }
    var savedPlaylistMode by rememberSaveable(isPreviewMode) { mutableStateOf("special") }
    var savedTagId by rememberSaveable(isPreviewMode) { mutableIntStateOf(0) }
    var savedPlaylistSort by rememberSaveable(isPreviewMode) { mutableIntStateOf(1) }
    var savedSceneId by rememberSaveable(initialSceneId, isPreviewMode) {
        mutableStateOf(initialSceneId)
    }
    var savedSceneSubTagId by rememberSaveable(isPreviewMode) { mutableIntStateOf(0) }
    var savedSceneSort by rememberSaveable(isPreviewMode) { mutableStateOf("hot") }
    val loadMoreScope = androidx.compose.runtime.rememberCoroutineScope()

    val state = remember(isPreviewMode, initialTab, initialSceneId) {
        DiscoverCurationState(
            isPreviewMode = isPreviewMode,
            initialTabName = savedTabName,
            initialPlaylistMode = if (isPreviewMode) "special" else savedPlaylistMode,
            initialTagId = if (isPreviewMode) 0 else savedTagId,
            initialPlaylistSort = if (isPreviewMode) 1 else savedPlaylistSort,
            initialSceneId = savedSceneId,
            initialSceneSubTagId = savedSceneSubTagId,
            initialSceneSort = savedSceneSort,
            onPersistTabName = { savedTabName = it },
            onPersistPlaylistMode = { savedPlaylistMode = it },
            onPersistTagId = { savedTagId = it },
            onPersistPlaylistSort = { savedPlaylistSort = it },
            onPersistSceneId = { savedSceneId = it },
            onPersistSceneSubTagId = { savedSceneSubTagId = it },
            onPersistSceneSort = { savedSceneSort = it }
        ).also { s ->
            // 同步首帧预读内存中已有分页缓存（进出独立页或返回发现页 0ms 瞬现、零闪烁）
            viewModel.peekCachedTopSpecialPage(s.selectedTagId, s.playlistSort)?.let(s::applySpecialSnapshot)

            val cachedScenes = viewModel.peekCachedSceneCategories()
            if (cachedScenes.isNotEmpty()) {
                val orderedScenes = sortSceneCategoriesForTimeOfDay(cachedScenes)
                s.sceneCategories = orderedScenes
                if (s.selectedSceneId.isBlank()) {
                    s.adoptDefaultSceneCategory(orderedScenes.first().id)
                }
            }

            if (!isPreviewMode) {
                val cachedTags = viewModel.peekCachedPlaylistTags()
                if (cachedTags.isNotEmpty()) s.playlistTags = cachedTags
                val cachedThemes = viewModel.peekCachedThemePlaylists()
                if (cachedThemes.isNotEmpty()) s.themePlaylists = cachedThemes
                viewModel.peekCachedSoundEffectPage()?.let(s::applyEffectSnapshot)
                if (s.selectedSceneId.isNotBlank()) {
                    viewModel.peekCachedSceneSubTagCatalog(s.selectedSceneId)?.let { cat ->
                        s.sceneSubTags = cat.subTags
                        s.sceneHasOfficialAllPool = cat.officialAllTagIds.isNotEmpty()
                    }
                    viewModel.peekCachedScenePlaylistPool(s.selectedSceneId, s.selectedSceneSubTagId)
                        ?.let(s::applyScenePoolSnapshot)
                }
            }
        }
    }

    // 绑定分页追加回调（发起前锁定目标键，返回后比对防止快速切换跨类目串页）
    state.onRequestLoadMorePlaylists = remember(state, viewModel, loadMoreScope) {
        {
            if (!state.isPreviewMode && !state.playlistsLoading && !state.playlistsLoadingMore) {
                val mode = state.playlistMode
                val tagId = state.selectedTagId
                val sort = state.playlistSort
                val canLoad = when (mode) {
                    "special" -> state.specialHasMore && state.specialPlaylists.isNotEmpty()
                    "effect" -> state.effectHasMore && state.effectPlaylists.isNotEmpty()
                    else -> false
                }
                if (canLoad) {
                    state.playlistsLoadingMore = true
                    state.playlistsLoadMoreFailed = false
                    loadMoreScope.launch {
                        try {
                            when (mode) {
                                "special" -> {
                                    val snap = viewModel.loadTopSpecialPlaylistsPage(
                                        categoryId = tagId,
                                        sort = sort,
                                        loadMore = true
                                    )
                                    if (state.playlistMode == "special" && state.selectedTagId == tagId && state.playlistSort == sort) {
                                        state.applySpecialSnapshot(snap)
                                    }
                                }
                                "effect" -> {
                                    val snap = viewModel.loadSoundEffectPlaylistsPage(loadMore = true)
                                    if (state.playlistMode == "effect") {
                                        state.applyEffectSnapshot(snap)
                                    }
                                }
                            }
                        } finally {
                            if (state.playlistMode == mode && (mode != "special" || (state.selectedTagId == tagId && state.playlistSort == sort))) {
                                state.playlistsLoadingMore = false
                            }
                        }
                    }
                }
            }
        }
    }

    state.onRequestLoadMoreScenes = remember(state, viewModel, loadMoreScope) {
        {
            if (!state.isPreviewMode &&
                !state.scenesLoading &&
                !state.scenesLoadingMore &&
                state.sceneHasMore &&
                state.sceneRawEntries.isNotEmpty() &&
                state.selectedSceneId.isNotBlank()
            ) {
                val sid = state.selectedSceneId
                val sTitle = state.sceneCategories.firstOrNull { it.id == sid }?.name.orEmpty()
                val subId = state.selectedSceneSubTagId
                state.scenesLoadingMore = true
                state.scenesLoadMoreFailed = false
                loadMoreScope.launch {
                    try {
                        val snap = viewModel.loadScenePlaylistsPage(
                            sceneId = sid,
                            sceneTitle = sTitle,
                            tagId = subId,
                            loadMore = true
                        )
                        if (state.selectedSceneId == sid && state.selectedSceneSubTagId == subId) {
                            state.applyScenePoolSnapshot(snap)
                        }
                    } finally {
                        if (state.selectedSceneId == sid && state.selectedSceneSubTagId == subId) {
                            state.scenesLoadingMore = false
                        }
                    }
                }
            }
        }
    }

    var lastConsumedPlaylistTick by remember(state) { mutableIntStateOf(state.playlistRefreshTick) }
    var lastConsumedSceneTick by remember(state) { mutableIntStateOf(state.sceneRefreshTick) }

    // 1. 「精选」通道按需加载（发现页仅加载推荐歌单，独立页按需加载标签/主题/音效/分类及排序歌单）
    LaunchedEffect(
        state,
        state.hasEnteredViewport,
        state.activeTab,
        state.playlistMode,
        state.selectedTagId,
        state.playlistSort,
        state.playlistRefreshTick
    ) {
        if (!state.hasEnteredViewport || state.activeTab != DiscoverCurationTab.PLAYLISTS) return@LaunchedEffect
        val force = state.playlistRefreshTick > lastConsumedPlaylistTick
        lastConsumedPlaylistTick = state.playlistRefreshTick

        val effectiveMode = if (state.isPreviewMode) "special" else state.playlistMode
        val effectiveTagId = if (state.isPreviewMode) 0 else state.selectedTagId
        val effectiveSort = if (state.isPreviewMode) 1 else state.playlistSort

        if (!state.isPreviewMode && state.playlistTags.isEmpty()) {
            val cachedTags = viewModel.peekCachedPlaylistTags()
            if (cachedTags.isNotEmpty()) {
                state.playlistTags = cachedTags
            }
        }

        val targetCacheHit = when (effectiveMode) {
            "special" -> {
                val cached = viewModel.peekCachedTopSpecialPage(effectiveTagId, effectiveSort)
                if (cached != null) {
                    state.applySpecialSnapshot(cached)
                    true
                } else {
                    if (!force) {
                        state.specialPlaylists = emptyList()
                        state.specialHasMore = false
                        state.specialTotalCount = 0
                    }
                    false
                }
            }
            "theme" -> {
                val cached = viewModel.peekCachedThemePlaylists()
                if (cached.isNotEmpty()) {
                    state.themePlaylists = cached
                    state.playlistsLoadFailed = false
                    true
                } else {
                    false
                }
            }
            else -> {
                val cached = viewModel.peekCachedSoundEffectPage()
                if (cached != null) {
                    state.applyEffectSnapshot(cached)
                    true
                } else {
                    if (!force) {
                        state.effectPlaylists = emptyList()
                        state.effectHasMore = false
                        state.effectTotalCount = 0
                    }
                    false
                }
            }
        }

        val needsTagsFetch = !state.isPreviewMode &&
            (state.playlistTags.size <= 2 || (force && effectiveMode == "special"))
        if (force || !targetCacheHit) {
            state.playlistsLoading = true
            state.playlistsLoadFailed = false
            state.playlistsLoadMoreFailed = false
            state.playlistsLoadingMore = false
            if (!force && !state.isPreviewMode) {
                delay(80L)
            }
        }
        try {
            if (needsTagsFetch) {
                val loadedTags = viewModel.loadPlaylistTags(forceRefresh = force)
                if (loadedTags.isNotEmpty()) state.playlistTags = loadedTags
            }
            when (effectiveMode) {
                "special" -> {
                    val snap = viewModel.loadTopSpecialPlaylistsPage(
                        categoryId = effectiveTagId,
                        sort = effectiveSort,
                        loadMore = false,
                        forceRefresh = force
                    )
                    if (snap.items.isNotEmpty() || !targetCacheHit) {
                        state.applySpecialSnapshot(snap)
                    }
                }
                "theme" -> {
                    val loaded = viewModel.loadThemePlaylists(forceRefresh = force)
                    if (loaded.isNotEmpty() || !targetCacheHit) {
                        state.themePlaylists = loaded
                        state.playlistsLoadFailed = false
                    }
                }
                "effect" -> {
                    val snap = viewModel.loadSoundEffectPlaylistsPage(
                        loadMore = false,
                        forceRefresh = force
                    )
                    if (snap.items.isNotEmpty() || !targetCacheHit) {
                        state.applyEffectSnapshot(snap)
                    }
                }
            }
        } finally {
            state.playlistsLoading = false
        }
    }

    // 2. 「场景」通道按需加载（切换排序不再触发网络请求，直接对 sceneRawEntries 0ms 本地重排）
    LaunchedEffect(
        state,
        state.hasEnteredViewport,
        state.activeTab,
        state.selectedSceneId,
        state.selectedSceneSubTagId,
        state.sceneRefreshTick
    ) {
        if (!state.hasEnteredViewport || state.activeTab != DiscoverCurationTab.SCENES) return@LaunchedEffect
        val force = state.sceneRefreshTick > lastConsumedSceneTick
        lastConsumedSceneTick = state.sceneRefreshTick

        var activeId = state.selectedSceneId
        if (state.sceneCategories.isEmpty()) {
            val cachedCats = viewModel.peekCachedSceneCategories()
            if (cachedCats.isNotEmpty()) {
                val orderedCats = sortSceneCategoriesForTimeOfDay(cachedCats)
                state.sceneCategories = orderedCats
                if (activeId.isBlank()) {
                    activeId = orderedCats.first().id
                    state.adoptDefaultSceneCategory(activeId)
                }
            }
        }

        if (state.isPreviewMode) {
            val hasCats = state.sceneCategories.isNotEmpty()
            if (force || !hasCats) {
                state.scenesLoading = true
            }
            try {
                if (!hasCats || force) {
                    val cats = viewModel.loadSceneCategories(forceRefresh = force)
                    if (cats.isNotEmpty()) {
                        state.sceneCategories = sortSceneCategoriesForTimeOfDay(cats)
                    }
                }
            } finally {
                state.scenesLoading = false
            }
            return@LaunchedEffect
        }

        var targetSceneCacheHit = false
        if (activeId.isNotBlank()) {
            val cachedCat = viewModel.peekCachedSceneSubTagCatalog(activeId)
            if (cachedCat != null) {
                state.sceneSubTags = cachedCat.subTags
                state.sceneHasOfficialAllPool = cachedCat.officialAllTagIds.isNotEmpty()
            } else if (!force) {
                state.sceneSubTags = emptyList()
                state.sceneHasOfficialAllPool = false
            }
            val cachedPool = viewModel.peekCachedScenePlaylistPool(activeId, state.selectedSceneSubTagId)
            if (cachedPool != null) {
                state.applyScenePoolSnapshot(cachedPool)
                targetSceneCacheHit = true
            } else if (!force) {
                state.sceneRawEntries = emptyList()
                state.sceneHasMore = false
            }
        }

        if (force || !targetSceneCacheHit) {
            state.scenesLoading = true
            state.scenesLoadFailed = false
            state.scenesLoadMoreFailed = false
            state.scenesLoadingMore = false
            if (!force) {
                delay(70L)
            }
        }
        try {
            if (state.sceneCategories.isEmpty() || force) {
                val cats = viewModel.loadSceneCategories(forceRefresh = force)
                if (cats.isNotEmpty()) {
                    val orderedCats = sortSceneCategoriesForTimeOfDay(cats)
                    state.sceneCategories = orderedCats
                    if (activeId.isBlank()) {
                        activeId = orderedCats.first().id
                        state.adoptDefaultSceneCategory(activeId)
                    }
                }
            }
            if (activeId.isNotBlank()) {
                val activeTitle = state.sceneCategories.firstOrNull { it.id == activeId }?.name.orEmpty()
                val loadedCatalog = viewModel.loadSceneSubTagCatalog(activeId, sceneTitle = activeTitle, forceRefresh = force)
                state.sceneSubTags = loadedCatalog.subTags
                state.sceneHasOfficialAllPool = loadedCatalog.officialAllTagIds.isNotEmpty()
                val effectiveTagId = if (state.selectedSceneSubTagId > 0 &&
                    loadedCatalog.subTags.any { it.tagId == state.selectedSceneSubTagId }
                ) {
                    state.selectedSceneSubTagId
                } else {
                    0
                }
                if (effectiveTagId != state.selectedSceneSubTagId) {
                    state.resetSceneSubTagQuietly(effectiveTagId)
                }
                val loadedPool = viewModel.loadScenePlaylistsPage(
                    sceneId = activeId,
                    sceneTitle = activeTitle,
                    tagId = effectiveTagId,
                    loadMore = false,
                    forceRefresh = force
                )
                if (loadedPool.entries.isNotEmpty() || !targetSceneCacheHit) {
                    state.applyScenePoolSnapshot(loadedPool)
                }
            }
        } finally {
            state.scenesLoading = false
        }
    }

    return state
}

