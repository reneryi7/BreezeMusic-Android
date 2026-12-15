package com.concept.music.ui.components

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.concept.music.service.AudioEffectManager
import com.concept.music.service.AudioEffectState
import com.concept.music.service.EffectPreset
import com.concept.music.service.ViperEffectCategory
import com.concept.music.ui.theme.*
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun AudioEffectDialog(
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        ViperSoundEffectScreen(onBack = onDismiss)
    }
}

private enum class SoundEffectMainTab(
    val index: Int,
    val title: String,
    val icon: ImageVector
) {
    PRESET_LIBRARY(0, "蝰蛇声效", Icons.Rounded.GraphicEq),
    ACOUSTIC_TUNING(1, "声场调音", Icons.Rounded.SurroundSound),
    PARAMETRIC_EQ(2, "参量均衡", Icons.Rounded.Equalizer)
}

/**
 * 蝰蛇音效与调音台 (ViperSoundEffectScreen v1.1.0)：
 * - 对接 64-bit ConceptMasteringAudioProcessor 实时 PCM 母带引擎；
 * - 预设切换、声场调音与 10 段参量均衡推杆全链路实时联动生效；
 * - 调节任意声场或均衡推杆时自动激活音效引擎，无需预先手动开启总开关。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViperSoundEffectScreen(
    onBack: () -> Unit,
    isBackHandlerEnabled: Boolean = true
) {
    val isCoveredByGlobalOverlay = LocalGlobalOverlayCoversNavContent.current
    BackHandler(enabled = isBackHandlerEnabled && !isCoveredByGlobalOverlay, onBack = onBack)

    val state by AudioEffectManager.state.collectAsState()
    var selectedMainTab by remember { mutableIntStateOf(0) }
    var selectedCategory by remember { mutableStateOf(ViperEffectCategory.ALL) }

    LaunchedEffect(Unit) {
        AudioEffectManager.refreshOnlineViperEffects()
    }

    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    ConceptStageBackground(modifier = Modifier.fillMaxSize()) {
        CompositionLocalProvider(LocalContentColor provides primaryText) {
            Scaffold(
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                topBar = {
                    val viperAdaptive = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.TopCenter
                    ) {
                    Column(
                        modifier = Modifier
                            .then(
                                if (viperAdaptive.isLargeScreenDevice) Modifier.widthIn(max = 920.dp) else Modifier
                            )
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 16.dp, vertical = 6.dp)
                    ) {
                        // 1. 顶部标题栏 + DSP 总开关
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = onBack) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                        contentDescription = "返回",
                                        tint = primaryText
                                    )
                                }
                                Column {
                                    val isEnEq = com.concept.music.util.LocalIsEnglishUi.current
                                    Text(
                                        text = if (isEnEq) "EQ & Effects" else "蝰蛇音效与调音台",
                                        color = primaryText,
                                        fontSize = 18.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                    Text(
                                        text = if (isEnEq) {
                                            if (state.isEnabled) "Active: ${state.currentPreset.label}" else "Bypass"
                                        } else {
                                            if (state.isEnabled) "当前音效：${state.currentPreset.label}" else "直通模式 · 未开启音效"
                                        },
                                        color = if (state.isEnabled) ConceptPrimary else subText,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }

                            Switch(
                                checked = state.isEnabled,
                                onCheckedChange = { AudioEffectManager.setEnabled(it) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = ConceptPrimary
                                )
                            )
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        // 2. 轻量级四维声学指标条
                        CompactAcousticSummaryStrip(state = state)

                        Spacer(modifier = Modifier.height(10.dp))

                        // 3. 三大声学分区导航栏（复刻心流舱 FocusPodBottomSheet 灵动弹性滑动胶囊指示器 + 微缩放动效）
                        val pillFraction by animateFloatAsState(
                            targetValue = selectedMainTab.toFloat(),
                            animationSpec = ConceptMotion.expressiveSpring(),
                            label = "viperTabSlidingPill"
                        )
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = conceptElevatedSurfaceColor(),
                            contentColor = primaryText,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            BoxWithConstraints(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(4.dp)
                            ) {
                                val tabCount = SoundEffectMainTab.entries.size.coerceAtLeast(1)
                                val tabGap = 6.dp
                                val singleTabWidth = (maxWidth - tabGap * (tabCount - 1)) / tabCount
                                val fractionalPart = abs(pillFraction - pillFraction.roundToInt().toFloat())
                                val stretchScaleX = 1f + 0.08f * kotlin.math.sin(fractionalPart * Math.PI.toFloat())

                                // 灵动滑动胶囊底座（与心流舱同源 ExpressiveMicroSpring）
                                Box(
                                    modifier = Modifier
                                        .width(singleTabWidth)
                                        .height(38.dp)
                                        .graphicsLayer {
                                            translationX = pillFraction * (singleTabWidth.toPx() + tabGap.toPx())
                                            scaleX = stretchScaleX
                                        }
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(ConceptPrimary)
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(tabGap)
                                ) {
                                    SoundEffectMainTab.entries.forEach { tab ->
                                        val selected = selectedMainTab == tab.index
                                        val tabTextColor by animateColorAsState(
                                            targetValue = if (selected) Color.White else subText,
                                            animationSpec = tween(200),
                                            label = "soundMainTabTxt_${tab.index}"
                                        )
                                        val tabScale by animateFloatAsState(
                                            targetValue = if (selected) 1.04f else 1f,
                                            animationSpec = ConceptMotion.expressiveSpring(),
                                            label = "soundMainTabScale_${tab.index}"
                                        )
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.Center,
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(38.dp)
                                                .clip(RoundedCornerShape(12.dp))
                                                .softClickable { selectedMainTab = tab.index }
                                                .graphicsLayer {
                                                    scaleX = tabScale
                                                    scaleY = tabScale
                                                }
                                                .padding(horizontal = 6.dp)
                                        ) {
                                            Icon(
                                                imageVector = tab.icon,
                                                contentDescription = null,
                                                tint = tabTextColor,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(5.dp))
                                            val isEnEqTab = com.concept.music.util.LocalIsEnglishUi.current
                                            val eqTabTitle = if (isEnEqTab) {
                                                when (tab.index) {
                                                    0 -> "Presets"
                                                    1 -> "Spatial"
                                                    else -> "EQ"
                                                }
                                            } else tab.title
                                            Text(
                                                text = eqTabTitle,
                                                color = tabTextColor,
                                                fontSize = 13.sp,
                                                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    }
                }
            ) { innerPadding ->
                val viperBodyAdaptive = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .clipToBounds()
                        .horizontalCategorySwipe(
                            currentIndex = selectedMainTab,
                            itemCount = SoundEffectMainTab.entries.size,
                            onSelectIndex = { selectedMainTab = it },
                            onSwipeRightAtStart = onBack
                        ),
                    contentAlignment = Alignment.TopCenter
                ) {
                    AnimatedContent(
                        targetState = selectedMainTab,
                        modifier = Modifier
                            .then(
                                if (viperBodyAdaptive.isLargeScreenDevice) Modifier.widthIn(max = 920.dp) else Modifier
                            )
                            .fillMaxSize(),
                        transitionSpec = {
                            conceptCategoryContentTransition(if (targetState > initialState) 1 else -1)
                        },
                        label = "viperThreeTabSwitch"
                    ) { page ->
                        when (page) {
                            0 -> ViperPresetLibraryTab(
                                state = state,
                                selectedCategory = selectedCategory,
                                onSelectCategory = { selectedCategory = it },
                                onJumpToTuning = { selectedMainTab = 1 }
                            )
                            1 -> AcousticFieldTuningTab(
                                state = state
                            )
                            else -> ProfessionalEqualizerPage(
                                state = state
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactAcousticSummaryStrip(
    state: AudioEffectState
) {
    val isEnabled = state.isEnabled && state.currentPreset != EffectPreset.OFF
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = conceptFloatingCardColor(),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AcousticMetricMiniBar(
                label = "低频",
                percent = if (isEnabled) state.bassBoostStrength / 10 else 0,
                color = ConceptCoralAccent,
                modifier = Modifier.weight(1f)
            )
            AcousticMetricMiniBar(
                label = "声场",
                percent = if (isEnabled) state.virtualizerStrength / 10 else 0,
                color = ConceptCyanAccent,
                modifier = Modifier.weight(1f)
            )
            AcousticMetricMiniBar(
                label = "人声",
                percent = if (isEnabled) state.vocalClarityStrength / 10 else 0,
                color = ConceptPrimary,
                modifier = Modifier.weight(1f)
            )
            AcousticMetricMiniBar(
                label = "谐波",
                percent = if (isEnabled) state.analogWarmthStrength / 10 else 0,
                color = VipGold,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/**
 * 专区一：蝰蛇声效库
 */
