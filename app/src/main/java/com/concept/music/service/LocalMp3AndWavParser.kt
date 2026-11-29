package com.concept.music.service

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.concept.music.data.model.LocalAudioQualityTier
import com.concept.music.data.model.LocalMusicQueryEngine
import com.concept.music.data.model.stripKnownAudioFileExtension
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.Base64
import java.util.Locale
import kotlin.math.min

// =========================================================================
// 2. WAV 流式解析器（RIFF/WAVE + fmt + data + LIST INFO + id3 ）
// =========================================================================

internal fun LocalAudioMetadataParser.parseWavStream(stream: InputStream, fileSizeBytes: Long): ParsedLocalAudioMetadata {
    val riffHeader = ByteArray(12)
    if (readUpTo(stream, riffHeader, 0, 12) < 12 ||
        !matchAscii(riffHeader, 0, "RIFF") ||
        !matchAscii(riffHeader, 8, "WAVE")
    ) {
        return ParsedLocalAudioMetadata(format = "WAV")
    }

    var sampleRate = 0
    var bitDepth = 0
    var channels = 0
    var byteRate = 0L
    var dataSize = 0L
    var title = ""
    var artist = ""
    var album = ""
    var year = ""
    var lyric = ""
    var coverBytes: ByteArray? = null

    val chunkHeader = ByteArray(8)
    var guard = 0
    while (guard++ < 128) {
        if (readUpTo(stream, chunkHeader, 0, 8) < 8) break
        val chunkId = String(chunkHeader, 0, 4, Charsets.ISO_8859_1)
        val chunkSize = readUInt32LE(chunkHeader, 4)
        val paddedSkip = chunkSize + (chunkSize and 1L)

        when (chunkId) {
            "fmt " -> {
                if (chunkSize in 16L..4096L) {
                    val fmt = readExactBytes(stream, chunkSize.toInt()) ?: break
                    val audioFormat = readUInt16LE(fmt, 0)
                    channels = readUInt16LE(fmt, 2)
                    sampleRate = readUInt32LE(fmt, 4).toInt()
                    byteRate = readUInt32LE(fmt, 8)
                    bitDepth = readUInt16LE(fmt, 14)
                    if (audioFormat == 0xFFFE && fmt.size >= 22) {
                        val validBits = readUInt16LE(fmt, 18)
                        if (validBits > 0) bitDepth = validBits
                    }
                    if ((chunkSize and 1L) == 1L) skipFully(stream, 1L)
                } else {
                    skipFully(stream, paddedSkip)
                }
            }
            "data" -> {
                dataSize = chunkSize
                skipFully(stream, paddedSkip)
            }
            "LIST" -> {
                if (chunkSize in 4L..MAX_TEXT_METADATA_BYTES.toLong()) {
                    val listBytes = readExactBytes(stream, chunkSize.toInt()) ?: break
                    if ((chunkSize and 1L) == 1L) skipFully(stream, 1L)
                    if (listBytes.size >= 4 && matchAscii(listBytes, 0, "INFO")) {
                        var pos = 4
                        while (pos + 8 <= listBytes.size) {
                            val subId = String(listBytes, pos, 4, Charsets.ISO_8859_1)
                            val subSize = readUInt32LE(listBytes, pos + 4).toInt()
                            pos += 8
                            if (subSize < 0 || pos + subSize > listBytes.size) break
                            val rawVal = listBytes.copyOfRange(pos, pos + subSize)
                            val cleanEnd = rawVal.indexOfFirst { it == 0.toByte() }.let { if (it < 0) rawVal.size else it }
                            val text = decodeSmartTextBytes(rawVal.copyOf(cleanEnd)).trim()
                            when (subId) {
                                "INAM" -> if (title.isBlank()) title = text
                                "IART" -> if (artist.isBlank()) artist = text
                                "IPRD" -> if (album.isBlank()) album = text
                                "ICRD" -> if (year.isBlank()) year = text
                            }
                            pos += subSize + (subSize and 1)
                        }
                    }
                } else {
                    skipFully(stream, paddedSkip)
                }
            }
            "id3 ", "ID3 " -> {
                if (chunkSize in 10L..MAX_ID3_TAG_BYTES.toLong()) {
                    val id3Bytes = readExactBytes(stream, chunkSize.toInt()) ?: break
                    if ((chunkSize and 1L) == 1L) skipFully(stream, 1L)
                    val parsedId3 = parseId3v2TagBytes(id3Bytes)
                    if (parsedId3.title.isNotBlank()) title = parsedId3.title
                    if (parsedId3.artist.isNotBlank()) artist = parsedId3.artist
                    if (parsedId3.album.isNotBlank()) album = parsedId3.album
                    if (parsedId3.year.isNotBlank()) year = parsedId3.year
                    if (parsedId3.lyric.isNotBlank()) lyric = parsedId3.lyric
                    if (parsedId3.coverBytes != null) coverBytes = parsedId3.coverBytes
                } else {
                    skipFully(stream, paddedSkip)
                }
            }
            else -> {
                if (paddedSkip > 0L) skipFully(stream, paddedSkip) else break
            }
        }
    }

    val durationMs = when {
        byteRate > 0L && dataSize > 0L -> (dataSize * 1000L) / byteRate
        sampleRate > 0 && channels > 0 && bitDepth > 0 && dataSize > 0L ->
            (dataSize * 8000L) / (sampleRate.toLong() * channels * bitDepth)
        else -> 0L
    }
    val bitrateKbps = when {
        byteRate > 0L -> ((byteRate * 8L) / 1000L).toInt()
        sampleRate > 0 && channels > 0 && bitDepth > 0 -> (sampleRate.toLong() * channels * bitDepth / 1000L).toInt()
        else -> 0
    }

    return ParsedLocalAudioMetadata(
        title = title,
        artist = artist,
        album = album,
        year = year,
        format = "WAV",
        sampleRateHz = sampleRate,
        bitDepth = bitDepth,
        bitrateKbps = bitrateKbps,
        durationMs = durationMs,
        embeddedLyric = lyric,
        coverBytes = coverBytes
    )
}

