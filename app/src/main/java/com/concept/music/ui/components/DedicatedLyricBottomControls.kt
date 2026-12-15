package com.concept.music.ui.components

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.ui.theme.readableOnDarkSurface
import com.concept.music.ui.theme.softClickable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * 歌词页右侧悬浮无边框磨砂胶囊按钮（已彻底移除 `.border(...)` 边框线，采用柔和磨砂填充）
 */
@Composable
internal fun LyricRightDockGlassButton(
    active: Boolean,
    activeColor: Color,
    buttonSize: androidx.compose.ui.unit.Dp = 42.dp,
    onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit
) {
    val bgColor by animateColorAsState(
        targetValue = if (active) activeColor.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.11f),
        animationSpec = tween(200),
        label = "lyricDockGlassBg"
    )
    Surface(
        shape = RoundedCornerShape(if (buttonSize >= 46.dp) 18.dp else 16.dp),
        color = bgColor,
        contentColor = Color.White,
        modifier = Modifier
            .size(buttonSize)
            .softClickable(
                pressScale = 0.86f,
                onClick = onClick
            )
    ) {
        Box(
            contentAlignment = Alignment.Center,
            content = content
        )
    }
}

/**
 * 零死区无极丝滑水平进度手势引擎 (Zero-Slop Stepless Scrubbing Gesture):
 * - 使用单一 pointerInput(awaitEachGesture) 统一处理点按直达与水平无极微调滑动，消除双 pointerInput 竞争；
 * - 按下瞬间 (awaitFirstDown) 立即进入交互态，绕过系统 18px touchSlop 死区，实现 120Hz 亚像素跟手滑动。
 */
@Composable
internal fun Modifier.steplessHorizontalScrubGesture(
    onScrubStart: (Float) -> Unit,
    onScrubMove: (Float) -> Unit,
    onScrubEnd: () -> Unit,
    onScrubCancel: () -> Unit
): Modifier {
    val latestOnScrubStart by rememberUpdatedState(onScrubStart)
    val latestOnScrubMove by rememberUpdatedState(onScrubMove)
    val latestOnScrubEnd by rememberUpdatedState(onScrubEnd)
    val latestOnScrubCancel by rememberUpdatedState(onScrubCancel)
    return this.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            down.consume()
            val widthPx = size.width.toFloat().coerceAtLeast(1f)
            val initialFraction = (down.position.x / widthPx).coerceIn(0f, 1f)
            latestOnScrubStart(initialFraction)

            var pointerId = down.id
            var finishedNormally = false
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == pointerId }
                    ?: event.changes.firstOrNull()
                    ?: break
                pointerId = change.id
                if (!change.pressed) {
                    change.consume()
                    finishedNormally = true
                    break
                }
                val nextFraction = (change.position.x / widthPx).coerceIn(0f, 1f)
                change.consume()
                latestOnScrubMove(nextFraction)
            }
            if (finishedNormally) {
                latestOnScrubEnd()
            } else {
                latestOnScrubCancel()
            }
        }
    }
}

/**
 * 歌词页专属底部极简控播栏（已去除播放按钮的 `.border(...)` 边框线，并采用圆润饱满自定义播放/暂停矢量图形）
 */
