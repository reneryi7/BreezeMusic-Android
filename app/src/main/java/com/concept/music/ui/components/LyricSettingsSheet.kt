package com.concept.music.ui.components

import android.content.res.Configuration
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.BuildConfig
import com.concept.music.service.ExternalLyricEcosystemBridge
import com.concept.music.ui.theme.ConceptAnimatedOverlaySheet
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.CoverColorRoles
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.isConceptDarkTheme
import com.concept.music.ui.theme.rememberCoverColorRoles
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.theme.toCoverColorRoles
import com.concept.music.ui.viewmodel.LyricAlignment
import com.concept.music.ui.viewmodel.LyricHighlightTheme
import java.util.Locale
import kotlin.math.roundToInt

@Immutable
internal data class LyricSettingsSheetPalette(
    val panelTopColor: Color,
    val panelMidColor: Color,
    val panelBottomColor: Color,
    val dragHandleColor: Color,
    val closeButtonBg: Color,
    val closeButtonTint: Color,
    val cardBg: Color,
    val innerPillBg: Color,
    val sliderThumbColor: Color,
    val sliderActiveTrackColor: Color,
    val sliderInactiveTrackColor: Color,
    val sliderActiveTickColor: Color,
    val sliderInactiveTickColor: Color
)

internal fun resolveLyricSettingsSheetPalette(
    isDark: Boolean,
    baseBg: Color,
    onSurfaceVariantColor: Color,
    primaryRoles: CoverColorRoles,
    secondaryRoles: CoverColorRoles
): LyricSettingsSheetPalette {
    val panelTopColor = primaryRoles.primaryContainer
        .copy(alpha = if (isDark) 0.56f else 0.72f)
        .compositeOver(baseBg)
    val panelMidColor = secondaryRoles.primaryContainer
        .copy(alpha = if (isDark) 0.22f else 0.28f)
        .compositeOver(baseBg)
    val cardBg = if (isDark) {
        Color.White.copy(alpha = 0.06f)
            .compositeOver(primaryRoles.secondaryContainer.copy(alpha = 0.24f).compositeOver(baseBg))
    } else {
        primaryRoles.primaryContainer.copy(alpha = 0.34f).compositeOver(baseBg)
    }
    val innerPillBg = if (isDark) {
        baseBg.copy(alpha = 0.66f).compositeOver(cardBg)
    } else {
        Color.White.copy(alpha = 0.78f).compositeOver(cardBg)
    }
    val sliderInactiveTrack = primaryRoles.primaryContainer
        .copy(alpha = if (isDark) 0.44f else 0.58f)
        .compositeOver(cardBg)
    return LyricSettingsSheetPalette(
        panelTopColor = panelTopColor,
        panelMidColor = panelMidColor,
        panelBottomColor = baseBg,
        dragHandleColor = primaryRoles.primary.copy(alpha = if (isDark) 0.45f else 0.36f),
        closeButtonBg = if (isDark) {
            Color.White.copy(alpha = 0.08f).compositeOver(panelTopColor)
        } else {
            primaryRoles.secondaryContainer.copy(alpha = 0.62f).compositeOver(panelTopColor)
        },
        closeButtonTint = if (isDark) onSurfaceVariantColor else primaryRoles.onSecondaryContainer,
        cardBg = cardBg,
        innerPillBg = innerPillBg,
        sliderThumbColor = primaryRoles.primary,
        sliderActiveTrackColor = primaryRoles.primary,
        sliderInactiveTrackColor = sliderInactiveTrack,
        sliderActiveTickColor = primaryRoles.onPrimary.copy(alpha = 0.55f),
        sliderInactiveTickColor = primaryRoles.primary.copy(alpha = if (isDark) 0.36f else 0.30f)
    )
}

internal fun resolveLyricSettingsSheetPaletteFromSeeds(
    isDark: Boolean,
    accentColor: Color = ConceptPrimary,
    secondaryAccentColor: Color = ConceptCyanAccent,
    baseBg: Color = if (isDark) Color(0xFF111826) else Color(0xFFF8FBFF),
    onSurfaceVariantColor: Color = if (isDark) Color(0xFF94A3B8) else Color(0xFF526580)
): LyricSettingsSheetPalette {
    val primaryRoles = accentColor.toCoverColorRoles(isDark = isDark, baseSurface = baseBg)
    val secondaryRoles = secondaryAccentColor.toCoverColorRoles(isDark = isDark, baseSurface = baseBg)
    return resolveLyricSettingsSheetPalette(
        isDark = isDark,
        baseBg = baseBg,
        onSurfaceVariantColor = onSurfaceVariantColor,
        primaryRoles = primaryRoles,
        secondaryRoles = secondaryRoles
    )
}

