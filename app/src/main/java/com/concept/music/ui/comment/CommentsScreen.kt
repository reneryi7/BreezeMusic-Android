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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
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
import androidx.compose.ui.graphics.TransformOrigin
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
import com.concept.music.ui.components.ConceptSoftFloatingVisibility
import com.concept.music.ui.components.conceptSoftPopupShadow
import com.concept.music.ui.components.rememberOptimizedAsyncImageModel
import com.concept.music.ui.components.smoothFastScrollToItem
import kotlinx.coroutines.flow.first
import com.concept.music.ui.theme.ConceptFluidRefreshIcon
import com.concept.music.ui.theme.ConceptMotion
import com.concept.music.ui.theme.ConceptPrimary
import com.concept.music.ui.theme.ConceptStageBackground
import com.concept.music.ui.theme.LocalIsDarkTheme
import com.concept.music.ui.theme.VipGold
import com.concept.music.ui.theme.conceptCategoryContentTransition
import com.concept.music.ui.theme.conceptElevatedSurfaceColor
import com.concept.music.ui.theme.conceptFloatingCardColor
import com.concept.music.ui.theme.conceptSheetContainerColor
import com.concept.music.ui.theme.softCardClickable
import com.concept.music.ui.theme.softClickable
import kotlinx.coroutines.launch

private val SmoothCommentSlideEasing = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)

