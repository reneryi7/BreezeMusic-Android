package com.concept.music.util

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import okhttp3.ResponseBody
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.abs

/**
 * 文件系统边界、流式上限与图像防解压炸弹解码守卫模块：
 * - 导出路径防 `..` 与软链接穿越、拦截应用沙盒及系统敏感目录；
 * - 受上限保护的 `InputStream` / `ResponseBody` 读取防无限 Chunked OOM；
 * - PNG / GIF / WebP / BMP / JPEG 字节头尺寸预检与 2 幂次安全降采样位图解码。
 */
internal object FileAndImageSecurityGuards {

    private val FORBIDDEN_EXPORT_PATH_PREFIXES = listOf(
        "/data",
        "/proc",
        "/sys",
        "/dev",
        "/system",
        "/vendor",
        "/product",
        "/apex",
        "/etc",
        "/sbin",
        "/root",
        "/mnt/runtime",
        "/mnt/asec",
        "/mnt/obb",
        "/mnt/user",
        "/storage/emulated/0/android/data",
        "/storage/emulated/0/android/obb",
        "/storage/emulated/0/android/sandbox",
        "/sdcard/android/data",
        "/sdcard/android/obb",
        "/sdcard/android/sandbox"
    )

    private val EXTERNAL_APP_SANDBOX_PATH_REGEX = Regex(
        """^/(?:storage/[^/]+|sdcard|mnt/sdcard)/android/(?:data|obb|sandbox)(?:/|$)""",
        RegexOption.IGNORE_CASE
    )
    private val STAGING_TOKEN_CLEAN_REGEX = Regex("""[^a-zA-Z0-9._-]""")
    private val MULTI_SLASH_REGEX = Regex("/+")

    fun sanitizeStagingToken(raw: String, fallback: String = "task"): String {
        val cleaned = raw.trim()
            .replace(STAGING_TOKEN_CLEAN_REGEX, "_")
            .replace("..", "_")
            .trim('.', '_')
            .take(72)
        return cleaned.ifBlank { fallback }
    }

    fun sanitizeSafeExportDirectoryPath(
        rawPath: String?,
        defaultPath: String,
        appDataDirPath: String? = null
    ): String {
        val raw = rawPath?.trim().orEmpty()
        if (raw.isEmpty()) return defaultPath
        if (raw.any { it == '\u0000' || it.code < 0x20 }) return defaultPath

        val normalizedSlashes = raw.replace('\\', '/').replace(MULTI_SLASH_REGEX, "/").trimEnd('/')
        if (normalizedSlashes.isEmpty() || !normalizedSlashes.startsWith('/')) {
            return defaultPath
        }

        val segments = normalizedSlashes.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty() || segments.any { it == "." || it == ".." }) {
            return defaultPath
        }

        val reconstructed = "/" + segments.joinToString("/")
        val lowerPath = reconstructed.lowercase(Locale.ROOT)

        if (FORBIDDEN_EXPORT_PATH_PREFIXES.any { prefix ->
                lowerPath == prefix || lowerPath.startsWith("$prefix/")
            } || EXTERNAL_APP_SANDBOX_PATH_REGEX.containsMatchIn(lowerPath)
        ) {
            return defaultPath
        }

        if (!appDataDirPath.isNullOrBlank()) {
            val cleanAppData = appDataDirPath.replace('\\', '/').trimEnd('/').lowercase(Locale.ROOT)
            if (cleanAppData.isNotEmpty() && (lowerPath == cleanAppData || lowerPath.startsWith("$cleanAppData/"))) {
                return defaultPath
            }
        }

        val canonical = runCatching { File(reconstructed).canonicalPath.replace('\\', '/') }.getOrNull()
        if (canonical != null && canonical.startsWith('/')) {
            val lowerCanonical = canonical.lowercase(Locale.ROOT)
            if (FORBIDDEN_EXPORT_PATH_PREFIXES.any { prefix ->
                    lowerCanonical == prefix || lowerCanonical.startsWith("$prefix/")
                } || EXTERNAL_APP_SANDBOX_PATH_REGEX.containsMatchIn(lowerCanonical)
            ) {
                return defaultPath
            }
        }

