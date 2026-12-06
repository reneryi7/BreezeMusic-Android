package com.concept.music.data.kugou

import com.concept.music.data.model.FmChannel
import com.concept.music.data.model.Song
import com.concept.music.data.recommendation.SongLangTag
import com.concept.music.data.recommendation.SongTagMetadataCache
import java.util.Locale

/**
 * 电台单曲品类纯净度守卫规则：
 * - 优先消费酷狗官方接口随曲下发的 `Song.language`（`trans_param.language`）与 `SongTagMetadataCache` 权威判定；
 * - 严格拦截无版权、伴奏、变速/喊麦/DJ 魔改、跨语种串味、助眠/器乐台混入吵闹人声等跑题曲目。
 */
internal data class FmPurityRule(
    val allowedLangCodes: Set<String> = emptySet(),
    val blockedLangCodes: Set<String> = emptySet(),
    val allowDjOrRemix: Boolean = false,
    val allowCoverVersions: Boolean = false,
    val requireInstrumentalOrAmbient: Boolean = false,
    val preferGentleMood: Boolean = false,
    val requireAcgOrJapaneseFlavor: Boolean = false,
    val blockedTitleKeywords: List<String> = emptyList(),
    val blockedPlaylistKeywords: List<String> = emptyList()
)

internal data class CuratedFmStationSpec(
    val id: String,
    val name: String,
    val desc: String,
    val category: String,
    val primaryFmid: String,
    val secondaryFmids: List<String> = emptyList(),
    val styleTagId: String = "",
    val playlistCategoryId: Int = 0,
    val listenerCountText: String = "",
    val fallbackKeywords: List<String> = emptyList(),
    val purityRule: FmPurityRule = FmPurityRule(),
    val fmType: Int = 2
) {
    val allFmids: List<String>
        get() = (listOf(primaryFmid) + secondaryFmids).filter { it.isNotBlank() }.distinct()

    fun toFmChannel(coverUrl: String = ""): FmChannel = FmChannel(
        id = id,
        name = name,
        coverUrl = coverUrl,
        desc = desc,
        category = category,
        fmType = fmType,
        listenerCountText = listenerCountText.ifBlank { "${(18 + (id.hashCode() and 0x7F) % 72)}.${(id.length * 3) % 10}k 正在漫游" }
    )
}

internal val FM_CATEGORY_DISPLAY_ORDER: List<String> = listOf(
    "热门推荐",
    "语种精选",
    "曲风流派",
    "国风二次元",
    "电音律动",
    "心情氛围",
    "生活场景",
    "年代器乐"
)

private val RULE_GENERAL_CLEAN = FmPurityRule(
    blockedPlaylistKeywords = listOf("广场舞", "喊麦", "促销", "胎教", "儿歌", "养生", "美发", "DJ串烧")
)

private val RULE_MANDARIN_STRICT = FmPurityRule(
    allowedLangCodes = setOf(SongLangTag.MANDARIN.code),
    blockedLangCodes = setOf(
        SongLangTag.ENGLISH.code,
        SongLangTag.JAPANESE.code,
        SongLangTag.KOREAN.code,
        SongLangTag.INSTRUMENTAL.code
    ),
    blockedPlaylistKeywords = listOf("欧美", "英语", "日语", "韩语", "纯音乐", "DJ", "慢摇", "广场舞")
)

private val RULE_CANTONESE_STRICT = FmPurityRule(
    allowedLangCodes = setOf(SongLangTag.CANTONESE.code),
    blockedLangCodes = setOf(
        SongLangTag.ENGLISH.code,
        SongLangTag.JAPANESE.code,
        SongLangTag.KOREAN.code,
        SongLangTag.INSTRUMENTAL.code
    ),
    blockedPlaylistKeywords = listOf("DJ", "夜店", "慢摇", "蹦迪", "串烧", "欧美", "日语", "韩语")
)

private val RULE_ENGLISH_STRICT = FmPurityRule(
    allowedLangCodes = setOf(SongLangTag.ENGLISH.code),
    blockedLangCodes = setOf(
        SongLangTag.MANDARIN.code,
        SongLangTag.CANTONESE.code,
        SongLangTag.JAPANESE.code,
        SongLangTag.KOREAN.code
    ),
    blockedTitleKeywords = listOf("黑恶势力", "广场舞", "喊麦", "鬼畜", "土嗨"),
    blockedPlaylistKeywords = listOf("华语", "国语", "粤语", "广场舞", "喊麦", "中文DJ")
)

private val RULE_JAPANESE_STRICT = FmPurityRule(
    allowedLangCodes = setOf(SongLangTag.JAPANESE.code),
    blockedLangCodes = setOf(
        SongLangTag.MANDARIN.code,
        SongLangTag.CANTONESE.code,
        SongLangTag.KOREAN.code
    ),
    blockedTitleKeywords = listOf("喊麦", "广场舞", "土嗨", "中文版"),
    blockedPlaylistKeywords = listOf("国语", "粤语", "广场舞", "DJ慢摇")
)

private val RULE_KOREAN_STRICT = FmPurityRule(
    allowedLangCodes = setOf(SongLangTag.KOREAN.code),
    blockedLangCodes = setOf(
        SongLangTag.MANDARIN.code,
        SongLangTag.CANTONESE.code,
        SongLangTag.JAPANESE.code
    ),
    blockedTitleKeywords = listOf("喊麦", "广场舞", "中文版"),
    blockedPlaylistKeywords = listOf("国语", "粤语", "广场舞", "DJ慢摇")
)

private val RULE_ACG_STRICT = FmPurityRule(
    blockedLangCodes = setOf(SongLangTag.CANTONESE.code),
    requireAcgOrJapaneseFlavor = true,
    blockedTitleKeywords = listOf("好孩子", "广场舞", "喊麦", "土嗨", "dj慢摇", "社会摇", "二人转"),
    blockedPlaylistKeywords = listOf("广场舞", "喊麦", "土嗨", "养生", "DJ慢摇")
)

private val RULE_INSTRUMENTAL_STRICT = FmPurityRule(
    allowedLangCodes = setOf(SongLangTag.INSTRUMENTAL.code),
    requireInstrumentalOrAmbient = true,
    preferGentleMood = true,
    blockedTitleKeywords = listOf("dj", "慢摇", "串烧", "蹦迪", "喊麦", "重低音", "广场舞", "说唱", "rap", "土嗨", "摇滚", "金属"),
    blockedPlaylistKeywords = listOf("DJ", "舞曲", "蹦迪", "喊麦", "广场舞", "重低音", "养生调理", "固元益肾")
)

private val RULE_GENTLE_SCENE = FmPurityRule(
    preferGentleMood = true,
    blockedTitleKeywords = listOf("dj", "慢摇", "串烧", "蹦迪", "喊麦", "重低音", "广场舞", "土嗨", "社会摇", "硬核说唱"),
    blockedPlaylistKeywords = listOf("DJ", "夜店", "蹦迪", "喊麦", "广场舞", "重低音", "土嗨")
)

private val RULE_ELECTRONIC_CLEAN = FmPurityRule(
    allowDjOrRemix = true,
    blockedTitleKeywords = listOf("喊麦", "社会摇", "广场舞", "二人转", "黑恶势力"),
    blockedPlaylistKeywords = listOf("广场舞", "喊麦", "二人转", "养生", "胎教")
)

private val RULE_DJ_EXPLICIT = FmPurityRule(
    allowDjOrRemix = true,
    allowCoverVersions = true,
    blockedTitleKeywords = listOf("儿歌", "胎教", "故事", "助眠", "黑恶势力"),
    blockedPlaylistKeywords = listOf("儿歌", "胎教", "助眠", "古典")
)

private val RULE_GENRE_CLEAN = FmPurityRule(
    blockedLangCodes = setOf(SongLangTag.INSTRUMENTAL.code),
    blockedTitleKeywords = listOf("伴奏", "喊麦", "广场舞", "土嗨", "社会摇", "胎教", "儿歌"),
    blockedPlaylistKeywords = listOf("广场舞", "喊麦", "养生", "胎教", "儿歌", "DJ慢摇", "夜店")
)

