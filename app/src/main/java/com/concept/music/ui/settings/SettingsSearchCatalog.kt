package com.concept.music.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.concept.music.BuildConfig
import com.concept.music.ui.theme.*
import java.util.Locale

internal enum class SettingsSubPageTarget {
    NONE,
    CHANGELOG,
    DOWNLOAD_HISTORY,
    FEEDBACK
}

@Immutable
internal data class SettingsSearchEntry(
    val id: String,
    val title: String,
    val subtitle: String,
    val breadcrumb: String,
    val keywords: List<String>,
    val category: SettingsCategory,
    val targetSectionIndex: Int = 0,
    val subPage: SettingsSubPageTarget = SettingsSubPageTarget.NONE,
    val icon: ImageVector,
    val accentColor: Color,
    val phoneOnly: Boolean = false,
    val hideOnCarFlavor: Boolean = false,
    val requiresDownloadEnabled: Boolean = false,
    val englishTitle: String = title,
    val englishBreadcrumb: String = category.englishTitle
)

internal object SettingsSearchCatalog {
    val entries: List<SettingsSearchEntry> = listOf(
        // ==================== 1. 外观与播放样式 ====================
        SettingsSearchEntry(
            id = "app_language",
            title = "语言 / Language",
            subtitle = "跟随系统 / 简体中文 / English",
            breadcrumb = "外观与播放样式",
            keywords = listOf("语言", "英文", "英语", "中文", "切换语言", "language", "english", "chinese", "locale"),
            category = SettingsCategory.APPEARANCE,
            targetSectionIndex = 0,
            icon = Icons.Rounded.Language,
            accentColor = ConceptVioletAccent,
            hideOnCarFlavor = true,
            englishTitle = "Language (语言)",
            englishBreadcrumb = "Appearance"
        ),
        SettingsSearchEntry(
            id = "theme_mode",
            title = "主题色彩（深色 / 浅色 / 跟随系统）",
            subtitle = "切换幽邃微蓝、水彩浸润或跟随系统深浅色",
            breadcrumb = "外观与播放样式",
            keywords = listOf("主题", "深色", "浅色", "夜间", "暗黑", "日间", "水彩", "幽邃", "跟随系统", "dark", "light", "theme"),
            category = SettingsCategory.APPEARANCE,
            targetSectionIndex = 1,
            icon = Icons.Rounded.Palette,
            accentColor = ConceptVioletAccent,
            englishTitle = "Theme (Dark / Light / System)",
            englishBreadcrumb = "Appearance"
        ),
        SettingsSearchEntry(
            id = "cover_style",
            title = "播放页封面样式（黑胶 / 方形 / 沉浸渐变）",
            subtitle = "切换黑胶唱片转盘、圆角方形与全屏沉浸渐变封面",
            breadcrumb = "外观与播放样式",
            keywords = listOf("黑胶", "唱片", "唱针", "唱臂", "转盘", "封面", "方形", "沉浸", "渐变", "全屏", "样式", "vinyl", "cover", "square", "immersive"),
            category = SettingsCategory.APPEARANCE,
            targetSectionIndex = 2,
            icon = Icons.Rounded.Album,
            accentColor = ConceptVioletAccent,
            englishTitle = "Cover Style (Vinyl / Square / Immersive)",
            englishBreadcrumb = "Appearance"
        ),
        SettingsSearchEntry(
            id = "player_bg",
            title = "播放页背景效果",
            subtitle = "封面虚化、流体极光、律动光晕、暗夜星尘",
            breadcrumb = "外观与播放样式",
            keywords = listOf("背景", "虚化", "极光", "光晕", "星尘", "律动", "动态背景", "background", "aurora", "frosted"),
            category = SettingsCategory.APPEARANCE,
            targetSectionIndex = 2,
            icon = Icons.Rounded.Wallpaper,
            accentColor = ConceptVioletAccent,
            englishTitle = "Player Background",
            englishBreadcrumb = "Appearance"
        ),
        SettingsSearchEntry(
            id = "dynamic_accent",
            title = "封面智能动态取色",
            subtitle = "根据专辑封面主色调自动搭配播放键与进度条",
            breadcrumb = "外观与播放样式",
            keywords = listOf("动态取色", "配色", "取色", "封面颜色", "色调", "accent", "dynamic", "color"),
            category = SettingsCategory.APPEARANCE,
            targetSectionIndex = 2,
            icon = Icons.Rounded.ColorLens,
            accentColor = ConceptVioletAccent,
            englishTitle = "Dynamic Cover Color",
            englishBreadcrumb = "Appearance"
        ),
        SettingsSearchEntry(
            id = "keep_screen_on",
            title = "播放页屏幕常亮",
            subtitle = "在封面页、歌词页与横屏页播放时保持屏幕常亮",
            breadcrumb = "外观与播放样式",
            keywords = listOf("常亮", "屏幕常亮", "息屏", "亮屏", "歌词常亮", "screen", "awake"),
            category = SettingsCategory.APPEARANCE,
            targetSectionIndex = 2,
            icon = Icons.Rounded.BrightnessHigh,
            accentColor = ConceptVioletAccent,
            englishTitle = "Keep Screen On",
            englishBreadcrumb = "Appearance"
        ),

        // ==================== 2. 歌词显示 ====================
        SettingsSearchEntry(
            id = "lyric_typography",
            title = "全屏歌词字号与对齐方式",
            subtitle = "调节主歌词字号、译文注音比例及居左/居中排版",
            breadcrumb = "歌词显示",
            keywords = listOf("歌词", "字号", "字体", "大小", "译文", "注音", "罗马音", "对齐", "居中", "居左", "lyric", "lyrics", "font"),
            category = SettingsCategory.LYRICS,
            targetSectionIndex = 0,
            icon = Icons.Rounded.Lyrics,
            accentColor = ConceptCyanAccent,
            englishTitle = "Lyrics Font & Alignment"
        ),
        SettingsSearchEntry(
            id = "lyric_effects",
            title = "逐字流光歌词与阶梯景深模糊",
            subtitle = "开关逐字同步高亮及非当前行柔和虚化效果",
            breadcrumb = "歌词显示",
            keywords = listOf("逐字", "流光", "卡拉ok", "模糊", "景深", "虚化", "省电", "krc", "blur", "lyrics"),
            category = SettingsCategory.LYRICS,
            targetSectionIndex = 0,
            icon = Icons.Rounded.AutoAwesome,
            accentColor = ConceptCyanAccent,
            englishTitle = "Word-by-Word & Depth Blur"
        ),
        SettingsSearchEntry(
            id = "bt_lyric_offset",
            title = "蓝牙耳机/音箱歌词延迟校准",
            subtitle = "连接蓝牙音频设备时自动提前或延后歌词时间",
            breadcrumb = "歌词显示",
            keywords = listOf("蓝牙", "延迟", "校准", "同步", "不同步", "偏移", "毫秒", "音箱", "耳机", "bluetooth", "offset", "sync"),
            category = SettingsCategory.LYRICS,
            targetSectionIndex = 1,
            icon = Icons.Rounded.BluetoothAudio,
            accentColor = ConceptCyanAccent,
            englishTitle = "Bluetooth Lyric Sync"
        ),

        // ==================== 3. 桌面小组件 ====================
        SettingsSearchEntry(
            id = "widgets_studio",
            title = "桌面小组件工坊",
            subtitle = "4种规格实时预览、三款风格与一键添加到桌面",
            breadcrumb = "桌面小组件",
            keywords = listOf("小组件", "桌面", "插件", "挂件", "widget", "widgets", "4x2", "4x4", "2x2", "4x1"),
            category = SettingsCategory.WIDGETS,
            targetSectionIndex = 0,
            icon = Icons.Rounded.Widgets,
            accentColor = ConceptPrimary,
            englishTitle = "Home Screen Widgets"
        ),

        // ==================== 4. 音质与音效 ====================
        SettingsSearchEntry(
            id = "viper_effect",
            title = "音效中心与声场均衡",
            subtitle = "内置精调、酷狗官方社区音效、耳机适配、零跳转声场微调与 10 段参量均衡",
            breadcrumb = "音质与音效",
            keywords = listOf("音效中心", "蝰蛇", "音效", "调音台", "均衡器", "调音", "声场", "低音", "环绕", "混响", "耳机音效", "eq", "peq", "dsp", "viper", "equalizer", "irs", "sound center"),
            category = SettingsCategory.AUDIO_QUALITY,
            targetSectionIndex = 0,
            icon = Icons.Rounded.GraphicEq,
            accentColor = ConceptMintAccent,
            englishTitle = "Sound Center & EQ"
        ),
        SettingsSearchEntry(
            id = "loudness_norm",
            title = "音量均衡与夜间小音量补偿",
            subtitle = "自动平衡不同歌曲响度，小音量保留低音与人声细节",
            breadcrumb = "音质与音效",
            keywords = listOf("音量", "均衡", "响度", "夜间", "小音量", "补偿", "忽大忽小", "replaygain", "volume", "normalization"),
            category = SettingsCategory.AUDIO_QUALITY,
            targetSectionIndex = 0,
            icon = Icons.AutoMirrored.Rounded.VolumeUp,
            accentColor = ConceptMintAccent,
            englishTitle = "Volume Normalization"
        ),
        SettingsSearchEntry(
            id = "default_quality",
            title = "默认在线播放音质与移动网络省流",
            subtitle = "设置 Hi-Res / 无损 / 高品音质与流量自动降档",
            breadcrumb = "音质与音效",
            keywords = listOf("音质", "无损", "高品", "标准", "省流", "流量", "wifi", "hires", "flac", "sq", "hq", "320k", "quality", "lossless"),
            category = SettingsCategory.AUDIO_QUALITY,
            targetSectionIndex = 1,
            icon = Icons.Rounded.HighQuality,
            accentColor = ConceptMintAccent,
            englishTitle = "Streaming Quality & Data Saver"
        ),

        // ==================== 5. 播放与外设 ====================
        SettingsSearchEntry(
            id = "playback_transition",
            title = "交叉淡入淡出、手动切歌交叉与播放/暂停渐入渐出",
            subtitle = "双轨等功率重叠混音、手动切歌平滑交接、启动续播与副歌速刷",
            breadcrumb = "播放与外设",
            keywords = listOf("交叉", "淡入", "淡出", "混音", "无缝", "过渡", "切歌", "手动切歌", "续播", "启动", "副歌", "高潮", "速刷", "横屏", "旋转", "crossfade", "fade", "gapless", "climax"),
            category = SettingsCategory.PLAYBACK_CONTROL,
            targetSectionIndex = 0,
            icon = Icons.Rounded.Tune,
            accentColor = ConceptCoralAccent,
            englishTitle = "Crossfade & Playback Transitions"
        ),
        SettingsSearchEntry(
            id = "speed_pitch",
            title = "倍速与音调调节",
            subtitle = "切换 0.75x–2.0x 播放倍速与变速联动变调",
            breadcrumb = "播放与外设",
            keywords = listOf("倍速", "速度", "变速", "音调", "升降调", "原速", "speed", "pitch"),
            category = SettingsCategory.PLAYBACK_CONTROL,
            targetSectionIndex = 1,
            icon = Icons.Rounded.Speed,
            accentColor = ConceptPrimary,
            englishTitle = "Speed & Pitch"
        ),
        SettingsSearchEntry(
            id = "sleep_timer",
            title = "睡眠定时关闭",
            subtitle = "设置 15–60 分钟定时停止或播完当前歌曲再停",
            breadcrumb = "播放与外设",
            keywords = listOf("定时", "睡眠", "倒计时", "自动停止", "睡前", "闹钟", "sleep", "timer"),
            category = SettingsCategory.PLAYBACK_CONTROL,
            targetSectionIndex = 1,
            icon = Icons.Rounded.Bedtime,
            accentColor = ConceptPrimary,
            englishTitle = "Sleep Timer"
        ),
        SettingsSearchEntry(
            id = "audio_focus",
            title = "与其他应用的声音共存",
            subtitle = "独占播放、导航柔和降音或刷视频游戏同时播放",
            breadcrumb = "播放与外设",
            keywords = listOf("共存", "同时播放", "焦点", "打断", "降音", "混音", "刷视频", "游戏", "导航", "focus", "audio focus", "duck", "mix"),
            category = SettingsCategory.PLAYBACK_CONTROL,
            targetSectionIndex = 2,
            icon = Icons.Rounded.Layers,
            accentColor = ConceptCoralAccent,
            englishTitle = "Audio Focus"
        ),
        SettingsSearchEntry(
            id = "usb_exclusive",
            title = "USB 独占输出（外接 DAC 源码直通）",
            subtitle = "Android 14+ Bit-Perfect 源码独占与 USB 高精度直连，自动旁路音效",
            breadcrumb = "播放与外设",
            keywords = listOf("usb", "独占", "dac", "小尾巴", "耳放", "bit-perfect", "源码", "直通", "直连", "音频输出", "外设", "exclusive", "bitperfect"),
            category = SettingsCategory.PLAYBACK_CONTROL,
            targetSectionIndex = 3,
            icon = Icons.Rounded.Usb,
            accentColor = ConceptCyanAccent,
            hideOnCarFlavor = true,
            englishTitle = "USB Exclusive Audio (DAC Direct)"
        ),
        SettingsSearchEntry(
            id = "headset_ctrl",
            title = "耳机插拔自动播停与有线线控",
            subtitle = "拔出暂停、插入/连蓝牙自动播放、有线双击三击切歌",
            breadcrumb = "播放与外设",
            keywords = listOf("耳机", "线控", "有线", "拔出", "插入", "断开", "连接", "双击", "三击", "自动播放", "自动暂停", "headset", "headphones"),
            category = SettingsCategory.PLAYBACK_CONTROL,
            targetSectionIndex = 4,
            icon = Icons.Rounded.Headphones,
            accentColor = ConceptCoralAccent,
            englishTitle = "Headset Controls"
        ),

        // ==================== 6. 推荐偏好 ====================
        SettingsSearchEntry(
            id = "rec_pref",
            title = "猜你喜欢推荐偏好与屏蔽名单",
            subtitle = "推荐模式、语种与曲风权重、听歌画像与黑名单管理",
            breadcrumb = "推荐偏好",
            keywords = listOf("推荐", "猜你喜欢", "偏好", "语种", "曲风", "屏蔽", "黑名单", "不喜欢", "口味", "画像", "尝鲜", "续播"),
            category = SettingsCategory.RECOMMENDATION_PREFERENCE,
            targetSectionIndex = 0,
            icon = Icons.Rounded.Recommend,
            accentColor = ConceptMintAccent
        ),

        // ==================== 7. 车载互联（手机版专属） ====================
        SettingsSearchEntry(
            id = "car_interconnect",
            title = "车载互联与座舱声学",
            subtitle = "智能识别车机蓝牙、主驾皇帝位声场、导航闪避与中控歌词",
            breadcrumb = "车载互联",
            keywords = listOf("车载", "车机", "汽车", "蓝牙车机", "座舱", "中控", "皇帝位", "导航", "car", "auto", "hicar", "carlife"),
            category = SettingsCategory.CAR_INTERCONNECT,
            targetSectionIndex = 0,
            icon = Icons.Rounded.DirectionsCar,
            accentColor = ConceptCyanAccent,
            phoneOnly = true
        ),

        // ==================== 8. 存储与缓存 ====================
        SettingsSearchEntry(
            id = "cache_storage",
            title = "清理缓存与空间上限",
            subtitle = "查看音频、图片、页面与歌词分项占用并独立清理",
            breadcrumb = "存储与缓存",
            keywords = listOf("缓存", "清理", "存储", "空间", "占用", "内存", "上限", "清除", "cache", "storage", "clear"),
            category = SettingsCategory.STORAGE,
            targetSectionIndex = 0,
            icon = Icons.Rounded.Storage,
            accentColor = ConceptAmberAccent,
            englishTitle = "Cache & Storage Limit"
        ),
        SettingsSearchEntry(
            id = "local_cloud_pref",
            title = "本地与云盘默认页及自动配词",
            subtitle = "设置本地/云盘默认展示页与本地歌曲缺歌词联网匹配",
            breadcrumb = "存储与缓存",
            keywords = listOf("本地", "云盘", "曲库", "缺歌词", "联网歌词", "默认页", "local", "cloud"),
            category = SettingsCategory.STORAGE,
            targetSectionIndex = 1,
            icon = Icons.Rounded.LibraryMusic,
            accentColor = ConceptCyanAccent,
            englishTitle = "Local & Cloud Preferences"
        ),

        // ==================== 9. 下载管理 ====================
        SettingsSearchEntry(
            id = "download_settings",
            title = "下载音质、保存目录与封面歌词写入",
            subtitle = "自定义音乐与 .lrc 保存路径及高清封面内嵌",
            breadcrumb = "下载管理",
            keywords = listOf("下载", "保存", "目录", "路径", "文件夹", "内嵌", "lrc", "download", "downloads"),
            category = SettingsCategory.DOWNLOAD,
            targetSectionIndex = 0,
            icon = Icons.Rounded.Download,
            accentColor = ConceptCyanAccent,
            requiresDownloadEnabled = true,
            englishTitle = "Download Quality & Path"
        ),
        SettingsSearchEntry(
            id = "download_history",
            title = "最近下载记录",
            subtitle = "查看下载队列状态与已下载文件位置",
            breadcrumb = "下载管理 > 最近下载记录",
            keywords = listOf("下载记录", "下载队列", "已下载", "历史下载", "download history"),
            category = SettingsCategory.DOWNLOAD,
            subPage = SettingsSubPageTarget.DOWNLOAD_HISTORY,
            icon = Icons.Rounded.History,
            accentColor = ConceptCyanAccent,
            requiresDownloadEnabled = true,
            englishTitle = "Download History",
            englishBreadcrumb = "Downloads > History"
        ),

        // ==================== 10. 权限管理 ====================
        SettingsSearchEntry(
            id = "permissions",
            title = "权限公开与功能独立开关",
            subtitle = "管理悬浮窗、下载、识曲麦克风、蓝牙、横屏感应等权限",
            breadcrumb = "权限管理",
            keywords = listOf("权限", "隐私", "悬浮窗", "桌面歌词权限", "麦克风", "识曲", "下载开关", "通知", "permission", "permissions"),
            category = SettingsCategory.PERMISSIONS,
            targetSectionIndex = 0,
            icon = Icons.Rounded.VerifiedUser,
            accentColor = ConceptMintAccent,
            englishTitle = "App Permissions"
        ),

        // ==================== 11. 关于与反馈 ====================
        SettingsSearchEntry(
            id = "feedback_guide",
            title = "问题反馈与建议",
            subtitle = "标准反馈示例、规范说明与一键复制本机环境信息",
            breadcrumb = "关于与反馈 > 问题反馈",
            keywords = listOf("反馈", "建议", "报错", "闪退", "bug", "issue", "提建议", "设备信息", "feedback"),
            category = SettingsCategory.ABOUT,
            subPage = SettingsSubPageTarget.FEEDBACK,
            icon = Icons.Rounded.BugReport,
            accentColor = ConceptRoseAccent,
            englishTitle = "Feedback & Issues",
            englishBreadcrumb = "About > Feedback"
        ),
        SettingsSearchEntry(
            id = "changelog",
            title = "版本更新日志",
            subtitle = "查看当前版本及全部历史版本发版记录",
            breadcrumb = "关于与反馈 > 更新日志",
            keywords = listOf("更新日志", "日志", "历史版本", "版本记录", "changelog"),
            category = SettingsCategory.ABOUT,
            subPage = SettingsSubPageTarget.CHANGELOG,
            icon = Icons.Rounded.History,
            accentColor = ConceptCyanAccent,
            englishTitle = "Changelog (Chinese)",
            englishBreadcrumb = "About > Changelog"
        ),
        SettingsSearchEntry(
            id = "about_update",
            title = "检查更新与关于微风音乐",
            subtitle = "版本号、GitHub 开源仓库、项目简介与免责声明",
            breadcrumb = "关于与反馈",
            keywords = listOf("关于", "版本", "检查更新", "更新", "github", "开源", "免责", "声明", "about", "update", "version"),
            category = SettingsCategory.ABOUT,
            targetSectionIndex = 0,
            icon = Icons.Rounded.Info,
            accentColor = ConceptPrimary,
            englishTitle = "About & Check Updates"
        )
    )

