package com.concept.music.ui.settings

import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.AddToHomeScreen
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import com.concept.music.widget.BreezeWidgetControlIcon
import com.concept.music.widget.BreezeWidgetManager
import com.concept.music.widget.BreezeWidgetPalette
import com.concept.music.widget.BreezeWidgetPinAdapter
import com.concept.music.widget.BreezeWidgetPlaybackSnapshot
import com.concept.music.widget.BreezeWidgetPrefs
import com.concept.music.widget.BreezeWidgetRenderer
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
import com.concept.music.widget.resolveWidgetBackgroundSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private data class RenderedPreviewBitmaps(
    val bg: Bitmap,
    val stage: Bitmap,
    val playBtn: Bitmap,
    val prevBtn: Bitmap,
    val nextBtn: Bitmap,
    val favBtn: Bitmap,
    val modeBtn: Bitmap,
    val badge: Bitmap?,
    val lyricAccentBar: Bitmap?
)

@Composable
internal fun WidgetLivePreviewStage(
    sizeClass: BreezeWidgetSizeClass,
    config: BreezeWidgetConfig,
    snapshot: BreezeWidgetPlaybackSnapshot,
    palette: BreezeWidgetPalette,
    artwork: WidgetLoadedArtwork,
    darkWallpaper: Boolean
) {
    val rendered by produceState<RenderedPreviewBitmaps?>(
        initialValue = null,
        sizeClass, config, snapshot, palette, artwork.primaryCover, artwork.nextCover1, artwork.nextCover2
    ) {
        value = withContext(Dispatchers.Default) {
            val bgSpec = resolveWidgetBackgroundSpec(sizeClass)
            val bg = BreezeWidgetRenderer.renderCardBackground(
                widthPx = bgSpec.widthPx,
                heightPx = bgSpec.heightPx,
                cornerRadiusPx = bgSpec.cornerRadiusPx,
                style = config.style,
                palette = palette,
                coverBitmap = artwork.primaryCover,
                backgroundAlpha = config.sanitizedBackgroundAlpha,
                isStage4x4 = sizeClass == BreezeWidgetSizeClass.STAGE_4X4
            )
            val stage = BreezeWidgetRenderer.renderArtworkStage(
                sizeClass = sizeClass,
                style = config.style,
                primaryCover = artwork.primaryCover,
                nextCover1 = artwork.nextCover1,
                nextCover2 = artwork.nextCover2,
                palette = palette,
                isPlaying = snapshot.isPlaying
            )
            val playSizePx = when (sizeClass) {
                BreezeWidgetSizeClass.STAGE_4X4 -> 136
                BreezeWidgetSizeClass.CARD_4X2 -> 120
                BreezeWidgetSizeClass.SQUARE_2X2 -> 114
                BreezeWidgetSizeClass.CAPSULE_4X1 -> 108
            }
            val playBtn = BreezeWidgetRenderer.renderPlayButton(
                sizePx = playSizePx,
                isPlaying = snapshot.isPlaying,
                palette = palette
            )
            val auxSizePx = if (sizeClass == BreezeWidgetSizeClass.STAGE_4X4) 102 else 92
            val prevBtn = BreezeWidgetRenderer.renderControlButton(
                icon = BreezeWidgetControlIcon.PREV,
                sizePx = auxSizePx,
                palette = palette
            )
            val nextBtn = BreezeWidgetRenderer.renderControlButton(
                icon = BreezeWidgetControlIcon.NEXT,
                sizePx = auxSizePx,
                palette = palette
            )
            val favIcon = if (snapshot.isFavorite) BreezeWidgetControlIcon.FAVORITE_ON else BreezeWidgetControlIcon.FAVORITE_OFF
            val favBtn = BreezeWidgetRenderer.renderControlButton(favIcon, 92, palette)
            val modeIcon = when (snapshot.playMode) {
                PlayMode.REPEAT_ALL -> BreezeWidgetControlIcon.PLAY_MODE_LIST
                PlayMode.REPEAT_ONE -> BreezeWidgetControlIcon.PLAY_MODE_SINGLE
                PlayMode.SHUFFLE -> BreezeWidgetControlIcon.PLAY_MODE_SHUFFLE
            }
            val modeBtn = BreezeWidgetRenderer.renderControlButton(modeIcon, 96, palette)
            val badge = if (config.showQualityBadge && snapshot.qualityBadge.isNotBlank()) {
                val badgeH = if (sizeClass == BreezeWidgetSizeClass.STAGE_4X4) 34 else 32
                BreezeWidgetRenderer.renderQualityBadge(snapshot.qualityBadge, palette, badgeH)
            } else null
            val lyricBar = if (sizeClass == BreezeWidgetSizeClass.STAGE_4X4 && config.showLyric) {
                BreezeWidgetRenderer.renderLyricAccentBar(palette)
            } else null
            RenderedPreviewBitmaps(bg, stage, playBtn, prevBtn, nextBtn, favBtn, modeBtn, badge, lyricBar)
        }
    }

    val wallpaperBrush = if (darkWallpaper) {
        Brush.linearGradient(
            listOf(Color(0xFF0A1426), Color(0xFF1A2542), Color(0xFF16132E), Color(0xFF0F2138))
        )
    } else {
        Brush.linearGradient(
            listOf(Color(0xFFD5E9FF), Color(0xFFE7DEFF), Color(0xFFD9F5F2), Color(0xFFFFE7DD))
        )
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(wallpaperBrush)
            .padding(horizontal = 14.dp, vertical = 18.dp),
        contentAlignment = Alignment.Center
    ) {
        val bmps = rendered
        if (bmps == null) {
            Box(modifier = Modifier.height(130.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
            }
        } else {
            when (sizeClass) {
                BreezeWidgetSizeClass.CAPSULE_4X1 -> PreviewCapsuleCard(bmps, config, snapshot, palette)
                BreezeWidgetSizeClass.SQUARE_2X2 -> PreviewSquareCard(bmps, snapshot, palette)
                BreezeWidgetSizeClass.CARD_4X2 -> PreviewClassicCard(bmps, config, snapshot, palette)
                BreezeWidgetSizeClass.STAGE_4X4 -> PreviewStageCard(bmps, config, snapshot, palette)
            }
        }
    }
}

@Composable
private fun PreviewCapsuleCard(
    bmps: RenderedPreviewBitmaps,
    config: BreezeWidgetConfig,
    snapshot: BreezeWidgetPlaybackSnapshot,
    palette: BreezeWidgetPalette
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(66.dp)
    ) {
        Image(
            bitmap = bmps.bg.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize()
        )
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 11.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(
                bitmap = bmps.stage.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.size(48.dp)
            )
            Spacer(modifier = Modifier.width(11.dp))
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
                    bmps.badge?.let { badgeBmp ->
                        Spacer(modifier = Modifier.width(5.dp))
                        Image(
                            bitmap = badgeBmp.asImageBitmap(),
                            contentDescription = null,
                            modifier = Modifier.height(15.dp)
                        )
                    }
                }
                val subText = if (config.showLyric && snapshot.currentLyric.isNotBlank()) snapshot.currentLyric else snapshot.artist
                val subColor = if (config.showLyric && snapshot.currentLyric.isNotBlank()) palette.lyricActiveText else palette.secondaryText
                Text(
                    text = subText,
                    color = subColor,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Image(bitmap = bmps.prevBtn.asImageBitmap(), contentDescription = null, modifier = Modifier.size(26.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Image(bitmap = bmps.playBtn.asImageBitmap(), contentDescription = null, modifier = Modifier.size(42.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Image(bitmap = bmps.nextBtn.asImageBitmap(), contentDescription = null, modifier = Modifier.size(26.dp))
        }
    }
}

@Composable
private fun PreviewSquareCard(
    bmps: RenderedPreviewBitmaps,
    snapshot: BreezeWidgetPlaybackSnapshot,
    palette: BreezeWidgetPalette
) {
    Box(modifier = Modifier.size(168.dp)) {
        Image(
            bitmap = bmps.bg.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize()
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(13.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                Image(
                    bitmap = bmps.stage.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    alignment = Alignment.CenterStart,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(end = 22.dp)
                )
                Image(
                    bitmap = bmps.favBtn.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(26.dp)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = snapshot.title,
                        color = palette.primaryText,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = snapshot.artist,
                        color = palette.secondaryText,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Image(bitmap = bmps.playBtn.asImageBitmap(), contentDescription = null, modifier = Modifier.size(44.dp))
            }
        }
    }
}

@Composable
private fun PreviewClassicCard(
    bmps: RenderedPreviewBitmaps,
    config: BreezeWidgetConfig,
    snapshot: BreezeWidgetPlaybackSnapshot,
    palette: BreezeWidgetPalette
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(148.dp)
    ) {
        Image(
            bitmap = bmps.bg.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize()
        )
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 15.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(
                bitmap = bmps.stage.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.size(width = 122.dp, height = 104.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = snapshot.title,
                        color = palette.primaryText,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    bmps.badge?.let { badgeBmp ->
                        Spacer(modifier = Modifier.width(6.dp))
                        Image(
                            bitmap = badgeBmp.asImageBitmap(),
                            contentDescription = null,
                            modifier = Modifier.height(16.dp)
                        )
                    }
                }
                Text(
                    text = snapshot.artist,
                    color = palette.secondaryText,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (config.showLyric && snapshot.currentLyric.isNotBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = snapshot.currentLyric,
                        color = palette.lyricActiveText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Image(bitmap = bmps.favBtn.asImageBitmap(), contentDescription = null, modifier = Modifier.size(28.dp))
                    Spacer(modifier = Modifier.weight(1f))
                    Image(bitmap = bmps.prevBtn.asImageBitmap(), contentDescription = null, modifier = Modifier.size(28.dp))
                    Spacer(modifier = Modifier.width(10.dp))
                    Image(bitmap = bmps.playBtn.asImageBitmap(), contentDescription = null, modifier = Modifier.size(46.dp))
                    Spacer(modifier = Modifier.width(10.dp))
                    Image(bitmap = bmps.nextBtn.asImageBitmap(), contentDescription = null, modifier = Modifier.size(28.dp))
                }
            }
        }
    }
}

@Composable
private fun PreviewStageCard(
    bmps: RenderedPreviewBitmaps,
    config: BreezeWidgetConfig,
    snapshot: BreezeWidgetPlaybackSnapshot,
    palette: BreezeWidgetPalette
) {
    Box(
        modifier = Modifier
            .widthIn(max = 296.dp)
            .fillMaxWidth()
            .height(302.dp)
    ) {
        Image(
            bitmap = bmps.bg.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize()
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 15.dp)
        ) {
            // 上排海报级非对称 Hero：左侧大片圆润舞台 + 右侧立体排版元信息
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(
                    bitmap = bmps.stage.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(width = 130.dp, height = 106.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = snapshot.title,
                        color = palette.primaryText,
                        fontSize = 17.5.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = snapshot.artist,
                        color = palette.secondaryText,
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val albumText = snapshot.album.trim()
                    val showAlbum = albumText.isNotBlank() && albumText != snapshot.title
                    if (bmps.badge != null || showAlbum) {
                        Spacer(modifier = Modifier.height(7.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            bmps.badge?.let { badgeBmp ->
                                Image(
                                    bitmap = badgeBmp.asImageBitmap(),
                                    contentDescription = null,
                                    modifier = Modifier.height(17.dp)
                                )
                                if (showAlbum) Spacer(modifier = Modifier.width(6.dp))
                            }
                            if (showAlbum) {
                                Text(
                                    text = albumText,
                                    color = palette.lyricDimText,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            // 中央大呼吸空间沉浸滚词画廊（去进度条后视野彻底舒展）
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.CenterStart
            ) {
                if (config.showLyric) {
                    val lyricFrame = Triple(snapshot.prevLyric, snapshot.currentLyric, snapshot.nextLyric)
                    AnimatedContent(
                        targetState = lyricFrame,
                        transitionSpec = {
                            (slideInVertically(animationSpec = tween(340)) { (it * 0.42f).toInt() } +
                                fadeIn(animationSpec = tween(300))) togetherWith
                                (slideOutVertically(animationSpec = tween(260)) { -(it * 0.42f).toInt() } +
                                    fadeOut(animationSpec = tween(240)))
                        },
                        label = "widget_4x4_lyric_roll"
                    ) { (prevL, curL, nextL) ->
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.Center
                        ) {
                            if (prevL.isNotBlank()) {
                                Text(
                                    text = prevL,
                                    color = palette.lyricDimText,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(start = 13.dp)
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                bmps.lyricAccentBar?.let { barBmp ->
                                    Image(
                                        bitmap = barBmp.asImageBitmap(),
                                        contentDescription = null,
                                        contentScale = ContentScale.FillBounds,
                                        modifier = Modifier
                                            .width(4.5.dp)
                                            .height(26.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.5.dp))
                                }
                                Text(
                                    text = curL,
                                    color = palette.lyricActiveText,
                                    fontSize = 15.5.sp,
                                    lineHeight = 19.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            if (nextL.isNotBlank()) {
                                Text(
                                    text = nextL,
                                    color = palette.lyricDimText,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(start = 13.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 底部纯粹无框圆润五键控台
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Image(bitmap = bmps.modeBtn.asImageBitmap(), contentDescription = null, modifier = Modifier.size(30.dp))
                Spacer(modifier = Modifier.weight(1f))
                Image(bitmap = bmps.prevBtn.asImageBitmap(), contentDescription = null, modifier = Modifier.size(34.dp))
                Spacer(modifier = Modifier.width(14.dp))
                Image(bitmap = bmps.playBtn.asImageBitmap(), contentDescription = null, modifier = Modifier.size(54.dp))
                Spacer(modifier = Modifier.width(14.dp))
                Image(bitmap = bmps.nextBtn.asImageBitmap(), contentDescription = null, modifier = Modifier.size(34.dp))
                Spacer(modifier = Modifier.weight(1f))
                Image(bitmap = bmps.favBtn.asImageBitmap(), contentDescription = null, modifier = Modifier.size(30.dp))
            }
        }
    }
}
