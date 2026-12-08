package com.concept.music.service

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.CornerPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.widget.Toast
import com.concept.music.data.model.LyricLine
import com.concept.music.ui.components.evaluateInterludeDotState
import com.concept.music.ui.lyric.LyricMotionEngine
import com.concept.music.ui.lyric.LyricMotionSpec
import com.concept.music.ui.viewmodel.PlayMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 全新重构的原生硬件加速系统级桌面歌词视图 (`NativeDesktopLyricView`)：
 * 1. 常驻态 0 背景框，仅渲染带柔光立体阴影的 KRC 逐字流光 + 弹性上浮歌词；
 * 2. 顶部预留恒定高度 `topHudHeightPx`，唤醒毛玻璃框时上方显现 7 个圆润饱满无框按钮，歌词垂直位置绝不下移；
 * 3. 歌词区域恒定保持 3 行高度空间，短句两行「插空居中」显示，长句自然折为三行；
 * 4. 点击设置按钮后，毛玻璃框底部通过属性动画平滑向下延伸，展示「歌词颜色」与「歌词字号」两项设置。
 */
internal class NativeDesktopLyricView(
    context: Context,
    private val onVerticalDragDelta: (dy: Float, isFinished: Boolean) -> Unit,
    private val onRequestWindowLayoutUpdate: () -> Unit
) : View(context) {
    private val d = resources.displayMetrics.density
    private val sp = resources.displayMetrics.scaledDensity
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var showHud = false
    private var showSettingsPanel = false

    // 平滑动画进度 (0f..1f)
    private var hudRevealProgress = 0f
    private var settingsExpandProgress = 0f

    private val frameTickRunnable = Runnable {
        if (isAttachedToWindow) {
            invalidate()
        }
    }

    private val hudAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 220L
        interpolator = DecelerateInterpolator()
        addUpdateListener { anim ->
            if (!isAttachedToWindow) return@addUpdateListener
            hudRevealProgress = anim.animatedValue as Float
            invalidate()
        }
    }

    private val settingsAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 260L
        interpolator = DecelerateInterpolator()
        addUpdateListener { anim ->
            if (!isAttachedToWindow) return@addUpdateListener
            settingsExpandProgress = anim.animatedValue as Float
            requestLayout()
            onRequestWindowLayoutUpdate()
            invalidate()
        }
    }

    private var downRawX = 0f
    private var downRawY = 0f
    private var lastRawY = 0f
    private var isDragging = false
    private var isDraggingFontSlider = false

    private val glassBasePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glassAccentPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glassRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * d
    }
    private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.7f * d
    }
    private val mainTextPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        isFakeBoldText = true
    }
    private val iconStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val iconFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        pathEffect = CornerPathEffect(2.6f * d)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xE6FFFFFF.toInt()
        textSize = 12f * sp
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val swatchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    // 预缓存毛玻璃 HUD 与逐字流光 LinearGradient + Matrix，消除 60fps 悬浮窗渲染每帧对象分配
    private var cachedGlassW = -1f
    private var cachedGlassBottom = -1f
    private var cachedGlassBaseAlphaTop = -1
    private var cachedGlassBaseShader: LinearGradient? = null

    private var cachedAccentLeft = -1f
    private var cachedAccentRight = -1f
    private var cachedAccentGlowAlpha = -1
    private var cachedAccentStartColor = 0
    private var cachedAccentEndColor = 0
    private var cachedGlassAccentShader: LinearGradient? = null

    private var cachedRimBottom = -1f
    private var cachedRimAlphaWhite = -1
    private var cachedRimStartColor = 0
    private var cachedGlassRimShader: LinearGradient? = null

    private val karaokeGradientPool = com.concept.music.ui.lyric.KaraokeGradientPool()
    private val desktopGlowTextPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        isFakeBoldText = true
        textAlign = Paint.Align.LEFT
    }

    // 播放页同款 420ms 句间平滑过渡、420ms 主题切色插值、指数时间追赶与 4.65 rad/s 间奏呼吸态
    private var lastSongIdForMotion: String? = null
    private var smoothedLivePosMs: Long = -1L
    private var lastDrawNanos: Long = 0L

    private var activeTransitionKey: String = ""
    private var activeTransitionLineIdx: Int = -1
    private var activeTransitionPlan: DesktopLyricLayoutPlan? = null
    private var prevTransitionPlan: DesktopLyricLayoutPlan? = null
    private var prevTransitionLineIdx: Int = -1
    private var lineTransitionStartMs: Long = 0L
    private var lineTransitionIsPromote: Boolean = false
    private var lineTransitionDirection: Int = 1 // +1 向上滑入（顺序下行），-1 向下滑入（回拖）

    private var colorAnimInitialized: Boolean = false
    private var colorAnimFromStart: Int = 0
    private var colorAnimFromEnd: Int = 0
    private var colorAnimTargetStart: Int = 0
    private var colorAnimTargetEnd: Int = 0
    private var colorAnimStartMs: Long = 0L

    private var interludeBreathPhaseRad: Double = 0.0
    private var interludeBreathAmp: Float = 0f
    private var cachedDotPrimary: Int = 0
    private var cachedDotSecondary: Int = 0
    private var cachedDotInactive: Int = 0
    private var cachedDotBodies: Array<LinearGradient>? = null
    private var cachedDotHalos: Array<RadialGradient>? = null
    private val dotBodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotShaderMatrix = Matrix()

    private var cachedReducedMotionCheckMs: Long = 0L
    private var cachedReducedMotion: Boolean = false

    private fun isReducedMotionEnabled(nowMs: Long): Boolean {
        if (nowMs - cachedReducedMotionCheckMs > 1_500L) {
            cachedReducedMotionCheckMs = nowMs
            cachedReducedMotion = runCatching {
                Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
            }.getOrDefault(false)
        }
        return cachedReducedMotion
    }

    // 预缓存 6 颗色球 LinearGradient，消除展开设置面板时每帧新建 6 个 Shader 对象
    private var cachedSwatchStartLeft = -1f
    private var cachedSwatchStep = -1f
    private var cachedSwatchRowCy = -1f
    private var cachedSwatchAlphaInt = -1
    private var cachedSwatchCoverHex = 0L
    private var cachedSwatchShaders: Array<LinearGradient?>? = null

    private fun scaleArgbAlpha(color: Int, factor: Float): Int {
        val baseA = (color ushr 24) and 0xFF
        val outA = (baseA * factor.coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
        return (outA shl 24) or (color and 0x00FFFFFF)
    }

    private fun ensureInterludeDotShaders(primary: Int, secondary: Int, inactive: Int) {
        if (cachedDotBodies != null &&
            cachedDotPrimary == primary &&
            cachedDotSecondary == secondary &&
            cachedDotInactive == inactive
        ) {
            return
        }
        cachedDotPrimary = primary
        cachedDotSecondary = secondary
        cachedDotInactive = inactive
        val stops = floatArrayOf(0.00f, 0.44f, 1.00f)
        val buckets = 16
        cachedDotBodies = Array(buckets + 1) { idx ->
            val mix = (idx / buckets.toFloat()) * 0.78f
            val crest = LyricMotionEngine.lerpArgb(primary, secondary, mix)
            LinearGradient(0f, 0f, 1f, 0f, intArrayOf(primary, crest, inactive), stops, Shader.TileMode.CLAMP)
        }
        cachedDotHalos = Array(5) { idx ->
            val mix = (idx / 4f) * 0.39f
            val haloC = LyricMotionEngine.lerpArgb(primary, secondary, mix)
            RadialGradient(
                0f, 0f, 1f,
                intArrayOf(
                    LyricMotionEngine.withAlphaArgb(haloC, 0.50f),
                    LyricMotionEngine.withAlphaArgb(primary, 0.20f),
                    0
                ),
                floatArrayOf(0.00f, 0.48f, 1.00f),
                Shader.TileMode.CLAMP
            )
        }
    }

    private val glassRect = RectF()
    private val tempRect = RectF()
    private val tempPath = Path()
    private class HitRegionSlot(
        val rect: RectF = RectF(),
        var action: Int = HIT_NONE,
        var colorScheme: DesktopLyricColorScheme? = null
    )

    companion object {
        private const val HIT_NONE = 0
        private const val HIT_LOCK = 1
        private const val HIT_PLAY_MODE = 2
        private const val HIT_PREV = 3
        private const val HIT_PLAY_PAUSE = 4
        private const val HIT_NEXT = 5
        private const val HIT_SETTINGS = 6
        private const val HIT_CLOSE = 7
        private const val HIT_COLOR_SCHEME = 8
        private const val HIT_FONT_MINUS = 9
        private const val HIT_FONT_PLUS = 10
    }

    private val hitRegionPool = Array(18) { HitRegionSlot() }
    private var hitRegionCount = 0
    private var fontSliderTrackRect = RectF()
    private var cachedFontSizeLabelInt: Int = -1
    private var cachedFontSizeLabelText: String = ""

    private fun recordHitRegion(
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        action: Int,
        colorScheme: DesktopLyricColorScheme? = null
    ) {
        if (hitRegionCount >= hitRegionPool.size) return
        val slot = hitRegionPool[hitRegionCount++]
        slot.rect.set(left, top, right, bottom)
        slot.action = action
        slot.colorScheme = colorScheme
    }

    private fun dispatchHitAction(slot: HitRegionSlot) {
        when (slot.action) {
            HIT_LOCK -> {
                setSettingsPanelVisible(false)
                setHudVisible(false)
                SystemLyricBridge.setFloatingCapsuleLocked(true)
                Toast.makeText(context, "桌面歌词已锁定，可在通知栏或流体云中解锁", Toast.LENGTH_SHORT).show()
            }
            HIT_PLAY_MODE -> {
                val callback = SystemLyricBridge.onCyclePlayModeCallback
                val effectiveMode = if (callback != null) {
                    val nextMode = when (SystemLyricBridge.playModeSnapshot) {
                        PlayMode.REPEAT_ALL -> PlayMode.REPEAT_ONE
                        PlayMode.REPEAT_ONE -> PlayMode.SHUFFLE
                        PlayMode.SHUFFLE -> PlayMode.REPEAT_ALL
                    }
                    SystemLyricBridge.playModeSnapshot = nextMode
                    callback.invoke()
                    nextMode
                } else {
                    PlaybackCoordinator.handleCyclePlayModeFromWidget(
                        context.applicationContext,
                        PlaybackService.activePlayerOrNull()
                    )
                    SystemLyricBridge.playModeSnapshot
                }
                val modeLabel = when (effectiveMode) {
                    PlayMode.REPEAT_ALL -> "列表循环"
                    PlayMode.REPEAT_ONE -> "单曲循环"
                    PlayMode.SHUFFLE -> "随机播放"
                }
                Toast.makeText(context, "播放顺序：$modeLabel", Toast.LENGTH_SHORT).show()
                invalidate()
            }
            HIT_PREV -> {
                val callback = SystemLyricBridge.onPreviousCallback
                if (callback != null) {
                    callback.invoke()
                } else {
                    PlaybackCoordinator.handleSkipToPrevious(
                        context.applicationContext,
                        PlaybackService.activePlayerOrNull()
                    )
                }
            }
            HIT_PLAY_PAUSE -> {
                val callback = SystemLyricBridge.onTogglePlayCallback
                if (callback != null) {
                    callback.invoke()
                } else {
                    val activePlayer = PlaybackService.activePlayerOrNull()
                    val handled = PlaybackCoordinator.handleTogglePlay(context.applicationContext, activePlayer)
                    if (handled && activePlayer != null && activePlayer.mediaItemCount > 0) {
                        SystemLyricBridge.isPlayingSnapshot = activePlayer.playWhenReady
                    }
                }
                invalidate()
            }
            HIT_NEXT -> {
                val callback = SystemLyricBridge.onNextCallback
                if (callback != null) {
                    callback.invoke()
                } else {
                    PlaybackCoordinator.handleSkipToNext(
                        context.applicationContext,
                        PlaybackService.activePlayerOrNull()
                    )
                }
            }
            HIT_SETTINGS -> setSettingsPanelVisible(!showSettingsPanel)
            HIT_CLOSE -> {
                setSettingsPanelVisible(false)
                setHudVisible(false)
                SystemLyricBridge.setFloatingCapsuleEnabled(false)
            }
            HIT_COLOR_SCHEME -> slot.colorScheme?.let { SystemLyricBridge.setDesktopColorScheme(it) }
            HIT_FONT_MINUS -> SystemLyricBridge.setDesktopFontSize(SystemLyricBridge.state.value.desktopFontSize - 1f)
            HIT_FONT_PLUS -> SystemLyricBridge.setDesktopFontSize(SystemLyricBridge.state.value.desktopFontSize + 1f)
        }
    }

    // 固定几何尺寸参数：顶部控制栏预留高度恒定不变，确保点击唤醒控件时歌词绝不下移
    private val topHudHeightPx: Float
        get() = 46f * d

    private val settingsPanelFullHeightPx: Float
        get() = 86f * d

    private fun singleRowSlotHeightPx(fontSizeSp: Float): Float {
        return (fontSizeSp * sp * 1.44f).coerceAtLeast(24f * d)
    }

    private fun fixedThreeLineZoneHeightPx(fontSizeSp: Float): Float {
        return singleRowSlotHeightPx(fontSizeSp) * 3f + 8f * d
    }

    fun collapseHudOnLock() {
        setSettingsPanelVisible(false)
        setHudVisible(false)
    }

    private fun setHudVisible(visible: Boolean) {
        if (showHud == visible) return
        showHud = visible
        if (!visible && showSettingsPanel) {
            setSettingsPanelVisible(false)
        }
        hudAnimator.cancel()
        hudAnimator.setFloatValues(hudRevealProgress, if (visible) 1f else 0f)
        hudAnimator.start()
    }

    private fun setSettingsPanelVisible(visible: Boolean) {
        if (showSettingsPanel == visible) return
        showSettingsPanel = visible
        settingsAnimator.cancel()
        settingsAnimator.setFloatValues(settingsExpandProgress, if (visible) 1f else 0f)
        settingsAnimator.start()
    }

    private var lastLayoutFontSize = -1f
    private var lastLayoutLocked: Boolean? = null

    fun onPlaybackUpdated() {
        if (!isAttachedToWindow) return
        val st = SystemLyricBridge.state.value
        if (st.desktopFontSize != lastLayoutFontSize || st.floatingCapsuleLocked != lastLayoutLocked) {
            lastLayoutFontSize = st.desktopFontSize
            lastLayoutLocked = st.floatingCapsuleLocked
            requestLayout()
            onRequestWindowLayoutUpdate()
        }
        postInvalidateOnAnimation()
    }

    internal fun cancelScheduledFrameTick() {
        removeCallbacks(frameTickRunnable)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(frameTickRunnable)
        hudAnimator.cancel()
        settingsAnimator.cancel()
        showHud = false
        showSettingsPanel = false
        hudRevealProgress = 0f
        settingsExpandProgress = 0f
        prevTransitionPlan = null
        activeTransitionPlan = null
        activeTransitionKey = ""
        smoothedLivePosMs = -1L
        lastDrawNanos = 0L
        interludeBreathAmp = 0f
        colorAnimInitialized = false
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val st = SystemLyricBridge.state.value
        val rawScreenW = resources.displayMetrics.widthPixels.coerceAtLeast((320 * d).roundToInt())
        val defaultW = if (com.concept.music.BuildConfig.IS_TABLET_FLAVOR) {
            (rawScreenW * 0.5f).roundToInt().coerceAtLeast((280 * d).roundToInt())
        } else {
            rawScreenW
        }
        val w = MeasureSpec.getSize(widthMeasureSpec).takeIf { it > 0 } ?: defaultW
        val lyricZoneH = fixedThreeLineZoneHeightPx(st.desktopFontSize)
        val extraSettingsH = if (st.floatingCapsuleLocked) 0f else (settingsPanelFullHeightPx * settingsExpandProgress)
        val totalH = (topHudHeightPx + lyricZoneH + extraSettingsH + 18f * d).roundToInt()
        setMeasuredDimension(w, totalH)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        hitRegionCount = 0
        fontSliderTrackRect.setEmpty()

        val nowMs = SystemClock.elapsedRealtime()
        val nowNanos = System.nanoTime()
        val dtSec = if (lastDrawNanos > 0L) {
            ((nowNanos - lastDrawNanos) / 1_000_000_000f).coerceIn(0.001f, 0.08f)
        } else 0.0083f
        lastDrawNanos = nowNanos
        val reducedMotion = isReducedMotionEnabled(nowMs)

        val st = SystemLyricBridge.state.value
        val scheme = st.desktopColorScheme
        val targetStartColor = st.effectivePlayedStartHex.toInt()
        val targetEndColor = st.effectivePlayedEndHex.toInt()
        if (!colorAnimInitialized || reducedMotion) {
            colorAnimInitialized = true
            colorAnimFromStart = targetStartColor
            colorAnimFromEnd = targetEndColor
            colorAnimTargetStart = targetStartColor
            colorAnimTargetEnd = targetEndColor
            colorAnimStartMs = 0L
        } else if (colorAnimTargetStart != targetStartColor || colorAnimTargetEnd != targetEndColor) {
            val prevT = if (colorAnimStartMs > 0L) {
                LyricMotionEngine.cubicBezierSmoothScroll(
                    (nowMs - colorAnimStartMs).toFloat() / LyricMotionEngine.COLOR_TRANSITION_DURATION_MS.toFloat()
                )
            } else 1f
            colorAnimFromStart = LyricMotionEngine.lerpArgb(colorAnimFromStart, colorAnimTargetStart, prevT)
            colorAnimFromEnd = LyricMotionEngine.lerpArgb(colorAnimFromEnd, colorAnimTargetEnd, prevT)
            colorAnimTargetStart = targetStartColor
            colorAnimTargetEnd = targetEndColor
            colorAnimStartMs = nowMs
        }
        val colorRawT = if (colorAnimStartMs > 0L && !reducedMotion) {
            ((nowMs - colorAnimStartMs).toFloat() / LyricMotionEngine.COLOR_TRANSITION_DURATION_MS.toFloat()).coerceIn(0f, 1f)
        } else 1f
        val isColorTransitioning = colorRawT < 0.999f
        val colorEased = LyricMotionEngine.cubicBezierSmoothScroll(colorRawT)
        val startColor = if (isColorTransitioning) {
            LyricMotionEngine.lerpArgb(colorAnimFromStart, colorAnimTargetStart, colorEased)
        } else targetStartColor
        val endColor = if (isColorTransitioning) {
            LyricMotionEngine.lerpArgb(colorAnimFromEnd, colorAnimTargetEnd, colorEased)
        } else targetEndColor
        if (!isColorTransitioning) {
            colorAnimFromStart = targetStartColor
            colorAnimFromEnd = targetEndColor
            colorAnimStartMs = 0L
        }
        val unplayedAlphaInt = (LyricMotionEngine.DESKTOP_UNPLAYED_ALPHA * 255f).roundToInt().coerceIn(0, 255)
        val unplayedColor = (scheme.unplayedHex.toInt() and 0x00FFFFFF) or (unplayedAlphaInt shl 24)
        val strokeColor = scheme.strokeHex.toInt()

        val w = width.toFloat()
        val sideMargin = 10f * d
        val lyricZoneTop = topHudHeightPx
        val singleSlotH = singleRowSlotHeightPx(st.desktopFontSize)
        val lyricZoneH = fixedThreeLineZoneHeightPx(st.desktopFontSize)
        val lyricZoneBottom = lyricZoneTop + lyricZoneH

        val effectiveHudAlpha = if (st.floatingCapsuleLocked) 0f else hudRevealProgress.coerceIn(0f, 1f)
        val currentSettingsH = if (st.floatingCapsuleLocked) 0f else (settingsPanelFullHeightPx * settingsExpandProgress)

        // 1. 仅在点击唤醒控制态时绘制通透毛玻璃背景框（常驻态 effectiveHudAlpha == 0f，完全无框纯歌词）
        if (effectiveHudAlpha > 0.01f) {
            val panelTop = 2f * d
            val panelBottom = lyricZoneBottom + currentSettingsH + 4f * d
            glassRect.set(sideMargin, panelTop, w - sideMargin, panelBottom)
            val cornerR = 24f * d

            val baseAlphaTop = (effectiveHudAlpha * 214).roundToInt().coerceIn(0, 255)
            val baseAlphaBot = (effectiveHudAlpha * 228).roundToInt().coerceIn(0, 255)
            if (cachedGlassBaseShader == null ||
                abs(cachedGlassW - w) > 0.5f ||
                abs(cachedGlassBottom - panelBottom) > 0.5f ||
                cachedGlassBaseAlphaTop != baseAlphaTop
            ) {
                cachedGlassW = w
                cachedGlassBottom = panelBottom
                cachedGlassBaseAlphaTop = baseAlphaTop
                cachedGlassBaseShader = LinearGradient(
                    0f, panelTop, 0f, panelBottom,
                    (baseAlphaTop shl 24) or 0x121B2E,
                    (baseAlphaBot shl 24) or 0x090E1A,
                    Shader.TileMode.CLAMP
                )
            }
            glassBasePaint.shader = cachedGlassBaseShader
            canvas.drawRoundRect(glassRect, cornerR, cornerR, glassBasePaint)

            // 顶部主题色柔光漫反射层，营造通透毛玻璃景深感
            val glowAlpha = (effectiveHudAlpha * 44).roundToInt().coerceIn(0, 255)
            if (cachedGlassAccentShader == null ||
                abs(cachedAccentLeft - glassRect.left) > 0.5f ||
                abs(cachedAccentRight - glassRect.right) > 0.5f ||
                cachedAccentGlowAlpha != glowAlpha ||
                cachedAccentStartColor != startColor ||
                cachedAccentEndColor != endColor
            ) {
                cachedAccentLeft = glassRect.left
                cachedAccentRight = glassRect.right
                cachedAccentGlowAlpha = glowAlpha
                cachedAccentStartColor = startColor
                cachedAccentEndColor = endColor
                cachedGlassAccentShader = LinearGradient(
                    glassRect.left, panelTop, glassRect.right, panelTop + topHudHeightPx * 1.6f,
                    intArrayOf(
                        (glowAlpha shl 24) or (startColor and 0x00FFFFFF),
                        (glowAlpha / 2 shl 24) or (endColor and 0x00FFFFFF),
                        0x00000000
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            glassAccentPaint.shader = cachedGlassAccentShader
            canvas.drawRoundRect(glassRect, cornerR, cornerR, glassAccentPaint)

            // 1px 细腻高光玻璃边缘
            val rimAlphaWhite = (effectiveHudAlpha * 56).roundToInt().coerceIn(0, 255)
            val rimAlphaAccent = (effectiveHudAlpha * 68).roundToInt().coerceIn(0, 255)
            if (cachedGlassRimShader == null ||
                abs(cachedRimBottom - panelBottom) > 0.5f ||
                cachedRimAlphaWhite != rimAlphaWhite ||
                cachedRimStartColor != startColor
            ) {
                cachedRimBottom = panelBottom
                cachedRimAlphaWhite = rimAlphaWhite
                cachedRimStartColor = startColor
                cachedGlassRimShader = LinearGradient(
                    glassRect.left, panelTop, glassRect.right, panelBottom,
                    (rimAlphaWhite shl 24) or 0xFFFFFF,
                    (rimAlphaAccent shl 24) or (startColor and 0x00FFFFFF),
                    Shader.TileMode.CLAMP
                )
            }
            glassRimPaint.shader = cachedGlassRimShader
            canvas.drawRoundRect(glassRect, cornerR, cornerR, glassRimPaint)

            // 顶部 7 个圆润饱满无框控件按钮（位于歌词正上方 0..lyricZoneTop，歌词本身绝不下移）
            drawTopPlumpControlBar(
                canvas = canvas,
                leftBound = glassRect.left,
                rightBound = glassRect.right,
                topY = panelTop,
                barHeight = topHudHeightPx - panelTop,
                alpha = effectiveHudAlpha,
                accentColor = startColor
            )

            // 顶栏与歌词区之间的极细柔光分割线
            dividerPaint.color = ((effectiveHudAlpha * 28).roundToInt() shl 24) or 0xFFFFFF
            canvas.drawLine(
                glassRect.left + 18f * d,
                lyricZoneTop,
                glassRect.right - 18f * d,
                lyricZoneTop,
                dividerPaint
            )
        }

        // 2. 零相位滞后高精度时间轴外推（直接对齐 SystemClock.elapsedRealtime()，仅抑制 <24ms 微小回退抖动，Seek/切歌即时对齐）
        val isPlayingNow = SystemLyricBridge.isPlayingSnapshot
        val basePos = SystemLyricBridge.currentPositionMsSnapshot
        val elapsed = if (isPlayingNow && SystemLyricBridge.lastPositionSyncRealtimeMs > 0L) {
            (nowMs - SystemLyricBridge.lastPositionSyncRealtimeMs).coerceIn(0L, 1_000L)
        } else 0L
        val rawLivePosMs = basePos + (elapsed * SystemLyricBridge.playbackSpeedSnapshot).toLong()
        val song = SystemLyricBridge.currentSongSnapshot
        val songId = song?.id
        val songChanged = songId != lastSongIdForMotion
        if (songChanged || !isPlayingNow || smoothedLivePosMs < 0L) {
            lastSongIdForMotion = songId
            smoothedLivePosMs = rawLivePosMs
        } else {
            val delta = rawLivePosMs - smoothedLivePosMs
            smoothedLivePosMs = if (delta in -24L..-1L) smoothedLivePosMs else rawLivePosMs
        }
        val livePosMs = smoothedLivePosMs.coerceAtLeast(0L)

        val lyricData = SystemLyricBridge.currentLyricSnapshot
        val lines = lyricData.lines
        // 直接基于 livePosMs 自算当前句索引，彻底消除后台 ticker 120~200ms 切句滞后
        val computedIdx = if (lines.isNotEmpty()) lyricData.getLineIndexAt(livePosMs) else -1
        val hasStartedFirstLine = computedIdx >= 0
        val safeIdx = if (hasStartedFirstLine) {
            computedIdx.coerceIn(0, lines.lastIndex)
        } else {
            SystemLyricBridge.currentLineIndexSnapshot.coerceIn(0, (lines.size - 1).coerceAtLeast(0))
        }
        val currentLine = lines.getOrNull(safeIdx)
        val nextLine = lines.getOrNull(safeIdx + 1)
        val fallbackTitle = if (currentLine == null) {
            if (song != null) "${song.title} - ${song.artist}" else "微风音乐 · 酷狗概念版"
        } else {
            ""
        }

        val mainFontSizePx = st.desktopFontSize * sp
        val subFontSizePx = (st.desktopFontSize * 0.82f).coerceAtLeast(13f) * sp
        // 预留播放页同款 1.05x 激活行缩放边距，避免左右贴边裁切
        val availableTextWidth = ((w - sideMargin * 2f - 28f * d) / LyricMotionEngine.ACTIVE_LINE_SCALE)
            .coerceAtLeast(150f * d)
        val maxVisualUnits = (availableTextWidth / mainFontSizePx).coerceAtLeast(10f)

        val layoutPlan = obtainCachedLayoutPlan(
            currentLine = currentLine,
            nextLine = nextLine,
            fallbackTitle = fallbackTitle,
            showTranslation = st.desktopShowTranslation,
            maxVisualUnitsPerLine = maxVisualUnits,
            singleRowSlotHeightPx = singleSlotH
        )

        // 检测句间切换并启动 420ms 纯 onDraw 零布局过渡动画（与播放页 CubicBezier(0.22,0.90,0.28,1.0) 一致）
        val primaryTextKey = currentLine?.text ?: fallbackTitle
        val transitionKey = "${songId.orEmpty()}|$safeIdx|$primaryTextKey|${st.desktopShowTranslation}"
        if (activeTransitionKey.isEmpty() || reducedMotion) {
            activeTransitionKey = transitionKey
            activeTransitionLineIdx = safeIdx
            activeTransitionPlan = layoutPlan
            prevTransitionPlan = null
            lineTransitionStartMs = 0L
        } else if (transitionKey != activeTransitionKey) {
            val oldPlan = activeTransitionPlan
            val oldIdx = activeTransitionLineIdx
            prevTransitionPlan = oldPlan
            prevTransitionLineIdx = oldIdx
            activeTransitionKey = transitionKey
            activeTransitionLineIdx = safeIdx
            activeTransitionPlan = layoutPlan
            lineTransitionStartMs = nowMs
            val oldSecondary = oldPlan?.rows?.lastOrNull { it.isSecondaryRow }
            val newPrimaryText = currentLine?.text?.trim().orEmpty()
            lineTransitionIsPromote = !songChanged &&
                oldPlan != null &&
                !oldPlan.isThreeLineLayout &&
                !layoutPlan.isThreeLineLayout &&
                oldIdx + 1 == safeIdx &&
                oldSecondary != null &&
                !oldSecondary.isTranslation &&
                newPrimaryText.isNotEmpty() &&
                oldSecondary.text == newPrimaryText
            lineTransitionDirection = when {
                songChanged -> 1
                safeIdx < oldIdx -> -1
                else -> 1
            }
        } else {
            activeTransitionPlan = layoutPlan
        }

        val lineTransRaw = if (lineTransitionStartMs > 0L && prevTransitionPlan != null && !reducedMotion) {
            ((nowMs - lineTransitionStartMs).toFloat() / LyricMotionEngine.LINE_TRANSITION_DURATION_MS.toFloat()).coerceIn(0f, 1f)
        } else 1f
        val isLineTransitioning = lineTransRaw < 0.999f && prevTransitionPlan != null
        val lineTransEased = LyricMotionEngine.cubicBezierSmoothScroll(lineTransRaw)
        val transColorEased = if (lineTransitionStartMs > 0L && !reducedMotion) {
            LyricMotionEngine.cubicBezierSmoothScroll(
                ((nowMs - lineTransitionStartMs).toFloat() / LyricMotionEngine.TRANSLATION_COLOR_DURATION_MS.toFloat()).coerceIn(0f, 1f)
            )
        } else 1f
        if (!isLineTransitioning) {
            prevTransitionPlan = null
            lineTransitionStartMs = 0L
        }

        // 在歌词区做轻度垂直裁切余量（防止上滑淡出旧句撞入顶部控制栏，同时保留上下发光安全空间）
        val drawClipTop = (lyricZoneTop - 16f * d).coerceAtLeast(0f)
        val drawClipBottom = lyricZoneBottom + 16f * d
        canvas.save()
        canvas.clipRect(0f, drawClipTop, w, drawClipBottom)

        val activeScaleBase = if (reducedMotion) 1f else LyricMotionEngine.ACTIVE_LINE_SCALE
        val secondaryScaleBase = if (reducedMotion) 1f else LyricMotionEngine.SECONDARY_LINE_SCALE
        val slideOffsetPx = lyricZoneH * 0.16f * lineTransitionDirection

        // 绘制退场旧句
        if (isLineTransitioning) {
            val oldPlan = prevTransitionPlan!!
            if (lineTransitionIsPromote) {
                val oldPrimary = oldPlan.rows.firstOrNull { !it.isSecondaryRow }
                if (oldPrimary != null) {
                    val outAlpha = (1f - lineTransEased).coerceIn(0f, 1f)
                    if (outAlpha > 0.01f) {
                        val cy = lyricZoneTop + lyricZoneH * oldPrimary.verticalCenterFraction - lyricZoneH * 0.22f * lineTransEased
                        val sc = activeScaleBase + (secondaryScaleBase - activeScaleBase) * lineTransEased
                        drawUnifiedAnimatedLyricRow(
                            canvas = canvas,
                            row = oldPrimary,
                            posMs = -1L,
                            rowCenterY = cy,
                            fontSizePx = mainFontSizePx,
                            maxWidthPx = availableTextWidth,
                            startColor = startColor,
                            endColor = endColor,
                            unplayedColor = unplayedColor,
                            shadowColor = strokeColor,
                            rowAlpha = outAlpha,
                            rowScale = sc,
                            reducedMotion = reducedMotion,
                            translationColorMix = 1f
                        )
                    }
                }
            } else {
                val outAlpha = (1f - lineTransEased).coerceIn(0f, 1f)
                if (outAlpha > 0.01f) {
                    for (oldRow in oldPlan.rows) {
                        val cy = lyricZoneTop + lyricZoneH * oldRow.verticalCenterFraction - slideOffsetPx * lineTransEased
                        val fontPx = if (oldRow.isSecondaryRow) subFontSizePx else mainFontSizePx
                        val baseSc = if (oldRow.isSecondaryRow && !oldRow.isTranslation) secondaryScaleBase else activeScaleBase
                        val sc = baseSc * (1f - 0.05f * lineTransEased)
                        val rowBaseAlpha = if (oldRow.isSecondaryRow && !oldRow.isTranslation) LyricMotionEngine.SECONDARY_LINE_ALPHA else 1f
                        drawUnifiedAnimatedLyricRow(
                            canvas = canvas,
                            row = oldRow,
                            posMs = -1L,
                            rowCenterY = cy,
                            fontSizePx = fontPx,
                            maxWidthPx = availableTextWidth,
                            startColor = startColor,
                            endColor = endColor,
                            unplayedColor = unplayedColor,
                            shadowColor = strokeColor,
                            rowAlpha = outAlpha * rowBaseAlpha,
                            rowScale = sc,
                            reducedMotion = reducedMotion,
                            translationColorMix = 1f
                        )
                    }
                }
            }
        }

        // 绘制当前三行恒定高度容器内的歌词行（短句两行插空垂直居中，长句自然三行）
        for (row in layoutPlan.rows) {
            val targetCy = lyricZoneTop + lyricZoneH * row.verticalCenterFraction
            val fontPx = if (row.isSecondaryRow) subFontSizePx else mainFontSizePx
            val cy: Float
            val rowScale: Float
            val rowAlpha: Float
            if (isLineTransitioning && lineTransitionIsPromote) {
                if (!row.isSecondaryRow) {
                    // 原次行 (0.72f, 0.93x, 0.58a) 丝滑晋升为主行 (0.28f, 1.05x, 1.0a)
                    val fromCy = lyricZoneTop + lyricZoneH * 0.72f
                    cy = fromCy + (targetCy - fromCy) * lineTransEased
                    rowScale = secondaryScaleBase + (activeScaleBase - secondaryScaleBase) * lineTransEased
                    rowAlpha = LyricMotionEngine.SECONDARY_LINE_ALPHA +
                        (1f - LyricMotionEngine.SECONDARY_LINE_ALPHA) * lineTransEased
                } else {
                    // 新次行从下方轻盈上移入场
                    cy = targetCy + lyricZoneH * 0.16f * (1f - lineTransEased)
                    rowScale = (secondaryScaleBase - 0.04f) + 0.04f * lineTransEased
                    rowAlpha = LyricMotionEngine.SECONDARY_LINE_ALPHA * lineTransEased
                }
            } else if (isLineTransitioning) {
                cy = targetCy + slideOffsetPx * (1f - lineTransEased)
                val targetSc = if (row.isSecondaryRow && !row.isTranslation) secondaryScaleBase else if (row.isSecondaryRow) 1.0f else activeScaleBase
                rowScale = targetSc * (0.95f + 0.05f * lineTransEased)
                val targetA = if (row.isSecondaryRow && !row.isTranslation) LyricMotionEngine.SECONDARY_LINE_ALPHA else 1f
                rowAlpha = targetA * lineTransEased
            } else {
                cy = targetCy
                rowScale = when {
                    !row.isSecondaryRow -> activeScaleBase
                    row.isTranslation -> 1.0f
                    else -> secondaryScaleBase
                }
                rowAlpha = if (row.isSecondaryRow && !row.isTranslation) LyricMotionEngine.SECONDARY_LINE_ALPHA else 1f
            }

            if (rowAlpha > 0.01f) {
                drawUnifiedAnimatedLyricRow(
                    canvas = canvas,
                    row = row,
                    posMs = if (row.isActiveKaraoke) livePosMs else -1L,
                    rowCenterY = cy,
                    fontSizePx = fontPx,
                    maxWidthPx = availableTextWidth,
                    startColor = startColor,
                    endColor = endColor,
                    unplayedColor = unplayedColor,
                    shadowColor = strokeColor,
                    rowAlpha = rowAlpha,
                    rowScale = rowScale,
                    reducedMotion = reducedMotion,
                    translationColorMix = transColorEased
                )
            }
        }
        canvas.restore()

        // 前奏 / 长间奏三点流光呼吸波点指示（与播放页 SeamlessInterludeDots 完全同源）
        val interludeIdx = if (lines.isNotEmpty() && !hasStartedFirstLine) -1 else safeIdx
        val interludeProgress = if (lyricData.hasInterludeCandidateAt(interludeIdx)) {
            lyricData.getInterludeProgressAt(livePosMs, interludeIdx)
        } else {
            -1f
        }
        if (interludeProgress >= 0f) {
            val targetAmp = if (isPlayingNow && !reducedMotion) 1f else 0f
            val rate = if (targetAmp > interludeBreathAmp) 5.5f else 4.2f
            val step = 1f - exp((-rate * dtSec).toDouble()).toFloat()
            interludeBreathAmp = (interludeBreathAmp + (targetAmp - interludeBreathAmp) * step).coerceIn(0f, 1f)
            if (interludeBreathAmp > 0.002f) {
                interludeBreathPhaseRad += dtSec.toDouble() * 4.65 * interludeBreathAmp.toDouble()
            }
            drawInterludeBreathingDots(
                canvas = canvas,
                centerX = w / 2f,
                centerY = lyricZoneTop + 9f * d,
                progress = interludeProgress,
                primaryColor = startColor,
                secondaryColor = endColor,
                inactiveColor = LyricMotionEngine.withAlphaArgb(scheme.unplayedHex.toInt(), 0.42f),
                shadowColor = strokeColor
            )
        } else {
            interludeBreathAmp = 0f
        }

        // 3. 底部平滑向下延伸的设置面板（仅含「歌词颜色」与「歌词字号」两项）
        if (effectiveHudAlpha > 0.01f && settingsExpandProgress > 0.02f) {
            val settingsTop = lyricZoneBottom
            val settingsAlpha = (effectiveHudAlpha * settingsExpandProgress).coerceIn(0f, 1f)
            canvas.save()
            canvas.clipRect(
                glassRect.left,
                settingsTop,
                glassRect.right,
                settingsTop + currentSettingsH + 4f * d
            )
            drawExpandableSettingsPanel(
                canvas = canvas,
                leftBound = glassRect.left,
                rightBound = glassRect.right,
                topY = settingsTop,
                alpha = settingsAlpha,
                accentColor = startColor,
                state = st
            )
            canvas.restore()
        }

        // 严格对齐 Choreographer VSync 满帧驱动（120Hz）：
        // 活跃扫光窗、句间 420ms 过渡、切色 420ms 过渡与间奏呼吸阻尼期直接 postInvalidateOnAnimation()；
        // 静态间隙精确 postDelayed 休眠，息屏/不可见立即 0 FPS。
        removeCallbacks(frameTickRunnable)
        val canAnimate = isAttachedToWindow &&
            isShown &&
            windowVisibility == VISIBLE &&
            SystemLyricBridge.isScreenInteractive(context)
        if (canAnimate) {
            val needsTransitionTick = isLineTransitioning || isColorTransitioning ||
                (interludeProgress >= 0f && (isPlayingNow || interludeBreathAmp > 0.005f))
            if (needsTransitionTick) {
                postInvalidateOnAnimation()
            } else if (isPlayingNow) {
                val tailWindowMs = LyricMotionSpec.DESKTOP_OVERLAY.activeTailWindowMs
                var needsActiveVsync = false
                var earliestFutureStartMs = Long.MAX_VALUE
                for (row in layoutPlan.rows) {
                    if (!row.isActiveKaraoke) continue
                    val rowStart: Long
                    val rowEnd: Long
                    if (row.words.isNotEmpty()) {
                        var minS = Long.MAX_VALUE
                        var maxE = Long.MIN_VALUE
                        for (wItem in row.words) {
                            val ws = wItem.startTimeMs
                            val we = ws + wItem.durationMs.coerceAtLeast(1L)
                            if (ws < minS) minS = ws
                            if (we > maxE) maxE = we
                        }
                        rowStart = minS
                        rowEnd = maxE
                    } else if (row.lineDurationMs > 0L) {
                        rowStart = row.lineStartTimeMs
                        rowEnd = row.lineStartTimeMs + row.lineDurationMs
                    } else {
                        continue
                    }
                    if (livePosMs in (rowStart - 32L)..(rowEnd + tailWindowMs)) {
                        needsActiveVsync = true
                        break
                    } else if (livePosMs < rowStart - 32L && rowStart < earliestFutureStartMs) {
                        earliestFutureStartMs = rowStart
                    }
                }
                if (needsActiveVsync) {
                    postInvalidateOnAnimation()
                } else {
                    val speed = SystemLyricBridge.playbackSpeedSnapshot.coerceIn(0.5f, 2.0f)
                    val nextLineStartMs = nextLine?.startTimeMs?.takeIf { it > livePosMs } ?: Long.MAX_VALUE
                    val wakeTargetMs = minOf(earliestFutureStartMs, nextLineStartMs)
                    if (wakeTargetMs in (livePosMs + 1L) until Long.MAX_VALUE) {
                        val waitMs = (((wakeTargetMs - livePosMs - 20L) / speed).toLong()).coerceIn(16L, 1_000L)
                        postDelayed(frameTickRunnable, waitMs)
                    } else if (lyricData.hasInterludeCandidateAt(interludeIdx)) {
                        val curLineEnd = currentLine?.let { l ->
                            if (l.words.isNotEmpty()) l.effectiveEndTimeMs
                            else if (lyricData.isKrc && l.durationMs > 0L) l.startTimeMs + l.durationMs
                            else -1L
                        } ?: -1L
                        if (curLineEnd > livePosMs) {
                            val waitMs = (((curLineEnd - livePosMs) / speed).toLong()).coerceIn(24L, 1_000L)
                            postDelayed(frameTickRunnable, waitMs)
                        }
                    }
                }
            }
        }
    }

    private var cachedPlanCurrentLine: LyricLine? = null
    private var cachedPlanNextLine: LyricLine? = null
    private var cachedPlanFallbackTitle: String = ""
    private var cachedPlanShowTranslation: Boolean = true
    private var cachedPlanMaxUnits: Float = -1f
    private var cachedPlanSlotH: Float = -1f
    private var cachedLayoutPlan: DesktopLyricLayoutPlan? = null

    private fun obtainCachedLayoutPlan(
        currentLine: LyricLine?,
        nextLine: LyricLine?,
        fallbackTitle: String,
        showTranslation: Boolean,
        maxVisualUnitsPerLine: Float,
        singleRowSlotHeightPx: Float
    ): DesktopLyricLayoutPlan {
        val existing = cachedLayoutPlan
        if (existing != null &&
            cachedPlanCurrentLine === currentLine &&
            cachedPlanNextLine === nextLine &&
            cachedPlanFallbackTitle == fallbackTitle &&
            cachedPlanShowTranslation == showTranslation &&
            abs(cachedPlanMaxUnits - maxVisualUnitsPerLine) < 0.05f &&
            abs(cachedPlanSlotH - singleRowSlotHeightPx) < 0.05f
        ) {
            return existing
        }
        val computed = resolveDesktopLyricLayoutPlan(
            currentLine = currentLine,
            nextLine = nextLine,
            fallbackTitle = fallbackTitle,
            showTranslation = showTranslation,
            maxVisualUnitsPerLine = maxVisualUnitsPerLine,
            singleRowSlotHeightPx = singleRowSlotHeightPx
        )
        cachedPlanCurrentLine = currentLine
        cachedPlanNextLine = nextLine
        cachedPlanFallbackTitle = fallbackTitle
        cachedPlanShowTranslation = showTranslation
        cachedPlanMaxUnits = maxVisualUnitsPerLine
        cachedPlanSlotH = singleRowSlotHeightPx
        cachedLayoutPlan = computed
        return computed
    }

    /**
     * 绘制与独立歌词页 100% 统一的 KRC 逐字流光 + 量化辉光 + 弹性波浪上抬行（行级独立缓存，零每帧重建与零离屏 FBO）
     */
    private fun drawUnifiedAnimatedLyricRow(
        canvas: Canvas,
        row: DesktopLyricRenderRow,
        posMs: Long,
        rowCenterY: Float,
        fontSizePx: Float,
        maxWidthPx: Float,
        startColor: Int,
        endColor: Int,
        unplayedColor: Int,
        shadowColor: Int,
        rowAlpha: Float = 1f,
        rowScale: Float = 1f,
        reducedMotion: Boolean = false,
        translationColorMix: Float = 1f
    ) {
        val alphaClamped = rowAlpha.coerceIn(0f, 1f)
        if (alphaClamped <= 0.005f) return

        mainTextPaint.textSize = fontSizePx
        mainTextPaint.shader = null
        val fm = mainTextPaint.fontMetrics
        val baselineY = rowCenterY - (fm.ascent + fm.descent) * 0.5f

        val effStart = if (alphaClamped < 0.995f) scaleArgbAlpha(startColor, alphaClamped) else startColor
        val effEnd = if (alphaClamped < 0.995f) scaleArgbAlpha(endColor, alphaClamped) else endColor
        val effUnplayed = if (alphaClamped < 0.995f) scaleArgbAlpha(unplayedColor, alphaClamped) else unplayedColor
        // 阴影 alpha 严格 < 255 (0xD8 = 85%)，确保 Android HWUI setShadowLayer 独立采用 shadowColor 透明度，
        // 避免 Pass 0 低 paint.alpha 导致暗影消失，且未唱/发光/已唱完三态底影恒定零闪烁
        val effShadow = scaleArgbAlpha((shadowColor and 0x00FFFFFF) or (0xD8 shl 24), alphaClamped)

        val needsRowScale = abs(rowScale - 1f) > 0.001f
        if (needsRowScale) {
            canvas.save()
            canvas.scale(rowScale, rowScale, width * 0.5f, rowCenterY)
        }
        try {
            mainTextPaint.setShadowLayer(4.8f * d, 0f, 1.5f * d, effShadow)

            val spec = LyricMotionSpec.DESKTOP_OVERLAY
            val hwAccel = canvas.isHardwareAccelerated
            // 若该行包含逐字时间戳且处于激活唱诵状态，使用共享 LyricMotionEngine 连续短语流光 + 量化辉光 + 克制重叠上抬
            if (row.isActiveKaraoke && row.words.isNotEmpty() && posMs >= 0L) {
                var widths = row.cachedWordWidthsPx
                if (widths == null || widths.size != row.words.size || abs(row.cachedMeasuredFontSizePx - fontSizePx) > 0.05f) {
                    val measured = FloatArray(row.words.size)
                    var sumW = 0f
                    for (i in row.words.indices) {
                        val wPx = mainTextPaint.measureText(row.words[i].text)
                        measured[i] = wPx
                        sumW += wPx
                    }
                    // 末词剥离尾随空格计算视觉居中总宽，避免英文短句整体轻微偏左
                    val lastText = row.words.last().text
                    val lastTrimmed = lastText.trimEnd()
                    val trailingSpaceW = if (lastTrimmed.length < lastText.length) {
                        val trimW = if (lastTrimmed.isEmpty()) 0f else mainTextPaint.measureText(lastTrimmed)
                        (measured.last() - trimW).coerceAtLeast(0f)
                    } else 0f
                    row.cachedWordWidthsPx = measured
                    row.cachedTotalWordsWidthPx = sumW.coerceAtLeast(1f)
                    row.cachedVisualWordsWidthPx = (sumW - trailingSpaceW).coerceAtLeast(1f)
                    row.cachedMeasuredFontSizePx = fontSizePx
                    row.cachedGlyphFontSizePx = -1f
                    widths = measured
                }
                val visualW = row.cachedVisualWordsWidthPx.coerceAtLeast(1f)
                if (visualW <= maxWidthPx * 1.04f) {
                    val baseX = ((width - visualW) / 2f).coerceAtLeast(16f * d)
                    if (row.cachedGlyphWidthsPx == null ||
                        row.cachedWordLeftsPx == null ||
                        row.cachedGlyphWidthsPx!!.size != row.words.size ||
                        abs(row.cachedGlyphFontSizePx - fontSizePx) > 0.05f ||
                        abs(row.cachedLastBaseX - baseX) > 0.5f
                    ) {
                        val gWidths = FloatArray(row.words.size)
                        val lefts = FloatArray(row.words.size)
                        var cx = baseX
                        for (i in row.words.indices) {
                            lefts[i] = cx
                            val t = row.words[i].text
                            val trimmed = t.trimEnd()
                            gWidths[i] = when {
                                trimmed.length == t.length -> widths[i]
                                trimmed.isEmpty() -> 0f
                                else -> mainTextPaint.measureText(trimmed)
                            }
                            cx += widths[i]
                        }
                        row.cachedGlyphWidthsPx = gWidths
                        row.cachedWordLeftsPx = lefts
                        row.cachedGlyphFontSizePx = fontSizePx
                        row.cachedLastBaseX = baseX
                        row.cachedPhraseRuns = LyricMotionEngine.computePhraseRuns(
                            words = row.words,
                            wordLeftsPx = lefts,
                            wordWidthsPx = widths,
                            wordGlyphWidthsPx = gWidths,
                            spec = spec
                        )
                    }

                    val lefts = row.cachedWordLeftsPx!!
                    val gWidths = row.cachedGlyphWidthsPx!!
                    val runs = row.cachedPhraseRuns
                    val glowTint = LyricMotionEngine.lerpArgb(startColor, endColor, LyricMotionEngine.GLOW_TINT_MIX)
                    val shortGlowR = spec.shortGlowRadiusDp * d
                    val longGlowR = spec.longGlowRadiusDp * d
                    desktopGlowTextPaint.textSize = fontSizePx
                    desktopGlowTextPaint.typeface = mainTextPaint.typeface

                    for (run in runs) {
                        val sweep = LyricMotionEngine.evaluatePhraseSweep(
                            run = run,
                            words = row.words,
                            wordLeftsPx = lefts,
                            wordWidthsPx = widths,
                            wordGlyphWidthsPx = gWidths,
                            posMs = posMs,
                            fontSizePx = fontSizePx,
                            spec = spec
                        )
                        val sharedShader = if (sweep.phase == 0) {
                            karaokeGradientPool.obtainConfiguredShader(
                                startColor = effStart,
                                endColor = effEnd,
                                unplayedColor = effUnplayed,
                                gradStartPx = sweep.gradStartPx,
                                gradWidthPx = sweep.gradWidthPx,
                                crestMix = sweep.crestMix,
                                whiteBoost = sweep.whiteBoost
                            )
                        } else null

                        for (idx in run.startWordIndex..run.endWordIndexInclusive) {
                            val word = row.words[idx]
                            if (word.text.isEmpty()) continue
                            val wx = lefts[idx]
                            val gw = gWidths[idx].takeIf { it > 0.5f } ?: widths[idx]
                            val kinetic = LyricMotionEngine.evaluateWordKinetic(
                                word = word,
                                posMs = posMs,
                                fontSizePx = fontSizePx,
                                density = d,
                                spec = spec,
                                reducedMotion = reducedMotion
                            )
                            val needsTransform = abs(kinetic.liftOffsetYPx) > 0.05f || abs(kinetic.scale - 1f) > 0.0008f
                            if (needsTransform) {
                                canvas.save()
                                val pivotX = wx + gw * 0.5f
                                val pivotY = baselineY - fontSizePx * 0.34f
                                canvas.translate(0f, kinetic.liftOffsetYPx)
                                canvas.scale(kinetic.scale, kinetic.scale, pivotX, pivotY)
                            }

                            // Pass 0：常驻深色可读性暗影（与非发光词严格同半径同偏移，永不跳变）
                            // Pass 1：量化 2 档半径纯净外发光（仅在逐字唱诵区间内平滑绽放与熄灭，唱完瞬间精确归 0；低底字 alpha 不染黄未唱字母）
                            val effGlowAlpha = kinetic.glowAlpha * alphaClamped
                            if (hwAccel && !reducedMotion && effGlowAlpha > 0.01f && !word.text.isBlank()) {
                                desktopGlowTextPaint.shader = null
                                desktopGlowTextPaint.color = scaleArgbAlpha(shadowColor, 0.04f * alphaClamped).let { c ->
                                    if (((c ushr 24) and 0xFF) < 4) (0x04 shl 24) or (c and 0x00FFFFFF) else c
                                }
                                desktopGlowTextPaint.setShadowLayer(4.4f * d, 0f, 1.4f * d, effShadow)
                                canvas.drawText(word.text, wx, baselineY, desktopGlowTextPaint)

                                val glowR = if (kinetic.useLongGlowRadius) longGlowR else shortGlowR
                                val gColor = LyricMotionEngine.withAlphaArgb(glowTint, effGlowAlpha)
                                desktopGlowTextPaint.color = LyricMotionEngine.withAlphaArgb(
                                    glowTint,
                                    (effGlowAlpha * LyricMotionEngine.GLOW_FILL_ALPHA_FACTOR).coerceAtLeast(0.02f)
                                )
                                desktopGlowTextPaint.setShadowLayer(glowR, 0f, 0f, gColor)
                                canvas.drawText(word.text, wx, baselineY, desktopGlowTextPaint)
                                mainTextPaint.clearShadowLayer()
                            } else {
                                mainTextPaint.setShadowLayer(4.4f * d, 0f, 1.4f * d, effShadow)
                            }

                            // Pass 2：行级共享外推 LinearGradient 锐利本体
                            when (sweep.phase) {
                                -1 -> {
                                    mainTextPaint.shader = null
                                    mainTextPaint.color = effUnplayed
                                }
                                1 -> {
                                    mainTextPaint.shader = null
                                    mainTextPaint.color = effStart
                                }
                                else -> {
                                    mainTextPaint.shader = sharedShader
                                    mainTextPaint.color = android.graphics.Color.WHITE
                                }
                            }
                            canvas.drawText(word.text, wx, baselineY, mainTextPaint)

                            if (needsTransform) {
                                canvas.restore()
                            }
                        }
                    }
                    mainTextPaint.shader = null
                    return
                }
            }

            // 整行平滑外推渐变扫光 / 译文染色 / 下一句预读回退渲染
            if (abs(row.cachedEllipsizedFontPx - fontSizePx) > 0.05f || abs(row.cachedEllipsizedMaxW - maxWidthPx) > 0.5f) {
                val disp = ellipsizeToWidth(row.text, mainTextPaint, maxWidthPx)
                row.cachedEllipsizedText = disp
                row.cachedEllipsizedTextW = mainTextPaint.measureText(disp).coerceAtLeast(1f)
                row.cachedEllipsizedFontPx = fontSizePx
                row.cachedEllipsizedMaxW = maxWidthPx
            }
            val displayText = row.cachedEllipsizedText
            val textW = row.cachedEllipsizedTextW.coerceAtLeast(1f)
            val startX = ((width - textW) / 2f).coerceAtLeast(16f * d)

            if (row.isActiveKaraoke && posMs >= 0L && row.lineDurationMs > 0L) {
                val clampP = ((posMs - row.lineStartTimeMs).toFloat() / row.lineDurationMs.toFloat()).coerceIn(0f, 1f)
                if (clampP <= 0.001f) {
                    mainTextPaint.color = effUnplayed
                } else if (clampP >= 0.999f) {
                    mainTextPaint.color = effStart
                } else {
                    val bandW = (fontSizePx * 1.15f).coerceIn(24f * d, textW.coerceAtLeast(24f * d))
                    val shaderOriginX = (startX - bandW) + (textW + bandW) * clampP
                    val crestEnv = sin(clampP * PI.toFloat()).coerceIn(0f, 1f)
                    mainTextPaint.shader = karaokeGradientPool.obtainConfiguredShader(
                        startColor = effStart,
                        endColor = effEnd,
                        unplayedColor = effUnplayed,
                        gradStartPx = shaderOriginX,
                        gradWidthPx = bandW,
                        crestMix = spec.maxCrestSecondaryMix * crestEnv,
                        whiteBoost = 0f
                    )
                    mainTextPaint.color = android.graphics.Color.WHITE
                }
            } else if (row.isTranslation) {
                // 与播放页严格一致：激活行译文着主高亮色 @ 0.90f，260ms 平滑显色
                val dimTrans = LyricMotionEngine.withAlphaArgb(unplayedColor, 0.72f)
                val activeTrans = LyricMotionEngine.withAlphaArgb(startColor, LyricMotionEngine.TRANSLATION_LINE_ALPHA)
                val blended = LyricMotionEngine.lerpArgb(dimTrans, activeTrans, translationColorMix)
                mainTextPaint.color = scaleArgbAlpha(blended, alphaClamped)
            } else {
                mainTextPaint.color = if (row.isActiveKaraoke) {
                    effStart
                } else {
                    // 下一句预读：行级 alpha 已乘以 SECONDARY_LINE_ALPHA (0.58f)，本体使用纯未唱 RGB 保留清透预读感
                    scaleArgbAlpha((unplayedColor and 0x00FFFFFF) or (0xFF shl 24), alphaClamped)
                }
            }

            canvas.drawText(displayText, startX, baselineY, mainTextPaint)
            mainTextPaint.shader = null
        } finally {
            if (needsRowScale) {
                canvas.restore()
            }
        }
    }

    /**
     * 与播放页 `SeamlessInterludeDots` 逐像素同源的间奏三点呼吸流光指示器：
     * - 共享 `evaluateInterludeDotState()` C1 连续模型 + 外推双色 `LinearGradient` + `RadialGradient` 柔光晕；
     * - 4.65 rad/s 无界连续呼吸波 + 垂直轻盈悬浮位移 + 暂停指数阻尼。
     */
    private fun drawInterludeBreathingDots(
        canvas: Canvas,
        centerX: Float,
        centerY: Float,
        progress: Float,
        primaryColor: Int,
        secondaryColor: Int,
        inactiveColor: Int,
        shadowColor: Int
    ) {
        ensureInterludeDotShaders(primaryColor, secondaryColor, inactiveColor)
        val bodies = cachedDotBodies ?: return
        val halos = cachedDotHalos ?: return
        val baseD = 5.8f * d
        val baseR = baseD * 0.5f
        val spacing = 6.2f * d
        val pitch = baseD + spacing
        val startCx = centerX - pitch
        val hwAccel = canvas.isHardwareAccelerated

        for (i in 0..2) {
            val st = evaluateInterludeDotState(
                overallProgress = progress,
                dotIndex = i,
                breathPhaseRad = interludeBreathPhaseRad,
                breathAmplitude = interludeBreathAmp
            )
            val cx = startCx + i * pitch
            val cy = centerY + st.offsetYRadiusRatio * baseR
            val r = baseR * st.scale
            val diam = (r * 2f).coerceAtLeast(1f)

            if (st.glowStrength > 0.02f) {
                val haloIdx = ((st.crestSecondaryMix / 0.78f) * (halos.size - 1)).roundToInt().coerceIn(0, halos.lastIndex)
                val haloR = r * (2.05f + 0.45f * st.glowStrength)
                dotShaderMatrix.setScale(haloR, haloR)
                dotShaderMatrix.postTranslate(cx, cy)
                val haloShader = halos[haloIdx]
                haloShader.setLocalMatrix(dotShaderMatrix)
                dotHaloPaint.shader = haloShader
                dotHaloPaint.alpha = (st.glowStrength * 225f).roundToInt().coerceIn(0, 255)
                canvas.drawCircle(cx, cy, haloR, dotHaloPaint)
            }

            val bodyIdx = ((st.crestSecondaryMix / 0.78f) * (bodies.size - 1)).roundToInt().coerceIn(0, bodies.lastIndex)
            val bodyShader = bodies[bodyIdx]
            val xLeft = cx - r
            val gStart = xLeft + st.gradStartRatio * diam
            val gSpan = ((st.gradEndRatio - st.gradStartRatio) * diam).coerceAtLeast(1f)
            dotShaderMatrix.setScale(gSpan, 1f)
            dotShaderMatrix.postTranslate(gStart, 0f)
            bodyShader.setLocalMatrix(dotShaderMatrix)
            dotBodyPaint.shader = bodyShader
            dotBodyPaint.alpha = 255
            if (hwAccel) {
                dotBodyPaint.setShadowLayer(2.2f * d, 0f, 0.9f * d, scaleArgbAlpha(shadowColor, 0.65f))
            } else {
                dotBodyPaint.clearShadowLayer()
            }
            canvas.drawCircle(cx, cy, r, dotBodyPaint)
        }
    }

    private fun ellipsizeToWidth(text: String, paint: Paint, maxWidth: Float): String {
        if (text.isEmpty() || paint.measureText(text) <= maxWidth) return text
        val ellipsisW = paint.measureText("…")
        val targetW = (maxWidth - ellipsisW).coerceAtLeast(1f)
        var fitChars = paint.breakText(text, true, targetW, null).coerceAtLeast(1)
        if (fitChars < text.length && Character.isHighSurrogate(text[fitChars - 1])) {
            fitChars = (fitChars - 1).coerceAtLeast(0)
        }
        return if (fitChars >= text.length) text else text.substring(0, fitChars) + "…"
    }

    /**
     * 顶部 7 键无边框、圆润饱满矢量控制栏：
     * 从左到右依次为：
     * - 左上角：锁定 (Lock)、播放顺序 (PlayMode)
     * - 正中央：上一首 (Prev)、暂停/播放 (Play/Pause)、下一首 (Next)
     * - 右上角：设置 (Settings)、关闭 (X)
     */
    private fun drawTopPlumpControlBar(
        canvas: Canvas,
        leftBound: Float,
        rightBound: Float,
        topY: Float,
        barHeight: Float,
        alpha: Float,
        accentColor: Int
    ) {
        val cy = topY + barHeight / 2f
        val centerX = (leftBound + rightBound) / 2f
        val whiteColor = ((alpha * 242).roundToInt().coerceIn(0, 255) shl 24) or 0xFFFFFF
        val activeColor = ((alpha * 255).roundToInt().coerceIn(0, 255) shl 24) or (accentColor and 0x00FFFFFF)
        val goldColor = ((alpha * 255).roundToInt().coerceIn(0, 255) shl 24) or 0xFFD166

        val lockCx = leftBound + 26f * d
        val modeCx = leftBound + 62f * d
        val prevCx = centerX - 44f * d
        val playCx = centerX
        val nextCx = centerX + 44f * d
        val settingsCx = rightBound - 62f * d
        val closeCx = rightBound - 26f * d
        val hitR = 18f * d

        // 1. 锁定按钮（左上角第 1 个：圆润饱满挂锁，无边框）
        drawPlumpLockIcon(canvas, lockCx, cy, 18f * d, goldColor)
        if (alpha > 0.5f) {
            recordHitRegion(lockCx - hitR, cy - hitR, lockCx + hitR, cy + hitR, HIT_LOCK)
        }

        // 2. 播放顺序按钮（左上角第 2 个：列表循环 / 单曲循环 / 随机播放，圆润双弧箭头，无边框）
        val modeColor = if (SystemLyricBridge.playModeSnapshot == PlayMode.REPEAT_ALL) whiteColor else activeColor
        drawPlumpPlayModeIcon(canvas, modeCx, cy, 19f * d, SystemLyricBridge.playModeSnapshot, modeColor)
        if (alpha > 0.5f) {
            recordHitRegion(modeCx - hitR, cy - hitR, modeCx + hitR, cy + hitR, HIT_PLAY_MODE)
        }

        // 3. 上一首（居中左：圆润大圆角三角 + 圆角竖柱，无边框）
        drawPlumpSkipIcon(canvas, prevCx, cy, 19f * d, isNext = false, color = whiteColor)
        if (alpha > 0.5f) {
            recordHitRegion(prevCx - hitR, cy - hitR, prevCx + hitR, cy + hitR, HIT_PREV)
        }

        // 4. 暂停/播放（正中：饱满圆润大号播放三角 / 双圆角胶囊暂停柱，无边框）
        drawPlumpPlayPauseIcon(
            canvas = canvas,
            cx = playCx,
            cy = cy,
            sizePx = 23f * d,
            isPlaying = SystemLyricBridge.isPlayingSnapshot,
            color = activeColor
        )
        if (alpha > 0.5f) {
            recordHitRegion(playCx - hitR * 1.15f, cy - hitR, playCx + hitR * 1.15f, cy + hitR, HIT_PLAY_PAUSE)
        }

        // 5. 下一首（居中右：圆润大圆角三角 + 圆角竖柱，无边框）
        drawPlumpSkipIcon(canvas, nextCx, cy, 19f * d, isNext = true, color = whiteColor)
        if (alpha > 0.5f) {
            recordHitRegion(nextCx - hitR, cy - hitR, nextCx + hitR, cy + hitR, HIT_NEXT)
        }

        // 6. 设置（右上角左：圆润饱满双轨圆头滑块图标，展开设置时高亮主题色，无边框）
        val settingsColor = if (showSettingsPanel) activeColor else whiteColor
        drawPlumpSettingsIcon(canvas, settingsCx, cy, 19f * d, settingsColor, activeColor)
        if (alpha > 0.5f) {
            recordHitRegion(settingsCx - hitR, cy - hitR, settingsCx + hitR, cy + hitR, HIT_SETTINGS)
        }

        // 7. 关闭 X（右上角右：圆润饱满粗圆头交叉图标，无边框）
        drawPlumpCloseIcon(canvas, closeCx, cy, 16f * d, whiteColor)
        if (alpha > 0.5f) {
            recordHitRegion(closeCx - hitR, cy - hitR, closeCx + hitR, cy + hitR, HIT_CLOSE)
        }
    }

    private fun drawPlumpLockIcon(canvas: Canvas, cx: Float, cy: Float, size: Float, color: Int) {
        val bw = size * 0.66f
        val bh = size * 0.50f
        iconFillPaint.color = color
        tempRect.set(cx - bw / 2f, cy - size * 0.04f, cx + bw / 2f, cy - size * 0.04f + bh)
        canvas.drawRoundRect(tempRect, 3.2f * d, 3.2f * d, iconFillPaint)

        iconStrokePaint.color = color
        iconStrokePaint.strokeWidth = 2.2f * d
        val shackleW = size * 0.42f
        tempRect.set(cx - shackleW / 2f, cy - size * 0.44f, cx + shackleW / 2f, cy + size * 0.06f)
        canvas.drawArc(tempRect, 180f, 180f, false, iconStrokePaint)
    }

    private fun drawPlumpPlayModeIcon(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        size: Float,
        mode: PlayMode,
        color: Int
    ) {
        iconStrokePaint.color = color
        iconStrokePaint.strokeWidth = 2.2f * d
        val r = size * 0.38f
        when (mode) {
            PlayMode.REPEAT_ALL, PlayMode.REPEAT_ONE -> {
                tempRect.set(cx - r, cy - r, cx + r, cy + r)
                canvas.drawArc(tempRect, -155f, 130f, false, iconStrokePaint)
                canvas.drawArc(tempRect, 25f, 130f, false, iconStrokePaint)

                val tipTopX = cx + r * 0.78f
                val tipTopY = cy - r * 0.52f
                canvas.drawLine(tipTopX, tipTopY, tipTopX - 3.6f * d, tipTopY - 0.8f * d, iconStrokePaint)
                canvas.drawLine(tipTopX, tipTopY, tipTopX - 0.8f * d, tipTopY + 3.6f * d, iconStrokePaint)

                val tipBotX = cx - r * 0.78f
                val tipBotY = cy + r * 0.52f
                canvas.drawLine(tipBotX, tipBotY, tipBotX + 3.6f * d, tipBotY + 0.8f * d, iconStrokePaint)
                canvas.drawLine(tipBotX, tipBotY, tipBotX + 0.8f * d, tipBotY - 3.6f * d, iconStrokePaint)

                if (mode == PlayMode.REPEAT_ONE) {
                    canvas.drawLine(cx, cy - r * 0.42f, cx, cy + r * 0.42f, iconStrokePaint)
                }
            }
            PlayMode.SHUFFLE -> {
                val leftX = cx - r
                val rightX = cx + r
                val topY = cy - r * 0.55f
                val botY = cy + r * 0.55f
                tempPath.reset()
                tempPath.moveTo(leftX, topY)
                tempPath.cubicTo(cx - r * 0.1f, topY, cx + r * 0.1f, botY, rightX, botY)
                canvas.drawPath(tempPath, iconStrokePaint)

                tempPath.reset()
                tempPath.moveTo(leftX, botY)
                tempPath.cubicTo(cx - r * 0.1f, botY, cx + r * 0.1f, topY, rightX, topY)
                canvas.drawPath(tempPath, iconStrokePaint)

                canvas.drawLine(rightX, topY, rightX - 3.2f * d, topY - 2.6f * d, iconStrokePaint)
                canvas.drawLine(rightX, topY, rightX - 3.2f * d, topY + 2.6f * d, iconStrokePaint)
                canvas.drawLine(rightX, botY, rightX - 3.2f * d, botY - 2.6f * d, iconStrokePaint)
                canvas.drawLine(rightX, botY, rightX - 3.2f * d, botY + 2.6f * d, iconStrokePaint)
            }
        }
    }

    private fun drawPlumpSkipIcon(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        size: Float,
        isNext: Boolean,
        color: Int
    ) {
        iconFillPaint.color = color
        val barW = size * 0.16f
        val barH = size * 0.66f
        val triH = size * 0.68f
        val triW = size * 0.54f

        if (isNext) {
            tempPath.reset()
            tempPath.moveTo(cx - size * 0.34f, cy - triH / 2f)
            tempPath.lineTo(cx - size * 0.34f + triW, cy)
            tempPath.lineTo(cx - size * 0.34f, cy + triH / 2f)
            tempPath.close()
            canvas.drawPath(tempPath, iconFillPaint)

            tempRect.set(cx + size * 0.22f, cy - barH / 2f, cx + size * 0.22f + barW, cy + barH / 2f)
            canvas.drawRoundRect(tempRect, barW / 2f, barW / 2f, iconFillPaint)
        } else {
            tempPath.reset()
            tempPath.moveTo(cx + size * 0.34f, cy - triH / 2f)
            tempPath.lineTo(cx + size * 0.34f - triW, cy)
            tempPath.lineTo(cx + size * 0.34f, cy + triH / 2f)
            tempPath.close()
            canvas.drawPath(tempPath, iconFillPaint)

            tempRect.set(cx - size * 0.22f - barW, cy - barH / 2f, cx - size * 0.22f, cy + barH / 2f)
            canvas.drawRoundRect(tempRect, barW / 2f, barW / 2f, iconFillPaint)
        }
    }

    private fun drawPlumpPlayPauseIcon(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        sizePx: Float,
        isPlaying: Boolean,
        color: Int
    ) {
        iconFillPaint.color = color
        if (isPlaying) {
            val barW = sizePx * 0.24f
            val barH = sizePx * 0.72f
            val gap = sizePx * 0.18f
            tempRect.set(cx - gap / 2f - barW, cy - barH / 2f, cx - gap / 2f, cy + barH / 2f)
            canvas.drawRoundRect(tempRect, barW / 2f, barW / 2f, iconFillPaint)
            tempRect.set(cx + gap / 2f, cy - barH / 2f, cx + gap / 2f + barW, cy + barH / 2f)
            canvas.drawRoundRect(tempRect, barW / 2f, barW / 2f, iconFillPaint)
        } else {
            val triW = sizePx * 0.68f
            val triH = sizePx * 0.76f
            val left = cx - triW * 0.42f
            tempPath.reset()
            tempPath.moveTo(left, cy - triH / 2f)
            tempPath.lineTo(left + triW, cy)
            tempPath.lineTo(left, cy + triH / 2f)
            tempPath.close()
            canvas.drawPath(tempPath, iconFillPaint)
        }
    }

    private fun drawPlumpSettingsIcon(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        size: Float,
        color: Int,
        knobAccentColor: Int
    ) {
        iconStrokePaint.color = color
        iconStrokePaint.strokeWidth = 2.2f * d
        val halfW = size * 0.40f
        val topY = cy - size * 0.20f
        val botY = cy + size * 0.20f
        canvas.drawLine(cx - halfW, topY, cx + halfW, topY, iconStrokePaint)
        canvas.drawLine(cx - halfW, botY, cx + halfW, botY, iconStrokePaint)

        swatchPaint.color = knobAccentColor
        canvas.drawCircle(cx + halfW * 0.35f, topY, 3.1f * d, swatchPaint)
        swatchPaint.color = color
        canvas.drawCircle(cx - halfW * 0.35f, botY, 3.1f * d, swatchPaint)
    }

    private fun drawPlumpCloseIcon(canvas: Canvas, cx: Float, cy: Float, size: Float, color: Int) {
        iconStrokePaint.color = color
        iconStrokePaint.strokeWidth = 2.3f * d
        val r = size * 0.34f
        canvas.drawLine(cx - r, cy - r, cx + r, cy + r, iconStrokePaint)
        canvas.drawLine(cx + r, cy - r, cx - r, cy + r, iconStrokePaint)
    }

    /**
     * 底部平滑展开设置面板（仅保留「歌词颜色」与「歌词字号」两个设置项）
     */
    private fun drawExpandableSettingsPanel(
        canvas: Canvas,
        leftBound: Float,
        rightBound: Float,
        topY: Float,
        alpha: Float,
        accentColor: Int,
        state: SystemLyricState
    ) {
        val alphaInt = (alpha * 255).roundToInt().coerceIn(0, 255)
        dividerPaint.color = ((alpha * 32).roundToInt() shl 24) or 0xFFFFFF
        canvas.drawLine(leftBound + 18f * d, topY, rightBound - 18f * d, topY, dividerPaint)

        val padX = leftBound + 18f * d
        val contentRight = rightBound - 18f * d
        labelPaint.color = ((alpha * 215).roundToInt() shl 24) or 0xFFFFFF
        labelPaint.textSize = 11.5f * sp

        // 第一行：歌词颜色（圆润饱满色球）
        val row1Cy = topY + 23f * d
        canvas.drawText("颜色", padX, row1Cy + 4f * d, labelPaint)

        val schemes = DesktopLyricColorScheme.entries
        val swatchStartLeft = padX + 42f * d
        val swatchAvailableW = (contentRight - swatchStartLeft).coerceAtLeast(140f * d)
        val swatchStep = swatchAvailableW / schemes.size.toFloat()
        val swatchR = 9.5f * d
        var dynamicHexSig = 17L
        for (item in schemes) {
            dynamicHexSig = dynamicHexSig * 31L + state.swatchStartHex(item)
            dynamicHexSig = dynamicHexSig * 31L + state.swatchEndHex(item)
        }
        val shaders = if (cachedSwatchShaders != null &&
            cachedSwatchShaders!!.size == schemes.size &&
            abs(cachedSwatchStartLeft - swatchStartLeft) < 0.5f &&
            abs(cachedSwatchStep - swatchStep) < 0.5f &&
            abs(cachedSwatchRowCy - row1Cy) < 0.5f &&
            cachedSwatchAlphaInt == alphaInt &&
            cachedSwatchCoverHex == dynamicHexSig
        ) {
            cachedSwatchShaders!!
        } else {
            Array<LinearGradient?>(schemes.size) { idx ->
                val item = schemes[idx]
                val scx = swatchStartLeft + swatchStep * (idx + 0.5f)
                val cStart = (alphaInt shl 24) or (state.swatchStartHex(item).toInt() and 0x00FFFFFF)
                val cEnd = (alphaInt shl 24) or (state.swatchEndHex(item).toInt() and 0x00FFFFFF)
                LinearGradient(
                    scx - swatchR, row1Cy - swatchR, scx + swatchR, row1Cy + swatchR,
                    cStart, cEnd, Shader.TileMode.CLAMP
                )
            }.also {
                cachedSwatchStartLeft = swatchStartLeft
                cachedSwatchStep = swatchStep
                cachedSwatchRowCy = row1Cy
                cachedSwatchAlphaInt = alphaInt
                cachedSwatchCoverHex = dynamicHexSig
                cachedSwatchShaders = it
            }
        }

        schemes.forEachIndexed { idx, item ->
            val scx = swatchStartLeft + swatchStep * (idx + 0.5f)
            val selected = state.desktopColorScheme == item

            if (selected) {
                iconStrokePaint.color = ((alpha * 235).roundToInt() shl 24) or 0xFFFFFF
                iconStrokePaint.strokeWidth = 1.8f * d
                canvas.drawCircle(scx, row1Cy, swatchR + 3.2f * d, iconStrokePaint)
            }

            swatchPaint.shader = shaders[idx]
            canvas.drawCircle(scx, row1Cy, swatchR, swatchPaint)
            swatchPaint.shader = null

            if (selected) {
                swatchPaint.color = (alphaInt shl 24) or 0xFFFFFF
                canvas.drawCircle(scx, row1Cy, 3.0f * d, swatchPaint)
            }

            if (alpha > 0.5f) {
                recordHitRegion(
                    scx - 16f * d, row1Cy - 15f * d, scx + 16f * d, row1Cy + 15f * d,
                    HIT_COLOR_SCHEME, item
                )
            }
        }

        // 第二行：歌词字号（圆润无框 A- / 平滑进度条 / 字号读数 / A+）
        val row2Cy = topY + 62f * d
        canvas.drawText("字号", padX, row2Cy + 4f * d, labelPaint)

        val minusCx = padX + 54f * d
        val plusCx = contentRight - 14f * d
        val sizeInt = state.desktopFontSize.roundToInt()
        if (sizeInt != cachedFontSizeLabelInt) {
            cachedFontSizeLabelInt = sizeInt
            cachedFontSizeLabelText = "${sizeInt}sp"
        }
        val sizeValueText = cachedFontSizeLabelText
        labelPaint.color = (alphaInt shl 24) or (accentColor and 0x00FFFFFF)
        val valTextW = labelPaint.measureText(sizeValueText)
        val valTextX = plusCx - 24f * d - valTextW

        labelPaint.color = ((alpha * 240).roundToInt() shl 24) or 0xFFFFFF
        labelPaint.textSize = 13f * sp
        canvas.drawText("A-", minusCx - 8f * d, row2Cy + 4.5f * d, labelPaint)
        canvas.drawText("A+", plusCx - 8f * d, row2Cy + 4.5f * d, labelPaint)

        labelPaint.color = (alphaInt shl 24) or (accentColor and 0x00FFFFFF)
        labelPaint.textSize = 11.5f * sp
        canvas.drawText(sizeValueText, valTextX, row2Cy + 4f * d, labelPaint)

        val trackLeft = minusCx + 16f * d
        val trackRight = (valTextX - 12f * d).coerceAtLeast(trackLeft + 48f * d)
        val trackH = 5f * d
        fontSliderTrackRect.set(trackLeft, row2Cy - 14f * d, trackRight, row2Cy + 14f * d)

        // 轨道底色
        swatchPaint.color = ((alpha * 54).roundToInt() shl 24) or 0xFFFFFF
        tempRect.set(trackLeft, row2Cy - trackH / 2f, trackRight, row2Cy + trackH / 2f)
        canvas.drawRoundRect(tempRect, trackH / 2f, trackH / 2f, swatchPaint)

        // 激活进度与圆润滑块
        val frac = ((state.desktopFontSize - 15f) / (26f - 15f)).coerceIn(0f, 1f)
        val activeRight = trackLeft + (trackRight - trackLeft) * frac
        swatchPaint.color = (alphaInt shl 24) or (accentColor and 0x00FFFFFF)
        tempRect.set(trackLeft, row2Cy - trackH / 2f, activeRight, row2Cy + trackH / 2f)
        canvas.drawRoundRect(tempRect, trackH / 2f, trackH / 2f, swatchPaint)

        swatchPaint.color = (alphaInt shl 24) or 0xFFFFFF
        canvas.drawCircle(activeRight, row2Cy, 6.5f * d, swatchPaint)
        swatchPaint.color = (alphaInt shl 24) or (accentColor and 0x00FFFFFF)
        canvas.drawCircle(activeRight, row2Cy, 3.5f * d, swatchPaint)

        if (alpha > 0.5f) {
            recordHitRegion(minusCx - 18f * d, row2Cy - 16f * d, minusCx + 14f * d, row2Cy + 16f * d, HIT_FONT_MINUS)
            recordHitRegion(plusCx - 14f * d, row2Cy - 16f * d, plusCx + 18f * d, row2Cy + 16f * d, HIT_FONT_PLUS)
        }
    }

    private fun updateFontSizeFromTouchX(touchX: Float) {
        if (fontSliderTrackRect.isEmpty) return
        val w = (fontSliderTrackRect.width()).coerceAtLeast(1f)
        val frac = ((touchX - fontSliderTrackRect.left) / w).coerceIn(0f, 1f)
        val rawSize = 15f + frac * (26f - 15f)
        val stepped = (rawSize * 2f).roundToInt() / 2f
        if (abs(stepped - SystemLyricBridge.state.value.desktopFontSize) < 0.05f) return
        SystemLyricBridge.setDesktopFontSize(stepped)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (SystemLyricBridge.state.value.floatingCapsuleLocked) {
            return false
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                lastRawY = event.rawY
                isDragging = false
                if (showHud && showSettingsPanel && !fontSliderTrackRect.isEmpty &&
                    fontSliderTrackRect.contains(event.x, event.y)
                ) {
                    isDraggingFontSlider = true
                    updateFontSizeFromTouchX(event.x)
                    return true
                }
                isDraggingFontSlider = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (isDraggingFontSlider) {
                    updateFontSizeFromTouchX(event.x)
                    return true
                }
                val dy = event.rawY - lastRawY
                if (!isDragging && abs(event.rawY - downRawY) > touchSlop) {
                    isDragging = true
                }
                if (isDragging) {
                    lastRawY = event.rawY
                    onVerticalDragDelta(dy, false)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (isDraggingFontSlider) {
                    isDraggingFontSlider = false
                    return true
                }
                if (isDragging) {
                    onVerticalDragDelta(0f, true)
                    isDragging = false
                } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                    val x = event.x
                    val y = event.y
                    if (showHud) {
                        for (i in 0 until hitRegionCount) {
                            val slot = hitRegionPool[i]
                            if (slot.rect.contains(x, y)) {
                                dispatchHitAction(slot)
                                return true
                            }
                        }
                    }
                    setHudVisible(!showHud)
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
