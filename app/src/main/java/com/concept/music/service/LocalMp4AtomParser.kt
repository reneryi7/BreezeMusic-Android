package com.concept.music.service

import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.math.min

// =========================================================================
// 4. M4A / MP4 / ALAC / AAC (ISO BMFF Atom 解析器)
// =========================================================================

private const val MAX_ATOM_ITERATIONS = 4096

internal class Mp4Collector {
    var title: String = ""
    var artist: String = ""
    var albumArtist: String = ""
    var album: String = ""
    var year: String = ""
    var lyric: String = ""
    var coverBytes: ByteArray? = null
    var format: String = "AAC"
    var sampleRateHz: Int = 0
    var bitDepth: Int = 0
    var durationMs: Long = 0L
}

internal fun LocalAudioMetadataParser.parseMp4Stream(
    stream: InputStream,
    fileSizeBytes: Long,
    ext: String
): ParsedLocalAudioMetadata {
    val collector = Mp4Collector()
    if (ext == "alac") collector.format = "ALAC"

    val boxHeader = ByteArray(8)
    var guard = 0
    while (guard++ < 128) {
        if (readUpTo(stream, boxHeader, 0, 8) < 8) break
        var size = readUInt32BE(boxHeader, 0)
        val type = String(boxHeader, 4, 4, Charsets.ISO_8859_1)
        var headerSize = 8L
        if (size == 1L) {
            val extSizeBuf = ByteArray(8)
            if (readUpTo(stream, extSizeBuf, 0, 8) < 8) break
            size = readInt64BE(extSizeBuf, 0)
            headerSize = 16L
        } else if (size == 0L) {
            break
        }
        if (size < headerSize) break
        val payloadSize = size - headerSize
        if (payloadSize < 0L) break

        if (type == "moov" && payloadSize <= MAX_MP4_CONTAINER_BYTES.toLong()) {
            val moovBytes = readExactBytes(stream, payloadSize.toInt()) ?: break
            walkMp4Atoms(moovBytes, 0, moovBytes.size, collector, depth = 0)
            break // moov 包含全部轨道参数与元数据，解析完立即停止，跳过庞大 mdat
        } else {
            if (fileSizeBytes > 0L && payloadSize > fileSizeBytes) break
            skipFully(stream, payloadSize)
        }
    }

    val bitrateKbps = if (collector.durationMs > 1000L && fileSizeBytes > 0L) {
        ((fileSizeBytes * 8L) / collector.durationMs).toInt()
    } else 0

    return ParsedLocalAudioMetadata(
        title = collector.title,
        artist = collector.artist.ifBlank { collector.albumArtist },
        album = collector.album,
        year = collector.year,
        format = collector.format,
        sampleRateHz = collector.sampleRateHz,
        bitDepth = collector.bitDepth,
        bitrateKbps = bitrateKbps,
        durationMs = collector.durationMs,
        embeddedLyric = collector.lyric,
        coverBytes = collector.coverBytes,
        containerMetadataParsed = true
    )
}

internal fun LocalAudioMetadataParser.walkMp4Atoms(
    buf: ByteArray,
    start: Int,
    end: Int,
    out: Mp4Collector,
    depth: Int
) {
    if (depth > 12 || start < 0 || end > buf.size || start >= end) return
    var pos = start
    var iterations = 0
    while (end - pos >= 8 && iterations++ < MAX_ATOM_ITERATIONS) {
        var size = readUInt32BE(buf, pos)
        val type = String(buf, pos + 4, 4, Charsets.ISO_8859_1)
        var headerLen = 8
        if (size == 1L) {
            if (end - pos < 16) break
            size = readInt64BE(buf, pos + 8)
            headerLen = 16
        } else if (size == 0L) {
            size = (end - pos).toLong()
        }
        if (size < headerLen.toLong() || size > (end - pos).toLong()) break
        val atomEnd = (pos.toLong() + size).toInt()
        if (atomEnd <= pos || atomEnd > end) break
        val contentStart = pos + headerLen

        when (type) {
            "trak", "mdia", "minf", "stbl", "udta" -> {
                walkMp4Atoms(buf, contentStart, atomEnd, out, depth + 1)
            }
            "meta" -> {
                // MP4 meta box has 4-byte fullbox version/flags before child atoms
                if (atomEnd - contentStart >= 4) {
                    walkMp4Atoms(buf, contentStart + 4, atomEnd, out, depth + 1)
                }
            }
            "mvhd" -> {
                parseMp4Mvhd(buf, contentStart, atomEnd, out)
            }
            "stsd" -> {
                parseMp4Stsd(buf, contentStart, atomEnd, out)
            }
            "ilst" -> {
                parseMp4Ilst(buf, contentStart, atomEnd, out)
            }
        }
        pos = atomEnd
    }
}

