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
import javax.net.ssl.SSLException

class ConceptMusicApp : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.IS_CAR_FLAVOR) {
            CarPerformanceManager.init(this)
        }
        ThemeManager.init(this)
        com.concept.music.service.AppPermissionManager.init(this)
        VipManager.initialize(this)
        val appCtx = applicationContext
        // 将 SharedPreferences 加载、SimpleCache 索引初始化、冷启动会话恢复与续播曲目预解析全部下沉至后台 IO 并发执行，
        // 彻底避免主线程首次访问 SharedPreferences 时触发 awaitLoadedLocked() 锁等待，并与 Activity 首帧及 Service 绑定完全重叠
        val bootIoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        bootIoScope.launch {
            val playerPrefs = appCtx.getSharedPreferences("concept_player_prefs", MODE_PRIVATE)
            val autoPlayOnStartup = playerPrefs.getBoolean("auto_play_on_startup", BuildConfig.IS_CAR_FLAVOR)
            if (autoPlayOnStartup) {
                // 在进程启动 t=0ms 即开启起播静默保护窗，确保 HomeViewModel / LibraryViewModel / 缓存扫描全部主动礼让起播
                com.concept.music.service.PlaybackCoordinator.beginStartupAudioQuietWindow(6_500L)
            }
            // 若已登录账号处于冷启动 RESTORING 状态，在 t=0ms 立即提前并发刷新会话 Token（内部由 refreshMutex 单飞去重），
            // 彻底消除隔夜/长时间静置后因等待 MainAppScaffold.ON_RESUME 才开始刷 Token 导致的续播竞态与试听降级
            if (VipManager.accounts.state.value.auth == com.concept.music.data.kugou.AuthState.RESTORING) {
                launch { runCatching { VipManager.accounts.restore() } }
            }
            runCatching { com.concept.music.service.AudioCacheManager.getCache(appCtx) }
            // 统一在后台 IO 预热 Coil ImageLoader（不受 autoPlayOnStartup 开关限制），消除首帧主线程构建 OkHttp+DiskCache 卡顿
            launch { runCatching { imageLoader } }
            if (autoPlayOnStartup) {
                runCatching { prewarmStartupResumeTrack(appCtx, playerPrefs) }
            }
        }
        // 将音效、桌面歌词与下载等组件的磁盘配置读取全部下沉至后台 IO 线程池，缩短冷启动图标页停留时间；
        // 非首播必需组件（下载队列/白噪音/专注舱/VIP守护）等待冷启动音频稳定后再初始化，把全部 CPU 与磁盘带宽让给音频起播。
        bootIoScope.launch {
            runCatching { com.concept.music.service.AudioEffectManager.init(appCtx) }
            runCatching { com.concept.music.widget.BreezeWidgetPrefs.init(appCtx) }
            if (BuildConfig.IS_CAR_FLAVOR) {
                runCatching { CarSessionManager.init(appCtx) }
                delay(8_000L)
                runCatching { VipGuardianManager.init(appCtx) }
            } else {
                runCatching { SystemLyricBridge.init(appCtx) }
                com.concept.music.service.PlaybackCoordinator.awaitStartupAudioStabilized(extraSettleMs = 200L)
                runCatching { MusicDownloadManager.init(appCtx) }
                runCatching { AmbientSoundManager.init(appCtx) }
                runCatching { FocusPodManager.init(appCtx) }
                runCatching { VipGuardianManager.init(appCtx) }
            }
        }
    }

    private suspend fun prewarmStartupResumeTrack(
        appCtx: android.content.Context,
        prefs: android.content.SharedPreferences
    ) {
        if (!com.concept.music.service.AppPermissionManager.isPermissionEnabled(
                com.concept.music.service.AppPermissionType.NETWORK_ACCESS
            )
        ) return
        val uid = VipManager.accounts.state.value.currentId
        val userScopeKey = uid ?: "guest"
        val gson = com.concept.music.data.kugou.KugouSigner.gson
        val fastSongJson = prefs.getString("saved_current_song_json_$userScopeKey", null)
        val song: com.concept.music.data.model.Song = if (!fastSongJson.isNullOrBlank()) {
            runCatching {
                gson.fromJson(fastSongJson, com.concept.music.data.model.Song::class.java)?.let {
                    com.concept.music.service.PlaybackCoordinator.sanitizePersistedStartupSong(it)
                }
            }.getOrNull()
        } else {
            val queueJson = com.concept.music.service.PlaybackCoordinator.readPersistedQueueJson(appCtx, prefs, uid)
            if (queueJson.isNullOrBlank() || queueJson.trim() == "[]") null
            else runCatching {
                val type = object : com.google.gson.reflect.TypeToken<List<com.concept.music.data.model.Song>>() {}.type
                val list = gson.fromJson<List<com.concept.music.data.model.Song>>(queueJson, type).orEmpty()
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
                        .resolveManagedCoverFile(appCtx, thumb150)
                        ?.takeIf { it.exists() && it.length() > 0L }
                    imageLoader.enqueue(
                        coil.request.ImageRequest.Builder(appCtx)
                            .data(managedLocal ?: thumb150)
                            .size(132, 132)
                            .precision(coil.size.Precision.INEXACT)
                            .memoryCacheKey("${thumb150}_s132")
                            .diskCacheKey(thumb150)
                            .allowHardware(false)
                            .crossfade(false)
                            .build()
                    )
                }
            }
        }

        if (song.isLocalSong) return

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

        // 未命中本地音频缓存、确需联网解析播放链接时，事件驱动等待 t=0ms 发起的会话刷新落定（最多 1200ms，零 40ms 轮询）
        if (VipManager.accounts.state.value.auth == com.concept.music.data.kugou.AuthState.RESTORING) {
            withTimeoutOrNull(1_200L) {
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
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            runCatching { com.concept.music.ui.components.coverPaletteMemoryCache.clear() }
            if (!com.concept.music.service.PlaybackService.isAppPlaybackActive) {
                runCatching { VipManager.music.trimNonEssentialRuntimeCaches() }
            }
        }
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
            level == ComponentCallbacks2.TRIM_MEMORY_COMPLETE ||
            level == ComponentCallbacks2.TRIM_MEMORY_MODERATE
        ) {
            runCatching { imageLoader.memoryCache?.clear() }
            runCatching { VipManager.music.clearRuntimeMetadataCache() }
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        runCatching { com.concept.music.ui.components.coverPaletteMemoryCache.clear() }
        runCatching { imageLoader.memoryCache?.clear() }
        runCatching { VipManager.music.clearRuntimeMetadataCache() }
    }

    override fun newImageLoader(): ImageLoader {
        val isCar = BuildConfig.IS_CAR_FLAVOR
        val carCaps = if (isCar) CarPerformanceManager.capabilities.value else null
        val imageDispatcher = Dispatcher().apply {
            maxRequests = if (isCar) 12 else 32
            maxRequestsPerHost = if (isCar) 4 else 10
        }

        // 预构建绑定专属 imageDispatcher 的无重定向安全图片传输客户端：
        // 既避免瀑布流图片加载争抢核心 API/切歌连接槽位，又消除每次图片请求克隆构建 OkHttpClient 的对象开销
        val safeImageTransportClient = NetworkClientProvider.baseClient.newBuilder()
            .dns(com.concept.music.util.SecurityGuards.publicOnlyDns)
            .dispatcher(imageDispatcher)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .addNetworkInterceptor { chain ->
                val hopUrl = chain.request().url.toString()
                if (!com.concept.music.util.SecurityGuards.isSafeExternalMediaUrl(hopUrl)) {
                    throw java.io.IOException("已拦截指向非公网或不安全地址的图片重定向跳转")
                }
                chain.proceed(chain.request())
            }
            .build()

        // 复用全局共享连接池，减少 TLS 握手与 Socket 创建开销；
        // 对酷狗静态图片 CDN (如 webimg.bssdl.kugou.com 等无多级通配符证书的子域) 提供 HTTPS -> HTTP 降级容错
        val okHttpClient = safeImageTransportClient.newBuilder()
            .addInterceptor { chain ->
                if (!com.concept.music.service.AppPermissionManager.isPermissionEnabled(
                        com.concept.music.service.AppPermissionType.NETWORK_ACCESS
                    )
                ) {
                    throw java.io.IOException("已关闭「网络访问与网络状态检测」权限，离线隔离模式已拦截在线图片加载")
                }
                val initialUrl = chain.request().url.toString()
                if (!com.concept.music.util.SecurityGuards.isSafeExternalMediaUrl(initialUrl)) {
                    throw java.io.IOException("已拦截指向非公网或不安全地址的图片请求")
                }
                val headers = mapOf(
                    "Referer" to "https://www.kugou.com/",
                    "User-Agent" to "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
                )
                try {
                    com.concept.music.util.SecurityGuards.executeSafeExternalMediaGet(
                        baseClient = safeImageTransportClient,
                        initialUrl = initialUrl,
                        headers = headers
                    )
                } catch (sslEx: SSLException) {
                    val url = chain.request().url
                    val host = url.host.lowercase()
                    val isPublicImageCdn = (host.endsWith(".kugou.com") || host.endsWith(".kgimg.com")) &&
                        !host.endsWith(".user.kugou.com") &&
                        host !in setOf(
                            "gateway.kugou.com",
                            "gatewayretry.kugou.com",
                            "login.user.kugou.com",
                            "login-user.kugou.com",
                            "userservice.kugou.com",
                            "vip.kugou.com",
                            "tracker.kugou.com"
                        )
                    if (url.isHttps && isPublicImageCdn) {
                        val fallbackUrl = url.newBuilder().scheme("http").build().toString()
                        com.concept.music.util.SecurityGuards.executeSafeExternalMediaGet(
                            baseClient = safeImageTransportClient,
                            initialUrl = fallbackUrl,
                            headers = headers
                        )
                    } else {
                        throw sslEx
                    }
                }
            }
            .build()

        // 必须保持 allowHardware(false) + ARGB_8888 并剥离 Gainmap：
        // 酷狗封面图含有非标 AGTM Gainmap 元数据，若使用 HARDWARE 位图在 Android 14+ 旋转/缩放绘制会触发 libhwui 原生闪退
        return ImageLoader.Builder(this)
            .okHttpClient(okHttpClient)
            .allowHardware(false)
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
            .crossfade(if (isCar) 140 else 220)
            .respectCacheHeaders(false)
            .build()
    }
}