// =========================================================================
// 3. MP3 + ID3v2.2 / v2.3 / v2.4 + MPEG 帧头解析器
// =========================================================================

internal data class Id3Parsed(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val year: String = "",
    val lyric: String = "",
    val coverBytes: ByteArray? = null
)

internal fun LocalAudioMetadataParser.parseMp3Stream(
    stream: InputStream,
    fileSizeBytes: Long,
    fallbackFormat: String
): ParsedLocalAudioMetadata {
    val peek = ByteArray(10)
    stream.mark(16)
    val n = readUpTo(stream, peek, 0, 10)
    var id3 = Id3Parsed()
    var audioStartOffset = 0L

    if (n == 10 && matchAscii(peek, 0, "ID3")) {
        val tagSize = decodeSynchsafe32(peek, 6)
        val totalTagBytes = 10 + tagSize
        if (tagSize in 1..MAX_ID3_TAG_BYTES) {
            val body = readExactBytes(stream, tagSize)
            if (body != null) {
                val fullTag = ByteArray(10 + body.size)
                System.arraycopy(peek, 0, fullTag, 0, 10)
                System.arraycopy(body, 0, fullTag, 10, body.size)
                id3 = parseId3v2TagBytes(fullTag)
            }
            audioStartOffset = totalTagBytes.toLong()
        } else {
            skipFully(stream, tagSize.toLong().coerceAtLeast(0L))
            audioStartOffset = totalTagBytes.toLong()
        }
    } else {
        stream.reset()
    }

    // 扫描前 64KB 寻找首个有效 MPEG 帧头提取采样率与码率
    val scanBuf = ByteArray(64 * 1024)
    val scanned = readUpTo(stream, scanBuf, 0, scanBuf.size)
    val mpeg = parseFirstMpegFrame(scanBuf, scanned, (fileSizeBytes - audioStartOffset).coerceAtLeast(0L))

    return ParsedLocalAudioMetadata(
        title = id3.title,
        artist = id3.artist,
        album = id3.album,
        year = id3.year,
        format = fallbackFormat,
        sampleRateHz = mpeg.sampleRateHz,
        bitDepth = 0,
        bitrateKbps = mpeg.bitrateKbps,
        durationMs = mpeg.durationMs,
        embeddedLyric = id3.lyric,
        coverBytes = id3.coverBytes
    )
}

