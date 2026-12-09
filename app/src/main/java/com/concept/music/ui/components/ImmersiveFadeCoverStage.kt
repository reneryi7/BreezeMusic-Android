package com.concept.music.ui.components

import android.os.SystemClock
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.LyricTimelineItem
import com.concept.music.data.model.Song
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.LocalConceptAdaptiveInfo
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.perceptualLuminance
import com.concept.music.ui.theme.readableOnDarkSurface
import com.concept.music.ui.theme.readableOnLightSurface
import com.concept.music.ui.theme.rememberIsScreenActiveAndVisible
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.theme.toTonalPalette
import com.concept.music.ui.viewmodel.LyricHighlightTheme
import com.concept.music.ui.viewmodel.PlayMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * 全屏「沉浸渐变」封面自适应前景语义色板（上下分区独立判定 WCAG 对比度）：
 * - 顶栏依据封面上缘主色亮度自动切换浅白 / 深黛图标；
 * - 下半区（歌词 / 歌名 / 歌手 / 胶囊 / 进度条 / 播控键）依据封面下缘融色渐变亮度自动切换深色墨蓝或纯白前景。
 */
@Immutable
internal data class ImmersiveInkPalette(
    val useDarkTopInk: Boolean,
    val useDarkBottomInk: Boolean,
    val topInk: Color,
    val topPillBg: Color,
    val bottomPrimaryInk: Color,
    val bottomSecondaryInk: Color,
    val bottomDimLyricInk: Color,
    val bottomSubLyricInk: Color,
    val bottomPillBg: Color,
    val bottomPillActiveBg: Color,
    val playButtonBg: Color,
    val trackBg: Color,
    val trackActive: Color,
    val thumbColor: Color,
    val climaxDotColor: Color
)

internal fun resolveImmersiveInkPalette(
    topColor: Color,
    bottomColor: Color,
    bottomDeepColor: Color
): ImmersiveInkPalette {
    val topLum = topColor.perceptualLuminance()
    val bottomLum = bottomColor.perceptualLuminance() * 0.45f + bottomDeepColor.perceptualLuminance() * 0.55f
    val useDarkTopInk = topLum >= 0.38f
    val useDarkBottomInk = bottomLum >= 0.30f

    val topDarkBase = lerp(Color(0xFF0E1B2B), topColor.toTonalPalette().tone(15), 0.32f)
    val botDarkBase = lerp(Color(0xFF0E1B2B), bottomDeepColor.toTonalPalette().tone(15), 0.38f)

    val topInk = if (useDarkTopInk) topDarkBase else Color.White
    val bottomPrimaryInk = if (useDarkBottomInk) botDarkBase else Color.White

    return ImmersiveInkPalette(
        useDarkTopInk = useDarkTopInk,
        useDarkBottomInk = useDarkBottomInk,
        topInk = topInk,
        topPillBg = topInk.copy(alpha = if (useDarkTopInk) 0.10f else 0.18f),
        bottomPrimaryInk = bottomPrimaryInk,
        bottomSecondaryInk = bottomPrimaryInk.copy(alpha = if (useDarkBottomInk) 0.68f else 0.76f),
        bottomDimLyricInk = bottomPrimaryInk.copy(alpha = if (useDarkBottomInk) 0.34f else 0.42f),
        bottomSubLyricInk = bottomPrimaryInk.copy(alpha = if (useDarkBottomInk) 0.42f else 0.62f),
        bottomPillBg = bottomPrimaryInk.copy(alpha = if (useDarkBottomInk) 0.085f else 0.15f),
        bottomPillActiveBg = bottomPrimaryInk.copy(alpha = if (useDarkBottomInk) 0.16f else 0.25f),
        playButtonBg = bottomPrimaryInk.copy(alpha = if (useDarkBottomInk) 0.14f else 0.18f),
        trackBg = bottomPrimaryInk.copy(alpha = if (useDarkBottomInk) 0.16f else 0.22f),
        trackActive = bottomPrimaryInk.copy(alpha = if (useDarkBottomInk) 0.54f else 0.88f),
        thumbColor = bottomPrimaryInk.copy(alpha = if (useDarkBottomInk) 0.86f else 0.98f),
        climaxDotColor = bottomPrimaryInk.copy(alpha = if (useDarkBottomInk) 0.82f else 0.92f)
    )
}

/**
 * 全屏「沉浸渐变」融合背景 + 满宽羽化专辑封面宿主（独立隔离颜色动画，0 FPS 循环唤醒，零重组泄露）：
 * - 竖屏封面页：顶部 edge-to-edge 满宽高清封面，通过 `CompositingStrategy.Offscreen + BlendMode.DstIn`
 *   双端平滑 S 曲线柔雾羽化，无接缝融入提取出的上下双色弥散底景；
 * - 切入专属歌词页或横屏页时：自动柔滑淡出封面并叠加深色阅读暗幕，确保纯白歌词流光高可读性。
 */