@Composable
internal fun LyricPageMinimalBottomBar(
    currentPositionMs: Long,
    positionProvider: () -> Long = { currentPositionMs },
    durationMs: Long,
    isPlaying: Boolean,
    isRenderActive: Boolean = true,
    accentColor: Color,
    onTogglePlay: () -> Unit,
    onSeekTo: (Long) -> Unit
) {
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    val latestDurationMs by rememberUpdatedState(durationMs)
    val latestOnSeekTo by rememberUpdatedState(onSeekTo)
    var settledSeekTargetMs by remember { mutableLongStateOf(-1L) }
    var settledSeekTimestampMs by remember { mutableLongStateOf(0L) }

    fun sampleWithSeekHold(): Long {
        val rawPos = positionProvider()
        val nowElapsed = android.os.SystemClock.elapsedRealtime()
        return if (settledSeekTargetMs >= 0L && nowElapsed - settledSeekTimestampMs in 0L..550L) {
            if (kotlin.math.abs(rawPos - settledSeekTargetMs) <= 800L) {
                settledSeekTargetMs = -1L
                rawPos
            } else {
                settledSeekTargetMs
            }
        } else {
            settledSeekTargetMs = -1L
            rawPos
        }
    }

    val sampledPositionMsState = remember { mutableLongStateOf(sampleWithSeekHold()) }

    LaunchedEffect(currentPositionMs) {
        if (!isDragging && !(isPlaying && isRenderActive)) {
            sampledPositionMsState.longValue = sampleWithSeekHold()
        }
    }
    val isScreenVisible = com.concept.music.ui.theme.rememberIsScreenActiveAndVisible()
    LaunchedEffect(isPlaying, isScreenVisible, isRenderActive, isDragging, positionProvider) {
        if (isPlaying && isScreenVisible && isRenderActive && !isDragging) {
            while (isActive) {
                sampledPositionMsState.longValue = sampleWithSeekHold()
                kotlinx.coroutines.delay(66L)
            }
        } else if (!isDragging) {
            sampledPositionMsState.longValue = sampleWithSeekHold()
        }
    }

    val displayTimeSecState = remember(durationMs) {
        derivedStateOf {
            val ms = if (isDragging) (dragFraction * durationMs).toLong() else sampledPositionMsState.longValue
            ms.coerceAtLeast(0L) / 1000L
        }
    }
    val activeTrackNativeCache = remember(accentColor) {
        val shader = android.graphics.LinearGradient(
            0f,
            0f,
            1f,
            0f,
            intArrayOf(
                accentColor.copy(alpha = 0.45f).toArgb(),
                accentColor.toArgb(),
                android.graphics.Color.WHITE
            ),
            null,
            android.graphics.Shader.TileMode.CLAMP
        )
        val matrix = android.graphics.Matrix()
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.FILL
            this.shader = shader
        }
        Triple(shader, matrix, paint)
    }
    val activeTrackRect = remember { android.graphics.RectF() }

    val railHeightDp by animateDpAsState(
        targetValue = if (isDragging) 7.dp else 3.5.dp,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
        label = "lyricSilkRailHeight"
    )
    val cursorWidthDp by animateDpAsState(
        targetValue = if (isDragging) 14.dp else 9.dp,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
        label = "lyricSilkCursorW"
    )
    val cursorHeightDp by animateDpAsState(
        targetValue = if (isDragging) 9.dp else 5.dp,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
        label = "lyricSilkCursorH"
    )
    val morphProgress by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium),
        label = "lyricBarPlayPauseMorph"
    )

    val isLargeScreen = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current.isLargeScreenDevice
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 左侧：无边框柔光圆润播放/暂停按钮（彻底移除 border 线条）
        Surface(
            shape = CircleShape,
            color = accentColor.copy(alpha = 0.26f),
            contentColor = Color.White,
            modifier = Modifier
                .size(if (isLargeScreen) 52.dp else 46.dp)
                .softClickable(
                    pressScale = 0.86f,
                    onClick = onTogglePlay
                )
        ) {
            Box(contentAlignment = Alignment.Center) {
                val safeMorph = morphProgress.coerceIn(0f, 1f)
                Canvas(
                    modifier = Modifier
                        .size(if (isLargeScreen) 23.dp else 20.dp)
                        .graphicsLayer {
                            val bounce = (1f - 0.08f * sin(safeMorph * PI.toFloat())).coerceIn(0.88f, 1.10f)
                            scaleX = bounce
                            scaleY = bounce
                        }
                ) {
                    drawContinuousPlayPauseMorph(
                        morphProgress = safeMorph,
                        color = Color.White
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(14.dp))

        Column(
            modifier = Modifier.weight(1f)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                LyricBarSecondsTimeLabel(
                    secondsState = displayTimeSecState,
                    color = if (isDragging) accentColor.readableOnDarkSurface(0.46f) else Color.White.copy(alpha = 0.56f),
                    fontWeight = if (isDragging) FontWeight.Bold else FontWeight.Medium
                )
                Text(
                    text = formatDuration(durationMs),
                    color = Color.White.copy(alpha = 0.42f),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
                )
            }

            val lyricScrubHaptic = androidx.compose.ui.platform.LocalHapticFeedback.current
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(26.dp)
                    .steplessHorizontalScrubGesture(
                        onScrubStart = { startF ->
                            lyricScrubHaptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                            isDragging = true
                            dragFraction = startF
                        },
                        onScrubMove = { moveF ->
                            dragFraction = moveF
                        },
                        onScrubEnd = {
                            val targetMs = (dragFraction * latestDurationMs).toLong().coerceIn(0L, latestDurationMs.coerceAtLeast(0L))
                            settledSeekTargetMs = targetMs
                            settledSeekTimestampMs = android.os.SystemClock.elapsedRealtime()
                            sampledPositionMsState.longValue = targetMs
                            latestOnSeekTo(targetMs)
                            isDragging = false
                        },
                        onScrubCancel = {
                            isDragging = false
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(18.dp)
                ) {
                    val w = size.width
                    val h = size.height
                    if (w <= 2f || h <= 2f) return@Canvas
                    val cy = h / 2f
                    val railH = railHeightDp.toPx().coerceIn(1f, h)
                    val r = CornerRadius(railH / 2f, railH / 2f)

                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.14f),
                        topLeft = Offset(0f, cy - railH / 2f),
                        size = Size(w, railH),
                        cornerRadius = r
                    )

                    val effectiveFraction = if (isDragging) {
                        dragFraction
                    } else if (durationMs > 0L) {
                        (sampledPositionMsState.longValue.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    val activeW = (w * effectiveFraction.coerceIn(0f, 1f)).coerceIn(0f, w)
                    if (activeW > 1f) {
                        val (shader, matrix, paint) = activeTrackNativeCache
                        matrix.setScale(activeW.coerceAtLeast(1f), 1f)
                        shader.setLocalMatrix(matrix)
                        val radiusPx = railH / 2f
                        activeTrackRect.set(0f, cy - radiusPx, activeW, cy + radiusPx)
                        drawContext.canvas.nativeCanvas.drawRoundRect(
                            activeTrackRect,
                            radiusPx,
                            radiusPx,
                            paint
                        )
                    }

                    val cursorW = cursorWidthDp.toPx()
                    val cursorH = cursorHeightDp.toPx()
                    val cursorLeft = (activeW - cursorW / 2f).coerceIn(0f, (w - cursorW).coerceAtLeast(0f))
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(cursorLeft, cy - cursorH / 2f),
                        size = Size(cursorW, cursorH),
                        cornerRadius = CornerRadius(cursorH / 2f, cursorH / 2f)
                    )
                }
            }
        }
    }
}

