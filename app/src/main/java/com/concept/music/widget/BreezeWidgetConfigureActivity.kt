package com.concept.music.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import com.concept.music.BuildConfig
import com.concept.music.MainActivity
import com.concept.music.util.SecurityGuards

/**
 * 标准 Android 桌面小组件重配入口（搭配 widgetFeatures="reconfigurable|configuration_optional"）：
 * - 入口首行立即设置 RESULT_CANCELED，仅在 appWidgetId 合法时回传 RESULT_OK 与 EXTRA_APPWIDGET_ID；
 * - Android 8–11（API 26–30）不支持 configuration_optional：首次添加时直接回传 RESULT_OK、触发组件刷新并静默 finish()，
 *   实现零打扰落地桌面，仅在后续桌面长按重配时拉起微风音乐小组件工坊；
 * - Android 12+（API 31+）首次添加零打扰直接落地桌面，长按已放置的小组件点击「设置/编辑」时直达工坊并预选对应尺寸。
 */
class BreezeWidgetConfigureActivity : Activity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(com.concept.music.util.AppLanguageManager.wrapActivityBaseContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 严格遵循 Android AppWidget 配置契约：未确认合法 appWidgetId 前默认取消，避免异常拉起回传非法 RESULT_OK
        setResult(RESULT_CANCELED)

        val appWidgetId = intent?.getIntExtra(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        val resultIntent = Intent().apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
        }
        setResult(RESULT_OK, resultIntent)

        val appCtx = applicationContext
        val targetSizeClass = resolveSizeClassForWidgetId(appWidgetId)
        if (targetSizeClass != null) {
            BreezeWidgetManager.requestUpdateSingle(
                context = appCtx,
                sizeClass = targetSizeClass,
                providerClass = BreezeWidgetManager.providerClassFor(targetSizeClass),
                appWidgetId = appWidgetId
            )
        } else {
            BreezeWidgetManager.requestRefreshAll(appCtx)
        }

        val alreadyConfigured = markAndCheckWasConfigured(appCtx, appWidgetId)
        if (shouldSkipLaunchingMainOnFirstConfigure(Build.VERSION.SDK_INT, alreadyConfigured)) {
            finishSilently()
            return
        }

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            action = BreezeWidgetActions.ACTION_OPEN_WIDGET_STUDIO
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (!BuildConfig.IS_CAR_FLAVOR) {
                putExtra(BreezeWidgetActions.EXTRA_OPEN_WIDGET_STUDIO, true)
                targetSizeClass?.let { putExtra(BreezeWidgetActions.EXTRA_WIDGET_STUDIO_SIZE_CLASS, it.name) }
            }
            SecurityGuards.signInternalIntent(appCtx, this)
        }
        runCatching { startActivity(launchIntent) }
        finish()
    }

    private fun finishSilently() {
        finish()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            runCatching { overridePendingTransition(0, 0) }
        }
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

    companion object {
        private const val CONFIGURED_PREFS_NAME = "breeze_widget_configured_ids_v1"
        private const val KEY_CONFIGURED_IDS = "configured_widget_ids"
        private val prefsLock = Any()

        internal fun shouldSkipLaunchingMainOnFirstConfigure(
            sdkInt: Int,
            isAlreadyConfigured: Boolean
        ): Boolean = sdkInt < Build.VERSION_CODES.S && !isAlreadyConfigured

        private fun markAndCheckWasConfigured(context: Context, appWidgetId: Int): Boolean {
            val idStr = appWidgetId.toString()
            return synchronized(prefsLock) {
                runCatching {
                    val sp = context.applicationContext.getSharedPreferences(CONFIGURED_PREFS_NAME, Context.MODE_PRIVATE)
                    val existing = sp.getStringSet(KEY_CONFIGURED_IDS, emptySet()).orEmpty()
                    val wasConfigured = idStr in existing
                    if (!wasConfigured) {
                        val updated = LinkedHashSet(existing).apply { add(idStr) }
                        sp.edit().putStringSet(KEY_CONFIGURED_IDS, updated).apply()
                    }
                    wasConfigured
                }.getOrDefault(false)
            }
        }

        internal fun clearConfiguredWidgetIds(context: Context, appWidgetIds: IntArray) {
            if (appWidgetIds.isEmpty()) return
            synchronized(prefsLock) {
                runCatching {
                    val sp = context.applicationContext.getSharedPreferences(CONFIGURED_PREFS_NAME, Context.MODE_PRIVATE)
                    val existing = sp.getStringSet(KEY_CONFIGURED_IDS, null) ?: return@runCatching
                    val updated = LinkedHashSet(existing)
                    var changed = false
                    appWidgetIds.forEach { id ->
                        if (updated.remove(id.toString())) {
                            changed = true
                        }
                    }
                    if (changed) {
                        sp.edit().putStringSet(KEY_CONFIGURED_IDS, updated).apply()
                    }
                }
            }
        }
    }
}
