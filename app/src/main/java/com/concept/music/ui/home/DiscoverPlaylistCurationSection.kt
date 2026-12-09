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
import com.concept.music.data.model.DiscoverCurationTab
import com.concept.music.data.model.PlaylistItem
import com.concept.music.data.model.PlaylistTagItem
import com.concept.music.data.model.SceneCategoryItem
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
import java.time.ZonedDateTime
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal val CURATION_SCENE_SORTS = listOf(
    "hot" to "最热",
    "rec" to "推荐",
    "new" to "最新"
)

private val CURATION_COVER_SCRIM_BRUSH = Brush.verticalGradient(
    listOf(Color.Transparent, Color.Black.copy(alpha = 0.56f))
)

private val PREVIEW_GALLERY_SCRIM_BRUSH = Brush.verticalGradient(
    0.00f to Color.Transparent,
    0.42f to Color.Black.copy(alpha = 0.16f),
    1.00f to Color.Black.copy(alpha = 0.78f)
)

internal fun formatCurationPlayCount(count: Long): String {
    if (count <= 0L) return ""
    return when {
        count >= 100_000_000L -> String.format(Locale.US, "%.1f亿", count / 100_000_000.0)
        count >= 10_000L -> String.format(Locale.US, "%.1f万", count / 10_000.0)
        else -> count.toString()
    }
}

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

/**
 * 按当前时刻对主题歌单做轻柔时段置顶（不丢弃任何官方主题）。
 */
internal fun sortThemePlaylistsForTimeOfDay(
    themes: List<ThemePlaylistItem>,
    hour: Int = currentChinaHour()
): List<ThemePlaylistItem> {
    if (themes.size <= 1) return themes
    val keywords = when (hour) {
        in 5..10 -> listOf("早", "晨", "通勤", "唤醒", "元气")
        in 11..17 -> listOf("工作", "学习", "午后", "咖啡", "专注")
        in 18..21 -> listOf("下班", "运动", "健身", "傍晚", "放松")
        else -> listOf("夜", "深夜", "助眠", "晚安", "独处", "治愈")
    }
    return themes
        .mapIndexed { idx, item ->
            val hay = "${item.title} ${item.subtitle} ${item.tag}".lowercase(Locale.ROOT)
            val hitIdx = keywords.indexOfFirst { kw -> hay.contains(kw) }
            Triple(item, if (hitIdx >= 0) hitIdx else Int.MAX_VALUE, idx)
        }
        .sortedWith(compareBy<Triple<ThemePlaylistItem, Int, Int>> { it.second }.thenBy { it.third })
        .map { it.first }
}

