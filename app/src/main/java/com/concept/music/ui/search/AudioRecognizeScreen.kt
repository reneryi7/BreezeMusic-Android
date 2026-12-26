package com.concept.music.ui.search

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.compose.AsyncImage
import com.concept.music.data.kugou.AudioMatchCandidate
import com.concept.music.data.model.Song
import com.concept.music.data.repository.RecognizedSongRecord
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionType
import com.concept.music.ui.components.BadgeTag
import com.concept.music.ui.components.BreezeAudioMatchIcon
import com.concept.music.ui.components.SongItemRow
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.theme.ConceptAmberAccent
import com.concept.music.ui.theme.ConceptCoralAccent
import com.concept.music.ui.theme.ConceptCyanAccent
import com.concept.music.ui.theme.ConceptMintAccent
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptPrimaryDark
import com.concept.music.ui.theme.ConceptScrollAwareTopBarContainer
import com.concept.music.ui.theme.ConceptStageBackground
import com.concept.music.ui.theme.LocalConceptAdaptiveInfo
import com.concept.music.ui.theme.LocalGlobalOverlayCoversNavContent
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.LocalReducedMotionEnabled
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.rememberIsLifecycleStarted
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.AudioRecognizePhase
import com.concept.music.ui.viewmodel.AudioRecognizeUiState
import com.concept.music.ui.viewmodel.AudioRecognizeViewModel
import kotlinx.coroutines.flow.StateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 沉浸式「听歌识曲」独立页面：
 * - 无边框微风通透视觉，复用原创「微风声纹音符」作为实时分贝响应主舞台；
 * - 严格遵守 Draw-Phase 零重组规范、减弱动画门控、前后台停帧与麦克风即时释放铁律；
 * - 支持自动暂停当前音乐、3.5s 起流式递进识曲、最佳匹配大卡 + 多版本候选列表与本地最近识曲记录。
 */
