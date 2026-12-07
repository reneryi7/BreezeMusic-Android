package com.concept.music.ui.car

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.Song
import com.concept.music.service.CarCabinAcousticMode
import com.concept.music.ui.theme.*
import com.concept.music.ui.viewmodel.PlayerUiState

/**
 * 1/3 与 1/2 导航分屏自适应悬浮卡片：
 * 自动隐藏次要控件，保留大封面 + 双行高亮歌词 + 超大三键盲操 + 一键快捷入口。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CarCompactSplitCardStage(
    song: Song,
    playerState: PlayerUiState,
    layoutSpec: CarCockpitLayoutSpec,
    renderCaps: CarRenderCapabilities,
    isFavorite: Boolean,
    cabinMode: CarCabinAcousticMode,
    accentPrimary: Color,
    accentSecondary: Color,
    isRenderActive: Boolean = true,
    onTogglePlay: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenCabinAcoustic: () -> Unit,
    onToggleNightEyeCare: () -> Unit,
    onOpenDrawer: (CarDrawerType) -> Unit,
    onOpenSettings: () -> Unit
) {
    val curLine = playerState.currentLyric.lines.getOrNull(playerState.currentLyricIndex)?.text.orEmpty()
    val nextLine = playerState.currentLyric.lines.getOrNull(playerState.currentLyricIndex + 1)?.text.orEmpty()
    val isScreenVisible = rememberIsScreenActiveAndVisible()
    val carReducedMotion = LocalReducedMotionEnabled.current
    val effectiveMarqueeActive = isRenderActive && isScreenVisible && !carReducedMotion

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        val availW = maxWidth
        val availH = maxHeight
        val isShortHeight = availH < 520.dp
        val isNarrowWidth = availW < 320.dp
        val vPad = if (isShortHeight) 10.dp else layoutSpec.verticalPadding
        val hPad = if (isNarrowWidth) 12.dp else layoutSpec.horizontalPadding
        val coverSide = minOf(availW * 0.48f, availH * 0.28f, 168.dp).coerceIn(84.dp, 168.dp)

        val basePlay = if (isShortHeight) minOf(layoutSpec.primaryPlayButtonDp, 58.dp) else layoutSpec.primaryPlayButtonDp
        val baseSec = if (isShortHeight) minOf(layoutSpec.secondaryControlButtonDp, 46.dp) else layoutSpec.secondaryControlButtonDp
        val baseFav = if (isShortHeight) 42.dp else 48.dp
        val rawDockW = basePlay + 8.dp + baseSec * 2 + baseFav + 24.dp
        val innerW = (availW - hPad * 2).coerceAtLeast(180.dp)
        val dockScale = if (rawDockW > innerW) (innerW / rawDockW).coerceIn(0.70f, 1f) else 1f
        val playBtnDp = (basePlay * dockScale).coerceAtLeast(48.dp)
        val secBtnDp = (baseSec * dockScale).coerceAtLeast(40.dp)
        val favBtnDp = (baseFav * dockScale).coerceAtLeast(36.dp)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = availH)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = hPad, vertical = vPad),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = if (isShortHeight) Arrangement.spacedBy(10.dp) else Arrangement.SpaceBetween
        ) {
            // 顶部单行微章
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color.White.copy(alpha = 0.12f),
                    modifier = Modifier.softCardClickable(shape = RoundedCornerShape(10.dp), onClick = onOpenCabinAcoustic)
                ) {
                    Text(
                        text = cabinMode.shortBadge,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = ConceptCyanAccent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CarBlindControlButton(
                        icon = Icons.Rounded.DarkMode,
                        contentDesc = "护眼",
                        sizeDp = 36.dp,
                        iconSizeDp = 18.dp,
                        tint = Color.White,
                        bgColor = Color.White.copy(alpha = 0.12f),
                        onClick = onToggleNightEyeCare
                    )
                    CarBlindControlButton(
                        icon = Icons.Rounded.Settings,
                        contentDesc = "设置",
                        sizeDp = 36.dp,
                        iconSizeDp = 18.dp,
                        tint = Color.White,
                        bgColor = Color.White.copy(alpha = 0.12f),
                        onClick = onOpenSettings
                    )
                }
            }

            // 大封面（按分屏与矮屏高度自适应缩放）
            Box(
                modifier = Modifier
                    .size(coverSide)
                    .clip(RoundedCornerShape(if (coverSide < 120.dp) 18.dp else 26.dp))
                    .background(Color(0xFF121A2A))
                    .border(
                        1.dp,
                        Color.White.copy(alpha = 0.18f),
                        RoundedCornerShape(if (coverSide < 120.dp) 18.dp else 26.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (song.coverUrl.isNotBlank()) {
                    val carCoverModel = com.concept.music.ui.components.rememberOptimizedAsyncImageModel(
                        rawUrl = song.coverUrl,
                        sizePx = renderCaps.coverDecodeSizePx,
                        targetCdnSize = if (renderCaps.coverDecodeSizePx <= 280) "240" else "480"
                    )
                    AsyncImage(
                        model = carCoverModel,
                        contentDescription = song.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = accentSecondary,
                        modifier = Modifier.size((coverSide * 0.40f).coerceIn(36.dp, 64.dp))
                    )
                }
            }

            // 歌名 + 歌手 + 两行流光歌词
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = song.title.ifBlank { "未知歌曲" },
                    fontSize = if (isShortHeight) 18.sp else 21.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.basicMarquee(
                        iterations = if (effectiveMarqueeActive) Int.MAX_VALUE else 0
                    )
                )
                Text(
                    text = song.artist.ifBlank { "未知歌手" },
                    fontSize = if (isShortHeight) 12.5.sp else 13.5.sp,
                    color = Color.White.copy(alpha = 0.68f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(if (isShortHeight) 6.dp else 12.dp))
                AnimatedContent(
                    targetState = curLine,
                    transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(180)) },
                    label = "splitLyric"
                ) { activeText ->
                    Text(
                        text = activeText.ifBlank { "♪ 微风音乐车机 ♪" },
                        fontSize = (if (isShortHeight) layoutSpec.lyricActiveFontSp * 0.88f else layoutSpec.lyricActiveFontSp).sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = accentSecondary.readableOnDarkSurface(0.60f),
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (nextLine.isNotBlank()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = nextLine,
                        fontSize = layoutSpec.lyricInactiveFontSp.sp,
                        color = Color.White.copy(alpha = 0.45f),
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // 三大盲操键 + 红心
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CarBlindControlButton(
                    icon = if (isFavorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDesc = "喜欢",
                    sizeDp = favBtnDp,
                    iconSizeDp = (24.dp * dockScale).coerceAtLeast(18.dp),
                    tint = if (isFavorite) ConceptCoralAccent else Color.White.copy(alpha = 0.85f),
                    bgColor = Color.White.copy(alpha = 0.10f),
                    onClick = onToggleFavorite
                )
                CarBlindControlButton(
                    icon = Icons.Rounded.SkipPrevious,
                    contentDesc = "上一首",
                    sizeDp = secBtnDp,
                    iconSizeDp = (30.dp * dockScale).coerceAtLeast(22.dp),
                    tint = Color.White,
                    bgColor = Color.White.copy(alpha = 0.12f),
                    onClick = onPrevious
                )
                CarPlayButtonWithBufferingHalo(
                    sizeDp = playBtnDp,
                    isPlaying = playerState.isPlaying,
                    isBuffering = playerState.loading && playerState.isPlaying,
                    accentPrimary = accentPrimary,
                    accentSecondary = accentSecondary,
                    iconSizeDp = (36.dp * dockScale).coerceAtLeast(24.dp),
                    onClick = onTogglePlay
                )
                CarBlindControlButton(
                    icon = Icons.Rounded.SkipNext,
                    contentDesc = "下一首",
                    sizeDp = secBtnDp,
                    iconSizeDp = (30.dp * dockScale).coerceAtLeast(22.dp),
                    tint = Color.White,
                    bgColor = Color.White.copy(alpha = 0.12f),
                    onClick = onNext
                )
            }

            // 底部紧凑水源与队列入口条
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CarChoicePill(
                    label = "水源",
                    selected = false,
                    accent = accentSecondary,
                    modifier = Modifier.weight(1f),
                    onClick = { onOpenDrawer(CarDrawerType.PERSONAL_FM) }
                )
                CarChoicePill(
                    label = "歌单",
                    selected = false,
                    accent = accentSecondary,
                    modifier = Modifier.weight(1f),
                    onClick = { onOpenDrawer(CarDrawerType.MY_LIBRARY) }
                )
                CarChoicePill(
                    label = "队列",
                    selected = false,
                    accent = accentSecondary,
                    modifier = Modifier.weight(1f),
                    onClick = { onOpenDrawer(CarDrawerType.PLAY_QUEUE) }
                )
            }
        }
    }
}

/**
 * 夜间高速纯黑低眩光护眼态（防前挡风玻璃反光）：
 * 零背景流光、零 GPU 模糊，仅保留超低眩光纯黑底 + 柔和微光歌名/两行大歌词 + 极简盲操三键。
 */
