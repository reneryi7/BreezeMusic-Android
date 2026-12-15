package com.concept.music.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import com.concept.music.data.model.Song
import androidx.compose.ui.graphics.FilterQuality
import com.concept.music.ui.components.ConceptAnchoredPopup
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.components.ConceptSoftFloatingVisibility
import com.concept.music.ui.components.conceptSoftPopupShadow
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptMintAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimaryDark
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.ConceptFluidRefreshIcon
import com.concept.music.ui.theme.softClickable

internal data class PersonalFmModePalette(
    val modeLabel: String,
    val hintText: String,
    val accent: Color,
    val onAccent: Color,
    val gradStart: Color,
    val gradMid: Color,
    val gradEnd: Color,
    val sheetBg: Color
)

@Composable
internal fun rememberPersonalFmModePalette(fmSongPoolId: Int, isDark: Boolean): PersonalFmModePalette {
    val targetAccent = when (fmSongPoolId) {
        1 -> if (isDark) Color(0xFFF5B041) else Color(0xFFC97A00) // 熟悉：暖琥珀流金
        2 -> if (isDark) Color(0xFF9B7BFF) else Color(0xFF6848E8) // 尝鲜：极光鸢尾紫蓝
        else -> if (isDark) Color(0xFF26DEBF) else ConceptMintAccent // 平衡：保持原始薄荷绿渐变不变
    }
    val targetGradStart = when (fmSongPoolId) {
        1 -> if (isDark) Color(0xFF2B1F12) else Color(0xFFFFF2DE)
        2 -> if (isDark) Color(0xFF1E1838) else Color(0xFFEFE9FF)
        else -> if (isDark) Color(0xFF102A2C) else Color(0xFFE0FBF4)
    }
    val targetGradMid = when (fmSongPoolId) {
        1 -> if (isDark) Color(0xFF211B24) else Color(0xFFFFF7EC)
        2 -> if (isDark) Color(0xFF161E38) else Color(0xFFEAF2FF)
        else -> if (isDark) Color(0xFF122234) else Color(0xFFECF6FF)
    }
    val targetGradEnd = when (fmSongPoolId) {
        1 -> if (isDark) Color(0xFF141826) else Color(0xFFF7F2FF)
        2 -> if (isDark) Color(0xFF141828) else Color(0xFFF4F8FF)
        else -> if (isDark) Color(0xFF141B2B) else Color(0xFFF5F4FF)
    }
    val targetSheetBg = when (fmSongPoolId) {
        1 -> if (isDark) Color(0xFF1B1612) else Color(0xFFFFFBF4)
        2 -> if (isDark) Color(0xFF151326) else Color(0xFFF7F5FF)
        else -> if (isDark) Color(0xFF0E1D22) else Color(0xFFF2FCF9)
    }
    val animSpec = tween<Color>(durationMillis = 320, easing = FastOutSlowInEasing)
    val accent by animateColorAsState(targetAccent, animSpec, label = "fmAccent")
    val gradStart by animateColorAsState(targetGradStart, animSpec, label = "fmGradStart")
    val gradMid by animateColorAsState(targetGradMid, animSpec, label = "fmGradMid")
    val gradEnd by animateColorAsState(targetGradEnd, animSpec, label = "fmGradEnd")
    val sheetBg by animateColorAsState(targetSheetBg, animSpec, label = "fmSheetBg")

    val onAccent = when {
        !isDark -> Color.White
        fmSongPoolId == 1 -> Color(0xFF261704)
        fmSongPoolId == 2 -> Color(0xFF120A2A)
        else -> Color(0xFF06201D)
    }
    val isEn = com.concept.music.util.LocalIsEnglishUi.current
    val (label, hint) = when (fmSongPoolId) {
        1 -> if (isEn) ("Familiar" to "") else ("熟悉" to "贴近常听风格 · 少量穿插已收藏")
        2 -> if (isEn) ("Fresh" to "") else ("尝鲜" to "跨语种跨曲风 · 发现全新好歌")
        else -> if (isEn) ("Balanced" to "") else ("平衡" to "更多未听新歌 · 少量收藏点缀")
    }
    return PersonalFmModePalette(
        modeLabel = label,
        hintText = hint,
        accent = accent,
        onAccent = onAccent,
        gradStart = gradStart,
        gradMid = gradMid,
        gradEnd = gradEnd,
        sheetBg = sheetBg
    )
}

