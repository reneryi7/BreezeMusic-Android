package com.concept.music.util

import android.content.Context
import android.content.Intent
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import android.view.View
import android.view.Window
import android.view.WindowManager
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.NoSuchAlgorithmException
import java.security.NoSuchProviderException
import java.security.SecureRandom
import java.security.UnrecoverableKeyException
import java.util.Base64
import java.util.WeakHashMap
import javax.crypto.AEADBadTagException
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.IllegalBlockSizeException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 进程内 IPC 能力令牌加密存储与敏感窗口纵深防护模块：
 * - 基于 AndroidKeyStore 256-bit AES-GCM 硬件密钥加密持久化内部 256-bit 随机 IPC 令牌（Fail-Closed）；
 * - 常量时间校验外部传入 Intent 是否携带合法内部令牌；
 * - 引用计数式 `FLAG_SECURE`、Android 12+ 隐藏悬浮窗与 `filterTouchesWhenObscured` 防点击劫持守卫。
 */
internal object IpcAndWindowSecurityGuards {

    private const val IPC_PREFS_NAME = "concept_ipc_security_prefs"
    private const val KEY_INTERNAL_IPC_TOKEN = "internal_ipc_cap_token_v1"
    private const val KEY_INTERNAL_IPC_TOKEN_ENC = "internal_ipc_cap_token_enc_v2"
    internal const val IPC_KEYSTORE_ALIAS = "concept_music_ipc_token_aes256_v1"
    private const val IPC_TOKEN_ENC_PREFIX = "enc_v1:"
    private val KEYSTORE_RETRY_BACKOFF_MS = longArrayOf(25L, 60L)

    private val secureRandom = SecureRandom()
    private val keystoreLock = Any()

    @Volatile
    private var cachedIpcToken: String? = null

    /**
     * 仅在 `context == null`、`prefs == null` 或 AndroidKeyStore 瞬时不可用（且尚未加载磁盘持久化令牌）时使用的进程内临时回退令牌：
     * 严禁写入 [cachedIpcToken]，避免污染后续传入真实 [Context] 时的磁盘令牌读取；
     * 同时保证同一进程内无 Context 场景下的签发与校验语义自洽。
     */
    @Volatile
    private var ephemeralFallbackToken: String? = null

    @Volatile
    private var cachedIpcSecretKey: SecretKey? = null

    private sealed class DecryptIpcTokenResult {
        data class Success(val token: String) : DecryptIpcTokenResult()
        data object AbsentOrCorrupt : DecryptIpcTokenResult()
        data object PermanentKeyInvalid : DecryptIpcTokenResult()
        data object TransientFailure : DecryptIpcTokenResult()
    }

    private data class WindowSecurityState(
        var activeCount: Int = 0,
        var hadFlagSecureBefore: Boolean = false
    )

    private val protectedWindowStates = WeakHashMap<Window, WindowSecurityState>()
    private val protectedViewPrevFilter = WeakHashMap<View, Boolean>()
    private val protectedViewCounts = WeakHashMap<View, Int>()

