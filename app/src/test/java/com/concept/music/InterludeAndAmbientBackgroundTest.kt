package com.concept.music

import androidx.compose.ui.graphics.Color
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.LyricInterludeKind
import com.concept.music.data.model.LyricLine
import com.concept.music.data.model.LyricTimelineItem
import com.concept.music.data.model.LyricWord
import com.concept.music.ui.components.AmbientBackgroundSimulation
import com.concept.music.ui.components.evaluateInterludeDotState
import com.concept.music.ui.components.resolveAmbientBackgroundTargetFps
import com.concept.music.ui.components.sampleInterludeDotColorAt
import com.concept.music.ui.viewmodel.PlayerBackgroundStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot

class InterludeAndAmbientBackgroundTest {

    @Test
    fun `持久化歌词时间轴自动识别前奏句间间奏与尾奏且无缝衔接不污染原始歌词`() {
        val line0 = LyricLine(
            startTimeMs = 8_000L,
            durationMs = 3_000L,
            text = "風任せ",
            words = listOf(LyricWord(8_000L, 1_500L, "風"), LyricWord(9_500L, 1_500L, "任せ")),
            translation = "任风吹拂"
        )
        // 短停顿 1.2s (< 3s)，不应插入间奏
        val line1 = LyricLine(
            startTimeMs = 12_200L,
            durationMs = 2_800L,
            text = "時任せ",
            words = listOf(LyricWord(12_200L, 2_800L, "時任せ")),
            translation = "任时光流逝"
        )
        // 长器乐间奏 6.5s (15_000ms -> 21_500ms >= 3s)，应自动插入句间间奏
        val line2 = LyricLine(
            startTimeMs = 21_500L,
            durationMs = 4_000L,
            text = "最大級の包囲網",
            words = listOf(LyricWord(21_500L, 4_000L, "最大級の包囲網"))
        )

        val lyricData = LyricData(lines = listOf(line0, line1, line2), isKrc = true)
        // 总时长 38s，最后一句 25.5s 结束，剩 12.5s >= 5s 尾奏
        val timeline = lyricData.buildTimeline(songDurationMs = 38_000L)

        // 原始 lines 必须 100% 纯净，不被间奏项污染
        assertEquals(3, lyricData.lines.size)

        // 时间轴应为：PRELUDE(0..8s) -> Vocal0(8..12.2s) -> Vocal1(12.2..15s) -> BREAK(15..21.5s) -> Vocal2(21.5..25.5s) -> OUTRO(25.5..38s)
        assertEquals(6, timeline.items.size)
        val prelude = timeline.items[0] as LyricTimelineItem.Interlude
        assertEquals(LyricInterludeKind.PRELUDE, prelude.kind)
        assertEquals(0L, prelude.startTimeMs)
        assertEquals(8_000L, prelude.endTimeMs)
        assertEquals(0, prelude.nextVocalLineIndex)

        assertTrue(timeline.items[1] is LyricTimelineItem.Vocal)
        assertTrue(timeline.items[2] is LyricTimelineItem.Vocal)

        val midBreak = timeline.items[3] as LyricTimelineItem.Interlude
        assertEquals(LyricInterludeKind.BREAK, midBreak.kind)
        assertEquals(15_000L, midBreak.startTimeMs)
        assertEquals(21_500L, midBreak.endTimeMs)
        assertEquals(2, midBreak.nextVocalLineIndex)

        assertTrue(timeline.items[4] is LyricTimelineItem.Vocal)

        val outro = timeline.items[5] as LyricTimelineItem.Interlude
        assertEquals(LyricInterludeKind.OUTRO, outro.kind)
        assertEquals(25_500L, outro.startTimeMs)
        assertEquals(38_000L, outro.endTimeMs)
        assertNull(outro.nextVocalLineIndex)

        // 严丝合缝连续性校验：相邻节点首尾严格对齐
        for (i in 0 until timeline.items.lastIndex) {
            assertEquals(timeline.items[i].endTimeMs, timeline.items[i + 1].startTimeMs)
        }

        // 二分定位与进度完整走到 1.0f（不在结束前 150ms 提前截断）
        assertEquals(0, timeline.getItemIndexAt(4_000L))
        assertEquals(1, timeline.getItemIndexAt(9_000L))
        assertEquals(3, timeline.getItemIndexAt(18_250L))
        assertEquals(0.5f, timeline.getInterludeProgressAt(3, 18_250L), 0.005f)
        assertTrue(
            "间奏最后 50ms 仍应平滑推进而非提前消失",
            timeline.getInterludeProgressAt(3, 21_450L) > 0.99f
        )
        assertEquals(5, timeline.getItemIndexAt(30_000L))
        assertEquals(21_500L, timeline.nextBoundaryMsAfter(18_250L))
    }

