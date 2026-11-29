package com.concept.music.ui.library

import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import coil.compose.AsyncImage
import com.concept.music.data.model.*
import com.concept.music.ui.components.AddToPlaylistDialog
import com.concept.music.ui.components.BadgeTag
import com.concept.music.ui.components.CreatePlaylistDialog
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.theme.*
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
internal fun LocalMultiSelectDockAction(
    icon: ImageVector,
    label: String,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val effectiveTint = if (enabled) tint else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .softClickable(enabled = enabled, pressScale = 0.94f, onClick = onClick)
            .padding(vertical = 7.dp, horizontal = 4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = effectiveTint,
            modifier = Modifier.size(20.dp)
        )
        Text(
            text = label,
            color = effectiveTint,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

// =============================================================================
// 1. 初始空态极简无框高质感引导舞台
// =============================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LocalMusicEmptyStage(
    isDark: Boolean,
    cyanAccent: Color,
    goldAccent: Color,
    lyricFolderCount: Int,
    onPickMusicFolder: () -> Unit,
    onPickLyricFolder: () -> Unit
) {
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant
    val badgeBrush = Brush.linearGradient(
        colors = if (isDark) {
            listOf(ConceptPrimary.copy(alpha = 0.28f), cyanAccent.copy(alpha = 0.22f))
        } else {
            listOf(ConceptPrimary.copy(alpha = 0.16f), cyanAccent.copy(alpha = 0.16f))
        }
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 28.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 400.dp)
                .fillMaxWidth()
                .padding(bottom = 48.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 极简无框光晕音符文件夹徽标
            Box(
                modifier = Modifier.size(96.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(86.dp)
                        .clip(RoundedCornerShape(28.dp))
                        .background(badgeBrush),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.LibraryMusic,
                        contentDescription = null,
                        tint = if (isDark) Color(0xFF8CD9FF) else ConceptPrimary,
                        modifier = Modifier.size(40.dp)
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = cyanAccent,
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = (-2).dp, y = (-2).dp)
                        .size(30.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.CreateNewFolder,
                            contentDescription = null,
                            tint = Color(0xFF06161B),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(22.dp))

            Text(
                text = "导入你的本地音乐",
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 21.sp
                ),
                color = primaryText,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "选择手机中的音乐文件夹即可开始扫描\n自动识别 Hi-Res 与无损规格、内嵌封面及独立歌词",
                style = MaterialTheme.typography.bodyMedium.copy(
                    lineHeight = 21.sp,
                    fontSize = 13.5.sp
                ),
                color = subText,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(28.dp))

            // 主按钮：选择音乐文件夹
            Button(
                onClick = onPickMusicFolder,
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = ConceptPrimary,
                    contentColor = Color.White
                ),
                contentPadding = PaddingValues(horizontal = 28.dp, vertical = 14.dp),
                modifier = Modifier
                    .fillMaxWidth(0.84f)
                    .height(50.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.FolderOpen,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "选择音乐文件夹",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            // 次按钮：导入独立歌词目录
            TextButton(
                onClick = onPickLyricFolder,
                shape = RoundedCornerShape(14.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Lyrics,
                    contentDescription = null,
                    tint = cyanAccent,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (lyricFolderCount > 0) "已关联 $lyricFolderCount 个歌词目录 · 继续导入" else "导入独立歌词目录 (.lrc / .krc)",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = cyanAccent
                )
            }

            Spacer(modifier = Modifier.height(22.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                listOf(
                    "Hi-Res" to goldAccent,
                    "FLAC" to cyanAccent,
                    "WAV" to cyanAccent,
                    "ALAC" to cyanAccent,
                    "MP3" to ConceptPrimary,
                    "AAC" to ConceptPrimary,
                    "OGG" to subText
                ).forEach { (fmt, tint) ->
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = tint.copy(alpha = if (isDark) 0.13f else 0.10f)
                    ) {
                        Text(
                            text = fmt,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = tint,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.VerifiedUser,
                    contentDescription = null,
                    tint = subText.copy(alpha = 0.65f),
                    modifier = Modifier.size(13.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(
                    text = "纯端侧离线扫描 · 仅访问您授权的目录",
                    fontSize = 11.5.sp,
                    color = subText.copy(alpha = 0.72f)
                )
            }
        }
    }
}

// =============================================================================
// 2. 已导入态无框 Hero 统计概览卡（严谨展示 Hi-Res & 无损统计）
// =============================================================================

@Composable
internal fun LocalLibraryHeroCard(
    summary: LocalLibrarySummary,
    sampleCovers: List<String>,
    scanProgress: LocalScanProgress,
    isDark: Boolean,
    cyanAccent: Color,
    goldAccent: Color,
    onPlayAll: () -> Unit,
    onShufflePlay: () -> Unit,
    onPickMusicFolder: () -> Unit
) {
    val heroBrush = if (isDark) {
        Brush.linearGradient(listOf(Color(0xFF132238), Color(0xFF121A2C), Color(0xFF101726)))
    } else {
        Brush.linearGradient(listOf(Color(0xFFE7F3FF), Color(0xFFF1F7FF), Color(0xFFF6FAFF)))
    }
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = Color.Transparent,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(heroBrush)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LocalCoverCollageBadge(
                    covers = sampleCovers,
                    isDark = isDark,
                    cyanAccent = cyanAccent
                )

                Spacer(modifier = Modifier.width(14.dp))

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = "${summary.totalCount}",
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontWeight = FontWeight.Black,
                                fontSize = 24.sp
                            ),
                            color = primaryText
                        )
                        Spacer(modifier = Modifier.width(5.dp))
                        Text(
                            text = "首本地歌曲",
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            ),
                            color = primaryText.copy(alpha = 0.86f),
                            modifier = Modifier.padding(bottom = 2.dp)
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(7.dp),
                            color = goldAccent.copy(alpha = if (isDark) 0.18f else 0.14f)
                        ) {
                            Text(
                                text = "${summary.hiResCount} 首 Hi-Res",
                                color = goldAccent,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp)
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(7.dp),
                            color = cyanAccent.copy(alpha = if (isDark) 0.18f else 0.14f)
                        ) {
                            Text(
                                text = "${summary.losslessCount} 首无损",
                                color = cyanAccent,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.5.dp)
                            )
                        }
                    }

                    val metaLine = buildString {
                        append("${summary.folderCount} 个音乐目录 · ${LocalMusicQueryEngine.formatBytes(summary.totalBytes)}")
                        if (summary.lyricFolderCount > 0) {
                            append(" · ${summary.lyricFolderCount} 个歌词目录")
                        }
                    }
                    Text(
                        text = metaLine,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                        color = subText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            AnimatedVisibility(
                visible = scanProgress.isScanning,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    LinearProgressIndicator(
                        color = cyanAccent,
                        trackColor = cyanAccent.copy(alpha = 0.18f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(CircleShape)
                    )
                    Text(
                        text = scanProgress.message.ifBlank { "正在扫描本地音频文件…" },
                        fontSize = 11.5.sp,
                        color = cyanAccent,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    enabled = summary.totalCount > 0,
                    onClick = onPlayAll,
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ConceptCoralAccent,
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
                    modifier = Modifier.height(38.dp)
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("播放全部", fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
                }

                FilledTonalButton(
                    enabled = summary.totalCount > 0,
                    onClick = onShufflePlay,
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 13.dp, vertical = 9.dp),
                    modifier = Modifier.height(38.dp)
                ) {
                    Icon(Icons.Rounded.Shuffle, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("随机", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
                }

                Spacer(modifier = Modifier.weight(1f))

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = cyanAccent.copy(alpha = if (isDark) 0.16f else 0.13f),
                    modifier = Modifier
                        .height(38.dp)
                        .softCardClickable(shape = RoundedCornerShape(14.dp), onClick = onPickMusicFolder)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CreateNewFolder,
                            contentDescription = "添加目录",
                            tint = cyanAccent,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "添加目录",
                            color = cyanAccent,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalCoverCollageBadge(
    covers: List<String>,
    isDark: Boolean,
    cyanAccent: Color
) {
    val size = 68.dp
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    if (isDark) listOf(Color(0xFF1D3250), Color(0xFF15253A))
                    else listOf(Color(0xFFD6EAFF), Color(0xFFC5F0EC))
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        when {
            covers.size >= 4 -> {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(modifier = Modifier.weight(1f)) {
                        AsyncImage(
                            model = rememberOptimizedAsyncImageModel(covers[0], sizePx = 128),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            filterQuality = FilterQuality.Medium,
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                        AsyncImage(
                            model = rememberOptimizedAsyncImageModel(covers[1], sizePx = 128),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            filterQuality = FilterQuality.Medium,
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                    }
                    Row(modifier = Modifier.weight(1f)) {
                        AsyncImage(
                            model = rememberOptimizedAsyncImageModel(covers[2], sizePx = 128),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            filterQuality = FilterQuality.Medium,
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                        AsyncImage(
                            model = rememberOptimizedAsyncImageModel(covers[3], sizePx = 128),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            filterQuality = FilterQuality.Medium,
                            modifier = Modifier.weight(1f).fillMaxHeight()
                        )
                    }
                }
            }
            covers.isNotEmpty() -> {
                AsyncImage(
                    model = rememberOptimizedAsyncImageModel(covers.first(), sizePx = 220),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.Medium,
                    modifier = Modifier.fillMaxSize()
                )
            }
            else -> {
                Icon(
                    imageVector = Icons.Rounded.LibraryMusic,
                    contentDescription = null,
                    tint = cyanAccent,
                    modifier = Modifier.size(30.dp)
                )
            }
        }
    }
}

// =============================================================================
// 3. 钻取子视图头部
// =============================================================================

@Composable
internal fun LocalDrillDownHeaderCard(
    categoryLabel: String,
    title: String,
    trackCount: Int,
    hiResCount: Int,
    losslessCount: Int,
    accentColor: Color,
    cardBg: Color,
    onBack: () -> Unit,
    onPlayAll: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = cardBg,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "返回上一级",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    BadgeTag(text = categoryLabel, color = accentColor)
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.ExtraBold,
                            fontSize = 16.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = "$trackCount 首歌曲 · $hiResCount 首 Hi-Res · $losslessCount 首无损",
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            FilledTonalIconButton(
                enabled = trackCount > 0,
                onClick = onPlayAll,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = ConceptCoralAccent.copy(alpha = 0.18f),
                    contentColor = ConceptCoralAccent
                ),
                modifier = Modifier.size(36.dp)
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = "播放全部", modifier = Modifier.size(20.dp))
            }
        }
    }
}

// =============================================================================
// 4. 二级无框独立筛选按钮 & 紧凑丝滑弹性小浮窗
// =============================================================================

@Composable
internal fun LocalFilterAnchorButton(
    icon: ImageVector,
    label: String,
    active: Boolean,
    expanded: Boolean,
    accentColor: Color,
    containerBg: Color,
    onClick: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = ConceptMotion.expressiveSpring(),
        label = "filterChevronRotation"
    )
    val bgColor = if (active || expanded) {
        accentColor.copy(alpha = if (isDark) 0.22f else 0.14f)
    } else {
        containerBg
    }
    val fgColor = if (active || expanded) accentColor else MaterialTheme.colorScheme.onSurface

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bgColor,
        modifier = Modifier.softCardClickable(shape = RoundedCornerShape(14.dp), onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (active || expanded) accentColor else ConceptPrimary,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = label,
                color = fgColor,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false
            )
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = fgColor.copy(alpha = 0.78f),
                modifier = Modifier
                    .size(15.dp)
                    .graphicsLayer { rotationZ = chevronRotation }
            )
        }
    }
}

