package com.concept.music.data.model

import androidx.compose.runtime.Immutable

/**
 * 酷狗官方排行榜数据模型
 */
@Immutable
data class RankItem(
    val rankId: Int,
    val rankName: String,
    val coverUrl: String,
    val updateFrequency: String = "每日更新",
    val topSongsPreview: List<String> = emptyList(),
    val rankType: Int = 1,
    val category: String = "官方热榜",
    val totalSongs: Int = 100
) {
    @Suppress("USELESS_CAST", "USELESS_ELVIS", "SENSELESS_COMPARISON")
    fun sanitizeFromJson(): RankItem {
        val rawPreview = (topSongsPreview as Any?) as? Iterable<*>
        return RankItem(
            rankId = rankId,
            rankName = ((rankName as Any?) as? String) ?: "",
            coverUrl = ((coverUrl as Any?) as? String) ?: "",
            updateFrequency = ((updateFrequency as Any?) as? String) ?: "每日更新",
            topSongsPreview = rawPreview?.filterIsInstance<String>() ?: emptyList(),
            rankType = rankType,
            category = ((category as Any?) as? String) ?: "官方热榜",
            totalSongs = totalSongs
        )
    }
}

/**
 * 酷狗官方电台频道模型
 */
@Immutable
data class FmChannel(
    val id: String,
    val name: String,
    val coverUrl: String = "",
    val desc: String = "",
    val category: String = "推荐电台",
    val fmType: Int = 2,
    val listenerCountText: String = "2.6w 人正在听"
) {
    val description: String get() = desc

    @Suppress("USELESS_CAST", "USELESS_ELVIS", "SENSELESS_COMPARISON")
    fun sanitizeFromJson(): FmChannel = FmChannel(
        id = ((id as Any?) as? String) ?: "",
        name = ((name as Any?) as? String) ?: "",
        coverUrl = ((coverUrl as Any?) as? String) ?: "",
        desc = ((desc as Any?) as? String) ?: "",
        category = ((category as Any?) as? String) ?: "推荐电台",
        fmType = fmType,
        listenerCountText = ((listenerCountText as Any?) as? String) ?: "2.6w 人正在听"
    )
}

/**
 * 新歌速递分组/批次模型（支持今日最新、近3日、近5日及语种分类）
 */
@Immutable
data class NewSongPeriodGroup(
    val key: String,
    val label: String,
    val subtitle: String,
    val songs: List<Song>
)
