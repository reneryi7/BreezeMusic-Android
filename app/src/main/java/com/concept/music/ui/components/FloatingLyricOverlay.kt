package com.concept.music.ui.components

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.Song
import com.concept.music.service.DesktopLyricRenderRow
import com.concept.music.service.SystemLyricBridge
import com.concept.music.service.resolveDesktopLyricLayoutPlan
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.rememberIsLifecycleStarted
import com.concept.music.ui.theme.rememberIsScreenActiveAndVisible
import com.concept.music.ui.viewmodel.PlayMode
import kotlinx.coroutines.isActive
import kotlin.math.PI
import kotlin.math.sin

/**
 * 推翻重构后的桌面悬浮歌词组件 (`FloatingLyricOverlay`)：
 * 1. 启动后常驻态仅显示纯净歌词（带立体柔光暗影），彻底移除不透明胶囊背景框；
 * 2. 横向自适应铺满屏幕宽度，禁止左右拖动，仅支持垂直方向上下拖动定位；
 * 3. 歌词显示区域保持恒定三行高度空间：短歌词（两行）采用「插空垂直居中」（0.28 / 0.72 黄金分布），遇到长歌词自动折为三行（0.18 / 0.50 / 0.82）；
 * 4. 顶部恒定预留 46.dp 控制栏槽位：点击歌词呼出毛玻璃背景框与上方 7 个圆润无框按钮时，歌词垂直位置纹丝不动（绝不下移）；
 * 5. 顶栏从左到右依次为：锁定、播放顺序（左上角），上一首、暂停/播放、下一首（正中），设置、X（右上角），全部采用圆润饱满无边框矢量图标；
 * 6. 点击设置按钮后，毛玻璃框底部平滑向下延展，仅提供「歌词颜色」与「歌词字号」两项设置，且与 App 内歌词动效及设置双向实时同步。
 */
