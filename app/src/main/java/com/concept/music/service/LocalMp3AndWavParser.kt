package com.concept.music.service

import java.io.InputStream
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
    var bytesConsumed = 12L
    var guard = 0
    while (guard++ < 128) {
        if (readUpTo(stream, chunkHeader, 0, 8) < 8) break
        bytesConsumed += 8L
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
                bytesConsumed += paddedSkip
            }
            "data" -> {
                dataSize = chunkSize
                bytesConsumed += paddedSkip
                // 若 data 块后已无尾部元数据块空间（<= 8B），立即结束避免白白跳过数十 MB PCM
                if (fileSizeBytes > 0L && bytesConsumed + 8L >= fileSizeBytes) break
                skipFully(stream, paddedSkip)
            }
            "LIST" -> {
                if (chunkSize in 4L..MAX_TEXT_METADATA_BYTES.toLong()) {
                    val listBytes = readExactBytes(stream, chunkSize.toInt()) ?: break
                    if ((chunkSize and 1L) == 1L) skipFully(stream, 1L)
                    if (listBytes.size >= 4 && matchAscii(listBytes, 0, "INFO")) {
                        var pos = 4
                        var subGuard = 0
                        while (listBytes.size - pos >= 8 && subGuard++ < 256) {
                            val subId = String(listBytes, pos, 4, Charsets.ISO_8859_1)
                            val subSizeLong = readUInt32LE(listBytes, pos + 4)
                            pos += 8
                            if (subSizeLong < 0L || subSizeLong > (listBytes.size - pos).toLong()) break
                            val subSize = subSizeLong.toInt()
                            var cleanLen = subSize
                            for (k in 0 until subSize) {
                                if (listBytes[pos + k] == 0.toByte()) {
                                    cleanLen = k
                                    break
                                }
                            }
                            val text = decodeSmartTextBytes(listBytes, pos, cleanLen).trim()
                            when (subId) {
                                "INAM" -> if (title.isBlank()) title = text
                                "IART" -> if (artist.isBlank()) artist = text
                                "IPRD" -> if (album.isBlank()) album = text
                                "ICRD" -> if (year.isBlank()) year = text
                            }
                            val step = subSize + (subSize and 1)
                            if (step < 0 || step > listBytes.size - pos) break
                            pos += step
                        }
                    }
                } else {
                    skipFully(stream, paddedSkip)
                }
                bytesConsumed += paddedSkip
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
                bytesConsumed += paddedSkip
            }
            else -> {
                if (paddedSkip > 0L) {
                    skipFully(stream, paddedSkip)
                    bytesConsumed += paddedSkip
                } else break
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
        coverBytes = coverBytes,
        containerMetadataParsed = true
    )
}

private val MP3_SCAN_BUF_TL: ThreadLocal<ByteArray> = ThreadLocal.withInitial { ByteArray(64 * 1024) }
private val ID3_SMALL_FRAME_BUF_TL: ThreadLocal<ByteArray> = ThreadLocal.withInitial { ByteArray(4096) }
private val TXXX_LYRIC_KEYS = setOf("LYRICS", "UNSYNCEDLYRICS", "SYNCEDLYRICS", "LYRIC")

// =========================================================================
// 3. MP3 + ID3v2.2 / v2.3 / v2.4 + MPEG 帧头解析器（流式零冗余大数组拷贝切片引擎）
// =========================================================================

internal data class Id3Parsed(
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val year: String = "",
    val lyric: String = "",
    val coverBytes: ByteArray? = null
)

/**
 * 大体积 ID3v2.3 / v2.4 标签（如内嵌 1MB+ 高清 APIC 封面）流式逐帧直读引擎：
 * - 文本帧直接读入 4KB 复用缓冲；
 * - APIC 帧跳过前部 MIME/描述字节后一次性直读图像荷载至最终 `coverBytes`，彻底消除 1MB 临时 `body` + 1MB `copyOfRange` 双重内存拷贝与 GC 抖动；
 * - 无关大帧直接 `skipFully` 零分配跳过。
 */
