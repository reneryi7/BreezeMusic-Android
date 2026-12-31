package com.concept.music.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.concept.music.ui.theme.*

@Immutable
data class ChangelogModuleGroup(
    val moduleTitle: String,
    val points: List<String>
)

@Immutable
data class ChangelogVersionItem(
    val version: String,
    val date: String,
    val tag: String,
    val summary: String,
    val highlights: List<String>,
    val moduleGroups: List<ChangelogModuleGroup> = emptyList()
)

/**
 * 全量版本更新日志静态归档表（按发布版本号从新到旧显式固化）：
 * - 严禁将任何历史条目硬编码为动态 `"v${BuildConfig.VERSION_NAME}"`，防止升级版本号时直接覆盖替换上一版本日志；
 * - 每次发布新版本均在此列表顶部追加新的固定版本条目，完整保留 v1.0.0 起每一个历史版本的更新记录。
 */
internal val PROJECT_CHANGELOG_HISTORY: List<ChangelogVersionItem>
    get() = buildProjectChangelogHistory()

private fun buildProjectChangelogHistory(): List<ChangelogVersionItem> = listOf(
    ChangelogVersionItem(
        version = "v1.8.2",
        date = "2027-01-01",
        tag = "音频与交互专项深度加固版 · USB DAC 独占引擎重构与低功耗防漏音、三层云端官方 KTV 伴奏、桌面歌词 OKLab/OKLCH 对齐与播放页浮层 120Hz 零卡顿接力",
        summary = "针对用户反馈的外接 USB DAC 固件兼容与独占播放稳定性（Issue #10）、KTV 伴奏精度与可用性（Issue #11）以及播放页浮层高刷动效手感推出深度加固更新：全面重构 C++17 用户态 USB DAC 独占引擎与 Media3 DualDeck 全槽位路由，修复 play()->configure() 静默假活、Seek 旧帧污染、歌尾卡死、切流外放漏音与复杂 UAC1/UAC2 多配置/多级 FU/Mixer 侧音/异步与隐式反馈兼容问题，新增暂停 3 秒低功耗休眠、三档音量兼容模式与异步硬件诊断卡片；自研三层云端官方 KTV 伴奏解析引擎（VIP 魔法多轨 .mkv Track 0 → 官方曲库量化打分 → 酷狗唱唱白名单探活），严防串回原唱并加固主线程 I/O 与并发竞态；将桌面悬浮歌词「封面随动」逐比特对齐播放页 OKLab/OKLCH 取色体系并升级 480ms 零分配 OKLab 溶色；将播放页「更多」抽屉与二级弹窗抽离为独立兄弟层共享暗幕、临界阻尼柔和启动与 120Hz 绘制期零重组架构",
        highlights = listOf(
            "USB DAC 用户态独占引擎深度重构与稳定性/低功耗加固（解决 Issue #10）：修复 Media3 play()->configure() 静默假活、全 DualDeck 槽位路由与背压保位，新增 32–40ms 动态深度 ISO URB 管线、150ms 首包握手、暂停 3 秒低功耗休眠、多配置/Mixer 侧音隔离/Comtrue & Savitech 20ms 固件时序/全格式异步与隐式反馈兼容、归还内核驱动防外放漏音、三档音量兼容模式与异步硬件诊断卡片",
            "三层云端官方 KTV 伴奏高精度解析引擎（解决 Issue #11）：贯通 VIP 魔法多轨（.mkv MatroskaExtractor Track 0 伴奏轨）、官方曲库高品伴奏严格打分（保留英文空格、硬拒消音/翻弹/Live/错时长）与酷狗唱唱白名单探活三层链路，严防串回原唱与缓存碰撞，支持无伴奏/本地曲目明确反馈、切歌自动回退原唱、点击取消匹配及 IO 探活单飞去重",
            "桌面悬浮歌词取色全链路对齐与 480ms OKLab 溶色：桌面歌词「封面随动」100% 共享播放页 OKLab 3D K-Means++ 与 OKLCH 可读色阶，联动全局「智能动态取色」开关，升级 480ms 零堆分配 OKLab 切色消除灰泥带并修复封面 URL 缓存投毒；保持零字体描边清透观感，新用户默认封面随动且老用户配色无损保留",
            "播放页「更多」抽屉零卡顿接力、柔和启动与 120Hz 零重组治理：抽离独立兄弟层 NowPlayingOverlaysHost 与 derivedStateOf 共享单暗幕，配合 withFrameNanos 首帧对齐、快收接力弹簧与 OverlaySheetDismissRegistry 修复 6 处二级弹窗返回闪灭与旋转漏判；引入临界阻尼前段柔化曲线、纯 GPU 柔影与 drawBehind 延迟读动画色消除 120Hz 组合期重组"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、USB DAC 用户态独占引擎深度重构、固件兼容与低功耗加固（解决 Issue #10）",
                points = listOf(
                    "修复 Media3 play()->configure() 丢失 playRequested 导致的静默假活，将非车机 DualDeckCrossfadePlayer 全部 Deck 槽位均包装 UsbRoutingAudioSink 并由 primaryDeckFlag 门控；引入粘性 pendingAudioTrackRebind、clockBaseFramesCompleted 无缝切歌时钟基准、usbFaultedForConfig 故障隔离、背压保位防高速吞帧跳歌，以及 streamEpoch_ 与线程局部单写者 localInFlightFrames/localCompletedFrames 彻底消除 Seek 旧帧污染、flush 竞态与歌尾卡死",
                    "升级 32–40ms 动态深度 ISO URB 管线（HS 16×16 / FS 8×4）、150ms 首包同步握手（startCv_ + AltSetting 自动回落）、连续 32 包全失败熔断、poll 看门狗与 300ms URB 回收防内核 UAF（findSlotByUrb 校验指针并置空 usercontext）；新增暂停 3 秒自动进入 pauseWakeCv_ 低功耗休眠与 CMake -fno-math-errno 优化",
                    "全面补齐 UAC1/UAC2 复杂拓扑与厂商 Quirks：支持多 Configuration 精确匹配当前激活配置、Extension Unit (0x09) / Clock Multiplier (0x0C) / Clock Selector 内部可编程时钟优先、Mixer 拓扑播放支路与麦克风侧音 FU 隔离、USB 3.0 Companion wBytesPerInterval 精确覆盖、Feedback IN 排在 OUT 之前的端点配对、全格式异步反馈（含 Apple USB-C Full-Speed UAC2 3B 10.14）与严苛隐式反馈守卫（拦截单声道 48kHz 麦克风误判）；内置 Comtrue (0x2fc6) / Savitech (0x262a) 20ms 控制延迟、CLOCK_VALID 探测、多级 FU 解静音、UAC2 GET_RANGE 2B STALL 回退与共享 ch0/ch1 低音量防误拉 0 dB 炸耳保护",
                    "移除 Kotlin 层抢先 conn.setInterface 与盲目抢占全部接口逻辑，退出时统一对全接口执行 USBDEVFS_CONNECT 并通过 awaitKernelUsbAudioDeviceReady（配 isInsideReevaluateSerial 防自取消）等待 snd-usb-audio 就绪根除外放漏音；新增故障熔断器按采样率/设备隔离、无硬件 FU 自动回落 64-bit 软件防炸耳调音、三档音量兼容模式、AtomicReference/pendingVolumeCmd 原子无撕裂调音及可折叠异步硬件诊断卡片"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、三层云端官方 KTV 伴奏高精度解析引擎（解决 Issue #11）",
                points = listOf(
                    "全新构建 KugouAccompanyApi（KugouAccompanyMatcher）三层云端官方伴奏匹配链路：Tier 1 支持 VIP 魔法多轨（hash_multitrack + magic_acappella .mkv 双音轨，AudioOnlyExtractorsFactory 新增 MatroskaExtractor 并锁定 Track 0 伴奏轨，0ms 歌词偏移）；Tier 2 保留英文空格查询并实施严格量化打分（原版 > KTV > 官方、FLAC > 320 > 128，硬拒消音/变调/单乐器翻弹/Live 串版与 |Δdur| > 6s 错版）；Tier 3 酷狗唱唱伴奏池按 mp3Hash128 优先排序、对齐官方 & 签名并仅放行 song_type ∈ {0, 6} 白名单，直走 cmd=25 多 CDN 与 3s Range 探活过滤死链",
                    "全链路严查 resolvedHash !in originalHashes 防串回原唱，并通过 _acc 缓存键后缀严格隔离伴奏与原唱本地音频缓存；无云端伴奏或本地歌曲立即给出明确反馈，切歌遇无伴奏曲目自动回退原唱并提示",
                    "全面加固伴奏并发与主线程安全：将 probeAccompanyUrlAlive 切入 Dispatchers.IO 并复用单例 accompanyProbeClient 连接池彻底消除 NetworkOnMainThreadException；接入 inFlightPlayback 单飞去重、总超时限制与负缓存，新增 accompanyProbeRequestSeq 防旧探测竞态并支持再次点击取消匹配"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、桌面悬浮歌词 OKLab/OKLCH 动态取色对齐与 480ms 零分配溶色",
                points = listOf(
                    "新增 resolveDesktopLyricCoverColors，将桌面悬浮歌词「封面随动（DYNAMIC_COVER）」与播放页内歌词 100% 对齐至确定性 64×64 OKLab 3D K-Means++ 封面提取 + OKLCH 恒定色相可读色阶（0.46f / 0.50f），同步联动全局「智能动态取色」开关；保持零字体描边与清透可读观感（0.53f 未唱透明度、活跃词绽放辉光时暗影让渡 78%）",
                    "桌面歌词切歌配色过渡升级为 480ms 零堆分配 OKLab 插值（lerpOklabArgbZeroAlloc / rememberOklabAnimatedColorState），彻底消除互补色灰泥带；NowPlayingSheet 以封面 URL 强绑定 extractedPaletteSnapshot 推送至 SystemLyricBridge 根治缓存投毒",
                    "坚持非破坏性默认策略：新用户默认开启「封面随动」，老用户既有保存配色（如冰蓝）严格无损保留，歌词设置重置默认同步恢复「封面随动」；关闭桌面歌词自动取消后台提取并延后 FloatingLyricOverlay 动画状态分配降低后台负载"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "四、播放页「更多」抽屉零卡顿接力、柔和启动与 120Hz 零重组治理",
                points = listOf(
                    "将 NowPlayingSheet 顶层浮层抽离为独立状态对象 NowPlayingOverlayState 与兄弟层 NowPlayingOverlaysHost，通过 derivedStateOf 门控共享单暗幕（shouldMountSharedScrim）、withFrameNanos 首帧对齐与快收接力弹簧（spatialSheetFastHandoffExitSpring）实现抽屉与二级弹窗零卡顿无缝切换；通过 OverlaySheetDismissRegistry 与统一 !hasAnyModalOpen 门控修复 6 个二级弹窗返回键硬闪灭及方向传感器旋转漏判",
                    "严守 Spring.DampingRatioNoBouncy 临界阻尼零过冲不变量，新增单调前段柔化曲线 softenEntranceLeadingEdge、柔和启动弹簧（SHEET_SOFT_ENTER_STIFFNESS / FLOATING_POPUP_SOFT_ENTER_STIFFNESS）及手柄舒展、顶栏图标轻绽与分区错落入场微动效，全面接入「更多」抽屉、歌曲详情、音质/倍速/睡眠定时与下载弹窗，同步修复入场中途拖拽取消未回弹至完整展开及居中浮窗双层 alpha 叠加瑕疵",
                    "新增 preferFastGpuLayerShadow 纯 GPU 柔影规避大模态浮窗首帧主线程 CPU BlurMaskFilter 尖峰；将「更多」抽屉、音质/倍速/睡眠定时及下载弹窗选项背景动画色延迟至 drawBehind 绘制期读取彻底消除 120Hz 组合期重组，下载弹窗升级 collectAsStateWithLifecycle 与 withFrameNanos 错峰音质富化"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.8.1",
        date = "2026-12-31",
        tag = "音频架构重大升级与全站细节精修版 · 纯 C++17 用户态 UAC1/UAC2 USB DAC 真独占引擎、24-bit Hi-Res 精度根治、睡眠定时关闭退出应用与 6 项全站体验打磨",
        summary = "针对外接 USB DAC 硬件独占与高解析无损输出痛点（Issue #9）推出路线 B 用户态 UAC1/UAC2 USB DAC 真独占驱动引擎：采用零第三方依赖纯 C++17 直调 Linux 内核 usbdevfs，在 Android 8.0–17 全机型绕过系统 AudioFlinger 重采样与通知混音，彻底解决 24-bit Hi-Res FLAC 在解码阶段被截断为 16-bit 的问题，支持自动切换 44.1–384 kHz 采样率、异步反馈时钟校准、防炸耳 DAC 硬件音量与 0 dB 满幅锁定二次确认、热拔出安全自愈以及关闭即秒归还内核 snd-usb-audio 驱动无需重插（车机独立版物理排除零增量）；同步新增睡眠定时「到点关闭应用」、本地/云盘/听歌排行右下角悬浮定位当前播放按钮，并完成全局错误横幅去阴影闪烁、拖拽排序不透明柔影修复、动态音律柱与 tnum 等宽对齐、筛选/排序自动回顶、极简英文文案与残留浅色硬件阴影收口等全站细节精修",
        highlights = listOf(
            "零三方依赖纯 C++17 用户态 UAC1/UAC2 USB DAC 真独占引擎（解决 Issue #9）：Android 8–17 全机型通过 UsbManager 授权直驱外接小尾巴/解码耳放（16KB 页对齐，Release 压缩约 100 KB，非独占态零加载/零开销，车机版物理排除），实现真 24/32-bit 源码输出、异步反馈时钟校准、热拔出安全退流与关闭秒归还系统驱动无需重插",
            "根治 24-bit Hi-Res FLAC 截断与双模式防炸耳控制：开启 DefaultAudioSink Float 直通彻底修复 FFmpeg 24-bit 被截成 16-bit 的问题；设置页与播放页快捷面板保留「硬件直管独占（推荐）」与「系统直连（保留通知音）」双模式切换；首次接管默认按当前媒体音量映射并设 -12 dB 防炸耳上限，支持手机物理音量键 120Hz 无阻塞调节 DAC 硬件音量及默认关闭、需二次确认的「0 dB 满幅直出锁定」",
            "睡眠定时到点自动关闭应用：在播放页定时抽屉与「设置 → 播放与外设」同步新增「定时结束自动关闭应用」独立开关，支持时间倒计时与「播完当前歌曲后停止」双模式，到点自动平滑退播、停止白噪音与桌面歌词并安全结束服务与进程",
            "本地音乐、音乐云盘与听歌排行体验对齐：三页全面接入右下角实时毛玻璃悬浮「定位当前播放」与「返回顶部」按钮（兼容听歌排行 Top 3 领奖台偏移与三周期横滑顶栏同步）；本地歌曲播放态升级动态音律柱、本地/云盘序号补齐 tnum 等宽字体，切换筛选或排序自动平滑回顶并补齐极简英文文案",
            "全站不透明柔影视觉收口与并发/120Hz 加固：全局错误横幅与自建歌单拖拽排序浮起行彻底消除半透明叠加硬件阴影闪烁，统一全站残留浅色硬件阴影为柔影或纯色分层；C++ 音频热路径引入 shared_mutex 防并发释放竞态、不支持采样率自动回落防变调，USB 广播与硬件音量全异步化且播放页顶栏精确切片零冗余重组"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、零三方依赖纯 C++17 用户态 UAC1/UAC2 USB DAC 真独占引擎（解决 Issue #9）",
                points = listOf(
                    "全新自研纯 C++17 Linux usbdevfs 原生等时传输引擎（libbreeze_usbdac.so，无 libusb 依赖、严格遵循 GPL-3.0，原生开启 16KB ELF 页对齐兼容 Android 15/16/17，Release 纯 arm64-v8a 压缩体积仅约 100 KB；仅接入并授权后懒加载，常态零冷启/内存/线程开销，车机独立版通过 Gradle 物理剔除实现零体积增量）",
                    "完整实现 UAC1 / UAC2 原始描述符解析（Clock Source 0x0A Layout 3 采样率范围查询、Feature Unit 0x06 硬件音量/静音控制、最优 AltSetting 与带宽匹配）、~200ms 无锁 SPSC RingBuffer、PRIO -16 独立高优先级 ISO 线程（8× 预分配 URB + 16.16/10.14 异步反馈 ±2% 钳位校准），支持 44.1–384 kHz 原生切钟，遇到不支持采样率自动返回 -ENOTSUP 回落系统路由防变调",
                    "实现热拔出 USBDEVFS_DISCARDURB 瞬时中止与 shared_mutex 并发释放保护（防 SIGSEGV 崩溃），退出独占自动切回 AltSetting 0 并调用 USBDEVFS_CONNECT 立即重绑内核 snd-usb-audio 驱动，关闭开关后无需重新拔插小尾巴即可立即恢复微信/系统发声",
                    "修复 FFmpeg 24-bit Hi-Res FLAC 截断为 16-bit 问题：启用 DefaultAudioSink.Builder.setEnableFloatOutput(true) 并构建单布尔快路径 UsbRoutingAudioSink，保留完整 24-bit 动态精度与熄屏 Audio Offload；USB 独占下跳过首帧软件防爆音乘算确保自第 1 帧起 Bit-Perfect 直通"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、USB 双模式交互面板、防炸耳硬件音量与 120Hz 无阻塞控制",
                points = listOf(
                    "在「设置 → 播放与外设」与播放页 USB 快捷控制面板保留「硬件直管独占（推荐，绕过系统 SRC）」与「系统直连（保留来电/微信提示音）」双模式实时切换，提供一键「授权访问 DAC」按钮（Android 14–17 显式包名 PendingIntent + RECEIVER_NOT_EXPORTED）与真实协议/异步时钟/位深遥测展示",
                    "首次接管支持硬件音量的 DAC 时，读取当前手机媒体音量比例映射并默认施加 -12 dB 安全起步上限防高敏耳塞炸耳；提供默认关闭、需二次安全弹窗确认的「0 dB 满幅直出锁定（台放专用）」选项",
                    "硬件独占激活时支持手机物理音量键平滑步进（±5%）调节 DAC 硬件音量；USB 权限/拔出广播通过 goAsync() 全异步离主线程处理，硬件音量滑块与按键采用无阻塞最新值合并（Coalescing）下发，配合播放页顶栏 UsbPlayerTopBarUiSlice 精确切片订阅，确保 120Hz 滑动与调音零掉帧、零冗余重组"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、睡眠定时自动关闭应用与本地/云盘/听歌排行悬浮定位升级",
                points = listOf(
                    "睡眠定时新增「定时结束自动关闭应用」独立持久化开关（同步覆盖播放页定时抽屉、设置页定时卡片与倒计时状态文案），支持倒计时结束或「播完当前歌曲后」两种模式自动触发：平滑停止播放、释放白噪音与系统桌面歌词并优雅结束后台服务与任务栈",
                    "本地音乐、个人音乐云盘与听歌排行三大列表页面全面接入右下角实时毛玻璃悬浮「定位当前播放」与「返回顶部」按钮（听歌排行精准兼容 Top 3 领奖台偏移并修复三周期横滑时顶栏滚动分隔线状态同步）",
                    "本地音乐与云盘切换音质筛选或排序方式时，若已向下滚动自动平滑回顶；本地播放态曲目升级动态音律柱（暂停自动停帧 0 FPS 省电），本地与云盘左侧两位序号统一补齐 tnum 等宽数字并完善本地/云盘极简英文文案"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "四、全站不透明柔影与浅色硬件阴影统一收口",
                points = listOf(
                    "重构全局错误提示横幅（PlayerErrorBannerOverlay）为 ConceptSoftFloatingVisibility + conceptSoftPopupShadow + 100% 不透明深色底色（shadowElevation = 0.dp），彻底消除淡入淡出末帧硬件阴影闪烁",
                    "修复歌单管理弹窗与自建歌单拖拽排序浮起行的半透明叠加硬件阴影泛灰伪影，统一改用不透明表面色配柔影分层；同步收口「我的」页名片、本地筛选胶囊、云盘操作条及高清封面预览残留硬件 shadowElevation，补齐多组自动化回归单元测试守护"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.8.0",
        date = "2026-12-29",
        tag = "重大架构与交互体验正式版 · 无圆点凝光彗星进度条、日夜自适应微风声羽图标、全站 120Hz 连选与四梯队 Tag 动效、全仓模块化重构与三端包体再瘦身",
        summary = "面向全站高刷交互手感、光学视觉细节、原生图标体系与工程可维护性的全面升级版本：重塑无圆点 AGSL 凝光彗星进度条（融合水滴彗尾、微风四芒星芒、指尖涟漪与 0-FPS 门控）；重绘支持原生浅色/深色自动切换与真镂空单色层的「微风声羽」自适应图标；全站 5 处多选页面落地 120Hz 手指滑动连选与边缘自滚，14 处 Tag 栏升级四梯队零 FBO 翻页动效并重构 3D 最近队列卡组物理甩卡手感；同步优化歌单右侧拖拽手柄 + 整行长按排序、详情顶栏解耦跑马灯、电台与可滚 Tag 视口居中及我的页已购实时同步；底层完成 22 个超大生产文件向 42 个高内聚子模块的彻底解耦、公共工具去重及纯音频 Media3 提取器/R8 裁剪驱动的三端 Release 包体进一步瘦身",
        highlights = listOf(
            "无圆点凝光彗星进度条重塑：融合原版微风水滴双 Path 彗尾星尘与 ColorOS 17 零 pow() AGSL 凝光导光管，引入硬件加色/滤色混合、克制四芒星芒与未播玻璃管微透射，保持精炼轨道高度与 0-FPS 门控零帧分配",
            "全新日夜自适应「微风声羽」图标：重绘全套矢量自适应与传统位图启动图标，支持系统浅色/深色模式自动切换双套背景与前景配色，并补齐 evenOdd 真镂空 Android 13+ 主题单色层",
            "全站 120Hz 手指滑动连选与四梯队零 FBO 切换动效：歌单、专辑、本地、云盘及云盘上传 5 处多选页面全面支持滑动连选、反向回撤与边缘加速滚动；14 处 Tag 栏统一升级零 FBO 分级翻页动效并重建 3D 最近队列卡组 VelocityTracker 惯性甩卡与橡皮筋回弹",
            "高频交互体验与数据同步精修：歌单排序手柄迁至右侧并支持长按整行拖拽；详情页顶栏跑马灯与横向展开播放胶囊解耦防挤压；修复电台广场与可滚 Tag 视口居中偏移并补齐 1:1 拖拽预偏；「我的」页冷启动自动同步已购专辑与单曲并杜绝空结果锁死缓存",
            "全仓模块化重构与三端包体再瘦身：将 22 个 1,500–4,600 行超大生产文件拆解为 42 个高内聚子模块（生产代码 0 个 ≥2,000 行大文件）并统一去重公共工具；引入纯音频 Media3 AudioOnlyExtractorsFactory、Release 非空断言与 Compose 追踪剥离、车机闲置小组件资源剔除及 WebP 预览重编码，三端正式签名包体再降 3.6%–5.1%"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、无圆点凝光彗星进度条与日夜自适应「微风声羽」图标",
                points = listOf(
                    "重塑播放页彗星进度条（CometTailProgressBarEngine）：保留微风水滴双 Path 彗尾与星尘灵魂，融合零 pow() AGSL 凝光导光管（CondensedLightWaveguideAgsl）、硬件 PLUS/SCREEN 光学混合、追光波束与指尖触控微涟漪，移除传统实体圆点改以微风四芒星芒与未播玻璃管微透射点缀，克制维持 4.4dp→6.8dp 精炼轨道并坚守 0-FPS 门控与零逐帧分配",
                    "全面重绘「微风声羽」应用启动图标与开屏徽标：完整提供日间/夜间双套自适应前景背景与全密度 WebP 传统图标，原生响应系统浅色/深色自动切换，并为 Android 13+ 主题图标提供 evenOdd 真镂空单色层（ic_launcher_monochrome）"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、120Hz 手指滑动连选、全站 14 处四梯队 Tag 动效与 3D 队列物理重构",
                points = listOf(
                    "新增 120Hz 手指滑动范围连选宿主（ConceptDragRangeSelect），全面接入歌单详情、专辑详情、本地音乐、个人音乐云盘与云盘上传选曲 5 大多选场景，支持正反向划选、不松手反向回撤取消、不可选条目过滤与触边平滑加速自动滚屏",
                    "建立四梯队零 FBO 翻页动效规范（ConceptPagerMotionStyle / conceptPagerPageMotion），覆盖新歌速递、搜索、灵感歌单、榜单、歌手详情、听歌排行、音效中心、本地/云盘及登录页等 14 处 Tag 栏，登录页同步替换旧 Material TabRow 为统一滑动胶囊",
                    "重建发现页 3D 最近队列卡组（RecentQueuesDeckSection）触控物理：引入 VelocityTracker 惯性速度追踪、轻快甩卡翻页/高速顺滑跨 2 卡决策（resolveDeckFlingTarget）以及严守 ±0.28 卡位上限的首尾橡皮筋阻尼回弹（applyDeckRubberBand）"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、歌单排序手势、详情顶栏跑马灯、Tag 视口居中与已购同步精修",
                points = listOf(
                    "优化自建歌单拖拽排序交互：将排序手柄移至单曲行右侧并新增整行长按拖拽（detectDragGesturesAfterLongPress），同步提升单手操作可达性与排序防误触体验",
                    "解耦歌单、专辑与每日推荐详情页顶栏跑马灯与折叠态播放胶囊（DetailTopBarCollapsedPlayPill），采用 expandHorizontally 与帧同步平滑展开，消除滚动过渡期标题跳动与宽度相互挤压",
                    "重构可滚 Tag 居中定位算法（computeCenteredTabScrollTarget）取代脆弱的视口宽反推公式，修复电台广场与长 Tag 栏首尾项居中错位并接入 1:1 滑动预偏；「我的」页冷启动自动触发已购专辑/单曲同步并禁止空列表写入内存缓存锁死后续读取，新增 UxInteractionUpgradeRegressionTest 专项回归套件"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "四、全仓 22 个超大模块解耦重构、工具统一与三端 Release 包体再瘦身",
                points = listOf(
                    "系统性拆解 22 个 1,500–4,600 行超大生产文件，涵盖动态背景/AGSL、播放页组件、PlaybackService、64-bit DSP 与 PEQ、推荐引擎、发现策展/榜单、设置分区、库/云盘详情及核心 ViewModel，重构为 42 个职责单一的高内聚子模块（全仓生产代码 0 个 ≥2,000 行大文件），同步更新 TestSourceModuleReader 跨模块源码审计支持",
                    "合并全仓重复工具函数（formatBytes、formatCompactCount、isResourceLevel1PreviewCandidate、sleepBackoffQuietly、normalizeSongKey），清理冗余局部变量与参数，优先命中零反射 FastModelTypeAdapters 序列化路径并压缩 AGSL 着色器字面量",
                    "三端正式签名包体再降 3.62%–5.11%（手机约 5.98 MB、平板约 5.96 MB、车机约 4.55 MB）：自研纯音频 AudioOnlyExtractorsFactory（仅保留 8 款音频提取器并断开默认视频/字幕/图片解析器引用，由 R8 彻底裁剪）、仅在 Release 编译启用 Kotlin 非空断言剥离与 Compose/Intrinsics 精简规则、排除冗余 kotlin_builtins、在车机端通过 keep.xml 剔除闲置手机小组件资源并重编码 WebP 小组件预览图"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.7.0",
        date = "2026-12-27",
        tag = "重大功能正式版 · USB DAC 源码独占、官方音效中心与 64-bit FFT 卷积引擎、OKLab 3D 取色、独立详情页焕新与动态背景跃迁",
        summary = "面向高解析音频硬件直通、专业声学卷积、色彩科学、独立详情页视觉重构与 120Hz 渲染能效的重大版本更新：推出纯 Kotlin 零 NDK 系统级 USB DAC 独占播放（支持 Android 14+ Bit-Perfect 硬件直通与旧版高精度直连回退）；接入酷狗官方音效中心（热门耳机适配 + .irs/.wav/.vpf 解析）并自研 513 频点 Hermitian 半谱 64-bit 分段 FFT 立体声卷积引擎与零 FBO 滑动调音控制台；以确定性 64×64 OKLab 三维 K-Means++ 聚类与恒定色相 OKLCH 色阶全面替代旧版 HSV 取色器；重塑歌单、专辑（定制亚克力炫彩唱片盒）、日推、巅峰榜、「我喜欢」与「最近播放」独立详情页舞台及横竖屏解耦的四大高定动态背景；同步实现资源评论楼中楼预览对齐、单次测量平滑折叠组件、全站滚动态顶栏无缝去色差与 16 屏生命周期采集及多处音频/渲染稳定性加固",
        highlights = listOf(
            "纯 Kotlin USB DAC 源码独占（手机/平板专属，车机隔离）：Android 14+ 接入系统 MIXER_BEHAVIOR_BIT_PERFECT 硬件直通，旧版平滑回退 USB 高精度直连，自动非破坏性旁路 DSP/交叉淡变/Offload；播放页顶栏新增快捷控制抽屉并收归「播放与外设」设置",
            "酷狗官方音效中心与 513-bin 64-bit 分段 FFT 卷积引擎：支持官方 .irs/.wav 脉冲响应与 814 字节 .vpf 耳机声学配置（内置热门耳机专区与 ≤20MB 安全 LRU 缓存）；采用双声道打包复数 FFT 与 Hermitian 半谱将卷积算力与内存均压降约 50%，音效中心升级 HorizontalPager 零 FBO 控制台（Skia 显存直降 78%–86%）并独立拆出二级「调音台」",
            "OKLab 三维 K-Means++ 封面取色与 OKLCH 等色相色阶：替代 24 桶 HSV 直方图，升级确定性 64×64 K=10 聚类、黑白灰银碳忠实通道、反橄榄绿暗黄矫正、OKLab 双簇边缘模式与 C1 连续低色度 OKLCH 色阶，统一深浅模式 WCAG AA+ 对比度",
            "全站独立详情页与横竖屏解耦动态背景焕新：歌单/专辑升级全出血沉浸头图与 64dp 居中播放光球（专辑新增炫彩亚克力唱片盒），日推/我喜欢/最近播放升级立体叠卡舞台，巅峰榜去不可播并回填预览；横屏封面与背景彻底解耦持久化，升级沉浸薄雾面纱及流体极光/律动光晕/暗夜星尘视觉与异步渲染能效",
            "交互细节、并发稳定性与全站无缝顶栏精修：修复列表循环手动切歌双跳与倒切死锁、自动连播评论角标失效与 429/5xx 误归零；资源评论对齐楼中楼预览，听歌排行升级 HorizontalPager 默认近一周，新增单次测量平滑折叠组件，全站滚动态顶栏改为同源舞台切片彻底消除深浅主题色差加深"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、USB DAC 源码独占与酷狗官方音效中心（64-bit 分段 FFT 卷积引擎）",
                points = listOf(
                    "新增纯 Kotlin 零 NDK 系统级 USB DAC 独占管理器（UsbExclusiveAudioManager，车机独立版物理隔离）：Android 14+（API 34+）通过 getSupportedMixerAttributes / setPreferredMixerAttributes 请求 MIXER_BEHAVIOR_BIT_PERFECT 硬件直通，Android 8–13 或未开放 HAL 机型自动回退 USB 高精度直连；串行化回调队列、优先立体声候选并内置 48ms 热切换防爆音重载，生效期间自动非破坏性旁路 DSP、音量均衡、双轨交叉淡入淡出与熄屏 Offload",
                    "新增播放页顶栏 USB DAC 胶囊与快捷控制面板（UsbExclusiveQuickControlSheet）实时展示协商采样率/位深与硬件能力，并将 USB 独占设置项收归「设置 → 播放与外设」（同步接入同义词搜索与 phone/tablet 专属 MODIFY_AUDIO_SETTINGS 权限声明）",
                    "新增酷狗官方音效接口（KugouOfficialEffectsApi，含 classify=6 热门耳机型号精选）与资产缓存仓库（OfficialEffectAssetStore，支持 .irs/.wav 脉冲响应与 814 字节 ViPER4WindowsX .vpf 声学配置解析、离线守卫、逐跳白名单重定向、可取消下载、先校验后原子落盘及 ≤20MB 有界 LRU 缓存），同步接入车机上下车状态快照与统一缓存清理",
                    "自研纯 Kotlin 64-bit 均匀分段 FFT 立体声卷积引擎（PartitionedFftConvolver）：采用双声道实信号打包复数 FFT（L+jR）与 513 频点 Hermitian 共轭对称半谱（算力与 FDL 内存均削减 ~50%），配备高采样率自适应分区上限、16ms 截断半余弦淡出窗、相位对齐逐样本 wetMix 斜坡、动态 0/1/2 FDL 池预算及关闭即释 ~4.7MB IR 内存，实现实时音频线程零 LOS 分配",
                    "扁平化重构音效中心并恢复直观色彩分区美学：主三栏升级 HorizontalPager + 1:1 滑动胶囊、二级分栏改为零 FBO 水平滑移（Skia GPU 显存由 157MB 降至 21–35MB，-78%~-86%），并独立拆分二级「调音台」（SoundEffectTuningScreen）清晰区分「声场调音」修饰与「参数均衡」自制音效工坊"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、OKLab 三维 K-Means++ 封面取色与 OKLCH 恒定色相色阶引擎",
                points = listOf(
                    "全面重构 CoverPaletteExtractor，以确定性 64×64 OKLab 三维 K-Means++（K=10）聚类取代旧版 24 桶 HSV 直方图，新增低饱和黑白灰银碳色忠实通道、色域相对色度保持、反橄榄绿暗黄网格矫正、纵向空间主副色对齐与 OKLab 双簇沉浸边缘取色模式",
                    "升级 CoverColorRolesEngine 中的 CoverTonalPalette 为恒定色相 OKLCH 色阶派生与 C1 连续低色度保持，彻底消除 0.04→0.48 饱和度断崖并坚守 13 阶单调性与 WCAG AA+ 对比度，同步统一沉浸渐变封面深色模式强调色、顶栏与快捷抽屉配色一致性"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、全站独立详情页、炫彩亚克力专辑盒与特殊歌单舞台焕新",
                points = listOf(
                    "全新建立全站详情页视觉规范（DetailPageVisualTokens）：歌单与专辑详情页升级全出血沉浸头图、滚动渐显跑马灯标题、定宽下拉简介浮层、放大版 64dp 居中播放光球（配 36dp 侧边功能胶囊，自建歌单直达编辑）与实时毛玻璃多选操作坞，移除顶栏冗余插队与分享干扰",
                    "专辑详情页推出定制亚克力透明唱片盒（AlbumJewelCaseArtwork）与封面色炫彩极光光碟（静态沟槽与盒体抽入 drawWithCache 并采用零分配扫光反射），配合头部专属渐变层次；修复歌单头图 DstIn 视差接缝与根作用域动画颜色重组",
                    "重构每日推荐（居中 3 卡立体专辑舞台 + 磨砂日期胶囊 + 纯图标随机控制）、我喜欢（竖向画廊真实封面叠卡舞台）与最近播放（对称横向回声叠卡舞台）；升级巅峰榜大气头图、移除非可播与有声书榜单、以 Semaphore(3) 限流回填原创榜前 3 首预览并彻底修复切榜旧曲目泄漏"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "四、横竖屏封面/背景独立解耦、四大动态背景美学跃迁与 120Hz 能效治理",
                points = listOf(
                    "彻底解耦横屏封面样式、沉浸横屏背景样式与竖屏 coverStyle 并独立持久化，横屏模式常驻背景风格切换入口",
                    "沉浸渐变歌词与横屏背景升级虚化封面薄雾面纱（Mist Veil）、OKLab 深丝绒遮罩、0-FPS 门控缓动云雾与防色带微粒，并通过 ImmersiveMistVeilDrawPool、1/4 缩放镜像模糊 RenderEffect、30/24 FPS 薄雾节拍与预热缓存键对齐（_mist_s256/_mist_s48）消除逐帧 Shader 分配与重复解码",
                    "全面升级三大动态背景：流体极光新增丝绸焦散脊线、低频音频微呼吸与 IGN 蓝噪抖动；律动光晕引入 SCREEN 光学日冕、精简波环层次与拖尾冲击波；暗夜星尘升级银河 AGSL 着色器、四角星芒与高频闪烁；同步化简 AGSL 数学公式、将精灵烘焙迁至 Dispatchers.Default 异步复用并拆分 AudioRhythmTelemetry 的 urgentOffloadExit 保护活跃硬件 Audio Offload"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "五、全站无缝顶栏、顺滑折叠交互、评论对齐与并发稳定性修复",
                points = listOf(
                    "重构 ConceptScrollAwareTopBarContainer 并新增 drawSeamlessConceptStageTopSlice，滚离顶部后逐像素裁切叠加同源舞台画布顶部切片遮挡滚过卡片，彻底消除深浅主题顶栏底色加深与搜索分栏割裂（覆盖我的、搜索、灵感歌单、歌单/专辑单栏详情与评论三层）",
                    "新增单次测量临界阻尼平滑折叠容器（ConceptSmoothCollapsible / ConceptSmoothHeightSwap）消除搜索栏、面板与设置展开抖动；统一全二级路由（含账号与登录页）底栏及悬浮迷你播放条滑入滑出转场；听歌排行升级 HorizontalPager 同步指示器并默认「最近一周」",
                    "修复 REPEAT_ALL 手动下一首双跳、列表循环倒切死锁与连点快切乐观索引同步（显式 player.seekTo、跳过过早 syncPlayer 与 650ms mediaId 宽限守卫）；修复自动连播评论数角标不更新及 HTTP 429/5xx 误归零，资源评论区对齐楼中楼一级回复并发预览预取",
                    "将 16 个核心 UI 页面全面升级至 collectAsStateWithLifecycle，全站热缓存接入 onTrimMemory / onLowMemory（保留 UI_HIDDEN 热封面色板），补齐官方音效与 USB DAC R8/Compose 稳定性配置及新增 3 组专项回归测试套件"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.6.3",
        date = "2026-12-22",
        tag = "正式版 · 大歌单/我喜欢低流量同步、增量元数据复用、单曲收藏 O(1) 回填与蜂窝预缓存节流",
        summary = "聚焦 GitHub Issue #7 反馈的大歌单与「我喜欢」高频全量同步流量消耗专项优化：建立基于 listVersion / updateTimeSec / totalVersion / trackCount 的歌单同步版本指纹持久化机制，在冷启动、反复进出歌单及仅刷歌单链路中实现版本未变 0 流量跳过并消除双发并发重拉；推出歌单增量元数据复用管线与防 LRU 抖动缓存策略，大歌单同步仅对新增曲目请求 privilege_lite；彻底移除每次点击红心收藏后的整表重拉，配合删歌缺失 fileId 时的轻量末页倒序早停反查与蜂窝移动网络投机预缓存门控，大幅压降日常与数千首大歌单场景下的移动流量消耗",
        highlights = listOf(
            "歌单版本指纹与按需跳过同步：持久化 listVersion / updateTimeSec / totalVersion / trackCount 同步戳（PlaylistSyncStamp），冷启动与反复进出歌单在云端未变动时 0 网络请求直接秒开（下拉刷新仍强制回源），同步消除 loadMusicLibrary 双发并发重拉",
            "大歌单增量元数据复用与防缓存抖动：新增 PlaylistTrackReuseIndex，同步大歌单时已缓存旧曲目 100% 复用多档音质与专辑元数据，仅对新增曲目发 /v2/get_res_privilege/lite；privilegeLiteObjCache 扩容至 5,000 且仅索引主/请求 hash，根治千首歌单 LRU 抖动",
            "收藏 O(1) 回填与轻量倒序反查删歌：点击红心收藏直接解析 /v6/add_song 返回的 fileid 与 list_ver 即时更新本地快照与同步戳，彻底移除整表重拉「我喜欢」；删除缺失 fileId 曲目改走无富化轻量末页倒序早停扫描，0 次 userPlaylists 与 0 次 privilege_lite",
            "蜂窝移动网络预缓存节流：新增统一 isOnMeteredCellular() 检测，手机与平板端在纯蜂窝流量下自动跳过下一首 512KB–1MB 投机性音频流头预拉（Wi-Fi 与车机防隧道断流策略不变），并新增 PlaylistTrafficOptimizationTest 专项回归套件"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、歌单版本指纹持久化、按需跳过与双发并发消除",
                points = listOf(
                    "为 Playlist 新增 listVersion（解析 /v7/get_all_list 的 list_ver）与 updateTimeSec（update_time）字段并接入零反射 FastModelTypeAdapters.playlistAdapter 稀疏持久化，100% 向后兼容旧版磁盘快照",
                    "在 DiscoverLocalCache 中新增轻量持久化同步戳 PlaylistSyncStamp，并在 LibraryViewModel 建立统一的 shouldSkipPlaylistFullSync 判定：冷启动 loadMusicLibrary、refreshPlaylistsOnly 及重复进入普通歌单 loadSectionSongsOnly 在版本与曲目数未变化时 0 流量跳过整表重拉，跨端增删/替换曲目或用户手动下拉强刷则立刻精准回源",
                    "重构 loadMusicLibrary 歌单加载编排，移除在 userPlaylists() 之前提前并发启动的 extSongsDef，彻底消除查看云端歌单时并行触发双倍全量曲目拉取的流量浪费"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、大歌单增量元数据复用与 privilegeLiteObjCache 防抖动",
                points = listOf(
                    "新增 PlaylistTrackReuseIndex 与 enrichPlaylistPageIncremental，在私有云 /v4/get_list_all_file_v3、/pubsongs/v2/get_other_list_file_nofilt、备用通道及拖拽排序回拉全链路透传 existingTracksHint；已存在于本地 SWR 快照且专辑/曲目兼容的旧曲目直接复用多档音质 hash、体积、专辑与版权元数据，仅对新增曲目调用 /v2/get_res_privilege/lite 与 /kmr/v2/albums",
                    "将 MusicApiRepository.privilegeLiteObjCache 容量由 2,500 提升至 5,000（后台裁剪至 256），且全局 LRU 仅索引直接响应主 hash 与请求 hash，不再把单曲 5~9 条 relate_goods 全量写入全局缓存，根治数千首歌单单次扫描即挤出自身前段条目的 LRU 缓存抖动与跨专辑共享 FLAC 串味"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、单曲收藏去全量重拉、轻量删歌反查与蜂窝预缓存节流",
                points = listOf(
                    "新增 addSongToPlaylistDetailed 解析 /v6/add_song 返回的 fileid 与 list_ver，toggleFavoriteImpl 收藏成功后即时回填并更新本地快照与同步戳，彻底移除每次点红心后全量拉取整张「我喜欢」造成的数千首曲目流量风暴",
                    "新增 resolveCloudPlaylistFileIdsLightweight 轻量反查引擎：单删或批量删除缺失 fileId 的云端曲目时不再请求 userPlaylists() 或调用带 privilege_lite 的全量歌单接口，而是直连 /v4/get_list_all_file_v3 在探完第 1 页后从末页倒序扫描并早停，压降反查流量 95%+",
                    "抽出统一的 PlaybackCoordinator.isOnMeteredCellular() 网络判定，手机/平板端处于纯蜂窝移动网络时跳过投机性下一首 512KB–1MB 音频流头预缓存（保留 Wi-Fi 秒切与车机 2–8MB 防隧道断流预缓存），并新增 PlaylistTrafficOptimizationTest 覆盖三端回归"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.6.2",
        date = "2026-12-16",
        tag = "正式版 · 真·双轨 DSP 交叉淡入淡出、三气团液态丝绸流体极光、手机/平板极简英文界面与光晕水彩精修",
        summary = "面向音频过渡体验、流体视觉美学与国际化基础能力的重要迭代：以真·双轨等功率 48kHz DSP 重叠混音引擎重构跨曲交叉淡入淡出（支持 0–12s 自动交叉与独立手动切歌平滑交叉，副 Deck 6MB 有界缓冲且默认关闭保留息屏 Audio Offload）；引入桌面端同源「2 主 + 1 辅」三气团液态丝绸物理引擎与 API 33+ 硬件降采样 AGSL 着色器重塑流体极光背景；为手机版与平板版上线零 AppCompat 依赖极简英文界面及 Android 13+ 系统级应用语言双向同步（车机版独立保持纯中文）；同步统一全封面与横屏逐字歌词流光规格、深化日间水彩舞台底色并去除多处残留细描边",
        highlights = listOf(
            "真·双轨等功率 DSP 交叉淡入淡出：新增 DualDeckCrossfadePlayer 与 48kHz 采样级等功率包络替代单轨顺序淡变，支持 0–12s 自动交叉（默认关闭保留息屏 Audio Offload）与独立 1000ms 手动切歌交叉，副 Deck 6MB 有界缓存并按需装填与空闲回收",
            "全新「三气团液态丝绸」流体极光引擎：融合 2 主 + 1 辅色彩层级、Softmax 连续偶遇交融力场、质心锚点防偏角与 π 对称主轴追踪；API 33+ 采用复用的低分辨率离屏 RenderNode（224px/160px）运行 Quintic C2 FBM 域扭曲与 smin 元球融合 AGSL，API 26–32 提供视觉一致的 3 气团 Canvas 回退",
            "手机/平板极简英文界面与系统语言同步：自研零 AppCompat AppLanguageManager，支持「跟随系统 / 简体中文 / English」并对接 Android 13+ LocaleManager 与 API 26–32 本地化，覆盖高频界面并优化 1.2× 大字体防截断，车机独立版物理锁死纯中文",
            "全端歌词流光统一与日间水彩/无边框精修：竖屏封面页与横屏播放页统一升级 DEDICATED_PAGE 逐字流光规格并解除紧贴矩形裁切（超长滚动保留 18dp 辉光缓冲）；加深浅色模式四色水彩底色层次，移除智能取色开关与底部/侧边导航胶囊 1dp 描边线"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、真·双轨等功率 48kHz DSP 交叉淡入淡出（DualDeckCrossfadePlayer）",
                points = listOf(
                    "彻底替代旧版单播放器顺序淡变，引入主/副双 ExoPlayer 真正重叠混音的 DualDeckCrossfadePlayer，在 ConceptMasteringAudioProcessor 中以 48kHz 采样级等功率余弦/正弦包络执行无缝能量交接，彻底消除切歌音量凹陷与接缝爆音",
                    "自动跨曲交叉默认关闭（0s），支持 0–12s 自由调节，并新增独立的「手动切歌平滑交叉（1000ms）」开关；内置 260ms AudioTrack 硬件延迟提前对齐、420ms 静音排空尾段、150ms 快连切/Seek 急速压零收尾与短曲自适应缩放，严格排除同曲切音质、断点续播、单曲循环、副歌速刷及播完停止等边界场景",
                    "副 Deck 实施 6MB 内存缓冲硬上限（较主 Deck 削减 81%）、距交叉点前 5s 按需预加载与 7s 纯后台预解析，并在暂停/空闲 45s 或 onTrimMemory 时自动销毁回收；默认关闭状态下 100% 保留原有息屏硬件 Audio Offload 节能路径，新增 TrueCrossfadeEngineTest 回归套件"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、三气团「液态丝绸」流体极光与硬件降采样 AGSL 重塑",
                points = listOf(
                    "引入桌面端 BreezeMusic Desktop 同源的「2 主 + 1 辅」三核心液态丝绸流体美学，深度融入 Android 封面取色与 680ms 双槽 OKLab 平滑溶色引擎；以 C1 连续 Softmax 偶遇交融力场、群体质心防偏角锚点、π 对称主轴平滑追踪及速度门控拉伸变形，彻底根除形态跳变、扎堆角落与甩尾翻转",
                    "Android 13+（API 33+）新增 FluidSilkAgslRendererApi33，借助复用的低分辨率离屏 RenderNode（短边 224px，省电/车机 160px）运行 Quintic C2 值噪声 FBM 域扭曲、smin 元球融合、平滑核心并集与软拐点暗部保护着色器；API 26–32 同步升级视觉一致的 3 气团 Canvas 回退管线，暂停静泊与暂停态切歌溶色结束后均自动归零停帧（0 FPS）",
                    "扩充 InterludeAndAmbientBackgroundTest 与 UiAlignmentRegressionTest，完整覆盖 300 秒逐帧演化连续性、质心平衡、跨距上下界及暂停 0 FPS 停稳校验"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、手机版 / 平板版极简英文界面与系统级应用语言同步（AppLanguageManager）",
                points = listOf(
                    "新增零 AppCompat 依赖轻量 AppLanguageManager，提供「跟随系统 / 简体中文 / English」三模式：Android 13+（API 33+）配置 phone/tablet 专属 locales_config.xml 并与系统 LocaleManager 双向同步，Android 8–12（API 26–32）通过 SharedPreferences 与 attachBaseContext 实现本地化切换",
                    "覆盖导航栏、发现页、音乐库、搜索、沉浸播放页、弹窗抽屉、设置中心与搜索目录、账号页、桌面小组件及 values-en/strings.xml 等高频核心界面；英文模式下自动隐去装饰性中文副标并针对 1.2× 字体缩放优化防截断排版",
                    "车机独立版（car flavor）全路径物理锁死纯中文（R8 自动裁剪英文分支），应用内版本更新日志保持原样不变；新增 AppLanguageManagerTest 覆盖三变体与模式边界"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "四、全端逐字歌词流光统一、浅色水彩底色深化与无边框细节精修",
                points = listOf(
                    "将竖屏封面页（ImmersiveFadeCoverStage / NowPlayingPortraitSections）与横屏播放页（LandscapePlayerPage）逐字歌词流光规格统一升级为与独立歌词页完全一致的 LyricMotionSpec.DEDICATED_PAGE，解除外层紧贴矩形裁切并启用 ModulateAlpha；超长 ≥3 行滚动视口按边界动态预留 18dp 辉光缓冲，根除逐字光晕被硬切出方框瑕疵，并新增 LyricGlowUnificationTest 回归校验",
                    "深化浅色主题预烘焙水彩舞台底色（getOrBakeConceptStageBg），适度提高蓝/薰衣草/青/蜜桃四色水彩扩散半径与层次透明度，增强日间画布的温润立体质感",
                    "遵循全站无边框通透视觉规范，移除 PlayerMoreControlSheet 智能取色开关胶囊的 BorderStroke 描边及 BottomNavBar 手机底部/平板侧边导航胶囊的 1dp 描边线，并同步纳入 UiAlignmentRegressionTest 无边框契约守护"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.6.1",
        date = "2026-12-11",
        tag = "正式版 · 评论区与播放弹窗全量动态封面配色、680ms OKLab 平滑溶色、灵感歌单全链路修复与状态内存加固",
        summary = "面向体验打磨与稳定性加固的迭代版本：新增评论全三层及专辑/歌单资源评论页动态封面配色，完成歌曲详情、定时关闭、倍速升降调与下载等播放弹窗的 WCAG AA 动态取色统一；为全部 4 款动态背景与播放控件引入 680ms/480ms OKLab 平滑溶色及渲染缓存并消除退场越界裁切瑕疵；全面修复灵感歌单空分类、分页截断、场景子标签杂乱与封面域名问题（响应体减少 81%），并修复清空队列后底栏消失/播放页误重开及分页锁与低内存缓存回收缺陷",
        highlights = listOf(
            "评论区全三层动态封面配色：新增 CommentThemePalette 覆盖主评论、楼中楼、多级对话与专辑/歌单评论页，低饱和克制阅读井兼顾深浅模式 WCAG AA+ 对比度，展开歌曲更多菜单时 IO 预热缓存实现进入评论 0ms 命中",
            "播放页弹窗全量动态取色统一：歌曲详情、定时关闭、倍速升降调与下载弹窗全面接入 CoverColorRoles 不透明三段渐变与柔影，精修更多控制、歌词设置、多歌手与横屏队列关闭按钮视觉一致性",
            "680ms/480ms OKLab 平滑溶色与渲染缓存：4 款动态背景在 Draw-Phase 内执行 680ms 双槽 OKLab 溶色（减弱动态 120ms，结束后停帧 0 FPS），控件过渡升级 480ms OKLab 动画；新增彗星拖尾原生缓存、唱机静态阴影解耦、棱镜框节流及退场 clipToBounds/clipRect 裁切守卫",
            "灵感歌单容灾分页与标签净化：新增概念版 3116 → 标准版 1005 → 免登录 CDN 三级回退与 withsong=0（-81% 载荷），补齐精选/音效真实分页与全覆盖多分组场景游标分页，结构化清洗子标签并新增排序弹窗与分类/子标签选择抽屉",
            "空队列复位与稳定性内存加固：修复清空播放队列后底栏消失及播放页误重开，按 entryId 隔离详情子抽屉归属；外提 3 处灵感歌单分页加载锁 try/finally 防止取消泄漏，并在显著内存压力与 onLowMemory 路径安全清理预烘焙柔影与场景子标签缓存"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、评论区全三层与资源评论页动态封面配色（CommentThemePalette）",
                points = listOf(
                    "新增 CommentThemePalette，遵循「动态氛围外壳 + 低饱和中性阅读井」原则，全面适配歌曲主评论、楼中楼、多级对话以及专辑/歌单资源评论页（ResourceCommentsScreen），配有预烘焙 64×128 氛围画布与深浅模式 WCAG AA+ 高对比强调色，关闭动态取色时自动回落品牌概念蓝",
                    "扩展 ConceptScrollAwareTopBarContainer 支持自定义滚动态底色与分隔线；展开歌曲更多菜单时在后台 IO 预热封面取色缓存，配合 resolveCachedCoverPaletteSync() 让点击进入评论页时 0ms 同步命中动态色板"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、播放页弹窗动态取色统一、680ms OKLab 溶色与渲染缓存",
                points = listOf(
                    "歌曲详情（SongDetailSheet）、定时关闭（SleepTimerDialog）、倍速升降调（SpeedPitchDialog）与下载弹窗（SongDownloadDialog）全面适配基于 CoverColorRoles 的不透明三段渐变底面、conceptSoftPopupShadow 柔影、动态主题化控件、等宽数字及深浅模式 WCAG AA 对比度",
                    "精修 PlayerMoreControlSheet、LyricSettingsDialog、ArtistSelectionFloatingDialog 与 PlayQueueBottomSheet 横屏关闭按钮（次级封面强调色渐变、分层 tonal 卡片/插槽、滑块刻度与统一 32dp 圆形关闭按钮）；SongDetailSheet 详情项值支持右对齐最多 2 行展示",
                    "4 款播放动态背景（封面虚化 / 流体极光 / 律动光晕 / 暗夜星尘）统一在 Draw-Phase 内执行 680ms（减弱动态 120ms）双槽 OKLab 溶色并预分配缓存槽（暂停态与封面虚化走完停帧 0 FPS）；引入 480ms rememberOklabAnimatedColorState / rememberAnimatedCoverColorRoles 覆盖播放页强调色、ImmersiveFadeCoverStage 与 PlayerMoreControlSheet",
                    "新增 CometTailNativeRenderCache 彗星拖尾原生渲染缓存、黑胶唱机静态阴影解耦与圆角封面棱镜流光框节流，并保留稳定版对角三区 RGB 均值 + 24 桶 HSV 取色器；NowPlayingSheet 退场启用 graphicsLayer 裁切与完整物理高度收起，背景叠加 clipToBounds() / clipRect() 消除退场越界色层与色跳"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、灵感歌单三级容灾、真实分页、场景子标签净化与选择器升级",
                points = listOf(
                    "新增概念版 3116（withsong=0，单页响应体由约 175KB 降至约 32KB，-81%）→ 标准版 1005 → 免登录公开 CDN（mobilecdnbj.kugou.com/api/v3/tag/specialList）三级回退，对齐 clienttime 与设备参数、支持 global_specialid 并补齐精选/音效歌单真实分页，解决部分分类空列表问题",
                    "归一化精选歌单排序参数（最热 1 / 推荐 3 / 最新 5），独立「歌单」分栏新增锚点排序弹窗；歌单封面统一复用 imageUrl()（保留 *.bssdl.kugou.com HTTP 兼容并修正场景接口 mobileservicebssdl.kugou.com 拼写错误），场景分类优先选用全出血 bg_pic",
                    "结构化清洗合并场景子标签（优先带标题内容块、吸收官方「全部」池、消歧子分组「全部」、去促销日期戳与 SEO 堆砌词、标签行补简短前缀），移除 .take(3) 上限改为全覆盖多分组游标分页；按 (sceneId, tagId) 共享缓存池实现 0ms 本地重排，补齐 years/persona/issiues 主题映射与 show_tm 时段优先",
                    "顶栏副标题与场景上下文提示行联动当前子标签，新增全出血场景分类选择抽屉与分组子标签选择浮层，均衡快捷频道并精简末尾分类入口文案（附激活态圆点）；将 L1/L2 横滑拦截延展至筛选条、切换选项自动回顶并移除 24.dp 抽屉多余 shadowElevation"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "四、空队列播放状态重置、分页锁与低内存缓存回收加固",
                points = listOf(
                    "通过 resolveEffectiveNowPlayingVisible 推导有效播放页可见态 isNowPlayingActive（showNowPlaying && hasCurrentSong），新增 dismissNowPlayingForEmptyTrack() 统一复位播放页与重开标记，退场期间缓存 lastActiveNowPlayingSong，拦截空曲目下的 reopen/playSong 过渡，关闭孤立空评论浮层并按 entryId 隔离详情路由子抽屉归属，彻底解决清空队列后底栏消失与播放页误重开问题",
                    "将 HomeViewModel 中 3 个灵感歌单分页加载入口（loadTopSpecialPlaylistsPage / loadSoundEffectPlaylistsPage / loadScenePlaylistsPage）的 try/finally 外提至加入 inFlightCurationLoadMoreKeys 后立即包裹 withContext(Dispatchers.IO)，根除协程取消导致的分页锁泄漏",
                    "暴露线程安全的 clearBakedSoftShadowCache()（不调用 Bitmap.recycle() 防渲染野引用）并接入 ConceptMusicApp 显著内存压力回收与 onLowMemory()，保留常规 TRIM_MEMORY_UI_HIDDEN 热缓存；MusicApiRepository 同步清空或裁剪 sceneSubTagCatalogCache（上限 8 条），并扩充三端回归测试覆盖"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.6.0",
        date = "2026-12-10",
        tag = "重大里程碑正式版 · 全栈 120Hz LTPO 与极致省电、FFmpeg 混合 Hi-Res 解码、沉浸封面/实时毛玻璃/重构黑胶唱机、新推荐引擎与 6 阶段稳定性加固",
        summary = "自 v1.5.6 以来历经 37 次深度迭代的架构级里程碑版本：全面升级底层音频解码、冷启动序列化、120Hz 动态 LTPO 刷新率与全链路功耗治理；重塑沉浸渐变封面、高保真黑胶唱机、全站实时毛玻璃、双风格桌面小组件与统一逐字歌词管线；推出带折扣 Thompson Sampling 与可解释理由的新一代推荐引擎、70 席精选电台与独立灵感歌单；同时彻底根治多端登录互踢、分页上限与收藏歌单丢失，并完成跨 176 文件的 6 阶段稳定性与安全闭环",
        highlights = listOf(
            "全栈 120Hz LTPO、零反射序列化与冷启动提速：手写 15 个高频模型稀疏 TypeAdapter（体积 -65.2%、解析提速 4.30×），内置 ART Baseline Profile 与双阶段首页水合；Android 15/16 动态 LTPO 锁 120Hz 与 12s 静默释放，实机综合掉帧降低 84.0%，Skia 显存占用直降 85.6%–88.5%",
            "FFmpeg 混合 Hi-Res 解码、Audio Offload 与全链路省电：集成 Media3 FFmpeg 软解扩展根治老设备 24-bit Hi-Res FLAC/APE/ALAC 崩溃，按规格智能路由 FFmpeg/MediaCodec 并支持息屏 Audio Offload、零爆音 DSP 软限幅、精准歌词点播及缓存态降级唤醒锁",
            "沉浸渐变封面、高保真黑胶唱机与全站实时毛玻璃：新增全屏无界「沉浸渐变」封面样式，重构 304dp 精密 S 型正超距切线黑胶唱机与抬臂切歌；打造零依赖 OKLab AGSL 实时毛玻璃与统一 LyricMotionEngine 逐字流光管线，推出「液态杂志 / 轻盈水彩画廊」双风格桌面小组件",
            "智能四类蓝牙、锁屏流体云歌词与设置中心重构：升级车机/耳机/音箱/手表四分类蓝牙路由与锁屏/流体云实时歌词，通知栏统一红心收藏与三态桌面歌词解锁；推荐引擎引入定向多语种召回、BetaBanditArm 与 4D MMR，扩充 70 席电台与 65 席榜单，新增灵感歌单与设置顶栏同义词搜索",
            "防多端互踢、数据精准修复与 6 阶段稳定性加固：根治多端登录互踢、收藏歌单曲目丢失、多渠道云端听歌时长同步偏差与 7 处分页上限；完成涵盖 FGS 契约、Fail-Safe 硬件加密、原子持久化、12 项权限闭环与三端纯净瘦身（单/双 ARM 裁剪）的 6 阶段深度加固"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、全栈流畅度、120Hz LTPO 刷新率、零反射稀疏序列化与冷启动提速",
                points = listOf(
                    "新增 15 个高频核心模型手写流式稀疏 TypeAdapter（FastModelTypeAdapters），持久化 JSON 体积缩减 65.2%、解析提速 4.30× 且 100% 兼容历史缓存；内置 ART baseline-prof.txt 与 androidx.profileinstaller，消除冷启动主线程 KeyStore TEE 解密、Binder IPC、同步烘焙与 450–500MB LOS GC 风暴，首页实现 Choreographer 双阶段帧同步秒开",
                    "深度重写 14 项算法、64-bit DSP、解析器与色彩引擎热路径（基准总耗时 396.68ms → 69.32ms，其中搜索版本聚合提速 41.6×、CoverColorRolesEngine 提速 23.0×、评论树提速 20.1×、PEQ 批量响应提速 16.4×、流式直提 APIC 封面提速 7.1×），搜索分页接入后台前瞻预取实现零停顿加载",
                    "Android 15/16 动态 LTPO 刷新率投票直绑 AndroidComposeView，互动与动效期间锁定 120Hz、静默 12 秒自动释放回落低刷；重构全站柔影管线（圆形走纯 GPU 径向渐变、圆角矩形走 0.5× LRU 预烘焙）与离线合成光晕/星尘精灵，OPPO Find X6 实测 6 场景综合掉帧由 7.50% 降至 1.20%（-84.0%），Skia Scratch RenderTarget 显存降低 85.6%–88.5%"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、FFmpeg 混合 Hi-Res 音频解码、硬件 Audio Offload、零爆音 DSP 与极致省电",
                points = listOf(
                    "集成 Jellyfin Media3 FFmpeg 原生高精度解码扩展（1.3.1+2）并剥离无用视频/字幕/相机渲染器：Hi-Res FLAC/APE/ALAC 及 Android 12 以下 FLAC 走 FFmpeg 软解彻底根治 OEM Codec2 崩溃，标准 MP3/AAC/Opus 及 Android 12+ 16-bit FLAC 走 MediaCodec 硬件解码并支持零拷贝 DSP 旁路与防抖息屏 Audio Offload",
                    "升级 ExoPlayer 为 SeekParameters.EXACT 精准帧级定位并开启 MP3 索引，彻底消除 FLAC/VBR 点击歌词跳转卡顿或跳回 10 秒关键帧问题；新增零爆音 64-bit DSP 软限幅/微淡变、坏缓存自动驱逐、无版权曲目防死循环自动跳过与原子播放队列引擎",
                    "落地全栈 4 批次低功耗与内存治理：本地/已缓存播放与充裕缓冲期自动将 WakeMode 降级为 WAKE_MODE_LOCAL，进度轮询与桌面/车机歌词感知亮息屏并自动降频，全站接入 collectAsStateWithLifecycle、移除冗余封面重复下载与热路径着色器分配，旧周期性 VIP 任务平滑迁移为按需单次任务"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、沉浸渐变封面、精密黑胶唱机重塑、实时毛玻璃与统一歌词引擎",
                points = listOf(
                    "新增全屏无界「沉浸渐变（IMMERSIVE）」封面样式，融合微风双色几何图标、居中顶栏、WCAG AA 深浅自适应 CoverColorRoles 动态取色与渐变呼吸播控；重构 304dp 高保真黑胶唱机（768px 预烘焙微沟槽/音轨间隔/各向异性折光 + 正超距切线 22.8° S 型拉丝钛合金唱臂 + 横屏黑胶开关与抬臂切歌）；恢复圆角封面 7 层色散光晕与 4 层棱镜流光框离屏烘焙；将「律动光晕」升级为无限连续 OKLab 声浪并精简移除纯黑背景",
                    "自研零依赖 RenderNode + RenderEffect + API 33+ 0-pow 向量化 OKLab AGSL 实时毛玻璃引擎（ColorOsFrostedGlass），支持 60Hz 源合并与沉浸浮层冻结，全面覆盖底栏、迷你播放条、批量多选操作坞及全站「回顶 / 定位当前播放」悬浮按钮",
                    "抽出全表面共享的 LyricMotionEngine 逐字流光管线，实现独立歌词页与系统悬浮桌面歌词 100% 一致的逐字扫光、抬升、缩放与间奏波点表现，并彻底隔离阴影与渐变画笔根治 HWUI BlurDrawLooper 串色与拖尾；全站抽屉/分享/音质选择弹窗全面接入动态封面色彩角色与底栏同步退出编排，歌词海报退场瞬间恢复黑胶旋转零冻结，手机端统一 416.8dp 视觉缩放"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "四、四类智能蓝牙路由、锁屏/流体云实时歌词与双风格桌面小组件重做",
                points = listOf(
                    "升级蓝牙音频四分类智能引擎（车机 / 耳机 / 音箱 / 手表），支持无打扰自动切入车载模式与一键覆盖、全蓝牙通用 AVRCP 歌词（自动排除手表延迟偏移）及非阻塞 PlaybackService 启动",
                    "适配 ColorOS 16 等系统锁屏/流体云 MediaMetadata.title 实时逐行歌词（含 KRC 词界切分、过滤前奏版权套话、息屏自动还原歌名与歌词设置页一键开关）；通知栏与流体云统一「双向同步红心收藏 + 三态桌面歌词/解锁」控键，Android 8–12 五键对称排布",
                    "彻底重构四规格桌面小组件视觉，推出「液态杂志（全出血海报 + 柔雾玻璃 + 4×4 纯音乐居中大封面）」与「轻盈水彩画廊（宣纸云团 + 倾角明信片 + 4×4 诗意大字引号歌词）」两大风格，支持单组件独立配置、工坊一键预设、全矢量图标、RGB_565 Bayer 抖动与 <450KB 安全 Binder 载荷，独立隔离车机 4×2 渲染器"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "五、新一代个性化推荐引擎、70 席精选电台、灵感歌单与设置中心重构",
                points = listOf(
                    "推荐引擎全面跃迁：引入定向多语种多通道召回、折扣 Thompson Sampling（14 天半衰期 BetaBanditArm）、跨语种单跳扩散、4D MMR 多样性间隔与可解释无边框推荐理由胶囊；强化三模式梯度与偏好变动 400ms 自动刷新、刷新卡片不自动起播、默认开启自动续杯开关、全新内联三模式抽屉头及彻底净盘的口味画像重置",
                    "随心听电台广场扩充至 8 大分类 · 70 席高频官方电台（4 层纯净度守卫 + 跨重启轮转去重）；官方巅峰榜升级至 65 席（61 席可播）并恢复 5 大分类、6 年历史期数回溯与排名趋势；移除冗余榜单广场并在发现页沉淀「精选 / 场景」纯封面画廊与独立「灵感歌单（InspirationPlaylistScreen）」页面",
                    "将设置中心由 13 项精简整合为 3 组 11 项 M3 分组结构（合并播放/定时/外设、将问题反馈归入关于子页、歌词设置重排为 2×2 网格），新增顶部无边框同义词实时搜索与自动滚动直达定位"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "六、账号防互踢、数据与分页精准修复、6 阶段稳定性加固与三端瘦身",
                points = listOf(
                    "彻底消除多端登录互踢并重构在线登录设备管理；修复收藏歌单曲目丢失与总曲数被部分/屏蔽曲目覆盖问题，打通标准版 1005 与概念版 3116 双通道听歌时长云同步并修复冷启动回退偏差，补齐关注歌手本地缓存与精准评论数角标接口，加固账号/VIP/播放链接过期自动续期",
                    "全面解除歌手 100 首/专辑 50 张以及用户歌单、关注歌手、专辑歌曲、搜索分栏、已购曲库、最近听歌游标与云端黑名单等 7 处分页硬上限；优化播放队列顶栏移除冗余情绪胶囊，集成完整播放模式、高潮速刷与一键定位",
                    "跨 176 个文件完成 6 阶段稳定性与安全加固：严格 FGS 5 秒契约与车机防伪点火窗口、Fail-Safe 硬件加密与 33 模型原子持久化损坏备份、MP4/FLAC/MP3 32 位溢出与 KRC 释放防护、DSP NaN 自愈、12 项权限全闭环（按三端变体裁剪可见性）、在线更新过滤预发布版、Gradle USB 默认 `--user 0` 隔离防分身污染；Release 产物无损压缩打包原生库并剥离 x86 架构（手机/平板纯 arm64-v8a，车机双 ARM）"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.5.6",
        date = "2026-12-04",
        tag = "正式版 · 纯端侧听歌识曲上线、冷启动零卡顿续播、搜索版权净化与三端包体深度瘦身",
        summary = "推出纯端侧免登录「听歌识曲」全链路体验（原创微风声纹音符、3.6s 起流式递进指纹匹配、发现/搜索双入口与桌面长按快捷方式）；彻底卸载冷启动队列 IO 并重调播放缓冲与彗星扫光动效以消除续播卡顿；全链路过滤无版权下架曲目、强化官方原唱优先与同曲防误替身守卫；全面加固多网关容灾、错误码归一化与安全验证路由，同时完成三端正式安装包约 1.1 MB 深度瘦身与全仓死代码清理",
        highlights = listOf(
            "纯端侧「听歌识曲」上线（手机/平板版）：端侧直连酷狗音频指纹网关免登录可用，零文件落盘 8kHz PCM 拾音与 3.6s/6.6s/9.6s/12s 流式递进匹配，配原创「微风声纹音符」、发现/搜索双入口、桌面长按快捷方式、本地 20 条记录及独立麦克风权限管控",
            "冷启动自动续播零卡顿与缓冲光晕精修：播放与历史队列迁移至原子独立文件并移出主线程，统一三端音质预热单飞去重与 15 分钟续播缓存窗；校准 ExoPlayer/AudioTrack 缓冲并开启异步解码，升级迷你播放条与车机座舱零回跳彗星扫光与黑胶平滑启转",
            "搜索下架净化、原唱优先与播放防误替身：精准剔除 Privilege=5 与实测下架无版权曲目，提升官方原唱权重并收紧歌手防误合并；播放解析新增严格同曲替身守卫杜绝误播翻唱/他曲，新歌速递新增视口预算柔顺卷帘折叠",
            "多网关容灾加固与三端包体深度瘦身：补齐 5xx/429/408 故障转移、双通道容灾与错误归一化，修复风控验证路由与设备注册并发；移除冗余依赖与死代码并无损压缩启动图标，三端安装包体积缩减约 18.8%–26.2%，并补齐历史下载队列 R8 保留规则"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、纯端侧酷狗「听歌识曲」全链路功能（手机/平板版）",
                points = listOf(
                    "端侧直连酷狗官方音频指纹网关（/fingerprint.service/v1/music_trackid_mulit）免登录可用；自研零文件落盘 AudioRecognitionRecorder，优先 VOICE_RECOGNITION 声源采集 8000 Hz 单声道 16-bit PCM 并支持 16kHz/44.1kHz 抗混叠降采样，内存封顶 12s（192 KB）",
                    "原创「微风声纹音符」纯矢量动态图标与无边框沉浸识曲舞台（AudioRecognizeScreen），支持自动暂停当前播放、3.6s/6.6s/9.6s/12s 同一 fpid 流式递进识别与高置信度早停出歌、Draw-Phase 零重组声波涟漪、最佳匹配大卡 + 多版本候选列表、缺失 Hash 补全及高解析音质/封面增强",
                    "新增「发现页顶栏 + 搜索页输入框旁」双入口及手机/平板桌面长按应用图标快捷方式（shortcuts.xml），新增本地零云上传 20 条识曲历史仓库（RecognizeHistoryRepository），并在权限中心纳入「麦克风拾音（听歌识曲）」独立管控（完成/退页/切后台瞬时释放硬件句柄，车机版隔离零录音权限）"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、冷启动续播主线程减负、异步解码缓冲与播放动效打磨",
                points = listOf(
                    "将当前播放队列与最近历史从 concept_player_prefs.xml 迁移至 filesDir/playback_queues/ 原子独立文件并平滑清理旧键；将冷启动 SharedPreferences 读取、小组件收藏查询与曲目组装迁出主线程并增加 80ms 首帧错峰",
                    "统一 ConceptMusicApp、MusicPlayerViewModel 与 PlaybackCoordinator 的伪 Hi-Res 清洗与网络感知音质解析实现 100% 单飞去重；新增 hasPlayableResumeCacheWindow（8KB 文件头 + VBR 跨度容差）实现 15 分钟新鲜窗口瞬时续播，并预热 132px 迷你封面进 Coil 内存缓存",
                    "校准 ExoPlayer DefaultLoadControl（手机/平板 850/2200ms、车机 1200/2800ms），扩宽 AudioTrack PCM 缓冲至 250–600ms 并开启 forceEnableMediaCodecAsynchronousQueueing 消除 FLAC Range-seek 再缓冲卡顿",
                    "冷启动首帧进入乐观加载态且支持瞬时暂停取消，解析/缓冲期间冻结进度插值避免回跳；迷你播放条与车机座舱保留真实进度底弧并叠加 160ms 防抖淡入淡出彗星扫光缓冲环与 C1 二次曲线黑胶启转"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、新歌速递柔顺卷帘、搜索版权净化、原唱优先与同曲播放守卫",
                points = listOf(
                    "重构 NewSongExpressScreen 日期分组折叠动效，引入单次测量 newSongCollapsibleRow 卷帘过渡（展开微错峰、收起同步上收防日期头抖动、支持系统减弱动画），并实施单双列 14/8 行视口预算与屏外分组暂缓挂载，彻底消除全部展开/收起卡顿",
                    "全链路精准识别并剔除 Privilege=5 与 privilege_lite 实测下架无版权曲目（同步修复批量元数据按索引错配 Hash 缺陷）；提升官方原唱（isOriginal / 热度）排序权重压制无名翻唱，并收紧歌手名称匹配杜绝近似名误合并（保留中英双语艺名识别）",
                    "在 MusicRepoPlaybackResolver 新增严格同曲替身校验（isStrictSameTrackReplacement），严禁将下架曲目静默替换为不同歌手翻唱或跨版本/跨时长错误曲目，仅允许同歌手、同歌名、同版本且时长一致（±15s）的合法版权迁移 Hash 自愈"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "四、全网关多路由容灾加固、错误码归一化与安全验证路由修复",
                points = listOf(
                    "KugouTransport 针对 HTTP 5xx/429/408 与空网关响应自动触发多候选域名故障转移（gatewayretry），保留 20028 确定性风控挑战信号；为二进制请求及 kugouvip/verifyservice/userservice 补齐多路由回退并将单主机并发收敛至 8",
                    "统一多字段与嵌套节点 API 错误文本提取、兼容包装型 data.status=1 与 20018 令牌续期信号；修复 VerificationCoordinator 缺失 verifyservice.kugou.com 主机、真实 mid 与大写 RSA pk 的缺陷，为 registerDevice() 加装单飞 Mutex 并移除播放解析器中伪造 MD5 dfid",
                    "为歌单列表（/v7/get_all_list）与用户信息（/v3/get_my_info）增设直连服务路径容灾，具备本地缓存快照时后台刷新静默降级，并围绕账号 RESTORING 恢复态错峰编排冷启动与搜索突发请求"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "五、三端正式安装包深度瘦身、全仓代码净化与升级持久化保护",
                points = listOf(
                    "移除未使用的 androidx.appcompat 依赖，精准收敛 Media3 与推荐引擎 R8 混淆规则，限定中英文（zh/en）资源表，剥离 DebugProbesKt.bin 与构建期元数据，并将多密度启动图标无损转为 RGBA WebP，三端正式签名 APK 体积缩减约 18.8%–26.2%",
                    "清理废弃 PlaylistCard 组件、各模块零引用过渡函数/状态流/形参、孤立注释与 4,538 处冗余导入，净精简逾 5,600 行代码；在 proguard-rules.pro 显式保留 DownloadTaskItem 与 DownloadTaskStatus，保护覆盖升级后的历史下载队列反序列化"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.5.5",
        date = "2026-12-03",
        tag = "正式版 · 云盘全链路上传下载重构、电台真去重与极速冷启动续播",
        summary = "全面升级个人音乐云盘与核心聆听体验：重塑无边框云盘沉浸界面并完整打通系统文件/本地曲库双源流式上传、内嵌封面提取持久回填、固定 4 曲视口上传队列、同步批量删除与权限管控云盘下载；彻底根治电台刷新重复并升级 L2 满屏跟手横滑与柔顺折叠动效；多维度重构冷启动自动续播流水线显著压低首播等待时长；升级多端在线登录设备 AES 解密与具体最近活跃时间独立展示，并精修我的页底部留白",
        highlights = listOf(
            "个人音乐云盘全链路升级：重塑无边框沉浸式云盘界面与悬浮多选底栏，新增系统文件/本地曲库双源 6 步流式分片与秒传上传、CloudUploadedCoverStore 封面落盘回填与三级补齐、固定 4 曲高度可滚动上传队列、30 首分批云端同步删除及受权限管控的云盘曲目下载",
            "随心听电台彻底去重与丝滑交互：升级有界 LRU 提权前后双阶段指纹去重、随机游标与 5 歌单轮转彻底消除刷新重复；接入满屏宽 categoryL2SwipeHost 真惰性双列横滑，并保留单次测量 GPU 裁剪柔顺收起/展开动效且消除漫游列表标题生硬补间",
            "冷启动自动续播极速优化：Application 启动 IO 线程并发预热 SimpleCache 与曲目解析，新增 <1KB 单曲轻快照与全量缓存零网络直连快播，收紧首播/AudioTrack 缓冲阈值并将人工延迟降至 0ms 叠加 80ms 防爆音微淡入，显著缩短冷启动首声停顿",
            "在线登录设备管理与界面精修：支持 /v2/get_dev AES 响应解密、多格式本机 MID 匹配、20018 令牌重试与完整活跃时间戳字段解析，账号页独立行完整展示「最近活跃」具体日期时间；统一我的页/发现页底部安全留白与通知栏单色小图标"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、个人音乐云盘沉浸式重塑与双源上传/删除/下载闭环",
                points = listOf(
                    "将云盘曲目卡片重构为无边框沉浸列表行，批量多选收拢至页内工具栏，提供当前可见反选/全选及避让底部迷你播放条的悬浮操作坞",
                    "实现 6 步流式本地音频上传协议（MD5/曲库匹配、BSS 鉴权、HTTPS 升级 1MB 分片/秒传、AES+RSA 加密 add_files），打通「系统文件」与「本地曲库」双上传入口；本地曲库选择器升级为全屏透明 Dialog 彻底避让悬浮播放条并配固定确认底栏",
                    "新增 CloudUploadedCoverStore 提取并落盘系统文件内嵌封面与本地曲库封面按 MD5/云端 Hash 自动回填，修复 fillMissingCloudDiskCovers 误用 albumId 覆盖封面并补齐三级在线封面回退；上传队列卡片展开固定 4 首曲目高度可滚动浏览并展示封面缩略图",
                    "加固云端同步删除（30 首分批、部分失败上报与服务端容量重算），并在「音乐下载与歌词保存」权限管控下支持云盘单曲/批量下载、原 Hash/扩展名保留、三级回退与内嵌封面留存"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、随心听电台彻底去重、L2 惰性横滑与柔顺折叠动效",
                points = listOf(
                    "升级电台刷新去重引擎：引入有界 LRU 去重池与提权前后双阶段全维度指纹，主动换一批跳过静态预览曲并强制排除当前屏曲目，叠加 offset=-1 随机游标、5 歌单轮转与冷启动缓存水合预热",
                    "将电台广场接入满屏宽 categoryL2SwipeHost 真惰性双列横向切换，保留 RadioSmoothCollapsibleContainer 单次测量 GPU 裁剪柔顺收起/展开动效（380ms/340ms + ExpressivePageEasing + -18dp 轻盈位移与四边防裁切），并移除漫游列表标题异常布局补间"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、冷启动自动续播极速提速与播放缓冲调优",
                points = listOf(
                    "ConceptMusicApp 启动 IO 线程并发预热 SimpleCache 与自动续播曲目解析，缩短与主界面及播放服务初始化的串行等待；新增 <1KB 当前单曲轻快照与已完整缓存曲目零网络直连快播，完整队列与历史队列后置异步水合",
                    "收敛 MediaController 连接与队列恢复双路径为单入口去重调度，将启动续播人工延迟降至 0ms、直接绑定控制器并将歌词与桌面小组件刷新移至 player.play() 之后；同步将 CacheDataSink 分片降至 2MB、首播加载缓冲调优至 400ms、AudioTrack 缓冲调优至 180–500ms 并配合约 80ms 防爆音微淡入",
                    "完善播放服务专用媒体通知渠道、24dp 单色通知小图标 ic_notif_breeze_small、全变体 WAKE_MODE_NETWORK 唤醒锁与 Android 13+ 通知权限运行时引导，并跳过 AudioEffectManager 冗余辅助音效重置"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "四、账号在线设备增强、具体活跃时间展示与页面留白精修",
                points = listOf(
                    "全面增强 KugouLoginDevicesApi：支持 /v2/get_dev AES 加密响应解密、十进制/32位十六进制/MD5/GUID 多格式本机 MID 识别、多套嵌套结构与扩展活跃时间戳字段提取、20018 令牌校验自动重试与真实错误码透传，云端漏返本机时自动补全当前设备卡片",
                    "优化账号与设备管理页排版，通过 formatLoginDeviceActiveTimeLabel 在带时钟图标的独立行完整展示各设备具体「最近活跃」日期时间（yyyy-MM-dd HH:mm），彻底解决窄行省略号截断问题",
                    "统一 LibraryScreen 与 HomeScreen 结合系统导航栏高度的底部安全留白（手机 148dp / 大屏 124dp），确保最底部的关注歌手与歌单完整避让底部悬浮播放条，并隐藏歌单末行多余分割线"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.5.4",
        date = "2026-12-01",
        tag = "正式版 · 全站 M3 Expressive 动效统一、返回栈优先级根治与电台/新歌丝滑打磨",
        summary = "深度重塑全站交互质感与导航稳定性：彻底修复二级详情页打开播放页时的返回键优先级倒置与连点误退问题；统一全站 M3 Expressive 页面融合转场、临界阻尼零过冲抽屉、双层柔和投影弹簧锚点弹窗（ConceptAnchoredPopup）、严格 L0/L1/L2 分类隔离与相位包络微虚化，并完成 15 项全应用 UI/UX 精修、新歌速递真惰性虚拟化以及电台广场零跳变折叠与选中卡片四边防裁切修复",
        highlights = listOf(
            "根治返回键优先级倒置与防连点误退：移除 NavHost 外层冗余 Scaffold 阻塞并引入 LocalGlobalOverlayCoversNavContent，确保全屏播放页与全局浮层严格优先响应返回键；全站二级路由接入 entryId 作用域防连点出栈守卫",
            "全站 M3 Expressive 动效与临界阻尼抽屉统一：独立页、页内二级页与设置下钻统一轻盈融合滑缩放转场（车机端同步平静模式），全部底部抽屉统一临界阻尼零过冲弹簧消除末帧抖动",
            "全新 ConceptAnchoredPopup 弹簧锚点弹窗与 L2 相位微虚化：全站筛选/排序/历史弹窗升级双层同步柔影与 0.86→1.02→1.0 灵动绽放并消除开关迟滞；13 个分类页严格执行 L0/L1/L2 隔离并引入落地前 15% 提前归零的柔滑水平微虚化",
            "15 项全应用精修、新歌真惰性加载与电台广场防裁切修复：完成单轨下滑播放页、软按压反馈、滚动感知顶栏与移除底栏多余震动等 15 项细节打磨；新歌速递改为真惰性 itemsIndexed 消除华语切页卡顿；电台矩阵升级单次测量 GPU 裁剪折叠并修复选中卡片第一行上边缘及四边裁切"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、全站导航返回栈优先级根治与浮层协同",
                points = listOf(
                    "将 MainAppScaffold 中包裹 NavHost 的冗余 Scaffold（SubcomposeLayout）替换为轻量 Surface，确保 NavHost 先于 MainGlobalOverlaysHost 注册返回回调，根治二级详情页打开播放页后按返回先退底层页面的倒置缺陷",
                    "引入 LocalGlobalOverlayCoversNavContent 组合局部状态，在全局播放页、评论页、蝰蛇音效或全局菜单覆盖底层内容时自动抑制搜索、本地/云盘、歌单排序/多选、设置中心、蝰蛇音效与车机抽屉子视图内部 BackHandler 抢占",
                    "将同路由二次展开播放页状态绑定至精确 NavBackStackEntry.id 并上移返回拦截至 MainGlobalOverlaysHost；全站二级页顶栏返回按钮接入 safePopForEntry/handleSubPageBackForEntry 防止双连点误退多页，同时补齐 NowPlayingSheet 内部弹层返回兜底与评论页退场状态留存"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、M3 Expressive 转场统一、临界阻尼抽屉与弹簧锚点弹窗",
                points = listOf(
                    "全站独立页、页内二级子页与设置下钻统一接入 ConceptSpatialPageFrame M3 Expressive 轻盈融合转场（420/360ms 与 380/340ms + 起步柔缓 ExpressivePageEasing），车机端同步匹配克制平静模式",
                    "全部底部抽屉统一升级为临界阻尼零过冲弹簧（Spring.DampingRatioNoBouncy = 1.0f + 0.0002f 亚像素收敛阈值）并完成剩余 ModalBottomSheet 迁移，彻底消除末帧回弹抖动",
                    "推出统一锚点悬浮窗体系 ConceptAnchoredPopup 与 ConceptSoftFloatingVisibility，配备 ClipOp.Difference 双层同步柔和投影与 0.86→~1.02→1.0 灵动绽放弹簧，全面覆盖日推历史、歌单排序、本地音质/排序与顶栏菜单，并修复 withFrameNanos 开关迟滞、穿透缓冲关闭与焦点释放"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、L2 分类隔离微虚化与 15 项全应用 UI/UX 体验精修",
                points = listOf(
                    "在全站 13 个分类页面严格落实 L0/L1/L2 轻滑与过渡隔离；分类切换时长柔顺拉长 ~18% 并叠加 0.985f 极微景深呼吸与 Android 12+ 相位包络水平微虚化（computeSoftCategoryBlurPx，峰值 4.5–5.0dp，85% 进度提前归零释放 RenderEffect）",
                    "完整落地 15 项 P0/P1/P2 视觉与交互打磨：单轨跟手 NowPlaying 下滑收起、全站 softRowClickable 轻盈行按压、dp 基准 tanh 迷你播放条与封面阻尼切歌、减弱动画与生命周期暂停门控、42–48dp 触控热区、滚动感知顶栏、离屏渐变歌词边缘淡出、移除底栏多余震动反馈、文字对比度/徽章上限收敛、等宽数字（tnum）、同心圆角与延迟绘制态状态读取"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "四、新歌速递真惰性虚拟化与电台广场防裁切/零跳变折叠",
                points = listOf(
                    "重构 NewSongExpressScreen 将按日分组新歌拆分为真惰性 itemsIndexed，彻底消除切换华语等大列表分类时的首帧布局卡顿",
                    "将 RadioScreen 电台墙折叠升级为单次测量 GPU 裁剪容器（RadioSmoothCollapsibleContainer）并优化封面缩略图解码，消除收起末帧 10dp 突跳与列表抖动",
                    "将顶部 10dp、底部 6dp 与配合 horizontalBleed = 6dp 延展的左右 6dp 安全缓冲统一内移至 AnimatedContent 与折叠容器的 .clipToBounds() 内侧，彻底修复电台广场选中卡片（尤其是第一行上边缘及左右/末行边缘）在 1.02x 缩放时被截断的问题，同时保持网格与上方调频舱严格左右齐平"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.5.3",
        date = "2026-11-30",
        tag = "正式版 · 歌单身份命名空间彻底隔离与底栏主页面 120Hz 水平滑轨重构",
        summary = "针对日常使用中的两处隐蔽稳定性痛点推出专项修复：彻底隔离酷狗 collection_1 与 collection_3 歌单身份命名空间，消除外部/搜索歌单与当前账号自建歌单的局部 ID 碰撞、封面串扰及缓存污染；重构底栏「发现 ↔ 我的」同平面切换为单一主路由下的 120Hz GPU 水平滑轨舞台，彻底根治 navigation-compose 2.7.7 竞态下偶发出现的「居中窗口向四周扩散填满屏幕」异常动画",
        highlights = listOf(
            "歌单身份命名空间严格隔离：精确区分旧版全局 collection_1 (specialId) 与创建者局部 collection_3 (listId)，隔离全局元数据缓存键并在切账号时自动清理，杜绝外部歌单误撞当前用户自建歌单",
            "搜索歌单、分享链接与用户资产防串扰：修正 collection_3 片段不再被误作 CDN specialid 并解析搜索结果真实 suid/slid，保护用户自定义封面覆盖、本地曲目挂载与磁盘曲目缓存不受外部歌单污染",
            "根治底栏「发现 → 我的」偶发窗口扩散动画：将一级双 Tab 切换彻底从 NavHost 的 saveState/restoreState 竞态中解耦，升级为 120Hz GPU 同平面满屏水平滑轨（MainHomeTabsStage），支持中途平滑反转、独立滚动位置记忆与返回键滑回发现页",
            "NavHost 二级转场对齐、应用清单卸载无残留标签与三端回归测试覆盖：为 NavHost 显式指定 Alignment.TopStart 消除默认居中偏差，显式补齐 hasFragileUserData=false / rollbackDataPolicy=wipe / appCategory=audio 清单声明，并补齐歌单命名空间碰撞、主页面水平滑轨与清单策略三变体单元测试"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、歌单身份命名空间隔离与多源缓存防碰撞",
                points = listOf(
                    "在 Playlist 身份匹配与 resolveEffectiveListId() 中严格区分 collection_1 全局 specialId 与 collection_3 创建者局部 listId，彻底消除不同账号相同局部 listId 引发的误判合并",
                    "重构 collectedPlaylistMetaCache 的 globalCacheKeys() 命名空间隔离策略，并在切换账号时自动清空缓存，修复 fetchPlaylistSongsAll() 遗漏透传 specialIdHint 的缺陷"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、搜索歌单解析、分享链接与用户资产保护",
                points = listOf(
                    "修正 MusicRepoPlaylistApi 与 KugouShareLinkParser 不再将 collection_3 的 parts[3] 误当成 CDN specialid，并在搜索歌单解析链路中提取真实 suid/slid 标识",
                    "隔离外部/搜索歌单与当前用户自建歌单的自定义封面覆盖（PlaylistCoverOverrideRepository）、本地曲目挂载（LocalPlaylistRepository）与磁盘曲目缓存，防止误覆盖与串显示"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、主页面「发现 ↔ 我的」120Hz GPU 水平滑轨重构与转场修复",
                points = listOf(
                    "将「发现 ↔ 我的」同平面双 Tab 从 NavHost 2.7.7 的 popUpTo/saveState/restoreState 路由切换中彻底解耦，改为单一主路由内的 MainHomeTabsStage 120Hz GPU 水平滑轨舞台，彻底根治偶发命中兜底 SizeTransform(clip=true) 导致的「居中窗口向四周扩散填满屏幕」异常（b/550924680）",
                    "采用临界阻尼零过冲弹簧与亚像素收敛精度执行 100% 满屏宽左右滑动、C1 连续微景深缩放与速度联动方向性运动虚化，同步收紧底栏胶囊滑块精度，支持中途快速往返连点平滑反转、SaveableStateHolder 独立滚动位置记忆、系统返回键由「我的」滑回「发现」、平板横屏双栏平铺（DUAL_PANE_HOME）及旧版进程状态恢复兜底，并显式为 NavHost 设置 contentAlignment = Alignment.TopStart",
                    "在 AndroidManifest.xml 中显式声明 hasFragileUserData=\"false\"、rollbackDataPolicy=\"wipe\" 与 appCategory=\"audio\"，与既有 allowBackup=\"false\" 安全策略协同，确保卸载无私有数据存根残留并规范系统音频分类"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.5.2",
        date = "2026-11-30",
        tag = "正式版 · 无缝间奏时间轴与 120Hz 无限动态背景、桌面小组件独立升级及全链路性能/架构优化",
        summary = "全新推出持久化无缝前/间/尾奏歌词时间轴、C1 连续矢量波点与零分配无限动态背景，恢复手机/平板原生 120Hz 满帧率并将车机动态背景升级至 60/30 FPS；桌面小组件升级为独立设置分类、无边框圆润卡片与 Android 12+/15 跨 OEM 深度融合；同步恢复 30 首完整每日推荐与标签精度，并落地覆盖 Compose Strong Skipping、O(1) 曲目索引、全端低功耗与有界 LRU 缓存的全链路性能与模块化治理",
        highlights = listOf(
            "无缝间奏歌词时间轴与无限动态背景引擎：自动探测前奏/句间间奏/尾奏编排进常驻 LyricTimeline（无布局跳动），替换 C1 连续矢量 Canvas 波点消除收尾跳帧；暗夜星尘与流体极光重构为无限不复位 Draw-Phase 零分配引擎，全端覆盖竖屏/独立歌词/横屏与车机座舱",
            "原生 120Hz 满帧率恢复与离页 0 FPS 省电门控：恢复手机/平板动态背景与间奏波点无节流原生 120Hz VSYNC（强化 Android 15+ 帧率请求），保留 24 FPS 省电档及离页/遮挡/息屏 0 FPS 门控；车机端动态背景升级至 60 FPS（高配）/ 30 FPS（均衡）",
            "桌面小组件独立分类、无边框精修与跨 OEM 深度融合：小组件独立升格为一级设置分类并支持长按零打扰直达重配；全规格移除进度条与圆框并迁移至 Android 12+ 系统背景圆角硬件裁切，新增跟随系统主题、4×4 Binder 载荷压缩 79%、Android 15/16 动态预览推送与 6-ROM 实机加固引导",
            "30 首完整每日推荐与全链路性能/功耗/内存治理：对齐桌面端完整 30 首每日推荐并修复曲目标签缓存串染与 Live/纯音乐误判；启用 Compose Strong Skipping、O(N)/O(1) 歌曲索引、全三端 DSP 律动引用计数门控、有界 LRU 内存缓存与在途请求合并，同步完成全工程高内聚模块化重构"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、无缝间奏歌词时间轴、无限动态背景与原生 120Hz / 车机高刷",
                points = listOf(
                    "构建持久化无缝歌词时间轴 LyricTimeline（前奏 >=3s、句间间奏 >=3s、尾奏 >=5s 及纯 LRC 推算），保持原始 LyricData.lines 纯净且支持二分检索；竖屏封面页升级为独立间奏波点行 + 即将开唱预告，全量贯通独立歌词页、横屏播放页与车机座舱",
                    "以 C1 连续矢量 Canvas 绘制 SeamlessInterludeDots 替换旧版笔刷切换，消除波点收尾跳帧；将暗夜星尘与流体极光重构为 Draw-Phase 零分配无限连续动态背景引擎，长时播放零重置跳变",
                    "恢复手机/平板播放页动态背景与间奏波点原生 120Hz VSYNC 满帧渲染（MainActivity 窗口焦点回调与 Android 15+ View.setRequestedFrameRate 加固），同时守住 24 FPS 省电档及离页/遮挡/息屏 0 FPS 零唤醒门控；车机版动态背景刷新率升级至 HIGH 60 FPS / BALANCED 30 FPS"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、桌面小组件独立设置分类、无边框卡片融合与跨 OEM 加固",
                points = listOf(
                    "将「桌面小组件」由外观子项提升为独立一级设置分类（带实时生效数量徽章），新增 BreezeWidgetConfigureActivity（reconfigurable|configuration_optional），首次添加零弹窗打扰，桌面长按小组件即可直达对应尺寸的工坊页面",
                    "全 4 款手机/平板与车机小组件迁移至 Android 12+ @android:id/background 与 system_app_widget_background_radius 硬件圆角裁切，移除各尺寸线性进度条与按钮圆形外框并更新轻量 WebP 预览图",
                    "新增跟随系统主题（FOLLOW_SYSTEM）、API 31+ 精准网格尺寸匹配与 Android 15/16 AppWidgetManager.setWidgetPreview 限频动态预览；收紧后台 Binder IPC 体积（4×4 降低 79%），并基于 ColorOS 16 实机诊断加固跨 OEM 一键添加与 6-ROM 切换手动指引"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、每日推荐 30 首完整对齐与全链路流畅度、功耗及内存优化",
                points = listOf(
                    "移除客户端每日推荐硬屏蔽删除逻辑，对齐桌面端完整 30 首每日推荐并校准 ios/style 回退通道；修复 SongTagMetadataCache 专辑键导致的 contentFlags 串染缺陷，收紧 Live / 纯音乐 / 推断语种误判规则",
                    "启用 Jetpack Compose Strong Skipping 与稳定类型白名单，新增 SongIdentityIndex 将歌曲去重与喜欢查询优化至 O(N)/O(1)，补齐状态切片、热路径正则预编译与 Widget ID 内存缓存（主线程 0 次/秒 Binder IPC）",
                    "全三端变体通过原子引用计数按需门控 DSP 律动遥测，外提 DSP 采样常量、遮挡暂停迷你条动画、复池化着色器并放宽折叠态轮询至 480ms；引入 BoundedLruCache 联动 onTrimMemory 裁剪、合并在途并发请求、复用安全派生网络客户端并完成 38+ 巨型文件模块化治理"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.5.1",
        date = "2026-11-28",
        tag = "正式版 · 独立车机版首发、四规格三风格微风桌面小组件与蓝牙/车载歌词低延迟精修",
        summary = "正式推出面向安卓智能车机的独立构建变体（BreezeMusic-car，独立流光玻璃座舱 UI、四大屏幕形态自适应与五大车机性能治理）；零依赖彻底重构四规格三风格原生微风桌面小组件，上线实时样式工作台、4×4 杂志级唱片台增量滚动歌词与全厂商一键添加适配；同步修复播放页多歌手选择弹窗重复弹出、后台点击小组件返回直退桌面，并将蓝牙耳机/车载歌词延迟校准扩展至 ±5000ms（总上限 ±10000ms）极速精准对齐",
        highlights = listOf(
            "独立车机版（BreezeMusic-car）重磅上线：新增 car 构建变体（独立包名 com.concept.music.car、独立签名 carSign 与 AppRootEntry R8 摇树精简），打造流光玻璃座舱独立 UI，自适应 21:9 超宽带鱼屏 / 16:9 中控横屏 / 比亚迪 DiLink 旋转竖屏 / 1/3 导航分屏，内置三档硬件算力与热降频自适应、2GB 隧道缓存预载、语音点歌、受控点火续播、酷狗/QQ 大屏双扫码与 4×2 车机专属小组件",
            "全新四规格三风格微风桌面小组件与实时工作台：零新增依赖基于原生 RemoteViews + 离屏 Canvas 打造 4×2 经典黑胶卡、4×1 灵动胶囊条、2×2 精致方卡与 4×4 杂志级沉浸唱片台，支持「黑胶封套 / 流光封面 / 水彩叠层」三大微风风格与 WCAG AA 封面动态取色；4×4 唱片台新增 ViewFlipper 增量实时滚动歌词与精准到期后台调度，内置 WebP 静态预览实现零卡顿插件面板，并新增覆盖 ColorOS / 澎湃OS / OriginOS / HarmonyOS 等全厂商一键添加适配器",
            "蓝牙耳机与车载 AVRCP 歌词极速低延迟及大范围校准：将车载 AVRCP 歌词唤醒下限由 260ms 降至 40ms、切行节流改为延迟补发防丢句并响应倍速即时重调度；修复车载互联设置页提前/延后按钮方向反转，将蓝牙与车载歌词校准范围扩展至 -5000ms ~ +5000ms（叠加手动偏移总上限 ±10000ms）并全端提供手动精确毫秒输入弹窗",
            "交互与返回栈稳定性修复：修复播放页点击多歌手歌曲选中单歌手后重复二次弹出选择弹窗的缺陷（直达单歌手页且切歌自动复位）；修复后台点击桌面小组件进入播放页按返回键直退桌面的返回栈异常（singleTask 与根级 BackHandler 协同）"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、独立车机版（BreezeMusic-car）与五大座舱性能治理",
                points = listOf(
                    "新增独立 car 构建变体（包名 com.concept.music.car / 后缀 -car / 独立签名 carSign），与手机版、平板版三端共存零冲突；依托源码集隔离的 AppRootEntry 触发 R8 自动摇树剔除手机/平板不可达页面，大幅精简安装包体积，并严格隔离 ACTION_SEND 分享入口与多余系统权限",
                    "打造全新流光玻璃座舱 UI，支持 21:9 超宽带鱼屏、16:9/16:10 主流横屏、旋转竖屏与 1/3 导航分屏四大形态自适应；集成 64-bit 座舱声学卡、夜间护眼模式、大屏酷狗/QQ 双扫码登录、静默 VIP 自动续期、只读 U 盘/本地无损直播与 4×2 车机专属小组件",
                    "落地五大车机性能治理支柱：冷启动瘦身（跳过悬浮窗/下载/专注舱，VIP 守护错峰 8 秒）、三档硬件与热降频自适应渲染（高配座舱 / 均衡流畅 / 极简省电）、车机调优 Coil 缓存与内存主动清理、2GB 隧道/地库缓存（45s–180s 长缓冲 + 下一首预缓存）及 DSP 律动遥测按需门控",
                    "新增车载语音点歌（MEDIA_PLAY_FROM_SEARCH / onSearch 结构化槽位解析）与受控车辆点火自动续播（CarBootAutoResumeReceiver，毫秒级恢复上次队列与进度），并支持车机版在线更新精准匹配 car 安装包"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、四规格三风格微风桌面小组件、实时滚动歌词与全厂商适配",
                points = listOf(
                    "零外部依赖重构原生 RemoteViews + 离屏 Canvas 渲染管线，保留 4×2 原地无缝升级，全面提供 4×2 经典黑胶卡、4×1 灵动胶囊条、2×2 精致方卡与 4×4 杂志级沉浸唱片台，以及「黑胶封套 / 流光封面 / 水彩叠层」三大微风美学风格；收敛克制圆角（16dp/18dp/20dp）并按真实网格宽高比动态渲染防拉伸畸变，全量保持 WCAG AA 动态取色对比度与 256-bit 内部 IPC 令牌鉴权",
                    "「设置 → 外观与播放样式」上线交互式「桌面小组件工作台」，支持 4 规格/3 风格/主题与透明度实时预览和一键添加；4×4 唱片台升级 ViewFlipper 垂直滚动动效 + partiallyUpdateAppWidget 增量局部刷新，配合精确到期后台歌词调度器与熄屏低功耗节流",
                    "新增全厂商桌面小组件一键添加适配器（覆盖 ColorOS / 澎湃OS / OriginOS / HarmonyOS / MagicOS / One UI / Flyme），内置静态 WebP previewImage 与轻量 previewLayout 实现零卡顿插件面板，采用 ColorOS 零载荷标准通道、Android 14+ FLAG_IMMUTABLE 回调与极简直通兜底策略"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、蓝牙耳机与车载歌词极速校准、多歌手防重复及返回栈修复",
                points = listOf(
                    "深度优化车载蓝牙 AVRCP 歌词推送时序：唤醒下限由 260ms 压低至 40ms，切行节流改为延迟补发而非丢弃，消除偏移快照竞态并在切倍速时即时重调度；修复车载互联设置页提前/延后按钮方向反转，优化活跃蓝牙路由识别与后台桌面歌词偏移恢复",
                    "将蓝牙耳机与车载/仪表盘歌词延迟校准范围统一扩展至 -5000ms ~ +5000ms（叠加手动偏移总上限 ±10000ms），并在蓝牙耳机设置、播放页车载快捷卡与独立车机设置卡同步提供精确毫秒手动输入弹窗与快捷微调档位",
                    "修复播放页多歌手歌曲选中单歌手后重复二次弹出选择弹窗的缺陷（新增 onOpenSingleArtist 直达跳转并在切歌时自动复位弹窗状态）；修复后台点击桌面小组件直达播放页后按返回键直接退回桌面的返回栈问题（MainActivity 升级 singleTask 并提升根级 BackHandler 拦截）"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.5.0",
        date = "2026-11-28",
        tag = "正式版 · 车载互联与 64-bit 座舱声学、本地/云盘音乐中心与零云同步本地歌单、QQ 扫码登录及歌单/日推体验全面升级",
        summary = "面向手机端全新上线车载互联与 64-bit 四模式座舱声学引擎（兼容主流车联投屏、智能导航闪避与蓝牙呼吸歌词），全新推出「本地/云盘」双页音乐中心与零云同步本地歌单体系，新增纯端侧独立 OAuth 网关 QQ 扫码直连登录；同时全面升级歌单 1:1 封面裁剪上传与自动歌曲封面同步、权限管控批量下载及下载队列快捷入口、完整 7 天历史日推与固定锚点弹性日期菜单，并深度加固 Release 模式车载退场与序列化稳定性",
        highlights = listOf(
            "手机端车载互联与 64-bit 座舱声学矩阵：Media3 升级至 MediaLibraryService（UID 校验车联浏览树，兼容 Android Auto / 华为 HiCar / 小米 CarWith / Carlink / CarLife）；新增主驾皇帝位（左声道 2.25ms ITD 微延迟）、全车环绕、车载重低音炮与原车直通 4 大座舱声学模式，配套智能导航平滑闪避、蓝牙 AVRCP 呼吸歌词（与本机通知栏双轨隔离）、方向盘按键零延迟直通、车机白名单与上下车日常音效快照原子自愈（平板变体静默隔离）",
            "「本地/云盘」双页音乐中心与零云同步本地歌单：未登录即可离线扫描播放本地音频，内置零重型依赖流式解析引擎（支持 FLAC / WAV / MP3 / M4A(ALAC/AAC) / OGG / Opus / APE / DSD 及内嵌封面歌词）；支持创建纯本地歌单或将本地曲目挂载至云端自建歌单且严格零云同步，全页面无边框沉浸视觉；「我的」页新增下载队列动态徽章快捷入口",
            "QQ 扫码直接登录与独立安全 OAuth 网关：纯 Kotlin 端侧直连、零后端且零硬编码密钥实现 QQ 二维码登录，采用独立网络客户端、严格域名白名单与逐跳防 SSRF 隔离，会话 Cookie 仅单次内存态流转绝不混带酷狗凭据",
            "歌单封面裁剪/自动同步、批量下载与 7 天历史日推精修：新增 1:1 歌单封面拖动缩放裁剪上传及「恢复默认封面」一键切换，未自定义封面时增删曲目自动同步最新标准歌曲封面（云端与本机双轨守护，已自定义绝不覆盖）；自动清洗曲目音频扩展名、对齐云端默认排序与紧凑弹性排序菜单、支持权限管控批量多音质下载；每日推荐补齐真实 7 天历史探测与 0px 位移固定锚点弹性日期菜单，同时修复横屏退回竖屏标题跑马灯停滞及 Release 退出车载崩溃问题"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、手机端车载互联、64-bit 座舱声学与导航闪避",
                points = listOf(
                    "PlaybackService 升级至 Media3 MediaLibraryService，内置 UID 校验车联媒体浏览树（支持 Android Auto、HiCar、CarWith、Carlink、CarLife 及纯本地歌单浏览）；双轨蓝牙识别配合首次连接一键白名单确认、默认关闭上车自动续播与上下车日常音效快照原子自愈还原",
                    "64-bit 母带引擎新增四大座舱声学模式：主驾皇帝位（2.25ms 左声道 ITD 微延迟 + 右侧声压补偿 + 仪表台声像抬升 + 胎噪低频补偿）、全车均衡环绕、车载重低音炮、原车音响直通；配套非对称导航平滑闪避包络 + 1.85kHz 谱闪避、AVRCP 去鸣谢呼吸歌词与本机通知栏双轨隔离、方向盘按键 0ms 直通及手机专属「车载互联」设置页与播放页快捷胶囊",
                    "根治 Release 模式下 R8 泛型擦除引发的退出车载崩溃及播放器监听事件转发缺陷：在 proguard-rules.pro 保留车载互联与本地歌单持久化模型并增强类型安全清洗；改用全量显式 Player.Listener 转发彻底杜绝播放态与进度条同步断链，优化临时退出车载会话不破坏白名单、投屏多连接引用计数、原车直通恢复与焦点自动还原"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、「本地/云盘」双页音乐中心与零云同步本地歌单",
                points = listOf(
                    "新增无边框「本地/云盘」双页中心（支持自选默认进入页与未登录离线使用），支持系统 SAF 音乐目录与独立歌词目录导入；自研零重型依赖流式本地音频解析引擎，精准识别 FLAC / WAV / MP3（含 GB18030 防乱码）/ M4A(ALAC/AAC) / OGG / Opus / APE / DSD 的 Hi-Res / 无损 / 有损物理层级、采样率、位深、内嵌封面与内嵌歌词",
                    "新增 LocalPlaylistRepository 独立持久化仓库，支持纯本地歌单完整增删改排及将本地音频挂载至现有云端自建歌单自动无损合并展示，严格保持零云端上传与清除缓存不丢失；本地曲目列表支持条件多选建单",
                    "「我的」页搜索按钮旁新增带动画状态的下载队列快捷徽章直达独立下载管理页；修复横屏退出后竖屏长歌名跑马灯停滞，限定一级 Tab 运动虚化范围并修复首项标签左边缘裁切，为二级下钻视图补齐空间感切换动效"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、QQ 扫码直接登录与独立 OAuth 安全网关",
                points = listOf(
                    "新增纯端侧 DirectQqQrAuthGateway 实现酷狗概念版 QQ 二维码扫码生成、状态轮询与安全换票登录，零后端、零硬编码密钥",
                    "使用独立 OkHttpClient 与 *.kugou.com 主通道严格物理隔离，强制限定 QQ OAuth HTTPS 白名单域名、禁用自动跳转并逐跳防 SSRF，单次扫码内存态流转 Cookie 绝不落盘"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "四、自建歌单体验全面升级与 7 天真实历史日推精修",
                points = listOf(
                    "新增沉浸式 1:1 歌单封面拖动缩放裁剪弹窗（双指 1x–4x 缩放、三分构图线、EXIF 自动校正与防解压炸弹）支持云端上传与本机兜底覆盖；未自定义封面时，新增/批量导入/移出歌曲及预热自动将最新标准歌曲封面同步至云端与本机，已自定义封面严格保护并提供预览页一键「恢复默认封面」；添加到歌单弹窗实时同步最新封面",
                    "自动剥离歌曲名中的常见音频文件扩展名（不误伤正常英文句点）；对齐云端默认排序与 6 种排序模式，收窄并统一歌单与本地音乐的弹性排序/音质悬浮窗；接入受权限中心严格管控的单曲/批量多音质去重下载",
                    "优化历史每日推荐日期解析（逆序匹配独立 8 位日期防哈希误截断）与近 6 天缺失日期并发真实曲目探测（结合近 10 天本地快照与跨零点刷新，绝不伪造空日期），右上角升级为 0px 位移固定锚点胶囊 + 弹性展开 7 天日期菜单"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.4.2",
        date = "2026-11-26",
        tag = "正式版 · 端云混合个性化推荐引擎、黑胶封套 FM 卡片翻新与服务级精准听歌统计",
        summary = "全面重构「猜你喜欢」为端云混合长期个性化推荐系统并打通酷狗官方语种/曲风/黑名单双向同步，全新上线无边框「推荐偏好」统一设置页，将发现页猜你喜欢卡片翻新为圆角封套 + 半露黑胶唱片精致布局，同时将微风本机听歌统计重构为独立服务级会话状态机，彻底根治 v1.4.1 因 CSCC 心跳导致的重复计次并提供无损历史去重迁移",
        highlights = listOf(
            "端云混合「猜你喜欢」个性化推荐引擎：支持官方 song_lang 语种/内容与 style 曲风偏好双向同步、45 天半衰期长期听歌画像、仅限 FM 队列的 <15s 秒切降权与 4 时段轻度精排；严格落实三模式舒适区梯度（熟悉 / 平衡 / 尝鲜），权重为 0 的屏蔽项与黑名单在三模式及「今日每日推荐」100% 硬过滤，尝鲜对降权语种开放 1~2 首受控破圈探针并随连续秒切自动收紧",
            "发现页「猜你喜欢」卡片黑胶封套翻新：迁移桌面端圆角封面 + 向右半露 45% 黑胶唱片视觉与 9.5s/圈连续零跳变旋转及 480ms 物理收放换碟动效；三模式切换重做为极简微点胶囊（移除小刷新图标），整体精简舒展且底部不喜欢轻提示保持零高度跳动",
            "设置中心新增无边框「推荐偏好」统一管理页：同时适配手机二级页与平板 Master-Detail 分栏，一站式管理推荐模式、官方 10 项语种/内容 4 档强度（内置官方防呆校验）、15 项曲风标签、本地听歌画像与「重置本地隐式权重」及云端屏蔽名单一键恢复",
            "微风本机听歌统计服务级会话状态机重构与无损去重迁移：新建独立于 UI 与 CSCC 60s 心跳的 ListenSessionTracker，采用行业标准 min(曲长 × 50%, 4 分钟) 有效收听门槛与严格「一播一会话」防重（拖动进度条/暂停/切音质/前后台切换均不重复计次），并自动对 v1.4.1 历史重复计次执行 v1 -> v2 无损去重迁移"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、端云混合「猜你喜欢」推荐引擎与真实反馈闭环",
                points = listOf(
                    "新增结构化推荐偏好仓库、批量曲目语种/形态元数据磁盘缓存与账号隔离的长期听歌画像仓库（45 天时间半衰期衰减、4 时段封顶 ±0.10 精排），支持冷启动 0ms 磁盘恢复与官方 song_lang / style / 黑名单双向云端同步，并修复追加屏蔽歌手时覆盖旧列表的缺陷",
                    "重构多路召回与模式感知分桶精排：熟悉模式强化 30%~40% 久违熟歌与常听歌手遗珠，平衡模式兼顾稳态精准，尝鲜模式避开常听歌手并禁止单批歌手重复、仅对手动降权语种（1~49）开放上限 1~2 首受控探针且连续秒切按指数自动收敛至 0",
                    "统一硬屏蔽与真实云端上报闭环：权重为 0 的语种/内容形态（DJ / 翻唱 / 现场 / AI）与歌曲/歌手黑名单在三种模式及「今日每日推荐」100% 硬屏蔽（不改写历史日推快照）；打通真实播放时长/完播标志与红心收藏反馈上报，FM 队列剩余 ≤3 首自动无缝续杯"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、发现页黑胶封套卡片翻新与「推荐偏好」设置页",
                points = listOf(
                    "发现页「猜你喜欢」卡片迁移桌面端圆角封套 + 半露黑胶唱片舞台组件，支持细密压纹沟槽与对角丝绸高光、播放连续旋转/暂停驻留及 480ms 物理收放换碟动效",
                    "重构卡片信息层次与黄金舒展间距：三模式快捷切换改为极简色点 + 3 枚动态微点胶囊（彻底移除循环小图标），保留零高度跳动的底部不喜欢/拉黑撤销浮层",
                    "设置中心新增无边框「推荐偏好」分类（兼容手机二级页与平板左右分栏），提供推荐模式联动、官方 10 项语种/内容 4 档强度调节与互斥校验、15 项偏好曲风、本地听歌画像概览及「重置本地隐式权重」确认弹窗、云端黑名单歌曲/歌手一键恢复"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、本机听歌统计服务级会话状态机重构与历史无损去重",
                points = listOf(
                    "新建服务级 ListenSessionTracker 状态机，彻底剥离 UI 层与酷狗 CSCC 60s 心跳耦合；常规曲目有效收听达 min(曲长 × 50%, 4 分钟)、短曲达 80% 或自然播完即即时计 1 次，并持续在暂停/切歌/播完/销毁时精准回补真实听歌耗时",
                    "严格落实「一播一会话」防重规则：拖动进度条、暂停恢复、缓冲、切音质、切伴奏、解码重试、前后台切换与页面重建均延续同一会话绝不重复计次，仅切曲、单曲循环自然进入下一遍、列表重播或切号时开启新会话",
                    "内置本地统计 v1 -> v2 一次性无损去重迁移机制，自动识别并合并 v1.4.1 因 CSCC 60s 切段产生的同次播放重复事件，完整守护真实听歌次数与排行准确度"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.4.1",
        date = "2026-11-25",
        tag = "正式版 · 视觉动效精修、云盘无上限校准、本机听歌排行重做与歌词搜歌升级",
        summary = "全面回应 v1.4.0 实测反馈：重做「我的」页 5 枚无边框柔光实心图标与「听歌排行」微风本机统计体系，升级音乐云盘至无上限流式极速加载并精准校准音频格式与码率，重构「猜你喜欢」单按钮三模式循环配色，将自建歌单拖拽排序升级至播放队列同款弹簧手感并统一全软件清单图标多选与批量操作栏，删除独立歌词结果页并升级主搜索歌词搜歌融合引擎，同时全应用分类切换动画统一为纯水平方向并精简移除冗余实验入口",
        highlights = listOf(
            "「我的」页图标重做、全站纯水平切换动效与精简聚焦：无边框重做 VIP 皇冠 / 我喜欢 / 最近播放 / 音乐云盘 / 听歌排行 5 枚实心几何图标；全应用分类切换动画统一改为利落的纯水平方向滑动；移除体验不佳的歌手动态、跨设备续播卡片、歌曲更多版本与推荐偏好屏蔽等冗余实验入口",
            "音乐云盘无上限极速加载与音频信息校准：打破 50 首上限实现无上限流式全量同步、按账号本地缓存秒开与 120fps 顺滑滚屏；校准酷狗云盘品质枚举，根治 FLAC 4kbps / MP3 3kbps、320k 误标「标准」及歌名歌手反转问题；移除音质筛选仅保留「最新上传 / 文件大小」，并清理全软件「播放全部」的数量后缀",
            "微风本机听歌排行彻底重做：改为微风本机独立听歌统计（有效播放满 15 秒或短曲播完计 1 次，支持单曲循环逐次累加、跨音质去重及周/月/总榜聚合，并预留跨设备字段）；全新设计暖琥珀成就画报头、Top 3 错落领奖台与开放式列表",
            "自建歌单队列级平滑排序、管理弹窗去留白与高效多选：删除自定义排序重复横条提示，拖拽排序全面对标播放队列弹簧让位与边缘自动滚屏；修复「歌单管理」抽屉底部留白；支持长按歌曲直接震动进多选、全软件统一使用清单图标，并新增底部常驻悬浮操作栏（播放 / 下一首 / 加歌单 / 自建歌单批量移出）",
            "发现页日推历史真实修复、猜你喜欢重构与歌词搜歌融合升级：每日推荐移除重复日期横条并修复真实历史协议（结合近 7 天真实本地快照）；猜你喜欢删除冗余队列按钮、点击卡片直达队列并将三模式合一循环配色（平衡薄荷绿 / 熟悉暖琥珀 / 尝鲜鸢尾紫蓝）；移除独立歌词 Tab，主搜索接入多引擎歌词融合并在综合/单曲页高亮真实唱词正文"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、发现页精修与主搜索歌词搜歌融合升级",
                points = listOf(
                    "每日推荐删除列表内重复历史横条、仅保留右上角历史按钮，修复真实 history_name 与 8 位紧凑日期协议并接入近 7 天真实日推快照归档，不再伪造空日期",
                    "「猜你喜欢」卡片优化排版间距、删除右下角无用队列按钮（点击卡片直接弹出队列），将「平衡 / 熟悉 / 尝鲜」合为右上角单按钮循环切换并配三套专属渐变配色（保留平衡原薄荷绿）",
                    "删除独立「歌词」搜索结果页，基于概念版混合搜索与歌词引擎重构主搜索歌词搜歌融合与原唱重排，自动剥离词/曲/制作人头部行并在综合/单曲页精准高亮匹配唱词正文"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、音乐云盘无上限极速化与微风本机听歌排行重做",
                points = listOf(
                    "音乐云盘取消 50 首上限改为流式全量拉取，接入本地缓存秒开、后台异步补封面与 120fps 滑动优化；依据酷狗云盘品质枚举根治 FLAC 4kbps / MP3 3kbps 及 320k 误标「标准」等问题，精简顶部筛选为「最新上传 / 文件大小」并全局去掉「播放全部」数量显示",
                    "「听歌排行」改为微风本机独立听歌统计（无需登录即可记录与查看，播放满 15 秒或短曲完整播完计 1 次，支持单曲循环累加与一键清空，并预留跨设备同步扩展字段），视觉重构为暖琥珀成就画报 + Top 3 领奖台 + 开放式列表"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、自建歌单队列级拖拽排序、弹窗去留白与全局多选重构",
                points = listOf(
                    "自建歌单自定义排序删除中间重复横条提示，拖拽手势升级至播放队列同款独立弹簧平滑让位、浮起缩放阴影、实时序号预览与边缘自动滚屏，歌单管理抽屉自适应包裹高度根治底部大片留白",
                    "全应用统一以清单图标替代文字「多选」，支持长按任意歌曲震动直入多选模式；底部常驻悬浮批量操作栏支持一键播放、下一首播放、收藏到歌单与自建歌单单请求批量移出"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "四、视觉图标重做、全站水平动效、登录态防误杀与冗余入口清理",
                points = listOf(
                    "彻底修复升级或重新登录后短时间内被异常注销的问题：修正 MusicRepository.auth 刷新重试时传递最新 Token，仅当权威登录刷新接口自身报 20010 时才判定会话失效（杜绝边缘微服务误杀全局登录态），补充 15 秒并发刷新冷却保护并严格对齐黑名单/偏好小写 RSA 协议",
                    "无边框彻底重做「我的」页 5 枚功能图标（VIP 皇冠 / 我喜欢 / 最近播放 / 音乐云盘 / 听歌排行）；全应用分类切换动画统一去除斜角缩放改为纯水平方向平移淡入淡出",
                    "移除歌手动态、跨设备续播卡片、歌曲更多版本与推荐偏好屏蔽等冗余实验入口，增强账号管理全平台在线设备图标识别及歌单/专辑评论即时树状同步"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.4.0",
        date = "2026-11-23",
        tag = "正式版 · 跨设备续播接力、云盘/排行/歌词搜歌等 10 项生态扩展与深度稳定性重构",
        summary = "新增跨设备「继续播放」接力与登录设备管理、个人音乐云盘、听歌排行、歌词搜歌、歌曲更多版本原位切播、歌单云端编辑与拖拽排序、历史日推、关注歌手新歌动态、歌单/专辑评论及听歌偏好/内容屏蔽 10 项核心生态功能；同步根治横屏歌词对齐及 18+ 项播放/DSP/缓存/并发深度隐患，并统一手机与平板全量自适应浮层交互",
        highlights = listOf(
            "跨设备「继续播放」与设备管理：发现页智能感知 PC / 手机 / 平板 / 车载 / TV 端活跃队列并支持一键无缝接力与推送当前播放至云端；账号管理页支持查看在线登录设备与安全远程下线",
            "个人音乐云盘、听歌排行与曲库扩展：「我的」页重构为紧凑 2×2 快捷宫格（我喜欢 / 最近播放 / 音乐云盘 / 听歌排行）；云盘支持容量统计、分页加载与无损直播；听歌排行支持近一周/累计总榜双榜及平板双栏展示",
            "歌词搜歌、更多版本原位切播与歌单云端排序：搜索页新增「歌词」可滚动分类与关键词高亮；「更多版本」新增当前版本基准对比并采用原位替换/切播（保留用户原有歌单队列）；自建歌单支持云端编辑元信息及长按拖拽调整歌单/曲目顺序",
            "历史日推、关注新歌、歌单/专辑评论与偏好屏蔽：每日推荐支持回溯历史日期，关注页新增新歌/新专辑动态；开放歌单/专辑评论浏览与发删；发现页 FM 卡片与设置中心接入推荐偏好模式与歌曲/歌手实时黑名单过滤（FM 负反馈支持 4.5s 撤销）",
            "核心播放/DSP/缓存并发与横屏歌词全面根修：修复横屏播放页居左/居中/居右歌词对齐偏移、Media3 缓存淘汰锁序与单次多片回收、睡眠定时「播完本首停」前台竞态双消费、等响度补偿 BAND_PASS 染色泄漏、白噪音/专注舱焦点冲突以及全量扩展接口 20010 自动续期鉴权"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、跨设备「继续播放」接力与在线设备管理",
                points = listOf(
                    "发现页顶栏与首页横幅智能感知 PC / 平板 / 手机 / 车载 / TV 端最新播放队列，支持按设备分桶查看、单曲「下一首」插播、一键续播以及主动将本机当前曲目同步到云端供其他设备接力",
                    "账号管理页接入酷狗在线登录设备清单，支持刷新查看活跃终端并一键踢出异常或旧设备登录态"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、个人音乐云盘、听歌排行、历史日推与关注动态",
                points = listOf(
                    "「我的」页顶栏重构为紧凑 2×2 快捷宫格，新增个人音乐云盘（空间进度条、分页加载、无损直播与删除）与云端听歌排行（近一周 / 累计总榜、播放次数角标与平板双栏适配）",
                    "每日推荐支持下拉回溯历史日期歌单；关注列表新增「已关注歌手新歌/新专辑动态」卡片流，精准保留专辑标记与同专辑多首单曲"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、歌词搜歌、更多版本原位切播、歌单云端管理与资源评论",
                points = listOf(
                    "搜索结果页升级为横向可滚 6 分类导航并新增「歌词」搜歌，支持匹配词句高亮、平板双栏与返回顶部；「更多版本 (Live/翻唱/伴奏)」新增当前版本基准对比卡，切播仅在当前播放队列原位替换而不清空用户歌单队列",
                    "歌单详情顶栏精简收拢至统一管理抽屉，支持自建歌单名称/简介云端编辑、长按拖拽重排歌单与曲目云端顺序（含无障碍上下微调与未保存退出确认），并开放歌单/专辑云端评论浏览、发布与删除自己评论",
                    "在发现页私人 FM 卡片与设置中心提供「推荐偏好与内容屏蔽」入口，支持推荐模式切换、歌曲/歌手双黑名单实时过滤（FM 负反馈支持 4.5 秒底部撤销，屏蔽当前播放曲目自动切下一首）"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "四、横屏歌词对齐、播放/DSP/缓存深度修复与平板适配统一",
                points = listOf(
                    "修复手机与平板横屏播放页歌词左/中/右对齐计算偏移、右侧快捷栏避让与 API < 31 模糊阴影前景色显示问题",
                    "根治 Media3 缓存淘汰锁序死锁与单次仅删 1 片缺陷、睡眠定时「播完本首停」前台竞态双消费、蝰蛇关闭时等响度补偿 BAND_PASS 频段染色泄漏、白噪音切入音乐误停与心流专注舱标志泄漏等 18+ 项稳定性隐患",
                    "统一全应用手机/平板自适应浮层容器并提升至根宿主渲染（消除平板双栏半屏裁切与底栏遮挡），全量扩展协议接入自动续期鉴权与严格成功判定"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.3.6",
        date = "2026-11-22",
        tag = "正式版 · 账号加密升级与登录隐私保护",
        summary = "升级本地账号数据硬件加密存储，新增登录与验证界面防截屏及防遮挡点击保护，并优化在线更新与问题反馈体验",
        highlights = listOf(
            "本地账号加密升级：升级为 256 位系统硬件加密存储，旧版本覆盖升级自动迁移不掉登录态，多账号相互隔离",
            "登录与验证隐私保护：登录页与安全验证弹窗新增防截屏、防录屏与防悬浮窗遮挡点击保护",
            "更新与反馈体验优化：优化在线检查更新与问题反馈体验，并精简无用组件"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、本地账号数据加密升级",
                points = listOf(
                    "账号登录凭据升级为 256 位系统硬件级加密存储，旧版本无缝迁移不掉登录态",
                    "多账号凭据独立隔离，单个账号数据异常时不影响其他已登录账号"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、登录与验证界面隐私保护",
                points = listOf(
                    "登录页与安全验证弹窗启用防截屏、防录屏与后台预览隐藏保护",
                    "开启防悬浮窗遮挡点击防护，避免异常悬浮层干扰账号操作"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、更新与体验优化",
                points = listOf(
                    "优化在线版本检查与问题反馈体验，手机版支持从旧版本直接覆盖升级",
                    "精简无用组件并提升日常运行稳定性"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.3.5",
        date = "2026-11-09",
        tag = "正式版 · 全链路安全防护升级、网络传输加密与播放稳定性优化",
        summary = "全面升级应用网络通信与本地存储安全防护，强化在线音频流、封面加载与版本检查通道的稳定性与安全性，并优化无损音频标签流式写入与整体运行流畅度",
        highlights = listOf(
            "网络通信与账号安全加固：升级登录鉴权与核心接口的全链路 HTTPS 加密传输策略，增强网络异常环境下的连接安全性与稳定性",
            "在线流媒体与分享解析防护：优化在线音频回源、高清封面加载与分享链接解析校验机制，提升复杂网络环境下的容错表现",
            "版本更新与组件交互安全：强化在线更新多源校验机制，优化登录、安全验证弹窗与桌面小组件的交互安全性",
            "音频标签流式写入与性能优化：优化大体积 Hi-Res 无损音频元数据内嵌的内存占用，启用正式版代码与资源精简，减小安装包体积并提升运行流畅度"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、网络传输与账号安全加固",
                points = listOf(
                    "升级登录、用户信息及核心业务接口的 HTTPS 加密传输与证书校验策略，保障账号凭据安全",
                    "优化网络请求异常重试与安全连接池复用机制，提升弱网环境下的接口响应稳定性"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、流媒体播放与分享链接校验优化",
                points = listOf(
                    "升级 ExoPlayer 在线音频回源与高清封面加载的安全连接策略，兼顾边听边存缓存命中率与回源安全性",
                    "完善酷狗分享口令与短链解析校验逻辑，提升外部链接识别的准确性与可靠性"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、更新通道与系统组件交互优化",
                points = listOf(
                    "强化设置页版本检查的多源校验与官方发布地址校验机制，保障版本升级可靠",
                    "优化登录页、安全验证弹窗及桌面小组件控制指令的交互防护与页面导航稳定性"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "四、无损音频流式内嵌与包体精简",
                points = listOf(
                    "重构 FLAC / MP3 音频标签与封面内嵌为流式读写架构，大幅降低大体积 Hi-Res 音频处理时的内存峰值",
                    "启用正式版代码优化与冗余资源精简，进一步降低安装包体积并提升冷启动与日常操作流畅度"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.3.4",
        date = "2026-11-07",
        tag = "正式版 · VIP 无感一键/每日自动领取、新歌速递四大精准语种与吸顶时间轴、全板块错峰静默预加载",
        summary = "深度对齐 MakcRe/KuGouMusicApi 升级 VIP 一键无感领取与每日打开 App 稳定自动领取（内置 generate_simulate 贝塞尔行为指纹 sid/edt 静默过检与伪造 dfid 自愈清理）；新歌速递移除「全部」Tag 保留四大语种分类，补齐日本新歌榜/公信榜音源与语种严审确保日韩分类稳定包含近一周日语新歌，并新增滑动日期栏 stickyHeader 吸顶停留；发现页与我的页全板块接入启动错峰单并发静默预加载；日推更新时间标识调整为每日 0:00 更新",
        highlights = listOf(
            "VIP 一键无感领取与每日自动领取修复：深度对齐 MakcRe/KuGouMusicApi (youth_day_vip / youth_day_vip_upgrade / register_dev / sidedt / generate_simulate)，纯端侧实现三阶贝塞尔轨迹行为指纹 (sid / edt) 加密生成与 20028 挑战后台静默过检，自动清理旧版伪造 2... dfid 并对齐官方设备注册协议，点击即可无感领取；修复启动时账号状态流转与前台/守护双保险触发机制，开启自动领取后每日打开 App 稳定自动完成领取与 SVIP 升级，且绝不调用 listen_song 污染听歌时长",
            "新歌速递四大精准语种分类与日语新歌补齐：移除冗余的「全部 (TODAY)」Tag，保留「华语 / 欧美 / 日韩 / 粤语」四大精准分类；日韩分类同时拉取官方日韩新歌容器(21610)、日本新歌榜(31312)、韩国新歌榜(31311)、日本公信榜(4673)与韩国Melon榜(38623)并交错混排，结合 /kmr/v2/albums 官方 language 字段与近 7 日发行时间双重核验，彻底解决日韩分类缺少日语新歌及跨语种混入问题",
            "新歌速递日期栏滑动吸顶停留 (Sticky Header)：新歌速递全屏页时间轴日期分组头升级为 LazyColumn stickyHeader 吸顶停留并配备主题融合背景遮罩，上下滑动浏览时当前日期栏暂时固定于顶部，滑至下一日期分组时自动被新日期平滑顶替，随时清晰掌握当前浏览曲目的发行日期",
            "全板块启动错峰静默预加载与日推 0:00 更新标识：在首屏核心内容渲染就绪后，后台基于 Dispatchers.IO 单并发 + 180ms 帧间呼吸间隔依次静默预加载新歌速递其余语种 Tag、全部巅峰排行榜实时曲目与卡片前三预览、全部精选场景电台漫游曲目及「我的」页关注歌手/已购资产/云端最近播放/前排歌单曲目，兼顾全板块实时刷新与 120fps 满帧流畅度；每日推荐更新时间文案统一调整为「每日 0:00 更新」"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、VIP 权益中心：无感一键领取与每日打开稳定自动领取",
                points = listOf(
                    "1:1 移植 MakcRe/KuGouMusicApi/util/generate_simulate.js 行为指纹算法（贝塞尔触控轨迹编码 + AES-128-CBC edt + RSA-OAEP-SHA256 sid），并在遇到 20028 风控校验时通过 /verifyservice/v3/get_verify_info 与 /v4/verify_user_info 静默完成验证并重试，告别手动验证弹窗",
                    "SessionStore 自动检测并清理历史版本本地合成的伪造 dfid，未注册前严格使用 '-' 并对齐 /risk/v2/r_register_dev (platid=1)；修复 AccountRepository.restore 状态流转与 LibraryViewModel.refreshAccount / VipGuardianManager 启动双保险协同，确保开启自动领取后每日打开 App 稳定自动领取"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、新歌速递：四大精准语种分类与日语新歌音源补齐",
                points = listOf(
                    "移除冗余的「全部 (TODAY)」Tag，保留华语、欧美、日韩、粤语四大分类；日韩分类聚合 21610、日本新歌榜(31312)、韩国新歌榜(31311)、日本公信榜(4673)等交错混排",
                    "结合 /kmr/v2/albums 官方专辑 language 元数据、曲目语种字段与近 7 日发行时间双重核验，彻底解决日韩分类缺少日语新歌与跨语种混入问题"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、新歌速递日期栏滑动吸顶停留与日推更新时间标识",
                points = listOf(
                    "NewSongExpressScreen 日期分组栏升级为 LazyColumn stickyHeader 吸顶设计，配备主题自适应遮罩背景，滑动浏览时当前日期栏暂留顶部直至滑至下一日期平滑替换",
                    "DailyRecommendScreen 每日推荐更新时间文案由「每日 6:00 更新」统一调整为「每日 0:00 更新」"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "四、全板块启动错峰静默预加载架构（零性能损耗）",
                points = listOf(
                    "HomeViewModel 新增 scheduleStaggeredSilentPreload，在首屏渲染完成后以单并发串行队列依次静默刷新新歌速递其余语种、全部排行榜曲目与卡片预览、全部场景电台曲目与封面",
                    "LibraryViewModel 新增 scheduleStaggeredLibrarySilentPreload，错峰静默同步听歌等级、关注歌手、已购单曲/专辑、云端最近播放及前排自建/收藏歌单曲目"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.3.3",
        date = "2026-11-04",
        tag = "正式版 · 酷狗双端双向分享与解析、实时热搜榜、权限管理与界面体验精修",
        summary = "新增官方酷狗音乐与酷狗概念版双向唤醒分享与内向链接解析（支持单曲立即播放/下一首播放与外部歌单预览/一键全量导入）；默认选中「酷狗音乐」唤醒版本并采用无边框色块高亮；新增「剪贴板读取与写入」权限独立开关并优化权限卡片平滑展开收起动效；搜索页接入官方实时热搜榜；移除「我的」页冗余「默认收藏」歌单并精修心流舱高度与分享弹窗层级",
        highlights = listOf(
            "酷狗双端双向唤醒分享体系（默认「酷狗音乐」）：支持分享单曲与歌单时唤醒对方手机上的官方「酷狗音乐」(cmd=212/302, CKEY=CK1350585625598) 与「酷狗概念版」(cmd=103301/103302, CKEY=CK1486481175239)；单曲分享通过 m3ws.kugou.com 校准标准版 128k MP3 hash，歌单分享生成官方 SSR 网页直链 (m.kugou.com/plist/list/{specialid}/?global_collection_id=...)，确保微信/QQ 内置浏览器正常加载预览并精准跳转播放；唤醒版本默认选中首项「酷狗音乐」并采用无边框柔和色块高亮",
            "内向酷狗分享链接智能解析与外部歌单全量导入：内置 KugouShareLinkParser 零网络离线解码引擎（支持 Base36 混淆 gcid_xxx 还原为 collection_3_userid_listid_0、e_album_audio_id 离线还原为数字 album_audio_id、短链重定向追踪与 window.\$output / phpParam 网页抓取）；解析官方酷狗音乐单曲分享时优先提取 album_img 高清专辑封面而非歌手头像；识别到分享歌单支持直接打开完整曲目列表或一键将全部歌曲批量导入为自建歌单",
            "剪贴板权限透明管控与权限卡片丝滑展开动效：在「设置 -> 权限管理」新增第 9 项「剪贴板读取与写入」独立开关，复制分享口令与前台剪贴板分享链接自动识别严格受该开关管控；重构权限管理卡片展开/收起过渡为 ConceptMotion.spatialPageSpring 物理弹簧与 FastOutSlowInEasing 渐变，消除文字重排跳变",
            "搜索页接入官方实时热搜榜与「我的」页/心流舱细节打磨：搜索页移除写死的静态热门歌手列表，接入酷狗官方实时热搜接口（/v3/search/hot 聚合网关回退）展示 Top 12 实时热搜单曲/词条；「我的」页自建歌单过滤冗余的「默认收藏」歌单（与顶部「我喜欢的音乐」英雄卡片去重）；微调心流舱竖屏抽屉间距使其刚好完整展示「心流专注定时」而无需滚动，并提升歌单分享弹窗 Z 轴层级（zIndex = 94f）使其浮于底部迷你播放条之上"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、酷狗音乐 / 酷狗概念版双向唤醒分享与弹窗精简",
                points = listOf(
                    "单曲「更多」菜单右上角与竖屏播放页顶栏右上角、歌单详情页顶栏提供分享入口；分享弹窗顶部唤醒版本顺序调整为「酷狗音乐（默认） / 酷狗概念版 / 概念版 + 标准版」，选中态采用无边框纯色块填充高亮，并移除弹窗内冗余的分享海报与本机直接唤起按钮",
                    "对齐官方酷狗双端 URL Scheme 与 H5 唤醒协议，彻底剔除易被系统误识别为其他应用的应用宝域名与固定 qq_client 渠道后缀，通过 m3ws.kugou.com/api/v1/song/get_song_info_v2 校准标准版 MP3 hash，并使用 m.kugou.com/plist/list/{specialid} 保障微信/QQ 歌单预览与唤醒直达"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、内向分享链接零网络解码、专辑封面优选与歌单一键导入",
                points = listOf(
                    "支持应用切回前台剪贴板自动识别与系统分享菜单（ACTION_SEND）传入酷狗音乐/概念版分享口令，内置 KugouShareLinkParser 实现 gcid_xxx 与 e_album_audio_id 零网络离线解码，并修复标准版单曲分享优先读取 album_img 专辑封面而非 singerimg 歌手头像",
                    "修复内向解析歌单详情页曲目加载与「导入到自建歌单」功能，通过 specialId / globalCollectionId 预拉取完整曲目并借助 /v5/playlist_song/add 一次性批量写入新建云端歌单"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、剪贴板读写权限同步与权限卡片平滑展开动效",
                points = listOf(
                    "AppPermissionManager 新增 CLIPBOARD_ACCESS（剪贴板读取与写入）权限项并同步至「设置 -> 权限管理」，复制分享口令与切回前台自动识别分享链接均严格遵循该开关",
                    "重构权限管理卡片展开/收起过渡为 ConceptMotion.spatialPageSpring 物理弹簧与 FastOutSlowInEasing 渐变，消除文字重排跳变"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "四、官方实时热搜榜接入、「默认收藏」去重与心流舱精修",
                points = listOf(
                    "SearchViewModel 移除写死的静态歌手列表，接入 getHotSearchKeywords() 动态拉取酷狗官方实时热搜榜 Top 12 词条",
                    "LibraryViewModel 自动过滤自建歌单中冗余的「默认收藏」（与顶部「我喜欢的音乐」英雄卡片去重）；FocusPodBottomSheet 微调间距使竖屏一屏完整呈现心流专注定时面板"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.3.2",
        date = "2026-11-01",
        tag = "正式版 · 我的页歌单与切换动效打磨、全量更新日志归档与极速检查更新",
        summary = "移除「我的」页收藏歌单列表项与网格项冗余的「已收藏」按钮；将「我的」页分类标题切换与歌单详情页排序切换时下方内容的动画效果统一对齐「新歌速递」独立页和「搜索结果页」（「我的」页保留左右横滑切换分类，歌单页排序标题仅点击切换无左右横滑）；根除更新日志覆写旧版本的缺陷并补齐 v1.0.0 ~ v1.3.2 全量 8 个历史版本记录；重构检查更新为多通道并发竞速且仅精简展示新版本号",
        highlights = listOf(
            "「我的」页收藏歌单列表逻辑精简：移除「我的 -> 收藏」歌单列表项与网格项右侧多余的「已收藏」按钮（该分类下均为已收藏歌单，无需重复展示状态按钮），统一采用简洁右侧导航箭头，歌单收藏与取消收藏统一收敛于歌单独立详情页内",
            "分类与排序标题切换内容动效全站统一：将「我的」页（自建 / 收藏 / 关注 / 已购）切换标题时下方内容的过渡动画统一为「新歌速递」独立页面与「搜索结果页」同款弹性滑移 + 动态虚化效果，并保留左右横滑手势切换分类；将歌单详情页内排序标题（默认顺序 / 歌名 A-Z / 歌手名 / 时长最长）切换时下方曲目列表的过渡动画统一为同款动效，同时移除排序栏的左右滑动切换手势",
            "更新日志全量归档与防替换机制修复：根除首项绑定 BuildConfig.VERSION_NAME 及 ChangelogSubPageContent 强制覆写 index 0 导致旧版本（如 v1.3.0）被替换消失的缺陷；全量固化 v1.0.0、v1.0.1、v1.0.2、v1.1.0、v1.2.0、v1.3.0、v1.3.1、v1.3.2 共 8 个版本的完整日志，新增 resolveChangelogHistory 增量归档保障并修复日志卡片长标签挤压日期问题",
            "在线检查更新多通道并发竞速与极简展示：将检查更新由 12 端点串行轮询重构为 supervisorScope + Channel 多源并发竞速（并行探测 GitHub Releases API 镜像、Web 302 重定向与 CDN 版本源，单路超时收敛至 2.2s~2.5s），响应速度大幅提升；发现新版本时仅清爽显示新版本号与下载按钮，不再直接输出原始 Markdown 更新内容"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、「我的」页收藏歌单列表逻辑与视觉精简",
                points = listOf(
                    "移除 PlaylistListItem 与 PlaylistGridItem 在「我的 -> 收藏」列表下显示的「已收藏」按钮与二次确认弹窗，消除收藏分类下逐行重复提示「已收藏」的逻辑冗余",
                    "统一「自建歌单」与「收藏歌单」列表项右侧为轻量导航箭头，收藏与取消收藏操作完全交由已完善的歌单独立详情页（PlaylistDetailScreen）承载"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、分类标题与歌单排序切换下方内容动效统一",
                points = listOf(
                    "将 LibraryScreen「自建 / 收藏 / 关注 / 已购」下方内容流统一为与 SearchScreen、NewSongExpressScreen 一致的 AnimatedContent + conceptCategoryContentTransition（配合 SizeTransform snap 消除 LazyColumn 高度抖动）+ horizontalCategorySwipe 动效，保留左右滑动切换分类标题功能",
                    "为歌单详情页（PlaylistDetailScreen）「默认顺序 / 歌名 A-Z / 歌手名 / 时长最长」排序栏下方曲目列表接入同款 rememberCategorySwitchGraphicModifier 水平弹性滑移、缩放与动态虚化过渡，并移除排序栏上的 horizontalCategorySwipe 左右横滑手势"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、全版本更新日志防覆盖归档与卡片排版修复",
                points = listOf(
                    "移除 PROJECT_CHANGELOG_HISTORY 首项对 BuildConfig.VERSION_NAME 的动态引用及 ChangelogSubPageContent 对首项版本号的强制覆写，杜绝发版时新版本替换前一版本日志",
                    "完整收录并恢复 v1.3.0、v1.3.1 及本次 v1.3.2 在内的全部 8 个历史发布版本日志，并提供 resolveChangelogHistory 增量前置兜底机制",
                    "优化 ChangelogVersionAccordionCard 顶部标题栏布局，使版本号、发布日期与版本标签各自独立舒展展示，彻底解决长标签将日期挤出屏幕的问题"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "四、检查更新多源并发竞速与极简版本号呈现",
                points = listOf(
                    "重构 checkGitHubLatestRelease 为并行协程竞速模型，同时发起 GitHub API 镜像、Web /releases/latest 302 Location 头部探测与 Raw/jsDelivr 通道，任一通道命中更新或权威通道确认最新即刻取消其余慢速请求并火速返回",
                    "精简 AboutAppSectionContent 中 UpdateCheckResult.HasUpdate 的展示卡片，仅显示「发现新版本：vX.Y.Z」与「前往下载更新」按钮，不再直接渲染冗长的原始 Markdown 文本"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.3.1",
        date = "2026-10-31",
        tag = "正式版 · 歌单双向收藏同步、64-bit 纯线性母带 DSP 与五款动态背景打磨",
        summary = "深度对齐 KuGouMusicApi 实现歌单多源 ID 匹配与双向实时收藏/取消收藏同步；重构 64-bit 纯线性时不变 (Pure LTI Biquad) 母带级 DSP 消除开启音效电流声并支持参量均衡记忆槽单槽删除/全清；升级五款播放页动态背景（三色无封面流体极光、实时音频遥测律动光晕、播放↔暂停连续动量过渡）；完善抽屉与悬浮播放条/底栏丝滑退场联动及全项目模块化拆分",
        highlights = listOf(
            "歌单多源身份标识匹配与双向实时收藏同步：打通 specialId、global_collection_id、list_create_gid 与歌单标题多维标识匹配（matchesIdentifier / isSamePlaylistAs），深度对齐 KuGouMusicApi 的 /v2/collect_song_list 与 /v2/delete_song_list 接口，实现搜索歌单、推荐歌单与「我的」页收藏歌单的即时双向状态同步",
            "64-bit 纯线性 LTI Biquad 母带级 DSP 与参量均衡记忆槽管理：重构 ConceptMasteringAudioProcessor 为零谐波失真（THD = 0.000%）纯线性双二阶滤波器网络与防重叠增益协同，彻底根除开启音效后的电流杂音与音量骤降；10 段参量均衡器（PEQ）自定义记忆槽新增单槽独立删除/重置（deleteCustomPeqSlot）与一键清空全部槽位（clearAllCustomPeqSlots）",
            "播放页五款高定动态背景打磨与连续动量过渡：封面虚化统一采用 400×400 缓存规格彻底修复切歌时命中 24×24 小图变糊 BUG；流体极光升级为无封面残影的 24-bin 三色（accentTertiary）有机极光；律动光晕接入 AudioRhythmTelemetry 实时三频能量与节拍脉冲；引入 playMomentum 连续相位积分器实现播放与暂停切换时的平滑减速停驻与柔和加速恢复",
            "抽屉弹窗与悬浮播放条/底栏丝滑联动及心流舱紧凑布局：ConceptAnimatedOverlaySheet 新增 onDismissStart 退场同步回调，配合 MainActivity 统一的 isMainSubSheetOpen 状态汇总与无跳变渲染层级，使打开/关闭抽屉时悬浮播放条与底部导航栏同步丝滑退场与浮现；心流舱竖屏抽屉改为 wrapContentHeight 自适应紧凑高度",
            "歌词设置 2×3 主题网格、日推当前播放定位与模块化架构拆分：歌词高亮配色采用 chunked(3) 双行三列自适应网格防止四字主题名截断；每日推荐页新增「定位当前播放歌曲」平滑居中按钮；按高内聚低耦合原则将 DSP 处理器、播放页子组件、设置中心子页、榜单与新歌页拆分为独立模块文件"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、歌单多源身份匹配与双向收藏/取消收藏同步",
                points = listOf(
                    "在 Playlist 模型中构建 matchesIdentifier 与 isSamePlaylistAs 多维身份识别算法，兼容酷狗搜索、推荐与云端曲库返回的多种 ID 格式",
                    "LibraryViewModel 支持在外部歌单详情页点击「收藏 / 已收藏」时乐观即时切换状态并后台静默同步云端 listId，绝不清空当前详情页曲目列表"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、64-bit 纯线性 LTI 母带 DSP 与 PEQ 记忆槽增强",
                points = listOf(
                    "独立拆分 ConceptMasteringAudioProcessor，全链路采用 64-bit Direct Form I 线性双二阶滤波器与温和峰值余量校准，消除非线性谐波畸变器导致的滋滋电流声",
                    "在 AudioEffectManager 与 AudioEffectDialog 中新增 deleteCustomPeqSlot 与 clearAllCustomPeqSlots，支持对 A / B / C 三个自定义均衡记忆槽独立删除或一键全清"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、五款动态播放背景升级与播放↔暂停连续动量",
                points = listOf(
                    "封面虚化（COVER_BLUR）统一使用 .size(400, 400) 封面请求，根除切歌瞬间模糊跳变；流体极光（FLUID_AURORA）提取主色、副色、第三色渲染纯粹三色流体极光",
                    "律动光晕（RHYTHM_HALO）实时读取 AudioRhythmTelemetry 低中高三频能量同频律动；三大动态背景接入 playMomentum (880ms FastOutSlowInEasing) 实现暂停时平滑减速驻留"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "四、抽屉联动架构、界面细节精修与模块化拆分",
                points = listOf(
                    "ConceptAnimatedOverlaySheet 支持 onDismissStart 回调，MainActivity 汇总 isMainSubSheetOpen 驱动 MiniPlayerBar 与底栏同步退场/回显动画；心流舱采用 wrapContentHeight().heightIn(max = 640.dp) 消除底部留白",
                    "歌词显示设置高亮样式改为 2×3 网格完整显示六大四字主题名；每日推荐页新增 playingDailySongIndex 浮动定位按钮；完成全项目 8 大核心模块文件解耦拆分"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.3.0",
        date = "2026-10-31",
        tag = "正式版 · 平板竖屏/横屏深度打磨与双端体验升级",
        summary = "平板端悬浮导航栏移至左侧垂直居中、电台预览双行大图排版、修复我的页歌单列表/网格切换与平板竖屏点击横屏播放 90° 全屏翻转；双端新增多歌手选择悬浮窗（播放页动态取色毛玻璃适配）、音效页复刻心流舱灵动滑动标题切换动画、新歌速递日期分组物理弹簧丝滑收折、修复随心听抽屉内更多弹窗层级遮挡及关注歌手取关 PKCS#1 加密报错",
        highlights = listOf(
            "平板端导航与排版专项精修（严格隔离平板版与手机版）：将平板竖屏/分屏下的「发现 / 我的」悬浮胶囊导航栏移至屏幕左侧垂直居中（Alignment.CenterStart），底部悬浮播放条直接贴底居中展示，彻底消除底部双胶囊堆叠；平板发现页「精选场景电台」改为两行横向网格预览并将封面尺寸增大至 168dp；修复平板「我的」页自建/收藏歌单列表视图切换无效的问题",
            "平板竖屏点击「横屏播放」全屏翻转修复：针对 Android 16 (API 36, sw>=600dp) 忽略方向锁并产生上下黑边兼容小窗（Letterboxing）的机制，重构平板竖屏点击「横屏播放」按钮为 90° 全屏画布翻转（宽高约束互换 + 陀螺仪正反横向握持自适应），点击后立即如手机般横向铺满整块屏幕（与平板横屏图四状态 100% 一致）",
            "多歌手（>=2位）智能选择悬浮窗：当单曲包含 2 位及以上合作歌手时，在歌曲列表「更多 -> 查看歌手」与播放页「更多 -> 歌手主页」点击后弹出悬浮选择窗口，异步加载各位歌手高清头像与单曲数，支持任选一位直达其歌手主页；播放页内弹窗深度适配封面动态取色（rememberCoverColorRoles）流光毛玻璃风格",
            "音效页灵动标题栏动画与新歌速递丝滑收折：在「蝰蛇音效与调音台」顶部三栏切换（蝰蛇声效 / 声场调音 / 参量均衡）复刻心流舱（FocusPodBottomSheet）同源的 ExpressiveMicroSpring 滑动胶囊指示器、水滴微拉伸与文字微缩放动效；将「新歌速递」页面日期分组的展开/收起升级为 spatialPageSpring 连续高度折叠动画与箭头弹性旋转",
            "随心听抽屉层级修复与关注歌手取关协议修复：将首页「猜你喜欢 · 随心听」与「场景电台快捷抽屉」由独立系统 DialogWindow 的 ModalBottomSheet 迁移至主窗口 ConceptAnimatedOverlaySheet (zIndex = 80f)，确保点击歌曲「更多」按钮时操作菜单 (zIndex = 88f) 始终浮于随心听抽屉之上；严格对齐 MakcRe/KuGouMusicApi (module/artist_unfollow.js & util/crypto.js)，将取关/关注接口的 RSA 加密由无填充模幂修正为 RSAES-PKCS1-V1_5 (KugouSigner.rsaPkcs1)，并打通 singerid 与 target_userid 双向映射，彻底解决关注歌手无法取关报错问题"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、平板版专项交互与布局打磨（BuildConfig.IS_TABLET_FLAVOR 严格隔离）",
                points = listOf(
                    "左侧垂直居中悬浮胶囊导航栏：平板竖屏与分屏模式下，「发现 / 我的」采用垂直悬浮胶囊置于屏幕左侧居中，内置垂直流体拉伸滑块；底部 MiniPlayerBar 无需再向上偏移避让底栏，视觉更加通透舒展",
                    "精选场景电台两行大图预览：平板发现页电台预览模块升级为 2 行横向网格滚动（chunked(2)），并将电台封面由 148dp 增大至 168dp",
                    "歌单视图切换与横屏播放全屏翻转：移除 LibraryScreen 对平板竖屏列表视图的硬编码拦截，恢复列表/网格自由切换；平板竖屏点击「横屏播放」通过 90° 全屏画布翻转消除 Android 16 上下黑边小窗，将平板横过来即可获得与原生横屏完全一致的左封面+右歌词合并舞台"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、多歌手选择悬浮窗与随心听抽屉 Z 轴层级修复",
                points = listOf(
                    "新增 parseSongArtistNames 与 ArtistSelectionFloatingDialog：自动识别 、 / & ， , feat. ft. 等多歌手分隔符，当歌手数 >= 2 时弹出悬浮选择窗并异步补全每位歌手头像；列表端采用主题色阶卡片，播放页端采用随封面动态着色的流光玻璃拟态面板",
                    "修复随心听抽屉内点击「更多」被遮挡问题：将「猜你喜欢 · 随心听」与「电台快捷漫游」抽屉统一迁移至应用主窗口 ConceptAnimatedOverlaySheet (zIndex = 80f)，使 SongActionBottomSheet (zIndex = 88f) 与 AddToPlaylistDialog (zIndex = 92f) 自然呈现在随心听抽屉上方"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、音效页灵动标题切换动画与新歌速递丝滑收折",
                points = listOf(
                    "音效页顶栏复刻心流舱切换动画：ViperSoundEffectScreen 三大分区导航栏接入 ConceptMotion.expressiveSpring() 滑动胶囊底座 + 跨栏水滴拉伸形变 + 图标文字弹性微缩放",
                    "新歌速递日期分组丝滑展开/收起：NewSongExpressScreen 日期分组接入 AnimatedVisibility (expandVertically / shrinkVertically + spatialPageSpring + fadeIn/fadeOut) 与箭头 expressiveSpring 旋转，消除生硬跳变"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "四、关注歌手取关失败修复（对齐 MakcRe/KuGouMusicApi）",
                points = listOf(
                    "修复 /followservice/v3/unfollow_singer 与 /followservice/v3/follow_singer 的密钥加密方式：对齐 MakcRe/KuGouMusicApi 的 rsaEncrypt2 (RSA/ECB/PKCS1Padding，即 KugouSigner.rsaPkcs1)，修复此前使用裸 RSA 导致服务端解密 AES key 失败的问题",
                    "完善 /v4/follow_list 中 singerid 与 target_userid 的双向映射及本地取关缓存同步，确保在歌手详情页与我的关注列表中均可一键稳定取关"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.2.0",
        date = "2026-10-30",
        tag = "正式版 · 平板与大屏自适应、高清封面保存与横屏体验升级",
        summary = "基于 WindowSizeClass 与 Android 16 规范构建全场景平板/分屏自适应架构（主界面双栏平铺与侧边导航栏、设置页左右分栏、独立详情页与搜索页多栏自适应、MiniPlayer 居中限宽、平板横屏封面与歌词合并舞台）、新增歌曲/专辑/歌单封面与歌手头像高清原图预览保存（同步存储读写权限）、重构横屏播放页双层独立跑马灯与歌词设置弹窗防截断 UI、支持手机与平板双安装包独立签名区分",
        highlights = listOf(
            "全场景平板与大屏自适应架构（适配 Android 16 API 36 与多窗口分屏）：基于 WindowSizeClass 实时监听应用窗口 dp 断点；平板横屏（Expanded）将「发现」与「我的」左右双栏同屏平铺并隐藏底栏；平板竖屏或分屏窗口（Medium）自动切换为左侧 NavigationRail 侧边导航栏，优先展示发现页并采用双列网格与受控阅读宽度；悬浮播放条（MiniPlayerBar）自动限宽底部居中",
            "设置页、搜索页与独立详情页大屏重构：设置页在宽屏下支持 Master-Detail 左右并排分栏；搜索发现页与搜索结果页支持按分类左右分栏看板及双列网格；歌单详情（含我喜欢/最近）、专辑详情、歌手主页、每日推荐、排行榜与 VIP 中心全面支持「左固定信息头 + 右独立滚动列表」双栏排版；平板横屏播放页将封面与歌词左右合并，放大封面与控播坞并整合非重复工具栏",
            "高清封面与歌手头像原图预览下载（同步「存储读写与相册导出」权限，与歌词海报同级）：支持歌曲封面、专辑封面、歌单封面、歌手头像 1000P 原图导出至系统相册（不含榜单和电台封面）；歌曲列表更多按钮新增「保存歌曲封面」；播放页长按黑胶/方形封面快捷预览并提供纯图标无文字下载按钮；专辑/歌单/歌手主页点击封面或头像即可预览并保存",
            "横屏播放页歌名/歌手跑马灯与歌词设置窗口 UI 深度修复：将横屏控播坞重构为「上歌名 + 下歌手」双层独立无限跑马灯（iterations = Int.MAX_VALUE），彻底解决长歌手名抢占导致短歌名（如 Vibe）消失及跑马灯停滞截断问题；歌词解析自动反转义 &apos; 等 HTML 实体；将歌词设置弹窗中的「歌词对齐」与「时长校准」拆分为独立行，彻底解决 +0.2s 截断并对齐左右双栏高度",
            "全量版本更新日志归档与手机/平板双签名构建体系：在「设置 -> 关于 -> 更新日志」完整收录 v1.0.0、v1.0.1、v1.0.2、v1.1.0、v1.2.0 每次发布版本详情；Gradle 构建配置新增 phone 与 tablet 两个 Product Flavors 并绑定独立签名配置（phoneSign / tabletSign），支持编译发布双平台独立安装包"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、平板与大屏自适应架构（Android 16 API 36 & WindowSizeClass）",
                points = listOf(
                    "构建零外部依赖的 ConceptAdaptiveLayoutInfo 响应式断点引擎，实时感知窗口宽度（Compact <600dp / Medium 600..839dp / Expanded >=840dp）与多窗口分屏状态，移除大屏设备锁死竖屏限制",
                    "主界面三级自适应：平板横屏下「发现」与「我的」一左一右双栏平铺并隐藏底栏；平板竖屏与分屏窗口切换为 ConceptNavigationRail 左侧边导航栏（优先显示发现页，列表升级为双列网格或受控宽度单列）；手机端保持底部胶囊导航与同平面满屏弹性横滑",
                    "悬浮播放控制条（MiniPlayerBar）在大屏横竖屏及分屏窗口下自动限制最大宽度（420dp~500dp）并底部居中悬浮，告别横向过度拉长",
                    "设置中心支持 Master-Detail 左右并排分栏常驻展示；搜索页支持左右双栏热搜与分类看板；歌单、专辑、歌手、日推、榜单等独立单页支持左信息看板 + 右列表双栏布局；平板横屏播放页合并封面页与歌词页，清除重复按钮并放大封面与控件比例"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、高清封面与歌手头像原图预览及保存",
                points = listOf(
                    "新增 HdArtworkSaver 与 HdArtworkPreviewDialog，将高清封面/头像保存同步纳入「设置 -> 权限管理 -> 存储读写与相册导出 (STORAGE_EXPORT)」管控，与 2K 歌词海报处于同一权限级别",
                    "覆盖歌曲封面、专辑封面、歌单封面、歌手头像四大范围（自动升级酷狗 1000×1000 原图源并支持多级回退，严格排除榜单与电台封面）",
                    "打通三类保存入口：① 歌曲列表更多菜单（非播放页更多菜单）新增「保存歌曲封面」；② 播放页长按黑胶或方形封面弹出高清预览与无文字纯图标下载按钮；③ 专辑详情、歌单详情、歌手主页点击封面或头像弹出高清缩放预览与保存按钮"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、横屏播放页歌名/歌手显示与歌词设置弹窗 UI 修复",
                points = listOf(
                    "重构 LandscapeBottomControlDock 曲目信息区为「上歌名 + 下歌手」双层错落布局，赋予各自独立行宽与无限循环跑马灯（iterations = Int.MAX_VALUE），彻底修复歌手名过长导致歌名（如 Vibe）宽度归零不可见及跑马灯滚动三次后半截停滞（如 Need Som）的缺陷",
                    "KrcDecoder 新增 HTML 实体反转义（unescapeLyricEntities），自动还原歌词中的 &apos;、&quot;、&amp; 等转义字符",
                    "重构 LyricSettingsDialog 左栏卡片排版，将「歌词对齐（居左/居中/居右）」与「时长校准（-0.2s / 校准 0.0s / +0.2s）」拆分为上下独立两行，彻底消除横屏双栏下 +0.2s 被截断问题，并使左栏与右栏五滑块卡片高度均衡对齐"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "四、全版本更新日志记录与手机/平板独立签名打包",
                points = listOf(
                    "补全 v1.0.0、v1.0.1、v1.0.2、v1.1.0、v1.2.0 全部历史发布版本的更新日志记录，每个版本均可独立展开查阅核心亮点与模块明细",
                    "在 app/build.gradle.kts 中配置 phone 与 tablet 两个 Product Flavors 及独立签名证书（phoneSign 与 tabletSign），支持针对手机端与平板端分别编译带独立签名的 Release / Debug 安装包"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.1.0",
        date = "2026-10-29",
        tag = "正式版 · 视觉动效与性能大版本",
        summary = "单层 96dp 极速启动页与双套深浅主题独立持久化、设置中心全面无边框美化与分级收折、全局 120fps 欠阻尼弹性动效与方向性运动虚化、全链路低功耗/熄屏零唤醒与 120fps 列表上下滑动满帧率优化、64-bit 母带 DSP 与免 VPN 登录解析稳固",
        highlights = listOf(
            "单层 96dp 黄金比例启动页与双套深浅主题独立持久化：统一系统级 Starting Window 为 96dp 圆角图标并移除二级开屏层，通过 SplashScreen.setSplashScreenTheme 与 UiModeManager.setApplicationNightMode 双重持久化「幽邃微蓝（深色）」与「水彩浸润（浅色）」两套启动页，彻底不受手机系统暗色模式干扰，首帧即刻直达主页",
            "全局 120fps 欠阻尼弹性物理动效与方向性运动虚化：打造 ConceptMotion 五维分层弹簧体系，底部「发现 ↔ 我的」升级为同平面 100% 满屏左右滑动并叠加 GPU RenderEffect 水平运动虚化；全项目 8 大底部抽屉与弹窗统一接入零重组 ConceptAnimatedOverlaySheet 弹性架构；分类标题下方内容流支持同平面弹性切换与左右虚化",
            "设置中心全面去边框化美化与信息层级减负：彻底移除设置页全部生硬 1dp 边框线组件（FilterChip / OutlinedButton / AssistChip），升级为无边框色阶胶囊 ConceptBorderlessChoicePill 与色阶按钮 ConceptTonalActionButton；精简一级菜单副标题、支持权限与缓存卡片按需展开收折，并精简「我的」页 VIP 权益中心卡片文案",
            "全链路低功耗、后台熄屏零唤醒与 120fps 上下滑动满帧率：暂停态彻底退出进度轮询（0 唤醒/秒），后台播放自适应节流至 200ms/400ms/1000ms；锁屏熄屏瞬间停止后台桌面歌词 Ticker 与重绘，消除 NativeDesktopLyricView.onDraw 每帧对象分配与冗余 WindowManager 跨进程 IPC；「我的」页顶栏 100% 移入绘制期闭包（滑动 0 重组/0 重排），构建全局缩略图降维管线并补齐 LazyColumn contentType",
            "64-bit 母带 DSP 短路加速与国内免 VPN 全链路稳固：ConceptMasteringAudioProcessor 对 0dB 平直频段执行整组短路跳过以降低 Hi-Res 后台解码功耗；支持国内网络免 VPN 验证码/扫码多通道容灾登录、未登录访客态音源解析与 jsDelivr 多源免 VPN 在线更新检查"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、单层 96dp 极速启动页与双套深浅主题独立持久化",
                points = listOf(
                    "将系统级 Starting Window 图标统一重构为 208dp Canvas 内嵌 96dp 黄金比例圆角图标（ic_splash_window_icon_light / dark），彻底移除冗余的第二层 Compose 开屏页，消除大图标跳小图标的割裂感与 850ms+240ms 阻塞等待",
                    "针对 ColorOS / HyperOS / OriginOS / OneUI 及原生 Android 12+，结合 Activity.splashScreen.setSplashScreenTheme 与 UiModeManager.setApplicationNightMode 双重持久化启动页主题，确保幽邃微蓝（深色）与水彩浸润（浅色）启动页与 App 内部主题 100% 同步，不受系统暗色模式影响",
                    "下沉非核心组件初始化与 PlaybackService 绑定至首帧渲染之后，配合主界面首屏封面静默预热，实现点击桌面图标即刻丝滑进入主页面"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、全局 120fps 欠阻尼弹性物理动效与方向性运动虚化",
                points = listOf(
                    "基于播放队列抽屉丝滑范式提炼 ConceptMotion 五维物理弹簧体系（coplanarTabSpring / spatialPageSpring / spatialSheetSpring / categoryContentSpring / floatingPopupSpring，阻尼比 ζ = 0.72~0.82）",
                    "底部「发现 ↔ 我的」主页面切换重构为与底栏滑块同向的 100% 同平面左右弹性滑动，并在 Android 12+ 绘制期实时施加 RenderEffect 水平方向性运动虚化（applyDirectionalMotionBlur）",
                    "全项目 8 大底部抽屉与弹窗（歌曲菜单、技术参数、VIP 中心、专注舱、加入歌单、新建歌单、单曲下载、2K 歌词海报）全面接入零重组 ConceptAnimatedOverlaySheet 架构，通过 graphicsLayer 闭包实现满帧率弹性入场、跟手下拉阻尼与平滑退出",
                    "二级独立页面卡片进出升级为带微妙景深缩放的弹性推入与底层 -12% 视差联动；同平面分类标题下方内容流（新歌速递、排行榜、我的资产、歌手详情、搜索页）支持顺向弹性滑移与左右运动虚化；播放页倍速变调与睡眠定时悬浮面板接入三轴弹性展开"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、设置中心全面无边框美化、布局减负与细节打磨",
                points = listOf(
                    "彻底清除设置中心全部生硬的 1dp 边框线组件（FilterChip、OutlinedButton、AssistChip 与 Modifier.border），全新设计无边框色阶选择胶囊 ConceptBorderlessChoicePill（柔和色阶填充 + 选中呼吸圆点 + 弹性按压回弹）与无边框色阶操作按钮 ConceptTonalActionButton",
                    "重构设置一级菜单与二级子页信息层级：一级菜单副标题精简为一行微摘要 + 右侧亮色胶囊；权限管理卡片默认仅展示核心标题与开关，点击「查看权限详情」按需展开技术说明；存储与缓存页将四维明细与清理操作整合进单张卡片",
                    "精简「我的」页 VIP 权益中心横幅卡片文案（「每日签到 · 畅享无损」配短状态词「免费领取 / 今日已领 / 去登录」），消除左右文案重复，视觉层次更清爽直观"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "四、全链路低功耗、后台熄屏零唤醒与 120fps 列表上下滑动满帧率",
                points = listOf(
                    "MusicPlayerViewModel 引入前后台生命周期感知（onAppForegroundChanged）：暂停且无解析任务时彻底退出主线程轮询（0 次/秒唤醒）；退至后台播放时将进度轮询从 120ms 自适应放宽至 200ms/400ms/1000ms，主线程后台唤醒降低 88%~100%",
                    "PlaybackService 监听 ACTION_SCREEN_OFF / ACTION_SCREEN_ON 并结合 PowerManager.isInteractive，手机锁屏熄屏瞬间立即暂停后台桌面歌词 160ms Ticker；SystemLyricBridge 预缓存 joinedWordsText 与行布局规划，消除 NativeDesktopLyricView.onDraw 每帧内存分配及冗余 WindowManager.updateViewLayout 跨进程 IPC",
                    "NowPlayingSheet 硬件方向传感器（OrientationEventListener）与黑胶旋转、圆角流光着色器、内嵌/全屏逐字歌词等 120Hz 帧循环均按前台状态（rememberIsLifecycleStarted）与视图可见性精准休眠；LyricData 新增 hasInterludeCandidateAt O(1) 间奏预判，消除 95% 以上非间奏时段的 120Hz 空转",
                    "LibraryScreen 沉浸式顶栏滚动因子 scrollFractionState 100% 移入 drawBehind 与 graphicsLayer 绘制期闭包读取，上下滑动全程 0 次整屏重组与 0 次 Layout 重排；构建 normalizeKugouThumbUrl 与 rememberOptimizedAsyncImageModel 全局缩略图降维管线（自动将 /400/、/1000/ 等大图降维至 150/240 并禁用列表 crossfade），升级长歌单渐进加载批次（首屏 60 首 + 步长 100 首）与评论页快速滑屏 180ms 防抖，全量补齐 LazyColumn contentType"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "五、64-bit 母带 DSP 短路加速与国内免 VPN 全链路稳固",
                points = listOf(
                    "ConceptMasteringAudioProcessor 预统计非 Bypass 的有效均衡器频段与子模块状态（hasActiveEqBands 等），在 44.1kHz~96kHz PCM 采样热循环中对 0dB 平直频段直接整组短路跳过，显著降低后台 Hi-Res 播放 CPU 占用与发热",
                    "完整保留 64-bit 双精度 Biquad 10 段参量均衡、声场调音、Schroeder 立体声混响与 120ms~360ms 低延迟硬件缓冲，以及国内免 VPN 验证码/扫码多通道容灾登录、未登录访客态音源解析与 jsDelivr 多源免 VPN 更新检查"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.0.2",
        date = "2026-10-29",
        tag = "正式版 · 多音质下载内嵌与 STREAMINFO 硬件级探测",
        summary = "新增多音质本地下载与零依赖 FLAC/MP3 1000P 高清封面及双语歌词二进制内嵌、自定义音乐与 .lrc 歌词保存路径、FLAC STREAMINFO 硬件级真实采样率与位深探测、权限管理第 8 项独立下载开关、全新深海微风黑胶流光图标",
        highlights = listOf(
            "多音质本地下载与零依赖二进制元数据内嵌：自研 AudioMetadataEmbedder，支持将标题、歌手、专辑、发行日期、1000×1000 高清封面与双语 LRC 歌词直接写入 FLAC (Vorbis Comment + Picture Block) 与 MP3 (ID3v2.3 TIT2/TPE1/TALB/USLT/APIC)，并识别 OGG 容器防损坏",
            "自定义保存目录与独立「下载」设置中心：支持通过系统 SAF 文件夹选择器（OpenDocumentTree）或手动输入自定义音乐下载路径与 .lrc 歌词路径，提供「最近下载记录」二级管理页与同名文件智能防重跳过",
            "FLAC STREAMINFO 硬件级真实采样率与位深探测：遵循 RFC 9639 标准通过 HTTP Range 读取音频流前 42~512 字节直接解析 FLAC STREAMINFO、OGG Vorbis 识别头与 MP3 帧头，精准还原 44.1kHz / 48.0kHz / 96.0kHz / 192.0kHz 真实采样率与 16bit / 24bit 位深",
            "权限管理新增「音乐下载与歌词保存」独立开关（默认关闭隐藏，开启后解锁设置页下载项与歌曲下载菜单），并换装全新「深海微风 · 黑胶流光」自适应应用图标"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、多音质音频下载与零依赖高清封面/歌词内嵌",
                points = listOf(
                    "构建 MusicDownloadManager 与 AudioMetadataEmbedder，支持 Hi-Res / SQ 无损 / 320K / 128K 自动解析降级下载",
                    "对 FLAC 格式重写 Metadata Block 链表注入 Vorbis Comment (Block 4) 与 1000P 高清封面 Picture (Block 6)；对 MP3 格式写入 ID3v2.3 UTF-16LE 标签帧、USLT 同步歌词与 APIC 封面帧",
                    "支持系统 SAF 目录选择器自定义音频与独立 .lrc 歌词保存目录，并在「设置 -> 权限管理」提供默认关闭的「音乐下载与歌词保存」独立总开关"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、FLAC STREAMINFO 硬件级真实音频参数探测",
                points = listOf(
                    "通过轻量 HTTP Range (bytes=0-511) 请求提取音频流头部字节，精确解析真实采样率（如 44.1kHz / 24bit Hi-Res）与声道数，消除按码率估算的偏差",
                    "重绘「深海微风 · 黑胶流光」自适应应用图标并同步至关于页品牌横幅与启动窗口"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.0.1",
        date = "2026-10-28",
        tag = "正式版 · 跨应用桌面歌词、耳机线控与透明权限中心",
        summary = "上线系统级跨应用全局悬浮桌面歌词与通知栏/流体云快捷控制、有线耳机双击/三击切歌与三档音频焦点混音策略、蓝牙歌词延迟自动补偿、存储缓存四维分项统计清理、GitHub 多源免 VPN 更新检查与透明权限管控中心",
        highlights = listOf(
            "系统级跨应用全局悬浮桌面歌词：支持横向全屏自适应宽度、三行恒定高度容器（短句双行插空居中、长句自然三行换行不抖动）、封面动态取色实时同步、物理点击穿透锁定，以及系统通知栏与 OPPO 流体云「桌面歌词开关 / 锁定解锁」快捷按钮",
            "外设耳机线控与三档音频焦点混音：新增 HeadsetMediaButtonController 支持有线耳机中键单击暂停、双击下一首、三击上一首（支持方向互换与三档灵敏度防误触）；支持独占焦点、压低音量闪避（Ducking）与多应用完全混音同播，以及蓝牙音频歌词延迟自动补偿",
            "存储缓存四维分项统计与透明权限管理中心：AudioCacheManager 支持音频流、图片缓存、歌单 SWR 快照与运行期歌词四维明细统计及 512MB~10GB 上限调节；上线公开透明的「权限管理」二级页与 GitHub 多通道免 VPN 在线更新检查"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、跨应用全局桌面悬浮歌词与通知栏/流体云联动",
                points = listOf(
                    "实现 NativeDesktopLyricView 与 SystemLyricBridge 跨应用悬浮窗渲染，支持 KRC 逐字卡拉 OK 扫光、App 内外字号/配色（「封面随动」等）双向实时同步与纵向位置记忆",
                    "在 Media3 PlaybackService 媒体会话中注入通知栏与流体云自定义按钮，支持一键开启/关闭桌面歌词及解锁穿透状态"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、耳机线控定制、多应用混音与透明权限管控",
                points = listOf(
                    "支持有线耳机物理中键多击切歌、拔出耳机自动暂停、插入耳机自动续播及蓝牙连接状态下的歌词时间轴自动补偿",
                    "构建 AppPermissionManager 公开披露各项权限用途、隐私承诺与关闭影响，并提供预填充设备环境的标准 GitHub Issue 反馈模板"
                )
            )
        )
    ),
    ChangelogVersionItem(
        version = "v1.0.0",
        date = "2026-10-28",
        tag = "正式版 · 首发",
        summary = "微风音乐正式版发布：完整实现酷狗概念版端侧直连、FLAC STREAMINFO 硬件级真实采样率探测、64-bit 母带 DSP、KRC 逐字流光与穿透桌面歌词、多音质下载与高清封面/歌词二进制内嵌、全新微风流光图标与开屏动效",
        highlights = listOf(
            "酷狗概念版纯端侧直连与 VIP 闭环：纯 Kotlin 移植 MakcRe/KuGouMusicApi 概念版（appid=3116, clientver=11440）签名加密与 dfid 风控设备注册，支持验证码/扫码登录、每日畅听领 VIP、升级 VIP、CSCC 听歌时长上报与 JobScheduler 后台静默守护",
            "高解析音源、FLAC STREAMINFO 真实参数探测与 64-bit 母带 DSP：支持 Hi-Res / SQ 无损 / 320K / 128K 智能解析回退，直接读取音频流前 512 字节 STREAMINFO/帧头提取与椒盐音乐一致的硬件级真实采样率（44.1kHz/48kHz/96kHz/192kHz）与位深（16bit/24bit）；内置 64-bit PCM 母带管线、10 段参量均衡器与蝰蛇音效",
            "多音质本地下载、1000P 高清封面/歌词二进制内嵌与独立 .lrc 导出：自研零依赖 AudioMetadataEmbedder 写入 FLAC Vorbis Comment (Block 4) + Picture (Block 6) 与 MP3 ID3v2.3 (TIT2/TPE1/TALB/TYER/USLT/APIC)，支持自定义音乐与歌词保存路径、独立「下载」设置页与二级下载记录",
            "KRC 逐字流光歌词与系统级穿透桌面歌词：端侧解密 KRC 逐字时间戳、双语译文与罗马音注音，支持阶梯景深模糊、前奏/间奏呼吸波点、2K 超清歌词海报生成，以及支持物理穿透锁定、封面取色随动与通知栏/流体云快捷控制的全局桌面歌词",
            "全新品牌视觉、开屏动效与外设/权限透明管控：设计「深海微风 · 黑胶流光」自适应图标与沉浸式开屏页面；提取封面生成色相锁定的 13 级明度色阶，提供仿真黑胶唱臂、120Hz 高刷横竖屏播放页、三档音频焦点混音/闪避、有线耳机双击/三击切歌与 8 大权限独立透明开关"
        ),
        moduleGroups = listOf(
            ChangelogModuleGroup(
                moduleTitle = "一、酷狗概念版端侧直连与 VIP 权益闭环",
                points = listOf(
                    "纯 Kotlin 端侧完整实现 MakcRe/KuGouMusicApi 概念版（appid=3116, clientver=11440）签名、RSA/AES 加解密与 dfid 设备注册，零中间服务器直连",
                    "支持手机验证码登录（含同手机号多酷狗账号切换）、扫码登录及 Android Keystore 硬件级凭证加密存储",
                    "打通概念版每日签到畅听领 VIP、升级 VIP 权益、CSCC 三段式真实听歌时长上报与 JobScheduler 后台静默续期守护",
                    "完整覆盖每日推荐、私人 FM、新歌速递、排行榜、歌单广场、歌手/专辑详情与四级楼中楼评论区交互（含动态表情与评论图片查看）"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "二、高解析音源、STREAMINFO 真实参数探测与 64-bit 母带 DSP",
                points = listOf(
                    "支持 Hi-Res (res_hash) / SQ 无损 (sq_hash) / 高品 320K / 标准 128K 多通道智能解析与平滑降级，支持移动网络省流保护",
                    "遵循 RFC 9639 标准通过轻量 Range 请求解析 FLAC STREAMINFO 前 42 字节（及 OGG Vorbis 识别头、MP3 MPEG 帧头），精准呈现 44.1kHz / 48.0kHz / 96.0kHz / 192.0kHz 真实硬件采样率与 16bit / 24bit 位深",
                    "自研 64-bit/Float PCM 母带音频管线：内置 10 段参量均衡器、蝰蛇声效预设、动态超重低音、人声清澈度、电子管温暖度激励与 M/S 声场混响",
                    "支持高潮智能试听（Climax 副歌直达）、跨曲淡入淡出无缝衔接（Crossfade）、ReplayGain 音量平衡与倍速/升降调独立调节"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "三、多音质音乐下载、高清封面与歌词二进制内嵌",
                points = listOf(
                    "参考 lisalee23042605/kgmusicbot 架构并纯 Kotlin 原生重写：支持多音质音频文件流式下载与同名文件智能防重跳过",
                    "自研零外部依赖 AudioMetadataEmbedder：对 FLAC 写入 Vorbis Comment (TITLE/ARTIST/ALBUM/DATE/LYRICS/UNSYNCEDLYRICS) 与 Picture Block (type=3)，对 MP3 写入 ID3v2.3 (TIT2/TPE1/TALB/TYER/COMM/USLT/APIC)，并识别 OGG 容器防损坏",
                    "默认自动拉取 1000×1000 高清专辑封面与双语 LRC 歌词内嵌至音频文件，支持按需开启同步生成独立 .lrc 歌词文件",
                    "支持通过系统 SAF 目录选择器或手动输入自定义音乐保存路径与歌词保存路径；设置页提供独立「下载」模块与「最近下载记录」二级子页面"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "四、KRC 逐字流光歌词、全局桌面歌词与 2K 海报",
                points = listOf(
                    "端侧解密 KRC 逐字时间戳、双语译文与罗马音注音，支持字内卡拉 OK 平滑扫光、前奏/间奏呼吸波点与阶梯景深模糊",
                    "系统级跨应用全局桌面悬浮歌词：支持横向全屏自适应、双行插空居中与长句自然三行换行、封面取色实时随动、物理穿透锁定及通知栏/流体云快捷开关",
                    "内置 2K 超清多模板歌词海报生成器，支持挑选任意歌词段落、切换视觉样式并一键导出至系统相册"
                )
            ),
            ChangelogModuleGroup(
                moduleTitle = "五、流体视觉、品牌图标/开屏动效与外设/权限透明管控",
                points = listOf(
                    "全新设计「深海微风 · 黑胶流光」自适应应用图标（Adaptive Icon）与沉浸式动态波浪开屏页面，全链路统一关于页与桌面视觉",
                    "提取专辑封面生成色相锁定的 13 级 Tonal Palette 动态取色系统（满足 WCAG 对比度标准），提供仿真黑胶与圆角方图封面及五款动态背景，支持 120Hz 高刷横竖屏自适应舞台",
                    "支持「允许与其他应用同时播放」及三档音频焦点策略（独占 / 压低音量闪避 Ducking / 完全混音），提供有线耳机暂停键双击/三击切歌、连接耳机自动续播与蓝牙歌词延迟自动补偿",
                    "公开透明的权限管理中心：详细披露 8 项系统与功能权限用途，支持独立开关管控（「音乐下载与歌词保存」默认关闭并隐藏，需手动开启后解锁）"
                )
            )
        )
    )
)

/**
 * 解析全版本更新日志列表（防覆盖增量归档机制）：
 * - 绝不修改或替换 `PROJECT_CHANGELOG_HISTORY` 中已有的任何历史版本条目（修复此前 `index == 0` 强制 `copy(version = ...)` 导致旧版本日志被替换消失的问题）；
 * - 若运行期传入的 [appVersionInfo] 版本号已存在于 `PROJECT_CHANGELOG_HISTORY` 中，直接原样返回全量历史列表；
 * - 若未来新增发布版本号尚未写入静态表，则自动在列表最前方追加（prepend）新版本条目，同时 100% 保留此前所有历史版本记录。
 */
internal fun resolveChangelogHistory(
    appVersionInfo: com.concept.music.ui.components.AppVersionInfo? = null
): List<ChangelogVersionItem> {
    if (appVersionInfo == null || PROJECT_CHANGELOG_HISTORY.isEmpty()) {
        return PROJECT_CHANGELOG_HISTORY
    }
    val targetClean = extractCleanSemverString(appVersionInfo.displayVersion)
    if (targetClean.isBlank()) {
        return PROJECT_CHANGELOG_HISTORY
    }
    val alreadyRecorded = PROJECT_CHANGELOG_HISTORY.any { item ->
        extractCleanSemverString(item.version) == targetClean
    }
    if (alreadyRecorded) {
        return PROJECT_CHANGELOG_HISTORY
    }
    val prependedItem = ChangelogVersionItem(
        version = "v$targetClean",
        date = PROJECT_CHANGELOG_HISTORY.first().date,
        tag = "正式版 · 常规体验优化与问题修复",
        summary = "BreezeMusic v$targetClean 正式版发布，包含客户端体验打磨与稳定性提升。",
        highlights = listOf("常规体验优化与已知问题修复，完整保留全部历史版本更新记录。")
    )
    return listOf(prependedItem) + PROJECT_CHANGELOG_HISTORY
}
