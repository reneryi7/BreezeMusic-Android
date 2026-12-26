package com.concept.music.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode as AndroidBlendMode
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.Shader as AndroidShader
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SpeakerGroup
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.LyricTimelineItem
import com.concept.music.data.model.Song
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.LocalConceptAdaptiveInfo
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.perceptualLuminance
import com.concept.music.ui.theme.readableOnDarkSurface
import com.concept.music.ui.theme.rememberIsPowerSaveMode
import com.concept.music.ui.theme.rememberIsScreenActiveAndVisible
import com.concept.music.ui.theme.rememberOklabAnimatedColorState
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.theme.toTonalPalette
import com.concept.music.ui.theme.wcagContrastRatio
import com.concept.music.ui.viewmodel.LyricHighlightTheme
import com.concept.music.ui.viewmodel.PlayMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 全屏「沉浸渐变」封面自适应前景与动态取色语义色板（上下分区独立判定 WCAG AA 对比度）：
 * - 顶栏依据封面上缘主色亮度自动切换浅白 / 深黛前景，并融合项目动态取色生成高对比音质/状态胶囊；
 * - 下半区依据封面下缘融色渐变亮度，通过 `CoverTonalPalette` 将封面动态取色（主/副色）锁定在
 *   浅底深浓（Tone 22~36）或深底清亮（Tone 78~90）区间，全面驱动微风圆润双色手绘图标、
 *   逐字流光歌词、彗星拖尾进度条与渐变呼吸播放键，让新样式深度融入项目自身视觉语言。
 */
@Immutable
internal data class ImmersiveInkPalette(
    val useDarkTopInk: Boolean,
    val useDarkBottomInk: Boolean,
    val topInk: Color,
    val topSecondaryInk: Color,
    val topPillBg: Color,
    val topAccent: Color,
    val topAccentBg: Color,
    val topGoldAccent: Color,
    val topGoldBg: Color,
    val bottomPrimaryInk: Color,
    val bottomSecondaryInk: Color,
    val bottomDimLyricInk: Color,
    val bottomSubLyricInk: Color,
    val bottomPillBg: Color,
    val bottomPillActiveBg: Color,
    val bottomAccentPrimary: Color,
    val bottomAccentSecondary: Color,
    val bottomAccentBadgeBg: Color,
    val bottomAccentBadgeText: Color,
    val playButtonBg: Color,
    val playButtonPrimary: Color,
    val playButtonSecondary: Color,
    val playButtonIconTint: Color,
    val trackBg: Color,
    val trackActive: Color,
    val thumbColor: Color,
    val climaxDotColor: Color,
    val bottomColorRef: Color,
    val progressPrimary: Color = bottomAccentPrimary,
    val progressSecondary: Color = bottomAccentSecondary
)

/**
 * 在完全锁定种子色感知色相（OKLCH ΔH = 0°）的前提下，优先复用全站统一取色基线：
 * - 深底（`preferDark = false`）：优先直接采用与黑胶/圆角封面页及专属歌词页完全同源的
 *   `seed.readableOnDarkSurface(darkMinLuminance)`；仅当沉浸边缘底色偏亮导致对比度不足 [minRatio] 时，
 *   再沿 OKLCH 色阶（76 -> 80 -> 84 -> 88 -> 92 -> 96 -> 99）逐级微提，彻底消除“深底却被无故漂白成淡粉/纯白”的割裂感；
 * - 浅底（`preferDark = true`）：优先采用与 `CoverColorRoles(isDark = false)` 同源的 OKLCH Tone 40，
 *   不足时逐级下探（36 -> 32 -> 28 -> 24 -> 20 -> 16 -> 12 -> 8），并以纯中性墨黑而非冷蓝锚点兜底，杜绝暖色偏蓝。
 */
internal fun ensureWcagAccentContrast(
    seed: Color,
    background: Color,
    preferDark: Boolean,
    minRatio: Float = 4.5f,
    darkMinLuminance: Float = 0.46f
): Color {
    val palette = seed.toTonalPalette()
    if (preferDark) {
        val tones = intArrayOf(40, 36, 32, 28, 24, 20, 16, 12, 8)
        for (tone in tones) {
            val candidate = palette.tone(tone)
            if (candidate.wcagContrastRatio(background) >= minRatio) {
                return candidate
            }
        }
        val deepest = palette.tone(8)
        val neutralAnchor = Color(0xFF0A0C10)
        val blended = lerp(deepest, neutralAnchor, 0.55f)
        return if (blended.wcagContrastRatio(background) >= deepest.wcagContrastRatio(background)) blended else deepest
    } else {
        val unifiedDarkStage = seed.readableOnDarkSurface(minLuminance = darkMinLuminance)
        if (unifiedDarkStage.wcagContrastRatio(background) >= minRatio) {
            return unifiedDarkStage
        }
        val tones = intArrayOf(76, 80, 84, 88, 92, 96, 99)
        for (tone in tones) {
            val candidate = palette.tone(tone)
            if (candidate.wcagContrastRatio(background) >= minRatio) {
                return candidate
            }
        }
        return Color.White
    }
}

internal fun resolveImmersiveInkPalette(
    topColor: Color,
    bottomColor: Color,
    bottomDeepColor: Color,
    accentPrimary: Color = ConceptPrimary,
    accentSecondary: Color = ConceptCyanAccent
): ImmersiveInkPalette {
    val topLum = topColor.perceptualLuminance()
    val bottomLum = bottomColor.perceptualLuminance() * 0.45f + bottomDeepColor.perceptualLuminance() * 0.55f
    val useDarkTopInk = topLum >= 0.38f
    val useDarkBottomInk = bottomLum >= 0.30f

    // 浅底文字基色采用中性黑与封面同色相深阶（Tone 14）融合，避免硬编码冷蓝 #0E1B2B 污染暖色封面
    val topDarkBase = lerp(Color(0xFF101318), topColor.toTonalPalette().tone(14), 0.35f)
    val botDarkBase = lerp(Color(0xFF101318), bottomDeepColor.toTonalPalette().tone(14), 0.40f)

    val topInk = if (useDarkTopInk) topDarkBase else Color.White
    val bottomPrimaryInk = if (useDarkBottomInk) botDarkBase else Color.White
    val bottomRef = lerp(bottomColor, bottomDeepColor, 0.50f)

    // 顶栏动态取色与鎏金音质色（深底优先对齐全站 readableOnDarkSurface，浅底对齐 OKLCH Tone 40）
    val topAccent = ensureWcagAccentContrast(
        seed = accentPrimary,
        background = topColor,
        preferDark = useDarkTopInk,
        minRatio = 4.2f,
        darkMinLuminance = 0.46f
    )
    val topAccentBg = if (useDarkTopInk) {
        topAccent.copy(alpha = 0.14f)
    } else {
        topAccent.copy(alpha = 0.22f)
    }
    val topGoldAccent = if (useDarkTopInk) Color(0xFF8C5A00) else VipGold
    val topGoldBg = if (useDarkTopInk) Color(0xFF8C5A00).copy(alpha = 0.15f) else VipGold.copy(alpha = 0.20f)

    // 下半区微风特色双色动态取色（深底优先 1:1 复刻黑胶/圆角封面页与歌词页的 readableOnDarkSurface，保证三态一致）
    val bottomAccentPrimary = ensureWcagAccentContrast(
        seed = accentPrimary,
        background = bottomRef,
        preferDark = useDarkBottomInk,
        minRatio = 4.5f,
        darkMinLuminance = 0.46f
    )
    val bottomAccentSecondary = ensureWcagAccentContrast(
        seed = accentSecondary,
        background = bottomRef,
        preferDark = useDarkBottomInk,
        minRatio = 4.2f,
        darkMinLuminance = 0.50f
    )

    // 彗星拖尾进度条主/辅流光色：深底保留与黑胶/方形一致的浓郁原味取色（满足图形 >= 3.0:1 对比度即可），浅底采用高对比深色阶
    val progressPrimary = if (!useDarkBottomInk && accentPrimary.wcagContrastRatio(bottomRef) >= 3.0f) {
        accentPrimary
    } else {
        bottomAccentPrimary
    }
    val progressSecondary = if (!useDarkBottomInk && accentSecondary.wcagContrastRatio(bottomRef) >= 3.0f) {
        accentSecondary
    } else {
        bottomAccentSecondary
    }

    // 核心播放/暂停流光渐变圆键配色：保留微风标志性动态封面渐变与呼吸光环，同时保证键内播放/暂停符号 WCAG AA+ 高对比
    val playButtonPrimary: Color
    val playButtonSecondary: Color
    val playButtonIconTint: Color
    if (useDarkBottomInk) {
        val pTone = accentPrimary.toTonalPalette()
        val sTone = accentSecondary.toTonalPalette()
        playButtonPrimary = pTone.tone(40)
        playButtonSecondary = sTone.tone(46)
        playButtonIconTint = Color.White
    } else {
        playButtonPrimary = accentPrimary
        playButtonSecondary = accentSecondary
        val midBtnColor = lerp(playButtonPrimary, playButtonSecondary, 0.36f)
        playButtonIconTint = if (midBtnColor.wcagContrastRatio(Color.White) >= 3.2f) {
            Color.White
        } else {
            Color(0xFF0D1624)
        }
    }

    val badgeBg = if (useDarkBottomInk) {
        bottomAccentPrimary.copy(alpha = 0.16f)
    } else {
        bottomAccentPrimary.copy(alpha = 0.26f)
    }
    val badgeText = if (useDarkBottomInk) bottomAccentPrimary else Color.White

    return ImmersiveInkPalette(
        useDarkTopInk = useDarkTopInk,
        useDarkBottomInk = useDarkBottomInk,
        topInk = topInk,
        topSecondaryInk = topInk.copy(alpha = if (useDarkTopInk) 0.72f else 0.78f),
        topPillBg = topInk.copy(alpha = if (useDarkTopInk) 0.09f else 0.14f),
        topAccent = topAccent,
        topAccentBg = topAccentBg,
        topGoldAccent = topGoldAccent,
        topGoldBg = topGoldBg,
        bottomPrimaryInk = bottomPrimaryInk,
        bottomSecondaryInk = bottomPrimaryInk.copy(alpha = if (useDarkBottomInk) 0.68f else 0.76f),
        bottomDimLyricInk = bottomPrimaryInk.copy(alpha = if (useDarkBottomInk) 0.34f else 0.44f),
        bottomSubLyricInk = bottomPrimaryInk.copy(alpha = if (useDarkBottomInk) 0.50f else 0.66f),
        bottomPillBg = bottomPrimaryInk.copy(alpha = if (useDarkBottomInk) 0.085f else 0.15f),
        bottomPillActiveBg = bottomPrimaryInk.copy(alpha = if (useDarkBottomInk) 0.16f else 0.25f),
        bottomAccentPrimary = bottomAccentPrimary,
        bottomAccentSecondary = bottomAccentSecondary,
        bottomAccentBadgeBg = badgeBg,
        bottomAccentBadgeText = badgeText,
        playButtonBg = bottomPrimaryInk.copy(alpha = if (useDarkBottomInk) 0.14f else 0.18f),
        playButtonPrimary = playButtonPrimary,
        playButtonSecondary = playButtonSecondary,
        playButtonIconTint = playButtonIconTint,
        trackBg = bottomPrimaryInk.copy(alpha = if (useDarkBottomInk) 0.15f else 0.18f),
        trackActive = bottomAccentPrimary,
        thumbColor = if (useDarkBottomInk) bottomAccentPrimary else Color.White,
        climaxDotColor = if (useDarkBottomInk) Color(0xFFD48806) else VipGold,
        bottomColorRef = bottomRef,
        progressPrimary = progressPrimary,
        progressSecondary = progressSecondary
    )
}

private val ImmersiveBackgroundOklabEasing = CubicBezierEasing(0.22f, 0.0f, 0.18f, 1.0f)

/**
 * 沉浸渐变歌词页 / 沉浸横屏「柔雾封面微澜 (Cover Mist Veil)」OKLab 深绒压暗与三色云雾调色板：
 * - 摒弃扁平死板的 72% 纯黑蒙版，依据当前专辑封面的 OKLab 暗绒色阶生成上/中/下三段呼吸通透的深绒压暗层；
 * - 中段适度透出大半径虚化封面微雾纹理，同时确保纯白/封面动态流光歌词稳定满足高对比度阅读要求。
 */
