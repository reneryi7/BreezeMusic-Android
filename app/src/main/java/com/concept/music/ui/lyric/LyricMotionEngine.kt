package com.concept.music.ui.lyric

import android.graphics.Color as AndroidColor
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.concept.music.data.model.LyricWord
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.rememberIsScreenActiveAndVisible
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 全端共享逐字歌词动效与流光参数规范（纯 Kotlin 数值模型，支持 JVM 连续性单元测试）：
 * - 融合原桌面歌词「单字/单词柔边双色流光 + 主题色彩光辉光」与播放页「整句连续衔接 + 克制弹性上抬」；
 * - 羽化宽度与上抬幅度全部以字号 `em` 为基准（告别桌面 `-2.4dp` 过大跳跃与播放页 `3.4px` 裸像素漂移）；
 * - 阴影辉光半径采用 2 档固定量化（短音/长音）+ 连续 alpha 调制，保护 Skia Shadow Glyph Atlas 缓存命中率。
 */
data class LyricMotionSpec(
    val fadeWidthEm: Float,
    val frontAnchorStop: Float = 0.52f,
    val maxCrestSecondaryMix: Float,
    val maxLongWhiteBoost: Float,
    val phraseGapThresholdMs: Long = 120L,
    val phraseTailSweepMs: Long,
    val maxLiftEm: Float,
    val minLiftDp: Float,
    val maxLiftDp: Float,
    val baseScaleBoost: Float,
    val longExtraScaleBoost: Float,
    val attackMinMs: Float,
    val attackMaxMs: Float,
    val releaseMinMs: Float,
    val releaseMaxMs: Float,
    val releaseTailAfterEndMs: Long,
    val shortSyllableMinMs: Float = 40f,
    val shortSyllableFullMs: Float = 180f,
    val longNoteStartMs: Float = 550f,
    val longNoteFullMs: Float = 1100f,
    val longBreathFreqHz: Float,
    val longBreathAmp: Float,
    val shortGlowRadiusDp: Float,
    val longGlowRadiusDp: Float,
    val shortGlowMaxAlpha: Float,
    val longGlowMaxAlpha: Float
) {
    val activeTailWindowMs: Long
        get() = maxOf(phraseTailSweepMs, releaseTailAfterEndMs) + 40L

    companion object {
        /** 独立全屏歌词页：流光舒展、辉光通透、上抬克制丝滑 */
        val DEDICATED_PAGE = LyricMotionSpec(
            fadeWidthEm = 0.68f,
            maxCrestSecondaryMix = 0.84f,
            maxLongWhiteBoost = 0.24f,
            phraseTailSweepMs = 115L,
            maxLiftEm = 0.055f,
            minLiftDp = 1.1f,
            maxLiftDp = 2.6f,
            baseScaleBoost = 0.024f,
            longExtraScaleBoost = 0.022f,
            attackMinMs = 90f,
            attackMaxMs = 170f,
            releaseMinMs = 180f,
            releaseMaxMs = 280f,
            releaseTailAfterEndMs = 160L,
            longBreathFreqHz = 1.15f,
            longBreathAmp = 0.007f,
            shortGlowRadiusDp = 6.0f,
            longGlowRadiusDp = 11.0f,
            shortGlowMaxAlpha = 0.36f,
            longGlowMaxAlpha = 0.64f
        )

        /** 跨应用系统桌面歌词 & 应用内回退悬浮歌词：与独立全屏歌词页 100% 共享完全一致的动效参数 */
        val DESKTOP_OVERLAY: LyricMotionSpec = DEDICATED_PAGE

        /** 横屏沉浸页 & 竖屏封面迷你歌词 */
        val COMPACT_IN_APP = LyricMotionSpec(
            fadeWidthEm = 0.62f,
            maxCrestSecondaryMix = 0.80f,
            maxLongWhiteBoost = 0.20f,
            phraseTailSweepMs = 100L,
            maxLiftEm = 0.045f,
            minLiftDp = 0.8f,
            maxLiftDp = 1.9f,
            baseScaleBoost = 0.020f,
            longExtraScaleBoost = 0.016f,
            attackMinMs = 85f,
            attackMaxMs = 160f,
            releaseMinMs = 160f,
            releaseMaxMs = 240f,
            releaseTailAfterEndMs = 140L,
            longBreathFreqHz = 1.10f,
            longBreathAmp = 0.006f,
            shortGlowRadiusDp = 5.0f,
            longGlowRadiusDp = 8.5f,
            shortGlowMaxAlpha = 0.32f,
            longGlowMaxAlpha = 0.54f
        )
    }
}

/** 同一视觉行内停顿 <= phraseGapThresholdMs 的连续流光短语段（共享世界坐标 LinearGradient） */
data class LyricPhraseRun(
    val startWordIndex: Int,
    val endWordIndexInclusive: Int,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val leftPx: Float,
    val rightPx: Float,
    val tailSweepMs: Long
)

data class PhraseSweepState(
    /** -1 = 尚未起唱（纯未唱色），0 = 正在平滑扫光，1 = 尾翼完全推出（纯已唱主色） */
    val phase: Int,
    val gradStartPx: Float,
    val gradWidthPx: Float,
    val crestMix: Float,
    val whiteBoost: Float
)

data class WordKineticState(
    val liftOffsetYPx: Float,
    val scale: Float,
    val glowAlpha: Float,
    val useLongGlowRadius: Boolean,
    val longWeight: Float
)

/**
 * 原子换行词团（防止 KRC 拆分英文音节如 `re`/`mem`/`ber ` 从单词中间劈断，并避免中文标点落行首）。
 */
data class LyricWordCluster(
    val startWordIndex: Int,
    val endWordIndexInclusive: Int
)

object LyricMotionEngine {

    val SHADER_STOPS = floatArrayOf(0.00f, 0.28f, 0.50f, 0.78f, 1.00f)

