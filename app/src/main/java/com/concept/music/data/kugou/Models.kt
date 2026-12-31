package com.concept.music.data.kugou

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import kotlinx.coroutines.CancellationException
import java.time.*
import java.time.format.DateTimeFormatter

/**
 * 协程安全异常捕获包装器：遇到 [CancellationException] 时立即重抛以保持结构化并发取消传播，
 * 杜绝因取消协程被吞没引发的空缓存投毒与僵尸重试请求风暴。
 */
inline fun <R> suspendRunCatching(block: () -> R): Result<R> = try {
    Result.success(block())
} catch (c: CancellationException) {
    throw c
} catch (t: Throwable) {
    Result.failure(t)
}

internal fun JsonElement?.asSafeJsonObject(): JsonObject? =
    this?.takeIf { it.isJsonObject }?.asJsonObject

internal fun JsonElement?.asSafeJsonArray(): JsonArray? =
    this?.takeIf { it.isJsonArray }?.asJsonArray

internal fun JsonElement?.asSafeString(): String? {
    val prim = this?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive ?: return null
    return runCatching { prim.asString }.getOrNull()
}

internal fun JsonElement?.asSafeLong(): Long? {
    val prim = this?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive ?: return null
    if (prim.isNumber) {
        return runCatching { prim.asLong }.getOrNull()
            ?: runCatching { prim.asString.trim().toLongOrNull() }.getOrNull()
    }
    if (prim.isString) {
        return prim.asString.trim().toLongOrNull()
    }
    return null
}

internal fun JsonElement?.asSafeInt(): Int? {
    val prim = this?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive ?: return null
    if (prim.isNumber) {
        return runCatching { prim.asInt }.getOrNull()
            ?: runCatching { prim.asString.trim().toIntOrNull() }.getOrNull()
    }
    if (prim.isString) {
        return prim.asString.trim().toIntOrNull()
    }
    return null
}

internal fun JsonElement?.asSafeBoolean(): Boolean? {
    val prim = this?.takeIf { it.isJsonPrimitive }?.asJsonPrimitive ?: return null
    return when {
        prim.isBoolean -> prim.asBoolean
        prim.isNumber -> runCatching { prim.asInt != 0 }.getOrNull()
        prim.isString -> when (prim.asString.trim().lowercase(java.util.Locale.ROOT)) {
            "true", "1" -> true
            "false", "0" -> false
            else -> null
        }
        else -> null
    }
}

private fun toJsonElement(value: Any?): JsonElement? = when (value) {
    null -> null
    is JsonElement -> value
    is Number -> JsonPrimitive(value)
    is Boolean -> JsonPrimitive(value)
    is String -> JsonPrimitive(value)
    is Iterable<*> -> JsonArray().apply {
        for (item in value) {
            when (val el = toJsonElement(item)) {
                null -> add(JsonNull.INSTANCE)
                else -> add(el)
            }
        }
    }
    is Array<*> -> JsonArray().apply {
        for (item in value) {
            when (val el = toJsonElement(item)) {
                null -> add(JsonNull.INSTANCE)
                else -> add(el)
            }
        }
    }
    is Map<*, *> -> JsonObject().apply {
        for ((k, v) in value) {
            val key = k?.toString() ?: continue
            toJsonElement(v)?.let { add(key, it) }
        }
    }
    else -> JsonPrimitive(value.toString())
}

internal fun JsonObject.text(key: String): String? = get(key).asSafeString()
internal fun JsonObject.number(key: String): Int? = get(key).asSafeInt()
internal fun JsonObject.longNumber(key: String): Long? = get(key).asSafeLong()
internal fun JsonObject.obj(key: String): JsonObject? = get(key).asSafeJsonObject()
internal fun JsonObject.arr(key: String): JsonArray? = get(key).asSafeJsonArray()
internal fun JsonObject.objects(key: String): List<JsonObject> = arr(key)
    ?.mapNotNull { it.asSafeJsonObject() }.orEmpty()
internal fun json(vararg values: Pair<String, Any?>): JsonObject = JsonObject().apply {
    values.forEach { (key, value) ->
        toJsonElement(value)?.let { add(key, it) }
    }
}

val CHINA_ZONE: ZoneId = ZoneId.of("Asia/Shanghai")
fun today(clock: Clock = Clock.systemUTC()): String = LocalDate.now(clock.withZone(CHINA_ZONE)).toString()

enum class LoginChannel(val defaultPlat: Int) {
    QR_WEB(4),
    QQ(1),
    MOBILE(1),
    LEGACY(1);