@Immutable
internal data class ImmersiveVelvetVeilPalette(
    val topVelvet: Color,
    val midVelvet: Color,
    val bottomVelvet: Color,
    val topAlpha: Float,
    val midAlpha: Float,
    val bottomAlpha: Float,
    val cloudPrimary: Color,
    val cloudSecondary: Color,
    val cloudTertiary: Color
)

internal fun resolveImmersiveVelvetVeilPalette(
    meshPrimary: Color,
    meshSecondary: Color,
    meshTertiary: Color,
    bottomDeepColor: Color,
    accentPrimary: Color = ConceptPrimary,
    accentSecondary: Color = ConceptCyanAccent,
    accentTertiary: Color = ConceptVioletAccent,
    lyricDarkScrimAlpha: Float = 0.72f,
    isLandscape: Boolean = false
): ImmersiveVelvetVeilPalette {
    val safeDim = lyricDarkScrimAlpha.coerceIn(0.40f, 0.92f)
    val dimNorm = ((safeDim - 0.40f) / 0.52f).coerceIn(0f, 1f)

    // 以封面提取深阶为色相骨架融合夜空基色，杜绝浅色封面发灰与深色封面死黑
    val deepBottomAnchor = bottomDeepColor.toTonalPalette().tone(14)
    val topVelvet = lerp(Color(0xFF060911), meshPrimary, 0.62f)
    val midVelvet = lerp(Color(0xFF070B14), lerp(meshPrimary, meshSecondary, 0.50f), 0.56f)
    val bottomVelvet = lerp(Color(0xFF05080F), lerp(deepBottomAnchor, meshTertiary, 0.48f), 0.58f)

    val landscapeAttenuation = if (isLandscape) 0.88f else 1.0f
    val topAlpha = ((0.38f + dimNorm * 0.48f) * landscapeAttenuation).coerceIn(0.32f, 0.88f)
    val midAlpha = ((0.28f + dimNorm * 0.46f) * landscapeAttenuation).coerceIn(0.24f, 0.84f)
    val bottomAlpha = ((0.42f + dimNorm * 0.46f) * landscapeAttenuation).coerceIn(0.36f, 0.90f)

    return ImmersiveVelvetVeilPalette(
        topVelvet = topVelvet,
        midVelvet = midVelvet,
        bottomVelvet = bottomVelvet,
        topAlpha = topAlpha,
        midAlpha = midAlpha,
        bottomAlpha = bottomAlpha,
        cloudPrimary = accentPrimary.readableOnDarkSurface(minLuminance = 0.46f),
        cloudSecondary = accentSecondary.readableOnDarkSurface(minLuminance = 0.50f),
        cloudTertiary = accentTertiary.readableOnDarkSurface(minLuminance = 0.46f)
    )
}

/**
 * 极轻量 128×128 可平铺细腻微粒抗色带贴图缓存（全进程 64KB，0 帧分配，彻底消除 OLED 暗部渐变色带并赋予丝绒胶片质感）。
 */
private object ImmersiveVelvetGrainCache {
    @Volatile
    private var cachedShader: BitmapShader? = null

    fun getOrCreateShader(): BitmapShader {
        cachedShader?.let { return it }
        synchronized(this) {
            cachedShader?.let { return it }
            val size = 128
            val pixels = IntArray(size * size)
            var state = 0x6D2B79F5
            for (i in pixels.indices) {
                var x = state
                x = x xor (x shl 13)
                x = x xor (x ushr 17)
                x = x xor (x shl 5)
                state = x
                val v1 = ((x ushr 8) and 0xFF)
                val v2 = ((x ushr 16) and 0xFF)
                // 三角分布微粒（均值 128，分布紧凑自然无粗噪点）
                val lum = (v1 + v2) ushr 1
                pixels[i] = (0xFF shl 24) or (lum shl 16) or (lum shl 8) or lum
            }
            val bmp = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
            val shader = BitmapShader(bmp, AndroidShader.TileMode.REPEAT, AndroidShader.TileMode.REPEAT)
            cachedShader = shader
            return shader
        }
    }
}

/**
 * 沉浸渐变歌词页 / 沉浸横屏「柔雾封面微澜」Draw-Phase 零分配原生 Shader 复用池：
 * - 彻底消除 30/120 FPS 下每帧 `Brush.verticalGradient` / `Brush.radialGradient` 的堆与 SkShader 分配；
 * - 暗角与横屏薄纱仅随尺寸重建一次，深绒三段渐变与三团云雾 Shader 仅随色值变化懒更新，绘制期仅复用 `Matrix` 与 `Paint.alpha`；
 * - 云雾使用 `drawCircle(cx, cy, radius)` 替代全屏 `drawRect` 减少约 21% 透明角区像素过绘，视觉像素 100% 等价。
 */
private class ImmersiveMistVeilDrawPool {
    private val velvetPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val cloudPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            blendMode = AndroidBlendMode.SCREEN
        } else {
            @Suppress("DEPRECATION")
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        }
    }
    private val vignettePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val landscapeScrimPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val cloudMatrix = Matrix()

    private var cachedVelvetH: Float = -1f
    private var cachedVTop: Int = 0
    private var cachedVMid: Int = 0
    private var cachedVBot: Int = 0
    private var velvetShader: LinearGradient? = null

    private var cachedCloud1Rgb: Int = Int.MIN_VALUE
    private var cloud1Shader: RadialGradient? = null
    private var cachedCloud2Rgb: Int = Int.MIN_VALUE
    private var cloud2Shader: RadialGradient? = null
    private var cachedCloud3Rgb: Int = Int.MIN_VALUE
    private var cloud3Shader: RadialGradient? = null

    private var cachedVigW: Float = -1f
    private var cachedVigH: Float = -1f
    private var vignetteShader: RadialGradient? = null

    private var cachedLandW: Float = -1f
    private var landscapeScrimShader: LinearGradient? = null

    private fun ensureVelvetShader(h: Float, vTop: Int, vMid: Int, vBot: Int): LinearGradient {
        val existing = velvetShader
        if (existing != null && cachedVelvetH == h && cachedVTop == vTop && cachedVMid == vMid && cachedVBot == vBot) {
            return existing
        }
        val created = LinearGradient(
            0f,
            0f,
            0f,
            h.coerceAtLeast(1f),
            intArrayOf(vTop, vMid, vBot),
            floatArrayOf(0.00f, 0.44f, 1.00f),
            AndroidShader.TileMode.CLAMP
        )
        cachedVelvetH = h
        cachedVTop = vTop
        cachedVMid = vMid
        cachedVBot = vBot
        velvetShader = created
        return created
    }

    private fun ensureCloudShader(slot: Int, color: Color): RadialGradient {
        val rgb = color.toArgb() and 0x00FFFFFF
        when (slot) {
            0 -> {
                val existing = cloud1Shader
                if (existing != null && cachedCloud1Rgb == rgb) return existing
                val midAlpha = (0.36f * 255f).roundToInt().coerceIn(0, 255)
                val created = RadialGradient(
                    0f,
                    0f,
                    1f,
                    intArrayOf((0xFF shl 24) or rgb, (midAlpha shl 24) or rgb, 0x00000000),
                    floatArrayOf(0f, 0.5f, 1f),
                    AndroidShader.TileMode.CLAMP
                )
                cachedCloud1Rgb = rgb
                cloud1Shader = created
                return created
            }
            1 -> {
                val existing = cloud2Shader
                if (existing != null && cachedCloud2Rgb == rgb) return existing
                val midAlpha = (0.34f * 255f).roundToInt().coerceIn(0, 255)
                val created = RadialGradient(
                    0f,
                    0f,
                    1f,
                    intArrayOf((0xFF shl 24) or rgb, (midAlpha shl 24) or rgb, 0x00000000),
                    floatArrayOf(0f, 0.5f, 1f),
                    AndroidShader.TileMode.CLAMP
                )
                cachedCloud2Rgb = rgb
                cloud2Shader = created
                return created
            }
            else -> {
                val existing = cloud3Shader
                if (existing != null && cachedCloud3Rgb == rgb) return existing
                val created = RadialGradient(
                    0f,
                    0f,
                    1f,
                    intArrayOf((0xFF shl 24) or rgb, 0x00000000),
                    floatArrayOf(0f, 1f),
                    AndroidShader.TileMode.CLAMP
                )
                cachedCloud3Rgb = rgb
                cloud3Shader = created
                return created
            }
        }
    }

    private fun ensureVignetteShader(w: Float, h: Float, maxDim: Float): RadialGradient {
        val existing = vignetteShader
        if (existing != null && cachedVigW == w && cachedVigH == h) return existing
        val edgeAlpha = (0.28f * 255f).roundToInt().coerceIn(0, 255)
        val created = RadialGradient(
            w * 0.5f,
            h * 0.46f,
            (maxDim * 0.82f).coerceAtLeast(1f),
            intArrayOf(0x00000000, 0x00000000, (edgeAlpha shl 24) or 0x04070E),
            floatArrayOf(0.00f, 0.62f, 1.00f),
            AndroidShader.TileMode.CLAMP
        )
        cachedVigW = w
        cachedVigH = h
        vignetteShader = created
        return created
    }

    private fun ensureLandscapeScrimShader(w: Float): LinearGradient {
        val existing = landscapeScrimShader
        if (existing != null && cachedLandW == w) return existing
        val midAlpha = (0.12f * 255f).roundToInt().coerceIn(0, 255)
        val endAlpha = (0.20f * 255f).roundToInt().coerceIn(0, 255)
        val created = LinearGradient(
            0f,
            0f,
            w.coerceAtLeast(1f),
            0f,
            intArrayOf(0x00000000, 0x00000000, (midAlpha shl 24) or 0x050810, (endAlpha shl 24) or 0x04070E),
            floatArrayOf(0.00f, 0.46f, 0.76f, 1.00f),
            AndroidShader.TileMode.CLAMP
        )
        cachedLandW = w
        landscapeScrimShader = created
        return created
    }

    fun draw(
        nc: android.graphics.Canvas,
        w: Float,
        h: Float,
        vp: Float,
        t: Double,
        isLandscape: Boolean,
        vTopColor: Color,
        vMidColor: Color,
        vBotColor: Color,
        vTopAlpha: Float,
        vMidAlpha: Float,
        vBotAlpha: Float,
        cloudPrimary: Color,
        cloudSecondary: Color,
        cloudTertiary: Color,
        grainPaint: Paint
    ) {
        if (w <= 1f || h <= 1f || vp <= 0.002f) return
        val maxDim = maxOf(w, h)

        nc.save()
        nc.clipRect(0f, 0f, w, h)
        try {
            // 1. OKLab 封面同色相深绒三段压暗层（稳态 0 分配复用 LinearGradient）
            val vTopArgb = vTopColor.copy(alpha = (vTopAlpha * vp).coerceIn(0f, 0.94f)).toArgb()
            val vMidArgb = vMidColor.copy(alpha = (vMidAlpha * vp).coerceIn(0f, 0.90f)).toArgb()
            val vBotArgb = vBotColor.copy(alpha = (vBotAlpha * vp).coerceIn(0f, 0.95f)).toArgb()
            velvetPaint.shader = ensureVelvetShader(h, vTopArgb, vMidArgb, vBotArgb)
            nc.drawRect(0f, 0f, w, h, velvetPaint)

            // 2. 三团无理频超缓漂移柔光云雾（复用单位 RadialGradient + Matrix + SCREEN 混合，0 堆分配）
            val c1X = w * (0.24f + 0.14f * cos(t * 0.115).toFloat() + 0.05f * sin(t * 0.186).toFloat())
            val c1Y = h * (0.26f + 0.11f * sin(t * 0.097).toFloat() + 0.04f * cos(t * 0.151).toFloat())
            val c1Alpha = (((0.17f + 0.045f * sin(t * 0.163 + 0.5).toFloat()) * vp).coerceIn(0f, 0.28f) * 255f).roundToInt()
            if (c1Alpha > 0) {
                val r1 = maxDim * 0.64f
                val s1 = ensureCloudShader(0, cloudPrimary)
                cloudMatrix.setScale(r1, r1)
                cloudMatrix.postTranslate(c1X, c1Y)
                s1.setLocalMatrix(cloudMatrix)
                cloudPaint.shader = s1
                cloudPaint.alpha = c1Alpha
                nc.drawCircle(c1X, c1Y, r1, cloudPaint)
            }

            val c2X = w * (0.78f - 0.14f * sin(t * 0.107 * 1.4142 + 1.3).toFloat())
            val c2Y = h * (0.70f + 0.12f * cos(t * 0.112 * 1.6180 + 0.8).toFloat())
            val c2Alpha = (((0.15f + 0.042f * cos(t * 0.149 + 2.1).toFloat()) * vp).coerceIn(0f, 0.25f) * 255f).roundToInt()
            if (c2Alpha > 0) {
                val r2 = maxDim * 0.60f
                val s2 = ensureCloudShader(1, cloudSecondary)
                cloudMatrix.setScale(r2, r2)
                cloudMatrix.postTranslate(c2X, c2Y)
                s2.setLocalMatrix(cloudMatrix)
                cloudPaint.shader = s2
                cloudPaint.alpha = c2Alpha
                nc.drawCircle(c2X, c2Y, r2, cloudPaint)
            }

            val c3X = w * (0.52f + 0.16f * sin(t * 0.091 * 1.7320 + 2.7).toFloat())
            val c3Y = h * (0.48f - 0.11f * cos(t * 0.103 * 1.4142 + 1.1).toFloat())
            val c3Alpha = (((0.11f + 0.035f * sin(t * 0.137 + 3.4).toFloat()) * vp).coerceIn(0f, 0.20f) * 255f).roundToInt()
            if (c3Alpha > 0) {
                val r3 = maxDim * 0.52f
                val s3 = ensureCloudShader(2, cloudTertiary)
                cloudMatrix.setScale(r3, r3)
                cloudMatrix.postTranslate(c3X, c3Y)
                s3.setLocalMatrix(cloudMatrix)
                cloudPaint.shader = s3
                cloudPaint.alpha = c3Alpha
                nc.drawCircle(c3X, c3Y, r3, cloudPaint)
            }

            // 3. 轻盈光学暗角与横屏右侧歌词保护薄纱（按尺寸缓存，仅调 Paint.alpha 零分配）
            val vpAlphaInt = (vp * 255f).roundToInt().coerceIn(0, 255)
            if (vpAlphaInt > 0) {
                vignettePaint.shader = ensureVignetteShader(w, h, maxDim)
                vignettePaint.alpha = vpAlphaInt
                nc.drawRect(0f, 0f, w, h, vignettePaint)

                if (isLandscape) {
                    landscapeScrimPaint.shader = ensureLandscapeScrimShader(w)
                    landscapeScrimPaint.alpha = vpAlphaInt
                    nc.drawRect(0f, 0f, w, h, landscapeScrimPaint)
                }
            }

            // 4. 细腻丝绒微粒抗 OLED 暗部色带（0 堆分配平铺 BitmapShader）
            grainPaint.alpha = (vp * 8.5f).roundToInt().coerceIn(0, 12)
            if (grainPaint.alpha > 0) {
                nc.drawRect(0f, 0f, w, h, grainPaint)
            }
        } finally {
            nc.restore()
        }
    }
}

