package com.concept.music.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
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
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.concept.music.BuildConfig
import com.concept.music.data.kugou.NetworkClientProvider
import com.concept.music.data.model.AudioQuality
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionState
import com.concept.music.service.AppPermissionType
import com.concept.music.service.AudioCacheLimit
import com.concept.music.service.AudioCacheManager
import com.concept.music.service.AudioEffectManager
import com.concept.music.service.AudioFocusMode
import com.concept.music.service.DetailedCacheStats
import com.concept.music.service.HeadsetClickSensitivity
import com.concept.music.service.MusicDownloadManager
import com.concept.music.service.DownloadTaskStatus
import com.concept.music.ui.theme.*
import com.concept.music.ui.viewmodel.BLUETOOTH_LYRIC_OFFSET_MAX_MS
import com.concept.music.ui.viewmodel.BLUETOOTH_LYRIC_OFFSET_MIN_MS
import com.concept.music.ui.viewmodel.CoverStyle
import com.concept.music.ui.viewmodel.LyricAlignment
import com.concept.music.ui.viewmodel.MusicPlayerViewModel
import com.concept.music.ui.viewmodel.PlayerBackgroundStyle
import com.concept.music.util.SecurityGuards
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import okhttp3.Request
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
        subtitle = "深浅主题 · 唱片样式 · 播放背景"
    ),
    WIDGETS(
        title = "桌面小组件",
        subtitle = "四规格样式 · 实时预览 · 一键添加"
    ),
    AUDIO_QUALITY(
        title = "音质与音效",
        subtitle = "蝰蛇调音 · 默认音质 · 切歌过渡"
    ),
    PLAYBACK_CONTROL(
        title = "外设与播放控制",
        subtitle = "多应用混音 · 耳机线控 · 后台保活"
    ),
    CAR_INTERCONNECT(
        title = "车载互联与座舱声学",
        subtitle = "主驾皇帝位 · 导航闪避 · 中控蓝牙歌词"
    ),
    RECOMMENDATION_PREFERENCE(
        title = "偏好设置",
        subtitle = "推荐模式 · 语种曲风强度 · 屏蔽与本地画像"
    ),
    LYRICS(
        title = "歌词显示设置",
        subtitle = "字号排版 · 景深虚化 · 蓝牙校准"
    ),
    SPEED_SLEEP(
        title = "倍速与睡眠定时",
        subtitle = "倍速升降调 · 睡眠定时自动停止"
    ),
    STORAGE(
        title = "存储与缓存",
        subtitle = "空间占比 · 容量上限 · 分项清理"
    ),
    DOWNLOAD(
        title = "下载",
        subtitle = "下载音质 · 保存目录 · 标签内嵌"
    ),
    PERMISSIONS(
        title = "权限管理",
        subtitle = "透明用途说明 · 独立自主开关"
    ),
    FEEDBACK(
        title = "问题反馈与建议",
        subtitle = "Issue 规范示例 · 一键复制环境"
    ),
    ABOUT(
        title = "关于微风音乐",
        subtitle = "版本检查更新 · 更新日志 · 开源声明"
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: MusicPlayerViewModel,
    onBackClick: () -> Unit,
    onOpenViperEffect: () -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    val uiState by viewModel.uiState.collectAsState()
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
    val sleepTimerRemainingSec = uiState.sleepTimerRemainingSec
    val sleepStopAfterCurrentSong = uiState.sleepStopAfterCurrentSong
    val sleepPendingStopAtTrackEnd = uiState.sleepPendingStopAtTrackEnd
    val climaxModeEnabled = uiState.climaxModeEnabled
    val crossfadeSeconds = uiState.crossfadeSeconds
    val volumeNormalization = uiState.volumeNormalization
    val wifiOnlyLossless = uiState.wifiOnlyLossless
    val pauseOnHeadsetDisconnect = uiState.pauseOnHeadsetDisconnect
    val allowPlayWithOtherApps = uiState.allowPlayWithOtherApps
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
    val keepPlayingOnTaskRemoved = uiState.keepPlayingOnTaskRemoved
    val autoPlayOnStartup = uiState.autoPlayOnStartup
    val smoothPlayPauseFade = uiState.smoothPlayPauseFade
    val motionOrientationPermissionEnabled = uiState.motionOrientationPermissionEnabled

    val cacheSizeBytes by AudioCacheManager.cacheSizeBytes.collectAsState()
    val detailedCacheStats by AudioCacheManager.detailedStats.collectAsState()
    val carInterconnectState by com.concept.music.service.CarSessionManager.state.collectAsState()
    val cacheLimit by AudioCacheManager.cacheLimit.collectAsState()
    val downloadConfig by MusicDownloadManager.config.collectAsState()
    val localDefaultTab by com.concept.music.data.vip.VipManager.localMusic.defaultTab.collectAsState()
    val localOnlineLyricFallback by com.concept.music.data.vip.VipManager.localMusic.onlineLyricFallbackEnabled.collectAsState()
    val appVersionInfo = remember(context) { com.concept.music.ui.components.resolveAppVersionInfo(context) }
    val themeMode by ThemeManager.themeMode.collectAsState()
    val audioEffectState by AudioEffectManager.state.collectAsState()
    val permissionState by AppPermissionManager.state.collectAsState()
    val recPrefController = rememberRecommendationPreferenceController()
    var recBlacklistTab by rememberSaveable { mutableIntStateOf(0) }
    var recBlacklistExpanded by rememberSaveable { mutableStateOf(false) }
    var showResetImplicitDialog by remember { mutableStateOf(false) }

    var batteryWhitelisted by remember { mutableStateOf(isIgnoringBatteryOptimizations(context)) }
    var systemPermissionRefreshTick by remember { mutableIntStateOf(0) }
    var showKeepAliveGuidanceDialog by remember { mutableStateOf(false) }
    val settingsNotificationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        systemPermissionRefreshTick += 1
        if (granted) {
            com.concept.music.service.PlaybackService.refreshMediaNotificationCustomLayout()
            Toast.makeText(context, "已授予系统通知权限，媒体播放卡片与后台保活已就绪", Toast.LENGTH_SHORT).show()
        } else {
            com.concept.music.service.BackgroundKeepAliveAdapter.openMediaNotificationSettings(context)
        }
    }
    val keepAliveDiagnostics = remember(
        systemPermissionRefreshTick,
        keepPlayingOnTaskRemoved,
        permissionState.backgroundGuardianEnabled,
        permissionState.notificationMediaEnabled
    ) {
        com.concept.music.service.BackgroundKeepAliveAdapter.diagnose(
            context = context,
            keepPlayingOnTaskRemoved = keepPlayingOnTaskRemoved
        )
    }
    var updateCheckState by remember { mutableStateOf<UpdateCheckResult>(UpdateCheckResult.Idle) }
    LaunchedEffect(context) {
        com.concept.music.widget.BreezeWidgetPrefs.init(context)
    }
    val widgetConfig by com.concept.music.widget.BreezeWidgetPrefs.config.collectAsState()
    var activeWidgetCount by remember(context) {
        mutableIntStateOf(com.concept.music.widget.BreezeWidgetManager.countActiveWidgets(context))
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                batteryWhitelisted = isIgnoringBatteryOptimizations(context)
                activeWidgetCount = com.concept.music.widget.BreezeWidgetManager.countActiveWidgets(context)
                systemPermissionRefreshTick += 1
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val adaptiveInfo = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current
    val isMasterDetail = adaptiveInfo.useMasterDetailSettings

    var activeCategoryName by rememberSaveable { mutableStateOf<String?>(null) }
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

    // 若权限管理中关闭了「音乐下载与歌词保存」，自动退出并隐藏「下载」设置项
    LaunchedEffect(permissionState.musicDownloadEnabled, activeCategory) {
        if (activeCategory == SettingsCategory.DOWNLOAD && !permissionState.musicDownloadEnabled) {
            showDownloadHistorySubPage = false
            activeCategoryName = null
        }
    }

    // 处于更新日志、最近下载记录子页面或二级菜单时，系统返回手势逐级退回上一层（平板左右分栏模式下仅对三级子页拦截返回，且受全局浮层门控）
    val isCoveredByGlobalOverlay = LocalGlobalOverlayCoversNavContent.current
    BackHandler(
        enabled = !isCoveredByGlobalOverlay && if (isMasterDetail) {
            showChangelogSubPage || showDownloadHistorySubPage
        } else {
            activeCategory != null || showChangelogSubPage || showDownloadHistorySubPage
        }
    ) {
        when {
            showChangelogSubPage -> showChangelogSubPage = false
            showDownloadHistorySubPage -> showDownloadHistorySubPage = false
            else -> activeCategoryName = null
        }
    }

    LaunchedEffect(activeCategory) {
        if (activeCategory == null || activeCategory == SettingsCategory.STORAGE) {
            AudioCacheManager.refreshCacheSize(context)
        }
    }

    val isSleepActive = sleepTimerRemainingSec > 0L || sleepPendingStopAtTrackEnd
    val sleepStatusText = when {
        sleepTimerRemainingSec > 0L -> "剩余 ${sleepTimerRemainingSec / 60}分${sleepTimerRemainingSec % 60}秒"
        sleepPendingStopAtTrackEnd -> "播完当前歌曲后停止"
        else -> "定时未开启"
    }

    val masterListState = rememberLazyListState()
    val detailListState = rememberLazyListState()
    val isSettingsTopBarScrolled by remember(isMasterDetail, activeCategoryName, showChangelogSubPage, showDownloadHistorySubPage) {
        derivedStateOf {
            if (!isMasterDetail && activeCategoryName == null && !showChangelogSubPage && !showDownloadHistorySubPage) {
                masterListState.canScrollBackward
            } else {
                detailListState.canScrollBackward || (isMasterDetail && masterListState.canScrollBackward)
            }
        }
    }

    ConceptStageBackground(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            topBar = {
                com.concept.music.ui.theme.ConceptScrollAwareTopBarContainer(
                    isScrolled = isSettingsTopBarScrolled
                ) {
                TopAppBar(
                    title = {
                        Text(
                            text = when {
                                showChangelogSubPage -> "更新日志"
                                showDownloadHistorySubPage -> "最近下载记录"
                                isMasterDetail -> "设置 · ${effectiveMasterDetailCategory.title}"
                                activeCategory != null -> activeCategory.title
                                else -> "设置"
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
                                    !isMasterDetail && activeCategory != null -> activeCategoryName = null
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
                    item {
                        SettingsGroupHeader(title = "视听与显示")
                    }
                    item {
                        SettingsMenuEntryCard(
                            category = SettingsCategory.APPEARANCE,
                            icon = Icons.Rounded.Palette,
                            accentColor = ConceptVioletAccent,
                            statusText = "${themeMode.label} · ${coverStyle.label}",
                            selected = highlightedCat == SettingsCategory.APPEARANCE,
                            onClick = { selectCategoryAction(SettingsCategory.APPEARANCE) }
                        )
                    }
                    item {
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
                    item {
                        SettingsMenuEntryCard(
                            category = SettingsCategory.LYRICS,
                            icon = Icons.Rounded.Lyrics,
                            accentColor = ConceptCyanAccent,
                            statusText = "${lyricFontSize.toInt()}sp · ${lyricAlignment.label}",
                            selected = highlightedCat == SettingsCategory.LYRICS,
                            onClick = { selectCategoryAction(SettingsCategory.LYRICS) }
                        )
                    }

                    item {
                        Spacer(modifier = Modifier.height(2.dp))
                        SettingsGroupHeader(title = "播放与控制")
                    }
                    item {
                        val recPrefState = recPrefController.prefState
                        val recBlockedCnt = recPrefState.blockedPreferenceCount + recPrefState.totalBlacklistCount
                        val recStatus = if (recBlockedCnt > 0) {
                            "${recPrefState.preference.mode.label} · 屏蔽$recBlockedCnt"
                        } else {
                            "${recPrefState.preference.mode.label}模式"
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
                    item {
                        SettingsMenuEntryCard(
                            category = SettingsCategory.AUDIO_QUALITY,
                            icon = Icons.Rounded.HighQuality,
                            accentColor = ConceptMintAccent,
                            statusText = if (audioEffectState.isEnabled) "${preferredQuality.shortBadge} · 蝰蛇开" else preferredQuality.label,
                            selected = highlightedCat == SettingsCategory.AUDIO_QUALITY,
                            onClick = { selectCategoryAction(SettingsCategory.AUDIO_QUALITY) }
                        )
                    }
                    item {
                        SettingsMenuEntryCard(
                            category = SettingsCategory.PLAYBACK_CONTROL,
                            icon = Icons.Rounded.Headphones,
                            accentColor = ConceptCoralAccent,
                            statusText = audioFocusMode.label,
                            selected = highlightedCat == SettingsCategory.PLAYBACK_CONTROL,
                            onClick = { selectCategoryAction(SettingsCategory.PLAYBACK_CONTROL) }
                        )
                    }
                    if (!BuildConfig.IS_TABLET_FLAVOR) {
                        item {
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
                    item {
                        val speedPitchStatus = when {
                            isSleepActive -> sleepStatusText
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

                    item {
                        Spacer(modifier = Modifier.height(2.dp))
                        SettingsGroupHeader(title = "系统与信息")
                    }
                    item {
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
                        item {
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
                    item {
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
                    item {
                        SettingsMenuEntryCard(
                            category = SettingsCategory.FEEDBACK,
                            icon = Icons.Rounded.BugReport,
                            accentColor = ConceptRoseAccent,
                            statusText = "GitHub Issue",
                            selected = highlightedCat == SettingsCategory.FEEDBACK,
                            onClick = { selectCategoryAction(SettingsCategory.FEEDBACK) }
                        )
                    }
                    item {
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

            val renderDetailCategoryPane: @Composable (Modifier, SettingsCategory, Boolean, Boolean) -> Unit = { detailMod, category, isChangelogPage, isDownloadHistoryPage ->
                LazyColumn(
                    state = detailListState,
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
                                            subtitle = "提取封面主色渲染播放键与进度条",
                                            checked = dynamicCoverAccentEnabled,
                                            onCheckedChange = { viewModel.setDynamicCoverAccentEnabled(it) }
                                        )
                                    }
                                }

                                item {
                                    SettingsSectionCard(
                                        title = "本地与云盘曲库偏好",
                                        icon = Icons.Rounded.LibraryMusic
                                    ) {
                                        Text(
                                            text = "「本地/云盘」默认显示页面",
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = "从「我的」进入本地/云盘时默认展示的页面，也可在页面右上角菜单随时切换",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontSize = 11.5.sp
                                        )
                                        Spacer(modifier = Modifier.height(10.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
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
                                            title = "本地歌曲缺失歌词时自动联网匹配",
                                            subtitle = "优先读取单曲绑定、同目录、独立歌词目录与内嵌歌词，均无时联网匹配酷狗逐字歌词",
                                            checked = localOnlineLyricFallback,
                                            onCheckedChange = { enabled ->
                                                com.concept.music.data.vip.VipManager.localMusic.setOnlineLyricFallbackEnabled(enabled)
                                            }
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
                                    onRemoveBlacklist = recPrefController.onRemoveBlacklist
                                )
                            }

                            SettingsCategory.AUDIO_QUALITY -> {
                                item {
                                    SettingsSectionCard(
                                        title = "音效与母带调音",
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
                                                            text = if (audioEffectState.isEnabled) "已启用：${audioEffectState.currentPreset.label}" else "声效库 · 声场调音 · 10段均衡器",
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

                                        SettingToggleRow(
                                            title = "音量均衡",
                                            subtitle = "平衡不同歌曲间的音量差异",
                                            checked = volumeNormalization,
                                            onCheckedChange = { viewModel.setVolumeNormalization(it) }
                                        )

                                        Spacer(modifier = Modifier.height(10.dp))

                                        SettingToggleRow(
                                            title = "夜间小音量等响度补偿",
                                            subtitle = "低音量聆听时自动补偿低频与高频细节",
                                            checked = audioEffectState.equalLoudnessCompensation,
                                            onCheckedChange = { AudioEffectManager.setEqualLoudnessCompensation(it) }
                                        )
                                    }
                                }

                                item {
                                    SettingsSectionCard(
                                        title = "在线播放音质与过渡",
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
                                            subtitle = "移动网络下播放 320K 高品，Wi-Fi 下恢复无损",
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
                                            Column(modifier = Modifier.weight(1f)) {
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
                                                fontSize = 13.sp
                                            )
                                        }
                                        Slider(
                                            value = crossfadeSeconds.toFloat(),
                                            onValueChange = { viewModel.setCrossfadeSeconds(it.toInt()) },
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
                                            subtitle = "直达歌曲副歌精华段落",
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
                                        title = "音频焦点与多应用并发",
                                        icon = Icons.Rounded.Layers
                                    ) {
                                        SettingToggleRow(
                                            title = "允许与其他应用同时播放",
                                            subtitle = "开启后刷视频、玩游戏或发语音时不中断音乐播放",
                                            checked = allowPlayWithOtherApps,
                                            onCheckedChange = { enabled ->
                                                viewModel.setAllowPlayWithOtherApps(enabled)
                                                val msg = if (enabled) "已开启与其他应用同时播放" else "已恢复独占音频焦点模式"
                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            }
                                        )

                                        HorizontalDivider(
                                            modifier = Modifier.padding(vertical = 12.dp),
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        )

                                        Text(
                                            text = "音频焦点与导航/通知音闪避策略",
                                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                                        )
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = audioFocusMode.subtitle,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            lineHeight = 16.sp
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            AudioFocusMode.entries.forEach { mode ->
                                                ConceptBorderlessChoicePill(
                                                    selected = audioFocusMode == mode,
                                                    label = mode.label,
                                                    accentColor = ConceptCoralAccent,
                                                    onClick = {
                                                        viewModel.setAudioFocusMode(mode)
                                                        Toast.makeText(context, "音频焦点模式：${mode.label}", Toast.LENGTH_SHORT).show()
                                                    }
                                                )
                                            }
                                        }
                                    }
                                }

                                item {
                                    SettingsSectionCard(
                                        title = "外设与有线耳机线控",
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

                                            Spacer(modifier = Modifier.height(10.dp))

                                            Text(
                                                text = "线控连击灵敏度（多击判定间隔）",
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

                                        HorizontalDivider(
                                            modifier = Modifier.padding(vertical = 12.dp),
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        )

                                        SettingToggleRow(
                                            title = "断开耳机自动暂停",
                                            subtitle = "拔出有线耳机或蓝牙断开时暂停播放",
                                            checked = pauseOnHeadsetDisconnect,
                                            onCheckedChange = { viewModel.setPauseOnHeadsetDisconnect(it) }
                                        )

                                        Spacer(modifier = Modifier.height(10.dp))

                                        SettingToggleRow(
                                            title = "连接耳机（有线/蓝牙）自动开始播放",
                                            subtitle = "插入有线耳机或蓝牙音频设备连接成功时自动恢复播放",
                                            checked = autoPlayOnHeadsetConnect,
                                            onCheckedChange = { enabled ->
                                                viewModel.setAutoPlayOnHeadsetConnect(enabled)
                                                val msg = if (enabled) "已开启连接耳机自动播放" else "已关闭连接耳机自动播放"
                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            }
                                        )

                                        if (autoPlayOnHeadsetConnect) {
                                            Spacer(modifier = Modifier.height(8.dp))
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically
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

                                        HorizontalDivider(
                                            modifier = Modifier.padding(vertical = 12.dp),
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        )

                                        BluetoothLyricCompensationSection(
                                            enabled = bluetoothLyricOffsetEnabled,
                                            offsetMs = bluetoothLyricOffsetMs,
                                            isBluetoothConnected = isBluetoothAudioConnected,
                                            onEnabledChange = { viewModel.setBluetoothLyricOffsetEnabled(it) },
                                            onOffsetChange = { viewModel.setBluetoothLyricOffsetMs(it) }
                                        )
                                    }
                                }

                                item {
                                    SettingsSectionCard(
                                        title = "播放行为与后台保活",
                                        icon = Icons.Rounded.Tune
                                    ) {
                                        SettingToggleRow(
                                            title = "启动时自动续播",
                                            subtitle = "打开应用后自动恢复上次播放",
                                            checked = autoPlayOnStartup,
                                            onCheckedChange = { viewModel.setAutoPlayOnStartup(it) }
                                        )

                                        Spacer(modifier = Modifier.height(10.dp))

                                        SettingToggleRow(
                                            title = "播放/暂停音量渐入渐出",
                                            subtitle = "点击播放或暂停时平滑过渡音量",
                                            checked = smoothPlayPauseFade,
                                            onCheckedChange = { viewModel.setSmoothPlayPauseFade(it) }
                                        )

                                        Spacer(modifier = Modifier.height(10.dp))

                                        SettingToggleRow(
                                            title = "横放手机自动进入横屏播放",
                                            subtitle = "需开启系统自动旋转，仅在封面播放页生效",
                                            checked = motionOrientationPermissionEnabled,
                                            onCheckedChange = { enabled ->
                                                viewModel.setMotionOrientationPermissionEnabled(enabled)
                                            }
                                        )

                                        HorizontalDivider(
                                            modifier = Modifier.padding(vertical = 12.dp),
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        )

                                        SettingToggleRow(
                                            title = "底部任务栏清理后保持后台播放",
                                            subtitle = "在系统最近任务列表划掉卡片时，保持后台音乐继续播放不中断",
                                            checked = keepPlayingOnTaskRemoved,
                                            onCheckedChange = { viewModel.setKeepPlayingOnTaskRemoved(it) }
                                        )

                                        Spacer(modifier = Modifier.height(12.dp))

                                        val keepAliveCardTint = when (keepAliveDiagnostics.healthLevel) {
                                            com.concept.music.service.BackgroundKeepAliveHealthLevel.READY -> ConceptMintAccent
                                            com.concept.music.service.BackgroundKeepAliveHealthLevel.NEEDS_OEM_POLICY_AND_LOCK -> ConceptPrimary
                                            com.concept.music.service.BackgroundKeepAliveHealthLevel.NEEDS_PERMISSION_OR_TOGGLE -> ConceptAmberAccent
                                            com.concept.music.service.BackgroundKeepAliveHealthLevel.RESTRICTED_BY_SYSTEM -> ConceptCoralAccent
                                        }
                                        val keepAliveRomShort = com.concept.music.service.BackgroundKeepAliveAdapter.shortLabelFor(keepAliveDiagnostics.rom)

                                        Surface(
                                            shape = RoundedCornerShape(16.dp),
                                            color = keepAliveCardTint.copy(alpha = 0.11f),
                                            contentColor = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .softCardClickable(
                                                    shape = RoundedCornerShape(16.dp),
                                                    onClick = { showKeepAliveGuidanceDialog = true }
                                                )
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                                verticalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        modifier = Modifier.weight(1f)
                                                    ) {
                                                        Icon(
                                                            imageVector = when (keepAliveDiagnostics.healthLevel) {
                                                                com.concept.music.service.BackgroundKeepAliveHealthLevel.READY -> Icons.Rounded.VerifiedUser
                                                                com.concept.music.service.BackgroundKeepAliveHealthLevel.NEEDS_OEM_POLICY_AND_LOCK -> Icons.Rounded.Shield
                                                                else -> Icons.Rounded.BatteryChargingFull
                                                            },
                                                            contentDescription = null,
                                                            tint = keepAliveCardTint,
                                                            modifier = Modifier.size(21.dp)
                                                        )
                                                        Spacer(modifier = Modifier.width(10.dp))
                                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                            Row(
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                            ) {
                                                                Text(
                                                                    text = "后台播放保活与系统适配",
                                                                    fontWeight = FontWeight.Bold,
                                                                    fontSize = 14.sp,
                                                                    color = MaterialTheme.colorScheme.onSurface
                                                                )
                                                                Surface(
                                                                    shape = RoundedCornerShape(6.dp),
                                                                    color = keepAliveCardTint.copy(alpha = 0.16f)
                                                                ) {
                                                                    Text(
                                                                        text = keepAliveRomShort,
                                                                        fontSize = 10.sp,
                                                                        fontWeight = FontWeight.Bold,
                                                                        color = keepAliveCardTint,
                                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.5.dp)
                                                                    )
                                                                }
                                                            }
                                                            Text(
                                                                text = keepAliveDiagnostics.summaryDetail,
                                                                fontSize = 11.sp,
                                                                lineHeight = 15.5.sp,
                                                                color = keepAliveCardTint
                                                            )
                                                        }
                                                    }
                                                    Icon(
                                                        imageVector = Icons.Rounded.ChevronRight,
                                                        contentDescription = null,
                                                        tint = keepAliveCardTint
                                                    )
                                                }

                                                FlowRow(
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    verticalArrangement = Arrangement.spacedBy(5.dp)
                                                ) {
                                                    val notifBadgeTint = if (keepAliveDiagnostics.isNotificationReady) ConceptMintAccent else ConceptAmberAccent
                                                    val batteryBadgeTint = if (keepAliveDiagnostics.isIgnoringBatteryOptimizations) ConceptMintAccent else ConceptAmberAccent
                                                    val bgRestrictTint = if (!keepAliveDiagnostics.isBackgroundRestricted) ConceptMintAccent else ConceptCoralAccent
                                                    listOf(
                                                        Triple(
                                                            if (keepAliveDiagnostics.isNotificationReady) "媒体通知已就绪" else "通知权限待开启",
                                                            notifBadgeTint,
                                                            keepAliveDiagnostics.isNotificationReady
                                                        ),
                                                        Triple(
                                                            if (keepAliveDiagnostics.isIgnoringBatteryOptimizations) "电池白名单已开" else "电池未加白名单",
                                                            batteryBadgeTint,
                                                            keepAliveDiagnostics.isIgnoringBatteryOptimizations
                                                        ),
                                                        Triple(
                                                            if (!keepAliveDiagnostics.isBackgroundRestricted) "后台未受限" else "系统限制后台",
                                                            bgRestrictTint,
                                                            !keepAliveDiagnostics.isBackgroundRestricted
                                                        )
                                                    ).forEach { (badgeLabel, tint, _) ->
                                                        Surface(
                                                            shape = RoundedCornerShape(7.dp),
                                                            color = tint.copy(alpha = 0.14f)
                                                        ) {
                                                            Text(
                                                                text = badgeLabel,
                                                                fontSize = 10.5.sp,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = tint,
                                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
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
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text("全屏歌词字号", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
                                            Text("${lyricFontSize.toInt()} sp", color = ConceptPrimary, fontWeight = FontWeight.Bold)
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
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text("译文/注音字号比例", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
                                            Text("${(lyricTranslationScale * 100).roundToInt()}%", color = ConceptPrimary, fontWeight = FontWeight.Bold)
                                        }
                                        Slider(
                                            value = lyricTranslationScale,
                                            onValueChange = { viewModel.setLyricTranslationScale(it) },
                                            valueRange = 0.65f..0.95f,
                                            colors = SliderDefaults.colors(thumbColor = ConceptPrimary, activeTrackColor = ConceptPrimary)
                                        )

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text("歌词对齐方式", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                            subtitle = "开启 KRC 逐字渐变高亮，关闭则切换整行高亮更省电",
                                            checked = lyricWordByWord,
                                            onCheckedChange = { viewModel.setLyricWordByWord(it) }
                                        )

                                        Spacer(modifier = Modifier.height(10.dp))

                                        SettingToggleRow(
                                            title = "阶梯景深模糊",
                                            subtitle = "非当前唱诵行随距离自然虚化",
                                            checked = lyricBlurEnabled,
                                            onCheckedChange = { viewModel.setLyricBlurEnabled(it) }
                                        )

                                        Spacer(modifier = Modifier.height(10.dp))

                                        SettingToggleRow(
                                            title = "歌词屏幕常亮",
                                            subtitle = "处于全屏歌词页或横屏播放页时保持屏幕常亮不息屏",
                                            checked = lyricKeepScreenOn,
                                            onCheckedChange = { viewModel.setLyricKeepScreenOn(it) }
                                        )
                                    }
                                }

                                item {
                                    SettingsSectionCard(
                                        title = "蓝牙歌词音画同步补偿",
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
                                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                                            )
                                            if (playbackSpeed != 1.0f || playbackPitch != 1.0f) {
                                                TextButton(onClick = { viewModel.resetSpeedAndPitch() }) {
                                                    Text("恢复原速", color = ConceptPrimary)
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

                                item {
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
                                                TextButton(onClick = { viewModel.cancelSleepTimer() }) {
                                                    Text("取消定时", color = MaterialTheme.colorScheme.error)
                                                }
                                            }
                                        }

                                        Spacer(modifier = Modifier.height(6.dp))

                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            listOf(15, 30, 45, 60).forEach { mins ->
                                                val targetSec = mins * 60L
                                                val isPresetActive = sleepTimerRemainingSec in (targetSec - 14 * 60L).coerceAtLeast(1L)..targetSec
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
                                        onSyncLyricOffset = { viewModel.notifyCarLyricOffsetChanged() }
                                    )
                                }
                            }
                        }
                }
            }

            if (isMasterDetail) {
                // 平板横屏左右并排分栏（Master-Detail）：加宽左栏一级菜单宽度，确保卡片标题单行完整显示不折行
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
                                    tween(if (settingsReducedMotion) 90 else 190, delayMillis = if (settingsReducedMotion) 0 else 25, easing = ConceptMotion.EmphasizedDecelerate)
                                ),
                                initialContentExit = fadeOut(
                                    tween(if (settingsReducedMotion) 80 else 110, easing = ConceptMotion.EmphasizedAccelerate)
                                ),
                                sizeTransform = SizeTransform(clip = false) { _, _ -> snap() }
                            )
                        },
                        label = "MasterDetailRightPaneTransition"
                    ) { (cat, isChangelogPage, isDownloadHistoryPage) ->
                        renderDetailCategoryPane(
                            Modifier.fillMaxSize(),
                            cat,
                            isChangelogPage,
                            isDownloadHistoryPage
                        )
                    }
                }
            } else {
                val subPageTransitionState = Triple(activeCategory, showChangelogSubPage, showDownloadHistorySubPage)
                val settingsReducedMotion = LocalReducedMotionEnabled.current

                AnimatedContent(
                    targetState = subPageTransitionState,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    transitionSpec = {
                        fun depth(state: Triple<SettingsCategory?, Boolean, Boolean>): Int = when {
                            state.second || state.third -> 2
                            state.first != null -> 1
                            else -> 0
                        }
                        if (settingsReducedMotion) {
                            ContentTransform(
                                targetContentEnter = fadeIn(tween(90)),
                                initialContentExit = fadeOut(tween(80)),
                                sizeTransform = SizeTransform(clip = false) { _, _ -> snap() }
                            )
                        } else if (depth(targetState) > depth(initialState)) {
                            // M3 Expressive 轻盈融合推入（中短距位移 + 0.955→1.0 柔和缩放 + 丝滑交叠淡变）
                            ContentTransform(
                                targetContentEnter = slideInHorizontally(
                                    initialOffsetX = { fullWidth -> (fullWidth * 0.30f).toInt() },
                                    animationSpec = tween(durationMillis = ConceptMotion.SUBPAGE_ENTER_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                                ) + scaleIn(
                                    initialScale = 0.955f,
                                    transformOrigin = TransformOrigin(0.82f, 0.5f),
                                    animationSpec = tween(durationMillis = ConceptMotion.SUBPAGE_ENTER_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                                ) + fadeIn(tween(durationMillis = 270, delayMillis = 30, easing = ConceptMotion.EmphasizedDecelerate)),
                                initialContentExit = slideOutHorizontally(
                                    targetOffsetX = { fullWidth -> -(fullWidth * 0.12f).toInt() },
                                    animationSpec = tween(durationMillis = ConceptMotion.SUBPAGE_ENTER_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                                ) + scaleOut(
                                    targetScale = 0.965f,
                                    transformOrigin = TransformOrigin(0.35f, 0.5f),
                                    animationSpec = tween(durationMillis = ConceptMotion.SUBPAGE_ENTER_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                                ) + fadeOut(tween(durationMillis = 190, easing = ConceptMotion.EmphasizedAccelerate)),
                                sizeTransform = SizeTransform(clip = false) { _, _ -> snap() }
                            )
                        } else {
                            ContentTransform(
                                targetContentEnter = slideInHorizontally(
                                    initialOffsetX = { fullWidth -> -(fullWidth * 0.12f).toInt() },
                                    animationSpec = tween(durationMillis = ConceptMotion.SUBPAGE_EXIT_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                                ) + scaleIn(
                                    initialScale = 0.965f,
                                    transformOrigin = TransformOrigin(0.35f, 0.5f),
                                    animationSpec = tween(durationMillis = ConceptMotion.SUBPAGE_EXIT_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                                ) + fadeIn(tween(durationMillis = 240, delayMillis = 25, easing = ConceptMotion.EmphasizedDecelerate)),
                                initialContentExit = slideOutHorizontally(
                                    targetOffsetX = { fullWidth -> (fullWidth * 0.30f).toInt() },
                                    animationSpec = tween(durationMillis = ConceptMotion.SUBPAGE_EXIT_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                                ) + scaleOut(
                                    targetScale = 0.955f,
                                    transformOrigin = TransformOrigin(0.82f, 0.5f),
                                    animationSpec = tween(durationMillis = ConceptMotion.SUBPAGE_EXIT_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                                ) + fadeOut(tween(durationMillis = 190, easing = ConceptMotion.EmphasizedAccelerate)),
                                sizeTransform = SizeTransform(clip = false) { _, _ -> snap() }
                            )
                        }
                    },
                    label = "SettingsSubPageTransition"
                ) { (category, isChangelogPage, isDownloadHistoryPage) ->
                    val sidePad = if (adaptiveInfo.isLargeScreenDevice) 24.dp else 16.dp
                    val maxCardW = if (adaptiveInfo.isLargeScreenDevice) 820.dp else androidx.compose.ui.unit.Dp.Unspecified
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        if (category == null) {
                            renderMasterMenuList(
                                Modifier
                                    .then(if (maxCardW != androidx.compose.ui.unit.Dp.Unspecified) Modifier.widthIn(max = maxCardW) else Modifier)
                                    .fillMaxSize()
                                    .padding(horizontal = sidePad),
                                null
                            )
                        } else {
                            renderDetailCategoryPane(
                                Modifier
                                    .then(if (maxCardW != androidx.compose.ui.unit.Dp.Unspecified) Modifier.widthIn(max = maxCardW) else Modifier)
                                    .fillMaxSize()
                                    .padding(horizontal = sidePad),
                                category,
                                isChangelogPage,
                                isDownloadHistoryPage
                            )
                        }
                    }
                }
            }
        }

        if (showKeepAliveGuidanceDialog) {
            BackgroundKeepAliveGuidanceDialog(
                diagnostics = keepAliveDiagnostics,
                onRequestNotificationPermission = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        runCatching {
                            settingsNotificationPermLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                        }.onFailure {
                            com.concept.music.service.BackgroundKeepAliveAdapter.openMediaNotificationSettings(context)
                        }
                    } else {
                        com.concept.music.service.BackgroundKeepAliveAdapter.openMediaNotificationSettings(context)
                    }
                },
                onOpenNotificationSettings = {
                    com.concept.music.service.BackgroundKeepAliveAdapter.openMediaNotificationSettings(context)
                },
                onRequestBatteryWhitelist = {
                    com.concept.music.service.BackgroundKeepAliveAdapter.requestIgnoreBatteryOptimizations(context)
                },
                onOpenOemBatterySettings = { rom ->
                    com.concept.music.service.BackgroundKeepAliveAdapter.openOemBatteryStrategySettings(context, rom)
                },
                onOpenOemAutoStartSettings = { rom ->
                    com.concept.music.service.BackgroundKeepAliveAdapter.openOemAutoStartSettings(context, rom)
                },
                onOpenAppDetails = {
                    com.concept.music.service.BackgroundKeepAliveAdapter.openAppDetailsSettings(context)
                },
                onDismiss = { showKeepAliveGuidanceDialog = false }
            )
        }

        if (showResetImplicitDialog) {
            AlertDialog(
                onDismissRequest = { showResetImplicitDialog = false },
                shape = RoundedCornerShape(24.dp),
                containerColor = conceptFloatingCardColor(),
                title = {
                    Text(
                        text = "重置本地隐式权重？",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.ExtraBold)
                    )
                },
                text = {
                    Text(
                        text = "将清空微风本机记录的「猜你喜欢」秒切降权、尝鲜探针自动收紧记录与时段微调。\n\n你的听歌统计、红心收藏、官方语种/曲风偏好与云端屏蔽名单都会完整保留。",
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
                            recPrefController.onResetImplicitWeights()
                        }
                    )
                }
            )
        }
    }
}