internal data class FilterPopupOption(
    val key: String,
    val label: String,
    val subtitle: String,
    val count: Int?,
    val selected: Boolean,
    val accentColor: Color
)

/**
 * 紧凑无框丝滑灵动弹性绽放小浮窗：
 * - 锚定在对应按钮正下方弹出，按内容类型精确控制宽度消除右侧冗余留白；
 * - 无边框设计，使用 `ConceptMotion.floatingPopupSpring()` 驱动 GPU `graphicsLayer` 绽放缩放与渐显。
 */
@Composable
internal fun LocalFilterFloatingPopup(
    title: String,
    popupWidth: Dp,
    items: List<FilterPopupOption>,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(0f) }
    var closing by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        progress.animateTo(
            targetValue = 1f,
            animationSpec = ConceptMotion.floatingPopupSpring()
        )
    }

    val animateDismiss: (() -> Unit) -> Unit = { after ->
        if (!closing) {
            closing = true
            scope.launch {
                progress.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = 155, easing = ConceptMotion.GentleSpatialExitEasing)
                )
                after()
            }
        }
    }

    val yOffsetPx = with(density) { 40.dp.roundToPx() }
    Popup(
        alignment = Alignment.TopEnd,
        offset = IntOffset(0, yOffsetPx),
        onDismissRequest = { animateDismiss(onDismiss) },
        properties = PopupProperties(focusable = true)
    ) {
        val surfaceBg = conceptSheetContainerColor().copy(alpha = 0.98f)

        Surface(
            shape = RoundedCornerShape(18.dp),
            color = surfaceBg,
            shadowElevation = 18.dp,
            modifier = Modifier
                .width(popupWidth)
                .graphicsLayer {
                    val raw = progress.value
                    val clamped = raw.coerceIn(0f, 1f)
                    val s = (0.84f + 0.16f * raw).coerceIn(0.76f, 1.05f)
                    scaleX = s
                    scaleY = s
                    alpha = (clamped * 1.15f).coerceIn(0f, 1f)
                    translationY = (1f - raw) * (-12f * density.density)
                    transformOrigin = TransformOrigin(0.86f, 0f)
                }
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = title,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                )

                items.forEach { opt ->
                    val rowBg = if (opt.selected) {
                        opt.accentColor.copy(alpha = if (isDark) 0.20f else 0.13f)
                    } else {
                        Color.Transparent
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = rowBg,
                        modifier = Modifier
                            .fillMaxWidth()
                            .softCardClickable(shape = RoundedCornerShape(12.dp)) {
                                animateDismiss { onSelect(opt.key) }
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 9.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (opt.selected) opt.accentColor
                                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f)
                                        )
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = opt.label,
                                    fontSize = 13.sp,
                                    fontWeight = if (opt.selected) FontWeight.ExtraBold else FontWeight.SemiBold,
                                    color = if (opt.selected) opt.accentColor else MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                if (opt.count != null) {
                                    Text(
                                        text = opt.count.toString(),
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (opt.selected) opt.accentColor else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                                    )
                                }
                                if (opt.selected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = "已选中",
                                        tint = opt.accentColor,
                                        modifier = Modifier.size(15.dp)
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

@Composable
internal fun LocalFolderGroupCard(
    folder: LocalMusicFolder,
    matchedCount: Int,
    isFiltered: Boolean,
    cyanAccent: Color,
    goldAccent: Color,
    cardBg: Color,
    onClick: () -> Unit,
    onRescan: () -> Unit,
    onRemove: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = cardBg,
        modifier = Modifier
            .fillMaxWidth()
            .softCardClickable(shape = RoundedCornerShape(20.dp), onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(cyanAccent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Folder,
                    contentDescription = null,
                    tint = cyanAccent,
                    modifier = Modifier.size(24.dp)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = folder.displayName,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.ExtraBold, fontSize = 15.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (folder.relativePathLabel.isNotBlank()) {
                    Text(
                        text = folder.relativePathLabel,
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = if (isFiltered) "筛选匹配 $matchedCount 首 / 共 ${folder.trackCount} 首" else "${folder.trackCount} 首歌曲",
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (folder.hiResCount > 0) {
                        BadgeTag(text = "${folder.hiResCount} Hi-Res", color = goldAccent)
                    }
                    if (folder.losslessCount > 0) {
                        BadgeTag(text = "${folder.losslessCount} 无损", color = cyanAccent)
                    }
                }
            }
            IconButton(onClick = onRescan, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "重新扫描该目录",
                    tint = cyanAccent,
                    modifier = Modifier.size(19.dp)
                )
            }
            IconButton(onClick = onRemove, modifier = Modifier.size(34.dp)) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "移除目录",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                    modifier = Modifier.size(19.dp)
                )
            }
        }
    }
}

