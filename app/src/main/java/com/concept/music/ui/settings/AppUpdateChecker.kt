package com.concept.music.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import com.concept.music.BuildConfig
import com.concept.music.data.kugou.NetworkClientProvider
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionType
import com.concept.music.ui.theme.*
import com.concept.music.util.SecurityGuards
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.util.Locale

/**
 * 项目官方 GitHub 仓库与反馈/发布地址常量
 */
object ProjectLinks {
    const val GITHUB_REPO_OWNER = "reneryi7"
    const val GITHUB_REPO_NAME = "BreezeMusic-Android"
    const val GITHUB_REPO_URL = "https://github.com/$GITHUB_REPO_OWNER/$GITHUB_REPO_NAME"
    const val GITHUB_ISSUES_URL = "$GITHUB_REPO_URL/issues"
    const val GITHUB_NEW_ISSUE_URL = "$GITHUB_REPO_URL/issues/new"
    const val GITHUB_RELEASES_URL = "$GITHUB_REPO_URL/releases"
    const val GITHUB_LATEST_RELEASE_WEB_URL = "$GITHUB_REPO_URL/releases/latest"
    const val GITHUB_LATEST_RELEASE_API = "https://api.github.com/repos/$GITHUB_REPO_OWNER/$GITHUB_REPO_NAME/releases/latest"
    const val GITHUB_RELEASES_LIST_API = "https://api.github.com/repos/$GITHUB_REPO_OWNER/$GITHUB_REPO_NAME/releases?per_page=10"
    const val GHPROXY_LATEST_RELEASE_API = "https://ghfast.top/$GITHUB_LATEST_RELEASE_API"
    const val GHPROXY_RELEASES_LIST_API = "https://ghfast.top/$GITHUB_RELEASES_LIST_API"
    const val GHPROXY_MIRROR_LATEST_RELEASE_API = "https://gh-proxy.com/$GITHUB_LATEST_RELEASE_API"
    const val GHPROXY_MIRROR_RELEASES_LIST_API = "https://gh-proxy.com/$GITHUB_RELEASES_LIST_API"
    const val GHPROXY_RAW_GRADLE_MAIN_URL = "https://ghfast.top/https://raw.githubusercontent.com/$GITHUB_REPO_OWNER/$GITHUB_REPO_NAME/main/app/build.gradle.kts"
    const val JSDELIVR_PACKAGE_API = "https://data.jsdelivr.com/v1/package/gh/$GITHUB_REPO_OWNER/$GITHUB_REPO_NAME"
    const val GCORE_JSDELIVR_GRADLE_URL = "https://gcore.jsdelivr.net/gh/$GITHUB_REPO_OWNER/$GITHUB_REPO_NAME@main/app/build.gradle.kts"
}

/**
 * 在线版本更新检查结果状态
 */
