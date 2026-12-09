package com.concept.music.data.model

import androidx.compose.runtime.Immutable

/**
 * 榜单广场二级 Tab（严格遵循「核心热门优先、特色衍生后置」顺序）：
 * 前 4 个为核心优先榜，后 4 个（`isSecondary = true`）放在后方不优先展示。
 */
enum class RankPlazaTab(
    val label: String,
    val subtitle: String,
    val isSecondary: Boolean = false
) {
    SINGLE_RANKS("单曲榜", "官方实时可播单曲榜"),
    SINGERS("歌手榜", "地区 × 性别热门歌手榜"),
    NEW_ALBUMS("新碟·专辑", "新碟上架与官方唱片店"),
    PLAYLISTS("精选歌单", "类目精选 · 主题 · 音效"),
    SCENES("场景热榜", "官方场景氛围歌单", isSecondary = true),
    IP_ZONES("IP 专区", "影视动漫游戏综艺专区", isSecondary = true),
    LONG_AUDIO("听书榜", "有声书与广播剧热榜", isSecondary = true),
    SHEET_MUSIC("曲谱榜", "吉他 / 钢琴 / 尤克里里 / 简谱", isSecondary = true);

    companion object {
        fun fromKey(raw: String?): RankPlazaTab {
            if (raw.isNullOrBlank()) return SINGLE_RANKS
            return entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) } ?: SINGLE_RANKS
        }
    }
}

/** 官方歌单分类标签 */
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

/** 唱片店分类专辑分组（`/zhuanjidata/v3/album_shop_v2/get_classify_data`） */
@Immutable
data class AlbumShopSection(
    val title: String,
    val albums: List<AlbumItem>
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

/** 场景热榜类目（`/scene/v1/scene/list`，后置） */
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

/** IP 专区条目（`yuekucategory /v1/zone/index`，后置） */
@Immutable
data class IpZoneItem(
    val id: String,
    val ipId: Int,
    val name: String,
    val subtitle: String = "",
    val coverUrl: String = ""
)

/** 听书榜分组与条目（`/longaudio/v1/home_new/rank_card_recommend`，后置） */
@Immutable
data class LongAudioRankEntry(
    val id: String,
    val title: String,
    val author: String = "",
    val coverUrl: String = "",
    val playCountText: String = "",
    val intro: String = "",
    val category: String = ""
)

@Immutable
data class LongAudioRankSection(
    val title: String,
    val subtitle: String = "",
    val items: List<LongAudioRankEntry>
)

/** 曲谱榜条目（`/opern/v1/home/get_rank_opern`，后置） */
@Immutable
data class SheetRankItem(
    val id: String,
    val title: String,
    val artist: String = "",
    val coverUrl: String = "",
    val instrumentLabel: String = "",
    val levelLabel: String = "",
    val playCount: Long = 0L,
    val albumAudioId: String = "",
    val sheetCount: Int = 0,
    val tune: String = "",
    val updateDate: String = ""
)
