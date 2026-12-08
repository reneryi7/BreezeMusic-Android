package com.concept.music.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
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

    private val renderedBitmapCacheLock = Any()
    private val cardBackgroundCache = object : LinkedHashMap<String, Bitmap>(6, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean = size > 4
    }
    private val controlButtonCache = object : LinkedHashMap<String, Bitmap>(24, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?): Boolean = size > 24
    }

    fun clearMemoryCaches() {
        synchronized(renderedBitmapCacheLock) {
            cardBackgroundCache.clear()
            controlButtonCache.clear()
        }
        synchronized(blurCacheLock) {
            blurBackdropCache.clear()
        }
    }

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
        val coverSig = if (style == BreezeWidgetStyle.AURORA_COVER && coverBitmap != null && !coverBitmap.isRecycled) {
            "${System.identityHashCode(coverBitmap)}_${coverBitmap.generationId}"
        } else {
            "none"
        }
        val bgCacheKey = buildString(96) {
            append(w).append('x').append(h).append(':')
            append((cornerRadiusPx * 10f).roundToInt()).append(':')
            append(style.ordinal).append(':')
            append((alphaFactor * 100f).roundToInt()).append(':')
            append(if (isStage4x4) 1 else 0).append(if (clipToSystemOutline) 1 else 0).append(':')
            append(palette.hashCode()).append(':').append(coverSig)
        }
        synchronized(renderedBitmapCacheLock) {
            cardBackgroundCache[bgCacheKey]?.takeIf { !it.isRecycled }?.let { return it }
        }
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
        synchronized(renderedBitmapCacheLock) {
            cardBackgroundCache[bgCacheKey] = output
        }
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
        // 封面快速软模糊柔光铺底（O(W·H) 滑动窗口定点 BoxBlur 3x 迭代 + 弱引用缓存，零重复模糊与 RenderScript 依赖）
        if (coverBitmap != null && !coverBitmap.isRecycled) {
            val blurred = getOrCreateFastBlurredBackdrop(coverBitmap)
            if (blurred != null && !blurred.isRecycled) {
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

    private val accentBarCacheLock = Any()
    private val accentBarCache = object : LinkedHashMap<Long, Bitmap>(12, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Bitmap>?): Boolean = size > 8
    }

    /**
     * 绘制 4×4 沉浸歌词当前句左侧的圆润竖向流光呼吸胶囊条（同配色/尺寸直接复用缓存位图，避免切句重复绘制）。
     */
    fun renderLyricAccentBar(
        palette: BreezeWidgetPalette,
        widthPx: Int = 14,
        heightPx: Int = 64
    ): Bitmap {
        val w = widthPx.coerceIn(8, 20)
        val h = heightPx.coerceIn(32, 108)
        val p1 = palette.accentPrimary.toArgb()
        val p2 = palette.accentSecondary.toArgb()
        val key = (p1.toLong() and 0xFFFFFFFFL) xor
            ((p2.toLong() and 0xFFFFFFFFL) shl 17) xor
            ((w.toLong() shl 8) or h.toLong()) xor
            (if (palette.isDarkSurface) 1L shl 62 else 0L)
        synchronized(accentBarCacheLock) {
            accentBarCache[key]?.takeIf { !it.isRecycled }?.let { return it }
        }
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
                p1,
                p2,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(rect, r, r, paint)
        synchronized(accentBarCacheLock) {
            accentBarCache[key] = out
        }
        return out
    }

    fun renderArtworkStage(
        sizeClass: BreezeWidgetSizeClass,
        style: BreezeWidgetStyle,
        primaryCover: Bitmap?,
        nextCover1: Bitmap?,
        nextCover2: Bitmap?,
        palette: BreezeWidgetPalette,
        isPlaying: Boolean
    ): Bitmap = renderArtworkStageImpl(sizeClass, style, primaryCover, nextCover1, nextCover2, palette, isPlaying)

    fun renderPlayButton(
        sizePx: Int,
        isPlaying: Boolean,
        palette: BreezeWidgetPalette
    ): Bitmap {
        val key = "play:$sizePx:${if (isPlaying) 1 else 0}:${palette.hashCode()}"
        synchronized(renderedBitmapCacheLock) {
            controlButtonCache[key]?.takeIf { !it.isRecycled }?.let { return it }
        }
        return renderPlayButtonImpl(sizePx, isPlaying, palette).also { bmp ->
            synchronized(renderedBitmapCacheLock) { controlButtonCache[key] = bmp }
        }
    }

    fun renderControlButton(
        icon: BreezeWidgetControlIcon,
        sizePx: Int,
        palette: BreezeWidgetPalette
    ): Bitmap {
        val key = "ctrl:${icon.ordinal}:$sizePx:${palette.hashCode()}"
        synchronized(renderedBitmapCacheLock) {
            controlButtonCache[key]?.takeIf { !it.isRecycled }?.let { return it }
        }
        return renderControlButtonImpl(icon, sizePx, palette).also { bmp ->
            synchronized(renderedBitmapCacheLock) { controlButtonCache[key] = bmp }
        }
    }

    fun renderQualityBadge(
        badgeText: String,
        palette: BreezeWidgetPalette,
        heightPx: Int = 34
    ): Bitmap = renderQualityBadgeImpl(badgeText, palette, heightPx)

    private val blurCacheLock = Any()
    private val blurBackdropCache = object : LinkedHashMap<Int, Bitmap>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Bitmap>?): Boolean = size > 3
    }

    private fun getOrCreateFastBlurredBackdrop(source: Bitmap): Bitmap? {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) return null
        val key = System.identityHashCode(source) xor (source.generationId * 31)
        synchronized(blurCacheLock) {
            blurBackdropCache[key]?.takeIf { !it.isRecycled }?.let { return it }
        }
        val created = createFastBlurredBackdrop(source) ?: return null
        synchronized(blurCacheLock) {
            blurBackdropCache[key] = created
        }
        return created
    }

    /**
     * O(W·H) 滑动窗口定点算术离屏盒式均值模糊（36×36 3 次迭代 ≈ 高斯柔光，零除法、行主序垂直遍历）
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
        val invSpan = (1 shl 16) / span
        val wMinus1 = w - 1
        for (y in 0 until h) {
            val row = y * w
            val firstP = src[row]
            var rSum = ((firstP ushr 16) and 0xFF) * (radius + 1)
            var gSum = ((firstP ushr 8) and 0xFF) * (radius + 1)
            var bSum = (firstP and 0xFF) * (radius + 1)
            for (dx in 1..radius) {
                val p = src[row + if (dx < wMinus1) dx else wMinus1]
                rSum += (p ushr 16) and 0xFF
                gSum += (p ushr 8) and 0xFF
                bSum += p and 0xFF
            }
            for (x in 0 until w) {
                dst[row + x] = (0xFF shl 24) or
                    (((rSum * invSpan) ushr 16) shl 16) or
                    (((gSum * invSpan) ushr 16) shl 8) or
                    ((bSum * invSpan) ushr 16)
                val addIdx = row + (if (x + radius + 1 < wMinus1) x + radius + 1 else wMinus1)
                val subIdx = row + (if (x - radius > 0) x - radius else 0)
                val pAdd = src[addIdx]
                val pSub = src[subIdx]
                rSum += ((pAdd ushr 16) and 0xFF) - ((pSub ushr 16) and 0xFF)
                gSum += ((pAdd ushr 8) and 0xFF) - ((pSub ushr 8) and 0xFF)
                bSum += (pAdd and 0xFF) - (pSub and 0xFF)
            }
        }
    }

    private fun boxBlurVertical(src: IntArray, dst: IntArray, w: Int, h: Int, radius: Int) {
        val span = radius * 2 + 1
        val invSpan = (1 shl 16) / span
        val hMinus1 = h - 1
        val rAcc = IntArray(w)
        val gAcc = IntArray(w)
        val bAcc = IntArray(w)
        // 行主序初始化窗口累加器，保证连续访存高 L1 缓存命中率
        for (x in 0 until w) {
            val p0 = src[x]
            rAcc[x] = ((p0 ushr 16) and 0xFF) * (radius + 1)
            gAcc[x] = ((p0 ushr 8) and 0xFF) * (radius + 1)
            bAcc[x] = (p0 and 0xFF) * (radius + 1)
        }
        for (dy in 1..radius) {
            val rowOff = (if (dy < hMinus1) dy else hMinus1) * w
            for (x in 0 until w) {
                val p = src[rowOff + x]
                rAcc[x] += (p ushr 16) and 0xFF
                gAcc[x] += (p ushr 8) and 0xFF
                bAcc[x] += p and 0xFF
            }
        }
        for (y in 0 until h) {
            val dstRow = y * w
            val addRow = (if (y + radius + 1 < hMinus1) y + radius + 1 else hMinus1) * w
            val subRow = (if (y - radius > 0) y - radius else 0) * w
            for (x in 0 until w) {
                dst[dstRow + x] = (0xFF shl 24) or
                    (((rAcc[x] * invSpan) ushr 16) shl 16) or
                    (((gAcc[x] * invSpan) ushr 16) shl 8) or
                    ((bAcc[x] * invSpan) ushr 16)
                val pAdd = src[addRow + x]
                val pSub = src[subRow + x]
                rAcc[x] += ((pAdd ushr 16) and 0xFF) - ((pSub ushr 16) and 0xFF)
                gAcc[x] += ((pAdd ushr 8) and 0xFF) - ((pSub ushr 8) and 0xFF)
                bAcc[x] += (pAdd and 0xFF) - (pSub and 0xFF)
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

    internal fun withAlpha(color: Color, alphaMultiplier: Float): Int {
        val finalAlpha = (color.alpha * alphaMultiplier).coerceIn(0f, 1f)
        return color.copy(alpha = finalAlpha).toArgb()
    }
}