    /** 与独立全屏歌词页严格一致的辉光混色与句间过渡常量 */
    const val GLOW_TINT_MIX = 0.35f
    /** Pass 1 仅承载纯净外发光阴影，低底字 alpha 避免透过半透明未唱字提前染黄（绘制期保底 alpha >= 4 防 Skia early-out） */
    const val GLOW_FILL_ALPHA_FACTOR = 0.06f
    /** 桌面悬浮歌词双层跨背景可读性护栏（Pass 0A 圆润微描边 + Pass 0B 柔和立体外影，严格与 LinearGradient 画笔隔离） */
    const val DESKTOP_STROKE_WIDTH_RATIO = 0.105f
    const val DESKTOP_STROKE_MIN_DP = 1.6f
    const val DESKTOP_STROKE_MAX_DP = 3.0f
    const val DESKTOP_STROKE_MAX_ALPHA = 0.78f
    const val DESKTOP_STROKE_MIN_ALPHA_DURING_GLOW = 0.58f
    const val DESKTOP_SHADOW_RADIUS_DP = 2.6f
    const val DESKTOP_SHADOW_DY_DP = 0.9f
    const val DESKTOP_SHADOW_MAX_ALPHA = 0.56f
    /** 活跃词绽放辉光时暗影柔和让渡：满辉光仍保底 28%（而非 15%），配合 Pass 0A 实体微描边彻底根治纯白背景唱诵字“消失” */
    const val DESKTOP_SHADOW_GLOW_YIELD = 0.50f
    const val ACTIVE_LINE_SCALE = 1.05f
    const val SECONDARY_LINE_SCALE = 0.93f
    const val SECONDARY_LINE_ALPHA = 0.62f
    const val TRANSLATION_LINE_ALPHA = 0.90f
    const val DESKTOP_UNPLAYED_ALPHA = 0.84f
    const val LINE_TRANSITION_DURATION_MS = 420L
    const val COLOR_TRANSITION_DURATION_MS = 480L
    const val TRANSLATION_COLOR_DURATION_MS = 260L

    /**
     * 零分配精确求值播放页同款 `CubicBezier(0.22, 0.90, 0.28, 1.0)` 缓动曲线，
     * 供原生 `Canvas`（`NativeDesktopLyricView`）复现与 `ConceptMotion.LyricSmoothScrollEasing` 完全一致的句间丝滑曲线。
     */
    fun cubicBezierSmoothScroll(fraction: Float): Float {
        val x = fraction.coerceIn(0f, 1f)
        if (x <= 0f) return 0f
        if (x >= 1f) return 1f
        val x1 = 0.22f
        val y1 = 0.90f
        val x2 = 0.28f
        val y2 = 1.00f
        // 三次贝塞尔多项式系数：B(u) = ((a*u + b)*u + c)*u
        val ax = 1f - 3f * x2 + 3f * x1
        val bx = 3f * x2 - 6f * x1
        val cx = 3f * x1
        var u = x
        for (iter in 0 until 5) {
            val curX = ((ax * u + bx) * u + cx) * u - x
            val dx = (3f * ax * u + 2f * bx) * u + cx
            if (abs(curX) < 1e-4f || abs(dx) < 1e-5f) break
            u = (u - curX / dx).coerceIn(0f, 1f)
        }
        val ay = 1f - 3f * y2 + 3f * y1
        val by = 3f * y2 - 6f * y1
        val cy = 3f * y1
        return (((ay * u + by) * u + cy) * u).coerceIn(0f, 1f)
    }

    private val CJK_NO_LINE_START_PUNCT = setOf(
        '，', '。', '、', '；', '：', '！', '？', '”', '’', '）', '》', '】', '」', '』',
        ',', '.', ';', ':', '!', '?', ')', ']', '}', '…', '—', '~'
    )
    private val CJK_NO_LINE_END_PUNCT = setOf(
        '“', '‘', '（', '《', '【', '「', '『', '(', '[', '{'
    )

    fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    fun isStandalonePunctuationOrBlank(text: String): Boolean {
        if (text.isBlank()) return true
        for (ch in text) {
            if (ch.isLetterOrDigit()) return false
        }
        return true
    }

    fun isLatinWordChar(ch: Char): Boolean {
        return (ch in 'A'..'Z') || (ch in 'a'..'z') || (ch in '0'..'9') || ch == '\'' || ch == '’' || ch == '-'
    }

    fun shouldKeepTogether(prevText: String, nextText: String): Boolean {
        if (prevText.isEmpty() || nextText.isEmpty()) return false
        val prevLast = prevText.last()
        val nextFirst = nextText.first()
        if (prevLast.isWhitespace() || nextFirst.isWhitespace()) return false
        // 英文/数字音节团簇（含 don't / self-made）不断词
        if (isLatinWordChar(prevLast) && isLatinWordChar(nextFirst)) return true
        // 避头标点黏附前词
        if (nextFirst in CJK_NO_LINE_START_PUNCT) return true
        // 避尾引号/括号黏附后词
        if (prevLast in CJK_NO_LINE_END_PUNCT) return true
        return false
    }

    fun groupWordsIntoAtomicClusters(words: List<LyricWord>): List<LyricWordCluster> {
        if (words.isEmpty()) return emptyList()
        val out = ArrayList<LyricWordCluster>(words.size)
        var start = 0
        for (i in 1 until words.size) {
            if (!shouldKeepTogether(words[i - 1].text, words[i].text)) {
                out.add(LyricWordCluster(start, i - 1))
                start = i
            }
        }
        out.add(LyricWordCluster(start, words.lastIndex))
        return out
    }

    fun computePhraseRuns(
        words: List<LyricWord>,
        wordLeftsPx: FloatArray,
        wordWidthsPx: FloatArray,
        wordGlyphWidthsPx: FloatArray,
        spec: LyricMotionSpec,
        startIndex: Int = 0,
        endIndexInclusive: Int = words.lastIndex
    ): List<LyricPhraseRun> {
        if (words.isEmpty() || startIndex > endIndexInclusive) return emptyList()
        val runs = ArrayList<LyricPhraseRun>(4)
        var runStart = startIndex
        for (i in startIndex..endIndexInclusive) {
            val cur = words[i]
            val curStart = cur.startTimeMs.coerceAtLeast(0L)
            val curEnd = curStart + cur.durationMs.coerceAtLeast(0L)
            val isLast = i == endIndexInclusive
            val next = if (!isLast) words[i + 1] else null
            val gapMs = if (next != null) next.startTimeMs - curEnd else Long.MAX_VALUE
            // 停顿 > threshold 或罕见重叠音节（gap < -12ms）拆为独立 Run，避免前后互相阻塞
            val shouldSplit = isLast || gapMs > spec.phraseGapThresholdMs || gapMs < -12L
            if (shouldSplit) {
                val firstW = words[runStart]
                val rStartMs = firstW.startTimeMs.coerceAtLeast(0L)
                var rEndMs = rStartMs
                for (k in runStart..i) {
                    val wkEnd = words[k].startTimeMs.coerceAtLeast(0L) + words[k].durationMs.coerceAtLeast(0L)
                    if (wkEnd > rEndMs) rEndMs = wkEnd
                }
                val leftPx = wordLeftsPx[runStart]
                val lastGlyphW = wordGlyphWidthsPx[i].takeIf { it > 0.5f } ?: wordWidthsPx[i]
                val rightPx = (wordLeftsPx[i] + lastGlyphW).coerceAtLeast(leftPx + 1f)
                val effectiveTail = if (gapMs in 1L..spec.phraseTailSweepMs * 3L) {
                    minOf(spec.phraseTailSweepMs, (gapMs * 0.65f).toLong().coerceAtLeast(36L))
                } else {
                    spec.phraseTailSweepMs
                }
                runs.add(
                    LyricPhraseRun(
                        startWordIndex = runStart,
                        endWordIndexInclusive = i,
                        startTimeMs = rStartMs,
                        endTimeMs = rEndMs.coerceAtLeast(rStartMs + 1L),
                        leftPx = leftPx,
                        rightPx = rightPx,
                        tailSweepMs = effectiveTail
                    )
                )
                runStart = i + 1
            }
        }
        return runs
    }

