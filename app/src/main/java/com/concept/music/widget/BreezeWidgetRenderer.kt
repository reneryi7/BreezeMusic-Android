package com.concept.music.widget

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import com.concept.music.ui.viewmodel.PlayMode
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal enum class BreezeWidgetControlIcon {
    PREV,
    NEXT,
    FAVORITE_OFF,
    FAVORITE_ON,
    PLAY_MODE_LIST,
    PLAY_MODE_SINGLE,
    PLAY_MODE_SHUFFLE
}

/**
 * 原生 Android Canvas 离屏精绘引擎（供桌面 RemoteViews 与设置页「桌面小组件工坊」1:1 像素同源共用）：
 * - 圆润饱满现代美学：26–28dp 丰盈外圆角、22% 同心大圆角专辑封套、三点漫反射氛围光感与丝绒玻璃微光；
 * - 精准演进三大 App 原生视觉图腾：黑胶封套舞台、旋转 45° 菱形棱镜光晕、水彩队列三叠卡；
 * - 纯粹无框 UI 图标（收藏红心 / 上一首 / 下一首 / 播放模式零圆框、零外框）搭配丝绒立体可变形主播放核心
 *   （暂停态饱满圆卵 / 播放态圆润软方 Squircle），彻底摒弃卡顿跳变的条形进度条。
 */
internal object BreezeWidgetRenderer {

