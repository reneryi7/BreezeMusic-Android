package com.concept.music.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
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
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.perceptualLuminance
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.PlayMode
import androidx.compose.ui.graphics.lerp
import kotlin.math.min
import kotlinx.coroutines.launch
import kotlin.math.PI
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
@Composable
internal fun RedesignedCommentCountButton(
    commentCount: Int,
    accentColor: Color,
    inkColor: Color = Color.White.copy(alpha = 0.90f),
    badgeBgColor: Color? = null,
    badgeTextColor: Color = Color.White,
    onClick: () -> Unit
) {
    val countText = formatPlayerCommentCount(commentCount)
    val isLargeScreen = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current.isLargeScreenDevice
    Box(
        modifier = Modifier
            .height(if (isLargeScreen) 54.dp else 44.dp)
            .widthIn(min = if (isLargeScreen) 64.dp else 52.dp)
            .softClickable(
                pressScale = 0.86f,
                pressAlpha = 0.78f,
                onClick = onClick
            )
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        // 气泡主图标偏左下放置，为右上角数字角标留出独立无遮挡空间
        Canvas(
            modifier = Modifier
                .size(if (isLargeScreen) 28.dp else 23.dp)
                .align(if (countText.isNotEmpty()) Alignment.CenterStart else Alignment.Center)
                .offset(y = if (countText.isNotEmpty()) 2.dp else 0.dp)
        ) {
            val w = size.width
            val h = size.height
            val stroke = (if (isLargeScreen) 2.4.dp else 2.1.dp).toPx()
            val c = inkColor
            val bubblePath = Path().apply {
                moveTo(w * 0.20f, h * 0.22f)
                lineTo(w * 0.80f, h * 0.22f)
                quadraticBezierTo(w * 0.90f, h * 0.22f, w * 0.90f, h * 0.36f)
                lineTo(w * 0.90f, h * 0.65f)
                quadraticBezierTo(w * 0.90f, h * 0.77f, w * 0.78f, h * 0.77f)
                lineTo(w * 0.44f, h * 0.77f)
                lineTo(w * 0.24f, h * 0.91f)
                lineTo(w * 0.26f, h * 0.77f)
                lineTo(w * 0.20f, h * 0.77f)
                quadraticBezierTo(w * 0.10f, h * 0.77f, w * 0.10f, h * 0.65f)
                lineTo(w * 0.10f, h * 0.36f)
                quadraticBezierTo(w * 0.10f, h * 0.22f, w * 0.20f, h * 0.22f)
                close()
            }
            drawPath(
                path = bubblePath,
                color = c,
                style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            val dotR = (if (isLargeScreen) 1.8.dp else 1.5.dp).toPx()
            drawCircle(accentColor, radius = dotR, center = Offset(w * 0.36f, h * 0.49f))
            drawCircle(c, radius = dotR, center = Offset(w * 0.50f, h * 0.49f))
            drawCircle(c, radius = dotR, center = Offset(w * 0.64f, h * 0.49f))
        }

        // 右上角悬浮无遮挡角标（不遮盖评论气泡主体，也不被父容器裁切）
        if (countText.isNotEmpty()) {
            Surface(
                shape = RoundedCornerShape(if (isLargeScreen) 8.dp else 7.dp),
                color = badgeBgColor ?: accentColor.copy(alpha = 0.24f),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = if (isLargeScreen) 21.dp else 17.dp, top = 2.dp)
            ) {
                Text(
                    text = countText,
                    color = badgeTextColor,
                    fontSize = if (isLargeScreen) 10.5.sp else 9.sp,
                    lineHeight = if (isLargeScreen) 12.sp else 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp)
                )
            }
        }
    }
}

