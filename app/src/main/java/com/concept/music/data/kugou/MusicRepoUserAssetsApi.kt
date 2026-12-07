package com.concept.music.data.kugou

import com.concept.music.data.model.PurchasedAlbumItem
import com.concept.music.data.model.PurchasedSongItem
import com.concept.music.data.model.Song
import com.concept.music.data.model.UserGradeInfo
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withPermit

internal fun MusicApiRepository.resolveStandardClientLocalDiffSecImpl(
    @Suppress("UNUSED_PARAMETER") userId: String,
    @Suppress("UNUSED_PARAMETER") rawServerSeconds: Long
): Long = 0L

// 听歌等级与时长统计（严格对齐 MakcRe/KuGouMusicApi:
// 1. module/user_grade_info.js: /v2/get_grade_info (lite) 与 /v4/get_grade_info (standard, PR #233 bb8fefa1)
// 2. module/user_detail.js: /v3/get_my_info
// 3. module/user_info.js: /v1/get_my_userinfo）

internal suspend fun MusicApiRepository.userGradeInfoImpl(dSec: Long? = null, diffSec: Long? = null): UserGradeInfo = coroutineScope {
    val session = accounts.context()?.session
        ?: return@coroutineScope UserGradeInfo(level = 0, score = 0, totalListenMinutes = 0, todayListenMinutes = 0, nextLevelScore = 100, progressPercent = 0f, totalListenSeconds = 0L)

    suspendRunCatching {
        val clientTime = System.currentTimeMillis() / 1000
        val clientTimeMs = System.currentTimeMillis()
        val userIdNum = session.userId.toLongOrNull() ?: 0L
        val isReport = dSec != null && diffSec != null && dSec > 0L && diffSec > 0L
        val d = device()

        // 1. 并发查询 /v3/get_my_info (module/user_detail.js)
        val myInfoLiteDef = async {
            suspendRunCatching {
                val pkPayload = KugouSigner.gson.toJson(json("token" to session.token, "clienttime" to clientTime))
                val pkRsa = KugouSigner.rsa(pkPayload, useStandardKey = false).uppercase()
                val resp = transport.call(
                    path = "/v3/get_my_info",
                    session = session,
                    query = mapOf("plat" to "1"),
                    method = "POST",
                    body = json(
                        "visit_time" to clientTime,
                        "usertype" to 1,
                        "p" to pkRsa,
                        "userid" to userIdNum
                    ),
                    headers = mapOf("x-router" to "usercenter.kugou.com"),
                    idempotent = true
                )
                if (resp.success) resp.data.obj("data") ?: resp.data else null
            }.getOrNull()
        }

        // 2. 并发查询 /v1/get_my_userinfo (module/user_info.js，获取 r_duration 实时累计听歌时长)
        val relationUserInfoDef = async {
            suspend fun callRelationUserInfo(useStandardCfg: Boolean, useStdRsa: Boolean): JsonObject? = suspendRunCatching {
                val appId = if (useStandardCfg) 1005 else KugouSigner.APP_ID
                val clientVer = if (useStandardCfg) 20489 else KugouSigner.CLIENT_VERSION
                val key = if (useStandardCfg) {
                    KugouSigner.paramsKeyStandard(clientTimeMs, appId = appId, clientVer = clientVer)
                } else {
                    KugouSigner.paramsKey(clientTimeMs)
                }
                val pkMsPayload = KugouSigner.gson.toJson(json("clienttime" to clientTimeMs, "token" to session.token))
                val pkMsRsa = KugouSigner.rsa(pkMsPayload, useStandardKey = useStdRsa).uppercase()
                val bodyObj = json(
                    "p" to pkMsRsa,
                    "appid" to appId,
                    "mid" to d.mid,
                    "clientver" to clientVer,
                    "source" to 0,
                    "clienttime" to clientTimeMs,
                    "uuid" to "-",
                    "userid" to userIdNum,
                    "key" to key
                )
                val gatewayResp = suspendRunCatching {
                    transport.callAdvanced(
                        path = "/v1/get_my_userinfo",
                        host = "https://gateway.kugou.com",
                        method = "POST",
                        session = session,
                        body = bodyObj,
                        headers = mapOf("x-router" to "relation.user.kugou.com"),
                        sign = false,
                        includeDefaultParams = false,
                        idempotent = true
                    )
                }.getOrNull()?.takeIf { it.success }
                val directResp = gatewayResp ?: suspendRunCatching {
                    transport.callAdvanced(
                        path = "/v1/get_my_userinfo",
                        host = "https://gatewayretry.kugou.com",
                        method = "POST",
                        session = session,
                        body = bodyObj,
                        headers = mapOf("x-router" to "relation.user.kugou.com"),
                        sign = false,
                        includeDefaultParams = false,
                        idempotent = true
                    )
                }.getOrNull()?.takeIf { it.success }
                directResp?.let { it.data.obj("data") ?: it.data }
            }.getOrNull()

            callRelationUserInfo(useStandardCfg = false, useStdRsa = false)
                ?: callRelationUserInfo(useStandardCfg = true, useStdRsa = true)
        }

        // 3. 并发查询 v4 协议: https://userinfoservice.kugou.com/v4/get_grade_info
        // 修复 Lgr3/a;->d() 要求 AES-256 (32字节 key = seedMd5.substring(0, 32), 16字节 iv = seedMd5.substring(16, 32))
        // 以及优先使用与当前会话 token 绑定的 appid=3116 + 概念版 RSA 公钥
        val v4GradeDef = async {
            suspend fun callV4Grade(useStandardApp: Boolean, useStandardRsa: Boolean, viaGateway: Boolean): JsonObject? = suspendRunCatching {
                val v4AppId = if (useStandardApp) "1005" else "3116"
                val v4ClientVer = if (useStandardApp) "20489" else "11440"
                val v4AppKey = if (useStandardApp) KugouSigner.STANDARD_SALT else "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
                val reqDsec = if (isReport) dSec!! else 0L
                val reqDiffSec = if (isReport) diffSec!! else 0L
                val md5Val = KugouSigner.md5("${reqDsec}${reqDiffSec}11")
                val aesSeed = KugouSigner.random(16)
                val seedMd5 = KugouSigner.md5(aesSeed)
                val paramsPlain = KugouSigner.gson.toJson(
                    json(
                        "userid" to userIdNum,
                        "token" to session.token,
                        "user_type" to 29,
                        "user_y_type" to 1,
                        "md5" to md5Val
                    )
                )
                val paramsEnc = KugouSigner.aes(paramsPlain, seedMd5.substring(0, 32), seedMd5.substring(16, 32))
                val pkPlain = KugouSigner.gson.toJson(json("clienttime_ms" to clientTimeMs, "key" to aesSeed))
                val pk = KugouSigner.rsa(pkPlain, useStandardKey = useStandardRsa).uppercase()
                val v4Body = json(
                    "plat" to 1,
                    "userid" to userIdNum,
                    "clienttime_ms" to clientTimeMs,
                    "type" to 0,
                    "d_sec" to reqDsec,
                    "diff_sec" to reqDiffSec,
                    "y_type" to 1,
                    "m_type" to 1,
                    "pk" to pk,
                    "params" to paramsEnc,
                    "medal" to true
                )
                val v4BodyStr = KugouSigner.gson.toJson(v4Body)
                val signParams = sortedMapOf(
                    "appid" to v4AppId,
                    "clienttime" to clientTime.toString(),
                    "clientver" to v4ClientVer,
                    "dfid" to d.dfid.ifBlank { "-" },
                    "mid" to d.mid,
                    "userid" to session.userId,
                    "uuid" to d.guid.ifBlank { "-" }
                )
                val signStr = signParams.entries.joinToString("") { "${it.key}=${it.value}" }
                val signature = KugouSigner.md5("$v4AppKey$signStr$v4BodyStr$v4AppKey")
                val queryMap = LinkedHashMap(signParams).apply { put("signature", signature) }
                val baseHeaders = mutableMapOf(
                    "Content-Type" to "application/json; charset=UTF-8",
                    "User-Agent" to "Android15-1070-$v4ClientVer-201-0-get_user_grade_info-wifi",
                    "KG-DEVID" to d.mid,
                    "KG-CLIENTTIMEMS" to clientTimeMs.toString(),
                    "KG-RC" to "1"
                )
                if (viaGateway) {
                    baseHeaders["x-router"] = "userinfoservice.kugou.com"
                }
                val resp = transport.callAdvanced(
                    path = "/v4/get_grade_info",
                    host = if (viaGateway) "https://gateway.kugou.com" else "https://userinfoservice.kugou.com",
                    method = "POST",
                    session = session,
                    query = queryMap,
                    body = v4Body,
                    headers = baseHeaders,
                    sign = false,
                    includeDefaultParams = false,
                    idempotent = !isReport
                )
                val st = resp.data.number("status") ?: resp.status
                val ec = resp.data.number("error_code") ?: resp.code
                if (st == 1 && (ec == null || ec == 0)) {
                    resp.data.obj("data") ?: resp.data
                } else null
            }.getOrNull()

            callV4Grade(useStandardApp = false, useStandardRsa = false, viaGateway = false)
                ?: callV4Grade(useStandardApp = false, useStandardRsa = false, viaGateway = true)
                ?: callV4Grade(useStandardApp = true, useStandardRsa = true, viaGateway = false)
        }

        // 4. 查询或上报概念版 /v2/get_grade_info (module/user_grade_info.js)
        val clientVer = 10597
        val key = KugouSigner.md5("${KugouSigner.APP_ID}LnT6xpN3khm36zse0QzvmgTZ3waWdRSA${clientVer}$clientTime")

        suspend fun callV2Grade(includeTokenInQueryP: Boolean): JsonObject? = suspendRunCatching {
            val p = if (isReport) {
                val md5 = KugouSigner.md5("${dSec}${diffSec}00")
                val reportJson = KugouSigner.gson.toJson(
                    json(
                        "token" to session.token,
                        "md5" to md5
                    )
                )
                KugouSigner.rsa(reportJson).uppercase()
            } else if (includeTokenInQueryP) {
                val innerJson = KugouSigner.gson.toJson(
                    json(
                        "clienttime" to clientTime,
                        "token" to session.token,
                        "userid" to userIdNum
                    )
                )
                KugouSigner.rsa(innerJson).uppercase()
            } else {
                val innerJson = KugouSigner.gson.toJson(
                    json(
                        "clienttime" to clientTime,
                        "userid" to userIdNum
                    )
                )
                KugouSigner.rsa(innerJson).uppercase()
            }

            val requestBody = if (isReport) {
                json(
                    "mid" to d.mid,
                    "type" to 1,
                    "uuid" to d.guid.ifBlank { "-" },
                    "userid" to userIdNum,
                    "d_sec" to dSec!!,
                    "diff_sec" to diffSec!!,
                    "y_type" to 0,
                    "m_type" to 0,
                    "p" to p,
                    "appid" to "3116",
                    "clientver" to clientVer.toString(),
                    "clienttime" to clientTime,
                    "key" to key
                )
            } else {
                json(
                    "mid" to d.mid,
                    "type" to 1,
                    "uuid" to d.guid.ifBlank { "-" },
                    "userid" to userIdNum,
                    "p" to p,
                    "appid" to "3116",
                    "clientver" to clientVer.toString(),
                    "clienttime" to clientTime,
                    "key" to key
                )
            }

            val v2Headers = mapOf(
                "Content-Type" to "text/plain; charset=ISO-8859-1",
                "User-Agent" to "Android15-1070-10597-201-0-get_user_grade_info-wifi",
                "KG-THash" to String.format("%07x", (System.currentTimeMillis() and 0xfffffff)),
                "KG-Rec" to "1",
                "KG-RC" to "1"
            )
            val gatewayResp = suspendRunCatching {
                transport.callAdvanced(
                    path = "/v2/get_grade_info",
                    host = "https://gateway.kugou.com",
                    method = "POST",
                    session = session,
                    body = requestBody,
                    query = mapOf("dfid" to d.dfid.ifBlank { "-" }),
                    headers = v2Headers + ("x-router" to "userinfo.user.kugou.com"),
                    sign = false,
                    includeDefaultParams = false,
                    idempotent = !isReport
                )
            }.getOrNull()?.takeIf {
                val st = it.data.number("status") ?: it.status
                val ec = it.data.number("error_code") ?: it.code
                st == 1 && (ec == null || ec == 0)
            }
            val response = gatewayResp ?: transport.callAdvanced(
                path = "/v2/get_grade_info",
                host = "https://gatewayretry.kugou.com",
                method = "POST",
                session = session,
                body = requestBody,
                query = mapOf("dfid" to d.dfid.ifBlank { "-" }),
                headers = v2Headers + ("x-router" to "userinfo.user.kugou.com"),
                sign = false,
                includeDefaultParams = false,
                idempotent = !isReport
            )
            val status = response.data.number("status") ?: response.status
            val errorCode = response.data.number("error_code") ?: response.code
            if (status == 1 && (errorCode == null || errorCode == 0)) {
                response.data.obj("data") ?: response.data
            } else null
        }.getOrNull()

        val gradeData = callV2Grade(includeTokenInQueryP = false)
            ?: if (!isReport) callV2Grade(includeTokenInQueryP = true) else null
        val v4GradeData = v4GradeDef.await()
        val myInfoLiteData = myInfoLiteDef.await()
        val relationInfoData = relationUserInfoDef.await()

        if (gradeData == null && v4GradeData == null && myInfoLiteData == null && relationInfoData == null) {
            throw IllegalStateException("All user grade and my_info endpoints failed")
        }

        val rawSources = listOfNotNull(gradeData, v4GradeData, myInfoLiteData, relationInfoData)
        val allSources = rawSources.flatMap { src ->
            listOfNotNull(
                src,
                src.obj("data"),
                src.obj("info"),
                src.obj("user_info"),
                src.obj("grade_info")
            )
        }

        val level = allSources.flatMap { src ->
            listOfNotNull(
                src.number("p_grade"),
                src.number("pGrade"),
                src.number("user_grade"),
                src.number("grade"),
                src.number("level")
            )
        }.maxOrNull() ?: 0

        val score = allSources.flatMap { src ->
            listOfNotNull(
                src.text("p_current_point")?.toLongOrNull(),
                src.text("pCurrentPoint")?.toLongOrNull(),
                src.text("score")?.toLongOrNull(),
                src.text("user_score")?.toLongOrNull()
            )
        }.maxOrNull() ?: 0L

        val nextScore = allSources.flatMap { src ->
            listOfNotNull(
                src.text("p_next_grade_point")?.toLongOrNull(),
                src.text("pNextGradePoint")?.toLongOrNull(),
                src.text("next_score")?.toLongOrNull()
            )
        }.maxOrNull() ?: 0L

        val currentGradeBasePoint = allSources.flatMap { src ->
            listOfNotNull(
                src.text("p_grade_point")?.toLongOrNull(),
                src.text("pGradePoint")?.toLongOrNull()
            )
        }.maxOrNull() ?: 0L

        val dSecField = allSources.flatMap { src ->
            listOfNotNull(
                src.text("d_sec")?.toLongOrNull(),
                src.text("dSec")?.toLongOrNull(),
                src.text("listen_sec")?.toLongOrNull()
            )
        }.maxOrNull() ?: 0L

        val durationMinField = allSources.flatMap { src ->
            listOfNotNull(
                src.text("r_duration")?.toLongOrNull(),
                src.text("duration")?.toLongOrNull(),
                src.text("d_min")?.toLongOrNull(),
                src.text("listen_duration")?.toLongOrNull(),
                src.text("user_duration")?.toLongOrNull(),
                src.text("total_duration")?.toLongOrNull(),
                src.text("listen_time")?.toLongOrNull()
            )
        }.maxOrNull() ?: 0L

        val minFieldInSec = if (durationMinField > 2_000_000L) durationMinField else durationMinField * 60L

        // 将本次接口返回的真实服务端 d_sec（缺省时回退分钟折算秒数）随 UserGradeInfo 一起返回，消除多账号共享全局状态
        val rawServerDsec = when {
            dSecField > 0L -> dSecField
            minFieldInSec > 0L -> minFieldInSec
            else -> 0L
        }

        // 直接取 dSecField 与 minFieldInSec 的权威最大值，不叠加任何硬编码账号时长补偿，严格对齐官方服务端数据
        val totalSec = maxOf(dSecField, minFieldInSec)
        val totalMin = totalSec / 60L

        val remainSecFromServer = allSources.firstNotNullOfOrNull { src ->
            src.text("remain_d_sec")?.toLongOrNull()
                ?: src.text("need_d_sec")?.toLongOrNull()
                ?: src.text("upgrade_need_sec")?.toLongOrNull()
                ?: src.text("upgrade_d_sec")?.toLongOrNull()
                ?: src.text("next_grade_sec")?.toLongOrNull()?.let { nextD ->
                    if (nextD > totalSec) nextD - totalSec else null
                }
                ?: src.text("next_d_sec")?.toLongOrNull()?.let { nextD ->
                    if (nextD > totalSec) nextD - totalSec else null
                }
        } ?: 0L

        val (progressPct, remainMins) = UserGradeInfo.computeLevelProgressAndRemain(
            level = level,
            totalMinutes = totalMin,
            totalSeconds = totalSec,
            score = score,
            nextScore = nextScore,
            currentBaseScore = currentGradeBasePoint,
            remainSecondsFromServer = remainSecFromServer
        )

        UserGradeInfo(
            level = level,
            score = score,
            totalListenMinutes = totalMin,
            todayListenMinutes = 0L,
            nextLevelScore = if (nextScore > 0L) nextScore else 100L,
            currentBaseScore = currentGradeBasePoint,
            progressPercent = progressPct,
            totalListenSeconds = totalSec,
            nextLevelRemainMinutes = remainMins,
            rawServerDsec = rawServerDsec
        )
    }.getOrElse {
        UserGradeInfo(level = 0, score = 0L, totalListenMinutes = 0L, todayListenMinutes = 0L, nextLevelScore = 100L, progressPercent = 0f, totalListenSeconds = 0L)
    }
}

