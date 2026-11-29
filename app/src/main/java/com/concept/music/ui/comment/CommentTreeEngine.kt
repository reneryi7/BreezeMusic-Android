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

private val QUOTE_MATCH_STRIP_REGEX = Regex("""[\s\p{P}\p{S}]""")

/**
 * 评论多级对话数据模型（用于超过四级评论后点击「查看对话」进入完整平铺对话界面）
 */
@Immutable
data class CommentConversationChain(
    val id: String,
    val title: String,
    val rootClusterComment: SongComment,
    val dialogueList: List<Pair<SongComment, Int>> // Pair<评论节点, 所在层级 1..N>
)

/**
 * 楼层内 1~4 级树状集群可视化渲染项
 */
@Immutable
internal sealed interface FloorTreeVisualItem {
    val key: String

    @Immutable
    data class ClusterCommentRow(
        override val key: String,
        val comment: SongComment,
        val level: Int, // 1..4
        val replyToUser: String?, // 2..4 级显示的被回复人
        val isFirstInSubBranch: Boolean,
        val isLastSibling: Boolean,
        val hasChildBranchBelow: Boolean,
        val activeParentTrunks: List<Boolean>, // 索引 0..(level-2) 表示外层第 1..(level-1) 级主干线是否继续向下延伸
        val directConversationChain: CommentConversationChain? = null
    ) : FloorTreeVisualItem

    @Immutable
    data class ViewDeepDialogueBadgeRow(
        override val key: String,
        val level: Int, // 固定在 4 级分支末端展示
        val hiddenDeepReplyCount: Int,
        val activeParentTrunks: List<Boolean>,
        val conversationChain: CommentConversationChain
    ) : FloorTreeVisualItem
}

internal data class FloorClusterTreeBuildResult(
    val visualItems: List<FloorTreeVisualItem>,
    val totalReplyCountInTree: Int
)

private class MutableCommentTreeNode(
    val comment: SongComment,
    val children: MutableList<MutableCommentTreeNode> = mutableListOf()
)

private fun normalizeForQuoteMatch(text: String): String {
    return KugouCommentEmojiParser.formatContent(text)
        .lowercase()
        .replace(QUOTE_MATCH_STRIP_REGEX, "")
}

/**
 * 将楼层内的回复列表构建为「一级集群 -> 二级子集群 -> 三级分支 -> 四级分支」树状结构：
 * - 楼主评论下直接对楼主的回复为【一级评论 (level = 1)】，挂载于一级主分支线；
 * - 回复一级评论的为【二级评论 (level = 2)】，从一级评论分支延伸出二级主分支线；
 * - 回复二级评论的为【三级评论 (level = 3)】，回复三级的为【四级评论 (level = 4)】；
 * - 超过四级评论（5 级及以上）不再继续向内缩进分支线，而是在四级评论下方生成「查看对话」入口标识，
 *   点击进入独立的「查看对话」页面以常见评论列表样式完整浏览该多级对话。
 */
