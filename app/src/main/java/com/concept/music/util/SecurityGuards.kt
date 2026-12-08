package com.concept.music.util

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.view.View
import android.view.Window
import okhttp3.Call
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress

/**
 * 全局纵深防御安全守卫统一门面：
 * 按职责解耦委派至以下三个高内聚子模块，对外保持 100% 兼容签名：
 * 1. [NetworkSecurityGuards]：DNS 重绑定防护、私网 IP 阻断、逐跳 SSRF 校验（含无重定向客户端复用）与更新钉扎；
 * 2. [FileAndImageSecurityGuards]：导出目录防路径穿越、流式大小上限读取与图像防解压炸弹解码；
 * 3. [IpcAndWindowSecurityGuards]：AndroidKeyStore AES-256-GCM 内部 IPC 能力令牌与敏感窗口纵深防护。
 */
object SecurityGuards {

    const val MAX_API_RESPONSE_BYTES: Int = 16 * 1024 * 1024 // 16 MB
    const val MAX_SHARE_HTML_BYTES: Int = 1024 * 1024 // 1 MB
    const val MAX_UPDATE_METADATA_BYTES: Int = 2 * 1024 * 1024 // 2 MB
    const val MAX_COVER_IMAGE_BYTES: Int = 20 * 1024 * 1024 // 20 MB
    const val MAX_AUDIO_STREAM_BYTES: Long = 600L * 1024L * 1024L // 600 MB
    const val MAX_IMAGE_DIMENSION_PX: Int = 8192
    const val MAX_IMAGE_TOTAL_PIXELS: Long = 36_000_000L // 约 36 MP
    const val MAX_CLIPBOARD_TEXT_CHARS: Int = 8192
    const val EXTRA_INTERNAL_IPC_TOKEN = "com.concept.music.extra.IPC_CAP_TOKEN"

    val publicOnlyDns: Dns
        get() = NetworkSecurityGuards.publicOnlyDns

    fun clearPublicDnsCache() =
        NetworkSecurityGuards.clearPublicDnsCache()

    fun registerNetworkChangeDnsInvalidation(
        context: Context,
        onNetworkLost: (() -> Unit)? = null
    ) = NetworkSecurityGuards.registerNetworkChangeDnsInvalidation(context, onNetworkLost)

    fun isNonPublicInetAddress(address: InetAddress): Boolean =
        NetworkSecurityGuards.isNonPublicInetAddress(address)

    fun isDisallowedNonPublicHost(rawHost: String): Boolean =
        NetworkSecurityGuards.isDisallowedNonPublicHost(rawHost)

    fun matchesDomainOrSubdomain(host: String, rootDomain: String): Boolean =
        NetworkSecurityGuards.matchesDomainOrSubdomain(host, rootDomain)

    fun isTrustedKugouShareUrl(rawUrl: String): Boolean =
        NetworkSecurityGuards.isTrustedKugouShareUrl(rawUrl)

    fun isSafeExternalMediaUrl(rawUrl: String, allowLoopbackForTest: Boolean = false): Boolean =
        NetworkSecurityGuards.isSafeExternalMediaUrl(rawUrl, allowLoopbackForTest)

    fun isSafeExternalMediaHttpUrl(url: HttpUrl, allowLoopbackForTest: Boolean = false): Boolean =
        NetworkSecurityGuards.isSafeExternalMediaHttpUrl(url, allowLoopbackForTest)

    @Throws(IOException::class)
    fun executeSafeExternalMediaGet(
        baseClient: OkHttpClient,
        initialUrl: String,
        headers: Map<String, String> = emptyMap(),
        maxRedirects: Int = 5,
        allowEntryLoopbackForTest: Boolean = false,
        onCallCreated: ((Call) -> Unit)? = null
    ): Response = NetworkSecurityGuards.executeSafeExternalMediaGet(
        baseClient = baseClient,
        initialUrl = initialUrl,
        headers = headers,
        maxRedirects = maxRedirects,
        allowEntryLoopbackForTest = allowEntryLoopbackForTest,
        onCallCreated = onCallCreated
    )

    fun isSafeBrowserHttpUrl(rawUrl: String): Boolean =
        NetworkSecurityGuards.isSafeBrowserHttpUrl(rawUrl)

    fun sanitizeUpdateDownloadUrl(
        candidateUrl: String?,
        normalizedTag: String,
        repoOwner: String = "reneryi7",
        repoName: String = "BreezeMusic-Android"
    ): String = NetworkSecurityGuards.sanitizeUpdateDownloadUrl(
        candidateUrl = candidateUrl,
        normalizedTag = normalizedTag,
        repoOwner = repoOwner,
        repoName = repoName
    )

    fun isSafeUpdateProbeHopUrl(rawUrl: String, requireGitHubOfficialHost: Boolean = false): Boolean =
        NetworkSecurityGuards.isSafeUpdateProbeHopUrl(rawUrl, requireGitHubOfficialHost)

