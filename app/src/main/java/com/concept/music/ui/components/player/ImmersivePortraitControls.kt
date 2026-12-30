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
import com.concept.music.ui.theme.ConceptAmberAccent
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptMintAccent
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin


/**
 * 「沉浸渐变」微风原味顶栏（彻底移除酷狗式双圆点翻页指示，与黑胶/圆角方形样式共享统一空间锚点）：
 * - 左：收起箭头；
 * - 中：大号跑马灯歌名 + 歌手 + 音频输出路由/车载胶囊 + 动态取色音质胶囊 (+ 副歌速刷/睡眠定时胶囊)；
 * - 右：分享歌曲；
 * - 前景与胶囊颜色完全随封面上缘融色深浅自适应，并融合项目特色动态取色表现。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ImmersivePortraitTopBar(
    title: String,
    artist: String,
    qualityLabel: String,
    ink: ImmersiveInkPalette,
    isRenderActive: Boolean = true,
    climaxModeEnabled: Boolean,
    climaxUnlocked: Boolean,
    sleepActive: Boolean,
    sleepRemainingSec: Long,
    onDismiss: () -> Unit,
    onQualityClick: () -> Unit,
    onUnlockFullTrack: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onOpenCarControl: (() -> Unit)? = null,
    onOpenUsbControl: (() -> Unit)? = null,
    onShareClick: () -> Unit
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val isEn = com.concept.music.util.LocalIsEnglishUi.current
    val carState by com.concept.music.service.CarSessionManager.state.collectAsStateWithLifecycle()
    val usbTopBar by remember(isEn) {
        com.concept.music.service.UsbExclusiveAudioManager.state
            .map { com.concept.music.service.UsbExclusiveAudioManager.buildPlayerTopBarSlice(it, isEn) }
            .distinctUntilChanged()
    }.collectAsStateWithLifecycle(
        initialValue = com.concept.music.service.UsbExclusiveAudioManager.buildPlayerTopBarSlice(
            com.concept.music.service.UsbExclusiveAudioManager.state.value,
            isEn
        )
    )
    val showCarCapsule = !com.concept.music.BuildConfig.IS_TABLET_FLAVOR &&
        carState.isCarModeActive &&
        onOpenCarControl != null
    val showUsbExclusiveCapsule = !showCarCapsule && usbTopBar.shouldShowCapsule
    var outputRouteLabel by remember(isEn) { mutableStateOf(if (isEn) "Speaker" else "立体声扬声器") }
    LaunchedEffect(context, isEn) {
        outputRouteLabel = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            detectAudioOutputRouteLabel(context, isEn)
        }
    }
    DisposableEffect(context, isEn) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val callback = object : android.media.AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                outputRouteLabel = detectAudioOutputRouteLabel(context, isEn)
            }
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                outputRouteLabel = detectAudioOutputRouteLabel(context, isEn)
            }
        }
        am?.registerAudioDeviceCallback(callback, null)
        onDispose {
            am?.unregisterAudioDeviceCallback(callback)
        }
    }

    val topInk by rememberOklabAnimatedColorState(ink.topInk, durationMs = 480, label = "immTopInk")
    val topSecondaryInk by rememberOklabAnimatedColorState(ink.topSecondaryInk, durationMs = 480, label = "immTopSubInk")
    val topPillBg by rememberOklabAnimatedColorState(ink.topPillBg, durationMs = 480, label = "immTopPillBg")
    val topAccent by rememberOklabAnimatedColorState(ink.topAccent, durationMs = 480, label = "immTopAccent")
    val topAccentBg by rememberOklabAnimatedColorState(ink.topAccentBg, durationMs = 480, label = "immTopAccentBg")
    val topGoldAccent by rememberOklabAnimatedColorState(ink.topGoldAccent, durationMs = 480, label = "immTopGold")
    val topGoldBg by rememberOklabAnimatedColorState(ink.topGoldBg, durationMs = 480, label = "immTopGoldBg")

    val isGoldQuality = qualityLabel.startsWith("Hi-Res", ignoreCase = true)
    val isLargeScreen = LocalConceptAdaptiveInfo.current.isLargeScreenDevice

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .offset(y = if (isLargeScreen) (-2).dp else (-6).dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp),
            contentAlignment = Alignment.Center
        ) {
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .size(44.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "返回",
                    tint = topInk.copy(alpha = 0.92f),
                    modifier = Modifier.size(if (isLargeScreen) 34.dp else 28.dp)
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (isLargeScreen) 56.dp else 44.dp),
                contentAlignment = Alignment.Center
            ) {
                AnimatedContent(
                    targetState = title,
                    contentAlignment = Alignment.Center,
                    transitionSpec = {
                        (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                            slideInVertically(tween(240, easing = FastOutSlowInEasing)) { it / 3 })
                            .togetherWith(
                                fadeOut(tween(150, easing = FastOutSlowInEasing)) +
                                    slideOutVertically(tween(180, easing = FastOutSlowInEasing)) { -it / 3 }
                            )
                            .using(SizeTransform(clip = false))
                    },
                    label = "immersiveHeaderTitleTransition",
                    modifier = Modifier.fillMaxWidth()
                ) { displayTitle ->
                    key(configuration.orientation, configuration.screenWidthDp, displayTitle) {
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = displayTitle,
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    color = topInk,
                                    fontSize = if (isLargeScreen) 24.sp else 20.sp,
                                    letterSpacing = 0.2.sp,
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
                }
            }

            IconButton(
                onClick = onShareClick,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .size(44.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Share,
                    contentDescription = "分享歌曲",
                    tint = topInk.copy(alpha = 0.90f),
                    modifier = Modifier.size(if (isLargeScreen) 24.dp else 21.dp)
                )
            }
        }

        if (isLargeScreen) {
            Spacer(modifier = Modifier.height(2.dp))
        }

        AnimatedContent(
            targetState = artist.ifBlank { if (isEn) "Unknown Artist" else "未知歌手" },
            transitionSpec = {
                fadeIn(tween(220, easing = FastOutSlowInEasing))
                    .togetherWith(fadeOut(tween(150, easing = FastOutSlowInEasing)))
            },
            label = "immersiveHeaderArtistTransition"
        ) { displayArtist ->
            Text(
                text = displayArtist,
                style = MaterialTheme.typography.bodyMedium.copy(
                    color = topSecondaryInk,
                    fontSize = if (isLargeScreen) 15.5.sp else 13.sp,
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 40.dp)
            )
        }

        Row(
            modifier = Modifier.padding(top = if (isLargeScreen) 5.dp else 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            val capsuleShape = RoundedCornerShape(if (isLargeScreen) 10.dp else 8.dp)
            if (showCarCapsule) {
                Surface(
                    shape = capsuleShape,
                    color = topAccentBg,
                    modifier = Modifier.softCardClickable(
                        shape = capsuleShape,
                        onClick = { onOpenCarControl?.invoke() }
                    )
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(
                            horizontal = if (isLargeScreen) 10.dp else 7.5.dp,
                            vertical = if (isLargeScreen) 3.5.dp else 2.dp
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DirectionsCar,
                            contentDescription = "车载座舱控制",
                            tint = topAccent,
                            modifier = Modifier.size(if (isLargeScreen) 13.5.dp else 11.5.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "车载 · ${carState.cabinAcousticMode.shortBadge}",
                            color = topAccent,
                            fontSize = if (isLargeScreen) 12.sp else 10.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            } else if (showUsbExclusiveCapsule) {
                val isHardwareExclusive = usbTopBar.activeMode == com.concept.music.service.UsbExclusiveActiveMode.USB_HOST_UAC_EXCLUSIVE
                val isBitPerfect = isHardwareExclusive ||
                    usbTopBar.activeMode == com.concept.music.service.UsbExclusiveActiveMode.BIT_PERFECT_API34
                val usbTint = when {
                    usbTopBar.isWaitingOrDeniedUsbPermission && !isHardwareExclusive -> ConceptAmberAccent
                    isBitPerfect -> ConceptMintAccent
                    else -> topAccent
                }
                val usbBg = when {
                    usbTopBar.isWaitingOrDeniedUsbPermission && !isHardwareExclusive -> ConceptAmberAccent.copy(alpha = 0.18f)
                    isBitPerfect -> ConceptMintAccent.copy(alpha = 0.18f)
                    else -> topAccentBg
                }
                val usbCapsuleText = usbTopBar.capsuleText
                Box(
                    modifier = Modifier
                        .softCardClickable(
                            shape = capsuleShape,
                            clip = false,
                            onClick = {
                                if (onOpenUsbControl != null) {
                                    onOpenUsbControl()
                                } else {
                                    Toast.makeText(context, "${usbTopBar.deviceName} · ${usbTopBar.statusReason}", Toast.LENGTH_SHORT).show()
                                }
                            }
                        )
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = capsuleShape,
                        color = usbBg
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(
                                horizontal = if (isLargeScreen) 10.dp else 7.5.dp,
                                vertical = if (isLargeScreen) 3.5.dp else 2.dp
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Usb,
                                contentDescription = "USB 独占输出",
                                tint = usbTint,
                                modifier = Modifier.size(if (isLargeScreen) 13.5.dp else 11.5.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = usbCapsuleText,
                                color = usbTint,
                                fontSize = if (isLargeScreen) 12.sp else 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
                            )
                        }
                    }
                }
            } else {
                Surface(
                    shape = capsuleShape,
                    color = topPillBg
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(
                            horizontal = if (isLargeScreen) 10.dp else 7.dp,
                            vertical = if (isLargeScreen) 3.5.dp else 2.dp
                        )
                    ) {
                        Icon(
                            imageVector = if (isHeadphoneOutputRouteLabel(outputRouteLabel)) {
                                Icons.Rounded.Headphones
                            } else {
                                Icons.Rounded.SpeakerGroup
                            },
                            contentDescription = null,
                            tint = topSecondaryInk,
                            modifier = Modifier.size(if (isLargeScreen) 13.5.dp else 11.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = outputRouteLabel,
                            color = topSecondaryInk,
                            fontSize = if (isLargeScreen) 12.sp else 10.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Surface(
                shape = capsuleShape,
                color = if (isGoldQuality) topGoldBg else topAccentBg,
                modifier = Modifier.softCardClickable(
                    shape = capsuleShape,
                    onClick = onQualityClick
                )
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(
                        horizontal = if (isLargeScreen) 10.dp else 7.dp,
                        vertical = if (isLargeScreen) 3.5.dp else 2.dp
                    )
                ) {
                    Text(
                        text = formatDisplayQualityLabel(qualityLabel, isEn),
                        color = if (isGoldQuality) topGoldAccent else topAccent,
                        fontSize = if (isLargeScreen) 12.sp else 10.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Spacer(modifier = Modifier.width(2.dp))
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "切换音质",
                        tint = if (isGoldQuality) topGoldAccent else topAccent,
                        modifier = Modifier.size(if (isLargeScreen) 13.5.dp else 11.dp)
                    )
                }
            }

            if (climaxModeEnabled && !climaxUnlocked) {
                Spacer(modifier = Modifier.width(6.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = topGoldBg,
                    modifier = Modifier.softCardClickable(
                        shape = RoundedCornerShape(8.dp),
                        onClick = onUnlockFullTrack
                    )
                ) {
                    Text(
                        text = "副歌速刷 · 听整首",
                        color = topGoldAccent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            } else if (sleepActive) {
                Spacer(modifier = Modifier.width(6.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = topAccentBg,
                    modifier = Modifier.softCardClickable(
                        shape = RoundedCornerShape(8.dp),
                        onClick = onOpenSleepTimer
                    )
                ) {
                    Text(
                        text = if (sleepRemainingSec > 0L) "定时 ${formatDuration(sleepRemainingSec * 1000L)}" else "播完本首停",
                        color = topAccent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}


@Composable
internal fun ImmersiveLyricPreviewSection(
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
    animatedPrimaryInk: Color,
    animatedDimLyricInk: Color,
    animatedSubLyricInk: Color,
    animatedAccentPrimary: Color,
    animatedAccentSecondary: Color,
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
    val density = LocalDensity.current
    val isLargeScreen = LocalConceptAdaptiveInfo.current.isLargeScreenDevice

    // 充分展现封面动态取色与微风六大歌词配色：所有配色在浅底/深底均按色相锁定自动满足 WCAG AA 对比度，并统一 480ms OKLab 平滑过渡
    val fixedThemeTargetPrimary = remember(ink.useDarkBottomInk, ink.bottomColorRef, ink.bottomPrimaryInk, lyricHighlightTheme) {
        when (lyricHighlightTheme) {
            LyricHighlightTheme.DYNAMIC_COVER -> null
            LyricHighlightTheme.PURE_WHITE -> if (ink.useDarkBottomInk) ink.bottomPrimaryInk else Color.White
            else -> ensureWcagAccentContrast(
                seed = Color(lyricHighlightTheme.primaryHex),
                background = ink.bottomColorRef,
                preferDark = ink.useDarkBottomInk,
                minRatio = 4.5f
            )
        }
    }
    val fixedThemeTargetSecondary = remember(
        ink.useDarkBottomInk,
        ink.bottomColorRef,
        ink.bottomPrimaryInk,
        ink.bottomAccentPrimary,
        lyricHighlightTheme
    ) {
        when (lyricHighlightTheme) {
            LyricHighlightTheme.DYNAMIC_COVER -> null
            LyricHighlightTheme.PURE_WHITE -> if (ink.useDarkBottomInk) {
                lerp(ink.bottomPrimaryInk, ink.bottomAccentPrimary, 0.35f)
            } else {
                Color(lyricHighlightTheme.secondaryHex)
            }
            else -> ensureWcagAccentContrast(
                seed = Color(lyricHighlightTheme.secondaryHex),
                background = ink.bottomColorRef,
                preferDark = ink.useDarkBottomInk,
                minRatio = 4.2f
            )
        }
    }
    val animatedFixedPrimary by rememberOklabAnimatedColorState(
        targetColor = fixedThemeTargetPrimary ?: ink.bottomAccentPrimary,
        durationMs = 480,
        label = "immLyricFixedPrimary"
    )
    val animatedFixedSecondary by rememberOklabAnimatedColorState(
        targetColor = fixedThemeTargetSecondary ?: ink.bottomAccentSecondary,
        durationMs = 480,
        label = "immLyricFixedSecondary"
    )
    val activePrimaryColor = if (lyricHighlightTheme == LyricHighlightTheme.DYNAMIC_COVER) {
        animatedAccentPrimary
    } else {
        animatedFixedPrimary
    }
    val activeSecondaryColor = if (lyricHighlightTheme == LyricHighlightTheme.DYNAMIC_COVER) {
        animatedAccentSecondary
    } else {
        animatedFixedSecondary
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

    // 固定三行视口高度（与黑胶/方形样式完全一致），支持超长句平滑混动滚动且绝不顶高上方封面；
    // 解除外层紧贴矩形裁切并启用 ModulateAlpha，确保首行逐字光晕与独立歌词页完全一致的自然柔和扩散
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (isLargeScreen) 114.dp else 92.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onLyricClick
            )
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .graphicsLayer {
                val p = lineEnterAnim.value
                translationY = (1f - p) * 12f
                alpha = (0.32f + 0.68f * p).coerceIn(0f, 1f)
                clip = false
                compositingStrategy = CompositingStrategy.ModulateAlpha
            },
        horizontalAlignment = Alignment.Start,
        verticalArrangement = if (activeInterlude != null) Arrangement.Center else Arrangement.Top
    ) {
        if (activeInterlude != null) {
            val dotDiameterDp = if (isLargeScreen) 12.dp else 10.dp
            val dotSpacingDp = if (isLargeScreen) 12.dp else 10.dp
            val haloTrimDp = dotDiameterDp * 1.1f
            val upcomingVocalText = activeInterlude.nextVocalLineIndex
                ?.let { lyricData.lines.getOrNull(it)?.text }
                ?.trim()
                .orEmpty()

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
                    inactiveColor = animatedDimLyricInk
                )
            }

            if (upcomingVocalText.isNotBlank()) {
                Spacer(modifier = Modifier.height(if (isLargeScreen) 6.dp else 4.dp))
                Text(
                    text = upcomingVocalText,
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = animatedSubLyricInk,
                        fontSize = if (isLargeScreen) 18.sp else 15.sp,
                        lineHeight = if (isLargeScreen) 24.sp else 21.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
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

            val mainFontSp = if (isLargeScreen) 23.5.sp else 19.5.sp
            val mainLineHeightSp = if (isLargeScreen) 32.sp else 26.5.sp
            val singleLinePx = with(density) { mainLineHeightSp.toPx() }.coerceAtLeast(1f)
            val threeLineViewportPx = singleLinePx * 3.05f
            val wordTopYMap = remember(activeVocalIdx, mainText) { mutableStateMapOf<Int, Float>() }
            val previewMeasurer = rememberTextMeasurer(cacheSize = 32)
            val previewBodyLarge = MaterialTheme.typography.bodyLarge
            val previewMainStyle = remember(previewBodyLarge, mainFontSp, mainLineHeightSp) {
                previewBodyLarge.copy(
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = mainFontSp,
                    lineHeight = mainLineHeightSp
                )
            }

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val availWidthPx = if (constraints.hasBoundedWidth) constraints.maxWidth.coerceAtLeast(1) else 1080
                val estimatedMainHeightPx = remember(mainText, previewMainStyle, availWidthPx) {
                    previewMeasurer.measure(
                        text = mainText,
                        style = previewMainStyle,
                        constraints = Constraints(maxWidth = availWidthPx)
                    ).size.height
                }
                var measuredMainHeightPx by remember(activeVocalIdx, mainText, estimatedMainHeightPx) {
                    mutableIntStateOf(estimatedMainHeightPx)
                }
                val actualLineCount = remember(measuredMainHeightPx, singleLinePx) {
                    if (measuredMainHeightPx <= 0) 1
                    else (measuredMainHeightPx.toFloat() / singleLinePx).roundToInt().coerceAtLeast(1)
                }
                val isSuperLongLyric = actualLineCount >= 3

                val maxScrollPx = (measuredMainHeightPx.toFloat() - threeLineViewportPx).coerceAtLeast(0f)
                var activeWordIdxForScroll by remember(activeVocalIdx, mainText) { mutableIntStateOf(0) }
                val targetScrollPx = if (!isSuperLongLyric || maxScrollPx <= 1f || currentLineObj == null) {
                    0f
                } else if (currentLineObj.hasWordTiming && currentLineObj.words.isNotEmpty() && lyricWordByWord) {
                    val activeWordY = wordTopYMap[activeWordIdxForScroll] ?: 0f
                    if (activeWordY <= singleLinePx * 0.85f) 0f
                    else (activeWordY - singleLinePx).coerceIn(0f, maxScrollPx)
                } else {
                    val nextStartMs = lyricData.lines.getOrNull(activeVocalIdx + 1)?.startTimeMs
                        ?: (currentLineObj.startTimeMs + 5000L)
                    val lineDurationMs = (currentLineObj.durationMs.takeIf { it > 0L }
                        ?: (nextStartMs - currentLineObj.startTimeMs)).coerceAtLeast(2500L)
                    val lineProgress = ((currentPositionMs - currentLineObj.startTimeMs).toFloat() / lineDurationMs.toFloat())
                        .coerceIn(0f, 1f)
                    val scrollFraction = ((lineProgress - 0.20f) / 0.68f).coerceIn(0f, 1f)
                    (scrollFraction * maxScrollPx).coerceIn(0f, maxScrollPx)
                }

                val animatedScrollYState = animateFloatAsState(
                    targetValue = if (isSuperLongLyric) targetScrollPx else 0f,
                    animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
                    label = "immSuperLongLyricScrollY"
                )

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.Start
                ) {
                    if (!phoneticText.isNullOrBlank() && actualLineCount == 1) {
                        Text(
                            text = phoneticText,
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = activePrimaryColor.copy(alpha = 0.90f),
                                fontSize = if (isLargeScreen) 15.sp else 12.5.sp,
                                lineHeight = if (isLargeScreen) 19.sp else 16.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                    }

                    // 常规 1~2 行歌词零裁切自由散发自然光晕；仅超长 ≥3 行滚动时按滚动边界动态保留 18dp 辉光缓冲
                    val immLyricViewportClipMod = if (isSuperLongLyric) {
                        Modifier.drawWithContent {
                            val scrollY = animatedScrollYState.value
                            val horizBleed = 18.dp.toPx()
                            val topBleed = if (scrollY <= 1f) 18.dp.toPx() else 0f
                            val bottomBleed = if (scrollY >= maxScrollPx - 1f) 18.dp.toPx() else 0f
                            clipRect(
                                left = -horizBleed,
                                top = -topBleed,
                                right = size.width + horizBleed,
                                bottom = size.height + bottomBleed
                            ) {
                                this@drawWithContent.drawContent()
                            }
                        }
                    } else {
                        Modifier
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(immLyricViewportClipMod)
                            .layout { measurable, constraints ->
                                val unboundedConstraints = constraints.copy(
                                    minHeight = 0,
                                    maxHeight = Constraints.Infinity
                                )
                                val placeable = measurable.measure(unboundedConstraints)
                                val maxViewportHeightPx = threeLineViewportPx.roundToInt()
                                val viewportHeight = placeable.height.coerceAtMost(maxViewportHeightPx)
                                layout(placeable.width, viewportHeight) {
                                    val yOffset = if (placeable.height > maxViewportHeightPx) {
                                        -animatedScrollYState.value.roundToInt()
                                    } else {
                                        0
                                    }
                                    placeable.placeRelative(0, yOffset)
                                }
                            }
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .onSizeChanged { measuredSize ->
                                    if (measuredSize.height > 0 && measuredMainHeightPx != measuredSize.height) {
                                        measuredMainHeightPx = measuredSize.height
                                    }
                                }
                        ) {
                            if (currentLineObj != null && currentLineObj.hasWordTiming && currentLineObj.words.isNotEmpty() && lyricWordByWord) {
                                val onWordTopY: ((Int, Float) -> Unit)? = remember(isSuperLongLyric, wordTopYMap) {
                                    if (isSuperLongLyric) {
                                        { idx, topY -> wordTopYMap[idx] = topY }
                                    } else null
                                }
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
                                    dimColor = animatedDimLyricInk,
                                    spec = com.concept.music.ui.lyric.LyricMotionSpec.DEDICATED_PAGE,
                                    isSuperLongLyric = isSuperLongLyric,
                                    onWordTopY = onWordTopY,
                                    onActiveWordIndexChanged = if (isSuperLongLyric) {
                                        { idx ->
                                            if (activeWordIdxForScroll != idx) {
                                                activeWordIdxForScroll = idx
                                            }
                                        }
                                    } else null
                                )
                            } else {
                                Text(
                                    text = mainText,
                                    style = previewMainStyle.copy(
                                        color = if (currentLineObj != null) activePrimaryColor else animatedPrimaryInk
                                    ),
                                    maxLines = Int.MAX_VALUE,
                                    overflow = TextOverflow.Clip,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }

                    if (!isSuperLongLyric && subText.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = subText,
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = animatedSubLyricInk,
                                fontSize = if (isLargeScreen) 18.sp else 15.sp,
                                lineHeight = if (isLargeScreen) 24.sp else 21.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ImmersiveCometProgressSection(
    currentPositionMs: Long,
    durationMs: Long,
    positionProvider: () -> Long,
    isPlaying: Boolean,
    isRenderActive: Boolean,
    climaxStartMs: Long,
    climaxEndMs: Long,
    highlightClimaxRange: Boolean,
    useLightSurface: Boolean,
    trackBaseColor: Color,
    accentPrimary: Color,
    accentSecondary: Color,
    timeIdleColor: Color,
    scrubPillBgColor: Color,
    onSeekTo: (Long) -> Unit,
    onScrubPreviewMsChange: (Long?) -> Unit
) {
    val isLargeScreen = LocalConceptAdaptiveInfo.current.isLargeScreenDevice
    val isScreenVisible = rememberIsScreenActiveAndVisible()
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
    val fractionProvider: () -> Float = remember(isInteracting, dragFraction, durationMs) {
        {
            if (isInteracting) {
                dragFraction.coerceIn(0f, 1f)
            } else if (durationMs > 0L) {
                (sampledPositionMsState.longValue.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp)
    ) {
        CometTailProgressBar(
            fraction = if (isInteracting) dragFraction else 0f,
            fractionProvider = fractionProvider,
            isPlaying = isPlaying,
            isInteracting = isInteracting,
            currentTimeText = currentTimeText,
            totalTimeText = totalTimeText,
            climaxStartFrac = if (durationMs > 0L && climaxEndMs > climaxStartMs) {
                (climaxStartMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            } else 0f,
            climaxEndFrac = if (durationMs > 0L && climaxEndMs > climaxStartMs) {
                (climaxEndMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            } else 0f,
            highlightClimaxRange = highlightClimaxRange,
            accentPrimary = accentPrimary,
            accentSecondary = accentSecondary,
            animateEffect = isRenderActive,
            useLightSurface = useLightSurface,
            trackBaseColor = trackBaseColor,
            scrubPillBgColor = scrubPillBgColor,
            scrubPillTextColor = Color.White,
            onDragStart = { startFrac ->
                val clamped = startFrac.coerceIn(0f, 1f)
                isInteracting = true
                dragFraction = clamped
                latestOnScrubPreview((clamped * latestDurationMs).toLong())
            },
            onDrag = { newFrac ->
                val clamped = newFrac.coerceIn(0f, 1f)
                dragFraction = clamped
                latestOnScrubPreview((clamped * latestDurationMs).toLong())
            },
            onDragEnd = {
                val targetMs = (dragFraction * latestDurationMs).toLong().coerceIn(0L, latestDurationMs.coerceAtLeast(0L))
                settledTargetMs = targetMs
                settledTimestampMs = SystemClock.elapsedRealtime()
                sampledPositionMsState.longValue = targetMs
                latestOnSeekTo(targetMs)
                isInteracting = false
                latestOnScrubPreview(null)
            },
            onDragCancel = {
                isInteracting = false
                latestOnScrubPreview(null)
            }
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = currentTimeText,
                style = MaterialTheme.typography.bodySmall.copy(
                    color = if (isInteracting) accentPrimary else timeIdleColor,
                    fontSize = if (isLargeScreen) 13.5.sp else 11.5.sp,
                    fontWeight = if (isInteracting) FontWeight.Bold else FontWeight.Medium,
                    fontFeatureSettings = "tnum"
                )
            )
            Text(
                text = totalTimeText,
                style = MaterialTheme.typography.bodySmall.copy(
                    color = timeIdleColor,
                    fontSize = if (isLargeScreen) 13.5.sp else 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    fontFeatureSettings = "tnum"
                )
            )
        }
    }
}
