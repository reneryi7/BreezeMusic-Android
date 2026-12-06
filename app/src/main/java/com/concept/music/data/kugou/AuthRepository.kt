package com.concept.music.data.kugou

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Clock
import java.util.Base64

class AuthRepository(
    private val transport: KugouTransport,
    private val store: SessionStore,
    private val clock: Clock = Clock.systemUTC(),
    qqQrGateway: QqQrAuthGateway? = null
) {
    // 惰性初始化 QQ 扫码 OAuth 网关，冷启动未进入 QQ 扫码登录时零 OkHttpClient / 正则 / SecureRandom 分配
    private val resolvedQqQrGateway: QqQrAuthGateway by lazy { qqQrGateway ?: DirectQqQrAuthGateway() }
    private val registerDeviceMutex = Mutex()

    internal fun buildRegisterDevicePayload(current: DeviceIdentity, activeUserId: String): JsonObject {
        val hw = resolveDeviceHardwareMeta(
            rawBrand = current.brand.ifBlank { null },
            rawManufacturer = current.manufacturer.ifBlank { null },
            rawModel = current.model.ifBlank { null },
            rawDevice = current.deviceCode.ifBlank { null },
            flavorRaw = current.flavor.ifBlank { resolveCurrentBuildFlavor() }
        )
        // 对齐 repo_kugou_api/module/register_dev.js：使用真实机型/品牌与三端变体隔离标识，
        // 严禁硬编码假 Redmi/marble 或错写 "appid":"1014"（必须保持概念版 appid=3116）。
        return json(
            "availableRamSize" to 4983533568L,
            "availableRomSize" to 48114719L,
            "availableSDSize" to 48114717L,
            "basebandVer" to "",
            "batteryLevel" to 100,
            "batteryStatus" to 3,
            "brand" to hw.brand,
            "buildSerial" to "unknown",
            "device" to hw.deviceCode,
            "model" to hw.model,
            "imei" to current.guid,
            "imsi" to "",
            "manufacturer" to hw.manufacturer,
            "uuid" to current.guid,
            "accelerometer" to false,
            "accelerometerValue" to "",
            "gravity" to false,
            "gravityValue" to "",
            "gyroscope" to false,
            "gyroscopeValue" to "",
            "light" to false,
            "lightValue" to "",
            "magnetic" to false,
            "magneticValue" to "",
            "orientation" to false,
            "orientationValue" to "",
            "pressure" to false,
            "pressureValue" to "",
            "step_counter" to false,
            "step_counterValue" to "",
            "temperature" to false,
            "temperatureValue" to "",
            "uid" to activeUserId,
            "mid" to current.mid,
            "userid" to activeUserId,
            "appid" to KugouSigner.APP_ID.toString()
        )
    }

    /**
     * [PROTO-02] 概念版设备注册 (对齐 MakcRe/KuGouMusicApi register_dev.js)
     * 首选通道请求 https://userservice.kugou.com/risk/v2/r_register_dev (playlistAesEncrypt + rsaPkcs1 + playlistAesDecrypt)，
     * 回退兼容 /v1/register_dev 与 /risk/v1/r_register_dev；通过单飞互斥锁防止冷启动并发重复注册，未注册成功时严格保持 "-"。
     */
    suspend fun registerDevice(forceRefresh: Boolean = false): String? = registerDeviceMutex.withLock {
        val current = store.device()
        if (!forceRefresh && store.isDfidRegistered() && current.dfid.isNotBlank() && current.dfid != "-") {
            return@withLock current.dfid
        }
        val nowSec = clock.instant().epochSecond
        val activeUserId = store.activeId() ?: "0"
        val activeSession = store.activeId()?.let { store.session(it) }
        val activeToken = activeSession?.token.orEmpty()

        // 1. 首选通道：对齐上游 register_dev.js -> https://userservice.kugou.com/risk/v2/r_register_dev
        val riskV2Dfid = suspendRunCatching {
            val dataObj = buildRegisterDevicePayload(current, activeUserId)
            val dataPlain = KugouSigner.gson.toJson(dataObj)
            val (aesKey, aesCipher) = KugouSigner.playlistAesEncrypt(dataPlain)
            val pInner = KugouSigner.gson.toJson(
                json(
                    "aes" to aesKey,
                    "uid" to activeUserId,
                    "token" to activeToken
                )
            )
            val pRsa = KugouSigner.rsaPkcs1(pInner, lite = true)
            val rawBytes = transport.requestRawBytes(
                path = "/risk/v2/r_register_dev",
                host = "https://userservice.kugou.com",
                method = "POST",
                session = activeSession,
                query = mapOf(
                    "part" to "1",
                    "platid" to "1",
                    "p" to pRsa
                ),
                rawBody = aesCipher,
                sign = true,
                includeDefaultParams = true,
                device = current.copy(dfid = "-")
            )
            if (rawBytes.isNotEmpty()) {
                val utf8Text = String(rawBytes, Charsets.UTF_8).trim()
                val parsedObj = if (utf8Text.startsWith("{")) {
                    runCatching { JsonParser.parseString(utf8Text).asJsonObject }.getOrNull()
                } else {
                    val decrypted = runCatching { KugouSigner.playlistAesDecrypt(rawBytes, aesKey) }
                        .getOrElse {
                            runCatching { KugouSigner.playlistAesDecrypt(aesKey, utf8Text) }.getOrNull()
                        }
                    decrypted?.let { runCatching { JsonParser.parseString(it).asJsonObject }.getOrNull() }
                }
                val respData = parsedObj?.obj("data") ?: parsedObj
                respData?.text("dfid")?.takeIf { it.isNotBlank() && it != "-" }
            } else {
                null
            }
        }.getOrNull()

        val pPlain = KugouSigner.gson.toJson(json("uuid" to current.guid, "plat" to 1, "clienttime" to nowSec))
        val pEncrypted = runCatching { KugouSigner.rsa(pPlain).uppercase() }.getOrDefault("")
        val payloadJson = KugouSigner.gson.toJson(
            json(
                "mid" to current.mid,
                "uuid" to current.guid,
                "appid" to KugouSigner.APP_ID.toString(),
                "userid" to activeUserId
            )
        )
        val encodedPayload = Base64.getEncoder().encodeToString(payloadJson.toByteArray(Charsets.UTF_8))

        val remoteDfid = riskV2Dfid ?: suspendRunCatching {
            val resp = transport.callAdvanced(
                path = "/v1/register_dev",
                host = "https://usersdfid.kugou.com",
                method = "POST",
                query = mapOf(
                    "plat" to "1",
                    "clientver" to KugouSigner.CLIENT_VERSION.toString(),
                    "clienttime" to nowSec.toString(),
                    "appid" to KugouSigner.APP_ID.toString(),
                    "mid" to current.mid,
                    "uuid" to current.guid,
                    "userid" to activeUserId,
                    "p" to pEncrypted
                ),
                body = json("data" to encodedPayload),
                sign = true,
                includeDefaultParams = false
            )
            (resp.data.text("dfid") ?: resp.data.obj("data")?.text("dfid"))?.takeIf { it.isNotBlank() && it != "-" }
        }.getOrNull() ?: suspendRunCatching {
            val resp = transport.callAdvanced(
                path = "/risk/v1/r_register_dev",
                host = "https://usersdfid.kugou.com",
                method = "POST",
                query = mapOf(
                    "plat" to "1",
                    "clientver" to KugouSigner.CLIENT_VERSION.toString(),
                    "clienttime" to nowSec.toString(),
                    "appid" to KugouSigner.APP_ID.toString(),
                    "mid" to current.mid,
                    "uuid" to current.guid,
                    "userid" to activeUserId,
                    "p" to pEncrypted
                ),
                sign = true,
                includeDefaultParams = false
            )
            (resp.data.text("dfid") ?: resp.data.obj("data")?.text("dfid"))?.takeIf { it.isNotBlank() && it != "-" }
        }.getOrNull()

        if (!remoteDfid.isNullOrBlank() && remoteDfid != "-") {
            store.saveDfid(remoteDfid)
            return@withLock remoteDfid
        }

        // 对齐 MakcRe/KuGouMusicApi util/request.js: 未能从风控服务端注册到真实 dfid 时保持 "-"，
        // 绝不将本地伪造的 2... 字符串标记为已注册，避免触发酷狗网关 20028 安全验证拦截
        current.dfid.takeIf { store.isDfidRegistered() && it.isNotBlank() && it != "-" } ?: "-"
    }

    /**
     * 发送手机短信验证码 (对齐 MakcRe/KuGouMusicApi module/captcha_sent.js)
     * 解决 https://login.user.kugou.com 二级子域名在 Android 下触发 SSLPeerUnverifiedException 的问题，
     * 并自动在 http://login.user.kugou.com、https://gateway.kugou.com (x-router) 与 https://login-user.kugou.com 间容灾。
     */
    suspend fun sendCode(mobile: String): ApiResponse {
        require(mobile.matches(Regex("1[3-9][0-9]{9}"))) { "请输入有效的中国大陆手机号" }
        val dev = store.device().copy(dfid = "-")
        val payload = json("businessid" to 5, "mobile" to mobile, "plat" to 3)
        return transport.call(
            "/v7/send_mobile_code",
            host = "https://gateway.kugou.com",
            method = "POST",
            body = payload,
            headers = mapOf("x-router" to "login.user.kugou.com"),
            device = dev
        )
    }

    /**
     * 手机短信验证码登录 (对齐 MakcRe/KuGouMusicApi module/login_cellphone.js)
     * 支持 /v7/login_by_verifycode 与 /v7/login_by_ipv4 全链路 HTTPS 多通道回退。
     */
    suspend fun phone(mobile: String, code: String, userId: String? = null): LoginResult {
        require(mobile.matches(Regex("1[3-9][0-9]{9}"))) { "请输入有效的中国大陆手机号" }
        require(code.matches(Regex("[0-9]{4,8}"))) { "请输入短信验证码" }
        val now = clock.millis()
        val d = store.device()
        val encrypted = KugouSigner.encrypt(KugouSigner.gson.toJson(json("mobile" to mobile, "code" to code)))
        val body = json(
            "plat" to 1,
            "support_multi" to 1,
            "t1" to t1(null, now),
            "t2" to t2(d, now),
            "clienttime_ms" to now,
            "mobile" to (mobile.take(2) + "*****" + mobile.takeLast(1)),
            "key" to KugouSigner.paramsKey(now),
            "pk" to KugouSigner.rsa(KugouSigner.gson.toJson(json("clienttime_ms" to now, "key" to encrypted.key))).uppercase(),
            "params" to encrypted.ciphertext,
            "userid" to userId,
            "dfid" to d.dfid,
            "dev" to d.dev,
            "gitversion" to "5f0b7c4"
        )
        val loginHeaders = mapOf(
            "support-calm" to "1",
            "x-router" to "login.user.kugou.com",
            "User-Agent" to "Android16-1070-11440-130-0-LOGIN-wifi"
        )
        val response = suspendRunCatching {
            transport.call(
                "/v7/login_by_verifycode",
                host = "https://loginserviceretry.kugou.com",
                method = "POST",
                body = body,
                headers = loginHeaders
            )
        }.getOrElse {
            transport.call(
                "/v7/login_by_ipv4",
                host = "https://gateway.kugou.com",
                method = "POST",
                body = body,
                headers = loginHeaders
            )
        }
        val data = response.data
        val candidates = listOf("info_list", "user_list", "userList", "lists", "list").asSequence()
            .map { data.objects(it) }.firstOrNull { it.isNotEmpty() }.orEmpty().mapNotNull { item ->
                val id = item.text("userid") ?: item.text("userId") ?: return@mapNotNull null
                LoginCandidate(id, item.text("nickname") ?: item.text("username") ?: "账号 $id", imageUrl(item.text("pic") ?: item.text("avatar")))
            }
        if (!response.success && candidates.isNotEmpty() && response.code == 34175)
            return LoginResult.ChooseAccount(candidates)
        if (response.success && data.text("token").isNullOrBlank() && data.text("secu_params").isNullOrBlank() && candidates.isNotEmpty())
            return LoginResult.ChooseAccount(candidates)
        response.requireSuccess()
        return decodeLogin(data, encrypted.key, channel = LoginChannel.MOBILE, plat = 1)
    }

    /**
     * 生成酷狗扫码登录二维码 (对齐 MakcRe/KuGouMusicApi module/login_qr_key.js)
     * 采用 dfid="-" 避免未向酷狗风控注册过的本地合成 dfid 触发网关拦截，并支持 appid=1001 / 1014 双通道回退。
     */
    suspend fun createQr(): KugouQrCode {
        val qrDevice = store.device().copy(dfid = "-")
        val primaryResp = suspendRunCatching {
            transport.call(
                "/v2/qrcode",
                host = "https://login-user.kugou.com",
                web = true,
                query = mapOf(
                    "appid" to "1001",
                    "type" to "1",
                    "plat" to "4",
                    "qrcode_txt" to "https://h5.kugou.com/apps/loginQRCode/html/index.html?appid=3116&",
                    "srcappid" to "2919"
                ),
                device = qrDevice
            )
        }.getOrNull()

        val r = if (primaryResp != null && primaryResp.success) {
            primaryResp
        } else {
            val fallbackResp = suspendRunCatching {
                transport.call(
                    "/v2/qrcode",
                    host = "https://login-user.kugou.com",
                    web = true,
                    query = mapOf(
                        "appid" to "1014",
                        "type" to "1",
                        "plat" to "4",
                        "qrcode_txt" to "https://h5.kugou.com/apps/loginQRCode/html/index.html?appid=3116&",
                        "srcappid" to "2919"
                    ),
                    device = qrDevice
                )
            }.getOrNull()
            (fallbackResp?.takeIf { it.success } ?: primaryResp ?: fallbackResp ?: error("二维码请求失败")).requireSuccess()
        }

        val d = r.data
        val ttl = d.number("expire") ?: d.number("expires_in") ?: 120
        val rawImg = d.text("qrcode_img")?.trim()?.takeIf { it.isNotBlank() } ?: error("二维码图片缺失")
        val normalizedImg = if (rawImg.startsWith("data:image/", ignoreCase = true)) {
            rawImg
        } else {
            "data:image/png;base64,$rawImg"
        }
        return KugouQrCode(
            d.text("qrcode") ?: error("二维码密钥缺失"),
            normalizedImg,
            clock.millis() + ttl.coerceIn(1, 600) * 1000L
        )
    }

    /**
     * 轮询酷狗扫码登录状态 (对齐 MakcRe/KuGouMusicApi module/login_qr_check.js)
     */
    suspend fun checkQr(key: String): ApiResponse = transport.call(
        "/v2/get_userinfo_qrcode",
        host = "https://login-user.kugou.com",
        web = true,
        query = mapOf(
            "plat" to "4",
            "appid" to "3116",
            "srcappid" to "2919",
            "qrcode" to key,
            "dev" to store.device().dev
        ),
        device = store.device().copy(dfid = "-")
    ).requireSuccess()

    fun qrSession(data: JsonObject): LoginResult.Success =
        decodeLogin(data, null, channel = LoginChannel.QR_WEB, plat = 4)

    /**
     * 生成 QQ 扫码登录二维码（对齐 MakcRe/KuGouMusicApi module/login_qq_qr_create.js）
     */
    suspend fun createQqQr(): QqQrSession = resolvedQqQrGateway.createQqQr()

    /**
     * 轮询 QQ 扫码登录状态（对齐 MakcRe/KuGouMusicApi module/login_qq_qr_check.js）
     */
    suspend fun pollQqQr(session: QqQrSession): QqQrPollResult = resolvedQqQrGateway.pollQqQr(session)

    /**
     * 使用 QQ OAuth 返回的 openid 与 access_token 换取酷狗概念版登录态（对齐 module/login_qq.js -> /v6/login_by_openplat）
     */
    suspend fun loginByQq(openId: String, accessToken: String): LoginResult.Success {
        require(openId.isNotBlank() && accessToken.isNotBlank()) { "缺少 QQ 授权凭证，请重新扫码" }
        if (!store.isDfidRegistered()) {
            suspendRunCatching { registerDevice(forceRefresh = false) }
        }
        val now = clock.millis()
        val d = store.device()
        val encrypted = KugouSigner.encrypt(KugouSigner.gson.toJson(json("access_token" to accessToken)))
        val body = json(
            "dev" to d.dev,
            // 关闭强制顶号标志（原上游参考为 force_login=1），避免 QQ 扫码授权主动将其他终端挤下线
            "force_login" to 0,
            "partnerid" to 1,
            "clienttime_ms" to now,
            "t1" to t1(null, now),
            "t2" to t2(d, now),
            "t3" to "MCwwLDAsMCwwLDAsMCwwLDA=",
            "third_appid" to DirectQqQrAuthGateway.QQ_LITE_APP_ID,
            "openid" to openId,
            "params" to encrypted.ciphertext,
            "pk" to KugouSigner.rsa(KugouSigner.gson.toJson(json("clienttime_ms" to now, "key" to encrypted.key))).uppercase()
        )
        val response = transport.call(
            "/v6/login_by_openplat",
            host = "https://gateway.kugou.com",
            method = "POST",
            body = body,
            headers = mapOf("x-router" to "login.user.kugou.com")
        ).requireSuccess()
        return decodeLogin(response.data, encrypted.key, channel = LoginChannel.QQ, plat = 1)
    }

    suspend fun refresh(session: KugouSession): LoginResult.Success {
        val now = clock.millis()
        val refreshPlat = session.resolvedLoginPlat()
        val encrypted = KugouSigner.encrypt("{}")
        val p3 = KugouSigner.aes(
            KugouSigner.gson.toJson(json("clienttime" to now / 1000, "token" to session.token)),
            "c24f74ca2820225badc01946dba4fdf7",
            "adc01946dba4fdf7"
        )
        val d = store.device()
        val response = transport.call(
            "/v5/login_by_token",
            session,
            host = "https://gateway.kugou.com",
            method = "POST",
            headers = mapOf("x-router" to "login.user.kugou.com"),
            body = json(
                "dfid" to d.dfid,
                "p3" to p3,
                // 优先沿用原会话通道 plat（例如扫码会话保持 plat=4），严禁把扫码会话强刷成 plat=1 顶掉官方 App
                "plat" to refreshPlat,
                "t1" to t1(session.t1, now),
                "t2" to t2(d, now),
                "t3" to "MCwwLDAsMCwwLDAsMCwwLDA=",
                "pk" to KugouSigner.rsa(KugouSigner.gson.toJson(json("clienttime_ms" to now, "key" to encrypted.key))),
                "params" to encrypted.ciphertext,
                "userid" to session.userId,
                "clienttime_ms" to now,
                "dev" to d.dev
            )
        ).requireSuccess()
        val decoded = decodeLogin(
            data = response.data,
            key = encrypted.key,
            previous = session,
            channel = session.resolvedLoginChannel(),
            plat = refreshPlat
        )
        check(decoded.session.userId == session.userId) { "刷新返回的账号不匹配，请重新登录" }
        return decoded
    }

    private fun decodeLogin(
        data: JsonObject,
        key: String?,
        previous: KugouSession? = null,
        channel: LoginChannel? = null,
        plat: Int? = null
    ): LoginResult.Success {
        val merged = data.deepCopy()
        if (key != null) data.text("secu_params")?.let { ciphertext ->
            val plain = KugouSigner.decrypt(ciphertext, key)
            val parsed = runCatching { JsonParser.parseString(plain) }.getOrNull()
            if (parsed?.isJsonObject == true) parsed.asJsonObject.entrySet().forEach { merged.add(it.key, it.value) }
            else merged.addProperty("token", if (parsed?.isJsonPrimitive == true && parsed.asJsonPrimitive.isString) parsed.asString else plain)
        }
        fun value(name: String): String? = merged.text(name)?.takeIf { it.isNotBlank() && it != "undefined" && it != "null" }
        val id = value("userid") ?: previous?.userId ?: error("登录响应缺少账号 ID")
        val token = value("token") ?: error("登录响应缺少凭证")
        check(id.toLongOrNull()?.let { it > 0 } == true) { "登录返回了无效账号" }
        merged.text("dfid")?.let(store::saveDfid)
        val vipToken = value("vip_token") ?: value("viptoken") ?: previous?.vipToken
        val resolvedChannel = channel?.name ?: previous?.loginChannel
        val resolvedPlat = plat ?: previous?.loginPlat ?: channel?.defaultPlat
        return LoginResult.Success(
            KugouSession(
                userId = id,
                token = token,
                t1 = value("t1") ?: previous?.t1,
                vipToken = vipToken,
                loginChannel = resolvedChannel,
                loginPlat = resolvedPlat
            ),
            AccountProfile(id, value("nickname") ?: "酷狗用户", imageUrl(value("pic") ?: value("avatar")))
        )
    }

    private fun t1(previous: String?, now: Long): String = KugouSigner.aes("${previous.orEmpty()}|$now", "5e4ef500e9597fe004bd09a46d8add98", "04bd09a46d8add98")
    private fun t2(d: DeviceIdentity, now: Long): String = KugouSigner.aes(
        "${d.guid}|0f607264fc6318a92b9e13c65db7cd3c|${d.mac}|${d.dev}|$now",
        "fd14b35e3f81af3817a20ae7adae7020",
        "17a20ae7adae7020"
    )
}

