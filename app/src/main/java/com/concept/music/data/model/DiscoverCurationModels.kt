package com.concept.music.data.model

import androidx.compose.runtime.Immutable

/**
 * 发现页「灵感歌单」模块一级分类 Tab：
 * - [PLAYLISTS]：精选歌单（精选 · 主题 · 音效）
 * - [SCENES]：场景热榜（场景歌单 · 官方子标签 · 排序筛选）
 */
enum class DiscoverCurationTab(
    val label: String,
    val subtitle: String
) {
    PLAYLISTS("精选歌单", "精选 · 主题 · 音效"),
    SCENES("场景热榜", "场景歌单");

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
    val tag: String = ""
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

/** 场景热榜官方子标签（`/scene/v1/scene/module` `content_type == 1`） */
@Immutable
data class SceneSubTagItem(
    val tagId: Int,
    val name: String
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
