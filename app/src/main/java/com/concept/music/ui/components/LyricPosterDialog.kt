package com.concept.music.ui.components

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.LyricLine
import com.concept.music.data.model.Song
import com.concept.music.data.vip.VipManager
import com.concept.music.ui.theme.ConceptAnimatedOverlaySheet
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import kotlin.math.max

/**
 * 深度重构：「高定歌词海报工坊 (Lyrics Poster Studio)」
 * 1. 黑胶典藏 (VINYL_ARCHIVE)：暗调录音室 + 大尺寸探出式同心纹黑胶唱盘 + 鎏金转速铭牌 + 左侧金句引线
 * 2. 先锋画报 (EDITORIAL_MAGAZINE)：全画幅沉浸封面背景 + 时尚杂志大刊头 + 巨型半透明引号 + 杂志社论排版
 * 3. 东方雅韵 (MINIMAL_GALLERY)：温润宣纸底纹 + 古典外粗内细双线画框 + 圆相封面 + 衬线宋刻体 + 朱砂方印「微风」
 * 4. 复古拍立得 (RETRO_POLAROID)：经典宽下巴相纸 + 大画幅方形取景窗 + 胶片橙色日期戳 ('26 10 27) + 手写感签注
 * 5. 赛博流光 (AURORA_GLASS)：未来感霓虹终端 + 四角机能取景框 + 首句荧光高亮胶囊 + 模拟播放时间轴进度条
 *
 * 超清无损优化：
 * - 导出分辨率升级至 2160 × 3120（2K+ 超采样无损 PNG，支持多行长歌词动态延展高度，拒绝模糊与挤压）；
 * - 封面图自动升级为 1000px+ 高清原图源并开启双线性抗锯齿采样；
 * - 彻底移除所有硬编码 `.take(N)` 截断，改用像素宽度自适应字号缩放与多行智能折行算法，确保歌名、歌手、专辑名与底栏铭牌完整呈现；
 * - 自动从缓存与酷狗接口解析真实专辑名称，仅当歌曲确无所属专辑时才隐藏专辑书名号。
 */
enum class PosterTemplateStyle(
    val label: String,
    val subtitle: String,
    val tag: String,
    val bgColors: IntArray,
    val cardColor: Int,
    val primaryTextColor: Int,
    val secondaryTextColor: Int,
    val accentColor: Int
) {
    VINYL_ARCHIVE(
        label = "黑胶典藏",
        subtitle = "唱盘探出·录音室鎏金",
        tag = "SIDE A · 45 RPM",
        bgColors = intArrayOf(0xFF070A12.toInt(), 0xFF121C2D.toInt(), 0xFF090D16.toInt()),
        cardColor = 0xF2101726.toInt(),
        primaryTextColor = 0xFFF8FAFC.toInt(),
        secondaryTextColor = 0xFF94A3B8.toInt(),
        accentColor = 0xFFE5A93B.toInt()
    ),
    EDITORIAL_MAGAZINE(
        label = "先锋画报",
        subtitle = "全画幅封面·杂志大刊头",
        tag = "CONCEPT // ISSUE",
        bgColors = intArrayOf(0xFF180E24.toInt(), 0xFF2D163E.toInt(), 0xFF0D0814.toInt()),
        cardColor = 0xEA161022.toInt(),
        primaryTextColor = 0xFFFFFFFF.toInt(),
        secondaryTextColor = 0xFFE2E8F0.toInt(),
        accentColor = 0xFFFF4D8D.toInt()
    ),
    MINIMAL_GALLERY(
        label = "东方雅韵",
        subtitle = "宣纸双线框·朱砂红印",
        tag = "BREEZE GALLERY",
        bgColors = intArrayOf(0xFFE8E2D5.toInt(), 0xFFDED6C6.toInt(), 0xFFECE7DC.toInt()),
        cardColor = 0xFFF6F2E9.toInt(),
        primaryTextColor = 0xFF1C1917.toInt(),
        secondaryTextColor = 0xFF57534E.toInt(),
        accentColor = 0xFFC83E31.toInt()
    ),
    RETRO_POLAROID(
        label = "复古拍立得",
        subtitle = "胶片取景窗·宽幅相纸",
        tag = "INSTANT FILM 400",
        bgColors = intArrayOf(0xFF1A1614.toInt(), 0xFF2B231E.toInt(), 0xFF14110F.toInt()),
        cardColor = 0xFFFAF6EE.toInt(),
        primaryTextColor = 0xFF1F1C18.toInt(),
        secondaryTextColor = 0xFF6B635B.toInt(),
        accentColor = 0xFFE06D1A.toInt()
    ),
    AURORA_GLASS(
        label = "赛博流光",
        subtitle = "霓虹机能框·音轨时间轴",
        tag = "CYBER AUDIO // 24BIT",
        bgColors = intArrayOf(0xFF040D14.toInt(), 0xFF0A2233.toInt(), 0xFF091326.toInt()),
        cardColor = 0xE60B1926.toInt(),
        primaryTextColor = 0xFFF0FDFA.toInt(),
        secondaryTextColor = 0xFF99F6E4.toInt(),
        accentColor = 0xFF00F5D4.toInt()
    )
}

