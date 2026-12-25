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
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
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
    }.collectAsState(initial = viewModel.uiState.value.let { st ->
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
    val playerBackgroundStyle = uiState.playerBackgroundStyle
    val dynamicCoverAccentEnabled = uiState.dynamicCoverAccentEnabled
    val lyricFontSize = uiState.lyricFontSize
    val lyricTranslationScale = uiState.lyricTranslationScale
    val lyricAlignment = uiState.lyricAlignment
    val lyricWordByWord = uiState.lyricWordByWord
    val lyricBlurEnabled = uiState.lyricBlurEnabled
    val lyricKeepScreenOn = uiState.lyricKeepScreenOn
    val playbackSpeed = uiState.playbackSpeed
    val playbackPitch = uiState.playbackPitch
    val linkPitchToSpeed = uiState.linkPitchToSpeed
    val sleepStopAfterCurrentSong = uiState.sleepStopAfterCurrentSong
    val sleepPendingStopAtTrackEnd = uiState.sleepPendingStopAtTrackEnd
    val climaxModeEnabled = uiState.climaxModeEnabled
    val crossfadeSeconds = uiState.crossfadeSeconds
    val manualSkipCrossfadeEnabled = uiState.manualSkipCrossfadeEnabled
    val volumeNormalization = uiState.volumeNormalization
    val wifiOnlyLossless = uiState.wifiOnlyLossless
    val pauseOnHeadsetDisconnect = uiState.pauseOnHeadsetDisconnect
    val audioFocusMode = uiState.audioFocusMode
    val wiredHeadsetControlEnabled = uiState.wiredHeadsetControlEnabled
    val swapHeadsetDoubleTripleClick = uiState.swapHeadsetDoubleTripleClick
    val headsetClickSensitivity = uiState.headsetClickSensitivity
    val autoPlayOnHeadsetConnect = uiState.autoPlayOnHeadsetConnect
    val autoPlayOnWiredConnect = uiState.autoPlayOnWiredConnect
    val autoPlayOnBluetoothConnect = uiState.autoPlayOnBluetoothConnect
    val bluetoothLyricOffsetEnabled = uiState.bluetoothLyricOffsetEnabled
    val bluetoothLyricOffsetMs = uiState.bluetoothLyricOffsetMs
    val isBluetoothAudioConnected = uiState.isBluetoothAudioConnected
    val autoPlayOnStartup = uiState.autoPlayOnStartup
    val smoothPlayPauseFade = uiState.smoothPlayPauseFade
    val motionOrientationPermissionEnabled = uiState.motionOrientationPermissionEnabled
    val personalFmAutoAppendEnabled = uiState.personalFmAutoAppendEnabled

    val cacheSizeBytes by AudioCacheManager.cacheSizeBytes.collectAsStateWithLifecycle()
    val detailedCacheStats by AudioCacheManager.detailedStats.collectAsStateWithLifecycle()
    val carInterconnectState by com.concept.music.service.CarSessionManager.state.collectAsStateWithLifecycle()
    val cacheLimit by AudioCacheManager.cacheLimit.collectAsStateWithLifecycle()
    val downloadConfig by MusicDownloadManager.config.collectAsStateWithLifecycle()
    val localDefaultTab by com.concept.music.data.vip.VipManager.localMusic.defaultTab.collectAsState()
    val localOnlineLyricFallback by com.concept.music.data.vip.VipManager.localMusic.onlineLyricFallbackEnabled.collectAsState()
    val appVersionInfo = remember(context) { com.concept.music.ui.components.resolveAppVersionInfo(context) }
    val themeMode by ThemeManager.themeMode.collectAsState()
    val appLanguageMode by com.concept.music.util.AppLanguageManager.languageMode.collectAsState()
    val isEn = com.concept.music.util.LocalIsEnglishUi.current
    val audioEffectState by AudioEffectManager.state.collectAsState()
    val permissionState by AppPermissionManager.state.collectAsState()
    // 仅在设置一级页轻订阅推荐偏好摘要，绝不在打开设置首页时提前读取红心/全量历史并计算长期听歌画像！
    val recPrefSummaryState by com.concept.music.data.vip.VipManager.recommendationPrefs.uiState.collectAsState()
    var recBlacklistTab by rememberSaveable { mutableIntStateOf(0) }
    var recBlacklistExpanded by rememberSaveable { mutableStateOf(false) }
    var showResetImplicitDialog by remember { mutableStateOf(false) }

    var batteryWhitelisted by remember { mutableStateOf(false) }
    var systemAutoRotateEnabled by remember { mutableStateOf(true) }
    var systemPermissionRefreshTick by remember { mutableIntStateOf(0) }
    var wiredAdvancedExpanded by rememberSaveable { mutableStateOf(false) }
    var updateCheckState by remember { mutableStateOf<UpdateCheckResult>(UpdateCheckResult.Idle) }
    val widgetConfig by com.concept.music.widget.BreezeWidgetPrefs.config.collectAsState()
    var activeWidgetCount by remember(context) { mutableIntStateOf(0) }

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
    val pendingWidgetStudioRequest by com.concept.music.MainActivity.openWidgetStudioRequestFlow.collectAsState()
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
                                        androidx.compose.animation.AnimatedVisibility(
                                            visible = bgEffectAvailable,
                                            enter = androidx.compose.animation.expandVertically(
                                                animationSpec = tween(260, easing = FastOutSlowInEasing)
                                            ) + fadeIn(tween(220)),
                                            exit = androidx.compose.animation.shrinkVertically(
                                                animationSpec = tween(220, easing = FastOutSlowInEasing)
                                            ) + fadeOut(tween(150))
                                        ) {
                                            Column {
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
                                        }
                                        androidx.compose.animation.AnimatedVisibility(
                                            visible = !bgEffectAvailable && !isEn,
                                            enter = androidx.compose.animation.expandVertically(
                                                animationSpec = tween(220, easing = FastOutSlowInEasing)
                                            ) + fadeIn(tween(200)),
                                            exit = androidx.compose.animation.shrinkVertically(
                                                animationSpec = tween(180, easing = FastOutSlowInEasing)
                                            ) + fadeOut(tween(120))
                                        ) {
                                            Text(
                                                text = "当前封面样式自带全屏融色背景，切回黑胶封面或圆角方形后可恢复自定义背景动效。",
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                                                ),
                                                modifier = Modifier.padding(top = 6.dp)
                                            )
                                        }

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
                                                                if (audioEffectState.isEnabled) "Active: ${audioEffectState.activeDisplayName}" else "Official Effects · Studio · Custom EQ"
                                                            } else {
                                                                if (audioEffectState.isEnabled) "已开启：${audioEffectState.activeDisplayName}" else "官方社区与耳机音效 · 独立调音台 · 自制均衡"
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

                            SettingsCategory.PLAYBACK_CONTROL -> {
                                // 卡片 0：播放体验与切歌过渡（合并原音质页的淡入淡出/副歌速刷与启动续播/横屏感应）
                                item {
                                    SettingsSectionCard(
                                        title = if (isEn) "Playback & Transitions" else "播放体验与过渡",
                                        icon = Icons.Rounded.Tune
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                                Text(
                                                    text = if (isEn) "Crossfade" else "交叉淡入淡出",
                                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                                                )
                                                Text(
                                                    text = if (isEn) {
                                                        if (crossfadeSeconds == 0) {
                                                            "Off · Zero overhead"
                                                        } else {
                                                            "Dual-deck equal-power mix (${crossfadeSeconds}s)"
                                                        }
                                                    } else if (crossfadeSeconds == 0) {
                                                        "已关闭 · 单轨直通零额外占用"
                                                    } else {
                                                        "自动连播末尾 ${crossfadeSeconds} 秒双轨等功率平滑混音"
                                                    },
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Text(
                                                text = if (isEn) {
                                                    if (crossfadeSeconds == 0) "Off" else "${crossfadeSeconds}s"
                                                } else {
                                                    if (crossfadeSeconds == 0) "关闭" else "${crossfadeSeconds} 秒"
                                                },
                                                color = if (crossfadeSeconds == 0) MaterialTheme.colorScheme.onSurfaceVariant else ConceptPrimary,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.sp,
                                                maxLines = 1,
                                                softWrap = false,
                                                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
                                            )
                                        }
                                        AnimatedVisibility(
                                            visible = crossfadeSeconds > 0,
                                            enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                                            exit = shrinkVertically(tween(160)) + fadeOut(tween(120))
                                        ) {
                                            CrossfadeEqualPowerCurvePreview(
                                                crossfadeSeconds = crossfadeSeconds,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(top = 8.dp, bottom = 2.dp)
                                                    .height(44.dp)
                                            )
                                        }
                                        Slider(
                                            value = crossfadeSeconds.toFloat(),
                                            onValueChange = { viewModel.setCrossfadeSeconds(kotlin.math.round(it).toInt()) },
                                            valueRange = 0f..12f,
                                            steps = 11,
                                            colors = SliderDefaults.colors(thumbColor = ConceptPrimary, activeTrackColor = ConceptPrimary)
                                        )

                                        Spacer(modifier = Modifier.height(6.dp))

                                        SettingToggleRow(
                                            title = "手动切歌平滑交叉",
                                            subtitle = if (isEn) "~1s smooth crossfade when skipping tracks" else "点击下一首、上一首或点歌时，约 1 秒柔和交接不生硬",
                                            checked = manualSkipCrossfadeEnabled,
                                            onCheckedChange = { viewModel.setManualSkipCrossfadeEnabled(it) },
                                            englishTitle = "Manual Skip Crossfade"
                                        )

                                        HorizontalDivider(
                                            modifier = Modifier.padding(vertical = 8.dp),
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        )

                                        SettingToggleRow(
                                            title = if (isEn) "Play/Pause Fade" else "播放/暂停音量渐入渐出",
                                            subtitle = if (isEn) "" else "点击播放或暂停时音量柔和过渡，不突兀",
                                            checked = smoothPlayPauseFade,
                                            onCheckedChange = { viewModel.setSmoothPlayPauseFade(it) }
                                        )

                                        Spacer(modifier = Modifier.height(10.dp))

                                        SettingToggleRow(
                                            title = if (isEn) "Resume on Launch" else "启动时自动续播",
                                            subtitle = if (isEn) "" else "打开应用后自动恢复上次正在听的歌曲",
                                            checked = autoPlayOnStartup,
                                            onCheckedChange = { viewModel.setAutoPlayOnStartup(it) }
                                        )

                                        Spacer(modifier = Modifier.height(10.dp))

                                        SettingToggleRow(
                                            title = if (isEn) "Chorus Preview" else "副歌速刷",
                                            subtitle = if (isEn) "" else "切歌时直接从高潮副歌段落开始试听",
                                            checked = climaxModeEnabled,
                                            onCheckedChange = { viewModel.setClimaxMode(it) },
                                            thumbColor = VipGold
                                        )

                                        Spacer(modifier = Modifier.height(10.dp))

                                        SettingToggleRow(
                                            title = if (isEn) "Auto Landscape Player" else "横放手机自动进入横屏播放",
                                            subtitle = if (isEn) "" else if (systemAutoRotateEnabled) {
                                                "打开播放页横放手机时自动切换横屏（与权限管理「横屏感应」同步）"
                                            } else {
                                                "需先在手机下拉栏开启「自动旋转」（当前系统未开启；与权限管理「横屏感应」同步）"
                                            },
                                            checked = motionOrientationPermissionEnabled,
                                            onCheckedChange = { enabled ->
                                                viewModel.setMotionOrientationPermissionEnabled(enabled)
                                            }
                                        )
                                    }
                                }

                                // 卡片 1：倍速、音调与睡眠定时（由原独立分类精简合并，保留局部倒计时订阅隔离防重组）
                                item(key = "sleep_timer_card") {
                                    val sleepTimerRemainingSec by remember(viewModel) {
                                        viewModel.uiState.map { it.sleepTimerRemainingSec }.distinctUntilChanged()
                                    }.collectAsStateWithLifecycle(initialValue = viewModel.uiState.value.sleepTimerRemainingSec)
                                    val sleepTimerSelectedPresetMinutes by remember(viewModel) {
                                        viewModel.uiState.map { it.sleepTimerSelectedPresetMinutes }.distinctUntilChanged()
                                    }.collectAsStateWithLifecycle(initialValue = viewModel.uiState.value.sleepTimerSelectedPresetMinutes)
                                    val isSleepActive = sleepTimerRemainingSec > 0L || sleepPendingStopAtTrackEnd
                                    val sleepStatusText = if (isEn) {
                                        when {
                                            sleepTimerRemainingSec > 0L -> "${sleepTimerRemainingSec / 60}m ${sleepTimerRemainingSec % 60}s remaining"
                                            sleepPendingStopAtTrackEnd -> "Stops after current track"
                                            else -> "Off"
                                        }
                                    } else {
                                        when {
                                            sleepTimerRemainingSec > 0L -> "剩余 ${sleepTimerRemainingSec / 60}分${sleepTimerRemainingSec % 60}秒"
                                            sleepPendingStopAtTrackEnd -> "播完当前歌曲后停止"
                                            else -> "定时未开启"
                                        }
                                    }
                                    SettingsSectionCard(
                                        title = if (isEn) "Speed & Sleep Timer" else "倍速与睡眠定时",
                                        icon = Icons.Rounded.Bedtime
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = if (isEn) {
                                                    "Speed ${String.format(Locale.getDefault(), "%.2f", playbackSpeed)}x · Pitch ${String.format(Locale.getDefault(), "%.2f", playbackPitch)}x"
                                                } else {
                                                    "倍速 ${String.format(Locale.getDefault(), "%.2f", playbackSpeed)}x · 音调 ${String.format(Locale.getDefault(), "%.2f", playbackPitch)}x"
                                                },
                                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            if (playbackSpeed != 1.0f || playbackPitch != 1.0f) {
                                                Spacer(modifier = Modifier.width(8.dp))
                                                TextButton(onClick = { viewModel.resetSpeedAndPitch() }) {
                                                    Text(if (isEn) "Reset" else "恢复原速", color = ConceptPrimary, maxLines = 1, softWrap = false)
                                                }
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(6.dp))
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { preset ->
                                                ConceptBorderlessChoicePill(
                                                    selected = abs(playbackSpeed - preset) < 0.03f,
                                                    label = "${preset}x",
                                                    accentColor = ConceptPrimary,
                                                    onClick = { viewModel.setPlaybackSpeed(preset) }
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(8.dp))
                                        SettingToggleRow(
                                            title = if (isEn) "Link Pitch to Speed" else "变速联动变调",
                                            subtitle = if (isEn) "" else "音调随倍速同步升降",
                                            checked = linkPitchToSpeed,
                                            onCheckedChange = { viewModel.setLinkPitchToSpeed(it) }
                                        )

                                        HorizontalDivider(
                                            modifier = Modifier.padding(vertical = 12.dp),
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        )

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(if (isEn) "Sleep Timer" else "睡眠定时关闭", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
                                                Text(
                                                    text = sleepStatusText,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = if (isSleepActive) ConceptPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            if (isSleepActive) {
                                                Spacer(modifier = Modifier.width(8.dp))
                                                TextButton(onClick = { viewModel.cancelSleepTimer() }) {
                                                    Text(if (isEn) "Turn Off" else "取消定时", color = MaterialTheme.colorScheme.error, maxLines = 1, softWrap = false)
                                                }
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(6.dp))
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            listOf(15, 30, 45, 60).forEach { mins ->
                                                val isPresetActive = sleepTimerRemainingSec > 0L && sleepTimerSelectedPresetMinutes == mins
                                                ConceptBorderlessChoicePill(
                                                    selected = isPresetActive,
                                                    label = if (isEn) "$mins min" else "${mins}分钟",
                                                    accentColor = ConceptPrimary,
                                                    onClick = {
                                                        viewModel.setSleepTimer(mins, sleepStopAfterCurrentSong)
                                                        Toast.makeText(context, if (isEn) "Sleep timer: $mins min" else "已设置 $mins 分钟后停止", Toast.LENGTH_SHORT).show()
                                                    }
                                                )
                                            }
                                            ConceptBorderlessChoicePill(
                                                selected = sleepPendingStopAtTrackEnd && sleepTimerRemainingSec == 0L,
                                                label = if (isEn) "End of track" else "播完本首",
                                                accentColor = ConceptPrimary,
                                                onClick = {
                                                    viewModel.setSleepTimer(0, true)
                                                    Toast.makeText(context, if (isEn) "Stops after current track" else "将在当前歌曲播完后暂停", Toast.LENGTH_SHORT).show()
                                                }
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(8.dp))
                                        SettingToggleRow(
                                            title = if (isEn) "Finish Current Track" else "播完当前歌曲再停",
                                            subtitle = if (isEn) "" else "倒计时结束后等待当前歌曲自然播完",
                                            checked = sleepStopAfterCurrentSong,
                                            onCheckedChange = { viewModel.setSleepStopAfterCurrentSongPreference(it) }
                                        )
                                    }
                                }

                                // 卡片 2：与其他应用的声音共存
                                item {
                                    SettingsSectionCard(
                                        title = "与其他应用的声音共存",
                                        icon = Icons.Rounded.Layers,
                                        englishTitle = "Audio Focus"
                                    ) {
                                        if (!isEn) {
                                            Text(
                                                text = "选择其他应用发声或导航播报时，音乐的播放方式",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                fontSize = 11.8.sp,
                                                lineHeight = 16.5.sp
                                            )
                                            Spacer(modifier = Modifier.height(10.dp))
                                        }

                                        val focusChoices = if (isEn) {
                                            listOf(
                                                Triple(AudioFocusMode.EXCLUSIVE, "Exclusive", "Pause when other apps play audio"),
                                                Triple(AudioFocusMode.DUCK, "Duck", "Lower volume during prompts"),
                                                Triple(AudioFocusMode.MIX, "Mix", "Keep playing with other apps")
                                            )
                                        } else {
                                            listOf(
                                                Triple(
                                                    AudioFocusMode.EXCLUSIVE,
                                                    "常规独占（音频焦点）",
                                                    "其他应用出声时自动暂停音乐，导航播报或消息提示时自动暂避"
                                                ),
                                                Triple(
                                                    AudioFocusMode.DUCK,
                                                    "导航或提示音时柔和降音",
                                                    "其他应用发声时不中断音乐，自动轻轻压低音乐音量作为背景伴奏"
                                                ),
                                                Triple(
                                                    AudioFocusMode.MIX,
                                                    "与其他应用同时播放",
                                                    "刷视频、玩游戏或发语音时，音乐保持原音量同时播放不打断"
                                                )
                                            )
                                        }

                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            focusChoices.forEach { (mode, modeTitle, modeDesc) ->
                                                val selected = audioFocusMode == mode
                                                Surface(
                                                    shape = RoundedCornerShape(14.dp),
                                                    color = if (selected) {
                                                        ConceptCoralAccent.copy(alpha = 0.14f)
                                                    } else {
                                                        MaterialTheme.colorScheme.surface.copy(alpha = 0.65f)
                                                    },
                                                    contentColor = MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .softCardClickable(shape = RoundedCornerShape(14.dp)) {
                                                            viewModel.setAudioFocusMode(mode)
                                                            Toast.makeText(context, if (isEn) modeTitle else "已切换为：$modeTitle", Toast.LENGTH_SHORT).show()
                                                        }
                                                ) {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                                            Text(
                                                                text = modeTitle,
                                                                fontWeight = FontWeight.Bold,
                                                                fontSize = 14.sp,
                                                                color = if (selected) ConceptCoralAccent else MaterialTheme.colorScheme.onSurface
                                                            )
                                                            Spacer(modifier = Modifier.height(2.dp))
                                                            Text(
                                                                text = modeDesc,
                                                                fontSize = 11.5.sp,
                                                                lineHeight = 16.sp,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
                                                        }
                                                        RadioButton(
                                                            selected = selected,
                                                            onClick = {
                                                                viewModel.setAudioFocusMode(mode)
                                                                Toast.makeText(context, if (isEn) modeTitle else "已切换为：$modeTitle", Toast.LENGTH_SHORT).show()
                                                            },
                                                            colors = RadioButtonDefaults.colors(selectedColor = ConceptCoralAccent)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                if (!BuildConfig.IS_CAR_FLAVOR) {
                                    // 卡片 3：USB DAC 硬件独占输出（归属「播放与外设」，与耳机线控同属外接音频硬件）
                                    item {
                                        val usbState by com.concept.music.service.UsbExclusiveAudioManager.state.collectAsStateWithLifecycle()
                                        LaunchedEffect(Unit) {
                                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                                com.concept.music.service.UsbExclusiveAudioManager.refreshConnectedDevices(context)
                                            }
                                        }
                                        val isBitPerfect = usbState.activeMode == com.concept.music.service.UsbExclusiveActiveMode.BIT_PERFECT_API34
                                        val isDirectFallback = usbState.activeMode == com.concept.music.service.UsbExclusiveActiveMode.USB_DIRECT_FALLBACK
                                        val badgeColor = when {
                                            isBitPerfect -> ConceptMintAccent
                                            isDirectFallback -> ConceptCyanAccent
                                            usbState.connectedUsbDevice != null -> ConceptPrimary
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                        val badgeLabel = when {
                                            isBitPerfect -> if (isEn) "Bit-Perfect" else "源码独占"
                                            isDirectFallback -> if (isEn) "USB Direct" else "USB 高精度直连"
                                            usbState.connectedUsbDevice != null -> if (isEn) "DAC Ready" else "已连接"
                                            else -> if (isEn) "Not Connected" else "未接入"
                                        }
                                        SettingsSectionCard(
                                            title = if (isEn) "USB Exclusive Playback" else "USB 独占输出（外接 DAC）",
                                            icon = Icons.Rounded.Usb
                                        ) {
                                            SettingToggleRow(
                                                title = if (isEn) "USB DAC Exclusive Output" else "USB DAC 硬件独占直通",
                                                subtitle = if (isEn) {
                                                    "Prioritize Android 14+ Bit-Perfect USB output and auto-bypass DSP while connected"
                                                } else {
                                                    "Android 14+ 优先请求硬件 Bit-Perfect 源码独占，低版本/受限机型自动降级 USB 专属直连；生效时自动旁路软件音效与交叉淡变，拔出即自动还原"
                                                },
                                                checked = usbState.isPreferenceEnabled,
                                                onCheckedChange = { enabled ->
                                                    com.concept.music.service.UsbExclusiveAudioManager.setPreferenceEnabled(context, enabled)
                                                    Toast.makeText(
                                                        context,
                                                        if (enabled) {
                                                            if (isEn) "USB exclusive mode enabled" else "已开启 USB 独占输出（接入 USB DAC 自动生效）"
                                                        } else {
                                                            if (isEn) "USB exclusive mode disabled" else "已关闭 USB 独占输出并恢复原有音效"
                                                        },
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            )

                                            Spacer(modifier = Modifier.height(10.dp))

                                            Surface(
                                                shape = RoundedCornerShape(14.dp),
                                                color = conceptElevatedSurfaceColor(),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                                    verticalArrangement = Arrangement.spacedBy(5.dp)
                                                ) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Text(
                                                            text = usbState.connectedUsbDevice?.productName
                                                                ?: if (isEn) "No USB DAC detected" else "未检测到外接 USB DAC / 小尾巴",
                                                            fontWeight = FontWeight.Bold,
                                                            fontSize = 13.sp,
                                                            color = MaterialTheme.colorScheme.onSurface,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                            modifier = Modifier
                                                                .weight(1f)
                                                                .padding(end = 8.dp)
                                                        )
                                                        Surface(
                                                            shape = RoundedCornerShape(8.dp),
                                                            color = badgeColor.copy(alpha = 0.16f)
                                                        ) {
                                                            Text(
                                                                text = badgeLabel,
                                                                color = badgeColor,
                                                                fontSize = 10.5.sp,
                                                                fontWeight = FontWeight.ExtraBold,
                                                                softWrap = false,
                                                                maxLines = 1,
                                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.5.dp)
                                                            )
                                                        }
                                                    }

                                                    val rateStr = com.concept.music.service.UsbExclusiveAudioManager.formatSampleRateShortLabel(
                                                        usbState.negotiatedSampleRateHz.takeIf { it > 0 } ?: usbState.trackSampleRateHz
                                                    )
                                                    val encStr = usbState.negotiatedEncodingLabel.ifBlank { usbState.trackEncodingLabel }
                                                    val formatLine = listOf(rateStr, encStr).filter { it.isNotBlank() }.joinToString(" · ")
                                                    if (usbState.isExclusiveActive && formatLine.isNotBlank()) {
                                                        Text(
                                                            text = if (isEn) "Output format: $formatLine · DSP bypassed" else "当前输出格式：$formatLine · 已自动旁路软件音效",
                                                            fontSize = 11.5.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            color = badgeColor,
                                                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum")
                                                        )
                                                    }

                                                    val hwRates = usbState.connectedUsbDevice?.supportedSampleRates.orEmpty()
                                                    if (hwRates.isNotEmpty()) {
                                                        val hwText = hwRates.take(6).joinToString(" / ") {
                                                            com.concept.music.service.UsbExclusiveAudioManager.formatSampleRateShortLabel(it)
                                                        }
                                                        Text(
                                                            text = if (isEn) "DAC rates: $hwText" else "硬件支持采样率：$hwText",
                                                            fontSize = 11.sp,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }

                                                    if (usbState.statusReason.isNotBlank()) {
                                                        Text(
                                                            text = usbState.statusReason,
                                                            fontSize = 11.sp,
                                                            lineHeight = 15.sp,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                item {
                                    SettingsSectionCard(
                                        title = if (isEn) "Headset Controls" else "耳机插拔与有线线控",
                                        icon = Icons.Rounded.Headphones
                                    ) {
                                        SettingToggleRow(
                                            title = if (isEn) "Wired Multi-Click Skip" else "有线耳机线控切歌",
                                            subtitle = if (isEn) "" else "通过有线耳机暂停键（中键）双击/三击切换上下首",
                                            checked = wiredHeadsetControlEnabled,
                                            onCheckedChange = { enabled ->
                                                viewModel.setWiredHeadsetControlEnabled(enabled)
                                                val msg = if (isEn) {
                                                    if (enabled) "Wired skip enabled" else "Wired skip disabled"
                                                } else if (enabled) {
                                                    "已开启有线耳机双击/三击切歌"
                                                } else {
                                                    "已关闭有线耳机多击切歌"
                                                }
                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            }
                                        )

                                        if (wiredHeadsetControlEnabled) {
                                            Spacer(modifier = Modifier.height(10.dp))

                                            SettingToggleRow(
                                                title = if (isEn) "Swap Double / Triple Click" else "交换双击/三击切歌方向",
                                                subtitle = if (isEn) "" else if (swapHeadsetDoubleTripleClick) "当前：双击上一首 · 三击下一首" else "当前：双击下一首 · 三击上一首（默认）",
                                                checked = swapHeadsetDoubleTripleClick,
                                                onCheckedChange = { swapped ->
                                                    viewModel.setSwapHeadsetDoubleTripleClick(swapped)
                                                }
                                            )

                                            Spacer(modifier = Modifier.height(8.dp))

                                            ConceptBorderlessChoicePill(
                                                selected = wiredAdvancedExpanded,
                                                label = if (isEn) {
                                                    if (wiredAdvancedExpanded) "Hide Sensitivity" else "Click Sensitivity"
                                                } else {
                                                    if (wiredAdvancedExpanded) "收起连击速度与按键说明" else "更多线控微调与按键说明"
                                                },
                                                accentColor = ConceptCoralAccent,
                                                leadingIcon = if (wiredAdvancedExpanded) Icons.Rounded.ExpandLess else Icons.Rounded.Tune,
                                                onClick = { wiredAdvancedExpanded = !wiredAdvancedExpanded }
                                            )

                                            AnimatedVisibility(
                                                visible = wiredAdvancedExpanded,
                                                enter = expandVertically(animationSpec = tween(220)) + fadeIn(animationSpec = tween(180)),
                                                exit = shrinkVertically(animationSpec = tween(200)) + fadeOut(animationSpec = tween(150))
                                            ) {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(top = 10.dp)
                                                ) {
                                                    Text(
                                                        text = "连击判定速度",
                                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                                                    )
                                                    Spacer(modifier = Modifier.height(6.dp))
                                                    FlowRow(
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                                    ) {
                                                        HeadsetClickSensitivity.entries.forEach { sens ->
                                                            ConceptBorderlessChoicePill(
                                                                selected = headsetClickSensitivity == sens,
                                                                label = sens.label,
                                                                accentColor = ConceptCoralAccent,
                                                                onClick = { viewModel.setHeadsetClickSensitivity(sens) }
                                                            )
                                                        }
                                                    }

                                                    Spacer(modifier = Modifier.height(10.dp))
                                                    val doubleActionText = if (swapHeadsetDoubleTripleClick) "切换上一首" else "切换下一首"
                                                    val tripleActionText = if (swapHeadsetDoubleTripleClick) "切换下一首" else "切换上一首"
                                                    Surface(
                                                        shape = RoundedCornerShape(14.dp),
                                                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.62f),
                                                        modifier = Modifier.fillMaxWidth()
                                                    ) {
                                                        Column(
                                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                                        ) {
                                                            Text(
                                                                text = "有线耳机按键操作说明（${headsetClickSensitivity.label}）",
                                                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                                                color = ConceptCoralAccent
                                                            )
                                                            Text(
                                                                text = "• 单击暂停键（中键）：播放 / 暂停\n• 双击暂停键（中键）：$doubleActionText\n• 三击暂停键（中键）：$tripleActionText",
                                                                style = MaterialTheme.typography.bodySmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                lineHeight = 18.sp
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }

                                        HorizontalDivider(
                                            modifier = Modifier.padding(vertical = 12.dp),
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        )

                                        SettingToggleRow(
                                            title = if (isEn) "Pause on Disconnect" else "断开耳机自动暂停",
                                            subtitle = if (isEn) "" else "拔出有线耳机或蓝牙断开时自动暂停播放",
                                            checked = pauseOnHeadsetDisconnect,
                                            onCheckedChange = { viewModel.setPauseOnHeadsetDisconnect(it) }
                                        )

                                        Spacer(modifier = Modifier.height(10.dp))

                                        SettingToggleRow(
                                            title = if (isEn) "Auto-Play on Connect" else "连接耳机自动开始播放",
                                            subtitle = if (isEn) "" else "插入有线耳机或连上蓝牙耳机时自动恢复播放",
                                            checked = autoPlayOnHeadsetConnect,
                                            onCheckedChange = { enabled ->
                                                viewModel.setAutoPlayOnHeadsetConnect(enabled)
                                                val msg = if (isEn) {
                                                    if (enabled) "Auto-play enabled" else "Auto-play disabled"
                                                } else if (enabled) {
                                                    "已开启连接耳机自动播放"
                                                } else {
                                                    "已关闭连接耳机自动播放"
                                                }
                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            }
                                        )

                                        if (autoPlayOnHeadsetConnect) {
                                            Spacer(modifier = Modifier.height(8.dp))
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                ConceptBorderlessChoicePill(
                                                    selected = autoPlayOnWiredConnect,
                                                    label = if (isEn) "Wired" else "有线耳机插入自动播",
                                                    accentColor = ConceptCoralAccent,
                                                    onClick = { viewModel.setAutoPlayOnWiredConnect(!autoPlayOnWiredConnect) }
                                                )
                                                ConceptBorderlessChoicePill(
                                                    selected = autoPlayOnBluetoothConnect,
                                                    label = if (isEn) "Bluetooth" else "蓝牙耳机连接自动播",
                                                    accentColor = ConceptCoralAccent,
                                                    onClick = { viewModel.setAutoPlayOnBluetoothConnect(!autoPlayOnBluetoothConnect) }
                                                )
                                            }
                                        }
                                    }
                                }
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
private data class SettingsPlayerSlice(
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

/**
 * 静态零动画双轨等功率交叉淡入淡出波形示意图：
 * 直观呈现上一曲余弦淡出（cos）与下一曲正弦淡入（sin）的重叠混音窗口比例，无持续帧刷新开销。
 */
@Composable
private fun CrossfadeEqualPowerCurvePreview(
    crossfadeSeconds: Int,
    modifier: Modifier = Modifier
) {
    val isDark = LocalIsDarkTheme.current
    val surfaceBg = if (isDark) Color.White.copy(alpha = 0.045f) else Color(0xFF0F1D33).copy(alpha = 0.035f)
    val guideColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    val outColor = ConceptPrimary
    val inColor = ConceptCyanAccent
    val overlapRatio = (crossfadeSeconds.coerceIn(1, 12) / 12f).coerceIn(0.14f, 0.72f)
    val outPath = remember { androidx.compose.ui.graphics.Path() }
    val inPath = remember { androidx.compose.ui.graphics.Path() }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(surfaceBg)
    ) {
        androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
            val padX = 12.dp.toPx()
            val padY = 8.dp.toPx()
            val w = (size.width - padX * 2f).coerceAtLeast(1f)
            val h = (size.height - padY * 2f).coerceAtLeast(1f)
            val topY = padY
            val bottomY = padY + h

            val overlapW = w * overlapRatio
            val overlapStart = padX + (w - overlapW) * 0.5f
            val overlapEnd = overlapStart + overlapW

            // 重叠混音区间柔光底纹
            drawRect(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        outColor.copy(alpha = if (isDark) 0.14f else 0.10f),
                        inColor.copy(alpha = if (isDark) 0.14f else 0.10f)
                    ),
                    startX = overlapStart,
                    endX = overlapEnd
                ),
                topLeft = androidx.compose.ui.geometry.Offset(overlapStart, 0f),
                size = androidx.compose.ui.geometry.Size(overlapW, size.height)
            )
            drawLine(
                color = guideColor,
                start = androidx.compose.ui.geometry.Offset(padX, bottomY),
                end = androidx.compose.ui.geometry.Offset(padX + w, bottomY),
                strokeWidth = 1.dp.toPx()
            )

            val samples = 24
            outPath.reset()
            outPath.moveTo(padX, topY)
            outPath.lineTo(overlapStart, topY)
            for (i in 1..samples) {
                val t = i.toFloat() / samples.toFloat()
                val (outG, _) = com.concept.music.service.CrossfadePolicy.computeEqualPowerGains(t)
                val x = overlapStart + overlapW * t
                val y = bottomY - h * outG
                outPath.lineTo(x, y)
            }

            inPath.reset()
            inPath.moveTo(overlapStart, bottomY)
            for (i in 1..samples) {
                val t = i.toFloat() / samples.toFloat()
                val (_, inG) = com.concept.music.service.CrossfadePolicy.computeEqualPowerGains(t)
                val x = overlapStart + overlapW * t
                val y = bottomY - h * inG
                inPath.lineTo(x, y)
            }
            inPath.lineTo(padX + w, topY)

            val stroke = androidx.compose.ui.graphics.drawscope.Stroke(
                width = 2.dp.toPx(),
                cap = androidx.compose.ui.graphics.StrokeCap.Round
            )
            drawPath(path = outPath, color = outColor, style = stroke)
            drawPath(path = inPath, color = inColor, style = stroke)
        }
    }
}