@Composable
internal fun IsolatedImmersiveGradientBackgroundHost(
    coverUrl: String,
    targetTopColor: Color,
    targetBottomColor: Color,
    targetBottomDeepColor: Color,
    showFullBleedArtwork: Boolean,
    lyricDarkScrimAlpha: Float,
    coverDragXProvider: () -> Float
) {
    val reducedMotion = LocalReducedMotionEnabled.current
    val animMs = if (reducedMotion) 100 else 520

    val topColor by animateColorAsState(
        targetValue = targetTopColor,
        animationSpec = tween(durationMillis = animMs, easing = FastOutSlowInEasing),
        label = "immersiveTop"
    )
    val bottomColor by animateColorAsState(
        targetValue = targetBottomColor,
        animationSpec = tween(durationMillis = animMs, easing = FastOutSlowInEasing),
        label = "immersiveBot"
    )
    val bottomDeepColor by animateColorAsState(
        targetValue = targetBottomDeepColor,
        animationSpec = tween(durationMillis = animMs, easing = FastOutSlowInEasing),
        label = "immersiveBotDeep"
    )
    val artworkAlphaState = animateFloatAsState(
        targetValue = if (showFullBleedArtwork) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (reducedMotion) 90 else 360,
            easing = FastOutSlowInEasing
        ),
        label = "immersiveArtworkAlpha"
    )
    val darkScrimAlphaState = animateFloatAsState(
        targetValue = if (showFullBleedArtwork) 0f else lyricDarkScrimAlpha.coerceIn(0.58f, 0.88f),
        animationSpec = tween(
            durationMillis = if (reducedMotion) 90 else 360,
            easing = FastOutSlowInEasing
        ),
        label = "immersiveLyricScrim"
    )

    val context = LocalContext.current
    val resolvedArtworkUrl = remember(coverUrl) {
        if (coverUrl.isBlank()) ""
        else normalizeKugouThumbUrl(coverUrl, "720").ifBlank { coverUrl }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .drawBehind {
                val midColor = lerp(topColor, bottomColor, 0.36f)
                val lowerMid = lerp(bottomColor, bottomDeepColor, 0.56f)
                drawRect(
                    brush = Brush.verticalGradient(
                        0.00f to topColor,
                        0.32f to midColor,
                        0.54f to bottomColor,
                        0.76f to lowerMid,
                        1.00f to bottomDeepColor
                    )
                )
                // 右侧中下轻度柔光弥散，复刻双色自然漫射氛围（静态零唤醒）
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            lerp(topColor, bottomColor, 0.65f).copy(alpha = 0.28f),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.88f, size.height * 0.52f),
                        radius = size.width * 0.85f
                    )
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            bottomDeepColor.copy(alpha = 0.34f),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.14f, size.height * 0.88f),
                        radius = size.width * 0.90f
                    )
                )
            }
    ) {
        if (resolvedArtworkUrl.isNotBlank()) {
            Crossfade(
                targetState = resolvedArtworkUrl,
                animationSpec = tween(durationMillis = if (reducedMotion) 80 else 420),
                label = "immersiveCoverCrossfade",
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.60f)
                    .align(Alignment.TopCenter)
                    .graphicsLayer {
                        val dx = coverDragXProvider()
                        alpha = artworkAlphaState.value * (1f - (abs(dx) / 540f)).coerceIn(0.68f, 1f)
                        translationX = dx * 0.72f
                        val scale = (1f - (abs(dx) / 2800f)).coerceIn(0.95f, 1f)
                        scaleX = scale
                        scaleY = scale
                        compositingStrategy = CompositingStrategy.Offscreen
                    }
                    .drawWithContent {
                        drawContent()
                        // 顶部柔雾渐入（融入状态栏与顶栏主色）+ 底部宽幅 S 曲线云雾渐隐（零生硬接缝）
                        drawRect(
                            brush = Brush.verticalGradient(
                                0.00f to Color.Transparent,
                                0.06f to Color.Black.copy(alpha = 0.14f),
                                0.13f to Color.Black.copy(alpha = 0.62f),
                                0.20f to Color.Black,
                                0.56f to Color.Black,
                                0.66f to Color.Black.copy(alpha = 0.88f),
                                0.75f to Color.Black.copy(alpha = 0.58f),
                                0.84f to Color.Black.copy(alpha = 0.26f),
                                0.92f to Color.Black.copy(alpha = 0.07f),
                                1.00f to Color.Transparent
                            ),
                            blendMode = BlendMode.DstIn
                        )
                    }
            ) { url ->
                val managedLocal = remember(url) {
                    com.concept.music.data.repository.PlaylistCoverOverrideRepository
                        .resolveVerifiedManagedCoverFile(context, url)
                }
                val request = remember(url, managedLocal) {
                    ImageRequest.Builder(context)
                        .data(managedLocal ?: url)
                        .crossfade(false)
                        .build()
                }
                AsyncImage(
                    model = request,
                    contentDescription = "沉浸渐变封面",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }

            // 下缘极轻氛围薄纱，柔和衔接高对比度封面边缘与歌词区
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.24f)
                    .align(Alignment.TopCenter)
                    .graphicsLayer {
                        translationY = size.height * 1.50f
                        alpha = artworkAlphaState.value
                    }
                    .drawBehind {
                        drawRect(
                            brush = Brush.verticalGradient(
                                0.0f to Color.Transparent,
                                0.65f to bottomColor.copy(alpha = 0.28f),
                                1.0f to Color.Transparent
                            )
                        )
                    }
            )
        }

        // 进入专属全屏歌词页或横屏时的深色阅读遮罩（Draw-Phase 零重组）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    val sAlpha = darkScrimAlphaState.value
                    if (sAlpha > 0.001f) {
                        drawRect(Color(0xFF060A12).copy(alpha = sAlpha))
                    }
                }
        )
    }
}

