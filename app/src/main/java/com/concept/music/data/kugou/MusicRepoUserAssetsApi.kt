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
// 1. module/user_grade_info.js: /v2/get_grade_info（并发查询概念版 appid=3116 与标准版官方 App appid=1005 轨道，解决标准版与概念版 d_sec 视图不同步导致的时长滞后）
// 2. /v4/get_grade_info (standard/lite, PR #233 bb8fefa1)
// 3. module/user_detail.js: /v3/get_my_info
// 4. module/user_info.js: /v1/get_my_userinfo）

internal suspend fun MusicApiRepository.userGradeInfoImpl(dSec: Long? = null, diffSec: Long? = null): UserGradeInfo {
    val accountContext = accounts.context()
        ?: return UserGradeInfo(level = 0, score = 0, totalListenMinutes = 0, todayListenMinutes = 0, nextLevelScore = 100, progressPercent = 0f, totalListenSeconds = 0L)

    suspend fun queryOnce(session: KugouSession): Pair<UserGradeInfo?, Boolean> = coroutineScope {
        val clientTime = System.currentTimeMillis() / 1000
        val clientTimeMs = System.currentTimeMillis()
        val userIdNum = session.userId.toLongOrNull() ?: 0L
        val isReport = dSec != null && diffSec != null && dSec > 0L && diffSec > 0L
        val d = device()
        val sawInvalidSession = java.util.concurrent.atomic.AtomicBoolean(false)

        fun inspectInvalidSession(code: Int?) {
            if (code == 20010 || code == 20018) {
                sawInvalidSession.set(true)
            }
        }

        // 1. 并发查询 /v3/get_my_info (module/user_detail.js，仅查询态触发)
        val myInfoLiteDef = async {
            if (isReport) return@async null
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
                inspectInvalidSession(resp.code)
                if (resp.success) resp.data.obj("data") ?: resp.data else null
            }.getOrNull()
        }

        // 2. 并发查询 /v1/get_my_userinfo (module/user_info.js，补齐默认参数与 Android 签名，获取 r_duration 累计听歌时长)
        val relationUserInfoDef = async {
            if (isReport) return@async null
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
                val bodyStr = KugouSigner.gson.toJson(bodyObj)
                val stdSignedQuery: Map<String, String> = if (useStandardCfg) {
                    val baseQ = linkedMapOf(
                        "dfid" to d.dfid.ifBlank { "-" },
                        "mid" to d.mid,
                        "uuid" to "-",
                        "appid" to appId.toString(),
                        "clientver" to clientVer.toString(),
                        "clienttime" to clientTime.toString(),
                        "token" to session.token,
                        "userid" to session.userId
                    )
                    baseQ["signature"] = KugouSigner.signatureStandard(baseQ, bodyStr)
                    baseQ
                } else emptyMap()
                val gatewayResp = suspendRunCatching {
                    transport.callAdvanced(
                        path = "/v1/get_my_userinfo",
                        host = "https://gateway.kugou.com",
                        method = "POST",
                        session = session,
                        query = stdSignedQuery,
                        body = bodyObj,
                        headers = mapOf("x-router" to "relation.user.kugou.com"),
                        sign = !useStandardCfg,
                        includeDefaultParams = !useStandardCfg,
                        idempotent = true
                    )
                }.getOrNull()?.also { inspectInvalidSession(it.code) }?.takeIf { it.success }
                val directResp = gatewayResp ?: suspendRunCatching {
                    transport.callAdvanced(
                        path = "/v1/get_my_userinfo",
                        host = "https://gatewayretry.kugou.com",
                        method = "POST",
                        session = session,
                        query = stdSignedQuery,
                        body = bodyObj,
                        headers = mapOf("x-router" to "relation.user.kugou.com"),
                        sign = !useStandardCfg,
                        includeDefaultParams = !useStandardCfg,
                        idempotent = true
                    )
                }.getOrNull()?.also { inspectInvalidSession(it.code) }?.takeIf { it.success }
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
                inspectInvalidSession(ec)
                if (st == 1 && (ec == null || ec == 0)) {
                    resp.data.obj("data") ?: resp.data
                } else null
            }.getOrNull()

            callV4Grade(useStandardApp = false, useStandardRsa = false, viaGateway = false)
                ?: callV4Grade(useStandardApp = false, useStandardRsa = false, viaGateway = true)
                ?: callV4Grade(useStandardApp = true, useStandardRsa = true, viaGateway = false)
        }

        // 4. 并发查询/上报 /v2/get_grade_info（概念版 appid=3116 与标准版官方 App appid=1005 双轨道对齐）
        suspend fun callV2Grade(
            useStandardApp: Boolean,
            reportMode: Boolean,
            includeTokenInQueryP: Boolean = false
        ): JsonObject? = suspendRunCatching {
            val v2AppId = if (useStandardApp) "1005" else KugouSigner.APP_ID.toString()
            val v2ClientVer = if (useStandardApp) 20489 else 10597
            val v2Salt = if (useStandardApp) KugouSigner.STANDARD_SALT else "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
            val key = KugouSigner.md5("$v2AppId$v2Salt$v2ClientVer$clientTime")
            val p = if (reportMode) {
                val md5 = KugouSigner.md5("${dSec}${diffSec}00")
                val reportJson = KugouSigner.gson.toJson(
                    json(
                        "token" to session.token,
                        "md5" to md5
                    )
                )
                KugouSigner.rsa(reportJson, useStandardKey = useStandardApp).uppercase()
            } else if (includeTokenInQueryP) {
                val innerJson = KugouSigner.gson.toJson(
                    json(
                        "clienttime" to clientTime,
                        "token" to session.token,
                        "userid" to userIdNum
                    )
                )
                KugouSigner.rsa(innerJson, useStandardKey = useStandardApp).uppercase()
            } else {
                val innerJson = KugouSigner.gson.toJson(
                    json(
                        "clienttime" to clientTime,
                        "userid" to userIdNum
                    )
                )
                KugouSigner.rsa(innerJson, useStandardKey = useStandardApp).uppercase()
            }

            val requestBody = if (reportMode) {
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
                    "appid" to v2AppId,
                    "clientver" to v2ClientVer.toString(),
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
                    "appid" to v2AppId,
                    "clientver" to v2ClientVer.toString(),
                    "clienttime" to clientTime,
                    "key" to key
                )
            }

            val v2Headers = mapOf(
                "Content-Type" to "text/plain; charset=ISO-8859-1",
                "User-Agent" to "Android15-1070-$v2ClientVer-201-0-get_user_grade_info-wifi",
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
                    idempotent = !reportMode
                )
            }.getOrNull()?.also {
                if (reportMode) inspectInvalidSession(it.data.number("error_code") ?: it.code)
            }?.takeIf {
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
                idempotent = !reportMode
            )
            val status = response.data.number("status") ?: response.status
            val errorCode = response.data.number("error_code") ?: response.code
            if (reportMode) inspectInvalidSession(errorCode)
            if (status == 1 && (errorCode == null || errorCode == 0)) {
                response.data.obj("data") ?: response.data
            } else null
        }.getOrNull()

        val v2LiteDef = async {
            callV2Grade(useStandardApp = false, reportMode = isReport, includeTokenInQueryP = false)
                ?: if (!isReport) callV2Grade(useStandardApp = false, reportMode = false, includeTokenInQueryP = true) else null
        }
        // 标准版官方 App (appid=1005) 实时 d_sec 通道：查询模式免 token 直查，彻底消除标准版官方 App 与概念版 3116 视图滞后差
        val v2StandardDef = async {
            if (isReport) {
                callV2Grade(useStandardApp = true, reportMode = true)
                    ?: callV2Grade(useStandardApp = true, reportMode = false)
            } else {
                callV2Grade(useStandardApp = true, reportMode = false)
            }
        }

        val gradeLiteData = v2LiteDef.await()
        val gradeStandardData = v2StandardDef.await()
        val v4GradeData = v4GradeDef.await()
        val myInfoLiteData = myInfoLiteDef.await()
        val relationInfoData = relationUserInfoDef.await()

        val rawSources = listOfNotNull(gradeStandardData, gradeLiteData, v4GradeData, myInfoLiteData, relationInfoData)
        if (rawSources.isEmpty()) {
            return@coroutineScope null to sawInvalidSession.get()
        }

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
                src.number("user_y_grade"),
                src.number("grade"),
                src.number("level")
            )
        }.maxOrNull() ?: 0

        val score = allSources.flatMap { src ->
            listOfNotNull(
                src.longNumber("p_current_point"),
                src.longNumber("pCurrentPoint"),
                src.longNumber("score"),
                src.longNumber("user_score")
            )
        }.maxOrNull() ?: 0L

        val nextScore = allSources.flatMap { src ->
            listOfNotNull(
                src.longNumber("p_next_grade_point"),
                src.longNumber("pNextGradePoint"),
                src.longNumber("next_score")
            )
        }.maxOrNull() ?: 0L

        val currentGradeBasePoint = allSources.flatMap { src ->
            listOfNotNull(
                src.longNumber("p_grade_point"),
                src.longNumber("pGradePoint")
            )
        }.maxOrNull() ?: 0L

        val dSecField = allSources.flatMap { src ->
            listOfNotNull(
                src.longNumber("d_sec"),
                src.longNumber("dSec"),
                src.longNumber("listen_sec")
            )
        }.filter { it > 0L }.maxOrNull() ?: 0L

        val durationMinField = allSources.flatMap { src ->
            listOfNotNull(
                src.longNumber("r_duration"),
                src.longNumber("duration"),
                src.longNumber("dura_With_M"),
                src.longNumber("d_min"),
                src.longNumber("listen_duration"),
                src.longNumber("user_duration"),
                src.longNumber("total_duration"),
                src.longNumber("listen_time")?.takeIf { it in 1L until 1_000_000_000L }
            )
        }.filter { it > 0L }.maxOrNull() ?: 0L

        val minFieldInSec = if (durationMinField > 2_000_000L) durationMinField else durationMinField * 60L

        // 将本次接口返回的真实服务端 d_sec（跨概念版 3116 与标准版官方 App 1005 取权威最大值，缺省时回退分钟折算秒数）随 UserGradeInfo 返回
        val rawServerDsec = when {
            dSecField > 0L -> dSecField
            minFieldInSec > 0L -> minFieldInSec
            else -> 0L
        }

        // 直接取 dSecField 与 minFieldInSec 的权威最大值，不叠加任何硬编码账号时长补偿，严格对齐官方服务端数据
        val totalSec = maxOf(dSecField, minFieldInSec)
        val totalMin = totalSec / 60L

        val remainSecFromServer = allSources.firstNotNullOfOrNull { src ->
            src.longNumber("remain_d_sec")
                ?: src.longNumber("need_d_sec")
                ?: src.longNumber("upgrade_need_sec")
                ?: src.longNumber("upgrade_d_sec")
                ?: src.longNumber("next_grade_sec")?.let { nextD ->
                    if (nextD > totalSec) nextD - totalSec else null
                }
                ?: src.longNumber("next_d_sec")?.let { nextD ->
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

        val parsed = UserGradeInfo(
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
        parsed to sawInvalidSession.get()
    }

    return suspendRunCatching {
        val (firstResult, invalidSession) = queryOnce(accountContext.session)
        val shouldRetryWithRefresh = invalidSession && (firstResult == null || (dSec != null && diffSec != null && dSec > 0L && diffSec > 0L))
        if (shouldRetryWithRefresh) {
            val refreshed = suspendRunCatching {
                accounts.refreshSession(accountContext, onInvalidSession = true)
            }.getOrNull()
            if (refreshed != null && refreshed.token != accountContext.session.token) {
                val (retryResult, _) = queryOnce(refreshed)
                if (retryResult != null) {
                    return@suspendRunCatching retryResult
                }
            }
        }
        firstResult ?: throw IllegalStateException("All user grade and my_info endpoints failed")
    }.getOrElse {
        UserGradeInfo(level = 0, score = 0L, totalListenMinutes = 0L, todayListenMinutes = 0L, nextLevelScore = 100L, progressPercent = 0f, totalListenSeconds = 0L)
    }
}

// 云端最近播放

internal suspend fun MusicApiRepository.latestListenSongsImpl(pageSize: Int = 50): List<Song> {
    if (accounts.context()?.session == null) return emptyList()
    return suspendRunCatching {
        auth { ctx ->
            val session = ctx.session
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
                    ).throwIfInvalidSession()
                }.onFailure { if (it is ApiFailure && it.invalidSession) throw it }.getOrNull() ?: break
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
                return@auth enrichedHistory
            }

            val fallbackSongs = suspendRunCatching {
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
                ).throwIfInvalidSession()
                parseSongs(response.data)
            }.onFailure { if (it is ApiFailure && it.invalidSession) throw it }.getOrDefault(emptyList())
            if (fallbackSongs.isNotEmpty()) {
                suspendRunCatching { enrichSongsPrivilegeLite(fallbackSongs) }.getOrDefault(fallbackSongs)
            } else {
                emptyList()
            }
        }
    }.getOrDefault(emptyList())
}