sealed class UpdateCheckResult {
    data object Idle : UpdateCheckResult()
    data object Checking : UpdateCheckResult()
    data class HasUpdate(
        val latestVersion: String,
        val title: String,
        val releaseNotes: String,
        val downloadUrl: String,
        val publishedAt: String
    ) : UpdateCheckResult()
    data class UpToDate(val versionText: String, val message: String) : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

/**
 * 从任意格式的版本字符串或 Tag（如 "v1.2.0"、"BreezeMusic-v1.2.0"、"1.2.0-tablet"、"release_1.2.0"）中提取核心语义化版本号
 */
internal fun extractCleanSemverString(raw: String): String {
    val trimmed = raw.trim()
    val regexMatch = Regex("(\\d+(?:\\.\\d+)+)").find(trimmed)
    if (regexMatch != null) {
        return regexMatch.groupValues[1]
    }
    return trimmed.removePrefix("v").removePrefix("V").substringBefore("-").trim()
}

/**
 * 版本号语义化比对（如 remoteTag = "v1.2.0" vs localVersion = "1.1.0"）
 */
internal fun isRemoteVersionNewer(param1: String, param2: String): Boolean {
    val p1 = param1.trim()
    val p2 = param2.trim()
    val (remoteTag, localVersion) = if (p2.startsWith("v", ignoreCase = true) && !p1.startsWith("v", ignoreCase = true)) {
        p2 to p1
    } else if (!p1.startsWith("v", ignoreCase = true) && !p2.startsWith("v", ignoreCase = true)) {
        val currentClean = extractCleanSemverString(BuildConfig.VERSION_NAME)
        if (extractCleanSemverString(p1) == currentClean && extractCleanSemverString(p2) != currentClean) {
            p2 to p1
        } else {
            p1 to p2
        }
    } else {
        p1 to p2
    }

    fun parseNumericParts(raw: String): List<Int> {
        val core = extractCleanSemverString(raw)
        return core.split(".")
            .mapNotNull { it.trim().toIntOrNull() }
    }
    val localParts = parseNumericParts(localVersion)
    val remoteParts = parseNumericParts(remoteTag)
    if (remoteParts.isEmpty()) return false
    val maxLen = maxOf(localParts.size, remoteParts.size)
    for (i in 0 until maxLen) {
        val l = localParts.getOrElse(i) { 0 }
        val r = remoteParts.getOrElse(i) { 0 }
        if (r > l) return true
        if (r < l) return false
    }
    fun isPreReleaseSuffix(ver: String): Boolean {
        val lower = ver.lowercase()
        return lower.contains("-rc") || lower.contains("-beta") || lower.contains("-alpha")
    }
    return isPreReleaseSuffix(localVersion) && !isPreReleaseSuffix(remoteTag)
}

internal fun isIgnoringBatteryOptimizations(context: Context): Boolean {
    return runCatching {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return@runCatching false
        pm.isIgnoringBatteryOptimizations(context.packageName)
    }.getOrDefault(false)
}

internal fun openExternalUrl(context: Context, url: String) {
    val cleanUrl = url.trim()
    if (!SecurityGuards.isSafeBrowserHttpUrl(cleanUrl)) {
        Toast.makeText(context, "链接格式不受信任，已拦截外部打开", Toast.LENGTH_SHORT).show()
        return
    }
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(cleanUrl)).apply {
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }.onFailure {
        AppPermissionManager.copyTextToClipboard(
            context = context,
            label = "链接",
            text = cleanUrl,
            toastMessage = "未找到浏览器，已将链接复制到剪贴板：$cleanUrl"
        )
    }
}

internal fun copyTextToClipboard(context: Context, label: String, text: String): Boolean {
    return AppPermissionManager.copyTextToClipboard(context, label, text, toastMessage = null)
}

