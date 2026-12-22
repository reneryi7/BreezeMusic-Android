package com.concept.music.data.model

import androidx.compose.runtime.Immutable

@Immutable
data class Playlist(
    val id: String,
    val title: String,
    val coverUrl: String = "",
    val trackCount: Int = 0,
    val playCount: String = "",
    val description: String = "",
    val creatorName: String = "",
    val isCreatedByMe: Boolean = true,
    val isFavorite: Boolean = false,
    val isLiked: Boolean = false,
    val listId: Long = 0L,
    val globalCollectionId: String = "",
    val totalVersion: Long = 0L,
    val listCreateUserid: String = "",
    val listCreateListid: String = "",
    val listCreateGid: String = "",
    val specialId: String = "",
    val isLocalOnly: Boolean = false,
    val hasCustomCover: Boolean = false,
    val listVersion: Long = 0L,
    val updateTimeSec: Long = 0L
) {
    val songCount: Int get() = trackCount

    /** 是否为纯本机自建歌单（绝不同步歌单名与曲目至云端） */
    val isPureLocalPlaylist: Boolean
        get() = isLocalOnly || id.startsWith("local_pl_")

    /** 是否为酷狗系统遗留的「默认收藏」歌单（is_def = 1） */
    val isDefaultCollect: Boolean
        get() = title.trim() == "默认收藏"

    /**
     * 当前歌单是否已显式设置自定义封面（云端 custom 图床或本机受管自定义覆盖）；
     * 空白封面与歌曲自动同步封面 (`stdmusic/...`) 均返回 false，允许添加新歌时自动同步最新歌曲封面。
     */
    val isCustomCoverApplied: Boolean
        get() = hasCustomCover || isCustomPlaylistCoverUrl(coverUrl)

    /**
     * 解析酷狗云端歌单的数字 listid（仅限当前登录用户账号下的槽位号）：
     * - 纯本地歌单始终返回 0L；
     * - 已持有明确 listId (> 0) 的自建或已收藏歌单直接返回 listId；
     * - 仅当歌单属于当前用户自建或「我喜欢」(`isCreatedByMe || isLiked`) 时，才允许从
     *   listCreateListid / collection_* 第 4 段 / 纯数字 id 回退提取当前用户 listId；
     * - 外部未收藏歌单 (`!isCreatedByMe && !isLiked && listId <= 0L`) 严禁借用原作者的局部歌单号，返回 0L。
     */
    fun resolveEffectiveListId(): Long {
        if (isPureLocalPlaylist) return 0L
        if (listId > 0L) return listId
        if (!isCreatedByMe && !isLiked) return 0L
        listCreateListid.trim().toLongOrNull()?.takeIf { it > 0L }?.let { return it }
        for (raw in listOf(globalCollectionId, listCreateGid, id, specialId)) {
            parseCollectionGid(raw)?.ownerListId?.toLongOrNull()?.takeIf { it > 0L }?.let { return it }
        }
        return id.trim().toLongOrNull()?.takeIf { it > 0L } ?: 0L
    }

    internal fun parsedCollectionGids(): List<ParsedCollectionGid> {
        val result = ArrayList<ParsedCollectionGid>(3)
        val seen = HashSet<String>(3)
        for (raw in listOf(globalCollectionId, listCreateGid, id)) {
            val parsed = parseCollectionGid(raw) ?: continue
            if (seen.add(parsed.canonicalCore)) {
                result.add(parsed)
            }
        }
        return result
    }

    internal fun ownerCompositeKeys(): Set<String> {
        val result = LinkedHashSet<String>()
        for (parsed in parsedCollectionGids()) {
            result.add(parsed.ownerCompositeKey)
        }
        val uid = listCreateUserid.trim()
        val lid = listCreateListid.trim()
        if (isPositiveNumericId(uid) && isPositiveNumericId(lid)) {
            result.add("src:$uid:$lid")
        }
        return result
    }

    internal fun globalSpecialIds(): Set<String> {
        val result = LinkedHashSet<String>()
        val sid = specialId.trim()
        if (isPositiveNumericId(sid)) {
            result.add(sid)
        }
        for (parsed in parsedCollectionGids()) {
            if (parsed.isLegacySpecialCollection) {
                result.add(parsed.ownerListId)
            }
        }
        return result
    }

    /**
     * 生成全局无碰撞的命名空间缓存键集合（用于跨歌单元信息缓存 `collectedPlaylistMetaCache`）：
     * - 严格隔离 `collection_*` 完整 GID / 4 段规范核心、源作者复合键 `src:{uid}:{lid}` 与全局专题号 `sid:{specialId}`；
     * - 严禁写入 `collection_3_` 的裸第 4 段、裸 `listCreateListid` 或当前账号局部 `listId`，彻底杜绝跨歌单缓存串味。
     */
    fun globalCacheKeys(): Set<String> {
        if (isPureLocalPlaylist) {
            val cleanLocalId = id.trim().lowercase(java.util.Locale.ROOT)
            return if (cleanLocalId.isNotEmpty()) setOf(cleanLocalId) else emptySet()
        }
        val result = LinkedHashSet<String>()
        for (raw in listOf(globalCollectionId, listCreateGid, id)) {
            val clean = raw.trim().lowercase(java.util.Locale.ROOT)
            val parsed = parseCollectionGid(clean) ?: continue
            result.add(clean)
            result.add(parsed.canonicalCore)
            result.add(parsed.ownerCompositeKey)
            if (parsed.isLegacySpecialCollection) {
                result.add("sid:${parsed.ownerListId}")
            }
        }
        val uid = listCreateUserid.trim()
        val lid = listCreateListid.trim()
        if (isPositiveNumericId(uid) && isPositiveNumericId(lid)) {
            result.add("src:$uid:$lid")
        }
        val sid = specialId.trim()
        if (isPositiveNumericId(sid)) {
            result.add("sid:$sid")
        }
        if (result.isEmpty() && !isCreatedByMe && !isLiked) {
            val cleanId = id.trim()
            if (isPositiveNumericId(cleanId)) {
                result.add("sid:$cleanId")
            }
        }
        return result
    }

    /**
     * 提取歌单的身份标识集合（严格命名空间隔离）：
     * - 纯本地歌单仅包含自身 `local_pl_*` ID；
     * - 云端歌单包含全局无碰撞键 `globalCacheKeys()`；若自身尚无 `collection_*` GID，则保留自身 `id`；
     * - 严禁将 `collection_3_` 第 4 段、裸 `listCreateListid` 或外部收藏歌单的局部 `listId` 混入全局键集合。
     */
    fun candidateIdentityKeys(): Set<String> {
        val cleanId = id.trim().lowercase(java.util.Locale.ROOT)
        if (isPureLocalPlaylist) {
            return if (cleanId.isNotEmpty()) setOf(cleanId) else emptySet()
        }
        val result = LinkedHashSet<String>()
        result.addAll(globalCacheKeys())
        if (parsedCollectionGids().isEmpty() && cleanId.isNotEmpty() && cleanId != "0") {
            result.add(cleanId)
        }
        if ((isCreatedByMe || isLiked) && listId > 0L) {
            result.add("my_lid:$listId")
        }
        return result
    }

    fun matchesIdentifier(rawId: String?): Boolean {
        val clean = rawId?.trim().orEmpty()
        if (clean.isEmpty() || clean == "0") return false
        val cleanLower = clean.lowercase(java.util.Locale.ROOT)

        if (cleanLower == "like") return isLiked || id.equals("like", ignoreCase = true)
        if (cleanLower == "history") return id.equals("history", ignoreCase = true)

        if (isPureLocalPlaylist || cleanLower.startsWith("local_pl_")) {
            return isPureLocalPlaylist && id.trim().equals(clean, ignoreCase = true)
        }

        // 形态 A：目标是明确全局集合 GID (collection_{type}_{uid}_{lid}[_{flag}])
        val targetGid = parseCollectionGid(clean)
        if (targetGid != null) {
            val myGids = parsedCollectionGids()
            if (myGids.isNotEmpty()) {
                return myGids.any { it.canonicalCore == targetGid.canonicalCore }
            }
            val myOwners = ownerCompositeKeys()
            if (myOwners.isNotEmpty()) {
                return targetGid.ownerCompositeKey in myOwners
            }
            if (targetGid.isLegacySpecialCollection) {
                if (targetGid.ownerListId in globalSpecialIds()) return true
                if (!isCreatedByMe && !isLiked && id.trim() == targetGid.ownerListId) return true
            }
            return false
        }

        // 形态 B：目标是纯数字 ID（外部 specialId，或历史无 GID 的自建歌单 listId）
        if (isPositiveNumericId(clean)) {
            if (id.trim() == clean) return true
            if (clean in globalSpecialIds()) return true
            if (isCreatedByMe && listId > 0L && listId.toString() == clean) return true
            return false
        }

        // 形态 C：其余非数字标识做精确字符串比对
        return id.trim().equals(clean, ignoreCase = true) ||
            globalCollectionId.trim().equals(clean, ignoreCase = true) ||
            listCreateGid.trim().equals(clean, ignoreCase = true)
    }

    fun isSamePlaylistAs(other: Playlist?): Boolean {
        if (other == null) return false
        if (this.isPureLocalPlaylist || other.isPureLocalPlaylist) {
            return this.isPureLocalPlaylist && other.isPureLocalPlaylist &&
                this.id.trim().equals(other.id.trim(), ignoreCase = true)
        }

        // 1. 强全局 GID 仲裁：双方均持有 collection_* 时以规范 GID 为唯一权威判定，绝不因局部号或重名串号
        val myGids = parsedCollectionGids()
        val otherGids = other.parsedCollectionGids()
        if (myGids.isNotEmpty() && otherGids.isNotEmpty()) {
            val otherCores = otherGids.mapTo(HashSet(otherGids.size)) { it.canonicalCore }
            return myGids.any { it.canonicalCore in otherCores }
        }

        // 2. 源作者复合键 (uid, lid) 与全局 specialId 仲裁
        val myOwners = ownerCompositeKeys()
        val otherOwners = other.ownerCompositeKeys()
        if (myOwners.isNotEmpty() && otherOwners.isNotEmpty()) {
            return myOwners.any { it in otherOwners }
        }

        val mySids = effectiveSpecialIdsForExternalComparison()
        val otherSids = other.effectiveSpecialIdsForExternalComparison()
        if (mySids.isNotEmpty() && otherSids.isNotEmpty()) {
            return mySids.any { it in otherSids }
        }

        // 3. 当前账号同类型云端槽位 listId（已排除上述全局 GID / 源作者 / specialId 冲突）
        if (this.listId > 0L && other.listId > 0L &&
            this.listId == other.listId &&
            this.isCreatedByMe == other.isCreatedByMe
        ) {
            return true
        }

        // 4. 精确非空 ID 匹配
        val myId = this.id.trim()
        val otherId = other.id.trim()
        if (myId.isNotEmpty() && myId != "0" && myId.equals(otherId, ignoreCase = true)) {
            return true
        }

        // 5. 标题安全兜底：仅在双方均为外部歌单、至少一方缺失全局 GID（且双方无任何 ID 冲突）、标题非通用且创作者不冲突时生效
        val t1 = title.trim()
        val t2 = other.title.trim()
        val isGenericTitle = t1.isEmpty() || t1 == "精选歌单" || t1 == "未命名歌单" || t1 == "我喜欢" || t1 == "我喜欢的音乐"
        if (!isGenericTitle && !this.isCreatedByMe && !other.isCreatedByMe && t1.equals(t2, ignoreCase = true)) {
            val c1 = creatorName.trim()
            val c2 = other.creatorName.trim()
            val creatorCompatible = c1.isEmpty() || c2.isEmpty() || c1.equals(c2, ignoreCase = true)
            if (creatorCompatible) {
                return true
            }
        }
        return false
    }

    private fun effectiveSpecialIdsForExternalComparison(): Set<String> {
        val result = LinkedHashSet<String>()
        result.addAll(globalSpecialIds())
        if (!isCreatedByMe && !isLiked && parsedCollectionGids().isEmpty()) {
            val cleanId = id.trim()
            if (isPositiveNumericId(cleanId)) {
                result.add(cleanId)
            }
        }
        return result
    }

    @Suppress("USELESS_ELVIS")
    fun sanitizeFromJson(): Playlist {
        val safeCoverUrl = (coverUrl as String?) ?: ""
        return Playlist(
            id = (id as String?) ?: "",
            title = (title as String?) ?: "",
            coverUrl = safeCoverUrl,
            trackCount = trackCount,
            playCount = (playCount as String?) ?: "",
            description = (description as String?) ?: "",
            creatorName = (creatorName as String?) ?: "",
            isCreatedByMe = isCreatedByMe,
            isFavorite = isFavorite,
            isLiked = isLiked,
            listId = listId,
            globalCollectionId = (globalCollectionId as String?) ?: "",
            totalVersion = totalVersion,
            listCreateUserid = (listCreateUserid as String?) ?: "",
            listCreateListid = (listCreateListid as String?) ?: "",
            listCreateGid = (listCreateGid as String?) ?: "",
            specialId = (specialId as String?) ?: "",
            isLocalOnly = isLocalOnly || ((id as String?)?.startsWith("local_pl_") == true),
            hasCustomCover = hasCustomCover || isCustomPlaylistCoverUrl(safeCoverUrl)
        )
    }

    companion object {
        data class ParsedCollectionGid(
            val collectionType: String,
            val ownerUid: String,
            val ownerListId: String,
            val canonicalCore: String
        ) {
            /** 老版 `collection_1_{uid}_{specialId}_0` 的第 4 段即全局唯一 specialId；`collection_3_` 的第 4 段仅为原作者局部歌单号 */
            val isLegacySpecialCollection: Boolean
                get() = collectionType == "1"

            val ownerCompositeKey: String
                get() = "src:$ownerUid:$ownerListId"
        }

        internal fun isPositiveNumericId(raw: String?): Boolean {
            val clean = raw?.trim().orEmpty()
            return clean.isNotEmpty() && clean != "0" && clean.all(Char::isDigit)
        }

        /**
         * 解析酷狗全局歌单集合 ID：`collection_{type}_{ownerUid}_{ownerListId}[_{flag}]`。
         * 仅在 `collectionType == "1"` 时 `ownerListId` 等价于全局 `specialId`；
         * `collectionType == "3"` 下的 `ownerListId` 仅为 `ownerUid` 账号内自增局部号，不可直接作为全局 ID 使用。
         */
        fun parseCollectionGid(raw: String?): ParsedCollectionGid? {
            val clean = raw?.trim().orEmpty().lowercase(java.util.Locale.ROOT)
            if (!clean.startsWith("collection_")) return null
            val parts = clean.split("_")
            if (parts.size < 4) return null
            val type = parts[1].trim()
            val uid = parts[2].trim()
            val lid = parts[3].trim()
            if (type.isEmpty() || !type.all(Char::isDigit)) return null
            if (!isPositiveNumericId(uid) || !isPositiveNumericId(lid)) return null
            return ParsedCollectionGid(
                collectionType = type,
                ownerUid = uid,
                ownerListId = lid,
                canonicalCore = "collection_${type}_${uid}_${lid}"
            )
        }

        /**
         * 仅当 GID 为老版专题格式 `collection_1_{uid}_{specialId}_...` 时提取全局 specialId；
         * 对 `collection_3_` 明确返回 null，彻底避免将原作者局部歌单号误作全局 specialId。
         */
        fun extractLegacySpecialIdFromGid(raw: String?): String? =
            parseCollectionGid(raw)?.takeIf { it.isLegacySpecialCollection }?.ownerListId

        /**
         * 判断封面 URL / 云端相对路径是否属于「用户自定义歌单封面」：
         * - 命中酷狗自定义图床路径 (`custom/...` / `.../custom/...` / `.../userpic/...` / `.../ugc/...`)
         *   或本机自定义覆盖目录 (`/custom_playlist_covers/`) 返回 true；
         * - 空白串、歌曲封面 (`stdmusic/...`)、本地音频内嵌封面等均返回 false。
         */
        fun isCustomPlaylistCoverUrl(rawUrl: String?): Boolean {
            val clean = rawUrl?.trim().orEmpty()
            if (clean.isEmpty()) return false
            val lower = clean.lowercase()
            if (lower.contains("/custom_playlist_covers/")) return true
            if (lower.startsWith("custom/") || lower.contains("/custom/")) return true
            if (lower.startsWith("userpic/") || lower.contains("/userpic/")) return true
            if (lower.startsWith("ugc/") || lower.contains("/ugc/")) return true
            return false
        }
    }
}