    /**
     * 绘制小组件全幅背景底图（严格控制像素规模，防止 RemoteViews Binder 内存超限）。
     * - clipToSystemOutline = true（Android 12+ 桌面宿主）：满铺直角底图交由宿主 @android:id/background +
     *   @android:dimen/system_app_widget_background_radius 硬件 Outline 实时裁切，避免双层圆角穿帮；
     * - clipToSystemOutline = false（Android 8–11 与应用内工坊实时预览）：离屏精绘饱满大圆角与柔雾顶光。
     */
    fun renderCardBackground(
        widthPx: Int,
        heightPx: Int,
        cornerRadiusPx: Float,
        style: BreezeWidgetStyle,
        palette: BreezeWidgetPalette,
        coverBitmap: Bitmap?,
        backgroundAlpha: Float,
        isStage4x4: Boolean = false,
        clipToSystemOutline: Boolean = false
    ): Bitmap {
        val w = widthPx.coerceIn(64, 520)
        val h = heightPx.coerceIn(48, 520)
        val alphaFactor = backgroundAlpha.coerceIn(
            BreezeWidgetConfig.MIN_BG_ALPHA,
            BreezeWidgetConfig.MAX_BG_ALPHA
        )
        val output = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(output)
        val rect = RectF(0f, 0f, w.toFloat(), h.toFloat())
        val radius = cornerRadiusPx.coerceIn(10f, min(w, h) * 0.48f)

        canvas.save()
        if (!clipToSystemOutline) {
            val clipPath = Path().apply {
                addRoundRect(rect, radius, radius, Path.Direction.CW)
            }
            canvas.clipPath(clipPath)
        }

        // 1. 丝绒基底渐变画布
        val basePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                withAlpha(palette.cardBase, alphaFactor),
                withAlpha(palette.cardGradientEnd, alphaFactor),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(rect, basePaint)

        when (style) {
            BreezeWidgetStyle.VINYL_SLEEVE -> {
                drawVinylSleeveBackdropGlows(canvas, w.toFloat(), h.toFloat(), palette, alphaFactor, isStage4x4)
            }
            BreezeWidgetStyle.AURORA_COVER -> {
                drawAuroraBackdrop(canvas, w.toFloat(), h.toFloat(), palette, coverBitmap, alphaFactor, isStage4x4)
            }
            BreezeWidgetStyle.WATERCOLOR_STACK -> {
                drawWatercolorStackBackdrop(canvas, w.toFloat(), h.toFloat(), palette, alphaFactor, isStage4x4)
            }
        }

        // 2. 4×4 沉浸唱片台专属：顶部柔光聚焦 + 底部无边框极柔雾沉降（彻底去除硬分隔线）
        if (isStage4x4) {
            drawStage4x4ArchitecturalDepth(canvas, w.toFloat(), h.toFloat(), palette, alphaFactor)
        }

        // 3. 克制温润的顶部丝绸柔光边（塑造饱满微凸玻璃质感，拒绝廉价全周硬框线）
        if (clipToSystemOutline) {
            val topGlowHeight = max(2.4f, min(w, h) * 0.026f)
            val topSheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    0f, 0f, 0f, topGlowHeight,
                    withAlpha(palette.hairlineHighlight, alphaFactor * 0.78f),
                    0x00000000,
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, w.toFloat(), topGlowHeight, topSheenPaint)
        } else {
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.style = Paint.Style.STROKE
                strokeWidth = max(1.1f, min(w, h) * 0.0055f)
                shader = LinearGradient(
                    0f, 0f, 0f, h * 0.65f,
                    withAlpha(palette.hairlineHighlight, alphaFactor * 0.85f),
                    0x00000000,
                    Shader.TileMode.CLAMP
                )
            }
            val inset = strokePaint.strokeWidth * 0.5f
            canvas.drawRoundRect(
                RectF(inset, inset, w - inset, h - inset),
                (radius - inset).coerceAtLeast(6f),
                (radius - inset).coerceAtLeast(6f),
                strokePaint
            )
        }

        canvas.restore()
        return output
    }

    private fun drawStage4x4ArchitecturalDepth(
        canvas: Canvas,
        w: Float,
        h: Float,
        palette: BreezeWidgetPalette,
        alphaFactor: Float
    ) {
        // 顶部左侧唱片区柔光聚焦晕
        val spotAlpha = (if (palette.isDarkSurface) 0.26f else 0.16f) * alphaFactor
        val spotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.25f, h * 0.22f, w * 0.64f,
                intArrayOf(
                    withAlpha(palette.accentPrimary, spotAlpha),
                    withAlpha(palette.accentSecondary, spotAlpha * 0.34f),
                    0x00000000
                ),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h * 0.68f, spotPaint)

        // 底部播控区无边框极柔雾气韵沉降（零硬线、零方框）
        val dockTop = h * 0.72f
        val dockPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = if (palette.isDarkSurface) {
                LinearGradient(
                    0f, dockTop, 0f, h,
                    intArrayOf(
                        0x00000000,
                        withAlpha(Color(0xFF050812), 0.20f * alphaFactor),
                        withAlpha(Color(0xFF040710), 0.34f * alphaFactor)
                    ),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP
                )
            } else {
                LinearGradient(
                    0f, dockTop, 0f, h,
                    intArrayOf(
                        0x00FFFFFF,
                        withAlpha(Color(0xFFFFFFFF), 0.42f * alphaFactor),
                        withAlpha(Color(0xFFF6F9FF), 0.68f * alphaFactor)
                    ),
                    floatArrayOf(0f, 0.45f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
        }
        canvas.drawRect(0f, dockTop, w, h, dockPaint)
    }

    private fun drawVinylSleeveBackdropGlows(
        canvas: Canvas,
        w: Float,
        h: Float,
        palette: BreezeWidgetPalette,
        alphaFactor: Float,
        isStage4x4: Boolean
    ) {
        val boost = if (isStage4x4) 1.12f else 1.0f
        val g1Alpha = (if (palette.isDarkSurface) 0.38f else 0.20f) * boost
        val g2Alpha = (if (palette.isDarkSurface) 0.28f else 0.16f) * boost
        val g3Alpha = (if (palette.isDarkSurface) 0.18f else 0.12f) * boost

        // 左侧封面区主氛围漫反射
        val glow1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.22f, h * 0.42f, max(w, h) * 0.72f,
                intArrayOf(withAlpha(palette.glowPrimary, g1Alpha * alphaFactor), 0x00000000),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        // 右上角冷暖呼吸过渡晕
        val glow2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.88f, h * 0.16f, max(w, h) * 0.66f,
                intArrayOf(withAlpha(palette.glowSecondary, g2Alpha * alphaFactor), 0x00000000),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        // 右下角微光托底
        val glow3 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.76f, h * 0.92f, max(w, h) * 0.58f,
                intArrayOf(withAlpha(palette.glowTertiary, g3Alpha * alphaFactor), 0x00000000),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, glow1)
        canvas.drawRect(0f, 0f, w, h, glow2)
        canvas.drawRect(0f, 0f, w, h, glow3)
    }

    private fun drawAuroraBackdrop(
        canvas: Canvas,
        w: Float,
        h: Float,
        palette: BreezeWidgetPalette,
        coverBitmap: Bitmap?,
        alphaFactor: Float,
        isStage4x4: Boolean
    ) {
        // 封面快速软模糊柔光铺底（纯 Kotlin BoxBlur 3x 迭代，全版本零 RenderScript 依赖）
        if (coverBitmap != null && !coverBitmap.isRecycled) {
            val blurred = createFastBlurredBackdrop(coverBitmap)
            if (blurred != null) {
                val baseCoverOpacity = if (palette.isDarkSurface) {
                    if (isStage4x4) 0.68f else 0.60f
                } else {
                    if (isStage4x4) 0.32f else 0.28f
                }
                val coverPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    alpha = (baseCoverOpacity * alphaFactor * 255f).roundToInt().coerceIn(0, 255)
                }
                val dst = RectF(0f, 0f, w, h)
                val src = computeCenterCropSrcRect(blurred.width, blurred.height, w, h)
                canvas.drawBitmap(blurred, src, dst, coverPaint)
                blurred.recycle()
            }
        }

        // 三色有机流体极光光斑
        val meshAlpha = (if (palette.isDarkSurface) 0.44f else 0.26f) * alphaFactor
        val orbs = listOf(
            Triple(w * 0.16f, h * 0.22f, palette.glowPrimary),
            Triple(w * 0.86f, h * 0.24f, palette.glowSecondary),
            Triple(w * 0.54f, h * 0.90f, palette.glowTertiary)
        )
        orbs.forEach { (cx, cy, color) ->
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    cx, cy, max(w, h) * 0.68f,
                    intArrayOf(withAlpha(color, meshAlpha), 0x00000000),
                    floatArrayOf(0f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, w, h, p)
        }

        // 方向性丝绒可读性保护层（保留封面区色彩生命力，柔和加深文字与无框图标区对比度）
        val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = if (palette.isDarkSurface) {
                LinearGradient(
                    0f, 0f, w, h,
                    intArrayOf(
                        withAlpha(Color(0xFF0A0F1D), 0.34f * alphaFactor),
                        withAlpha(Color(0xFF0A101E), 0.54f * alphaFactor),
                        withAlpha(Color(0xFF080D19), 0.66f * alphaFactor)
                    ),
                    floatArrayOf(0f, 0.52f, 1f),
                    Shader.TileMode.CLAMP
                )
            } else {
                LinearGradient(
                    0f, 0f, w, h,
                    intArrayOf(
                        withAlpha(Color(0xFFFFFFFF), 0.68f * alphaFactor),
                        withAlpha(Color(0xFFF6F9FF), 0.78f * alphaFactor),
                        withAlpha(Color(0xFFF1F6FF), 0.84f * alphaFactor)
                    ),
                    floatArrayOf(0f, 0.55f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
        }
        canvas.drawRect(0f, 0f, w, h, scrimPaint)
    }

    private fun drawWatercolorStackBackdrop(
        canvas: Canvas,
        w: Float,
        h: Float,
        palette: BreezeWidgetPalette,
        alphaFactor: Float,
        isStage4x4: Boolean
    ) {
        val boost = if (isStage4x4) 1.10f else 1f
        val washA = (if (palette.isDarkSurface) 0.38f else 0.34f) * alphaFactor * boost
        val washB = (if (palette.isDarkSurface) 0.26f else 0.26f) * alphaFactor * boost
        val washC = (if (palette.isDarkSurface) 0.20f else 0.22f) * alphaFactor * boost
        val p1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.16f, h * 0.34f, max(w, h) * 0.66f,
                intArrayOf(withAlpha(palette.glowPrimary, washA), 0x00000000),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        val p2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.86f, h * 0.16f, max(w, h) * 0.60f,
                intArrayOf(withAlpha(palette.glowSecondary, washB), 0x00000000),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        val p3 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                w * 0.56f, h * 0.88f, max(w, h) * 0.62f,
                intArrayOf(withAlpha(palette.glowTertiary, washC), 0x00000000),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, p1)
        canvas.drawRect(0f, 0f, w, h, p2)
        canvas.drawRect(0f, 0f, w, h, p3)
    }

    /**
     * 绘制 4×4 沉浸歌词当前句左侧的圆润竖向流光呼吸胶囊条。
     */
    fun renderLyricAccentBar(
        palette: BreezeWidgetPalette,
        widthPx: Int = 14,
        heightPx: Int = 64
    ): Bitmap {
        val w = widthPx.coerceIn(8, 20)
        val h = heightPx.coerceIn(32, 108)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val barW = w * 0.56f
        val left = (w - barW) * 0.5f
        val rect = RectF(left, 3f, left + barW, h - 3f)
        val r = barW * 0.5f

        // 极柔微光外晕
        val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = withAlpha(palette.accentPrimary, if (palette.isDarkSurface) 0.28f else 0.20f)
        }
        canvas.drawRoundRect(
            RectF(left - 2f, 1f, left + barW + 2f, h - 1f),
            r + 2f, r + 2f, glowPaint
        )

        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, rect.top, 0f, rect.bottom,
                palette.accentPrimary.toArgb(),
                palette.accentSecondary.toArgb(),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(rect, r, r, paint)
        return out
    }

    /**
     * 绘制小组件核心视觉舞台图（圆润饱满黑胶封套 / 菱形棱镜光晕封面 / 水彩队列三叠卡 / 迷你黑胶圆盘）。
     */
    fun renderArtworkStage(
        sizeClass: BreezeWidgetSizeClass,
        style: BreezeWidgetStyle,
        primaryCover: Bitmap?,
        nextCover1: Bitmap?,
        nextCover2: Bitmap?,
        palette: BreezeWidgetPalette,
        isPlaying: Boolean
    ): Bitmap {
        return when (sizeClass) {
            BreezeWidgetSizeClass.CAPSULE_4X1 -> renderCompactArtwork(style, primaryCover, palette, isPlaying)
            BreezeWidgetSizeClass.SQUARE_2X2 -> renderSquareOrStageArtwork(
                widthPx = 256,
                heightPx = 196,
                style = style,
                primaryCover = primaryCover,
                nextCover1 = nextCover1,
                nextCover2 = nextCover2,
                palette = palette,
                isPlaying = isPlaying,
                alignLeft = true
            )
            BreezeWidgetSizeClass.CARD_4X2 -> renderSquareOrStageArtwork(
                widthPx = 280,
                heightPx = 224,
                style = style,
                primaryCover = primaryCover,
                nextCover1 = nextCover1,
                nextCover2 = nextCover2,
                palette = palette,
                isPlaying = isPlaying,
                alignLeft = false
            )
            BreezeWidgetSizeClass.STAGE_4X4 -> renderSquareOrStageArtwork(
                widthPx = 300,
                heightPx = 240,
                style = style,
                primaryCover = primaryCover,
                nextCover1 = nextCover1,
                nextCover2 = nextCover2,
                palette = palette,
                isPlaying = isPlaying,
                alignLeft = false
            )
        }
    }

    private fun renderCompactArtwork(
        style: BreezeWidgetStyle,
        primaryCover: Bitmap?,
        palette: BreezeWidgetPalette,
        isPlaying: Boolean
    ): Bitmap {
        val size = 144
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val cx = size * 0.5f
        val cy = size * 0.5f

        when (style) {
            BreezeWidgetStyle.VINYL_SLEEVE -> {
                // MiniPlayerBar 同源饱满黑胶圆盘
                val outerR = size * 0.47f
                val discPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = RadialGradient(
                        cx, cy, outerR,
                        intArrayOf(0xFF282E3E.toInt(), 0xFF111520.toInt(), 0xFF0A0D14.toInt()),
                        floatArrayOf(0f, 0.70f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawCircle(cx, cy, outerR, discPaint)
                val sheen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = SweepGradient(
                        cx, cy,
                        intArrayOf(0x00FFFFFF, 0x22FFFFFF, 0x00FFFFFF, 0x1EFFFFFF, 0x00FFFFFF),
                        floatArrayOf(0f, 0.14f, 0.48f, 0.64f, 1f)
                    )
                }
                canvas.drawCircle(cx, cy, outerR * 0.96f, sheen)
                drawCircularArtwork(canvas, primaryCover, cx, cy, outerR * 0.77f, palette)
                val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.style = Paint.Style.STROKE
                    strokeWidth = 2.0f
                    color = 0x55FFFFFF
                }
                canvas.drawCircle(cx, cy, outerR * 0.15f, ringPaint)
                val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = if (palette.isDarkSurface) 0xFF131926.toInt() else 0xFFFFFFFF.toInt()
                }
                canvas.drawCircle(cx, cy, outerR * 0.115f, holePaint)
            }
            BreezeWidgetStyle.AURORA_COVER -> {
                // 圆润软方封面 + 柔光极光环
                val pad = size * 0.085f
                val rect = RectF(pad, pad, size - pad, size - pad)
                val innerCorner = size * 0.25f
                val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.style = Paint.Style.STROKE
                    strokeWidth = size * 0.042f
                    shader = SweepGradient(
                        cx, cy,
                        intArrayOf(
                            palette.accentSecondary.toArgb(),
                            palette.accentPrimary.toArgb(),
                            palette.glowTertiary.toArgb(),
                            palette.accentSecondary.toArgb()
                        ),
                        null
                    )
                    alpha = if (isPlaying) 210 else 135
                }
                canvas.drawRoundRect(
                    RectF(pad - 2.5f, pad - 2.5f, size - pad + 2.5f, size - pad + 2.5f),
                    innerCorner + 2.5f, innerCorner + 2.5f, glowPaint
                )
                drawRoundedArtwork(canvas, primaryCover, rect, innerCorner, palette)
            }
            BreezeWidgetStyle.WATERCOLOR_STACK -> {
                // 圆润双层错位小卡
                val corner = size * 0.24f
                val backRect = RectF(size * 0.20f, size * 0.14f, size * 0.94f, size * 0.88f)
                val backPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = withAlpha(palette.accentPrimary, if (palette.isDarkSurface) 0.46f else 0.28f)
                }
                canvas.drawRoundRect(backRect, corner, corner, backPaint)
                val frontRect = RectF(size * 0.06f, size * 0.08f, size * 0.84f, size * 0.86f)
                drawRoundedArtwork(canvas, primaryCover, frontRect, corner, palette)
            }
        }
        return out
    }

    private fun renderSquareOrStageArtwork(
        widthPx: Int,
        heightPx: Int,
        style: BreezeWidgetStyle,
        primaryCover: Bitmap?,
        nextCover1: Bitmap?,
        nextCover2: Bitmap?,
        palette: BreezeWidgetPalette,
        isPlaying: Boolean,
        alignLeft: Boolean = false
    ): Bitmap {
        val out = Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val w = widthPx.toFloat()
        val h = heightPx.toFloat()

        when (style) {
            BreezeWidgetStyle.VINYL_SLEEVE -> {
                // 发现页「猜你喜欢」同源：饱满 22% 大圆角封套 + 右侧探出 38% 拟真黑胶唱片
                val sleeveSize = min(h * 0.90f, w * 0.67f)
                val totalVisualW = sleeveSize * 1.38f
                val startX = if (alignLeft) (w * 0.03f) else (w - totalVisualW) * 0.5f
                val topY = (h - sleeveSize) * 0.5f
                val sleeveCorner = sleeveSize * 0.22f

                // 1. 右侧拟真黑胶唱片
                val discR = sleeveSize * 0.455f
                val discCx = startX + sleeveSize * 0.92f
                val discCy = topY + sleeveSize * 0.50f
                drawRealisticVinylDisc(canvas, discCx, discCy, discR, primaryCover, palette)

                // 2. 双层柔和漫反射暗影（摆脱生硬单层黑边）
                drawSoftRoundedShadow(
                    canvas = canvas,
                    rect = RectF(startX, topY, startX + sleeveSize, topY + sleeveSize),
                    corner = sleeveCorner,
                    isDark = palette.isDarkSurface
                )

                // 3. 前景饱满大圆角专辑封套
                val sleeveRect = RectF(startX, topY, startX + sleeveSize, topY + sleeveSize)
                drawRoundedArtwork(canvas, primaryCover, sleeveRect, sleeveCorner, palette)

                // 温润微光内沿
                val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.style = Paint.Style.STROKE
                    strokeWidth = 1.6f
                    shader = LinearGradient(
                        sleeveRect.left, sleeveRect.top, sleeveRect.left, sleeveRect.bottom,
                        if (palette.isDarkSurface) 0x38FFFFFF else 0x80FFFFFF.toInt(),
                        0x06FFFFFF,
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRoundRect(sleeveRect, sleeveCorner, sleeveCorner, rimPaint)
            }

            BreezeWidgetStyle.AURORA_COVER -> {
                // 全屏沉浸播放页同源：饱满大圆角封面 + 45° 旋转圆角菱形棱镜光晕框
                val coverSize = min(w, h) * 0.72f
                val cx = if (alignLeft) (coverSize * 0.68f) else (w * 0.5f)
                val cy = h * 0.5f
                val corner = coverSize * 0.22f

                drawDiamondPrismaticAura(
                    canvas = canvas,
                    cx = cx,
                    cy = cy,
                    coverSize = coverSize,
                    cornerPx = corner,
                    palette = palette,
                    isPlaying = isPlaying
                )

                val coverRect = RectF(
                    cx - coverSize * 0.5f,
                    cy - coverSize * 0.5f,
                    cx + coverSize * 0.5f,
                    cy + coverSize * 0.5f
                )
                drawSoftRoundedShadow(canvas, coverRect, corner, palette.isDarkSurface)
                drawRoundedArtwork(canvas, primaryCover, coverRect, corner, palette)

                val edgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.style = Paint.Style.STROKE
                    strokeWidth = 1.8f
                    shader = LinearGradient(
                        coverRect.left, coverRect.top, coverRect.right, coverRect.bottom,
                        withAlpha(palette.accentPrimary, 0.64f),
                        withAlpha(palette.accentSecondary, 0.42f),
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRoundRect(coverRect, corner, corner, edgePaint)
            }

            BreezeWidgetStyle.WATERCOLOR_STACK -> {
                // 发现页「每日推荐」同源：三层饱满大圆角阶梯错位叠卡
                val frontSize = min(h * 0.89f, w * 0.68f)
                val totalW = frontSize * 1.32f
                val left0 = if (alignLeft) (w * 0.03f) else (w - totalW) * 0.5f
                val top0 = (h - frontSize) * 0.5f

                // 第 3 层（最深、最小）
                val s3 = frontSize * 0.76f
                val rect3 = RectF(
                    left0 + frontSize * 0.56f,
                    top0 + (frontSize - s3) * 0.50f,
                    left0 + frontSize * 0.56f + s3,
                    top0 + (frontSize - s3) * 0.50f + s3
                )
                drawStackedCardLayer(
                    canvas = canvas,
                    bitmap = nextCover2,
                    rect = rect3,
                    corner = s3 * 0.22f,
                    fallbackStart = lerp(palette.glowTertiary, palette.cardBase, 0.22f),
                    fallbackEnd = lerp(palette.glowSecondary, palette.cardGradientEnd, 0.30f),
                    dimOverlayAlpha = if (palette.isDarkSurface) 0.30f else 0.14f
                )

                // 第 2 层（中层）
                val s2 = frontSize * 0.88f
                val rect2 = RectF(
                    left0 + frontSize * 0.30f,
                    top0 + (frontSize - s2) * 0.50f,
                    left0 + frontSize * 0.30f + s2,
                    top0 + (frontSize - s2) * 0.50f + s2
                )
                drawStackedCardLayer(
                    canvas = canvas,
                    bitmap = nextCover1,
                    rect = rect2,
                    corner = s2 * 0.22f,
                    fallbackStart = lerp(palette.accentSecondary, palette.cardBase, 0.16f),
                    fallbackEnd = lerp(palette.accentPrimary, palette.cardGradientEnd, 0.24f),
                    dimOverlayAlpha = if (palette.isDarkSurface) 0.14f else 0.07f
                )

                // 主封面柔和漫影 + 饱满大圆角主封
                val frontCorner = frontSize * 0.22f
                val rect1 = RectF(left0, top0, left0 + frontSize, top0 + frontSize)
                drawSoftRoundedShadow(canvas, rect1, frontCorner, palette.isDarkSurface)
                drawRoundedArtwork(canvas, primaryCover, rect1, frontCorner, palette)

                val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.style = Paint.Style.STROKE
                    strokeWidth = 1.6f
                    shader = LinearGradient(
                        rect1.left, rect1.top, rect1.left, rect1.bottom,
                        if (palette.isDarkSurface) 0x42FFFFFF else 0xB8FFFFFF.toInt(),
                        0x08FFFFFF,
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRoundRect(rect1, frontCorner, frontCorner, rim)
            }
        }
        return out
    }

    private fun drawSoftRoundedShadow(
        canvas: Canvas,
        rect: RectF,
        corner: Float,
        isDark: Boolean
    ) {
        val outerColor = if (isDark) 0x26000000 else 0x100D2240
        val innerColor = if (isDark) 0x48000000 else 0x1E0D2240
        val p1 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = outerColor }
        canvas.drawRoundRect(
            RectF(rect.left + 2f, rect.top + 6f, rect.right + 7f, rect.bottom + 10f),
            corner + 2f, corner + 2f, p1
        )
        val p2 = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = innerColor }
        canvas.drawRoundRect(
            RectF(rect.left + 3f, rect.top + 4f, rect.right + 5f, rect.bottom + 6f),
            corner, corner, p2
        )
    }

    private fun drawRealisticVinylDisc(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        centerCover: Bitmap?,
        palette: BreezeWidgetPalette
    ) {
        // 唱盘柔和外阴影
        val dropShadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx + 2f, cy + 4f, radius * 1.13f,
                intArrayOf(if (palette.isDarkSurface) 0x52000000 else 0x240C1F3A, 0x00000000),
                floatArrayOf(0.72f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx + 2f, cy + 4f, radius * 1.13f, dropShadow)

        // 唱片暗黑基盘
        val baseDisc = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, radius,
                intArrayOf(0xFF242A37.toInt(), 0xFF10141D.toInt(), 0xFF0A0C12.toInt()),
                floatArrayOf(0f, 0.68f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, radius, baseDisc)

        // 45° 斜向双扇丝绸反光高光
        val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = SweepGradient(
                cx, cy,
                intArrayOf(
                    0x00FFFFFF,
                    0x2CFFFFFF,
                    0x05FFFFFF,
                    0x00FFFFFF,
                    0x24FFFFFF,
                    0x00FFFFFF
                ),
                floatArrayOf(0f, 0.11f, 0.22f, 0.50f, 0.61f, 1f)
            )
        }
        canvas.drawCircle(cx, cy, radius * 0.96f, sheenPaint)

        // 细腻同心音槽环
        val groovePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 0.9f
            color = 0x1EFFFFFF
        }
        val rings = floatArrayOf(0.46f, 0.56f, 0.66f, 0.76f, 0.85f, 0.93f)
        for (ratio in rings) {
            canvas.drawCircle(cx, cy, radius * ratio, groovePaint)
        }

        // 唱片中心小封面圆标
        drawCircularArtwork(canvas, centerCover, cx, cy, radius * 0.34f, palette)

        // 中心主轴金属小环与孔
        val spindleRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1.6f
            color = 0x9EFFFFFF.toInt()
        }
        canvas.drawCircle(cx, cy, radius * 0.115f, spindleRing)
        val spindleHole = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (palette.isDarkSurface) 0xFF0E1422.toInt() else 0xFFF4F7FD.toInt()
        }
        canvas.drawCircle(cx, cy, radius * 0.075f, spindleHole)
    }

    private fun drawDiamondPrismaticAura(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        coverSize: Float,
        cornerPx: Float,
        palette: BreezeWidgetPalette,
        isPlaying: Boolean
    ) {
        val activeBoost = if (isPlaying) 1.0f else 0.72f
        val radial = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, coverSize * 0.88f,
                intArrayOf(
                    withAlpha(palette.accentPrimary, 0.32f * activeBoost),
                    withAlpha(palette.accentSecondary, 0.14f * activeBoost),
                    0x00000000
                ),
                floatArrayOf(0.25f, 0.68f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, coverSize * 0.88f, radial)

        canvas.save()
        canvas.rotate(45f, cx, cy)
        val diamondSide = coverSize * 0.90f
        val dRect = RectF(
            cx - diamondSide * 0.5f,
            cy - diamondSide * 0.5f,
            cx + diamondSide * 0.5f,
            cy + diamondSide * 0.5f
        )
        val sweep = SweepGradient(
            cx, cy,
            intArrayOf(
                withAlpha(palette.accentSecondary, 0.74f * activeBoost),
                withAlpha(palette.accentPrimary, 0.82f * activeBoost),
                withAlpha(palette.glowTertiary, 0.68f * activeBoost),
                withAlpha(Color.White, 0.62f * activeBoost),
                withAlpha(palette.accentSecondary, 0.74f * activeBoost)
            ),
            null
        )
        for (ring in 1..3) {
            val outset = (ring - 1) * 4.0f
            val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = (3.6f - ring * 0.80f).coerceAtLeast(1.2f)
                shader = sweep
                alpha = ((0.52f / ring) * activeBoost * 255f).roundToInt().coerceIn(20, 170)
            }
            val r = RectF(
                dRect.left - outset,
                dRect.top - outset,
                dRect.right + outset,
                dRect.bottom + outset
            )
            canvas.drawRoundRect(r, cornerPx + outset, cornerPx + outset, ringPaint)
        }
        canvas.restore()
    }

    private fun drawStackedCardLayer(
        canvas: Canvas,
        bitmap: Bitmap?,
        rect: RectF,
        corner: Float,
        fallbackStart: Color,
        fallbackEnd: Color,
        dimOverlayAlpha: Float
    ) {
        if (bitmap != null && !bitmap.isRecycled) {
            drawRoundedArtworkRaw(canvas, bitmap, rect, corner)
            val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = withAlpha(Color.Black, dimOverlayAlpha)
            }
            canvas.drawRoundRect(rect, corner, corner, dimPaint)
        } else {
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(
                    rect.left, rect.top, rect.right, rect.bottom,
                    fallbackStart.toArgb(),
                    fallbackEnd.toArgb(),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRoundRect(rect, corner, corner, fillPaint)
            val accentStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.2f
                color = 0x26FFFFFF
            }
            canvas.drawRoundRect(rect, corner, corner, accentStroke)
        }
    }

    /**
     * 绘制圆润饱满、触感温润的丝绒主播放/暂停核心按钮（Material 3 Expressive 形态美学）：
     * - 暂停态：丰盈浑圆鹅卵球体，内置真贝塞尔大圆角实心播放三角；
     * - 播放态：饱满枕状大圆角软方（Squircle），内置双圆润厚实胶囊暂停柱；
     * - 彻底去除生硬塑料白边与阶梯跳变进度外环，保留极柔和的同色漫反射底光。
     */
    fun renderPlayButton(
        sizePx: Int,
        isPlaying: Boolean,
        palette: BreezeWidgetPalette
    ): Bitmap {
        val s = sizePx.coerceIn(64, 176)
        val out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val cx = s * 0.5f
        val cy = s * 0.5f
        val bodyR = s * 0.435f

        // 1. 底部柔和同色漫反射氛围影，赋予立体悬浮饱满感
        val glowAlpha = if (palette.isDarkSurface) 0.34f else 0.28f
        val ambientPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy + s * 0.04f, s * 0.495f,
                intArrayOf(
                    withAlpha(palette.playButtonEnd, glowAlpha),
                    withAlpha(palette.playButtonStart, glowAlpha * 0.35f),
                    0x00000000
                ),
                floatArrayOf(0.45f, 0.78f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy + s * 0.04f, s * 0.495f, ambientPaint)

        // 2. 丝绒柔光主体（播放态：圆润饱满 Squircle；暂停态：丰盈正圆）
        val bodyRect = RectF(cx - bodyR, cy - bodyR, cx + bodyR, cy + bodyR)
        val cornerR = if (isPlaying) bodyR * 0.72f else bodyR
        val midColor = lerp(palette.playButtonStart, palette.playButtonEnd, 0.50f)
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                bodyRect.left, bodyRect.top, bodyRect.right, bodyRect.bottom,
                intArrayOf(
                    palette.playButtonStart.toArgb(),
                    midColor.toArgb(),
                    palette.playButtonEnd.toArgb()
                ),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(bodyRect, cornerR, cornerR, bgPaint)

        // 3. 极克制的丝绸顶面柔漫光（温润哑光手感，绝无塑料感硬高光）
        val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx - bodyR * 0.16f, cy - bodyR * 0.45f, bodyR * 1.20f,
                intArrayOf(0x28FFFFFF, 0x08FFFFFF, 0x00FFFFFF),
                floatArrayOf(0f, 0.46f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(bodyRect, cornerR, cornerR, sheenPaint)

        // 4. 圆润饱满几何播放/暂停图形
        val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.playButtonIcon.toArgb()
            style = Paint.Style.FILL
        }
        if (isPlaying) {
            val barW = bodyR * 0.295f
            val barH = bodyR * 0.78f
            val gap = bodyR * 0.145f
            val r = barW * 0.5f
            val leftBar = RectF(cx - gap - barW, cy - barH * 0.5f, cx - gap, cy + barH * 0.5f)
            val rightBar = RectF(cx + gap, cy - barH * 0.5f, cx + gap + barW, cy + barH * 0.5f)
            canvas.drawRoundRect(leftBar, r, r, iconPaint)
            canvas.drawRoundRect(rightBar, r, r, iconPaint)
        } else {
            val triR = bodyR * 0.50f
            val shiftX = bodyR * 0.08f
            val playPath = createRoundedPolygonPath(
                points = listOf(
                    (cx - triR * 0.64f + shiftX) to (cy - triR * 0.86f),
                    (cx + triR * 1.00f + shiftX) to cy,
                    (cx - triR * 0.64f + shiftX) to (cy + triR * 0.86f)
                ),
                cornerRadius = triR * 0.36f
            )
            canvas.drawPath(playPath, iconPaint)
        }
        return out
    }

    /**
     * 绘制纯粹无框圆润饱满 UI 控钮图标（收藏红心 / 上一首 / 下一首 / 播放模式）：
     * - 彻底去除圆形按钮框与底衬，仅呈现饱满精雕纯图形，视觉极简呼吸感强；
     * - 增大核心图形比例并在深色表面下附极微暗底防撞色，确保任何封面底图上依然清晰锐利。
     */
    fun renderControlButton(
        icon: BreezeWidgetControlIcon,
        sizePx: Int,
        palette: BreezeWidgetPalette
    ): Bitmap {
        val s = sizePx.coerceIn(52, 132)
        val out = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val cx = s * 0.5f
        val cy = s * 0.5f

        when (icon) {
            BreezeWidgetControlIcon.PREV -> {
                val unit = s * 0.34f
                drawSkipIcon(canvas, cx, cy, unit, palette.controlIconTint.toArgb(), palette.isDarkSurface, isNext = false)
            }
            BreezeWidgetControlIcon.NEXT -> {
                val unit = s * 0.34f
                drawSkipIcon(canvas, cx, cy, unit, palette.controlIconTint.toArgb(), palette.isDarkSurface, isNext = true)
            }
            BreezeWidgetControlIcon.FAVORITE_OFF -> {
                val unit = s * 0.33f
                drawHeartIcon(canvas, cx, cy, unit, palette, filled = false)
            }
            BreezeWidgetControlIcon.FAVORITE_ON -> {
                val unit = s * 0.33f
                drawHeartIcon(canvas, cx, cy, unit, palette, filled = true)
            }
            BreezeWidgetControlIcon.PLAY_MODE_LIST -> {
                val unit = s * 0.31f
                drawPlayModeIcon(canvas, cx, cy, unit, palette.controlSecondaryTint.toArgb(), palette.isDarkSurface, PlayMode.REPEAT_ALL)
            }
            BreezeWidgetControlIcon.PLAY_MODE_SINGLE -> {
                val unit = s * 0.31f
                drawPlayModeIcon(canvas, cx, cy, unit, palette.accentPrimary.toArgb(), palette.isDarkSurface, PlayMode.REPEAT_ONE)
            }
            BreezeWidgetControlIcon.PLAY_MODE_SHUFFLE -> {
                val unit = s * 0.31f
                drawPlayModeIcon(canvas, cx, cy, unit, palette.accentPrimary.toArgb(), palette.isDarkSurface, PlayMode.SHUFFLE)
            }
        }
        return out
    }

    private fun drawSkipIcon(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        unit: Float,
        tintArgb: Int,
        isDarkSurface: Boolean,
        isNext: Boolean
    ) {
        val dir = if (isNext) 1f else -1f

        val triPath = createRoundedPolygonPath(
            points = listOf(
                (cx - dir * unit * 0.80f) to (cy - unit * 0.70f),
                (cx + dir * unit * 0.34f) to cy,
                (cx - dir * unit * 0.80f) to (cy + unit * 0.70f)
            ),
            cornerRadius = unit * 0.34f
        )
        val barW = unit * 0.35f
        val barH = unit * 1.38f
        val barX = if (isNext) cx + unit * 0.42f else cx - unit * 0.42f - barW
        val barRect = RectF(barX, cy - barH * 0.5f, barX + barW, cy + barH * 0.5f)
        val barR = barW * 0.5f

        // 深色表面极微浮雕底影，保障流光亮封面下无框图标依然锐利清晰
        if (isDarkSurface) {
            val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0x2A000000
                style = Paint.Style.FILL
            }
            canvas.save()
            canvas.translate(0f, max(1.4f, unit * 0.06f))
            canvas.drawPath(triPath, shadowPaint)
            canvas.drawRoundRect(barRect, barR, barR, shadowPaint)
            canvas.restore()
        }

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tintArgb
            style = Paint.Style.FILL
        }
        canvas.drawPath(triPath, fillPaint)
        canvas.drawRoundRect(barRect, barR, barR, fillPaint)
    }

    private fun drawHeartIcon(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        unit: Float,
        palette: BreezeWidgetPalette,
        filled: Boolean
    ) {
        val w = unit * 2.18f
        val h = unit * 2.04f
        val left = cx - w * 0.5f
        val top = cy - h * 0.47f

        // 顶部双瓣丰盈饱满、底部柔和收圆（无尖刺棱角）
        val path = Path().apply {
            moveTo(cx, top + h * 0.88f)
            cubicTo(
                left - w * 0.05f, top + h * 0.60f,
                left - w * 0.04f, top + h * 0.11f,
                left + w * 0.27f, top + h * 0.08f
            )
            cubicTo(
                left + w * 0.41f, top + h * 0.06f,
                left + w * 0.48f, top + h * 0.19f,
                cx, top + h * 0.28f
            )
            cubicTo(
                left + w * 0.52f, top + h * 0.19f,
                left + w * 0.59f, top + h * 0.06f,
                left + w * 0.73f, top + h * 0.08f
            )
            cubicTo(
                left + w * 1.04f, top + h * 0.11f,
                left + w * 1.05f, top + h * 0.60f,
                cx, top + h * 0.88f
            )
            close()
        }
        if (filled) {
            // 极柔和无边界红心微光气晕（非圆形按钮框，仅赋予已收藏态细腻生命感）
            val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    cx, cy + h * 0.04f, w * 0.66f,
                    intArrayOf(withAlpha(palette.favoriteActive, if (palette.isDarkSurface) 0.26f else 0.18f), 0x00000000),
                    floatArrayOf(0.25f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawCircle(cx, cy + h * 0.04f, w * 0.66f, glowPaint)

            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                shader = LinearGradient(
                    left, top, left + w, top + h,
                    intArrayOf(0xFFFF7E9F.toInt(), 0xFFFF4D78.toInt(), 0xFFE6305E.toInt()),
                    floatArrayOf(0f, 0.50f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawPath(path, fillPaint)

            // 左上温润釉面短高光弧
            val gloss = Path().apply {
                moveTo(left + w * 0.21f, top + h * 0.36f)
                cubicTo(left + w * 0.19f, top + h * 0.23f, left + w * 0.27f, top + h * 0.17f, left + w * 0.36f, top + h * 0.19f)
            }
            val glossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = max(2.2f, unit * 0.14f)
                strokeCap = Paint.Cap.ROUND
                color = 0x7AFFFFFF.toInt()
            }
            canvas.drawPath(gloss, glossPaint)
        } else {
            val strokeW = max(3.0f, unit * 0.24f)
            if (palette.isDarkSurface) {
                val shadowStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = strokeW
                    strokeJoin = Paint.Join.ROUND
                    strokeCap = Paint.Cap.ROUND
                    color = 0x26000000
                }
                canvas.save()
                canvas.translate(0f, max(1.2f, unit * 0.05f))
                canvas.drawPath(path, shadowStroke)
                canvas.restore()
            }
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokeW
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
                color = palette.controlSecondaryTint.toArgb()
            }
            canvas.drawPath(path, strokePaint)
        }
    }

    private fun drawPlayModeIcon(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        unit: Float,
        tintArgb: Int,
        isDarkSurface: Boolean,
        mode: PlayMode
    ) {
        val stroke = max(2.8f, unit * 0.23f)
        fun drawGlyphWithColor(colorArgb: Int) {
            val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = colorArgb
                style = Paint.Style.STROKE
                strokeWidth = stroke
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = colorArgb
                style = Paint.Style.FILL
            }
            when (mode) {
                PlayMode.SHUFFLE -> {
                    val p1 = Path().apply {
                        moveTo(cx - unit * 0.86f, cy + unit * 0.52f)
                        cubicTo(cx - unit * 0.16f, cy + unit * 0.52f, cx + unit * 0.10f, cy - unit * 0.52f, cx + unit * 0.62f, cy - unit * 0.52f)
                    }
                    val p2 = Path().apply {
                        moveTo(cx - unit * 0.86f, cy - unit * 0.52f)
                        cubicTo(cx - unit * 0.16f, cy - unit * 0.52f, cx + unit * 0.10f, cy + unit * 0.52f, cx + unit * 0.62f, cy + unit * 0.52f)
                    }
                    canvas.drawPath(p1, strokePaint)
                    canvas.drawPath(p2, strokePaint)
                    drawRoundedArrowHead(canvas, cx + unit * 0.64f, cy - unit * 0.52f, unit * 0.36f, pointingRight = true, headPaint)
                    drawRoundedArrowHead(canvas, cx + unit * 0.64f, cy + unit * 0.52f, unit * 0.36f, pointingRight = true, headPaint)
                }
                PlayMode.REPEAT_ALL, PlayMode.REPEAT_ONE -> {
                    val halfW = unit * 0.80f
                    val halfH = unit * 0.56f
                    val cornerR = unit * 0.38f
                    val topY = cy - halfH
                    val botY = cy + halfH

                    val topArc = Path().apply {
                        moveTo(cx - halfW, cy - unit * 0.08f)
                        lineTo(cx - halfW, topY + cornerR)
                        quadTo(cx - halfW, topY, cx - halfW + cornerR, topY)
                        lineTo(cx + unit * 0.54f, topY)
                    }
                    val botArc = Path().apply {
                        moveTo(cx + halfW, cy + unit * 0.08f)
                        lineTo(cx + halfW, botY - cornerR)
                        quadTo(cx + halfW, botY, cx + halfW - cornerR, botY)
                        lineTo(cx - unit * 0.54f, botY)
                    }
                    canvas.drawPath(topArc, strokePaint)
                    canvas.drawPath(botArc, strokePaint)

                    drawRoundedArrowHead(canvas, cx + unit * 0.56f, topY, unit * 0.35f, pointingRight = true, headPaint)
                    drawRoundedArrowHead(canvas, cx - unit * 0.56f, botY, unit * 0.35f, pointingRight = false, headPaint)

                    if (mode == PlayMode.REPEAT_ONE) {
                        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = colorArgb
                            textSize = unit * 0.88f
                            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                            textAlign = Paint.Align.CENTER
                        }
                        val fm = textPaint.fontMetrics
                        val textY = cy - (fm.ascent + fm.descent) * 0.5f
                        canvas.drawText("1", cx, textY, textPaint)
                    }
                }
            }
        }

        if (isDarkSurface) {
            canvas.save()
            canvas.translate(0f, max(1.2f, unit * 0.05f))
            drawGlyphWithColor(0x26000000)
            canvas.restore()
        }
        drawGlyphWithColor(tintArgb)
    }

    private fun drawRoundedArrowHead(
        canvas: Canvas,
        baseX: Float,
        centerY: Float,
        size: Float,
        pointingRight: Boolean,
        paint: Paint
    ) {
        val dir = if (pointingRight) 1f else -1f
        val path = createRoundedPolygonPath(
            points = listOf(
                (baseX - dir * size * 0.25f) to (centerY - size * 0.88f),
                (baseX + dir * size * 0.95f) to centerY,
                (baseX - dir * size * 0.25f) to (centerY + size * 0.88f)
            ),
            cornerRadius = size * 0.28f
        )
        canvas.drawPath(path, paint)
    }

    /**
     * 通过二次贝塞尔圆角构造真正圆润饱满的多边形路径（彻底消除尖角和描边膨胀锯齿）。
     */
    private fun createRoundedPolygonPath(
        points: List<Pair<Float, Float>>,
        cornerRadius: Float
    ): Path {
        val path = Path()
        val n = points.size
        if (n < 3) return path
        for (i in 0 until n) {
            val prev = points[(i - 1 + n) % n]
            val curr = points[i]
            val next = points[(i + 1) % n]

            val dx1 = prev.first - curr.first
            val dy1 = prev.second - curr.second
            val len1 = hypot(dx1, dy1).coerceAtLeast(1e-3f)

            val dx2 = next.first - curr.first
            val dy2 = next.second - curr.second
            val len2 = hypot(dx2, dy2).coerceAtLeast(1e-3f)

            val r = min(cornerRadius, min(len1, len2) * 0.44f)
            val startX = curr.first + (dx1 / len1) * r
            val startY = curr.second + (dy1 / len1) * r
            val endX = curr.first + (dx2 / len2) * r
            val endY = curr.second + (dy2 / len2) * r

            if (i == 0) {
                path.moveTo(startX, startY)
            } else {
                path.lineTo(startX, startY)
            }
            path.quadTo(curr.first, curr.second, endX, endY)
        }
        path.close()
        return path
    }

    /**
     * 绘制克制温润的全胶囊音质徽标（Hi-Res / SQ / HQ / FLAC），去除生硬边框。
     */
    fun renderQualityBadge(
        badgeText: String,
        palette: BreezeWidgetPalette,
        heightPx: Int = 34
    ): Bitmap {
        val clean = badgeText.trim().take(8)
        val (bgColor, fgColor) = resolveQualityBadgeColorPair(clean, palette)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fgColor.toArgb()
            textSize = heightPx * 0.54f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val textW = textPaint.measureText(clean)
        val padH = heightPx * 0.46f
        val w = (textW + padH * 2f).roundToInt().coerceIn(heightPx + 8, 196)
        val out = Bitmap.createBitmap(w, heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val radius = heightPx * 0.5f
        val rect = RectF(0f, 0f, w.toFloat(), heightPx.toFloat())
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = bgColor.toArgb()
        }
        canvas.drawRoundRect(rect, radius, radius, bgPaint)

        val fm = textPaint.fontMetrics
        val baseline = heightPx * 0.5f - (fm.ascent + fm.descent) * 0.5f
        canvas.drawText(clean, w * 0.5f, baseline, textPaint)
        return out
    }

    private fun drawRoundedArtwork(
        canvas: Canvas,
        bitmap: Bitmap?,
        rect: RectF,
        cornerRadius: Float,
        palette: BreezeWidgetPalette
    ) {
        if (bitmap != null && !bitmap.isRecycled) {
            drawRoundedArtworkRaw(canvas, bitmap, rect, cornerRadius)
        } else {
            drawPlaceholderArtwork(canvas, rect, cornerRadius, palette)
        }
    }

    private fun drawRoundedArtworkRaw(
        canvas: Canvas,
        bitmap: Bitmap,
        rect: RectF,
        cornerRadius: Float
    ) {
        val bw = bitmap.width.toFloat().coerceAtLeast(1f)
        val bh = bitmap.height.toFloat().coerceAtLeast(1f)
        val scale = max(rect.width() / bw, rect.height() / bh)
        val dx = rect.left + (rect.width() - bw * scale) * 0.5f
        val dy = rect.top + (rect.height() - bh * scale) * 0.5f
        val matrix = Matrix().apply {
            setScale(scale, scale)
            postTranslate(dx, dy)
        }
        val shader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(matrix)
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            this.shader = shader
        }
        canvas.drawRoundRect(rect, cornerRadius, cornerRadius, paint)
    }

    private fun drawCircularArtwork(
        canvas: Canvas,
        bitmap: Bitmap?,
        cx: Float,
        cy: Float,
        radius: Float,
        palette: BreezeWidgetPalette
    ) {
        val rect = RectF(cx - radius, cy - radius, cx + radius, cy + radius)
        if (bitmap != null && !bitmap.isRecycled) {
            drawRoundedArtworkRaw(canvas, bitmap, rect, radius)
        } else {
            drawPlaceholderArtwork(canvas, rect, radius, palette)
        }
    }

    /**
     * 现代艺术级微风默认专辑封套（空态与无封面时呈现丝绸极光海浪渐变与精雕圆润双音符徽记）。
     */
    private fun drawPlaceholderArtwork(
        canvas: Canvas,
        rect: RectF,
        cornerRadius: Float,
        palette: BreezeWidgetPalette
    ) {
        canvas.save()
        val clipPath = Path().apply {
            addRoundRect(rect, cornerRadius, cornerRadius, Path.Direction.CW)
        }
        canvas.clipPath(clipPath)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                rect.left, rect.top, rect.right, rect.bottom,
                intArrayOf(0xFF28427D.toInt(), 0xFF3E5CB8.toInt(), 0xFF6B63C9.toInt()),
                floatArrayOf(0f, 0.52f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(rect, bgPaint)

        // 右下角柔和暖桃极光晕 + 左上角清透冰蓝光斑
        val orb1 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                rect.right - rect.width() * 0.16f,
                rect.bottom - rect.height() * 0.18f,
                rect.width() * 0.78f,
                intArrayOf(0x98FF9882.toInt(), 0x26C084FC, 0x00000000),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        val orb2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                rect.left + rect.width() * 0.22f,
                rect.top + rect.height() * 0.20f,
                rect.width() * 0.65f,
                intArrayOf(0x7056D8E8, 0x00000000),
                floatArrayOf(0f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(rect, orb1)
        canvas.drawRect(rect, orb2)

        // 柔和丝绸微风波浪剪影
        val wavePath = Path().apply {
            moveTo(rect.left, rect.bottom - rect.height() * 0.24f)
            cubicTo(
                rect.left + rect.width() * 0.30f, rect.bottom - rect.height() * 0.42f,
                rect.left + rect.width() * 0.64f, rect.bottom - rect.height() * 0.08f,
                rect.right, rect.bottom - rect.height() * 0.28f
            )
            lineTo(rect.right, rect.bottom)
            lineTo(rect.left, rect.bottom)
            close()
        }
        val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x26FFFFFF
        }
        canvas.drawPath(wavePath, wavePaint)

        // 仅在标准专辑封套尺寸（非唱片中心迷你圆标）下绘制精雕圆润双音符徽记，避免与黑胶中心主轴孔重叠
        val cx = rect.centerX()
        val cy = rect.centerY()
        val s = min(rect.width(), rect.height())
        if (s >= 115f) {
            val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xF5FFFFFF.toInt()
                style = Paint.Style.FILL
            }
            val stemPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0xF5FFFFFF.toInt()
                style = Paint.Style.STROKE
                strokeWidth = max(2.4f, s * 0.068f)
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            val leftHeadX = cx - s * 0.14f
            val leftHeadY = cy + s * 0.16f
            val rightHeadX = cx + s * 0.13f
            val rightHeadY = cy + s * 0.10f
            val headRx = s * 0.095f
            val headRy = s * 0.078f

            canvas.drawOval(RectF(leftHeadX - headRx, leftHeadY - headRy, leftHeadX + headRx, leftHeadY + headRy), notePaint)
            canvas.drawOval(RectF(rightHeadX - headRx, rightHeadY - headRy, rightHeadX + headRx, rightHeadY + headRy), notePaint)

            val lStemX = leftHeadX + headRx * 0.72f
            val rStemX = rightHeadX + headRx * 0.72f
            val beamPath = Path().apply {
                moveTo(lStemX, leftHeadY)
                lineTo(lStemX, cy - s * 0.14f)
                lineTo(rStemX, cy - s * 0.21f)
                lineTo(rStemX, rightHeadY)
            }
            canvas.drawPath(beamPath, stemPaint)
        }
        canvas.restore()
    }

    /**
     * 快速纯 Kotlin 离屏低分辨率盒式均值模糊（36×36 3 次迭代 ≈ 高斯柔光，耗时 < 2ms，无废弃 API）
     */
    private fun createFastBlurredBackdrop(source: Bitmap): Bitmap? {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) return null
        val smallW = 36
        val smallH = 36
        val small = Bitmap.createScaledBitmap(source, smallW, smallH, true)
        val pixels = IntArray(smallW * smallH)
        small.getPixels(pixels, 0, smallW, 0, 0, smallW, smallH)
        val temp = IntArray(pixels.size)

        repeat(3) {
            boxBlurHorizontal(pixels, temp, smallW, smallH, radius = 3)
            boxBlurVertical(temp, pixels, smallW, smallH, radius = 3)
        }
        val out = Bitmap.createBitmap(smallW, smallH, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, smallW, 0, 0, smallW, smallH)
        if (small !== source && !small.isRecycled) small.recycle()
        return out
    }

    private fun boxBlurHorizontal(src: IntArray, dst: IntArray, w: Int, h: Int, radius: Int) {
        val span = radius * 2 + 1
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                var rSum = 0; var gSum = 0; var bSum = 0
                for (dx in -radius..radius) {
                    val sx = (x + dx).coerceIn(0, w - 1)
                    val p = src[row + sx]
                    rSum += (p ushr 16) and 0xFF
                    gSum += (p ushr 8) and 0xFF
                    bSum += p and 0xFF
                }
                dst[row + x] = (0xFF shl 24) or ((rSum / span) shl 16) or ((gSum / span) shl 8) or (bSum / span)
            }
        }
    }

    private fun boxBlurVertical(src: IntArray, dst: IntArray, w: Int, h: Int, radius: Int) {
        val span = radius * 2 + 1
        for (x in 0 until w) {
            for (y in 0 until h) {
                var rSum = 0; var gSum = 0; var bSum = 0
                for (dy in -radius..radius) {
                    val sy = (y + dy).coerceIn(0, h - 1)
                    val p = src[sy * w + x]
                    rSum += (p ushr 16) and 0xFF
                    gSum += (p ushr 8) and 0xFF
                    bSum += p and 0xFF
                }
                dst[y * w + x] = (0xFF shl 24) or ((rSum / span) shl 16) or ((gSum / span) shl 8) or (bSum / span)
            }
        }
    }

    private fun computeCenterCropSrcRect(srcW: Int, srcH: Int, dstW: Float, dstH: Float): Rect {
        val srcAspect = srcW.toFloat() / srcH.toFloat().coerceAtLeast(1f)
        val dstAspect = dstW / dstH.coerceAtLeast(1f)
        return if (srcAspect > dstAspect) {
            val cropW = (srcH * dstAspect).roundToInt().coerceIn(1, srcW)
            val left = (srcW - cropW) / 2
            Rect(left, 0, left + cropW, srcH)
        } else {
            val cropH = (srcW / dstAspect).roundToInt().coerceIn(1, srcH)
            val top = (srcH - cropH) / 2
            Rect(0, top, srcW, top + cropH)
        }
    }

    private fun withAlpha(color: Color, alphaMultiplier: Float): Int {
        val finalAlpha = (color.alpha * alphaMultiplier).coerceIn(0f, 1f)
        return color.copy(alpha = finalAlpha).toArgb()
    }
}