    /**
     * 计算连续短语段在 `posMs` 时刻的世界坐标渐变参数：
     * - `posMs <= run.startTimeMs` → `phase = -1`（100% 未唱色，且左极限 `u(leftPx) = 1.0` 无 50% 硬跳）；
     * - `posMs >= run.endTimeMs + run.tailSweepMs` → `phase = 1`（100% 已唱主色，右极限 `u(rightPx) = 0.0` 无 50% 硬切）；
     * - 词间 `gap <= 120ms` 共享同一渐变锋面，前字唱末柔光自然渗入后字左缘。
     */
    fun evaluatePhraseSweep(
        run: LyricPhraseRun,
        words: List<LyricWord>,
        wordLeftsPx: FloatArray,
        wordWidthsPx: FloatArray,
        wordGlyphWidthsPx: FloatArray,
        posMs: Long,
        fontSizePx: Float,
        spec: LyricMotionSpec
    ): PhraseSweepState {
        if (posMs <= run.startTimeMs) {
            return PhraseSweepState(-1, run.leftPx, 1f, 0f, 0f)
        }
        val sweepFinishMs = run.endTimeMs + run.tailSweepMs
        if (posMs >= sweepFinishMs) {
            return PhraseSweepState(1, run.rightPx, 1f, 0f, 0f)
        }

        val runWidth = (run.rightPx - run.leftPx).coerceAtLeast(1f)
        // 按字号 em 基准确定羽化宽，同时对极窄单字略微收敛防过虚
        val baseFadeW = (fontSizePx * spec.fadeWidthEm).coerceAtLeast(4f)
        val fadeW = baseFadeW.coerceAtMost(maxOf(fontSizePx * 0.92f, runWidth * 1.45f))

        // 计算瞬时唱诵锋面 cursorX 以及当前活跃词的长音权重
        var cursorX = run.leftPx
        var activeLongWeight = 0f
        var activeWordWave = 0f
        if (posMs >= run.endTimeMs) {
            cursorX = run.rightPx
        } else {
            for (k in run.startWordIndex..run.endWordIndexInclusive) {
                val w = words[k]
                val wStart = w.startTimeMs.coerceAtLeast(0L)
                val wDur = w.durationMs.coerceAtLeast(0L)
                val wEnd = wStart + wDur
                val wLeft = wordLeftsPx[k]
                val effectiveW = (if (k == run.endWordIndexInclusive) wordGlyphWidthsPx[k] else wordWidthsPx[k])
                    .takeIf { it > 0.5f } ?: wordWidthsPx[k].coerceAtLeast(0.5f)
                when {
                    posMs < wStart -> break
                    wDur <= 0L || posMs >= wEnd -> {
                        cursorX = maxOf(cursorX, wLeft + effectiveW)
                    }
                    else -> {
                        val p = ((posMs - wStart).toFloat() / wDur.toFloat()).coerceIn(0f, 1f)
                        val glyphW = wordGlyphWidthsPx[k].takeIf { it > 0.5f } ?: effectiveW
                        // 剥离词尾空白：前 92% 扫完字形，末 8% 柔滑跨过词尾空格
                        val localX = if (glyphW < effectiveW - 0.5f) {
                            if (p <= 0.92f) glyphW * (p / 0.92f)
                            else glyphW + (effectiveW - glyphW) * ((p - 0.92f) / 0.08f)
                        } else {
                            effectiveW * p
                        }
                        cursorX = maxOf(cursorX, wLeft + localX)
                        activeLongWeight = smoothstep(spec.longNoteStartMs, spec.longNoteFullMs, wDur.toFloat())
                        activeWordWave = sin(p * PI.toFloat()).coerceIn(0f, 1f)
                        break
                    }
                }
            }
        }

        // 入口/出口连续锚点插值：
        // - 起唱瞬间 gradStart = leftPx - fadeW (u(leftPx) == 1.0 → 100% 未唱色)
        // - 段中稳定 gradStart = cursorX - fadeW * anchor (唱诵点精确落在流光高光峰 u = 0.52)
        // - 段尾推出 gradStart → rightPx (u(rightPx) == 0.0 → 100% 已唱主色)
        val firstDur = words[run.startWordIndex].durationMs.coerceAtLeast(40L).toFloat()
        val entryRampMs = (firstDur * 0.42f).coerceIn(45f, 120f)
        val entryT = smoothstep(0f, entryRampMs, (posMs - run.startTimeMs).toFloat())
        val exitT = if (posMs > run.endTimeMs && run.tailSweepMs > 0L) {
            smoothstep(0f, run.tailSweepMs.toFloat(), (posMs - run.endTimeMs).toFloat())
        } else {
            0f
        }
        val midOffset = fadeW * spec.frontAnchorStop
        val entryOffset = fadeW + (midOffset - fadeW) * entryT
        val effectiveOffset = entryOffset * (1f - exitT)
        val gradStartPx = cursorX - effectiveOffset

        val crestEnvelope = entryT * (1f - exitT)
        val crestMix = (spec.maxCrestSecondaryMix * crestEnvelope).coerceIn(0f, 1f)
        val whiteBoost = (spec.maxLongWhiteBoost * activeLongWeight * activeWordWave * (1f - exitT)).coerceIn(0f, 0.35f)

        return PhraseSweepState(
            phase = 0,
            gradStartPx = gradStartPx,
            gradWidthPx = fadeW,
            crestMix = crestMix,
            whiteBoost = whiteBoost
        )
    }

