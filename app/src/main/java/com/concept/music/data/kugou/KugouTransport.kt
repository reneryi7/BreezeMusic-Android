package com.concept.music.data.kugou

import com.concept.music.util.SecurityGuards
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Clock
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 全局共享的 OkHttp 客户端连接池与调度器提供者（避免多实例连接池分裂与 SSL 握手重复开销）
 */
object NetworkClientProvider {
    val sharedConnectionPool = ConnectionPool(24, 5, TimeUnit.MINUTES)

    private val networkThreadSeq = AtomicInteger(1)
    // 全局统一 OkHttp 弹性线程池：由 sharedDispatcher / backgroundDispatcher / imageDispatcher 共享，
    // 在严格保留各自 maxRequests / maxRequestsPerHost 并发配额隔离的同时消除 3 套冗余空闲 OS 线程栈
    val sharedNetworkExecutor: ExecutorService = ThreadPoolExecutor(
        0,
        Int.MAX_VALUE,
        60L,
        TimeUnit.SECONDS,
        SynchronousQueue()
    ) { runnable ->
        Thread(runnable, "BreezeNet-${networkThreadSeq.getAndIncrement()}").apply {
            isDaemon = true
        }
    }

    // 交互/起播高优先级调度器：严格保持单主机 8 并发防网关 429 限流，并借助独立后台调度器保障起播与首屏 0ms 直通
    val sharedDispatcher = Dispatcher(sharedNetworkExecutor).apply {
        maxRequests = 64
        maxRequestsPerHost = 8
    }
    // 后台低优先级调度器：隔离元数据补全、评论、历史日推与上报请求，共享同一 TLS ConnectionPool 零重握手开销
    val backgroundDispatcher = Dispatcher(sharedNetworkExecutor).apply {
        maxRequests = 16
        maxRequestsPerHost = 4
    }

    fun evictIdleConnectionsAsync() {
        runCatching {
            sharedNetworkExecutor.execute {
                runCatching { sharedConnectionPool.evictAll() }
            }
        }
    }

    private val SENSITIVE_QUERY_KEYS = setOf(
        "token",
        "clienttoken",
        "vip_token",
        "viptoken",
        "p3",
        "secu_params",
        "mobile",
        "code",
        "p",
        "pk",
        "params",
        "qrcode",
        "cookie"
    )

    private val SENSITIVE_POST_PATH_KEYWORDS = listOf(
        "/login",
        "/send_mobile_code",
        "/r_register_dev",
        "/get_my_info",
        "/upgrade_vip_reward",
        "/receive_vip_listen_song",
        "/v2/post",
        "/v2/gen",
        "/v2/qrydid"
    )

    private val KUGOU_INTERNAL_HEADERS_TO_STRIP_CROSS_DOMAIN = listOf(
        "dfid",
        "mid",
        "kg-rf",
        "kg-rc",
        "kg-thash",
        "x-router"
    )

    private val IS_ANDROID_DEVICE_RUNTIME: Boolean by lazy {
        System.getProperty("java.vm.name").orEmpty().contains("Dalvik", ignoreCase = true)
    }

    /**
     * 仅放行真实本地回环地址（以及非 Android 纯 JVM 单测环境下无 '.' 且无 ':' 的本机 MockWebServer 主机名），
     * 严禁将包含 ':' 的任何公网 IPv6 地址（如 `[2606:4700:4700::1111]`）或真机局域网单标签主机误判为回环！
     */
    internal fun isLocalLoopbackOrJvmMockHost(rawHost: String): Boolean {
        val host = rawHost.trim().removePrefix("[").removeSuffix("]").trimEnd('.').lowercase(Locale.ROOT)
        if (host.isEmpty()) return false
        if (host == "localhost" || host == "127.0.0.1" || host == "::1") return true
        if (host.contains(':')) return false
        return !IS_ANDROID_DEVICE_RUNTIME && !host.contains('.')
    }

    /**
     * 兼容单测本机 MockWebServer 回环主机、同时阻断非回环主机发生 DNS 重绑定至私网/回环 IP 的安全 DNS 解析器。
     */
    internal val safeTransportDns: Dns = object : Dns {
        override fun lookup(hostname: String): List<java.net.InetAddress> {
            if (isLocalLoopbackOrJvmMockHost(hostname)) {
                return Dns.SYSTEM.lookup(hostname)
            }
            return SecurityGuards.publicOnlyDns.lookup(hostname)
        }
    }

    internal fun enforceCredentialTransportSafety(req: Request) {
        val url = req.url
        val host = url.host.lowercase(Locale.ROOT)
        val isLoopback = isLocalLoopbackOrJvmMockHost(host)
        val hasSensitiveQuery = url.queryParameterNames.any { name ->
            name.lowercase(Locale.ROOT) in SENSITIVE_QUERY_KEYS &&
                url.queryParameterValues(name).any { !it.isNullOrBlank() }
        }
        val hasSensitiveHeader = !req.header("Authorization").isNullOrBlank() ||
            !req.header("Cookie").isNullOrBlank()
        val encodedPathLower = url.encodedPath.lowercase(Locale.ROOT)
        val hasSensitivePostBody = req.body != null &&
            SENSITIVE_POST_PATH_KEYWORDS.any { encodedPathLower.contains(it) }
        val carriesAuthToken = hasSensitiveQuery || hasSensitiveHeader || hasSensitivePostBody
        if (!isLoopback && carriesAuthToken) {
            if (!url.isHttps) {
                throw IOException("已拦截携带登录凭证的明文 HTTP 请求: $host")
            }
            val isTrustedAuthHost = SecurityGuards.matchesDomainOrSubdomain(host, "kugou.com")
            if (!isTrustedAuthHost) {
                throw IOException("已拦截携带登录凭证向外部非授信域名的跨域请求: $host")
            }
        }
    }

