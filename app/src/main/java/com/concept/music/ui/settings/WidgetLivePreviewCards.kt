package com.concept.music.ui.settings

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.concept.music.ui.viewmodel.PlayMode
import com.concept.music.widget.BreezeWidgetConfig
import com.concept.music.widget.BreezeWidgetPalette
import com.concept.music.widget.BreezeWidgetPlaybackSnapshot
import com.concept.music.widget.BreezeWidgetRenderer
import com.concept.music.widget.BreezeWidgetSizeClass
import com.concept.music.widget.BreezeWidgetStyle
import com.concept.music.widget.WidgetLoadedArtwork
import com.concept.music.widget.renderRgb565SquareCover
import com.concept.music.widget.resolveQualityBadgeColorPair
import com.concept.music.widget.resolveWidgetBackgroundSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 小组件工坊 1:1 高保真实时模拟桌面预览舞台（Wave 5）：
 * - 精准还原方向 A「液态杂志」（2×2 全出血封面海报 + 4×2 同心圆角大方封 + 4×4 双语滚词 / 纯音乐自动居中大封面）
 *   与方向 C「轻盈水彩画廊」（宣纸云团 + 真实倾角明信片叠卡 + 4×4 大字引号衬线体诗意歌词）；
 * - 前景控钮全部采用原生矢量图标，与桌面 `VectorDrawable` 100% 视觉同源，拖动透明度滑块仅重绘单张背景 Bitmap。
 */
