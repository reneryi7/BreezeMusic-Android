package com.concept.music.data.kugou

import com.concept.music.data.model.ArtistListenRankItem
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.BlacklistEntry
import com.concept.music.data.model.CloudDiskSummary
import com.concept.music.data.model.CloudSongItem
import com.concept.music.data.model.CommentTargetType
import com.concept.music.data.model.DailyHistoryEntry
import com.concept.music.data.model.ListenRankItem
import com.concept.music.data.model.LoginDeviceItem
import com.concept.music.data.model.Playlist
import com.concept.music.data.model.SearchResult
import com.concept.music.data.model.Song
import com.concept.music.data.model.SongComment
import com.concept.music.data.model.UserListeningPreference
import com.concept.music.data.model.stripKnownAudioFileExtension
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionType
import com.concept.music.util.SecurityGuards
import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.text.SimpleDateFormat
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit


internal fun classifyLoginDeviceMeta(
    devNameRaw: String,
    appIdRaw: String,
    platRaw: String,
    osRaw: String,
    clientTypeRaw: String
): Triple<String, String, String> {
    val combined = "$devNameRaw $platRaw $osRaw $clientTypeRaw".lowercase(Locale.ROOT)
    val deviceType = when {
        combined.contains("windows") || combined.contains("win1") || combined.contains("win7") ||
            combined.contains("win8") || combined.contains("desktop") || combined.contains("pc") ||
            appIdRaw in setOf("1001", "1002", "3166") && !combined.contains("android") && !combined.contains("ios") ||
            platRaw == "0" && (appIdRaw in setOf("1001", "1002", "1005", "2919", "3166") && !combined.contains("android") && !combined.contains("ios")) ||
            platRaw == "4" -> "windows"
        combined.contains("mac") || combined.contains("darwin") || combined.contains("osx") -> "mac"
        combined.contains("ipad") || combined.contains("tablet") || combined.contains("平板") -> "tablet"
        combined.contains("iphone") || combined.contains("ios") || platRaw == "2" -> "ios"
        combined.contains("car") || combined.contains("auto") || combined.contains("车") -> "car"
        combined.contains("tv") || combined.contains("电视") || combined.contains("box") -> "tv"
        combined.contains("web") || combined.contains("browser") || appIdRaw == "2919" -> "web"
        else -> "android"
    }
    val platformLabel = when (deviceType) {
        "windows" -> when (appIdRaw) {
            "3116", "3166" -> "Windows · 概念版"
            "1001", "1002" -> "Windows · 酷狗官方 PC 版"
            else -> "Windows 桌面端"
        }
        "mac" -> "macOS 桌面端"
        "ios" -> if (appIdRaw == "3116") "iOS · 酷狗概念版" else "iOS · 酷狗音乐官方版"
        "tablet" -> if (appIdRaw == "3116") "平板 · 酷狗概念版" else "平板客户端"
        "car" -> "车载客户端"
        "tv" -> "电视大屏端"
        "web" -> "网页端登录"
        else -> if (appIdRaw == "3116") "Android · 酷狗概念版" else "Android · 酷狗音乐官方版"
    }
    val cleanName = devNameRaw.trim().takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
        ?: when (deviceType) {
            "windows" -> "Windows 电脑"
            "mac" -> "Mac 电脑"
            "ios" -> "iPhone 设备"
            "tablet" -> "平板设备"
            "car" -> "车载音响"
            "tv" -> "智能电视"
            "web" -> "酷狗网页端"
            else -> "Android 手机"
        }
    return Triple(cleanName, platformLabel, deviceType)
}

private val HEX_32_REGEX = Regex("^[0-9a-fA-F]{32}$")
private val HEX_CIPHER_REGEX = Regex("^[0-9a-fA-F]{32,}$")

private val KNOWN_DEVICE_LIST_KEYS = listOf(
    "list",
    "dev_list",
    "device_list",
    "dev_lists",
    "lists",
    "devices",
    "devs",
    "dev",
    "dev_info",
    "info",
    "items",
    "records",
    "online_list",
    "online_devs",
    "online_devices",
    "login_devices",
    "login_dev_list",
    "login_dev",
    "app_list"
)

