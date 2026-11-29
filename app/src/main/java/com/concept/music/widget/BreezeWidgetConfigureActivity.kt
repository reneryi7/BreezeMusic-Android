package com.concept.music.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import com.concept.music.BuildConfig
import com.concept.music.MainActivity
import com.concept.music.util.SecurityGuards

/**
 * 标准 Android 桌面小组件重配入口（搭配 widgetFeatures="reconfigurable|configuration_optional"）：
 * - Android 12+ 首次添加小组件时零打扰直接落地桌面；
 * - 用户在 ColorOS / One UI / Pixel / HyperOS 桌面长按已放置的小组件点击「设置/编辑」时，
 *   自动回传 RESULT_OK 并直达微风音乐「设置 → 外观与播放样式 → 桌面小组件工坊」且预选对应尺寸。
 */
class BreezeWidgetConfigureActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val appWidgetId = intent?.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            val resultIntent = Intent().apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            }
            setResult(RESULT_OK, resultIntent)
        } else {
            setResult(RESULT_OK)
        }

        val targetSizeClass = resolveSizeClassForWidgetId(appWidgetId)
        BreezeWidgetManager.requestRefreshAll(applicationContext)

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            action = BreezeWidgetActions.ACTION_OPEN_WIDGET_STUDIO
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (!BuildConfig.IS_CAR_FLAVOR) {
                putExtra(BreezeWidgetActions.EXTRA_OPEN_WIDGET_STUDIO, true)
                targetSizeClass?.let { putExtra(BreezeWidgetActions.EXTRA_WIDGET_STUDIO_SIZE_CLASS, it.name) }
            }
            SecurityGuards.signInternalIntent(applicationContext, this)
        }
        runCatching { startActivity(launchIntent) }
        finish()
    }

    private fun resolveSizeClassForWidgetId(appWidgetId: Int): BreezeWidgetSizeClass? {
        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return null
        val providerName = runCatching {
            AppWidgetManager.getInstance(applicationContext)
                .getAppWidgetInfo(appWidgetId)
                ?.provider
                ?.className
        }.getOrNull() ?: return null
        return BreezeWidgetManager.providerSpecs.firstOrNull { (_, cls) ->
            cls.name == providerName
        }?.first
    }
}
