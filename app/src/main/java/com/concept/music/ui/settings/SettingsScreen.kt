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

/**
 * 生成预填充当前设备与系统环境信息的标准 GitHub Issue Markdown 模板
 */
/**
 * 设置页精简分类定义（11 项，3 大语义分组）：
 * 合并原「倍速与睡眠定时」至「播放与外设」、原「问题反馈与建议」至「关于与反馈」子页，
 * 搭配顶置内联搜索栏与分组式紧凑列表，让全量设置近一屏尽览、秒级直达。
 */
enum class SettingsCategory(
    val title: String,
    val subtitle: String,
    val englishTitle: String = title
) {
    APPEARANCE(
        title = "外观与播放样式",
        subtitle = "主题色彩 · 唱片样式 · 屏幕常亮",
        englishTitle = "Appearance"
    ),
    LYRICS(
        title = "歌词显示",
        subtitle = "字号排版 · 逐字流光 · 蓝牙延迟",
        englishTitle = "Lyrics"
    ),
    WIDGETS(
        title = "桌面小组件",
        subtitle = "四规格预览 · 一键添加到桌面",
        englishTitle = "Widgets"
    ),
    AUDIO_QUALITY(
        title = "音质与音效",
        subtitle = "默认音质 · 音效中心 · 音量均衡",
        englishTitle = "Audio & EQ"
    ),
    PLAYBACK_CONTROL(
        title = "播放与外设",
        subtitle = "过渡 · 倍速定时 · USB 独占 · 耳机",
        englishTitle = "Playback"
    ),
    RECOMMENDATION_PREFERENCE(
        title = "推荐偏好",
        subtitle = "推荐模式 · 语种曲风 · 屏蔽名单",
        englishTitle = "Recommendations"
    ),
    CAR_INTERCONNECT(
        title = "车载互联",
        subtitle = "车机识别 · 座舱声学 · 中控歌词",
        englishTitle = "Car Mode"
    ),
    STORAGE(
        title = "存储与缓存",
        subtitle = "缓存清理 · 空间上限 · 本地曲库",
        englishTitle = "Storage & Cache"
    ),
    DOWNLOAD(
        title = "下载管理",
        subtitle = "下载音质 · 保存目录 · 标签写入",
        englishTitle = "Downloads"
    ),
    PERMISSIONS(
        title = "权限管理",
        subtitle = "用途透明说明 · 功能独立开关",
        englishTitle = "Permissions"
    ),
    ABOUT(
        title = "关于与反馈",
        subtitle = "检查更新 · 更新日志 · 问题反馈",
        englishTitle = "About"
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, androidx.compose.animation.ExperimentalAnimationApi::class)
@Composable
fun SettingsScreen(
    viewModel: MusicPlayerViewModel,
    onBackClick: () -> Unit,
    onOpenViperEffect: () -> Unit = {},
    initialCategory: SettingsCategory? = null,
    returnDirectlyFromInitialCategory: Boolean = false
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    // 精准切片订阅设置相关字段，屏蔽歌词行切换、评论数、播放进度、队列变动以及每秒倒计时的睡眠定时，消除设置顶层无谓重组
    val uiState by remember(viewModel) {
        viewModel.uiState.map { st ->
            SettingsPlayerSlice(
                preferredQuality = st.preferredQuality,
                coverStyle = st.coverStyle,
                playerBackgroundStyle = st.playerBackgroundStyle,
                dynamicCoverAccentEnabled = st.dynamicCoverAccentEnabled,
                lyricFontSize = st.lyricFontSize,
                lyricTranslationScale = st.lyricTranslationScale,
                lyricAlignment = st.lyricAlignment,
                lyricWordByWord = st.lyricWordByWord,
                lyricBlurEnabled = st.lyricBlurEnabled,
                lyricKeepScreenOn = st.lyricKeepScreenOn,
                playbackSpeed = st.playbackSpeed,
                playbackPitch = st.playbackPitch,
                linkPitchToSpeed = st.linkPitchToSpeed,
                sleepStopAfterCurrentSong = st.sleepStopAfterCurrentSong,
                sleepPendingStopAtTrackEnd = st.sleepPendingStopAtTrackEnd,
                sleepExitAppOnFinish = st.sleepExitAppOnFinish,
                climaxModeEnabled = st.climaxModeEnabled,
                crossfadeSeconds = st.crossfadeSeconds,
                manualSkipCrossfadeEnabled = st.manualSkipCrossfadeEnabled,
                volumeNormalization = st.volumeNormalization,
                wifiOnlyLossless = st.wifiOnlyLossless,
                pauseOnHeadsetDisconnect = st.pauseOnHeadsetDisconnect,
                audioFocusMode = st.audioFocusMode,
                wiredHeadsetControlEnabled = st.wiredHeadsetControlEnabled,
                swapHeadsetDoubleTripleClick = st.swapHeadsetDoubleTripleClick,
                headsetClickSensitivity = st.headsetClickSensitivity,
                autoPlayOnHeadsetConnect = st.autoPlayOnHeadsetConnect,
                autoPlayOnWiredConnect = st.autoPlayOnWiredConnect,
                autoPlayOnBluetoothConnect = st.autoPlayOnBluetoothConnect,
                bluetoothLyricOffsetEnabled = st.bluetoothLyricOffsetEnabled,
                bluetoothLyricOffsetMs = st.bluetoothLyricOffsetMs,
                isBluetoothAudioConnected = st.isBluetoothAudioConnected,
                autoPlayOnStartup = st.autoPlayOnStartup,
                smoothPlayPauseFade = st.smoothPlayPauseFade,
                motionOrientationPermissionEnabled = st.motionOrientationPermissionEnabled,
                personalFmAutoAppendEnabled = st.personalFmAutoAppendEnabled
            )
        }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(initialValue = viewModel.uiState.value.let { st ->
        SettingsPlayerSlice(
            preferredQuality = st.preferredQuality,
            coverStyle = st.coverStyle,
            playerBackgroundStyle = st.playerBackgroundStyle,
            dynamicCoverAccentEnabled = st.dynamicCoverAccentEnabled,
            lyricFontSize = st.lyricFontSize,
            lyricTranslationScale = st.lyricTranslationScale,
            lyricAlignment = st.lyricAlignment,
            lyricWordByWord = st.lyricWordByWord,
            lyricBlurEnabled = st.lyricBlurEnabled,
            lyricKeepScreenOn = st.lyricKeepScreenOn,
            playbackSpeed = st.playbackSpeed,
            playbackPitch = st.playbackPitch,
            linkPitchToSpeed = st.linkPitchToSpeed,
            sleepStopAfterCurrentSong = st.sleepStopAfterCurrentSong,
            sleepPendingStopAtTrackEnd = st.sleepPendingStopAtTrackEnd,
            sleepExitAppOnFinish = st.sleepExitAppOnFinish,
            climaxModeEnabled = st.climaxModeEnabled,
            crossfadeSeconds = st.crossfadeSeconds,
            manualSkipCrossfadeEnabled = st.manualSkipCrossfadeEnabled,
            volumeNormalization = st.volumeNormalization,
            wifiOnlyLossless = st.wifiOnlyLossless,
            pauseOnHeadsetDisconnect = st.pauseOnHeadsetDisconnect,
            audioFocusMode = st.audioFocusMode,
            wiredHeadsetControlEnabled = st.wiredHeadsetControlEnabled,
            swapHeadsetDoubleTripleClick = st.swapHeadsetDoubleTripleClick,
            headsetClickSensitivity = st.headsetClickSensitivity,
            autoPlayOnHeadsetConnect = st.autoPlayOnHeadsetConnect,
            autoPlayOnWiredConnect = st.autoPlayOnWiredConnect,
            autoPlayOnBluetoothConnect = st.autoPlayOnBluetoothConnect,
            bluetoothLyricOffsetEnabled = st.bluetoothLyricOffsetEnabled,
            bluetoothLyricOffsetMs = st.bluetoothLyricOffsetMs,
            isBluetoothAudioConnected = st.isBluetoothAudioConnected,
            autoPlayOnStartup = st.autoPlayOnStartup,
            smoothPlayPauseFade = st.smoothPlayPauseFade,
            motionOrientationPermissionEnabled = st.motionOrientationPermissionEnabled,
            personalFmAutoAppendEnabled = st.personalFmAutoAppendEnabled
        )
    })
    val preferredQuality = uiState.preferredQuality
    val coverStyle = uiState.coverStyle
    val lyricFontSize = uiState.lyricFontSize
    val lyricTranslationScale = uiState.lyricTranslationScale
    val lyricAlignment = uiState.lyricAlignment
    val lyricWordByWord = uiState.lyricWordByWord
    val lyricBlurEnabled = uiState.lyricBlurEnabled
    val playbackSpeed = uiState.playbackSpeed
    val sleepPendingStopAtTrackEnd = uiState.sleepPendingStopAtTrackEnd
    val crossfadeSeconds = uiState.crossfadeSeconds
    val audioFocusMode = uiState.audioFocusMode
    val bluetoothLyricOffsetEnabled = uiState.bluetoothLyricOffsetEnabled
    val bluetoothLyricOffsetMs = uiState.bluetoothLyricOffsetMs
    val isBluetoothAudioConnected = uiState.isBluetoothAudioConnected
    val personalFmAutoAppendEnabled = uiState.personalFmAutoAppendEnabled

    val cacheSizeBytes by AudioCacheManager.cacheSizeBytes.collectAsStateWithLifecycle()
    val detailedCacheStats by AudioCacheManager.detailedStats.collectAsStateWithLifecycle()
    val carInterconnectState by com.concept.music.service.CarSessionManager.state.collectAsStateWithLifecycle()
    val cacheLimit by AudioCacheManager.cacheLimit.collectAsStateWithLifecycle()
    val downloadConfig by MusicDownloadManager.config.collectAsStateWithLifecycle()
    val localDefaultTab by com.concept.music.data.vip.VipManager.localMusic.defaultTab.collectAsStateWithLifecycle()
    val localOnlineLyricFallback by com.concept.music.data.vip.VipManager.localMusic.onlineLyricFallbackEnabled.collectAsStateWithLifecycle()
    val appVersionInfo = remember(context) { com.concept.music.ui.components.resolveAppVersionInfo(context) }
    val themeMode by ThemeManager.themeMode.collectAsStateWithLifecycle()
    val appLanguageMode by com.concept.music.util.AppLanguageManager.languageMode.collectAsStateWithLifecycle()
    val isEn = com.concept.music.util.LocalIsEnglishUi.current
    val audioEffectState by AudioEffectManager.state.collectAsStateWithLifecycle()
    val permissionState by AppPermissionManager.state.collectAsStateWithLifecycle()
    // 仅在设置一级页轻订阅推荐偏好摘要，绝不在打开设置首页时提前读取红心/全量历史并计算长期听歌画像！
    val recPrefSummaryState by com.concept.music.data.vip.VipManager.recommendationPrefs.uiState.collectAsStateWithLifecycle()
    var recBlacklistTab by rememberSaveable { mutableIntStateOf(0) }
    var recBlacklistExpanded by rememberSaveable { mutableStateOf(false) }
    var showResetImplicitDialog by remember { mutableStateOf(false) }

    var batteryWhitelisted by remember { mutableStateOf(false) }
    var systemAutoRotateEnabled by remember { mutableStateOf(true) }
    var systemPermissionRefreshTick by remember { mutableIntStateOf(0) }
    var wiredAdvancedExpanded by rememberSaveable { mutableStateOf(false) }
    var updateCheckState by remember { mutableStateOf<UpdateCheckResult>(UpdateCheckResult.Idle) }
    val widgetConfig by com.concept.music.widget.BreezeWidgetPrefs.config.collectAsStateWithLifecycle()
    var activeWidgetCount by remember(context) { mutableIntStateOf(0) }

    // 页级探测外接 USB DAC 设备（避免放在 LazyColumn item 内随滚动回收反复触发）
    LaunchedEffect(context) {
        if (!BuildConfig.IS_CAR_FLAVOR) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.concept.music.service.UsbExclusiveAudioManager.refreshConnectedDevices(context)
            }
        }
    }

    // 将 PowerManager / AppWidgetManager / Settings.System / Prefs 跨进程 IPC 全部移至后台 IO 协程，彻底消除打开设置页首帧阻塞
    LaunchedEffect(context, systemPermissionRefreshTick) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.concept.music.widget.BreezeWidgetPrefs.init(context)
            val ignored = isIgnoringBatteryOptimizations(context)
            val widgets = com.concept.music.widget.BreezeWidgetManager.countActiveWidgets(context)
            val autoRotate = runCatching {
                Settings.System.getInt(
                    context.contentResolver,
                    Settings.System.ACCELEROMETER_ROTATION,
                    0
                ) == 1
            }.getOrDefault(true)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                batteryWhitelisted = ignored
                activeWidgetCount = widgets
                systemAutoRotateEnabled = autoRotate
            }
        }
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                systemPermissionRefreshTick += 1
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val adaptiveInfo = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current
    val isMasterDetail = adaptiveInfo.useMasterDetailSettings

    var activeCategoryName by rememberSaveable(initialCategory) { mutableStateOf(initialCategory?.name) }
    var activeSubPageName by rememberSaveable { mutableStateOf(SettingsSubPageTarget.NONE.name) }
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var pendingDetailScrollIndex by remember { mutableStateOf<Int?>(null) }
    var requestedWidgetStudioSizeName by rememberSaveable { mutableStateOf<String?>(null) }
    val pendingWidgetStudioRequest by com.concept.music.MainActivity.openWidgetStudioRequestFlow.collectAsStateWithLifecycle()
    LaunchedEffect(pendingWidgetStudioRequest) {
        val req = pendingWidgetStudioRequest ?: return@LaunchedEffect
        activeSubPageName = SettingsSubPageTarget.NONE.name
        activeCategoryName = SettingsCategory.WIDGETS.name
        requestedWidgetStudioSizeName = req.second
        com.concept.music.MainActivity.openWidgetStudioRequestFlow.value = null
    }
    val activeCategory = remember(activeCategoryName) {
        activeCategoryName?.let { name -> runCatching { SettingsCategory.valueOf(name) }.getOrNull() }
    }
    val activeSubPage = remember(activeSubPageName) {
        runCatching { SettingsSubPageTarget.valueOf(activeSubPageName) }.getOrDefault(SettingsSubPageTarget.NONE)
    }
    val effectiveMasterDetailCategory = activeCategory ?: SettingsCategory.APPEARANCE
    val shouldReturnDirectlyOnBack = returnDirectlyFromInitialCategory &&
        initialCategory != null &&
        activeCategory == initialCategory &&
        activeSubPage == SettingsSubPageTarget.NONE

    // 若权限管理中关闭了「音乐下载与歌词保存」，自动退出并隐藏「下载管理」设置项
    LaunchedEffect(permissionState.musicDownloadEnabled, activeCategory) {
        if (activeCategory == SettingsCategory.DOWNLOAD && !permissionState.musicDownloadEnabled) {
            activeSubPageName = SettingsSubPageTarget.NONE.name
            activeCategoryName = null
        }
    }

    // 处于更新日志、问题反馈、最近下载记录子页面、二级菜单或搜索状态时，系统返回手势逐级退回上一层
    val isCoveredByGlobalOverlay = LocalGlobalOverlayCoversNavContent.current
    BackHandler(
        enabled = !isCoveredByGlobalOverlay && if (isMasterDetail) {
            activeSubPage != SettingsSubPageTarget.NONE || searchQuery.isNotBlank()
        } else {
            (!shouldReturnDirectlyOnBack && (activeCategory != null || activeSubPage != SettingsSubPageTarget.NONE)) ||
                (activeCategory == null && searchQuery.isNotBlank())
        }
    ) {
        when {
            activeSubPage != SettingsSubPageTarget.NONE -> activeSubPageName = SettingsSubPageTarget.NONE.name
            activeCategory != null -> activeCategoryName = null
            searchQuery.isNotBlank() -> searchQuery = ""
        }
    }

    val isRecPrefPageVisible = if (isMasterDetail) {
        effectiveMasterDetailCategory == SettingsCategory.RECOMMENDATION_PREFERENCE
    } else {
        activeCategory == SettingsCategory.RECOMMENDATION_PREFERENCE
    }
    // 锁存推荐偏好控制器：首次进入才惰性初始化（0 冷启动开销），退出二级页滑出动画期间持续存活，杜绝退场瞬间内容闪白
    var hasMountedRecPref by remember { mutableStateOf(false) }
    if (isRecPrefPageVisible && !hasMountedRecPref) {
        hasMountedRecPref = true
    }
    val recPrefController = if (hasMountedRecPref) rememberRecommendationPreferenceController() else null

    LaunchedEffect(Unit) {
        // 首次打开设置页按 30s TTL 轻刷一次缓存统计；返回一级菜单不再重复全盘 walkTopDown()
        AudioCacheManager.refreshCacheSize(context, force = false)
    }
    LaunchedEffect(activeCategory) {
        if (activeCategory == SettingsCategory.STORAGE) {
            AudioCacheManager.refreshCacheSize(context, force = false)
        }
    }

    val masterListState = rememberLazyListState()
    var activeDetailPaneScrolled by remember { mutableStateOf(false) }
    val isMasterDetailTopBarScrolled by remember(isMasterDetail) {
        derivedStateOf {
            activeDetailPaneScrolled || masterListState.canScrollBackward
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
            val selectCategoryAction: (SettingsCategory) -> Unit = { cat ->
                activeSubPageName = SettingsSubPageTarget.NONE.name
                pendingDetailScrollIndex = null
                activeCategoryName = cat.name
            }
            val openSearchEntryAction: (SettingsSearchEntry) -> Unit = { entry ->
                searchQuery = ""
                activeCategoryName = entry.category.name
                activeSubPageName = entry.subPage.name
                pendingDetailScrollIndex = if (entry.subPage == SettingsSubPageTarget.NONE && entry.targetSectionIndex > 0) {
                    entry.targetSectionIndex
                } else {
                    null
                }
            }
            val searchResults by remember(permissionState.musicDownloadEnabled) {
                derivedStateOf {
                    SettingsSearchCatalog.filter(
                        rawQuery = searchQuery,
                        musicDownloadEnabled = permissionState.musicDownloadEnabled
                    )
                }
            }

            val renderMasterMenuList: @Composable (Modifier, SettingsCategory?) -> Unit = { listMod, highlightedCat ->
                val themeShort = if (isEn) {
                    when (themeMode) {
                        AppThemeMode.DARK_ABYSS_BLUE -> "Dark"
                        AppThemeMode.LIGHT_WATERCOLOR -> "Light"
                        AppThemeMode.SYSTEM -> "System"
                    }
                } else {
                    when (themeMode) {
                        AppThemeMode.DARK_ABYSS_BLUE -> "深色"
                        AppThemeMode.LIGHT_WATERCOLOR -> "浅色"
                        AppThemeMode.SYSTEM -> "跟随系统"
                    }
                }
                val coverShort = if (isEn) {
                    when (coverStyle) {
                        CoverStyle.VINYL -> "Vinyl"
                        CoverStyle.SQUARE -> "Square"
                        CoverStyle.IMMERSIVE -> "Immersive"
                    }
                } else {
                    when (coverStyle) {
                        CoverStyle.VINYL -> "黑胶"
                        CoverStyle.SQUARE -> "方形"
                        CoverStyle.IMMERSIVE -> "渐变"
                    }
                }
                val widgetStatusText = if (isEn) {
                    if (activeWidgetCount > 0) "$activeWidgetCount active" else ""
                } else if (activeWidgetCount > 0) {
                    "已添${activeWidgetCount}个"
                } else {
                    widgetConfig.style.label
                }
                val recBlockedCnt = recPrefSummaryState.blockedPreferenceCount + recPrefSummaryState.totalBlacklistCount
                val recStatus = if (isEn) {
                    if (recBlockedCnt > 0) "$recBlockedCnt blocked" else ""
                } else if (recBlockedCnt > 0) {
                    "${recPrefSummaryState.preference.mode.label} · 屏蔽$recBlockedCnt"
                } else {
                    "${recPrefSummaryState.preference.mode.label}模式"
                }
                val focusShortStatus = if (isEn) {
                    when (audioFocusMode) {
                        AudioFocusMode.EXCLUSIVE -> "Exclusive"
                        AudioFocusMode.DUCK -> "Duck"
                        AudioFocusMode.MIX -> "Mix"
                    }
                } else {
                    when (audioFocusMode) {
                        AudioFocusMode.EXCLUSIVE -> "独占播放"
                        AudioFocusMode.DUCK -> "柔和降音"
                        AudioFocusMode.MIX -> "同时播放"
                    }
                }
                val carStatus = if (isEn) {
                    when {
                        carInterconnectState.isCarModeActive -> "Active"
                        !carInterconnectState.featureEnabled -> "Off"
                        carInterconnectState.confirmedCarCount > 0 -> "${carInterconnectState.confirmedCarCount} paired"
                        else -> "Ready"
                    }
                } else {
                    when {
                        carInterconnectState.isCarModeActive -> carInterconnectState.cabinAcousticMode.shortBadge
                        !carInterconnectState.featureEnabled -> "已关闭"
                        carInterconnectState.confirmedCarCount > 0 -> "已绑${carInterconnectState.confirmedCarCount}台"
                        else -> "座舱就绪"
                    }
                }

                LazyColumn(
                    state = masterListState,
                    modifier = listMod,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 128.dp, top = 6.dp)
                ) {
                    item(key = "settings_search_bar", contentType = "settings_search") {
                        SettingsSearchBar(
                            query = searchQuery,
                            onQueryChange = { searchQuery = it }
                        )
                    }

                    if (searchQuery.isNotBlank()) {
                        if (searchResults.isEmpty()) {
                            item(key = "settings_search_empty", contentType = "settings_empty") {
                                SettingsGroupedCard {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 20.dp, vertical = 28.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Rounded.SearchOff,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                                            modifier = Modifier.size(30.dp)
                                        )
                                        Text(
                                            text = if (isEn) "No matching settings for \"${searchQuery.trim()}\"" else "未找到包含「${searchQuery.trim()}」的设置项",
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = if (isEn) "Try: language, crossfade, theme, quality, EQ, sleep, cache" else "可尝试搜索：黑胶、音质、均衡器、定时、蓝牙延迟、缓存、反馈",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontSize = 11.8.sp
                                        )
                                    }
                                }
                            }
                        } else {
                            item(key = "settings_search_hdr", contentType = "settings_group_hdr") {
                                SettingsGroupHeader(title = if (isEn) "${searchResults.size} matching settings" else "找到 ${searchResults.size} 项相关设置")
                            }
                            item(key = "settings_search_card", contentType = "settings_group_card") {
                                SettingsGroupedCard {
                                    searchResults.forEachIndexed { idx, entry ->
                                        if (idx > 0) SettingsGroupedDivider()
                                        SettingsSearchResultRow(
                                            entry = entry,
                                            onClick = { openSearchEntryAction(entry) }
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        // ==================== 组 1：外观与显示 ====================
                        item(key = "grp_display", contentType = "settings_group_card") {
                            Column {
                                SettingsGroupHeader(title = if (isEn) "Display" else "外观与显示")
                                SettingsGroupedCard {
                                    SettingsGroupedMenuRow(
                                        category = SettingsCategory.APPEARANCE,
                                        icon = Icons.Rounded.Palette,
                                        accentColor = ConceptVioletAccent,
                                        statusText = if (isEn) "$themeShort · EN" else "$themeShort · $coverShort",
                                        selected = highlightedCat == SettingsCategory.APPEARANCE,
                                        onClick = { selectCategoryAction(SettingsCategory.APPEARANCE) }
                                    )
                                    SettingsGroupedDivider()
                                    val alignShort = if (isEn) {
                                        when (lyricAlignment) {
                                            LyricAlignment.LEFT -> "Left"
                                            LyricAlignment.CENTER -> "Center"
                                            LyricAlignment.RIGHT -> "Right"
                                        }
                                    } else lyricAlignment.label
                                    SettingsGroupedMenuRow(
                                        category = SettingsCategory.LYRICS,
                                        icon = Icons.Rounded.Lyrics,
                                        accentColor = ConceptCyanAccent,
                                        statusText = "${lyricFontSize.toInt()}sp · $alignShort",
                                        selected = highlightedCat == SettingsCategory.LYRICS,
                                        onClick = { selectCategoryAction(SettingsCategory.LYRICS) }
                                    )
                                    SettingsGroupedDivider()
                                    SettingsGroupedMenuRow(
                                        category = SettingsCategory.WIDGETS,
                                        icon = Icons.Rounded.Widgets,
                                        accentColor = ConceptPrimary,
                                        statusText = widgetStatusText,
                                        selected = highlightedCat == SettingsCategory.WIDGETS,
                                        onClick = { selectCategoryAction(SettingsCategory.WIDGETS) }
                                    )
                                }
                            }
                        }

                        // ==================== 组 2：音频与播放 ====================
                        item(key = "grp_audio_playback", contentType = "settings_group_card") {
                            // 局部隔离睡眠定时每秒倒计时订阅，杜绝整个 SettingsScreen 每秒重组
                            val liveSleepSec by remember(viewModel) {
                                viewModel.uiState.map { it.sleepTimerRemainingSec }.distinctUntilChanged()
                            }.collectAsStateWithLifecycle(initialValue = viewModel.uiState.value.sleepTimerRemainingSec)
                            val playbackStatusText = if (isEn) {
                                when {
                                    liveSleepSec > 0L -> "${liveSleepSec / 60}m ${liveSleepSec % 60}s"
                                    sleepPendingStopAtTrackEnd -> "End of track"
                                    crossfadeSeconds > 0 -> "Crossfade ${crossfadeSeconds}s"
                                    abs(playbackSpeed - 1.0f) > 0.01f -> String.format(Locale.getDefault(), "%.2fx", playbackSpeed)
                                    else -> focusShortStatus
                                }
                            } else {
                                when {
                                    liveSleepSec > 0L -> "定时 ${liveSleepSec / 60}分${liveSleepSec % 60}秒"
                                    sleepPendingStopAtTrackEnd -> "播完本首停"
                                    abs(playbackSpeed - 1.0f) > 0.01f -> String.format(Locale.getDefault(), "%.2fx", playbackSpeed)
                                    else -> focusShortStatus
                                }
                            }

                            Column {
                                SettingsGroupHeader(title = if (isEn) "Audio & Playback" else "音频与播放")
                                SettingsGroupedCard {
                                    SettingsGroupedMenuRow(
                                        category = SettingsCategory.AUDIO_QUALITY,
                                        icon = Icons.Rounded.HighQuality,
                                        accentColor = ConceptMintAccent,
                                        statusText = if (isEn) {
                                            if (audioEffectState.isEnabled) "${preferredQuality.shortBadge} · EQ" else preferredQuality.shortBadge
                                        } else {
                                            if (audioEffectState.isEnabled) "${preferredQuality.shortBadge} · 蝰蛇开" else preferredQuality.shortBadge
                                        },
                                        selected = highlightedCat == SettingsCategory.AUDIO_QUALITY,
                                        onClick = { selectCategoryAction(SettingsCategory.AUDIO_QUALITY) }
                                    )
                                    SettingsGroupedDivider()
                                    SettingsGroupedMenuRow(
                                        category = SettingsCategory.PLAYBACK_CONTROL,
                                        icon = Icons.Rounded.Headphones,
                                        accentColor = ConceptCoralAccent,
                                        statusText = playbackStatusText,
                                        selected = highlightedCat == SettingsCategory.PLAYBACK_CONTROL,
                                        onClick = { selectCategoryAction(SettingsCategory.PLAYBACK_CONTROL) }
                                    )
                                    SettingsGroupedDivider()
                                    SettingsGroupedMenuRow(
                                        category = SettingsCategory.RECOMMENDATION_PREFERENCE,
                                        icon = Icons.Rounded.Tune,
                                        accentColor = ConceptMintAccent,
                                        statusText = recStatus,
                                        selected = highlightedCat == SettingsCategory.RECOMMENDATION_PREFERENCE,
                                        onClick = { selectCategoryAction(SettingsCategory.RECOMMENDATION_PREFERENCE) }
                                    )
                                    if (!BuildConfig.IS_TABLET_FLAVOR) {
                                        SettingsGroupedDivider()
                                        SettingsGroupedMenuRow(
                                            category = SettingsCategory.CAR_INTERCONNECT,
                                            icon = Icons.Rounded.DirectionsCar,
                                            accentColor = ConceptCyanAccent,
                                            statusText = carStatus,
                                            selected = highlightedCat == SettingsCategory.CAR_INTERCONNECT,
                                            onClick = { selectCategoryAction(SettingsCategory.CAR_INTERCONNECT) }
                                        )
                                    }
                                }
                            }
                        }

                        // ==================== 组 3：存储与系统 ====================
                        item(key = "grp_system", contentType = "settings_group_card") {
                            val permEnabledCnt = permissionState.enabledCount
                            val permTotalCnt = permissionState.totalCount
                            Column {
                                SettingsGroupHeader(title = if (isEn) "Storage & System" else "存储与系统")
                                SettingsGroupedCard {
                                    SettingsGroupedMenuRow(
                                        category = SettingsCategory.STORAGE,
                                        icon = Icons.Rounded.Storage,
                                        accentColor = ConceptAmberAccent,
                                        statusText = AudioCacheManager.formatSize(cacheSizeBytes),
                                        selected = highlightedCat == SettingsCategory.STORAGE,
                                        onClick = { selectCategoryAction(SettingsCategory.STORAGE) }
                                    )
                                    if (permissionState.musicDownloadEnabled) {
                                        SettingsGroupedDivider()
                                        SettingsGroupedMenuRow(
                                            category = SettingsCategory.DOWNLOAD,
                                            icon = Icons.Rounded.Download,
                                            accentColor = ConceptCyanAccent,
                                            statusText = downloadConfig.defaultDownloadQuality.shortBadge,
                                            selected = highlightedCat == SettingsCategory.DOWNLOAD,
                                            onClick = { selectCategoryAction(SettingsCategory.DOWNLOAD) }
                                        )
                                    }
                                    SettingsGroupedDivider()
                                    SettingsGroupedMenuRow(
                                        category = SettingsCategory.PERMISSIONS,
                                        icon = Icons.Rounded.VerifiedUser,
                                        accentColor = ConceptMintAccent,
                                        statusText = "$permEnabledCnt/$permTotalCnt",
                                        selected = highlightedCat == SettingsCategory.PERMISSIONS,
                                        onClick = { selectCategoryAction(SettingsCategory.PERMISSIONS) }
                                    )
                                    SettingsGroupedDivider()
                                    SettingsGroupedMenuRow(
                                        category = SettingsCategory.ABOUT,
                                        icon = Icons.Rounded.Info,
                                        accentColor = ConceptPrimary,
                                        statusText = appVersionInfo.displayVersion,
                                        selected = highlightedCat == SettingsCategory.ABOUT,
                                        onClick = { selectCategoryAction(SettingsCategory.ABOUT) }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            val renderDetailCategoryPane: @Composable (Modifier, SettingsCategory, SettingsSubPageTarget, androidx.compose.foundation.lazy.LazyListState) -> Unit = { detailMod, category, subPage, listState ->
                LaunchedEffect(category, subPage, pendingDetailScrollIndex) {
                    val targetIdx = pendingDetailScrollIndex
                    if (subPage == SettingsSubPageTarget.NONE && targetIdx != null && targetIdx > 0) {
                        runCatching { listState.animateScrollToItem(targetIdx) }
                        pendingDetailScrollIndex = null
                    }
                }
                LazyColumn(
                    state = listState,
                    modifier = detailMod,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(bottom = 140.dp, top = 8.dp)
                ) {
                        when (category) {
                            SettingsCategory.APPEARANCE -> {
                                settingsAppearanceSectionItems(
                                    uiState = uiState,
                                    viewModel = viewModel,
                                    context = context,
                                    isEn = isEn,
                                    themeMode = themeMode,
                                    appLanguageMode = appLanguageMode
                                )
                            }

                            SettingsCategory.WIDGETS -> {
                                item {
                                    SettingsWidgetStudioSection(
                                        viewModel = viewModel,
                                        requestedSizeClassName = requestedWidgetStudioSizeName
                                    )
                                }
                            }

                            SettingsCategory.RECOMMENDATION_PREFERENCE -> {
                                if (recPrefController != null) {
                                    recommendationPreferenceDetailItems(
                                        prefState = recPrefController.prefState,
                                        tasteSummary = recPrefController.tasteSummary,
                                        blacklistTab = recBlacklistTab,
                                        onBlacklistTabChange = { recBlacklistTab = it },
                                        blacklistExpanded = recBlacklistExpanded,
                                        onBlacklistExpandedChange = { recBlacklistExpanded = it },
                                        onRequestResetImplicitDialog = { showResetImplicitDialog = true },
                                        onSyncCloudNow = recPrefController.onSyncCloudNow,
                                        onSelectMode = recPrefController.onSelectMode,
                                        onChangeSongLangWeight = recPrefController.onChangeSongLangWeight,
                                        onToggleStyleTag = recPrefController.onToggleStyleTag,
                                        onRemoveBlacklist = recPrefController.onRemoveBlacklist,
                                        autoAppendEnabled = personalFmAutoAppendEnabled,
                                        onSetAutoAppendEnabled = { viewModel.setPersonalFmAutoAppendEnabled(it) }
                                    )
                                }
                            }

                            SettingsCategory.AUDIO_QUALITY -> {
                                settingsAudioQualitySectionItems(
                                    uiState = uiState,
                                    viewModel = viewModel,
                                    context = context,
                                    isEn = isEn,
                                    audioEffectState = audioEffectState,
                                    carInterconnectState = carInterconnectState,
                                    onOpenViperEffect = onOpenViperEffect
                                )
                            }

                            SettingsCategory.PLAYBACK_CONTROL -> {
                                settingsPlaybackControlSectionItems(
                                    uiState = uiState,
                                    viewModel = viewModel,
                                    context = context,
                                    isEn = isEn,
                                    systemAutoRotateEnabled = systemAutoRotateEnabled,
                                    wiredAdvancedExpanded = wiredAdvancedExpanded,
                                    onToggleWiredAdvancedExpanded = { wiredAdvancedExpanded = !wiredAdvancedExpanded }
                                )
                            }

                            SettingsCategory.LYRICS -> {
                                item {
                                    SettingsSectionCard(
                                        title = if (isEn) "Lyrics Style" else "歌词排版与视觉",
                                        icon = Icons.Rounded.Lyrics
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = if (isEn) "Font Size" else "全屏歌词字号",
                                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "${lyricFontSize.toInt()} sp",
                                                color = ConceptPrimary,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                        Slider(
                                            value = lyricFontSize,
                                            onValueChange = { viewModel.setLyricFontSize(it) },
                                            valueRange = 18f..34f,
                                            steps = 7,
                                            colors = SliderDefaults.colors(thumbColor = ConceptPrimary, activeTrackColor = ConceptPrimary)
                                        )

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = if (isEn) "Translation Scale" else "译文与注音字号比例",
                                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "${(lyricTranslationScale * 100).roundToInt()}%",
                                                color = ConceptPrimary,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                        Slider(
                                            value = lyricTranslationScale,
                                            onValueChange = { viewModel.setLyricTranslationScale(it) },
                                            valueRange = 0.65f..0.95f,
                                            colors = SliderDefaults.colors(thumbColor = ConceptPrimary, activeTrackColor = ConceptPrimary)
                                        )

                                        FlowRow(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(
                                                text = if (isEn) "Alignment" else "歌词对齐方式",
                                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                                modifier = Modifier
                                                    .align(Alignment.CenterVertically)
                                                    .padding(end = 8.dp)
                                            )
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                modifier = Modifier.align(Alignment.CenterVertically)
                                            ) {
                                                LyricAlignment.entries.forEach { align ->
                                                    val alignLabel = if (isEn) {
                                                        when (align) {
                                                            LyricAlignment.LEFT -> "Left"
                                                            LyricAlignment.CENTER -> "Center"
                                                            LyricAlignment.RIGHT -> "Right"
                                                        }
                                                    } else align.label
                                                    ConceptBorderlessChoicePill(
                                                        selected = lyricAlignment == align,
                                                        label = alignLabel,
                                                        accentColor = ConceptCyanAccent,
                                                        onClick = { viewModel.setLyricAlignment(align) }
                                                    )
                                                }
                                            }
                                        }

                                        HorizontalDivider(
                                            modifier = Modifier.padding(vertical = 12.dp),
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        )

                                        SettingToggleRow(
                                            title = if (isEn) "Word-by-Word Lyrics" else "逐字流光歌词",
                                            subtitle = if (isEn) "" else "开启逐字同步渐变高亮，关闭则切换整行高亮更省电",
                                            checked = lyricWordByWord,
                                            onCheckedChange = { viewModel.setLyricWordByWord(it) }
                                        )

                                        Spacer(modifier = Modifier.height(10.dp))

                                        SettingToggleRow(
                                            title = if (isEn) "Depth Blur" else "阶梯景深模糊",
                                            subtitle = if (isEn) "" else "非当前演唱的歌词随距离自然柔和虚化",
                                            checked = lyricBlurEnabled,
                                            onCheckedChange = { viewModel.setLyricBlurEnabled(it) }
                                        )
                                    }
                                }

                                item {
                                    SettingsSectionCard(
                                        title = if (isEn) "Bluetooth Lyric Sync" else "蓝牙耳机/音箱歌词延迟校准",
                                        icon = Icons.Rounded.BluetoothAudio
                                    ) {
                                        BluetoothLyricCompensationSection(
                                            enabled = bluetoothLyricOffsetEnabled,
                                            offsetMs = bluetoothLyricOffsetMs,
                                            isBluetoothConnected = isBluetoothAudioConnected,
                                            onEnabledChange = { viewModel.setBluetoothLyricOffsetEnabled(it) },
                                            onOffsetChange = { viewModel.setBluetoothLyricOffsetMs(it) }
                                        )
                                    }
                                }
                            }

                            SettingsCategory.STORAGE -> {
                                item {
                                    StorageAndCacheSectionContent(
                                        context = context,
                                        totalBytes = cacheSizeBytes,
                                        stats = detailedCacheStats,
                                        cacheLimit = cacheLimit
                                    )
                                }

                                item {
                                    SettingsSectionCard(
                                        title = if (isEn) "Local & Cloud Preferences" else "本地与云盘曲库偏好",
                                        icon = Icons.Rounded.LibraryMusic
                                    ) {
                                        Text(
                                            text = if (isEn) "Default Tab" else "「本地/云盘」默认打开页面",
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                                        )
                                        if (!isEn) {
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                text = "从「我的」进入本地/云盘时默认展示的页面，也可随时在页面右上角切换",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                fontSize = 11.5.sp
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(10.dp))
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            com.concept.music.data.model.LocalCloudDefaultTab.entries.forEach { tab ->
                                                val tabLabel = if (isEn) {
                                                    when (tab) {
                                                        com.concept.music.data.model.LocalCloudDefaultTab.LOCAL -> "Local"
                                                        com.concept.music.data.model.LocalCloudDefaultTab.CLOUD -> "Cloud"
                                                    }
                                                } else tab.label
                                                ConceptBorderlessChoicePill(
                                                    selected = localDefaultTab == tab,
                                                    label = tabLabel,
                                                    accentColor = ConceptCyanAccent,
                                                    onClick = {
                                                        com.concept.music.data.vip.VipManager.localMusic.setDefaultTab(tab)
                                                        Toast.makeText(context, if (isEn) "Default: $tabLabel" else "默认显示页已设为「${tab.label}」", Toast.LENGTH_SHORT).show()
                                                    }
                                                )
                                            }
                                        }

                                        HorizontalDivider(
                                            modifier = Modifier.padding(vertical = 12.dp),
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        )

                                        SettingToggleRow(
                                            title = if (isEn) "Online Lyrics Fallback for Local" else "本地歌曲缺歌词时自动联网查找",
                                            subtitle = if (isEn) "" else "优先读取本地自带或已绑定的歌词，没有时自动联网匹配逐字同步歌词",
                                            checked = localOnlineLyricFallback,
                                            onCheckedChange = { enabled ->
                                                com.concept.music.data.vip.VipManager.localMusic.setOnlineLyricFallbackEnabled(enabled)
                                            }
                                        )
                                    }
                                }
                            }

                            SettingsCategory.DOWNLOAD -> {
                                item {
                                    if (subPage == SettingsSubPageTarget.DOWNLOAD_HISTORY) {
                                        DownloadHistorySubPageContent()
                                    } else {
                                        DownloadSettingsSectionContent(
                                            context = context,
                                            refreshTick = systemPermissionRefreshTick,
                                            onOpenDownloadHistory = { activeSubPageName = SettingsSubPageTarget.DOWNLOAD_HISTORY.name }
                                        )
                                    }
                                }
                            }

                            SettingsCategory.PERMISSIONS -> {
                                item {
                                    PermissionsSectionContent(
                                        context = context,
                                        permissionState = permissionState,
                                        refreshTick = systemPermissionRefreshTick,
                                        onTogglePermission = { type, enabled ->
                                            viewModel.setAppPermissionEnabled(type, enabled)
                                            val stateLabel = if (enabled) "已开启" else "已关闭"
                                            Toast.makeText(
                                                context,
                                                "$stateLabel「${type.title}」权限",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        },
                                        onEnableAll = {
                                            viewModel.restoreDefaultCorePermissions()
                                            Toast.makeText(context, "已恢复开启全部默认核心权限", Toast.LENGTH_SHORT).show()
                                        }
                                    )
                                }
                            }

                            SettingsCategory.ABOUT -> {
                                item {
                                    when (subPage) {
                                        SettingsSubPageTarget.CHANGELOG -> {
                                            ChangelogSubPageContent(appVersionInfo = appVersionInfo)
                                        }
                                        SettingsSubPageTarget.FEEDBACK -> {
                                            FeedbackGuideSectionContent(context = context)
                                        }
                                        else -> {
                                            AboutAppSectionContent(
                                                context = context,
                                                appVersionInfo = appVersionInfo,
                                                updateState = updateCheckState,
                                                onOpenChangelog = { activeSubPageName = SettingsSubPageTarget.CHANGELOG.name },
                                                onOpenFeedback = { activeSubPageName = SettingsSubPageTarget.FEEDBACK.name },
                                                onTriggerCheckUpdate = {
                                                    if (updateCheckState !is UpdateCheckResult.Checking) {
                                                        updateCheckState = UpdateCheckResult.Checking
                                                        coroutineScope.launch {
                                                            val res = checkGitHubLatestRelease(appVersionInfo.rawVersionName)
                                                            updateCheckState = res
                                                            when (res) {
                                                                is UpdateCheckResult.UpToDate -> {
                                                                    Toast.makeText(context, "当前已是最新版本 (${res.versionText})", Toast.LENGTH_SHORT).show()
                                                                }
                                                                is UpdateCheckResult.HasUpdate -> {
                                                                    Toast.makeText(context, "发现新版本：${res.latestVersion}", Toast.LENGTH_SHORT).show()
                                                                }
                                                                is UpdateCheckResult.Error -> {
                                                                    Toast.makeText(context, res.message, Toast.LENGTH_SHORT).show()
                                                                }
                                                                else -> {}
                                                            }
                                                        }
                                                    }
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            SettingsCategory.CAR_INTERCONNECT -> {
                                item {
                                    SettingsCarInterconnectSection(
                                        onSyncLyricOffset = { viewModel.notifyCarLyricOffsetChanged() },
                                        onOpenPermissions = { selectCategoryAction(SettingsCategory.PERMISSIONS) }
                                    )
                                }
                            }
                        }
                }
            }

            if (isMasterDetail) {
                // 平板横屏左右并排分栏（Master-Detail）：保持统一顶栏与左栏一级菜单、右栏详情淡变切换
                ConceptStageBackground(modifier = Modifier.fillMaxSize()) {
                    Scaffold(
                        topBar = {
                            com.concept.music.ui.theme.ConceptScrollAwareTopBarContainer(
                                isScrolled = isMasterDetailTopBarScrolled
                            ) {
                                TopAppBar(
                                    title = {
                                        Text(
                                            text = if (isEn) {
                                                when (activeSubPage) {
                                                    SettingsSubPageTarget.CHANGELOG -> "Changelog"
                                                    SettingsSubPageTarget.DOWNLOAD_HISTORY -> "Download History"
                                                    SettingsSubPageTarget.FEEDBACK -> "Feedback"
                                                    SettingsSubPageTarget.NONE -> "Settings · ${effectiveMasterDetailCategory.englishTitle}"
                                                }
                                            } else {
                                                when (activeSubPage) {
                                                    SettingsSubPageTarget.CHANGELOG -> "更新日志"
                                                    SettingsSubPageTarget.DOWNLOAD_HISTORY -> "最近下载记录"
                                                    SettingsSubPageTarget.FEEDBACK -> "问题反馈与建议"
                                                    SettingsSubPageTarget.NONE -> "设置 · ${effectiveMasterDetailCategory.title}"
                                                }
                                            },
                                            style = MaterialTheme.typography.titleMedium.copy(
                                                fontWeight = FontWeight.ExtraBold,
                                                fontSize = 18.sp
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    },
                                    navigationIcon = {
                                        IconButton(
                                            onClick = {
                                                if (activeSubPage != SettingsSubPageTarget.NONE) {
                                                    activeSubPageName = SettingsSubPageTarget.NONE.name
                                                } else {
                                                    onBackClick()
                                                }
                                            }
                                        ) {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                                contentDescription = "返回"
                                            )
                                        }
                                    },
                                    colors = TopAppBarDefaults.topAppBarColors(
                                        containerColor = Color.Transparent
                                    )
                                )
                            }
                        },
                        containerColor = Color.Transparent
                    ) { innerPadding ->
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(innerPadding)
                                .padding(horizontal = 22.dp),
                            horizontalArrangement = Arrangement.spacedBy(22.dp)
                        ) {
                            renderMasterMenuList(
                                Modifier
                                    .width(if (adaptiveInfo.widthDp >= 960) 372.dp else 336.dp)
                                    .fillMaxHeight(),
                                effectiveMasterDetailCategory
                            )

                            val detailTransitionState = Pair(effectiveMasterDetailCategory, activeSubPage)
                            val settingsReducedMotion = LocalReducedMotionEnabled.current
                            AnimatedContent(
                                targetState = detailTransitionState,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                                transitionSpec = {
                                    ContentTransform(
                                        targetContentEnter = fadeIn(
                                            tween(if (settingsReducedMotion) 90 else 220, delayMillis = if (settingsReducedMotion) 0 else 25, easing = ConceptMotion.EmphasizedDecelerate)
                                        ),
                                        initialContentExit = fadeOut(
                                            tween(if (settingsReducedMotion) 80 else 140, easing = ConceptMotion.EmphasizedAccelerate)
                                        ),
                                        sizeTransform = SizeTransform(clip = false) { _, _ -> snap() }
                                    )
                                },
                                label = "MasterDetailRightPaneTransition"
                            ) { paneState ->
                                val (cat, subPage) = paneState
                                val paneListState = rememberLazyListState()
                                LaunchedEffect(paneListState, paneState, detailTransitionState) {
                                    if (paneState == detailTransitionState) {
                                        snapshotFlow { paneListState.canScrollBackward }
                                            .collect { activeDetailPaneScrolled = it }
                                    }
                                }
                                renderDetailCategoryPane(
                                    Modifier.fillMaxSize(),
                                    cat,
                                    subPage,
                                    paneListState
                                )
                            }
                        }
                    }
                }
            } else {
                // 单栏/竖屏整页级空间路由转场（严格对标日推等 NavHost 独立页）：
                // 每层级自带完整不透明 ConceptStageBackground + TopAppBar + 左侧 12dp 柔和投影 + 底层微暗景深，
                // 并显式绑定 targetContentZIndex = depth.toFloat()，彻底消除透明文字穿透、标题硬切与返回首帧层级闪屏。
                val subPageTransitionState = Pair(activeCategory, activeSubPage)
                val settingsReducedMotion = LocalReducedMotionEnabled.current
                val isDarkStage = LocalIsDarkTheme.current

                AnimatedContent(
                    targetState = subPageTransitionState,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                    transitionSpec = {
                        fun depth(state: Pair<SettingsCategory?, SettingsSubPageTarget>): Int = when {
                            state.second != SettingsSubPageTarget.NONE -> 2
                            state.first != null -> 1
                            else -> 0
                        }
                        val targetDepth = depth(targetState)
                        val initialDepth = depth(initialState)
                        if (settingsReducedMotion) {
                            ContentTransform(
                                targetContentEnter = fadeIn(tween(90)),
                                initialContentExit = fadeOut(tween(80)),
                                targetContentZIndex = targetDepth.toFloat(),
                                sizeTransform = SizeTransform(clip = false) { _, _ -> snap() }
                            )
                        } else if (targetDepth > initialDepth) {
                            ContentTransform(
                                targetContentEnter = slideInHorizontally(
                                    initialOffsetX = { fullWidth -> fullWidth },
                                    animationSpec = ConceptMotion.spatialPageOffsetSpring()
                                ),
                                initialContentExit = slideOutHorizontally(
                                    targetOffsetX = { fullWidth -> -(fullWidth * 0.24f).toInt() },
                                    animationSpec = ConceptMotion.spatialPageOffsetSpring()
                                ),
                                targetContentZIndex = targetDepth.toFloat(),
                                sizeTransform = SizeTransform(clip = false) { _, _ -> snap() }
                            )
                        } else {
                            ContentTransform(
                                targetContentEnter = slideInHorizontally(
                                    initialOffsetX = { fullWidth -> -(fullWidth * 0.24f).toInt() },
                                    animationSpec = ConceptMotion.spatialPageExitOffsetSpring()
                                ),
                                initialContentExit = slideOutHorizontally(
                                    targetOffsetX = { fullWidth -> fullWidth },
                                    animationSpec = ConceptMotion.spatialPageExitOffsetSpring()
                                ),
                                targetContentZIndex = targetDepth.toFloat(),
                                sizeTransform = SizeTransform(clip = false) { _, _ -> snap() }
                            )
                        }
                    },
                    label = "SettingsSubPageTransition"
                ) { (category, subPage) ->
                    val pageDepth = when {
                        subPage != SettingsSubPageTarget.NONE -> 2
                        category != null -> 1
                        else -> 0
                    }
                    val targetScrim = if (isDarkStage) 0.18f else 0.08f
                    val scrimAlphaState = transition.animateFloat(
                        transitionSpec = {
                            tween(
                                durationMillis = if (settingsReducedMotion) 80 else ConceptMotion.PAGE_ENTER_DURATION_MS,
                                easing = ConceptMotion.EmphasizedDecelerate
                            )
                        },
                        label = "settingsSubPageScrim"
                    ) { state ->
                        if (state == EnterExitState.PostExit) targetScrim else 0f
                    }
                    val edgeShadowAlphaState = transition.animateFloat(
                        transitionSpec = {
                            tween(
                                durationMillis = if (settingsReducedMotion) 70 else ConceptMotion.PAGE_EXIT_DURATION_MS,
                                easing = ConceptMotion.EmphasizedDecelerate
                            )
                        },
                        label = "settingsSubPageEdgeShadow"
                    ) { state ->
                        if (!settingsReducedMotion && pageDepth > 0 && state != EnterExitState.Visible) 1f else 0f
                    }
                    val pageListState = if (category == null) masterListState else rememberLazyListState()
                    val isPageScrolled by remember(pageListState) {
                        derivedStateOf { pageListState.canScrollBackward }
                    }
                    val pageTitle = if (isEn) {
                        when {
                            subPage == SettingsSubPageTarget.CHANGELOG -> "Changelog"
                            subPage == SettingsSubPageTarget.DOWNLOAD_HISTORY -> "Download History"
                            subPage == SettingsSubPageTarget.FEEDBACK -> "Feedback"
                            category != null -> category.englishTitle
                            else -> "Settings"
                        }
                    } else {
                        when {
                            subPage == SettingsSubPageTarget.CHANGELOG -> "更新日志"
                            subPage == SettingsSubPageTarget.DOWNLOAD_HISTORY -> "最近下载记录"
                            subPage == SettingsSubPageTarget.FEEDBACK -> "问题反馈与建议"
                            category != null -> category.title
                            else -> "设置"
                        }
                    }
                    val sidePad = if (adaptiveInfo.isLargeScreenDevice) 24.dp else 16.dp
                    val maxCardW = if (adaptiveInfo.isLargeScreenDevice) 820.dp else androidx.compose.ui.unit.Dp.Unspecified

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
                            .drawWithContent {
                                val edgeAlpha = edgeShadowAlphaState.value
                                if (edgeAlpha > 0.01f) {
                                    val shadowW = 12.dp.toPx()
                                    drawRect(
                                        brush = Brush.horizontalGradient(
                                            colors = listOf(
                                                Color.Transparent,
                                                Color.Black.copy(alpha = (if (isDarkStage) 0.22f else 0.10f) * edgeAlpha)
                                            ),
                                            startX = -shadowW,
                                            endX = 0f
                                        ),
                                        topLeft = androidx.compose.ui.geometry.Offset(-shadowW, 0f),
                                        size = androidx.compose.ui.geometry.Size(shadowW, size.height)
                                    )
                                }
                                drawContent()
                                val scrim = scrimAlphaState.value
                                if (scrim > 0.005f) {
                                    drawRect(color = Color.Black.copy(alpha = scrim))
                                }
                            }
                    ) {
                        ConceptStageBackground(modifier = Modifier.fillMaxSize()) {
                            Scaffold(
                                topBar = {
                                    com.concept.music.ui.theme.ConceptScrollAwareTopBarContainer(
                                        isScrolled = isPageScrolled
                                    ) {
                                        TopAppBar(
                                            title = {
                                                Text(
                                                    text = pageTitle,
                                                    style = MaterialTheme.typography.titleMedium.copy(
                                                        fontWeight = FontWeight.ExtraBold,
                                                        fontSize = 18.sp
                                                    ),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            },
                                            navigationIcon = {
                                                IconButton(
                                                    onClick = {
                                                        when {
                                                            subPage != SettingsSubPageTarget.NONE -> activeSubPageName = SettingsSubPageTarget.NONE.name
                                                            returnDirectlyFromInitialCategory && initialCategory != null && category == initialCategory -> onBackClick()
                                                            category != null -> activeCategoryName = null
                                                            else -> onBackClick()
                                                        }
                                                    }
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                                        contentDescription = "返回"
                                                    )
                                                }
                                            },
                                            colors = TopAppBarDefaults.topAppBarColors(
                                                containerColor = Color.Transparent
                                            )
                                        )
                                    }
                                },
                                containerColor = Color.Transparent
                            ) { pageInnerPadding ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(pageInnerPadding),
                                    contentAlignment = Alignment.TopCenter
                                ) {
                                    val contentMod = Modifier
                                        .then(if (maxCardW != androidx.compose.ui.unit.Dp.Unspecified) Modifier.widthIn(max = maxCardW) else Modifier)
                                        .fillMaxSize()
                                        .padding(horizontal = sidePad)
                                    if (category == null) {
                                        renderMasterMenuList(contentMod, null)
                                    } else {
                                        renderDetailCategoryPane(
                                            contentMod,
                                            category,
                                            subPage,
                                            pageListState
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

        if (showResetImplicitDialog) {
            AlertDialog(
                onDismissRequest = { showResetImplicitDialog = false },
                shape = RoundedCornerShape(24.dp),
                containerColor = conceptSheetContainerColor(),
                titleContentColor = MaterialTheme.colorScheme.onSurface,
                textContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                tonalElevation = 0.dp,
                title = {
                    Text(
                        text = "重置口味记录？",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 17.sp
                        )
                    )
                },
                text = {
                    Text(
                        text = "将清空本机口味总结、时段微调与跳过记录，并立即刷新「猜你喜欢」。\n\n听歌排行、我喜欢歌单、手动设置的偏好与屏蔽名单不受影响。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 19.sp
                    )
                },
                dismissButton = {
                    TextButton(
                        onClick = { showResetImplicitDialog = false },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.height(40.dp)
                    ) {
                        Text(
                            text = "取消",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                },
                confirmButton = {
                    FilledTonalButton(
                        onClick = {
                            showResetImplicitDialog = false
                            recPrefController?.onResetImplicitWeights?.invoke()
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = ConceptCoralAccent.copy(alpha = 0.16f),
                            contentColor = ConceptCoralAccent
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                        modifier = Modifier.height(40.dp)
                    ) {
                        Text(
                            text = "确认重置",
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            )
        }
    }
}

@Immutable
internal data class SettingsPlayerSlice(
    val preferredQuality: AudioQuality,
    val coverStyle: CoverStyle,
    val playerBackgroundStyle: PlayerBackgroundStyle,
    val dynamicCoverAccentEnabled: Boolean,
    val lyricFontSize: Float,
    val lyricTranslationScale: Float,
    val lyricAlignment: LyricAlignment,
    val lyricWordByWord: Boolean,
    val lyricBlurEnabled: Boolean,
    val lyricKeepScreenOn: Boolean,
    val playbackSpeed: Float,
    val playbackPitch: Float,
    val linkPitchToSpeed: Boolean,
    val sleepStopAfterCurrentSong: Boolean,
    val sleepPendingStopAtTrackEnd: Boolean,
    val sleepExitAppOnFinish: Boolean,
    val climaxModeEnabled: Boolean,
    val crossfadeSeconds: Int,
    val manualSkipCrossfadeEnabled: Boolean,
    val volumeNormalization: Boolean,
    val wifiOnlyLossless: Boolean,
    val pauseOnHeadsetDisconnect: Boolean,
    val audioFocusMode: AudioFocusMode,
    val wiredHeadsetControlEnabled: Boolean,
    val swapHeadsetDoubleTripleClick: Boolean,
    val headsetClickSensitivity: HeadsetClickSensitivity,
    val autoPlayOnHeadsetConnect: Boolean,
    val autoPlayOnWiredConnect: Boolean,
    val autoPlayOnBluetoothConnect: Boolean,
    val bluetoothLyricOffsetEnabled: Boolean,
    val bluetoothLyricOffsetMs: Long,
    val isBluetoothAudioConnected: Boolean,
    val autoPlayOnStartup: Boolean,
    val smoothPlayPauseFade: Boolean,
    val motionOrientationPermissionEnabled: Boolean,
    val personalFmAutoAppendEnabled: Boolean
)