// 云端最近播放

internal suspend fun MusicApiRepository.latestListenSongsImpl(pageSize: Int = 50): List<Song> {
    val session = accounts.context()?.session ?: return emptyList()
    val targetCount = pageSize.coerceAtLeast(1)
    val maxCursorPages = if (targetCount > 50) 5 else 1

    val historyCollected = mutableListOf<Song>()
    val seenKeys = HashSet<String>()
    var cursorBp: String? = null
    for (round in 1..maxCursorPages) {
        currentCoroutineContext().ensureActive()
        val bodyObj = json(
            "userid" to (session.userId.toLongOrNull() ?: 0L),
            "token" to session.token,
            "source_classify" to "app",
            "to_subdivide_sr" to 1
        ).apply {
            cursorBp?.takeIf { it.isNotBlank() }?.let { addProperty("bp", it) }
        }
        val response = suspendRunCatching {
            transport.call(
                path = "/playhistory/v1/get_songs",
                session = session,
                method = "POST",
                body = bodyObj,
                idempotent = true
            )
        }.getOrNull() ?: break
        val pageSongs = parseSongs(response.data)
        if (pageSongs.isEmpty()) break
        var added = 0
        for (song in pageSongs) {
            val key = song.hash.ifBlank { song.id }.lowercase()
            if (seenKeys.add(key)) {
                historyCollected.add(song)
                added++
            }
        }
        if (added == 0 || historyCollected.size >= targetCount) break
        val dataObj = response.data.obj("data") ?: response.data
        val nextBp = (dataObj.text("bp") ?: response.data.text("bp") ?: response.body.text("bp"))?.trim()
        if (nextBp.isNullOrBlank() || nextBp == cursorBp) break
        cursorBp = nextBp
    }

    if (historyCollected.isNotEmpty()) {
        val trimmed = if (historyCollected.size > targetCount) historyCollected.take(targetCount) else historyCollected
        val enrichedHistory = suspendRunCatching { enrichSongsPrivilegeLite(trimmed) }.getOrDefault(trimmed)
        recordUserTasteSeeds(enrichedHistory)
        return enrichedHistory
    }

    return suspendRunCatching {
        val response = transport.call(
            path = "/playque/devque/v1/get_latest_songs",
            session = session,
            method = "POST",
            body = json(
                "area_code" to "1",
                "sources" to listOf("pc", "mobile", "tv", "car"),
                "userid" to (session.userId.toLongOrNull() ?: 0L),
                "ret_info" to 1,
                "token" to session.token,
                "pagesize" to targetCount.coerceIn(1, 100)
            ),
            idempotent = true
        )
        parseSongs(response.data)
    }.getOrDefault(emptyList())
}

