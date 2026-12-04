package com.concept.music.ui.comment

import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.concept.music.data.model.KugouCommentEmojiParser
import com.concept.music.data.model.SongComment

private val LEVEL1_REPLY_PREFIX_REGEX = Regex("""^回复\s*@?([^:：]+)[:：]""")

private fun isPunctuationOrSymbolOrWhitespace(ch: Char): Boolean {
    if (ch.isWhitespace()) return true
    return when (Character.getType(ch)) {
        Character.DASH_PUNCTUATION.toInt(),
        Character.START_PUNCTUATION.toInt(),
        Character.END_PUNCTUATION.toInt(),
        Character.CONNECTOR_PUNCTUATION.toInt(),
        Character.OTHER_PUNCTUATION.toInt(),
        Character.INITIAL_QUOTE_PUNCTUATION.toInt(),
        Character.FINAL_QUOTE_PUNCTUATION.toInt(),
        Character.MATH_SYMBOL.toInt(),
        Character.CURRENCY_SYMBOL.toInt(),
        Character.MODIFIER_SYMBOL.toInt(),
        Character.OTHER_SYMBOL.toInt() -> true
        else -> false
    }
}

private fun stripWhitespaceFast(text: String): String {
    var hasWs = false
    for (i in 0 until text.length) {
        if (text[i].isWhitespace()) {
            hasWs = true
            break
        }
    }
    if (!hasWs) return text
    val sb = StringBuilder(text.length)
    for (i in 0 until text.length) {
        val ch = text[i]
        if (!ch.isWhitespace()) sb.append(ch)
    }
    return sb.toString()
}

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
    val children: MutableList<MutableCommentTreeNode> = mutableListOf(),
    var parent: MutableCommentTreeNode? = null
)

