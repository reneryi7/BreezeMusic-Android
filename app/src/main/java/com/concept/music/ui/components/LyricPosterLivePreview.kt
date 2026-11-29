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

@Composable
internal fun PosterLivePreviewCard(
    song: Song,
    selectedLines: List<LyricLine>,
    template: PosterTemplateStyle,
    includeTranslation: Boolean,
    centerAlign: Boolean,
    showWaveform: Boolean,
    dateStr: String,
    modifier: Modifier = Modifier
) {
    val bgBrush = Brush.linearGradient(colors = template.bgColors.map { Color(it) })
    val cardColor = Color(template.cardColor)
    val textPrimary = Color(template.primaryTextColor)
    val textSecondary = Color(template.secondaryTextColor)
    val accent = Color(template.accentColor)
    val align = if (centerAlign) Alignment.CenterHorizontally else Alignment.Start
    val textAlign = if (centerAlign) TextAlign.Center else TextAlign.Start
    val cleanAlbum = remember(song.album) { sanitizeAlbumName(song.album) }
    val highResCoverUrl = remember(song.coverUrl) { upgradePosterCoverUrl(song.coverUrl) }
    val titlePreviewSize = remember(song.title) {
        when {
            song.title.length > 26 -> 12.5.sp
            song.title.length > 18 -> 13.5.sp
            else -> 15.sp
        }
    }

    Box(
        modifier = modifier
            .shadow(22.dp, RoundedCornerShape(24.dp))
            .clip(RoundedCornerShape(24.dp))
            .background(bgBrush)
            .padding(12.dp),
        contentAlignment = Alignment.Center
    ) {
        when (template) {
            // =====================================================================
            // 模板 1：黑胶典藏 (VINYL_ARCHIVE) — 探出式黑胶唱盘 + 鎏金录音室铭牌 + 金色左引线
            // =====================================================================
            PosterTemplateStyle.VINYL_ARCHIVE -> {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = cardColor,
                    modifier = Modifier
                        .fillMaxSize()
                        .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        // 顶部：左侧正方形封套 + 右侧半露出黑胶沟槽圆盘 + 曲目主信息
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(96.dp)
                                    .height(66.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                // 右侧探出的仿真黑胶盘
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterEnd)
                                        .size(62.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF0A0D14))
                                        .border(1.5.dp, accent.copy(alpha = 0.55f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(44.dp)
                                            .border(0.8.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(20.dp)
                                            .clip(CircleShape)
                                            .background(accent)
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(5.dp)
                                            .clip(CircleShape)
                                            .background(Color(0xFF0A0D14))
                                    )
                                }
                                // 左侧专辑封套压在黑胶盘之上
                                Box(
                                    modifier = Modifier
                                        .size(64.dp)
                                        .shadow(8.dp, RoundedCornerShape(10.dp))
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(0xFF1E293B))
                                        .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(10.dp))
                                ) {
                                    PosterCoverImage(coverUrl = highResCoverUrl, fallbackTitle = song.title, accent = accent)
                                }
                            }

                            Spacer(modifier = Modifier.width(12.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = accent.copy(alpha = 0.18f)
                                ) {
                                    Text(
                                        text = "MASTER VINYL · 45 RPM",
                                        color = accent,
                                        fontSize = 8.5.sp,
                                        fontWeight = FontWeight.Black,
                                        letterSpacing = 0.8.sp,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = song.title,
                                    color = textPrimary,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = titlePreviewSize,
                                    lineHeight = (titlePreviewSize.value * 1.18f).sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = formatPosterArtistAlbumSubtitle(song.artist, cleanAlbum),
                                    color = textSecondary,
                                    fontSize = 10.5.sp,
                                    lineHeight = 13.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        // 鎏金刻度分割线
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(1.dp)
                                    .background(accent.copy(alpha = 0.35f))
                            )
                            Text(
                                text = " ✦ SIDE A · $dateStr ✦ ",
                                color = accent,
                                fontSize = 8.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(1.dp)
                                    .background(accent.copy(alpha = 0.35f))
                            )
                        }

                        // 中部：带左侧鎏金竖向引线的歌词区
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (!centerAlign) {
                                Box(
                                    modifier = Modifier
                                        .width(3.dp)
                                        .fillMaxHeight(0.76f)
                                        .clip(CircleShape)
                                        .background(
                                            Brush.verticalGradient(
                                                listOf(accent, accent.copy(alpha = 0.15f))
                                            )
                                        )
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                            }
                            PosterLyricsBlock(
                                selectedLines = selectedLines,
                                includeTranslation = includeTranslation,
                                textPrimary = textPrimary,
                                textSecondary = textSecondary,
                                align = align,
                                textAlign = textAlign,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        // 底部：黑胶矩阵编号与声波条码
                        PosterFooterBar(
                            leftText = "CAT. NO. BM-${song.id.take(6).uppercase()} · HIGH FIDELITY",
                            accent = accent,
                            showWaveform = showWaveform
                        )
                    }
                }
            }

            // =====================================================================
            // 模板 2：先锋画报 (EDITORIAL_MAGAZINE) — 全画幅封面背景 + 杂志刊头 + 巨型引号
            // =====================================================================
            PosterTemplateStyle.EDITORIAL_MAGAZINE -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(20.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(20.dp))
                ) {
                    // 全画幅背景封面 + 戏剧性暗调渐变遮罩
                    if (highResCoverUrl.isNotBlank()) {
                        AsyncImage(
                            model = highResCoverUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            filterQuality = FilterQuality.High,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        Color(0xB80E0816),
                                        Color(0xD8140C20),
                                        Color(0xF50B0612)
                                    )
                                )
                            )
                    )

                    // 背景巨型装饰引号
                    Text(
                        text = "“",
                        color = accent.copy(alpha = 0.22f),
                        fontSize = 110.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Serif,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(start = 14.dp, top = 36.dp)
                    )

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 18.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        // 杂志大刊头 (Masthead)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Column {
                                Text(
                                    text = "CONCEPT PICTORIAL",
                                    color = Color.White,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Black,
                                    letterSpacing = 1.8.sp
                                )
                                Text(
                                    text = "MUSIC & LYRIC EDITORIAL // $dateStr",
                                    color = Color.White.copy(alpha = 0.65f),
                                    fontSize = 8.5.sp,
                                    letterSpacing = 0.6.sp
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = accent
                            ) {
                                Text(
                                    text = "ISSUE #10",
                                    color = Color.White,
                                    fontSize = 9.sp,
                                    fontWeight = FontWeight.Black,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                )
                            }
                        }

                        // 中部：先锋大字报歌词
                        PosterLyricsBlock(
                            selectedLines = selectedLines,
                            includeTranslation = includeTranslation,
                            textPrimary = textPrimary,
                            textSecondary = textSecondary,
                            align = align,
                            textAlign = textAlign,
                            fontSizeBoost = 1.5f,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(vertical = 6.dp)
                        )

                        // 底部：杂志社论署名卡片 + 封面小缩略图
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = Color.White.copy(alpha = 0.10f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(0.6.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(14.dp))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(accent.copy(alpha = 0.25f))
                                    ) {
                                        PosterCoverImage(coverUrl = highResCoverUrl, fallbackTitle = song.title, accent = accent)
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = song.title,
                                            color = Color.White,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            lineHeight = 15.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = if (cleanAlbum.isNotBlank()) {
                                                "BY ${song.artist.uppercase()} · 《$cleanAlbum》"
                                            } else {
                                                "BY ${song.artist.uppercase()}"
                                            },
                                            color = accent,
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                if (showWaveform) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    PosterWaveformBars(accent = accent)
                                }
                            }
                        }
                    }
                }
            }

            // =====================================================================
            // 模板 3：东方雅韵 (MINIMAL_GALLERY) — 宣纸双线框 + 水墨圆相 + 宋刻衬线 + 朱砂印章
            // =====================================================================
            PosterTemplateStyle.MINIMAL_GALLERY -> {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = cardColor,
                    modifier = Modifier
                        .fillMaxSize()
                        .border(2.dp, Color(0xFF44403C), RoundedCornerShape(16.dp))
                        .padding(5.dp)
                        .border(0.8.dp, Color(0xFFA8A29E), RoundedCornerShape(12.dp))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 18.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        // 顶部：东方美学圆相封面 + 意境引题
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 10.dp)
                            ) {
                                Text(
                                    text = "「 岁 月 留 声 · 词 境 」",
                                    color = textSecondary,
                                    fontSize = 9.5.sp,
                                    fontFamily = FontFamily.Serif,
                                    letterSpacing = 1.2.sp
                                )
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = song.title,
                                    color = textPrimary,
                                    fontSize = titlePreviewSize,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Serif,
                                    lineHeight = (titlePreviewSize.value * 1.18f).sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = formatPosterArtistAlbumSubtitle(song.artist, cleanAlbum),
                                    color = textSecondary,
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Serif,
                                    lineHeight = 13.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            // 圆相水墨边框封面
                            Box(
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(CircleShape)
                                    .border(1.5.dp, Color(0xFF292524), CircleShape)
                                    .padding(3.dp)
                                    .clip(CircleShape)
                            ) {
                                PosterCoverImage(coverUrl = highResCoverUrl, fallbackTitle = song.title, accent = accent)
                            }
                        }

                        // 水墨细线
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(0.8.dp)
                                .background(Color(0xFFD6D3D1))
                        )

                        // 中部：衬线体诗意歌词排版
                        PosterLyricsBlock(
                            selectedLines = selectedLines,
                            includeTranslation = includeTranslation,
                            textPrimary = textPrimary,
                            textSecondary = textSecondary,
                            align = align,
                            textAlign = textAlign,
                            useSerif = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(vertical = 6.dp)
                        )

                        // 底部：朱砂红印章「微风」+ 宣纸题跋
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                // 朱砂方印
                                Box(
                                    modifier = Modifier
                                        .size(22.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(accent)
                                        .border(1.dp, Color(0xFFF6F2E9), RoundedCornerShape(3.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "微风",
                                        color = Color.White,
                                        fontSize = 8.5.sp,
                                        fontWeight = FontWeight.Black,
                                        fontFamily = FontFamily.Serif
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "$dateStr · 酷狗概念版典藏",
                                    color = textSecondary,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Serif
                                )
                            }

                            if (showWaveform) {
                                PosterWaveformBars(accent = accent)
                            }
                        }
                    }
                }
            }

            // =====================================================================
            // 模板 4：复古拍立得 (RETRO_POLAROID) — 经典相纸宽下巴 + 橙色胶片日期戳
            // =====================================================================
            PosterTemplateStyle.RETRO_POLAROID -> {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = cardColor,
                    modifier = Modifier
                        .fillMaxSize()
                        .shadow(16.dp, RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        // 上半部：拍立得胶片显影窗（带复古暗角与右下角橙黄胶片日期戳）
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(0.46f)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xFF181512))
                                .border(1.dp, Color(0xFFD6CFC2), RoundedCornerShape(6.dp))
                        ) {
                            PosterCoverImage(coverUrl = highResCoverUrl, fallbackTitle = song.title, accent = accent)
                            // 胶片暗角遮罩
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(
                                                Color.Transparent,
                                                Color.Black.copy(alpha = 0.56f)
                                            )
                                        )
                                    )
                            )
                            // 左下角曲目胶片字幕
                            Column(
                                modifier = Modifier
                                    .align(Alignment.BottomStart)
                                    .padding(start = 10.dp, end = 86.dp, bottom = 10.dp)
                            ) {
                                Text(
                                    text = song.title,
                                    color = Color.White,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    lineHeight = 16.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = formatPosterArtistAlbumSubtitle(song.artist, cleanAlbum),
                                    color = Color.White.copy(alpha = 0.86f),
                                    fontSize = 10.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            // 右下角经典胶片相机橙色 LED 日期印记
                            Text(
                                text = "'${dateStr.takeLast(8).replace(".", " ")}",
                                color = Color(0xFFFF8A2B),
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(10.dp)
                            )
                        }

                        // 下半部：拍立得宽幅相纸留白手写感金句区
                        PosterLyricsBlock(
                            selectedLines = selectedLines,
                            includeTranslation = includeTranslation,
                            textPrimary = textPrimary,
                            textSecondary = textSecondary,
                            align = align,
                            textAlign = textAlign,
                            italicStyle = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(0.44f)
                                .padding(vertical = 4.dp)
                        )

                        // 底部：胶片编码与手写风签名栏
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (cleanAlbum.isNotBlank()) {
                                    "INSTANT FILM · 《$cleanAlbum》 · ${song.artist}"
                                } else {
                                    "INSTANT FILM · ${song.title} — ${song.artist}"
                                },
                                color = textSecondary,
                                fontSize = 9.5.sp,
                                fontStyle = FontStyle.Italic,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (showWaveform) {
                                Spacer(modifier = Modifier.width(6.dp))
                                PosterWaveformBars(accent = accent)
                            }
                        }
                    }
                }
            }

            // =====================================================================
            // 模板 5：赛博流光 (AURORA_GLASS) — 霓虹机能四角框 + 首句荧光胶囊 + 播放时间轴
            // =====================================================================
            PosterTemplateStyle.AURORA_GLASS -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(20.dp))
                        .background(cardColor)
                        .border(
                            width = 1.2.dp,
                            brush = Brush.linearGradient(
                                listOf(accent, Color(0xFF3898FF), accent.copy(alpha = 0.3f))
                            ),
                            shape = RoundedCornerShape(20.dp)
                        )
                ) {
                    // 机能风四角 L 型准星装饰线
                    ComposeCanvas(modifier = Modifier.fillMaxSize().padding(10.dp)) {
                        val len = 18.dp.toPx()
                        val stroke = 2.dp.toPx()
                        val c = accent
                        drawLine(c, Offset(0f, 0f), Offset(len, 0f), stroke)
                        drawLine(c, Offset(0f, 0f), Offset(0f, len), stroke)
                        drawLine(c, Offset(size.width - len, 0f), Offset(size.width, 0f), stroke)
                        drawLine(c, Offset(size.width, 0f), Offset(size.width, len), stroke)
                        drawLine(c, Offset(0f, size.height - len), Offset(0f, size.height), stroke)
                        drawLine(c, Offset(0f, size.height), Offset(len, size.height), stroke)
                        drawLine(c, Offset(size.width - len, size.height), Offset(size.width, size.height), stroke)
                        drawLine(c, Offset(size.width, size.height - len), Offset(size.width, size.height), stroke)
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        // 顶部：赛博音频终端 HUD 栏
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(46.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .border(1.5.dp, accent, RoundedCornerShape(12.dp))
                                ) {
                                    PosterCoverImage(coverUrl = highResCoverUrl, fallbackTitle = song.title, accent = accent)
                                }
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = song.title,
                                        color = textPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Black,
                                        lineHeight = 16.5.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = formatPosterArtistAlbumSubtitle(
                                            artist = song.artist,
                                            albumName = cleanAlbum,
                                            fallbackTagWhenNoAlbum = "24-BIT HI-RES"
                                        ),
                                        color = accent,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = accent.copy(alpha = 0.16f),
                                modifier = Modifier.border(0.8.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
                            ) {
                                Text(
                                    text = "LIVE",
                                    color = accent,
                                    fontSize = 9.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Black,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }

                        // 中部：首句带赛博霓虹高亮胶囊背景
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .padding(vertical = 6.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = align
                        ) {
                            if (selectedLines.isEmpty()) {
                                Text("请在下方勾选 1~6 句歌词", color = textSecondary, fontSize = 13.sp)
                            } else {
                                selectedLines.take(6).forEachIndexed { idx, ln ->
                                    val isHighlight = idx == 0
                                    Column(
                                        horizontalAlignment = align,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 2.5.dp)
                                            .then(
                                                if (isHighlight) {
                                                    Modifier
                                                        .clip(RoundedCornerShape(8.dp))
                                                        .background(accent.copy(alpha = 0.16f))
                                                        .border(0.8.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                                                        .padding(horizontal = 8.dp, vertical = 5.dp)
                                                } else Modifier
                                            )
                                    ) {
                                        Text(
                                            text = ln.text,
                                            color = if (isHighlight) accent else textPrimary,
                                            fontWeight = FontWeight.ExtraBold,
                                            fontSize = if (selectedLines.size <= 2) 16.sp else 13.5.sp,
                                            lineHeight = 19.sp,
                                            textAlign = textAlign,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (includeTranslation && !ln.translation.isNullOrBlank()) {
                                            Text(
                                                text = ln.translation,
                                                color = textSecondary.copy(alpha = 0.85f),
                                                fontSize = 10.5.sp,
                                                textAlign = textAlign,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // 底部：模拟播放器进度条 + 频谱脉冲
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "01:28",
                                    color = accent,
                                    fontSize = 9.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(3.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = 0.16f))
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(0.62f)
                                            .fillMaxHeight()
                                            .background(accent)
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = dateStr,
                                    color = textSecondary.copy(alpha = 0.75f),
                                    fontSize = 9.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                                if (showWaveform) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    PosterWaveformBars(accent = accent)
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
private fun PosterCoverImage(
    coverUrl: String,
    fallbackTitle: String,
    accent: Color
) {
    if (coverUrl.isNotBlank()) {
        AsyncImage(
            model = coverUrl,
            contentDescription = fallbackTitle,
            contentScale = ContentScale.Crop,
            filterQuality = FilterQuality.High,
            modifier = Modifier.fillMaxSize()
        )
    } else {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Album, contentDescription = null, tint = accent)
        }
    }
}

@Composable
private fun PosterLyricsBlock(
    selectedLines: List<LyricLine>,
    includeTranslation: Boolean,
    textPrimary: Color,
    textSecondary: Color,
    align: Alignment.Horizontal,
    textAlign: TextAlign,
    useSerif: Boolean = false,
    italicStyle: Boolean = false,
    fontSizeBoost: Float = 0f,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = align
    ) {
        if (selectedLines.isEmpty()) {
            Text(
                text = "请在下方列表勾选 1~6 句心仪歌词",
                color = textSecondary,
                fontSize = 13.sp
            )
        } else {
            val baseSize = (if (selectedLines.size <= 2) 16.5f else if (selectedLines.size <= 4) 14.5f else 13f) + fontSizeBoost
            selectedLines.take(6).forEach { ln ->
                Column(
                    horizontalAlignment = align,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.5.dp)
                ) {
                    Text(
                        text = ln.text,
                        color = textPrimary,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = if (useSerif) FontFamily.Serif else FontFamily.Default,
                        fontStyle = if (italicStyle) FontStyle.Italic else FontStyle.Normal,
                        fontSize = baseSize.sp,
                        lineHeight = (baseSize * 1.32f).sp,
                        textAlign = textAlign,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (includeTranslation && !ln.translation.isNullOrBlank()) {
                        Text(
                            text = ln.translation,
                            color = textSecondary,
                            fontFamily = if (useSerif) FontFamily.Serif else FontFamily.Default,
                            fontSize = 10.5.sp,
                            lineHeight = 14.sp,
                            textAlign = textAlign,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PosterFooterBar(
    leftText: String,
    accent: Color,
    showWaveform: Boolean
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = leftText,
            color = accent,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (showWaveform) {
            PosterWaveformBars(accent = accent)
        }
    }
}

@Composable
private fun PosterWaveformBars(accent: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        val heights = listOf(6, 12, 8, 15, 10, 14, 7, 13, 9, 5)
        heights.forEach { h ->
            Box(
                modifier = Modifier
                    .width(2.dp)
                    .height(h.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.8f))
            )
        }
    }
}