private val PLATFORM_BUCKET_KEYS = listOf(
    "cur_dev",
    "current_device",
    "current",
    "self_dev",
    "other_devs",
    "other_dev",
    "other",
    "mobile",
    "pc",
    "windows",
    "mac",
    "ios",
    "android",
    "tablet",
    "ipad",
    "car",
    "tv",
    "web"
)

private val DEVICE_IDENTITY_KEYS = setOf(
    "mid",
    "t_mid",
    "dev_id",
    "device_id",
    "devid",
    "m_id",
    "machine_id",
    "target_mid",
    "dev_name",
    "devname",
    "device_name",
    "client_name",
    "pc_name",
    "hostname",
    "device_model",
    "dev_model",
    "sys_model",
    "t_appid",
    "t_clientver"
)

internal fun isMatchingCurrentDeviceMid(
    candidateMid: String,
    currentMid: String,
    currentGuid: String = "",
    explicitSelfFlag: Boolean = false
): Boolean {
    if (explicitSelfFlag) return true
    val cand = candidateMid.trim()
    if (cand.isBlank()) return false
    val curMid = currentMid.trim()
    val curGuid = currentGuid.trim()
    if (curMid.isNotBlank() && cand.equals(curMid, ignoreCase = true)) return true
    if (curGuid.isNotBlank() && cand.equals(curGuid, ignoreCase = true)) return true
    if (curMid.isNotBlank() && cand.equals(KugouSigner.md5(curMid), ignoreCase = true)) return true
    if (curGuid.isNotBlank() && cand.equals(KugouSigner.md5(curGuid), ignoreCase = true)) return true
    // 兼容酷狗 /v2/get_dev 返回 32 位十六进制 t_mid（对应本机 39 位十进制 mid 或 guid 的 MD5 形态）
    if (curMid.isNotBlank() && HEX_32_REGEX.matches(cand)) {
        val asDecimalMid = runCatching { java.math.BigInteger(cand, 16).toString() }.getOrNull()
        if (asDecimalMid == curMid) return true
    }
    return false
}

private fun tryDecryptHexJsonElement(rawCipher: String?, encryptKey: String?): JsonElement? {
    if (rawCipher.isNullOrBlank() || encryptKey.isNullOrBlank()) return null
    val clean = rawCipher.trim()
    if (clean.length < 32 || clean.length % 2 != 0 || !HEX_CIPHER_REGEX.matches(clean)) return null
    return runCatching {
        val plain = KugouSigner.decrypt(clean, encryptKey).trim()
        if (plain.startsWith("{") || plain.startsWith("[")) {
            JsonParser.parseString(plain)
        } else {
            null
        }
    }.getOrNull()
}

private fun isLikelyDeviceObject(obj: JsonObject): Boolean {
    val hasDeviceField = obj.keySet().any { it.lowercase(Locale.ROOT) in DEVICE_IDENTITY_KEYS }
    if (!hasDeviceField) return false
    val hasNestedList = KNOWN_DEVICE_LIST_KEYS.any { k -> obj.arr(k)?.let { it.size() > 0 } == true }
    return !hasNestedList
}