/**
 * 现代玻璃拟态「歌词显示设置 (LyricSettingsDialog)」：
 * 1. 采用应用窗口内全屏级玻璃拟态浮层（告别 ModalBottomSheet 独立 DialogWindow 在横屏下右侧未渲染与黑框割裂问题）；
 * 2. 顶部手势横条与面板主体处于同一连续渐变容器内，无任何颜色分层；
 * 3. 横屏采用居中宽幅悬浮玻璃面板（双栏均衡排版，杜绝按钮换行与标题截断），竖屏采用底部一体式流光抽屉。
 */
@Composable
internal fun LyricSettingsDialog(
    fontSize: Float,
    translationScale: Float = 0.84f,
    alignment: LyricAlignment,
    wordByWord: Boolean,
    blurEnabled: Boolean,
    blurIntensity: Float,
    lineSpacing: Float,
    offsetMs: Long,
    bluetoothOffsetMs: Long = 0L,
    isCarBluetoothOffset: Boolean = false,
    highlightTheme: LyricHighlightTheme,
    backgroundDim: Float,
    keepScreenOn: Boolean,
    dynamicAccentColor: Color = ConceptPrimary,
    secondaryAccentColor: Color = ConceptCyanAccent,
    onSetFontSize: (Float) -> Unit,
    onSetTranslationScale: (Float) -> Unit = {},
    onSetAlignment: (LyricAlignment) -> Unit,
    onSetWordByWord: (Boolean) -> Unit = {},
    onSetBlurEnabled: (Boolean) -> Unit,
    onSetBlurIntensity: (Float) -> Unit,
    onSetLineSpacing: (Float) -> Unit,
    onSetOffsetMs: (Long) -> Unit,
    onSetHighlightTheme: (LyricHighlightTheme) -> Unit,
    onSetBackgroundDim: (Float) -> Unit,
    onSetKeepScreenOn: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val configuration = LocalConfiguration.current
    val context = LocalContext.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    val isTablet = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current.isLargeScreenDevice
    val useCenteredFloatingPanel = isLandscape || isTablet
    if (!BuildConfig.IS_CAR_FLAVOR) {
        LaunchedEffect(context) {
            ExternalLyricEcosystemBridge.init(context)
        }
    }
    val ecoState by ExternalLyricEcosystemBridge.state.collectAsState()

    val isDark = isConceptDarkTheme()
    val baseSheetBg = conceptSheetContainerColor()
    val textPrimary = MaterialTheme.colorScheme.onSurface
    val textSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val themeAccent = dynamicAccentColor
    val roles = rememberCoverColorRoles(themeAccent)
    val secondaryRoles = rememberCoverColorRoles(secondaryAccentColor)
    val palette = remember(isDark, baseSheetBg, textSecondary, roles, secondaryRoles) {
        resolveLyricSettingsSheetPalette(
            isDark = isDark,
            baseBg = baseSheetBg,
            onSurfaceVariantColor = textSecondary,
            primaryRoles = roles,
            secondaryRoles = secondaryRoles
        )
    }
    val panelBrush = remember(palette) {
        Brush.verticalGradient(
            colors = listOf(palette.panelTopColor, palette.panelMidColor, palette.panelBottomColor)
        )
    }
    val glassCardBg = palette.cardBg
    val glassPillBg = palette.innerPillBg
    val panelShape = if (useCenteredFloatingPanel) {
        RoundedCornerShape(28.dp)
    } else {
        RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)
    }

    ConceptAnimatedOverlaySheet(
        onDismiss = onDismiss,
        isLandscape = useCenteredFloatingPanel,
        scrimAlpha = if (isDark) 0.56f else 0.52f,
        dismissDragThresholdPx = 110f
    ) {
        // 现代玻璃拟态主窗口（入退场弹簧与遮罩渐隐由 ConceptAnimatedOverlaySheet 统一在 Draw 阶段驱动，无外框描边）
        Box(
            modifier = Modifier
                .then(
                    if (isLandscape) {
                        Modifier
                            .padding(horizontal = 20.dp, vertical = 12.dp)
                            .widthIn(max = if (isTablet) 820.dp else 760.dp)
                            .fillMaxWidth(if (isTablet) 0.88f else 0.94f)
                            .wrapContentHeight()
                            .heightIn(max = if (isTablet) 600.dp else 460.dp)
                    } else if (isTablet) {
                        Modifier
                            .padding(horizontal = 24.dp, vertical = 18.dp)
                            .widthIn(max = 600.dp)
                            .fillMaxWidth(0.88f)
                            .wrapContentHeight()
                            .heightIn(max = 720.dp)
                    } else {
                        Modifier
                            .widthIn(max = 560.dp)
                            .fillMaxWidth()
                    }
                )
                .conceptSoftPopupShadow(
                    cornerRadius = if (useCenteredFloatingPanel) 28.dp else 30.dp,
                    isDark = isDark,
                    ambientAlphaMultiplier = if (isDark) 1.0f else 0.88f
                )
                .clip(panelShape)
                .background(panelBrush)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            CompositionLocalProvider(LocalContentColor provides textPrimary) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = if (isTablet) 26.dp else if (isLandscape) 22.dp else 18.dp,
                            end = if (isTablet) 26.dp else if (isLandscape) 22.dp else 18.dp,
                            top = if (isTablet) 20.dp else if (isLandscape) 14.dp else 8.dp,
                            bottom = if (isTablet) 22.dp else if (isLandscape) 16.dp else 12.dp
                        )
                        .then(if (!useCenteredFloatingPanel) Modifier.navigationBarsPadding() else Modifier)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(if (isTablet) 16.dp else 12.dp)
                ) {
                    // 顶部一体化手势指示横条（仅手机底部抽屉形态展示）
                    if (!useCenteredFloatingPanel) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 2.dp, bottom = 2.dp)
                                .sheetVerticalDragGesture(),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(38.dp)
                                    .height(4.dp)
                                    .clip(CircleShape)
                                    .background(palette.dragHandleColor)
                            )
                        }
                    }

                    // 顶部现代标题栏：图标徽章 + 标题 + 恢复默认 + 关闭按钮
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(if (isTablet) 12.dp else 10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(if (isTablet) 38.dp else 32.dp)
                                    .clip(RoundedCornerShape(if (isTablet) 12.dp else 10.dp))
                                    .background(roles.secondaryContainer),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Tune,
                                    contentDescription = null,
                                    tint = roles.onSecondaryContainer,
                                    modifier = Modifier.size(if (isTablet) 20.dp else 17.dp)
                                )
                            }
                            Column {
                                Text(
                                    text = "歌词显示设置",
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontWeight = FontWeight.ExtraBold,
                                        color = textPrimary,
                                        fontSize = if (isTablet) 19.5.sp else 17.sp
                                    )
                                )
                                Text(
                                    text = "实时预览流光色彩、字号与排版景深",
                                    color = textSecondary.copy(alpha = 0.72f),
                                    fontSize = if (isTablet) 12.5.sp else 11.sp
                                )
                            }
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(if (isTablet) 10.dp else 8.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(if (isTablet) 14.dp else 12.dp),
                                color = roles.secondaryContainer,
                                contentColor = roles.onSecondaryContainer,
                                modifier = Modifier.softCardClickable(shape = RoundedCornerShape(if (isTablet) 14.dp else 12.dp)) {
                                    onSetFontSize(24f)
                                    onSetTranslationScale(0.84f)
                                    onSetLineSpacing(14f)
                                    onSetAlignment(LyricAlignment.LEFT)
                                    onSetWordByWord(true)
                                    onSetBlurEnabled(true)
                                    onSetBlurIntensity(1.0f)
                                    onSetHighlightTheme(LyricHighlightTheme.DYNAMIC_COVER)
                                    onSetBackgroundDim(0.72f)
                                    onSetKeepScreenOn(true)
                                    onSetOffsetMs(0L)
                                    if (!BuildConfig.IS_CAR_FLAVOR) {
                                        ExternalLyricEcosystemBridge.setNotificationLiveLyricEnabled(context, true)
                                    }
                                }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(
                                        horizontal = if (isTablet) 14.dp else 11.dp,
                                        vertical = if (isTablet) 8.dp else 6.dp
                                    )
                                ) {
                                    Icon(
                                        Icons.Rounded.RestartAlt,
                                        contentDescription = null,
                                        tint = roles.onSecondaryContainer,
                                        modifier = Modifier.size(if (isTablet) 16.dp else 14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        "恢复默认",
                                        color = roles.onSecondaryContainer,
                                        fontSize = if (isTablet) 13.sp else 11.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1
                                    )
                                }
                            }

                            Surface(
                                shape = CircleShape,
                                color = palette.closeButtonBg,
                                modifier = Modifier
                                    .size(if (isTablet) 36.dp else 30.dp)
                                    .softClickable(onClick = requestDismiss)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "关闭",
                                        tint = palette.closeButtonTint,
                                        modifier = Modifier.size(if (isTablet) 19.dp else 16.dp)
                                    )
                                }
                            }
                        }
                    }

                    if (isLandscape) {
                        // 横屏模式：宽幅双栏现代玻璃布局，左栏与右栏等高均衡排布，彻底消除底部留白
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(if (isTablet) 16.dp else 14.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(
                                modifier = Modifier.weight(1.03f),
                                verticalArrangement = Arrangement.spacedBy(if (isTablet) 14.dp else 10.dp)
                            ) {
                                LyricThemeAndAlignCompactCard(
                                    highlightTheme = highlightTheme,
                                    alignment = alignment,
                                    offsetMs = offsetMs,
                                    bluetoothOffsetMs = bluetoothOffsetMs,
                                    isCarBluetoothOffset = isCarBluetoothOffset,
                                    dynamicAccentColor = themeAccent,
                                    cardBg = glassCardBg,
                                    sheetBg = glassPillBg,
                                    textPrimary = textPrimary,
                                    textSecondary = textSecondary,
                                    onSetHighlightTheme = onSetHighlightTheme,
                                    onSetAlignment = onSetAlignment,
                                    onSetOffsetMs = onSetOffsetMs
                                )
                                LyricTogglesGridCard(
                                    wordByWord = wordByWord,
                                    liveLyricEnabled = ecoState.notificationLiveLyricEnabled,
                                    showLiveLyricToggle = !BuildConfig.IS_CAR_FLAVOR,
                                    blurEnabled = blurEnabled,
                                    keepScreenOn = keepScreenOn,
                                    themeAccent = themeAccent,
                                    cardBg = glassCardBg,
                                    textPrimary = textPrimary,
                                    textSecondary = textSecondary,
                                    onSetWordByWord = onSetWordByWord,
                                    onSetLiveLyricEnabled = { enabled ->
                                        ExternalLyricEcosystemBridge.setNotificationLiveLyricEnabled(context, enabled)
                                    },
                                    onSetBlurEnabled = onSetBlurEnabled,
                                    onSetKeepScreenOn = onSetKeepScreenOn
                                )
                            }
                            Column(
                                modifier = Modifier.weight(0.97f),
                                verticalArrangement = Arrangement.spacedBy(if (isTablet) 14.dp else 10.dp)
                            ) {
                                LyricSlidersCompactCard(
                                    fontSize = fontSize,
                                    translationScale = translationScale,
                                    lineSpacing = lineSpacing,
                                    backgroundDim = backgroundDim,
                                    blurEnabled = blurEnabled,
                                    blurIntensity = blurIntensity,
                                    themeAccent = themeAccent,
                                    palette = palette,
                                    cardBg = glassCardBg,
                                    textPrimary = textPrimary,
                                    onSetFontSize = onSetFontSize,
                                    onSetTranslationScale = onSetTranslationScale,
                                    onSetLineSpacing = onSetLineSpacing,
                                    onSetBackgroundDim = onSetBackgroundDim,
                                    onSetBlurIntensity = onSetBlurIntensity
                                )
                            }
                        }
                    } else {
                        // 竖屏模式：现代三段式玻璃卡片面板
                        LyricThemeAndAlignCompactCard(
                            highlightTheme = highlightTheme,
                            alignment = alignment,
                            offsetMs = offsetMs,
                            bluetoothOffsetMs = bluetoothOffsetMs,
                            isCarBluetoothOffset = isCarBluetoothOffset,
                            dynamicAccentColor = themeAccent,
                            cardBg = glassCardBg,
                            sheetBg = glassPillBg,
                            textPrimary = textPrimary,
                            textSecondary = textSecondary,
                            onSetHighlightTheme = onSetHighlightTheme,
                            onSetAlignment = onSetAlignment,
                            onSetOffsetMs = onSetOffsetMs
                        )

                        LyricSlidersCompactCard(
                            fontSize = fontSize,
                            translationScale = translationScale,
                            lineSpacing = lineSpacing,
                            backgroundDim = backgroundDim,
                            blurEnabled = blurEnabled,
                            blurIntensity = blurIntensity,
                            themeAccent = themeAccent,
                            palette = palette,
                            cardBg = glassCardBg,
                            textPrimary = textPrimary,
                            onSetFontSize = onSetFontSize,
                            onSetTranslationScale = onSetTranslationScale,
                            onSetLineSpacing = onSetLineSpacing,
                            onSetBackgroundDim = onSetBackgroundDim,
                            onSetBlurIntensity = onSetBlurIntensity
                        )

                        LyricTogglesGridCard(
                            wordByWord = wordByWord,
                            liveLyricEnabled = ecoState.notificationLiveLyricEnabled,
                            showLiveLyricToggle = !BuildConfig.IS_CAR_FLAVOR,
                            blurEnabled = blurEnabled,
                            keepScreenOn = keepScreenOn,
                            themeAccent = themeAccent,
                            cardBg = glassCardBg,
                            textPrimary = textPrimary,
                            textSecondary = textSecondary,
                            onSetWordByWord = onSetWordByWord,
                            onSetLiveLyricEnabled = { enabled ->
                                ExternalLyricEcosystemBridge.setNotificationLiveLyricEnabled(context, enabled)
                            },
                            onSetBlurEnabled = onSetBlurEnabled,
                            onSetKeepScreenOn = onSetKeepScreenOn
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricThemeAndAlignCompactCard(
    highlightTheme: LyricHighlightTheme,
    alignment: LyricAlignment,
    offsetMs: Long,
    bluetoothOffsetMs: Long = 0L,
    isCarBluetoothOffset: Boolean = false,
    dynamicAccentColor: Color,
    cardBg: Color,
    sheetBg: Color,
    textPrimary: Color,
    textSecondary: Color,
    onSetHighlightTheme: (LyricHighlightTheme) -> Unit,
    onSetAlignment: (LyricAlignment) -> Unit,
    onSetOffsetMs: (Long) -> Unit
) {
    val roles = rememberCoverColorRoles(dynamicAccentColor)
    val goldRoles = rememberCoverColorRoles(VipGold)
    val isTablet = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current.isLargeScreenDevice
    Surface(
        shape = RoundedCornerShape(if (isTablet) 20.dp else 18.dp),
        color = cardBg,
        contentColor = textPrimary,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = if (isTablet) 18.dp else 13.dp,
                vertical = if (isTablet) 16.dp else 11.dp
            ),
            verticalArrangement = Arrangement.spacedBy(if (isTablet) 15.dp else 10.dp)
        ) {
            // 1. 流光配色胶囊矩阵（2行 × 3列等宽网格，彻底杜绝单行 6 项拥挤导致四字样式名称第 4 字被截断的问题）
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(if (isTablet) 8.dp else 6.5.dp)
            ) {
                val themeRows = remember { LyricHighlightTheme.entries.chunked(3) }
                themeRows.forEach { rowThemes ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(if (isTablet) 8.dp else 6.5.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        rowThemes.forEach { theme ->
                            val selected = highlightTheme == theme
                            val swatchColor = if (theme == LyricHighlightTheme.DYNAMIC_COVER) {
                                dynamicAccentColor
                            } else {
                                Color(theme.primaryHex)
                            }
                            val swatchRoles = rememberCoverColorRoles(swatchColor)
                            val chipShape = RoundedCornerShape(if (isTablet) 13.dp else 11.dp)
                            Surface(
                                shape = chipShape,
                                color = if (selected) swatchRoles.primaryContainer else sheetBg,
                                contentColor = textPrimary,
                                modifier = Modifier
                                    .weight(1f)
                                    .softCardClickable(shape = chipShape) {
                                        onSetHighlightTheme(theme)
                                    }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                    modifier = Modifier.padding(
                                        horizontal = if (isTablet) 10.dp else 8.dp,
                                        vertical = if (isTablet) 10.dp else 8.dp
                                    )
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(if (isTablet) 9.5.dp else 8.dp)
                                            .clip(CircleShape)
                                            .background(swatchRoles.primary)
                                    )
                                    Spacer(modifier = Modifier.width(if (isTablet) 7.dp else 6.dp))
                                    Text(
                                        text = theme.label,
                                        color = if (selected) swatchRoles.onPrimaryContainer else textPrimary,
                                        fontSize = if (isTablet) 13.sp else 12.sp,
                                        fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Visible
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 2. 歌词对齐方式独立行（左标签 + 右等宽分段胶囊，视野舒展不拥挤）
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "歌词对齐",
                    color = textPrimary,
                    fontSize = if (isTablet) 14.sp else 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false
                )
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(if (isTablet) 12.dp else 10.dp))
                        .background(sheetBg)
                        .padding(if (isTablet) 3.dp else 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (isTablet) 4.dp else 3.dp)
                ) {
                    LyricAlignment.entries.forEach { item ->
                        val selected = alignment == item
                        val segShape = RoundedCornerShape(if (isTablet) 10.dp else 8.dp)
                        Surface(
                            shape = segShape,
                            color = if (selected) roles.primaryContainer else Color.Transparent,
                            modifier = Modifier
                                .softCardClickable(shape = segShape) {
                                    onSetAlignment(item)
                                }
                        ) {
                            Text(
                                text = item.label,
                                color = if (selected) roles.onPrimaryContainer else textSecondary,
                                fontSize = if (isTablet) 13.sp else 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(
                                    horizontal = if (isTablet) 16.dp else 12.dp,
                                    vertical = if (isTablet) 7.dp else 5.dp
                                )
                            )
                        }
                    }
                }
            }

            // 3. 时长校准微调独立行（彻底杜绝横屏双栏下 +0.2s 被右侧边界截断问题，并与右栏滑块卡片高度对齐）
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .padding(end = 8.dp)
                ) {
                    Text(
                        text = "时长校准",
                        color = textPrimary,
                        fontSize = if (isTablet) 14.sp else 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false
                    )
                    if (bluetoothOffsetMs != 0L) {
                        val compLabel = if (isCarBluetoothOffset) "含车机补偿" else "含蓝牙补偿"
                        val compSign = if (bluetoothOffsetMs > 0L) "+" else ""
                        Text(
                            text = "$compLabel ${compSign}${bluetoothOffsetMs}ms",
                            color = roles.primary.copy(alpha = 0.85f),
                            fontSize = if (isTablet) 11.sp else 9.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(if (isTablet) 8.dp else 6.dp)
                ) {
                    val btnShape = RoundedCornerShape(if (isTablet) 11.dp else 9.dp)
                    Surface(
                        shape = btnShape,
                        color = sheetBg,
                        modifier = Modifier.softCardClickable(shape = btnShape) {
                            onSetOffsetMs(offsetMs - 200L)
                        }
                    ) {
                        Text(
                            text = "-0.2s",
                            color = textPrimary,
                            fontSize = if (isTablet) 13.sp else 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(
                                horizontal = if (isTablet) 14.dp else 10.dp,
                                vertical = if (isTablet) 7.5.dp else 5.5.dp
                            )
                        )
                    }
                    Surface(
                        shape = btnShape,
                        color = if (offsetMs != 0L) goldRoles.primaryContainer else roles.secondaryContainer,
                        modifier = Modifier.softCardClickable(shape = btnShape) {
                            onSetOffsetMs(0L)
                        }
                    ) {
                        Text(
                            text = if (offsetMs == 0L) "校准 0.0s" else String.format(Locale.getDefault(), "%+.1fs", offsetMs / 1000f),
                            color = if (offsetMs != 0L) goldRoles.onPrimaryContainer else roles.onSecondaryContainer,
                            fontSize = if (isTablet) 13.sp else 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(
                                horizontal = if (isTablet) 14.dp else 10.dp,
                                vertical = if (isTablet) 7.5.dp else 5.5.dp
                            )
                        )
                    }
                    Surface(
                        shape = btnShape,
                        color = sheetBg,
                        modifier = Modifier.softCardClickable(shape = btnShape) {
                            onSetOffsetMs(offsetMs + 200L)
                        }
                    ) {
                        Text(
                            text = "+0.2s",
                            color = textPrimary,
                            fontSize = if (isTablet) 13.sp else 11.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(
                                horizontal = if (isTablet) 14.dp else 10.dp,
                                vertical = if (isTablet) 7.5.dp else 5.5.dp
                            )
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricSlidersCompactCard(
    fontSize: Float,
    translationScale: Float,
    lineSpacing: Float,
    backgroundDim: Float,
    blurEnabled: Boolean,
    blurIntensity: Float,
    themeAccent: Color,
    palette: LyricSettingsSheetPalette,
    cardBg: Color,
    textPrimary: Color,
    onSetFontSize: (Float) -> Unit,
    onSetTranslationScale: (Float) -> Unit,
    onSetLineSpacing: (Float) -> Unit,
    onSetBackgroundDim: (Float) -> Unit,
    onSetBlurIntensity: (Float) -> Unit
) {
    val isTablet = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current.isLargeScreenDevice
    Surface(
        shape = RoundedCornerShape(if (isTablet) 20.dp else 18.dp),
        color = cardBg,
        contentColor = textPrimary,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = if (isTablet) 18.dp else 13.dp,
                vertical = if (isTablet) 15.dp else 10.dp
            ),
            verticalArrangement = Arrangement.spacedBy(if (isTablet) 7.dp else 3.dp)
        ) {
            CompactInlineSliderRow(
                label = "主词字号",
                valueText = "${fontSize.toInt()}sp",
                value = fontSize,
                valueRange = 18f..34f,
                steps = 7,
                accentColor = themeAccent,
                palette = palette,
                textPrimary = textPrimary,
                onValueChange = onSetFontSize
            )
            CompactInlineSliderRow(
                label = "译文比例",
                valueText = "${(translationScale * 100).roundToInt()}%",
                value = translationScale,
                valueRange = 0.65f..0.95f,
                steps = 0,
                accentColor = themeAccent,
                palette = palette,
                textPrimary = textPrimary,
                onValueChange = onSetTranslationScale
            )
            CompactInlineSliderRow(
                label = "行间距离",
                valueText = "${lineSpacing.toInt()}dp",
                value = lineSpacing,
                valueRange = 8f..24f,
                steps = 7,
                accentColor = themeAccent,
                palette = palette,
                textPrimary = textPrimary,
                onValueChange = onSetLineSpacing
            )
            CompactInlineSliderRow(
                label = "背景压暗",
                valueText = "${(backgroundDim * 100).toInt()}%",
                value = backgroundDim,
                valueRange = 0.40f..0.92f,
                steps = 0,
                accentColor = themeAccent,
                palette = palette,
                textPrimary = textPrimary,
                onValueChange = onSetBackgroundDim
            )
            if (blurEnabled) {
                CompactInlineSliderRow(
                    label = "景深强度",
                    valueText = String.format(Locale.getDefault(), "%.1fx", blurIntensity),
                    value = blurIntensity,
                    valueRange = 0.4f..1.8f,
                    steps = 0,
                    accentColor = themeAccent,
                    palette = palette,
                    textPrimary = textPrimary,
                    onValueChange = onSetBlurIntensity
                )
            }
        }
    }
}

@Composable
private fun CompactInlineSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    accentColor: Color,
    palette: LyricSettingsSheetPalette,
    textPrimary: Color,
    onValueChange: (Float) -> Unit
) {
    val roles = rememberCoverColorRoles(accentColor)
    val isTablet = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current.isLargeScreenDevice
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(if (isTablet) 46.dp else 34.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = textPrimary,
            fontSize = if (isTablet) 13.8.sp else 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.width(if (isTablet) 68.dp else 56.dp)
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            colors = SliderDefaults.colors(
                thumbColor = palette.sliderThumbColor,
                activeTrackColor = palette.sliderActiveTrackColor,
                inactiveTrackColor = palette.sliderInactiveTrackColor,
                activeTickColor = palette.sliderActiveTickColor,
                inactiveTickColor = palette.sliderInactiveTickColor
            ),
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = if (isTablet) 6.dp else 4.dp)
        )
        Box(
            modifier = Modifier
                .width(if (isTablet) 54.dp else 46.dp)
                .clip(RoundedCornerShape(if (isTablet) 8.dp else 6.dp))
                .background(roles.secondaryContainer)
                .padding(vertical = if (isTablet) 4.dp else 2.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = valueText,
                color = roles.onSecondaryContainer,
                fontSize = if (isTablet) 12.5.sp else 11.sp,
                fontWeight = FontWeight.ExtraBold,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun LyricTogglesGridCard(
    wordByWord: Boolean,
    liveLyricEnabled: Boolean,
    showLiveLyricToggle: Boolean,
    blurEnabled: Boolean,
    keepScreenOn: Boolean,
    themeAccent: Color,
    cardBg: Color,
    textPrimary: Color,
    textSecondary: Color,
    onSetWordByWord: (Boolean) -> Unit,
    onSetLiveLyricEnabled: (Boolean) -> Unit,
    onSetBlurEnabled: (Boolean) -> Unit,
    onSetKeepScreenOn: (Boolean) -> Unit
) {
    val isTablet = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current.isLargeScreenDevice
    val gapHorizontal = if (isTablet) 12.dp else 8.dp
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(if (isTablet) 10.dp else 8.dp)
    ) {
        if (showLiveLyricToggle) {
            // 第一行（2×2 上排）：逐字流光 + 实时歌词
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(gapHorizontal)
            ) {
                CompactTogglePillTile(
                    icon = Icons.Rounded.AutoAwesome,
                    title = "逐字流光",
                    subtitle = if (wordByWord) "KRC 逐字渐变" else "整行高亮省电",
                    checked = wordByWord,
                    accentColor = themeAccent,
                    cardBg = cardBg,
                    textPrimary = textPrimary,
                    textSecondary = textSecondary,
                    onToggle = { onSetWordByWord(!wordByWord) },
                    modifier = Modifier.weight(1f)
                )
                CompactTogglePillTile(
                    icon = Icons.Rounded.NotificationsActive,
                    title = "实时歌词",
                    subtitle = if (liveLyricEnabled) "锁屏/流体云同步" else "仅显示原歌名",
                    checked = liveLyricEnabled,
                    accentColor = themeAccent,
                    cardBg = cardBg,
                    textPrimary = textPrimary,
                    textSecondary = textSecondary,
                    onToggle = { onSetLiveLyricEnabled(!liveLyricEnabled) },
                    modifier = Modifier.weight(1f)
                )
            }
        } else {
            CompactTogglePillTile(
                icon = Icons.Rounded.AutoAwesome,
                title = "逐字流光歌词",
                subtitle = if (wordByWord) "开启 KRC 逐字渐变渲染" else "整行高亮模式（省电）",
                checked = wordByWord,
                accentColor = themeAccent,
                cardBg = cardBg,
                textPrimary = textPrimary,
                textSecondary = textSecondary,
                onToggle = { onSetWordByWord(!wordByWord) },
                modifier = Modifier.fillMaxWidth()
            )
        }
        // 第二行（2×2 下排）：阶梯景深虚化 + 播放页屏幕常亮
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(gapHorizontal)
        ) {
            CompactTogglePillTile(
                icon = Icons.Rounded.BlurOn,
                title = "阶梯景深虚化",
                subtitle = if (blurEnabled) "远端自然虚化" else "已关闭虚化",
                checked = blurEnabled,
                accentColor = themeAccent,
                cardBg = cardBg,
                textPrimary = textPrimary,
                textSecondary = textSecondary,
                onToggle = { onSetBlurEnabled(!blurEnabled) },
                modifier = Modifier.weight(1f)
            )
            CompactTogglePillTile(
                icon = Icons.Rounded.LightMode,
                title = "播放页屏幕常亮",
                subtitle = if (keepScreenOn) "封面/歌词/横屏不息屏" else "跟随系统息屏",
                checked = keepScreenOn,
                accentColor = themeAccent,
                cardBg = cardBg,
                textPrimary = textPrimary,
                textSecondary = textSecondary,
                onToggle = { onSetKeepScreenOn(!keepScreenOn) },
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun CompactTogglePillTile(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    accentColor: Color,
    cardBg: Color,
    textPrimary: Color,
    textSecondary: Color,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val roles = rememberCoverColorRoles(accentColor)
    val isTablet = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current.isLargeScreenDevice
    val tileShape = RoundedCornerShape(if (isTablet) 18.dp else 15.dp)
    Surface(
        shape = tileShape,
        color = if (checked) roles.primaryContainer else cardBg,
        modifier = modifier
            .softCardClickable(shape = tileShape, onClick = onToggle)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = if (isTablet) 14.dp else 10.dp,
                    vertical = if (isTablet) 14.dp else 9.dp
                ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(if (isTablet) 12.dp else 10.dp),
                color = if (checked) roles.primary.copy(alpha = 0.22f) else textPrimary.copy(alpha = 0.07f),
                modifier = Modifier.size(if (isTablet) 38.dp else 30.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = title,
                        tint = if (checked) roles.onPrimaryContainer else textSecondary,
                        modifier = Modifier.size(if (isTablet) 20.dp else 16.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(if (isTablet) 10.dp else 8.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = if (checked) roles.onPrimaryContainer else textPrimary,
                    fontSize = if (isTablet) 13.8.sp else 11.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                if (isTablet) {
                    Spacer(modifier = Modifier.height(2.dp))
                }
                Text(
                    text = subtitle,
                    color = if (checked) roles.onPrimaryContainerSubtle else textSecondary,
                    fontSize = if (isTablet) 11.8.sp else 10.sp,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .size(if (isTablet) 9.dp else 7.dp)
                    .clip(CircleShape)
                    .background(if (checked) roles.primary else textSecondary.copy(alpha = 0.25f))
            )
        }
    }
}