    /**
     * 无状态 C1 连续“快起-稳托-缓落”重叠上抬、微缩放与量化辉光包络：
     * - 端斜率为 0（彻底消除 `sin(πp)` 起跳/砸地感）；
     * - 词尾延续 `releaseTailAfterEndMs` 与后字起唱自然重叠成波浪；
     * - 极短音节自动抑抖，长音连续过渡（去 700ms 硬切）并叠加恒定时间频率呼吸。
     */
    fun evaluateWordKinetic(
        word: LyricWord,
        posMs: Long,
        fontSizePx: Float,
        density: Float,
        spec: LyricMotionSpec,
        reducedMotion: Boolean = false
    ): WordKineticState {
        if (reducedMotion || word.text.isBlank()) {
            return WordKineticState(0f, 1f, 0f, false, 0f)
        }
        val wStart = word.startTimeMs.coerceAtLeast(0L)
        val wDur = word.durationMs.coerceAtLeast(0L)
        val wEnd = wStart + wDur
        if (posMs <= wStart || wDur <= 0L) {
            return WordKineticState(0f, 1f, 0f, false, 0f)
        }
        val totalEnd = wEnd + spec.releaseTailAfterEndMs
        if (posMs >= totalEnd) {
            return WordKineticState(0f, 1f, 0f, false, 0f)
        }

        val durF = wDur.toFloat()
        // 短词上抬 attackMs 按词长自适应收敛（避免 120~180ms 快字因强锁 90ms 下限而在唱完时才抬起）
        val minAttackForWord = minOf(spec.attackMinMs, (durF * 0.38f).coerceAtLeast(18f))
        val attackMs = (durF * 0.36f).coerceIn(minAttackForWord, spec.attackMaxMs)
        val releaseMs = (durF * 0.52f).coerceIn(spec.releaseMinMs, spec.releaseMaxMs)
        val releaseStart = (totalEnd.toFloat() - releaseMs).coerceAtLeast(wStart.toFloat() + attackMs * 0.35f)

        val attack = smoothstep(wStart.toFloat(), wStart.toFloat() + attackMs, posMs.toFloat())
        val release = 1f - smoothstep(releaseStart, totalEnd.toFloat(), posMs.toFloat())
        val baseEnv = (attack * release).coerceIn(0f, 1f)
        if (baseEnv <= 0.001f) {
            return WordKineticState(0f, 1f, 0f, false, 0f)
        }

        val punctFactor = if (isStandalonePunctuationOrBlank(word.text)) 0.35f else 1f
        val shortDamp = smoothstep(spec.shortSyllableMinMs, spec.shortSyllableFullMs, durF)
        val longWeight = smoothstep(spec.longNoteStartMs, spec.longNoteFullMs, durF)
        val elapsedSec = ((posMs - wStart).coerceAtLeast(0L)) / 1000f
        val breath = if (longWeight > 0.01f) {
            sin(elapsedSec * 2f * PI.toFloat() * spec.longBreathFreqHz) * spec.longBreathAmp * longWeight * baseEnv
        } else {
            0f
        }

        val maxLiftPx = (fontSizePx * spec.maxLiftEm)
            .coerceIn(spec.minLiftDp * density, spec.maxLiftDp * density)
        val envWeighted = baseEnv * punctFactor * (0.28f + 0.72f * shortDamp)
        val liftOffsetYPx = -maxLiftPx * envWeighted
        val scale = 1f + (spec.baseScaleBoost + spec.longExtraScaleBoost * longWeight) * envWeighted + breath

        // 独立辉光包络（与物理上抬缓落解耦）：严格限定在逐字唱诵过程 (wStart, wEnd) 内绽放与收拢！
        // 起唱前 ~22%（长音封顶 110ms）丝滑点亮，扫光穿过字心时稳亮，尾段 ~38%（长音封顶 200ms）提前淡出，
        // 唱完瞬间 (posMs >= wEnd) 精确归 0，彻底杜绝「逐字结束后才附加一团光晕」的滞后拖尾。
        val glowAlpha = if (posMs in (wStart + 1L) until wEnd) {
            val gAttackMs = minOf(durF * 0.22f, 110f).coerceAtLeast(12f)
            val gReleaseMs = minOf(durF * 0.38f, 200f).coerceAtLeast(18f)
            val gReleaseStart = (wEnd.toFloat() - gReleaseMs).coerceAtLeast(wStart.toFloat() + gAttackMs * 0.6f)
            val gIn = smoothstep(wStart.toFloat(), wStart.toFloat() + gAttackMs, posMs.toFloat())
            val gOut = 1f - smoothstep(gReleaseStart, wEnd.toFloat(), posMs.toFloat())
            val glowEnv = (gIn * gOut).coerceIn(0f, 1f)
            val targetMaxAlpha = spec.shortGlowMaxAlpha + (spec.longGlowMaxAlpha - spec.shortGlowMaxAlpha) * longWeight
            (targetMaxAlpha * glowEnv * punctFactor * (0.42f + 0.58f * shortDamp)).coerceIn(0f, 0.80f)
        } else {
            0f
        }
        val useLongRadius = longWeight >= 0.45f

        return WordKineticState(
            liftOffsetYPx = liftOffsetYPx,
            scale = scale,
            glowAlpha = glowAlpha,
            useLongGlowRadius = useLongRadius,
            longWeight = longWeight
        )
    }

