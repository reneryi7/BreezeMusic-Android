package com.concept.music.ui.components

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.concept.music.ui.theme.ConceptBackdropState
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.FrostedGlassVariant
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.colorOsFrostedGlass
import com.concept.music.ui.theme.softCardClickable
import kotlinx.coroutines.CancellationException
import kotlin.math.abs

/**
 * 120fps 丝滑长列表快速定位与返回顶部滚动引擎：
 * 当目标位置距离当前可视区域超过 12 个条目时，先瞬移锚定至目标前/后 10 个条目处，
 * 再执行顺滑惯性滚动动画，彻底消除长歌单跨百首歌曲逐项 Compose 测量引发的掉帧卡顿。
 */
suspend fun LazyListState.smoothFastScrollToItem(
    targetIndex: Int,
    scrollOffset: Int = 0
) {
    val safeTarget = targetIndex.coerceAtLeast(0)
    val current = firstVisibleItemIndex
    val distance = abs(current - safeTarget)
    if (distance > 12) {
        val preJumpIndex = if (current > safeTarget) {
            safeTarget + 10
        } else {
            (safeTarget - 10).coerceAtLeast(0)
        }
        try {
            scrollToItem(preJumpIndex, 0)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
        }
    }
    try {
        animateScrollToItem(safeTarget, scrollOffset)
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Exception) {
    }
}

/**
 * 悬浮于页面上层的极简返回顶部按钮（仅显示图标，无多余文字）
 * - 材质与悬浮播放条、底栏完全统一：接入 ColorOS 16 高透色玉质磨砂玻璃 (`colorOsFrostedGlass`)；
 * - 复用双层零 FBO 裁切软影与临界阻尼浮现，退场期间自动冻结背景纹理零重算。
 */
