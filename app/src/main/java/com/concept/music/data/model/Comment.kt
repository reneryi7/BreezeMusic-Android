package com.concept.music.data.model

import androidx.compose.runtime.Immutable

@Immutable
data class QuotedReplyHop(
    val userName: String,
    val content: String
)

@Immutable
data class SongComment(
    val id: String,
    val userId: String,
    val userName: String,
    val userAvatar: String,
    val content: String,
    val timeFormatted: String,
    val likeCount: Int = 0,
    val isLiked: Boolean = false,
    val isHot: Boolean = false,
    val vipLevel: Int = 0,
    val ipLocation: String = "",
    val parentId: String? = null,
    val rootId: String? = null,
    val replyUserName: String? = null,
    val replyTargetCommentId: String? = null,
    val replyQuotedContent: String? = null,
    val replyChainHops: List<QuotedReplyHop> = emptyList(),
    val specialChildId: String = "",
    val replyCount: Int = 0,
    val replies: List<SongComment> = emptyList(),
    val images: List<String> = emptyList(),
    val timestampMs: Long = 0L
)

@Immutable
data class SongDetailInfo(
    val song: Song,
    val albumName: String = "",
    val singerName: String = "",
    val publishTime: String = "",
    val company: String = "",
    val audioQuality: String = "SQ 无损 (FLAC)",
    val sampleRate: String = "44.1 kHz / 16 bit",
    val bitRate: String = "920 kbps",
    val fileSize: String = "28.5 MB",
    val fileHash: String = ""
)

data class ParsedWeiboReplyContent(
    val cleanContent: String,
    val targetUserName: String? = null,
    val quotedContent: String? = null,
    val chainHops: List<QuotedReplyHop> = emptyList()
)

/**
 * 酷狗评论内置表情编码 ([em]eXXXXX[/em] 及中文方括号表情标签) 转原生 Emoji 映射工具，
 * 同时提供酷狗微博式串联回复 ("回复内容//@用户名:被回复原评论") 的结构化剥离解析。
 */
object KugouCommentEmojiParser {
    private val codeToEmoji = mapOf(
        "e400001" to "😊", "e400002" to "😍", "e400003" to "😭", "e400004" to "😡",
        "e400005" to "😳", "e400006" to "😎", "e400007" to "😂", "e400008" to "🥺",
        "e400009" to "👍", "e400010" to "❤️", "e400011" to "💔", "e400012" to "🌹",
        "e400013" to "🎉", "e400014" to "🙏", "e400015" to "🎧", "e400016" to "🎵",
        "e400017" to "🔥", "e400018" to "✨", "e400019" to "🌙", "e400020" to "🍻",
        "e400021" to "🤭", "e400022" to "🤔", "e400023" to "😴", "e400024" to "🤗",
        "e400025" to "😘", "e400026" to "🥳", "e400027" to "🤩", "e400028" to "😇",
        "e400029" to "🙌", "e400030" to "👏", "e400031" to "💪", "e400032" to "🌟",
        "e100" to "😊", "e101" to "😄", "e102" to "😂", "e103" to "😭",
        "e104" to "😍", "e105" to "😘", "e106" to "🥺", "e107" to "😎",
        "e108" to "👍", "e109" to "❤️", "e110" to "🌹", "e111" to "🙏"
    )