    companion object {
        fun fromRaw(raw: String?): LoginChannel? {
            val clean = raw?.trim()?.uppercase(java.util.Locale.ROOT).orEmpty()
            if (clean.isEmpty()) return null
            return entries.firstOrNull { it.name == clean }
        }
    }
}

data class KugouSession(
    val userId: String,
    val token: String,
    val t1: String? = null,
    val vipToken: String? = null,
    val loginChannel: String? = null,
    val loginPlat: Int? = null
) {
    /**
     * 解析会话来源通道（兼容旧版 JSON 缺失字段时 Gson 反序列化为 null 的场景）。
     */
    fun resolvedLoginChannel(): LoginChannel = LoginChannel.fromRaw(loginChannel) ?: LoginChannel.LEGACY

    /**
     * 解析续签与设备探测优先沿用的 plat 通道：
     * - 显式记录了有效正整数 loginPlat 时优先沿用；
     * - 否则按 loginChannel 默认值回退（QR_WEB -> 4；QQ / MOBILE / LEGACY -> 1）。
     */
    fun resolvedLoginPlat(): Int {
        val explicit = loginPlat
        if (explicit != null && explicit > 0) return explicit
        return resolvedLoginChannel().defaultPlat
    }

    /** 是否为酷狗扫码跨端会话（plat=4），严禁强刷为 plat=1 移动端通道顶掉官方 App */
    fun isQrWebSession(): Boolean =
        resolvedLoginChannel() == LoginChannel.QR_WEB || resolvedLoginPlat() == 4
}

data class DeviceIdentity(
    val guid: String,
    val mid: String,
    val dev: String,
    val mac: String = "02:00:00:00:00:00",
    val dfid: String = "-",
    val brand: String = "",
    val manufacturer: String = "",
    val model: String = "",
    val deviceCode: String = "",
    val flavor: String = ""
)
data class AccountProfile(val userId: String, val nickname: String = "酷狗用户", val avatarUrl: String = "")
data class SavedAccount(val userId: String, val nickname: String = "酷狗用户", val avatarUrl: String = "",
    val autoClaim: Boolean = false, val completedDay: String? = null, val needsLogin: Boolean = false)
data class AccountContext(val session: KugouSession, val generation: Long)
data class KugouQrCode(val key: String, val imageUrl: String, val expiresAt: Long)
data class QqQrSession(
    val imageUrl: String,
    val expiresAt: Long,
    val qrsig: String,
    val ptQrToken: Int,
    val ptLoginSig: String,
    val ptOpenLoginData: String,
    val xloginUrl: String,
    val cookies: Map<String, String>
) {
    override fun toString(): String = "QqQrSession(expiresAt=$expiresAt, ptQrToken=$ptQrToken)"
}
data class QqOAuthCredential(
    val openId: String,
    val accessToken: String
) {
    override fun toString(): String = "QqOAuthCredential(openId=${openId.take(4)}***)"
}
sealed interface QqQrPollResult {
    data class Waiting(val updatedCookies: Map<String, String>) : QqQrPollResult
    data class Scanned(val updatedCookies: Map<String, String>, val message: String) : QqQrPollResult
    data class Expired(val message: String) : QqQrPollResult
    data class Refused(val message: String) : QqQrPollResult
    data class Authorized(val credential: QqOAuthCredential) : QqQrPollResult
    data class Failed(val code: String, val message: String) : QqQrPollResult
}
data class LoginCandidate(val userId: String, val nickname: String, val avatarUrl: String)
sealed interface LoginResult {
    data class Success(val session: KugouSession, val profile: AccountProfile) : LoginResult
    data class ChooseAccount(val accounts: List<LoginCandidate>) : LoginResult
}
enum class AuthState { GUEST, RESTORING, READY, NEEDS_LOGIN }
data class AccountState(val accounts: List<SavedAccount> = emptyList(), val currentId: String? = null,
    val profile: AccountProfile? = null, val auth: AuthState = AuthState.GUEST, val profileFresh: Boolean = false,
    val message: String? = null) {
    val current: SavedAccount? get() = accounts.find { it.userId == currentId }
}