private val RULE_CLASSICS_CLEAN = FmPurityRule(
    allowedLangCodes = setOf(SongLangTag.MANDARIN.code, SongLangTag.CANTONESE.code),
    blockedLangCodes = setOf(
        SongLangTag.ENGLISH.code,
        SongLangTag.JAPANESE.code,
        SongLangTag.KOREAN.code,
        SongLangTag.INSTRUMENTAL.code
    ),
    blockedTitleKeywords = listOf("0.8x", "0.9x", "1.2x", "dj", "慢摇", "喊麦", "烟嗓"),
    blockedPlaylistKeywords = listOf("DJ", "慢摇", "蹦迪", "夜店", "广场舞", "欧美", "日韩")
)

/**
 * 8 大精选分类 × 70 个高频精品电台矩阵（全量对齐酷狗官方 /v1/class_fm_song 真实数字 fmid，每类均为工整偶数）：
 * - 热门推荐 (6) + 语种精选 (10) + 曲风流派 (12) + 国风二次元 (8) + 电音律动 (8) + 心情氛围 (8) + 生活场景 (10) + 年代器乐 (8) = 70 台；
 * - 完整保留全部历史旧 ID（hot/classics/canton/english/acg/rock/folk/rnb/jazz_lofi/sleep），实现本地缓存与场景入口零迁移成本兼容。
 */