/**
 * 全屏「沉浸渐变」融合背景 + 居中下移满宽羽化专辑封面宿主 + 歌词页/横屏「柔雾封面微澜」引擎：
 * - 竖屏封面页：封面居中下移并上下双端宽幅 S 曲线羽化融入上下提取主色（0 FPS 静态零唤醒）；
 * - 切入专属歌词页或沉浸横屏时：封面不再直接消失成死黑，而是平滑放大铺满并化作大半径柔雾纹理，
 *   叠加 OKLab 封面深绒三段压暗层、3 团超缓呼吸漂移的三色柔光云雾与抗色带丝绒微粒（暂停/离页/减弱动态即刻回落 0 FPS）。
 */
@Composable
internal fun IsolatedImmersiveGradientBackgroundHost(
    coverUrl: String,
    targetTopColor: Color,
    targetBottomColor: Color,
    targetBottomDeepColor: Color,
    targetMeshPrimary: Color = Color(0xFF0E1A2F),
    targetMeshSecondary: Color = Color(0xFF13233F),
    targetMeshTertiary: Color = Color(0xFF191B38),
    targetAccentPrimary: Color = ConceptPrimary,
    targetAccentSecondary: Color = ConceptCyanAccent,
    targetAccentTertiary: Color = ConceptVioletAccent,
    dynamicCoverAccentEnabled: Boolean = true,
    showFullBleedArtwork: Boolean,
    lyricDarkScrimAlpha: Float,
    isPlaying: Boolean = false,
    renderActive: Boolean = true,
    isLandscape: Boolean = false,
    coverDragXProvider: () -> Float
) {
    val reducedMotion = LocalReducedMotionEnabled.current
    val isScreenVisible = rememberIsScreenActiveAndVisible()
    val isPowerSaveMode = rememberIsPowerSaveMode()
    val bgAnimMs = if (reducedMotion) 120 else 680

    val targetVelvet = remember(
        targetMeshPrimary,
        targetMeshSecondary,
        targetMeshTertiary,
        targetBottomDeepColor,
        targetAccentPrimary,
        targetAccentSecondary,
        targetAccentTertiary,
        dynamicCoverAccentEnabled,
        lyricDarkScrimAlpha,
        isLandscape
    ) {
        resolveImmersiveVelvetVeilPalette(
            meshPrimary = targetMeshPrimary,
            meshSecondary = targetMeshSecondary,
            meshTertiary = targetMeshTertiary,
            bottomDeepColor = targetBottomDeepColor,
            accentPrimary = if (dynamicCoverAccentEnabled) targetAccentPrimary else ConceptPrimary,
            accentSecondary = if (dynamicCoverAccentEnabled) targetAccentSecondary else ConceptCyanAccent,
            accentTertiary = if (dynamicCoverAccentEnabled) targetAccentTertiary else ConceptVioletAccent,
            lyricDarkScrimAlpha = lyricDarkScrimAlpha,
            isLandscape = isLandscape
        )
    }

    // 全部保持为 State<Color> / State<Float>，仅在 drawBehind 绘制阶段读取 .value，
    // 彻底消除切歌与开关取色期间对 Crossfade / AsyncImage 的 60+ 次无谓重组
    val topColorState = animateColorAsState(
        targetValue = targetTopColor,
        animationSpec = tween(durationMillis = bgAnimMs, easing = ImmersiveBackgroundOklabEasing),
        label = "immersiveTop"
    )
    val bottomColorState = animateColorAsState(
        targetValue = targetBottomColor,
        animationSpec = tween(durationMillis = bgAnimMs, easing = ImmersiveBackgroundOklabEasing),
        label = "immersiveBot"
    )
    val bottomDeepColorState = animateColorAsState(
        targetValue = targetBottomDeepColor,
        animationSpec = tween(durationMillis = bgAnimMs, easing = ImmersiveBackgroundOklabEasing),
        label = "immersiveBotDeep"
    )
    val accentPrimaryState = animateColorAsState(
        targetValue = if (dynamicCoverAccentEnabled) targetAccentPrimary else ConceptPrimary,
        animationSpec = tween(durationMillis = bgAnimMs, easing = ImmersiveBackgroundOklabEasing),
        label = "immersiveAmbientAccent1"
    )
    val accentSecondaryState = animateColorAsState(
        targetValue = if (dynamicCoverAccentEnabled) targetAccentSecondary else ConceptCyanAccent,
        animationSpec = tween(durationMillis = bgAnimMs, easing = ImmersiveBackgroundOklabEasing),
        label = "immersiveAmbientAccent2"
    )
    val velvetTopState = animateColorAsState(
        targetValue = targetVelvet.topVelvet,
        animationSpec = tween(durationMillis = bgAnimMs, easing = ImmersiveBackgroundOklabEasing),
        label = "immersiveVelvetTop"
    )
    val velvetMidState = animateColorAsState(
        targetValue = targetVelvet.midVelvet,
        animationSpec = tween(durationMillis = bgAnimMs, easing = ImmersiveBackgroundOklabEasing),
        label = "immersiveVelvetMid"
    )
    val velvetBottomState = animateColorAsState(
        targetValue = targetVelvet.bottomVelvet,
        animationSpec = tween(durationMillis = bgAnimMs, easing = ImmersiveBackgroundOklabEasing),
        label = "immersiveVelvetBot"
    )
    val cloudPrimaryState = animateColorAsState(
        targetValue = targetVelvet.cloudPrimary,
        animationSpec = tween(durationMillis = bgAnimMs, easing = ImmersiveBackgroundOklabEasing),
        label = "immersiveMistCloud1"
    )
    val cloudSecondaryState = animateColorAsState(
        targetValue = targetVelvet.cloudSecondary,
        animationSpec = tween(durationMillis = bgAnimMs, easing = ImmersiveBackgroundOklabEasing),
        label = "immersiveMistCloud2"
    )
    val cloudTertiaryState = animateColorAsState(
        targetValue = targetVelvet.cloudTertiary,
        animationSpec = tween(durationMillis = bgAnimMs, easing = ImmersiveBackgroundOklabEasing),
        label = "immersiveMistCloud3"
    )
    val velvetTopAlphaState = animateFloatAsState(
        targetValue = targetVelvet.topAlpha,
        animationSpec = tween(durationMillis = if (reducedMotion) 90 else 360, easing = FastOutSlowInEasing),
        label = "immersiveVelvetTopAlpha"
    )
    val velvetMidAlphaState = animateFloatAsState(
        targetValue = targetVelvet.midAlpha,
        animationSpec = tween(durationMillis = if (reducedMotion) 90 else 360, easing = FastOutSlowInEasing),
        label = "immersiveVelvetMidAlpha"
    )
    val velvetBottomAlphaState = animateFloatAsState(
        targetValue = targetVelvet.bottomAlpha,
        animationSpec = tween(durationMillis = if (reducedMotion) 90 else 360, easing = FastOutSlowInEasing),
        label = "immersiveVelvetBotAlpha"
    )
    val isTargetBotLight = remember(targetBottomColor) {
        targetBottomColor.perceptualLuminance() >= 0.30f
    }
    val targetAmbientGlowAlpha = if (dynamicCoverAccentEnabled) {
        if (isTargetBotLight) 0.12f else 0.16f
    } else {
        0.06f
    }
    val ambientGlowAlphaState = animateFloatAsState(
        targetValue = targetAmbientGlowAlpha,
        animationSpec = tween(
            durationMillis = if (reducedMotion) 100 else 480,
            easing = FastOutSlowInEasing
        ),
        label = "immersiveAmbientGlowAlpha"
    )
    val artworkAlphaState = animateFloatAsState(
        targetValue = if (showFullBleedArtwork) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (reducedMotion) 90 else 400,
            easing = FastOutSlowInEasing
        ),
        label = "immersiveArtworkAlpha"
    )
    val veilProgressState = animateFloatAsState(
        targetValue = if (showFullBleedArtwork) 0f else 1f,
        animationSpec = tween(
            durationMillis = if (reducedMotion) 90 else 420,
            easing = FastOutSlowInEasing
        ),
        label = "immersiveCoverMistVeilProgress"
    )

    // 柔雾微澜 3 团超缓云雾漂移相位（35–55s 超缓周期）：30 FPS 常态 / 24 FPS 省电档在视觉上与 120 FPS 亚像素等价，
    // 但降低 75% 背景 GPU 过绘；竖屏封面页与暂停态严格 0 FPS；封面<->歌词及切歌过渡仍由 Compose 动画以满帧 120Hz 驱动
    val mistElapsedSecState = remember { mutableDoubleStateOf(11.3) }
    val shouldAnimateMistClouds = !showFullBleedArtwork &&
        isPlaying &&
        renderActive &&
        isScreenVisible &&
        !reducedMotion
    val targetMistFps = resolveAmbientBackgroundTargetFps(
        explicitMaxFps = if (isPowerSaveMode) 24 else 30,
        isPowerSaveMode = isPowerSaveMode
    )
    LaunchedEffect(shouldAnimateMistClouds, targetMistFps) {
        if (!shouldAnimateMistClouds) return@LaunchedEffect
        val frameIntervalMs = if (targetMistFps > 0) (1000L / targetMistFps).coerceAtLeast(8L) else 0L
        val minIntervalNanos = if (targetMistFps > 0) ((1_000_000_000L / targetMistFps) - 2_000_000L).coerceAtLeast(0L) else 0L
        var lastNanos = 0L
        var lastEmittedNanos = 0L
        var lastEmitSystemNanos = 0L
        while (isActive) {
            if (frameIntervalMs > 0L && lastEmitSystemNanos > 0L) {
                val sleepMs = frameIntervalMs - ((System.nanoTime() - lastEmitSystemNanos) / 1_000_000L) - 2L
                if (sleepMs > 0L) delay(sleepMs)
            }
            withFrameNanos { nanos ->
                if (minIntervalNanos > 0L && lastEmittedNanos > 0L && (nanos - lastEmittedNanos) < minIntervalNanos) {
                    return@withFrameNanos
                }
                lastEmittedNanos = nanos
                lastEmitSystemNanos = System.nanoTime()
                val dt = if (lastNanos == 0L) 0.016 else ((nanos - lastNanos) / 1_000_000_000.0).coerceIn(0.001, 0.08)
                lastNanos = nanos
                mistElapsedSecState.doubleValue += dt
            }
        }
    }

    val context = LocalContext.current
    val density = LocalDensity.current
    val resolvedArtworkUrl = remember(coverUrl) {
        if (coverUrl.isBlank()) ""
        else normalizeKugouThumbUrl(coverUrl, "720").ifBlank { coverUrl }
    }
    val resolvedMistCoverUrl = remember(coverUrl) {
        if (coverUrl.isBlank()) ""
        else normalizeKugouThumbUrl(coverUrl, "400").ifBlank { coverUrl }
    }
    val mistDownsampleFactor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) 4f else 1f
    val mistBlurRenderEffect = remember(density, mistDownsampleFactor) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val fullRadiusPx = with(density) { 42.dp.toPx() }.coerceIn(28f, 140f)
            val downsampledRadiusPx = (fullRadiusPx / mistDownsampleFactor).coerceIn(7f, 36f)
            AndroidRenderEffect.createBlurEffect(
                downsampledRadiusPx,
                downsampledRadiusPx,
                AndroidShader.TileMode.MIRROR
            ).asComposeRenderEffect()
        } else {
            null
        }
    }
    val mistVeilDrawPool = remember { ImmersiveMistVeilDrawPool() }
    val grainPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = ImmersiveVelvetGrainCache.getOrCreateShader()
        }
    }
    val shouldMountMistArtwork by remember(showFullBleedArtwork) {
        derivedStateOf { !showFullBleedArtwork || veilProgressState.value > 0.004f }
    }
    val shouldMountFullBleedArtwork by remember(showFullBleedArtwork) {
        derivedStateOf { showFullBleedArtwork || artworkAlphaState.value > 0.004f }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isCompactHeight = maxHeight < 720.dp
        val mistTargetW = (maxWidth / mistDownsampleFactor).coerceAtLeast(1.dp)
        val mistTargetH = (maxHeight / mistDownsampleFactor).coerceAtLeast(1.dp)
        // 封面居中下移：视觉中心落在约 41% 屏高（紧贴顶栏与歌词之间的视觉中心），同时尽量保持 1:1 构图完整不裁切左右边缘
        val artHeight = minOf(
            maxWidth * 1.08f,
            maxHeight * if (isCompactHeight) 0.51f else 0.55f
        )
        val artCenterY = maxHeight * if (isCompactHeight) 0.39f else 0.415f
        val artTop = (artCenterY - artHeight * 0.5f).coerceAtLeast(maxHeight * 0.115f)
        val safeMaxH = maxHeight.value.coerceAtLeast(1f)
        val artTopFrac = (artTop.value / safeMaxH).coerceIn(0.11f, 0.28f)
        val artBottomFrac = ((artTop.value + artHeight.value) / safeMaxH).coerceIn(0.56f, 0.72f)
        val artMidFrac = ((artTopFrac + artBottomFrac) * 0.5f).coerceIn(0.32f, 0.50f)
        val bottomAnchorFrac = (artBottomFrac - 0.08f).coerceIn(artMidFrac + 0.06f, 0.66f)
        val lowerMidFrac = ((bottomAnchorFrac + 1f) * 0.5f).coerceIn(bottomAnchorFrac + 0.05f, 0.88f)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val topColor = topColorState.value
                    val bottomColor = bottomColorState.value
                    val bottomDeepColor = bottomDeepColorState.value
                    val accentPrimary = accentPrimaryState.value
                    val accentSecondary = accentSecondaryState.value
                    val ambientGlowAlpha = ambientGlowAlphaState.value

                    val isTopLight = topColor.perceptualLuminance() >= 0.38f
                    val topHeaderEdge = if (isTopLight) {
                        lerp(topColor, Color.White, 0.06f)
                    } else {
                        lerp(topColor, Color(0xFF0A101C), 0.12f)
                    }
                    val midBlend = lerp(topColor, bottomColor, 0.45f)
                    val lowerMid = lerp(bottomColor, bottomDeepColor, 0.52f)
                    val verticalBgBrush = Brush.verticalGradient(
                        0.00f to topHeaderEdge,
                        artTopFrac to topColor,
                        artMidFrac to midBlend,
                        bottomAnchorFrac to bottomColor,
                        lowerMidFrac to lowerMid,
                        1.00f to bottomDeepColor
                    )
                    val rightGlowBrush = Brush.radialGradient(
                        colors = listOf(
                            accentPrimary.copy(alpha = ambientGlowAlpha),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.88f, size.height * 0.62f),
                        radius = (size.width * 0.86f).coerceAtLeast(1f)
                    )
                    val leftGlowBrush = Brush.radialGradient(
                        colors = listOf(
                            accentSecondary.copy(alpha = ambientGlowAlpha * 0.85f),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.12f, size.height * 0.86f),
                        radius = (size.width * 0.88f).coerceAtLeast(1f)
                    )
                    onDrawBehind {
                        drawRect(brush = verticalBgBrush)
                        // 微风双色动态取色氛围漫射（开启/关闭智能取色平滑缓动，0 FPS 静态零唤醒）
                        drawRect(brush = rightGlowBrush)
                        drawRect(brush = leftGlowBrush)
                    }
                }
        ) {
            // 柔雾封面微澜 Layer 1：API 31+ 在 1/4 分辨率离屏容器内执行镜像高斯模糊（FBO 显存 -93.7%，模糊算力 -20x），
            // 外层独立承载 alpha 与 scale 过渡使 HWUI 在封面<->歌词切换期缓存内层模糊纹理、零逐帧重模糊
            if (resolvedMistCoverUrl.isNotBlank() && shouldMountMistArtwork) {
                val mistDecodeSize = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) 256 else 48
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val vp = veilProgressState.value
                            alpha = vp
                            val mistScale = (1.12f + 0.14f * vp) * mistDownsampleFactor
                            scaleX = mistScale
                            scaleY = mistScale
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Crossfade(
                        targetState = resolvedMistCoverUrl,
                        animationSpec = tween(durationMillis = if (reducedMotion) 100 else 520),
                        label = "immersiveMistCoverCrossfade",
                        modifier = Modifier
                            .requiredSize(width = mistTargetW, height = mistTargetH)
                            .graphicsLayer {
                                if (mistBlurRenderEffect != null) {
                                    renderEffect = mistBlurRenderEffect
                                }
                            }
                    ) { mistUrl ->
                        val managedLocal = remember(mistUrl) {
                            com.concept.music.data.repository.PlaylistCoverOverrideRepository
                                .resolveVerifiedManagedCoverFile(context, mistUrl)
                        }
                        val mistRequest = remember(mistUrl, managedLocal, mistDecodeSize) {
                            ImageRequest.Builder(context)
                                .data(managedLocal ?: mistUrl)
                                .size(mistDecodeSize, mistDecodeSize)
                                .precision(coil.size.Precision.INEXACT)
                                .memoryCacheKey("${mistUrl}_mist_s$mistDecodeSize")
                                .diskCacheKey(mistUrl)
                                .allowHardware(Build.VERSION.SDK_INT < 34)
                                .crossfade(false)
                                .build()
                        }
                        AsyncImage(
                            model = mistRequest,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            filterQuality = androidx.compose.ui.graphics.FilterQuality.High,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }

            if (resolvedArtworkUrl.isNotBlank() && shouldMountFullBleedArtwork) {
                val featherMaskBrush = remember {
                    Brush.verticalGradient(
                        0.00f to Color.Transparent,
                        0.06f to Color.Black.copy(alpha = 0.16f),
                        0.14f to Color.Black.copy(alpha = 0.68f),
                        0.21f to Color.Black,
                        0.67f to Color.Black,
                        0.77f to Color.Black.copy(alpha = 0.72f),
                        0.86f to Color.Black.copy(alpha = 0.32f),
                        0.94f to Color.Black.copy(alpha = 0.08f),
                        1.00f to Color.Transparent
                    )
                }
                Crossfade(
                    targetState = resolvedArtworkUrl,
                    animationSpec = tween(durationMillis = if (reducedMotion) 80 else 420),
                    label = "immersiveCoverCrossfade",
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(artHeight)
                        .offset(y = artTop)
                        .graphicsLayer {
                            val dx = coverDragXProvider()
                            val computedAlpha = artworkAlphaState.value * (1f - (abs(dx) / 540f)).coerceIn(0.68f, 1f)
                            alpha = computedAlpha
                            translationX = dx * 0.74f
                            val scale = (1f - (abs(dx) / 2800f)).coerceIn(0.95f, 1f)
                            scaleX = scale
                            scaleY = scale
                            compositingStrategy = if (computedAlpha > 0.001f) {
                                CompositingStrategy.Offscreen
                            } else {
                                CompositingStrategy.Auto
                            }
                        }
                        .drawWithContent {
                            drawContent()
                            // 上下双端宽幅平滑 S 曲线柔雾羽化：上缘在顶栏下方轻柔浮现，下缘在歌词上方云雾消融
                            drawRect(
                                brush = featherMaskBrush,
                                blendMode = BlendMode.DstIn
                            )
                        }
                ) { url ->
                    val managedLocal = remember(url) {
                        com.concept.music.data.repository.PlaylistCoverOverrideRepository
                            .resolveVerifiedManagedCoverFile(context, url)
                    }
                    val request = remember(url, managedLocal) {
                        ImageRequest.Builder(context)
                            .data(managedLocal ?: url)
                            .size(720, 720)
                            .precision(coil.size.Precision.INEXACT)
                            .memoryCacheKey("${url}_s720")
                            .diskCacheKey(url)
                            .allowHardware(android.os.Build.VERSION.SDK_INT < 34)
                            .crossfade(false)
                            .build()
                    }
                    AsyncImage(
                        model = request,
                        contentDescription = "沉浸渐变封面",
                        contentScale = ContentScale.Crop,
                        filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                // 下缘轻柔氛围衔接薄纱，保证高对比封面下缘与歌词/手绘图标自然过渡
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(artHeight * 0.34f)
                        .offset(y = artTop + artHeight * 0.72f)
                        .graphicsLayer {
                            alpha = artworkAlphaState.value
                        }
                        .drawWithCache {
                            val bottomColor = bottomColorState.value
                            val bottomFadeBrush = Brush.verticalGradient(
                                0.0f to Color.Transparent,
                                0.58f to bottomColor.copy(alpha = 0.34f),
                                1.0f to Color.Transparent
                            )
                            onDrawBehind {
                                drawRect(brush = bottomFadeBrush)
                            }
                        }
                )
            }

            // 柔雾封面微澜 Layer 2 + 3：OKLab 封面深绒压暗 + 3 团超缓呼吸三色柔光云雾 + 丝绒微粒抗色带（Draw-Phase 零重组、零每帧堆分配）
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val vp = veilProgressState.value
                        if (vp <= 0.002f) return@drawBehind
                        val t = mistElapsedSecState.doubleValue
                        val vTop = velvetTopState.value
                        val vMid = velvetMidState.value
                        val vBot = velvetBottomState.value
                        val vTopA = velvetTopAlphaState.value
                        val vMidA = velvetMidAlphaState.value
                        val vBotA = velvetBottomAlphaState.value
                        val c1 = cloudPrimaryState.value
                        val c2 = cloudSecondaryState.value
                        val c3 = cloudTertiaryState.value
                        drawIntoCanvas { canvas ->
                            mistVeilDrawPool.draw(
                                nc = canvas.nativeCanvas,
                                w = size.width,
                                h = size.height,
                                vp = vp,
                                t = t,
                                isLandscape = isLandscape,
                                vTopColor = vTop,
                                vMidColor = vMid,
                                vBotColor = vBot,
                                vTopAlpha = vTopA,
                                vMidAlpha = vMidA,
                                vBotAlpha = vBotA,
                                cloudPrimary = c1,
                                cloudSecondary = c2,
                                cloudTertiary = c3,
                                grainPaint = grainPaint
                            )
                        }
                    }
            )
        }
    }
}

