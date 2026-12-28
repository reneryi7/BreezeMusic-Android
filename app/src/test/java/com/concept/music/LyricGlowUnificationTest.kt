package com.concept.music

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
}