internal val CURATED_FM_STATION_SPECS: List<CuratedFmStationSpec> = listOf(
    // ==================== 1. 热门推荐 (6) ====================
    CuratedFmStationSpec(
        id = "hot",
        name = "流行风向标",
        desc = "全网实时热播流行金曲，不间断漫游",
        category = "热门推荐",
        primaryFmid = "1",
        secondaryFmids = listOf("457", "299"),
        styleTagId = "S14",
        playlistCategoryId = 9,
        listenerCountText = "86.4k 正在漫游",
        fallbackKeywords = listOf("华语流行 热歌", "全网热播 流行金曲", "华语热门 单曲循环"),
        purityRule = RULE_GENERAL_CLEAN
    ),
    CuratedFmStationSpec(
        id = "new_hits",
        name = "新歌尝鲜台",
        desc = "第一时间速递华语与潮流新发单曲",
        category = "热门推荐",
        primaryFmid = "4",
        secondaryFmids = listOf("463", "1268"),
        playlistCategoryId = 1084,
        listenerCountText = "58.2k 正在漫游",
        fallbackKeywords = listOf("新歌速递 华语新歌", "近期热门 新歌精选", "潮流新曲 官方原唱"),
        purityRule = RULE_GENERAL_CLEAN
    ),
    CuratedFmStationSpec(
        id = "hot_comments",
        name = "热评 10W+ 金曲",
        desc = "万千听友在评论区共鸣的宝藏热歌",
        category = "热门推荐",
        primaryFmid = "974",
        secondaryFmids = listOf("63", "1306"),
        playlistCategoryId = 1084,
        listenerCountText = "71.9k 正在漫游",
        fallbackKeywords = listOf("热评十万 经典好歌", "成名曲 必听金曲", "单曲循环 热门单曲"),
        purityRule = RULE_GENERAL_CLEAN
    ),
    CuratedFmStationSpec(
        id = "ktv_hits",
        name = "KTV 必点金曲",
        desc = "开口即大合唱，聚会麦霸必备清单",
        category = "热门推荐",
        primaryFmid = "73",
        secondaryFmids = listOf("482", "454", "455"),
        styleTagId = "C6",
        playlistCategoryId = 72,
        listenerCountText = "62.7k 正在漫游",
        fallbackKeywords = listOf("KTV必点 华语大合唱", "麦霸金曲 经典情歌", "热门K歌 原唱"),
        purityRule = RULE_GENERAL_CLEAN
    ),
    CuratedFmStationSpec(
        id = "viral_hits",
        name = "短视频爆款台",
        desc = "近期高频刷屏的洗脑副歌与潮流热单",
        category = "热门推荐",
        primaryFmid = "1048",
        secondaryFmids = listOf("2", "1480"),
        styleTagId = "S19",
        playlistCategoryId = 35,
        listenerCountText = "67.5k 正在漫游",
        fallbackKeywords = listOf("短视频热门 网络流行", "爆款热歌 飙升单曲", "网络热歌 精选"),
        purityRule = RULE_GENERAL_CLEAN
    ),
    CuratedFmStationSpec(
        id = "duet_love",
        name = "情歌对唱台",
        desc = "男女声温柔交织，浪漫合唱百听不厌",
        category = "热门推荐",
        primaryFmid = "61",
        secondaryFmids = listOf("456", "1244"),
        playlistCategoryId = 68,
        listenerCountText = "44.8k 正在漫游",
        fallbackKeywords = listOf("男女对唱 经典情歌", "合唱金曲 浪漫对唱", "华语对唱 原唱"),
        purityRule = RULE_GENERAL_CLEAN
    ),

    // ==================== 2. 语种精选 (10) ====================
    CuratedFmStationSpec(
        id = "mandarin",
        name = "华语流行台",
        desc = "纯粹国语精选，覆盖华语主流与实力唱将",
        category = "语种精选",
        primaryFmid = "18",
        secondaryFmids = listOf("576", "457", "463"),
        styleTagId = "S14",
        playlistCategoryId = 84,
        listenerCountText = "79.3k 正在漫游",
        fallbackKeywords = listOf("华语流行 国语金曲", "周杰伦 林俊杰 邓紫棋 国语", "毛不易 李荣浩 薛之谦 国语"),
        purityRule = RULE_MANDARIN_STRICT
    ),
    CuratedFmStationSpec(
        id = "canton",
        name = "粤语港乐台",
        desc = "维多利亚港的晚风与新老港乐情怀",
        category = "语种精选",
        primaryFmid = "20",
        secondaryFmids = listOf("577", "484", "1438"),
        styleTagId = "S15",
        playlistCategoryId = 19,
        listenerCountText = "56.8k 正在漫游",
        fallbackKeywords = listOf("粤语流行 港乐精选", "陈奕迅 张敬轩 杨千嬅 粤语", "林家谦 卫兰 周柏豪 粤语"),
        purityRule = RULE_CANTONESE_STRICT
    ),
    CuratedFmStationSpec(
        id = "canton_classic",
        name = "怀旧粤语台",
        desc = "黄金时代香港乐坛不朽金曲",
        category = "语种精选",
        primaryFmid = "94",
        secondaryFmids = listOf("483", "1410"),
        styleTagId = "L5",
        playlistCategoryId = 19,
        listenerCountText = "49.2k 正在漫游",
        fallbackKeywords = listOf("怀旧粤语 经典港乐", "Beyond 张学友 李克勤 粤语", "梅艳芳 谭咏麟 陈慧娴 粤语"),
        purityRule = RULE_CANTONESE_STRICT
    ),
    CuratedFmStationSpec(
        id = "english",
        name = "欧美潮流台",
        desc = "Billboard 榜首热单与欧美流行风向",
        category = "语种精选",
        primaryFmid = "19",
        secondaryFmids = listOf("578", "458", "465"),
        styleTagId = "S18",
        playlistCategoryId = 20,
        listenerCountText = "51.6k 正在漫游",
        fallbackKeywords = listOf("欧美流行 Billboard 热单", "Taylor Swift The Weeknd Dua Lipa", "Ed Sheeran Bruno Mars Ariana Grande"),
        purityRule = RULE_ENGLISH_STRICT
    ),
    CuratedFmStationSpec(
        id = "english_classic",
        name = "经典英文台",
        desc = "百听不厌的欧美时代金曲与抒情神作",
        category = "语种精选",
        primaryFmid = "706",
        secondaryFmids = listOf("1556", "1538", "839"),
        styleTagId = "L2",
        playlistCategoryId = 20,
        listenerCountText = "43.4k 正在漫游",
        fallbackKeywords = listOf("经典英文歌 欧美怀旧", "Coldplay Adele Maroon 5", "Westlife Backstreet Boys Carpenters"),
        purityRule = RULE_ENGLISH_STRICT
    ),
    CuratedFmStationSpec(
        id = "japanese",
        name = "日语流行台",
        desc = "当代 J-POP 都市夜色与细腻日系人声",
        category = "语种精选",
        primaryFmid = "21",
        secondaryFmids = listOf("579", "546", "467"),
        styleTagId = "S17",
        playlistCategoryId = 21,
        listenerCountText = "38.7k 正在漫游",
        fallbackKeywords = listOf("日语流行 J-POP 热门", "YOASOBI 米津玄师 髭男", "宇多田光 爱缪 菅田将晖 日语"),
        purityRule = RULE_JAPANESE_STRICT
    ),
    CuratedFmStationSpec(
        id = "japanese_classic",
        name = "日语经典台",
        desc = "平成时代经典日剧金曲与日系摇滚",
        category = "语种精选",
        primaryFmid = "1544",
        secondaryFmids = listOf("1470"),
        styleTagId = "L3",
        playlistCategoryId = 21,
        listenerCountText = "31.5k 正在漫游",
        fallbackKeywords = listOf("日语经典 怀旧日剧金曲", "中岛美雪 坂井泉水 ZARD", "仓木麻衣 滨崎步 Mr.Children"),
        purityRule = RULE_JAPANESE_STRICT
    ),
    CuratedFmStationSpec(
        id = "korean",
        name = "韩语 K-POP 台",
        desc = "首尔潮流节奏，精选人气男女团与 Solo 热曲",
        category = "语种精选",
        primaryFmid = "22",
        secondaryFmids = listOf("594", "459", "1550"),
        styleTagId = "S16",
        playlistCategoryId = 23,
        listenerCountText = "42.1k 正在漫游",
        fallbackKeywords = listOf("韩语流行 K-POP 热歌", "BLACKPINK aespa NewJeans IU", "BIGBANG BTS EXO 韩语"),
        purityRule = RULE_KOREAN_STRICT
    ),
    CuratedFmStationSpec(
        id = "korean_classic",
        name = "韩流经典台",
        desc = "二代三代团青春记忆与韩剧深情 OST",
        category = "语种精选",
        primaryFmid = "1548",
        secondaryFmids = listOf("466"),
        styleTagId = "L4",
        playlistCategoryId = 23,
        listenerCountText = "28.9k 正在漫游",
        fallbackKeywords = listOf("韩语经典 韩剧OST", "少女时代 T-ara BIGBANG", "白智英 脸红的思春期 韩语"),
        purityRule = RULE_KOREAN_STRICT
    ),
    CuratedFmStationSpec(
        id = "minnan",
        name = "闽南语经典台",
        desc = "海风与烟火气，拼搏豪情与深情闽南老歌",
        category = "语种精选",
        primaryFmid = "49",
        secondaryFmids = listOf("1254", "1266"),
        playlistCategoryId = 22,
        listenerCountText = "26.4k 正在漫游",
        fallbackKeywords = listOf("闽南语经典 老歌", "伍佰 江蕙 茄子蛋 闽南语", "叶启田 翁立友 闽南语"),
        purityRule = RULE_MANDARIN_STRICT
    ),

    // ==================== 3. 曲风流派 (12) ====================
    CuratedFmStationSpec(
        id = "rock",
        name = "经典摇滚台",
        desc = "失真吉他与硬朗鼓点，燃爆耳膜的摇滚力量",
        category = "曲风流派",
        primaryFmid = "9",
        secondaryFmids = listOf("1478", "1476", "1464"),
        styleTagId = "S11",
        playlistCategoryId = 27,
        listenerCountText = "35.8k 正在漫游",
        fallbackKeywords = listOf("经典摇滚 摇滚金曲", "Linkin Park Queen Bon Jovi", "Beyond 伍佰 崔健 摇滚"),
        purityRule = RULE_GENRE_CLEAN
    ),
    CuratedFmStationSpec(
        id = "cn_rock",
        name = "华语摇滚乐队",
        desc = "Livehouse 躁动现场感，华语乐队黄金阵营",
        category = "曲风流派",
        primaryFmid = "1466",
        secondaryFmids = listOf("2053", "1526"),
        styleTagId = "S11",
        playlistCategoryId = 27,
        listenerCountText = "33.2k 正在漫游",
        fallbackKeywords = listOf("华语摇滚 中国乐队", "五月天 新裤子 痛仰 乐队", "万能青年旅店 草东没有派对 告五人"),
        purityRule = RULE_GENRE_CLEAN
    ),
    CuratedFmStationSpec(
        id = "indie_rock",
        name = "英伦独立摇滚",
        desc = "迷幻雾都吉他声墙与另类独立摇滚品鉴",
        category = "曲风流派",
        primaryFmid = "1468",
        secondaryFmids = listOf("1472", "1474"),
        playlistCategoryId = 1078,
        listenerCountText = "24.6k 正在漫游",
        fallbackKeywords = listOf("英伦摇滚 独立摇滚", "Oasis Coldplay Radiohead Muse", "Arctic Monkeys The 1975 Blur"),
        purityRule = RULE_GENRE_CLEAN
    ),
    CuratedFmStationSpec(
        id = "folk",
        name = "民谣诗意台",
        desc = "一把木吉他与远方的来信，娓娓道来",
        category = "曲风流派",
        primaryFmid = "16",
        secondaryFmids = listOf("1522", "1520", "1518"),
        styleTagId = "S5",
        playlistCategoryId = 83,
        listenerCountText = "39.4k 正在漫游",
        fallbackKeywords = listOf("独立民谣 城市民谣", "赵雷 朴树 毛不易 民谣", "陈粒 房东的猫 郭顶 民谣"),
        purityRule = RULE_GENRE_CLEAN
    ),
    CuratedFmStationSpec(
        id = "cn_folk",
        name = "中文校园民谣",
        desc = "白衣飘飘的年代与清澈动人的校园原声",
        category = "曲风流派",
        primaryFmid = "550",
        secondaryFmids = listOf("1524", "1574"),
        styleTagId = "S5",
        playlistCategoryId = 83,
        listenerCountText = "31.9k 正在漫游",
        fallbackKeywords = listOf("校园民谣 中文民谣", "老狼 水木年华 许巍 民谣", "好妹妹 鹿先森 谢春花 民谣"),
        purityRule = RULE_GENRE_CLEAN
    ),
    CuratedFmStationSpec(
        id = "rnb",
        name = "R&B 微醺台",
        desc = "丝滑转音与慵懒律动，适合夜晚独自微醺",
        category = "曲风流派",
        primaryFmid = "13",
        secondaryFmids = listOf("1508", "1514", "1516"),
        styleTagId = "S7",
        playlistCategoryId = 30,
        listenerCountText = "34.7k 正在漫游",
        fallbackKeywords = listOf("华语R&B 陶喆 方大同", "节奏布鲁斯 R&B 律动", "周杰伦 袁娅维 单依纯 R&B"),
        purityRule = RULE_GENRE_CLEAN
    ),
    CuratedFmStationSpec(
        id = "hiphop",
        name = "潮流说唱台",
        desc = "全球 Hip-Hop 硬核鼓点与节奏 Flow",
        category = "曲风流派",
        primaryFmid = "14",
        secondaryFmids = listOf("1482", "1486"),
        styleTagId = "S4",
        playlistCategoryId = 31,
        listenerCountText = "30.8k 正在漫游",
        fallbackKeywords = listOf("欧美说唱 Hip-Hop Rap", "Kendrick Lamar Eminem Drake", "Travis Scott Kanye West 说唱"),
        purityRule = RULE_GENRE_CLEAN
    ),
    CuratedFmStationSpec(
        id = "cn_rap",
        name = "中文说唱现场",
        desc = "中文 Rap 实力厂牌与走心旋律说唱",
        category = "曲风流派",
        primaryFmid = "1484",
        secondaryFmids = listOf("1536"),
        styleTagId = "S4",
        playlistCategoryId = 31,
        listenerCountText = "29.5k 正在漫游",
        fallbackKeywords = listOf("中文说唱 华语Rap", "热狗 马思唯 艾热 说唱", "沙一汀 盛宇 乃万 说唱"),
        purityRule = RULE_GENRE_CLEAN
    ),
    CuratedFmStationSpec(
        id = "jazz",
        name = "爵士律动台",
        desc = "摇摆萨克斯与低音贝斯，优雅城市夜色",
        category = "曲风流派",
        primaryFmid = "10",
        secondaryFmids = listOf("1498", "1496", "1492"),
        styleTagId = "S6",
        playlistCategoryId = 32,
        listenerCountText = "27.3k 正在漫游",
        fallbackKeywords = listOf("爵士乐 Jazz 人声爵士", "小野丽莎 Norah Jones Frank Sinatra", "Kenny G 轻爵士 萨克斯"),
        purityRule = RULE_GENTLE_SCENE
    ),
    CuratedFmStationSpec(
        id = "bossa_nova",
        name = "巴萨诺瓦午后",
        desc = "巴西海岸轻快吉他与柔顺爵士摇摆",
        category = "曲风流派",
        primaryFmid = "1494",
        secondaryFmids = listOf("1492", "1328"),
        styleTagId = "S6",
        playlistCategoryId = 32,
        listenerCountText = "22.8k 正在漫游",
        fallbackKeywords = listOf("Bossa Nova 巴萨诺瓦", "小野丽莎 慵懒爵士", "午后爵士 小资情调"),
        purityRule = RULE_GENTLE_SCENE
    ),
    CuratedFmStationSpec(
        id = "blues_soul",
        name = "蓝调灵魂乐",
        desc = "醇厚蓝调吉他与复古 Soul/Funk 律动",
        category = "曲风流派",
        primaryFmid = "675",
        secondaryFmids = listOf("1514", "1512"),
        playlistCategoryId = 94,
        listenerCountText = "19.6k 正在漫游",
        fallbackKeywords = listOf("布鲁斯蓝调 Blues Soul", "Funk 灵魂乐 复古律动", "John Mayer Alicia Keys 蓝调"),
        purityRule = RULE_GENRE_CLEAN
    ),
    CuratedFmStationSpec(
        id = "classical",
        name = "古典交响台",
        desc = "殿堂级交响乐、协奏曲与室内乐巡礼",
        category = "曲风流派",
        primaryFmid = "15",
        secondaryFmids = listOf("1416", "1414", "1412", "1530"),
        styleTagId = "S12",
        playlistCategoryId = 28,
        listenerCountText = "25.4k 正在漫游",
        fallbackKeywords = listOf("古典音乐 交响曲 协奏曲", "肖邦 贝多芬 莫扎特 古典", "德彪西 柴可夫斯基 古典纯音"),
        purityRule = RULE_INSTRUMENTAL_STRICT
    ),

    // ==================== 4. 国风二次元 (8) ====================
    CuratedFmStationSpec(
        id = "guofeng",
        name = "古风雅韵台",
        desc = "烟雨江南与侠骨柔情，精选唯美国风佳作",
        category = "国风二次元",
        primaryFmid = "118",
        secondaryFmids = listOf("1384", "1382"),
        styleTagId = "S2",
        playlistCategoryId = 574,
        listenerCountText = "47.2k 正在漫游",
        fallbackKeywords = listOf("古风精选 唯美国风", "周深 银临 等什么君 古风", "河图 音频怪物 董贞 古风"),
        purityRule = RULE_GENRE_CLEAN
    ),
    CuratedFmStationSpec(
        id = "chinawind",
        name = "中国风精选",
        desc = "东方五声调式融合现代流行的华语神作",
        category = "国风二次元",
        primaryFmid = "83",
        secondaryFmids = listOf("1424", "1584"),
        styleTagId = "S2",
        playlistCategoryId = 11,
        listenerCountText = "45.6k 正在漫游",
        fallbackKeywords = listOf("中国风流行 华语经典", "周杰伦 许嵩 林俊杰 中国风", "李玉刚 霍尊 凤凰传奇 国风"),
        purityRule = RULE_GENRE_CLEAN
    ),
    CuratedFmStationSpec(
        id = "guofeng_sad",
        name = "伤感国风戏腔",
        desc = "婉转戏腔与古韵诗词，一曲道尽离愁别绪",
        category = "国风二次元",
        primaryFmid = "1390",
        secondaryFmids = listOf("118", "1382"),
        styleTagId = "S2",
        playlistCategoryId = 574,
        listenerCountText = "36.1k 正在漫游",
        fallbackKeywords = listOf("伤感国风 戏腔古风", "赤伶 牵丝戏 辞九门回忆", "梨花落 眉间雪 戏腔"),
        purityRule = RULE_GENRE_CLEAN
    ),
    CuratedFmStationSpec(
        id = "guofeng_inst",
        name = "国风民乐纯音",
        desc = "古筝笛箫与琵琶雅韵，静听千年东方弦歌",
        category = "国风二次元",
        primaryFmid = "1490",
        secondaryFmids = listOf("1460", "677"),
        playlistCategoryId = 1108,
        listenerCountText = "29.8k 正在漫游",
        fallbackKeywords = listOf("国风纯音乐 中国民乐", "古筝 笛子 琵琶 纯音乐", "林海 巫娜 仙侠配乐 纯音"),
        purityRule = RULE_INSTRUMENTAL_STRICT
    ),
    CuratedFmStationSpec(
        id = "acg",
        name = "二次元幻想台",
        desc = "经典番剧 OP/ED、V家名曲与异世界旋律",
        category = "国风二次元",
        primaryFmid = "318",
        secondaryFmids = listOf("1132", "1448"),
        styleTagId = "S10",
        playlistCategoryId = 77,
        listenerCountText = "44.5k 正在漫游",
        fallbackKeywords = listOf("二次元 动漫神曲 ACG", "YOASOBI LiSA Aimer 动漫", "RADWIMPS 泽野弘之 动漫OP"),
        purityRule = RULE_ACG_STRICT
    ),
    CuratedFmStationSpec(
        id = "anime_hot",
        name = "高燃动漫番剧",
        desc = "热血少年番主题曲与燃系日音名场面",
        category = "国风二次元",
        primaryFmid = "1132",
        secondaryFmids = listOf("1596", "1656"),
        styleTagId = "S10",
        playlistCategoryId = 77,
        listenerCountText = "38.9k 正在漫游",
        fallbackKeywords = listOf("热血动漫 高燃OP 燃系日音", "海贼王 火影 鬼灭 进击的巨人", "SPYAIR FLOW Linked Horizon"),
        purityRule = RULE_ACG_STRICT
    ),
    CuratedFmStationSpec(
        id = "game_ost",
        name = "热门游戏原声",
        desc = "史诗游戏交响配乐与二次元游戏精选 OST",
        category = "国风二次元",
        primaryFmid = "1634",
        secondaryFmids = listOf("897", "1452"),
        playlistCategoryId = 74,
        listenerCountText = "33.7k 正在漫游",
        fallbackKeywords = listOf("热门游戏原声 游戏OST", "HOYO-MiX 塞壬唱片 英雄联盟", "原神 明日方舟 崩坏 原声"),
        purityRule = RULE_GENERAL_CLEAN
    ),
    CuratedFmStationSpec(
        id = "jp_light",
        name = "日系轻音治愈",
        desc = "清新动画配乐、温柔八音盒与治愈日系声线",
        category = "国风二次元",
        primaryFmid = "1632",
        secondaryFmids = listOf("1172"),
        playlistCategoryId = 77,
        listenerCountText = "30.4k 正在漫游",
        fallbackKeywords = listOf("日系轻音 动漫治愈配乐", "久石让 宫崎骏 新海诚 原声", "花泽香菜 治愈日系 轻音"),
        purityRule = RULE_GENTLE_SCENE
    ),

    // ==================== 5. 电音律动 (8) ====================
    CuratedFmStationSpec(
        id = "edm",
        name = "EDM 电音热歌",
        desc = "全球电音节百大 DJ 热单与澎湃 Drop 能量",
        category = "电音律动",
        primaryFmid = "898",
        secondaryFmids = listOf("78", "1228"),
        styleTagId = "S3",
        playlistCategoryId = 33,
        listenerCountText = "46.3k 正在漫游",
        fallbackKeywords = listOf("EDM 电音热歌 百大DJ", "Alan Walker Avicii Martin Garrix", "The Chainsmokers Marshmello 电音"),
        purityRule = RULE_ELECTRONIC_CLEAN
    ),
    CuratedFmStationSpec(
        id = "electro_eu",
        name = "欧美先锋电音",
        desc = "House、Trance 与欧美俱乐部高质感电子乐",
        category = "电音律动",
        primaryFmid = "1604",
        secondaryFmids = listOf("428", "844"),
        styleTagId = "S3",
        playlistCategoryId = 33,
        listenerCountText = "34.1k 正在漫游",
        fallbackKeywords = listOf("欧美电音 House Trance", "Calvin Harris David Guetta Kygo", "ILLENIUM Zedd Tiesto 电音"),
        purityRule = RULE_ELECTRONIC_CLEAN
    ),
    CuratedFmStationSpec(
        id = "synthpop",
        name = "合成器流行",
        desc = "霓虹赛博质感与复古 80s 电子合成器旋律",
        category = "电音律动",
        primaryFmid = "1368",
        secondaryFmids = listOf("1380", "1366"),
        styleTagId = "S3",
        playlistCategoryId = 33,
        listenerCountText = "23.9k 正在漫游",
        fallbackKeywords = listOf("Synthpop 合成器流行 独立电子", "Daft Punk CHVRCHES The Midnight", "Kavinsky M83 合成器电子"),
        purityRule = RULE_ELECTRONIC_CLEAN
    ),
    CuratedFmStationSpec(
        id = "future_bass",
        name = "未来贝斯节奏",
        desc = "律动 Future Bass、Trap 与炫酷低音节拍",
        category = "电音律动",
        primaryFmid = "896",
        secondaryFmids = listOf("852", "851"),
        styleTagId = "S3",
        playlistCategoryId = 33,
        listenerCountText = "26.7k 正在漫游",
        fallbackKeywords = listOf("Future Bass 未来贝斯 Trap", "Flume San Holo Gryffin", "Dubstep 节奏电子 燃曲"),
        purityRule = RULE_ELECTRONIC_CLEAN
    ),
    CuratedFmStationSpec(
        id = "electro_inst",
        name = "电子纯音节拍",
        desc = "无人声电子氛围与 Chillout 缓拍声景",
        category = "电音律动",
        primaryFmid = "950",
        secondaryFmids = listOf("1378", "1370"),
        playlistCategoryId = 33,
        listenerCountText = "24.8k 正在漫游",
        fallbackKeywords = listOf("电子纯音 Chillout 氛围电子", "Tobu TheFatRat 电子纯音乐", "缓拍 弛放 电子节拍"),
        purityRule = RULE_ELECTRONIC_CLEAN
    ),
    CuratedFmStationSpec(
        id = "vaporwave",
        name = "蒸汽波复古夜",
        desc = "低保真磁带梦幻采样与粉蓝霓虹浪漫氛围",
        category = "电音律动",
        primaryFmid = "995",
        secondaryFmids = listOf("1374", "1368"),
        playlistCategoryId = 33,
        listenerCountText = "21.2k 正在漫游",
        fallbackKeywords = listOf("蒸汽波 Vaporwave CityPop", "复古夜色 迷幻电子", "Trip-Hop 霓虹电子"),
        purityRule = RULE_ELECTRONIC_CLEAN
    ),
    CuratedFmStationSpec(
        id = "retro_disco",
        name = "复古迪斯科",
        desc = "金色舞池闪耀节拍，跨越年代的 Disco 摇摆",
        category = "电音律动",
        primaryFmid = "1280",
        secondaryFmids = listOf("1292", "1512"),
        playlistCategoryId = 10,
        listenerCountText = "25.1k 正在漫游",
        fallbackKeywords = listOf("复古迪斯科 Disco 舞曲", "Nu-Disco Funk 复古流行", "港风迪斯科 80年代舞曲"),
        purityRule = RULE_ELECTRONIC_CLEAN
    ),
    CuratedFmStationSpec(
        id = "dj_car",
        name = "车载电音 DJ",
        desc = "饱满重低音与动感 Remix，长途提神专属",
        category = "电音律动",
        primaryFmid = "427",
        secondaryFmids = listOf("434", "1436", "480"),
        styleTagId = "S9",
        playlistCategoryId = 17,
        listenerCountText = "52.4k 正在漫游",
        fallbackKeywords = listOf("车载DJ 重低音 动感舞曲", "粤语DJ 华语Remix 车载", "夜店节奏 提神DJ"),
        purityRule = RULE_DJ_EXPLICIT
    ),

    // ==================== 6. 心情氛围 (8) ====================
    CuratedFmStationSpec(
        id = "healing",
        name = "治愈暖心台",
        desc = "温柔声线抚平疲惫，给耳朵一场阳光 SPA",
        category = "心情氛围",
        primaryFmid = "1318",
        secondaryFmids = listOf("1170", "541"),
        styleTagId = "M5",
        playlistCategoryId = 780,
        listenerCountText = "54.9k 正在漫游",
        fallbackKeywords = listOf("治愈系 温暖慢歌", "孙燕姿 梁静茹 毛不易 治愈", "减压放松 温柔情歌"),
        purityRule = RULE_GENTLE_SCENE
    ),
    CuratedFmStationSpec(
        id = "sad",
        name = "深夜伤感情歌",
        desc = "夜深人静时的情绪出口，字字戳心",
        category = "心情氛围",
        primaryFmid = "42",
        secondaryFmids = listOf("1162", "1156"),
        styleTagId = "M1",
        playlistCategoryId = 578,
        listenerCountText = "63.8k 正在漫游",
        fallbackKeywords = listOf("伤感情歌 深夜走心", "薛之谦 陈奕迅 林宥嘉 伤感", "失恋情歌 催泪抒情"),
        purityRule = RULE_GENERAL_CLEAN
    ),
    CuratedFmStationSpec(
        id = "happy",
        name = "快乐元气台",
        desc = "轻快明朗的节奏，一键点亮今日好心情",
        category = "心情氛围",
        primaryFmid = "2147",
        secondaryFmids = listOf("296", "1314"),
        styleTagId = "M4",
        playlistCategoryId = 49,
        listenerCountText = "41.7k 正在漫游",
        fallbackKeywords = listOf("快乐元气 轻快流行", "开心好心情 欢快节奏", "夏日清甜 活力好歌"),
        purityRule = RULE_GENERAL_CLEAN
    ),
    CuratedFmStationSpec(
        id = "sweet",
        name = "甜蜜恋爱告白",
        desc = "冒泡的粉色心动旋律，适合每一个甜蜜瞬间",
        category = "心情氛围",
        primaryFmid = "31",
        secondaryFmids = listOf("1272", "1176"),
        styleTagId = "M3",
        playlistCategoryId = 47,
        listenerCountText = "46.2k 正在漫游",
        fallbackKeywords = listOf("甜蜜情歌 恋爱告白", "周杰伦 告五人 汪苏泷 甜歌", "浪漫BGM 甜甜的歌"),
        purityRule = RULE_GENERAL_CLEAN
    ),
    CuratedFmStationSpec(
        id = "quiet",
        name = "安静独处放空",
        desc = "远离喧嚣的宁静角落，陪你享受一个人的松弛",
        category = "心情氛围",
        primaryFmid = "32",
        secondaryFmids = listOf("1316", "54"),
        styleTagId = "M7",
        playlistCategoryId = 44,
        listenerCountText = "48.5k 正在漫游",
        fallbackKeywords = listOf("安静独处 放空舒缓", "一个人听的歌 温柔慢歌", "午后安静 治愈人声"),
        purityRule = RULE_GENTLE_SCENE
    ),
    CuratedFmStationSpec(
        id = "inspire",
        name = "热血励志能量",
        desc = "直面风浪的勇气之歌，为你加满前行动力",
        category = "心情氛围",
        primaryFmid = "62",
        secondaryFmids = listOf("1192", "1168"),
        styleTagId = "M6",
        playlistCategoryId = 81,
        listenerCountText = "37.4k 正在漫游",
        fallbackKeywords = listOf("励志正能量 热血燃曲", "追梦赤子心 夜空中最亮的星", "五月天 张杰 Beyond 励志"),
        purityRule = RULE_GENERAL_CLEAN
    ),
    CuratedFmStationSpec(
        id = "missing",
        name = "思念晚风台",
        desc = "把未说出口的牵挂，悄悄藏进温柔旋律里",
        category = "心情氛围",
        primaryFmid = "43",
        secondaryFmids = listOf("30", "1330"),
        styleTagId = "M1",
        playlistCategoryId = 48,
        listenerCountText = "39.1k 正在漫游",
        fallbackKeywords = listOf("思念情歌 夜晚慢歌", "怀念 晚风 抒情华语", "温柔思念 感动金曲"),
        purityRule = RULE_GENTLE_SCENE
    ),
    CuratedFmStationSpec(
        id = "relax",
        name = "轻松减压时刻",
        desc = "卸下白日紧绷，随微风律动轻轻松松",
        category = "心情氛围",
        primaryFmid = "223",
        secondaryFmids = listOf("541", "1310"),
        styleTagId = "M5",
        playlistCategoryId = 577,
        listenerCountText = "42.9k 正在漫游",
        fallbackKeywords = listOf("轻松减压 慵懒放松", "松弛感 流行轻快", "下班放松 舒心好歌"),
        purityRule = RULE_GENTLE_SCENE
    ),

    // ==================== 7. 生活场景 (10) ====================
    CuratedFmStationSpec(
        id = "study",
        name = "学习专注台",
        desc = "零人声干扰的纯净旋律，助你快速进入心流",
        category = "生活场景",
        primaryFmid = "158",
        secondaryFmids = listOf("1320", "1646", "1184"),
        styleTagId = "C5",
        playlistCategoryId = 587,
        listenerCountText = "53.6k 正在漫游",
        fallbackKeywords = listOf("学习专注 纯音乐 钢琴", "自习阅读 安静纯音", "沉浸专注 背景纯音乐"),
        purityRule = RULE_INSTRUMENTAL_STRICT
    ),
    CuratedFmStationSpec(
        id = "jazz_lofi",
        name = "Lofi 咖啡馆",
        desc = "慵懒爵士、黑胶暖噪与咖啡香气，工作阅读伴侣",
        category = "生活场景",
        primaryFmid = "27",
        secondaryFmids = listOf("1494", "1328", "1378"),
        playlistCategoryId = 61,
        listenerCountText = "47.8k 正在漫游",
        fallbackKeywords = listOf("咖啡厅 爵士 Lofi", "下午茶 慵懒钢琴 Bossa Nova", "Lofi HipHop 咖啡馆背景"),
        purityRule = RULE_GENTLE_SCENE
    ),
    CuratedFmStationSpec(
        id = "sleep",
        name = "助眠轻音台",
        desc = "轻柔钢琴与星夜氛围，伴你安然进入深度睡眠",
        category = "生活场景",
        primaryFmid = "301",
        secondaryFmids = listOf("11", "1180", "1188"),
        styleTagId = "C1",
        playlistCategoryId = 583,
        listenerCountText = "61.5k 正在漫游",
        fallbackKeywords = listOf("睡前助眠 纯音乐 钢琴", "深度睡眠 舒缓轻音乐", "晚安 冥想 疗愈纯音"),
        purityRule = RULE_INSTRUMENTAL_STRICT
    ),
    CuratedFmStationSpec(
        id = "light_music",
        name = "纯音乐疗愈",
        desc = "新世纪器乐与自然微风，洗去城市浮躁",
        category = "生活场景",
        primaryFmid = "11",
        secondaryFmids = listOf("496", "1142", "1128"),
        styleTagId = "S20",
        playlistCategoryId = 34,
        listenerCountText = "50.3k 正在漫游",
        fallbackKeywords = listOf("轻音乐 纯音乐 班得瑞", "新世纪 自然 疗愈纯音", "钢琴 大提琴 舒缓纯音乐"),
        purityRule = RULE_INSTRUMENTAL_STRICT
    ),
    CuratedFmStationSpec(
        id = "running",
        name = "户外跑步台",
        desc = "高步频律动节拍，精准匹配配速一路向前",
        category = "生活场景",
        primaryFmid = "392",
        secondaryFmids = listOf("1198", "1196", "1220"),
        styleTagId = "C8",
        playlistCategoryId = 69,
        listenerCountText = "43.2k 正在漫游",
        fallbackKeywords = listOf("跑步音乐 运动节拍 燃曲", "慢跑 中速跑 动感流行", "运动提速 欧美热单"),
        purityRule = RULE_ELECTRONIC_CLEAN
    ),
    CuratedFmStationSpec(
        id = "workout",
        name = "健身燃脂 HIIT",
        desc = "极限爆发鼓点，撸铁与有氧训练强效助推",
        category = "生活场景",
        primaryFmid = "744",
        secondaryFmids = listOf("393", "394", "1226"),
        styleTagId = "C8",
        playlistCategoryId = 69,
        listenerCountText = "38.6k 正在漫游",
        fallbackKeywords = listOf("健身房 HIIT 力量训练 燃脂", "动感单车 健身热血 电音", "运动爆发 节奏摇滚"),
        purityRule = RULE_ELECTRONIC_CLEAN
    ),
    CuratedFmStationSpec(
        id = "driving",
        name = "公路自驾兜风",
        desc = "沿途风景与开阔声场，握紧方向盘自在远行",
        category = "生活场景",
        primaryFmid = "37",
        secondaryFmids = listOf("342", "1566"),
        playlistCategoryId = 63,
        listenerCountText = "57.4k 正在漫游",
        fallbackKeywords = listOf("车载音乐 公路自驾 兜风", "旅途流行 在路上 精选", "长途驾驶 经典车载"),
        purityRule = RULE_GENERAL_CLEAN
    ),
    CuratedFmStationSpec(
        id = "commute",
        name = "工作通勤提神",
        desc = "地铁与工位专属元气歌单，驱散早高峰倦意",
        category = "生活场景",
        primaryFmid = "336",
        secondaryFmids = listOf("542", "150"),
        playlistCategoryId = 1104,
        listenerCountText = "40.5k 正在漫游",
        fallbackKeywords = listOf("工作加油 通勤提神 流行", "早安起床 活力歌单", "办公提神 轻快好歌"),
        purityRule = RULE_GENERAL_CLEAN
    ),
    CuratedFmStationSpec(
        id = "walking",
        name = "傍晚散步漫游",
        desc = "落日余晖与清风拂面，慢步街头的温柔节拍",
        category = "生活场景",
        primaryFmid = "344",
        secondaryFmids = listOf("46", "1574"),
        playlistCategoryId = 585,
        listenerCountText = "32.1k 正在漫游",
        fallbackKeywords = listOf("散步音乐 傍晚微风 轻快", "清吧 民谣 落日漫游", "城市散步 惬意歌单"),
        purityRule = RULE_GENTLE_SCENE
    ),
    CuratedFmStationSpec(
        id = "nap_yoga",
        name = "午休瑜伽冥想",
        desc = "舒展呼吸与静心钵音，午间充电与瑜伽伴侣",
        category = "生活场景",
        primaryFmid = "343",
        secondaryFmids = listOf("367", "1126", "495"),
        styleTagId = "C7",
        playlistCategoryId = 678,
        listenerCountText = "28.3k 正在漫游",
        fallbackKeywords = listOf("瑜伽冥想 午休放松 纯音乐", "禅修 呼吸舒缓 轻音乐", "静心疗愈 纯净器乐"),
        purityRule = RULE_INSTRUMENTAL_STRICT
    ),

    // ==================== 8. 年代器乐 (8) ====================
    CuratedFmStationSpec(
        id = "classics",
        name = "华语经典台",
        desc = "岁月沉淀的华语时代金曲，首首开口即回忆",
        category = "年代器乐",
        primaryFmid = "5",
        secondaryFmids = listOf("460", "96", "854"),
        playlistCategoryId = 12,
        listenerCountText = "74.6k 正在漫游",
        fallbackKeywords = listOf("华语经典 时代金曲", "周杰伦 林俊杰 陶喆 经典", "孙燕姿 梁静茹 王菲 经典"),
        purityRule = RULE_CLASSICS_CLEAN
    ),
    CuratedFmStationSpec(
        id = "era_80s",
        name = "80 后卡带记忆",
        desc = "磁带与随身听里的黄金岁月，永不褪色",
        category = "年代器乐",
        primaryFmid = "24",
        secondaryFmids = listOf("276", "854"),
        playlistCategoryId = 14,
        listenerCountText = "48.1k 正在漫游",
        fallbackKeywords = listOf("80后经典老歌 怀旧金曲", "张国荣 邓丽君 齐秦 罗大佑", "李宗盛 周华健 任贤齐 老歌"),
        purityRule = RULE_CLASSICS_CLEAN
    ),
    CuratedFmStationSpec(
        id = "era_90s",
        name = "90 后青春歌单",
        desc = "那年 MP3 与课间耳机里循环的青春主打",
        category = "年代器乐",
        primaryFmid = "25",
        secondaryFmids = listOf("693", "1402"),
        playlistCategoryId = 76,
        listenerCountText = "59.7k 正在漫游",
        fallbackKeywords = listOf("90后经典老歌 MP3青春", "周杰伦 许嵩 蔡依林 S.H.E", "林俊杰 潘玮柏 五月天 青春"),
        purityRule = RULE_CLASSICS_CLEAN
    ),
    CuratedFmStationSpec(
        id = "era_00s",
        name = "00 后宝藏热歌",
        desc = "新生代多元审美，收录 Z 世代高频单曲循环",
        category = "年代器乐",
        primaryFmid = "237",
        secondaryFmids = listOf("1302"),
        playlistCategoryId = 571,
        listenerCountText = "46.8k 正在漫游",
        fallbackKeywords = listOf("00后热歌 新生代华语", "告五人 单依纯 颜人中 汪苏泷", "潮流新声 热门流行"),
        purityRule = RULE_GENERAL_CLEAN
    ),
    CuratedFmStationSpec(
        id = "movie_ost",
        name = "经典影视原声",
        desc = "光影记忆重现，难忘电影与热播剧集金曲",
        category = "年代器乐",
        primaryFmid = "782",
        secondaryFmids = listOf("692"),
        playlistCategoryId = 79,
        listenerCountText = "44.2k 正在漫游",
        fallbackKeywords = listOf("经典影视原声 电影主题曲", "电视剧主题曲 插曲OST", "武侠 仙侠 影视金曲"),
        purityRule = RULE_GENERAL_CLEAN
    ),
    CuratedFmStationSpec(
        id = "piano_inst",
        name = "纯净钢琴独奏",
        desc = "黑白琴键流淌的清澈诗篇，直抵心底宁静",
        category = "年代器乐",
        primaryFmid = "60",
        secondaryFmids = listOf("1184", "804"),
        playlistCategoryId = 682,
        listenerCountText = "36.9k 正在漫游",
        fallbackKeywords = listOf("钢琴曲 纯音乐 独奏", "理查德克莱德曼 坂本龙一 钢琴", "昼夜 石进 治愈钢琴曲"),
        purityRule = RULE_INSTRUMENTAL_STRICT
    ),
    CuratedFmStationSpec(
        id = "guitar_inst",
        name = "指弹吉他纯音",
        desc = "温暖木吉他拨弦指弹，治愈系原木声场",
        category = "年代器乐",
        primaryFmid = "76",
        secondaryFmids = listOf("1186", "724"),
        playlistCategoryId = 682,
        listenerCountText = "27.6k 正在漫游",
        fallbackKeywords = listOf("吉他纯音乐 指弹吉他", "押尾光太郎 岸部真明 吉他", "木吉他 尤克里里 纯音"),
        purityRule = RULE_INSTRUMENTAL_STRICT
    ),
    CuratedFmStationSpec(
        id = "guzheng_inst",
        name = "古筝东方雅乐",
        desc = "高山流水与竹林笛韵，中式美学纯乐典藏",
        category = "年代器乐",
        primaryFmid = "677",
        secondaryFmids = listOf("981", "982", "1460"),
        playlistCategoryId = 1108,
        listenerCountText = "31.2k 正在漫游",
        fallbackKeywords = listOf("古筝纯音乐 笛子 二胡", "高山流水 渔舟唱晚 古筝", "中国古典民乐 器乐演奏"),
        purityRule = RULE_INSTRUMENTAL_STRICT
    )
)

