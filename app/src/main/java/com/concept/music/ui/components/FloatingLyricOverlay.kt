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
    val unplayedColor = Color(scheme.unplayedHex).copy(alpha = 0.92f)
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
                        layoutPlan.rows.forEach { row ->
                            val rowFontSizeSp = if (row.isSecondaryRow) {
                                (state.desktopFontSize * 0.82f).coerceAtLeast(13f)
                            } else {
                                state.desktopFontSize
                            }
                            val rowHalfHeightDp = (rowFontSizeSp * 0.68f).dp
                            val targetTopOffsetDp = (containerHeightDp * row.verticalCenterFraction - rowHalfHeightDp)
                                .coerceAtLeast(0.dp)

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .offset(y = targetTopOffsetDp),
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

                        // 前奏 / 间奏三点呼吸波点（与 App 内动效统一）
                        DesktopInterludeBreathingIndicator(
                            lyricData = lyricData,
                            currentLyricIndex = safeIdx,
                            isPlaying = isPlaying,
                            positionProvider = positionProvider,
                            accentColor = playedStartColor,
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 2.dp)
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
    val latestPositionProvider by rememberUpdatedState(positionProvider)
    val sampledPosMsState = remember(row, isPlaying) {
        mutableLongStateOf(if (row.isActiveKaraoke) latestPositionProvider() else -1L)
    }
    LaunchedEffect(row, isPlaying, isScreenVisible) {
        if (row.isActiveKaraoke) {
            val initPos = latestPositionProvider()
            sampledPosMsState.longValue = initPos
            if (isPlaying && isScreenVisible && row.words.isNotEmpty()) {
                val firstStartMs = row.words.first().startTimeMs
                val lastWord = row.words.last()
                val lastEndMs = lastWord.startTimeMs + lastWord.durationMs.coerceAtLeast(1L)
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
                        // 当前子行已唱完（如 3 行折行的上半子行或末句尾音后）：低频校验防回拖，零 120Hz 空转
                        curPos > lastEndMs + 80L -> {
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
        val bodyMedium = MaterialTheme.typography.bodyMedium
        val measureStyle = remember(bodyMedium, fontSizeSp, textShadow) {
            bodyMedium.copy(
                fontSize = fontSizeSp.sp,
                fontWeight = FontWeight.ExtraBold,
                shadow = textShadow
            )
        }
        val textMeasurer = rememberTextMeasurer(cacheSize = 48)
        val measuredLayout = remember(row.words, measureStyle, textMeasurer) {
            val layouts = ArrayList<androidx.compose.ui.text.TextLayoutResult>(row.words.size)
            val offsets = FloatArray(row.words.size)
            var cursorX = 0f
            var maxH = 0f
            for (i in row.words.indices) {
                val lr = textMeasurer.measure(
                    text = row.words[i].text,
                    style = measureStyle,
                    maxLines = 1,
                    softWrap = false
                )
                offsets[i] = cursorX
                cursorX += lr.size.width.toFloat()
                if (lr.size.height > maxH) {
                    maxH = lr.size.height.toFloat()
                }
                layouts.add(lr)
            }
            Triple(layouts, offsets, Offset(cursorX, maxH))
        }
        val wordLayouts = measuredLayout.first
        val wordOffsets = measuredLayout.second
        val totalWidthPx = measuredLayout.third.x
        val maxWordHeightPx = measuredLayout.third.y
        val canvasHeightDp = remember(maxWordHeightPx, fontSizeSp, density) {
            with(density) { (maxWordHeightPx + 8.dp.toPx()).toDp().coerceAtLeast((fontSizeSp * 1.35f).dp) }
        }

        // 100% Draw-Phase 渲染：120Hz 播放期间 0 次 Recomposition、0 次 AnnotatedString/Brush/Shadow 堆分配；
        // 超长句超出容器宽度时自动平滑平移跟随当前唱诵字块，彻底杜绝硬截断。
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
                val wordW = wordLayouts[i].size.width.toFloat()
                val progress = when {
                    word.durationMs > 0L -> ((posMs - word.startTimeMs).toFloat() / word.durationMs.toFloat()).coerceIn(0f, 1f)
                    posMs >= word.startTimeMs -> 1f
                    else -> 0f
                }
                if (progress > 0f) {
                    activeCursorX = wordOffsets[i] + wordW * progress
                } else {
                    break
                }
            }

            val baseX = if (totalWidthPx <= w) {
                (w - totalWidthPx) * 0.5f
            } else {
                -((activeCursorX - w * 0.5f).coerceIn(0f, (totalWidthPx - w).coerceAtLeast(0f)))
            }
            val liftMaxPx = 2.5.dp.toPx()

            clipRect(left = 0f, top = 0f, right = w, bottom = h) {
                for (i in words.indices) {
                    val word = words[i]
                    val lr = wordLayouts[i]
                    val wordW = lr.size.width.toFloat()
                    val wordH = lr.size.height.toFloat()
                    val wx = baseX + wordOffsets[i]
                    if (wx + wordW < -24f || wx > w + 24f) continue
                    val wy = (h - wordH) * 0.5f

                    val wordProgress = when {
                        word.durationMs > 0L -> ((posMs - word.startTimeMs).toFloat() / word.durationMs.toFloat()).coerceIn(0f, 1f)
                        posMs >= word.startTimeMs -> 1f
                        else -> 0f
                    }
                    when {
                        wordProgress <= 0f -> {
                            drawText(
                                textLayoutResult = lr,
                                color = unplayedColor,
                                topLeft = Offset(wx, wy)
                            )
                        }
                        wordProgress >= 1f -> {
                            drawText(
                                textLayoutResult = lr,
                                color = playedStartColor,
                                topLeft = Offset(wx, wy)
                            )
                        }
                        else -> {
                            val wave = sin(wordProgress * PI.toFloat())
                            val isLongNote = word.durationMs >= 700L
                            val liftY = -liftMaxPx * wave
                            val scale = 1f + 0.036f * wave
                            val sweepRight = wx + wordW * wordProgress
                            val leadColor = if (isLongNote) {
                                lerp(playedStartColor, Color.White, (0.28f * wave).coerceIn(0f, 0.35f))
                            } else {
                                playedStartColor
                            }
                            withTransform({
                                translate(left = 0f, top = liftY)
                                scale(
                                    scaleX = scale,
                                    scaleY = scale,
                                    pivot = Offset(wx + wordW * 0.5f, wy + wordH * 0.5f)
                                )
                            }) {
                                drawText(
                                    textLayoutResult = lr,
                                    color = unplayedColor,
                                    topLeft = Offset(wx, wy)
                                )
                                if (sweepRight > wx + 0.5f) {
                                    clipRect(
                                        left = wx - 4f,
                                        top = wy - 8f,
                                        right = sweepRight,
                                        bottom = wy + wordH + 8f
                                    ) {
                                        drawText(
                                            textLayoutResult = lr,
                                            color = leadColor,
                                            topLeft = Offset(wx, wy)
                                        )
                                    }
                                    val edgeW = (wordW * 0.20f).coerceIn(3f, 16f)
                                    val edgeLeft = (sweepRight - edgeW).coerceAtLeast(wx)
                                    if (sweepRight - edgeLeft > 1f) {
                                        clipRect(
                                            left = edgeLeft,
                                            top = wy - 8f,
                                            right = sweepRight,
                                            bottom = wy + wordH + 8f
                                        ) {
                                            drawText(
                                                textLayoutResult = lr,
                                                color = playedEndColor,
                                                topLeft = Offset(wx, wy)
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
    } else {
        Text(
            text = row.text,
            style = MaterialTheme.typography.bodyMedium.copy(
                color = if (row.isActiveKaraoke) playedStartColor else unplayedColor.copy(alpha = if (row.isSecondaryRow) 0.82f else 0.94f),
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
    var sampledPosMs by remember(lyricData, currentLyricIndex, isPlaying) {
        mutableLongStateOf(positionProvider())
    }
    var isVisibleInterlude by remember(lyricData, currentLyricIndex) {
        mutableStateOf(
            hasCandidate && lyricData.getInterludeProgressAt(positionProvider(), currentLyricIndex) >= 0f
        )
    }
    LaunchedEffect(lyricData, currentLyricIndex, hasCandidate, isPlaying, isScreenVisible) {
        val initPos = positionProvider()
        sampledPosMs = initPos
        isVisibleInterlude = hasCandidate && lyricData.getInterludeProgressAt(initPos, currentLyricIndex) >= 0f
        if (isPlaying && isScreenVisible && hasCandidate) {
            while (isActive) {
                val pos = positionProvider()
                sampledPosMs = pos
                val visible = lyricData.getInterludeProgressAt(pos, currentLyricIndex) >= 0f
                if (visible != isVisibleInterlude) {
                    isVisibleInterlude = visible
                }
                if (visible) {
                    withFrameMillis {
                        val framePos = positionProvider()
                        sampledPosMs = framePos
                        val nowVisible = lyricData.getInterludeProgressAt(framePos, currentLyricIndex) >= 0f
                        if (nowVisible != isVisibleInterlude) {
                            isVisibleInterlude = nowVisible
                        }
                    }
                } else {
                    // 尚未进入间奏：按距间奏起点的精确剩余时间休眠，彻底消除整句演唱期的 120Hz 空转
                    val speed = com.concept.music.service.SystemLyricBridge.playbackSpeedSnapshot.coerceIn(0.5f, 2.0f)
                    val waitMs = if (interludeStartMs > pos + 32L) {
                        (((interludeStartMs - pos - 16L) / speed).toLong()).coerceIn(32L, 2_000L)
                    } else {
                        180L
                    }
                    kotlinx.coroutines.delay(waitMs)
                }
            }
        }
    }
    if (isVisibleInterlude) {
        // 100% Draw-Phase 渲染三点呼吸指示器，彻底消除每帧 Modifier.size() 触发布局重排与重组
        androidx.compose.foundation.Canvas(
            modifier = modifier
                .width(34.dp)
                .height(10.dp)
        ) {
            val progress = lyricData.getInterludeProgressAt(sampledPosMs, currentLyricIndex)
            if (progress < 0f) return@Canvas
            val cy = size.height * 0.5f
            val pitch = 11.dp.toPx()
            val startX = size.width * 0.5f - pitch
            for (i in 0..2) {
                val dotPhase = ((progress * 3f) - i * 0.35f).coerceIn(0f, 1f)
                val pulse = sin(dotPhase * PI.toFloat()).coerceIn(0.25f, 1f)
                val radiusPx = ((4.5f + 2.5f * pulse) * 0.5f).dp.toPx()
                drawCircle(
                    color = accentColor.copy(alpha = (0.35f + 0.60f * pulse).coerceIn(0f, 1f)),
                    radius = radiusPx,
                    center = androidx.compose.ui.geometry.Offset(startX + i * pitch, cy)
                )
            }
        }
    }
}