    private fun generateRandomHexToken(): String {
        val randomBytes = ByteArray(32)
        secureRandom.nextBytes(randomBytes)
        return randomBytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    internal fun isIpcKeystoreKeyPermanentlyInvalid(error: Throwable): Boolean {
        var cur: Throwable? = error
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur is UserNotAuthenticatedException) {
                return false
            }
            if (cur is KeyPermanentlyInvalidatedException ||
                cur is UnrecoverableKeyException ||
                cur is InvalidKeyException
            ) {
                return true
            }
            cur = cur.cause
            depth++
        }
        return false
    }

    private fun isIpcCiphertextPermanentlyCorrupt(error: Throwable): Boolean {
        var cur: Throwable? = error
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur is AEADBadTagException ||
                cur is BadPaddingException ||
                cur is IllegalBlockSizeException ||
                cur is IllegalArgumentException
            ) {
                return true
            }
            cur = cur.cause
            depth++
        }
        return false
    }

    private fun isAndroidKeyStoreUnavailable(error: Throwable): Boolean {
        var cur: Throwable? = error
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur is NoSuchAlgorithmException || cur is NoSuchProviderException) {
                return true
            }
            cur = cur.cause
            depth++
        }
        return false
    }

    internal fun sleepBackoffQuietly(delayMs: Long): Boolean {
        return try {
            Thread.sleep(delayMs)
            true
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    private fun generateIpcKeystoreKey(): SecretKey {
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(
                    IPC_KEYSTORE_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setRandomizedEncryptionRequired(true)
                    .build()
            )
            generateKey()
        }
    }

    private fun getOrCreateIpcKeystoreKey(forceRecreate: Boolean = false): SecretKey? {
        if (!forceRecreate && cachedIpcSecretKey != null) {
            return cachedIpcSecretKey
        }
        synchronized(keystoreLock) {
            if (!forceRecreate && cachedIpcSecretKey != null) {
                return cachedIpcSecretKey
            }
            if (forceRecreate) {
                cachedIpcSecretKey = null
                for (attempt in 0..KEYSTORE_RETRY_BACKOFF_MS.size) {
                    try {
                        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                        runCatching { ks.deleteEntry(IPC_KEYSTORE_ALIAS) }
                        val recreated = generateIpcKeystoreKey()
                        cachedIpcSecretKey = recreated
                        return recreated
                    } catch (t: Throwable) {
                        if (isAndroidKeyStoreUnavailable(t)) return null
                    }
                    if (attempt < KEYSTORE_RETRY_BACKOFF_MS.size &&
                        !sleepBackoffQuietly(KEYSTORE_RETRY_BACKOFF_MS[attempt])
                    ) {
                        return null
                    }
                }
                return null
            }

            for (attempt in 0..KEYSTORE_RETRY_BACKOFF_MS.size) {
                try {
                    val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                    val existing = ks.getKey(IPC_KEYSTORE_ALIAS, null) as? SecretKey
                    if (existing != null) {
                        cachedIpcSecretKey = existing
                        return existing
                    }
                    if (!ks.containsAlias(IPC_KEYSTORE_ALIAS)) {
                        val generated = generateIpcKeystoreKey()
                        cachedIpcSecretKey = generated
                        return generated
                    }
                    // 别名已存在但 getKey 瞬时返回 null：严禁覆写销毁既有 KeyStore 密钥，短暂退避重试
                } catch (t: Throwable) {
                    if (isAndroidKeyStoreUnavailable(t)) return null
                    if (isIpcKeystoreKeyPermanentlyInvalid(t)) {
                        // 仅在确认为永久密钥失效（KeyPermanentlyInvalidatedException / UnrecoverableKeyException）时重建密钥
                        return runCatching {
                            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                            runCatching { ks.deleteEntry(IPC_KEYSTORE_ALIAS) }
                            cachedIpcSecretKey = null
                            generateIpcKeystoreKey().also { cachedIpcSecretKey = it }
                        }.getOrNull()
                    }
                    // 瞬时 KeyStore/TEE/Binder 异常：保留原密钥并走退避重试
                }
                if (attempt < KEYSTORE_RETRY_BACKOFF_MS.size &&
                    !sleepBackoffQuietly(KEYSTORE_RETRY_BACKOFF_MS[attempt])
                ) {
                    return null
                }
            }
            return null
        }
    }

    private fun encryptIpcTokenForPrefs(token: String): String? {
        val encodeWithKey = fun(key: SecretKey): String {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key)
            cipher.updateAAD(KEY_INTERNAL_IPC_TOKEN.toByteArray(Charsets.UTF_8))
            val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
            return IPC_TOKEN_ENC_PREFIX +
                Base64.getEncoder().encodeToString(cipher.iv) + ":" +
                Base64.getEncoder().encodeToString(encrypted)
        }
        val key = getOrCreateIpcKeystoreKey(forceRecreate = false) ?: return null
        try {
            return encodeWithKey(key)
        } catch (t: Throwable) {
            if (isIpcKeystoreKeyPermanentlyInvalid(t)) {
                val rebuilt = getOrCreateIpcKeystoreKey(forceRecreate = true) ?: return null
                return runCatching { encodeWithKey(rebuilt) }.getOrNull()
            }
            // Fail-Safe：瞬时 AndroidKeyStore 故障绝不 forceRecreate 销毁原密钥，短暂退避重试后降级返回 null
            for (delayMs in KEYSTORE_RETRY_BACKOFF_MS) {
                if (!sleepBackoffQuietly(delayMs)) return null
                val retryKey = getOrCreateIpcKeystoreKey(forceRecreate = false) ?: continue
                try {
                    return encodeWithKey(retryKey)
                } catch (retryErr: Throwable) {
                    if (isIpcKeystoreKeyPermanentlyInvalid(retryErr)) {
                        val rebuilt = getOrCreateIpcKeystoreKey(forceRecreate = true) ?: return null
                        return runCatching { encodeWithKey(rebuilt) }.getOrNull()
                    }
                }
            }
            return null
        }
    }

    private fun decryptIpcTokenFromPrefs(stored: String?): DecryptIpcTokenResult {
        val raw = stored?.trim().orEmpty()
        if (!raw.startsWith(IPC_TOKEN_ENC_PREFIX)) return DecryptIpcTokenResult.AbsentOrCorrupt
        val payload = raw.removePrefix(IPC_TOKEN_ENC_PREFIX)
        val parts = payload.split(":")
        if (parts.size != 2 || parts[0].isBlank() || parts[1].isBlank()) {
            return DecryptIpcTokenResult.AbsentOrCorrupt
        }
        val ivBytes = runCatching { Base64.getDecoder().decode(parts[0]) }.getOrNull()
            ?: return DecryptIpcTokenResult.AbsentOrCorrupt
        val cipherBytes = runCatching { Base64.getDecoder().decode(parts[1]) }.getOrNull()
            ?: return DecryptIpcTokenResult.AbsentOrCorrupt

        for (attempt in 0..KEYSTORE_RETRY_BACKOFF_MS.size) {
            val key = getOrCreateIpcKeystoreKey(forceRecreate = false)
            if (key == null) {
                return DecryptIpcTokenResult.TransientFailure
            }
            try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, ivBytes))
                cipher.updateAAD(KEY_INTERNAL_IPC_TOKEN.toByteArray(Charsets.UTF_8))
                val plain = String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
                val valid = plain.takeIf { it.length >= 64 && it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' } }
                return if (valid != null) {
                    DecryptIpcTokenResult.Success(valid)
                } else {
                    DecryptIpcTokenResult.AbsentOrCorrupt
                }
            } catch (t: Throwable) {
                if (isIpcKeystoreKeyPermanentlyInvalid(t)) {
                    return DecryptIpcTokenResult.PermanentKeyInvalid
                }
                if (isIpcCiphertextPermanentlyCorrupt(t)) {
                    return DecryptIpcTokenResult.AbsentOrCorrupt
                }
                if (attempt < KEYSTORE_RETRY_BACKOFF_MS.size &&
                    !sleepBackoffQuietly(KEYSTORE_RETRY_BACKOFF_MS[attempt])
                ) {
                    return DecryptIpcTokenResult.TransientFailure
                }
            }
        }
        return DecryptIpcTokenResult.TransientFailure
    }

    fun getOrCreateInternalIpcToken(context: Context?): String {
        cachedIpcToken?.let { return it }
        synchronized(this) {
            cachedIpcToken?.let { return it }
            val prefs = runCatching {
                context?.applicationContext?.getSharedPreferences(IPC_PREFS_NAME, Context.MODE_PRIVATE)
                    ?: context?.getSharedPreferences(IPC_PREFS_NAME, Context.MODE_PRIVATE)
            }.getOrNull()
            if (context == null || prefs == null) {
                // 严禁在无有效 Context/SharedPreferences 时写入 cachedIpcToken，防止污染后续真实 Context 的磁盘令牌读取
                return ephemeralFallbackToken ?: generateRandomHexToken().also { ephemeralFallbackToken = it }
            }

            val encryptedStored = runCatching { prefs.getString(KEY_INTERNAL_IPC_TOKEN_ENC, null) }.getOrNull()
            when (val decryptResult = decryptIpcTokenFromPrefs(encryptedStored)) {
                is DecryptIpcTokenResult.Success -> {
                    runCatching {
                        if (prefs.contains(KEY_INTERNAL_IPC_TOKEN)) {
                            prefs.edit().remove(KEY_INTERNAL_IPC_TOKEN).apply()
                        }
                    }
                    cachedIpcToken = decryptResult.token
                    ephemeralFallbackToken = null
                    return decryptResult.token
                }
                DecryptIpcTokenResult.TransientFailure -> {
                    // KeyStore 瞬时不可用：保留磁盘既有密文与 KeyStore 原密钥，严禁污染 cachedIpcToken
                    return ephemeralFallbackToken ?: generateRandomHexToken().also { ephemeralFallbackToken = it }
                }
                DecryptIpcTokenResult.PermanentKeyInvalid -> {
                    getOrCreateIpcKeystoreKey(forceRecreate = true)
                }
                DecryptIpcTokenResult.AbsentOrCorrupt -> Unit
            }

            val legacyPlain = runCatching { prefs.getString(KEY_INTERNAL_IPC_TOKEN, null) }
                .getOrNull()
                ?.takeIf { it.length >= 64 && it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' } }
            val resolvedToken = legacyPlain ?: generateRandomHexToken()

            // Fail-Closed 加密持久化：仅在成功由 AndroidKeyStore 加密后才写入磁盘，严禁明文落盘
            val encryptedPayload = encryptIpcTokenForPrefs(resolvedToken)
            runCatching {
                val editor = prefs.edit()
                if (encryptedPayload != null) {
                    editor.putString(KEY_INTERNAL_IPC_TOKEN_ENC, encryptedPayload)
                }
                editor.remove(KEY_INTERNAL_IPC_TOKEN)
                editor.apply()
            }
            cachedIpcToken = resolvedToken
            ephemeralFallbackToken = null
            return resolvedToken
        }
    }

    fun acquireSensitiveWindowProtection(window: Window?, targetView: View? = null) {
        if (window != null) {
            synchronized(protectedWindowStates) {
                val state = protectedWindowStates.getOrPut(window) { WindowSecurityState() }
                if (state.activeCount == 0) {
                    state.hadFlagSecureBefore = runCatching {
                        (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
                    }.getOrDefault(false)
                    runCatching {
                        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        runCatching { window.setHideOverlayWindows(true) }
                    }
                }
                state.activeCount++
            }
        }
        if (targetView != null) {
            synchronized(protectedViewCounts) {
                val count = protectedViewCounts[targetView] ?: 0
                if (count == 0) {
                    protectedViewPrevFilter[targetView] = runCatching { targetView.filterTouchesWhenObscured }.getOrDefault(false)
                    runCatching { targetView.filterTouchesWhenObscured = true }
                }
                protectedViewCounts[targetView] = count + 1
            }
        }
    }

    fun releaseSensitiveWindowProtection(window: Window?, targetView: View? = null) {
        if (targetView != null) {
            synchronized(protectedViewCounts) {
                val nextCount = (protectedViewCounts[targetView] ?: 0) - 1
                if (nextCount <= 0) {
                    protectedViewCounts.remove(targetView)
                    val prev = protectedViewPrevFilter.remove(targetView) ?: false
                    runCatching { targetView.filterTouchesWhenObscured = prev }
                } else {
                    protectedViewCounts[targetView] = nextCount
                }
            }
        }
        if (window != null) {
            synchronized(protectedWindowStates) {
                val state = protectedWindowStates[window] ?: return
                state.activeCount--
                if (state.activeCount <= 0) {
                    protectedWindowStates.remove(window)
                    if (!state.hadFlagSecureBefore) {
                        runCatching { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        runCatching { window.setHideOverlayWindows(false) }
                    }
                }
            }
        }
    }

    fun signInternalIntent(context: Context?, intent: Intent): Intent {
        val token = getOrCreateInternalIpcToken(context)
        intent.putExtra(SecurityGuards.EXTRA_INTERNAL_IPC_TOKEN, token)
        return intent
    }

    fun verifyInternalIntent(context: Context?, intent: Intent?): Boolean {
        if (intent == null) return false
        val provided = runCatching { intent.getStringExtra(SecurityGuards.EXTRA_INTERNAL_IPC_TOKEN) }.getOrNull()
        return verifyInternalIpcTokenValue(context, provided)
    }

    fun verifyInternalIpcTokenValue(context: Context?, candidateToken: String?): Boolean {
        if (candidateToken.isNullOrBlank()) return false
        return verifyTokenConstantTime(expected = getOrCreateInternalIpcToken(context), provided = candidateToken)
    }

    fun verifyTokenConstantTime(expected: String, provided: String): Boolean {
        if (expected.isBlank() || provided.isBlank()) return false
        val expectedBytes = expected.toByteArray(Charsets.UTF_8)
        val providedBytes = provided.toByteArray(Charsets.UTF_8)
        return MessageDigest.isEqual(expectedBytes, providedBytes)
    }
}