private fun LocalAudioMetadataParser.parseId3v2StreamDirect(
    stream: InputStream,
    tagSize: Int,
    major: Int,
    flags: Int
): Id3Parsed {
    var remaining = tagSize
    val unsync = (flags and 0x80) != 0
    val hasExtendedHeader = (flags and 0x40) != 0
    val smallBuf = ID3_SMALL_FRAME_BUF_TL.get()!!

    if (hasExtendedHeader && remaining >= 4) {
        if (readUpTo(stream, smallBuf, 0, 4) < 4) return Id3Parsed()
        remaining -= 4
        val extSizeLong = if (major >= 4) decodeSynchsafe32(smallBuf, 0).toLong() else readInt32BE(smallBuf, 0).toLong() + 4L
        val extRest = (extSizeLong - 4L).coerceIn(0L, remaining.toLong()).toInt()
        if (extRest > 0) {
            skipFully(stream, extRest.toLong())
            remaining -= extRest
        }
    }

    var title = ""
    var artist = ""
    var albumArtist = ""
    var album = ""
    var year = ""
    var lyric = ""
    var coverBytes: ByteArray? = null
    var coverIsFront = false

    var frameGuard = 0
    while (remaining >= 10 && frameGuard++ < 4096) {
        if (readUpTo(stream, smallBuf, 0, 10) < 10) {
            remaining = 0
            break
        }
        remaining -= 10
        val c0 = smallBuf[0].toInt() and 0xFF
        if (c0 == 0) break
        val c1 = smallBuf[1].toInt() and 0xFF
        val c2 = smallBuf[2].toInt() and 0xFF
        val c3 = smallBuf[3].toInt() and 0xFF
        if (!isId3FrameIdByte(c0) || !isId3FrameIdByte(c1) || !isId3FrameIdByte(c2) || !isId3FrameIdByte(c3)) break
        val fid4 = (c0 shl 24) or (c1 shl 16) or (c2 shl 8) or c3

        var fsize = if (major >= 4) decodeSynchsafe32(smallBuf, 4) else readInt32BE(smallBuf, 4)
        val frameFlags = readUInt16BE(smallBuf, 8)
        if (fsize <= 0 || fsize > remaining) {
            if (major >= 4) {
                val altSize = readInt32BE(smallBuf, 4)
                if (altSize in 1..remaining) {
                    fsize = altSize
                } else break
            } else break
        }
        remaining -= fsize

        val frameUnsync = major >= 4 && ((frameFlags and 0x0002) != 0 || unsync)
        val hasDataLenIndicator = major >= 4 && (frameFlags and 0x0001) != 0

        // APIC 零中转流式直读快路径：跳过帧头几十字节 MIME/描述后直接一次性读入最终 coverBytes
        if (fid4 == 0x41504943 /* APIC */ && !coverIsFront && fsize <= MAX_COVER_BYTES && !frameUnsync) {
            var left = fsize
            if (hasDataLenIndicator && left >= 4) {
                if (readUpTo(stream, smallBuf, 0, 4) < 4) break
                left -= 4
            }
            if (left < 5) {
                if (left > 0) skipFully(stream, left.toLong())
                continue
            }
            val headProbeLen = min(left, 256)
            if (readUpTo(stream, smallBuf, 0, headProbeLen) < headProbeLen) break
            left -= headProbeLen

            val enc = smallBuf[0].toInt() and 0xFF
            var p = 1
            while (p < headProbeLen && smallBuf[p] != 0.toByte()) p++
            p++ // skip MIME '\0'
            if (p < headProbeLen) {
                val picType = smallBuf[p].toInt() and 0xFF
                p++
                val isWide = enc == 1 || enc == 2
                if (isWide) {
                    while (p + 1 < headProbeLen && !(smallBuf[p] == 0.toByte() && smallBuf[p + 1] == 0.toByte())) p += 2
                    p += 2
                } else {
                    while (p < headProbeLen && smallBuf[p] != 0.toByte()) p++
                    p++
                }
                if (p <= headProbeLen) {
                    val tailInProbe = headProbeLen - p
                    val imgTotal = tailInProbe + left
                    if (imgTotal in 1..MAX_COVER_BYTES && (picType == 3 || coverBytes == null)) {
                        val img = ByteArray(imgTotal)
                        if (tailInProbe > 0) {
                            System.arraycopy(smallBuf, p, img, 0, tailInProbe)
                        }
                        if (left > 0) {
                            val got = readUpTo(stream, img, tailInProbe, left)
                            if (got < left) break
                        }
                        coverBytes = img
                        if (picType == 3) coverIsFront = true
                        continue
                    }
                }
            }
            if (left > 0) skipFully(stream, left.toLong())
            continue
        }

        val isTextOrLyricFrame = fid4 == 0x54495432 /* TIT2 */ ||
            fid4 == 0x54504531 /* TPE1 */ ||
            fid4 == 0x54504532 /* TPE2 */ ||
            fid4 == 0x54414C42 /* TALB */ ||
            fid4 == 0x54445243 /* TDRC */ ||
            fid4 == 0x54594552 /* TYER */ ||
            fid4 == 0x55534C54 /* USLT */ ||
            fid4 == 0x53594C54 /* SYLT */ ||
            fid4 == 0x54585858 /* TXXX */
        val interesting = (isTextOrLyricFrame && fsize <= MAX_TEXT_METADATA_BYTES) ||
            (fid4 == 0x41504943 /* APIC */ && !coverIsFront && fsize <= MAX_COVER_BYTES)
        if (!interesting) {
            skipFully(stream, fsize.toLong())
            continue
        }

        val frameBuf = if (fsize <= smallBuf.size) smallBuf else ByteArray(fsize)
        if (readUpTo(stream, frameBuf, 0, fsize) < fsize) break
        var pBuf = frameBuf
        var pStart = if (hasDataLenIndicator && fsize >= 4) 4 else 0
        var pEnd = fsize
        if (frameUnsync && hasUnsyncMarker(pBuf, pStart, pEnd)) {
            pBuf = removeUnsynchronization(pBuf, pStart, pEnd)
            pStart = 0
            pEnd = pBuf.size
        }

        when (fid4) {
            0x54495432 /* TIT2 */ -> if (title.isBlank()) title = decodeId3TextFrameSlice(pBuf, pStart, pEnd)
            0x54504531 /* TPE1 */ -> if (artist.isBlank()) artist = decodeId3TextFrameSlice(pBuf, pStart, pEnd, joinMulti = true)
            0x54504532 /* TPE2 */ -> if (albumArtist.isBlank()) albumArtist = decodeId3TextFrameSlice(pBuf, pStart, pEnd, joinMulti = true)
            0x54414C42 /* TALB */ -> if (album.isBlank()) album = decodeId3TextFrameSlice(pBuf, pStart, pEnd)
            0x54445243 /* TDRC */, 0x54594552 /* TYER */ -> if (year.isBlank()) year = decodeId3TextFrameSlice(pBuf, pStart, pEnd)
            0x55534C54 /* USLT */ -> {
                val text = decodeId3UsltFrameSlice(pBuf, pStart, pEnd)
                if (text.isNotBlank() && (lyric.isBlank() || (text.contains("[0") && !lyric.contains("[0")))) {
                    lyric = text
                }
            }
            0x53594C54 /* SYLT */ -> {
                val text = decodeId3SyltFrameSlice(pBuf, pStart, pEnd)
                if (text.isNotBlank()) lyric = text
            }
            0x54585858 /* TXXX */ -> {
                val (desc, value) = decodeId3TxxxFrameSlice(pBuf, pStart, pEnd)
                val key = desc.uppercase(Locale.ROOT)
                if (key in TXXX_LYRIC_KEYS && value.isNotBlank()) {
                    if (lyric.isBlank() || (value.contains("[0") && !lyric.contains("[0"))) {
                        lyric = value
                    }
                }
            }
            0x41504943 /* APIC */ -> {
                val (pt, img) = decodeId3ApicFrameSlice(pBuf, pStart, pEnd)
                if (img != null && img.isNotEmpty() && (pt == 3 || coverBytes == null)) {
                    coverBytes = img
                    if (pt == 3) coverIsFront = true
                }
            }
        }
    }

    if (remaining > 0) {
        skipFully(stream, remaining.toLong())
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
    var hadId3Tag = false

    if (n == 10 && matchAscii(peek, 0, "ID3") && isValidSynchsafe32(peek, 6)) {
        hadId3Tag = true
        val major = peek[3].toInt() and 0xFF
        val flags = peek[5].toInt() and 0xFF
        val tagSize = decodeSynchsafe32(peek, 6)
        val footerSize = if (major >= 4 && (flags and 0x10) != 0) 10 else 0
        val totalTagBytes = 10L + tagSize.toLong() + footerSize.toLong()
        val wholeUnsyncV23 = ((flags and 0x80) != 0) && major < 4
        if (tagSize in 1..MAX_ID3_TAG_BYTES) {
            id3 = if (tagSize > 32 * 1024 && (major == 3 || major == 4) && !wholeUnsyncV23) {
                parseId3v2StreamDirect(stream, tagSize, major, flags)
            } else {
                val body = readExactBytes(stream, tagSize)
                if (body != null) parseId3v2BodyBytes(body, 0, body.size, major, flags) else Id3Parsed()
            }
            if (footerSize > 0) skipFully(stream, footerSize.toLong())
            audioStartOffset = totalTagBytes
        } else {
            skipFully(stream, tagSize.toLong().coerceAtLeast(0L) + footerSize.toLong())
            audioStartOffset = totalTagBytes
        }
    } else {
        stream.reset()
    }

    // 带 ID3v2 头的 FLAC 文件修复：跳过/解析 ID3v2 标签后若紧接 "fLaC" 同步头，转交 FLAC 流式解析器并保留 ID3 回退元数据
    if (hadId3Tag) {
        stream.mark(8)
        val postId3Probe = ByteArray(4)
        val postRead = readUpTo(stream, postId3Probe, 0, 4)
        stream.reset()
        if (postRead == 4 && matchAscii(postId3Probe, 0, "fLaC")) {
            val flacMeta = parseFlacStream(stream, (fileSizeBytes - audioStartOffset).coerceAtLeast(0L))
            return flacMeta.copy(
                title = flacMeta.title.ifBlank { id3.title },
                artist = flacMeta.artist.ifBlank { id3.artist },
                album = flacMeta.album.ifBlank { id3.album },
                year = flacMeta.year.ifBlank { id3.year },
                embeddedLyric = flacMeta.embeddedLyric.ifBlank { id3.lyric },
                coverBytes = flacMeta.coverBytes ?: id3.coverBytes
            )
        }
    }

    // 复用线程局部 64KB 缓冲扫描首个有效 MPEG 帧头提取采样率与码率
    val scanBuf = MP3_SCAN_BUF_TL.get()!!
    val scanned = readUpTo(stream, scanBuf, 0, scanBuf.size)
    val mpeg = parseFirstMpegFrame(scanBuf, scanned, (fileSizeBytes - audioStartOffset).coerceAtLeast(0L))
    val resolvedFormat = if (fallbackFormat == "FLAC" && mpeg.sampleRateHz > 0) "MP3" else fallbackFormat

    return ParsedLocalAudioMetadata(
        title = id3.title,
        artist = id3.artist,
        album = id3.album,
        year = id3.year,
        format = resolvedFormat,
        sampleRateHz = mpeg.sampleRateHz,
        bitDepth = 0,
        bitrateKbps = mpeg.bitrateKbps,
        durationMs = mpeg.durationMs,
        embeddedLyric = id3.lyric,
        coverBytes = id3.coverBytes,
        containerMetadataParsed = true
    )
}

internal fun LocalAudioMetadataParser.parseId3v2TagBytes(tagBytes: ByteArray): Id3Parsed {
    if (tagBytes.size < 10 || !matchAscii(tagBytes, 0, "ID3") || !isValidSynchsafe32(tagBytes, 6)) return Id3Parsed()
    val major = tagBytes[3].toInt() and 0xFF
    val flags = tagBytes[5].toInt() and 0xFF
    val declaredTagSize = decodeSynchsafe32(tagBytes, 6)
    val endLimit = min(tagBytes.size.toLong(), 10L + declaredTagSize.toLong()).toInt()
    return parseId3v2BodyBytes(tagBytes, 10, endLimit, major, flags)
}

private fun LocalAudioMetadataParser.parseId3v2BodyBytes(
    rawBuf: ByteArray,
    rawStart: Int,
    rawEnd: Int,
    major: Int,
    flags: Int
): Id3Parsed {
    val unsync = (flags and 0x80) != 0
    val hasExtendedHeader = (flags and 0x40) != 0

    val bodyBytes: ByteArray
    var pos: Int
    val bodyEnd: Int
    if (unsync && major < 4 && hasUnsyncMarker(rawBuf, rawStart, rawEnd)) {
        bodyBytes = removeUnsynchronization(rawBuf, rawStart, rawEnd)
        pos = 0
        bodyEnd = bodyBytes.size
    } else {
        bodyBytes = rawBuf
        pos = rawStart
        bodyEnd = rawEnd
    }

    if (hasExtendedHeader && bodyEnd - pos >= 4) {
        val extSizeLong = if (major >= 4) decodeSynchsafe32(bodyBytes, pos).toLong() else readInt32BE(bodyBytes, pos).toLong() + 4L
        if (extSizeLong in 4L..(bodyEnd - pos).toLong()) pos += extSizeLong.toInt()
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
        var frameGuard = 0
        while (bodyEnd - pos >= 6 && frameGuard++ < 4096) {
            if (bodyBytes[pos] == 0.toByte()) break
            val b0 = bodyBytes[pos].toInt() and 0xFF
            val b1 = bodyBytes[pos + 1].toInt() and 0xFF
            val b2 = bodyBytes[pos + 2].toInt() and 0xFF
            val fsize = ((bodyBytes[pos + 3].toInt() and 0xFF) shl 16) or
                ((bodyBytes[pos + 4].toInt() and 0xFF) shl 8) or
                (bodyBytes[pos + 5].toInt() and 0xFF)
            pos += 6
            if (fsize <= 0 || fsize > bodyEnd - pos) break
            val fStart = pos
            val fEnd = pos + fsize
            pos = fEnd
            val fid3 = (b0 shl 16) or (b1 shl 8) or b2
            when (fid3) {
                0x545432 /* TT2 */ -> if (fsize <= MAX_TEXT_METADATA_BYTES && title.isBlank()) title = decodeId3TextFrameSlice(bodyBytes, fStart, fEnd)
                0x545031 /* TP1 */ -> if (fsize <= MAX_TEXT_METADATA_BYTES && artist.isBlank()) artist = decodeId3TextFrameSlice(bodyBytes, fStart, fEnd, joinMulti = true)
                0x545032 /* TP2 */ -> if (fsize <= MAX_TEXT_METADATA_BYTES && albumArtist.isBlank()) albumArtist = decodeId3TextFrameSlice(bodyBytes, fStart, fEnd, joinMulti = true)
                0x54414C /* TAL */ -> if (fsize <= MAX_TEXT_METADATA_BYTES && album.isBlank()) album = decodeId3TextFrameSlice(bodyBytes, fStart, fEnd)
                0x545945 /* TYE */ -> if (fsize <= MAX_TEXT_METADATA_BYTES && year.isBlank()) year = decodeId3TextFrameSlice(bodyBytes, fStart, fEnd)
                0x554C54 /* ULT */ -> if (fsize <= MAX_TEXT_METADATA_BYTES) {
                    val text = decodeId3UsltFrameSlice(bodyBytes, fStart, fEnd)
                    if (text.isNotBlank() && lyric.isBlank()) lyric = text
                }
                0x504943 /* PIC */ -> {
                    if (!coverIsFront && fsize <= MAX_COVER_BYTES) {
                        val (pt, img) = decodeId3PicV22Slice(bodyBytes, fStart, fEnd)
                        if (img != null && (pt == 3 || coverBytes == null)) {
                            coverBytes = img
                            if (pt == 3) coverIsFront = true
                        }
                    }
                }
            }
        }
    } else {
        // ID3v2.3 / ID3v2.4: 4B frameId + 4B size + 2B flags，按 32-bit 整数字面量零分配匹配并直接切片读取
        var frameGuard = 0
        while (bodyEnd - pos >= 10 && frameGuard++ < 4096) {
            val c0 = bodyBytes[pos].toInt() and 0xFF
            if (c0 == 0) break
            val c1 = bodyBytes[pos + 1].toInt() and 0xFF
            val c2 = bodyBytes[pos + 2].toInt() and 0xFF
            val c3 = bodyBytes[pos + 3].toInt() and 0xFF
            if (!isId3FrameIdByte(c0) || !isId3FrameIdByte(c1) || !isId3FrameIdByte(c2) || !isId3FrameIdByte(c3)) break
            val fid4 = (c0 shl 24) or (c1 shl 16) or (c2 shl 8) or c3

            var fsize = if (major >= 4) decodeSynchsafe32(bodyBytes, pos + 4) else readInt32BE(bodyBytes, pos + 4)
            val frameFlags = readUInt16BE(bodyBytes, pos + 8)
            pos += 10
            if (fsize <= 0 || fsize > bodyEnd - pos) {
                if (major >= 4) {
                    val altSize = readInt32BE(bodyBytes, pos - 6)
                    if (altSize in 1..(bodyEnd - pos)) {
                        fsize = altSize
                    } else break
                } else break
            }
            val rawFrameStart = pos
            val rawFrameEnd = pos + fsize
            pos = rawFrameEnd

            // 仅对关心的帧执行切片解析与按需去非同步化；文本帧严格按 MAX_TEXT_METADATA_BYTES 限流，其余无关帧 0 拷贝跳过
            val isTextOrLyricFrame = fid4 == 0x54495432 /* TIT2 */ ||
                fid4 == 0x54504531 /* TPE1 */ ||
                fid4 == 0x54504532 /* TPE2 */ ||
                fid4 == 0x54414C42 /* TALB */ ||
                fid4 == 0x54445243 /* TDRC */ ||
                fid4 == 0x54594552 /* TYER */ ||
                fid4 == 0x55534C54 /* USLT */ ||
                fid4 == 0x53594C54 /* SYLT */ ||
                fid4 == 0x54585858 /* TXXX */
            val interesting = (isTextOrLyricFrame && fsize <= MAX_TEXT_METADATA_BYTES) ||
                (fid4 == 0x41504943 /* APIC */ && !coverIsFront && fsize <= MAX_COVER_BYTES)
            if (!interesting) continue

            var pBuf = bodyBytes
            var pStart = rawFrameStart
            var pEnd = rawFrameEnd
            if (major >= 4) {
                val frameUnsync = (frameFlags and 0x0002) != 0
                val hasDataLenIndicator = (frameFlags and 0x0001) != 0
                if (hasDataLenIndicator && pEnd - pStart >= 4) {
                    pStart += 4
                }
                if ((frameUnsync || unsync) && hasUnsyncMarker(pBuf, pStart, pEnd)) {
                    pBuf = removeUnsynchronization(pBuf, pStart, pEnd)
                    pStart = 0
                    pEnd = pBuf.size
                }
            }

            when (fid4) {
                0x54495432 /* TIT2 */ -> if (title.isBlank()) title = decodeId3TextFrameSlice(pBuf, pStart, pEnd)
                0x54504531 /* TPE1 */ -> if (artist.isBlank()) artist = decodeId3TextFrameSlice(pBuf, pStart, pEnd, joinMulti = true)
                0x54504532 /* TPE2 */ -> if (albumArtist.isBlank()) albumArtist = decodeId3TextFrameSlice(pBuf, pStart, pEnd, joinMulti = true)
                0x54414C42 /* TALB */ -> if (album.isBlank()) album = decodeId3TextFrameSlice(pBuf, pStart, pEnd)
                0x54445243 /* TDRC */, 0x54594552 /* TYER */ -> if (year.isBlank()) year = decodeId3TextFrameSlice(pBuf, pStart, pEnd)
                0x55534C54 /* USLT */ -> {
                    val text = decodeId3UsltFrameSlice(pBuf, pStart, pEnd)
                    if (text.isNotBlank() && (lyric.isBlank() || (text.contains("[0") && !lyric.contains("[0")))) {
                        lyric = text
                    }
                }
                0x53594C54 /* SYLT */ -> {
                    val text = decodeId3SyltFrameSlice(pBuf, pStart, pEnd)
                    if (text.isNotBlank()) lyric = text
                }
                0x54585858 /* TXXX */ -> {
                    val (desc, value) = decodeId3TxxxFrameSlice(pBuf, pStart, pEnd)
                    val key = desc.uppercase(Locale.ROOT)
                    if (key in TXXX_LYRIC_KEYS && value.isNotBlank()) {
                        if (lyric.isBlank() || (value.contains("[0") && !lyric.contains("[0"))) {
                            lyric = value
                        }
                    }
                }
                0x41504943 /* APIC */ -> {
                    val (pt, img) = decodeId3ApicFrameSlice(pBuf, pStart, pEnd)
                    if (img != null && img.isNotEmpty() && (pt == 3 || coverBytes == null)) {
                        coverBytes = img
                        if (pt == 3) coverIsFront = true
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

private inline fun isId3FrameIdByte(b: Int): Boolean = (b in 0x41..0x5A) || (b in 0x30..0x39)

internal fun LocalAudioMetadataParser.decodeId3String(encoding: Int, bytes: ByteArray, offset: Int, length: Int): String {
    if (length <= 0 || offset >= bytes.size) return ""
    val actualLen = min(length, bytes.size - offset)
    return when (encoding) {
        0 -> decodeSmartTextBytes(bytes, offset, actualLen)
        1 -> decodeUtf16WithBomSlice(bytes, offset, actualLen)
        2 -> String(bytes, offset, actualLen, Charsets.UTF_16BE)
        3 -> String(bytes, offset, actualLen, Charsets.UTF_8)
        else -> decodeSmartTextBytes(bytes, offset, actualLen)
    }.trim('\u0000', ' ', '\r', '\n')
}

internal fun LocalAudioMetadataParser.decodeUtf16WithBom(slice: ByteArray): String =
    decodeUtf16WithBomSlice(slice, 0, slice.size)

private fun decodeUtf16WithBomSlice(buf: ByteArray, offset: Int, length: Int): String {
    if (length >= 2 && buf[offset] == 0xFF.toByte() && buf[offset + 1] == 0xFE.toByte()) {
        return String(buf, offset + 2, length - 2, Charsets.UTF_16LE)
    }
    if (length >= 2 && buf[offset] == 0xFE.toByte() && buf[offset + 1] == 0xFF.toByte()) {
        return String(buf, offset + 2, length - 2, Charsets.UTF_16BE)
    }
    return String(buf, offset, length, Charsets.UTF_16)
}

internal fun LocalAudioMetadataParser.decodeId3TextFrame(payload: ByteArray, joinMulti: Boolean = false): String =
    decodeId3TextFrameSlice(payload, 0, payload.size, joinMulti)

private fun LocalAudioMetadataParser.decodeId3TextFrameSlice(
    buf: ByteArray,
    start: Int,
    end: Int,
    joinMulti: Boolean = false
): String {
    val len = end - start
    if (len <= 1) return ""
    val enc = buf[start].toInt() and 0xFF
    val raw = when (enc) {
        0 -> decodeSmartTextBytes(buf, start + 1, len - 1)
        1 -> decodeUtf16WithBomSlice(buf, start + 1, len - 1)
        2 -> String(buf, start + 1, len - 1, Charsets.UTF_16BE)
        3 -> String(buf, start + 1, len - 1, Charsets.UTF_8)
        else -> decodeSmartTextBytes(buf, start + 1, len - 1)
    }
    return if (joinMulti && raw.contains('\u0000')) {
        raw.split('\u0000').map { it.trim() }.filter { it.isNotBlank() }.joinToString(" / ")
    } else {
        raw.substringBefore('\u0000').trim()
    }
}

internal fun LocalAudioMetadataParser.decodeId3UsltFrame(payload: ByteArray): String =
    decodeId3UsltFrameSlice(payload, 0, payload.size)

private fun LocalAudioMetadataParser.decodeId3UsltFrameSlice(buf: ByteArray, start: Int, end: Int): String {
    if (end - start <= 5) return ""
    val enc = buf[start].toInt() and 0xFF
    val termEnd = findTerminatorEnd(buf, start + 4, end, isDoubleByte = (enc == 1 || enc == 2))
    if (termEnd >= end) return ""
    return decodeId3String(enc, buf, termEnd, end - termEnd)
}

internal fun LocalAudioMetadataParser.decodeId3SyltFrame(payload: ByteArray): String =
    decodeId3SyltFrameSlice(payload, 0, payload.size)

private fun LocalAudioMetadataParser.decodeId3SyltFrameSlice(buf: ByteArray, start: Int, end: Int): String {
    if (end - start <= 7) return ""
    val enc = buf[start].toInt() and 0xFF
    val timestampFormat = buf[start + 4].toInt() and 0xFF // 2 = milliseconds
    if (timestampFormat != 2) return ""
    val isTwoByte = (enc == 1 || enc == 2)
    var pos = findTerminatorEnd(buf, start + 6, end, isDoubleByte = isTwoByte)
    val sb = StringBuilder()
    while (pos < end) {
        val nextTerm = findTerminatorStart(buf, pos, end, isTwoByte)
        val text = decodeId3String(enc, buf, pos, nextTerm - pos).trim()
        val afterTerm = nextTerm + if (isTwoByte) 2 else 1
        if (end - afterTerm < 4) break
        val ms = readUInt32BE(buf, afterTerm)
        pos = afterTerm + 4
        if (text.isNotBlank()) {
            val mins = ms / 60_000L
            val secs = (ms % 60_000L) / 1000L
            val centis = (ms % 1000L) / 10L
            sb.append('[')
            if (mins < 10) sb.append('0')
            sb.append(mins).append(':')
            if (secs < 10) sb.append('0')
            sb.append(secs).append('.')
            if (centis < 10) sb.append('0')
            sb.append(centis).append(']').append(text).append('\n')
        }
    }
    return sb.toString().trim()
}

internal fun LocalAudioMetadataParser.decodeId3TxxxFrame(payload: ByteArray): Pair<String, String> =
    decodeId3TxxxFrameSlice(payload, 0, payload.size)

private fun LocalAudioMetadataParser.decodeId3TxxxFrameSlice(buf: ByteArray, start: Int, end: Int): Pair<String, String> {
    if (end - start <= 2) return "" to ""
    val enc = buf[start].toInt() and 0xFF
    val isTwoByte = (enc == 1 || enc == 2)
    val termStart = findTerminatorStart(buf, start + 1, end, isTwoByte)
    val desc = decodeId3String(enc, buf, start + 1, termStart - (start + 1))
    val valueStart = termStart + if (isTwoByte) 2 else 1
    val value = if (valueStart < end) {
        decodeId3String(enc, buf, valueStart, end - valueStart)
    } else ""
    return desc to value
}

internal fun LocalAudioMetadataParser.decodeId3ApicFrame(payload: ByteArray): Pair<Int, ByteArray?> =
    decodeId3ApicFrameSlice(payload, 0, payload.size)

private fun LocalAudioMetadataParser.decodeId3ApicFrameSlice(buf: ByteArray, start: Int, end: Int): Pair<Int, ByteArray?> {
    if (end - start < 8) return 0 to null
    val enc = buf[start].toInt() and 0xFF
    val mimeEnd = findTerminatorEnd(buf, start + 1, end, isDoubleByte = false)
    if (mimeEnd >= end) return 0 to null
    val picType = buf[mimeEnd].toInt() and 0xFF
    val descEnd = findTerminatorEnd(buf, mimeEnd + 1, end, isDoubleByte = (enc == 1 || enc == 2))
    if (descEnd >= end) return picType to null
    return picType to buf.copyOfRange(descEnd, end)
}

internal fun LocalAudioMetadataParser.decodeId3PicV22(payload: ByteArray): Pair<Int, ByteArray?> =
    decodeId3PicV22Slice(payload, 0, payload.size)

private fun LocalAudioMetadataParser.decodeId3PicV22Slice(buf: ByteArray, start: Int, end: Int): Pair<Int, ByteArray?> {
    if (end - start < 7) return 0 to null
    val enc = buf[start].toInt() and 0xFF
    val picType = buf[start + 4].toInt() and 0xFF
    val descEnd = findTerminatorEnd(buf, start + 5, end, isDoubleByte = (enc == 1 || enc == 2))
    if (descEnd >= end) return picType to null
    return picType to buf.copyOfRange(descEnd, end)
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
    while (len - i >= 4) {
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
                    if (len - xingOffset >= 12 &&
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