    private val tagToEmoji = mapOf(
        "[微笑]" to "😊", "[撇嘴]" to "😒", "[色]" to "😍", "[发呆]" to "😳",
        "[得意]" to "😎", "[流泪]" to "😢", "[害羞]" to "☺️", "[闭嘴]" to "🤐",
        "[睡]" to "😴", "[大哭]" to "😭", "[尴尬]" to "😅", "[发怒]" to "😡",
        "[调皮]" to "😜", "[呲牙]" to "😁", "[惊讶]" to "😲", "[难过]" to "😔",
        "[酷]" to "😎", "[冷汗]" to "😰", "[抓狂]" to "😫", "[吐]" to "🤮",
        "[偷笑]" to "🤭", "[愉快]" to "😄", "[白眼]" to "🙄", "[傲慢]" to "😤",
        "[饥饿]" to "🤤", "[困]" to "🥱", "[惊恐]" to "😱", "[流汗]" to "😓",
        "[憨笑]" to "😆", "[悠闲]" to "😌", "[奋斗]" to "💪", "[咒骂]" to "🤬",
        "[疑问]" to "🤔", "[嘘]" to "🤫", "[晕]" to "😵", "[疯了]" to "🤪",
        "[衰]" to "😖", "[骷髅]" to "💀", "[敲打]" to "🔨", "[再见]" to "👋",
        "[擦汗]" to "😅", "[抠鼻]" to "🤏", "[鼓掌]" to "👏", "[糗大了]" to "😳",
        "[坏笑]" to "😏", "[左哼哼]" to "😤", "[右哼哼]" to "😤", "[哈欠]" to "🥱",
        "[鄙视]" to "😒", "[委屈]" to "🥺", "[快哭了]" to "😢", "[阴险]" to "😏",
        "[亲亲]" to "😘", "[吓]" to "😱", "[可怜]" to "🥺", "[菜刀]" to "🔪",
        "[西瓜]" to "🍉", "[啤酒]" to "🍺", "[篮球]" to "🏀", "[乒乓]" to "🏓",
        "[咖啡]" to "☕", "[饭]" to "🍚", "[猪头]" to "🐷", "[玫瑰]" to "🌹",
        "[凋谢]" to "🥀", "[嘴唇]" to "💋", "[爱心]" to "❤️", "[心碎]" to "💔",
        "[蛋糕]" to "🎂", "[闪电]" to "⚡", "[炸弹]" to "💣", "[刀]" to "🗡️",
        "[足球]" to "⚽", "[瓢虫]" to "🐞", "[便便]" to "💩", "[月亮]" to "🌙",
        "[太阳]" to "☀️", "[礼物]" to "🎁", "[拥抱]" to "🤗", "[强]" to "👍",
        "[弱]" to "👎", "[握手]" to "🤝", "[胜利]" to "✌️", "[抱拳]" to "🙏",
        "[勾引]" to "👉", "[拳头]" to "✊", "[差劲]" to "👎", "[爱你]" to "🤟",
        "[NO]" to "🙅", "[OK]" to "👌", "[赞]" to "👍", "[心]" to "❤️",
        "[笑哭]" to "😂", "[捂脸]" to "🤦", "[破涕为笑]" to "😂", "[机智]" to "🤓",
        "[耶]" to "✌️", "[奸笑]" to "😏", "[嘿哈]" to "😆", "[皱眉]" to "😟",
        "[吃瓜]" to "🍉", "[加油]" to "💪", "[汗]" to "😅", "[天啊]" to "😱",
        "[Emm]" to "🤔", "[社会社会]" to "😎", "[旺柴]" to "🐶", "[好的]" to "👌",
        "[打call]" to "📣", "[666]" to "🤙", "[翻白眼]" to "🙄", "[比心]" to "🫰",
        "[裂开]" to "🫠", "[苦涩]" to "🥹", "[叹气]" to "😮‍💨", "[让我看看]" to "👀",
        "[呦呦呦]" to "😏", "[吐舌头]" to "😛", "[飞吻]" to "😘", "[流鼻血]" to "🤤",
        "[笑脸]" to "😊", "[点赞]" to "👍", "[狗头]" to "🐶", "[哭笑不得]" to "😂"
    )

    private val emTagRegex = Regex("""\[em\]([a-zA-Z0-9_]+)\[/em\]""", RegexOption.IGNORE_CASE)
    private val weiboSplitRegex = Regex("""\s*//\s*@""")
    private val replyPrefixRegex = Regex("""^(?:回复\s*)?@([^\s:：]+)\s*[:：]\s*(.*)$""", RegexOption.DOT_MATCHES_ALL)
    private val fallbackEmojiPool = listOf("😊", "😂", "😭", "😍", "🥺", "👍", "❤️", "🌹", "🎧", "🎵", "✨", "🔥")