/**
 * 「沉浸渐变」微风原味顶栏（彻底移除酷狗式双圆点翻页指示，与黑胶/圆角方形样式共享统一空间锚点）：
 * - 左：收起箭头；
 * - 中：大号跑马灯歌名 + 歌手 + 音频输出路由/车载胶囊 + 动态取色音质胶囊 (+ 副歌速刷/睡眠定时胶囊)；
 * - 右：分享歌曲；
 * - 前景与胶囊颜色完全随封面上缘融色深浅自适应，并融合项目特色动态取色表现。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ImmersivePortraitTopBar(
    title: String,
    artist: String,
    qualityLabel: String,
    ink: ImmersiveInkPalette,
    isRenderActive: Boolean = true,
    climaxModeEnabled: Boolean,
    climaxUnlocked: Boolean,
    sleepActive: Boolean,
    sleepRemainingSec: Long,
    onDismiss: () -> Unit,
    onQualityClick: () -> Unit,
    onUnlockFullTrack: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onOpenCarControl: (() -> Unit)? = null,
    onOpenUsbControl: (() -> Unit)? = null,
    onShareClick: () -> Unit
) {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val isEn = com.concept.music.util.LocalIsEnglishUi.current
    val carState by com.concept.music.service.CarSessionManager.state.collectAsStateWithLifecycle()
    val usbState by com.concept.music.service.UsbExclusiveAudioManager.state.collectAsStateWithLifecycle()
    val showCarCapsule = !com.concept.music.BuildConfig.IS_TABLET_FLAVOR &&
        carState.isCarModeActive &&
        onOpenCarControl != null
    val showUsbExclusiveCapsule = !showCarCapsule && usbState.isExclusiveActive
    var outputRouteLabel by remember(isEn) { mutableStateOf(if (isEn) "Speaker" else "立体声扬声器") }
    LaunchedEffect(context, isEn) {
        outputRouteLabel = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            detectAudioOutputRouteLabel(context, isEn)
        }
    }
    DisposableEffect(context, isEn) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val callback = object : android.media.AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                outputRouteLabel = detectAudioOutputRouteLabel(context, isEn)
            }
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                outputRouteLabel = detectAudioOutputRouteLabel(context, isEn)
            }
        }
        am?.registerAudioDeviceCallback(callback, null)
        onDispose {
            am?.unregisterAudioDeviceCallback(callback)
        }
    }

    val topInk by rememberOklabAnimatedColorState(ink.topInk, durationMs = 480, label = "immTopInk")
    val topSecondaryInk by rememberOklabAnimatedColorState(ink.topSecondaryInk, durationMs = 480, label = "immTopSubInk")
    val topPillBg by rememberOklabAnimatedColorState(ink.topPillBg, durationMs = 480, label = "immTopPillBg")
    val topAccent by rememberOklabAnimatedColorState(ink.topAccent, durationMs = 480, label = "immTopAccent")
    val topAccentBg by rememberOklabAnimatedColorState(ink.topAccentBg, durationMs = 480, label = "immTopAccentBg")
    val topGoldAccent by rememberOklabAnimatedColorState(ink.topGoldAccent, durationMs = 480, label = "immTopGold")
    val topGoldBg by rememberOklabAnimatedColorState(ink.topGoldBg, durationMs = 480, label = "immTopGoldBg")

    val isGoldQuality = qualityLabel.startsWith("Hi-Res", ignoreCase = true)
    val isLargeScreen = LocalConceptAdaptiveInfo.current.isLargeScreenDevice

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .offset(y = if (isLargeScreen) (-2).dp else (-6).dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp),
            contentAlignment = Alignment.Center
        ) {
            IconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .size(44.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.KeyboardArrowDown,
                    contentDescription = "返回",
                    tint = topInk.copy(alpha = 0.92f),
                    modifier = Modifier.size(if (isLargeScreen) 34.dp else 28.dp)
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = if (isLargeScreen) 56.dp else 44.dp),
                contentAlignment = Alignment.Center
            ) {
                AnimatedContent(
                    targetState = title,
                    contentAlignment = Alignment.Center,
                    transitionSpec = {
                        (fadeIn(tween(220, easing = FastOutSlowInEasing)) +
                            slideInVertically(tween(240, easing = FastOutSlowInEasing)) { it / 3 })
                            .togetherWith(
                                fadeOut(tween(150, easing = FastOutSlowInEasing)) +
                                    slideOutVertically(tween(180, easing = FastOutSlowInEasing)) { -it / 3 }
                            )
                            .using(SizeTransform(clip = false))
                    },
                    label = "immersiveHeaderTitleTransition",
                    modifier = Modifier.fillMaxWidth()
                ) { displayTitle ->
                    key(configuration.orientation, configuration.screenWidthDp, displayTitle) {
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = displayTitle,
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    color = topInk,
                                    fontSize = if (isLargeScreen) 24.sp else 20.sp,
                                    letterSpacing = 0.2.sp,
                                    textMotion = TextMotion.Animated
                                ),
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.basicMarquee(
                                    iterations = if (isRenderActive) Int.MAX_VALUE else 0,
                                    initialDelayMillis = 1200,
                                    velocity = 28.dp
                                )
                            )
                        }
                    }
                }
            }

            IconButton(
                onClick = onShareClick,
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .size(44.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Share,
                    contentDescription = "分享歌曲",
                    tint = topInk.copy(alpha = 0.90f),
                    modifier = Modifier.size(if (isLargeScreen) 24.dp else 21.dp)
                )
            }
        }

        if (isLargeScreen) {
            Spacer(modifier = Modifier.height(2.dp))
        }

        AnimatedContent(
            targetState = artist.ifBlank { if (isEn) "Unknown Artist" else "未知歌手" },
            transitionSpec = {
                fadeIn(tween(220, easing = FastOutSlowInEasing))
                    .togetherWith(fadeOut(tween(150, easing = FastOutSlowInEasing)))
            },
            label = "immersiveHeaderArtistTransition"
        ) { displayArtist ->
            Text(
                text = displayArtist,
                style = MaterialTheme.typography.bodyMedium.copy(
                    color = topSecondaryInk,
                    fontSize = if (isLargeScreen) 15.5.sp else 13.sp,
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 40.dp)
            )
        }

        Row(
            modifier = Modifier.padding(top = if (isLargeScreen) 5.dp else 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            val capsuleShape = RoundedCornerShape(if (isLargeScreen) 10.dp else 8.dp)
            if (showCarCapsule) {
                Surface(
                    shape = capsuleShape,
                    color = topAccentBg,
                    modifier = Modifier.softCardClickable(
                        shape = capsuleShape,
                        onClick = { onOpenCarControl?.invoke() }
                    )
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(
                            horizontal = if (isLargeScreen) 10.dp else 7.5.dp,
                            vertical = if (isLargeScreen) 3.5.dp else 2.dp
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DirectionsCar,
                            contentDescription = "车载座舱控制",
                            tint = topAccent,
                            modifier = Modifier.size(if (isLargeScreen) 13.5.dp else 11.5.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "车载 · ${carState.cabinAcousticMode.shortBadge}",
                            color = topAccent,
                            fontSize = if (isLargeScreen) 12.sp else 10.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            } else if (showUsbExclusiveCapsule) {
                val usbCapsuleText = com.concept.music.service.UsbExclusiveAudioManager.buildPlayerTopBarCapsuleText(usbState, isEn)
                Box(
                    modifier = Modifier
                        .softCardClickable(
                            shape = capsuleShape,
                            clip = false,
                            onClick = {
                                if (onOpenUsbControl != null) {
                                    onOpenUsbControl()
                                } else {
                                    val devName = usbState.connectedUsbDevice?.productName.orEmpty().ifBlank { "USB DAC" }
                                    Toast.makeText(context, "$devName · ${usbState.statusReason}", Toast.LENGTH_SHORT).show()
                                }
                            }
                        )
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Surface(
                        shape = capsuleShape,
                        color = topAccentBg
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(
                                horizontal = if (isLargeScreen) 10.dp else 7.5.dp,
                                vertical = if (isLargeScreen) 3.5.dp else 2.dp
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Usb,
                                contentDescription = "USB 独占输出",
                                tint = topAccent,
                                modifier = Modifier.size(if (isLargeScreen) 13.5.dp else 11.5.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = usbCapsuleText,
                                color = topAccent,
                                fontSize = if (isLargeScreen) 12.sp else 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum")
                            )
                        }
                    }
                }
            } else {
                Surface(
                    shape = capsuleShape,
                    color = topPillBg
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(
                            horizontal = if (isLargeScreen) 10.dp else 7.dp,
                            vertical = if (isLargeScreen) 3.5.dp else 2.dp
                        )
                    ) {
                        Icon(
                            imageVector = if (isHeadphoneOutputRouteLabel(outputRouteLabel)) {
                                Icons.Rounded.Headphones
                            } else {
                                Icons.Rounded.SpeakerGroup
                            },
                            contentDescription = null,
                            tint = topSecondaryInk,
                            modifier = Modifier.size(if (isLargeScreen) 13.5.dp else 11.dp)
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = outputRouteLabel,
                            color = topSecondaryInk,
                            fontSize = if (isLargeScreen) 12.sp else 10.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Surface(
                shape = capsuleShape,
                color = if (isGoldQuality) topGoldBg else topAccentBg,
                modifier = Modifier.softCardClickable(
                    shape = capsuleShape,
                    onClick = onQualityClick
                )
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(
                        horizontal = if (isLargeScreen) 10.dp else 7.dp,
                        vertical = if (isLargeScreen) 3.5.dp else 2.dp
                    )
                ) {
                    Text(
                        text = formatDisplayQualityLabel(qualityLabel, isEn),
                        color = if (isGoldQuality) topGoldAccent else topAccent,
                        fontSize = if (isLargeScreen) 12.sp else 10.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    Spacer(modifier = Modifier.width(2.dp))
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "切换音质",
                        tint = if (isGoldQuality) topGoldAccent else topAccent,
                        modifier = Modifier.size(if (isLargeScreen) 13.5.dp else 11.dp)
                    )
                }
            }

            if (climaxModeEnabled && !climaxUnlocked) {
                Spacer(modifier = Modifier.width(6.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = topGoldBg,
                    modifier = Modifier.softCardClickable(
                        shape = RoundedCornerShape(8.dp),
                        onClick = onUnlockFullTrack
                    )
                ) {
                    Text(
                        text = "副歌速刷 · 听整首",
                        color = topGoldAccent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            } else if (sleepActive) {
                Spacer(modifier = Modifier.width(6.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = topAccentBg,
                    modifier = Modifier.softCardClickable(
                        shape = RoundedCornerShape(8.dp),
                        onClick = onOpenSleepTimer
                    )
                ) {
                    Text(
                        text = if (sleepRemainingSec > 0L) "定时 ${formatDuration(sleepRemainingSec * 1000L)}" else "播完本首停",
                        color = topAccent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                    )
                }
            }
        }
    }
}

/**
 * 「沉浸渐变」竖屏封面页前景布局（融合全屏融色沉浸美学 + 微风音乐原创圆润双色手绘图标与动态取色精华）：
 * - 上中部：居中无界全宽羽化封面触控舞台（单击进歌词 / 双击红心 / 长按 1000P 原图 / 左右横滑切歌，绝不做左右滑切歌词）；
 *   舞台下缘柔雾带右下角精致排布微风三枚圆润手绘图标（收藏 / 加入歌单 / 歌词海报），零遮挡专辑主体；
 * - 中下部：全宽沉浸式逐字流光歌词预览区（支持 1/2/≥3 行超长平滑滚动、间奏三点、封面动态双色扫光）；
 * - 进度条上方：微风标志性五键圆润双色手绘功能栏（横屏 / 桌面歌词 / 蝰蛇音效 / 动态取色评论角标 / 圆润三点更多）；
 * - 底部：深浅自适应微风自然光学彗星拖尾进度条（`CometTailProgressBar`）+ 五大动态取色播控按钮（渐变流光呼吸播放键）。
 */
