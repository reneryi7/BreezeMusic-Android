package com.concept.music

import android.app.Application
import android.content.ComponentCallbacks2
import android.os.Build
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.GifDecoder
import coil.decode.ImageDecoderDecoder
import coil.disk.DiskCache
import coil.imageLoader
import coil.memory.MemoryCache
import com.concept.music.data.kugou.NetworkClientProvider
import com.concept.music.data.vip.VipManager
import com.concept.music.service.AmbientSoundManager
import com.concept.music.service.CarSessionManager
import com.concept.music.service.FocusPodManager
import com.concept.music.service.MusicDownloadManager
import com.concept.music.service.SystemLyricBridge
import com.concept.music.service.VipGuardianManager
import com.concept.music.ui.theme.CarPerformanceManager
import com.concept.music.ui.theme.ThemeManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Dispatcher
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLException

internal fun shouldClearFullRuntimeCachesOnTrimMemory(level: Int): Boolean =
    level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
        level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
        level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE

class ConceptMusicApp : Application(), ImageLoaderFactory {
    companion object {
        private val deferredCoreInitDone = AtomicBoolean(false)
        private val deferredVipGuardianInitDone = AtomicBoolean(false)
        private val foregroundPrewarmStarted = AtomicBoolean(false)

        /**
         * 幂等按需初始化错峰次级服务：
         * - 常规冷启动由 Application 延迟 650ms 在 IO 线程触发，确保首帧绘制与起播音频零竞争；
         * - 若在 0~650ms 窗口内被广播/小组件/页面提前触发，可安全同步补齐且杜绝重复初始化。
         */
        internal fun ensureDeferredServicesInitialized(
            context: android.content.Context,
            includeVipGuardian: Boolean = !BuildConfig.IS_CAR_FLAVOR
        ) {
            val appCtx = context.applicationContext ?: context
            if (deferredCoreInitDone.compareAndSet(false, true)) {
                runCatching { com.concept.music.widget.BreezeWidgetPrefs.init(appCtx) }
                if (BuildConfig.IS_CAR_FLAVOR) {
                    runCatching { CarSessionManager.init(appCtx) }
                } else {
                    runCatching { SystemLyricBridge.init(appCtx) }
                    runCatching { MusicDownloadManager.init(appCtx) }
                    runCatching { AmbientSoundManager.init(appCtx) }
                    runCatching { FocusPodManager.init(appCtx) }
                }
            }
            if (includeVipGuardian && deferredVipGuardianInitDone.compareAndSet(false, true)) {
                runCatching { VipGuardianManager.init(appCtx) }
            }
        }

        private const val IMAGE_REFERER = "https://www.kugou.com/"
        private const val IMAGE_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
        private const val MAX_IMAGE_REDIRECT_HOPS = 5
        private val NON_PUBLIC_IMAGE_HOSTS = setOf(
            "gateway.kugou.com",
            "gatewayretry.kugou.com",
            "login.user.kugou.com",
            "login-user.kugou.com",
            "userservice.kugou.com",
            "vip.kugou.com",
            "tracker.kugou.com"
        )
    }

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.IS_CAR_FLAVOR) {
            CarPerformanceManager.init(this)
        }
        com.concept.music.util.AppLanguageManager.init(this)
        ThemeManager.init(this)
        com.concept.music.service.AppPermissionManager.init(this)
        VipManager.initialize(this)
        val appCtx = applicationContext
        // P1-7：严格区分「无界面后台唤醒」（VipGuardianJobService / 小组件广播 / 开机续播）与「前台冷启」：
        // - 无界面后台唤醒仅保留轻量网络回调与按需初始化，跳过舞台背景位图烘焙、4 域名 DNS 预解析、Coil journal 预热、迷你条封面下载与 SimpleCache 扫盘；
        // - 前台启动在首个 Activity onActivityPreCreated (API 29+) / onActivityCreated 立即触发后台 IO 并发预热，T=0ms 首帧速度 100% 不变。
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            private var resumedCount = 0

            override fun onActivityPreCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) {
                triggerForegroundColdStartPrewarmOnce(appCtx)
            }

            override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) {
                triggerForegroundColdStartPrewarmOnce(appCtx)
            }

            override fun onActivityStarted(activity: android.app.Activity) = Unit

            override fun onActivityResumed(activity: android.app.Activity) {
                resumedCount++
                val isMultiWindow = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    runCatching { activity.isInMultiWindowMode }.getOrDefault(false)
                } else false
                com.concept.music.widget.BreezeWidgetManager.setAppFullscreenForeground(appCtx, !isMultiWindow)
            }

            override fun onActivityPaused(activity: android.app.Activity) {
                resumedCount = (resumedCount - 1).coerceAtLeast(0)
                if (resumedCount == 0) {
                    com.concept.music.widget.BreezeWidgetManager.setAppFullscreenForeground(appCtx, false)
                }
            }

            override fun onActivityStopped(activity: android.app.Activity) = Unit
            override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) = Unit
            override fun onActivityDestroyed(activity: android.app.Activity) = Unit
        })
    }

    private fun triggerForegroundColdStartPrewarmOnce(appCtx: android.content.Context) {
        if (!foregroundPrewarmStarted.compareAndSet(false, true)) return
        // 将 ConnectivityManager 网络回调注册、SharedPreferences 加载、音效参数预热、核心域名 DNS 预解析、
        // 舞台背景 GPU 位图烘焙、SimpleCache 索引初始化与冷启动续播曲目预解析全部下沉至后台 IO 并发执行，
        // 彻底避免主线程 Binder IPC 与 awaitLoadedLocked() 锁等待，并与 Activity 首帧及 Service 绑定完全重叠
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            launch {
                runCatching {
                    com.concept.music.util.SecurityGuards.registerNetworkChangeDnsInvalidation(appCtx) {
                        NetworkClientProvider.evictIdleConnectionsAsync()
                    }
                }
            }
            launch { runCatching { com.concept.music.ui.theme.prewarmConceptStageBackground(appCtx) } }
            // 第一优先级并行预热音效配置，确保自动续播窗口落地时 DSP 参数 100% 就绪零热切换杂音
            launch { runCatching { com.concept.music.service.AudioEffectManager.init(appCtx) } }
            // 并行预热核心网关/封面 CDN DNS 与 OkHttp TLS 基础设施，消除首屏首连与切歌起播时的串行 netd DNS 阻塞
            if (com.concept.music.service.AppPermissionManager.isPermissionEnabled(
                    com.concept.music.service.AppPermissionType.NETWORK_ACCESS
                )
            ) {
                launch { runCatching { NetworkClientProvider.baseClient } }
                NetworkClientProvider.CORE_PREWARM_HOSTS.forEach { host ->
                    launch { NetworkClientProvider.prewarmCoreHostDns(host) }
                }
            }
            val playerPrefs = appCtx.getSharedPreferences("concept_player_prefs", MODE_PRIVATE)
            val autoPlayOnStartup = playerPrefs.getBoolean("auto_play_on_startup", BuildConfig.IS_CAR_FLAVOR)
            // 将 SimpleCache 建库/索引扫描独立并发执行，彻底解除对 prewarmStartupResumeTrack 的 60~180ms 串行阻塞！
            launch { runCatching { com.concept.music.service.AudioCacheManager.getCache(appCtx) } }
            // 统一在后台 IO 预热 Coil ImageLoader 并预先打开 DiskLruCache journal，
            // 彻底消除首屏 12 张封面并发加载时全部阻塞在 DiskLruCache.initialize() 同步监视器上（实机 atrace 曾高达 297ms）
            launch {
                prewarmCoilDiskCacheJournal(imageLoader)
            }
            // T=0ms 第一时间并发发起冷启动续播曲目预解析与迷你条封面预热，使网络解析与 Activity 首帧/Service 绑定 100% 重叠
            launch { runCatching { prewarmStartupResumeTrack(appCtx, playerPrefs, autoPlayOnStartup = autoPlayOnStartup) } }
            // 非首声次级服务与磁盘配置错峰初始化，将冷启动头 650ms 100% 让给首页首帧绘制、本地缓存水合与起播音频链路
            launch {
                delay(650L)
                if (!BuildConfig.IS_CAR_FLAVOR) {
                    launch(Dispatchers.Default) {
                        runCatching { com.concept.music.ui.components.prewarmMasterVinylDiscTexture() }
                    }
                    launch(Dispatchers.IO) {
                        runCatching { com.concept.music.ui.components.resolveAppVersionInfo(appCtx) }
                    }
                }
                if (BuildConfig.IS_CAR_FLAVOR) {
                    ensureDeferredServicesInitialized(appCtx, includeVipGuardian = false)
                    delay(8_000L)
                    ensureDeferredServicesInitialized(appCtx, includeVipGuardian = true)
                } else {
                    ensureDeferredServicesInitialized(appCtx, includeVipGuardian = true)
                }
            }
        }
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    private fun prewarmCoilDiskCacheJournal(loader: ImageLoader) {
        runCatching {
            loader.diskCache?.openSnapshot("__breeze_journal_warmup__")?.close()
        }
    }

    private suspend fun prewarmStartupResumeTrack(
        appCtx: android.content.Context,
        prefs: android.content.SharedPreferences,
        autoPlayOnStartup: Boolean = true
    ) {
        if (!com.concept.music.service.AppPermissionManager.isPermissionEnabled(
                com.concept.music.service.AppPermissionType.NETWORK_ACCESS
            )
        ) return
        val uid = VipManager.accounts.state.value.currentId
        val userScopeKey = uid ?: "guest"
        val fastSongJson = prefs.getString("saved_current_song_json_$userScopeKey", null)
        val song: com.concept.music.data.model.Song = if (!fastSongJson.isNullOrBlank()) {
            runCatching {
                com.concept.music.data.kugou.FastModelTypeAdapters.parseSongJson(fastSongJson)?.let {
                    com.concept.music.service.PlaybackCoordinator.sanitizePersistedStartupSong(it)
                }
            }.getOrNull()
        } else {
            val queueJson = com.concept.music.service.PlaybackCoordinator.readPersistedQueueJson(appCtx, prefs, uid)
            if (queueJson.isNullOrBlank() || queueJson.trim() == "[]") null
            else runCatching {
                val type = object : com.google.gson.reflect.TypeToken<List<com.concept.music.data.model.Song>>() {}.type
                val list = com.concept.music.data.kugou.KugouSigner.gson
                    .fromJson<List<com.concept.music.data.model.Song>>(queueJson, type)
                    .orEmpty()
                val idx = prefs.getInt("saved_current_index_$userScopeKey", prefs.getInt("saved_current_index", 0))
                    .coerceIn(0, (list.size - 1).coerceAtLeast(0))
                list.getOrNull(idx)?.let {
                    com.concept.music.service.PlaybackCoordinator.sanitizePersistedStartupSong(it)
                }
            }.getOrNull()
        } ?: return

        // 提前在后台 IO 将迷你播放条 132px 缩略封面解码预热进 Coil MemoryCache，消除首屏黑胶圆盘前几帧灰底闪变
        if (song.coverUrl.isNotBlank() && !BuildConfig.IS_CAR_FLAVOR) {
            runCatching {
                val thumb150 = com.concept.music.ui.components.normalizeKugouThumbUrl(song.coverUrl, "150")
                if (thumb150.isNotEmpty()) {
                    val managedLocal = com.concept.music.data.repository.PlaylistCoverOverrideRepository
                        .resolveVerifiedManagedCoverFile(appCtx, thumb150)
                    imageLoader.enqueue(
                        coil.request.ImageRequest.Builder(appCtx)
                            .data(managedLocal ?: thumb150)
                            .size(132, 132)
                            .precision(coil.size.Precision.INEXACT)
                            .memoryCacheKey("${thumb150}_s132")
                            .diskCacheKey(thumb150)
                            .allowHardware(Build.VERSION.SDK_INT < 34)
                            .crossfade(false)
                            .build()
                    )
                }
            }
        }

        if (!autoPlayOnStartup || song.isLocalSong) return

        // 若同一曲目已完整落盘，或短期有效 URL 对应的流头与断点窗口已在 SimpleCache 命中，冷启动可直接零网络快播
        val cachedSongId = prefs.getString("saved_last_resolved_song_id_$userScopeKey", null)
        val cachedKey = prefs.getString("saved_last_resolved_cache_key_$userScopeKey", null)
        if (cachedSongId == song.id && !cachedKey.isNullOrBlank()) {
            if (com.concept.music.service.AudioCacheManager.isFullyCached(appCtx, cachedKey)) {
                return
            }
            val resolvedAtMs = prefs.getLong("saved_last_resolved_at_ms_$userScopeKey", 0L)
            val urlFresh = resolvedAtMs > 0L &&
                (System.currentTimeMillis() - resolvedAtMs) in 0L..com.concept.music.service.PlaybackCoordinator.FRESH_RESOLVED_URL_MAX_AGE_MS
            val savedPosMs = prefs.getLong("saved_position_ms_$userScopeKey", prefs.getLong("saved_position_ms", 0L)).coerceAtLeast(0L)
            val savedSize = prefs.getLong("saved_last_resolved_size_$userScopeKey", song.fileSizeByte)
            if (urlFresh && com.concept.music.service.AudioCacheManager.hasPlayableResumeCacheWindow(
                    context = appCtx,
                    cacheKey = cachedKey,
                    seekPositionMs = savedPosMs,
                    durationMs = song.durationMs,
                    fallbackFileSizeBytes = savedSize
                )
            ) {
                return
            }
        }

        // 未命中本地音频缓存、确需联网解析播放链接时，事件驱动避让冷启动 RESTORING 会话刷新（最多 600ms，零 40ms 轮询）
        if (VipManager.accounts.state.value.auth == com.concept.music.data.kugou.AuthState.RESTORING) {
            withTimeoutOrNull(600L) {
                VipManager.accounts.state.first { it.auth != com.concept.music.data.kugou.AuthState.RESTORING }
            }
        }

        val savedQualityName = prefs.getString("preferred_quality_v2", com.concept.music.data.model.AudioQuality.HIGH.name)
            ?: com.concept.music.data.model.AudioQuality.HIGH.name
        val savedQuality = runCatching { com.concept.music.data.model.AudioQuality.valueOf(savedQualityName) }
            .getOrDefault(com.concept.music.data.model.AudioQuality.HIGH)
        val wifiOnlyLossless = prefs.getBoolean("wifi_only_lossless", false)
        val effectivePref = com.concept.music.service.PlaybackCoordinator.resolveStartupNetworkAwareQuality(
            context = appCtx,
            preferred = savedQuality,
            wifiOnlyLossless = wifiOnlyLossless
        )
        val playQuality = if (effectivePref in song.effectiveQualities) effectivePref else song.highestQuality
        runCatching {
            VipManager.music.resolvePlayback(song, playQuality, useAccompaniment = false)
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (BuildConfig.IS_CAR_FLAVOR) {
            runCatching { CarPerformanceManager.refreshHardwareAndThermal(this) }
        }
        val isPlaybackActive = com.concept.music.service.PlaybackService.isAppPlaybackActive
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            runCatching { com.concept.music.service.PlaybackService.onAppTrimMemory(releaseSecondaryIfIdle = true) }
            // 退入后台保留最近 24 条热封面色板，避免切回前台反复重跑 64x64 OKLab K-Means++
            runCatching { com.concept.music.ui.components.coverPaletteMemoryCache.trimToSize(24) }
            runCatching { com.concept.music.service.AudioEffectManager.trimMemoryCaches(fullTrim = false) }
            runCatching { VipManager.trimMemoryCaches(fullTrim = false, isPlaybackActive = isPlaybackActive) }
            if (!isPlaybackActive) {
                runCatching { VipManager.music.trimNonEssentialRuntimeCaches() }
            }
        }
        // 修复 TRIM_MEMORY_UI_HIDDEN(20) > TRIM_MEMORY_RUNNING_LOW(10) 常量大小陷阱：
        // 仅在真正面临前台内存紧张或后台中/重度回收压力时清空全量图片、SWR 内存副本、小组件位图缓存与空闲 TLS 连接池，真正保留切后台播放态豁免。
        if (shouldClearFullRuntimeCachesOnTrimMemory(level)) {
            runCatching { com.concept.music.service.PlaybackService.onAppTrimMemory(releaseSecondaryIfIdle = true) }
            runCatching { com.concept.music.ui.components.coverPaletteMemoryCache.clear() }
            runCatching { com.concept.music.ui.components.clearFailedCoverPaletteCache() }
            runCatching { com.concept.music.ui.theme.clearCoverColorRolesCache() }
            runCatching { com.concept.music.ui.components.clearCoverBlurScrimCache() }
            runCatching { com.concept.music.service.AudioEffectManager.trimMemoryCaches(fullTrim = true) }
            runCatching { imageLoader.memoryCache?.clear() }
            runCatching { com.concept.music.ui.components.clearBakedSoftShadowCache() }
            runCatching { VipManager.trimMemoryCaches(fullTrim = true, isPlaybackActive = isPlaybackActive) }
            runCatching { com.concept.music.widget.BreezeWidgetArtPipeline.clearMemoryCaches() }
            runCatching { com.concept.music.widget.BreezeWidgetRenderer.clearMemoryCaches() }
            runCatching { com.concept.music.widget.BreezeWidgetManager.clearOptionsCache() }
            NetworkClientProvider.evictIdleConnectionsAsync()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        val isPlaybackActive = com.concept.music.service.PlaybackService.isAppPlaybackActive
        runCatching { com.concept.music.service.PlaybackService.onAppTrimMemory(releaseSecondaryIfIdle = true) }
        runCatching { com.concept.music.ui.components.coverPaletteMemoryCache.clear() }
        runCatching { com.concept.music.ui.components.clearFailedCoverPaletteCache() }
        runCatching { com.concept.music.ui.theme.clearCoverColorRolesCache() }
        runCatching { com.concept.music.ui.components.clearCoverBlurScrimCache() }
        runCatching { com.concept.music.service.AudioEffectManager.trimMemoryCaches(fullTrim = true) }
        runCatching { imageLoader.memoryCache?.clear() }
        runCatching { com.concept.music.ui.components.clearBakedSoftShadowCache() }
        runCatching { VipManager.trimMemoryCaches(fullTrim = true, isPlaybackActive = isPlaybackActive) }
        runCatching { com.concept.music.widget.BreezeWidgetArtPipeline.clearMemoryCaches() }
        runCatching { com.concept.music.widget.BreezeWidgetRenderer.clearMemoryCaches() }
        runCatching { com.concept.music.widget.BreezeWidgetManager.clearOptionsCache() }
        NetworkClientProvider.evictIdleConnectionsAsync()
    }

    override fun newImageLoader(): ImageLoader {
        val isCar = BuildConfig.IS_CAR_FLAVOR
        val carCaps = if (isCar) CarPerformanceManager.capabilities.value else null
        val isLegacyTierDevice = Build.VERSION.SDK_INT <= Build.VERSION_CODES.R
        // 复用全局单一 OkHttp 弹性线程池，同时保持图片专属并发配额隔离
        val imageDispatcher = Dispatcher(NetworkClientProvider.sharedNetworkExecutor).apply {
            maxRequests = when {
                isCar -> 14
                isLegacyTierDevice -> 18
                else -> 32
            }
            maxRequestsPerHost = when {
                isCar -> 5
                isLegacyTierDevice -> 8
                else -> 12
            }
        }

        // 单层直通安全图片 OkHttpClient（复用全局共享连接池 + 专属 imageDispatcher）：
        // 1. 直接基于 chain.proceed() 执行，100% 保留 OkHttp / Coil 原生取消传播——LazyColumn 高速滑动时离屏请求瞬时中止，
        //    彻底消除旧版内层同步 newCall().execute() 导致的取消失效与带宽雪崩；
        // 2. 逐跳在连接前校验公网 URL 与 publicOnlyDns 防重绑定，并对酷狗静态图片 CDN 提供 HTTPS -> HTTP 降级容错。
        val okHttpClient = okhttp3.OkHttpClient.Builder()
            .connectionPool(NetworkClientProvider.sharedConnectionPool)
            .dispatcher(imageDispatcher)
            .dns(com.concept.music.util.SecurityGuards.publicOnlyDns)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .addNetworkInterceptor { chain ->
                if (!com.concept.music.util.SecurityGuards.isSafeExternalMediaHttpUrl(chain.request().url)) {
                    throw java.io.IOException("已拦截指向非公网或不安全地址的图片重定向跳转")
                }
                chain.proceed(chain.request())
            }
            .addInterceptor { chain ->
                if (!com.concept.music.service.AppPermissionManager.isPermissionEnabled(
                        com.concept.music.service.AppPermissionType.NETWORK_ACCESS
                    )
                ) {
                    throw java.io.IOException("已关闭「网络访问与网络状态检测」权限，离线隔离模式已拦截在线图片加载")
                }
                var currentReq = chain.request().newBuilder()
                    .header("Referer", IMAGE_REFERER)
                    .header("User-Agent", IMAGE_USER_AGENT)
                    .build()
                var sslFallbackUsed = false

                var hop = 0
                while (hop <= MAX_IMAGE_REDIRECT_HOPS) {
                    if (chain.call().isCanceled()) {
                        throw java.io.IOException("Canceled")
                    }
                    if (!com.concept.music.util.SecurityGuards.isSafeExternalMediaHttpUrl(currentReq.url)) {
                        throw java.io.IOException("已拦截指向非公网或不安全地址的图片请求")
                    }
                    val resp = try {
                        chain.proceed(currentReq)
                    } catch (sslEx: SSLException) {
                        val url = currentReq.url
                        val host = url.host.lowercase()
                        val isPublicImageCdn = !sslFallbackUsed &&
                            url.isHttps &&
                            (host.endsWith(".kugou.com") || host.endsWith(".kgimg.com")) &&
                            !host.endsWith(".user.kugou.com") &&
                            host !in NON_PUBLIC_IMAGE_HOSTS
                        if (isPublicImageCdn) {
                            sslFallbackUsed = true
                            currentReq = currentReq.newBuilder()
                                .url(url.newBuilder().scheme("http").build())
                                .build()
                            continue
                        }
                        throw sslEx
                    }

                    val code = resp.code
                    if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                        val loc = resp.header("Location")?.trim().orEmpty()
                        if (loc.isEmpty()) {
                            return@addInterceptor resp
                        }
                        val nextUrl = resp.request.url.resolve(loc)
                        resp.close()
                        if (nextUrl == null || !com.concept.music.util.SecurityGuards.isSafeExternalMediaHttpUrl(nextUrl)) {
                            throw java.io.IOException("已拦截指向非公网或不安全地址的图片重定向跳转")
                        }
                        currentReq = currentReq.newBuilder().url(nextUrl).build()
                        hop++
                        continue
                    }
                    return@addInterceptor resp
                }
                throw java.io.IOException("图片重定向跳数超过安全上限 ($MAX_IMAGE_REDIRECT_HOPS)")
            }
            .build()

        // Android 14+ (API 34+) 保持 allowHardware(false) + ARGB_8888 并剥离非标 AGTM Gainmap（防 libhwui 原生闪退）；
        // Android 8~13 (API 26~33) 启用硬件位图直传 GPU 纹理 + allowRgb565(true)（不透明 JPEG 封面显存与上传带宽减半、缓存容量翻倍）
        val allowHardwareBitmaps = Build.VERSION.SDK_INT < 34
        return ImageLoader.Builder(this)
            .okHttpClient(okHttpClient)
            .allowHardware(allowHardwareBitmaps)
            .allowRgb565(allowHardwareBitmaps)
            .bitmapConfig(android.graphics.Bitmap.Config.ARGB_8888)
            .components {
                // 车机独立包无评论区表情包，跳过 GIF 动图解码器降低内存与初始化开销
                if (!isCar) {
                    if (Build.VERSION.SDK_INT >= 28) {
                        add(ImageDecoderDecoder.Factory())
                    } else {
                        add(GifDecoder.Factory())
                    }
                }
                add(coil.intercept.Interceptor { chain ->
                    val result = chain.proceed(chain.request)
                    if (Build.VERSION.SDK_INT >= 34 && result is coil.request.SuccessResult) {
                        val bmp = (result.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                        if (bmp != null && bmp.hasGainmap()) {
                            runCatching { bmp.gainmap = null }
                        }
                    }
                    result
                })
            }
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(carCaps?.coilMemoryCachePercent ?: 0.25)
                    .strongReferencesEnabled(true)
                    .weakReferencesEnabled(true)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .apply {
                        if (isCar) {
                            maxSizeBytes(40L * 1024L * 1024L)
                        } else {
                            maxSizePercent(0.05)
                        }
                    }
                    .build()
            }
            // Android 11 及以下老设备全局关闭默认 CrossfadeDrawable 双图透明混合，消除清缓存后集中出图时的 GPU 过绘与 FBO 抖动
            .crossfade(if (isLegacyTierDevice) 0 else if (isCar) 100 else 120)
            .respectCacheHeaders(false)
            .build()
    }
}
