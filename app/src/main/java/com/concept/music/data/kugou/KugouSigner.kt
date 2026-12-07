package com.concept.music.data.kugou

import com.google.gson.GsonBuilder
import java.math.BigInteger
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.interfaces.RSAPublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Protocol port of MakcRe/KuGouMusicApi (MIT), da5ccfd. See THIRD_PARTY_NOTICES. */
object KugouSigner {
    const val APP_ID = 3116
    const val CLIENT_VERSION = 11440
    private const val ANDROID_SALT = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
    private const val WEB_SALT = "NVPh5oo715z5DIWAeQlhMDsWXXQV4hwt"
    private const val PUBLIC_KEY = "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDECi0Np2UR87scwrvTr72L6oO01rBbbBPriSDFPxr3Z5syug0O24QyQO8bg27+0+4kBzTBTBOZ/WWU0WryL1JSXRTXLgFVxtzIY41Pe7lPOgsfTCn5kZcvKhYKJesKnnJDNr5/abvTGf+rHG3YRwsCHcQ08/q6ifSioBszvb3QiwIDAQAB"
    private const val PUBLIC_KEY_STANDARD = "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDIAG7QOELSYoIJvTFJhMpe1s/gbjDJX51HBNnEl5HXqTW6lQ7LC8jr9fWZTwusknp+sVGzwd40MwP6U5yDE27M/X1+UR4tvOGOqp94TJtQ1EPnWGWXngpeIW5GxoQGao1rmYWAu6oi1z9XkChrsUdC6DJE5E221wf/4WLFxwAtRQIDAQAB"
    private const val PUBLIC_KEY_SIMULATE_OAEP = "MIIBIjANBgkqhkiG9w0BAQEFAAOCAQ8AMIIBCgKCAQEAoW2+Ylo8ALePSQTP0xBFlFmEOHvBD9tS+s7DBlfKEu3RzzvZTaX1JtYbX4+AVUqj6ARz8IM+CKByqGFvbHN/W64XxNI+q7z36ajCL3VTJ2W5G9MCJitc6oGbire4NQfhaEq0nC+hxBWQvCbIFflA2ItrLUbSU7z1bHA/a+jlQm4OWvY+IKnTryOJTPuT1yNOVjbJ8wBLKy2DgQr9pPqWPmEQtGpR5IM9V8Kao6PaSdKYOWGbX3i2+RzIKhvZUxxtJwdVbqPlDPlW9h4/xIBc56Lgvr4aIl8nFtwbj4UJVUTFuGrs0tY9H/tXvZ22dUCKuGxW/gW7ZF+gXz6vHtYarQIDAQAB"
    private const val SIMULATE_AES_IV = "kugousecurity123"
    const val STANDARD_SALT = "OIlwieks28dk2k092lksi2UIkp"
    private class SanitizingTypeAdapterFactory : com.google.gson.TypeAdapterFactory {
        private val supportedRawTypes: Set<Class<*>> = hashSetOf(
            com.concept.music.data.model.Song::class.java,
            com.concept.music.data.model.Playlist::class.java,
            com.concept.music.data.model.LocalAudioTrack::class.java,
            com.concept.music.data.model.LocalMusicFolder::class.java,
            com.concept.music.data.model.LocalLyricFolder::class.java,
            com.concept.music.data.repository.PersistedLocalMusicIndex::class.java,
            com.concept.music.data.repository.LocalListenStatsStore::class.java,
            com.concept.music.data.repository.LocalListenTrackRecord::class.java,
            com.concept.music.data.repository.LocalListenEvent::class.java,
            com.concept.music.data.repository.LocalOnlyPlaylistRecord::class.java,
            com.concept.music.data.repository.PersistedLocalPlaylistStore::class.java,
            com.concept.music.data.recommendation.ArtistImplicitSignal::class.java,
            com.concept.music.data.recommendation.FmPositiveRecord::class.java,
            com.concept.music.data.recommendation.PersistedTasteProfile::class.java,
            com.concept.music.data.recommendation.PersistedPreferenceRecord::class.java,
            com.concept.music.data.recommendation.SongTagMeta::class.java,
            SavedAccount::class.java,
            KugouSession::class.java,
            DeviceIdentity::class.java,
            com.concept.music.data.repository.RecognizedSongRecord::class.java,
            com.concept.music.data.model.LyricData::class.java,
            com.concept.music.data.model.LyricLine::class.java,
            com.concept.music.data.model.LyricWord::class.java,
            com.concept.music.data.model.RankItem::class.java,
            com.concept.music.data.model.FmChannel::class.java,
            com.concept.music.data.model.CloudSongItem::class.java,
            com.concept.music.data.model.CloudDiskSummary::class.java,
            com.concept.music.data.model.BlacklistEntry::class.java,
            com.concept.music.data.model.PurchasedSongItem::class.java,
            com.concept.music.data.model.PurchasedAlbumItem::class.java,
            com.concept.music.ui.viewmodel.SavedPlayQueue::class.java,
            com.concept.music.service.DownloadTaskItem::class.java,
            com.concept.music.service.CarBluetoothDeviceRecord::class.java
        )

