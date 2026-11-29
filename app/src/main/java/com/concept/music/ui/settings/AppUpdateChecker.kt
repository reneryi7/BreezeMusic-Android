package com.concept.music.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.concept.music.BuildConfig
import com.concept.music.data.kugou.NetworkClientProvider
import com.concept.music.data.model.AudioQuality
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionState
import com.concept.music.service.AppPermissionType
import com.concept.music.service.AudioCacheLimit
import com.concept.music.service.AudioCacheManager
import com.concept.music.service.AudioEffectManager
import com.concept.music.service.AudioFocusMode
import com.concept.music.service.DetailedCacheStats
import com.concept.music.service.HeadsetClickSensitivity
import com.concept.music.service.MusicDownloadManager
import com.concept.music.service.DownloadTaskStatus
import com.concept.music.ui.theme.*
import com.concept.music.ui.viewmodel.BLUETOOTH_LYRIC_OFFSET_MAX_MS
import com.concept.music.ui.viewmodel.BLUETOOTH_LYRIC_OFFSET_MIN_MS
import com.concept.music.ui.viewmodel.CoverStyle
import com.concept.music.ui.viewmodel.LyricAlignment
import com.concept.music.ui.viewmodel.MusicPlayerViewModel
import com.concept.music.ui.viewmodel.PlayerBackgroundStyle
import com.concept.music.util.SecurityGuards
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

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
    const val GITHUB_RELEASES_LIST_API = "https://api.github.com/repos/$GITHUB_REPO_OWNER/$GITHUB_REPO_NAME/releases?per_page=1"
    const val GHPROXY_LATEST_RELEASE_API = "https://ghfast.top/$GITHUB_LATEST_RELEASE_API"
    const val GHPROXY_RELEASES_LIST_API = "https://ghfast.top/$GITHUB_RELEASES_LIST_API"
    const val GHPROXY_MIRROR_LATEST_RELEASE_API = "https://gh-proxy.com/$GITHUB_LATEST_RELEASE_API"
    const val GHPROXY_RAW_GRADLE_MAIN_URL = "https://ghfast.top/https://raw.githubusercontent.com/$GITHUB_REPO_OWNER/$GITHUB_REPO_NAME/main/app/build.gradle.kts"
    const val GHPROXY_RAW_GRADLE_MASTER_URL = "https://ghfast.top/https://raw.githubusercontent.com/$GITHUB_REPO_OWNER/$GITHUB_REPO_NAME/master/app/build.gradle.kts"
    const val JSDELIVR_PACKAGE_API = "https://data.jsdelivr.com/v1/package/gh/$GITHUB_REPO_OWNER/$GITHUB_REPO_NAME"
    const val GCORE_JSDELIVR_GRADLE_URL = "https://gcore.jsdelivr.net/gh/$GITHUB_REPO_OWNER/$GITHUB_REPO_NAME@main/app/build.gradle.kts"
    const val FASTLY_JSDELIVR_GRADLE_URL = "https://fastly.jsdelivr.net/gh/$GITHUB_REPO_OWNER/$GITHUB_REPO_NAME@main/app/build.gradle.kts"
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