internal fun buildFloorClusterTree(
    rootComment: SongComment,
    rawReplies: List<SongComment>,
    maxInlineLevel: Int = if (com.concept.music.BuildConfig.IS_TABLET_FLAVOR) 7 else 4
): FloorClusterTreeBuildResult {
    if (rawReplies.isEmpty()) {
        return FloorClusterTreeBuildResult(emptyList(), 0)
    }

    val rootNormContent = normalizeForQuoteMatch(rootComment.content)
    val rootUserLower = rootComment.userName.trim().lowercase()

    // 1. 预处理并补齐可能存在于 //@用户A:内容A//@用户B:内容B 引用链中的中间节点，确保多级回复关系完整
    val allReplies = ArrayList<SongComment>(rawReplies.size + 8)
    val knownById = HashMap<String, SongComment>()
    val knownByNormContent = HashMap<String, SongComment>()

    rawReplies.forEach { r ->
        val clean = r.copy(content = KugouCommentEmojiParser.formatContent(r.content))
        allReplies.add(clean)
        knownById[clean.id] = clean
        val nc = normalizeForQuoteMatch(clean.content)
        if (nc.length >= 2) {
            knownByNormContent.putIfAbsent(nc, clean)
        }
    }

    // 检查是否有子回复通过 //@用户名:引用内容 指向某条尚未在当前分页中出现的上层评论（非楼主原评）
    val syntheticNodes = mutableListOf<SongComment>()
    for (r in allReplies) {
        val hops = r.replyChainHops
        if (hops.isNotEmpty()) {
            // 从最接近楼主的祖先往下检查
            var parentIdCursor: String? = rootComment.id
            var parentUserCursor: String? = rootComment.userName
            for (hopIdx in hops.indices.reversed()) {
                val hop = hops[hopIdx]
                val hopUser = hop.userName.trim()
                val hopCleanContent = KugouCommentEmojiParser.formatContent(hop.content)
                val hopNorm = normalizeForQuoteMatch(hopCleanContent)
                if (hopNorm.isBlank() || hopNorm == rootNormContent || hopUser.lowercase() == rootUserLower) {
                    continue
                }
                val matchedExisting = knownByNormContent[hopNorm]
                    ?: knownByNormContent.entries.firstOrNull { (k, _) ->
                        k.length >= 6 && hopNorm.length >= 6 && (k.contains(hopNorm) || hopNorm.contains(k))
                    }?.value
                if (matchedExisting != null) {
                    parentIdCursor = matchedExisting.id
                    parentUserCursor = matchedExisting.userName
                } else {
                    val synId = "syn_${hopUser}_${hopNorm.hashCode()}"
                    val existingSyn = knownById[synId]
                    if (existingSyn == null) {
                        val synComment = SongComment(
                            id = synId,
                            userId = "",
                            userName = hopUser,
                            userAvatar = "",
                            content = hopCleanContent,
                            timeFormatted = r.timeFormatted,
                            parentId = parentIdCursor,
                            rootId = rootComment.id,
                            replyTargetCommentId = parentIdCursor?.takeIf { it != rootComment.id },
                            replyUserName = parentUserCursor?.takeIf { it != rootComment.userName }
                        )
                        knownById[synId] = synComment
                        knownByNormContent[hopNorm] = synComment
                        syntheticNodes.add(synComment)
                        parentIdCursor = synId
                        parentUserCursor = hopUser
                    } else {
                        parentIdCursor = existingSyn.id
                        parentUserCursor = existingSyn.userName
                    }
                }
            }
        }
    }

    val combinedList = if (syntheticNodes.isEmpty()) allReplies else (syntheticNodes + allReplies)
    val nodeMap = LinkedHashMap<String, MutableCommentTreeNode>(combinedList.size)
    combinedList.forEach { c ->
        nodeMap[c.id] = MutableCommentTreeNode(c)
    }

    val level1Roots = mutableListOf<MutableCommentTreeNode>()

    // 2. 为每条回复匹配其直接父评论节点
    for ((idx, item) in combinedList.withIndex()) {
        val currentNode = nodeMap[item.id] ?: continue
        var matchedParentNode: MutableCommentTreeNode? = null

        // (a) 优先按显式 replyTargetCommentId / parentId 匹配
        val targetId = item.replyTargetCommentId ?: item.parentId?.takeIf { it != rootComment.id }
        if (!targetId.isNullOrBlank() && targetId != item.id) {
            matchedParentNode = nodeMap[targetId]
        }

        // (b) 按 //@用户名:被回复原文 的内容精准/模糊匹配父评论（解决用户改名如 Stephanie月月 -> 齐天洋洋 后的父子关联）
        if (matchedParentNode == null && !item.replyQuotedContent.isNullOrBlank()) {
            val quoteNorm = normalizeForQuoteMatch(item.replyQuotedContent)
            if (quoteNorm.isNotBlank() && quoteNorm != rootNormContent) {
                matchedParentNode = combinedList
                    .firstOrNull { candidate ->
                        candidate.id != item.id && run {
                            val candNorm = normalizeForQuoteMatch(candidate.content)
                            candNorm.isNotBlank() && (
                                candNorm == quoteNorm ||
                                    (candNorm.length >= 6 && quoteNorm.length >= 6 &&
                                        (candNorm.contains(quoteNorm) || quoteNorm.contains(candNorm)))
                                )
                        }
                    }
                    ?.let { nodeMap[it.id] }
            }
        }

        // (c) 按被回复人昵称 replyUserName 匹配（非楼主本人时）
        if (matchedParentNode == null && !item.replyUserName.isNullOrBlank()) {
            val replyUserLower = item.replyUserName.trim().lowercase()
            if (replyUserLower != rootUserLower) {
                val precedingMatch = combinedList.subList(0, idx).lastOrNull {
                    it.id != item.id && it.userName.trim().lowercase() == replyUserLower
                } ?: combinedList.firstOrNull {
                    it.id != item.id && it.userName.trim().lowercase() == replyUserLower
                }
                if (precedingMatch != null) {
                    matchedParentNode = nodeMap[precedingMatch.id]
                }
            }
        }

        // 防止环路
        if (matchedParentNode != null && matchedParentNode !== currentNode) {
            var cursor: MutableCommentTreeNode? = matchedParentNode
            var createsCycle = false
            var guard = 0
            while (cursor != null && guard < 30) {
                if (cursor === currentNode) {
                    createsCycle = true
                    break
                }
                cursor = nodeMap.values.firstOrNull { it.children.contains(cursor) }
                guard++
            }
            if (!createsCycle) {
                matchedParentNode.children.add(currentNode)
            } else {
                level1Roots.add(currentNode)
            }
        } else {
            level1Roots.add(currentNode)
        }
    }

    // 3. 递归遍历树，生成 1~4 级可视化节点列表，并将 > 4 级的深层回复收纳为「查看对话」入口
    val visualItems = mutableListOf<FloorTreeVisualItem>()

    fun collectAllDescendantsWithLevel(
        node: MutableCommentTreeNode,
        level: Int,
        out: MutableList<Pair<SongComment, Int>>
    ) {
        out.add(node.comment to level)
        node.children.forEach { child ->
            collectAllDescendantsWithLevel(child, level + 1, out)
        }
    }

    fun traverseCluster(
        node: MutableCommentTreeNode,
        level: Int,
        parentComment: SongComment?,
        isFirstSibling: Boolean,
        isLastSibling: Boolean,
        activeParentTrunks: List<Boolean>,
        topLevelClusterRoot: MutableCommentTreeNode
    ) {
        val cleanedComment = if (level == 1) {
            // 一级评论直接回复楼主，不显示多余的 "回复 @楼主"
            node.comment.copy(replyUserName = null)
        } else {
            val targetName = node.comment.replyUserName?.takeIf { it.isNotBlank() } ?: parentComment?.userName
            node.comment.copy(replyUserName = targetName)
        }

        val hasChildren = node.children.isNotEmpty()
        // 构建当前分支完整对话链（供超过4级或任意多级子集群点击“查看对话”时使用）
        val fullClusterDialogue = mutableListOf<Pair<SongComment, Int>>()
        collectAllDescendantsWithLevel(topLevelClusterRoot, 1, fullClusterDialogue)
        val conversationChain = if (fullClusterDialogue.size > 1) {
            CommentConversationChain(
                id = "conv_${topLevelClusterRoot.comment.id}_${node.comment.id}",
                title = "${topLevelClusterRoot.comment.userName} 的评论对话 (${fullClusterDialogue.size})",
                rootClusterComment = topLevelClusterRoot.comment,
                dialogueList = fullClusterDialogue
            )
        } else null

        visualItems.add(
            FloorTreeVisualItem.ClusterCommentRow(
                key = "tree_cmt_${node.comment.id}_lv$level",
                comment = cleanedComment,
                level = level,
                replyToUser = if (level >= 2) cleanedComment.replyUserName else null,
                isFirstInSubBranch = isFirstSibling,
                isLastSibling = isLastSibling,
                hasChildBranchBelow = hasChildren,
                activeParentTrunks = activeParentTrunks,
                directConversationChain = conversationChain
            )
        )

        if (!hasChildren) return

        val nextParentTrunks = activeParentTrunks + (!isLastSibling)

        if (level < maxInlineLevel) {
            // 手机端最多内联展示 4 级，平板端大屏最多内联展示 7 级，超出上限的深层回复再收纳为「查看对话」独立页入口
            node.children.forEachIndexed { childIdx, childNode ->
                traverseCluster(
                    node = childNode,
                    level = level + 1,
                    parentComment = node.comment,
                    isFirstSibling = childIdx == 0,
                    isLastSibling = childIdx == node.children.lastIndex,
                    activeParentTrunks = nextParentTrunks,
                    topLevelClusterRoot = topLevelClusterRoot
                )
            }
        } else {
            // 已到达当前设备内联层级上限（手机 4 级 / 平板 7 级），更深层回复不再继续缩进，显示「查看对话」入口标识
            val deepDescendants = mutableListOf<Pair<SongComment, Int>>()
            node.children.forEach { child ->
                collectAllDescendantsWithLevel(child, level + 1, deepDescendants)
            }
            if (deepDescendants.isNotEmpty() && conversationChain != null) {
                visualItems.add(
                    FloorTreeVisualItem.ViewDeepDialogueBadgeRow(
                        key = "tree_deep_dialogue_${node.comment.id}",
                        level = maxInlineLevel,
                        hiddenDeepReplyCount = deepDescendants.size,
                        activeParentTrunks = nextParentTrunks,
                        conversationChain = conversationChain
                    )
                )
            }
        }
    }

    level1Roots.forEachIndexed { idx, rootNode ->
        traverseCluster(
            node = rootNode,
            level = 1,
            parentComment = null,
            isFirstSibling = idx == 0,
            isLastSibling = idx == level1Roots.lastIndex,
            activeParentTrunks = emptyList(),
            topLevelClusterRoot = rootNode
        )
    }

    return FloorClusterTreeBuildResult(
        visualItems = visualItems,
        totalReplyCountInTree = combinedList.size
    )
}

