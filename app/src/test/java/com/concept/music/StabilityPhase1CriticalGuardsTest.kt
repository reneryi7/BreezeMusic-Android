package com.concept.music

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import com.concept.music.data.kugou.DeviceIdentity
import com.concept.music.data.kugou.KrcDecoder
import com.concept.music.data.kugou.KugouSession
import com.concept.music.data.kugou.KugouSigner
import com.concept.music.data.kugou.SavedAccount
import com.concept.music.data.kugou.decodeEncryptedJsonResponse
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.KugouCommentEmojiParser
import com.concept.music.data.model.LocalAudioQualityTier
import com.concept.music.data.model.LocalAudioTrack
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.LyricLine
import com.concept.music.data.model.LyricWord
import com.concept.music.data.model.RankItem
import com.concept.music.data.model.Song
import com.concept.music.data.model.SongComment
import com.concept.music.data.recommendation.PersistedTasteProfile
import com.concept.music.data.repository.LocalListenStatsStore
import com.concept.music.data.repository.PersistedLocalPlaylistStore
import com.concept.music.data.repository.RecognizedSongRecord
import com.concept.music.service.AudioEffectManager
import com.concept.music.service.AudioEffectState
import com.concept.music.service.AudioMetadataEmbedder
import com.concept.music.service.AudioTagMetadata
import com.concept.music.service.BiquadStereoFilter
import com.concept.music.service.ConceptMasteringAudioProcessor
import com.concept.music.service.DownloadTaskItem
import com.concept.music.service.DownloadTaskStatus
import com.concept.music.service.EffectPreset
import com.concept.music.service.LocalAudioMetadataParser
import com.concept.music.service.Mp4Collector
import com.concept.music.service.MusicDownloadManager
import com.concept.music.service.PeqFilterType
import com.concept.music.service.PlaybackService
import com.concept.music.service.ReverbMode
import com.concept.music.service.StereoSchroederReverb
import com.concept.music.service.parseFlacPictureBlock
import com.concept.music.service.parseId3v2TagBytes
import com.concept.music.service.parseMp4Ilst
import com.concept.music.service.parseMp4Stsd
import com.concept.music.service.parseVorbisCommentBytes
import com.concept.music.service.walkMp4Atoms
import com.concept.music.ui.comment.FloorTreeVisualItem
import com.concept.music.ui.comment.buildFloorClusterTree
import com.concept.music.ui.viewmodel.SavedPlayQueue
import com.concept.music.util.AtomicFilePersistence
import com.concept.music.util.FileAndImageSecurityGuards
import com.concept.music.util.NetworkSecurityGuards
import com.concept.music.util.SecurityGuards
import com.google.gson.Gson
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.Base64
import java.util.Random
import java.util.zip.DeflaterOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Phase 6 底层稳定性压力、模糊测试与防退化关键护城河套件：
 * 1. 畸形音频二进制解析防 32-bit 溢出与死循环模糊测试（MP4 / FLAC / WAV / ID3v2.3 / ID3+fLaC / Embedder）
 * 2. 64-bit DSP 数值铁壁压测（Biquad / SchroederReverb / ConceptMasteringAudioProcessor）
 * 3. CommentTreeEngine 极端深度与环路压测
 * 4. KrcDecoder 损坏流、解压炸弹与确定性 Inflater 释放压测
 * 5. AtomicFilePersistence 原子落盘回滚、损坏备份滚动保留与 Gson 全模型空值清洗测试
 * 6. 安全守卫与基础模型边界测试（Int.MIN_VALUE 哈希、图像 Fail-Closed、IPv6 保留段、跨源/降级剥离头、乱序时间轴）
 */
class StabilityPhase1CriticalGuardsTest {

    // =========================================================================
    // 套件 1：畸形音频二进制解析防 32-bit 溢出与死循环模糊测试
    // =========================================================================

    @Test(timeout = 3000L)
    fun malformedMp4Atoms_with64BitOverflowUnsignedMaxAndZeroSize_neverHangOrCrash() {
        fun atomBox(size32: Int, type: String, payload: ByteArray = ByteArray(0)): ByteArray {
            val out = ByteArrayOutputStream()
            writeBe32(out, size32)
            out.write(type.toByteArray(Charsets.ISO_8859_1))
            out.write(payload)
            return out.toByteArray()
        }

        fun ext64Box(size64: Long, type: String, payload: ByteArray = ByteArray(0)): ByteArray {
            val out = ByteArrayOutputStream()
            writeBe32(out, 1)
            out.write(type.toByteArray(Charsets.ISO_8859_1))
            writeBe64(out, size64)
            out.write(payload)
            return out.toByteArray()
        }

        val ftyp = atomBox(16, "ftyp", "M4A ".toByteArray(Charsets.ISO_8859_1) + ByteArray(4))

        // 场景 A：64-bit 扩展 size = 0x1_0000_0000L（防止 (pos + size).toInt() 回绕为 0 死循环）
        val moovInner64 = ext64Box(0x1_0000_0000L, "udta", ByteArray(16))
        val mp4Ext64 = ftyp + atomBox(8 + moovInner64.size, "moov", moovInner64)
        val parsed64 = LocalAudioMetadataParser.parseFromStream(
            ByteArrayInputStream(mp4Ext64),
            fileName = "ext64_overflow.m4a",
            fileSizeBytes = mp4Ext64.size.toLong()
        )
        assertEquals("AAC", parsed64.format)

        // 场景 B：32-bit unsigned size = 0xFFFF_FFFC（防止有符号强转成 -4 倒退死循环）
        val moovInnerU32Neg = atomBox(0xFFFF_FFFCL.toInt(), "trak", ByteArray(24))
        val mp4U32Neg = ftyp + atomBox(8 + moovInnerU32Neg.size, "moov", moovInnerU32Neg)
        val parsedU32 = LocalAudioMetadataParser.parseFromStream(
            ByteArrayInputStream(mp4U32Neg),
            fileName = "u32_neg.m4a",
            fileSizeBytes = mp4U32Neg.size.toLong()
        )
        assertEquals("AAC", parsedU32.format)

        // 场景 C：32-bit size = 0x7FFF_FFFF（防止 pos + size 整数溢出变负越界）
        val moovInnerMaxInt = atomBox(Int.MAX_VALUE, "meta", ByteArray(24))
        val mp4MaxInt = ftyp + atomBox(8 + moovInnerMaxInt.size, "moov", moovInnerMaxInt)
        val parsedMaxInt = LocalAudioMetadataParser.parseFromStream(
            ByteArrayInputStream(mp4MaxInt),
            fileName = "max_int.m4a",
            fileSizeBytes = mp4MaxInt.size.toLong()
        )
        assertEquals("AAC", parsedMaxInt.format)

        // 场景 D：顶层与嵌套零长 box (size = 0) + 非法超小 box (size = 4 / 7)
        val mp4ZeroBox = ftyp + atomBox(0, "free", ByteArray(16)) + atomBox(4, "moov")
        val parsedZero = LocalAudioMetadataParser.parseFromStream(
            ByteArrayInputStream(mp4ZeroBox),
            fileName = "zero_box.m4a",
            fileSizeBytes = mp4ZeroBox.size.toLong()
        )
        assertEquals("AAC", parsedZero.format)

        // 场景 E：直接对 walkMp4Atoms / parseMp4Stsd / parseMp4Ilst 注入畸形载荷
        val collector = Mp4Collector()
        val combinedMaliciousAtoms = ByteArrayOutputStream().apply {
            write(ext64Box(0x1_0000_0000L, "trak", ByteArray(8)))
            write(atomBox(0xFFFF_FFFCL.toInt(), "udta", ByteArray(8)))
            write(atomBox(Int.MAX_VALUE, "ilst", ByteArray(8)))
            write(atomBox(0, "mvhd", ByteArray(24)))
        }.toByteArray()
        LocalAudioMetadataParser.walkMp4Atoms(combinedMaliciousAtoms, 0, combinedMaliciousAtoms.size, collector, depth = 0)

        // 畸形 stsd：entryCount = 8 但 entrySize = 0xFFFF_FFFC / Int.MAX_VALUE
        val malformedStsd = ByteArrayOutputStream().apply {
            writeBe32(this, 0) // version/flags
            writeBe32(this, 8) // entryCount
            writeBe32(this, 0xFFFF_FFFCL.toInt())
            write("alac".toByteArray(Charsets.ISO_8859_1))
            write(ByteArray(32))
        }.toByteArray()
        LocalAudioMetadataParser.parseMp4Stsd(malformedStsd, 0, malformedStsd.size, collector)

        // 畸形 ilst：itemSize = 0x7FFF_FFFF 与嵌套 data atom 超大 size
        val malformedIlst = ByteArrayOutputStream().apply {
            writeBe32(this, Int.MAX_VALUE)
            write(byteArrayOf(0xA9.toByte(), 'n'.code.toByte(), 'a'.code.toByte(), 'm'.code.toByte()))
            writeBe32(this, 0xFFFF_FFFCL.toInt())
            write("data".toByteArray(Charsets.ISO_8859_1))
            write(ByteArray(16))
        }.toByteArray()
        LocalAudioMetadataParser.parseMp4Ilst(malformedIlst, 0, malformedIlst.size, collector)

        // 顶层 64-bit 超大扩展 box（> fileSizeBytes）流式跳过应立即安全终止
        val topExt64 = ftyp + ext64Box(0x1_0000_0000L, "free", ByteArray(32))
        val parsedTopExt64 = LocalAudioMetadataParser.parseFromStream(
            ByteArrayInputStream(topExt64),
            fileName = "top_ext64.m4a",
            fileSizeBytes = topExt64.size.toLong()
        )
        assertEquals("AAC", parsedTopExt64.format)
    }

