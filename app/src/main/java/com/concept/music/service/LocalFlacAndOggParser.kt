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
// 1. FLAC 流式解析器（STREAMINFO + VORBIS_COMMENT + PICTURE）
// =========================================================================

internal fun LocalAudioMetadataParser.parseFlacStream(stream: InputStream, fileSizeBytes: Long): ParsedLocalAudioMetadata {
    val magic = ByteArray(4)
    if (readUpTo(stream, magic, 0, 4) < 4 || !matchAscii(magic, 0, "fLaC")) {
        return ParsedLocalAudioMetadata(format = "FLAC")
    }

    var sampleRate = 0
    var bitDepth = 0
    var durationMs = 0L
    var title = ""
    val artistList = mutableListOf<String>()
    var albumArtist = ""
    var album = ""
    var year = ""
    var lyric = ""
    var coverBytes: ByteArray? = null
    var coverIsFront = false

    var isLast = false
    val header = ByteArray(4)
    var blockGuard = 0

    while (!isLast && blockGuard++ < 64) {
        if (readUpTo(stream, header, 0, 4) < 4) break
        val b0 = header[0].toInt() and 0xFF
        isLast = (b0 and 0x80) != 0
        val blockType = b0 and 0x7F
        val length = ((header[1].toInt() and 0xFF) shl 16) or
            ((header[2].toInt() and 0xFF) shl 8) or
            (header[3].toInt() and 0xFF)

        if (length < 0) break

        when (blockType) {
            0 -> { // STREAMINFO
                if (length in 18..1024) {
                    val buf = readExactBytes(stream, length) ?: break
                    sampleRate = ((buf[10].toInt() and 0xFF) shl 12) or
                        ((buf[11].toInt() and 0xFF) shl 4) or
                        ((buf[12].toInt() and 0xF0) ushr 4)
                    bitDepth = (((buf[12].toInt() and 0x01) shl 4) or
                        ((buf[13].toInt() and 0xF0) ushr 4)) + 1
                    val totalSamples = (((buf[13].toInt() and 0x0F).toLong() shl 32) or
                        ((buf[14].toInt() and 0xFF).toLong() shl 24) or
                        ((buf[15].toInt() and 0xFF).toLong() shl 16) or
                        ((buf[16].toInt() and 0xFF).toLong() shl 8) or
                        (buf[17].toInt() and 0xFF).toLong())
                    if (sampleRate > 0 && totalSamples > 0L) {
                        durationMs = (totalSamples * 1000L) / sampleRate.toLong()
                    }
                } else {
                    skipFully(stream, length.toLong())
                }
            }
            4 -> { // VORBIS_COMMENT
                if (length <= MAX_TEXT_METADATA_BYTES) {
                    val buf = readExactBytes(stream, length) ?: break
                    val comments = parseVorbisCommentBytes(buf)
                    title = comments.title.ifBlank { title }
                    artistList.addAll(comments.artists)
                    albumArtist = comments.albumArtist.ifBlank { albumArtist }
                    album = comments.album.ifBlank { album }
                    year = comments.year.ifBlank { year }
                    if (lyric.isBlank() && comments.lyric.isNotBlank()) {
                        lyric = comments.lyric
                    }
                    if (coverBytes == null && comments.pictureBytes != null) {
                        coverBytes = comments.pictureBytes
                    }
                } else {
                    skipFully(stream, length.toLong())
                }
            }
            6 -> { // PICTURE
                if (length in 32..MAX_COVER_BYTES && !coverIsFront) {
                    val buf = readExactBytes(stream, length) ?: break
                    val (picType, imgBytes) = parseFlacPictureBlock(buf)
                    if (imgBytes != null && imgBytes.isNotEmpty()) {
                        if (picType == 3 || coverBytes == null) {
                            coverBytes = imgBytes
                            if (picType == 3) coverIsFront = true
                        }
                    }
                } else {
                    skipFully(stream, length.toLong())
                }
            }
            else -> {
                skipFully(stream, length.toLong())
            }
        }
    }

    val combinedArtist = artistList.distinct().joinToString(" / ").ifBlank { albumArtist }
    val bitrateKbps = if (durationMs > 1000L && fileSizeBytes > 0L) {
        ((fileSizeBytes * 8L) / durationMs).toInt()
    } else 0

    return ParsedLocalAudioMetadata(
        title = title,
        artist = combinedArtist,
        album = album,
        year = year,
        format = "FLAC",
        sampleRateHz = sampleRate,
        bitDepth = bitDepth,
        bitrateKbps = bitrateKbps,
        durationMs = durationMs,
        embeddedLyric = lyric,
        coverBytes = coverBytes
    )
}

