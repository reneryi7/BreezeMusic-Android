package com.concept.music.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode as AndroidBlendMode
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.Shader as AndroidShader
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SpeakerGroup
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.LyricTimelineItem
import com.concept.music.data.model.Song
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.LocalConceptAdaptiveInfo
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.perceptualLuminance
import com.concept.music.ui.theme.readableOnDarkSurface
import com.concept.music.ui.theme.rememberIsPowerSaveMode
import com.concept.music.ui.theme.rememberIsScreenActiveAndVisible
import com.concept.music.ui.theme.rememberOklabAnimatedColorState
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.theme.toTonalPalette
import com.concept.music.ui.theme.wcagContrastRatio
import com.concept.music.ui.viewmodel.LyricHighlightTheme
import com.concept.music.ui.viewmodel.PlayMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin


/**
 * 「沉浸渐变」竖屏封面页前景布局（融合全屏融色沉浸美学 + 微风音乐原创圆润双色手绘图标与动态取色精华）：
 * - 上中部：居中无界全宽羽化封面触控舞台（单击进歌词 / 双击红心 / 长按 1000P 原图 / 左右横滑切歌，绝不做左右滑切歌词）；
 *   舞台下缘柔雾带右下角精致排布微风三枚圆润手绘图标（收藏 / 加入歌单 / 歌词海报），零遮挡专辑主体；
 * - 中下部：全宽沉浸式逐字流光歌词预览区（支持 1/2/≥3 行超长平滑滚动、间奏三点、封面动态双色扫光）；
 * - 进度条上方：微风标志性五键圆润双色手绘功能栏（横屏 / 桌面歌词 / 蝰蛇音效 / 动态取色评论角标 / 圆润三点更多）；
 * - 底部：深浅自适应微风自然光学彗星拖尾进度条（`CometTailProgressBar`）+ 五大动态取色播控按钮（渐变流光呼吸播放键）。
 */