        @Suppress("USELESS_CAST", "USELESS_ELVIS", "SENSELESS_COMPARISON")
        private fun sanitizeSongTagMeta(raw: com.concept.music.data.recommendation.SongTagMeta): com.concept.music.data.recommendation.SongTagMeta {
            val cleanFlags = ((raw.contentFlags as Any?) as? Iterable<*>)?.filterIsInstance<String>()?.toSet() ?: emptySet()
            val cleanStyles = ((raw.styleIds as Any?) as? Iterable<*>)?.filterIsInstance<String>()?.toSet() ?: emptySet()
            return com.concept.music.data.recommendation.SongTagMeta(
                languageCode = ((raw.languageCode as Any?) as? String) ?: "",
                isInferredLanguage = raw.isInferredLanguage,
                contentFlags = cleanFlags,
                styleIds = cleanStyles,
                rawLanguage = ((raw.rawLanguage as Any?) as? String) ?: "",
                updatedAtMs = raw.updatedAtMs
            )
        }

        @Suppress("USELESS_CAST", "USELESS_ELVIS", "SENSELESS_COMPARISON")
        private fun sanitizeSavedAccount(raw: SavedAccount): SavedAccount = SavedAccount(
            userId = ((raw.userId as Any?) as? String) ?: "",
            nickname = ((raw.nickname as Any?) as? String) ?: "酷狗用户",
            avatarUrl = ((raw.avatarUrl as Any?) as? String) ?: "",
            autoClaim = raw.autoClaim,
            completedDay = (raw.completedDay as Any?) as? String,
            needsLogin = raw.needsLogin
        )

        @Suppress("USELESS_CAST", "USELESS_ELVIS", "SENSELESS_COMPARISON")
        private fun sanitizeKugouSession(raw: KugouSession): KugouSession = KugouSession(
            userId = ((raw.userId as Any?) as? String) ?: "",
            token = ((raw.token as Any?) as? String) ?: "",
            t1 = (raw.t1 as Any?) as? String,
            vipToken = (raw.vipToken as Any?) as? String,
            loginChannel = (raw.loginChannel as Any?) as? String,
            loginPlat = (raw.loginPlat as Any?) as? Int
        )

        @Suppress("USELESS_CAST", "USELESS_ELVIS", "SENSELESS_COMPARISON")
        private fun sanitizeDeviceIdentity(raw: DeviceIdentity): DeviceIdentity = DeviceIdentity(
            guid = ((raw.guid as Any?) as? String) ?: "",
            mid = ((raw.mid as Any?) as? String) ?: "",
            dev = ((raw.dev as Any?) as? String) ?: "",
            mac = ((raw.mac as Any?) as? String) ?: "02:00:00:00:00:00",
            dfid = ((raw.dfid as Any?) as? String) ?: "-",
            brand = ((raw.brand as Any?) as? String) ?: "",
            manufacturer = ((raw.manufacturer as Any?) as? String) ?: "",
            model = ((raw.model as Any?) as? String) ?: "",
            deviceCode = ((raw.deviceCode as Any?) as? String) ?: "",
            flavor = ((raw.flavor as Any?) as? String) ?: ""
        )