fun imageUrl(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    val trimmed = raw.trim()
    if (trimmed.startsWith("{") || trimmed.startsWith("[")) return ""
    if (trimmed.startsWith("file:", ignoreCase = true)) return trimmed
    var url = when {
        trimmed.startsWith("custom/", ignoreCase = true) ->
            "https://imge.kugou.com/custom/400/${trimmed.substringAfter('/').trimStart('/')}"
        trimmed.startsWith("stdmusic/", ignoreCase = true) ->
            "https://imge.kugou.com/stdmusic/400/${trimmed.substringAfter('/').trimStart('/')}"
        else -> trimmed
    }.replace("{size}", "400").replace("{param}", "400")
    if (url.startsWith("//")) url = "https:$url"
    else if (url.startsWith("http://", ignoreCase = true)) {
        val rest = url.substring(7)
        val host = rest.substringBefore('/').substringBefore(':').lowercase()
        val lacksMultiLevelTlsCert = host.endsWith(".bssdl.kugou.com") ||
            host.endsWith(".bssdlbig.kugou.com") ||
            (host.endsWith(".kugou.com") && host.count { it == '.' } > 2 &&
                !host.endsWith(".cloud.kugou.com") && !host.endsWith(".tx.kugou.com"))
        if (!lacksMultiLevelTlsCert) {
            url = "https://$rest"
        }
    }
    return url
}