@Composable
internal fun PlayerActionIconButton(
    onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit
) {
    val isLargeScreen = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current.isLargeScreenDevice
    Box(
        modifier = Modifier
            .size(if (isLargeScreen) 54.dp else 44.dp)
            .clip(CircleShape)
            .softClickable(
                pressScale = 0.85f,
                pressAlpha = 0.78f,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center,
        content = content
    )
}

private class CometTailNativeRenderCache {
    companion object {
        // 6-bit RGB 量化步长 + ~30Hz (33ms) 节流：在 480ms 切歌溶色期内保持肉眼无感平滑，同时将 5 个 JNI Shader 分配次数削减 75%+，
        // 复用 Matrix / RectF / 双 Path / 5 Paint 零每帧销毁重建，并在色变稳定后精确落位最终目标色。
        private const val RGB_QUANTIZE_MASK: Int = 0xFFFCFCFC.toInt()
        private const val MIN_SHADER_UPDATE_INTERVAL_NANOS: Long = 33_000_000L
    }

    val matrix = android.graphics.Matrix()
    val rectF = android.graphics.RectF()
    val outerPath = android.graphics.Path()
    val innerPath = android.graphics.Path()

    val progressPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
    }
    val outerTailPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
    }
    val innerTailPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
    }
    val headHaloPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
    }
    val headCorePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.FILL
    }

    var progressShader: android.graphics.LinearGradient? = null
        private set
    var outerTailShader: android.graphics.LinearGradient? = null
        private set
    var innerTailShader: android.graphics.LinearGradient? = null
        private set
    var headHaloShader: android.graphics.RadialGradient? = null
        private set
    var headCoreShader: android.graphics.RadialGradient? = null
        private set

    private var initialized: Boolean = false
    private var lastUseLightSurface: Boolean = false
    private var lastPrimaryExactArgb: Int = 0
    private var lastSecondaryExactArgb: Int = 0
    private var lastPrimaryQuantArgb: Int = 0
    private var lastSecondaryQuantArgb: Int = 0
    private var lastShaderUpdateNanos: Long = 0L

    fun needsExactColorSync(
        accentPrimary: Color,
        accentSecondary: Color,
        useLightSurface: Boolean
    ): Boolean {
        if (!initialized) return false
        return lastUseLightSurface != useLightSurface ||
            lastPrimaryExactArgb != accentPrimary.toArgb() ||
            lastSecondaryExactArgb != accentSecondary.toArgb()
    }

    fun ensureShaders(
        accentPrimary: Color,
        accentSecondary: Color,
        useLightSurface: Boolean,
        forceExact: Boolean = false
    ) {
        val pExact = accentPrimary.toArgb()
        val sExact = accentSecondary.toArgb()
        if (initialized &&
            lastUseLightSurface == useLightSurface &&
            lastPrimaryExactArgb == pExact &&
            lastSecondaryExactArgb == sExact
        ) {
            return
        }
        val pQuant = pExact and RGB_QUANTIZE_MASK
        val sQuant = sExact and RGB_QUANTIZE_MASK
        val nowNanos = System.nanoTime()
        if (!forceExact && initialized && lastUseLightSurface == useLightSurface) {
            if (pQuant == lastPrimaryQuantArgb && sQuant == lastSecondaryQuantArgb) {
                return
            }
            if ((nowNanos - lastShaderUpdateNanos) < MIN_SHADER_UPDATE_INTERVAL_NANOS) {
                return
            }
        }

        initialized = true
        lastUseLightSurface = useLightSurface
        lastPrimaryExactArgb = pExact
        lastSecondaryExactArgb = sExact
        lastPrimaryQuantArgb = pQuant
        lastSecondaryQuantArgb = sQuant
        lastShaderUpdateNanos = nowNanos

        val tailTipHighlight = if (useLightSurface) {
            lerp(accentSecondary, Color.White, 0.36f)
        } else {
            Color.White
        }
        val headCoreOuter = if (useLightSurface) {
            accentPrimary
        } else {
            lerp(accentSecondary, Color.White, 0.65f)
        }
        val progressColors = if (useLightSurface) {
            intArrayOf(
                accentPrimary.copy(alpha = 0.62f).toArgb(),
                accentPrimary.copy(alpha = 0.94f).toArgb(),
                lerp(accentPrimary, accentSecondary, 0.72f).toArgb()
            )
        } else {
            intArrayOf(
                accentPrimary.copy(alpha = 0.38f).toArgb(),
                accentPrimary.copy(alpha = 0.85f).toArgb(),
                lerp(accentPrimary, accentSecondary, 0.75f).toArgb()
            )
        }

        progressShader = android.graphics.LinearGradient(
            0f, 0f, 1f, 0f,
            progressColors,
            floatArrayOf(0f, 0.5f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        ).also { progressPaint.shader = it }

        outerTailShader = android.graphics.LinearGradient(
            0f, 0f, 1f, 0f,
            if (useLightSurface) {
                intArrayOf(
                    android.graphics.Color.TRANSPARENT,
                    accentPrimary.copy(alpha = 0.14f).toArgb(),
                    accentSecondary.copy(alpha = 0.32f).toArgb(),
                    accentPrimary.copy(alpha = 0.48f).toArgb(),
                    accentSecondary.copy(alpha = 0.24f).toArgb()
                )
            } else {
                intArrayOf(
                    android.graphics.Color.TRANSPARENT,
                    accentPrimary.copy(alpha = 0.12f).toArgb(),
                    accentSecondary.copy(alpha = 0.34f).toArgb(),
                    Color.White.copy(alpha = 0.46f).toArgb(),
                    Color.White.copy(alpha = 0.25f).toArgb()
                )
            },
            floatArrayOf(0.00f, 0.38f, 0.76f, 0.94f, 1.00f),
            android.graphics.Shader.TileMode.CLAMP
        ).also { outerTailPaint.shader = it }

        innerTailShader = android.graphics.LinearGradient(
            0f, 0f, 1f, 0f,
            if (useLightSurface) {
                intArrayOf(
                    android.graphics.Color.TRANSPARENT,
                    accentPrimary.copy(alpha = 0.42f).toArgb(),
                    accentPrimary.copy(alpha = 0.84f).toArgb(),
                    tailTipHighlight.toArgb()
                )
            } else {
                intArrayOf(
                    android.graphics.Color.TRANSPARENT,
                    accentPrimary.copy(alpha = 0.45f).toArgb(),
                    lerp(accentSecondary, Color.White, 0.55f).copy(alpha = 0.88f).toArgb(),
                    android.graphics.Color.WHITE
                )
            },
            floatArrayOf(0.00f, 0.42f, 0.82f, 1.00f),
            android.graphics.Shader.TileMode.CLAMP
        ).also { innerTailPaint.shader = it }

        headHaloShader = android.graphics.RadialGradient(
            0f, 0f, 1f,
            if (useLightSurface) {
                intArrayOf(
                    accentPrimary.copy(alpha = 0.78f).toArgb(),
                    accentPrimary.copy(alpha = 0.54f).toArgb(),
                    accentSecondary.copy(alpha = 0.34f).toArgb(),
                    accentPrimary.copy(alpha = 0.14f).toArgb(),
                    android.graphics.Color.TRANSPARENT
                )
            } else {
                intArrayOf(
                    android.graphics.Color.WHITE,
                    Color.White.copy(alpha = 0.92f).toArgb(),
                    lerp(accentSecondary, Color.White, 0.45f).copy(alpha = 0.58f).toArgb(),
                    accentPrimary.copy(alpha = 0.24f).toArgb(),
                    android.graphics.Color.TRANSPARENT
                )
            },
            floatArrayOf(0.00f, 0.26f, 0.52f, 0.78f, 1.00f),
            android.graphics.Shader.TileMode.CLAMP
        ).also { headHaloPaint.shader = it }

        headCoreShader = android.graphics.RadialGradient(
            0f, 0f, 1f,
            if (useLightSurface) {
                intArrayOf(
                    android.graphics.Color.WHITE,
                    lerp(accentPrimary, Color.White, 0.32f).toArgb(),
                    headCoreOuter.toArgb()
                )
            } else {
                intArrayOf(
                    android.graphics.Color.WHITE,
                    android.graphics.Color.WHITE,
                    headCoreOuter.toArgb()
                )
            },
            floatArrayOf(0f, 0.5f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        ).also { headCorePaint.shader = it }
    }
}

/**
 * 自然光学彗星拖尾进度条 (CometTailProgressBar):
 * - 彗星外层羽化光流与内层晶核光束均采用「前端半圆包络 (Rounded Teardrop Envelope)」平滑包裹圆点中心，
 *   使拖尾从圆核内部自然向后渐隐收拢，彻底消除原直径处的垂直切线。
 */
@Composable
internal fun CometTailProgressBar(
    fraction: Float,
    isPlaying: Boolean,
    isInteracting: Boolean,
    currentTimeText: String,
    totalTimeText: String,
    climaxStartFrac: Float,
    climaxEndFrac: Float,
    highlightClimaxRange: Boolean,
    accentPrimary: Color = ConceptPrimary,
    accentSecondary: Color = ConceptCyanAccent,
    compact: Boolean = false,
    animateEffect: Boolean = true,
    useLightSurface: Boolean = false,
    trackBaseColor: Color? = null,
    scrubPillBgColor: Color? = null,
    scrubPillTextColor: Color = Color.White,
    fractionProvider: (() -> Float)? = null,
    onDragStart: (Float) -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit = onDragEnd
) {
    val isScreenVisible = com.concept.music.ui.theme.rememberIsScreenActiveAndVisible()
    val isReducedMotion = com.concept.music.ui.theme.LocalReducedMotionEnabled.current
    val cometHaptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val shouldAnimateComet = isPlaying && animateEffect && isScreenVisible && !isReducedMotion
    val isLegacyGpu = android.os.Build.VERSION.SDK_INT <= 30
    val runCometInfiniteAnim = shouldAnimateComet
    val runStardustAnim = shouldAnimateComet && !isLegacyGpu
    val currentOnDragStart by rememberUpdatedState { frac: Float ->
        cometHaptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
        onDragStart(frac)
    }
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val currentOnDragCancel by rememberUpdatedState(onDragCancel)
    val trackHeightDpState = animateDpAsState(
        targetValue = if (compact) {
            if (isInteracting) 5.8.dp else 3.4.dp
        } else {
            if (isInteracting) 8.0.dp else 4.8.dp
        },
        animationSpec = spring(
            dampingRatio = 0.68f,
            stiffness = Spring.StiffnessMedium
        ),
        label = "cometTrackHeight"
    )
    val thumbScaleState = animateFloatAsState(
        targetValue = if (isInteracting) 1.32f else 1.0f,
        animationSpec = spring(
            dampingRatio = 0.65f,
            stiffness = Spring.StiffnessMedium
        ),
        label = "cometThumbScale"
    )

    // 120Hz 零重组优化：保持无限过渡状态为 State<Float>，仅在 Canvas Draw-Phase 内读取，并复用双 Path 零堆分配；
    // API <= 30 保留全速 60Hz 光晕呼吸脉冲（纯 drawCircle 零 JNI Shader 分配），仅跳过高开销星尘路径
    val cometPulseState: State<Float>
    val stardustPhaseState: State<Float>
    if (runCometInfiniteAnim) {
        val infiniteTransition = rememberInfiniteTransition(label = "cometOpticalFlow")
        cometPulseState = infiniteTransition.animateFloat(
            initialValue = 0.90f,
            targetValue = 1.12f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "cometBreath"
        )
        stardustPhaseState = if (runStardustAnim) {
            infiniteTransition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 1400, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart
                ),
                label = "stardustPhase"
            )
        } else {
            remember { mutableFloatStateOf(0f) }
        }
    } else {
        cometPulseState = remember { mutableFloatStateOf(1.0f) }
        stardustPhaseState = remember { mutableFloatStateOf(0f) }
    }
    // 持久复用 Matrix / RectF / 双 Path / 5 Paint，并将 Shader 刷新量化节流至 <=30Hz + 稳态精确回落，
    // 彻底消除 480ms 切歌溶色期内每帧销毁重建 5 个 JNI Shader + 2 个 Path 的分配风暴
    val cometNativeCache = remember { CometTailNativeRenderCache() }
    val shaderSyncRevision = remember { mutableIntStateOf(0) }
    val latestAccentPrimary by rememberUpdatedState(accentPrimary)
    val latestAccentSecondary by rememberUpdatedState(accentSecondary)
    val latestUseLightSurface by rememberUpdatedState(useLightSurface)
    val latestTrackBaseColor by rememberUpdatedState(trackBaseColor)
    if (!isLegacyGpu) {
        LaunchedEffect(accentPrimary, accentSecondary, useLightSurface) {
            kotlinx.coroutines.delay(48L)
            if (cometNativeCache.needsExactColorSync(accentPrimary, accentSecondary, useLightSurface)) {
                cometNativeCache.ensureShaders(
                    accentPrimary = accentPrimary,
                    accentSecondary = accentSecondary,
                    useLightSurface = useLightSurface,
                    forceExact = true
                )
                shaderSyncRevision.intValue++
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (compact) 22.dp else 40.dp)
            .steplessHorizontalScrubGesture(
                onScrubStart = { startF -> currentOnDragStart(startF) },
                onScrubMove = { moveF -> currentOnDrag(moveF) },
                onScrubEnd = { currentOnDragEnd() },
                onScrubCancel = { currentOnDragCancel() }
            ),
        contentAlignment = Alignment.Center
    ) {
        AnimatedVisibility(
            visible = isInteracting,
            enter = fadeIn(tween(120)) + scaleIn(initialScale = 0.85f),
            exit = fadeOut(tween(150)) + scaleOut(targetScale = 0.85f),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset(y = (-8).dp)
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = scrubPillBgColor ?: Color(0xE6141E30),
                contentColor = scrubPillTextColor
            ) {
                Text(
                    text = "$currentTimeText / $totalTimeText",
                    color = scrubPillTextColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                )
            }
        }

        val climaxTint = remember(useLightSurface) {
            if (useLightSurface) Color(0xFFD48806) else VipGold
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp)
                .height(if (compact) 18.dp else 32.dp)
        ) {
            @Suppress("UNUSED_VARIABLE")
            val syncRev = shaderSyncRevision.intValue
            val drawAccentPrimary = latestAccentPrimary
            val drawAccentSecondary = latestAccentSecondary
            val drawLightSurface = latestUseLightSurface

            val w = size.width
            val h = size.height
            if (w <= 2f || h <= 2f) return@Canvas
            val centerY = h / 2f
            val barH = trackHeightDpState.value.toPx().coerceIn(2f, h)
            val barRadius = CornerRadius(barH / 2f, barH / 2f)
            val topY = centerY - barH / 2f

            val resolvedTrackBg = latestTrackBaseColor?.let { base ->
                if (isInteracting) base.copy(alpha = (base.alpha * 1.45f).coerceAtMost(0.32f)) else base
            } ?: Color.White.copy(alpha = if (isInteracting) 0.22f else 0.15f)

            drawRoundRect(
                color = resolvedTrackBg,
                topLeft = Offset(0f, topY),
                size = Size(w, barH),
                cornerRadius = barRadius
            )

            if (climaxEndFrac > climaxStartFrac) {
                val cStart = (w * climaxStartFrac).coerceIn(0f, w)
                val cWidth = (w * (climaxEndFrac - climaxStartFrac)).coerceIn(4f, (w - cStart).coerceAtLeast(4f))
                if (highlightClimaxRange) {
                    drawRoundRect(
                        color = climaxTint.copy(alpha = 0.24f),
                        topLeft = Offset(cStart, centerY - barH * 1.10f),
                        size = Size(cWidth, barH * 2.20f),
                        cornerRadius = CornerRadius(barH, barH)
                    )
                }
                drawRoundRect(
                    color = climaxTint.copy(alpha = if (highlightClimaxRange) 0.86f else 0.52f),
                    topLeft = Offset(cStart, topY),
                    size = Size(cWidth, barH),
                    cornerRadius = barRadius
                )
            }

            val liveFraction = (fractionProvider?.invoke() ?: fraction).coerceIn(0f, 1f)
            val headX = (w * liveFraction).coerceIn(0f, w)
            val headCenter = Offset(headX, centerY)
            val currentThumbScale = thumbScaleState.value
            val thumbRadius = (if (compact) 3.8.dp else 5.0.dp).toPx() * currentThumbScale

            if (isLegacyGpu) {
                if (headX > 1f) {
                    val legacyProgressBrush = Brush.horizontalGradient(
                        colors = if (drawLightSurface) {
                            listOf(
                                drawAccentPrimary.copy(alpha = 0.62f),
                                drawAccentPrimary.copy(alpha = 0.94f),
                                lerp(drawAccentPrimary, drawAccentSecondary, 0.72f)
                            )
                        } else {
                            listOf(
                                drawAccentPrimary.copy(alpha = 0.38f),
                                drawAccentPrimary.copy(alpha = 0.85f),
                                lerp(drawAccentPrimary, drawAccentSecondary, 0.75f)
                            )
                        }
                    )
                    drawRoundRect(
                        brush = legacyProgressBrush,
                        topLeft = Offset(0f, topY),
                        size = Size(headX, barH),
                        cornerRadius = barRadius
                    )
                }
                val legacyGlowOuterColor = drawAccentPrimary.copy(alpha = if (drawLightSurface) 0.28f else 0.24f)
                val legacyGlowInnerColor = if (drawLightSurface) {
                    drawAccentSecondary.copy(alpha = 0.56f)
                } else {
                    lerp(drawAccentSecondary, Color.White, 0.45f).copy(alpha = 0.52f)
                }
                val legacyWakeOuterColor = drawAccentSecondary.copy(alpha = if (drawLightSurface) 0.28f else 0.24f)
                val legacyWakeInnerColor = if (drawLightSurface) {
                    drawAccentPrimary.copy(alpha = 0.72f)
                } else {
                    lerp(drawAccentSecondary, Color.White, 0.55f).copy(alpha = 0.68f)
                }
                val wakeLen = min(headX, 46.dp.toPx())
                if (wakeLen > 4f) {
                    val wakeStart = (headX - wakeLen).coerceAtLeast(0f)
                    drawRoundRect(
                        color = legacyWakeOuterColor,
                        topLeft = Offset(wakeStart, centerY - barH * 0.85f),
                        size = Size(wakeLen, barH * 1.70f),
                        cornerRadius = CornerRadius(barH, barH)
                    )
                    val innerWakeLen = wakeLen * 0.55f
                    drawRoundRect(
                        color = legacyWakeInnerColor,
                        topLeft = Offset((headX - innerWakeLen).coerceAtLeast(0f), topY),
                        size = Size(innerWakeLen, barH),
                        cornerRadius = barRadius
                    )
                }
                val legacyPulse = (if (isPlaying) cometPulseState.value else 1f).coerceIn(0.90f, 1.12f)
                val haloRadius = (if (compact) 8.5.dp else 11.5.dp).toPx() * currentThumbScale * legacyPulse
                drawCircle(color = legacyGlowOuterColor, radius = haloRadius, center = headCenter)
                drawCircle(color = legacyGlowInnerColor, radius = haloRadius * 0.58f, center = headCenter)
                drawCircle(color = if (drawLightSurface) drawAccentPrimary else Color.White, radius = thumbRadius, center = headCenter)
                if (drawLightSurface) {
                    drawCircle(color = Color.White, radius = thumbRadius * 0.46f, center = headCenter)
                }
                return@Canvas
            }

            cometNativeCache.ensureShaders(
                accentPrimary = drawAccentPrimary,
                accentSecondary = drawAccentSecondary,
                useLightSurface = drawLightSurface
            )

            val pulseFactor = (if (isPlaying) cometPulseState.value else 1f).coerceIn(0.88f, 1.16f)
            val currentStardustPhase = stardustPhaseState.value

            val nc = drawContext.canvas.nativeCanvas
            val sm = cometNativeCache.matrix
            val rf = cometNativeCache.rectF
            if (headX > 1f) {
                sm.setScale(headX.coerceAtLeast(1f), 1f)
                cometNativeCache.progressShader?.setLocalMatrix(sm)
                rf.set(0f, topY, headX, topY + barH)
                nc.drawRoundRect(rf, barRadius.x, barRadius.y, cometNativeCache.progressPaint)
            }

            // 自然水滴包络式彗星拖尾 (Seamless Teardrop Comet Wake，复用原生 Path/RectF/Shader 零每帧分配)
            val maxTailLen = min(headX, 118.dp.toPx())
            if (maxTailLen > 4f) {
                val tailStartX = (headX - maxTailLen).coerceAtLeast(0f)
                val outerCapR = (thumbRadius * 1.38f * pulseFactor).coerceAtLeast(barH * 0.9f)
                val innerCapR = (thumbRadius * 0.82f).coerceAtLeast(barH * 0.55f)

                val oPath = cometNativeCache.outerPath
                oPath.rewind()
                oPath.moveTo(tailStartX, centerY)
                oPath.cubicTo(
                    tailStartX + maxTailLen * 0.45f, centerY - outerCapR * 0.15f,
                    tailStartX + maxTailLen * 0.82f, centerY - outerCapR,
                    headX, centerY - outerCapR
                )
                rf.set(
                    headX - outerCapR,
                    centerY - outerCapR,
                    headX + outerCapR,
                    centerY + outerCapR
                )
                oPath.arcTo(rf, -90f, 180f, false)
                oPath.cubicTo(
                    tailStartX + maxTailLen * 0.82f, centerY + outerCapR,
                    tailStartX + maxTailLen * 0.45f, centerY + outerCapR * 0.15f,
                    tailStartX, centerY
                )
                oPath.close()
                val outerSpan = ((headX + outerCapR) - tailStartX).coerceAtLeast(2f)
                sm.setScale(outerSpan, 1f)
                sm.postTranslate(tailStartX, 0f)
                cometNativeCache.outerTailShader?.setLocalMatrix(sm)
                nc.drawPath(oPath, cometNativeCache.outerTailPaint)

                val coreStart = tailStartX + maxTailLen * 0.20f
                val iPath = cometNativeCache.innerPath
                iPath.rewind()
                iPath.moveTo(coreStart, centerY)
                iPath.cubicTo(
                    tailStartX + maxTailLen * 0.58f, centerY - innerCapR * 0.22f,
                    tailStartX + maxTailLen * 0.86f, centerY - innerCapR,
                    headX, centerY - innerCapR
                )
                rf.set(
                    headX - innerCapR,
                    centerY - innerCapR,
                    headX + innerCapR,
                    centerY + innerCapR
                )
                iPath.arcTo(rf, -90f, 180f, false)
                iPath.cubicTo(
                    tailStartX + maxTailLen * 0.86f, centerY + innerCapR,
                    tailStartX + maxTailLen * 0.58f, centerY + innerCapR * 0.22f,
                    coreStart, centerY
                )
                iPath.close()
                val innerSpan = ((headX + innerCapR) - coreStart).coerceAtLeast(2f)
                sm.setScale(innerSpan, 1f)
                sm.postTranslate(coreStart, 0f)
                cometNativeCache.innerTailShader?.setLocalMatrix(sm)
                nc.drawPath(iPath, cometNativeCache.innerTailPaint)

                for (i in 0 until 5) {
                    val pNorm = (currentStardustPhase + i * 0.20f) % 1f
                    val distRatio = 1f - pNorm
                    val px = tailStartX + maxTailLen * (0.24f + 0.70f * distRatio)
                    val spread = distRatio * outerCapR * 0.55f
                    val dirSign = if (i % 2 == 0) 1f else -1f
                    val py = centerY + dirSign * sin(pNorm * PI.toFloat() * 2.0f + i) * spread
                    val pAlpha = (sin(distRatio * PI.toFloat()) * 0.78f).coerceIn(0f, 0.82f)
                    val pRadius = (0.8f + 1.2f * distRatio).dp.toPx()
                    drawCircle(
                        color = if (i % 2 == 0) {
                            (if (drawLightSurface) drawAccentPrimary else Color.White).copy(alpha = pAlpha)
                        } else {
                            drawAccentSecondary.copy(alpha = pAlpha)
                        },
                        radius = pRadius,
                        center = Offset(px, py)
                    )
                }
            }

            // 彗星晶核头部：多层同心柔光晕 + 融合炽白核心（单位空间 RadialGradient + LocalMatrix 零分配）
            val haloRadius = ((if (compact) 9.5.dp else 13.5.dp).toPx() * currentThumbScale * pulseFactor).coerceAtLeast(1f)
            sm.setScale(haloRadius, haloRadius)
            sm.postTranslate(headCenter.x, headCenter.y)
            cometNativeCache.headHaloShader?.setLocalMatrix(sm)
            nc.drawCircle(headCenter.x, headCenter.y, haloRadius, cometNativeCache.headHaloPaint)

            val safeThumbR = thumbRadius.coerceAtLeast(1f)
            sm.setScale(safeThumbR, safeThumbR)
            sm.postTranslate(headCenter.x, headCenter.y)
            cometNativeCache.headCoreShader?.setLocalMatrix(sm)
            nc.drawCircle(headCenter.x, headCenter.y, safeThumbR, cometNativeCache.headCorePaint)
        }
    }
}

