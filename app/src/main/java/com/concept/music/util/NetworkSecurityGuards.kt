package com.concept.music.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import okhttp3.Call
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.Locale
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * 网络传输与供应链安全守卫模块：
 * - DNS 重绑定防护 (`publicOnlyDns`) 与全谱系非公网 IPv4/IPv6/NAT64/6to4 地址拦截；
 * - 逐跳连接前重定向校验（缓存无重定向派生 `OkHttpClient`，消除每次媒体/更新请求重复克隆构建开销）；
 * - 在线更新域名与仓库路径强钉扎。
 */
internal object NetworkSecurityGuards {

    private val TRUSTED_SHARE_ROOT_DOMAINS = setOf("kugou.com", "kgurl.cn")
    private val TRUSTED_SHARE_EXACT_HOSTS = setOf("a.app.qq.com")
    private val TRUSTED_GITHUB_WEB_HOSTS = setOf("github.com")
    private val TRUSTED_GITHUB_UPDATE_API_HOSTS = setOf(
        "api.github.com",
        "github.com",
        "codeload.github.com",
        "raw.githubusercontent.com"
    )

    private val SAFE_TAG_CLEAN_REGEX = Regex("""[^a-zA-Z0-9._+-]""")

    private val REDIRECT_SENSITIVE_HEADER_NAMES = setOf(
        "authorization",
        "cookie",
        "proxy-authorization",
        "x-api-key",
        "x-auth-token"
    )

    internal fun isSameHttpOrigin(a: HttpUrl, b: HttpUrl): Boolean =
        a.scheme.equals(b.scheme, ignoreCase = true) &&
            a.host.trimEnd('.').equals(b.host.trimEnd('.'), ignoreCase = true) &&
            a.port == b.port

    internal fun stripSensitiveHeadersOnRedirect(
        headers: Map<String, String>,
        fromUrl: HttpUrl,
        toUrl: HttpUrl
    ): Map<String, String> {
        if (headers.isEmpty()) return headers
        val isHttpsDowngrade = fromUrl.isHttps && !toUrl.isHttps
        val isCrossOrigin = !isSameHttpOrigin(fromUrl, toUrl)
        if (!isCrossOrigin && !isHttpsDowngrade) return headers
        return headers.filterKeys { key ->
            key.trim().lowercase(Locale.ROOT) !in REDIRECT_SENSITIVE_HEADER_NAMES
        }
    }

    // 缓存 baseClient 对应的无重定向安全派生实例，避免每次图片/音频分片请求重复构建 OkHttpClient 与拦截器链
    private val publicNoRedirectClientCache = WeakHashMap<OkHttpClient, OkHttpClient>()
    private val loopbackTestNoRedirectClientCache = WeakHashMap<OkHttpClient, OkHttpClient>()

    private data class CachedPublicDnsEntry(
        val addresses: List<InetAddress>,
        val expiresAtNanos: Long
    )

    private class RefCountedDnsLock {
        var waiters: Int = 0
    }

    // 短期公网 DNS 内存缓存（120s TTL，最大 256 项）+ 同主机引用计数单飞去重锁：
    // 已通过 isDisallowedNonPublicHost + isNonPublicInetAddress 校验的公网主机直接复用结果，
    // 且冷启动/并发图片风暴访问同一域名时仅执行 1 次 netd getaddrinfo IPC；切网自动失效。
    private const val PUBLIC_DNS_CACHE_TTL_NANOS = 120_000_000_000L
    private const val MAX_PUBLIC_DNS_CACHE_ENTRIES = 256
    private val publicDnsCache = ConcurrentHashMap<String, CachedPublicDnsEntry>()
    private val inFlightDnsLocksGuard = Any()
    private val inFlightDnsLocks = HashMap<String, RefCountedDnsLock>()
    private val dnsCacheGeneration = AtomicLong(0L)
    private val networkDnsInvalidationRegistered = AtomicBoolean(false)

    fun clearPublicDnsCache() {
        dnsCacheGeneration.incrementAndGet()
        publicDnsCache.clear()
    }