@Composable
internal fun CarNightEyeCareStage(
    song: Song?,
    isPlaying: Boolean,
    lyricData: LyricData,
    currentLyricIndex: Int,
    onExitNightEyeCare: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit
) {
    val activeLine = lyricData.lines.getOrNull(currentLyricIndex)?.text.orEmpty()
    val nextLine = lyricData.lines.getOrNull(currentLyricIndex + 1)?.text.orEmpty()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 36.dp, vertical = 24.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = Color(0xFF141820),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .softCardClickable(shape = RoundedCornerShape(14.dp), onClick = onExitNightEyeCare)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.WbSunny, contentDescription = null, tint = Color(0xFF8FA4BF), modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("退出护眼暗黑", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Color(0xFF9EB4D0))
            }
        }

        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(top = 52.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = song?.title?.ifBlank { "微风音乐车机" } ?: "微风音乐车机",
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = Color(0xFF8FA4BF)
            )
            Text(
                text = activeLine.ifBlank { song?.artist ?: "夜间低眩光护眼运行中" },
                fontSize = 32.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Color(0xFFC9D8EC),
                textAlign = TextAlign.Center,
                maxLines = 2
            )
            if (nextLine.isNotBlank()) {
                Text(
                    text = nextLine,
                    fontSize = 20.sp,
                    color = Color(0xFF56667A),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(32.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CarBlindControlButton(
                    icon = Icons.Rounded.SkipPrevious,
                    contentDesc = "上一首",
                    sizeDp = 66.dp,
                    iconSizeDp = 32.dp,
                    tint = Color(0xFF9FB4CE),
                    bgColor = Color(0xFF12161E),
                    onClick = onPrevious
                )
                CarBlindControlButton(
                    icon = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDesc = "播放/暂停",
                    sizeDp = 78.dp,
                    iconSizeDp = 38.dp,
                    tint = Color(0xFFD5E2F2),
                    bgColor = Color(0xFF192231),
                    onClick = onTogglePlay
                )
                CarBlindControlButton(
                    icon = Icons.Rounded.SkipNext,
                    contentDesc = "下一首",
                    sizeDp = 66.dp,
                    iconSizeDp = 32.dp,
                    tint = Color(0xFF9FB4CE),
                    bgColor = Color(0xFF12161E),
                    onClick = onNext
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CarWelcomeEmptyStage(
    accentPrimary: Color,
    accentSecondary: Color,
    onQuickStartFm: () -> Unit,
    onOpenDrawer: (CarDrawerType) -> Unit,
    onOpenQrLogin: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(32.dp),
            color = Color(0xC80B1324),
            modifier = Modifier
                .widthIn(max = 680.dp)
                .fillMaxWidth()
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(32.dp))
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 26.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(72.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Brush.linearGradient(listOf(accentPrimary, accentSecondary))),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.DirectionsCar, contentDescription = null, tint = Color.White, modifier = Modifier.size(38.dp))
                }
                Text(
                    text = "微风音乐车机 · 流光玻璃座舱",
                    fontSize = 23.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "64-bit 主驾皇帝位声场与智能导航闪避已就绪，一点即播无损好歌",
                    fontSize = 14.sp,
                    color = Color.White.copy(alpha = 0.72f),
                    textAlign = TextAlign.Center
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = accentPrimary,
                        modifier = Modifier
                            .widthIn(min = 210.dp)
                            .softCardClickable(shape = RoundedCornerShape(18.dp), onClick = onQuickStartFm)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 22.dp, vertical = 15.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("立即开启猜你喜欢", fontSize = 15.5.sp, fontWeight = FontWeight.ExtraBold, color = Color.White)
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = Color.White.copy(alpha = 0.11f),
                        modifier = Modifier
                            .widthIn(min = 190.dp)
                            .softCardClickable(shape = RoundedCornerShape(18.dp), onClick = onOpenQrLogin)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 22.dp, vertical = 15.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Rounded.QrCode2, contentDescription = null, tint = ConceptCyanAccent, modifier = Modifier.size(22.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("大屏扫码登录", fontSize = 15.5.sp, fontWeight = FontWeight.Bold, color = ConceptCyanAccent)
                        }
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CarChoicePill("本地 / U 盘音乐", false, ConceptMintAccent, onClick = { onOpenDrawer(CarDrawerType.MY_LIBRARY) })
                    CarChoicePill("巅峰榜单", false, ConceptCyanAccent, onClick = { onOpenDrawer(CarDrawerType.CHARTS) })
                    CarChoicePill("座舱设置", false, Color.White, onClick = onOpenSettings)
                }
            }
        }
    }
}

@Composable
internal fun CarBlindControlButton(
    icon: ImageVector,
    contentDesc: String,
    sizeDp: Dp,
    tint: Color,
    bgColor: Color,
    iconSizeDp: Dp = 28.dp,
    onClick: () -> Unit
) {
    Surface(
        shape = CircleShape,
        color = bgColor,
        modifier = Modifier
            .size(sizeDp)
            .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape)
            .softCardClickable(shape = CircleShape, pressScale = 0.90f, onClick = onClick)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = contentDesc,
                tint = tint,
                modifier = Modifier.size(iconSizeDp)
            )
        }
    }
}

@Composable
internal fun CarTinyLyricTogglePill(
    label: String,
    active: Boolean,
    accent: Color,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (active) accent.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.12f),
        modifier = Modifier
            .border(1.dp, if (active) accent.copy(alpha = 0.72f) else Color.White.copy(alpha = 0.16f), RoundedCornerShape(10.dp))
            .softCardClickable(shape = RoundedCornerShape(10.dp), onClick = onClick)
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.ExtraBold,
            color = if (active) accent else Color.White.copy(alpha = 0.76f),
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
        )
    }
}
