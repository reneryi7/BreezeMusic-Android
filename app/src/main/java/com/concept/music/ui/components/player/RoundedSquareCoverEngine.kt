package com.concept.music.ui.components

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt
import coil.compose.AsyncImage
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.VipGold
import androidx.compose.ui.graphics.lerp
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.pow


internal const val ROUNDED_COVER_INITIAL_REST_PHASE_RAD = (PI / 4.0).toFloat()
internal const val ROUNDED_COVER_SYMMETRY_PERIOD_RAD = (PI / 2.0).toFloat()
internal const val ROUNDED_COVER_TWO_PI_RAD = (PI * 2.0).toFloat()
internal const val ROUNDED_COVER_MIN_STOP_GLIDE_RAD = (PI / 12.0).toFloat() // 最小前向滑行角位移 15°，避免过近急刹
internal const val ROUNDED_COVER_CRUISE_OMEGA_RAD_PER_SEC = (2.0 * PI / 8.0).toFloat() // 巡航角速度 45°/s (8s/圈，每 2s 转过一个 90° 对称周期)
internal const val ROUNDED_COVER_SPIN_UP_DURATION_SEC = 0.68f
internal const val ROUNDED_COVER_DECEL_EXPONENT = 2.2f

/**
 * 圆角方形封面流光动效 Draw-Phase 零重组状态容器：
 * - [dispersionPhase]：连续相位角（弧度），暂停/播放切换时严格保持 C1 连续，绝不重置回 0°；
 * - [haloPulse]：光晕呼吸缩放因子，随播放/暂停平滑收放；
 * - [playTransition]：0f（静止暂停态）到 1f（饱满播放态）的连续插值因子；
 * - 通过持有 State 仅在 `graphicsLayer` / `drawBehind` / `drawWithContent` 中延迟读取，彻底消除 120Hz 全树重组！
 */
@Stable
internal class RoundedCoverMotionState private constructor(
    private val phaseState: FloatState?,
    private val breathPhaseState: FloatState?,
    private val playTransitionState: State<Float>?,
    private val coverScaleState: State<Float>?,
    private val staticPhase: Float = 0f,
    private val staticHaloPulse: Float = 1f,
    private val staticPlayTransition: Float = 0f,
    private val staticCoverScale: Float = 1.0f,
    private val sharedShaderCache: RoundedCoverShaderCache? = null
) {
    constructor(
        dispersionPhase: Float,
        haloPulse: Float,
        playTransition: Float,
        coverScale: Float = 1.0f
    ) : this(
        phaseState = null,
        breathPhaseState = null,
        playTransitionState = null,
        coverScaleState = null,
        staticPhase = dispersionPhase,
        staticHaloPulse = haloPulse,
        staticPlayTransition = playTransition,
        staticCoverScale = coverScale
    )

    internal constructor(
        phaseState: FloatState,
        breathPhaseState: FloatState,
        playTransitionState: State<Float>,
        coverScaleState: State<Float>,
        sharedShaderCache: RoundedCoverShaderCache? = null
    ) : this(
        phaseState = phaseState,
        breathPhaseState = breathPhaseState,
        playTransitionState = playTransitionState,
        coverScaleState = coverScaleState,
        staticPhase = 0f,
        staticHaloPulse = 1f,
        staticPlayTransition = 0f,
        staticCoverScale = 1.0f,
        sharedShaderCache = sharedShaderCache
    )

    val dispersionPhase: Float get() = phaseState?.floatValue ?: staticPhase
    val playTransition: Float get() = playTransitionState?.value ?: staticPlayTransition
    val coverScale: Float get() = coverScaleState?.value ?: staticCoverScale
    val haloPulse: Float
        get() {
            val pt = playTransitionState?.value ?: return staticHaloPulse
            val bp = breathPhaseState?.floatValue ?: 0f
            return 0.94f + pt * (0.065f + 0.055f * sin(bp))
        }

    // 惰性零分配原生 Shader 缓存：仅在真正进入 Android DrawScope 绘制时初始化，纯 JVM 单元测试零副作用
    internal val shaderCache: RoundedCoverShaderCache by lazy { sharedShaderCache ?: RoundedCoverShaderCache() }
}

/**
 * 方案 A：计算「播放 -> 暂停」时顺势向前滑行归位的最近 45° (mod 90°) 对角交错对称目标角（弧度）。
 * - 正方形流光框具有 90° (π/2) 四重旋转对称性，因此 45°、135°、225°、315° 几何形态完全一致；
 * - 暂停瞬间绝不瞬移或倒转，而是顺着当前旋转方向锁定前方最近的 k*(π/2) + π/4 对称角平顺滑行停靠。
 */
internal fun computeRoundedCoverSymmetryStopTargetRad(
    currentPhaseRad: Float,
    currentVelocityRadPerSec: Float = ROUNDED_COVER_CRUISE_OMEGA_RAD_PER_SEC
): Float {
    val period = ROUNDED_COVER_SYMMETRY_PERIOD_RAD
    val offset = ROUNDED_COVER_INITIAL_REST_PHASE_RAD
    val normalizedIndex = (currentPhaseRad - offset) / period
    val ceilIndex = kotlin.math.ceil(normalizedIndex.toDouble() - 1e-5).toInt()
    val candidate = ceilIndex * period + offset
    val delta = (candidate - currentPhaseRad).coerceAtLeast(0f)

    if (currentVelocityRadPerSec <= 0.02f && delta < 0.02f) {
        return candidate
    }
    val velocityRatio = (currentVelocityRadPerSec / ROUNDED_COVER_CRUISE_OMEGA_RAD_PER_SEC).coerceIn(0.25f, 1.0f)
    val minGlide = ROUNDED_COVER_MIN_STOP_GLIDE_RAD * velocityRatio
    return if (delta < minGlide) {
        candidate + period
    } else {
        candidate
    }
}

