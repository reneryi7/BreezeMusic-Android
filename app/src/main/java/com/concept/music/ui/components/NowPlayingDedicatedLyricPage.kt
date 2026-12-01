package com.concept.music.ui.components

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.view.OrientationEventListener
import android.graphics.drawable.BitmapDrawable
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatAlignLeft
import androidx.compose.material.icons.automirrored.rounded.FormatAlignRight
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.LyricTimelineItem
import com.concept.music.data.model.Song
import com.concept.music.data.model.SongDetailInfo
import com.concept.music.service.AudioEffectManager
import com.concept.music.service.SystemLyricBridge
import androidx.compose.ui.graphics.drawscope.DrawScope
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.SystemBarAppearanceEffect
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.isConceptDarkTheme
import com.concept.music.ui.theme.rememberIsLifecycleStarted
import com.concept.music.ui.theme.readableOnDarkSurface
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.CoverStyle
import com.concept.music.ui.viewmodel.LyricAlignment
import com.concept.music.ui.viewmodel.LyricHighlightTheme
import com.concept.music.ui.viewmodel.PlayMode
import com.concept.music.ui.viewmodel.PlayerBackgroundStyle
import com.concept.music.ui.viewmodel.SavedPlayQueue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.lerp
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import kotlin.math.min
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.pow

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

                LaunchedEffect(activeTimelineIndex, isUserScrubbing, timeline.items.size) {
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

                val scrubTimelineIndex by remember(timeline.items) {
                    derivedStateOf {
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
                // 同时在列表内部点击非歌词文字空白处也支持返回封面页
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .then(if (isLargeScreen) Modifier.widthIn(max = 560.dp) else Modifier)
                        .fillMaxSize()
                        .graphicsLayer {
                            compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen
                        }
                        .drawWithContent {
                            drawContent()
                            val fadeH = (size.height * 0.12f).coerceIn(28.dp.toPx(), 72.dp.toPx())
                            drawRect(
                                brush = Brush.verticalGradient(
                                    0.0f to Color.Transparent,
                                    1.0f to Color.Black,
                                    startY = 0f,
                                    endY = fadeH
                                ),
                                size = Size(size.width, fadeH),
                                blendMode = androidx.compose.ui.graphics.BlendMode.DstIn
                            )
                            drawRect(
                                brush = Brush.verticalGradient(
                                    0.0f to Color.Black,
                                    1.0f to Color.Transparent,
                                    startY = (size.height - fadeH).coerceAtLeast(0f),
                                    endY = size.height
                                ),
                                topLeft = Offset(0f, (size.height - fadeH).coerceAtLeast(0f)),
                                size = Size(size.width, fadeH),
                                blendMode = androidx.compose.ui.graphics.BlendMode.DstIn
                            )
                        }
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

                        // 零 Text Relayout 弹性缩放：统一基础排版字号，通过 GPU graphicsLayer 连续驱动缩放 (0.86f <-> 1.05f)
                        val lineScale by animateFloatAsState(
                            targetValue = when {
                                isCurrent -> 1.05f
                                isScrubTarget -> 1.0f
                                else -> (0.93f - (distance - 1).coerceAtLeast(0) * 0.02f).coerceAtLeast(0.86f)
                            },
                            animationSpec = ConceptMotion.spatialPageSpring(),
                            label = "lyricLineScale"
                        )

                        val targetDepthBlurVal = if (lyricBlurEnabled && !isUserScrubbing && !isCurrent) {
                            when (distance) {
                                1 -> 0.72f * lyricBlurIntensity
                                2 -> 1.35f * lyricBlurIntensity
                                3 -> 2.10f * lyricBlurIntensity
                                else -> 2.85f * lyricBlurIntensity
                            }.coerceIn(0f, 5.0f)
                        } else 0f
                        val depthBlurVal by animateFloatAsState(
                            targetValue = targetDepthBlurVal,
                            animationSpec = tween(
                                durationMillis = 420,
                                easing = ConceptMotion.LyricSmoothScrollEasing
                            ),
                            label = "lyricLineDepthBlur"
                        )

                        val targetDistanceAlpha = when {
                            isCurrent -> 1.0f
                            isScrubTarget -> 0.92f
                            distance == 1 -> 0.58f
                            distance == 2 -> 0.38f
                            distance == 3 -> 0.24f
                            else -> 0.14f
                        }
                        val distanceAlpha by animateFloatAsState(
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
                                    scaleX = lineScale
                                    scaleY = lineScale
                                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(transformOriginX, 0.5f)
                                }
                                .then(
                                    if (supportsHardwareBlur && depthBlurVal >= 0.05f) {
                                        Modifier.blur(depthBlurVal.dp)
                                    } else Modifier
                                )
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
                                        distanceAlpha = distanceAlpha,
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
                                                    color = if (isCurrent) activePrimaryColor.copy(alpha = 0.90f) else Color.White.copy(alpha = (distanceAlpha * 0.68f).coerceIn(0.12f, 0.55f)),
                                                    fontSize = phoneticFontSize.sp,
                                                    lineHeight = (phoneticFontSize * 1.38f).sp,
                                                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                                    textAlign = textAlign,
                                                    letterSpacing = 0.4.sp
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
                                            val textColor = if (isCurrent) activePrimaryColor else Color.White.copy(alpha = distanceAlpha)
                                            val textWeight = if (isCurrent || isScrubTarget) FontWeight.ExtraBold else FontWeight.SemiBold
                                            val lineSize = effectiveLyricPageFontSize.sp

                                            val fallbackBlurShadow = if (!supportsHardwareBlur && depthBlurVal >= 0.15f) {
                                                Shadow(
                                                    color = Color.White.copy(alpha = (distanceAlpha * 0.85f).coerceIn(0f, 1f)),
                                                    offset = Offset.Zero,
                                                    blurRadius = (depthBlurVal * 3.0f).coerceAtLeast(1f)
                                                )
                                            } else null

                                            Text(
                                                text = line.text,
                                                style = MaterialTheme.typography.bodyLarge.copy(
                                                    fontWeight = textWeight,
                                                    color = if (fallbackBlurShadow != null) Color.Transparent else textColor,
                                                    fontSize = lineSize,
                                                    lineHeight = (effectiveLyricPageFontSize + 9f).sp,
                                                    textAlign = textAlign,
                                                    shadow = fallbackBlurShadow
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
                                                        isScrubTarget -> Color.White.copy(alpha = 0.78f)
                                                        else -> Color.White.copy(alpha = (distanceAlpha * 0.82f).coerceIn(0.14f, 0.62f))
                                                    },
                                                    fontSize = transFontSize.sp,
                                                    lineHeight = (transFontSize * 1.42f).sp,
                                                    fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                                    textAlign = textAlign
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
    var sampledPosMs by remember { mutableLongStateOf(lyricPositionProvider()) }
    LaunchedEffect(initialPositionMs) {
        sampledPosMs = lyricPositionProvider()
    }
    LaunchedEffect(isPlaying, isScreenVisible, isRenderActive, lyricPositionProvider) {
        if (isPlaying && isScreenVisible && isRenderActive) {
            while (isActive) {
                withFrameMillis {
                    sampledPosMs = lyricPositionProvider()
                }
            }
        } else {
            sampledPosMs = lyricPositionProvider()
        }
    }
    val livePosMs = sampledPosMs
    val dimColor = Color.White.copy(alpha = 0.40f)

    FlowRow(
        horizontalArrangement = flowArrangement,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.fillMaxWidth()
    ) {
        words.forEach { word ->
            val wordProgress = when {
                word.durationMs > 0L -> ((livePosMs - word.startTimeMs).toFloat() / word.durationMs.toFloat()).coerceIn(0f, 1f)
                livePosMs >= word.startTimeMs -> 1f
                else -> 0f
            }
            val isSinging = wordProgress in 0.01f..0.99f

            val annotatedWord = buildAnnotatedString {
                if (wordProgress <= 0f) {
                    withStyle(SpanStyle(color = dimColor)) {
                        append(word.text)
                    }
                } else if (wordProgress >= 1f) {
                    withStyle(SpanStyle(color = activePrimaryColor)) {
                        append(word.text)
                    }
                } else {
                    val leftStop = (wordProgress - 0.14f).coerceAtLeast(0f)
                    val rightStop = (wordProgress + 0.14f).coerceAtMost(1f)
                    withStyle(
                        SpanStyle(
                            brush = Brush.horizontalGradient(
                                0.0f to activePrimaryColor,
                                leftStop to activeSecondaryColor,
                                rightStop to dimColor,
                                1.0f to dimColor
                            )
                        )
                    ) {
                        append(word.text)
                    }
                }
            }

            val wave = if (isSinging) sin(wordProgress * PI.toFloat()) else 0f
            val isLongNote = word.durationMs >= 700L && isSinging
            val shimmer = if (isLongNote) 0.85f + 0.15f * sin(wordProgress * PI.toFloat() * 3f) else 1f

            Text(
                text = annotatedWord,
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = lyricFontSize.sp,
                    lineHeight = (lyricFontSize + 9f).sp,
                    shadow = if (isLongNote) {
                        Shadow(
                            color = activePrimaryColor.copy(alpha = (0.82f * wave * shimmer).coerceIn(0f, 1f)),
                            offset = Offset.Zero,
                            blurRadius = (20f * wave * shimmer + 6f).coerceAtLeast(1f)
                        )
                    } else null
                ),
                modifier = Modifier.graphicsLayer {
                    translationY = -3.4f * wave * shimmer
                    val s = 1f + 0.038f * wave * shimmer
                    scaleX = s
                    scaleY = s
                }
            )
        }
    }
}

/**
 * 基于酷狗 KRC 精确时间戳的「无框三点流光呼吸指示器 (LyricInterludeBreathingIndicator)」：
 * - 利用 `LyricData.getInterludeProgressAt` 精准探测前奏（≥3s）及行间器乐间奏（≥4s）；
 * - 不使用任何胶囊背景框、不显示剩余秒数，直接悬浮于背景之上，采用与 KRC 逐字歌词完全一致的渲染管线：
 *   按间奏进度 [0 -> 1] 从左至右依次流光染色点亮、叠加柔光霓虹辉光，并伴随正弦波弹性呼吸上浮跳动。
 */
@Composable
internal fun LyricInterludeBreathingIndicator(
    lyricData: LyricData,
    lineIndex: Int,
    initialPositionMs: Long,
    isPlaying: Boolean,
    lyricPositionProvider: () -> Long,
    lyricFontSize: Float = 24f,
    accentPrimary: Color,
    accentSecondary: Color,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    modifier: Modifier = Modifier
) {
    val isLifecycleStarted = rememberIsLifecycleStarted()
    val hasCandidate = remember(lyricData, lineIndex) {
        lyricData.hasInterludeCandidateAt(lineIndex)
    }
    var sampledPosMs by remember(lyricData, lineIndex) { mutableLongStateOf(lyricPositionProvider()) }
    LaunchedEffect(initialPositionMs) {
        sampledPosMs = lyricPositionProvider()
    }
    LaunchedEffect(isPlaying, isLifecycleStarted, hasCandidate, lyricData, lineIndex, lyricPositionProvider) {
        if (isPlaying && isLifecycleStarted && hasCandidate) {
            while (isActive) {
                withFrameMillis {
                    sampledPosMs = lyricPositionProvider()
                }
            }
        } else {
            sampledPosMs = lyricPositionProvider()
        }
    }

    val progress = if (hasCandidate) {
        lyricData.getInterludeProgressAt(sampledPosMs, lineIndex)
    } else -1f
    val visible = progress >= 0f

    androidx.compose.animation.AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(240)) + scaleIn(initialScale = 0.86f, animationSpec = ConceptMotion.expressiveSpring()),
        exit = fadeOut(tween(180)) + scaleOut(targetScale = 0.86f, animationSpec = tween(180)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = modifier.fillMaxWidth(),
            horizontalAlignment = horizontalAlignment
        ) {
            LyricFloatingBreathingDots(
                progress = progress.coerceIn(0f, 1f),
                isPlaying = isPlaying,
                dotFontSizeSp = (lyricFontSize * 0.68f).coerceIn(14f, 22f),
                activePrimaryColor = accentPrimary,
                activeSecondaryColor = accentSecondary
            )
        }
    }
}

/**
 * 兼容封装：底层全面升级为 C1 连续零跳变矢量三点流光组件 [SeamlessInterludeDots]。
 */
@Composable
internal fun LyricFloatingBreathingDots(
    progress: Float,
    isPlaying: Boolean = true,
    dotFontSizeSp: Float = 16f,
    activePrimaryColor: Color,
    activeSecondaryColor: Color,
    isRenderActive: Boolean = true
) {
    val dotDiameterDp = (dotFontSizeSp * 0.56f).coerceIn(7.5f, 13.5f).dp
    val dotSpacingDp = (dotFontSizeSp * 0.50f).coerceIn(7f, 12f).dp
    SeamlessInterludeDots(
        progressProvider = { progress.coerceIn(0f, 1f) },
        isActiveLine = true,
        isPlaying = isPlaying,
        isRenderActive = isRenderActive,
        dotDiameterDp = dotDiameterDp,
        dotSpacingDp = dotSpacingDp,
        activePrimaryColor = activePrimaryColor,
        activeSecondaryColor = activeSecondaryColor
    )
}