internal fun resolveUpdateCheckFromApiOrRedirect(
    localVersionName: String,
    apiHttpCode: Int,
    apiBodyJson: String?,
    redirectFinalUrl: String? = null
): UpdateCheckResult {
    val rawLocal = localVersionName.trim().ifBlank { BuildConfig.VERSION_NAME }
    val localForCompare = rawLocal.removePrefix("v").removePrefix("V")
    val cleanLocal = extractCleanSemverString(rawLocal).ifBlank {
        extractCleanSemverString(BuildConfig.VERSION_NAME)
    }
    val localDisplay = "v$cleanLocal"

    fun toRemoteCompareTag(rawTag: String, fallbackVer: String): String {
        val base = rawTag.trim().takeIf { extractCleanSemverString(it).any(Char::isDigit) }
            ?: fallbackVer.trim()
        if (base.isBlank()) return ""
        return if (base.startsWith("v", ignoreCase = true)) base else "v$base"
    }

    if (apiHttpCode in 200..299 && !apiBodyJson.isNullOrBlank()) {
        runCatching {
            val parsedElement = JsonParser.parseString(apiBodyJson)
            fun isPublishedFormalRelease(obj: com.google.gson.JsonObject): Boolean {
                val isDraft = obj.get("draft")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
                val isPrerelease = obj.get("prerelease")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
                return !isDraft && !isPrerelease
            }
            val isReleasePayload = parsedElement.isJsonObject || parsedElement.isJsonArray
            val candidateObjects = when {
                parsedElement.isJsonObject -> listOf(parsedElement.asJsonObject).filter(::isPublishedFormalRelease)
                parsedElement.isJsonArray -> parsedElement.asJsonArray.mapNotNull { el ->
                    runCatching { el.asJsonObject }.getOrNull()?.takeIf(::isPublishedFormalRelease)
                }
                else -> emptyList()
            }
            if (isReleasePayload && candidateObjects.isEmpty()) {
                return UpdateCheckResult.UpToDate(
                    versionText = localDisplay,
                    message = "您正在使用最新正式版，暂无可用更新"
                )
            }

            var bestJson: com.google.gson.JsonObject? = null
            var bestVersionStr = ""
            for (candidate in candidateObjects) {
                val rawTag = candidate.get("tag_name")?.takeIf { !it.isJsonNull }?.asString.orEmpty().trim()
                val rawTitle = candidate.get("name")?.takeIf { !it.isJsonNull }?.asString.orEmpty().trim()
                val candidateVer = extractCleanSemverString(rawTag).takeIf { it.any { c -> c.isDigit() } }
                    ?: extractCleanSemverString(rawTitle)
                val candidateCompareTag = toRemoteCompareTag(rawTag, candidateVer)
                if (candidateVer.isNotBlank() && candidateCompareTag.isNotBlank()) {
                    if (bestJson == null || isRemoteVersionNewer(candidateCompareTag, bestVersionStr.removePrefix("v").removePrefix("V"))) {
                        bestJson = candidate
                        bestVersionStr = rawTag.ifBlank { candidateVer }
                    }
                }
            }

            val json = bestJson ?: candidateObjects.firstOrNull()
            if (json != null) {
                val rawTagName = json.get("tag_name")?.takeIf { !it.isJsonNull }?.asString.orEmpty().trim()
                val releaseTitle = json.get("name")?.takeIf { !it.isJsonNull }?.asString.orEmpty().ifBlank { rawTagName }
                val effectiveVer = extractCleanSemverString(rawTagName).takeIf { it.any { c -> c.isDigit() } }
                    ?: extractCleanSemverString(releaseTitle)
                val htmlUrl = json.get("html_url")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                    .ifBlank { ProjectLinks.GITHUB_RELEASES_URL }
                val publishedAt = json.get("published_at")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                    .take(10)

                val isTabletFlavor = runCatching { BuildConfig.IS_TABLET_FLAVOR }.getOrDefault(false)
                val isCarFlavor = runCatching { BuildConfig.IS_CAR_FLAVOR }.getOrDefault(false)
                val assets = json.getAsJsonArray("assets")
                val apkAssets = assets?.asSequence()
                    ?.mapNotNull { el -> runCatching { el.asJsonObject }.getOrNull() }
                    ?.mapNotNull { obj ->
                        val assetName = obj.get("name")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        val dlUrl = obj.get("browser_download_url")?.takeIf { !it.isJsonNull }?.asString.orEmpty()
                        if (assetName.endsWith(".apk", ignoreCase = true) && dlUrl.isNotBlank()) {
                            assetName to dlUrl
                        } else null
                    }
                    ?.toList()
                    .orEmpty()

                val preferredApkUrl = when {
                    isCarFlavor -> {
                        apkAssets.firstOrNull { (name, _) ->
                            name.contains("-car", ignoreCase = true) || name.contains("_car", ignoreCase = true) ||
                                name.contains("car.", ignoreCase = true) || name.contains("auto", ignoreCase = true)
                        }?.second ?: apkAssets.firstOrNull()?.second
                    }
                    isTabletFlavor -> {
                        apkAssets.firstOrNull { (name, _) ->
                            name.contains("tablet", ignoreCase = true) || name.contains("pad", ignoreCase = true)
                        }?.second ?: apkAssets.firstOrNull()?.second
                    }
                    else -> {
                        apkAssets.firstOrNull { (name, _) ->
                            name.contains("phone", ignoreCase = true)
                        }?.second ?: apkAssets.firstOrNull { (name, _) ->
                            !name.contains("tablet", ignoreCase = true) &&
                                !name.contains("pad", ignoreCase = true) &&
                                !name.contains("-car", ignoreCase = true) &&
                                !name.contains("_car", ignoreCase = true)
                        }?.second ?: apkAssets.firstOrNull()?.second
                    }
                }
                val apkDownloadUrl = preferredApkUrl ?: htmlUrl

                val compareTag = toRemoteCompareTag(rawTagName, effectiveVer)
                return if (compareTag.isNotBlank() && isRemoteVersionNewer(compareTag, localForCompare)) {
                    val normalizedTag = if (effectiveVer.isNotBlank()) {
                        "v$effectiveVer"
                    } else if (rawTagName.startsWith("v", ignoreCase = true)) {
                        rawTagName
                    } else {
                        "v$rawTagName"
                    }
                    val pinnedDownloadUrl = SecurityGuards.sanitizeUpdateDownloadUrl(
                        candidateUrl = apkDownloadUrl,
                        normalizedTag = normalizedTag,
                        repoOwner = ProjectLinks.GITHUB_REPO_OWNER,
                        repoName = ProjectLinks.GITHUB_REPO_NAME
                    )
                    UpdateCheckResult.HasUpdate(
                        latestVersion = normalizedTag,
                        title = releaseTitle.ifBlank { normalizedTag },
                        releaseNotes = "",
                        downloadUrl = pinnedDownloadUrl,
                        publishedAt = publishedAt
                    )
                } else {
                    UpdateCheckResult.UpToDate(
                        versionText = localDisplay,
                        message = "您正在使用最新正式版，暂无可用更新"
                    )
                }
            }
        }
    }

    if (!redirectFinalUrl.isNullOrBlank() && redirectFinalUrl.contains("/releases/tag/")) {
        val rawTag = redirectFinalUrl.substringAfter("/releases/tag/")
            .substringBefore("?")
            .substringBefore("#")
            .trim()
        val effectiveVer = extractCleanSemverString(rawTag)
        val compareTag = toRemoteCompareTag(rawTag, effectiveVer)
        if (compareTag.isNotBlank() && isRemoteVersionNewer(compareTag, localForCompare)) {
            val normalizedTag = if (effectiveVer.isNotBlank()) {
                "v$effectiveVer"
            } else if (rawTag.startsWith("v", ignoreCase = true)) {
                rawTag
            } else {
                "v$rawTag"
            }
            val pinnedRedirectUrl = SecurityGuards.sanitizeUpdateDownloadUrl(
                candidateUrl = redirectFinalUrl,
                normalizedTag = normalizedTag,
                repoOwner = ProjectLinks.GITHUB_REPO_OWNER,
                repoName = ProjectLinks.GITHUB_REPO_NAME
            )
            return UpdateCheckResult.HasUpdate(
                latestVersion = normalizedTag,
                title = "BreezeMusic $normalizedTag",
                releaseNotes = "",
                downloadUrl = pinnedRedirectUrl,
                publishedAt = ""
            )
        }
        return UpdateCheckResult.UpToDate(
            versionText = localDisplay,
            message = "您正在使用最新正式版，暂无可用更新"
        )
    }

    if (apiHttpCode == 403 || apiHttpCode == 429) {
        return UpdateCheckResult.Error(
            "检查更新请求触发频率限制 (HTTP $apiHttpCode)，请稍后重试或点击前往 Releases 查看"
        )
    }

    if (apiHttpCode == 404 || !redirectFinalUrl.isNullOrBlank()) {
        return UpdateCheckResult.UpToDate(
            versionText = localDisplay,
            message = "您正在使用最新正式版，暂无可用更新"
        )
    }

    return UpdateCheckResult.Error(
        "检查更新服务暂时繁忙 (HTTP $apiHttpCode)，可点击右侧前往 Releases 查看"
    )
}