internal fun LocalAudioMetadataParser.parseMp4Mvhd(buf: ByteArray, start: Int, end: Int, out: Mp4Collector) {
    if (start < 0 || end > buf.size || end - start < 20) return
    val version = buf[start].toInt() and 0xFF
    val (timescale, duration) = if (version == 1 && end - start >= 32) {
        val ts = readUInt32BE(buf, start + 20)
        val dur = readInt64BE(buf, start + 24)
        ts to dur
    } else if (end - start >= 20) {
        val ts = readUInt32BE(buf, start + 12)
        val dur = readUInt32BE(buf, start + 16)
        ts to dur
    } else 0L to 0L
    if (timescale > 0L && duration > 0L) {
        out.durationMs = if (duration <= Long.MAX_VALUE / 1000L) {
            (duration * 1000L) / timescale
        } else {
            (duration / timescale) * 1000L
        }
    }
}

internal fun LocalAudioMetadataParser.parseMp4Stsd(buf: ByteArray, start: Int, end: Int, out: Mp4Collector) {
    if (start < 0 || end > buf.size || end - start < 16) return
    // 4B version/flags + 4B entryCount
    var pos = start + 8
    val entryCount = readUInt32BE(buf, start + 4).coerceAtMost(8L).toInt()
    for (i in 0 until entryCount) {
        if (end - pos < 8) break
        val entrySize = readUInt32BE(buf, pos)
        if (entrySize < 8L || entrySize > (end - pos).toLong()) break
        val entryEnd = (pos.toLong() + entrySize).toInt()
        if (entryEnd <= pos || entryEnd > end) break
        val codec = String(buf, pos + 4, 4, Charsets.ISO_8859_1)
        when (codec) {
            "alac" -> {
                out.format = "ALAC"
                // AudioSampleEntry: offset 18 = sampleSize(16b) at entry pos+26, offset 24 = sampleRate(16.16) at pos+32
                if (entryEnd - pos >= 36) {
                    val headerSampleSize = readUInt16BE(buf, pos + 26)
                    val headerSr = readUInt16BE(buf, pos + 32)
                    if (headerSr > 0) out.sampleRateHz = headerSr
                    if (headerSampleSize > 0) out.bitDepth = headerSampleSize
                }
                // Parse nested "alac" magic cookie atom inside sample entry (offset +36)
                var subPos = pos + 36
                var subIter = 0
                while (entryEnd - subPos >= 8 && subIter++ < MAX_ATOM_ITERATIONS) {
                    val subSize = readUInt32BE(buf, subPos)
                    if (subSize < 8L || subSize > (entryEnd - subPos).toLong()) break
                    val subEnd = (subPos.toLong() + subSize).toInt()
                    if (subEnd <= subPos || subEnd > entryEnd) break
                    val subType = String(buf, subPos + 4, 4, Charsets.ISO_8859_1)
                    if (subType == "alac" && subEnd - subPos >= 36) {
                        // 4B size + 4B 'alac' + 4B version/flags + 24B ALACSpecificConfig:
                        // config[5] = bitDepth, config[20..23] = sampleRate (32-bit BE)
                        val cfgStart = subPos + 12
                        val cfgBitDepth = buf[cfgStart + 5].toInt() and 0xFF
                        val cfgSampleRateLong = readUInt32BE(buf, cfgStart + 20)
                        if (cfgBitDepth in 8..32) out.bitDepth = cfgBitDepth
                        if (cfgSampleRateLong in 8_000L..768_000L) out.sampleRateHz = cfgSampleRateLong.toInt()
                    }
                    subPos = subEnd
                }
            }
            "mp4a" -> {
                if (out.format != "ALAC") out.format = "AAC"
                if (entryEnd - pos >= 36) {
                    val headerSr = readUInt16BE(buf, pos + 32)
                    if (headerSr > 0 && out.sampleRateHz == 0) out.sampleRateHz = headerSr
                }
            }
            "fLaC" -> {
                out.format = "FLAC"
                if (entryEnd - pos >= 36) {
                    val headerSr = readUInt16BE(buf, pos + 32)
                    if (headerSr > 0 && out.sampleRateHz == 0) out.sampleRateHz = headerSr
                }
            }
        }
        pos = entryEnd
    }
}

