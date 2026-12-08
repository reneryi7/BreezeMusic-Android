package com.concept.music.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.LocalIsDarkTheme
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
 * 使用双层零 FBO 裁切软影与临界阻尼浮现，彻底杜绝硬件阴影爆闪与结尾弹跳抖动。
 */
@Composable
fun FloatingScrollToTopButton(
    visible: Boolean,
    onClick: () -> Unit,
    accentColor: Color = ConceptPrimary,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    val containerBg = if (isDark) Color(0xFF1A263A) else Color(0xFFFFFFFF)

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
            FilledIconButton(
                onClick = onClick,
                shape = CircleShape,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = containerBg,
                    contentColor = accentColor
                ),
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = (progressProvider() * 1.45f).coerceIn(0f, 1f)
                    }
            ) {
                Icon(
                    imageVector = Icons.Rounded.VerticalAlignTop,
                    contentDescription = "返回顶部",
                    tint = accentColor,
                    modifier = Modifier.size(21.dp)
                )
            }
        }
    }
}

/**
 * 悬浮于长列表右下角的极简「定位当前播放歌曲」圆形按钮：
 * 与 [FloatingScrollToTopButton] 复用同一套 `ConceptSoftFloatingVisibility` 与 `conceptSoftPopupShadow`，
 * 规避 Android 11 (API 30) 等旧机型 `Modifier.shadow(8.dp, CircleShape)` 引发的多边形阴影与裁切偏移伪影。
 */
@Composable
fun FloatingLocateCurrentSongButton(
    visible: Boolean,
    onClick: () -> Unit,
    accentColor: Color = ConceptPrimary,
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
            FilledIconButton(
                onClick = onClick,
                shape = CircleShape,
                colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = accentColor,
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = (progressProvider() * 1.45f).coerceIn(0f, 1f)
                    }
            ) {
                Icon(
                    imageVector = Icons.Rounded.MyLocation,
                    contentDescription = "定位当前播放歌曲",
                    tint = Color.White,
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}
