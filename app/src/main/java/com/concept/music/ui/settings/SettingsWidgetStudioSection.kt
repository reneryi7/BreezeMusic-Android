package com.concept.music.ui.settings

import android.widget.Toast
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.AddToHomeScreen
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptVioletAccent
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.MusicPlayerViewModel
import com.concept.music.ui.viewmodel.PlayMode
import com.concept.music.widget.BreezeWidgetArtPipeline
import com.concept.music.widget.BreezeWidgetConfig
import com.concept.music.widget.BreezeWidgetManager
import com.concept.music.widget.BreezeWidgetPinAdapter
import com.concept.music.widget.BreezeWidgetPlaybackSnapshot
import com.concept.music.widget.BreezeWidgetPrefs
import com.concept.music.widget.BreezeWidgetSizeClass
import com.concept.music.widget.BreezeWidgetStyle
import com.concept.music.widget.BreezeWidgetThemeMode
import com.concept.music.widget.OemWidgetPinGuidance
import com.concept.music.widget.WidgetHostRom
import com.concept.music.widget.WidgetLoadedArtwork
import com.concept.music.widget.WidgetPinAttemptResult
import com.concept.music.widget.WidgetPinAttemptStatus
import com.concept.music.widget.WidgetPinStrategy
import com.concept.music.widget.resolveBreezeWidgetPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * 设置页独立「桌面小组件」工坊：
 * - 实时复用 BreezeWidgetRenderer 离屏引擎呈现与手机/平板桌面 1:1 像素同源预览；
 * - 支持切换黑胶封套 / 流光封面 / 水彩叠层三风格、四尺寸形态、明暗壁纸模拟与透明度调节；
 * - 任意配置改动实时同步到桌面全部微风小组件，并支持一键固定到桌面。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsWidgetStudioSection(
    viewModel: MusicPlayerViewModel,
    requestedSizeClassName: String? = null
) {
    val context = LocalContext.current
    val isAppDark = LocalIsDarkTheme.current
    val isSystemDark = isSystemInDarkTheme()
    LaunchedEffect(context) {
        BreezeWidgetPrefs.init(context)
        BreezeWidgetManager.syncGeneratedPickerPreviews(context, userInitiated = false)
    }

    val config by BreezeWidgetPrefs.config.collectAsState()
    // 精准切片订阅小组件预览关心的低频字段，彻底隔离播放进度与评论等高频字段导致的每秒 5 次整页重组
    val playerSlice by remember(viewModel) {
        viewModel.uiState.map { st ->
            val lines = st.currentLyric.lines
            val lIdx = st.currentLyricIndex
            val queue = st.playlistQueue
            val idx = st.currentIndex
            WidgetStudioPlayerSlice(
                currentSong = st.currentSong,
                nextSong1 = if (queue.size > 1 && idx in queue.indices) queue[(idx + 1) % queue.size] else null,
                nextSong2 = if (queue.size > 2 && idx in queue.indices) queue[(idx + 2) % queue.size] else null,
                isPlaying = st.isPlaying,
                playMode = st.playMode,
                durationMs = st.durationMs,
                prevLyric = lines.getOrNull(lIdx - 1)?.text?.trim().orEmpty(),
                currentLyric = lines.getOrNull(lIdx)?.text?.trim().orEmpty().ifBlank { "耳畔微风起 · 帧享真无损" },
                nextLyric = lines.getOrNull(lIdx + 1)?.text?.trim().orEmpty()
            )
        }.distinctUntilChanged()
    }.collectAsState(initial = viewModel.uiState.value.let { st ->
        val lines = st.currentLyric.lines
        val lIdx = st.currentLyricIndex
        val queue = st.playlistQueue
        val idx = st.currentIndex
        WidgetStudioPlayerSlice(
            currentSong = st.currentSong,
            nextSong1 = if (queue.size > 1 && idx in queue.indices) queue[(idx + 1) % queue.size] else null,
            nextSong2 = if (queue.size > 2 && idx in queue.indices) queue[(idx + 2) % queue.size] else null,
            isPlaying = st.isPlaying,
            playMode = st.playMode,
            durationMs = st.durationMs,
            prevLyric = lines.getOrNull(lIdx - 1)?.text?.trim().orEmpty(),
            currentLyric = lines.getOrNull(lIdx)?.text?.trim().orEmpty().ifBlank { "耳畔微风起 · 帧享真无损" },
            nextLyric = lines.getOrNull(lIdx + 1)?.text?.trim().orEmpty()
        )
    })

    var selectedSize by remember {
        mutableStateOf(
            requestedSizeClassName?.let { name ->
                runCatching { BreezeWidgetSizeClass.valueOf(name) }.getOrNull()
            } ?: BreezeWidgetSizeClass.CARD_4X2
        )
    }
    LaunchedEffect(requestedSizeClassName) {
        val parsed = requestedSizeClassName?.let { name ->
            runCatching { BreezeWidgetSizeClass.valueOf(name) }.getOrNull()
        }
        if (parsed != null) {
            selectedSize = parsed
        }
    }
    var darkWallpaperPreview by remember { mutableStateOf(isAppDark) }
    var activeWidgetCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(context) {
        activeWidgetCount = withContext(Dispatchers.IO) {
            BreezeWidgetManager.countActiveWidgets(context)
        }
    }
    val detectedRom = remember { BreezeWidgetPinAdapter.detectCurrentRom() }
    var pinGuidanceDialog by remember { mutableStateOf<OemWidgetPinGuidance?>(null) }
    var lastPinAttemptResult by remember { mutableStateOf<WidgetPinAttemptResult?>(null) }
    var sessionConfirmedBlockedByRom by remember { mutableStateOf(false) }
    var pendingPinBaselineIds by remember { mutableStateOf<Set<Int>?>(null) }
    var pendingPinTargetSize by remember { mutableStateOf<BreezeWidgetSizeClass?>(null) }
    var pinWatchJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val studioScope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val windowInfo = LocalWindowInfo.current
    val currentWindowFocused by rememberUpdatedState(windowInfo.isWindowFocused)

    // 监听小组件真实落地广播（ColorOS / AOSP / OneUI 确认添加后立即刷新计数与反馈）
    LaunchedEffect(Unit) {
        BreezeWidgetManager.widgetPinnedEvents.collect { pinnedSize ->
            activeWidgetCount = withContext(Dispatchers.IO) {
                BreezeWidgetManager.countActiveWidgets(context)
            }
            pendingPinBaselineIds = null
            pendingPinTargetSize = null
            pinGuidanceDialog = null
            Toast.makeText(
                context,
                "已成功将「${pinnedSize.gridSpec} ${pinnedSize.label}」添加到桌面",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    // 返回前台时在 IO 协程比对活跃 Widget ID 集合差值，避免 ON_RESUME 主线程跨进程 AppWidgetManager Binder IPC
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                studioScope.launch {
                    val nowIds = withContext(Dispatchers.IO) {
                        BreezeWidgetManager.snapshotActiveWidgetIds(context)
                    }
                    activeWidgetCount = nowIds.size
                    val baseIds = pendingPinBaselineIds
                    if (baseIds != null && nowIds.any { it !in baseIds }) {
                        val addedSize = pendingPinTargetSize ?: selectedSize
                        pendingPinBaselineIds = null
                        pendingPinTargetSize = null
                        pinGuidanceDialog = null
                        Toast.makeText(
                            context,
                            "已成功添加「${addedSize.gridSpec} ${addedSize.label}」到桌面",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 构造实时预览快照：优先展示当前播放曲目与真实歌词，空闲态展示优雅的微风演示样例
    val previewSnapshot = remember(playerSlice) {
        val current = playerSlice.currentSong
        if (current != null) {
            BreezeWidgetPlaybackSnapshot.fromSong(
                song = current,
                nextSong1 = playerSlice.nextSong1,
                nextSong2 = playerSlice.nextSong2,
                isPlaying = playerSlice.isPlaying,
                isFavorite = true,
                playMode = playerSlice.playMode,
                prevLyric = playerSlice.prevLyric,
                currentLyric = playerSlice.currentLyric,
                nextLyric = playerSlice.nextLyric,
                positionMs = if (playerSlice.durationMs > 0L) playerSlice.durationMs / 3 else 68_000L,
                durationMs = playerSlice.durationMs.coerceAtLeast(210_000L)
            )
        } else {
            BreezeWidgetPlaybackSnapshot(
                songId = "demo_breeze",
                title = "Foggy Moon",
                artist = "She Her Her Hers",
                album = "Still Dreaming",
                qualityBadge = "Hi-Res",
                isPlaying = true,
                isFavorite = true,
                playMode = PlayMode.REPEAT_ALL,
                prevLyric = "海面微光轻轻拍打夜色海岸",
                currentLyric = "在微风里听见无损原声的层次",
                nextLyric = "每一帧流光都与旋律同频呼吸",
                positionMs = 94_000L,
                durationMs = 246_000L
            )
        }
    }

    var loadedArtwork by remember {
        mutableStateOf(WidgetLoadedArtwork(null, null, null, null))
    }
    LaunchedEffect(
        previewSnapshot.songId,
        previewSnapshot.coverUrl,
        previewSnapshot.nextCoverUrl1,
        previewSnapshot.nextCoverUrl2,
        config.style
    ) {
        loadedArtwork = BreezeWidgetArtPipeline.loadArtwork(
            context = context,
            snapshot = previewSnapshot,
            needStackedNextCovers = config.style == BreezeWidgetStyle.WATERCOLOR_GALLERY
        )
    }

    val palette = remember(config, isAppDark, isSystemDark, loadedArtwork.extractedPalette) {
        resolveBreezeWidgetPalette(
            config = config,
            isAppDark = isAppDark,
            coverSeedColor = loadedArtwork.extractedPalette?.dominantAccent,
            coverSecondaryColor = loadedArtwork.extractedPalette?.secondaryAccent,
            coverTertiaryColor = loadedArtwork.extractedPalette?.tertiaryAccent,
            isSystemDark = isSystemDark
        )
    }

    fun applyConfig(transform: (BreezeWidgetConfig) -> BreezeWidgetConfig) {
        BreezeWidgetPrefs.update(context, transform)
        BreezeWidgetManager.onConfigChanged(context)
    }

    fun triggerAdaptedPin(
        targetSize: BreezeWidgetSizeClass,
        initialStrategy: WidgetPinStrategy = WidgetPinStrategy.STANDARD_CLEAN,
        bypassSessionFastGuide: Boolean = false
    ) {
        pinWatchJob?.cancel()
        // 本次会话已实测 ColorOS 桌面直接拦截关闭确认页时，再次点击零等待直出可视化手动放置指引（引导内仍可手动强试）
        if (!bypassSessionFastGuide &&
            sessionConfirmedBlockedByRom &&
            detectedRom == WidgetHostRom.COLOR_OS &&
            initialStrategy == WidgetPinStrategy.STANDARD_CLEAN
        ) {
            pinGuidanceDialog = BreezeWidgetPinAdapter.buildOemPinGuidance(detectedRom, targetSize)
            return
        }
        val result = BreezeWidgetManager.requestPinWidgetAdapted(
            context = context,
            sizeClass = targetSize,
            strategy = initialStrategy
        )
        lastPinAttemptResult = result
        studioScope.launch {
            activeWidgetCount = withContext(Dispatchers.IO) {
                BreezeWidgetManager.countActiveWidgets(context)
            }
        }
        when (result.status) {
            WidgetPinAttemptStatus.BLOCKED_BY_PERMISSION,
            WidgetPinAttemptStatus.OEM_MANUAL_RECOMMENDED,
            WidgetPinAttemptStatus.LAUNCHER_UNSUPPORTED -> {
                pendingPinBaselineIds = null
                pendingPinTargetSize = null
                pinGuidanceDialog = BreezeWidgetPinAdapter.buildOemPinGuidance(result.rom, targetSize)
            }
            WidgetPinAttemptStatus.REQUESTED_MAY_PIN_SILENTLY,
            WidgetPinAttemptStatus.REQUESTED_AWAIT_CONFIRM -> {
                val baselineIds = result.beforeWidgetIds
                pendingPinBaselineIds = baselineIds
                pendingPinTargetSize = targetSize
                pinWatchJob = studioScope.launch {
                    // 单次轻量发起 + 快速回弹检测（ColorOS AddItemActivity 6–30ms 秒退时约 650ms 快速响应）+ 焦点/生命周期/ID集合三信号联合判定
                    var sawFocusLoss = false
                    for (tick in 0 until 6) {
                        delay(110L)
                        if (!currentWindowFocused) {
                            sawFocusLoss = true
                        }
                        if (pendingPinBaselineIds == null) return@launch
                    }

                    val idsAfterFirst = withContext(Dispatchers.IO) {
                        BreezeWidgetManager.snapshotActiveWidgetIds(context)
                    }
                    activeWidgetCount = idsAfterFirst.size
                    if (idsAfterFirst.any { it !in baselineIds }) {
                        sessionConfirmedBlockedByRom = false
                        pendingPinBaselineIds = null
                        pendingPinTargetSize = null
                        Toast.makeText(
                            context,
                            "已成功添加「${targetSize.gridSpec} ${targetSize.label}」到桌面",
                            Toast.LENGTH_SHORT
                        ).show()
                        return@launch
                    }

                    // 捕获典型快速回弹：曾短暂失焦（桌面确认页拉起）但在 ~660ms 内立即恢复前景聚焦且无新增 ID -> 桌面策略已主动关闭
                    val quickBounceRejected = sawFocusLoss &&
                        currentWindowFocused &&
                        lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                        result.rom == WidgetHostRom.COLOR_OS

                    if (!quickBounceRejected) {
                        val remainWaitMs = when (result.rom) {
                            WidgetHostRom.HYPER_OS_MIUI -> 950L
                            else -> 650L
                        }
                        delay(remainWaitMs)
                        if (pendingPinBaselineIds == null) return@launch
                        val idsAfterWait = withContext(Dispatchers.IO) {
                            BreezeWidgetManager.snapshotActiveWidgetIds(context)
                        }
                        activeWidgetCount = idsAfterWait.size
                        if (idsAfterWait.any { it !in baselineIds }) {
                            sessionConfirmedBlockedByRom = false
                            pendingPinBaselineIds = null
                            pendingPinTargetSize = null
                            Toast.makeText(
                                context,
                                "已成功添加「${targetSize.gridSpec} ${targetSize.label}」到桌面",
                                Toast.LENGTH_SHORT
                            ).show()
                            return@launch
                        }
                    }

                    // 只要当前页面已失焦（含系统半透明/底部确认浮层）或已退至 PAUSED，说明系统确认框仍处于展示中，交由 ON_RESUME / 广播确认
                    val isStillForegroundFocused =
                        lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                            currentWindowFocused
                    if (!isStillForegroundFocused) {
                        return@launch
                    }

                    if (result.rom == WidgetHostRom.COLOR_OS) {
                        sessionConfirmedBlockedByRom = true
                    }
                    pendingPinBaselineIds = null
                    pendingPinTargetSize = null
                    pinGuidanceDialog = BreezeWidgetPinAdapter.buildOemPinGuidance(result.rom, targetSize)
                }
            }
        }
    }

    SettingsSectionCard(
        title = "桌面小组件工坊",
        icon = Icons.Rounded.Widgets
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = if (activeWidgetCount > 0) {
                    "桌面已放置 $activeWidgetCount 个微风小组件 · 修改实时生效"
                } else {
                    "实时定制样式并一键固定至桌面"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.5.sp,
                modifier = Modifier.weight(1f).padding(end = 8.dp)
            )
            // 模拟深浅桌面壁纸切换胶囊
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
                modifier = Modifier.softClickable(
                    pressScale = 0.90f,
                    onClick = { darkWallpaperPreview = !darkWallpaperPreview }
                )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = if (darkWallpaperPreview) Icons.Rounded.DarkMode else Icons.Rounded.LightMode,
                        contentDescription = "切换预览壁纸明暗",
                        tint = ConceptVioletAccent,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = if (darkWallpaperPreview) "暗壁纸" else "亮壁纸",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // 四尺寸切换 Tab
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            BreezeWidgetSizeClass.entries.forEach { sizeClass ->
                ConceptBorderlessChoicePill(
                    selected = selectedSize == sizeClass,
                    label = "${sizeClass.gridSpec} ${sizeClass.label}",
                    accentColor = ConceptPrimary,
                    onClick = { selectedSize = sizeClass }
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 本地不透明度草稿状态：拖动滑块期间仅实时驱动预览背景层、0 次 SharedPreferences 写盘，松手后一次落盘推送桌面
        var draftBgAlpha by remember(config.sanitizedBackgroundAlpha) {
            mutableFloatStateOf(config.sanitizedBackgroundAlpha)
        }
        val previewConfig = remember(config, draftBgAlpha) {
            if (kotlin.math.abs(draftBgAlpha - config.sanitizedBackgroundAlpha) < 0.001f) config
            else config.copy(backgroundAlpha = draftBgAlpha)
        }

        // 实时高保真模拟桌面预览舞台 + 播放/暂停/纯音乐/空态即时切换
        var previewModeTag by remember { mutableStateOf("playing") } // playing | paused | instrumental | idle
        val effectivePreviewSnap = remember(previewSnapshot, previewModeTag) {
            when (previewModeTag) {
                "paused" -> previewSnapshot.copy(isPlaying = false)
                "instrumental" -> previewSnapshot.copy(
                    isPlaying = true,
                    prevLyric = "",
                    currentLyric = "",
                    nextLyric = "",
                    lyricTranslation = ""
                )
                "idle" -> BreezeWidgetPlaybackSnapshot(isPlaying = false)
                else -> previewSnapshot.copy(
                    isPlaying = true,
                    lyricTranslation = previewSnapshot.lyricTranslation.ifBlank {
                        if (previewSnapshot.songId == "demo_breeze") "Hear the lossless breeze along the shore" else ""
                    }
                )
            }
        }
        WidgetLivePreviewStage(
            sizeClass = selectedSize,
            config = previewConfig,
            snapshot = effectivePreviewSnap,
            palette = palette,
            artwork = if (previewModeTag == "idle") WidgetLoadedArtwork(null, null, null, null) else loadedArtwork,
            darkWallpaper = darkWallpaperPreview
        )
        Spacer(modifier = Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                "playing" to "播放态",
                "paused" to "暂停态",
                "instrumental" to "纯音乐",
                "idle" to "空态快捷"
            ).forEach { (key, label) ->
                ConceptBorderlessChoicePill(
                    selected = previewModeTag == key,
                    label = label,
                    accentColor = ConceptCyanAccent,
                    onClick = { previewModeTag = key }
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // 一键精选预设（5 套调优组合）
        Text(
            text = "一键精选预设",
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
        )
        Spacer(modifier = Modifier.height(6.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            com.concept.music.widget.BREEZE_WIDGET_PRESETS.forEach { preset ->
                val matched = config.style == preset.config.style &&
                    config.themeMode == preset.config.themeMode &&
                    config.dynamicCoverColor == preset.config.dynamicCoverColor &&
                    kotlin.math.abs(config.sanitizedBackgroundAlpha - preset.config.sanitizedBackgroundAlpha) < 0.05f
                ConceptBorderlessChoicePill(
                    selected = matched,
                    label = preset.label,
                    accentColor = ConceptPrimary,
                    onClick = {
                        draftBgAlpha = preset.config.sanitizedBackgroundAlpha
                        applyConfig { preset.config }
                    }
                )
            }
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 12.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        )

        // 视觉风格双选（A 液态杂志 · 默认 / C 轻盈水彩画廊）
        Text(
            text = "视觉风格",
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = config.style.subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 11.5.sp
        )
        Spacer(modifier = Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            BreezeWidgetStyle.entries.forEach { style ->
                ConceptBorderlessChoicePill(
                    selected = config.style == style,
                    label = style.label,
                    accentColor = ConceptVioletAccent,
                    onClick = { applyConfig { it.copy(style = style) } }
                )
            }
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 12.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        )

        // 卡片主题策略三选一
        Text(
            text = "小组件深浅主题",
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
        )
        Spacer(modifier = Modifier.height(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            BreezeWidgetThemeMode.entries.forEach { mode ->
                ConceptBorderlessChoicePill(
                    selected = config.themeMode == mode,
                    label = mode.label,
                    accentColor = ConceptPrimary,
                    onClick = { applyConfig { it.copy(themeMode = mode) } }
                )
            }
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 12.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        )

        // 背景不透明度调节
        val alphaPercent = (draftBgAlpha * 100f).roundToInt()
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                Text(
                    text = "卡片背景不透明度",
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                )
                Text(
                    text = "调低可透出桌面壁纸，呈现轻盈磨砂通透质感",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.5.sp
                )
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = ConceptPrimary.copy(alpha = 0.14f)
            ) {
                Text(
                    text = "${alphaPercent}%",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = ConceptPrimary,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                )
            }
        }
        Slider(
            value = draftBgAlpha,
            onValueChange = { next -> draftBgAlpha = next },
            onValueChangeFinished = {
                BreezeWidgetPrefs.update(context) { it.copy(backgroundAlpha = draftBgAlpha) }
                BreezeWidgetManager.onConfigChanged(context)
            },
            valueRange = BreezeWidgetConfig.MIN_BG_ALPHA..BreezeWidgetConfig.MAX_BG_ALPHA,
            colors = SliderDefaults.colors(
                thumbColor = ConceptPrimary,
                activeTrackColor = ConceptPrimary,
                inactiveTrackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
            )
        )

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 8.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
        )

        // 显示元素独立开关
        SettingToggleRow(
            title = "封面智能动态取色",
            subtitle = "根据专辑封面主色自动搭配背景与文字颜色，保证清晰易读",
            checked = config.dynamicCoverColor,
            onCheckedChange = { checked -> applyConfig { it.copy(dynamicCoverColor = checked) } },
            thumbColor = ConceptVioletAccent
        )
        Spacer(modifier = Modifier.height(10.dp))
        SettingToggleRow(
            title = "显示实时歌词",
            subtitle = "在桌面卡片上同步展示当前演唱歌词（大尺寸卡片同时展示上下句）",
            checked = config.showLyric,
            onCheckedChange = { checked -> applyConfig { it.copy(showLyric = checked) } },
            thumbColor = ConceptCyanAccent
        )
        Spacer(modifier = Modifier.height(10.dp))
        SettingToggleRow(
            title = "显示音质徽标",
            subtitle = "在歌名旁显示当前歌曲的 Hi-Res / 无损音质小标签",
            checked = config.showQualityBadge,
            onCheckedChange = { checked -> applyConfig { it.copy(showQualityBadge = checked) } },
            thumbColor = ConceptPrimary
        )

        Spacer(modifier = Modifier.height(14.dp))

        // 添加到桌面主按钮（支持自动添加的桌面一键拉起；OriginOS 或已确知拦截的 ColorOS 零等待直出可视化放置指引）
        val showManualFastLabel = detectedRom == WidgetHostRom.ORIGIN_OS ||
            (detectedRom == WidgetHostRom.COLOR_OS && sessionConfirmedBlockedByRom)
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = ConceptPrimary,
            contentColor = Color.White,
            modifier = Modifier
                .fillMaxWidth()
                .softCardClickable(
                    shape = RoundedCornerShape(16.dp),
                    pressScale = 0.97f,
                    onClick = { triggerAdaptedPin(selectedSize) }
                )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = if (showManualFastLabel) Icons.Rounded.Home else Icons.AutoMirrored.Rounded.AddToHomeScreen,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (showManualFastLabel) {
                        "放置 ${selectedSize.gridSpec} ${selectedSize.label} 到桌面（查看步骤）"
                    } else {
                        "添加 ${selectedSize.gridSpec} ${selectedSize.label} 到桌面"
                    },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.05f),
            modifier = Modifier
                .fillMaxWidth()
                .softCardClickable(
                    shape = RoundedCornerShape(12.dp),
                    pressScale = 0.97f,
                    onClick = {
                        pinGuidanceDialog = BreezeWidgetPinAdapter.buildOemPinGuidance(detectedRom, selectedSize)
                    }
                )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "本机已识别 ${detectedRom.displayName} · 查看手动添加到桌面图解与权限指引",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    pinGuidanceDialog?.let { initialGuidance ->
        OemWidgetPinGuidanceDialog(
            initialGuidance = initialGuidance,
            detectedRom = detectedRom,
            targetSize = selectedSize,
            currentStyle = config.style,
            lastAttempt = lastPinAttemptResult,
            onOpenPermissionSettings = { activeRom ->
                val opened = BreezeWidgetPinAdapter.openOemWidgetPermissionSettings(context, activeRom)
                if (!opened) {
                    Toast.makeText(context, "请手动前往系统设置 → 应用管理 → 微风音乐 → 权限管理检查桌面快捷方式", Toast.LENGTH_LONG).show()
                }
            },
            onRetryPin = {
                pinGuidanceDialog = null
                triggerAdaptedPin(
                    targetSize = selectedSize,
                    initialStrategy = WidgetPinStrategy.MINIMAL_NO_CALLBACK,
                    bypassSessionFastGuide = true
                )
            },
            onGoHomeDesktop = { activeGuidance ->
                pinGuidanceDialog = null
                BreezeWidgetPinAdapter.openSystemHomeLauncher(context)
                if (activeGuidance.desktopToastHint.isNotBlank()) {
                    Toast.makeText(context, activeGuidance.desktopToastHint, Toast.LENGTH_LONG).show()
                }
            },
            onDismiss = { pinGuidanceDialog = null }
        )
    }
}

@Immutable
private data class WidgetStudioPlayerSlice(
    val currentSong: com.concept.music.data.model.Song?,
    val nextSong1: com.concept.music.data.model.Song?,
    val nextSong2: com.concept.music.data.model.Song?,
    val isPlaying: Boolean,
    val playMode: PlayMode,
    val durationMs: Long,
    val prevLyric: String,
    val currentLyric: String,
    val nextLyric: String
)
