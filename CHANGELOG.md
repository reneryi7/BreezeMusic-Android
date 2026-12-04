# 更新日志 (Changelog)

本项目重要变更记录于此。格式基于 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，版本号遵循 [语义化版本](https://semver.org/lang/zh-CN/)。

---

## [Unreleased]

---

## [1.5.7] - 2026-12-05

### 新增 (Added)
- **手机版全站 `416dp` 黄金缩放锁定架构（手机版专属，平板/车机严格旁路）**：
  - 新增 `PhoneDisplayScalePolicy`，在 `MainActivity.attachBaseContext`、`onConfigurationChanged` 与 `ConceptMusicTheme` 建立双层配置与密度闭环，统一将手机版短边逻辑宽映射为 `416dp` 并锁定 `fontScale = 1.0f`，使各品牌手机在「默认 / 小一档 / 大字号」系统设置下均呈现一致比例，根除播放页封面与按钮重叠、存储容量胶囊挤压及文案截断；同时限制桌面悬浮歌词不随系统极端字号失控放大。
- **四类蓝牙外设智能自动识别引擎与通用蓝牙实时歌词**：
  - 新增 `BluetoothAudioDeviceCategory`（车载音响 / 蓝牙耳机 / 蓝牙音箱 / 智能手表），自动识别外设并匹配差异化响应；高置信度车机直连即自动无感开启车载模式（取消阻断式底部询问弹窗），首次识别新车机时顶部展示一次性 4 秒轻提示，支持在设置页「当前音频设备」卡片或车载快捷面板一键改类型并永久记住。
  - 将蓝牙 AVRCP 实时歌词从车载白名单扩展至全部蓝牙音频外设（车机 / 支持歌词的蓝牙耳机 / 带屏蓝牙音箱 / 智能手表），全程不污染手机本机通知栏，且智能手表自动排除蓝牙延迟补偿。
- **无版权自动跳过、顶层自动淡出悬浮提示、播放页全场景常亮与随机回溯上一首**：
  - 多首队列遇无版权/下架歌曲时自动平滑跳过下一首（内置连续跳过上限与已访防死循环守卫，支持手动暂停或清空队列即时取消待跳任务，并将底层英文异常统一译为通俗中文）。
  - 新增顶层 100% 不透明自动淡出悬浮 Toast（层级高于全屏播放页与所有浮层，兼顾 3.2s 播放提示与 4.0s 新车机自动识别轻提示）；播放页「屏幕常亮」扩展至竖屏封面页 + 全屏歌词页 + 横屏播放页全场景；随机播放新增 50 首历史栈支持真正回溯上一首。

### 优化 (Changed)
- **全链路算法、64-bit DSP、音频解析、I/O 与 120Hz Compose UI 深度性能优化**：
  - **核心算法与协议热路径**：零正则重构歌手/歌名/表情/评论/歌词解析，搜索版本分桶 `O(N)` 提速 `41.6x`，`CommentTreeEngine` 索引提速 `20.1x`，`CoverColorRolesEngine` LUT+LRU 提速 `23.0x`，`SongIdentityIndex` 与批量歌单操作提速 `15.6x`，个性化推荐单遍打分分桶提速 `4.5x`，`ThreadLocal` 复用 `Collator/CollationKey/Inflater/Cipher` 与 `JsonReader` 流式解码，新增 14 项热路径基准套件（总耗时 `396.68ms → 68.93ms`）。
  - **64-bit DSP 与本地音频解析**：块主序 L/R 交错 ILP=2 双二阶滤波、分段无回绕 Schroeder 混响、相量环绕振荡器、批量 PEQ 频响评估（`16.4x`）、流式直取 APIC 封面（`7.1x`），以及仅开响度均衡时的轻量快路径；广播缓存亮屏检测消除 `73Hz` Binder IPC，小组件高斯模糊升级为 `O(W*H)` 定点计算。
  - **冷启动卡顿根治与 120Hz 零重组**：冷启动 `t=0ms` 启动起播静默护航窗（`StartupAudioQuietWindow`）并为音频流配备独立 OkHttp 线程池/连接池，榜单/FM 惰性水合、本地仓库异步水合、`Coil 640×640` 封面像素限幅，实现方封动效、进度条、播放按钮、听歌识曲、PEQ、队列与车机卡片 Draw-Phase 零重组及 `RenderEffect` LRU 缓存；同步加固划掉任务进度落盘、暖重开续播、>15 分钟过期防盗链 URL 自动刷新、隔夜 VIP 补领、60s 试听断点保护与冷唤醒网络重试。
- **全站「简单好用 · 人性化」体验精简与去工程黑话**：
  - 设置一级菜单精简归位（移出冗余项、归位本地/云盘与缺词联网匹配）；合并单一三选一「与其他应用同时出声」；「播放与外设」合并「连接外设自动续播」（有线耳机 / 蓝牙耳机 / 车载蓝牙三项清晰可控）；蓝牙歌词延迟补偿去重收归歌词设置并瘦身为 4 控件。
  - 蝰蛇声场、10 段 PEQ 与歌词微调分层为「大众简洁区 + 专业参数折叠区」，清理虚构人数与假 VIP 徽章；「我的」页心流专注轻量化至顶栏快捷入口；播放页顶栏支持直点歌手、横屏补齐「更多」入口、队列/历史/识曲/全清缓存全部增加二次确认、分享一步直达去除包名选择、VIP 权益中心移出调试卡片、本地/云盘菜单解耦并去除 SAF 冗余弹窗，全站清理晦涩英文与工程黑话。
  - 权限管理默认状态改为绿色「核心权限正常」，精简卡片说明文案并明确关闭「剪贴板口令自动识别」绝不拦截应用内主动复制；车载设置页设备类型选择器全部迁移至 `ConceptAnchoredPopup`。

### 修复 (Fixed)
- **彻底修复覆盖升级后下载无法使用、点击下载与打开下载记录闪退问题**：
  - 解决旧版 Release 未保留 `DownloadTaskItem` / `DownloadTaskStatus` 字段名导致的历史持久化 JSON 反序列化出空字段引发 `isActiveStatus` 与 `DownloadHistorySubPageContent` NPE 闪退的问题：冷启动恢复自动清洗损坏历史条目、归一化异常中断任务并立即回写净化 JSON；同步修复冷启动延迟初始化竞态，确保早期触发下载或修改配置不丢失。
  - 修复 Android 10–16 下独立 `.lrc` 歌词及自定义路径导出至 `MediaStore` 时的目录与集合不匹配异常（`Music/` 音频走 `MediaStore.Audio`，`Download/` 走 `MediaStore.Downloads`，`Documents/` 走 `MediaStore.Files`，非音频默认路径自动安全映射并支持兜底重试）。
- **彻底修复手机端横屏播放页显示错乱问题**：
  - 修复 `PhoneDisplayScalePolicy.enforceOnActivityResources` 在横竖屏旋转回调期间误用滞后的竖屏 `DisplayMetrics` 尺寸覆盖横屏 `screenWidthDp / screenHeightDp`（导致横屏窗口被误判为竖屏）的缺陷，并同步修复 `MainActivity.onConfigurationChanged` 回写与 `ConceptMusicTheme` 下 `LocalConfiguration`、`LocalDensity`、`LocalConceptAdaptiveInfo` 一致性。
- **修复蓝牙误判、本地仓库冷启动竞态、断网误跳过与桌面歌词假开启缺陷**：
  - 剔除误伤普通耳机的 `AUDIO_VIDEO_HANDSFREE` 车机判定与纯 `SCO` 通道触发，修复同设备多 `AudioDeviceInfo` 通道合并时硬件标志被覆盖的问题；在 `proguard-rules.pro` 补齐 `BluetoothAudioDeviceCategory` 保留规则防止 Release 混淆丢失已记住设备类型。
  - 补全 `LocalPlaylistRepository` 与 `LocalMusicRepository` 全部公开读写方法的异步加载守卫，消除冷启动早期并发操作覆盖数据的风险。
  - 修复 `onPlayerError` 将纯断网 `PlaybackException` 误触发无版权自动连跳的问题，并在手动暂停与清空队列时即时取消待执行的自动跳过任务。
  - 修复未授予系统悬浮窗权限时提前将桌面歌词标记为开启的问题（改为挂起等待授权返回后自动开启），并在桌面歌词锁定时于播放页顶栏展示醒目一键「解除锁定」胶囊。

### 安全 (Security)
- **Android 11+ 免全盘权限默认公共目录写入与剪贴板最小读取边界**：
  - 默认公共目录音频与歌词导出优先走合法分区存储 `MediaStore` 集合，不再动辄索要高危 `MANAGE_EXTERNAL_STORAGE` 全盘访问权限；剪贴板权限开关严格仅管控前台自动读取分享口令，绝不后台轮询且不干扰用户主动复制行为。

---

## [1.5.6] - 2026-12-04

### 新增 (Added)
- **纯端侧酷狗「听歌识曲」全链路能力（手机版 / 平板版专属）**：
  - 端侧直连酷狗官方音频指纹网关（`POST /fingerprint.service/v1/music_trackid_mulit`），概念版原生态免登录可用；自研零录音文件落盘的 `AudioRecognitionRecorder`（优先 `VOICE_RECOGNITION` 声源采集 `8000 Hz` 单声道 16-bit LE PCM，自动兼容 16kHz / 44.1kHz 抗混叠降采样，内存严格封顶 12 秒 / `192 KB`）。
  - 推出原创矢量图标「微风声纹音符」（`BreezeAudioMatchIcon`）与无边框沉浸识曲舞台（`AudioRecognizeScreen`），支持自动暂停当前音乐、在 `3.6s / 6.6s / 9.6s / 12s` 基于同一 `fpid` 流式递进匹配（命中高置信度立即停录出歌）、Draw-Phase 零重组实时分贝声波涟漪、最佳匹配大卡 + 多版本候选列表、缺失 Hash 搜索兜底补全与 `privilege_lite` 高解析音质/封面增强。
  - 新增「发现页顶栏 + 搜索页输入框旁」双入口，并为手机版与平板版新增桌面长按应用图标直达「听歌识曲」静态快捷方式（`shortcuts.xml`）；新增零云端上传的本地 20 条最近识曲记录仓库（`RecognizeHistoryRepository`），车机独立版按场景安全隔离不申请录音权限。

### 优化 (Changed)
- **冷启动自动续播彻底消顿、队列 IO 卸载与缓冲光晕精修**：
  - 将当前播放队列与最近播放历史从 `concept_player_prefs.xml` 剥离为 `filesDir/playback_queues/` 下的原子独立文件并平滑清理旧键；将冷启动 `SharedPreferences` 读取、小组件收藏查询与曲目载荷组装全部迁至后台 IO 线程，叠加 `80ms` 首帧错峰显著减轻主线程卡顿。
  - 统一 `ConceptMusicApp`、`MusicPlayerViewModel` 与 `PlaybackCoordinator` 的伪 Hi-Res 清洗与网络感知音质解析实现 100% 单飞（single-flight）去重；新增 `hasPlayableResumeCacheWindow`（8KB 文件头 + VBR 跨度容差）支持 15 分钟新鲜链接窗口瞬间续播，并预热 `132px` 迷你封面至 Coil 内存缓存。
  - 校准 ExoPlayer `DefaultLoadControl`（手机/平板 `850ms/2200ms`，车机 `1200ms/2800ms`），将 `AudioTrack` PCM 缓冲扩宽至 `250–600ms`（3 倍），并启用 `forceEnableMediaCodecAsynchronousQueueing` 消除 FLAC 开播后 Range-seek 再缓冲卡顿。
  - 冷启动首帧进入乐观加载/播放态并支持瞬时暂停取消，解析与缓冲期间冻结进度插值防止回跳；`MiniPlayerBar` 与 `CarCockpitStage` 底层锚定真实进度弧，上层叠加 `160ms` 防抖平滑淡入淡出彗星扫光缓冲环与 C1 二次曲线黑胶平滑启转。
- **新歌速递日期分组柔顺卷帘折叠与视口预算控制**：
  - 重构 `NewSongExpressScreen` 日期分组收起/展开交互，引入单次测量 `newSongCollapsibleRow` 卷帘动效（展开微错峰、收起同步上收防日期头抖动、完整兼容系统减弱动画），并实施单双列动画行预算（14 行 / 8 行）与屏外分组暂缓挂载，杜绝一键全部展开/收起卡顿与虚拟化雪崩。
- **搜索结果下架曲目净化与官方原唱优先排序**：
  - 全链路提升官方原唱（`isOriginal` / `HeatLevel` / `OwnerCount`）排序权重压制无名高音质翻唱霸榜，并收紧歌手名称匹配与行内版本折叠边界（防止「海洋 / 海洋Bo / 海洋bor / 海洋Ao / DJ小鱼 vs DJ大虾」近似名误合并，同时完整保留 `G.E.M.邓紫棋` 等双语艺名识别）。
- **三端安装包体积深度瘦身（缩减约 `1.04 ~ 1.09 MB` / `18.7% ~ 26.2%`）**：
  - 移除未使用的 `androidx.appcompat` 依赖与冗余资源表，精准收敛 `androidx.media3` 与 `data.recommendation` 的 R8 混淆规则，限定中英文（`zh` / `en`）资源配置，剥离 `DebugProbesKt.bin` 与构建期元数据，并将多密度启动图标无损转换为 RGBA WebP（手机版降至 `4.54 MB`、平板版降至 `4.53 MB`、车机独立版降至 `3.07 MB`）。
- **全仓死代码、孤立注释与冗余导入清理**：
  - 删除废弃 `PlaylistCard` 组件及各模块零引用的历史过渡函数/状态流/形参，清理文件拆分遗留的孤立 KDoc/空章节注释及 4,538 处冗余导入，净精简逾 5,600 行代码。

### 修复 (Fixed)
- **修复搜索与版本折叠展示无版权下架曲目及播放解析误替身播放缺陷**：
  - 在 `parseSong` 与 `enrichSongsPrivilegeLite` 精准识别 `Privilege = 5` 与实测下架无版权曲目（同步修复批量 `privilege_lite` 按索引错配 Hash 的问题），单曲搜索、综合搜索及同歌手版本折叠自动剔除无版权曲目。
  - 在 `MusicRepoPlaybackResolver` 新增严格同曲替身校验（`isStrictSameTrackReplacement`），彻底杜绝下架曲目被静默替换为他人说唱新版或跨版本/跨时长错误曲目，仅允许同歌手、同歌名、同版本且时长一致（`±15s`）的合法版权迁移 Hash 自愈，并明确提示无版权或已下架原因。
- **修复全网关容灾切换、API 错误归一化、安全验证路由与设备注册并发缺陷**：
  - `KugouTransport` 针对 HTTP 5xx/429/408 与空网关响应触发多候选域名故障转移（`gatewayretry`），保留确定性 `20028` 风控挑战信号；为二进制请求及 `kugouvip / verifyservice / userservice` 补齐多路由回退，单主机并发上限收敛至 `8`。
  - 统一多字段及嵌套 `data` 节点 API 错误文本提取、兼容包装型 `data.status = 1` 响应并识别 `20018` 令牌续期；修复 `VerificationCoordinator.execute()` 缺失 `verifyservice.kugou.com` 主机、真实设备 `mid` 与大写 RSA `pk` 的问题；为 `registerDevice()` 加装单飞 `Mutex` 防重，并移除播放解析器中伪造 MD5 `dfid` 的回退逻辑。
  - 为 `/v7/get_all_list` 与 `/v3/get_my_info` 增设直连服务路径双通道回退，本地缓存快照可用时后台刷新报错静默降级，并围绕账号 `RESTORING` 恢复态错峰编排启动与搜索突发请求。
- **补齐任务队列历史模型 R8 混淆保留规则**：
  - 在 `proguard-rules.pro` 中显式保留 `DownloadTaskItem` 与 `DownloadTaskStatus`，防止覆盖升级后因字段混淆造成历史下载队列反序列化异常。

### 安全 (Security)
- **听歌识曲麦克风最小权限与零落盘隐私管控**：
  - 在「设置 → 权限管理」新增 `AppPermissionType.MICROPHONE_RECOGNITION`（「麦克风拾音（听歌识曲）」）独立开关与系统授权诊断；拾音仅限用户主动停留在听歌识曲页面期间触发，PCM 音频片段仅驻留内存用于当次匹配、绝不落盘保存录音文件，识别完成、退页或切后台瞬间立即释放麦克风硬件句柄；车机独立版完全剥离 `RECORD_AUDIO` 权限声明。

---

## [1.5.5] - 2026-12-03

### 新增 (Added)
- **个人音乐云盘双源流式上传、云端同步删除与权限管控下载**：
  - 实现 6 步端侧流式音频上传链路（MD5/曲库秒传探测、BSS 鉴权、HTTPS 升级 1MB 分片上传、AES+RSA 加密 `add_files`），打通「系统文件」与「本地曲库」双上传入口；本地曲库选择器承载于全屏透明 `Dialog` 彻底避让底部悬浮播放条并配备固定高对比确认底栏。
  - 新增可折叠/展开上传队列卡片：条目 ≤ 4 首自然展开，超过 4 首固定为 4 首曲目高度（`252dp`）可滚动窗口，并实时展示单曲封面缩略图与上传进度。
  - 新增 `CloudUploadedCoverStore`，上传时自动提取并持久化系统文件内嵌封面与本地曲库封面，按文件 MD5 与云端 Hash 自动回填展示。
  - 支持云盘歌曲 30 首分批云端同步删除（含部分失败上报与服务端空间重算），并在「设置 → 权限管理 → 音乐下载与歌词保存」权限管控下支持云盘单曲/批量下载（保留原云盘 Hash 与格式、三级 URL 回退及 MP3 内嵌封面留存）。

### 优化 (Changed)
- **个人音乐云盘沉浸式无边框界面重塑**：将旧版方框云盘卡片重构为无边框沉浸式曲目行，把批量多选入口收拢至页内工具栏，提供可见项全选/反选与避让迷你播放条的悬浮操作坞。
- **冷启动自动续播极速提速与播放缓冲调优**：
  - `ConceptMusicApp` 在冷启动 IO 线程并发预热 `SimpleCache` 与自动续播曲目解析，与 `MainActivity` / `PlaybackService` 初始化并行重叠；新增 `<1KB` 当前曲目轻快照秒读与全量缓存曲目零网络直连快播（`AudioCacheManager.isFullyCached`），将完整队列与历史队列反序列化错峰后置。
  - 统一 `MediaController` 连接与队列恢复为单入口去重调度，将启动自动续播人工延迟降至 `0ms`、直连控制器并把歌词与桌面小组件刷新移至 `player.play()` 之后；收紧首播加载缓冲（`400ms`）与 `AudioTrack` 缓冲（`180–500ms`），缩减 `CacheDataSink` 分片至 `2MB` 提升短播缓存落盘率，配合约 `80ms` 防爆音微淡入显著缩短冷启动首声停顿。
  - 补充播放服务专用媒体通知渠道、24dp 单色通知小图标 `ic_notif_breeze_small`、全变体 `WAKE_MODE_NETWORK` 唤醒锁与 Android 13+ `POST_NOTIFICATIONS` 运行时请求，并跳过 `AudioEffectManager` 冗余辅助音效重置。
- **随心听电台广场彻底去重与 L2 惰性横滑重构**：
  - 升级电台刷新去重引擎：引入有界 LRU 去重池与提权前后双阶段全维度指纹，主动换一批跳过静态预览曲并强制排除当前屏曲目，结合 `offset=-1` 随机游标、5 歌单轮转与冷启动缓存水合预热彻底消除高频重复。
  - 接入满屏宽 `categoryL2SwipeHost` 真惰性双列横滑交互，同时保留 `RadioSmoothCollapsibleContainer` 单次测量 GPU 裁剪柔顺收起/展开动效（`380ms/340ms` + `ExpressivePageEasing` + `-18dp` 位移与四边防裁切），并移除「漫游列表」标题生硬布局补间。
- **多平台在线登录设备管理与账号页 UI 精修**：
  - 全面增强 `KugouLoginDevicesApi`：支持 `/v2/get_dev` AES 响应解密、多格式本机 MID 识别、多套嵌套结构与扩展活跃时间戳字段解析、`20018` 令牌校验自动重试、真实错误码透传及云端漏返时本机卡片补全。
  - 优化 `AccountsScreen` 设备列表排版，在带时钟图标的独立行完整展示具体「最近活跃」日期时间（`yyyy-MM-dd HH:mm`），避免被单行省略号截断。

### 修复 (Fixed)
- **修复云盘系统文件上传无封面与封面污染缺陷**：修复 `fillMissingCloudDiskCovers()` 误将 `resolveSongAlbumMeta()` 返回的 `albumId` 当作封面地址写入的问题，新增 `isValidCloudCoverUrl()` 过滤脏数据并补齐 `enrichSongsPrivilegeLite → albumDetail → searchSongs` 三级封面回退。
- **修复「我的」页与发现页底部内容被悬浮播放条遮挡**：统一 `LibraryScreen` 与 `HomeScreen` 结合导航栏高度的底部安全留白（手机 `148dp` / 大屏 `124dp`），确保列表底部关注歌手与歌单完整显示，并通过 `PlaylistListItem.showBottomDivider` 隐藏末行多余分割线。

### 安全 (Security)
- **云盘分片上传与设备查询传输安全**：云盘 BSS 分片上传强制 HTTPS 升级传输，`/v1/add_files` 与 `/v2/get_dev` 延续端侧 AES/RSA 加密校验；云盘下载严格复用 `AppPermissionType.MUSIC_DOWNLOAD` 权限门控。

---

## [1.5.4] - 2026-12-01

### 优化 (Changed)
- **全站 M3 Expressive 页面转场、临界阻尼抽屉与车机平静动效统一**：
  - 全站独立路由、页内二级视图与设置下钻页统一收归 `ConceptSpatialPageFrame` M3 Expressive 轻盈融合转场（`420/360ms` 与 `380/340ms` + 起步柔缓 `ExpressivePageEasing` 滑动-微缩放-淡变，配合车机端平静零晕动模式），自然吸收目标页首帧布局耗时。
  - 全部底部抽屉与面板统一采用临界阻尼零过冲弹簧（`Spring.DampingRatioNoBouncy = 1.0f` + `0.0002f` 亚像素收敛阈值），并完成剩余 `ModalBottomSheet` 迁移，彻底消除末帧回弹抖动。
- **全新 `ConceptAnchoredPopup` 弹簧锚点弹窗体系与开关响应提速**：
  - 全站锚点菜单与筛选浮窗（日推历史日期、歌单排序、本地音质/排序、顶栏菜单及悬浮条）统一迁移至 `ConceptAnchoredPopup` / `ConceptSoftFloatingVisibility`，支持 `ClipOp.Difference` 双层同步柔和投影与 `0.86 → ~1.02 → 1.0` 灵动微弹绽放，并修复开关迟滞（`withFrameNanos` 帧同步、穿透缓冲关闭、立即释放焦点与本地筛选即时落位）。
- **严格 L0 / L1 / L2 分类手势隔离、柔滑相位包络微虚化与 15 项全应用 UI/UX 精修**：
  - 全站 13 个分类页面严格实施 L0 / L1 / L2 轻滑与过渡隔离；分类内容切换时长柔顺拉长 ~18%，叠加 `0.985f` 极微景深呼吸与 Android 12+ 相位包络水平微虚化（`computeSoftCategoryBlurPx`，峰值 `4.5–5.0dp`，落地前 15% 提前归零释放 `RenderEffect`，柔滑不糊屏）。
  - 落地 15 项全应用体验打磨：单轨跟手 `NowPlaying` 下滑收起、全站 `softRowClickable` 轻量行按压反馈、基于 dp 的 `tanh` 迷你播放条与封面切歌阻尼、系统「减弱动画」与生命周期暂停门控、42–48dp 触控热区规范、滚动感知顶栏容器、离屏渐变歌词边缘淡出、底栏切换移除多余震动反馈、文字对比度与徽章上限收敛、等宽数字（`tnum`）、同心圆角体系及延迟绘制态读取。
- **新歌速递日期分组真惰性虚拟化与电台矩阵零跳变 GPU 裁剪折叠**：
  - 重构 `NewSongExpressScreen` 将每日新歌由单块非惰性容器拆分为真惰性 `itemsIndexed`，消除切换华语等大列表分类时的入场掉帧。
  - 将 `RadioScreen` 电台墙折叠重构为单次测量 GPU 裁剪容器（`RadioSmoothCollapsibleContainer`），杜绝收起末帧 `10dp` 突跳与下方漫游列表抖动，并同步优化电台封面缩略图解码规格。

### 修复 (Fixed)
- **修复二级详情页打开全屏播放页及浮层叠加时的返回键优先级倒置与防连点误退**：
  - 将 `MainAppScaffold` 中包裹 `NavHost` 的冗余 `Scaffold`（`SubcomposeLayout`）替换为轻量 `Surface`，确保 `NavHost` 先于 `MainGlobalOverlaysHost` 注册返回栈拦截；引入 `LocalGlobalOverlayCoversNavContent` 在全局播放页/评论页/蝰蛇音效/全局菜单覆盖底层内容时自动抑制底层路由内部 `BackHandler` 与页内抽屉抢占返回键（覆盖搜索页、本地/云盘、歌单排序/多选、设置中心、蝰蛇音效及车机抽屉子视图）。
  - 将同路由二次展开播放页状态绑定至精确 `entryId` 并将返回拦截收归 `MainGlobalOverlaysHost`；全站二级路由顶栏返回按钮接入 `entryId` 作用域防抖守卫（`safePopForEntry` / `handleSubPageBackForEntry`），杜绝快速连点多次出栈；完善 `NowPlayingSheet` 内部弹层返回兜底、小组件工作台瞬态浮层清理与 `ResourceCommentsScreen` 退场状态保留。
- **修复电台广场选中电台卡片四边边缘截断问题**：
  - 解决 `RadioScreen` 电台矩阵将 `padding(top = 10.dp)` 置于 `AnimatedContent` 的 `.clipToBounds()` 外侧且双层裁剪未给选中态 `1.02x` 缩放预留安全余量，导致第一行选中卡片上边缘明显被截断（及左右/末行边缘被裁切）的缺陷；通过将顶部 `10dp`、底部 `6dp` 内移至裁剪框之内并配合 `RadioSmoothCollapsibleContainer` 的 `horizontalBleed = 6dp` 对称延展与内侧等量水平缓冲，确保所有选中卡片四边完整无裁切且与上方调频舱严格左右齐平。

---

## [1.5.3] - 2026-11-30

### 优化 (Changed)
- **主页面「发现 ↔ 我的」升级为 120Hz GPU 同平面水平滑轨舞台**：
  - 将「发现」与「我的」一级主页面切换从 `NavHost` 的多路由 `popUpTo / saveState / restoreState / launchSingleTop` 中彻底解耦，收归至单一主路由内的 `MainHomeTabsStage` 连续弹簧滑轨容器，采用临界阻尼零过冲弹簧与亚像素收敛精度，在 GPU `graphicsLayer` 阶段执行 100% 满屏宽水平位移（`dir * fullWidth`）、C1 连续微景深缩放与速度联动方向性运动虚化，支持中途快速往返点击时的连续速度平滑反转，并同步收紧底栏胶囊滑块收敛精度。
  - 通过提升至宿主层的 `SaveableStateHolder` 无损保留「发现」与「我的」各自列表滚动位置与状态，同步兼容手机竖屏、平板竖屏/分屏与平板横屏双栏平铺（`DUAL_PANE_HOME`），并保留在「我的」页按系统返回键滑回「发现」页的交互习惯与旧版进程状态恢复兜底。
- **完善应用清单卸载无残留与系统音频分类标签声明**：
  - 在 `AndroidManifest.xml` 中显式声明 `android:hasFragileUserData="false"`、`android:rollbackDataPolicy="wipe"` 与 `android:appCategory="audio"`，与既有 `allowBackup="false"` 安全规则协同，确保卸载时彻底清理私有数据、避免残留数据存根干扰后续重装或回退历史版本，并提升系统对音乐应用的分类识别准确度。

### 修复 (Fixed)
- **根治底栏「发现 → 我的」偶发窗口向四周扩散填满屏幕的异常动画**：
  - 解决 `navigation-compose:2.7.7` 下因弹簧尾波或 `onTransitionComplete` 临界帧竞态触发 `NavHost` 兜底分支隐式启用 `SizeTransform(clip = true)`（`b/550924680`）叠加默认 `Alignment.Center` 导致的「跳过左右滑动、在我的页里出现居中矩形窗口向四周扩散填满屏幕」的偶发缺陷，并同步为 `NavHost` 二级路由显式配置 `contentAlignment = Alignment.TopStart`。
- **彻底隔离歌单身份命名空间，消除 `collection_3` 局部 ID 碰撞与串扰**：
  - 在 `Playlist` 身份匹配与 `resolveEffectiveListId()` 中严格区分旧版全局 `collection_1`（`specialId`）与创建者局部 `collection_3`（`listId`），隔离 `collectedPlaylistMetaCache` 的 `globalCacheKeys()`、切账号自动清空缓存并修复 `fetchPlaylistSongsAll()` 遗漏透传 `specialIdHint` 的问题。
  - 修正 `MusicRepoPlaylistApi` 与 `KugouShareLinkParser` 不再将 `collection_3` 的 `parts[3]` 误当作 CDN `specialid`，在搜索结果中解析真实 `suid` / `slid`，并防止外部歌单误撞当前账号自建歌单的自定义封面覆盖、本地曲目挂载与磁盘曲目缓存。

---

## [1.5.2] - 2026-11-30

### 新增 (Added)
- **持久化无缝前/间/尾奏歌词时间轴与 C1 连续矢量波点**：
  - 构建无缝展示时间轴 `LyricTimeline`（自动探测前奏 `>=3s`、句间间奏 `>=3s`、尾奏 `>=5s` 及纯 LRC 推算，保持 `LyricData.lines` 原始唱词纯净），将三点间奏波点升级为歌词列表常驻时间轴节点，彻底消除临时弹出/消失导致的布局跳动，全面覆盖竖屏封面页（独立波点行 + 即将开唱预告）、独立歌词页、横屏沉浸页与车机座舱舞台。
  - 新增 C1 连续矢量 Canvas `SeamlessInterludeDots` 引擎替代旧版文字笔刷切换，彻底消除波点末端收尾跳帧。
- **桌面小组件独立一级设置分类、零打扰重配与 Android 15/16 动态预览**：
  - 将「桌面小组件」从外观设置独立提升为一级设置分类（`SettingsCategory.WIDGETS`）并展示实时已添加数量徽章；新增 `BreezeWidgetConfigureActivity`（`reconfigurable|configuration_optional`），首次放置零弹窗打扰，桌面长按小组件编辑即可直达工作台并自动预选对应尺寸。
  - 新增小组件「跟随系统」深浅主题模式（`FOLLOW_SYSTEM`）、API 31+ `OPTION_APPWIDGET_SIZES` 精准网格尺寸匹配，以及面向 Android 15 / 16（API 35/36）的限频动态预览推送器（`BreezeWidgetPreviewPublisher`），同步用户自定义风格至系统小组件选择器。

### 优化 (Changed)
- **无限不复位动态背景、原生 120Hz 满帧率恢复与车机 60/30 FPS 升级**：
  - 重构「暗夜星尘」与「流体极光」为 Draw-Phase 零分配无限连续渲染引擎（`NowPlayingAmbientBackgroundEngine`），长时播放零周期复位跳变。
  - 恢复手机/平板播放页动态背景与间奏波点的原生 **120Hz VSYNC 满帧渲染**（在 `MainActivity` 通过 `onWindowFocusChanged` 与 Android 15+ `View.setRequestedFrameRate` 强化高刷请求），同时完整保留 **24 FPS 省电档** 与基于前后台可见性、浮层遮挡及息屏状态的 **0 FPS 离页停帧门控**；车机端 `CarPerformanceProfile` 动态背景帧率升级至 **HIGH 60 FPS / BALANCED 30 FPS**（含 VSYNC 抖动容差）。
- **桌面小组件跨 OEM 融合、无边框圆润精修与 Binder 安全瘦身**：
  - 手机/平板 4 款及车机小组件与预览统一迁移至 Android 12+ `@android:id/background` + `system_app_widget_background_radius` 硬件 `clipToOutline` 裁切与 `maxResize` 边界；移除全规格线性进度条与圆形按钮外框，优化卡片圆角与轻量化 WebP 预览图。
  - 压缩后台小组件更新 Binder IPC 载荷（4×4 唱片台载荷降低 79%）；基于 ColorOS 16 实机诊断加固跨 OEM 添加适配器（`FLAG_MUTABLE` 回调、ID 集合差分、窗口焦点校验及 ColorOS / OriginOS 6-ROM 切换手动添加指引与桌面口诀提示）。
- **全链路流畅度、低功耗、内存与模块化架构优化**：
  - 启用 Jetpack Compose Strong Skipping 与稳定性白名单（`app/compose_compiler_config.conf`），结合 `distinctUntilChanged` 状态切片、热路径正则预编译与 Widget ID 缓存（主线程 0 次/秒 Binder IPC）全面降低重组与主线程开销；新增 `SongIdentityIndex` 将跨音质歌曲去重降至 O(N)、「是否我喜欢」高频查询降至 O(1)。
  - 全三端变体通过原子引用计数按需门控 DSP 律动遥测，外提 DSP 逐采样常量，遮挡时挂起迷你播放条动画，池化动态背景与桌面歌词着色器，折叠态进度轮询放宽至 `480ms`。
  - 引入线程安全 `BoundedLruCache` / `BoundedLruSet` 限制运行时内存缓存上限并联动 `onTrimMemory` 分级裁剪；合并在途音源/歌词/取色并发请求，复用安全派生 `OkHttpClient`，延迟加载历史更新日志并降采样 UI 缩略图；同步完成 38+ 个大型源文件的模块化治理（消除全部 >2,000 行巨型文件）。

### 修复 (Fixed)
- **每日推荐完整 30 首对齐与曲目标签元数据精度修复**：移除客户端每日推荐硬屏蔽删除逻辑，对齐桌面端完整 30 首每日推荐体验并校准 `ios/style` 回退通道；修复 `SongTagMetadataCache` 专辑键导致 `contentFlags` 跨曲目串染的问题，收紧 Live / 纯音乐 / 推断语种误判规则。

---

## [1.5.1] - 2026-11-28

### 新增 (Added)
- **独立车机版（`BreezeMusic-car`）正式发布与五大座舱性能治理**：
  - 新增独立 `car` Product Flavor（独立包名 `com.concept.music.car`、版本后缀 `-car`、独立签名证书 `carSign` 且无本地密钥自动回退 `debug`），与手机版、平板版三端同机共存零冲突；依托源码集物理隔离的 `AppRootEntry` 实现 R8 自动摇树裁剪，车机正式包体积精简约 25%，同时将 `ACTION_SEND` 分享入口与悬浮窗/蓝牙/多余小组件权限严格隔离。
  - 打造全新流光玻璃座舱 UI（`CarCockpitRoot` / `CarCockpitStage` / `CarSourceGlassDrawer` / `CarCabinAcousticCard` / `CarMinimalSettingsAndQrLogin`），支持 **21:9 超宽带鱼屏、16:9/16:10 主流中控横屏、比亚迪 DiLink 旋转竖屏、高德/百度 1/3 导航分屏** 四大窗口形态自适应（`CarAdaptiveLayout`）；集成 64-bit 座舱声学卡、夜间护眼防眩光模式、大屏酷狗/QQ 双扫码极速登录、静默 VIP 守护、只读 U 盘/本地无损直播与 4×2 车机专属小组件。
  - 落地车机五大性能治理支柱：冷启动极简瘦身（跳过悬浮窗/下载/白噪音/专注舱，VIP 守护错峰延后 8 秒）、三档硬件算力与高温热降频自适应渲染（`CarPerformanceProfile`：高配座舱 / 均衡流畅 / 极简省电）、车机调优 Coil 缓存与 `onTrimMemory` 主动清理、默认 2GB 隧道/地库音频缓存（45s–180s 长缓冲 + 下一首预缓存）以及 DSP 律动遥测按需门控。
  - 新增车载语音点歌（`MEDIA_PLAY_FROM_SEARCH` / `onSearch` / 结构化歌手曲名槽位解析）与受控车辆点火自动续播（`CarBootAutoResumeReceiver`，毫秒级恢复上次队列与进度），并支持车机版在线更新精准匹配 `BreezeMusic-car-*.apk`。
- **全新四规格三风格微风桌面小组件、交互工作台与全厂商适配**：
  - 零外部依赖，基于原生 `RemoteViews` + 离屏 `Canvas` 渲染管线彻底重构桌面小组件（`com.concept.music.widget.*`），保留 `ConceptMusicWidgetProvider` 原地无缝升级，全面提供 **4×2 经典黑胶卡 / 4×1 灵动胶囊条 / 2×2 精致方卡 / 4×4 杂志级沉浸唱片台** 四种尺寸与 **黑胶封套 / 流光封面 / 水彩叠层** 三大微风同源美学风格。
  - 复用 24-bin 封面取色与 `CoverTonalPalette`（全风格全主题保障 WCAG AA 文字对比度），支持「跟随应用 / 幽邃微蓝 / 水彩浸润」主题及透明度调节；支持点击直达全屏播放页、红心收藏与播放模式双向同步（含后台服务兜底）及熄屏低功耗节流。
  - 「设置 → 外观与播放样式」新增交互式「桌面小组件工作台」（`SettingsWidgetStudioSection`），支持四规格三风格实时预览与一键添加至桌面；新增全厂商桌面小组件添加适配器（`BreezeWidgetPinAdapter`，适配 ColorOS / 小米澎湃OS / vivo OriginOS / 华为 HarmonyOS / 荣耀 MagicOS / 三星 One UI / 魅族 Flyme），内置静态 WebP `previewImage` 与轻量 `previewLayout` 消除桌面插件页卡顿，采用 ColorOS 零载荷标准通道、`FLAG_IMMUTABLE` 签名回调（兼容 Android 14+）、极简直通兜底与机型精准权限指引。
- **蓝牙与车载歌词大范围校准弹窗**：将蓝牙耳机与车载/仪表盘歌词延迟校准范围统一扩展至 `-5000ms ~ +5000ms`（叠加手动偏移总生效上限 `±10000ms`），并在蓝牙设置页、播放页车载快捷卡与独立车机设置卡同步提供精确毫秒手动输入弹窗（`LyricOffsetCustomInputDialog`）与快捷微调档位。

### 优化 (Changed)
- **桌面小组件视觉精修与 4×4 增量滚动歌词引擎**：收敛四规格圆角规范（4×1 为 `16dp`、2×2 与 4×2 为 `18dp`、4×4 为 `20dp`），按桌面网格真实宽高比动态生成离屏画布防拉伸畸变并加厚圆润触控图标；重构 4×4 为杂志级唱片台（展示专辑名、双行大字歌词、时间轴与五键控台），并采用 `ViewFlipper` 垂直滚动动效 + `partiallyUpdateAppWidget` 局部增量更新配合精确到期后台歌词调度器实现丝滑省电滚词。
- **车载蓝牙 AVRCP 歌词推送时序与路由优化**：将车载 AVRCP 歌词唤醒下限由 `260ms` 降至 `40ms`，将限流切行由直接丢弃改为延迟补发，消除偏移快照竞态并在切换播放倍速时即时刷新调度器；优化活跃蓝牙音频路由探测与后台桌面歌词偏移恢复。

### 修复 (Fixed)
- **修复播放页多歌手选择弹窗重复弹出**：修复 `IsolatedNowPlayingHost` 转发原始多歌手歌曲导致选中单个歌手后二次弹窗的缺陷，改为通过 `onOpenSingleArtist` 直达目标歌手详情页并在切歌时自动复位弹窗状态。
- **修复车载互联设置页提前/延后微调按钮反转**：修正车载歌词延迟微调按钮的增减方向与文案提示保持严格一致。
- **修复后台点击桌面小组件返回直退桌面**：将 `MainActivity` 升级为 `singleTask` 启动模式、移除多余的 `FLAG_ACTIVITY_CLEAR_TOP` 标记并在根级提升 `NowPlayingSheet` 的 `BackHandler` 拦截，确保从后台点小组件直达播放页后按返回键正确回到应用主页而非直退桌面。

### 安全 (Security)
- **桌面小组件与车机独立包权限隔离**：全部 4 款桌面小组件播控操作继续强制校验 `SecurityGuards` 256-bit 硬件加密内部 IPC 能力令牌，严禁以隐式 `IntentFilter` 暴露自定义播控 Action；车机版清单通过 `tools:node="remove"` 显式剥离 `SYSTEM_ALERT_WINDOW` 等无关敏感权限，大屏双扫码登录页全程启用 `FLAG_SECURE` 敏感窗口防截屏保护。

---

## [1.5.0] - 2026-11-28

### 新增 (Added)
- **手机端车载互联与 64-bit 座舱声学矩阵**：
  - 将 `PlaybackService` 升级为 AndroidX Media3 `MediaLibraryService`，内置经 UID 校验的车联媒体浏览树（`CarMediaLibraryHelper`，兼容 Android Auto、华为 HiCar、小米 CarWith、OPPO/vivo Carlink、百度 CarLife，并支持纯本地歌单浏览）。
  - 新增 `CarSessionManager`：双轨车载蓝牙特征词与耳机排除词分类、首次连接车机一键白名单确认、默认关闭上车自动续播、上下车日常音效快照原子自愈还原（即使进程被杀重启亦可恢复日常音效）。
  - 扩展 `ConceptMasteringAudioProcessor` 64-bit 座舱声学引擎，内置「主驾皇帝位（左声道 `2.25ms` ITD 先导微延迟 + 右侧声压补偿 + 仪表台声像抬升 + 胎噪低频补偿）」「全车均衡环绕」「车载重低音炮」「原车音响直通」4 大模式，配合智能导航平滑闪避（非对称闪避包络 + `1.85kHz` 人声频段谱闪避）、`CarLyricForwardingPlayer` 去鸣谢 AVRCP 呼吸歌词（与本机通知栏标题/内容双轨隔离）及方向盘按键 `0ms` 零延迟直通。
  - 新增手机端专属「车载互联与座舱声学」设置页（`SettingsCarInterconnectScreen`）与播放页车载快捷控制胶囊（`CarModeOverlays`），平板构建变体（`tablet`）严格静默旁路隔离。
- **「本地/云盘」双页音乐中心与零云同步本地歌单体系**：
  - 新增无边框「本地/云盘」双页中心（`LocalAndCloudMusicScreen` & `LocalMusicTabContent`），支持自选默认进入页（初始默认本地音乐）且未登录即可离线扫描、筛选与播放，集成系统 SAF 音乐目录选择、独立 `.lrc`/`.krc` 歌词目录导入及在线歌词回退开关。
  - 自研零外部重型依赖的流式本地音频解析引擎（`LocalAudioMetadataParser`），防大文件 OOM，精准解析 FLAC / WAV / MP3（ID3v2 含 UTF-8 / UTF-16 / GB18030 防乱码）/ M4A（区分 ALAC 无损与 AAC 有损）/ OGG / Opus / APE / DSD 的物理音质层级（Hi-Res / 无损 / 有损）、采样率、位深、码率、内嵌封面与内嵌歌词。
  - 新增 `LocalPlaylistRepository` 本地持久化仓库：支持纯本地歌单完整增删改排及将本地音频挂载至现有云端自建歌单自动无损合并展示，严格维持 **100% 零云端上传隔离** 且不受清除缓存影响；本地曲目支持条件多选建单。
  - 「我的」页搜索按钮旁新增带动画状态的下载队列快捷徽章及独立 `download_queue` 管理页面。
- **QQ 扫码直接登录（独立安全 OAuth 网关）**：新增 `DirectQqQrAuthGateway`，纯 Kotlin 端侧直连、零后端且零硬编码密钥实现酷狗概念版 QQ 二维码生成、状态轮询与安全换票登录。
- **自建歌单 1:1 封面裁剪上传、自动歌曲封面同步与权限管控批量下载**：
  - 新增沉浸式 1:1 拖动缩放裁剪弹窗（`CoverSquareCropDialog`，支持双指 1x–4x 缩放、双击复位、三分构图线、EXIF 自动校正与防解压炸弹），支持「我喜欢」与自建歌单自定义封面云端上传与本机兜底覆盖（`PlaylistCoverOverrideRepository`）。
  - 未自定义封面时，新增/批量导入/移出歌曲及静默预热自动将最新标准歌曲封面（`stdmusic/...`）同步为歌单封面（云端 `/v1/modify_list_pic` 含 `total_ver` 回退重试 + 本地歌单同步），已自定义封面严格保护不覆盖，并在高清封面预览页提供「恢复默认封面（自动同步最新歌曲）」快捷操作。
  - 接入受「设置 → 权限管理 → 音乐下载与歌词保存」严格管控的单曲/批量多音质去重下载（`SongDownloadDialog`）。

### 优化 (Changed)
- **每日推荐 7 天真实历史回溯与固定锚点弹性日期菜单**：优化历史日推日期解析（逆序匹配独立 8 位紧凑日期防止 MD5 哈希误截断），当服务端列表不足 6 天时利用真实 `history_name` 前缀并发探测缺失日期真实曲目（结合近 10 天本地快照留存与跨零点刷新，绝不伪造空日期）；右上角历史按钮重构为 `0px` 位移固定宽度胶囊 + 右对齐弹性展开悬浮菜单（含珊瑚色滑动高亮条与统一 `MM-dd 今天/昨天/周X` 两列对齐）。
- **歌单与本地音乐统一无边框精修**：自动剥离曲目标题中的常见音频文件扩展名（不误伤正常英文句点）；对齐云端歌单默认排序与 6 种排序模式，收窄并统一歌单与本地音乐的弹性排序/音质悬浮窗（默认本地排序统一显示「默认」）；移除本地音乐中心行内边框与冗余目录快筛栏；「添加到歌单」弹窗实时叠加显示自定义封面覆盖。
- **分类切换虚化范围与二级页动效优化**：将一级 Tab 运动虚化精准限定在曲目/内容列表区域，修复 `ConceptSlidingCategoryTabs` 首项标签左边缘裁切问题，并为二级下钻视图补齐空间感 `AnimatedContent` 过渡动画。

### 修复 (Fixed)
- **根治 Release 模式下退出车载模式崩溃、播放器监听事件丢失与车载生命周期边界问题**：修复 R8 full-mode 泛型擦除导致退出车载模式还原音效快照时发生 `ClassCastException` 的崩溃；修复 `CarLyricForwardingListener` 使用 Kotlin 接口委托导致 Media3 `Player.Listener` 的 Java `default` 回调（`onIsPlayingChanged` / `onPlaybackStateChanged` / `onTimelineChanged` 等）未被转发、进而引起播控显示暂停与进度条静止的缺陷，改为全量显式转发并同步合并上下曲可用命令与非车载零冗余元数据推送；修复临时退出车载不破坏已确认车机白名单并支持退出投屏/车机 UI 会话；修复 `AudioEffectManager` 同步初始化竞态、`CarSessionManager.init` 幂等性、投屏宿主按包名引用计数与白名单控制器追踪、`DIRECT_BYPASS` 瞬态音量均衡还原、关闭导航闪避后日常音频焦点还原（不误持久化瞬态 `DUCK`）、`PlaybackService` 通知栏标题/正文覆写、`TYPE_BUS` 监听、ViewModel 回调清理及 DSP ITD/声场状态复位。
- **修复横屏退回竖屏标题跑马灯停滞**：修复从横屏沉浸播放页退出返回竖屏播放页后，长歌曲标题跑马灯停止滚动的缺陷。

### 安全 (Security)
- **QQ 扫码 OAuth 独立隔离与防 SSRF**：`DirectQqQrAuthGateway` 使用独立 `OkHttpClient`，不放宽 `*.kugou.com` 主通道凭据边界；强制白名单校验受信任的 QQ OAuth HTTPS 域名（`openmobile.qq.com` / `ptlogin2.qq.com` / `graph.qq.com` / `connect.qq.com`），禁用自动跳转并逐跳防 SSRF，会话 Cookie 仅单次内存态流转绝不持久化或混带酷狗内部 Header/Token。
- **Release 混淆规则加固与封面解码安全**：在 `app/proguard-rules.pro` 长期保留车载互联、本地音频与本地歌单 Gson 持久化模型（配合 `@SerializedName` 与反序列化类型安全清洗）；封面裁剪解码接入防图像解压炸弹校验。

---

## [1.4.2] - 2026-11-26

### 新增 (Added)
- **端云混合「猜你喜欢」个性化推荐引擎与长期听歌画像**：新增结构化偏好仓库（`RecommendationPreferenceRepository`）、曲目语种/形态元数据缓存（`SongTagMetadataCache`）、长期听歌画像仓库（`PersonalTasteProfileRepository`）与混合推荐引擎（`PersonalRecommendationEngine`）；完整支持酷狗官方 `song_lang`（6 语种 + 4 内容形态）、`style`（15 曲风）及黑名单双向同步，结合 45 天半衰期正向权重、仅限 FM 队列的 `<15s` 秒切冷却与温和降权、4 时段轻度精排（封顶 `±0.10`）、真实播放时长/`is_overplay`/红心反馈闭环及队列剩 `<= 3` 首自动无缝续杯。
- **三模式舒适区梯度与「今日每日推荐」硬屏蔽**：熟悉模式强化 30%~40% 久违熟歌与常听歌手遗珠，平衡模式兼顾精准新歌与熟歌锚点，尝鲜模式避开 Top-20 常听歌手并禁止单批重复歌手；权重为 `0` 的语种/形态（如 DJ / 翻唱 / 现场 / AI）与黑名单歌曲/歌手在三种模式及「今日每日推荐」100% 硬屏蔽（不改写历史日推快照），尝鲜模式对 `1..49` 手动降权语种开放 1~2 首受控破圈探针并随连续秒切按 `0.45^streak` 自动收敛至 0。
- **设置中心无边框「推荐偏好」统一管理页**：新增 [SettingsRecommendationPreferenceScreen.kt](app/src/main/java/com/concept/music/ui/settings/SettingsRecommendationPreferenceScreen.kt)（同步适配手机二级页与平板 Master-Detail 分栏），一站式支持三模式双向联动、官方 10 项语种/内容 4 档强度调节与互斥防呆校验（不可屏蔽全部语种、加大 DJ 不可同时屏蔽翻唱）、15 项曲风偏好、长期听歌画像概览与「重置本地隐式权重」确认弹窗及云端黑名单一键恢复。

### 优化 (Changed)
- **发现页「猜你喜欢」卡片黑胶封套翻新**：迁移桌面端圆角方形封套 + 向右半露 45% 黑胶唱片舞台设计（细密沟槽、对角丝绸高光、`9.5s/圈` 连续零跳变旋转与 480ms 物理收放换碟动效）；将三模式快捷切换重做为极简色点 + 3 枚动态微点胶囊（彻底移除循环小图标），整体精简至黄金舒展布局，保留零高度跳动的底部不喜欢轻提示浮层。
- **Release 混淆规则加固**：在 `app/proguard-rules.pro` 补充 `com.concept.music.data.recommendation.**` 保留规则，确保 R8 压缩环境下本地推荐画像、偏好配置与元数据缓存 JSON 持久化 100% 稳定。

### 修复 (Fixed)
- **微风本机听歌统计服务级会话状态机重构与历史无损去重迁移**：新建独立于 UI 与酷狗 CSCC 60s 心跳的 `ListenSessionTracker`，以行业标准 `min(曲长 × 50%, 4 分钟)`（短曲 80% 或播完、未知时长 60s）作为单次有效收听门槛，严格执行「一播一会话」防重（拖动进度条、暂停恢复、缓冲、切音质、切伴奏、前后台切换与重建均不重复计次，达标即时 +1 并在结束时精准增量回补真实听歌耗时）；内置 `v1 -> v2` 一次性无损去重迁移，自动修复 v1.4.1 因 CSCC 60s 切段产生的重复计次。
- **推荐偏好冷启动竞态与歌手黑名单覆盖修复**：改为 0ms 磁盘优先水合修复启动初期偏好闪回默认模式的问题，修复追加屏蔽歌手时直接覆盖旧 `inactive_singerlist` 的缺陷。

---

## [1.4.1] - 2026-11-25

### 新增 (Added)
- **微风本机听歌统计与全新「听歌排行」界面**：新建独立本机听歌统计仓库（`LocalListenStatsRepository`），按账号/游客本地隔离存储（无需登录即可记录），有效播放满 15 秒或短曲完整播完计 1 次，支持单曲循环逐次累加、跨音质合并去重、近一周/近一月/总排行歌曲榜与歌手榜统计及一键清空（并预留跨设备续播统一扩展字段）；界面彻底重做为暖琥珀成就画报头、Top 3 错落领奖台与开放式列表。
- **自建歌单高效批量多选与单请求批量移出**：支持长按任意歌曲震动直接进入多选模式，顶栏全软件统一使用清单图标（`Checklist`）取代「多选」文字；底部常驻悬浮操作栏支持一键播放选中、下一首播放、收藏至歌单以及自建歌单单请求批量移出（带二次确认）。
- **主搜索多引擎歌词搜歌融合**：基于酷狗概念版混合语义接口与歌词检索重构主搜索歌词融合引擎，自动剥离词/曲/编曲/制作人元数据头部行，并在综合/单曲结果卡片中按需渲染紧凑高亮唱词正文引用条。

### 优化 (Changed)
- **「我的」页 5 枚核心图标彻底重做与全站水平切换动效**：以无边框柔光实心几何矢量重做 VIP 皇冠、我喜欢、最近播放、音乐云盘、听歌排行 5 个图标；将「我的」页及全应用所有分类 Tab 切换动画统一去除偏心斜角缩放，改为纯水平方向滑动 + 淡入淡出。
- **发现页「猜你喜欢」卡片重构**：优化信息层次与留白间距消除紧凑感，删除右下角冗余队列按钮（点击卡片主体直接弹出待播队列）；将「平衡 / 熟悉 / 尝鲜」三模式合为右上角单按钮循环切换，并配备三套平滑过渡的专属渐变配色（平衡保留原薄荷绿、熟悉为暖琥珀流金、尝鲜为极光鸢尾紫蓝）。
- **自建歌单拖拽排序手感升级与管理抽屉去留白**：删除自定义排序界面中间重复横条提示；拖拽排序全面对标播放队列实现每行独立弹簧平滑让位、浮起缩放阴影、实时序号预览与边缘自动滚屏；歌单「更多（歌单管理）」抽屉启用自适应包裹高度，彻底消除底部大片空白。
- **音乐云盘极简化与全局「播放全部」去数量**：移除云盘页冗余音质分类按钮，仅保留右侧「最新上传 / 文件大小」排序；同步清理全软件 4 处「播放全部 (N)」中的数量后缀。
- **聚焦核心体验精简冗余实验入口**：彻底移除歌手动态、独立「歌词」搜索 Tab、发现页跨设备续播卡片、歌曲「更多版本」抽屉与推荐偏好屏蔽入口；增强账号管理页全平台在线设备图标识别及歌单/专辑评论发表与删除的即时本地树状更新。

### 修复 (Fixed)
- **彻底根治升级或登录后被异常注销（误杀登录态）缺陷**：修复 `MusicRepository.auth` 重试时丢弃刷新后新 Token 仍传递旧会话的缺陷，以及 `AccountRepository.authenticated` 在权威 `/v5/login_by_token` 刷新成功后仍因边缘微服务单次 `20010` 误杀全局登录态（写入 `needsLogin = true`）的架构漏洞；为会话刷新补充 15 秒冷却防并发轰炸机制，新登录直入 `READY` 避免冗余二次刷新，并严格对齐黑名单/偏好接口的小写 RSA 协议与本机听歌统计 R8 混淆保留规则。
- **每日推荐历史去重与真实协议修复**：移除列表内重复的日期横条，仅保留右上角历史切换入口；修复真实 `history_name` 与 8 位紧凑日期 `yyyyMMdd` 协议并接入近 7 天真实日推本地快照归档，彻底解决历史日推伪造空日期或拉不到真实歌曲的问题。
- **音乐云盘 50 首上限与音频信息错误根治**：取消云盘 50 首加载上限，改为无上限自动流式分页（`pageSize = 100`）+ 本地缓存秒开 + 后台异步限流补封面 + 120fps 滑动优化；依据酷狗 `mcloudservice` 品质枚举码精准校准音质与码率，根治 `FLAC 4kbps` / `MP3 3kbps`、320k 误标「标准」及歌名歌手反转问题，并为云盘/用户信息/听歌服务补齐网关回退路由。

---

## [1.4.0] - 2026-11-23

### 新增 (Added)
- **跨设备「继续播放」接力与在线设备管理**：发现页智能感知 PC / 手机 / 平板 / 车载 / TV 端活跃播放队列，支持按设备切换查看、一键无缝续播、单曲插播「下一首」以及主动同步本机当前播放到云端；账号管理页支持查看在线登录设备与安全远程下线。
- **个人音乐云盘与云端听歌排行**：新增个人音乐云盘（空间用量统计、分页加载、无损直连播放与管理删除）与云端听歌排行（近一周 / 累计总榜、播放次数展示及平板双栏网格适配）。
- **歌词搜歌与歌曲「更多版本」原位切播**：搜索结果页新增横向可滚「歌词」分类（支持匹配词句高亮、平板双栏与快速回顶）；单曲菜单与播放页新增「更多版本 (Live / 翻唱 / 伴奏)」对比抽屉，切播时仅在当前队列原位替换而不清空用户原有歌单队列。
- **自建歌单云端编辑与拖拽排序**：支持修改自建歌单标题/简介并同步云端，歌单列表与歌单曲目均支持长按拖拽排序、箭头微调、TalkBack 无障碍重排与未保存退出确认。
- **历史每日推荐、关注歌手新歌动态与资源评论**：每日推荐支持下拉回溯历史日期；关注页新增已关注歌手新歌/新专辑动态流；开放歌单与专辑评论区的浏览、发布及删除自己评论能力（对暂不支持的点赞与楼中楼入口做隐藏与明确提示）。
- **推荐偏好策略与内容黑名单**：在发现页私人 FM 卡片与设置中心新增「推荐偏好与内容屏蔽」入口，支持推荐模式切换、歌曲与歌手双黑名单实时过滤（FM 负反馈支持 4.5 秒底部撤销，屏蔽当前播放曲目自动切播下一首）。

### 优化 (Changed)
- **「我的」页与歌单详情顶栏减负重组**：「我的」页顶部重构为紧凑 `2×2` 快捷宫格（我喜欢 / 最近播放 / 音乐云盘 / 听歌排行）；歌单详情页顶栏精简收拢至统一管理抽屉；单曲操作菜单按播放/发现/偏好三组视觉分区并补齐「屏蔽此歌手」。
- **手机与平板自适应浮层统一与无障碍配色**：新建全局自适应浮层容器并提升至主宿主根层级托管，消除平板双栏模式下的半屏裁切与底部播放条遮挡；优化浅色模式下青/金辅助色对比度并补齐平板专辑详情页评论直达按钮。
- **全量扩展接口鉴权与稳定性加固**：12 个扩展协议接口全量接入自动续期鉴权（支持 `20010` 过期自动刷新重试）与严格成功判定，补齐切号清理、任务取消、历史上传去重与错误态重试闭环。

### 修复 (Fixed)
- **横屏播放页歌词对齐修复**：修复手机与平板横屏播放页居左/居中/居右歌词对齐偏移、右侧快捷栏避让及 API < 31 模糊阴影前景色显示异常。
- **播放、DSP 与缓存并发缺陷根治**：修复 Media3 缓存淘汰 `SimpleCache <-> Evictor` 锁序风险与单次仅淘汰 1 个分片缺陷；修复睡眠定时「播完本首停」前台竞态双消费；修复蝰蛇关闭但开启等响度补偿时的 `BAND_PASS` `+3.0 dB` 染色泄漏；修复命名预设微调开关丢失、白噪音切入音乐误停、心流专注舱中途关混音状态泄漏及 DUCK 焦点抖动等 18+ 项稳定性问题。
- **协议与分页边界修复**：修复歌单/专辑评论分页 `hasMore` 恒真死循环、AES 密文首字节 `{` 碰撞误判、私人 FM 负反馈 13 位毫秒时间戳错误、跨设备队列无损 Hash 升级丢失、关注动态同专辑多单曲去重误合并以及云盘歌名含英文句点被截断等问题。

---

## [1.3.6] - 2026-11-22

### 安全与优化 (Security & Changed)
- **本地账号数据加密升级**：账号登录凭据升级为 256 位硬件级加密存储，旧版本无缝迁移不掉登录态，多账号数据相互隔离。
- **登录与验证界面隐私保护**：登录页与安全验证弹窗新增防截屏、防录屏与防悬浮窗遮挡点击保护。
- **更新与稳定性优化**：优化应用内版本检查与问题反馈体验，手机版支持由历史版本直接覆盖升级。

---

## 历史版本摘要（v1.0.0 – v1.3.5）

- **v1.3.5**（2026-11-09）：强化全链路 HTTPS 传输、流媒体回源、图片加载与在线更新校验；优化无损音频标签流式内嵌并精简正式包体积。
- **v1.3.4**（2026-11-07）：优化设备状态恢复与后台同步稳定性；新歌速递收敛为华语 / 欧美 / 日韩 / 粤语四语种并新增日期吸顶与错峰预加载。
- **v1.3.3**（2026-11-04）：新增酷狗双端双向分享与离线链接解析（支持单曲即播与外部歌单导入）；新增剪贴板独立权限开关与实时热搜榜。
- **v1.3.2**（2026-11-01）：统一音乐库与歌单切换动效，升级多通道并发检查更新，精简部分列表交互。
- **v1.3.1**（2026-10-31）：重构 64-bit 纯线性母带 DSP 引擎，打磨五款动态播放背景及播放/暂停平滑过渡，完善歌单双向收藏同步。
- **v1.3.0**（2026-10-31）：优化平板竖屏侧边胶囊导航与 90° 全屏横屏翻转，新增多歌手选择弹窗并修复多处交互细节。
- **v1.2.0**（2026-10-30）：上线平板与大屏自适应双栏架构及手机/平板双变体独立打包；新增 1000P 高清封面与歌手头像原图导出。
- **v1.1.0**（2026-10-29）：上线极速启动页与双套深浅主题持久化、全局 120fps 弹性物理动效及全链路低功耗优化。
- **v1.0.2**（2026-10-29）：新增 FLAC / MP3 音频标签与封面歌词内嵌、自定义目录导出及真实采样率/位深精准探测。
- **v1.0.1**（2026-10-28）：新增系统级穿透桌面歌词、有线耳机线控定制、音频焦点策略、缓存分项清理与透明权限中心。
- **v1.0.0**（2026-10-28）：首个正式版发布，完成端侧直连、高解析播放、64-bit 母带调音、KRC 逐字歌词与 2K 海报、动态取色及 120Hz 高刷播放舞台。

[Unreleased]: https://github.com/reneryi7/BreezeMusic-Android/compare/v1.5.7...HEAD
[1.5.7]: https://github.com/reneryi7/BreezeMusic-Android/compare/v1.5.6...v1.5.7
[1.5.6]: https://github.com/reneryi7/BreezeMusic-Android/compare/v1.5.5...v1.5.6
[1.5.5]: https://github.com/reneryi7/BreezeMusic-Android/compare/v1.5.4...v1.5.5
[1.5.4]: https://github.com/reneryi7/BreezeMusic-Android/compare/v1.5.3...v1.5.4
[1.5.3]: https://github.com/reneryi7/BreezeMusic-Android/compare/v1.5.2...v1.5.3
[1.5.2]: https://github.com/reneryi7/BreezeMusic-Android/compare/v1.5.1...v1.5.2
[1.5.1]: https://github.com/reneryi7/BreezeMusic-Android/compare/v1.5.0...v1.5.1
[1.5.0]: https://github.com/reneryi7/BreezeMusic-Android/compare/v1.4.2...v1.5.0
[1.4.2]: https://github.com/reneryi7/BreezeMusic-Android/compare/v1.4.1...v1.4.2
[1.4.1]: https://github.com/reneryi7/BreezeMusic-Android/compare/v1.4.0...v1.4.1
[1.4.0]: https://github.com/reneryi7/BreezeMusic-Android/compare/v1.3.6...v1.4.0
[1.3.6]: https://github.com/reneryi7/BreezeMusic-Android/releases/tag/v1.3.6