@Composable
fun FloatingLyricOverlay(
    song: Song?,
    lyricData: LyricData,
    currentLyricIndex: Int,
    currentPositionMs: Long,
    positionProvider: () -> Long = { currentPositionMs },
    isPlaying: Boolean = true,
    playMode: PlayMode = PlayMode.REPEAT_ALL,
    onTogglePlay: () -> Unit = {},
    onPrevious: () -> Unit = {},
    onNext: () -> Unit = {},
    onCyclePlayMode: () -> Unit = {},
    onClickCapsule: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val state by SystemLyricBridge.state.collectAsState()

    // 实时同步至系统级悬浮窗桥接器
    SideEffect {
        SystemLyricBridge.updatePlaybackSnapshot(
            song = song,
            lyricData = lyricData,
            currentLyricIndex = currentLyricIndex,
            currentPositionMs = positionProvider(),
            isPlaying = isPlaying,
            playMode = playMode,
            onTogglePlay = onTogglePlay,
            onPrevious = onPrevious,
            onNext = onNext,
            onCyclePlayMode = onCyclePlayMode
        )
    }

    // 若系统级跨应用全局悬浮窗已激活，则由系统窗口接管渲染，避免双层重叠
    if (state.systemOverlayActive) {
        return
    }

    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val screenHeightPx = remember(configuration.screenHeightDp, density) {
        with(density) { configuration.screenHeightDp.dp.toPx() }.coerceAtLeast(1f)
    }
    val minVerticalOffsetPx = remember(density) { with(density) { 36.dp.toPx() } }
    val maxVerticalOffsetPx = remember(screenHeightPx, density, minVerticalOffsetPx) {
        (screenHeightPx - with(density) { 220.dp.toPx() }).coerceAtLeast(minVerticalOffsetPx)
    }

    var dragY by remember {
        mutableFloatStateOf(state.savedOffsetY.coerceIn(minVerticalOffsetPx, maxVerticalOffsetPx))
    }
    LaunchedEffect(minVerticalOffsetPx, maxVerticalOffsetPx) {
        val clamped = dragY.coerceIn(minVerticalOffsetPx, maxVerticalOffsetPx)
        if (clamped != dragY) {
            dragY = clamped
        }
    }
    var showHudControls by remember { mutableStateOf(false) }
    var showSettingsPanel by remember { mutableStateOf(false) }

    LaunchedEffect(state.floatingCapsuleLocked) {
        if (state.floatingCapsuleLocked) {
            showHudControls = false
            showSettingsPanel = false
        }
    }

    val hudAlpha by animateFloatAsState(
        targetValue = if (showHudControls && !state.floatingCapsuleLocked) 1f else 0f,
        animationSpec = tween(durationMillis = 160, easing = ConceptMotion.EmphasizedDecelerate),
        label = "desktopHudAlpha"
    )

    val settingsHeightDp by animateDpAsState(
        targetValue = if (showHudControls && showSettingsPanel && !state.floatingCapsuleLocked) 86.dp else 0.dp,
        animationSpec = ConceptMotion.spatialSheetSpring(),
        label = "desktopSettingsExpandHeight"
    )

    val settingsAlpha by animateFloatAsState(
        targetValue = if (showHudControls && showSettingsPanel && !state.floatingCapsuleLocked) 1f else 0f,
        animationSpec = tween(durationMillis = 160, easing = ConceptMotion.EmphasizedDecelerate),
        label = "desktopSettingsAlpha"
    )

    val scheme = state.desktopColorScheme
    val playedStartColor by animateColorAsState(
        targetValue = Color(state.effectivePlayedStartHex),
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "desktopPlayedStartColor"
    )
    val playedEndColor by animateColorAsState(
        targetValue = Color(state.effectivePlayedEndHex),
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "desktopPlayedEndColor"
    )
    val unplayedColor = Color(scheme.unplayedHex).copy(
        alpha = com.concept.music.ui.lyric.LyricMotionEngine.DESKTOP_UNPLAYED_ALPHA
    )
    val textShadow = remember(scheme) {
        Shadow(
            color = Color(scheme.strokeHex).copy(alpha = 0.92f),
            offset = Offset(0f, 3f),
            blurRadius = 8f
        )
    }

    val topHudReserveDp = 46.dp
    val singleRowSlotDp = remember(state.desktopFontSize) {
        (state.desktopFontSize * 1.44f).coerceAtLeast(24f).dp
    }
    val fixedThreeLineZoneDp = remember(singleRowSlotDp) {
        singleRowSlotDp * 3 + 8.dp
    }

    // 当系统级悬浮窗 (`systemOverlayActive`) 已挂载时，不再在 Activity 内重复叠加渲染，彻底消除双层重影
    AnimatedVisibility(
        visible = state.floatingCapsuleEnabled && !state.systemOverlayActive && song != null,
        enter = scaleIn(
            initialScale = 0.94f,
            animationSpec = ConceptMotion.floatingPopupSpring()
        ) + fadeIn(tween(180, easing = ConceptMotion.EmphasizedDecelerate)),
        exit = scaleOut(
            targetScale = 0.95f,
            animationSpec = tween(160, easing = ConceptMotion.GentleSpatialExitEasing)
        ) + fadeOut(tween(140, easing = ConceptMotion.EmphasizedAccelerate)),
        modifier = modifier
    ) {
        val lines = lyricData.lines
        val safeIdx = currentLyricIndex.coerceIn(0, (lines.size - 1).coerceAtLeast(0))
        val currentLine = lines.getOrNull(safeIdx)
        val nextLine = lines.getOrNull(safeIdx + 1)
        val fallbackTitle = "${song?.title.orEmpty()} - ${song?.artist.orEmpty()}".trim(' ', '-')
            .ifBlank { "微风音乐 · 酷狗概念版" }

        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
            // 手机版横向占满屏幕宽度，平板版缩短为屏幕一半长度 (50%) 并水平居中
            Box(
                modifier = Modifier
                    .fillMaxWidth(if (com.concept.music.BuildConfig.IS_TABLET_FLAVOR) 0.5f else 1f)
                    .padding(horizontal = 10.dp)
                    .graphicsLayer {
                        translationY = dragY
                    }
                    .then(
                        if (!state.floatingCapsuleLocked) {
                            Modifier.pointerInput(minVerticalOffsetPx, maxVerticalOffsetPx) {
                                detectVerticalDragGestures(
                                    onDragEnd = {
                                        SystemLyricBridge.saveDesktopPosition(0f, dragY)
                                    },
                                    onDragCancel = {
                                        SystemLyricBridge.saveDesktopPosition(0f, dragY)
                                    }
                                ) { change, dragAmount ->
                                    change.consume()
                                    dragY = (dragY + dragAmount).coerceIn(minVerticalOffsetPx, maxVerticalOffsetPx)
                                }
                            }
                        } else {
                            Modifier
                        }
                    )
            ) {
                val panelShape = RoundedCornerShape(24.dp)

                // 主容器：顶部 46.dp 控制槽位 + 中间三行恒定高度歌词区 + 底部平滑延伸设置区
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(panelShape)
                        .then(
                            if (hudAlpha > 0.01f) {
                                Modifier
                                    .background(
                                        brush = Brush.verticalGradient(
                                            colors = listOf(
                                                Color(0xFF131D31).copy(alpha = 0.85f * hudAlpha),
                                                Color(0xFF0A101D).copy(alpha = 0.90f * hudAlpha)
                                            )
                                        ),
                                        shape = panelShape
                                    )
                                    .background(
                                        brush = Brush.horizontalGradient(
                                            colors = listOf(
                                                playedStartColor.copy(alpha = 0.16f * hudAlpha),
                                                playedEndColor.copy(alpha = 0.08f * hudAlpha),
                                                Color.Transparent
                                            )
                                        ),
                                        shape = panelShape
                                    )
                                    .border(
                                        width = 1.dp,
                                        brush = Brush.linearGradient(
                                            colors = listOf(
                                                Color.White.copy(alpha = 0.24f * hudAlpha),
                                                playedStartColor.copy(alpha = 0.28f * hudAlpha)
                                            )
                                        ),
                                        shape = panelShape
                                    )
                            } else {
                                Modifier
                            }
                        )
                ) {
                    // 1. 顶部固定 46.dp 控制栏槽位（始终占据固定高度，保证点击唤醒时下方歌词位置 0px 偏移！）
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(topHudReserveDp)
                            .graphicsLayer { alpha = hudAlpha }
                    ) {
                        if (hudAlpha > 0.05f && !state.floatingCapsuleLocked) {
                            DesktopPlumpTopControlBar(
                                isPlaying = isPlaying,
                                playMode = playMode,
                                isSettingsOpen = showSettingsPanel,
                                accentColor = playedStartColor,
                                onLockClick = {
                                    showSettingsPanel = false
                                    showHudControls = false
                                    SystemLyricBridge.setFloatingCapsuleLocked(true)
                                    Toast.makeText(context, "桌面歌词已锁定，可在通知栏或流体云中解锁", Toast.LENGTH_SHORT).show()
                                },
                                onCyclePlayModeClick = {
                                    onCyclePlayMode()
                                },
                                onPreviousClick = onPrevious,
                                onTogglePlayClick = onTogglePlay,
                                onNextClick = onNext,
                                onToggleSettingsClick = {
                                    showSettingsPanel = !showSettingsPanel
                                },
                                onCloseClick = {
                                    showSettingsPanel = false
                                    showHudControls = false
                                    SystemLyricBridge.setFloatingCapsuleEnabled(false)
                                }
                            )

                            // 顶栏底部极细柔光分割线
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .padding(horizontal = 18.dp)
                                    .height(0.6.dp)
                                    .background(Color.White.copy(alpha = 0.12f * hudAlpha))
                            )
                        }
                    }

                    // 2. 恒定三行高度歌词主显示区（短歌词两行插空居中 0.28/0.72，长歌词自然三行 0.18/0.50/0.82）
                    // 单击切换毛玻璃顶栏，双击直达播放器
                    val latestOnClickCapsule by rememberUpdatedState(onClickCapsule)
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(fixedThreeLineZoneDp)
                            .then(
                                if (!state.floatingCapsuleLocked) {
                                    Modifier.pointerInput(Unit) {
                                        detectTapGestures(
                                            onTap = {
                                                val nextHud = !showHudControls
                                                showHudControls = nextHud
                                                if (!nextHud) {
                                                    showSettingsPanel = false
                                                }
                                            },
                                            onDoubleTap = {
                                                showHudControls = false
                                                showSettingsPanel = false
                                                latestOnClickCapsule()
                                            }
                                        )
                                    }
                                } else {
                                    Modifier
                                }
                            )
                            .padding(horizontal = 14.dp)
                    ) {
                        val availWidthPx = with(density) { maxWidth.toPx().coerceAtLeast(200f) }
                        val mainFontPx = with(density) { state.desktopFontSize.sp.toPx().coerceAtLeast(15f) }
                        val slotHeightPx = with(density) { singleRowSlotDp.toPx() }
                        val maxVisualUnits = (availWidthPx / mainFontPx).coerceAtLeast(10f)

                        val layoutPlan = remember(
                            currentLine,
                            nextLine,
                            fallbackTitle,
                            state.desktopShowTranslation,
                            maxVisualUnits,
                            slotHeightPx
                        ) {
                            resolveDesktopLyricLayoutPlan(
                                currentLine = currentLine,
                                nextLine = nextLine,
                                fallbackTitle = fallbackTitle,
                                showTranslation = state.desktopShowTranslation,
                                maxVisualUnitsPerLine = maxVisualUnits,
                                singleRowSlotHeightPx = slotHeightPx
                            )
                        }

                        val containerHeightDp = maxHeight
                        val reducedMotion = com.concept.music.ui.theme.LocalReducedMotionEnabled.current
                        val lineGroupKey = "${song?.id.orEmpty()}|$safeIdx|${currentLine?.text ?: fallbackTitle}|${state.desktopShowTranslation}"
                        androidx.compose.animation.AnimatedContent(
                            targetState = lineGroupKey to layoutPlan,
                            contentKey = { it.first },
                            transitionSpec = {
                                if (reducedMotion) {
                                    fadeIn(tween(80)) togetherWith fadeOut(tween(80))
                                } else {
                                    val easing = ConceptMotion.LyricSmoothScrollEasing
                                    (fadeIn(tween(420, easing = easing)) +
                                        androidx.compose.animation.slideInVertically(tween(420, easing = easing)) { (it * 0.16f).toInt() } +
                                        scaleIn(initialScale = 0.95f, animationSpec = tween(420, easing = easing)))
                                        .togetherWith(
                                            fadeOut(tween(340, easing = easing)) +
                                                androidx.compose.animation.slideOutVertically(tween(360, easing = easing)) { -(it * 0.16f).toInt() } +
                                                scaleOut(targetScale = 0.95f, animationSpec = tween(360, easing = easing))
                                        )
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                            label = "desktopLyricLineTransition"
                        ) { (_, plan) ->
                            Box(modifier = Modifier.fillMaxSize()) {
                                plan.rows.forEach { row ->
                                    val rowFontSizeSp = if (row.isSecondaryRow) {
                                        (state.desktopFontSize * 0.82f).coerceAtLeast(13f)
                                    } else {
                                        state.desktopFontSize
                                    }
                                    val rowHalfHeightDp = (rowFontSizeSp * 0.68f).dp
                                    val targetTopOffsetDp = (containerHeightDp * row.verticalCenterFraction - rowHalfHeightDp)
                                        .coerceAtLeast(0.dp)
                                    val rowScale = when {
                                        reducedMotion -> 1f
                                        !row.isSecondaryRow -> com.concept.music.ui.lyric.LyricMotionEngine.ACTIVE_LINE_SCALE
                                        row.isTranslation -> 1.0f
                                        else -> com.concept.music.ui.lyric.LyricMotionEngine.SECONDARY_LINE_SCALE
                                    }
                                    val rowAlpha = if (row.isSecondaryRow && !row.isTranslation) {
                                        com.concept.music.ui.lyric.LyricMotionEngine.SECONDARY_LINE_ALPHA
                                    } else 1f

                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .offset(y = targetTopOffsetDp)
                                            .graphicsLayer {
                                                scaleX = rowScale
                                                scaleY = rowScale
                                                alpha = rowAlpha
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        DesktopUnifiedAnimatedLyricRow(
                                            row = row,
                                            isPlaying = isPlaying,
                                            positionProvider = positionProvider,
                                            fontSizeSp = rowFontSizeSp,
                                            playedStartColor = playedStartColor,
                                            playedEndColor = playedEndColor,
                                            unplayedColor = unplayedColor,
                                            textShadow = textShadow
                                        )
                                    }
                                }
                            }
                        }

                        // 前奏 / 间奏三点呼吸波点（直接复用播放页同款 SeamlessInterludeDots）
                        DesktopInterludeBreathingIndicator(
                            lyricData = lyricData,
                            currentLyricIndex = safeIdx,
                            isPlaying = isPlaying,
                            positionProvider = positionProvider,
                            accentColor = playedStartColor,
                            secondaryAccentColor = playedEndColor,
                            inactiveColor = Color(scheme.unplayedHex).copy(alpha = 0.42f),
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 1.dp)
                        )
                    }

                    // 3. 底部平滑向下延伸的设置面板（仅含「歌词颜色」与「歌词字号」两项）
                    if (settingsHeightDp > 0.5.dp && !state.floatingCapsuleLocked) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(settingsHeightDp)
                                .graphicsLayer { alpha = settingsAlpha }
                        ) {
                            DesktopExpandableSettingsSection(
                                selectedScheme = state.desktopColorScheme,
                                dynamicCoverPrimaryHex = state.dynamicCoverPrimaryHex,
                                dynamicCoverSecondaryHex = state.dynamicCoverSecondaryHex,
                                fontSizeSp = state.desktopFontSize,
                                accentColor = playedStartColor,
                                onSelectScheme = { SystemLyricBridge.setDesktopColorScheme(it) },
                                onChangeFontSize = { SystemLyricBridge.setDesktopFontSize(it) }
                            )
                        }
                    }
                }

                // 锁定状态下屏幕上不再保留任何悬浮小锁图标，统一通过系统通知栏 / OPPO 流体云或 App 内按钮解锁
            }
        }
    }
}

