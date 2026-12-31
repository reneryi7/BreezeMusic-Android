package com.concept.music.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.Song
import com.concept.music.ui.theme.ConceptAnimatedOverlaySheet
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.CoverColorRoles
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.isConceptDarkTheme
import com.concept.music.ui.theme.rememberCoverColorRoles
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.theme.toCoverColorRoles
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel

private val ARTIST_MULTI_SPLIT_REGEX = Regex("\\s*(?:、|/|&|，|,|\\b(?:[fF]eat|[fF]t)\\b\\.?)\\s*")

@Immutable
internal data class QualitySelectDialogPalette(
    val panelTopColor: Color,
    val panelMidColor: Color,
    val panelBottomColor: Color,
    val shadowColor: Color,
    val headerIconBg: Color,
    val headerIconTint: Color,
    val closeButtonBg: Color,
    val closeButtonTint: Color,
    val selectedRowBg: Color,
    val selectedRadioColor: Color,
    val unselectedRadioColor: Color,
    val selectedTitleColor: Color,
    val selectedDescColor: Color,
    val cancelButtonTextColor: Color
)

internal fun resolveQualitySelectDialogPalette(
    isDark: Boolean,
    baseBg: Color,
    onSurfaceVariantColor: Color,
    primaryRoles: CoverColorRoles,
    secondaryRoles: CoverColorRoles
): QualitySelectDialogPalette {
    val panelTopColor = if (isDark) {
        primaryRoles.primaryContainer.copy(alpha = 0.56f).compositeOver(baseBg)
    } else {
        primaryRoles.primaryContainer.copy(alpha = 0.72f).compositeOver(baseBg)
    }
    val panelMidColor = if (isDark) {
        secondaryRoles.primaryContainer.copy(alpha = 0.22f).compositeOver(baseBg)
    } else {
        secondaryRoles.primaryContainer.copy(alpha = 0.28f).compositeOver(baseBg)
    }
    return QualitySelectDialogPalette(
        panelTopColor = panelTopColor,
        panelMidColor = panelMidColor,
        panelBottomColor = baseBg,
        shadowColor = if (isDark) Color.Black else primaryRoles.palette.tone30.copy(alpha = 0.22f),
        headerIconBg = primaryRoles.secondaryContainer,
        headerIconTint = primaryRoles.onSecondaryContainer,
        closeButtonBg = if (isDark) Color.White.copy(alpha = 0.08f) else primaryRoles.secondaryContainer.copy(alpha = 0.62f),
        closeButtonTint = if (isDark) onSurfaceVariantColor else primaryRoles.onSecondaryContainer,
        selectedRowBg = primaryRoles.primaryContainer,
        selectedRadioColor = primaryRoles.onPrimaryContainer,
        unselectedRadioColor = onSurfaceVariantColor.copy(alpha = 0.78f),
        selectedTitleColor = primaryRoles.onPrimaryContainer,
        selectedDescColor = primaryRoles.onPrimaryContainerSubtle,
        cancelButtonTextColor = primaryRoles.primary
    )
}

internal fun resolveQualitySelectDialogPaletteFromSeeds(
    isDark: Boolean,
    accentColor: Color = ConceptPrimary,
    secondaryAccentColor: Color = ConceptCyanAccent,
    baseBg: Color = if (isDark) Color(0xFF111826) else Color(0xFFF8FBFF),
    onSurfaceVariantColor: Color = if (isDark) Color(0xFF94A3B8) else Color(0xFF526580)
): QualitySelectDialogPalette {
    val primaryRoles = accentColor.toCoverColorRoles(isDark = isDark, baseSurface = baseBg)
    val secondaryRoles = secondaryAccentColor.toCoverColorRoles(isDark = isDark, baseSurface = baseBg)
    return resolveQualitySelectDialogPalette(
        isDark = isDark,
        baseBg = baseBg,
        onSurfaceVariantColor = onSurfaceVariantColor,
        primaryRoles = primaryRoles,
        secondaryRoles = secondaryRoles
    )
}