internal fun LocalAudioMetadataParser.parseId3v2TagBytes(tagBytes: ByteArray): Id3Parsed {
    if (tagBytes.size < 10 || !matchAscii(tagBytes, 0, "ID3")) return Id3Parsed()
    val major = tagBytes[3].toInt() and 0xFF
    val flags = tagBytes[5].toInt() and 0xFF
    val unsync = (flags and 0x80) != 0
    val hasExtendedHeader = (flags and 0x40) != 0
    val declaredTagSize = decodeSynchsafe32(tagBytes, 6)
    val endLimit = min(tagBytes.size, 10 + declaredTagSize)

    val bodyBytes = if (unsync && major < 4) {
        removeUnsynchronization(tagBytes, 10, endLimit)
    } else {
        tagBytes.copyOfRange(10, endLimit)
    }

    var pos = 0
    if (hasExtendedHeader && bodyBytes.size >= 4) {
        val extSize = if (major >= 4) decodeSynchsafe32(bodyBytes, 0) else readInt32BE(bodyBytes, 0) + 4
        if (extSize in 4..bodyBytes.size) pos += extSize
    }

    var title = ""
    var artist = ""
    var albumArtist = ""
    var album = ""
    var year = ""
    var lyric = ""
    var coverBytes: ByteArray? = null
    var coverIsFront = false

    if (major == 2) {
        // ID3v2.2: 3B frameId + 3B size
        while (pos + 6 <= bodyBytes.size) {
            if (bodyBytes[pos] == 0.toByte()) break
            val fid = String(bodyBytes, pos, 3, Charsets.ISO_8859_1)
            val fsize = ((bodyBytes[pos + 3].toInt() and 0xFF) shl 16) or
                ((bodyBytes[pos + 4].toInt() and 0xFF) shl 8) or
                (bodyBytes[pos + 5].toInt() and 0xFF)
            pos += 6
            if (fsize <= 0 || pos + fsize > bodyBytes.size) break
            val payload = bodyBytes.copyOfRange(pos, pos + fsize)
            pos += fsize
            when (fid) {
                "TT2" -> if (title.isBlank()) title = decodeId3TextFrame(payload)
                "TP1" -> if (artist.isBlank()) artist = decodeId3TextFrame(payload, joinMulti = true)
                "TP2" -> if (albumArtist.isBlank()) albumArtist = decodeId3TextFrame(payload, joinMulti = true)
                "TAL" -> if (album.isBlank()) album = decodeId3TextFrame(payload)
                "TYE" -> if (year.isBlank()) year = decodeId3TextFrame(payload)
                "ULT" -> {
                    val text = decodeId3UsltFrame(payload)
                    if (text.isNotBlank() && lyric.isBlank()) lyric = text
                }
                "PIC" -> {
                    if (!coverIsFront) {
                        val (pt, img) = decodeId3PicV22(payload)
                        if (img != null && (pt == 3 || coverBytes == null)) {
                            coverBytes = img
                            if (pt == 3) coverIsFront = true
                        }
                    }
                }
            }
        }
    } else {
        // ID3v2.3 / ID3v2.4: 4B frameId + 4B size + 2B flags
        while (pos + 10 <= bodyBytes.size) {
            if (bodyBytes[pos] == 0.toByte()) break
            val fid = String(bodyBytes, pos, 4, Charsets.ISO_8859_1)
            if (!fid.all { it in 'A'..'Z' || it in '0'..'9' }) break
            var fsize = if (major >= 4) decodeSynchsafe32(bodyBytes, pos + 4) else readInt32BE(bodyBytes, pos + 4)
            val frameFlags = readUInt16BE(bodyBytes, pos + 8)
            pos += 10
            if (fsize <= 0 || pos + fsize > bodyBytes.size) {
                // 兼容部分未用 synchsafe 的 ID3v2.4 写入器
                if (major >= 4) {
                    val altSize = readInt32BE(bodyBytes, pos - 6)
                    if (altSize in 1..(bodyBytes.size - pos)) {
                        fsize = altSize
                    } else break
                } else break
            }
            var payload = bodyBytes.copyOfRange(pos, pos + fsize)
            pos += fsize

            if (major >= 4) {
                val frameUnsync = (frameFlags and 0x0002) != 0
                val hasDataLenIndicator = (frameFlags and 0x0001) != 0
                if (hasDataLenIndicator && payload.size >= 4) {
                    payload = payload.copyOfRange(4, payload.size)
                }
                if (frameUnsync || unsync) {
                    payload = removeUnsynchronization(payload, 0, payload.size)
                }
            }

            when (fid) {
                "TIT2" -> if (title.isBlank()) title = decodeId3TextFrame(payload)
                "TPE1" -> if (artist.isBlank()) artist = decodeId3TextFrame(payload, joinMulti = true)
                "TPE2" -> if (albumArtist.isBlank()) albumArtist = decodeId3TextFrame(payload, joinMulti = true)
                "TALB" -> if (album.isBlank()) album = decodeId3TextFrame(payload)
                "TDRC", "TYER" -> if (year.isBlank()) year = decodeId3TextFrame(payload)
                "USLT" -> {
                    val text = decodeId3UsltFrame(payload)
                    if (text.isNotBlank() && (lyric.isBlank() || (text.contains("[0") && !lyric.contains("[0")))) {
                        lyric = text
                    }
                }
                "SYLT" -> {
                    val text = decodeId3SyltFrame(payload)
                    if (text.isNotBlank()) lyric = text
                }
                "TXXX" -> {
                    val (desc, value) = decodeId3TxxxFrame(payload)
                    val key = desc.uppercase(Locale.ROOT)
                    if (key in setOf("LYRICS", "UNSYNCEDLYRICS", "SYNCEDLYRICS", "LYRIC") && value.isNotBlank()) {
                        if (lyric.isBlank() || (value.contains("[0") && !lyric.contains("[0"))) {
                            lyric = value
                        }
                    }
                }
                "APIC" -> {
                    if (!coverIsFront && payload.size <= MAX_COVER_BYTES) {
                        val (pt, img) = decodeId3ApicFrame(payload)
                        if (img != null && img.isNotEmpty() && (pt == 3 || coverBytes == null)) {
                            coverBytes = img
                            if (pt == 3) coverIsFront = true
                        }
                    }
                }
            }
        }
    }

    return Id3Parsed(
        title = title,
        artist = artist.ifBlank { albumArtist },
        album = album,
        year = year,
        lyric = lyric,
        coverBytes = coverBytes
    )
}