internal const val POSTER_EXPORT_SCALE = 2f

internal const val POSTER_BASE_LOGICAL_WIDTH = 1080

internal const val POSTER_BASE_LOGICAL_HEIGHT = 1560

private val KUGOU_THUMB_SIZE_REGEX = Regex("""/(100|120|150|200|240|300|400|480)/""")

/**
 * 将酷狗缩略图 URL 升级为高分辨率大图 URL（1000x1000），保障 2K 海报导出时封面纤毫毕现。
 */
internal fun upgradePosterCoverUrl(rawUrl: String): String {
    val trimmed = rawUrl.trim()
    if (trimmed.isEmpty()) return ""
    var upgraded = trimmed.replace("{size}", "1000")
    if (KUGOU_THUMB_SIZE_REGEX.containsMatchIn(upgraded)) {
        upgraded = KUGOU_THUMB_SIZE_REGEX.replace(upgraded, "/1000/")
    }
    return upgraded
}

/**
 * 提取真实有效的专辑名（过滤 "未知专辑" 等占位词）。
 */
internal fun sanitizeAlbumName(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.equals("未知专辑", ignoreCase = true) ||
        trimmed.equals("单曲", ignoreCase = true) ||
        trimmed.equals("单曲发行", ignoreCase = true) ||
        trimmed == "0"
    ) {
        return ""
    }
    return trimmed
}

internal fun resolveCleanPosterAlbumName(song: Song, resolvedAlbumOverride: String = ""): String {
    val candidates = listOf(
        resolvedAlbumOverride,
        song.album,
        runCatching { VipManager.music.peekCachedAlbumName(song) }.getOrDefault("")
    )
    for (raw in candidates) {
        val cleaned = sanitizeAlbumName(raw)
        if (cleaned.isNotBlank()) return cleaned
    }
    return ""
}

/**
 * 构建「歌手 · 《专辑》」副标题文本：若歌曲确实无专辑，则只展示歌手或回退标签，绝不伪造或截断。
 */
internal fun formatPosterArtistAlbumSubtitle(
    artist: String,
    albumName: String,
    fallbackTagWhenNoAlbum: String = ""
): String {
    val safeArtist = artist.trim().ifBlank { "未知歌手" }
    val cleanAlbum = sanitizeAlbumName(albumName)
    return when {
        cleanAlbum.isNotBlank() -> "$safeArtist · 《$cleanAlbum》"
        fallbackTagWhenNoAlbum.isNotBlank() -> "$safeArtist · $fallbackTagWhenNoAlbum"
        else -> safeArtist
    }
}

@Composable
fun LyricPosterDialog(
    song: Song,
    lyricData: LyricData,
    currentLyricIndex: Int,
    onDismiss: () -> Unit
) {
    LyricPosterDialog(
        song = song,
        lines = lyricData.lines,
        currentIndex = currentLyricIndex,
        onDismiss = onDismiss
    )
}