        return reconstructed
    }

    fun resolveSafeChildFile(parentDir: File, rawFileName: String): File {
        val cleanedChars = buildString(rawFileName.length) {
            for (ch in rawFileName) {
                if (ch == '/' || ch == '\\' || ch == '\u0000' || ch.code < 0x20 ||
                    ch == ':' || ch == '*' || ch == '?' || ch == '"' || ch == '<' || ch == '>' || ch == '|'
                ) {
                    append('_')
                } else {
                    append(ch)
                }
            }
        }
        val wsTrimmed = cleanedChars.trim()
        val safeLeafName = when {
            wsTrimmed.isEmpty() -> "BreezeMusic_${System.currentTimeMillis()}"
            wsTrimmed.all { it == '.' || it.isWhitespace() } -> "_track_"
            else -> wsTrimmed.trimEnd { it == '.' || it.isWhitespace() }
                .ifBlank { "BreezeMusic_${System.currentTimeMillis()}" }
        }
        val candidate = File(parentDir, safeLeafName)
        val parentCanonical = runCatching { parentDir.canonicalFile }.getOrElse { parentDir.absoluteFile }
        val candidateCanonical = runCatching { candidate.canonicalFile }.getOrElse { candidate.absoluteFile }
        val parentPrefix = parentCanonical.path.trimEnd(File.separatorChar) + File.separator
        if (!candidateCanonical.path.startsWith(parentPrefix)) {
            throw SecurityException("Blocked path traversal outside target directory: $rawFileName")
        }
        return candidate
    }

    @Throws(IOException::class)
    fun readBoundedBytes(
        input: InputStream,
        maxBytes: Int,
        declaredContentLength: Long = -1L
    ): ByteArray {
        require(maxBytes > 0) { "maxBytes must be positive" }
        if (declaredContentLength > maxBytes.toLong()) {
            throw IOException("Response content-length ($declaredContentLength) exceeds limit ($maxBytes)")
        }
        val initialCap = when {
            declaredContentLength in 1L..maxBytes.toLong() -> declaredContentLength.toInt().coerceAtMost(64 * 1024)
            else -> 8 * 1024
        }
        val out = ByteArrayOutputStream(initialCap)
        val buffer = ByteArray(8 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read == -1) break
            if (read == 0) continue
            total += read
            if (total > maxBytes.toLong()) {
                throw IOException("Stream payload exceeded maximum allowed size ($maxBytes bytes)")
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    @Throws(IOException::class)
    fun readBoundedBytes(body: ResponseBody?, maxBytes: Int): ByteArray {
        if (body == null) return ByteArray(0)
        val contentLength = body.contentLength()
        return body.byteStream().use { stream ->
            readBoundedBytes(stream, maxBytes = maxBytes, declaredContentLength = contentLength)
        }
    }

    @Throws(IOException::class)
    fun readBoundedUtf8(body: ResponseBody?, maxBytes: Int): String {
        val bytes = readBoundedBytes(body, maxBytes)
        return if (bytes.isEmpty()) "" else String(bytes, Charsets.UTF_8)
    }

    fun peekImageDimensions(bytes: ByteArray): Pair<Int, Int>? {
        if (bytes.size < 10) return null
        // 1. PNG
        if (bytes.size >= 24 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte()
        ) {
            val w = ByteBuffer.wrap(bytes, 16, 4).order(ByteOrder.BIG_ENDIAN).int
            val h = ByteBuffer.wrap(bytes, 20, 4).order(ByteOrder.BIG_ENDIAN).int
            if (w > 0 && h > 0) return w to h
            return null
        }

        // 2. GIF87a / GIF89a
        if (bytes[0] == 'G'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte()
        ) {
            val w = (bytes[6].toInt() and 0xFF) or ((bytes[7].toInt() and 0xFF) shl 8)
            val h = (bytes[8].toInt() and 0xFF) or ((bytes[9].toInt() and 0xFF) shl 8)
            if (w > 0 && h > 0) return w to h
            return null
        }

        // 3. WebP
        if (bytes.size >= 30 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() &&
            bytes[11] == 'P'.code.toByte()
        ) {
            val chunkTag = String(bytes, 12, 4, Charsets.US_ASCII)
            when (chunkTag) {
                "VP8X" -> {
                    val w = 1 + ((bytes[24].toInt() and 0xFF) or ((bytes[25].toInt() and 0xFF) shl 8) or ((bytes[26].toInt() and 0xFF) shl 16))
                    val h = 1 + ((bytes[27].toInt() and 0xFF) or ((bytes[28].toInt() and 0xFF) shl 8) or ((bytes[29].toInt() and 0xFF) shl 16))
                    if (w > 0 && h > 0) return w to h
                }
                "VP8L" -> {
                    val b0 = bytes[21].toInt() and 0xFF
                    val b1 = bytes[22].toInt() and 0xFF
                    val b2 = bytes[23].toInt() and 0xFF
                    val b3 = bytes[24].toInt() and 0xFF
                    val w = 1 + (b0 or ((b1 and 0x3F) shl 8))
                    val h = 1 + (((b1 and 0xC0) shr 6) or (b2 shl 2) or ((b3 and 0x0F) shl 10))
                    if (w > 0 && h > 0) return w to h
                }
                "VP8 " -> {
                    val isKeyFrame = (bytes[20].toInt() and 0x01) == 0
                    val hasStartCode = (bytes[23].toInt() and 0xFF) == 0x9D &&
                        (bytes[24].toInt() and 0xFF) == 0x01 &&
                        (bytes[25].toInt() and 0xFF) == 0x2A
                    if (isKeyFrame && hasStartCode) {
                        val w = ((bytes[26].toInt() and 0xFF) or ((bytes[27].toInt() and 0xFF) shl 8)) and 0x3FFF
                        val h = ((bytes[28].toInt() and 0xFF) or ((bytes[29].toInt() and 0xFF) shl 8)) and 0x3FFF
                        if (w > 0 && h > 0) return w to h
                    }
                }
            }
        }

        // 4. BMP
        if (bytes.size >= 26 &&
            bytes[0] == 'B'.code.toByte() &&
            bytes[1] == 'M'.code.toByte()
        ) {
            val dibSize = ByteBuffer.wrap(bytes, 14, 4).order(ByteOrder.LITTLE_ENDIAN).int
            if (dibSize == 12) {
                val w = (bytes[18].toInt() and 0xFF) or ((bytes[19].toInt() and 0xFF) shl 8)
                val h = (bytes[20].toInt() and 0xFF) or ((bytes[21].toInt() and 0xFF) shl 8)
                if (w > 0 && h > 0) return w to h
            } else if (dibSize >= 40) {
                val rawW = ByteBuffer.wrap(bytes, 18, 4).order(ByteOrder.LITTLE_ENDIAN).int
                val rawH = ByteBuffer.wrap(bytes, 22, 4).order(ByteOrder.LITTLE_ENDIAN).int
                val absH = abs(rawH.toLong()).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                if (rawW > 0 && absH > 0) return rawW to absH
            }
            return null
        }

        // 5. JPEG
        if ((bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xFF) == 0xD8) {
            var pos = 2
            while (pos + 8 < bytes.size) {
                if ((bytes[pos].toInt() and 0xFF) != 0xFF) {
                    pos++
                    continue
                }
                while (pos < bytes.size && (bytes[pos].toInt() and 0xFF) == 0xFF) {
                    pos++
                }
                if (pos >= bytes.size) break
                val marker = bytes[pos].toInt() and 0xFF
                pos++
                if (marker == 0xD9 || marker == 0xDA) break
                if (marker == 0x01 || marker in 0xD0..0xD8) continue
                if (pos + 2 > bytes.size) break
                val segLen = ((bytes[pos].toInt() and 0xFF) shl 8) or (bytes[pos + 1].toInt() and 0xFF)
                if (segLen < 2 || pos + segLen > bytes.size) break
                if (marker in 0xC0..0xCF && marker != 0xC4 && marker != 0xC8 && marker != 0xCC) {
                    if (pos + 7 <= bytes.size) {
                        val h = ((bytes[pos + 3].toInt() and 0xFF) shl 8) or (bytes[pos + 4].toInt() and 0xFF)
                        val w = ((bytes[pos + 5].toInt() and 0xFF) shl 8) or (bytes[pos + 6].toInt() and 0xFF)
                        if (w > 0 && h > 0) return w to h
                    }
                    break
                }
                pos += segLen
            }
        }
        return null
    }

    private fun decodeImageBoundsViaBitmapFactory(bytes: ByteArray): Pair<Int, Int>? {
        return runCatching {
            val boundsOpts = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
            if (boundsOpts.outWidth > 0 && boundsOpts.outHeight > 0) {
                boundsOpts.outWidth to boundsOpts.outHeight
            } else {
                null
            }
        }.getOrNull()
    }

    fun isSafeImagePayload(
        bytes: ByteArray,
        maxBytes: Int = SecurityGuards.MAX_COVER_IMAGE_BYTES,
        maxDimensionPx: Int = SecurityGuards.MAX_IMAGE_DIMENSION_PX,
        maxTotalPixels: Long = SecurityGuards.MAX_IMAGE_TOTAL_PIXELS
    ): Boolean {
        if (maxBytes <= 0 || maxDimensionPx <= 0 || maxTotalPixels <= 0L) return false
        if (bytes.isEmpty() || bytes.size > maxBytes) return false
        // Fail-Closed：快速头解析器无法识别格式（如 HEIF/AVIF/畸形或未知二进制）时，
        // 回退至 BitmapFactory.inJustDecodeBounds 验证尺寸；仍无法解析出正维度时严格返回 false。
        val dims = peekImageDimensions(bytes) ?: decodeImageBoundsViaBitmapFactory(bytes) ?: return false
        val (w, h) = dims
        if (w <= 0 || h <= 0) return false
        if (w > maxDimensionPx || h > maxDimensionPx) return false
        val totalPixels = w.toLong() * h.toLong()
        return totalPixels <= maxTotalPixels
    }

    fun decodeBoundedBitmap(
        bytes: ByteArray,
        maxBytes: Int = SecurityGuards.MAX_COVER_IMAGE_BYTES,
        targetMaxDimensionPx: Int = 2048,
        hardMaxDimensionPx: Int = SecurityGuards.MAX_IMAGE_DIMENSION_PX,
        hardMaxTotalPixels: Long = SecurityGuards.MAX_IMAGE_TOTAL_PIXELS
    ): Bitmap? {
        if (maxBytes <= 0 || bytes.isEmpty() || bytes.size > maxBytes) return null
        val safeTargetMaxDimensionPx = targetMaxDimensionPx.coerceAtLeast(1)
        val safeHardMaxDimensionPx = hardMaxDimensionPx.coerceAtLeast(1)
        val safeHardMaxTotalPixels = hardMaxTotalPixels.coerceAtLeast(1L)
        val hardMaxEdge = safeHardMaxDimensionPx.toLong() * 2L
        val headerDims = peekImageDimensions(bytes)
        if (headerDims != null) {
            val (hw, hh) = headerDims
            if (hw <= 0 || hh <= 0 || hw.toLong() > hardMaxEdge || hh.toLong() > hardMaxEdge) {
                return null
            }
        }

        val factoryDims = decodeImageBoundsViaBitmapFactory(bytes)
        val width = factoryDims?.first ?: headerDims?.first ?: 0
        val height = factoryDims?.second ?: headerDims?.second ?: 0
        if (width <= 0 || height <= 0) return null
        if (width.toLong() > hardMaxEdge || height.toLong() > hardMaxEdge) return null

        var sampleSize = 1
        while (sampleSize > 0 && sampleSize < (1 shl 30) && (
                (width / sampleSize) > safeTargetMaxDimensionPx ||
                (height / sampleSize) > safeTargetMaxDimensionPx ||
                ((width.toLong() / sampleSize) * (height.toLong() / sampleSize)) > safeHardMaxTotalPixels
            )
        ) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inJustDecodeBounds = false
            inSampleSize = sampleSize.coerceAtLeast(1)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return runCatching {
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
        }.getOrNull()
    }
}