// 同步上报听歌历史至酷狗官方云端

internal suspend fun MusicApiRepository.uploadPlayHistoryImpl(song: Song): Boolean {
    if (accounts.context()?.session == null) return false
    return suspendRunCatching {
        auth { ctx ->
            val session = ctx.session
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

            if (mxid <= 0L) return@auth false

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
            ).throwIfInvalidSession()
            response.status == 1 || response.code == 0 || response.data.number("status") == 1
        }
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
    if (accounts.context()?.session == null) return emptyList()
    val safePageSize = pageSize.coerceIn(1, 50)
    return suspendRunCatching {
        auth { ctx ->
            val session = ctx.session
            val userIdNum = session.userId.toLongOrNull() ?: return@auth emptyList()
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
                ).throwIfInvalidSession()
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
            if (allRawObjects.isEmpty()) return@auth emptyList()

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

            // 按严格位置对齐回填 enrichSongsPrivilegeLite 结果，避免 s.id 为空时 primaryHash 变更导致查表失配
            val indexedSongs = rawItems.mapIndexedNotNull { idx, item -> item.song?.let { idx to it } }
            val enrichedSongs = suspendRunCatching {
                enrichSongsPrivilegeLite(indexedSongs.map { it.second })
            }.getOrDefault(indexedSongs.map { it.second })
            val enrichedByIndex = HashMap<Int, Song>(indexedSongs.size)
            indexedSongs.forEachIndexed { pos, (rawIdx, origSong) ->
                enrichedByIndex[rawIdx] = enrichedSongs.getOrNull(pos) ?: origSong
            }
            rawItems.mapIndexed { idx, item ->
                item.copy(song = enrichedByIndex[idx] ?: item.song)
            }
        }
    }.getOrDefault(emptyList())
}

// 已购专辑 (严格对齐 KuGouMusicApi: /openapi/v1/copyright/get_album_goods，pagesize 上限为 20，采用多页分页 + 并发补全详情)

internal suspend fun MusicApiRepository.userPurchasedAlbumsImpl(page: Int = 1, pageSize: Int = 20): List<PurchasedAlbumItem> {
    if (accounts.context()?.session == null) return emptyList()
    val safePageSize = pageSize.coerceIn(1, 20)
    return suspendRunCatching {
        auth { ctx ->
            val session = ctx.session
            val userIdNum = session.userId.toLongOrNull() ?: return@auth emptyList()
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
                ).throwIfInvalidSession()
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
            if (allRawObjects.isEmpty()) return@auth emptyList()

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
        }
    }.getOrDefault(emptyList())
}
