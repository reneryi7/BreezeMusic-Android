package com.concept.music.data.kugou

import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionType
import com.concept.music.util.SecurityGuards
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.SecureRandom
import java.time.Clock
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.temporal.ChronoField
import java.util.Base64
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

interface QqQrAuthGateway {
    suspend fun createQqQr(): QqQrSession
    suspend fun pollQqQr(session: QqQrSession): QqQrPollResult
}

/**
 * 酷狗概念版 QQ 扫码登录独立 OAuth 安全网关（纯 Kotlin 端侧直连，零后端、零硬编码 AppSecret）。
 * 对齐 MakcRe/KuGouMusicApi module/login_qq_qr_create.js & login_qq_qr_check.js：
 * 1. 使用独立 OkHttpClient，不放宽酷狗主网关 (NetworkClientProvider) 的 *.kugou.com 凭据隔离边界；
 * 2. 严格白名单限制仅可访问受信任的 QQ OAuth HTTPS 域名，禁用自动跳转并逐跳防 SSRF；
 * 3. 会话 Cookie 仅在单次扫码内存态流转，绝不持久化，绝不附带酷狗内部 Header（dfid/mid/kg-*）与 Token。
 */
class DirectQqQrAuthGateway(
    client: OkHttpClient? = null,
    private val clock: Clock = Clock.systemUTC(),
    private val mAuthorizeBaseUrl: String = DEFAULT_M_AUTHORIZE_BASE_URL,
    private val ptLoginBaseUrl: String = DEFAULT_PT_LOGIN_BASE_URL,
    private val allowLoopbackForTest: Boolean = false
) : QqQrAuthGateway {
    private val httpClient: OkHttpClient by lazy { client ?: defaultQqOAuthClient }

    companion object {
        const val QQ_LITE_APP_ID = "101706348"
        const val KUGOU_APK_SIG_MD5 = "fe4a24d80fcf253a00676a808f62c2c6"
        const val PT_LOGIN_APP_ID = "716027609"
        const val PT_LOGIN_DAID = "381"
        const val DEFAULT_M_AUTHORIZE_BASE_URL = "https://openmobile.qq.com"
        const val DEFAULT_PT_LOGIN_BASE_URL = "https://xui.ptlogin2.qq.com"
        const val MOBILE_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

        private const val MAX_QR_IMAGE_BYTES = 1024 * 1024
        private const val MAX_REDIRECT_HOPS = 10
        private const val QR_TTL_SECONDS = 180L

        private val ALLOWED_QQ_OAUTH_PARENT_DOMAINS = setOf(
            "openmobile.qq.com",
            "ptlogin2.qq.com",
            "graph.qq.com",
            "connect.qq.com"
        )

        private val SRC_URL_REGEX by lazy { Regex("""src\s*=\s*"([^"]+)"""") }
        private val HEX_ESCAPE_REGEX by lazy { Regex("""\\x([0-9A-Fa-f]{2})""") }
        private val URL_OPENID_REGEX by lazy { Regex("""(?:[?&#]|^)openid=([^&#\s]+)""", RegexOption.IGNORE_CASE) }
        private val URL_ACCESS_TOKEN_REGEX by lazy { Regex("""(?:[?&#]|^)access_token=([^&#\s]+)""", RegexOption.IGNORE_CASE) }
        private val BODY_OPENID_REGEX by lazy { Regex("""openid["']?\s*[:=]\s*["']?([A-Za-z0-9_%\-]+)""", RegexOption.IGNORE_CASE) }
        private val BODY_ACCESS_TOKEN_REGEX by lazy { Regex("""access_token["']?\s*[:=]\s*["']?([A-Za-z0-9_%\-]+)""", RegexOption.IGNORE_CASE) }
        private val CUSTOM_SCHEME_REGEX by lazy { Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*://""") }

        private val COOKIE_ZONED_DATE_FORMATTERS: List<DateTimeFormatter> by lazy {
            listOf(
                DateTimeFormatter.RFC_1123_DATE_TIME,
                DateTimeFormatterBuilder().parseCaseInsensitive()
                    .appendPattern("EEE, dd-MMM-yyyy HH:mm:ss zzz").toFormatter(Locale.US),
                DateTimeFormatterBuilder().parseCaseInsensitive()
                    .appendPattern("EEEE, dd-MMM-yyyy HH:mm:ss zzz").toFormatter(Locale.US),
                DateTimeFormatterBuilder().parseCaseInsensitive()
                    .appendPattern("EEE, dd-MMM-")
                    .appendValueReduced(ChronoField.YEAR, 2, 2, 1970)
                    .appendPattern(" HH:mm:ss zzz").toFormatter(Locale.US),
                DateTimeFormatterBuilder().parseCaseInsensitive()
                    .appendPattern("EEEE, dd-MMM-")
                    .appendValueReduced(ChronoField.YEAR, 2, 2, 1970)
                    .appendPattern(" HH:mm:ss zzz").toFormatter(Locale.US),
                DateTimeFormatterBuilder().parseCaseInsensitive()
                    .appendPattern("EEE, d MMM yyyy HH:mm:ss zzz").toFormatter(Locale.US)
            )
        }
        private val COOKIE_ASCTIME_FORMATTER: DateTimeFormatter by lazy {
            DateTimeFormatterBuilder().parseCaseInsensitive()
                .appendPattern("EEE MMM ")
                .padNext(2)
                .appendValue(ChronoField.DAY_OF_MONTH)
                .appendPattern(" HH:mm:ss yyyy")
                .toFormatter(Locale.US)
        }

        internal data class ScopedCookie(
            val name: String,
            val value: String,
            val domain: String,
            val hostOnly: Boolean,
            val path: String,
            val expiresAtMs: Long? = null,
            val secure: Boolean = false
        )

        private val secureRandom by lazy { SecureRandom() }

        internal val defaultQqOAuthClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .dns(NetworkClientProvider.safeTransportDns)
                .followRedirects(false)
                .followSslRedirects(false)
                .connectionPool(NetworkClientProvider.sharedConnectionPool)
                .dispatcher(NetworkClientProvider.sharedDispatcher)
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(20, TimeUnit.SECONDS)
                .callTimeout(25, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
        }

        /**
         * 校验 QQ OAuth 目标链接是否严格位于受信任的腾讯 OAuth HTTPS 域名白名单内（防 SSRF / 凭据跨域外泄）。
         */
        fun isAllowedQqOAuthUrl(rawUrl: String, allowLoopbackForTest: Boolean = false): Boolean {
            val trimmed = rawUrl.trim()
            if (trimmed.isEmpty() || trimmed.length > 8192) return false
            if (trimmed.any { it.code < 0x20 }) return false
            val parsed = trimmed.toHttpUrlOrNull() ?: return false
            if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return false
            val host = parsed.host.trimEnd('.').lowercase(Locale.ROOT)
            if (allowLoopbackForTest && NetworkClientProvider.isLocalLoopbackOrJvmMockHost(host)) {
                return parsed.scheme == "http" || parsed.scheme == "https"
            }
            if (parsed.scheme != "https") return false
            if (SecurityGuards.isDisallowedNonPublicHost(host)) return false
            return ALLOWED_QQ_OAUTH_PARENT_DOMAINS.any { parent ->
                SecurityGuards.matchesDomainOrSubdomain(host, parent)
            }
        }

        internal fun normalizeQqHopUrl(rawUrl: String, allowLoopbackForTest: Boolean = false): String {
            val trimmed = rawUrl.trim()
            val withScheme = when {
                trimmed.startsWith("//") -> "https:$trimmed"
                trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true) -> trimmed
                CUSTOM_SCHEME_REGEX.containsMatchIn(trimmed) -> trimmed
                else -> "https://$trimmed"
            }
            if (!allowLoopbackForTest && withScheme.startsWith("http://", ignoreCase = true)) {
                val parsed = withScheme.toHttpUrlOrNull()
                val host = parsed?.host?.trimEnd('.')?.lowercase(Locale.ROOT).orEmpty()
                if (ALLOWED_QQ_OAUTH_PARENT_DOMAINS.any { SecurityGuards.matchesDomainOrSubdomain(host, it) }) {
                    return "https://" + withScheme.substring(7)
                }
            }
            return withScheme
        }

        internal fun encodeUriComponent(value: String): String {
            return URLEncoder.encode(value, "UTF-8")
                .replace("+", "%20")
                .replace("%21", "!")
                .replace("%27", "'")
                .replace("%28", "(")
                .replace("%29", ")")
                .replace("%7E", "~")
        }

        /**
         * O(n) 线性状态机解析 `ptuiCB('code','...','redirectUrl','...','msg',...)` 参数列表，
         * 替代原先含交替回溯的正则，根除长响应在 ART 正则引擎上的 StackOverflowError。
         */
        internal fun parsePtuiCallback(body: String): List<String>? {
            val prefix = "ptuiCB("
            val startIdx = body.indexOf(prefix)
            if (startIdx < 0) return null

            val parts = ArrayList<String>(8)
            var i = startIdx + prefix.length
            val len = body.length
            var closed = false

            while (i < len) {
                val ch = body[i]
                when {
                    ch.isWhitespace() || ch == ',' -> i++
                    ch == ')' -> {
                        closed = true
                        break
                    }
                    ch == '\'' || ch == '"' -> {
                        val quote = ch
                        i++
                        val sb = StringBuilder()
                        var terminated = false
                        while (i < len) {
                            val c = body[i]
                            if (c == '\\' && i + 1 < len) {
                                val next = body[i + 1]
                                if (next == quote || next == '\\') {
                                    sb.append(next)
                                } else {
                                    sb.append(c).append(next)
                                }
                                i += 2
                            } else if (c == quote) {
                                i++
                                terminated = true
                                break
                            } else {
                                sb.append(c)
                                i++
                            }
                        }
                        if (!terminated) return null
                        parts.add(sb.toString())
                    }
                    else -> {
                        // 跳过非引号字面量参数（如裸数字/布尔值）直到分隔符或右括号
                        while (i < len && body[i] != ',' && body[i] != ')' && body[i] != '\'' && body[i] != '"') {
                            i++
                        }
                    }
                }
            }
            if (!closed) return null
            return parts.takeIf { it.size >= 5 }
        }

        internal fun extractCredentialFromUrl(rawUrl: String): QqOAuthCredential? {
            if (rawUrl.isBlank()) return null
            val openId = URL_OPENID_REGEX.find(rawUrl)?.groupValues?.getOrNull(1)?.let(::safeUrlDecode)?.takeIf { it.isNotBlank() }
            val accessToken = URL_ACCESS_TOKEN_REGEX.find(rawUrl)?.groupValues?.getOrNull(1)?.let(::safeUrlDecode)?.takeIf { it.isNotBlank() }
            return if (openId != null && accessToken != null) QqOAuthCredential(openId, accessToken) else null
        }

        internal fun extractCredentialFromText(text: String): QqOAuthCredential? {
            if (text.isBlank()) return null
            val openId = BODY_OPENID_REGEX.find(text)?.groupValues?.getOrNull(1)?.let(::safeUrlDecode)?.takeIf { it.isNotBlank() }
            val accessToken = BODY_ACCESS_TOKEN_REGEX.find(text)?.groupValues?.getOrNull(1)?.let(::safeUrlDecode)?.takeIf { it.isNotBlank() }
            return if (openId != null && accessToken != null) QqOAuthCredential(openId, accessToken) else null
        }

        private fun safeUrlDecode(raw: String): String =
            runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw).trim()

        private fun decodeEscapedJsUrl(raw: String): String {
            val hexDecoded = HEX_ESCAPE_REGEX.replace(raw) { m ->
                m.groupValues[1].toInt(16).toChar().toString()
            }
            return hexDecoded.replace("&amp;", "&").trim()
        }

        private fun isIpLiteralHost(host: String): Boolean {
            if (host.contains(':')) return true
            if (host.isEmpty() || !host.contains('.')) return false
            return host.all { it in '0'..'9' || it == '.' }
        }

        private fun defaultCookiePath(encodedPath: String): String {
            if (encodedPath.isEmpty() || !encodedPath.startsWith("/")) return "/"
            val lastSlash = encodedPath.lastIndexOf('/')
            return if (lastSlash <= 0) "/" else encodedPath.substring(0, lastSlash)
        }

        private fun parseHttpDateMillis(raw: String): Long? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            for (formatter in COOKIE_ZONED_DATE_FORMATTERS) {
                runCatching {
                    ZonedDateTime.parse(trimmed, formatter).toInstant().toEpochMilli()
                }.getOrNull()?.let { return it }
            }
            return runCatching {
                LocalDateTime.parse(trimmed, COOKIE_ASCTIME_FORMATTER)
                    .toInstant(ZoneOffset.UTC)
                    .toEpochMilli()
            }.getOrNull()
        }

        private fun cookieDomainMatches(targetHost: String, cookieDomain: String, hostOnly: Boolean): Boolean {
            if (hostOnly) return targetHost == cookieDomain
            return targetHost == cookieDomain || targetHost.endsWith(".$cookieDomain")
        }

        private fun cookiePathMatches(targetPath: String, cookiePath: String): Boolean {
            val reqPath = targetPath.ifEmpty { "/" }
            if (reqPath == cookiePath) return true
            if (!reqPath.startsWith(cookiePath)) return false
            return cookiePath.endsWith("/") || (reqPath.length > cookiePath.length && reqPath[cookiePath.length] == '/')
        }

        internal fun mergeCookies(
            target: MutableList<ScopedCookie>,
            setCookieHeaders: List<String>,
            responseUrl: HttpUrl,
            nowMs: Long
        ) {
            val requestHost = responseUrl.host.trimEnd('.').lowercase(Locale.ROOT)
            val requestIsIp = isIpLiteralHost(requestHost)
            val defaultPath = defaultCookiePath(responseUrl.encodedPath)

            for (header in setCookieHeaders) {
                val segments = header.split(';')
                if (segments.isEmpty()) continue
                val pair = segments[0].trim()
                val eq = pair.indexOf('=')
                if (eq <= 0) continue
                val key = pair.substring(0, eq).trim()
                val value = pair.substring(eq + 1).trim()
                if (key.isEmpty()) continue

                var domain = requestHost
                var hostOnly = true
                var path = defaultPath
                var expiresAtMs: Long? = null
                var hasMaxAge = false
                var expiredOrDeleted = value.isEmpty()
                var secure = false
                var rejectedDomain = false

                for (idx in 1 until segments.size) {
                    val attr = segments[idx].trim()
                    if (attr.isEmpty()) continue
                    val attrEq = attr.indexOf('=')
                    val attrName = (if (attrEq >= 0) attr.substring(0, attrEq) else attr).trim().lowercase(Locale.ROOT)
                    val attrVal = if (attrEq >= 0) attr.substring(attrEq + 1).trim() else ""

                    when (attrName) {
                        "domain" -> {
                            val normalizedDomain = attrVal.trimStart('.').trimEnd('.').lowercase(Locale.ROOT)
                            if (normalizedDomain.isNotEmpty()) {
                                if (requestIsIp) {
                                    if (normalizedDomain != requestHost) {
                                        rejectedDomain = true
                                    } else {
                                        domain = requestHost
                                        hostOnly = true
                                    }
                                } else {
                                    val matchesOrigin = requestHost == normalizedDomain ||
                                        requestHost.endsWith(".$normalizedDomain")
                                    val isBarePublicTld = !normalizedDomain.contains('.') && requestHost != normalizedDomain
                                    if (!matchesOrigin || isBarePublicTld) {
                                        rejectedDomain = true
                                    } else {
                                        domain = normalizedDomain
                                        hostOnly = false
                                    }
                                }
                            }
                        }
                        "path" -> {
                            if (attrVal.startsWith("/")) {
                                path = attrVal
                            }
                        }
                        "max-age" -> {
                            val secs = attrVal.toLongOrNull()
                            if (secs != null) {
                                hasMaxAge = true
                                if (secs <= 0L) {
                                    expiredOrDeleted = true
                                    expiresAtMs = nowMs - 1L
                                } else {
                                    val maxDeltaSec = (Long.MAX_VALUE - nowMs).coerceAtLeast(0L) / 1000L
                                    expiresAtMs = if (secs >= maxDeltaSec) Long.MAX_VALUE else nowMs + secs * 1000L
                                }
                            }
                        }
                        "expires" -> {
                            if (!hasMaxAge) {
                                val parsedExp = parseHttpDateMillis(attrVal)
                                if (parsedExp != null) {
                                    expiresAtMs = parsedExp
                                    if (parsedExp <= nowMs) {
                                        expiredOrDeleted = true
                                    }
                                }
                            }
                        }
                        "secure" -> {
                            secure = true
                        }
                    }
                }

                if (rejectedDomain) continue

                target.removeAll { existing ->
                    existing.name == key && existing.domain == domain && existing.path == path
                }
                if (!expiredOrDeleted) {
                    target.add(
                        ScopedCookie(
                            name = key,
                            value = value,
                            domain = domain,
                            hostOnly = hostOnly,
                            path = path,
                            expiresAtMs = expiresAtMs,
                            secure = secure
                        )
                    )
                }
            }
        }

        internal fun matchingCookiesForUrl(
            cookies: List<ScopedCookie>,
            targetUrl: HttpUrl,
            nowMs: Long,
            allowLoopbackForTest: Boolean
        ): List<ScopedCookie> {
            val targetHost = targetUrl.host.trimEnd('.').lowercase(Locale.ROOT)
            val targetPath = targetUrl.encodedPath.ifEmpty { "/" }
            val allowInsecureSecureFlag = allowLoopbackForTest && NetworkClientProvider.isLocalLoopbackOrJvmMockHost(targetHost)

            return cookies.filter { cookie ->
                if (cookie.name.isBlank() || cookie.value.isBlank()) return@filter false
                if (cookie.expiresAtMs != null && cookie.expiresAtMs <= nowMs) return@filter false
                if (cookie.secure && !targetUrl.isHttps && !allowInsecureSecureFlag) return@filter false
                if (!cookieDomainMatches(targetHost, cookie.domain, cookie.hostOnly)) return@filter false
                cookiePathMatches(targetPath, cookie.path)
            }.sortedByDescending { it.path.length }
        }

        internal fun formatCookieHeader(
            cookies: List<ScopedCookie>,
            targetUrl: HttpUrl,
            nowMs: Long,
            allowLoopbackForTest: Boolean
        ): String = matchingCookiesForUrl(cookies, targetUrl, nowMs, allowLoopbackForTest)
            .joinToString("; ") { "${it.name}=${it.value}" }

        private fun latestCookieValue(
            cookies: List<ScopedCookie>,
            name: String,
            targetUrl: HttpUrl,
            nowMs: Long,
            allowLoopbackForTest: Boolean
        ): String = matchingCookiesForUrl(cookies, targetUrl, nowMs, allowLoopbackForTest)
            .firstOrNull { it.name == name }
            ?.value
            .orEmpty()

        private fun exportCookieMap(
            cookies: List<ScopedCookie>,
            targetUrl: HttpUrl,
            nowMs: Long,
            allowLoopbackForTest: Boolean
        ): LinkedHashMap<String, String> {
            val map = LinkedHashMap<String, String>()
            for (cookie in matchingCookiesForUrl(cookies, targetUrl, nowMs, allowLoopbackForTest)) {
                map.putIfAbsent(cookie.name, cookie.value)
            }
            return map
        }

        private fun seedScopedCookies(
            seed: Map<String, String>,
            baseUrl: HttpUrl
        ): MutableList<ScopedCookie> {
            val host = baseUrl.host.trimEnd('.').lowercase(Locale.ROOT)
            val list = ArrayList<ScopedCookie>(seed.size + 2)
            for ((k, v) in seed) {
                if (k.isNotBlank() && v.isNotBlank()) {
                    list.add(
                        ScopedCookie(
                            name = k,
                            value = v,
                            domain = host,
                            hostOnly = true,
                            path = "/"
                        )
                    )
                }
            }
            return list
        }

        private fun nextRandomDecimal(): String = "%.16f".format(Locale.US, secureRandom.nextDouble())
    }

    private data class RawHttpResponse(
        val code: Int,
        val bytes: ByteArray,
        val setCookies: List<String>,
        val location: String?,
        val requestUrl: String
    ) {
        fun utf8(): String = if (bytes.isEmpty()) "" else String(bytes, Charsets.UTF_8)
    }

    override suspend fun createQqQr(): QqQrSession = withContext(Dispatchers.IO) {
        ensureNetworkPermission()
        val timeSec = clock.instant().epochSecond
        val sign = KugouSigner.md5("${KUGOU_APK_SIG_MD5}_$timeSec")

        val authorizeUrl = mAuthorizeBaseUrl.toHttpUrl().newBuilder()
            .addPathSegments("oauth2.0/m_authorize")
            .addQueryParameter("cancel_display", "1")
            .addQueryParameter("sdkp", "a")
            .addQueryParameter("display", "mobile")
            .addQueryParameter("format", "json")
            .addQueryParameter("sign", sign)
            .addQueryParameter("sdkv", "3.5.11.lite")
            .addQueryParameter("response_type", "token")
            .addQueryParameter("status_os", "11")
            .addQueryParameter("client_id", QQ_LITE_APP_ID)
            .addQueryParameter("switch", "1")
            .addQueryParameter("status_version", "30")
            .addQueryParameter("show_download_ui", "true")
            .addQueryParameter("pf", "openmobile_android")
            .addQueryParameter("scope", "all")
            .addQueryParameter("compat_v", "1")
            .addQueryParameter("status_machine", "MEIZU+18+Pro")
            .addQueryParameter("style", "qr")
            .addQueryParameter("time", timeSec.toString())
            .addQueryParameter("redirect_uri", "auth://tauth.qq.com/")
            .build()
            .toString()

        val authResp = executeGet(
            url = authorizeUrl,
            headers = mapOf(
                "User-Agent" to MOBILE_USER_AGENT,
                "Referer" to "$DEFAULT_PT_LOGIN_BASE_URL/"
            ),
            maxBytes = SecurityGuards.MAX_SHARE_HTML_BYTES
        )
        val authHtml = authResp.utf8()
        val srcRaw = SRC_URL_REGEX.find(authHtml)?.groupValues?.getOrNull(1)
            ?: throw IOException("QQ 登录初始化异常，未找到 xlogin 地址")
        val xloginUrl = normalizeQqHopUrl(decodeEscapedJsUrl(srcRaw), allowLoopbackForTest)
        if (!isAllowedQqOAuthUrl(xloginUrl, allowLoopbackForTest)) {
            throw SecurityException("已拦截不受信任的 QQ xlogin 地址: $xloginUrl")
        }
        val xloginQuery = xloginUrl.substringAfter('?', "")
        if (xloginQuery.isBlank()) {
            throw IOException("QQ 登录初始化异常，xlogin 参数缺失")
        }

        val cookies = ArrayList<ScopedCookie>()
        mergeCookies(cookies, authResp.setCookies, authResp.requestUrl.toHttpUrl(), clock.millis())

        val xloginHttpUrl = xloginUrl.toHttpUrl()
        val xloginResp = executeGet(
            url = xloginUrl,
            headers = buildMap {
                put("User-Agent", MOBILE_USER_AGENT)
                put("Referer", "$DEFAULT_PT_LOGIN_BASE_URL/")
                val c = formatCookieHeader(cookies, xloginHttpUrl, clock.millis(), allowLoopbackForTest)
                if (c.isNotEmpty()) put("Cookie", c)
            },
            maxBytes = SecurityGuards.MAX_SHARE_HTML_BYTES
        )
        mergeCookies(cookies, xloginResp.setCookies, xloginResp.requestUrl.toHttpUrl(), clock.millis())

        val qrShowHttpUrl = ptLoginBaseUrl.toHttpUrl().newBuilder()
            .addPathSegments("ssl/ptqrshow")
            .addQueryParameter("s", "8")
            .addQueryParameter("e", "0")
            .addQueryParameter("appid", PT_LOGIN_APP_ID)
            .addQueryParameter("type", "0")
            .addQueryParameter("t", nextRandomDecimal())
            .addQueryParameter("daid", PT_LOGIN_DAID)
            .addQueryParameter("pt_3rd_aid", QQ_LITE_APP_ID)
            .build()
        val qrShowUrl = qrShowHttpUrl.toString()

        val ptLoginSig = latestCookieValue(cookies, "pt_login_sig", qrShowHttpUrl, clock.millis(), allowLoopbackForTest)
        if (ptLoginSig.isBlank()) {
            throw IOException("QQ 登录初始化失败，未获取到 pt_login_sig")
        }

        val qrResp = executeGet(
            url = qrShowUrl,
            headers = buildMap {
                put("User-Agent", MOBILE_USER_AGENT)
                put("Referer", xloginUrl)
                val c = formatCookieHeader(cookies, qrShowHttpUrl, clock.millis(), allowLoopbackForTest)
                if (c.isNotEmpty()) put("Cookie", c)
            },
            maxBytes = MAX_QR_IMAGE_BYTES
        )
        val qrRespUrl = qrResp.requestUrl.toHttpUrl()
        mergeCookies(cookies, qrResp.setCookies, qrRespUrl, clock.millis())
        val qrsig = latestCookieValue(cookies, "qrsig", qrRespUrl, clock.millis(), allowLoopbackForTest)
        if (qrsig.isBlank()) {
            throw IOException("QQ 二维码生成失败，未获取到 qrsig")
        }
        if (qrResp.bytes.isEmpty() || !SecurityGuards.isSafeImagePayload(qrResp.bytes, maxBytes = MAX_QR_IMAGE_BYTES, maxDimensionPx = 2048)) {
            throw IOException("QQ 二维码图片数据异常")
        }

        val ptQrToken = KugouSigner.hash33(qrsig)
        val imageBase64 = Base64.getEncoder().encodeToString(qrResp.bytes)
        val exportedCookies = exportCookieMap(cookies, qrRespUrl, clock.millis(), allowLoopbackForTest)
        QqQrSession(
            imageUrl = "data:image/png;base64,$imageBase64",
            expiresAt = clock.millis() + QR_TTL_SECONDS * 1000L,
            qrsig = qrsig,
            ptQrToken = ptQrToken,
            ptLoginSig = ptLoginSig,
            ptOpenLoginData = xloginQuery,
            xloginUrl = xloginUrl,
            cookies = exportedCookies
        )
    }

    override suspend fun pollQqQr(session: QqQrSession): QqQrPollResult = withContext(Dispatchers.IO) {
        ensureNetworkPermission()
        val pollHttpUrl = ptLoginBaseUrl.toHttpUrl().newBuilder()
            .addPathSegments("ssl/ptqrlogin")
            .addEncodedQueryParameter("u1", encodeUriComponent("http://connect.qq.com"))
            .addQueryParameter("from_ui", "1")
            .addQueryParameter("type", "1")
            .addQueryParameter("ptlang", "2052")
            .addQueryParameter("ptqrtoken", session.ptQrToken.toString())
            .addQueryParameter("daid", PT_LOGIN_DAID)
            .addQueryParameter("aid", PT_LOGIN_APP_ID)
            .addQueryParameter("pt_3rd_aid", QQ_LITE_APP_ID)
            .addEncodedQueryParameter("pt_openlogin_data", encodeUriComponent(session.ptOpenLoginData))
            .addQueryParameter("device", "2")
            .addQueryParameter("ptopt", "1")
            .addQueryParameter("pt_uistyle", "35")
            .addQueryParameter("jsver", "v1.36.0")
            .addEncodedQueryParameter("login_sig", encodeUriComponent(session.ptLoginSig))
            .addQueryParameter("r", nextRandomDecimal())
            .build()
        val pollUrl = pollHttpUrl.toString()

        val seedMap = LinkedHashMap(session.cookies)
        if (session.ptLoginSig.isNotBlank() && seedMap["pt_login_sig"].isNullOrBlank()) {
            seedMap["pt_login_sig"] = session.ptLoginSig
        }
        if (session.qrsig.isNotBlank() && seedMap["qrsig"].isNullOrBlank()) {
            seedMap["qrsig"] = session.qrsig
        }
        val cookies = seedScopedCookies(seedMap, pollHttpUrl)

        val pollResp = executeGet(
            url = pollUrl,
            headers = buildMap {
                put("User-Agent", MOBILE_USER_AGENT)
                put("Referer", session.xloginUrl.ifBlank { "$DEFAULT_PT_LOGIN_BASE_URL/" })
                val c = formatCookieHeader(cookies, pollHttpUrl, clock.millis(), allowLoopbackForTest)
                if (c.isNotEmpty()) put("Cookie", c)
            },
            maxBytes = SecurityGuards.MAX_SHARE_HTML_BYTES
        )
        val pollRespUrl = pollResp.requestUrl.toHttpUrl()
        mergeCookies(cookies, pollResp.setCookies, pollRespUrl, clock.millis())

        val parts = parsePtuiCallback(pollResp.utf8())
            ?: throw IOException("QQ 扫码状态响应解析失败")
        val code = parts[0].trim()
        val redirectUrl = parts[2].trim()
        val msg = parts[4].trim()

        when (code) {
            "66" -> QqQrPollResult.Waiting(exportCookieMap(cookies, pollRespUrl, clock.millis(), allowLoopbackForTest))
            "67" -> QqQrPollResult.Scanned(
                updatedCookies = exportCookieMap(cookies, pollRespUrl, clock.millis(), allowLoopbackForTest),
                message = msg.ifBlank { "已扫码，请在手机 QQ 上确认登录" }
            )
            "65" -> QqQrPollResult.Expired(msg.ifBlank { "二维码已失效，请重新生成" })
            "68" -> QqQrPollResult.Refused(msg.ifBlank { "已取消 QQ 登录，可重新生成二维码" })
            "0" -> {
                val credential = resolveOAuthCredential(
                    initialUrl = redirectUrl,
                    initialCookies = cookies,
                    referer = session.xloginUrl.ifBlank { "$DEFAULT_PT_LOGIN_BASE_URL/" }
                ) ?: throw IOException("QQ 授权成功，但未获取到 openid 或 access_token")
                QqQrPollResult.Authorized(credential)
            }
            else -> QqQrPollResult.Failed(code, msg.ifBlank { "QQ 扫码状态异常（$code）" })
        }
    }

    private suspend fun resolveOAuthCredential(
        initialUrl: String,
        initialCookies: List<ScopedCookie>,
        referer: String
    ): QqOAuthCredential? {
        extractCredentialFromUrl(initialUrl)?.let { return it }
        if (initialUrl.isBlank()) return null

        val hopCookies = ArrayList(initialCookies)
        var currentUrl = normalizeQqHopUrl(initialUrl, allowLoopbackForTest)
        var currentReferer = referer

        for (hop in 0 until MAX_REDIRECT_HOPS) {
            currentCoroutineContext().ensureActive()
            extractCredentialFromUrl(currentUrl)?.let { return it }

            if (CUSTOM_SCHEME_REGEX.containsMatchIn(currentUrl) &&
                !currentUrl.startsWith("http://", ignoreCase = true) &&
                !currentUrl.startsWith("https://", ignoreCase = true)
            ) {
                return extractCredentialFromUrl(currentUrl)
            }

            if (!isAllowedQqOAuthUrl(currentUrl, allowLoopbackForTest)) {
                throw SecurityException("已拦截不受信任的 QQ OAuth 重定向目标: $currentUrl")
            }

            val currentHttpUrl = currentUrl.toHttpUrl()
            val resp = executeGet(
                url = currentUrl,
                headers = buildMap {
                    put("User-Agent", MOBILE_USER_AGENT)
                    put("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,*/*;q=0.8")
                    put("Accept-Language", "zh-CN,zh;q=0.9")
                    put("Referer", currentReferer)
                    put("Sec-Fetch-Dest", "document")
                    put("Sec-Fetch-Mode", "navigate")
                    put("Sec-Fetch-Site", "cross-site")
                    val c = formatCookieHeader(hopCookies, currentHttpUrl, clock.millis(), allowLoopbackForTest)
                    if (c.isNotEmpty()) put("Cookie", c)
                },
                maxBytes = SecurityGuards.MAX_SHARE_HTML_BYTES,
                allowRedirectStatus = true
            )
            mergeCookies(hopCookies, resp.setCookies, resp.requestUrl.toHttpUrl(), clock.millis())

            val loc = resp.location?.trim().orEmpty()
            if (loc.isEmpty()) {
                return extractCredentialFromText(resp.utf8())
            }

            extractCredentialFromUrl(loc)?.let { return it }

            if (CUSTOM_SCHEME_REGEX.containsMatchIn(loc) &&
                !loc.startsWith("http://", ignoreCase = true) &&
                !loc.startsWith("https://", ignoreCase = true)
            ) {
                return extractCredentialFromUrl(loc)
            }

            val resolvedNext = resp.requestUrl.toHttpUrlOrNull()?.resolve(loc)?.toString()
                ?: throw SecurityException("QQ OAuth 重定向地址无效: $loc")
            val normalizedNext = normalizeQqHopUrl(resolvedNext, allowLoopbackForTest)
            extractCredentialFromUrl(normalizedNext)?.let { return it }
            if (!isAllowedQqOAuthUrl(normalizedNext, allowLoopbackForTest)) {
                throw SecurityException("已拦截不受信任的 QQ OAuth 重定向目标: $normalizedNext")
            }
            currentReferer = currentUrl
            currentUrl = normalizedNext
        }
        return null
    }

    private fun ensureNetworkPermission() {
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.NETWORK_ACCESS)) {
            throw IOException("已关闭「网络访问与网络状态检测」权限，无法加载在线数据（可在设置-权限管理中重新开启）")
        }
    }

    private suspend fun executeGet(
        url: String,
        headers: Map<String, String>,
        maxBytes: Int,
        allowRedirectStatus: Boolean = false
    ): RawHttpResponse {
        if (!isAllowedQqOAuthUrl(url, allowLoopbackForTest)) {
            throw SecurityException("已拦截不受信任的 QQ OAuth 请求地址: $url")
        }
        val reqBuilder = Request.Builder().url(url).get()
        headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        val request = reqBuilder.build()

        return suspendCancellableCoroutine { continuation ->
            val call = httpClient.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) {
                        continuation.resumeWithException(IOException("QQ 登录网络连接失败，请检查网络后重试", e))
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use { resp ->
                            val ok = if (allowRedirectStatus) {
                                resp.code in 200..399
                            } else {
                                resp.isSuccessful
                            }
                            if (!ok) {
                                throw IOException("QQ 登录服务响应异常（HTTP ${resp.code}）")
                            }
                            val bytes = SecurityGuards.readBoundedBytes(resp.body, maxBytes)
                            val result = RawHttpResponse(
                                code = resp.code,
                                bytes = bytes,
                                setCookies = resp.headers("Set-Cookie"),
                                location = resp.header("Location"),
                                requestUrl = resp.request.url.toString()
                            )
                            if (continuation.isActive) continuation.resume(result)
                        }
                    } catch (t: Throwable) {
                        if (continuation.isActive) {
                            val err = when (t) {
                                is IOException -> t
                                is Exception -> IOException("QQ 登录响应读取失败", t)
                                else -> t
                            }
                            continuation.resumeWithException(err)
                        }
                    }
                }
            })
        }
    }
}