    @Test
    fun `普通LRC歌词长空白跨度智能推断句间间奏与尾奏`() {
        val lrcLines = listOf(
            LyricLine(startTimeMs = 1_500L, durationMs = 3_500L, text = "前奏不足3秒"),
            LyricLine(startTimeMs = 5_000L, durationMs = 18_000L, text = "这一句之后有很长的笛声间奏"),
            LyricLine(startTimeMs = 23_000L, durationMs = 5_000L, text = "最后一句唱词")
        )
        val lrcData = LyricData(lines = lrcLines, isKrc = false)
        val timeline = lrcData.buildTimeline(songDurationMs = 42_000L)

        // 前奏仅 1.5s 不应生成 PRELUDE；5s -> 23s (18s 跨度) 应智能推断出 BREAK；末尾应有 OUTRO
        assertFalse(timeline.items.first() is LyricTimelineItem.Interlude)
        val breaks = timeline.items.filterIsInstance<LyricTimelineItem.Interlude>().filter { it.kind == LyricInterludeKind.BREAK }
        val outros = timeline.items.filterIsInstance<LyricTimelineItem.Interlude>().filter { it.kind == LyricInterludeKind.OUTRO }
        assertEquals("LRC 18s 空白跨度应自动生成 1 段句间间奏", 1, breaks.size)
        assertEquals("LRC 末尾长余韵应自动生成尾奏", 1, outros.size)
    }

    @Test
    fun `三点逐点流光全程C1连续且末尾100百分比过渡零跳变`() {
        val primary = Color(0xFF3898FF)
        val secondary = Color(0xFF00E5FF)
        val dim = Color.White.copy(alpha = 0.40f)
        val sampleXs = floatArrayOf(0.02f, 0.25f, 0.50f, 0.75f, 0.98f)

        for (dotIdx in 0 until 3) {
            // 1. 端点严格收敛校验
            val startState = evaluateInterludeDotState(overallProgress = dotIdx / 3f, dotIndex = dotIdx, breathPhaseRad = 0.0, breathAmplitude = 0f)
            val endState = evaluateInterludeDotState(overallProgress = (dotIdx + 1) / 3f, dotIndex = dotIdx, breathPhaseRad = 0.0, breathAmplitude = 0f)
            for (sx in sampleXs) {
                val cStart = sampleInterludeDotColorAt(startState, sx, primary, secondary, dim)
                assertEquals(dim.red, cStart.red, 0.002f)
                assertEquals(dim.green, cStart.green, 0.002f)
                assertEquals(dim.blue, cStart.blue, 0.002f)
                assertEquals(dim.alpha, cStart.alpha, 0.002f)

                val cEnd = sampleInterludeDotColorAt(endState, sx, primary, secondary, dim)
                assertEquals(primary.red, cEnd.red, 0.002f)
                assertEquals(primary.green, cEnd.green, 0.002f)
                assertEquals(primary.blue, cEnd.blue, 0.002f)
                assertEquals(primary.alpha, cEnd.alpha, 0.002f)
            }

            // 2. 1000 步密集扫描：验证任意相邻帧（尤其是 0.998 -> 0.999 -> 1.000）无任何颜色瞬切或灰边突灭
            var prevColors: Array<Color>? = null
            var maxDelta = 0f
            for (step in 0..1000) {
                val pOverall = (dotIdx + step / 1000f) / 3f
                val st = evaluateInterludeDotState(overallProgress = pOverall, dotIndex = dotIdx, breathPhaseRad = step * 0.01, breathAmplitude = 1f)
                val curColors = Array(sampleXs.size) { k -> sampleInterludeDotColorAt(st, sampleXs[k], primary, secondary, dim) }
                if (prevColors != null) {
                    for (k in curColors.indices) {
                        val d = maxOf(
                            abs(curColors[k].red - prevColors[k].red),
                            abs(curColors[k].green - prevColors[k].green),
                            abs(curColors[k].blue - prevColors[k].blue),
                            abs(curColors[k].alpha - prevColors[k].alpha)
                        )
                        if (d > maxDelta) maxDelta = d
                    }
                }
                prevColors = curColors
            }
            assertTrue("第 $dotIdx 颗圆点逐帧最大色彩跃变应极小连续 (实际=$maxDelta)", maxDelta < 0.02f)
        }
    }