private fun collectDeviceObjectsFromElement(
    element: JsonElement?,
    out: MutableList<Pair<JsonObject, Pair<String, Boolean>>>,
    visited: MutableSet<Int>,
    platHint: String = "",
    selfHint: Boolean = false,
    depth: Int = 0
) {
    if (element == null || element.isJsonNull || depth > 4) return
    val identityHash = System.identityHashCode(element)
    if (!visited.add(identityHash)) return

    when {
        element.isJsonArray -> {
            for (child in element.asJsonArray) {
                if (child.isJsonObject) {
                    val obj = child.asJsonObject
                    if (isLikelyDeviceObject(obj)) {
                        out.add(obj to (platHint to selfHint))
                    } else {
                        collectDeviceObjectsFromElement(obj, out, visited, platHint, selfHint, depth + 1)
                    }
                } else if (child.isJsonArray) {
                    collectDeviceObjectsFromElement(child, out, visited, platHint, selfHint, depth + 1)
                }
            }
        }
        element.isJsonObject -> {
            val obj = element.asJsonObject
            if (isLikelyDeviceObject(obj)) {
                out.add(obj to (platHint to selfHint))
                return
            }
            var matchedStructuredKey = false
            for (key in KNOWN_DEVICE_LIST_KEYS) {
                val child = obj.get(key) ?: continue
                if (child.isJsonArray || child.isJsonObject) {
                    matchedStructuredKey = true
                    collectDeviceObjectsFromElement(child, out, visited, platHint, selfHint, depth + 1)
                }
            }
            for (bucketKey in PLATFORM_BUCKET_KEYS) {
                val child = obj.get(bucketKey) ?: continue
                if (child.isJsonArray || child.isJsonObject) {
                    matchedStructuredKey = true
                    val isSelfBucket = bucketKey in setOf("cur_dev", "current_device", "current", "self_dev")
                    val nextPlatHint = when (bucketKey) {
                        "pc", "windows" -> "windows"
                        "mac" -> "mac"
                        "ios" -> "ios"
                        "android" -> "android"
                        "tablet", "ipad" -> "tablet"
                        "car" -> "car"
                        "tv" -> "tv"
                        "web" -> "web"
                        else -> platHint
                    }
                    collectDeviceObjectsFromElement(
                        child,
                        out,
                        visited,
                        platHint = nextPlatHint,
                        selfHint = selfHint || isSelfBucket,
                        depth = depth + 1
                    )
                }
            }
            val nestedData = obj.get("data") ?: obj.get("result")
            if (nestedData != null && (nestedData.isJsonObject || nestedData.isJsonArray)) {
                matchedStructuredKey = true
                collectDeviceObjectsFromElement(nestedData, out, visited, platHint, selfHint, depth + 1)
            }
            if (!matchedStructuredKey) {
                // 通用兜底递归：扫描未知键名下的数组或子对象，防止酷狗服务端调整字段命名导致解析空白
                for ((entryKey, entryVal) in obj.entrySet()) {
                    if (entryVal.isJsonArray || entryVal.isJsonObject) {
                        val lowerKey = entryKey.lowercase(Locale.ROOT)
                        val inferredPlat = when {
                            lowerKey.contains("pc") || lowerKey.contains("win") -> "windows"
                            lowerKey.contains("mac") -> "mac"
                            lowerKey.contains("ios") || lowerKey.contains("iphone") -> "ios"
                            lowerKey.contains("car") -> "car"
                            lowerKey.contains("tv") -> "tv"
                            else -> platHint
                        }
                        collectDeviceObjectsFromElement(entryVal, out, visited, inferredPlat, selfHint, depth + 1)
                    }
                }
            }
        }
    }
}

