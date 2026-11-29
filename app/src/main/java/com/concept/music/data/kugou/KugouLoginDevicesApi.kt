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
        "windows" -> if (appIdRaw == "3116" || appIdRaw == "3166") "Windows · 概念版" else "Windows 桌面端"
        "mac" -> "macOS 桌面端"
        "ios" -> if (appIdRaw == "3116") "iOS · 酷狗概念版" else "iOS 客户端"
        "tablet" -> "平板客户端"
        "car" -> "车载客户端"
        "tv" -> "电视大屏端"
        "web" -> "网页端登录"
        else -> if (appIdRaw == "3116") "Android · 酷狗概念版" else "Android · 酷狗音乐"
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

internal fun parseLoginDevicesFromResponse(
    resp: ApiResponse,
    currentMid: String,
    defaultChannelAppId: String,
    detectedViaStandard: Boolean
): List<LoginDeviceItem> {
    val dataNode = resp.data
    val innerDataObj = dataNode.obj("data")
    val arr: JsonArray? = dataNode.arr("list")
        ?: dataNode.arr("dev_list")
        ?: dataNode.arr("devices")
        ?: dataNode.arr("info")
        ?: innerDataObj?.arr("list")
        ?: innerDataObj?.arr("dev_list")
        ?: innerDataObj?.arr("devices")
        ?: innerDataObj?.arr("info")
        ?: resp.body.arr("data")
        ?: resp.body.arr("list")
    if (arr == null || arr.size() == 0) return emptyList()

    val items = mutableListOf<LoginDeviceItem>()
    for (el in arr) {
        if (!el.isJsonObject) continue
        val obj = el.asJsonObject
        val mid = (obj.text("mid")
            ?: obj.text("t_mid")
            ?: obj.text("dev_id")
            ?: obj.text("device_id")
            ?: obj.text("guid")
            ?: "").trim()
        val rawDevName = obj.text("dev_name")
            ?: obj.text("device_name")
            ?: obj.text("client_name")
            ?: obj.text("pc_name")
            ?: obj.text("hostname")
            ?: obj.text("sys_model")
            ?: obj.text("model")
            ?: obj.text("dev")
            ?: ""
        val appId = (obj.text("appid") ?: obj.text("t_appid") ?: defaultChannelAppId).trim()
        val clientVer = (obj.text("clientver") ?: obj.text("t_clientver") ?: "").trim()
        val platRaw = obj.text("plat") ?: obj.text("platform") ?: ""
        val osRaw = obj.text("os") ?: obj.text("sys_name") ?: obj.text("system") ?: ""
        val clientTypeRaw = obj.text("client_type") ?: obj.text("source") ?: ""
        val (cleanName, platLabel, deviceType) = classifyLoginDeviceMeta(
            devNameRaw = rawDevName,
            appIdRaw = appId,
            platRaw = platRaw,
            osRaw = osRaw,
            clientTypeRaw = clientTypeRaw
        )
        val loginTimeRaw = obj.longVal("login_time")
            ?: obj.longVal("last_login_time")
            ?: obj.longVal("active_time")
            ?: obj.longVal("time")
            ?: obj.longVal("t")
            ?: 0L
        val loginTimeSec = if (loginTimeRaw > 10_000_000_000L) loginTimeRaw / 1000L else loginTimeRaw
        val loginTimeStr = obj.text("login_time_str")
            ?: obj.text("last_login_time_str")
            ?: if (loginTimeRaw > 0L) formatEpochSeconds(loginTimeRaw) else ""
        val tVal = obj.text("t") ?: loginTimeRaw.takeIf { it > 0L }?.toString().orEmpty()
        val isSelf = mid.isNotBlank() && mid == currentMid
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

suspend fun MusicApiRepository.fetchLoginDevices(): List<LoginDeviceItem> {
    if (accounts.context()?.session == null) return emptyList()
    return auth { ctx ->
        val session = ctx.session
        val d = device()
        val currentMid = d.mid

        suspend fun queryGetDevChannel(
            useStandardApp: Boolean,
            platValue: Int
        ): ApiResponse? = suspendRunCatching {
            val appIdStr = if (useStandardApp) "1005" else KugouSigner.APP_ID.toString()
            val clientVerStr = if (useStandardApp) "20489" else KugouSigner.CLIENT_VERSION.toString()
            val clientTimeSec = System.currentTimeMillis() / 1000L
            val clientTimeMs = System.currentTimeMillis()
            val encrypted = KugouSigner.encrypt(KugouSigner.gson.toJson(mapOf("token" to session.token)))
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
                    body = body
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
        }.onFailure { err ->
            if (err is ApiFailure && err.invalidSession) throw err
        }.getOrNull()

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

            val cResp = conceptDef.await()
            if (cResp?.code == 20010) throw ApiFailure(20010, cResp.errorMsg())
            val s1Resp = stdPlat1Def.await()
            val s0Resp = stdPlat0Def.await()

            val collected = mutableListOf<LoginDeviceItem>()
            if (cResp != null) {
                collected.addAll(parseLoginDevicesFromResponse(cResp, currentMid, "3116", detectedViaStandard = false))
            }
            if (s1Resp != null) {
                collected.addAll(parseLoginDevicesFromResponse(s1Resp, currentMid, "1005", detectedViaStandard = true))
            }
            if (s0Resp != null) {
                collected.addAll(parseLoginDevicesFromResponse(s0Resp, currentMid, "1005", detectedViaStandard = true))
            }

            // 交叉校准：若 Windows 客户端正在线并同步过云端设备心跳（如 data.pc 或 devices[source=pc]），而 get_dev 未返回该 PC 项则补齐在线视图
            val devQueResp = activeQueuePresenceDef.await()
            if (devQueResp != null && collected.none { it.deviceType == "windows" || it.deviceType == "mac" }) {
                val qData = devQueResp.data
                val pcBucket = qData.get("pc")
                fun extractActivePcDevice(node: JsonObject?, fallbackSource: String = "pc"): LoginDeviceItem? {
                    val devMid = node?.text("mid") ?: node?.text("dev_id") ?: ""
                    val devName = node?.text("device_name") ?: node?.text("dev_name") ?: node?.text("client_name") ?: ""
                    val ts = node?.longVal("update_time") ?: node?.longVal("ot") ?: node?.longVal("play_time") ?: 0L
                    val tsSec = if (ts > 10_000_000_000L) ts / 1000L else ts
                    val (cName, pLabel, dType) = classifyLoginDeviceMeta(devName, "1005", fallbackSource, "windows", fallbackSource)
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
                        isCurrentDevice = devMid.isNotBlank() && devMid == currentMid,
                        canKickOut = devMid.isNotBlank() && !node?.text("t").isNullOrBlank(),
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
