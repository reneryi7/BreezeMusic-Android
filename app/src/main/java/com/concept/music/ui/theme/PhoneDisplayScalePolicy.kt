package com.concept.music.ui.theme

import android.content.Context
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.WindowManager
import com.concept.music.BuildConfig
import kotlin.math.roundToInt

/**
 * 手机版全站黄金设计宽缩放策略（仅在 `phone` 构建变体生效，`tablet` / `car` 变体完全旁路）：
 * - 以 OPPO Find X6 最佳观感比例（1240px @ 476dpi ≈ 416.8dp）为基准，统一将手机版物理短边映射为 `416dp` 逻辑宽，
 *   并锁定 `fontScale = 1.0f`；
 * - 无论用户系统设置处于「默认缩放」「小一档缩放」或「大字号」，手机版全站（含主页面、播放页、全部 21 处独立 Dialog/Popup、
 *   横屏播放页与 WindowInsets）均保持完全一致的黄金排版比例，杜绝挤压、截断与封面/按钮重叠。
 */
data class PhoneTargetDisplayMetrics(
    val shouldOverride: Boolean,
    val shortEdgePx: Int,
    val targetDensityDpi: Int,
    val effectiveDensity: Float,
    val targetFontScale: Float
)

object PhoneDisplayScalePolicy {
    const val PHONE_DESIGN_SHORT_EDGE_DP: Float = 416f
    const val LOCKED_PHONE_FONT_SCALE: Float = 1.0f

    internal var isPhoneFlavorOverrideForTest: Boolean? = null

    fun isPhoneFlavor(): Boolean {
        return isPhoneFlavorOverrideForTest ?: (!BuildConfig.IS_TABLET_FLAVOR && !BuildConfig.IS_CAR_FLAVOR)
    }

    /**
     * 纯计算函数（便于单元测试验证各机型分辨率、横竖屏与三端变体策略）：
     * 始终按物理短边像素除以 416dp 计算目标 densityDpi，确保手机竖屏与横屏播放页密度完全恒定。
     */
    fun computeTargetMetrics(
        widthPx: Int,
        heightPx: Int,
        currentDensity: Float,
        currentFontScale: Float,
        isPhoneFlavor: Boolean = this.isPhoneFlavor()
    ): PhoneTargetDisplayMetrics {
        val safeCurDensity = currentDensity.takeIf { it.isFinite() && it > 0.5f } ?: 3.0f
        val safeCurDpi = (safeCurDensity * 160f).roundToInt().coerceAtLeast(160)
        val shortEdgePx = minOf(widthPx, heightPx)
        if (!isPhoneFlavor || shortEdgePx < 320) {
            return PhoneTargetDisplayMetrics(
                shouldOverride = false,
                shortEdgePx = shortEdgePx.coerceAtLeast(0),
                targetDensityDpi = safeCurDpi,
                effectiveDensity = safeCurDensity,
                targetFontScale = currentFontScale.takeIf { it.isFinite() && it > 0.5f } ?: 1.0f
            )
        }
        val rawDensity = (shortEdgePx.toFloat() / PHONE_DESIGN_SHORT_EDGE_DP).coerceIn(1.5f, 5.0f)
        val targetDpi = (rawDensity * 160f).roundToInt().coerceIn(240, 800)
        val alignedDensity = targetDpi / 160f
        return PhoneTargetDisplayMetrics(
            shouldOverride = true,
            shortEdgePx = shortEdgePx,
            targetDensityDpi = targetDpi,
            effectiveDensity = alignedDensity,
            targetFontScale = LOCKED_PHONE_FONT_SCALE
        )
    }

    /**
     * 获取当前设备真实物理屏宽高（像素），优先读取 Display.mode 物理分辨率与 maximumWindowMetrics，
     * 避免分屏/小窗或旋转过渡期误用临时窗口尺寸导致密度漂移。
     */
    fun resolvePhysicalDisplaySizePx(context: Context): Pair<Int, Int> {
        runCatching {
            val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
            val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
            val mode = display?.mode
            if (mode != null && mode.physicalWidth >= 320 && mode.physicalHeight >= 320) {
                return mode.physicalWidth to mode.physicalHeight
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                val bounds = wm?.maximumWindowMetrics?.bounds
                if (bounds != null && bounds.width() >= 320 && bounds.height() >= 320) {
                    return bounds.width() to bounds.height()
                }
            }
        }
        val metrics = context.resources.displayMetrics
        return metrics.widthPixels to metrics.heightPixels
    }