/**
 * 猜你喜欢「圆角方形封套 + 右侧半露黑胶唱片」视觉组件（迁移自 BreezeMusic For Windows .fm-sleeve-vinyl-stage）：
 * - 总尺寸 120dp × 82dp：前景 82dp 圆角方形封套（15dp 圆角 + 145° 斜向光泽）+ 后景向右半露 45% 的 76dp 黑胶圆盘；
 * - 黑胶盘面纯 Canvas 渲染深黑径向质感、同心细压纹沟槽、35°/180° 对角丝绸反光、37.5% 圆形封面盘心贴纸与 7dp 银白轴孔；
 * - 物理动效：播放态 9.5s/圈 连续相位旋转（暂停原地定格、后台零唤醒）；切歌触发 480ms 物理换碟仪式（缩回封套 → 封套换图 → 滑出就位）。
 */
@Composable
private fun FmSleeveVinylStage(
    coverUrl: String,
    songKey: String,
    isPlaying: Boolean,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    val reducedMotion = com.concept.music.ui.theme.LocalReducedMotionEnabled.current
    val isLifecycleStarted = com.concept.music.ui.theme.rememberIsScreenActiveAndVisible()
    val isCoveredByOverlay = com.concept.music.ui.theme.LocalGlobalOverlayCoversNavContent.current

    var displayedCoverUrl by remember { mutableStateOf(coverUrl) }
    var displayedKey by remember { mutableStateOf(songKey) }
    var isSwapping by remember { mutableStateOf(false) }

    LaunchedEffect(songKey, coverUrl) {
        if (displayedCoverUrl.isBlank() && coverUrl.isNotBlank()) {
            displayedCoverUrl = coverUrl
            displayedKey = songKey
            return@LaunchedEffect
        }
        if (songKey == displayedKey && coverUrl == displayedCoverUrl) return@LaunchedEffect
        if (reducedMotion) {
            displayedCoverUrl = coverUrl
            displayedKey = songKey
            isSwapping = false
            return@LaunchedEffect
        }
        isSwapping = true
        delay(180L)
        displayedCoverUrl = coverUrl
        displayedKey = songKey
        delay(300L)
        isSwapping = false
    }

    // 30fps 柔和相位旋转积分器（9.5s/圈 = 37.8947°/s，76dp 卡片半露黑胶约 1.26°/帧 ≈ 0.8px/帧，丝滑无顿挫且较 120Hz 降唤醒 4×）；
    // 暂停、退后台、熄屏/窗口不可见、全屏浮层遮挡或减弱动态效果时自动停转零耗电
    val isLegacyGpu = android.os.Build.VERSION.SDK_INT <= 30
    var vinylRotationDeg by remember { mutableFloatStateOf(0f) }
    val shouldSpinFmVinyl = isPlaying && !isSwapping && !reducedMotion && isLifecycleStarted && !isCoveredByOverlay
    LaunchedEffect(shouldSpinFmVinyl) {
        if (!shouldSpinFmVinyl) return@LaunchedEffect
        val throttleSleepMs = 26L // 精准对齐 60/120Hz VSYNC → 33.3ms (30fps)，避免 120Hz Choreographer 无效空唤醒
        var lastNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastNanos != 0L) {
                    val deltaSec = ((frameNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.12f)
                    vinylRotationDeg = (vinylRotationDeg + deltaSec * (360f / 9.5f)) % 360f
                }
                lastNanos = frameNanos
            }
            if (!com.concept.music.ui.theme.DisplayRefreshRateVoting.isInActiveInteractionWindow()) {
                delay(throttleSleepMs)
            }
        }
    }

    val vinylSlideOffsetDpState = animateFloatAsState(
        targetValue = if (isSwapping) 16f else 44f,
        animationSpec = spring(dampingRatio = 0.88f, stiffness = 260f),
        label = "fmVinylSlideX"
    )
    val vinylSlideScaleState = animateFloatAsState(
        targetValue = if (isSwapping) 0.92f else 1f,
        animationSpec = spring(dampingRatio = 0.88f, stiffness = 260f),
        label = "fmVinylSlideScale"
    )
    val vinylSlideAlphaState = animateFloatAsState(
        targetValue = if (isSwapping) 0.38f else 1f,
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = "fmVinylSlideAlpha"
    )

    val sleeveSize = 82.dp
    val vinylSize = 76.dp
    val labelModel = rememberOptimizedAsyncImageModel(rawUrl = displayedCoverUrl, sizePx = 120, targetCdnSize = "150")

    Box(
        modifier = modifier
            .width(120.dp)
            .height(sleeveSize),
        contentAlignment = Alignment.CenterStart
    ) {
        // 后景：向右半露 45% 的黑胶唱片圆盘（100% GPU graphicsLayer 位移/缩放/透明度，0 重组 0 布局重排）
        Box(
            modifier = Modifier
                .size(vinylSize)
                .zIndex(1f)
                .graphicsLayer {
                    translationX = vinylSlideOffsetDpState.value.dp.toPx()
                    val s = vinylSlideScaleState.value
                    scaleX = s
                    scaleY = s
                    alpha = vinylSlideAlphaState.value
                },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (isLegacyGpu) Modifier
                        else Modifier.shadow(
                            elevation = if (isDark) 10.dp else 7.dp,
                            shape = CircleShape,
                            ambientColor = Color.Black.copy(alpha = 0.5f),
                            spotColor = Color.Black.copy(alpha = 0.5f)
                        )
                    )
                    .graphicsLayer {
                        rotationZ = vinylRotationDeg
                        shape = CircleShape
                        clip = true
                        compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawWithCache {
                            val r = size.minDimension / 2f
                            val centerOffset = Offset(size.width / 2f, size.height / 2f)
                            val baseBrush = Brush.radialGradient(
                                0.0f to Color(0xFF24262E),
                                0.62f to Color(0xFF101116),
                                1.0f to Color(0xFF07080B),
                                center = centerOffset,
                                radius = r.coerceAtLeast(1f)
                            )
                            val sheenBrush = Brush.sweepGradient(
                                0.00f to Color.Transparent,
                                0.09f to Color.White.copy(alpha = 0.14f),
                                0.22f to Color.Transparent,
                                0.48f to Color.White.copy(alpha = 0.08f),
                                0.64f to Color.Transparent,
                                0.92f to Color.White.copy(alpha = 0.12f),
                                1.00f to Color.Transparent,
                                center = centerOffset
                            )
                            val grooveStart = r * 0.42f
                            val grooveEnd = r * 0.94f
                            val grooveSteps = 11
                            val grooveStep = (grooveEnd - grooveStart) / grooveSteps
                            val grooveStroke = Stroke(width = 0.75.dp.toPx())
                            val rimStroke = Stroke(width = 0.7.dp.toPx())
                            val rimRadius = r - 0.5.dp.toPx()
                            val evenGrooveColor = Color.White.copy(alpha = 0.06f)
                            val oddGrooveColor = Color.White.copy(alpha = 0.03f)
                            val rimColor = Color.White.copy(alpha = 0.08f)
                            onDrawBehind {
                                drawCircle(brush = baseBrush, radius = r, center = centerOffset)
                                for (i in 0..grooveSteps) {
                                    drawCircle(
                                        color = if (i % 2 == 0) evenGrooveColor else oddGrooveColor,
                                        radius = grooveStart + i * grooveStep,
                                        center = centerOffset,
                                        style = grooveStroke
                                    )
                                }
                                drawCircle(brush = sheenBrush, radius = r * 0.96f, center = centerOffset)
                                drawCircle(color = rimColor, radius = rimRadius, center = centerOffset, style = rimStroke)
                            }
                        }
                )

                // 5. 37.5% 圆形封面盘心贴纸（28.5dp）
                Box(
                    modifier = Modifier
                        .size(28.5.dp)
                        .then(if (isLegacyGpu) Modifier else Modifier.shadow(3.dp, CircleShape))
                        .clip(CircleShape)
                        .background(Brush.linearGradient(listOf(accentColor, ConceptPrimaryDark))),
                    contentAlignment = Alignment.Center
                ) {
                    if (labelModel != null) {
                        AsyncImage(
                            model = labelModel,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            filterQuality = FilterQuality.Low,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                // 6. 正中心 7dp 银白金属主轴孔
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .then(if (isLegacyGpu) Modifier else Modifier.shadow(1.5.dp, CircleShape))
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                listOf(Color(0xFFF3F4F6), Color(0xFFD1D5DB), Color(0xFF9CA3AF))
                            )
                        )
                )
            }
        }

        // 前景：圆角方形唱片封套（82dp × 82dp）+ 切歌滑移切换 + 145° 斜向光泽
        AnimatedContent(
            targetState = displayedKey to displayedCoverUrl,
            transitionSpec = {
                if (reducedMotion) {
                    fadeIn(tween(120)) togetherWith fadeOut(tween(120))
                } else {
                    (slideInHorizontally(spring(dampingRatio = 0.88f, stiffness = 280f)) { it / 5 } +
                        fadeIn(tween(280)) +
                        scaleIn(spring(dampingRatio = 0.88f, stiffness = 280f), initialScale = 0.92f))
                        .togetherWith(
                            slideOutHorizontally(tween(240, easing = FastOutSlowInEasing)) { -it / 6 } +
                                fadeOut(tween(210)) +
                                scaleOut(tween(240), targetScale = 0.94f)
                        )
                }
            },
            modifier = Modifier
                .size(sleeveSize)
                .zIndex(2f),
            label = "fmSleeveCoverSwap"
        ) { (_, targetCover) ->
            val targetModel = rememberOptimizedAsyncImageModel(rawUrl = targetCover, sizePx = 240, targetCdnSize = "240")
            val sleeveShape = RoundedCornerShape(15.dp)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(
                        if (isLegacyGpu) Modifier
                        else Modifier.shadow(
                            elevation = if (isDark) 10.dp else 7.dp,
                            shape = sleeveShape,
                            ambientColor = if (isDark) Color.Black.copy(alpha = 0.55f) else accentColor.copy(alpha = 0.28f),
                            spotColor = if (isDark) Color.Black.copy(alpha = 0.55f) else accentColor.copy(alpha = 0.24f)
                        )
                    )
                    .clip(sleeveShape)
                    .background(Brush.linearGradient(listOf(accentColor.copy(alpha = 0.72f), ConceptPrimaryDark))),
                contentAlignment = Alignment.Center
            ) {
                if (targetModel != null) {
                    AsyncImage(
                        model = targetModel,
                        contentDescription = "猜你喜欢唱片封面",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Radio,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(28.dp)
                    )
                }
                // 145° 纸质/亚克力封套微高光
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawRect(
                        brush = Brush.linearGradient(
                            colorStops = arrayOf(
                                0.0f to Color.White.copy(alpha = 0.20f),
                                0.46f to Color.Transparent,
                                1.0f to Color.Transparent
                            ),
                            start = Offset(0f, 0f),
                            end = Offset(size.width * 0.78f, size.height * 0.78f)
                        )
                    )
                }
            }
        }
    }
}