private fun normalizeForQuoteMatch(text: String, alreadyFormatted: Boolean = false): String {
    val src = if (alreadyFormatted) text else KugouCommentEmojiParser.formatContent(text)
    if (src.isEmpty()) return ""
    val sb = StringBuilder(src.length)
    for (i in 0 until src.length) {
        val ch = src[i]
        if (!isPunctuationOrSymbolOrWhitespace(ch)) {
            sb.append(ch.lowercaseChar())
        }
    }
    return sb.toString()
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
    val knownById = HashMap<String, SongComment>(rawReplies.size * 2)
    val knownByNormContent = HashMap<String, SongComment>(rawReplies.size * 2)
    val longKnownNormEntries = ArrayList<Pair<String, SongComment>>(rawReplies.size)

    rawReplies.forEach { r ->
        val formatted = KugouCommentEmojiParser.formatContent(r.content)
        val clean = if (formatted === r.content) r else r.copy(content = formatted)
        allReplies.add(clean)
        knownById[clean.id] = clean
        val nc = normalizeForQuoteMatch(clean.content, alreadyFormatted = true)
        if (nc.length >= 2 && knownByNormContent.putIfAbsent(nc, clean) == null && nc.length >= 6) {
            longKnownNormEntries.add(nc to clean)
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
                val hopNorm = normalizeForQuoteMatch(hopCleanContent, alreadyFormatted = true)
                if (hopNorm.isBlank() || hopNorm == rootNormContent || hopUser.lowercase() == rootUserLower) {
                    continue
                }
                var matchedExisting = knownByNormContent[hopNorm]
                if (matchedExisting == null && hopNorm.length >= 6) {
                    for (i in 0 until longKnownNormEntries.size) {
                        val (k, v) = longKnownNormEntries[i]
                        if (k.contains(hopNorm) || hopNorm.contains(k)) {
                            matchedExisting = v
                            break
                        }
                    }
                }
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
                        if (knownByNormContent.putIfAbsent(hopNorm, synComment) == null && hopNorm.length >= 6) {
                            longKnownNormEntries.add(hopNorm to synComment)
                        }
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
    val count = combinedList.size
    val nodeMap = LinkedHashMap<String, MutableCommentTreeNode>(count * 2)
    val userLowerArray = arrayOfNulls<String>(count)
    val firstByUserLower = HashMap<String, MutableCommentTreeNode>(count * 2)
    val secondByUserLower = HashMap<String, MutableCommentTreeNode>()
    val firstByNorm = HashMap<String, MutableCommentTreeNode>(count * 2)
    val secondByNorm = HashMap<String, MutableCommentTreeNode>()
    val longNormNodes = ArrayList<Pair<String, MutableCommentTreeNode>>(count)

    for (i in 0 until count) {
        val c = combinedList[i]
        val node = MutableCommentTreeNode(c)
        nodeMap[c.id] = node
        val uLower = c.userName.trim().lowercase()
        userLowerArray[i] = uLower
        if (uLower.isNotEmpty()) {
            val first = firstByUserLower.putIfAbsent(uLower, node)
            if (first != null && first.comment.id != c.id) {
                secondByUserLower.putIfAbsent(uLower, node)
            }
        }
        val norm = normalizeForQuoteMatch(c.content, alreadyFormatted = true)
        if (norm.isNotEmpty()) {
            val firstNorm = firstByNorm.putIfAbsent(norm, node)
            if (firstNorm != null && firstNorm.comment.id != c.id) {
                secondByNorm.putIfAbsent(norm, node)
            }
            if (norm.length >= 6) {
                longNormNodes.add(norm to node)
            }
        }
    }

    val level1Roots = ArrayList<MutableCommentTreeNode>(count.coerceAtLeast(8))
    val lastPrecedingByUserLower = HashMap<String, MutableCommentTreeNode>(count * 2)

    // 2. 为每条回复匹配其直接父评论节点（全路径 O(1) 哈希索引 + O(depth) 指针环路检测）
    for (idx in 0 until count) {
        val item = combinedList[idx]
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
            if (quoteNorm.isNotEmpty() && quoteNorm != rootNormContent) {
                val exact = firstByNorm[quoteNorm]
                matchedParentNode = when {
                    exact != null && exact.comment.id != item.id -> exact
                    exact != null -> secondByNorm[quoteNorm]
                    else -> null
                }
                if (matchedParentNode == null && quoteNorm.length >= 6) {
                    for (j in 0 until longNormNodes.size) {
                        val (candNorm, candNode) = longNormNodes[j]
                        if (candNode.comment.id != item.id &&
                            (candNorm.contains(quoteNorm) || quoteNorm.contains(candNorm))
                        ) {
                            matchedParentNode = candNode
                            break
                        }
                    }
                }
            }
        }

        // (c) 按被回复人昵称 replyUserName 匹配（非楼主本人时）
        if (matchedParentNode == null && !item.replyUserName.isNullOrBlank()) {
            val replyUserLower = item.replyUserName.trim().lowercase()
            if (replyUserLower != rootUserLower) {
                val preceding = lastPrecedingByUserLower[replyUserLower]
                matchedParentNode = if (preceding != null && preceding.comment.id != item.id) {
                    preceding
                } else {
                    val first = firstByUserLower[replyUserLower]
                    if (first != null && first.comment.id != item.id) first else secondByUserLower[replyUserLower]
                }
            }
        }

        val currentUserLower = userLowerArray[idx]
        if (!currentUserLower.isNullOrEmpty()) {
            lastPrecedingByUserLower[currentUserLower] = currentNode
        }

        // 防止环路：沿着 parent 指针 O(depth) 向上回溯
        if (matchedParentNode != null && matchedParentNode !== currentNode) {
            var cursor: MutableCommentTreeNode? = matchedParentNode
            var createsCycle = false
            var guard = 0
            while (cursor != null && guard < 30) {
                if (cursor === currentNode) {
                    createsCycle = true
                    break
                }
                cursor = cursor.parent
                guard++
            }
            if (!createsCycle) {
                matchedParentNode.children.add(currentNode)
                currentNode.parent = matchedParentNode
            } else {
                level1Roots.add(currentNode)
            }
        } else {
            level1Roots.add(currentNode)
        }
    }

    // 3. 递归遍历树，生成 1~4 级可视化节点列表，并将 > 4 级的深层回复收纳为「查看对话」入口
    val visualItems = ArrayList<FloorTreeVisualItem>(count + 8)

    fun collectAllDescendantsWithLevel(
        node: MutableCommentTreeNode,
        level: Int,
        out: MutableList<Pair<SongComment, Int>>
    ) {
        out.add(node.comment to level)
        val children = node.children
        for (i in 0 until children.size) {
            collectAllDescendantsWithLevel(children[i], level + 1, out)
        }
    }

    fun countDescendants(node: MutableCommentTreeNode): Int {
        var total = 0
        val children = node.children
        for (i in 0 until children.size) {
            total += 1 + countDescendants(children[i])
        }
        return total
    }

    fun traverseCluster(
        node: MutableCommentTreeNode,
        level: Int,
        parentComment: SongComment?,
        isFirstSibling: Boolean,
        isLastSibling: Boolean,
        activeParentTrunks: List<Boolean>,
        topLevelClusterRoot: MutableCommentTreeNode,
        sharedClusterDialogue: List<Pair<SongComment, Int>>
    ) {
        val cleanedComment = if (level == 1) {
            // 一级评论直接回复楼主，不显示多余的 "回复 @楼主"
            if (node.comment.replyUserName == null) node.comment else node.comment.copy(replyUserName = null)
        } else {
            val targetName = node.comment.replyUserName?.takeIf { it.isNotBlank() } ?: parentComment?.userName
            if (node.comment.replyUserName == targetName) node.comment else node.comment.copy(replyUserName = targetName)
        }

        val hasChildren = node.children.isNotEmpty()
        val conversationChain = if (sharedClusterDialogue.size > 1) {
            CommentConversationChain(
                id = "conv_${topLevelClusterRoot.comment.id}_${node.comment.id}",
                title = "${topLevelClusterRoot.comment.userName} 的评论对话 (${sharedClusterDialogue.size})",
                rootClusterComment = topLevelClusterRoot.comment,
                dialogueList = sharedClusterDialogue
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

        val nextParentTrunks = ArrayList<Boolean>(activeParentTrunks.size + 1).apply {
            addAll(activeParentTrunks)
            add(!isLastSibling)
        }

        if (level < maxInlineLevel) {
            // 手机端最多内联展示 4 级，平板端大屏最多内联展示 7 级，超出上限的深层回复再收纳为「查看对话」独立页入口
            val children = node.children
            val lastIdx = children.lastIndex
            for (childIdx in 0..lastIdx) {
                traverseCluster(
                    node = children[childIdx],
                    level = level + 1,
                    parentComment = node.comment,
                    isFirstSibling = childIdx == 0,
                    isLastSibling = childIdx == lastIdx,
                    activeParentTrunks = nextParentTrunks,
                    topLevelClusterRoot = topLevelClusterRoot,
                    sharedClusterDialogue = sharedClusterDialogue
                )
            }
        } else {
            // 已到达当前设备内联层级上限（手机 4 级 / 平板 7 级），更深层回复不再继续缩进，显示「查看对话」入口标识
            val deepCount = countDescendants(node)
            if (deepCount > 0 && conversationChain != null) {
                visualItems.add(
                    FloorTreeVisualItem.ViewDeepDialogueBadgeRow(
                        key = "tree_deep_dialogue_${node.comment.id}",
                        level = maxInlineLevel,
                        hiddenDeepReplyCount = deepCount,
                        activeParentTrunks = nextParentTrunks,
                        conversationChain = conversationChain
                    )
                )
            }
        }
    }

    val lastRootIdx = level1Roots.lastIndex
    for (idx in 0..lastRootIdx) {
        val rootNode = level1Roots[idx]
        // 每个一级集群只计算一次完整对话链并在整个集群节点间共享，消除 O(K^2) 重复遍历
        val fullClusterDialogue = if (rootNode.children.isEmpty()) {
            listOf(rootNode.comment to 1)
        } else {
            ArrayList<Pair<SongComment, Int>>().also { collectAllDescendantsWithLevel(rootNode, 1, it) }
        }
        traverseCluster(
            node = rootNode,
            level = 1,
            parentComment = null,
            isFirstSibling = idx == 0,
            isLastSibling = idx == lastRootIdx,
            activeParentTrunks = emptyList(),
            topLevelClusterRoot = rootNode,
            sharedClusterDialogue = fullClusterDialogue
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
        val rootNorm = stripWhitespaceFast(rootComment.content)
        val quoteNorm = stripWhitespaceFast(reply.replyQuotedContent)
        if (quoteNorm.isNotEmpty() && rootNorm.isNotEmpty() && !rootNorm.contains(quoteNorm) && !quoteNorm.contains(rootNorm)) {
            return false
        }
    }

    val contentTrimmed = reply.content.trim()
    if (contentTrimmed.startsWith("回复")) {
        val replyPrefixMatch = LEVEL1_REPLY_PREFIX_REGEX.find(contentTrimmed)
        if (replyPrefixMatch != null) {
            val targetNameInText = replyPrefixMatch.groupValues[1].trim()
            if (targetNameInText.isNotBlank() && !targetNameInText.equals(rootUserClean, ignoreCase = true)) {
                return false
            }
        }
    }

    return true
}
