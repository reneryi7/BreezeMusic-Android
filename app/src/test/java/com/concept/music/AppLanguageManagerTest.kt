package com.concept.music

import com.concept.music.ui.settings.SettingsSearchCatalog
import com.concept.music.util.AppLanguageMode
import com.concept.music.util.parseAppLanguageModeFromLocaleTag
import com.concept.music.util.resolveIsEnglishForMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AppLanguageManagerTest {

    private fun resolveAppModuleDir(): File {
        val direct = File("src/main/res/values/strings.xml")
        if (direct.exists()) return File(".")
        val nested = File("app/src/main/res/values/strings.xml")
        if (nested.exists()) return File("app")
        error("Unable to locate app module directory from ${File(".").absolutePath}")
    }

    @Test
    fun `language mode resolution respects follow-system, explicit zh-CN, and explicit en`() {
        assertTrue(resolveIsEnglishForMode(AppLanguageMode.FOLLOW_SYSTEM, "en", isCarFlavor = false))
        assertTrue(resolveIsEnglishForMode(AppLanguageMode.FOLLOW_SYSTEM, "en-US", isCarFlavor = false))
        assertFalse(resolveIsEnglishForMode(AppLanguageMode.FOLLOW_SYSTEM, "zh", isCarFlavor = false))
        assertFalse(resolveIsEnglishForMode(AppLanguageMode.FOLLOW_SYSTEM, "zh-CN", isCarFlavor = false))
        assertFalse(resolveIsEnglishForMode(AppLanguageMode.FOLLOW_SYSTEM, "zh-HK", isCarFlavor = false))
        assertFalse(resolveIsEnglishForMode(AppLanguageMode.FOLLOW_SYSTEM, null, isCarFlavor = false))

        assertTrue(resolveIsEnglishForMode(AppLanguageMode.EN, "zh-CN", isCarFlavor = false))
        assertFalse(resolveIsEnglishForMode(AppLanguageMode.ZH_CN, "en-US", isCarFlavor = false))
    }

    @Test
    fun `car flavor is hard-locked to Chinese across all modes and system locales`() {
        assertFalse(resolveIsEnglishForMode(AppLanguageMode.EN, "en-US", isCarFlavor = true))
        assertFalse(resolveIsEnglishForMode(AppLanguageMode.FOLLOW_SYSTEM, "en", isCarFlavor = true))
        assertFalse(resolveIsEnglishForMode(AppLanguageMode.ZH_CN, "en-GB", isCarFlavor = true))
        assertEquals(AppLanguageMode.ZH_CN, parseAppLanguageModeFromLocaleTag("en-US", isCarFlavor = true))
        assertEquals(AppLanguageMode.ZH_CN, parseAppLanguageModeFromLocaleTag(null, isCarFlavor = true))
    }

    @Test
    fun `locale tag parsing maps en, zh, and empty correctly on phone and tablet`() {
        assertEquals(AppLanguageMode.EN, parseAppLanguageModeFromLocaleTag("en", isCarFlavor = false))
        assertEquals(AppLanguageMode.EN, parseAppLanguageModeFromLocaleTag("en-GB", isCarFlavor = false))
        assertEquals(AppLanguageMode.ZH_CN, parseAppLanguageModeFromLocaleTag("zh-CN", isCarFlavor = false))
        assertEquals(AppLanguageMode.FOLLOW_SYSTEM, parseAppLanguageModeFromLocaleTag("", isCarFlavor = false))
        assertEquals(AppLanguageMode.FOLLOW_SYSTEM, parseAppLanguageModeFromLocaleTag(null, isCarFlavor = false))
        assertEquals(AppLanguageMode.EN, AppLanguageMode.fromStorageKey("en"))
        assertEquals(AppLanguageMode.ZH_CN, AppLanguageMode.fromStorageKey("zh-CN"))
        assertEquals(AppLanguageMode.FOLLOW_SYSTEM, AppLanguageMode.fromStorageKey("system"))
    }

    @Test
    fun `phone and tablet declare localeConfig while car remains isolated`() {
        val appDir = resolveAppModuleDir()

        val phoneLocaleCfg = File(appDir, "src/phone/res/xml/locales_config.xml")
        val tabletLocaleCfg = File(appDir, "src/tablet/res/xml/locales_config.xml")
        val carLocaleCfg = File(appDir, "src/car/res/xml/locales_config.xml")

        assertTrue("phone locales_config.xml must exist", phoneLocaleCfg.exists())
        assertTrue("tablet locales_config.xml must exist", tabletLocaleCfg.exists())
        assertFalse("car flavor must NOT declare locales_config.xml", carLocaleCfg.exists())

        listOf(phoneLocaleCfg, tabletLocaleCfg).forEach { cfg ->
            val content = cfg.readModuleSourceText()
            assertTrue("${cfg.path} should include zh-CN", content.contains("zh-CN"))
            assertTrue("${cfg.path} should include en", content.contains("\"en\""))
        }

        val phoneManifest = File(appDir, "src/phone/AndroidManifest.xml").readModuleSourceText()
        val tabletManifest = File(appDir, "src/tablet/AndroidManifest.xml").readModuleSourceText()
        val carManifest = File(appDir, "src/car/AndroidManifest.xml").readModuleSourceText()

        assertTrue("phone manifest must register localeConfig", phoneManifest.contains("android:localeConfig=\"@xml/locales_config\""))
        assertTrue("tablet manifest must register localeConfig", tabletManifest.contains("android:localeConfig=\"@xml/locales_config\""))
        assertFalse("car manifest must NOT register localeConfig", carManifest.contains("localeConfig"))
    }

    @Test
    fun `values-en strings covers every string key from default values strings`() {
        val appDir = resolveAppModuleDir()
        val defaultStrings = File(appDir, "src/main/res/values/strings.xml").readModuleSourceText()
        val enStringsFile = File(appDir, "src/main/res/values-en/strings.xml")
        assertTrue("values-en/strings.xml must exist", enStringsFile.exists())
        val enStrings = enStringsFile.readModuleSourceText()

        val keyRegex = Regex("""<string\s+name="([^"]+)"""")
        val defaultKeys = keyRegex.findAll(defaultStrings).map { it.groupValues[1] }.toSet()
        val enKeys = keyRegex.findAll(enStrings).map { it.groupValues[1] }.toSet()

        assertTrue("default strings.xml should not be empty", defaultKeys.isNotEmpty())
        val missing = defaultKeys - enKeys
        assertTrue("values-en/strings.xml is missing keys: $missing", missing.isEmpty())
    }

    @Test
    fun `settings search catalog indexes high-frequency English keywords and language entry`() {
        val langHits = SettingsSearchCatalog.filter("language", musicDownloadEnabled = true, isTabletFlavor = false, isCarFlavor = false)
        assertTrue("searching 'language' should find app_language on phone/tablet", langHits.any { it.id == "app_language" })

        val enHits = SettingsSearchCatalog.filter("english", musicDownloadEnabled = true, isTabletFlavor = false, isCarFlavor = false)
        assertTrue("searching 'english' should find app_language on phone/tablet", enHits.any { it.id == "app_language" })

        val carLangHits = SettingsSearchCatalog.filter("language", musicDownloadEnabled = true, isTabletFlavor = false, isCarFlavor = true)
        assertFalse("car flavor hides language card and must not index app_language", carLangHits.any { it.id == "app_language" })

        val xfadeHits = SettingsSearchCatalog.filter("crossfade", musicDownloadEnabled = true, isTabletFlavor = false)
        assertTrue("searching 'crossfade' should find playback_transition", xfadeHits.any { it.id == "playback_transition" })

        val themeHits = SettingsSearchCatalog.filter("theme", musicDownloadEnabled = true, isTabletFlavor = false)
        assertTrue("searching 'theme' should find theme_mode", themeHits.any { it.id == "theme_mode" })

        val sleepHits = SettingsSearchCatalog.filter("sleep", musicDownloadEnabled = true, isTabletFlavor = false)
        assertTrue("searching 'sleep' should find sleep_timer", sleepHits.any { it.id == "sleep_timer" })

        val cacheHits = SettingsSearchCatalog.filter("cache", musicDownloadEnabled = true, isTabletFlavor = false)
        assertTrue("searching 'cache' should find cache_storage", cacheHits.any { it.id == "cache_storage" })
    }

    @Test
    fun `changelog history stays strictly Chinese without English i18n hooks`() {
        val appDir = resolveAppModuleDir()
        val changelogSource = File(appDir, "src/main/java/com/concept/music/ui/settings/ChangelogHistoryData.kt").readModuleSourceText()
        assertFalse("ChangelogHistoryData must not use breezeText", changelogSource.contains("breezeText"))
        assertFalse("ChangelogHistoryData must not use LocalIsEnglishUi", changelogSource.contains("LocalIsEnglishUi"))
    }
}