internal fun extractVersionFromGradleText(gradleText: String?): String? {
    if (gradleText.isNullOrBlank()) return null
    val match = Regex("""versionName\s*=\s*"([^"]+)"""").find(gradleText)
    return match?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
}

internal fun extractLatestVersionFromJsDelivrPackageJson(jsonText: String?): String? {
    if (jsonText.isNullOrBlank()) return null
    return runCatching {
        val obj = JsonParser.parseString(jsonText).asJsonObject
        val versionsArr = obj.getAsJsonArray("versions")
        val extractedVersions = mutableListOf<String>()
        if (versionsArr != null) {
            for (el in versionsArr) {
                val verStr = when {
                    el.isJsonPrimitive -> el.asString.trim()
                    el.isJsonObject -> el.asJsonObject.get("version")?.takeIf { !it.isJsonNull }?.asString?.trim().orEmpty()
                    else -> ""
                }
                if (verStr.isNotBlank()) extractedVersions.add(verStr)
            }
        }
        val tagsObj = obj.getAsJsonObject("tags")
        val latestTag = tagsObj?.get("latest")?.takeIf { it.isJsonPrimitive }?.asString?.trim()
        if (!latestTag.isNullOrBlank()) extractedVersions.add(latestTag)

        var highest: String? = null
        for (candidate in extractedVersions) {
            if (highest == null || isRemoteVersionNewer("v${extractCleanSemverString(candidate)}", highest)) {
                highest = candidate
            }
        }
        highest
    }.getOrNull()
}

internal data class UpdateProbeOutcome(
    val providerId: String,
    val isAuthoritativeReleaseSource: Boolean,
    val result: UpdateCheckResult?
)

/**
 * 评估多源更新探测共识（防御单一第三方镜像代理投毒）：
 * 1. 官方 GitHub 直连权威源（`isAuthoritativeReleaseSource == true`）拥有最高优先级：若返回 `HasUpdate` 或 `UpToDate` 直接采信；
 * 2. 当官方直连受阻时，按**独立镜像运营方域名**（`providerId`）去重统计：同一镜像商（如 `ghfast.top` 的多个子接口）仅计 1 票，
 *    必须至少 **2 个不同独立镜像运营方**返回完全相同的 `latestVersion`（且下载 URL 已被钉扎至本仓库官方 `github.com/.../releases/`），才采信更新；
 * 3. 单一非权威镜像结果绝不触发更新提示，杜绝单点劫持伪造新版本。
 */
internal fun evaluateUpdateProbeConsensus(outcomes: List<UpdateProbeOutcome>): UpdateCheckResult? {
    val authoritativeUpdate = outcomes.firstOrNull {
        it.isAuthoritativeReleaseSource && it.result is UpdateCheckResult.HasUpdate
    }?.result
    if (authoritativeUpdate != null) return authoritativeUpdate

    val authoritativeUpToDate = outcomes.firstOrNull {
        it.isAuthoritativeReleaseSource && it.result is UpdateCheckResult.UpToDate
    }?.result
    if (authoritativeUpToDate != null) return authoritativeUpToDate

    val providersByVersion = LinkedHashMap<String, MutableSet<String>>()
    val sampleUpdateByVersion = LinkedHashMap<String, UpdateCheckResult.HasUpdate>()
    for (outcome in outcomes) {
        val update = outcome.result as? UpdateCheckResult.HasUpdate ?: continue
        val cleanProvider = outcome.providerId.trim().lowercase(java.util.Locale.ROOT)
        if (cleanProvider.isEmpty()) continue
        providersByVersion.getOrPut(update.latestVersion) { LinkedHashSet() }.add(cleanProvider)
        sampleUpdateByVersion.putIfAbsent(update.latestVersion, update)
    }

    val consensusVersion = providersByVersion.entries.firstOrNull { (_, providers) ->
        providers.size >= 2
    }?.key
    if (consensusVersion != null) {
        return sampleUpdateByVersion[consensusVersion]
    }

    return outcomes.firstOrNull { it.result is UpdateCheckResult.UpToDate }?.result
}

/**
 * 多通道并发竞速检查更新（Concurrent Racing Update Check）：
 * - 采用 `supervisorScope` + `Channel` 并行发起探测，同时对所有响应流施加大小上限、DNS 重绑定拦截与官方 GitHub Release 路径钉扎；
 * - 仅将 GitHub 官方直连通道标记为权威源，第三方镜像代理需跨独立运营方双通道共识或权威源确认，防止单一恶意镜像投毒伪造更新。
 */
private val sharedUpdateProbeClient by lazy {
    NetworkClientProvider.baseClient.newBuilder()
        .dns(SecurityGuards.publicOnlyDns)
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(2200, java.util.concurrent.TimeUnit.MILLISECONDS)
        .readTimeout(2500, java.util.concurrent.TimeUnit.MILLISECONDS)
        .callTimeout(2800, java.util.concurrent.TimeUnit.MILLISECONDS)
        .build()
}

internal suspend fun checkGitHubLatestRelease(
    localVersionName: String = BuildConfig.VERSION_NAME
): UpdateCheckResult = withContext(Dispatchers.IO) {
    if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.NETWORK_ACCESS)) {
        return@withContext UpdateCheckResult.Error("已在权限管理中关闭「网络访问」权限，请先开启后再检查更新")
    }
    val rawLocalVersion = localVersionName.trim().ifBlank { BuildConfig.VERSION_NAME }
    val fastClient = sharedUpdateProbeClient
    val noRedirectClient = fastClient

    val cacheBuster = System.currentTimeMillis() / 15000L

    fun probeReleaseApi(
        apiEndpoint: String,
        requireGitHubOfficialHost: Boolean = false,
        onCallCreated: (okhttp3.Call) -> Unit = {}
    ): UpdateCheckResult? = runCatching {
        val headers = mapOf(
            "Accept" to "application/vnd.github+json, application/json",
            "Cache-Control" to "no-cache, no-store, max-age=0",
            "Pragma" to "no-cache",
            "User-Agent" to "BreezeMusic-Android/${BuildConfig.VERSION_NAME}"
        )
        SecurityGuards.executeSafeHttpsUpdateGet(
            baseClient = fastClient,
            initialUrl = apiEndpoint,
            headers = headers,
            requireGitHubOfficialHost = requireGitHubOfficialHost,
            onCallCreated = onCallCreated
        ).use { resp ->
            val code = resp.code
            val body = if (resp.isSuccessful) {
                SecurityGuards.readBoundedUtf8(resp.body, SecurityGuards.MAX_UPDATE_METADATA_BYTES)
            } else null
            if (code in 200..299 && !body.isNullOrBlank()) {
                resolveUpdateCheckFromApiOrRedirect(
                    localVersionName = rawLocalVersion,
                    apiHttpCode = code,
                    apiBodyJson = body,
                    redirectFinalUrl = null
                )
            } else null
        }
    }.getOrNull()

    fun probeWebRedirect(
        webUrl: String,
        requireGitHubOfficialHost: Boolean = false,
        onCallCreated: (okhttp3.Call) -> Unit = {}
    ): UpdateCheckResult? = runCatching {
        val requestUrl = "$webUrl?_t=$cacheBuster"
        if (!SecurityGuards.isSafeUpdateProbeHopUrl(requestUrl, requireGitHubOfficialHost = requireGitHubOfficialHost)) {
            return@runCatching null
        }
        val webReq = Request.Builder()
            .url(requestUrl)
            .header("Accept", "text/html,application/xhtml+xml")
            .header("Cache-Control", "no-cache")
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 15) BreezeMusic/${BuildConfig.VERSION_NAME}")
            .get()
            .build()
        val call = noRedirectClient.newCall(webReq)
        onCallCreated(call)
        call.execute().use { webResp ->
            val loc = webResp.header("Location").orEmpty()
            val resolvedLoc = if (loc.isNotBlank()) {
                webResp.request.url.resolve(loc)?.toString().orEmpty()
            } else ""
            val targetUrl = if (resolvedLoc.contains("/releases/tag/") &&
                SecurityGuards.isSafeUpdateProbeHopUrl(resolvedLoc, requireGitHubOfficialHost = requireGitHubOfficialHost)
            ) {
                resolvedLoc
            } else {
                webResp.request.url.toString()
            }
            if (targetUrl.contains("/releases/tag/")) {
                resolveUpdateCheckFromApiOrRedirect(
                    localVersionName = rawLocalVersion,
                    apiHttpCode = 200,
                    apiBodyJson = null,
                    redirectFinalUrl = targetUrl
                )
            } else null
        }
    }.getOrNull()

    val collectedOutcomes = java.util.Collections.synchronizedList(mutableListOf<UpdateProbeOutcome>())

    val racedResult: UpdateCheckResult? = supervisorScope {
        val channel = Channel<UpdateProbeOutcome>(Channel.UNLIMITED)
        // 仅查询真实 GitHub Releases 正式版接口（/releases/latest 原生排除 draft 与 prerelease），
        // 绝不从 main 分支 build.gradle.kts 或 Git Tags 推断版本，防止已撤回为预发布版（Pre-release）或未发版提交误推送给用户
        val probeSpecs = listOf<Triple<String, Boolean, ((okhttp3.Call) -> Unit) -> UpdateCheckResult?>>(
            Triple("github.com", true) { reg -> probeWebRedirect(ProjectLinks.GITHUB_LATEST_RELEASE_WEB_URL, requireGitHubOfficialHost = true, onCallCreated = reg) },
            Triple("github.com", true) { reg -> probeReleaseApi("${ProjectLinks.GITHUB_LATEST_RELEASE_API}?_t=$cacheBuster", requireGitHubOfficialHost = true, onCallCreated = reg) },
            Triple("ghfast.top", false) { reg -> probeWebRedirect("https://ghfast.top/${ProjectLinks.GITHUB_LATEST_RELEASE_WEB_URL}", onCallCreated = reg) },
            Triple("ghfast.top", false) { reg -> probeReleaseApi("${ProjectLinks.GHPROXY_LATEST_RELEASE_API}?_t=$cacheBuster", onCallCreated = reg) },
            Triple("gh-proxy.com", false) { reg -> probeWebRedirect("https://gh-proxy.com/${ProjectLinks.GITHUB_LATEST_RELEASE_WEB_URL}", onCallCreated = reg) },
            Triple("gh-proxy.com", false) { reg -> probeReleaseApi("${ProjectLinks.GHPROXY_MIRROR_LATEST_RELEASE_API}?_t=$cacheBuster", onCallCreated = reg) }
        )

        val jobs = probeSpecs.map { (providerId, isAuthoritative, block) ->
            async(Dispatchers.IO) {
                val activeCallRef = java.util.concurrent.atomic.AtomicReference<okhttp3.Call?>(null)
                val cancelHandle = coroutineContext[kotlinx.coroutines.Job]?.invokeOnCompletion {
                    activeCallRef.getAndSet(null)?.cancel()
                }
                val res = try {
                    runCatching {
                        block { call ->
                            activeCallRef.set(call)
                            if (coroutineContext[kotlinx.coroutines.Job]?.isActive == false) {
                                call.cancel()
                            }
                        }
                    }.getOrNull()
                } finally {
                    activeCallRef.set(null)
                    cancelHandle?.dispose()
                }
                channel.trySend(
                    UpdateProbeOutcome(
                        providerId = providerId,
                        isAuthoritativeReleaseSource = isAuthoritative,
                        result = res
                    )
                )
            }
        }

        var authoritativeUpToDateCount = 0
        var validSuccessCount = 0
        var immediateConsensus: UpdateCheckResult? = null

        for (i in 0 until probeSpecs.size) {
            val outcome = channel.receive()
            collectedOutcomes.add(outcome)
            when (outcome.result) {
                is UpdateCheckResult.HasUpdate -> {
                    val evaluated = evaluateUpdateProbeConsensus(collectedOutcomes.toList())
                    if (evaluated is UpdateCheckResult.HasUpdate) {
                        immediateConsensus = evaluated
                        break
                    }
                }
                is UpdateCheckResult.UpToDate -> {
                    validSuccessCount++
                    if (outcome.isAuthoritativeReleaseSource) {
                        authoritativeUpToDateCount++
                    }
                    if (authoritativeUpToDateCount >= 1 && validSuccessCount >= 2) {
                        immediateConsensus = outcome.result
                        break
                    }
                }
                else -> {}
            }
        }

        jobs.forEach { it.cancel() }
        channel.close()
        immediateConsensus ?: evaluateUpdateProbeConsensus(collectedOutcomes.toList())
    }

    if (racedResult is UpdateCheckResult.HasUpdate) return@withContext racedResult
    if (racedResult is UpdateCheckResult.UpToDate) return@withContext racedResult

    // 兜底并发竞速查询官方与双独立镜像的 Releases 列表，压缩弱网等待时间 3 倍并严格保持双共识安全校验
    val fallbackConsensus = supervisorScope {
        val ghDef = async {
            probeReleaseApi(
                apiEndpoint = "${ProjectLinks.GITHUB_RELEASES_LIST_API}&_t=$cacheBuster",
                requireGitHubOfficialHost = true
            )
        }
        val m1Def = async {
            probeReleaseApi("${ProjectLinks.GHPROXY_RELEASES_LIST_API}&_t=$cacheBuster")
        }
        val m2Def = async {
            probeReleaseApi("${ProjectLinks.GHPROXY_MIRROR_RELEASES_LIST_API}&_t=$cacheBuster")
        }
        val ghListRes = ghDef.await()
        if (ghListRes is UpdateCheckResult.HasUpdate || ghListRes is UpdateCheckResult.UpToDate) {
            m1Def.cancel()
            m2Def.cancel()
            return@supervisorScope ghListRes
        }
        m1Def.await()?.let { mirrorListRes ->
            collectedOutcomes.add(
                UpdateProbeOutcome(
                    providerId = "ghfast.top",
                    isAuthoritativeReleaseSource = false,
                    result = mirrorListRes
                )
            )
        }
        m2Def.await()?.let { mirror2ListRes ->
            collectedOutcomes.add(
                UpdateProbeOutcome(
                    providerId = "gh-proxy.com",
                    isAuthoritativeReleaseSource = false,
                    result = mirror2ListRes
                )
            )
        }
        evaluateUpdateProbeConsensus(collectedOutcomes.toList())
    }

    fallbackConsensus ?: UpdateCheckResult.Error(
        message = "检查更新通道暂时超时或受限，未能获取远程版本，请稍后重试或点击前往 Releases 查看"
    )
}