    @Test(timeout = 3000L)
    fun malformedFlacWavAndId3v23Streams_withMaxIntLengths_neverThrowOutOfBounds() {
        // 1. 畸形 FLAC / VorbisComment（vendorLen = Int.MAX_VALUE / -1 / itemLen = Int.MAX_VALUE）
        val badVendorMax = ByteArrayOutputStream().apply {
            writeLe32(this, Int.MAX_VALUE)
            write(ByteArray(12))
        }.toByteArray()
        val parsedVcMax = LocalAudioMetadataParser.parseVorbisCommentBytes(badVendorMax)
        assertEquals("", parsedVcMax.title)

        val badVendorNeg = ByteArrayOutputStream().apply {
            writeLe32(this, -1)
            write(ByteArray(12))
        }.toByteArray()
        assertEquals("", LocalAudioMetadataParser.parseVorbisCommentBytes(badVendorNeg).title)

        val badItemLen = ByteArrayOutputStream().apply {
            writeLe32(this, 4)
            write("TEST".toByteArray(Charsets.US_ASCII))
            writeLe32(this, Int.MAX_VALUE) // count
            writeLe32(this, Int.MAX_VALUE) // itemLen
            write(ByteArray(8))
        }.toByteArray()
        assertEquals("", LocalAudioMetadataParser.parseVorbisCommentBytes(badItemLen).title)

        // 畸形 FLAC Picture block（mimeLen / descLen / dataLen = Int.MAX_VALUE）
        val badPic = ByteArrayOutputStream().apply {
            writeBe32(this, 3)
            writeBe32(this, Int.MAX_VALUE)
            write(ByteArray(32))
        }.toByteArray()
        assertNull(LocalAudioMetadataParser.parseFlacPictureBlock(badPic).second)

        // 包装进完整 FLAC 流验证 parseFromStream 零越界
        val badFlacStream = ByteArrayOutputStream().apply {
            write("fLaC".toByteArray(Charsets.US_ASCII))
            // Block 4 (VORBIS_COMMENT, last = false)
            write(4)
            writeBe24(this, badVendorMax.size)
            write(badVendorMax)
            // Block 6 (PICTURE, last = true)
            write(0x80 or 6)
            writeBe24(this, badPic.size)
            write(badPic)
        }.toByteArray()
        val parsedFlac = LocalAudioMetadataParser.parseFromStream(
            ByteArrayInputStream(badFlacStream),
            fileName = "malformed.flac",
            fileSizeBytes = badFlacStream.size.toLong()
        )
        assertEquals("FLAC", parsedFlac.format)

        // 2. 畸形 WAV（RIFF/WAVE + 畸形 LIST INFO subSize = 0xFFFF_FFFF / 0x7FFF_FFFF + 0 长度未知 chunk）
        val badListPayload = ByteArrayOutputStream().apply {
            write("INFO".toByteArray(Charsets.US_ASCII))
            write("INAM".toByteArray(Charsets.US_ASCII))
            writeLe32(this, 0xFFFF_FFFCL.toInt())
            write("IART".toByteArray(Charsets.US_ASCII))
            writeLe32(this, Int.MAX_VALUE)
            write(ByteArray(16))
        }.toByteArray()
        val badWav = ByteArrayOutputStream().apply {
            write("RIFF".toByteArray(Charsets.US_ASCII))
            writeLe32(this, 0x7FFF_FFFF)
            write("WAVE".toByteArray(Charsets.US_ASCII))
            write("LIST".toByteArray(Charsets.US_ASCII))
            writeLe32(this, badListPayload.size)
            write(badListPayload)
            write("JUNK".toByteArray(Charsets.US_ASCII))
            writeLe32(this, 0) // 零长未知块不能死循环
            write("fmt ".toByteArray(Charsets.US_ASCII))
            writeLe32(this, 0x7FFF_FFFF)
        }.toByteArray()
        val parsedWav = LocalAudioMetadataParser.parseFromStream(
            ByteArrayInputStream(badWav),
            fileName = "malformed.wav",
            fileSizeBytes = badWav.size.toLong()
        )
        assertEquals("WAV", parsedWav.format)

        // 3. 畸形 ID3v2.3（fsize = 0x7FFF_FFFF、0xFFFF_FFFF，涵盖内存路径与 >32KB 流式直读路径）
        val id3BodySmall = ByteArrayOutputStream().apply {
            write("TIT2".toByteArray(Charsets.US_ASCII))
            writeBe32(this, Int.MAX_VALUE) // fsize = 0x7FFFFFFF
            write(byteArrayOf(0, 0, 3, 'A'.code.toByte(), 'B'.code.toByte(), 'C'.code.toByte()))
        }.toByteArray()
        val badId3Small = wrapId3v23Header(id3BodySmall)
        val parsedId3Small = LocalAudioMetadataParser.parseId3v2TagBytes(badId3Small)
        assertEquals("", parsedId3Small.title)

        val parsedMp3Small = LocalAudioMetadataParser.parseFromStream(
            ByteArrayInputStream(badId3Small),
            fileName = "malformed_small.mp3",
            fileSizeBytes = badId3Small.size.toLong()
        )
        assertEquals("MP3", parsedMp3Small.format)

        // > 32KB 触发 parseId3v2StreamDirect 流式直读路径且首帧 fsize = 0x7FFFFFFF
        val id3BodyLarge = ByteArray(34 * 1024)
        System.arraycopy("TIT2".toByteArray(Charsets.US_ASCII), 0, id3BodyLarge, 0, 4)
        id3BodyLarge[4] = 0x7F
        id3BodyLarge[5] = 0xFF.toByte()
        id3BodyLarge[6] = 0xFF.toByte()
        id3BodyLarge[7] = 0xFF.toByte()
        val badId3Large = wrapId3v23Header(id3BodyLarge)
        val parsedMp3Large = LocalAudioMetadataParser.parseFromStream(
            ByteArrayInputStream(badId3Large),
            fileName = "malformed_large.mp3",
            fileSizeBytes = badId3Large.size.toLong()
        )
        assertEquals("MP3", parsedMp3Large.format)
    }

    @Test(timeout = 3000L)
    fun id3PrefixedFlacStream_isRecognizedAsFlacInsteadOfMp3() {
        val id3Prefix = buildValidId3v23Bytes(title = "ID3回退标题", artist = "ID3回退歌手")
        val flacWithTags = buildMinimalValidFlacBytes(
            sampleRate = 96_000,
            channels = 2,
            bitDepth = 24,
            totalSamples = 96_000L * 200L,
            comments = mapOf(
                "TITLE" to "真实无损母带标题",
                "ARTIST" to "真实无损歌手",
                "ALBUM" to "母带专辑"
            )
        )
        val hybridStreamBytes = id3Prefix + flacWithTags

        // 即使文件名错误标为 .mp3，遇到 ID3v2 + fLaC 混合流也必须精准识别为 FLAC 而非 MP3
        val parsedMisnamed = LocalAudioMetadataParser.parseFromStream(
            ByteArrayInputStream(hybridStreamBytes),
            fileName = "legacy_id3_tagged.mp3",
            fileSizeBytes = hybridStreamBytes.size.toLong()
        )
        assertEquals("FLAC", parsedMisnamed.format)
        assertEquals(96_000, parsedMisnamed.sampleRateHz)
        assertEquals(24, parsedMisnamed.bitDepth)
        assertEquals(LocalAudioQualityTier.HI_RES, parsedMisnamed.qualityTier)
        assertEquals("真实无损母带标题", parsedMisnamed.title)
        assertEquals("真实无损歌手", parsedMisnamed.artist)

        // 当后续 FLAC 无 VorbisComment 时，格式仍识别为 FLAC 且保留前置 ID3 元数据作为回退
        val flacNoComments = buildMinimalValidFlacBytes(
            sampleRate = 44_100,
            channels = 2,
            bitDepth = 16,
            totalSamples = 44_100L * 180L,
            comments = emptyMap()
        )
        val parsedFallback = LocalAudioMetadataParser.parseFromStream(
            ByteArrayInputStream(id3Prefix + flacNoComments),
            fileName = "id3_only_meta.flac",
            fileSizeBytes = (id3Prefix.size + flacNoComments.size).toLong()
        )
        assertEquals("FLAC", parsedFallback.format)
        assertEquals(44_100, parsedFallback.sampleRateHz)
        assertEquals(16, parsedFallback.bitDepth)
        assertEquals(LocalAudioQualityTier.LOSSLESS, parsedFallback.qualityTier)
        assertEquals("ID3回退标题", parsedFallback.title)
        assertEquals("ID3回退歌手", parsedFallback.artist)
    }