internal data class PersonalFmModeOption(
    val poolId: Int,
    val label: String,
    val description: String,
    val darkAccent: Color,
    val lightAccent: Color
)

internal val PERSONAL_FM_MODE_OPTIONS = listOf(
    PersonalFmModeOption(
        poolId = 0,
        label = "平衡",
        description = "更多新歌推荐，少量收藏点缀",
        darkAccent = Color(0xFF26DEBF),
        lightAccent = ConceptMintAccent
    ),
    PersonalFmModeOption(
        poolId = 1,
        label = "熟悉",
        description = "贴近常听歌手与风格，穿插少量收藏",
        darkAccent = Color(0xFFF5B041),
        lightAccent = Color(0xFFC97A00)
    ),
    PersonalFmModeOption(
        poolId = 2,
        label = "尝鲜",
        description = "探索不常听的语种与曲风",
        darkAccent = Color(0xFF9B7BFF),
        lightAccent = Color(0xFF6848E8)
    )
)

/**
 * 猜你喜欢抽屉专用内联弹性三模式滑块（平衡 / 熟悉 / 尝鲜）：
 * - 全宽无边框柔和圆角底槽 + 底层弹性水平滑动高亮胶囊（120Hz 绘制阶段延迟读取位移，零重组）；
 * - 零二次弹窗嵌套，一步直切推荐模式并附带克制轻触觉反馈，完整响应减弱动画与深浅双主题。
 */