    @Test
    fun `流体极光连续演化300秒跨越原周期边界零瞬移且永不重复`() {
        val sim = AmbientBackgroundSimulation(seed = 12345)
        val dt = 1f / 60f
        var maxStepDist = 0f
        var snapshotAt30s: List<Pair<Float, Float>>? = null
        var snapshotAt180s: List<Pair<Float, Float>>? = null

        val totalFrames = 300 * 60 // 300 秒（跨越原 11.5s 与 18s 跳变点十余次）
        for (frame in 1..totalFrames) {
            val prevCoords = sim.auroraOrbs.map { it.normX to it.normY }
            sim.step(dtSec = dt, isPlaying = true, style = PlayerBackgroundStyle.FLUID_AURORA)
            for (i in sim.auroraOrbs.indices) {
                val dist = hypot(
                    (sim.auroraOrbs[i].normX - prevCoords[i].first).toDouble(),
                    (sim.auroraOrbs[i].normY - prevCoords[i].second).toDouble()
                ).toFloat()
                if (dist > maxStepDist) maxStepDist = dist
            }
            if (frame == 30 * 60) snapshotAt30s = sim.auroraOrbs.map { it.normX to it.normY }
            if (frame == 180 * 60) snapshotAt180s = sim.auroraOrbs.map { it.normX to it.normY }
        }

        assertTrue("流体极光 300 秒内任意单帧最大位移应严格平滑无瞬跳 (实际=$maxStepDist)", maxStepDist < 0.005f)
        assertNotNull(snapshotAt30s)
        assertNotNull(snapshotAt180s)
        val snap30 = requireNotNull(snapshotAt30s)
        val snap180 = requireNotNull(snapshotAt180s)
        val diffBetween30And180 = snap30.indices.sumOf { i ->
            hypot(
                (snap30[i].first - snap180[i].first).toDouble(),
                (snap30[i].second - snap180[i].second).toDouble()
            )
        }
        assertTrue("无理频准周期演化在 30s 与 180s 不应重合为同一构图", diffBetween30And180 > 0.12)
    }

    @Test
    fun `星尘背景连续物理演化300秒无整体重置且暂停后完全停帧0FPS`() {
        val sim = AmbientBackgroundSimulation(seed = 67890)
        val dt = 1f / 60f
        var maxNebulaStep = 0f
        var maxSimultaneousRespawns = 0
        var totalRespawns = 0

        val totalFrames = 300 * 60
        for (frame in 1..totalFrames) {
            val prevNebula = sim.nebulaClouds.map { it.normX to it.normY }
            val prevAges = FloatArray(sim.stars.size) { sim.stars[it].ageSec }

            sim.step(dtSec = dt, isPlaying = true, style = PlayerBackgroundStyle.STARLIGHT_NEBULA)

            for (i in sim.nebulaClouds.indices) {
                val d = hypot(
                    (sim.nebulaClouds[i].normX - prevNebula[i].first).toDouble(),
                    (sim.nebulaClouds[i].normY - prevNebula[i].second).toDouble()
                ).toFloat()
                if (d > maxNebulaStep) maxNebulaStep = d
            }

            var frameRespawns = 0
            for (i in sim.stars.indices) {
                if (sim.stars[i].ageSec < prevAges[i]) {
                    frameRespawns++
                    totalRespawns++
                    // 刚重生的粒子必须从 alpha ≈ 0 柔和淡入，绝无生硬凭空闪现
                    assertTrue(
                        "重生首帧星尘不透明度应接近 0 柔顺淡入",
                        sim.computeStarAlpha(sim.stars[i]) < 0.08f
                    )
                }
            }
            if (frameRespawns > maxSimultaneousRespawns) maxSimultaneousRespawns = frameRespawns
        }

        assertTrue("深空星云 300 秒内任意单帧位移必须严格连续无瞬移 (实际=$maxNebulaStep)", maxNebulaStep < 0.004f)
        assertTrue("300 秒连续演化应发生数百次自然星尘独立更替 (实际=$totalRespawns)", totalRespawns > 200)
        assertTrue("绝不应发生全屏粒子同步重置 (单帧最大重生数=$maxSimultaneousRespawns)", maxSimultaneousRespawns <= 4)

        // 暂停阻尼停稳验证：应在 ~2.5 秒内自然减速至 0 并返回 keepRunning = false（彻底退出帧循环 0 FPS）
        var stillRunning = true
        for (frame in 1..(4 * 60)) {
            stillRunning = sim.step(dtSec = dt, isPlaying = false, style = PlayerBackgroundStyle.STARLIGHT_NEBULA)
            if (!stillRunning) break
        }
        assertFalse("暂停停稳后仿真引擎应返回 false 以彻底停止帧循环实现 0 FPS", stillRunning)
        assertEquals(0f, sim.playMomentum, 0.0001f)
    }

