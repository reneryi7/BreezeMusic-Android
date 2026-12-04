package com.concept.music

import com.concept.music.ui.theme.PhoneDisplayScalePolicy
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class PhoneDisplayScalePolicyTest {

    @After
    fun tearDown() {
        PhoneDisplayScalePolicy.isPhoneFlavorOverrideForTest = null
    }

    @Test
    fun testOppoFindX6_Default560AndOptimal476ConvergeToIdentical416dp() {
        val fromDefault560 = PhoneDisplayScalePolicy.computeTargetMetrics(
            widthPx = 1240,
            heightPx = 2772,
            currentDensity = 560f / 160f,
            currentFontScale = 1.15f,
            isPhoneFlavor = true
        )
        val fromOptimal476 = PhoneDisplayScalePolicy.computeTargetMetrics(
            widthPx = 1240,
            heightPx = 2772,
            currentDensity = 476f / 160f,
            currentFontScale = 1.0f,
            isPhoneFlavor = true
        )

        assertTrue(fromDefault560.shouldOverride)
        assertTrue(fromOptimal476.shouldOverride)
        assertEquals(fromDefault560.targetDensityDpi, fromOptimal476.targetDensityDpi)
        assertEquals(fromDefault560.effectiveDensity, fromOptimal476.effectiveDensity, 0.0001f)
        assertEquals(1.0f, fromDefault560.targetFontScale, 0.0001f)
        assertEquals(1.0f, fromOptimal476.targetFontScale, 0.0001f)
        // 1240 / 416 * 160 = 476.92 -> 477 dpi (~415.9dp)
        assertEquals(477, fromDefault560.targetDensityDpi)
        val logicalShortWidthDp = 1240f / fromDefault560.effectiveDensity
        assertTrue("逻辑短边宽应稳定收敛在 416dp 附近: $logicalShortWidthDp", abs(logicalShortWidthDp - 416f) < 1.5f)
    }

    @Test
    fun testPortraitAndLandscapeKeepIdenticalDensity() {
        val portrait = PhoneDisplayScalePolicy.computeTargetMetrics(
            widthPx = 1080,
            heightPx = 2400,
            currentDensity = 3.0f,
            currentFontScale = 1.3f,
            isPhoneFlavor = true
        )
        val landscape = PhoneDisplayScalePolicy.computeTargetMetrics(
            widthPx = 2400,
            heightPx = 1080,
            currentDensity = 3.0f,
            currentFontScale = 1.3f,
            isPhoneFlavor = true
        )

        assertEquals(1080, portrait.shortEdgePx)
        assertEquals(1080, landscape.shortEdgePx)
        assertEquals(portrait.targetDensityDpi, landscape.targetDensityDpi)
        assertEquals(415, portrait.targetDensityDpi) // 1080 / 416 * 160 = 415.38
        assertEquals(1.0f, landscape.targetFontScale, 0.0001f)
    }

    @Test
    fun testHighRes2KPhoneMapsCleanlyTo416dp() {
        val qhd = PhoneDisplayScalePolicy.computeTargetMetrics(
            widthPx = 1440,
            heightPx = 3200,
            currentDensity = 4.0f,
            currentFontScale = 1.0f,
            isPhoneFlavor = true
        )
        assertTrue(qhd.shouldOverride)
        assertEquals(554, qhd.targetDensityDpi) // 1440 / 416 * 160 = 553.85
        val shortDp = 1440f / qhd.effectiveDensity
        assertTrue(abs(shortDp - 416f) < 1.5f)
    }

    @Test
    fun testTabletAndCarFlavorsBypassOverrideCompletely() {
        val tabletResult = PhoneDisplayScalePolicy.computeTargetMetrics(
            widthPx = 1600,
            heightPx = 2560,
            currentDensity = 2.0f,
            currentFontScale = 1.15f,
            isPhoneFlavor = false
        )
        assertFalse("平板与车机构建变体绝不能启用手机 416dp 缩放锁", tabletResult.shouldOverride)
        assertEquals(320, tabletResult.targetDensityDpi)
        assertEquals(2.0f, tabletResult.effectiveDensity, 0.0001f)
        assertEquals(1.15f, tabletResult.targetFontScale, 0.0001f)
    }
}