@Composable
internal fun ImmersivePortraitCoverContent(
    song: Song,
    isPlaying: Boolean,
    ink: ImmersiveInkPalette,
    lyricData: LyricData,
    currentLyricIndex: Int,
    currentPositionMs: Long,
    lyricPositionProvider: () -> Long,
    rawPositionProvider: () -> Long,
    durationMs: Long,
    showTranslation: Boolean,
    showTranslationButton: Boolean,
    showPhonetic: Boolean,
    showPhoneticButton: Boolean,
    lyricWordByWord: Boolean,
    lyricHighlightTheme: LyricHighlightTheme,
    isFavorite: Boolean,
    playMode: PlayMode,
    commentCount: Int,
    viperEnabled: Boolean,
    desktopLyricEnabled: Boolean,
    climaxStartMs: Long,
    climaxEndMs: Long,
    highlightClimaxRange: Boolean,
    showDoubleTapHeart: Boolean,
    coverDragXAnim: Animatable<Float, *>,
    onTriggerDoubleTapHeart: () -> Unit,
    onClearDoubleTapHeart: () -> Unit,
    onOpenLyricView: () -> Unit,
    onOpenLyricPoster: () -> Unit,
    onToggleFavorite: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onOpenAudioEffect: () -> Unit,
    onToggleDesktopLyric: () -> Unit,
    onEnterLandscape: () -> Unit,
    onOpenMoreSheet: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onCyclePlayMode: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenComments: () -> Unit,
    onLongPressCover: () -> Unit,
    isRenderActive: Boolean
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val isLargeScreen = LocalConceptAdaptiveInfo.current.isLargeScreenDevice
    val reducedMotion = LocalReducedMotionEnabled.current

    val bottomPrimaryInk by rememberOklabAnimatedColorState(ink.bottomPrimaryInk, durationMs = 480, label = "immBotPrimary")
    val bottomSecondaryInk by rememberOklabAnimatedColorState(ink.bottomSecondaryInk, durationMs = 480, label = "immBotSec")
    val bottomDimLyricInk by rememberOklabAnimatedColorState(ink.bottomDimLyricInk, durationMs = 480, label = "immBotDimLyric")
    val bottomSubLyricInk by rememberOklabAnimatedColorState(ink.bottomSubLyricInk, durationMs = 480, label = "immBotSubLyric")
    val bottomAccentPrimary by rememberOklabAnimatedColorState(ink.bottomAccentPrimary, durationMs = 480, label = "immBotAccent1")
    val bottomAccentSecondary by rememberOklabAnimatedColorState(ink.bottomAccentSecondary, durationMs = 480, label = "immBotAccent2")
    val progressAccentPrimary by rememberOklabAnimatedColorState(ink.progressPrimary, durationMs = 480, label = "immProgressAccent1")
    val progressAccentSecondary by rememberOklabAnimatedColorState(ink.progressSecondary, durationMs = 480, label = "immProgressAccent2")
    val bottomBadgeBg by rememberOklabAnimatedColorState(ink.bottomAccentBadgeBg, durationMs = 480, label = "immBotBadgeBg")
    val bottomBadgeText by rememberOklabAnimatedColorState(ink.bottomAccentBadgeText, durationMs = 480, label = "immBotBadgeText")
    val playBtnPrimary by rememberOklabAnimatedColorState(ink.playButtonPrimary, durationMs = 480, label = "immPlayBtn1")
    val playBtnSecondary by rememberOklabAnimatedColorState(ink.playButtonSecondary, durationMs = 480, label = "immPlayBtn2")
    val playBtnIconTint by rememberOklabAnimatedColorState(ink.playButtonIconTint, durationMs = 480, label = "immPlayBtnTint")
    val trackBgColor by rememberOklabAnimatedColorState(ink.trackBg, durationMs = 480, label = "immTrackBg")
    val targetScrubPillBg = if (ink.useDarkBottomInk) ink.bottomPrimaryInk.copy(alpha = 0.92f) else Color(0xE6141E30)
    val scrubPillBgColor by rememberOklabAnimatedColorState(targetScrubPillBg, durationMs = 480, label = "immScrubPillBg")
    val auraAlphaScale by animateFloatAsState(
        targetValue = if (ink.useDarkBottomInk) 0.72f else 1.0f,
        animationSpec = tween(durationMillis = if (reducedMotion) 100 else 480, easing = FastOutSlowInEasing),
        label = "immPlayAuraAlphaScale"
    )

    val favBurstAnim = remember { Animatable(1f) }
    var prevFavState by remember { mutableStateOf(isFavorite) }
    LaunchedEffect(isFavorite) {
        if (isFavorite != prevFavState) {
            prevFavState = isFavorite
            if (isFavorite) {
                favBurstAnim.snapTo(0.75f)
                favBurstAnim.animateTo(1.18f, ConceptMotion.expressiveSpring())
                favBurstAnim.animateTo(1.0f, ConceptMotion.gentleBounceSpring())
            } else {
                favBurstAnim.animateTo(0.90f, tween(90))
                favBurstAnim.animateTo(1.0f, ConceptMotion.gentleBounceSpring())
            }
        }
    }

    LaunchedEffect(song.id) {
        if (abs(coverDragXAnim.value) > 0.1f) {
            coverDragXAnim.animateTo(
                targetValue = 0f,
                animationSpec = ConceptMotion.gentleBounceSpring(
                    visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                )
            )
        }
    }

    LaunchedEffect(showDoubleTapHeart) {
        if (showDoubleTapHeart) {
            delay(750L)
            onClearDoubleTapHeart()
        }
    }

    val swipeThresholdPx = remember(density) { with(density) { 64.dp.toPx() } }
    val swipeMaxPx = remember(density) { with(density) { 112.dp.toPx() } }
    var scrubPreviewPositionMs by remember { mutableStateOf<Long?>(null) }

    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // 1. 居中无界封面手势舞台（仅做单击进歌词 / 双击红心 / 长按原图 / 左右横滑切歌）
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .pointerInput(song.id, isFavorite) {
                    detectTapGestures(
                        onTap = { onOpenLyricView() },
                        onDoubleTap = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onTriggerDoubleTapHeart()
                        },
                        onLongPress = { onLongPressCover() }
                    )
                }
                .pointerInput(song.id, swipeThresholdPx, swipeMaxPx) {
                    var rawDragDx = 0f
                    var crossed = false
                    detectHorizontalDragGestures(
                        onDragStart = {
                            rawDragDx = 0f
                            crossed = false
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            rawDragDx += dragAmount * 0.72f
                            val dampened = (swipeMaxPx * kotlin.math.tanh((rawDragDx / swipeMaxPx).toDouble())).toFloat()
                            val nowCrossed = abs(dampened) >= swipeThresholdPx
                            if (nowCrossed && !crossed) {
                                crossed = true
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            } else if (!nowCrossed) {
                                crossed = false
                            }
                            scope.launch { coverDragXAnim.snapTo(dampened) }
                        },
                        onDragCancel = {
                            rawDragDx = 0f
                            crossed = false
                            scope.launch {
                                coverDragXAnim.animateTo(
                                    0f,
                                    ConceptMotion.gentleBounceSpring(
                                        visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                                    )
                                )
                            }
                        },
                        onDragEnd = {
                            val finalDx = coverDragXAnim.value
                            rawDragDx = 0f
                            crossed = false
                            if (finalDx < -swipeThresholdPx) onNext()
                            else if (finalDx > swipeThresholdPx) onPrevious()
                            scope.launch {
                                coverDragXAnim.animateTo(
                                    0f,
                                    ConceptMotion.gentleBounceSpring(
                                        visibilityThreshold = ConceptMotion.PIXEL_VISIBILITY_THRESHOLD
                                    )
                                )
                            }
                        }
                    )
                },
            contentAlignment = Alignment.Center
        ) {
            androidx.compose.animation.AnimatedVisibility(
                visible = showDoubleTapHeart,
                enter = scaleIn(initialScale = 0.5f, animationSpec = spring(dampingRatio = 0.5f)) + fadeIn(tween(100)),
                exit = scaleOut(targetScale = 1.3f, animationSpec = tween(280)) + fadeOut(tween(280))
            ) {
                Icon(
                    imageVector = Icons.Rounded.Favorite,
                    contentDescription = null,
                    tint = Color(0xFFFF4D6D).copy(alpha = 0.92f),
                    modifier = Modifier.size(if (isLargeScreen) 108.dp else 88.dp)
                )
            }

            // 微风特色三枚圆润手绘快捷图标（收藏 / 加入歌单 / 歌词海报）：
            // 横向紧凑锚定在封面下缘羽化柔雾带右下角，仅占单行 44dp 高度，绝不侵入全宽专辑封面主体
            val sideBtnBoxSize = if (isLargeScreen) 48.dp else 44.dp
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(bottom = if (isLargeScreen) 6.dp else 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (isLargeScreen) 6.dp else 2.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(sideBtnBoxSize)
                        .clip(CircleShape)
                        .graphicsLayer {
                            val favScale = favBurstAnim.value
                            scaleX = favScale
                            scaleY = favScale
                        }
                        .softClickable(
                            pressScale = 0.82f,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onToggleFavorite()
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    PlumpHeartCanvasIcon(
                        isFavorite = isFavorite,
                        color = if (isFavorite) Color(0xFFFF4D6D) else bottomPrimaryInk.copy(alpha = 0.88f),
                        modifier = Modifier.size(if (isLargeScreen) 27.dp else 22.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .size(sideBtnBoxSize)
                        .clip(CircleShape)
                        .softClickable(
                            pressScale = 0.84f,
                            onClick = onAddToPlaylist
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    PlumpPlaylistAddCanvasIcon(
                        color = bottomPrimaryInk.copy(alpha = 0.88f),
                        accentColor = bottomAccentPrimary,
                        iconSize = if (isLargeScreen) 28.dp else 24.dp
                    )
                }

                Box(
                    modifier = Modifier
                        .size(sideBtnBoxSize)
                        .clip(CircleShape)
                        .softClickable(
                            pressScale = 0.84f,
                            onClick = onOpenLyricPoster
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    PlumpPosterSparkleCanvasIcon(
                        color = bottomPrimaryInk.copy(alpha = 0.86f),
                        accentColor = bottomAccentPrimary,
                        iconSize = if (isLargeScreen) 26.dp else 22.dp
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(2.dp))

        // 2. 全宽沉浸式歌词预览区（完整继承原版三行视口、超长句平滑滚动、间奏波点与封面动态双色扫光）
        val previewScrubPos = scrubPreviewPositionMs
        val effectivePreviewIndex = remember(previewScrubPos, currentLyricIndex, lyricData) {
            if (previewScrubPos != null && lyricData.lines.isNotEmpty()) {
                lyricData.getLineIndexAt(previewScrubPos).coerceAtLeast(0)
            } else {
                currentLyricIndex
            }
        }
        val effectivePreviewPosMs = previewScrubPos ?: currentPositionMs
        val effectivePreviewPosProvider: () -> Long = remember(previewScrubPos, lyricPositionProvider) {
            if (previewScrubPos != null) {
                { previewScrubPos }
            } else {
                lyricPositionProvider
            }
        }
        ImmersiveLyricPreviewSection(
            lyricData = lyricData,
            currentLyricIndex = effectivePreviewIndex,
            currentPositionMs = effectivePreviewPosMs,
            durationMs = durationMs,
            isPlaying = isPlaying && previewScrubPos == null,
            isRenderActive = isRenderActive,
            positionProvider = effectivePreviewPosProvider,
            showTranslation = showTranslation && showTranslationButton,
            showPhonetic = showPhonetic && showPhoneticButton,
            lyricWordByWord = lyricWordByWord,
            lyricHighlightTheme = lyricHighlightTheme,
            ink = ink,
            animatedPrimaryInk = bottomPrimaryInk,
            animatedDimLyricInk = bottomDimLyricInk,
            animatedSubLyricInk = bottomSubLyricInk,
            animatedAccentPrimary = bottomAccentPrimary,
            animatedAccentSecondary = bottomAccentSecondary,
            onLyricClick = onOpenLyricView
        )

        Spacer(modifier = Modifier.height(10.dp))

        // 3. 微风标志性五键圆润双色功能栏：「横屏播放、桌面歌词、蝰蛇音效、带动态取色角标评论、圆润三点更多」
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            PlayerActionIconButton(onClick = onEnterLandscape) {
                PlumpLandscapeModeCanvasIcon(
                    color = bottomPrimaryInk.copy(alpha = 0.88f),
                    accentColor = bottomAccentPrimary
                )
            }

            PlayerActionIconButton(onClick = onToggleDesktopLyric) {
                Box(contentAlignment = Alignment.Center) {
                    PlumpDesktopLyricCanvasIcon(
                        enabled = desktopLyricEnabled,
                        color = if (desktopLyricEnabled) bottomAccentPrimary else bottomPrimaryInk.copy(alpha = 0.88f),
                        accentColor = bottomAccentSecondary
                    )
                    if (desktopLyricEnabled) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 4.dp, y = (-2).dp)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(bottomAccentSecondary)
                        )
                    }
                }
            }

            PlayerActionIconButton(onClick = onOpenAudioEffect) {
                Box(contentAlignment = Alignment.Center) {
                    PlumpAudioWaveCanvasIcon(
                        color = if (viperEnabled) bottomAccentPrimary else bottomPrimaryInk.copy(alpha = 0.88f),
                        accentColor = if (viperEnabled) bottomAccentSecondary else bottomAccentPrimary
                    )
                    if (viperEnabled) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 4.dp, y = (-2).dp)
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(bottomAccentSecondary)
                        )
                    }
                }
            }

            RedesignedCommentCountButton(
                commentCount = commentCount,
                accentColor = bottomAccentPrimary,
                inkColor = bottomPrimaryInk.copy(alpha = 0.88f),
                badgeBgColor = bottomBadgeBg,
                badgeTextColor = bottomBadgeText,
                onClick = onOpenComments
            )

            PlayerActionIconButton(onClick = onOpenMoreSheet) {
                PlumpMoreDotsCanvasIcon(
                    color = bottomPrimaryInk.copy(alpha = 0.88f)
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // 4. 微风自然光学彗星拖尾进度条（深浅双底自适应）+ 等宽时间轴
        ImmersiveCometProgressSection(
            currentPositionMs = currentPositionMs,
            durationMs = durationMs,
            positionProvider = rawPositionProvider,
            isPlaying = isPlaying,
            isRenderActive = isRenderActive,
            climaxStartMs = climaxStartMs,
            climaxEndMs = climaxEndMs,
            highlightClimaxRange = highlightClimaxRange,
            useLightSurface = ink.useDarkBottomInk,
            trackBaseColor = trackBgColor,
            accentPrimary = progressAccentPrimary,
            accentSecondary = progressAccentSecondary,
            timeIdleColor = bottomSecondaryInk.copy(alpha = 0.78f),
            scrubPillBgColor = scrubPillBgColor,
            onSeekTo = onSeekTo,
            onScrubPreviewMsChange = { scrubPreviewPositionMs = it }
        )

        Spacer(modifier = Modifier.height(if (isLargeScreen) 14.dp else 10.dp))

        // 5. 底部五大微风圆润饱满播控按钮（居中恢复动态封面流光渐变 + 呼吸光环播放/暂停键）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            AnimatedPlayModeButton(
                playMode = playMode,
                accentColor = bottomAccentPrimary,
                inkColor = bottomPrimaryInk.copy(alpha = 0.90f),
                onClick = {
                    onCyclePlayMode()
                    val nextDesc = when (playMode) {
                        PlayMode.REPEAT_ALL -> "已切换为单曲循环"
                        PlayMode.REPEAT_ONE -> "已切换为随机播放"
                        PlayMode.SHUFFLE -> "已切换为列表循环"
                    }
                    Toast.makeText(context, nextDesc, Toast.LENGTH_SHORT).show()
                }
            )

            RedrawnSkipButton(
                isNext = false,
                inkColor = bottomPrimaryInk.copy(alpha = 0.94f),
                onClick = onPrevious
            )

            AnimatedPlayPauseCenterButton(
                isPlaying = isPlaying,
                accentPrimary = playBtnPrimary,
                accentSecondary = playBtnSecondary,
                isRenderActive = isRenderActive,
                softCircleFill = null,
                iconTint = playBtnIconTint,
                auraAlphaScale = auraAlphaScale,
                onClick = onTogglePlay
            )

            RedrawnSkipButton(
                isNext = true,
                inkColor = bottomPrimaryInk.copy(alpha = 0.94f),
                onClick = onNext
            )

            RedrawnQueueButton(
                accentColor = bottomAccentPrimary,
                inkColor = bottomPrimaryInk.copy(alpha = 0.90f),
                onClick = onOpenQueue
            )
        }

        Spacer(modifier = Modifier.height(2.dp))
    }
}

