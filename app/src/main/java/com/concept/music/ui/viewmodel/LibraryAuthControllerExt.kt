package com.concept.music.ui.viewmodel

import androidx.lifecycle.viewModelScope
import com.concept.music.data.kugou.*
import com.concept.music.data.model.LoginDeviceItem
import com.concept.music.data.vip.VipManager
import com.concept.music.service.AppPermissionManager
import com.concept.music.service.AppPermissionType
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

private val isAndroidArtRuntime: Boolean =
    System.getProperty("java.vm.name")?.contains("Dalvik", ignoreCase = true) == true

internal fun LibraryViewModel.onForegroundImpl(active: Boolean) {
    foreground = active
    foregroundFlow.value = active
    if (active && !loginVisible && accountJob?.isActive != true && claimJob?.isActive != true) refreshAccount()
}
internal fun LibraryViewModel.refreshAccountImpl() {
    if (accountJob?.isActive == true || claimJob?.isActive == true || loginVisible) return
    // 真机 Android ART 环境切至 Dispatchers.IO 执行，彻底根除主线程调用 accounts.context() 触发 AndroidKeyStore TEE 同步阻塞；
    // 纯 JVM 单测环境沿用 viewModelScope (TestDispatcher) 确保协程调度器 100% 确定性。
    val launchContext = if (isAndroidArtRuntime) Dispatchers.IO else kotlin.coroutines.EmptyCoroutineContext
    accountJob = viewModelScope.launch(launchContext) {
        if (accountState.value.auth == AuthState.RESTORING) accounts.restore()
        val context = accounts.context() ?: run {
            if (accountState.value.currentId != null && accountState.value.auth == AuthState.READY) {
                accounts.restore()
            }
            return@launch
        }
        if (accountState.value.auth == AuthState.NEEDS_LOGIN) return@launch
        supervisorScope {
            val profileJob = launch { accounts.refreshProfile(context) }
            val vipJob = launch { vip.refresh(context) }
            profileJob.join()
            vipJob.join()
        }
        accounts.ensureCurrent(context)
        val current = accountState.value.current ?: return@launch
        val todayStr = today()
        val key = "${current.userId}@$todayStr"
        val now = System.currentTimeMillis()
        val needsDailyAutoClaim = current.completedDay != todayStr || !vip.state.value.snapshot.active("svip")
        val bgGuardianAllowed = AppPermissionManager.isPermissionEnabled(AppPermissionType.BACKGROUND_GUARDIAN)
        if (foreground && bgGuardianAllowed && current.autoClaim && needsDailyAutoClaim &&
            now - (autoAttempts[key] ?: 0) > 45_000 && accountState.value.auth == AuthState.READY) {
            autoAttempts[key] = now
            var res = vip.claim(context, automatic = true)
            if (res.outcome == ClaimOutcome.PENDING) {
                delay(1800L)
                res = vip.claim(context, automatic = true)
            }
            if (res.outcome == ClaimOutcome.SUCCESS || res.outcome == ClaimOutcome.ALREADY_DONE) {
                runCatching {
                    com.concept.music.service.VipGuardianManager.recordAutoClaimSuccess(todayStr, res.message)
                }
            }
        }
    }
}
internal fun LibraryViewModel.cancelAccountWork() {
    accountJob?.cancel(); claimJob?.cancel(); verification.cancel()
    accountJob = null; claimJob = null
}
internal fun LibraryViewModel.selectAccountImpl(id: String) { cancelAccountWork(); accounts.select(id); vip.clear(); refreshAccount() }
internal fun LibraryViewModel.removeAccountImpl(id: String) {
    if (id == accountState.value.currentId) { cancelAccountWork(); vip.clear() }
    accounts.remove(id)
}
internal fun LibraryViewModel.setAutoImpl(enabled: Boolean) {
    accounts.setAuto(enabled)
    com.concept.music.service.VipGuardianManager.syncAutoClaimPreference(enabled)
    if (enabled) refreshAccount()
}
internal fun LibraryViewModel.claimVipImpl() {
    if (accountState.value.auth == AuthState.NEEDS_LOGIN || claimJob?.isActive == true || vipState.value.busy) return
    accountJob?.cancel()
    val launchContext = if (isAndroidArtRuntime) Dispatchers.IO else kotlin.coroutines.EmptyCoroutineContext
    claimJob = viewModelScope.launch(launchContext) {
        val context = accounts.context() ?: return@launch
        vip.claim(context)
    }
}
internal fun LibraryViewModel.openLoginImpl() {
    if (loginVisible) return
    cancelAccountWork()
    loginVersion++
    loginVisible = true
    activeQqQrSession = null
    loginMutable.value = LoginUiState()
}
internal fun LibraryViewModel.closeLoginImpl() {
    if (!loginVisible) return
    loginVersion++
    loginJob?.cancel(); qrJob?.cancel(); countdownJob?.cancel(); verification.cancel()
    activeQqQrSession = null
    loginMutable.value = LoginUiState()
    loginVisible = false
    if (foreground) refreshAccount()
}
internal fun LibraryViewModel.onLoginRouteImpl(active: Boolean) { if (active) openLogin() else closeLogin() }
internal fun LibraryViewModel.chooseTabImpl(tab: Int) {
    if (login.value.busy) return
    qrJob?.cancel()
    activeQqQrSession = null
    loginMutable.value = login.value.copy(
        tab = tab,
        qr = null,
        qqQrImageUrl = null,
        candidates = emptyList(),
        message = null
    )
    when (tab) {
        LoginTabs.KUGOU_QR -> createQr()
        LoginTabs.QQ_QR -> createQqQr()
    }
}
internal fun LibraryViewModel.setMobileImpl(value: String) { if (!login.value.busy) loginMutable.value = login.value.copy(mobile = value.filter(Char::isDigit).take(11), candidates = emptyList()) }
internal fun LibraryViewModel.setCodeImpl(value: String) { if (!login.value.busy) loginMutable.value = login.value.copy(code = value.filter(Char::isDigit).take(8), candidates = emptyList()) }
internal fun LibraryViewModel.sendCodeImpl() {
    if (login.value.resendSeconds > 0) return
    loginAction {
        verification.execute(null, guard = { ensureLoginVisible() }) { auth.sendCode(login.value.mobile).requireSuccess() }
        loginMutable.value = login.value.copy(message = "验证码已发送", resendSeconds = 60)
        countdownJob?.cancel()
        countdownJob = viewModelScope.launch {
            val until = android.os.SystemClock.elapsedRealtime() + 60_000
            while (isActive) {
                val left = ((until - android.os.SystemClock.elapsedRealtime() + 999) / 1000).toInt().coerceAtLeast(0)
                loginMutable.value = login.value.copy(resendSeconds = left)
                if (left == 0) break
                delay(250)
            }
        }
    }
}
internal fun LibraryViewModel.phoneLoginImpl(id: String? = null) = loginAction {
    val mobile = login.value.mobile
    val code = login.value.code
    when (val result = verification.execute(null, guard = { ensureLoginVisible() }) { auth.phone(mobile, code, id) }) {
        is LoginResult.ChooseAccount -> loginMutable.value = login.value.copy(candidates = result.accounts, message = "此手机号关联多个账号，请选择")
        is LoginResult.Success -> finishLogin(result)
    }
}
internal fun LibraryViewModel.ensureLoginVisible() { if (!loginVisible) throw CancellationException("登录已关闭") }
internal fun LibraryViewModel.finishLogin(result: LoginResult.Success) {
    ensureLoginVisible()
    activeQqQrSession = null
    accounts.accept(result); vip.clear()
    loginMutable.value = login.value.copy(code = "", candidates = emptyList(), completed = true, message = "登录成功")
}
internal fun LibraryViewModel.loginAction(block: suspend () -> Unit) {
    if (login.value.busy) return
    val version = loginVersion
    loginMutable.value = login.value.copy(busy = true, message = null)
    loginJob = viewModelScope.launch {
        try { block() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { if (version == loginVersion) loginMutable.value = login.value.copy(message = e.message ?: "登录失败") }
        finally { if (version == loginVersion) loginMutable.value = login.value.copy(busy = false) }
    }
}
internal fun LibraryViewModel.createQrImpl() {
    if (login.value.busy) return
    qrJob?.cancel()
    activeQqQrSession = null
    loginMutable.value = login.value.copy(qr = null, qqQrImageUrl = null, qrStatus = "正在生成二维码")
    loginAction {
        val qr = verification.execute(null, guard = { ensureLoginVisible() }) { auth.createQr() }
        loginMutable.value = login.value.copy(qr = qr, qrStatus = "请使用酷狗音乐 App 扫码")
        qrJob = viewModelScope.launch {
            var consecutivePollErrors = 0
            while (isActive && loginVisible && login.value.qr?.key == qr.key) {
                if (System.currentTimeMillis() >= qr.expiresAt) {
                    loginMutable.value = login.value.copy(qr = null, qrStatus = "二维码已过期，请重新生成")
                    break
                }
                if (!foreground) {
                    val waitMs = (qr.expiresAt - System.currentTimeMillis()).coerceAtLeast(1L)
                    withTimeoutOrNull(waitMs) { foregroundFlow.first { it } }
                    continue
                }
                try {
                    val result = auth.checkQr(qr.key)
                    consecutivePollErrors = 0
                    when (result.data.number("status")) {
                        0 -> { loginMutable.value = login.value.copy(qr = null, qrStatus = "二维码已过期，请重新生成"); break }
                        1 -> loginMutable.value = login.value.copy(qrStatus = "等待扫码")
                        2 -> loginMutable.value = login.value.copy(qrStatus = "已扫码，请在酷狗音乐 App 确认")
                        4 -> {
                            loginMutable.value = login.value.copy(busy = true, qrStatus = "授权成功，正在完成登录", message = null)
                            try {
                                val initial = auth.qrSession(result.data)
                                // 对齐 repo_kugou_api/module/login_qr_check.js：酷狗扫码 (plat=4) 授权成功已直接获得有效 token，
                                // 直接落盘生效，严禁再补刀调用 auth.refresh() (/v5/login_by_token, plat=1) 顶掉官方 App！
                                finishLogin(initial)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                loginMutable.value = login.value.copy(
                                    qr = null,
                                    qrStatus = "酷狗登录失败，请重新生成二维码",
                                    message = e.message ?: "扫码登录失败，请重新生成二维码"
                                )
                            } finally {
                                if (loginVisible) {
                                    loginMutable.value = login.value.copy(busy = false)
                                }
                            }
                            break
                        }
                        else -> { loginMutable.value = login.value.copy(qrStatus = "二维码状态未知，请刷新"); break }
                    }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    consecutivePollErrors++
                    if (consecutivePollErrors >= 4) {
                        loginMutable.value = login.value.copy(busy = false, qrStatus = "检查失败：${e.message}")
                        break
                    }
                }
                delay(2_000)
            }
        }
    }
}

internal fun LibraryViewModel.createQqQrImpl() {
    if (login.value.busy) return
    qrJob?.cancel()
    activeQqQrSession = null
    loginMutable.value = login.value.copy(qr = null, qqQrImageUrl = null, qqQrStatus = "正在生成 QQ 登录二维码", message = null)
    loginAction {
        val session = auth.createQqQr()
        ensureLoginVisible()
        activeQqQrSession = session
        val sessionSig = session.qrsig
        loginMutable.value = login.value.copy(
            qqQrImageUrl = session.imageUrl,
            qqQrStatus = "请使用手机 QQ 扫码"
        )
        qrJob = viewModelScope.launch {
            var consecutivePollErrors = 0
            while (isActive && loginVisible && activeQqQrSession?.qrsig == sessionSig) {
                val current = activeQqQrSession ?: break
                if (System.currentTimeMillis() >= current.expiresAt) {
                    activeQqQrSession = null
                    loginMutable.value = login.value.copy(qqQrImageUrl = null, qqQrStatus = "二维码已过期，请重新生成")
                    break
                }
                if (!foreground) {
                    val waitMs = (current.expiresAt - System.currentTimeMillis()).coerceAtLeast(1L)
                    withTimeoutOrNull(waitMs) { foregroundFlow.first { it } }
                    continue
                }
                val pollResult = try {
                    val res = auth.pollQqQr(current)
                    consecutivePollErrors = 0
                    res
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    consecutivePollErrors++
                    if (consecutivePollErrors >= 4) {
                        loginMutable.value = login.value.copy(busy = false, qqQrStatus = "检查失败：${e.message}")
                        break
                    }
                    delay(2_000)
                    continue
                }

                when (pollResult) {
                    is QqQrPollResult.Waiting -> {
                        activeQqQrSession = current.copy(cookies = pollResult.updatedCookies)
                        loginMutable.value = login.value.copy(qqQrStatus = "等待手机 QQ 扫码")
                    }
                    is QqQrPollResult.Scanned -> {
                        activeQqQrSession = current.copy(cookies = pollResult.updatedCookies)
                        loginMutable.value = login.value.copy(qqQrStatus = "已扫码，请在手机 QQ 上确认登录")
                    }
                    is QqQrPollResult.Expired -> {
                        activeQqQrSession = null
                        loginMutable.value = login.value.copy(qqQrImageUrl = null, qqQrStatus = pollResult.message)
                        break
                    }
                    is QqQrPollResult.Refused -> {
                        activeQqQrSession = null
                        loginMutable.value = login.value.copy(qqQrImageUrl = null, qqQrStatus = pollResult.message)
                        break
                    }
                    is QqQrPollResult.Failed -> {
                        activeQqQrSession = null
                        loginMutable.value = login.value.copy(qqQrImageUrl = null, qqQrStatus = pollResult.message)
                        break
                    }
                    is QqQrPollResult.Authorized -> {
                        loginMutable.value = login.value.copy(busy = true, qqQrStatus = "QQ 授权成功，正在登录酷狗账号", message = null)
                        try {
                            val initial = verification.execute(null, guard = { ensureLoginVisible() }) {
                                auth.loginByQq(pollResult.credential.openId, pollResult.credential.accessToken)
                            }
                            // 对齐 repo_kugou_api/module/login_qq_qr_check.js：/v6/login_by_openplat 已返回完整会话凭证，
                            // 直接落盘生效，严禁再补刀调用 auth.refresh() (/v5/login_by_token, plat=1) 诱发互踢。
                            finishLogin(initial)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            activeQqQrSession = null
                            loginMutable.value = login.value.copy(
                                qqQrImageUrl = null,
                                qqQrStatus = "酷狗登录失败，请重新生成二维码",
                                message = e.message ?: "QQ 登录换取酷狗凭证失败"
                            )
                        } finally {
                            if (loginVisible) {
                                loginMutable.value = login.value.copy(busy = false)
                            }
                        }
                        break
                    }
                }
                delay(2_000)
            }
        }
    }
}
internal fun LibraryViewModel.verificationAnswerImpl(id: String, answer: VerificationAnswer?) = verification.complete(id, answer)

// ==================== Tier 2 #11: 已登录设备管理 ====================

internal fun mergeWithCurrentLocalDeviceFallback(
    remoteDevices: List<LoginDeviceItem>,
    currentMid: String,
    deviceModel: String,
    flavorLabel: String,
    deviceType: String,
    hasCloudError: Boolean = false
): List<LoginDeviceItem> {
    // 若云端查询已报错，严禁本地伪造本机卡片掩盖真实错误
    if (hasCloudError) {
        return remoteDevices
    }
    if (remoteDevices.any { it.isCurrentDevice }) {
        return remoteDevices
    }
    val cleanModel = deviceModel.trim().takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
    val localCard = LoginDeviceItem(
        mid = currentMid.ifBlank { "local_current_device" },
        deviceName = cleanModel ?: when (deviceType) {
            "car" -> "当前车载设备"
            "tablet" -> "当前平板设备"
            else -> "当前 Android 设备"
        },
        platform = "微风音乐 · $flavorLabel",
        deviceType = deviceType,
        appId = KugouSigner.APP_ID.toString(),
        clientVer = KugouSigner.CLIENT_VERSION.toString(),
        loginTime = "当前在线",
        loginTimestampSec = System.currentTimeMillis() / 1000L,
        t = "",
        isCurrentDevice = true,
        canKickOut = false,
        detectedViaStandardChannel = false
    )
    return listOf(localCard) + remoteDevices
}

internal fun LibraryViewModel.loadLoginDevicesImpl() {
    if (accountState.value.auth != AuthState.READY) {
        loginDevicesJob?.cancel()
        _loginDevices.value = emptyList()
        _loginDevicesLoading.value = false
        _loginDevicesError.value = null
        return
    }
    val uid = accountState.value.currentId
    loginDevicesJob?.cancel()
    loginDevicesJob = viewModelScope.launch(Dispatchers.IO) {
        _loginDevicesLoading.value = true
        _loginDevicesError.value = null
        try {
            val result = suspendRunCatching { VipManager.music.fetchLoginDevices() }
            if (accountState.value.currentId == uid) {
                result.onSuccess { list ->
                    val currentMid = runCatching { accounts.device().mid }.getOrDefault("")
                    val hwMeta = resolveDeviceHardwareMeta()
                    val deviceModel = runCatching { android.os.Build.MODEL }.getOrNull()
                        ?.trim()
                        ?.takeIf { it.isNotBlank() && !it.equals("unknown", ignoreCase = true) }
                        ?: hwMeta.displayDeviceName
                    val (flavorLabel, localDeviceType) = when {
                        com.concept.music.BuildConfig.IS_CAR_FLAVOR -> "车机版" to "car"
                        com.concept.music.BuildConfig.IS_TABLET_FLAVOR -> "平板版" to "tablet"
                        else -> "手机版" to "android"
                    }
                    _loginDevices.value = mergeWithCurrentLocalDeviceFallback(
                        remoteDevices = list,
                        currentMid = currentMid,
                        deviceModel = deviceModel,
                        flavorLabel = flavorLabel,
                        deviceType = localDeviceType,
                        hasCloudError = false
                    )
                    _loginDevicesError.value = null
                }.onFailure { err ->
                    // 云端报错时清除仅本地兜底伪造的占位卡片，确保真实错误信息完整透出给用户
                    if (_loginDevices.value.all { it.isCurrentDevice && it.t.isBlank() }) {
                        _loginDevices.value = emptyList()
                    }
                    _loginDevicesError.value = err.message ?: "获取登录设备列表失败，请检查网络后重试"
                }
            }
        } finally {
            if (accountState.value.currentId == uid) {
                _loginDevicesLoading.value = false
            }
        }
    }
}

internal fun LibraryViewModel.kickLoginDeviceImpl(
    device: LoginDeviceItem,
    onResult: (Boolean, String) -> Unit = { _, _ -> }
) {
    if (accountState.value.auth != AuthState.READY) {
        onResult(false, "请先登录酷狗账号")
        return
    }
    val uid = accountState.value.currentId
    viewModelScope.launch(Dispatchers.IO) {
        val result = suspendRunCatching { VipManager.music.kickLoginDevice(device) }
        val ok = result.getOrDefault(false)
        if (ok && accountState.value.currentId == uid) {
            _loginDevices.value = _loginDevices.value.filterNot {
                it.mid.isNotBlank() && it.mid == device.mid && it.t == device.t
            }
            launch {
                delay(550L)
                if (accountState.value.currentId == uid) {
                    loadLoginDevices()
                }
            }
        }
        val errMsg = result.exceptionOrNull()?.message
        withContext(Dispatchers.Main) {
            onResult(ok, if (ok) "已将「${device.deviceName.ifBlank { device.mid }}」移出登录状态" else (errMsg ?: "踢出设备失败，请稍后重试"))
        }
    }
}
