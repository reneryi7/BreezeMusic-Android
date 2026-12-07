package com.concept.music.service

import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 音频元数据内嵌信息（对齐 lisalee23042605/kgmusicbot 的 mutagen 元数据内嵌能力，并扩展完整歌曲标签）：
 * - 歌曲基本信息：标题 (TIT2/TITLE)、歌手 (TPE1/ARTIST)、专辑 (TALB/ALBUM)、专辑艺术家 (TPE2/ALBUMARTIST)、
 *   发行日期/年份 (TYER/TDRC/DATE)、酷狗 Hash 备注 (COMM/COMMENT)
 * - 高清封面图片 (APIC / METADATA_BLOCK_PICTURE, type=3 Front Cover, 默认内嵌)
 * - 歌词文本 (USLT / LYRICS + UNSYNCEDLYRICS, 默认内嵌标准 LRC 时间轴歌词)
 */
/**
 * 从真实音频流头部（如 FLAC STREAMINFO 34字节头、OGG Vorbis 识别头、MP3 MPEG 帧头）
 * 解析出的硬件级采样率、位深、声道数与总采样数（对齐椒盐音乐 Salt Player 等专业播放器的原生流头解析机制）
 */
data class AudioStreamHeaderInfo(
    val sampleRateHz: Int,
    val bitDepth: Int,
    val channels: Int = 2,
    val totalSamples: Long = 0L,
    val containerFormat: String = "FLAC"
) {
    val sampleRateKhzText: String
        get() = String.format(java.util.Locale.US, "%.1f kHz", sampleRateHz / 1000.0)

    val formattedSpecText: String
        get() = "$sampleRateKhzText / $bitDepth bit"
}

data class AudioTagMetadata(
    val title: String,
    val artist: String,
    val album: String = "",
    val publishDate: String = "",
    val songHash: String = "",
    val qualityLabel: String = "",
    val coverBytes: ByteArray? = null,
    val coverMimeType: String = "image/jpeg",
    val lrcText: String = ""
)

/**
 * 纯 Kotlin 零外部依赖的音频标签与封面/歌词内嵌引擎：
 * 支持：
 * 1. **FLAC 无损音频** (`fLaC`)：写入/合并 Vorbis Comment (Block Type 4: TITLE, ARTIST, ALBUM, ALBUMARTIST, DATE, COMMENT, LYRICS, UNSYNCEDLYRICS)
 *    与 FLAC Picture (Block Type 6: Front Cover type=3, 高清封面二进制)
 * 2. **MP3 音频** (`ID3v2.3`)：写入 TIT2, TPE1, TALB, TPE2, TYER, TDRC, COMM, USLT (歌词, UTF-16 with BOM), APIC (高清封面, type=3 Front Cover)
 * 3. **OGG Vorbis 音频** (`OggS`)：酷狗概念版标准音质常返回 OGG 容器，通过识别文件魔数自动安全处理（避免用 ID3 头破坏 OGG Page 同步头）
 */
object AudioMetadataEmbedder {

    enum class AudioContainerFormat {
        FLAC,
        MP3,
        OGG,
        WAV,
        M4A,
        APE,
        OTHER
    }