@Composable
internal fun PersonalFmInlineModeSelector(
    selectedPoolId: Int,
    isDark: Boolean,
    onSelectPool: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val reducedMotion = LocalReducedMotionEnabled.current
    val haptic = LocalHapticFeedback.current
    val selectedIndex = remember(selectedPoolId) {
        PERSONAL_FM_MODE_OPTIONS.indexOfFirst { it.poolId == selectedPoolId }.coerceAtLeast(0)
    }
    val selectedOption = PERSONAL_FM_MODE_OPTIONS.getOrElse(selectedIndex) { PERSONAL_FM_MODE_OPTIONS.first() }
    val targetAccent = if (isDark) selectedOption.darkAccent else selectedOption.lightAccent
    val highlightColor by animateColorAsState(
        targetValue = targetAccent.copy(alpha = if (isDark) 0.24f else 0.16f),
        animationSpec = if (reducedMotion) tween(90) else tween(durationMillis = 240, easing = FastOutSlowInEasing),
        label = "fmInlineModeHighlightColor"
    )

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (isDark) 0.08f else 0.055f),
        shadowElevation = 0.dp,
        modifier = modifier
            .fillMaxWidth()
            .height(40.dp)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(3.5.dp)
        ) {
            val segmentCount = PERSONAL_FM_MODE_OPTIONS.size.coerceAtLeast(1)
            val segmentWidth = maxWidth / segmentCount
            val indicatorOffsetXState = animateDpAsState(
                targetValue = segmentWidth * selectedIndex,
                animationSpec = if (reducedMotion) snap<Dp>() else ConceptMotion.expressiveSpring<Dp>(),
                label = "fmInlineModeIndicatorOffsetX"
            )

            // 底层弹性滑动高亮胶囊（绘制期延迟读取平移量，120Hz 滑动零重组）
            Box(
                modifier = Modifier
                    .width(segmentWidth)
                    .fillMaxHeight()
                    .graphicsLayer {
                        translationX = indicatorOffsetXState.value.toPx()
                    }
                    .clip(RoundedCornerShape(12.5.dp))
                    .background(highlightColor)
            )

            // 前景三段等宽模式项
            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PERSONAL_FM_MODE_OPTIONS.forEach { option ->
                    val isSelected = option.poolId == selectedPoolId
                    val optionAccent = if (isDark) option.darkAccent else option.lightAccent
                    val textColor by animateColorAsState(
                        targetValue = if (isSelected) optionAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                        animationSpec = tween(durationMillis = if (reducedMotion) 90 else 180),
                        label = "fmInlineModeLabelColor_${option.poolId}"
                    )
                    val dotColor by animateColorAsState(
                        targetValue = if (isSelected) optionAccent else optionAccent.copy(alpha = if (isDark) 0.58f else 0.48f),
                        animationSpec = tween(durationMillis = if (reducedMotion) 90 else 180),
                        label = "fmInlineModeDotColor_${option.poolId}"
                    )
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(12.5.dp))
                            .softClickable(
                                pressScale = 0.94f,
                                onClick = {
                                    if (!isSelected) {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onSelectPool(option.poolId)
                                    }
                                }
                            )
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(dotColor)
                            )
                            val isEn = com.concept.music.util.LocalIsEnglishUi.current
                            val optionLabel = if (isEn) {
                                when (option.poolId) {
                                    1 -> "Familiar"
                                    2 -> "Fresh"
                                    else -> "Balanced"
                                }
                            } else option.label
                            Text(
                                text = optionLabel,
                                color = textColor,
                                fontSize = 12.8.sp,
                                fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 猜你喜欢抽屉头部「自动续播」巧思微开关胶囊：
 * - 无边框柔和胶囊内嵌无限符号、清晰标签与 24×13.5dp 定制迷你滑动开关；
 * - 一眼可辨识为可点击状态开关，既优雅克制又绝不挤压窄屏头部空间。
 */
@Composable
internal fun PersonalFmAutoAppendMiniToggle(
    enabled: Boolean,
    accentColor: Color,
    isDark: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val reducedMotion = LocalReducedMotionEnabled.current
    val haptic = LocalHapticFeedback.current
    val capsuleColor by animateColorAsState(
        targetValue = if (enabled) {
            accentColor.copy(alpha = if (isDark) 0.16f else 0.11f)
        } else {
            MaterialTheme.colorScheme.onSurface.copy(alpha = if (isDark) 0.08f else 0.055f)
        },
        animationSpec = tween(durationMillis = if (reducedMotion) 90 else 180),
        label = "fmAutoAppendCapsuleBg"
    )
    val contentColor by animateColorAsState(
        targetValue = if (enabled) accentColor else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(durationMillis = if (reducedMotion) 90 else 180),
        label = "fmAutoAppendContentColor"
    )
    val trackColor by animateColorAsState(
        targetValue = if (enabled) {
            accentColor
        } else {
            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f)
        },
        animationSpec = tween(durationMillis = if (reducedMotion) 90 else 180),
        label = "fmAutoAppendTrackColor"
    )
    val thumbOffsetXState = animateDpAsState(
        targetValue = if (enabled) 12.5.dp else 2.dp,
        animationSpec = if (reducedMotion) snap<Dp>() else ConceptMotion.expressiveSpring<Dp>(),
        label = "fmAutoAppendThumbOffsetX"
    )

    Surface(
        shape = CircleShape,
        color = capsuleColor,
        shadowElevation = 0.dp,
        modifier = modifier
            .semantics(mergeDescendants = true) {
                role = Role.Switch
                toggleableState = if (enabled) ToggleableState.On else ToggleableState.Off
            }
            .softClickable(
                pressScale = 0.94f,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onToggle()
                }
            )
    ) {
        Row(
            modifier = Modifier.padding(start = 8.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.AllInclusive,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = com.concept.music.util.breezeText("自动续播", "Autoplay"),
                color = contentColor,
                fontSize = 11.5.sp,
                fontWeight = if (enabled) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                softWrap = false
            )
            Box(
                modifier = Modifier
                    .size(width = 24.dp, height = 13.5.dp)
                    .clip(CircleShape)
                    .background(trackColor),
                contentAlignment = Alignment.CenterStart
            ) {
                Box(
                    modifier = Modifier
                        .size(9.5.dp)
                        .graphicsLayer {
                            translationX = thumbOffsetXState.value.toPx()
                        }
                        .clip(CircleShape)
                        .background(
                            if (enabled) Color.White
                            else Color.White.copy(alpha = if (isDark) 0.85f else 0.96f)
                        )
                )
            }
        }
    }
}

