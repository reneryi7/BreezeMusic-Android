package com.concept.music.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.widget.RemoteViews
import java.lang.reflect.Method

/**
 * Android 15+ (API 35/36) 系统组件选择器动态预览推送器（Generated Previews）：
 * - 在保持 compileSdk = 34 开箱编译零侵入的前提下，对运行在 Android 15 / 16（含 ColorOS 15/16、One UI 7/8、Pixel）
 *   的设备通过公开 SDK 方法 `AppWidgetManager.setWidgetPreview(ComponentName, Int, RemoteViews)` 同步当前自定义风格；
 * - 严格遵守系统「约 2 次/小时/Provider」限频策略，避免高频切歌触发限流，仅在用户调整小组件工坊外观或首次初始化时低频更新；
 * - 任意低版本系统或不支持的桌面自动无害短路，零异常风险。
 */
internal object BreezeWidgetPreviewPublisher {

    private const val PREFS_NAME = "breeze_widget_generated_preview_quota_v1"
    private const val MIN_INTERVAL_PASSIVE_MS = 35L * 60L * 1000L // 35 分钟（稳守 2 次/小时上限）
    private const val MIN_INTERVAL_USER_EDIT_MS = 12L * 60L * 1000L // 用户主动改皮肤时最小冷却 12 分钟
    private const val KEY_LAST_SIGNATURE_PREFIX = "last_sig_"
    private const val KEY_LAST_PUSH_MS_PREFIX = "last_push_ms_"

    private val setWidgetPreviewMethod: Method? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        if (!isSupportedOnDevice()) return@lazy null
        runCatching {
            AppWidgetManager::class.java.getMethod(
                "setWidgetPreview",
                ComponentName::class.java,
                Int::class.javaPrimitiveType,
                RemoteViews::class.java
            )
        }.getOrNull()
    }

    fun isSupportedOnDevice(): Boolean = Build.VERSION.SDK_INT >= 35

    fun publishIfEligible(
        context: Context,
        config: BreezeWidgetConfig,
        snapshot: BreezeWidgetPlaybackSnapshot,
        isAppDark: Boolean,
        isSystemDark: Boolean,
        artwork: WidgetLoadedArtwork,
        userInitiated: Boolean
    ): Int {
        if (!isSupportedOnDevice()) return 0
        val appCtx = context.applicationContext
        val manager = runCatching { AppWidgetManager.getInstance(appCtx) }.getOrNull() ?: return 0
        val setPreviewMethod = setWidgetPreviewMethod ?: return 0

        val sp = runCatching { appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }.getOrNull()
        val nowMs = System.currentTimeMillis()
        val minCooldownMs = if (userInitiated) MIN_INTERVAL_USER_EDIT_MS else MIN_INTERVAL_PASSIVE_MS
        val styleSignature = buildPreviewSignature(config, isAppDark, isSystemDark)

        // 修复存量 Bug：无活跃曲目且无真实封面时，跳过 setWidgetPreview 推送，避免用简陋双音符占位图覆盖精制静态预览
        if (!snapshot.hasActiveSong && artwork.primaryCover == null) {
            return 0
        }
        val previewSnap = if (snapshot.hasActiveSong) {
            snapshot
        } else {
            BreezeWidgetPlaybackSnapshot(
                songId = "breeze_picker_preview",
                title = "Foggy Moon",
                artist = "She Her Her Hers",
                album = "Still Dreaming",
                qualityBadge = "Hi-Res",
                isPlaying = true,
                isFavorite = true,
                prevLyric = "海面微光轻轻拍打夜色海岸",
                currentLyric = "在微风里听见无损原声的层次",
                nextLyric = "每一帧流光都与旋律同频呼吸",
                lyricTranslation = "Hear the lossless breeze along the shore",
                positionMs = 94_000L,
                durationMs = 246_000L
            )
        }

        val palette = resolveBreezeWidgetPalette(
            config = config,
            isAppDark = isAppDark,
            isSystemDark = isSystemDark,
            coverSeedColor = artwork.extractedPalette?.dominantAccent,
            coverSecondaryColor = artwork.extractedPalette?.secondaryAccent,
            coverTertiaryColor = artwork.extractedPalette?.tertiaryAccent
        )

        var publishedCount = 0
        BreezeWidgetManager.providerSpecs.forEach { (sizeClass, providerClass) ->
            val keySuffix = sizeClass.name
            val lastPushMs = sp?.getLong("$KEY_LAST_PUSH_MS_PREFIX$keySuffix", 0L) ?: 0L
            val lastSig = sp?.getString("$KEY_LAST_SIGNATURE_PREFIX$keySuffix", null)
            val shouldPush = shouldPublishPreview(
                nowMs = nowMs,
                lastPushMs = lastPushMs,
                minCooldownMs = minCooldownMs,
                newSignature = styleSignature,
                lastSignature = lastSig
            )
            if (!shouldPush) return@forEach

            val previewViews = runCatching {
                BreezeWidgetRemoteViewsBuilder.build(
                    context = appCtx,
                    sizeClass = sizeClass,
                    providerClass = providerClass,
                    appWidgetId = 0,
                    config = config,
                    snapshot = previewSnap,
                    palette = palette,
                    artwork = artwork,
                    widgetOptions = null,
                    stageLyricSlotIndex = 0,
                    maxBgEdgeOverridePx = 180,
                    forSystemPreview = true
                )
            }.getOrNull() ?: return@forEach

            val accepted = runCatching {
                val component = ComponentName(appCtx, providerClass)
                val result = setPreviewMethod.invoke(
                    manager,
                    component,
                    AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN,
                    previewViews
                )
                result == true
            }.getOrDefault(false)

            if (accepted) {
                publishedCount += 1
                sp?.edit()
                    ?.putLong("$KEY_LAST_PUSH_MS_PREFIX$keySuffix", nowMs)
                    ?.putString("$KEY_LAST_SIGNATURE_PREFIX$keySuffix", styleSignature)
                    ?.apply()
            }
        }
        return publishedCount
    }

    internal fun buildPreviewSignature(
        config: BreezeWidgetConfig,
        isAppDark: Boolean,
        isSystemDark: Boolean
    ): String {
        val alphaBucket = (config.sanitizedBackgroundAlpha * 20f).toInt()
        return "${config.style.name}|${config.themeMode.name}|$isAppDark|$isSystemDark|$alphaBucket|${config.showLyric}|${config.showQualityBadge}|${config.showProgressBar}|${config.dynamicCoverColor}"
    }

    internal fun shouldPublishPreview(
        nowMs: Long,
        lastPushMs: Long,
        minCooldownMs: Long,
        newSignature: String,
        lastSignature: String?
    ): Boolean {
        if (lastPushMs <= 0L || lastSignature == null) return true
        if (newSignature == lastSignature) return false
        return (nowMs - lastPushMs) >= minCooldownMs
    }
}