/**
 * 根据前向滑行角位移 Δθ 与当前角速度计算自然的阻尼减速时长（秒）。
 */
internal fun computeRoundedCoverDecelDurationSec(
    deltaRad: Float,
    currentVelocityRadPerSec: Float = ROUNDED_COVER_CRUISE_OMEGA_RAD_PER_SEC
): Float {
    if (deltaRad <= 1e-4f) return 0f
    val velocityFactor = (currentVelocityRadPerSec / ROUNDED_COVER_CRUISE_OMEGA_RAD_PER_SEC).coerceIn(0.45f, 1.15f)
    val rawDuration = (0.58f + 0.56f * deltaRad) / velocityFactor
    return rawDuration.coerceIn(0.68f, 1.52f)
}

/**
 * 计算「暂停 -> 播放」渐进加速阶段在 [elapsedSec] 时刻的瞬时角速度（smoothstep S 型平滑加速，0 阶跃）。
 */
internal fun computeRoundedCoverSpinUpVelocity(
    startOmegaRadPerSec: Float,
    elapsedSec: Float,
    targetOmegaRadPerSec: Float = ROUNDED_COVER_CRUISE_OMEGA_RAD_PER_SEC,
    durationSec: Float = ROUNDED_COVER_SPIN_UP_DURATION_SEC
): Float {
    if (durationSec <= 0f) return targetOmegaRadPerSec
    val u = (elapsedSec / durationSec).coerceIn(0f, 1f)
    val smooth = u * u * (3f - 2f * u)
    return startOmegaRadPerSec + (targetOmegaRadPerSec - startOmegaRadPerSec) * smooth
}

/**
 * 计算「播放 -> 暂停」阻尼减速阶段在 [elapsedSec] 时刻的瞬时相位角与瞬时角速度：
 * - 采用 p(s) = θ0 + Δθ * (1 - (1 - s)^n)，满足 p(0) = θ0, p(1) = θ_target, ω(1) = 0；
 * - 速度导数 ω(s) 全程严格单调递减至 0，无过冲、无回弹、无瞬移。
 */
internal fun evaluateRoundedCoverDecelerationStep(
    startPhaseRad: Float,
    targetPhaseRad: Float,
    durationSec: Float,
    elapsedSec: Float
): Pair<Float, Float> {
    val deltaRad = (targetPhaseRad - startPhaseRad).coerceAtLeast(0f)
    if (deltaRad <= 1e-5f || durationSec <= 1e-4f) {
        return targetPhaseRad to 0f
    }
    val s = (elapsedSec / durationSec).coerceIn(0f, 1f)
    val rem = 1f - s
    val remPow = Math.pow(rem.toDouble(), ROUNDED_COVER_DECEL_EXPONENT.toDouble()).toFloat()
    val remDerivPow = Math.pow(rem.toDouble(), (ROUNDED_COVER_DECEL_EXPONENT - 1f).toDouble()).toFloat()
    val phase = startPhaseRad + deltaRad * (1f - remPow)
    val velocity = if (s >= 1f) 0f else (ROUNDED_COVER_DECEL_EXPONENT * deltaRad / durationSec) * remDerivPow
    return phase to velocity
}