internal fun LocalAudioMetadataParser.decodeId3String(encoding: Int, bytes: ByteArray, offset: Int, length: Int): String {
    if (length <= 0 || offset >= bytes.size) return ""
    val actualLen = min(length, bytes.size - offset)
    val slice = bytes.copyOfRange(offset, offset + actualLen)
    return when (encoding) {
        0 -> decodeSmartTextBytes(slice) // 中文曲库中 encoding=0 经常实为 GBK/UTF-8，智能解码零乱码
        1 -> decodeUtf16WithBom(slice)
        2 -> String(slice, Charsets.UTF_16BE)
        3 -> String(slice, Charsets.UTF_8)
        else -> decodeSmartTextBytes(slice)
    }.trim('\u0000', ' ', '\r', '\n')
}

internal fun LocalAudioMetadataParser.decodeUtf16WithBom(slice: ByteArray): String {
    if (slice.size >= 2 && slice[0] == 0xFF.toByte() && slice[1] == 0xFE.toByte()) {
        return String(slice, 2, slice.size - 2, Charsets.UTF_16LE)
    }
    if (slice.size >= 2 && slice[0] == 0xFE.toByte() && slice[1] == 0xFF.toByte()) {
        return String(slice, 2, slice.size - 2, Charsets.UTF_16BE)
    }
    return String(slice, Charsets.UTF_16)
}