@Composable
internal fun WidgetLivePreviewStage(
    sizeClass: BreezeWidgetSizeClass,
    config: BreezeWidgetConfig,
    snapshot: BreezeWidgetPlaybackSnapshot,
    palette: BreezeWidgetPalette,
    artwork: WidgetLoadedArtwork,
    darkWallpaper: Boolean
) {
    val isEditorial = config.style == BreezeWidgetStyle.LIQUID_EDITORIAL

    val renderedBg by produceState<Bitmap?>(
        initialValue = null,
        sizeClass, config.style, palette, artwork.primaryCover, config.sanitizedBackgroundAlpha
    ) {
        value = withContext(Dispatchers.Default) {
            val bgSpec = resolveWidgetBackgroundSpec(sizeClass)
            BreezeWidgetRenderer.renderCardBackground(
                widthPx = bgSpec.widthPx,
                heightPx = bgSpec.heightPx,
                cornerRadiusPx = bgSpec.cornerRadiusPx,
                style = config.style,
                palette = palette,
                coverBitmap = artwork.primaryCover,
                backgroundAlpha = config.sanitizedBackgroundAlpha,
                isStage4x4 = sizeClass == BreezeWidgetSizeClass.STAGE_4X4,
                clipToSystemOutline = false
            )
        }
    }

    val renderedArt by produceState<Bitmap?>(
        initialValue = null,
        sizeClass, config.style, snapshot.isPlaying, palette, artwork.primaryCover, artwork.nextCover1, artwork.nextCover2
    ) {
        value = withContext(Dispatchers.Default) {
            if (isEditorial) {
                BreezeWidgetRenderer.renderRgb565SquareCover(256, artwork.primaryCover, palette)
            } else {
                BreezeWidgetRenderer.renderArtworkStage(
                    sizeClass = sizeClass,
                    style = BreezeWidgetStyle.WATERCOLOR_GALLERY,
                    primaryCover = artwork.primaryCover,
                    nextCover1 = artwork.nextCover1,
                    nextCover2 = artwork.nextCover2,
                    palette = palette,
                    isPlaying = snapshot.isPlaying
                )
            }
        }
    }

    val wallpaperBrush = remember(darkWallpaper) {
        if (darkWallpaper) {
            Brush.linearGradient(
                listOf(Color(0xFF0A1426), Color(0xFF1A2542), Color(0xFF16132E), Color(0xFF0F2138))
            )
        } else {
            Brush.linearGradient(
                listOf(Color(0xFFD5E9FF), Color(0xFFE7DEFF), Color(0xFFD9F5F2), Color(0xFFFFE7DD))
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(wallpaperBrush)
            .padding(horizontal = 14.dp, vertical = 18.dp),
        contentAlignment = Alignment.Center
    ) {
        val bg = renderedBg
        val art = renderedArt
        if (bg == null || art == null) {
            Box(modifier = Modifier.height(132.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
            }
        } else {
            when (sizeClass) {
                BreezeWidgetSizeClass.CAPSULE_4X1 -> PreviewCapsuleV2(bg, art, config, snapshot, palette)
                BreezeWidgetSizeClass.SQUARE_2X2 -> PreviewSquareV2(bg, art, config, snapshot, palette)
                BreezeWidgetSizeClass.CARD_4X2 -> PreviewCard4x2V2(bg, art, config, snapshot, palette)
                BreezeWidgetSizeClass.STAGE_4X4 -> PreviewStage4x4V2(bg, art, config, snapshot, palette)
            }
        }
    }
}

@Composable
private fun PreviewPlayButton(
    size: Dp,
    isPlaying: Boolean,
    bgColor: Color,
    iconColor: Color
) {
    val shape = if (isPlaying) RoundedCornerShape(size * 0.30f) else CircleShape
    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(bgColor),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = null,
            tint = iconColor,
            modifier = Modifier.size(size * 0.52f)
        )
    }
}

@Composable
private fun PreviewQualityPill(
    badgeText: String,
    palette: BreezeWidgetPalette,
    forceDark: Boolean = false
) {
    val useDark = forceDark || palette.isDarkSurface
    val (_, fg) = resolveQualityBadgeColorPair(badgeText, palette)
    val textColor = if (forceDark && !palette.isDarkSurface) {
        if (badgeText.contains("HI-RES", ignoreCase = true)) Color(0xFFF6CE72) else Color.White
    } else fg
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(if (useDark) Color.White.copy(alpha = 0.13f) else Color(0xFF17263D).copy(alpha = 0.08f))
            .border(
                width = 0.75.dp,
                color = if (useDark) Color.White.copy(alpha = 0.32f) else Color(0xFF17263D).copy(alpha = 0.18f),
                shape = RoundedCornerShape(5.dp)
            )
            .padding(horizontal = 5.dp, vertical = 1.dp)
    ) {
        Text(
            text = badgeText.uppercase(),
            fontSize = 8.5.sp,
            fontWeight = FontWeight.Bold,
            color = textColor,
            maxLines = 1
        )
    }
}