internal fun parseLoginDevicesFromResponse(
    resp: ApiResponse,
    currentMid: String,
    defaultChannelAppId: String,
    detectedViaStandard: Boolean,
    currentGuid: String = "",
    encryptKey: String? = null
): List<LoginDeviceItem> {
    val rawCandidates = mutableListOf<Pair<JsonObject, Pair<String, Boolean>>>()
    val visited = HashSet<Int>()

    // 1. 优先尝试解密 /v2/get_dev 双向 AES 密文载荷（secu_params / params / enc_data / 密文 data 字符串）
    if (!encryptKey.isNullOrBlank()) {
        val rawBodyDataStr = resp.body.text("data")
        tryDecryptHexJsonElement(rawBodyDataStr, encryptKey)?.let { decrypted ->
            collectDeviceObjectsFromElement(decrypted, rawCandidates, visited)
        }
        val dataNode = resp.data
        val innerDataObj = dataNode.obj("data")
        for (cipherText in listOf(
            dataNode.text("secu_params"),
            dataNode.text("params"),
            dataNode.text("enc_data"),
            dataNode.text("encrypt_data"),
            innerDataObj?.text("secu_params"),
            innerDataObj?.text("params"),
            resp.body.text("secu_params")
        )) {
            tryDecryptHexJsonElement(cipherText, encryptKey)?.let { decrypted ->
                collectDeviceObjectsFromElement(decrypted, rawCandidates, visited)
            }
        }
    }

    // 2. 解析明文响应结构（兼容 data 数组、data.list / dev_list / device_list / devs / 分组桶及未知嵌套结构）
    if (rawCandidates.isEmpty()) {
        val bodyDataEl = resp.body.get("data")
        if (bodyDataEl != null && (bodyDataEl.isJsonArray || bodyDataEl.isJsonObject)) {
            collectDeviceObjectsFromElement(bodyDataEl, rawCandidates, visited)
        }
    }
    if (rawCandidates.isEmpty()) {
        collectDeviceObjectsFromElement(resp.body, rawCandidates, visited)
    }
    if (rawCandidates.isEmpty()) return emptyList()

    val items = mutableListOf<LoginDeviceItem>()
    for ((obj, hints) in rawCandidates) {
        val (platBucketHint, selfBucketHint) = hints
        val mid = (obj.text("t_mid")
            ?: obj.text("mid")
            ?: obj.text("dev_id")
            ?: obj.text("device_id")
            ?: obj.text("devid")
            ?: obj.text("m_id")
            ?: obj.text("machine_id")
            ?: obj.text("target_mid")
            ?: obj.text("guid")
            ?: "").trim()
        val rawDevName = obj.text("dev_name")
            ?: obj.text("devname")
            ?: obj.text("device_name")
            ?: obj.text("client_name")
            ?: obj.text("pc_name")
            ?: obj.text("hostname")
            ?: obj.text("device_model")
            ?: obj.text("dev_model")
            ?: obj.text("sys_model")
            ?: obj.text("phone_model")
            ?: obj.text("terminal_name")
            ?: obj.text("model")
            ?: obj.text("brand")
            ?: obj.text("name")
            ?: obj.text("dev")
            ?: ""
        val appId = (obj.text("t_appid")
            ?: obj.text("appid")
            ?: obj.text("app_id")
            ?: obj.text("client_appid")
            ?: defaultChannelAppId).trim()
        val clientVer = (obj.text("t_clientver")
            ?: obj.text("clientver")
            ?: obj.text("client_ver")
            ?: obj.text("version")
            ?: obj.text("ver")
            ?: "").trim()
        val platRaw = obj.text("plat")
            ?: obj.text("platform")
            ?: obj.text("dev_type")
            ?: obj.text("device_type")
            ?: obj.text("os_type")
            ?: platBucketHint
        val osRaw = obj.text("os")
            ?: obj.text("sys_name")
            ?: obj.text("system")
            ?: obj.text("os_name")
            ?: ""
        val clientTypeRaw = obj.text("client_type")
            ?: obj.text("source")
            ?: obj.text("app_name")
            ?: obj.text("channel")
            ?: ""
        if (mid.isBlank() && rawDevName.isBlank() && clientVer.isBlank()) continue

        val (cleanName, platLabel, deviceType) = classifyLoginDeviceMeta(
            devNameRaw = rawDevName,
            appIdRaw = appId,
            platRaw = platRaw,
            osRaw = osRaw,
            clientTypeRaw = clientTypeRaw
        )
        val rawTimestampCandidates = listOf(
            "login_time",
            "last_login_time",
            "last_active_time",
            "active_time",
            "update_time",
            "online_time",
            "last_time",
            "login_ts",
            "utime",
            "mtime",
            "ltime",
            "create_time",
            "ctime",
            "time",
            "ts",
            "timestamp",
            "login_t",
            "t"
        )
        var loginTimeSec = 0L
        var loginTimeStr = ""
        for (tsKey in rawTimestampCandidates) {
            val numeric = obj.longVal(tsKey)
            if (numeric != null && numeric > 0L) {
                val sec = if (numeric > 10_000_000_000L) numeric / 1000L else numeric
                // 仅采信合理纪元时间戳（2000-01-01 ~ 2100-01-01），防止把短数字标志或踢下线令牌误格式化为时间
                if (sec in 946_684_800L..4_102_444_800L) {
                    loginTimeSec = sec
                    loginTimeStr = formatEpochSeconds(sec)
                    break
                }
            }
            val rawStr = obj.text(tsKey)?.trim().orEmpty()
            if (rawStr.length >= 10 && (rawStr.contains('-') || rawStr.contains('/')) && rawStr.any { it.isDigit() }) {
                loginTimeStr = rawStr.replace('/', '-').take(16)
                break
            }
        }
        if (loginTimeStr.isBlank()) {
            loginTimeStr = listOf(
                "login_time_str",
                "last_login_time_str",
                "last_active_time_str",
                "active_time_str",
                "update_time_str",
                "login_date",
                "last_login_date",
                "time_str"
            ).firstNotNullOfOrNull { k -> obj.text(k)?.trim()?.takeIf { it.isNotBlank() } }.orEmpty()
        }
        val tVal = obj.text("t")
            ?: obj.text("login_t")
            ?: loginTimeSec.takeIf { it > 0L }?.toString().orEmpty()
        val explicitSelf = selfBucketHint ||
            obj.number("is_cur") == 1 ||
            obj.number("is_current") == 1 ||
            obj.number("is_self") == 1 ||
            obj.number("current") == 1
        val isSelf = isMatchingCurrentDeviceMid(
            candidateMid = mid,
            currentMid = currentMid,
            currentGuid = currentGuid,
            explicitSelfFlag = explicitSelf
        )
        items.add(
            LoginDeviceItem(
                mid = mid,
                deviceName = cleanName,
                platform = platLabel,
                deviceType = deviceType,
                appId = appId,
                clientVer = clientVer,
                loginTime = loginTimeStr,
                loginTimestampSec = loginTimeSec,
                t = tVal,
                isCurrentDevice = isSelf,
                canKickOut = !isSelf && mid.isNotBlank(),
                detectedViaStandardChannel = detectedViaStandard
            )
        )
    }
    return items
}

