package com.concept.music.ui.theme

import android.os.Build
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * 动态刷新率投票协调器（适配 LTPO 可变刷新率、Android 15/16 dVRR 与非 ARR 120Hz 面板）：
 * - API 35+ (Android 15/16)：将显式刷新率票（如 `120f`）直接绑定到实际绘制的 `AndroidComposeView`
 *   （而非不向子 View 传播且 100ms 即失效的 `DecorView`），绘制期间通过异步 `SurfaceControl.Transaction`
 *   零 `requestLayout()` / 零 WMS IPC 跳过 `FrameRateCategoryRate {normal=60, high=90}` 封顶稳锁满帧 120Hz，
 *   界面真正静止停止重绘后由 `ViewRootImpl` 自动在 100ms 清除、750ms 置 `NO_PREFERENCE` 放行硬件 LTPO 省电；
 * - 窗口级 `preferredRefreshRate`：前台活跃期稳定保持最高刷新率（仅在长时 12s 完全无交互且无连续动效租约、
 *   退后台、失焦或开启系统省电模式时才释放），彻底消除 `ACTION_DOWN` 同步 `DecorView.requestLayout()` 与
 *   1.8s 短定时器造成的离散模式反复切档及首滑 60Hz 爬坡掉帧；
 * - 同时向迷你条 / 首页 FM 黑胶暴露轻量活跃交互窗口判定 `isInActiveInteractionWindow()`，
 *   让滚动/切页/触控期保持同屏一致 120Hz 节拍、静置期自动平滑切回 30fps 低唤醒。
 */
object DisplayRefreshRateVoting {
    const val INTERACTION_HOLD_MS: Long = 1_800L
    const val WINDOW_IDLE_RELEASE_MS: Long = 12_000L

    /** Android 15+ `View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT` 精确值 (`Float.NaN`) */
    const val VIEW_FRAME_RATE_CATEGORY_DEFAULT: Float = Float.NaN

    private val continuousMotionLeaseCount = AtomicInteger(0)
    private val activeInteractionUntilUptimeMs = AtomicLong(0L)

    @Volatile
    private var activeComposeViewRef: WeakReference<View> = WeakReference(null)

    @Volatile
    private var cachedPeakRefreshRateHz: Float = 0f

    @Volatile
    internal var onMotionLeaseEdgeChanged: ((hasActiveLease: Boolean) -> Unit)? = null

    @Volatile
    internal var onTransientMotionPulse: ((holdMs: Long) -> Unit)? = null

    private val setRequestedFrameRateMethod: Method? by lazy {
        if (Build.VERSION.SDK_INT >= 35) {
            runCatching {
                View::class.java.getMethod("setRequestedFrameRate", Float::class.javaPrimitiveType)
            }.getOrNull()
        } else {
            null
        }
    }

    fun currentLeaseCount(): Int = continuousMotionLeaseCount.get()

    fun hasActiveContinuousMotionLease(): Boolean = continuousMotionLeaseCount.get() > 0

    fun currentPeakRefreshRateHz(): Float = cachedPeakRefreshRateHz

    /**
     * 注册真正承载 Compose 绘制的 `AndroidComposeView` (`LocalView.current`)：
     * Android 15/16 官方 ARR 规范中 `ViewGroup.setRequestedFrameRate()` 不会向下传播到子 View，
     * 因此必须对注册的 `AndroidComposeView` 直接执行 120f 激活与 `Float.NaN` 空闲释放，才能真正放行 LTPO 省电。
     */
    fun registerActiveComposeView(view: View?) {
        activeComposeViewRef = WeakReference(view)
    }

    fun activeComposeView(): View? = activeComposeViewRef.get()

    internal fun updatePeakRefreshRateHz(rateHz: Float) {
        if (rateHz >= 60f) {
            cachedPeakRefreshRateHz = rateHz
        }
    }

    fun markActiveInteractionWindow(holdMs: Long = INTERACTION_HOLD_MS) {
        val now = runCatching { android.os.SystemClock.uptimeMillis() }.getOrElse { System.nanoTime() / 1_000_000L }
        val until = now + holdMs.coerceIn(300L, 4_000L)
        activeInteractionUntilUptimeMs.updateAndGet { prev -> if (until > prev) until else prev }
    }

    fun isInActiveInteractionWindow(): Boolean {
        if (continuousMotionLeaseCount.get() > 0) return true
        val until = activeInteractionUntilUptimeMs.get()
        if (until <= 0L) return false
        val now = runCatching { android.os.SystemClock.uptimeMillis() }.getOrElse { System.nanoTime() / 1_000_000L }
        return now < until
    }

    fun acquireContinuousMotionLease() {
        if (continuousMotionLeaseCount.incrementAndGet() == 1) {
            onMotionLeaseEdgeChanged?.invoke(true)
        }
    }