@Composable
private fun ImmersiveLyricPreviewSection(
    lyricData: LyricData,
    currentLyricIndex: Int,
    currentPositionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    isRenderActive: Boolean,
    positionProvider: () -> Long,
    showTranslation: Boolean,
    showPhonetic: Boolean,
    lyricWordByWord: Boolean,
    lyricHighlightTheme: LyricHighlightTheme,
    ink: ImmersiveInkPalette,
    animatedPrimaryInk: Color,
    animatedDimLyricInk: Color,
    animatedSubLyricInk: Color,
    animatedAccentPrimary: Color,
    animatedAccentSecondary: Color,
    onLyricClick: () -> Unit
) {
    val timeline = remember(lyricData, durationMs) {
        lyricData.buildTimeline(songDurationMs = durationMs)
    }
    val activeTimelineIndex = rememberActiveTimelineIndex(
        timeline = timeline,
        currentLyricIndex = currentLyricIndex,
        currentPositionMs = currentPositionMs,
        isPlaying = isPlaying,
        isRenderActive = isRenderActive,
        positionProvider = positionProvider
    )
    val activeTimelineItem = timeline.items.getOrNull(activeTimelineIndex)
    val activeInterlude = activeTimelineItem as? LyricTimelineItem.Interlude
    val activeVocalItem = activeTimelineItem as? LyricTimelineItem.Vocal
    val currentLineObj = activeVocalItem?.line ?: lyricData.lines.getOrNull(currentLyricIndex)

    val isScreenVisible = rememberIsScreenActiveAndVisible()
    val effectiveRenderActive = isRenderActive && isScreenVisible
    val density = LocalDensity.current
    val isLargeScreen = LocalConceptAdaptiveInfo.current.isLargeScreenDevice

    // 充分展现封面动态取色与微风六大歌词配色：所有配色在浅底/深底均按色相锁定自动满足 WCAG AA 对比度，并统一 480ms OKLab 平滑过渡
    val fixedThemeTargetPrimary = remember(ink.useDarkBottomInk, ink.bottomColorRef, ink.bottomPrimaryInk, lyricHighlightTheme) {
        when (lyricHighlightTheme) {
            LyricHighlightTheme.DYNAMIC_COVER -> null
            LyricHighlightTheme.PURE_WHITE -> if (ink.useDarkBottomInk) ink.bottomPrimaryInk else Color.White
            else -> ensureWcagAccentContrast(
                seed = Color(lyricHighlightTheme.primaryHex),
                background = ink.bottomColorRef,
                preferDark = ink.useDarkBottomInk,
                minRatio = 4.5f
            )
        }
    }
    val fixedThemeTargetSecondary = remember(
        ink.useDarkBottomInk,
        ink.bottomColorRef,
        ink.bottomPrimaryInk,
        ink.bottomAccentPrimary,
        lyricHighlightTheme
    ) {
        when (lyricHighlightTheme) {
            LyricHighlightTheme.DYNAMIC_COVER -> null
            LyricHighlightTheme.PURE_WHITE -> if (ink.useDarkBottomInk) {
                lerp(ink.bottomPrimaryInk, ink.bottomAccentPrimary, 0.35f)
            } else {
                Color(lyricHighlightTheme.secondaryHex)
            }
            else -> ensureWcagAccentContrast(
                seed = Color(lyricHighlightTheme.secondaryHex),
                background = ink.bottomColorRef,
                preferDark = ink.useDarkBottomInk,
                minRatio = 4.2f
            )
        }
    }
    val animatedFixedPrimary by rememberOklabAnimatedColorState(
        targetColor = fixedThemeTargetPrimary ?: ink.bottomAccentPrimary,
        durationMs = 480,
        label = "immLyricFixedPrimary"
    )
    val animatedFixedSecondary by rememberOklabAnimatedColorState(
        targetColor = fixedThemeTargetSecondary ?: ink.bottomAccentSecondary,
        durationMs = 480,
        label = "immLyricFixedSecondary"
    )
    val activePrimaryColor = if (lyricHighlightTheme == LyricHighlightTheme.DYNAMIC_COVER) {
        animatedAccentPrimary
    } else {
        animatedFixedPrimary
    }
    val activeSecondaryColor = if (lyricHighlightTheme == LyricHighlightTheme.DYNAMIC_COVER) {
        animatedAccentSecondary
    } else {
        animatedFixedSecondary
    }

    val transitionKey = activeTimelineItem?.stableKey ?: "imm_fallback_$currentLyricIndex"
    val lineEnterAnim = remember { Animatable(1f) }
    LaunchedEffect(transitionKey) {
        lineEnterAnim.snapTo(0f)
        lineEnterAnim.animateTo(
            targetValue = 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMediumLow
            )
        )
    }

    // 固定三行视口高度（与黑胶/方形样式完全一致），支持超长句平滑混动滚动且绝不顶高上方封面；
    // 解除外层紧贴矩形裁切并启用 ModulateAlpha，确保首行逐字光晕与独立歌词页完全一致的自然柔和扩散
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (isLargeScreen) 114.dp else 92.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onLyricClick
            )
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .graphicsLayer {
                val p = lineEnterAnim.value
                translationY = (1f - p) * 12f
                alpha = (0.32f + 0.68f * p).coerceIn(0f, 1f)
                clip = false
                compositingStrategy = CompositingStrategy.ModulateAlpha
            },
        horizontalAlignment = Alignment.Start,
        verticalArrangement = if (activeInterlude != null) Arrangement.Center else Arrangement.Top
    ) {
        if (activeInterlude != null) {
            val dotDiameterDp = if (isLargeScreen) 12.dp else 10.dp
            val dotSpacingDp = if (isLargeScreen) 12.dp else 10.dp
            val haloTrimDp = dotDiameterDp * 1.1f
            val upcomingVocalText = activeInterlude.nextVocalLineIndex
                ?.let { lyricData.lines.getOrNull(it)?.text }
                ?.trim()
                .orEmpty()

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .offset(x = -haloTrimDp),
                contentAlignment = Alignment.CenterStart
            ) {
                SeamlessInterludeDots(
                    progressProvider = {
                        val dur = activeInterlude.durationMs
                        if (dur <= 0L) 1f
                        else ((positionProvider() - activeInterlude.startTimeMs).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                    },
                    isActiveLine = true,
                    isPlaying = isPlaying,
                    isRenderActive = effectiveRenderActive,
                    dotDiameterDp = dotDiameterDp,
                    dotSpacingDp = dotSpacingDp,
                    activePrimaryColor = activePrimaryColor,
                    activeSecondaryColor = activeSecondaryColor,
                    inactiveColor = animatedDimLyricInk
                )
            }

            if (upcomingVocalText.isNotBlank()) {
                Spacer(modifier = Modifier.height(if (isLargeScreen) 6.dp else 4.dp))
                Text(
                    text = upcomingVocalText,
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = animatedSubLyricInk,
                        fontSize = if (isLargeScreen) 18.sp else 15.sp,
                        lineHeight = if (isLargeScreen) 24.sp else 21.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        } else {
            val activeVocalIdx = activeVocalItem?.lyricLineIndex ?: currentLyricIndex
            val mainText = currentLineObj?.text?.takeIf { it.isNotBlank() } ?: "轻触展开全屏歌词"
            val phoneticText = if (showPhonetic) currentLineObj?.phonetic?.takeIf { it.isNotBlank() } else null
            val subText = if (showTranslation && !currentLineObj?.translation.isNullOrBlank()) {
                currentLineObj?.translation.orEmpty()
            } else {
                lyricData.lines.getOrNull(activeVocalIdx + 1)?.text.orEmpty()
            }

            val mainFontSp = if (isLargeScreen) 23.5.sp else 19.5.sp
            val mainLineHeightSp = if (isLargeScreen) 32.sp else 26.5.sp
            val singleLinePx = with(density) { mainLineHeightSp.toPx() }.coerceAtLeast(1f)
            val threeLineViewportPx = singleLinePx * 3.05f
            val wordTopYMap = remember(activeVocalIdx, mainText) { mutableStateMapOf<Int, Float>() }
            val previewMeasurer = rememberTextMeasurer(cacheSize = 32)
            val previewBodyLarge = MaterialTheme.typography.bodyLarge
            val previewMainStyle = remember(previewBodyLarge, mainFontSp, mainLineHeightSp) {
                previewBodyLarge.copy(
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = mainFontSp,
                    lineHeight = mainLineHeightSp
                )
            }

            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val availWidthPx = if (constraints.hasBoundedWidth) constraints.maxWidth.coerceAtLeast(1) else 1080
                val estimatedMainHeightPx = remember(mainText, previewMainStyle, availWidthPx) {
                    previewMeasurer.measure(
                        text = mainText,
                        style = previewMainStyle,
                        constraints = Constraints(maxWidth = availWidthPx)
                    ).size.height
                }
                var measuredMainHeightPx by remember(activeVocalIdx, mainText, estimatedMainHeightPx) {
                    mutableIntStateOf(estimatedMainHeightPx)
                }
                val actualLineCount = remember(measuredMainHeightPx, singleLinePx) {
                    if (measuredMainHeightPx <= 0) 1
                    else (measuredMainHeightPx.toFloat() / singleLinePx).roundToInt().coerceAtLeast(1)
                }
                val isSuperLongLyric = actualLineCount >= 3

                val maxScrollPx = (measuredMainHeightPx.toFloat() - threeLineViewportPx).coerceAtLeast(0f)
                var activeWordIdxForScroll by remember(activeVocalIdx, mainText) { mutableIntStateOf(0) }
                val targetScrollPx = if (!isSuperLongLyric || maxScrollPx <= 1f || currentLineObj == null) {
                    0f
                } else if (currentLineObj.hasWordTiming && currentLineObj.words.isNotEmpty() && lyricWordByWord) {
                    val activeWordY = wordTopYMap[activeWordIdxForScroll] ?: 0f
                    if (activeWordY <= singleLinePx * 0.85f) 0f
                    else (activeWordY - singleLinePx).coerceIn(0f, maxScrollPx)
                } else {
                    val nextStartMs = lyricData.lines.getOrNull(activeVocalIdx + 1)?.startTimeMs
                        ?: (currentLineObj.startTimeMs + 5000L)
                    val lineDurationMs = (currentLineObj.durationMs.takeIf { it > 0L }
                        ?: (nextStartMs - currentLineObj.startTimeMs)).coerceAtLeast(2500L)
                    val lineProgress = ((currentPositionMs - currentLineObj.startTimeMs).toFloat() / lineDurationMs.toFloat())
                        .coerceIn(0f, 1f)
                    val scrollFraction = ((lineProgress - 0.20f) / 0.68f).coerceIn(0f, 1f)
                    (scrollFraction * maxScrollPx).coerceIn(0f, maxScrollPx)
                }

                val animatedScrollYState = animateFloatAsState(
                    targetValue = if (isSuperLongLyric) targetScrollPx else 0f,
                    animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
                    label = "immSuperLongLyricScrollY"
                )

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.Start
                ) {
                    if (!phoneticText.isNullOrBlank() && actualLineCount == 1) {
                        Text(
                            text = phoneticText,
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = activePrimaryColor.copy(alpha = 0.90f),
                                fontSize = if (isLargeScreen) 15.sp else 12.5.sp,
                                lineHeight = if (isLargeScreen) 19.sp else 16.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                    }

                    // 常规 1~2 行歌词零裁切自由散发自然光晕；仅超长 ≥3 行滚动时按滚动边界动态保留 18dp 辉光缓冲
                    val immLyricViewportClipMod = if (isSuperLongLyric) {
                        Modifier.drawWithContent {
                            val scrollY = animatedScrollYState.value
                            val horizBleed = 18.dp.toPx()
                            val topBleed = if (scrollY <= 1f) 18.dp.toPx() else 0f
                            val bottomBleed = if (scrollY >= maxScrollPx - 1f) 18.dp.toPx() else 0f
                            clipRect(
                                left = -horizBleed,
                                top = -topBleed,
                                right = size.width + horizBleed,
                                bottom = size.height + bottomBleed
                            ) {
                                this@drawWithContent.drawContent()
                            }
                        }
                    } else {
                        Modifier
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .then(immLyricViewportClipMod)
                            .layout { measurable, constraints ->
                                val unboundedConstraints = constraints.copy(
                                    minHeight = 0,
                                    maxHeight = Constraints.Infinity
                                )
                                val placeable = measurable.measure(unboundedConstraints)
                                val maxViewportHeightPx = threeLineViewportPx.roundToInt()
                                val viewportHeight = placeable.height.coerceAtMost(maxViewportHeightPx)
                                layout(placeable.width, viewportHeight) {
                                    val yOffset = if (placeable.height > maxViewportHeightPx) {
                                        -animatedScrollYState.value.roundToInt()
                                    } else {
                                        0
                                    }
                                    placeable.placeRelative(0, yOffset)
                                }
                            }
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .onSizeChanged { measuredSize ->
                                    if (measuredSize.height > 0 && measuredMainHeightPx != measuredSize.height) {
                                        measuredMainHeightPx = measuredSize.height
                                    }
                                }
                        ) {
                            if (currentLineObj != null && currentLineObj.hasWordTiming && currentLineObj.words.isNotEmpty() && lyricWordByWord) {
                                val onWordTopY: ((Int, Float) -> Unit)? = remember(isSuperLongLyric, wordTopYMap) {
                                    if (isSuperLongLyric) {
                                        { idx, topY -> wordTopYMap[idx] = topY }
                                    } else null
                                }
                                com.concept.music.ui.lyric.UnifiedKaraokeLineCanvas(
                                    words = currentLineObj.words,
                                    initialPositionMs = currentPositionMs,
                                    isPlaying = isPlaying,
                                    isRenderActive = effectiveRenderActive,
                                    lyricPositionProvider = positionProvider,
                                    fontSizeSp = mainFontSp.value,
                                    lineHeightSp = mainLineHeightSp.value,
                                    horizontalArrangement = Arrangement.Start,
                                    activePrimaryColor = activePrimaryColor,
                                    activeSecondaryColor = activeSecondaryColor,
                                    dimColor = animatedDimLyricInk,
                                    spec = com.concept.music.ui.lyric.LyricMotionSpec.DEDICATED_PAGE,
                                    isSuperLongLyric = isSuperLongLyric,
                                    onWordTopY = onWordTopY,
                                    onActiveWordIndexChanged = if (isSuperLongLyric) {
                                        { idx ->
                                            if (activeWordIdxForScroll != idx) {
                                                activeWordIdxForScroll = idx
                                            }
                                        }
                                    } else null
                                )
                            } else {
                                Text(
                                    text = mainText,
                                    style = previewMainStyle.copy(
                                        color = if (currentLineObj != null) activePrimaryColor else animatedPrimaryInk
                                    ),
                                    maxLines = Int.MAX_VALUE,
                                    overflow = TextOverflow.Clip,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }

                    if (!isSuperLongLyric && subText.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = subText,
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = animatedSubLyricInk,
                                fontSize = if (isLargeScreen) 18.sp else 15.sp,
                                lineHeight = if (isLargeScreen) 24.sp else 21.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ImmersiveCometProgressSection(
    currentPositionMs: Long,
    durationMs: Long,
    positionProvider: () -> Long,
    isPlaying: Boolean,
    isRenderActive: Boolean,
    climaxStartMs: Long,
    climaxEndMs: Long,
    highlightClimaxRange: Boolean,
    useLightSurface: Boolean,
    trackBaseColor: Color,
    accentPrimary: Color,
    accentSecondary: Color,
    timeIdleColor: Color,
    scrubPillBgColor: Color,
    onSeekTo: (Long) -> Unit,
    onScrubPreviewMsChange: (Long?) -> Unit
) {
    val isLargeScreen = LocalConceptAdaptiveInfo.current.isLargeScreenDevice
    val isScreenVisible = rememberIsScreenActiveAndVisible()
    var isInteracting by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var settledTargetMs by remember { mutableLongStateOf(-1L) }
    var settledTimestampMs by remember { mutableLongStateOf(0L) }
    val latestDurationMs by rememberUpdatedState(durationMs)
    val latestOnSeekTo by rememberUpdatedState(onSeekTo)
    val latestOnScrubPreview by rememberUpdatedState(onScrubPreviewMsChange)

    fun sampleWithHold(): Long {
        val raw = positionProvider()
        val now = SystemClock.elapsedRealtime()
        return if (settledTargetMs >= 0L && now - settledTimestampMs in 0L..550L) {
            if (abs(raw - settledTargetMs) <= 800L) {
                settledTargetMs = -1L
                raw
            } else settledTargetMs
        } else {
            settledTargetMs = -1L
            raw
        }
    }

    val sampledPositionMsState = remember { mutableLongStateOf(sampleWithHold()) }
    LaunchedEffect(currentPositionMs) {
        if (!isInteracting) sampledPositionMsState.longValue = sampleWithHold()
    }
    LaunchedEffect(isPlaying, isScreenVisible, isRenderActive, isInteracting, positionProvider) {
        if (isPlaying && isScreenVisible && isRenderActive && !isInteracting) {
            while (isActive) {
                withFrameMillis {
                    sampledPositionMsState.longValue = sampleWithHold()
                }
            }
        } else if (!isInteracting) {
            sampledPositionMsState.longValue = sampleWithHold()
        }
    }

    val currentSecond by remember(isInteracting, dragFraction, durationMs) {
        derivedStateOf {
            val ms = if (isInteracting) (dragFraction * durationMs).toLong() else sampledPositionMsState.longValue
            ms / 1000L
        }
    }
    val currentTimeText = remember(currentSecond) { formatDuration(currentSecond * 1000L) }
    val totalTimeText = remember(durationMs / 1000L) { formatDuration(durationMs) }
    val fractionProvider: () -> Float = remember(isInteracting, dragFraction, durationMs) {
        {
            if (isInteracting) {
                dragFraction.coerceIn(0f, 1f)
            } else if (durationMs > 0L) {
                (sampledPositionMsState.longValue.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp)
    ) {
        CometTailProgressBar(
            fraction = if (isInteracting) dragFraction else 0f,
            fractionProvider = fractionProvider,
            isPlaying = isPlaying,
            isInteracting = isInteracting,
            currentTimeText = currentTimeText,
            totalTimeText = totalTimeText,
            climaxStartFrac = if (durationMs > 0L && climaxEndMs > climaxStartMs) {
                (climaxStartMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            } else 0f,
            climaxEndFrac = if (durationMs > 0L && climaxEndMs > climaxStartMs) {
                (climaxEndMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
            } else 0f,
            highlightClimaxRange = highlightClimaxRange,
            accentPrimary = accentPrimary,
            accentSecondary = accentSecondary,
            animateEffect = isRenderActive,
            useLightSurface = useLightSurface,
            trackBaseColor = trackBaseColor,
            scrubPillBgColor = scrubPillBgColor,
            scrubPillTextColor = Color.White,
            onDragStart = { startFrac ->
                val clamped = startFrac.coerceIn(0f, 1f)
                isInteracting = true
                dragFraction = clamped
                latestOnScrubPreview((clamped * latestDurationMs).toLong())
            },
            onDrag = { newFrac ->
                val clamped = newFrac.coerceIn(0f, 1f)
                dragFraction = clamped
                latestOnScrubPreview((clamped * latestDurationMs).toLong())
            },
            onDragEnd = {
                val targetMs = (dragFraction * latestDurationMs).toLong().coerceIn(0L, latestDurationMs.coerceAtLeast(0L))
                settledTargetMs = targetMs
                settledTimestampMs = SystemClock.elapsedRealtime()
                sampledPositionMsState.longValue = targetMs
                latestOnSeekTo(targetMs)
                isInteracting = false
                latestOnScrubPreview(null)
            },
            onDragCancel = {
                isInteracting = false
                latestOnScrubPreview(null)
            }
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = currentTimeText,
                style = MaterialTheme.typography.bodySmall.copy(
                    color = if (isInteracting) accentPrimary else timeIdleColor,
                    fontSize = if (isLargeScreen) 13.5.sp else 11.5.sp,
                    fontWeight = if (isInteracting) FontWeight.Bold else FontWeight.Medium,
                    fontFeatureSettings = "tnum"
                )
            )
            Text(
                text = totalTimeText,
                style = MaterialTheme.typography.bodySmall.copy(
                    color = timeIdleColor,
                    fontSize = if (isLargeScreen) 13.5.sp else 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    fontFeatureSettings = "tnum"
                )
            )
        }
    }
}