internal val CURATED_FM_BY_ID: Map<String, CuratedFmStationSpec> =
    CURATED_FM_STATION_SPECS.associateBy { it.id }

internal val CURATED_FM_BY_PRIMARY_FMID: Map<String, CuratedFmStationSpec> =
    CURATED_FM_STATION_SPECS.associateBy { it.primaryFmid }

internal fun resolveCuratedFmStationSpec(channelId: String, meta: FmChannel? = null): CuratedFmStationSpec? {
    val cleanId = channelId.trim()
    CURATED_FM_BY_ID[cleanId]?.let { return it }
    CURATED_FM_BY_ID[cleanId.lowercase(Locale.ROOT)]?.let { return it }
    CURATED_FM_BY_PRIMARY_FMID[cleanId]?.let { return it }
    if (meta != null && meta.name.isNotBlank()) {
        CURATED_FM_STATION_SPECS.firstOrNull { it.name == meta.name }?.let { return it }
    }
    return null
}

private val FM_MODIFIER_BRACKET_REGEX = Regex(
    """\s*[（(\[【][^）)\]】]*(?:live|现场|演唱会|音乐节|翻唱|cover|dj|remix|慢摇|串烧|伴奏|inst|karaoke|纯享|版|0\.\d+x|1\.\d+x|加速|慢速|降调|升调|片段|铃声|高潮|原声|ost|remaster|feat|ft\.?)[^）)\]】]*[）)\]】]""",
    RegexOption.IGNORE_CASE
)
private val FM_TRAILING_MODIFIER_REGEX = Regex(
    """(?:\s*[-—·]\s*(?:live|现场|伴奏|dj版|remix|翻唱|纯享).*)$""",
    RegexOption.IGNORE_CASE
)
private val FM_NORM_SPACE_REGEX = Regex("""\s+""")
private val FM_JAPANESE_KANA_REGEX = Regex("""[\u3040-\u30ff]""")
private val FM_KOREAN_HANGUL_REGEX = Regex("""[\uac00-\ud7af]""")
private val FM_CJK_REGEX = Regex("""[\u4e00-\u9fa5]""")
private val FM_LATIN_REGEX = Regex("""[a-zA-Z]""")
private val FM_ACG_HINT_REGEX = Regex(
    """(?:动漫|动画|番剧|op\b|ed\b|ost|原声|游戏|初音|ミク|ボカロ|vocaloid|东方|touhou|genshin|原神|崩坏|明日方舟|鬼灭|进击|火影|海贼|柯南|犬夜叉|灌篮|龙珠|宫崎骏|新海诚|yoasobi|aimer|lisa|radwimps|sawano|泽野|久石让|米津玄师|hoyo-mix|花泽香菜|reol|ado|eve|konomi|garnidelia|claris|kalafina|egoist|supercell|fripside|unison|spyair|flow|uverworld|yorushika|zutomayo|mili|mitsukiyo)""",
    RegexOption.IGNORE_CASE
)
private val FM_INSTRUMENTAL_HINT_REGEX = Regex(
    """(?:纯音乐|轻音乐|钢琴|大提琴|小提琴|古筝|古琴|笛子|二胡|萨克斯|吉他|八音盒|竖琴|交响|协奏|室内乐|器乐|冥想|助眠|睡眠|催眠|雨声|白噪音|自然|疗愈|解压|静心|禅|lofi|lo-fi|piano|violin|cello|guitar|saxophone|symphony|concerto|sonata|nocturne|prelude|instrumental|ambient|acoustic|relax|sleep|meditation|bandari|班得瑞|久石让|坂本龙一|石进|林海|巫娜|理查德|肖邦|贝多芬|莫扎特|德彪西|巴赫|维瓦尔第|柴可夫斯基|押尾|岸部|s\.e\.n\.s)""",
    RegexOption.IGNORE_CASE
)
private val FM_NOISY_DJ_OR_SPEED_REGEX = Regex(
    """(?:\bdj\b|\bremix\b|慢摇|串烧|蹦迪|夜店|喊麦|社会摇|土嗨|0\.[6-9]x|1\.[1-5]x|加速版|慢速版|降调版|升调版|烟嗓|铃声版|高潮片段|3d环绕)""",
    RegexOption.IGNORE_CASE
)
private val FM_LOW_QUALITY_SNIPPET_REGEX = Regex(
    """(?:片段|试听版|铃声|手机铃声|来电铃声|闹钟铃声|伴奏|消音|\bkaraoke\b)""",
    RegexOption.IGNORE_CASE
)

