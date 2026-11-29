package com.concept.music.ui.comment

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Comment
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import coil.compose.SubcomposeAsyncImage
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Scale
import com.concept.music.data.kugou.deleteComment
import com.concept.music.data.kugou.fetchResourceComments
import com.concept.music.data.kugou.postResourceComment
import com.concept.music.data.model.CommentTargetType
import com.concept.music.data.model.KugouCommentEmojiParser
import com.concept.music.data.model.Song
import com.concept.music.data.model.SongComment
import com.concept.music.data.vip.VipManager
import androidx.compose.ui.graphics.FilterQuality
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.components.smoothFastScrollToItem
import kotlinx.coroutines.flow.first
import com.concept.music.ui.theme.ConceptFluidRefreshIcon
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptStageBackground
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import kotlinx.coroutines.launch

/**
 * 评论配图缩略图网格
 */
@Composable
internal fun CommentImagesGrid(
    images: List<String>,
    onImageClick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (images.isEmpty()) return
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val context = LocalContext.current
        val elevatedBg = conceptElevatedSurfaceColor()
        val subText = MaterialTheme.colorScheme.onSurfaceVariant
        val itemSize = if (images.size == 1) 132.dp else 88.dp
        val reqPxSize = if (images.size == 1) 480 else 320
        images.take(6).forEach { url ->
            SubcomposeAsyncImage(
                model = remember(url, reqPxSize) {
                    ImageRequest.Builder(context)
                        .data(url)
                        .size(reqPxSize)
                        .precision(Precision.INEXACT)
                        .scale(Scale.FIT)
                        .crossfade(true)
                        .build()
                },
                contentDescription = "评论图片",
                contentScale = ContentScale.Crop,
                loading = {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(elevatedBg),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            color = ConceptPrimary.copy(alpha = 0.65f),
                            strokeWidth = 1.8.dp,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                },
                error = {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(elevatedBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BrokenImage,
                            contentDescription = "图片加载失败",
                            tint = subText.copy(alpha = 0.45f),
                            modifier = Modifier.size(22.dp)
                        )
                    }
                },
                modifier = Modifier
                    .size(itemSize)
                    .clip(RoundedCornerShape(12.dp))
                    .background(elevatedBg)
                    .border(0.6.dp, Color.White.copy(alpha = 0.15f), RoundedCornerShape(12.dp))
                    .softClickable { onImageClick(url) }
            )
        }
    }
}

internal fun clampPreviewOffset(
    rawOffset: Offset,
    scale: Float,
    containerSize: IntSize,
    imageIntrinsicSize: Size
): Offset {
    if (scale <= 1f || containerSize.width <= 0 || containerSize.height <= 0) {
        return Offset.Zero
    }
    val cw = containerSize.width.toFloat()
    val ch = containerSize.height.toFloat()
    val (fittedW, fittedH) = if (
        imageIntrinsicSize.isSpecified &&
        imageIntrinsicSize.width > 0f &&
        imageIntrinsicSize.height > 0f
    ) {
        val fitScale = minOf(cw / imageIntrinsicSize.width, ch / imageIntrinsicSize.height)
        (imageIntrinsicSize.width * fitScale) to (imageIntrinsicSize.height * fitScale)
    } else {
        cw to ch
    }
    val maxX = ((fittedW * (scale - 1f)) / 2f).coerceAtLeast(0f)
    val maxY = ((fittedH * (scale - 1f)) / 2f).coerceAtLeast(0f)
    return Offset(
        x = rawOffset.x.coerceIn(-maxX, maxX),
        y = rawOffset.y.coerceIn(-maxY, maxY)
    )
}