// 同步上报听歌历史至酷狗官方云端

internal suspend fun MusicApiRepository.uploadPlayHistoryImpl(song: Song): Boolean {
    val session = accounts.context()?.session ?: return false
    var mxid = song.albumAudioId.takeIf { it > 0L }
        ?: song.audioId.takeIf { it > 0L }
        ?: song.mixSongId.toLongOrNull()?.takeIf { it > 0L }
        ?: song.id.toLongOrNull() ?: 0L

    if (mxid <= 0L && song.hash.isNotBlank()) {
        suspendRunCatching {
            val infoResp = transport.callAdvanced(
                path = "/app/i/getSongInfo.php",
                host = "https://m.kugou.com",
                query = mapOf("cmd" to "playInfo", "hash" to song.hash.lowercase()),
                sign = false,
                includeDefaultParams = false
            )
            val resolvedId = infoResp.data.longVal("album_audio_id")
                ?: infoResp.data.longVal("mixsongid")
                ?: infoResp.data.longVal("audio_id")
                ?: infoResp.data.longVal("songid") ?: 0L
            if (resolvedId > 0L) mxid = resolvedId
        }
    }

    if (mxid <= 0L) return false

    return suspendRunCatching {
        val songEntry = JsonObject().apply {
            addProperty("mxid", mxid)
            addProperty("op", 1)
            addProperty("ot", System.currentTimeMillis() / 1000)
            addProperty("pc", 1)
        }
        val songsArray = JsonArray().apply { add(songEntry) }
        val body = JsonObject().apply {
            add("songs", songsArray)
            addProperty("token", session.token)
            addProperty("userid", session.userId.toLongOrNull() ?: 0L)
            addProperty("source_classify", "app")
        }

        val response = transport.call(
            path = "/playhistory/v1/upload_songs",
            session = session,
            method = "POST",
            query = mapOf("plat" to "3", "userid" to session.userId, "token" to session.token),
            body = body
        )
        response.status == 1 || response.code == 0 || response.data.number("status") == 1
    }.getOrDefault(false)
}

