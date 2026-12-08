package com.concept.music.data.model

import androidx.compose.runtime.Immutable

/**
 * 酷狗官方排行榜数据模型（兼容流式序列化 `FastModelTypeAdapters.rankItemAdapter`）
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
    val totalSongs: Int = 100,
    val apiRankType: Int = 1,
    val intro: String = "",
    val bannerUrl: String = "",
    val isVol: Boolean = false,
    val latestVolId: Int = 0,
    val publishDate: String = "",
    val isCityRank: Boolean = false,
    val playTimes: Long = 0L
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
            totalSongs = totalSongs,
            apiRankType = if (apiRankType > 0) apiRankType else 1,
            intro = ((intro as Any?) as? String) ?: "",
            bannerUrl = ((bannerUrl as Any?) as? String) ?: "",
            isVol = isVol,
            latestVolId = latestVolId.coerceAtLeast(0),
            publishDate = ((publishDate as Any?) as? String) ?: "",
            isCityRank = isCityRank,
            playTimes = playTimes.coerceAtLeast(0L)
        )
    }
}

/** 排行榜单期历史快照条目 */
@Immutable
data class RankVolumeItem(
    val volId: Int,
    val volName: String,
    val year: String,
    val dateText: String = ""
)

/** 排行榜按年份分组的历史期数 */
@Immutable
data class RankVolumeYearGroup(
    val year: String,
    val volumes: List<RankVolumeItem>
)

/** 榜单曲目排名变化趋势（内存轻量缓存，不膨胀 Song 磁盘快照） */
@Immutable
data class RankSongTrend(
    val sort: Int = 0,
    val lastSort: Int = 0,
    val rankCount: Int = 0,
    val isNew: Boolean = false,
    val recommendReason: String = ""
) {
    val delta: Int
        get() = if (lastSort > 0 && sort > 0) lastSort - sort else 0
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