    @Test
    fun `动态背景帧率策略与全链路离页功耗门控架构契约检验`() {
        // 1. 帧率策略校验：常态 0（不限帧，原生 120Hz 满帧），省电模式 24 FPS，显式 maxFps（车机 60/30 FPS）优先
        assertEquals(0, resolveAmbientBackgroundTargetFps(explicitMaxFps = 0, isPowerSaveMode = false))
        assertEquals(24, resolveAmbientBackgroundTargetFps(explicitMaxFps = 0, isPowerSaveMode = true))
        assertEquals(60, resolveAmbientBackgroundTargetFps(explicitMaxFps = 60, isPowerSaveMode = false))
        assertEquals(30, resolveAmbientBackgroundTargetFps(explicitMaxFps = 30, isPowerSaveMode = true))

        // 2. 关键源码门控与 120Hz 满帧链路契约校验
        val root = File(".").canonicalFile.let { dir ->
            if (File(dir, "app/src/main").exists()) dir else (dir.parentFile ?: dir)
        }
        val mainActivityCode = File(root, "app/src/main/java/com/concept/music/MainActivity.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("MainActivity 应计算 isNowPlayingVisibleOnScreen 屏蔽被全屏浮层遮挡时的播放页渲染", mainActivityCode.contains("isNowPlayingVisibleOnScreen"))
        assertTrue("MainActivity 应向 NowPlayingSheet 透传 isVisibleOnScreen", mainActivityCode.contains("isVisibleOnScreen = isNowPlayingVisibleOnScreen"))
        assertTrue("MainActivity 应在窗口获得焦点时复核高刷模式", mainActivityCode.contains("override fun onWindowFocusChanged"))
        assertTrue("MainActivity 应在 Android 15+ 显式声明高刷新率投票", mainActivityCode.contains("setRequestedFrameRate"))

        val interludeDotsCode = File(root, "app/src/main/java/com/concept/music/ui/components/LyricInterludeDots.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("间奏三点不应硬限 60 FPS 拖累全窗口 120Hz 满帧", interludeDotsCode.contains("14_500_000L"))

        val npSheetCode = File(root, "app/src/main/java/com/concept/music/ui/components/NowPlayingSheet.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("NowPlayingSheet 应综合外部可见性、息屏状态与内部弹窗计算 isPlayerRenderActive", npSheetCode.contains("isPlayerRenderActive"))
        assertTrue("NowPlayingSheet 封面页应采用持久化时间轴 buildTimeline 渲染方案 A", npSheetCode.contains("lyricData.buildTimeline("))
        assertFalse("NowPlayingSheet 不应再保留旧版 % twoPi 周期重置背景代码", npSheetCode.contains("val normPhase = phase / (2f * PI.toFloat())"))

        val canvasCtrlCode = File(root, "app/src/main/java/com/concept/music/ui/components/NowPlayingCanvasControls.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("CometTailProgressBar 应受 animateEffect 与屏幕可见态门控", canvasCtrlCode.contains("val shouldAnimateComet = isPlaying && animateEffect && isScreenVisible"))

        val carRootCode = File(root, "app/src/car/java/com/concept/music/ui/car/CarCockpitRoot.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("车机端 CarCockpitRoot 应向动态背景传递遮挡门控 renderActive", carRootCode.contains("renderActive = isCarBgRenderActive"))
    }
}