/**
 * 严格判定一条子回复是否为直接回复层主本人的「1级评论」：
 * - 不包含多级 //@ 引用链 (replyChainHops 为空)
 * - replyTargetCommentId 与 parentId 未指向除层主以外的其他子评论
 * - replyUserName 为空或等于层主昵称（不指向其他层内评论者，如“回复 @某某”）
 * - 引用文本 replyQuotedContent 为空或仅对应层主原评
 */
internal fun isLevel1DirectReply(rootComment: SongComment, reply: SongComment): Boolean {
    if (reply.replyChainHops.isNotEmpty()) return false
    val rootId = rootComment.id.trim()
    val targetId = reply.replyTargetCommentId?.trim().orEmpty()
    if (targetId.isNotBlank() && targetId != "0" && targetId != rootId) return false
    val pId = reply.parentId?.trim().orEmpty()
    if (pId.isNotBlank() && pId != "0" && pId != rootId) return false

    val rootUserClean = rootComment.userName.trim().removePrefix("@")
    val replyUserClean = reply.replyUserName?.trim()?.removePrefix("@").orEmpty()
    if (replyUserClean.isNotBlank() && !replyUserClean.equals(rootUserClean, ignoreCase = true)) {
        return false
    }

    if (!reply.replyQuotedContent.isNullOrBlank()) {
        val rootNorm = rootComment.content.replace(Regex("""\s+"""), "")
        val quoteNorm = reply.replyQuotedContent.replace(Regex("""\s+"""), "")
        if (quoteNorm.isNotBlank() && rootNorm.isNotBlank() && !rootNorm.contains(quoteNorm) && !quoteNorm.contains(rootNorm)) {
            return false
        }
    }

    val contentTrimmed = reply.content.trim()
    val replyPrefixMatch = Regex("""^回复\s*@?([^:：]+)[:：]""").find(contentTrimmed)
    if (replyPrefixMatch != null) {
        val targetNameInText = replyPrefixMatch.groupValues[1].trim()
        if (targetNameInText.isNotBlank() && !targetNameInText.equals(rootUserClean, ignoreCase = true)) {
            return false
        }
    }

    return true
}
