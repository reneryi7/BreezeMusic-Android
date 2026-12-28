package com.concept.music.ui.components

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntSize
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.argbToOklab as themeArgbToOklab
import com.concept.music.ui.theme.lerpOklabToArgb as themeLerpOklabToArgb
import com.concept.music.ui.theme.linearToSrgbFast
import com.concept.music.ui.theme.oklabToArgb
import com.concept.music.ui.theme.rememberIsPowerSaveMode
import com.concept.music.ui.theme.rememberIsScreenActiveAndVisible
import com.concept.music.ui.theme.smoothstepFloat
import com.concept.music.ui.viewmodel.PlayerBackgroundStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt


/**
 * 重构版多模式沉浸式动态背景组件（全四模式 Draw-Phase 零重组双槽 OKLab 溶色 + 零 FBO 硬件 Scissor 裁剪 + API 33+ 单 Pass AGSL 丝绸极光）：
 * - [renderActive]：由上层播放页可见性、全屏遮挡（评论/音效/海报/预览等）共同决定；为 false 时立即停止帧循环与频谱采样。
 */
@Composable
internal fun NowPlayingSelectableBackground(
    coverUrl: String,
    backgroundStyle: PlayerBackgroundStyle,
    isPlaying: Boolean,
    showLyricView: Boolean,
    dimAlpha: Float,
    meshColorPrimary: Color,
    meshColorSecondary: Color,
    meshColorTertiary: Color = Color(0xFF191B38),
    accentPrimary: Color,
    accentSecondary: Color,
    accentTertiary: Color = ConceptVioletAccent,
    maxFps: Int = 0,
    enableAnimatedEffect: Boolean = true,
    renderActive: Boolean = true,
    songKey: String = "",
    focalNormCenterProvider: (() -> Offset?)? = null
) {
    val context = LocalContext.current
    val isScreenVisible = rememberIsScreenActiveAndVisible()
    val isPowerSaveMode = rememberIsPowerSaveMode()
    val reducedMotionEnabled = LocalReducedMotionEnabled.current

    val effectiveRenderActive = renderActive && isScreenVisible && enableAnimatedEffect
    val paletteTransitionDurationSec = if (reducedMotionEnabled) {
        AmbientBackgroundSimulation.REDUCED_MOTION_CROSSFADE_DURATION_SEC
    } else {
        AmbientBackgroundSimulation.PALETTE_CROSSFADE_DURATION_SEC
    }

    // 仿真状态与原生着色器池持久常驻，切歌或暂停恢复均平滑衔接不重置
    val simulation = remember { AmbientBackgroundSimulation() }
    val shaderPool = remember { AmbientShaderPool() }
    DisposableEffect(Unit) {
        onDispose {
            shaderPool.release()
        }
    }

    // 仅在 Canvas Draw-Phase 读取的帧版本号，确保 120 FPS 渲染期间 0 次 Recomposition
    var frameRevision by remember { mutableLongStateOf(0L) }
    val paletteSettleRevisionState = remember { mutableLongStateOf(0L) }
    var paletteWakeRevision by remember { mutableLongStateOf(0L) }
    var lastAppliedStyle by remember { mutableStateOf<PlayerBackgroundStyle?>(null) }

    val targetPaletteSig = shaderPool.computePaletteSignature(
        meshPrimary = meshColorPrimary,
        meshSecondary = meshColorSecondary,
        meshTertiary = meshColorTertiary,
        accentPrimary = accentPrimary,
        accentSecondary = accentSecondary,
        accentTertiary = accentTertiary
    )

    // 切歌音频连续性通知（仅在曲目实际变更时触发，冷启动首曲不误触）
    val lastTrackedSongKey = remember { mutableListOf<String>() }
    val latestIsPlayingForTrack by rememberUpdatedState(isPlaying)
    LaunchedEffect(songKey) {
        if (songKey.isBlank()) return@LaunchedEffect
        val prev = lastTrackedSongKey.firstOrNull()
        if (prev != null && prev != songKey) {
            if (backgroundStyle == PlayerBackgroundStyle.RHYTHM_HALO) {
                simulation.notifyTrackChanged(isPlaying = latestIsPlayingForTrack)
            }
        }
        lastTrackedSongKey.clear()
        lastTrackedSongKey.add(songKey)
    }

    val latestShowLyric by rememberUpdatedState(showLyricView)
    val latestDimAlpha by rememberUpdatedState(dimAlpha)
    val latestCoverLandscapeRef = remember { booleanArrayOf(false) }

    // 全四模式统一 Draw-Phase 双槽 OKLab 溶色触发器（零 90ms/120ms 丢色、C0 连续打断快照、静态模式直落）
    LaunchedEffect(backgroundStyle, targetPaletteSig, enableAnimatedEffect) {
        val styleSwitched = lastAppliedStyle != null && lastAppliedStyle != backgroundStyle
        lastAppliedStyle = backgroundStyle
        if (backgroundStyle != PlayerBackgroundStyle.FLUID_AURORA) {
            shaderPool.trimFluidOffscreenResources()
        }
        if (backgroundStyle != PlayerBackgroundStyle.STARLIGHT_NEBULA) {
            shaderPool.trimStarlightOffscreenResources()
        }
        val forceImmediate = !enableAnimatedEffect || styleSwitched

        val started = when (backgroundStyle) {
            PlayerBackgroundStyle.FLUID_AURORA -> shaderPool.ensureFluidDualSlotPalette(
                meshPrimary = meshColorPrimary,
                meshSecondary = meshColorSecondary,
                meshTertiary = meshColorTertiary,
                accentPrimary = accentPrimary,
                accentSecondary = accentSecondary,
                accentTertiary = accentTertiary,
                currentTransitionProgress = simulation.paletteTransitionProgress,
                forceImmediateSwap = forceImmediate
            )
            PlayerBackgroundStyle.RHYTHM_HALO -> shaderPool.ensureRhythmDualSlotPaletteAsync(
                meshPrimary = meshColorPrimary,
                meshSecondary = meshColorSecondary,
                meshTertiary = meshColorTertiary,
                accentPrimary = accentPrimary,
                accentSecondary = accentSecondary,
                accentTertiary = accentTertiary,
                currentTransitionProgress = simulation.paletteTransitionProgress,
                forceImmediateSwap = forceImmediate
            )
            PlayerBackgroundStyle.STARLIGHT_NEBULA -> shaderPool.ensureStarlightDualSlotPaletteAsync(
                meshPrimary = meshColorPrimary,
                meshSecondary = meshColorSecondary,
                meshTertiary = meshColorTertiary,
                accentPrimary = accentPrimary,
                accentSecondary = accentSecondary,
                accentTertiary = accentTertiary,
                currentTransitionProgress = simulation.paletteTransitionProgress,
                forceImmediateSwap = forceImmediate
            )
            PlayerBackgroundStyle.COVER_BLUR -> shaderPool.ensureCoverBlurDualSlotScrim(
                meshPrimary = meshColorPrimary,
                meshSecondary = meshColorSecondary,
                showLyricView = latestShowLyric,
                dimAlpha = latestDimAlpha,
                isLandscape = latestCoverLandscapeRef[0],
                currentTransitionProgress = simulation.paletteTransitionProgress,
                forceImmediateSwap = forceImmediate
            )
        }
        if (started && enableAnimatedEffect) {
            simulation.startPaletteTransition()
            paletteWakeRevision++
        } else if (forceImmediate) {
            simulation.finishPaletteTransitionImmediate()
        }
        paletteSettleRevisionState.longValue++
    }

    // COVER_BLUR 专属歌词页/暗度切换平滑暗幕溶色（其他 3 种模式由 Draw-Phase 实时响应，不重建色板）
    LaunchedEffect(backgroundStyle, showLyricView, dimAlpha, enableAnimatedEffect) {
        if (backgroundStyle != PlayerBackgroundStyle.COVER_BLUR) return@LaunchedEffect
        val forceImmediate = !enableAnimatedEffect
        val started = shaderPool.ensureCoverBlurDualSlotScrim(
            meshPrimary = meshColorPrimary,
            meshSecondary = meshColorSecondary,
            showLyricView = showLyricView,
            dimAlpha = dimAlpha,
            isLandscape = latestCoverLandscapeRef[0],
            currentTransitionProgress = simulation.paletteTransitionProgress,
            forceImmediateSwap = forceImmediate
        )
        if (started && enableAnimatedEffect) {
            simulation.startPaletteTransition()
            paletteWakeRevision++
        } else if (forceImmediate) {
            simulation.finishPaletteTransitionImmediate()
        }
        paletteSettleRevisionState.longValue++
    }

    val latestStyle by rememberUpdatedState(backgroundStyle)
    val latestIsPlaying by rememberUpdatedState(isPlaying)
    val latestFocalProvider by rememberUpdatedState(focalNormCenterProvider)
    val latestTransitionDurationSec by rememberUpdatedState(paletteTransitionDurationSec)

    // 三端统一按需门控 DSP 频谱遥测：仅在播放页真正可见、处于播放态且为三款动态背景时通过引用计数激活采样；
    // 律动光晕为强实时遥测（立刻退出硬件 Offload），流体极光/暗夜星尘为轻呼吸遥测（亮屏不强拆在途 Offload，消除亮屏微顿）
    DisposableEffect(effectiveRenderActive, isPlaying, backgroundStyle) {
        val wantTelemetry = effectiveRenderActive && isPlaying && backgroundStyle != PlayerBackgroundStyle.COVER_BLUR
        val urgentOffloadExit = backgroundStyle == PlayerBackgroundStyle.RHYTHM_HALO
        if (wantTelemetry) {
            com.concept.music.service.AudioRhythmTelemetry.acquireConsumer(urgentOffloadExit = urgentOffloadExit)
        }
        onDispose {
            if (wantTelemetry) {
                com.concept.music.service.AudioRhythmTelemetry.releaseConsumer(urgentOffloadExit = urgentOffloadExit)
            }
        }
    }

    val targetFps = resolveAmbientBackgroundTargetFps(
        explicitMaxFps = maxFps,
        isPowerSaveMode = isPowerSaveMode
    )

    // 严格受 effectiveRenderActive 门控：不在播放页、被全屏浮层遮挡、息屏、暂停静定或 COVER_BLUR 溶色收敛后立即退出循环 (0 FPS)
    LaunchedEffect(backgroundStyle, isPlaying, effectiveRenderActive, targetFps, paletteWakeRevision) {
        if (!effectiveRenderActive) {
            return@LaunchedEffect
        }
        val shouldStartLoop = when (backgroundStyle) {
            PlayerBackgroundStyle.COVER_BLUR -> simulation.isPaletteTransitioning()
            else -> isPlaying ||
                simulation.playMomentum > 0.002f ||
                simulation.isPaletteTransitioning() ||
                (backgroundStyle == PlayerBackgroundStyle.FLUID_AURORA &&
                    (simulation.fluidAudioBloom > 0.002f || simulation.fluidBassBreath > 0.002f)) ||
                (backgroundStyle == PlayerBackgroundStyle.STARLIGHT_NEBULA &&
                    (simulation.starHighSparkle > 0.002f || simulation.starNebulaBloom > 0.002f)) ||
                (backgroundStyle == PlayerBackgroundStyle.RHYTHM_HALO &&
                    (simulation.liveBassEnergy > 0.09f ||
                        simulation.liveBeatImpulse > 0.005f ||
                        abs(simulation.macroAuraBloom - 0.16f) > 0.006f ||
                        simulation.hasActiveRhythmShockwaves()))
        }
        if (!shouldStartLoop) {
            return@LaunchedEffect
        }

        // 全设备默认原生满帧 VSYNC（60Hz/120Hz+），仅在省电模式或显式限帧（targetFps > 0）时主动降频；
        // 低帧率档（如 24/30fps）先挂起协程休眠一个帧间隔再接入 withFrameNanos，彻底消除 120Hz Choreographer 无效空唤醒
        val effectiveLoopFps = if (targetFps > 0) targetFps.coerceIn(10, 120) else 0
        val frameIntervalMs = if (effectiveLoopFps > 0) (1000L / effectiveLoopFps).coerceAtLeast(8L) else 0L
        val minFrameIntervalNanos = if (effectiveLoopFps > 0) {
            val rawIntervalNanos = 1_000_000_000L / effectiveLoopFps
            (rawIntervalNanos - 2_000_000L).coerceAtLeast(0L)
        } else {
            0L
        }
        var lastNanos = 0L
        var lastEmittedNanos = 0L
        var lastEmitSystemNanos = 0L

        while (isActive) {
            if (frameIntervalMs > 0L && lastEmitSystemNanos > 0L) {
                val elapsedMs = (System.nanoTime() - lastEmitSystemNanos) / 1_000_000L
                val sleepMs = frameIntervalMs - elapsedMs - 2L
                if (sleepMs > 0L) {
                    kotlinx.coroutines.delay(sleepMs)
                }
            }
            var keepRunning = false
            withFrameNanos { nanos ->
                if (minFrameIntervalNanos > 0L && lastEmittedNanos > 0L && (nanos - lastEmittedNanos) < minFrameIntervalNanos) {
                    keepRunning = true
                    return@withFrameNanos
                }
                lastEmittedNanos = nanos
                lastEmitSystemNanos = System.nanoTime()
                val dt = if (lastNanos == 0L) 0.0083f else ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0.001f, 0.08f)
                lastNanos = nanos

                val styleNow = latestStyle
                val playingNow = latestIsPlaying
                val telemetryActive = styleNow != PlayerBackgroundStyle.COVER_BLUR &&
                    playingNow &&
                    com.concept.music.service.AudioRhythmTelemetry.isActive()

                keepRunning = simulation.step(
                    dtSec = dt,
                    isPlaying = playingNow,
                    style = styleNow,
                    telemetryActive = telemetryActive,
                    rawTelemetryBass = if (telemetryActive) com.concept.music.service.AudioRhythmTelemetry.bassEnergy else 0f,
                    rawTelemetryMid = if (telemetryActive) com.concept.music.service.AudioRhythmTelemetry.midEnergy else 0f,
                    rawTelemetryHigh = if (telemetryActive) com.concept.music.service.AudioRhythmTelemetry.highEnergy else 0f,
                    rawTelemetryBeat = if (telemetryActive) com.concept.music.service.AudioRhythmTelemetry.beatImpulse else 0f,
                    paletteTransitionDurationSec = latestTransitionDurationSec
                )
                if (!simulation.isPaletteTransitioning() && shaderPool.hasAnyPendingIncoming()) {
                    shaderPool.commitAllIncomingBanks()
                }
                frameRevision++
            }
            if (!keepRunning) {
                break
            }
        }
    }

    // 采用 AnimatedContent + 零 FBO 硬件 Scissor clipToBounds() 包裹四种背景预设，彻底消除退场越界色彩层
    val bgStyleTransitionMs = if (com.concept.music.ui.theme.LocalReducedMotionEnabled.current) 100 else 420
    AnimatedContent(
        targetState = backgroundStyle,
        transitionSpec = {
            fadeIn(animationSpec = tween(durationMillis = bgStyleTransitionMs, easing = FastOutSlowInEasing))
                .togetherWith(fadeOut(animationSpec = tween(durationMillis = bgStyleTransitionMs, easing = FastOutSlowInEasing)))
        },
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds(),
        label = "NowPlayingBackgroundStyleTransition"
    ) { activeStyle ->
        Box(modifier = Modifier.fillMaxSize()) {
            when (activeStyle) {
                PlayerBackgroundStyle.COVER_BLUR -> {
                    if (coverUrl.isNotEmpty()) {
                        val bgImageModel = remember(coverUrl, context) {
                            val normalizedBg = normalizeKugouThumbUrl(coverUrl, "400").ifBlank { coverUrl }
                            val managedLocal = com.concept.music.data.repository.PlaylistCoverOverrideRepository
                                .resolveVerifiedManagedCoverFile(context, normalizedBg)
                            ImageRequest.Builder(context)
                                .data(managedLocal ?: normalizedBg)
                                .size(400, 400)
                                .precision(coil.size.Precision.INEXACT)
                                .memoryCacheKey("${normalizedBg}_s400")
                                .diskCacheKey(normalizedBg)
                                .allowHardware(Build.VERSION.SDK_INT < 34)
                                .crossfade(160)
                                .build()
                        }
                        AsyncImage(
                            model = bgImageModel,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            filterQuality = FilterQuality.Medium,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    // Draw-Phase 双槽暗幕位图交叉淡化（每切歌最多烘焙 1 张 128KB Bitmap，收敛后 0 FPS）
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        @Suppress("UNUSED_VARIABLE")
                        val rev = frameRevision
                        @Suppress("UNUSED_VARIABLE")
                        val settleRev = paletteSettleRevisionState.longValue
                        val dstW = size.width.roundToInt().coerceAtLeast(1)
                        val dstH = size.height.roundToInt().coerceAtLeast(1)
                        val isLandscapeCanvas = dstW > dstH
                        if (latestCoverLandscapeRef[0] != isLandscapeCanvas || shaderPool.coverBlurCurScrim == null) {
                            latestCoverLandscapeRef[0] = isLandscapeCanvas
                            shaderPool.ensureCoverBlurDualSlotScrim(
                                meshPrimary = meshColorPrimary,
                                meshSecondary = meshColorSecondary,
                                showLyricView = showLyricView,
                                dimAlpha = dimAlpha,
                                isLandscape = isLandscapeCanvas,
                                currentTransitionProgress = 1f,
                                forceImmediateSwap = true
                            )
                        }
                        val curScrim = shaderPool.coverBlurCurScrim ?: return@Canvas
                        val incScrim = shaderPool.coverBlurIncScrim
                        val rawBlend = if (incScrim != null) simulation.paletteTransitionProgress.coerceIn(0f, 1f) else 0f
                        val isCrossfading = incScrim != null && rawBlend > 0.001f && rawBlend < 0.999f
                        val dstSize = IntSize(dstW, dstH)

                        if (!isCrossfading || incScrim == null) {
                            drawImage(
                                image = curScrim,
                                dstSize = dstSize,
                                filterQuality = FilterQuality.Medium
                            )
                        } else {
                            val u = smoothstepFloat(0f, 1f, rawBlend)
                            val alphaOld = (1f - u).coerceIn(0f, 1f).pow(0.88f)
                            val alphaNew = u.coerceIn(0f, 1f).pow(0.88f)
                            if (alphaOld > 0.004f) {
                                drawImage(
                                    image = curScrim,
                                    dstSize = dstSize,
                                    alpha = alphaOld,
                                    filterQuality = FilterQuality.Medium
                                )
                            }
                            if (alphaNew > 0.004f) {
                                drawImage(
                                    image = incScrim,
                                    dstSize = dstSize,
                                    alpha = alphaNew,
                                    filterQuality = FilterQuality.Medium
                                )
                            }
                        }
                    }
                }

                PlayerBackgroundStyle.FLUID_AURORA -> {
                    // 双气团液态丝绸流体引擎（API 33+ 降采样离屏 RenderNode AGSL 单 Pass 丝绸流场 + API 26–32 双气团动态交融气桥降级）
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        @Suppress("UNUSED_VARIABLE")
                        val rev = frameRevision
                        @Suppress("UNUSED_VARIABLE")
                        val settleRev = paletteSettleRevisionState.longValue
                        val w = size.width
                        val h = size.height
                        if (w <= 2f || h <= 2f) return@Canvas
                        val maxDim = maxOf(w, h)

                        if (!shaderPool.isFluidInitialized) {
                            shaderPool.ensureFluidDualSlotPalette(
                                meshPrimary = meshColorPrimary,
                                meshSecondary = meshColorSecondary,
                                meshTertiary = meshColorTertiary,
                                accentPrimary = accentPrimary,
                                accentSecondary = accentSecondary,
                                accentTertiary = accentTertiary,
                                currentTransitionProgress = 1f,
                                forceImmediateSwap = true
                            )
                        }

                        val rawBlend = simulation.paletteTransitionProgress.coerceIn(0f, 1f)
                        val lowBudget = targetFps in 1..30

                        drawIntoCanvas { canvas ->
                            val nc = canvas.nativeCanvas
                            nc.save()
                            nc.clipRect(0f, 0f, w, h)
                            try {
                                val drawnByAgsl = shaderPool.drawFluidSilkAgslIfSupported(
                                    nativeCanvas = nc,
                                    w = w,
                                    h = h,
                                    elapsedSec = simulation.elapsedSec,
                                    orbs = simulation.auroraOrbs,
                                    rawBlend = rawBlend,
                                    audioBloom = simulation.fluidAudioBloom,
                                    audioBass = simulation.fluidBassBreath,
                                    lowBudget = lowBudget
                                )
                                if (!drawnByAgsl) {
                                    shaderPool.ensureFluidCanvasBanksSynced()
                                    val curBank = shaderPool.fluidCanvasCurBank
                                    if (curBank != null) {
                                        val incBank = shaderPool.fluidCanvasIncBank
                                        val midBank = shaderPool.fluidCanvasMidBank
                                        val isCrossfading = shaderPool.isFluidCrossfading(rawBlend) && incBank != null
                                        val u = smoothstepFloat(0f, 1f, rawBlend)

                                        if (!isCrossfading || incBank == null) {
                                            shaderPool.drawUnitVerticalGradient(nc, curBank.bgLinearShader, w, h, 1f)
                                        } else if (midBank != null) {
                                            if (u <= 0.5f) {
                                                shaderPool.drawUnitVerticalGradient(nc, curBank.bgLinearShader, w, h, 1f)
                                                shaderPool.drawUnitVerticalGradient(nc, midBank.bgLinearShader, w, h, u * 2f)
                                            } else {
                                                shaderPool.drawUnitVerticalGradient(nc, midBank.bgLinearShader, w, h, 1f)
                                                shaderPool.drawUnitVerticalGradient(nc, incBank.bgLinearShader, w, h, (u - 0.5f) * 2f)
                                            }
                                        } else {
                                            shaderPool.drawUnitVerticalGradient(nc, curBank.bgLinearShader, w, h, 1f)
                                            shaderPool.drawUnitVerticalGradient(nc, incBank.bgLinearShader, w, h, u)
                                        }

                                        val orbs = simulation.auroraOrbs
                                        val canvasAudioLift = 1f + simulation.fluidAudioBloom * 0.14f
                                        shaderPool.enableScreenBlend(shaderPool.paint, allowLegacyApi26 = false)
                                        try {
                                            for (i in 0 until minOf(curBank.orbShaders.size, orbs.size)) {
                                                val orb = orbs[i]
                                                val cx = w * orb.normX
                                                val cy = h * orb.normY
                                                val baseR = maxDim * (orb.radiusRatio * 1.48f)
                                                val boostedAlpha = (orb.alphaScale * canvasAudioLift).coerceAtMost(1f)
                                                if (!isCrossfading || incBank == null) {
                                                    shaderPool.drawTransformedOrb(
                                                        nativeCanvas = nc,
                                                        shader = curBank.orbShaders[i],
                                                        cx = cx,
                                                        cy = cy,
                                                        baseRadius = baseR,
                                                        scaleX = orb.scaleX,
                                                        scaleY = orb.scaleY,
                                                        rotationDeg = orb.rotationDeg,
                                                        alphaScale = boostedAlpha
                                                    )
                                                } else {
                                                    val bankA: FluidAuroraCanvasBank
                                                    val bankB: FluidAuroraCanvasBank
                                                    val localU: Float
                                                    if (midBank != null) {
                                                        if (u <= 0.5f) {
                                                            bankA = curBank; bankB = midBank; localU = u * 2f
                                                        } else {
                                                            bankA = midBank; bankB = incBank; localU = (u - 0.5f) * 2f
                                                        }
                                                    } else {
                                                        bankA = curBank; bankB = incBank; localU = u
                                                    }
                                                    val wA = (1f - localU).coerceIn(0f, 1f)
                                                    val wB = localU.coerceIn(0f, 1f)
                                                    if (wA > 0.004f) {
                                                        shaderPool.drawTransformedOrb(
                                                            nc, bankA.orbShaders[i], cx, cy, baseR,
                                                            orb.scaleX, orb.scaleY, orb.rotationDeg, boostedAlpha * wA
                                                        )
                                                    }
                                                    if (wB > 0.004f) {
                                                        shaderPool.drawTransformedOrb(
                                                            nc, bankB.orbShaders[i], cx, cy, baseR,
                                                            orb.scaleX, orb.scaleY, orb.rotationDeg, boostedAlpha * wB
                                                        )
                                                    }
                                                }
                                            }
                                            // 三团中任意一对靠近时各自平滑浮现动态交融光桥（消除单桥最近对切换瞬移）
                                            if (orbs.size >= 3) {
                                                val bankNow = if (!isCrossfading || incBank == null || u < 0.5f) curBank else incBank
                                                for (pi in 0 until 3) {
                                                    for (pj in (pi + 1) until 3) {
                                                        val oa = orbs[pi]
                                                        val ob = orbs[pj]
                                                        val dx = ob.normX - oa.normX
                                                        val dy = ob.normY - oa.normY
                                                        val pairDist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                                                        val mergeStrength = smoothstepFloat(0.50f, 0.16f, pairDist)
                                                        if (mergeStrength > 0.01f) {
                                                            val mx = w * (oa.normX + ob.normX) * 0.5f
                                                            val my = h * (oa.normY + ob.normY) * 0.5f
                                                            val bridgeDeg = wrapDeg(atan2((dy * h).toDouble(), (dx * w).toDouble()) / DEG_TO_RAD_D)
                                                            val bridgeR = maxDim * (0.28f + 0.14f * mergeStrength)
                                                            shaderPool.drawTransformedOrb(
                                                                nativeCanvas = nc,
                                                                shader = bankNow.bridgeShader,
                                                                cx = mx,
                                                                cy = my,
                                                                baseRadius = bridgeR,
                                                                scaleX = 1.42f,
                                                                scaleY = 0.72f,
                                                                rotationDeg = bridgeDeg,
                                                                alphaScale = mergeStrength * 0.72f
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        } finally {
                                            shaderPool.clearBlendMode(shaderPool.paint)
                                        }
                                    }
                                }
                            } finally {
                                nc.restore()
                            }
                        }

                        if (showLyricView) {
                            drawRect(color = Color(0xFF060911).copy(alpha = (dimAlpha * 0.48f).coerceIn(0.18f, 0.68f)))
                        }
                    }
                }

                PlayerBackgroundStyle.RHYTHM_HALO -> {
                    // 永续演化六层零分配 120Hz 声浪光环引擎 + 双槽/三关键帧径向波前 OKLab 丝滑切歌过渡 + 零 FBO 硬件 Scissor 裁剪
                    val portraitBottomScrim = remember {
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            0.66f to Color.Transparent,
                            1.0f to Color(0xFF040710).copy(alpha = 0.42f)
                        )
                    }
                    val landscapeRightScrim = remember {
                        Brush.horizontalGradient(
                            0.0f to Color.Transparent,
                            0.46f to Color.Transparent,
                            0.72f to Color(0xFF040710).copy(alpha = RHYTHM_HALO_LANDSCAPE_SCRIM_MID_ALPHA),
                            1.0f to Color(0xFF040710).copy(alpha = RHYTHM_HALO_LANDSCAPE_SCRIM_EDGE_ALPHA)
                        )
                    }
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        @Suppress("UNUSED_VARIABLE")
                        val rev = frameRevision
                        @Suppress("UNUSED_VARIABLE")
                        val settleRev = paletteSettleRevisionState.longValue
                        val w = size.width
                        val h = size.height
                        if (w <= 2f || h <= 2f) return@Canvas

                        val isLandscapeCanvas = w > h * 1.12f
                        // 优先采用封面舞台实测几何中心（圆角封面与黑胶唱片 100% 同圆心零偏移），竖屏全屏歌词页柔和回正至视觉居中
                        val measuredFocal = if (!showLyricView || isLandscapeCanvas) latestFocalProvider?.invoke() else null
                        val targetFocalX = measuredFocal?.x ?: (if (isLandscapeCanvas) 0.255f else 0.50f)
                        val targetFocalY = measuredFocal?.y ?: (
                            if (isLandscapeCanvas) 0.44f else if (showLyricView) 0.44f else 0.39f
                        )
                        val snapFocalNow = !isPlaying && simulation.playMomentum <= 0.002f && !simulation.isPaletteTransitioning()
                        simulation.resolveSmoothedFocal(
                            targetNormX = targetFocalX,
                            targetNormY = targetFocalY,
                            dtSec = 0.016f,
                            snapImmediate = snapFocalNow
                        )
                        val cx = w * simulation.smoothFocalNormX
                        val cy = h * simulation.smoothFocalNormY
                        val baseR = if (isLandscapeCanvas) {
                            minOf(w * 0.44f, h * 0.72f) * 0.44f
                        } else {
                            minOf(w, h) * 0.34f
                        }
                        val maxDim = maxOf(w, h)
                        val dpPx = density
                        val detailAttenuation = if (showLyricView && !isLandscapeCanvas) 0.64f else 1f
                        val isLowApi = Build.VERSION.SDK_INT <= Build.VERSION_CODES.R

                        // 确保冷启首帧一定具备 currentBank；切歌过渡由 LaunchedEffect 一次性建立 incomingBank
                        if (shaderPool.rhythmCurrentBank == null) {
                            shaderPool.ensureRhythmDualSlotPalette(
                                meshPrimary = meshColorPrimary,
                                meshSecondary = meshColorSecondary,
                                meshTertiary = meshColorTertiary,
                                accentPrimary = accentPrimary,
                                accentSecondary = accentSecondary,
                                accentTertiary = accentTertiary,
                                currentTransitionProgress = 1f,
                                forceImmediateSwap = true
                            )
                        }
                        val curBank = shaderPool.rhythmCurrentBank ?: return@Canvas
                        val incBank = shaderPool.rhythmIncomingBank
                        val midBundle = shaderPool.rhythmMidBundle
                        val rawBlend = if (incBank != null) simulation.paletteTransitionProgress.coerceIn(0f, 1f) else 0f
                        val isCrossfading = incBank != null && rawBlend > 0.001f && rawBlend < 0.999f

                        // 内到外径向波前溶色相位 + 可选 OKLab 中点关键帧（C0 连续零发灰、零额外 DrawCall）
                        val uInner = if (isCrossfading) smoothstepFloat(0.00f, 0.84f, rawBlend) else 0f
                        val uMid = if (isCrossfading) smoothstepFloat(0.07f, 0.92f, rawBlend) else 0f
                        val uOuter = if (isCrossfading) smoothstepFloat(0.14f, 1.00f, rawBlend) else 0f

                        val innerA: RhythmShaderBundle
                        val innerB: RhythmShaderBundle?
                        val localUInner: Float
                        val midA: RhythmShaderBundle
                        val midB: RhythmShaderBundle?
                        val localUMid: Float
                        val outerA: RhythmShaderBundle
                        val outerB: RhythmShaderBundle?
                        val localUOuter: Float
                        if (isCrossfading && incBank != null) {
                            if (midBundle != null) {
                                if (uInner <= 0.5f) {
                                    innerA = curBank.shaders; innerB = midBundle; localUInner = uInner * 2f
                                } else {
                                    innerA = midBundle; innerB = incBank.shaders; localUInner = (uInner - 0.5f) * 2f
                                }
                                if (uMid <= 0.5f) {
                                    midA = curBank.shaders; midB = midBundle; localUMid = uMid * 2f
                                } else {
                                    midA = midBundle; midB = incBank.shaders; localUMid = (uMid - 0.5f) * 2f
                                }
                                if (uOuter <= 0.5f) {
                                    outerA = curBank.shaders; outerB = midBundle; localUOuter = uOuter * 2f
                                } else {
                                    outerA = midBundle; outerB = incBank.shaders; localUOuter = (uOuter - 0.5f) * 2f
                                }
                            } else {
                                innerA = curBank.shaders; innerB = incBank.shaders; localUInner = uInner
                                midA = curBank.shaders; midB = incBank.shaders; localUMid = uMid
                                outerA = curBank.shaders; outerB = incBank.shaders; localUOuter = uOuter
                            }
                        } else {
                            innerA = curBank.shaders; innerB = null; localUInner = 0f
                            midA = curBank.shaders; midB = null; localUMid = 0f
                            outerA = curBank.shaders; outerB = null; localUOuter = 0f
                        }

                        val wOldInner = if (innerB != null) cos(localUInner * PI * 0.5).coerceAtLeast(0.0).pow(1.12).toFloat() else 1f
                        val wNewInner = if (innerB != null) sin(localUInner * PI * 0.5).coerceAtLeast(0.0).pow(1.12).toFloat() else 0f
                        val wOldMid = if (midB != null) cos(localUMid * PI * 0.5).coerceAtLeast(0.0).pow(1.12).toFloat() else 1f
                        val wNewMid = if (midB != null) sin(localUMid * PI * 0.5).coerceAtLeast(0.0).pow(1.12).toFloat() else 0f
                        val wOldOuter = if (outerB != null) cos(localUOuter * PI * 0.5).coerceAtLeast(0.0).pow(1.12).toFloat() else 1f
                        val wNewOuter = if (outerB != null) sin(localUOuter * PI * 0.5).coerceAtLeast(0.0).pow(1.12).toFloat() else 0f

                        // 切歌溶色期仅在循环外一次性预计算 3 组主色 + 5 组星尘 OKLab 插值色，避免粒子/短弧循环内重复反算
                        if (isCrossfading && incBank != null) {
                            for (slot in 0 until 3) {
                                val off = slot * 3
                                shaderPool.frameAccentMidColors[slot] = lerpOklabToArgb(curBank.accentLabs, off, incBank.accentLabs, off, uMid)
                                shaderPool.frameAccentOuterColors[slot] = lerpOklabToArgb(curBank.accentLabs, off, incBank.accentLabs, off, uOuter)
                            }
                            for (slot in 0 until 5) {
                                val off = slot * 3
                                shaderPool.frameSparkMidColors[slot] = lerpOklabToArgb(curBank.sparkLabs, off, incBank.sparkLabs, off, uMid)
                                shaderPool.frameSparkOuterColors[slot] = lerpOklabToArgb(curBank.sparkLabs, off, incBank.sparkLabs, off, uOuter)
                            }
                        }

                        val pulse = simulation.computeRhythmPulse()
                        val m = simulation.playMomentum
                        val bass = simulation.liveBassEnergy
                        val mid = simulation.liveMidEnergy
                        val high = simulation.liveHighEnergy
                        val beat = simulation.liveBeatImpulse
                        val splitFactor = simulation.rhythmBeatSplitFactor
                        val bloom = simulation.macroAuraBloom
                        val bloomGain = 0.86f + bloom * 0.28f
                        val t = simulation.elapsedSec
                        val phaseA = simulation.evolutionPhaseA
                        val phaseB = simulation.evolutionPhaseB
                        val phaseC = simulation.evolutionPhaseC
                        val phaseD = simulation.evolutionPhaseD
                        val innerDegUnbounded = simulation.rhythmInnerSweepDeg
                        val outerDegUnbounded = simulation.rhythmOuterSweepDeg

                        drawIntoCanvas { canvas ->
                            val nc = canvas.nativeCanvas
                            nc.save()
                            nc.clipRect(0f, 0f, w, h)
                            try {
                                // ===== L0A：深空三色垂直氛围基底（零离屏 FBO 直接硬件渐变 + C0 连续双槽溶色） =====
                                if (outerB == null) {
                                    shaderPool.drawUnitVerticalGradient(nc, outerA.bgLinearShader, w, h, 1f)
                                } else {
                                    val bgOldA = (1f - localUOuter).coerceIn(0f, 1f).pow(0.85f)
                                    val bgNewA = localUOuter.coerceIn(0f, 1f).pow(0.85f)
                                    shaderPool.drawUnitVerticalGradient(nc, outerA.bgLinearShader, w, h, bgOldA)
                                    shaderPool.drawUnitVerticalGradient(nc, outerB.bgLinearShader, w, h, bgNewA)
                                }

                                // ===== L0B：3 团无理频慢漂偏心三色星云（API 29+ SCREEN 光学通透叠加，finally 严守清态） =====
                                val bgOrbs = simulation.rhythmAmbientOrbs
                                val bassBreathScale = 1f + (bass * 0.08f + bloom * 0.06f) * m
                                val orbCount = if (isLowApi) minOf(2, bgOrbs.size) else bgOrbs.size
                                shaderPool.enableScreenBlend(shaderPool.paint, allowLegacyApi26 = false)
                                try {
                                    for (i in 0 until orbCount) {
                                        val orb = bgOrbs[i]
                                        val baseOrbAlpha = (orb.alphaScale * (0.76f + bloom * 0.22f)).coerceIn(0f, 1f)
                                        val ox = w * orb.normX
                                        val oy = h * orb.normY
                                        val orad = maxDim * orb.radiusRatio * bassBreathScale
                                        shaderPool.drawTransformedOrb(
                                            nativeCanvas = nc,
                                            shader = outerA.backdropShaders[i % outerA.backdropShaders.size],
                                            cx = ox,
                                            cy = oy,
                                            baseRadius = orad,
                                            scaleX = orb.scaleX,
                                            scaleY = orb.scaleY,
                                            rotationDeg = orb.rotationDeg,
                                            alphaScale = baseOrbAlpha * wOldOuter
                                        )
                                        if (outerB != null && wNewOuter > 0.004f) {
                                            shaderPool.drawTransformedOrb(
                                                nativeCanvas = nc,
                                                shader = outerB.backdropShaders[i % outerB.backdropShaders.size],
                                                cx = ox,
                                                cy = oy,
                                                baseRadius = orad,
                                                scaleX = orb.scaleX,
                                                scaleY = orb.scaleY,
                                                rotationDeg = orb.rotationDeg,
                                                alphaScale = baseOrbAlpha * wNewOuter
                                            )
                                        }
                                    }
                                } finally {
                                    shaderPool.clearBlendMode(shaderPool.paint)
                                }

                                // ===== L1–L5 光学日冕提纯（统一 API 29+ SCREEN 真实光学叠加，精简拥挤细线、强化日冕体积光与带光尾节拍波纹） =====
                                shaderPool.enableScreenBlend(shaderPool.paint, allowLegacyApi26 = false)
                                shaderPool.enableScreenBlend(shaderPool.rhythmStrokePaint, allowLegacyApi26 = false)
                                shaderPool.enableScreenBlend(shaderPool.rhythmGlowStrokePaint, allowLegacyApi26 = false)
                                shaderPool.enableScreenBlend(shaderPool.starCorePaint, allowLegacyApi26 = false)
                                try {
                                    // ===== L1：低频双核日冕柔雾体积光 + 宽域旋转日冕晕带 =====
                                    val haloScale = pulse * (1f - m) +
                                        (0.95f + bloom * 0.10f + bass * 0.24f + beat * 0.10f).coerceIn(0.92f, 1.32f) * m
                                    val outerHaloRot = wrapDeg(outerDegUnbounded * 0.25)
                                    val outerHaloAlpha = (0.72f + (bass * 0.22f + bloom * 0.14f) * m).coerceIn(0f, 0.98f)
                                    val coreHaloAlpha = (0.76f + (bass * 0.22f + beat * 0.11f + bloom * 0.10f) * m).coerceIn(0f, 1f)

                                    shaderPool.drawTransformedOrb(
                                        nativeCanvas = nc,
                                        shader = midA.outerHaloShader,
                                        cx = cx,
                                        cy = cy,
                                        baseRadius = baseR * 2.08f * haloScale,
                                        scaleX = 1.05f + 0.045f * cos(phaseA).toFloat(),
                                        scaleY = 0.95f + 0.045f * sin(phaseB).toFloat(),
                                        rotationDeg = outerHaloRot,
                                        alphaScale = outerHaloAlpha * wOldMid
                                    )
                                    if (midB != null && wNewMid > 0.004f) {
                                        shaderPool.drawTransformedOrb(
                                            nativeCanvas = nc,
                                            shader = midB.outerHaloShader,
                                            cx = cx,
                                            cy = cy,
                                            baseRadius = baseR * 2.08f * haloScale,
                                            scaleX = 1.05f + 0.045f * cos(phaseA).toFloat(),
                                            scaleY = 0.95f + 0.045f * sin(phaseB).toFloat(),
                                            rotationDeg = outerHaloRot,
                                            alphaScale = outerHaloAlpha * wNewMid
                                        )
                                    }

                                    shaderPool.drawTransformedOrb(
                                        nativeCanvas = nc,
                                        shader = innerA.coreHaloShader,
                                        cx = cx,
                                        cy = cy,
                                        baseRadius = baseR * 1.44f * haloScale,
                                        scaleX = 1f,
                                        scaleY = 1f,
                                        rotationDeg = 0f,
                                        alphaScale = coreHaloAlpha * wOldInner
                                    )
                                    if (innerB != null && wNewInner > 0.004f) {
                                        shaderPool.drawTransformedOrb(
                                            nativeCanvas = nc,
                                            shader = innerB.coreHaloShader,
                                            cx = cx,
                                            cy = cy,
                                            baseRadius = baseR * 1.44f * haloScale,
                                            scaleX = 1f,
                                            scaleY = 1f,
                                            rotationDeg = 0f,
                                            alphaScale = coreHaloAlpha * wNewInner
                                        )
                                    }

                                    // 宽域柔和旋转日冕光雾环带（令封面四周呈真实太阳日冕般通透晕染）
                                    val wideSweepRot = wrapDeg(innerDegUnbounded * 0.55)
                                    val wideGlowAlpha = (0.15f + (mid * 0.09f + bass * 0.06f + bloom * 0.05f) * m) * detailAttenuation
                                    shaderPool.drawSweepCircle(
                                        nativeCanvas = nc,
                                        shader = innerA.ringSweepShaders[0],
                                        cx = cx,
                                        cy = cy,
                                        radius = baseR * 1.18f * haloScale,
                                        rotationDeg = wideSweepRot,
                                        coreStrokePx = 0f,
                                        glowStrokePx = baseR * 0.44f,
                                        coreAlpha = 0f,
                                        glowAlpha = wideGlowAlpha * wOldInner
                                    )
                                    if (innerB != null && wNewInner > 0.004f) {
                                        shaderPool.drawSweepCircle(
                                            nativeCanvas = nc,
                                            shader = innerB.ringSweepShaders[0],
                                            cx = cx,
                                            cy = cy,
                                            radius = baseR * 1.18f * haloScale,
                                            rotationDeg = wideSweepRot,
                                            coreStrokePx = 0f,
                                            glowStrokePx = baseR * 0.44f,
                                            coreAlpha = 0f,
                                            glowAlpha = wideGlowAlpha * wNewInner
                                        )
                                    }

                                    // ===== L2：提纯双主光学同心光环（拉开 1.04 / 1.48 径向疏朗层次 + SCREEN 辉光 + 节拍棱镜色散） =====
                                    for (ringIdx in 1 downTo 0) {
                                        val isOuterCrown = ringIdx == 1
                                        val ringEnergy = if (isOuterCrown) {
                                            bass * 0.54f + mid * 0.22f + beat * 0.30f
                                        } else {
                                            mid * 0.46f + high * 0.34f + beat * 0.22f
                                        }
                                        val activeScale = (0.96f + bloom * 0.06f + ringEnergy * 0.22f).coerceIn(0.93f, 1.24f)
                                        val dynamicScale = pulse * (1f - m) + activeScale * m
                                        val baseFactor = if (isOuterCrown) 1.48f else 1.04f
                                        val r = baseR * baseFactor * dynamicScale

                                        val driftMag = baseR * (if (isOuterCrown) 0.020f else 0.013f) * (0.45f + 0.55f * m)
                                        val ringCx = cx + (if (isOuterCrown) cos(phaseC * 0.82 + 2.1) else cos(phaseA * 1.12)).toFloat() * driftMag
                                        val ringCy = cy + (if (isOuterCrown) sin(phaseC * 0.82 + 2.1) else sin(phaseA * 1.12)).toFloat() * driftMag

                                        val shaderIdx = if (isOuterCrown) 1 else 0
                                        val rotDeg = if (isOuterCrown) {
                                            wrapDeg(outerDegUnbounded * 0.88 + 64.0)
                                        } else {
                                            wrapDeg(innerDegUnbounded)
                                        }
                                        val bundleA = if (isOuterCrown) outerA else innerA
                                        val bundleB = if (isOuterCrown) outerB else innerB
                                        val wOldR = if (isOuterCrown) wOldOuter else wOldInner
                                        val wNewR = if (isOuterCrown) wNewOuter else wNewInner

                                        val coreAlpha = (((if (isOuterCrown) 0.34f else 0.44f) + ringEnergy * 0.28f * m) * bloomGain * detailAttenuation)
                                            .coerceIn(0.10f, 0.62f)
                                        val glowAlpha = (coreAlpha * 0.44f).coerceIn(0.05f, 0.28f)
                                        val coreWidth = (if (isOuterCrown) 1.35f else 1.55f) * dpPx
                                        val glowWidth = (if (isOuterCrown) 8.2f else 9.2f) * dpPx

                                        shaderPool.drawSweepCircle(
                                            nativeCanvas = nc,
                                            shader = bundleA.ringSweepShaders[shaderIdx],
                                            cx = ringCx,
                                            cy = ringCy,
                                            radius = r,
                                            rotationDeg = rotDeg,
                                            coreStrokePx = coreWidth,
                                            glowStrokePx = glowWidth,
                                            coreAlpha = coreAlpha * wOldR,
                                            glowAlpha = glowAlpha * wOldR
                                        )
                                        if (bundleB != null && wNewR > 0.004f) {
                                            shaderPool.drawSweepCircle(
                                                nativeCanvas = nc,
                                                shader = bundleB.ringSweepShaders[shaderIdx],
                                                cx = ringCx,
                                                cy = ringCy,
                                                radius = r,
                                                rotationDeg = rotDeg,
                                                coreStrokePx = coreWidth,
                                                glowStrokePx = glowWidth,
                                                coreAlpha = coreAlpha * wNewR,
                                                glowAlpha = glowAlpha * wNewR
                                            )
                                        }

                                        // 外冠环节拍瞬间光学棱镜微色散外缘（SCREEN 柔和色散光晕，绝无硬线杂乱感）
                                        if (isOuterCrown && splitFactor > 0.03f) {
                                            val splitOffsetPx = (1.6f + splitFactor * 4.4f) * dpPx
                                            val splitAlpha = (splitFactor * 0.32f * detailAttenuation).coerceIn(0f, 0.34f)
                                            val splitArgb = if (isCrossfading && incBank != null) {
                                                shaderPool.frameAccentMidColors[2]
                                            } else {
                                                curBank.ringAccentColors[2]
                                            }
                                            shaderPool.rhythmGlowStrokePaint.shader = null
                                            shaderPool.rhythmGlowStrokePaint.color = splitArgb
                                            shaderPool.rhythmGlowStrokePaint.strokeWidth = 5.4f * dpPx
                                            shaderPool.rhythmGlowStrokePaint.alpha = (splitAlpha * 0.42f * 255f).roundToInt().coerceIn(0, 255)
                                            nc.drawCircle(ringCx, ringCy, r + splitOffsetPx, shaderPool.rhythmGlowStrokePaint)

                                            shaderPool.rhythmStrokePaint.shader = null
                                            shaderPool.rhythmStrokePaint.color = splitArgb
                                            shaderPool.rhythmStrokePaint.strokeWidth = 1.15f * dpPx
                                            shaderPool.rhythmStrokePaint.alpha = (splitAlpha * 255f).roundToInt().coerceIn(0, 255)
                                            nc.drawCircle(ringCx, ringCy, r + splitOffsetPx, shaderPool.rhythmStrokePaint)
                                        }
                                    }

                                    // ===== L3：单主轴有机谐波光学声波环（位于双主环黄金中带 1.24 * baseR，三级 SCREEN 辉光立体透亮） =====
                                    val waveStep = 2
                                    val wavePath = shaderPool.rhythmWavePath
                                    val morphW2 = (0.35f + 0.35f * sin(phaseA * 0.92).toFloat())
                                    val morphW3 = (0.55f + 0.35f * cos(phaseB * 0.76 + 0.8).toFloat())
                                    val morphW5 = (0.50f + 0.38f * sin(phaseC * 0.84 + 1.6).toFloat())
                                    val morphW7 = (0.32f + 0.34f * cos(phaseD * 0.95 + 2.3).toFloat())

                                    val masterWaveR = baseR * (1.24f + bloom * 0.045f + mid * 0.095f * m + bass * 0.06f * m)
                                    val masterAmpBase = (0.016f + (mid * 0.036f + high * 0.014f + bass * 0.016f + bloom * 0.008f) * m)
                                        .coerceAtMost(0.068f)
                                    AmbientBackgroundSimulation.buildHarmonicWavePath(
                                        outPath = wavePath,
                                        cx = cx,
                                        cy = cy,
                                        baseRadius = masterWaveR,
                                        amp2 = masterAmpBase * 0.42f * morphW2,
                                        phase2Rad = phaseA * 2.1,
                                        amp3 = masterAmpBase * morphW3,
                                        phase3Rad = t * 0.78 + phaseB * 0.6,
                                        amp5 = masterAmpBase * 0.64f * morphW5,
                                        phase5Rad = -t * 1.24 + 0.9,
                                        amp7 = masterAmpBase * 0.30f * morphW7,
                                        phase7Rad = t * 1.76 + 1.8,
                                        step = waveStep
                                    )
                                    val masterWaveRot = wrapDeg(innerDegUnbounded * 1.15 + 42.0)
                                    val masterWaveCoreA = ((0.26f + (mid * 0.28f + high * 0.08f + bloom * 0.06f) * m) * detailAttenuation)
                                        .coerceIn(0.10f, 0.56f)
                                    val masterWaveMidGlowA = (masterWaveCoreA * 0.40f).coerceIn(0.04f, 0.24f)
                                    val masterWaveCoronaA = (masterWaveCoreA * 0.18f).coerceIn(0.02f, 0.12f)

                                    // 宽域外溢日冕柔光 + 中层辉光 + 晶莹声浪主丝
                                    shaderPool.drawSweepPath(
                                        nativeCanvas = nc,
                                        path = wavePath,
                                        shader = innerA.ringSweepShaders[0],
                                        cx = cx,
                                        cy = cy,
                                        rotationDeg = masterWaveRot,
                                        coreStrokePx = 0f,
                                        glowStrokePx = 11.5f * dpPx,
                                        coreAlpha = 0f,
                                        glowAlpha = masterWaveCoronaA * wOldInner
                                    )
                                    shaderPool.drawSweepPath(
                                        nativeCanvas = nc,
                                        path = wavePath,
                                        shader = innerA.ringSweepShaders[0],
                                        cx = cx,
                                        cy = cy,
                                        rotationDeg = masterWaveRot,
                                        coreStrokePx = 1.35f * dpPx,
                                        glowStrokePx = 4.8f * dpPx,
                                        coreAlpha = masterWaveCoreA * wOldInner,
                                        glowAlpha = masterWaveMidGlowA * wOldInner
                                    )
                                    if (innerB != null && wNewInner > 0.004f) {
                                        shaderPool.drawSweepPath(
                                            nativeCanvas = nc,
                                            path = wavePath,
                                            shader = innerB.ringSweepShaders[0],
                                            cx = cx,
                                            cy = cy,
                                            rotationDeg = masterWaveRot,
                                            coreStrokePx = 0f,
                                            glowStrokePx = 11.5f * dpPx,
                                            coreAlpha = 0f,
                                            glowAlpha = masterWaveCoronaA * wNewInner
                                        )
                                        shaderPool.drawSweepPath(
                                            nativeCanvas = nc,
                                            path = wavePath,
                                            shader = innerB.ringSweepShaders[0],
                                            cx = cx,
                                            cy = cy,
                                            rotationDeg = masterWaveRot,
                                            coreStrokePx = 1.35f * dpPx,
                                            glowStrokePx = 4.8f * dpPx,
                                            coreAlpha = masterWaveCoreA * wNewInner,
                                            glowAlpha = masterWaveMidGlowA * wNewInner
                                        )
                                    }

                                    // ===== L4A：外扩空灵 3D 倾斜星环轨道（1.66 * baseR 避开主环干扰） + 双反向光珠 =====
                                    val orbitMajorR = baseR * (1.66f + bloom * 0.05f + bass * 0.07f * m)
                                    val orbitFlatRatio = simulation.rhythmOrbitFlatRatio
                                    val tiltDeg = simulation.rhythmOrbitTiltDeg
                                    val orbitAlpha = ((0.18f + (mid * 0.13f + high * 0.09f + bloom * 0.05f) * m) * detailAttenuation)
                                        .coerceIn(0.07f, 0.36f)
                                    val orbitSweepRot = wrapDeg(innerDegUnbounded * 0.72)

                                    nc.save()
                                    try {
                                        nc.translate(cx, cy)
                                        nc.rotate(tiltDeg)
                                        nc.scale(1f, orbitFlatRatio)
                                        shaderPool.drawSweepCircle(
                                            nativeCanvas = nc,
                                            shader = midA.orbitalSweepShader,
                                            cx = 0f,
                                            cy = 0f,
                                            radius = orbitMajorR,
                                            rotationDeg = orbitSweepRot,
                                            coreStrokePx = 1.10f * dpPx,
                                            glowStrokePx = 5.2f * dpPx,
                                            coreAlpha = orbitAlpha * wOldMid,
                                            glowAlpha = orbitAlpha * 0.42f * wOldMid
                                        )
                                        if (midB != null && wNewMid > 0.004f) {
                                            shaderPool.drawSweepCircle(
                                                nativeCanvas = nc,
                                                shader = midB.orbitalSweepShader,
                                                cx = 0f,
                                                cy = 0f,
                                                radius = orbitMajorR,
                                                rotationDeg = orbitSweepRot,
                                                coreStrokePx = 1.10f * dpPx,
                                                glowStrokePx = 5.2f * dpPx,
                                                coreAlpha = orbitAlpha * wNewMid,
                                                glowAlpha = orbitAlpha * 0.42f * wNewMid
                                            )
                                        }
                                    } finally {
                                        nc.restore()
                                    }

                                    // 双星珠采用互不通约反向角速度（1.0 与 -0.618034），SCREEN 辉光晶莹通透
                                    val tiltRad = tiltDeg * DEG_TO_RAD_D
                                    val cosTilt = cos(tiltRad).toFloat()
                                    val sinTilt = sin(tiltRad).toFloat()
                                    val pearlBaseRad = innerDegUnbounded * DEG_TO_RAD_D
                                    val haloPaint = shaderPool.paint
                                    val corePaint = shaderPool.starCorePaint
                                    val dstRect = shaderPool.starDstRect
                                    haloPaint.shader = null
                                    for (pearlIdx in 0..1) {
                                        val theta = if (pearlIdx == 0) {
                                            pearlBaseRad + 0.45
                                        } else {
                                            -pearlBaseRad * 0.6180339887 + 2.71
                                        }
                                        val localX = (cos(theta) * orbitMajorR).toFloat()
                                        val localY = (sin(theta) * orbitMajorR * orbitFlatRatio).toFloat()
                                        val wx = cx + localX * cosTilt - localY * sinTilt
                                        val wy = cy + localX * sinTilt + localY * cosTilt
                                        val pAlpha = ((0.56f + (high * 0.34f + bloom * 0.08f) * m) * detailAttenuation).coerceIn(0.20f, 0.92f)
                                        val pAlphaInt = (pAlpha * 255f).roundToInt().coerceIn(0, 255)
                                        val pr = (if (pearlIdx == 0) 2.25f else 1.75f) * dpPx
                                        val haloR = pr * 4.8f
                                        dstRect.set(wx - haloR, wy - haloR, wx + haloR, wy + haloR)
                                        val colorSlot = if (pearlIdx == 0) 3 else 1
                                        haloPaint.alpha = pAlphaInt
                                        if (!isCrossfading || incBank == null) {
                                            nc.drawBitmap(curBank.sparkCompositeBitmaps[colorSlot], null, dstRect, haloPaint)
                                        } else {
                                            val useIncomingSprite = uMid > (0.35f + pearlIdx * 0.30f)
                                            val spriteBmp = if (useIncomingSprite) {
                                                incBank.sparkBitmaps[colorSlot]
                                            } else {
                                                curBank.sparkBitmaps[colorSlot]
                                            }
                                            nc.drawBitmap(spriteBmp, null, dstRect, haloPaint)
                                            corePaint.color = shaderPool.frameSparkMidColors[colorSlot]
                                            corePaint.alpha = pAlphaInt
                                            nc.drawCircle(wx, wy, pr, corePaint)
                                        }
                                    }

                                    // ===== L4C：带内侧光尾的光学节拍波纹（前缘锐利微光 + 中层辉光 + 内侧渐隐柔光拖尾） =====
                                    val shockwaves = simulation.rhythmShockwaves
                                    val maxShockwaves = if (isLowApi) 2 else shockwaves.size
                                    var drawnShockwaves = 0
                                    shaderPool.rhythmGlowStrokePaint.shader = null
                                    shaderPool.rhythmStrokePaint.shader = null
                                    for (i in shockwaves.indices) {
                                        val sw = shockwaves[i]
                                        if (!sw.active) continue
                                        if (drawnShockwaves >= maxShockwaves) break
                                        drawnShockwaves++

                                        val p = sw.progress.coerceIn(0f, 1f)
                                        val easeOut = 1f - (1f - p).pow(2.35f)
                                        val swR = baseR * (0.82f + easeOut * 1.24f)
                                        val fadeEnvelope = sin(p * PI).toFloat().coerceAtLeast(0f) * (1f - p).pow(1.42f)
                                        val swAlpha = (fadeEnvelope * sw.strength * 0.42f * detailAttenuation).coerceIn(0f, 0.38f)
                                        if (swAlpha <= 0.005f) continue

                                        val slot = sw.colorSlot % 3
                                        val swColor = if (isCrossfading && incBank != null) {
                                            shaderPool.frameAccentMidColors[slot]
                                        } else {
                                            curBank.ringAccentColors[slot]
                                        }
                                        val thinFactor = (1f - p * 0.52f).coerceIn(0.42f, 1f)

                                        // 1. 内侧柔和拖尾光带（半径略落后于波前，模拟声波扩张后的余晖拖尾）
                                        val tailLagPx = (5.5f + p * 12.0f) * dpPx
                                        val tailR = (swR - tailLagPx).coerceAtLeast(baseR * 0.65f)
                                        shaderPool.rhythmGlowStrokePaint.color = swColor
                                        shaderPool.rhythmGlowStrokePaint.strokeWidth = (14.5f + p * 5.5f) * dpPx * thinFactor
                                        shaderPool.rhythmGlowStrokePaint.alpha = (swAlpha * 0.24f * 255f).roundToInt().coerceIn(0, 255)
                                        nc.drawCircle(cx, cy, tailR, shaderPool.rhythmGlowStrokePaint)

                                        // 2. 波前中层光学柔光晕
                                        shaderPool.rhythmGlowStrokePaint.strokeWidth = 7.8f * dpPx * thinFactor
                                        shaderPool.rhythmGlowStrokePaint.alpha = (swAlpha * 0.44f * 255f).roundToInt().coerceIn(0, 255)
                                        nc.drawCircle(cx, cy, swR, shaderPool.rhythmGlowStrokePaint)

                                        // 3. 波前晶莹锐利前缘（初生瞬间微泛暖白高光，随扩散渐融封面主色）
                                        val leadWhiteMix = ((1f - p * 3.4f).coerceIn(0f, 1f) * 0.42f)
                                        val leadColor = if (leadWhiteMix > 0.01f) {
                                            lerp(Color(swColor), Color(0xFFFFF8EE), leadWhiteMix).toArgb()
                                        } else {
                                            swColor
                                        }
                                        shaderPool.rhythmStrokePaint.color = leadColor
                                        shaderPool.rhythmStrokePaint.strokeWidth = 1.65f * dpPx * thinFactor
                                        shaderPool.rhythmStrokePaint.alpha = (swAlpha * 255f).roundToInt().coerceIn(0, 255)
                                        nc.drawCircle(cx, cy, swR, shaderPool.rhythmStrokePaint)
                                    }

                                    // ===== L5：极坐标轨道共振星尘粒子（SCREEN 光学星点 + 星核实时 OKLab 溶色） =====
                                    val particles = simulation.rhythmParticles
                                    val particleLimit = if (isLowApi) 14 else particles.size
                                    for (i in 0 until particleLimit) {
                                        val p = particles[i]
                                        val pAlpha = simulation.computeRhythmParticleAlpha(p) * detailAttenuation
                                        if (pAlpha <= 0.015f) continue

                                        val radialBreath = 1f + 0.045f * sin(t * 0.52 + p.driftPhase).toFloat()
                                        val prOrbit = baseR * (p.baseRadiusFactor * radialBreath + p.radialKick)
                                        val px = cx + cos(p.angleRad) * prOrbit
                                        val py = cy + sin(p.angleRad) * prOrbit
                                        if (px < -16f || px > w + 16f || py < -16f || py > h + 16f) continue

                                        val dotR = p.sizeDp * dpPx * (1f + p.radialKick * 1.4f)
                                        val slot = p.colorSlot
                                        val alphaInt = (pAlpha * 255f).roundToInt().coerceIn(0, 255)

                                        if (p.layer >= 1) {
                                            val haloR = dotR * (if (p.layer == 2) 4.0f else 3.0f)
                                            dstRect.set(px - haloR, py - haloR, px + haloR, py + haloR)
                                            haloPaint.alpha = alphaInt
                                            if (!isCrossfading || incBank == null) {
                                                nc.drawBitmap(curBank.sparkCompositeBitmaps[slot], null, dstRect, haloPaint)
                                            } else {
                                                val particleWaveThreshold = (i.toFloat() / particleLimit.toFloat()) * 0.72f + 0.14f
                                                val bmp = if (rawBlend >= particleWaveThreshold) {
                                                    incBank.sparkBitmaps[slot]
                                                } else {
                                                    curBank.sparkBitmaps[slot]
                                                }
                                                nc.drawBitmap(bmp, null, dstRect, haloPaint)
                                                corePaint.color = shaderPool.frameSparkOuterColors[slot]
                                                corePaint.alpha = alphaInt
                                                nc.drawCircle(px, py, dotR, corePaint)
                                            }
                                        } else {
                                            corePaint.color = if (isCrossfading && incBank != null) {
                                                shaderPool.frameSparkOuterColors[slot]
                                            } else {
                                                curBank.sparkCoreColors[slot]
                                            }
                                            corePaint.alpha = alphaInt
                                            nc.drawCircle(px, py, dotR, corePaint)
                                        }
                                    }
                                } finally {
                                    shaderPool.clearBlendMode(shaderPool.paint)
                                    shaderPool.clearBlendMode(shaderPool.rhythmStrokePaint)
                                    shaderPool.clearBlendMode(shaderPool.rhythmGlowStrokePaint)
                                    shaderPool.clearBlendMode(shaderPool.starCorePaint)
                                }
                            } finally {
                                nc.restore()
                            }
                        }

                        // ===== L6：横竖屏分区阅读保护暗幕（保证歌词与底栏高对比可读） =====
                        if (isLandscapeCanvas) {
                            drawRect(brush = landscapeRightScrim)
                        } else {
                            drawRect(brush = portraitBottomScrim)
                            if (showLyricView) {
                                drawRect(color = Color(0xFF050811).copy(alpha = (dimAlpha * 0.52f).coerceIn(0.20f, 0.76f)))
                            }
                        }
                    }
                }

                PlayerBackgroundStyle.STARLIGHT_NEBULA -> {
                    // 无限演化深空星尘：全 Draw-Phase 双槽 OKLab 溶色（1 次星尘烘焙/歌）+ 深空夜幕校准 + SCREEN 星云 + 硬件 Scissor 裁剪
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        @Suppress("UNUSED_VARIABLE")
                        val rev = frameRevision
                        @Suppress("UNUSED_VARIABLE")
                        val settleRev = paletteSettleRevisionState.longValue
                        val w = size.width
                        val h = size.height
                        if (w <= 2f || h <= 2f) return@Canvas
                        val maxDim = maxOf(w, h)
                        val dpPx = density

                        // 冷启首帧立即可绘
                        if (shaderPool.starlightCurrentBank == null) {
                            shaderPool.ensureStarlightDualSlotPalette(
                                meshPrimary = meshColorPrimary,
                                meshSecondary = meshColorSecondary,
                                meshTertiary = meshColorTertiary,
                                accentPrimary = accentPrimary,
                                accentSecondary = accentSecondary,
                                accentTertiary = accentTertiary,
                                currentTransitionProgress = 1f,
                                forceImmediateSwap = true
                            )
                        }
                        val curBank = shaderPool.starlightCurrentBank ?: return@Canvas
                        val incBank = shaderPool.starlightIncomingBank
                        val midBundle = shaderPool.starlightMidBundle
                        val rawBlend = if (incBank != null) simulation.paletteTransitionProgress.coerceIn(0f, 1f) else 0f
                        val isCrossfading = incBank != null && rawBlend > 0.001f && rawBlend < 0.999f

                        val uStars = if (isCrossfading) smoothstepFloat(0.04f, 0.90f, rawBlend) else 0f
                        val uBg = if (isCrossfading) smoothstepFloat(0.12f, 1.00f, rawBlend) else 0f
                        if (isCrossfading && incBank != null) {
                            for (slot in 0 until 5) {
                                val off = slot * 3
                                shaderPool.frameStarColors[slot] = lerpOklabToArgb(curBank.starLabs, off, incBank.starLabs, off, uStars)
                            }
                        }

                        val lowBudgetStar = targetFps in 1..30
                        val highSparkle = simulation.starHighSparkle
                        val nebulaBloom = simulation.starNebulaBloom

                        drawIntoCanvas { canvas ->
                            val nc = canvas.nativeCanvas
                            nc.save()
                            nc.clipRect(0f, 0f, w, h)
                            try {
                                // 1–2. 银河丝缕星云基底：API 33+ 硬件降采样 AGSL（斜向银河尘雾带 + 暗尘裂隙 + 3 团丝缕星云 + IGN 抗色带），
                                // API 26–32 自动优雅回退为深空夜幕 + 斜向银河柔光带 + 3 团 SCREEN 星云
                                val clouds = simulation.nebulaClouds
                                val drawnNebulaByAgsl = shaderPool.drawStarlightNebulaAgslIfSupported(
                                    nativeCanvas = nc,
                                    w = w,
                                    h = h,
                                    elapsedSec = simulation.elapsedSec,
                                    clouds = clouds,
                                    rawBlend = rawBlend,
                                    nebulaBloom = nebulaBloom,
                                    highSparkle = highSparkle,
                                    lowBudget = lowBudgetStar
                                )
                                if (!drawnNebulaByAgsl) {
                                    if (!isCrossfading || incBank == null) {
                                        shaderPool.drawUnitVerticalGradient(nc, curBank.shaders.bgLinearShader, w, h, 1f)
                                    } else if (midBundle != null) {
                                        if (uBg <= 0.5f) {
                                            shaderPool.drawUnitVerticalGradient(nc, curBank.shaders.bgLinearShader, w, h, 1f)
                                            shaderPool.drawUnitVerticalGradient(nc, midBundle.bgLinearShader, w, h, uBg * 2f)
                                        } else {
                                            shaderPool.drawUnitVerticalGradient(nc, midBundle.bgLinearShader, w, h, 1f)
                                            shaderPool.drawUnitVerticalGradient(nc, incBank.shaders.bgLinearShader, w, h, (uBg - 0.5f) * 2f)
                                        }
                                    } else {
                                        shaderPool.drawUnitVerticalGradient(nc, curBank.shaders.bgLinearShader, w, h, 1f)
                                        shaderPool.drawUnitVerticalGradient(nc, incBank.shaders.bgLinearShader, w, h, uBg)
                                    }

                                    val nebulaBreath = 1f + nebulaBloom * 0.18f
                                    shaderPool.enableScreenBlend(shaderPool.paint, allowLegacyApi26 = false)
                                    try {
                                        // Canvas 降级斜向银河光带（2 道交叠柔光带营造宇宙纵深）
                                        val bandBank = if (!isCrossfading || incBank == null || uBg < 0.5f) curBank else incBank
                                        shaderPool.drawTransformedOrb(
                                            nc, bandBank.shaders.nebulaShaders[0],
                                            w * 0.48f, h * 0.44f, maxDim * 0.44f,
                                            scaleX = 2.05f, scaleY = 0.40f, rotationDeg = -28f,
                                            alphaScale = (0.48f * nebulaBreath).coerceAtMost(0.75f)
                                        )
                                        shaderPool.drawTransformedOrb(
                                            nc, bandBank.shaders.nebulaShaders[1],
                                            w * 0.54f, h * 0.56f, maxDim * 0.38f,
                                            scaleX = 1.92f, scaleY = 0.34f, rotationDeg = -26f,
                                            alphaScale = (0.40f * nebulaBreath).coerceAtMost(0.68f)
                                        )

                                        for (i in clouds.indices) {
                                            val cloud = clouds[i]
                                            val cx = w * cloud.normX
                                            val cy = h * cloud.normY
                                            val baseR = maxDim * cloud.radiusRatio
                                            val boostedCloudAlpha = (cloud.alphaScale * nebulaBreath).coerceAtMost(1f)
                                            if (!isCrossfading || incBank == null) {
                                                shaderPool.drawTransformedOrb(
                                                    nc, curBank.shaders.nebulaShaders[i],
                                                    cx, cy, baseR, cloud.scaleX, cloud.scaleY, cloud.rotationDeg, boostedCloudAlpha
                                                )
                                            } else {
                                                val uCloud = when (i) {
                                                    0 -> smoothstepFloat(0.00f, 0.80f, rawBlend)
                                                    1 -> smoothstepFloat(0.10f, 0.90f, rawBlend)
                                                    else -> smoothstepFloat(0.18f, 1.00f, rawBlend)
                                                }
                                                val bA: StarlightShaderBundle
                                                val bB: StarlightShaderBundle
                                                val localU: Float
                                                if (midBundle != null) {
                                                    if (uCloud <= 0.5f) {
                                                        bA = curBank.shaders; bB = midBundle; localU = uCloud * 2f
                                                    } else {
                                                        bA = midBundle; bB = incBank.shaders; localU = (uCloud - 0.5f) * 2f
                                                    }
                                                } else {
                                                    bA = curBank.shaders; bB = incBank.shaders; localU = uCloud
                                                }
                                                val wA = cos(localU * PI * 0.5).coerceAtLeast(0.0).pow(1.08).toFloat()
                                                val wB = sin(localU * PI * 0.5).coerceAtLeast(0.0).pow(1.08).toFloat()
                                                if (wA > 0.004f) {
                                                    shaderPool.drawTransformedOrb(
                                                        nc, bA.nebulaShaders[i],
                                                        cx, cy, baseR, cloud.scaleX, cloud.scaleY, cloud.rotationDeg, boostedCloudAlpha * wA
                                                    )
                                                }
                                                if (wB > 0.004f) {
                                                    shaderPool.drawTransformedOrb(
                                                        nc, bB.nebulaShaders[i],
                                                        cx, cy, baseR, cloud.scaleX, cloud.scaleY, cloud.rotationDeg, boostedCloudAlpha * wB
                                                    )
                                                }
                                            }
                                        }
                                    } finally {
                                        shaderPool.clearBlendMode(shaderPool.paint)
                                    }
                                }

                                // 3. 连续物理星尘粒子池（近景亮星精致四芒星芒 + 高频呼吸微闪 + SCREEN 光学叠加，0 帧堆分配）
                                val stars = simulation.stars
                                val corePaint = shaderPool.starCorePaint
                                val haloPaint = shaderPool.paint
                                val dstRect = shaderPool.starDstRect
                                haloPaint.shader = null
                                val starCountF = stars.size.toFloat().coerceAtLeast(1f)

                                shaderPool.enableScreenBlend(haloPaint, allowLegacyApi26 = false)
                                shaderPool.enableScreenBlend(corePaint, allowLegacyApi26 = false)
                                try {
                                    for (i in stars.indices) {
                                        val star = stars[i]
                                        val starAlpha = simulation.computeStarAlpha(star)
                                        if (starAlpha <= 0.01f) continue

                                        val sx = w * star.x
                                        val sy = h * star.y
                                        val sr = star.baseRadiusDp * dpPx
                                        val slot = star.colorSlot
                                        val alphaInt = (starAlpha * 255f).roundToInt().coerceIn(0, 255)
                                        val useFourPointSpike = star.layer == 2 || (star.layer == 1 && i % 3 == 0)

                                        if (useFourPointSpike) {
                                            val spikeScale = if (star.layer == 2) {
                                                5.2f + highSparkle * 1.4f
                                            } else {
                                                3.6f + highSparkle * 0.8f
                                            }
                                            val spikeR = sr * spikeScale
                                            dstRect.set(sx - spikeR, sy - spikeR, sx + spikeR, sy + spikeR)
                                            haloPaint.alpha = alphaInt
                                            if (!isCrossfading || incBank == null) {
                                                nc.drawBitmap(curBank.starSpikeBitmaps[slot], null, dstRect, haloPaint)
                                            } else {
                                                val waveThreshold = (i.toFloat() / starCountF) * 0.72f + 0.14f
                                                val bmp = if (rawBlend >= waveThreshold) {
                                                    incBank.starSpikeBitmaps[slot]
                                                } else {
                                                    curBank.starSpikeBitmaps[slot]
                                                }
                                                nc.drawBitmap(bmp, null, dstRect, haloPaint)
                                                corePaint.color = shaderPool.frameStarColors[slot]
                                                corePaint.alpha = alphaInt
                                                nc.drawCircle(sx, sy, sr * 0.82f, corePaint)
                                            }
                                        } else if (star.layer >= 1) {
                                            val haloR = sr * (2.8f + highSparkle * 0.4f)
                                            dstRect.set(sx - haloR, sy - haloR, sx + haloR, sy + haloR)
                                            haloPaint.alpha = alphaInt
                                            if (!isCrossfading || incBank == null) {
                                                nc.drawBitmap(curBank.starCompositeBitmaps[slot], null, dstRect, haloPaint)
                                            } else {
                                                val waveThreshold = (i.toFloat() / starCountF) * 0.72f + 0.14f
                                                val bmp = if (rawBlend >= waveThreshold) {
                                                    incBank.starHaloBitmaps[slot]
                                                } else {
                                                    curBank.starHaloBitmaps[slot]
                                                }
                                                nc.drawBitmap(bmp, null, dstRect, haloPaint)
                                                corePaint.color = shaderPool.frameStarColors[slot]
                                                corePaint.alpha = alphaInt
                                                nc.drawCircle(sx, sy, sr, corePaint)
                                            }
                                        } else {
                                            corePaint.color = if (isCrossfading && incBank != null) {
                                                shaderPool.frameStarColors[slot]
                                            } else {
                                                curBank.starCoreColors[slot]
                                            }
                                            corePaint.alpha = alphaInt
                                            nc.drawCircle(sx, sy, sr, corePaint)
                                        }
                                    }
                                } finally {
                                    shaderPool.clearBlendMode(haloPaint)
                                    shaderPool.clearBlendMode(corePaint)
                                }
                            } finally {
                                nc.restore()
                            }
                        }

                        if (showLyricView) {
                            drawRect(color = Color(0xFF050811).copy(alpha = (dimAlpha * 0.50f).coerceIn(0.18f, 0.75f)))
                        }
                    }
                }
            }
        }
    }
}
