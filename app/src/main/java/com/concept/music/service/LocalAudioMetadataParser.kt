package com.concept.music.service

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.concept.music.data.model.LocalAudioQualityTier
import com.concept.music.data.model.LocalMusicQueryEngine
import com.concept.music.data.model.stripKnownAudioFileExtension
import java.io.BufferedInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Locale

/**
 * 本地音频解析结果（零外部重型库依赖）：
 * 同时捕获真实容器/编码、精确采样率、位深、时长、码率、标签信息、内嵌封面字节与内嵌歌词文本。
 */
data class ParsedLocalAudioMetadata(
    val title: String = "",
    val artist: String = "",
    val artists: List<String> = emptyList(),
    val album: String = "",
    val year: String = "",
    val format: String = "MP3",
    val qualityTier: LocalAudioQualityTier = LocalAudioQualityTier.LOSSY,
    val sampleRateHz: Int = 0,
    val bitDepth: Int = 0,
    val bitrateKbps: Int = 0,
    val durationMs: Long = 0L,
    val embeddedLyric: String = "",
    val coverBytes: ByteArray? = null,
    val containerMetadataParsed: Boolean = false
)

/**
 * 零外部重型依赖的本地音频流式元数据解析引擎：
 * - 纯流式读取头部与元数据块，对大体积 FLAC/WAV/DSD 零整文件内存拷贝，防 OOM；
 * - 精准支持 FLAC (STREAMINFO + VorbisComment + Picture)、WAV (RIFF/WAVE fmt + data + LIST INFO + id3)、
 *   MP3 (ID3v2.2/2.3/2.4 含 UTF-8/UTF-16/GB18030 防乱码 + USLT/SYLT/TXXX/APIC + MPEG 帧头)、
 *   M4A/MP4 (区分 ALAC 无损与 AAC 有损 + ilst 标签/歌词/封面)、裸 AAC (ADTS)、OGG (Vorbis/Opus)；
 * - 在 Android 端自动结合 MediaMetadataRetriever 补齐非标封装的时长、码率与缺失字段。
 */
object LocalAudioMetadataParser {

    val SUPPORTED_AUDIO_EXTENSIONS = setOf(
        "flac", "wav", "mp3", "m4a", "aac", "ogg", "opus", "alac", "ape", "dsf", "dff", "wma"
    )

    val SUPPORTED_LYRIC_EXTENSIONS = setOf("lrc", "krc")

    private val LOSSLESS_FORMATS = setOf("FLAC", "WAV", "ALAC", "APE", "DSF", "DFF", "DSD")

    internal const val MAX_TEXT_METADATA_BYTES = 2 * 1024 * 1024
    internal const val MAX_COVER_BYTES = 12 * 1024 * 1024
    internal const val MAX_ID3_TAG_BYTES = 16 * 1024 * 1024
    internal const val MAX_MP4_CONTAINER_BYTES = 16 * 1024 * 1024
    private val LEADING_TRACK_NUMBER_REGEX = Regex("""^\d{1,3}\s*[.\-_、]\s+""")
    private val GB18030_CHARSET: Charset by lazy {
        runCatching { Charset.forName("GB18030") }
            .recoverCatching { Charset.forName("GBK") }
            .getOrDefault(Charsets.ISO_8859_1)
    }
    private val UTF8_STRICT_DECODER_TL: ThreadLocal<java.nio.charset.CharsetDecoder> = ThreadLocal.withInitial {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
    }

    fun isSupportedAudioFileName(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in SUPPORTED_AUDIO_EXTENSIONS
    }

    fun isSupportedLyricFileName(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in SUPPORTED_LYRIC_EXTENSIONS
    }

    /**
     * 严谨判定本地音频物理音质层级（主流播放器口径）：
     * - 无损格式且 (位深 >= 24-bit 或 采样率 > 48000 Hz) -> HI_RES
     * - 其他无损格式 -> LOSSLESS
     * - 其余 -> LOSSY
     */
    fun classifyQualityTier(
        format: String,
        sampleRateHz: Int,
        bitDepth: Int
    ): LocalAudioQualityTier {
        val fmt = format.uppercase(Locale.ROOT)
        if (fmt !in LOSSLESS_FORMATS) return LocalAudioQualityTier.LOSSY
        if (fmt == "DSD" || fmt == "DSF" || fmt == "DFF") return LocalAudioQualityTier.HI_RES
        return if (bitDepth >= 24 || sampleRateHz > 48_000) {
            LocalAudioQualityTier.HI_RES
        } else {
            LocalAudioQualityTier.LOSSLESS
        }
    }

