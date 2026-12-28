package com.concept.music

import com.concept.music.ui.components.applyDeckRubberBand
import com.concept.music.ui.components.computeDragAutoScrollSpeedPxPerSec
import com.concept.music.ui.components.computeDragRangeSelection
import com.concept.music.ui.components.resolveDeckFlingTarget
import com.concept.music.ui.theme.computeCenteredTabScrollTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

class UxInteractionUpgradeRegressionTest {

    private fun projectRoot(): File =
        generateSequence(File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
            .first { File(it, "app/src/main/java/com/concept/music/ui/theme/ConceptInteractiveModifiers.kt").exists() }

    private fun readSource(relativePath: String): String =
        File(projectRoot(), relativePath).readModuleSourceText(Charsets.UTF_8).replace("\r\n", "\n")

    @Test
    fun dragRangeSelection_supportsForwardBackwardReverseUndoAndDeselect() {
        val keys = listOf("a", "b", "c", "d", "e", "f")
        val initial = setOf("a", "f")

        // 从 b(1) 向下划到 d(3) 新增选中
        val downSweep = computeDragRangeSelection(
            orderedKeys = keys,
            initialSelection = initial,
            anchorIndex = 1,
            currentIndex = 3,
            selectAction = true
        )
        assertEquals(setOf("a", "b", "c", "d", "f"), downSweep)

        // 不松手反向回划到 b(1)：c 与 d 自动恢复为未选，初始已选 a/f 保持不变
        val undoSweep = computeDragRangeSelection(
            orderedKeys = keys,
            initialSelection = initial,
            anchorIndex = 1,
            currentIndex = 1,
            selectAction = true
        )
        assertEquals(setOf("a", "b", "f"), undoSweep)

        // 不松手继续向上划到 a(0)
        val upSweep = computeDragRangeSelection(
            orderedKeys = keys,
            initialSelection = initial,
            anchorIndex = 2,
            currentIndex = 0,
            selectAction = true
        )
        assertEquals(setOf("a", "b", "c", "f"), upSweep)

        // 起手在已选集合内（反选取消模式）：取消 [0..3] 后仅余 f
        val deselectSweep = computeDragRangeSelection(
            orderedKeys = keys,
            initialSelection = setOf("a", "b", "c", "d", "f"),
            anchorIndex = 3,
            currentIndex = 0,
            selectAction = false
        )
        assertEquals(setOf("f"), deselectSweep)

        // 跳过不可选条目（如云盘 kvId <= 0）并安全钳制越界索引
        val cloudKeys = listOf(10L, 0L, 20L, -1L, 30L)
        val filteredSweep = computeDragRangeSelection(
            orderedKeys = cloudKeys,
            initialSelection = emptySet(),
            anchorIndex = -5,
            currentIndex = 99,
            selectAction = true,
            isKeySelectable = { it > 0L }
        )
        assertEquals(setOf(10L, 20L, 30L), filteredSweep)
    }

    @Test
    fun dragAutoScrollSpeed_rampsSmoothlyAtEdgesAndZeroInCenter() {
        val vp = 1000f
        val edge = 150f
        val maxSpeed = 1200f

        assertEquals(0f, computeDragAutoScrollSpeedPxPerSec(500f, vp, edge, maxSpeed), 0.001f)
        val topNearEdge = computeDragAutoScrollSpeedPxPerSec(100f, vp, edge, maxSpeed)
        val topExtreme = computeDragAutoScrollSpeedPxPerSec(10f, vp, edge, maxSpeed)
        assertTrue("顶部边缘应输出负向滚屏速度", topNearEdge < 0f && topExtreme < topNearEdge)

        val bottomNearEdge = computeDragAutoScrollSpeedPxPerSec(900f, vp, edge, maxSpeed)
        val bottomExtreme = computeDragAutoScrollSpeedPxPerSec(990f, vp, edge, maxSpeed)
        assertTrue("底部边缘应输出正向滚屏速度", bottomNearEdge > 0f && bottomExtreme > bottomNearEdge)
    }

    @Test
    fun centeredTabScrollTarget_handlesZeroViewportAndClampsCleanly() {
        assertEquals(0, computeCenteredTabScrollTarget(tabCenterPx = 420f, viewportWidthPx = 0, maxScrollPx = 1104))
        assertEquals(0, computeCenteredTabScrollTarget(tabCenterPx = 420f, viewportWidthPx = 996, maxScrollPx = 0))
        // 首项居中应钳制为 0（绝不反推负视口导致正向错位）
        assertEquals(0, computeCenteredTabScrollTarget(tabCenterPx = 80f, viewportWidthPx = 996, maxScrollPx = 1104))
        // 中间项精确居中
        assertEquals(502, computeCenteredTabScrollTarget(tabCenterPx = 1000f, viewportWidthPx = 996, maxScrollPx = 1104))
        // 末项居中安全钳制至 maxScrollPx
        assertEquals(1104, computeCenteredTabScrollTarget(tabCenterPx = 2050f, viewportWidthPx = 996, maxScrollPx = 1104))
    }

    @Test
    fun recentQueueDeckPhysics_supportsVelocityFlingAndRubberBandOverscroll() {
        // 轻快左甩（负速度）直接翻至下一张卡
        assertEquals(2, resolveDeckFlingTarget(startIndex = 1, currentFocus = 1.12f, velocityPxPerSec = -900f, flingThresholdPxPerSec = 700f, maxIndex = 4))
        // 轻快右甩（正速度）直接翻至上一张卡
        assertEquals(0, resolveDeckFlingTarget(startIndex = 1, currentFocus = 0.88f, velocityPxPerSec = 850f, flingThresholdPxPerSec = 700f, maxIndex = 4))
        // 高速大甩最多顺滑跨 2 张卡
        assertEquals(3, resolveDeckFlingTarget(startIndex = 1, currentFocus = 1.4f, velocityPxPerSec = -2200f, flingThresholdPxPerSec = 700f, maxIndex = 4))
        // 慢拖超 28% 步距顺滑切卡，不足则回正
        assertEquals(2, resolveDeckFlingTarget(startIndex = 1, currentFocus = 1.32f, velocityPxPerSec = 0f, flingThresholdPxPerSec = 700f, maxIndex = 4))
        assertEquals(1, resolveDeckFlingTarget(startIndex = 1, currentFocus = 1.18f, velocityPxPerSec = 0f, flingThresholdPxPerSec = 700f, maxIndex = 4))

        // 首尾橡皮筋阻尼严守 ±0.28 卡位上限
        assertEquals(2.5f, applyDeckRubberBand(2.5f, maxIndex = 4), 0.0001f)
        val leftOvershoot = applyDeckRubberBand(-2.0f, maxIndex = 4)
        val rightOvershoot = applyDeckRubberBand(6.0f, maxIndex = 4)
        assertTrue("左越界橡皮筋应在 (-0.28, 0) 之间", leftOvershoot < 0f && abs(leftOvershoot) <= 0.28f)
        assertTrue("右越界橡皮筋应在 (4, 4.28) 之间", rightOvershoot > 4f && rightOvershoot <= 4.28f)
    }

    @Test
    fun allEightUpgradeModules_preserveContractsAndPerformanceInvariants() {
        // 1. 我的页已购实时同步与空缓存防锁死
        val historyRepoSrc = readSource("app/src/main/java/com/concept/music/data/repository/PlaybackHistoryRepository.kt")
        val libVmSrc = readSource("app/src/main/java/com/concept/music/ui/viewmodel/LibraryViewModel.kt")
        val libScreenSrc = readSource("app/src/main/java/com/concept/music/ui/library/LibraryScreen.kt")
        assertTrue(historyRepoSrc.contains("if (list.isNotEmpty()) {\n                    memoryPurchasedAlbumList[key] = list"))
        assertTrue(historyRepoSrc.contains("if (list.isNotEmpty()) {\n                    memoryPurchasedSongList[key] = list"))
        assertTrue(libVmSrc.contains("val purchasedAssetsLoading = _purchasedAssetsLoading.asStateFlow()"))
        assertTrue(libVmSrc.contains("fun refreshPurchasedAssets(force: Boolean = false)"))
        assertTrue(libScreenSrc.contains("viewModel.refreshPurchasedAssets(force = true)"))

        // 2. 类歌单页顶栏宽度解耦跑马灯 + 平滑横向展开播放胶囊
        val tokensSrc = readSource("app/src/main/java/com/concept/music/ui/components/DetailPageVisualTokens.kt")
        val plSrc = readSource("app/src/main/java/com/concept/music/ui/library/PlaylistDetailScreen.kt")
        val albumSrc = readSource("app/src/main/java/com/concept/music/ui/library/AlbumDetailScreen.kt")
        val dailySrc = readSource("app/src/main/java/com/concept/music/ui/home/DailyRecommendScreen.kt")
        assertTrue(tokensSrc.contains("internal fun DetailTopBarCollapsedPlayPill("))
        assertTrue(tokensSrc.contains("expandHorizontally(") && tokensSrc.contains("withFrameNanos"))
        assertTrue(plSrc.contains("DetailTopBarCollapsedPlayPill("))
        assertTrue(albumSrc.contains("DetailTopBarCollapsedPlayPill("))
        assertTrue(dailySrc.contains("DetailTopBarCollapsedPlayPill(") && dailySrc.contains("DetailScrollRevealedMarqueeTitle("))

        // 3. 电台广场与全站可滚 Tag 视口居中修复 + 1:1 拖拽预偏
        val modifiersSrc = readSource("app/src/main/java/com/concept/music/ui/theme/ConceptInteractiveModifiers.kt")
        val radioSrc = readSource("app/src/main/java/com/concept/music/ui/home/RadioScreen.kt")
        assertTrue(modifiersSrc.contains("computeCenteredTabScrollTarget(") && modifiersSrc.contains("swipePreviewOffsetProvider"))
        assertFalse("不得再使用脆弱的 rowWidthPx - scrollState.maxValue 视口反推公式", modifiersSrc.contains("rowWidthPx - scrollState.maxValue"))
        assertTrue(radioSrc.contains("swipePreviewOffsetProvider = { radioL2SwipeController.swipePreviewDelta() }"))

        // 4. 歌单右侧拖拽手柄 + 长按整行拖拽
        val songRowSrc = readSource("app/src/main/java/com/concept/music/ui/components/SongItemRow.kt")
        val dragRowSrc = readSource("app/src/main/java/com/concept/music/ui/library/PlaylistDetailSheetsAndDragRow.kt")
        assertTrue(songRowSrc.contains("rowLongPressDragModifier: Modifier = Modifier"))
        assertTrue(songRowSrc.contains("contentDescription = \"按住右侧手柄拖动调整顺序\""))
        assertTrue(dragRowSrc.contains("detectDragGesturesAfterLongPress("))
        assertTrue(plSrc.contains("按住右侧手柄或长按行上下拖动"))

        // 5. 全站 5 处多选页面接入 120Hz 手指滑动连选
        listOf(
            "app/src/main/java/com/concept/music/ui/library/PlaylistDetailScreen.kt",
            "app/src/main/java/com/concept/music/ui/library/AlbumDetailScreen.kt",
            "app/src/main/java/com/concept/music/ui/library/LocalMusicTabContent.kt",
            "app/src/main/java/com/concept/music/ui/library/CloudDiskScreen.kt",
            "app/src/main/java/com/concept/music/ui/library/CloudDiskComponents.kt",
            "app/src/main/java/com/concept/music/ui/library/CloudDiskUploadComponents.kt"
        ).forEach { rel ->
            val src = readSource(rel)
            assertTrue("$rel 应接入 conceptDragRangeSelectHost", src.contains("conceptDragRangeSelectHost("))
        }

        // 6. 原微风彗星灵魂 × ColorOS 17 凝光视效融合进度条 + 0-FPS 门控 + 零每帧分配
        val canvasCtrlSrc = readSource("app/src/main/java/com/concept/music/ui/components/NowPlayingCanvasControls.kt")
        assertTrue(canvasCtrlSrc.contains("val shouldAnimateComet = isPlaying && animateEffect && isScreenVisible"))
        assertTrue(
            "应保留原版微风水滴双 Path 彗尾与星尘特征",
            canvasCtrlSrc.contains("cometNativeCache.outerPath") &&
                canvasCtrlSrc.contains("cometNativeCache.innerPath") &&
                canvasCtrlSrc.contains("stardustPhaseState")
        )
        assertTrue(
            "应融合 ColorOS 17 零 pow() AGSL 凝光导光管、硬件加色/滤色混合与指尖微涟漪",
            canvasCtrlSrc.contains("CondensedLightWaveguideAgsl") &&
                canvasCtrlSrc.contains("OpticalBlendMode.PLUS") &&
                canvasCtrlSrc.contains("OpticalBlendMode.SCREEN") &&
                canvasCtrlSrc.contains("chasingBeamShader") &&
                canvasCtrlSrc.contains("rippleProgress")
        )
        assertTrue("拖动轨道高度应保持克制精炼 (4.4dp -> 6.8dp)", canvasCtrlSrc.contains("6.8.dp") && canvasCtrlSrc.contains("4.4.dp"))
        assertFalse("不得回退至笨重的 10.5.dp 粗胶囊高度", canvasCtrlSrc.contains("if (isInteracting) 10.5.dp"))
        assertFalse("无圆点凝光前沿不得再绘制实体头部圆圈 headCoreShader", canvasCtrlSrc.contains("headCoreShader"))
        assertTrue(
            "应包含克制光学微点缀（微风四芒星芒 + 未播玻璃管微透射）",
            canvasCtrlSrc.contains("buildFourPointMicroStarPath(") &&
                canvasCtrlSrc.contains("forwardBleedShader")
        )

        // 7. 全站四梯队 Tag 切换升级 + 3D 队列惯性重构
        assertTrue(modifiersSrc.contains("enum class ConceptPagerMotionStyle") && modifiersSrc.contains("fun Modifier.conceptPagerPageMotion("))
        listOf(
            "app/src/main/java/com/concept/music/ui/library/ListenRankComponents.kt" to "BREEZE_DEPTH",
            "app/src/main/java/com/concept/music/ui/home/NewSongExpressScreen.kt" to "BREEZE_DEPTH",
            "app/src/main/java/com/concept/music/ui/search/SearchScreen.kt" to "BREEZE_DEPTH",
            "app/src/main/java/com/concept/music/ui/home/InspirationPlaylistScreen.kt" to "BREEZE_DEPTH",
            "app/src/main/java/com/concept/music/ui/home/RankAndNewSongScreens.kt" to "BREEZE_DEPTH",
            "app/src/main/java/com/concept/music/ui/library/ArtistDetailScreen.kt" to "BREEZE_DEPTH",
            "app/src/main/java/com/concept/music/ui/components/AudioEffectDialog.kt" to "CONSOLE_PRECISION",
            "app/src/main/java/com/concept/music/ui/library/LocalAndCloudMusicScreen.kt" to "CONSOLE_PRECISION"
        ).forEach { (rel, expectedStyle) ->
            val src = readSource(rel)
            assertTrue("$rel 应接入 conceptPagerPageMotion ($expectedStyle)", src.contains("conceptPagerPageMotion(") && src.contains(expectedStyle))
        }
        val accountSrc = readSource("app/src/main/java/com/concept/music/ui/account/AccountScreens.kt")
        assertTrue("登录页应使用统一 ConceptSlidingCategoryTabs", accountSrc.contains("ConceptSlidingCategoryTabs("))
        assertFalse("登录页不应再保留旧 Material TabRow", accountSrc.contains("TabRow("))
        val deckSrc = readSource("app/src/main/java/com/concept/music/ui/components/RecentQueuesDeckSection.kt")
        assertTrue(deckSrc.contains("VelocityTracker()") && deckSrc.contains("applyDeckRubberBand(") && deckSrc.contains("resolveDeckFlingTarget("))

        // 8. 方案 A 微风声羽双色自适应图标与独立单色层完整性
        val root = projectRoot()
        val adaptiveXml = readSource("app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml")
        val adaptiveRoundXml = readSource("app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml")
        val monoXml = readSource("app/src/main/res/drawable/ic_launcher_monochrome.xml")
        assertTrue(adaptiveXml.contains("@drawable/ic_launcher_monochrome"))
        assertTrue(adaptiveRoundXml.contains("@drawable/ic_launcher_monochrome"))
        assertTrue("单色图标应使用 evenOdd 真镂空符心", monoXml.contains("android:fillType=\"evenOdd\""))
        listOf(
            "app/src/main/res/drawable-night/ic_launcher_background.xml",
            "app/src/main/res/drawable-night/ic_launcher_foreground.xml",
            "app/src/main/res/mipmap-night-anydpi-v26/ic_launcher.xml",
            "app/src/main/res/mipmap-night-anydpi-v26/ic_launcher_round.xml",
            "app/src/main/res/mipmap-night-xxxhdpi/ic_launcher.webp",
            "app/src/main/res/mipmap-night-xxxhdpi/ic_launcher_round.webp"
        ).forEach { rel ->
            assertTrue("夜间图标资源 $rel 必须存在", File(root, rel).exists())
        }
    }
}