@Composable
fun FloatingScrollToTopButton(
    visible: Boolean,
    onClick: () -> Unit,
    accentColor: Color = ConceptPrimary,
    backdropState: ConceptBackdropState? = null,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current

    ConceptSoftFloatingVisibility(
        visible = visible,
        modifier = modifier,
        slideOffsetYDp = 16.dp,
        initialScale = 0.84f,
        exitDurationMs = 150
    ) { progressProvider ->
        Box(
            modifier = Modifier
                .size(42.dp)
                .conceptSoftPopupShadow(
                    cornerRadius = 21.dp,
                    isDark = isDark,
                    ambientAlphaMultiplier = 0.92f,
                    progressProvider = progressProvider
                ),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = (progressProvider() * 1.45f).coerceIn(0f, 1f)
                    }
                    .colorOsFrostedGlass(
                        backdropState = backdropState,
                        shape = CircleShape,
                        isDark = isDark,
                        variant = FrostedGlassVariant.FLOATING_CAPSULE,
                        blurRadiusDp = 22.dp,
                        showRimBorder = true,
                        freezeBackdrop = !visible
                    )
                    .semantics {
                        contentDescription = "返回顶部"
                        role = Role.Button
                    }
                    .softCardClickable(shape = CircleShape, onClick = onClick),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.VerticalAlignTop,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

/**
 * 悬浮于长列表右下角的极简「定位当前播放歌曲」圆形按钮：
 * - 采用 **有色高光磨砂玻璃 (Tinted Prominent Liquid Glass)** 适配方案：
 *   底层直连 ColorOS 16 实时磨砂玻璃 (`colorOsFrostedGlass`) 透出滚动封面色相，
 *   中层覆盖半透蓝宝石/主题色玻璃滤色渐变（保证白色准星图标对比度稳过 WCAG AA ≥ 3.8:1），
 *   顶层叠加窄幅曲面折光高光与双层光学切面描边，在统一磨砂材质家族的同时保留主操作视觉锚点；
 * - 复用 `ConceptSoftFloatingVisibility` 与 `conceptSoftPopupShadow`，规避 API 30 圆形阴影伪影。
 */
@Composable
fun FloatingLocateCurrentSongButton(
    visible: Boolean,
    onClick: () -> Unit,
    accentColor: Color = ConceptPrimary,
    backdropState: ConceptBackdropState? = null,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    val hasLiveBackdrop = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && backdropState != null

    val tintVeilBrush = remember(accentColor, isDark, hasLiveBackdrop) {
        if (isDark) {
            val topTint = lerp(accentColor, Color(0xFF9AC9FF), 0.16f)
            val botTint = lerp(accentColor, Color(0xFF0A2454), 0.10f)
            val topA = if (hasLiveBackdrop) 0.58f else 0.76f
            val botA = if (hasLiveBackdrop) 0.74f else 0.88f
            Brush.verticalGradient(
                listOf(topTint.copy(alpha = topA), botTint.copy(alpha = botA))
            )
        } else {
            val topTint = lerp(accentColor, Color(0xFF5FA6FF), 0.08f)
            val botTint = lerp(accentColor, Color(0xFF0B2552), 0.16f)
            val topA = if (hasLiveBackdrop) 0.72f else 0.84f
            val botA = if (hasLiveBackdrop) 0.83f else 0.92f
            Brush.verticalGradient(
                listOf(topTint.copy(alpha = topA), botTint.copy(alpha = botA))
            )
        }
    }

    val lensSheenBrush = remember(isDark) {
        if (isDark) {
            Brush.verticalGradient(
                0.00f to Color.White.copy(alpha = 0.24f),
                0.34f to Color.Transparent,
                0.84f to Color.Transparent,
                1.00f to Color.Black.copy(alpha = 0.14f)
            )
        } else {
            Brush.verticalGradient(
                0.00f to Color.White.copy(alpha = 0.34f),
                0.36f to Color.Transparent,
                0.84f to Color.Transparent,
                1.00f to Color.White.copy(alpha = 0.10f)
            )
        }
    }

    val innerRimBrush = remember(accentColor, isDark) {
        if (isDark) {
            Brush.verticalGradient(
                0.00f to Color.White.copy(alpha = 0.44f),
                0.48f to Color.White.copy(alpha = 0.14f),
                1.00f to lerp(accentColor, Color.White, 0.38f).copy(alpha = 0.20f)
            )
        } else {
            Brush.verticalGradient(
                0.00f to Color.White.copy(alpha = 0.74f),
                0.48f to Color.White.copy(alpha = 0.20f),
                1.00f to Color.White.copy(alpha = 0.36f)
            )
        }
    }

    val outerAnchorColor = remember(accentColor, isDark) {
        if (isDark) {
            Color(0xFF020816).copy(alpha = 0.34f)
        } else {
            lerp(accentColor, Color(0xFF061634), 0.65f).copy(alpha = 0.18f)
        }
    }

    ConceptSoftFloatingVisibility(
        visible = visible,
        modifier = modifier,
        slideOffsetYDp = 16.dp,
        initialScale = 0.84f,
        exitDurationMs = 150
    ) { progressProvider ->
        Box(
            modifier = Modifier
                .size(42.dp)
                .conceptSoftPopupShadow(
                    cornerRadius = 21.dp,
                    isDark = isDark,
                    ambientAlphaMultiplier = 0.92f,
                    progressProvider = progressProvider
                ),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = (progressProvider() * 1.45f).coerceIn(0f, 1f)
                    }
                    .colorOsFrostedGlass(
                        backdropState = backdropState,
                        shape = CircleShape,
                        isDark = isDark,
                        variant = FrostedGlassVariant.FLOATING_CAPSULE,
                        blurRadiusDp = 22.dp,
                        showRimBorder = false,
                        freezeBackdrop = !visible
                    )
                    .background(tintVeilBrush)
                    .background(lensSheenBrush)
                    .border(if (isDark) 0.8.dp else 0.9.dp, innerRimBrush, CircleShape)
                    .border(0.5.dp, outerAnchorColor, CircleShape)
                    .semantics {
                        contentDescription = "定位当前播放歌曲"
                        role = Role.Button
                    }
                    .softCardClickable(shape = CircleShape, onClick = onClick),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.MyLocation,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(19.5.dp)
                )
            }
        }
    }
}