    fun parseEmojiContent(raw: String): String = formatContent(raw)

    /**
     * 定位微博串联回复分隔符 `//\s*@`，返回 `//` 的起始下标；未命中返回 -1。
     */
    private fun findWeiboSplitIndex(s: String, fromIndex: Int): Int {
        val len = s.length
        var idx = fromIndex
        while (idx < len - 2) {
            val slash = s.indexOf("//", idx)
            if (slash < 0) return -1
            var p = slash + 2
            while (p < len && s[p].isWhitespace()) p++
            if (p < len && s[p] == '@') return slash
            idx = slash + 2
        }
        return -1
    }

    /**
     * 剥离酷狗楼中楼评论中的微博式后缀（如 `我的回复内容//@用户名:被回复的原评论//@更早用户:更早评论`），
     * 返回纯净的当前回复正文以及被回复的目标用户名与原评引用链。
     */
    fun parseWeiboReplyChain(raw: String): ParsedWeiboReplyContent {
        val emojiFormatted = formatEmojiOnly(raw)
        if (emojiFormatted.isEmpty()) return ParsedWeiboReplyContent("")

        val firstSplit = findWeiboSplitIndex(emojiFormatted, 0)
        if (firstSplit >= 0) {
            val mainBody = emojiFormatted.substring(0, firstSplit).trim()
            val hops = ArrayList<QuotedReplyHop>(4)
            val len = emojiFormatted.length
            var cur = firstSplit
            while (cur >= 0 && cur < len) {
                var segStart = cur + 2
                while (segStart < len && emojiFormatted[segStart].isWhitespace()) segStart++
                if (segStart < len && emojiFormatted[segStart] == '@') segStart++
                val nextSplit = findWeiboSplitIndex(emojiFormatted, segStart)
                val segEnd = if (nextSplit >= 0) nextSplit else len
                val trimmed = emojiFormatted.substring(segStart, segEnd).trim()
                if (trimmed.isNotEmpty()) {
                    var colonIdx = -1
                    for (ci in 0 until trimmed.length) {
                        val c = trimmed[ci]
                        if (c == ':' || c == '：') {
                            colonIdx = ci
                            break
                        }
                    }
                    if (colonIdx > 0) {
                        val uName = trimmed.substring(0, colonIdx).trim().removePrefix("@").trim()
                        val qText = trimmed.substring(colonIdx + 1).trim()
                        if (uName.isNotBlank()) hops.add(QuotedReplyHop(uName, qText))
                    } else {
                        val uName = trimmed.removePrefix("@").trim()
                        if (uName.isNotBlank()) hops.add(QuotedReplyHop(uName, ""))
                    }
                }
                cur = nextSplit
            }
            val firstHop = hops.firstOrNull()
            return ParsedWeiboReplyContent(
                cleanContent = mainBody.ifBlank { emojiFormatted },
                targetUserName = firstHop?.userName,
                quotedContent = firstHop?.content?.takeIf { it.isNotBlank() },
                chainHops = hops
            )
        }

        // 零正则快路径：仅当以 "@" 或 "回复" 开头时才执行回复前缀正则
        val firstCh = emojiFormatted[0]
        if (firstCh == '@' || firstCh == '回') {
            val prefixMatch = replyPrefixRegex.find(emojiFormatted)
            if (prefixMatch != null) {
                val targetUser = prefixMatch.groupValues[1].trim()
                val body = prefixMatch.groupValues[2].trim()
                if (targetUser.isNotBlank() && body.isNotBlank()) {
                    return ParsedWeiboReplyContent(
                        cleanContent = body,
                        targetUserName = targetUser,
                        quotedContent = null,
                        chainHops = listOf(QuotedReplyHop(targetUser, ""))
                    )
                }
            }
        }

        return ParsedWeiboReplyContent(cleanContent = emojiFormatted)
    }

    private fun isEmCodeChar(c: Char): Boolean =
        c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '_'

