package com.concept.music.ui.components

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.LyricTimelineItem
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.applyQuantizedSymmetricalBlur
import com.concept.music.ui.theme.readableOnDarkSurface
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.LyricAlignment
import com.concept.music.ui.viewmodel.LyricHighlightTheme
import kotlin.math.min
import kotlin.math.max
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 智能识别当前播放歌曲是否为纯中文歌曲（或无需展示翻译按钮）
 * 规则：
 * 1. 若歌词本身没有任何翻译内容 (!lyricData.hasTranslation 且所有行 translation 为空)，则不显示翻译按钮；
 * 2. 若歌曲主歌词不包含日文假名、韩文谚文，且拉丁字母占比极低（主要为中文汉字），判定为中文歌，自动隐藏翻译按钮。
 */
/**
 * 格式化播放页进度条上方评论计数：
 * - 小于 1000 显示准确数值（如 856）
 * - 大于等于 1000 用 k 为单位保留一位小数（如 1.1k）
 * - 大于等于 10000 用 w 为单位保留一位小数（如 1.2w）
 */
/**
 * 独立高定歌词页面：
 * - 右侧按钮与底部播放键全部去除边框线 (`.border(...)`)，采用圆润饱满的无边框磨砂胶囊与圆钮；
 * - 修复居中/居右对齐时左窄右宽不对称问题；
 * - 支持封面动态取色高亮主题 (`DYNAMIC_COVER`) 与副歌词字号缩放比 (`lyricTranslationScale`)。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RedesignedDedicatedLyricPage(
    lyricData: LyricData,
    currentLyricIndex: Int,
    currentPositionMs: Long,
    rawPositionMs: Long,
    lyricPositionProvider: () -> Long = { currentPositionMs },
    rawPositionProvider: () -> Long = { rawPositionMs },
    durationMs: Long,
    isPlaying: Boolean,
    isFavorite: Boolean,
    showTranslation: Boolean,
    showTranslationButton: Boolean,
    showPhonetic: Boolean,
    showPhoneticButton: Boolean = false,
    lyricFontSize: Float,
    lyricTranslationScale: Float = 0.80f,
    lyricAlignment: LyricAlignment,
    lyricWordByWord: Boolean,
    lyricBlurEnabled: Boolean,
    lyricBlurIntensity: Float,
    lyricLineSpacing: Float,
    lyricHighlightTheme: LyricHighlightTheme,
    dynamicCoverAccent: Color = ConceptPrimary,
    dynamicCoverSecondary: Color = ConceptCyanAccent,
    isRenderActive: Boolean = true,
    useSolidBlackEdgeFade: Boolean = false,
    onLineClick: (Int) -> Unit,
    onReturnToCover: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onToggleFavorite: () -> Unit,
    onToggleTranslation: () -> Unit,
    onTogglePhonetic: () -> Unit = {},
    onOpenLyricSettings: () -> Unit
) {
    val activePrimaryColor = if (lyricHighlightTheme == LyricHighlightTheme.DYNAMIC_COVER) {
        dynamicCoverAccent.readableOnDarkSurface(minLuminance = 0.46f)
    } else {
        Color(lyricHighlightTheme.primaryHex)
    }
    val activeSecondaryColor = if (lyricHighlightTheme == LyricHighlightTheme.DYNAMIC_COVER) {
        dynamicCoverSecondary.readableOnDarkSurface(minLuminance = 0.50f)
    } else {
        Color(lyricHighlightTheme.secondaryHex)
    }

    val timeline = remember(lyricData, durationMs) {
        lyricData.buildTimeline(songDurationMs = durationMs)
    }
    val activeTimelineIndex = rememberActiveTimelineIndex(
        timeline = timeline,
        currentLyricIndex = currentLyricIndex,
        currentPositionMs = currentPositionMs,
        isPlaying = isPlaying,
        isRenderActive = isRenderActive,
        positionProvider = lyricPositionProvider
    )

    Column(
        modifier = Modifier.fillMaxSize()
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onReturnToCover
                )
        ) {
            Crossfade(
                targetState = timeline.isEmpty,
                animationSpec = tween(durationMillis = 200),
                modifier = Modifier.fillMaxSize(),
                label = "dedicatedLyricEmptyCrossfade"
            ) { isLyricEmpty ->
            Box(modifier = Modifier.fillMaxSize()) {
            if (isLyricEmpty) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "纯音乐，暂无歌词或正在检索官方歌词...",
                        style = MaterialTheme.typography.bodyLarge.copy(
                            color = Color.White.copy(alpha = 0.55f),
                            fontWeight = FontWeight.Medium
                        )
                    )
                }
            } else {
                val listState = rememberLazyListState()
                val isDragged by listState.interactionSource.collectIsDraggedAsState()
                var isUserScrubbing by remember { mutableStateOf(false) }

                LaunchedEffect(isDragged) {
                    if (isDragged) {
                        isUserScrubbing = true
                    }
                }

                LaunchedEffect(isUserScrubbing, isDragged, listState.isScrollInProgress) {
                    if (isUserScrubbing && !isDragged && !listState.isScrollInProgress) {
                        delay(3200L)
                        isUserScrubbing = false
                    }
                }

                LaunchedEffect(timeline) {
                    isUserScrubbing = false
                }

                LaunchedEffect(activeTimelineIndex, isUserScrubbing, timeline) {
                    if (!isUserScrubbing && activeTimelineIndex in timeline.items.indices) {
                        val layoutInfo = listState.layoutInfo
                        val viewportHeight = (layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset).coerceAtLeast(360)
                        val goldenFocusOffset = -(viewportHeight * 0.28f).roundToInt()
                        val targetItem = layoutInfo.visibleItemsInfo.firstOrNull { it.index == activeTimelineIndex }
                        if (targetItem != null) {
                            val currentTargetCenter = targetItem.offset + (targetItem.size / 2)
                            val desiredCenter = -goldenFocusOffset
                            val scrollDelta = (currentTargetCenter - desiredCenter).toFloat()
                            if (abs(scrollDelta) > 2f) {
                                listState.animateScrollBy(
                                    value = scrollDelta,
                                    animationSpec = tween(
                                        durationMillis = 420,
                                        easing = ConceptMotion.LyricSmoothScrollEasing
                                    )
                                )
                            }
                        } else {
                            listState.animateScrollToItem(
                                index = activeTimelineIndex,
                                scrollOffset = goldenFocusOffset
                            )
                        }
                    }
                }

                // 仅在手动拖动歌词时计算视口居中行，自动滚动阶段 0 次外层重组
                val scrubTimelineIndex by remember(timeline.items) {
                    derivedStateOf {
                        if (!isUserScrubbing) return@derivedStateOf -1
                        val layoutInfo = listState.layoutInfo
                        val visibleItems = layoutInfo.visibleItemsInfo
                        if (visibleItems.isEmpty()) {
                            activeTimelineIndex.coerceIn(0, (timeline.items.size - 1).coerceAtLeast(0))
                        } else {
                            val viewportCenter = (layoutInfo.viewportStartOffset + layoutInfo.viewportEndOffset) / 2
                            visibleItems.minByOrNull { item ->
                                abs((item.offset + item.size / 2) - viewportCenter)
                            }?.index?.coerceIn(0, (timeline.items.size - 1).coerceAtLeast(0)) ?: 0
                        }
                    }
                }

                val textAlign = when (lyricAlignment) {
                    LyricAlignment.LEFT -> TextAlign.Start
                    LyricAlignment.CENTER -> TextAlign.Center
                    LyricAlignment.RIGHT -> TextAlign.End
                }
                val horizontalAlignment = when (lyricAlignment) {
                    LyricAlignment.LEFT -> Alignment.Start
                    LyricAlignment.CENTER -> Alignment.CenterHorizontally
                    LyricAlignment.RIGHT -> Alignment.End
                }
                val flowArrangement = when (lyricAlignment) {
                    LyricAlignment.LEFT -> Arrangement.Start
                    LyricAlignment.CENTER -> Arrangement.Center
                    LyricAlignment.RIGHT -> Arrangement.End
                }
                val supportsHardwareBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

                val isLargeScreen = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current.isLargeScreenDevice
                val effectiveLyricPageFontSize = if (isLargeScreen) (lyricFontSize + 2f).coerceAtMost(36f) else lyricFontSize

                // 平衡左右内边距，使歌词显示位置保持不变，同时在大屏下让左右两侧空白点击可返回封面页
                val startPad = when (lyricAlignment) {
                    LyricAlignment.CENTER -> 28.dp
                    LyricAlignment.RIGHT -> 16.dp
                    LyricAlignment.LEFT -> 8.dp
                }
                val endPad = when (lyricAlignment) {
                    LyricAlignment.CENTER -> 28.dp
                    LyricAlignment.RIGHT -> if (isLargeScreen) 28.dp else 54.dp
                    LyricAlignment.LEFT -> if (isLargeScreen) 28.dp else 50.dp
                }

                val seekToTimelineItem: (LyricTimelineItem) -> Unit = { item ->
                    when (item) {
                        is LyricTimelineItem.Vocal -> onLineClick(item.lyricLineIndex)
                        is LyricTimelineItem.Interlude -> onSeekTo(item.startTimeMs)
                    }
                }

                // 在平板端将歌词列表约束在中央原位置（widthIn(max = 560.dp)），使左右两侧空白区域完全暴露给外层 Box，点击左右空白即可返回封面页；
                // 同时在列表内部点击非歌词文字空白处也支持返回封面页；
                // API <= 30 老设备跳过全屏 8.2MB CompositingStrategy.Offscreen + DstIn 离屏 FBO（歌词行已自带按距离渐变透明度），彻底消除 Adreno GMEM 刷盘掉帧
                val lyricEdgeFadeMod = if (useSolidBlackEdgeFade) {
                    // 纯黑 OLED 背景直接叠加实黑渐变羽化，跳过 8~12MB 120Hz Offscreen FBO，像素输出 100% 一致
                    Modifier.drawWithCache {
                        val fadeH = (size.height * 0.12f).coerceIn(28.dp.toPx(), 72.dp.toPx())
                        val baseBg = Color(0xFF04060A)
                        val topFadeBrush = Brush.verticalGradient(
                            0.0f to baseBg,
                            1.0f to Color.Transparent,
                            startY = 0f,
                            endY = fadeH
                        )
                        val bottomStartY = (size.height - fadeH).coerceAtLeast(0f)
                        val bottomFadeBrush = Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            1.0f to baseBg,
                            startY = bottomStartY,
                            endY = size.height
                        )
                        onDrawWithContent {
                            drawContent()
                            drawRect(brush = topFadeBrush, size = Size(size.width, fadeH))
                            drawRect(brush = bottomFadeBrush, topLeft = Offset(0f, bottomStartY), size = Size(size.width, fadeH))
                        }
                    }
                } else if (Build.VERSION.SDK_INT > 30) {
                    Modifier
                        .graphicsLayer {
                            compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                        }
                        .drawWithCache {
                            val fadeH = (size.height * 0.12f).coerceIn(28.dp.toPx(), 72.dp.toPx())
                            val topFadeBrush = Brush.verticalGradient(
                                0.0f to Color.Transparent,
                                1.0f to Color.Black,
                                startY = 0f,
                                endY = fadeH
                            )
                            val bottomStartY = (size.height - fadeH).coerceAtLeast(0f)
                            val bottomFadeBrush = Brush.verticalGradient(
                                0.0f to Color.Black,
                                1.0f to Color.Transparent,
                                startY = bottomStartY,
                                endY = size.height
                            )
                            onDrawWithContent {
                                drawContent()
                                drawRect(
                                    brush = topFadeBrush,
                                    size = Size(size.width, fadeH),
                                    blendMode = androidx.compose.ui.graphics.BlendMode.DstIn
                                )
                                drawRect(
                                    brush = bottomFadeBrush,
                                    topLeft = Offset(0f, bottomStartY),
                                    size = Size(size.width, fadeH),
                                    blendMode = androidx.compose.ui.graphics.BlendMode.DstIn
                                )
                            }
                        }
                } else {
                    Modifier
                }
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .then(if (isLargeScreen) Modifier.widthIn(max = 560.dp) else Modifier)
                        .fillMaxSize()
                        .then(lyricEdgeFadeMod)
                        .pointerInput(onReturnToCover) {
                            detectTapGestures(onTap = { onReturnToCover() })
                        }
                        .padding(start = startPad, end = endPad),
                    contentPadding = PaddingValues(vertical = 170.dp),
                    horizontalAlignment = horizontalAlignment
                ) {
                    itemsIndexed(
                        items = timeline.items,
                        key = { _, item -> item.stableKey },
                        contentType = { _, item ->
                            when (item) {
                                is LyricTimelineItem.Vocal -> "lyric_line"
                                is LyricTimelineItem.Interlude -> "lyric_interlude"
                            }
                        }
                    ) { index, item ->
                        val isCurrent = index == activeTimelineIndex
                        val isScrubTarget = isUserScrubbing && index == scrubTimelineIndex
                        val effectiveAnchorIdx = activeTimelineIndex.coerceAtLeast(0)
                        val distance = abs(index - effectiveAnchorIdx)

                        // 零 Text Relayout & 零重组 120Hz 弹性缩放/景深模糊/距离淡隐：
                        // 将三路连续动画状态完全延迟至单一 graphicsLayer 绘制期读取，并以量化缓存 RenderEffect 替代每帧新建 Modifier.blur()
                        val lineScaleState = animateFloatAsState(
                            targetValue = when {
                                isCurrent -> 1.05f
                                isScrubTarget -> 1.0f
                                else -> (0.93f - (distance - 1).coerceAtLeast(0) * 0.02f).coerceAtLeast(0.86f)
                            },
                            animationSpec = ConceptMotion.spatialPageSpring(
                                visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
                            ),
                            visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD,
                            label = "lyricLineScale"
                        )

                        val targetDepthBlurVal = if (supportsHardwareBlur && lyricBlurEnabled && !isUserScrubbing && !isCurrent) {
                            when (distance) {
                                1 -> 0.72f * lyricBlurIntensity
                                2 -> 1.35f * lyricBlurIntensity
                                3 -> 2.10f * lyricBlurIntensity
                                else -> 2.85f * lyricBlurIntensity
                            }.coerceIn(0f, 5.0f)
                        } else 0f
                        val depthBlurState = if (supportsHardwareBlur) {
                            animateFloatAsState(
                                targetValue = targetDepthBlurVal,
                                animationSpec = tween(
                                    durationMillis = 420,
                                    easing = ConceptMotion.LyricSmoothScrollEasing
                                ),
                                label = "lyricLineDepthBlur"
                            )
                        } else null

                        val targetDistanceAlpha = when {
                            isCurrent -> 1.0f
                            isScrubTarget -> 0.92f
                            distance == 1 -> if (supportsHardwareBlur) 0.58f else 0.52f
                            distance == 2 -> if (supportsHardwareBlur) 0.38f else 0.32f
                            distance == 3 -> if (supportsHardwareBlur) 0.24f else 0.19f
                            else -> if (supportsHardwareBlur) 0.14f else 0.11f
                        }
                        val distanceAlphaState = animateFloatAsState(
                            targetValue = targetDistanceAlpha,
                            animationSpec = tween(
                                durationMillis = 420,
                                easing = ConceptMotion.LyricSmoothScrollEasing
                            ),
                            label = "lyricLineDistanceAlpha"
                        )

                        val transformOriginX = when (lyricAlignment) {
                            LyricAlignment.LEFT -> 0f
                            LyricAlignment.CENTER -> 0.5f
                            LyricAlignment.RIGHT -> 1f
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .graphicsLayer {
                                    val s = lineScaleState.value
                                    scaleX = s
                                    scaleY = s
                                    alpha = if (isCurrent) 1f else distanceAlphaState.value
                                    if (!supportsHardwareBlur) {
                                        compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
                                    }
                                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(transformOriginX, 0.5f)
                                    if (supportsHardwareBlur && depthBlurState != null) {
                                        applyQuantizedSymmetricalBlur(depthBlurState.value)
                                    }
                                }
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    if (isScrubTarget) activePrimaryColor.copy(alpha = 0.10f) else Color.Transparent
                                )
                                .softClickable(
                                    pressScale = 0.98f,
                                    onClick = {
                                        isUserScrubbing = false
                                        seekToTimelineItem(item)
                                    }
                                )
                                .padding(
                                    vertical = if (item is LyricTimelineItem.Interlude) {
                                        (lyricLineSpacing * 0.65f).coerceAtLeast(6f).dp
                                    } else {
                                        lyricLineSpacing.dp
                                    },
                                    horizontal = 8.dp
                                )
                        ) {
                            when (item) {
                                is LyricTimelineItem.Interlude -> {
                                    LyricTimelineInterludeRow(
                                        interlude = item,
                                        isCurrent = isCurrent,
                                        isPlaying = isPlaying,
                                        isRenderActive = isRenderActive,
                                        lyricPositionProvider = lyricPositionProvider,
                                        lyricFontSize = effectiveLyricPageFontSize,
                                        distanceAlpha = if (isCurrent) 1f else 0.85f,
                                        activePrimaryColor = activePrimaryColor,
                                        activeSecondaryColor = activeSecondaryColor,
                                        horizontalAlignment = horizontalAlignment
                                    )
                                }
                                is LyricTimelineItem.Vocal -> {
                                    val line = item.line
                                    Column(
                                        horizontalAlignment = horizontalAlignment,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        val phoneticText = line.phonetic
                                        if (showPhonetic && showPhoneticButton && !phoneticText.isNullOrBlank()) {
                                            val phoneticFontSize = (effectiveLyricPageFontSize * lyricTranslationScale * 0.86f).coerceAtLeast(11.5f)
                                            Text(
                                                text = phoneticText,
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    color = if (isCurrent) activePrimaryColor.copy(alpha = 0.90f) else Color.White.copy(alpha = 0.72f),
                                                    fontSize = phoneticFontSize.sp,
                                                    lineHeight = (phoneticFontSize * 1.38f).sp,
                                                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                                    textAlign = textAlign,
                                                    letterSpacing = 0.4.sp,
                                                    textMotion = androidx.compose.ui.text.style.TextMotion.Animated
                                                ),
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            Spacer(modifier = Modifier.height(4.dp))
                                        }

                                        if (isCurrent && line.hasWordTiming && lyricWordByWord) {
                                            DedicatedActiveKaraokeWords(
                                                words = line.words,
                                                initialPositionMs = currentPositionMs,
                                                isPlaying = isPlaying,
                                                isRenderActive = isRenderActive,
                                                lyricPositionProvider = lyricPositionProvider,
                                                lyricFontSize = effectiveLyricPageFontSize,
                                                flowArrangement = flowArrangement,
                                                activePrimaryColor = activePrimaryColor,
                                                activeSecondaryColor = activeSecondaryColor
                                            )
                                        } else {
                                            val textColor = if (isCurrent) activePrimaryColor else Color.White
                                            val textWeight = if (isCurrent || isScrubTarget) FontWeight.ExtraBold else FontWeight.SemiBold
                                            val lineSize = effectiveLyricPageFontSize.sp

                                            // Android 11 及以下不支持硬件 RenderEffect，禁止退回 CPU BlurMaskFilter Shadow 软模糊（每行 15~40ms 卡顿），
                                            // 改由零开销 GPU 景深透明度 + 弹性缩放表达聚焦层次。
                                            Text(
                                                text = line.text,
                                                style = MaterialTheme.typography.bodyLarge.copy(
                                                    fontWeight = textWeight,
                                                    color = textColor,
                                                    fontSize = lineSize,
                                                    lineHeight = (effectiveLyricPageFontSize + 9f).sp,
                                                    textAlign = textAlign,
                                                    textMotion = androidx.compose.ui.text.style.TextMotion.Animated
                                                ),
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }

                                        val trans = line.translation
                                        if (showTranslation && showTranslationButton && !trans.isNullOrBlank()) {
                                            val transFontSize = (effectiveLyricPageFontSize * lyricTranslationScale).coerceAtLeast(13f)
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Text(
                                                text = trans,
                                                style = MaterialTheme.typography.bodyMedium.copy(
                                                    color = when {
                                                        isCurrent -> activePrimaryColor.copy(alpha = 0.90f)
                                                        isScrubTarget -> Color.White.copy(alpha = 0.85f)
                                                        else -> Color.White.copy(alpha = 0.82f)
                                                    },
                                                    fontSize = transFontSize.sp,
                                                    lineHeight = (transFontSize * 1.42f).sp,
                                                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                                    textAlign = textAlign,
                                                    textMotion = androidx.compose.ui.text.style.TextMotion.Animated
                                                ),
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 手动滑动歌词时的「双翼渐隐中空导引线 (Split-Wing Hollow Timeline)」
                androidx.compose.animation.AnimatedVisibility(
                    visible = isUserScrubbing && scrubTimelineIndex in timeline.items.indices,
                    enter = fadeIn(tween(160)),
                    exit = fadeOut(tween(160)),
                    modifier = Modifier
                        .align(Alignment.Center)
                        .then(if (isLargeScreen) Modifier.widthIn(max = 580.dp) else Modifier)
                        .fillMaxWidth()
                ) {
                    val targetTimelineItem = timeline.items.getOrNull(scrubTimelineIndex)
                    val targetTimeMs = targetTimelineItem?.startTimeMs ?: 0L
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(
                                shape = RoundedCornerShape(9.dp),
                                color = Color(0xD90E1624),
                                contentColor = Color.White
                            ) {
                                Text(
                                    text = formatDuration(targetTimeMs),
                                    color = activePrimaryColor,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp)
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .width(26.dp)
                                    .height(1.5.dp)
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(
                                                activePrimaryColor.copy(alpha = 0.68f),
                                                Color.Transparent
                                            )
                                        )
                                    )
                            )
                        }

                        Spacer(modifier = Modifier.weight(1f))

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .width(26.dp)
                                    .height(1.5.dp)
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(
                                                Color.Transparent,
                                                activePrimaryColor.copy(alpha = 0.68f)
                                            )
                                        )
                                    )
                            )
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .heightIn(min = 42.dp)
                                    .softClickable(pressScale = 0.90f) {
                                        isUserScrubbing = false
                                        if (targetTimelineItem != null) {
                                            seekToTimelineItem(targetTimelineItem)
                                        }
                                    }
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(11.dp),
                                    color = activePrimaryColor.copy(alpha = 0.28f)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.PlayArrow,
                                            contentDescription = "跳转播放",
                                            tint = Color.White,
                                            modifier = Modifier.size(13.dp)
                                        )
                                        Spacer(modifier = Modifier.width(2.dp))
                                        Text(
                                            text = "播放",
                                            color = Color.White,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.ExtraBold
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

            // 手机端：保持屏幕右侧偏下黄金拇指区竖向按钮组；平板端：统一整合进下方居中紧凑控播栏，避免按钮散落与遮挡右侧空白点击返回区
            val isLargeScreenDock = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current.isLargeScreenDevice
            if (!isLargeScreenDock) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(bottom = 18.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    LyricRightDockGlassButton(
                        active = isFavorite,
                        activeColor = Color(0xFFFF4D6D),
                        onClick = onToggleFavorite
                    ) {
                        PlumpHeartCanvasIcon(
                            isFavorite = isFavorite,
                            color = if (isFavorite) Color(0xFFFF4D6D) else Color.White.copy(alpha = 0.88f),
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = showTranslationButton,
                        enter = scaleIn() + fadeIn(),
                        exit = scaleOut() + fadeOut()
                    ) {
                        LyricRightDockGlassButton(
                            active = showTranslation,
                            activeColor = activePrimaryColor,
                            onClick = onToggleTranslation
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = "译",
                                    color = if (showTranslation) Color.White else Color.White.copy(alpha = 0.76f),
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                if (showTranslation) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .offset(y = 8.dp)
                                            .size(width = 10.dp, height = 2.5.dp)
                                            .clip(CircleShape)
                                            .background(activePrimaryColor)
                                    )
                                }
                            }
                        }
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = showPhoneticButton,
                        enter = scaleIn() + fadeIn(),
                        exit = scaleOut() + fadeOut()
                    ) {
                        LyricRightDockGlassButton(
                            active = showPhonetic,
                            activeColor = activePrimaryColor,
                            onClick = onTogglePhonetic
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = "音",
                                    color = if (showPhonetic) Color.White else Color.White.copy(alpha = 0.76f),
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                if (showPhonetic) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .offset(y = 8.dp)
                                            .size(width = 10.dp, height = 2.5.dp)
                                            .clip(CircleShape)
                                            .background(activePrimaryColor)
                                    )
                                }
                            }
                        }
                    }

                    LyricRightDockGlassButton(
                        active = false,
                        activeColor = activePrimaryColor,
                        onClick = onOpenLyricSettings
                    ) {
                        Canvas(modifier = Modifier.size(19.dp)) {
                            val w = size.width
                            val h = size.height
                            val stroke = 2.2.dp.toPx()
                            val c = Color.White.copy(alpha = 0.90f)
                            drawLine(c, Offset(w * 0.14f, h * 0.32f), Offset(w * 0.86f, h * 0.32f), stroke, StrokeCap.Round)
                            drawCircle(activePrimaryColor, radius = 3.0.dp.toPx(), center = Offset(w * 0.65f, h * 0.32f))

                            drawLine(c, Offset(w * 0.14f, h * 0.68f), Offset(w * 0.86f, h * 0.68f), stroke, StrokeCap.Round)
                            drawCircle(c, radius = 3.0.dp.toPx(), center = Offset(w * 0.35f, h * 0.68f))
                        }
                    }
                }
            }
        }

        // 歌词页专属底部极简控播栏：平板端将播放键、进度条与右侧工具按钮紧凑居中编组，彻底告别分散感
        val isLargeScreenBottom = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current.isLargeScreenDevice
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier
                    .then(if (isLargeScreenBottom) Modifier.widthIn(max = 580.dp) else Modifier)
                    .fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    LyricPageMinimalBottomBar(
                        currentPositionMs = rawPositionMs,
                        positionProvider = rawPositionProvider,
                        durationMs = durationMs,
                        isPlaying = isPlaying,
                        isRenderActive = isRenderActive,
                        accentColor = activePrimaryColor,
                        onTogglePlay = onTogglePlay,
                        onSeekTo = onSeekTo
                    )
                }

                if (isLargeScreenBottom) {
                    Spacer(modifier = Modifier.width(16.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (showTranslationButton) {
                            LyricRightDockGlassButton(
                                active = showTranslation,
                                activeColor = activePrimaryColor,
                                buttonSize = 46.dp,
                                onClick = onToggleTranslation
                            ) {
                                Text(
                                    text = "译",
                                    color = if (showTranslation) Color.White else Color.White.copy(alpha = 0.78f),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }

                        if (showPhoneticButton) {
                            LyricRightDockGlassButton(
                                active = showPhonetic,
                                activeColor = activePrimaryColor,
                                buttonSize = 46.dp,
                                onClick = onTogglePhonetic
                            ) {
                                Text(
                                    text = "音",
                                    color = if (showPhonetic) Color.White else Color.White.copy(alpha = 0.78f),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }

                        LyricRightDockGlassButton(
                            active = isFavorite,
                            activeColor = Color(0xFFFF4D6D),
                            buttonSize = 46.dp,
                            onClick = onToggleFavorite
                        ) {
                            PlumpHeartCanvasIcon(
                                isFavorite = isFavorite,
                                color = if (isFavorite) Color(0xFFFF4D6D) else Color.White.copy(alpha = 0.88f),
                                modifier = Modifier.size(23.dp)
                            )
                        }

                        LyricRightDockGlassButton(
                            active = false,
                            activeColor = activePrimaryColor,
                            buttonSize = 46.dp,
                            onClick = onOpenLyricSettings
                        ) {
                            Canvas(modifier = Modifier.size(22.dp)) {
                                val w = size.width
                                val h = size.height
                                val stroke = 2.4.dp.toPx()
                                val c = Color.White.copy(alpha = 0.90f)
                                drawLine(c, Offset(w * 0.14f, h * 0.32f), Offset(w * 0.86f, h * 0.32f), stroke, StrokeCap.Round)
                                drawCircle(activePrimaryColor, radius = 3.3.dp.toPx(), center = Offset(w * 0.65f, h * 0.32f))

                                drawLine(c, Offset(w * 0.14f, h * 0.68f), Offset(w * 0.86f, h * 0.68f), stroke, StrokeCap.Round)
                                drawCircle(c, radius = 3.3.dp.toPx(), center = Offset(w * 0.35f, h * 0.68f))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 计算当前时间点在逐字列表中的离散激活槽位编码：
 * - `>= 0`：当前正在扫光的唯一字块索引；
 * - `< 0`：当前处于字间停顿/行首/行尾（无任何字块在扫光），`-encoded - 2` 表示已唱完的最大索引。
 * 离散化后每秒仅变化 ~3 次（换字瞬间），其余帧 0 次重组、0 次文字排版、0 次 Shader 分配！
 */
