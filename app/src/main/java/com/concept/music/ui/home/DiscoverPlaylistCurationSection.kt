package com.concept.music.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.KeyboardArrowDown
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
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
import com.concept.music.ui.components.ConceptAnchoredPopup
import com.concept.music.ui.components.ConceptPopupMenuItemRow
import com.concept.music.ui.components.SongItemRow
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.components.rememberProgressiveSongList
import com.concept.music.ui.theme.CategoryL2SwipeController
import com.concept.music.ui.theme.ConceptAnimatedOverlaySheet
import com.concept.music.ui.theme.ConceptCategoryTabItem
import com.concept.music.ui.theme.ConceptCoralAccent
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
import com.concept.music.ui.theme.conceptCategoryContentTransition
import com.concept.music.ui.theme.conceptCyanAccentColor
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.HomeViewModel
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val CURATION_PLAYLIST_MODES = listOf(
    "special" to "精选",
    "theme" to "主题",
    "effect" to "音效"
)

private val CURATION_SCENE_SORTS = listOf(
    "hot" to "最热",
    "rec" to "推荐",
    "new" to "最新"
)

private val CURATION_COVER_SCRIM_BRUSH = Brush.verticalGradient(
    listOf(Color.Transparent, Color.Black.copy(alpha = 0.56f))
)