/**
 * 提取剥离 Live/翻唱/DJ/Remix 等修饰后缀后的「规范化基础曲目键」，
 * 防止同一首歌换个版本马甲绕过刷新去重。
 */
internal fun extractNormalizedBaseTrackKey(song: Song): String {
    val cleanTitle = FM_TRAILING_MODIFIER_REGEX.replace(
        FM_MODIFIER_BRACKET_REGEX.replace(song.title, ""),
        ""
    ).trim().lowercase(Locale.ROOT).replace(FM_NORM_SPACE_REGEX, " ")
    val primaryArtist = song.artist.split('、', '/', ',', '&', '，')
        .map { it.trim().lowercase(Locale.ROOT).replace(FM_NORM_SPACE_REGEX, " ") }
        .firstOrNull { it.isNotEmpty() && it != "未知歌手" && it != "群星" }
        .orEmpty()
    if (cleanTitle.isBlank() || cleanTitle == "未知歌曲") return ""
    return if (primaryArtist.isNotBlank()) "bta:$cleanTitle\u0000$primaryArtist" else ""
}

/**
 * 校验酷狗官方分类歌单标题是否干净、未串味（过滤类目下偶发的跑题/低质歌单）。
 */
internal fun isCleanOfficialPlaylistForStation(playlistName: String, spec: CuratedFmStationSpec?): Boolean {
    val name = playlistName.trim()
    if (name.isBlank()) return false
    val lower = name.lowercase(Locale.ROOT)
    val blocked = spec?.purityRule?.blockedPlaylistKeywords.orEmpty()
    if (blocked.any { kw -> kw.isNotBlank() && lower.contains(kw.lowercase(Locale.ROOT)) }) {
        return false
    }
    if (spec?.purityRule?.allowDjOrRemix != true &&
        (lower.contains("夜店") || lower.contains("蹦迪") || lower.contains("dj慢摇") || lower.contains("社会摇"))
    ) {
        return false
    }
    return true
}