@Composable
private fun PreviewIdleChip(label: String, isPrimary: Boolean, palette: BreezeWidgetPalette, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (palette.isDarkSurface) Color.White.copy(alpha = 0.16f) else Color(0xFF17263D).copy(alpha = 0.08f),
        modifier = modifier.height(32.dp)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp)) {
            Text(
                text = label,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = if (isPrimary) palette.primaryText else palette.secondaryText,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun PreviewCapsuleV2(
    bg: Bitmap,
    art: Bitmap,
    config: BreezeWidgetConfig,
    snapshot: BreezeWidgetPlaybackSnapshot,
    palette: BreezeWidgetPalette
) {
    val isEditorial = config.style == BreezeWidgetStyle.LIQUID_EDITORIAL
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(66.dp)
            .clip(RoundedCornerShape(28.dp))
    ) {
        Image(bg.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(
                bitmap = art.asImageBitmap(),
                contentDescription = null,
                contentScale = if (isEditorial) ContentScale.Crop else ContentScale.Fit,
                modifier = Modifier
                    .size(48.dp)
                    .then(if (isEditorial) Modifier.clip(RoundedCornerShape(16.dp)) else Modifier)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = snapshot.title,
                        color = palette.primaryText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (config.showQualityBadge && snapshot.qualityBadge.isNotBlank()) {
                        Spacer(Modifier.width(5.dp))
                        PreviewQualityPill(snapshot.qualityBadge, palette)
                    }
                }
                val useLyric = config.showLyric && snapshot.currentLyric.isNotBlank()
                Text(
                    text = if (useLyric) snapshot.currentLyric else snapshot.artist,
                    color = if (useLyric) palette.lyricActiveText else palette.secondaryText,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(6.dp))
            Icon(Icons.Rounded.SkipPrevious, null, tint = palette.controlIconTint, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(6.dp))
            PreviewPlayButton(40.dp, snapshot.isPlaying, palette.playButtonStart, palette.playButtonIcon)
            Spacer(Modifier.width(6.dp))
            Icon(Icons.Rounded.SkipNext, null, tint = palette.controlIconTint, modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
private fun PreviewSquareV2(
    bg: Bitmap,
    art: Bitmap,
    config: BreezeWidgetConfig,
    snapshot: BreezeWidgetPlaybackSnapshot,
    palette: BreezeWidgetPalette
) {
    if (config.style == BreezeWidgetStyle.LIQUID_EDITORIAL) {
        // 方向 A：全出血封面海报 + 底部电影感暗幕 + 右上红心 + 播放/下一首
        Box(
            modifier = Modifier
                .size(172.dp)
                .clip(RoundedCornerShape(26.dp))
        ) {
            Image(
                bitmap = art.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = config.sanitizedBackgroundAlpha.coerceAtLeast(0.55f),
                modifier = Modifier.fillMaxSize()
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.52f to Color(0x48090F1A),
                            1f to Color(0xD8060A14)
                        )
                    )
            )
            if (config.showQualityBadge && snapshot.qualityBadge.isNotBlank()) {
                Box(modifier = Modifier.align(Alignment.TopStart).padding(11.dp)) {
                    PreviewQualityPill(snapshot.qualityBadge, palette, forceDark = true)
                }
            }
            Icon(
                imageVector = if (snapshot.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = null,
                tint = if (snapshot.isFavorite) palette.favoriteActive else Color.White.copy(alpha = 0.9f),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(12.dp)
                    .size(20.dp)
            )
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 8.dp, bottom = 11.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 6.dp)) {
                    Text(snapshot.title, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(snapshot.artist, color = Color.White.copy(alpha = 0.82f), fontSize = 10.8.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                PreviewPlayButton(36.dp, snapshot.isPlaying, Color.White.copy(alpha = 0.95f), Color(0xFF101829))
                Spacer(Modifier.width(2.dp))
                Icon(Icons.Rounded.SkipNext, null, tint = Color.White.copy(alpha = 0.92f), modifier = Modifier.padding(bottom = 7.dp).size(22.dp))
            }
        }
    } else {
        // 方向 C：水彩明信片叠卡 2×2
        Box(
            modifier = Modifier
                .size(172.dp)
                .clip(RoundedCornerShape(26.dp))
        ) {
            Image(bg.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    Image(
                        bitmap = art.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        alignment = Alignment.CenterStart,
                        modifier = Modifier.fillMaxSize().padding(end = 18.dp)
                    )
                    Icon(
                        imageVector = if (snapshot.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = null,
                        tint = if (snapshot.isFavorite) palette.favoriteActive else palette.controlSecondaryTint,
                        modifier = Modifier.align(Alignment.TopEnd).size(20.dp)
                    )
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f).padding(end = 6.dp)) {
                        Text(snapshot.title, color = palette.primaryText, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(snapshot.artist, color = palette.secondaryText, fontSize = 10.8.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    PreviewPlayButton(38.dp, snapshot.isPlaying, palette.playButtonStart, palette.playButtonIcon)
                }
            }
        }
    }
}

@Composable
private fun PreviewCard4x2V2(
    bg: Bitmap,
    art: Bitmap,
    config: BreezeWidgetConfig,
    snapshot: BreezeWidgetPlaybackSnapshot,
    palette: BreezeWidgetPalette
) {
    val isEditorial = config.style == BreezeWidgetStyle.LIQUID_EDITORIAL
    val isIdle = !snapshot.hasActiveSong
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(142.dp)
            .clip(RoundedCornerShape(26.dp))
    ) {
        Image(bg.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 13.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isEditorial) {
                Image(
                    bitmap = art.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(112.dp)
                        .clip(RoundedCornerShape(16.dp))
                )
            } else {
                Image(
                    bitmap = art.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(width = 128.dp, height = 112.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(snapshot.title, color = palette.primaryText, fontSize = 15.5.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(snapshot.artist, color = palette.secondaryText, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (isEditorial && !isIdle) {
                        Icon(
                            imageVector = if (snapshot.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = null,
                            tint = if (snapshot.isFavorite) palette.favoriteActive else palette.controlSecondaryTint,
                            modifier = Modifier.size(20.dp)
                        )
                    } else if (!isEditorial && !isIdle && config.showQualityBadge && snapshot.qualityBadge.isNotBlank()) {
                        PreviewQualityPill(snapshot.qualityBadge, palette)
                    }
                }
                val lyric = snapshot.currentLyric.ifBlank { if (isIdle) BreezeWidgetPlaybackSnapshot.DEFAULT_IDLE_LYRIC else "" }
                if (config.showLyric && lyric.isNotBlank()) {
                    Spacer(Modifier.height(5.dp))
                    Text(
                        text = lyric,
                        color = palette.lyricActiveText,
                        fontSize = 12.sp,
                        fontWeight = if (isEditorial) FontWeight.Bold else FontWeight.Medium,
                        fontStyle = if (isEditorial) FontStyle.Normal else FontStyle.Italic,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.weight(1f))
                if (isIdle) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PreviewIdleChip("▶ 继续播放", true, palette)
                        PreviewIdleChip("每日推荐", false, palette)
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!isEditorial) {
                            Icon(
                                imageVector = if (snapshot.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                contentDescription = null,
                                tint = if (snapshot.isFavorite) palette.favoriteActive else palette.controlSecondaryTint,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(Modifier.weight(1f))
                        }
                        Icon(Icons.Rounded.SkipPrevious, null, tint = palette.controlIconTint, modifier = Modifier.size(23.dp))
                        Spacer(Modifier.width(10.dp))
                        PreviewPlayButton(44.dp, snapshot.isPlaying, palette.playButtonStart, palette.playButtonIcon)
                        Spacer(Modifier.width(10.dp))
                        Icon(Icons.Rounded.SkipNext, null, tint = palette.controlIconTint, modifier = Modifier.size(23.dp))
                        if (isEditorial) {
                            Spacer(Modifier.weight(1f))
                            if (config.showQualityBadge && snapshot.qualityBadge.isNotBlank()) {
                                PreviewQualityPill(snapshot.qualityBadge, palette)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewStage4x4V2(
    bg: Bitmap,
    art: Bitmap,
    config: BreezeWidgetConfig,
    snapshot: BreezeWidgetPlaybackSnapshot,
    palette: BreezeWidgetPalette
) {
    val isEditorial = config.style == BreezeWidgetStyle.LIQUID_EDITORIAL
    val isIdle = !snapshot.hasActiveSong
    val showHeroCentered = !isIdle && (!config.showLyric || snapshot.currentLyric.isBlank())

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(0.98f)
            .clip(RoundedCornerShape(28.dp))
    ) {
        Image(bg.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 15.dp)
        ) {
            if (showHeroCentered) {
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    if (isEditorial) {
                        Image(
                            bitmap = art.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(164.dp).clip(RoundedCornerShape(20.dp))
                        )
                    } else {
                        Image(
                            bitmap = art.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.size(width = 196.dp, height = 162.dp)
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(snapshot.title, color = palette.primaryText, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(2.dp))
                    Text(snapshot.artist, color = palette.secondaryText, fontSize = 12.5.sp, maxLines = 1, textAlign = TextAlign.Center)
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    if (isEditorial) {
                        Image(
                            bitmap = art.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(88.dp).clip(RoundedCornerShape(16.dp))
                        )
                    } else {
                        Image(
                            bitmap = art.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.size(width = 102.dp, height = 86.dp)
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(snapshot.title, color = palette.primaryText, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(3.dp))
                        Text(snapshot.artist, color = palette.secondaryText, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!isIdle && (snapshot.qualityBadge.isNotBlank() || snapshot.album.isNotBlank())) {
                            Spacer(Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (config.showQualityBadge && snapshot.qualityBadge.isNotBlank()) {
                                    PreviewQualityPill(snapshot.qualityBadge, palette)
                                    Spacer(Modifier.width(6.dp))
                                }
                                if (snapshot.album.isNotBlank()) {
                                    Text(snapshot.album, color = palette.lyricDimText, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
                if (!isEditorial) {
                    Text(
                        text = "“",
                        fontSize = 36.sp,
                        fontWeight = FontWeight.Bold,
                        color = palette.accentPrimary.copy(alpha = if (palette.isDarkSurface) 0.48f else 0.36f),
                        lineHeight = 32.sp,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                }
                Column(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.Center
                ) {
                    val cur = snapshot.currentLyric.ifBlank { BreezeWidgetPlaybackSnapshot.DEFAULT_IDLE_LYRIC }
                    val trans = snapshot.lyricTranslation.trim()
                    if (snapshot.prevLyric.isNotBlank() && trans.isBlank()) {
                        Text(snapshot.prevLyric, color = palette.lyricDimText, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(5.dp))
                    }
                    Text(
                        text = cur,
                        color = if (isEditorial) palette.lyricActiveText else palette.primaryText,
                        fontSize = if (isEditorial) 17.5.sp else 18.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = if (isEditorial) FontFamily.SansSerif else FontFamily.Serif,
                        lineHeight = 23.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (trans.isNotBlank()) {
                        Spacer(Modifier.height(3.dp))
                        Text(trans, color = palette.secondaryText, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (snapshot.nextLyric.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(snapshot.nextLyric, color = palette.lyricDimText, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            if (isIdle) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PreviewIdleChip("▶ 继续播放", true, palette, Modifier.weight(1f))
                    PreviewIdleChip("每日推荐", false, palette, Modifier.weight(1f))
                    PreviewIdleChip("私人漫游", false, palette, Modifier.weight(1f))
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val modeIcon = when (snapshot.playMode) {
                    PlayMode.REPEAT_ALL -> Icons.Rounded.Repeat
                    PlayMode.REPEAT_ONE -> Icons.Rounded.RepeatOne
                    PlayMode.SHUFFLE -> Icons.Rounded.Shuffle
                }
                Icon(modeIcon, null, tint = palette.controlSecondaryTint, modifier = Modifier.size(20.dp))
                Spacer(Modifier.weight(1f))
                Icon(Icons.Rounded.SkipPrevious, null, tint = palette.controlIconTint, modifier = Modifier.size(26.dp))
                Spacer(Modifier.width(16.dp))
                PreviewPlayButton(52.dp, snapshot.isPlaying, palette.playButtonStart, palette.playButtonIcon)
                Spacer(Modifier.width(16.dp))
                Icon(Icons.Rounded.SkipNext, null, tint = palette.controlIconTint, modifier = Modifier.size(26.dp))
                Spacer(Modifier.weight(1f))
                Icon(
                    imageVector = if (snapshot.isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = null,
                    tint = if (snapshot.isFavorite) palette.favoriteActive else palette.controlSecondaryTint,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}