private fun <T> sliceCyclicPreviewBatch(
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
    initialSceneId: String,
    initialSceneSubTagId: Int,
    initialSceneSort: String,
    private val onPersistTabName: (String) -> Unit,
    private val onPersistPlaylistMode: (String) -> Unit,
    private val onPersistTagId: (Int) -> Unit,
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
    var selectedSceneId by mutableStateOf(initialSceneId)
        private set
    var selectedSceneSubTagId by mutableIntStateOf(initialSceneSubTagId)
        private set
    var sceneSortKey by mutableStateOf(initialSceneSort)
        private set

    var playlistTags by mutableStateOf<List<PlaylistTagItem>>(emptyList())
    var specialPlaylists by mutableStateOf<List<PlaylistItem>>(emptyList())
    var themePlaylists by mutableStateOf<List<ThemePlaylistItem>>(emptyList())
    var effectPlaylists by mutableStateOf<List<PlaylistItem>>(emptyList())

    var sceneCategories by mutableStateOf<List<SceneCategoryItem>>(emptyList())
    var sceneSubTags by mutableStateOf<List<SceneSubTagItem>>(emptyList())
    var scenePlaylists by mutableStateOf<List<PlaylistItem>>(emptyList())

    // 最近选择的歌单分类标签（用于独立页分类抽屉「最近使用」快速回切）
    var recentTagIds by mutableStateOf<List<Int>>(emptyList())
        private set

    // 发现页预览批次游标（点击刷新优先在本地缓存池丝滑换一批，轮完一圈后再触发强制联网刷新）
    var previewPlaylistBatchIndex by mutableIntStateOf(0)
        private set
    var previewSceneBatchIndex by mutableIntStateOf(0)
        private set

    var playlistsLoading by mutableStateOf(false)
    var scenesLoading by mutableStateOf(false)

    var playlistRefreshTick by mutableIntStateOf(0)
    var sceneRefreshTick by mutableIntStateOf(0)
    var refreshSpin by mutableIntStateOf(0)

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
        onPersistPlaylistMode("special")
        onPersistTagId(tagId)
        if (recordRecent && tagId > 0) {
            recentTagIds = (listOf(tagId) + recentTagIds.filterNot { it == tagId }).take(6)
        }
        bumpContentSwitch(dir)
    }

    fun selectSceneCategory(sceneId: String, orderedSceneIds: List<String>) {
        if (sceneId == selectedSceneId) return
        val prevIdx = orderedSceneIds.indexOf(selectedSceneId)
        val nextIdx = orderedSceneIds.indexOf(sceneId)
        val dir = if (prevIdx >= 0 && nextIdx >= 0 && nextIdx < prevIdx) -1 else 1
        selectedSceneId = sceneId
        selectedSceneSubTagId = 0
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
                    playlistRefreshTick += 1
                }
                DiscoverCurationTab.SCENES -> {
                    previewSceneBatchIndex = 0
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
    var savedSceneId by rememberSaveable(initialSceneId, isPreviewMode) {
        mutableStateOf(initialSceneId)
    }
    var savedSceneSubTagId by rememberSaveable(isPreviewMode) { mutableIntStateOf(0) }
    var savedSceneSort by rememberSaveable(isPreviewMode) { mutableStateOf("hot") }

    val state = remember(isPreviewMode, initialTab, initialSceneId) {
        DiscoverCurationState(
            isPreviewMode = isPreviewMode,
            initialTabName = savedTabName,
            initialPlaylistMode = if (isPreviewMode) "special" else savedPlaylistMode,
            initialTagId = if (isPreviewMode) 0 else savedTagId,
            initialSceneId = savedSceneId,
            initialSceneSubTagId = savedSceneSubTagId,
            initialSceneSort = savedSceneSort,
            onPersistTabName = { savedTabName = it },
            onPersistPlaylistMode = { savedPlaylistMode = it },
            onPersistTagId = { savedTagId = it },
            onPersistSceneId = { savedSceneId = it },
            onPersistSceneSubTagId = { savedSceneSubTagId = it },
            onPersistSceneSort = { savedSceneSort = it }
        ).also { s ->
            // 同步首帧预读内存中已有缓存（进出独立页或返回发现页 0ms 瞬现、零闪烁）
            val cachedSpecial = viewModel.peekCachedTopSpecialPlaylists(s.selectedTagId, 1)
            if (cachedSpecial.isNotEmpty()) s.specialPlaylists = cachedSpecial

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
                val cachedEffects = viewModel.peekCachedSoundEffectPlaylists()
                if (cachedEffects.isNotEmpty()) s.effectPlaylists = cachedEffects
                if (s.selectedSceneId.isNotBlank()) {
                    val cachedSubTags = viewModel.peekCachedSceneSubTags(s.selectedSceneId)
                    if (cachedSubTags.isNotEmpty()) s.sceneSubTags = cachedSubTags
                    val cachedScenePls = viewModel.peekCachedScenePlaylists(
                        s.selectedSceneId,
                        s.sceneSortKey,
                        s.selectedSceneSubTagId
                    )
                    if (cachedScenePls.isNotEmpty()) s.scenePlaylists = cachedScenePls
                }
            }
        }
    }

    var lastConsumedPlaylistTick by remember(state) { mutableIntStateOf(state.playlistRefreshTick) }
    var lastConsumedSceneTick by remember(state) { mutableIntStateOf(state.sceneRefreshTick) }

    // 1. 「精选」通道按需加载（发现页仅加载推荐歌单，独立页按需加载标签/主题/音效/分类歌单）
    LaunchedEffect(
        state,
        state.hasEnteredViewport,
        state.activeTab,
        state.playlistMode,
        state.selectedTagId,
        state.playlistRefreshTick
    ) {
        if (!state.hasEnteredViewport || state.activeTab != DiscoverCurationTab.PLAYLISTS) return@LaunchedEffect
        val force = state.playlistRefreshTick > lastConsumedPlaylistTick
        lastConsumedPlaylistTick = state.playlistRefreshTick

        val effectiveMode = if (state.isPreviewMode) "special" else state.playlistMode
        val effectiveTagId = if (state.isPreviewMode) 0 else state.selectedTagId

        if (!state.isPreviewMode && state.playlistTags.isEmpty()) {
            val cachedTags = viewModel.peekCachedPlaylistTags()
            if (cachedTags.isNotEmpty()) {
                state.playlistTags = cachedTags
            }
        }

        val targetCacheHit = when (effectiveMode) {
            "special" -> {
                val cached = viewModel.peekCachedTopSpecialPlaylists(effectiveTagId, 1)
                if (cached.isNotEmpty()) state.specialPlaylists = cached
                cached.isNotEmpty()
            }
            "theme" -> {
                val cached = viewModel.peekCachedThemePlaylists()
                if (cached.isNotEmpty()) state.themePlaylists = cached
                cached.isNotEmpty()
            }
            else -> {
                val cached = viewModel.peekCachedSoundEffectPlaylists()
                if (cached.isNotEmpty()) state.effectPlaylists = cached
                cached.isNotEmpty()
            }
        }

        val needsTagsFetch = !state.isPreviewMode &&
            (state.playlistTags.size <= 2 || (force && effectiveMode == "special"))
        if (force || !targetCacheHit) {
            state.playlistsLoading = true
        }
        try {
            if (needsTagsFetch) {
                val loadedTags = viewModel.loadPlaylistTags(forceRefresh = force)
                if (loadedTags.isNotEmpty()) state.playlistTags = loadedTags
            }
            when (effectiveMode) {
                "special" -> {
                    val loaded = viewModel.loadTopSpecialPlaylists(
                        categoryId = effectiveTagId,
                        sort = 1,
                        forceRefresh = force
                    )
                    if (loaded.isNotEmpty() || !targetCacheHit) state.specialPlaylists = loaded
                }
                "theme" -> {
                    val loaded = viewModel.loadThemePlaylists(forceRefresh = force)
                    if (loaded.isNotEmpty() || !targetCacheHit) state.themePlaylists = loaded
                }
                "effect" -> {
                    val loaded = viewModel.loadSoundEffectPlaylists(forceRefresh = force)
                    if (loaded.isNotEmpty() || !targetCacheHit) state.effectPlaylists = loaded
                }
            }
        } finally {
            state.playlistsLoading = false
        }
    }

    // 2. 「场景」通道按需加载（发现页仅加载场景氛围封面，独立页额外加载子标签与场景歌单）
    LaunchedEffect(
        state,
        state.hasEnteredViewport,
        state.activeTab,
        state.selectedSceneId,
        state.selectedSceneSubTagId,
        state.sceneSortKey,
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
            val cachedSubs = viewModel.peekCachedSceneSubTags(activeId)
            if (cachedSubs.isNotEmpty()) state.sceneSubTags = cachedSubs
            val cachedPls = viewModel.peekCachedScenePlaylists(activeId, state.sceneSortKey, state.selectedSceneSubTagId)
            if (cachedPls.isNotEmpty()) {
                state.scenePlaylists = cachedPls
                targetSceneCacheHit = true
            }
        }

        if (force || !targetSceneCacheHit) {
            state.scenesLoading = true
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
                val loadedSubs = viewModel.loadSceneSubTags(activeId, forceRefresh = force)
                state.sceneSubTags = loadedSubs
                val effectiveTagId = if (state.selectedSceneSubTagId > 0 && loadedSubs.any { it.tagId == state.selectedSceneSubTagId }) {
                    state.selectedSceneSubTagId
                } else {
                    0
                }
                if (effectiveTagId != state.selectedSceneSubTagId) {
                    state.resetSceneSubTagQuietly(effectiveTagId)
                }
                val loadedPls = viewModel.loadScenePlaylists(
                    sceneId = activeId,
                    sort = state.sceneSortKey,
                    tagId = effectiveTagId,
                    forceRefresh = force
                )
                if (loadedPls.isNotEmpty() || !targetSceneCacheHit) {
                    state.scenePlaylists = loadedPls
                }
            }
        } finally {
            state.scenesLoading = false
        }
    }

    return state
}