    /**
     * 当音频内嵌标签缺失标题/歌手时，智能从文件名推断（例如 "周杰伦 - 晴天.flac"）。
     */
    fun parseTitleArtistFromFileName(fileName: String): Pair<String, String> {
        val base = stripKnownAudioFileExtension(fileName).trim()
        if (base.isBlank()) return "未知歌曲" to "未知歌手"
        // 清理前导序号如 "01. 晴天" / "01 - 晴天"
        val cleaned = base.replace(LEADING_TRACK_NUMBER_REGEX, "").trim().ifBlank { base }
        val sepIndex = cleaned.indexOf(" - ")
        if (sepIndex > 0 && sepIndex + 3 < cleaned.length) {
            val left = cleaned.substring(0, sepIndex).trim()
            val right = cleaned.substring(sepIndex + 3).trim()
            if (left.isNotBlank() && right.isNotBlank()) {
                return right to left
            }
        }
        return cleaned to "未知歌手"
    }

    /**
     * 自动探测字节数组字符编码并解码（支持 UTF-8 BOM / 合法 UTF-8 / UTF-16LE / UTF-16BE / GB18030），
     * 避免中文 LRC 歌词或旧版 ID3 标签出现乱码。
     */
    fun decodeSmartTextBytes(bytes: ByteArray): String = decodeSmartTextBytes(bytes, 0, bytes.size)

    internal fun decodeSmartTextBytes(bytes: ByteArray, offset: Int, length: Int): String {
        if (length <= 0 || offset < 0 || offset >= bytes.size) return ""
        val len = kotlin.math.min(length, bytes.size - offset)
        if (len >= 3 &&
            bytes[offset] == 0xEF.toByte() &&
            bytes[offset + 1] == 0xBB.toByte() &&
            bytes[offset + 2] == 0xBF.toByte()
        ) {
            return String(bytes, offset + 3, len - 3, Charsets.UTF_8)
        }
        if (len >= 2 && bytes[offset] == 0xFF.toByte() && bytes[offset + 1] == 0xFE.toByte()) {
            return String(bytes, offset + 2, len - 2, Charsets.UTF_16LE)
        }
        if (len >= 2 && bytes[offset] == 0xFE.toByte() && bytes[offset + 1] == 0xFF.toByte()) {
            return String(bytes, offset + 2, len - 2, Charsets.UTF_16BE)
        }
        // 纯 ASCII 快路径：所有字节高位为 0 时零 CharsetDecoder 分配直出
        var allAscii = true
        val end = offset + len
        var i = offset
        while (i < end) {
            if (bytes[i] < 0) {
                allAscii = false
                break
            }
            i++
        }
        if (allAscii) {
            return String(bytes, offset, len, Charsets.ISO_8859_1)
        }
        // 严格 UTF-8 校验：任何非法 UTF-8 字节序列立即回退预缓存的 GB18030
        val utf8Decoded = runCatching {
            val decoder = UTF8_STRICT_DECODER_TL.get()!!
            decoder.reset()
            decoder.decode(ByteBuffer.wrap(bytes, offset, len)).toString()
        }.getOrNull()
        if (utf8Decoded != null) return utf8Decoded

        return String(bytes, offset, len, GB18030_CHARSET)
    }

