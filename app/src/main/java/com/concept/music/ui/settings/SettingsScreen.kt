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
 * 设置页二级菜单分类定义：
 * 告别原先单页长瀑布流堆叠，一级页面仅展示分类入口与实时配置摘要，点击进入对应的二级设置详情页。
 */
enum class SettingsCategory(
    val title: String,
    val subtitle: String
) {
    APPEARANCE(
        title = "外观与播放样式",
        subtitle = "深浅主题 · 唱片样式 · 播放页常亮"
    ),
    WIDGETS(
        title = "桌面小组件",
        subtitle = "四种规格 · 实时预览 · 添加到桌面"
    ),
    AUDIO_QUALITY(
        title = "音质与音效",
        subtitle = "蝰蛇音效 · 默认音质 · 切歌过渡"
    ),
    PLAYBACK_CONTROL(
        title = "外设与播放控制",
        subtitle = "声音共存 · 耳机线控 · 启动续播"
    ),
    CAR_INTERCONNECT(
        title = "车载互联与座舱声学",
        subtitle = "智能识别车机 · 导航避让 · 车机中控同步"
    ),
    RECOMMENDATION_PREFERENCE(
        title = "推荐偏好",
        subtitle = "推荐模式 · 语种曲风偏好 · 屏蔽名单"
    ),
    LYRICS(
        title = "歌词显示设置",
        subtitle = "字号排版 · 播放页常亮 · 蓝牙延迟校准"
    ),
    SPEED_SLEEP(
        title = "倍速与睡眠定时",
        subtitle = "播放倍速 · 音调调节 · 定时停止"
    ),
    STORAGE(
        title = "存储与缓存",
        subtitle = "缓存清理 · 空间上限 · 本地曲库偏好"
    ),
    DOWNLOAD(
        title = "下载",
        subtitle = "下载音质 · 保存目录 · 封面歌词写入"
    ),
    PERMISSIONS(
        title = "权限管理",
        subtitle = "权限透明说明 · 功能独立开关"
    ),
    FEEDBACK(
        title = "问题反馈与建议",
        subtitle = "反馈填写指南 · 一键复制设备信息"
    ),
    ABOUT(
        title = "关于微风音乐",
        subtitle = "检查更新 · 更新日志 · 开源声明"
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
    var showChangelogSubPage by rememberSaveable { mutableStateOf(false) }
    var showDownloadHistorySubPage by rememberSaveable { mutableStateOf(false) }
    var requestedWidgetStudioSizeName by rememberSaveable { mutableStateOf<String?>(null) }
    val pendingWidgetStudioRequest by com.concept.music.MainActivity.openWidgetStudioRequestFlow.collectAsState()
    LaunchedEffect(pendingWidgetStudioRequest) {
        val req = pendingWidgetStudioRequest ?: return@LaunchedEffect
        showChangelogSubPage = false
        showDownloadHistorySubPage = false
        activeCategoryName = SettingsCategory.WIDGETS.name
        requestedWidgetStudioSizeName = req.second
        com.concept.music.MainActivity.openWidgetStudioRequestFlow.value = null
    }
    val activeCategory = remember(activeCategoryName) {
        activeCategoryName?.let { name -> runCatching { SettingsCategory.valueOf(name) }.getOrNull() }
    }
    val effectiveMasterDetailCategory = activeCategory ?: SettingsCategory.APPEARANCE
    val shouldReturnDirectlyOnBack = returnDirectlyFromInitialCategory &&
        initialCategory != null &&
        activeCategory == initialCategory &&
        !showChangelogSubPage &&
        !showDownloadHistorySubPage

    // 若权限管理中关闭了「音乐下载与歌词保存」，自动退出并隐藏「下载」设置项
    LaunchedEffect(permissionState.musicDownloadEnabled, activeCategory) {
        if (activeCategory == SettingsCategory.DOWNLOAD && !permissionState.musicDownloadEnabled) {
            showDownloadHistorySubPage = false
            activeCategoryName = null
        }
    }

    // 处于更新日志、最近下载记录子页面或二级菜单时，系统返回手势逐级退回上一层（直达入口且未进入更深子页时不拦截，直接交由 NavHost 出栈回发现页；平板左右分栏模式下仅对三级子页拦截返回，且受全局浮层门控）
    val isCoveredByGlobalOverlay = LocalGlobalOverlayCoversNavContent.current
    BackHandler(
        enabled = !isCoveredByGlobalOverlay && if (isMasterDetail) {
            showChangelogSubPage || showDownloadHistorySubPage
        } else {
            !shouldReturnDirectlyOnBack && (activeCategory != null || showChangelogSubPage || showDownloadHistorySubPage)
        }
    ) {
        when {
            showChangelogSubPage -> showChangelogSubPage = false
            showDownloadHistorySubPage -> showDownloadHistorySubPage = false
            else -> activeCategoryName = null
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
                showChangelogSubPage = false
                showDownloadHistorySubPage = false
                activeCategoryName = cat.name
            }

            val renderMasterMenuList: @Composable (Modifier, SettingsCategory?) -> Unit = { listMod, highlightedCat ->
                LazyColumn(
                    state = masterListState,
                    modifier = listMod,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 140.dp, top = 8.dp)
                ) {
                    item(key = "hdr_av", contentType = "settings_group_hdr") {
                        SettingsGroupHeader(title = "视听与显示")
                    }
                    item(key = "cat_appearance", contentType = "settings_entry") {
                        SettingsMenuEntryCard(
                            category = SettingsCategory.APPEARANCE,
                            icon = Icons.Rounded.Palette,
                            accentColor = ConceptVioletAccent,
                            statusText = "${themeMode.label} · ${coverStyle.label}",
                            selected = highlightedCat == SettingsCategory.APPEARANCE,
                            onClick = { selectCategoryAction(SettingsCategory.APPEARANCE) }
                        )
                    }
                    item(key = "cat_widgets", contentType = "settings_entry") {
                        val widgetStatusText = if (activeWidgetCount > 0) {
                            "已添${activeWidgetCount}个 · ${widgetConfig.style.label}"
                        } else {
                            "${widgetConfig.style.label} · 4种规格"
                        }
                        SettingsMenuEntryCard(
                            category = SettingsCategory.WIDGETS,
                            icon = Icons.Rounded.Widgets,
                            accentColor = ConceptPrimary,
                            statusText = widgetStatusText,
                            selected = highlightedCat == SettingsCategory.WIDGETS,
                            onClick = { selectCategoryAction(SettingsCategory.WIDGETS) }
                        )
                    }
                    item(key = "cat_lyrics", contentType = "settings_entry") {
                        SettingsMenuEntryCard(
                            category = SettingsCategory.LYRICS,
                            icon = Icons.Rounded.Lyrics,
                            accentColor = ConceptCyanAccent,
                            statusText = "${lyricFontSize.toInt()}sp · ${lyricAlignment.label}",
                            selected = highlightedCat == SettingsCategory.LYRICS,
                            onClick = { selectCategoryAction(SettingsCategory.LYRICS) }
                        )
                    }

                    item(key = "hdr_playback", contentType = "settings_group_hdr") {
                        Spacer(modifier = Modifier.height(2.dp))
                        SettingsGroupHeader(title = "播放与控制")
                    }
                    item(key = "cat_rec_pref", contentType = "settings_entry") {
                        val recBlockedCnt = recPrefSummaryState.blockedPreferenceCount + recPrefSummaryState.totalBlacklistCount
                        val recStatus = if (recBlockedCnt > 0) {
                            "${recPrefSummaryState.preference.mode.label} · 屏蔽$recBlockedCnt"
                        } else {
                            "${recPrefSummaryState.preference.mode.label}模式"
                        }
                        SettingsMenuEntryCard(
                            category = SettingsCategory.RECOMMENDATION_PREFERENCE,
                            icon = Icons.Rounded.Tune,
                            accentColor = ConceptMintAccent,
                            statusText = recStatus,
                            selected = highlightedCat == SettingsCategory.RECOMMENDATION_PREFERENCE,
                            onClick = { selectCategoryAction(SettingsCategory.RECOMMENDATION_PREFERENCE) }
                        )
                    }
                    item(key = "cat_audio_quality", contentType = "settings_entry") {
                        SettingsMenuEntryCard(
                            category = SettingsCategory.AUDIO_QUALITY,
                            icon = Icons.Rounded.HighQuality,
                            accentColor = ConceptMintAccent,
                            statusText = if (audioEffectState.isEnabled) "${preferredQuality.shortBadge} · 蝰蛇开" else preferredQuality.label,
                            selected = highlightedCat == SettingsCategory.AUDIO_QUALITY,
                            onClick = { selectCategoryAction(SettingsCategory.AUDIO_QUALITY) }
                        )
                    }
                    item(key = "cat_playback_ctrl", contentType = "settings_entry") {
                        val focusShortStatus = when (audioFocusMode) {
                            AudioFocusMode.EXCLUSIVE -> "独占播放"
                            AudioFocusMode.DUCK -> "柔和降音"
                            AudioFocusMode.MIX -> "同时播放"
                        }
                        SettingsMenuEntryCard(
                            category = SettingsCategory.PLAYBACK_CONTROL,
                            icon = Icons.Rounded.Headphones,
                            accentColor = ConceptCoralAccent,
                            statusText = focusShortStatus,
                            selected = highlightedCat == SettingsCategory.PLAYBACK_CONTROL,
                            onClick = { selectCategoryAction(SettingsCategory.PLAYBACK_CONTROL) }
                        )
                    }
                    if (!BuildConfig.IS_TABLET_FLAVOR) {
                        item(key = "cat_car", contentType = "settings_entry") {
                            val carStatus = when {
                                carInterconnectState.isCarModeActive -> carInterconnectState.cabinAcousticMode.shortBadge
                                !carInterconnectState.featureEnabled -> "已关闭"
                                carInterconnectState.confirmedCarCount > 0 -> "已绑${carInterconnectState.confirmedCarCount}台"
                                else -> "座舱就绪"
                            }
                            SettingsMenuEntryCard(
                                category = SettingsCategory.CAR_INTERCONNECT,
                                icon = Icons.Rounded.DirectionsCar,
                                accentColor = ConceptCyanAccent,
                                statusText = carStatus,
                                selected = highlightedCat == SettingsCategory.CAR_INTERCONNECT,
                                onClick = { selectCategoryAction(SettingsCategory.CAR_INTERCONNECT) }
                            )
                        }
                    }
                    item(key = "cat_speed_sleep", contentType = "settings_entry") {
                        // 局部隔离睡眠定时每秒倒计时订阅，杜绝整个 SettingsScreen 每秒重组
                        val liveSleepSec by remember(viewModel) {
                            viewModel.uiState.map { it.sleepTimerRemainingSec }.distinctUntilChanged()
                        }.collectAsStateWithLifecycle(initialValue = viewModel.uiState.value.sleepTimerRemainingSec)
                        val isSleepActiveLocal = liveSleepSec > 0L || sleepPendingStopAtTrackEnd
                        val speedPitchStatus = when {
                            liveSleepSec > 0L -> "剩余 ${liveSleepSec / 60}分${liveSleepSec % 60}秒"
                            isSleepActiveLocal -> "播完当前歌曲后停止"
                            kotlin.math.abs(playbackPitch - 1.0f) > 0.01f -> String.format(
                                Locale.getDefault(),
                                "%.2fx · 调%.2f",
                                playbackSpeed,
                                playbackPitch
                            )
                            else -> "${String.format(Locale.getDefault(), "%.2f", playbackSpeed)}x"
                        }
                        SettingsMenuEntryCard(
                            category = SettingsCategory.SPEED_SLEEP,
                            icon = Icons.Rounded.Speed,
                            accentColor = ConceptPrimary,
                            statusText = speedPitchStatus,
                            selected = highlightedCat == SettingsCategory.SPEED_SLEEP,
                            onClick = { selectCategoryAction(SettingsCategory.SPEED_SLEEP) }
                        )
                    }

                    item(key = "hdr_system", contentType = "settings_group_hdr") {
                        Spacer(modifier = Modifier.height(2.dp))
                        SettingsGroupHeader(title = "系统与信息")
                    }
                    item(key = "cat_storage", contentType = "settings_entry") {
                        SettingsMenuEntryCard(
                            category = SettingsCategory.STORAGE,
                            icon = Icons.Rounded.Storage,
                            accentColor = ConceptAmberAccent,
                            statusText = AudioCacheManager.formatSize(cacheSizeBytes),
                            selected = highlightedCat == SettingsCategory.STORAGE,
                            onClick = { selectCategoryAction(SettingsCategory.STORAGE) }
                        )
                    }
                    if (permissionState.musicDownloadEnabled) {
                        item(key = "cat_download", contentType = "settings_entry") {
                            SettingsMenuEntryCard(
                                category = SettingsCategory.DOWNLOAD,
                                icon = Icons.Rounded.Download,
                                accentColor = ConceptCyanAccent,
                                statusText = downloadConfig.defaultDownloadQuality.shortBadge,
                                selected = highlightedCat == SettingsCategory.DOWNLOAD,
                                onClick = { selectCategoryAction(SettingsCategory.DOWNLOAD) }
                            )
                        }
                    }
                    item(key = "cat_permissions", contentType = "settings_entry") {
                        val permEnabledCnt = permissionState.enabledCount
                        val permTotalCnt = permissionState.totalCount
                        SettingsMenuEntryCard(
                            category = SettingsCategory.PERMISSIONS,
                            icon = Icons.Rounded.VerifiedUser,
                            accentColor = ConceptMintAccent,
                            statusText = "已开 $permEnabledCnt/$permTotalCnt",
                            selected = highlightedCat == SettingsCategory.PERMISSIONS,
                            onClick = { selectCategoryAction(SettingsCategory.PERMISSIONS) }
                        )
                    }
                    item(key = "cat_feedback", contentType = "settings_entry") {
                        SettingsMenuEntryCard(
                            category = SettingsCategory.FEEDBACK,
                            icon = Icons.Rounded.BugReport,
                            accentColor = ConceptRoseAccent,
                            statusText = "反馈指南",
                            selected = highlightedCat == SettingsCategory.FEEDBACK,
                            onClick = { selectCategoryAction(SettingsCategory.FEEDBACK) }
                        )
                    }
                    item(key = "cat_about", contentType = "settings_entry") {
                        SettingsMenuEntryCard(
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

            val renderDetailCategoryPane: @Composable (Modifier, SettingsCategory, Boolean, Boolean, androidx.compose.foundation.lazy.LazyListState) -> Unit = { detailMod, category, isChangelogPage, isDownloadHistoryPage, listState ->
                LazyColumn(
                    state = listState,
                    modifier = detailMod,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(bottom = 140.dp, top = 8.dp)
                ) {
                        when (category) {
                            SettingsCategory.APPEARANCE -> {
                                item {
                                    SettingsSectionCard(
                                        title = "主题与色彩",
                                        icon = Icons.Rounded.Palette
                                    ) {
                                        Text(
                                            text = "主题色彩",
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))

                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            AppThemeMode.entries.forEach { mode ->
                                                val selected = themeMode == mode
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
                                                            Toast.makeText(context, "已切换主题：${mode.label}", Toast.LENGTH_SHORT).show()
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
                                                                text = mode.label,
                                                                fontWeight = FontWeight.Bold,
                                                                fontSize = 14.sp,
                                                                color = if (selected) ConceptPrimary else MaterialTheme.colorScheme.onSurface
                                                            )
                                                            Text(
                                                                text = mode.subtitle,
                                                                fontSize = 11.sp,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                                            )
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
                                        title = "播放页视觉样式",
                                        icon = Icons.Rounded.Album
                                    ) {
                                        Text(
                                            text = "封面样式",
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            CoverStyle.entries.forEach { style ->
                                                ConceptBorderlessChoicePill(
                                                    selected = coverStyle == style,
                                                    label = style.label,
                                                    accentColor = ConceptVioletAccent,
                                                    onClick = { viewModel.setCoverStyle(style) }
                                                )
                                            }
                                        }

                                        HorizontalDivider(
                                            modifier = Modifier.padding(vertical = 12.dp),
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        )

                                        Text(
                                            text = "播放页背景效果",
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            PlayerBackgroundStyle.entries.forEach { bgStyle ->
                                                ConceptBorderlessChoicePill(
                                                    selected = playerBackgroundStyle == bgStyle,
                                                    label = bgStyle.label,
                                                    accentColor = ConceptVioletAccent,
                                                    onClick = { viewModel.setPlayerBackgroundStyle(bgStyle) }
                                                )
                                            }
                                        }

                                        HorizontalDivider(
                                            modifier = Modifier.padding(vertical = 12.dp),
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        )

                                        SettingToggleRow(
                                            title = "封面智能动态取色",
                                            subtitle = "根据当前专辑封面主色调，自动搭配播放键与进度条颜色",
                                            checked = dynamicCoverAccentEnabled,
                                            onCheckedChange = { viewModel.setDynamicCoverAccentEnabled(it) }
                                        )

                                        HorizontalDivider(
                                            modifier = Modifier.padding(vertical = 12.dp),
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        )

                                        SettingToggleRow(
                                            title = "播放页屏幕常亮",
                                            subtitle = "在封面页、歌词页与横屏页播放时保持屏幕常亮，暂停或离开即恢复息屏",
                                            checked = lyricKeepScreenOn,
                                            onCheckedChange = { viewModel.setLyricKeepScreenOn(it) }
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
                                        title = "音效与听感调节",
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
                                                            text = "蝰蛇音效与调音台",
                                                            fontWeight = FontWeight.ExtraBold,
                                                            fontSize = 14.sp,
                                                            color = MaterialTheme.colorScheme.onSurface
                                                        )
                                                        Text(
                                                            text = if (audioEffectState.isEnabled) "已开启：${audioEffectState.currentPreset.label}" else "丰富声效预设 · 环绕声场 · 10段均衡器",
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
                                            title = "音量均衡",
                                            subtitle = if (isCarLoudnessTakeover) {
                                                "车载座舱路噪响度接管中（${carInterconnectState.cabinAcousticMode.label}已临时启用，切至原车直通或下车自动还原）"
                                            } else {
                                                "自动平衡不同歌曲的音量大小，切歌不再忽大忽小"
                                            },
                                            checked = if (isCarLoudnessTakeover) audioEffectState.volumeNormalizationEnabled else volumeNormalization,
                                            onCheckedChange = { viewModel.setVolumeNormalization(it) }
                                        )

                                        Spacer(modifier = Modifier.height(10.dp))

                                        SettingToggleRow(
                                            title = "夜间小音量补偿",
                                            subtitle = "小音量听歌时自动保留低音与人声细节，夜间听感更饱满",
                                            checked = audioEffectState.equalLoudnessCompensation,
                                            onCheckedChange = { AudioEffectManager.setEqualLoudnessCompensation(it) }
                                        )
                                    }
                                }

                                item {
                                    SettingsSectionCard(
                                        title = "在线音质与播放过渡",
                                        icon = Icons.Rounded.HighQuality
                                    ) {
                                        Text(
                                            text = "默认在线播放音质",
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            AudioQuality.entries.forEach { quality ->
                                                ConceptBorderlessChoicePill(
                                                    selected = preferredQuality == quality,
                                                    label = quality.label,
                                                    accentColor = ConceptMintAccent,
                                                    onClick = {
                                                        viewModel.setPreferredQuality(quality)
                                                        Toast.makeText(context, "默认音质：${quality.label}", Toast.LENGTH_SHORT).show()
                                                    }
                                                )
                                            }
                                        }

                                        HorizontalDivider(
                                            modifier = Modifier.padding(vertical = 12.dp),
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        )

                                        SettingToggleRow(
                                            title = "移动网络省流",
                                            subtitle = "使用手机流量时默认听 320K 高品音质，连接 Wi-Fi 自动恢复无损",
                                            checked = wifiOnlyLossless,
                                            onCheckedChange = { viewModel.setWifiOnlyLossless(it) }
                                        )

                                        HorizontalDivider(
                                            modifier = Modifier.padding(vertical = 12.dp),
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        )

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                                Text(
                                                    text = "切歌淡入淡出",
                                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                                                )
                                                Text(
                                                    text = if (crossfadeSeconds == 0) "已关闭" else "切歌时 ${crossfadeSeconds} 秒平滑过渡",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            Text(
                                                text = if (crossfadeSeconds == 0) "关闭" else "${crossfadeSeconds} 秒",
                                                color = ConceptPrimary,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.sp,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                        Slider(
                                            value = crossfadeSeconds.toFloat(),
                                            onValueChange = { viewModel.setCrossfadeSeconds(kotlin.math.round(it).toInt()) },
                                            valueRange = 0f..6f,
                                            steps = 5,
                                            colors = SliderDefaults.colors(thumbColor = ConceptPrimary, activeTrackColor = ConceptPrimary)
                                        )

                                        HorizontalDivider(
                                            modifier = Modifier.padding(vertical = 8.dp),
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        )

                                        SettingToggleRow(
                                            title = "副歌速刷",
                                            subtitle = "切歌时直接从高潮副歌段落开始试听",
                                            checked = climaxModeEnabled,
                                            onCheckedChange = { viewModel.setClimaxMode(it) },
                                            thumbColor = VipGold
                                        )
                                    }
                                }
                            }

                            SettingsCategory.PLAYBACK_CONTROL -> {
                                item {
                                    SettingsSectionCard(
                                        title = "与其他应用的声音共存",
                                        icon = Icons.Rounded.Layers
                                    ) {
                                        Text(
                                            text = "选择其他应用发声或导航播报时，音乐的播放方式",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontSize = 11.8.sp,
                                            lineHeight = 16.5.sp
                                        )
                                        Spacer(modifier = Modifier.height(10.dp))

                                        val focusChoices = listOf(
                                            Triple(
                                                AudioFocusMode.EXCLUSIVE,
                                                "独占播放",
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
                                                            Toast.makeText(context, "已切换为：$modeTitle", Toast.LENGTH_SHORT).show()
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
                                                                Toast.makeText(context, "已切换为：$modeTitle", Toast.LENGTH_SHORT).show()
                                                            },
                                                            colors = RadioButtonDefaults.colors(selectedColor = ConceptCoralAccent)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                item {
                                    SettingsSectionCard(
                                        title = "耳机插拔与有线线控",
                                        icon = Icons.Rounded.Headphones
                                    ) {
                                        SettingToggleRow(
                                            title = "有线耳机线控切歌",
                                            subtitle = "通过有线耳机暂停键（中键）双击/三击切换上下首",
                                            checked = wiredHeadsetControlEnabled,
                                            onCheckedChange = { enabled ->
                                                viewModel.setWiredHeadsetControlEnabled(enabled)
                                                val msg = if (enabled) "已开启有线耳机双击/三击切歌" else "已关闭有线耳机多击切歌"
                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            }
                                        )

                                        if (wiredHeadsetControlEnabled) {
                                            Spacer(modifier = Modifier.height(10.dp))

                                            SettingToggleRow(
                                                title = "交换双击/三击切歌方向",
                                                subtitle = if (swapHeadsetDoubleTripleClick) "当前：双击上一首 · 三击下一首" else "当前：双击下一首 · 三击上一首（默认）",
                                                checked = swapHeadsetDoubleTripleClick,
                                                onCheckedChange = { swapped ->
                                                    viewModel.setSwapHeadsetDoubleTripleClick(swapped)
                                                }
                                            )

                                            Spacer(modifier = Modifier.height(8.dp))

                                            ConceptBorderlessChoicePill(
                                                selected = wiredAdvancedExpanded,
                                                label = if (wiredAdvancedExpanded) "收起连击速度与按键说明" else "更多线控微调与按键说明",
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
                                            title = "断开耳机自动暂停",
                                            subtitle = "拔出有线耳机或蓝牙断开时自动暂停播放",
                                            checked = pauseOnHeadsetDisconnect,
                                            onCheckedChange = { viewModel.setPauseOnHeadsetDisconnect(it) }
                                        )

                                        Spacer(modifier = Modifier.height(10.dp))

                                        SettingToggleRow(
                                            title = "连接耳机自动开始播放",
                                            subtitle = "插入有线耳机或连上蓝牙耳机时自动恢复播放",
                                            checked = autoPlayOnHeadsetConnect,
                                            onCheckedChange = { enabled ->
                                                viewModel.setAutoPlayOnHeadsetConnect(enabled)
                                                val msg = if (enabled) "已开启连接耳机自动播放" else "已关闭连接耳机自动播放"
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
                                                    label = "有线耳机插入自动播",
                                                    accentColor = ConceptCoralAccent,
                                                    onClick = { viewModel.setAutoPlayOnWiredConnect(!autoPlayOnWiredConnect) }
                                                )
                                                ConceptBorderlessChoicePill(
                                                    selected = autoPlayOnBluetoothConnect,
                                                    label = "蓝牙耳机连接自动播",
                                                    accentColor = ConceptCoralAccent,
                                                    onClick = { viewModel.setAutoPlayOnBluetoothConnect(!autoPlayOnBluetoothConnect) }
                                                )
                                            }
                                        }
                                    }
                                }

                                item {
                                    SettingsSectionCard(
                                        title = "播放与启动行为",
                                        icon = Icons.Rounded.Tune
                                    ) {
                                        SettingToggleRow(
                                            title = "启动时自动续播",
                                            subtitle = "打开应用后自动恢复上次正在听的歌曲",
                                            checked = autoPlayOnStartup,
                                            onCheckedChange = { viewModel.setAutoPlayOnStartup(it) }
                                        )

                                        Spacer(modifier = Modifier.height(10.dp))

                                        SettingToggleRow(
                                            title = "播放/暂停音量渐入渐出",
                                            subtitle = "点击播放或暂停时音量柔和过渡，不突兀",
                                            checked = smoothPlayPauseFade,
                                            onCheckedChange = { viewModel.setSmoothPlayPauseFade(it) }
                                        )

                                        Spacer(modifier = Modifier.height(10.dp))

                                        SettingToggleRow(
                                            title = "横放手机自动进入横屏播放",
                                            subtitle = if (systemAutoRotateEnabled) {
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
                            }

                            SettingsCategory.LYRICS -> {
                                item {
                                    SettingsSectionCard(
                                        title = "歌词排版与视觉",
                                        icon = Icons.Rounded.Lyrics
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "全屏歌词字号",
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
                                                text = "译文与注音字号比例",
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
                                                text = "歌词对齐方式",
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
                                                    ConceptBorderlessChoicePill(
                                                        selected = lyricAlignment == align,
                                                        label = align.label,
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
                                            title = "逐字流光歌词",
                                            subtitle = "开启逐字同步渐变高亮，关闭则切换整行高亮更省电",
                                            checked = lyricWordByWord,
                                            onCheckedChange = { viewModel.setLyricWordByWord(it) }
                                        )

                                        Spacer(modifier = Modifier.height(10.dp))

                                        SettingToggleRow(
                                            title = "阶梯景深模糊",
                                            subtitle = "非当前演唱的歌词随距离自然柔和虚化",
                                            checked = lyricBlurEnabled,
                                            onCheckedChange = { viewModel.setLyricBlurEnabled(it) }
                                        )

                                        Spacer(modifier = Modifier.height(10.dp))

                                        SettingToggleRow(
                                            title = "播放页屏幕常亮",
                                            subtitle = "在封面页、歌词页与横屏页播放时保持屏幕常亮，暂停或离开即恢复息屏",
                                            checked = lyricKeepScreenOn,
                                            onCheckedChange = { viewModel.setLyricKeepScreenOn(it) }
                                        )
                                    }
                                }

                                item {
                                    SettingsSectionCard(
                                        title = "蓝牙耳机/音箱歌词延迟校准",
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

                            SettingsCategory.SPEED_SLEEP -> {
                                item {
                                    SettingsSectionCard(
                                        title = "倍速与音调调节",
                                        icon = Icons.Rounded.Speed
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = "倍速 ${String.format(Locale.getDefault(), "%.2f", playbackSpeed)}x · 音调 ${String.format(Locale.getDefault(), "%.2f", playbackPitch)}x",
                                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            if (playbackSpeed != 1.0f || playbackPitch != 1.0f) {
                                                Spacer(modifier = Modifier.width(8.dp))
                                                TextButton(onClick = { viewModel.resetSpeedAndPitch() }) {
                                                    Text("恢复原速", color = ConceptPrimary, maxLines = 1, softWrap = false)
                                                }
                                            }
                                        }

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
                                            title = "变速联动变调",
                                            subtitle = "音调随倍速同步升降",
                                            checked = linkPitchToSpeed,
                                            onCheckedChange = { viewModel.setLinkPitchToSpeed(it) }
                                        )
                                    }
                                }

                                item(key = "sleep_timer_card") {
                                    // 独立局部订阅每秒倒计时与所选预设，避免外层 SettingsScreen 重组
                                    val sleepTimerRemainingSec by remember(viewModel) {
                                        viewModel.uiState.map { it.sleepTimerRemainingSec }.distinctUntilChanged()
                                    }.collectAsStateWithLifecycle(initialValue = viewModel.uiState.value.sleepTimerRemainingSec)
                                    val sleepTimerSelectedPresetMinutes by remember(viewModel) {
                                        viewModel.uiState.map { it.sleepTimerSelectedPresetMinutes }.distinctUntilChanged()
                                    }.collectAsStateWithLifecycle(initialValue = viewModel.uiState.value.sleepTimerSelectedPresetMinutes)
                                    val isSleepActive = sleepTimerRemainingSec > 0L || sleepPendingStopAtTrackEnd
                                    val sleepStatusText = when {
                                        sleepTimerRemainingSec > 0L -> "剩余 ${sleepTimerRemainingSec / 60}分${sleepTimerRemainingSec % 60}秒"
                                        sleepPendingStopAtTrackEnd -> "播完当前歌曲后停止"
                                        else -> "定时未开启"
                                    }
                                    SettingsSectionCard(
                                        title = "睡眠定时关闭",
                                        icon = Icons.Rounded.Bedtime
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text("睡眠定时", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
                                                Text(
                                                    text = sleepStatusText,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = if (isSleepActive) ConceptPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            if (isSleepActive) {
                                                Spacer(modifier = Modifier.width(8.dp))
                                                TextButton(onClick = { viewModel.cancelSleepTimer() }) {
                                                    Text("取消定时", color = MaterialTheme.colorScheme.error, maxLines = 1, softWrap = false)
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
                                                    label = "${mins}分钟",
                                                    accentColor = ConceptPrimary,
                                                    onClick = {
                                                        viewModel.setSleepTimer(mins, sleepStopAfterCurrentSong)
                                                        Toast.makeText(context, "已设置 $mins 分钟后停止", Toast.LENGTH_SHORT).show()
                                                    }
                                                )
                                            }
                                            ConceptBorderlessChoicePill(
                                                selected = sleepPendingStopAtTrackEnd && sleepTimerRemainingSec == 0L,
                                                label = "播完本首",
                                                accentColor = ConceptPrimary,
                                                onClick = {
                                                    viewModel.setSleepTimer(0, true)
                                                    Toast.makeText(context, "将在当前歌曲播完后暂停", Toast.LENGTH_SHORT).show()
                                                }
                                            )
                                        }

                                        Spacer(modifier = Modifier.height(8.dp))

                                        SettingToggleRow(
                                            title = "播完当前歌曲再停",
                                            subtitle = "倒计时结束后等待当前歌曲自然播完",
                                            checked = sleepStopAfterCurrentSong,
                                            onCheckedChange = { viewModel.setSleepStopAfterCurrentSongPreference(it) }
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
                                        title = "本地与云盘曲库偏好",
                                        icon = Icons.Rounded.LibraryMusic
                                    ) {
                                        Text(
                                            text = "「本地/云盘」默认打开页面",
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = "从「我的」进入本地/云盘时默认展示的页面，也可随时在页面右上角切换",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontSize = 11.5.sp
                                        )
                                        Spacer(modifier = Modifier.height(10.dp))
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            com.concept.music.data.model.LocalCloudDefaultTab.entries.forEach { tab ->
                                                ConceptBorderlessChoicePill(
                                                    selected = localDefaultTab == tab,
                                                    label = tab.label,
                                                    accentColor = ConceptCyanAccent,
                                                    onClick = {
                                                        com.concept.music.data.vip.VipManager.localMusic.setDefaultTab(tab)
                                                        Toast.makeText(context, "默认显示页已设为「${tab.label}」", Toast.LENGTH_SHORT).show()
                                                    }
                                                )
                                            }
                                        }

                                        HorizontalDivider(
                                            modifier = Modifier.padding(vertical = 12.dp),
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        )

                                        SettingToggleRow(
                                            title = "本地歌曲缺歌词时自动联网查找",
                                            subtitle = "优先读取本地自带或已绑定的歌词，没有时自动联网匹配逐字同步歌词",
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
                                    if (isDownloadHistoryPage) {
                                        DownloadHistorySubPageContent()
                                    } else {
                                        DownloadSettingsSectionContent(
                                            context = context,
                                            refreshTick = systemPermissionRefreshTick,
                                            onOpenDownloadHistory = { showDownloadHistorySubPage = true }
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

                            SettingsCategory.FEEDBACK -> {
                                item {
                                    FeedbackGuideSectionContent(context = context)
                                }
                            }

                            SettingsCategory.ABOUT -> {
                                item {
                                    if (isChangelogPage) {
                                        ChangelogSubPageContent(appVersionInfo = appVersionInfo)
                                    } else {
                                        AboutAppSectionContent(
                                            context = context,
                                            appVersionInfo = appVersionInfo,
                                            updateState = updateCheckState,
                                            onOpenChangelog = { showChangelogSubPage = true },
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
                                            text = when {
                                                showChangelogSubPage -> "更新日志"
                                                showDownloadHistorySubPage -> "最近下载记录"
                                                else -> "设置 · ${effectiveMasterDetailCategory.title}"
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
                                                when {
                                                    showChangelogSubPage -> showChangelogSubPage = false
                                                    showDownloadHistorySubPage -> showDownloadHistorySubPage = false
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

                            val detailTransitionState = Triple(effectiveMasterDetailCategory, showChangelogSubPage, showDownloadHistorySubPage)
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
                                val (cat, isChangelogPage, isDownloadHistoryPage) = paneState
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
                                    isChangelogPage,
                                    isDownloadHistoryPage,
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
                val subPageTransitionState = Triple(activeCategory, showChangelogSubPage, showDownloadHistorySubPage)
                val settingsReducedMotion = LocalReducedMotionEnabled.current
                val isDarkStage = LocalIsDarkTheme.current

                AnimatedContent(
                    targetState = subPageTransitionState,
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                    transitionSpec = {
                        fun depth(state: Triple<SettingsCategory?, Boolean, Boolean>): Int = when {
                            state.second || state.third -> 2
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
                ) { (category, isChangelogPage, isDownloadHistoryPage) ->
                    val pageDepth = when {
                        isChangelogPage || isDownloadHistoryPage -> 2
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
                    val pageTitle = when {
                        isChangelogPage -> "更新日志"
                        isDownloadHistoryPage -> "最近下载记录"
                        category != null -> category.title
                        else -> "设置"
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
                                                            isChangelogPage -> showChangelogSubPage = false
                                                            isDownloadHistoryPage -> showDownloadHistorySubPage = false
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
                                            isChangelogPage,
                                            isDownloadHistoryPage,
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
                containerColor = conceptFloatingCardColor(),
                title = {
                    Text(
                        text = "重置日常听歌习惯记录？",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold)
                    )
                },
                text = {
                    Text(
                        text = "将清空本机记录的猜你喜欢快速切歌、自动减少推荐及不同时段听歌偏好。\n\n你的听歌统计、红心收藏、上面勾选的语种/曲风偏好和屏蔽名单都会完整保留。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 19.sp
                    )
                },
                dismissButton = {
                    TextButton(onClick = { showResetImplicitDialog = false }) {
                        Text("取消", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                confirmButton = {
                    ConceptTonalActionButton(
                        text = "确认重置",
                        accentColor = ConceptCoralAccent,
                        onClick = {
                            showResetImplicitDialog = false
                            recPrefController?.onResetImplicitWeights?.invoke()
                        }
                    )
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