/**
 * 「灵感歌单」L2 内容区丝滑方向切换 GPU 修饰符：
 * - 临界阻尼零过冲 `ConceptMotion.categoryContentSpring` + 亚像素收敛阈值；
 * - Android 12+ 相位包络水平微虚化（峰值 `4.5dp`，进度 `>= 85%` 提前归零释放 RenderEffect）；
 * - 稳态零 RenderNode 快路径，静止浏览时 0 离屏图层开销。
 */
@Composable
internal fun rememberDiscoverCurationSwitchModifier(
    switchSeq: Int,
    direction: Int
): Modifier {
    val reducedMotion = LocalReducedMotionEnabled.current
    var prevSeq by remember { mutableIntStateOf(switchSeq) }
    val anim = remember {
        Animatable(
            initialValue = 1f,
            visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
        )
    }
    val dir = if (direction >= 0) 1 else -1

    LaunchedEffect(switchSeq, reducedMotion) {
        if (switchSeq != prevSeq) {
            prevSeq = switchSeq
            anim.snapTo(0f)
            if (reducedMotion) {
                anim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 85, easing = ConceptMotion.EmphasizedDecelerate)
                )
            } else {
                anim.animateTo(
                    targetValue = 1f,
                    animationSpec = ConceptMotion.categoryContentSpring(
                        visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
                    )
                )
            }
        }
    }

    val isTransitionActive by remember(switchSeq) {
        derivedStateOf { switchSeq != prevSeq || anim.value < 0.999f }
    }
    if (!isTransitionActive) return Modifier

    val isLegacyApi = android.os.Build.VERSION.SDK_INT <= android.os.Build.VERSION_CODES.R
    return Modifier.graphicsLayer {
        val rawP = if (switchSeq != prevSeq) 0f else anim.value
        val clampedP = rawP.coerceIn(0f, 1f)
        val inv = 1f - clampedP
        if (inv > 0.001f) {
            val fullW = size.width.takeIf { it > 0f } ?: (360f * density)
            val maxShiftPx = minOf(fullW * 0.11f, 38f * density)
            translationX = if (reducedMotion) 0f else dir * inv * maxShiftPx
            translationY = 0f
            scaleX = 1f
            scaleY = 1f
            alpha = if (isLegacyApi && !reducedMotion) 1f else (0.48f + 0.52f * clampedP).coerceIn(0f, 1f)
            val blurX = if (!isLegacyApi && !reducedMotion && !BuildConfig.IS_CAR_FLAVOR) {
                computeSoftCategoryBlurPx(progress = clampedP, density = density, maxBlurDp = 4.5f)
            } else {
                0f
            }
            compositingStrategy = if (blurX > 0f) CompositingStrategy.Auto else CompositingStrategy.ModulateAlpha
            applyDirectionalMotionBlur(blurX = blurX, blurY = if (blurX > 0f) 0.5f else 0f)
        } else {
            translationX = 0f
            translationY = 0f
            scaleX = 1f
            scaleY = 1f
            alpha = 1f
            compositingStrategy = CompositingStrategy.Auto
            applyDirectionalMotionBlur(blurX = 0f, blurY = 0f)
        }
    }
}

/**
 * 发现页「灵感歌单」极简封面预览模块（位于精选场景电台正下方）：
 * - 保留「灵感歌单」标题、右侧「刷新 + 独立页入口图标」与双 Tab（精选 ↔ 场景）；
 * - 彻底移除「精选/主题/音效」分段栏及所有分类标签筛选条，仅展示局部精选封面画廊（手机 3×2 / 平板 4×2）；
 * - 「精选」展示推荐歌单封面，点击直达歌单详情；「场景」按时段智能排序展示场景氛围封面，点击直达独立页对应场景。
 */