internal fun LocalAudioMetadataParser.decodeId3TextFrame(payload: ByteArray, joinMulti: Boolean = false): String {
    if (payload.size <= 1) return ""
    val enc = payload[0].toInt() and 0xFF
    val raw = when (enc) {
        0 -> decodeSmartTextBytes(payload.copyOfRange(1, payload.size))
        1 -> decodeUtf16WithBom(payload.copyOfRange(1, payload.size))
        2 -> String(payload, 1, payload.size - 1, Charsets.UTF_16BE)
        3 -> String(payload, 1, payload.size - 1, Charsets.UTF_8)
        else -> decodeSmartTextBytes(payload.copyOfRange(1, payload.size))
    }
    return if (joinMulti && raw.contains('\u0000')) {
        raw.split('\u0000').map { it.trim() }.filter { it.isNotBlank() }.joinToString(" / ")
    } else {
        raw.substringBefore('\u0000').trim()
    }
}

internal fun LocalAudioMetadataParser.decodeId3UsltFrame(payload: ByteArray): String {
    if (payload.size <= 5) return ""
    val enc = payload[0].toInt() and 0xFF
    // 1..3: language (3 bytes), 4..: description + NUL + lyric
    val termEnd = findTerminatorEnd(payload, 4, isDoubleByte = (enc == 1 || enc == 2))
    if (termEnd >= payload.size) return ""
    return decodeId3String(enc, payload, termEnd, payload.size - termEnd)
}

internal fun LocalAudioMetadataParser.decodeId3SyltFrame(payload: ByteArray): String {
    if (payload.size <= 7) return ""
    val enc = payload[0].toInt() and 0xFF
    val timestampFormat = payload[4].toInt() and 0xFF // 2 = milliseconds
    if (timestampFormat != 2) return ""
    var pos = findTerminatorEnd(payload, 6, isDoubleByte = (enc == 1 || enc == 2))
    val isTwoByte = (enc == 1 || enc == 2)
    val sb = StringBuilder()
    while (pos < payload.size) {
        val nextTerm = findTerminatorStart(payload, pos, isTwoByte)
        val text = decodeId3String(enc, payload, pos, nextTerm - pos).trim()
        val afterTerm = nextTerm + if (isTwoByte) 2 else 1
        if (afterTerm + 4 > payload.size) break
        val ms = readUInt32BE(payload, afterTerm)
        pos = afterTerm + 4
        if (text.isNotBlank()) {
            val mins = ms / 60_000L
            val secs = (ms % 60_000L) / 1000L
            val centis = (ms % 1000L) / 10L
            sb.append(String.format(Locale.US, "[%02d:%02d.%02d]%s\n", mins, secs, centis, text))
        }
    }
    return sb.toString().trim()
}

internal fun LocalAudioMetadataParser.decodeId3TxxxFrame(payload: ByteArray): Pair<String, String> {
    if (payload.size <= 2) return "" to ""
    val enc = payload[0].toInt() and 0xFF
    val isTwoByte = (enc == 1 || enc == 2)
    val termStart = findTerminatorStart(payload, 1, isTwoByte)
    val desc = decodeId3String(enc, payload, 1, termStart - 1)
    val valueStart = termStart + if (isTwoByte) 2 else 1
    val value = if (valueStart < payload.size) {
        decodeId3String(enc, payload, valueStart, payload.size - valueStart)
    } else ""
    return desc to value
}

internal fun LocalAudioMetadataParser.decodeId3ApicFrame(payload: ByteArray): Pair<Int, ByteArray?> {
    if (payload.size < 8) return 0 to null
    val enc = payload[0].toInt() and 0xFF
    val mimeEnd = findTerminatorEnd(payload, 1, isDoubleByte = false)
    if (mimeEnd >= payload.size) return 0 to null
    val picType = payload[mimeEnd].toInt() and 0xFF
    val descEnd = findTerminatorEnd(payload, mimeEnd + 1, isDoubleByte = (enc == 1 || enc == 2))
    if (descEnd >= payload.size) return picType to null
    return picType to payload.copyOfRange(descEnd, payload.size)
}