internal fun MusicApiRepository.extractPurchasedJsonArray(root: JsonObject): JsonArray? {
    val dataElement = root.get("data")
    if (dataElement != null && dataElement.isJsonArray) {
        return dataElement.asJsonArray
    }
    val keys = listOf(
        "goods", "info", "audio_list", "list", "lists", "songs",
        "album_list", "albums", "goods_list", "rows", "records", "data"
    )
    val candidates = listOfNotNull(root.obj("data"), root)
    for (obj in candidates) {
        for (k in keys) {
            val arr = obj.get(k)?.takeIf { it.isJsonArray }?.asJsonArray
            if (arr != null && arr.size() > 0) return arr
        }
        for (entry in obj.entrySet()) {
            val v = entry.value
            if (v != null && v.isJsonArray && v.asJsonArray.size() > 0) return v.asJsonArray
        }
        for (k in keys) {
            val arr = obj.get(k)?.takeIf { it.isJsonArray }?.asJsonArray
            if (arr != null) return arr
        }
        for (entry in obj.entrySet()) {
            val v = entry.value
            if (v != null && v.isJsonArray) return v.asJsonArray
        }
    }
    return null
}

// 已购单曲 (严格对齐 KuGouMusicApi: /openapi/copyright/v1/audio/get_goods + 分页拉取与批量补全音质标签)

