package com.concept.music.service

import android.content.Context
import com.concept.music.data.kugou.NetworkClientProvider
import com.concept.music.util.SecurityGuards
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.log10
import kotlin.math.roundToInt

/**
 * 解析后的酷狗官方 814 字节 `ViPER4WindowsX` `.vpf` 声学配置（广泛应用于 AirPods / Sony / 森海塞尔 / OPPO 等耳机型号）。
 */
data class ParsedVpfProfile(
    val bassEnabled: Boolean,
    val bassCutoffHz: Int,
    val bassBoostStrength: Int,
    val vocalClarityStrength: Int,
    val virtualizerStrength: Int,
    val soundstageDepthStrength: Int,
    val tenBandLevelsMb: List<Int>,
    val reverbMode: ReverbMode,
    val reverbWetMix: Int,
    val preampGainDb: Float
)

/**
 * 已加载并验证就绪的官方音效资产（`.irs`/`.wav` 脉冲响应或 `.vpf` 声学参数）。
 */
data class LoadedOfficialEffectAsset(
    val effectId: String,
    val impulseResponse: ParsedImpulseResponse? = null,
    val vpfProfile: ParsedVpfProfile? = null
) {
    val hasPlayablePayload: Boolean
        get() = impulseResponse != null || vpfProfile != null
}

/**
 * 酷狗官方 `.irs` / `.wav` / `.vpf` 音效资产安全下载器、解析器与 ≤20MB 有界 LRU 磁盘缓存。
 */
object OfficialEffectAssetStore {
    private const val CACHE_DIR_NAME = "official_sound_effects"
    private const val MAX_SINGLE_ASSET_BYTES = 2 * 1024 * 1024 // 2 MB 硬上限
    private const val MAX_CACHE_TOTAL_BYTES = 20L * 1024L * 1024L // 20 MB 有界 LRU 磁盘上限
    private const val MAX_IR_FRAMES_RAW = 192_000 // 单声道最多 2s@96kHz 原始样本解析上限
    private const val VPF_MAGIC = "ViPER4WindowsX"

    private val cacheIoLock = Any()

    internal fun isAllowedOfficialAssetUrl(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return false
        val parsed = trimmed.toHttpUrlOrNull() ?: return false
        if (parsed.scheme != "http" && parsed.scheme != "https") return false
        val host = parsed.host
        return SecurityGuards.matchesDomainOrSubdomain(host, "kugou.com")
    }

    suspend fun loadOfficialAsset(
        context: Context?,
        effectId: String,
        irsUrls: List<String>,
        vpfUrls: List<String>
    ): LoadedOfficialEffectAsset? = withContext(Dispatchers.IO) {
        val cleanId = effectId.trim()
        if (cleanId.isEmpty()) return@withContext null

        var parsedIr: ParsedImpulseResponse? = null
        for (url in irsUrls) {
            if (!isAllowedOfficialAssetUrl(url)) continue
            val bytes = fetchBytesWithCache(context, url) ?: continue
            val candidate = parseRiffWaveImpulseResponse(bytes)
            if (candidate != null && candidate.frameCount > 0) {
                parsedIr = candidate
                break
            }
        }

        var parsedVpf: ParsedVpfProfile? = null
        if (parsedIr == null) {
            for (url in vpfUrls) {
                if (!isAllowedOfficialAssetUrl(url)) continue
                val bytes = fetchBytesWithCache(context, url) ?: continue
                val candidate = parseViperVpfProfile(bytes)
                if (candidate != null) {
                    parsedVpf = candidate
                    break
                }
            }
        }

        val result = LoadedOfficialEffectAsset(
            effectId = cleanId,
            impulseResponse = parsedIr,
            vpfProfile = parsedVpf
        )
        if (result.hasPlayablePayload) result else null
    }

    private fun cacheDir(context: Context): File =
        File(context.cacheDir, CACHE_DIR_NAME).apply { mkdirs() }

    private fun cacheFileNameForUrl(url: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(36)
        for (i in 0 until 16) {
            sb.append(String.format("%02x", digest[i]))
        }
        val ext = when {
            url.endsWith(".vpf", ignoreCase = true) -> ".vpf"
            url.endsWith(".wav", ignoreCase = true) -> ".wav"
            else -> ".irs"
        }
        return sb.append(ext).toString()
    }