internal fun LocalAudioMetadataParser.parseMp4Ilst(buf: ByteArray, start: Int, end: Int, out: Mp4Collector) {
    if (start < 0 || end > buf.size || start >= end) return
    var pos = start
    var iterations = 0
    while (end - pos >= 8 && iterations++ < MAX_ATOM_ITERATIONS) {
        val itemSize = readUInt32BE(buf, pos)
        if (itemSize < 8L || itemSize > (end - pos).toLong()) break
        val itemEnd = (pos.toLong() + itemSize).toInt()
        if (itemEnd <= pos || itemEnd > end) break
        val b0 = buf[pos + 4].toInt() and 0xFF
        val type3 = String(buf, pos + 5, 3, Charsets.ISO_8859_1)
        val fullType = String(buf, pos + 4, 4, Charsets.ISO_8859_1)

        // Find child 'data' atom
        val dataBytes = findMp4ChildDataAtom(buf, pos + 8, itemEnd)
        if (dataBytes != null && dataBytes.isNotEmpty()) {
            when {
                b0 == 0xA9 && type3 == "nam" -> if (out.title.isBlank()) out.title = decodeSmartTextBytes(dataBytes).trim()
                b0 == 0xA9 && type3 == "ART" -> if (out.artist.isBlank()) out.artist = decodeSmartTextBytes(dataBytes).trim()
                fullType == "aART" -> if (out.albumArtist.isBlank()) out.albumArtist = decodeSmartTextBytes(dataBytes).trim()
                b0 == 0xA9 && type3 == "alb" -> if (out.album.isBlank()) out.album = decodeSmartTextBytes(dataBytes).trim()
                b0 == 0xA9 && type3 == "day" -> if (out.year.isBlank()) out.year = decodeSmartTextBytes(dataBytes).trim()
                b0 == 0xA9 && type3 == "lyr" -> if (out.lyric.isBlank()) out.lyric = decodeSmartTextBytes(dataBytes).trim()
                fullType == "covr" -> if (out.coverBytes == null && dataBytes.size <= MAX_COVER_BYTES) out.coverBytes = dataBytes
            }
        }
        pos = itemEnd
    }
}

internal fun LocalAudioMetadataParser.findMp4ChildDataAtom(buf: ByteArray, start: Int, end: Int): ByteArray? {
    if (start < 0 || end > buf.size || start >= end) return null
    var pos = start
    var iterations = 0
    while (end - pos >= 8 && iterations++ < MAX_ATOM_ITERATIONS) {
        val size = readUInt32BE(buf, pos)
        if (size < 8L || size > (end - pos).toLong()) break
        val childEnd = (pos.toLong() + size).toInt()
        if (childEnd <= pos || childEnd > end) break
        val type = String(buf, pos + 4, 4, Charsets.ISO_8859_1)
        if (type == "data" && childEnd - pos >= 16) {
            return buf.copyOfRange(pos + 16, childEnd)
        }
        pos = childEnd
    }
    return null
}

// =========================================================================
// 底层字节与流辅助工具
// =========================================================================

internal fun LocalAudioMetadataParser.readUpTo(stream: InputStream, dst: ByteArray, offset: Int, length: Int): Int {
    var total = 0
    while (total < length) {
        val read = stream.read(dst, offset + total, length - total)
        if (read <= 0) break
        total += read
    }
    return total
}

internal fun LocalAudioMetadataParser.readExactBytes(stream: InputStream, length: Int): ByteArray? {
    if (length < 0) return null
    val out = ByteArray(length)
    val got = readUpTo(stream, out, 0, length)
    return if (got == length) out else null
}

private val SKIP_SCRATCH_TL: ThreadLocal<ByteArray> = ThreadLocal.withInitial { ByteArray(8192) }

internal fun LocalAudioMetadataParser.skipFully(stream: InputStream, bytesToSkip: Long) {
    var remaining = bytesToSkip
    val scratch = SKIP_SCRATCH_TL.get()!!
    while (remaining > 0L) {
        val skipped = stream.skip(remaining)
        if (skipped > 0L) {
            remaining -= skipped
        } else {
            val r = stream.read(scratch, 0, min(scratch.size.toLong(), remaining).toInt())
            if (r <= 0) break
            remaining -= r.toLong()
        }
    }
}

internal fun LocalAudioMetadataParser.matchAscii(buf: ByteArray, offset: Int, text: String): Boolean {
    if (offset < 0 || text.length > buf.size - offset) return false
    for (i in text.indices) {
        if (buf[offset + i].toInt().toChar() != text[i]) return false
    }
    return true
}

internal fun LocalAudioMetadataParser.isValidSynchsafe32(buf: ByteArray, offset: Int): Boolean {
    if (offset < 0 || buf.size - offset < 4) return false
    return ((buf[offset].toInt() or buf[offset + 1].toInt() or buf[offset + 2].toInt() or buf[offset + 3].toInt()) and 0x80) == 0
}

