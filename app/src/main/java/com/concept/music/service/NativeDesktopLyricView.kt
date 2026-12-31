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
    internal val onVerticalDragDelta: (dy: Float, isFinished: Boolean) -> Unit,
    internal val onRequestWindowLayoutUpdate: () -> Unit
) : View(context) {
    internal val d = resources.displayMetrics.density
    internal val sp = resources.displayMetrics.scaledDensity
    internal val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    internal var showHud = false
    internal var showSettingsPanel = false

    // 平滑动画进度 (0f..1f)
    internal var hudRevealProgress = 0f
    internal var settingsExpandProgress = 0f

    internal val frameTickRunnable = Runnable {
        if (isAttachedToWindow) {
            invalidate()
        }
    }

    internal val hudAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 220L
        interpolator = DecelerateInterpolator()
        addUpdateListener { anim ->
            if (!isAttachedToWindow) return@addUpdateListener
            hudRevealProgress = anim.animatedValue as Float
            invalidate()
        }
    }

    internal val settingsAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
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

    internal var downRawX = 0f
    internal var downRawY = 0f
    internal var lastRawY = 0f
    internal var isDragging = false
    internal var isDraggingFontSlider = false

    internal val glassBasePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    internal val glassAccentPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    internal val glassRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * d
    }
    internal val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.7f * d
    }
    internal val mainTextPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        isFakeBoldText = true
    }
    internal val iconStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    internal val iconFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        pathEffect = CornerPathEffect(2.6f * d)
    }
    internal val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xE6FFFFFF.toInt()
        textSize = 12f * sp
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    internal val swatchPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    // 预缓存毛玻璃 HUD 与逐字流光 LinearGradient + Matrix，消除 60fps 悬浮窗渲染每帧对象分配
    internal var cachedGlassW = -1f
    internal var cachedGlassBottom = -1f
    internal var cachedGlassBaseAlphaTop = -1
    internal var cachedGlassHudTopRgb = 0
    internal var cachedGlassHudBotRgb = 0
    internal var cachedGlassBaseShader: LinearGradient? = null

    internal var cachedAccentLeft = -1f
    internal var cachedAccentRight = -1f
    internal var cachedAccentGlowAlpha = -1
    internal var cachedAccentStartColor = 0
    internal var cachedAccentEndColor = 0
    internal var cachedGlassAccentShader: LinearGradient? = null

    internal var cachedRimBottom = -1f
    internal var cachedRimAlphaWhite = -1
    internal var cachedRimStartColor = 0
    internal var cachedGlassRimShader: LinearGradient? = null

    internal val karaokeGradientPool = com.concept.music.ui.lyric.KaraokeGradientPool()
    internal val desktopGlowTextPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        isFakeBoldText = true
        textAlign = Paint.Align.LEFT
    }
    internal val desktopStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        typeface = Typeface.DEFAULT_BOLD
        isFakeBoldText = true
        textAlign = Paint.Align.LEFT
    }
    internal val oklabLerpScratch6 = FloatArray(6)

    // 播放页同款 420ms 句间平滑过渡、420ms 主题切色插值、指数时间追赶与 4.65 rad/s 间奏呼吸态
    internal var lastSongIdForMotion: String? = null
    internal var smoothedLivePosMs: Long = -1L
    internal var lastDrawNanos: Long = 0L

    internal var activeTransitionKey: String = ""
    internal var activeTransitionLineIdx: Int = -1
    internal var activeTransitionPlan: DesktopLyricLayoutPlan? = null
    internal var prevTransitionPlan: DesktopLyricLayoutPlan? = null
    internal var prevTransitionLineIdx: Int = -1
    internal var lineTransitionStartMs: Long = 0L
    internal var lineTransitionIsPromote: Boolean = false
    internal var lineTransitionDirection: Int = 1 // +1 向上滑入（顺序下行），-1 向下滑入（回拖）

    internal var colorAnimInitialized: Boolean = false
    internal var colorAnimFromStart: Int = 0
    internal var colorAnimFromEnd: Int = 0
    internal var colorAnimTargetStart: Int = 0
    internal var colorAnimTargetEnd: Int = 0
    internal var colorAnimStartMs: Long = 0L

    internal var interludeBreathPhaseRad: Double = 0.0
    internal var interludeBreathAmp: Float = 0f
    internal var cachedDotPrimary: Int = 0
    internal var cachedDotSecondary: Int = 0
    internal var cachedDotInactive: Int = 0
    internal var cachedDotBodies: Array<LinearGradient>? = null
    internal var cachedDotHalos: Array<RadialGradient>? = null
    internal val dotBodyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    internal val dotHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    internal val dotShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    internal val dotShaderMatrix = Matrix()

    internal var cachedReducedMotionCheckMs: Long = 0L
    internal var cachedReducedMotion: Boolean = false

    internal fun isReducedMotionEnabled(nowMs: Long): Boolean {
        if (nowMs - cachedReducedMotionCheckMs > 1_500L) {
            cachedReducedMotionCheckMs = nowMs
            cachedReducedMotion = runCatching {
                Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
            }.getOrDefault(false)
        }
        return cachedReducedMotion
    }

    // 预缓存 6 颗色球 LinearGradient，消除展开设置面板时每帧新建 6 个 Shader 对象
    internal var cachedSwatchStartLeft = -1f
    internal var cachedSwatchStep = -1f
    internal var cachedSwatchRowCy = -1f
    internal var cachedSwatchAlphaInt = -1
    internal var cachedSwatchCoverHex = 0L
    internal var cachedSwatchShaders: Array<LinearGradient?>? = null

    internal fun scaleArgbAlpha(color: Int, factor: Float): Int {
        val baseA = (color ushr 24) and 0xFF
        val outA = (baseA * factor.coerceIn(0f, 1f)).roundToInt().coerceIn(0, 255)
        return (outA shl 24) or (color and 0x00FFFFFF)
    }

    internal fun ensureInterludeDotShaders(primary: Int, secondary: Int, inactive: Int) {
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

    internal val glassRect = RectF()
    internal val tempRect = RectF()
    internal val tempPath = Path()
    internal class HitRegionSlot(
        val rect: RectF = RectF(),
        var action: Int = HIT_NONE,
        var colorScheme: DesktopLyricColorScheme? = null
    )

    companion object {
        internal const val HIT_NONE = 0
        internal const val HIT_LOCK = 1
        internal const val HIT_PLAY_MODE = 2
        internal const val HIT_PREV = 3
        internal const val HIT_PLAY_PAUSE = 4
        internal const val HIT_NEXT = 5
        internal const val HIT_SETTINGS = 6
        internal const val HIT_CLOSE = 7
        internal const val HIT_COLOR_SCHEME = 8
        internal const val HIT_FONT_MINUS = 9
        internal const val HIT_FONT_PLUS = 10
    }

    internal val hitRegionPool = Array(18) { HitRegionSlot() }
    internal var hitRegionCount = 0
    internal var fontSliderTrackRect = RectF()
    internal var cachedFontSizeLabelInt: Int = -1
    internal var cachedFontSizeLabelText: String = ""

    internal fun recordHitRegion(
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

    internal fun dispatchHitAction(slot: HitRegionSlot) {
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
    internal val topHudHeightPx: Float
        get() = 46f * d

    internal val settingsPanelFullHeightPx: Float
        get() = 86f * d

    internal fun singleRowSlotHeightPx(fontSizeSp: Float): Float {
        return (fontSizeSp * sp * 1.44f).coerceAtLeast(24f * d)
    }

    internal fun fixedThreeLineZoneHeightPx(fontSizeSp: Float): Float {
        return singleRowSlotHeightPx(fontSizeSp) * 3f + 8f * d
    }

    fun collapseHudOnLock() {
        setSettingsPanelVisible(false)
        setHudVisible(false)
    }

    internal fun setHudVisible(visible: Boolean) {
        if (showHud == visible) return
        showHud = visible
        if (!visible && showSettingsPanel) {
            setSettingsPanelVisible(false)
        }
        hudAnimator.cancel()
        hudAnimator.setFloatValues(hudRevealProgress, if (visible) 1f else 0f)
        hudAnimator.start()
    }

    internal fun setSettingsPanelVisible(visible: Boolean) {
        if (showSettingsPanel == visible) return
        showSettingsPanel = visible
        settingsAnimator.cancel()
        settingsAnimator.setFloatValues(settingsExpandProgress, if (visible) 1f else 0f)
        settingsAnimator.start()
    }

    internal var lastLayoutFontSize = -1f
    internal var lastLayoutLocked: Boolean? = null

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
            colorAnimFromStart = LyricMotionEngine.lerpOklabArgbZeroAlloc(colorAnimFromStart, colorAnimTargetStart, prevT, oklabLerpScratch6)
            colorAnimFromEnd = LyricMotionEngine.lerpOklabArgbZeroAlloc(colorAnimFromEnd, colorAnimTargetEnd, prevT, oklabLerpScratch6)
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
            LyricMotionEngine.lerpOklabArgbZeroAlloc(colorAnimFromStart, colorAnimTargetStart, colorEased, oklabLerpScratch6)
        } else targetStartColor
        val endColor = if (isColorTransitioning) {
            LyricMotionEngine.lerpOklabArgbZeroAlloc(colorAnimFromEnd, colorAnimTargetEnd, colorEased, oklabLerpScratch6)
        } else targetEndColor
        if (!isColorTransitioning) {
            colorAnimFromStart = targetStartColor
            colorAnimFromEnd = targetEndColor
            colorAnimStartMs = 0L
        }
        val unplayedAlphaInt = (st.effectiveUnplayedAlpha * 255f).roundToInt().coerceIn(0, 255)
        val unplayedColor = (st.effectiveUnplayedHex.toInt() and 0x00FFFFFF) or (unplayedAlphaInt shl 24)
        val strokeColor = scheme.strokeHex.toInt()
        val hudTopRgb = st.effectiveHudTopHex.toInt() and 0x00FFFFFF
        val hudBotRgb = st.effectiveHudBottomHex.toInt() and 0x00FFFFFF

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
                cachedGlassBaseAlphaTop != baseAlphaTop ||
                cachedGlassHudTopRgb != hudTopRgb ||
                cachedGlassHudBotRgb != hudBotRgb
            ) {
                cachedGlassW = w
                cachedGlassBottom = panelBottom
                cachedGlassBaseAlphaTop = baseAlphaTop
                cachedGlassHudTopRgb = hudTopRgb
                cachedGlassHudBotRgb = hudBotRgb
                cachedGlassBaseShader = LinearGradient(
                    0f, panelTop, 0f, panelBottom,
                    (baseAlphaTop shl 24) or hudTopRgb,
                    (baseAlphaBot shl 24) or hudBotRgb,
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

    internal var cachedPlanCurrentLine: LyricLine? = null
    internal var cachedPlanNextLine: LyricLine? = null
    internal var cachedPlanFallbackTitle: String = ""
    internal var cachedPlanShowTranslation: Boolean = true
    internal var cachedPlanMaxUnits: Float = -1f
    internal var cachedPlanSlotH: Float = -1f
    internal var cachedLayoutPlan: DesktopLyricLayoutPlan? = null

    internal fun obtainCachedLayoutPlan(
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
    internal fun drawUnifiedAnimatedLyricRow(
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
        val spec = LyricMotionSpec.DESKTOP_OVERLAY
        val shadowR = LyricMotionEngine.DESKTOP_SHADOW_RADIUS_DP * d
        val shadowDy = LyricMotionEngine.DESKTOP_SHADOW_DY_DP * d
        // 阴影 alpha 严格 < 255，确保 Android HWUI setShadowLayer 独立采用 shadowColor 透明度且绝不与 Shader 混用
        val baseShadowAlpha = LyricMotionEngine.computeDesktopReadabilityShadowAlpha(
            glowAlpha = 0f,
            rowAlpha = alphaClamped,
            spec = spec
        )
        val effShadow = LyricMotionEngine.withAlphaArgb(shadowColor, baseShadowAlpha)

        val needsRowScale = abs(rowScale - 1f) > 0.001f
        if (needsRowScale) {
            canvas.save()
            canvas.scale(rowScale, rowScale, width * 0.5f, rowCenterY)
        }
        try {
            // 若该行包含逐字时间戳且处于激活唱诵状态，直接复用 LyricMotionEngine.drawKaraokePhraseRun（与歌词播放页 100% 同源）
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
                if (row.cachedGlyphWidthsPx == null ||
                    row.cachedWordLeftsPx == null ||
                    row.cachedGlyphWidthsPx!!.size != row.words.size ||
                    abs(row.cachedGlyphFontSizePx - fontSizePx) > 0.05f
                ) {
                    // 行内局部坐标（0f 起算），水平居中与超长行平滑跟唱平移零缓存失效、零分配
                    val gWidths = FloatArray(row.words.size)
                    val lefts = FloatArray(row.words.size)
                    var cx = 0f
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
                    row.cachedPhraseRuns = LyricMotionEngine.computePhraseRuns(
                        words = row.words,
                        wordLeftsPx = lefts,
                        wordWidthsPx = widths,
                        wordGlyphWidthsPx = gWidths,
                        spec = spec
                    )
                }

                val visualW = row.cachedVisualWordsWidthPx.coerceAtLeast(1f)
                val lefts = row.cachedWordLeftsPx!!
                val gWidths = row.cachedGlyphWidthsPx!!
                val runs = row.cachedPhraseRuns
                val glowTint = LyricMotionEngine.lerpArgb(startColor, endColor, LyricMotionEngine.GLOW_TINT_MIX)
                desktopGlowTextPaint.textSize = fontSizePx
                desktopGlowTextPaint.typeface = mainTextPaint.typeface

                val isOverflowRow = visualW > maxWidthPx * 1.04f
                val baseX = if (!isOverflowRow) {
                    ((width - visualW) * 0.5f).coerceAtLeast(16f * d)
                } else {
                    var activeCursorX = 0f
                    for (i in row.words.indices) {
                        val wItem = row.words[i]
                        val ww = widths[i]
                        val p = when {
                            wItem.durationMs > 0L -> ((posMs - wItem.startTimeMs).toFloat() / wItem.durationMs.toFloat()).coerceIn(0f, 1f)
                            posMs >= wItem.startTimeMs -> 1f
                            else -> 0f
                        }
                        if (p > 0f) {
                            activeCursorX = lefts[i] + ww * p
                        } else {
                            break
                        }
                    }
                    val viewLeft = (width - maxWidthPx) * 0.5f
                    val maxPan = (visualW - maxWidthPx).coerceAtLeast(0f)
                    viewLeft - (activeCursorX - maxWidthPx * 0.5f).coerceIn(0f, maxPan)
                }

                canvas.save()
                if (isOverflowRow) {
                    val clipLeft = ((width - maxWidthPx) * 0.5f - 6f * d).coerceAtLeast(0f)
                    val clipRight = ((width + maxWidthPx) * 0.5f + 6f * d).coerceAtMost(width.toFloat())
                    val vBleed = fontSizePx * 1.8f + 16f * d
                    canvas.clipRect(clipLeft, rowCenterY - vBleed, clipRight, rowCenterY + vBleed)
                }
                canvas.translate(baseX, 0f)
                try {
                    val cullViewportW = if (isOverflowRow) width.toFloat() else Float.POSITIVE_INFINITY
                    for (run in runs) {
                        LyricMotionEngine.drawKaraokePhraseRun(
                            canvas = canvas,
                            run = run,
                            words = row.words,
                            wordLeftsPx = lefts,
                            wordWidthsPx = widths,
                            wordGlyphWidthsPx = gWidths,
                            posMs = posMs,
                            baselineY = baselineY,
                            fontSizePx = fontSizePx,
                            density = d,
                            startColor = effStart,
                            endColor = effEnd,
                            unplayedColor = effUnplayed,
                            glowTintColor = glowTint,
                            spec = spec,
                            gradientPool = karaokeGradientPool,
                            textPaint = mainTextPaint,
                            glowPaint = desktopGlowTextPaint,
                            reducedMotion = reducedMotion,
                            rowAlpha = alphaClamped,
                            readabilityShadowColor = shadowColor,
                            strokePaint = desktopStrokePaint,
                            cullOffsetX = baseX,
                            cullViewportWidth = cullViewportW
                        )
                    }
                } finally {
                    canvas.restore()
                }
                return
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

            var usesShader = false
            if (row.isActiveKaraoke && posMs >= 0L && row.lineDurationMs > 0L) {
                val clampP = ((posMs - row.lineStartTimeMs).toFloat() / row.lineDurationMs.toFloat()).coerceIn(0f, 1f)
                if (clampP <= 0.001f) {
                    mainTextPaint.shader = null
                    mainTextPaint.color = effUnplayed
                } else if (clampP >= 0.999f) {
                    mainTextPaint.shader = null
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
                    usesShader = true
                }
            } else if (row.isTranslation) {
                // 与播放页严格一致：激活行译文着主高亮色 @ 0.90f，260ms 平滑显色
                val dimTrans = LyricMotionEngine.withAlphaArgb(unplayedColor, 0.72f)
                val activeTrans = LyricMotionEngine.withAlphaArgb(startColor, LyricMotionEngine.TRANSLATION_LINE_ALPHA)
                val blended = LyricMotionEngine.lerpArgb(dimTrans, activeTrans, translationColorMix)
                mainTextPaint.shader = null
                mainTextPaint.color = scaleArgbAlpha(blended, alphaClamped)
            } else {
                mainTextPaint.shader = null
                mainTextPaint.color = if (row.isActiveKaraoke) {
                    effStart
                } else {
                    // 下一句预读：行级 alpha 已乘以 SECONDARY_LINE_ALPHA (0.58f)，本体使用纯未唱 RGB 保留清透预读感
                    scaleArgbAlpha((unplayedColor and 0x00FFFFFF) or (0xFF shl 24), alphaClamped)
                }
            }

            // Pass 0A（整行非逐字/译文/预读行同步施加圆润微描边，严格与 Shader 分离确保纯白背景锐利可读）
            val baseStrokeAlpha = LyricMotionEngine.computeDesktopStrokeAlpha(
                glowAlpha = 0f,
                rowAlpha = alphaClamped,
                spec = spec
            )
            if (baseStrokeAlpha > 0.01f) {
                desktopStrokePaint.shader = null
                desktopStrokePaint.clearShadowLayer()
                desktopStrokePaint.textSize = fontSizePx
                desktopStrokePaint.typeface = mainTextPaint.typeface
                desktopStrokePaint.isFakeBoldText = mainTextPaint.isFakeBoldText
                desktopStrokePaint.strokeWidth = LyricMotionEngine.computeDesktopStrokeWidthPx(fontSizePx, d)
                desktopStrokePaint.color = LyricMotionEngine.withAlphaArgb(shadowColor, baseStrokeAlpha)
                canvas.drawText(displayText, startX, baselineY, desktopStrokePaint)
            }

            if (usesShader) {
                // 铁律：Shader 本体与阴影严格分离，避免 HWUI BlurDrawLooper 将渐变色错误渲染为整行彩色光晕
                if (baseShadowAlpha > 0.01f) {
                    desktopGlowTextPaint.shader = null
                    desktopGlowTextPaint.textSize = fontSizePx
                    desktopGlowTextPaint.typeface = mainTextPaint.typeface
                    desktopGlowTextPaint.color = (0x04 shl 24) or (shadowColor and 0x00FFFFFF)
                    desktopGlowTextPaint.setShadowLayer(shadowR, 0f, shadowDy, effShadow)
                    canvas.drawText(displayText, startX, baselineY, desktopGlowTextPaint)
                    desktopGlowTextPaint.clearShadowLayer()
                }
                mainTextPaint.clearShadowLayer()
            } else {
                mainTextPaint.setShadowLayer(shadowR, 0f, shadowDy, effShadow)
            }
            canvas.drawText(displayText, startX, baselineY, mainTextPaint)
        } finally {
            mainTextPaint.shader = null
            mainTextPaint.clearShadowLayer()
            desktopGlowTextPaint.clearShadowLayer()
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
    internal fun drawInterludeBreathingDots(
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

            if (hwAccel) {
                val dotShadowA = (0.52f * (1f - 0.72f * st.glowStrength)).coerceIn(0f, 0.55f)
                if (dotShadowA > 0.02f) {
                    dotShadowPaint.shader = null
                    dotShadowPaint.color = (0x04 shl 24) or (shadowColor and 0x00FFFFFF)
                    dotShadowPaint.setShadowLayer(
                        2.0f * d,
                        0f,
                        0.8f * d,
                        LyricMotionEngine.withAlphaArgb(shadowColor, dotShadowA)
                    )
                    canvas.drawCircle(cx, cy, r, dotShadowPaint)
                }
            }

            if (st.glowStrength > 0.01f) {
                val haloIdx = ((st.crestSecondaryMix / 0.78f) * (halos.size - 1)).roundToInt().coerceIn(0, halos.lastIndex)
                val haloR = (r * (2.15f + 0.55f * st.glowStrength)).coerceAtLeast(r + 1f)
                dotShaderMatrix.setScale(haloR, haloR)
                dotShaderMatrix.postTranslate(cx, cy)
                val haloShader = halos[haloIdx]
                haloShader.setLocalMatrix(dotShaderMatrix)
                dotHaloPaint.shader = haloShader
                dotHaloPaint.alpha = (st.glowStrength.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
                canvas.drawCircle(cx, cy, haloR, dotHaloPaint)
            }

            val bodyIdx = ((st.crestSecondaryMix / 0.78f) * (bodies.size - 1)).roundToInt().coerceIn(0, bodies.lastIndex)
            val bodyShader = bodies[bodyIdx]
            val xLeft = cx - r
            val gStart = xLeft + st.gradStartRatio * diam
            val gSpan = ((st.gradEndRatio - st.gradStartRatio) * diam).coerceAtLeast(0.5f)
            dotShaderMatrix.setScale(gSpan, 1f)
            dotShaderMatrix.postTranslate(gStart, 0f)
            bodyShader.setLocalMatrix(dotShaderMatrix)
            // 严禁在带 Shader 的 dotBodyPaint 上设置 ShadowLayer（防止 HWUI BlurDrawLooper 用渐变色污染底影）
            dotBodyPaint.clearShadowLayer()
            dotBodyPaint.shader = bodyShader
            dotBodyPaint.alpha = 255
            canvas.drawCircle(cx, cy, r, dotBodyPaint)
        }
        dotShadowPaint.clearShadowLayer()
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
