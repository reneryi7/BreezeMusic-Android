package com.concept.music.service

import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.runtime.Immutable
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.SimpleCache
import java.util.TreeSet
import coil.imageLoader
import com.concept.music.data.vip.VipManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

/**
 * 音频缓存容量上限档位
 */
enum class AudioCacheLimit(val label: String, val maxBytes: Long) {
    MB_512("512 MB", 512L * 1024L * 1024L),
    GB_1("1 GB", 1024L * 1024L * 1024L),
    GB_2("2 GB", 2048L * 1024L * 1024L),
    GB_5("5 GB", 5120L * 1024L * 1024L),
    GB_10("10 GB", 10240L * 1024L * 1024L)
}

/**
 * 项目全维度缓存分项统计快照：
 * 1. 流媒体音频缓存 (`concept_audio_stream_cache` - Media3 SimpleCache)
 * 2. 封面与评论图片缓存 (`image_cache` - Coil DiskCache + MemoryCache)
 * 3. 歌单与发现页 SWR 秒开缓存 (`swr_playlists` + `concept_discover_swr_cache_v3.xml`)
 * 4. KRC 逐字歌词、音源解析内存缓存与 WebView 验证临时缓存
 */
@Immutable
data class DetailedCacheStats(
    val audioCacheBytes: Long = 0L,
    val audioCachedKeysCount: Int = 0,
    val audioCacheMaxBytes: Long = 1024L * 1024L * 1024L,
    val imageDiskCacheBytes: Long = 0L,
    val imageMemoryCacheBytes: Long = 0L,
    val swrPlaylistDiskBytes: Long = 0L,
    val swrPlaylistCount: Int = 0,
    val swrDiscoverBytes: Long = 0L,
    val lyricCacheCount: Int = 0,
    val lyricEstimatedBytes: Long = 0L,
    val runtimeMetaCacheCount: Int = 0,
    val webViewAndTempBytes: Long = 0L,
    val audioBytes: Long = audioCacheBytes,
    val audioTrackCount: Int = audioCachedKeysCount,
    val imageDiskBytes: Long = imageDiskCacheBytes,
    val imageMemoryBytes: Long = imageMemoryCacheBytes,
    val swrMetadataBytes: Long = (swrPlaylistDiskBytes + swrDiscoverBytes),
    val swrSnapshotCount: Int = swrPlaylistCount,
    val lyricMemoryCount: Int = lyricCacheCount,
    val runtimeMetaCount: Int = runtimeMetaCacheCount,
    val otherTempBytes: Long = webViewAndTempBytes
) {
    val totalImageBytes: Long
        get() = maxOf(imageDiskBytes + imageMemoryBytes, imageDiskCacheBytes + imageMemoryCacheBytes).coerceAtLeast(0L)

    val totalSwrMetadataBytes: Long
        get() = maxOf(swrMetadataBytes, swrPlaylistDiskBytes + swrDiscoverBytes).coerceAtLeast(0L)

    val totalBytes: Long
        get() = (maxOf(audioBytes, audioCacheBytes) +
            totalImageBytes +
            totalSwrMetadataBytes +
            lyricEstimatedBytes +
            maxOf(otherTempBytes, webViewAndTempBytes)).coerceAtLeast(0L)
}

/**
 * 边听边存音频与全局多级缓存管理器 ([FUNC-02])
 * 基于 Media3 SimpleCache + LRU 淘汰策略，提供全项目分项缓存统计、独立清理与一键全量清理能力
 */
@OptIn(UnstableApi::class)
object AudioCacheManager {
    private const val CACHE_DIR_NAME = "concept_audio_stream_cache"
    private const val IMAGE_CACHE_DIR_NAME = "image_cache"
    private const val SWR_CACHE_DIR_NAME = "swr_playlists"
    private const val PREFS_NAME = "concept_player_prefs"
    private const val KEY_AUDIO_CACHE_LIMIT = "audio_cache_limit"
    private val CACHE_KEY_SLICE_SUFFIX_REGEX = Regex("_s\\d+(\\.[a-zA-Z0-9]+)$")

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    // 复用单例无重定向安全音频流客户端（全部采用同步 call.execute()，直接共享全局连接池与调度器，移除空置 streamDispatcher）
    private val streamHttpClient: okhttp3.OkHttpClient by lazy {
        com.concept.music.data.kugou.NetworkClientProvider.baseClient.newBuilder()
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .dns(com.concept.music.util.SecurityGuards.publicOnlyDns)
            .build()
    }

    /**
     * 支持运行时热更新容量上限的 LRU 淘汰器：修改缓存上限后无需重启应用立即按新阈值淘汰。
     */
    internal class DynamicLruCacheEvictor(initialMaxBytes: Long) : CacheEvictor {
        @Volatile
        var maxBytes: Long = initialMaxBytes.coerceAtLeast(64L * 1024L * 1024L)

        private val leastRecentlyUsed = TreeSet<CacheSpan> { lhs, rhs ->
            val d = lhs.lastTouchTimestamp - rhs.lastTouchTimestamp
            when {
                d == 0L -> lhs.compareTo(rhs)
                d < 0L -> -1
                else -> 1
            }
        }
        private var currentSize: Long = 0L

        override fun requiresCacheSpanTouches(): Boolean = true

        override fun onCacheInitialized() = Unit

        override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
            if (length != androidx.media3.common.C.LENGTH_UNSET.toLong()) {
                evictCache(cache, length)
            }
        }

        override fun onSpanAdded(cache: Cache, span: CacheSpan) {
            leastRecentlyUsed.add(span)
            currentSize += span.length
            evictCache(cache, 0L)
        }