        @Suppress("USELESS_CAST", "USELESS_ELVIS", "SENSELESS_COMPARISON")
        private fun sanitizeSavedPlayQueue(raw: com.concept.music.ui.viewmodel.SavedPlayQueue): com.concept.music.ui.viewmodel.SavedPlayQueue {
            val cleanSongs = ((raw.songs as Any?) as? Iterable<*>)
                ?.filterIsInstance<com.concept.music.data.model.Song>()
                ?.map { it.sanitizeFromJson() }
                ?: emptyList()
            val safeIndex = if (cleanSongs.isEmpty()) 0 else raw.currentIndex.coerceIn(0, cleanSongs.lastIndex)
            return com.concept.music.ui.viewmodel.SavedPlayQueue(
                id = ((raw.id as Any?) as? String) ?: "",
                title = ((raw.title as Any?) as? String) ?: "",
                songs = cleanSongs,
                currentIndex = safeIndex,
                updatedAtMs = raw.updatedAtMs,
                isPersonalFm = raw.isPersonalFm,
                sourceKey = ((raw.sourceKey as Any?) as? String) ?: ""
            )
        }

        @Suppress("USELESS_CAST", "USELESS_ELVIS", "SENSELESS_COMPARISON")
        private fun sanitizeDownloadTaskItem(raw: com.concept.music.service.DownloadTaskItem): com.concept.music.service.DownloadTaskItem {
            val safeReqQuality = ((raw.requestedQuality as Any?) as? com.concept.music.data.model.AudioQuality)
                ?: com.concept.music.data.model.AudioQuality.STANDARD
            val safeActualQuality = ((raw.actualQuality as Any?) as? com.concept.music.data.model.AudioQuality)
                ?: safeReqQuality
            val safeStatus = ((raw.status as Any?) as? com.concept.music.service.DownloadTaskStatus)
                ?: com.concept.music.service.DownloadTaskStatus.FAILED
            val safeSong = ((raw.song as Any?) as? com.concept.music.data.model.Song)?.sanitizeFromJson()
                ?: com.concept.music.data.model.Song(id = "", title = "", artist = "")
            return com.concept.music.service.DownloadTaskItem(
                taskId = ((raw.taskId as Any?) as? String) ?: "",
                song = safeSong,
                requestedQuality = safeReqQuality,
                actualQuality = safeActualQuality,
                status = safeStatus,
                progress = if (raw.progress.isFinite()) raw.progress.coerceIn(0f, 1f) else 0f,
                downloadedBytes = raw.downloadedBytes.coerceAtLeast(0L),
                totalBytes = raw.totalBytes.coerceAtLeast(0L),
                fileName = ((raw.fileName as Any?) as? String) ?: "",
                savedAudioPath = ((raw.savedAudioPath as Any?) as? String) ?: "",
                savedLrcPath = ((raw.savedLrcPath as Any?) as? String) ?: "",
                embeddedCover = raw.embeddedCover,
                embeddedLyric = raw.embeddedLyric,
                embeddedMetadata = raw.embeddedMetadata,
                errorMessage = (raw.errorMessage as Any?) as? String,
                createdAtMs = raw.createdAtMs
            )
        }

        @Suppress("USELESS_CAST", "USELESS_ELVIS", "SENSELESS_COMPARISON")
        private fun sanitizeCarBluetoothDeviceRecord(
            raw: com.concept.music.service.CarBluetoothDeviceRecord
        ): com.concept.music.service.CarBluetoothDeviceRecord = com.concept.music.service.CarBluetoothDeviceRecord(
            deviceKey = ((raw.deviceKey as Any?) as? String) ?: "",
            displayName = ((raw.displayName as Any?) as? String) ?: "",
            macAddress = ((raw.macAddress as Any?) as? String) ?: "",
            classification = ((raw.classification as Any?) as? com.concept.music.service.CarDeviceClassification)
                ?: com.concept.music.service.CarDeviceClassification.IGNORED_NON_CAR,
            updatedAtMs = raw.updatedAtMs
        )