internal data class VorbisParsed(
    val title: String = "",
    val artists: List<String> = emptyList(),
    val albumArtist: String = "",
    val album: String = "",
    val year: String = "",
    val lyric: String = "",
    val pictureBytes: ByteArray? = null
)

internal fun LocalAudioMetadataParser.parseVorbisCommentBytes(buf: ByteArray): VorbisParsed {
    if (buf.size < 8) return VorbisParsed()
    var pos = 0
    val vendorLen = readInt32LE(buf, pos)
    pos += 4
    if (vendorLen < 0 || pos + vendorLen + 4 > buf.size) return VorbisParsed()
    pos += vendorLen
    val count = readInt32LE(buf, pos).coerceIn(0, 4096)
    pos += 4

    var title = ""
    val artists = mutableListOf<String>()
    var albumArtist = ""
    var album = ""
    var year = ""
    var lyric = ""
    var picBytes: ByteArray? = null

    for (i in 0 until count) {
        if (pos + 4 > buf.size) break
        val len = readInt32LE(buf, pos)
        pos += 4
        if (len < 0 || pos + len > buf.size) break
        val entry = String(buf, pos, len, Charsets.UTF_8)
        pos += len
        val eqIdx = entry.indexOf('=')
        if (eqIdx <= 0) continue
        val key = entry.substring(0, eqIdx).trim().uppercase(Locale.ROOT)
        val value = entry.substring(eqIdx + 1).trim()
        if (value.isBlank()) continue
        when (key) {
            "TITLE" -> if (title.isBlank()) title = value
            "ARTIST" -> artists.add(value)
            "ALBUMARTIST", "ALBUM ARTIST" -> if (albumArtist.isBlank()) albumArtist = value
            "ALBUM" -> if (album.isBlank()) album = value
            "DATE", "YEAR" -> if (year.isBlank()) year = value
            "LYRICS", "UNSYNCEDLYRICS", "SYNCEDLYRICS", "LYRIC" -> {
                if (lyric.isBlank() || (value.contains("[0") && !lyric.contains("[0"))) {
                    lyric = value
                }
            }
            "METADATA_BLOCK_PICTURE" -> {
                if (picBytes == null && value.length <= MAX_COVER_BYTES * 4 / 3) {
                    runCatching {
                        val raw = Base64.getMimeDecoder().decode(value)
                        picBytes = parseFlacPictureBlock(raw).second
                    }
                }
            }
        }
    }
    return VorbisParsed(title, artists, albumArtist, album, year, lyric, picBytes)
}

internal fun LocalAudioMetadataParser.parseFlacPictureBlock(buf: ByteArray): Pair<Int, ByteArray?> {
    if (buf.size < 32) return 0 to null
    var pos = 0
    val picType = readInt32BE(buf, pos); pos += 4
    val mimeLen = readInt32BE(buf, pos); pos += 4
    if (mimeLen < 0 || pos + mimeLen + 4 > buf.size) return picType to null
    pos += mimeLen
    val descLen = readInt32BE(buf, pos); pos += 4
    if (descLen < 0 || pos + descLen + 20 > buf.size) return picType to null
    pos += descLen
    pos += 16 // width, height, depth, indexed colors
    val dataLen = readInt32BE(buf, pos); pos += 4
    if (dataLen <= 0 || dataLen > MAX_COVER_BYTES || pos + dataLen > buf.size) return picType to null
    return picType to buf.copyOfRange(pos, pos + dataLen)
}


