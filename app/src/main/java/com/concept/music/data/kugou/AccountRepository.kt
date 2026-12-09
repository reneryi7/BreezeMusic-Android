package com.concept.music.data.kugou

import com.concept.music.data.vip.ListeningGradeManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Clock

class AccountRepository(private val store: SessionStore, private val auth: AuthRepository,
    private val transport: KugouTransport, private val clock: Clock = Clock.systemUTC()) {
    private data class AccountSnapshot(
        val currentId: String? = null,
        val session: KugouSession? = null,
        val generation: Long = 0L
    )

    private val snapshotLock = Any()
    @Volatile
    private var activeSnapshot = AccountSnapshot()
    private val refreshMutex = Mutex()
    // 记录最近一次成功获取/刷新会话的时间戳（按 userId 隔离），防止并发微服务的 20010 在短时间内连环轰炸 /v5/login_by_token
    private val lastVerifiedSessionByUser = mutableMapOf<String, Pair<String, Long>>()
    private val mutable = MutableStateFlow(AccountState(accounts = store.accounts(), currentId = store.activeId()))
    val state = mutable.asStateFlow()
    init { select(store.activeId()) }
    fun device(): DeviceIdentity = store.device()
    fun context(): AccountContext? {
        val snap = activeSnapshot
        val id = snap.currentId ?: return null
        val cached = snap.session
        if (cached != null && cached.userId == id) {
            return AccountContext(cached, snap.generation)
        }
        val loaded = store.session(id) ?: return null
        synchronized(snapshotLock) {
            val cur = activeSnapshot
            if (cur.generation != snap.generation || cur.currentId != id) {
                val latestId = cur.currentId ?: return null
                val latestSession = cur.session?.takeIf { it.userId == latestId } ?: return null
                return AccountContext(latestSession, cur.generation)
            }
            activeSnapshot = cur.copy(session = loaded)
            return AccountContext(loaded, cur.generation)
        }
    }
    fun isCurrent(context: AccountContext): Boolean {
        val snap = activeSnapshot
        return snap.currentId == context.session.userId && snap.generation == context.generation
    }
    fun ensureCurrent(context: AccountContext) { if (!isCurrent(context)) throw CancellationException("账号已切换") }
    fun select(id: String?) {
        synchronized(snapshotLock) {
            selectLocked(id)
        }
    }
    private fun selectLocked(id: String?) {
        val nextGen = activeSnapshot.generation + 1L
        store.setActive(id)
        val accountsList = store.accounts()
        val saved = accountsList.find { it.userId == id }
        // 仅读取内存已解密缓存，严禁在 Application.onCreate 主线程同步阻塞执行 AndroidKeyStore TEE 解密与 kugou_secrets_v2 磁盘加载；
        // 真实会话由后台 IO 预热 (prewarmSession) 或首次 context() 按需惰性解密并原位原子写入 activeSnapshot。
        val cachedSession = id?.let { store.peekCachedSession(it) }
        // 冷启动/切换账号检测到本地加密会话存在且未标记失效时，直接信任本地 token 进入 READY，
        // 绝不再进入 RESTORING 无条件触发 /v5/login_by_token(plat=1) 顶掉官方 App。
        val nextAuth = when {
            id == null -> AuthState.GUEST
            !store.hasSessionRecord(id) || saved?.needsLogin == true -> AuthState.NEEDS_LOGIN
            else -> AuthState.READY
        }
        activeSnapshot = AccountSnapshot(
            currentId = id,
            session = cachedSession,
            generation = nextGen
        )
        mutable.value = AccountState(
            accounts = accountsList,
            currentId = id,
            profile = saved?.let { AccountProfile(it.userId, it.nickname, it.avatarUrl) },
            auth = nextAuth
        )
    }

    /**
     * 在后台 IO 线程异步预热当前激活账号的解密会话并原子写入 [activeSnapshot]，
     * 消除冷启动首次业务请求时的 KeyStore TEE 串行等待，且全程不阻塞主线程与锁内 I/O。
     */
    fun prewarmSession(id: String?) {
        if (id.isNullOrBlank()) return
        val snap = activeSnapshot
        if (snap.currentId != id || snap.session?.userId == id) return
        val loaded = store.session(id) ?: return
        synchronized(snapshotLock) {
            val cur = activeSnapshot
            if (cur.generation == snap.generation && cur.currentId == id && cur.session == null) {
                activeSnapshot = cur.copy(session = loaded)
            }
        }
    }
    fun accept(result: LoginResult.Success) {
        synchronized(snapshotLock) {
            store.saveSession(result.session)
            val list = store.accounts()
            val old = list.find { it.userId == result.session.userId }
            val incomingNickname = result.profile.nickname.trim()
            val resolvedNickname = when {
                incomingNickname.isNotBlank() && incomingNickname != "酷狗用户" -> incomingNickname
                !old?.nickname.isNullOrBlank() && old?.nickname != "酷狗用户" -> old!!.nickname
                else -> incomingNickname.ifBlank { "酷狗用户" }
            }
            val resolvedAvatar = result.profile.avatarUrl.trim().ifBlank { old?.avatarUrl.orEmpty() }
            val saved = (old ?: SavedAccount(result.session.userId)).copy(
                nickname = resolvedNickname,
                avatarUrl = resolvedAvatar,
                needsLogin = false
            )
            store.saveAccounts(list.filterNot { it.userId == saved.userId } + saved)
            val nextGen = activeSnapshot.generation + 1L
            store.setActive(saved.userId)
            activeSnapshot = AccountSnapshot(
                currentId = saved.userId,
                session = result.session,
                generation = nextGen
            )
            synchronized(lastVerifiedSessionByUser) {
                lastVerifiedSessionByUser[saved.userId] = result.session.token to clock.millis()
            }
            // 新登录已直接拿到酷狗登录网关颁发的最新有效会话，直接进入 READY 状态，
            // 避免刚登录 50ms 内立刻被 restore() 再次冗余调用 /v5/login_by_token
            mutable.value = AccountState(
                accounts = store.accounts(),
                currentId = saved.userId,
                profile = AccountProfile(saved.userId, saved.nickname, saved.avatarUrl),
                auth = AuthState.READY,
                profileFresh = false,
                message = null
            )
        }
    }
    fun remove(id: String) {
        synchronized(snapshotLock) {
            synchronized(lastVerifiedSessionByUser) { lastVerifiedSessionByUser.remove(id) }
            store.removeSession(id)
            store.saveAccounts(store.accounts().filterNot { it.userId == id })
            if (id == activeSnapshot.currentId) selectLocked(null) else mutable.update { it.copy(accounts = store.accounts()) }
        }
    }
    fun setAuto(enabled: Boolean) { updateCurrent { it.copy(autoClaim = enabled) } }
    fun completed(context: AccountContext, day: String) { ensureCurrent(context); updateCurrent { it.copy(completedDay = day) } }
    private fun updateCurrent(transform: (SavedAccount) -> SavedAccount) {
        val curId = activeSnapshot.currentId ?: return
        val existing = store.accounts()
        if (existing.none { it.userId == curId }) return
        store.saveAccounts(existing.map { if (it.userId == curId) transform(it) else it })
        mutable.update { it.copy(accounts = store.accounts()) }
    }
    /**
     * 本地会话恢复校验：直接信任本地加密存储中的有效 token 进入 READY（不主动调用 /v5/login_by_token），
     * 仅当密文缺失/损坏无法读出有效 token 时才将状态转为 NEEDS_LOGIN；真正续签由业务请求触发 20010/20018 时按需单飞执行。
     */
    suspend fun restore() {
        val snap = activeSnapshot
        val currentId = snap.currentId ?: return
        if (state.value.auth == AuthState.NEEDS_LOGIN) return
        val session = store.session(currentId)
        if (session == null || session.token.isBlank()) {
            val staleCtx = AccountContext(KugouSession(currentId, ""), snap.generation)
            if (isCurrent(staleCtx)) {
                invalidate(staleCtx)
            }
            return
        }
        synchronized(snapshotLock) {
            val cur = activeSnapshot
            if (cur.generation == snap.generation && cur.currentId == currentId) {
                activeSnapshot = cur.copy(session = session)
            }
        }
        val context = AccountContext(session, snap.generation)
        ensureCurrent(context)
        mutable.update { it.copy(auth = AuthState.READY, message = null) }
    }

    /**
     * 按需单飞静默续签：
     * - 仅在业务请求真实触发 20010/20018 ([onInvalidSession] = true) 或显式强制续签 ([forceRefresh] = true，如 VIP 激活后拉取新 vipToken) 时向 /v5/login_by_token 发起单飞续签；
     * - 非失效且非强制场景下的旁路探测直接复用当前有效 token，避免把扫码会话刷成移动端引发互踢；
     * - 账号已进入 NEEDS_LOGIN 时立即拒绝；非强制场景在 15 秒内已校验过同一 token 时直接短路，彻底杜绝并发重试风暴与续签死循环。
     */
    suspend fun refreshSession(
        context: AccountContext,
        onInvalidSession: Boolean = false,
        forceRefresh: Boolean = false
    ): KugouSession = refreshMutex.withLock {
        ensureCurrent(context)
        if (state.value.auth == AuthState.NEEDS_LOGIN || state.value.current?.needsLogin == true) {
            throw ApiFailure(20010, "登录已失效，请重新登录")
        }
        val snapBefore = activeSnapshot
        val latest = snapBefore.session?.takeIf { it.userId == context.session.userId && snapBefore.generation == context.generation }
            ?: store.session(context.session.userId)
            ?: throw ApiFailure(20010, "请重新登录")
        if (!forceRefresh && latest.token != context.session.token) return@withLock latest
        if (!forceRefresh && !onInvalidSession && latest.token.isNotBlank() && state.value.auth == AuthState.READY) {
            return@withLock latest
        }
        if (!forceRefresh) {
            val nowMs = clock.millis()
            val recentlyVerified = synchronized(lastVerifiedSessionByUser) {
                val rec = lastVerifiedSessionByUser[context.session.userId]
                rec != null && rec.first == latest.token && (nowMs - rec.second) in 0L..15_000L
            }
            if (recentlyVerified && state.value.auth == AuthState.READY) {
                return@withLock latest
            }
        }
        val refreshed = try {
            auth.refresh(latest)
        } catch (failure: ApiFailure) {
            if (failure.invalidSession) invalidate(context)
            throw failure
        }
        synchronized(snapshotLock) {
            ensureCurrent(context)
            if (store.accounts().none { it.userId == context.session.userId }) {
                throw CancellationException("账号已移除")
            }
            store.saveSession(refreshed.session)
            activeSnapshot = activeSnapshot.copy(session = refreshed.session)
            synchronized(lastVerifiedSessionByUser) {
                lastVerifiedSessionByUser[context.session.userId] = refreshed.session.token to clock.millis()
            }
        }
        updateCurrent { it.copy(needsLogin = false) }
        refreshed.session
    }

    suspend fun <T> authenticated(context: AccountContext, block: suspend (KugouSession) -> T): T {
        ensureCurrent(context)
        val snap = activeSnapshot
        val latest = snap.session?.takeIf { it.userId == context.session.userId && snap.generation == context.generation }
            ?: store.session(context.session.userId)
            ?: throw ApiFailure(20010, "请重新登录")
        try { return block(latest).also { ensureCurrent(context) } }
        catch (e: ApiFailure) {
            if (!e.invalidSession) throw e
            // 仅当业务接口真实返回 20010/20018 时触发一次单飞按需续签，且最多重试一次业务调用（严防续签死循环）；
            // 仅当权威登录刷新接口 (/v5/login_by_token) 自身明确返回 20010/20018 时才置为 NEEDS_LOGIN。
            val refreshed = refreshSession(context.copy(session = latest), onInvalidSession = true)
            return block(refreshed).also { ensureCurrent(context) }
        }
    }
    private fun invalidate(context: AccountContext) {
        synchronized(snapshotLock) {
            ensureCurrent(context)
            synchronized(lastVerifiedSessionByUser) { lastVerifiedSessionByUser.remove(context.session.userId) }
            updateCurrent { it.copy(needsLogin = true) }
            mutable.update { it.copy(auth = AuthState.NEEDS_LOGIN, profileFresh = false, message = "登录已失效，请重新登录") }
        }
    }
    suspend fun refreshProfile(context: AccountContext) {
        try {
            val response = authenticated(context) { session ->
                val time = clock.instant().epochSecond
                val reqBody = json(
                    "visit_time" to time,
                    "usertype" to 1,
                    "p" to KugouSigner.rsa(KugouSigner.gson.toJson(json("token" to session.token, "clienttime" to time))).uppercase(),
                    "userid" to session.userId.toLong()
                )
                val primary = suspendRunCatching {
                    transport.call(
                        "/v3/get_my_info",
                        session,
                        query = mapOf("plat" to "1"),
                        method = "POST",
                        body = reqBody,
                        headers = mapOf("x-router" to "usercenter.kugou.com")
                    )
                }
                primary.exceptionOrNull()?.let { ex ->
                    if (ex is ApiFailure && ex.invalidSession) throw ex
                }
                val primaryResp = primary.getOrNull()
                if (primaryResp != null && (primaryResp.code == 20010 || primaryResp.code == 20018)) {
                    primaryResp.requireSuccess()
                }
                if (primaryResp != null && primaryResp.success) {
                    primaryResp
                } else {
                    val fallbackResp = suspendRunCatching {
                        transport.call(
                            "/usercenter.kugou.com/v3/get_my_info",
                            session,
                            query = mapOf("plat" to "1"),
                            method = "POST",
                            body = reqBody
                        )
                    }.onFailure { ex ->
                        if (ex is ApiFailure && ex.invalidSession) throw ex
                    }.getOrNull()
                    fallbackResp?.throwIfInvalidSession()
                    val v3Success = when {
                        fallbackResp != null && fallbackResp.success -> fallbackResp
                        else -> null
                    }
                    if (v3Success != null) {
                        v3Success
                    } else {
                        // 备选官方关系资料通道 (/v1/get_my_userinfo，对齐 module/user_info.js)
                        val relationResp = suspendRunCatching {
                            val nowMs = clock.millis()
                            val d = device()
                            val pkMs = KugouSigner.rsa(
                                KugouSigner.gson.toJson(json("clienttime" to nowMs, "token" to session.token))
                            ).uppercase()
                            transport.callAdvanced(
                                path = "/v1/get_my_userinfo",
                                host = "https://gateway.kugou.com",
                                method = "POST",
                                session = session,
                                body = json(
                                    "p" to pkMs,
                                    "appid" to KugouSigner.APP_ID,
                                    "mid" to d.mid,
                                    "clientver" to KugouSigner.CLIENT_VERSION,
                                    "source" to 0,
                                    "clienttime" to nowMs,
                                    "uuid" to "-",
                                    "userid" to (session.userId.toLongOrNull() ?: 0L),
                                    "key" to KugouSigner.paramsKey(nowMs)
                                ),
                                headers = mapOf("x-router" to "relation.user.kugou.com"),
                                sign = true,
                                includeDefaultParams = true,
                                idempotent = true
                            )
                        }.onFailure { ex ->
                            if (ex is ApiFailure && ex.invalidSession) throw ex
                        }.getOrNull()
                        relationResp?.throwIfInvalidSession()
                        when {
                            relationResp != null && relationResp.success -> relationResp
                            primaryResp != null -> primaryResp.requireSuccess()
                            fallbackResp != null -> fallbackResp.requireSuccess()
                            relationResp != null -> relationResp.requireSuccess()
                            else -> throw (primary.exceptionOrNull() ?: java.io.IOException("个人资料加载失败"))
                        }
                    }
                }
            }
            ensureCurrent(context)
            val data = response.data.obj("data") ?: response.data
            val returnedUid = data.nonBlankText("userid")
            check(returnedUid == null || returnedUid == context.session.userId) { "账号资料不匹配" }
            val prevProfile = state.value.profile
            val prevSaved = state.value.accounts.find { it.userId == context.session.userId }
            val resolvedNickname = (
                data.nonBlankText("nickname")
                    ?: data.nonBlankText("user_name")
                    ?: data.nonBlankText("username")
                )?.takeIf { it != "酷狗用户" || prevProfile?.nickname.isNullOrBlank() }
                ?: prevProfile?.nickname?.takeIf { it.isNotBlank() }
                ?: prevSaved?.nickname?.takeIf { it.isNotBlank() }
                ?: "酷狗用户"
            val incomingAvatar = imageUrl(
                data.nonBlankText("pic")
                    ?: data.nonBlankText("avatar")
                    ?: data.nonBlankText("user_pic")
                    ?: data.nonBlankText("head")
            )
            val resolvedAvatar = incomingAvatar.ifBlank {
                prevProfile?.avatarUrl?.takeIf { it.isNotBlank() }
                    ?: prevSaved?.avatarUrl.orEmpty()
            }
            val profile = AccountProfile(context.session.userId, resolvedNickname, resolvedAvatar)
            updateCurrent { it.copy(nickname = profile.nickname, avatarUrl = profile.avatarUrl, needsLogin = false) }
            mutable.update { it.copy(profile = profile, auth = AuthState.READY, profileFresh = true, message = null) }

            val officialMinutes = listOfNotNull(
                data.longNumber("r_duration"),
                data.longNumber("duration"),
                data.longNumber("dura_With_M"),
                data.longNumber("listen_duration"),
                data.longNumber("user_duration")
            ).maxOrNull() ?: 0L
            val officialLevel = listOfNotNull(
                data.number("user_grade"),
                data.number("user_y_grade"),
                data.number("p_grade"),
                data.number("grade")
            ).maxOrNull() ?: 0
            if (officialMinutes > 0L || officialLevel > 0) {
                ListeningGradeManager.onOfficialProfileSynced(context.session.userId, officialMinutes, officialLevel)
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            ensureCurrent(context)
            val hasCachedProfile = state.value.profile != null
            mutable.update {
                it.copy(
                    profileFresh = false,
                    message = if (hasCachedProfile) null else "资料尚未刷新：${e.message}"
                )
            }
        }
    }
}