    /** 颜色线性混合（纯位运算，零分配，可在 JVM 单测直接调用） */
    fun lerpArgb(c0: Int, c1: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        val a0 = (c0 ushr 24) and 0xFF
        val r0 = (c0 ushr 16) and 0xFF
        val g0 = (c0 ushr 8) and 0xFF
        val b0 = c0 and 0xFF
        val a1 = (c1 ushr 24) and 0xFF
        val r1 = (c1 ushr 16) and 0xFF
        val g1 = (c1 ushr 8) and 0xFF
        val b1 = c1 and 0xFF
        val a = (a0 + (a1 - a0) * f).roundToInt().coerceIn(0, 255)
        val r = (r0 + (r1 - r0) * f).roundToInt().coerceIn(0, 255)
        val g = (g0 + (g1 - g0) * f).roundToInt().coerceIn(0, 255)
        val b = (b0 + (b1 - b0) * f).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    fun withAlphaArgb(color: Int, alphaFraction: Float): Int {
        val a = (alphaFraction.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        return (a shl 24) or (color and 0x00FFFFFF)
    }

    /**
     * 计算桌面悬浮歌词单字底层可读性暗影透明度（纯函数，支持 JVM 单元测试）：
     * - 非活跃词（glowAlpha == 0）：返回完整轻盈可读性暗影 `DESKTOP_SHADOW_MAX_ALPHA * rowAlpha`；
     * - 活跃发光词（glowAlpha > 0）：随 `glowAlpha` 按 C1 连续包络平滑让渡暗影，
     *   避免深黑底影在 `PixelFormat.TRANSLUCENT` 悬浮窗合成时抵消 Pass 1 单字彩色光晕；
     * - 单字唱完瞬间（glowAlpha 归零）平滑恢复正常暗影，绝无闪烁或拖尾。
     */
    /**
     * 计算桌面悬浮歌词 Pass 0A 圆润微描边透明度（纯函数，支持 JVM 单元测试）：
     * 即使活跃字绽放高光，描边最低也保持 `0.58f * rowAlpha`，保证白底微信/浏览器上字形轮廓始终清晰锐利。
     */
    fun computeDesktopStrokeAlpha(
        glowAlpha: Float,
        rowAlpha: Float = 1f,
        spec: LyricMotionSpec = LyricMotionSpec.DESKTOP_OVERLAY
    ): Float {
        val clampedRow = rowAlpha.coerceIn(0f, 1f)
        if (clampedRow <= 0.005f) return 0f
        val refPeak = spec.shortGlowMaxAlpha.coerceAtLeast(0.05f)
        val glowNorm = (glowAlpha / refPeak).coerceIn(0f, 1f)
        val base = DESKTOP_STROKE_MAX_ALPHA + (DESKTOP_STROKE_MIN_ALPHA_DURING_GLOW - DESKTOP_STROKE_MAX_ALPHA) * glowNorm
        return (base * clampedRow).coerceIn(0f, 0.92f)
    }

    fun computeDesktopStrokeWidthPx(fontSizePx: Float, density: Float): Float {
        val d = density.coerceAtLeast(0.5f)
        return (fontSizePx * DESKTOP_STROKE_WIDTH_RATIO)
            .coerceIn(DESKTOP_STROKE_MIN_DP * d, DESKTOP_STROKE_MAX_DP * d)
    }

    /**
     * 零堆分配 OKLab ARGB 插值（用于桌面歌词 480ms 切歌顺滑变色，彻底消除互补色过渡中的灰暗泥泞带）。
     */
    fun lerpOklabArgbZeroAlloc(c0: Int, c1: Int, t: Float, scratch6: FloatArray): Int {
        val f = t.coerceIn(0f, 1f)
        if (f <= 0f || c0 == c1) return c0
        if (f >= 1f) return c1
        val a0 = (c0 ushr 24) and 0xFF
        val a1 = (c1 ushr 24) and 0xFF
        val alpha = (a0 + (a1 - a0) * f).roundToInt().coerceIn(0, 255)
        com.concept.music.ui.theme.argbToOklab(c0, scratch6, 0)
        com.concept.music.ui.theme.argbToOklab(c1, scratch6, 3)
        return com.concept.music.ui.theme.lerpOklabToArgb(scratch6, 0, scratch6, 3, f, alpha)
    }

    fun computeDesktopReadabilityShadowAlpha(
        glowAlpha: Float,
        rowAlpha: Float = 1f,
        spec: LyricMotionSpec = LyricMotionSpec.DESKTOP_OVERLAY
    ): Float {
        val clampedRow = rowAlpha.coerceIn(0f, 1f)
        if (clampedRow <= 0.005f) return 0f
        val refPeak = spec.shortGlowMaxAlpha.coerceAtLeast(0.05f)
        val glowNorm = (glowAlpha / refPeak).coerceIn(0f, 1f)
        val yieldFactor = 1f - DESKTOP_SHADOW_GLOW_YIELD * glowNorm
        return (DESKTOP_SHADOW_MAX_ALPHA * yieldFactor * clampedRow).coerceIn(0f, 0.92f)
    }

    /**
     * 全端唯一规范的逐字流光短语段绘制管线（独立歌词页 / 横屏页 / 竖屏封面小歌词 / 系统桌面歌词 / 应用内悬浮歌词共用）：
     * - 严格画笔隔离：
     *   1) `glowPaint` 始终 `shader = null`，仅用于 Pass 0 桌面可读性暗影与 Pass 1 活跃单字主题光晕；
     *   2) `textPaint` 始终 `clearShadowLayer()`，仅用于 Pass 2 锐利本体（纯色或共享 `LinearGradient`）；
     *   彻底根除 Android HWUI `BlurDrawLooper::apply()` 不清空 `Paint.shader` 导致的“已唱多词连片彩色光晕 / 未唱词白晕 / 唱完爆光”缺陷；
     * - 单字光晕严格遵循 `evaluateWordKinetic` 的 `(wStart, wEnd)` 独立包络：同一时刻仅当前唱诵字/词发光，唱完前平滑收拢、唱完瞬间精确归零。
     */
    internal fun drawKaraokePhraseRun(
        canvas: android.graphics.Canvas,
        run: LyricPhraseRun,
        words: List<LyricWord>,
        wordLeftsPx: FloatArray,
        wordWidthsPx: FloatArray,
        wordGlyphWidthsPx: FloatArray,
        posMs: Long,
        baselineY: Float,
        fontSizePx: Float,
        density: Float,
        startColor: Int,
        endColor: Int,
        unplayedColor: Int,
        glowTintColor: Int,
        spec: LyricMotionSpec,
        gradientPool: KaraokeGradientPool,
        textPaint: Paint,
        glowPaint: Paint,
        reducedMotion: Boolean = false,
        rowAlpha: Float = 1f,
        readabilityShadowColor: Int = 0,
        strokePaint: Paint? = null,
        cullOffsetX: Float = 0f,
        cullViewportWidth: Float = Float.POSITIVE_INFINITY
    ) {
        val sweep = evaluatePhraseSweep(
            run = run,
            words = words,
            wordLeftsPx = wordLeftsPx,
            wordWidthsPx = wordWidthsPx,
            wordGlyphWidthsPx = wordGlyphWidthsPx,
            posMs = posMs,
            fontSizePx = fontSizePx,
            spec = spec
        )
        val sharedShader = if (sweep.phase == 0) {
            gradientPool.obtainConfiguredShader(
                startColor = startColor,
                endColor = endColor,
                unplayedColor = unplayedColor,
                gradStartPx = sweep.gradStartPx,
                gradWidthPx = sweep.gradWidthPx,
                crestMix = sweep.crestMix,
                whiteBoost = sweep.whiteBoost
            )
        } else null

        val hwAccel = canvas.isHardwareAccelerated
        val shortGlowR = spec.shortGlowRadiusDp * density
        val longGlowR = spec.longGlowRadiusDp * density
        val hasReadabilityShadow = (readabilityShadowColor and 0xFF000000.toInt()) != 0
        val shadowR = DESKTOP_SHADOW_RADIUS_DP * density
        val shadowDy = DESKTOP_SHADOW_DY_DP * density
        val strokeWidthPx = computeDesktopStrokeWidthPx(fontSizePx, density)
        val clampedRowAlpha = rowAlpha.coerceIn(0f, 1f)
        val enableCull = cullViewportWidth.isFinite()

        // 铁律：本体画笔绝不挂载阴影层，防止与 LinearGradient 着色器共存触发 HWUI BlurDrawLooper 染色光晕
        textPaint.clearShadowLayer()
        glowPaint.shader = null
        strokePaint?.let { sp ->
            sp.shader = null
            sp.clearShadowLayer()
            sp.style = Paint.Style.STROKE
            sp.strokeCap = Paint.Cap.ROUND
            sp.strokeJoin = Paint.Join.ROUND
            sp.strokeWidth = strokeWidthPx
            sp.textSize = fontSizePx
            sp.typeface = textPaint.typeface
            sp.isFakeBoldText = textPaint.isFakeBoldText
        }

        for (k in run.startWordIndex..run.endWordIndexInclusive) {
            val word = words[k]
            if (word.text.isEmpty()) continue
            val wx = wordLeftsPx[k]
            val ww = wordWidthsPx[k]
            if (enableCull && (cullOffsetX + wx + ww < -32f || cullOffsetX + wx > cullViewportWidth + 32f)) {
                continue
            }
            val gw = wordGlyphWidthsPx[k].takeIf { it > 0.5f } ?: ww
            val kinetic = evaluateWordKinetic(
                word = word,
                posMs = posMs,
                fontSizePx = fontSizePx,
                density = density,
                spec = spec,
                reducedMotion = reducedMotion
            )
            val needsTransform = abs(kinetic.liftOffsetYPx) > 0.05f || abs(kinetic.scale - 1f) > 0.0008f
            if (needsTransform) {
                canvas.save()
                val pivotX = wx + gw * 0.5f
                val pivotY = baselineY - fontSizePx * 0.34f
                canvas.translate(0f, kinetic.liftOffsetYPx)
                canvas.scale(kinetic.scale, kinetic.scale, pivotX, pivotY)
            }

            val isVisibleGlyph = !word.text.isBlank()
            val effGlowAlpha = (kinetic.glowAlpha * clampedRowAlpha).coerceIn(0f, 1f)

            // Pass 0A（仅桌面悬浮歌词启用）：独立圆润亚像素微描边，保障纯白/复杂亮色背景上唱诵字轮廓永不隐身
            if (hasReadabilityShadow && strokePaint != null && isVisibleGlyph) {
                val strokeAlpha = computeDesktopStrokeAlpha(
                    glowAlpha = kinetic.glowAlpha,
                    rowAlpha = clampedRowAlpha,
                    spec = spec
                )
                if (strokeAlpha > 0.01f) {
                    strokePaint.color = withAlphaArgb(readabilityShadowColor, strokeAlpha)
                    canvas.drawText(word.text, wx, baselineY, strokePaint)
                }
            }

            // Pass 0B（仅桌面悬浮歌词启用）：独立无着色器画笔绘制柔和立体外影，活跃发光时适度让渡并保底 28%
            if (hasReadabilityShadow && isVisibleGlyph) {
                val shadowAlpha = computeDesktopReadabilityShadowAlpha(
                    glowAlpha = kinetic.glowAlpha,
                    rowAlpha = clampedRowAlpha,
                    spec = spec
                )
                if (shadowAlpha > 0.01f) {
                    glowPaint.shader = null
                    // 阴影色 alpha 严格 < 255，确保 HWUI 独立采用 shadowColor 透明度；底字 alpha 保底 4 防 Skia early-out
                    glowPaint.color = (0x04 shl 24) or (readabilityShadowColor and 0x00FFFFFF)
                    glowPaint.setShadowLayer(
                        shadowR,
                        0f,
                        shadowDy,
                        withAlphaArgb(readabilityShadowColor, shadowAlpha)
                    )
                    canvas.drawText(word.text, wx, baselineY, glowPaint)
                }
            }

            // Pass 1：全端一致的量化 2 档半径活跃单字主题色柔光（仅当前正在唱诵的字/词触发，唱完自然归零）
            if (hwAccel && !reducedMotion && effGlowAlpha > 0.015f && isVisibleGlyph) {
                val r = if (kinetic.useLongGlowRadius) longGlowR else shortGlowR
                val gColor = withAlphaArgb(glowTintColor, effGlowAlpha)
                glowPaint.shader = null
                glowPaint.color = withAlphaArgb(
                    glowTintColor,
                    (effGlowAlpha * GLOW_FILL_ALPHA_FACTOR).coerceAtLeast(0.02f)
                )
                glowPaint.setShadowLayer(r, 0f, 0f, gColor)
                canvas.drawText(word.text, wx, baselineY, glowPaint)
            }

            // Pass 2：行级共享外推 LinearGradient 锐利本体（严格 clearShadowLayer）
            when (sweep.phase) {
                -1 -> {
                    textPaint.shader = null
                    textPaint.color = unplayedColor
                }
                1 -> {
                    textPaint.shader = null
                    textPaint.color = startColor
                }
                else -> {
                    textPaint.shader = sharedShader
                    textPaint.color = AndroidColor.WHITE
                }
            }
            canvas.drawText(word.text, wx, baselineY, textPaint)

            if (needsTransform) {
                canvas.restore()
            }
        }
        textPaint.shader = null
        glowPaint.clearShadowLayer()
    }

    /** 仅用于连续性单测校验的 CPU 采样器，与 5-stop `LinearGradient` 数学一致 */
    fun sampleSweepColorAtX(
        xPx: Float,
        sweep: PhraseSweepState,
        startColor: Int,
        endColor: Int,
        unplayedColor: Int
    ): Int {
        if (sweep.phase < 0) return unplayedColor
        if (sweep.phase > 0) return startColor
        val u = ((xPx - sweep.gradStartPx) / sweep.gradWidthPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
        val crestBase = lerpArgb(startColor, endColor, sweep.crestMix)
        val crestPeak = lerpArgb(crestBase, 0xFFFFFFFF.toInt(), sweep.whiteBoost)
        val c0 = startColor
        val c1 = lerpArgb(startColor, crestPeak, 0.56f)
        val c2 = crestPeak
        val c3 = lerpArgb(unplayedColor, crestPeak, 0.30f * sweep.crestMix.coerceAtLeast(0.15f))
        val c4 = unplayedColor
        val s = SHADER_STOPS
        return when {
            u <= s[1] -> lerpArgb(c0, c1, (u - s[0]) / (s[1] - s[0]))
            u <= s[2] -> lerpArgb(c1, c2, (u - s[1]) / (s[2] - s[1]))
            u <= s[3] -> lerpArgb(c2, c3, (u - s[2]) / (s[3] - s[2]))
            else -> lerpArgb(c3, c4, (u - s[3]) / (s[4] - s[3]))
        }
    }
}

/**
 * 17 × 5 档单位空间 `[0, 1]` `LinearGradient` 零分配着色器池 + `Matrix` 复用：
 * - 120Hz 逐字扫光期间 0 次堆分配、0 次 JNI Shader 重建；
 * - 仅在主题色变化时清空重建。
 */
class KaraokeGradientPool {
    companion object {
        private const val CREST_BUCKETS = 17
        private const val WHITE_BUCKETS = 5
    }

    private var cachedStart = 0
    private var cachedEnd = 0
    private var cachedUnplayed = 0
    private var shaders: Array<LinearGradient?>? = null
    private val matrix = Matrix()

    fun obtainConfiguredShader(
        startColor: Int,
        endColor: Int,
        unplayedColor: Int,
        gradStartPx: Float,
        gradWidthPx: Float,
        crestMix: Float,
        whiteBoost: Float
    ): LinearGradient {
        if (shaders == null || cachedStart != startColor || cachedEnd != endColor || cachedUnplayed != unplayedColor) {
            cachedStart = startColor
            cachedEnd = endColor
            cachedUnplayed = unplayedColor
            shaders = arrayOfNulls(CREST_BUCKETS * WHITE_BUCKETS)
        }
        val ci = (crestMix.coerceIn(0f, 1f) * (CREST_BUCKETS - 1)).roundToInt()
        val wi = ((whiteBoost.coerceIn(0f, 0.35f) / 0.35f) * (WHITE_BUCKETS - 1)).roundToInt()
        val slot = ci * WHITE_BUCKETS + wi
        val pool = shaders!!
        val shader = pool[slot] ?: run {
            val cMix = ci.toFloat() / (CREST_BUCKETS - 1)
            val wBoost = (wi.toFloat() / (WHITE_BUCKETS - 1)) * 0.35f
            val crestBase = LyricMotionEngine.lerpArgb(startColor, endColor, cMix)
            val crestPeak = LyricMotionEngine.lerpArgb(crestBase, AndroidColor.WHITE, wBoost)
            val c1 = LyricMotionEngine.lerpArgb(startColor, crestPeak, 0.56f)
            val c3 = LyricMotionEngine.lerpArgb(unplayedColor, crestPeak, 0.30f * cMix.coerceAtLeast(0.15f))
            LinearGradient(
                0f, 0f, 1f, 0f,
                intArrayOf(startColor, c1, crestPeak, c3, unplayedColor),
                LyricMotionEngine.SHADER_STOPS,
                Shader.TileMode.CLAMP
            ).also { pool[slot] = it }
        }
        matrix.setScale(gradWidthPx.coerceAtLeast(1f), 1f)
        matrix.postTranslate(gradStartPx, 0f)
        shader.setLocalMatrix(matrix)
        return shader
    }
}

private data class MeasuredVisualLine(
    val startWordIndex: Int,
    val endWordIndexInclusive: Int,
    val totalWidthPx: Float,
    val baselineOffsetYPx: Float,
    val lineTopYPx: Float,
    val runs: List<LyricPhraseRun>
)

private data class MeasuredKaraokeBlock(
    val words: List<LyricWord>,
    val wordLeftsPx: FloatArray,
    val wordWidthsPx: FloatArray,
    val wordGlyphWidthsPx: FloatArray,
    val wordLineIndex: IntArray,
    val visualLines: List<MeasuredVisualLine>,
    val contentHeightPx: Float,
    val fontSizePx: Float,
    val lineHeightPx: Float
)

/**
 * 统一 Compose 逐字流光歌词画布（独立歌词页 / 横屏页 / 竖屏封面小歌词共享）：
 * - 单一 Canvas `drawIntoCanvas { nativeCanvas }` + `KaraokeGradientPool`，与系统桌面歌词完全同源；
 * - 英文音节团簇原子换行 + 中文避头尾标点；
 * - 上下左右外扩 `glowBleedDp` 安全发光边距，辉光绝不被裁切；
 * - 句首未开唱前 / 句尾释放完成后自动退出 120Hz 循环休眠，消除空转耗电。
 */
@Composable
internal fun UnifiedKaraokeLineCanvas(
    words: List<LyricWord>,
    initialPositionMs: Long,
    isPlaying: Boolean,
    isRenderActive: Boolean,
    lyricPositionProvider: () -> Long,
    fontSizeSp: Float,
    lineHeightSp: Float,
    horizontalArrangement: Arrangement.Horizontal,
    activePrimaryColor: Color,
    activeSecondaryColor: Color,
    dimColor: Color,
    spec: LyricMotionSpec = LyricMotionSpec.DEDICATED_PAGE,
    typeface: Typeface = Typeface.DEFAULT_BOLD,
    isSuperLongLyric: Boolean = false,
    onWordTopY: ((Int, Float) -> Unit)? = null,
    onActiveWordIndexChanged: ((Int) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    if (words.isEmpty()) return
    val isScreenVisible = rememberIsScreenActiveAndVisible()
    val reducedMotion = LocalReducedMotionEnabled.current
    val density = LocalDensity.current

    val sampledPosMsState = remember(words) { mutableLongStateOf(lyricPositionProvider()) }
    LaunchedEffect(initialPositionMs, words) {
        sampledPosMsState.longValue = lyricPositionProvider()
    }
    LaunchedEffect(isPlaying, isScreenVisible, isRenderActive, lyricPositionProvider, words, spec) {
        sampledPosMsState.longValue = lyricPositionProvider()
        if (isPlaying && isScreenVisible && isRenderActive) {
            val firstStart = words.minOf { it.startTimeMs.coerceAtLeast(0L) }
            val lastEnd = words.maxOf { it.startTimeMs.coerceAtLeast(0L) + it.durationMs.coerceAtLeast(0L) }
            val tailWindow = spec.activeTailWindowMs
            while (isActive) {
                val cur = lyricPositionProvider()
                sampledPosMsState.longValue = cur
                when {
                    cur < firstStart - 32L -> {
                        val waitMs = (firstStart - cur - 20L).coerceIn(16L, 600L)
                        kotlinx.coroutines.delay(waitMs)
                    }
                    cur > lastEnd + tailWindow -> {
                        // 当前行尾翼流光与上抬回落已全部完成，退出 120Hz 空转改低频回拖校验
                        kotlinx.coroutines.delay(180L)
                    }
                    else -> {
                        withFrameMillis {
                            sampledPosMsState.longValue = lyricPositionProvider()
                        }
                    }
                }
            }
        }
    }

    val textPaint = remember(typeface) {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            this.typeface = typeface
            isFakeBoldText = true
            textAlign = Paint.Align.LEFT
        }
    }
    val glowPaint = remember(typeface) {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
            this.typeface = typeface
            isFakeBoldText = true
            textAlign = Paint.Align.LEFT
        }
    }
    val gradientPool = remember { KaraokeGradientPool() }
    val glowBleedDp = 12.dp
    val alignMode = when (horizontalArrangement) {
        Arrangement.Center -> 1
        Arrangement.End -> 2
        else -> 0
    }

    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val maxWidthPx = if (constraints.hasBoundedWidth) constraints.maxWidth.toFloat().coerceAtLeast(40f) else 800f
        val fontSizePx = with(density) { fontSizeSp * fontScale * density.density }
        val lineHeightPx = with(density) { (lineHeightSp * fontScale * density.density).coerceAtLeast(fontSizePx * 1.18f) }
        val glowBleedPx = with(density) { glowBleedDp.toPx() }
        val densityVal = density.density

        val block = remember(words, maxWidthPx, fontSizePx, lineHeightPx, alignMode, spec, typeface) {
            textPaint.textSize = fontSizePx
            val fm = textPaint.fontMetrics
            val textH = (fm.descent - fm.ascent).coerceAtLeast(fontSizePx)
            val baselineInRow = (lineHeightPx - textH) * 0.5f - fm.ascent

            val widths = FloatArray(words.size)
            val glyphWidths = FloatArray(words.size)
            for (i in words.indices) {
                val t = words[i].text
                val fullW = textPaint.measureText(t)
                widths[i] = fullW
                val trimmedEnd = t.trimEnd()
                glyphWidths[i] = if (trimmedEnd.length == t.length) fullW
                else if (trimmedEnd.isEmpty()) 0f
                else textPaint.measureText(trimmedEnd)
            }

            val clusters = LyricMotionEngine.groupWordsIntoAtomicClusters(words)
            val rawRows = ArrayList<Pair<Int, Int>>(3)
            var rowStart = 0
            var rowWidth = 0f
            for (cluster in clusters) {
                var cW = 0f
                for (k in cluster.startWordIndex..cluster.endWordIndexInclusive) {
                    cW += widths[k]
                }
                if (rowWidth > 0f && rowWidth + cW > maxWidthPx + 0.5f) {
                    rawRows.add(rowStart to (cluster.startWordIndex - 1))
                    rowStart = cluster.startWordIndex
                    rowWidth = cW
                } else {
                    rowWidth += cW
                }
            }
            rawRows.add(rowStart to words.lastIndex)

            val lefts = FloatArray(words.size)
            val wordLines = IntArray(words.size)
            val vLines = ArrayList<MeasuredVisualLine>(rawRows.size)
            for ((lineIdx, pair) in rawRows.withIndex()) {
                val (sIdx, eIdx) = pair
                var totalW = 0f
                for (k in sIdx..eIdx) {
                    totalW += if (k == eIdx) {
                        glyphWidths[k].takeIf { it > 0.5f } ?: widths[k]
                    } else {
                        widths[k]
                    }
                }
                val startX = when (alignMode) {
                    1 -> ((maxWidthPx - totalW) * 0.5f).coerceAtLeast(0f)
                    2 -> (maxWidthPx - totalW).coerceAtLeast(0f)
                    else -> 0f
                }
                var cx = startX
                for (k in sIdx..eIdx) {
                    lefts[k] = cx
                    wordLines[k] = lineIdx
                    cx += widths[k]
                }
                val runs = LyricMotionEngine.computePhraseRuns(
                    words = words,
                    wordLeftsPx = lefts,
                    wordWidthsPx = widths,
                    wordGlyphWidthsPx = glyphWidths,
                    spec = spec,
                    startIndex = sIdx,
                    endIndexInclusive = eIdx
                )
                val lineTopY = lineIdx * lineHeightPx
                vLines.add(
                    MeasuredVisualLine(
                        startWordIndex = sIdx,
                        endWordIndexInclusive = eIdx,
                        totalWidthPx = totalW,
                        baselineOffsetYPx = lineTopY + baselineInRow,
                        lineTopYPx = lineTopY,
                        runs = runs
                    )
                )
            }
            MeasuredKaraokeBlock(
                words = words,
                wordLeftsPx = lefts,
                wordWidthsPx = widths,
                wordGlyphWidthsPx = glyphWidths,
                wordLineIndex = wordLines,
                visualLines = vLines,
                contentHeightPx = (rawRows.size * lineHeightPx).coerceAtLeast(lineHeightPx),
                fontSizePx = fontSizePx,
                lineHeightPx = lineHeightPx
            )
        }

        if (isSuperLongLyric && onWordTopY != null) {
            SideEffect {
                for (i in block.words.indices) {
                    val lineIdx = block.wordLineIndex[i]
                    onWordTopY(i, block.visualLines[lineIdx].lineTopYPx)
                }
            }
        }
        val lastReportedActiveIdx = remember(words) { intArrayOf(-1) }

        val contentHeightDp = with(density) { block.contentHeightPx.toDp() }
        val startArgb = activePrimaryColor.toArgb()
        val endArgb = activeSecondaryColor.toArgb()
        val dimArgb = dimColor.toArgb()
        val glowTintArgb = remember(startArgb, endArgb) {
            LyricMotionEngine.lerpArgb(startArgb, endArgb, LyricMotionEngine.GLOW_TINT_MIX)
        }

        // 视觉高度保持精确 contentHeightDp，上下仅在绘制期负偏移外扩 glowBleedDp 承载外发光与上抬，不破坏列表间距
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(contentHeightDp)
                .offset(y = 0.dp)
        ) {
            val posMs = sampledPosMsState.longValue
            if (isSuperLongLyric && onActiveWordIndexChanged != null) {
                var activeIdx = 0
                for (i in block.words.indices) {
                    if (posMs >= block.words[i].startTimeMs) activeIdx = i else break
                }
                if (activeIdx != lastReportedActiveIdx[0]) {
                    lastReportedActiveIdx[0] = activeIdx
                    onActiveWordIndexChanged(activeIdx)
                }
            }
            textPaint.textSize = block.fontSizePx
            glowPaint.textSize = block.fontSizePx
            drawIntoCanvas { composeCanvas ->
                val nc = composeCanvas.nativeCanvas
                // 不对 nc 做紧贴 clipRect，允许外发光柔和溢出至 glowBleedPx 邻域
                @Suppress("UNUSED_VARIABLE")
                val bleedRef = glowBleedPx

                for (vLine in block.visualLines) {
                    val baselineY = vLine.baselineOffsetYPx
                    for (run in vLine.runs) {
                        LyricMotionEngine.drawKaraokePhraseRun(
                            canvas = nc,
                            run = run,
                            words = block.words,
                            wordLeftsPx = block.wordLeftsPx,
                            wordWidthsPx = block.wordWidthsPx,
                            wordGlyphWidthsPx = block.wordGlyphWidthsPx,
                            posMs = posMs,
                            baselineY = baselineY,
                            fontSizePx = block.fontSizePx,
                            density = densityVal,
                            startColor = startArgb,
                            endColor = endArgb,
                            unplayedColor = dimArgb,
                            glowTintColor = glowTintArgb,
                            spec = spec,
                            gradientPool = gradientPool,
                            textPaint = textPaint,
                            glowPaint = glowPaint,
                            reducedMotion = reducedMotion,
                            rowAlpha = 1f,
                            readabilityShadowColor = 0
                        )
                    }
                }
            }
        }
    }
}