@Composable
fun AudioRecognizeScreen(
    onBack: () -> Unit,
    onBeforeStartListening: () -> Unit = {},
    onSongClick: (Song, List<Song>) -> Unit,
    onPlayNext: (Song) -> Unit = {},
    onSongMoreClick: (Song) -> Unit = {},
    onOpenSearch: () -> Unit = {},
    currentSong: Song? = null,
    viewModel: AudioRecognizeViewModel = viewModel(),
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val isDark = LocalIsDarkTheme.current
    val adaptiveInfo = LocalConceptAdaptiveInfo.current
    val isLifecycleStarted = rememberIsLifecycleStarted()
    val isCoveredByGlobalOverlay = LocalGlobalOverlayCoversNavContent.current

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val audioLevelState = viewModel.audioLevelFlow.collectAsStateWithLifecycle()
    val permissionState by AppPermissionManager.state.collectAsStateWithLifecycle()

    val lifecycleOwner = LocalLifecycleOwner.current
    var hasLaunchedAutoStart by rememberSaveable { mutableStateOf(false) }

    val triggerStartRecognition: () -> Unit = remember(viewModel, onBeforeStartListening) {
        {
            onBeforeStartListening()
            viewModel.startListening()
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            triggerStartRecognition()
        } else {
            viewModel.markPermissionRequired("未获得系统麦克风权限，无法采集环境旋律。请重新授权或在系统设置中开启。")
        }
    }

    val requestAndStartRecognition: () -> Unit = {
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.MICROPHONE_RECOGNITION)) {
            viewModel.markDisabledInAppPermission()
        } else if (AppPermissionManager.hasMicrophoneRecordPermission(context)) {
            triggerStartRecognition()
        } else {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    // 首次进入页面自动启动听歌识曲，实现 0 二次点击极速抓歌
    LaunchedEffect(Unit) {
        if (!hasLaunchedAutoStart) {
            hasLaunchedAutoStart = true
            requestAndStartRecognition()
        }
    }

    // 从系统权限设置页授权返回时，若当前处于 PERMISSION_REQUIRED 状态则自动重检并重置状态
    DisposableEffect(lifecycleOwner, context, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (viewModel.uiState.value.phase == AudioRecognizePhase.PERMISSION_REQUIRED &&
                    AppPermissionManager.hasMicrophoneRecordPermission(context)
                ) {
                    if (AppPermissionManager.isPermissionEnabled(AppPermissionType.MICROPHONE_RECOGNITION)) {
                        viewModel.resetPermissionRequiredToIdle()
                    } else {
                        viewModel.markDisabledInAppPermission()
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    // 切后台/息屏瞬间立即停止录音释放系统麦克风，零后台占用（配置变更重建不中断识曲）
    LaunchedEffect(isLifecycleStarted) {
        if (!isLifecycleStarted &&
            !context.isChangingConfigurationsHost() &&
            uiState.phase == AudioRecognizePhase.LISTENING
        ) {
            viewModel.stopListening(resetToIdle = true)
        }
    }

    // 响应应用内权限开关实时联动
    LaunchedEffect(permissionState.microphoneRecognitionEnabled) {
        if (!permissionState.microphoneRecognitionEnabled && uiState.phase == AudioRecognizePhase.LISTENING) {
            viewModel.markDisabledInAppPermission()
        }
    }

    // 匹配成功给予一次克制清晰的轻触觉反馈
    LaunchedEffect(uiState.phase) {
        if (uiState.phase == AudioRecognizePhase.MATCHED) {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }
    }

    // 离页强制释放麦克风句柄（屏幕旋转/分屏配置变更除外）
    DisposableEffect(context, viewModel) {
        onDispose {
            if (!context.isChangingConfigurationsHost()) {
                viewModel.stopListening(resetToIdle = false)
            }
        }
    }

    BackHandler(enabled = !isCoveredByGlobalOverlay) {
        viewModel.stopListening(resetToIdle = false)
        onBack()
    }

    val listState = rememberLazyListState()
    val isTopBarScrolled by remember(listState) {
        derivedStateOf { listState.canScrollBackward }
    }

    ConceptStageBackground(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            ConceptScrollAwareTopBarContainer(isScrolled = isTopBarScrolled) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .softClickable {
                                viewModel.stopListening(resetToIdle = false)
                                onBack()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "听歌识曲",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.ExtraBold,
                                fontSize = 18.sp,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        )
                        Text(
                            text = "微风声纹直连 · 瞬时捕捉周围旋律",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.5.sp
                            )
                        )
                    }
                    Surface(
                        shape = CircleShape,
                        color = conceptFloatingCardColor(),
                        shadowElevation = 0.dp,
                        modifier = Modifier
                            .size(40.dp)
                            .softCardClickable(shape = CircleShape) {
                                viewModel.stopListening(resetToIdle = false)
                                onOpenSearch()
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = "文字搜歌",
                                tint = ConceptPrimary,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }
            }

            if (adaptiveInfo.useTwoPaneDetailLayout) {
                // 平板横屏双栏：左栏声纹主舞台，右栏识别结果与最近识曲
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(0.46f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.Center
                    ) {
                        RecognizePrimaryStageSection(
                            uiState = uiState,
                            elapsedMsFlow = viewModel.elapsedMsFlow,
                            audioLevelProvider = { audioLevelState.value },
                            isLifecycleStarted = isLifecycleStarted,
                            isDark = isDark,
                            onStartOrRestart = requestAndStartRecognition,
                            onFinishEarly = {
                                if (!viewModel.finishEarlyAndMatch()) {
                                    Toast.makeText(context, "请至少聆听 2 秒后再立即识别", Toast.LENGTH_SHORT).show()
                                }
                            },
                            onCancel = { viewModel.stopListening(resetToIdle = true) },
                            onOpenSystemSettings = {
                                AppPermissionManager.openSystemPermissionSetting(
                                    context,
                                    AppPermissionType.MICROPHONE_RECOGNITION
                                )
                            },
                            onReEnableAppSwitch = {
                                AppPermissionManager.setPermissionEnabled(
                                    context,
                                    AppPermissionType.MICROPHONE_RECOGNITION,
                                    true
                                )
                                requestAndStartRecognition()
                            },
                            onOpenSearch = {
                                viewModel.stopListening(resetToIdle = false)
                                onOpenSearch()
                            }
                        )
                    }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(0.54f)
                            .fillMaxHeight(),
                        contentPadding = PaddingValues(top = 8.dp, bottom = 36.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        if (uiState.phase == AudioRecognizePhase.MATCHED && uiState.bestMatch != null) {
                            item(key = "best_match_hero") {
                                BestMatchHeroCard(
                                    best = uiState.bestMatch!!,
                                    allCandidateSongs = uiState.candidates.map { it.song },
                                    serverTimeMs = uiState.serverTimeMs,
                                    onPlay = { song, list -> onSongClick(song, list) },
                                    onPlayNext = onPlayNext,
                                    onMoreClick = onSongMoreClick,
                                    onRecognizeAgain = requestAndStartRecognition
                                )
                            }
                            if (uiState.candidates.size > 1) {
                                val others = uiState.candidates.drop(1)
                                val allSongs = uiState.candidates.map { it.song }
                                item(key = "other_candidates_title") {
                                    SectionHeaderLabel(
                                        title = "更多相似版本 (${others.size})",
                                        trailingText = null,
                                        onTrailingClick = null
                                    )
                                }
                                itemsIndexed(
                                    items = others,
                                    key = { idx, c -> "cand_${c.song.id}_${c.song.hash}_$idx" }
                                ) { idx, cand ->
                                    CandidateSongRow(
                                        candidate = cand,
                                        orderIndex = idx + 2,
                                        currentSong = currentSong,
                                        onClick = { onSongClick(cand.song, allSongs) },
                                        onMoreClick = { onSongMoreClick(cand.song) }
                                    )
                                }
                            }
                        }
                        if (uiState.recentHistory.isNotEmpty()) {
                            item(key = "history_header") {
                                SectionHeaderLabel(
                                    title = "最近识曲",
                                    trailingText = "清空",
                                    onTrailingClick = { viewModel.clearHistory() }
                                )
                            }
                            val histSongs = uiState.recentHistory.map { it.song }
                            itemsIndexed(
                                items = uiState.recentHistory,
                                key = { idx, r -> "rec_hist_${r.song.id}_${r.recognizedAtMs}_$idx" }
                            ) { idx, record ->
                                RecognizedHistoryRow(
                                    record = record,
                                    orderIndex = idx + 1,
                                    currentSong = currentSong,
                                    onClick = { onSongClick(record.song, histSongs) },
                                    onMoreClick = { onSongMoreClick(record.song) },
                                    onRemove = { viewModel.removeHistoryRecord(record) }
                                )
                            }
                        } else if (uiState.phase != AudioRecognizePhase.MATCHED) {
                            item(key = "empty_right_hint") {
                                RecognizeTipsCard(isDark = isDark)
                            }
                        }
                    }
                }
            } else {
                // 手机与平板竖屏单栏布局
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .widthIn(max = 680.dp)
                        .align(Alignment.CenterHorizontally)
                        .fillMaxSize(),
                    contentPadding = PaddingValues(
                        start = 16.dp,
                        end = 16.dp,
                        top = 12.dp,
                        bottom = 40.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(20.dp)
                ) {
                    item(key = "recognize_main_stage") {
                        AnimatedContent(
                            targetState = uiState.phase == AudioRecognizePhase.MATCHED && uiState.bestMatch != null,
                            transitionSpec = {
                                (fadeIn(tween(260, easing = ConceptMotion.EmphasizedDecelerate)) +
                                    scaleIn(initialScale = 0.96f, animationSpec = tween(260))) togetherWith
                                    (fadeOut(tween(180)) + scaleOut(targetScale = 0.96f, animationSpec = tween(180)))
                            },
                            label = "recognizeStageSwitch"
                        ) { isMatched ->
                            if (isMatched && uiState.bestMatch != null) {
                                BestMatchHeroCard(
                                    best = uiState.bestMatch!!,
                                    allCandidateSongs = uiState.candidates.map { it.song },
                                    serverTimeMs = uiState.serverTimeMs,
                                    onPlay = { song, list -> onSongClick(song, list) },
                                    onPlayNext = onPlayNext,
                                    onMoreClick = onSongMoreClick,
                                    onRecognizeAgain = requestAndStartRecognition
                                )
                            } else {
                                RecognizePrimaryStageSection(
                                    uiState = uiState,
                                    elapsedMsFlow = viewModel.elapsedMsFlow,
                                    audioLevelProvider = { audioLevelState.value },
                                    isLifecycleStarted = isLifecycleStarted,
                                    isDark = isDark,
                                    onStartOrRestart = requestAndStartRecognition,
                                    onFinishEarly = {
                                        if (!viewModel.finishEarlyAndMatch()) {
                                            Toast.makeText(context, "请至少聆听 2 秒后再立即识别", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    onCancel = { viewModel.stopListening(resetToIdle = true) },
                                    onOpenSystemSettings = {
                                        AppPermissionManager.openSystemPermissionSetting(
                                            context,
                                            AppPermissionType.MICROPHONE_RECOGNITION
                                        )
                                    },
                                    onReEnableAppSwitch = {
                                        AppPermissionManager.setPermissionEnabled(
                                            context,
                                            AppPermissionType.MICROPHONE_RECOGNITION,
                                            true
                                        )
                                        requestAndStartRecognition()
                                    },
                                    onOpenSearch = {
                                        viewModel.stopListening(resetToIdle = false)
                                        onOpenSearch()
                                    }
                                )
                            }
                        }
                    }

                    if (uiState.phase == AudioRecognizePhase.MATCHED && uiState.candidates.size > 1) {
                        val others = uiState.candidates.drop(1)
                        val allSongs = uiState.candidates.map { it.song }
                        item(key = "other_candidates_header") {
                            SectionHeaderLabel(
                                title = "更多相似版本 (${others.size})",
                                trailingText = null,
                                onTrailingClick = null
                            )
                        }
                        itemsIndexed(
                            items = others,
                            key = { idx, c -> "cand_${c.song.id}_${c.song.hash}_$idx" }
                        ) { idx, cand ->
                            CandidateSongRow(
                                candidate = cand,
                                orderIndex = idx + 2,
                                currentSong = currentSong,
                                onClick = { onSongClick(cand.song, allSongs) },
                                onMoreClick = { onSongMoreClick(cand.song) }
                            )
                        }
                    }

                    if (uiState.recentHistory.isNotEmpty()) {
                        item(key = "recent_history_header") {
                            SectionHeaderLabel(
                                title = "最近识曲",
                                trailingText = "清空",
                                onTrailingClick = { viewModel.clearHistory() }
                            )
                        }
                        val histSongs = uiState.recentHistory.map { it.song }
                        itemsIndexed(
                            items = uiState.recentHistory,
                            key = { idx, r -> "rec_hist_${r.song.id}_${r.recognizedAtMs}_$idx" }
                        ) { idx, record ->
                            RecognizedHistoryRow(
                                record = record,
                                orderIndex = idx + 1,
                                currentSong = currentSong,
                                onClick = { onSongClick(record.song, histSongs) },
                                onMoreClick = { onSongMoreClick(record.song) },
                                onRemove = { viewModel.removeHistoryRecord(record) }
                            )
                        }
                    } else if (uiState.phase == AudioRecognizePhase.LISTENING || uiState.phase == AudioRecognizePhase.IDLE) {
                        item(key = "recognize_tips") {
                            RecognizeTipsCard(isDark = isDark)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecognizePrimaryStageSection(
    uiState: AudioRecognizeUiState,
    elapsedMsFlow: StateFlow<Long>,
    audioLevelProvider: () -> Float,
    isLifecycleStarted: Boolean,
    isDark: Boolean,
    onStartOrRestart: () -> Unit,
    onFinishEarly: () -> Unit,
    onCancel: () -> Unit,
    onOpenSystemSettings: () -> Unit,
    onReEnableAppSwitch: () -> Unit,
    onOpenSearch: () -> Unit
) {
    val reducedMotion = LocalReducedMotionEnabled.current
    val isActive = uiState.isRecognizingActive
    val animateWaves = isActive && isLifecycleStarted && !reducedMotion

    val infiniteTransition = rememberInfiniteTransition(label = "audioRecognizeRipple")
    val wavePhaseState = if (animateWaves) {
        infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2_400, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "wavePhase"
        )
    } else {
        remember { mutableFloatStateOf(0f) }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // 中央声波涟漪 + 进度弧 + 微风声纹音符核心球
        Box(
            modifier = Modifier.size(236.dp),
            contentAlignment = Alignment.Center
        ) {
            RecognizeWaveAndProgressCanvas(
                phase = uiState.phase,
                isActive = isActive,
                isDark = isDark,
                maxDurationMs = uiState.maxDurationMs,
                elapsedMsFlow = elapsedMsFlow,
                wavePhaseProvider = { wavePhaseState.value },
                audioLevelProvider = audioLevelProvider
            )

            // 中央可点核心按钮
            val isPermissionBlocked = uiState.phase == AudioRecognizePhase.PERMISSION_REQUIRED ||
                uiState.phase == AudioRecognizePhase.PERMISSION_DISABLED_IN_APP
            val coreBrush = when {
                isPermissionBlocked -> Brush.linearGradient(
                    listOf(ConceptAmberAccent.copy(alpha = 0.90f), ConceptCoralAccent.copy(alpha = 0.90f))
                )
                uiState.phase == AudioRecognizePhase.ERROR || uiState.phase == AudioRecognizePhase.NO_MATCH -> Brush.linearGradient(
                    listOf(ConceptPrimaryDark, ConceptPrimary)
                )
                else -> Brush.linearGradient(
                    listOf(ConceptPrimary, ConceptCyanAccent)
                )
            }

            Box(
                modifier = Modifier
                    .size(108.dp)
                    .graphicsLayer {
                        val lv = if (uiState.phase == AudioRecognizePhase.LISTENING && !reducedMotion) {
                            audioLevelProvider().coerceIn(0f, 1f)
                        } else 0f
                        val s = 1f + lv * 0.06f
                        scaleX = s
                        scaleY = s
                    }
                    .clip(CircleShape)
                    .background(coreBrush)
                    .softCardClickable(shape = CircleShape) {
                        when (uiState.phase) {
                            AudioRecognizePhase.LISTENING -> onFinishEarly()
                            AudioRecognizePhase.MATCHING -> Unit
                            AudioRecognizePhase.PERMISSION_DISABLED_IN_APP -> onReEnableAppSwitch()
                            else -> onStartOrRestart()
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                when {
                    isPermissionBlocked -> {
                        Icon(
                            imageVector = Icons.Rounded.MicOff,
                            contentDescription = "麦克风未开启",
                            tint = Color.White,
                            modifier = Modifier.size(42.dp)
                        )
                    }
                    uiState.phase == AudioRecognizePhase.MATCHING -> {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 3.2.dp,
                            modifier = Modifier.size(38.dp)
                        )
                    }
                    else -> {
                        BreezeAudioMatchIcon(
                            tint = Color.White,
                            pulseLevelProvider = {
                                if (uiState.phase == AudioRecognizePhase.LISTENING) audioLevelProvider() else 0f
                            },
                            modifier = Modifier.size(52.dp)
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // 主状态文案 + 等宽计时读数
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Text(
                text = uiState.statusHint,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 18.sp,
                    color = MaterialTheme.colorScheme.onSurface
                ),
                textAlign = TextAlign.Center
            )
            if (uiState.phase == AudioRecognizePhase.LISTENING) {
                Spacer(modifier = Modifier.width(8.dp))
                RecognizeElapsedSecondsBadge(
                    elapsedMsFlow = elapsedMsFlow,
                    isDark = isDark
                )
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = uiState.subHint,
            style = MaterialTheme.typography.bodySmall.copy(
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp,
                lineHeight = 19.sp
            ),
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 20.dp)
        )

        Spacer(modifier = Modifier.height(18.dp))

        // 底部状态操作区（零边框胶囊按钮）
        when (uiState.phase) {
            AudioRecognizePhase.LISTENING -> {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    FilledTonalButton(
                        onClick = onCancel,
                        shape = CircleShape,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = conceptFloatingCardColor(),
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        ),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("取消", fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                    }
                    Button(
                        onClick = onFinishEarly,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ConceptPrimary,
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 10.dp)
                    ) {
                        Icon(Icons.Rounded.GraphicEq, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("立即识别", fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                    }
                }
            }
            AudioRecognizePhase.PERMISSION_REQUIRED -> {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = onStartOrRestart,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = ConceptPrimary, contentColor = Color.White),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp)
                    ) {
                        Text("授予麦克风权限", fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                    }
                    FilledTonalButton(
                        onClick = onOpenSystemSettings,
                        shape = CircleShape,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = conceptFloatingCardColor(),
                            contentColor = MaterialTheme.colorScheme.onSurface
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("系统设置", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                    }
                }
            }
            AudioRecognizePhase.PERMISSION_DISABLED_IN_APP -> {
                Button(
                    onClick = onReEnableAppSwitch,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = ConceptPrimary, contentColor = Color.White),
                    contentPadding = PaddingValues(horizontal = 22.dp, vertical = 10.dp)
                ) {
                    Text("开启麦克风权限并开始识曲", fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                }
            }
            AudioRecognizePhase.NO_MATCH,
            AudioRecognizePhase.ERROR -> {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = onStartOrRestart,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = ConceptPrimary, contentColor = Color.White),
                        contentPadding = PaddingValues(horizontal = 22.dp, vertical = 10.dp)
                    ) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("重新识曲", fontWeight = FontWeight.Bold, fontSize = 13.5.sp)
                    }
                    FilledTonalButton(
                        onClick = onOpenSearch,
                        shape = CircleShape,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = conceptFloatingCardColor(),
                            contentColor = MaterialTheme.colorScheme.onSurface
                        ),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp)
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(5.dp))
                        Text("改用搜索", fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                    }
                }
            }
            AudioRecognizePhase.IDLE -> {
                Button(
                    onClick = onStartOrRestart,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = ConceptPrimary, contentColor = Color.White),
                    contentPadding = PaddingValues(horizontal = 26.dp, vertical = 11.dp)
                ) {
                    Icon(Icons.Rounded.GraphicEq, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("开始听歌识曲", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
            }
            else -> Unit
        }
    }
}

@Composable
private fun BestMatchHeroCard(
    best: AudioMatchCandidate,
    allCandidateSongs: List<Song>,
    serverTimeMs: Int,
    onPlay: (Song, List<Song>) -> Unit,
    onPlayNext: (Song) -> Unit,
    onMoreClick: (Song) -> Unit,
    onRecognizeAgain: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val song = best.song
    val coverModel = rememberOptimizedAsyncImageModel(song.coverUrl, sizePx = 256)
    val heroBgBrush = Brush.linearGradient(
        colors = if (isDark) {
            listOf(Color(0xFF162742), Color(0xFF121C2E))
        } else {
            listOf(Color(0xFFEAF4FF), Color(0xFFFFFFFF))
        }
    )

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = conceptFloatingCardColor(),
        shadowElevation = 0.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(heroBgBrush)
                .padding(18.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = ConceptMintAccent.copy(alpha = if (isDark) 0.20f else 0.14f),
                        shadowElevation = 0.dp
                    ) {
                        Text(
                            text = if (best.confidencePercent > 0) "匹配度 ${best.confidencePercent}%" else "最佳匹配",
                            color = if (isDark) Color(0xFF3BE8C8) else Color(0xFF008B6E),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                        )
                    }
                    if (serverTimeMs > 0) {
                        Text(
                            text = "${serverTimeMs}ms",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                fontSize = 11.sp
                            )
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(CircleShape)
                        .softClickable(onClick = onRecognizeAgain)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "继续识曲",
                        tint = ConceptPrimary,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "继续识曲",
                        color = ConceptPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(84.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Brush.linearGradient(listOf(ConceptPrimaryDark, Color(0xFF152847)))),
                    contentAlignment = Alignment.Center
                ) {
                    if (song.coverUrl.isNotBlank()) {
                        AsyncImage(
                            model = coverModel,
                            contentDescription = song.title,
                            contentScale = ContentScale.Crop,
                            filterQuality = FilterQuality.Low,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        BreezeAudioMatchIcon(tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(38.dp))
                    }
                }

                Spacer(modifier = Modifier.width(14.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = song.title,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 17.5.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = buildString {
                            append(song.artist)
                            if (song.album.isNotBlank()) {
                                append(" · ")
                                append(song.album)
                            }
                        },
                        style = MaterialTheme.typography.bodySmall.copy(
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 13.sp
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (song.isHiRes) {
                            BadgeTag(text = "Hi-Res", color = VipGold)
                        } else if (song.isLossless) {
                            BadgeTag(text = "SQ", color = ConceptCyanAccent)
                        }
                        if (song.isVip) {
                            BadgeTag(text = "VIP", color = VipGold)
                        }
                        if (song.durationMs > 0L) {
                            val totalSec = song.durationMs / 1000L
                            Text(
                                text = String.format(Locale.US, "%d:%02d", totalSec / 60L, totalSec % 60L),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 11.5.sp
                                )
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = { onPlay(song, allCandidateSongs) },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ConceptPrimary,
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(vertical = 11.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(5.dp))
                    Text("立即播放", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }

                FilledTonalIconButton(
                    onClick = { onPlayNext(song) },
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = conceptElevatedSurfaceColor(),
                        contentColor = MaterialTheme.colorScheme.onSurface
                    ),
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.PlaylistPlay,
                        contentDescription = "下一首播放",
                        modifier = Modifier.size(21.dp)
                    )
                }

                FilledTonalIconButton(
                    onClick = { onMoreClick(song) },
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = conceptElevatedSurfaceColor(),
                        contentColor = MaterialTheme.colorScheme.onSurface
                    ),
                    modifier = Modifier.size(44.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "更多操作",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun CandidateSongRow(
    candidate: AudioMatchCandidate,
    orderIndex: Int,
    currentSong: Song?,
    onClick: () -> Unit,
    onMoreClick: () -> Unit
) {
    val song = candidate.song
    val isPlayingThis = currentSong != null && (
        (currentSong.id.isNotBlank() && currentSong.id == song.id) ||
            (currentSong.hash.isNotBlank() && currentSong.hash.equals(song.hash, ignoreCase = true))
        )
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.weight(1f)) {
            SongItemRow(
                song = song,
                orderIndex = orderIndex,
                isPlaying = isPlayingThis,
                onClick = onClick,
                onMoreClick = onMoreClick
            )
        }
        if (candidate.confidencePercent > 0) {
            Text(
                text = "${candidate.confidencePercent}%",
                style = MaterialTheme.typography.labelSmall.copy(
                    color = ConceptPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.5.sp
                ),
                modifier = Modifier.padding(end = 6.dp)
            )
        }
    }
}

@Composable
private fun RecognizedHistoryRow(
    record: RecognizedSongRecord,
    orderIndex: Int,
    currentSong: Song?,
    onClick: () -> Unit,
    onMoreClick: () -> Unit,
    onRemove: () -> Unit
) {
    val song = record.song
    val isPlayingThis = currentSong != null && (
        (currentSong.id.isNotBlank() && currentSong.id == song.id) ||
            (currentSong.hash.isNotBlank() && currentSong.hash.equals(song.hash, ignoreCase = true))
        )
    val timeLabel = remember(record.recognizedAtMs) {
        formatRecognizedTimeLabel(record.recognizedAtMs)
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.weight(1f)) {
                SongItemRow(
                    song = song,
                    orderIndex = orderIndex,
                    isPlaying = isPlayingThis,
                    onClick = onClick,
                    onMoreClick = onMoreClick
                )
            }
            Column(
                horizontalAlignment = Alignment.End,
                modifier = Modifier.padding(end = 4.dp)
            ) {
                Text(
                    text = timeLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                        fontSize = 10.5.sp
                    )
                )
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .softClickable(onClick = onRemove),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "移除记录",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionHeaderLabel(
    title: String,
    trailingText: String?,
    onTrailingClick: (() -> Unit)?
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall.copy(
                fontWeight = FontWeight.ExtraBold,
                fontSize = 15.sp,
                color = MaterialTheme.colorScheme.onSurface
            )
        )
        if (!trailingText.isNullOrBlank() && onTrailingClick != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(CircleShape)
                    .softClickable(onClick = onTrailingClick)
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = trailingText,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(3.dp))
                Text(
                    text = trailingText,
                    style = MaterialTheme.typography.labelMedium.copy(
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp
                    )
                )
            }
        }
    }
}

@Composable
private fun RecognizeTipsCard(isDark: Boolean) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = conceptFloatingCardColor(),
        shadowElevation = 0.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = "识曲小贴士",
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = FontWeight.Bold,
                    color = if (isDark) Color(0xFF7BB8FF) else ConceptPrimary
                )
            )
            Text(
                text = "• 支持外放原声快速匹配，通常 3.5–7 秒即可自动命中结果\n• 拾音期间已自动暂停本机当前播放，离页或切后台立即释放麦克风\n• 录音片段仅在内存中用于当次匹配，绝不在本地留存音频文件",
                style = MaterialTheme.typography.bodySmall.copy(
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    lineHeight = 19.sp
                )
            )
        }
    }
}

private val RECOGNIZE_TIME_HHMM_TL: java.lang.ThreadLocal<SimpleDateFormat> =
    java.lang.ThreadLocal.withInitial { SimpleDateFormat("HH:mm", Locale.getDefault()) }
private val RECOGNIZE_TIME_MMDD_TL: java.lang.ThreadLocal<SimpleDateFormat> =
    java.lang.ThreadLocal.withInitial { SimpleDateFormat("MM-dd", Locale.getDefault()) }

private fun formatRecognizedTimeLabel(timestampMs: Long): String {
    val diffMs = (System.currentTimeMillis() - timestampMs).coerceAtLeast(0L)
    return when {
        diffMs < 60_000L -> "刚刚"
        diffMs < 3_600_000L -> "${diffMs / 60_000L}分钟前"
        diffMs < 86_400_000L -> RECOGNIZE_TIME_HHMM_TL.get()?.format(Date(timestampMs)) ?: ""
        else -> RECOGNIZE_TIME_MMDD_TL.get()?.format(Date(timestampMs)) ?: ""
    }
}

@Composable
private fun RecognizeWaveAndProgressCanvas(
    phase: AudioRecognizePhase,
    isActive: Boolean,
    isDark: Boolean,
    maxDurationMs: Long,
    elapsedMsFlow: StateFlow<Long>,
    wavePhaseProvider: () -> Float,
    audioLevelProvider: () -> Float
) {
    val elapsedMs by elapsedMsFlow.collectAsStateWithLifecycle()
    val targetProgress = if (maxDurationMs > 0L) {
        (elapsedMs.toFloat() / maxDurationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f
    val smoothProgressState = animateFloatAsState(
        targetValue = if (phase == AudioRecognizePhase.MATCHING) 1f else targetProgress,
        animationSpec = tween(durationMillis = 120, easing = LinearEasing),
        visibilityThreshold = ConceptMotion.NORMALIZED_VISIBILITY_THRESHOLD,
        label = "recognizeProgress"
    )
    Box(
        modifier = Modifier
            .fillMaxSize()
            .drawWithCache {
                val center = Offset(size.width * 0.5f, size.height * 0.5f)
                val maxR = size.minDimension * 0.48f
                val coreR = 54.dp.toPx()
                val progressR = coreR + 8.dp.toPx()
                val progressTopLeft = Offset(center.x - progressR, center.y - progressR)
                val progressArcSize = Size(progressR * 2f, progressR * 2f)
                val trackColor = if (isDark) Color.White.copy(alpha = 0.09f) else Color.Black.copy(alpha = 0.06f)
                val trackStroke = Stroke(width = 3.dp.toPx())
                val arcStroke = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round)
                val arcBrush = Brush.sweepGradient(
                    colors = listOf(ConceptPrimary, ConceptCyanAccent, ConceptMintAccent, ConceptPrimary),
                    center = center
                )
                val idleGlowBrush = Brush.radialGradient(
                    colors = listOf(
                        ConceptPrimary.copy(alpha = 0.08f),
                        ConceptCyanAccent.copy(alpha = 0.02f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = maxR
                )
                val activeBaseGlowBrush = Brush.radialGradient(
                    colors = listOf(
                        ConceptPrimary.copy(alpha = 0.24f),
                        ConceptCyanAccent.copy(alpha = 0.06f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = maxR
                )
                val rippleAmpPx = 12.dp.toPx()
                val baseRippleWidthPx = 2.2.dp.toPx()

                onDrawBehind {
                    val level = if (phase == AudioRecognizePhase.LISTENING) audioLevelProvider().coerceIn(0f, 1f) else 0f
                    val wavePhase = wavePhaseProvider()

                    drawCircle(
                        brush = if (isActive) activeBaseGlowBrush else idleGlowBrush,
                        radius = maxR,
                        center = center,
                        alpha = if (isActive) (0.75f + level * 0.25f).coerceIn(0f, 1f) else 1f
                    )

                    if (isActive) {
                        val ringCount = 3
                        for (i in 0 until ringCount) {
                            val t = (wavePhase + i.toFloat() / ringCount) % 1f
                            val r = coreR + (maxR - coreR) * t + level * rippleAmpPx * (1f - t * 0.5f)
                            val alpha = ((1f - t) * (1f - t) * (0.42f + level * 0.35f)).coerceIn(0f, 0.75f)
                            drawCircle(
                                color = if (i % 2 == 0) ConceptPrimary.copy(alpha = alpha) else ConceptCyanAccent.copy(alpha = alpha),
                                radius = r,
                                center = center,
                                style = Stroke(width = (baseRippleWidthPx * (1f - t * 0.45f)).coerceAtLeast(1f))
                            )
                        }

                        drawCircle(
                            color = trackColor,
                            radius = progressR,
                            center = center,
                            style = trackStroke
                        )
                        val sweep = (smoothProgressState.value * 360f).coerceIn(4f, 360f)
                        drawArc(
                            brush = arcBrush,
                            startAngle = -90f,
                            sweepAngle = sweep,
                            useCenter = false,
                            topLeft = progressTopLeft,
                            size = progressArcSize,
                            style = arcStroke
                        )
                    }
                }
            }
    )
}

@Composable
private fun RecognizeElapsedSecondsBadge(
    elapsedMsFlow: StateFlow<Long>,
    isDark: Boolean
) {
    val elapsedMsState = elapsedMsFlow.collectAsStateWithLifecycle()
    val sec by remember {
        derivedStateOf { ((elapsedMsState.value + 500L) / 1_000L).coerceIn(0L, 12L) }
    }
    Surface(
        shape = CircleShape,
        color = ConceptPrimary.copy(alpha = if (isDark) 0.18f else 0.12f),
        shadowElevation = 0.dp
    ) {
        Text(
            text = "${sec}s / 12s",
            style = MaterialTheme.typography.labelMedium.copy(
                color = ConceptPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 12.sp
            ),
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
        )
    }
}

private fun Context.isChangingConfigurationsHost(): Boolean {
    var cur: Context? = this
    while (cur is ContextWrapper) {
        if (cur is Activity) return cur.isChangingConfigurations
        cur = cur.baseContext
    }
    return false
}
