package com.concept.music.ui.settings

import androidx.lifecycle.compose.collectAsStateWithLifecycle

import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.concept.music.BuildConfig
import com.concept.music.data.model.AudioQuality
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AudioCacheManager
import com.concept.music.service.AudioEffectManager
import com.concept.music.service.AudioEffectState
import com.concept.music.service.AudioFocusMode
import com.concept.music.service.HeadsetClickSensitivity
import com.concept.music.service.MusicDownloadManager
import com.concept.music.ui.theme.*
import com.concept.music.ui.viewmodel.CoverStyle
import com.concept.music.ui.viewmodel.LyricAlignment
import com.concept.music.ui.viewmodel.MusicPlayerViewModel
import com.concept.music.ui.viewmodel.PlayerBackgroundStyle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt


@OptIn(ExperimentalLayoutApi::class)
internal fun LazyListScope.settingsAppearanceSectionItems(
    uiState: SettingsPlayerSlice,
    viewModel: MusicPlayerViewModel,
    context: android.content.Context,
    isEn: Boolean,
    themeMode: AppThemeMode,
    appLanguageMode: com.concept.music.util.AppLanguageMode
) {
    val coverStyle = uiState.coverStyle
    val playerBackgroundStyle = uiState.playerBackgroundStyle
    val dynamicCoverAccentEnabled = uiState.dynamicCoverAccentEnabled
    val lyricKeepScreenOn = uiState.lyricKeepScreenOn
    if (!BuildConfig.IS_CAR_FLAVOR) {
        item(key = "settings_language_card") {
            SettingsSectionCard(
                title = "语言 / Language",
                icon = Icons.Rounded.Language
            ) {
                val languageChoices = listOf(
                    Triple(
                        com.concept.music.util.AppLanguageMode.FOLLOW_SYSTEM,
                        "跟随系统 / System",
                        if (isEn) "" else "系统为英文时自动展示极简英文界面"
                    ),
                    Triple(
                        com.concept.music.util.AppLanguageMode.ZH_CN,
                        "简体中文",
                        ""
                    ),
                    Triple(
                        com.concept.music.util.AppLanguageMode.EN,
                        "English",
                        if (isEn) "Minimal English UI" else "极简英文界面（保留高频项）"
                    )
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    languageChoices.forEach { (langMode, langTitle, langSubtitle) ->
                        val selected = appLanguageMode == langMode
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (selected) {
                                ConceptVioletAccent.copy(alpha = 0.16f)
                            } else {
                                MaterialTheme.colorScheme.surface.copy(alpha = 0.65f)
                            },
                            contentColor = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .softCardClickable(shape = RoundedCornerShape(14.dp)) {
                                    com.concept.music.util.AppLanguageManager.setLanguageMode(context, langMode)
                                }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = langTitle,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = if (selected) ConceptVioletAccent else MaterialTheme.colorScheme.onSurface
                                    )
                                    if (langSubtitle.isNotBlank()) {
                                        Text(
                                            text = langSubtitle,
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                RadioButton(
                                    selected = selected,
                                    onClick = {
                                        com.concept.music.util.AppLanguageManager.setLanguageMode(context, langMode)
                                    },
                                    colors = RadioButtonDefaults.colors(selectedColor = ConceptVioletAccent)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    item {
        SettingsSectionCard(
            title = if (isEn) "Theme" else "主题与色彩",
            icon = Icons.Rounded.Palette
        ) {
            if (!isEn) {
                Text(
                    text = "主题色彩",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                )
                Spacer(modifier = Modifier.height(8.dp))
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AppThemeMode.entries.forEach { mode ->
                    val selected = themeMode == mode
                    val modeTitle = if (isEn) {
                        when (mode) {
                            AppThemeMode.DARK_ABYSS_BLUE -> "Dark"
                            AppThemeMode.LIGHT_WATERCOLOR -> "Light"
                            AppThemeMode.SYSTEM -> "Follow System"
                        }
                    } else mode.label
                    val previewBrush = when (mode) {
                        AppThemeMode.DARK_ABYSS_BLUE -> Brush.horizontalGradient(
                            listOf(Color(0xFF0A0E17), Color(0xFF142238), Color(0xFF1E3A5F))
                        )
                        AppThemeMode.LIGHT_WATERCOLOR -> Brush.horizontalGradient(
                            listOf(Color(0xFFE3F2FD), Color(0xFFB3E5FC), Color(0xFFEDE7F6))
                        )
                        AppThemeMode.SYSTEM -> Brush.horizontalGradient(
                            listOf(Color(0xFF101826), Color(0xFF2B8CFF), Color(0xFFEAF4FF))
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (selected) ConceptPrimary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surface.copy(alpha = 0.65f),
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .softCardClickable(shape = RoundedCornerShape(14.dp)) {
                                ThemeManager.setThemeMode(context, mode)
                                Toast.makeText(context, if (isEn) "Theme: $modeTitle" else "已切换主题：${mode.label}", Toast.LENGTH_SHORT).show()
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(previewBrush)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = modeTitle,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = if (selected) ConceptPrimary else MaterialTheme.colorScheme.onSurface
                                )
                                if (!isEn) {
                                    Text(
                                        text = mode.subtitle,
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            RadioButton(
                                selected = selected,
                                onClick = { ThemeManager.setThemeMode(context, mode) },
                                colors = RadioButtonDefaults.colors(selectedColor = ConceptPrimary)
                            )
                        }
                    }
                }
            }
        }
    }

    item {
        SettingsSectionCard(
            title = if (isEn) "Player Visuals" else "播放页视觉样式",
            icon = Icons.Rounded.Album
        ) {
            Text(
                text = if (isEn) "Cover Style" else "封面样式",
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
            )
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CoverStyle.entries.forEach { style ->
                    val styleLabel = if (isEn) {
                        when (style) {
                            CoverStyle.VINYL -> "Vinyl"
                            CoverStyle.SQUARE -> "Square"
                            CoverStyle.IMMERSIVE -> "Immersive"
                        }
                    } else style.label
                    ConceptBorderlessChoicePill(
                        selected = coverStyle == style,
                        label = styleLabel,
                        accentColor = ConceptVioletAccent,
                        onClick = { viewModel.setCoverStyle(style) }
                    )
                }
            }

            val bgEffectAvailable = coverStyle != CoverStyle.IMMERSIVE
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (isEn) "Player Background" else "播放页背景效果",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface.copy(
                            alpha = if (bgEffectAvailable) 1f else 0.46f
                        )
                    )
                )
                if (!bgEffectAvailable) {
                    Text(
                        text = if (isEn) "Immersive Active" else "沉浸渐变已接管",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                        )
                    )
                }
            }
            com.concept.music.ui.theme.ConceptSmoothHeightSwap(
                showPrimary = bgEffectAvailable,
                hasSecondaryContent = !isEn,
                modifier = Modifier.fillMaxWidth(),
                primaryContent = {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            PlayerBackgroundStyle.entries.forEach { bgStyle ->
                                val bgLabel = if (isEn) {
                                    when (bgStyle) {
                                        PlayerBackgroundStyle.COVER_BLUR -> "Cover Blur"
                                        PlayerBackgroundStyle.FLUID_AURORA -> "Aurora"
                                        PlayerBackgroundStyle.RHYTHM_HALO -> "Rhythm Halo"
                                        PlayerBackgroundStyle.STARLIGHT_NEBULA -> "Starlight"
                                    }
                                } else bgStyle.label
                                ConceptBorderlessChoicePill(
                                    selected = playerBackgroundStyle == bgStyle,
                                    label = bgLabel,
                                    accentColor = ConceptVioletAccent,
                                    onClick = { viewModel.setPlayerBackgroundStyle(bgStyle) }
                                )
                            }
                        }
                    }
                },
                secondaryContent = {
                    Text(
                        text = "当前封面样式自带全屏融色背景，切回黑胶封面或圆角方形后可恢复自定义背景动效。",
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                    )
                }
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )

            SettingToggleRow(
                title = if (isEn) "Dynamic Cover Color" else "封面智能动态取色",
                subtitle = if (isEn) "" else "根据当前专辑封面主色调，自动搭配播放键与进度条颜色",
                checked = dynamicCoverAccentEnabled,
                onCheckedChange = { viewModel.setDynamicCoverAccentEnabled(it) }
            )

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )

            SettingToggleRow(
                title = "播放页屏幕常亮",
                subtitle = if (isEn) "" else "在封面页、歌词页与横屏页播放时保持屏幕常亮，暂停或离开即恢复息屏",
                checked = lyricKeepScreenOn,
                onCheckedChange = { viewModel.setLyricKeepScreenOn(it) },
                englishTitle = "Keep Screen On"
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
internal fun LazyListScope.settingsAudioQualitySectionItems(
    uiState: SettingsPlayerSlice,
    viewModel: MusicPlayerViewModel,
    context: android.content.Context,
    isEn: Boolean,
    audioEffectState: AudioEffectState,
    carInterconnectState: com.concept.music.service.CarInterconnectState,
    onOpenViperEffect: () -> Unit
) {
    val preferredQuality = uiState.preferredQuality
    val volumeNormalization = uiState.volumeNormalization
    val wifiOnlyLossless = uiState.wifiOnlyLossless
    item {
        SettingsSectionCard(
            title = if (isEn) "Audio Effects" else "音效与听感调节",
            icon = Icons.Rounded.GraphicEq
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = ConceptPrimary.copy(alpha = 0.12f),
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .fillMaxWidth()
                    .softCardClickable(shape = RoundedCornerShape(16.dp), onClick = onOpenViperEffect)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = ConceptPrimary, modifier = Modifier.size(22.dp))
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = if (isEn) "Sound Center" else "音效中心",
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 14.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (isEn) {
                                    if (audioEffectState.isEnabled) "Active: ${audioEffectState.activeDisplayName}" else "Official Effects · Spatial · Parametric EQ"
                                } else {
                                    if (audioEffectState.isEnabled) "已开启：${audioEffectState.activeDisplayName}" else "官方社区与耳机音效 · 声场调音 · 参量均衡"
                                },
                                fontSize = 11.sp,
                                color = if (audioEffectState.isEnabled) ConceptPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = ConceptPrimary)
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )

            val isCarLoudnessTakeover = carInterconnectState.isCarModeActive &&
                carInterconnectState.cabinAcousticMode != com.concept.music.service.CarCabinAcousticMode.DIRECT_BYPASS
            SettingToggleRow(
                title = if (isEn) "Volume Normalization" else "音量均衡",
                subtitle = if (isEn) "" else if (isCarLoudnessTakeover) {
                    "车载座舱路噪响度接管中（${carInterconnectState.cabinAcousticMode.label}已临时启用，切至原车直通或下车自动还原）"
                } else {
                    "自动平衡不同歌曲的音量大小，切歌不再忽大忽小"
                },
                checked = if (isCarLoudnessTakeover) audioEffectState.volumeNormalizationEnabled else volumeNormalization,
                onCheckedChange = { viewModel.setVolumeNormalization(it) }
            )

            Spacer(modifier = Modifier.height(10.dp))

            SettingToggleRow(
                title = if (isEn) "Low-Volume Loudness Boost" else "夜间小音量补偿",
                subtitle = if (isEn) "" else "小音量听歌时自动保留低音与人声细节，夜间听感更饱满",
                checked = audioEffectState.equalLoudnessCompensation,
                onCheckedChange = { AudioEffectManager.setEqualLoudnessCompensation(it) }
            )
        }
    }

    item {
        SettingsSectionCard(
            title = if (isEn) "Streaming Quality" else "默认在线播放音质",
            icon = Icons.Rounded.HighQuality
        ) {
            if (!isEn) {
                Text(
                    text = "优先按所选音质播放在线歌曲",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AudioQuality.entries.forEach { quality ->
                    val qLabel = if (isEn) {
                        when (quality) {
                            AudioQuality.STANDARD -> "Standard"
                            AudioQuality.HIGH -> "High"
                            AudioQuality.LOSSLESS -> "Lossless"
                            AudioQuality.HI_RES -> "Hi-Res"
                        }
                    } else quality.label
                    ConceptBorderlessChoicePill(
                        selected = preferredQuality == quality,
                        label = qLabel,
                        accentColor = ConceptMintAccent,
                        onClick = {
                            viewModel.setPreferredQuality(quality)
                            Toast.makeText(context, if (isEn) "Quality: $qLabel" else "默认音质：${quality.label}", Toast.LENGTH_SHORT).show()
                        }
                    )
                }
            }

            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
            )

            SettingToggleRow(
                title = if (isEn) "Data Saver on Cellular" else "移动网络省流",
                subtitle = if (isEn) "Use 320k on cellular, Lossless on Wi-Fi" else "使用手机流量时默认听 320K 高品音质，连接 Wi-Fi 自动恢复无损",
                checked = wifiOnlyLossless,
                onCheckedChange = { viewModel.setWifiOnlyLossless(it) }
            )
        }
    }
}