internal fun LazyListScope.discoverCurationSectionItems(
    state: DiscoverCurationState,
    isLargeScreen: Boolean,
    l2SwipeController: CategoryL2SwipeController,
    l2RowModifier: Modifier,
    onOpenPlaylist: (String) -> Unit,
    onOpenStandalonePage: (tab: DiscoverCurationTab, sceneId: String) -> Unit
) {
    val previewColumns = if (isLargeScreen) 4 else 3
    val previewCount = previewColumns * 2

    // 1. 模块头部：L0 标题 + 右侧「刷新 + 独立页入口」+ L1 双 Tab（精选 ↔ 场景）
    item(key = "discover_curation_header", contentType = "discover_curation_header") {
        LaunchedEffect(Unit) {
            state.hasEnteredViewport = true
        }
        DiscoverCurationPreviewHeaderBlock(
            state = state,
            previewBatchSize = previewCount,
            l2SwipeController = l2SwipeController,
            onOpenStandalonePage = { onOpenStandalonePage(state.activeTab, "") }
        )
    }

    // 2. L2 局部纯封面画廊（固定 2 行：手机 3×2 = 6 张，平板 4×2 = 8 张，无分类筛选噪音）
    when (state.activeTab) {
        DiscoverCurationTab.PLAYLISTS -> {
            val previewPlaylists = sliceCyclicPreviewBatch(
                items = state.specialPlaylists,
                batchSize = previewCount,
                batchIndex = state.previewPlaylistBatchIndex
            )
            when {
                state.playlistsLoading && previewPlaylists.isEmpty() -> {
                    item(key = "discover_curation_loading_preview_pl", contentType = "discover_curation_placeholder") {
                        DiscoverCurationLoadingPlaceholder(
                            accent = discoverCurationTabAccent(DiscoverCurationTab.PLAYLISTS),
                            compact = true,
                            modifier = l2RowModifier
                        )
                    }
                }
                previewPlaylists.isEmpty() -> {
                    item(key = "discover_curation_empty_preview_pl", contentType = "discover_curation_placeholder") {
                        DiscoverCurationEmptyPlaceholder(
                            message = "暂未获取到推荐歌单",
                            accent = discoverCurationTabAccent(DiscoverCurationTab.PLAYLISTS),
                            onRetry = { state.triggerManualRefresh() },
                            compact = true,
                            modifier = l2RowModifier
                        )
                    }
                }
                else -> {
                    val rows = previewPlaylists.chunked(previewColumns)
                    itemsIndexed(
                        items = rows,
                        key = { rowIdx, row ->
                            "curation_preview_pl_${state.previewPlaylistBatchIndex}_${rowIdx}_${row.firstOrNull()?.id.orEmpty()}"
                        },
                        contentType = { _, _ -> "curation_preview_cover_row" }
                    ) { _, rowItems ->
                        Row(
                            modifier = l2RowModifier
                                .fillMaxWidth()
                                .padding(bottom = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            rowItems.forEach { pl ->
                                DiscoverPreviewPlaylistCoverCard(
                                    playlist = pl,
                                    onClick = { onOpenPlaylist(pl.id) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            repeat(previewColumns - rowItems.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
        DiscoverCurationTab.SCENES -> {
            val previewScenes = sliceCyclicPreviewBatch(
                items = state.sceneCategories,
                batchSize = previewCount,
                batchIndex = state.previewSceneBatchIndex
            )
            when {
                state.scenesLoading && previewScenes.isEmpty() -> {
                    item(key = "discover_curation_loading_preview_scene", contentType = "discover_curation_placeholder") {
                        DiscoverCurationLoadingPlaceholder(
                            accent = discoverCurationTabAccent(DiscoverCurationTab.SCENES),
                            compact = true,
                            modifier = l2RowModifier
                        )
                    }
                }
                previewScenes.isEmpty() -> {
                    item(key = "discover_curation_empty_preview_scene", contentType = "discover_curation_placeholder") {
                        DiscoverCurationEmptyPlaceholder(
                            message = "暂未获取到场景氛围",
                            accent = discoverCurationTabAccent(DiscoverCurationTab.SCENES),
                            onRetry = { state.triggerManualRefresh() },
                            compact = true,
                            modifier = l2RowModifier
                        )
                    }
                }
                else -> {
                    val rows = previewScenes.chunked(previewColumns)
                    itemsIndexed(
                        items = rows,
                        key = { rowIdx, row ->
                            "curation_preview_scene_${state.previewSceneBatchIndex}_${rowIdx}_${row.firstOrNull()?.id.orEmpty()}"
                        },
                        contentType = { _, _ -> "curation_preview_cover_row" }
                    ) { _, rowItems ->
                        Row(
                            modifier = l2RowModifier
                                .fillMaxWidth()
                                .padding(bottom = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            rowItems.forEach { scene ->
                                DiscoverPreviewSceneCoverCard(
                                    scene = scene,
                                    onClick = { onOpenStandalonePage(DiscoverCurationTab.SCENES, scene.id) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            repeat(previewColumns - rowItems.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoverCurationPreviewHeaderBlock(
    state: DiscoverCurationState,
    previewBatchSize: Int,
    l2SwipeController: CategoryL2SwipeController,
    onOpenStandalonePage: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val playlistAccent = discoverCurationTabAccent(DiscoverCurationTab.PLAYLISTS)
    val sceneAccent = discoverCurationTabAccent(DiscoverCurationTab.SCENES)
    val activeAccent = discoverCurationTabAccent(state.activeTab)

    val topTabs = remember(playlistAccent, sceneAccent) {
        listOf(
            ConceptCategoryTabItem(
                key = DiscoverCurationTab.PLAYLISTS.name,
                label = DiscoverCurationTab.PLAYLISTS.label,
                accentColor = playlistAccent
            ),
            ConceptCategoryTabItem(
                key = DiscoverCurationTab.SCENES.name,
                label = DiscoverCurationTab.SCENES.label,
                accentColor = sceneAccent
            )
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp)
    ) {
        // L0：模块开放式标题栏 + 右侧「刷新图标 + 独立页入口图标」
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.Bottom,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .softClickable(onClick = onOpenStandalonePage)
                    .padding(end = 8.dp, top = 2.dp, bottom = 2.dp)
            ) {
                Text(
                    text = "灵感歌单",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 18.sp
                    )
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "/ ${state.activeTab.subtitle}",
                    color = activeAccent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 1.5.dp)
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // 刷新换一批
                Surface(
                    shape = CircleShape,
                    color = conceptFloatingCardColor(),
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .size(34.dp)
                        .semantics {
                            contentDescription = "换一批灵感歌单"
                            role = Role.Button
                        }
                        .softCardClickable(
                            shape = CircleShape,
                            enabled = !state.isCurrentTabLoading,
                            onClick = { state.triggerPreviewBatchRefresh(previewBatchSize) }
                        )
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        ConceptFluidRefreshIcon(
                            tint = activeAccent,
                            isRefreshing = state.isCurrentTabLoading,
                            spinTrigger = state.refreshSpin,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                // 独立页面入口（紧邻刷新按钮右侧）
                Surface(
                    shape = CircleShape,
                    color = conceptFloatingCardColor(),
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .size(34.dp)
                        .semantics {
                            contentDescription = "进入灵感歌单独立页"
                            role = Role.Button
                        }
                        .softCardClickable(
                            shape = CircleShape,
                            onClick = onOpenStandalonePage
                        )
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowOutward,
                            contentDescription = null,
                            tint = activeAccent,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }
        }

        // L1：精选 ↔ 场景 多彩流体指示条 Tab 栏 + L2 横滑上界锚定
        ConceptSlidingCategoryTabs(
            tabs = topTabs,
            selectedKey = state.activeTab.name,
            onSelectTab = { key ->
                val next = DiscoverCurationTab.fromKey(key)
                if (next != state.activeTab) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    state.selectTab(next)
                }
            },
            itemSpacing = 24.dp,
            fontSize = 14.sp,
            indicatorWidth = 20.dp,
            scrollable = false,
            modifier = Modifier
                .padding(bottom = 2.dp)
                .then(l2SwipeController.markL1BoundaryBottom())
        )
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f)
        )

        val showInlineProgress = when (state.activeTab) {
            DiscoverCurationTab.PLAYLISTS -> state.playlistsLoading && state.specialPlaylists.isNotEmpty()
            DiscoverCurationTab.SCENES -> state.scenesLoading && state.sceneCategories.isNotEmpty()
        }
        DiscoverSmoothCollapsibleContainer(expanded = showInlineProgress) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp)
                    .height(2.5.dp)
                    .clip(CircleShape),
                color = activeAccent,
                trackColor = activeAccent.copy(alpha = 0.14f)
            )
        }
    }
}

/**
 * 发现页「精选」预览纯封面卡：1:1 无外框圆角封面 + 柔和底影，视觉极致纯净
 */
@Composable
private fun DiscoverPreviewPlaylistCoverCard(
    playlist: PlaylistItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accentColor = remember(playlist.id, playlist.name) {
        when (abs(playlist.name.hashCode()) % 4) {
            0 -> ConceptPrimary
            1 -> ConceptVioletAccent
            2 -> ConceptMintAccent
            else -> ConceptCoralAccent
        }
    }
    val surfaceBg = conceptElevatedSurfaceColor()
    val fallbackBrush = remember(accentColor, surfaceBg) {
        Brush.linearGradient(listOf(accentColor.copy(alpha = 0.28f), surfaceBg))
    }
    val coverModel = rememberOptimizedAsyncImageModel(
        rawUrl = playlist.coverUrl,
        sizePx = 280,
        targetCdnSize = "240"
    )
    val shape = RoundedCornerShape(16.dp)

    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(shape)
            .background(fallbackBrush)
            .semantics {
                contentDescription = playlist.name
                role = Role.Button
            }
            .softCardClickable(shape = shape, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (coverModel != null) {
            AsyncImage(
                model = coverModel,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.Low,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.LibraryMusic,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(30.dp)
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(PREVIEW_GALLERY_SCRIM_BRUSH)
                .padding(horizontal = 8.dp, vertical = 7.dp)
        ) {
            Text(
                text = playlist.name,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 11.2.sp,
                    lineHeight = 14.5.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

internal fun sceneAtmosphereGradientColors(sceneName: String): List<Color> {
    return when {
        sceneName.contains("眠") || sceneName.contains("夜") || sceneName.contains("晚") ->
            listOf(Color(0xFF282E5E), Color(0xFF141834))
        sceneName.contains("运") || sceneName.contains("跑") || sceneName.contains("健身") ->
            listOf(Color(0xFFEB5757), Color(0xFFA82B4B))
        sceneName.contains("学") || sceneName.contains("工作") || sceneName.contains("专注") ->
            listOf(Color(0xFF24869E), Color(0xFF15435E))
        sceneName.contains("车") || sceneName.contains("通勤") || sceneName.contains("旅") ->
            listOf(Color(0xFF2F6EEB), Color(0xFF1A3A8A))
        sceneName.contains("咖啡") || sceneName.contains("午") || sceneName.contains("治愈") ->
            listOf(Color(0xFFD48836), Color(0xFF8C4918))
        else -> when (abs(sceneName.hashCode()) % 4) {
            0 -> listOf(ConceptPrimary, Color(0xFF193C8C))
            1 -> listOf(ConceptVioletAccent, Color(0xFF3E298A))
            2 -> listOf(ConceptCyanAccent, Color(0xFF145E6E))
            else -> listOf(ConceptAmberAccent, Color(0xFF8C4B12))
        }
    }
}

/**
 * 发现页「场景」预览氛围封面卡：1:1 沉浸氛围封面 + 场景标题，点击直接进入独立页对应场景
 */
@Composable
private fun DiscoverPreviewSceneCoverCard(
    scene: SceneCategoryItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fallbackBrush = remember(scene.name) {
        Brush.linearGradient(sceneAtmosphereGradientColors(scene.name))
    }
    val coverModel = rememberOptimizedAsyncImageModel(
        rawUrl = scene.coverUrl,
        sizePx = 280,
        targetCdnSize = "240"
    )
    val shape = RoundedCornerShape(16.dp)

    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(shape)
            .background(fallbackBrush)
            .semantics {
                contentDescription = "${scene.name}场景歌单"
                role = Role.Button
            }
            .softCardClickable(shape = shape, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (coverModel != null) {
            AsyncImage(
                model = coverModel,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.Low,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                imageVector = Icons.Rounded.Headphones,
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.32f),
                modifier = Modifier.size(34.dp)
            )
        }

        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(PREVIEW_GALLERY_SCRIM_BRUSH)
                .padding(horizontal = 8.dp, vertical = 7.dp)
        ) {
            Column {
                Text(
                    text = scene.name,
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold
                    ),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (scene.subtitle.isNotBlank()) {
                    Text(
                        text = scene.subtitle,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium
                        ),
                        color = Color.White.copy(alpha = 0.80f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * 轻量级横向筛选胶囊行（支持选中项自动平滑滚入视口 + 柔和色彩过渡 + 右侧固定动作槽）
 */
@Composable
internal fun DiscoverCurationChipRow(
    options: List<Pair<String, String>>,
    selectedKey: String,
    accent: Color,
    isDark: Boolean,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    trailingContent: (@Composable () -> Unit)? = null
) {
    val reducedMotion = LocalReducedMotionEnabled.current
    val haptic = LocalHapticFeedback.current
    val rowState = rememberLazyListState()
    val selectedIdx = remember(options, selectedKey) {
        options.indexOfFirst { it.first == selectedKey }
    }

    LaunchedEffect(selectedIdx) {
        if (selectedIdx >= 0) {
            val visible = rowState.layoutInfo.visibleItemsInfo
            val isFullyVisible = visible.any {
                it.index == selectedIdx &&
                    it.offset >= 0 &&
                    it.offset + it.size <= rowState.layoutInfo.viewportEndOffset
            }
            if (!isFullyVisible) {
                runCatching {
                    rowState.animateScrollToItem((selectedIdx - 1).coerceAtLeast(0))
                }
            }
        }
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LazyRow(
            state = rowState,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            items(
                items = options,
                key = { it.first },
                contentType = { "curation_chip" }
            ) { (key, label) ->
                val selected = key == selectedKey
                val bgColor by animateColorAsState(
                    targetValue = if (selected) {
                        accent.copy(alpha = if (isDark) 0.20f else 0.14f)
                    } else {
                        conceptElevatedSurfaceColor()
                    },
                    animationSpec = tween(durationMillis = if (reducedMotion) 80 else 180),
                    label = "curationChipBg_$key"
                )
                val textColor by animateColorAsState(
                    targetValue = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                    animationSpec = tween(durationMillis = if (reducedMotion) 80 else 180),
                    label = "curationChipText_$key"
                )
                val shape = RoundedCornerShape(13.dp)
                Surface(
                    shape = shape,
                    color = bgColor,
                    shadowElevation = 0.dp,
                    modifier = Modifier.softCardClickable(shape = shape) {
                        if (!selected) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onSelect(key)
                        }
                    }
                ) {
                    Text(
                        text = label,
                        fontSize = 12.4.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        color = textColor,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.5.dp)
                    )
                }
            }
        }
        if (trailingContent != null) {
            Spacer(modifier = Modifier.width(8.dp))
            trailingContent()
        }
    }
}

/**
 * 固定子约束单次测量 + GPU 裁剪平滑折叠容器（消除子标签与进度条显隐突跳）
 */
@Composable
internal fun DiscoverSmoothCollapsibleContainer(
    expanded: Boolean,
    content: @Composable () -> Unit
) {
    val reducedMotion = LocalReducedMotionEnabled.current
    val progress = remember {
        Animatable(
            initialValue = if (expanded) 1f else 0f,
            visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
        )
    }
    var keepMounted by remember { mutableStateOf(expanded) }
    if (expanded && !keepMounted) {
        keepMounted = true
    }

    LaunchedEffect(expanded, reducedMotion) {
        if (expanded) {
            keepMounted = true
            progress.animateTo(
                targetValue = 1f,
                animationSpec = if (reducedMotion) {
                    tween(durationMillis = 90, easing = ConceptMotion.EmphasizedDecelerate)
                } else {
                    tween(durationMillis = 280, easing = ConceptMotion.ExpressivePageEasing)
                }
            )
        } else if (keepMounted) {
            progress.animateTo(
                targetValue = 0f,
                animationSpec = if (reducedMotion) {
                    tween(durationMillis = 80, easing = ConceptMotion.EmphasizedAccelerate)
                } else {
                    tween(durationMillis = 240, easing = ConceptMotion.ExpressivePageEasing)
                }
            )
            keepMounted = false
        }
    }

    if (!keepMounted && !expanded) return

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clipToBounds()
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints.copy(minHeight = 0))
                val p = progress.value.coerceIn(0f, 1f)
                val visibleHeight = (placeable.height * p).roundToInt().coerceIn(0, placeable.height)
                layout(placeable.width, visibleHeight) {
                    val shiftY = if (reducedMotion) 0 else -((1f - p) * 10.dp.toPx()).roundToInt()
                    placeable.placeRelative(0, shiftY)
                }
            }
            .graphicsLayer {
                val p = progress.value.coerceIn(0f, 1f)
                alpha = if (reducedMotion) p else (p * 1.4f).coerceIn(0f, 1f)
            }
    ) {
        content()
    }
}

/**
 * 独立页画廊式无外框歌单卡片行
 */
@Composable
internal fun DiscoverCurationPlaylistGridRow(
    rowItems: List<PlaylistItem>,
    columns: Int,
    onOpenPlaylist: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        rowItems.forEach { pl ->
            DiscoverCurationPlaylistCard(
                playlist = pl,
                onClick = { onOpenPlaylist(pl.id) },
                modifier = Modifier.weight(1f)
            )
        }
        repeat(columns - rowItems.size) {
            Spacer(modifier = Modifier.weight(1f))
        }
    }
}

@Composable
internal fun DiscoverCurationPlaylistCard(
    playlist: PlaylistItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val accentColor = remember(playlist.id, playlist.name) {
        when (abs(playlist.name.hashCode()) % 4) {
            0 -> ConceptPrimary
            1 -> ConceptVioletAccent
            2 -> ConceptMintAccent
            else -> ConceptCoralAccent
        }
    }
    val surfaceBg = conceptElevatedSurfaceColor()
    val fallbackBrush = remember(accentColor, surfaceBg) {
        Brush.linearGradient(
            listOf(accentColor.copy(alpha = 0.22f), surfaceBg)
        )
    }
    val coverModel = rememberOptimizedAsyncImageModel(
        rawUrl = playlist.coverUrl,
        sizePx = 320,
        targetCdnSize = "240"
    )
    val playCountStr = remember(playlist.playCount) { formatCurationPlayCount(playlist.playCount) }
    val metaText = remember(playlist.creatorName, playlist.trackCount) {
        listOfNotNull(
            playlist.creatorName.takeIf { it.isNotBlank() },
            playlist.trackCount.takeIf { it > 0 }?.let { "${it}首" }
        ).joinToString(" · ")
    }

    Column(
        modifier = modifier.softCardClickable(clip = false, onClick = onClick)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(16.dp))
                .background(fallbackBrush),
            contentAlignment = Alignment.Center
        ) {
            if (coverModel != null) {
                AsyncImage(
                    model = coverModel,
                    contentDescription = playlist.name,
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.Low,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = Icons.Rounded.LibraryMusic,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(32.dp)
                )
            }

            if (playCountStr.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .background(CURATION_COVER_SCRIM_BRUSH)
                        .padding(horizontal = 8.dp, vertical = 5.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Headphones,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.92f),
                            modifier = Modifier.size(10.5.dp)
                        )
                        Spacer(modifier = Modifier.width(3.5.dp))
                        Text(
                            text = playCountStr,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontFeatureSettings = "tnum"
                            ),
                            color = Color.White.copy(alpha = 0.95f),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = playlist.name,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 12.8.sp,
                lineHeight = 17.sp
            ),
            maxLines = 2,
            minLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp)
        )

        if (metaText.isNotBlank()) {
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = metaText,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 10.8.sp,
                    fontFeatureSettings = "tnum"
                ),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 2.dp)
            )
        }
    }
}

@Composable
internal fun DiscoverThemePlaylistCard(
    theme: ThemePlaylistItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    val accent = discoverCurationTabAccent(DiscoverCurationTab.PLAYLISTS)
    val shape = RoundedCornerShape(18.dp)
    val coverModel = rememberOptimizedAsyncImageModel(theme.coverUrl, sizePx = 180, targetCdnSize = "240")
    val sub = remember(theme.tag, theme.subtitle, theme.playCount) {
        listOfNotNull(
            theme.tag.takeIf { it.isNotBlank() },
            theme.subtitle.takeIf { it.isNotBlank() },
            formatCurationPlayCount(theme.playCount).takeIf { it.isNotBlank() }?.let { "${it}播放" }
        ).joinToString(" · ")
    }

    Surface(
        shape = shape,
        color = conceptFloatingCardColor(),
        shadowElevation = 0.dp,
        modifier = modifier.softCardClickable(shape = shape, onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(conceptElevatedSurfaceColor()),
                contentAlignment = Alignment.Center
            ) {
                if (coverModel != null) {
                    AsyncImage(
                        model = coverModel,
                        contentDescription = theme.title,
                        contentScale = ContentScale.Crop,
                        filterQuality = FilterQuality.Low,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.LibraryMusic,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = theme.title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (sub.isNotBlank()) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = sub,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 11.5.sp,
                            fontFeatureSettings = "tnum"
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = if (isDark) 0.18f else 0.12f))
            ) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "播放主题歌单",
                    tint = accent,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

@Composable
internal fun DiscoverCurationLoadingPlaceholder(
    accent: Color,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = if (compact) 168.dp else 240.dp)
            .padding(vertical = if (compact) 36.dp else 52.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(
                color = accent,
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "正在加载灵感内容...",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun DiscoverCurationEmptyPlaceholder(
    message: String,
    accent: Color,
    onRetry: () -> Unit,
    actionLabel: String = "重新加载",
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = if (compact) 160.dp else 220.dp)
            .padding(vertical = if (compact) 28.dp else 44.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Rounded.LibraryMusic,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f),
                modifier = Modifier.size(32.dp)
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = message,
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(12.dp))
            FilledTonalButton(
                onClick = onRetry,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = accent.copy(alpha = if (isDark) 0.18f else 0.12f),
                    contentColor = accent
                )
            ) {
                Text(actionLabel, fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/**
 * 精选歌单全部分类宫格抽屉（支持「最近使用」快捷回切 + 复用 ConceptAnimatedOverlaySheet 零 DialogWindow 规范）
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DiscoverPlaylistTagPickerSheet(
    tags: List<PlaylistTagItem>,
    selectedTagId: Int,
    recentTagIds: List<Int> = emptyList(),
    onSelectTag: (PlaylistTagItem) -> Unit,
    onDismissStart: () -> Unit,
    onDismiss: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val haptic = LocalHapticFeedback.current
    val adaptive = LocalConceptAdaptiveInfo.current
    val useCentered = adaptive.isLargeScreenDevice && adaptive.isLandscapeWindow
    val accent = discoverCurationTabAccent(DiscoverCurationTab.PLAYLISTS)
    val sheetShape = if (useCentered) RoundedCornerShape(26.dp) else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    val recentTags = remember(tags, recentTagIds) {
        if (recentTagIds.isEmpty()) emptyList()
        else recentTagIds.mapNotNull { id -> tags.firstOrNull { it.id == id } }
    }
    val groupedTags = remember(tags) {
        tags.groupBy { it.category.ifBlank { "热门" } }
    }

    ConceptAnimatedOverlaySheet(
        onDismiss = onDismiss,
        onDismissStart = onDismissStart,
        isLandscape = useCentered,
        zIndex = 80f
    ) {
        Surface(
            shape = sheetShape,
            color = conceptSheetContainerColor(),
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = 24.dp,
            modifier = (if (useCentered) {
                Modifier
                    .padding(horizontal = 20.dp, vertical = 16.dp)
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .heightIn(max = 540.dp)
            } else {
                Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
                    .heightIn(max = 540.dp)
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
                    .padding(horizontal = 18.dp, vertical = 6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .sheetVerticalDragGesture()
                        .padding(top = 8.dp, bottom = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier.size(width = 40.dp, height = 4.dp),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f)
                    ) {}
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .sheetVerticalDragGesture()
                        .padding(bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "全部分类",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold)
                    )
                    IconButton(onClick = { requestDismiss() }) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭")
                    }
                }
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(bottom = 20.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (recentTags.isNotEmpty()) {
                        item(key = "discover_tag_group_recent") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "最近使用",
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = accent
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    recentTags.forEach { tag ->
                                        val selected = tag.id == selectedTagId
                                        val chipShape = RoundedCornerShape(12.dp)
                                        Surface(
                                            shape = chipShape,
                                            color = if (selected) accent.copy(alpha = if (isDark) 0.22f else 0.15f) else conceptElevatedSurfaceColor(),
                                            shadowElevation = 0.dp,
                                            modifier = Modifier.softCardClickable(shape = chipShape) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onSelectTag(tag)
                                                requestDismiss()
                                            }
                                        ) {
                                            Text(
                                                text = tag.name,
                                                fontSize = 12.5.sp,
                                                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium,
                                                color = if (selected) accent else MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    groupedTags.forEach { (cat, list) ->
                        item(key = "discover_tag_group_$cat") {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = cat,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    list.forEach { tag ->
                                        val selected = tag.id == selectedTagId
                                        val chipShape = RoundedCornerShape(12.dp)
                                        Surface(
                                            shape = chipShape,
                                            color = if (selected) accent.copy(alpha = if (isDark) 0.20f else 0.14f) else conceptElevatedSurfaceColor(),
                                            shadowElevation = 0.dp,
                                            modifier = Modifier.softCardClickable(shape = chipShape) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onSelectTag(tag)
                                                requestDismiss()
                                            }
                                        ) {
                                            Text(
                                                text = tag.name,
                                                fontSize = 12.5.sp,
                                                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Medium,
                                                color = if (selected) accent else MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp)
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
 * 官方主题歌单曲目抽屉（缓存退场前数据防闪灭 + 渐进式曲目列表 + 队列源追踪）
 */
@Composable
internal fun DiscoverThemePlaylistSongsSheet(
    theme: ThemePlaylistItem,
    songs: List<Song>,
    loading: Boolean,
    currentSong: Song?,
    onPlaySong: (Song, List<Song>) -> Unit,
    onSongMoreClick: (Song) -> Unit,
    onSearchKeyword: (String) -> Unit,
    onDismissStart: () -> Unit,
    onDismiss: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val adaptive = LocalConceptAdaptiveInfo.current
    val useCentered = adaptive.isLargeScreenDevice && adaptive.isLandscapeWindow
    val accent = discoverCurationTabAccent(DiscoverCurationTab.PLAYLISTS)
    val sheetShape = if (useCentered) RoundedCornerShape(26.dp) else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

    ConceptAnimatedOverlaySheet(
        onDismiss = onDismiss,
        onDismissStart = onDismissStart,
        isLandscape = useCentered,
        zIndex = 80f
    ) {
        Surface(
            shape = sheetShape,
            color = conceptSheetContainerColor(),
            contentColor = MaterialTheme.colorScheme.onSurface,
            shadowElevation = 24.dp,
            modifier = (if (useCentered) {
                Modifier
                    .padding(horizontal = 20.dp, vertical = 16.dp)
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .wrapContentHeight()
            } else {
                Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
                    .wrapContentHeight()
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
                    .padding(horizontal = 18.dp, vertical = 6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .sheetVerticalDragGesture()
                        .padding(top = 8.dp, bottom = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        modifier = Modifier.size(width = 40.dp, height = 4.dp),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f)
                    ) {}
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .sheetVerticalDragGesture(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = theme.title,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val subtitleLine = listOfNotNull(
                            theme.tag.takeIf { it.isNotBlank() },
                            songs.size.takeIf { it > 0 }?.let { "${it} 首" }
                        ).joinToString(" · ")
                        if (subtitleLine.isNotBlank()) {
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = subtitleLine,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = 11.5.sp,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (songs.isNotEmpty()) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = {
                                onPlaySong(songs.first(), songs)
                                requestDismiss()
                            },
                            shape = RoundedCornerShape(16.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = accent,
                                contentColor = Color.White
                            ),
                            contentPadding = PaddingValues(horizontal = 13.dp, vertical = 0.dp),
                            modifier = Modifier.height(36.dp)
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(3.dp))
                            Text("播放全部", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    IconButton(onClick = { requestDismiss() }) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭")
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
                when {
                    loading -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(260.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                color = accent,
                                strokeWidth = 2.5.dp,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                    }
                    songs.isEmpty() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(240.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("暂无可播曲目", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(modifier = Modifier.height(12.dp))
                                FilledTonalButton(
                                    onClick = {
                                        requestDismiss()
                                        onSearchKeyword(theme.title)
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = accent.copy(alpha = if (isDark) 0.18f else 0.12f),
                                        contentColor = accent
                                    )
                                ) {
                                    Text("搜索试听", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                    else -> {
                        val themeListState = rememberLazyListState()
                        val displayedSongs by rememberProgressiveSongList(
                            sourceSongs = songs,
                            listState = themeListState,
                            resetKey = theme.id,
                            initialBatchSize = 12,
                            microBatchSize = 8
                        )
                        val latestSongs by rememberUpdatedState(songs)
                        val curId = currentSong?.id
                        val curHash = currentSong?.hash.orEmpty()
                        LazyColumn(
                            state = themeListState,
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                            contentPadding = PaddingValues(bottom = 16.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 240.dp, max = 440.dp)
                        ) {
                            itemsIndexed(
                                items = displayedSongs,
                                key = { idx, s -> "theme_song_${s.id}_${s.hash}_$idx" },
                                contentType = { _, _ -> "song_row" }
                            ) { idx, song ->
                                SongItemRow(
                                    song = song,
                                    orderIndex = idx + 1,
                                    isPlaying = curId != null && (
                                        curId == song.id ||
                                            (curHash.isNotEmpty() && curHash.equals(song.hash, ignoreCase = true))
                                        ),
                                    onClick = {
                                        onPlaySong(song, latestSongs)
                                        requestDismiss()
                                    },
                                    onMoreClick = { onSongMoreClick(song) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