    private fun stripInternalHeadersIfCrossDomain(req: Request): Request {
        val host = req.url.host.lowercase(Locale.ROOT)
        if (isLocalLoopbackOrJvmMockHost(host) || SecurityGuards.matchesDomainOrSubdomain(host, "kugou.com")) {
            return req
        }
        val hasAnyInternalHeader = KUGOU_INTERNAL_HEADERS_TO_STRIP_CROSS_DOMAIN.any { req.header(it) != null }
        if (!hasAnyInternalHeader) return req
        val builder = req.newBuilder()
        for (h in KUGOU_INTERNAL_HEADERS_TO_STRIP_CROSS_DOMAIN) {
            builder.removeHeader(h)
        }
        return builder.build()
    }

    val baseClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(safeTransportDns)
            .followSslRedirects(false)
            .connectionPool(sharedConnectionPool)
            .dispatcher(sharedDispatcher)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .addInterceptor { chain ->
                val req = chain.request()
                enforceCredentialTransportSafety(req)
                chain.proceed(stripInternalHeadersIfCrossDomain(req))
            }
            .addNetworkInterceptor { chain ->
                val req = chain.request()
                enforceCredentialTransportSafety(req)
                chain.proceed(stripInternalHeadersIfCrossDomain(req))
            }
            .build()
    }

    /**
     * 后台低优先级派生客户端：共享同一连接池与安全策略，独立受限 Dispatcher (maxPerHost=4)，
     * 彻底杜绝元数据批量补全、评论与静默同步堵塞 gateway.kugou.com 核心起播与首屏通道。
     */
    val backgroundClient: OkHttpClient by lazy {
        baseClient.newBuilder()
            .dispatcher(backgroundDispatcher)
            .build()
    }

    /**
     * 云盘大文件分片上传专用派生客户端：
     * 共享连接池、DNS 安全解析与凭据防泄漏拦截器，仅针对 1MB 弱网分片适当延长写/总超时，避免上传中途被 25s 默认超时中断。
     */
    val cloudUploadClient: OkHttpClient by lazy {
        baseClient.newBuilder()
            .connectTimeout(18, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(120, TimeUnit.SECONDS)
            .build()
    }

    /**
     * 离线大体积音频流下载专用派生客户端：
     * 共享全局连接池与安全策略，显式清零 `callTimeout(0)`（保留连接与单次读超时），
     * 彻底修复大体积 FLAC / Hi-Res 下载超过 25s 默认总超时被强制中止并删盘重下的浪费问题。
     */
    val mediaDownloadClient: OkHttpClient by lazy {
        baseClient.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }

    internal val CORE_PREWARM_HOSTS = listOf(
        "gateway.kugou.com",
        "mobilecdnbj.kugou.com",
        "imge.kugou.com",
        "singerimg.kugou.com"
    )

    fun prewarmCoreHostDns(host: String) {
        runCatching { SecurityGuards.publicOnlyDns.lookup(host) }
    }
}

interface KugouTransport {
    suspend fun call(path: String, session: KugouSession? = null, query: Map<String, String> = emptyMap(),
        body: JsonObject? = null, host: String = "https://gateway.kugou.com", method: String = "GET",
        web: Boolean = false, headers: Map<String, String> = emptyMap(), device: DeviceIdentity? = null): ApiResponse
    suspend fun call(path: String, session: KugouSession? = null, query: Map<String, String> = emptyMap(),
        body: JsonObject? = null, host: String = "https://gateway.kugou.com", method: String = "GET",
        web: Boolean = false, headers: Map<String, String> = emptyMap(), device: DeviceIdentity? = null,
        idempotent: Boolean): ApiResponse =
        call(path, session, query, body, host, method, web, headers, device)
    suspend fun callAdvanced(path: String, session: KugouSession? = null, query: Map<String, String> = emptyMap(),
        body: JsonObject? = null, host: String = "https://gateway.kugou.com", method: String = "GET",
        web: Boolean = false, headers: Map<String, String> = emptyMap(), device: DeviceIdentity? = null,
        sign: Boolean = true, includeDefaultParams: Boolean = true): ApiResponse =
        call(path, session, query, body, host, method, web, headers, device)
    suspend fun callAdvanced(path: String, session: KugouSession? = null, query: Map<String, String> = emptyMap(),
        body: JsonObject? = null, host: String = "https://gateway.kugou.com", method: String = "GET",
        web: Boolean = false, headers: Map<String, String> = emptyMap(), device: DeviceIdentity? = null,
        sign: Boolean = true, includeDefaultParams: Boolean = true, idempotent: Boolean): ApiResponse =
        callAdvanced(path, session, query, body, host, method, web, headers, device, sign, includeDefaultParams)
    suspend fun callRaw(path: String, session: KugouSession? = null, query: Map<String, String> = emptyMap(),
        rawBody: String? = null, host: String = "https://gateway.kugou.com", method: String = "POST",
        headers: Map<String, String> = emptyMap(), sign: Boolean = true, includeDefaultParams: Boolean = true,
        device: DeviceIdentity? = null): ByteArray = ByteArray(0)
    suspend fun requestRawBytes(path: String, session: KugouSession? = null, query: Map<String, String> = emptyMap(),
        rawBody: String? = null, host: String = "https://gateway.kugou.com", method: String = "POST",
        headers: Map<String, String> = emptyMap(), sign: Boolean = true, includeDefaultParams: Boolean = true,
        device: DeviceIdentity? = null): ByteArray =
        callRaw(path, session, query, rawBody, host, method, headers, sign, includeDefaultParams, device)
    suspend fun requestRawBytes(path: String, session: KugouSession? = null, query: Map<String, String> = emptyMap(),
        rawBody: String? = null, host: String = "https://gateway.kugou.com", method: String = "POST",
        headers: Map<String, String> = emptyMap(), sign: Boolean = true, includeDefaultParams: Boolean = true,
        device: DeviceIdentity? = null, idempotent: Boolean): ByteArray =
        requestRawBytes(path, session, query, rawBody, host, method, headers, sign, includeDefaultParams, device)
    suspend fun requestBinaryBytes(path: String, session: KugouSession? = null, query: Map<String, String> = emptyMap(),
        rawBodyBytes: ByteArray? = null, host: String = "https://gateway.kugou.com", method: String = "POST",
        headers: Map<String, String> = emptyMap(), sign: Boolean = false, includeDefaultParams: Boolean = false,
        device: DeviceIdentity? = null): ByteArray = ByteArray(0)
    suspend fun requestBinaryBytes(path: String, session: KugouSession? = null, query: Map<String, String> = emptyMap(),
        rawBodyBytes: ByteArray? = null, host: String = "https://gateway.kugou.com", method: String = "POST",
        headers: Map<String, String> = emptyMap(), sign: Boolean = false, includeDefaultParams: Boolean = false,
        device: DeviceIdentity? = null, idempotent: Boolean): ByteArray =
        requestBinaryBytes(path, session, query, rawBodyBytes, host, method, headers, sign, includeDefaultParams, device)
}

