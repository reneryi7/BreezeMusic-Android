package com.concept.music

import androidx.compose.ui.graphics.Color
import com.concept.music.data.model.Song
import com.concept.music.service.ConceptMusicWidgetUpdater
import com.concept.music.ui.components.extractCoverMeshColorsFromPixels
import com.concept.music.ui.theme.wcagContrastRatio
import com.concept.music.widget.BreezeWidgetActions
import com.concept.music.widget.BreezeWidgetConfig
import com.concept.music.widget.BreezeWidgetPinAdapter
import com.concept.music.widget.BreezeWidgetPlaybackSnapshot
import com.concept.music.widget.BreezeWidgetPreviewPublisher
import com.concept.music.widget.BreezeWidgetRemoteViewsBuilder
import com.concept.music.widget.BreezeWidgetSizeClass
import com.concept.music.widget.BreezeWidgetStyle
import com.concept.music.widget.BreezeWidgetThemeMode
import com.concept.music.widget.WidgetHostRom
import com.concept.music.widget.WidgetPinPermissionState
import com.concept.music.widget.formatWidgetDuration
import com.concept.music.widget.resolveBreezeWidgetPalette
import com.concept.music.widget.resolveQualityBadgeColorPair
import com.concept.music.widget.resolveWidgetBackgroundSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BreezeWidgetTest {

    private fun resolveProjectRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".")
        repeat(4) {
            if (File(dir, "app/src/main/AndroidManifest.xml").exists()) return dir
            dir = dir.parentFile ?: return dir
        }
        return File(".")
    }

    @Test
    fun `resolveBreezeWidgetPalette guarantees WCAG AA text contrast across all styles themes and cover seeds`() {
        val sampleSeeds = listOf(
            null,
            Color(0xFF0A1F44), // 极深海蓝封面
            Color(0xFFFFE066), // 极亮柠黄封面
            Color(0xFFE63946), // 高饱和洋红封面
            Color(0xFF2EC4B6), // 薄荷青绿封面
            Color(0xFF7B2CBF), // 霓虹紫罗兰封面
            Color(0xFF9AA0A6)  // 低饱和灰阶封面
        )

        for (style in BreezeWidgetStyle.entries) {
            for (themeMode in BreezeWidgetThemeMode.entries) {
                for (isAppDark in listOf(true, false)) {
                    for (dynamicCover in listOf(true, false)) {
                        for (seed in sampleSeeds) {
                            val config = BreezeWidgetConfig(
                                style = style,
                                themeMode = themeMode,
                                dynamicCoverColor = dynamicCover
                            )
                            val palette = resolveBreezeWidgetPalette(
                                config = config,
                                isAppDark = isAppDark,
                                coverSeedColor = seed,
                                coverSecondaryColor = Color(0xFF00C4A7),
                                coverTertiaryColor = Color(0xFF6C5CE7)
                            )
                            val titleContrast = palette.primaryText.wcagContrastRatio(palette.cardBase)
                            val lyricContrast = palette.lyricActiveText.wcagContrastRatio(palette.cardBase)
                            assertTrue(
                                "主标题对比度不足 style=$style mode=$themeMode dark=$isAppDark seed=$seed ratio=$titleContrast",
                                titleContrast >= 4.5f
                            )
                            assertTrue(
                                "高亮歌词对比度不足 style=$style mode=$themeMode dark=$isAppDark seed=$seed ratio=$lyricContrast",
                                lyricContrast >= 3.8f
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun `extractCoverMeshColorsFromPixels handles vivid gradient and monochrome pixels safely`() {
        val w = 24
        val h = 24
        val coralPixels = IntArray(w * h) { idx ->
            val x = idx % w
            if (x < w / 2) 0xFFFF5E5B.toInt() else 0xFF00C4A7.toInt()
        }
        val vividPalette = extractCoverMeshColorsFromPixels(coralPixels, w, h)
        assertNotNull(vividPalette)
        assertTrue(vividPalette!!.dominantAccent.alpha == 1f)
        assertTrue(vividPalette.secondaryAccent.alpha == 1f)
        assertTrue(vividPalette.tertiaryAccent.alpha == 1f)

        val grayPixels = IntArray(w * h) { 0xFF808080.toInt() }
        val grayPalette = extractCoverMeshColorsFromPixels(grayPixels, w, h)
        assertNotNull(grayPalette)
    }

    @Test
    fun `BreezeWidgetConfig sanitizes alpha bounds and parses legacy and invalid enum names safely`() {
        assertEquals(BreezeWidgetConfig.MIN_BG_ALPHA, BreezeWidgetConfig(backgroundAlpha = 0.05f).sanitizedBackgroundAlpha, 1e-4f)
        assertEquals(BreezeWidgetConfig.MAX_BG_ALPHA, BreezeWidgetConfig(backgroundAlpha = 2.5f).sanitizedBackgroundAlpha, 1e-4f)
        // Wave 5 精简为 A (LIQUID_EDITORIAL 默认) 与 C (WATERCOLOR_GALLERY) 两套差异化风格，并完整兼容旧版持久化枚举
        assertEquals(2, BreezeWidgetStyle.entries.size)
        assertEquals(BreezeWidgetStyle.LIQUID_EDITORIAL, BreezeWidgetStyle.fromPersistedName("UNKNOWN_STYLE"))
        assertEquals(BreezeWidgetStyle.LIQUID_EDITORIAL, BreezeWidgetStyle.fromPersistedName("VINYL_SLEEVE"))
        assertEquals(BreezeWidgetStyle.LIQUID_EDITORIAL, BreezeWidgetStyle.fromPersistedName("AURORA_COVER"))
        assertEquals(BreezeWidgetStyle.WATERCOLOR_GALLERY, BreezeWidgetStyle.fromPersistedName("WATERCOLOR_STACK"))
        assertEquals(BreezeWidgetStyle.WATERCOLOR_GALLERY, BreezeWidgetStyle.fromPersistedName("WATERCOLOR_GALLERY"))
        assertEquals(BreezeWidgetThemeMode.FOLLOW_APP, BreezeWidgetThemeMode.fromPersistedName(null))

        // 验证修复存量 Bug：浅色主题下 LIQUID_EDITORIAL 不再被强锁为 isDarkSurface = true
        val lightEditorial = resolveBreezeWidgetPalette(
            config = BreezeWidgetConfig(style = BreezeWidgetStyle.LIQUID_EDITORIAL, themeMode = BreezeWidgetThemeMode.FOLLOW_APP),
            isAppDark = false
        )
        assertFalse("液态杂志在浅色模式下应输出清透浅雾底而非强锁暗底", lightEditorial.isDarkSurface)
    }

    @Test
    fun `BreezeWidgetPlaybackSnapshot maps song quality badge and idle state cleanly`() {
        val idle = BreezeWidgetPlaybackSnapshot.fromSong(null)
        assertFalse(idle.hasActiveSong)
        assertEquals(BreezeWidgetPlaybackSnapshot.DEFAULT_IDLE_TITLE, idle.title)

        val hiResSong = Song(
            id = "s_hires",
            title = "Foggy Moon",
            artist = "She Her Her Hers",
            coverUrl = "https://imgessl.kugou.com/stdmusic/400/test.jpg",
            durationMs = 240_000L,
            isHiRes = true
        )
        val snap = BreezeWidgetPlaybackSnapshot.fromSong(
            song = hiResSong,
            nextSong1 = hiResSong.copy(id = "s_next1", coverUrl = "https://imgessl.kugou.com/1.jpg"),
            nextSong2 = hiResSong.copy(id = "s_next2", coverUrl = "https://imgessl.kugou.com/2.jpg"),
            isPlaying = true,
            isFavorite = true,
            positionMs = 120_000L
        )
        assertTrue(snap.hasActiveSong)
        assertEquals("Hi-Res", snap.qualityBadge)
        assertEquals(0.5f, snap.progressFraction, 1e-4f)
        assertEquals("https://imgessl.kugou.com/1.jpg", snap.nextCoverUrl1)
        assertEquals("https://imgessl.kugou.com/2.jpg", snap.nextCoverUrl2)

        val darkPalette = resolveBreezeWidgetPalette(BreezeWidgetConfig(), isAppDark = true)
        val (_, hiResFg) = resolveQualityBadgeColorPair("Hi-Res", darkPalette)
        assertTrue(hiResFg.red > 0.7f)
    }

    @Test
    fun `Manifest registers all four widget providers securely and legacy branding is removed`() {
        val root = resolveProjectRoot()
        val manifest = File(root, "app/src/main/AndroidManifest.xml").readModuleSourceText(Charsets.UTF_8)
        assertTrue("必须保留 ConceptMusicWidgetProvider 保障旧版本小组件原地兼容升级", manifest.contains("""android:name=".service.ConceptMusicWidgetProvider""""))
        assertTrue(manifest.contains("""android:name=".widget.BreezeCompactWidgetProvider""""))
        assertTrue(manifest.contains("""android:name=".widget.BreezeSquareWidgetProvider""""))
        assertTrue(manifest.contains("""android:name=".widget.BreezeStageWidgetProvider""""))

        // 自定义小组件播控 Action 严禁以隐式 Intent Filter 暴露在 Manifest 中
        assertFalse(manifest.contains(BreezeWidgetActions.ACTION_TOGGLE_PLAY))
        assertFalse(manifest.contains(BreezeWidgetActions.ACTION_TOGGLE_FAVORITE))
        assertFalse(manifest.contains(BreezeWidgetActions.ACTION_CYCLE_PLAY_MODE))

        // 验证旧版硬编码品牌文案与 SVIP 黄色徽标已彻底清除
        val layout4x2 = File(root, "app/src/main/res/layout/widget_concept_music.xml").readModuleSourceText(Charsets.UTF_8)
        assertFalse(layout4x2.contains("ConceptMusic 酷狗概念版"))
        assertFalse(layout4x2.contains("SVIP 已守护"))
        assertFalse(layout4x2.contains("android:drawable/ic_media_play"))

        // 验证四个新旧小组件常量门面 100% 向后兼容
        assertEquals(BreezeWidgetActions.ACTION_TOGGLE_PLAY, ConceptMusicWidgetUpdater.ACTION_WIDGET_TOGGLE_PLAY)
        assertEquals(BreezeWidgetActions.ACTION_NEXT, ConceptMusicWidgetUpdater.ACTION_WIDGET_NEXT)
        assertEquals(BreezeWidgetActions.ACTION_PREV, ConceptMusicWidgetUpdater.ACTION_WIDGET_PREV)
        assertEquals(BreezeWidgetActions.ACTION_TOGGLE_FAVORITE, ConceptMusicWidgetUpdater.ACTION_WIDGET_TOGGLE_FAVORITE)
        assertEquals(BreezeWidgetActions.ACTION_CYCLE_PLAY_MODE, ConceptMusicWidgetUpdater.ACTION_WIDGET_CYCLE_PLAY_MODE)
    }

    @Test
    fun `resolveWidgetBackgroundSpec keeps plump modern rounded corners and preserves host aspect ratio`() {
        for (size in BreezeWidgetSizeClass.entries) {
            val spec = resolveWidgetBackgroundSpec(size)
            assertTrue("画布宽应合理 size=$size", spec.widthPx in 80..520)
            assertTrue("画布高应合理 size=$size", spec.heightPx in 56..520)
            val minEdge = minOf(spec.widthPx, spec.heightPx).toFloat()
            val ratio = spec.cornerRadiusPx / minEdge
            if (size == BreezeWidgetSizeClass.CAPSULE_4X1) {
                assertEquals(28f, spec.cornerRadiusDp, 0.01f)
                assertTrue("4x1 应呈现饱满胶囊大圆角 ratio=$ratio", ratio in 0.35f..0.49f)
            } else {
                assertTrue("卡片圆角应圆润饱满在 26dp..28dp 之间 dp=${spec.cornerRadiusDp}", spec.cornerRadiusDp in 26f..28f)
                assertTrue("卡片圆角占比应合理饱满 size=$size ratio=$ratio", ratio in 0.08f..0.25f)
            }
        }

        // 传入桌面网格实际宽高时应按真实宽高比生成画布，避免 fitXY 拉伸圆角畸变
        val wide4x2 = resolveWidgetBackgroundSpec(BreezeWidgetSizeClass.CARD_4X2, hostWidthDp = 360, hostHeightDp = 150)
        val aspect = wide4x2.widthPx.toFloat() / wide4x2.heightPx.toFloat()
        assertEquals(2.4f, aspect, 0.08f)

        assertEquals("00:00", formatWidgetDuration(-100L))
        assertEquals("00:00", formatWidgetDuration(0L))
        assertEquals("01:34", formatWidgetDuration(94_000L))
        assertEquals("04:06", formatWidgetDuration(246_000L))
    }

    @Test
    fun `all widget layouts remove linear progress bars and button frames with plump rounded design`() {
        val root = resolveProjectRoot()
        val stageXml = File(root, "app/src/main/res/layout/widget_breeze_stage.xml").readModuleSourceText(Charsets.UTF_8)
        assertTrue(stageXml.contains("widget_song_album"))
        assertTrue(stageXml.contains("widget_lyric_flipper"))
        assertTrue(stageXml.contains("widget_lyric_roll_in"))
        assertTrue(stageXml.contains("widget_lyric_roll_out"))
        assertTrue(stageXml.contains("widget_lyric_accent_bar_0"))
        assertTrue(stageXml.contains("widget_lyric_accent_bar_1"))
        assertTrue(stageXml.contains("widget_lyric_line_0"))
        assertTrue(stageXml.contains("widget_lyric_line_1"))
        assertTrue(stageXml.contains("""android:maxLines="2""""))

        // 全部规格均彻底移除卡顿条形进度条与时间轴，2×2 新增右上角纯粹无框红心
        val allLayouts = listOf(
            "app/src/main/res/layout/widget_concept_music.xml",
            "app/src/main/res/layout/widget_breeze_compact.xml",
            "app/src/main/res/layout/widget_breeze_square.xml",
            "app/src/main/res/layout/widget_breeze_stage.xml",
            "app/src/car/res/layout/widget_concept_music.xml"
        )
        allLayouts.forEach { path ->
            val xml = File(root, path).readModuleSourceText(Charsets.UTF_8)
            assertFalse("$path 不得残留条形进度条", xml.contains("widget_progress_image"))
            assertFalse("$path 不得残留进度行", xml.contains("widget_progress_row"))
            assertFalse("$path 不得残留时间轴", xml.contains("widget_time_current"))
        }
        val squareXml = File(root, "app/src/main/res/layout/widget_breeze_square.xml").readModuleSourceText(Charsets.UTF_8)
        assertTrue("2×2 方卡应提供无框纯红心收藏按钮", squareXml.contains("widget_btn_favorite"))

        // 收藏/上一首/下一首/模式预览矢量图标均采用纯粹无框图标（去除圆形底衬）
        listOf(
            "app/src/main/res/drawable/ic_widget_heart_preview.xml",
            "app/src/main/res/drawable/ic_widget_prev_preview.xml",
            "app/src/main/res/drawable/ic_widget_next_preview.xml",
            "app/src/main/res/drawable/ic_widget_mode_preview.xml"
        ).forEach { path ->
            val xml = File(root, path).readModuleSourceText(Charsets.UTF_8)
            assertFalse("$path 不得包含圆形按钮框底衬", xml.contains("M18,18m-16,0"))
        }

        val rendererCode = File(root, "app/src/main/java/com/concept/music/widget/BreezeWidgetRenderer.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("离屏渲染引擎不得残留旧版条形进度条绘制函数", rendererCode.contains("fun renderProgressBar("))
        assertFalse("辅助控钮不得绘制圆形按钮框", rendererCode.contains("withSubtleCircleBg"))

        assertTrue(File(root, "app/src/main/res/anim/widget_lyric_roll_in.xml").exists())
        assertTrue(File(root, "app/src/main/res/anim/widget_lyric_roll_out.xml").exists())

        val cardBgXml = File(root, "app/src/main/res/drawable/bg_widget_concept.xml").readModuleSourceText(Charsets.UTF_8)
        val capsuleBgXml = File(root, "app/src/main/res/drawable/bg_widget_capsule_preview.xml").readModuleSourceText(Charsets.UTF_8)
        assertTrue("4x2/2x2/4x4 预览圆角应升级为圆润饱满 26dp", cardBgXml.contains("""android:radius="26dp""""))
        assertTrue("4x1 预览圆角应升级为饱满胶囊 28dp", capsuleBgXml.contains("""android:radius="28dp""""))

        // 验证四规格均同时声明静态 previewImage WebP 与零卡顿 previewLayout（兼容 ColorOS/MIUI/OriginOS 插件页）
        val providerChecks = listOf(
            Triple("app/src/main/res/xml/concept_music_widget_info.xml", "preview_widget_4x2", "widget_preview_4x2"),
            Triple("app/src/main/res/xml/breeze_widget_compact_info.xml", "preview_widget_4x1", "widget_preview_4x1"),
            Triple("app/src/main/res/xml/breeze_widget_square_info.xml", "preview_widget_2x2", "widget_preview_2x2"),
            Triple("app/src/main/res/xml/breeze_widget_stage_info.xml", "preview_widget_4x4", "widget_preview_4x4")
        )
        providerChecks.forEach { (infoPath, previewImg, previewLayout) ->
            val xml = File(root, infoPath).readModuleSourceText(Charsets.UTF_8)
            assertTrue("$infoPath 必须声明 android:previewImage", xml.contains("""android:previewImage="@drawable/$previewImg""""))
            assertTrue("$infoPath 必须声明轻量 android:previewLayout", xml.contains("""android:previewLayout="@layout/$previewLayout""""))
            assertTrue("缺少静态预览 WebP 资源 $previewImg", File(root, "app/src/main/res/drawable-nodpi/$previewImg.webp").exists())
            assertTrue("缺少极简预览布局 $previewLayout", File(root, "app/src/main/res/layout/$previewLayout.xml").exists())
        }
    }

    @Test
    fun `OEM widget pin adapter detects major ROMs and widget deep link preserves singleTask back stack`() {
        assertEquals(WidgetHostRom.COLOR_OS, BreezeWidgetPinAdapter.detectWidgetHostRom("OPPO", "OPPO", oplusProp = "V15.0"))
        assertEquals(WidgetHostRom.COLOR_OS, BreezeWidgetPinAdapter.detectWidgetHostRom("OnePlus", "OnePlus"))
        assertEquals(WidgetHostRom.COLOR_OS, BreezeWidgetPinAdapter.detectWidgetHostRom("realme", "realme"))
        assertEquals(WidgetHostRom.HYPER_OS_MIUI, BreezeWidgetPinAdapter.detectWidgetHostRom("Xiaomi", "Redmi", miuiProp = "V816"))
        assertEquals(WidgetHostRom.ORIGIN_OS, BreezeWidgetPinAdapter.detectWidgetHostRom("vivo", "iQOO", vivoProp = "5.0"))
        assertEquals(WidgetHostRom.HARMONY_EMUI, BreezeWidgetPinAdapter.detectWidgetHostRom("HUAWEI", "HUAWEI", harmonyProp = "4.2.0"))
        assertEquals(WidgetHostRom.MAGIC_OS, BreezeWidgetPinAdapter.detectWidgetHostRom("HONOR", "HONOR", magicProp = "8.0"))
        assertEquals(WidgetHostRom.ONE_UI, BreezeWidgetPinAdapter.detectWidgetHostRom("samsung", "samsung"))
        assertEquals(WidgetHostRom.FLYME, BreezeWidgetPinAdapter.detectWidgetHostRom("meizu", "meizu", flymeProp = "Flyme 11"))
        assertEquals(WidgetHostRom.AOSP_OTHER, BreezeWidgetPinAdapter.detectWidgetHostRom("Google", "google"))

        for (rom in WidgetHostRom.entries) {
            val guidance = BreezeWidgetPinAdapter.buildOemPinGuidance(rom, BreezeWidgetSizeClass.STAGE_4X4)
            assertTrue(guidance.title.isNotBlank())
            assertTrue(guidance.manualSteps.size >= 4)
            assertTrue("返回桌面后应附带一键提示语 rom=$rom", guidance.desktopToastHint.isNotBlank())
        }

        val colorOsGuidance = BreezeWidgetPinAdapter.buildOemPinGuidance(WidgetHostRom.COLOR_OS, BreezeWidgetSizeClass.CARD_4X2)
        assertTrue("ColorOS 权限说明应匹配真实选项「使用时允许」", colorOsGuidance.permissionTip.contains("使用时允许"))
        assertFalse("ColorOS 权限说明不应误导用户寻找不存在的「始终允许」", colorOsGuidance.permissionTip.contains("始终允许"))
        assertTrue("ColorOS 指引应提示检查「锁定桌面布局」", colorOsGuidance.permissionTip.contains("锁定桌面布局"))

        val root = resolveProjectRoot()
        val manifest = File(root, "app/src/main/AndroidManifest.xml").readModuleSourceText(Charsets.UTF_8)
        assertTrue("MainActivity 应声明 singleTask 防止后台点组件返回直退桌面", manifest.contains("""android:launchMode="singleTask""""))
        assertTrue("Manifest 应声明 INSTALL_SHORTCUT 权限以便国产桌面展示并放行桌面快捷方式开关", manifest.contains("com.android.launcher.permission.INSTALL_SHORTCUT"))

        val pinAdapterCode = File(root, "app/src/main/java/com/concept/music/widget/BreezeWidgetPinAdapter.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("回调 PendingIntent 应使用显式 Component + FLAG_MUTABLE 保留 EXTRA_APPWIDGET_ID", pinAdapterCode.contains("PendingIntent.FLAG_MUTABLE"))
        assertTrue("回调 PendingIntent 必须显式绑定 packageName 与 256-bit 签名防 Android 14+ 隐式拦截", pinAdapterCode.contains("setPackage(appCtx.packageName)") && pinAdapterCode.contains("SecurityGuards.signInternalIntent"))
        assertTrue("ColorOS 权限跳转应使用实测类名 com.oplusos.securitypermission.permission.PermissionGroupsActivity", pinAdapterCode.contains("com.oplusos.securitypermission.permission.PermissionGroupsActivity"))
        assertTrue("ColorOS 旧版权限跳转应包含 safecenter 兜底", pinAdapterCode.contains("com.coloros.safecenter.permission.singlepage.PermissionSinglePageActivity"))

        // 验证 ColorOS 快捷方式权限弱解析：仅明确匹配 pkg,0 判 DENIED，null/未知一律回退 UNKNOWN
        assertEquals(
            WidgetPinPermissionState.DENIED,
            BreezeWidgetPinAdapter.parseColorOsShortcutSettingValue("com.foo.bar,1/com.concept.music,0", "com.concept.music")
        )
        assertEquals(
            WidgetPinPermissionState.GRANTED,
            BreezeWidgetPinAdapter.parseColorOsShortcutSettingValue("com.concept.music,1", "com.concept.music")
        )
        assertEquals(
            WidgetPinPermissionState.UNKNOWN,
            BreezeWidgetPinAdapter.parseColorOsShortcutSettingValue(null, "com.concept.music")
        )

        val widgetManagerCode = File(root, "app/src/main/java/com/concept/music/widget/BreezeWidgetManager.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("一键添加默认应传 previewRemoteViews = null 避免 ColorOS 桌面因 Binder 载荷过载丢弃弹窗", widgetManagerCode.contains("previewRemoteViews = null"))
        assertFalse("一键添加不应向 EXTRA_APPWIDGET_PREVIEW 传入含多张大 Bitmap 的动态预览", widgetManagerCode.contains("buildPinPreview("))
        assertTrue("应基于活跃 Widget ID 集合差值而非单靠总数判定落地", widgetManagerCode.contains("snapshotActiveWidgetIds"))

        val studioCode = File(root, "app/src/main/java/com/concept/music/ui/settings/SettingsWidgetStudioSection.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("小组件工坊应联合 LocalWindowInfo 焦点信号避免误判系统半透明弹窗", studioCode.contains("LocalWindowInfo"))
        assertFalse("不得在超时等待中自动并发二次 requestPinAppWidget 避免抢焦或双次闪烁", studioCode.contains("canAutoEscalateMinimal"))

        val builderCode = File(root, "app/src/main/java/com/concept/music/widget/BreezeWidgetRemoteViewsBuilder.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("singleTask 下点击小组件跳转不应附带 Intent.FLAG_ACTIVITY_CLEAR_TOP", builderCode.contains("Intent.FLAG_ACTIVITY_CLEAR_TOP"))
        assertTrue("应绑定 android.R.id.background 以启用 Android 12+ Morph 展开动画", builderCode.contains("android.R.id.background"))
        assertTrue("Android 12+ 渲染应启用系统硬件 Outline 裁切防双圆角", builderCode.contains("clipToSystemOutline = useSystemOutlineClip"))

        val mainActivityCode = File(root, "app/src/main/java/com/concept/music/MainActivity.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("MainActivity 应在根级提升播放页 BackHandler 并托管内部返回拦截", mainActivityCode.contains("useHoistedBackHandler = true"))
        assertTrue("MainActivity 应支持桌面长按编辑小组件直达工坊", mainActivityCode.contains("openWidgetStudioRequestFlow"))

        val settingsScreenCode = File(root, "app/src/main/java/com/concept/music/ui/settings/SettingsScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("桌面小组件应作为独立 SettingsCategory.WIDGETS 分类", settingsScreenCode.contains("SettingsCategory.WIDGETS"))
        assertTrue("桌面长按编辑小组件应直达独立 WIDGETS 分类", settingsScreenCode.contains("activeCategoryName = SettingsCategory.WIDGETS.name"))
        assertFalse("外观页不应再依赖硬编码滚动下标跳转小组件", settingsScreenCode.contains("scrollToWidgetStudioTick"))
    }

    @Test
    fun `Android 12+ system rounded corners, maxResize bounds, and reconfigurable widget editor are configured`() {
        val root = resolveProjectRoot()

        val dimensV31 = File(root, "app/src/main/res/values-v31/dimens.xml").readModuleSourceText(Charsets.UTF_8)
        assertTrue(dimensV31.contains("@android:dimen/system_app_widget_background_radius"))
        assertTrue(dimensV31.contains("@android:dimen/system_app_widget_inner_radius"))

        val layoutPaths = listOf(
            "app/src/main/res/layout/widget_concept_music.xml",
            "app/src/main/res/layout/widget_breeze_compact.xml",
            "app/src/main/res/layout/widget_breeze_square.xml",
            "app/src/main/res/layout/widget_breeze_stage.xml",
            "app/src/car/res/layout/widget_concept_music.xml"
        )
        layoutPaths.forEach { path ->
            val xml = File(root, path).readModuleSourceText(Charsets.UTF_8)
            assertTrue("$path 根布局必须声明 @android:id/background", xml.contains("""android:id="@android:id/background""""))
            assertTrue("$path 根布局必须开启 hardware clipToOutline", xml.contains("""android:clipToOutline="true""""))
        }

        val infoPaths = listOf(
            "app/src/main/res/xml/concept_music_widget_info.xml",
            "app/src/main/res/xml/breeze_widget_compact_info.xml",
            "app/src/main/res/xml/breeze_widget_square_info.xml",
            "app/src/main/res/xml/breeze_widget_stage_info.xml"
        )
        infoPaths.forEach { path ->
            val xml = File(root, path).readModuleSourceText(Charsets.UTF_8)
            assertTrue("$path 必须声明 maxResizeWidth", xml.contains("android:maxResizeWidth="))
            assertTrue("$path 必须声明 maxResizeHeight", xml.contains("android:maxResizeHeight="))
            assertTrue("$path 必须声明 reconfigurable|configuration_optional", xml.contains("""android:widgetFeatures="reconfigurable|configuration_optional""""))
            assertTrue("$path 必须绑定 BreezeWidgetConfigureActivity", xml.contains("""android:configure="com.concept.music.widget.BreezeWidgetConfigureActivity""""))
            // 严禁对未过审独立开源包盲目注入商业商店白名单厂商私有标记
            assertFalse(xml.contains("miuiWidget"))
            assertFalse(xml.contains("vivo_widget"))
        }

        val manifest = File(root, "app/src/main/AndroidManifest.xml").readModuleSourceText(Charsets.UTF_8)
        assertTrue(manifest.contains("""android:name=".widget.BreezeWidgetConfigureActivity""""))
        assertTrue(manifest.contains("android.appwidget.action.APPWIDGET_CONFIGURE"))
        assertFalse("独立开源 APK 不得盲目声明 miuiWidget", manifest.contains("miuiWidget"))
        assertFalse("独立开源 APK 不得盲目声明 vivo_widget", manifest.contains("vivo_widget"))

        // 验证 4 套预览布局也统一接入系统圆角容器，提升系统组件选择器一致性
        listOf(
            "app/src/main/res/layout/widget_preview_4x2.xml",
            "app/src/main/res/layout/widget_preview_4x1.xml",
            "app/src/main/res/layout/widget_preview_2x2.xml",
            "app/src/main/res/layout/widget_preview_4x4.xml"
        ).forEach { path ->
            val xml = File(root, path).readModuleSourceText(Charsets.UTF_8)
            assertTrue("$path 预览根布局应声明 @android:id/background", xml.contains("""android:id="@android:id/background""""))
            assertTrue("$path 预览根布局应开启 clipToOutline", xml.contains("""android:clipToOutline="true""""))
        }

        // 验证 Binder IPC 背景分辨率红线与 OPTION_APPWIDGET_SIZES 精确尺寸解析
        assertTrue(BreezeWidgetRemoteViewsBuilder.DEFAULT_SYSTEM_OUTLINE_MAX_BG_EDGE_PX in 160..220)
        assertTrue(BreezeWidgetRemoteViewsBuilder.DEFAULT_LEGACY_MAX_BG_EDGE_PX in 260..340)
        val builderCode = File(root, "app/src/main/java/com/concept/music/widget/BreezeWidgetRemoteViewsBuilder.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("应优先读取 API 31+ OPTION_APPWIDGET_SIZES 精确网格尺寸", builderCode.contains("OPTION_APPWIDGET_SIZES"))

        val v2Layouts = listOf(
            "app/src/main/res/layout/widget_v2_editorial_2x2.xml",
            "app/src/main/res/layout/widget_v2_editorial_4x2.xml",
            "app/src/main/res/layout/widget_v2_editorial_4x4.xml",
            "app/src/main/res/layout/widget_v2_watercolor_2x2.xml",
            "app/src/main/res/layout/widget_v2_watercolor_4x2.xml",
            "app/src/main/res/layout/widget_v2_watercolor_4x4.xml",
            "app/src/main/res/layout/widget_v2_compact_4x1.xml"
        )
        v2Layouts.forEach { path ->
            val xml = File(root, path).readModuleSourceText(Charsets.UTF_8)
            assertTrue("$path 根布局必须声明 @android:id/background", xml.contains("""android:id="@android:id/background""""))
            assertTrue("$path 根布局必须开启 clipToOutline", xml.contains("""android:clipToOutline="true""""))
            assertTrue("$path 控钮应具备原生水波纹反馈", xml.contains("selectableItemBackgroundBorderless"))
            assertFalse("$path 不得残留条形进度条", xml.contains("widget_progress_image"))
        }

        // 车机 flavor 4×2 布局 11 个必需 ID 物理隔离守护
        val carXml = File(root, "app/src/car/res/layout/widget_concept_music.xml").readModuleSourceText(Charsets.UTF_8)
        listOf(
            "@android:id/background",
            "widget_bg_image",
            "widget_artwork_stage",
            "widget_song_title",
            "widget_quality_badge_img",
            "widget_song_artist",
            "widget_lyric_line",
            "widget_btn_favorite",
            "widget_btn_prev",
            "widget_btn_play",
            "widget_btn_next"
        ).forEach { idName ->
            assertTrue("车机 4×2 布局缺失必需 ID: $idName", carXml.contains(idName))
        }

        // 验证 FOLLOW_SYSTEM 主题跟随系统深浅色而非锁死 App 主题
        val sysLightOverAppDark = resolveBreezeWidgetPalette(
            config = BreezeWidgetConfig(style = BreezeWidgetStyle.LIQUID_EDITORIAL, themeMode = BreezeWidgetThemeMode.FOLLOW_SYSTEM),
            isAppDark = true,
            isSystemDark = false
        )
        val sysDarkOverAppLight = resolveBreezeWidgetPalette(
            config = BreezeWidgetConfig(style = BreezeWidgetStyle.LIQUID_EDITORIAL, themeMode = BreezeWidgetThemeMode.FOLLOW_SYSTEM),
            isAppDark = false,
            isSystemDark = true
        )
        assertFalse("FOLLOW_SYSTEM 在浅色系统下应输出浅色卡片", sysLightOverAppDark.isDarkSurface)
        assertTrue("FOLLOW_SYSTEM 在深色系统下应输出深色卡片", sysDarkOverAppLight.isDarkSurface)

        // 验证 Android 15+ setWidgetPreview 限频与去重门控
        assertTrue(BreezeWidgetPreviewPublisher.shouldPublishPreview(nowMs = 1_000L, lastPushMs = 0L, minCooldownMs = 60_000L, newSignature = "s1", lastSignature = null))
        assertFalse(BreezeWidgetPreviewPublisher.shouldPublishPreview(nowMs = 120_000L, lastPushMs = 1_000L, minCooldownMs = 60_000L, newSignature = "s1", lastSignature = "s1"))
        assertFalse(BreezeWidgetPreviewPublisher.shouldPublishPreview(nowMs = 30_000L, lastPushMs = 1_000L, minCooldownMs = 60_000L, newSignature = "s2", lastSignature = "s1"))
        assertTrue(BreezeWidgetPreviewPublisher.shouldPublishPreview(nowMs = 90_000L, lastPushMs = 1_000L, minCooldownMs = 60_000L, newSignature = "s2", lastSignature = "s1"))
    }
}
