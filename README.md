# BreezeMusic · 微风音乐 (Android)

<p align="center">
  <strong>耳畔微风起 · 帧享真无损</strong><br>
  一款基于 <strong>Kotlin + Jetpack Compose + AndroidX Media3</strong> 打造的轻量级 Android 高解析音乐客户端（支持手机、平板与车机独立三端）
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Version-v1.8.2-00E5FF?style=flat-square" alt="Version" />
  <img src="https://img.shields.io/badge/Platform-Android%208.0%2B%20(API%2026--34)-3898FF?style=flat-square" alt="Platform" />
  <img src="https://img.shields.io/badge/Language-Kotlin%201.9-7F52FF?style=flat-square" alt="Kotlin" />
  <img src="https://img.shields.io/badge/UI-Jetpack%20Compose%20%2B%20120fps%20Spring-0EA5E9?style=flat-square" alt="Compose" />
  <img src="https://img.shields.io/badge/Audio-Media3%20%2B%2064bit%20Pure%20LTI%20DSP-10B981?style=flat-square" alt="Audio DSP" />
  <img src="https://img.shields.io/badge/License-GPL--3.0-blue?style=flat-square" alt="License" />
</p>

---

## 一、项目简介

**BreezeMusic Android（微风音乐安卓端）** 是一款采用 **Kotlin + Jetpack Compose (Material 3) + AndroidX Media3** 原生构建的轻量、纯粹、高解析 Android 音乐客户端，提供 **手机端 (`phone`)**、**平板与大屏端 (`tablet`)** 与 **独立车机端 (`car`)** 三构建变体（独立包名与独立签名，支持同设备共存零冲突）。

客户端将第三方概念版（`appid = 3116`、`clientver = 11440`）的协议通信、加解密签名与音源解析能力 **100% 纯 Kotlin 端侧直连化**，不依赖任何 Node.js / Python / Go 中转服务器；并在此基础上自研了 **FFmpeg 混合 Hi-Res 音频解码与硬件 Audio Offload 管线、零第三方依赖纯 C++17 `usbdevfs` 用户态 UAC1/UAC2 USB DAC 真独占引擎（含硬件音量防炸耳保护与系统直连双模式）、64-bit 纯线性双二阶 (Pure LTI Biquad) 母带级 DSP 与 513 频点 Hermitian 半谱分段 FFT 立体声卷积引擎、流光玻璃车机独立座舱、确定性 OKLab 3D K-Means++ 取色与全站 OKLab AGSL 实时毛玻璃、液态杂志/轻盈水彩画廊双风格四规格桌面小组件、三款高定播放封面与横竖屏解耦的四款动态背景、全站沉浸详情页与定制炫彩亚克力专辑盒、本地/云盘双页音乐中心与零云同步本地歌单、Android 15/16 动态 120Hz LTPO 与全链路省电治理、统一 `LyricMotionEngine` KRC 逐字流光与锁屏/流体云实时歌词、Android 16 平板自适应布局及全链路安全稳定性加固架构**。

