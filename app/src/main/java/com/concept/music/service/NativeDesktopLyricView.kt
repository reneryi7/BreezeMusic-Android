package com.concept.music.service

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.CornerPathEffect
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.widget.Toast
import com.concept.music.data.model.LyricLine
import com.concept.music.ui.viewmodel.PlayMode
import kotlin.math.PI
import kotlin.math.abs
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
    private val mainTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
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

    private val karaokeMatrix = Matrix()
    private var cachedKaraokeStartColor = 0
    private var cachedKaraokeEndColor = 0
    private var cachedKaraokeUnplayedColor = 0
    private var cachedKaraokeUnitShader: LinearGradient? = null

    // 预缓存 6 颗色球 LinearGradient，消除展开设置面板时 60fps 每帧新建 6 个 Shader 对象
    private var cachedSwatchStartLeft = -1f
    private var cachedSwatchStep = -1f
    private var cachedSwatchRowCy = -1f
    private var cachedSwatchAlphaInt = -1
    private var cachedSwatchCoverHex = 0L
    private var cachedSwatchShaders: Array<LinearGradient?>? = null

    private fun obtainKaraokeUnitShader(startColor: Int, endColor: Int, unplayedColor: Int): LinearGradient {
        val existing = cachedKaraokeUnitShader
        if (existing != null &&
            cachedKaraokeStartColor == startColor &&
            cachedKaraokeEndColor == endColor &&
            cachedKaraokeUnplayedColor == unplayedColor
        ) {
            return existing
        }
        return LinearGradient(
            0f, 0f, 1f, 0f,
            intArrayOf(startColor, endColor, unplayedColor, unplayedColor),
            floatArrayOf(0f, 0.34f, 0.66f, 1f),
            Shader.TileMode.CLAMP
        ).also {
            cachedKaraokeStartColor = startColor
            cachedKaraokeEndColor = endColor
            cachedKaraokeUnplayedColor = unplayedColor
            cachedKaraokeUnitShader = it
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
        val totalH = (topHudHeightPx + lyricZoneH + extraSettingsH + 10f * d).roundToInt()
        setMeasuredDimension(w, totalH)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        hitRegionCount = 0
        fontSliderTrackRect.setEmpty()

        val st = SystemLyricBridge.state.value
        val scheme = st.desktopColorScheme
        val startColor = st.effectivePlayedStartHex.toInt()
        val endColor = st.effectivePlayedEndHex.toInt()
        val unplayedColor = (scheme.unplayedHex.toInt() and 0x00FFFFFF) or (0xE8 shl 24)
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

        // 2. 实时插值播放进度（60/120fps 逐字流光 + 单字弹性上浮 + 前奏呼吸波点）
        val basePos = SystemLyricBridge.currentPositionMsSnapshot
        val elapsed = if (SystemLyricBridge.isPlayingSnapshot && SystemLyricBridge.lastPositionSyncRealtimeMs > 0L) {
            (android.os.SystemClock.elapsedRealtime() - SystemLyricBridge.lastPositionSyncRealtimeMs).coerceIn(0L, 260L)
        } else 0L
        val livePosMs = basePos + (elapsed * SystemLyricBridge.playbackSpeedSnapshot).toLong()

        val lyricData = SystemLyricBridge.currentLyricSnapshot
        val lines = lyricData.lines
        val safeIdx = SystemLyricBridge.currentLineIndexSnapshot.coerceIn(0, (lines.size - 1).coerceAtLeast(0))
        val currentLine = lines.getOrNull(safeIdx)
        val nextLine = lines.getOrNull(safeIdx + 1)
        val song = SystemLyricBridge.currentSongSnapshot
        val fallbackTitle = if (currentLine == null) {
            if (song != null) "${song.title} - ${song.artist}" else "微风音乐 · 酷狗概念版"
        } else {
            ""
        }

        val mainFontSizePx = st.desktopFontSize * sp
        val subFontSizePx = (st.desktopFontSize * 0.82f).coerceAtLeast(13f) * sp
        val availableTextWidth = (w - sideMargin * 2f - 28f * d).coerceAtLeast(160f * d)
        val maxVisualUnits = (availableTextWidth / mainFontSizePx).coerceAtLeast(10f)

        val layoutPlan = obtainCachedLayoutPlan(
            currentLine = currentLine,
            nextLine = nextLine,
            fallbackTitle = fallbackTitle,
            showTranslation = st.desktopShowTranslation,
            maxVisualUnitsPerLine = maxVisualUnits,
            singleRowSlotHeightPx = singleSlotH
        )

        // 绘制三行恒定高度容器内的歌词行（短句两行插空垂直居中，长句自然三行）
        for (row in layoutPlan.rows) {
            val rowCenterY = lyricZoneTop + lyricZoneH * row.verticalCenterFraction
            val fontPx = if (row.isSecondaryRow) subFontSizePx else mainFontSizePx
            val baselineY = rowCenterY + fontPx * 0.34f
            drawUnifiedAnimatedLyricRow(
                canvas = canvas,
                row = row,
                posMs = if (row.isActiveKaraoke) livePosMs else -1L,
                baselineY = baselineY,
                fontSizePx = fontPx,
                maxWidthPx = availableTextWidth,
                startColor = startColor,
                endColor = endColor,
                unplayedColor = unplayedColor,
                shadowColor = strokeColor
            )
        }

        // 前奏 / 长间奏三点流光呼吸波点指示（与 App 内歌词动效统一）
        val interludeProgress = if (lyricData.hasInterludeCandidateAt(safeIdx)) {
            lyricData.getInterludeProgressAt(livePosMs, safeIdx)
        } else {
            -1f
        }
        if (interludeProgress >= 0f) {
            drawInterludeBreathingDots(
                canvas = canvas,
                centerX = w / 2f,
                centerY = lyricZoneTop + 8f * d,
                progress = interludeProgress,
                accentColor = startColor
            )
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

        // 仅在屏幕亮起、视图可见且当前处于真实逐字/行级扫光窗口或间奏呼吸期时对齐 VSYNC 刷新；
        // 静态间隙（未开唱前 / 句间停顿无呼吸点 / 末句唱完）精确休眠或停帧，消除无意义 60fps 空绘
        removeCallbacks(frameTickRunnable)
        if (SystemLyricBridge.isPlayingSnapshot &&
            isAttachedToWindow &&
            isShown &&
            windowVisibility == VISIBLE &&
            SystemLyricBridge.isScreenInteractive(context)
        ) {
            if (interludeProgress >= 0f) {
                postInvalidateOnAnimation()
            } else {
                var needsActiveVsync = false
                var earliestFutureStartMs = Long.MAX_VALUE
                for (row in layoutPlan.rows) {
                    if (!row.isActiveKaraoke) continue
                    val rowStart: Long
                    val rowEnd: Long
                    if (row.words.isNotEmpty()) {
                        rowStart = row.words.first().startTimeMs
                        val lastW = row.words.last()
                        rowEnd = lastW.startTimeMs + lastW.durationMs.coerceAtLeast(1L)
                    } else if (row.lineDurationMs > 0L) {
                        rowStart = row.lineStartTimeMs
                        rowEnd = row.lineStartTimeMs + row.lineDurationMs
                    } else {
                        continue
                    }
                    if (livePosMs in (rowStart - 24L)..(rowEnd + 48L)) {
                        needsActiveVsync = true
                        break
                    } else if (livePosMs < rowStart - 24L && rowStart < earliestFutureStartMs) {
                        earliestFutureStartMs = rowStart
                    }
                }
                if (needsActiveVsync) {
                    postInvalidateOnAnimation()
                } else {
                    val speed = SystemLyricBridge.playbackSpeedSnapshot.coerceIn(0.5f, 2.0f)
                    if (earliestFutureStartMs in (livePosMs + 1L) until Long.MAX_VALUE) {
                        val waitMs = (((earliestFutureStartMs - livePosMs - 16L) / speed).toLong()).coerceIn(16L, 1_500L)
                        postDelayed(frameTickRunnable, waitMs)
                    } else if (lyricData.hasInterludeCandidateAt(safeIdx)) {
                        // 等待进入句尾间奏呼吸点起点（避免 60fps 空转）
                        val curLineEnd = currentLine?.let { l ->
                            if (l.words.isNotEmpty()) l.effectiveEndTimeMs
                            else if (lyricData.isKrc && l.durationMs > 0L) l.startTimeMs + l.durationMs
                            else -1L
                        } ?: -1L
                        if (curLineEnd > livePosMs) {
                            val waitMs = (((curLineEnd - livePosMs) / speed).toLong()).coerceIn(24L, 1_500L)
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
     * 绘制与 App 内动效统一的 KRC 逐字流光 + 唱诵单字正弦波弹性上浮行（预缓存行文本，消除 onDraw 每帧字符串拼接分配）
     */
    private fun drawUnifiedAnimatedLyricRow(
        canvas: Canvas,
        row: DesktopLyricRenderRow,
        posMs: Long,
        baselineY: Float,
        fontSizePx: Float,
        maxWidthPx: Float,
        startColor: Int,
        endColor: Int,
        unplayedColor: Int,
        shadowColor: Int
    ) {
        mainTextPaint.textSize = fontSizePx
        mainTextPaint.shader = null
        mainTextPaint.setShadowLayer(5.2f * d, 0f, 1.8f * d, shadowColor)

        // 若该行包含逐字时间戳且处于激活唱诵状态，逐词绘制流光渐变与弹性上浮跃动（词宽按字号缓存 + 单位 Shader 矩阵变换零分配）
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
                row.cachedWordWidthsPx = measured
                row.cachedTotalWordsWidthPx = sumW.coerceAtLeast(1f)
                row.cachedMeasuredFontSizePx = fontSizePx
                widths = measured
            }
            val totalW = row.cachedTotalWordsWidthPx.coerceAtLeast(1f)
            if (totalW <= maxWidthPx * 1.04f) {
                var cursorX = ((width - totalW) / 2f).coerceAtLeast(16f * d)
                for (idx in row.words.indices) {
                    val word = row.words[idx]
                    val wordW = widths[idx]
                    val wordProgress = when {
                        word.durationMs > 0L -> ((posMs - word.startTimeMs).toFloat() / word.durationMs.toFloat()).coerceIn(0f, 1f)
                        posMs >= word.startTimeMs -> 1f
                        else -> 0f
                    }
                    val isSinging = wordProgress in 0.01f..0.99f
                    val wave = if (isSinging) sin(wordProgress * PI.toFloat()) else 0f
                    val floatOffsetY = -2.4f * d * wave

                    when {
                        wordProgress <= 0f -> {
                            mainTextPaint.shader = null
                            mainTextPaint.color = unplayedColor
                            mainTextPaint.setShadowLayer(5.0f * d, 0f, 1.6f * d, shadowColor)
                        }
                        wordProgress >= 1f -> {
                            mainTextPaint.shader = null
                            mainTextPaint.color = startColor
                            mainTextPaint.setShadowLayer(5.5f * d, 0f, 1.6f * d, shadowColor)
                        }
                        else -> {
                            val safeWordW = wordW.coerceAtLeast(1f)
                            val bandW = safeWordW
                            val shaderOriginX = cursorX + safeWordW * wordProgress - bandW * 0.5f
                            val unitShader = obtainKaraokeUnitShader(startColor, endColor, unplayedColor)
                            karaokeMatrix.setScale(bandW, 1f)
                            karaokeMatrix.postTranslate(shaderOriginX, 0f)
                            unitShader.setLocalMatrix(karaokeMatrix)
                            mainTextPaint.shader = unitShader
                            if (word.durationMs >= 700L) {
                                mainTextPaint.setShadowLayer(8f * d * wave + 4f * d, 0f, 1f * d, startColor)
                            } else {
                                mainTextPaint.setShadowLayer(5.2f * d, 0f, 1.6f * d, shadowColor)
                            }
                        }
                    }
                    canvas.drawText(word.text, cursorX, baselineY + floatOffsetY, mainTextPaint)
                    cursorX += wordW
                }
                mainTextPaint.shader = null
                return
            }
        }

        // 整行平滑渐变扫光回退渲染（截断文本与行宽按字号/容器宽度缓存）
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
            if (clampP <= 0.005f) {
                mainTextPaint.color = unplayedColor
            } else if (clampP >= 0.995f) {
                mainTextPaint.color = startColor
            } else {
                val bandW = (textW * 0.36f).coerceAtLeast(1f)
                val shaderOriginX = startX + textW * clampP - bandW * 0.5f
                val unitShader = obtainKaraokeUnitShader(startColor, endColor, unplayedColor)
                karaokeMatrix.setScale(bandW, 1f)
                karaokeMatrix.postTranslate(shaderOriginX, 0f)
                unitShader.setLocalMatrix(karaokeMatrix)
                mainTextPaint.shader = unitShader
            }
        } else {
            val secondaryAlpha = if (row.isSecondaryRow) 0xCC else 0xF2
            mainTextPaint.color = if (row.isActiveKaraoke) {
                startColor
            } else {
                (unplayedColor and 0x00FFFFFF) or (secondaryAlpha shl 24)
            }
        }

        canvas.drawText(displayText, startX, baselineY, mainTextPaint)
        mainTextPaint.shader = null
    }

    private fun drawInterludeBreathingDots(
        canvas: Canvas,
        centerX: Float,
        centerY: Float,
        progress: Float,
        accentColor: Int
    ) {
        val spacing = 10f * d
        for (i in 0..2) {
            val dotPhase = ((progress * 3f) - i * 0.35f).coerceIn(0f, 1f)
            val pulse = sin(dotPhase * PI.toFloat()).coerceIn(0.25f, 1f)
            val alpha = (pulse * 230).roundToInt().coerceIn(50, 240)
            swatchPaint.color = (alpha shl 24) or (accentColor and 0x00FFFFFF)
            val radius = (2.4f + 1.2f * pulse) * d
            canvas.drawCircle(centerX + (i - 1) * spacing, centerY, radius, swatchPaint)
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
