package com.concept.music.ui.comment

import android.widget.Toast
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.concept.music.data.kugou.deleteComment
import com.concept.music.data.kugou.fetchResourceCommentReplies
import com.concept.music.data.kugou.fetchResourceComments
import com.concept.music.data.kugou.likeResourceComment
import com.concept.music.data.kugou.postResourceComment
import com.concept.music.data.model.CommentTargetType
import com.concept.music.data.model.Song
import com.concept.music.data.model.SongComment
import com.concept.music.data.vip.VipManager
import com.concept.music.ui.components.extractCoverMeshColors
import com.concept.music.ui.components.resolveCachedCoverPaletteSync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 歌单 / 专辑通用评论页：
 * 完整对齐歌曲评论区体验（最热/最新排序切换、分页加载、楼中楼 1~4 级树状分支与「查看对话」、
 * 首页一级回复预览预取、主评与楼层点赞、多级楼层回复以及删除自己评论能力）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResourceCommentsScreen(
    targetType: CommentTargetType,
    resourceId: String,
    resourceTitle: String,
    resourceSubtitle: String = "",
    resourceCoverUrl: String = "",
    dynamicCoverAccentEnabled: Boolean = true,
    isBackHandlerEnabled: Boolean = true,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val accountState by VipManager.accounts.state.collectAsStateWithLifecycle()
    val currentUserId = accountState.currentId.orEmpty()
    val currentUserAvatar = accountState.profile?.avatarUrl.orEmpty()

    var commentType by remember(targetType, resourceId) { mutableStateOf("hot") }
    var comments by remember(targetType, resourceId) { mutableStateOf<List<SongComment>>(emptyList()) }
    var totalCount by remember(targetType, resourceId) { mutableIntStateOf(0) }
    var loading by remember(targetType, resourceId) { mutableStateOf(false) }
    var errorMsg by remember(targetType, resourceId) { mutableStateOf<String?>(null) }
    var page by remember(targetType, resourceId) { mutableIntStateOf(1) }
    var hasMore by remember(targetType, resourceId) { mutableStateOf(true) }
    val loadJobRef = remember(targetType, resourceId) { arrayOfNulls<Job>(1) }
    val replyJobs = remember(targetType, resourceId) { mutableMapOf<String, Job>() }
    val inFlightReplyIds = remember(targetType, resourceId) { mutableSetOf<String>() }

    fun cancelInFlightReplyJobs() {
        replyJobs.values.forEach { it.cancel() }
        replyJobs.clear()
        inFlightReplyIds.clear()
    }

    // 预热歌单/专辑封面动态色板，保障与歌曲评论区一致的低饱和动态主题视觉体验
    LaunchedEffect(resourceCoverUrl, dynamicCoverAccentEnabled) {
        val url = resourceCoverUrl.trim()
        if (dynamicCoverAccentEnabled && url.isNotBlank() && resolveCachedCoverPaletteSync(url) == null) {
            withContext(Dispatchers.IO) {
                runCatching { extractCoverMeshColors(context, url) }
            }
        }
    }

    fun loadPage(targetPage: Int, reset: Boolean, activeType: String = commentType) {
        if (!reset && (loading || !hasMore)) return
        if (reset) {
            loadJobRef[0]?.cancel()
            loadJobRef[0] = null
            cancelInFlightReplyJobs()
        }
        // 使用 CoroutineStart.LAZY 先赋 loadJobRef[0] 再启动，杜绝同步快速返回时 finally 早于赋值执行导致 loading 永久卡死
        val launched = scope.launch(start = CoroutineStart.LAZY) {
            val selfJob = coroutineContext[Job]
            loading = true
            errorMsg = null
            if (reset) {
                page = 1
                hasMore = true
            }
            try {
                val (cnt, list) = VipManager.music.fetchResourceComments(
                    targetType = targetType,
                    resourceId = resourceId,
                    type = activeType,
                    page = targetPage,
                    pageSize = 30
                )
                val prevCount = if (reset) 0 else comments.size
                val merged = if (reset) list else (comments + list).distinctBy { it.id }
                comments = merged
                totalCount = maxOf(cnt, merged.size)
                page = targetPage
                hasMore = list.size >= 8 && (reset || merged.size > prevCount)
            } catch (e: CancellationException) {
                throw e
            } catch (err: Throwable) {
                hasMore = false
                if (comments.isEmpty()) {
                    errorMsg = err.message?.takeIf { it.isNotBlank() } ?: "评论加载失败，请稍后重试"
                }
            } finally {
                if (loadJobRef[0] === selfJob) {
                    loadJobRef[0] = null
                    loading = false
                }
            }
        }
        loadJobRef[0] = launched
        launched.start()
    }

    LaunchedEffect(targetType, resourceId, commentType) {
        loadPage(targetPage = 1, reset = true, activeType = commentType)
    }

    DisposableEffect(targetType, resourceId) {
        onDispose {
            loadJobRef[0]?.cancel()
            loadJobRef[0] = null
            cancelInFlightReplyJobs()
        }
    }

    val pseudoSong = remember(targetType, resourceId, resourceTitle, resourceSubtitle, resourceCoverUrl) {
        Song(
            id = "${targetType.name.lowercase()}_$resourceId",
            title = resourceTitle.ifBlank { if (targetType == CommentTargetType.ALBUM) "专辑评论" else "歌单评论" },
            artist = resourceSubtitle.ifBlank { if (targetType == CommentTargetType.ALBUM) "专辑评论区" else "歌单评论区" },
            coverUrl = resourceCoverUrl
        )
    }

    CommentsScreen(
        song = pseudoSong,
        comments = comments,
        totalCount = totalCount,
        loading = loading,
        currentType = commentType,
        hasMore = hasMore,
        currentUserAvatar = currentUserAvatar,
        currentUserId = currentUserId,
        headerTag = if (targetType == CommentTargetType.ALBUM) "专辑评论" else "歌单评论",
        enableLike = true,
        enableFloorDetail = true,
        dynamicCoverAccentEnabled = dynamicCoverAccentEnabled,
        errorMessage = errorMsg,
        onRetry = { loadPage(targetPage = 1, reset = true) },
        isBackHandlerEnabled = isBackHandlerEnabled,
        onBack = onBack,
        onTabSelected = { newType ->
            if (commentType != newType) {
                loadJobRef[0]?.cancel()
                loadJobRef[0] = null
                cancelInFlightReplyJobs()
                comments = emptyList()
                loading = false
                hasMore = true
                page = 1
                commentType = newType
            }
        },
        onLoadMore = {
            if (hasMore && !loading) {
                loadPage(targetPage = page + 1, reset = false)
            }
        },
        onRefresh = {
            loadPage(targetPage = 1, reset = true)
        },
        onLoadReplies = { commentId ->
            if (commentId.isNotBlank() && inFlightReplyIds.add(commentId)) {
                val targetSpecialChildId = comments.firstOrNull { it.id == commentId }?.specialChildId.orEmpty()
                val reqTab = commentType
                val job = scope.launch {
                    try {
                        val replies = try {
                            withContext(Dispatchers.IO) {
                                VipManager.music.fetchResourceCommentReplies(
                                    targetType = targetType,
                                    resourceId = resourceId,
                                    commentId = commentId,
                                    page = 1,
                                    pageSize = 30,
                                    specialChildId = targetSpecialChildId,
                                    fastPreviewOnly = true
                                )
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            emptyList()
                        }
                        if (replies.isNotEmpty() && commentType == reqTab) {
                            comments = comments.map { cmt ->
                                if (cmt.id == commentId) {
                                    val mergedReplies = (cmt.replies + replies).distinctBy { it.id }
                                    cmt.copy(
                                        replies = mergedReplies,
                                        replyCount = maxOf(cmt.replyCount, mergedReplies.size)
                                    )
                                } else cmt
                            }
                        }
                    } finally {
                        replyJobs.remove(commentId)
                        inFlightReplyIds.remove(commentId)
                    }
                }
                replyJobs[commentId] = job
            }
        },
        onFetchFloorReplies = { rootCmt, floorPage, floorPageSize ->
            withContext(Dispatchers.IO) {
                VipManager.music.fetchResourceCommentReplies(
                    targetType = targetType,
                    resourceId = resourceId,
                    commentId = rootCmt.id,
                    page = floorPage,
                    pageSize = floorPageSize,
                    specialChildId = rootCmt.specialChildId,
                    fastPreviewOnly = false
                )
            }
        },
        onSyncReplyCount = { commentId, actualCount, latestReplies ->
            if (commentId.isNotBlank() && actualCount >= 0) {
                comments = comments.map { cmt ->
                    if (cmt.id == commentId) {
                        val mergedReplies = if (!latestReplies.isNullOrEmpty()) {
                            (cmt.replies + latestReplies).distinctBy { it.id }
                        } else cmt.replies
                        cmt.copy(
                            replyCount = actualCount,
                            replies = mergedReplies
                        )
                    } else cmt
                }
            }
        },
        onPostComment = { content, replyToId, replyToUser, onResult ->
            scope.launch {
                runCatching {
                    val directRoot = replyToId?.let { id -> comments.firstOrNull { it.id == id } }
                    val parentRoot = directRoot ?: replyToId?.let { id ->
                        comments.firstOrNull { root -> root.replies.any { r -> r.id == id } }
                    }
                    val targetSubReply = if (directRoot == null && replyToId != null) {
                        parentRoot?.replies?.firstOrNull { it.id == replyToId }
                    } else null

                    val created = VipManager.music.postResourceComment(
                        targetType = targetType,
                        resourceId = resourceId,
                        resourceName = resourceTitle,
                        content = content,
                        replyToCommentId = replyToId,
                        replyToUserName = replyToUser,
                        rootCommentId = parentRoot?.id ?: replyToId,
                        replyToContent = targetSubReply?.content
                    )
                    val updatedList = if (parentRoot != null) {
                        comments.map { item ->
                            if (item.id == parentRoot.id) {
                                val enrichedReply = created.copy(
                                    parentId = replyToId,
                                    rootId = parentRoot.id,
                                    replyTargetCommentId = if (replyToId != null && replyToId != parentRoot.id) replyToId else null
                                )
                                item.copy(
                                    replyCount = item.replyCount + 1,
                                    replies = item.replies + enrichedReply
                                )
                            } else item
                        }
                    } else {
                        listOf(created) + comments
                    }
                    comments = updatedList
                    totalCount = maxOf(totalCount + 1, comments.size)
                    onResult(true, if (replyToId != null) "回复已实时同步至云端" else "评论已发布并同步至云端")
                }.onFailure { err ->
                    onResult(false, err.message ?: "发布失败，请稍后重试")
                }
            }
        },
        onLikeComment = { commentId ->
            if (currentUserId.isBlank()) {
                Toast.makeText(context, "请先登录酷狗账号后再点赞", Toast.LENGTH_SHORT).show()
            } else {
                var nextLikedState: Boolean? = null
                var targetSpecialId = ""
                comments = comments.map { comment ->
                    if (comment.id == commentId) {
                        val nextLiked = !comment.isLiked
                        nextLikedState = nextLiked
                        targetSpecialId = comment.specialChildId
                        val delta = if (nextLiked) 1 else -1
                        comment.copy(
                            isLiked = nextLiked,
                            likeCount = (comment.likeCount + delta).coerceAtLeast(0)
                        )
                    } else {
                        val updatedReplies = comment.replies.map { reply ->
                            if (reply.id == commentId) {
                                val nextLiked = !reply.isLiked
                                nextLikedState = nextLiked
                                targetSpecialId = reply.specialChildId.ifBlank { comment.specialChildId }
                                val delta = if (nextLiked) 1 else -1
                                reply.copy(
                                    isLiked = nextLiked,
                                    likeCount = (reply.likeCount + delta).coerceAtLeast(0)
                                )
                            } else reply
                        }
                        comment.copy(replies = updatedReplies)
                    }
                }
                val liked = nextLikedState
                if (liked != null) {
                    val reqTab = commentType
                    scope.launch {
                        val ok = try {
                            withContext(Dispatchers.IO) {
                                VipManager.music.likeResourceComment(
                                    targetType = targetType,
                                    resourceId = resourceId,
                                    commentId = commentId,
                                    like = liked,
                                    specialChildId = targetSpecialId
                                )
                            }
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            false
                        }
                        if (!ok && commentType == reqTab) {
                            // 服务端拒绝或网络失败时精确回滚乐观状态，避免点赞计数永久失真
                            val revertDelta = if (liked) -1 else 1
                            comments = comments.map { comment ->
                                if (comment.id == commentId && comment.isLiked == liked) {
                                    comment.copy(
                                        isLiked = !liked,
                                        likeCount = (comment.likeCount + revertDelta).coerceAtLeast(0)
                                    )
                                } else {
                                    val revertedReplies = comment.replies.map { reply ->
                                        if (reply.id == commentId && reply.isLiked == liked) {
                                            reply.copy(
                                                isLiked = !liked,
                                                likeCount = (reply.likeCount + revertDelta).coerceAtLeast(0)
                                            )
                                        } else reply
                                    }
                                    comment.copy(replies = revertedReplies)
                                }
                            }
                        }
                    }
                }
            }
        },
        onDeleteComment = { cid, tid, onResult ->
            scope.launch {
                val ok = runCatching {
                    VipManager.music.deleteComment(
                        targetType = targetType,
                        targetId = resourceId,
                        commentId = cid,
                        tid = tid
                    )
                }.getOrDefault(false)
                if (ok) {
                    comments = comments
                        .filterNot { it.id == cid }
                        .map { item ->
                            if (item.replies.any { r -> r.id == cid }) {
                                val nextReplies = item.replies.filterNot { r -> r.id == cid }
                                item.copy(
                                    replies = nextReplies,
                                    replyCount = (item.replyCount - 1).coerceAtLeast(nextReplies.size)
                                )
                            } else item
                        }
                    totalCount = (totalCount - 1).coerceAtLeast(comments.size)
                    onResult(true, "评论已从云端删除")
                } else {
                    onResult(false, "删除失败，请稍后重试")
                }
            }
        }
    )
}