    /**
     * Android 端完整入口：先执行高精度二进制流解析，再对缺失字段用 MediaMetadataRetriever 补全。
     */
    fun parseFromContentUri(
        context: Context,
        uri: Uri,
        fileName: String,
        fileSizeBytes: Long
    ): ParsedLocalAudioMetadata {
        val streamParsed = runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
                parseFromStream(input, fileName, fileSizeBytes)
            }
        }.getOrNull() ?: defaultMetadataForFileName(fileName, fileSizeBytes)

        // 当纯流式容器解析器已完整解析该格式且基础元数据齐全时，不再仅为“无内嵌封面”触发高开销 MediaMetadataRetriever IPC
        val coreMetaComplete = streamParsed.durationMs > 0L &&
            streamParsed.title.isNotBlank() &&
            streamParsed.artist.isNotBlank() &&
            streamParsed.artist != "未知歌手" &&
            streamParsed.bitrateKbps > 0
        val needMmrFallback = !coreMetaComplete || (!streamParsed.containerMetadataParsed && streamParsed.coverBytes == null)

        if (!needMmrFallback) {
            return finalizeMetadata(streamParsed, fileName, fileSizeBytes)
        }

        val mmr = MediaMetadataRetriever()
        return try {
            mmr.setDataSource(context, uri)
            val mmrTitle = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).orEmpty().trim()
            val mmrArtist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).orEmpty().trim()
            val mmrAlbumArtist = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST).orEmpty().trim()
            val mmrAlbum = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM).orEmpty().trim()
            val mmrYear = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR).orEmpty().trim()
            val mmrDuration = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val mmrBitrateBps = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull() ?: 0L
            val mmrSampleRate = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE)?.toIntOrNull() ?: 0
            } else 0
            val mmrBitDepth = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE)?.toIntOrNull() ?: 0
            } else 0
            val mmrCover = if (streamParsed.coverBytes == null) {
                runCatching { mmr.embeddedPicture?.takeIf { it.size <= MAX_COVER_BYTES } }.getOrNull()
            } else null

            val merged = streamParsed.copy(
                title = streamParsed.title.ifBlank { mmrTitle },
                artist = streamParsed.artist.takeIf { it.isNotBlank() && it != "未知歌手" }
                    ?: mmrArtist.ifBlank { mmrAlbumArtist },
                album = streamParsed.album.ifBlank { mmrAlbum },
                year = streamParsed.year.ifBlank { mmrYear },
                durationMs = if (streamParsed.durationMs > 0L) streamParsed.durationMs else mmrDuration,
                bitrateKbps = if (streamParsed.bitrateKbps > 0) streamParsed.bitrateKbps else (mmrBitrateBps / 1000L).toInt(),
                sampleRateHz = if (streamParsed.sampleRateHz > 0) streamParsed.sampleRateHz else mmrSampleRate,
                bitDepth = if (streamParsed.bitDepth > 0) streamParsed.bitDepth else mmrBitDepth,
                coverBytes = streamParsed.coverBytes ?: mmrCover
            )
            finalizeMetadata(merged, fileName, fileSizeBytes)
        } catch (_: Throwable) {
            finalizeMetadata(streamParsed, fileName, fileSizeBytes)
        } finally {
            runCatching { mmr.release() }
        }
    }

    /**
     * 纯 JVM 流式入口：依据文件魔数与扩展名路由至对应无依赖解析器（供线上与 JVM 单元测试共用）。
     */
    fun parseFromStream(
        rawStream: InputStream,
        fileName: String,
        fileSizeBytes: Long = 0L
    ): ParsedLocalAudioMetadata {
        val stream = if (rawStream.markSupported()) rawStream else BufferedInputStream(rawStream, 64 * 1024)
        stream.mark(32)
        val probe = ByteArray(16)
        val probeRead = readUpTo(stream, probe, 0, probe.size)
        stream.reset()

        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val parsed = when {
            probeRead >= 4 && matchAscii(probe, 0, "fLaC") -> parseFlacStream(stream, fileSizeBytes)
            probeRead >= 12 && matchAscii(probe, 0, "RIFF") && matchAscii(probe, 8, "WAVE") -> parseWavStream(stream, fileSizeBytes)
            probeRead >= 8 && matchAscii(probe, 4, "ftyp") -> parseMp4Stream(stream, fileSizeBytes, ext)
            probeRead >= 4 && matchAscii(probe, 0, "OggS") -> parseOggStream(stream, fileSizeBytes)
            probeRead >= 3 && matchAscii(probe, 0, "ID3") -> {
                val fallbackFmt = when (ext) {
                    "flac" -> "FLAC"
                    "aac" -> "AAC"
                    else -> "MP3"
                }
                // 跳过/解析前置 ID3v2 后，若紧随 "fLaC" 将自动转入 FLAC 完整解析（修复带 ID3v2 头的 .flac 误判为 MP3）
                parseMp3Stream(stream, fileSizeBytes, fallbackFormat = fallbackFmt)
            }
            probeRead >= 4 && matchAscii(probe, 0, "MAC ") -> defaultMetadataForFileName(fileName, fileSizeBytes, format = "APE")
            probeRead >= 4 && (matchAscii(probe, 0, "DSD ") || matchAscii(probe, 0, "FRM8")) ->
                defaultMetadataForFileName(fileName, fileSizeBytes, format = "DSD")
            ext == "aac" -> parseAdtsAacStream(stream, fileSizeBytes)
            ext == "mp3" -> parseMp3Stream(stream, fileSizeBytes, fallbackFormat = "MP3")
            ext == "flac" -> parseFlacStream(stream, fileSizeBytes)
            ext == "wav" -> parseWavStream(stream, fileSizeBytes)
            ext == "m4a" || ext == "alac" -> parseMp4Stream(stream, fileSizeBytes, ext)
            ext == "ogg" || ext == "opus" -> parseOggStream(stream, fileSizeBytes)
            else -> defaultMetadataForFileName(fileName, fileSizeBytes)
        }
        return finalizeMetadata(parsed, fileName, fileSizeBytes)
    }

    private fun defaultMetadataForFileName(
        fileName: String,
        fileSizeBytes: Long,
        format: String? = null
    ): ParsedLocalAudioMetadata {
        val ext = fileName.substringAfterLast('.', "").uppercase(Locale.ROOT)
        val resolvedFmt = format ?: when (ext) {
            "M4A" -> "AAC"
            "DSF", "DFF" -> "DSD"
            "" -> "MP3"
            else -> ext
        }
        val (inferredTitle, inferredArtist) = parseTitleArtistFromFileName(fileName)
        return ParsedLocalAudioMetadata(
            title = inferredTitle,
            artist = inferredArtist,
            artists = LocalMusicQueryEngine.splitArtistNames(inferredArtist),
            format = resolvedFmt,
            qualityTier = classifyQualityTier(resolvedFmt, 0, 0)
        )
    }

    private fun finalizeMetadata(
        raw: ParsedLocalAudioMetadata,
        fileName: String,
        fileSizeBytes: Long
    ): ParsedLocalAudioMetadata {
        val trimmedTitle = raw.title.trim()
        val trimmedArtist = raw.artist.trim()
        val cleanTitle: String
        val cleanArtist: String
        if (trimmedTitle.isNotEmpty() && trimmedArtist.isNotEmpty()) {
            cleanTitle = trimmedTitle
            cleanArtist = trimmedArtist
        } else {
            val (fallbackTitle, fallbackArtist) = parseTitleArtistFromFileName(fileName)
            cleanTitle = trimmedTitle.ifEmpty { fallbackTitle }
            cleanArtist = trimmedArtist.ifEmpty { fallbackArtist }
        }
        val splitArtists = raw.artists.ifEmpty { LocalMusicQueryEngine.splitArtistNames(cleanArtist) }
        val computedBitrate = when {
            raw.bitrateKbps > 0 -> raw.bitrateKbps
            raw.durationMs > 1000L && fileSizeBytes > 0L ->
                ((fileSizeBytes * 8L) / raw.durationMs).toInt().coerceIn(32, 25_000)
            else -> 0
        }
        val fmt = raw.format.uppercase(Locale.ROOT).ifBlank { "MP3" }
        val tier = classifyQualityTier(fmt, raw.sampleRateHz, raw.bitDepth)
        return raw.copy(
            title = cleanTitle,
            artist = cleanArtist,
            artists = splitArtists,
            album = raw.album.trim(),
            year = raw.year.trim().take(10),
            format = fmt,
            qualityTier = tier,
            bitrateKbps = computedBitrate,
            embeddedLyric = raw.embeddedLyric.trim()
        )
    }

}
