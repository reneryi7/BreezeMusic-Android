package com.concept.music.ui.components

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.view.OrientationEventListener
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.Song
import com.concept.music.data.model.SongDetailInfo
import com.concept.music.service.AudioEffectManager
import com.concept.music.service.SystemLyricBridge
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.SystemBarAppearanceEffect
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.rememberIsScreenActiveAndVisible
import com.concept.music.ui.theme.readableOnDarkSurface
import com.concept.music.ui.theme.rememberOklabAnimatedColorState
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.viewmodel.CoverStyle
import com.concept.music.ui.viewmodel.LyricAlignment
import com.concept.music.ui.viewmodel.LyricHighlightTheme
import com.concept.music.ui.viewmodel.PlayMode
import com.concept.music.ui.viewmodel.PlayerBackgroundStyle
import com.concept.music.ui.viewmodel.SavedPlayQueue
import com.concept.music.ui.viewmodel.normalizeLandscapeCoverStyle
import com.concept.music.ui.viewmodel.resolveNowPlayingActiveBackground
import androidx.compose.ui.platform.LocalConfiguration
import android.provider.Settings
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs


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
internal fun formatPlayerCommentCount(count: Int): String {
    return when {
        count <= 0 -> ""
        count < 1_000 -> count.toString()
        count < 10_000 -> String.format(Locale.US, "%.1fk", count / 1000.0)
        else -> String.format(Locale.US, "%.1fw", count / 10000.0)
    }
}

/**
 * 智能识别当前播放歌曲是否应展示「译」（外语翻译）按钮：
 * 1. 歌词本身必须包含有效翻译内容；
 * 2. 仅对中文歌以外的外语歌曲（日、韩、英、俄、泰、法等）显示，纯中文歌与粤语歌均不显示翻译按钮。
 */
internal fun shouldShowTranslationButton(song: Song, lyricData: LyricData): Boolean {
    val lines = lyricData.lines
    if (lines.isEmpty() || (song.id.isEmpty() && song.title.isEmpty())) return false
    val hasAnyTranslation = lyricData.hasTranslation || lines.any { !it.translation.isNullOrBlank() }
    if (!hasAnyTranslation) return false

    var cjkCount = 0
    var kanaHangulCount = 0
    var latinCount = 0
    var otherForeignCount = 0
    lines.take(35).forEach { line ->
        val txt = line.text
        for (ch in txt) {
            when (ch.code) {
                in 0x3040..0x30FF, in 0x31F0..0x31FF, in 0xAC00..0xD7AF, in 0x1100..0x11FF -> kanaHangulCount++
                in 0x4E00..0x9FFF -> cjkCount++
                in 'a'.code..'z'.code, in 'A'.code..'Z'.code -> latinCount++
                in 0x0400..0x04FF, in 0x0E00..0x0E7F -> otherForeignCount++
            }
        }
    }
    if (kanaHangulCount > 2 || otherForeignCount > 2) return true
    if (latinCount > cjkCount * 2 && latinCount > 12) return true
    return false
}

/**
 * 智能识别当前播放歌曲是否应展示「音」（音译注音）按钮：
 * 只要歌词中包含非空的音译注音层（如日语罗马音、韩语音译、粤语粤拼等），即在歌词页显示「音」按钮。
 */
internal fun shouldShowPhoneticButton(song: Song, lyricData: LyricData): Boolean {
    val lines = lyricData.lines
    if (lines.isEmpty() || (song.id.isEmpty() && song.title.isEmpty())) return false
    return lyricData.hasPhonetic || lines.any { !it.phonetic.isNullOrBlank() }
}

/**
 * 检查手机系统「自动旋转 (Auto-Rotate)」开关是否开启
 */
internal fun isSystemAutoRotateEnabled(context: Context): Boolean {
    return runCatching {
        Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1
    }.getOrDefault(false)
}

/**
 * 检查用户是否开启封面播放页横放自动进入横屏播放开关（OrientationEventListener 无需 ACTIVITY_RECOGNITION 权限）
 */
internal fun hasDeviceMotionOrientationPermission(appToggleEnabled: Boolean): Boolean {
    return appToggleEnabled &&
        com.concept.music.service.AppPermissionManager.isPermissionEnabled(
            com.concept.music.service.AppPermissionType.MOTION_ORIENTATION
        )
}

internal const val LYRIC_POSTER_ENTER_OPAQUE_DELAY_MS = 220L
internal const val LYRIC_POSTER_ENTER_OPAQUE_REDUCED_MOTION_DELAY_MS = 110L