@Composable
private fun LyricBarSecondsTimeLabel(
    secondsState: State<Long>,
    color: Color,
    fontWeight: FontWeight
) {
    val sec = secondsState.value
    Text(
        text = formatDuration(sec * 1000L),
        color = color,
        fontSize = 10.5.sp,
        fontWeight = fontWeight,
        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
    )
}

internal fun formatDuration(ms: Long): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
}

internal fun detectAudioOutputRouteLabel(
    context: Context,
    isEnglish: Boolean = com.concept.music.util.AppLanguageManager.isEnglishUi(context)
): String {
    val defaultSpeaker = if (isEnglish) "Speaker" else "立体声扬声器"
    return runCatching {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return if (isEnglish) "Speaker" else "内置扬声器"
        val devices = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val bt = devices.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
        }
        val usb = devices.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_USB_HEADSET || it.type == AudioDeviceInfo.TYPE_USB_DEVICE
        }
        val wired = devices.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES || it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET
        }
        when {
            bt != null -> {
                val name = bt.productName?.toString()?.takeIf { it.isNotBlank() }
                    ?: if (isEnglish) "Bluetooth" else "蓝牙音频"
                if (isEnglish) "BT · ${name.take(12)}" else "蓝牙 · ${name.take(12)}"
            }
            usb != null -> if (isEnglish) "USB DAC" else "USB DAC · 高解析独占"
            wired != null -> if (isEnglish) "Headphones" else "Hi-Fi 有线耳机"
            else -> defaultSpeaker
        }
    }.getOrDefault(defaultSpeaker)
}

internal fun isHeadphoneOutputRouteLabel(label: String): Boolean {
    return label.contains("蓝牙") ||
        label.contains("耳机") ||
        label.startsWith("BT") ||
        label.contains("Headphones", ignoreCase = true)
}

internal fun formatDisplayQualityLabel(rawLabel: String, isEnglish: Boolean): String {
    if (!isEnglish) return rawLabel
    val trimmed = rawLabel.trim()
    val previewSuffix = if (trimmed.contains("试听")) " (Preview)" else ""
    return when {
        trimmed.contains("Hi-Res", ignoreCase = true) || trimmed.contains("母带") -> "Hi-Res$previewSuffix"
        trimmed.contains("无损") || trimmed.contains("FLAC", ignoreCase = true) || trimmed.contains("SQ", ignoreCase = true) ->
            "Lossless$previewSuffix"
        trimmed.contains("高品") || trimmed.contains("320") || trimmed.contains("HQ", ignoreCase = true) ->
            "High 320K$previewSuffix"
        trimmed.contains("标准") || trimmed.contains("128") ->
            "Standard$previewSuffix"
        trimmed.contains("本地") -> "Local"
        else -> trimmed
    }
}
