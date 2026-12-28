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
internal fun DiscoverCurationPreviewHeaderBlock(
    state: DiscoverCurationState,
    previewBatchSize: Int,
    l2SwipeController: CategoryL2SwipeController,
    onOpenStandalonePage: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val playlistAccent = discoverCurationTabAccent(DiscoverCurationTab.PLAYLISTS)
    val sceneAccent = discoverCurationTabAccent(DiscoverCurationTab.SCENES)
    val activeAccent = discoverCurationTabAccent(state.activeTab)

    val isEn = com.concept.music.util.LocalIsEnglishUi.current
    val topTabs = remember(playlistAccent, sceneAccent, isEn) {
        listOf(
            ConceptCategoryTabItem(
                key = DiscoverCurationTab.PLAYLISTS.name,
                label = if (isEn) "Featured" else DiscoverCurationTab.PLAYLISTS.label,
                accentColor = playlistAccent
            ),
            ConceptCategoryTabItem(
                key = DiscoverCurationTab.SCENES.name,
                label = if (isEn) "Moods" else DiscoverCurationTab.SCENES.label,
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
                    text = if (isEn) "Curated" else "灵感歌单",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 18.sp
                    )
                )
                if (!isEn) {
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
            swipePreviewOffsetProvider = { l2SwipeController.swipePreviewDelta() },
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
internal fun DiscoverPreviewPlaylistCoverCard(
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
internal fun DiscoverPreviewSceneCoverCard(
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

    val canScrollRight by remember(rowState) {
        derivedStateOf { rowState.canScrollForward }
    }

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        LazyRow(
            state = rowState,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            contentPadding = PaddingValues(end = if (canScrollRight) 12.dp else 0.dp),
            modifier = Modifier
                .weight(1f)
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithContent {
                    drawContent()
                    if (canScrollRight && size.width > 0f) {
                        val fadeWidth = minOf(22.dp.toPx(), size.width * 0.25f)
                        val startX = size.width - fadeWidth
                        drawRect(
                            brush = Brush.horizontalGradient(
                                colors = CHIP_ROW_RIGHT_FADE_BRUSH_COLORS,
                                startX = startX,
                                endX = size.width
                            ),
                            topLeft = Offset(startX, 0f),
                            size = Size(fadeWidth, size.height),
                            blendMode = BlendMode.DstIn
                        )
                    }
                }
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
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.5.dp)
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
 * 固定子约束单次测量 + GPU 裁剪平滑折叠容器（委托全局 `ConceptSmoothCollapsible` 统一临界阻尼零抖动体系）
 */
@Composable
internal fun DiscoverSmoothCollapsibleContainer(
    expanded: Boolean,
    content: @Composable () -> Unit
) {
    com.concept.music.ui.theme.ConceptSmoothCollapsible(
        expanded = expanded,
        modifier = Modifier.fillMaxWidth(),
        slideDistance = 10.dp,
        content = content
    )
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

