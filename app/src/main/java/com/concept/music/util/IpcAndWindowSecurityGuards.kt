package com.concept.music.util

import android.content.Context
import android.content.Intent
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.view.View
import android.view.Window
import android.view.WindowManager
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.WeakHashMap
import javax.crypto.Cipher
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

    private val secureRandom = SecureRandom()

    @Volatile
    private var cachedIpcToken: String? = null

    @Volatile
    private var cachedIpcSecretKey: SecretKey? = null

    private data class WindowSecurityState(
        var activeCount: Int = 0,
        var hadFlagSecureBefore: Boolean = false
    )

    private val protectedWindowStates = WeakHashMap<Window, WindowSecurityState>()
    private val protectedViewPrevFilter = WeakHashMap<View, Boolean>()
    private val protectedViewCounts = WeakHashMap<View, Int>()

    private fun getOrCreateIpcKeystoreKey(forceRecreate: Boolean = false): SecretKey? {
        if (!forceRecreate && cachedIpcSecretKey != null) {
            return cachedIpcSecretKey
        }
        return runCatching {
            val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            if (forceRecreate) {
                runCatching { ks.deleteEntry(IPC_KEYSTORE_ALIAS) }
                cachedIpcSecretKey = null
            }
            val existing = if (!forceRecreate) {
                runCatching { ks.getKey(IPC_KEYSTORE_ALIAS, null) as? SecretKey }.getOrNull()
            } else null
            val resolved = existing ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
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
            cachedIpcSecretKey = resolved
            resolved
        }.getOrNull()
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
        return runCatching { encodeWithKey(key) }.getOrElse {
            val rebuilt = getOrCreateIpcKeystoreKey(forceRecreate = true) ?: return null
            runCatching { encodeWithKey(rebuilt) }.getOrNull()
        }
    }

    private fun decryptIpcTokenFromPrefs(stored: String?): String? {
        val raw = stored?.trim().orEmpty()
        if (!raw.startsWith(IPC_TOKEN_ENC_PREFIX)) return null
        val payload = raw.removePrefix(IPC_TOKEN_ENC_PREFIX)
        val parts = payload.split(":")
        if (parts.size != 2 || parts[0].isBlank() || parts[1].isBlank()) return null
        val key = getOrCreateIpcKeystoreKey(forceRecreate = false) ?: return null
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, Base64.getDecoder().decode(parts[0])))
            cipher.updateAAD(KEY_INTERNAL_IPC_TOKEN.toByteArray(Charsets.UTF_8))
            val plain = String(cipher.doFinal(Base64.getDecoder().decode(parts[1])), Charsets.UTF_8)
            plain.takeIf { it.length >= 64 && it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' } }
        }.getOrNull()
    }

    fun getOrCreateInternalIpcToken(context: Context?): String {
        cachedIpcToken?.let { return it }
        synchronized(this) {
            cachedIpcToken?.let { return it }
            val prefs = runCatching {
                context?.applicationContext?.getSharedPreferences(IPC_PREFS_NAME, Context.MODE_PRIVATE)
                    ?: context?.getSharedPreferences(IPC_PREFS_NAME, Context.MODE_PRIVATE)
            }.getOrNull()

            val encryptedStored = runCatching { prefs?.getString(KEY_INTERNAL_IPC_TOKEN_ENC, null) }.getOrNull()
            val decryptedExisting = decryptIpcTokenFromPrefs(encryptedStored)
            if (decryptedExisting != null) {
                runCatching {
                    if (prefs?.contains(KEY_INTERNAL_IPC_TOKEN) == true) {
                        prefs.edit().remove(KEY_INTERNAL_IPC_TOKEN).apply()
                    }
                }
                cachedIpcToken = decryptedExisting
                return decryptedExisting
            }

            val legacyPlain = runCatching { prefs?.getString(KEY_INTERNAL_IPC_TOKEN, null) }
                .getOrNull()
                ?.takeIf { it.length >= 64 && it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' } }
            val resolvedToken = legacyPlain ?: run {
                val randomBytes = ByteArray(32)
                secureRandom.nextBytes(randomBytes)
                randomBytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
            }

            // Fail-Closed 加密持久化：仅在成功由 AndroidKeyStore 加密后才写入磁盘，严禁明文落盘
            val encryptedPayload = encryptIpcTokenForPrefs(resolvedToken)
            runCatching {
                val editor = prefs?.edit()
                if (editor != null) {
                    if (encryptedPayload != null) {
                        editor.putString(KEY_INTERNAL_IPC_TOKEN_ENC, encryptedPayload)
                    }
                    editor.remove(KEY_INTERNAL_IPC_TOKEN)
                    editor.apply()
                }
            }
            cachedIpcToken = resolvedToken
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