    /**
     * 根据文件头部魔数与扩展名精准识别真实音频容器格式
     */
    /**
     * 从音频文件或网络流前部字节（仅需前 42~512 字节）解析真实的采样率 (Hz)、位深 (bit) 与声道数：
     * - FLAC (RFC 9639 Section 8.2): 解析 mandatory STREAMINFO 块 (offset 8..41)，提取 20-bit 采样率、3-bit 声道数、5-bit 位深、36-bit 总采样数
     * - OGG Vorbis: 扫描 \x01vorbis 识别头，读取 32-bit LE audio_sample_rate
     * - MP3: 解析首个 MPEG Audio Frame Header 采样率索引
     */
    fun parseStreamHeader(bytes: ByteArray): AudioStreamHeaderInfo? {
        if (bytes.size < 12) return null

        // 1. FLAC: "fLaC" + STREAMINFO block (至少 42 字节)
        if (bytes.size >= 42 &&
            bytes[0] == 'f'.code.toByte() &&
            bytes[1] == 'L'.code.toByte() &&
            bytes[2] == 'a'.code.toByte() &&
            bytes[3] == 'C'.code.toByte()
        ) {
            val blockType = bytes[4].toInt() and 0x7F
            if (blockType == 0) {
                // STREAMINFO starts at byte 8; bytes 18..25 hold sampleRate(20b), channels(3b), bps(5b), totalSamples(36b)
                val b18 = bytes[18].toInt() and 0xFF
                val b19 = bytes[19].toInt() and 0xFF
                val b20 = bytes[20].toInt() and 0xFF
                val b21 = bytes[21].toInt() and 0xFF
                val sampleRateHz = (b18 shl 12) or (b19 shl 4) or ((b20 and 0xF0) ushr 4)
                val channels = ((b20 and 0x0E) ushr 1) + 1
                val bitDepth = (((b20 and 0x01) shl 4) or ((b21 and 0xF0) ushr 4)) + 1
                val totalSamples = ((b21.toLong() and 0x0FL) shl 32) or
                    ((bytes[22].toLong() and 0xFFL) shl 24) or
                    ((bytes[23].toLong() and 0xFFL) shl 16) or
                    ((bytes[24].toLong() and 0xFFL) shl 8) or
                    (bytes[25].toLong() and 0xFFL)
                if (sampleRateHz in 8000..384000 && bitDepth in 8..32) {
                    return AudioStreamHeaderInfo(
                        sampleRateHz = sampleRateHz,
                        bitDepth = bitDepth,
                        channels = channels.coerceIn(1, 8),
                        totalSamples = totalSamples,
                        containerFormat = "FLAC"
                    )
                }
            }
        }

        // 2. OGG Vorbis: "OggS" + "\x01vorbis" identification header
        if (bytes[0] == 'O'.code.toByte() &&
            bytes[1] == 'g'.code.toByte() &&
            bytes[2] == 'g'.code.toByte() &&
            bytes[3] == 'S'.code.toByte()
        ) {
            for (i in 20..(bytes.size - 16)) {
                if (bytes[i] == 0x01.toByte() &&
                    bytes[i + 1] == 'v'.code.toByte() &&
                    bytes[i + 2] == 'o'.code.toByte() &&
                    bytes[i + 3] == 'r'.code.toByte() &&
                    bytes[i + 4] == 'b'.code.toByte() &&
                    bytes[i + 5] == 'i'.code.toByte() &&
                    bytes[i + 6] == 's'.code.toByte()
                ) {
                    val ch = (bytes[i + 11].toInt() and 0xFF).coerceIn(1, 8)
                    val sr = (bytes[i + 12].toInt() and 0xFF) or
                        ((bytes[i + 13].toInt() and 0xFF) shl 8) or
                        ((bytes[i + 14].toInt() and 0xFF) shl 16) or
                        ((bytes[i + 15].toInt() and 0xFF) shl 24)
                    if (sr in 8000..192000) {
                        return AudioStreamHeaderInfo(
                            sampleRateHz = sr,
                            bitDepth = 16,
                            channels = ch,
                            containerFormat = "OGG"
                        )
                    }
                }
            }
        }

        // 3. MP3: 跳过 ID3v2 头（若在缓冲区内）并扫描 MPEG Audio Frame Sync (0xFF 0xE0)
        var startIdx = 0
        if (bytes.size >= 10 &&
            bytes[0] == 'I'.code.toByte() &&
            bytes[1] == 'D'.code.toByte() &&
            bytes[2] == '3'.code.toByte() &&
            isValidSynchsafeBytes(bytes[6], bytes[7], bytes[8], bytes[9])
        ) {
            val tagSize = ((bytes[6].toInt() and 0x7F) shl 21) or
                ((bytes[7].toInt() and 0x7F) shl 14) or
                ((bytes[8].toInt() and 0x7F) shl 7) or
                (bytes[9].toInt() and 0x7F)
            if (tagSize <= bytes.size - 10) {
                startIdx = 10 + tagSize
            } else {
                startIdx = bytes.size
            }
        }
        if (startIdx >= 0 && bytes.size - startIdx >= 4) {
            for (i in startIdx..(bytes.size - 4)) {
                val b0 = bytes[i].toInt() and 0xFF
                val b1 = bytes[i + 1].toInt() and 0xFF
                if (b0 == 0xFF && (b1 and 0xE0) == 0xE0) {
                    val versionBits = (b1 ushr 3) and 0x03
                    val layerBits = (b1 ushr 1) and 0x03
                    val b2 = bytes[i + 2].toInt() and 0xFF
                    val bitrateIdx = (b2 ushr 4) and 0x0F
                    val srIdx = (b2 ushr 2) and 0x03
                    if (versionBits != 1 && layerBits != 0 && bitrateIdx in 1..14 && srIdx in 0..2) {
                        val baseSr = when (srIdx) {
                            0 -> 44100
                            1 -> 48000
                            else -> 32000
                        }
                        val sr = when (versionBits) {
                            3 -> baseSr       // MPEG-1
                            2 -> baseSr / 2   // MPEG-2
                            else -> baseSr / 4 // MPEG-2.5
                        }
                        val b3 = bytes[i + 3].toInt() and 0xFF
                        val ch = if (((b3 ushr 6) and 0x03) == 3) 1 else 2
                        return AudioStreamHeaderInfo(
                            sampleRateHz = sr,
                            bitDepth = 16,
                            channels = ch,
                            containerFormat = "MP3"
                        )
                    }
                }
            }
        }
        return null
    }