internal fun LocalAudioMetadataParser.decodeSynchsafe32(buf: ByteArray, offset: Int): Int {
    return ((buf[offset].toInt() and 0x7F) shl 21) or
        ((buf[offset + 1].toInt() and 0x7F) shl 14) or
        ((buf[offset + 2].toInt() and 0x7F) shl 7) or
        (buf[offset + 3].toInt() and 0x7F)
}

internal fun LocalAudioMetadataParser.hasUnsyncMarker(src: ByteArray, start: Int, end: Int): Boolean {
    val limit = end - 1
    var i = start
    while (i < limit) {
        if (src[i] == 0xFF.toByte() && src[i + 1] == 0x00.toByte()) return true
        i++
    }
    return false
}

internal fun LocalAudioMetadataParser.removeUnsynchronization(src: ByteArray, start: Int, end: Int): ByteArray {
    val len = (end - start).coerceAtLeast(0)
    if (len == 0) return ByteArray(0)
    if (!hasUnsyncMarker(src, start, end)) return src.copyOfRange(start, end)
    // 无锁裸数组紧凑拷贝，避免 ByteArrayOutputStream.write(int) 百万次 synchronized 锁开销
    val out = ByteArray(len)
    var i = start
    var outPos = 0
    while (i < end) {
        val b = src[i]
        out[outPos++] = b
        if (b == 0xFF.toByte() && i + 1 < end && src[i + 1] == 0x00.toByte()) {
            i += 2
        } else {
            i++
        }
    }
    return if (outPos == out.size) out else out.copyOf(outPos)
}

internal fun LocalAudioMetadataParser.findTerminatorStart(buf: ByteArray, start: Int, isDoubleByte: Boolean): Int =
    findTerminatorStart(buf, start, buf.size, isDoubleByte)

internal fun LocalAudioMetadataParser.findTerminatorStart(buf: ByteArray, start: Int, end: Int, isDoubleByte: Boolean): Int {
    val limit = min(end, buf.size)
    if (!isDoubleByte) {
        for (i in start until limit) {
            if (buf[i] == 0.toByte()) return i
        }
        return limit
    }
    var i = start
    while (i + 1 < limit) {
        if (buf[i] == 0.toByte() && buf[i + 1] == 0.toByte()) return i
        i += 2
    }
    return limit
}

internal fun LocalAudioMetadataParser.findTerminatorEnd(buf: ByteArray, start: Int, isDoubleByte: Boolean): Int =
    findTerminatorEnd(buf, start, buf.size, isDoubleByte)

internal fun LocalAudioMetadataParser.findTerminatorEnd(buf: ByteArray, start: Int, end: Int, isDoubleByte: Boolean): Int {
    val limit = min(end, buf.size)
    val termStart = findTerminatorStart(buf, start, limit, isDoubleByte)
    return min(limit, termStart + if (isDoubleByte) 2 else 1)
}

internal fun LocalAudioMetadataParser.indexOfBytes(haystack: ByteArray, needle: ByteArray): Int {
    if (needle.isEmpty() || haystack.size < needle.size) return -1
    outer@ for (i in 0..(haystack.size - needle.size)) {
        for (j in needle.indices) {
            if (haystack[i + j] != needle[j]) continue@outer
        }
        return i
    }
    return -1
}

internal fun LocalAudioMetadataParser.readUInt16LE(b: ByteArray, o: Int): Int =
    (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

internal fun LocalAudioMetadataParser.readUInt16BE(b: ByteArray, o: Int): Int =
    ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)

internal fun LocalAudioMetadataParser.readInt32LE(b: ByteArray, o: Int): Int =
    (b[o].toInt() and 0xFF) or
        ((b[o + 1].toInt() and 0xFF) shl 8) or
        ((b[o + 2].toInt() and 0xFF) shl 16) or
        ((b[o + 3].toInt() and 0xFF) shl 24)

internal fun LocalAudioMetadataParser.readUInt32LE(b: ByteArray, o: Int): Long = readInt32LE(b, o).toLong() and 0xFFFFFFFFL

internal fun LocalAudioMetadataParser.readInt32BE(b: ByteArray, o: Int): Int =
    ((b[o].toInt() and 0xFF) shl 24) or
        ((b[o + 1].toInt() and 0xFF) shl 16) or
        ((b[o + 2].toInt() and 0xFF) shl 8) or
        (b[o + 3].toInt() and 0xFF)

internal fun LocalAudioMetadataParser.readUInt32BE(b: ByteArray, o: Int): Long = readInt32BE(b, o).toLong() and 0xFFFFFFFFL

internal fun LocalAudioMetadataParser.readInt64BE(b: ByteArray, o: Int): Long {
    var r = 0L
    for (i in 0 until 8) {
        r = (r shl 8) or (b[o + i].toLong() and 0xFFL)
    }
    return r
}