    @Throws(IOException::class)
    fun executeSafeHttpsUpdateGet(
        baseClient: OkHttpClient,
        initialUrl: String,
        headers: Map<String, String> = emptyMap(),
        requireGitHubOfficialHost: Boolean = false,
        maxRedirects: Int = 4,
        onCallCreated: ((Call) -> Unit)? = null
    ): Response = NetworkSecurityGuards.executeSafeHttpsUpdateGet(
        baseClient = baseClient,
        initialUrl = initialUrl,
        headers = headers,
        requireGitHubOfficialHost = requireGitHubOfficialHost,
        maxRedirects = maxRedirects,
        onCallCreated = onCallCreated
    )

    fun encodeSafeNavSegment(raw: String?, fallback: String = "0"): String =
        NetworkSecurityGuards.encodeSafeNavSegment(raw, fallback)

    fun sanitizeStagingToken(raw: String, fallback: String = "task"): String =
        FileAndImageSecurityGuards.sanitizeStagingToken(raw, fallback)

    fun sanitizeSafeExportDirectoryPath(
        rawPath: String?,
        defaultPath: String,
        appDataDirPath: String? = null
    ): String = FileAndImageSecurityGuards.sanitizeSafeExportDirectoryPath(
        rawPath = rawPath,
        defaultPath = defaultPath,
        appDataDirPath = appDataDirPath
    )

    fun resolveSafeChildFile(parentDir: File, rawFileName: String): File =
        FileAndImageSecurityGuards.resolveSafeChildFile(parentDir, rawFileName)

    @Throws(IOException::class)
    fun readBoundedBytes(
        input: InputStream,
        maxBytes: Int,
        declaredContentLength: Long = -1L
    ): ByteArray = FileAndImageSecurityGuards.readBoundedBytes(input, maxBytes, declaredContentLength)

    @Throws(IOException::class)
    fun readBoundedBytes(body: ResponseBody?, maxBytes: Int): ByteArray =
        FileAndImageSecurityGuards.readBoundedBytes(body, maxBytes)

    @Throws(IOException::class)
    fun readBoundedUtf8(body: ResponseBody?, maxBytes: Int): String =
        FileAndImageSecurityGuards.readBoundedUtf8(body, maxBytes)

    fun peekImageDimensions(bytes: ByteArray): Pair<Int, Int>? =
        FileAndImageSecurityGuards.peekImageDimensions(bytes)

    fun isSafeImagePayload(
        bytes: ByteArray,
        maxBytes: Int = MAX_COVER_IMAGE_BYTES,
        maxDimensionPx: Int = MAX_IMAGE_DIMENSION_PX,
        maxTotalPixels: Long = MAX_IMAGE_TOTAL_PIXELS
    ): Boolean = FileAndImageSecurityGuards.isSafeImagePayload(bytes, maxBytes, maxDimensionPx, maxTotalPixels)

    fun decodeBoundedBitmap(
        bytes: ByteArray,
        maxBytes: Int = MAX_COVER_IMAGE_BYTES,
        targetMaxDimensionPx: Int = 2048,
        hardMaxDimensionPx: Int = MAX_IMAGE_DIMENSION_PX,
        hardMaxTotalPixels: Long = MAX_IMAGE_TOTAL_PIXELS
    ): Bitmap? = FileAndImageSecurityGuards.decodeBoundedBitmap(
        bytes = bytes,
        maxBytes = maxBytes,
        targetMaxDimensionPx = targetMaxDimensionPx,
        hardMaxDimensionPx = hardMaxDimensionPx,
        hardMaxTotalPixels = hardMaxTotalPixels
    )

    fun getOrCreateInternalIpcToken(context: Context?): String =
        IpcAndWindowSecurityGuards.getOrCreateInternalIpcToken(context)

    fun acquireSensitiveWindowProtection(window: Window?, targetView: View? = null) =
        IpcAndWindowSecurityGuards.acquireSensitiveWindowProtection(window, targetView)

    fun releaseSensitiveWindowProtection(window: Window?, targetView: View? = null) =
        IpcAndWindowSecurityGuards.releaseSensitiveWindowProtection(window, targetView)

    fun signInternalIntent(context: Context?, intent: Intent): Intent =
        IpcAndWindowSecurityGuards.signInternalIntent(context, intent)

    fun verifyInternalIntent(context: Context?, intent: Intent?): Boolean =
        IpcAndWindowSecurityGuards.verifyInternalIntent(context, intent)

    fun verifyInternalIpcTokenValue(context: Context?, candidateToken: String?): Boolean =
        IpcAndWindowSecurityGuards.verifyInternalIpcTokenValue(context, candidateToken)

    internal fun verifyTokenConstantTime(expected: String, provided: String): Boolean =
        IpcAndWindowSecurityGuards.verifyTokenConstantTime(expected, provided)
}