/**
 * 猜你喜欢顶栏极简单胶囊（模式色点 + 当前模式名 + 下拉小箭头 ▾）：
 * 点击原地弹出 ConceptAnchoredPopup 三模式直选菜单，一步直达平衡 / 熟悉 / 尝鲜。
 */
@Composable
private fun PersonalFmModeMinimalPill(
    modeLabel: String,
    modeAccent: Color,
    isDark: Boolean,
    expanded: Boolean,
    onClick: () -> Unit
) {
    val arrowRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
        label = "fmModePillArrowRotation"
    )
    Surface(
        shape = CircleShape,
        color = modeAccent.copy(alpha = if (isDark) 0.16f else 0.11f),
        modifier = Modifier.softClickable(
            pressScale = 0.93f,
            onClick = onClick
        )
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 7.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.5.dp)
        ) {
            // 左侧 6dp 模式色点
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(modeAccent)
            )
            AnimatedContent(
                targetState = modeLabel,
                transitionSpec = {
                    fadeIn(tween(180)) togetherWith fadeOut(tween(120))
                },
                label = "fmMinimalModeLabel"
            ) { labelText ->
                Text(
                    text = labelText,
                    color = modeAccent,
                    fontSize = 11.8.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false
                )
            }
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = "选择推荐模式",
                tint = modeAccent,
                modifier = Modifier
                    .size(15.dp)
                    .graphicsLayer { rotationZ = arrowRotation }
            )
        }
    }
}

