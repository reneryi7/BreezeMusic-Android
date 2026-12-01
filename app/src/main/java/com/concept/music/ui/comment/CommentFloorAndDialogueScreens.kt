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
 * 独立楼中楼评论详情页 (点击“查看全部 X 条回复”后进入的独立页面)：
 * 1. 采用 1~4 级树状集群分支线设计（一级主分支线 -> 二级子分支线 -> 三级分支 -> 四级分支）；
 * 2. 超过四级的深层回复显示「查看对话」标识，点击进入平铺对话页查看完整上下文；
 * 3. 自动分页拉取全部可用回复，并在加载完毕后将顶部/标题/底部数量与界面内实际评论数量严格对齐。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommentFloorDetailScreen(
    song: Song?,
    rootComment: SongComment,
    currentUserAvatar: String = "",
    currentUserId: String = "",
    onBack: () -> Unit,
    onOpenConversationChain: (CommentConversationChain) -> Unit = {},
    onSyncReplyCount: (actualCount: Int, latestReplies: List<SongComment>) -> Unit = { _, _ -> },
    onPostReply: (content: String, replyToCommentId: String?, replyToUserName: String?, onResult: (Boolean, String) -> Unit) -> Unit,
    onLikeComment: (commentId: String) -> Unit,
    onDeleteComment: ((commentId: String, tid: String?, onResult: (Boolean, String) -> Unit) -> Unit)? = null,
    onPreviewImage: (String) -> Unit
) {
    val context = LocalContext.current
    val isDark = LocalIsDarkTheme.current
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant
    val elevatedBg = conceptElevatedSurfaceColor()
    val cardColor = conceptFloatingCardColor()
    val barBg = conceptSheetContainerColor()
    val scope = rememberCoroutineScope()

    var floorReplies by remember(rootComment.id) { mutableStateOf(rootComment.replies) }
    var floorPage by remember(rootComment.id) { mutableIntStateOf(1) }
    var floorLoading by remember(rootComment.id) { mutableStateOf(false) }
    var floorHasMore by remember(rootComment.id) {
        mutableStateOf(rootComment.replyCount > rootComment.replies.size || rootComment.replies.isEmpty())
    }
    var replyTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var inputText by remember { mutableStateOf("") }
    var showEmojiBar by remember { mutableStateOf(false) }
    var pendingDeleteReply by remember { mutableStateOf<SongComment?>(null) }

    LaunchedEffect(rootComment.replies) {
        if (rootComment.replies.isNotEmpty()) {
            val incomingById = rootComment.replies.associateBy { it.id }
            val updatedExisting = floorReplies.map { old -> incomingById[old.id] ?: old }
            val existingIds = updatedExisting.map { it.id }.toHashSet()
            val brandNew = rootComment.replies.filter { it.id !in existingIds }
            val merged = updatedExisting + brandNew
            if (merged != floorReplies) {
                floorReplies = merged
            }
        }
    }

    fun fetchFloorReplies(page: Int) {
        if (song == null || floorLoading) return
        floorLoading = true
        scope.launch {
            val fetched = runCatching {
                VipManager.music.songCommentReplies(
                    song = song,
                    commentId = rootComment.id,
                    page = page,
                    pageSize = 30,
                    specialChildId = rootComment.specialChildId
                )
            }.getOrDefault(emptyList())
            val prevSize = floorReplies.size
            val merged = (if (page == 1) rootComment.replies + fetched else floorReplies + fetched).distinctBy { it.id }
            val addedCount = merged.size - prevSize
            floorReplies = merged
            floorPage = page
            val moreAvailable = fetched.isNotEmpty() && (addedCount > 0 || page == 1) &&
                merged.size < maxOf(rootComment.replyCount, merged.size + (if (fetched.size >= 15) 1 else 0))
            floorHasMore = moreAvailable
            floorLoading = false
        }
    }

    LaunchedEffect(rootComment.id) {
        fetchFloorReplies(1)
    }

    val listState = rememberLazyListState()
    val shouldLoadMore by remember {
        derivedStateOf {
            val layoutInfo = listState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            totalItems > 0 && lastVisible >= totalItems - 5
        }
    }
    LaunchedEffect(shouldLoadMore, floorHasMore, floorLoading, floorReplies.size) {
        if (shouldLoadMore && floorHasMore && !floorLoading && floorReplies.isNotEmpty()) {
            fetchFloorReplies(floorPage + 1)
        }
    }

    // 构建 1~4 级树状分支集群
    val treeResult = remember(rootComment.id, rootComment.content, rootComment.userName, floorReplies) {
        buildFloorClusterTree(rootComment, floorReplies)
    }

    // 当服务端全部可用分页加载完毕后，将界面显示的全部评论数与实际加载到的树节点数严格同步，消除标题与列表条数不一致
    val actualLoadedCount = maxOf(floorReplies.size, treeResult.totalReplyCountInTree)
    val effectiveTotalCount = if (!floorHasMore && !floorLoading && actualLoadedCount > 0) {
        actualLoadedCount
    } else {
        maxOf(rootComment.replyCount, actualLoadedCount)
    }

    LaunchedEffect(floorHasMore, floorLoading, actualLoadedCount) {
        if (!floorHasMore && !floorLoading && actualLoadedCount > 0 && actualLoadedCount != rootComment.replyCount) {
            onSyncReplyCount(actualLoadedCount, floorReplies)
        }
    }

    val isFloorTopBarScrolled by remember { derivedStateOf { listState.canScrollBackward } }

    ConceptStageBackground(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                com.concept.music.ui.theme.ConceptScrollAwareTopBarContainer(
                    isScrolled = isFloorTopBarScrolled
                ) {
                TopAppBar(
                    modifier = Modifier.statusBarsPadding(),
                    windowInsets = WindowInsets(0, 0, 0, 0),
                    title = {
                        Column {
                            Text(
                                text = "评论回复详情 ($effectiveTotalCount)",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    color = primaryText,
                                    fontSize = 16.sp
                                )
                            )
                            if (song != null) {
                                Text(
                                    text = "${song.title} · ${song.artist}",
                                    color = subText,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "返回评论列表",
                                tint = primaryText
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
                    commentInputText = inputText,
                    onInputChange = { inputText = it },
                    showEmojiBar = showEmojiBar,
                    onToggleEmojiBar = { showEmojiBar = !showEmojiBar },
                    placeholderOverride = if (replyTarget != null) "回复 @${replyTarget?.second}..." else "回复楼主 @${rootComment.userName}...",
                    onSend = { onFinished ->
                        val content = inputText.trim()
                        if (content.isNotBlank()) {
                            val targetCommentId = replyTarget?.first ?: rootComment.id
                            val targetUserName = replyTarget?.second ?: rootComment.userName
                            onPostReply(content, targetCommentId, targetUserName) { ok, msg ->
                                onFinished()
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                if (ok) {
                                    inputText = ""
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
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                // 1. 楼主原评置顶卡片
                item(key = "floor_root_${rootComment.id}", contentType = "floor_root") {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = cardColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            CommentUserHeaderRow(
                                comment = rootComment,
                                isDark = isDark,
                                isFloorOwner = true,
                                onLikeClick = { onLikeComment(rootComment.id) }
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = KugouCommentEmojiParser.formatContent(rootComment.content),
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    color = primaryText.copy(alpha = 0.94f),
                                    fontSize = 14.5.sp,
                                    lineHeight = 22.sp
                                ),
                                modifier = Modifier.padding(start = 48.dp)
                            )
                            if (rootComment.images.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                CommentImagesGrid(
                                    images = rootComment.images,
                                    onImageClick = onPreviewImage,
                                    modifier = Modifier.padding(start = 48.dp)
                                )
                            }
                        }
                    }
                }

                // 2. 全部回复标题栏
                item(key = "floor_section_header", contentType = "floor_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "全部回复 ($effectiveTotalCount)",
                            color = primaryText,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "点击任意评论即可回复",
                            color = subText.copy(alpha = 0.72f),
                            fontSize = 11.5.sp
                        )
                    }
                }

                // 3. 1~4 级多级集群分支树渲染
                itemsIndexed(
                    items = treeResult.visualItems,
                    key = { idx, item -> "${item.key}_$idx" },
                    contentType = { _, item ->
                        when (item) {
                            is FloorTreeVisualItem.ClusterCommentRow -> "cluster_comment_row"
                            is FloorTreeVisualItem.ViewDeepDialogueBadgeRow -> "deep_dialogue_badge_row"
                        }
                    }
                ) { _, visualItem ->
                    when (visualItem) {
                        is FloorTreeVisualItem.ClusterCommentRow -> {
                            val canDeleteSub = onDeleteComment != null &&
                                currentUserId.isNotBlank() &&
                                visualItem.comment.userId.isNotBlank() &&
                                visualItem.comment.userId == currentUserId
                            MultiLevelClusterReplyNode(
                                item = visualItem,
                                canDelete = canDeleteSub,
                                onDeleteClick = if (canDeleteSub) {
                                    { pendingDeleteReply = visualItem.comment }
                                } else null,
                                onReplyClick = {
                                    replyTarget = visualItem.comment.id to visualItem.comment.userName
                                },
                                onLikeClick = { onLikeComment(visualItem.comment.id) },
                                onOpenConversation = visualItem.directConversationChain?.let { chain ->
                                    { onOpenConversationChain(chain) }
                                },
                                onPreviewImage = onPreviewImage
                            )
                        }
                        is FloorTreeVisualItem.ViewDeepDialogueBadgeRow -> {
                            MultiLevelDeepDialogueEntryNode(
                                item = visualItem,
                                onClick = { onOpenConversationChain(visualItem.conversationChain) }
                            )
                        }
                    }
                }

                item(key = "floor_footer", contentType = "floor_footer") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        if (floorLoading) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = ConceptPrimary,
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp
                                )
                                Text("正在同步楼层回复...", color = subText.copy(alpha = 0.7f), fontSize = 12.sp)
                            }
                        } else if (treeResult.visualItems.isEmpty()) {
                            Text("暂无更多回复", color = subText.copy(alpha = 0.5f), fontSize = 12.sp)
                        } else if (!floorHasMore) {
                            Text(
                                text = "— 已显示全部 $effectiveTotalCount 条回复 —",
                                color = subText.copy(alpha = 0.5f),
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        }
    }

    pendingDeleteReply?.let { delTarget ->
        AlertDialog(
            onDismissRequest = { pendingDeleteReply = null },
            title = { Text("删除回复", fontWeight = FontWeight.Bold) },
            text = { Text("确定要删除这条回复吗？删除后将无法恢复。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteReply = null
                        val tid = delTarget.rootId?.takeIf { it.isNotBlank() && it != delTarget.id } ?: rootComment.id
                        onDeleteComment?.invoke(delTarget.id, tid) { ok, msg ->
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            if (ok) {
                                val updated = floorReplies.filterNot { it.id == delTarget.id }
                                floorReplies = updated
                                onSyncReplyCount(updated.size, updated)
                            }
                        }
                    }
                ) {
                    Text("确认删除", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteReply = null }) {
                    Text("取消")
                }
            }
        )
    }
}

/**
 * 超过四级评论点击「查看对话」进入的完整多级评论对话界面 (CommentConversationDetailScreen)：
 * 不再使用树状分支线显示，改为清爽的常见平铺评论列表设计，完整展示该集群下的全部多级互动对话。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CommentConversationDetailScreen(
    song: Song?,
    conversation: CommentConversationChain,
    currentUserAvatar: String,
    onBack: () -> Unit,
    onPostReply: (content: String, replyToCommentId: String?, replyToUserName: String?, onResult: (Boolean, String) -> Unit) -> Unit,
    onLikeComment: (commentId: String) -> Unit,
    onPreviewImage: (String) -> Unit
) {
    val context = LocalContext.current
    val isDark = LocalIsDarkTheme.current
    val primaryText = MaterialTheme.colorScheme.onSurface
    val subText = MaterialTheme.colorScheme.onSurfaceVariant
    val elevatedBg = conceptElevatedSurfaceColor()
    val cardColor = conceptFloatingCardColor()
    val barBg = conceptSheetContainerColor()

    var replyTarget by remember { mutableStateOf<Pair<String, String>?>(null) }
    var inputText by remember { mutableStateOf("") }
    var showEmojiBar by remember { mutableStateOf(false) }
    var localAppendedReplies by remember(conversation.id) { mutableStateOf<List<Pair<SongComment, Int>>>(emptyList()) }
    val effectiveDialogueList = remember(conversation.dialogueList, localAppendedReplies) {
        val baseIds = conversation.dialogueList.map { it.first.id }.toHashSet()
        conversation.dialogueList + localAppendedReplies.filter { it.first.id !in baseIds }
    }

    val convListState = rememberLazyListState()
    val isConvTopBarScrolled by remember { derivedStateOf { convListState.canScrollBackward } }

    ConceptStageBackground(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            modifier = Modifier
                .fillMaxSize()
                .imePadding(),
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                com.concept.music.ui.theme.ConceptScrollAwareTopBarContainer(
                    isScrolled = isConvTopBarScrolled
                ) {
                TopAppBar(
                    modifier = Modifier.statusBarsPadding(),
                    windowInsets = WindowInsets(0, 0, 0, 0),
                    title = {
                        Column {
                            Text(
                                text = "查看对话 (${effectiveDialogueList.size})",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.ExtraBold,
                                    color = primaryText,
                                    fontSize = 16.sp
                                )
                            )
                            Text(
                                text = conversation.title,
                                color = subText,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "返回楼层详情",
                                tint = primaryText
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
                    commentInputText = inputText,
                    onInputChange = { inputText = it },
                    showEmojiBar = showEmojiBar,
                    onToggleEmojiBar = { showEmojiBar = !showEmojiBar },
                    placeholderOverride = if (replyTarget != null) {
                        "回复 @${replyTarget?.second}..."
                    } else {
                        "回复对话发起人 @${conversation.rootClusterComment.userName}..."
                    },
                    onSend = { onFinished ->
                        val content = inputText.trim()
                        if (content.isNotBlank()) {
                            val targetId = replyTarget?.first ?: conversation.rootClusterComment.id
                            val targetUser = replyTarget?.second ?: conversation.rootClusterComment.userName
                            onPostReply(content, targetId, targetUser) { ok, msg ->
                                onFinished()
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                if (ok) {
                                    val profile = VipManager.accounts.state.value.profile
                                    val appended = SongComment(
                                        id = "local_conv_${System.currentTimeMillis()}",
                                        userId = VipManager.accounts.state.value.currentId.orEmpty(),
                                        userName = profile?.nickname ?: "我",
                                        userAvatar = currentUserAvatar.ifBlank { profile?.avatarUrl.orEmpty() },
                                        content = content,
                                        timeFormatted = "刚刚",
                                        parentId = targetId,
                                        replyUserName = targetUser
                                    )
                                    val nextLevel = (effectiveDialogueList.maxOfOrNull { it.second } ?: 1) + 1
                                    localAppendedReplies = localAppendedReplies + (appended to nextLevel)
                                    inputText = ""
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
            LazyColumn(
                state = convListState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                itemsIndexed(
                    items = effectiveDialogueList,
                    key = { idx, (cmt, _) -> "conv_item_${cmt.id}_$idx" },
                    contentType = { _, _ -> "conv_dialogue_item" }
                ) { idx, (cmt, _) ->
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = cardColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .softCardClickable(shape = RoundedCornerShape(16.dp)) {
                                replyTarget = cmt.id to cmt.userName
                            }
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (cmt.userAvatar.isNotBlank()) {
                                    AsyncImage(
                                        model = rememberOptimizedAsyncImageModel(rawUrl = cmt.userAvatar, sizePx = 112, targetCdnSize = "150"),
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                    )
                                } else {
                                    Surface(
                                        modifier = Modifier.size(36.dp),
                                        shape = CircleShape,
                                        color = elevatedBg
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Rounded.Person,
                                                contentDescription = null,
                                                tint = subText,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.width(10.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = cmt.userName,
                                            color = primaryText,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (idx == 0) {
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Surface(
                                                shape = RoundedCornerShape(4.dp),
                                                color = ConceptPrimary.copy(alpha = 0.16f)
                                            ) {
                                                Text(
                                                    text = "层主",
                                                    color = ConceptPrimary,
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                                )
                                            }
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            text = cmt.timeFormatted,
                                            color = subText.copy(alpha = 0.75f),
                                            fontSize = 11.sp
                                        )
                                        if (cmt.ipLocation.isNotBlank()) {
                                            Text(
                                                text = "IP属地：${cmt.ipLocation}",
                                                color = subText.copy(alpha = 0.7f),
                                                fontSize = 11.sp
                                            )
                                        }
                                    }
                                }

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .softClickable { onLikeComment(cmt.id) }
                                        .padding(horizontal = 6.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        imageVector = if (cmt.isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                                        contentDescription = "点赞",
                                        tint = if (cmt.isLiked) Color(0xFFFF5252) else subText.copy(alpha = 0.7f),
                                        modifier = Modifier.size(16.dp)
                                    )
                                    if (cmt.likeCount > 0) {
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = formatCommentLikeCount(cmt.likeCount),
                                            color = if (cmt.isLiked) Color(0xFFFF5252) else subText,
                                            fontSize = 11.sp
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            val cleanBody = KugouCommentEmojiParser.formatContent(cmt.content)
                            val displayAnnotated = buildAnnotatedString {
                                if (idx > 0 && !cmt.replyUserName.isNullOrBlank()) {
                                    append("回复 ")
                                    withStyle(SpanStyle(color = ConceptPrimary, fontWeight = FontWeight.SemiBold)) {
                                        append("@${cmt.replyUserName}")
                                    }
                                    append("：")
                                }
                                append(cleanBody)
                            }
                            Text(
                                text = displayAnnotated,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    color = primaryText.copy(alpha = 0.94f),
                                    fontSize = 14.sp,
                                    lineHeight = 21.sp
                                ),
                                modifier = Modifier.padding(start = 46.dp)
                            )

                            if (cmt.images.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                CommentImagesGrid(
                                    images = cmt.images,
                                    onImageClick = onPreviewImage,
                                    modifier = Modifier.padding(start = 46.dp)
                                )
                            }
                        }
                    }
                }

                item(key = "conv_footer", contentType = "conv_footer") {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "— 已展示完整对话 (${effectiveDialogueList.size} 条) —",
                            color = subText.copy(alpha = 0.5f),
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }
    }
}
