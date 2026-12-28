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
 * 无限持续演化、永不首尾重置的动态背景纯数值仿真引擎：
 * 1. 使用 Double 精度单调递增演化时间 [elapsedSec]，完全取消 `% twoPi` 周期归零，彻底消除 ~11.5s / ~18s 画面瞬跳与重播感；
 * 2. 星尘背景采用真实连续物理粒子系统 + 无理数倍频缓慢旋转的深空涡流微风 + 独立随机错开的生命周期自然淡入淡出重生；
 * 3. 流体极光（液态丝绸）采用「2 主 1 辅」3 气团非线性流体动力学：低共享洋流 + 独立无理频局部涡旋 + 群体质心防偏角锚点 + 22–36s 舒缓错相成对偶遇交融与抗扎堆舒展机制，在竖屏/横屏下持续无规则流动、自然交融又徐徐分开；
 * 4. 播放 <-> 暂停具备平滑物理动量阻尼（~880ms 柔顺停稳），静止后彻底停止推进以实现 0 FPS 零功耗。
 */
internal class AmbientBackgroundSimulation(
    seed: Int = 0x5A3C91E7
) {
    private var rngState: Int = if (seed == 0) 0x5A3C91E7 else seed

    /** 无界双精度演化时钟（秒），连续运行数百年无精度损失、永不重置 */
    var elapsedSec: Double = 14.37
        private set

    /** 播放 <-> 暂停平滑物理动量 [0f, 1f] */
    var playMomentum: Float = 0f
        private set

    /** 律动光晕三频实时能量、宏观热化动量、无界单调扫光角与 4 轴无理频持续演化相位 */
    var liveBassEnergy: Float = 0.08f
        private set
    var liveMidEnergy: Float = 0.06f
        private set
    var liveHighEnergy: Float = 0.05f
        private set
    var liveBeatImpulse: Float = 0f
        private set
    /** 无界双精度扫光累加角（严禁提前 `% 360` 再乘非整数倍频，彻底根除 14~20s 定时回跳） */
    var rhythmInnerSweepDeg: Double = 24.0
        private set
    var rhythmOuterSweepDeg: Double = 188.0
        private set
    var rhythmOrbitTiltDeg: Float = -20f
        private set
    var rhythmOrbitFlatRatio: Float = 0.40f
        private set
    var rhythmBeatSplitFactor: Float = 0f
        private set
    /** 宏观情绪热化动量 [0.16f, 1f]：副歌 2.6s 蓄能绽放、主歌/间奏 6.2s 柔缓余晖，绝不瞬间塌回静态圆环 */
    var macroAuraBloom: Float = 0.16f
        private set
    /** 4 轴互不通约无理频 DDS 相位累加器：持续推动偏心进动、3D 星轨章动、谐波形态权重与三色重心流转 */
    var evolutionPhaseA: Double = 3.17
        private set
    var evolutionPhaseB: Double = 7.42
        private set
    var evolutionPhaseC: Double = 11.89
        private set
    var evolutionPhaseD: Double = 5.63
        private set
    /** 真实 DSP 频谱平滑接入权重 [0f, 1f]，彻底消除静默/缓冲 600ms 硬切合成正弦的割裂感 */
    var telemetryBlend: Float = 0f
        private set
    /** 流体极光慢包络音频呼吸（副歌丝绸折光舒展，主歌静谧；无遥测/暂停时归 0） */
    var fluidAudioBloom: Float = 0f
        private set
    var fluidBassBreath: Float = 0f
        private set
    /** 暗夜星尘高频星芒轻闪与银河星云慢呼吸（无遥测/暂停时归 0） */
    var starHighSparkle: Float = 0f
        private set
    var starNebulaBloom: Float = 0f
        private set
    /** 双槽切歌色板过渡进度 [0f, 1f]（在引擎 Draw-Phase 内部以 120Hz 丝滑推进，0 重组） */
    var paletteTransitionProgress: Float = 1f
        private set

    private var rhythmBeatBaseline: Float = 0.08f
    private var rhythmPrevRawBeat: Float = 0f
    private var rhythmShockwaveCooldownSec: Float = 0f
    private var rhythmNextShockwaveSlot: Int = 0
    private var rhythmNextShockwaveColor: Int = 0
    private var trackSwitchGraceSec: Float = 0f
    private var onsetSuppressSec: Float = 0f
    private var hasInitializedFocal: Boolean = false
    var smoothFocalNormX: Float = 0.50f
        private set
    var smoothFocalNormY: Float = 0.39f
        private set

    fun startPaletteTransition() {
        paletteTransitionProgress = 0f
    }

    fun finishPaletteTransitionImmediate() {
        paletteTransitionProgress = 1f
    }

    fun isPaletteTransitioning(): Boolean = paletteTransitionProgress < 0.999f

    /**
     * 切歌平滑连续性通知：
     * 1. 启动 0.85s 缓冲巡航动量锁，避免短暂缓冲导致光晕急刹塌陷；
     * 2. 启动 0.42s 防误触节拍抑制窗，防止新歌首帧解码尖峰误炸白环；
     * 3. 保留宏观余晖与在途涟漪，并轻柔发射 1 道低透明度换色光波将新专辑色相推向画布四周。
     */
    fun notifyTrackChanged(isPlaying: Boolean) {
        if (isPlaying) {
            trackSwitchGraceSec = 0.85f
            onsetSuppressSec = 0.42f
            rhythmBeatBaseline = maxOf(rhythmBeatBaseline, 0.24f)
            spawnRhythmShockwave(strength = 0.46f, disturbParticles = false, durationOverrideSec = 1.12f)
        }
    }

    fun resolveSmoothedFocal(
        targetNormX: Float,
        targetNormY: Float,
        dtSec: Float,
        snapImmediate: Boolean = false
    ) {
        val safeX = targetNormX.coerceIn(0.10f, 0.90f)
        val safeY = targetNormY.coerceIn(0.12f, 0.88f)
        if (!hasInitializedFocal || snapImmediate) {
            hasInitializedFocal = true
            smoothFocalNormX = safeX
            smoothFocalNormY = safeY
            return
        }
        val a = (1.0 - exp((-dtSec.coerceIn(0.001f, 0.08f) / 0.075f).toDouble())).toFloat().coerceIn(0.05f, 1f)
        smoothFocalNormX += (safeX - smoothFocalNormX) * a
        smoothFocalNormY += (safeY - smoothFocalNormY) * a
        if (abs(smoothFocalNormX - safeX) < 0.0004f) smoothFocalNormX = safeX
        if (abs(smoothFocalNormY - safeY) < 0.0004f) smoothFocalNormY = safeY
    }

    val stars: Array<AmbientStarParticle> = Array(STAR_COUNT) { idx ->
        createInitialStar(idx)
    }

    val auroraOrbs: Array<AmbientFluidOrbSnapshot> = Array(AURORA_ORB_COUNT) {
        AmbientFluidOrbSnapshot()
    }

    private val fluidBlobs: Array<FluidGasBlobState> = arrayOf(
        FluidGasBlobState(
            x = 0.28f,
            y = 0.27f,
            vx = 0.028f,
            vy = 0.020f,
            seed = 1.37f,
            smoothAngleRad = 0.62f,
            smoothStretch = 1.16f
        ),
        FluidGasBlobState(
            x = 0.74f,
            y = 0.56f,
            vx = -0.026f,
            vy = -0.021f,
            seed = 5.83f,
            smoothAngleRad = -2.44f,
            smoothStretch = 1.15f
        ),
        FluidGasBlobState(
            x = 0.38f,
            y = 0.78f,
            vx = 0.022f,
            vy = -0.025f,
            seed = 9.41f,
            smoothAngleRad = -0.85f,
            smoothStretch = 1.12f
        )
    )

    private val fluidPairFx = FloatArray(AURORA_ORB_COUNT)
    private val fluidPairFy = FloatArray(AURORA_ORB_COUNT)

    val nebulaClouds: Array<AmbientFluidOrbSnapshot> = Array(NEBULA_CLOUD_COUNT) {
        AmbientFluidOrbSnapshot()
    }

    val rhythmAmbientOrbs: Array<AmbientFluidOrbSnapshot> = Array(RHYTHM_AMBIENT_ORB_COUNT) {
        AmbientFluidOrbSnapshot()
    }

    val rhythmShockwaves: Array<RhythmShockwave> = Array(RHYTHM_SHOCKWAVE_POOL_SIZE) {
        RhythmShockwave()
    }

    val rhythmParticles: Array<RhythmOrbitalParticle> = Array(RHYTHM_PARTICLE_COUNT) { idx ->
        createInitialRhythmParticle(idx)
    }

    init {
        syncFluidOrbsSnapshot()
        updateNebulaCloudsSnapshot()
        updateRhythmAmbientOrbsSnapshot()
    }

    private fun createInitialRhythmParticle(index: Int): RhythmOrbitalParticle {
        val layer = when {
            index < 10 -> 0
            index < 20 -> 1
            else -> 2
        }
        val direction = if (index % 3 == 0) -1f else 1f
        val speed = when (layer) {
            0 -> nextRange(0.06f, 0.13f)
            1 -> nextRange(0.11f, 0.20f)
            else -> nextRange(0.16f, 0.28f)
        } * direction
        return RhythmOrbitalParticle(
            angleRad = nextRange(0f, (2.0 * PI).toFloat()),
            angularVel = speed,
            baseRadiusFactor = when (layer) {
                0 -> nextRange(0.84f, 1.16f)
                1 -> nextRange(1.12f, 1.46f)
                else -> nextRange(1.38f, 1.72f)
            },
            radialKick = 0f,
            sizeDp = when (layer) {
                0 -> nextRange(1.05f, 1.45f)
                1 -> nextRange(1.40f, 1.95f)
                else -> nextRange(1.80f, 2.45f)
            },
            layer = layer,
            colorSlot = index % 5,
            twinkleFreq = 0.72 + nextUnitFloat() * 1.48,
            twinklePhase = nextUnitFloat() * 6.2831853,
            driftPhase = nextUnitFloat() * 6.2831853
        )
    }

    fun hasActiveRhythmShockwaves(): Boolean {
        for (i in rhythmShockwaves.indices) {
            if (rhythmShockwaves[i].active) return true
        }
        return false
    }

    private fun spawnRhythmShockwave(
        strength: Float,
        disturbParticles: Boolean = true,
        durationOverrideSec: Float? = null
    ) {
        var slot = -1
        for (i in rhythmShockwaves.indices) {
            if (!rhythmShockwaves[i].active) {
                slot = i
                break
            }
        }
        if (slot < 0) {
            slot = rhythmNextShockwaveSlot
            rhythmNextShockwaveSlot = (rhythmNextShockwaveSlot + 1) % rhythmShockwaves.size
        }
        val clampedStrength = strength.coerceIn(0.38f, 1.0f)
        rhythmShockwaves[slot].apply {
            active = true
            progress = 0f
            durationSec = durationOverrideSec ?: (1.30f - clampedStrength * 0.24f).coerceIn(1.02f, 1.34f)
            this.strength = clampedStrength
            colorSlot = rhythmNextShockwaveColor
        }
        rhythmNextShockwaveColor = (rhythmNextShockwaveColor + 1) % 3

        if (disturbParticles) {
            // 节拍瞬间给轨道微粒施加克制的径向弹性轻推（保持圆环呼应感而不炸屏）
            for (i in rhythmParticles.indices) {
                val p = rhythmParticles[i]
                val layerGain = when (p.layer) {
                    0 -> 0.055f
                    1 -> 0.085f
                    else -> 0.115f
                }
                p.radialKick = (p.radialKick + clampedStrength * layerGain).coerceAtMost(0.16f)
            }
        }
    }

    private fun nextUnitFloat(): Float {
        var x = rngState
        x = x xor (x shl 13)
        x = x xor (x ushr 17)
        x = x xor (x shl 5)
        rngState = x
        return ((x ushr 8) and 0x00FFFFFF).toFloat() / 16777216f
    }

    private fun nextRange(minVal: Float, maxVal: Float): Float {
        return minVal + (maxVal - minVal) * nextUnitFloat()
    }

    private fun createInitialStar(index: Int): AmbientStarParticle {
        val layer = when {
            index < 24 -> 0
            index < 44 -> 1
            else -> 2
        }
        val life = nextRange(16f, 38f)
        // 初始生命周期均匀错开，杜绝任何时刻出现群体同步生灭
        val initialAge = ((index.toFloat() + nextUnitFloat()) / STAR_COUNT.toFloat()) * life
        val particle = AmbientStarParticle(
            x = nextRange(0.02f, 0.98f),
            y = nextRange(0.02f, 0.98f),
            vx = 0f,
            vy = 0f,
            baseRadiusDp = 1f,
            layer = layer,
            colorSlot = index % 5,
            ageSec = initialAge,
            lifeSec = life,
            twinkleFreq = 0.55 + nextUnitFloat() * 1.35,
            twinklePhase = nextUnitFloat() * 6.2831853,
            swirlScale = 0.6f + nextUnitFloat() * 0.9f
        )
        assignParticleKinematics(particle, layer)
        return particle
    }

    private fun assignParticleKinematics(p: AmbientStarParticle, layer: Int) {
        // 视差深度决定颗粒大小与基础漫游速率
        val speedScale = when (layer) {
            0 -> 0.52f
            1 -> 0.88f
            else -> 1.32f
        }
        val angle = nextRange(0f, (2.0 * PI).toFloat())
        val baseDrift = nextRange(0.0025f, 0.0068f) * speedScale
        p.vx = cos(angle) * baseDrift
        p.vy = sin(angle) * baseDrift - 0.0052f * speedScale
        p.baseRadiusDp = when (layer) {
            0 -> nextRange(0.85f, 1.25f)
            1 -> nextRange(1.30f, 1.85f)
            else -> nextRange(1.85f, 2.55f)
        }
        p.colorSlot = (nextUnitFloat() * 5f).toInt().coerceIn(0, 4)
        p.twinkleFreq = 0.48 + nextUnitFloat() * 1.42
        p.twinklePhase = nextUnitFloat() * 6.2831853
        p.swirlScale = (0.55f + nextUnitFloat() * 0.95f) * speedScale
    }

    private fun respawnStar(p: AmbientStarParticle, windX: Float, windY: Float, outOfBounds: Boolean) {
        p.ageSec = 0f
        p.lifeSec = nextRange(16f, 38f)
        if (outOfBounds) {
            // 若是飘出屏幕边界，则在逆风边缘或屏幕随机柔光区悄然诞生，维持空间密度均衡
            val spawnFromEdge = nextUnitFloat() < 0.58f
            if (spawnFromEdge) {
                if (abs(windY) >= abs(windX)) {
                    p.x = nextRange(0.03f, 0.97f)
                    p.y = if (windY <= 0f) nextRange(0.92f, 1.03f) else nextRange(-0.03f, 0.08f)
                } else {
                    p.x = if (windX >= 0f) nextRange(-0.03f, 0.08f) else nextRange(0.92f, 1.03f)
                    p.y = nextRange(0.03f, 0.97f)
                }
            } else {
                p.x = nextRange(0.04f, 0.96f)
                p.y = nextRange(0.04f, 0.96f)
            }
        } else {
            // 自然寿终：在全屏任意新坐标以 alpha=0 悄然浮现
            p.x = nextRange(0.04f, 0.96f)
            p.y = nextRange(0.04f, 0.96f)
        }
        assignParticleKinematics(p, p.layer)
    }

    /**
     * 推进一帧仿真状态，返回是否仍需要继续驱动帧循环（暂停并完全静定或 COVER_BLUR 换色收敛后返回 false 以立即停止 0 FPS）。
     */
    fun step(
        dtSec: Float,
        isPlaying: Boolean,
        style: PlayerBackgroundStyle,
        telemetryActive: Boolean = false,
        rawTelemetryBass: Float = 0f,
        rawTelemetryMid: Float = 0f,
        rawTelemetryHigh: Float = 0f,
        rawTelemetryBeat: Float = 0f,
        paletteTransitionDurationSec: Float = PALETTE_CROSSFADE_DURATION_SEC
    ): Boolean {
        val safeDt = dtSec.coerceIn(0.001f, 0.08f)
        val safeTransitionDur = paletteTransitionDurationSec.coerceAtLeast(0.04f)
        if (trackSwitchGraceSec > 0f) {
            trackSwitchGraceSec = (trackSwitchGraceSec - safeDt).coerceAtLeast(0f)
        }
        if (onsetSuppressSec > 0f) {
            onsetSuppressSec = (onsetSuppressSec - safeDt).coerceAtLeast(0f)
        }

        // 双槽切歌色板 680ms（减弱动态 120ms）丝滑过渡时钟（暂停态与 COVER_BLUR 均可平滑走完后停帧 0 FPS）
        var paletteTransitionActive = false
        if (paletteTransitionProgress < 1f) {
            paletteTransitionProgress = (paletteTransitionProgress + safeDt / safeTransitionDur).coerceAtMost(1f)
            paletteTransitionActive = paletteTransitionProgress < 0.999f
        }

        // COVER_BLUR 仅在切歌/显隐暗幕溶色期间短暂推进，收敛后立即回落 0 FPS（即使音乐正在播放）
        if (style == PlayerBackgroundStyle.COVER_BLUR) {
            return paletteTransitionActive
        }

        val rawTargetMomentum = if (isPlaying) 1f else 0f
        // 切歌缓冲宽限期内维持温和巡航动量（≥ 0.48），避免缓冲瞬断导致光晕先猛塌再弹起
        val targetMomentum = if (trackSwitchGraceSec > 0f) maxOf(rawTargetMomentum, 0.48f) else rawTargetMomentum
        // 平滑指数阻尼：暂停约 900ms 丝滑静泊，恢复播放柔和提速
        val dampRate = if (targetMomentum > playMomentum) 4.2f else 3.4f
        val alpha = 1f - exp((-dampRate * safeDt).toDouble()).toFloat()
        playMomentum = (playMomentum + (targetMomentum - playMomentum) * alpha).coerceIn(0f, 1f)
        if (!isPlaying && trackSwitchGraceSec <= 0f && playMomentum < 0.0015f) {
            playMomentum = 0f
        }

        val effectiveDt = safeDt * playMomentum
        var keepRunning = playMomentum > 0.0015f || paletteTransitionActive

        fun softKneeShared(x: Float): Float {
            val c = x.coerceIn(0f, 1f)
            return ((c / (c + 0.56f)) * 1.56f).coerceIn(0f, 1f)
        }
        fun expAlphaShared(dt: Float, tauSec: Float): Float =
            (1.0 - exp((-dt / tauSec).toDouble())).toFloat().coerceIn(0.008f, 0.95f)

        // 流体极光与暗夜星尘轻音乐呼吸包络（无遥测时稳定为 0，保持纯物理轨迹完全确定；暂停态平缓归零不阻滞 0 FPS）
        when (style) {
            PlayerBackgroundStyle.FLUID_AURORA -> {
                val targetFluidBloom = if (telemetryActive && isPlaying) {
                    val composite = (
                        softKneeShared(rawTelemetryBass) * 0.44f +
                            softKneeShared(rawTelemetryMid) * 0.36f +
                            softKneeShared(rawTelemetryHigh) * 0.20f
                        ).coerceIn(0f, 1f)
                    composite * playMomentum
                } else {
                    0f
                }
                val targetFluidBass = if (telemetryActive && isPlaying) {
                    softKneeShared(rawTelemetryBass) * playMomentum
                } else {
                    0f
                }
                val bloomTau = when {
                    targetFluidBloom > fluidAudioBloom -> 1.65f
                    isPlaying -> 3.10f
                    else -> 0.48f
                }
                val bassTau = when {
                    targetFluidBass > fluidBassBreath -> 0.24f
                    isPlaying -> 0.65f
                    else -> 0.42f
                }
                fluidAudioBloom += (targetFluidBloom - fluidAudioBloom) * expAlphaShared(safeDt, bloomTau)
                fluidBassBreath += (targetFluidBass - fluidBassBreath) * expAlphaShared(safeDt, bassTau)
                if (!isPlaying && fluidAudioBloom < 0.002f) fluidAudioBloom = 0f
                if (!isPlaying && fluidBassBreath < 0.002f) fluidBassBreath = 0f
                if (fluidAudioBloom > 0.002f || fluidBassBreath > 0.002f) {
                    keepRunning = true
                }
            }
            PlayerBackgroundStyle.STARLIGHT_NEBULA -> {
                val targetHighSparkle = if (telemetryActive && isPlaying) {
                    softKneeShared(rawTelemetryHigh) * playMomentum
                } else {
                    0f
                }
                val targetNebulaBloom = if (telemetryActive && isPlaying) {
                    val composite = (
                        softKneeShared(rawTelemetryBass) * 0.34f +
                            softKneeShared(rawTelemetryMid) * 0.40f +
                            softKneeShared(rawTelemetryHigh) * 0.26f
                        ).coerceIn(0f, 1f)
                    composite * playMomentum
                } else {
                    0f
                }
                val sparkleTau = when {
                    targetHighSparkle > starHighSparkle -> 0.045f
                    isPlaying -> 0.28f
                    else -> 0.38f
                }
                val nebulaTau = when {
                    targetNebulaBloom > starNebulaBloom -> 1.70f
                    isPlaying -> 3.20f
                    else -> 0.46f
                }
                starHighSparkle += (targetHighSparkle - starHighSparkle) * expAlphaShared(safeDt, sparkleTau)
                starNebulaBloom += (targetNebulaBloom - starNebulaBloom) * expAlphaShared(safeDt, nebulaTau)
                if (!isPlaying && starHighSparkle < 0.002f) starHighSparkle = 0f
                if (!isPlaying && starNebulaBloom < 0.002f) starNebulaBloom = 0f
                if (starHighSparkle > 0.002f || starNebulaBloom > 0.002f) {
                    keepRunning = true
                }
            }
            else -> Unit
        }

        if (effectiveDt > 0f) {
            val flowEffectiveDt = if (style == PlayerBackgroundStyle.FLUID_AURORA && fluidAudioBloom > 0.002f) {
                (effectiveDt * (1f + fluidAudioBloom * 0.22f)).coerceAtMost(0.08f)
            } else {
                effectiveDt
            }
            elapsedSec += flowEffectiveDt.toDouble()
            when (style) {
                PlayerBackgroundStyle.FLUID_AURORA -> stepFluidGasPhysics(flowEffectiveDt)
                PlayerBackgroundStyle.STARLIGHT_NEBULA -> {
                    updateNebulaCloudsSnapshot()
                    stepStarfield(effectiveDt)
                }
                PlayerBackgroundStyle.RHYTHM_HALO -> updateRhythmAmbientOrbsSnapshot()
                PlayerBackgroundStyle.COVER_BLUR -> Unit
            }
        }

        if (style == PlayerBackgroundStyle.RHYTHM_HALO) {
            val t = elapsedSec
            fun softKnee(x: Float): Float {
                val c = x.coerceIn(0f, 1f)
                return ((c / (c + 0.56f)) * 1.56f).coerceIn(0f, 1f)
            }
            fun expAlpha(dt: Float, tauSec: Float): Float =
                (1.0 - exp((-dt / tauSec).toDouble())).toFloat().coerceIn(0.008f, 0.95f)

            // 连续遥测软混合权重：消除 600ms 静音/缓冲硬切合成循环的突兀跳变
            val targetTelBlend = if (telemetryActive) 1f else 0f
            telemetryBlend += (targetTelBlend - telemetryBlend) * expAlpha(safeDt, if (telemetryActive) 0.16f else 0.48f)

            // 超柔和无理频底层自然呼吸（仅在无遥测或极轻静默段提供温润生命力，绝不发射突兀机械假节拍）
            val ambientBass = 0.22f + 0.10f * (0.5f + 0.5f * sin(t * 1.173 + 0.4 * sin(t * 0.431)).toFloat())
            val ambientMid = 0.19f + 0.09f * (0.5f + 0.5f * cos(t * 0.941 * GOLDEN_RATIO + 0.7).toFloat())
            val ambientHigh = 0.15f + 0.08f * (0.5f + 0.5f * sin(t * 1.387 * SQRT_2 + 1.4).toFloat())
            val ambientBeat = 0.08f * ((0.5f + 0.5f * sin(t * 1.291 + 0.5 * cos(t * 0.517)).toFloat()).pow(3))

            val realBass = softKnee(rawTelemetryBass)
            val realMid = softKnee(rawTelemetryMid)
            val realHigh = softKnee(rawTelemetryHigh)
            val realBeat = rawTelemetryBeat.coerceIn(0f, 1f)

            val rawBass = ambientBass + (realBass - ambientBass) * telemetryBlend
            val rawMid = ambientMid + (realMid - ambientMid) * telemetryBlend
            val rawHigh = ambientHigh + (realHigh - ambientHigh) * telemetryBlend
            val rawBeat = ambientBeat + (realBeat - ambientBeat) * telemetryBlend

            val m = playMomentum
            val targetBass = 0.08f + (rawBass - 0.08f) * m
            val targetMid = 0.06f + (rawMid - 0.06f) * m
            val targetHigh = 0.05f + (rawHigh - 0.05f) * m
            val targetBeat = rawBeat * m

            // 严格帧率无关非对称包络 + 暂停释音展宽（暂停时拉长至 0.55~0.75s 丝滑归于平静，杜绝猛缩抽搐）
            val bassReleaseTau = if (isPlaying) 0.220f else 0.620f
            val midReleaseTau = if (isPlaying) 0.190f else 0.580f
            val highReleaseTau = if (isPlaying) 0.095f else 0.480f
            val beatReleaseTau = if (isPlaying) 0.170f else 0.450f

            liveBassEnergy += (targetBass - liveBassEnergy) * expAlpha(safeDt, if (targetBass > liveBassEnergy) 0.028f else bassReleaseTau)
            liveMidEnergy += (targetMid - liveMidEnergy) * expAlpha(safeDt, if (targetMid > liveMidEnergy) 0.050f else midReleaseTau)
            liveHighEnergy += (targetHigh - liveHighEnergy) * expAlpha(safeDt, if (targetHigh > liveHighEnergy) 0.018f else highReleaseTau)
            liveBeatImpulse += (targetBeat - liveBeatImpulse) * expAlpha(safeDt, if (targetBeat > liveBeatImpulse) 0.016f else beatReleaseTau)
            rhythmBeatSplitFactor += (liveBeatImpulse - rhythmBeatSplitFactor) * expAlpha(
                safeDt,
                if (liveBeatImpulse > rhythmBeatSplitFactor) 0.024f else if (isPlaying) 0.210f else 0.480f
            )

            // 宏观情绪热化记忆：副歌 2.6s 渐进盛放、主歌 6.2s 余晖呼吸、暂停 1.15s 温柔沉静至 0.16f
            val compositeE = (liveBassEnergy * 0.45f + liveMidEnergy * 0.35f + liveHighEnergy * 0.20f).coerceIn(0f, 1f)
            val bloomTarget = if (isPlaying || trackSwitchGraceSec > 0f) {
                ((compositeE / (compositeE + 0.34f)) * 1.34f).coerceIn(0.16f, 1f)
            } else {
                0.16f
            }
            val bloomTau = when {
                bloomTarget > macroAuraBloom -> 2.60f
                isPlaying -> 6.20f
                else -> 1.15f
            }
            macroAuraBloom += (bloomTarget - macroAuraBloom) * expAlpha(safeDt, bloomTau)

            // 无界单调 DDS 扫光角与 4 轴无理频演化相位（暂停时原位冻结，恢复播放零跳变续演，百年永不回跳）
            if (effectiveDt > 0f) {
                val bloomBoost = 0.72f + 0.56f * macroAuraBloom
                rhythmInnerSweepDeg += ((10.8f * bloomBoost + liveMidEnergy * 18f + liveBeatImpulse * 18f) * effectiveDt).toDouble()
                rhythmOuterSweepDeg -= ((7.6f * bloomBoost + liveHighEnergy * 15f + liveBassEnergy * 9f) * effectiveDt).toDouble()

                val driftDt = (0.42 + 1.08 * macroAuraBloom) * effectiveDt.toDouble()
                evolutionPhaseA += 0.118 * driftDt
                evolutionPhaseB += 0.118 * GOLDEN_RATIO * driftDt
                evolutionPhaseC += 0.118 * SQRT_2 * driftDt
                evolutionPhaseD += 0.118 * SQRT_3 * driftDt

                // 3D 星轨双轴准周期章动（倾角与扁平投影同步非周期演化，不再是单正弦来回摆动）
                rhythmOrbitTiltDeg = (-19.5 + 11.5 * sin(evolutionPhaseA * 1.35) + 5.5 * cos(evolutionPhaseB * 0.85)).toFloat()
                rhythmOrbitFlatRatio = (0.39 + 0.095 * sin(evolutionPhaseC * 1.12 + 0.6) + 0.045 * cos(evolutionPhaseD * 0.78)).toFloat()
                    .coerceIn(0.26f, 0.54f)
            }

            // 节拍冲击波上升沿 + 自适应本底阈值 + 0.30s 防频闪不应期门控 + 切歌抑制窗（遵循 WCAG 2.3.1）
            rhythmShockwaveCooldownSec = (rhythmShockwaveCooldownSec - safeDt).coerceAtLeast(0f)
            rhythmBeatBaseline += (rawBeat - rhythmBeatBaseline) * expAlpha(safeDt, 0.480f)
            if (isPlaying && m > 0.35f && rhythmShockwaveCooldownSec <= 0f && onsetSuppressSec <= 0f) {
                if (telemetryActive) {
                    val onsetThreshold = maxOf(0.24f, rhythmBeatBaseline * 1.38f + 0.065f)
                    val risingEdge = (rawBeat - rhythmPrevRawBeat) > 0.022f
                    if (rawBeat > onsetThreshold && risingEdge) {
                        val strength = ((rawBeat - rhythmBeatBaseline) * 1.75f + liveBassEnergy * 0.35f).coerceIn(0.42f, 1.0f)
                        spawnRhythmShockwave(strength)
                        rhythmShockwaveCooldownSec = RHYTHM_SHOCKWAVE_COOLDOWN_SEC
                    }
                }
            }
            rhythmPrevRawBeat = rawBeat

            // 在途冲击波使用 safeDt 推进，确保暂停时平滑扩张淡出至 0 后彻底停帧
            var anyShockwaveActive = false
            for (i in rhythmShockwaves.indices) {
                val sw = rhythmShockwaves[i]
                if (!sw.active) continue
                sw.progress += safeDt / sw.durationSec
                if (sw.progress >= 1f) {
                    sw.active = false
                    sw.progress = 0f
                } else {
                    anyShockwaveActive = true
                }
            }

            // 推进轨道共振微粒与径向轻推平滑回弹
            val kickDecay = expAlpha(safeDt, 0.280f)
            val twoPiF = (2.0 * PI).toFloat()
            val orbitSpeedBoost = 0.85f + macroAuraBloom * 0.42f + liveMidEnergy * 0.55f + liveHighEnergy * 0.35f
            for (i in rhythmParticles.indices) {
                val p = rhythmParticles[i]
                if (effectiveDt > 0f) {
                    var nextAngle = p.angleRad + p.angularVel * orbitSpeedBoost * effectiveDt
                    while (nextAngle >= twoPiF) nextAngle -= twoPiF
                    while (nextAngle < 0f) nextAngle += twoPiF
                    p.angleRad = nextAngle
                }
                if (p.radialKick > 0.0005f) {
                    p.radialKick *= (1f - kickDecay)
                    if (p.radialKick < 0.0005f) p.radialKick = 0f
                }
            }

            if (anyShockwaveActive ||
                abs(liveBassEnergy - 0.08f) > 0.004f ||
                abs(macroAuraBloom - 0.16f) > 0.006f ||
                liveBeatImpulse > 0.004f ||
                rhythmBeatSplitFactor > 0.004f
            ) {
                keepRunning = true
            }
        }

        return keepRunning || isPlaying || paletteTransitionActive
    }

    private fun stepStarfield(effectiveDt: Float) {
        val t = elapsedSec
        // 全局深空星际微风：风向以无理频超慢演变，彻底打破线性单调循环
        val windAngle = t * 0.0431 + 0.72 * sin(t * 0.0269)
        val windX = (cos(windAngle) * 0.0078).toFloat()
        val windY = (-0.0105 + sin(windAngle) * 0.0048).toFloat()

        for (i in stars.indices) {
            val s = stars[i]
            val layerFactor = when (s.layer) {
                0 -> 0.55f
                1 -> 0.92f
                else -> 1.32f
            }
            // 局部柔性涡流：随空间位置与无界时间平滑变化
            val curlX = sin(t * 0.1732 + s.y * 4.6 + s.twinklePhase).toFloat() * 0.0046f * s.swirlScale
            val curlY = cos(t * 0.1319 + s.x * 4.2 - s.twinklePhase * 0.7).toFloat() * 0.0038f * s.swirlScale

            s.x += (s.vx + windX * layerFactor + curlX) * effectiveDt
            s.y += (s.vy + windY * layerFactor + curlY) * effectiveDt
            s.ageSec += effectiveDt

            val outOfBounds = s.x < -0.06f || s.x > 1.06f || s.y < -0.06f || s.y > 1.06f
            if (s.ageSec >= s.lifeSec || outOfBounds) {
                respawnStar(s, windX, windY, outOfBounds)
            }
        }
    }

    /**
     * 计算单颗星尘当前的综合不透明度（自然生命周期淡入淡出 * 边界平滑渐隐 * 无理频柔和闪烁）。
     */
    fun computeStarAlpha(star: AmbientStarParticle): Float {
        val lifeRatio = (star.ageSec / star.lifeSec).coerceIn(0f, 1f)
        val lifeEnvelope = sin(lifeRatio * PI).toFloat().coerceAtLeast(0f).pow(0.65f)
        val edgeX = minOf((star.x + 0.06f) / 0.10f, (1.06f - star.x) / 0.10f).coerceIn(0f, 1f)
        val edgeY = minOf((star.y + 0.06f) / 0.10f, (1.06f - star.y) / 0.10f).coerceIn(0f, 1f)
        val edgeFade = edgeX * edgeY
        val twinkle = 0.34f + 0.66f * (0.5f + 0.5f * sin(elapsedSec * star.twinkleFreq + star.twinklePhase).toFloat())
        val baseLayerAlpha = when (star.layer) {
            0 -> 0.44f
            1 -> 0.66f
            else -> 0.90f
        }
        val highBreathGain = 1f + starHighSparkle * when (star.layer) {
            2 -> 0.40f
            1 -> 0.22f
            else -> 0.08f
        }
        return (baseLayerAlpha * lifeEnvelope * edgeFade * twinkle * highBreathGain).coerceIn(0f, 0.98f)
    }

    /**
     * 「2 主 1 辅」3 气团液态丝绸物理仿真（迁移学习自 BreezeMusic Desktop `fluid_aurora` 三核架构，专为移动端竖/横屏深度调优）：
     * - 低共享洋流 + 独立非对称无理频局部涡旋，避免靠拢气团被同向吹进同一角落；
     * - 群体质心居中回拉力（Centroid Anchor），令整体构图重心稳居中腹，绝不出现集体逃往一角导致半屏空黑；
     * - 22–36s 舒缓错相成对偶遇交融 + 抗三体同时扎堆护栏：同一时刻至多 1 对进入柔和交融窗，第 3 团在对侧自然平衡；
     * - 低帧率（24/30fps）自动 2 子步积分确保轨迹与 120fps 高度一致且绝对平滑。
     */
    private fun stepFluidGasPhysics(effectiveDt: Float) {
        val subSteps = if (effectiveDt > 0.025f) 2 else 1
        val subDt = effectiveDt / subSteps.toFloat()
        val tBase = elapsedSec - effectiveDt.toDouble()

        val b0 = fluidBlobs[0]
        val b1 = fluidBlobs[1]
        val b2 = fluidBlobs[2]

        for (stepIdx in 1..subSteps) {
            val t = tBase + (subDt * stepIdx).toDouble()

            fluidPairFx[0] = 0f; fluidPairFy[0] = 0f
            fluidPairFx[1] = 0f; fluidPairFy[1] = 0f
            fluidPairFx[2] = 0f; fluidPairFy[2] = 0f

            // 三对互不通约低频非周期偶遇亲和波（~24..38s 舒缓起伏，偶遇交融而不高频弹撞）
            val aff0 = (0.56 * sin(t * 0.185 + 0.40) + 0.44 * sin(t * 0.185 * GOLDEN_RATIO + 2.30)).toFloat()
            val aff1 = (0.56 * sin(t * 0.163 + 2.55) + 0.44 * sin(t * 0.163 * SQRT_2 + 0.90)).toFloat()
            val aff2 = (0.56 * sin(t * 0.207 + 4.45) + 0.44 * sin(t * 0.207 * SQRT_3 + 3.10)).toFloat()

            // C1 光滑 Softmax 软竞争门控（彻底消除离散单对硬切换引发的突兀力阶跃）
            val e0 = exp((aff0 * 5.6f).toDouble()).toFloat()
            val e1 = exp((aff1 * 5.6f).toDouble()).toFloat()
            val e2 = exp((aff2 * 5.6f).toDouble()).toFloat()
            val eSum = e0 + e1 + e2 + 1.45f

            val swirlSign = sin(t * 0.15 * SQRT_2 + 0.85).toFloat()

            for (pIdx in 0 until 3) {
                val i = when (pIdx) {
                    0 -> 0
                    1 -> 1
                    else -> 2
                }
                val j = when (pIdx) {
                    0 -> 1
                    1 -> 2
                    else -> 0
                }
                val aff = when (pIdx) {
                    0 -> aff0
                    1 -> aff1
                    else -> aff2
                }
                val share = when (pIdx) {
                    0 -> e0 / eSum
                    1 -> e1 / eSum
                    else -> e2 / eSum
                }
                val rawWindow = smoothstepFloat(0.22f, 0.82f, aff)
                val mergeWeight = smoothstepFloat(0.22f, 0.64f, rawWindow * share * 1.95f)

                val bi = fluidBlobs[i]
                val bj = fluidBlobs[j]
                val dx = bi.x - bj.x
                val dy = bi.y - bj.y
                val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat() + 0.0001f
                val nx = dx / dist
                val ny = dy / dist
                val tx = -ny
                val ty = nx

                // 交融窗受力：柔和引力拉近 + 切向缠绕错身 + 极近核芯防塌缩软斥力
                var mergeFx = 0f
                var mergeFy = 0f
                if (dist > 0.16f) {
                    val pull = (dist - 0.16f).coerceAtMost(0.48f) * 0.36f
                    mergeFx -= nx * pull
                    mergeFy -= ny * pull
                }
                if (dist < 0.52f) {
                    val shear = swirlSign * (0.52f - dist) * 0.16f
                    mergeFx += tx * shear
                    mergeFy += ty * shear
                }
                if (dist < 0.15f) {
                    val corePush = (0.15f - dist) * 1.15f
                    mergeFx += nx * corePush
                    mergeFy += ny * corePush
                }

                // 舒展态受力：维持自然构图间距，徐徐拉开已交融过的气团并由第 3 团对侧平衡
                var comfortFx = 0f
                var comfortFy = 0f
                val comfortDist = 0.48f
                if (dist < comfortDist) {
                    val push = (comfortDist - dist) * 0.56f
                    comfortFx += nx * push
                    comfortFy += ny * push
                    val shear = swirlSign * (comfortDist - dist) * 0.09f
                    comfortFx += tx * shear
                    comfortFy += ty * shear
                }

                val fx = comfortFx * (1f - mergeWeight) + mergeFx * mergeWeight
                val fy = comfortFy * (1f - mergeWeight) + mergeFy * mergeWeight
                fluidPairFx[i] += fx
                fluidPairFy[i] += fy
                fluidPairFx[j] -= fx
                fluidPairFy[j] -= fy
            }

            // 群体质心防偏角锚点：确保三团整体几何重心稳居画布中腹，杜绝集体扎堆跑进角落导致半屏空旷
            val centroidX = (b0.x + b1.x + b2.x) / 3f
            val centroidY = (b0.y + b1.y + b2.y) / 3f
            val centroidFx = (0.50f - centroidX) * 0.64f
            val centroidFy = (0.50f - centroidY) * 0.58f

            val damp = exp((-1.75f * subDt).toDouble()).toFloat()
            for (i in 0 until AURORA_ORB_COUNT) {
                val b = fluidBlobs[i]
                val s = b.seed.toDouble()
                val freqScale = when (i) {
                    0 -> GOLDEN_RATIO
                    1 -> SQRT_3
                    else -> SQRT_2
                }
                val freqScaleY = when (i) {
                    0 -> SQRT_2
                    1 -> GOLDEN_RATIO
                    else -> SQRT_3
                }

                // 轻柔共享背景暗流 + 各自独立非对称无理频微涡旋（避免近距双团被同向洋流打包吹向墙角）
                val gx = (
                    0.032 * cos(b.y * 3.2 + t * 0.19) +
                        0.022 * sin((b.x + b.y) * 2.6 - t * 0.14 * GOLDEN_RATIO)
                    ).toFloat()
                val gy = (
                    -0.032 * sin(b.x * 3.1 - t * 0.17 * SQRT_2) +
                        0.022 * cos((b.x - b.y) * 2.7 + t * 0.13 * SQRT_3)
                    ).toFloat()

                val lx = (
                    0.074 * cos(b.y * 4.1 - t * (0.19 + 0.035 * i) + s) +
                        0.048 * sin(t * 0.16 * freqScale + s * 1.3)
                    ).toFloat()
                val ly = (
                    -0.074 * sin(b.x * 3.9 + t * (0.17 + 0.032 * i) + s) +
                        0.048 * cos(t * 0.14 * freqScaleY - s * 1.1)
                    ).toFloat()

                // 柔边界容器回拉力（宽松舒展，边界平缓托住，零硬折返）
                var containFx = (0.5f - b.x) * 0.10f
                var containFy = (0.5f - b.y) * 0.08f
                if (b.x < 0.16f) containFx += (0.16f - b.x) * 1.30f
                else if (b.x > 0.84f) containFx -= (b.x - 0.84f) * 1.30f
                if (b.y < 0.15f) containFy += (0.15f - b.y) * 1.30f
                else if (b.y > 0.85f) containFy -= (b.y - 0.85f) * 1.30f

                val fx = gx + lx + containFx + centroidFx + fluidPairFx[i]
                val fy = gy + ly + containFy + centroidFy + fluidPairFy[i]

                b.vx = (b.vx + fx * subDt) * damp
                b.vy = (b.vy + fy * subDt) * damp

                val speed = hypot(b.vx.toDouble(), b.vy.toDouble()).toFloat()
                val maxSpeed = 0.15f
                if (speed > maxSpeed) {
                    val scale = maxSpeed / speed
                    b.vx *= scale
                    b.vy *= scale
                }

                b.x = (b.x + b.vx * subDt).coerceIn(0.10f, 0.90f)
                b.y = (b.y + b.vy * subDt).coerceIn(0.10f, 0.90f)

                // 椭圆主轴采用 π-周期（180°轴对称）最短角差追踪 + 速度平滑门控 + 角速度软限幅：
                // 彻底消灭速度反向或低速拐弯时椭圆猛甩 180° 导致的形态跳变
                val velAlignWeight = smoothstepFloat(0.014f, 0.068f, speed)
                val idleDriftRate = when (i) {
                    0 -> 0.10f
                    1 -> -0.09f
                    else -> 0.08f
                }
                val rawAngleDelta = if (velAlignWeight > 0.001f) {
                    val velAngle = atan2(b.vy.toDouble(), b.vx.toDouble())
                    // 2 倍角求最短轴对称夹角 ∈ [-π/2, +π/2]，速度反向 180° 时夹角为 0，零甩尾
                    val piSymDelta = (
                        0.5 * atan2(
                            sin(2.0 * (velAngle - b.smoothAngleRad.toDouble())),
                            cos(2.0 * (velAngle - b.smoothAngleRad.toDouble()))
                        )
                        ).toFloat()
                    val followGain = (1.0 - exp((-1.05 * subDt).toDouble())).toFloat()
                    piSymDelta * followGain * velAlignWeight + idleDriftRate * subDt * (1f - velAlignWeight)
                } else {
                    idleDriftRate * subDt
                }
                val maxAngStep = 0.52f * subDt
                b.smoothAngleRad += rawAngleDelta.coerceIn(-maxAngStep, maxAngStep)

                // 低速转向时形态温和收圆，仅顺流加速时柔顺舒展，彻底消除任何形变突跳
                val speedStretch = smoothstepFloat(0.015f, 0.125f, speed) * 0.19f
                val breathStretch = 0.055f * sin(t * 0.27 * freqScale + s).toFloat()
                val targetStretch = (1.05f + speedStretch + breathStretch).coerceIn(1.02f, 1.30f)
                val stretchFollow = (1.0 - exp((-1.8 * subDt).toDouble())).toFloat()
                b.smoothStretch += (targetStretch - b.smoothStretch) * stretchFollow
            }
        }

        syncFluidOrbsSnapshot()
    }

    /**
     * 将 3 个物理气团状态同步至对外可观测快照 [auroraOrbs]（「2 主 1 辅」体量分级，供 AGSL、Canvas 降级与回归测试统一读取）。
     */
    private fun syncFluidOrbsSnapshot() {
        val t = elapsedSec
        for (i in 0 until AURORA_ORB_COUNT) {
            val b = fluidBlobs[i]
            val baseRadius = when (i) {
                0 -> 0.342
                1 -> 0.332
                else -> 0.282
            }
            val breathAmp = when (i) {
                0 -> 0.030
                1 -> 0.028
                else -> 0.024
            }
            val breathPhase = when (i) {
                0 -> t * 0.27 * GOLDEN_RATIO
                1 -> t * 0.24 * SQRT_3 + 1.8
                else -> t * 0.22 * SQRT_2 + 3.5
            }
            val radius = (baseRadius + breathAmp * sin(breathPhase) + 0.014 * cos(t * 0.18 * SQRT_2 + b.seed)).toFloat()
            val stretch = b.smoothStretch.coerceIn(1.02f, 1.30f)
            val baseAlpha = if (i == 2) 0.78 else 0.90
            auroraOrbs[i].apply {
                normX = b.x
                normY = b.y
                radiusRatio = radius
                scaleX = stretch
                scaleY = (1f / sqrt(stretch)).coerceIn(0.75f, 1f)
                rotationDeg = wrapDeg(b.smoothAngleRad.toDouble() / DEG_TO_RAD_D)
                alphaScale = (baseAlpha + 0.10 * sin(t * 0.22 + b.seed * 1.4)).toFloat()
            }
        }
    }

    /**
     * 更新 3 团深空星云无理频连续漫游快照。
     */
    private fun updateNebulaCloudsSnapshot() {
        val t = elapsedSec
        nebulaClouds[0].apply {
            normX = (0.30 + 0.11 * cos(t * 0.141) + 0.05 * sin(t * 0.141 * GOLDEN_RATIO + 0.8)).toFloat()
            normY = (0.30 + 0.09 * sin(t * 0.119 * SQRT_2) + 0.04 * cos(t * 0.097 * SQRT_3)).toFloat()
            radiusRatio = (0.58 + 0.06 * sin(t * 0.181 * GOLDEN_RATIO)).toFloat()
            scaleX = (1.14 + 0.12 * cos(t * 0.091 * SQRT_2)).toFloat()
            scaleY = (0.90 + 0.10 * sin(t * 0.107 * SQRT_3)).toFloat()
            rotationDeg = wrapDeg(t * 2.1 + 15.0 * sin(t * 0.061 * GOLDEN_RATIO))
            alphaScale = (0.86 + 0.16 * sin(t * 0.163)).toFloat()
        }
        nebulaClouds[1].apply {
            normX = (0.72 - 0.10 * sin(t * 0.127 * SQRT_2 + 1.2) + 0.05 * cos(t * 0.103 * SQRT_3)).toFloat()
            normY = (0.64 + 0.09 * cos(t * 0.137 * GOLDEN_RATIO + 0.5) + 0.04 * sin(t * 0.089 * PI * 0.25)).toFloat()
            radiusRatio = (0.54 + 0.05 * cos(t * 0.167 * SQRT_3 + 1.1)).toFloat()
            scaleX = (0.92 + 0.14 * sin(t * 0.097 * GOLDEN_RATIO)).toFloat()
            scaleY = (1.15 + 0.12 * cos(t * 0.083 * SQRT_2)).toFloat()
            rotationDeg = wrapDeg(-t * 1.9 + 18.0 * cos(t * 0.053 * SQRT_3))
            alphaScale = (0.84 + 0.16 * cos(t * 0.149 + 1.7)).toFloat()
        }
        nebulaClouds[2].apply {
            normX = (0.48 + 0.12 * sin(t * 0.113 * SQRT_3 + 2.4) + 0.04 * cos(t * 0.139 * PI * 0.25)).toFloat()
            normY = (0.48 - 0.08 * cos(t * 0.109 * SQRT_2 + 0.9) + 0.05 * sin(t * 0.131 * GOLDEN_RATIO)).toFloat()
            radiusRatio = (0.48 + 0.06 * sin(t * 0.193 * SQRT_2 + 2.0)).toFloat()
            scaleX = (1.18 + 0.14 * sin(t * 0.079 * SQRT_3)).toFloat()
            scaleY = (0.86 + 0.12 * cos(t * 0.097 * GOLDEN_RATIO)).toFloat()
            rotationDeg = wrapDeg(t * 1.7 + 14.0 * sin(t * 0.067 * SQRT_2))
            alphaScale = (0.82 + 0.18 * sin(t * 0.131 + 2.8)).toFloat()
        }
    }

    /**
     * 更新律动光晕底层 3 团无理频慢漂偏心三色星云快照（持续流动交融，绝不僵化循环）。
     */
    private fun updateRhythmAmbientOrbsSnapshot() {
        val t = elapsedSec
        rhythmAmbientOrbs[0].apply {
            normX = (0.26 + 0.16 * cos(t * 0.119) + 0.07 * sin(t * 0.119 * GOLDEN_RATIO + 0.6)).toFloat()
            normY = (0.24 + 0.14 * sin(t * 0.103 * SQRT_2) + 0.06 * cos(t * 0.089 * SQRT_3)).toFloat()
            radiusRatio = (0.62 + 0.08 * sin(t * 0.161 * GOLDEN_RATIO)).toFloat()
            scaleX = (1.22 + 0.16 * cos(t * 0.097 * SQRT_2)).toFloat()
            scaleY = (0.86 + 0.14 * sin(t * 0.113 * SQRT_3)).toFloat()
            rotationDeg = wrapDeg(t * 2.6 + 18.0 * sin(t * 0.071 * GOLDEN_RATIO))
            alphaScale = (0.70 + 0.24 * sin(evolutionPhaseA * 0.88 + 0.5)).toFloat()
        }
        rhythmAmbientOrbs[1].apply {
            normX = (0.76 - 0.15 * sin(t * 0.113 * SQRT_2 + 1.3) + 0.06 * cos(t * 0.093 * SQRT_3)).toFloat()
            normY = (0.72 + 0.13 * cos(t * 0.127 * GOLDEN_RATIO + 0.9) + 0.06 * sin(t * 0.101 * PI * 0.25)).toFloat()
            radiusRatio = (0.60 + 0.07 * cos(t * 0.153 * SQRT_3 + 1.4)).toFloat()
            scaleX = (0.88 + 0.16 * sin(t * 0.107 * GOLDEN_RATIO)).toFloat()
            scaleY = (1.20 + 0.15 * cos(t * 0.089 * SQRT_2)).toFloat()
            rotationDeg = wrapDeg(-t * 2.3 + 20.0 * cos(t * 0.061 * SQRT_3))
            alphaScale = (0.68 + 0.26 * cos(evolutionPhaseB * 0.79 + 2.1)).toFloat()
        }
        rhythmAmbientOrbs[2].apply {
            normX = (0.50 + 0.18 * sin(t * 0.097 * SQRT_3 + 2.5) + 0.07 * cos(t * 0.131 * PI * 0.25)).toFloat()
            normY = (0.48 - 0.15 * cos(t * 0.107 * GOLDEN_RATIO + 1.2) + 0.06 * sin(t * 0.091 * SQRT_2)).toFloat()
            radiusRatio = (0.56 + 0.08 * sin(t * 0.149 * SQRT_2 + 1.8)).toFloat()
            scaleX = (1.16 + 0.17 * sin(t * 0.083 * SQRT_3)).toFloat()
            scaleY = (0.90 + 0.15 * cos(t * 0.101 * GOLDEN_RATIO)).toFloat()
            rotationDeg = wrapDeg(t * 1.9 + 22.0 * sin(t * 0.059 * SQRT_2))
            alphaScale = (0.62 + 0.28 * sin(evolutionPhaseC * 0.73 + 3.4)).toFloat()
        }
    }

    fun computeRhythmPulse(): Float {
        val m = playMomentum
        val wave = 0.5f + 0.34f * sin(elapsedSec * 1.73).toFloat() + 0.16f * cos(elapsedSec * 1.73 * GOLDEN_RATIO + 0.8).toFloat()
        return 0.96f + (0.04f + 0.09f * m) * wave
    }

    fun computeRhythmParticleAlpha(p: RhythmOrbitalParticle): Float {
        val twinkle = 0.36f + 0.64f * (0.5f + 0.5f * sin(elapsedSec * p.twinkleFreq + p.twinklePhase).toFloat())
        val highBoost = 1f + (liveHighEnergy * 0.38f + macroAuraBloom * 0.16f) * playMomentum
        val baseLayerAlpha = when (p.layer) {
            0 -> 0.42f
            1 -> 0.58f
            else -> 0.74f
        }
        return (baseLayerAlpha * twinkle * highBoost).coerceIn(0f, 0.90f)
    }

    companion object {
        const val STAR_COUNT = 56
        const val AURORA_ORB_COUNT = 3
        const val NEBULA_CLOUD_COUNT = 3
        const val RHYTHM_AMBIENT_ORB_COUNT = 3
        const val RHYTHM_SHOCKWAVE_POOL_SIZE = 4
        const val RHYTHM_PARTICLE_COUNT = 26
        const val RHYTHM_SHOCKWAVE_COOLDOWN_SEC = 0.30f
        const val RHYTHM_WAVE_SEGMENTS = 64
        const val PALETTE_CROSSFADE_DURATION_SEC = 0.68f
        const val REDUCED_MOTION_CROSSFADE_DURATION_SEC = 0.12f

        private const val GOLDEN_RATIO = 1.618033988749895
        private const val SQRT_2 = 1.4142135623730951
        private const val SQRT_3 = 1.7320508075688772

        // 预计算极坐标单位圆与 2/3/5/7 阶角谐波三角查表（每帧 64 顶点纯乘加，0 堆分配）
        val RHYTHM_COS1 = FloatArray(RHYTHM_WAVE_SEGMENTS) { i -> cos(2.0 * PI * i / RHYTHM_WAVE_SEGMENTS).toFloat() }
        val RHYTHM_SIN1 = FloatArray(RHYTHM_WAVE_SEGMENTS) { i -> sin(2.0 * PI * i / RHYTHM_WAVE_SEGMENTS).toFloat() }
        val RHYTHM_COS2 = FloatArray(RHYTHM_WAVE_SEGMENTS) { i -> cos(4.0 * PI * i / RHYTHM_WAVE_SEGMENTS).toFloat() }
        val RHYTHM_SIN2 = FloatArray(RHYTHM_WAVE_SEGMENTS) { i -> sin(4.0 * PI * i / RHYTHM_WAVE_SEGMENTS).toFloat() }
        val RHYTHM_COS3 = FloatArray(RHYTHM_WAVE_SEGMENTS) { i -> cos(6.0 * PI * i / RHYTHM_WAVE_SEGMENTS).toFloat() }
        val RHYTHM_SIN3 = FloatArray(RHYTHM_WAVE_SEGMENTS) { i -> sin(6.0 * PI * i / RHYTHM_WAVE_SEGMENTS).toFloat() }
        val RHYTHM_COS5 = FloatArray(RHYTHM_WAVE_SEGMENTS) { i -> cos(10.0 * PI * i / RHYTHM_WAVE_SEGMENTS).toFloat() }
        val RHYTHM_SIN5 = FloatArray(RHYTHM_WAVE_SEGMENTS) { i -> sin(10.0 * PI * i / RHYTHM_WAVE_SEGMENTS).toFloat() }
        val RHYTHM_COS7 = FloatArray(RHYTHM_WAVE_SEGMENTS) { i -> cos(14.0 * PI * i / RHYTHM_WAVE_SEGMENTS).toFloat() }
        val RHYTHM_SIN7 = FloatArray(RHYTHM_WAVE_SEGMENTS) { i -> sin(14.0 * PI * i / RHYTHM_WAVE_SEGMENTS).toFloat() }

        /**
         * 零分配构建 C1 连续闭环极坐标 2/3/5/7 阶谐波声波环（复用 Path.rewind() 保留底层顶点缓冲区）。
         * 利用和角恒等式 sin(nθ + φ) = sin(nθ)cos(φ) + cos(nθ)sin(φ) 彻底消除顶点循环内的三角函数调用。
         */
        fun buildHarmonicWavePath(
            outPath: Path,
            cx: Float,
            cy: Float,
            baseRadius: Float,
            amp2: Float = 0f,
            phase2Rad: Double = 0.0,
            amp3: Float,
            phase3Rad: Double,
            amp5: Float,
            phase5Rad: Double,
            amp7: Float,
            phase7Rad: Double,
            step: Int = 1
        ) {
            outPath.rewind()
            val n = RHYTHM_WAVE_SEGMENTS
            val safeStep = if (step >= 2) 2 else 1
            val c2 = cos(phase2Rad).toFloat()
            val s2 = sin(phase2Rad).toFloat()
            val c3 = cos(phase3Rad).toFloat()
            val s3 = sin(phase3Rad).toFloat()
            val c5 = cos(phase5Rad).toFloat()
            val s5 = sin(phase5Rad).toFloat()
            val c7 = cos(phase7Rad).toFloat()
            val s7 = sin(phase7Rad).toFloat()

            val lastIdx = n - safeStep
            var rTmp = baseRadius * (
                1f +
                    amp2 * (RHYTHM_SIN2[lastIdx] * c2 + RHYTHM_COS2[lastIdx] * s2) +
                    amp3 * (RHYTHM_SIN3[lastIdx] * c3 + RHYTHM_COS3[lastIdx] * s3) +
                    amp5 * (RHYTHM_SIN5[lastIdx] * c5 + RHYTHM_COS5[lastIdx] * s5) +
                    amp7 * (RHYTHM_SIN7[lastIdx] * c7 + RHYTHM_COS7[lastIdx] * s7)
                )
            var prevX = cx + RHYTHM_COS1[lastIdx] * rTmp
            var prevY = cy + RHYTHM_SIN1[lastIdx] * rTmp

            rTmp = baseRadius * (
                1f +
                    amp2 * (RHYTHM_SIN2[0] * c2 + RHYTHM_COS2[0] * s2) +
                    amp3 * (RHYTHM_SIN3[0] * c3 + RHYTHM_COS3[0] * s3) +
                    amp5 * (RHYTHM_SIN5[0] * c5 + RHYTHM_COS5[0] * s5) +
                    amp7 * (RHYTHM_SIN7[0] * c7 + RHYTHM_COS7[0] * s7)
                )
            val firstX = cx + RHYTHM_COS1[0] * rTmp
            val firstY = cy + RHYTHM_SIN1[0] * rTmp
            val startMidX = (prevX + firstX) * 0.5f
            val startMidY = (prevY + firstY) * 0.5f
            outPath.moveTo(startMidX, startMidY)

            prevX = firstX
            prevY = firstY
            var idx = safeStep
            while (idx < n) {
                rTmp = baseRadius * (
                    1f +
                        amp2 * (RHYTHM_SIN2[idx] * c2 + RHYTHM_COS2[idx] * s2) +
                        amp3 * (RHYTHM_SIN3[idx] * c3 + RHYTHM_COS3[idx] * s3) +
                        amp5 * (RHYTHM_SIN5[idx] * c5 + RHYTHM_COS5[idx] * s5) +
                        amp7 * (RHYTHM_SIN7[idx] * c7 + RHYTHM_COS7[idx] * s7)
                    )
                val curX = cx + RHYTHM_COS1[idx] * rTmp
                val curY = cy + RHYTHM_SIN1[idx] * rTmp
                outPath.quadTo(prevX, prevY, (prevX + curX) * 0.5f, (prevY + curY) * 0.5f)
                prevX = curX
                prevY = curY
                idx += safeStep
            }
            outPath.quadTo(prevX, prevY, startMidX, startMidY)
            outPath.close()
        }
    }
}