data class VipBenefit(val type: String, val active: Boolean, val expiresAt: Instant?, val rawExpiry: String?) {
    val label: String get() = if (type == "svip") "概念版权益" else "畅听 VIP"
    fun display(): String = if (!active) "$label：未开通" else "$label：有效 · " +
        (expiresAt?.atZone(CHINA_ZONE)?.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")) ?: "到期时间未知")
}
data class VipSnapshot(
    val benefits: List<VipBenefit> = emptyList(),
    val checked: Boolean = false,
    val vipType: Int = 0
) {
    val isVip: Boolean get() = benefits.any { it.active }
    fun active(type: String): Boolean = benefits.any { it.type == type && it.active }
    companion object {
        fun parse(data: JsonObject, clock: Clock = Clock.systemUTC()): VipSnapshot {
            val hasBusiArray = data.get("busi_vip")?.isJsonArray == true
            val hasExplicitNonVip = data.has("is_vip") || data.has("vip_type") || data.has("user_type")
            check(hasBusiArray || hasExplicitNonVip) { "会员响应缺少权益列表，无法确认会员状态" }
            val now = clock.instant()
            val items = data.objects("busi_vip")
            val topIsVip = data.number("is_vip") == 1
            val topVipType = data.number("vip_type") ?: 0
            val topRawExpiry = data.nonBlankText("vip_end_time")
                ?: data.nonBlankText("su_vip_end_time")
                ?: data.nonBlankText("svip_end_time")
                ?: data.nonBlankText("m_end_time")
            val topExpiry = parseExpiry(topRawExpiry)
            val topActive = topIsVip && (topExpiry == null || topExpiry.isAfter(now))

            val parsedBenefits = listOf("tvip", "svip").map { type ->
                val matching = items.filter {
                    val pt = it.text("product_type")?.lowercase().orEmpty()
                    if (type == "tvip") pt == "tvip" || pt == "dvip" || pt == "qvip"
                    else pt == type
                }
                val activeMatches = matching.mapNotNull { candidate ->
                    if (candidate.number("is_vip") != 1) return@mapNotNull null
                    val raw = candidate.text("vip_end_time")
                    val expiry = parseExpiry(raw)
                    if (expiry == null || expiry.isAfter(now)) {
                        Triple(candidate, expiry, raw)
                    } else null
                }
                val chosenActive = activeMatches.maxWithOrNull(
                    compareBy<Triple<JsonObject, Instant?, String?>> { it.second != null }
                        .thenBy { it.second ?: Instant.MAX }
                )
                if (chosenActive != null) {
                    VipBenefit(type, true, chosenActive.second, chosenActive.third)
                } else {
                    val fallbackItem = matching.firstOrNull { it.number("is_vip") == 1 } ?: matching.firstOrNull()
                    val raw = fallbackItem?.text("vip_end_time")
                    val expiry = parseExpiry(raw)
                    val isBusiActive = fallbackItem?.number("is_vip") == 1 && (expiry == null || expiry.isAfter(now))
                    // 兜底：若 busi_vip 未包含该条目但顶层明确标记 is_vip=1，则按 vip_type 映射权益状态，防止正式 VIP 误报未开通
                    val matchesTopFallback = !isBusiActive && fallbackItem == null && topActive && (
                        (type == "svip" && topVipType == 6) ||
                            (type == "tvip" && topVipType != 6)
                        )
                    if (matchesTopFallback) {
                        VipBenefit(type, true, topExpiry, topRawExpiry)
                    } else {
                        VipBenefit(type, isBusiActive, expiry, raw)
                    }
                }
            }
            val resolvedVipType = when {
                topVipType > 0 -> topVipType
                parsedBenefits.any { it.type == "svip" && it.active } -> 6
                parsedBenefits.any { it.active } -> 1
                else -> 0
            }
            return VipSnapshot(parsedBenefits, checked = true, vipType = resolvedVipType)
        }
        fun parseExpiry(value: String?): Instant? {
            if (value.isNullOrBlank()) return null
            value.toLongOrNull()?.let { n -> return runCatching {
                if (n > 10_000_000_000L) Instant.ofEpochMilli(n) else Instant.ofEpochSecond(n)
            }.getOrNull() }
            return runCatching { Instant.parse(value) }.getOrNull()
                ?: runCatching { OffsetDateTime.parse(value.replace(' ', 'T')).toInstant() }.getOrNull()
                ?: runCatching { LocalDateTime.parse(value.replace(' ', 'T')).atZone(CHINA_ZONE).toInstant() }.getOrNull()
                ?: runCatching { LocalDate.parse(value).plusDays(1).atStartOfDay(CHINA_ZONE).toInstant() }.getOrNull()
        }
    }
}
data class VipDayRecord(val day: String, val received: Boolean, val type: String)
enum class ClaimOutcome { SUCCESS, ALREADY_DONE, UPGRADE_FAILED, PENDING, NEEDS_VERIFICATION, FAILED }
data class VipClaimResult(val outcome: ClaimOutcome, val message: String)
data class VipUiState(val snapshot: VipSnapshot = VipSnapshot(), val records: List<VipDayRecord> = emptyList(),
    val fresh: Boolean = false, val busy: Boolean = false, val result: VipClaimResult? = null, val error: String? = null)

private val ERROR_TEXT_KEYS = listOf(
    "error_msg",
    "errmsg",
    "err_msg",
    "error",
    "msg",
    "message",
    "reason",
    "tips"
)

internal fun JsonObject.nonBlankText(key: String): String? =
    text(key)?.trim()?.takeIf {
        it.isNotEmpty() &&
            !it.equals("null", ignoreCase = true) &&
            !it.equals("undefined", ignoreCase = true)
    }

data class ApiResponse(val body: JsonObject, val ssaCode: String? = null, val httpCode: Int = 200) {
    val data: JsonObject get() = body.obj("data") ?: body
    val code: Int?
        get() = body.number("error_code")
            ?: body.number("err_code")
            ?: body.number("errcode")
            ?: body.obj("data")?.let { d ->
                d.number("error_code") ?: d.number("err_code") ?: d.number("errcode")
            }
    val status: Int? get() = body.number("status")
    val effectiveSsaCode: String?
        get() = ssaCode?.trim()?.takeIf { it.isNotEmpty() }
            ?: body.nonBlankText("ssaCode")
            ?: body.nonBlankText("ssa_code")
            ?: body.obj("data")?.let { d ->
                d.nonBlankText("ssaCode") ?: d.nonBlankText("ssa_code")
            }
    val success: Boolean
        get() {
            if (httpCode !in 200..299) return false
            if (code != null && code != 0) return false
            if (status == 1 || (status == null && code == 0)) return true
            if (status == null) {
                val nested = body.obj("data")
                if (nested != null && nested.number("status") == 1) return true
            }
            return false
        }