@Composable
internal fun QualitySelectDialog(
    availableQualities: List<AudioQuality>,
    currentQualityLabel: String,
    accentColor: Color = ConceptPrimary,
    secondaryAccentColor: Color = ConceptCyanAccent,
    onDismiss: () -> Unit,
    onSelectQuality: (AudioQuality) -> Unit,
    onDismissStart: () -> Unit = {},
    externalScrimManaged: Boolean = false
) {
    val context = LocalContext.current
    val validQualities = availableQualities.ifEmpty { listOf(AudioQuality.STANDARD) }
    val configuration = LocalConfiguration.current
    val maxDialogHeight = (configuration.screenHeightDp.dp * 0.88f).coerceAtLeast(240.dp)
    val isDark = isConceptDarkTheme()
    val baseSheetBg = conceptSheetContainerColor()
    val textPrimary = MaterialTheme.colorScheme.onSurface
    val textSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryRoles = rememberCoverColorRoles(accentColor)
    val secondaryRoles = rememberCoverColorRoles(secondaryAccentColor)
    val palette = remember(isDark, baseSheetBg, textSecondary, primaryRoles, secondaryRoles) {
        resolveQualitySelectDialogPalette(
            isDark = isDark,
            baseBg = baseSheetBg,
            onSurfaceVariantColor = textSecondary,
            primaryRoles = primaryRoles,
            secondaryRoles = secondaryRoles
        )
    }
    val panelBrush = remember(palette) {
        Brush.verticalGradient(
            colors = listOf(palette.panelTopColor, palette.panelMidColor, palette.panelBottomColor)
        )
    }
    val panelShape = RoundedCornerShape(26.dp)

    ConceptAnimatedOverlaySheet(
        onDismiss = onDismiss,
        onDismissStart = onDismissStart,
        isLandscape = true,
        scrimAlpha = if (isDark) 0.56f else 0.52f,
        zIndex = 90f,
        externalScrimManaged = externalScrimManaged,
        useSoftLeadingEntrance = true
    ) {
        Box(
            modifier = Modifier
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 12.dp)
                .widthIn(max = 400.dp)
                .fillMaxWidth()
                .wrapContentHeight()
                .heightIn(max = maxDialogHeight)
                .conceptSoftPopupShadow(
                    cornerRadius = 26.dp,
                    isDark = isDark,
                    ambientAlphaMultiplier = if (isDark) 1.0f else 0.88f,
                    preferFastGpuLayerShadow = true,
                    progressProvider = shadowProgressProvider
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
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 22.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .sheetStaggeredSection(order = 0, offsetYDp = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .sheetHeaderIconBloom(rotateFromDeg = -10f, scaleFrom = 0.78f, offsetYDp = 4.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(palette.headerIconBg),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.HighQuality,
                                    contentDescription = null,
                                    tint = palette.headerIconTint,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            val isEnQ = com.concept.music.util.LocalIsEnglishUi.current
                            Text(
                                text = if (isEnQ) "Audio Quality" else "选择音质档位",
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 17.sp,
                                color = textPrimary
                            )
                        }
                        Surface(
                            shape = CircleShape,
                            color = palette.closeButtonBg,
                            modifier = Modifier
                                .size(32.dp)
                                .softClickable(onClick = requestDismiss)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "关闭",
                                    tint = palette.closeButtonTint,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }

                    val isEnQOpt = com.concept.music.util.LocalIsEnglishUi.current
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        validQualities.forEachIndexed { idx, quality ->
                            val qLabel = if (isEnQOpt) {
                                when (quality) {
                                    AudioQuality.HI_RES -> "Hi-Res"
                                    AudioQuality.LOSSLESS -> "Lossless (FLAC)"
                                    AudioQuality.HIGH -> "High (320kbps)"
                                    AudioQuality.STANDARD -> "Standard (128kbps)"
                                }
                            } else quality.label
                            val desc = if (isEnQOpt) {
                                when (quality) {
                                    AudioQuality.HI_RES -> "24-bit Hi-Res Audio"
                                    AudioQuality.LOSSLESS -> "16-bit Lossless FLAC"
                                    AudioQuality.HIGH -> "320 kbps High Quality"
                                    AudioQuality.STANDARD -> "128 kbps Standard"
                                }
                            } else {
                                when (quality) {
                                    AudioQuality.HI_RES -> "Hi-Res (24bit 高解析度无损)"
                                    AudioQuality.LOSSLESS -> "SQ 无损 (16bit FLAC)"
                                    AudioQuality.HIGH -> "HQ 高品 (320kbps)"
                                    AudioQuality.STANDARD -> "标准 (128kbps)"
                                }
                            }
                            val isSelected = currentQualityLabel.contains(quality.label.take(2))
                            val rowBgColorState = animateColorAsState(
                                targetValue = if (isSelected) palette.selectedRowBg else Color.Transparent,
                                animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                                label = "qualityRowBg_${quality.name}"
                            )
                            val onSelect = {
                                onSelectQuality(quality)
                                Toast.makeText(context, if (isEnQOpt) "Quality: $qLabel" else "已切换音质：${quality.label}", Toast.LENGTH_SHORT).show()
                                requestDismiss()
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .sheetStaggeredSection(
                                        order = 1 + idx.coerceAtMost(3),
                                        step = 0.055f,
                                        offsetYDp = 10.dp
                                    )
                                    .clip(RoundedCornerShape(14.dp))
                                    .drawBehind { drawRect(color = rowBgColorState.value) }
                                    .softClickable { onSelect() }
                                    .padding(vertical = 8.dp, horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = { onSelect() },
                                    colors = RadioButtonDefaults.colors(
                                        selectedColor = palette.selectedRadioColor,
                                        unselectedColor = palette.unselectedRadioColor
                                    )
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = qLabel,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            fontWeight = FontWeight.Bold,
                                            color = if (isSelected) palette.selectedTitleColor else textPrimary
                                        )
                                    )
                                    Text(
                                        text = desc,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = if (isSelected) palette.selectedDescColor else textSecondary,
                                            fontSize = 11.sp
                                        )
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .sheetStaggeredSection(order = 4, step = 0.055f, offsetYDp = 8.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = requestDismiss,
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = palette.cancelButtonTextColor
                            )
                        ) {
                            Text(if (isEnQOpt) "Cancel" else "取消", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

@Immutable
internal data class SleepTimerDialogPalette(
    val panelTopColor: Color,
    val panelMidColor: Color,
    val panelBottomColor: Color,
    val headerIconBg: Color,
    val headerIconTint: Color,
    val closeButtonBg: Color,
    val closeButtonTint: Color,
    val statusBannerBg: Color,
    val statusBannerText: Color,
    val selectedChipBg: Color,
    val selectedChipText: Color,
    val unselectedChipBg: Color,
    val unselectedChipText: Color,
    val switchCheckedThumb: Color,
    val switchCheckedTrack: Color,
    val switchUncheckedThumb: Color,
    val switchUncheckedTrack: Color,
    val switchUncheckedBorder: Color,
    val cancelTimerTextColor: Color,
    val doneButtonTextColor: Color
)

internal fun resolveSleepTimerDialogPalette(
    isDark: Boolean,
    baseBg: Color,
    onSurfaceColor: Color,
    onSurfaceVariantColor: Color,
    primaryRoles: CoverColorRoles,
    secondaryRoles: CoverColorRoles
): SleepTimerDialogPalette {
    val panelTopColor = primaryRoles.primaryContainer
        .copy(alpha = if (isDark) 0.56f else 0.72f)
        .compositeOver(baseBg)
    val panelMidColor = secondaryRoles.primaryContainer
        .copy(alpha = if (isDark) 0.22f else 0.28f)
        .compositeOver(baseBg)
    val chipSurface = if (isDark) {
        Color.White.copy(alpha = 0.06f)
            .compositeOver(primaryRoles.secondaryContainer.copy(alpha = 0.24f).compositeOver(baseBg))
    } else {
        primaryRoles.primaryContainer.copy(alpha = 0.34f).compositeOver(baseBg)
    }
    val uncheckedTrack = if (isDark) {
        Color.White.copy(alpha = 0.10f).compositeOver(chipSurface)
    } else {
        primaryRoles.secondaryContainer.copy(alpha = 0.56f).compositeOver(baseBg)
    }
    return SleepTimerDialogPalette(
        panelTopColor = panelTopColor,
        panelMidColor = panelMidColor,
        panelBottomColor = baseBg,
        headerIconBg = primaryRoles.secondaryContainer,
        headerIconTint = primaryRoles.onSecondaryContainer,
        closeButtonBg = if (isDark) {
            Color.White.copy(alpha = 0.08f).compositeOver(panelTopColor)
        } else {
            primaryRoles.secondaryContainer.copy(alpha = 0.62f).compositeOver(panelTopColor)
        },
        closeButtonTint = if (isDark) onSurfaceVariantColor else primaryRoles.onSecondaryContainer,
        statusBannerBg = primaryRoles.primaryContainer,
        statusBannerText = primaryRoles.onPrimaryContainer,
        selectedChipBg = primaryRoles.primaryContainer,
        selectedChipText = primaryRoles.onPrimaryContainer,
        unselectedChipBg = chipSurface,
        unselectedChipText = onSurfaceColor,
        switchCheckedThumb = primaryRoles.onPrimary,
        switchCheckedTrack = primaryRoles.primary,
        switchUncheckedThumb = onSurfaceVariantColor,
        switchUncheckedTrack = uncheckedTrack,
        switchUncheckedBorder = onSurfaceVariantColor.copy(alpha = if (isDark) 0.36f else 0.30f),
        cancelTimerTextColor = if (isDark) Color(0xFFFF8A80) else Color(0xFFC62828),
        doneButtonTextColor = primaryRoles.primary
    )
}

internal fun resolveSleepTimerDialogPaletteFromSeeds(
    isDark: Boolean,
    accentColor: Color = ConceptPrimary,
    secondaryAccentColor: Color = ConceptCyanAccent,
    baseBg: Color = if (isDark) Color(0xFF111826) else Color(0xFFF8FBFF),
    onSurfaceColor: Color = if (isDark) Color(0xFFEEF3FA) else Color(0xFF0F1D33),
    onSurfaceVariantColor: Color = if (isDark) Color(0xFF94A3B8) else Color(0xFF526580)
): SleepTimerDialogPalette {
    val primaryRoles = accentColor.toCoverColorRoles(isDark = isDark, baseSurface = baseBg)
    val secondaryRoles = secondaryAccentColor.toCoverColorRoles(isDark = isDark, baseSurface = baseBg)
    return resolveSleepTimerDialogPalette(
        isDark = isDark,
        baseBg = baseBg,
        onSurfaceColor = onSurfaceColor,
        onSurfaceVariantColor = onSurfaceVariantColor,
        primaryRoles = primaryRoles,
        secondaryRoles = secondaryRoles
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SleepTimerDialog(
    remainingSec: Long,
    stopAfterCurrentSong: Boolean,
    pendingStopAtTrackEnd: Boolean,
    selectedPresetMinutes: Int = 0,
    exitAppOnFinish: Boolean = false,
    accentColor: Color = ConceptPrimary,
    secondaryAccentColor: Color = ConceptCyanAccent,
    onToggleStopAfterSongPref: (Boolean) -> Unit,
    onToggleExitAppOnFinishPref: (Boolean) -> Unit = {},
    onSetTimer: (minutes: Int, stopAfterCurrentSong: Boolean) -> Unit,
    onCancelTimer: () -> Unit,
    onDismiss: () -> Unit,
    onDismissStart: () -> Unit = {},
    externalScrimManaged: Boolean = false
) {
    val context = LocalContext.current
    var stopAfterSong by remember(stopAfterCurrentSong) { mutableStateOf(stopAfterCurrentSong) }
    var exitApp by remember(exitAppOnFinish) { mutableStateOf(exitAppOnFinish) }
    val presets = listOf(15, 30, 45, 60, 90)
    val isTimerRunning = remainingSec > 0L || pendingStopAtTrackEnd
    val configuration = LocalConfiguration.current
    val maxDialogHeight = (configuration.screenHeightDp.dp * 0.88f).coerceAtLeast(240.dp)
    val isDark = isConceptDarkTheme()
    val baseSheetBg = conceptSheetContainerColor()
    val textPrimary = MaterialTheme.colorScheme.onSurface
    val textSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryRoles = rememberCoverColorRoles(accentColor)
    val secondaryRoles = rememberCoverColorRoles(secondaryAccentColor)
    val palette = remember(isDark, baseSheetBg, textPrimary, textSecondary, primaryRoles, secondaryRoles) {
        resolveSleepTimerDialogPalette(
            isDark = isDark,
            baseBg = baseSheetBg,
            onSurfaceColor = textPrimary,
            onSurfaceVariantColor = textSecondary,
            primaryRoles = primaryRoles,
            secondaryRoles = secondaryRoles
        )
    }
    val panelBrush = remember(palette) {
        Brush.verticalGradient(
            colors = listOf(palette.panelTopColor, palette.panelMidColor, palette.panelBottomColor)
        )
    }
    val panelShape = RoundedCornerShape(26.dp)

    ConceptAnimatedOverlaySheet(
        onDismiss = onDismiss,
        onDismissStart = onDismissStart,
        isLandscape = true,
        scrimAlpha = if (isDark) 0.56f else 0.52f,
        zIndex = 90f,
        externalScrimManaged = externalScrimManaged,
        useSoftLeadingEntrance = true
    ) {
        Box(
            modifier = Modifier
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 12.dp)
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .wrapContentHeight()
                .heightIn(max = maxDialogHeight)
                .conceptSoftPopupShadow(
                    cornerRadius = 26.dp,
                    isDark = isDark,
                    ambientAlphaMultiplier = if (isDark) 1.0f else 0.88f,
                    preferFastGpuLayerShadow = true,
                    progressProvider = shadowProgressProvider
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
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 22.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .sheetStaggeredSection(order = 0, offsetYDp = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .sheetHeaderIconBloom(rotateFromDeg = -20f, scaleFrom = 0.76f, offsetYDp = 4.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(palette.headerIconBg),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Bedtime,
                                    contentDescription = null,
                                    tint = palette.headerIconTint,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            val isEnSleep = com.concept.music.util.LocalIsEnglishUi.current
                            Text(
                                text = if (isEnSleep) "Sleep Timer" else "睡眠定时",
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 17.sp,
                                color = textPrimary
                            )
                        }
                        Surface(
                            shape = CircleShape,
                            color = palette.closeButtonBg,
                            modifier = Modifier
                                .size(32.dp)
                                .softClickable(onClick = requestDismiss)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "关闭",
                                    tint = palette.closeButtonTint,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }

                    val isEnSleepBody = com.concept.music.util.LocalIsEnglishUi.current
                    if (isTimerRunning) {
                        Surface(
                            color = palette.statusBannerBg,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .sheetStaggeredSection(order = 1, offsetYDp = 10.dp)
                        ) {
                            val statusText = if (isEnSleepBody) {
                                val actionSuffix = if (exitApp) " & close app" else ""
                                if (remainingSec > 0L) {
                                    "${formatDialogDuration(remainingSec * 1000L)} remaining" +
                                        when {
                                            stopAfterSong -> " (after track$actionSuffix)"
                                            exitApp -> " (exit app)"
                                            else -> ""
                                        }
                                } else {
                                    if (exitApp) "Exits app after current track" else "Stops after current track"
                                }
                            } else {
                                if (remainingSec > 0L) {
                                    "剩余 ${formatDialogDuration(remainingSec * 1000L)}" +
                                        when {
                                            stopAfterSong && exitApp -> "（播完当前曲目后退出应用）"
                                            stopAfterSong -> "（播完当前曲目后停止）"
                                            exitApp -> "（到点后退出并关闭应用）"
                                            else -> ""
                                        }
                                } else {
                                    if (exitApp) "将在当前曲目播完后退出并关闭应用" else "将在当前曲目播完后停止"
                                }
                            }
                            Text(
                                text = statusText,
                                color = palette.statusBannerText,
                                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                            )
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .sheetStaggeredSection(order = 1, offsetYDp = 11.dp)
                    ) {
                        presets.forEach { mins ->
                            val isPresetSelected = remainingSec > 0L && selectedPresetMinutes == mins
                            val presetBgState = animateColorAsState(
                                targetValue = if (isPresetSelected) palette.selectedChipBg else palette.unselectedChipBg,
                                animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                                label = "sleepPresetBg_$mins"
                            )
                            Box(
                                modifier = Modifier
                                    .softCardClickable(shape = RoundedCornerShape(12.dp)) {
                                        onSetTimer(mins, stopAfterSong)
                                        Toast.makeText(
                                            context,
                                            if (isEnSleepBody) {
                                                if (exitApp) "Sleep timer: $mins min (exit app)" else "Sleep timer: $mins min"
                                            } else {
                                                if (exitApp) "已设置 $mins 分钟后停止并关闭应用" else "已设置 $mins 分钟后停止"
                                            },
                                            Toast.LENGTH_SHORT
                                        ).show()
                                        requestDismiss()
                                    }
                                    .clip(RoundedCornerShape(12.dp))
                                    .drawBehind { drawRect(color = presetBgState.value) }
                            ) {
                                Text(
                                    text = if (isEnSleepBody) "$mins min" else "${mins}分钟",
                                    fontSize = 12.sp,
                                    fontWeight = if (isPresetSelected) FontWeight.ExtraBold else FontWeight.SemiBold,
                                    color = if (isPresetSelected) palette.selectedChipText else palette.unselectedChipText,
                                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp)
                                )
                            }
                        }
                        val stopEndSelected = pendingStopAtTrackEnd && remainingSec == 0L
                        val stopEndChipBgState = animateColorAsState(
                            targetValue = if (stopEndSelected) palette.selectedChipBg else palette.unselectedChipBg,
                            animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                            label = "sleepStopEndChipBg"
                        )
                        Box(
                            modifier = Modifier
                                .softCardClickable(shape = RoundedCornerShape(12.dp)) {
                                    onSetTimer(0, true)
                                    Toast.makeText(
                                        context,
                                        if (isEnSleepBody) {
                                            if (exitApp) "Exits app after current track" else "Stops after current track"
                                        } else {
                                            if (exitApp) "将在当前歌曲播完后退出并关闭应用" else "将在当前歌曲播完后停止"
                                        },
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    requestDismiss()
                                }
                                .clip(RoundedCornerShape(12.dp))
                                .drawBehind { drawRect(color = stopEndChipBgState.value) }
                        ) {
                            Text(
                                text = if (isEnSleepBody) "End of track" else "播完本首",
                                fontSize = 12.sp,
                                fontWeight = if (stopEndSelected) FontWeight.ExtraBold else FontWeight.SemiBold,
                                color = if (stopEndSelected) palette.selectedChipText else palette.unselectedChipText,
                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .sheetStaggeredSection(order = 2, offsetYDp = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isEnSleepBody) "Finish current track" else "播完当前歌曲再停",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    color = textPrimary
                                )
                            )
                            if (!isEnSleepBody) {
                                Text(
                                    text = "到点后等待当前歌曲自然结束",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = textSecondary,
                                    fontSize = 11.sp
                                )
                            }
                        }
                        Switch(
                            checked = stopAfterSong,
                            onCheckedChange = {
                                stopAfterSong = it
                                onToggleStopAfterSongPref(it)
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = palette.switchCheckedThumb,
                                checkedTrackColor = palette.switchCheckedTrack,
                                uncheckedThumbColor = palette.switchUncheckedThumb,
                                uncheckedTrackColor = palette.switchUncheckedTrack,
                                uncheckedBorderColor = palette.switchUncheckedBorder
                            )
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .sheetStaggeredSection(order = 3, offsetYDp = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Text(
                                text = if (isEnSleepBody) "Exit & close app when done" else "播完退出并关闭应用",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    color = textPrimary
                                )
                            )
                            if (!isEnSleepBody) {
                                Text(
                                    text = "定时结束后自动停止播放并关闭应用",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = textSecondary,
                                    fontSize = 11.sp
                                )
                            }
                        }
                        Switch(
                            checked = exitApp,
                            onCheckedChange = {
                                exitApp = it
                                onToggleExitAppOnFinishPref(it)
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = palette.switchCheckedThumb,
                                checkedTrackColor = palette.switchCheckedTrack,
                                uncheckedThumbColor = palette.switchUncheckedThumb,
                                uncheckedTrackColor = palette.switchUncheckedTrack,
                                uncheckedBorderColor = palette.switchUncheckedBorder
                            )
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .sheetStaggeredSection(order = 4, offsetYDp = 9.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isTimerRunning) {
                            TextButton(
                                onClick = {
                                    onCancelTimer()
                                    Toast.makeText(context, if (isEnSleepBody) "Sleep timer off" else "已关闭睡眠定时", Toast.LENGTH_SHORT).show()
                                    requestDismiss()
                                },
                                colors = ButtonDefaults.textButtonColors(
                                    contentColor = palette.cancelTimerTextColor
                                )
                            ) {
                                Text(if (isEnSleepBody) "Turn Off" else "关闭定时", fontWeight = FontWeight.SemiBold)
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        TextButton(
                            onClick = requestDismiss,
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = palette.doneButtonTextColor
                            )
                        ) {
                            Text(if (isEnSleepBody) "Done" else "完成", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Immutable
internal data class SpeedPitchDialogPalette(
    val panelTopColor: Color,
    val panelMidColor: Color,
    val panelBottomColor: Color,
    val headerIconBg: Color,
    val headerIconTint: Color,
    val closeButtonBg: Color,
    val closeButtonTint: Color,
    val valueBadgeBg: Color,
    val valueBadgeText: Color,
    val disabledValueBadgeBg: Color,
    val disabledValueBadgeText: Color,
    val sliderThumbColor: Color,
    val sliderActiveTrackColor: Color,
    val sliderInactiveTrackColor: Color,
    val sliderActiveTickColor: Color,
    val sliderInactiveTickColor: Color,
    val selectedChipBg: Color,
    val selectedChipText: Color,
    val unselectedChipBg: Color,
    val unselectedChipText: Color,
    val switchCheckedThumb: Color,
    val switchCheckedTrack: Color,
    val switchUncheckedThumb: Color,
    val switchUncheckedTrack: Color,
    val switchUncheckedBorder: Color,
    val resetButtonTextColor: Color,
    val doneButtonTextColor: Color
)

internal fun resolveSpeedPitchDialogPalette(
    isDark: Boolean,
    baseBg: Color,
    onSurfaceVariantColor: Color,
    primaryRoles: CoverColorRoles,
    secondaryRoles: CoverColorRoles
): SpeedPitchDialogPalette {
    val panelTopColor = primaryRoles.primaryContainer
        .copy(alpha = if (isDark) 0.56f else 0.72f)
        .compositeOver(baseBg)
    val panelMidColor = secondaryRoles.primaryContainer
        .copy(alpha = if (isDark) 0.22f else 0.28f)
        .compositeOver(baseBg)
    val chipSurface = if (isDark) {
        Color.White.copy(alpha = 0.06f)
            .compositeOver(primaryRoles.secondaryContainer.copy(alpha = 0.24f).compositeOver(baseBg))
    } else {
        primaryRoles.primaryContainer.copy(alpha = 0.34f).compositeOver(baseBg)
    }
    val sliderInactiveTrack = primaryRoles.primaryContainer
        .copy(alpha = if (isDark) 0.46f else 0.56f)
        .compositeOver(baseBg)
    val uncheckedTrack = if (isDark) {
        Color.White.copy(alpha = 0.10f).compositeOver(chipSurface)
    } else {
        primaryRoles.secondaryContainer.copy(alpha = 0.56f).compositeOver(baseBg)
    }
    return SpeedPitchDialogPalette(
        panelTopColor = panelTopColor,
        panelMidColor = panelMidColor,
        panelBottomColor = baseBg,
        headerIconBg = primaryRoles.secondaryContainer,
        headerIconTint = primaryRoles.onSecondaryContainer,
        closeButtonBg = if (isDark) {
            Color.White.copy(alpha = 0.08f).compositeOver(panelTopColor)
        } else {
            primaryRoles.secondaryContainer.copy(alpha = 0.62f).compositeOver(panelTopColor)
        },
        closeButtonTint = if (isDark) onSurfaceVariantColor else primaryRoles.onSecondaryContainer,
        valueBadgeBg = primaryRoles.secondaryContainer,
        valueBadgeText = primaryRoles.onSecondaryContainer,
        disabledValueBadgeBg = chipSurface,
        disabledValueBadgeText = onSurfaceVariantColor,
        sliderThumbColor = primaryRoles.primary,
        sliderActiveTrackColor = primaryRoles.primary,
        sliderInactiveTrackColor = sliderInactiveTrack,
        sliderActiveTickColor = primaryRoles.onPrimary.copy(alpha = 0.55f),
        sliderInactiveTickColor = primaryRoles.primary.copy(alpha = if (isDark) 0.36f else 0.30f),
        selectedChipBg = primaryRoles.primaryContainer,
        selectedChipText = primaryRoles.onPrimaryContainer,
        unselectedChipBg = chipSurface,
        unselectedChipText = onSurfaceVariantColor,
        switchCheckedThumb = primaryRoles.onPrimary,
        switchCheckedTrack = primaryRoles.primary,
        switchUncheckedThumb = onSurfaceVariantColor,
        switchUncheckedTrack = uncheckedTrack,
        switchUncheckedBorder = onSurfaceVariantColor.copy(alpha = if (isDark) 0.36f else 0.30f),
        resetButtonTextColor = onSurfaceVariantColor,
        doneButtonTextColor = primaryRoles.primary
    )
}

internal fun resolveSpeedPitchDialogPaletteFromSeeds(
    isDark: Boolean,
    accentColor: Color = ConceptPrimary,
    secondaryAccentColor: Color = ConceptCyanAccent,
    baseBg: Color = if (isDark) Color(0xFF111826) else Color(0xFFF8FBFF),
    onSurfaceVariantColor: Color = if (isDark) Color(0xFF94A3B8) else Color(0xFF526580)
): SpeedPitchDialogPalette {
    val primaryRoles = accentColor.toCoverColorRoles(isDark = isDark, baseSurface = baseBg)
    val secondaryRoles = secondaryAccentColor.toCoverColorRoles(isDark = isDark, baseSurface = baseBg)
    return resolveSpeedPitchDialogPalette(
        isDark = isDark,
        baseBg = baseBg,
        onSurfaceVariantColor = onSurfaceVariantColor,
        primaryRoles = primaryRoles,
        secondaryRoles = secondaryRoles
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SpeedPitchDialog(
    speed: Float,
    pitch: Float,
    linkPitchToSpeed: Boolean,
    accentColor: Color = ConceptPrimary,
    secondaryAccentColor: Color = ConceptCyanAccent,
    onSetSpeed: (Float) -> Unit,
    onSetPitch: (Float) -> Unit,
    onSetLinkPitch: (Boolean) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
    onDismissStart: () -> Unit = {},
    externalScrimManaged: Boolean = false
) {
    val configuration = LocalConfiguration.current
    val maxDialogHeight = (configuration.screenHeightDp.dp * 0.88f).coerceAtLeast(240.dp)
    val speedPresets = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
    val isDark = isConceptDarkTheme()
    val baseSheetBg = conceptSheetContainerColor()
    val textPrimary = MaterialTheme.colorScheme.onSurface
    val textSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val primaryRoles = rememberCoverColorRoles(accentColor)
    val secondaryRoles = rememberCoverColorRoles(secondaryAccentColor)
    val palette = remember(isDark, baseSheetBg, textSecondary, primaryRoles, secondaryRoles) {
        resolveSpeedPitchDialogPalette(
            isDark = isDark,
            baseBg = baseSheetBg,
            onSurfaceVariantColor = textSecondary,
            primaryRoles = primaryRoles,
            secondaryRoles = secondaryRoles
        )
    }
    val panelBrush = remember(palette) {
        Brush.verticalGradient(
            colors = listOf(palette.panelTopColor, palette.panelMidColor, palette.panelBottomColor)
        )
    }
    val panelShape = RoundedCornerShape(26.dp)
    val sliderColors = SliderDefaults.colors(
        thumbColor = palette.sliderThumbColor,
        activeTrackColor = palette.sliderActiveTrackColor,
        inactiveTrackColor = palette.sliderInactiveTrackColor,
        activeTickColor = palette.sliderActiveTickColor,
        inactiveTickColor = palette.sliderInactiveTickColor,
        disabledThumbColor = textSecondary.copy(alpha = 0.45f),
        disabledActiveTrackColor = textSecondary.copy(alpha = 0.34f),
        disabledInactiveTrackColor = palette.sliderInactiveTrackColor.copy(alpha = 0.65f),
        disabledActiveTickColor = Color.Transparent,
        disabledInactiveTickColor = Color.Transparent
    )

    ConceptAnimatedOverlaySheet(
        onDismiss = onDismiss,
        onDismissStart = onDismissStart,
        isLandscape = true,
        scrimAlpha = if (isDark) 0.56f else 0.52f,
        zIndex = 90f,
        externalScrimManaged = externalScrimManaged,
        useSoftLeadingEntrance = true
    ) {
        Box(
            modifier = Modifier
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 12.dp)
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .wrapContentHeight()
                .heightIn(max = maxDialogHeight)
                .conceptSoftPopupShadow(
                    cornerRadius = 26.dp,
                    isDark = isDark,
                    ambientAlphaMultiplier = if (isDark) 1.0f else 0.88f,
                    preferFastGpuLayerShadow = true,
                    progressProvider = shadowProgressProvider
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
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 22.dp, vertical = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .sheetStaggeredSection(order = 0, offsetYDp = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .sheetHeaderIconBloom(rotateFromDeg = -18f, scaleFrom = 0.78f, offsetYDp = 4.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(palette.headerIconBg),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Speed,
                                    contentDescription = null,
                                    tint = palette.headerIconTint,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            val isEnSp = com.concept.music.util.LocalIsEnglishUi.current
                            Text(
                                text = if (isEnSp) "Speed & Pitch" else "倍速与变调",
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 17.sp,
                                color = textPrimary
                            )
                        }
                        Surface(
                            shape = CircleShape,
                            color = palette.closeButtonBg,
                            modifier = Modifier
                                .size(32.dp)
                                .softClickable(onClick = requestDismiss)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "关闭",
                                    tint = palette.closeButtonTint,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }

                    Column(
                        modifier = Modifier.sheetStaggeredSection(order = 1, offsetYDp = 11.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = com.concept.music.util.breezeText("播放倍速", "Playback Speed"),
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    color = textPrimary
                                )
                            )
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(palette.valueBadgeBg)
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "${String.format(Locale.getDefault(), "%.2f", speed)}x",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = palette.valueBadgeText,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontFeatureSettings = "tnum"
                                    )
                                )
                            }
                        }
                        Slider(
                            value = speed,
                            onValueChange = onSetSpeed,
                            valueRange = 0.5f..2.0f,
                            steps = 14,
                            colors = sliderColors
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            speedPresets.forEach { preset ->
                                val isPresetSelected = abs(speed - preset) < 0.03f
                                val presetChipBgState = animateColorAsState(
                                    targetValue = if (isPresetSelected) palette.selectedChipBg else palette.unselectedChipBg,
                                    animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                                    label = "speedPresetBg_$preset"
                                )
                                Box(
                                    modifier = Modifier
                                        .softCardClickable(shape = RoundedCornerShape(11.dp)) {
                                            onSetSpeed(preset)
                                        }
                                        .clip(RoundedCornerShape(11.dp))
                                        .drawBehind { drawRect(color = presetChipBgState.value) }
                                ) {
                                    Text(
                                        text = "${preset}x",
                                        fontSize = 11.5.sp,
                                        fontWeight = if (isPresetSelected) FontWeight.ExtraBold else FontWeight.SemiBold,
                                        color = if (isPresetSelected) palette.selectedChipText else palette.unselectedChipText,
                                        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }

                    Column(
                        modifier = Modifier.sheetStaggeredSection(order = 2, offsetYDp = 11.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = com.concept.music.util.breezeText("音频音调", "Pitch"),
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (linkPitchToSpeed) textSecondary else textPrimary
                                )
                            )
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (linkPitchToSpeed) palette.disabledValueBadgeBg else palette.valueBadgeBg)
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "${String.format(Locale.getDefault(), "%.2f", pitch)}x",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = if (linkPitchToSpeed) palette.disabledValueBadgeText else palette.valueBadgeText,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontFeatureSettings = "tnum"
                                    )
                                )
                            }
                        }
                        Slider(
                            value = pitch,
                            onValueChange = onSetPitch,
                            enabled = !linkPitchToSpeed,
                            valueRange = 0.5f..2.0f,
                            steps = 14,
                            colors = sliderColors
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .sheetStaggeredSection(order = 3, offsetYDp = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        val isEnLink = com.concept.music.util.LocalIsEnglishUi.current
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isEnLink) "Link Pitch to Speed" else "变速联动变调",
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontWeight = FontWeight.SemiBold,
                                    color = textPrimary
                                )
                            )
                            if (!isEnLink) {
                                Text(
                                    text = "音调随倍速同步升降，还原黑胶变速听感",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = textSecondary,
                                    fontSize = 11.sp
                                )
                            }
                        }
                        Switch(
                            checked = linkPitchToSpeed,
                            onCheckedChange = onSetLinkPitch,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = palette.switchCheckedThumb,
                                checkedTrackColor = palette.switchCheckedTrack,
                                uncheckedThumbColor = palette.switchUncheckedThumb,
                                uncheckedTrackColor = palette.switchUncheckedTrack,
                                uncheckedBorderColor = palette.switchUncheckedBorder
                            )
                        )
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .sheetStaggeredSection(order = 4, offsetYDp = 8.dp),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = onReset,
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = palette.resetButtonTextColor
                            )
                        ) {
                            Text(com.concept.music.util.breezeText("恢复默认", "Reset"), fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        TextButton(
                            onClick = requestDismiss,
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = palette.doneButtonTextColor
                            )
                        ) {
                            Text(com.concept.music.util.breezeText("完成", "Done"), fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

internal fun formatDialogDuration(ms: Long): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
}

/**
 * 拆分单曲中的多位合作歌手名称（支持 、 / & ， , feat. ft. 等常见分隔符）
 */
fun parseSongArtistNames(rawArtist: String): List<String> {
    if (rawArtist.isBlank()) return emptyList()
    return rawArtist
        .split(ARTIST_MULTI_SPLIT_REGEX)
        .map { it.trim() }
        .filter { it.isNotBlank() && it != "未知歌手" }
        .distinct()
}

/**
 * 多歌手（>=2位）选择悬浮窗：
 * - 当在歌曲列表更多菜单点击「查看歌手」时：`isPlayerStyle = false`，采用应用主题卡片色彩体系；
 * - 当在播放页更多菜单点击「歌手主页」时：`isPlayerStyle = true`，采用与播放页封面动态取色（`rememberCoverColorRoles(accentColor)`）完全融合的流光毛玻璃悬浮窗风格；
 * - 异步静默补全各位歌手的真实头像与作品数量，支持一键选择前往对应歌手主页。
 */
@Composable
fun ArtistSelectionFloatingDialog(
    song: Song,
    artistNames: List<String>,
    isPlayerStyle: Boolean = false,
    accentColor: Color = ConceptPrimary,
    secondaryAccentColor: Color = ConceptCyanAccent,
    onSelectArtist: (artistName: String, resolvedArtistId: String?) -> Unit,
    onDismiss: () -> Unit,
    onDismissStart: () -> Unit = {},
    externalScrimManaged: Boolean = false
) {
    val isDark = isConceptDarkTheme()
    val baseSheetBg = conceptSheetContainerColor()
    val textPrimary = MaterialTheme.colorScheme.onSurface
    val textSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val roles = rememberCoverColorRoles(if (isPlayerStyle) accentColor else ConceptPrimary)
    val secondaryRoles = rememberCoverColorRoles(if (isPlayerStyle) secondaryAccentColor else ConceptCyanAccent)

    val panelTopColor = if (isPlayerStyle) {
        roles.primaryContainer.copy(alpha = if (isDark) 0.56f else 0.72f).compositeOver(baseSheetBg)
    } else {
        baseSheetBg
    }
    val panelMidColor = if (isPlayerStyle) {
        secondaryRoles.primaryContainer.copy(alpha = if (isDark) 0.22f else 0.28f).compositeOver(baseSheetBg)
    } else {
        baseSheetBg
    }
    val panelBottomColor = baseSheetBg
    val itemCardBg = if (isPlayerStyle) {
        if (isDark) {
            Color.White.copy(alpha = 0.06f)
                .compositeOver(roles.secondaryContainer.copy(alpha = 0.24f).compositeOver(baseSheetBg))
        } else {
            roles.primaryContainer.copy(alpha = 0.34f).compositeOver(baseSheetBg)
        }
    } else {
        conceptElevatedSurfaceColor()
    }
    val closeBtnBg = when {
        !isPlayerStyle -> Color.Transparent
        isDark -> Color.White.copy(alpha = 0.08f).compositeOver(panelTopColor)
        else -> roles.secondaryContainer.copy(alpha = 0.62f).compositeOver(panelTopColor)
    }
    val closeBtnTint = if (isPlayerStyle && !isDark) roles.onSecondaryContainer else textSecondary
    val activeHighlight = if (isPlayerStyle) roles.primary else ConceptPrimary

    // 异步静默查询每位歌手的头像与 ID，提升视觉精致度与跳转速度
    val resolvedArtistsMap = remember(song.id, artistNames) {
        mutableStateMapOf<String, com.concept.music.data.model.ArtistItem>()
    }
    LaunchedEffect(song.id, artistNames) {
        artistNames.forEach { name ->
            launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val matched = com.concept.music.data.vip.VipManager.music
                        .searchArtists(name, page = 1, pageSize = 4)
                        .firstOrNull { it.id.isNotBlank() && it.id != "0" }
                    if (matched != null) {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                            resolvedArtistsMap[name] = matched
                        }
                    }
                }
            }
        }
    }

    var pendingSelection by remember { mutableStateOf<Pair<String, String?>?>(null) }
    val panelShape = RoundedCornerShape(26.dp)

    val configuration = LocalConfiguration.current
    val maxArtistDialogHeight = minOf(480.dp, (configuration.screenHeightDp.dp * 0.86f).coerceAtLeast(240.dp))

    ConceptAnimatedOverlaySheet(
        onDismiss = {
            val chosen = pendingSelection
            pendingSelection = null
            if (chosen != null) {
                onSelectArtist(chosen.first, chosen.second)
            } else {
                onDismiss()
            }
        },
        onDismissStart = onDismissStart,
        isLandscape = true,
        scrimAlpha = 0.54f,
        zIndex = 95f,
        externalScrimManaged = externalScrimManaged,
        useSoftLeadingEntrance = true
    ) {
        Box(
            modifier = Modifier
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 14.dp)
                .widthIn(max = 380.dp)
                .fillMaxWidth(0.90f)
                .wrapContentHeight()
                .heightIn(max = maxArtistDialogHeight)
                .conceptSoftPopupShadow(
                    cornerRadius = 26.dp,
                    isDark = isDark,
                    ambientAlphaMultiplier = if (isDark) 1.0f else 0.88f,
                    preferFastGpuLayerShadow = true,
                    progressProvider = shadowProgressProvider
                )
                .clip(panelShape)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(panelTopColor, panelMidColor, panelBottomColor)
                    )
                )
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
                        .padding(horizontal = 20.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 顶部标题栏
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .sheetStaggeredSection(order = 0, offsetYDp = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .sheetHeaderIconBloom(rotateFromDeg = -12f, scaleFrom = 0.78f, offsetYDp = 4.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(if (isPlayerStyle) roles.secondaryContainer else ConceptPrimary.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PersonSearch,
                                    contentDescription = null,
                                    tint = if (isPlayerStyle) roles.onSecondaryContainer else ConceptPrimary,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            Column {
                                Text(
                                    text = "选择要查看的歌手",
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontWeight = FontWeight.ExtraBold,
                                        color = textPrimary,
                                        fontSize = 16.5.sp
                                    )
                                )
                                Text(
                                    text = "《${song.title}》共 ${artistNames.size} 位创作者",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = textSecondary,
                                        fontSize = 11.5.sp
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        Surface(
                            shape = CircleShape,
                            color = closeBtnBg,
                            modifier = Modifier
                                .size(32.dp)
                                .softClickable(onClick = requestDismiss)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "关闭",
                                    tint = closeBtnTint,
                                    modifier = Modifier.size(17.dp)
                                )
                            }
                        }
                    }

                    // 歌手卡片列表
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(max = 340.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        itemsIndexed(
                            items = artistNames,
                            key = { idx, name -> "artist_pick_${idx}_$name" }
                        ) { index, artistName ->
                            val resolved = resolvedArtistsMap[artistName]
                            val avatarUrl = resolved?.avatarUrl.orEmpty()
                            val directFirstId = if (index == 0) song.artistId.trim().takeIf { it.isNotBlank() && it != "0" } else null
                            val resolvedId = resolved?.id?.takeIf { it.isNotBlank() && it != "0" } ?: directFirstId

                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = itemCardBg,
                                contentColor = textPrimary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .sheetStaggeredSection(
                                        order = 1 + index.coerceAtMost(4),
                                        step = 0.055f,
                                        offsetYDp = 11.dp
                                    )
                                    .softCardClickable(
                                        shape = RoundedCornerShape(16.dp),
                                        onClick = {
                                            pendingSelection = artistName to resolvedId
                                            requestDismiss()
                                        }
                                    )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (isPlayerStyle) roles.secondaryContainer else activeHighlight.copy(alpha = 0.14f)
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (avatarUrl.isNotBlank()) {
                                            AsyncImage(
                                                model = rememberOptimizedAsyncImageModel(rawUrl = avatarUrl, sizePx = 132, targetCdnSize = "150"),
                                                contentDescription = artistName,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        } else {
                                            Text(
                                                text = artistName.take(1).uppercase(),
                                                color = if (isPlayerStyle) roles.onSecondaryContainer else activeHighlight,
                                                fontWeight = FontWeight.ExtraBold,
                                                fontSize = 16.sp
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.width(13.dp))

                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = artistName,
                                            style = MaterialTheme.typography.bodyLarge.copy(
                                                fontWeight = FontWeight.ExtraBold,
                                                color = textPrimary,
                                                fontSize = 15.sp
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = if (resolved != null && resolved.songCount > 0) {
                                                "${resolved.songCount} 首单曲 · 点击前往歌手主页"
                                            } else {
                                                "点击前往歌手主页"
                                            },
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                color = textSecondary,
                                                fontSize = 11.5.sp
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = activeHighlight.copy(alpha = 0.14f)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        ) {
                                            Text(
                                                text = "主页",
                                                color = activeHighlight,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Icon(
                                                imageVector = Icons.Rounded.ChevronRight,
                                                contentDescription = null,
                                                tint = activeHighlight,
                                                modifier = Modifier.size(14.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