/**
 * 猜你喜欢 · 黑胶封套画境卡片（黄金精简档 + 布局 1 两段舒展右下贴底播控，总高约 162dp）：
 * - 顶栏：左侧纯净「猜你喜欢」标题 + 右侧样式 C 极简三模式微点徽标与无框焕新图标；
 * - 主舞台：左侧 Windows 迁移款「方形封套 + 半露黑胶」，右侧占满全宽的双行歌名/歌手 + 贴底齐平极简 3 键（不喜欢 / 播放暂停 / 下一首）；
 * - 负反馈展开：点击「不喜欢」后在卡片底部原地浮现等宽无框操作条（不听这首 / 少推歌手），零高度抖动。
 */
@Composable
internal fun PersonalFmPlayerCard(
    activeSong: Song?,
    isPlaying: Boolean,
    isRefreshing: Boolean,
    fmSongPoolId: Int = 0,
    onOpenList: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    onDislikeSong: () -> Unit = {},
    onDislikeArtist: () -> Unit = {},
    onSelectPool: (Int) -> Unit = {},
    onRefreshNewBatch: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val isEn = com.concept.music.util.LocalIsEnglishUi.current
    var fmCardSpin by remember { mutableIntStateOf(0) }
    var showModeMenu by remember { mutableStateOf(false) }
    var showInlineDislikeChoices by remember(activeSong?.id, activeSong?.hash) { mutableStateOf(false) }

    val palette = rememberPersonalFmModePalette(fmSongPoolId, isDark)
    val modeAccent = palette.accent
    val playerCardBrush = Brush.linearGradient(listOf(palette.gradStart, palette.gradMid, palette.gradEnd))
    val primaryArtistName = remember(activeSong?.artist) {
        activeSong?.artist?.split("、", "/", ",", "&")?.firstOrNull()?.trim().orEmpty()
    }

    val isLegacyGpu = android.os.Build.VERSION.SDK_INT <= 30
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = conceptFloatingCardColor(),
        shadowElevation = if (isDark || isLegacyGpu) 0.dp else 5.dp,
        modifier = Modifier
            .fillMaxWidth()
            .softCardClickable(
                shape = RoundedCornerShape(26.dp),
                clip = false,
                onClick = onOpenList
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(26.dp))
                .background(playerCardBrush)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 16.dp)
            ) {
                // 1. 顶栏：左侧纯净「猜你喜欢」标题 + 右侧样式 C 极简三模式微点切换 & 无框焕新
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Text(
                            text = if (isEn) "Personal FM" else "猜你喜欢",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 17.5.sp,
                                letterSpacing = 0.3.sp
                            ),
                            maxLines = 1,
                            softWrap = false
                        )
                        if (isPlaying) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(modeAccent)
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Box {
                            PersonalFmModeMinimalPill(
                                modeLabel = palette.modeLabel,
                                modeAccent = modeAccent,
                                isDark = isDark,
                                expanded = showModeMenu,
                                onClick = { showModeMenu = !showModeMenu }
                            )

                            ConceptAnchoredPopup(
                                expanded = showModeMenu,
                                onDismissRequest = { showModeMenu = false },
                                width = 236.dp,
                                alignment = Alignment.TopEnd,
                                anchorOffsetY = 34.dp,
                                cornerRadius = 18.dp
                            ) { requestAnimatedDismiss ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 8.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    PERSONAL_FM_MODE_OPTIONS.forEach { option ->
                                        val isSelected = fmSongPoolId == option.poolId
                                        val optionAccent = if (isDark) option.darkAccent else option.lightAccent
                                        Surface(
                                            shape = RoundedCornerShape(13.dp),
                                            color = if (isSelected) {
                                                optionAccent.copy(alpha = if (isDark) 0.16f else 0.11f)
                                            } else {
                                                Color.Transparent
                                            },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .softCardClickable(shape = RoundedCornerShape(13.dp)) {
                                                    val targetPoolId = option.poolId
                                                    requestAnimatedDismiss(null)
                                                    if (targetPoolId != fmSongPoolId) {
                                                        onSelectPool(targetPoolId)
                                                    }
                                                }
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(8.dp)
                                                        .clip(CircleShape)
                                                        .background(optionAccent)
                                                )
                                                Spacer(modifier = Modifier.width(10.dp))
                                                Column(modifier = Modifier.weight(1f)) {
                                                    val optLabel = if (isEn) {
                                                        when (option.poolId) {
                                                            1 -> "Familiar"
                                                            2 -> "Fresh"
                                                            else -> "Balanced"
                                                        }
                                                    } else option.label
                                                    Text(
                                                        text = optLabel,
                                                        color = if (isSelected) optionAccent else MaterialTheme.colorScheme.onSurface,
                                                        fontSize = 13.5.sp,
                                                        fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.Bold,
                                                        maxLines = 1,
                                                        softWrap = false
                                                    )
                                                    if (!isEn) {
                                                        Spacer(modifier = Modifier.height(1.5.dp))
                                                        Text(
                                                            text = option.description,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            fontSize = 11.sp,
                                                            lineHeight = 14.5.sp,
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                }
                                                if (isSelected) {
                                                    Spacer(modifier = Modifier.width(6.dp))
                                                    Icon(
                                                        imageVector = Icons.Rounded.Check,
                                                        contentDescription = "当前模式",
                                                        tint = optionAccent,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(40.dp)
                                .softClickable(
                                    enabled = !isRefreshing,
                                    pressScale = 0.88f,
                                    onClick = {
                                        fmCardSpin += 1
                                        onRefreshNewBatch()
                                    }
                                )
                        ) {
                            ConceptFluidRefreshIcon(
                                tint = modeAccent,
                                isRefreshing = isRefreshing,
                                spinTrigger = fmCardSpin,
                                modifier = Modifier.size(16.5.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // 2. 主舞台：左侧方形封套+半露黑胶（120×82dp）+ 右侧占满全宽的双行歌名/歌手与贴底 3 键播控
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FmSleeveVinylStage(
                        coverUrl = activeSong?.coverUrl.orEmpty(),
                        songKey = activeSong?.hash?.ifBlank { activeSong.id }.orEmpty(),
                        isPlaying = isPlaying,
                        accentColor = modeAccent
                    )

                    Spacer(modifier = Modifier.width(16.dp))

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 82.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        // 右上：纯净歌名与歌手，零多余徽章或胶囊挤压宽度
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 2.dp)
                        ) {
                            AnimatedContent(
                                targetState = activeSong?.title ?: if (isRefreshing) {
                                    if (isEn) "Tuning..." else "正在调频专属曲库..."
                                } else {
                                    if (isEn) "Tap to start FM" else "轻触开启私人漫游"
                                },
                                transitionSpec = {
                                    fadeIn(tween(220, easing = FastOutSlowInEasing))
                                        .togetherWith(fadeOut(tween(140, easing = FastOutSlowInEasing)))
                                },
                                label = "personalFmTitleTransition"
                            ) { displayTitle ->
                                Text(
                                    text = displayTitle,
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontWeight = FontWeight.ExtraBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontSize = 16.sp
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            val artistOrFallback = activeSong?.artist?.takeIf { it.isNotBlank() }
                                ?: if (isEn) "" else "按长期听感实时调校"
                            if (artistOrFallback.isNotBlank()) {
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = artistOrFallback,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontWeight = FontWeight.Medium,
                                        fontSize = 12.5.sp
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        // 右下：与封套底边齐平的极简 3 键区（不喜欢 / 主播放暂停 / 下一首；42dp 舒适触控热区，视觉圆形尺寸保持克制）
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(42.dp)
                                    .softClickable(
                                        enabled = activeSong != null,
                                        pressScale = 0.88f,
                                        onClick = { showInlineDislikeChoices = true }
                                    )
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = if (isDark) 0.09f else 0.055f))
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.HeartBroken,
                                        contentDescription = "不喜欢当前推荐",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                FilledIconButton(
                                    onClick = onTogglePlayPause,
                                    colors = IconButtonDefaults.filledIconButtonColors(
                                        containerColor = modeAccent,
                                        contentColor = palette.onAccent
                                    ),
                                    modifier = Modifier
                                        .size(40.dp)
                                        .shadow(
                                            elevation = 6.dp,
                                            shape = CircleShape,
                                            ambientColor = modeAccent,
                                            spotColor = modeAccent
                                        )
                                ) {
                                    Icon(
                                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                        contentDescription = if (isPlaying) "暂停随心听" else "播放随心听",
                                        modifier = Modifier.size(22.dp)
                                    )
                                }

                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(42.dp)
                                        .softClickable(
                                            pressScale = 0.88f,
                                            onClick = onSkipNext
                                        )
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(CircleShape)
                                            .background(modeAccent.copy(alpha = if (isDark) 0.14f else 0.10f))
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.SkipNext,
                                            contentDescription = "下一首",
                                            tint = modeAccent,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 零高度抖动全宽负反馈覆层条（点击右下「不喜欢」原地丝滑浮现，不挤压右侧、不拉高卡片）
            ConceptSoftFloatingVisibility(
                visible = showInlineDislikeChoices && activeSong != null,
                slideOffsetYDp = 16.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) { progressProvider ->
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .conceptSoftPopupShadow(
                            cornerRadius = 18.dp,
                            isDark = isDark,
                            ambientAlphaMultiplier = 0.85f,
                            progressProvider = progressProvider
                        )
                ) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = palette.sheetBg.copy(alpha = 1f),
                        shadowElevation = 0.dp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer {
                                alpha = (progressProvider() * 1.45f).coerceIn(0f, 1f)
                            }
                    ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(13.dp),
                            color = ConceptCoralAccent.copy(alpha = 0.14f),
                            modifier = Modifier
                                .weight(1f)
                                .softCardClickable(
                                    shape = RoundedCornerShape(13.dp),
                                    onClick = {
                                        showInlineDislikeChoices = false
                                        onDislikeSong()
                                    }
                                )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.HeartBroken,
                                    contentDescription = null,
                                    tint = ConceptCoralAccent,
                                    modifier = Modifier.size(14.5.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = if (isEn) "Dislike" else "不听这首歌",
                                    color = ConceptCoralAccent,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1
                                )
                            }
                        }

                        if (primaryArtistName.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(13.dp),
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (isDark) 0.12f else 0.07f),
                                modifier = Modifier
                                    .weight(1.15f)
                                    .softCardClickable(
                                        shape = RoundedCornerShape(13.dp),
                                        onClick = {
                                            showInlineDislikeChoices = false
                                            onDislikeArtist()
                                        }
                                    )
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.PersonOff,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(14.5.dp)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = if (isEn) "Less: $primaryArtistName" else "少推：$primaryArtistName",
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                                .softClickable { showInlineDislikeChoices = false }
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "收起",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
                }
            }
        }
    }
}