/**
 * 四重电台品类纯净度守卫：
 * 1. 版权守卫：严禁无版权下架曲目进入漫游队列；
 * 2. 版本洁净守卫：屏蔽伴奏、铃声/片段、变速、喊麦，以及非 DJ/电音台的 DJ/Remix/网红翻唱魔改；
 * 3. 官方语种硬守卫：优先采信 `song.language`（酷狗 `trans_param.language`），缺失时辅以文字特征保守推断；
 * 4. 细分品类特征守卫：纯音乐/器乐/助眠台强制拦截吵闹人声，二次元台拦截中文口水杂曲，柔和心情台拦截喧闹舞曲。
 */
internal fun passesFmStationPurityGuard(
    song: Song,
    spec: CuratedFmStationSpec?,
    strict: Boolean = true
): Boolean {
    if (!song.hasCopyright) return false
    if (song.title.isBlank() || song.title == "未知歌曲") return false
    val rule = spec?.purityRule ?: RULE_GENERAL_CLEAN

    val titleLower = song.title.lowercase(Locale.ROOT)
    val trackText = "${song.title} ${song.artist} ${song.versionTag}".trim()
    val trackLower = trackText.lowercase(Locale.ROOT)

    // 1. 全局拦截低质片段、伴奏、铃声
    if (isAccompanimentSong(song) || FM_LOW_QUALITY_SNIPPET_REGEX.containsMatchIn(song.title)) {
        return false
    }
    // 过短的异常音频（< 35s，常见铃声/音效碎片），但保留纯音乐/未返回时长的曲目
    if (song.durationMs in 1L..34_999L && !rule.requireInstrumentalOrAmbient) {
        return false
    }

    // 2. 非 DJ/电音台严格拦截 DJ/慢摇/变速/喊麦与劣质翻唱魔改
    if (!rule.allowDjOrRemix && FM_NOISY_DJ_OR_SPEED_REGEX.containsMatchIn(titleLower)) {
        return false
    }
    if (!rule.allowCoverVersions && strict && isCoverOrRemixSong(song) && !rule.allowDjOrRemix) {
        return false
    }

    // 3. 品类专属黑名单关键词
    if (rule.blockedTitleKeywords.any { kw -> kw.isNotBlank() && trackLower.contains(kw.lowercase(Locale.ROOT)) }) {
        return false
    }

    // 4. 解析单曲权威语种代码（优先酷狗原厂 language 字段，其次字符集保守推断）
    val explicitLangCode = SongTagMetadataCache.mapRawLanguageToCode(song.language)
    val contentFlags = SongTagMetadataCache.detectContentFlags(song, rawLanguage = song.language)
    val inferredLangCode = if (explicitLangCode.isNotBlank()) {
        explicitLangCode
    } else {
        SongTagMetadataCache.inferLanguageConservatively(song, contentFlags).first
    }

    if (rule.blockedLangCodes.isNotEmpty()) {
        if (explicitLangCode.isNotBlank() && explicitLangCode in rule.blockedLangCodes) {
            return false
        }
        if (strict && inferredLangCode.isNotBlank() && inferredLangCode in rule.blockedLangCodes) {
            return false
        }
    }

    if (rule.allowedLangCodes.isNotEmpty()) {
        if (explicitLangCode.isNotBlank() && explicitLangCode !in rule.allowedLangCodes) {
            return false
        }
        // 欧美台额外防御：如果标题包含明显汉字且无拉丁核心歌名（例如鬼畜中文歌），即使缺少 language 也直接剔除
        if (SongLangTag.ENGLISH.code in rule.allowedLangCodes &&
            SongLangTag.MANDARIN.code !in rule.allowedLangCodes &&
            SongLangTag.CANTONESE.code !in rule.allowedLangCodes
        ) {
            val hasCjkTitle = FM_CJK_REGEX.containsMatchIn(song.title)
            val hasLatinTitle = FM_LATIN_REGEX.containsMatchIn(song.title)
            if (hasCjkTitle && !hasLatinTitle) return false
            if (FM_CJK_REGEX.containsMatchIn(song.artist) && !FM_LATIN_REGEX.containsMatchIn(song.artist) && explicitLangCode != SongLangTag.ENGLISH.code) {
                return false
            }
        }
        // 日语台防御：明确中文非假名且官方未标日语时在严格模式下剔除
        if (SongLangTag.JAPANESE.code in rule.allowedLangCodes &&
            SongLangTag.MANDARIN.code !in rule.allowedLangCodes &&
            explicitLangCode.isBlank() && strict
        ) {
            val hasKana = FM_JAPANESE_KANA_REGEX.containsMatchIn(trackText)
            val hasLatin = FM_LATIN_REGEX.containsMatchIn(song.title)
            if (!hasKana && !hasLatin && FM_CJK_REGEX.containsMatchIn(song.title)) {
                return false
            }
        }
        // 韩语台防御：明确纯中文无韩文无英文且官方未标韩语时在严格模式下剔除
        if (SongLangTag.KOREAN.code in rule.allowedLangCodes &&
            SongLangTag.MANDARIN.code !in rule.allowedLangCodes &&
            explicitLangCode.isBlank() && strict
        ) {
            val hasHangul = FM_KOREAN_HANGUL_REGEX.containsMatchIn(trackText)
            val hasLatin = FM_LATIN_REGEX.containsMatchIn(song.title)
            if (!hasHangul && !hasLatin && FM_CJK_REGEX.containsMatchIn(song.title)) {
                return false
            }
        }
    }

    // 5. 纯音乐 / 助眠 / 器乐 / 学习专注台强守卫
    if (rule.requireInstrumentalOrAmbient) {
        if (SongLangTag.DJ.code in contentFlags) return false
        val isExplicitNonInstrumentalVoice = explicitLangCode.isNotBlank() &&
            explicitLangCode != SongLangTag.INSTRUMENTAL.code &&
            !FM_INSTRUMENTAL_HINT_REGEX.containsMatchIn(trackText)
        if (strict && isExplicitNonInstrumentalVoice) {
            return false
        }
    }

    // 6. 二次元 / 动漫台强守卫：拦截混入的非 ACG 中文口水杂曲
    if (rule.requireAcgOrJapaneseFlavor && strict) {
        val isJapaneseOrInst = explicitLangCode == SongLangTag.JAPANESE.code ||
            explicitLangCode == SongLangTag.INSTRUMENTAL.code ||
            FM_JAPANESE_KANA_REGEX.containsMatchIn(trackText)
        val hasAcgSignal = FM_ACG_HINT_REGEX.containsMatchIn(trackText) ||
            FM_ACG_HINT_REGEX.containsMatchIn(song.album)
        if (!isJapaneseOrInst && !hasAcgSignal && explicitLangCode == SongLangTag.MANDARIN.code) {
            return false
        }
    }

    // 7. 柔和心情 / 舒缓场景守卫：拒绝喊麦/DJ/重金属/蹦迪
    if (rule.preferGentleMood && (SongLangTag.DJ.code in contentFlags)) {
        return false
    }

    return true
}
