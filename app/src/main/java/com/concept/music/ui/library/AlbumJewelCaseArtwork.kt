package com.concept.music.ui.library

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.concept.music.ui.components.DetailCoverPaletteState
import com.concept.music.ui.components.conceptSoftPopupShadow
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimaryDark
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.softCardClickable

@Immutable
private data class IridescentDiscPalette(
    val coreDeep: Color,
    val coreRich: Color,
    val prismWarm: Color,
    val prismCool: Color,
    val prismSecondary: Color,
    val prismTertiary: Color,
    val pearlSpecular: Color,
    val labelOuter: Color,
    val labelInner: Color
)

/**
 * 基于专辑封面 OKLab 提取主/副/辅色，在 HSV 色环上构建封面主色调主导的炫彩极光唱片色阶：
 * - 视觉核心牢牢锚定封面主色（`dominant`），同时沿 ±36° 派生温润珠光与冷调虹彩折射，
 *   呈现透亮炫彩胶片/典藏彩胶的高级物理光感，而非普通纯黑黑胶。
 */
private fun deriveIridescentDiscPalette(
    dominant: Color,
    secondary: Color,
    tertiary: Color
): IridescentDiscPalette {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(dominant.toArgb(), hsv)
    val baseH = hsv[0]
    val baseS = hsv[1].coerceIn(0.28f, 0.94f)
    val baseV = hsv[2].coerceIn(0.45f, 0.96f)

    fun fromHsv(h: Float, s: Float, v: Float): Color {
        val wrappedH = ((h % 360f) + 360f) % 360f
        return Color(
            android.graphics.Color.HSVToColor(
                floatArrayOf(wrappedH, s.coerceIn(0f, 1f), v.coerceIn(0f, 1f))
            )
        )
    }

    val coreDeep = fromHsv(baseH, (baseS * 1.12f).coerceIn(0.36f, 0.96f), 0.28f)
    val coreRich = fromHsv(baseH, (baseS * 1.04f).coerceIn(0.40f, 0.94f), (baseV * 0.80f).coerceIn(0.52f, 0.78f))
    val prismWarm = fromHsv(baseH + 34f, (baseS * 0.78f).coerceIn(0.38f, 0.82f), 0.93f)
    val prismCool = fromHsv(baseH - 38f, (baseS * 0.72f).coerceIn(0.36f, 0.80f), 0.95f)
    val prismSecondary = lerp(secondary, prismWarm, 0.36f)
    val prismTertiary = lerp(tertiary, prismCool, 0.36f)
    val pearlSpecular = lerp(dominant, Color.White, 0.82f)
    val labelOuter = fromHsv(baseH, (baseS * 0.90f).coerceIn(0.35f, 0.88f), 0.76f)
    val labelInner = fromHsv(baseH + 18f, (baseS * 0.65f).coerceIn(0.25f, 0.72f), 0.92f)

    return IridescentDiscPalette(
        coreDeep = coreDeep,
        coreRich = coreRich,
        prismWarm = prismWarm,
        prismCool = prismCool,
        prismSecondary = prismSecondary,
        prismTertiary = prismTertiary,
        pearlSpecular = pearlSpecular,
        labelOuter = labelOuter,
        labelInner = labelInner
    )
}

/**
 * 专辑详情页「仅限标题部分」的多段封面主色氛围渐变背景修饰符：
 * - 从页面最顶部无缝铺开，经主色/副色双柔和光晕过渡后，在标题区底缘彻底消融为透明，绝不侵入下方曲目列表；
 * - 使用 `drawWithCache` 延迟读取色板，按颜色与尺寸缓存 3 个渐变画刷，避免滚屏/重绘每帧堆分配。
 */
internal fun Modifier.albumHeaderOnlyGradientBackdrop(
    palette: DetailCoverPaletteState,
    isDark: Boolean
): Modifier = this.drawWithCache {
    val dominant = palette.dominant.value
    val secondary = palette.secondary.value
    val tertiary = palette.tertiary.value
    val w = size.width
    val h = size.height
    if (w <= 1f || h <= 1f) {
        onDrawBehind {}
    } else {
        val verticalBrush = Brush.verticalGradient(
            colorStops = arrayOf(
                0.0f to dominant.copy(alpha = if (isDark) 0.32f else 0.22f),
                0.38f to lerp(dominant, secondary, 0.45f).copy(alpha = if (isDark) 0.21f else 0.14f),
                0.76f to tertiary.copy(alpha = if (isDark) 0.08f else 0.05f),
                1.0f to Color.Transparent
            ),
            startY = 0f,
            endY = h
        )
        val leftGlow = Brush.radialGradient(
            colors = listOf(
                dominant.copy(alpha = if (isDark) 0.26f else 0.17f),
                Color.Transparent
            ),
            center = Offset(w * 0.36f, h * 0.34f),
            radius = maxOf(w * 0.58f, h * 0.56f)
        )
        val rightGlow = Brush.radialGradient(
            colors = listOf(
                secondary.copy(alpha = if (isDark) 0.20f else 0.14f),
                Color.Transparent
            ),
            center = Offset(w * 0.72f, h * 0.32f),
            radius = maxOf(w * 0.46f, h * 0.46f)
        )
        onDrawBehind {
            drawRect(brush = verticalBrush)
            drawRect(brush = leftGlow)
            drawRect(brush = rightGlow)
        }
    }
}

