package com.concept.music.ui.navigation

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextMotion
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.ui.components.conceptSoftPopupShadow
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.FrostedGlassVariant
import com.concept.music.ui.theme.LocalConceptBackdropState
import com.concept.music.ui.theme.colorOsFrostedGlass
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.LocalConceptAdaptiveInfo
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.softClickable
import kotlin.math.PI
import kotlin.math.sin

/**
 * 现代流体双态底部导航栏（自适应「幽邃微蓝」深色与「水彩浸润」浅色主题）：
 * 1. 平板竖屏或分屏窗口（`isLargeScreenDevice == true`）：
 *    去掉左侧边栏，采用与悬浮播放控制条（`MiniPlayerBar`）完全同源的「底部居中悬浮胶囊（Floating Capsule）」设计，
 *    限制合适宽度并带柔和立体阴影悬浮于屏幕底部中央；
 * 2. 手机端（`isLargeScreenDevice == false`）：
 *    保持贴底全宽流体导航栏；
 * 3. 左右切换流体滑块动画：点击切换页面时，胶囊指示器呈现带水滴拉伸弹性的左右丝滑位移；
 * 4. 圆润饱满双态自定义图标（「发现」星轨罗盘 + 「我的」耳机人像）。
 */
@Composable
fun BottomNavBar(
    currentRoute: String,
    onNavigate: (String) -> Unit,
    modifier: Modifier = Modifier,
    freezeBackdrop: Boolean = false
) {
    val isDark = LocalIsDarkTheme.current
    val isEn = com.concept.music.util.LocalIsEnglishUi.current
    val backdropState = com.concept.music.ui.theme.LocalConceptBackdropState.current
    val adaptiveInfo = LocalConceptAdaptiveInfo.current
    val isFloatingCapsule = adaptiveInfo.isLargeScreenDevice

    val selectedIndex = if (currentRoute == Screen.Library.route) 1 else 0
    val slideProgressState = animateFloatAsState(
        targetValue = selectedIndex.toFloat(),
        animationSpec = ConceptMotion.expressiveSpring(visibilityThreshold = 0.001f),
        visibilityThreshold = 0.001f,
        label = "bottomNavSlideProgress"
    )

    if (isFloatingCapsule) {
        // 平板竖屏或分屏窗口：将「发现 / 我的」悬浮胶囊导航栏放置于屏幕左侧垂直居中（与 MiniPlayerBar 同源 ColorOS 磨砂玻璃）
        val capsuleShape = RoundedCornerShape(32.dp)

        Box(
            modifier = modifier
                .wrapContentSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(start = 12.dp, top = 16.dp, bottom = 16.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .width(if (isEn) 76.dp else 64.dp)
                    .height(152.dp)
                    .then(
                        if (android.os.Build.VERSION.SDK_INT <= 30) Modifier
                        else Modifier.conceptSoftPopupShadow(
                            cornerRadius = 32.dp,
                            isDark = isDark,
                            ambientAlphaMultiplier = if (isDark) 0.96f else 0.72f
                        )
                    )
            ) {
                Surface(
                    shape = capsuleShape,
                    color = Color.Transparent,
                    shadowElevation = 0.dp,
                    modifier = Modifier.fillMaxSize()
                ) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .colorOsFrostedGlass(
                                backdropState = backdropState,
                                shape = capsuleShape,
                                isDark = isDark,
                                variant = FrostedGlassVariant.FLOATING_CAPSULE,
                                freezeBackdrop = freezeBackdrop
                            )
                            .padding(vertical = 8.dp, horizontal = 6.dp),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        VerticalFloatingNavInteractiveContent(
                            maxHeight = maxHeight,
                            selectedIndex = selectedIndex,
                            slideProgressState = slideProgressState,
                            isDark = isDark,
                            pillBaseHeight = 62.dp,
                            onNavigate = onNavigate
                        )
                    }
                }
            }
        }
    } else {
        val outerTopLineColor = if (isDark) Color.Transparent else Color(0xFF0F1D33).copy(alpha = 0.07f)
        val innerTopBorderColor = if (isDark) Color.White.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.90f)

        Surface(
            modifier = modifier.fillMaxWidth(),
            color = Color.Transparent,
            shadowElevation = 0.dp,
            tonalElevation = 0.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .colorOsFrostedGlass(
                        backdropState = backdropState,
                        shape = androidx.compose.ui.graphics.RectangleShape,
                        isDark = isDark,
                        variant = FrostedGlassVariant.DOCKED_BOTTOM_BAR,
                        showRimBorder = false,
                        freezeBackdrop = freezeBackdrop
                    )
                    .navigationBarsPadding()
            ) {
                // 双线光学玻璃顶切面：日间极细冷灰锚定线 + 亮白折光高光线，白底不糊边、彩底显晶莹
                if (!isDark) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(0.5.dp)
                            .background(outerTopLineColor)
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(0.85.dp)
                        .background(innerTopBorderColor)
                )

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp)
                        .padding(horizontal = 28.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    BottomNavInteractiveContent(
                        maxWidth = maxWidth,
                        selectedIndex = selectedIndex,
                        slideProgressState = slideProgressState,
                        isDark = isDark,
                        pillBaseWidth = if (isEn) 126.dp else 108.dp,
                        onNavigate = onNavigate
                    )
                }
            }
        }
    }
}