        override fun <T : Any?> create(gson: com.google.gson.Gson, type: com.google.gson.reflect.TypeToken<T>): com.google.gson.TypeAdapter<T>? {
            if (type.rawType !in supportedRawTypes) return null
            val delegate = gson.getDelegateAdapter(this, type)
            return object : com.google.gson.TypeAdapter<T>() {
                override fun write(out: com.google.gson.stream.JsonWriter, value: T?) {
                    delegate.write(out, value)
                }

                @Suppress("UNCHECKED_CAST")
                override fun read(reader: com.google.gson.stream.JsonReader): T? {
                    val parsed = delegate.read(reader) ?: return null
                    return when (parsed) {
                        is com.concept.music.data.model.Song -> parsed.sanitizeFromJson() as T
                        is com.concept.music.data.model.Playlist -> parsed.sanitizeFromJson() as T
                        is com.concept.music.data.model.LocalAudioTrack -> parsed.sanitizeFromJson() as T
                        is com.concept.music.data.model.LocalMusicFolder -> parsed.sanitizeFromJson() as T
                        is com.concept.music.data.model.LocalLyricFolder -> parsed.sanitizeFromJson() as T
                        is com.concept.music.data.repository.PersistedLocalMusicIndex -> parsed.sanitizeFromJson() as T
                        is com.concept.music.data.repository.LocalListenStatsStore -> parsed.sanitizeFromJson() as T
                        is com.concept.music.data.repository.LocalListenTrackRecord -> parsed.sanitizeFromJson() as T
                        is com.concept.music.data.repository.LocalListenEvent -> parsed.sanitizeFromJson() as T
                        is com.concept.music.data.repository.LocalOnlyPlaylistRecord -> parsed.sanitizeFromJson() as T
                        is com.concept.music.data.repository.PersistedLocalPlaylistStore -> parsed.sanitizeFromJson() as T
                        is com.concept.music.data.recommendation.ArtistImplicitSignal -> parsed.sanitizeFromJson() as T
                        is com.concept.music.data.recommendation.FmPositiveRecord -> parsed.sanitizeFromJson() as T
                        is com.concept.music.data.recommendation.PersistedTasteProfile -> parsed.sanitizeFromJson() as T
                        is com.concept.music.data.recommendation.PersistedPreferenceRecord -> parsed.sanitizeFromJson() as T
                        is com.concept.music.data.recommendation.SongTagMeta -> sanitizeSongTagMeta(parsed) as T
                        is SavedAccount -> sanitizeSavedAccount(parsed) as T
                        is KugouSession -> sanitizeKugouSession(parsed) as T
                        is DeviceIdentity -> sanitizeDeviceIdentity(parsed) as T
                        is com.concept.music.data.repository.RecognizedSongRecord -> parsed.sanitizeFromJson() as T
                        is com.concept.music.data.model.LyricData -> parsed.sanitizeFromJson() as T
                        is com.concept.music.data.model.LyricLine -> parsed.sanitizeFromJson() as T
                        is com.concept.music.data.model.LyricWord -> parsed.sanitizeFromJson() as T
                        is com.concept.music.data.model.RankItem -> parsed.sanitizeFromJson() as T
                        is com.concept.music.data.model.FmChannel -> parsed.sanitizeFromJson() as T
                        is com.concept.music.data.model.CloudSongItem -> parsed.sanitizeFromJson() as T
                        is com.concept.music.data.model.CloudDiskSummary -> parsed.sanitizeFromJson() as T
                        is com.concept.music.data.model.BlacklistEntry -> parsed.sanitizeFromJson() as T
                        is com.concept.music.data.model.PurchasedSongItem -> parsed.sanitizeFromJson() as T
                        is com.concept.music.data.model.PurchasedAlbumItem -> parsed.sanitizeFromJson() as T
                        is com.concept.music.ui.viewmodel.SavedPlayQueue -> sanitizeSavedPlayQueue(parsed) as T
                        is com.concept.music.service.DownloadTaskItem -> sanitizeDownloadTaskItem(parsed) as T
                        is com.concept.music.service.CarBluetoothDeviceRecord -> sanitizeCarBluetoothDeviceRecord(parsed) as T
                        else -> parsed
                    }
                }
            }
        }
    }