@Composable
private fun ViperPresetLibraryTab(
    state: AudioEffectState,
    selectedCategory: ViperEffectCategory,
    onSelectCategory: (ViperEffectCategory) -> Unit,
    onJumpToTuning: () -> Unit
) {
    val context = LocalContext.current

    val allViperPresets = remember {
        EffectPreset.entries.filter { it != EffectPreset.OFF && !it.isEqPreset }
    }

    val categoryTabs = remember {
        ViperEffectCategory.entries.map { cat ->
            val accent = when (cat) {
                ViperEffectCategory.ALL -> ConceptPrimary
                ViperEffectCategory.FLAGSHIP -> VipGold
                ViperEffectCategory.SPATIAL_3D -> ConceptCyanAccent
                ViperEffectCategory.RETRO_ANALOG -> ConceptAmberAccent
                ViperEffectCategory.GENRE_VOCAL -> ConceptVioletAccent
                ViperEffectCategory.DEVICE_CAR -> ConceptMintAccent
            }
            ConceptCategoryTabItem(
                key = cat.key,
                label = cat.label,
                accentColor = accent
            )
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // L1 固定子分类筛选栏（自带边缘淡出与居中滚动，不随 L2 音效宫格切页抖动）
        ConceptSlidingCategoryTabs(
            tabs = categoryTabs,
            selectedKey = selectedCategory.key,
            onSelectTab = { key ->
                ViperEffectCategory.entries.find { it.key == key }?.let(onSelectCategory)
            },
            itemSpacing = 18.dp,
            fontSize = 13.sp,
            indicatorWidth = 18.dp,
            fillWidth = true,
            scrollable = true,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
            modifier = Modifier.padding(horizontal = 16.dp)
        )

        // L2 音效宫格内容区：严格限定于子分类 Tag 栏下方，使用全站统一轻盈切页动效
        AnimatedContent(
            targetState = selectedCategory,
            transitionSpec = {
                conceptCategoryContentTransition(if (targetState.ordinal >= initialState.ordinal) 1 else -1)
            },
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clipToBounds(),
            label = "viperPresetCategoryTransition"
        ) { activeCat ->
            val activePresets = remember(activeCat, allViperPresets) {
                if (activeCat == ViperEffectCategory.ALL) {
                    allViperPresets
                } else {
                    allViperPresets.filter { it.category == activeCat }
                }
            }
            val presetRows = remember(activePresets) { activePresets.chunked(2) }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // 双列清爽音效宫格（无边框色块选中，高可读性）
                items(presetRows) { rowPresets ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowPresets.forEach { preset ->
                            val isSelected = state.isEnabled && state.currentPreset == preset
                            val onlineMeta = state.onlineEffectMeta[preset.modeId]
                            ViperEffectPresetCard(
                                preset = preset,
                                onlineDesc = onlineMeta?.description,
                                isSelected = isSelected,
                                onClick = {
                                    if (isSelected) {
                                        onJumpToTuning()
                                    } else {
                                        AudioEffectManager.setPreset(preset)
                                        Toast.makeText(context, "已启用：${preset.label}", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                        if (rowPresets.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ViperEffectPresetCard(
    preset: EffectPreset,
    onlineDesc: String?,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    val cardBg = conceptFloatingCardColor()
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    val catAccent = when (preset.category) {
        ViperEffectCategory.FLAGSHIP -> VipGold
        ViperEffectCategory.SPATIAL_3D -> ConceptCyanAccent
        ViperEffectCategory.RETRO_ANALOG -> ConceptAmberAccent
        ViperEffectCategory.GENRE_VOCAL -> ConceptVioletAccent
        ViperEffectCategory.DEVICE_CAR -> ConceptMintAccent
        else -> ConceptPrimary
    }

    val icon: ImageVector = when (preset) {
        EffectPreset.VIPER_3D, EffectPreset.VIPER_3D_ROTATE -> Icons.Rounded.SurroundSound
        EffectPreset.VIPER_BASS, EffectPreset.VIPER_CAR_SUBWOOFER -> Icons.Rounded.Speaker
        EffectPreset.VIPER_VOCAL, EffectPreset.VIPER_GUFENG, EffectPreset.VIPER_ACG -> Icons.Rounded.RecordVoiceOver
        EffectPreset.VIPER_HIFI, EffectPreset.VIPER_CONCERT, EffectPreset.VIPER_LIVEHOUSE -> Icons.Rounded.Stadium
        EffectPreset.VIPER_VINYL, EffectPreset.VIPER_BLACK_DIAMOND, EffectPreset.VIPER_GRAMOPHONE -> Icons.Rounded.Album
        EffectPreset.VIPER_TAPE -> Icons.Rounded.Radio
        EffectPreset.VIPER_TUBE -> Icons.Rounded.Bolt
        EffectPreset.VIPER_IEM, EffectPreset.VIPER_HEADPHONE, EffectPreset.VIPER_TWS -> Icons.Rounded.Headphones
        EffectPreset.VIPER_CAR_LUXURY -> Icons.Rounded.DirectionsCar
        else -> Icons.Rounded.GraphicEq
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (isSelected) catAccent.copy(alpha = if (isDark) 0.22f else 0.15f) else cardBg,
        contentColor = primaryText,
        modifier = modifier.softCardClickable(shape = RoundedCornerShape(18.dp), onClick = onClick)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(catAccent.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = preset.label,
                        tint = catAccent,
                        modifier = Modifier.size(18.dp)
                    )
                }

                if (isSelected) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = catAccent
                    ) {
                        Text(
                            text = "使用中",
                            color = Color(0xFF0A1018),
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            softWrap = false,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        preset.acousticTags.take(1).forEach { tag ->
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = catAccent.copy(alpha = 0.12f)
                            ) {
                                Text(
                                    text = tag,
                                    color = catAccent,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    softWrap = false,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }

            Text(
                text = preset.label,
                color = if (isSelected) catAccent else primaryText,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = onlineDesc?.takeIf { it.isNotBlank() } ?: preset.desc,
                color = subText,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                maxLines = 2,
                minLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
