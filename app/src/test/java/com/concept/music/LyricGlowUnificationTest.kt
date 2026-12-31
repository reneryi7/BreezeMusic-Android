package com.concept.music

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.concept.music.service.DesktopLyricColorScheme
import com.concept.music.service.resolveDesktopLyricCoverColors
import com.concept.music.ui.components.extractCoverMeshColorsFromPixels
import com.concept.music.ui.lyric.LyricMotionEngine
import com.concept.music.ui.lyric.LyricMotionSpec
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.readableOnDarkSurface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LyricGlowUnificationTest {

    private fun resolveProjectRoot(): File {
        return generateSequence(File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
            .first { File(it, "app/src/main/java/com/concept/music/ui/components/NowPlayingPortraitSections.kt").exists() }
    }

    @Test
    fun coverAndLandscapeLyricGlow_unifiedWithDedicatedPageWithoutBoxClipping() {
        val root = resolveProjectRoot()
        val portraitSrc = File(root, "app/src/main/java/com/concept/music/ui/components/NowPlayingPortraitSections.kt")
            .readModuleSourceText(Charsets.UTF_8)
        val immersiveSrc = File(root, "app/src/main/java/com/concept/music/ui/components/ImmersiveFadeCoverStage.kt")
            .readModuleSourceText(Charsets.UTF_8)
        val landscapeSrc = File(root, "app/src/main/java/com/concept/music/ui/components/LandscapePlayerPage.kt")
            .readModuleSourceText(Charsets.UTF_8)

        assertFalse("竖屏封面页预览歌词不得再挂载紧贴字高的 .clipToBounds()", portraitSrc.contains(".clipToBounds()"))
        assertFalse("沉浸式封面页预览歌词不得再挂载紧贴字高的 .clipToBounds()", immersiveSrc.contains(".clipToBounds()"))
        assertTrue("竖屏封面页应启用 ModulateAlpha 与 clip=false 保护行进场光晕", portraitSrc.contains("compositingStrategy = CompositingStrategy.ModulateAlpha"))
        assertTrue("沉浸式封面页应启用 ModulateAlpha 与 clip=false 保护行进场光晕", immersiveSrc.contains("compositingStrategy = CompositingStrategy.ModulateAlpha"))
        assertTrue("竖屏封面页应统一使用 DEDICATED_PAGE 光晕规格", portraitSrc.contains("LyricMotionSpec.DEDICATED_PAGE"))
        assertFalse("竖屏封面页不应再使用缩水版 COMPACT_IN_APP", portraitSrc.contains("LyricMotionSpec.COMPACT_IN_APP"))
        assertTrue("沉浸式封面页应统一使用 DEDICATED_PAGE 光晕规格", immersiveSrc.contains("LyricMotionSpec.DEDICATED_PAGE"))
        assertFalse("沉浸式封面页不应再使用缩水版 COMPACT_IN_APP", immersiveSrc.contains("LyricMotionSpec.COMPACT_IN_APP"))
        assertTrue("横屏播放页应统一使用 DEDICATED_PAGE 光晕规格", landscapeSrc.contains("LyricMotionSpec.DEDICATED_PAGE"))
        assertFalse("横屏播放页不应再使用缩水版 COMPACT_IN_APP", landscapeSrc.contains("LyricMotionSpec.COMPACT_IN_APP"))
    }

    @Test
    fun desktopLyricColorsAndMotion_matchesLatestCoverPaletteSystemAndDedicatedPageWithoutStroke() {
        fun solidPixels(argb: Int): IntArray = IntArray(32 * 32) { argb }
        fun dualPixels(c1: Int, c2: Int): IntArray = IntArray(32 * 32) { idx ->
            if ((idx % 32) < 16) c1 else c2
        }

        val sampleCovers = listOf(
            "VividRed" to dualPixels(0xFFE53935.toInt(), 0xFFFF7043.toInt()),
            "RoyalBlue" to dualPixels(0xFF1E5EFF.toInt(), 0xFF00C2FF.toInt()),
            "BrightYellow" to dualPixels(0xFFFFD600.toInt(), 0xFFFFB300.toInt()),
            "MonotoneCrimson" to solidPixels(0xFFD81B60.toInt()),
            "MonochromeBW" to dualPixels(0xFF141414.toInt(), 0xFFF2F2F2.toInt())
        )

        // 1. 桌面歌词动态取色必须与播放页内歌词 100% 同源：
        //    OKLab 3D K-Means++ (CoverPaletteExtractor) + OKLCH 恒定色相色阶 (readableOnDarkSurface 0.46f / 0.50f)
        for ((name, pixels) in sampleCovers) {
            val palette = extractCoverMeshColorsFromPixels(pixels, 32, 32)!!
            val (deskPrimary, deskSecondary) = resolveDesktopLyricCoverColors(palette, dynamicCoverAccentEnabled = true)
            val expectedPrimary = (palette.dominantAccent.readableOnDarkSurface(minLuminance = 0.46f).toArgb().toLong() and 0x00FFFFFFL) or 0xFF000000L
            val expectedSecondary = (palette.secondaryAccent.readableOnDarkSurface(minLuminance = 0.50f).toArgb().toLong() and 0x00FFFFFFL) or 0xFF000000L
            assertEquals("$name 桌面歌词主色必须与播放页内歌词逐比特一致", expectedPrimary, deskPrimary)
            assertEquals("$name 桌面歌词副色必须与播放页内歌词逐比特一致", expectedSecondary, deskSecondary)
        }

        // 2. 关闭全局智能动态取色时，与播放页关闭态完全一致回落 ConceptPrimary/ConceptCyanAccent 可读色
        val samplePalette = extractCoverMeshColorsFromPixels(solidPixels(0xFFE53935.toInt()), 32, 32)!!
        val (disabledPrimary, disabledSecondary) = resolveDesktopLyricCoverColors(samplePalette, dynamicCoverAccentEnabled = false)
        val expectedOffPrimary = (ConceptPrimary.readableOnDarkSurface(minLuminance = 0.46f).toArgb().toLong() and 0x00FFFFFFL) or 0xFF000000L
        val expectedOffSecondary = (ConceptCyanAccent.readableOnDarkSurface(minLuminance = 0.50f).toArgb().toLong() and 0x00FFFFFFL) or 0xFF000000L
        assertEquals(expectedOffPrimary, disabledPrimary)
        assertEquals(expectedOffSecondary, disabledSecondary)

        // 3. 非破坏性默认契约：新用户 (null/blank) 默认封面随动；老用户既有保存值 (如 ICE_BLUE) 严格保留绝不强迁
        assertEquals(DesktopLyricColorScheme.DYNAMIC_COVER, DesktopLyricColorScheme.fromPersistedName(null))
        assertEquals(DesktopLyricColorScheme.DYNAMIC_COVER, DesktopLyricColorScheme.fromPersistedName(""))
        assertEquals(DesktopLyricColorScheme.ICE_BLUE, DesktopLyricColorScheme.fromPersistedName("ICE_BLUE"))
        assertEquals(DesktopLyricColorScheme.SAKURA_NEON, DesktopLyricColorScheme.fromPersistedName("SAKURA_NEON"))

        // 4. 动效固定为播放页内歌词逐字流光规格，彻底消除字体描边并恢复柔和清透参数
        assertEquals("桌面歌词必须固定使用播放页同款 DEDICATED_PAGE 逐字流光规格", LyricMotionSpec.DEDICATED_PAGE, LyricMotionSpec.DESKTOP_OVERLAY)
        assertEquals("桌面歌词未唱透明度应恢复清透对比度 0.53f", 0.53f, LyricMotionEngine.DESKTOP_UNPLAYED_ALPHA, 1e-4f)
        assertEquals("桌面歌词次行预读透明度应与播放页对齐 0.58f", 0.58f, LyricMotionEngine.SECONDARY_LINE_ALPHA, 1e-4f)
        assertEquals("活跃词绽放辉光时暗影应让渡 78% 防吞噬流光辉光", 0.78f, LyricMotionEngine.DESKTOP_SHADOW_GLOW_YIELD, 1e-4f)
        assertEquals("桌面歌词色彩平滑过渡应保持 480ms OKLab", 480L, LyricMotionEngine.COLOR_TRANSITION_DURATION_MS)

        // 5. 源码回归守卫：严禁任何字体描边与私造色板，同时保持防缓存投毒与偏好键一致性
        val root = resolveProjectRoot()
        val engineSrc = File(root, "app/src/main/java/com/concept/music/ui/lyric/LyricMotionEngine.kt")
            .readModuleSourceText(Charsets.UTF_8)
        assertFalse("LyricMotionEngine 严禁残留桌面字体描边常量", engineSrc.contains("DESKTOP_STROKE_"))
        assertFalse("LyricMotionEngine 严禁残留桌面字体描边函数", engineSrc.contains("computeDesktopStroke"))
        assertFalse("LyricMotionEngine.drawKaraokePhraseRun 严禁包含 strokePaint 字体描边", engineSrc.contains("strokePaint"))

        val nativeDesktopSrc = File(root, "app/src/main/java/com/concept/music/service/NativeDesktopLyricView.kt")
            .readModuleSourceText(Charsets.UTF_8)
        assertFalse("NativeDesktopLyricView 严禁残留 desktopStrokePaint 字体描边", nativeDesktopSrc.contains("desktopStrokePaint"))
        assertFalse("NativeDesktopLyricView 严禁对歌词文字施加字体描边", nativeDesktopSrc.contains("computeDesktopStroke"))

        val floatingSrc = File(root, "app/src/main/java/com/concept/music/ui/components/FloatingLyricOverlay.kt")
            .readModuleSourceText(Charsets.UTF_8)
        assertFalse("FloatingLyricOverlay 严禁残留 strokePaint 字体描边", floatingSrc.contains("strokePaint"))

        val layoutEngineSrc = File(root, "app/src/main/java/com/concept/music/service/DesktopLyricLayoutEngine.kt")
            .readModuleSourceText(Charsets.UTF_8)
        assertFalse("DesktopLyricLayoutEngine 严禁残留独立私造色板 resolveDesktopLyricOklabColors", layoutEngineSrc.contains("resolveDesktopLyricOklabColors"))
        assertTrue("DesktopLyricLayoutEngine 应使用与播放页同源的 resolveDesktopLyricCoverColors", layoutEngineSrc.contains("resolveDesktopLyricCoverColors"))

        val npSrc = File(root, "app/src/main/java/com/concept/music/ui/components/NowPlayingSheet.kt")
            .readModuleSourceText(Charsets.UTF_8)
        assertTrue("NowPlayingSheet 应以 URL 强绑定 extractedPaletteSnapshot 防止缓存投毒", npSrc.contains("extractedPaletteSnapshot"))
        val bridgeSrc = File(root, "app/src/main/java/com/concept/music/service/SystemLyricBridge.kt")
            .readModuleSourceText(Charsets.UTF_8)
        assertTrue(
            "SystemLyricBridge 必须读取与播放页同源的 dynamic_cover_accent_enabled 偏好键",
            bridgeSrc.contains("\"dynamic_cover_accent_enabled\"")
        )
        assertFalse(
            "SystemLyricBridge 不得残留破坏性强制迁移老用户 ICE_BLUE 的逻辑",
            bridgeSrc.contains("color_scheme_migrated_v2")
        )
    }
}
