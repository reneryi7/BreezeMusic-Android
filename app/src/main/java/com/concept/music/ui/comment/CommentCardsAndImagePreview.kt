package com.concept.music.ui.comment

import androidx.compose.animation.*
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.concept.music.data.model.KugouCommentEmojiParser
import com.concept.music.data.model.SongComment
import androidx.compose.ui.graphics.FilterQuality
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable

/**
 * 1~4 级多级集群分支评论节点 (MultiLevelClusterReplyNode)：
 * - Level 1 (一级评论): 连接在最左侧的一级主分支线上；
 * - Level 2 (二级评论): 从一级评论分支延伸出二级主分支线；
 * - Level 3 (三级评论): 从二级评论分支延伸出三级子分支线；
 * - Level 4 (四级评论): 从三级评论分支延伸出四级子分支线。
 */
@Composable
internal fun MultiLevelClusterReplyNode(
    item: FloorTreeVisualItem.ClusterCommentRow,
    canDelete: Boolean = false,
    interactionEnabled: Boolean = true,
    onDeleteClick: (() -> Unit)? = null,
    onReplyClick: () -> Unit,
    onLikeClick: () -> Unit,
    onOpenConversation: (() -> Unit)? = null,
    onPreviewImage: (String) -> Unit
) {
    val reply = item.comment
    val maxInlineLevel = if (com.concept.music.BuildConfig.IS_TABLET_FLAVOR) 7 else 4
    val level = item.level.coerceIn(1, maxInlineLevel)
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant
    val elevatedColor = conceptElevatedSurfaceColor()
    val cardBg = conceptFloatingCardColor()

    val levelColors = remember {
        listOf(
            ConceptPrimary,         // 1级主分支：主题青蓝
            Color(0xFF38BDF8),      // 2级子集群：天青蓝
            Color(0xFFA78BFA),      // 3级子集群：星云紫
            Color(0xFFFBBF24),      // 4级分支：流光金
            Color(0xFF34D399),      // 5级分支：极光翡翠
            Color(0xFFF472B6),      // 6级分支：珊瑚粉霞
            Color(0xFFFB923C)       // 7级深层分支：琥珀暖橙
        )
    }
    val branchAccent = levelColors[(level - 1).coerceIn(0, levelColors.lastIndex)]
    val stepIndentDp = if (maxInlineLevel > 4) 16.dp else 20.dp
    val canvasWidth = 30.dp + stepIndentDp * (level - 1)

    // 零 IntrinsicSize.Min 二次测量 + drawWithCache 缓存 Path/Brush：直接将树形分支线绘在内容区左侧背景层，消除评论列表滚动双重 Measure 卡顿
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .drawWithCache {
                val strokeWidthPx = 1.6.dp.toPx()
                val baseStartX = 8.dp.toPx()
                val stepPx = stepIndentDp.toPx()
                val curveRadius = 8.dp.toPx()
                val branchY = 20.dp.toPx()
                val canvasWidthPx = canvasWidth.toPx()
                val curTrunkX = baseStartX + (level - 1) * stepPx
                val dotX = canvasWidthPx - 5.dp.toPx()
                val spineColor = branchAccent.copy(alpha = 0.42f)
                val continueOwnSpine = !item.isLastSibling
                val branchPath = Path().apply {
                    moveTo(curTrunkX, branchY - curveRadius)
                    quadraticBezierTo(curTrunkX, branchY, curTrunkX + curveRadius, branchY)
                    lineTo(dotX, branchY)
                }
                val branchBrush = Brush.horizontalGradient(
                    colors = listOf(spineColor, branchAccent.copy(alpha = 0.82f)),
                    startX = curTrunkX,
                    endX = dotX
                )
                val branchStroke = Stroke(width = strokeWidthPx, cap = StrokeCap.Round)
                onDrawBehind {
                    for (d in 1 until level) {
                        val keepDrawing = item.activeParentTrunks.getOrNull(d - 1) ?: false
                        if (keepDrawing) {
                            val parentX = baseStartX + (d - 1) * stepPx
                            val parentColor = levelColors[(d - 1).coerceIn(0, levelColors.lastIndex)].copy(alpha = 0.30f)
                            drawLine(
                                color = parentColor,
                                start = Offset(parentX, 0f),
                                end = Offset(parentX, size.height),
                                strokeWidth = strokeWidthPx,
                                cap = StrokeCap.Round
                            )
                        }
                    }
                    drawLine(
                        color = spineColor,
                        start = Offset(curTrunkX, 0f),
                        end = Offset(curTrunkX, if (continueOwnSpine) size.height else branchY - curveRadius),
                        strokeWidth = strokeWidthPx,
                        cap = StrokeCap.Round
                    )
                    if (level == 1 && item.isFirstInSubBranch) {
                        drawCircle(
                            color = branchAccent.copy(alpha = 0.6f),
                            radius = 2.4.dp.toPx(),
                            center = Offset(curTrunkX, 2.dp.toPx())
                        )
                    }
                    drawPath(
                        path = branchPath,
                        brush = branchBrush,
                        style = branchStroke
                    )
                    drawCircle(
                        color = branchAccent.copy(alpha = 0.22f),
                        radius = 5.2.dp.toPx(),
                        center = Offset(dotX, branchY)
                    )
                    drawCircle(
                        color = branchAccent,
                        radius = 3.2.dp.toPx(),
                        center = Offset(dotX, branchY)
                    )
                    drawCircle(
                        color = cardBg,
                        radius = 1.4.dp.toPx(),
                        center = Offset(dotX, branchY)
                    )
                    if (item.hasChildBranchBelow && level < maxInlineLevel) {
                        val childTrunkX = baseStartX + level * stepPx
                        val childColor = levelColors[level.coerceIn(0, levelColors.lastIndex)].copy(alpha = 0.40f)
                        drawLine(
                            color = childColor,
                            start = Offset(childTrunkX, branchY + 4.dp.toPx()),
                            end = Offset(childTrunkX, size.height),
                            strokeWidth = strokeWidthPx,
                            cap = StrokeCap.Round
                        )
                    }
                }
            }
            .padding(start = canvasWidth)
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = elevatedColor,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 3.dp, bottom = 5.dp)
                .border(
                    width = 0.6.dp,
                    color = branchAccent.copy(alpha = if (level == 1) 0.12f else 0.22f),
                    shape = RoundedCornerShape(14.dp)
                )
                .then(
                    if (interactionEnabled) {
                        Modifier.softCardClickable(shape = RoundedCornerShape(14.dp), onClick = onReplyClick)
                    } else {
                        Modifier
                    }
                )
        ) {
            Column(modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (reply.userAvatar.isNotBlank()) {
                        AsyncImage(
                            model = rememberOptimizedAsyncImageModel(rawUrl = reply.userAvatar, sizePx = 112, targetCdnSize = "150"),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text(
                        text = reply.userName,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = branchAccent,
                            fontSize = 12.sp
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )

                    if (reply.ipLocation.isNotBlank()) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "IP:${reply.ipLocation}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = subText.copy(alpha = 0.7f),
                                fontSize = 9.5.sp
                            ),
                            maxLines = 1
                        )
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    Text(
                        text = reply.timeFormatted,
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = subText.copy(alpha = 0.62f),
                            fontSize = 9.5.sp
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    val replyLikeScale by animateFloatAsState(
                        targetValue = if (reply.isLiked) 1.18f else 1f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMedium
                        ),
                        label = "replyLikeScale"
                    )
                    if (canDelete && onDeleteClick != null) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(32.dp)
                                .softClickable(onClick = onDeleteClick)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "删除回复",
                                tint = subText.copy(alpha = 0.72f),
                                modifier = Modifier.size(15.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    if (interactionEnabled) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .softClickable(onClick = onLikeClick)
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        ) {
                            Icon(
                                imageVector = if (reply.isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                contentDescription = "点赞",
                                tint = if (reply.isLiked) Color(0xFFFF5252) else subText.copy(alpha = 0.6f),
                                modifier = Modifier
                                    .size(13.dp)
                                    .then(
                                        if (replyLikeScale != 1f) {
                                            Modifier.graphicsLayer {
                                                scaleX = replyLikeScale
                                                scaleY = replyLikeScale
                                            }
                                        } else Modifier
                                    )
                            )
                            if (reply.likeCount > 0) {
                                Spacer(modifier = Modifier.width(2.dp))
                                Text(
                                    text = formatCommentLikeCount(reply.likeCount),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = subText,
                                        fontSize = 10.sp
                                    )
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                val cleanBodyText = remember(reply.content) { KugouCommentEmojiParser.formatContent(reply.content) }
                val annotatedContent = remember(cleanBodyText, level, item.replyToUser, branchAccent) {
                    buildAnnotatedString {
                        if (level >= 2 && !item.replyToUser.isNullOrBlank()) {
                            append("回复 ")
                            withStyle(SpanStyle(color = branchAccent, fontWeight = FontWeight.SemiBold)) {
                                append("@${item.replyToUser}")
                            }
                            append("：")
                        }
                        append(cleanBodyText)
                    }
                }

                Text(
                    text = annotatedContent,
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = primaryText.copy(alpha = 0.93f),
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                )

                if (reply.images.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    CommentImagesGrid(
                        images = reply.images,
                        onImageClick = onPreviewImage
                    )
                }

                // 四级评论若有对话上下文，支持一键「查看对话」
                if (level == maxInlineLevel && onOpenConversation != null && !item.hasChildBranchBelow) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .softClickable(onClick = onOpenConversation)
                            .padding(vertical = 2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Forum,
                            contentDescription = null,
                            tint = branchAccent,
                            modifier = Modifier.size(12.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "查看对话 >",
                            color = branchAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

/**
 * 超过四级评论后的「查看对话」分支入口节点 (MultiLevelDeepDialogueEntryNode)：
 * 当评论回复深度超过 4 级时，为保证手机小屏幕阅读体验，不再继续向右缩进分支线，
 * 而是展示此标识按钮，点击后进入平铺式完整多级对话界面。
 */
@Composable
internal fun MultiLevelDeepDialogueEntryNode(
    item: FloorTreeVisualItem.ViewDeepDialogueBadgeRow,
    onClick: () -> Unit
) {
    val maxInlineLevel = if (com.concept.music.BuildConfig.IS_TABLET_FLAVOR) 7 else 4
    val level = item.level.coerceIn(1, maxInlineLevel)
    val stepIndentDp = if (maxInlineLevel > 4) 16.dp else 20.dp
    val canvasWidth = 30.dp + stepIndentDp * (level - 1)
    val levelColors = remember {
        listOf(
            ConceptPrimary,
            Color(0xFF38BDF8),
            Color(0xFFA78BFA),
            Color(0xFFFBBF24),
            Color(0xFF34D399),
            Color(0xFFF472B6),
            Color(0xFFFB923C)
        )
    }
    val badgeAccent = Color(0xFFFBBF24)

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(
            modifier = Modifier
                .width(canvasWidth)
                .height(34.dp)
        ) {
            val strokeWidthPx = 1.6.dp.toPx()
            val baseStartX = 8.dp.toPx()
            val stepPx = stepIndentDp.toPx()
            val curveRadius = 8.dp.toPx()
            val branchY = 17.dp.toPx()

            for (d in 1 until level) {
                val keepDrawing = item.activeParentTrunks.getOrNull(d - 1) ?: false
                if (keepDrawing) {
                    val parentX = baseStartX + (d - 1) * stepPx
                    val parentColor = levelColors[(d - 1).coerceIn(0, levelColors.lastIndex)].copy(alpha = 0.30f)
                    drawLine(
                        color = parentColor,
                        start = Offset(parentX, 0f),
                        end = Offset(parentX, size.height),
                        strokeWidth = strokeWidthPx,
                        cap = StrokeCap.Round
                    )
                }
            }

            val curTrunkX = baseStartX + (level - 1) * stepPx
            val dotX = size.width - 5.dp.toPx()
            val branchPath = Path().apply {
                moveTo(curTrunkX, 0f)
                lineTo(curTrunkX, branchY - curveRadius)
                quadraticBezierTo(curTrunkX, branchY, curTrunkX + curveRadius, branchY)
                lineTo(dotX, branchY)
            }
            drawPath(
                path = branchPath,
                color = badgeAccent.copy(alpha = 0.55f),
                style = Stroke(width = strokeWidthPx, cap = StrokeCap.Round)
            )
            drawCircle(
                color = badgeAccent,
                radius = 2.8.dp.toPx(),
                center = Offset(dotX, branchY)
            )
        }

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = badgeAccent.copy(alpha = 0.14f),
            modifier = Modifier
                .padding(vertical = 3.dp)
                .border(0.8.dp, badgeAccent.copy(alpha = 0.38f), RoundedCornerShape(12.dp))
                .softCardClickable(shape = RoundedCornerShape(12.dp), onClick = onClick)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Forum,
                    contentDescription = null,
                    tint = badgeAccent,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "查看对话 (还有 ${item.hiddenDeepReplyCount} 条深层回复)",
                    color = badgeAccent,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Spacer(modifier = Modifier.width(2.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = badgeAccent,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}

@Composable
internal fun RootCommentCard(
    comment: SongComment,
    isDark: Boolean,
    enableLike: Boolean = true,
    enableFloorDetail: Boolean = true,
    canDelete: Boolean = false,
    onOpenAllRepliesFloor: () -> Unit,
    onReplyRoot: () -> Unit,
    onReplySub: (replyId: String, replyUserName: String) -> Unit,
    onLikeComment: (commentId: String) -> Unit,
    onDeleteClick: (() -> Unit)? = null,
    onPreviewImage: (String) -> Unit
) {
    val primaryText = MaterialTheme.colorScheme.onSurface
    val cardColor = conceptFloatingCardColor()

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = cardColor,
        shadowElevation = 0.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            CommentUserHeaderRow(
                comment = comment,
                isDark = isDark,
                isFloorOwner = false,
                enableLike = enableLike,
                canDelete = canDelete,
                onDeleteClick = onDeleteClick,
                onLikeClick = { onLikeComment(comment.id) }
            )

            Spacer(modifier = Modifier.height(8.dp))

            val formattedRootContent = remember(comment.content) {
                KugouCommentEmojiParser.formatContent(comment.content)
            }
            Text(
                text = formattedRootContent,
                style = MaterialTheme.typography.bodyMedium.copy(
                    color = primaryText.copy(alpha = 0.93f),
                    fontSize = 14.sp,
                    lineHeight = 21.sp
                ),
                modifier = Modifier.padding(start = 48.dp)
            )

            if (comment.images.isNotEmpty()) {
                Spacer(modifier = Modifier.height(8.dp))
                CommentImagesGrid(
                    images = comment.images,
                    onImageClick = onPreviewImage,
                    modifier = Modifier.padding(start = 48.dp)
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            val totalRepliesCount = maxOf(comment.replyCount, comment.replies.size)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 48.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (enableFloorDetail && totalRepliesCount > 0 && comment.replies.isEmpty()) {
                    Text(
                        text = "查看全部 $totalRepliesCount 条回复 >",
                        color = ConceptPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .softClickable(onClick = onOpenAllRepliesFloor)
                            .padding(vertical = 4.dp)
                    )
                } else {
                    Spacer(modifier = Modifier.width(1.dp))
                }

                TextButton(
                    onClick = onReplyRoot,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Reply,
                        contentDescription = null,
                        tint = ConceptPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(text = "回复", color = ConceptPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }

            // 主评论卡片下方默认预览前 3 条回复（严格限定为直接回复层主本人的 1 级评论，绝不展示 2 级及往后的评论）
            if (enableFloorDetail && (comment.replies.isNotEmpty() || totalRepliesCount > 0)) {
                val level1Replies = remember(comment.id, comment.userName, comment.content, comment.replies) {
                    comment.replies.filter { isLevel1DirectReply(rootComment = comment, reply = it) }
                }
                val visibleReplies = remember(level1Replies) { level1Replies.take(3) }
                val hasMoreReplies = totalRepliesCount > visibleReplies.size || comment.replies.size > visibleReplies.size

                if (visibleReplies.isNotEmpty() || hasMoreReplies) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Column(modifier = Modifier.padding(start = 18.dp)) {
                        visibleReplies.forEachIndexed { index, reply ->
                            val isFirst = index == 0
                            val isLast = index == visibleReplies.lastIndex
                            // 1 级评论直接回复层主，通过 hideReplyToPrefix 跳过前缀，避免滚动期间每帧 reply.copy() 对象分配
                            TreeBranchReplyNode(
                                reply = reply,
                                hideReplyToPrefix = true,
                                isFirstNode = isFirst,
                                isLastNode = isLast,
                                hasMoreNodesBelow = isLast && hasMoreReplies,
                                onReplyClick = { onReplySub(reply.id, reply.userName) },
                                onLikeClick = { onLikeComment(reply.id) },
                                onPreviewImage = onPreviewImage
                            )
                        }

                        if (hasMoreReplies) {
                            TreeBranchViewAllNode(
                                totalCount = maxOf(totalRepliesCount, comment.replies.size),
                                onClick = onOpenAllRepliesFloor
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CommentUserHeaderRow(
    comment: SongComment,
    isDark: Boolean,
    isFloorOwner: Boolean,
    enableLike: Boolean = true,
    canDelete: Boolean = false,
    onDeleteClick: (() -> Unit)? = null,
    onLikeClick: () -> Unit
) {
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant
    val elevatedColor = conceptElevatedSurfaceColor()

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top
    ) {
        val rootAvatarModel = rememberOptimizedAsyncImageModel(rawUrl = comment.userAvatar, sizePx = 120, targetCdnSize = "150")
        if (rootAvatarModel != null) {
            AsyncImage(
                model = rootAvatarModel,
                contentDescription = null,
                filterQuality = FilterQuality.Low,
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape),
                contentScale = ContentScale.Crop
            )
        } else {
            Surface(
                modifier = Modifier.size(38.dp),
                shape = CircleShape,
                color = elevatedColor
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Person,
                        contentDescription = null,
                        tint = subText,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = comment.userName,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        color = primaryText,
                        fontSize = 14.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (isFloorOwner) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Surface(
                        color = ConceptPrimary.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(
                            text = "楼主",
                            color = ConceptPrimary,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
                if (comment.vipLevel > 0) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Surface(
                        color = VipGold.copy(alpha = 0.2f),
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(
                            text = "VIP",
                            color = if (isDark) VipGold else Color(0xFFB87900),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                }
                if (comment.isHot) {
                    Spacer(modifier = Modifier.width(6.dp))
                    Surface(
                        color = Color(0xFFFF5252).copy(alpha = 0.16f),
                        shape = RoundedCornerShape(4.dp)
                    ) {
                        Text(
                            text = "热评",
                            color = Color(0xFFFF5252),
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = comment.timeFormatted,
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = subText.copy(alpha = 0.78f),
                        fontSize = 11.sp
                    )
                )
                if (comment.ipLocation.isNotBlank()) {
                    Text(
                        text = "IP属地：${comment.ipLocation}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = subText.copy(alpha = 0.72f),
                            fontSize = 11.sp
                        )
                    )
                }
            }
        }

        val likeScale by animateFloatAsState(
            targetValue = if (comment.isLiked) 1.18f else 1f,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium
            ),
            label = "rootLikeScale"
        )
        val likeTint by animateColorAsState(
            targetValue = if (comment.isLiked) Color(0xFFFF5252) else subText.copy(alpha = 0.7f),
            animationSpec = tween(200),
            label = "rootLikeTint"
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (canDelete && onDeleteClick != null) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(38.dp)
                        .softClickable(onClick = onDeleteClick)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "删除评论",
                        tint = subText.copy(alpha = 0.72f),
                        modifier = Modifier.size(17.dp)
                    )
                }
                if (enableLike || comment.likeCount > 0) {
                    Spacer(modifier = Modifier.width(12.dp))
                }
            }
            if (enableLike) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .softClickable(onClick = onLikeClick)
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = if (comment.isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = "点赞",
                        tint = likeTint,
                        modifier = Modifier
                            .size(16.dp)
                            .then(
                                if (likeScale != 1f) {
                                    Modifier.graphicsLayer {
                                        scaleX = likeScale
                                        scaleY = likeScale
                                    }
                                } else Modifier
                            )
                    )
                    if (comment.likeCount > 0) {
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = formatCommentLikeCount(comment.likeCount),
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = if (comment.isLiked) Color(0xFFFF5252) else subText,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        )
                    }
                }
            } else if (comment.likeCount > 0) {
                Text(
                    text = "${formatCommentLikeCount(comment.likeCount)} 赞",
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = subText.copy(alpha = 0.65f),
                        fontSize = 11.sp
                    ),
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                )
            }
        }
    }
}

/**
 * 主评论卡片内嵌前 3 条一级回复分支节点 (TreeBranchReplyNode)
 */
@Composable
private fun TreeBranchReplyNode(
    reply: SongComment,
    hideReplyToPrefix: Boolean = false,
    isFirstNode: Boolean = false,
    isLastNode: Boolean,
    hasMoreNodesBelow: Boolean = false,
    canDelete: Boolean = false,
    onDeleteClick: (() -> Unit)? = null,
    onReplyClick: () -> Unit,
    onLikeClick: () -> Unit,
    onPreviewImage: (String) -> Unit
) {
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant
    val elevatedColor = conceptElevatedSurfaceColor()
    val cardBg = conceptFloatingCardColor()
    val branchAccent = ConceptPrimary

    // 零 IntrinsicSize.Min 二次测量 + drawWithCache 缓存分支曲线与渐变画刷
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp)
            .drawWithCache {
                val spineColor = branchAccent.copy(alpha = 0.36f)
                val strokeWidthPx = 1.6.dp.toPx()
                val startX = 8.dp.toPx()
                val curveRadius = 9.dp.toPx()
                val branchY = 20.dp.toPx()
                val canvasW = 34.dp.toPx()
                val dotX = canvasW - 5.dp.toPx()
                val topY = if (isFirstNode) -4.dp.toPx() else 0f
                val continueSpine = !isLastNode || hasMoreNodesBelow
                val branchPath = Path().apply {
                    moveTo(startX, branchY - curveRadius)
                    quadraticBezierTo(startX, branchY, startX + curveRadius, branchY)
                    lineTo(dotX, branchY)
                }
                val branchBrush = Brush.horizontalGradient(
                    colors = listOf(spineColor, branchAccent.copy(alpha = 0.75f)),
                    startX = startX,
                    endX = dotX
                )
                val branchStroke = Stroke(width = strokeWidthPx, cap = StrokeCap.Round)
                onDrawBehind {
                    drawLine(
                        color = spineColor,
                        start = Offset(startX, topY),
                        end = Offset(startX, if (continueSpine) size.height + 4.dp.toPx() else branchY - curveRadius),
                        strokeWidth = strokeWidthPx,
                        cap = StrokeCap.Round
                    )
                    if (isFirstNode) {
                        drawCircle(
                            color = branchAccent.copy(alpha = 0.55f),
                            radius = 2.4.dp.toPx(),
                            center = Offset(startX, 0f)
                        )
                    }
                    drawPath(
                        path = branchPath,
                        brush = branchBrush,
                        style = branchStroke
                    )
                    drawCircle(
                        color = branchAccent.copy(alpha = 0.22f),
                        radius = 5.5.dp.toPx(),
                        center = Offset(dotX, branchY)
                    )
                    drawCircle(
                        color = branchAccent,
                        radius = 3.4.dp.toPx(),
                        center = Offset(dotX, branchY)
                    )
                    drawCircle(
                        color = cardBg,
                        radius = 1.5.dp.toPx(),
                        center = Offset(dotX, branchY)
                    )
                }
            }
            .padding(start = 34.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = elevatedColor,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp)
                .softCardClickable(shape = RoundedCornerShape(14.dp), onClick = onReplyClick)
        ) {
            Column(modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (reply.userAvatar.isNotBlank()) {
                        AsyncImage(
                            model = rememberOptimizedAsyncImageModel(rawUrl = reply.userAvatar, sizePx = 112, targetCdnSize = "150"),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(20.dp)
                                .clip(CircleShape)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Text(
                        text = reply.userName,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontWeight = FontWeight.Bold,
                            color = ConceptPrimary,
                            fontSize = 12.sp
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )

                    if (reply.ipLocation.isNotBlank()) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "IP属地：${reply.ipLocation}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = subText.copy(alpha = 0.7f),
                                fontSize = 10.sp
                            )
                        )
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    Text(
                        text = reply.timeFormatted,
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = subText.copy(alpha = 0.65f),
                            fontSize = 10.sp
                        ),
                        maxLines = 1,
                        modifier = Modifier.weight(1f)
                    )

                    val replyLikeScale by animateFloatAsState(
                        targetValue = if (reply.isLiked) 1.18f else 1f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioMediumBouncy,
                            stiffness = Spring.StiffnessMedium
                        ),
                        label = "replyLikeScale"
                    )
                    if (canDelete && onDeleteClick != null) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(32.dp)
                                .softClickable(onClick = onDeleteClick)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "删除回复",
                                tint = subText.copy(alpha = 0.72f),
                                modifier = Modifier.size(15.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .softClickable(onClick = onLikeClick)
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        Icon(
                            imageVector = if (reply.isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = "点赞",
                            tint = if (reply.isLiked) Color(0xFFFF5252) else subText.copy(alpha = 0.6f),
                            modifier = Modifier
                                .size(13.dp)
                                .then(
                                    if (replyLikeScale != 1f) {
                                        Modifier.graphicsLayer {
                                            scaleX = replyLikeScale
                                            scaleY = replyLikeScale
                                        }
                                    } else Modifier
                                )
                        )
                        if (reply.likeCount > 0) {
                            Spacer(modifier = Modifier.width(2.dp))
                            Text(
                                text = formatCommentLikeCount(reply.likeCount),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = subText,
                                    fontSize = 10.sp
                                )
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                val formattedReplyText = remember(reply.content) { KugouCommentEmojiParser.formatContent(reply.content) }
                val effectiveReplyUser = if (hideReplyToPrefix) null else reply.replyUserName
                val annotatedContent = remember(formattedReplyText, effectiveReplyUser) {
                    buildAnnotatedString {
                        if (!effectiveReplyUser.isNullOrBlank()) {
                            append("回复 ")
                            withStyle(SpanStyle(color = ConceptPrimary, fontWeight = FontWeight.SemiBold)) {
                                append("@$effectiveReplyUser")
                            }
                            append("：")
                        }
                        append(formattedReplyText)
                    }
                }

                Text(
                    text = annotatedContent,
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = primaryText.copy(alpha = 0.92f),
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                )

                if (reply.images.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    CommentImagesGrid(
                        images = reply.images,
                        onImageClick = onPreviewImage
                    )
                }
            }
        }
    }
}

/**
 * 分支连线末端节点：「查看全部 X 条回复 >」（点击平滑进入独立楼中楼页面）
 */
@Composable
private fun TreeBranchViewAllNode(
    totalCount: Int,
    onClick: () -> Unit
) {
    val branchAccent = ConceptPrimary
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(
            modifier = Modifier
                .width(34.dp)
                .height(32.dp)
        ) {
            val spineColor = branchAccent.copy(alpha = 0.36f)
            val strokeWidthPx = 1.6.dp.toPx()
            val startX = 8.dp.toPx()
            val curveRadius = 9.dp.toPx()
            val branchY = 16.dp.toPx()
            val dotX = size.width - 5.dp.toPx()

            val branchPath = Path().apply {
                moveTo(startX, 0f)
                lineTo(startX, branchY - curveRadius)
                quadraticBezierTo(startX, branchY, startX + curveRadius, branchY)
                lineTo(dotX, branchY)
            }
            drawPath(
                path = branchPath,
                color = spineColor,
                style = Stroke(width = strokeWidthPx, cap = StrokeCap.Round)
            )
            drawCircle(
                color = branchAccent,
                radius = 2.8.dp.toPx(),
                center = Offset(dotX, branchY)
            )
        }

        Surface(
            shape = RoundedCornerShape(12.dp),
            color = ConceptPrimary.copy(alpha = 0.12f),
            modifier = Modifier
                .padding(vertical = 2.dp)
                .softCardClickable(shape = RoundedCornerShape(12.dp), onClick = onClick)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
            ) {
                Text(
                    text = "查看全部 $totalCount 条回复",
                    color = ConceptPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.width(2.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                    contentDescription = null,
                    tint = ConceptPrimary,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}