@Composable
internal fun LocalLyricFoldersManagementCard(
    lyricFolders: List<LocalLyricFolder>,
    cardBg: Color,
    elevatedBg: Color,
    cyanAccent: Color,
    onAddLyricFolder: () -> Unit,
    onRemoveLyricFolder: (LocalLyricFolder) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = cardBg,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.Lyrics, contentDescription = null, tint = cyanAccent, modifier = Modifier.size(19.dp))
                    Column {
                        Text(
                            text = "独立歌词目录",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "当歌词独立存放于其他目录时，导入后将自动匹配同曲名 .lrc / .krc",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            if (lyricFolders.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    lyricFolders.forEach { lf ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = elevatedBg,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.FolderSpecial,
                                    contentDescription = null,
                                    tint = cyanAccent,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = lf.displayName,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "已索引 ${lf.lyricFileCount} 份独立歌词",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = { onRemoveLyricFolder(lf) },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = "移除歌词目录",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            FilledTonalButton(
                onClick = onAddLyricFolder,
                shape = RoundedCornerShape(13.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(5.dp))
                Text("选择独立歌词文件夹目录", fontSize = 12.5.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
internal fun LocalArtistGroupCard(
    group: LocalArtistGroup,
    cyanAccent: Color,
    goldAccent: Color,
    cardBg: Color,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = cardBg,
        modifier = Modifier
            .fillMaxWidth()
            .softCardClickable(shape = RoundedCornerShape(18.dp), onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(ConceptCoralAccent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                if (group.coverModelUrl.isNotBlank()) {
                    AsyncImage(
                        model = rememberOptimizedAsyncImageModel(group.coverModelUrl, sizePx = 144),
                        contentDescription = group.name,
                        contentScale = ContentScale.Crop,
                        filterQuality = FilterQuality.Medium,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Person,
                        contentDescription = null,
                        tint = ConceptCoralAccent,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = group.name,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.ExtraBold, fontSize = 15.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "${group.tracks.size} 首歌曲",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (group.hiResCount > 0) {
                        BadgeTag(text = "${group.hiResCount} Hi-Res", color = goldAccent)
                    }
                    if (group.losslessCount > 0) {
                        BadgeTag(text = "${group.losslessCount} 无损", color = cyanAccent)
                    }
                }
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
internal fun LocalAlbumGroupCard(
    group: LocalAlbumGroup,
    cyanAccent: Color,
    goldAccent: Color,
    cardBg: Color,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = cardBg,
        modifier = Modifier
            .fillMaxWidth()
            .softCardClickable(shape = RoundedCornerShape(18.dp), onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(goldAccent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                if (group.coverModelUrl.isNotBlank()) {
                    AsyncImage(
                        model = rememberOptimizedAsyncImageModel(group.coverModelUrl, sizePx = 156),
                        contentDescription = group.name,
                        contentScale = ContentScale.Crop,
                        filterQuality = FilterQuality.Medium,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.Album,
                        contentDescription = null,
                        tint = goldAccent,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = group.name,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.ExtraBold, fontSize = 15.sp),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "${group.artistSummary} · ${group.tracks.size} 首",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (group.hiResCount > 0) {
                        BadgeTag(text = "Hi-Res", color = goldAccent)
                    } else if (group.losslessCount > 0) {
                        BadgeTag(text = "无损", color = cyanAccent)
                    }
                }
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
internal fun LocalFilterEmptyCard(
    hasAnyFilter: Boolean,
    cardBg: Color,
    onResetFilter: () -> Unit,
    onPickMusicFolder: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = cardBg,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 44.dp, horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = if (hasAnyFilter) Icons.Rounded.FilterAltOff else Icons.Rounded.FolderOpen,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.size(38.dp)
            )
            Text(
                text = if (hasAnyFilter) "当前筛选条件下没有匹配的本地歌曲" else "所选目录下未发现支持的音频文件",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center
            )
            if (hasAnyFilter) {
                FilledTonalButton(onClick = onResetFilter, shape = RoundedCornerShape(14.dp)) {
                    Text("清空筛选条件", fontWeight = FontWeight.Bold)
                }
            } else {
                Button(onClick = onPickMusicFolder, shape = RoundedCornerShape(14.dp)) {
                    Text("选择其他音乐文件夹", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