private fun formatCurationPlayCount(count: Long): String {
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

/**
 * 发现页「灵感歌单」模块状态宿主（聚合精选歌单与场景热榜的完整交互状态、零冷启按需加载与同步缓存预读）
 */
@Stable
internal class DiscoverCurationState(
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
    var hasEnteredViewport by mutableStateOf(false)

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

    fun selectPlaylistMode(nextMode: String) {
        if (nextMode == playlistMode) return
        val prevIdx = CURATION_PLAYLIST_MODES.indexOfFirst { it.first == playlistMode }.coerceAtLeast(0)
        val nextIdx = CURATION_PLAYLIST_MODES.indexOfFirst { it.first == nextMode }.coerceAtLeast(0)
        playlistMode = nextMode
        onPersistPlaylistMode(nextMode)
        bumpContentSwitch(if (nextIdx >= prevIdx) 1 else -1)
    }

    fun selectPlaylistTag(tagId: Int, orderedTagIds: List<Int>) {
        if (tagId == selectedTagId) return
        val prevIdx = orderedTagIds.indexOf(selectedTagId)
        val nextIdx = orderedTagIds.indexOf(tagId)
        val dir = if (prevIdx >= 0 && nextIdx >= 0 && nextIdx < prevIdx) -1 else 1
        selectedTagId = tagId
        onPersistTagId(tagId)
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
                DiscoverCurationTab.PLAYLISTS -> playlistRefreshTick += 1
                DiscoverCurationTab.SCENES -> sceneRefreshTick += 1
            }
        }
    }

    fun triggerExternalRefreshIfLoaded() {
        if (hasEnteredViewport) {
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
    viewModel: HomeViewModel
): DiscoverCurationState {
    var savedTabName by rememberSaveable { mutableStateOf(DiscoverCurationTab.PLAYLISTS.name) }
    var savedPlaylistMode by rememberSaveable { mutableStateOf("special") }
    var savedTagId by rememberSaveable { mutableIntStateOf(0) }
    var savedSceneId by rememberSaveable { mutableStateOf("") }
    var savedSceneSubTagId by rememberSaveable { mutableIntStateOf(0) }
    var savedSceneSort by rememberSaveable { mutableStateOf("hot") }

    val state = remember {
        DiscoverCurationState(
            initialTabName = savedTabName,
            initialPlaylistMode = savedPlaylistMode,
            initialTagId = savedTagId,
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
            // 同步首帧预读内存中已有缓存（返回发现页或切换主 Tab 时 0ms 瞬现、零闪烁）
            val cachedTags = viewModel.peekCachedPlaylistTags()
            if (cachedTags.isNotEmpty()) s.playlistTags = cachedTags
            val cachedSpecial = viewModel.peekCachedTopSpecialPlaylists(s.selectedTagId, 1)
            if (cachedSpecial.isNotEmpty()) s.specialPlaylists = cachedSpecial
            val cachedThemes = viewModel.peekCachedThemePlaylists()
            if (cachedThemes.isNotEmpty()) s.themePlaylists = cachedThemes
            val cachedEffects = viewModel.peekCachedSoundEffectPlaylists()
            if (cachedEffects.isNotEmpty()) s.effectPlaylists = cachedEffects
            val cachedScenes = viewModel.peekCachedSceneCategories()
            if (cachedScenes.isNotEmpty()) {
                s.sceneCategories = cachedScenes
                if (s.selectedSceneId.isBlank()) {
                    s.adoptDefaultSceneCategory(cachedScenes.first().id)
                }
            }
            if (s.selectedSceneId.isNotBlank()) {
                val cachedSubTags = viewModel.peekCachedSceneSubTags(s.selectedSceneId)
                if (cachedSubTags.isNotEmpty()) s.sceneSubTags = cachedSubTags
                val cachedScenePls = viewModel.peekCachedScenePlaylists(s.selectedSceneId, s.sceneSortKey, s.selectedSceneSubTagId)
                if (cachedScenePls.isNotEmpty()) s.scenePlaylists = cachedScenePls
            }
        }
    }

    var lastConsumedPlaylistTick by remember { mutableIntStateOf(state.playlistRefreshTick) }
    var lastConsumedSceneTick by remember { mutableIntStateOf(state.sceneRefreshTick) }

    // 1. 精选歌单按需加载（严格等到模块进入视口后才启动网络请求，冷启动零负担）
    LaunchedEffect(
        state.hasEnteredViewport,
        state.activeTab,
        state.playlistMode,
        state.selectedTagId,
        state.playlistRefreshTick
    ) {
        if (!state.hasEnteredViewport || state.activeTab != DiscoverCurationTab.PLAYLISTS) return@LaunchedEffect
        val force = state.playlistRefreshTick > lastConsumedPlaylistTick
        lastConsumedPlaylistTick = state.playlistRefreshTick

        if (state.playlistTags.isEmpty()) {
            val cachedTags = viewModel.peekCachedPlaylistTags()
            if (cachedTags.isNotEmpty()) {
                state.playlistTags = cachedTags
            }
        }

        // 先同步检查目标键的内存缓存，命中则 0ms 瞬时展示且零加载闪烁
        val targetCacheHit = when (state.playlistMode) {
            "special" -> {
                val cached = viewModel.peekCachedTopSpecialPlaylists(state.selectedTagId, 1)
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

        val needsTagsFetch = state.playlistTags.size <= 2 || (force && state.playlistMode == "special")
        if (force || !targetCacheHit) {
            state.playlistsLoading = true
        }
        try {
            if (needsTagsFetch) {
                val loadedTags = viewModel.loadPlaylistTags(forceRefresh = force)
                if (loadedTags.isNotEmpty()) state.playlistTags = loadedTags
            }
            when (state.playlistMode) {
                "special" -> {
                    val loaded = viewModel.loadTopSpecialPlaylists(
                        categoryId = state.selectedTagId,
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

    // 2. 场景热榜按需加载（仅切至「场景热榜」时触发，TTL 内零重复请求）
    LaunchedEffect(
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
                state.sceneCategories = cachedCats
                if (activeId.isBlank()) {
                    activeId = cachedCats.first().id
                    state.adoptDefaultSceneCategory(activeId)
                }
            }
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
                    state.sceneCategories = cats
                    if (activeId.isBlank()) {
                        activeId = cats.first().id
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
 * 发现页「灵感歌单」L2 内容区丝滑方向切换 GPU 修饰符：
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
 * 发现页「灵感歌单」模块（完整承接原精选歌单 + 场景热榜，直接挂载于发现页 LazyColumn 电台下方）：
 * - L0 开放式标题栏 + 右侧流体刷新图标；
 * - L1 多彩流体分类栏（精选歌单 ↔ 场景热榜）+ 严格边界标记；
 * - 丝滑子筛选区（内联弹性滑块 + 单次测量 GPU 裁剪平滑折叠标签行 + 锚点排序菜单）；
 * - L2 真惰性虚拟化歌单画廊 / 主题卡片行 + 120Hz 临界阻尼方向过渡与横滑隔离。
 */
internal fun LazyListScope.discoverCurationSectionItems(
    state: DiscoverCurationState,
    isLargeScreen: Boolean,
    l2SwipeController: CategoryL2SwipeController,
    l2RowModifier: Modifier,
    onOpenPlaylist: (String) -> Unit,
    onOpenTheme: (ThemePlaylistItem) -> Unit,
    onOpenTagPicker: () -> Unit
) {
    // 1. 模块头部：L0 标题 + L1 精选歌单/场景热榜切换栏 + 子筛选控制条
    item(key = "discover_curation_header", contentType = "discover_curation_header") {
        LaunchedEffect(Unit) {
            state.hasEnteredViewport = true
        }
        DiscoverCurationHeaderBlock(
            state = state,
            l2SwipeController = l2SwipeController,
            onOpenTagPicker = onOpenTagPicker
        )
    }

    // 2. L2 真惰性内容区（每行独立 LazyItem，稳定 key + contentType，零冷启与大列表测量抖动）
    val activeTab = state.activeTab
    val playlistColumns = if (isLargeScreen) 3 else 2
    val themeColumns = if (isLargeScreen) 2 else 1

    when (activeTab) {
        DiscoverCurationTab.PLAYLISTS -> {
            when (state.playlistMode) {
                "theme" -> {
                    val themes = state.themePlaylists
                    when {
                        state.playlistsLoading && themes.isEmpty() -> {
                            item(key = "discover_curation_loading_theme", contentType = "discover_curation_placeholder") {
                                DiscoverCurationLoadingPlaceholder(
                                    accent = discoverCurationTabAccent(DiscoverCurationTab.PLAYLISTS),
                                    modifier = l2RowModifier
                                )
                            }
                        }
                        themes.isEmpty() -> {
                            item(key = "discover_curation_empty_theme", contentType = "discover_curation_placeholder") {
                                DiscoverCurationEmptyPlaceholder(
                                    message = "暂未获取到主题歌单",
                                    accent = discoverCurationTabAccent(DiscoverCurationTab.PLAYLISTS),
                                    onRetry = { state.triggerManualRefresh() },
                                    modifier = l2RowModifier
                                )
                            }
                        }
                        else -> {
                            val themeRows = themes.chunked(themeColumns)
                            itemsIndexed(
                                items = themeRows,
                                key = { rowIdx, row -> "curation_theme_row_${rowIdx}_${row.firstOrNull()?.id.orEmpty()}" },
                                contentType = { _, _ -> "curation_theme_row" }
                            ) { _, rowItems ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(l2RowModifier)
                                        .padding(bottom = 10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    rowItems.forEach { theme ->
                                        DiscoverThemePlaylistCard(
                                            theme = theme,
                                            onClick = { onOpenTheme(theme) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    repeat(themeColumns - rowItems.size) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
                else -> {
                    val playlists = if (state.playlistMode == "effect") state.effectPlaylists else state.specialPlaylists
                    val modeTag = state.playlistMode
                    when {
                        state.playlistsLoading && playlists.isEmpty() -> {
                            item(key = "discover_curation_loading_$modeTag", contentType = "discover_curation_placeholder") {
                                DiscoverCurationLoadingPlaceholder(
                                    accent = discoverCurationTabAccent(DiscoverCurationTab.PLAYLISTS),
                                    modifier = l2RowModifier
                                )
                            }
                        }
                        playlists.isEmpty() -> {
                            item(key = "discover_curation_empty_$modeTag", contentType = "discover_curation_placeholder") {
                                DiscoverCurationEmptyPlaceholder(
                                    message = if (modeTag == "effect") "暂未获取到音效歌单" else "当前分类暂无歌单",
                                    accent = discoverCurationTabAccent(DiscoverCurationTab.PLAYLISTS),
                                    onRetry = { state.triggerManualRefresh() },
                                    modifier = l2RowModifier
                                )
                            }
                        }
                        else -> {
                            val playlistRows = playlists.chunked(playlistColumns)
                            itemsIndexed(
                                items = playlistRows,
                                key = { rowIdx, row ->
                                    "curation_pl_${modeTag}_${state.selectedTagId}_${rowIdx}_${row.firstOrNull()?.id.orEmpty()}"
                                },
                                contentType = { _, _ -> "curation_playlist_row" }
                            ) { _, rowItems ->
                                DiscoverCurationPlaylistGridRow(
                                    rowItems = rowItems,
                                    columns = playlistColumns,
                                    onOpenPlaylist = onOpenPlaylist,
                                    modifier = l2RowModifier
                                )
                            }
                        }
                    }
                }
            }
        }
        DiscoverCurationTab.SCENES -> {
            val playlists = state.scenePlaylists
            when {
                state.scenesLoading && playlists.isEmpty() -> {
                    item(key = "discover_curation_loading_scenes", contentType = "discover_curation_placeholder") {
                        DiscoverCurationLoadingPlaceholder(
                            accent = discoverCurationTabAccent(DiscoverCurationTab.SCENES),
                            modifier = l2RowModifier
                        )
                    }
                }
                playlists.isEmpty() -> {
                    item(key = "discover_curation_empty_scenes", contentType = "discover_curation_placeholder") {
                        DiscoverCurationEmptyPlaceholder(
                            message = "当前场景暂无热榜歌单",
                            accent = discoverCurationTabAccent(DiscoverCurationTab.SCENES),
                            onRetry = { state.triggerManualRefresh() },
                            modifier = l2RowModifier
                        )
                    }
                }
                else -> {
                    val sceneRows = playlists.chunked(playlistColumns)
                    itemsIndexed(
                        items = sceneRows,
                        key = { rowIdx, row ->
                            "curation_scene_${state.selectedSceneId}_${state.selectedSceneSubTagId}_${state.sceneSortKey}_${rowIdx}_${row.firstOrNull()?.id.orEmpty()}"
                        },
                        contentType = { _, _ -> "curation_playlist_row" }
                    ) { _, rowItems ->
                        DiscoverCurationPlaylistGridRow(
                            rowItems = rowItems,
                            columns = playlistColumns,
                            onOpenPlaylist = onOpenPlaylist,
                            modifier = l2RowModifier
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoverCurationHeaderBlock(
    state: DiscoverCurationState,
    l2SwipeController: CategoryL2SwipeController,
    onOpenTagPicker: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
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
            .padding(bottom = 12.dp)
    ) {
        // L0：模块开放式标题栏（严格对齐发现页新歌速递/巅峰排行榜/精选场景电台视觉节律）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.Bottom) {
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

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(42.dp)
                    .softClickable(
                        enabled = !state.isCurrentTabLoading,
                        onClick = { state.triggerManualRefresh() }
                    )
            ) {
                ConceptFluidRefreshIcon(
                    tint = activeAccent,
                    isRefreshing = state.isCurrentTabLoading,
                    spinTrigger = state.refreshSpin,
                    modifier = Modifier.size(16.5.dp)
                )
            }
        }

        // L1：精选歌单 ↔ 场景热榜 多彩流体指示条 Tab 栏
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
            modifier = Modifier.padding(bottom = 2.dp)
        )
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
            modifier = Modifier.padding(bottom = 10.dp)
        )

        // 子筛选控制区（切换一级 Tab 时同步水平方向过渡，并标记 L1/L2 横滑严密边界）
        AnimatedContent(
            targetState = state.activeTab,
            transitionSpec = {
                val dir = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                conceptCategoryContentTransition(dir)
            },
            modifier = Modifier
                .fillMaxWidth()
                .clipToBounds()
                .then(l2SwipeController.markL1BoundaryBottom()),
            label = "discoverCurationSubControlsTransition"
        ) { tab ->
            when (tab) {
                DiscoverCurationTab.PLAYLISTS -> {
                    val quickTags = remember(state.playlistTags, state.selectedTagId) {
                        val base = state.playlistTags.take(12)
                        val active = state.playlistTags.firstOrNull { it.id == state.selectedTagId }
                        if (active != null && base.none { it.id == active.id }) {
                            listOfNotNull(base.firstOrNull(), active) + base.drop(1)
                        } else {
                            base
                        }
                    }
                    val selectedTagName = remember(state.playlistTags, state.selectedTagId) {
                        state.playlistTags.firstOrNull { it.id == state.selectedTagId }?.name.orEmpty()
                    }
                    val orderedQuickTagIds = remember(quickTags) { quickTags.map { it.id } }

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        DiscoverCurationSlidingSegmentedBar(
                            options = CURATION_PLAYLIST_MODES,
                            selectedKey = state.playlistMode,
                            accent = playlistAccent,
                            isDark = isDark,
                            onSelect = { nextMode -> state.selectPlaylistMode(nextMode) }
                        )

                        DiscoverSmoothCollapsibleContainer(
                            expanded = state.playlistMode == "special" && quickTags.isNotEmpty()
                        ) {
                            DiscoverCurationChipRow(
                                options = quickTags.map { it.id.toString() to it.name },
                                selectedKey = state.selectedTagId.toString(),
                                accent = playlistAccent,
                                isDark = isDark,
                                onSelect = { rawId ->
                                    val chosenId = rawId.toIntOrNull() ?: 0
                                    state.selectPlaylistTag(chosenId, orderedQuickTagIds)
                                },
                                trailingContent = if (state.playlistTags.size > 12) {
                                    {
                                        val shape = RoundedCornerShape(13.dp)
                                        val isDeepTagActive = state.selectedTagId != 0 &&
                                            selectedTagName.isNotBlank() &&
                                            quickTags.take(5).none { it.id == state.selectedTagId }
                                        Surface(
                                            shape = shape,
                                            color = playlistAccent.copy(alpha = if (isDark) 0.18f else 0.12f),
                                            shadowElevation = 0.dp,
                                            modifier = Modifier.softCardClickable(shape = shape) {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                onOpenTagPicker()
                                            }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.5.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(3.5.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Rounded.GridView,
                                                    contentDescription = "全部分类",
                                                    tint = playlistAccent,
                                                    modifier = Modifier.size(13.5.dp)
                                                )
                                                Text(
                                                    text = if (isDeepTagActive) selectedTagName else "分类",
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = playlistAccent,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                        }
                                    }
                                } else null
                            )
                        }
                    }
                }
                DiscoverCurationTab.SCENES -> {
                    var showSortPopup by remember { mutableStateOf(false) }
                    val activeSortLabel = remember(state.sceneSortKey) {
                        CURATION_SCENE_SORTS.firstOrNull { it.first == state.sceneSortKey }?.second ?: "最热"
                    }
                    val orderedSceneIds = remember(state.sceneCategories) { state.sceneCategories.map { it.id } }
                    val orderedSubTagIds = remember(state.sceneSubTags) { listOf(0) + state.sceneSubTags.map { it.tagId } }
                    val sortChevronRotation by animateFloatAsState(
                        targetValue = if (showSortPopup) 180f else 0f,
                        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                        label = "curationSceneSortChevron"
                    )

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (state.sceneCategories.isNotEmpty()) {
                            DiscoverCurationChipRow(
                                options = state.sceneCategories.map { it.id to it.name },
                                selectedKey = state.selectedSceneId,
                                accent = sceneAccent,
                                isDark = isDark,
                                onSelect = { nextId -> state.selectSceneCategory(nextId, orderedSceneIds) },
                                trailingContent = {
                                    Box {
                                        val shape = RoundedCornerShape(13.dp)
                                        Surface(
                                            shape = shape,
                                            color = sceneAccent.copy(alpha = if (isDark) 0.18f else 0.12f),
                                            shadowElevation = 0.dp,
                                            modifier = Modifier.softCardClickable(shape = shape) {
                                                showSortPopup = !showSortPopup
                                            }
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 6.5.dp, bottom = 6.5.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = activeSortLabel,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = sceneAccent,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                                Icon(
                                                    imageVector = Icons.Rounded.KeyboardArrowDown,
                                                    contentDescription = "排序",
                                                    tint = sceneAccent,
                                                    modifier = Modifier
                                                        .size(15.dp)
                                                        .graphicsLayer { rotationZ = sortChevronRotation }
                                                )
                                            }
                                        }
                                        ConceptAnchoredPopup(
                                            expanded = showSortPopup,
                                            onDismissRequest = { showSortPopup = false },
                                            width = 124.dp,
                                            alignment = Alignment.TopEnd,
                                            anchorOffsetY = 36.dp,
                                            cornerRadius = 16.dp
                                        ) { requestAnimatedDismiss ->
                                            Column(modifier = Modifier.padding(6.dp)) {
                                                CURATION_SCENE_SORTS.forEach { (key, label) ->
                                                    val isCur = key == state.sceneSortKey
                                                    ConceptPopupMenuItemRow(
                                                        text = label,
                                                        icon = if (isCur) Icons.Rounded.Check else null,
                                                        tint = if (isCur) sceneAccent else MaterialTheme.colorScheme.onSurface,
                                                        onClick = {
                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            state.selectSceneSort(key)
                                                            requestAnimatedDismiss(null)
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            )
                        }

                        DiscoverSmoothCollapsibleContainer(
                            expanded = state.sceneCategories.isNotEmpty() && state.sceneSubTags.isNotEmpty()
                        ) {
                            DiscoverCurationChipRow(
                                options = listOf("0" to "全部") + state.sceneSubTags.map { it.tagId.toString() to it.name },
                                selectedKey = state.selectedSceneSubTagId.toString(),
                                accent = sceneAccent,
                                isDark = isDark,
                                onSelect = { rawTagId ->
                                    val chosen = rawTagId.toIntOrNull() ?: 0
                                    state.selectSceneSubTag(chosen, orderedSubTagIds)
                                }
                            )
                        }
                    }
                }
            }
        }

        // 后台刷新或切至未缓存分类时的细微顶部进度条（已有数据时保留画面零跳动）
        val showInlineProgress = when (state.activeTab) {
            DiscoverCurationTab.PLAYLISTS -> {
                val hasData = when (state.playlistMode) {
                    "theme" -> state.themePlaylists.isNotEmpty()
                    "effect" -> state.effectPlaylists.isNotEmpty()
                    else -> state.specialPlaylists.isNotEmpty()
                }
                state.playlistsLoading && hasData
            }
            DiscoverCurationTab.SCENES -> state.scenesLoading && state.scenePlaylists.isNotEmpty()
        }
        DiscoverSmoothCollapsibleContainer(expanded = showInlineProgress) {
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .height(2.5.dp)
                    .clip(CircleShape),
                color = activeAccent,
                trackColor = activeAccent.copy(alpha = 0.14f)
            )
        }
    }
}

/**
 * 120Hz 弹性内联三段滑块（精选 / 主题 / 音效）：
 * 对齐「猜你喜欢」抽屉的 `PersonalFmInlineModeSelector` 设计语言，
 * 采用 `graphicsLayer` 绘制期延迟读取 `translationX` + `ConceptMotion.expressiveSpring`，切换全程零重组。
 */
@Composable
private fun DiscoverCurationSlidingSegmentedBar(
    options: List<Pair<String, String>>,
    selectedKey: String,
    accent: Color,
    isDark: Boolean,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (options.isEmpty()) return
    val reducedMotion = LocalReducedMotionEnabled.current
    val haptic = LocalHapticFeedback.current
    val selectedIndex = remember(options, selectedKey) {
        options.indexOfFirst { it.first == selectedKey }.coerceAtLeast(0)
    }

    Surface(
        shape = RoundedCornerShape(15.dp),
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (isDark) 0.08f else 0.055f),
        shadowElevation = 0.dp,
        modifier = modifier
            .fillMaxWidth()
            .height(38.dp)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(3.dp)
        ) {
            val segmentWidth = maxWidth / options.size.coerceAtLeast(1)
            val indicatorOffsetXState = animateDpAsState(
                targetValue = segmentWidth * selectedIndex,
                animationSpec = if (reducedMotion) snap<Dp>() else ConceptMotion.expressiveSpring<Dp>(),
                label = "curationSegmentedPillOffset"
            )

            Box(
                modifier = Modifier
                    .width(segmentWidth)
                    .fillMaxHeight()
                    .graphicsLayer {
                        translationX = indicatorOffsetXState.value.toPx()
                    }
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = if (isDark) 0.22f else 0.15f))
            )

            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                options.forEach { (key, label) ->
                    val isSelected = key == selectedKey
                    val textColor by animateColorAsState(
                        targetValue = if (isSelected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                        animationSpec = tween(durationMillis = if (reducedMotion) 90 else 180),
                        label = "curationSegTextColor_$key"
                    )
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(12.dp))
                            .softClickable(pressScale = 0.94f) {
                                if (!isSelected) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSelect(key)
                                }
                            }
                    ) {
                        Text(
                            text = label,
                            fontSize = 12.6.sp,
                            fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.SemiBold,
                            color = textColor,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

/**
 * 发现页轻量级横向筛选胶囊行（支持选中项自动平滑滚入视口 + 柔和色彩过渡 + 右侧固定动作槽）
 */
@Composable
private fun DiscoverCurationChipRow(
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
                        fontSize = 12.2.sp,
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
 * 固定子约束单次测量 + GPU 裁剪平滑折叠容器（对齐 `RadioSmoothCollapsibleContainer` 规范，消除子标签显隐突跳）
 */
@Composable
private fun DiscoverSmoothCollapsibleContainer(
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
 * 画廊式无外框歌单卡片行（与上方精选场景电台 & 我的页 PlaylistGridItem 保持同一通透美学）
 */
@Composable
private fun DiscoverCurationPlaylistGridRow(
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
private fun DiscoverCurationPlaylistCard(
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
                .clip(RoundedCornerShape(18.dp))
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
                    modifier = Modifier.size(34.dp)
                )
            }

            if (playCountStr.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .background(CURATION_COVER_SCRIM_BRUSH)
                        .padding(horizontal = 9.dp, vertical = 6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Headphones,
                            contentDescription = null,
                            tint = Color.White.copy(alpha = 0.92f),
                            modifier = Modifier.size(11.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = playCountStr,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.5.sp,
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

        Spacer(modifier = Modifier.height(7.dp))

        Text(
            text = playlist.name,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 13.2.sp,
                lineHeight = 17.5.sp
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
                    fontSize = 11.sp,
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
private fun DiscoverThemePlaylistCard(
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
private fun DiscoverCurationLoadingPlaceholder(
    accent: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 240.dp)
            .padding(vertical = 52.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(
                color = accent,
                strokeWidth = 2.5.dp,
                modifier = Modifier.size(26.dp)
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "正在加载精选内容...",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun DiscoverCurationEmptyPlaceholder(
    message: String,
    accent: Color,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 220.dp)
            .padding(vertical = 44.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                imageVector = Icons.Rounded.LibraryMusic,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.42f),
                modifier = Modifier.size(34.dp)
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
                Text("重新加载", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/**
 * 精选歌单全部分类宫格抽屉（复用 ConceptAnimatedOverlaySheet 零 DialogWindow 临界阻尼规范）
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DiscoverPlaylistTagPickerSheet(
    tags: List<PlaylistTagItem>,
    selectedTagId: Int,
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
                        text = "选择歌单分类",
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