@Composable
internal fun CommentImagePreviewDialog(
    imageUrl: String,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var scale by remember(imageUrl) { mutableFloatStateOf(1f) }
    var offset by remember(imageUrl) { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var imageIntrinsicSize by remember(imageUrl) { mutableStateOf(Size.Unspecified) }

    val previewRequest = remember(imageUrl, context) {
        ImageRequest.Builder(context)
            .data(imageUrl)
            .size(coil.size.Size.ORIGINAL)
            .precision(Precision.EXACT)
            .scale(Scale.FIT)
            .crossfade(false)
            .build()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.94f))
            .onSizeChanged { containerSize = it }
            .pointerInput(imageUrl) {
                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    val downTime = System.currentTimeMillis()
                    val startPosition = firstDown.position
                    var maxPointerCount = 1
                    var movedBeyondSlop = false
                    val touchSlop = viewConfiguration.touchSlop

                    do {
                        val event = awaitPointerEvent()
                        val currentPointerCount = event.changes.size
                        if (currentPointerCount > maxPointerCount) {
                            maxPointerCount = currentPointerCount
                        }

                        val canceled = event.changes.any { it.isConsumed }
                        if (!canceled) {
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()

                            if (!movedBeyondSlop) {
                                val centroidSize = event.calculateCentroidSize(useCurrent = false)
                                val zoomMotion = kotlin.math.abs(1f - zoomChange) * centroidSize
                                val distanceFromStart = (event.changes.first().position - startPosition).getDistance()
                                if (currentPointerCount > 1 || zoomMotion > touchSlop || distanceFromStart > touchSlop) {
                                    movedBeyondSlop = true
                                }
                            }

                            if (currentPointerCount > 1 || (movedBeyondSlop && scale > 1.01f)) {
                                val oldScale = scale
                                val newScale = (oldScale * zoomChange).coerceIn(0.6f, 5f)
                                val effectiveZoom = if (oldScale > 0f) newScale / oldScale else 1f
                                scale = newScale

                                if (newScale > 1f) {
                                    val centroid = event.calculateCentroid(useCurrent = false)
                                    val center = Offset(containerSize.width / 2f, containerSize.height / 2f)
                                    val rawOffset = if (
                                        currentPointerCount > 1 &&
                                        centroid.isSpecified &&
                                        containerSize.width > 0 &&
                                        containerSize.height > 0
                                    ) {
                                        offset * effectiveZoom + (centroid - center) * (1f - effectiveZoom) + panChange
                                    } else {
                                        offset + panChange
                                    }
                                    offset = clampPreviewOffset(
                                        rawOffset = rawOffset,
                                        scale = newScale,
                                        containerSize = containerSize,
                                        imageIntrinsicSize = imageIntrinsicSize
                                    )
                                } else {
                                    offset = Offset.Zero
                                }

                                event.changes.forEach { change ->
                                    if (change.positionChanged()) {
                                        change.consume()
                                    }
                                }
                            }
                        }
                    } while (event.changes.any { it.pressed })

                    if (scale < 1f) {
                        scale = 1f
                        offset = Offset.Zero
                    }
                    val elapsed = System.currentTimeMillis() - downTime
                    if (maxPointerCount == 1 && !movedBeyondSlop && elapsed < 500L) {
                        onDismiss()
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        SubcomposeAsyncImage(
            model = previewRequest,
            contentDescription = "评论大图预览",
            contentScale = ContentScale.Fit,
            loading = {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        color = ConceptPrimary,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(30.dp)
                    )
                }
            },
            error = {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.BrokenImage,
                        contentDescription = "图片加载失败",
                        tint = Color.White.copy(alpha = 0.5f),
                        modifier = Modifier.size(40.dp)
                    )
                }
            },
            success = { state ->
                val drawable = state.result.drawable
                val iw = drawable.intrinsicWidth.toFloat()
                val ih = drawable.intrinsicHeight.toFloat()
                val resolvedSize = if (iw > 0f && ih > 0f) {
                    Size(iw, ih)
                } else {
                    state.painter.intrinsicSize
                }
                if (resolvedSize.isSpecified && imageIntrinsicSize != resolvedSize) {
                    imageIntrinsicSize = resolvedSize
                }
                Image(
                    painter = state.painter,
                    contentDescription = "评论大图预览",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            translationX = offset.x
                            translationY = offset.y
                        }
                )
            },
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
internal fun CommentComposerBottomBar(
    barBg: Color,
    elevatedBg: Color,
    primaryText: Color,
    subText: Color,
    currentUserAvatar: String,
    replyTarget: Pair<String, String>?,
    onClearReplyTarget: () -> Unit,
    commentInputText: String,
    onInputChange: (String) -> Unit,
    showEmojiBar: Boolean,
    onToggleEmojiBar: () -> Unit,
    placeholderOverride: String? = null,
    onSend: (onFinished: () -> Unit) -> Unit
) {
    val quickEmojis = remember {
        listOf("😊", "😂", "😭", "😍", "🥺", "👍", "❤️", "🌹", "🎧", "🎵", "🔥", "✨", "👏", "🥳", "😎", "🙏")
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(barBg)
            .navigationBarsPadding()
    ) {
        AnimatedVisibility(
            visible = replyTarget != null,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            replyTarget?.let { (_, targetUser) ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(ConceptPrimary.copy(alpha = 0.14f))
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Reply,
                            contentDescription = null,
                            tint = ConceptPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "回复 @$targetUser",
                            color = ConceptPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "取消回复",
                        tint = ConceptPrimary,
                        modifier = Modifier
                            .size(18.dp)
                            .softClickable { onClearReplyTarget() }
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = showEmojiBar,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                quickEmojis.forEach { emoji ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = elevatedBg,
                        modifier = Modifier.softClickable {
                            onInputChange(commentInputText + emoji)
                        }
                    ) {
                        Text(
                            text = emoji,
                            fontSize = 18.sp,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val avatarToUse = currentUserAvatar.ifBlank {
                VipManager.accounts.state.value.profile?.avatarUrl ?: ""
            }
            if (avatarToUse.isNotBlank()) {
                AsyncImage(
                    model = rememberOptimizedAsyncImageModel(rawUrl = avatarToUse, sizePx = 112, targetCdnSize = "150"),
                    contentDescription = "用户头像",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                )
            } else {
                Surface(
                    modifier = Modifier.size(34.dp),
                    shape = CircleShape,
                    color = elevatedBg
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Person,
                            contentDescription = "用户头像",
                            tint = subText,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            TextField(
                value = commentInputText,
                onValueChange = onInputChange,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp, max = 96.dp),
                placeholder = {
                    Text(
                        text = placeholderOverride
                            ?: if (replyTarget != null) "回复 @${replyTarget.second}..." else "分享你的听歌感受...",
                        color = subText.copy(alpha = 0.7f),
                        fontSize = 13.sp
                    )
                },
                trailingIcon = {
                    IconButton(onClick = onToggleEmojiBar, modifier = Modifier.size(32.dp)) {
                        Icon(
                            imageVector = Icons.Rounded.SentimentSatisfiedAlt,
                            contentDescription = "表情",
                            tint = if (showEmojiBar) ConceptPrimary else subText.copy(alpha = 0.75f),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                },
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = elevatedBg,
                    unfocusedContainerColor = elevatedBg,
                    focusedTextColor = primaryText,
                    unfocusedTextColor = primaryText,
                    cursorColor = ConceptPrimary,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent
                ),
                shape = RoundedCornerShape(22.dp)
            )

            Spacer(modifier = Modifier.width(8.dp))

            var isSendingLocked by remember { mutableStateOf(false) }
            LaunchedEffect(commentInputText) {
                // 无论清空还是修改文本均解除发送锁，避免前一次异常残留锁死
                isSendingLocked = false
            }
            IconButton(
                onClick = {
                    if (!isSendingLocked && commentInputText.isNotBlank()) {
                        isSendingLocked = true
                        onSend {
                            isSendingLocked = false
                        }
                    }
                },
                enabled = commentInputText.isNotBlank() && !isSendingLocked,
                modifier = Modifier
                    .size(40.dp)
                    .background(
                        color = if (commentInputText.isNotBlank() && !isSendingLocked) ConceptPrimary else elevatedBg,
                        shape = CircleShape
                    )
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Send,
                    contentDescription = "发布",
                    tint = if (commentInputText.isNotBlank() && !isSendingLocked) Color.White else subText,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}