    fun releaseContinuousMotionLease() {
        val previous = continuousMotionLeaseCount.getAndUpdate { cur -> if (cur > 0) cur - 1 else 0 }
        if (previous == 1) {
            onMotionLeaseEdgeChanged?.invoke(false)
        }
    }

    fun pulseTransientMotion(holdMs: Long = INTERACTION_HOLD_MS) {
        val clamped = holdMs.coerceIn(300L, 4_000L)
        markActiveInteractionWindow(clamped)
        onTransientMotionPulse?.invoke(clamped)
    }

    /**
     * 纯函数判定当前是否应当向系统投出最高刷新率票（供 JVM 单元测试直接覆盖）：
     * - 系统省电模式下始终放行降频；
     * - 手指按下、交互保持窗口未过期、或存在任意活跃连续动效租约时保持满帧 120Hz/144Hz。
     */
    internal fun shouldVoteHighRefreshRate(
        isPointerDown: Boolean,
        hasInteractionBoost: Boolean,
        continuousMotionLeases: Int,
        isPowerSaveMode: Boolean
    ): Boolean {
        if (isPowerSaveMode) return false
        return isPointerDown || hasInteractionBoost || continuousMotionLeases > 0
    }

    /**
     * API 31+ (Android 12–16) LTPO / ARR 面板避免硬锁 `preferredDisplayModeId`（仅使用 `preferredRefreshRate`
     * 实现 SurfaceFlinger 无缝变频，防止模式切换引起 1 帧闪烁/伽马跳变）；
     * API 26–30 老机型在活跃态仍附带 `bestModeId` 以确保传统高刷屏锁满帧。
     */
    internal fun resolveWindowRefreshParams(
        wantHighRefresh: Boolean,
        bestModeId: Int,
        bestRefreshRate: Float,
        sdkInt: Int
    ): Pair<Int, Float> {
        if (!wantHighRefresh || bestRefreshRate < 60f) {
            return 0 to 0f
        }
        val modeId = if (sdkInt < 31) bestModeId else 0
        return modeId to bestRefreshRate
    }

    /**
     * 计算 Android 15+ (API 35+) `View.setRequestedFrameRate(float)` 的正确参数：
     * - 高刷启用且面板支持 >= 60Hz：投出显式物理刷新率（如 `120f`），直接绕过 `FrameRateCategoryRate.high = 90.0` 封顶；
     * - 省电模式或无需高刷时：必须传入 `Float.NaN` (`REQUESTED_FRAME_RATE_CATEGORY_DEFAULT`)，
     *   严禁传入非法 `0f`（AOSP `View.java:34620` 会跳过数值分支并错误落入 `NO_PREFERENCE`）。
     */
    internal fun resolveViewRequestedFrameRate(
        enableHighRefresh: Boolean,
        bestRefreshRate: Float
    ): Float {
        return if (enableHighRefresh && bestRefreshRate >= 60f) {
            bestRefreshRate
        } else {
            VIEW_FRAME_RATE_CATEGORY_DEFAULT
        }
    }

    /**
     * 将显式刷新率投票应用到真正执行重绘的 View（`AndroidComposeView`），
     * 底层走异步 `SurfaceControl.Transaction`，0 `requestLayout()` 且静止 100ms/750ms 后自动释放。
     */
    fun applyViewRequestedFrameRate(view: View?, targetFrameRate: Float) {
        if (view == null || Build.VERSION.SDK_INT < 35) return
        val method = setRequestedFrameRateMethod ?: return
        runCatching {
            method.invoke(view, targetFrameRate)
        }
    }

    internal fun resetForTest() {
        continuousMotionLeaseCount.set(0)
        activeInteractionUntilUptimeMs.set(0L)
        activeComposeViewRef = WeakReference(null)
        cachedPeakRefreshRateHz = 0f
        onMotionLeaseEdgeChanged = null
        onTransientMotionPulse = null
    }
}

/**
 * 声明式连续动效高刷租约：仅在 [active] 为 `true`、未开启减弱动效且未处于系统省电模式时持有满帧租约，
 * 暂停、遮挡或退出组合时自动释放，允许 LTPO 面板回落省电刷新率。
 */
@Composable
fun KeepHighRefreshRateWhile(active: Boolean) {
    val reducedMotion = LocalReducedMotionEnabled.current
    // 系统省电态由 MainActivity.applyDynamicRefreshRateVote 统一拦截（退出省电态后仍可无缝恢复 120Hz）
    val shouldHold = active && !reducedMotion
    DisposableEffect(shouldHold) {
        if (shouldHold) {
            DisplayRefreshRateVoting.acquireContinuousMotionLease()
            onDispose { DisplayRefreshRateVoting.releaseContinuousMotionLease() }
        } else {
            onDispose { }
        }
    }
}
