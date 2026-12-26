package com.concept.music.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.SurroundSound
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.service.AudioEffectManager
import com.concept.music.service.AudioEffectState
import com.concept.music.ui.theme.*
import com.concept.music.util.LocalIsEnglishUi
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class SoundStudioTab(
    val index: Int,
    val titleZh: String,
    val titleEn: String,
    val subtitleZh: String,
    val subtitleEn: String,
    val icon: ImageVector
) {
    ACOUSTIC_FIELD(
        index = 0,
        titleZh = "声场调音",
        titleEn = "Soundstage",
        subtitleZh = "微调当前音效",
        subtitleEn = "Refine active",
        icon = Icons.Rounded.SurroundSound
    ),
    PARAMETRIC_EQ(
        index = 1,
        titleZh = "参数均衡",
        titleEn = "Custom EQ",
        subtitleZh = "自制专属音效",
        subtitleEn = "Craft your own",
        icon = Icons.Rounded.Equalizer
    )
}

/**
 * 独立二级「调音台」页面 (`SoundEffectTuningScreen`)：
 * - 由「音效中心」顶栏「调音台」按钮或「我的 → 新建自制音效」平滑二级下钻进入；
 * - 清晰划分两栏职责边界：
 *   1.「声场调音」：对当前所选音效（官方 .irs / 耳机 / 内置 / 自制）进行二次修饰调节，绝不覆盖原音效名称；
 *   2.「参数均衡」：独立互斥的自制音效工坊，支持命名保存为「我的自制音效」并在音效中心一键选用。
 */