internal suspend fun MusicApiRepository.userPurchasedSongsImpl(page: Int = 1, pageSize: Int = 50): List<PurchasedSongItem> {
    val session = accounts.context()?.session ?: return emptyList()
    val userIdNum = session.userId.toLongOrNull() ?: return emptyList()
    val safePageSize = pageSize.coerceIn(1, 50)
    return suspendRunCatching {
        val allRawObjects = mutableListOf<JsonObject>()
        val seenRawSongKeys = HashSet<String>()
        val pagesToFetch = if (page <= 1) (1..100) else (page..page)
        for (curPage in pagesToFetch) {
            currentCoroutineContext().ensureActive()
            val response = transport.callAdvanced(
                path = "/openapi/copyright/v1/audio/get_goods",
                method = "POST",
                session = session,
                body = json(
                    "appid" to KugouSigner.APP_ID,
                    "userid" to userIdNum,
                    "token" to session.token,
                    "page" to curPage,
                    "pagesize" to safePageSize,
                    "clientver" to KugouSigner.CLIENT_VERSION.toString(),
                    "deleted" to 0,
                    "need_audio_info" to 1,
                    "area_code" to "1"
                ),
                sign = true,
                includeDefaultParams = true,
                idempotent = true
            )
            val list = extractPurchasedJsonArray(response.data) ?: break
            val pageObjs = list.filter { it.isJsonObject }.map { it.asJsonObject }
            if (pageObjs.isEmpty()) break
            var addedInPage = 0
            for (rawObj in pageObjs) {
                val inner = rawObj.obj("audio_info") ?: rawObj.obj("song_info") ?: rawObj
                val key = (inner.text("audio_id") ?: inner.text("songid") ?: inner.text("hash")
                    ?: rawObj.text("audio_id") ?: rawObj.text("goods_id") ?: rawObj.toString()).trim()
                if (seenRawSongKeys.add(key)) {
                    allRawObjects.add(rawObj)
                    addedInPage++
                }
            }
            if (addedInPage == 0 || pageObjs.size < safePageSize) break
        }
        if (allRawObjects.isEmpty()) return emptyList()

        val rawItems = allRawObjects.mapNotNull { rawObj ->
            val o = rawObj.obj("audio_info") ?: rawObj.obj("song_info") ?: rawObj
            val song = parseSong(o)
            val id = o.text("audio_id") ?: o.text("songid") ?: o.text("mixsongid")
                ?: rawObj.text("audio_id") ?: rawObj.text("goods_id") ?: song.id
            if (id.isBlank() && song.hash.isBlank()) return@mapNotNull null

            val name = o.text("songname") ?: o.text("song_name") ?: o.text("audio_name")
                ?: rawObj.text("goods_name") ?: song.title.ifBlank { "已购单曲" }
            val singer = o.text("singername") ?: o.text("singer_name") ?: o.text("author_name")
                ?: rawObj.text("singer_name") ?: song.artist.ifBlank { "未知歌手" }
            val time = rawObj.text("buy_time") ?: rawObj.text("create_time") ?: rawObj.text("pay_time")
                ?: rawObj.text("add_time") ?: o.text("buy_time") ?: ""

            val mergedSong = if (song.title == "未知歌曲" && name.isNotBlank()) {
                song.copy(id = id.ifBlank { song.id }, title = name, artist = singer)
            } else {
                song.copy(id = song.id.ifBlank { id })
            }
            PurchasedSongItem(
                songId = id.ifBlank { mergedSong.id },
                songName = mergedSong.title.ifBlank { name },
                singerName = mergedSong.artist.ifBlank { singer },
                buyTime = time,
                song = mergedSong
            )
        }.distinctBy { it.songId.ifBlank { it.song?.hash.orEmpty() } }

        val songsToEnrich = rawItems.mapNotNull { it.song }
        val enrichedSongs = suspendRunCatching { enrichSongsPrivilegeLite(songsToEnrich) }.getOrDefault(songsToEnrich)
        val enrichedMap = enrichedSongs.associateBy { it.id.ifBlank { it.hash } }
        rawItems.map { item ->
            val updatedSong = item.song?.let { s -> enrichedMap[s.id.ifBlank { s.hash }] ?: s }
            item.copy(song = updatedSong)
        }
    }.getOrDefault(emptyList())
}

