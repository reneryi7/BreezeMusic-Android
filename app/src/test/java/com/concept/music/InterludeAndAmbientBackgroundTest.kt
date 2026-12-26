package com.concept.music

import androidx.compose.ui.graphics.Color
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.LyricInterludeKind
import com.concept.music.data.model.LyricLine
import com.concept.music.data.model.LyricTimelineItem
import com.concept.music.data.model.LyricWord
import com.concept.music.ui.components.AmbientBackgroundSimulation
import com.concept.music.ui.components.argbToOklab
import com.concept.music.ui.components.evaluateInterludeDotState
import com.concept.music.ui.components.lerpOklabToArgb
import com.concept.music.ui.components.resolveAmbientBackgroundTargetFps
import com.concept.music.ui.components.sampleInterludeDotColorAt
import com.concept.music.ui.components.wrapDeg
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
        assertEquals("液态丝绸流体背景应采用「2 主 1 辅」3 气团构成", 3, sim.auroraOrbs.size)
        val dt = 1f / 60f
        var maxStepDist = 0f
        var maxAxisAngleStepDeg = 0f
        var maxStretchStep = 0f
        var maxRadiusStep = 0f
        var minAnyPairDist = Float.MAX_VALUE
        var maxAnyPairDist = 0f
        var minFrameSpread = Float.MAX_VALUE
        var maxCentroidDrift = 0f
        val pairMerged = BooleanArray(3)
        var totalMergeEvents = 0
        var totalSeparateEvents = 0
        var snapshotAt30s: List<Pair<Float, Float>>? = null
        var snapshotAt180s: List<Pair<Float, Float>>? = null

        val totalFrames = 300 * 60 // 300 秒（跨越原 11.5s 与 18s 跳变点十余次）
        for (frame in 1..totalFrames) {
            val prevCoords = sim.auroraOrbs.map { it.normX to it.normY }
            val prevAngles = FloatArray(sim.auroraOrbs.size) { sim.auroraOrbs[it].rotationDeg }
            val prevStretch = FloatArray(sim.auroraOrbs.size) { sim.auroraOrbs[it].scaleX }
            val prevRadius = FloatArray(sim.auroraOrbs.size) { sim.auroraOrbs[it].radiusRatio }
            sim.step(dtSec = dt, isPlaying = true, style = PlayerBackgroundStyle.FLUID_AURORA)
            for (i in sim.auroraOrbs.indices) {
                val orb = sim.auroraOrbs[i]
                val dist = hypot(
                    (orb.normX - prevCoords[i].first).toDouble(),
                    (orb.normY - prevCoords[i].second).toDouble()
                ).toFloat()
                if (dist > maxStepDist) maxStepDist = dist
                // 按 180° 轴对称求最短椭圆主轴单帧角变
                var dDeg = (orb.rotationDeg - prevAngles[i]) % 180f
                if (dDeg > 90f) dDeg -= 180f
                if (dDeg < -90f) dDeg += 180f
                if (abs(dDeg) > maxAxisAngleStepDeg) maxAxisAngleStepDeg = abs(dDeg)
                val dStretch = abs(orb.scaleX - prevStretch[i])
                if (dStretch > maxStretchStep) maxStretchStep = dStretch
                val dRadius = abs(orb.radiusRatio - prevRadius[i])
                if (dRadius > maxRadiusStep) maxRadiusStep = dRadius
            }
            val cx = (sim.auroraOrbs[0].normX + sim.auroraOrbs[1].normX + sim.auroraOrbs[2].normX) / 3f
            val cy = (sim.auroraOrbs[0].normY + sim.auroraOrbs[1].normY + sim.auroraOrbs[2].normY) / 3f
            val centroidDrift = hypot((cx - 0.5f).toDouble(), (cy - 0.5f).toDouble()).toFloat()
            if (centroidDrift > maxCentroidDrift) maxCentroidDrift = centroidDrift

            var frameMaxPair = 0f
            for (pIdx in 0 until 3) {
                val ia = when (pIdx) { 0 -> 0; 1 -> 1; else -> 2 }
                val ib = when (pIdx) { 0 -> 1; 1 -> 2; else -> 0 }
                val pairDist = hypot(
                    (sim.auroraOrbs[ia].normX - sim.auroraOrbs[ib].normX).toDouble(),
                    (sim.auroraOrbs[ia].normY - sim.auroraOrbs[ib].normY).toDouble()
                ).toFloat()
                if (pairDist < minAnyPairDist) minAnyPairDist = pairDist
                if (pairDist > maxAnyPairDist) maxAnyPairDist = pairDist
                if (pairDist > frameMaxPair) frameMaxPair = pairDist
                if (!pairMerged[pIdx] && pairDist < 0.30f) {
                    pairMerged[pIdx] = true
                    totalMergeEvents++
                } else if (pairMerged[pIdx] && pairDist > 0.44f) {
                    pairMerged[pIdx] = false
                    totalSeparateEvents++
                }
            }
            if (frameMaxPair < minFrameSpread) minFrameSpread = frameMaxPair
            if (frame == 30 * 60) snapshotAt30s = sim.auroraOrbs.map { it.normX to it.normY }
            if (frame == 180 * 60) snapshotAt180s = sim.auroraOrbs.map { it.normX to it.normY }
        }

        assertTrue("流体极光 300 秒内任意单帧最大位移应严格平滑无瞬跳 (实际=$maxStepDist)", maxStepDist < 0.005f)
        assertTrue("气团椭圆主轴单帧最大转角应严格丝滑无甩尾翻转 (实际=$maxAxisAngleStepDeg°)", maxAxisAngleStepDeg < 0.8f)
        assertTrue("气团拉伸比单帧最大变化应平滑连续无形态跳变 (实际=$maxStretchStep)", maxStretchStep < 0.004f)
        assertTrue("气团半径单帧最大变化应平滑连续 (实际=$maxRadiusStep)", maxRadiusStep < 0.002f)
        assertTrue("群体质心防偏角：三气团重心应稳居画布中腹避免集体跑偏角落 (maxCentroidDrift=$maxCentroidDrift)", maxCentroidDrift < 0.22f)
        assertTrue("抗三体扎堆护栏：任意时刻三团最大跨距应保持构图饱满不空旷 (minFrameSpread=$minFrameSpread)", minFrameSpread > 0.32f)
        assertTrue("三气团中应持续发生真实偶遇交融 (minAnyPairDist=$minAnyPairDist)", minAnyPairDist < 0.28f)
        assertTrue("交融后应能充分舒展分离 (maxAnyPairDist=$maxAnyPairDist)", maxAnyPairDist > 0.48f)
        assertTrue(
            "300 秒内交互应舒缓且持续发生偶遇交融与分离交替 (merge=$totalMergeEvents, separate=$totalSeparateEvents)",
            totalMergeEvents in 5..30 && totalSeparateEvents >= 4
        )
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
        assertTrue("无理频物理流体演化在 30s 与 180s 不应重合为同一构图", diffBetween30And180 > 0.12)

        // 暂停态阻尼停稳验证：停止播放后平滑静泊并返回 false 实现 0 FPS
        var stillRunning = true
        for (frame in 1..(4 * 60)) {
            stillRunning = sim.step(dtSec = dt, isPlaying = false, style = PlayerBackgroundStyle.FLUID_AURORA)
            if (!stillRunning) break
        }
        assertFalse("流体极光暂停静泊后应返回 false 彻底停止帧循环实现 0 FPS", stillRunning)
        assertEquals(0f, sim.playMomentum, 0.0001f)

        // 暂停态切歌 680ms OKLab 溶色完成后再次自动停帧 0 FPS
        sim.startPaletteTransition()
        var pausedTransitionRunning = true
        for (frame in 1..(2 * 60)) {
            pausedTransitionRunning = sim.step(dtSec = dt, isPlaying = false, style = PlayerBackgroundStyle.FLUID_AURORA)
            if (!pausedTransitionRunning) break
        }
        assertFalse("流体极光暂停态切歌溶色结束后应回落至 0 FPS", pausedTransitionRunning)
        assertFalse(sim.isPaletteTransitioning())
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

    @Test
    fun `律动光晕六层仿真满足防频闪冷却门控、单调扫光角与暂停0FPS收敛`() {
        val sim = AmbientBackgroundSimulation(seed = 20261209)
        val dt = 1f / 60f

        // 1. 预热播放动量并模拟连续密集节拍冲击（验证 WCAG 2.3.1 防频闪冷却门控：每秒发射 ≤ 4 枚，绝不狂刷）
        var spawnedCount = 0
        var prevActiveCount = 0
        var prevInnerDeg = sim.rhythmInnerSweepDeg
        for (frame in 1..(6 * 60)) {
            // 每隔 6 帧 (100ms) 制造一次高能上升沿，测试 300ms 冷却门控是否有效拦截
            val isSpike = (frame % 6 == 0)
            val rawBeat = if (isSpike) 0.92f else 0.10f
            val rawMid = if (frame % 30 < 15) 0.85f else 0.12f
            sim.step(
                dtSec = dt,
                isPlaying = true,
                style = PlayerBackgroundStyle.RHYTHM_HALO,
                telemetryActive = true,
                rawTelemetryBass = 0.72f,
                rawTelemetryMid = rawMid,
                rawTelemetryHigh = 0.58f,
                rawTelemetryBeat = rawBeat
            )
            // 验证内扫光角严格正向单调无界累加且非整数倍频叶节点取模绝无定时回跳
            val forwardDelta = sim.rhythmInnerSweepDeg - prevInnerDeg
            assertTrue("扫光角必须单调正向积分无倒转 (delta=$forwardDelta)", forwardDelta in 0.0..15.0)
            prevInnerDeg = sim.rhythmInnerSweepDeg

            val curActive = sim.rhythmShockwaves.count { it.active }
            if (curActive > prevActiveCount) {
                spawnedCount += (curActive - prevActiveCount)
            }
            prevActiveCount = curActive
        }
        // 6 秒内按 0.30s 冷却理论上限约 19~20 次，即使输入 60 次密集尖峰也应被稳妥限流
        assertTrue("应成功触发节拍冲击波 (实际=$spawnedCount)", spawnedCount >= 3)
        assertTrue("冷却门控应防止密集尖峰狂刷冲击波 (实际=$spawnedCount)", spawnedCount <= 22)

        // 2. 验证 120 秒连续演化：无界扫光角跨过多轮 360° 后非整数倍频 (0.55 / 0.62 / 0.72 / 1.15) 逐帧平滑零回跳
        var prevFactorAngle = wrapDeg(sim.rhythmInnerSweepDeg * 0.62 + 115.0)
        var maxFactorJump = 0f
        val phaseAtStart = sim.evolutionPhaseA
        val orbitFlatAtStart = sim.rhythmOrbitFlatRatio
        for (frame in 1..(60 * 60)) {
            sim.step(
                dtSec = dt,
                isPlaying = true,
                style = PlayerBackgroundStyle.RHYTHM_HALO,
                telemetryActive = true,
                rawTelemetryBass = 0.55f,
                rawTelemetryMid = 0.48f,
                rawTelemetryHigh = 0.42f,
                rawTelemetryBeat = 0.20f
            )
            val curAngle = wrapDeg(sim.rhythmInnerSweepDeg * 0.62 + 115.0)
            val diff = ((curAngle - prevFactorAngle + 540f) % 360f) - 180f
            if (kotlin.math.abs(diff) > maxFactorJump) maxFactorJump = kotlin.math.abs(diff)
            prevFactorAngle = curAngle
        }
        assertTrue("非整数倍频扫光角跨越 360° 边界时单帧最大变化必须连续零回跳 (实际=$maxFactorJump)", maxFactorJump < 2.0f)
        assertTrue("4 轴无理频演化相位应持续递增", sim.evolutionPhaseA > phaseAtStart + 2.0)
        assertTrue("3D 星轨扁平度应处于自然安全区间且持续演进", sim.rhythmOrbitFlatRatio in 0.26f..0.54f && sim.rhythmOrbitFlatRatio != orbitFlatAtStart)

        // 3. 验证暂停态丝滑静泊（原位冻结相位不重置）并在 ~8 秒内彻底停帧 0 FPS，恢复后原地无缝续演
        val frozenPhaseA = sim.evolutionPhaseA
        var stillRunning = true
        for (frame in 1..(10 * 60)) {
            stillRunning = sim.step(
                dtSec = dt,
                isPlaying = false,
                style = PlayerBackgroundStyle.RHYTHM_HALO,
                telemetryActive = false
            )
            if (!stillRunning) break
        }
        assertFalse("律动光晕暂停且余晖/冲击波淡出后应返回 false 彻底停帧 0 FPS", stillRunning)
        assertFalse("暂停停稳后不应残留活跃冲击波", sim.hasActiveRhythmShockwaves())
        assertEquals(0f, sim.playMomentum, 0.0001f)
        assertEquals(0.16f, sim.macroAuraBloom, 0.01f)
        assertTrue("暂停过程相位只能向前阻尼滑停绝不重置归零", sim.evolutionPhaseA >= frozenPhaseA)

        // 4. 验证暂停态下双槽切歌色板过渡与 OKLab 感知混色：680ms 走完后再次自动停帧 0 FPS
        sim.startPaletteTransition()
        assertTrue(sim.isPaletteTransitioning())
        var pausedTransitionRunning = true
        for (frame in 1..(2 * 60)) {
            pausedTransitionRunning = sim.step(
                dtSec = dt,
                isPlaying = false,
                style = PlayerBackgroundStyle.RHYTHM_HALO,
                telemetryActive = false
            )
            if (!pausedTransitionRunning) break
        }
        assertFalse("暂停态完成 680ms 切歌溶色后应自动回落至 0 FPS", pausedTransitionRunning)
        assertFalse(sim.isPaletteTransitioning())

        val labCyan = FloatArray(3)
        val labOrange = FloatArray(3)
        argbToOklab(0xFF00E5FF.toInt(), labCyan, 0)
        argbToOklab(0xFFFF7A18.toInt(), labOrange, 0)
        val midArgb = lerpOklabToArgb(labCyan, 0, labOrange, 0, 0.5f)
        val midR = (midArgb ushr 16) and 0xFF
        val midG = (midArgb ushr 8) and 0xFF
        val midB = midArgb and 0xFF
        assertTrue("OKLab 互补色中段应保持通透感知明度避免灰暗塌陷 (RGB=$midR,$midG,$midB)", (midR + midG + midB) / 3 > 130)
    }

    @Test
    fun `极简纯黑已移除且横竖屏黑胶圆心对齐与滑切唱针避让契约检验`() {
        assertEquals(4, PlayerBackgroundStyle.entries.size)
        assertTrue(PlayerBackgroundStyle.entries.none { it.name == "DEEP_OLED" || it.label.contains("纯黑") })

        val root = File(".").canonicalFile.let { dir ->
            if (File(dir, "app/src/main").exists()) dir else (dir.parentFile ?: dir)
        }
        val landscapeCode = File(root, "app/src/main/java/com/concept/music/ui/components/LandscapePlayerPage.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("横屏播放页应提供 onSelectCoverStyle 回调", landscapeCode.contains("onSelectCoverStyle: (CoverStyle) -> Unit"))
        assertTrue("横屏播放页应接入无框矢量黑胶切换按钮", landscapeCode.contains("LandscapeVinylToggleCanvasIcon"))
        assertTrue("横屏播放页黑胶舞台不应再限制仅平板可用", !landscapeCode.contains("if (isTabletLandscape && coverStyle == CoverStyle.VINYL)"))
        assertTrue("横屏封面切换动画应禁用裁剪以保留外发光", landscapeCode.contains("SizeTransform(clip = false)"))
        assertTrue("横屏黑胶应启用 alignDiscToCenter = true 与圆角封面同轴", landscapeCode.contains("alignDiscToCenter = true"))
        assertTrue("横屏黑胶滑动应接入 tonearmForceLifted 防御性抬针与仅唱片平移", landscapeCode.contains("tonearmForceLifted = isLandVinylTonearmLifted"))

        val portraitCode = File(root, "app/src/main/java/com/concept/music/ui/components/NowPlayingPortraitSections.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("竖屏黑胶应启用 alignDiscToCenter = true 与圆角封面同轴", portraitCode.contains("alignDiscToCenter = true"))
        assertTrue("竖屏黑胶滑动应接入 tonearmForceLifted 防御性抬针与仅唱片平移", portraitCode.contains("tonearmForceLifted = isVinylTonearmLifted"))
        assertTrue("竖屏封面舞台应通过 onPlaced 回传实测中心坐标以锁死光晕圆心并避免每帧全局遍历", portraitCode.contains("onPlaced(onCoverStagePositioned)") && !portraitCode.contains("onGloballyPositioned"))
        assertTrue("横屏封面舞台应使用 onPlaced 替代 onGloballyPositioned", landscapeCode.contains("onPlaced(onCoverStagePositioned)") && !landscapeCode.contains("onGloballyPositioned"))

        val sheetCode = File(root, "app/src/main/java/com/concept/music/ui/components/NowPlayingSheet.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "NowPlayingSheet 应向 LandscapePlayerPage 透传独立横屏封面回调 onSelectLandscapeCoverStyle（不干扰竖屏沉浸渐变与背景）",
            sheetCode.contains("onSelectCoverStyle = onSelectLandscapeCoverStyle")
        )
        assertTrue("NowPlayingSheet 应实测封面舞台中心并零重组透传给动态背景", sheetCode.contains("focalNormCenterProvider = { measuredCoverFocalNormState.value }"))
        assertTrue("NowPlayingSheet 应使用 onPlaced 替代 onGloballyPositioned", !sheetCode.contains("onGloballyPositioned"))
        assertTrue("NowPlayingSheet 滑动黑胶切歌期间应原位暂停旋转", sheetCode.contains("!isVinylSwipeActive"))
    }
}