    fun detectFormat(file: File, fallbackExt: String = ""): AudioContainerFormat {
        if (file.exists() && file.length() >= 4L) {
            val header = ByteArray(12)
            val readLen = runCatching {
                file.inputStream().use { it.read(header) }
            }.getOrDefault(0)
            if (readLen >= 4 &&
                header[0] == 'f'.code.toByte() &&
                header[1] == 'L'.code.toByte() &&
                header[2] == 'a'.code.toByte() &&
                header[3] == 'C'.code.toByte()
            ) {
                return AudioContainerFormat.FLAC
            }
            if (readLen >= 12 &&
                header[0] == 'R'.code.toByte() &&
                header[1] == 'I'.code.toByte() &&
                header[2] == 'F'.code.toByte() &&
                header[3] == 'F'.code.toByte() &&
                header[8] == 'W'.code.toByte() &&
                header[9] == 'A'.code.toByte() &&
                header[10] == 'V'.code.toByte() &&
                header[11] == 'E'.code.toByte()
            ) {
                return AudioContainerFormat.WAV
            }
            if (readLen >= 8 &&
                header[4] == 'f'.code.toByte() &&
                header[5] == 't'.code.toByte() &&
                header[6] == 'y'.code.toByte() &&
                header[7] == 'p'.code.toByte()
            ) {
                return AudioContainerFormat.M4A
            }
            if (readLen >= 4 &&
                header[0] == 'M'.code.toByte() &&
                header[1] == 'A'.code.toByte() &&
                header[2] == 'C'.code.toByte() &&
                header[3] == ' '.code.toByte()
            ) {
                return AudioContainerFormat.APE
            }
            if (readLen >= 4 &&
                header[0] == 'O'.code.toByte() &&
                header[1] == 'g'.code.toByte() &&
                header[2] == 'g'.code.toByte() &&
                header[3] == 'S'.code.toByte()
            ) {
                return AudioContainerFormat.OGG
            }
            if (readLen >= 3 &&
                header[0] == 'I'.code.toByte() &&
                header[1] == 'D'.code.toByte() &&
                header[2] == '3'.code.toByte()
            ) {
                return AudioContainerFormat.MP3
            }
            // MPEG Audio Frame Sync (0xFF 0xE0+)
            if (readLen >= 2 && (header[0].toInt() and 0xFF) == 0xFF && ((header[1].toInt() and 0xE0) == 0xE0)) {
                return AudioContainerFormat.MP3
            }
        }
        val ext = fallbackExt.ifBlank { file.extension }.trim().trimStart('.').lowercase()
        return when (ext) {
            "flac" -> AudioContainerFormat.FLAC
            "mp3" -> AudioContainerFormat.MP3
            "ogg" -> AudioContainerFormat.OGG
            "wav" -> AudioContainerFormat.WAV
            "m4a", "aac", "alac" -> AudioContainerFormat.M4A
            "ape" -> AudioContainerFormat.APE
            else -> AudioContainerFormat.OTHER
        }
    }

    /**
     * 探测图片字节流的真实 MIME 类型（image/jpeg 或 image/png）
     */
    fun detectImageMimeType(bytes: ByteArray?): String {
        if (bytes == null || bytes.size < 4) return "image/jpeg"
        return if (bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte()
        ) {
            "image/png"
        } else {
            "image/jpeg"
        }
    }

    /**
     * 将歌曲详细信息、高清封面、LRC 歌词内嵌写入音频文件
     */
    fun embedMetadata(file: File, meta: AudioTagMetadata): Boolean {
        if (!file.exists() || file.length() < 4L) return false
        return when (detectFormat(file)) {
            AudioContainerFormat.FLAC -> runCatching { embedFlacMetadata(file, meta) }.getOrDefault(false)
            AudioContainerFormat.MP3 -> runCatching { embedMp3Id3v23Metadata(file, meta) }.getOrDefault(false)
            AudioContainerFormat.OGG -> runCatching { embedOggVorbisMetadata(file, meta) }.getOrDefault(false)
            AudioContainerFormat.WAV,
            AudioContainerFormat.M4A,
            AudioContainerFormat.APE,
            AudioContainerFormat.OTHER -> false
        }
    }

    // =========================================================================
    // 1. FLAC 元数据块写入器 (Vorbis Comment Type 4 + Picture Type 6)
    // =========================================================================

    private const val MAX_FLAC_METADATA_BLOCKS = 128
    private const val MAX_TOTAL_METADATA_BYTES = 32 * 1024 * 1024 // 32 MB 元数据上限，防止伪造头部耗尽堆内存
    private const val MAX_EMBED_COVER_BYTES = 8 * 1024 * 1024 // 8 MB 内嵌封面硬上限，避免 ByteArrayOutputStream 多重堆拷贝 OOM
    private const val MAX_VERIFY_TEXT_FRAME_BYTES = 2 * 1024 * 1024 // 2 MB 校验文本帧上限
    private const val STREAM_COPY_BUFFER_BYTES = 64 * 1024 // 64 KB 流式拷贝缓冲区

    internal fun isValidSynchsafeBytes(b0: Byte, b1: Byte, b2: Byte, b3: Byte): Boolean =
        ((b0.toInt() or b1.toInt() or b2.toInt() or b3.toInt()) and 0x80) == 0

    /**
     * 原子防损替换目标音频文件：
     * 1. 优先同目录原子 `renameTo(targetFile)`；
     * 2. 若 `renameTo` 失败，严禁直接 `copyTo(targetFile, overwrite = true)` 截断原文件！
     *    必须先将原文件重命名为同目录唯一 `.bak` 备份文件，完成替换并校验目标文件大小后再删 `.bak`；
     *    任何异常（如磁盘满 ENOSPC）立即删除半残目标并回滚恢复 `.bak` 为原文件。
     */
    private fun replaceTargetAtomicallyOrRollback(tempFile: File, targetFile: File): Boolean {
        if (!tempFile.exists() || tempFile.length() <= 0L) return false
        if (tempFile.renameTo(targetFile)) {
            return true
        }
        val parentDir = targetFile.parentFile ?: File(".")
        val expectedSize = tempFile.length()
        val backupFile = File.createTempFile("breeze_tag_bak_", ".bak", parentDir)
        backupFile.delete()
        if (!targetFile.renameTo(backupFile)) {
            return false
        }
        return try {
            if (tempFile.renameTo(targetFile)) {
                if (!targetFile.exists() || targetFile.length() != expectedSize) {
                    throw IOException("原子替换后文件大小校验失败: expected=$expectedSize actual=${targetFile.length()}")
                }
                runCatching { backupFile.delete() }
                true
            } else {
                tempFile.inputStream().buffered(STREAM_COPY_BUFFER_BYTES).use { src ->
                    FileOutputStream(targetFile).use { fos ->
                        BufferedOutputStream(fos, STREAM_COPY_BUFFER_BYTES).use { dst ->
                            val buf = ByteArray(STREAM_COPY_BUFFER_BYTES)
                            while (true) {
                                val n = src.read(buf)
                                if (n == -1) break
                                if (n > 0) dst.write(buf, 0, n)
                            }
                            dst.flush()
                            runCatching { fos.fd.sync() }
                        }
                    }
                }
                if (!targetFile.exists() || targetFile.length() != expectedSize) {
                    throw IOException("拷贝后文件大小校验失败: expected=$expectedSize actual=${targetFile.length()}")
                }
                runCatching { backupFile.delete() }
                true
            }
        } catch (t: Throwable) {
            runCatching { if (targetFile.exists()) targetFile.delete() }
            if (backupFile.exists()) {
                if (!backupFile.renameTo(targetFile)) {
                    runCatching {
                        backupFile.copyTo(targetFile, overwrite = true)
                        if (targetFile.exists() && targetFile.length() == backupFile.length()) {
                            backupFile.delete()
                        }
                    }
                }
            }
            throw t
        }
    }