@Composable
private fun VerticalFloatingNavInteractiveContent(
    maxHeight: androidx.compose.ui.unit.Dp,
    selectedIndex: Int,
    slideProgressState: androidx.compose.runtime.State<Float>,
    isDark: Boolean,
    pillBaseHeight: androidx.compose.ui.unit.Dp,
    onNavigate: (String) -> Unit
) {
    val tabCount = bottomNavScreens.size.coerceAtLeast(1)
    val tabSlotHeight = maxHeight / tabCount

    val pillBrush = remember(isDark) {
        if (isDark) {
            Brush.verticalGradient(
                listOf(
                    ConceptPrimary.copy(alpha = 0.24f),
                    ConceptCyanAccent.copy(alpha = 0.18f)
                )
            )
        } else {
            // 日间亮白微蓝玉质内胶囊：避免半透蓝叠暖色透底封面发浑
            Brush.verticalGradient(
                listOf(
                    Color.White.copy(alpha = 0.82f),
                    Color(0xFFEEF5FF).copy(alpha = 0.68f)
                )
            )
        }
    }
    val pillBorderColor = if (isDark) {
        ConceptPrimary.copy(alpha = 0.35f)
    } else {
        Color.White.copy(alpha = 0.92f)
    }

    // 延迟至 Canvas 绘制阶段读取 slideProgressState.value，120Hz 滑块移动全程 0 次重组
    Canvas(
        modifier = Modifier.fillMaxSize()
    ) {
        val slideProgress = slideProgressState.value
        val midStretch = sin(slideProgress.coerceIn(0f, 1f) * PI.toFloat())
        val dynamicPillHeightPx = (pillBaseHeight + (10.dp * midStretch)).toPx()
        val currentSlotCenterYPx = (tabSlotHeight * (slideProgress + 0.5f)).toPx()
        val pillW = size.width
        val pillH = dynamicPillHeightPx.coerceAtMost(size.height)
        val leftX = 0f
        val topY = (currentSlotCenterYPx - pillH / 2f).coerceIn(0f, (size.height - pillH).coerceAtLeast(0f))
        val radius = CornerRadius(pillW / 2f, pillW / 2f)
        drawRoundRect(
            brush = pillBrush,
            topLeft = Offset(leftX, topY),
            size = Size(pillW, pillH),
            cornerRadius = radius
        )
        drawRoundRect(
            color = pillBorderColor,
            topLeft = Offset(leftX, topY),
            size = Size(pillW, pillH),
            cornerRadius = radius,
            style = Stroke(width = 1.dp.toPx())
        )
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        bottomNavScreens.forEachIndexed { index, screen ->
            val isSelected = selectedIndex == index
            val morphProgressState = animateFloatAsState(
                targetValue = if (isSelected) 1f else 0f,
                animationSpec = ConceptMotion.expressiveSpring(visibilityThreshold = 0.001f),
                visibilityThreshold = 0.001f,
                label = "verticalIconMorph_$index"
            )
            val textColor by animateColorAsState(
                targetValue = if (isSelected) {
                    ConceptPrimary
                } else {
                    if (isDark) {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.68f)
                    } else {
                        Color(0xFF24364E).copy(alpha = 0.82f)
                    }
                },
                animationSpec = tween(220),
                label = "verticalNavTextColor_$index"
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .softClickable(
                        pressScale = 0.92f,
                        pressAlpha = 0.80f,
                        onClick = { onNavigate(screen.route) }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.graphicsLayer {
                        val s = 1f + 0.08f * morphProgressState.value
                        scaleX = s
                        scaleY = s
                    }
                ) {
                    if (screen.route == Screen.Discover.route) {
                        DiscoverDualStateIcon(
                            progressState = morphProgressState,
                            isDark = isDark,
                            modifier = Modifier.size(24.dp)
                        )
                    } else {
                        LibraryDualStateIcon(
                            progressState = morphProgressState,
                            isDark = isDark,
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(3.dp))

                    val isEn = com.concept.music.util.LocalIsEnglishUi.current
                    if (isEn) {
                        com.concept.music.util.AdaptiveSingleLineText(
                            text = screen.englishTitle,
                            color = textColor,
                            maxFontSize = 11.sp,
                            minFontSize = 9.5.sp,
                            fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.SemiBold,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        Text(
                            text = screen.title,
                            color = textColor,
                            fontSize = if (isSelected) 12.sp else 11.5.sp,
                            fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BottomNavInteractiveContent(
    maxWidth: androidx.compose.ui.unit.Dp,
    selectedIndex: Int,
    slideProgressState: androidx.compose.runtime.State<Float>,
    isDark: Boolean,
    pillBaseWidth: androidx.compose.ui.unit.Dp,
    onNavigate: (String) -> Unit
) {
    val tabCount = bottomNavScreens.size.coerceAtLeast(1)
    val tabSlotWidth = maxWidth / tabCount

    val pillBrush = remember(isDark) {
        if (isDark) {
            Brush.horizontalGradient(
                listOf(
                    ConceptPrimary.copy(alpha = 0.24f),
                    ConceptCyanAccent.copy(alpha = 0.18f)
                )
            )
        } else {
            // 日间亮白微蓝玉质内胶囊：在彩色磨砂透底上保持洁净高级感
            Brush.horizontalGradient(
                listOf(
                    Color.White.copy(alpha = 0.82f),
                    Color(0xFFEEF5FF).copy(alpha = 0.68f)
                )
            )
        }
    }
    val pillBorderColor = if (isDark) {
        ConceptPrimary.copy(alpha = 0.35f)
    } else {
        Color.White.copy(alpha = 0.92f)
    }

    // 底层左右滑动流体胶囊指示器（延迟至 Canvas 绘制阶段读取 slideProgressState.value，彻底消除 120Hz 重组与 Layout 重排抖动）
    Canvas(
        modifier = Modifier.fillMaxSize()
    ) {
        val slideProgress = slideProgressState.value
        val midStretch = sin(slideProgress.coerceIn(0f, 1f) * PI.toFloat())
        val dynamicPillWidthPx = (pillBaseWidth + (18.dp * midStretch)).toPx()
        val currentSlotCenterPx = (tabSlotWidth * (slideProgress + 0.5f)).toPx()
        val pillW = dynamicPillWidthPx.coerceAtMost(size.width)
        val pillH = 40.dp.toPx()
        val leftX = (currentSlotCenterPx - pillW / 2f).coerceIn(0f, (size.width - pillW).coerceAtLeast(0f))
        val topY = (size.height - pillH) / 2f
        val radius = CornerRadius(pillH / 2f, pillH / 2f)
        drawRoundRect(
            brush = pillBrush,
            topLeft = Offset(leftX, topY),
            size = Size(pillW, pillH),
            cornerRadius = radius
        )
        drawRoundRect(
            color = pillBorderColor,
            topLeft = Offset(leftX, topY),
            size = Size(pillW, pillH),
            cornerRadius = radius,
            style = Stroke(width = 1.dp.toPx())
        )
    }

    // 顶层双态图标与标签交互行
    Row(
        modifier = Modifier.fillMaxSize(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        bottomNavScreens.forEachIndexed { index, screen ->
            val isSelected = selectedIndex == index
            val morphProgressState = animateFloatAsState(
                targetValue = if (isSelected) 1f else 0f,
                animationSpec = ConceptMotion.expressiveSpring(visibilityThreshold = 0.001f),
                visibilityThreshold = 0.001f,
                label = "iconMorph_$index"
            )
            val textColor by animateColorAsState(
                targetValue = if (isSelected) {
                    ConceptPrimary
                } else {
                    if (isDark) {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.68f)
                    } else {
                        Color(0xFF24364E).copy(alpha = 0.82f)
                    }
                },
                animationSpec = tween(220),
                label = "navTextColor_$index"
            )

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .softClickable(
                        pressScale = 0.92f,
                        pressAlpha = 0.80f,
                        onClick = { onNavigate(screen.route) }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .graphicsLayer {
                            val mp = morphProgressState.value
                            val s = 1f + 0.10f * mp
                            scaleX = s
                            scaleY = s
                            translationY = -2.dp.toPx() * mp
                        }
                ) {
                    if (screen.route == Screen.Discover.route) {
                        DiscoverDualStateIcon(
                            progressState = morphProgressState,
                            isDark = isDark,
                            modifier = Modifier.size(26.dp)
                        )
                    } else {
                        LibraryDualStateIcon(
                            progressState = morphProgressState,
                            isDark = isDark,
                            modifier = Modifier.size(26.dp)
                        )
                    }

                    val isEn = com.concept.music.util.LocalIsEnglishUi.current
                    Spacer(modifier = Modifier.width(if (isEn) 5.dp else 7.dp))

                    Text(
                        text = if (isEn) screen.englishTitle else screen.title,
                        color = textColor,
                        fontSize = if (isEn) 12.5.sp else 13.sp,
                        fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        style = androidx.compose.material3.LocalTextStyle.current.copy(
                            textMotion = TextMotion.Animated
                        )
                    )
                }
            }
        }
    }
}

/**
 * 「发现」双态圆润图标：
 * - 未选中态 (progress = 0f)：圆润饱满的轻盈星球环与罗盘指针线框
 * - 选中态 (progress = 1f)：变形为饱满实心流光音律星球 + 环绕声波轨道 + 旋转星芒核心
 */
@Composable
private fun DiscoverDualStateIcon(
    progressState: androidx.compose.runtime.State<Float>,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    val inactiveColor = if (isDark) Color(0xFF8A9BB5) else Color(0xFF2B405B)
    val activePrimary = ConceptPrimary
    val activeSecondary = ConceptCyanAccent

    // 使用 drawWithCache 预缓存不可变基准星芒 Path 与基础 Stroke/Brush，缩放通过 Canvas 矩阵完成，0 SW Path Mask 失效
    Box(
        modifier = modifier.drawWithCache {
            val w = size.width
            val h = size.height
            val center = Offset(w / 2f, h / 2f)
            val radius = w * 0.36f
            val baseLen = radius * 0.62f
            val baseWaist = radius * 0.27f
            val cachedStarPath = Path().apply {
                moveTo(center.x, center.y - baseLen)
                quadraticBezierTo(center.x + baseWaist, center.y - baseWaist, center.x + baseLen, center.y)
                quadraticBezierTo(center.x + baseWaist, center.y + baseWaist, center.x, center.y + baseLen)
                quadraticBezierTo(center.x - baseWaist, center.y + baseWaist, center.x - baseLen, center.y)
                quadraticBezierTo(center.x - baseWaist, center.y - baseWaist, center.x, center.y - baseLen)
                close()
            }
            val orbitStroke = Stroke(width = 2.1.dp.toPx(), cap = StrokeCap.Round)
            val ringStroke = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
            val orbitBrush = Brush.horizontalGradient(
                listOf(
                    activeSecondary.copy(alpha = 0.85f),
                    activePrimary.copy(alpha = 0.35f),
                    activeSecondary.copy(alpha = 0.85f)
                )
            )
            val planetBrush = Brush.linearGradient(
                colors = listOf(activePrimary, activeSecondary.copy(alpha = 0.92f)),
                start = Offset(center.x - radius, center.y - radius),
                end = Offset(center.x + radius, center.y + radius)
            )
            val dotMaxRadius = 2.4.dp.toPx()

            onDrawBehind {
                val p = progressState.value.coerceIn(0f, 1f)

                if (p > 0.02f) {
                    rotate(degrees = -26f + 12f * p, pivot = center) {
                        drawOval(
                            brush = orbitBrush,
                            alpha = p,
                            topLeft = Offset(w * 0.05f, h * 0.34f),
                            size = Size(w * 0.90f, h * 0.32f),
                            style = orbitStroke
                        )
                    }
                }

                if (p > 0.05f) {
                    drawCircle(
                        brush = planetBrush,
                        alpha = p,
                        radius = radius * (0.88f + 0.12f * p),
                        center = center
                    )
                }

                if (p < 0.98f) {
                    drawCircle(
                        color = inactiveColor.copy(alpha = 1f - p * 0.85f),
                        radius = radius,
                        center = center,
                        style = ringStroke
                    )
                }

                rotate(degrees = 45f * p, pivot = center) {
                    val needleScale = 0.93f + 0.10f * p
                    scale(scaleX = needleScale, scaleY = needleScale, pivot = center) {
                        val needleColor = if (p > 0.5f) Color.White else inactiveColor
                        drawPath(path = cachedStarPath, color = needleColor)
                    }
                }

                if (p > 0.1f) {
                    drawCircle(
                        color = activeSecondary.copy(alpha = p),
                        radius = dotMaxRadius * p,
                        center = Offset(w * 0.83f, h * 0.20f)
                    )
                }
            }
        }
    )
}

/**
 * 「我的」双态圆润图标：
 * - 未选中态 (progress = 0f)：圆润饱满的轻盈人像轮廓
 * - 选中态 (progress = 1f)：变形为头戴圆润饱满大耳机的实心人像 + 胸前发光心形徽章
 */
@Composable
private fun LibraryDualStateIcon(
    progressState: androidx.compose.runtime.State<Float>,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    val inactiveColor = if (isDark) Color(0xFF8A9BB5) else Color(0xFF2B405B)
    val activePrimary = ConceptPrimary
    val activeSecondary = ConceptCyanAccent

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val p = progressState.value.coerceIn(0f, 1f)

        val headCenter = Offset(w * 0.5f, h * (0.36f + 0.02f * p))
        val headRadius = w * 0.19f

        // 1. 选中态专属：头顶圆润饱满的头戴式耳机弓与左右耳罩
        if (p > 0.05f) {
            val arcRadius = w * 0.30f
            drawArc(
                brush = Brush.horizontalGradient(
                    listOf(activeSecondary.copy(alpha = p), activePrimary.copy(alpha = p))
                ),
                startAngle = 185f,
                sweepAngle = 170f,
                useCenter = false,
                topLeft = Offset(headCenter.x - arcRadius, headCenter.y - arcRadius * 1.02f),
                size = Size(arcRadius * 2f, arcRadius * 1.95f),
                style = Stroke(width = 2.3.dp.toPx() * p, cap = StrokeCap.Round)
            )
            // 左右饱满胶囊耳罩
            val cupW = 4.2.dp.toPx() * p
            val cupH = 7.6.dp.toPx() * p
            drawRoundRect(
                color = activeSecondary.copy(alpha = p),
                topLeft = Offset(headCenter.x - arcRadius - cupW * 0.45f, headCenter.y - cupH * 0.45f),
                size = Size(cupW, cupH),
                cornerRadius = CornerRadius(cupW / 2f, cupW / 2f)
            )
            drawRoundRect(
                color = activePrimary.copy(alpha = p),
                topLeft = Offset(headCenter.x + arcRadius - cupW * 0.55f, headCenter.y - cupH * 0.45f),
                size = Size(cupW, cupH),
                cornerRadius = CornerRadius(cupW / 2f, cupW / 2f)
            )
        }

        // 2. 头部圆球：线框 -> 饱满渐变实心
        if (p > 0.05f) {
            drawCircle(
                brush = Brush.linearGradient(
                    colors = listOf(activePrimary.copy(alpha = p), activeSecondary.copy(alpha = p))
                ),
                radius = headRadius,
                center = headCenter
            )
        }
        if (p < 0.98f) {
            drawCircle(
                color = inactiveColor.copy(alpha = 1f - p * 0.85f),
                radius = headRadius,
                center = headCenter,
                style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round)
            )
        }

        // 3. 圆润饱满肩部胶囊底座：线框弧 -> 饱满圆角胶囊实心块
        val bodyTop = h * 0.62f
        val bodyWidth = w * 0.66f
        val bodyHeight = h * 0.27f
        val bodyLeft = (w - bodyWidth) / 2f

        if (p > 0.05f) {
            drawRoundRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        activePrimary.copy(alpha = p),
                        activeSecondary.copy(alpha = 0.92f * p)
                    )
                ),
                topLeft = Offset(bodyLeft, bodyTop),
                size = Size(bodyWidth, bodyHeight),
                cornerRadius = CornerRadius(bodyHeight / 2f, bodyHeight / 2f)
            )
            // 胸前中心纯白圆润微光音律点缀
            drawCircle(
                color = Color.White.copy(alpha = 0.92f * p),
                radius = 2.2.dp.toPx() * p,
                center = Offset(w * 0.5f, bodyTop + bodyHeight * 0.52f)
            )
        }
        if (p < 0.98f) {
            drawRoundRect(
                color = inactiveColor.copy(alpha = 1f - p * 0.85f),
                topLeft = Offset(bodyLeft, bodyTop),
                size = Size(bodyWidth, bodyHeight),
                cornerRadius = CornerRadius(bodyHeight / 2f, bodyHeight / 2f),
                style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
    }
}