// =========================================================================
// 5. 裸 AAC (ADTS) & OGG (Vorbis / Opus) 解析器
// =========================================================================

internal fun LocalAudioMetadataParser.parseAdtsAacStream(stream: InputStream, fileSizeBytes: Long): ParsedLocalAudioMetadata {
    val srTable = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)
    val buf = ByteArray(16 * 1024)
    val n = readUpTo(stream, buf, 0, buf.size)
    var sr = 0
    for (i in 0 until n - 6) {
        val b0 = buf[i].toInt() and 0xFF
        val b1 = buf[i + 1].toInt() and 0xFF
        if (b0 == 0xFF && (b1 and 0xF0) == 0xF0) {
            val srIdx = (buf[i + 2].toInt() ushr 2) and 0x0F
            if (srIdx in srTable.indices) {
                sr = srTable[srIdx]
                break
            }
        }
    }
    return ParsedLocalAudioMetadata(format = "AAC", sampleRateHz = sr)
}

internal fun LocalAudioMetadataParser.parseOggStream(stream: InputStream, fileSizeBytes: Long): ParsedLocalAudioMetadata {
    val buf = ByteArray(256 * 1024)
    val n = readUpTo(stream, buf, 0, buf.size)
    if (n < 32) return ParsedLocalAudioMetadata(format = "OGG")

    // 拼接前若干个 Ogg 页面负载，查找 Vorbis / Opus 头和评论块
    val packets = ByteArrayOutputStream()
    var pos = 0
    var pageCount = 0
    while (pos + 27 <= n && pageCount++ < 16) {
        if (!matchAscii(buf, pos, "OggS")) break
        val segCount = buf[pos + 26].toInt() and 0xFF
        val segTableStart = pos + 27
        if (segTableStart + segCount > n) break
        var bodyLen = 0
        for (s in 0 until segCount) {
            bodyLen += buf[segTableStart + s].toInt() and 0xFF
        }
        val bodyStart = segTableStart + segCount
        if (bodyStart + bodyLen > n) break
        packets.write(buf, bodyStart, bodyLen)
        pos = bodyStart + bodyLen
    }

    val combined = packets.toByteArray()
    var sampleRate = 0
    var format = "OGG"
    var comments = VorbisParsed()

    val vorbisIdIdx = indexOfBytes(combined, byteArrayOf(1, 'v'.code.toByte(), 'o'.code.toByte(), 'r'.code.toByte(), 'b'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte()))
    if (vorbisIdIdx >= 0 && vorbisIdIdx + 16 <= combined.size) {
        sampleRate = readInt32LE(combined, vorbisIdIdx + 12)
    }
    val opusHeadIdx = indexOfBytes(combined, "OpusHead".toByteArray(Charsets.ISO_8859_1))
    if (opusHeadIdx >= 0) {
        format = "OPUS"
        sampleRate = 48000
    }

    val vorbisCommentIdx = indexOfBytes(combined, byteArrayOf(3, 'v'.code.toByte(), 'o'.code.toByte(), 'r'.code.toByte(), 'b'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte()))
    val opusTagsIdx = indexOfBytes(combined, "OpusTags".toByteArray(Charsets.ISO_8859_1))
    when {
        vorbisCommentIdx >= 0 && vorbisCommentIdx + 15 <= combined.size -> {
            comments = parseVorbisCommentBytes(combined.copyOfRange(vorbisCommentIdx + 7, combined.size))
        }
        opusTagsIdx >= 0 && opusTagsIdx + 16 <= combined.size -> {
            comments = parseVorbisCommentBytes(combined.copyOfRange(opusTagsIdx + 8, combined.size))
        }
    }

    return ParsedLocalAudioMetadata(
        title = comments.title,
        artist = comments.artists.distinct().joinToString(" / ").ifBlank { comments.albumArtist },
        album = comments.album,
        year = comments.year,
        format = format,
        sampleRateHz = sampleRate,
        embeddedLyric = comments.lyric,
        coverBytes = comments.pictureBytes
    )
}
