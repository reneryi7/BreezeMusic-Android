package com.concept.music.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import java.util.concurrent.atomic.AtomicInteger

/**
 * 动态刷新率投票协调器（适配 LTPO 可变刷新率与 Android 15+ ARR）：
 * - 触摸 / 滚动 / 惯性滑行 / 页面与弹窗转场（由 `MainActivity` 持有 1.8s 交互窗口）期间保持屏幕最高刷新率（120Hz/144Hz）；
 * - 连续动效期（如全屏播放页播放中黑胶/棱镜光晕/逐字卡拉 OK 扫光、车机高帧座舱动效）通过引用计数租约维持满帧；
 * - 完全静止、暂停播放或开启系统省电模式后自动释放窗口高刷投票（`preferredRefreshRate = 0f` / API 35+ `setRequestedFrameRate(0f)`），
 *   放行硬件 LTPO 与系统 ARR 平滑降频至 1/10/24/30/60Hz，零闪烁且交互动效 100% 满帧不变。
 */
object DisplayRefreshRateVoting {
    const val INTERACTION_HOLD_MS: Long = 1_800L

    private val continuousMotionLeaseCount = AtomicInteger(0)

    @Volatile
    internal var onMotionLeaseEdgeChanged: ((hasActiveLease: Boolean) -> Unit)? = null

    @Volatile
    internal var onTransientMotionPulse: ((holdMs: Long) -> Unit)? = null

    fun currentLeaseCount(): Int = continuousMotionLeaseCount.get()

    fun hasActiveContinuousMotionLease(): Boolean = continuousMotionLeaseCount.get() > 0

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
        onTransientMotionPulse?.invoke(holdMs.coerceIn(300L, 4_000L))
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

    internal fun resetForTest() {
        continuousMotionLeaseCount.set(0)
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