    fun filter(
        rawQuery: String,
        musicDownloadEnabled: Boolean,
        isTabletFlavor: Boolean = BuildConfig.IS_TABLET_FLAVOR,
        isCarFlavor: Boolean = BuildConfig.IS_CAR_FLAVOR
    ): List<SettingsSearchEntry> {
        val tokens = rawQuery
            .trim()
            .lowercase(Locale.getDefault())
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
        if (tokens.isEmpty()) return emptyList()

        return entries.filter { entry ->
            if ((entry.phoneOnly && (isTabletFlavor || isCarFlavor)) ||
                (entry.hideOnCarFlavor && isCarFlavor) ||
                (entry.requiresDownloadEnabled && !musicDownloadEnabled)
            ) {
                false
            } else {
                val haystack = buildString {
                    append(entry.title.lowercase(Locale.getDefault()))
                    append(' ')
                    append(entry.englishTitle.lowercase(Locale.getDefault()))
                    append(' ')
                    append(entry.subtitle.lowercase(Locale.getDefault()))
                    append(' ')
                    append(entry.breadcrumb.lowercase(Locale.getDefault()))
                    append(' ')
                    append(entry.englishBreadcrumb.lowercase(Locale.getDefault()))
                    entry.keywords.forEach {
                        append(' ')
                        append(it.lowercase(Locale.getDefault()))
                    }
                }
                tokens.all { token -> haystack.contains(token) }
            }
        }.map { entry ->
            when {
                isCarFlavor && entry.id == "headset_ctrl" -> entry.copy(targetSectionIndex = 3)
                isCarFlavor && entry.category == SettingsCategory.APPEARANCE && entry.targetSectionIndex > 0 ->
                    entry.copy(targetSectionIndex = entry.targetSectionIndex - 1)
                else -> entry
            }
        }
    }
}