/**
 * 判定播放页内部弹层当前是否真正完全不透明遮蔽整个播放舞台（用于门控 0 FPS 后台停帧与屏幕常亮释放）：
 * - 仅当全屏原生弹窗（回退音效页 / 高清封面预览）开启，或**手机端**全屏歌词海报已完成淡入完全遮蔽且尚未开始退场时返回 `true`；
 * - 歌词海报入场淡入期、点击关闭/系统返回触发 `onDismissStart` 退场首帧起（避免 `ConceptAnimatedOverlaySheet`
 *   约 475ms 弹簧尾帧期间导致黑胶与圆角封面在退场后明显定格），以及平板端居中浮窗形态均返回 `false`，
 *   确保退出歌词海报时与退出评论/音效页一样呈现丝滑不停转的封面旋转动画。
 */
internal fun shouldInnerOverlaySuspendPlayerRender(
    showAudioEffectScreen: Boolean,
    showCoverPreviewDialog: Boolean,
    showLyricPosterDialog: Boolean,
    isLyricPosterDismissing: Boolean,
    isLyricPosterOpaqueCovered: Boolean,
    isLargeScreen: Boolean
): Boolean {
    if (showAudioEffectScreen || showCoverPreviewDialog) return true
    return showLyricPosterDialog &&
        !isLargeScreen &&
        !isLyricPosterDismissing &&
        isLyricPosterOpaqueCovered
}

/**
 * 全播放页（竖屏封面页 + 歌词页 + 横屏页）播放中屏幕常亮判定：
 * 仅在播放页真实前台无遮挡可见、用户开启常亮且音频正在播放时保持常亮；
 * 暂停、打开评论/蝰蛇音效等全屏覆盖页或收起播放页后立即释放常亮。
 */
internal fun shouldKeepNowPlayingScreenOn(
    isVisibleOnScreen: Boolean,
    lyricKeepScreenOn: Boolean,
    isPlaying: Boolean,
    hasInnerAudioEffectOverlay: Boolean = false
): Boolean = isVisibleOnScreen && !hasInnerAudioEffectOverlay && lyricKeepScreenOn && isPlaying


// NowPlayingSelectableBackground 已迁移重构为独立无限演化低功耗引擎：NowPlayingAmbientBackgroundEngine.kt