/**
 * 专辑独家「精致亚克力唱片盒 + 右侧露出封面主色炫彩唱片」视觉舞台组件：
 * - 右侧露出半遮半现的封面主色调炫彩极光唱片（双层锥形高光折射 + 22 道细密纹沟槽 + 唱片盒投影遮挡 + 典藏彩心标）；
 * - 左侧高精透明亚克力唱片盒（带半透铰链书脊、微肋纹、折痕投影、专辑封面画册及斜向玻璃反光层），零生硬外框；
 * - 120Hz 零分配分层绘制：全部 `Path` / `Brush` / `Stroke` 在 `drawWithCache` 内按尺寸与色板一次性缓存，
 *   下滑前 600px 期间仅在 `onDrawBehind` 读取 `scrollOffsetProvider()` 旋转扫光，零堆分配、零重组；
 * - 进场采用临界阻尼弹簧 + 亚像素阈值 `NORMALIZED_VISIBILITY_THRESHOLD` 平滑滑出（`graphicsLayer` 阶段位移，静止后 0 FPS），
 *   外层显式 `clip = false` 杜绝柔影被硬切平。
 */
@Composable
internal fun AlbumJewelCaseIridescentDisc(
    albumId: String,
    coverUrl: String,
    contentDescription: String?,
    palette: DetailCoverPaletteState,
    caseSize: Dp = 154.dp,
    discSize: Dp = 144.dp,
    peekDistance: Dp = 64.dp,
    scrollOffsetProvider: () -> Int = { 0 },
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    val reducedMotion = LocalReducedMotionEnabled.current

    // 进场唱片从盒内轻盈滑出，配亚像素收敛精度，收敛后 0 FPS 零空转
    val peekProgress = remember(albumId, reducedMotion) {
        Animatable(if (reducedMotion) 1f else 0.36f)
    }
    LaunchedEffect(albumId, reducedMotion) {
        if (reducedMotion) {
            peekProgress.snapTo(1f)
        } else {
            peekProgress.animateTo(
                targetValue = 1f,
                animationSpec = ConceptMotion.spatialSheetSpring(
                    visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD
                )
            )
        }
    }

    val totalWidth = caseSize + peekDistance
    val totalHeight = caseSize + 8.dp
    val caseCorner = 15.dp
    val spineWidth = (caseSize * 0.088f).coerceIn(11.dp, 15.dp)

    val coverModel = rememberOptimizedAsyncImageModel(
        rawUrl = coverUrl,
        sizePx = 440,
        targetCdnSize = "400"
    )

    Box(
        modifier = modifier
            .width(totalWidth)
            .height(totalHeight)
            .softCardClickable(
                shape = RoundedCornerShape(caseCorner),
                clip = false,
                enabled = enabled,
                onClick = onClick
            ),
        contentAlignment = Alignment.CenterStart
    ) {
        // 1. 右侧探出的封面主色调炫彩唱片（全部 Brush/Path/Stroke 在 drawWithCache 预缓存，滚动每帧零对象分配）
        val maxDiscOffsetX = caseSize - discSize + peekDistance
        val minDiscOffsetX = caseSize - discSize + (peekDistance * 0.24f)
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .graphicsLayer {
                    val p = peekProgress.value.coerceIn(0f, 1f)
                    translationX = (minDiscOffsetX + (maxDiscOffsetX - minDiscOffsetX) * p).toPx()
                }
                .size(discSize)
                .drawWithCache {
                    val dominantColor = palette.dominant.value
                    val secondaryColor = palette.secondary.value
                    val tertiaryColor = palette.tertiary.value
                    val discPalette = deriveIridescentDiscPalette(dominantColor, secondaryColor, tertiaryColor)

                    val r = size.minDimension * 0.5f
                    val center = Offset(size.width * 0.5f, size.height * 0.5f)
                    val shadowCenter = Offset(center.x + 2.dp.toPx(), center.y + 6.dp.toPx())
                    val shadowRadius = r * 1.07f

                    val shadowBrush = Brush.radialGradient(
                        colors = listOf(
                            Color.Black.copy(alpha = if (isDark) 0.42f else 0.24f),
                            discPalette.coreDeep.copy(alpha = if (isDark) 0.16f else 0.10f),
                            Color.Transparent
                        ),
                        center = shadowCenter,
                        radius = shadowRadius
                    )

                    val discClip = Path().apply {
                        addOval(Rect(center.x - r, center.y - r, center.x + r, center.y + r))
                    }

                    val baseDiscBrush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to discPalette.coreDeep,
                            0.42f to discPalette.coreRich,
                            0.78f to lerp(discPalette.coreRich, discPalette.coreDeep, 0.35f),
                            1.0f to discPalette.coreDeep
                        ),
                        center = center,
                        radius = r
                    )

                    val sweepBrush = Brush.sweepGradient(
                        colorStops = arrayOf(
                            0.00f to discPalette.coreDeep.copy(alpha = 0.85f),
                            0.09f to discPalette.coreRich.copy(alpha = 0.88f),
                            0.17f to discPalette.prismWarm.copy(alpha = 0.84f),
                            0.23f to discPalette.pearlSpecular.copy(alpha = 0.86f),
                            0.29f to discPalette.prismCool.copy(alpha = 0.82f),
                            0.38f to discPalette.coreRich.copy(alpha = 0.84f),
                            0.49f to discPalette.coreDeep.copy(alpha = 0.86f),
                            0.59f to discPalette.prismSecondary.copy(alpha = 0.82f),
                            0.67f to discPalette.prismTertiary.copy(alpha = 0.80f),
                            0.73f to discPalette.pearlSpecular.copy(alpha = 0.84f),
                            0.80f to discPalette.prismWarm.copy(alpha = 0.78f),
                            0.90f to discPalette.coreRich.copy(alpha = 0.84f),
                            1.00f to discPalette.coreDeep.copy(alpha = 0.85f)
                        ),
                        center = center
                    )

                    val interferenceBrush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.34f to Color.Transparent,
                            0.58f to discPalette.prismCool.copy(alpha = 0.22f),
                            0.76f to discPalette.prismWarm.copy(alpha = 0.18f),
                            0.94f to Color.White.copy(alpha = 0.14f),
                            1.00f to Color.Transparent
                        ),
                        center = center,
                        radius = r
                    )

                    val grooveCount = 22
                    val grooveStart = r * 0.39f
                    val grooveEnd = r * 0.945f
                    val grooveRadii = FloatArray(grooveCount) { i ->
                        grooveStart + (grooveEnd - grooveStart) * (i.toFloat() / (grooveCount - 1))
                    }
                    val grooveStroke = Stroke(width = 0.55.dp.toPx())
                    val trackDividerStroke1 = Stroke(width = 1.2.dp.toPx())
                    val trackDividerStroke2 = Stroke(width = 1.1.dp.toPx())
                    val grooveLightColor = Color.White.copy(alpha = 0.13f)
                    val grooveDarkColor = Color.Black.copy(alpha = 0.18f)
                    val trackDividerColor1 = Color.Black.copy(alpha = 0.16f)
                    val trackDividerColor2 = Color.Black.copy(alpha = 0.14f)

                    val occlusionWidth = r * 1.12f
                    val occlusionBrush = Brush.horizontalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.Black.copy(alpha = 0.50f),
                            0.42f to Color.Black.copy(alpha = 0.24f),
                            0.72f to Color.Black.copy(alpha = 0.06f),
                            1.0f to Color.Transparent
                        ),
                        startX = 0f,
                        endX = occlusionWidth
                    )
                    val occlusionSize = Size(occlusionWidth, size.height)

                    val labelRadius = r * 0.33f
                    val labelBrush = Brush.radialGradient(
                        colors = listOf(discPalette.labelInner, discPalette.labelOuter),
                        center = Offset(center.x - labelRadius * 0.2f, center.y - labelRadius * 0.2f),
                        radius = labelRadius * 1.25f
                    )
                    val labelOuterStroke = Stroke(width = 0.9.dp.toPx())
                    val labelInnerStroke = Stroke(width = 0.6.dp.toPx())
                    val spindleStroke = Stroke(width = 0.7.dp.toPx())
                    val rimStroke = Stroke(width = 1.2.dp.toPx())
                    val rimRadius = r - 0.6.dp.toPx()
                    val spindleColor = if (isDark) Color(0xFF101318) else Color(0xFF222731)

                    val rimBrush = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = 0.62f),
                            discPalette.prismWarm.copy(alpha = 0.35f),
                            Color.White.copy(alpha = 0.32f)
                        ),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height)
                    )

                    onDrawBehind {
                        val scrollAngle = if (reducedMotion) {
                            0f
                        } else {
                            scrollOffsetProvider().coerceIn(0, 600) * 0.075f
                        }

                        // 1a. 唱片底部柔和悬浮影
                        drawCircle(brush = shadowBrush, radius = shadowRadius, center = shadowCenter)

                        clipPath(discClip) {
                            // 1b. 唱片主色调基底径向渐变
                            drawCircle(brush = baseDiscBrush, radius = r, center = center)

                            // 1c. 主炫彩极光双蝴蝶结锥形扫光（唯一随滚动角旋转的层）
                            rotate(degrees = -26f + scrollAngle, pivot = center) {
                                drawCircle(brush = sweepBrush, radius = r, center = center)
                            }

                            // 1d. 珍珠母贝次级径向干涉光环
                            drawCircle(brush = interferenceBrush, radius = r, center = center)

                            // 1e. 22 道细腻同心密纹沟槽 + 2 道曲目分隔带（零 Stroke 分配）
                            for (i in 0 until grooveCount) {
                                drawCircle(
                                    color = if (i % 2 == 0) grooveLightColor else grooveDarkColor,
                                    radius = grooveRadii[i],
                                    center = center,
                                    style = grooveStroke
                                )
                            }
                            drawCircle(color = trackDividerColor1, radius = r * 0.57f, center = center, style = trackDividerStroke1)
                            drawCircle(color = trackDividerColor2, radius = r * 0.78f, center = center, style = trackDividerStroke2)

                            // 1f. 唱片盒右缘投射在唱片左侧的立体遮挡柔影
                            drawRect(brush = occlusionBrush, topLeft = Offset.Zero, size = occlusionSize)

                            // 1g. 中心典藏彩心标 + 磨砂夹环 + 中心轴孔
                            drawCircle(brush = labelBrush, radius = labelRadius, center = center)
                            drawCircle(color = Color.White.copy(alpha = 0.42f), radius = labelRadius, center = center, style = labelOuterStroke)
                            drawCircle(color = Color.White.copy(alpha = 0.24f), radius = labelRadius * 0.68f, center = center, style = labelInnerStroke)
                            drawCircle(color = Color.White.copy(alpha = 0.30f), radius = r * 0.14f, center = center)
                            drawCircle(color = spindleColor, radius = r * 0.082f, center = center)
                            drawCircle(color = Color.White.copy(alpha = 0.45f), radius = r * 0.082f, center = center, style = spindleStroke)

                            // 1h. 晶体外缘高光倒角
                            drawCircle(brush = rimBrush, radius = rimRadius, center = center, style = rimStroke)
                        }
                    }
                }
        )

        // 2. 左侧精致亚克力唱片盒（带半透铰链书脊 + 专辑封面画册 + 玻璃高光反光层）
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .size(caseSize)
                .conceptSoftPopupShadow(
                    cornerRadius = caseCorner,
                    isDark = isDark,
                    ambientAlphaMultiplier = 1.18f
                )
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(caseCorner))
                    .drawBehind {
                        drawRect(Brush.linearGradient(listOf(palette.dominant.value, ConceptPrimaryDark)))
                    }
            ) {
                Row(modifier = Modifier.fillMaxSize()) {
                    // 2a. 左侧半透明亚克力铰链书脊（drawWithCache 缓存画刷与刻度坐标）
                    Box(
                        modifier = Modifier
                            .width(spineWidth)
                            .fillMaxHeight()
                            .drawWithCache {
                                val dominantColor = palette.dominant.value
                                val spineBase = if (isDark) {
                                    lerp(Color(0xFF1A1F2B), dominantColor, 0.24f)
                                } else {
                                    lerp(Color(0xFFF2F4F8), dominantColor, 0.14f)
                                }
                                val spineBrush = Brush.horizontalGradient(
                                    colorStops = arrayOf(
                                        0.0f to Color.White.copy(alpha = if (isDark) 0.26f else 0.65f),
                                        0.28f to spineBase.copy(alpha = 0.96f),
                                        0.76f to spineBase.copy(alpha = 0.88f),
                                        1.0f to Color.Black.copy(alpha = if (isDark) 0.45f else 0.18f)
                                    )
                                )
                                val fluteCount = 12
                                val fluteStart = size.height * 0.18f
                                val fluteEnd = size.height * 0.82f
                                val stroke = 0.7.dp.toPx()
                                val lineStartX = 2.dp.toPx()
                                val lineEndX = size.width - 2.5.dp.toPx()
                                val fluteYs = FloatArray(fluteCount) { i ->
                                    fluteStart + (fluteEnd - fluteStart) * (i.toFloat() / (fluteCount - 1))
                                }
                                val fluteLight = Color.White.copy(alpha = if (isDark) 0.14f else 0.45f)
                                val fluteDark = Color.Black.copy(alpha = if (isDark) 0.22f else 0.08f)
                                val tabW = size.width * 0.56f
                                val tabH = 7.dp.toPx()
                                val tabX = (size.width - tabW) * 0.45f
                                val tabMargin = 10.dp.toPx()
                                val tabCorner = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                                val tabColor = Color.White.copy(alpha = if (isDark) 0.24f else 0.62f)
                                val tabSize = Size(tabW, tabH)

                                onDrawBehind {
                                    drawRect(brush = spineBrush)
                                    for (i in 0 until fluteCount) {
                                        val y = fluteYs[i]
                                        drawLine(color = fluteLight, start = Offset(lineStartX, y), end = Offset(lineEndX, y), strokeWidth = stroke)
                                        drawLine(color = fluteDark, start = Offset(lineStartX, y + stroke), end = Offset(lineEndX, y + stroke), strokeWidth = stroke)
                                    }
                                    drawRoundRect(color = tabColor, topLeft = Offset(tabX, tabMargin), size = tabSize, cornerRadius = tabCorner)
                                    drawRoundRect(color = tabColor, topLeft = Offset(tabX, size.height - tabMargin - tabH), size = tabSize, cornerRadius = tabCorner)
                                }
                            }
                    )

                    // 2b. 封面画册主体区
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.Center
                    ) {
                        if (coverModel != null) {
                            AsyncImage(
                                model = coverModel,
                                contentDescription = contentDescription,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Album,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.85f),
                                modifier = Modifier.size(caseSize * 0.34f)
                            )
                        }
                    }
                }

                // 2c. 透明亚克力盒表层玻璃反光、铰链折痕与晶体边缘高光（drawWithCache 预缓存渐变）
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawWithCache {
                            val spinePx = spineWidth.toPx()
                            val creaseShadowX = spinePx
                            val creaseHighlightX = spinePx + 1.dp.toPx()
                            val creaseShadowStroke = 1.dp.toPx()
                            val creaseHighlightStroke = 0.8.dp.toPx()
                            val diagonalGlassBrush = Brush.linearGradient(
                                colorStops = arrayOf(
                                    0.00f to Color.White.copy(alpha = 0.18f),
                                    0.26f to Color.White.copy(alpha = 0.05f),
                                    0.48f to Color.Transparent,
                                    0.78f to Color.Transparent,
                                    1.00f to Color.White.copy(alpha = 0.07f)
                                ),
                                start = Offset.Zero,
                                end = Offset(size.width, size.height)
                            )
                            val topRimPx = 3.dp.toPx()
                            val topRimBrush = Brush.verticalGradient(
                                colors = listOf(Color.White.copy(alpha = 0.32f), Color.Transparent),
                                startY = 0f,
                                endY = topRimPx
                            )
                            val rightRimPx = 2.5.dp.toPx()
                            val rightRimBrush = Brush.horizontalGradient(
                                colors = listOf(Color.Transparent, Color.White.copy(alpha = 0.24f)),
                                startX = size.width - rightRimPx,
                                endX = size.width
                            )
                            onDrawBehind {
                                drawLine(
                                    color = Color.Black.copy(alpha = 0.24f),
                                    start = Offset(creaseShadowX, 0f),
                                    end = Offset(creaseShadowX, size.height),
                                    strokeWidth = creaseShadowStroke
                                )
                                drawLine(
                                    color = Color.White.copy(alpha = 0.28f),
                                    start = Offset(creaseHighlightX, 0f),
                                    end = Offset(creaseHighlightX, size.height),
                                    strokeWidth = creaseHighlightStroke
                                )
                                drawRect(brush = diagonalGlassBrush)
                                drawRect(brush = topRimBrush, size = Size(size.width, topRimPx))
                                drawRect(
                                    brush = rightRimBrush,
                                    topLeft = Offset(size.width - rightRimPx, 0f),
                                    size = Size(rightRimPx, size.height)
                                )
                            }
                        }
                )
            }
        }
    }
}