    @Test(timeout = 3000L)
    fun audioMetadataEmbedder_roundTripsValidFlacAndMp3AtomicallyAndSurvivesMalformedVorbisComment() {
        val tempDir = Files.createTempDirectory("breeze_embedder_guard_").toFile()
        try {
            val pngCover = buildMinimalPngHeaderBytes(512, 512)
            val meta = AudioTagMetadata(
                title = "晴天·微风母带",
                artist = "周杰伦",
                album = "叶惠美",
                publishDate = "2003-07-31",
                songHash = "0123456789abcdef0123456789abcdef",
                qualityLabel = "Hi-Res FLAC",
                coverBytes = pngCover,
                coverMimeType = "image/png",
                lrcText = "[00:01.00]故事的小黄花\n[00:05.00]从出生那年就飘着"
            )

            // 1. 合法 FLAC 原子写入与流式读回校验无损
            val flacAudioPayload = ByteArray(256) { ((it * 31) and 0xFF).toByte() }
            val flacFile = File(tempDir, "sample.flac")
            flacFile.writeBytes(
                buildMinimalValidFlacBytes(
                    sampleRate = 96_000,
                    channels = 2,
                    bitDepth = 24,
                    totalSamples = 96_000L * 180L,
                    comments = emptyMap(),
                    audioPayload = flacAudioPayload
                )
            )
            assertTrue("合法 FLAC 内嵌写入应成功", AudioMetadataEmbedder.embedMetadata(flacFile, meta))
            val flacTags = AudioMetadataEmbedder.readEmbeddedTagsForVerification(flacFile)
            assertEquals("晴天·微风母带", flacTags["TITLE"])
            assertEquals("周杰伦", flacTags["ARTIST"])
            assertEquals("叶惠美", flacTags["ALBUM"])
            assertEquals("true", flacTags["HAS_PICTURE"])
            assertTrue(flacTags["LYRICS"].orEmpty().contains("故事的小黄花"))

            val parsedFlac = flacFile.inputStream().use {
                LocalAudioMetadataParser.parseFromStream(it, flacFile.name, flacFile.length())
            }
            assertEquals("FLAC", parsedFlac.format)
            assertEquals(96_000, parsedFlac.sampleRateHz)
            assertEquals(24, parsedFlac.bitDepth)
            assertArrayEquals(pngCover, parsedFlac.coverBytes)
            // 验证尾部原始音频帧 100% 无损保留
            val flacFinalBytes = flacFile.readBytes()
            assertArrayEquals(
                flacAudioPayload,
                flacFinalBytes.copyOfRange(flacFinalBytes.size - flacAudioPayload.size, flacFinalBytes.size)
            )

            // 2. 合法 MP3 原子写入与流式读回校验无损
            val mp3AudioFrames = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0xE0.toByte(), 0x00) +
                ByteArray(252) { ((it * 17 + 5) and 0xFF).toByte() }
            val mp3File = File(tempDir, "sample.mp3")
            mp3File.writeBytes(mp3AudioFrames)
            assertTrue("合法 MP3 内嵌写入应成功", AudioMetadataEmbedder.embedMetadata(mp3File, meta))
            val mp3Tags = AudioMetadataEmbedder.readEmbeddedTagsForVerification(mp3File)
            assertEquals("晴天·微风母带", mp3Tags["TIT2"])
            assertEquals("周杰伦", mp3Tags["TPE1"])
            assertEquals("叶惠美", mp3Tags["TALB"])
            assertEquals("true", mp3Tags["HAS_APIC"])
            assertTrue(mp3Tags["USLT"].orEmpty().contains("故事的小黄花"))

            val parsedMp3 = mp3File.inputStream().use {
                LocalAudioMetadataParser.parseFromStream(it, mp3File.name, mp3File.length())
            }
            assertEquals("MP3", parsedMp3.format)
            assertEquals(44_100, parsedMp3.sampleRateHz)
            assertArrayEquals(pngCover, parsedMp3.coverBytes)
            val mp3FinalBytes = mp3File.readBytes()
            assertArrayEquals(
                mp3AudioFrames,
                mp3FinalBytes.copyOfRange(mp3FinalBytes.size - mp3AudioFrames.size, mp3FinalBytes.size)
            )

            // 验证目录无残留临时文件
            val leftoverTmp = tempDir.listFiles()?.filter { it.name.endsWith(".tmp") || it.name.endsWith(".bak") }.orEmpty()
            assertTrue("原子写入后不应遗留 .tmp/.bak 文件: $leftoverTmp", leftoverTmp.isEmpty())

            // 3. 畸形 VorbisComment 不崩溃（Int.MAX_VALUE / 负数 / 截断）
            val malformedVc1 = ByteArrayOutputStream().apply {
                writeLe32(this, Int.MAX_VALUE)
                write(ByteArray(12))
            }.toByteArray()
            assertTrue(AudioMetadataEmbedder.parseVorbisCommentBlock(malformedVc1).isEmpty())

            val malformedVc2 = ByteArrayOutputStream().apply {
                writeLe32(this, -42)
                writeLe32(this, 10)
            }.toByteArray()
            assertTrue(AudioMetadataEmbedder.parseVorbisCommentBlock(malformedVc2).isEmpty())

            val malformedVc3 = ByteArrayOutputStream().apply {
                writeLe32(this, 2)
                write("OK".toByteArray(Charsets.US_ASCII))
                writeLe32(this, 999)
                writeLe32(this, Int.MAX_VALUE)
                write(ByteArray(4))
            }.toByteArray()
            assertTrue(AudioMetadataEmbedder.parseVorbisCommentBlock(malformedVc3).isEmpty())

            // 内含畸形 VorbisComment 块的 FLAC 文件在读写校验中均不崩溃
            val corruptCommentFlac = File(tempDir, "corrupt_vc.flac")
            val corruptFlacBytes = ByteArrayOutputStream().apply {
                write("fLaC".toByteArray(Charsets.US_ASCII))
                // STREAMINFO (non-last)
                val si = buildFlacStreamInfoBlock(44_100, 2, 16, 44_100L * 60L)
                write(0)
                writeBe24(this, si.size)
                write(si)
                // 畸形 VORBIS_COMMENT (last)
                write(0x80 or 4)
                writeBe24(this, malformedVc1.size)
                write(malformedVc1)
                write(flacAudioPayload)
            }.toByteArray()
            corruptCommentFlac.writeBytes(corruptFlacBytes)
            assertNotNull(AudioMetadataEmbedder.readEmbeddedTagsForVerification(corruptCommentFlac))
            assertTrue(AudioMetadataEmbedder.embedMetadata(corruptCommentFlac, meta))
            assertEquals("晴天·微风母带", AudioMetadataEmbedder.readEmbeddedTagsForVerification(corruptCommentFlac)["TITLE"])
        } finally {
            tempDir.deleteRecursively()
        }
    }

    // =========================================================================
    // 套件 2：64-bit DSP 数值铁壁压测
    // =========================================================================

    @Test
    fun biquadStereoFilter_extremeGainsLowSampleRatesAndNonFiniteSamples_stayFiniteAndRecover() {
        // 1. 超奈奎斯特上限频率在低采样率下必须主动安全旁路且零异常
        for (lowSr in listOf(8000, 11025, 22050)) {
            val highShelfOverNyquist = BiquadStereoFilter().apply {
                configureHighShelf(12000.0, lowSr, gainDb = 30.0, slope = 2.0)
            }
            assertTrue("sr=$lowSr 下 12kHz HighShelf 超出奈奎斯特安全上限应主动旁路", highShelfOverNyquist.isBypass)
        }
        for (lowSr in listOf(8000, 11025)) {
            val lowPassOverNyquist = BiquadStereoFilter().apply { configureLowPass(6200.0, lowSr) }
            assertTrue("sr=$lowSr 下 6.2kHz LowPass 超出奈奎斯特安全上限应主动旁路", lowPassOverNyquist.isBypass)
        }

        // 2. 合法奈奎斯特频段内的激活滤波器在极限增益/斜率/低采样率与非有限样本注入下全部输出有限且自愈
        val sampleRates = listOf(8000, 11025, 22050, 44100, 48000)
        for (sr in sampleRates) {
            val safeHighShelfHz = minOf(3000.0, sr * 0.35)
            val safeLowPassHz = minOf(6200.0, sr * 0.38)
            val filters = listOf(
                BiquadStereoFilter().apply { configureLowShelf(80.0, sr, gainDb = 30.0, slope = 2.0) },
                BiquadStereoFilter().apply { configureLowShelf(120.0, sr, gainDb = -30.0, slope = 2.5) },
                BiquadStereoFilter().apply { configureHighShelf(safeHighShelfHz, sr, gainDb = 30.0, slope = 2.0) },
                BiquadStereoFilter().apply { configurePeaking(1000.0, sr, gainDb = 30.0, q = 8.0) },
                BiquadStereoFilter().apply { configureLowPass(safeLowPassHz, sr) },
                BiquadStereoFilter().apply { configureHighPass(185.0, sr) }
            )

            for (filter in filters) {
                assertFalse("sr=$sr 有效频段滤波器应处于激活态而非旁路", filter.isBypass)
                // 2.1 立体声块注入 NaN / +Inf / -Inf
                val poisonL = DoubleArray(128) { idx ->
                    when (idx % 5) {
                        0 -> Double.NaN
                        1 -> Double.POSITIVE_INFINITY
                        2 -> Double.NEGATIVE_INFINITY
                        3 -> 1e12
                        else -> 0.25 * sin(2.0 * PI * 440.0 * idx / sr)
                    }
                }
                val poisonR = DoubleArray(128) { idx ->
                    when (idx % 4) {
                        0 -> Double.NEGATIVE_INFINITY
                        1 -> Double.NaN
                        2 -> Double.POSITIVE_INFINITY
                        else -> -0.25 * sin(2.0 * PI * 440.0 * idx / sr)
                    }
                }
                filter.processBlockStereo(poisonL, poisonR, poisonL.size)
                for (i in poisonL.indices) {
                    assertTrue("sr=$sr stereo L[$i] 应为有限值", poisonL[i].isFinite())
                    assertTrue("sr=$sr stereo R[$i] 应为有限值", poisonR[i].isFinite())
                }

                // 紧随正常正弦波，验证滤波器状态已自愈且不永久锁死 NaN
                val cleanL = DoubleArray(128) { idx -> 0.3 * sin(2.0 * PI * 300.0 * idx / sr) }
                val cleanR = DoubleArray(128) { idx -> 0.3 * sin(2.0 * PI * 300.0 * idx / sr) }
                filter.processBlockStereo(cleanL, cleanR, cleanL.size)
                var energy = 0.0
                for (i in cleanL.indices) {
                    assertTrue("sr=$sr recovery L[$i] 应为有限值", cleanL[i].isFinite())
                    assertTrue("sr=$sr recovery R[$i] 应为有限值", cleanR[i].isFinite())
                    energy += cleanL[i] * cleanL[i]
                }
                assertTrue("sr=$sr 滤波器自愈后应正常输出有效音频能量", energy > 1e-4)

                // 2. 单声道块与逐样本接口注入非有限值
                val monoPoison = doubleArrayOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 0.2, 0.3, -0.2)
                filter.processBlockMono(monoPoison, monoPoison.size)
                assertTrue(monoPoison.all { it.isFinite() })

                val toxicFloats = floatArrayOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 0.2f, -0.2f, 0.1f)
                for (s in toxicFloats) {
                    assertTrue(filter.processLeft(s).isFinite())
                    assertTrue(filter.processRight(s).isFinite())
                }
            }
        }

        // 非法配置参数（sr<=0 / NaN / Inf）必须安全旁路而非抛异常
        val guardFilter = BiquadStereoFilter()
        guardFilter.configureLowShelf(Double.NaN, 44100, 30.0, 2.0)
        assertTrue(guardFilter.isBypass)
        guardFilter.configureHighShelf(1000.0, 0, 30.0, 2.0)
        assertTrue(guardFilter.isBypass)
        guardFilter.configurePeaking(1000.0, 8000, Double.POSITIVE_INFINITY, 1.0)
        assertTrue(guardFilter.isBypass)
    }

    @Test
    fun stereoSchroederReverb_nonFiniteInjection_selfHealsWithoutPermanentPoisoning() {
        val state = AudioEffectState(
            isEnabled = true,
            currentPreset = EffectPreset.CUSTOM,
            reverbMode = ReverbMode.LARGE_HALL,
            reverbWetMix = 1000,
            reverbPreDelayMs = 40,
            reverbDamping = 350
        )

        for (sr in listOf(8000, 22050, 48000)) {
            val reverb = StereoSchroederReverb()
            reverb.configure(sr, ReverbMode.LARGE_HALL, state)

            // 块处理注入 NaN / +Inf / -Inf
            val toxicL = DoubleArray(256) { idx ->
                when (idx % 3) {
                    0 -> Double.NaN
                    1 -> Double.POSITIVE_INFINITY
                    else -> Double.NEGATIVE_INFINITY
                }
            }
            val toxicR = DoubleArray(256) { idx ->
                when (idx % 3) {
                    0 -> Double.NEGATIVE_INFINITY
                    1 -> Double.NaN
                    else -> Double.POSITIVE_INFINITY
                }
            }
            reverb.processBlockStereo(toxicL, toxicR, toxicL.size, ReverbMode.LARGE_HALL)
            for (i in toxicL.indices) {
                assertTrue("sr=$sr toxic block L[$i] 应为有限值", toxicL[i].isFinite())
                assertTrue("sr=$sr toxic block R[$i] 应为有限值", toxicR[i].isFinite())
            }

            // 随后连续喂入 8 块正常正弦波（越过 preDelay 与全部梳状延迟线长度），验证自愈无永久中毒
            var totalRmsSq = 0.0
            for (blk in 0 until 8) {
                val bL = DoubleArray(512) { idx -> 0.4 * sin(2.0 * PI * 440.0 * (blk * 512 + idx) / sr) }
                val bR = DoubleArray(512) { idx -> 0.4 * sin(2.0 * PI * 660.0 * (blk * 512 + idx) / sr) }
                reverb.processBlockStereo(bL, bR, bL.size, ReverbMode.LARGE_HALL)
                for (i in bL.indices) {
                    assertTrue("sr=$sr recovery block=$blk L[$i] 应为有限值", bL[i].isFinite())
                    assertTrue("sr=$sr recovery block=$blk R[$i] 应为有限值", bR[i].isFinite())
                    totalRmsSq += bL[i] * bL[i] + bR[i] * bR[i]
                }
            }
            val rms = sqrt(totalRmsSq / (8 * 512 * 2))
            assertTrue("sr=$sr 混响自愈后应恢复正常有效声能 (rms=$rms)", rms > 0.05)

            // 逐样本接口注入非有限值并自愈
            val outPair = FloatArray(2)
            reverb.processStereo(Float.NaN, Float.POSITIVE_INFINITY, ReverbMode.LARGE_HALL, outPair)
            assertTrue(outPair[0].isFinite() && outPair[1].isFinite())
            reverb.processStereo(Float.NEGATIVE_INFINITY, Float.NaN, ReverbMode.LARGE_HALL, outPair)
            assertTrue(outPair[0].isFinite() && outPair[1].isFinite())
            for (k in 0 until 128) {
                val v = (0.35 * sin(2.0 * PI * 500.0 * k / sr)).toFloat()
                reverb.processStereo(v, v, ReverbMode.LARGE_HALL, outPair)
                assertTrue(outPair[0].isFinite() && outPair[1].isFinite())
            }
        }
    }

    @OptIn(UnstableApi::class)
    @Test
    fun conceptMasteringAudioProcessor_floatPcmNonFiniteAndExtremeLowSampleRate_outputsFiniteSamples() {
        try {
            AudioEffectManager.resetForTest()
            PlaybackService.audioFocusDuckGain = 1.0f

            // 拉满全链路特效：10 段含 LowShelf/HighShelf 极限 +12dB + 超重低音 + 3D 拓宽 + 混响 + 响度均衡 + 等响度 + 前置增益
            AudioEffectManager.setPreset(EffectPreset.VIPER_BASS)
            AudioEffectManager.setTenBandFilterType(0, PeqFilterType.LOW_SHELF)
            AudioEffectManager.setTenBandFilterType(9, PeqFilterType.HIGH_SHELF)
            for (band in 0 until 10) {
                AudioEffectManager.setTenBandLevel(band, 1200)
            }
            AudioEffectManager.setBassBoostStrength(1000)
            AudioEffectManager.setVirtualizerStrength(1000)
            AudioEffectManager.setPreampGainDb(12f)
            AudioEffectManager.setReverbMode(ReverbMode.LARGE_HALL)
            AudioEffectManager.setReverbWetMix(900)
            AudioEffectManager.setEqualLoudnessCompensation(true)
            AudioEffectManager.setVolumeNormalizationEnabled(true)

            for (sr in listOf(8000, 22050, 48000)) {
                for (channels in listOf(1, 2)) {
                    val processor = ConceptMasteringAudioProcessor()
                    val fmt = AudioProcessor.AudioFormat(sr, channels, C.ENCODING_PCM_FLOAT)
                    val configured = processor.configure(fmt)
                    assertEquals(sr, configured.sampleRate)
                    assertEquals(channels, configured.channelCount)
                    processor.flush()

                    // 1. 注入包含 NaN / +Inf / -Inf / 极大浮点值的 Float PCM 缓冲区
                    val frames = 256
                    val poisonBuf = ByteBuffer.allocate(frames * channels * 4).order(ByteOrder.LITTLE_ENDIAN)
                    for (i in 0 until frames * channels) {
                        val sample = when (i % 6) {
                            0 -> Float.NaN
                            1 -> Float.POSITIVE_INFINITY
                            2 -> Float.NEGATIVE_INFINITY
                            3 -> 1e30f
                            4 -> -1e30f
                            else -> (0.5 * sin(2.0 * PI * 440.0 * i / sr)).toFloat()
                        }
                        poisonBuf.putFloat(sample)
                    }
                    poisonBuf.flip()
                    processor.queueInput(poisonBuf)
                    val poisonOut = processor.output.order(ByteOrder.LITTLE_ENDIAN)
                    assertEquals(frames * channels * 4, poisonOut.remaining())
                    while (poisonOut.hasRemaining()) {
                        val s = poisonOut.float
                        assertTrue("sr=$sr ch=$channels 毒性输入输出样本必须有限: $s", s.isFinite())
                        assertTrue("sr=$sr ch=$channels 样本必须钳位于 [-1, 1]: $s", abs(s) <= 1.0f)
                    }

                    // 2. 紧随正常正弦波，验证整条母带管线未中毒且输出稳定有限音频
                    val cleanBuf = ByteBuffer.allocate(frames * channels * 4).order(ByteOrder.LITTLE_ENDIAN)
                    for (f in 0 until frames) {
                        val s = (0.35 * sin(2.0 * PI * 350.0 * f / sr)).toFloat()
                        repeat(channels) { cleanBuf.putFloat(s) }
                    }
                    cleanBuf.flip()
                    processor.queueInput(cleanBuf)
                    val cleanOut = processor.output.order(ByteOrder.LITTLE_ENDIAN)
                    assertEquals(frames * channels * 4, cleanOut.remaining())
                    var nonZeroCount = 0
                    while (cleanOut.hasRemaining()) {
                        val s = cleanOut.float
                        assertTrue("sr=$sr ch=$channels 恢复期样本必须有限: $s", s.isFinite())
                        if (abs(s) > 1e-4f) nonZeroCount++
                    }
                    assertTrue("sr=$sr ch=$channels 恢复期应输出有效非零波形", nonZeroCount > frames / 4)
                }
            }

            // 3. 覆盖仅开启响度均衡快路径（Section 2）在 Float PCM NaN/±Infinity 下的安全自愈
            AudioEffectManager.resetForTest()
            AudioEffectManager.setVolumeNormalizationEnabled(true)
            val fastProcessor = ConceptMasteringAudioProcessor()
            fastProcessor.configure(AudioProcessor.AudioFormat(8000, 2, C.ENCODING_PCM_FLOAT))
            fastProcessor.flush()
            val fastBuf = ByteBuffer.allocate(64 * 2 * 4).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until 64 * 2) {
                fastBuf.putFloat(
                    when (i % 4) {
                        0 -> Float.NaN
                        1 -> Float.POSITIVE_INFINITY
                        2 -> Float.NEGATIVE_INFINITY
                        else -> 0.4f
                    }
                )
            }
            fastBuf.flip()
            fastProcessor.queueInput(fastBuf)
            val fastOut = fastProcessor.output.order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(64 * 2 * 4, fastOut.remaining())
            while (fastOut.hasRemaining()) {
                val s = fastOut.float
                assertTrue("响度均衡快路径输出样本必须有限: $s", s.isFinite())
                assertTrue(abs(s) <= 1.0f)
            }
        } finally {
            AudioEffectManager.resetForTest()
            PlaybackService.audioFocusDuckGain = 1.0f
        }
    }

    // =========================================================================
    // 套件 3：CommentTreeEngine 极端环与深度压测
    // =========================================================================

    @Test(timeout = 3000L)
    fun commentTreeEngine_deepReplyChainOver50And2500Levels_neverOverflowsStack() {
        val root = SongComment(
            id = "root_floor",
            userId = "u_root",
            userName = "楼主",
            userAvatar = "",
            content = "主楼评论内容",
            timeFormatted = "1天前"
        )

        // 1. 80 层线性嵌套回复链（超过 50 层，内联上限 4 级）
        val chain80 = (1..80).map { idx ->
            val parentId = if (idx == 1) root.id else "c_${idx - 1}"
            SongComment(
                id = "c_$idx",
                userId = "u_$idx",
                userName = "用户$idx",
                userAvatar = "",
                content = "第${idx}层回复内容",
                timeFormatted = "${idx}分钟前",
                parentId = parentId,
                rootId = root.id,
                replyTargetCommentId = if (idx == 1) null else parentId,
                replyUserName = if (idx == 1) root.userName else "用户${idx - 1}"
            )
        }
        val res80 = buildFloorClusterTree(root, chain80, maxInlineLevel = 4)
        assertTrue(res80.visualItems.isNotEmpty())
        assertEquals(80, res80.totalReplyCountInTree)
        val rows80 = res80.visualItems.filterIsInstance<FloorTreeVisualItem.ClusterCommentRow>()
        val badges80 = res80.visualItems.filterIsInstance<FloorTreeVisualItem.ViewDeepDialogueBadgeRow>()
        assertEquals(4, rows80.size)
        assertEquals(1, badges80.size)
        assertEquals(76, badges80.first().hiddenDeepReplyCount)
        assertEquals(80, badges80.first().conversationChain.dialogueList.size)
        assertEquals(res80.visualItems.size, res80.visualItems.map { it.key }.toSet().size)

        // 2. 极端 2500 层（超越 MAX_COMMENT_TREE_DEPTH = 2048），断言零 StackOverflowError 且所有节点安全承载
        val chain2500 = (1..2500).map { idx ->
            val parentId = if (idx == 1) root.id else "deep_${idx - 1}"
            SongComment(
                id = "deep_$idx",
                userId = "du_$idx",
                userName = "深层用户$idx",
                userAvatar = "",
                content = "超深第${idx}层",
                timeFormatted = "刚刚",
                parentId = parentId,
                rootId = root.id,
                replyTargetCommentId = if (idx == 1) null else parentId
            )
        }
        val res2500 = buildFloorClusterTree(root, chain2500, maxInlineLevel = 4)
        assertTrue(res2500.visualItems.isNotEmpty())
        assertEquals(2500, res2500.totalReplyCountInTree)
        assertEquals(res2500.visualItems.size, res2500.visualItems.map { it.key }.toSet().size)
    }

    @Test(timeout = 3000L)
    fun commentTreeEngine_cyclesDuplicateIdsAndBlankIds_stayUniqueAndCycleFree() {
        val root = SongComment(
            id = "root_cycle",
            userId = "u0",
            userName = "原楼主",
            userAvatar = "",
            content = "测试环路与脏ID",
            timeFormatted = "2小时前"
        )

        val maliciousReplies = listOf(
            // 自引用环
            SongComment(
                id = "self_loop",
                userId = "u1",
                userName = "自指用户",
                userAvatar = "",
                content = "自己回复自己",
                timeFormatted = "1小时前",
                parentId = "self_loop",
                rootId = root.id,
                replyTargetCommentId = "self_loop"
            ),
            // 二元互相引用环 A <-> B
            SongComment(
                id = "cyc_a",
                userId = "u2",
                userName = "用户A",
                userAvatar = "",
                content = "回复B的A",
                timeFormatted = "50分钟前",
                parentId = "cyc_b",
                rootId = root.id,
                replyTargetCommentId = "cyc_b"
            ),
            SongComment(
                id = "cyc_b",
                userId = "u3",
                userName = "用户B",
                userAvatar = "",
                content = "回复A的B",
                timeFormatted = "49分钟前",
                parentId = "cyc_a",
                rootId = root.id,
                replyTargetCommentId = "cyc_a"
            ),
            // 三元闭环 T1 -> T2 -> T3 -> T1
            SongComment(
                id = "tri_1",
                userId = "u4",
                userName = "三角1",
                userAvatar = "",
                content = "三角一",
                timeFormatted = "40分钟前",
                parentId = "tri_3",
                rootId = root.id,
                replyTargetCommentId = "tri_3"
            ),
            SongComment(
                id = "tri_2",
                userId = "u5",
                userName = "三角2",
                userAvatar = "",
                content = "三角二",
                timeFormatted = "39分钟前",
                parentId = "tri_1",
                rootId = root.id,
                replyTargetCommentId = "tri_1"
            ),
            SongComment(
                id = "tri_3",
                userId = "u6",
                userName = "三角3",
                userAvatar = "",
                content = "三角三",
                timeFormatted = "38分钟前",
                parentId = "tri_2",
                rootId = root.id,
                replyTargetCommentId = "tri_2"
            ),
            // 重复 comment.id（3 份相同 id）
            SongComment(
                id = "dup_id",
                userId = "u7",
                userName = "重复者",
                userAvatar = "",
                content = "重复第一条",
                timeFormatted = "30分钟前",
                rootId = root.id
            ),
            SongComment(
                id = "dup_id",
                userId = "u7",
                userName = "重复者",
                userAvatar = "",
                content = "重复第二条",
                timeFormatted = "29分钟前",
                rootId = root.id
            ),
            SongComment(
                id = " dup_id ",
                userId = "u7",
                userName = "重复者",
                userAvatar = "",
                content = "带空格重复第三条",
                timeFormatted = "28分钟前",
                rootId = root.id
            ),
            // 多条空 id == "" 与纯空白 id（含完全相同文案）
            SongComment(
                id = "",
                userId = "u8",
                userName = "匿名1",
                userAvatar = "",
                content = "空ID评论",
                timeFormatted = "20分钟前",
                rootId = root.id
            ),
            SongComment(
                id = "",
                userId = "u8",
                userName = "匿名1",
                userAvatar = "",
                content = "空ID评论",
                timeFormatted = "20分钟前",
                rootId = root.id
            ),
            SongComment(
                id = "   ",
                userId = "u9",
                userName = "匿名2",
                userAvatar = "",
                content = "空白ID评论",
                timeFormatted = "10分钟前",
                rootId = root.id
            )
        )

        val result = buildFloorClusterTree(root, maliciousReplies, maxInlineLevel = 4)
        assertTrue(result.visualItems.isNotEmpty())

        val commentRows = result.visualItems.filterIsInstance<FloorTreeVisualItem.ClusterCommentRow>()
        val renderedIds = commentRows.map { it.comment.id }
        val renderedKeys = result.visualItems.map { it.key }

        // 无重复节点、无重复 key、无空白 id
        assertEquals("渲染出的 comment.id 必须严格唯一无重复污染", renderedIds.size, renderedIds.toSet().size)
        assertEquals("visualItems key 必须严格唯一", renderedKeys.size, renderedKeys.toSet().size)
        assertTrue("所有空/空白 id 必须被赋予非空合成键", renderedIds.all { it.isNotBlank() })
        assertEquals("dup_id 去重后只能出现 1 次", 1, renderedIds.count { it == "dup_id" })
        // 环路与去重后有效节点总数应为：1(self) + 2(cyc) + 3(tri) + 1(dup) + 3(anon) = 10
        assertEquals(10, result.totalReplyCountInTree)
        assertEquals(10, commentRows.size)
    }

    // =========================================================================
    // 套件 4：KrcDecoder 损坏流与确定性释放测试
    // =========================================================================

    @Test(timeout = 5000L)
    fun krcDecoder_truncatedZlibInvalidMagicAndBombPayloads_returnEmptySafely() {
        val sampleKrcText = "[1000,2000]<0,500,0>微<500,500,0>风<1000,500,0>音<1500,500,0>乐"
        val validKrcBytes = encodeKrcBytes(sampleKrcText)
        assertEquals(sampleKrcText, KrcDecoder.decodeKrcBytes(validKrcBytes))

        // 1. 空、短字节、仅魔数、非法魔数
        assertEquals("", KrcDecoder.decodeKrcBytes(ByteArray(0)))
        assertEquals("", KrcDecoder.decodeKrcBytes(byteArrayOf('k'.code.toByte(), 'r'.code.toByte())))
        assertEquals("", KrcDecoder.decodeKrcBytes("krc1".toByteArray(Charsets.US_ASCII)))
        assertEquals("", KrcDecoder.decodeKrcBytes("krc2".toByteArray(Charsets.US_ASCII) + validKrcBytes.copyOfRange(4, validKrcBytes.size)))
        assertEquals("", KrcDecoder.decodeKrcBytes(ByteArray(64)))
        assertEquals("", KrcDecoder.decodeKrc("!!!not-valid-base64@@@"))

        // 2. 逐字节截断合法 Zlib 荷载（每一个截断点都必须安全返回 "" 且不挂起/不崩溃）
        for (cutLen in 5 until validKrcBytes.size) {
            val truncated = validKrcBytes.copyOf(cutLen)
            assertEquals("截断长度=$cutLen 必须返回空串", "", KrcDecoder.decodeKrcBytes(truncated))
            val b64Truncated = Base64.getEncoder().encodeToString(truncated)
            assertEquals("Base64 截断长度=$cutLen 必须返回空串", "", KrcDecoder.decodeKrc(b64Truncated))
        }

        // 3. 超过 2MB 解压上限的高压缩比炸弹流（3MB 全 'A' 压缩后仅数 KB），必须被拦截返回 "" 且释放 Inflater
        val bombPlain = "A".repeat(3 * 1024 * 1024)
        val bombKrc = encodeKrcBytes(bombPlain)
        assertEquals("超出 2MB 上限的 KRC 解压炸弹必须拦截返回空串", "", KrcDecoder.decodeKrcBytes(bombKrc))
    }

    @Test(timeout = 5000L)
    fun krcDecoder_highIterationCorruptAndValidMix_releasesInflaterDeterministically() {
        val rng = Random(20261207L)
        val validText = "[2000,1800]<0,600,0>晴<600,600,0>天"
        val validBytes = encodeKrcBytes(validText)
        val validB64 = Base64.getEncoder().encodeToString(validBytes)
        val magic = "krc1".toByteArray(Charsets.US_ASCII)

        for (iter in 0 until 1200) {
            when (iter % 4) {
                0 -> {
                    // 随机噪声字节 + 合法 krc1 魔数
                    val noise = ByteArray(4 + 8 + rng.nextInt(120))
                    System.arraycopy(magic, 0, noise, 0, 4)
                    for (j in 4 until noise.size) noise[j] = rng.nextInt(256).toByte()
                    assertEquals("", KrcDecoder.decodeKrcBytes(noise))
                }
                1 -> {
                    // 随机截断的合法 Zlib 流
                    val cut = 5 + (iter % (validBytes.size - 5).coerceAtLeast(1))
                    assertEquals("", KrcDecoder.decodeKrcBytes(validBytes.copyOf(cut)))
                }
                2 -> {
                    // 非法魔数随机字节
                    val badMagic = ByteArray(32) { rng.nextInt(256).toByte() }
                    badMagic[0] = 'X'.code.toByte()
                    assertEquals("", KrcDecoder.decodeKrc(Base64.getEncoder().encodeToString(badMagic)))
                }
                else -> {
                    // 合法流回归验证（确认高频异常路径不会影响后续正常解码）
                    assertEquals(validText, KrcDecoder.decodeKrc(validB64))
                }
            }
        }
    }

    // =========================================================================
    // 套件 5：AtomicFilePersistence 与 Gson 全模型空值清洗测试
    // =========================================================================

    @Test
    fun atomicFilePersistence_writeJsonAtomically_preservesExistingFileOnWriteFailure() {
        val tempDir = Files.createTempDirectory("breeze_atomic_write_").toFile()
        try {
            val target = File(tempDir, "nested/state.json")

            // 1. 首次原子写入成功（含自动创建父目录）
            AtomicFilePersistence.writeJsonAtomically(target) { writer ->
                writer.write("""{"version":1,"status":"intact"}""")
            }
            assertTrue(target.exists())
            assertEquals("""{"version":1,"status":"intact"}""", target.readModuleSourceText(Charsets.UTF_8))

            // 2. 写回调写出半截 JSON 后抛出 RuntimeException：原文件必须完好无损且临时文件已清理
            try {
                AtomicFilePersistence.writeJsonAtomically(target) { writer ->
                    writer.write("""{"version":2,"truncated":""")
                    writer.flush()
                    throw IllegalStateException("simulated write failure")
                }
                fail("写回调异常必须向上传播")
            } catch (e: IllegalStateException) {
                assertEquals("simulated write failure", e.message)
            }
            assertEquals("""{"version":1,"status":"intact"}""", target.readModuleSourceText(Charsets.UTF_8))

            // 3. 写回调抛出 IOException：原文件同样完好无损
            try {
                AtomicFilePersistence.writeJsonAtomically(target) { writer ->
                    writer.write("HALF_WRITTEN")
                    throw IOException("simulated disk full")
                }
                fail("IOException 必须向上传播")
            } catch (e: IOException) {
                assertEquals("simulated disk full", e.message)
            }
            assertEquals("""{"version":1,"status":"intact"}""", target.readModuleSourceText(Charsets.UTF_8))

            // 4. 后续正常覆盖写入成功且无残留临时文件
            AtomicFilePersistence.writeJsonAtomically(target) { writer ->
                writer.write("""{"version":3,"status":"updated"}""")
            }
            assertEquals("""{"version":3,"status":"updated"}""", target.readModuleSourceText(Charsets.UTF_8))
            val leftovers = target.parentFile?.listFiles()?.filter { it.name != target.name }.orEmpty()
            assertTrue("原子落盘后不应残留临时/替换文件: $leftovers", leftovers.isEmpty())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun atomicFilePersistence_backupCorruptFileIfNeeded_keepsOnlyLatestThreeBackups() {
        val tempDir = Files.createTempDirectory("breeze_corrupt_bak_").toFile()
        try {
            val target = File(tempDir, "user_store.json")
            for (round in 1..5) {
                target.writeText("corrupt_payload_$round", Charsets.UTF_8)
                val backup = AtomicFilePersistence.backupCorruptFileIfNeeded(target, maxBackups = 3)
                assertNotNull("第 $round 次备份应返回非空备份文件", backup)
                assertTrue(backup!!.exists())
                assertFalse("备份后原损坏文件应已被移出", target.exists())
                if (round < 5) {
                    Thread.sleep(20L)
                }
            }

            val retained = tempDir.listFiles { f ->
                f.isFile && f.name.startsWith("${target.name}.corrupt.") && f.name.endsWith(".bak")
            }.orEmpty()
            assertEquals("连续 5 次备份后应仅保留最新 3 份 .corrupt.*.bak", 3, retained.size)
            val retainedContents = retained.map { it.readModuleSourceText(Charsets.UTF_8) }.toSet()
            assertEquals(
                setOf("corrupt_payload_3", "corrupt_payload_4", "corrupt_payload_5"),
                retainedContents
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun gsonSanitizingAdapter_missingFieldsAndExplicitNullsAcrossCoreModels_zeroNpe() {
        val gson = KugouSigner.gson

        // 1. LocalAudioTrack（缺字段 + 显式 null + 集合内含 null）
        val emptyTrack = gson.fromJson("{}", LocalAudioTrack::class.java)
        assertNotNull(emptyTrack)
        assertEquals("", emptyTrack.title)
        assertEquals("MP3", emptyTrack.format)
        assertEquals(LocalAudioQualityTier.LOSSY, emptyTrack.qualityTier)
        assertTrue(emptyTrack.artists.isEmpty())
        assertNotNull(emptyTrack.toSong())

        val nullTrack = gson.fromJson(
            """{"id":null,"uri":null,"fileName":null,"folderId":null,"folderName":null,"title":null,"artist":null,"artists":[null,"周杰伦"],"album":null,"year":null,"format":null,"qualityTier":null,"coverFilePath":null,"embeddedLyric":null,"sidecarLyricUri":null,"manualLyricUri":null}""",
            LocalAudioTrack::class.java
        )
        assertEquals("", nullTrack.id)
        assertEquals("", nullTrack.title)
        assertEquals(listOf("周杰伦"), nullTrack.artists)
        assertEquals("MP3", nullTrack.format)
        assertEquals(LocalAudioQualityTier.LOSSY, nullTrack.qualityTier)
        assertEquals("MP3", nullTrack.playerQualityCapsuleLabel)
        assertNotNull(nullTrack.toSong())

        // 2. LocalListenStatsStore（缺字段 + 显式 null + 嵌套 null 项）
        val emptyStats = gson.fromJson("{}", LocalListenStatsStore::class.java)
        assertTrue(emptyStats.deviceId.isNotBlank())
        assertTrue(emptyStats.tracks.isEmpty())
        assertTrue(emptyStats.events.isEmpty())

        val nullStats = gson.fromJson(
            """{"version":0,"deviceId":null,"tracks":{"":null,"k1":{"songKey":null,"song":null,"totalPlayCount":-3,"totalPlayedMs":-10},"k_null":null},"events":[null,{"eventId":null,"songKey":null,"deviceId":null,"syncSource":null}]}""",
            LocalListenStatsStore::class.java
        )
        assertEquals(1, nullStats.version)
        assertEquals("local_android", nullStats.deviceId)
        assertEquals(1, nullStats.tracks.size)
        val cleanedRec = nullStats.tracks["k1"]!!
        assertEquals("k1", cleanedRec.songKey)
        assertEquals("", cleanedRec.song.title)
        assertEquals(0, cleanedRec.totalPlayCount)
        assertEquals(0L, cleanedRec.totalPlayedMs)
        assertEquals(1, nullStats.events.size)
        assertTrue(nullStats.events[0].eventId.isNotBlank())
        assertEquals("local_android", nullStats.events[0].deviceId)

        // 3. PersistedLocalPlaylistStore（缺字段 + 显式 null + 嵌套列表/Map null 元素）
        val emptyPlStore = gson.fromJson("{}", PersistedLocalPlaylistStore::class.java)
        assertTrue(emptyPlStore.localPlaylists.isEmpty())
        assertTrue(emptyPlStore.cloudPlaylistLocalTracks.isEmpty())
        assertTrue(emptyPlStore.cloudPlaylistMergedOrders.isEmpty())

        val nullPlStore = gson.fromJson(
            """{"version":0,"localPlaylists":[null,{"id":null,"title":null,"description":null,"coverUrl":null,"songs":[null,{"id":null,"title":null,"artist":null,"availableQualities":[null,"HIGH"]}]}],"cloudPlaylistLocalTracks":{"":null,"pl1":[null,{"id":"s1","title":null}],"pl_empty":[null]},"cloudPlaylistMergedOrders":{"pl1":[null,"","s1"],"": ["x"]}}""",
            PersistedLocalPlaylistStore::class.java
        )
        assertEquals(1, nullPlStore.version)
        assertEquals(1, nullPlStore.localPlaylists.size)
        assertEquals("", nullPlStore.localPlaylists[0].title)
        assertEquals(1, nullPlStore.localPlaylists[0].songs.size)
        assertNotNull(nullPlStore.localPlaylists[0].toPlaylist())
        assertEquals(1, nullPlStore.cloudPlaylistLocalTracks["pl1"]?.size)
        assertEquals(listOf("s1"), nullPlStore.cloudPlaylistMergedOrders["pl1"])

        // 4. SavedAccount
        val nullAccount = gson.fromJson(
            """{"userId":null,"nickname":null,"avatarUrl":null,"completedDay":null}""",
            SavedAccount::class.java
        )
        assertEquals("", nullAccount.userId)
        assertEquals("酷狗用户", nullAccount.nickname)
        assertEquals("", nullAccount.avatarUrl)
        assertNull(nullAccount.completedDay)

        // 5. KugouSession
        val nullSession = gson.fromJson(
            """{"userId":null,"token":null,"t1":null,"vipToken":null,"loginChannel":null,"loginPlat":null}""",
            KugouSession::class.java
        )
        assertEquals("", nullSession.userId)
        assertEquals("", nullSession.token)
        assertTrue(nullSession.resolvedLoginPlat() > 0)
        assertFalse(nullSession.isQrWebSession())

        // 6. LyricData
        val nullLyric = gson.fromJson(
            """{"lines":[null,{"startTimeMs":1000,"durationMs":2000,"text":null,"words":[null,{"startTimeMs":1000,"durationMs":500,"text":null}]}],"rawText":null,"isKrc":true}""",
            LyricData::class.java
        )
        assertEquals("", nullLyric.rawText)
        assertEquals(1, nullLyric.lines.size)
        assertEquals("", nullLyric.lines[0].text)
        assertEquals(1, nullLyric.lines[0].words.size)
        assertEquals("", nullLyric.lines[0].words[0].text)
        assertFalse(nullLyric.hasTranslation)
        assertNotNull(nullLyric.buildTimeline(60_000L))

        // 7. RecognizedSongRecord
        val nullRecognized = gson.fromJson(
            """{"song":null,"confidencePercent":180,"recognizedAtMs":12345}""",
            RecognizedSongRecord::class.java
        )
        assertEquals("", nullRecognized.song.id)
        assertEquals("", nullRecognized.song.title)
        assertEquals(100, nullRecognized.confidencePercent)

        // 8. RankItem
        val nullRank = gson.fromJson(
            """{"rankId":8888,"rankName":null,"coverUrl":null,"updateFrequency":null,"topSongsPreview":[null,"七里香"],"category":null}""",
            RankItem::class.java
        )
        assertEquals("", nullRank.rankName)
        assertEquals("", nullRank.coverUrl)
        assertEquals("每日更新", nullRank.updateFrequency)
        assertEquals("官方热榜", nullRank.category)
        assertEquals(listOf("七里香"), nullRank.topSongsPreview)

        // 9. SavedPlayQueue（包含 currentIndex 越界钳制与 null 歌曲清洗）
        val nullQueue = gson.fromJson(
            """{"id":null,"title":null,"songs":[null,{"id":"q1","title":null,"artist":null,"availableQualities":null}],"currentIndex":999,"sourceKey":null}""",
            SavedPlayQueue::class.java
        )
        assertEquals("", nullQueue.id)
        assertEquals("", nullQueue.title)
        assertEquals("", nullQueue.sourceKey)
        assertEquals(1, nullQueue.songs.size)
        assertEquals(0, nullQueue.currentIndex)
        assertEquals("", nullQueue.songs[0].title)
        assertTrue(nullQueue.songs[0].availableQualities.isEmpty())

        // 10. DeviceIdentity & DownloadTaskItem
        val nullDevice = gson.fromJson("{}", DeviceIdentity::class.java)
        assertEquals("02:00:00:00:00:00", nullDevice.mac)
        assertEquals("-", nullDevice.dfid)

        val nullDownload = gson.fromJson(
            """{"taskId":null,"song":null,"requestedQuality":null,"actualQuality":null,"status":null,"fileName":null,"savedAudioPath":null,"savedLrcPath":null}""",
            DownloadTaskItem::class.java
        )
        assertEquals("", nullDownload.taskId)
        assertEquals(AudioQuality.STANDARD, nullDownload.requestedQuality)
        assertEquals(DownloadTaskStatus.FAILED, nullDownload.status)
        assertEquals("", nullDownload.song.title)
    }

    @Test
    fun gsonSanitizingAdapter_tasteProfileNestedSlotMapAndDownloadTaskStatusRepair_safeRegression() {
        // 验证 PersistedTasteProfile 嵌套 timeSlotFeatureScores 清洗（含 null/空白键/有效值）
        val profile = KugouSigner.gson.fromJson(
            """{"version":0,"artistSignals":{"":null,"周杰伦":null},"timeSlotFeatureScores":{"MORNING":{"pop":3.5,"":1.0,"bad":null},"":{"x":2.0},"EVENING":null},"recentFmPositives":[null]}""",
            PersistedTasteProfile::class.java
        )
        assertEquals(1, profile.version)
        assertEquals(mapOf("pop" to 3.5), profile.timeSlotFeatureScores["MORNING"])
        assertFalse(profile.timeSlotFeatureScores.containsKey(""))
        assertFalse(profile.timeSlotFeatureScores.containsKey("EVENING"))
        assertTrue(profile.recentFmPositives.isEmpty())

        // 验证 MusicDownloadManager.repairInterruptedRestoredTasks 对裸 Gson 注入 null status 的空值防御
        val validItemJson = KugouSigner.gson.toJson(
            DownloadTaskItem(
                taskId = "t_null",
                song = Song(id = "1", title = "A", artist = "B"),
                requestedQuality = AudioQuality.STANDARD,
                actualQuality = AudioQuality.STANDARD,
                status = DownloadTaskStatus.QUEUED,
                fileName = "a.mp3"
            )
        )
        val nullStatusJson = validItemJson.replace("\"status\":\"QUEUED\"", "\"status\":null")
        assertTrue(nullStatusJson.contains("\"status\":null"))
        val rawNullStatusItem = Gson().fromJson(nullStatusJson, DownloadTaskItem::class.java)
        val activeItem = DownloadTaskItem(
            taskId = "t_active",
            song = Song(id = "2", title = "C", artist = "D"),
            requestedQuality = AudioQuality.HIGH,
            status = DownloadTaskStatus.DOWNLOADING
        )
        val completedItem = DownloadTaskItem(
            taskId = "t_done",
            song = Song(id = "3", title = "E", artist = "F"),
            requestedQuality = AudioQuality.LOSSLESS,
            status = DownloadTaskStatus.COMPLETED
        )
        val (repaired, repairedAny) = MusicDownloadManager.repairInterruptedRestoredTasks(
            listOf(rawNullStatusItem, activeItem, completedItem)
        )
        assertTrue(repairedAny)
        assertEquals(DownloadTaskStatus.FAILED, repaired[0].status)
        assertEquals(DownloadTaskStatus.FAILED, repaired[1].status)
        assertEquals(DownloadTaskStatus.COMPLETED, repaired[2].status)

        // 验证 KugouPlaylistCloudSyncApi 严格 JSON 文档解析（Strictness.STRICT）
        val validJsonObj = decodeEncryptedJsonResponse("""{"status":1,"data":{"ok":true}}""".toByteArray(Charsets.UTF_8), "0123456789abcdef")
        assertNotNull(validJsonObj)
        assertEquals(1, validJsonObj!!.get("status").asInt)
        // 多 JSON 拼接与尾随垃圾不能被严格文档校验误判为合法明文 JSON
        val concatenatedObjects = decodeEncryptedJsonResponse("""{"status":1} {"extra":2}""".toByteArray(Charsets.UTF_8), "0123456789abcdef")
        assertNull(concatenatedObjects)
        val nonStrictTrailing = decodeEncryptedJsonResponse("""{"status":1}TRAILING_GARBAGE""".toByteArray(Charsets.UTF_8), "0123456789abcdef")
        assertNull(nonStrictTrailing)
    }

    // =========================================================================
    // 套件 6：安全守卫与基础模型边界测试
    // =========================================================================

    @Test
    fun commentEmojiParser_intMinValueHashCollision_neverThrowsArrayIndexOutOfBounds() {
        val collisionCode = "polygenelubricants"
        assertEquals("确认测试碰撞码的 JVM hashCode 严格等于 Int.MIN_VALUE", Int.MIN_VALUE, collisionCode.hashCode())

        val formatted = KugouCommentEmojiParser.formatContent("好听[em]$collisionCode[/em]循环播放")
        assertFalse("表情标签应被成功替换而非原样保留", formatted.contains("[em]"))
        assertTrue(formatted.startsWith("好听"))
        assertTrue(formatted.endsWith("循环播放"))

        val singleEmoji = KugouCommentEmojiParser.parseEmojiContent("[em]$collisionCode[/em]")
        assertTrue("Int.MIN_VALUE 碰撞码应稳定映射为非空回退 Emoji", singleEmoji.isNotBlank())

        val weiboParsed = KugouCommentEmojiParser.parseWeiboReplyChain("同意[em]$collisionCode[/em]//@乐迷:原评[em]$collisionCode[/em]")
        assertFalse(weiboParsed.cleanContent.contains("[em]"))
        assertEquals("乐迷", weiboParsed.targetUserName)
    }

    @Test(timeout = 3000L)
    fun fileAndImageSecurityGuards_randomGarbageFailsClosedAndInvalidTargetDimensionsNeverDivideByZero() {
        // 1. 未知随机垃圾字节严格 Fail-Closed 返回 false
        val rng = Random(42L)
        for (size in listOf(1, 8, 16, 64, 512)) {
            val garbage = ByteArray(size)
            rng.nextBytes(garbage)
            // 避免偶然撞中已知图片魔数头
            garbage[0] = 0x5A
            assertFalse(
                "随机未知垃圾字节 (size=$size) 必须严格 Fail-Closed 返回 false",
                FileAndImageSecurityGuards.isSafeImagePayload(garbage)
            )
            assertFalse(SecurityGuards.isSafeImagePayload(garbage))
        }
        assertFalse(FileAndImageSecurityGuards.isSafeImagePayload(ByteArray(0)))
        assertFalse(FileAndImageSecurityGuards.isSafeImagePayload("not an image payload at all".toByteArray(Charsets.UTF_8)))
        // 截断 PNG 头（缺少宽高字段）同样 Fail-Closed
        assertFalse(FileAndImageSecurityGuards.isSafeImagePayload(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)))

        // 对照：合法正常尺寸 PNG 头应通过校验
        val validPng = buildMinimalPngHeaderBytes(1024, 1024)
        assertTrue(FileAndImageSecurityGuards.isSafeImagePayload(validPng))

        // 2. decodeBoundedBitmap 传入 targetMaxDimensionPx = 0 / -1 / Int.MIN_VALUE 零 ArithmeticException / 零死循环
        val invalidTargets = listOf(0, -1, -2048, Int.MIN_VALUE)
        for (targetPx in invalidTargets) {
            // JVM 单测环境下 BitmapFactory 返回 null，此处核心断言不抛出 ArithmeticException 且瞬时完成
            FileAndImageSecurityGuards.decodeBoundedBitmap(
                bytes = validPng,
                targetMaxDimensionPx = targetPx
            )
            SecurityGuards.decodeBoundedBitmap(
                bytes = validPng,
                targetMaxDimensionPx = targetPx,
                hardMaxDimensionPx = 0,
                hardMaxTotalPixels = -1L
            )
        }
    }

    @Test(timeout = 5000L)
    fun networkSecurityGuards_blocksIpv6ReservedRangesAndStripsSensitiveHeadersOnCrossOriginOrDowngradeRedirect() {
        // 1. IPv6 保留段显式拦截：RFC 6666 (100::/64)、ORCHID (2001:10::/28)、ORCHIDv2 (2001:20::/28)
        assertTrue("应拦截 RFC 6666 丢弃段 100::1", NetworkSecurityGuards.isNonPublicInetAddress(InetAddress.getByName("100::1")))
        assertTrue("应拦截 ORCHID 2001:10::1", NetworkSecurityGuards.isNonPublicInetAddress(InetAddress.getByName("2001:10::1")))
        assertTrue("应拦截 ORCHIDv2 2001:20::1", NetworkSecurityGuards.isNonPublicInetAddress(InetAddress.getByName("2001:20::1")))
        assertTrue(SecurityGuards.isNonPublicInetAddress(InetAddress.getByName("100::ffff")))
        assertTrue(SecurityGuards.isNonPublicInetAddress(InetAddress.getByName("2001:1f::1")))
        assertTrue(SecurityGuards.isNonPublicInetAddress(InetAddress.getByName("2001:2f::1")))

        // 对照：合法公网 IPv6 不被误杀
        assertFalse(NetworkSecurityGuards.isNonPublicInetAddress(InetAddress.getByName("2606:4700:4700::1111")))
        assertFalse(NetworkSecurityGuards.isNonPublicInetAddress(InetAddress.getByName("2001:4860:4860::8888")))

        // 2. stripSensitiveHeadersOnRedirect 单元测试（同源保留、跨源与 HTTPS 降级剥离）
        val initialHeaders = mapOf(
            "Authorization" to "Bearer secret_token",
            "Cookie" to "session=abc123",
            "Proxy-Authorization" to "Basic xyz",
            "X-Api-Key" to "api_secret",
            "X-Auth-Token" to "auth_secret",
            "User-Agent" to "BreezeMusic-Test",
            "Range" to "bytes=0-1023"
        )
        val sameOrigin = NetworkSecurityGuards.stripSensitiveHeadersOnRedirect(
            headers = initialHeaders,
            fromUrl = "https://cdn.kugou.com/audio/1.flac".toHttpUrl(),
            toUrl = "https://cdn.kugou.com/audio/2.flac".toHttpUrl()
        )
        assertEquals("同源重定向应保留全部头", initialHeaders, sameOrigin)

        val crossHost = NetworkSecurityGuards.stripSensitiveHeadersOnRedirect(
            headers = initialHeaders,
            fromUrl = "https://cdn1.kugou.com/audio/1.flac".toHttpUrl(),
            toUrl = "https://cdn2.kugou.com/audio/2.flac".toHttpUrl()
        )
        assertNull(crossHost["Authorization"])
        assertNull(crossHost["Cookie"])
        assertNull(crossHost["Proxy-Authorization"])
        assertNull(crossHost["X-Api-Key"])
        assertNull(crossHost["X-Auth-Token"])
        assertEquals("BreezeMusic-Test", crossHost["User-Agent"])
        assertEquals("bytes=0-1023", crossHost["Range"])

        val httpsDowngrade = NetworkSecurityGuards.stripSensitiveHeadersOnRedirect(
            headers = initialHeaders,
            fromUrl = "https://cdn.kugou.com/audio/1.flac".toHttpUrl(),
            toUrl = "http://cdn.kugou.com/audio/2.flac".toHttpUrl()
        )
        assertNull("HTTPS 降级 HTTP 必须剥离 Authorization", httpsDowngrade["Authorization"])
        assertNull("HTTPS 降级 HTTP 必须剥离 Cookie", httpsDowngrade["Cookie"])
        assertEquals("BreezeMusic-Test", httpsDowngrade["User-Agent"])

        // 3. MockWebServer 端到端验证 executeSafeExternalMediaGet 跨源 302 重定向自动剥离敏感头
        MockWebServer().use { originServer ->
            MockWebServer().use { targetServer ->
                originServer.enqueue(
                    MockResponse()
                        .setResponseCode(302)
                        .addHeader("Location", "http://cdn2.kugou.com:${targetServer.port}/final.flac")
                )
                targetServer.enqueue(MockResponse().setResponseCode(200).setBody("OK"))

                val localDns = object : Dns {
                    override fun lookup(hostname: String): List<InetAddress> {
                        return if (hostname.endsWith(".kugou.com")) {
                            listOf(InetAddress.getByName("127.0.0.1"))
                        } else {
                            Dns.SYSTEM.lookup(hostname)
                        }
                    }
                }
                val testClient = OkHttpClient.Builder().dns(localDns).build()

                NetworkSecurityGuards.executeSafeExternalMediaGet(
                    baseClient = testClient,
                    initialUrl = "http://cdn1.kugou.com:${originServer.port}/entry",
                    headers = mapOf(
                        "Authorization" to "Bearer top_secret",
                        "Cookie" to "kugou_sid=secret",
                        "User-Agent" to "BreezeGuardUA",
                        "Range" to "bytes=0-15"
                    ),
                    allowEntryLoopbackForTest = true
                ).use { resp ->
                    assertEquals(200, resp.code)
                }

                val firstHopReq = originServer.takeRequest()
                assertEquals("Bearer top_secret", firstHopReq.getHeader("Authorization"))
                assertEquals("kugou_sid=secret", firstHopReq.getHeader("Cookie"))

                val secondHopReq = targetServer.takeRequest()
                assertNull("跨源重定向目标绝不能收到 Authorization", secondHopReq.getHeader("Authorization"))
                assertNull("跨源重定向目标绝不能收到 Cookie", secondHopReq.getHeader("Cookie"))
                assertEquals("BreezeGuardUA", secondHopReq.getHeader("User-Agent"))
                assertEquals("bytes=0-15", secondHopReq.getHeader("Range"))
            }
        }
    }

    @Test
    fun lyricDataBuildTimeline_outOfOrderTimestamps_neverThrowsIllegalArgumentException() {
        // 1. 普通 LRC 乱序时间戳（包含时间戳倒退与重复）
        val outOfOrderLrc = LyricData(
            lines = listOf(
                LyricLine(startTimeMs = 30_000L, durationMs = 4_000L, text = "第三句先出现"),
                LyricLine(startTimeMs = 10_000L, durationMs = 3_000L, text = "第一句倒退"),
                LyricLine(startTimeMs = 25_000L, durationMs = 2_000L, text = "第二句交错"),
                LyricLine(startTimeMs = 5_000L, durationMs = 3_000L, text = "末行远小于前一行")
            ),
            isKrc = false
        )
        val timelineLrc = outOfOrderLrc.buildTimeline(songDurationMs = 20_000L)
        assertFalse(timelineLrc.isEmpty)
        assertTrue(timelineLrc.items.all { it.endTimeMs >= it.startTimeMs && it.durationMs >= 0L })

        // 2. KRC 逐字乱序时间戳（含逐字结束时间超前与末行起点晚于歌曲总时长）
        val outOfOrderKrc = LyricData(
            lines = listOf(
                LyricLine(
                    startTimeMs = 40_000L,
                    durationMs = 5_000L,
                    text = "乱序KRC首行",
                    words = listOf(LyricWord(40_000L, 10_000L, "乱序"))
                ),
                LyricLine(
                    startTimeMs = 12_000L,
                    durationMs = 2_000L,
                    text = "倒退KRC次行",
                    words = listOf(LyricWord(12_000L, 1_500L, "倒退"))
                ),
                LyricLine(
                    startTimeMs = 50_000L,
                    durationMs = 3_000L,
                    text = "超越总时长末行"
                )
            ),
            isKrc = true
        )
        val timelineKrc = outOfOrderKrc.buildTimeline(songDurationMs = 35_000L)
        assertFalse(timelineKrc.isEmpty)
        assertTrue(timelineKrc.items.all { it.endTimeMs >= it.startTimeMs && it.durationMs >= 0L })
    }

    // =========================================================================
    // 辅助二进制构造器（纯内存构造，零外部依赖）
    // =========================================================================

    private fun writeBe24(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun writeBe32(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 24) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun writeBe64(out: ByteArrayOutputStream, value: Long) {
        for (shift in 56 downTo 0 step 8) {
            out.write(((value ushr shift) and 0xFFL).toInt())
        }
    }

    private fun writeLe32(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
    }

    private fun wrapId3v23Header(body: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(10 + body.size)
        out.write("ID3".toByteArray(Charsets.US_ASCII))
        out.write(3) // v2.3
        out.write(0)
        out.write(0)
        val size = body.size
        out.write((size ushr 21) and 0x7F)
        out.write((size ushr 14) and 0x7F)
        out.write((size ushr 7) and 0x7F)
        out.write(size and 0x7F)
        out.write(body)
        return out.toByteArray()
    }

    private fun buildValidId3v23Bytes(title: String, artist: String): ByteArray {
        val frames = ByteArrayOutputStream()
        fun addTextFrame(id: String, value: String) {
            val utf8 = value.toByteArray(Charsets.UTF_8)
            val payload = ByteArray(1 + utf8.size)
            payload[0] = 3 // UTF-8
            System.arraycopy(utf8, 0, payload, 1, utf8.size)
            frames.write(id.toByteArray(Charsets.US_ASCII))
            writeBe32(frames, payload.size)
            frames.write(0)
            frames.write(0)
            frames.write(payload)
        }
        addTextFrame("TIT2", title)
        addTextFrame("TPE1", artist)
        return wrapId3v23Header(frames.toByteArray())
    }

    private fun buildFlacStreamInfoBlock(
        sampleRate: Int,
        channels: Int,
        bitDepth: Int,
        totalSamples: Long
    ): ByteArray {
        val buf = ByteArray(34)
        buf[10] = ((sampleRate ushr 12) and 0xFF).toByte()
        buf[11] = ((sampleRate ushr 4) and 0xFF).toByte()
        buf[12] = (((sampleRate and 0x0F) shl 4) or
            (((channels - 1) and 0x07) shl 1) or
            (((bitDepth - 1) ushr 4) and 0x01)).toByte()
        buf[13] = ((((bitDepth - 1) and 0x0F) shl 4) or
            ((totalSamples ushr 32) and 0x0FL).toInt()).toByte()
        buf[14] = ((totalSamples ushr 24) and 0xFFL).toByte()
        buf[15] = ((totalSamples ushr 16) and 0xFFL).toByte()
        buf[16] = ((totalSamples ushr 8) and 0xFFL).toByte()
        buf[17] = (totalSamples and 0xFFL).toByte()
        return buf
    }

    private fun buildMinimalValidFlacBytes(
        sampleRate: Int,
        channels: Int,
        bitDepth: Int,
        totalSamples: Long,
        comments: Map<String, String>,
        audioPayload: ByteArray = ByteArray(64)
    ): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("fLaC".toByteArray(Charsets.US_ASCII))
        val streamInfo = buildFlacStreamInfoBlock(sampleRate, channels, bitDepth, totalSamples)
        val hasComments = comments.isNotEmpty()
        out.write(if (hasComments) 0 else 0x80)
        writeBe24(out, streamInfo.size)
        out.write(streamInfo)
        if (hasComments) {
            val vcBytes = AudioMetadataEmbedder.buildVorbisCommentBlock("BreezeTest", comments)
            out.write(0x80 or 4)
            writeBe24(out, vcBytes.size)
            out.write(vcBytes)
        }
        out.write(audioPayload)
        return out.toByteArray()
    }

    private fun buildMinimalPngHeaderBytes(width: Int, height: Int): ByteArray {
        val buf = ByteBuffer.allocate(32).order(ByteOrder.BIG_ENDIAN)
        buf.put(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        buf.putInt(13)
        buf.put("IHDR".toByteArray(Charsets.US_ASCII))
        buf.putInt(width)
        buf.putInt(height)
        buf.put(byteArrayOf(8, 6, 0, 0, 0))
        return buf.array()
    }

    private fun encodeKrcBytes(plainText: String): ByteArray {
        val compressedOut = ByteArrayOutputStream()
        DeflaterOutputStream(compressedOut).use { deflater ->
            deflater.write(plainText.toByteArray(Charsets.UTF_8))
            deflater.finish()
        }
        val compressed = compressedOut.toByteArray()
        val xorKey = intArrayOf(64, 71, 97, 119, 94, 50, 116, 71, 81, 54, 49, 45, 206, 210, 110, 105)
        val result = ByteArray(4 + compressed.size)
        result[0] = 'k'.code.toByte()
        result[1] = 'r'.code.toByte()
        result[2] = 'c'.code.toByte()
        result[3] = '1'.code.toByte()
        for (i in compressed.indices) {
            result[4 + i] = ((compressed[i].toInt() and 0xFF) xor xorKey[i and 15]).toByte()
        }
        return result
    }
}