// 已购专辑 (严格对齐 KuGouMusicApi: /openapi/v1/copyright/get_album_goods，pagesize 上限为 20，采用多页分页 + 并发补全详情)

internal suspend fun MusicApiRepository.userPurchasedAlbumsImpl(page: Int = 1, pageSize: Int = 20): List<PurchasedAlbumItem> {
    val session = accounts.context()?.session ?: return emptyList()
    val userIdNum = session.userId.toLongOrNull() ?: return emptyList()
    val safePageSize = pageSize.coerceIn(1, 20)
    return suspendRunCatching {
        val allRawObjects = mutableListOf<JsonObject>()
        val seenRawAlbumIds = HashSet<String>()
        val pagesToFetch = if (page <= 1) (1..100) else (page..page)
        for (curPage in pagesToFetch) {
            currentCoroutineContext().ensureActive()
            val response = transport.callAdvanced(
                path = "/openapi/v1/copyright/get_album_goods",
                method = "POST",
                session = session,
                body = json(
                    "appid" to KugouSigner.APP_ID,
                    "userid" to userIdNum,
                    "token" to session.token,
                    "page" to curPage,
                    "pagesize" to safePageSize,
                    "clientver" to KugouSigner.CLIENT_VERSION.toString(),
                    "deleted" to 0
                ),
                sign = true,
                includeDefaultParams = true,
                idempotent = true
            )
            val list = extractPurchasedJsonArray(response.data) ?: break
            val pageObjs = list.filter { it.isJsonObject }.map { it.asJsonObject }
            if (pageObjs.isEmpty()) break
            var addedInPage = 0
            for (rawObj in pageObjs) {
                val inner = rawObj.obj("album_info") ?: rawObj.obj("goods_info") ?: rawObj
                val key = (inner.text("album_id") ?: inner.text("albumid") ?: inner.text("AlbumID")
                    ?: rawObj.text("album_id") ?: rawObj.text("goods_id") ?: rawObj.text("id") ?: rawObj.toString()).trim()
                if (seenRawAlbumIds.add(key)) {
                    allRawObjects.add(rawObj)
                    addedInPage++
                }
            }
            if (addedInPage == 0 || pageObjs.size < safePageSize) break
        }
        if (allRawObjects.isEmpty()) return emptyList()

        val parsedDrafts = allRawObjects.mapNotNull { rawObj ->
            val o = rawObj.obj("album_info") ?: rawObj.obj("goods_info") ?: rawObj
            val id = o.text("album_id") ?: o.text("albumid") ?: o.text("AlbumID")
                ?: rawObj.text("album_id") ?: rawObj.text("albumid") ?: rawObj.text("target_id")
                ?: rawObj.text("res_id") ?: rawObj.text("goods_id") ?: rawObj.text("id") ?: ""
            if (id.isBlank()) return@mapNotNull null

            val name = o.text("album_name") ?: o.text("AlbumName") ?: o.text("albumname") ?: o.text("name")
                ?: rawObj.text("album_name") ?: rawObj.text("goods_name") ?: ""
            val singer = o.text("author_name") ?: o.text("singer_name") ?: o.text("singername")
                ?: o.text("artist_name") ?: rawObj.text("author_name") ?: rawObj.text("singer_name") ?: ""
            val coverRaw = o.text("sizable_cover") ?: o.text("album_img") ?: o.text("img")
                ?: o.text("imgurl") ?: o.text("cover") ?: o.text("pic") ?: o.text("cover_url")
                ?: rawObj.text("sizable_cover") ?: rawObj.text("album_img") ?: rawObj.text("img")
                ?: rawObj.text("cover")
            val coverUrl = imageUrl(coverRaw)
            val count = o.number("song_count") ?: o.number("songcount") ?: o.number("audio_count")
                ?: rawObj.number("song_count") ?: rawObj.number("audio_count") ?: 0
            val time = rawObj.text("buy_time") ?: rawObj.text("create_time") ?: rawObj.text("pay_time")
                ?: rawObj.text("add_time") ?: o.text("buy_time") ?: ""

            PurchasedAlbumItem(
                albumId = id,
                albumName = name,
                singerName = singer,
                coverUrl = coverUrl,
                songCount = count,
                buyTime = time
            )
        }.distinctBy { it.albumId }

        // 受限 3 路并发补全缺失专辑基础信息；严禁为了统计曲目数对每张专辑发起灾难性 N+1 albumSongs() 全曲目抓取
        val detailSemaphore = kotlinx.coroutines.sync.Semaphore(3)
        coroutineScope {
            parsedDrafts.map { draft ->
                async {
                    var name = draft.albumName
                    var singer = draft.singerName
                    var coverUrl = draft.coverUrl
                    var count = draft.songCount
                    if (name.isBlank() || coverUrl.isBlank() || singer.isBlank()) {
                        val detail = detailSemaphore.withPermit {
                            suspendRunCatching { albumDetail(draft.albumId) }.getOrNull()
                        }
                        if (detail != null) {
                            if (name.isBlank() && detail.name.isNotBlank()) name = detail.name
                            if (singer.isBlank() && detail.artist.isNotBlank()) singer = detail.artist
                            if (coverUrl.isBlank() && detail.coverUrl.isNotBlank()) coverUrl = detail.coverUrl
                            if (count <= 0 && detail.songCount > 0) count = detail.songCount
                        }
                    }
                    draft.copy(
                        albumName = name.ifBlank { "数字专辑" },
                        singerName = singer.ifBlank { "群星" },
                        coverUrl = coverUrl,
                        songCount = count
                    )
                }
            }.map { it.await() }
        }
    }.getOrDefault(emptyList())
}