    /**
     * 幂等注册系统默认网络变化回调：在 Wi-Fi / 蜂窝 / VPN 切换或链路 DNS 属性更新时主动清空公网 DNS 缓存，
     * 防止切网后继续复用旧网络解析出的不可达或过期地址。
     */
    fun registerNetworkChangeDnsInvalidation(
        context: Context,
        onNetworkLost: (() -> Unit)? = null
    ) {
        if (!networkDnsInvalidationRegistered.compareAndSet(false, true)) return
        val appContext = context.applicationContext ?: context
        val connectivityManager = runCatching {
            appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        }.getOrNull()
        if (connectivityManager == null) {
            networkDnsInvalidationRegistered.set(false)
            return
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                clearPublicDnsCache()
            }

            override fun onLost(network: Network) {
                clearPublicDnsCache()
                onNetworkLost?.let { runCatching { it() } }
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                clearPublicDnsCache()
            }
        }
        val registered = runCatching {
            connectivityManager.registerDefaultNetworkCallback(callback)
            true
        }.getOrDefault(false)
        if (!registered) {
            networkDnsInvalidationRegistered.set(false)
        }
    }

    val publicOnlyDns: Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val normalizedHost = hostname.trim().trimEnd('.').lowercase(Locale.ROOT)
            if (isDisallowedNonPublicHost(normalizedHost)) {
                throw UnknownHostException("Blocked non-public host: $hostname")
            }
            val now = System.nanoTime()
            publicDnsCache[normalizedHost]?.let { cached ->
                if (cached.expiresAtNanos > now && cached.addresses.isNotEmpty()) {
                    return cached.addresses
                }
                publicDnsCache.remove(normalizedHost, cached)
            }
            val hostLock = synchronized(inFlightDnsLocksGuard) {
                val lock = inFlightDnsLocks.getOrPut(normalizedHost) { RefCountedDnsLock() }
                lock.waiters++
                lock
            }
            return try {
                synchronized(hostLock) {
                    val lockedNow = System.nanoTime()
                    publicDnsCache[normalizedHost]?.let { cached ->
                        if (cached.expiresAtNanos > lockedNow && cached.addresses.isNotEmpty()) {
                            return cached.addresses
                        }
                        publicDnsCache.remove(normalizedHost, cached)
                    }
                    val lookupGeneration = dnsCacheGeneration.get()
                    val resolved = Dns.SYSTEM.lookup(hostname)
                    val safeAddresses = resolved.filter { addr -> !isNonPublicInetAddress(addr) }
                    if (safeAddresses.isEmpty()) {
                        throw UnknownHostException("Blocked private/loopback DNS resolution for host: $hostname")
                    }
                    if (dnsCacheGeneration.get() == lookupGeneration) {
                        if (publicDnsCache.size >= MAX_PUBLIC_DNS_CACHE_ENTRIES) {
                            publicDnsCache.clear()
                        }
                        publicDnsCache[normalizedHost] = CachedPublicDnsEntry(
                            addresses = safeAddresses,
                            expiresAtNanos = lockedNow + PUBLIC_DNS_CACHE_TTL_NANOS
                        )
                    }
                    safeAddresses
                }
            } finally {
                // 仅当该主机无其他等待线程时按 key 原子移除锁对象，杜绝破坏并发单飞互斥
                synchronized(inFlightDnsLocksGuard) {
                    val current = inFlightDnsLocks[normalizedHost]
                    if (current === hostLock) {
                        current.waiters--
                        if (current.waiters <= 0) {
                            inFlightDnsLocks.remove(normalizedHost)
                        }
                    }
                }
            }
        }
    }

    private fun obtainSafeHopsClient(baseClient: OkHttpClient, allowEntryLoopbackForTest: Boolean): OkHttpClient {
        if (!allowEntryLoopbackForTest &&
            !baseClient.followRedirects &&
            !baseClient.followSslRedirects &&
            baseClient.dns === publicOnlyDns
        ) {
            return baseClient
        }
        val cache = if (allowEntryLoopbackForTest) loopbackTestNoRedirectClientCache else publicNoRedirectClientCache
        synchronized(cache) {
            cache[baseClient]?.let { return it }
            val derived = baseClient.newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
                .apply {
                    if (!allowEntryLoopbackForTest) {
                        dns(publicOnlyDns)
                    }
                }
                .build()
            cache[baseClient] = derived
            return derived
        }
    }

    fun isNonPublicInetAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) {
            return true
        }
        return when (address) {
            is Inet4Address -> isNonPublicIpv4Bytes(address.address)
            is Inet6Address -> {
                val bytes = address.address
                if (bytes.size != 16) return true
                val b0 = bytes[0].toInt() and 0xFF
                val b1 = bytes[1].toInt() and 0xFF
                val b2 = bytes[2].toInt() and 0xFF
                val b3 = bytes[3].toInt() and 0xFF
                val b4 = bytes[4].toInt() and 0xFF
                val b5 = bytes[5].toInt() and 0xFF

                if ((b0 and 0xFE) == 0xFC) return true

                // RFC 6666 丢弃专用段：100::/64（前 8 字节 01 00 00 00 00 00 00 00）
                if (b0 == 0x01 && b1 == 0x00 && b2 == 0x00 && b3 == 0x00 &&
                    b4 == 0x00 && b5 == 0x00 && bytes[6].toInt() == 0 && bytes[7].toInt() == 0
                ) {
                    return true
                }

                if (b0 == 0x20 && b1 == 0x01) {
                    if (b2 == 0x00 && b3 == 0x00) return true
                    if (b2 == 0x00 && b3 == 0x02 && b4 == 0x00 && b5 == 0x00) return true
                    // RFC 4843 ORCHID (2001:10::/28) 与 RFC 7343 ORCHIDv2 (2001:20::/28)
                    if (b2 == 0x00 && ((b3 and 0xF0) == 0x10 || (b3 and 0xF0) == 0x20)) return true
                    if (b2 == 0x0D && b3 == 0xB8) return true
                }

                if (b0 == 0x20 && b1 == 0x02) {
                    return isNonPublicIpv4Bytes(bytes.copyOfRange(2, 6))
                }

                if (b0 == 0x00 && b1 == 0x64 && b2 == 0xFF && b3 == 0x9B) {
                    if (b4 == 0x00 && b5 == 0x01) return true
                    if ((4..11).all { bytes[it].toInt() == 0 }) {
                        return isNonPublicIpv4Bytes(bytes.copyOfRange(12, 16))
                    }
                }

                val isIpv4MappedOrCompatible = (0..7).all { bytes[it].toInt() == 0 } &&
                    (
                        (bytes[8].toInt() == 0 && bytes[9].toInt() == 0 && bytes[10].toInt() == 0 && bytes[11].toInt() == 0) ||
                            (bytes[8].toInt() == 0 && bytes[9].toInt() == 0 && (bytes[10].toInt() and 0xFF) == 0xFF && (bytes[11].toInt() and 0xFF) == 0xFF) ||
                            ((bytes[8].toInt() and 0xFF) == 0xFF && (bytes[9].toInt() and 0xFF) == 0xFF && bytes[10].toInt() == 0 && bytes[11].toInt() == 0)
                        )
                if (isIpv4MappedOrCompatible) {
                    return isNonPublicIpv4Bytes(bytes.copyOfRange(12, 16))
                }
                false
            }
            else -> true
        }
    }

    private fun isNonPublicIpv4Bytes(bytes: ByteArray): Boolean {
        if (bytes.size != 4) return true
        val a = bytes[0].toInt() and 0xFF
        val b = bytes[1].toInt() and 0xFF
        val c = bytes[2].toInt() and 0xFF
        return when {
            a == 0 -> true
            a == 10 -> true
            a == 100 && b in 64..127 -> true
            a == 127 -> true
            a == 169 && b == 254 -> true
            a == 172 && b in 16..31 -> true
            a == 192 && b == 0 && (c == 0 || c == 2) -> true
            a == 192 && b == 168 -> true
            a == 198 && (b == 18 || b == 19) -> true
            a == 198 && b == 51 && c == 100 -> true
            a == 203 && b == 0 && c == 113 -> true
            a >= 224 -> true
            else -> false
        }
    }

    fun isDisallowedNonPublicHost(rawHost: String): Boolean {
        val cleaned = rawHost.trim()
            .removePrefix("[")
            .removeSuffix("]")
            .trimEnd('.')
            .lowercase(Locale.ROOT)
        if (cleaned.isBlank()) return true
        if (cleaned.contains('%')) return true
        if (cleaned == "localhost" ||
            cleaned.endsWith(".localhost") ||
            cleaned.endsWith(".local") ||
            cleaned.endsWith(".internal") ||
            cleaned.endsWith(".home.arpa") ||
            !cleaned.contains('.') && !cleaned.contains(':')
        ) {
            return true
        }
        if (cleaned.any { it.isWhitespace() || it.code < 0x20 }) return true

        if (cleaned.contains(':')) {
            val addr = runCatching { InetAddress.getByName(cleaned) }.getOrNull() ?: return true
            return isNonPublicInetAddress(addr)
        }

        // 零分配域名快路径：若最后一个标签（TLD，如 com / cn / net / org）包含 ASCII 字母，
        // 则一定不是十进制/十六进制/八进制数字 IPv4（如 127.0.0.1、0x7f.1、2130706433），直接放行避免每请求 split('.') 分配 List
        val lastDot = cleaned.lastIndexOf('.')
        if (lastDot > 0 && lastDot < cleaned.length - 1) {
            val tldFirst = cleaned[lastDot + 1]
            var hasNonHexLetterOrNonNumeric = tldFirst in 'g'..'z'
            if (!hasNonHexLetterOrNonNumeric && tldFirst in 'a'..'f') {
                // 如 .cn / .cc / .app / .dev / .com 等，不含 0x 前缀即必为字母 TLD
                hasNonHexLetterOrNonNumeric = true
            }
            if (hasNonHexLetterOrNonNumeric) {
                return false
            }
        }

        val ipv4Parts = cleaned.split('.')
        if (ipv4Parts.size == 4 &&
            ipv4Parts.all { part ->
                part.isNotEmpty() &&
                    part.all(Char::isDigit) &&
                    (part.length == 1 || !part.startsWith('0'))
            }
        ) {
            val octets = ipv4Parts.map { it.toIntOrNull() ?: return true }
            if (octets.any { it !in 0..255 }) return true
            val byteArr = byteArrayOf(
                octets[0].toByte(),
                octets[1].toByte(),
                octets[2].toByte(),
                octets[3].toByte()
            )
            return isNonPublicIpv4Bytes(byteArr)
        }

        if (ipv4Parts.all { part ->
                part.isNotEmpty() && (part.all(Char::isDigit) || part.startsWith("0x", ignoreCase = true))
            }
        ) {
            val canonical = "http://$cleaned/".toHttpUrlOrNull()?.host
            if (canonical != null && canonical != cleaned) {
                return isDisallowedNonPublicHost(canonical)
            }
            return true
        }

        return false
    }

    fun matchesDomainOrSubdomain(host: String, rootDomain: String): Boolean {
        val cleanHost = host.trim().trimEnd('.').lowercase(Locale.ROOT)
        val cleanRoot = rootDomain.trim().trimEnd('.').lowercase(Locale.ROOT)
        if (cleanHost.isBlank() || cleanRoot.isBlank()) return false
        return cleanHost == cleanRoot || cleanHost.endsWith(".$cleanRoot")
    }

    fun isTrustedKugouShareUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || trimmed.length > 4096) return false
        if (trimmed.any { it.code < 0x20 }) return false
        val parsed: HttpUrl = trimmed.toHttpUrlOrNull() ?: return false
        if (parsed.scheme != "http" && parsed.scheme != "https") return false
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return false
        val host = parsed.host.trimEnd('.').lowercase(Locale.ROOT)
        if (isDisallowedNonPublicHost(host)) return false
        if (host in TRUSTED_SHARE_EXACT_HOSTS) return true
        return TRUSTED_SHARE_ROOT_DOMAINS.any { root -> matchesDomainOrSubdomain(host, root) }
    }

    fun isSafeExternalMediaHttpUrl(url: HttpUrl, allowLoopbackForTest: Boolean = false): Boolean {
        if (url.scheme != "http" && url.scheme != "https") return false
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) return false
        val host = url.host.trimEnd('.').lowercase(Locale.ROOT)
        if (allowLoopbackForTest && (host == "127.0.0.1" || host == "localhost")) {
            return true
        }
        return !isDisallowedNonPublicHost(host)
    }

    fun isSafeExternalMediaUrl(rawUrl: String, allowLoopbackForTest: Boolean = false): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || trimmed.length > 4096) return false
        if (trimmed.any { it.code < 0x20 }) return false
        val parsed = trimmed.toHttpUrlOrNull() ?: return false
        return isSafeExternalMediaHttpUrl(parsed, allowLoopbackForTest = allowLoopbackForTest)
    }

    @Throws(IOException::class)
    fun executeSafeExternalMediaGet(
        baseClient: OkHttpClient,
        initialUrl: String,
        headers: Map<String, String> = emptyMap(),
        maxRedirects: Int = 5,
        allowEntryLoopbackForTest: Boolean = false,
        onCallCreated: ((Call) -> Unit)? = null
    ): Response {
        val safeHopsClient = obtainSafeHopsClient(baseClient, allowEntryLoopbackForTest)
        var currentUrl = initialUrl.trim()
        var currentHeaders = headers
        for (hop in 0..maxRedirects) {
            val allowThisHopLoopback = allowEntryLoopbackForTest && hop == 0
            if (!isSafeExternalMediaUrl(currentUrl, allowLoopbackForTest = allowThisHopLoopback)) {
                throw SecurityException("已拦截指向非公网或不安全地址的外部媒体请求: $currentUrl")
            }
            val reqBuilder = Request.Builder().url(currentUrl).get()
            for ((k, v) in currentHeaders) {
                reqBuilder.header(k, v)
            }
            val call = safeHopsClient.newCall(reqBuilder.build())
            onCallCreated?.invoke(call)
            val resp = call.execute()
            if (resp.code == 301 || resp.code == 302 || resp.code == 303 || resp.code == 307 || resp.code == 308) {
                val loc = resp.header("Location")?.trim().orEmpty()
                if (loc.isEmpty()) {
                    return resp
                }
                val fromHttpUrl = resp.request.url
                val resolvedNextUrl = fromHttpUrl.resolve(loc)
                val resolvedNext = resolvedNextUrl?.toString()
                resp.close()
                if (resolvedNextUrl == null || resolvedNext.isNullOrBlank()) {
                    throw SecurityException("外部媒体重定向目标无效: $loc")
                }
                if (!isSafeExternalMediaUrl(resolvedNext, allowLoopbackForTest = false)) {
                    throw SecurityException("已拦截指向内网或不受信任地址的外部媒体重定向: $resolvedNext")
                }
                currentHeaders = stripSensitiveHeadersOnRedirect(currentHeaders, fromHttpUrl, resolvedNextUrl)
                currentUrl = resolvedNext
                continue
            }
            return resp
        }
        throw IOException("外部媒体重定向跳数超过安全上限 ($maxRedirects)")
    }

    fun isSafeBrowserHttpUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || trimmed.length > 4096) return false
        if (trimmed.any { it.code < 0x20 }) return false
        val parsed = trimmed.toHttpUrlOrNull() ?: return false
        if (parsed.scheme != "https" && parsed.scheme != "http") return false
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return false
        return !isDisallowedNonPublicHost(parsed.host)
    }

    fun sanitizeUpdateDownloadUrl(
        candidateUrl: String?,
        normalizedTag: String,
        repoOwner: String = "reneryi7",
        repoName: String = "BreezeMusic-Android"
    ): String {
        val safeTag = normalizedTag.trim()
            .replace(SAFE_TAG_CLEAN_REGEX, "")
            .ifBlank { "latest" }
        val fallbackReleaseUrl = if (safeTag == "latest") {
            "https://github.com/$repoOwner/$repoName/releases/latest"
        } else {
            "https://github.com/$repoOwner/$repoName/releases/tag/$safeTag"
        }
        val raw = candidateUrl?.trim().orEmpty()
        if (raw.isEmpty() || raw.length > 2048 || raw.any { it.code < 0x20 } || raw.contains('\\')) {
            return fallbackReleaseUrl
        }
        val parsed = raw.toHttpUrlOrNull() ?: return fallbackReleaseUrl
        if (parsed.scheme != "https") return fallbackReleaseUrl
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return fallbackReleaseUrl
        val host = parsed.host.trimEnd('.').lowercase(Locale.ROOT)
        if (host !in TRUSTED_GITHUB_WEB_HOSTS) {
            return fallbackReleaseUrl
        }
        val normalizedPath = parsed.encodedPath.lowercase(Locale.ROOT)
        if (normalizedPath.contains("%2e") || normalizedPath.contains("%2f") || normalizedPath.contains("%5c")) {
            return fallbackReleaseUrl
        }
        if (".." in parsed.pathSegments || "." in parsed.pathSegments) {
            return fallbackReleaseUrl
        }
        val requiredReleasesPrefix = "/${repoOwner.lowercase(Locale.ROOT)}/${repoName.lowercase(Locale.ROOT)}/releases/"
        if (!normalizedPath.startsWith(requiredReleasesPrefix)) {
            return fallbackReleaseUrl
        }
        return parsed.toString()
    }

    fun isSafeUpdateProbeHopUrl(rawUrl: String, requireGitHubOfficialHost: Boolean = false): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty() || trimmed.length > 2048 || trimmed.any { it.code < 0x20 }) return false
        val parsed = trimmed.toHttpUrlOrNull() ?: return false
        if (parsed.scheme != "https") return false
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return false
        val host = parsed.host.trimEnd('.').lowercase(Locale.ROOT)
        if (isDisallowedNonPublicHost(host)) return false
        if (requireGitHubOfficialHost && host !in TRUSTED_GITHUB_UPDATE_API_HOSTS) return false
        return true
    }

    @Throws(IOException::class)
    fun executeSafeHttpsUpdateGet(
        baseClient: OkHttpClient,
        initialUrl: String,
        headers: Map<String, String> = emptyMap(),
        requireGitHubOfficialHost: Boolean = false,
        maxRedirects: Int = 4,
        onCallCreated: ((Call) -> Unit)? = null
    ): Response {
        val noRedirectClient = obtainSafeHopsClient(baseClient, allowEntryLoopbackForTest = false)
        var currentUrl = initialUrl.trim()
        var currentHeaders = headers
        for (hop in 0..maxRedirects) {
            if (!isSafeUpdateProbeHopUrl(currentUrl, requireGitHubOfficialHost = requireGitHubOfficialHost)) {
                throw SecurityException("已拦截不安全的更新探测地址: $currentUrl")
            }
            val reqBuilder = Request.Builder().url(currentUrl).get()
            for ((k, v) in currentHeaders) {
                reqBuilder.header(k, v)
            }
            val call = noRedirectClient.newCall(reqBuilder.build())
            onCallCreated?.invoke(call)
            val resp = call.execute()
            if (resp.code in setOf(301, 302, 303, 307, 308)) {
                val loc = resp.header("Location")?.trim().orEmpty()
                if (loc.isEmpty()) return resp
                val fromHttpUrl = resp.request.url
                val nextHttpUrl = fromHttpUrl.resolve(loc)
                val nextUrl = nextHttpUrl?.toString()
                resp.close()
                if (nextHttpUrl == null || nextUrl.isNullOrBlank() ||
                    !isSafeUpdateProbeHopUrl(nextUrl, requireGitHubOfficialHost = requireGitHubOfficialHost)
                ) {
                    throw SecurityException("已拦截不安全的更新重定向目标: $loc")
                }
                currentHeaders = stripSensitiveHeadersOnRedirect(currentHeaders, fromHttpUrl, nextHttpUrl)
                currentUrl = nextUrl
                continue
            }
            return resp
        }
        throw IOException("更新探测重定向跳数超过安全上限 ($maxRedirects)")
    }

    fun encodeSafeNavSegment(raw: String?, fallback: String = "0"): String {
        val cleaned = raw?.trim().orEmpty()
            .filter { it.code >= 0x20 && it != '\u007f' }
            .take(256)
        if (cleaned.isEmpty()) return fallback
        return runCatching {
            java.net.URLEncoder.encode(cleaned, "UTF-8")
                .replace("+", "%20")
                .ifBlank { fallback }
        }.getOrDefault(fallback)
    }
}