    fun resolveErrorMessage(fallback: String? = null): String {
        val nested = body.obj("data")
        val extracted = ERROR_TEXT_KEYS.firstNotNullOfOrNull { key -> body.nonBlankText(key) }
            ?: nested?.let { d -> ERROR_TEXT_KEYS.firstNotNullOfOrNull { key -> d.nonBlankText(key) } }
        if (!extracted.isNullOrBlank()) return extracted

        val errCode = code
        return when {
            errCode == 20028 || !effectiveSsaCode.isNullOrBlank() -> "触发酷狗安全验证，请稍后重试或完成验证"
            errCode == 20010 || errCode == 20018 -> "登录状态已过期或凭证待刷新，请重试"
            errCode == 34175 -> "该手机号关联多个酷狗账号，请选择对应账号"
            errCode == 131001 || errCode == 20030 -> "今日权益已领取"
            httpCode == 429 -> "请求过于频繁，酷狗网关暂时限流，请稍后再试"
            httpCode == 408 || httpCode == 504 -> "酷狗网关响应超时（HTTP $httpCode），请稍后重试"
            httpCode in 500..599 -> "酷狗服务器暂时繁忙（HTTP $httpCode），请稍后重试"
            httpCode == 401 || httpCode == 403 -> "酷狗网关访问受限（HTTP $httpCode），请稍后重试"
            httpCode == 404 -> "请求的酷狗接口通道暂不可用（HTTP 404）"
            !fallback.isNullOrBlank() -> fallback
            errCode != null && errCode != 0 -> "酷狗服务请求未通过"
            else -> "酷狗服务响应暂未就绪，请稍后重试"
        }
    }

    fun requireSuccess(): ApiResponse {
        if (!success) throw ApiFailure(code, resolveErrorMessage(), effectiveSsaCode)
        return this
    }
}
class ApiFailure(val code: Int?, message: String, val eventId: String? = null) : Exception(message) {
    val invalidSession: Boolean get() = code == 20010 || code == 20018
    override fun toString(): String = "${message ?: "请求失败"}${code?.let { "（$it）" }.orEmpty()}"
}

enum class AccompanySourceType {
    NONE,
    /** Tier 1 · 酷狗官方 VIP 魔法多轨 (.mkv Track 0 离线 AI 分离伴奏，0ms 歌词同步) */
    MAGIC_MULTITRACK,
    /** Tier 2 · 酷狗官方曲库高品/无损原版或 KTV 版伴奏 */
    OFFICIAL_CATALOG,
    /** Tier 3 · 酷狗唱唱白名单官方/打分伴奏池 */
    KTV_SING_POOL
}

class NoOfficialAccompanyAvailableException(message: String) : Exception(message)

data class PlaybackResult(
    val url: String,
    val actualQuality: com.concept.music.data.model.AudioQuality,
    val bitrateKbps: Int = 0,
    val fileSizeByte: Long = 0L,
    val climaxStartMs: Long = 0L,
    val climaxEndMs: Long = 0L,
    val isFreePart: Boolean = false,
    val resolvedHash: String = "",
    val accompanySourceType: AccompanySourceType = AccompanySourceType.NONE,
    val isMultiTrackMkv: Boolean = false
)