private data class GetDevChannelResult(
    val response: ApiResponse? = null,
    val encryptKey: String = "",
    val failure: Throwable? = null
)

suspend fun MusicApiRepository.fetchLoginDevices(): List<LoginDeviceItem> {
    if (accounts.context()?.session == null) return emptyList()
    var authAttempt = 0
    return auth { ctx ->
        authAttempt += 1
        val session = ctx.session
        val d = device()
        val currentMid = d.mid
        val currentGuid = d.guid

        suspend fun queryGetDevChannel(
            useStandardApp: Boolean,
            platValue: Int
        ): GetDevChannelResult {
            val encrypted = KugouSigner.encrypt(KugouSigner.gson.toJson(mapOf("token" to session.token)))
            val result = suspendRunCatching {
                val appIdStr = if (useStandardApp) "1005" else KugouSigner.APP_ID.toString()
                val clientVerStr = if (useStandardApp) "20489" else KugouSigner.CLIENT_VERSION.toString()
                val clientTimeSec = System.currentTimeMillis() / 1000L
                val clientTimeMs = System.currentTimeMillis()
                val pkPayload = KugouSigner.gson.toJson(mapOf("clienttime_ms" to clientTimeMs, "key" to encrypted.key))
                val pk = KugouSigner.rsa(pkPayload, useStandardKey = useStandardApp).uppercase(Locale.ROOT)
                val body = JsonObject().apply {
                    addProperty("plat", platValue)
                    addProperty("userid", session.userId.toLongOrNull() ?: 0L)
                    addProperty("clienttime_ms", clientTimeMs)
                    addProperty("pk", pk)
                    addProperty("params", encrypted.ciphertext)
                }
                if (!useStandardApp && platValue == 1) {
                    transport.call(
                        path = "/v2/get_dev",
                        host = "https://userinfoservice.kugou.com",
                        session = session,
                        method = "POST",
                        body = body,
                        headers = mapOf(
                            "KG-DEVID" to d.mid,
                            "KG-CLIENTTIMEMS" to clientTimeMs.toString()
                        )
                    )
                } else {
                    val signQuery = sortedMapOf(
                        "appid" to appIdStr,
                        "clienttime" to clientTimeSec.toString(),
                        "clientver" to clientVerStr,
                        "dfid" to d.dfid.ifBlank { "-" },
                        "mid" to d.mid,
                        "token" to session.token,
                        "userid" to session.userId,
                        "uuid" to "-"
                    )
                    val bodyStr = KugouSigner.gson.toJson(body)
                    val sig = if (useStandardApp) {
                        KugouSigner.signatureStandard(signQuery, bodyStr)
                    } else {
                        KugouSigner.signature(signQuery, bodyStr, web = false)
                    }
                    val finalQuery = LinkedHashMap(signQuery).apply { put("signature", sig) }
                    transport.callAdvanced(
                        path = "/v2/get_dev",
                        host = "https://userinfoservice.kugou.com",
                        session = session,
                        query = finalQuery,
                        body = body,
                        method = "POST",
                        headers = mapOf(
                            "KG-DEVID" to d.mid,
                            "KG-CLIENTTIMEMS" to clientTimeMs.toString()
                        ),
                        sign = false,
                        includeDefaultParams = false
                    )
                }
            }
            val err = result.exceptionOrNull()
            if (err is ApiFailure && err.invalidSession) throw err
            return GetDevChannelResult(
                response = result.getOrNull(),
                encryptKey = encrypted.key,
                failure = err
            )
        }

        // 并发探测概念版通道（3116）+ 标准版/Windows 桌面端共享通道（1005 plat=1 & plat=0）+ 云端设备活跃心跳
        val mergedDevices = coroutineScope {
            val conceptDef = async { queryGetDevChannel(useStandardApp = false, platValue = 1) }
            val stdPlat1Def = async { queryGetDevChannel(useStandardApp = true, platValue = 1) }
            val stdPlat0Def = async { queryGetDevChannel(useStandardApp = true, platValue = 0) }
            val activeQueuePresenceDef = async {
                suspendRunCatching {
                    val qBody = JsonObject().apply {
                        addProperty("area_code", "1")
                        add("sources", JsonArray().apply {
                            add("pc")
                            add("mobile")
                            add("tv")
                            add("car")
                        })
                        addProperty("userid", session.userId.toLongOrNull() ?: 0L)
                        addProperty("ret_info", 1)
                        addProperty("token", session.token)
                        addProperty("pagesize", 5)
                    }
                    transport.call(
                        path = "/playque/devque/v1/get_latest_songs",
                        session = session,
                        method = "POST",
                        body = qBody
                    )
                }.getOrNull()
            }

            val cRes = conceptDef.await()
            val s1Res = stdPlat1Def.await()
            val s0Res = stdPlat0Def.await()
            val cResp = cRes.response
            val s1Resp = s1Res.response
            val s0Resp = s0Res.response
            val anyGetDevSucceeded = (cResp?.success == true) || (s1Resp?.success == true) || (s0Resp?.success == true)
            // 首次调用若全部通道均失败且主通道返回 20010 / 20018，触发外层 auth {} 执行一次自动续签重试（不误杀有效登录态）
            if (authAttempt == 1 && !anyGetDevSucceeded && cResp != null && !cResp.success &&
                (cResp.code == 20010 || cResp.code == 20018)
            ) {
                throw ApiFailure(20010, cResp.errorMsg("登录凭证校验失败，请重试"))
            }

            val collected = mutableListOf<LoginDeviceItem>()
            if (cResp != null && cResp.success) {
                collected.addAll(
                    parseLoginDevicesFromResponse(
                        resp = cResp,
                        currentMid = currentMid,
                        defaultChannelAppId = "3116",
                        detectedViaStandard = false,
                        currentGuid = currentGuid,
                        encryptKey = cRes.encryptKey
                    )
                )
            }
            if (s1Resp != null && s1Resp.success) {
                collected.addAll(
                    parseLoginDevicesFromResponse(
                        resp = s1Resp,
                        currentMid = currentMid,
                        defaultChannelAppId = "1005",
                        detectedViaStandard = true,
                        currentGuid = currentGuid,
                        encryptKey = s1Res.encryptKey
                    )
                )
            }
            if (s0Resp != null && s0Resp.success) {
                collected.addAll(
                    parseLoginDevicesFromResponse(
                        resp = s0Resp,
                        currentMid = currentMid,
                        defaultChannelAppId = "1005",
                        detectedViaStandard = true,
                        currentGuid = currentGuid,
                        encryptKey = s0Res.encryptKey
                    )
                )
            }

            // 交叉校准：若 Windows 客户端正在线并同步过云端设备心跳（如 data.pc 或 devices[source=pc]），而 get_dev 未返回该 PC 项则补齐在线视图
            val devQueResp = activeQueuePresenceDef.await()
            if (devQueResp != null && devQueResp.success && collected.none { it.deviceType == "windows" || it.deviceType == "mac" }) {
                val qData = devQueResp.data
                val pcBucket = qData.get("pc")
                fun extractActivePcDevice(node: JsonObject?, fallbackSource: String = "pc"): LoginDeviceItem? {
                    val devMid = node?.text("mid") ?: node?.text("dev_id") ?: ""
                    val devName = node?.text("device_name") ?: node?.text("dev_name") ?: node?.text("client_name") ?: ""
                    val ts = node?.longVal("update_time") ?: node?.longVal("ot") ?: node?.longVal("play_time") ?: 0L
                    val tsSec = if (ts > 10_000_000_000L) ts / 1000L else ts
                    val (cName, pLabel, dType) = classifyLoginDeviceMeta(devName, "1005", fallbackSource, "windows", fallbackSource)
                    val isSelf = isMatchingCurrentDeviceMid(devMid, currentMid, currentGuid)
                    return LoginDeviceItem(
                        mid = devMid.ifBlank { "active_pc_${session.userId}" },
                        deviceName = cName,
                        platform = pLabel,
                        deviceType = dType,
                        appId = "1005",
                        clientVer = node?.text("clientver").orEmpty(),
                        loginTime = if (ts > 0L) formatEpochSeconds(ts) else "近期活跃",
                        loginTimestampSec = tsSec,
                        t = node?.text("t").orEmpty(),
                        isCurrentDevice = isSelf,
                        canKickOut = !isSelf && devMid.isNotBlank() && !node?.text("t").isNullOrBlank(),
                        detectedViaStandardChannel = true
                    )
                }
                when {
                    pcBucket != null && pcBucket.isJsonObject -> {
                        val bObj = pcBucket.asJsonObject
                        val songsArr = bObj.arr("songs") ?: bObj.arr("list") ?: bObj.arr("info")
                        if ((songsArr?.size() ?: 0) > 0 || bObj.has("device_name") || bObj.has("dev_name")) {
                            val firstSongObj = songsArr?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
                            extractActivePcDevice(firstSongObj ?: bObj, "pc")?.let { collected.add(it) }
                        }
                    }
                    pcBucket != null && pcBucket.isJsonArray && pcBucket.asJsonArray.size() > 0 -> {
                        val firstObj = pcBucket.asJsonArray.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
                        extractActivePcDevice(firstObj, "pc")?.let { collected.add(it) }
                    }
                    else -> {
                        val devArr = qData.arr("devices") ?: qData.arr("sources") ?: qData.arr("queues")
                        devArr?.forEach { el ->
                            if (!el.isJsonObject) return@forEach
                            val obj = el.asJsonObject
                            val src = (obj.text("source") ?: obj.text("client_type") ?: obj.text("plat") ?: "").lowercase(Locale.ROOT)
                            if (src.contains("pc") || src.contains("win") || src.contains("desktop")) {
                                extractActivePcDevice(obj, src)?.let { collected.add(it) }
                            }
                        }
                    }
                }
            }

            // 不再静默吞错：若全部 /v2/get_dev 通道均失败/报错且未提取到任何设备，将真实服务端错误码或网络异常透传至 UI
            if (collected.isEmpty() && !anyGetDevSucceeded) {
                val primaryResp = cResp ?: s1Resp ?: s0Resp
                if (primaryResp != null) {
                    val errCode = primaryResp.code
                    val readableMsg = when (errCode) {
                        20028 -> "酷狗风控暂限制设备列表查询（错误码 20028），请稍后重试"
                        20006 -> "酷狗设备接口签名校验未通过（错误码 20006），请稍后重试"
                        20018 -> "登录态校验未通过（错误码 20018），可尝试重新登录后再查看"
                        else -> {
                            val base = primaryResp.errorMsg("酷狗设备管理接口暂不可用")
                            if (errCode != null && errCode != 0 && !base.contains(errCode.toString())) {
                                "$base（错误码 $errCode）"
                            } else {
                                base
                            }
                        }
                    }
                    throw ApiFailure(errCode, readableMsg, primaryResp.ssaCode)
                }
                val primaryFailure = cRes.failure ?: s1Res.failure ?: s0Res.failure
                if (primaryFailure != null) {
                    throw primaryFailure
                }
            }
            collected
        }

        // 按 (mid + appId/deviceType) 智能合并去重，优先保留带有效下线凭证 t 与最新活跃时间的记录
        val dedupedMap = LinkedHashMap<String, LoginDeviceItem>()
        for (item in mergedDevices) {
            val key = if (item.mid.isNotBlank()) {
                "${item.mid.lowercase(Locale.ROOT)}_${item.deviceType}"
            } else {
                "${item.deviceName.lowercase(Locale.ROOT)}_${item.platform}"
            }
            val prev = dedupedMap[key]
            if (prev == null) {
                dedupedMap[key] = item
            } else {
                val preferNew = (prev.t.isBlank() && item.t.isNotBlank()) ||
                    (item.loginTimestampSec > prev.loginTimestampSec)
                dedupedMap[key] = if (preferNew) {
                    item.copy(isCurrentDevice = prev.isCurrentDevice || item.isCurrentDevice)
                } else {
                    prev.copy(
                        t = prev.t.ifBlank { item.t },
                        canKickOut = prev.canKickOut || item.canKickOut,
                        isCurrentDevice = prev.isCurrentDevice || item.isCurrentDevice
                    )
                }
            }
        }

        dedupedMap.values.sortedWith(
            compareByDescending<LoginDeviceItem> { it.isCurrentDevice }
                .thenByDescending { it.deviceType == "windows" || it.deviceType == "mac" }
                .thenByDescending { it.loginTimestampSec }
        )
    }
}