internal fun requestIgnoreBatteryOptimizations(context: Context) {
    if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)) {
        Toast.makeText(context, "已在权限管理中关闭「后台保活、唤醒锁与 VIP 自动守护」权限，请先在权限管理中开启", Toast.LENGTH_SHORT).show()
        return
    }
    runCatching {
        val directIntent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(directIntent)
    }.onFailure {
        runCatching {
            val listIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(listIntent)
        }.onFailure {
            Toast.makeText(context, "无法打开系统电池优化设置页，请在系统设置中手动允许后台运行", Toast.LENGTH_SHORT).show()
        }
    }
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
    val cleanLocal = extractCleanSemverString(localVersionName).ifBlank {
        extractCleanSemverString(BuildConfig.VERSION_NAME)
    }
    val localDisplay = "v$cleanLocal"

    if (apiHttpCode in 200..299 && !apiBodyJson.isNullOrBlank()) {
        runCatching {
            val parsedElement = JsonParser.parseString(apiBodyJson)
            val candidateObjects = when {
                parsedElement.isJsonObject -> listOf(parsedElement.asJsonObject)
                parsedElement.isJsonArray -> parsedElement.asJsonArray.mapNotNull { el ->
                    runCatching { el.asJsonObject }.getOrNull()?.takeIf { obj ->
                        val isDraft = obj.get("draft")?.takeIf { !it.isJsonNull }?.asBoolean ?: false
                        !isDraft
                    }
                }
                else -> emptyList()
            }

            var bestJson: com.google.gson.JsonObject? = null
            var bestVersionStr = ""
            for (candidate in candidateObjects) {
                val rawTag = candidate.get("tag_name")?.takeIf { !it.isJsonNull }?.asString.orEmpty().trim()
                val rawTitle = candidate.get("name")?.takeIf { !it.isJsonNull }?.asString.orEmpty().trim()
                val candidateVer = extractCleanSemverString(rawTag).takeIf { it.any { c -> c.isDigit() } }
                    ?: extractCleanSemverString(rawTitle)
                if (candidateVer.isNotBlank()) {
                    if (bestJson == null || isRemoteVersionNewer("v$candidateVer", bestVersionStr)) {
                        bestJson = candidate
                        bestVersionStr = candidateVer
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

                val compareTag = if (effectiveVer.isNotBlank()) "v$effectiveVer" else rawTagName
                return if (compareTag.isNotBlank() && isRemoteVersionNewer("v$compareTag".replace("vv", "v"), cleanLocal)) {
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
        val compareTag = if (effectiveVer.isNotBlank()) "v$effectiveVer" else rawTag
        if (compareTag.isNotBlank() && isRemoteVersionNewer("v$compareTag".replace("vv", "v"), cleanLocal)) {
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

    if (apiHttpCode == 404 || apiHttpCode == 403 || apiHttpCode == 429 || !redirectFinalUrl.isNullOrBlank()) {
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
internal suspend fun checkGitHubLatestRelease(
    localVersionName: String = BuildConfig.VERSION_NAME
): UpdateCheckResult = withContext(Dispatchers.IO) {
    if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.NETWORK_ACCESS)) {
        return@withContext UpdateCheckResult.Error("已在权限管理中关闭「网络访问」权限，请先开启后再检查更新")
    }
    val cleanLocal = extractCleanSemverString(localVersionName).ifBlank {
        extractCleanSemverString(BuildConfig.VERSION_NAME)
    }
    val fastClient = NetworkClientProvider.baseClient.newBuilder()
        .dns(SecurityGuards.publicOnlyDns)
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(2200, java.util.concurrent.TimeUnit.MILLISECONDS)
        .readTimeout(2500, java.util.concurrent.TimeUnit.MILLISECONDS)
        .callTimeout(2800, java.util.concurrent.TimeUnit.MILLISECONDS)
        .build()
    val noRedirectClient = fastClient

    val cacheBuster = System.currentTimeMillis() / 15000L

    fun probeReleaseApi(apiEndpoint: String, requireGitHubOfficialHost: Boolean = false): UpdateCheckResult? = runCatching {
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
            requireGitHubOfficialHost = requireGitHubOfficialHost
        ).use { resp ->
            val code = resp.code
            val body = if (resp.isSuccessful) {
                SecurityGuards.readBoundedUtf8(resp.body, SecurityGuards.MAX_UPDATE_METADATA_BYTES)
            } else null
            if (code in 200..299 && !body.isNullOrBlank()) {
                resolveUpdateCheckFromApiOrRedirect(
                    localVersionName = cleanLocal,
                    apiHttpCode = code,
                    apiBodyJson = body,
                    redirectFinalUrl = null
                )
            } else null
        }
    }.getOrNull()

    fun probeWebRedirect(webUrl: String, requireGitHubOfficialHost: Boolean = false): UpdateCheckResult? = runCatching {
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
        noRedirectClient.newCall(webReq).execute().use { webResp ->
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
                    localVersionName = cleanLocal,
                    apiHttpCode = 200,
                    apiBodyJson = null,
                    redirectFinalUrl = targetUrl
                )
            } else null
        }
    }.getOrNull()

    fun probeRemoteGradle(cdnGradleUrl: String): UpdateCheckResult? = runCatching {
        val headers = mapOf(
            "Cache-Control" to "no-cache",
            "User-Agent" to "BreezeMusic-Android/${BuildConfig.VERSION_NAME}"
        )
        val cdnVer = SecurityGuards.executeSafeHttpsUpdateGet(
            baseClient = fastClient,
            initialUrl = cdnGradleUrl,
            headers = headers,
            requireGitHubOfficialHost = false
        ).use { resp ->
            if (resp.isSuccessful) {
                extractVersionFromGradleText(
                    SecurityGuards.readBoundedUtf8(resp.body, SecurityGuards.MAX_UPDATE_METADATA_BYTES)
                )
            } else null
        }
        if (!cdnVer.isNullOrBlank()) {
            resolveUpdateCheckFromApiOrRedirect(
                localVersionName = cleanLocal,
                apiHttpCode = 200,
                apiBodyJson = null,
                redirectFinalUrl = "${ProjectLinks.GITHUB_REPO_URL}/releases/tag/v${extractCleanSemverString(cdnVer)}"
            )
        } else null
    }.getOrNull()

    val collectedOutcomes = java.util.Collections.synchronizedList(mutableListOf<UpdateProbeOutcome>())

    val racedResult: UpdateCheckResult? = supervisorScope {
        val channel = Channel<UpdateProbeOutcome>(Channel.UNLIMITED)
        val probeSpecs = listOf<Triple<String, Boolean, () -> UpdateCheckResult?>>(
            Triple("github.com", true) { probeWebRedirect(ProjectLinks.GITHUB_LATEST_RELEASE_WEB_URL, requireGitHubOfficialHost = true) },
            Triple("github.com", true) { probeReleaseApi("${ProjectLinks.GITHUB_LATEST_RELEASE_API}?_t=$cacheBuster", requireGitHubOfficialHost = true) },
            Triple("ghfast.top", false) { probeWebRedirect("https://ghfast.top/${ProjectLinks.GITHUB_LATEST_RELEASE_WEB_URL}") },
            Triple("ghfast.top", false) { probeReleaseApi("${ProjectLinks.GHPROXY_LATEST_RELEASE_API}?_t=$cacheBuster") },
            Triple("gh-proxy.com", false) { probeReleaseApi("${ProjectLinks.GHPROXY_MIRROR_LATEST_RELEASE_API}?_t=$cacheBuster") },
            Triple("ghfast.top", false) { probeRemoteGradle("${ProjectLinks.GHPROXY_RAW_GRADLE_MAIN_URL}?_t=$cacheBuster") },
            Triple("jsdelivr.net", false) { probeRemoteGradle(ProjectLinks.GCORE_JSDELIVR_GRADLE_URL) }
        )

        val jobs = probeSpecs.map { (providerId, isAuthoritative, block) ->
            async(Dispatchers.IO) {
                val res = runCatching { block() }.getOrNull()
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

    // 兜底查询官方 Releases 列表、镜像列表与 jsDelivr Package 元数据接口（同样强制遵循权威源或跨独立镜像双共识校验）
    val ghListRes = probeReleaseApi("${ProjectLinks.GITHUB_RELEASES_LIST_API}&_t=$cacheBuster")
    if (ghListRes is UpdateCheckResult.HasUpdate || ghListRes is UpdateCheckResult.UpToDate) {
        return@withContext ghListRes
    }

    val mirrorListRes = probeReleaseApi("${ProjectLinks.GHPROXY_RELEASES_LIST_API}&_t=$cacheBuster")
    if (mirrorListRes != null) {
        collectedOutcomes.add(
            UpdateProbeOutcome(
                providerId = "ghfast.top",
                isAuthoritativeReleaseSource = false,
                result = mirrorListRes
            )
        )
    }

    val jsdResult = runCatching {
        val req = Request.Builder()
            .url("${ProjectLinks.JSDELIVR_PACKAGE_API}?_t=$cacheBuster")
            .header("Accept", "application/json")
            .header("Cache-Control", "no-cache")
            .header("User-Agent", "BreezeMusic-Android/${BuildConfig.VERSION_NAME}")
            .get()
            .build()
        fastClient.newCall(req).execute().use { resp ->
            val body = if (resp.isSuccessful) {
                SecurityGuards.readBoundedUtf8(resp.body, SecurityGuards.MAX_UPDATE_METADATA_BYTES)
            } else null
            if (!body.isNullOrBlank()) {
                val jsdTag = extractLatestVersionFromJsDelivrPackageJson(body)
                if (!jsdTag.isNullOrBlank()) {
                    resolveUpdateCheckFromApiOrRedirect(
                        localVersionName = cleanLocal,
                        apiHttpCode = 200,
                        apiBodyJson = null,
                        redirectFinalUrl = "${ProjectLinks.GITHUB_REPO_URL}/releases/tag/$jsdTag"
                    )
                } else null
            } else null
        }
    }.getOrNull()
    if (jsdResult != null) {
        collectedOutcomes.add(
            UpdateProbeOutcome(
                providerId = "jsdelivr.net",
                isAuthoritativeReleaseSource = false,
                result = jsdResult
            )
        )
    }

    evaluateUpdateProbeConsensus(collectedOutcomes.toList()) ?: UpdateCheckResult.Error(
        message = "检查更新通道暂时超时或受限，未能获取远程版本，请稍后重试或点击前往 Releases 查看"
    )
}
