package com.concept.music.data.model

import androidx.compose.runtime.Immutable

/**
 * 发现页与独立页「灵感歌单」一级分类 Tab：
 * - [PLAYLISTS]：精选（发现页预览推荐歌单封面，独立页聚合推荐 / 主题 / 音效 / 全部分类）
 * - [SCENES]：场景（发现页按时段展示场景氛围封面，独立页提供沉浸场景歌单与细分标签筛选）
 */
enum class DiscoverCurationTab(
    val label: String,
    val subtitle: String
) {
    PLAYLISTS("精选", "灵感好歌单"),
    SCENES("场景", "此刻氛围");

    companion object {
        fun fromKey(raw: String?): DiscoverCurationTab {
            if (raw.isNullOrBlank()) return PLAYLISTS
            return entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) } ?: PLAYLISTS
        }
    }
}

/** 官方歌单分类标签（`/pubsongs/v1/get_tags_by_type`） */
@Immutable
data class PlaylistTagItem(
    val id: Int,
    val name: String,
    val category: String = ""
)

/** 官方主题歌单条目（`/v2/getthemelist`） */
@Immutable
data class ThemePlaylistItem(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val coverUrl: String = "",
    val playCount: Long = 0L,
    val tag: String = "",
    /** 官方推荐展示时间窗（当天分钟偏移 `0..1439` 的 `[startMin, endMin]` 列表，支持跨午夜） */
    val showTimeWindows: List<Pair<Int, Int>> = emptyList()
)

/** 场景热榜类目（`/scene/v1/scene/list`） */
@Immutable
data class SceneCategoryItem(
    val id: String,
    val name: String,
    val subtitle: String = "",
    val coverUrl: String = "",
    val viewCountText: String = "",
    val songCount: Int = 0
)

/** 场景热榜官方子标签（`/scene/v1/scene/module` `content_type == 1`，经结构化清洗与同名合并） */
@Immutable
data class SceneSubTagItem(
    val tagId: Int,
    val name: String,
    val chipLabel: String = name,
    val groupName: String = "",
    val aliasTagIds: List<Int> = if (tagId > 0) listOf(tagId) else emptyList(),
    val subtitle: String = ""
)

/** 场景热榜子标签目录（分离清洗后的可见子标签与吸收进顶层「全部」的官方总池 ID） */
@Immutable
data class SceneSubTagCatalog(
    val subTags: List<SceneSubTagItem> = emptyList(),
    val officialAllTagIds: List<Int> = emptyList()
)

/** 精选/音效歌单分页结果 */
@Immutable
data class CurationPlaylistPage(
    val items: List<PlaylistItem> = emptyList(),
    val page: Int = 1,
    val hasMore: Boolean = false,
    val totalCount: Int = 0,
    val sessionToken: String = "",
    val sourceChannel: String = "",
    val failed: Boolean = false
)

/** 场景歌单原始条目（保留 `createTimeSec` 与 `orderIndex` 以便按 `sceneId + tagId` 共享底池本地 0ms 排序） */
@Immutable
data class ScenePlaylistEntry(
    val playlist: PlaylistItem,
    val createTimeSec: Long = 0L,
    val orderIndex: Int = 0
)

/** 场景歌单多分组轮询分页结果 */
@Immutable
data class ScenePlaylistPage(
    val entries: List<ScenePlaylistEntry> = emptyList(),
    /** 每个待拉取分组对应的下一页页码（`groupIdx -> nextPage`）；已枯竭分组会被移除 */
    val remainingGroupPages: Map<Int, Int> = emptyMap(),
    /** 下一次轮询起始分组游标 */
    val nextGroupCursor: Int = 0,
    val hasMore: Boolean = false,
    val failed: Boolean = false
)

/** 单曲官方在榜成绩单概要（`/grow/v1/song_ranking/play_page/ranking_info`，免登录） */
@Immutable
data class SongRankingSummary(
    val hasRanking: Boolean,
    val headline: String = "",
    val badges: List<String> = emptyList(),
    val rankCount: Int = 0,
    val bestRank: Int = 0,
    val topRankName: String = ""
)