@Composable
internal fun IsolatedNowPlayingBackgroundHost(
    coverUrl: String,
    songKey: String,
    backgroundStyle: PlayerBackgroundStyle,
    isPlaying: Boolean,
    showLyricView: Boolean,
    dimAlpha: Float,
    targetMeshPrimary: Color,
    targetMeshSecondary: Color,
    targetMeshTertiary: Color,
    targetAccentPrimary: Color,
    targetAccentSecondary: Color,
    targetAccentTertiary: Color,
    focalNormCenterProvider: () -> Offset?,
    renderActive: Boolean
) {
    // 全部 4 种背景模式（封面虚化 / 流体极光 / 律动光晕 / 暗夜星尘）统一在引擎 Draw-Phase 内执行 680ms 双槽 OKLab 溶色：
    // 直接透传离散目标 6 色，切歌与开关「智能取色」全程 0 次背景宿主中间态重组。
    NowPlayingSelectableBackground(
        coverUrl = coverUrl,
        backgroundStyle = backgroundStyle,
        isPlaying = isPlaying,
        showLyricView = showLyricView,
        dimAlpha = dimAlpha,
        meshColorPrimary = targetMeshPrimary,
        meshColorSecondary = targetMeshSecondary,
        meshColorTertiary = targetMeshTertiary,
        accentPrimary = targetAccentPrimary,
        accentSecondary = targetAccentSecondary,
        accentTertiary = targetAccentTertiary,
        renderActive = renderActive,
        songKey = songKey,
        focalNormCenterProvider = focalNormCenterProvider
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RedesignedTopHeaderBar(
    title: String,
    artist: String,
    qualityLabel: String,
    isLyricPage: Boolean,
    isRenderActive: Boolean = true,
    accentPrimary: Color = ConceptPrimary,
    accentSecondary: Color = ConceptCyanAccent,
    climaxModeEnabled: Boolean,
    climaxUnlocked: Boolean,
    sleepActive: Boolean,
    sleepRemainingSec: Long,
    onBackOrDismiss: () -> Unit,
    onQualityClick: () -> Unit,
    onUnlockFullTrack: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onOpenCarControl: (() -> Unit)? = null,
    onOpenUsbControl: (() -> Unit)? = null,
    onShareClick: () -> Unit = {}
) {
    val context = LocalContext.current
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
    val showUsbExclusiveCapsule = !showCarCapsule &&
        usbTopBar.shouldShowCapsule
    var outputRouteLabel by remember(isEn) { mutableStateOf(detectAudioOutputRouteLabel(context, isEn)) }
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
    val isGoldQuality = qualityLabel.startsWith("Hi-Res", ignoreCase = true)
    val readableTopAccent = remember(accentPrimary) { accentPrimary.readableOnDarkSurface(0.46f) }
    val readableTopSecondary = remember(accentSecondary) { accentSecondary.readableOnDarkSurface(0.50f) }
    val isLargeScreen = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current.isLargeScreenDevice
    val configuration = LocalConfiguration.current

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
                onClick = onBackOrDismiss,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .size(44.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "返回",
                    tint = Color.White.copy(alpha = 0.90f),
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
                    label = "headerSongTitleTransition",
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
                                    color = Color.White,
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
                    tint = Color.White.copy(alpha = 0.88f),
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
            label = "headerSongArtistTransition"
        ) { displayArtist ->
            Text(
                text = displayArtist,
                style = MaterialTheme.typography.bodyMedium.copy(
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = if (isLargeScreen) 15.5.sp else 13.sp,
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 40.dp)
            )
        }

        AnimatedVisibility(
            visible = !isLyricPage,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(150))
        ) {
            Row(
                modifier = Modifier.padding(top = if (isLargeScreen) 5.dp else 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (showCarCapsule) {
                    Surface(
                        shape = RoundedCornerShape(if (isLargeScreen) 10.dp else 8.dp),
                        color = readableTopSecondary.copy(alpha = 0.20f),
                        modifier = Modifier.softCardClickable(
                            shape = RoundedCornerShape(if (isLargeScreen) 10.dp else 8.dp),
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
                                tint = readableTopSecondary,
                                modifier = Modifier.size(if (isLargeScreen) 13.5.dp else 11.5.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "车载 · ${carState.cabinAcousticMode.shortBadge}",
                                color = readableTopSecondary,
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
                        usbTopBar.isWaitingOrDeniedUsbPermission && !isHardwareExclusive -> com.concept.music.ui.theme.ConceptAmberAccent
                        isBitPerfect -> com.concept.music.ui.theme.ConceptMintAccent
                        else -> readableTopSecondary
                    }
                    val usbCapsuleText = usbTopBar.capsuleText
                    Box(
                        modifier = Modifier
                            .softCardClickable(
                                shape = RoundedCornerShape(if (isLargeScreen) 10.dp else 8.dp),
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
                            shape = RoundedCornerShape(if (isLargeScreen) 10.dp else 8.dp),
                            color = usbTint.copy(alpha = 0.18f)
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
                        shape = RoundedCornerShape(if (isLargeScreen) 10.dp else 8.dp),
                        color = Color.White.copy(alpha = 0.07f)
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
                                tint = Color.White.copy(alpha = 0.66f),
                                modifier = Modifier.size(if (isLargeScreen) 13.5.dp else 11.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = outputRouteLabel,
                                color = Color.White.copy(alpha = 0.72f),
                                fontSize = if (isLargeScreen) 12.sp else 10.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Surface(
                    shape = RoundedCornerShape(if (isLargeScreen) 10.dp else 8.dp),
                    color = if (isGoldQuality) VipGold.copy(alpha = 0.18f) else readableTopAccent.copy(alpha = 0.20f),
                    modifier = Modifier.softCardClickable(
                        shape = RoundedCornerShape(if (isLargeScreen) 10.dp else 8.dp),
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
                            color = if (isGoldQuality) VipGold else readableTopAccent,
                            fontSize = if (isLargeScreen) 12.sp else 10.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Spacer(modifier = Modifier.width(2.dp))
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "切换音质",
                            tint = if (isGoldQuality) VipGold else readableTopAccent,
                            modifier = Modifier.size(if (isLargeScreen) 13.5.dp else 11.dp)
                        )
                    }
                }

                if (climaxModeEnabled && !climaxUnlocked) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = VipGold.copy(alpha = 0.20f),
                        modifier = Modifier.softCardClickable(
                            shape = RoundedCornerShape(8.dp),
                            onClick = onUnlockFullTrack
                        )
                    ) {
                        Text(
                            text = com.concept.music.util.breezeText("副歌速刷 · 听整首", "Chorus · Full"),
                            color = VipGold,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                } else if (sleepActive) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = readableTopAccent.copy(alpha = 0.20f),
                        modifier = Modifier.softCardClickable(
                            shape = RoundedCornerShape(8.dp),
                            onClick = onOpenSleepTimer
                        )
                    ) {
                        Text(
                            text = if (sleepRemainingSec > 0L) {
                                com.concept.music.util.breezeText(
                                    "定时 ${formatDuration(sleepRemainingSec * 1000L)}",
                                    formatDuration(sleepRemainingSec * 1000L)
                                )
                            } else {
                                com.concept.music.util.breezeText("播完本首停", "End of track")
                            },
                            color = readableTopAccent,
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
}

@Composable
internal fun NowPlayingAccentColorScope(content: @Composable () -> Unit) {
    content()
}