internal fun formatCommentLikeCount(count: Int): String {
    return when {
        count <= 0 -> "0"
        count < 1_000 -> count.toString()
        count < 10_000 -> String.format(java.util.Locale.US, "%.1fk", count / 1000.0)
        else -> String.format(java.util.Locale.US, "%.1fw", count / 10000.0)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommentsScreen(
    song: Song?,
    comments: List<SongComment>,
    totalCount: Int = 0,
    loading: Boolean,
    currentType: String = "hot",
    hasMore: Boolean = true,
    currentUserAvatar: String = "",
    currentUserId: String = VipManager.accounts.state.value.currentId.orEmpty(),
    headerTag: String? = null,
    enableLike: Boolean = true,
    enableFloorDetail: Boolean = true,
    errorMessage: String? = null,
    onRetry: (() -> Unit)? = null,
    isBackHandlerEnabled: Boolean = true,
    onBack: () -> Unit,
    onTabSelected: (String) -> Unit = {},
    onLoadMore: () -> Unit = {},
    onRefresh: () -> Unit = {},
    onLoadReplies: (commentId: String) -> Unit = {},
    onSyncReplyCount: (commentId: String, actualCount: Int, latestReplies: List<SongComment>?) -> Unit = { _, _, _ -> },
    onPostComment: (content: String, replyToCommentId: String?, replyToUserName: String?, onResult: (Boolean, String) -> Unit) -> Unit = { _, _, _, cb -> cb(true, "评论已发布") },
    onLikeComment: (commentId: String) -> Unit = {},
    onDeleteComment: ((commentId: String, tid: String?, onResult: (Boolean, String) -> Unit) -> Unit)? = null
) {
    // 独立楼中楼详情页目标根评论 ID（仅以 ID 驱动页面开关，杜绝因 replies 异步刷新导致切换动画重复触发卡顿）
    var activeFloorCommentId by remember { mutableStateOf<String?>(null) }
    var lastOpenedFloorComment by remember { mutableStateOf<SongComment?>(null) }
    val activeFloorRootComment = remember(comments, activeFloorCommentId) {
        activeFloorCommentId?.let { id -> comments.find { it.id == id } }
    }
    LaunchedEffect(activeFloorRootComment) {
        if (activeFloorRootComment != null) {
            lastOpenedFloorComment = activeFloorRootComment
        }
    }
    // 超过四级评论点击「查看对话」进入的完整对话新页面（实时映射最新点赞与回复态）
    var activeConversationChainRaw by remember { mutableStateOf<CommentConversationChain?>(null) }
    val activeConversationChain = remember(activeConversationChainRaw, comments, activeFloorRootComment) {
        val raw = activeConversationChainRaw ?: return@remember null
        val livePool = buildList {
            comments.forEach { root ->
                add(root)
                addAll(root.replies)
            }
            activeFloorRootComment?.let { r ->
                add(r)
                addAll(r.replies)
            }
        }.associateBy { it.id }
        raw.copy(
            rootClusterComment = livePool[raw.rootClusterComment.id] ?: raw.rootClusterComment,
            dialogueList = raw.dialogueList.map { (item, level) -> (livePool[item.id] ?: item) to level }
        )
    }
    var previewImageUrl by remember { mutableStateOf<String?>(null) }

    BackHandler(enabled = isBackHandlerEnabled) {
        when {
            previewImageUrl != null -> previewImageUrl = null
            activeConversationChain != null -> activeConversationChainRaw = null
            activeFloorCommentId != null -> activeFloorCommentId = null
            else -> onBack()
        }
    }


    val context = LocalContext.current
    val isDark = LocalIsDarkTheme.current
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant
    val elevatedBg = conceptElevatedSurfaceColor()
    val barBg = conceptSheetContainerColor()
    val coroutineScope = rememberCoroutineScope()

    var replyTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var commentInputText by remember { mutableStateOf("") }
    var showEmojiBar by remember { mutableStateOf(false) }
    var pendingDeleteComment by remember { mutableStateOf<SongComment?>(null) }
    // 持久保持主评论列表滚动状态，从「查看全部回复」返回时 0ms 恢复原位不重排
    val listState = rememberLazyListState()

    val shouldLoadMore by remember {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            val lastVisibleIndex = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            totalItems > 0 && lastVisibleIndex >= totalItems - 5
        }
    }
    LaunchedEffect(shouldLoadMore, hasMore, loading, comments.size) {
        if (shouldLoadMore && hasMore && !loading && comments.isNotEmpty()) {
            onLoadMore()
        }
    }

    val showScrollToTop by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 4 }
    }

    // 方案 1A 真实暗幕压暗（彻底告别旧版 alpha = 0.48f 导致底层播放页透出的缺陷）
    val commentReducedMotion = com.concept.music.ui.theme.LocalReducedMotionEnabled.current
    val mainLayerScrimAlphaState = animateFloatAsState(
        targetValue = if (activeFloorCommentId != null) (if (isDark) 0.34f else 0.18f) else 0f,
        animationSpec = tween(durationMillis = if (commentReducedMotion) 80 else 280, easing = ConceptMotion.EmphasizedDecelerate),
        label = "mainCommentLayerScrim"
    )
    val floorLayerScrimAlphaState = animateFloatAsState(
        targetValue = if (activeConversationChain != null) (if (isDark) 0.34f else 0.18f) else 0f,
        animationSpec = tween(durationMillis = if (commentReducedMotion) 80 else 280, easing = ConceptMotion.EmphasizedDecelerate),
        label = "floorCommentLayerScrim"
    )

    Box(modifier = Modifier.fillMaxSize()) {
        // 第一层：主评论列表页（常驻底层，保持不透明舞台底色 + 真实黑色暗幕压暗）
        ConceptStageBackground(
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    drawContent()
                    val scrim = mainLayerScrimAlphaState.value
                    if (scrim > 0.005f) {
                        drawRect(color = Color.Black.copy(alpha = scrim))
                    }
                }
        ) {
            val isCommentsTopBarScrolled by remember { derivedStateOf { listState.canScrollBackward } }
            Scaffold(
                modifier = Modifier
                    .fillMaxSize()
                    .imePadding(),
                containerColor = Color.Transparent,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                topBar = {
                    com.concept.music.ui.theme.ConceptScrollAwareTopBarContainer(
                        isScrolled = isCommentsTopBarScrolled
                    ) {
                    TopAppBar(
                        modifier = Modifier.statusBarsPadding(),
                        windowInsets = WindowInsets(0, 0, 0, 0),
                        title = {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (song != null && song.coverUrl.isNotBlank()) {
                                    AsyncImage(
                                        model = rememberOptimizedAsyncImageModel(rawUrl = song.coverUrl, sizePx = 144, targetCdnSize = "150"),
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                } else if (song != null) {
                                    Surface(
                                        modifier = Modifier.size(38.dp),
                                        shape = RoundedCornerShape(10.dp),
                                        color = elevatedBg
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Rounded.MusicNote,
                                                contentDescription = null,
                                                tint = subText,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                }
                                val displayTotal = maxOf(totalCount, comments.size)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (song != null) {
                                            if (displayTotal > 0) "${song.title} (${formatCommentLikeCount(displayTotal)})" else song.title
                                        } else {
                                            if (displayTotal > 0) "歌曲评论 (${formatCommentLikeCount(displayTotal)})" else "歌曲评论"
                                        },
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            fontWeight = FontWeight.Bold,
                                            color = primaryText,
                                            fontSize = 15.sp
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (song != null) {
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            if (!headerTag.isNullOrBlank()) {
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = ConceptPrimary.copy(alpha = 0.14f)
                                                ) {
                                                    Text(
                                                        text = headerTag,
                                                        color = ConceptPrimary,
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                                    )
                                                }
                                            }
                                            Text(
                                                text = song.artist,
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    color = subText,
                                                    fontSize = 12.sp
                                                ),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        },
                        navigationIcon = {
                            IconButton(onClick = onBack) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                    contentDescription = "返回",
                                    tint = primaryText
                                )
                            }
                        },
                        actions = {
                            var commentRefreshSpin by remember { mutableIntStateOf(0) }
                            IconButton(onClick = {
                                commentRefreshSpin += 1
                                onRefresh()
                            }) {
                                ConceptFluidRefreshIcon(
                                    tint = ConceptPrimary,
                                    isRefreshing = loading,
                                    spinTrigger = commentRefreshSpin,
                                    modifier = Modifier.size(19.dp)
                                )
                            }
                        },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
                    )
                    }
                },
                bottomBar = {
                    CommentComposerBottomBar(
                        barBg = barBg,
                        elevatedBg = elevatedBg,
                        primaryText = primaryText,
                        subText = subText,
                        currentUserAvatar = currentUserAvatar,
                        replyTarget = replyTarget,
                        onClearReplyTarget = { replyTarget = null },
                        commentInputText = commentInputText,
                        onInputChange = { commentInputText = it },
                        showEmojiBar = showEmojiBar,
                        onToggleEmojiBar = { showEmojiBar = !showEmojiBar },
                        onSend = { onFinished ->
                            val content = commentInputText.trim()
                            if (content.isNotBlank()) {
                                onPostComment(content, replyTarget?.first, replyTarget?.second) { ok, msg ->
                                    onFinished()
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    if (ok) {
                                        commentInputText = ""
                                        replyTarget = null
                                        showEmojiBar = false
                                    }
                                }
                            } else {
                                onFinished()
                            }
                        }
                    )
                }
            ) { innerPadding ->
                val commAdaptive = com.concept.music.ui.theme.LocalConceptAdaptiveInfo.current
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Column(
                        modifier = Modifier
                            .then(
                                if (commAdaptive.isLargeScreenDevice) Modifier.widthIn(max = 860.dp) else Modifier
                            )
                            .fillMaxSize()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                FilterChip(
                                    selected = currentType == "hot",
                                    onClick = {
                                        if (currentType != "hot") {
                                            onTabSelected("hot")
                                            coroutineScope.launch { listState.scrollToItem(0) }
                                        }
                                    },
                                    label = {
                                        Text(
                                            text = "最热评论",
                                            fontSize = 12.5.sp,
                                            fontWeight = if (currentType == "hot") FontWeight.ExtraBold else FontWeight.Medium
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = ConceptPrimary.copy(alpha = 0.18f),
                                        selectedLabelColor = ConceptPrimary,
                                        containerColor = elevatedBg,
                                        labelColor = subText
                                    ),
                                    border = null,
                                    shape = RoundedCornerShape(16.dp)
                                )

                                FilterChip(
                                    selected = currentType == "new",
                                    onClick = {
                                        if (currentType != "new") {
                                            onTabSelected("new")
                                            coroutineScope.launch { listState.scrollToItem(0) }
                                        }
                                    },
                                    label = {
                                        Text(
                                            text = "最新评论",
                                            fontSize = 12.5.sp,
                                            fontWeight = if (currentType == "new") FontWeight.ExtraBold else FontWeight.Medium
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = ConceptPrimary.copy(alpha = 0.18f),
                                        selectedLabelColor = ConceptPrimary,
                                        containerColor = elevatedBg,
                                        labelColor = subText
                                    ),
                                    border = null,
                                    shape = RoundedCornerShape(16.dp)
                                )
                            }

                            Text(
                                text = when {
                                    !enableLike && !enableFloorDetail -> "暂不支持点赞与楼中楼展开"
                                    currentType == "hot" -> "按热度排序"
                                    else -> "按最新时间排序"
                                },
                                color = subText.copy(alpha = 0.72f),
                                fontSize = 11.5.sp
                            )
                        }

                        AnimatedContent(
                            targetState = currentType,
                            transitionSpec = {
                                conceptCategoryContentTransition(if (targetState == "new") 1 else -1)
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                                .clipToBounds(),
                            label = "commentsSortTabTransition"
                        ) { _ ->
                        val commentListPhase = when {
                            loading && comments.isEmpty() -> 0
                            errorMessage != null && comments.isEmpty() -> 1
                            comments.isEmpty() -> 2
                            else -> 3
                        }
                        Crossfade(
                            targetState = commentListPhase,
                            animationSpec = tween(durationMillis = 200),
                            label = "commentsPhaseCrossfade"
                        ) { phase ->
                        when (phase) {
                        0 -> {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                CircularProgressIndicator(color = ConceptPrimary, modifier = Modifier.size(36.dp))
                            }
                        }
                        1 -> {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.padding(horizontal = 24.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.CloudOff,
                                        contentDescription = null,
                                        tint = subText.copy(alpha = 0.5f),
                                        modifier = Modifier.size(48.dp)
                                    )
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Text(
                                        text = errorMessage ?: "加载失败",
                                        style = MaterialTheme.typography.bodyMedium.copy(color = subText),
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                    )
                                    Spacer(modifier = Modifier.height(12.dp))
                                    Button(
                                        onClick = { (onRetry ?: onRefresh).invoke() },
                                        shape = RoundedCornerShape(14.dp)
                                    ) {
                                        Text("重新加载", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        2 -> {
                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.Comment,
                                        contentDescription = null,
                                        tint = subText.copy(alpha = 0.4f),
                                        modifier = Modifier.size(56.dp)
                                    )
                                    Spacer(modifier = Modifier.height(12.dp))
                                    Text(
                                        text = "暂无评论，快来抢占沙发吧",
                                        style = MaterialTheme.typography.bodyMedium.copy(color = subText)
                                    )
                                }
                            }
                        }
                        else -> {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                itemsIndexed(
                                    items = comments,
                                    key = { idx, c -> "cmt_${c.id}_$idx" },
                                    contentType = { _, _ -> "root_comment_card" }
                                ) { _, comment ->
                                    LaunchedEffect(comment.id, comment.replyCount, comment.replies.size, enableFloorDetail) {
                                        if (enableFloorDetail && comment.replyCount > 0 && comment.replies.isEmpty()) {
                                            // 滑动零掉帧保护：若用户正在快速滑动评论列表，先防抖等待 180ms 并等待快速滚屏停歇，
                                            // 若评论项在高速滑屏中仅一闪而过则自动取消协程，避免滚屏中途并发数十个请求及高频回写重组
                                            if (listState.isScrollInProgress) {
                                                kotlinx.coroutines.delay(180L)
                                                androidx.compose.runtime.snapshotFlow { listState.isScrollInProgress }
                                                    .first { !it }
                                            }
                                            onLoadReplies(comment.id)
                                        }
                                    }

                                    RootCommentCard(
                                        comment = comment,
                                        isDark = isDark,
                                        enableLike = enableLike,
                                        enableFloorDetail = enableFloorDetail,
                                        canDelete = onDeleteComment != null &&
                                            currentUserId.isNotBlank() &&
                                            comment.userId.isNotBlank() &&
                                            comment.userId == currentUserId,
                                        onOpenAllRepliesFloor = {
                                            if (enableFloorDetail) {
                                                lastOpenedFloorComment = comment
                                                activeFloorCommentId = comment.id
                                                if (comment.replies.isEmpty()) {
                                                    onLoadReplies(comment.id)
                                                }
                                            }
                                        },
                                        onReplyRoot = {
                                            replyTarget = comment.id to comment.userName
                                        },
                                        onReplySub = { replyId, replyUserName ->
                                            replyTarget = replyId to replyUserName
                                        },
                                        onLikeComment = onLikeComment,
                                        onDeleteClick = { pendingDeleteComment = comment },
                                        onPreviewImage = { previewImageUrl = it }
                                    )
                                }

                                item(contentType = "comment_footer") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 14.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (loading) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                CircularProgressIndicator(
                                                    color = ConceptPrimary,
                                                    modifier = Modifier.size(18.dp),
                                                    strokeWidth = 2.dp
                                                )
                                                Text(
                                                    text = "正在加载更多评论...",
                                                    color = subText.copy(alpha = 0.7f),
                                                    fontSize = 12.sp
                                                )
                                            }
                                        } else if (!hasMore) {
                                            Text(
                                                text = "— 已展示全部评论 —",
                                                color = subText.copy(alpha = 0.5f),
                                                fontSize = 12.sp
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

                    ConceptSoftFloatingVisibility(
                        visible = showScrollToTop,
                        slideOffsetYDp = 14.dp,
                        initialScale = 0.84f,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(end = 18.dp, bottom = 18.dp)
                    ) { progressProvider ->
                        val scrollBtnDark = LocalIsDarkTheme.current
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .conceptSoftPopupShadow(
                                    cornerRadius = 21.dp,
                                    isDark = scrollBtnDark,
                                    ambientAlphaMultiplier = 0.92f,
                                    progressProvider = progressProvider
                                )
                        ) {
                            Surface(
                                onClick = {
                                    coroutineScope.launch { listState.smoothFastScrollToItem(0) }
                                },
                                shape = CircleShape,
                                color = ConceptPrimary,
                                shadowElevation = 0.dp,
                                modifier = Modifier
                                    .size(42.dp)
                                    .graphicsLayer {
                                        alpha = (progressProvider() * 1.45f).coerceIn(0f, 1f)
                                    }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.VerticalAlignTop,
                                        contentDescription = "返回顶部",
                                        tint = Color.White,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 第二层：独立楼中楼全部回复详情页（统一 M3 Expressive 420ms/360ms 轻盈融合推入）
        AnimatedVisibility(
            visible = activeFloorCommentId != null,
            modifier = Modifier
                .fillMaxSize()
                .zIndex(10f),
            enter = if (commentReducedMotion) {
                fadeIn(tween(90))
            } else {
                slideInHorizontally(
                    initialOffsetX = { fullWidth -> (fullWidth * 0.34f).toInt() },
                    animationSpec = tween(durationMillis = ConceptMotion.PAGE_ENTER_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                ) + scaleIn(
                    initialScale = 0.95f,
                    transformOrigin = TransformOrigin(0.82f, 0.5f),
                    animationSpec = tween(durationMillis = ConceptMotion.PAGE_ENTER_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                ) + fadeIn(tween(durationMillis = 300, delayMillis = 35, easing = ConceptMotion.EmphasizedDecelerate))
            },
            exit = if (commentReducedMotion) {
                fadeOut(tween(80))
            } else {
                slideOutHorizontally(
                    targetOffsetX = { fullWidth -> (fullWidth * 0.34f).toInt() },
                    animationSpec = tween(durationMillis = ConceptMotion.PAGE_EXIT_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                ) + scaleOut(
                    targetScale = 0.95f,
                    transformOrigin = TransformOrigin(0.82f, 0.5f),
                    animationSpec = tween(durationMillis = ConceptMotion.PAGE_EXIT_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                ) + fadeOut(tween(durationMillis = 210, easing = ConceptMotion.EmphasizedAccelerate))
            }
        ) {
            val floorComment = activeFloorRootComment ?: lastOpenedFloorComment
            if (floorComment != null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .drawWithContent {
                            drawContent()
                            val scrim = floorLayerScrimAlphaState.value
                            if (scrim > 0.005f) {
                                drawRect(color = Color.Black.copy(alpha = scrim))
                            }
                        }
                ) {
                    CommentFloorDetailScreen(
                        song = song,
                        rootComment = floorComment,
                        currentUserAvatar = currentUserAvatar,
                        currentUserId = currentUserId,
                        onBack = { activeFloorCommentId = null },
                        onOpenConversationChain = { chain -> activeConversationChainRaw = chain },
                        onSyncReplyCount = { actualCnt, latestReplies ->
                            onSyncReplyCount(floorComment.id, actualCnt, latestReplies)
                        },
                        onPostReply = { content, replyToId, replyToUser, onResult ->
                            onPostComment(content, replyToId ?: floorComment.id, replyToUser ?: floorComment.userName, onResult)
                        },
                        onLikeComment = onLikeComment,
                        onDeleteComment = onDeleteComment,
                        onPreviewImage = { previewImageUrl = it }
                    )
                }
            }
        }

        // 第三层：多级评论对话界面（缓存 lastConversationChain 彻底修复退场瞬闪 Bug，统一 M3 Expressive 420ms/360ms 轻盈融合推入）
        var lastConversationChain by remember { mutableStateOf<CommentConversationChain?>(null) }
        if (activeConversationChain != null) {
            lastConversationChain = activeConversationChain
        }
        AnimatedVisibility(
            visible = activeConversationChain != null,
            modifier = Modifier
                .fillMaxSize()
                .zIndex(20f),
            enter = if (commentReducedMotion) {
                fadeIn(tween(90))
            } else {
                slideInHorizontally(
                    initialOffsetX = { fullWidth -> (fullWidth * 0.34f).toInt() },
                    animationSpec = tween(durationMillis = ConceptMotion.PAGE_ENTER_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                ) + scaleIn(
                    initialScale = 0.95f,
                    transformOrigin = TransformOrigin(0.82f, 0.5f),
                    animationSpec = tween(durationMillis = ConceptMotion.PAGE_ENTER_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                ) + fadeIn(tween(durationMillis = 300, delayMillis = 35, easing = ConceptMotion.EmphasizedDecelerate))
            },
            exit = if (commentReducedMotion) {
                fadeOut(tween(80))
            } else {
                slideOutHorizontally(
                    targetOffsetX = { fullWidth -> (fullWidth * 0.34f).toInt() },
                    animationSpec = tween(durationMillis = ConceptMotion.PAGE_EXIT_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                ) + scaleOut(
                    targetScale = 0.95f,
                    transformOrigin = TransformOrigin(0.82f, 0.5f),
                    animationSpec = tween(durationMillis = ConceptMotion.PAGE_EXIT_DURATION_MS, easing = ConceptMotion.ExpressivePageEasing)
                ) + fadeOut(tween(durationMillis = 210, easing = ConceptMotion.EmphasizedAccelerate))
            }
        ) {
            val chain = activeConversationChain ?: lastConversationChain
            if (chain != null) {
                CommentConversationDetailScreen(
                    song = song,
                    conversation = chain,
                    currentUserAvatar = currentUserAvatar,
                    onBack = { activeConversationChainRaw = null },
                    onPostReply = { content, replyToId, replyToUser, onResult ->
                        onPostComment(content, replyToId, replyToUser, onResult)
                    },
                    onLikeComment = onLikeComment,
                    onPreviewImage = { previewImageUrl = it }
                )
            }
        }

        // 第四层：评论大图全屏预览层（支持原图比例展示、双指捏合放大缩小与平移、单击任意处自然退出）
        var lastPreviewImageUrl by remember { mutableStateOf<String?>(null) }
        if (previewImageUrl != null) {
            lastPreviewImageUrl = previewImageUrl
        }
        AnimatedVisibility(
            visible = previewImageUrl != null,
            modifier = Modifier
                .fillMaxSize()
                .zIndex(50f),
            enter = fadeIn(animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing)),
            exit = fadeOut(animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing))
        ) {
            val activeUrl = previewImageUrl ?: lastPreviewImageUrl
            if (activeUrl != null) {
                CommentImagePreviewDialog(
                    imageUrl = activeUrl,
                    onDismiss = { previewImageUrl = null }
                )
            }
        }

        // 删除自己评论的二次确认弹窗
        pendingDeleteComment?.let { target ->
            AlertDialog(
                onDismissRequest = { pendingDeleteComment = null },
                title = { Text("删除评论", fontWeight = FontWeight.Bold) },
                text = { Text("确定要删除这条评论吗？删除后将无法恢复。") },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val delTarget = target
                            pendingDeleteComment = null
                            onDeleteComment?.invoke(
                                delTarget.id,
                                delTarget.rootId?.takeIf { it.isNotBlank() && it != delTarget.id }
                            ) { _, msg ->
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        }
                    ) {
                        Text("确认删除", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingDeleteComment = null }) {
                        Text("取消")
                    }
                }
            )
        }
    }
}
