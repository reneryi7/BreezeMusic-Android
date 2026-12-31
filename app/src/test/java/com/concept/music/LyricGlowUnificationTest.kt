package com.concept.music

import androidx.compose.ui.graphics.Color
import com.concept.music.service.DesktopLyricColorScheme
import com.concept.music.service.resolveDesktopLyricOklabColors
import com.concept.music.ui.components.CoverExtractedPalette
import com.concept.music.ui.lyric.LyricMotionEngine
import com.concept.music.ui.theme.composeColorToOklch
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
    fun desktopLyricOklabColors_highReadabilityAcrossVividAndMonochromeAndLegacyPreserved() {
        fun samplePalette(primary: Color, secondary: Color = primary): CoverExtractedPalette = CoverExtractedPalette(
            meshPrimary = primary,
            meshSecondary = secondary,
            meshTertiary = secondary,
            dominantAccent = primary,
            secondaryAccent = secondary,
            tertiaryAccent = secondary
        )

        // 1. 鲜红、宝蓝、明黄封面均应校准至桌面高饱和中亮甜点区（L ∈ [0.64, 0.79]，绝不漂白到 Tone 80/91）
        val vividCases = listOf(
            "VividRed" to samplePalette(Color(0xFFE53935), Color(0xFFFF7043)),
            "RoyalBlue" to samplePalette(Color(0xFF1E5EFF), Color(0xFF00C2FF)),
            "BrightYellow" to samplePalette(Color(0xFFFFD600), Color(0xFFFFB300)),
            "MonotoneCrimson" to samplePalette(Color(0xFFD81B60), Color(0xFFD81B60))
        )
        for ((name, palette) in vividCases) {
            val resolved = resolveDesktopLyricOklabColors(palette, dynamicCoverAccentEnabled = true)
            assertFalse("$name 不应误判为黑白封面", resolved.isMonochrome)
            val startOklch = composeColorToOklch(Color(resolved.playedStartHex.toInt()))
            val endOklch = composeColorToOklch(Color(resolved.playedEndHex.toInt()))
            assertTrue("$name 起始色 L 应位于中亮甜点区 [0.64, 0.80]，实际=${startOklch[0]}", startOklch[0] in 0.64f..0.80f)
            assertTrue("$name 起始色应保留高彩度 C >= 0.10，实际=${startOklch[1]}", startOklch[1] >= 0.10f)
            assertTrue("$name 结束色不应被漂白到 L > 0.86，实际=${endOklch[0]}", endOklch[0] <= 0.86f)
            assertEquals("$name 未唱透明度应提升至 0.84f", 0.84f, resolved.unplayedAlpha, 1e-4f)
        }

        // 2. 纯黑白封面自动切至清透铂白 -> 冷银灰高对比档位
        val monoResolved = resolveDesktopLyricOklabColors(
            samplePalette(Color(0xFFECECEC), Color(0xFF202020)),
            dynamicCoverAccentEnabled = true
        )
        assertTrue("黑白封面应识别为 isMonochrome=true", monoResolved.isMonochrome)
        assertEquals(0xFFF4F7FCL, monoResolved.playedStartHex)
        assertEquals(0xFFC2CEDEL, monoResolved.playedEndHex)
        assertEquals(0xFF060A12L, monoResolved.strokeHex)

        // 3. 关闭全局智能取色时，自动回落清晰冰蓝预设
        val disabledResolved = resolveDesktopLyricOklabColors(
            samplePalette(Color(0xFFE53935)),
            dynamicCoverAccentEnabled = false
        )
        assertEquals(DesktopLyricColorScheme.ICE_BLUE.playedStartHex, disabledResolved.playedStartHex)
        assertEquals(DesktopLyricColorScheme.ICE_BLUE.playedEndHex, disabledResolved.playedEndHex)

        // 4. 非破坏性默认契约：新用户 (null/blank) 默认封面随动；老用户既有保存值 (如 ICE_BLUE) 严格保留绝不强迁
        assertEquals(DesktopLyricColorScheme.DYNAMIC_COVER, DesktopLyricColorScheme.fromPersistedName(null))
        assertEquals(DesktopLyricColorScheme.DYNAMIC_COVER, DesktopLyricColorScheme.fromPersistedName(""))
        assertEquals(DesktopLyricColorScheme.ICE_BLUE, DesktopLyricColorScheme.fromPersistedName("ICE_BLUE"))
        assertEquals(DesktopLyricColorScheme.SAKURA_NEON, DesktopLyricColorScheme.fromPersistedName("SAKURA_NEON"))

        // 5. Pass 0A 微描边与 Pass 0B 阴影护栏校验
        assertTrue("桌面歌词描边满辉光期最低透明度应 >= 0.58f", LyricMotionEngine.DESKTOP_STROKE_MIN_ALPHA_DURING_GLOW >= 0.58f)
        assertEquals("桌面歌词未唱基准透明度应为 0.84f", 0.84f, LyricMotionEngine.DESKTOP_UNPLAYED_ALPHA, 1e-4f)
        assertEquals("桌面歌词色彩平滑过渡应为 480ms OKLab", 480L, LyricMotionEngine.COLOR_TRANSITION_DURATION_MS)

        // 6. 防缓存投毒契约与偏好键一致性校验
        val root = resolveProjectRoot()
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