        override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
            if (leastRecentlyUsed.remove(span)) {
                currentSize = (currentSize - span.length).coerceAtLeast(0L)
            }
        }

        override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {
            onSpanRemoved(cache, oldSpan)
            onSpanAdded(cache, newSpan)
        }

        /**
         * 严格遵循 Media3 `SimpleCache` 单一锁约定（始终在持有 SimpleCache 锁的回调上下文内调用，不额外加锁，
         * 彻底规避 `SimpleCache <-> Evictor` AB-BA 死锁）；遇到被锁分片无法即时删除时跳过该分片但保留追踪，
         * 既杜绝死循环，又防止被锁分片逃逸为永不淘汰的幽灵文件。
         */
        fun evictCache(cache: Cache, requiredSpace: Long) {
            val limit = maxBytes
            if (currentSize + requiredSpace <= limit || leastRecentlyUsed.isEmpty()) return
            val skippedLocked = HashSet<CacheSpan>()
            while (currentSize + requiredSpace > limit && leastRecentlyUsed.isNotEmpty()) {
                val candidate = leastRecentlyUsed.firstOrNull { it !in skippedLocked } ?: break
                val sizeBefore = currentSize
                runCatching { cache.removeSpan(candidate) }
                // 正常情况下 cache.removeSpan(candidate) 会同步触发 onSpanRemoved 移出 candidate 并扣减 currentSize；
                // 若因分片被锁或异常未能触发 onSpanRemoved，则仅在本轮跳过该分片并保留其在 leastRecentlyUsed 与 currentSize 中的追踪，
                // 继续淘汰下一个最旧可回收分片，待锁释放后仍能被后续淘汰正确回收。
                if (candidate in leastRecentlyUsed && currentSize == sizeBefore) {
                    skippedLocked.add(candidate)
                }
            }
        }
    }

    @Volatile
    private var simpleCache: SimpleCache? = null

    @Volatile
    private var activeEvictor: DynamicLruCacheEvictor? = null

    @Volatile
    private var cacheDir: File? = null

    @Volatile
    private var sharedDataSourceFactory: DataSource.Factory? = null

    @Volatile
    private var cachedRemoteCacheFactory: CacheDataSource.Factory? = null

    @Volatile
    private var cachedRemoteFactoryBackingCache: SimpleCache? = null

    @Volatile
    private var deferredRefreshJob: Job? = null

    @Volatile
    private var cacheStatsDirty: Boolean = true

    @Volatile
    private var cacheLimitLoaded: Boolean = false

    private val _cacheSizeBytes = MutableStateFlow(0L)
    val cacheSizeBytes = _cacheSizeBytes.asStateFlow()

    private val _detailedStats = MutableStateFlow(DetailedCacheStats())
    val detailedStats = _detailedStats.asStateFlow()

    private val defaultCacheLimit: AudioCacheLimit
        get() = if (com.concept.music.BuildConfig.IS_CAR_FLAVOR) AudioCacheLimit.GB_2 else AudioCacheLimit.GB_1

    private val _cacheLimit = MutableStateFlow(defaultCacheLimit)
    val cacheLimit = _cacheLimit.asStateFlow()

    fun loadSavedCacheLimit(context: Context): AudioCacheLimit {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val fallback = defaultCacheLimit
        val raw = prefs.getString(KEY_AUDIO_CACHE_LIMIT, fallback.name) ?: fallback.name
        val resolved = runCatching { AudioCacheLimit.valueOf(raw) }.getOrDefault(fallback)
        _cacheLimit.value = resolved
        return resolved
    }

    fun setCacheLimit(context: Context, limit: AudioCacheLimit) {
        val appCtx = context.applicationContext
        _cacheLimit.value = limit
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_AUDIO_CACHE_LIMIT, limit.name)
            .apply()
        scope.launch {
            runCatching {
                val cache = getCacheOrNull(appCtx)
                activeEvictor?.maxBytes = limit.maxBytes
                if (cache != null) {
                    // 仅通过 SimpleCache 外部入口裁剪，先获取 SimpleCache 锁再回调 Evictor，彻底杜绝 AB-BA 死锁
                    trimCacheToLimit(cache, limit.maxBytes)
                }
            }
            refreshCacheSize(appCtx, force = true)
        }
    }

    private fun trimCacheToLimit(cache: SimpleCache, maxBytes: Long) {
        if (cache.cacheSpace <= maxBytes) return
        val keysWithOldestTouch = cache.keys.map { key ->
            val lastTouch = cache.getCachedSpans(key).maxOfOrNull { it.lastTouchTimestamp } ?: 0L
            key to lastTouch
        }.sortedBy { it.second }

        for ((key, _) in keysWithOldestTouch) {
            if (cache.cacheSpace <= maxBytes) break
            runCatching { cache.removeResource(key) }
        }
    }

    /**
     * 构造唯一且隔离试听片段与完整正片的业务音频缓存 Key，彻底杜绝 trackercdn 路由同名导致的串歌与试听锁死
     */
    fun buildCacheKey(
        hash: String,
        qualityApiValue: String,
        isFreePart: Boolean = false,
        isAccompaniment: Boolean = false
    ): String {
        val safeHash = hash.trim().uppercase().ifBlank { "UNKNOWN" }
        val safeQuality = qualityApiValue.trim().lowercase().ifBlank { "128" }
        val streamScope = if (isFreePart) "trial" else "full"
        val accSuffix = if (isAccompaniment) "_acc" else ""
        return "kg_v2_${safeHash}_${safeQuality}_${streamScope}$accSuffix"
    }

    /**
     * 判断指定业务缓存键对应的音频流是否已在本地 SimpleCache 中完整落盘：
     * 仅在已知完整内容长度且已缓存字节覆盖全长时返回 true，供冷启动自动续播跳过网络 URL 解析实现毫秒级直播。
     */
    /**
     * 仅在 `simpleCache` 已初始化时执行零磁盘建库开销的内存索引查询，供主线程动态降级 `WAKE_MODE_LOCAL` 使用。
     */
    fun isFullyCachedFast(cacheKey: String): Boolean {
        if (cacheKey.isBlank()) return false
        val cache = simpleCache ?: return false
        return runCatching {
            val contentLength = androidx.media3.datasource.cache.ContentMetadata.getContentLength(
                cache.getContentMetadata(cacheKey)
            )
            contentLength > 0L && cache.getCachedBytes(cacheKey, 0L, contentLength) >= contentLength
        }.getOrDefault(false)
    }

    fun isFullyCached(context: Context, cacheKey: String): Boolean {
        if (cacheKey.isBlank()) return false
        return runCatching {
            val cache = getCacheOrNull(context.applicationContext) ?: return@runCatching false
            val contentLength = androidx.media3.datasource.cache.ContentMetadata.getContentLength(
                cache.getContentMetadata(cacheKey)
            )
            contentLength > 0L && cache.getCachedBytes(cacheKey, 0L, contentLength) >= contentLength
        }.getOrDefault(false)
    }

    /**
     * 纯函数校验断点续播所需的「流头 + 连续续播窗口」是否真正安全可用：
     * - 必须已知真实流总长 (`metaContentLength > 0`)；
     * - 校验完整容器流头（前 64KB，涵盖 ID3v2 / FLAC STREAMINFO+SEEKTABLE / MP4 moov 关键帧索引）连续命中；
     * - 对高码率 VBR 无损大文件（>=12MB 或平均码率 >=60KB/s），收紧为严格连续大窗口（至少 2MB 及 ±8%~12% VBR 偏移包络无空洞），
     *   彻底杜绝 VBR 线性字节估算碰巧命中零碎小片导致起播半秒撞空洞重连卡顿。
     */
    internal fun evaluatePlayableResumeWindow(
        metaContentLength: Long,
        seekPositionMs: Long,
        durationMs: Long,
        cachedBytesAt: (start: Long, length: Long) -> Long
    ): Boolean {
        if (metaContentLength <= 0L) return false
        if (cachedBytesAt(0L, metaContentLength) >= metaContentLength) {
            return true
        }
        val headerProbeBytes = minOf(64L * 1024L, metaContentLength)
        if (cachedBytesAt(0L, headerProbeBytes) < headerProbeBytes) {
            return false
        }
        val avgBytesPerSec = if (durationMs > 0L) {
            (metaContentLength.toDouble() * 1000.0) / durationMs.toDouble()
        } else 0.0
        val isHighBitrateVbr = metaContentLength >= 12L * 1024L * 1024L || avgBytesPerSec >= 60_000.0
        val minWindowBytes = if (isHighBitrateVbr) {
            minOf(2L * 1024L * 1024L, metaContentLength)
        } else {
            minOf(768L * 1024L, metaContentLength)
        }
        if (seekPositionMs <= 1_500L || durationMs <= 0L) {
            return cachedBytesAt(0L, minWindowBytes) >= minWindowBytes
        }
        val ratio = (seekPositionMs.toDouble() / durationMs.toDouble()).coerceIn(0.0, 0.98)
        val estimatedOffset = (metaContentLength * ratio).toLong().coerceIn(0L, (metaContentLength - 1L).coerceAtLeast(0L))
        if (isHighBitrateVbr) {
            val vbrTrailFromStart = maxOf(minWindowBytes, (metaContentLength * 0.12).toLong())
            val requiredFromStart = minOf(metaContentLength, estimatedOffset + vbrTrailFromStart)
            if (cachedBytesAt(0L, requiredFromStart) >= requiredFromStart) {
                return true
            }
            val leadMargin = maxOf(512L * 1024L, (metaContentLength * 0.08).toLong())
            val trailMargin = maxOf(minWindowBytes, (metaContentLength * 0.10).toLong())
            val envStart = (estimatedOffset - leadMargin).coerceAtLeast(0L)
            val envLen = minOf(metaContentLength - envStart, leadMargin + trailMargin)
            return envLen > 0L && cachedBytesAt(envStart, envLen) >= envLen
        }
        val requiredFromStart = minOf(metaContentLength, estimatedOffset + minWindowBytes)
        if (cachedBytesAt(0L, requiredFromStart) >= requiredFromStart) {
            return true
        }
        val guardLeadBytes = 256L * 1024L
        val windowStart = (estimatedOffset - guardLeadBytes).coerceAtLeast(0L)
        val windowLength = minOf(metaContentLength - windowStart, guardLeadBytes + minWindowBytes)
        return windowLength > 0L && cachedBytesAt(windowStart, windowLength) >= windowLength
    }

    /**
     * 判断断点续播所需的「流头 + 续播窗口」是否已在本地 SimpleCache 落盘：
     * 满足严格连续窗口且距上次解析 URL 仍在防盗链有效窗口内时，可直接零等待快播并在后续未缓存段平滑回源。
     */
    fun hasPlayableResumeCacheWindow(
        context: Context,
        cacheKey: String,
        seekPositionMs: Long,
        durationMs: Long,
        @Suppress("UNUSED_PARAMETER") fallbackFileSizeBytes: Long = 0L
    ): Boolean {
        if (cacheKey.isBlank()) return false
        return runCatching {
            val cache = getCacheOrNull(context.applicationContext) ?: return@runCatching false
            val metaLen = androidx.media3.datasource.cache.ContentMetadata.getContentLength(
                cache.getContentMetadata(cacheKey)
            )
            evaluatePlayableResumeWindow(
                metaContentLength = metaLen,
                seekPositionMs = seekPositionMs,
                durationMs = durationMs,
                cachedBytesAt = { start, len -> cache.getCachedBytes(cacheKey, start, len) }
            )
        }.getOrDefault(false)
    }

    /**
     * 带损坏索引自愈重建与极端磁盘异常安全降级的缓存获取入口：
     * 首次构建遭遇 `Cache.CacheException` / IO / SQLite 损坏时清空损坏索引并重试一次；
     * 若仍不可用（如只读/磁盘已满），返回 `null` 供上层安全降级直连上游播放。
     */
    @Synchronized
    fun getCacheOrNull(context: Context): SimpleCache? {
        simpleCache?.let { return it }
        val appContext = context.applicationContext ?: context
        val configuredLimit = runCatching { loadSavedCacheLimit(appContext) }.getOrDefault(defaultCacheLimit)
        val dir = File(appContext.cacheDir, CACHE_DIR_NAME)
        cacheDir = dir

        fun buildOnce(): SimpleCache {
            if (!dir.exists()) dir.mkdirs()
            val evictor = DynamicLruCacheEvictor(configuredLimit.maxBytes).also { activeEvictor = it }
            val dbProvider = StandaloneDatabaseProvider(appContext)
            return SimpleCache(dir, evictor, dbProvider)
        }

        // 不再在冷启动 getCache() 内同步触发全盘 walkTopDown 扫盘，交由起播稳态后 scheduleDeferredCacheSizeRefresh 错峰执行
        val firstAttempt = runCatching { buildOnce() }.getOrNull()
        if (firstAttempt != null) {
            simpleCache = firstAttempt
            return firstAttempt
        }

        // 遇到 CacheException / IO 异常：清理损坏缓存索引目录后重建一次
        runCatching {
            dir.listFiles()?.forEach { child -> runCatching { child.deleteRecursively() } }
            if (!dir.exists()) dir.mkdirs()
        }
        val rebuilt = runCatching { buildOnce() }.getOrNull()
        if (rebuilt != null) {
            simpleCache = rebuilt
            return rebuilt
        }
        return null
    }

    @Synchronized
    fun getCache(context: Context): SimpleCache {
        return getCacheOrNull(context)
            ?: throw Cache.CacheException("Audio stream cache unavailable after recovery attempt")
    }

    /**
     * 基于共享 OkHttp 连接池、公网 DNS 防重绑定 (`SecurityGuards.publicOnlyDns`) 与逐跳连接前重定向校验的安全流媒体 DataSource：
     * 替代原生 `DefaultHttpDataSource`（后者基于 `HttpURLConnection`，使用系统 DNS 且默认跟随同协议 30x 跳转至内网/回环 IP）。
     */
    private class SafeOkHttpAudioDataSource : androidx.media3.datasource.BaseDataSource(true) {
        private var currentUri: android.net.Uri? = null
        @Volatile
        private var activeCall: okhttp3.Call? = null
        private var response: okhttp3.Response? = null
        private var latestResponseHeaders: Map<String, List<String>> = emptyMap()
        private var inputStream: java.io.InputStream? = null
        private var opened = false
        private var bytesRemaining: Long = androidx.media3.common.C.LENGTH_UNSET.toLong()

        override fun open(dataSpec: androidx.media3.datasource.DataSpec): Long {
            transferInitializing(dataSpec)
            if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.NETWORK_ACCESS)) {
                throw java.io.IOException("已关闭「网络访问与网络状态检测」权限，离线隔离模式已阻断在线音频流回源")
            }
            val targetUrl = dataSpec.uri.toString()
            if (!com.concept.music.util.SecurityGuards.isSafeExternalMediaUrl(targetUrl)) {
                throw java.io.IOException("已拦截指向非公网或不安全地址的音频流请求")
            }

            val headers = LinkedHashMap<String, String>().apply {
                put("User-Agent", "Android15-1070-11440-46-0-NetMusic-wifi")
                put("Referer", "https://www.kugou.com/")
                put("Accept-Encoding", "identity")
                dataSpec.httpRequestHeaders.forEach { (k, v) -> put(k, v) }
                if (dataSpec.position > 0L || dataSpec.length != androidx.media3.common.C.LENGTH_UNSET.toLong()) {
                    val endInclusive = if (dataSpec.length != androidx.media3.common.C.LENGTH_UNSET.toLong()) {
                        (dataSpec.position + dataSpec.length - 1L).toString()
                    } else {
                        ""
                    }
                    put("Range", "bytes=${dataSpec.position}-$endInclusive")
                }
            }

            val resp = com.concept.music.util.SecurityGuards.executeSafeExternalMediaGet(
                baseClient = streamHttpClient,
                initialUrl = targetUrl,
                headers = headers,
                onCallCreated = { call -> activeCall = call }
            )
            if (!resp.isSuccessful) {
                val code = resp.code
                val responseMessage = resp.message.takeIf { it.isNotBlank() }
                val responseHeaders = runCatching { resp.headers.toMultimap() }.getOrDefault(emptyMap())
                resp.close()
                throw HttpDataSource.InvalidResponseCodeException(
                    code,
                    responseMessage,
                    null,
                    responseHeaders,
                    dataSpec,
                    ByteArray(0)
                )
            }

            val body = resp.body ?: run {
                resp.close()
                throw java.io.IOException("音频流响应体为空")
            }
            response = resp
            latestResponseHeaders = runCatching { resp.headers.toMultimap() }.getOrDefault(emptyMap())
            currentUri = android.net.Uri.parse(resp.request.url.toString())
            val stream = body.byteStream()
            inputStream = stream

            // 若请求了偏移但服务端返回 200 (而非 206 Partial Content)，手动跳过前导字节以保证拖动进度条精准定位
            if (resp.code == 200 && dataSpec.position > 0L) {
                var toSkip = dataSpec.position
                val skipBuf = ByteArray(8192)
                while (toSkip > 0L) {
                    val n = stream.read(skipBuf, 0, minOf(skipBuf.size.toLong(), toSkip).toInt())
                    if (n == -1) throw java.io.EOFException("音频流跳过前导偏移时提前结束")
                    toSkip -= n
                }
            }

            bytesRemaining = when {
                dataSpec.length != androidx.media3.common.C.LENGTH_UNSET.toLong() -> dataSpec.length
                else -> {
                    val contentLength = body.contentLength()
                    if (contentLength >= 0L) {
                        if (resp.code == 200 && dataSpec.position > 0L) {
                            (contentLength - dataSpec.position).coerceAtLeast(0L)
                        } else {
                            contentLength
                        }
                    } else {
                        androidx.media3.common.C.LENGTH_UNSET.toLong()
                    }
                }
            }

            opened = true
            transferStarted(dataSpec)
            return bytesRemaining
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (bytesRemaining == 0L) return androidx.media3.common.C.RESULT_END_OF_INPUT
            val stream = inputStream ?: return androidx.media3.common.C.RESULT_END_OF_INPUT
            val bytesToRead = if (bytesRemaining == androidx.media3.common.C.LENGTH_UNSET.toLong()) {
                length
            } else {
                minOf(length.toLong(), bytesRemaining).toInt()
            }
            val read = stream.read(buffer, offset, bytesToRead)
            if (read == -1) {
                return androidx.media3.common.C.RESULT_END_OF_INPUT
            }
            if (bytesRemaining != androidx.media3.common.C.LENGTH_UNSET.toLong()) {
                bytesRemaining -= read.toLong()
            }
            bytesTransferred(read)
            return read
        }

        override fun getUri(): android.net.Uri? = currentUri

        override fun getResponseHeaders(): Map<String, List<String>> = latestResponseHeaders

        override fun close() {
            val callToCancel = activeCall
            activeCall = null
            runCatching { callToCancel?.cancel() }
            try {
                inputStream?.close()
            } catch (_: Exception) {
            } finally {
                inputStream = null
                runCatching { response?.close() }
                response = null
                latestResponseHeaders = emptyMap()
                currentUri = null
                if (opened) {
                    opened = false
                    transferEnded()
                }
            }
        }
    }

    /**
     * 按 URI Scheme 自动分流的数据源：
     * - `content://`、`file://`、`android.resource://` 直接路由至 Media3 `DefaultDataSource`（本地文件/SAF 直读），
     *   绕过 `SimpleCache` 与公网 HTTP 拦截器，确保纯离线模式畅播且不重复占用音频缓存空间；
     * - `http://` / `https://` 仅在 ExoPlayer 后台 Loader 线程首次 `open()` 时才惰性获取 `CacheDataSource`，
     *   彻底消除 `PlaybackService.onCreate()` 主线程阻塞等待 `SimpleCache` 磁盘扫描锁（80–500ms 卡顿/ANR 风险）。
     */
    private class SchemeRoutingDataSource(
        private val localSource: DataSource,
        private val remoteSourceFactory: () -> DataSource
    ) : DataSource {
        private var remoteSource: DataSource? = null
        private val pendingTransferListeners = ArrayList<TransferListener>(2)
        private var activeSource: DataSource? = null

        override fun addTransferListener(transferListener: TransferListener) {
            localSource.addTransferListener(transferListener)
            val existingRemote = remoteSource
            if (existingRemote != null) {
                existingRemote.addTransferListener(transferListener)
            } else {
                pendingTransferListeners.add(transferListener)
            }
        }

        private fun getOrCreateRemoteSource(): DataSource {
            remoteSource?.let { return it }
            val created = remoteSourceFactory()
            if (pendingTransferListeners.isNotEmpty()) {
                for (listener in pendingTransferListeners) {
                    created.addTransferListener(listener)
                }
                pendingTransferListeners.clear()
            }
            remoteSource = created
            return created
        }

        override fun open(dataSpec: DataSpec): Long {
            val scheme = dataSpec.uri.scheme?.lowercase(Locale.ROOT).orEmpty()
            val target = if (scheme == "content" || scheme == "file" || scheme == "android.resource" || scheme.isEmpty()) {
                localSource
            } else {
                getOrCreateRemoteSource()
            }
            activeSource = target
            return target.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            return activeSource?.read(buffer, offset, length) ?: androidx.media3.common.C.RESULT_END_OF_INPUT
        }

        override fun getUri(): android.net.Uri? = activeSource?.uri

        override fun getResponseHeaders(): Map<String, List<String>> =
            activeSource?.responseHeaders ?: emptyMap()

        override fun close() {
            try {
                activeSource?.close()
            } finally {
                activeSource = null
            }
        }
    }

    private val guardedUpstreamFactory = DataSource.Factory { SafeOkHttpAudioDataSource() }

    // 优先使用 MediaItem.setCustomCacheKey 注入的业务唯一键；兜底提取 query 中的 hash/quality/IsFreePart
    private val sharedCacheKeyFactory = androidx.media3.datasource.cache.CacheKeyFactory { dataSpec ->
        dataSpec.key?.takeIf { it.isNotBlank() && it != "kg_audio_" } ?: run {
            val uri = dataSpec.uri
            val queryHash = uri.getQueryParameter("hash")
            if (!queryHash.isNullOrBlank()) {
                val q = uri.getQueryParameter("quality").orEmpty().ifBlank { "128" }
                val free = uri.getQueryParameter("IsFreePart") == "1" || uri.getQueryParameter("is_free_part") == "1"
                buildCacheKey(queryHash, q, free)
            } else {
                val path = uri.path.orEmpty()
                val fileName = path.substringAfterLast('/')
                    .replace(CACHE_KEY_SLICE_SUFFIX_REGEX, "$1")
                    .trim()
                if (fileName.isNotBlank() && fileName != "priv_url" && fileName != "url" && fileName != "v2") {
                    "kg_audio_$fileName"
                } else {
                    "kg_audio_${uri.toString().substringBefore('?').hashCode().toUInt().toString(16)}"
                }
            }
        }
    }

    private fun resolveRemoteDataSource(appCtx: Context): DataSource {
        val cache = getCacheOrNull(appCtx) ?: return guardedUpstreamFactory.createDataSource()
        val existingFactory = cachedRemoteCacheFactory
        if (existingFactory != null && cachedRemoteFactoryBackingCache === cache) {
            return existingFactory.createDataSource()
        }
        val factory = synchronized(this) {
            val again = cachedRemoteCacheFactory
            if (again != null && cachedRemoteFactoryBackingCache === cache) {
                again
            } else {
                // 使用 2MB 渐进分片大小（而非 32MB 单整片）：
                // Media3 CacheDataSink 仅在写满单分片或正常 EOF close() 时才 commitFile 落盘；
                // 缩小至 2MB 后，切歌短播数秒即已提交首段缓存，彻底避免进程退出导致 0 字节缓存回源重拉与残留大分片扫描抖动。
                val cacheWriteDataSinkFactory = androidx.media3.datasource.cache.CacheDataSink.Factory()
                    .setCache(cache)
                    .setFragmentSize(2L * 1024L * 1024L)

                CacheDataSource.Factory()
                    .setCache(cache)
                    .setCacheKeyFactory(sharedCacheKeyFactory)
                    .setCacheWriteDataSinkFactory(cacheWriteDataSinkFactory)
                    .setUpstreamDataSourceFactory(guardedUpstreamFactory)
                    .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                    .also { created ->
                        cachedRemoteCacheFactory = created
                        cachedRemoteFactoryBackingCache = cache
                    }
            }
        }
        return factory.createDataSource()
    }

    fun getDataSourceFactory(context: Context): DataSource.Factory {
        sharedDataSourceFactory?.let { return it }
        val appCtx = context.applicationContext ?: context
        return synchronized(this) {
            sharedDataSourceFactory?.let { return@synchronized it }
            val localDirectFactory = DefaultDataSource.Factory(appCtx)
            // 延迟至 ExoPlayer 后台 IO 线程真正访问远端流时才创建 CacheDataSource（不阻塞 PlaybackService.onCreate 主线程），
            // 并在播放器与 precacheAudioStream 之间全局复用同一个 DataSource.Factory 实例。
            DataSource.Factory {
                SchemeRoutingDataSource(
                    localSource = localDirectFactory.createDataSource(),
                    remoteSourceFactory = { resolveRemoteDataSource(appCtx) }
                )
            }.also { sharedDataSourceFactory = it }
        }
    }

    /**
     * 车机地库/隧道弱网防断流预缓存：
     * 在当前曲目播放稳定后，低优先级将下一首在线音频的前段或整曲静默拉入 Media3 `SimpleCache`，
     * 若目标缓存键已达到目标字节数则 O(1) 跳过，绝不重复消耗流量。
     */
    suspend fun precacheAudioStream(
        context: Context,
        url: String,
        cacheKey: String,
        maxBytes: Long = 3L * 1024L * 1024L
    ): Boolean = withContext(Dispatchers.IO) {
        if (url.isBlank() || cacheKey.isBlank()) return@withContext false
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            return@withContext false
        }
        val appCtx = context.applicationContext ?: context
        runCatching {
            val cache = getCacheOrNull(appCtx) ?: return@runCatching false
            val alreadyCachedBytes = cache.getCachedBytes(cacheKey, 0L, maxBytes)
            if (alreadyCachedBytes >= (maxBytes * 0.85).toLong()) {
                return@runCatching true
            }
            val ds = getDataSourceFactory(appCtx).createDataSource()
            val spec = DataSpec.Builder()
                .setUri(android.net.Uri.parse(url))
                .setKey(cacheKey)
                .setPosition(0L)
                .setLength(maxBytes)
                .build()
            val parentJob = coroutineContext[Job]
            val cancelHandle = parentJob?.invokeOnCompletion { cause ->
                if (cause != null) {
                    runCatching { ds.close() }
                }
            }
            try {
                if (parentJob != null && !parentJob.isActive) {
                    throw kotlinx.coroutines.CancellationException("precacheAudioStream cancelled before open")
                }
                ds.open(spec)
                val buf = ByteArray(16 * 1024)
                var totalRead = 0L
                while (totalRead < maxBytes && (parentJob == null || parentJob.isActive)) {
                    val toRead = minOf(buf.size.toLong(), maxBytes - totalRead).toInt()
                    val n = ds.read(buf, 0, toRead)
                    if (n == androidx.media3.common.C.RESULT_END_OF_INPUT || n <= 0) break
                    totalRead += n
                }
                if (parentJob != null && !parentJob.isActive) {
                    throw kotlinx.coroutines.CancellationException("precacheAudioStream cancelled during read")
                }
                totalRead > 0L
            } finally {
                cancelHandle?.dispose()
                runCatching { ds.close() }
            }
        }.onFailure { err ->
            if (err is kotlinx.coroutines.CancellationException) throw err
        }.getOrDefault(false)
    }

    private val APP_MANAGED_TEMP_CACHE_NAMES = setOf(
        "lyric_cache_v1",
        "music_downloads_staging",
        "share_posters",
        "cover_crop",
        "audio_recognize",
        "okhttp_cache",
        "official_sound_effects"
    )

    @Volatile
    private var lastCacheStatsComputedAtMs: Long = 0L
    private const val CACHE_STATS_TTL_MS = 30_000L

    private fun isAppManagedTempCacheEntry(child: File): Boolean {
        val name = child.name
        if (name in APP_MANAGED_TEMP_CACHE_NAMES) return true
        // 严格保护 Android 系统 Skia/OpenGL/Vulkan 着色器缓存、code_cache、WebView 及推荐标签库，绝不黑名单核平 cacheDir
        return name.startsWith("breeze_tmp_", ignoreCase = true) ||
            name.startsWith("concept_tmp_", ignoreCase = true)
    }

    private fun computeDetailedStats(appCtx: Context): DetailedCacheStats {
        val cache = getCacheOrNull(appCtx)
        val audioBytes = ((cache?.cacheSpace?.takeIf { it > 0L }) ?: calculateDirSize(cacheDir)).coerceAtLeast(0L)
        val audioTrackCount = runCatching { cache?.keys?.size ?: 0 }.getOrDefault(0)
        val audioMaxBytes = _cacheLimit.value.maxBytes

        val imgDir = File(appCtx.cacheDir, IMAGE_CACHE_DIR_NAME)
        val imageDiskBytes = resolveCoilDiskCacheSize(appCtx, imgDir).coerceAtLeast(0L)
        val imageMemoryBytes = runCatching {
            appCtx.imageLoader.memoryCache?.size?.toLong() ?: 0L
        }.getOrDefault(0L).coerceAtLeast(0L)

        val swrDir = File(appCtx.cacheDir, SWR_CACHE_DIR_NAME)
        val swrDirBytes = calculateDirSize(swrDir).coerceAtLeast(0L)
        val swrFileCount = runCatching { swrDir.listFiles()?.count { it.isFile } ?: 0 }.getOrDefault(0)
        val swrPrefsFile = File(File(appCtx.applicationInfo.dataDir, "shared_prefs"), "concept_discover_swr_cache_v3.xml")
        val swrPrefsBytes = if (swrPrefsFile.exists()) swrPrefsFile.length().coerceAtLeast(0L) else 0L
        val swrMetadataBytes = (swrDirBytes + swrPrefsBytes).coerceAtLeast(0L)

        val lyricMemCount = runCatching { VipManager.lyric.cachedEntryCount() }.getOrDefault(0)
        val runtimeMetaCount = runCatching { VipManager.music.cachedMetadataCount() }.getOrDefault(0)

        var otherTempBytes = 0L
        runCatching {
            appCtx.cacheDir.listFiles()?.forEach { child ->
                if (isAppManagedTempCacheEntry(child)) {
                    otherTempBytes += if (child.isDirectory) calculateDirSize(child) else child.length()
                }
            }
        }
        val safeOtherTempBytes = otherTempBytes.coerceAtLeast(0L)

        lastCacheStatsComputedAtMs = System.currentTimeMillis()
        cacheStatsDirty = false
        return DetailedCacheStats(
            audioCacheBytes = audioBytes,
            audioCachedKeysCount = audioTrackCount,
            audioCacheMaxBytes = audioMaxBytes,
            imageDiskCacheBytes = imageDiskBytes,
            imageMemoryCacheBytes = imageMemoryBytes,
            swrPlaylistDiskBytes = swrDirBytes,
            swrPlaylistCount = swrFileCount,
            swrDiscoverBytes = swrPrefsBytes,
            lyricCacheCount = lyricMemCount,
            lyricEstimatedBytes = 0L,
            runtimeMetaCacheCount = runtimeMetaCount,
            webViewAndTempBytes = safeOtherTempBytes,
            audioBytes = audioBytes,
            audioTrackCount = audioTrackCount,
            imageDiskBytes = imageDiskBytes,
            imageMemoryBytes = imageMemoryBytes,
            swrMetadataBytes = swrMetadataBytes,
            swrSnapshotCount = swrFileCount,
            lyricMemoryCount = lyricMemCount,
            runtimeMetaCount = runtimeMetaCount,
            otherTempBytes = safeOtherTempBytes
        )
    }

    @kotlin.OptIn(coil.annotation.ExperimentalCoilApi::class)
    private fun resolveCoilDiskCacheSize(appCtx: Context, imgDir: File): Long {
        val reported = runCatching { appCtx.imageLoader.diskCache?.size }.getOrNull()
        if (reported != null && reported >= 0L) {
            return reported
        }
        return calculateDirSize(imgDir)
    }

    /**
     * 起播稳态后错峰调度全维度缓存统计（自带防抖合并与按需懒刷新）：
     * - 仅当存在活跃 UI 订阅者（如设置/存储页正在展示）且超出 30s TTL 时执行扫描；
     * - 后台/熄屏或未打开设置页时仅标记 `cacheStatsDirty = true`，彻底消除每切一首歌全盘 `walkTopDown` 扫盘功耗。
     */
    fun scheduleDeferredCacheSizeRefresh(context: Context, delayMs: Long = 3_000L) {
        val appCtx = context.applicationContext
        cacheStatsDirty = true
        val hasUiObserver = _detailedStats.subscriptionCount.value > 0 ||
            _cacheSizeBytes.subscriptionCount.value > 0
        if (!hasUiObserver) {
            if (!cacheLimitLoaded) {
                cacheLimitLoaded = true
                scope.launch { runCatching { loadSavedCacheLimit(appCtx) } }
            }
            return
        }
        if (!SystemLyricBridge.isScreenInteractive(appCtx)) {
            return
        }
        val now = System.currentTimeMillis()
        if (lastCacheStatsComputedAtMs > 0L && now - lastCacheStatsComputedAtMs < CACHE_STATS_TTL_MS) {
            return
        }
        deferredRefreshJob?.cancel()
        deferredRefreshJob = scope.launch {
            val safeDelay = delayMs.coerceAtLeast(0L)
            if (safeDelay > 0L) {
                delay(safeDelay)
            }
            val stillObserved = _detailedStats.subscriptionCount.value > 0 ||
                _cacheSizeBytes.subscriptionCount.value > 0
            if (!stillObserved || !SystemLyricBridge.isScreenInteractive(appCtx)) {
                return@launch
            }
            runCatching {
                loadSavedCacheLimit(appCtx)
                cacheLimitLoaded = true
            }
            val stats = runCatching { computeDetailedStats(appCtx) }.getOrDefault(DetailedCacheStats())
            _detailedStats.value = stats
            _cacheSizeBytes.value = stats.totalBytes
        }
    }

    fun refreshCacheSize(context: Context, force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && !cacheStatsDirty && lastCacheStatsComputedAtMs > 0L && now - lastCacheStatsComputedAtMs < CACHE_STATS_TTL_MS) {
            return
        }
        if (!force && lastCacheStatsComputedAtMs > 0L && now - lastCacheStatsComputedAtMs < 5_000L) {
            return
        }
        val appCtx = context.applicationContext
        deferredRefreshJob?.cancel()
        deferredRefreshJob = null
        scope.launch {
            runCatching {
                loadSavedCacheLimit(appCtx)
                cacheLimitLoaded = true
            }
            val stats = runCatching { computeDetailedStats(appCtx) }.getOrDefault(DetailedCacheStats())
            _detailedStats.value = stats
            _cacheSizeBytes.value = stats.totalBytes
        }
    }

    /**
     * 单独清理流媒体音频缓存 (`concept_audio_stream_cache`)
     */
    /**
     * 精准剔除指定业务缓存键对应的音频磁盘分片（可挂起等待剔除完成，供纯后台坏缓存自愈刷新链前使用）
     */
    internal suspend fun evictCacheKey(context: Context, cacheKey: String) {
        val safeKey = cacheKey.trim()
        if (safeKey.isBlank()) return
        val appCtx = context.applicationContext ?: context
        withContext(Dispatchers.IO) {
            runCatching {
                getCacheOrNull(appCtx)?.removeResource(safeKey)
            }
        }
    }

    /**
     * 精准剔除指定业务缓存键对应的音频磁盘分片（用于解码/容器异常或半截损坏缓存自愈重试）
     */
    fun evictCacheKeyAsync(context: Context, cacheKey: String) {
        val safeKey = cacheKey.trim()
        if (safeKey.isBlank()) return
        val appCtx = context.applicationContext
        scope.launch {
            runCatching {
                getCacheOrNull(appCtx)?.removeResource(safeKey)
            }
        }
    }

    fun clearAudioCacheOnly(context: Context, onComplete: (Boolean) -> Unit = {}) {
        val appCtx = context.applicationContext
        scope.launch {
            val ok = runCatching {
                val cache = getCacheOrNull(appCtx)
                if (cache != null) {
                    cache.keys.toList().forEach { key ->
                        runCatching { cache.removeResource(key) }
                    }
                } else {
                    File(appCtx.cacheDir, CACHE_DIR_NAME).listFiles()?.forEach { child ->
                        runCatching { child.deleteRecursively() }
                    }
                }
                true
            }.getOrDefault(false)
            val updated = _detailedStats.value.copy(
                audioCacheBytes = 0L,
                audioCachedKeysCount = 0,
                audioBytes = 0L,
                audioTrackCount = 0
            )
            lastCacheStatsComputedAtMs = System.currentTimeMillis()
            _detailedStats.value = updated
            _cacheSizeBytes.value = updated.totalBytes
            withContext(Dispatchers.Main) { onComplete(ok) }
        }
    }

    /**
     * 单独清理封面与评论图片缓存 (Coil 磁盘缓存 + 内存位图缓存)
     */
    @kotlin.OptIn(coil.annotation.ExperimentalCoilApi::class)
    fun clearImageCacheOnly(context: Context, onComplete: (Boolean) -> Unit = {}) {
        val appCtx = context.applicationContext
        scope.launch {
            val ok = runCatching {
                runCatching { appCtx.imageLoader.memoryCache?.clear() }
                runCatching { appCtx.imageLoader.diskCache?.clear() }
                true
            }.getOrDefault(false)
            val updated = _detailedStats.value.copy(
                imageDiskCacheBytes = 0L,
                imageMemoryCacheBytes = 0L,
                imageDiskBytes = 0L,
                imageMemoryBytes = 0L
            )
            lastCacheStatsComputedAtMs = System.currentTimeMillis()
            _detailedStats.value = updated
            _cacheSizeBytes.value = updated.totalBytes
            withContext(Dispatchers.Main) { onComplete(ok) }
        }
    }

    /**
     * 单独清理歌单与发现页 SWR 本地秒开快照缓存 (`swr_playlists` + `concept_discover_swr_cache_v3`)
     */
    fun clearSwrMetadataCacheOnly(context: Context, onComplete: (Boolean) -> Unit = {}) {
        val appCtx = context.applicationContext
        scope.launch {
            val ok = runCatching {
                runCatching { VipManager.discoverCache.clearAll() }
                val swrDir = File(appCtx.cacheDir, SWR_CACHE_DIR_NAME)
                swrDir.listFiles()?.forEach { f ->
                    if (f.isFile) runCatching { f.delete() }
                }
                true
            }.getOrDefault(false)
            val updated = _detailedStats.value.copy(
                swrPlaylistDiskBytes = 0L,
                swrPlaylistCount = 0,
                swrDiscoverBytes = 0L,
                swrMetadataBytes = 0L,
                swrSnapshotCount = 0
            )
            lastCacheStatsComputedAtMs = System.currentTimeMillis()
            _detailedStats.value = updated
            _cacheSizeBytes.value = updated.totalBytes
            withContext(Dispatchers.Main) { onComplete(ok) }
        }
    }

    /**
     * 单独清理 KRC 歌词缓存、音源解析缓存与应用专属临时缓存（严格白名单，绝不误删系统 GPU/Skia 着色器缓存）
     */
    fun clearLyricAndTempCacheOnly(context: Context, onComplete: (Boolean) -> Unit = {}) {
        val appCtx = context.applicationContext
        scope.launch {
            val ok = runCatching {
                runCatching { VipManager.lyric.clearCache() }
                runCatching { VipManager.music.clearRuntimeMetadataCache() }
                appCtx.cacheDir.listFiles()?.forEach { child ->
                    if (isAppManagedTempCacheEntry(child)) {
                        runCatching { child.deleteRecursively() }
                    }
                }
                true
            }.getOrDefault(false)
            val updated = _detailedStats.value.copy(
                lyricCacheCount = 0,
                lyricEstimatedBytes = 0L,
                runtimeMetaCacheCount = 0,
                webViewAndTempBytes = 0L,
                lyricMemoryCount = 0,
                runtimeMetaCount = 0,
                otherTempBytes = 0L
            )
            lastCacheStatsComputedAtMs = System.currentTimeMillis()
            _detailedStats.value = updated
            _cacheSizeBytes.value = updated.totalBytes
            withContext(Dispatchers.Main) { onComplete(ok) }
        }
    }

    /**
     * 一键全量安全清理流媒体音频缓存、图片缓存、歌单 SWR 快照、歌词与应用临时缓存
     * （严格白名单机制：完整保留 Android HWUI/Skia/OpenGL 着色器缓存与推荐标签索引，杜绝清缓存后重启重新编译 Shader 掉帧）
     */
    @kotlin.OptIn(coil.annotation.ExperimentalCoilApi::class)
    fun clearCache(context: Context, onComplete: (Boolean) -> Unit = {}) {
        val appCtx = context.applicationContext
        scope.launch {
            val ok = runCatching {
                val cache = getCacheOrNull(appCtx)
                if (cache != null) {
                    val keys = cache.keys.toList()
                    keys.forEach { key ->
                        runCatching { cache.removeResource(key) }
                    }
                } else {
                    File(appCtx.cacheDir, CACHE_DIR_NAME).listFiles()?.forEach { child ->
                        runCatching { child.deleteRecursively() }
                    }
                }
                runCatching { appCtx.imageLoader.memoryCache?.clear() }
                runCatching { appCtx.imageLoader.diskCache?.clear() }
                runCatching { VipManager.discoverCache.clearAll() }
                runCatching { VipManager.lyric.clearCache() }
                runCatching { VipManager.music.clearRuntimeMetadataCache() }
                runCatching { OfficialEffectAssetStore.clearCache(appCtx) }
                runCatching {
                    val swrDir = File(appCtx.cacheDir, SWR_CACHE_DIR_NAME)
                    if (swrDir.exists()) {
                        swrDir.listFiles()?.forEach { runCatching { it.deleteRecursively() } }
                    }
                }
                appCtx.cacheDir.listFiles()?.forEach { child ->
                    if (isAppManagedTempCacheEntry(child)) {
                        runCatching { child.deleteRecursively() }
                    }
                }
                true
            }.getOrDefault(false)
            val emptyStats = DetailedCacheStats(audioCacheMaxBytes = _cacheLimit.value.maxBytes)
            lastCacheStatsComputedAtMs = System.currentTimeMillis()
            _detailedStats.value = emptyStats
            _cacheSizeBytes.value = 0L
            withContext(Dispatchers.Main) {
                onComplete(ok)
            }
        }
    }

    fun formatSize(bytes: Long): String {
        val b = bytes.coerceAtLeast(0L)
        return when {
            b >= 1024L * 1024L * 1024L -> String.format(Locale.getDefault(), "%.2f GB", b / (1024.0 * 1024.0 * 1024.0))
            b >= 1024L * 1024L -> String.format(Locale.getDefault(), "%.1f MB", b / (1024.0 * 1024.0))
            b >= 1024L -> String.format(Locale.getDefault(), "%.1f KB", b / 1024.0)
            else -> "$b B"
        }
    }

    private fun calculateDirSize(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        var total = 0L
        dir.walkTopDown().forEach { f ->
            if (f.isFile && !f.name.endsWith(".uid") && !f.name.endsWith(".exi")) {
                total += f.length()
            }
        }
        return total
    }
}