internal fun LocalAudioMetadataParser.decodeId3PicV22(payload: ByteArray): Pair<Int, ByteArray?> {
    if (payload.size < 7) return 0 to null
    val enc = payload[0].toInt() and 0xFF
    // 1..3: image format (3 bytes), 4: picType
    val picType = payload[4].toInt() and 0xFF
    val descEnd = findTerminatorEnd(payload, 5, isDoubleByte = (enc == 1 || enc == 2))
    if (descEnd >= payload.size) return picType to null
    return picType to payload.copyOfRange(descEnd, payload.size)
}

internal data class MpegInfo(
    val sampleRateHz: Int = 0,
    val bitrateKbps: Int = 0,
    val durationMs: Long = 0L
)

internal fun LocalAudioMetadataParser.parseFirstMpegFrame(buf: ByteArray, len: Int, audioBytes: Long): MpegInfo {
    val srV1 = intArrayOf(44100, 48000, 32000, 0)
    val srV2 = intArrayOf(22050, 24000, 16000, 0)
    val srV25 = intArrayOf(11025, 12000, 8000, 0)
    val brV1L3 = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
    val brV2L3 = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0)

    var i = 0
    while (i + 4 <= len) {
        val b0 = buf[i].toInt() and 0xFF
        val b1 = buf[i + 1].toInt() and 0xFF
        if (b0 == 0xFF && (b1 and 0xE0) == 0xE0) {
            val versionBits = (b1 ushr 3) and 0x03
            val layerBits = (b1 ushr 1) and 0x03
            val b2 = buf[i + 2].toInt() and 0xFF
            val bitrateIdx = (b2 ushr 4) and 0x0F
            val srIdx = (b2 ushr 2) and 0x03
            val channelMode = (buf[i + 3].toInt() ushr 6) and 0x03

            if (versionBits != 1 && layerBits == 1 && bitrateIdx in 1..14 && srIdx in 0..2) {
                val sr = when (versionBits) {
                    3 -> srV1[srIdx]
                    2 -> srV2[srIdx]
                    0 -> srV25[srIdx]
                    else -> 0
                }
                val br = if (versionBits == 3) brV1L3[bitrateIdx] else brV2L3[bitrateIdx]
                val samplesPerFrame = if (versionBits == 3) 1152 else 576
                if (sr > 0 && br > 0) {
                    // 检查 Xing / Info VBR 头以精确计算 VBR 时长
                    val sideInfoSize = when {
                        versionBits == 3 && channelMode != 3 -> 32
                        versionBits == 3 && channelMode == 3 -> 17
                        channelMode != 3 -> 17
                        else -> 9
                    }
                    val xingOffset = i + 4 + sideInfoSize
                    var durationMs = 0L
                    var effectiveBr = br
                    if (xingOffset + 12 <= len &&
                        (matchAscii(buf, xingOffset, "Xing") || matchAscii(buf, xingOffset, "Info"))
                    ) {
                        val xingFlags = readInt32BE(buf, xingOffset + 4)
                        if ((xingFlags and 0x01) != 0) {
                            val frames = readUInt32BE(buf, xingOffset + 8)
                            if (frames > 0L) {
                                durationMs = (frames * samplesPerFrame.toLong() * 1000L) / sr.toLong()
                                if (durationMs > 1000L && audioBytes > 0L) {
                                    effectiveBr = ((audioBytes * 8L) / durationMs).toInt().coerceIn(32, 320)
                                }
                            }
                        }
                    }
                    if (durationMs <= 0L && audioBytes > 0L) {
                        durationMs = (audioBytes * 8L) / br.toLong()
                    }
                    return MpegInfo(sampleRateHz = sr, bitrateKbps = effectiveBr, durationMs = durationMs)
                }
            }
        }
        i++
    }
    return MpegInfo()
}