    private fun fetchBytesWithCache(context: Context?, url: String): ByteArray? {
        val cacheFile = context?.let { File(cacheDir(it), cacheFileNameForUrl(url)) }
        if (cacheFile != null && cacheFile.isFile && cacheFile.length() in 32L..MAX_SINGLE_ASSET_BYTES.toLong()) {
            val cached = runCatching {
                cacheFile.setLastModified(System.currentTimeMillis())
                cacheFile.readBytes()
            }.getOrNull()
            if (cached != null && cached.size >= 32) return cached
        }

        val downloaded = downloadBoundedBytes(url) ?: return null
        if (cacheFile != null) {
            synchronized(cacheIoLock) {
                runCatching {
                    val tmp = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
                    tmp.writeBytes(downloaded)
                    if (!tmp.renameTo(cacheFile)) {
                        cacheFile.writeBytes(downloaded)
                        tmp.delete()
                    }
                    trimCacheIfNeeded(cacheFile.parentFile ?: cacheDir(context!!))
                }
            }
        }
        return downloaded
    }

    private fun downloadBoundedBytes(url: String): ByteArray? {
        if (!isAllowedOfficialAssetUrl(url)) return null
        val req = Request.Builder()
            .url(url)
            .get()
            .build()
        return runCatching {
            NetworkClientProvider.backgroundClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body ?: return@use null
                val contentLen = body.contentLength()
                if (contentLen > MAX_SINGLE_ASSET_BYTES) return@use null
                val input = body.byteStream()
                val out = ByteArrayOutputStream(minOf(contentLen.toInt().coerceAtLeast(16_384), 262_144))
                val buf = ByteArray(16_384)
                var total = 0
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_SINGLE_ASSET_BYTES) return@use null
                    out.write(buf, 0, read)
                }
                out.toByteArray()
            }
        }.getOrNull()
    }

    private fun trimCacheIfNeeded(dir: File) {
        val files = dir.listFiles()?.filter { it.isFile } ?: return
        var totalBytes = files.sumOf { it.length() }
        if (totalBytes <= MAX_CACHE_TOTAL_BYTES) return
        val sortedOldestFirst = files.sortedBy { it.lastModified() }
        for (f in sortedOldestFirst) {
            if (totalBytes <= (MAX_CACHE_TOTAL_BYTES * 80L) / 100L) break
            val sz = f.length()
            if (f.delete()) {
                totalBytes -= sz
            }
        }
    }

    fun clearCache(context: Context) {
        synchronized(cacheIoLock) {
            runCatching {
                File(context.cacheDir, CACHE_DIR_NAME).listFiles()?.forEach { it.delete() }
            }
        }
    }

    /**
     * 解析标准未加密 RIFF WAVE 脉冲响应文件（支持 16/24/32-bit PCM 与 32-bit IEEE Float，单/双声道）。
     */
    internal fun parseRiffWaveImpulseResponse(bytes: ByteArray): ParsedImpulseResponse? {
        if (bytes.size < 44 || bytes.size > MAX_SINGLE_ASSET_BYTES) return null
        if (bytes[0] != 'R'.code.toByte() || bytes[1] != 'I'.code.toByte() ||
            bytes[2] != 'F'.code.toByte() || bytes[3] != 'F'.code.toByte()
        ) return null
        if (bytes[8] != 'W'.code.toByte() || bytes[9] != 'A'.code.toByte() ||
            bytes[10] != 'V'.code.toByte() || bytes[11] != 'E'.code.toByte()
        ) return null

        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var offset = 12
        var audioFormat = -1
        var channels = 0
        var sampleRate = 0
        var bitsPerSample = 0
        var dataOffset = -1
        var dataSize = 0

        while (offset + 8 <= bytes.size) {
            val chunkId0 = bytes[offset].toInt().toChar()
            val chunkId1 = bytes[offset + 1].toInt().toChar()
            val chunkId2 = bytes[offset + 2].toInt().toChar()
            val chunkId3 = bytes[offset + 3].toInt().toChar()
            val chunkSize = bb.getInt(offset + 4)
            if (chunkSize < 0) return null
            val payloadStart = offset + 8
            val available = bytes.size - payloadStart
            if (available < 0) break
            val safeSize = minOf(chunkSize, available)

            if (chunkId0 == 'f' && chunkId1 == 'm' && chunkId2 == 't' && chunkId3 == ' ' && safeSize >= 16) {
                audioFormat = bb.getShort(payloadStart).toInt() and 0xFFFF
                channels = bb.getShort(payloadStart + 2).toInt() and 0xFFFF
                sampleRate = bb.getInt(payloadStart + 4)
                bitsPerSample = bb.getShort(payloadStart + 14).toInt() and 0xFFFF
                // 支持 WAVE_FORMAT_EXTENSIBLE (0xFFFE) 自动读取 SubFormat
                if (audioFormat == 0xFFFE && safeSize >= 40) {
                    audioFormat = bb.getShort(payloadStart + 24).toInt() and 0xFFFF
                }
            } else if (chunkId0 == 'd' && chunkId1 == 'a' && chunkId2 == 't' && chunkId3 == 'a') {
                dataOffset = payloadStart
                dataSize = safeSize
                break
            }

            val paddedSize = chunkSize + (chunkSize and 1)
            val nextOffset = payloadStart + paddedSize
            if (nextOffset <= offset) break
            offset = nextOffset
        }

        if (dataOffset < 0 || dataSize <= 0) return null
        if (channels !in 1..2 || sampleRate !in 8_000..384_000) return null
        val bytesPerSample = when {
            audioFormat == 3 && bitsPerSample == 32 -> 4
            audioFormat == 1 && bitsPerSample == 16 -> 2
            audioFormat == 1 && bitsPerSample == 24 -> 3
            audioFormat == 1 && bitsPerSample == 32 -> 4
            else -> return null
        }
        val frameBytes = bytesPerSample * channels
        val totalFrames = (dataSize / frameBytes).coerceAtMost(MAX_IR_FRAMES_RAW)
        if (totalFrames <= 0) return null

        val left = FloatArray(totalFrames)
        val right = FloatArray(totalFrames)
        var pos = dataOffset

        fun readSampleAt(p: Int): Float {
            val raw = when {
                audioFormat == 3 -> bb.getFloat(p)
                bitsPerSample == 16 -> bb.getShort(p).toFloat() / 32768f
                bitsPerSample == 24 -> {
                    val b0 = bytes[p].toInt() and 0xFF
                    val b1 = bytes[p + 1].toInt() and 0xFF
                    val b2 = bytes[p + 2].toInt()
                    val v = (b2 shl 16) or (b1 shl 8) or b0
                    v.toFloat() / 8388608f
                }
                else -> bb.getInt(p).toFloat() / 2147483648f
            }
            return if (raw.isFinite()) raw.coerceIn(-4f, 4f) else 0f
        }

        for (i in 0 until totalFrames) {
            val sL = readSampleAt(pos)
            val sR = if (channels == 2) readSampleAt(pos + bytesPerSample) else sL
            left[i] = sL
            right[i] = sR
            pos += frameBytes
        }

        val gainScale = PartitionedFftConvolver.computeAutoGainScale(left, right)
        return ParsedImpulseResponse(
            sampleRateHz = sampleRate,
            leftTaps = left,
            rightTaps = right,
            autoGainScale = gainScale
        )
    }

    /**
     * 解析酷狗官方 814 字节 `ViPER4WindowsX` `.vpf` 声学配置（支持 AirPods / Sony / 森海塞尔 / OPPO 等热门耳机专属调音）。
     */
    internal fun parseViperVpfProfile(bytes: ByteArray): ParsedVpfProfile? {
        if (bytes.size < 814 || bytes.size > MAX_SINGLE_ASSET_BYTES) return null
        for (i in VPF_MAGIC.indices) {
            if (bytes[i] != VPF_MAGIC[i].code.toByte()) return null
        }
        val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)

        fun safeFloat(off: Int, fallback: Float = 0f): Float {
            val v = bb.getFloat(off)
            return if (v.isFinite()) v else fallback
        }

        val bassEnabled = bb.getInt(550) != 0
        val bassFreqHz = bb.getInt(558).let { if (it in 35..140) it.coerceIn(40, 120) else 60 }
        val bassGainRaw = safeFloat(562, 0f).coerceIn(0f, 6f)
        val bassBoost = if (bassEnabled) (bassGainRaw * 230f).roundToInt().coerceIn(0, 820) else 0

        val clarityEnabled = bb.getInt(566) != 0
        val clarityGainRaw = safeFloat(574, 0f).coerceIn(0f, 4f)
        val vocalClarity = if (clarityEnabled) (clarityGainRaw * 320f).roundToInt().coerceIn(0, 760) else 0

        val surroundEnabled = bb.getInt(578) != 0 || bb.getInt(582) != 0
        val surroundWidthRaw = safeFloat(586, 0f).coerceIn(0f, 8f)
        val surroundDepthRaw = safeFloat(590, 0f).coerceIn(0f, 8f)
        val virt = if (surroundEnabled && surroundWidthRaw > 1.05f) {
            ((surroundWidthRaw - 1f) * 140f).roundToInt().coerceIn(0, 760)
        } else 0
        val depth = if (surroundEnabled && surroundDepthRaw > 1.05f) {
            ((surroundDepthRaw - 1f) * 125f).roundToInt().coerceIn(0, 720)
        } else 0

        val eqEnabled = bb.getInt(638) != 0
        val eq18Db = FloatArray(18) { 0f }
        if (eqEnabled) {
            for (i in 0 until 18) {
                val mult = safeFloat(642 + i * 4, 0f)
                if (mult in 0.12f..4.5f) {
                    eq18Db[i] = (20.0 * log10(mult.toDouble())).toFloat().coerceIn(-10f, 10f)
                }
            }
        }
        // 将 18 段 ViPER 频点（65Hz~20kHz）平滑映射至本应用 10 段 64-bit Biquad（31Hz~16kHz，单位 mB）
        val tenBandMb = if (eqEnabled) {
            listOf(
                (eq18Db[0] * 0.85f),
                (eq18Db[0] * 0.6f + eq18Db[1] * 0.4f),
                (eq18Db[2] * 0.65f + eq18Db[3] * 0.35f),
                (eq18Db[4] * 0.6f + eq18Db[5] * 0.4f),
                (eq18Db[6] * 0.6f + eq18Db[7] * 0.4f),
                (eq18Db[8] * 0.6f + eq18Db[9] * 0.4f),
                (eq18Db[10] * 0.6f + eq18Db[11] * 0.4f),
                (eq18Db[12] * 0.6f + eq18Db[13] * 0.4f),
                (eq18Db[14] * 0.6f + eq18Db[15] * 0.4f),
                (eq18Db[16] * 0.65f + eq18Db[17] * 0.35f)
            ).map { (it * 100f).roundToInt().coerceIn(-1000, 1000) }
        } else {
            List(10) { 0 }
        }

        val reverbEnabled = bb.getInt(718) != 0
        val reverbRoom = safeFloat(754, 0f).coerceIn(0f, 1f)
        val reverbWetRaw = safeFloat(766, 0f).coerceIn(0f, 1f)
        val reverbMode = when {
            !reverbEnabled || reverbWetRaw < 0.08f -> ReverbMode.NONE
            reverbRoom < 0.45f -> ReverbMode.SMALL_ROOM
            reverbRoom < 0.72f -> ReverbMode.MEDIUM_ROOM
            else -> ReverbMode.MEDIUM_HALL
        }
        val reverbWetMix = if (reverbMode == ReverbMode.NONE) 0 else (reverbWetRaw * 320f).roundToInt().coerceIn(80, 360)

        val outputMult = safeFloat(810, 1f)
        val preampDb = if (outputMult in 0.35f..2.2f) {
            (20.0 * log10(outputMult.toDouble())).toFloat().coerceIn(-4f, 3f)
        } else 0f

        return ParsedVpfProfile(
            bassEnabled = bassEnabled,
            bassCutoffHz = bassFreqHz,
            bassBoostStrength = bassBoost,
            vocalClarityStrength = vocalClarity,
            virtualizerStrength = virt,
            soundstageDepthStrength = depth,
            tenBandLevelsMb = tenBandMb,
            reverbMode = reverbMode,
            reverbWetMix = reverbWetMix,
            preampGainDb = preampDb
        )
    }
}