    fun resolveForContext(context: Context): PhoneTargetDisplayMetrics {
        if (!isPhoneFlavor()) {
            val dm = context.resources.displayMetrics
            return computeTargetMetrics(
                widthPx = dm.widthPixels,
                heightPx = dm.heightPixels,
                currentDensity = dm.density,
                currentFontScale = context.resources.configuration.fontScale,
                isPhoneFlavor = false
            )
        }
        val (wPx, hPx) = resolvePhysicalDisplaySizePx(context)
        val dm = context.resources.displayMetrics
        return computeTargetMetrics(
            widthPx = wPx,
            heightPx = hPx,
            currentDensity = dm.density,
            currentFontScale = context.resources.configuration.fontScale,
            isPhoneFlavor = true
        )
    }

    /**
     * 构造覆写目标 densityDpi / fontScale / screenWidthDp / screenHeightDp 的 Configuration 副本。
     */
    fun buildNormalizedConfiguration(
        baseConfig: Configuration,
        target: PhoneTargetDisplayMetrics,
        windowWidthPx: Int,
        windowHeightPx: Int
    ): Configuration {
        val out = Configuration(baseConfig)
        if (!target.shouldOverride) return out
        out.densityDpi = target.targetDensityDpi
        out.fontScale = target.targetFontScale
        val d = target.effectiveDensity.coerceAtLeast(1f)
        if (windowWidthPx >= 320 && windowHeightPx >= 320) {
            val wDp = (windowWidthPx / d).roundToInt().coerceAtLeast(320)
            val hDp = (windowHeightPx / d).roundToInt().coerceAtLeast(320)
            out.screenWidthDp = wDp
            out.screenHeightDp = hDp
            out.smallestScreenWidthDp = minOf(wDp, hDp)
        }
        return out
    }

    /**
     * 在 `MainActivity.attachBaseContext` 中调用：在 Framework 层统一锁死手机版缩放基准，
     * 使所有 Compose 界面、21 处独立 Dialog/AlertDialog/Popup 与 WindowInsets 原生共享同一套 416dp 坐标系。
     */
    fun wrapPhoneActivityContext(base: Context): Context {
        if (!isPhoneFlavor()) return base
        val target = resolveForContext(base)
        if (!target.shouldOverride) return base
        val dm = base.resources.displayMetrics
        val normalized = buildNormalizedConfiguration(
            baseConfig = base.resources.configuration,
            target = target,
            windowWidthPx = dm.widthPixels,
            windowHeightPx = dm.heightPixels
        )
        return base.createConfigurationContext(normalized)
    }

    /**
     * 在 `MainActivity.onConfigurationChanged` 或 `onCreate` 中同步更新当前 Activity 的 Resources/DisplayMetrics，
     * 防止系统设置实时切换「显示大小」时（因 Manifest 声明了 `configChanges="...|density"`）覆盖已锁定的 416dp 比例。
     */
    @Suppress("DEPRECATION")
    fun enforceOnActivityResources(context: Context, incomingConfig: Configuration? = null): Configuration {
        val baseCfg = incomingConfig ?: context.resources.configuration
        if (!isPhoneFlavor()) return baseCfg
        val target = resolveForContext(context)
        if (!target.shouldOverride) return baseCfg
        val dm = context.resources.displayMetrics
        val (physW, physH) = resolvePhysicalDisplaySizePx(context)
        val isLandscape = baseCfg.orientation == Configuration.ORIENTATION_LANDSCAPE || dm.widthPixels > dm.heightPixels
        val curW = dm.widthPixels.takeIf { it >= 320 } ?: if (isLandscape) maxOf(physW, physH) else minOf(physW, physH)
        val curH = dm.heightPixels.takeIf { it >= 320 } ?: if (isLandscape) minOf(physW, physH) else maxOf(physW, physH)
        val normalized = buildNormalizedConfiguration(
            baseConfig = baseCfg,
            target = target,
            windowWidthPx = curW,
            windowHeightPx = curH
        )
        runCatching {
            dm.density = target.effectiveDensity
            dm.scaledDensity = target.effectiveDensity * target.targetFontScale
            dm.densityDpi = target.targetDensityDpi
            context.resources.configuration.setTo(normalized)
            context.resources.updateConfiguration(normalized, dm)
        }
        return normalized
    }
}