/**
 * 重绘控件 1：圆润饱满播放模式切换按钮
 */
@Composable
internal fun AnimatedPlayModeButton(
    playMode: PlayMode,
    accentColor: Color = ConceptCyanAccent,
    inkColor: Color = Color.White.copy(alpha = 0.90f),
    onClick: () -> Unit
) {
    var clickCount by remember { mutableIntStateOf(0) }
    val spinDeg by animateFloatAsState(
        targetValue = clickCount * 180f,
        animationSpec = spring(
            dampingRatio = 0.65f,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "playModeSpin"
    )
    val isLargeScreen = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current.isLargeScreenDevice
    val modeHaptic = androidx.compose.ui.platform.LocalHapticFeedback.current

    Box(
        modifier = Modifier
            .size(if (isLargeScreen) 56.dp else 46.dp)
            .clip(CircleShape)
            .softClickable(
                pressScale = 0.84f,
                onClick = {
                    modeHaptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                    clickCount++
                    onClick()
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        AnimatedContent(
            targetState = playMode,
            transitionSpec = {
                (scaleIn(initialScale = 0.65f, animationSpec = spring(dampingRatio = 0.65f)) +
                    fadeIn(tween(160))) togetherWith
                    (scaleOut(targetScale = 0.65f, animationSpec = tween(130)) +
                        fadeOut(tween(120)))
            },
            label = "playModeMorph"
        ) { mode ->
            Canvas(
                modifier = Modifier
                    .size(if (isLargeScreen) 30.dp else 25.dp)
                    .graphicsLayer {
                        rotationZ = if (mode == PlayMode.REPEAT_ALL) spinDeg % 360f else 0f
                    }
            ) {
                val w = size.width
                val h = size.height
                val stroke = (if (isLargeScreen) 2.7.dp else 2.4.dp).toPx()
                val tint = inkColor

                when (mode) {
                    PlayMode.REPEAT_ALL -> {
                        val pad = w * 0.14f
                        val rectSize = Size(w - pad * 2, h - pad * 2)
                        drawArc(
                            color = tint,
                            startAngle = -155f,
                            sweepAngle = 130f,
                            useCenter = false,
                            topLeft = Offset(pad, pad),
                            size = rectSize,
                            style = Stroke(width = stroke, cap = StrokeCap.Round)
                        )
                        drawArc(
                            color = tint,
                            startAngle = 25f,
                            sweepAngle = 130f,
                            useCenter = false,
                            topLeft = Offset(pad, pad),
                            size = rectSize,
                            style = Stroke(width = stroke, cap = StrokeCap.Round)
                        )
                        val topTip = Offset(w * 0.78f, h * 0.26f)
                        drawLine(tint, topTip, Offset(topTip.x - 4.2.dp.toPx(), topTip.y - 1.dp.toPx()), stroke, StrokeCap.Round)
                        drawLine(tint, topTip, Offset(topTip.x - 1.dp.toPx(), topTip.y + 4.2.dp.toPx()), stroke, StrokeCap.Round)

                        val botTip = Offset(w * 0.22f, h * 0.74f)
                        drawLine(tint, botTip, Offset(botTip.x + 4.2.dp.toPx(), botTip.y + 1.dp.toPx()), stroke, StrokeCap.Round)
                        drawLine(tint, botTip, Offset(botTip.x + 1.dp.toPx(), botTip.y - 4.2.dp.toPx()), stroke, StrokeCap.Round)
                    }

                    PlayMode.REPEAT_ONE -> {
                        val pad = w * 0.14f
                        val rectSize = Size(w - pad * 2, h - pad * 2)
                        drawArc(
                            color = accentColor,
                            startAngle = -155f,
                            sweepAngle = 130f,
                            useCenter = false,
                            topLeft = Offset(pad, pad),
                            size = rectSize,
                            style = Stroke(width = stroke, cap = StrokeCap.Round)
                        )
                        drawArc(
                            color = accentColor,
                            startAngle = 25f,
                            sweepAngle = 130f,
                            useCenter = false,
                            topLeft = Offset(pad, pad),
                            size = rectSize,
                            style = Stroke(width = stroke, cap = StrokeCap.Round)
                        )
                        val oneGlyphColor = if (inkColor.perceptualLuminance() >= 0.45f) Color.White else inkColor
                        drawLine(
                            color = oneGlyphColor,
                            start = Offset(w * 0.50f, h * 0.34f),
                            end = Offset(w * 0.50f, h * 0.66f),
                            strokeWidth = stroke * 1.05f,
                            cap = StrokeCap.Round
                        )
                        drawLine(
                            color = oneGlyphColor,
                            start = Offset(w * 0.41f, h * 0.41f),
                            end = Offset(w * 0.50f, h * 0.34f),
                            strokeWidth = stroke * 0.95f,
                            cap = StrokeCap.Round
                        )
                    }

                    PlayMode.SHUFFLE -> {
                        val path1 = Path().apply {
                            moveTo(w * 0.15f, h * 0.32f)
                            cubicTo(w * 0.45f, h * 0.32f, w * 0.55f, h * 0.68f, w * 0.85f, h * 0.68f)
                        }
                        val path2 = Path().apply {
                            moveTo(w * 0.15f, h * 0.68f)
                            cubicTo(w * 0.45f, h * 0.68f, w * 0.55f, h * 0.32f, w * 0.85f, h * 0.32f)
                        }
                        drawPath(path1, tint, style = Stroke(width = stroke, cap = StrokeCap.Round))
                        drawPath(path2, accentColor, style = Stroke(width = stroke, cap = StrokeCap.Round))

                        val tipTop = Offset(w * 0.86f, h * 0.32f)
                        drawLine(accentColor, tipTop, Offset(tipTop.x - 3.8.dp.toPx(), tipTop.y - 3.2.dp.toPx()), stroke, StrokeCap.Round)
                        drawLine(accentColor, tipTop, Offset(tipTop.x - 3.8.dp.toPx(), tipTop.y + 3.2.dp.toPx()), stroke, StrokeCap.Round)

                        val tipBot = Offset(w * 0.86f, h * 0.68f)
                        drawLine(tint, tipBot, Offset(tipBot.x - 3.8.dp.toPx(), tipBot.y - 3.2.dp.toPx()), stroke, StrokeCap.Round)
                        drawLine(tint, tipBot, Offset(tipBot.x - 3.8.dp.toPx(), tipBot.y + 3.2.dp.toPx()), stroke, StrokeCap.Round)
                    }
                }
            }
        }
    }
}

/**
 * 重绘控件 2 & 4：圆润饱满上一首 / 下一首按钮（饱满大圆角三角 + 圆润胶囊竖柱）
 */
@Composable
internal fun RedrawnSkipButton(
    isNext: Boolean,
    inkColor: Color = Color.White,
    onClick: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val nudgeX = remember { Animatable(0f) }
    val isLargeScreen = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current.isLargeScreenDevice

    Box(
        modifier = Modifier
            .size(if (isLargeScreen) 62.dp else 52.dp)
            .clip(CircleShape)
            .graphicsLayer {
                translationX = nudgeX.value
            }
            .softClickable(
                pressScale = 0.86f,
                onClick = {
                    scope.launch {
                        val target = if (isNext) 12f else -12f
                        nudgeX.animateTo(target, tween(85))
                        nudgeX.animateTo(0f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMedium))
                    }
                    onClick()
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(if (isLargeScreen) 36.dp else 30.dp)) {
            val w = size.width
            val h = size.height
            val barW = w * 0.145f
            val barH = h * 0.60f
            val barTop = (h - barH) / 2f

            if (isNext) {
                val triPath = createPlumpPlayTrianglePath(
                    centerX = w * 0.40f,
                    centerY = h * 0.50f,
                    size = min(w, h) * 0.66f
                )
                drawPath(path = triPath, color = inkColor)
                drawRoundRect(
                    color = inkColor,
                    topLeft = Offset(w * 0.72f, barTop),
                    size = Size(barW, barH),
                    cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                )
            } else {
                rotate(degrees = 180f, pivot = Offset(w / 2f, h / 2f)) {
                    val triPath = createPlumpPlayTrianglePath(
                        centerX = w * 0.40f,
                        centerY = h * 0.50f,
                        size = min(w, h) * 0.66f
                    )
                    drawPath(path = triPath, color = inkColor)
                    drawRoundRect(
                        color = inkColor,
                        topLeft = Offset(w * 0.72f, barTop),
                        size = Size(barW, barH),
                        cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                    )
                }
            }
        }
    }
}

/**
 * 重绘控件 3：核心播放/暂停流体按钮 (AnimatedPlayPauseCenterButton)
 */
@Composable
internal fun AnimatedPlayPauseCenterButton(
    isPlaying: Boolean,
    accentPrimary: Color = ConceptPrimary,
    accentSecondary: Color = ConceptCyanAccent,
    isRenderActive: Boolean = true,
    softCircleFill: Color? = null,
    iconTint: Color = Color.White,
    auraAlphaScale: Float = 1.0f,
    onClick: () -> Unit
) {
    val morphProgressState = animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0f,
        animationSpec = ConceptMotion.expressiveSpring(),
        label = "playPauseMorph"
    )
    val isLargeScreen = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current.isLargeScreenDevice
    val isScreenVisible = com.concept.music.ui.theme.rememberIsScreenActiveAndVisible()
    val isReducedMotion = com.concept.music.ui.theme.LocalReducedMotionEnabled.current
    val shouldAnimateAura = isPlaying && isRenderActive && isScreenVisible && !isReducedMotion && android.os.Build.VERSION.SDK_INT > 30

    // 120Hz 零重组优化：保持呼吸光环与形态插值为 State<Float>，仅在 graphicsLayer / Canvas 绘制阶段读取
    val auraScaleState: State<Float> = if (shouldAnimateAura) {
        val infiniteTransition = rememberInfiniteTransition(label = "playButtonAura")
        infiniteTransition.animateFloat(
            initialValue = 1.0f,
            targetValue = 1.12f,
            animationSpec = infiniteRepeatable(
                animation = tween(1600, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "auraScale"
        )
    } else {
        remember { mutableFloatStateOf(1.0f) }
    }
    val latestAccentPrimary by rememberUpdatedState(accentPrimary)
    val latestAccentSecondary by rememberUpdatedState(accentSecondary)
    val latestIconTint by rememberUpdatedState(iconTint)
    val latestAuraAlphaScale by rememberUpdatedState(auraAlphaScale)
    val latestIsPlaying by rememberUpdatedState(isPlaying)

    Box(
        modifier = Modifier.size(if (isLargeScreen) 88.dp else 76.dp),
        contentAlignment = Alignment.Center
    ) {
        // 动态封面色彩呼吸光环（光晕渐变读取下沉至 drawBehind，消除切歌期 Modifier.background 反复重建）
        if (softCircleFill == null) {
            Box(
                modifier = Modifier
                    .size(if (isLargeScreen) 86.dp else 74.dp)
                    .graphicsLayer {
                        val s = auraScaleState.value
                        scaleX = s
                        scaleY = s
                        alpha = (if (latestIsPlaying) 0.38f else 0.20f) * latestAuraAlphaScale.coerceIn(0f, 1.2f)
                    }
                    .clip(CircleShape)
                    .drawBehind {
                        val p = latestAccentPrimary
                        val sec = latestAccentSecondary
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(p, sec.copy(alpha = 0.5f), Color.Transparent),
                                center = center,
                                radius = (size.minDimension * 0.5f).coerceAtLeast(1f)
                            )
                        )
                    }
            )
        }

        Surface(
            shape = CircleShape,
            color = softCircleFill ?: Color.Transparent,
            shadowElevation = 0.dp,
            modifier = Modifier
                .size(if (isLargeScreen) 76.dp else 66.dp)
                .clip(CircleShape)
                .then(
                    if (softCircleFill == null) {
                        Modifier.drawBehind {
                            val p = latestAccentPrimary
                            val sec = latestAccentSecondary
                            drawRect(
                                brush = Brush.linearGradient(
                                    colors = listOf(
                                        lerp(p, Color.White, 0.14f),
                                        p,
                                        lerp(p, sec, 0.72f)
                                    )
                                )
                            )
                        }
                    } else {
                        Modifier
                    }
                )
                .softClickable(
                    pressScale = 0.88f,
                    onClick = onClick
                )
        ) {
            Box(contentAlignment = Alignment.Center) {
                Canvas(
                    modifier = Modifier
                        .size(if (isLargeScreen) 33.dp else 28.dp)
                        .graphicsLayer {
                            val safeMorph = morphProgressState.value.coerceIn(0f, 1f)
                            val bounce = (1f - 0.08f * sin(safeMorph * PI.toFloat())).coerceIn(0.88f, 1.10f)
                            scaleX = bounce
                            scaleY = bounce
                            rotationZ = (1f - safeMorph) * -6f * sin(safeMorph * PI.toFloat())
                        }
                ) {
                    drawContinuousPlayPauseMorph(
                        morphProgress = morphProgressState.value.coerceIn(0f, 1f),
                        color = latestIconTint
                    )
                }
            }
        }
    }
}

/**
 * 重绘控件 5：圆润饱满播放列表/队列按钮
 */
@Composable
internal fun RedrawnQueueButton(
    accentColor: Color = ConceptCyanAccent,
    inkColor: Color = Color.White.copy(alpha = 0.90f),
    onClick: () -> Unit
) {
    val isLargeScreen = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current.isLargeScreenDevice
    Box(
        modifier = Modifier
            .size(if (isLargeScreen) 56.dp else 46.dp)
            .clip(CircleShape)
            .softClickable(
                pressScale = 0.84f,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(if (isLargeScreen) 30.dp else 25.dp)) {
            val w = size.width
            val h = size.height
            val stroke = (if (isLargeScreen) 2.8.dp else 2.5.dp).toPx()
            val tint = inkColor

            drawLine(tint, Offset(w * 0.14f, h * 0.26f), Offset(w * 0.78f, h * 0.26f), stroke, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.14f, h * 0.50f), Offset(w * 0.62f, h * 0.50f), stroke, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.14f, h * 0.74f), Offset(w * 0.48f, h * 0.74f), stroke, StrokeCap.Round)

            val noteCenter = Offset(w * 0.72f, h * 0.74f)
            drawCircle(accentColor, radius = (if (isLargeScreen) 4.0.dp else 3.4.dp).toPx(), center = noteCenter)
            drawLine(
                color = accentColor,
                start = Offset(noteCenter.x + 2.5.dp.toPx(), noteCenter.y),
                end = Offset(noteCenter.x + 2.5.dp.toPx(), h * 0.40f),
                strokeWidth = stroke * 0.95f,
                cap = StrokeCap.Round
            )
            drawLine(
                color = accentColor,
                start = Offset(noteCenter.x + 2.5.dp.toPx(), h * 0.40f),
                end = Offset(w * 0.90f, h * 0.47f),
                strokeWidth = stroke * 0.95f,
                cap = StrokeCap.Round
            )
        }
    }
}
