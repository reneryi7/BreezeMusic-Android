package com.concept.music.ui.components

import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.interaction.MutableInteractionSource
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.Song
import com.concept.music.ui.theme.ConceptAnimatedOverlaySheet
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.isConceptDarkTheme
import com.concept.music.ui.theme.rememberCoverColorRoles
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import com.concept.music.ui.viewmodel.CoverStyle
import com.concept.music.ui.viewmodel.LyricAlignment
import com.concept.music.ui.viewmodel.LyricHighlightTheme
import com.concept.music.ui.viewmodel.PlayMode
import com.concept.music.ui.viewmodel.PlayerBackgroundStyle
import com.concept.music.ui.viewmodel.SavedPlayQueue
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel

private val ARTIST_MULTI_SPLIT_REGEX = Regex("\\s*(?:、|/|&|，|,|\\b(?:[fF]eat|[fF]t)\\b\\.?)\\s*")

@Composable
internal fun QualitySelectDialog(
    availableQualities: List<AudioQuality>,
    currentQualityLabel: String,
    onDismiss: () -> Unit,
    onSelectQuality: (AudioQuality) -> Unit
) {
    val context = LocalContext.current
    val validQualities = availableQualities.ifEmpty { listOf(AudioQuality.STANDARD) }
    val baseSheetBg = conceptSheetContainerColor()
    val textPrimary = MaterialTheme.colorScheme.onSurface
    val textSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val panelShape = RoundedCornerShape(26.dp)

    ConceptAnimatedOverlaySheet(
        onDismiss = onDismiss,
        isLandscape = true,
        scrimAlpha = 0.54f
    ) {
        Surface(
            shape = panelShape,
            color = baseSheetBg.copy(alpha = 0.98f),
            contentColor = textPrimary,
            shadowElevation = 24.dp,
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .widthIn(max = 400.dp)
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.HighQuality, contentDescription = null, tint = ConceptPrimary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("选择音质档位", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, color = textPrimary)
                    }
                    IconButton(onClick = requestDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = textSecondary, modifier = Modifier.size(18.dp))
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    validQualities.forEach { quality ->
                        val desc = when (quality) {
                            AudioQuality.HI_RES -> "Hi-Res (24bit 高解析度无损)"
                            AudioQuality.LOSSLESS -> "SQ 无损 (16bit FLAC)"
                            AudioQuality.HIGH -> "HQ 高品 (320kbps)"
                            AudioQuality.STANDARD -> "标准 (128kbps)"
                        }
                        val isSelected = currentQualityLabel.contains(quality.label.take(2))
                        val onSelect = {
                            onSelectQuality(quality)
                            Toast.makeText(context, "已切换音质：${quality.label}", Toast.LENGTH_SHORT).show()
                            requestDismiss()
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (isSelected) ConceptPrimary.copy(alpha = 0.14f) else Color.Transparent)
                                .softClickable { onSelect() }
                                .padding(vertical = 8.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = isSelected,
                                onClick = { onSelect() }
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = quality.label,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontWeight = FontWeight.Bold,
                                        color = if (isSelected) ConceptPrimary else textPrimary
                                    )
                                )
                                Text(
                                    text = desc,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = textSecondary,
                                        fontSize = 11.sp
                                    )
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = requestDismiss) { Text("取消") }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SleepTimerDialog(
    remainingSec: Long,
    stopAfterCurrentSong: Boolean,
    pendingStopAtTrackEnd: Boolean,
    onToggleStopAfterSongPref: (Boolean) -> Unit,
    onSetTimer: (minutes: Int, stopAfterCurrentSong: Boolean) -> Unit,
    onCancelTimer: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var stopAfterSong by remember(stopAfterCurrentSong) { mutableStateOf(stopAfterCurrentSong) }
    val presets = listOf(15, 30, 45, 60, 90)
    val isTimerRunning = remainingSec > 0L || pendingStopAtTrackEnd
    val baseSheetBg = conceptSheetContainerColor()
    val textPrimary = MaterialTheme.colorScheme.onSurface
    val textSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val panelShape = RoundedCornerShape(26.dp)

    ConceptAnimatedOverlaySheet(
        onDismiss = onDismiss,
        isLandscape = true,
        scrimAlpha = 0.54f
    ) {
        Surface(
            shape = panelShape,
            color = baseSheetBg.copy(alpha = 0.98f),
            contentColor = textPrimary,
            shadowElevation = 24.dp,
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Bedtime, contentDescription = null, tint = ConceptPrimary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("睡眠定时", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, color = textPrimary)
                    }
                    IconButton(onClick = requestDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = textSecondary, modifier = Modifier.size(18.dp))
                    }
                }

                if (isTimerRunning) {
                    Surface(
                        color = ConceptPrimary.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val statusText = if (remainingSec > 0L) {
                            "剩余 ${formatDialogDuration(remainingSec * 1000L)}" +
                                if (stopAfterSong) "（播完当前曲目后停止）" else ""
                        } else {
                            "将在当前曲目播完后停止"
                        }
                        Text(
                            text = statusText,
                            color = ConceptPrimary,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    presets.forEach { mins ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = textPrimary.copy(alpha = 0.06f),
                            modifier = Modifier.softCardClickable(shape = RoundedCornerShape(12.dp)) {
                                onSetTimer(mins, stopAfterSong)
                                Toast.makeText(
                                    context,
                                    "已设置 $mins 分钟后停止",
                                    Toast.LENGTH_SHORT
                                ).show()
                                requestDismiss()
                            }
                        ) {
                            Text(
                                text = "${mins}分钟",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = textPrimary,
                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp)
                            )
                        }
                    }
                    val stopEndSelected = pendingStopAtTrackEnd && remainingSec == 0L
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (stopEndSelected) ConceptPrimary.copy(alpha = 0.18f) else textPrimary.copy(alpha = 0.06f),
                        modifier = Modifier.softCardClickable(shape = RoundedCornerShape(12.dp)) {
                            onSetTimer(0, true)
                            Toast.makeText(context, "将在当前歌曲播完后停止", Toast.LENGTH_SHORT).show()
                            requestDismiss()
                        }
                    ) {
                        Text(
                            text = "播完本首",
                            fontSize = 12.sp,
                            fontWeight = if (stopEndSelected) FontWeight.ExtraBold else FontWeight.SemiBold,
                            color = if (stopEndSelected) ConceptPrimary else textPrimary,
                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("播完当前歌曲再停", style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
                        Text(
                            text = "到点后等待当前歌曲自然结束",
                            style = MaterialTheme.typography.bodySmall,
                            color = textSecondary,
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = stopAfterSong,
                        onCheckedChange = {
                            stopAfterSong = it
                            onToggleStopAfterSongPref(it)
                        },
                        colors = SwitchDefaults.colors(checkedThumbColor = ConceptPrimary)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isTimerRunning) {
                        TextButton(
                            onClick = {
                                onCancelTimer()
                                Toast.makeText(context, "已关闭睡眠定时", Toast.LENGTH_SHORT).show()
                                requestDismiss()
                            }
                        ) {
                            Text("关闭定时", color = MaterialTheme.colorScheme.error)
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    TextButton(onClick = requestDismiss) { Text("完成") }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SpeedPitchDialog(
    speed: Float,
    pitch: Float,
    linkPitchToSpeed: Boolean,
    onSetSpeed: (Float) -> Unit,
    onSetPitch: (Float) -> Unit,
    onSetLinkPitch: (Boolean) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit
) {
    val speedPresets = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
    val baseSheetBg = conceptSheetContainerColor()
    val textPrimary = MaterialTheme.colorScheme.onSurface
    val textSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val panelShape = RoundedCornerShape(26.dp)

    ConceptAnimatedOverlaySheet(
        onDismiss = onDismiss,
        isLandscape = true,
        scrimAlpha = 0.54f
    ) {
        Surface(
            shape = panelShape,
            color = baseSheetBg.copy(alpha = 0.98f),
            contentColor = textPrimary,
            shadowElevation = 24.dp,
            modifier = Modifier
                .padding(horizontal = 24.dp)
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Speed, contentDescription = null, tint = ConceptPrimary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("倍速与变调", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, color = textPrimary)
                    }
                    IconButton(onClick = requestDismiss, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.Close, contentDescription = "关闭", tint = textSecondary, modifier = Modifier.size(18.dp))
                    }
                }

                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("播放倍速", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "${String.format(Locale.getDefault(), "%.2f", speed)}x",
                            style = MaterialTheme.typography.bodyMedium,
                            color = ConceptPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Slider(
                        value = speed,
                        onValueChange = onSetSpeed,
                        valueRange = 0.5f..2.0f,
                        steps = 14,
                        colors = SliderDefaults.colors(thumbColor = ConceptPrimary, activeTrackColor = ConceptPrimary)
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        speedPresets.forEach { preset ->
                            val isPresetSelected = abs(speed - preset) < 0.03f
                            Surface(
                                shape = RoundedCornerShape(11.dp),
                                color = if (isPresetSelected) ConceptPrimary.copy(alpha = 0.18f) else textPrimary.copy(alpha = 0.06f),
                                modifier = Modifier.softCardClickable(shape = RoundedCornerShape(11.dp)) {
                                    onSetSpeed(preset)
                                }
                            ) {
                                Text(
                                    text = "${preset}x",
                                    fontSize = 11.5.sp,
                                    fontWeight = if (isPresetSelected) FontWeight.ExtraBold else FontWeight.SemiBold,
                                    color = if (isPresetSelected) ConceptPrimary else textSecondary,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }

                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("音频音调", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = "${String.format(Locale.getDefault(), "%.2f", pitch)}x",
                            style = MaterialTheme.typography.bodyMedium,
                            color = ConceptPrimary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Slider(
                        value = pitch,
                        onValueChange = onSetPitch,
                        enabled = !linkPitchToSpeed,
                        valueRange = 0.5f..2.0f,
                        steps = 14,
                        colors = SliderDefaults.colors(thumbColor = ConceptPrimary, activeTrackColor = ConceptPrimary)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("变速联动变调", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "音调随倍速同步升降，还原黑胶变速听感",
                            style = MaterialTheme.typography.bodySmall,
                            color = textSecondary,
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = linkPitchToSpeed,
                        onCheckedChange = onSetLinkPitch,
                        colors = SwitchDefaults.colors(checkedThumbColor = ConceptPrimary)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onReset) {
                        Text("恢复默认")
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    TextButton(onClick = requestDismiss) { Text("完成") }
                }
            }
        }
    }
}

internal fun formatDialogDuration(ms: Long): String {
    val totalSeconds = (ms / 1000).coerceAtLeast(0)
    val minutes = totalSeconds / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
}

/**
 * 拆分单曲中的多位合作歌手名称（支持 、 / & ， , feat. ft. 等常见分隔符）
 */
fun parseSongArtistNames(rawArtist: String): List<String> {
    if (rawArtist.isBlank()) return emptyList()
    return rawArtist
        .split(ARTIST_MULTI_SPLIT_REGEX)
        .map { it.trim() }
        .filter { it.isNotBlank() && it != "未知歌手" }
        .distinct()
}

/**
 * 多歌手（>=2位）选择悬浮窗：
 * - 当在歌曲列表更多菜单点击「查看歌手」时：`isPlayerStyle = false`，采用应用主题卡片色彩体系；
 * - 当在播放页更多菜单点击「歌手主页」时：`isPlayerStyle = true`，采用与播放页封面动态取色（`rememberCoverColorRoles(accentColor)`）完全融合的流光毛玻璃悬浮窗风格；
 * - 异步静默补全各位歌手的真实头像与作品数量，支持一键选择前往对应歌手主页。
 */
@Composable
fun ArtistSelectionFloatingDialog(
    song: Song,
    artistNames: List<String>,
    isPlayerStyle: Boolean = false,
    accentColor: Color = ConceptPrimary,
    onSelectArtist: (artistName: String, resolvedArtistId: String?) -> Unit,
    onDismiss: () -> Unit
) {
    val baseSheetBg = conceptSheetContainerColor()
    val textPrimary = MaterialTheme.colorScheme.onSurface
    val textSecondary = MaterialTheme.colorScheme.onSurfaceVariant
    val roles = rememberCoverColorRoles(if (isPlayerStyle) accentColor else ConceptPrimary)

    val panelTopColor = if (isPlayerStyle) {
        roles.primaryContainer.copy(alpha = 0.58f).compositeOver(baseSheetBg.copy(alpha = 0.96f))
    } else {
        baseSheetBg.copy(alpha = 0.98f)
    }
    val panelMidColor = if (isPlayerStyle) {
        roles.primaryContainer.copy(alpha = 0.24f).compositeOver(baseSheetBg.copy(alpha = 0.97f))
    } else {
        baseSheetBg.copy(alpha = 0.98f)
    }
    val panelBottomColor = baseSheetBg.copy(alpha = 0.99f)
    val itemCardBg = if (isPlayerStyle) {
        textPrimary.copy(alpha = 0.065f).compositeOver(baseSheetBg.copy(alpha = 0.90f))
    } else {
        conceptElevatedSurfaceColor()
    }
    val activeHighlight = if (isPlayerStyle) roles.primary else ConceptPrimary

    // 异步静默查询每位歌手的头像与 ID，提升视觉精致度与跳转速度
    val resolvedArtistsMap = remember(song.id, artistNames) {
        mutableStateMapOf<String, com.concept.music.data.model.ArtistItem>()
    }
    LaunchedEffect(song.id, artistNames) {
        artistNames.forEach { name ->
            launch(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val matched = com.concept.music.data.vip.VipManager.music
                        .searchArtists(name, page = 1, pageSize = 4)
                        .firstOrNull { it.id.isNotBlank() && it.id != "0" }
                    if (matched != null) {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                            resolvedArtistsMap[name] = matched
                        }
                    }
                }
            }
        }
    }

    var pendingSelection by remember { mutableStateOf<Pair<String, String?>?>(null) }
    val panelShape = RoundedCornerShape(26.dp)

    ConceptAnimatedOverlaySheet(
        onDismiss = {
            val chosen = pendingSelection
            pendingSelection = null
            if (chosen != null) {
                onSelectArtist(chosen.first, chosen.second)
            } else {
                onDismiss()
            }
        },
        isLandscape = true,
        scrimAlpha = 0.54f,
        zIndex = 95f
    ) {
        Box(
            modifier = Modifier
                .padding(horizontal = 24.dp, vertical = 18.dp)
                .widthIn(max = 380.dp)
                .fillMaxWidth(0.90f)
                .wrapContentHeight()
                .heightIn(max = 480.dp)
                .shadow(elevation = 28.dp, shape = panelShape)
                .clip(panelShape)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(panelTopColor, panelMidColor, panelBottomColor)
                    )
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        ) {
            CompositionLocalProvider(LocalContentColor provides textPrimary) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // 顶部标题栏
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(11.dp))
                                    .background(if (isPlayerStyle) roles.secondaryContainer else ConceptPrimary.copy(alpha = 0.14f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PersonSearch,
                                    contentDescription = null,
                                    tint = if (isPlayerStyle) roles.onSecondaryContainer else ConceptPrimary,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                            Column {
                                Text(
                                    text = "选择要查看的歌手",
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontWeight = FontWeight.ExtraBold,
                                        color = textPrimary,
                                        fontSize = 16.5.sp
                                    )
                                )
                                Text(
                                    text = "《${song.title}》共 ${artistNames.size} 位创作者",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = textSecondary,
                                        fontSize = 11.5.sp
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        IconButton(
                            onClick = requestDismiss,
                            modifier = Modifier.size(30.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "关闭",
                                tint = textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    // 歌手卡片列表
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 340.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        itemsIndexed(
                            items = artistNames,
                            key = { idx, name -> "artist_pick_${idx}_$name" }
                        ) { index, artistName ->
                            val resolved = resolvedArtistsMap[artistName]
                            val avatarUrl = resolved?.avatarUrl.orEmpty()
                            val directFirstId = if (index == 0) song.artistId.trim().takeIf { it.isNotBlank() && it != "0" } else null
                            val resolvedId = resolved?.id?.takeIf { it.isNotBlank() && it != "0" } ?: directFirstId

                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = itemCardBg,
                                contentColor = textPrimary,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .softCardClickable(
                                        shape = RoundedCornerShape(16.dp),
                                        onClick = {
                                            pendingSelection = artistName to resolvedId
                                            requestDismiss()
                                        }
                                    )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (isPlayerStyle) roles.secondaryContainer else activeHighlight.copy(alpha = 0.14f)
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (avatarUrl.isNotBlank()) {
                                            AsyncImage(
                                                model = rememberOptimizedAsyncImageModel(rawUrl = avatarUrl, sizePx = 132, targetCdnSize = "150"),
                                                contentDescription = artistName,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        } else {
                                            Text(
                                                text = artistName.take(1).uppercase(),
                                                color = if (isPlayerStyle) roles.onSecondaryContainer else activeHighlight,
                                                fontWeight = FontWeight.ExtraBold,
                                                fontSize = 16.sp
                                            )
                                        }
                                    }

                                    Spacer(modifier = Modifier.width(13.dp))

                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = artistName,
                                            style = MaterialTheme.typography.bodyLarge.copy(
                                                fontWeight = FontWeight.ExtraBold,
                                                color = textPrimary,
                                                fontSize = 15.sp
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = if (resolved != null && resolved.songCount > 0) {
                                                "${resolved.songCount} 首单曲 · 点击前往歌手主页"
                                            } else {
                                                "点击前往歌手主页"
                                            },
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                color = textSecondary,
                                                fontSize = 11.5.sp
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = activeHighlight.copy(alpha = 0.14f)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                        ) {
                                            Text(
                                                text = "主页",
                                                color = activeHighlight,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Icon(
                                                imageVector = Icons.Rounded.ChevronRight,
                                                contentDescription = null,
                                                tint = activeHighlight,
                                                modifier = Modifier.size(14.dp)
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
    }
}