@Composable
internal fun rememberRoundedCoverMotionState(
    isPlaying: Boolean,
    songKey: Any? = null,
    activeAndVisible: Boolean = true,
    maxFps: Int = 0
): RoundedCoverMotionState {
    // 跨曲复用离屏预烘焙纹理与原生 Shader 缓存，避免每次切歌丢弃 ~1.25MB Bitmap 重新分配
    val sharedShaderCache = remember { RoundedCoverShaderCache() }
    val phaseState = remember(songKey) { mutableFloatStateOf(ROUNDED_COVER_INITIAL_REST_PHASE_RAD) }
    val velocityRef = remember(songKey) { FloatArray(1) }
    val breathPhaseState = remember(songKey) { mutableFloatStateOf(0f) }
    val hasEverPlayedRef = remember(songKey) { BooleanArray(1) { isPlaying } }

    val playTransitionState = animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0f,
        animationSpec = tween(durationMillis = 560, easing = FastOutSlowInEasing),
        label = "roundedCoverPlayTransition"
    )
    val coverScaleState = animateFloatAsState(
        targetValue = if (isPlaying) 1.0f else 0.92f,
        animationSpec = ConceptMotion.gentleBounceSpring(),
        label = "squareCoverScale"
    )

    val isScreenActiveAndVisible = com.concept.music.ui.theme.rememberIsScreenActiveAndVisible()
    val effectiveActiveAndVisible = activeAndVisible && isScreenActiveAndVisible
    val coverReducedMotion = com.concept.music.ui.theme.LocalReducedMotionEnabled.current
    LaunchedEffect(isPlaying, songKey, effectiveActiveAndVisible, coverReducedMotion, maxFps) {
        if (!effectiveActiveAndVisible || coverReducedMotion) return@LaunchedEffect
        val twoPi = ROUNDED_COVER_TWO_PI_RAD
        val throttleSleepMs = if (maxFps in 1..55) ((1000L / maxFps) - 2L).coerceAtLeast(1L) else 0L
        val maxPlayingDt = if (throttleSleepMs > 0L) 0.12f else 0.08f
        if (isPlaying) {
            hasEverPlayedRef[0] = true
            val startOmega = velocityRef[0].coerceAtLeast(0f)
            var elapsedSec = 0f
            var lastFrameNanos = -1L
            while (isActive) {
                withFrameNanos { frameNanos ->
                    val dt = if (lastFrameNanos < 0L) {
                        0f
                    } else {
                        ((frameNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, maxPlayingDt)
                    }
                    lastFrameNanos = frameNanos
                    elapsedSec += dt
                    val currentOmega = computeRoundedCoverSpinUpVelocity(
                        startOmegaRadPerSec = startOmega,
                        elapsedSec = elapsedSec
                    )
                    velocityRef[0] = currentOmega
                    phaseState.floatValue = (phaseState.floatValue + currentOmega * dt) % twoPi
                    breathPhaseState.floatValue = (breathPhaseState.floatValue + dt * (twoPi / 6.0f)) % twoPi
                }
                if (throttleSleepMs > 0L) {
                    kotlinx.coroutines.delay(throttleSleepMs)
                }
            }
        } else if (hasEverPlayedRef[0] || velocityRef[0] > 0.005f) {
            val startPhase = phaseState.floatValue
            val startVelocity = velocityRef[0].coerceAtLeast(0.15f)
            val targetPhase = computeRoundedCoverSymmetryStopTargetRad(
                currentPhaseRad = startPhase,
                currentVelocityRadPerSec = startVelocity
            )
            val deltaRad = (targetPhase - startPhase).coerceAtLeast(0f)
            val durationSec = computeRoundedCoverDecelDurationSec(
                deltaRad = deltaRad,
                currentVelocityRadPerSec = startVelocity
            )
            if (durationSec > 0f && deltaRad > 1e-4f) {
                var elapsedSec = 0f
                var lastFrameNanos = -1L
                val maxDecelDt = if (throttleSleepMs > 0L) 0.10f else 0.05f
                while (isActive && elapsedSec < durationSec) {
                    withFrameNanos { frameNanos ->
                        val dt = if (lastFrameNanos < 0L) {
                            0f
                        } else {
                            ((frameNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, maxDecelDt)
                        }
                        lastFrameNanos = frameNanos
                        elapsedSec = (elapsedSec + dt).coerceAtMost(durationSec)
                        val (nextPhase, nextVel) = evaluateRoundedCoverDecelerationStep(
                            startPhaseRad = startPhase,
                            targetPhaseRad = targetPhase,
                            durationSec = durationSec,
                            elapsedSec = elapsedSec
                        )
                        phaseState.floatValue = nextPhase
                        velocityRef[0] = nextVel
                        breathPhaseState.floatValue = (breathPhaseState.floatValue + dt * (twoPi / 6.0f) * (1f - elapsedSec / durationSec)) % twoPi
                    }
                    if (throttleSleepMs > 0L && elapsedSec < durationSec) {
                        kotlinx.coroutines.delay(throttleSleepMs)
                    }
                }
            }
            phaseState.floatValue = ((targetPhase % twoPi) + twoPi) % twoPi
            velocityRef[0] = 0f
        }
    }

    return remember(phaseState, breathPhaseState, playTransitionState, coverScaleState, sharedShaderCache) {
        RoundedCoverMotionState(
            phaseState = phaseState,
            breathPhaseState = breathPhaseState,
            playTransitionState = playTransitionState,
            coverScaleState = coverScaleState,
            sharedShaderCache = sharedShaderCache
        )
    }
}

/**
 * 圆角封面零分配原生 Shader/离屏预烘焙纹理缓存池：
 * - 100% 还原 v1.5.6 原设计视觉（封面下 4 层旋转棱镜圆角方框 + 7 层二次方羽化三通道色散柔光晕 + 2.5D 对角扫光棱镜边）；
 * - 彻底根治 60/120Hz 播放态下每帧分配 JNI Shader 以及旋转描边圆角矩形触发 Skia CPU SW Path Mask 暴涨的问题；
 * - 仅在切歌主题色、圆角半径或封面尺寸变更时离屏烘焙一次纹理；播放期间每帧仅执行 5 次纯 GPU 贴图/填充与矩阵变换，
 *   0 SW Path Mask 增长、0 每帧 JNI 分配、0 Compose 重组，且兼容硬件与软件 Canvas。
 */
internal class RoundedCoverShaderCache {
    private var lastFastPrimaryExactArgb: Int = 0
    private var lastFastSecondaryExactArgb: Int = 0
    private var lastFastPrimaryQuantArgb: Int = 0
    private var lastFastSecondaryQuantArgb: Int = 0
    private var lastFastColorUpdateNanos: Long = 0L

    private var lastRimPrimaryExactArgb: Int = 0
    private var lastRimSecondaryExactArgb: Int = 0
    private var lastRimUpdateNanos: Long = 0L

    private var lastFramePrimaryExactArgb: Int = 0
    private var lastFrameSecondaryExactArgb: Int = 0
    private var lastFrameBakeNanos: Long = 0L

    @Volatile
    private var forceExactSyncRequested: Boolean = false

    private var lastWidth: Float = -1f
    private var lastHeight: Float = -1f
    private var lastCornerPx: Float = -1f
    private var lastDensity: Float = -1f

    companion object {
        // 柔光色散 ColorFilter 走 6-bit 量化 + ~30Hz (34ms) 轻量平滑着色（零位图烘焙）；
        // 512x512 旋转棱镜方框纹理避免每 80ms 在 UI 线程重烘焙：仅在几何变更、超过 260ms 温和中段刷新，或色变稳定后单次精确烘焙。
        private const val RGB_QUANTIZE_MASK: Int = 0xFFFCFCFC.toInt()
        private const val MIN_FAST_HALO_COLOR_INTERVAL_NANOS: Long = 34_000_000L
        private const val MIN_RIM_SHADER_INTERVAL_NANOS: Long = 110_000_000L
        private const val MIN_FRAME_BITMAP_REBAKE_INTERVAL_NANOS: Long = 260_000_000L
    }

    private var shadowShader: android.graphics.RadialGradient? = null
    private var surfaceSheenShader: android.graphics.LinearGradient? = null
    private var rimLinearShader: android.graphics.LinearGradient? = null
    private var innerRimShader: android.graphics.LinearGradient? = null

    // 离屏单次烘焙的 7 层二次方羽化边缘柔光模板（纯白通道，搭配三色缓存 ColorFilter 零分配复用）
    var bakedSoftHaloBitmap: android.graphics.Bitmap? = null
        private set
    var haloPadPx: Float = 0f
        private set

    // 离屏单次烘焙的 4 层棱镜彩虹圆角方框纹理（播放期通过 GPU 矩阵旋转，零 SW Path Mask）
    var bakedRotatingFrameBitmap: android.graphics.Bitmap? = null
        private set
    var framePadPx: Float = 0f
        private set

    val shadowPaint: android.graphics.Paint by lazy {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.FILL
        }
    }
    val cyanHaloPaint: android.graphics.Paint by lazy {
        android.graphics.Paint(
            android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG
        )
    }
    val magentaHaloPaint: android.graphics.Paint by lazy {
        android.graphics.Paint(
            android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG
        )
    }
    val violetHaloPaint: android.graphics.Paint by lazy {
        android.graphics.Paint(
            android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG
        )
    }
    val rotatingFramePaint: android.graphics.Paint by lazy {
        android.graphics.Paint(
            android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.FILTER_BITMAP_FLAG
        )
    }
    val surfaceSheenPaint: android.graphics.Paint by lazy {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.FILL
        }
    }
    val outerRimPaint: android.graphics.Paint by lazy {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
        }
    }
    val innerRimPaint: android.graphics.Paint by lazy {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
        }
    }
    val rotMatrix: android.graphics.Matrix by lazy { android.graphics.Matrix() }
    val rectF: android.graphics.RectF by lazy { android.graphics.RectF() }

    var prismCyanArgb: Int = 0
        private set
    var prismMagentaArgb: Int = 0
        private set
    var prismVioletArgb: Int = 0
        private set

    fun requestExactColorSync() {
        forceExactSyncRequested = true
    }

    fun hasPendingColorUpdate(
        accentPrimary: Color,
        accentSecondary: Color
    ): Boolean {
        if (shadowShader == null) return false
        val pExact = accentPrimary.toArgb()
        val sExact = accentSecondary.toArgb()
        return pExact != lastFastPrimaryExactArgb ||
            sExact != lastFastSecondaryExactArgb ||
            pExact != lastRimPrimaryExactArgb ||
            sExact != lastRimSecondaryExactArgb ||
            pExact != lastFramePrimaryExactArgb ||
            sExact != lastFrameSecondaryExactArgb
    }

    fun ensurePrepared(
        w: Float,
        h: Float,
        cornerPx: Float,
        density: Float,
        accentPrimary: Color,
        accentSecondary: Color,
        forceRebuild: Boolean = false
    ) {
        val pExact = accentPrimary.toArgb()
        val sExact = accentSecondary.toArgb()
        val pQuant = pExact and RGB_QUANTIZE_MASK
        val sQuant = sExact and RGB_QUANTIZE_MASK
        val geometrySame = kotlin.math.abs(w - lastWidth) < 0.5f &&
            kotlin.math.abs(h - lastHeight) < 0.5f &&
            kotlin.math.abs(cornerPx - lastCornerPx) < 0.5f &&
            kotlin.math.abs(density - lastDensity) < 0.01f
        val effectiveForce = forceRebuild || forceExactSyncRequested
        val allExactSynced = shadowShader != null &&
            bakedSoftHaloBitmap != null &&
            bakedRotatingFrameBitmap != null &&
            surfaceSheenShader != null &&
            geometrySame &&
            pExact == lastFastPrimaryExactArgb &&
            sExact == lastFastSecondaryExactArgb &&
            pExact == lastRimPrimaryExactArgb &&
            sExact == lastRimSecondaryExactArgb &&
            pExact == lastFramePrimaryExactArgb &&
            sExact == lastFrameSecondaryExactArgb
        if (allExactSynced) {
            forceExactSyncRequested = false
            return
        }

        val nowNanos = System.nanoTime()
        val needGeometryBake = !geometrySame ||
            bakedSoftHaloBitmap == null ||
            bakedRotatingFrameBitmap == null ||
            shadowShader == null ||
            surfaceSheenShader == null

        val needFastHaloUpdate = needGeometryBake ||
            effectiveForce ||
            ((pQuant != lastFastPrimaryQuantArgb || sQuant != lastFastSecondaryQuantArgb) &&
                (nowNanos - lastFastColorUpdateNanos) >= MIN_FAST_HALO_COLOR_INTERVAL_NANOS)

        val needRimAndShadowUpdate = needGeometryBake ||
            effectiveForce ||
            ((pExact != lastRimPrimaryExactArgb || sExact != lastRimSecondaryExactArgb) &&
                (nowNanos - lastRimUpdateNanos) >= MIN_RIM_SHADER_INTERVAL_NANOS)

        val needFrameBitmapRebake = needGeometryBake ||
            effectiveForce ||
            ((pExact != lastFramePrimaryExactArgb || sExact != lastFrameSecondaryExactArgb) &&
                (nowNanos - lastFrameBakeNanos) >= MIN_FRAME_BITMAP_REBAKE_INTERVAL_NANOS)

        if (!needFastHaloUpdate && !needRimAndShadowUpdate && !needFrameBitmapRebake) {
            return
        }

        if (effectiveForce) {
            forceExactSyncRequested = false
        }

        lastWidth = w
        lastHeight = h
        lastCornerPx = cornerPx
        lastDensity = density

        // v1.5.6 原版三原色高明度棱镜色散光谱通道
        val prismCyan = lerp(lerp(accentSecondary, Color(0xFF00F0FF), 0.62f), Color.White, 0.22f)
        val prismMagenta = lerp(lerp(accentPrimary, Color(0xFFFF3E8E), 0.56f), Color.White, 0.20f)
        val prismViolet = lerp(lerp(lerp(accentPrimary, accentSecondary, 0.5f), Color(0xFFA29BFE), 0.58f), Color.White, 0.22f)

        // 1. 轻量级三通道色散柔光 ColorFilter 平滑更新（0 位图烘焙开销）
        if (needFastHaloUpdate) {
            lastFastColorUpdateNanos = nowNanos
            lastFastPrimaryExactArgb = pExact
            lastFastSecondaryExactArgb = sExact
            lastFastPrimaryQuantArgb = pQuant
            lastFastSecondaryQuantArgb = sQuant

            prismCyanArgb = prismCyan.toArgb()
            prismMagentaArgb = prismMagenta.toArgb()
            prismVioletArgb = prismViolet.toArgb()

            cyanHaloPaint.colorFilter = android.graphics.PorterDuffColorFilter(
                prismCyanArgb,
                android.graphics.PorterDuff.Mode.SRC_IN
            )
            magentaHaloPaint.colorFilter = android.graphics.PorterDuffColorFilter(
                prismMagentaArgb,
                android.graphics.PorterDuff.Mode.SRC_IN
            )
            violetHaloPaint.colorFilter = android.graphics.PorterDuffColorFilter(
                prismVioletArgb,
                android.graphics.PorterDuff.Mode.SRC_IN
            )
        }

        // 2. 仅在尺寸/圆角变化时烘焙 7 层二次方羽化纯白边缘光晕模板（256px，~256KB）与纯几何表层受光面
        val cx = w * 0.5f
        val cy = h * 0.5f
        if (needGeometryBake) {
            haloPadPx = 30f * density
            if (bakedSoftHaloBitmap == null || !geometrySame) {
                bakedSoftHaloBitmap = bakeSoftDispersionHaloMask(
                    w = w,
                    h = h,
                    cornerPx = cornerPx,
                    density = density,
                    padPx = haloPadPx,
                    reuseBitmap = bakedSoftHaloBitmap
                )
            }
            if (surfaceSheenShader == null || !geometrySame) {
                surfaceSheenShader = android.graphics.LinearGradient(
                    0f,
                    0f,
                    w,
                    h,
                    intArrayOf(
                        Color.White.copy(alpha = 0.13f).toArgb(),
                        android.graphics.Color.TRANSPARENT,
                        Color.Black.copy(alpha = 0.22f).toArgb()
                    ),
                    floatArrayOf(0f, 0.5f, 1f),
                    android.graphics.Shader.TileMode.CLAMP
                )
                surfaceSheenPaint.shader = surfaceSheenShader
            }
        }

        // 3. 轻量底部悬浮影 + 表层 2.5D 对角扫光棱镜高光边（按 110ms 温和节流 + 稳态精确回落）
        if (needRimAndShadowUpdate) {
            lastRimUpdateNanos = nowNanos
            lastRimPrimaryExactArgb = pExact
            lastRimSecondaryExactArgb = sExact

            val deepShadowColor = lerp(accentPrimary, Color.Black, 0.68f)
            val shadowRadius = (w * 0.68f).coerceAtLeast(1f)
            shadowShader = android.graphics.RadialGradient(
                cx,
                h * 0.58f,
                shadowRadius,
                intArrayOf(
                    deepShadowColor.copy(alpha = 0.62f).toArgb(),
                    deepShadowColor.copy(alpha = 0.28f).toArgb(),
                    android.graphics.Color.TRANSPARENT
                ),
                floatArrayOf(0.0f, 0.64f, 1.0f),
                android.graphics.Shader.TileMode.CLAMP
            )
            shadowPaint.shader = shadowShader

            val rimCyan = lerp(accentSecondary, Color(0xFF00F0FF), 0.58f)
            val rimMagenta = lerp(accentPrimary, Color(0xFFFF3E8E), 0.52f)
            val rimViolet = lerp(accentPrimary, Color(0xFFA29BFE), 0.50f)
            rimLinearShader = android.graphics.LinearGradient(
                0f,
                cy,
                w,
                cy,
                intArrayOf(
                    Color.White.copy(alpha = 0.72f).toArgb(),
                    rimCyan.copy(alpha = 0.68f).toArgb(),
                    rimMagenta.copy(alpha = 0.62f).toArgb(),
                    rimViolet.copy(alpha = 0.66f).toArgb(),
                    Color.White.copy(alpha = 0.54f).toArgb()
                ),
                floatArrayOf(0.00f, 0.25f, 0.50f, 0.75f, 1.00f),
                android.graphics.Shader.TileMode.CLAMP
            )
            outerRimPaint.shader = rimLinearShader
            outerRimPaint.strokeWidth = 1.8f * density

            innerRimShader = android.graphics.LinearGradient(
                0f,
                0f,
                w,
                h,
                intArrayOf(
                    rimCyan.copy(alpha = 0.26f).toArgb(),
                    Color.White.copy(alpha = 0.16f).toArgb(),
                    rimMagenta.copy(alpha = 0.22f).toArgb()
                ),
                floatArrayOf(0f, 0.5f, 1f),
                android.graphics.Shader.TileMode.CLAMP
            )
            innerRimPaint.shader = innerRimShader
            innerRimPaint.strokeWidth = 0.85f * density
        }

        // 4. 512x512 4 层旋转棱镜彩虹圆角方框纹理：避免 80ms 频繁 UI 线程烘焙，仅在几何变更、>=260ms 温和中段或稳态防抖后精确烘焙
        if (needFrameBitmapRebake) {
            lastFrameBakeNanos = nowNanos
            lastFramePrimaryExactArgb = pExact
            lastFrameSecondaryExactArgb = sExact
            val prismGold = lerp(lerp(accentPrimary, Color(0xFFFFD166), 0.48f), Color.White, 0.20f)
            val frameCyanArgb = prismCyan.toArgb()
            val frameMagentaArgb = prismMagenta.toArgb()
            val frameVioletArgb = prismViolet.toArgb()

            framePadPx = 14f * density
            bakedRotatingFrameBitmap = bakeRotatingPrismaticFrame(
                w = w,
                h = h,
                cornerPx = cornerPx,
                density = density,
                padPx = framePadPx,
                reuseBitmap = bakedRotatingFrameBitmap,
                sweepColors = intArrayOf(
                    frameCyanArgb,
                    lerp(accentPrimary, Color.White, 0.18f).toArgb(),
                    frameMagentaArgb,
                    prismGold.toArgb(),
                    frameVioletArgb,
                    lerp(accentSecondary, Color.White, 0.18f).toArgb(),
                    Color.White.copy(alpha = 0.94f).toArgb(),
                    frameCyanArgb
                ),
                sweepPositions = floatArrayOf(0.00f, 0.16f, 0.33f, 0.50f, 0.66f, 0.83f, 0.92f, 1.00f)
            )
        }
    }

    private fun bakeSoftDispersionHaloMask(
        w: Float,
        h: Float,
        cornerPx: Float,
        density: Float,
        padPx: Float,
        reuseBitmap: android.graphics.Bitmap? = null
    ): android.graphics.Bitmap? = runCatching {
        val logicalW = (w + padPx * 2f).coerceAtLeast(1f)
        val logicalH = (h + padPx * 2f).coerceAtLeast(1f)
        val maxDim = maxOf(logicalW, logicalH)
        val targetMaxTex = 256f
        val scale = (targetMaxTex / maxDim).coerceAtMost(1f)
        val texW = (logicalW * scale).roundToInt().coerceIn(64, 256)
        val texH = (logicalH * scale).roundToInt().coerceIn(64, 256)

        val bmp = if (
            reuseBitmap != null &&
            !reuseBitmap.isRecycled &&
            reuseBitmap.isMutable &&
            reuseBitmap.width == texW &&
            reuseBitmap.height == texH &&
            reuseBitmap.config == android.graphics.Bitmap.Config.ARGB_8888
        ) {
            reuseBitmap.eraseColor(android.graphics.Color.TRANSPARENT)
            reuseBitmap
        } else {
            android.graphics.Bitmap.createBitmap(texW, texH, android.graphics.Bitmap.Config.ARGB_8888)
        }
        val canvas = android.graphics.Canvas(bmp)
        canvas.scale(texW / logicalW, texH / logicalH)

        val fillPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.FILL
            color = android.graphics.Color.WHITE
        }
        val r = android.graphics.RectF()
        val maxSpreadPx = 28f * density
        val shellCount = 7
        for (i in shellCount downTo 1) {
            val t = i.toFloat() / shellCount.toFloat()
            val outset = maxSpreadPx * t
            val shellAlpha = ((1f - t * 0.76f) * (1f - t * 0.76f) * 0.155f).coerceIn(0.010f, 0.20f)
            val rCorner = (cornerPx + outset).coerceAtLeast(4f)
            fillPaint.alpha = (shellAlpha * 255f).roundToInt().coerceIn(1, 255)
            r.set(padPx - outset, padPx - outset, padPx + w + outset, padPx + h + outset)
            canvas.drawRoundRect(r, rCorner, rCorner, fillPaint)
        }
        bmp
    }.getOrNull()

    private fun bakeRotatingPrismaticFrame(
        w: Float,
        h: Float,
        cornerPx: Float,
        density: Float,
        padPx: Float,
        reuseBitmap: android.graphics.Bitmap? = null,
        sweepColors: IntArray,
        sweepPositions: FloatArray
    ): android.graphics.Bitmap? = runCatching {
        val logicalW = (w + padPx * 2f).coerceAtLeast(1f)
        val logicalH = (h + padPx * 2f).coerceAtLeast(1f)
        val maxDim = maxOf(logicalW, logicalH)
        val targetMaxTex = 512f
        val scale = (targetMaxTex / maxDim).coerceAtMost(1f)
        val texW = (logicalW * scale).roundToInt().coerceIn(96, 512)
        val texH = (logicalH * scale).roundToInt().coerceIn(96, 512)

        val bmp = if (
            reuseBitmap != null &&
            !reuseBitmap.isRecycled &&
            reuseBitmap.isMutable &&
            reuseBitmap.width == texW &&
            reuseBitmap.height == texH &&
            reuseBitmap.config == android.graphics.Bitmap.Config.ARGB_8888
        ) {
            reuseBitmap.eraseColor(android.graphics.Color.TRANSPARENT)
            reuseBitmap
        } else {
            android.graphics.Bitmap.createBitmap(texW, texH, android.graphics.Bitmap.Config.ARGB_8888)
        }
        val canvas = android.graphics.Canvas(bmp)
        canvas.scale(texW / logicalW, texH / logicalH)

        val centerX = logicalW * 0.5f
        val centerY = logicalH * 0.5f
        val strokePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            shader = android.graphics.SweepGradient(centerX, centerY, sweepColors, sweepPositions)
        }
        val r = android.graphics.RectF()
        for (ring in 1..4) {
            val ringOutset = (1.2f + ring * 2.1f) * density
            val ringAlpha = (0.44f / ring).coerceIn(0.05f, 0.48f)
            val strokeW = (5.2f - ring * 0.9f).coerceAtLeast(1.2f) * density
            strokePaint.strokeWidth = strokeW
            strokePaint.alpha = (ringAlpha * 255f).roundToInt().coerceIn(1, 255)
            val rCorner = (cornerPx + ringOutset).coerceAtLeast(4f)
            r.set(padPx - ringOutset, padPx - ringOutset, padPx + w + ringOutset, padPx + h + ringOutset)
            canvas.drawRoundRect(r, rCorner, rCorner, strokePaint)
        }
        bmp
    }.getOrNull()

    fun applyRimRotation(deg: Float, cx: Float, cy: Float) {
        rotMatrix.setRotate(deg, cx, cy)
        rimLinearShader?.setLocalMatrix(rotMatrix)
    }
}