suspend fun MusicApiRepository.kickLoginDevice(target: LoginDeviceItem): Boolean = auth { ctx ->
    val session = ctx.session
    if (session.token.isBlank()) throw ApiFailure(20010, "请先登录酷狗账号")
    if (target.mid.isBlank() || target.mid.startsWith("active_pc_")) return@auth false
    val d = device()
    val h5Token = runCatching { KugouSigner.rsaNoPadLiteToken(session.token) }
        .getOrElse { return@auth false }

    suspend fun attemptKick(callerAppId: String, callerClientVer: String): ApiResponse {
        val clientTimeMs = System.currentTimeMillis()
        val defaultTargetAppId = if (target.detectedViaStandardChannel) "1005" else KugouSigner.APP_ID.toString()
        val defaultTargetVer = if (target.detectedViaStandardChannel) "20489" else KugouSigner.CLIENT_VERSION.toString()
        val query = linkedMapOf(
            "appid" to callerAppId,
            "clientver" to callerClientVer,
            "clienttime" to clientTimeMs.toString(),
            "mid" to d.mid,
            "uuid" to "-",
            "dfid" to d.dfid.ifBlank { "-" },
            "plat" to "1",
            "userid" to session.userId,
            "token" to h5Token,
            "srcappid" to "2919",
            "t_mid" to target.mid,
            "t" to target.t,
            "t_appid" to target.appId.ifBlank { defaultTargetAppId },
            "t_clientver" to target.clientVer.ifBlank { defaultTargetVer }
        )
        query["signature"] = KugouSigner.signature(query, web = true)
        return transport.callAdvanced(
            path = "/loginservice/v1/dev_logout",
            session = session,
            query = query,
            method = "GET",
            sign = false,
            includeDefaultParams = false
        )
    }

    val primaryCaller = if (target.detectedViaStandardChannel) {
        "1005" to "20489"
    } else {
        KugouSigner.APP_ID.toString() to KugouSigner.CLIENT_VERSION.toString()
    }
    var resp = attemptKick(primaryCaller.first, primaryCaller.second)
    if (resp.code == 20010) throw ApiFailure(20010, resp.errorMsg())
    if (!resp.success) {
        val secondaryCaller = if (primaryCaller.first == "1005") {
            KugouSigner.APP_ID.toString() to KugouSigner.CLIENT_VERSION.toString()
        } else {
            "1005" to "20489"
        }
        resp = attemptKick(secondaryCaller.first, secondaryCaller.second)
        if (resp.code == 20010) throw ApiFailure(20010, resp.errorMsg())
    }
    resp.success
}