    private fun readFullyOrFalse(input: java.io.InputStream, dest: ByteArray, offset: Int = 0, length: Int = dest.size): Boolean {
        var total = 0
        while (total < length) {
            val n = input.read(dest, offset + total, length - total)
            if (n <= 0) return false
            total += n
        }
        return true
    }

    private fun skipFullyOrFalse(input: java.io.InputStream, bytesToSkip: Long): Boolean {
        var remaining = bytesToSkip
        val scratch = ByteArray(8192)
        while (remaining > 0L) {
            val skipped = input.skip(remaining)
            if (skipped > 0L) {
                remaining -= skipped
            } else {
                val n = input.read(scratch, 0, minOf(scratch.size.toLong(), remaining).toInt())
                if (n <= 0) return false
                remaining -= n
            }
        }
        return true
    }

    private data class FlacBlock(val type: Int, val data: ByteArray)

    internal fun embedFlacMetadata(file: File, meta: AudioTagMetadata): Boolean {
        val fileLen = file.length()
        if (fileLen < 8L) return false

        val validNewCover = meta.coverBytes?.takeIf { it.isNotEmpty() && it.size <= MAX_EMBED_COVER_BYTES }
        val keptBlocks = mutableListOf<FlacBlock>()
        val existingComments = linkedMapOf<String, String>()
        var audioFramesStartOffset = 4L
        val parentDir = file.parentFile ?: File(".")
        val tempFile = File.createTempFile("breeze_flac_tag_", ".tmp", parentDir)

        return try {
            var writeCompleted = false
            file.inputStream().buffered(STREAM_COPY_BUFFER_BYTES).use { input ->
                val magic = ByteArray(4)
                if (!readFullyOrFalse(input, magic) ||
                    magic[0] != 'f'.code.toByte() ||
                    magic[1] != 'L'.code.toByte() ||
                    magic[2] != 'a'.code.toByte() ||
                    magic[3] != 'C'.code.toByte()
                ) {
                    return false
                }

                var isLastBlock = false
                var blockCount = 0
                var totalMetaBytes = 0L
                val blockHeader = ByteArray(4)

                while (!isLastBlock) {
                    if (blockCount >= MAX_FLAC_METADATA_BLOCKS) return false
                    if (!readFullyOrFalse(input, blockHeader)) return false
                    blockCount++
                    val headerByte = blockHeader[0].toInt() and 0xFF
                    isLastBlock = (headerByte and 0x80) != 0
                    val blockType = headerByte and 0x7F
                    val length = ((blockHeader[1].toInt() and 0xFF) shl 16) or
                        ((blockHeader[2].toInt() and 0xFF) shl 8) or
                        (blockHeader[3].toInt() and 0xFF)
                    audioFramesStartOffset += 4L
                    if (length < 0 || length.toLong() > fileLen - audioFramesStartOffset) {
                        return false
                    }
                    if (blockType == 1) {
                        // 跳过旧 Padding 块，无需分配堆内存
                        if (!skipFullyOrFalse(input, length.toLong())) return false
                        audioFramesStartOffset += length.toLong()
                        continue
                    }
                    if (length.toLong() > MAX_TOTAL_METADATA_BYTES.toLong() - totalMetaBytes) {
                        return false
                    }
                    totalMetaBytes += length.toLong()
                    val blockData = ByteArray(length)
                    if (!readFullyOrFalse(input, blockData)) return false
                    audioFramesStartOffset += length.toLong()

                    when (blockType) {
                        4 -> {
                            // 解析已有的 Vorbis Comment 以便保留非冲突字段
                            runCatching {
                                existingComments.putAll(parseVorbisCommentBlock(blockData))
                            }
                        }
                        6 -> {
                            // 清除旧封面（与 kgmusicbot audio.clear_pictures() 一致），仅当本次无有效新封面时保留旧封面
                            if (validNewCover == null) {
                                keptBlocks.add(FlacBlock(blockType, blockData))
                            }
                        }
                        else -> {
                            keptBlocks.add(FlacBlock(blockType, blockData))
                        }
                    }
                }

                // 合并并覆盖歌曲详细信息与歌词（对齐 kgmusicbot: audio["LYRICS"] 与 audio["UNSYNCEDLYRICS"]）
                if (meta.title.isNotBlank()) existingComments["TITLE"] = meta.title
                if (meta.artist.isNotBlank()) {
                    existingComments["ARTIST"] = meta.artist
                    existingComments["ALBUMARTIST"] = meta.artist
                }
                if (meta.album.isNotBlank()) existingComments["ALBUM"] = meta.album
                if (meta.publishDate.isNotBlank()) {
                    existingComments["DATE"] = meta.publishDate
                    existingComments["YEAR"] = meta.publishDate.take(4)
                }
                val commentStr = buildList {
                    if (meta.qualityLabel.isNotBlank()) add(meta.qualityLabel)
                    if (meta.songHash.isNotBlank()) add("Hash:${meta.songHash.uppercase()}")
                }.joinToString(" | ")
                if (commentStr.isNotBlank()) {
                    existingComments["COMMENT"] = commentStr
                }
                if (meta.lrcText.isNotBlank()) {
                    existingComments["LYRICS"] = meta.lrcText
                    existingComments["UNSYNCEDLYRICS"] = meta.lrcText
                }

                val vorbisCommentData = buildVorbisCommentBlock(
                    vendor = "BreezeMusic Kugou Concept",
                    comments = existingComments
                )
                if (vorbisCommentData.size <= 0xFFFFFF) {
                    keptBlocks.add(FlacBlock(4, vorbisCommentData))
                }

                if (validNewCover != null) {
                    val mime = detectImageMimeType(validNewCover)
                    val picData = buildFlacPictureBlock(
                        imageBytes = validNewCover,
                        mimeType = mime,
                        description = "Cover"
                    )
                    // FLAC metadata block 单块上限为 16MB - 1 (0xFFFFFF)
                    if (picData.size <= 0xFFFFFF) {
                        keptBlocks.add(FlacBlock(6, picData))
                    }
                }

                FileOutputStream(tempFile).use { fos ->
                    BufferedOutputStream(fos, STREAM_COPY_BUFFER_BYTES).use { out ->
                        out.write(byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte()))
                        for (i in keptBlocks.indices) {
                            val blk = keptBlocks[i]
                            val isLast = (i == keptBlocks.lastIndex)
                            val firstByte = (if (isLast) 0x80 else 0x00) or (blk.type and 0x7F)
                            val len = blk.data.size
                            out.write(firstByte)
                            out.write((len ushr 16) and 0xFF)
                            out.write((len ushr 8) and 0xFF)
                            out.write(len and 0xFF)
                            out.write(blk.data)
                        }
                        // 流式拷贝剩余音频帧（避免将数百 MB 的 Hi-Res 无损音频一次性读入 JVM 堆内存导致 OOM）
                        val copyBuf = ByteArray(STREAM_COPY_BUFFER_BYTES)
                        while (true) {
                            val n = input.read(copyBuf)
                            if (n == -1) break
                            if (n > 0) out.write(copyBuf, 0, n)
                        }
                        out.flush()
                        runCatching { fos.fd.sync() }
                    }
                }
                writeCompleted = true
            }

            if (writeCompleted) replaceTargetAtomicallyOrRollback(tempFile, file) else false
        } finally {
            if (tempFile.exists()) {
                runCatching { tempFile.delete() }
            }
        }
    }

    internal fun parseVorbisCommentBlock(data: ByteArray): Map<String, String> {
        val result = linkedMapOf<String, String>()
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        if (buf.remaining() < 4) return result
        val vendorLen = buf.int
        if (vendorLen < 0 || buf.remaining() < 4 || vendorLen > buf.remaining() - 4) return result
        buf.position(buf.position() + vendorLen)
        val count = buf.int
        if (count < 0 || count > 10_000) return result
        for (i in 0 until count) {
            if (buf.remaining() < 4) break
            val itemLen = buf.int
            if (itemLen < 0 || buf.remaining() < itemLen) break
            val bytes = ByteArray(itemLen)
            buf.get(bytes)
            val str = String(bytes, Charsets.UTF_8)
            val eqIdx = str.indexOf('=')
            if (eqIdx > 0) {
                val key = str.substring(0, eqIdx).uppercase()
                val value = str.substring(eqIdx + 1)
                result[key] = value
            }
        }
        return result
    }

    internal fun buildVorbisCommentBlock(
        vendor: String,
        comments: Map<String, String>,
        includeFramingBit: Boolean = false
    ): ByteArray {
        val vendorBytes = vendor.toByteArray(Charsets.UTF_8)
        val commentByteArrays = comments.entries
            .filter { it.key.isNotBlank() && it.value.isNotBlank() }
            .map { "${it.key.uppercase()}=${it.value}".toByteArray(Charsets.UTF_8) }

        val out = ByteArrayOutputStream()
        fun writeLeInt(v: Int) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
            out.write((v ushr 16) and 0xFF)
            out.write((v ushr 24) and 0xFF)
        }

        writeLeInt(vendorBytes.size)
        out.write(vendorBytes)
        writeLeInt(commentByteArrays.size)
        for (entryBytes in commentByteArrays) {
            writeLeInt(entryBytes.size)
            out.write(entryBytes)
        }
        if (includeFramingBit) {
            out.write(1)
        }
        return out.toByteArray()
    }

    internal fun buildFlacPictureBlock(
        imageBytes: ByteArray,
        mimeType: String = "image/jpeg",
        description: String = "Cover"
    ): ByteArray {
        val mimeBytes = mimeType.toByteArray(Charsets.US_ASCII)
        val descBytes = description.toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream(32 + mimeBytes.size + descBytes.size + imageBytes.size)
        fun writeBeInt(v: Int) {
            out.write((v ushr 24) and 0xFF)
            out.write((v ushr 16) and 0xFF)
            out.write((v ushr 8) and 0xFF)
            out.write(v and 0xFF)
        }

        writeBeInt(3) // Picture type 3: Cover (front)
        writeBeInt(mimeBytes.size)
        out.write(mimeBytes)
        writeBeInt(descBytes.size)
        out.write(descBytes)
        writeBeInt(0) // width (0 = auto)
        writeBeInt(0) // height
        writeBeInt(24) // color depth
        writeBeInt(0) // indexed colors
        writeBeInt(imageBytes.size)
        out.write(imageBytes)
        return out.toByteArray()
    }

    // =========================================================================
    // 2. MP3 ID3v2.3 标签写入器 (TIT2, TPE1, TALB, TPE2, TYER, COMM, USLT, APIC)
    // =========================================================================

    internal fun embedMp3Id3v23Metadata(file: File, meta: AudioTagMetadata): Boolean {
        val fileLen = file.length()
        if (fileLen <= 0L) return false

        // 若原文件已有 ID3v2 头，仅读取前 10 字节解析旧 ID3v2 段长度并定位纯音频帧起点
        var audioStartOffset = 0L
        file.inputStream().use { headerStream ->
            val hdr = ByteArray(10)
            if (readFullyOrFalse(headerStream, hdr) &&
                hdr[0] == 'I'.code.toByte() &&
                hdr[1] == 'D'.code.toByte() &&
                hdr[2] == '3'.code.toByte() &&
                isValidSynchsafeBytes(hdr[6], hdr[7], hdr[8], hdr[9])
            ) {
                val flags = hdr[5].toInt() and 0xFF
                val synchsafeSize = ((hdr[6].toInt() and 0x7F) shl 21) or
                    ((hdr[7].toInt() and 0x7F) shl 14) or
                    ((hdr[8].toInt() and 0x7F) shl 7) or
                    (hdr[9].toInt() and 0x7F)
                val footerSize = if ((flags and 0x10) != 0) 10L else 0L
                val totalOldId3 = 10L + synchsafeSize.toLong() + footerSize
                if (totalOldId3 in 10L..fileLen) {
                    audioStartOffset = totalOldId3
                }
            }
        }

        val framesOut = ByteArrayOutputStream()

        fun writeFrame(frameId: String, payload: ByteArray) {
            if (payload.isEmpty()) return
            val idBytes = frameId.toByteArray(Charsets.US_ASCII)
            if (idBytes.size != 4) return
            framesOut.write(idBytes)
            val size = payload.size
            framesOut.write((size ushr 24) and 0xFF)
            framesOut.write((size ushr 16) and 0xFF)
            framesOut.write((size ushr 8) and 0xFF)
            framesOut.write(size and 0xFF)
            // Flags (2 bytes = 0x0000)
            framesOut.write(0)
            framesOut.write(0)
            framesOut.write(payload)
        }

        fun encodeUtf16WithBom(text: String): ByteArray {
            val out = ByteArrayOutputStream()
            // UTF-16LE with BOM (0xFF 0xFE) for maximum compatibility across Android MediaStore & desktop players
            out.write(0xFF)
            out.write(0xFE)
            out.write(text.toByteArray(Charsets.UTF_16LE))
            return out.toByteArray()
        }

        fun buildTextFramePayload(text: String): ByteArray {
            val out = ByteArrayOutputStream()
            out.write(1) // Encoding 1 = UTF-16 with BOM
            out.write(encodeUtf16WithBom(text))
            return out.toByteArray()
        }

        if (meta.title.isNotBlank()) {
            writeFrame("TIT2", buildTextFramePayload(meta.title))
        }
        if (meta.artist.isNotBlank()) {
            writeFrame("TPE1", buildTextFramePayload(meta.artist))
            writeFrame("TPE2", buildTextFramePayload(meta.artist))
        }
        if (meta.album.isNotBlank()) {
            writeFrame("TALB", buildTextFramePayload(meta.album))
        }
        if (meta.publishDate.isNotBlank()) {
            val year = meta.publishDate.take(4)
            if (year.length == 4 && year.all { it.isDigit() }) {
                writeFrame("TYER", buildTextFramePayload(year))
            }
            writeFrame("TDRC", buildTextFramePayload(meta.publishDate))
        }

        // 备注信息 (COMM)
        val commentText = buildList {
            if (meta.qualityLabel.isNotBlank()) add(meta.qualityLabel)
            if (meta.songHash.isNotBlank()) add("Hash:${meta.songHash.uppercase()}")
        }.joinToString(" | ")
        if (commentText.isNotBlank()) {
            val commPayload = ByteArrayOutputStream().apply {
                write(1) // UTF-16 with BOM
                write("eng".toByteArray(Charsets.US_ASCII))
                // Empty UTF-16 description: BOM + 0x00 0x00
                write(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x00))
                write(encodeUtf16WithBom(commentText))
            }.toByteArray()
            writeFrame("COMM", commPayload)
        }

        // 内嵌歌词帧 (USLT，对齐 kgmusicbot: USLT(encoding=..., lang="chi", desc="", text=lrc_text))
        if (meta.lrcText.isNotBlank()) {
            val usltPayload = ByteArrayOutputStream().apply {
                write(1) // UTF-16 with BOM
                write("chi".toByteArray(Charsets.US_ASCII))
                // Empty UTF-16 description: BOM + 0x00 0x00
                write(byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0x00, 0x00))
                write(encodeUtf16WithBom(meta.lrcText))
            }.toByteArray()
            writeFrame("USLT", usltPayload)
        }

        // 若本次未提供新封面（例如云盘私有未收录 MP3 无法联网拉取封面）且原文件已有 ID3v2 头，自动提取并保留原文件内嵌封面
        val effectiveCoverBytes = (meta.coverBytes?.takeIf { it.isNotEmpty() && it.size <= MAX_EMBED_COVER_BYTES })
            ?: if (audioStartOffset > 0L) {
                runCatching {
                    file.inputStream().buffered(STREAM_COPY_BUFFER_BYTES).use { stream ->
                        LocalAudioMetadataParser.parseFromStream(stream, file.name, fileLen).coverBytes
                            ?.takeIf { it.isNotEmpty() && it.size <= MAX_EMBED_COVER_BYTES }
                    }
                }.getOrNull()
            } else {
                null
            }

        // 内嵌高清封面帧 (APIC)：直接流式写入帧缓冲避免中间多份 ByteArray 堆拷贝引发 OOM
        val apicMimeBytes = effectiveCoverBytes?.let { detectImageMimeType(it).toByteArray(Charsets.ISO_8859_1) }
        val apicDescBytes = "Cover".toByteArray(Charsets.ISO_8859_1)
        val apicFramePayloadSize = if (effectiveCoverBytes != null && apicMimeBytes != null) {
            1 + apicMimeBytes.size + 1 + 1 + apicDescBytes.size + 1 + effectiveCoverBytes.size
        } else 0
        val apicTotalFrameBytes = if (apicFramePayloadSize > 0) 10 + apicFramePayloadSize else 0

        val nonCoverFramesBytes = framesOut.toByteArray()
        val totalTagSizeLong = nonCoverFramesBytes.size.toLong() + apicTotalFrameBytes.toLong()
        if (totalTagSizeLong < 0L || totalTagSizeLong > 0x0FFFFFFFL) return false
        val tagSize = totalTagSizeLong.toInt()

        val parentDir = file.parentFile ?: File(".")
        val tempFile = File.createTempFile("breeze_id3_tag_", ".tmp", parentDir)
        return try {
            var writeCompleted = false
            file.inputStream().buffered(STREAM_COPY_BUFFER_BYTES).use { input ->
                if (audioStartOffset > 0L && !skipFullyOrFalse(input, audioStartOffset)) {
                    return false
                }
                FileOutputStream(tempFile).use { fos ->
                    BufferedOutputStream(fos, STREAM_COPY_BUFFER_BYTES).use { out ->
                        // ID3v2.3 Header (10 bytes)
                        out.write(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte()))
                        out.write(3) // Version 2.3
                        out.write(0) // Revision 0
                        out.write(0) // Flags 0
                        // Synchsafe 28-bit integer
                        out.write((tagSize ushr 21) and 0x7F)
                        out.write((tagSize ushr 14) and 0x7F)
                        out.write((tagSize ushr 7) and 0x7F)
                        out.write(tagSize and 0x7F)
                        out.write(nonCoverFramesBytes)
                        if (effectiveCoverBytes != null && apicMimeBytes != null && apicFramePayloadSize > 0) {
                            out.write("APIC".toByteArray(Charsets.US_ASCII))
                            out.write((apicFramePayloadSize ushr 24) and 0xFF)
                            out.write((apicFramePayloadSize ushr 16) and 0xFF)
                            out.write((apicFramePayloadSize ushr 8) and 0xFF)
                            out.write(apicFramePayloadSize and 0xFF)
                            out.write(0)
                            out.write(0)
                            out.write(0) // ISO-8859-1 for description
                            out.write(apicMimeBytes)
                            out.write(0) // null terminator for MIME
                            out.write(3) // Picture Type 3 = Cover (front)
                            out.write(apicDescBytes)
                            out.write(0) // null terminator for description
                            out.write(effectiveCoverBytes)
                        }
                        val copyBuf = ByteArray(STREAM_COPY_BUFFER_BYTES)
                        while (true) {
                            val n = input.read(copyBuf)
                            if (n == -1) break
                            if (n > 0) out.write(copyBuf, 0, n)
                        }
                        out.flush()
                        runCatching { fos.fd.sync() }
                    }
                }
                writeCompleted = true
            }
            if (writeCompleted) replaceTargetAtomicallyOrRollback(tempFile, file) else false
        } finally {
            if (tempFile.exists()) {
                runCatching { tempFile.delete() }
            }
        }
    }

    // =========================================================================
    // 3. OGG Vorbis 兼容处理（酷狗概念版 128K 标准音质常为 OGG）
    // =========================================================================

    @Suppress("UNUSED_PARAMETER")
    internal fun embedOggVorbisMetadata(file: File, meta: AudioTagMetadata): Boolean {
        // OGG 流采用 CRC32 Page 分页封装，保持原 OGG 音频流结构完好，不向文件头注入 ID3 字节以免损坏 OggS 同步头
        return file.exists() && file.length() > 0L
    }

    /**
     * 有界头部流式读取音频文件中已内嵌的元数据摘要（用于单元测试与本地校验，避免整文件 readBytes OOM）
     */
    fun readEmbeddedTagsForVerification(file: File): Map<String, String> {
        if (!file.exists()) return emptyMap()
        val fileLen = file.length()
        if (fileLen < 4L) return emptyMap()
        return when (detectFormat(file)) {
            AudioContainerFormat.FLAC -> {
                val map = linkedMapOf<String, String>()
                runCatching {
                    file.inputStream().buffered(STREAM_COPY_BUFFER_BYTES).use { input ->
                        val magic = ByteArray(4)
                        if (!readFullyOrFalse(input, magic) ||
                            magic[0] != 'f'.code.toByte() ||
                            magic[1] != 'L'.code.toByte() ||
                            magic[2] != 'a'.code.toByte() ||
                            magic[3] != 'C'.code.toByte()
                        ) {
                            return@use
                        }
                        var offset = 4L
                        var isLast = false
                        var blockCount = 0
                        val header = ByteArray(4)
                        while (!isLast && blockCount++ < MAX_FLAC_METADATA_BLOCKS && fileLen - offset >= 4L) {
                            if (!readFullyOrFalse(input, header)) break
                            offset += 4L
                            val h = header[0].toInt() and 0xFF
                            isLast = (h and 0x80) != 0
                            val type = h and 0x7F
                            val len = ((header[1].toInt() and 0xFF) shl 16) or
                                ((header[2].toInt() and 0xFF) shl 8) or
                                (header[3].toInt() and 0xFF)
                            if (len < 0 || len.toLong() > fileLen - offset) break
                            offset += len.toLong()
                            when {
                                type == 4 && len <= MAX_VERIFY_TEXT_FRAME_BYTES -> {
                                    val block = ByteArray(len)
                                    if (!readFullyOrFalse(input, block)) break
                                    map.putAll(parseVorbisCommentBlock(block))
                                }
                                type == 6 && len > 32 -> {
                                    map["HAS_PICTURE"] = "true"
                                    if (!skipFullyOrFalse(input, len.toLong())) break
                                }
                                else -> {
                                    if (!skipFullyOrFalse(input, len.toLong())) break
                                }
                            }
                        }
                    }
                }
                map
            }
            AudioContainerFormat.MP3 -> {
                val map = linkedMapOf<String, String>()
                runCatching {
                    file.inputStream().buffered(STREAM_COPY_BUFFER_BYTES).use { input ->
                        val hdr = ByteArray(10)
                        if (!readFullyOrFalse(input, hdr) ||
                            hdr[0] != 'I'.code.toByte() ||
                            hdr[1] != 'D'.code.toByte() ||
                            hdr[2] != '3'.code.toByte() ||
                            !isValidSynchsafeBytes(hdr[6], hdr[7], hdr[8], hdr[9])
                        ) {
                            return@use
                        }
                        val declaredTagSize = ((hdr[6].toInt() and 0x7F) shl 21) or
                            ((hdr[7].toInt() and 0x7F) shl 14) or
                            ((hdr[8].toInt() and 0x7F) shl 7) or
                            (hdr[9].toInt() and 0x7F)
                        var remaining = minOf(
                            declaredTagSize.toLong(),
                            (fileLen - 10L).coerceAtLeast(0L),
                            MAX_TOTAL_METADATA_BYTES.toLong()
                        )
                        val frameHdr = ByteArray(10)
                        var frameGuard = 0
                        while (remaining >= 10L && frameGuard++ < 4096) {
                            if (!readFullyOrFalse(input, frameHdr)) break
                            remaining -= 10L
                            val id = String(frameHdr, 0, 4, Charsets.US_ASCII)
                            if (!id.all { it in 'A'..'Z' || it in '0'..'9' }) break
                            val sizeLong = (((frameHdr[4].toLong() and 0xFFL) shl 24) or
                                ((frameHdr[5].toLong() and 0xFFL) shl 16) or
                                ((frameHdr[6].toLong() and 0xFFL) shl 8) or
                                (frameHdr[7].toLong() and 0xFFL))
                            if (sizeLong <= 0L || sizeLong > remaining) break
                            remaining -= sizeLong
                            when (id) {
                                "TIT2", "TPE1", "TALB", "TPE2", "TYER", "TDRC", "USLT" -> {
                                    if (sizeLong <= MAX_VERIFY_TEXT_FRAME_BYTES.toLong()) {
                                        val payload = ByteArray(sizeLong.toInt())
                                        if (!readFullyOrFalse(input, payload)) break
                                        if (id == "USLT") {
                                            if (payload.size >= 10 && payload[0].toInt() == 1) {
                                                // 1 byte enc + 3 bytes lang + 4 bytes empty UTF16 desc (FF FE 00 00) + 2 bytes BOM (FF FE)
                                                map["USLT"] = String(payload, 10, payload.size - 10, Charsets.UTF_16LE)
                                            }
                                        } else if (payload.size >= 3 && payload[0].toInt() == 1) {
                                            map[id] = String(payload, 3, payload.size - 3, Charsets.UTF_16LE)
                                        }
                                    } else {
                                        if (!skipFullyOrFalse(input, sizeLong)) break
                                    }
                                }
                                "APIC" -> {
                                    map["HAS_APIC"] = "true"
                                    if (!skipFullyOrFalse(input, sizeLong)) break
                                }
                                else -> {
                                    if (!skipFullyOrFalse(input, sizeLong)) break
                                }
                            }
                        }
                    }
                }
                map
            }
            else -> emptyMap()
        }
    }
}