private val SharedFallbackCoverShaderCache by lazy { RoundedCoverShaderCache() }

/**
 * 圆角封面多光谱棱镜边缘色散光晕绘制引擎 (Chromatic Dispersion Edge Halo):
 * - 100% 还原 v1.5.6 原版视觉：7 层二次方柔和弥散三通道色散光晕 + 封面下方 4 层旋转棱镜圆角流光方框；
 * - 100% 硬件纹理渲染路径（单次离屏预烘焙纹理 + GPU 旋转与滤色贴图），
 *   0 每帧 JNI Shader 分配、0 SW Path Mask 软件路径光栅化增长，60Hz/120Hz 全速丝滑零掉帧。
 */
internal fun DrawScope.drawRoundedCoverEdgeDispersionHalo(
    cornerPx: Float,
    accentPrimary: Color,
    accentSecondary: Color,
    dispersionPhase: Float,
    haloPulse: Float,
    isPlaying: Boolean,
    playTransition: Float = if (isPlaying) 1f else 0f,
    shaderCache: RoundedCoverShaderCache = SharedFallbackCoverShaderCache
) {
    val w = size.width
    val h = size.height
    if (w <= 4f || h <= 4f) return
    val p = playTransition.coerceIn(0f, 1f)
    val cx = w * 0.5f
    val cy = h * 0.5f
    val activityBoost = 0.66f + 0.34f * p

    shaderCache.ensurePrepared(
        w = w,
        h = h,
        cornerPx = cornerPx,
        density = density,
        accentPrimary = accentPrimary,
        accentSecondary = accentSecondary
    )

    val dispAmp = (3.8f + 2.7f * p).dp.toPx() * haloPulse * 0.65f
    val cyanDx = cos(dispersionPhase) * dispAmp
    val cyanDy = sin(dispersionPhase) * dispAmp
    val magentaDx = cos(dispersionPhase + 2.094f) * dispAmp
    val magentaDy = sin(dispersionPhase + 2.094f) * dispAmp
    val violetDx = cos(dispersionPhase + 4.188f) * dispAmp
    val violetDy = sin(dispersionPhase + 4.188f) * dispAmp

    val deg = ((dispersionPhase * 180f / PI.toFloat()) % 360f + 360f) % 360f

    drawIntoCanvas { canvas ->
        val nc = canvas.nativeCanvas
        val rect = shaderCache.rectF

        // 1. 底部深邃悬浮立体暗影（0 每帧 Shader 分配）
        val shadowPaint = shaderCache.shadowPaint
        shadowPaint.alpha = ((0.68f + 0.32f * p) * 255f).roundToInt().coerceIn(0, 255)
        nc.drawCircle(cx, h * 0.58f, (w * 0.68f).coerceAtLeast(1f), shadowPaint)

        // 2. 沿圆角矩形边缘展开的 7 层二次方羽化三通道色散光场（预烘焙柔光纹理 + 3 次纯 GPU 贴图）
        val softHaloBmp = shaderCache.bakedSoftHaloBitmap
        if (softHaloBmp != null && !softHaloBmp.isRecycled) {
            val halfW = (w * 0.5f + shaderCache.haloPadPx) * haloPulse
            val halfH = (h * 0.5f + shaderCache.haloPadPx) * haloPulse

            val cyanPaint = shaderCache.cyanHaloPaint
            cyanPaint.alpha = (activityBoost * 255f).roundToInt().coerceIn(0, 255)
            rect.set(cx + cyanDx - halfW, cy + cyanDy - halfH, cx + cyanDx + halfW, cy + cyanDy + halfH)
            nc.drawBitmap(softHaloBmp, null, rect, cyanPaint)

            val magentaPaint = shaderCache.magentaHaloPaint
            magentaPaint.alpha = (activityBoost * 0.95f * 255f).roundToInt().coerceIn(0, 255)
            rect.set(cx + magentaDx - halfW, cy + magentaDy - halfH, cx + magentaDx + halfW, cy + magentaDy + halfH)
            nc.drawBitmap(softHaloBmp, null, rect, magentaPaint)

            val violetPaint = shaderCache.violetHaloPaint
            violetPaint.alpha = (activityBoost * 0.92f * 255f).roundToInt().coerceIn(0, 255)
            rect.set(cx + violetDx - halfW, cy + violetDy - halfH, cx + violetDx + halfW, cy + violetDy + halfH)
            nc.drawBitmap(softHaloBmp, null, rect, violetPaint)
        }

        // 3. 封面下方旋转的 4 层棱镜彩虹圆角方框（预烘焙纹理 + 纯 GPU 矩阵旋转，零 SW Path Mask）
        val frameBmp = shaderCache.bakedRotatingFrameBitmap
        if (frameBmp != null && !frameBmp.isRecycled) {
            val framePaint = shaderCache.rotatingFramePaint
            framePaint.alpha = (activityBoost * 255f).roundToInt().coerceIn(0, 255)
            val halfFrameW = (w * 0.5f + shaderCache.framePadPx) * haloPulse
            val halfFrameH = (h * 0.5f + shaderCache.framePadPx) * haloPulse
            nc.save()
            nc.translate(cx, cy)
            nc.rotate(deg)
            rect.set(-halfFrameW, -halfFrameH, halfFrameW, halfFrameH)
            nc.drawBitmap(frameBmp, null, rect, framePaint)
            nc.restore()
        }
    }
}