    val gson: com.google.gson.Gson by lazy(LazyThreadSafetyMode.PUBLICATION) {
        GsonBuilder()
            .disableHtmlEscaping()
            .registerTypeAdapterFactory(SanitizingTypeAdapterFactory())
            .create()
    }
    private val HEX_CHARS = charArrayOf(
        '0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f'
    )
    private val ANDROID_SALT_BYTES = ANDROID_SALT.toByteArray(Charsets.UTF_8)
    private val WEB_SALT_BYTES = WEB_SALT.toByteArray(Charsets.UTF_8)
    private val STANDARD_SALT_BYTES = STANDARD_SALT.toByteArray(Charsets.UTF_8)
    private val SIMULATE_AES_IV_SPEC by lazy(LazyThreadSafetyMode.PUBLICATION) {
        IvParameterSpec(SIMULATE_AES_IV.toByteArray(Charsets.UTF_8))
    }
    private val sharedSecureRandom: SecureRandom by lazy(LazyThreadSafetyMode.PUBLICATION) {
        SecureRandom()
    }
    private val md5ThreadLocal: ThreadLocal<MessageDigest> = ThreadLocal.withInitial {
        MessageDigest.getInstance("MD5")
    }
    private val aesCbcCipherThreadLocal: ThreadLocal<Cipher> = ThreadLocal.withInitial {
        Cipher.getInstance("AES/CBC/PKCS5Padding")
    }
    private val rsaLitePublicKey: RSAPublicKey by lazy {
        KeyFactory.getInstance("RSA")
            .generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(PUBLIC_KEY))) as RSAPublicKey
    }
    private val rsaStandardPublicKey: RSAPublicKey by lazy {
        KeyFactory.getInstance("RSA")
            .generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(PUBLIC_KEY_STANDARD))) as RSAPublicKey
    }
    private val rsaSimulateOaepPublicKey: java.security.PublicKey by lazy {
        KeyFactory.getInstance("RSA")
            .generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(PUBLIC_KEY_SIMULATE_OAEP)))
    }
    private val simulateOaepSpec by lazy(LazyThreadSafetyMode.PUBLICATION) {
        javax.crypto.spec.OAEPParameterSpec(
            "SHA-256",
            "MGF1",
            java.security.spec.MGF1ParameterSpec.SHA256,
            javax.crypto.spec.PSource.PSpecified.DEFAULT
        )
    }

    private fun borrowMd5(): MessageDigest = md5ThreadLocal.get()!!.apply { reset() }

    private fun updateOrderedParams(digest: MessageDigest, params: Map<String, String>, web: Boolean) {
        if (params.isEmpty()) return
        if (web) {
            val formatted = ArrayList<String>(params.size)
            for ((k, v) in params) formatted.add("$k=$v")
            formatted.sort()
            for (entry in formatted) {
                digest.update(entry.toByteArray(Charsets.UTF_8))
            }
        } else {
            val entries = params.entries.toTypedArray()
            java.util.Arrays.sort(entries, Comparator { a, b -> a.key.compareTo(b.key) })
            val eq = '='.code.toByte()
            for (e in entries) {
                digest.update(e.key.toByteArray(Charsets.UTF_8))
                digest.update(eq)
                digest.update(e.value.toByteArray(Charsets.UTF_8))
            }
        }
    }

    private fun hexNibble(c: Char): Int = when (c) {
        in '0'..'9' -> c.code - '0'.code
        in 'a'..'f' -> c.code - 'a'.code + 10
        in 'A'..'F' -> c.code - 'A'.code + 10
        else -> throw NumberFormatException("Invalid hex char: $c")
    }

    private fun hexToBytes(hex: String): ByteArray {
        val pairCount = hex.length / 2
        val out = ByteArray(pairCount)
        var i = 0
        var j = 0
        while (j < pairCount) {
            out[j++] = ((hexNibble(hex[i]) shl 4) or hexNibble(hex[i + 1])).toByte()
            i += 2
        }
        return out
    }

    fun md5(text: String): String = hex(borrowMd5().digest(text.toByteArray(Charsets.UTF_8)))
    fun mid(guid: String): String = BigInteger(md5(guid), 16).toString()
    fun random(length: Int): String {
        val alphabet = "0123456789abcdefghijklmnopqrstuvwxyz"
        val out = CharArray(length)
        for (i in 0 until length) {
            out[i] = alphabet[sharedSecureRandom.nextInt(alphabet.length)]
        }
        return String(out)
    }
    fun signature(params: Map<String, String>, body: String = "", web: Boolean = false): String {
        val saltBytes = if (web) WEB_SALT_BYTES else ANDROID_SALT_BYTES
        val digest = borrowMd5()
        digest.update(saltBytes)
        updateOrderedParams(digest, params, web)
        if (body.isNotEmpty()) digest.update(body.toByteArray(Charsets.UTF_8))
        digest.update(saltBytes)
        return hex(digest.digest())
    }
    /**
     * 对齐 MakcRe/KuGouMusicApi util/helper.js Buffer 分支：
     * 二进制请求体（如听歌识曲 PCM 裸流）必须直接以原始字节喂入 MD5，严禁经字符串转 UTF-8 导致高位字节篡改。
     */
    fun signatureBytes(params: Map<String, String>, body: ByteArray, web: Boolean = false): String {
        val saltBytes = if (web) WEB_SALT_BYTES else ANDROID_SALT_BYTES
        val digest = borrowMd5()
        digest.update(saltBytes)
        updateOrderedParams(digest, params, web)
        if (body.isNotEmpty()) {
            digest.update(body)
        }
        digest.update(saltBytes)
        return hex(digest.digest())
    }
    fun paramsKey(time: Long, extra: String = ""): String = md5("$APP_ID$ANDROID_SALT$CLIENT_VERSION$time$extra")
    fun signCloudKey(hash: String, pid: Int = 20026): String =
        md5("musicclound${hash.lowercase()}${pid}ebd1ac3134c880bda6a2194537843caa0162e2e7")
    fun bssVerifyCode(bucket: String = "musicclound", appId: Int = APP_ID): String =
        md5("$appId${bucket}8ae10344e9738dcb")
    fun randomHex(length: Int): String {
        val out = CharArray(length)
        for (i in 0 until length) {
            out[i] = HEX_CHARS[sharedSecureRandom.nextInt(16)]
        }
        return String(out)
    }
    fun rsaNoPadLiteToken(rawToken: String): String {
        val encrypted = rsa("moc.uoguk.59::$rawToken", useStandardKey = false).uppercase()
        return "h5$encrypted"
    }
    fun paramsKeyStandard(time: Long, appId: Int = 1005, clientVer: Int = 20489, extra: String = ""): String =
        md5("$appId$STANDARD_SALT$clientVer$time$extra")
    fun signatureStandard(params: Map<String, String>, body: String = ""): String {
        val digest = borrowMd5()
        digest.update(STANDARD_SALT_BYTES)
        updateOrderedParams(digest, params, web = false)
        if (body.isNotEmpty()) digest.update(body.toByteArray(Charsets.UTF_8))
        digest.update(STANDARD_SALT_BYTES)
        return hex(digest.digest())
    }
    data class Encrypted(val ciphertext: String, val key: String)
    fun encrypt(text: String, temporaryKey: String = random(16)): Encrypted {
        val key = md5(temporaryKey)
        return Encrypted(aes(text, key, key.takeLast(16)), temporaryKey)
    }
    fun aes(text: String, key: String, iv: String): String {
        val cipher = aesCbcCipherThreadLocal.get()!!
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key.toByteArray(Charsets.UTF_8), "AES"), IvParameterSpec(iv.toByteArray(Charsets.UTF_8)))
        return hex(cipher.doFinal(text.toByteArray(Charsets.UTF_8)))
    }
    fun decrypt(hex: String, temporaryKey: String): String {
        val key = md5(temporaryKey)
        val cipher = aesCbcCipherThreadLocal.get()!!
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key.toByteArray(Charsets.UTF_8), "AES"), IvParameterSpec(key.takeLast(16).toByteArray(Charsets.UTF_8)))
        return cipher.doFinal(hexToBytes(hex)).toString(Charsets.UTF_8)
    }
    fun rsa(text: String, useStandardKey: Boolean = false): String {
        val key = if (useStandardKey) rsaStandardPublicKey else rsaLitePublicKey
        val size = (key.modulus.bitLength() + 7) / 8
        val bytes = text.toByteArray(Charsets.UTF_8)
        require(bytes.size <= size) { "登录加密数据长度超限" }
        // Upstream pads on the RIGHT and uses raw modular exponentiation, not PKCS#1.
        return BigInteger(1, bytes.copyOf(size)).modPow(key.publicExponent, key.modulus).toString(16).padStart(size * 2, '0')
    }
    fun rsaPkcs1(payload: String, lite: Boolean = true): String {
        val key = if (lite) rsaLitePublicKey else rsaStandardPublicKey
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        return hex(cipher.doFinal(payload.toByteArray(Charsets.UTF_8)))
    }
    fun playlistAesEncrypt(data: String): Pair<String, String> {
        val (key, encrypted) = playlistAesEncryptBytes(data)
        return Pair(key, Base64.getEncoder().encodeToString(encrypted))
    }

    fun playlistAesEncryptBytes(data: String): Pair<String, ByteArray> {
        val alphabet = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
        val keyChars = CharArray(6)
        for (i in 0 until 6) {
            keyChars[i] = alphabet[sharedSecureRandom.nextInt(alphabet.length)]
        }
        val key = String(keyChars)
        val md = md5(key)
        val encKey = md.substring(0, 16)
        val iv = md.substring(16, 32)
        val cipher = aesCbcCipherThreadLocal.get()!!
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(encKey.toByteArray(Charsets.UTF_8), "AES"), IvParameterSpec(iv.toByteArray(Charsets.UTF_8)))
        val encrypted = cipher.doFinal(data.toByteArray(Charsets.UTF_8))
        return Pair(key, encrypted)
    }

    fun playlistAesDecrypt(key: String, base64Cipher: String): String {
        return playlistAesDecrypt(Base64.getDecoder().decode(base64Cipher), key)
    }

    fun playlistAesDecrypt(cipherBytes: ByteArray, key: String): String {
        val md = md5(key)
        val encKey = md.substring(0, 16)
        val iv = md.substring(16, 32)
        val cipher = aesCbcCipherThreadLocal.get()!!
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(encKey.toByteArray(Charsets.UTF_8), "AES"), IvParameterSpec(iv.toByteArray(Charsets.UTF_8)))
        val decrypted = cipher.doFinal(cipherBytes)
        return String(decrypted, Charsets.UTF_8)
    }

    data class SimulatedSidEdt(val sid: String, val edt: String)

    /**
     * 完整移植自 MakcRe/KuGouMusicApi util/generate_simulate.js:
     * 生成模拟的行为指纹数据 EDT (AES-128-CBC, IV="kugousecurity123") 与 SID (RSA-OAEP SHA-256)。
     */
    fun generateSimulate(
        mid: String,
        userId: String,
        dfid: String = "-",
        webglHash: String = md5("kugou_webgl_${mid}_$userId")
    ): SimulatedSidEdt {
        val rnd = sharedSecureRandom
        fun ri(min: Int, max: Int): Int = min + rnd.nextInt((max - min + 1).coerceAtLeast(1))
        val sentinel = 0xFFFFFFFFL - rnd.nextInt(20).toLong()
        val key16 = md5(random(16)).substring(0, 16)

        val points = ri(30, 60)
        val sx = ri(200, 600).toDouble()
        val sy = ri(200, 500).toDouble()
        val ex = ri(500, 700).toDouble()
        val ey = ri(80, 150).toDouble()
        val c1x = sx + (ex - sx) * 0.3 + ri(-80, 80)
        val c1y = sy + (ey - sy) * 0.2 + ri(-60, 60)
        val c2x = sx + (ex - sx) * 0.7 + ri(-60, 60)
        val c2y = sy + (ey - sy) * 0.8 + ri(-40, 40)

        val entries = ArrayList<String>(points * 2 + 24)
        var ts = 0
        var ei = 0
        entries.add("5,0,0")
        entries.add("5,$sentinel,0")
        entries.add("5,0,0")
        entries.add("5,$sentinel,0")

        ts += ri(5, 20)
        entries.add("6,$ts,$ei,750,500")
        entries.add("6,$sentinel,$ei,750,500")
        ei++

        repeat(3) {
            ts += ri(80, 600)
            entries.add("5,$ts,$ei")
            entries.add("5,$sentinel,$ei")
            ei++
        }

        var si = 0
        for (i in 0..points) {
            val t = i.toDouble() / points.toDouble()
            val u = 1.0 - t
            val bx = u * u * u * sx + 3 * u * u * t * c1x + 3 * u * t * t * c2x + t * t * t * ex
            val by = u * u * u * sy + 3 * u * u * t * c1y + 3 * u * t * t * c2y + t * t * t * ey
            val jitter = maxOf(0.5, 3.0 - t * 2.5)
            val px = kotlin.math.round(bx + (rnd.nextDouble() - 0.5) * jitter).toInt()
            val py = kotlin.math.round(by + (rnd.nextDouble() - 0.5) * jitter).toInt()
            ts += ri(8, 50)
            entries.add("3,$ts,$si,$px,$py")
            entries.add("3,$sentinel,$si,$px,$py")
            if (i > 0 && i % 12 == 0) {
                ts += ri(20, 60)
                entries.add("5,$ts,$ei")
                entries.add("5,$sentinel,$ei")
                ei++
            }
            si = (si + 1) % 2
        }

        ts += ri(5, 30)
        val endXInt = kotlin.math.round(ex).toInt()
        val endYInt = kotlin.math.round(ey).toInt()
        entries.add("3,$ts,1,${endXInt + ri(-5, 5)},${endYInt + ri(-5, 5)}")
        entries.add("3,$sentinel,1,$endXInt,$endYInt")

        val safeMid = mid.ifBlank { "0" }
        val safeUid = userId.ifBlank { "0" }
        val safeDfid = if (dfid.isBlank() || dfid == "-") "0" else dfid
        val nowMs = System.currentTimeMillis()
        val sidPlaintext = "mid=$safeMid;userid=$safeUid;dfid=$safeDfid;webgl=$webglHash;webdriver=0;ts=$nowMs;data=${entries.joinToString(":")}"

        val key16Bytes = key16.toByteArray(Charsets.UTF_8)
        val aesCipher = aesCbcCipherThreadLocal.get()!!
        aesCipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(key16Bytes, "AES"),
            SIMULATE_AES_IV_SPEC
        )
        val edtBase64 = Base64.getEncoder().encodeToString(aesCipher.doFinal(sidPlaintext.toByteArray(Charsets.UTF_8)))

        val rsaCipher = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding")
        rsaCipher.init(Cipher.ENCRYPT_MODE, rsaSimulateOaepPublicKey, simulateOaepSpec)
        val sidBase64 = Base64.getEncoder().encodeToString(rsaCipher.doFinal(key16Bytes))

        return SimulatedSidEdt(sid = sidBase64, edt = edtBase64)
    }

    /** QQ ptlogin 扫码登录 qrsig -> ptqrtoken 哈希算法（对齐 MakcRe/KuGouMusicApi login_qq_qr_create.js） */
    fun hash33(input: String): Int {
        var hash = 0
        for (ch in input) {
            hash += (hash shl 5) + ch.code
        }
        return hash and 0x7FFFFFFF
    }

    private fun hex(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i shl 1] = HEX_CHARS[v ushr 4]
            out[(i shl 1) + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(out)
    }
}