> [!NOTE]
> 桌面端同系列客户端请参阅姐妹仓库：[**BreezeMusic-Desktop (Windows)**](https://github.com/reneryi7/BreezeMusic-Desktop)。

---

## 二、界面预览

<p align="center">
  <table>
    <tr>
      <td align="center" width="33%"><b>发现页（深色模式）</b></td>
      <td align="center" width="33%"><b>发现页（浅色模式）</b></td>
      <td align="center" width="33%"><b>全屏沉浸播放页（竖屏）</b></td>
    </tr>
    <tr>
      <td align="center">
        <img src="docs/screenshots/discover-dark.jpg" width="260" alt="发现页深色模式" />
      </td>
      <td align="center">
        <img src="docs/screenshots/discover-light.jpg" width="260" alt="发现页浅色模式" />
      </td>
      <td align="center">
        <img src="docs/screenshots/player-portrait.jpg" width="260" alt="全屏沉浸播放页竖屏" />
      </td>
    </tr>
    <tr>
      <td align="center" colspan="3"><b>横屏沉浸歌词播放页（双语译文 · 罗马音 · 逐字流光）</b></td>
    </tr>
    <tr>
      <td align="center" colspan="3">
        <img src="docs/screenshots/player-landscape.jpg" width="780" alt="横屏沉浸歌词播放页" />
      </td>
    </tr>
  </table>
</p>

---

## 三、核心特性与功能亮点

### 1. 纯端侧直连、听歌识曲、曲库生态、本地/云盘中心与双端双向分享
* **零后端端侧直连、多网关容灾、防互踢与多元登录**：纯 Kotlin 实现概念版协议签名、RSA/AES 加解密与设备风控注册，直连官方网关并内置 5xx/429/408 自动故障转移、双通道业务回退、会话防多端互踢与并发上限收敛；支持手机短信验证码登录（自动识别同手机号下多账号切换）、官方二维码扫码登录与独立 OAuth 安全网关 **QQ 扫码直接登录**（零后端、零硬编码密钥、独立隔离防 SSRF）。
* **纯端侧免登录「听歌识曲」（手机版 / 平板版专属）**：直连酷狗官方音频指纹网关，自研零录音文件落盘的 `8000 Hz` PCM 拾音引擎（支持 16kHz/44.1kHz 抗混叠降采样，内存封顶 12s），配备原创矢量「微风声纹音符」、`3.6s` 起流式递进早停识别、发现页/搜索页双入口、桌面长按快捷方式直达、本地 20 条历史记录及权限中心独立麦克风管控（退页/切后台瞬时释放句柄，车机版隔离零录音权限）。
* **完整曲库生态、新一代推荐引擎、灵感歌单与全站无上限分页**：覆盖每日推荐（完整 30 首桌面端对齐、7 天真实历史探测与近 10 天本地快照留存）、新一代端云混合「猜你喜欢」（定向多语种多通道召回、14 天半衰期折扣 Thompson Sampling `BetaBanditArm`、跨语种单跳扩散、4D MMR 多样性间隔、可解释无边框理由胶囊、内联三模式抽屉与默认开启自动续杯开关、净盘口味重置与 400ms 偏好变动自动刷新）、独立「灵感歌单（精选 / 场景 / 音效三级容灾、多分组游标分页与场景子标签筛选）」、随心听 **8 大分类 · 70 席精选高频电台**（4 层纯净度守卫 + 跨重启去重）、**65 席官方巅峰榜**（5 大分类 + 6 年历史期数回溯与排名趋势）、新歌速递（四大精准语种 + 吸顶时间轴 + 柔顺卷帘折叠）、主搜索（下架净化、原唱优先、后台前瞻零停顿分页与多引擎歌词搜歌）、全面解除歌手/歌单/专辑/搜索 7 处分页上限、标准/概念双通道听歌时长云同步、微风服务级本机听歌排行以及动态封面配色实时评论区（覆盖主评论 / 楼中楼 / 多级对话与专辑/歌单评论）。
* **「本地/云盘」双页音乐中心与零云同步本地歌单**：无边框「本地/云盘」双页中心支持未登录离线扫描、SAF 音乐目录与独立 `.lrc`/`.krc` 歌词目录导入；自研零重型依赖流式本地音频解析引擎（支持 FLAC / WAV / MP3 含 GB18030 防乱码 / M4A(ALAC/AAC) / OGG / Opus / APE / DSD 及物理音质层级、内嵌封面与歌词）；支持创建纯本地歌单或将本地音频挂载至现有云端自建歌单自动无损合并展示，严格维持 **100% 零云端上传隔离**；个人音乐云盘升级无边框沉浸式界面，支持系统文件/本地曲库双源 6 步流式分片与秒传上传、内嵌封面提取持久化回填、固定 4 曲视口可滚动上传队列、30 首分批云端同步删除以及权限管控下的云盘下载。
* **自建歌单进阶管理、大歌单低流量增量同步与封面自动同步**：支持云端编辑元信息、队列级平滑拖拽排序、长按批量多选、音频文件名扩展名自动清洗与 6 种排序模式；支持基于云端版本指纹的按需跳过、大歌单增量元数据复用与单曲收藏 O(1) 轻量回填，大幅降低数千首大歌单流量消耗；支持沉浸式 **1:1 拖动缩放封面裁剪上传**、一键恢复默认封面，以及未自定义封面时增删曲目自动同步最新标准歌曲封面至云端与本机。
* **多平台在线设备检测与酷狗双端双向分享**：账号管理页支持加密设备列表解析、完整独立行展示各设备具体「最近活跃」日期时间并支持安全远程下线；支持标准版与概念版双向唤醒分享，内置 `KugouShareLinkParser` 零网络离线解码与外部歌单预览/一键批量导入。

### 2. FFmpeg 混合高解析解码、USB DAC 独占、64-bit 母带与 FFT 卷积 DSP、智能蓝牙及车载座舱声学
* **混合 Hi-Res 音频解码、硬件 Audio Offload 与精准帧定位**：集成 `org.jellyfin.media3:media3-ffmpeg-decoder` 彻底根治 Android 8–12 机型 24-bit Hi-Res FLAC/APE/ALAC Codec2 崩溃；按格式智能路由 FFmpeg 与 MediaCodec（支持零拷贝 DSP 旁路与防抖息屏 Audio Offload），精简为纯音频 Media3 管线并采用 `SeekParameters.EXACT` + MP3 索引实现点击歌词零卡顿精准定位；支持 [RFC 9639](https://www.rfc-editor.org/info/rfc9639) 轻量 `Range` 硬件采样率/位深探测、坏缓存自动驱逐与无版权防死循环自动跳过。
* **用户态 UAC1/UAC2 USB DAC 硬件真独占引擎（手机版 / 平板版专属，车机物理隔离零体积增量）**：自研零第三方库依赖纯 C++17 `usbdevfs` 原生等时传输引擎（`libbreeze_usbdac.so`，Release 纯 64 位 `arm64-v8a` 16KB 页对齐，APK 内压缩体积约 `100 KB`，仅接入并授权后惰性加载，非独占态零冷启/内存/线程开销）；在 Android 8.0–17 全机型绕过系统 AudioFlinger 重采样与通知音混音，实现真 24/32-bit Bit-Perfect 源码直通、全自动采样率切换（44.1–384 kHz）、`32–40ms` 动态 ISO URB 管线、暂停 3 秒低功耗休眠、多配置/多级 FU/Mixer 侧音隔离/全格式异步与隐式反馈及 Comtrue/Savitech 固件时序兼容、三档防炸耳音量兼容模式（含无硬件 FU 自动 64-bit 软件衰减与需二次确认的「0 dB 满幅直出锁定」台放选项）以及可折叠异步硬件诊断卡片；退出独占通过全接口 `USBDEVFS_CONNECT` 并等待内核 `snd-usb-audio` 就绪实现秒级无漏音归还驱动无需重插小尾巴；设置页与播放页快捷面板均保留「硬件直管独占」与「系统直连（保留通知音）」双模式随时切换。
* **酷狗官方音效中心、513-bin 64-bit 分段 FFT 立体声卷积与 64-bit 母带 DSP (`ConceptMasteringAudioProcessor`)**：
  * 接入酷狗官方音效分类、认证社区调音与 `classify=6` 热门耳机型号适配，支持 `.irs`/`.wav` 脉冲响应与 814 字节 `ViPER4WindowsX` `.vpf` 声学配置解析及 `≤20MB` 安全 LRU 缓存；自研纯 Kotlin 64-bit 均匀分段 FFT 卷积引擎（`PartitionedFftConvolver`，513 频点 Hermitian 半谱与 `L+jR` 打包复数 FFT，算力与内存均压降约 `50%`，实时音频线程零 LOS 分配）。
  * 全链路 64-bit 双精度块级交错双二阶滤波器网络（`THD = 0.000%`、`IMD = 0.000%`），配备零爆音软限幅与微淡变、0 dB 平直频段短路加速、批量 PEQ 响应计算（提速 `16.4×`）及 NaN/混响状态自愈；音效中心升级 `HorizontalPager` 零 FBO 三栏滑动控制台并独立拆出二级「调音台」（清晰区分「声场调音」修饰与 10 段全参数均衡器「参数均衡」自制工坊）。
* **智能四类蓝牙路由、手机端车载互联与 64-bit 座舱声学矩阵（手机版专属，平板变体静默隔离）**：
  * 升级四分类蓝牙音频路由引擎（车机 / 耳机 / 音箱 / 手表），支持无打扰自动切入车载模式与一键覆盖、全蓝牙通用 AVRCP 歌词（自动排除手表延迟偏移）；`PlaybackService` 基于 AndroidX Media3 `MediaLibraryService`，内置 UID 校验车联媒体浏览树，兼容 **Android Auto / 华为 HiCar / 小米 CarWith / Carlink / CarLife**（含纯本地歌单浏览）。
  * 内置 **主驾皇帝位（左声道 `2.25ms` ITD 先导微延迟 + 右侧声压补偿 + 仪表台声像抬升 + 胎噪低频补偿）/ 全车均衡环绕 / 车载重低音炮 / 原车音响直通** 四大座舱声学模式，上下车原子快照自愈还原日常音效。
  * 配套智能导航平滑闪避（非对称闪避包络 + `1.85kHz` 谱闪避）、40ms 极速唤醒去鸣谢车载蓝牙 AVRCP 呼吸歌词（支持 `-5000ms ~ +5000ms` / 总上限 `±10000ms` 延迟精确校准）、方向盘按键 `0ms` 零延迟直通与默认关闭上车自动续播。
* **独立车机版（`BreezeMusic-car` · `com.concept.music.car`）**：
  * 专为安卓智能车机打造的流光玻璃座舱独立 UI，通过 `AppRootEntry` 源码集隔离实现 R8 摇树精简包体，保留双 ARM（`arm64-v8a + armeabi-v7a`）兼顾老旧车机；自适应 **21:9 超宽带鱼屏 / 16:9 中控横屏 / 比亚迪 DiLink 旋转竖屏 / 1/3 导航分屏** 四大窗口形态。
  * 落地五大车机性能治理：冷启动极简瘦身、三档硬件算力与高温热降频自适应渲染（高配座舱 / 均衡流畅 / 极简省电）、车机调优 Coil 缓存与内存释放、默认 2GB 隧道/地库缓存（45s–180s 长缓冲 + 下一首预缓存）及 DSP 律动遥测按需门控；支持语音点歌、受控防伪点火续播、酷狗/QQ 大屏双扫码、只读 U 盘无损直播与独立渲染的 4×2 车机专属桌面小组件。
* **进阶播放控制**：支持高潮副歌速刷（Climax 30s）、三层云端官方 KTV 伴奏切换（VIP 魔法多轨 `.mkv` Track 0 → 官方曲库原版/KTV 高品量化打分 → 酷狗唱唱白名单探活，严防串回原唱与缓存碰撞并提供无伴奏明确提示）、真·双轨等功率 48kHz DSP 交叉淡入淡出（默认关闭保留息屏 Audio Offload，支持 `0–12s` 自动重叠混音、独立 `1000ms` 手动切歌平滑交叉与副 Deck `6MB` 有界缓存自动回收）、ReplayGain 响度均衡、0.5x–2.0x 倍速与升降调调节、三档音频焦点混音/闪避及有线耳机多击线控定制。

### 3. 三款高定封面、横竖屏解耦动态背景、炫彩详情页舞台、双风格小组件与统一歌词生态
* **三款高定播放封面 × 横竖屏解耦四款无限动态背景**：
  * **三款高定封面样式**：高保真 **精密黑胶唱机**（`304dp` 预烘焙微沟槽/死蜡带/蝴蝶结折光 + 正超距切线 `22.8°` S 型拉丝钛合金唱臂 + 横屏黑胶开关与抬臂切歌）、**圆角方形封面**（离屏烘焙 7 层色散光晕 + 4 层棱镜流光框）与全屏无界 **沉浸渐变 (`IMMERSIVE`)**（虚化封面薄雾面纱、OKLab 深丝绒遮罩、0-FPS 缓动云雾与 WCAG AA 深浅自适应 `CoverColorRoles` 动态色彩角色）；横屏封面与背景样式彻底脱离竖屏独立持久化并常驻切换入口。
  * **四款无限动态背景**：**封面虚化 / 三气团液态丝绸流体极光（API 33+ 降采样 AGSL 丝绸焦散脊线、低频微呼吸与 IGN 蓝噪抖动） / 无限连续 OKLab 律动光晕（`SCREEN` 光学日冕与拖尾冲击波） / 银河 AGSL 暗夜星尘（四角星芒与高频星光闪烁）**，采用 Draw-Phase 零分配连续渲染、异步离线精灵烘焙与 `680ms` 双槽 OKLab 平滑溶色引擎（长时播放零周期跳变，过渡完自动停帧），配原生 **120Hz VSYNC 满帧渲染**、24 FPS 省电档及离页/遮挡/息屏 **0 FPS 门控**。
* **全站独立详情页舞台焕新、无圆点凝光彗星进度条与无缝顶栏**：歌单与专辑详情页采用全出血沉浸头图、宽度解耦滚动跑马灯与折叠展开播放胶囊、放大版 `64dp` 居中主播放光球与实时毛玻璃多选坞；播放页配备融合水滴彗尾星尘与零 `pow()` AGSL 凝光导光管的无圆点彗星进度条（含微风四芒星芒、指尖涟漪与 `0-FPS` 门控）；专辑详情页配备定制透明亚克力唱片盒（`AlbumJewelCaseArtwork`）与封面色炫彩极光光碟；每日推荐、我喜欢与最近播放升级立体叠卡舞台；全站滚动态顶栏通过同源舞台切片（`drawSeamlessConceptStageTopSlice`）无缝遮挡滚过内容，彻底消除深浅主题色差加深，并配套单次测量平滑折叠容器与 `HorizontalPager` 听歌排行。
* **四规格双风格微风桌面小组件、独立配置与跨 OEM 融合**：零外部依赖基于原生 `RemoteViews` + 离屏 `Canvas` 打造 **4×2 / 4×1 / 2×2 / 4×4** 四种规格与 **液态杂志（全出血海报 + 柔雾玻璃 + 4×4 纯音乐居中大封面）/ 轻盈水彩画廊（宣纸云团 + 倾角明信片 + 4×4 诗意大字引号歌词）** 两大风格，支持单组件独立配置、小组件工坊一键预设、全矢量图标、RGB_565 Bayer 抖动与 `<450KB` 安全 Binder 载荷，独立升格一级设置分类并适配 6 大国产 ROM。
* **全表面统一 `LyricMotionEngine`、锁屏/流体云实时歌词与通知栏控台**：抽出竖屏封面页、横屏播放页、独立歌词页与系统悬浮桌面歌词共享的 `LyricMotionEngine` 逐字扫光/抬升/缩放管线（全端统一 `DEDICATED_PAGE` 流光规格与 `18dp` 无硬边辉光缓冲），彻底消除 HWUI 串色与拖尾，并搭配无缝 `LyricTimeline` 间奏时间轴与 C1 连续矢量波点；桌面悬浮歌词「封面随动」100% 共享播放页 OKLab/OKLCH 封面取色与 480ms 零分配 OKLab 溶色（零字体描边且默认新用户开启、无损保留老用户配色）；支持 ColorOS 16 等系统锁屏/流体云 `MediaMetadata.title` 实时逐行歌词（KRC 词界切分、息屏还原原歌名与一键开关）；通知栏与流体云统一「双向同步红心收藏 + 三态桌面歌词/解锁」控键（Android 8–12 五键对称排布）；支持 2K 超清歌词海报与 1000P 高清封面预览导出。

### 4. 全站实时毛玻璃、120Hz LTPO、零反射序列化与多端自适应架构
* **零依赖 OKLab AGSL 实时毛玻璃、120Hz 手指连选与 `ConceptMotion` 动效体系**：基于 `RenderNode + RenderEffect` 与 Android 13+ 零幂次向量化 OKLab AGSL 打造全站实时毛玻璃（覆盖底栏、迷你播放条、多选操作坞及「回顶 / 定位当前播放」悬浮球），配合对称临界阻尼物理弹簧、全站 14 处 Tag 栏四梯队零 FBO 翻页动效、5 处多选页面 120Hz 手指滑动范围连选（含边缘加速自滚）、3D 最近队列卡组惯性甩卡与橡皮筋阻尼、双层柔影弹簧锚点弹窗、全站动态封面色彩弹窗与评论区适配（`480ms` OKLab 平滑过渡）、日夜自适应「微风声羽」启动图标（含 Android 13+ 真镂空单色层）、精简 11 项设置中心（含顶部无边框同义词搜索）与手机端 `416.8dp` 统一视觉缩放。
* **全栈冷启动、120Hz LTPO 与 4 批次低功耗治理**：15 个高频核心模型手写零反射流式稀疏 `FastModelTypeAdapters`（JSON 体积 `-65.2%`、解析提速 `4.30×`），内置 ART `baseline-prof.txt` 与双阶段 Choreographer 首页秒开；Android 15/16 动态 LTPO 刷新率投票直绑 `AndroidComposeView`（活跃锁 120Hz，静默 12s 自动释放回落低刷，OPPO Find X6 实测 6 场景综合掉帧 `7.50% → 1.20%`、Skia 显存 `-85.6%~-88.5%`）；全链路缓存态降级 `WAKE_MODE_LOCAL`、`collectAsStateWithLifecycle` 与有界内存 `onTrimMemory` 守护，并内置心流专注舱（番茄钟 + 程序化环境白噪音混音）。
* **手机、平板与车机三端独立自适应与极简双语界面**：基于 `WindowSizeClass` 与 Android 16 大屏规范，平板横屏支持发现/我的双栏平铺、设置页 Master-Detail 左右分栏与合并式黑胶/歌词舞台；平板竖屏与分屏支持左侧垂直居中悬浮胶囊导航栏与 90° 全屏横屏画布翻转；车机独立版按屏幕宽高比自动在带鱼屏、标准横屏、旋转竖屏与导航分屏卡之间切换；手机版与平板版内置零 AppCompat 轻量极简英文界面（支持「跟随系统 / 简体中文 / English」，Android 13+ 双向同步系统应用语言），车机独立版物理锁死纯中文。

### 5. 全链路安全、6 阶段稳定性加固与本地隐私保护 (`v1.3.5 ~ v1.8.2`)
* **Fail-Safe 硬件级 AES-256-GCM 加密与 33 模型原子持久化**：账号登录凭证与内部 256-bit IPC 能力令牌均基于 **AndroidKeyStore 256-bit AES-GCM**（随机 IV + AAD 绑定）加密持久化并强化 Fail-Safe 会话保护；33 个核心数据模型接入 `AtomicFilePersistence`（损坏自动 `.corrupt.*.bak` 隔离与反序列化类型安全清洗）；全面禁云备份与 Android 12+ 换机/USB 数据提取（`allowBackup="false"` + `data_extraction_rules.xml`）。
* **敏感窗口纵深防护与 12 项权限全闭环**：登录页、车机大屏双扫码与安全验证弹窗（含独立 Dialog 窗口）接入引用计数式安全窗口守卫，统一启用 `FLAG_SECURE`、Android 12+ 隐藏悬浮窗与 `filterTouchesWhenObscured` 防点击劫持；WebView 验证码弹窗使用 `WebViewAssetLoader` + `WebMessageListener` + 严格 CSP 沙箱隔离；完整闭环 12 项运行权限并按手机（12）/ 平板（11）/ 车机（10）三端变体裁剪可见权限。
* **全链路网络安全、预发布过滤与稳定性守卫**：核心登录、用户信息、更新与验证域名系统级强制 TLS，QQ 扫码 OAuth 网关独立物理隔离；全链路接入公网 DNS 防重绑定（切网自动失效缓存）、逐跳重定向校验（覆盖官方 `.irs`/`.wav`/`.vpf` 音效资产先验后写原子缓存）与图像 Fail-Closed 解压炸弹防护；在线更新强制权威源或跨独立镜像双共识、严格过滤 `draft` / `prerelease` 预发布版并强钉扎官方 Releases 路径；跨百余文件落地 FGS 5 秒契约、解析器 32 位溢出防护、KRC 确定性释放与 Gradle USB 默认 `--user 0` 防多用户残留保护。

---

## 四、技术栈总览

| 层级 | 核心技术与方案 |
| :--- | :--- |
| **开发语言与并发** | Kotlin 1.9+ · Kotlin Coroutines & StateFlow / SharedFlow · `collectAsStateWithLifecycle` · ART Baseline Profile |
| **声明式 UI、小组件与动效** | Jetpack Compose (BOM 2024.06 + Strong Skipping) · Material 3 · `WindowSizeClass` 平板与车机四形态自适应 · 零依赖 OKLab AGSL 实时毛玻璃 · 原生 `RemoteViews` + 离屏 `Canvas` 双风格四规格小组件 · 动态 120Hz LTPO 投票 |
| **音频播放、DSP 与车联** | AndroidX Media3 (`ExoPlayer` · `MediaLibraryService` · `SimpleCache`) · Jellyfin Media3 FFmpeg Hi-Res 混合软解扩展 · 零第三方依赖 C++17 `usbdevfs` UAC1/UAC2 USB DAC 硬件独占与系统直连双模式 · 息屏 Audio Offload · 自研 64-bit Pure LTI Biquad & 513-bin 分段 FFT 卷积 DSP · 四分类蓝牙与车联语音点歌 |
| **网络、协议与图像** | OkHttp 4.12 · Gson 2.11 + 手写零反射稀疏 `FastModelTypeAdapters` · 纯端侧 `KugouSigner` & 独立 `DirectQqQrAuthGateway` · Coil Compose 2.6 · 确定性 `64×64` OKLab 3D K-Means++ 取色与恒定色相 OKLCH `CoverColorRoles` 动态色阶 |
| **安全与本地音频引擎** | AndroidKeyStore (Fail-Safe AES-256-GCM) · `AtomicFilePersistence` · `SecurityGuards` 全链路纵深防护 · 自研零依赖流式 `LocalAudioMetadataParser` & `AudioMetadataEmbedder` |

---

## 五、下载安装与快速开始

### 方式一：普通用户直接安装（推荐）

前往本仓库右侧的 [**Releases**](https://github.com/reneryi7/BreezeMusic-Android/releases) 页面下载最新正式版 APK（支持 **Android 8.0 及以上，API 26–34**）：

| 安装包变体 | 文件名示例 | 包名与特性说明 |
| :--- | :--- | :--- |
| **手机版（推荐手机用户）** | `BreezeMusic-phone-v1.8.2.apk` | 包名 `com.concept.music`（纯 64 位 `arm64-v8a`），`416.8dp` 竖屏精调、USB DAC 源码独占、听歌识曲与桌面快捷方式、极简英文界面、双风格四规格小组件与手机智能车载互联专属支持，可由历史手机版无缝覆盖升级 |
| **平板版（推荐平板/大屏用户）** | `BreezeMusic-tablet-v1.8.2.apk` | 独立包名 `com.concept.music.tablet` 与独立签名（纯 64 位 `arm64-v8a`），大屏双栏、USB DAC 源码独占、听歌识曲与桌面快捷方式、极简英文界面、双风格四规格小组件与自由旋转，可与手机/车机版共存 |
| **车机独立版（推荐安卓车机用户）** | `BreezeMusic-car-v1.8.2.apk` | 独立包名 `com.concept.music.car` 与独立签名（双 ARM `arm64-v8a + armeabi-v7a` 兼顾老旧车机），流光玻璃驾驶座舱、四形态屏幕自适应、五大性能治理与语音/点火续播，可与手机/平板版共存 |

> [!TIP]
> **安装、校验与回退旧版本提示**
> - 安装前可核对 Release 页面公布的 **SHA-256 校验值** 确认安装包完整未被篡改；如系统提示「未知来源应用」或安全提醒，确认校验值无误后允许安装即可。
> - 本项目三端安装包均已显式声明无残留卸载策略（`hasFragileUserData="false"` + `allowBackup="false"` + `rollbackDataPolicy="wipe"`），正常卸载后即可直接安装任意历史版本，不会残留私有数据存根。
> - 若设备开启了 **系统分身 / 应用双开 / 隐私空间 / 工作资料（多用户）**，卸载后安装旧版时仍提示「已安装更高版本，无法安装」，请先在对应分身或子空间中同步卸载本应用（开发者插线调试请始终使用 `adb install --user 0 -r <apk>`，避免默认的 `INSTALL_ALL_USERS` 将测试包静默写入分身空间；如需全用户彻底清理可执行 `adb uninstall com.concept.music`）。

### 方式二：开发者从源码克隆构建

#### 1. 环境准备
* **JDK 版本**：JDK 17（Android Studio 内置 JBR 17 即可）
* **Android SDK**：`minSdk = 26` (Android 8.0)，`compileSdk = 34` (Android 14)
* **Android NDK 与 CMake**（用于编译零三方依赖的原生用户态 USB DAC 引擎 `libbreeze_usbdac.so`）：`NDK (Side by side) 26.3.11579264` 与 `CMake 3.22.1`（Android Studio 打开项目时会自动提示安装，亦可通过 `sdkmanager --install "ndk;26.3.11579264" "cmake;3.22.1"` 一键安装）
* **Gradle**：项目内置 Gradle Wrapper (`./gradlew` / `gradlew.bat`)，无需手动安装

#### 2. 克隆源码并编译三端 APK（开箱即编译）

```bash
# 克隆仓库
git clone https://github.com/reneryi7/BreezeMusic-Android.git
cd BreezeMusic-Android

# 编译手机版、平板版与车机版 Debug 安装包
./gradlew :app:assemblePhoneDebug :app:assembleTabletDebug :app:assembleCarDebug

# 编译手机版、平板版与车机版 Release 安装包（启用 R8 代码优化与资源压缩）
./gradlew :app:assemblePhoneRelease :app:assembleTabletRelease :app:assembleCarRelease
```

编译完成后，三端 APK 产物路径分别为：
* 手机版：`app/build/outputs/apk/phone/release/app-phone-release.apk`
* 平板版：`app/build/outputs/apk/tablet/release/app-tablet-release.apk`
* 车机版：`app/build/outputs/apk/car/release/app-car-release.apk`

> [!NOTE]
> **关于签名配置与无密钥开箱编译**
> 为保障发布安全，仓库不包含正式签名密钥（`app/keystore/*.jks` 与 `keystore.properties` 已被 `.gitignore` 严格排除）。**外部开发者克隆后无需任何额外配置即可直接运行上述构建命令**，脚本在未检测到外部正式签名凭据时会自动回退至本机默认 `debug` 签名生成可直接安装的 APK。
> 如需使用自定义正式证书签名发布，可在根目录创建 `keystore.properties`（或通过环境变量 `PHONE_KEYSTORE_PATH` / `TABLET_KEYSTORE_PATH` / `CAR_KEYSTORE_PATH` 等）注入证书路径与口令，并可在发布/CI 中设置 `REQUIRE_RELEASE_SIGNING=true` 强制校验正式签名。

#### 3. 运行全变体单元测试套件

```bash
# macOS / Linux
./gradlew :app:testPhoneDebugUnitTest :app:testTabletDebugUnitTest :app:testCarDebugUnitTest

# Windows PowerShell / CMD
.\gradlew.bat :app:testPhoneDebugUnitTest :app:testTabletDebugUnitTest :app:testCarDebugUnitTest
```

---

## 六、项目目录结构

```text
BreezeMusic-Android/
├── .github/
│   └── ISSUE_TEMPLATE/                              # Bug 反馈与功能建议表单模板（支持手机/平板/车机三变体）
├── docs/
│   └── screenshots/                                 # README 应用实机界面预览截图
│       ├── discover-dark.jpg                        # 发现页（深色模式）
│       ├── discover-light.jpg                       # 发现页（浅色模式）
│       ├── player-portrait.jpg                      # 全屏沉浸播放页（竖屏）
│       └── player-landscape.jpg                     # 横屏沉浸歌词播放页
├── app/
│   ├── build.gradle.kts                             # 模块级 Gradle 构建配置 (v1.8.2 / Build 31, phone/tablet/car 三变体独立签名、FFmpeg Hi-Res、C++17 USB DAC NDK 引擎与 ARM/R8 精简)
│   ├── compose_compiler_config.conf                 # Compose 编译器稳定性白名单配置
│   ├── proguard-rules.pro                           # Release 混淆、R8 精简、Gson 模型保留与日志剥离规则
│   └── src/
│       ├── phone/                                   # 手机变体专属 Manifest (ACTION_SEND / RECORD_AUDIO / locales_config)、桌面听歌识曲快捷方式与 AppRootEntry 入口
│       ├── tablet/                                  # 平板变体专属 Manifest (ACTION_SEND / RECORD_AUDIO / locales_config)、桌面听歌识曲快捷方式与 AppRootEntry 入口
│       ├── car/                                     # 车机独立变体专属源码与资源（流光玻璃座舱 UI、防伪点火续播接收器与 4×2 车机小组件）
│       ├── main/
│       │   ├── AndroidManifest.xml                  # 应用组件、MediaLibraryService、车联声明、四规格桌面小组件、禁备份与权限声明
│       │   ├── baseline-prof.txt                    # ART Baseline Profile：侧载安装后自动 AOT 编译冷启与 120Hz 滚动热路径
│       │   ├── assets/verification/                 # 本地安全验证 WASM 与严格 CSP 隔离页面
│       │   ├── cpp/                                 # 零第三方依赖纯 C++17 Linux usbdevfs UAC1/UAC2 用户态 USB DAC 独占引擎（16KB 页对齐，car 变体物理排除）
│       │   ├── java/com/concept/music/
│       │   │   ├── ConceptMusicApp.kt               # Application 入口、并行预热、车机冷启动瘦身与安全 Coil 图像管线
│       │   │   ├── MainActivity.kt                  # 宿主 Activity：单层 96dp 启动页、singleTask 返回栈协同与动态 120Hz LTPO 投票
│       │   │   ├── data/
│       │   │   │   ├── kugou/                       # 酷狗概念版 (appid=3116) 纯端侧协议层、独立 QQ 扫码 OAuth 网关、Fail-Safe AES-256 会话存储与防互踢传输网关
│       │   │   │   ├── model/                       # 领域数据模型与零反射流式稀疏 FastModelTypeAdapters
│       │   │   │   ├── recommendation/              # 新一代端云混合推荐引擎（BetaBanditArm / 4D MMR / 跨语种扩散）、长期画像与曲目元数据缓存
│       │   │   │   ├── repository/                  # 本地音乐扫描、纯本地歌单零云同步、封面覆盖、播放历史、本机听歌统计与 SWR/云盘缓存仓库
│       │   │   │   ├── share/                       # 酷狗双端双向分享与零网络离线链接解析器
│       │   │   │   └── vip/                         # 全局仓库门面 (VipManager) 与双通道听歌等级管理
│       │   │   ├── service/                         # Media3 MediaLibraryService、USB DAC 独占、双轨等功率 DSP 交叉淡入淡出、FFmpeg 混合解码与 Audio Offload、64-bit DSP & 分段 FFT 卷积、四类蓝牙路由、锁屏/桌面歌词与权限中心
│       │   │   ├── ui/                              # Jetpack Compose 声明式界面（account / comment / components / home / library / lyric / navigation / search / settings / theme / viewmodel）
│       │   │   ├── widget/                          # 液态杂志/轻盈水彩画廊双风格四规格桌面小组件、车机 4×2 独立渲染器与全厂商一键添加适配器
│       │   │   └── util/                            # 全链路安全守卫 (SecurityGuards)、轻量应用语言管理 (AppLanguageManager)、原子持久化 (AtomicFilePersistence) 与有界内存缓存 (BoundedLruCache)
│       │   └── res/                                 # Android 资源（含日夜自适应微风声羽双套图标/单色层、values-en 极简英文文案、小组件布局/WebP 预览、automotive_app_desc、network_security_config 与 data_extraction_rules）
│       ├── test/java/com/concept/music/             # 43 组 JVM 单元与基准回归测试套件（跨 phone/tablet/car 三变体全覆盖）
│       └── androidTest/java/com/concept/music/      # 仪器化测试（加密存储与 WebView WASM 验证）
├── gradle/wrapper/                                  # Gradle 8.7 Wrapper
├── build.gradle.kts                                 # 根项目构建脚本
├── settings.gradle.kts                              # 仓库与模块配置
├── CHANGELOG.md                                     # 版本更新日志 (Keep a Changelog)
├── THIRD_PARTY_NOTICES.md                           # 第三方开源组件与上游协议致谢声明
└── LICENSE                                          # GNU General Public License v3.0
```

---

## 七、使用小贴士

* **关于音乐下载与歌词保存模块**：为保持界面默认纯净合规，下载功能默认处于关闭与隐藏状态（设置页与歌曲菜单均不显示下载入口）。如个人本地学习测试确需使用，可前往 **「设置 → 权限管理」** 手动开启 **「音乐下载与歌词保存」** 开关，解锁后可在 **「设置 → 下载」** 中通过系统目录选择器自定义音频与 `.lrc` 歌词保存路径（默认自动内嵌 1000P 高清封面、歌曲标签与时间轴歌词，并可按需开启同步生成独立 `.lrc` 文件），亦可从「我的」页顶栏快捷查看下载队列。
* **版本更新记录**：所有历史版本的完整变更明细均同步维护在 [CHANGELOG.md](CHANGELOG.md) 中，并与应用内 **「设置 → 关于 → 版本更新日志」** 及 [GitHub Releases](https://github.com/reneryi7/BreezeMusic-Android/releases) 保持一致。

---

## 八、免责与版权声明

1. **非商业学习性质**：本项目（**BreezeMusic Android / 微风音乐安卓端**）系完全开源、非营利性质的个人计算机软件工程与移动开发技术探索项目，旨在实践 Kotlin 协程并发、Jetpack Compose 声明式 UI、AndroidX Media3 实时音频数字信号处理（DSP）、端侧安全加固及平板自适应架构设计。本项目仅供个人学习、技术交流与编程研究使用，严禁用于任何商业牟利、付费售卖或违规分发。
2. **音乐版权归属**：本应用与任何商业音乐平台及原厂均无从属或官方关联，自身不存储、不托管、不分发任何受版权保护的音频、歌词或封面文件。应用内展示及播放内容均由用户端直连公开网络接口获取，其著作权与邻接权均归原版权方及唱片公司所有。请支持正版音乐，自觉遵守当地法律法规与相关服务条款；任何个人学习测试产生的本地文件请于 24 小时内自行删除。

---

## 九、开源致谢

* [MakcRe/KuGouMusicApi](https://github.com/MakcRe/KuGouMusicApi)：提供了详实的酷狗音乐与酷狗概念版协议研究基础（MIT License）。
* [lisalee23042605/kgmusicbot](https://github.com/lisalee23042605/kgmusicbot)：提供了多音质下载与音频封面/歌词标签内嵌的实现参考。
* [AndroidX Media3](https://developer.android.com/media/media3)、[Jellyfin Media3 FFmpeg Decoder](https://github.com/jellyfin/jellyfin-androidx-media)（GPL-3.0）、[Jetpack Compose](https://developer.android.com/jetpack/compose)、[OkHttp](https://square.github.io/okhttp/) & [Coil](https://coil-kt.github.io/coil/)：提供了现代化的 Android 媒体播放、Hi-Res FFmpeg 音频软解扩展、声明式 UI、网络与图像管线生态支持。
* 更多上游开源依赖与协议说明请参见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)。

---

## 十、开源许可证 (License)

本项目基于 **[GNU General Public License v3.0 (GPL-3.0)](LICENSE)** 协议开源，与桌面端 [BreezeMusic-Desktop](https://github.com/reneryi7/BreezeMusic-Desktop) 保持完全一致。任何人均可自由学习、修改与分享，但任何基于本项目的衍生作品或二次分发版本均须保持相同的 GPL-3.0 开源协议，且不得闭源用于商业牟利。