    /**
     * O(L) 单遍线性扫描表情替换引擎：
     * - 无 '[' 字符时直接 O(L) 短路返回，完全规避 124 次 `contains` + 正则扫描；
     * - 存在 '[' 时单遍解析 `[em]code[/em]` 与 124 项中文方括号标签 HashMap O(1) 查表。
     */
    private fun formatEmojiOnly(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val firstBracket = trimmed.indexOf('[')
        if (firstBracket < 0) return trimmed

        val len = trimmed.length
        val sb = StringBuilder(len)
        var i = 0
        var copiedUpTo = 0
        var changed = false

        while (i < len) {
            val openIdx = trimmed.indexOf('[', i)
            if (openIdx < 0) break

            // 1. 优先识别 [em]code[/em]（大小写不敏感）
            if (openIdx + 9 <= len &&
                (trimmed[openIdx + 1] == 'e' || trimmed[openIdx + 1] == 'E') &&
                (trimmed[openIdx + 2] == 'm' || trimmed[openIdx + 2] == 'M') &&
                trimmed[openIdx + 3] == ']'
            ) {
                var codeEnd = openIdx + 4
                while (codeEnd < len && isEmCodeChar(trimmed[codeEnd])) codeEnd++
                if (codeEnd > openIdx + 4 && codeEnd + 5 <= len &&
                    trimmed[codeEnd] == '[' &&
                    trimmed[codeEnd + 1] == '/' &&
                    (trimmed[codeEnd + 2] == 'e' || trimmed[codeEnd + 2] == 'E') &&
                    (trimmed[codeEnd + 3] == 'm' || trimmed[codeEnd + 3] == 'M') &&
                    trimmed[codeEnd + 4] == ']'
                ) {
                    val code = trimmed.substring(openIdx + 4, codeEnd).lowercase()
                    val emoji = codeToEmoji[code]
                        ?: fallbackEmojiPool[(code.hashCode() and Int.MAX_VALUE) % fallbackEmojiPool.size]
                    if (openIdx > copiedUpTo) sb.append(trimmed, copiedUpTo, openIdx)
                    sb.append(emoji)
                    changed = true
                    i = codeEnd + 5
                    copiedUpTo = i
                    continue
                }
            }

            // 2. 匹配中文/英文方括号标签 [xxx]（最长表情标签 <= 8 字符）
            val closeIdx = trimmed.indexOf(']', openIdx + 1)
            if (closeIdx > openIdx + 1 && closeIdx - openIdx <= 10) {
                val candidateTag = trimmed.substring(openIdx, closeIdx + 1)
                val mapped = tagToEmoji[candidateTag]
                if (mapped != null) {
                    if (openIdx > copiedUpTo) sb.append(trimmed, copiedUpTo, openIdx)
                    sb.append(mapped)
                    changed = true
                    i = closeIdx + 1
                    copiedUpTo = i
                    continue
                }
            }

            i = openIdx + 1
        }

        if (!changed) return trimmed
        if (copiedUpTo < len) sb.append(trimmed, copiedUpTo, len)
        return sb.toString().trim()
    }

    /**
     * 极速正文提取：直接单遍截断微博式 `//@` 尾部与回复前缀，零 `ParsedWeiboReplyContent`/`QuotedReplyHop` 分配。
     */
    fun formatContent(raw: String): String {
        val emojiFormatted = formatEmojiOnly(raw)
        if (emojiFormatted.isEmpty()) return ""
        val firstSplit = findWeiboSplitIndex(emojiFormatted, 0)
        if (firstSplit >= 0) {
            val mainBody = emojiFormatted.substring(0, firstSplit).trim()
            return mainBody.ifBlank { emojiFormatted }
        }
        val firstCh = emojiFormatted[0]
        if (firstCh == '@' || firstCh == '回') {
            val prefixMatch = replyPrefixRegex.find(emojiFormatted)
            if (prefixMatch != null) {
                val targetUser = prefixMatch.groupValues[1].trim()
                val body = prefixMatch.groupValues[2].trim()
                if (targetUser.isNotBlank() && body.isNotBlank()) return body
            }
        }
        return emojiFormatted
    }
}
