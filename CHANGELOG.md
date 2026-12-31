# 更新日志 (Changelog)

本项目重要变更记录于此。格式基于 [Keep a Changelog](https://keepachangelog.com/zh-CN/1.1.0/)，版本号遵循 [语义化版本](https://semver.org/lang/zh-CN/)。

---

## [Unreleased]

---

## [1.8.2] - 2027-01-01

### 新增 (Added)
- **三层云端官方 KTV 伴奏高精度解析引擎（解决 [Issue #11](https://github.com/reneryi7/BreezeMusic-Android/issues/11)）**：
  - 新增 `KugouAccompanyApi`（`KugouAccompanyMatcher`）构建三层云端官方伴奏解析链路：
    - **Tier 1（VIP 魔法多轨）**：基于 `hash_multitrack` 与 `/v5/url?quality=magic_acappella` 获取 `.mkv` 双音轨（`AudioOnlyExtractorsFactory` 补齐 `MatroskaExtractor` 支持并锁定 Track 0 官方离线 AI 伴奏轨，实现 0ms 歌词同步偏移）；
    - **Tier 2（官方曲库高品伴奏）**：完整保留英文歌名空格查询（修复如 `Cruel Summer` 拼接失配）并引入严格量化打分器（`原版伴奏 > KTV版伴奏 > 官方伴奏`、`FLAC > 320 > 128`，硬拒绝消音/升降变调/单乐器翻弹/Live 串版与 `|Δdur| > 6s` 错版）；
    - **Tier 3（酷狗唱唱白名单伴奏池）**：Seed Hash 严守 `mp3Hash128 → hash128 → hash320 → hash → hashFlac → hashHiRes` 优先级与官方 `&` 拼接签名，白名单门禁仅放行 `song_type ∈ {0, 6}`（拦截 `song_type=3` 劣质消音与错时长）并直连 `cmd=25` 多 CDN + 3s `Range: bytes=0-63` 探活过滤 403/404 死链。
  - 全链路严查 `resolvedHash !in originalHashes` 杜绝串回原唱，并通过 `_acc` 后缀严格隔离伴奏与原唱音频磁盘缓存；支持无云端伴奏/本地歌曲即时明确反馈、切歌自动回退原唱并提示，以及点击取消正在进行的伴奏匹配。
- **USB DAC 硬件诊断卡片与三档音量兼容模式（解决 [Issue #10](https://github.com/reneryi7/BreezeMusic-Android/issues/10)）**：
  - 播放页 USB 快捷控制面板新增可折叠硬件诊断信息卡片（采用轻量 `snprintf` 原生遥测与异步复制，杜绝主线程等待 `ctrlMutex_`）；
  - 新增三档硬件独占音量控制兼容模式（**硬件无损调音（默认推荐）** / **0 dB 硬件直出 + 64-bit 软件衰减兼容模式（绕过个别固件 FU 静音死锁）** / **0 dB 满幅直出锁定**），无硬件 Feature Unit 的 DAC 自动启用 64-bit 原生软件防炸耳调音。
- **播放页「更多」抽屉与二级浮层前段柔和启动微动效体系**：
  - 在 `MotionTokens.kt` 严守 `Spring.DampingRatioNoBouncy` 临界阻尼零过冲不变量，新增单调零过冲前段柔化曲线 `softenEntranceLeadingEdge`、柔和启动弹簧（`SHEET_SOFT_ENTER_STIFFNESS` / `FLOATING_POPUP_SOFT_ENTER_STIFFNESS`）及手柄舒展（`sheetDragHandleExpand`）、顶栏图标轻绽（`sheetHeaderIconBloom`）与分区错落入场（`sheetStaggeredSection`），全面覆盖「更多」抽屉、歌曲详情、音质/倍速/睡眠定时与下载弹窗。

### 优化 (Changed)
- **USB DAC 用户态独占引擎固件兼容、并发与低功耗深度加固（解决 [Issue #10](https://github.com/reneryi7/BreezeMusic-Android/issues/10)）**：
  - C++17 `usb_iso_engine` 升级 `32–40ms` 动态深度 ISO URB 管线（HS `16×16` / FS `8×4` 抗系统调度抖动）与 `150ms` 首包同步握手（`startCv_` + AltSetting 自动回落），新增暂停 3 秒自动进入 `pauseWakeCv_` 低功耗休眠、连续 32 包全失败熔断、poll 看门狗与 `300ms` URB 回收防内核 UAF（`findSlotByUrb` 校验回收指针并置空 `usercontext`）；
  - 完整补齐复杂 UAC1/UAC2 拓扑解析与厂商 Quirks：支持多 `Configuration` 精准匹配激活配置、Extension Unit (`0x09`) / Clock Multiplier (`0x0C`) / Clock Selector 内部可编程时钟优先、Mixer 拓扑播放支路与麦克风侧音 FU 隔离、USB 3.0 SuperSpeed Companion (`0x30`) `wBytesPerInterval` 精确覆写、Feedback IN 排在 OUT 之前的端点配对、全格式异步反馈（HS 1ms-frame 16.16 / HS 3B 10.14 / Full-Speed UAC2 如 Apple USB-C 3B 10.14）与严苛隐式反馈守卫（拦截单声道 48kHz 麦克风误判）；内置 Comtrue (`0x2fc6`) / Savitech (`0x262a`) `20ms` 控制延迟、`CLOCK_VALID` 探测、多级 FU 统一解静音、UAC2 `GET_RANGE` 2B STALL 回退、`0x8000` 静音边界处理与共享 `ch0/ch1` 低音量防反拉 0 dB 炸耳保护；
  - `UsbHostExclusiveSession` 引入故障熔断器隔离（`-ENOTSUP` 仅隔离对应采样率，硬件切流错误隔离设备防无限抢占震荡死循环），音量下发升级 `AtomicReference` 快照与原子打包 `pendingVolumeCmd` 消除跨线程撕裂，CMake 启用 `-fno-math-errno` 精简指令。
- **桌面悬浮歌词动态取色 100% 对齐播放页与 480ms OKLab 零分配溶色**：
  - 新增 `resolveDesktopLyricCoverColors`，将桌面悬浮歌词「封面随动（`DYNAMIC_COVER`）」与播放页内歌词逐比特对齐至确定性 `64×64` OKLab 3D K-Means++ 封面提取 + OKLCH 恒定色相可读色阶（`0.46f / 0.50f`），并联动全局「智能动态取色」开关；保持零字体描边与清透参数（`0.53f` 未唱透明度、活跃词辉光时暗影让渡 78%）；
  - 桌面歌词切歌色彩过渡升级为 **480ms 零堆分配 OKLab 插值**（`lerpOklabArgbZeroAlloc` / `rememberOklabAnimatedColorState`）消除互补色灰泥带；新用户默认「封面随动」且严格无损保留老用户历史配色，歌词设置重置默认同步恢复「封面随动」；关闭桌面歌词自动取消后台取色并延迟 `FloatingLyricOverlay` 动画状态分配降低后台开销。
- **播放页「更多」抽屉零卡顿接力与 120Hz 零重组治理**：
  - 将 `NowPlayingSheet` 模态浮层抽离为独立状态对象 `NowPlayingOverlayState` 与兄弟宿主 `NowPlayingOverlaysHost`，采用 `derivedStateOf` 门控单层共享暗幕（`shouldMountSharedScrim`）+ `withFrameNanos` 首帧对齐 + 快收接力弹簧（`spatialSheetFastHandoffExitSpring`）实现抽屉与二级弹窗零卡顿无缝接力；
  - 为大模态弹窗新增 `preferFastGpuLayerShadow` 纯 GPU 柔影规避首帧主线程 CPU `BlurMaskFilter` 尖峰；将「更多」抽屉、音质/倍速/睡眠定时弹窗与下载弹窗的选项背景动画色延迟至 `drawBehind` 绘制期读取消除 120Hz 组合期重组；下载弹窗改用 `collectAsStateWithLifecycle` 并通过 `withFrameNanos` 错峰延后音质富化。

### 修复 (Fixed)
- **修复 USB DAC 独占无声、DualDeck 漏路由、歌尾卡死、切流漏音与 Seek 竞态（解决 [Issue #10](https://github.com/reneryi7/BreezeMusic-Android/issues/10)）**：
  - 修复 Media3 `play() → configure()` 导致 `playRequested` 丢失的静默假活问题，将非车机 `DualDeckCrossfadePlayer` 全部 Deck 槽位均包装 `UsbRoutingAudioSink`（以 `primaryDeckFlag` 门控），并引入粘性 `pendingAudioTrackRebind`、`clockBaseFramesCompleted`（支持同格式无缝切歌）、`streamEpoch_` + 线程局部单写者 `localInFlightFrames`/`localCompletedFrames`（根治 Seek 旧帧污染、flush 竞态与歌尾永不结束）；
  - 修复故障/切流期间 `UsbRoutingAudioSink` 误吞帧导致高速跳歌的问题（改为返回 `false` 施加背压保位）与断开后向未配置 delegate 转发崩溃（`usbFaultedForConfig`）；移除 Kotlin 层抢先 `conn.setInterface` 与盲目抢占全部音频接口逻辑，退出时统一对全接口执行 `USBDEVFS_CONNECT` 完整归还内核驱动，并在归还后通过 `awaitKernelUsbAudioDeviceReady`（配 `isInsideReevaluateSerial` 防自取消）等待 `snd-usb-audio` 就绪彻底消除外放漏音。
- **修复云端 KTV 伴奏探活主线程网络 I/O 与快速切换竞态**：
  - 将 `probeAccompanyUrlAlive` 切入 `Dispatchers.IO` 并复用单例 `accompanyProbeClient` 连接池彻底杜绝 `NetworkOnMainThreadException`；为伴奏解析接入 `inFlightPlayback` 单飞去重、总超时限制与负缓存，并引入 `accompanyProbeRequestSeq` 防止旧探测 `finally` 块误清最新状态。
- **修复桌面歌词封面色板缓存投毒与播放页二级弹窗返回/旋转/拖拽异常**：
  - `NowPlayingSheet` 以封面 URL 强绑定 `extractedPaletteSnapshot` 推送给 `SystemLyricBridge`，杜绝切歌竞态下旧色板污染 `lastExtractedCoverUrl`；
  - 通过 `OverlaySheetDismissRegistry` 与统一 `!hasAnyModalOpen` 门控修复 6 个二级弹窗按系统返回键硬闪灭及漏拦方向传感器自动旋转横屏的问题；修复抽屉入场中途拖拽取消未恢复 `progress` 至 `1f` 及居中浮窗叠加双层 alpha 变淡的瑕疵。

---

## [1.8.1] - 2026-12-31

### 新增 (Added)
- **零第三方依赖纯 C++17 用户态 UAC1/UAC2 USB DAC 真独占引擎（手机版 / 平板版专属，解决 [Issue #9](https://github.com/reneryi7/BreezeMusic-Android/issues/9)）**：
  - 自研零第三方 C/C++ 库依赖的 Linux NDK `<linux/usbdevice_fs.h>` 原生等时传输驱动引擎（`libbreeze_usbdac.so`，严格遵循 `GPL-3.0`，开启 `-Wl,-z,max-page-size=16384` 原生兼容 Android 15/16/17 16KB 页对齐；Release 纯 64 位 `arm64-v8a` 压缩体积约 `100 KB`，**仅在接入并获授权后懒加载**，默认态零冷启/内存/线程开销；**车机独立版物理排除零体积增长、零 USB 权限**）。
  - 完整支持 UAC1/UAC2 原始描述符解析（Clock Source `0x0A` Layout 3 采样率范围探测、Feature Unit `0x06` 硬件音量/静音控制、最优 AltSetting 匹配）、约 `200ms` 无锁 SPSC RingBuffer、高优先级原生 ISO 推流线程（`PRIO -16`、8× 预分配 URB 与 16.16/10.14 异步反馈 `±2%` 钳位校准），在 Android 8.0–17 全机型绕过系统 AudioFlinger 重采样与通知音混音，实现真 24/32-bit 源码输出与 `44.1–384 kHz` 自动切换。
  - 新增 `UsbHostExclusiveSession`（Android 14–17 显式包名 `FLAG_MUTABLE` `PendingIntent` 权限弹窗、`RECEIVER_NOT_EXPORTED` 及按设备记录拒权状态防反复弹窗），退出独占自动切回 `AltSetting 0` 并通过 `USBDEVFS_CONNECT` **立即归还系统内核 `snd-usb-audio` 驱动**，关闭开关后无需重新拔插小尾巴即可恢复系统/微信声音。
  - **双模式切换与防炸耳硬件音量保护**：在「设置 → 播放与外设」与播放页 USB 快捷控制面板保留 **「硬件直管独占（推荐，绕过系统 SRC）」** 与 **「系统直连（保留来电/微信提示音）」** 双模式切换；首次接管默认按手机媒体音量比例映射并施加 `-12 dB` 安全起步上限，支持手机物理音量键平滑步进（`±5%`）调节 DAC 硬件音量，并提供默认关闭、开启需弹窗二次确认的 **「0 dB 满幅直出锁定（台放专用）」**。
- **睡眠定时「到点自动关闭应用」开关**：
  - 在播放页睡眠定时抽屉与「设置 → 播放与外设」同步新增「定时结束自动关闭应用」持久化选项，完整兼容倒计时与「播完当前歌曲后停止」双模式；到点后自动平滑停止播放、释放白噪音与系统桌面歌词并优雅结束后台服务与任务栈。
- **本地音乐、音乐云盘与听歌排行接入右下角悬浮定位按钮**：
  - 为本地音乐、个人音乐云盘与「听歌排行」页面统一补齐右下角实时毛玻璃悬浮「定位当前播放」与「返回顶部」按钮，听歌排行精准兼容 Top 3 领奖台偏移并同步三周期横滑时的顶栏滚动分隔线状态。

### 优化 (Changed)
- **USB 硬件独占并发稳定性与 120Hz 无阻塞控制专项加固**：
  - C++ 引擎引入 `std::shared_mutex` 保护 `writePcm`/`getStats` 音频热路径与 `configureStream`/`stopStream`/`closeDevice` 释放路径，彻底杜绝热拔出或中途关闭独占时的并发释放竞态；遇到 DAC 不原生支持的采样率直接返回 `-ENOTSUP` 平滑回落系统 `DefaultAudioSink` 重采样，绝不变调断播。
  - 将 `ACTION_USB_PERMISSION` 与热拔出广播处理通过 `goAsync()` 移出主线程，并为硬件音量滑块与物理音量键引入无阻塞最新值合并（Coalescing）后台派发通道；播放页双顶栏改为 `UsbPlayerTopBarUiSlice` 精确切片订阅，确保 120Hz 滑动与调音零卡顿、零冗余重组。
- **本地音乐与音乐云盘细节打磨**：
  - 本地当前播放曲目升级为动态音律柱（`PlayingAudioWaveIndicator`，暂停态自动停帧 0 FPS），本地与云盘左侧两位序号统一补齐 `tnum` 等宽数字防抖动；
  - 切换音质筛选或排序方式且列表已向下滚动时自动平滑回顶；补齐本地/云盘溢出菜单、搜索框占位、筛选/排序锚点浮窗及空态引导的极简英文文案。

### 修复 (Fixed)
- **根治 24-bit Hi-Res FLAC 在解码阶段被截断为 16-bit（解决 [Issue #9](https://github.com/reneryi7/BreezeMusic-Android/issues/9)）**：
  - 在 `PlaybackService` 开启 `DefaultAudioSink.Builder.setEnableFloatOutput(true)` 并构建零开销可切换 `UsbRoutingAudioSink`，使 `FfmpegAudioRenderer.shouldOutputFloat()` 返回 `true` 保留完整 24-bit 动态精度（熄屏 `OUTPUT_MODE_OFFLOAD` 与常规解码零退化）；USB 独占态下跳过 `ConceptMasteringAudioProcessor` 首帧软件防爆音乘算，确保自第 1 帧起 100% Bit-Perfect 直通。
- **修复全局错误提示横幅、拖拽排序行与全站浅色模式残留硬件阴影闪烁/泛灰**：
  - 将 `PlayerErrorBannerOverlay` 重构为 `ConceptSoftFloatingVisibility` + `conceptSoftPopupShadow` + 100% 不透明底色（`shadowElevation = 0.dp`），彻底消除淡入淡出末帧硬件阴影闪烁；
  - 修复自建歌单与歌单管理弹窗拖拽排序浮起行的半透明叠加硬件阴影伪影，并统一收口「我的」页名片、本地筛选胶囊、云盘操作条及高清封面预览残留硬件 `shadowElevation`；同步补齐多组三端单元测试回归守护。

---

## [1.8.0] - 2026-12-29

### 新增 (Added)
- **无圆点 AGSL 凝光彗星进度条重塑（`CometTailProgressBarEngine`）**：
  - 保留原版微风水滴双 Path 彗尾与星尘灵魂，融合零 `pow()` AGSL 凝光导光管（`CondensedLightWaveguideAgsl`）、硬件 `PLUS` / `SCREEN` 光学混合、追光波束与指尖微涟漪。
  - 移除传统实体头部圆点，改以克制微风四芒星芒（`buildFourPointMicroStarPath`）与未播玻璃管微透射（`forwardBleedShader`）点缀；拖动轨道高度保持精炼（`4.4dp → 6.8dp`），严守 `0-FPS` 门控与零逐帧对象分配。
- **日夜自适应「微风声羽」全新启动图标与真镂空单色层**：
  - 全面重绘「微风声羽」自适应矢量与全密度 WebP 传统图标（同步焕新开屏图标），新增完整 `drawable-night` 与 `mipmap-night-*` 夜间资源，原生响应系统浅色/深色自动切换。
  - 为 Android 13+ 主题图标新增 `evenOdd` 真镂空单色层（`ic_launcher_monochrome`），适配系统取色与动态桌面图标。
- **全站 5 处多选页面 120Hz 手指滑动范围连选（`ConceptDragRangeSelect`）**：
  - 在歌单详情、专辑详情、本地音乐、个人音乐云盘与云盘上传选曲 5 大多选场景全面接入 `conceptDragRangeSelectHost`。
  - 支持正向/反向滑选、不松手反向回撤取消、自动跳过不可选条目（如未入库云盘项）以及手指靠近列表上下边缘时的平滑加速自动滚屏。
- **全站 14 处 Tag 栏四梯队零 FBO 翻页动效与 3D 队列惯性重构**：
  - 新增分级翻页动效修饰符（`ConceptPagerMotionStyle` / `conceptPagerPageMotion`：`BREEZE_DEPTH`、`CONSOLE_PRECISION` 等四梯队零 FBO 方案），覆盖听歌排行、新歌速递、搜索、灵感歌单、巅峰榜、歌手详情、音效中心、本地/云盘及登录页（替换旧 Material `TabRow` 为统一 `ConceptSlidingCategoryTabs`）。
  - 重构发现页 3D 最近队列卡组（`RecentQueuesDeckSection`）手势物理：引入 `VelocityTracker` 甩卡惯性（轻快甩翻 1 张、高速大甩顺滑跨 2 张、`resolveDeckFlingTarget`）及严守 `±0.28` 卡位上限的首尾橡皮筋阻尼（`applyDeckRubberBand`）。

### 优化 (Changed)
- **全仓 22 个超大生产文件模块化重构与公共辅助函数去重**：
  - 将超过 `1,500–4,600` 行的 22 个核心大文件（覆盖动态背景/AGSL、播放页视觉与彗星进度条、`PlaybackService`、64-bit DSP/PEQ、推荐引擎、发现策展/榜单、设置分区、库/云盘详情及核心 ViewModel）系统性拆解为 **42 个职责单一的高内聚子模块**（全仓生产代码 `0` 个 `≥2,000` 行超大文件）。
  - 合并统一多处重复工具函数（`formatBytes`、`formatCompactCount`、`isResourceLevel1PreviewCandidate`、`sleepBackoffQuietly`、`normalizeSongKey`），清理冗余局部变量与参数，优先命中零反射 `FastModelTypeAdapters` 查找并精简压缩 AGSL 着色器字面量。
  - 升级 `TestSourceModuleReader` 跨拆分模块源码读取支持，并新增 `UxInteractionUpgradeRegressionTest` 专项回归套件（全仓共 43 组测试套件全量通过三端校验）。
- **三端正式签名 Release APK 包体深度再瘦身（`-3.62% ~ -5.11%`）**：
  - 引入纯音频 Media3 容器提取器工厂 `AudioOnlyExtractorsFactory`（仅实例化 8 款音频提取器并断开默认视频/字幕/图片解析器强引用，供 R8 完整裁剪无用解析器并加速起播嗅探）。
  - 仅在 Release Kotlin 编译任务剥离参数/调用/接收者非空断言，并在 `proguard-rules.pro` 补齐 `ComposerKt` 追踪标记与 `kotlin.jvm.internal.Intrinsics` 精简规则；打包规则排除 `**/*.kotlin_builtins`、`META-INF/CHANGES` 与 `META-INF/README.md`。
  - 车机独立版新增 `app/src/car/res/raw/keep.xml` 显式剔除闲置的 2×2 / 4×1 / 4×4 手机小组件布局与预览资源，并对 4 张桌面小组件 WebP 预览图重新有损/无损权衡编码（三端包体由 `v1.7.0` 进一步压缩至手机约 `5.98 MB`、平板约 `5.96 MB`、车机约 `4.55 MB`）。
- **自建歌单拖拽排序手势升级**：
  - 将歌单排序拖拽手柄移至单曲行右侧（更贴合单手握持操作）并新增整行长按拖拽（`detectDragGesturesAfterLongPress`），优化拖拽提示文案与防误触手感。

### 修复 (Fixed)
- **修复「我的」页已购专辑与单曲冷启动未同步及空缓存锁死**：
  - 在 `LibraryViewModel` 新增 `purchasedAssetsLoading` 状态流与 `refreshPurchasedAssets(force)`，「我的」页冷启动自动拉取已购资产，并在 `PlaybackHistoryRepository` 禁止将空列表写入内存缓存以防止弱网首次空读锁死后续展示。
- **修复详情页顶栏滚动过渡期间跑马灯与播放胶囊互相挤压跳动**：
  - 拆分 `DetailTopBarCollapsedPlayPill`（采用 `expandHorizontally` + `withFrameNanos` 帧同步平滑展开）并与歌单、专辑及每日推荐页顶栏跑马灯标题宽度彻底解耦。
- **修复电台广场与全站可滚 Tag 栏首尾项居中偏移**：
  - 以 `computeCenteredTabScrollTarget` 替换旧版易错的 `rowWidthPx - scrollState.maxValue` 视口反推公式，修复零视口与首尾边界居中错位，并为电台广场与可滚 Tag 栏补齐 1:1 滑动预偏（`swipePreviewOffsetProvider`）。

---

## [1.7.0] - 2026-12-27

### 新增 (Added)
- **纯 Kotlin 系统级 USB DAC 源码独占播放（`UsbExclusiveAudioManager`，手机版 / 平板版专属，车机独立版物理隔离）**：
  - 零 NDK 实现外接 USB DAC 独占播放：Android 14+（API 34+）通过 `AudioManager.getSupportedMixerAttributes` 与 `setPreferredMixerAttributes` 请求 `MIXER_BEHAVIOR_BIT_PERFECT` 硬件源码直通，Android 8–13 或未开放 HAL 机型平滑回退「USB 高精度直连」并透明展示当前硬件能力与协商参数。
  - 独占生效期间自动非破坏性旁路 64-bit DSP 音效、音量均衡、双轨交叉淡入淡出与熄屏 Audio Offload，拔出外设或关闭开关瞬时无感恢复；串行化回调队列、优先立体声硬件候选配置并内置 `48ms` 防爆音热切换重载。
  - 播放页顶栏新增 USB DAC 独占/直连快捷胶囊与独立控制抽屉（`UsbExclusiveQuickControlSheet`），设置入口收归「设置 → 播放与外设」（同步支持设置搜索直达），并在 `phone` / `tablet` 清单声明 `MODIFY_AUDIO_SETTINGS`（`car` 变体隔离）。
- **酷狗官方音效中心、513 频点 64-bit 分段 FFT 立体声卷积引擎与独立二级「调音台」**：
  - 新增 `KugouOfficialEffectsApi`（对接官方分类与认证社区调音，包含 `classify=6` 热门耳机型号专区：AirPods、FreeBuds、Buds、XM 系列等）与 `OfficialEffectAssetStore`（支持 `.irs`/`.wav` 脉冲响应与 814 字节 `ViPER4WindowsX` `.vpf` 声学参数解析及 `≤20MB` 有界 LRU 磁盘缓存）。
  - 自研纯 Kotlin 零依赖 64-bit 均匀分段重叠保留 FFT 立体声卷积引擎（`PartitionedFftConvolver`，UPOLS，`B=512 / N=1024`），采用双声道实信号打包复数 FFT（`L+jR`）与 513 频点 Hermitian 半谱（算力与 FDL 内存均压降约 `50%`），支持高采样率自适应分区上限、`16ms` 截断半余弦淡出窗、相位对齐逐样本 `wetMix` 斜坡、动态 `0/1/2` FDL 池预算及实时音频线程零 LOS 堆分配；禁用官方音效即释放约 `4.7MB` IR 内存。
  - 扁平化重构音效中心并恢复直观色彩分区控制台：主 3 栏升级 `HorizontalPager` 1:1 滑动胶囊，二级分栏改为零 FBO 水平滑移（实机 Skia GPU 显存由 `157MB` 降至 `21–35MB`，`-78%～-86%`、掉帧降幅超 `30%`）；独立拆出二级「调音台」（`SoundEffectTuningScreen`）明确区分「声场调音」二次修饰与「参数均衡」自制音效工坊。
- **OKLab 三维 K-Means++ 封面取色与恒定色相 OKLCH 色阶引擎（`CoverPaletteExtractor` / `CoverColorRolesEngine`）**：
  - 彻底取代旧版 24 桶 HSV 直方图，升级为确定性 `64×64` OKLab 三维 K-Means++ 聚类（`K=10`）：引入低饱和黑白灰银碳色忠实通道、色域相对色度保持、反橄榄绿暗黄网格矫正、纵向空间主副色对齐及 OKLab 双簇沉浸边缘取色模式。
  - `CoverTonalPalette` 升级为恒定色相 OKLCH 色阶派生与 C1 连续低色度保持（消除 `0.04→0.48` 饱和度悬崖），坚守 13 阶单调性与 WCAG AA+ 对比度，并统一沉浸渐变封面深色模式强调色、顶栏与快捷抽屉色彩角色。
- **全站独立详情页头图、定制炫彩亚克力专辑盒与特殊歌单舞台焕新（`DetailPageVisualTokens` / `AlbumJewelCaseArtwork`）**：
  - 歌单与专辑详情页升级全出血沉浸头图、滚动渐显跑马灯标题、定宽下拉简介浮层、放大版 `64dp` 居中播放光球（配紧凑 `36dp` 侧边功能胶囊，自建歌单直达编辑）与实时毛玻璃多选操作坞，去除顶栏冗余插队/分享干扰。
  - 专辑详情页新增定制亚克力透明唱片盒（`AlbumJewelCaseArtwork`）与封面色炫彩极光光碟（静态沟槽与盒体抽入 `drawWithCache` 并配合零分配扫光反射）及头部专属渐变层次。
  - 每日推荐重塑为居中 3 卡立体专辑舞台 + 磨砂日期胶囊 + 纯图标随机控制；「我喜欢」与「最近播放」分别升级竖向画廊与对称横向回声真实封面叠卡舞台；官方巅峰榜升级大气头图、剔除非可播/有声书榜单并回填原创榜前 3 首预览。
- **横竖屏封面/背景样式完全解耦持久化与四大动态背景美学跃迁**：
  - 横屏封面样式与沉浸横屏背景样式彻底脱离竖屏 `coverStyle` 独立持久化，横屏播放页常驻背景风格切换入口。
  - 沉浸渐变歌词/横屏背景新增虚化封面薄雾面纱（Mist Veil）、OKLab 深丝绒遮罩、0-FPS 门控缓动云雾与缓存防色带微粒；**流体极光**新增丝绸焦散脊线、低频微呼吸与 IGN 蓝噪抖动；**律动光晕**新增 `SCREEN` 光学日冕、精简波环层次与拖尾冲击波；**暗夜星尘**升级银河 AGSL 着色器、四角星芒与高频星光闪烁。
- **单次测量平滑折叠容器与听歌排行翻页升级**：
  - 在 `MotionTokens.kt` 新增 `ConceptSmoothCollapsible` 与 `ConceptSmoothHeightSwap`，以单次测量高度 + 临界阻尼弹簧消除搜索栏、底部面板及设置项展开/收起抖动；听歌排行（`ListenRankScreen`）升级为 `HorizontalPager` 同步指示器并默认定位「最近一周（`WEEK`）」。

### 优化 (Changed)
- **沉浸薄雾零帧分配、AGSL/异步精灵、Audio Offload 保护与 16 屏生命周期采集升级**：
  - `ImmersiveFadeCoverStage` 引入 `ImmersiveMistVeilDrawPool` 彻底消除逐帧 `Brush`/`Shader` 分配，叠加 `1/4` 缩放镜像模糊 `RenderEffect`、`derivedStateOf` 挂载门控与 `30/24 FPS` 薄雾节拍，并在 `MainGlobalOverlaysHost` 对齐预热缓存键（`_mist_s256` / `_mist_s48`）杜绝重复 `400×400` 解码。
  - 化简流体极光与暗夜星尘 AGSL 数学公式（代数幂与平方距离），将律动/星尘精灵烘焙卸载至 `Dispatchers.Default` 并复用常量白/暖精灵，缓存 `DetailCenterPlayOrbButton` 径向光晕。
  - 同步 `AudioRhythmTelemetry` 引用计数并拆分 `urgentOffloadExit`，避免在流体极光/暗夜星尘下唤醒时误拆活跃硬件 Audio Offload；全站 16 个核心 UI 界面统一升级至 `collectAsStateWithLifecycle`，并把全站缓存接入 `onTrimMemory` / `onLowMemory`（保留 `UI_HIDDEN` 热封面色板）。
- **歌单/专辑资源评论区能力对齐与并发限流**：
  - `KugouResourceCommentsApi` 与 `ResourceCommentsScreen` 对齐歌曲主评论体验，支持热评/最新排序与每页前 4 条含回复评论的楼中楼一级回复并发预览预取；榜单预览回填接入 `Semaphore(3)` 限流并加固评论页协程与状态回收。
- **统一全路由迷你播放条转场与三端回归测试扩充**：
  - 统一底栏与悬浮迷你播放条在全部二级详情页（含账号/登录页）的入退场滑动转场，同步补齐官方音效与 USB DAC 的 R8 混淆保留规则与 Compose 稳定性白名单，并新增 `OfficialSoundEffectsAndConvolverTest`、`UsbExclusiveAndCommentsParityTest` 与 `ComprehensiveOptimizationRegressionTest` 3 组专项测试套件。

### 修复 (Fixed)
- **彻底消除全站深浅主题滚动态顶栏底色加深与局部割裂**：
  - 重构 `ConceptScrollAwareTopBarContainer` 并新增 `ConceptStageBackgroundMetrics` + `drawSeamlessConceptStageTopSlice`，滚离顶部后按宿主舞台尺寸逐像素裁切叠加同源背景切片遮挡滚过内容，移除旧版 `0.90f/0.94f` 纯色加深矩形，覆盖「我的」、搜索页（结果分栏态自动去除冗余分隔线）、灵感歌单、歌单/专辑单栏详情及评论三层页面。
- **修复列表循环切歌双跳、倒切死锁与连点快切索引漂移**：
  - `REPEAT_ALL` 手动切歌改为显式 `player.seekTo(nextMediaIndex, 0L)` 彻底根除双跳；跳过跨曲 `onPositionDiscontinuity` 过早触发 `syncPlayer()` 以维持连续预取；修复列表循环倒退切歌死锁与无版权曲目跳过反向保持，新增 `650ms` 已派发 `mediaId` 宽限守卫与快切乐观索引同步。
- **修复自动连播评论数角标失效、HTTP 限流误归零与详情页渲染边界瑕疵**：
  - 修复曲目自动连播后评论数角标不刷新问题，区分 HTTP 429/5xx 故障与真实 0 评论并合并有界缓存；修复歌单头图 `DstIn` 视差接缝、根作用域动画颜色重组、弹窗锚点/多选 `freezeBackdrop` 及切榜残留旧曲目泄漏。

### 安全 (Security)
- **官方音效资产下载逐跳白名单防越域与 USB 音频权限三端隔离**：
  - `OfficialEffectAssetStore` 加固离线守卫、单文件 `2MB` 上限、逐跳 `*.kugou.com` 域白名单防重定向越域、可取消网络请求及「先解析校验、再原子落盘」缓存策略，接入车机上下车状态快照与统一缓存清理。
  - `MODIFY_AUDIO_SETTINGS` 仅在手机与平板变体清单按需声明，车机独立版继续保持物理隔离零冗余权限。

---

## [1.6.3] - 2026-12-22

### 优化 (Changed)
- **歌单版本指纹持久化与全链路按需跳过（解决 Issue #7 大歌单高频同步流量问题）**：
  - 为 `Playlist` 新增 `listVersion`（解析 `/v7/get_all_list` 中的 `list_ver`）与 `updateTimeSec`（`update_time`）字段，并同步扩展零反射 `FastModelTypeAdapters.playlistAdapter` 稀疏持久化（100% 兼容历史缓存）。
  - 在 `DiscoverLocalCache` 中新增轻量持久化同步戳 `PlaylistSyncStamp`，并在 `LibraryViewModel` 构建统一的 `shouldSkipPlaylistFullSync` 决策矩阵：冷启动 `loadMusicLibrary(forceRefresh = false)`、`refreshPlaylistsOnly()` 及反复进出普通歌单 `loadSectionSongsOnly("歌单:...")` 在云端版本与曲目数未变（含屏蔽槽位精准对齐）时 **0 网络请求直接秒开**，跨端增删/替换曲目或用户手动下拉刷新（`forceRefresh = true`）则立刻精准回源。
- **大歌单同步增量元数据复用与 `privilegeLiteObjCache` 防 LRU 抖动**：
  - 新增 `PlaylistTrackReuseIndex` 与 `enrichPlaylistPageIncremental`，贯通私有云 `/v4/get_list_all_file_v3`、`/pubsongs/v2/get_other_list_file_nofilt`、备用通道及拖拽排序回拉全链路透传 `existingTracksHint`；同步数千首大歌单时，已命中本地 SWR 快照且曲目/专辑兼容的旧曲目 100% 复用已有音质与专辑元数据，**仅对新增/未富化曲目调用 `/v2/get_res_privilege/lite` 与 `/kmr/v2/albums`**。
  - 将 `privilegeLiteObjCache` 容量由 `2,500` 扩至 `5,000`（后台温和裁剪至 `256`），且全局 LRU 仅按直接响应主 `hash` 与请求 `hash` 建索引，不再将单曲全部 `relate_goods` 塞入全局缓存，彻底根除千首歌单单次扫描即发生缓存雪崩抖动与跨专辑共享 FLAC 串味。
- **蜂窝移动网络抑制投机性下一首预缓存流量**：
  - 抽出统一的 `PlaybackCoordinator.isOnMeteredCellular()` 检测逻辑；手机版与平板版处于纯蜂窝移动网络时自动跳过下一首 `512KB–1MB` 投机性音频流头预缓存，避免高频切歌或播完即停场景浪费移动流量（Wi-Fi/以太网秒切与车机版 `2–8MB` 防隧道断流预缓存保持不变）。

### 修复 (Fixed)
- **彻底移除单曲收藏红心后全量重拉「我喜欢」歌单的流量风暴**：
  - 新增 `addSongToPlaylistDetailed` 直接解析 `/v6/add_song` 返回的 `fileid` 与 `list_ver`；`LibraryPlaylistCrudExt.toggleFavoriteImpl` 收藏成功后即时回填并同步更新本地快照与同步戳，彻底移除原先每次点红心后后台全量拉取整张「我喜欢」曲目的冗余请求。
- **修复缺失 `fileId` 删歌触发整表全量拉取与元数据富化**：
  - 新增 `resolveCloudPlaylistFileIdsLightweight`，在单删与批量删除缺失 `fileId` 曲目时不再调用 `userPlaylists()` 或触发 `enrichSongsPrivilegeLite`，直接请求 `/v4/get_list_all_file_v3` 探测第 1 页获知总页数后从末页倒序扫描并即刻早停。
- **消除 `LibraryViewModel.loadMusicLibrary()` 查看云端歌单时的双发并发全量拉取**：
  - 移除 `userPlaylists()` 之前提前并发启动的 `extSongsDef`，改为拿到云端歌单归属后按需单路径拉取（仅在主链路返回空时回退备用通道），并新增 `PlaylistTrafficOptimizationTest` 专项回归测试套件覆盖三端验证。

---

## [1.6.2] - 2026-12-16

### 新增 (Added)
- **真·双轨等功率 48kHz DSP 交叉淡入淡出（`DualDeckCrossfadePlayer`）**：
  - 彻底替代旧版单播放器顺序淡变，引入双 Deck（主/副 ExoPlayer）真正重叠混音架构，并在 `ConceptMasteringAudioProcessor` 内执行 48kHz 采样级等功率余弦/正弦 DSP 包络交接。
  - 自动跨曲交叉默认关闭（`0s`），支持 `0–12s` 自定义时长，并新增独立的「手动切歌平滑交叉（`1000ms`）」开关；内置 `260ms` AudioTrack 硬件缓冲提前对齐、`420ms` 静音排空尾段防爆音、`150ms` 快连切/Seek 急速压零收尾与短曲自适应缩放，严格排除同曲切音质、断点续播、单曲循环、副歌速刷及播完定时停止场景。
  - 副 Deck 实施 `6MB` 内存缓冲硬上限（较主 Deck 削减 `81%`）、距交叉点前 `5s` 按需装填、`7s` 纯后台预解析及暂停/空闲 `45s` 或 `onTrimMemory` 自动销毁回收；默认 `0s` 关闭时 100% 恢复原有息屏硬件 Audio Offload 节能路径，新增 `TrueCrossfadeEngineTest` 回归测试。
- **手机版 / 平板版极简英文界面与系统级应用语言同步（`AppLanguageManager`）**：
  - 新增零 AppCompat 依赖轻量 `AppLanguageManager`，支持「跟随系统 / 简体中文 / English」三模式：Android 13+（API 33+）配套 `phone` / `tablet` 专属 `locales_config.xml` 与系统 `LocaleManager` 双向同步，Android 8–12（API 26–32）通过 `SharedPreferences + attachBaseContext` 本地化。
  - 覆盖导航栏、发现页、音乐库、搜索、沉浸播放页、弹窗抽屉、设置中心与同义词搜索目录、账号页、桌面小组件及 `values-en/strings.xml` 等高频核心界面；英文模式下自动隐去装饰性中文副标并针对 `1.2×` 大字体防截断优化；车机独立版（`car` flavor）全路径物理锁死纯中文（R8 自动裁剪英文分支），新增 `AppLanguageManagerTest`。

### 优化 (Changed)
- **全新「三气团液态丝绸」流体极光引擎与 API 33+ 硬件降采样 AGSL（`NowPlayingAmbientBackgroundEngine`）**：
  - 迁移并融合桌面端 BreezeMusic Desktop 的「2 主 + 1 辅」三核心液态丝绸流体美学，无缝衔接 Android 端封面取色器与 `680ms` 双槽 OKLab 平滑溶色引擎；构建 C1 连续 Softmax 偶遇交融力场、群体质心锚点防偏角护栏、`π` 对称椭圆主轴平滑追踪及速度门控拉伸变形，彻底消除形态跳变与甩尾翻转。
  - API 33+ 新增 `FluidSilkAgslRendererApi33`，通过复用低分辨率离屏 `RenderNode`（短边 `224px` / 省电与车机 `160px`）运行 Quintic C2 值噪声 FBM 域扭曲、`smin` 元球融合、平滑核心并集与软拐点暗部保护；API 26–32 提供视觉同构的 3 气团 Canvas 回退路径，暂停静泊及暂停态切歌溶色结束后自动回落 `0 FPS`，并扩充 `InterludeAndAmbientBackgroundTest` 300 秒逐帧演化与停帧校验。
- **深化浅色模式水彩舞台底色层次（`Theme.kt`）**：
  - 提升浅色主题预烘焙水彩底图 `getOrBakeConceptStageBg` 的蓝/薰衣草/青/蜜桃四色扩散半径与透明度（`0.18→0.28`、`0.14→0.22`、`0.12/0.08→0.24/0.16`），增强日间画布温润质感与空间层次。

### 修复 (Fixed)
- **统一竖屏封面页与横屏播放页逐字歌词流光规格并消除光晕裁切瑕疵**：
  - 将 `ImmersiveFadeCoverStage`、`NowPlayingPortraitSections` 与 `LandscapePlayerPage` 逐字歌词流光规格统一由 `COMPACT_IN_APP` 升级至与独立歌词页一致的 `LyricMotionSpec.DEDICATED_PAGE`，解除外层紧贴矩形裁切并启用 `ModulateAlpha`；对超长 ≥3 行滚动歌词按滚动边界动态保留 `18dp` 辉光缓冲，根除逐字光晕被硬切出方框的瑕疵，新增 `LyricGlowUnificationTest` 回归测试。
- **移除智能取色开关胶囊与底部/侧边导航滑块描边线**：
  - 移除 `PlayerMoreControlSheet` 智能取色开关胶囊的 `BorderStroke` 描边与 `BottomNavBar` 手机/平板导航胶囊的 `1dp` 描边线（改以纯粹色阶与渐变层次分离），并同步在 `UiAlignmentRegressionTest` 补充无边框回归守护。

---

## [1.6.1] - 2026-12-11

### 新增 (Added)
- **评论区全三层与资源评论页动态封面配色（`CommentThemePalette`）**：
  - 遵循低饱和克制阅读井（*Dynamic Chrome, Low-Chroma Neutral Reading Well*）原则，为歌曲主评论、楼中楼、多级对话以及专辑/歌单资源评论页（`ResourceCommentsScreen`）构建深浅双模式动态封面配色体系与预烘焙氛围画布，同步保障长阅读正文与交互强调色满足 WCAG AA+ 对比度（关闭动态取色时自动回落品牌概念蓝）。
  - 扩展 `ConceptScrollAwareTopBarContainer` 支持自定义滚动态底色与分隔线；展开歌曲更多菜单时在后台 IO 预热封面取色缓存，配合 `resolveCachedCoverPaletteSync()` 实现进入评论页 `0ms` 同步命中动态色板。
- **播放页弹窗与浮层全量动态封面取色适配**：
  - 为歌曲详情（`SongDetailSheet`）、定时关闭（`SleepTimerDialog`）、倍速与升降调（`SpeedPitchDialog`）及歌曲下载弹窗（`SongDownloadDialog`）统一接入基于 `CoverColorRoles` 的不透明三段渐变底面、`conceptSoftPopupShadow` 柔影、动态主题化图标/开关/滑块/徽章与等宽数字排版，覆盖深浅主题 WCAG AA 对比度校验。
- **灵感歌单交互选择器与独立排序弹窗**：
  - 在独立「歌单」分栏新增锚点式排序弹窗（最热 / 推荐 / 最新），并在场景歌单页新增全出血场景分类选择抽屉与分组子标签选择浮层，同时将顶栏副标题与场景上下文提示行联动至当前激活子标签。

### 优化 (Changed)
- **680ms 双槽 OKLab 动态背景溶色与 480ms 界面色彩平滑过渡**：
  - 全部 4 款播放页动态背景（封面虚化 / 流体极光 / 律动光晕 / 暗夜星尘）统一在 Draw-Phase 内执行 `680ms`（减弱动态下 `120ms`）双槽 OKLab 平滑溶色并预分配每帧溶色缓存槽，暂停态与封面虚化过渡完成后自动停帧回归 `0 FPS`。
  - 新增 `480ms` `rememberOklabAnimatedColorState` 与 `rememberAnimatedCoverColorRoles`，覆盖播放页强调色、`ImmersiveFadeCoverStage`（`drawBehind` 读取减少重组）与 `PlayerMoreControlSheet` 切歌过渡。
  - 新增色彩过渡期渲染缓存与降载优化：通过 `CometTailNativeRenderCache` 复用彗星拖尾原生渲染对象、解耦黑胶唱机静态阴影绘制，并对圆角封面棱镜流光框进行更新节流（封面取色算法继续沿用稳定版对角三区 RGB 均值 + 24 桶 HSV 色相直方图方案）。
- **播放页辅助面板视觉细节统一**：
  - 精修 `PlayerMoreControlSheet`、`LyricSettingsDialog`、`ArtistSelectionFloatingDialog` 与 `PlayQueueBottomSheet` 横屏关闭按钮，补齐次级封面强调色渐变、分层 tonal 卡片/插槽、滑块刻度与统一 `32dp` 圆形关闭按钮；`SongDetailSheet` 详情项值支持右对齐最多 2 行完整展示。
- **灵感歌单载荷压缩、场景歌单本地秒排与筛选体验优化**：
  - 精选歌单请求启用 `withsong=0` 去除画廊卡片冗余预览曲目，单页响应体由约 `175KB` 缩减至约 `32KB`（`-81%`）。
  - 场景歌单按 `(sceneId, tagId)` 共享缓存池实现 `0ms` 本地即时重排；均衡跨分类快捷频道排布、精简末尾分类入口文案并附带激活态小圆点指示；将 L1/L2 横滑拦截延伸至筛选条，切换分类/子标签/排序自动滚回顶部，并清除 `24.dp` 抽屉多余 `shadowElevation`。

### 修复 (Fixed)
- **修复灵感歌单分类空列表、分页截断、场景子标签杂乱与封面异常**：
  - 构建「概念版 `3116` → 标准版 `1005` → 免登录公开 CDN `mobilecdnbj.kugou.com/api/v3/tag/specialList`」三级回退链路，对齐 `clienttime` 与设备参数、兼容 `global_specialid`，并补齐精选歌单与音效歌单真实分页，解决部分分类返回空列表问题；同步归一化精选歌单排序参数（最热 `1` / 推荐 `3` / 最新 `5`）。
  - 结构化清洗并合并场景子标签（优先带标题内容区块、吸收官方场景「全部」池、消歧子分组「全部」文案、剥离促销日期戳与 SEO 堆砌词、为标签行补充简短限定前缀），移除 `.take(3)` 硬截断并升级为全覆盖多分组游标分页；补齐缺失主题类型映射（`years` / `persona` / `issiues`）并优先展示生效中的 `show_tm` 时段内容。
  - 歌单封面统一复用 `imageUrl()`（保留 `*.bssdl.kugou.com` HTTP 兼容并修正场景接口 `mobileservicebssdl.kugou.com` 缺点的域名拼写错误），场景分类优先采用全出血 `bg_pic` 替代白边 `pic`。
- **修复清空播放队列后底部导航栏消失与播放页意外重开**：
  - 通过 `resolveEffectiveNowPlayingVisible` 统一推导有效播放页激活态 `isNowPlayingActive`（`showNowPlaying && hasCurrentSong`），新增 `dismissNowPlayingForEmptyTrack()` 同步复位播放页与重开标记；退场动画期间缓存 `lastActiveNowPlayingSong` 防止内容闪烁，拦截空曲目下的 reopen / `playSong` 过渡，关闭孤立空评论浮层，并按 `entryId` 隔离详情路由子抽屉归属。
- **修复播放页退场越界色层与色跳瑕疵**：
  - 在 `NowPlayingSheet` 退场期间强制 `graphicsLayer` 裁切并按完整物理高度执行下滑收起，背景 `AnimatedContent` 挂载硬件 Scissor `clipToBounds()` 并于画布层追加 `clipRect()` 边界裁切。
- **加固灵感歌单分页加载锁释放与低内存缓存回收**：
  - 在 `HomeViewModel` 的 3 个分页加载入口（`loadTopSpecialPlaylistsPage`、`loadSoundEffectPlaylistsPage`、`loadScenePlaylistsPage`）中，将 `try / finally` 外提至写入 `inFlightCurationLoadMoreKeys` 后立即包裹 `withContext(Dispatchers.IO)`，消除协程调度取消窗口导致的分页锁泄漏。
  - 在 `ConceptAnchoredPopup` 提供线程安全的 `clearBakedSoftShadowCache()`（仅清表不调用 `Bitmap.recycle()`，避免影响正在引用的渲染贴图），并接入 `ConceptMusicApp` 的显著内存压力回收分支与 `onLowMemory()`（常规 `TRIM_MEMORY_UI_HIDDEN` 保持热缓存不清空）；`MusicApiRepository` 同步在全量清理与轻量裁剪路径中分别清空或裁剪 `sceneSubTagCatalogCache`（上限 8 条）。

---

## [1.6.0] - 2026-12-10

### 新增 (Added)
- **FFmpeg Hi-Res 混合音频软解扩展与硬件 Audio Offload 协同**：
  - 集成 `org.jellyfin.media3:media3-ffmpeg-decoder:1.3.1+2`，彻底根治部分 OEM 机型（尤其 Android 8–12）硬解 24-bit Hi-Res FLAC / APE / ALAC 时的 Codec2 崩溃；实施按格式与系统版本智能路由（Hi-Res FLAC/APE/ALAC 及 API ≤ 31 FLAC 走 FFmpeg，标准 MP3/AAC/Opus 及 API 32+ 16-bit FLAC 走 MediaCodec 并配合零拷贝 DSP 旁路与防抖息屏 Audio Offload）。
- **全新全屏无界「沉浸渐变」封面样式、精密黑胶唱机重塑与横屏黑胶开关**：
  - 新增 `CoverStyle.IMMERSIVE` 全屏无界沉浸渐变封面样式，上下柔雾融色无接缝衔接、深浅封面自适应前景与状态栏、融入微风双色几何图标与 WCAG AA `CoverColorRoles` 动态色彩角色，并支持背景特效显隐平滑联动。
  - 重构 `MasterVinylTurntableView`（基础盘径增至 `304dp`，跨手机/平板/车机响应式适配）：预烘焙 `768×768` 微沟槽、音轨间隔、死蜡带与静止各向异性蝴蝶结折光；以正超距切线几何（`22.8°` 偏角 + 余弦定理精准循迹）重做 S 型拉丝钛合金唱臂、机加工唱头壳与高度联动羽化投影，并新增横屏黑胶模式开关与抬臂滑动切歌。
- **零依赖 OKLab AGSL 实时毛玻璃引擎（`ColorOsFrostedGlass`）**：
  - 基于原生 `RenderNode + RenderEffect` 与 Android 13+ 零幂次向量化 OKLab AGSL 着色器自研实时毛玻璃，内置 60Hz 源合并、22ms 尾帧稳定与全局沉浸浮层冻结门控，全面覆盖底部导航栏、迷你播放条、批量多选操作坞及全站「回到顶部 / 定位当前播放」悬浮按钮。
- **蓝牙四分类智能路由、锁屏/流体云实时歌词与双风格桌面小组件重做**：
  - 新增 4 类蓝牙音频设备智能分类引擎（车机 / 耳机 / 音箱 / 手表），支持无打扰自动切入车载模式与一键覆盖、全蓝牙通用 AVRCP 歌词（自动排除手表延迟偏移）。
  - 适配 ColorOS 16 等系统锁屏/流体云 `MediaMetadata.title` 实时逐行歌词（含 KRC 词界切分、过滤前奏版权套话、息屏自动还原歌名与歌词设置页一键开关）；通知栏与流体云统一「双向同步红心收藏 + 三态桌面歌词/解锁」控制，Android 8–12 五键对称排布。
  - 彻底重做四规格桌面小组件双差异化美学风格：**「液态杂志」**（全出血海报 + 柔雾玻璃 + 4×4 纯音乐居中大封面）与 **「轻盈水彩画廊」**（宣纸云团 + 倾角明信片叠卡 + 4×4 诗意大字引号歌词），支持单组件独立配置、小组件工坊一键预设、全矢量图标与 RGB_565 Bayer 抖动，车机 4×2 独立隔离渲染。
- **新一代端云混合推荐引擎、70 席精选电台与独立「灵感歌单」页面**：
  - 推荐引擎升级定向多语种多通道召回、14 天半衰期折扣 Thompson Sampling（`BetaBanditArm`）、跨语种单跳扩散、4D MMR 多样性间隔与可解释无边框推荐理由胶囊；新增默认开启的私人 FM「自动续杯」开关（跨设置/抽屉/车机同步）、内联三模式抽屉头及净盘重置长期口味画像能力。
  - 随心听电台广场扩充至 **8 大分类 · 70 席精选高频官方电台**（配 4 层纯净度守卫与跨重启轮转持久去重）；发现页新增「精选 / 场景」纯封面画廊与独立 **「灵感歌单」（`InspirationPlaylistScreen`）**，官方巅峰榜扩充至 **65 席（61 席可播）** 并恢复 5 大分类、6 年历史期数回溯与排名趋势。
- **设置中心顶部同义词实时搜索与信息架构精简重构**：
  - 将设置中心由 13 项卡片整合为 3 组 11 项 M3 分组结构（合并倍速/定时/过渡至「播放与外设」、将问题反馈归入「关于与反馈」子页、歌词设置重排为 `2×2` 网格），新增顶部无边框同义词实时搜索、面包屑预览与自动滚动直达定位。

### 优化 (Changed)
- **全栈冷启动提速、零反射稀疏序列化与 ART Baseline Profile**：
  - 为 15 个高频核心模型编写零反射流式稀疏 `FastModelTypeAdapters`（JSON 体积 `-65.2%`，解析提速 `4.30×`，100% 兼容历史缓存与安全清洗）；移除未使用的 Retrofit 依赖，内置 ART `baseline-prof.txt` 与 `androidx.profileinstaller`。
  - 消除冷启动主线程 KeyStore TEE 解密、5 次 Binder IPC、同步烘焙与 450–500MB LOS GC 风暴，并行预热核心 DNS/TLS/Coil 日志与音频专用连接池，首页升级为 Choreographer 双阶段帧同步秒开，并裁剪无用视频/字幕/相机 Media3 渲染器。
- **14 项核心热路径算法/DSP/解析器/取色器极致提速**：
  - 完成全栈热路径重构（14 项 JVM 基准总耗时 `396.68ms → 69.32ms`）：搜索版本 `O(N)` 聚合提速 `41.6×`、LUT+LRU `CoverColorRolesEngine` 提速 `23.0×`、评论树引擎提速 `20.1×`、64-bit DSP 块级交错双二阶与批量 PEQ 计算提速 `16.4×`、批量歌单操作提速 `15.6×`、流式直提 APIC 封面提速 `7.1×`、单遍推荐打分提速 `4.5×`；搜索列表引入后台前瞻预取实现零停顿分页。
- **Android 15/16 120Hz 动态 LTPO 刷新率投票、显存压降与全链路 4 批次省电**：
  - 将 `DisplayRefreshRateController` 的 `View.setRequestedFrameRate` 直绑 `AndroidComposeView`，互动与动效期锁定 120Hz、静默 12 秒自动释放回落低刷；重构全站柔影（圆形走 GPU 径向渐变、圆角矩形走 0.5× LRU 预烘焙）与预烘焙光晕/星尘精灵，OPPO Find X6（Android 16）实测 6 场景综合掉帧从 `7.50%` 降至 `1.20%`（`-84.0%`），Skia Scratch RenderTarget 显存降低 `85.6%–88.5%`。
  - 实施全栈低功耗治理：本地/已缓存播放与充裕缓冲期将 Media3 `WakeMode` 自动降级为 `WAKE_MODE_LOCAL`，轮询与桌面/车机歌词感知亮息屏并动态降频，全站宿主接入 `collectAsStateWithLifecycle`，收紧后台扫描与着色器分配，迁移周期性 VIP 任务为按需单次任务。
- **播放视觉与交互全维精修**：
  - 恢复圆角封面 7 层色散柔光晕与 4 层棱镜流光框的离屏一次烘焙；将「律动光晕」升级为无限连续 OKLab 声浪并移除纯黑背景（保留 4 款高定背景）；统一全站对称临界阻尼物理弹簧、手机端 `416.8dp` 视觉缩放与顶部自动淡出轻提示；音质选择弹窗与播放页分享抽屉全面接入 `CoverColorRoles` WCAG AA 深浅主题动态色彩适配，单曲操作抽屉与底栏/迷你播放条同步退场编排，歌词海报退场起始瞬间恢复封面旋转消除停顿；重做播放队列顶栏（移除 3 枚冗余情绪胶囊，集成播放模式、高潮速刷与一键定位）。
- **三端正式安装包无损精简与架构分级**：
  - 开启 `jniLibs.useLegacyPackaging = true` 压缩打包 `libffmpegJNI.so`（规避 Android 15+ 16KB 页直映兼容风险），Release 构建剔除桌面模拟器 x86/x86_64 原生库与冗余依赖签名块：手机版与平板版收敛为纯 64 位 `arm64-v8a`，车机独立版保留双 ARM（`arm64-v8a + armeabi-v7a`）兼顾老旧 32 位车机。

### 修复 (Fixed)
- **彻底根治多端登录互踢、在线设备识别与收藏歌单曲目丢失**：
  - 消除多端登录异常互踢并重构 `KugouLoginDevicesApi` 在线设备列表解析；修复收藏歌单曲目去重与 `relate_goods` 元数据覆盖导致的曲目丢失，新增 `/v4/get_list_all_file_v3` 补全通道并在曲目部分屏蔽时保留权威 `trackCount`；修复 `20010/20018` 会话过期导致的用户资产、关注歌手与播放链接解析失败。
- **修复多渠道听歌时长云同步、评论数角标与精准帧级歌词点播**：
  - 联合校准标准版（`1005`）与概念版（`3116`）`/v2/get_grade_info` 双通道听歌时长并修复冷启动与分钟回退偏差；修复播放页评论数角标路由（`sum.comment.service.kugou.com`）；ExoPlayer 切换 `SeekParameters.EXACT` + MP3 索引彻底解决 FLAC/VBR 点击歌词跳转卡顿或回弹至 10 秒关键帧；补齐关注歌手本地缓存与下拉刷新。
- **统一桌面歌词与独立歌词页逐字流光管线，根治 HWUI 串色与拖尾**：
  - 抽出全表面共享 `LyricMotionEngine.drawKaraokePhraseRun()` 并严格隔离发光阴影与渐变前景画笔，根治 Android HWUI `BlurDrawLooper + LinearGradient` 导致的已唱词珊瑚晕染、未唱词白晕及尾扫闪烁，同步修复桌面歌词行宽溢出平移与负时间戳清洗。
- **全面解除全站 7 处分页硬上限与交互边界缺陷**：
  - 解除歌手详情页 100 首歌曲 / 50 张专辑上限（修复分页协程自取消并补齐页内搜索自动回填），同步解除用户歌单、关注歌手、专辑曲目、搜索歌手/专辑/歌单分栏、已购曲库、最近听歌游标与云端黑名单分页硬上限；修复发现页刷新「猜你喜欢」卡片意外自动起播问题；新增无版权曲目防死循环自动跳过与 64-bit DSP 零爆音软限幅。
- **跨 176 文件完成 6 阶段全链路稳定性加固**：
  - 补齐 FGS 5 秒前台契约、车机防伪点火窗口、MP4/FLAC/MP3 32 位溢出与死循环防御、KRC 确定性 `Inflater.end()`、DSP NaN/混响自愈、多账号 ViewModel 隔离、MediaController 断线重连、小组件 `<450KB` Binder 预算与 `goAsync` 防超时、评论树/WebView/裁剪/海报崩溃防御与 API ≤ 30 圆形悬浮按钮八边形阴影瑕疵修复。

### 安全 (Security)
- **Fail-Safe 硬件加密、33 模型原子持久化与 12 项权限全闭环**：
  - 强化 KeyStore 会话 Fail-Safe 容错与 33 个核心模型 `AtomicFilePersistence`（损坏自动 `.corrupt.*.bak` 留存与反序列化类型安全清洗）；完成 12 项权限闭环并按手机（12）/ 平板（11）/ 车机（10）变体严格隔离可见权限；移除硬编码测试 UID、强化图片 Fail-Closed 校验与切网自动失效 DNS 缓存。
- **在线更新严格过滤预发布版与 Gradle USB 单用户安装保护**：
  - `AppUpdateChecker` 在单对象与数组响应上统一过滤 `draft` 与 `prerelease` 版本，停止探测未发版源码或 Tag 防止降级预发布版误推送；`app/build.gradle.kts` 默认限定 Gradle USB 安装至 `--user 0`，杜绝误触发 `INSTALL_ALL_USERS` 污染系统分身/多用户空间导致回退失败。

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

[Unreleased]: https://github.com/reneryi7/BreezeMusic-Android/compare/v1.8.2...HEAD
[1.8.2]: https://github.com/reneryi7/BreezeMusic-Android/compare/v1.8.1...v1.8.2
[1.8.1]: https://github.com/reneryi7/BreezeMusic-Android/compare/v1.8.0...v1.8.1
[1.8.0]: https://github.com/reneryi7/BreezeMusic-Android/compare/v1.7.0...v1.8.0
[1.7.0]: https://github.com/reneryi7/BreezeMusic-Android/compare/v1.6.3...v1.7.0
[1.6.3]: https://github.com/reneryi7/BreezeMusic-Android/compare/v1.6.2...v1.6.3
[1.6.2]: https://github.com/reneryi7/BreezeMusic-Android/compare/v1.6.1...v1.6.2
[1.6.1]: https://github.com/reneryi7/BreezeMusic-Android/compare/v1.6.0...v1.6.1
[1.6.0]: https://github.com/reneryi7/BreezeMusic-Android/compare/v1.5.6...v1.6.0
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