/**
 * 圆角封面表层 2.5D 棱镜色散折射倒角高光边 (Prismatic Chamfered Bevel Rim)
 * 全链路复用预编译 LinearGradient + LocalMatrix 旋转，100% 还原 v1.5.6 斜向棱镜扫光且 0 JNI 分配。
 */
internal fun DrawScope.drawRoundedCoverPrismaticRim(
    cornerPx: Float,
    accentPrimary: Color,
    accentSecondary: Color,
    dispersionPhase: Float,
    isPlaying: Boolean,
    playTransition: Float = if (isPlaying) 1f else 0f,
    shaderCache: RoundedCoverShaderCache = SharedFallbackCoverShaderCache
) {
    val w = size.width
    val h = size.height
    if (w <= 4f || h <= 4f) return
    val p = playTransition.coerceIn(0f, 1f)
    val cx = w * 0.5f
    val cy = h * 0.5f

    shaderCache.ensurePrepared(
        w = w,
        h = h,
        cornerPx = cornerPx,
        density = density,
        accentPrimary = accentPrimary,
        accentSecondary = accentSecondary
    )

    val deg = ((dispersionPhase * 180f / PI.toFloat()) % 360f + 360f) % 360f
    val halfStroke = 0.9f * density
    val innerInset = 2.4f * density

    drawIntoCanvas { canvas ->
        val nc = canvas.nativeCanvas
        val rect = shaderCache.rectF

        // 1. 表层微受光柔面与暗角
        nc.drawRect(0f, 0f, w, h, shaderCache.surfaceSheenPaint)

        // 2. 外沿多光谱棱镜色散折射高光边框（预编译 LinearGradient + LocalMatrix 旋转）
        shaderCache.applyRimRotation(deg, cx, cy)
        val outerPaint = shaderCache.outerRimPaint
        outerPaint.alpha = ((0.66f + 0.34f * p) * 255f).roundToInt().coerceIn(0, 255)
        rect.set(halfStroke, halfStroke, w - halfStroke, h - halfStroke)
        val outerR = (cornerPx - halfStroke).coerceAtLeast(2f)
        nc.drawRoundRect(rect, outerR, outerR, outerPaint)

        // 3. 内侧晶莹次级折射细线
        rect.set(innerInset, innerInset, w - innerInset, h - innerInset)
        val innerR = (cornerPx - innerInset).coerceAtLeast(2f)
        nc.drawRoundRect(rect, innerR, innerR, shaderCache.innerRimPaint)
    }
}

