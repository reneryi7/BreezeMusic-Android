package com.concept.music.ui.comment

import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.concept.music.data.kugou.deleteComment
import com.concept.music.data.kugou.fetchResourceComments
import com.concept.music.data.kugou.postResourceComment
import com.concept.music.data.model.CommentTargetType
import com.concept.music.data.model.Song
import com.concept.music.data.model.SongComment
import com.concept.music.data.vip.VipManager
import kotlinx.coroutines.launch

/**
 * 歌单 / 专辑通用评论页 (Tier 1 #6)：
 * 复用与歌曲评论完全一致的视觉排版、最热/最新切换、分页加载、发评论、回复以及删除自己评论能力。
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
    val scope = rememberCoroutineScope()
    val accountState by VipManager.accounts.state.collectAsState()
    val currentUserId = accountState.currentId.orEmpty()
    val currentUserAvatar = accountState.profile?.avatarUrl.orEmpty()

    var commentType by remember(targetType, resourceId) { mutableStateOf("hot") }
    var comments by remember(targetType, resourceId) { mutableStateOf<List<SongComment>>(emptyList()) }
    var totalCount by remember(targetType, resourceId) { mutableIntStateOf(0) }
    var loading by remember(targetType, resourceId) { mutableStateOf(false) }
    var errorMsg by remember(targetType, resourceId) { mutableStateOf<String?>(null) }
    var page by remember(targetType, resourceId) { mutableIntStateOf(1) }
    var hasMore by remember(targetType, resourceId) { mutableStateOf(true) }

    fun loadPage(targetPage: Int, reset: Boolean) {
        if (loading && !reset) return
        scope.launch {
            loading = true
            errorMsg = null
            runCatching {
                val (cnt, list) = VipManager.music.fetchResourceComments(
                    targetType = targetType,
                    resourceId = resourceId,
                    type = commentType,
                    page = targetPage,
                    pageSize = 30
                )
                val prevCount = comments.size
                val merged = if (reset) list else (comments + list).distinctBy { it.id }
                comments = merged
                totalCount = maxOf(cnt, merged.size)
                page = targetPage
                hasMore = list.size >= 8 && (reset || merged.size > prevCount)
            }.onFailure { err ->
                hasMore = false
                if (comments.isEmpty()) {
                    errorMsg = err.message?.takeIf { it.isNotBlank() } ?: "评论加载失败，请稍后重试"
                }
            }
            loading = false
        }
    }

    LaunchedEffect(targetType, resourceId, commentType) {
        loadPage(targetPage = 1, reset = true)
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
        enableLike = false,
        enableFloorDetail = false,
        dynamicCoverAccentEnabled = dynamicCoverAccentEnabled,
        errorMessage = errorMsg,
        onRetry = { loadPage(targetPage = 1, reset = true) },
        isBackHandlerEnabled = isBackHandlerEnabled,
        onBack = onBack,
        onTabSelected = { newType ->
            if (commentType != newType) {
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
        onPostComment = { content, replyToId, replyToUser, onResult ->
            scope.launch {
                runCatching {
                    val created = VipManager.music.postResourceComment(
                        targetType = targetType,
                        resourceId = resourceId,
                        resourceName = resourceTitle,
                        content = content,
                        replyToCommentId = replyToId,
                        replyToUserName = replyToUser
                    )
                    val updatedList = if (replyToId != null && comments.any { it.id == replyToId }) {
                        comments.map { item ->
                            if (item.id == replyToId) {
                                item.copy(
                                    replyCount = item.replyCount + 1,
                                    replies = listOf(created) + item.replies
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
        onLikeComment = {},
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