internal fun resolveActiveKaraokeWordSlot(
    words: List<com.concept.music.data.model.LyricWord>,
    posMs: Long
): Int {
    for (i in words.indices) {
        val w = words[i]
        val end = if (w.durationMs > 0L) w.startTimeMs + w.durationMs else w.startTimeMs
        if (posMs >= w.startTimeMs && posMs < end) {
            return i
        }
    }
    val lastStarted = words.indexOfLast { posMs >= it.startTimeMs }
    return -(lastStarted + 2)
}

internal fun resolveKaraokeWordState(wordIndex: Int, activeSlot: Int): Int {
    return if (activeSlot >= 0) {
        when {
            wordIndex < activeSlot -> 1
            wordIndex == activeSlot -> 0
            else -> -1
        }
    } else {
        val lastCompleted = -activeSlot - 2
        if (wordIndex <= lastCompleted) 1 else -1
    }
}

/**
 * 零重组 Draw-Phase 逐字流光单元（TextMeasurer 预排版 + 硬件 clipRect 亚像素扫光）：
 * - 整句生命周期内每个字块仅执行 1 次文字排版（彻底消除每帧 60 次 `buildAnnotatedString` + `StaticLayout` + `Brush.horizontalGradient` JNI 分配）；
 * - 非当前字块（14/15 字）不读取高频 `positionState`，不挂载 `graphicsLayer`，0 重组 0 重绘；
 * - 仅当前正在演唱的 1 个字块在绘制期读取 `positionState.longValue` 完成丝滑扫光、长音提亮与轻浮缩放。
 */