/**
 * 「沉浸渐变」极简顶栏（仅封面页展示；进入专属歌词页时自动切换回含歌名的标准顶栏）：
 * - 左：收起箭头 + 可选车载/副歌/定时轻量毛玻璃胶囊
 * - 中：封面 / 歌词双页指示点（点按切换歌词页）
 * - 右：分享 + 更多（直达样式与音效控制抽屉）
 */
@Composable
internal fun ImmersivePortraitTopBar(
    ink: ImmersiveInkPalette,
    climaxModeEnabled: Boolean,
    climaxUnlocked: Boolean,
    sleepActive: Boolean,
    sleepRemainingSec: Long,
    onDismiss: () -> Unit,
    onOpenLyricView: () -> Unit,
    onUnlockFullTrack: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onOpenCarControl: (() -> Unit)? = null,
    onShareClick: () -> Unit,
    onOpenMoreSheet: () -> Unit
) {
    val carState by com.concept.music.service.CarSessionManager.state.collectAsState()
    val showCarCapsule = !com.concept.music.BuildConfig.IS_TABLET_FLAVOR &&
        carState.isCarModeActive &&
        onOpenCarControl != null
    val isLargeScreen = LocalConceptAdaptiveInfo.current.isLargeScreenDevice

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 46.dp),
        contentAlignment = Alignment.Center
    ) {
        // 左侧：返回 + 可选状态胶囊
        Row(
            modifier = Modifier.align(Alignment.CenterStart),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(
                onClick = onDismiss,
                modifier = Modifier.size(44.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "返回",
                    tint = ink.topInk.copy(alpha = 0.92f),
                    modifier = Modifier.size(if (isLargeScreen) 32.dp else 27.dp)
                )
            }
            when {
                showCarCapsule -> {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = ink.topPillBg,
                        modifier = Modifier.softCardClickable(shape = RoundedCornerShape(14.dp)) {
                            onOpenCarControl?.invoke()
                        }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DirectionsCar,
                                contentDescription = "车载控制",
                                tint = ink.topInk.copy(alpha = 0.92f),
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = carState.cabinAcousticMode.shortBadge,
                                color = ink.topInk.copy(alpha = 0.92f),
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                climaxModeEnabled && !climaxUnlocked -> {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = ink.topPillBg,
                        modifier = Modifier.softCardClickable(shape = RoundedCornerShape(14.dp), onClick = onUnlockFullTrack)
                    ) {
                        Text(
                            text = "副歌速刷 · 整首",
                            color = ink.topInk.copy(alpha = 0.94f),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }
                sleepActive -> {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = ink.topPillBg,
                        modifier = Modifier.softCardClickable(shape = RoundedCornerShape(14.dp), onClick = onOpenSleepTimer)
                    ) {
                        Text(
                            text = if (sleepRemainingSec > 0L) formatDuration(sleepRemainingSec * 1000L) else "播完停",
                            color = ink.topInk.copy(alpha = 0.94f),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }

        // 中央：极简双页指示胶囊（封面 · 歌词）
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .softClickable(onClick = onOpenLyricView)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .width(14.dp)
                    .height(4.dp)
                    .clip(CircleShape)
                    .background(ink.topInk.copy(alpha = 0.92f))
            )
            Box(
                modifier = Modifier
                    .size(4.dp)
                    .clip(CircleShape)
                    .background(ink.topInk.copy(alpha = 0.42f))
            )
        }

        // 右侧：分享 + 更多菜单
        Row(
            modifier = Modifier.align(Alignment.CenterEnd),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onShareClick,
                modifier = Modifier.size(44.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Share,
                    contentDescription = "分享歌曲",
                    tint = ink.topInk.copy(alpha = 0.90f),
                    modifier = Modifier.size(if (isLargeScreen) 23.dp else 20.dp)
                )
            }
            IconButton(
                onClick = onOpenMoreSheet,
                modifier = Modifier.size(44.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = "更多选项",
                    tint = ink.topInk.copy(alpha = 0.92f),
                    modifier = Modifier.size(if (isLargeScreen) 25.dp else 22.dp)
                )
            }
        }
    }
}

/**
 * 「沉浸渐变」竖屏封面页前景布局（复刻酷狗官方全屏融色播放页黄金比例）：
 * - 上半区：通透全屏封面触控舞台（单击进歌词 / 双击红心 / 长按 1000P 原图 / 左右横滑切歌）；
 * - 中部过渡区：双行大字左对齐实时逐字歌词；
 * - 歌曲信息行：大号歌名 + 歌手 + 同行柔透功能小标签（音质 / 音效 / 桌词 / 歌单 / 横屏 / 海报）+ 右侧评论角标 & 红心；
 * - 底部：极简纤细进度条（带副歌节点标记）+ 五大自适应深浅色播控按钮（居中柔和半透圆底播放键）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ImmersivePortraitCoverContent(
    song: Song,
    isPlaying: Boolean,
    qualityLabel: String,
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
    accentPrimary: Color,
    accentSecondary: Color,
    showDoubleTapHeart: Boolean,
    coverDragXAnim: Animatable<Float, *>,
    onTriggerDoubleTapHeart: () -> Unit,
    onClearDoubleTapHeart: () -> Unit,
    onOpenLyricView: () -> Unit,
    onOpenLyricPoster: () -> Unit,
    onToggleFavorite: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onOpenQuality: () -> Unit,
    onOpenAudioEffect: () -> Unit,
    onToggleDesktopLyric: () -> Unit,
    onEnterLandscape: () -> Unit,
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

    val favBurstAnim = remember { Animatable(1f) }
    var prevFavState by remember { mutableStateOf(isFavorite) }
    LaunchedEffect(isFavorite) {
        if (isFavorite != prevFavState) {
            prevFavState = isFavorite
            if (isFavorite) {
                favBurstAnim.snapTo(0.74f)
                favBurstAnim.animateTo(1.20f, ConceptMotion.expressiveSpring())
                favBurstAnim.animateTo(1.0f, ConceptMotion.gentleBounceSpring())
            } else {
                favBurstAnim.animateTo(0.88f, tween(90))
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

    val controlAccent = remember(ink.useDarkBottomInk, accentPrimary) {
        if (ink.useDarkBottomInk) {
            accentPrimary.readableOnLightSurface(maxLuminance = 0.16f)
        } else {
            accentPrimary.readableOnDarkSurface(minLuminance = 0.48f)
        }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.Start
    ) {
        // 1. 透明封面手势舞台（占据上方约一半屏幕，完整展示满宽羽化专辑图）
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
        }

        // 2. 双行杂志感大字实时歌词预览（自然漂浮在封面下缘柔雾渐变带中）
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
        ImmersiveTwoLineLyricPreview(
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
            accentPrimary = accentPrimary,
            accentSecondary = accentSecondary,
            onLyricClick = onOpenLyricView
        )

        Spacer(modifier = Modifier.height(if (isLargeScreen) 24.dp else 18.dp))

        // 3. 歌曲标题 + 歌手 + 紧凑柔透标签 + 右侧评论角标 & 收藏红心
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                AnimatedContent(
                    targetState = song.title,
                    transitionSpec = {
                        (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                            slideInVertically(tween(240)) { it / 4 })
                            .togetherWith(
                                fadeOut(tween(150)) +
                                    slideOutVertically(tween(180)) { -it / 4 }
                            )
                            .using(SizeTransform(clip = false))
                    },
                    label = "immersiveSongTitle"
                ) { displayTitle ->
                    Text(
                        text = displayTitle,
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontWeight = FontWeight.ExtraBold,
                            color = ink.bottomPrimaryInk,
                            fontSize = if (isLargeScreen) 28.sp else 23.sp,
                            letterSpacing = (-0.2).sp,
                            textMotion = TextMotion.Animated
                        ),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.basicMarquee(
                            iterations = if (isRenderActive) Int.MAX_VALUE else 0,
                            initialDelayMillis = 1200,
                            velocity = 28.dp
                        )
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            RedesignedCommentCountButton(
                commentCount = commentCount,
                accentColor = controlAccent,
                inkColor = ink.bottomPrimaryInk.copy(alpha = 0.86f),
                badgeBgColor = ink.bottomPillBg,
                badgeTextColor = ink.bottomPrimaryInk,
                onClick = onOpenComments
            )

            Box(
                modifier = Modifier
                    .size(if (isLargeScreen) 50.dp else 44.dp)
                    .clip(CircleShape)
                    .graphicsLayer {
                        val s = favBurstAnim.value
                        scaleX = s
                        scaleY = s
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
                    color = if (isFavorite) Color(0xFFFF4D6D) else ink.bottomPrimaryInk.copy(alpha = 0.84f),
                    modifier = Modifier.size(if (isLargeScreen) 28.dp else 23.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(if (isLargeScreen) 6.dp else 4.dp))

        // 歌手名 + 同行柔透微型功能胶囊（对齐酷狗官方「标准 | 3D丽音 | 伴唱 | 视频」横向韵律）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = song.artist.ifBlank { "未知歌手" },
                color = ink.bottomSecondaryInk,
                fontSize = if (isLargeScreen) 16.sp else 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .widthIn(max = if (isLargeScreen) 220.dp else 132.dp)
                    .padding(end = 4.dp)
            )
            ImmersiveInlineTagPill(
                text = compactQualityTag(qualityLabel),
                active = qualityLabel.startsWith("Hi-Res", ignoreCase = true) || qualityLabel.contains("无损"),
                ink = ink,
                onClick = onOpenQuality
            )
            ImmersiveInlineTagPill(
                text = if (viperEnabled) "音效·开" else "音效",
                active = viperEnabled,
                ink = ink,
                onClick = onOpenAudioEffect
            )
            ImmersiveInlineTagPill(
                text = if (desktopLyricEnabled) "桌词·开" else "桌词",
                active = desktopLyricEnabled,
                ink = ink,
                onClick = onToggleDesktopLyric
            )
            ImmersiveInlineTagPill(
                text = "歌单",
                active = false,
                ink = ink,
                onClick = onAddToPlaylist
            )
            ImmersiveInlineTagPill(
                text = "海报",
                active = false,
                ink = ink,
                onClick = onOpenLyricPoster
            )
            ImmersiveInlineTagPill(
                text = "横屏",
                active = false,
                ink = ink,
                onClick = onEnterLandscape
            )
        }

        Spacer(modifier = Modifier.height(if (isLargeScreen) 20.dp else 14.dp))

        // 4. 极简纤细进度条（120Hz 零重组采样 + 副歌标记节点）
        ImmersiveProgressBarSection(
            currentPositionMs = currentPositionMs,
            durationMs = durationMs,
            positionProvider = rawPositionProvider,
            isPlaying = isPlaying,
            isRenderActive = isRenderActive,
            climaxStartMs = climaxStartMs,
            climaxEndMs = climaxEndMs,
            ink = ink,
            onSeekTo = onSeekTo,
            onScrubPreviewMsChange = { scrubPreviewPositionMs = it }
        )

        Spacer(modifier = Modifier.height(if (isLargeScreen) 18.dp else 12.dp))

        // 5. 底部五大自适应深浅色播控按钮（居中柔和半透圆底播放/暂停键）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AnimatedPlayModeButton(
                playMode = playMode,
                accentColor = controlAccent,
                inkColor = ink.bottomPrimaryInk.copy(alpha = 0.86f),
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
                inkColor = ink.bottomPrimaryInk.copy(alpha = 0.92f),
                onClick = onPrevious
            )

            AnimatedPlayPauseCenterButton(
                isPlaying = isPlaying,
                accentPrimary = accentPrimary,
                accentSecondary = accentSecondary,
                isRenderActive = isRenderActive,
                softCircleFill = ink.playButtonBg,
                iconTint = ink.bottomPrimaryInk,
                onClick = onTogglePlay
            )

            RedrawnSkipButton(
                isNext = true,
                inkColor = ink.bottomPrimaryInk.copy(alpha = 0.92f),
                onClick = onNext
            )

            RedrawnQueueButton(
                accentColor = controlAccent,
                inkColor = ink.bottomPrimaryInk.copy(alpha = 0.86f),
                onClick = onOpenQueue
            )
        }

        Spacer(modifier = Modifier.height(if (isLargeScreen) 10.dp else 6.dp))
    }
}

private fun compactQualityTag(raw: String): String {
    val t = raw.trim()
    return when {
        t.startsWith("Hi-Res", ignoreCase = true) -> "Hi-Res"
        t.contains("母带") -> "母带"
        t.contains("SQ", ignoreCase = true) || t.contains("无损") -> "无损"
        t.contains("320") || t.contains("高品") || t.contains("HQ", ignoreCase = true) -> "高品"
        t.isBlank() -> "标准"
        t.length <= 6 -> t
        else -> t.take(6)
    }
}

@Composable
private fun ImmersiveInlineTagPill(
    text: String,
    active: Boolean,
    ink: ImmersiveInkPalette,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(5.dp)
    Surface(
        shape = shape,
        color = if (active) ink.bottomPillActiveBg else ink.bottomPillBg,
        modifier = Modifier.softCardClickable(shape = shape, onClick = onClick)
    ) {
        Text(
            text = text,
            color = if (active) ink.bottomPrimaryInk else ink.bottomSecondaryInk,
            fontSize = 10.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun ImmersiveTwoLineLyricPreview(
    lyricData: LyricData,
    currentLyricIndex: Int,
    currentPositionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    isRenderActive: Boolean,
    positionProvider: () -> Long,
    showTranslation: Boolean,
    showPhonetic: Boolean,
    lyricWordByWord: Boolean,
    lyricHighlightTheme: LyricHighlightTheme,
    ink: ImmersiveInkPalette,
    accentPrimary: Color,
    accentSecondary: Color,
    onLyricClick: () -> Unit
) {
    val timeline = remember(lyricData, durationMs) {
        lyricData.buildTimeline(songDurationMs = durationMs)
    }
    val activeTimelineIndex = rememberActiveTimelineIndex(
        timeline = timeline,
        currentLyricIndex = currentLyricIndex,
        currentPositionMs = currentPositionMs,
        isPlaying = isPlaying,
        isRenderActive = isRenderActive,
        positionProvider = positionProvider
    )
    val activeTimelineItem = timeline.items.getOrNull(activeTimelineIndex)
    val activeInterlude = activeTimelineItem as? LyricTimelineItem.Interlude
    val activeVocalItem = activeTimelineItem as? LyricTimelineItem.Vocal
    val currentLineObj = activeVocalItem?.line ?: lyricData.lines.getOrNull(currentLyricIndex)

    val isScreenVisible = rememberIsScreenActiveAndVisible()
    val effectiveRenderActive = isRenderActive && isScreenVisible
    val isLargeScreen = LocalConceptAdaptiveInfo.current.isLargeScreenDevice

    // 沉浸渐变下歌词高亮以纯净高对比墨色/皓白为主轴，确保浅底（如晴空蓝）和深底均如杂志般清晰
    val activePrimaryColor = remember(ink, lyricHighlightTheme, accentPrimary) {
        if (ink.useDarkBottomInk) {
            when (lyricHighlightTheme) {
                LyricHighlightTheme.DYNAMIC_COVER,
                LyricHighlightTheme.PURE_WHITE,
                LyricHighlightTheme.ICE_BLUE -> ink.bottomPrimaryInk
                else -> Color(lyricHighlightTheme.primaryHex).readableOnLightSurface(maxLuminance = 0.14f)
            }
        } else {
            when (lyricHighlightTheme) {
                LyricHighlightTheme.DYNAMIC_COVER -> ink.bottomPrimaryInk
                else -> Color(lyricHighlightTheme.primaryHex).readableOnDarkSurface(minLuminance = 0.48f)
            }
        }
    }
    val activeSecondaryColor = remember(ink, lyricHighlightTheme, accentSecondary, activePrimaryColor) {
        if (ink.useDarkBottomInk) {
            activePrimaryColor
        } else {
            when (lyricHighlightTheme) {
                LyricHighlightTheme.DYNAMIC_COVER -> lerp(Color.White, accentSecondary, 0.25f)
                else -> Color(lyricHighlightTheme.secondaryHex).readableOnDarkSurface(minLuminance = 0.50f)
            }
        }
    }

    val transitionKey = activeTimelineItem?.stableKey ?: "imm_fallback_$currentLyricIndex"
    val lineEnterAnim = remember { Animatable(1f) }
    LaunchedEffect(transitionKey) {
        lineEnterAnim.snapTo(0f)
        lineEnterAnim.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow
            )
        )
    }

    val mainFontSp = if (isLargeScreen) 25.sp else 21.sp
    val mainLineHeightSp = if (isLargeScreen) 33.sp else 28.sp

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (isLargeScreen) 92.dp else 76.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onLyricClick
            )
            .graphicsLayer {
                val p = lineEnterAnim.value
                translationY = (1f - p) * 10f
                alpha = (0.35f + 0.65f * p).coerceIn(0f, 1f)
            },
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.Center
    ) {
        if (activeInterlude != null) {
            val dotDiameterDp = if (isLargeScreen) 11.dp else 9.5.dp
            val dotSpacingDp = if (isLargeScreen) 11.dp else 9.5.dp
            val haloTrimDp = dotDiameterDp * 1.1f
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .offset(x = -haloTrimDp),
                contentAlignment = Alignment.CenterStart
            ) {
                SeamlessInterludeDots(
                    progressProvider = {
                        val dur = activeInterlude.durationMs
                        if (dur <= 0L) 1f
                        else ((positionProvider() - activeInterlude.startTimeMs).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                    },
                    isActiveLine = true,
                    isPlaying = isPlaying,
                    isRenderActive = effectiveRenderActive,
                    dotDiameterDp = dotDiameterDp,
                    dotSpacingDp = dotSpacingDp,
                    activePrimaryColor = activePrimaryColor,
                    activeSecondaryColor = activeSecondaryColor,
                    inactiveColor = ink.bottomDimLyricInk
                )
            }
            val upcoming = activeInterlude.nextVocalLineIndex
                ?.let { lyricData.lines.getOrNull(it)?.text }
                ?.trim()
                .orEmpty()
            if (upcoming.isNotBlank()) {
                Spacer(modifier = Modifier.height(if (isLargeScreen) 8.dp else 6.dp))
                Text(
                    text = upcoming,
                    color = ink.bottomSubLyricInk,
                    fontSize = if (isLargeScreen) 19.sp else 16.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        } else {
            val activeVocalIdx = activeVocalItem?.lyricLineIndex ?: currentLyricIndex
            val mainText = currentLineObj?.text?.takeIf { it.isNotBlank() } ?: "轻触展开全屏歌词"
            val phoneticText = if (showPhonetic) currentLineObj?.phonetic?.takeIf { it.isNotBlank() } else null
            val subText = if (showTranslation && !currentLineObj?.translation.isNullOrBlank()) {
                currentLineObj?.translation.orEmpty()
            } else {
                lyricData.lines.getOrNull(activeVocalIdx + 1)?.text.orEmpty()
            }

            if (!phoneticText.isNullOrBlank()) {
                Text(
                    text = phoneticText,
                    color = ink.bottomSecondaryInk,
                    fontSize = if (isLargeScreen) 13.sp else 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(1.dp))
            }

            if (currentLineObj != null && currentLineObj.hasWordTiming && currentLineObj.words.isNotEmpty() && lyricWordByWord) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = (mainLineHeightSp.value * 1.18f).dp)
                        .clipToBounds()
                ) {
                    com.concept.music.ui.lyric.UnifiedKaraokeLineCanvas(
                        words = currentLineObj.words,
                        initialPositionMs = currentPositionMs,
                        isPlaying = isPlaying,
                        isRenderActive = effectiveRenderActive,
                        lyricPositionProvider = positionProvider,
                        fontSizeSp = mainFontSp.value,
                        lineHeightSp = mainLineHeightSp.value,
                        horizontalArrangement = Arrangement.Start,
                        activePrimaryColor = activePrimaryColor,
                        activeSecondaryColor = activeSecondaryColor,
                        dimColor = ink.bottomDimLyricInk,
                        spec = com.concept.music.ui.lyric.LyricMotionSpec.COMPACT_IN_APP,
                        isSuperLongLyric = false
                    )
                }
            } else {
                Text(
                    text = mainText,
                    color = activePrimaryColor,
                    fontSize = mainFontSp,
                    lineHeight = mainLineHeightSp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (subText.isNotBlank()) {
                Spacer(modifier = Modifier.height(if (isLargeScreen) 8.dp else 6.dp))
                Text(
                    text = subText,
                    color = ink.bottomSubLyricInk,
                    fontSize = if (isLargeScreen) 19.sp else 16.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun ImmersiveProgressBarSection(
    currentPositionMs: Long,
    durationMs: Long,
    positionProvider: () -> Long,
    isPlaying: Boolean,
    isRenderActive: Boolean,
    climaxStartMs: Long,
    climaxEndMs: Long,
    ink: ImmersiveInkPalette,
    onSeekTo: (Long) -> Unit,
    onScrubPreviewMsChange: (Long?) -> Unit
) {
    val isLargeScreen = LocalConceptAdaptiveInfo.current.isLargeScreenDevice
    val isScreenVisible = rememberIsScreenActiveAndVisible()
    val haptic = LocalHapticFeedback.current
    var isInteracting by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var settledTargetMs by remember { mutableLongStateOf(-1L) }
    var settledTimestampMs by remember { mutableLongStateOf(0L) }
    val latestDurationMs by rememberUpdatedState(durationMs)
    val latestOnSeekTo by rememberUpdatedState(onSeekTo)
    val latestOnScrubPreview by rememberUpdatedState(onScrubPreviewMsChange)

    fun sampleWithHold(): Long {
        val raw = positionProvider()
        val now = SystemClock.elapsedRealtime()
        return if (settledTargetMs >= 0L && now - settledTimestampMs in 0L..550L) {
            if (abs(raw - settledTargetMs) <= 800L) {
                settledTargetMs = -1L
                raw
            } else settledTargetMs
        } else {
            settledTargetMs = -1L
            raw
        }
    }

    val sampledPositionMsState = remember { mutableLongStateOf(sampleWithHold()) }
    LaunchedEffect(currentPositionMs) {
        if (!isInteracting) sampledPositionMsState.longValue = sampleWithHold()
    }
    LaunchedEffect(isPlaying, isScreenVisible, isRenderActive, isInteracting, positionProvider) {
        if (isPlaying && isScreenVisible && isRenderActive && !isInteracting) {
            while (isActive) {
                withFrameMillis {
                    sampledPositionMsState.longValue = sampleWithHold()
                }
            }
        } else if (!isInteracting) {
            sampledPositionMsState.longValue = sampleWithHold()
        }
    }

    val currentSecond by remember(isInteracting, dragFraction, durationMs) {
        derivedStateOf {
            val ms = if (isInteracting) (dragFraction * durationMs).toLong() else sampledPositionMsState.longValue
            ms / 1000L
        }
    }
    val currentTimeText = remember(currentSecond) { formatDuration(currentSecond * 1000L) }
    val totalTimeText = remember(durationMs / 1000L) { formatDuration(durationMs) }

    val trackHeightState = animateDpAsState(
        targetValue = if (isInteracting) 4.6.dp else 2.8.dp,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
        label = "immTrackHeight"
    )
    val thumbRadiusState = animateDpAsState(
        targetValue = if (isInteracting) 6.5.dp else 3.4.dp,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMedium),
        label = "immThumbRadius"
    )

    val climaxStartFrac = if (durationMs > 0L && climaxEndMs > climaxStartMs) {
        (climaxStartMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val climaxEndFrac = if (durationMs > 0L && climaxEndMs > climaxStartMs) {
        (climaxEndMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    Column(modifier = Modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .steplessHorizontalScrubGesture(
                    onScrubStart = { startF ->
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        val clamped = startF.coerceIn(0f, 1f)
                        isInteracting = true
                        dragFraction = clamped
                        latestOnScrubPreview((clamped * latestDurationMs).toLong())
                    },
                    onScrubMove = { f ->
                        val clamped = f.coerceIn(0f, 1f)
                        dragFraction = clamped
                        latestOnScrubPreview((clamped * latestDurationMs).toLong())
                    },
                    onScrubEnd = {
                        val targetMs = (dragFraction * latestDurationMs).toLong().coerceIn(0L, latestDurationMs.coerceAtLeast(0L))
                        settledTargetMs = targetMs
                        settledTimestampMs = SystemClock.elapsedRealtime()
                        sampledPositionMsState.longValue = targetMs
                        latestOnSeekTo(targetMs)
                        isInteracting = false
                        latestOnScrubPreview(null)
                    },
                    onScrubCancel = {
                        isInteracting = false
                        latestOnScrubPreview(null)
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val frac = if (isInteracting) {
                    dragFraction.coerceIn(0f, 1f)
                } else if (durationMs > 0L) {
                    (sampledPositionMsState.longValue.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                } else 0f

                val trackH = trackHeightState.value.toPx()
                val cy = size.height / 2f
                val corner = CornerRadius(trackH / 2f, trackH / 2f)

                // 底轨
                drawRoundRect(
                    color = ink.trackBg,
                    topLeft = Offset(0f, cy - trackH / 2f),
                    size = Size(size.width, trackH),
                    cornerRadius = corner
                )
                // 已播轨
                val activeW = (size.width * frac).coerceIn(0f, size.width)
                if (activeW > 0.5f) {
                    drawRoundRect(
                        color = ink.trackActive,
                        topLeft = Offset(0f, cy - trackH / 2f),
                        size = Size(activeW, trackH),
                        cornerRadius = corner
                    )
                }
                // 高潮/副歌节点小圆点（呼应酷狗官方进度条上的细腻段落点）
                if (climaxEndFrac > climaxStartFrac + 0.02f) {
                    val dotR = (trackH * 0.92f).coerceIn(2.6.dp.toPx(), 4.2.dp.toPx())
                    drawCircle(
                        color = ink.climaxDotColor,
                        radius = dotR,
                        center = Offset(size.width * climaxStartFrac, cy)
                    )
                    drawCircle(
                        color = ink.climaxDotColor.copy(alpha = 0.72f),
                        radius = dotR * 0.85f,
                        center = Offset(size.width * climaxEndFrac, cy)
                    )
                }
                // 进度游标
                val thumbR = thumbRadiusState.value.toPx()
                drawCircle(
                    color = ink.thumbColor,
                    radius = thumbR,
                    center = Offset(activeW.coerceIn(thumbR, (size.width - thumbR).coerceAtLeast(thumbR)), cy)
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = currentTimeText,
                style = MaterialTheme.typography.bodySmall.copy(
                    color = if (isInteracting) ink.bottomPrimaryInk else ink.bottomSecondaryInk.copy(alpha = 0.78f),
                    fontSize = if (isLargeScreen) 13.sp else 11.sp,
                    fontWeight = if (isInteracting) FontWeight.Bold else FontWeight.Medium,
                    fontFeatureSettings = "tnum"
                )
            )
            Text(
                text = totalTimeText,
                style = MaterialTheme.typography.bodySmall.copy(
                    color = ink.bottomSecondaryInk.copy(alpha = 0.78f),
                    fontSize = if (isLargeScreen) 13.sp else 11.sp,
                    fontWeight = FontWeight.Medium,
                    fontFeatureSettings = "tnum"
                )
            )
        }
    }
}