@Composable
internal fun ImmersivePortraitCoverContent(
    song: Song,
    isPlaying: Boolean,
    ink: ImmersiveInkPalette,
    lyricData: LyricData,
    currentLyricIndex: Int,
    currentPositionMs: Long,
    lyricPositionProvider: () -> Long,
    rawPositionProvider: () -> Long,
    durationMs: Long,
    showTranslation: Boolean,
    showTranslationButton: Boolean,
    showPhonetic: Boolean,
    showPhoneticButton: Boolean,
    lyricWordByWord: Boolean,
    lyricHighlightTheme: LyricHighlightTheme,
    isFavorite: Boolean,
    playMode: PlayMode,
    commentCount: Int,
    viperEnabled: Boolean,
    desktopLyricEnabled: Boolean,
    climaxStartMs: Long,
    climaxEndMs: Long,
    highlightClimaxRange: Boolean,
    showDoubleTapHeart: Boolean,
    coverDragXAnim: Animatable<Float, *>,
    onTriggerDoubleTapHeart: () -> Unit,
    onClearDoubleTapHeart: () -> Unit,
    onOpenLyricView: () -> Unit,
    onOpenLyricPoster: () -> Unit,
    onToggleFavorite: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onOpenAudioEffect: () -> Unit,
    onToggleDesktopLyric: () -> Unit,
    onEnterLandscape: () -> Unit,
    onOpenMoreSheet: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onCyclePlayMode: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenComments: () -> Unit,
    onLongPressCover: () -> Unit,
    isRenderActive: Boolean
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val isLargeScreen = LocalConceptAdaptiveInfo.current.isLargeScreenDevice
    val reducedMotion = LocalReducedMotionEnabled.current

    val bottomPrimaryInk by rememberOklabAnimatedColorState(ink.bottomPrimaryInk, durationMs = 480, label = "immBotPrimary")
    val bottomSecondaryInk by rememberOklabAnimatedColorState(ink.bottomSecondaryInk, durationMs = 480, label = "immBotSec")
    val bottomDimLyricInk by rememberOklabAnimatedColorState(ink.bottomDimLyricInk, durationMs = 480, label = "immBotDimLyric")
    val bottomSubLyricInk by rememberOklabAnimatedColorState(ink.bottomSubLyricInk, durationMs = 480, label = "immBotSubLyric")
    val bottomAccentPrimary by rememberOklabAnimatedColorState(ink.bottomAccentPrimary, durationMs = 480, label = "immBotAccent1")
    val bottomAccentSecondary by rememberOklabAnimatedColorState(ink.bottomAccentSecondary, durationMs = 480, label = "immBotAccent2")
    val progressAccentPrimary by rememberOklabAnimatedColorState(ink.progressPrimary, durationMs = 480, label = "immProgressAccent1")
    val progressAccentSecondary by rememberOklabAnimatedColorState(ink.progressSecondary, durationMs = 480, label = "immProgressAccent2")
    val bottomBadgeBg by rememberOklabAnimatedColorState(ink.bottomAccentBadgeBg, durationMs = 480, label = "immBotBadgeBg")
    val bottomBadgeText by rememberOklabAnimatedColorState(ink.bottomAccentBadgeText, durationMs = 480, label = "immBotBadgeText")
    val playBtnPrimary by rememberOklabAnimatedColorState(ink.playButtonPrimary, durationMs = 480, label = "immPlayBtn1")
    val playBtnSecondary by rememberOklabAnimatedColorState(ink.playButtonSecondary, durationMs = 480, label = "immPlayBtn2")
    val playBtnIconTint by rememberOklabAnimatedColorState(ink.playButtonIconTint, durationMs = 480, label = "immPlayBtnTint")
    val trackBgColor by rememberOklabAnimatedColorState(ink.trackBg, durationMs = 480, label = "immTrackBg")
    val targetScrubPillBg = if (ink.useDarkBottomInk) ink.bottomPrimaryInk.copy(alpha = 0.92f) else Color(0xE6141E30)
    val scrubPillBgColor by rememberOklabAnimatedColorState(targetScrubPillBg, durationMs = 480, label = "immScrubPillBg")
    val auraAlphaScale by animateFloatAsState(
        targetValue = if (ink.useDarkBottomInk) 0.72f else 1.0f,
        animationSpec = tween(durationMillis = if (reducedMotion) 100 else 480, easing = FastOutSlowInEasing),
        label = "immPlayAuraAlphaScale"
    )

    val favBurstAnim = remember { Animatable(1f) }
    var prevFavState by remember { mutableStateOf(isFavorite) }
    LaunchedEffect(isFavorite) {
        if (isFavorite != prevFavState) {
            prevFavState = isFavorite
            if (isFavorite) {
                favBurstAnim.snapTo(0.75f)
                favBurstAnim.animateTo(1.18f, ConceptMotion.expressiveSpring())
                favBurstAnim.animateTo(1.0f, ConceptMotion.gentleBounceSpring())
            } else {
                favBurstAnim.animateTo(0.90f, tween(90))
                favBurstAnim.animateTo(1.0f, ConceptMotion.gentleBounceSpring())
            }
        }
    }

    LaunchedEffect(song.id) {
        if (abs(coverDragXAnim.value) > 0.1f) {
            coverDragXAnim.animateTo(
                targetValue = 0f,
                animationSpec = ConceptMotion.gentleBounceSpring(
                    visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                )
            )
        }
    }

    LaunchedEffect(showDoubleTapHeart) {
        if (showDoubleTapHeart) {
            delay(750L)
            onClearDoubleTapHeart()
        }
    }

    val swipeThresholdPx = remember(density) { with(density) { 64.dp.toPx() } }
    val swipeMaxPx = remember(density) { with(density) { 112.dp.toPx() } }
    var scrubPreviewPositionMs by remember { mutableStateOf<Long?>(null) }

    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // 1. 居中无界封面手势舞台（仅做单击进歌词 / 双击红心 / 长按原图 / 左右横滑切歌）
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .pointerInput(song.id, isFavorite) {
                    detectTapGestures(
                        onTap = { onOpenLyricView() },
                        onDoubleTap = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onTriggerDoubleTapHeart()
                        },
                        onLongPress = { onLongPressCover() }
                    )
                }
                .pointerInput(song.id, swipeThresholdPx, swipeMaxPx) {
                    var rawDragDx = 0f
                    var crossed = false
                    detectHorizontalDragGestures(
                        onDragStart = {
                            rawDragDx = 0f
                            crossed = false
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            rawDragDx += dragAmount * 0.72f
                            val dampened = (swipeMaxPx * kotlin.math.tanh((rawDragDx / swipeMaxPx).toDouble())).toFloat()
                            val nowCrossed = abs(dampened) >= swipeThresholdPx
                            if (nowCrossed && !crossed) {
                                crossed = true
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            } else if (!nowCrossed) {
                                crossed = false
                            }
                            scope.launch { coverDragXAnim.snapTo(dampened) }
                        },
                        onDragCancel = {
                            rawDragDx = 0f
                            crossed = false
                            scope.launch {
                                coverDragXAnim.animateTo(
                                    0f,
                                    ConceptMotion.gentleBounceSpring(
                                        visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                                    )
                                )
                            }
                        },
                        onDragEnd = {
                            val finalDx = coverDragXAnim.value
                            rawDragDx = 0f
                            crossed = false
                            if (finalDx < -swipeThresholdPx) onNext()
                            else if (finalDx > swipeThresholdPx) onPrevious()
                            scope.launch {
                                coverDragXAnim.animateTo(
                                    0f,
                                    ConceptMotion.gentleBounceSpring(
                                        visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                                    )
                                )
                            }
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            androidx.compose.animation.AnimatedVisibility(
                visible = showDoubleTapHeart,
                enter = scaleIn(initialScale = 0.5f, animationSpec = spring(dampingRatio = 0.5f)) + fadeIn(tween(100)),
                exit = scaleOut(targetScale = 1.3f, animationSpec = tween(280)) + fadeOut(tween(280))
            ) {
                Icon(
                    imageVector = Icons.Rounded.Favorite,
                    contentDescription = null,
                    tint = Color(0xFFFF4D6D).copy(alpha = 0.92f),
                    modifier = Modifier.size(if (isLargeScreen) 108.dp else 88.dp)
                )
            }

            // 微风特色三枚圆润手绘快捷图标（收藏 / 加入歌单 / 歌词海报）：
            // 横向紧凑锚定在封面下缘羽化柔雾带右下角，仅占单行 44dp 高度，绝不侵入全宽专辑封面主体
            val sideBtnBoxSize = if (isLargeScreen) 48.dp else 44.dp
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(bottom = if (isLargeScreen) 6.dp else 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (isLargeScreen) 6.dp else 2.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(sideBtnBoxSize)
                        .clip(CircleShape)
                        .graphicsLayer {
                            val favScale = favBurstAnim.value
                            scaleX = favScale
                            scaleY = favScale
                        }
                        .softClickable(
                            pressScale = 0.82f,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onToggleFavorite()
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    PlumpHeartCanvasIcon(
                        isFavorite = isFavorite,
                        color = if (isFavorite) Color(0xFFFF4D6D) else bottomPrimaryInk.copy(alpha = 0.88f),
                        modifier = Modifier.size(if (isLargeScreen) 27.dp else 22.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .size(sideBtnBoxSize)
                        .clip(CircleShape)
                        .softClickable(
                            pressScale = 0.84f,
                            onClick = onAddToPlaylist
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    PlumpPlaylistAddCanvasIcon(
                        color = bottomPrimaryInk.copy(alpha = 0.88f),
                        accentColor = bottomAccentPrimary,
                        iconSize = if (isLargeScreen) 28.dp else 24.dp
                    )
                }

                Box(
                    modifier = Modifier
                        .size(sideBtnBoxSize)
                        .clip(CircleShape)
                        .softClickable(
                            pressScale = 0.84f,
                            onClick = onOpenLyricPoster
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    PlumpPosterSparkleCanvasIcon(
                        color = bottomPrimaryInk.copy(alpha = 0.86f),
                        accentColor = bottomAccentPrimary,
                        iconSize = if (isLargeScreen) 26.dp else 22.dp
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(2.dp))

        // 2. 全宽沉浸式歌词预览区（完整继承原版三行视口、超长句平滑滚动、间奏波点与封面动态双色扫光）
        val previewScrubPos = scrubPreviewPositionMs
        val effectivePreviewIndex = remember(previewScrubPos, currentLyricIndex, lyricData) {
            if (previewScrubPos != null && lyricData.lines.isNotEmpty()) {
                lyricData.getLineIndexAt(previewScrubPos).coerceAtLeast(0)
            } else {
                currentLyricIndex
            }
        }
        val effectivePreviewPosMs = previewScrubPos ?: currentPositionMs
        val effectivePreviewPosProvider: () -> Long = remember(previewScrubPos, lyricPositionProvider) {
            if (previewScrubPos != null) {
                { previewScrubPos }
            } else {
                lyricPositionProvider
            }
        }
        ImmersiveLyricPreviewSection(
            lyricData = lyricData,
            currentLyricIndex = effectivePreviewIndex,
            currentPositionMs = effectivePreviewPosMs,
            durationMs = durationMs,
            isPlaying = isPlaying && previewScrubPos == null,
            isRenderActive = isRenderActive,
            positionProvider = effectivePreviewPosProvider,
            showTranslation = showTranslation && showTranslationButton,
            showPhonetic = showPhonetic && showPhoneticButton,
            lyricWordByWord = lyricWordByWord,
            lyricHighlightTheme = lyricHighlightTheme,
            ink = ink,
            animatedPrimaryInk = bottomPrimaryInk,
            animatedDimLyricInk = bottomDimLyricInk,
            animatedSubLyricInk = bottomSubLyricInk,
            animatedAccentPrimary = bottomAccentPrimary,
            animatedAccentSecondary = bottomAccentSecondary,
            onLyricClick = onOpenLyricView
        )

        Spacer(modifier = Modifier.height(10.dp))

        // 3. 微风标志性五键圆润双色功能栏：「横屏播放、桌面歌词、蝰蛇音效、带动态取色角标评论、圆润三点更多」
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            PlayerActionIconButton(onClick = onEnterLandscape) {
                PlumpLandscapeModeCanvasIcon(
                    color = bottomPrimaryInk.copy(alpha = 0.88f),
                    accentColor = bottomAccentPrimary
                )
            }

            PlayerActionIconButton(onClick = onToggleDesktopLyric) {
                Box(contentAlignment = Alignment.Center) {
                    PlumpDesktopLyricCanvasIcon(
                        enabled = desktopLyricEnabled,
                        color = if (desktopLyricEnabled) bottomAccentPrimary else bottomPrimaryInk.copy(alpha = 0.88f),
                        accentColor = bottomAccentSecondary
                    )
                    if (desktopLyricEnabled) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 4.dp, y = (-2).dp)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(bottomAccentSecondary)
                        )
                    }
                }
            }

            PlayerActionIconButton(onClick = onOpenAudioEffect) {
                Box(contentAlignment = Alignment.Center) {
                    PlumpAudioWaveCanvasIcon(
                        color = if (viperEnabled) bottomAccentPrimary else bottomPrimaryInk.copy(alpha = 0.88f),
                        accentColor = if (viperEnabled) bottomAccentSecondary else bottomAccentPrimary
                    )
                    if (viperEnabled) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 4.dp, y = (-2).dp)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(bottomAccentSecondary)
                        )
                    }
                }
            }

            RedesignedCommentCountButton(
                commentCount = commentCount,
                accentColor = bottomAccentPrimary,
                inkColor = bottomPrimaryInk.copy(alpha = 0.88f),
                badgeBgColor = bottomBadgeBg,
                badgeTextColor = bottomBadgeText,
                onClick = onOpenComments
            )

            PlayerActionIconButton(onClick = onOpenMoreSheet) {
                PlumpMoreDotsCanvasIcon(
                    color = bottomPrimaryInk.copy(alpha = 0.88f)
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // 4. 微风自然光学彗星拖尾进度条（深浅双底自适应）+ 等宽时间轴
        ImmersiveCometProgressSection(
            currentPositionMs = currentPositionMs,
            durationMs = durationMs,
            positionProvider = rawPositionProvider,
            isPlaying = isPlaying,
            isRenderActive = isRenderActive,
            climaxStartMs = climaxStartMs,
            climaxEndMs = climaxEndMs,
            highlightClimaxRange = highlightClimaxRange,
            useLightSurface = ink.useDarkBottomInk,
            trackBaseColor = trackBgColor,
            accentPrimary = progressAccentPrimary,
            accentSecondary = progressAccentSecondary,
            timeIdleColor = bottomSecondaryInk.copy(alpha = 0.78f),
            scrubPillBgColor = scrubPillBgColor,
            onSeekTo = onSeekTo,
            onScrubPreviewMsChange = { scrubPreviewPositionMs = it }
        )

        Spacer(modifier = Modifier.height(if (isLargeScreen) 14.dp else 10.dp))

        // 5. 底部五大微风圆润饱满播控按钮（居中恢复动态封面流光渐变 + 呼吸光环播放/暂停键）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AnimatedPlayModeButton(
                playMode = playMode,
                accentColor = bottomAccentPrimary,
                inkColor = bottomPrimaryInk.copy(alpha = 0.90f),
                onClick = {
                    onCyclePlayMode()
                    val nextDesc = when (playMode) {
                        PlayMode.REPEAT_ALL -> "已切换为单曲循环"
                        PlayMode.REPEAT_ONE -> "已切换为随机播放"
                        PlayMode.SHUFFLE -> "已切换为列表循环"
                    }
                    Toast.makeText(context, nextDesc, Toast.LENGTH_SHORT).show()
                }
            )

            RedrawnSkipButton(
                isNext = false,
                inkColor = bottomPrimaryInk.copy(alpha = 0.94f),
                onClick = onPrevious
            )

            AnimatedPlayPauseCenterButton(
                isPlaying = isPlaying,
                accentPrimary = playBtnPrimary,
                accentSecondary = playBtnSecondary,
                isRenderActive = isRenderActive,
                softCircleFill = null,
                iconTint = playBtnIconTint,
                auraAlphaScale = auraAlphaScale,
                onClick = onTogglePlay
            )

            RedrawnSkipButton(
                isNext = true,
                inkColor = bottomPrimaryInk.copy(alpha = 0.94f),
                onClick = onNext
            )

            RedrawnQueueButton(
                accentColor = bottomAccentPrimary,
                inkColor = bottomPrimaryInk.copy(alpha = 0.90f),
                onClick = onOpenQueue
            )
        }

        Spacer(modifier = Modifier.height(2.dp))
    }
}