/**
 * 与 App 内歌词动效完全统一的桌面歌词单行渲染器（零重组 Draw-Phase KRC 逐字流光 + 唱诵单字弹性上浮 + 超长句自适应横向跟随防截断）
 */
@Composable
private fun DesktopUnifiedAnimatedLyricRow(
    row: DesktopLyricRenderRow,
    isPlaying: Boolean,
    positionProvider: () -> Long,
    fontSizeSp: Float,
    playedStartColor: Color,
    playedEndColor: Color,
    unplayedColor: Color,
    textShadow: Shadow
) {
    val isScreenVisible = rememberIsScreenActiveAndVisible()
    val reducedMotion = com.concept.music.ui.theme.LocalReducedMotionEnabled.current
    val latestPositionProvider by rememberUpdatedState(positionProvider)
    val sampledPosMsState = remember(row, isPlaying) {
        mutableLongStateOf(if (row.isActiveKaraoke) latestPositionProvider() else -1L)
    }
    LaunchedEffect(row, isPlaying, isScreenVisible) {
        if (row.isActiveKaraoke) {
            val initPos = latestPositionProvider()
            sampledPosMsState.longValue = initPos
            if (isPlaying && isScreenVisible && row.words.isNotEmpty()) {
                val spec = com.concept.music.ui.lyric.LyricMotionSpec.DESKTOP_OVERLAY
                val firstStartMs = row.words.first().startTimeMs
                val lastWord = row.words.last()
                val lastEndMs = lastWord.startTimeMs + lastWord.durationMs.coerceAtLeast(1L)
                val tailWindowMs = spec.activeTailWindowMs
                while (isActive) {
                    val curPos = latestPositionProvider()
                    sampledPosMsState.longValue = curPos
                    val speed = com.concept.music.service.SystemLyricBridge.playbackSpeedSnapshot.coerceIn(0.5f, 2.0f)
                    when {
                        // 长句折 3 行的后半子行或首字未开唱前：按精确边界休眠，避免双路 120Hz 空转
                        curPos < firstStartMs - 24L -> {
                            val sleepMs = (((firstStartMs - curPos - 16L) / speed).toLong()).coerceIn(16L, 2_000L)
                            kotlinx.coroutines.delay(sleepMs)
                        }
                        // 当前子行已唱完且尾翼流光与上抬缓落均已结束：低频校验防回拖，零 120Hz 空转
                        curPos > lastEndMs + tailWindowMs -> {
                            kotlinx.coroutines.delay(250L)
                        }
                        else -> {
                            withFrameMillis {
                                sampledPosMsState.longValue = latestPositionProvider()
                            }
                        }
                    }
                }
            }
        } else {
            sampledPosMsState.longValue = -1L
        }
    }

    if (row.isActiveKaraoke && row.words.isNotEmpty()) {
        val density = LocalDensity.current
        val spec = com.concept.music.ui.lyric.LyricMotionSpec.DESKTOP_OVERLAY
        val gradientPool = remember { com.concept.music.ui.lyric.KaraokeGradientPool() }
        val textPaint = remember {
            android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.SUBPIXEL_TEXT_FLAG).apply {
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                isFakeBoldText = true
                textAlign = android.graphics.Paint.Align.LEFT
            }
        }
        val glowPaint = remember {
            android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.SUBPIXEL_TEXT_FLAG).apply {
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                isFakeBoldText = true
                textAlign = android.graphics.Paint.Align.LEFT
            }
        }
        val fontSizePx = with(density) { fontSizeSp * fontScale * density.density }
        val densityVal = density.density
        val measuredRow = remember(row.words, fontSizePx) {
            textPaint.textSize = fontSizePx
            val fm = textPaint.fontMetrics
            val textH = (fm.descent - fm.ascent).coerceAtLeast(fontSizePx)
            val widths = FloatArray(row.words.size)
            val glyphWidths = FloatArray(row.words.size)
            val offsets = FloatArray(row.words.size)
            var cx = 0f
            for (i in row.words.indices) {
                offsets[i] = cx
                val t = row.words[i].text
                val fw = textPaint.measureText(t)
                widths[i] = fw
                val trimmed = t.trimEnd()
                glyphWidths[i] = when {
                    trimmed.length == t.length -> fw
                    trimmed.isEmpty() -> 0f
                    else -> textPaint.measureText(trimmed)
                }
                cx += fw
            }
            val runs = com.concept.music.ui.lyric.LyricMotionEngine.computePhraseRuns(
                words = row.words,
                wordLeftsPx = offsets,
                wordWidthsPx = widths,
                wordGlyphWidthsPx = glyphWidths,
                spec = spec
            )
            arrayOf(widths, glyphWidths, offsets, cx, textH, fm.ascent, runs)
        }
        @Suppress("UNCHECKED_CAST")
        val wordWidths = measuredRow[0] as FloatArray
        @Suppress("UNCHECKED_CAST")
        val glyphWidths = measuredRow[1] as FloatArray
        @Suppress("UNCHECKED_CAST")
        val wordOffsets = measuredRow[2] as FloatArray
        val totalWidthPx = measuredRow[3] as Float
        val textHeightPx = measuredRow[4] as Float
        val fontAscent = measuredRow[5] as Float
        @Suppress("UNCHECKED_CAST")
        val phraseRuns = measuredRow[6] as List<com.concept.music.ui.lyric.LyricPhraseRun>

        // 上下预留 >= 28dp 发光与弹性上抬安全边距（与 11dp 长音辉光严格匹配，绝不裁切）
        val canvasHeightDp = remember(textHeightPx, fontSizeSp, density) {
            with(density) { (textHeightPx + 28.dp.toPx()).toDp().coerceAtLeast((fontSizeSp * 1.68f).dp) }
        }
        val startColorInt = playedStartColor.toArgb()
        val endColorInt = playedEndColor.toArgb()
        val unplayedColorInt = unplayedColor.toArgb()
        // 阴影 alpha 严格 < 255 (0xD8)，确保 HWUI setShadowLayer 独立采用 shadowColor 透明度，三态底影零闪烁
        val shadowColorInt = (textShadow.color.toArgb() and 0x00FFFFFF) or (0xD8 shl 24)
        val glowTintInt = remember(startColorInt, endColorInt) {
            com.concept.music.ui.lyric.LyricMotionEngine.lerpArgb(
                startColorInt,
                endColorInt,
                com.concept.music.ui.lyric.LyricMotionEngine.GLOW_TINT_MIX
            )
        }

        // 与系统桌面歌词及播放页完全同源的 Draw-Phase 共享短语外推 LinearGradient + 量化辉光 + 重叠上抬
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(canvasHeightDp)
        ) {
            val w = size.width
            val h = size.height
            if (w <= 2f || h <= 2f) return@Canvas
            val posMs = sampledPosMsState.longValue
            if (posMs < 0L) return@Canvas

            val words = row.words
            var activeCursorX = 0f
            for (i in words.indices) {
                val word = words[i]
                val ww = wordWidths[i]
                val progress = when {
                    word.durationMs > 0L -> ((posMs - word.startTimeMs).toFloat() / word.durationMs.toFloat()).coerceIn(0f, 1f)
                    posMs >= word.startTimeMs -> 1f
                    else -> 0f
                }
                if (progress > 0f) {
                    activeCursorX = wordOffsets[i] + ww * progress
                } else {
                    break
                }
            }

            val baseX = if (totalWidthPx <= w) {
                (w - totalWidthPx) * 0.5f
            } else {
                -((activeCursorX - w * 0.5f).coerceIn(0f, (totalWidthPx - w).coerceAtLeast(0f)))
            }
            val baselineY = (h - textHeightPx) * 0.5f - fontAscent
            val shortGlowR = spec.shortGlowRadiusDp * densityVal
            val longGlowR = spec.longGlowRadiusDp * densityVal
            textPaint.textSize = fontSizePx
            glowPaint.textSize = fontSizePx
            drawContext.canvas.save()
            if (totalWidthPx > w) {
                val verticalBleedPx = 16.dp.toPx()
                drawContext.canvas.clipRect(0f, -verticalBleedPx, w, h + verticalBleedPx)
            }
            run {
                val nc = drawContext.canvas.nativeCanvas
                val hwAccel = nc.isHardwareAccelerated
                nc.save()
                nc.translate(baseX, 0f)
                for (run in phraseRuns) {
                    val sweep = com.concept.music.ui.lyric.LyricMotionEngine.evaluatePhraseSweep(
                        run = run,
                        words = words,
                        wordLeftsPx = wordOffsets,
                        wordWidthsPx = wordWidths,
                        wordGlyphWidthsPx = glyphWidths,
                        posMs = posMs,
                        fontSizePx = fontSizePx,
                        spec = spec
                    )
                    val sharedShader = if (sweep.phase == 0) {
                        gradientPool.obtainConfiguredShader(
                            startColor = startColorInt,
                            endColor = endColorInt,
                            unplayedColor = unplayedColorInt,
                            gradStartPx = sweep.gradStartPx,
                            gradWidthPx = sweep.gradWidthPx,
                            crestMix = sweep.crestMix,
                            whiteBoost = sweep.whiteBoost
                        )
                    } else null

                    for (i in run.startWordIndex..run.endWordIndexInclusive) {
                        val word = words[i]
                        if (word.text.isEmpty()) continue
                        val wx = wordOffsets[i]
                        val ww = wordWidths[i]
                        if (baseX + wx + ww < -32f || baseX + wx > w + 32f) continue
                        val gw = glyphWidths[i].takeIf { it > 0.5f } ?: ww
                        val kinetic = com.concept.music.ui.lyric.LyricMotionEngine.evaluateWordKinetic(
                            word = word,
                            posMs = posMs,
                            fontSizePx = fontSizePx,
                            density = densityVal,
                            spec = spec,
                            reducedMotion = reducedMotion
                        )
                        val needsTransform = kotlin.math.abs(kinetic.liftOffsetYPx) > 0.05f || kotlin.math.abs(kinetic.scale - 1f) > 0.0008f
                        if (needsTransform) {
                            nc.save()
                            nc.translate(0f, kinetic.liftOffsetYPx)
                            nc.scale(kinetic.scale, kinetic.scale, wx + gw * 0.5f, baselineY - fontSizePx * 0.34f)
                        }
                        if (hwAccel && !reducedMotion && kinetic.glowAlpha > 0.01f && !word.text.isBlank()) {
                            glowPaint.shader = null
                            glowPaint.color = (0x08 shl 24) or (shadowColorInt and 0x00FFFFFF)
                            glowPaint.setShadowLayer(4.4f * densityVal, 0f, 1.4f * densityVal, shadowColorInt)
                            nc.drawText(word.text, wx, baselineY, glowPaint)

                            val glowR = if (kinetic.useLongGlowRadius) longGlowR else shortGlowR
                            val gColor = com.concept.music.ui.lyric.LyricMotionEngine.withAlphaArgb(glowTintInt, kinetic.glowAlpha)
                            glowPaint.color = com.concept.music.ui.lyric.LyricMotionEngine.withAlphaArgb(
                                glowTintInt,
                                (kinetic.glowAlpha * com.concept.music.ui.lyric.LyricMotionEngine.GLOW_FILL_ALPHA_FACTOR).coerceAtLeast(0.02f)
                            )
                            glowPaint.setShadowLayer(glowR, 0f, 0f, gColor)
                            nc.drawText(word.text, wx, baselineY, glowPaint)
                            textPaint.clearShadowLayer()
                        } else {
                            textPaint.setShadowLayer(4.4f * densityVal, 0f, 1.4f * densityVal, shadowColorInt)
                        }
                        when (sweep.phase) {
                            -1 -> {
                                textPaint.shader = null
                                textPaint.color = unplayedColorInt
                            }
                            1 -> {
                                textPaint.shader = null
                                textPaint.color = startColorInt
                            }
                            else -> {
                                textPaint.shader = sharedShader
                                textPaint.color = android.graphics.Color.WHITE
                            }
                        }
                        nc.drawText(word.text, wx, baselineY, textPaint)
                        if (needsTransform) {
                            nc.restore()
                        }
                    }
                }
                textPaint.shader = null
                nc.restore()
            }
            drawContext.canvas.restore()
        }
    } else {
        val translationColor by animateColorAsState(
            targetValue = if (row.isTranslation) {
                playedStartColor.copy(alpha = com.concept.music.ui.lyric.LyricMotionEngine.TRANSLATION_LINE_ALPHA)
            } else if (row.isActiveKaraoke) {
                playedStartColor
            } else {
                unplayedColor.copy(alpha = 1f)
            },
            animationSpec = tween(
                durationMillis = com.concept.music.ui.lyric.LyricMotionEngine.TRANSLATION_COLOR_DURATION_MS.toInt(),
                easing = FastOutSlowInEasing
            ),
            label = "desktopRowStaticColor"
        )
        Text(
            text = row.text,
            style = MaterialTheme.typography.bodyMedium.copy(
                color = translationColor,
                fontWeight = if (row.isActiveKaraoke) FontWeight.ExtraBold else FontWeight.SemiBold,
                fontSize = fontSizeSp.sp,
                shadow = textShadow
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun DesktopInterludeBreathingIndicator(
    lyricData: LyricData,
    currentLyricIndex: Int = -1,
    isPlaying: Boolean,
    positionProvider: () -> Long,
    accentColor: Color,
    secondaryAccentColor: Color = accentColor,
    inactiveColor: Color = Color.White.copy(alpha = 0.42f),
    modifier: Modifier = Modifier
) {
    val isScreenVisible = rememberIsScreenActiveAndVisible()
    val hasCandidate = remember(lyricData, currentLyricIndex) {
        lyricData.hasInterludeCandidateAt(currentLyricIndex)
    }
    val interludeStartMs = remember(lyricData, currentLyricIndex, hasCandidate) {
        if (!hasCandidate) -1L
        else if (currentLyricIndex < 0) 0L
        else {
            val line = lyricData.lines.getOrNull(currentLyricIndex)
            when {
                line == null -> -1L
                line.words.isNotEmpty() -> line.effectiveEndTimeMs
                lyricData.isKrc && line.durationMs > 0L -> line.startTimeMs + line.durationMs
                else -> -1L
            }
        }
    }
    var isVisibleInterlude by remember(lyricData, currentLyricIndex) {
        mutableStateOf(
            hasCandidate && lyricData.getInterludeProgressAt(positionProvider(), currentLyricIndex) >= 0f
        )
    }
    LaunchedEffect(lyricData, currentLyricIndex, hasCandidate, isPlaying, isScreenVisible) {
        val initPos = positionProvider()
        isVisibleInterlude = hasCandidate && lyricData.getInterludeProgressAt(initPos, currentLyricIndex) >= 0f
        if (isPlaying && isScreenVisible && hasCandidate) {
            while (isActive) {
                val pos = positionProvider()
                val visible = lyricData.getInterludeProgressAt(pos, currentLyricIndex) >= 0f
                if (visible != isVisibleInterlude) {
                    isVisibleInterlude = visible
                }
                val speed = com.concept.music.service.SystemLyricBridge.playbackSpeedSnapshot.coerceIn(0.5f, 2.0f)
                val waitMs = if (visible) {
                    120L
                } else if (interludeStartMs > pos + 32L) {
                    (((interludeStartMs - pos - 16L) / speed).toLong()).coerceIn(32L, 2_000L)
                } else {
                    180L
                }
                kotlinx.coroutines.delay(waitMs)
            }
        }
    }
    if (isVisibleInterlude) {
        SeamlessInterludeDots(
            progressProvider = { lyricData.getInterludeProgressAt(positionProvider(), currentLyricIndex).coerceIn(0f, 1f) },
            isActiveLine = true,
            isPlaying = isPlaying,
            isRenderActive = isScreenVisible,
            dotDiameterDp = 5.8.dp,
            dotSpacingDp = 6.2.dp,
            activePrimaryColor = accentColor,
            activeSecondaryColor = secondaryAccentColor,
            inactiveColor = inactiveColor,
            modifier = modifier
        )
    }
}