class DirectKugouTransport(
    private val identity: () -> DeviceIdentity,
    private val client: OkHttpClient? = null,
    private val clock: Clock = Clock.systemUTC()
) : KugouTransport {
    // 延迟获取共享 OkHttpClient，彻底避免 Application.onCreate 主线程构造 DirectKugouTransport 时触发 SSLContext / 线程池同步初始化
    private val httpClient: OkHttpClient by lazy { client ?: NetworkClientProvider.baseClient }
    private val backgroundHttpClient: OkHttpClient by lazy { client ?: NetworkClientProvider.backgroundClient }

    private fun selectClientForPath(path: String): OkHttpClient {
        if (client != null) return httpClient
        val lower = path.lowercase(Locale.ROOT)
        val isBackgroundBulk = lower.contains("/get_res_privilege/lite") ||
            lower.contains("/kmr/v2/albums") ||
            lower.contains("/kmr/v2/audio") ||
            lower.contains("/mcomment/") ||
            lower.contains("/r_get_cmt") ||
            lower.contains("history_recommend") ||
            lower.contains("playhistory") ||
            lower.contains("/cscc")
        return if (isBackgroundBulk) backgroundHttpClient else httpClient
    }

    companion object {
        // 仅允许无敏感凭证的纯公开多级音频/资源 CDN 保留明文回退，严禁包含任何登录、账号或用户信息子域
        private val CLEARTEXT_ALLOWED_HOSTS = setOf(
            "fs.android.kugou.com",
            "bssdlbig.kugou.com",
            "bssdl.kugou.com",
            "trackercdn.kugou.com",
            "tracker.kugou.com",
            "mobilecdnbj.kugou.com",
            "wwwapi.kugou.com",
            "msearchcdn.kugou.com",
            "mobilecdn.kugou.com",
            "m.kugou.com"
        )

        private val SENSITIVE_PARAM_KEYS = setOf(
            "token",
            "vip_token",
            "viptoken",
            "mobile",
            "code",
            "p3",
            "p",
            "pk",
            "params",
            "secu_params",
            "qrcode"
        )

        internal fun hasSensitiveCredentials(
            session: KugouSession?,
            query: Map<String, String>,
            body: JsonObject? = null,
            rawBody: String? = null
        ): Boolean {
            if (session != null) return true
            if (query.keys.any { it.lowercase(Locale.ROOT) in SENSITIVE_PARAM_KEYS }) return true
            if (body != null && body.keySet().any { it.lowercase(Locale.ROOT) in SENSITIVE_PARAM_KEYS }) return true
            if (!rawBody.isNullOrBlank()) return true
            return false
        }

        private fun requiresGatewayTlsRouting(hostName: String): Boolean {
            if (!hostName.endsWith(".kugou.com")) return false
            if (hostName in setOf(
                    "login.user.kugou.com",
                    "userinfo.user.kugou.com",
                    "relation.user.kugou.com",
                    "usercenter.kugou.com",
                    "update.user.kugou.com"
                )
            ) {
                return true
            }
            // 多级子域（如 fs.android.kugou.com）无二级通配符 TLS 证书，携带敏感参数时统一走 gateway.kugou.com TLS 转发
            return hostName.count { it == '.' } > 2 &&
                !hostName.endsWith(".cloud.kugou.com") &&
                !hostName.endsWith(".tx.kugou.com")
        }

        internal fun enforceHttpsForSensitiveHost(
            rawHost: String,
            session: KugouSession?,
            query: Map<String, String>,
            body: JsonObject? = null
        ): String {
            val hostName = runCatching { rawHost.toHttpUrl().host.lowercase(Locale.ROOT) }.getOrDefault("")
            if (NetworkClientProvider.isLocalLoopbackOrJvmMockHost(hostName)) return rawHost

            val hasSensitiveParam = hasSensitiveCredentials(session, query, body)

            // 二级子域 login.user.kugou.com 在酷狗服务端仅部署了 *.kugou.com 一级通配符证书：
            // - 携带任何敏感凭据/手机号时，强制升级至 https://gateway.kugou.com (配合 x-router 头加密传输)；
            // - 纯公开探测（无任何敏感参数）时保留下游单测契约兼容行为。
            if (hostName == "login.user.kugou.com") {
                return if (hasSensitiveParam) {
                    "https://gateway.kugou.com"
                } else if (rawHost.startsWith("https://", ignoreCase = true)) {
                    "http://" + rawHost.substring(8)
                } else {
                    rawHost
                }
            }

            if (requiresGatewayTlsRouting(hostName) && (hasSensitiveParam || hostName.endsWith(".user.kugou.com"))) {
                return "https://gateway.kugou.com"
            }

            if (!rawHost.startsWith("http://", ignoreCase = true)) return rawHost

            return if (hasSensitiveParam || hostName !in CLEARTEXT_ALLOWED_HOSTS) {
                "https://" + rawHost.substring(7)
            } else {
                rawHost
            }
        }

        /**
         * 针对国内移动/联通/电信/广电不同运营商网络下的 DNS 污染、二级子域 TLS 证书不匹配或网关偶发超时，
         * 构建多通道自动容灾候选端点列表（优先走全链路 TLS 网关，携带敏感凭证时彻底剔除 HTTP 明文回退）。
         */
        internal fun buildCandidateEndpoints(
            rawHost: String,
            baseHeaders: Map<String, String>,
            allowCleartextFallback: Boolean = true
        ): List<Pair<String, Map<String, String>>> {
            val hostName = runCatching { rawHost.toHttpUrl().host.lowercase(Locale.ROOT) }.getOrDefault("")
            if (hostName.isBlank() || NetworkClientProvider.isLocalLoopbackOrJvmMockHost(hostName)) {
                return listOf(rawHost to baseHeaders)
            }
            val loginRouterHeaders = LinkedHashMap(baseHeaders).apply {
                put("x-router", "login.user.kugou.com")
            }
            val qrLoginRouterHeaders = LinkedHashMap(baseHeaders).apply {
                put("x-router", "login-user.kugou.com")
            }
            return when (hostName) {
                "login.user.kugou.com" -> buildList {
                    add("https://gateway.kugou.com" to loginRouterHeaders)
                    add("https://gatewayretry.kugou.com" to loginRouterHeaders)
                    add("https://login-user.kugou.com" to baseHeaders)
                    if (allowCleartextFallback) {
                        add("http://login.user.kugou.com" to baseHeaders)
                    }
                }
                "loginserviceretry.kugou.com" -> buildList {
                    val httpsPrimary = if (rawHost.startsWith("http://", ignoreCase = true)) {
                        "https://" + rawHost.substring(7)
                    } else rawHost
                    add(httpsPrimary to baseHeaders)
                    add("https://gateway.kugou.com" to loginRouterHeaders)
                    add("https://gatewayretry.kugou.com" to loginRouterHeaders)
                    add("https://login-user.kugou.com" to baseHeaders)
                    if (allowCleartextFallback) {
                        add("http://login.user.kugou.com" to baseHeaders)
                    }
                }
                "login-user.kugou.com" -> listOf(
                    rawHost to baseHeaders,
                    "https://gateway.kugou.com" to qrLoginRouterHeaders,
                    "https://gatewayretry.kugou.com" to qrLoginRouterHeaders
                )
                "userinfo.user.kugou.com",
                "relation.user.kugou.com",
                "usercenter.kugou.com",
                "update.user.kugou.com" -> {
                    val routerHeaders = LinkedHashMap(baseHeaders).apply {
                        if (keys.none { it.equals("x-router", ignoreCase = true) }) {
                            put("x-router", hostName)
                        }
                    }
                    listOf(
                        "https://gateway.kugou.com" to routerHeaders,
                        "https://gatewayretry.kugou.com" to routerHeaders
                    )
                }
                "gateway.kugou.com" -> listOf(
                    rawHost to baseHeaders,
                    "https://gatewayretry.kugou.com" to baseHeaders
                )
                "tracker.kugou.com" -> buildList {
                    val httpsTracker = if (rawHost.startsWith("http://", ignoreCase = true)) {
                        "https://" + rawHost.substring(7)
                    } else rawHost
                    val trackerRouterHeaders = LinkedHashMap(baseHeaders).apply { put("x-router", "tracker.kugou.com") }
                    add(httpsTracker to baseHeaders)
                    add("https://gateway.kugou.com" to trackerRouterHeaders)
                    add("https://gatewayretry.kugou.com" to trackerRouterHeaders)
                    if (allowCleartextFallback) {
                        add("http://tracker.kugou.com" to baseHeaders)
                    }
                }
                "mcloudservice.kugou.com",
                "userinfoservice.kugou.com",
                "listenservice.kugou.com",
                "kugouvip.kugou.com",
                "userservice.kugou.com",
                "usersdfid.kugou.com",
                "verifyservice.kugou.com",
                "searchrecommend.kugou.com" -> {
                    val httpsPrimary = if (rawHost.startsWith("http://", ignoreCase = true)) {
                        "https://" + rawHost.substring(7)
                    } else rawHost
                    val gatewayRouterHeaders = LinkedHashMap(baseHeaders).apply {
                        if (keys.none { it.equals("x-router", ignoreCase = true) }) {
                            put("x-router", hostName)
                        }
                    }
                    listOf(
                        httpsPrimary to baseHeaders,
                        "https://gateway.kugou.com" to gatewayRouterHeaders,
                        "https://gatewayretry.kugou.com" to gatewayRouterHeaders
                    )
                }
                else -> listOf(rawHost to baseHeaders)
            }
        }

        private val DETERMINISTIC_BUSINESS_CODES = setOf(
            20010,
            20018,
            20028,
            34175,
            131001,
            20030
        )

        private val TRANSIENT_GATEWAY_HTTP_CODES = setOf(
            408,
            429,
            500,
            502,
            503,
            504,
            520,
            521,
            522,
            523,
            524
        )

        internal fun shouldFailoverToNextEndpoint(resp: ApiResponse): Boolean {
            if (resp.success) return false
            if (!resp.effectiveSsaCode.isNullOrBlank()) return false
            val errCode = resp.code
            if (errCode != null && errCode in DETERMINISTIC_BUSINESS_CODES) return false
            if (resp.httpCode in TRANSIENT_GATEWAY_HTTP_CODES) return true
            if (resp.httpCode in setOf(403, 404) && errCode == null) return true
            if (resp.httpCode in 200..299 && resp.body.entrySet().isEmpty()) return true
            return false
        }

        internal fun isDefaultIdempotentMethod(method: String): Boolean =
            method.equals("GET", ignoreCase = true) || method.equals("HEAD", ignoreCase = true)

        /**
         * 判断异常是否明确发生在请求体发出前的 DNS/TCP 建连阶段（仅 ConnectException / UnknownHostException）：
         * 读超时 (SocketTimeoutException) 及响应期 I/O 异常均视为服务端可能已处理请求，非幂等写请求严禁重放。
         */
        internal fun isPreTransmissionConnectError(error: Throwable?): Boolean {
            var cur = error
            var depth = 0
            var foundConnectOrDns = false
            while (cur != null && depth < 8) {
                if (cur is SocketTimeoutException) return false
                if (cur is ConnectException || cur is UnknownHostException) {
                    foundConnectOrDns = true
                }
                cur = cur.cause
                depth++
            }
            return foundConnectOrDns
        }

        internal fun isNonRetryableSecurityOrPermissionError(error: Throwable?): Boolean {
            var cur = error
            var depth = 0
            while (cur != null && depth < 5) {
                if (cur is SecurityException) return true
                val msg = cur.message.orEmpty()
                if (msg.contains("已关闭「网络访问") || msg.contains("已拦截")) return true
                cur = cur.cause
                depth++
            }
            return false
        }
    }

    override suspend fun call(path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
        host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?) =
        callAdvanced(
            path, session, query, body, host, method, web, headers, device,
            sign = true, includeDefaultParams = true, idempotent = isDefaultIdempotentMethod(method)
        )

    override suspend fun call(path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
        host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?,
        idempotent: Boolean) =
        callAdvanced(
            path, session, query, body, host, method, web, headers, device,
            sign = true, includeDefaultParams = true, idempotent = idempotent
        )

    override suspend fun callAdvanced(path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
        host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?,
        sign: Boolean, includeDefaultParams: Boolean): ApiResponse =
        callAdvanced(
            path, session, query, body, host, method, web, headers, device,
            sign = sign, includeDefaultParams = includeDefaultParams, idempotent = isDefaultIdempotentMethod(method)
        )

    override suspend fun callAdvanced(path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
        host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?,
        sign: Boolean, includeDefaultParams: Boolean, idempotent: Boolean): ApiResponse = withContext(Dispatchers.IO) {
        val allowCleartext = !hasSensitiveCredentials(session, query, body, null)
        val rawCandidates = buildCandidateEndpoints(host, headers, allowCleartextFallback = allowCleartext)
        val rawHostLower = runCatching { host.toHttpUrl().host.lowercase(Locale.ROOT) }.getOrDefault("")
        val isLoopbackHost = NetworkClientProvider.isLocalLoopbackOrJvmMockHost(rawHostLower)
        // 仅对幂等请求且单一节点的公网域名赋予 1 次轻量瞬时网络抖动重试；非幂等写请求与本地回环 Mock 单测严禁自动双倍重放
        val candidateEndpoints = if (idempotent && rawCandidates.size == 1 && !isLoopbackHost) {
            rawCandidates + rawCandidates
        } else {
            rawCandidates
        }
        var lastError: IOException? = null
        var lastGatewayResponse: ApiResponse? = null

        for ((index, endpoint) in candidateEndpoints.withIndex()) {
            currentCoroutineContext().ensureActive()
            val (candidateHost, candidateHeaders) = endpoint
            try {
                val resp = executeSingleCall(
                    path = path,
                    session = session,
                    query = query,
                    body = body,
                    host = candidateHost,
                    method = method,
                    web = web,
                    headers = candidateHeaders,
                    device = device,
                    sign = sign,
                    includeDefaultParams = includeDefaultParams
                )
                if (idempotent && index < candidateEndpoints.lastIndex && shouldFailoverToNextEndpoint(resp)) {
                    lastGatewayResponse = resp
                    delay(140L * (index + 1))
                    continue
                }
                return@withContext resp
            } catch (e: IOException) {
                if (isNonRetryableSecurityOrPermissionError(e)) throw e
                lastError = e
                val canFailover = index < candidateEndpoints.lastIndex &&
                    (idempotent || isPreTransmissionConnectError(e))
                if (!canFailover) {
                    throw e
                }
                delay(150L * (index + 1))
            }
        }
        lastGatewayResponse?.let { return@withContext it }
        throw (lastError ?: IOException("网络连接失败，请检查网络后重试"))
    }

    private suspend fun executeSingleCall(
        path: String,
        session: KugouSession?,
        query: Map<String, String>,
        body: JsonObject?,
        host: String,
        method: String,
        web: Boolean,
        headers: Map<String, String>,
        device: DeviceIdentity?,
        sign: Boolean,
        includeDefaultParams: Boolean
    ): ApiResponse {
        if (!com.concept.music.service.AppPermissionManager.isPermissionEnabled(com.concept.music.service.AppPermissionType.NETWORK_ACCESS)) {
            throw IOException("已关闭「网络访问与网络状态检测」权限，无法加载在线数据（可在设置-权限管理中重新开启）")
        }
        val d = device ?: identity()
        val params = linkedMapOf<String, String>()
        if (includeDefaultParams) {
            params.putAll(mapOf(
                "dfid" to d.dfid,
                "mid" to d.mid,
                "uuid" to "-",
                "appid" to "3116",
                "clientver" to "11440",
                "clienttime" to clock.instant().epochSecond.toString()
            ))
            session?.let { params["token"] = it.token; params["userid"] = it.userId }
        }
        params.putAll(query)
        val payload = body?.let(KugouSigner.gson::toJson).orEmpty()
        if (sign) params["signature"] = KugouSigner.signature(params, payload, web)
        val originalHostName = runCatching { host.toHttpUrl().host.lowercase(Locale.ROOT) }.getOrDefault("")
        val safeHost = enforceHttpsForSensitiveHost(host, session, params, body)
        val safeHostName = runCatching { safeHost.toHttpUrl().host.lowercase(Locale.ROOT) }.getOrDefault("")
        val effectiveHeaders = if (safeHostName == "gateway.kugou.com" &&
            originalHostName.isNotBlank() &&
            originalHostName != "gateway.kugou.com" &&
            headers.keys.none { it.equals("x-router", ignoreCase = true) }
        ) {
            LinkedHashMap(headers).apply { put("x-router", originalHostName) }
        } else {
            headers
        }
        val url = safeHost.toHttpUrl().newBuilder().addPathSegments(path.trimStart('/')).apply {
            params.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()
        val isBodylessMethod = method.equals("GET", ignoreCase = true) || method.equals("HEAD", ignoreCase = true)
        val request = Request.Builder().url(url)
            .header("User-Agent", "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi")
            .header("dfid", d.dfid).header("mid", d.mid).header("clienttime", params["clienttime"] ?: clock.instant().epochSecond.toString())
            .header("kg-rc", "1").header("kg-thash", "5d816a0").header("kg-rec", "1")
            .header("kg-rf", "B9EDA08A64250DEFFBCADDEE00F8F25F")
            .apply { effectiveHeaders.forEach { (key, value) -> header(key, value) } }
            .method(method, if (isBodylessMethod) null else payload.toRequestBody(
                (effectiveHeaders.entries.firstOrNull { it.key.equals("content-type", ignoreCase = true) }?.value ?: "application/json; charset=utf-8").toMediaType())).build()
        return suspendCancellableCoroutine { continuation ->
            val call = selectClientForPath(path).newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) {
                        val ex = if (isNonRetryableSecurityOrPermissionError(e)) e else IOException("网络连接失败，请检查网络后重试", e)
                        continuation.resumeWithException(ex)
                    }
                }
                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use {
                            val bodyString = SecurityGuards.readBoundedUtf8(it.body, SecurityGuards.MAX_API_RESPONSE_BYTES)
                            val root = JsonParser.parseString(bodyString)
                            if (!root.isJsonObject) throw IOException("酷狗返回了无法识别的响应")
                            val rootObj = root.asJsonObject
                            val headerOrBodySsa = it.header("ssa-code")
                                ?: rootObj.nonBlankText("ssaCode")
                                ?: rootObj.nonBlankText("ssa_code")
                            val result = ApiResponse(rootObj, headerOrBodySsa, it.code)
                            if (continuation.isActive) continuation.resume(result)
                        }
                    } catch (t: Throwable) {
                        if (continuation.isActive) {
                            val ex = if (t is Exception) IOException("酷狗响应解析失败，请稍后重试", t) else t
                            continuation.resumeWithException(ex)
                        }
                    }
                }
            })
        }
    }

    override suspend fun callRaw(path: String, session: KugouSession?, query: Map<String, String>,
        rawBody: String?, host: String, method: String, headers: Map<String, String>,
        sign: Boolean, includeDefaultParams: Boolean, device: DeviceIdentity?): ByteArray =
        requestRawBytes(path, session, query, rawBody, host, method, headers, sign, includeDefaultParams, device)

    override suspend fun requestRawBytes(path: String, session: KugouSession?, query: Map<String, String>,
        rawBody: String?, host: String, method: String, headers: Map<String, String>,
        sign: Boolean, includeDefaultParams: Boolean, device: DeviceIdentity?): ByteArray =
        requestRawBytes(
            path, session, query, rawBody, host, method, headers, sign, includeDefaultParams, device,
            idempotent = isDefaultIdempotentMethod(method)
        )

    override suspend fun requestRawBytes(path: String, session: KugouSession?, query: Map<String, String>,
        rawBody: String?, host: String, method: String, headers: Map<String, String>,
        sign: Boolean, includeDefaultParams: Boolean, device: DeviceIdentity?, idempotent: Boolean): ByteArray = withContext(Dispatchers.IO) {
        if (!com.concept.music.service.AppPermissionManager.isPermissionEnabled(com.concept.music.service.AppPermissionType.NETWORK_ACCESS)) {
            throw IOException("已关闭「网络访问与网络状态检测」权限，无法加载在线数据（可在设置-权限管理中重新开启）")
        }
        val d = device ?: identity()
        val params = linkedMapOf<String, String>()
        if (includeDefaultParams) {
            params.putAll(mapOf("dfid" to d.dfid, "mid" to d.mid, "uuid" to "-", "appid" to "3116",
                "clientver" to "11440", "clienttime" to clock.instant().epochSecond.toString()))
            session?.let { params["token"] = it.token; params["userid"] = it.userId }
        }
        params.putAll(query)
        val payload = rawBody.orEmpty()
        if (sign) params["signature"] = KugouSigner.signature(params, payload, false)
        val syntheticBodyMarker = if (payload.isNotEmpty()) JsonObject().apply { addProperty("params", "1") } else null
        val hasSensitiveCreds = hasSensitiveCredentials(session, params, syntheticBodyMarker, payload)
        val candidates = buildCandidateEndpoints(
            rawHost = host,
            baseHeaders = headers,
            allowCleartextFallback = !hasSensitiveCreds
        )
        val isBodylessMethod = method.equals("GET", ignoreCase = true) || method.equals("HEAD", ignoreCase = true)
        var lastException: IOException? = null

        for ((index, endpoint) in candidates.withIndex()) {
            currentCoroutineContext().ensureActive()
            val (candidateHost, candidateHeaders) = endpoint
            val originalHostName = runCatching { candidateHost.toHttpUrl().host.lowercase(Locale.ROOT) }.getOrDefault("")
            val safeHost = enforceHttpsForSensitiveHost(candidateHost, session, params, syntheticBodyMarker)
            val safeHostName = runCatching { safeHost.toHttpUrl().host.lowercase(Locale.ROOT) }.getOrDefault("")
            val effectiveHeaders = if (safeHostName == "gateway.kugou.com" &&
                originalHostName.isNotBlank() &&
                originalHostName != "gateway.kugou.com" &&
                candidateHeaders.keys.none { it.equals("x-router", ignoreCase = true) }
            ) {
                LinkedHashMap(candidateHeaders).apply { put("x-router", originalHostName) }
            } else {
                candidateHeaders
            }
            val url = safeHost.toHttpUrl().newBuilder().addPathSegments(path.trimStart('/')).apply {
                params.forEach { (key, value) -> addQueryParameter(key, value) }
            }.build()
            val contentType = effectiveHeaders.entries.firstOrNull { it.key.equals("content-type", ignoreCase = true) }?.value ?: "text/plain; charset=utf-8"
            val request = Request.Builder().url(url)
                .header("User-Agent", "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi")
                .header("dfid", d.dfid).header("mid", d.mid).header("clienttime", params["clienttime"] ?: clock.instant().epochSecond.toString())
                .header("kg-rc", "1").header("kg-thash", "5d816a0").header("kg-rec", "1")
                .header("kg-rf", "B9EDA08A64250DEFFBCADDEE00F8F25F")
                .apply { effectiveHeaders.forEach { (key, value) -> header(key, value) } }
                .method(method, if (isBodylessMethod) null else payload.toRequestBody(contentType.toMediaType()))
                .build()
            try {
                return@withContext suspendCancellableCoroutine { continuation ->
                    val call = httpClient.newCall(request)
                    continuation.invokeOnCancellation { call.cancel() }
                    call.enqueue(object : Callback {
                        override fun onFailure(call: Call, e: IOException) {
                            if (continuation.isActive) {
                                val ex = if (isNonRetryableSecurityOrPermissionError(e)) e else IOException("网络连接失败，请检查网络后重试", e)
                                continuation.resumeWithException(ex)
                            }
                        }
                        override fun onResponse(call: Call, response: Response) {
                            try {
                                response.use {
                                    if (!it.isSuccessful) {
                                        throw IOException("HTTP ${it.code} for ${url.encodedPath}")
                                    }
                                    val bytes = SecurityGuards.readBoundedBytes(it.body, SecurityGuards.MAX_API_RESPONSE_BYTES)
                                    if (continuation.isActive) continuation.resume(bytes)
                                }
                            } catch (t: Throwable) {
                                if (continuation.isActive) {
                                    val ex = when (t) {
                                        is IOException -> t
                                        is Exception -> IOException("酷狗响应读取失败", t)
                                        else -> t
                                    }
                                    continuation.resumeWithException(ex)
                                }
                            }
                        }
                    })
                }
            } catch (e: IOException) {
                if (isNonRetryableSecurityOrPermissionError(e)) throw e
                lastException = e
                val canFailover = index < candidates.lastIndex &&
                    (idempotent || isPreTransmissionConnectError(e))
                if (!canFailover) {
                    throw e
                }
                delay(150L * (index + 1))
            }
        }
        throw lastException ?: IOException("网络连接失败，请检查网络后重试")
    }

    override suspend fun requestBinaryBytes(path: String, session: KugouSession?, query: Map<String, String>,
        rawBodyBytes: ByteArray?, host: String, method: String, headers: Map<String, String>,
        sign: Boolean, includeDefaultParams: Boolean, device: DeviceIdentity?): ByteArray =
        requestBinaryBytes(
            path, session, query, rawBodyBytes, host, method, headers, sign, includeDefaultParams, device,
            idempotent = isDefaultIdempotentMethod(method)
        )

    override suspend fun requestBinaryBytes(path: String, session: KugouSession?, query: Map<String, String>,
        rawBodyBytes: ByteArray?, host: String, method: String, headers: Map<String, String>,
        sign: Boolean, includeDefaultParams: Boolean, device: DeviceIdentity?, idempotent: Boolean): ByteArray = withContext(Dispatchers.IO) {
        if (!com.concept.music.service.AppPermissionManager.isPermissionEnabled(com.concept.music.service.AppPermissionType.NETWORK_ACCESS)) {
            throw IOException("已关闭「网络访问与网络状态检测」权限，无法加载在线数据（可在设置-权限管理中重新开启）")
        }
        val d = device ?: identity()
        val params = linkedMapOf<String, String>()
        if (includeDefaultParams) {
            params.putAll(mapOf("dfid" to d.dfid, "mid" to d.mid, "uuid" to "-", "appid" to "3116",
                "clientver" to "11440", "clienttime" to clock.instant().epochSecond.toString()))
            session?.let { params["token"] = it.token; params["userid"] = it.userId }
        }
        params.putAll(query)
        val bodyBytes = rawBodyBytes ?: ByteArray(0)
        if (sign) {
            params["signature"] = KugouSigner.signatureBytes(params, bodyBytes, web = false)
        }
        val syntheticBodyMarker = if (bodyBytes.isNotEmpty()) JsonObject().apply { addProperty("params", "1") } else null
        val hasSensitiveCreds = hasSensitiveCredentials(session, params, syntheticBodyMarker)
        val candidates = buildCandidateEndpoints(
            rawHost = host,
            baseHeaders = headers,
            allowCleartextFallback = !hasSensitiveCreds
        )
        val isBodylessMethod = method.equals("GET", ignoreCase = true) || method.equals("HEAD", ignoreCase = true)
        var lastException: IOException? = null

        val effectiveClient = if (path.contains("/multipart/", ignoreCase = true) && httpClient === NetworkClientProvider.baseClient) {
            NetworkClientProvider.cloudUploadClient
        } else {
            httpClient
        }

        for ((index, endpoint) in candidates.withIndex()) {
            currentCoroutineContext().ensureActive()
            val (candidateHost, candidateHeaders) = endpoint
            val originalHostName = runCatching { candidateHost.toHttpUrl().host.lowercase(Locale.ROOT) }.getOrDefault("")
            val safeHost = enforceHttpsForSensitiveHost(candidateHost, session, params, syntheticBodyMarker)
            val safeHostName = runCatching { safeHost.toHttpUrl().host.lowercase(Locale.ROOT) }.getOrDefault("")
            val effectiveHeaders = if (safeHostName == "gateway.kugou.com" &&
                originalHostName.isNotBlank() &&
                originalHostName != "gateway.kugou.com" &&
                candidateHeaders.keys.none { it.equals("x-router", ignoreCase = true) }
            ) {
                LinkedHashMap(candidateHeaders).apply { put("x-router", originalHostName) }
            } else {
                candidateHeaders
            }
            val url = safeHost.toHttpUrl().newBuilder().addPathSegments(path.trimStart('/')).apply {
                params.forEach { (key, value) -> addQueryParameter(key, value) }
            }.build()
            val contentType = effectiveHeaders.entries.firstOrNull { it.key.equals("content-type", ignoreCase = true) }?.value ?: "application/octet-stream"
            val request = Request.Builder().url(url)
                .header("User-Agent", "Android15-1070-11083-46-0-DiscoveryDRADProtocol-wifi")
                .header("dfid", d.dfid).header("mid", d.mid).header("clienttime", params["clienttime"] ?: clock.instant().epochSecond.toString())
                .header("kg-rc", "1").header("kg-thash", "5d816a0").header("kg-rec", "1")
                .header("kg-rf", "B9EDA08A64250DEFFBCADDEE00F8F25F")
                .apply { effectiveHeaders.forEach { (key, value) -> header(key, value) } }
                .method(method, if (isBodylessMethod) null else bodyBytes.toRequestBody(contentType.toMediaType()))
                .build()
            try {
                return@withContext suspendCancellableCoroutine { continuation ->
                    val call = effectiveClient.newCall(request)
                    continuation.invokeOnCancellation { call.cancel() }
                    call.enqueue(object : Callback {
                        override fun onFailure(call: Call, e: IOException) {
                            if (continuation.isActive) {
                                val ex = if (isNonRetryableSecurityOrPermissionError(e)) e else IOException("网络连接失败，请检查网络后重试", e)
                                continuation.resumeWithException(ex)
                            }
                        }
                        override fun onResponse(call: Call, response: Response) {
                            try {
                                response.use {
                                    if (!it.isSuccessful) {
                                        throw IOException("HTTP ${it.code} for ${url.encodedPath}")
                                    }
                                    val bytes = SecurityGuards.readBoundedBytes(it.body, SecurityGuards.MAX_API_RESPONSE_BYTES)
                                    if (continuation.isActive) continuation.resume(bytes)
                                }
                            } catch (t: Throwable) {
                                if (continuation.isActive) {
                                    val ex = when (t) {
                                        is IOException -> t
                                        is Exception -> IOException("酷狗响应读取失败", t)
                                        else -> t
                                    }
                                    continuation.resumeWithException(ex)
                                }
                            }
                        }
                    })
                }
            } catch (e: IOException) {
                if (isNonRetryableSecurityOrPermissionError(e)) throw e
                lastException = e
                val canFailover = index < candidates.lastIndex &&
                    (idempotent || isPreTransmissionConnectError(e))
                if (!canFailover) {
                    throw e
                }
                delay(150L * (index + 1))
            }
        }
        throw lastException ?: IOException("网络连接失败，请检查网络后重试")
    }
}