@Composable
internal fun DrawPhaseKaraokeWordCell(
    text: String,
    wordStartMs: Long,
    wordDurationMs: Long,
    wordState: Int,
    positionState: LongState,
    textMeasurer: TextMeasurer,
    baseStyle: androidx.compose.ui.text.TextStyle,
    activePrimaryColor: Color,
    activeSecondaryColor: Color,
    dimColor: Color,
    liftPx: Float = 3.2f,
    scaleBoost: Float = 0.036f,
    maxWidthPx: Int = 0,
    modifier: Modifier = Modifier
) {
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val density = LocalDensity.current
    val resolvedMaxWidthPx = remember(maxWidthPx, configuration.screenWidthDp, density) {
        if (maxWidthPx > 0) {
            maxWidthPx.coerceAtLeast(1)
        } else {
            with(density) { (configuration.screenWidthDp.dp - 48.dp).coerceAtLeast(120.dp).toPx().roundToInt() }
                .coerceAtLeast(1)
        }
    }
    val layoutResult = remember(text, baseStyle, resolvedMaxWidthPx) {
        textMeasurer.measure(
            text = text,
            style = baseStyle,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            softWrap = true,
            maxLines = 3,
            constraints = androidx.compose.ui.unit.Constraints(maxWidth = resolvedMaxWidthPx)
        )
    }
    val widthDp = with(density) { layoutResult.size.width.toDp() }
    val heightDp = with(density) { layoutResult.size.height.toDp() }

    if (wordState != 0) {
        val staticColor = if (wordState > 0) activePrimaryColor else dimColor
        Spacer(
            modifier = modifier
                .size(width = widthDp, height = heightDp)
                .drawBehind {
                    drawText(
                        textLayoutResult = layoutResult,
                        color = staticColor
                    )
                }
        )
        return
    }

    val isLongNote = wordDurationMs >= 700L
    Spacer(
        modifier = modifier
            .size(width = widthDp, height = heightDp)
            .graphicsLayer {
                val progress = if (wordDurationMs > 0L) {
                    ((positionState.longValue - wordStartMs).toFloat() / wordDurationMs.toFloat()).coerceIn(0f, 1f)
                } else {
                    1f
                }
                val wave = kotlin.math.sin(progress * kotlin.math.PI.toFloat())
                val shimmer = if (isLongNote) {
                    0.85f + 0.15f * kotlin.math.sin(progress * kotlin.math.PI.toFloat() * 3f)
                } else {
                    1f
                }
                translationY = -liftPx * wave * shimmer
                val s = 1f + scaleBoost * wave * shimmer
                scaleX = s
                scaleY = s
            }
            .drawBehind {
                val progress = if (wordDurationMs > 0L) {
                    ((positionState.longValue - wordStartMs).toFloat() / wordDurationMs.toFloat()).coerceIn(0f, 1f)
                } else {
                    1f
                }
                drawText(
                    textLayoutResult = layoutResult,
                    color = dimColor
                )
                val clipRight = size.width * progress
                if (clipRight > 0.5f) {
                    val leadColor = if (isLongNote) {
                        val wave = kotlin.math.sin(progress * kotlin.math.PI.toFloat())
                        val shimmer = 0.85f + 0.15f * kotlin.math.sin(progress * kotlin.math.PI.toFloat() * 3f)
                        androidx.compose.ui.graphics.lerp(
                            activePrimaryColor,
                            Color.White,
                            (0.28f * wave * shimmer).coerceIn(0f, 0.35f)
                        )
                    } else {
                        activePrimaryColor
                    }
                    clipRect(left = 0f, top = 0f, right = clipRight, bottom = size.height) {
                        drawText(
                            textLayoutResult = layoutResult,
                            color = leadColor
                        )
                    }
                    if (progress in 0.02f..0.98f) {
                        val edgeW = (size.width * 0.18f).coerceIn(3f, 14f)
                        val edgeLeft = (clipRight - edgeW).coerceAtLeast(0f)
                        if (clipRight - edgeLeft > 1f) {
                            clipRect(left = edgeLeft, top = 0f, right = clipRight, bottom = size.height) {
                                drawText(
                                    textLayoutResult = layoutResult,
                                    color = activeSecondaryColor
                                )
                            }
                        }
                    }
                }
            }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DedicatedActiveKaraokeWords(
    words: List<com.concept.music.data.model.LyricWord>,
    initialPositionMs: Long,
    isPlaying: Boolean,
    isRenderActive: Boolean = true,
    lyricPositionProvider: () -> Long,
    lyricFontSize: Float,
    flowArrangement: Arrangement.Horizontal,
    activePrimaryColor: Color,
    activeSecondaryColor: Color
) {
    val isScreenVisible = com.concept.music.ui.theme.rememberIsScreenActiveAndVisible()
    val sampledPosMsState = remember(words) { mutableLongStateOf(lyricPositionProvider()) }
    LaunchedEffect(initialPositionMs, words) {
        sampledPosMsState.longValue = lyricPositionProvider()
    }
    LaunchedEffect(isPlaying, isScreenVisible, isRenderActive, lyricPositionProvider, words) {
        if (isPlaying && isScreenVisible && isRenderActive) {
            while (isActive) {
                withFrameMillis {
                    sampledPosMsState.longValue = lyricPositionProvider()
                }
            }
        } else {
            sampledPosMsState.longValue = lyricPositionProvider()
        }
    }
    val activeSlot by remember(words) {
        derivedStateOf { resolveActiveKaraokeWordSlot(words, sampledPosMsState.longValue) }
    }
    val dimColor = remember { Color.White.copy(alpha = 0.40f) }
    val headlineSmall = MaterialTheme.typography.headlineSmall
    val baseStyle = remember(headlineSmall, lyricFontSize) {
        headlineSmall.copy(
            fontWeight = FontWeight.ExtraBold,
            fontSize = lyricFontSize.sp,
            lineHeight = (lyricFontSize + 9f).sp,
            textMotion = androidx.compose.ui.text.style.TextMotion.Animated
        )
    }
    val textMeasurer = rememberTextMeasurer(cacheSize = 64)

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val containerMaxWidthPx = if (constraints.hasBoundedWidth) constraints.maxWidth.coerceAtLeast(1) else 0
        FlowRow(
            horizontalArrangement = flowArrangement,
            verticalArrangement = Arrangement.Center,
            modifier = Modifier.fillMaxWidth()
        ) {
            words.forEachIndexed { index, word ->
                DrawPhaseKaraokeWordCell(
                    text = word.text,
                    wordStartMs = word.startTimeMs,
                    wordDurationMs = word.durationMs,
                    wordState = resolveKaraokeWordState(index, activeSlot),
                    positionState = sampledPosMsState,
                    textMeasurer = textMeasurer,
                    baseStyle = baseStyle,
                    activePrimaryColor = activePrimaryColor,
                    activeSecondaryColor = activeSecondaryColor,
                    dimColor = dimColor,
                    liftPx = 3.4f,
                    scaleBoost = 0.038f,
                    maxWidthPx = containerMaxWidthPx
                )
            }
        }
    }
}
