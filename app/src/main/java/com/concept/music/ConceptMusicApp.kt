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
import kotlinx.coroutines.launch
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
        val playerPrefs = appCtx.getSharedPreferences("concept_player_prefs", MODE_PRIVATE)
        val autoPlayOnStartup = playerPrefs.getBoolean("auto_play_on_startup", BuildConfig.IS_CAR_FLAVOR)
        // 启动瞬间并发预热 SimpleCache 索引与冷启动自动续播曲目音源解析，与 Activity 渲染和 Service 绑定完全重叠
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { com.concept.music.service.AudioCacheManager.getCache(appCtx) }
            if (autoPlayOnStartup) {
                runCatching { prewarmStartupResumeTrack(appCtx, playerPrefs) }
            }
        }
        // 将音效、桌面歌词与下载等组件的磁盘配置读取全部下沉至后台 IO 线程池，缩短冷启动图标页停留时间；
        // 车机独立包（IS_CAR_FLAVOR）彻底跳过悬浮歌词/下载/白噪音/专注舱初始化，并将 VIP 守护延后 8 秒错峰执行，优先保障点火即播。
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { com.concept.music.service.AudioEffectManager.init(appCtx) }
            runCatching { com.concept.music.widget.BreezeWidgetPrefs.init(appCtx) }
            if (BuildConfig.IS_CAR_FLAVOR) {
                runCatching { CarSessionManager.init(appCtx) }
                delay(8_000L)
                runCatching { VipGuardianManager.init(appCtx) }
            } else {
                runCatching { SystemLyricBridge.init(appCtx) }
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
                gson.fromJson(fastSongJson, com.concept.music.data.model.Song::class.java)?.sanitizeFromJson()
            }.getOrNull()
        } else {
            val queueJson = prefs.getString("saved_queue_json_$userScopeKey", null)
                ?: if (uid == null) prefs.getString("saved_queue_json", null) else null
            if (queueJson.isNullOrBlank() || queueJson.trim() == "[]") null
            else runCatching {
                val type = object : com.google.gson.reflect.TypeToken<List<com.concept.music.data.model.Song>>() {}.type
                val list = gson.fromJson<List<com.concept.music.data.model.Song>>(queueJson, type).orEmpty()
                val idx = prefs.getInt("saved_current_index_$userScopeKey", prefs.getInt("saved_current_index", 0))
                    .coerceIn(0, (list.size - 1).coerceAtLeast(0))
                list.getOrNull(idx)?.sanitizeFromJson()
            }.getOrNull()
        } ?: return

        if (song.isLocalSong) return

        // 若上次解析的同一曲目完整音频已落盘在 SimpleCache，冷启动可直接走零网络快播，无需预请求网络
        val cachedSongId = prefs.getString("saved_last_resolved_song_id_$userScopeKey", null)
        val cachedKey = prefs.getString("saved_last_resolved_cache_key_$userScopeKey", null)
        if (cachedSongId == song.id && !cachedKey.isNullOrBlank() &&
            com.concept.music.service.AudioCacheManager.isFullyCached(appCtx, cachedKey)
        ) {
            return
        }

        val savedQualityName = prefs.getString("preferred_quality_v2", com.concept.music.data.model.AudioQuality.HIGH.name)
            ?: com.concept.music.data.model.AudioQuality.HIGH.name
        val savedQuality = runCatching { com.concept.music.data.model.AudioQuality.valueOf(savedQualityName) }
            .getOrDefault(com.concept.music.data.model.AudioQuality.HIGH)
        val wifiOnlyLossless = prefs.getBoolean("wifi_only_lossless", false)
        val effectivePref = if (wifiOnlyLossless && savedQuality.ordinal >= com.concept.music.data.model.AudioQuality.LOSSLESS.ordinal) {
            val isWifi = runCatching {
                val cm = appCtx.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
                caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true ||
                    caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) == true
            }.getOrDefault(true)
            if (isWifi) savedQuality else com.concept.music.data.model.AudioQuality.HIGH
        } else savedQuality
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