@Composable
internal fun SoundEffectTuningScreen(
    state: AudioEffectState,
    initialTab: Int = 0,
    onBack: () -> Unit,
    isBackHandlerEnabled: Boolean = true
) {
    val isCoveredByGlobalOverlay = LocalGlobalOverlayCoversNavContent.current
    BackHandler(enabled = isBackHandlerEnabled && !isCoveredByGlobalOverlay, onBack = onBack)

    var selectedTab by remember(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 1)) }
    val isEn = LocalIsEnglishUi.current
    val reducedMotion = LocalReducedMotionEnabled.current
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant
    val adaptive = LocalConceptAdaptiveInfo.current

    ConceptStageBackground(modifier = Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalContentColor provides primaryText) {
            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                topBar = {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        Column(
                            modifier = Modifier
                                .then(
                                    if (adaptive.isLargeScreenDevice) Modifier.widthIn(max = 920.dp) else Modifier
                                )
                                .fillMaxWidth()
                                .statusBarsPadding()
                                .padding(horizontal = 16.dp, vertical = 6.dp)
                        ) {
                            // L0 顶栏：返回「音效中心」+ 标题「调音台」+ 总开关
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 8.dp)
                                ) {
                                    IconButton(
                                        onClick = onBack,
                                        modifier = Modifier.size(44.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                            contentDescription = "返回音效中心",
                                            tint = primaryText
                                        )
                                    }
                                    Column {
                                        Text(
                                            text = if (isEn) "Sound Studio" else "调音台",
                                            color = primaryText,
                                            fontSize = 18.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            maxLines = 1
                                        )
                                        Text(
                                            text = if (isEn) {
                                                if (state.isEnabled) "Active: ${state.activeDisplayName}" else "Bypass"
                                            } else {
                                                if (state.isEnabled) "当前生效：${state.activeDisplayName}" else "直通原声 · 滑动参数将自动启用"
                                            },
                                            color = if (state.isEnabled) ConceptPrimary else subText,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }

                                Switch(
                                    checked = state.isEnabled,
                                    onCheckedChange = { AudioEffectManager.setEnabled(it) },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color.White,
                                        checkedTrackColor = ConceptPrimary
                                    )
                                )
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            // L1 轻量双栏弹性滑动胶囊（保留全站同源 ExpressiveMicroSpring，延迟至绘制期读取实现零重组）
                            val pillFractionState = animateFloatAsState(
                                targetValue = selectedTab.toFloat(),
                                animationSpec = if (reducedMotion) {
                                    tween(durationMillis = 100)
                                } else {
                                    ConceptMotion.expressiveSpring(
                                        visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
                                    )
                                },
                                label = "viperTabSlidingPill"
                            )
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = conceptElevatedSurfaceColor(),
                                contentColor = primaryText,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                BoxWithConstraints(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(4.dp)
                                ) {
                                    val tabCount = SoundStudioTab.entries.size
                                    val tabGap = 6.dp
                                    val singleTabWidth = (maxWidth - tabGap * (tabCount - 1)) / tabCount

                                    Box(
                                        modifier = Modifier
                                            .width(singleTabWidth)
                                            .height(44.dp)
                                            .graphicsLayer {
                                                val frac = pillFractionState.value
                                                val fractionalPart = abs(frac - frac.roundToInt().toFloat())
                                                translationX = frac * (singleTabWidth.toPx() + tabGap.toPx())
                                                scaleX = if (reducedMotion) {
                                                    1f
                                                } else {
                                                    1f + 0.06f * kotlin.math.sin(fractionalPart * Math.PI.toFloat())
                                                }
                                            }
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(ConceptPrimary)
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(tabGap)
                                    ) {
                                        SoundStudioTab.entries.forEach { tab ->
                                            val selected = selectedTab == tab.index
                                            val tabTextColor by animateColorAsState(
                                                targetValue = if (selected) Color.White else primaryText,
                                                animationSpec = tween(200),
                                                label = "studioTabTxt_${tab.index}"
                                            )
                                            val tabSubColor by animateColorAsState(
                                                targetValue = if (selected) Color.White.copy(alpha = 0.84f) else subText,
                                                animationSpec = tween(200),
                                                label = "studioTabSub_${tab.index}"
                                            )
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.Center,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .height(44.dp)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .softClickable { selectedTab = tab.index }
                                                    .padding(horizontal = 8.dp)
                                            ) {
                                                Icon(
                                                    imageVector = tab.icon,
                                                    contentDescription = null,
                                                    tint = tabTextColor,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Column(horizontalAlignment = Alignment.Start) {
                                                    Text(
                                                        text = if (isEn) tab.titleEn else tab.titleZh,
                                                        color = tabTextColor,
                                                        fontSize = 13.sp,
                                                        fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.Bold,
                                                        maxLines = 1,
                                                        softWrap = false
                                                    )
                                                    Text(
                                                        text = if (isEn) tab.subtitleEn else tab.subtitleZh,
                                                        color = tabSubColor,
                                                        fontSize = 9.5.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        maxLines = 1,
                                                        softWrap = false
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
            ) { innerPadding ->
                // L2 独立内容视口：.clipToBounds() + horizontalCategorySwipe（右滑到底直接退回音效中心）
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .clipToBounds()
                        .horizontalCategorySwipe(
                            currentIndex = selectedTab,
                            itemCount = SoundStudioTab.entries.size,
                            onSelectIndex = { selectedTab = it },
                            onSwipeRightAtStart = onBack
                        ),
                    contentAlignment = Alignment.TopCenter
                ) {
                    AnimatedContent(
                        targetState = selectedTab,
                        modifier = Modifier
                            .then(
                                if (adaptive.isLargeScreenDevice) Modifier.widthIn(max = 920.dp) else Modifier
                            )
                            .fillMaxSize(),
                        transitionSpec = {
                            conceptCategoryContentTransition(if (targetState > initialState) 1 else -1)
                        },
                        label = "soundStudioTwoTabSwitch"
                    ) { page ->
                        if (page == 0) {
                            AcousticFieldTuningTab(state = state)
                        } else {
                            ProfessionalEqualizerPage(state = state)
                        }
                    }
                }
            }
        }
    }
}

/**
 * 单次固定测量 + GPU 裁剪平滑高度折叠容器（与电台广场同源物理曲线，消除逐帧重排与末帧突跳）。
 */
@Composable
internal fun SmoothCollapsibleSectionContainer(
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
                    tween(durationMillis = 100, easing = ConceptMotion.EmphasizedDecelerate)
                } else {
                    tween(durationMillis = 360, easing = ConceptMotion.ExpressivePageEasing)
                }
            )
        } else if (keepMounted) {
            progress.animateTo(
                targetValue = 0f,
                animationSpec = if (reducedMotion) {
                    tween(durationMillis = 90, easing = ConceptMotion.EmphasizedAccelerate)
                } else {
                    tween(durationMillis = 300, easing = ConceptMotion.ExpressivePageEasing)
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
                val currentH = (placeable.height * p).roundToInt().coerceAtLeast(0)
                val slideOffsetPx = 5.dp.toPx()
                layout(placeable.width, currentH) {
                    if (currentH > 0) {
                        if (p >= 0.999f) {
                            placeable.place(0, 0)
                        } else {
                            placeable.placeWithLayer(0, 0) {
                                alpha = (p * 1.25f).coerceIn(0f, 1f)
                                translationY = if (reducedMotion) 0f else -(1f - p) * slideOffsetPx
                            }
                        }
                    }
                }
            }
    ) {
        content()
    }
}