@Composable
fun LyricPosterDialog(
    song: Song,
    lines: List<LyricLine>,
    currentIndex: Int,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // 自动解析真实专辑名（如果当前 Song 对象上 album 为空）
    var resolvedAlbumName by remember(song.id, song.hash, song.albumId, song.album) {
        mutableStateOf(resolveCleanPosterAlbumName(song))
    }
    LaunchedEffect(song.id, song.hash, song.albumId, song.album) {
        if (resolvedAlbumName.isBlank()) {
            val meta = withContext(Dispatchers.IO) {
                runCatching { VipManager.music.resolveSongAlbumMeta(song) }.getOrNull()
            }
            val fetchedName = sanitizeAlbumName(meta?.first.orEmpty())
            if (fetchedName.isNotBlank()) {
                resolvedAlbumName = fetchedName
            }
        }
    }

    val effectiveSong = remember(song, resolvedAlbumName) {
        if (resolvedAlbumName.isNotBlank() && song.album != resolvedAlbumName) {
            song.copy(album = resolvedAlbumName)
        } else {
            song
        }
    }

    val initialSelected = remember(lines, currentIndex) {
        if (lines.isEmpty()) emptySet()
        else {
            val idx = currentIndex.coerceIn(0, lines.lastIndex)
            setOfNotNull(
                idx,
                (idx + 1).takeIf { it in lines.indices },
                (idx + 2).takeIf { it in lines.indices }
            )
        }
    }
    var selectedIndices by remember { mutableStateOf(initialSelected) }
    var template by remember { mutableStateOf(PosterTemplateStyle.VINYL_ARCHIVE) }
    var includeTranslation by remember { mutableStateOf(true) }
    var centerAlign by remember { mutableStateOf(false) }
    var showWaveformCode by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }

    val selectedLines = remember(selectedIndices, lines) {
        selectedIndices.sorted().mapNotNull { lines.getOrNull(it) }
    }

    val dateStr = remember {
        runCatching { LocalDate.now().toString().replace("-", ".") }.getOrDefault("2026.10.27")
    }

    val adaptiveInfo = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current
    val isTabletPoster = adaptiveInfo.isLargeScreenDevice
    val isTabletLandscapePoster = isTabletPoster && adaptiveInfo.isLandscapeWindow

    ConceptAnimatedOverlaySheet(
        onDismiss = onDismiss,
        isLandscape = true,
        scrimAlpha = if (isTabletPoster) 0.62f else 0.72f,
        contentAlignment = Alignment.Center,
        zIndex = 96f
    ) {
        val closeStudio = requestDismiss
        val windowModifier = if (isTabletLandscapePoster) {
            Modifier
                .padding(horizontal = 24.dp, vertical = 18.dp)
                .widthIn(max = 820.dp)
                .fillMaxWidth(0.86f)
                .heightIn(max = 560.dp)
                .fillMaxHeight(0.84f)
                .clip(RoundedCornerShape(28.dp))
                .background(Color(0xFA090E18))
                .border(0.8.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(28.dp))
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        } else if (isTabletPoster) {
            Modifier
                .padding(horizontal = 24.dp, vertical = 24.dp)
                .widthIn(max = 530.dp)
                .fillMaxWidth(0.88f)
                .heightIn(max = 720.dp)
                .fillMaxHeight(0.82f)
                .clip(RoundedCornerShape(28.dp))
                .background(Color(0xFA090E18))
                .border(0.8.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(28.dp))
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                )
        } else {
            Modifier
                .fillMaxSize()
                .background(Color(0xF5070A10))
                .statusBarsPadding()
                .navigationBarsPadding()
        }

        Box(modifier = windowModifier) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(
                        horizontal = if (isTabletPoster) 22.dp else 16.dp,
                        vertical = if (isTabletPoster) 16.dp else 8.dp
                    )
            ) {
                // 1. 顶部工作台标题栏（左标题自适应留白 + 右侧紧凑等高双胶囊操作按钮）
                val actionButtonsEnabled = selectedLines.isNotEmpty() && !saving
                val primaryBtnTextColor = if (template == PosterTemplateStyle.AURORA_GLASS || template == PosterTemplateStyle.VINYL_ARCHIVE) {
                    Color(0xFF0A0F18)
                } else {
                    Color.White
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp)
                    ) {
                        Surface(
                            shape = CircleShape,
                            color = Color.White.copy(alpha = 0.08f),
                            modifier = Modifier
                                .size(34.dp)
                                .softClickable(onClick = closeStudio)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "关闭",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "歌词海报",
                            color = Color.White,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = RoundedCornerShape(11.dp),
                            color = Color.White.copy(alpha = if (actionButtonsEnabled) 0.11f else 0.05f),
                            modifier = Modifier
                                .height(34.dp)
                                .softCardClickable(
                                    enabled = actionButtonsEnabled,
                                    shape = RoundedCornerShape(11.dp)
                                ) {
                                    if (selectedLines.isEmpty() || saving) return@softCardClickable
                                    if (!com.concept.music.service.AppPermissionManager.isPermissionEnabled(
                                            com.concept.music.service.AppPermissionType.STORAGE_EXPORT
                                        )
                                    ) {
                                        Toast.makeText(
                                            context,
                                            "已在权限管理中关闭「相册图片写入与导出」权限，请先在设置-权限管理中开启",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                        return@softCardClickable
                                    }
                                    saving = true
                                    scope.launch {
                                        val uri = withContext(Dispatchers.IO) {
                                            runCatching {
                                                renderAndSavePosterToGallery(
                                                    context = context,
                                                    song = effectiveSong,
                                                    lines = selectedLines,
                                                    template = template,
                                                    includeTranslation = includeTranslation,
                                                    centerAlign = centerAlign,
                                                    showWaveform = showWaveformCode,
                                                    dateStr = dateStr
                                                )
                                            }.getOrNull()
                                        }
                                        saving = false
                                        if (uri != null) {
                                            runCatching {
                                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                    type = "image/png"
                                                    putExtra(Intent.EXTRA_STREAM, uri)
                                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                }
                                                context.startActivity(Intent.createChooser(shareIntent, "分享歌词海报"))
                                            }
                                        } else {
                                            Toast.makeText(context, "生成分享海报失败", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Share,
                                    contentDescription = "分享",
                                    tint = Color.White.copy(alpha = if (actionButtonsEnabled) 0.95f else 0.4f),
                                    modifier = Modifier.size(14.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = "分享",
                                    color = Color.White.copy(alpha = if (actionButtonsEnabled) 0.95f else 0.4f),
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(11.dp),
                            color = Color(template.accentColor).copy(alpha = if (actionButtonsEnabled) 1f else 0.45f),
                            modifier = Modifier
                                .height(34.dp)
                                .softCardClickable(
                                    enabled = actionButtonsEnabled,
                                    shape = RoundedCornerShape(11.dp)
                                ) {
                                    if (selectedLines.isEmpty() || saving) return@softCardClickable
                                    if (!com.concept.music.service.AppPermissionManager.isPermissionEnabled(
                                            com.concept.music.service.AppPermissionType.STORAGE_EXPORT
                                        )
                                    ) {
                                        Toast.makeText(
                                            context,
                                            "已在权限管理中关闭「相册图片写入与导出」权限，请先在设置-权限管理中开启",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                        return@softCardClickable
                                    }
                                    saving = true
                                    scope.launch {
                                        val uri = withContext(Dispatchers.IO) {
                                            runCatching {
                                                renderAndSavePosterToGallery(
                                                    context = context,
                                                    song = effectiveSong,
                                                    lines = selectedLines,
                                                    template = template,
                                                    includeTranslation = includeTranslation,
                                                    centerAlign = centerAlign,
                                                    showWaveform = showWaveformCode,
                                                    dateStr = dateStr
                                                )
                                            }.getOrNull()
                                        }
                                        saving = false
                                        Toast.makeText(
                                            context,
                                            if (uri != null) "海报已保存至相册 (Pictures/ConceptMusic)" else "保存海报失败",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                        if (uri != null) closeStudio()
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 13.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Download,
                                    contentDescription = "保存海报",
                                    tint = primaryBtnTextColor,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(5.dp))
                                Text(
                                    text = if (saving) "渲染中..." else "保存海报",
                                    color = primaryBtnTextColor,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(if (isTabletPoster) 14.dp else 8.dp))

                val renderControlsAndLyricsPane: @Composable (Modifier) -> Unit = { paneMod ->
                    Column(modifier = paneMod) {
                // 3. 五大风格差异化模板选择器
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PosterTemplateStyle.entries.forEach { style ->
                        val isSelected = template == style
                        val accent = Color(style.accentColor)
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSelected) accent.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.06f),
                            modifier = Modifier
                                .border(
                                    width = if (isSelected) 1.3.dp else 0.5.dp,
                                    color = if (isSelected) accent else Color.White.copy(alpha = 0.12f),
                                    shape = RoundedCornerShape(14.dp)
                                )
                                .softCardClickable(shape = RoundedCornerShape(14.dp)) {
                                    template = style
                                }
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(accent)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = style.label,
                                        color = if (isSelected) Color.White else Color.White.copy(alpha = 0.82f),
                                        fontSize = 12.sp,
                                        fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.SemiBold
                                    )
                                }
                                Text(
                                    text = style.subtitle,
                                    color = if (isSelected) accent else Color.White.copy(alpha = 0.45f),
                                    fontSize = 9.5.sp,
                                    modifier = Modifier.padding(top = 1.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // 排版微调开关条
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "勾选歌词金句 (${selectedIndices.size}/6)",
                        color = Color.White.copy(alpha = 0.85f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PosterMiniToggleChip(
                            label = if (centerAlign) "居中对齐" else "居左对齐",
                            active = centerAlign,
                            onClick = { centerAlign = !centerAlign }
                        )
                        PosterMiniToggleChip(
                            label = "双语译文",
                            active = includeTranslation,
                            onClick = { includeTranslation = !includeTranslation }
                        )
                        PosterMiniToggleChip(
                            label = "声波印记",
                            active = showWaveformCode,
                            onClick = { showWaveformCode = !showWaveformCode }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                // 4. 歌词行多选列表
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color.White.copy(alpha = 0.05f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                ) {
                    if (lines.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("当前曲目暂无可选歌词", color = Color.White.copy(alpha = 0.5f), fontSize = 13.sp)
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(vertical = 6.dp, horizontal = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            itemsIndexed(lines) { idx, line ->
                                val checked = idx in selectedIndices
                                val accent = Color(template.accentColor)
                                Surface(
                                    shape = RoundedCornerShape(11.dp),
                                    color = if (checked) accent.copy(alpha = 0.16f) else Color.Transparent,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .softCardClickable(shape = RoundedCornerShape(11.dp)) {
                                            selectedIndices = if (checked) {
                                                selectedIndices - idx
                                            } else if (selectedIndices.size < 6) {
                                                selectedIndices + idx
                                            } else {
                                                Toast.makeText(context, "最多可勾选 6 句歌词", Toast.LENGTH_SHORT).show()
                                                selectedIndices
                                            }
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 7.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = if (checked) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                                            contentDescription = null,
                                            tint = if (checked) accent else Color.White.copy(alpha = 0.35f),
                                            modifier = Modifier.size(17.dp)
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = line.text,
                                                color = if (checked) Color.White else Color.White.copy(alpha = 0.78f),
                                                fontSize = 13.sp,
                                                fontWeight = if (checked) FontWeight.Bold else FontWeight.Normal,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (!line.translation.isNullOrBlank()) {
                                                Text(
                                                    text = line.translation,
                                                    color = Color.White.copy(alpha = 0.5f),
                                                    fontSize = 11.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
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

                if (isTabletLandscapePoster) {
                    // 平板横屏居中窗口：左侧 4:3 黄金比例实时海报画布 + 右侧模板与歌词勾选工作台
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(0.53f)
                                .fillMaxHeight(),
                            contentAlignment = Alignment.Center
                        ) {
                            PosterLivePreviewCard(
                                song = effectiveSong,
                                selectedLines = selectedLines,
                                template = template,
                                includeTranslation = includeTranslation,
                                centerAlign = centerAlign,
                                showWaveform = showWaveformCode,
                                dateStr = dateStr,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(4f / 3f, matchHeightConstraintsFirst = false)
                            )
                        }
                        renderControlsAndLyricsPane(
                            Modifier
                                .weight(0.47f)
                                .fillMaxHeight()
                        )
                    }
                } else if (isTabletPoster) {
                    // 平板竖屏居中窗口：上方 4:3 海报画布 + 下方模板与歌词勾选工作台
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        PosterLivePreviewCard(
                            song = effectiveSong,
                            selectedLines = selectedLines,
                            template = template,
                            includeTranslation = includeTranslation,
                            centerAlign = centerAlign,
                            showWaveform = showWaveformCode,
                            dateStr = dateStr,
                            modifier = Modifier
                                .fillMaxWidth(0.92f)
                                .aspectRatio(4f / 3f)
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    renderControlsAndLyricsPane(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                } else {
                    PosterLivePreviewCard(
                        song = effectiveSong,
                        selectedLines = selectedLines,
                        template = template,
                        includeTranslation = includeTranslation,
                        centerAlign = centerAlign,
                        showWaveform = showWaveformCode,
                        dateStr = dateStr,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(0.55f)
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    renderControlsAndLyricsPane(
                        Modifier
                            .fillMaxWidth()
                            .weight(0.45f)
                    )
                }
            }
        }
    }
}

@Composable
private fun PosterMiniToggleChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(9.dp),
        color = if (active) ConceptPrimary.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.08f),
        modifier = Modifier.softClickable(onClick = onClick)
    ) {
        Text(
            text = label,
            color = if (active) ConceptPrimary else Color.White.copy(alpha = 0.72f),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.5.dp)
        )
    }
}
