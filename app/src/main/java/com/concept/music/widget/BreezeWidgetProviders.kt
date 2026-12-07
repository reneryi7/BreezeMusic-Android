package com.concept.music.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import com.concept.music.util.SecurityGuards
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 微风音乐四尺寸桌面小组件统一安全基类：
 * - 仅对外开放系统 APPWIDGET_UPDATE；
 * - 全部自定义控制指令严格经由 SecurityGuards 256-bit 私有能力令牌验权，阻断外部应用伪造广播；
 * - onUpdate / onAppWidgetOptionsChanged 接入 goAsync() + 超时保护协程，避免冷启或系统冻结中断离屏渲染推送。
 */
abstract class BaseBreezeWidgetProvider(
    private val sizeClass: BreezeWidgetSizeClass
) : AppWidgetProvider() {

    private companion object {
        private const val ASYNC_UPDATE_TIMEOUT_MS = 8_000L
    }

    private fun launchWithAsyncGuard(block: suspend () -> Unit) {
        val pendingResult = runCatching { goAsync() }.getOrNull()
        val launched = runCatching {
            BreezeWidgetManager.launchInWidgetScope {
                try {
                    withTimeoutOrNull(ASYNC_UPDATE_TIMEOUT_MS) {
                        block()
                    }
                } finally {
                    if (pendingResult != null) {
                        runCatching { pendingResult.finish() }
                    }
                }
            }
        }.isSuccess
        if (!launched && pendingResult != null) {
            runCatching { pendingResult.finish() }
        }
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        BreezeWidgetManager.onProviderWidgetsUpdated(context, sizeClass)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        BreezeWidgetManager.onWidgetsDeleted(context, appWidgetIds)
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        BreezeWidgetManager.onProviderDisabled(sizeClass)
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        val appCtx = context.applicationContext
        val providerClass = this::class.java
        val idsCopy = appWidgetIds.copyOf()
        launchWithAsyncGuard {
            BreezeWidgetManager.onProviderWidgetsUpdated(appCtx, sizeClass)
            BreezeWidgetManager.updateProviderNow(
                context = appCtx,
                sizeClass = sizeClass,
                providerClass = providerClass,
                appWidgetIds = idsCopy
            )
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        val appCtx = context.applicationContext
        val providerClass = this::class.java
        val optionsCopy = runCatching { Bundle(newOptions) }.getOrDefault(newOptions)
        launchWithAsyncGuard {
            BreezeWidgetManager.updateSingleNow(
                context = appCtx,
                sizeClass = sizeClass,
                providerClass = providerClass,
                appWidgetId = appWidgetId,
                options = optionsCopy
            )
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        runCatching {
            super.onReceive(context, intent)
            val action = intent.action ?: return
            when (action) {
                BreezeWidgetActions.ACTION_WIDGET_PINNED -> {
                    if (SecurityGuards.verifyInternalIntent(context, intent)) {
                        val pinnedId = intent.getIntExtra(
                            AppWidgetManager.EXTRA_APPWIDGET_ID,
                            AppWidgetManager.INVALID_APPWIDGET_ID
                        )
                        BreezeWidgetManager.onWidgetPinnedConfirmed(context, sizeClass, pinnedId)
                    }
                }
                BreezeWidgetActions.ACTION_TOGGLE_FAVORITE,
                BreezeWidgetActions.ACTION_CYCLE_PLAY_MODE -> {
                    if (SecurityGuards.verifyInternalIntent(context, intent)) {
                        if (BreezeWidgetManager.needsBackgroundAsyncDispatch(action)) {
                            val appCtx = context.applicationContext
                            launchWithAsyncGuard {
                                BreezeWidgetManager.dispatchLightweightCommandNow(appCtx, action)
                            }
                        } else {
                            BreezeWidgetManager.dispatchCommand(context, action)
                        }
                    }
                }
                BreezeWidgetActions.ACTION_TOGGLE_PLAY,
                BreezeWidgetActions.ACTION_NEXT,
                BreezeWidgetActions.ACTION_PREV -> {
                    if (SecurityGuards.verifyInternalIntent(context, intent)) {
                        BreezeWidgetManager.dispatchCommand(context, action)
                    }
                }
            }
        }
    }
}

/** 4×1 灵动胶囊条桌面小组件（MiniPlayer 同源极简风） */
class BreezeCompactWidgetProvider : BaseBreezeWidgetProvider(BreezeWidgetSizeClass.CAPSULE_4X1)

/** 2×2 精致方卡桌面小组件 */
class BreezeSquareWidgetProvider : BaseBreezeWidgetProvider(BreezeWidgetSizeClass.SQUARE_2X2)

/** 4×4 大屏与平板沉浸歌词舞台桌面小组件 */
class BreezeStageWidgetProvider : BaseBreezeWidgetProvider(BreezeWidgetSizeClass.STAGE_4X4)