@Composable
internal fun StaticRoundedSquareCoverView(
    coverUrl: String,
    isPlaying: Boolean,
    accentColor: Color,
    secondaryAccentColor: Color = ConceptCyanAccent,
    motionState: RoundedCoverMotionState? = null,
    coverSize: androidx.compose.ui.unit.Dp = 276.dp,
    cornerRadius: androidx.compose.ui.unit.Dp = 30.dp
) {
    val resolvedMotionState = motionState ?: rememberRoundedCoverMotionState(
        isPlaying = isPlaying,
        songKey = coverUrl
    )
    // 颜色渐变稳定后（180ms 防抖）执行单次精确同步补绘：
    // 过渡期不高频重烘焙 512x512 棱镜方框，稳态/暂停/减弱动态下确保 100% 精准命中最终封面主题色
    val finalColorSyncRevision = remember { mutableIntStateOf(0) }
    val primaryExactArgb = accentColor.toArgb()
    val secondaryExactArgb = secondaryAccentColor.toArgb()
    val latestAccentColorState = rememberUpdatedState(accentColor)
    val latestSecondaryAccentColorState = rememberUpdatedState(secondaryAccentColor)
    LaunchedEffect(primaryExactArgb, secondaryExactArgb, resolvedMotionState) {
        kotlinx.coroutines.delay(180L)
        if (resolvedMotionState.shaderCache.hasPendingColorUpdate(
                latestAccentColorState.value,
                latestSecondaryAccentColorState.value
            )
        ) {
            resolvedMotionState.shaderCache.requestExactColorSync()
            finalColorSyncRevision.intValue++
        }
    }

    // 100% 延迟至 graphicsLayer / drawBehind / drawWithContent 绘制阶段读取相位、缩放与主题色，播放期 0 次重组
    Box(
        modifier = Modifier
            .size(coverSize)
            .graphicsLayer {
                val s = resolvedMotionState.coverScale
                scaleX = s
                scaleY = s
                clip = false
            }
            .drawBehind {
                @Suppress("UNUSED_VARIABLE")
                val syncRev = finalColorSyncRevision.intValue
                drawRoundedCoverEdgeDispersionHalo(
                    cornerPx = cornerRadius.toPx(),
                    accentPrimary = latestAccentColorState.value,
                    accentSecondary = latestSecondaryAccentColorState.value,
                    dispersionPhase = resolvedMotionState.dispersionPhase,
                    haloPulse = resolvedMotionState.haloPulse,
                    isPlaying = isPlaying,
                    playTransition = resolvedMotionState.playTransition,
                    shaderCache = resolvedMotionState.shaderCache
                )
            }
            .clip(RoundedCornerShape(cornerRadius))
            .background(Color(0xFF151A26))
            .drawWithContent {
                @Suppress("UNUSED_VARIABLE")
                val syncRev = finalColorSyncRevision.intValue
                drawContent()
                drawRoundedCoverPrismaticRim(
                    cornerPx = cornerRadius.toPx(),
                    accentPrimary = latestAccentColorState.value,
                    accentSecondary = latestSecondaryAccentColorState.value,
                    dispersionPhase = resolvedMotionState.dispersionPhase,
                    isPlaying = isPlaying,
                    playTransition = resolvedMotionState.playTransition,
                    shaderCache = resolvedMotionState.shaderCache
                )
            },
        contentAlignment = Alignment.Center
    ) {
        Crossfade(
            targetState = coverUrl,
            animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
            label = "squareCoverArtworkCrossfade"
        ) { activeCoverUrl ->
            val squareCoverModel = rememberOptimizedAsyncImageModel(
                rawUrl = activeCoverUrl,
                sizePx = 640,
                targetCdnSize = "480"
            )
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                if (squareCoverModel != null) {
                    AsyncImage(
                        model = squareCoverModel,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.4f),
                        modifier = Modifier.size(68.dp)
                    )
                }
            }
        }
    }
}
