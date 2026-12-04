package com.concept.music

import androidx.compose.ui.graphics.Color
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.concept.music.data.kugou.AccountRepository
import com.concept.music.data.kugou.ApiResponse
import com.concept.music.data.kugou.AuthRepository
import com.concept.music.data.kugou.DeviceIdentity
import com.concept.music.data.kugou.KrcDecoder
import com.concept.music.data.kugou.KugouSession
import com.concept.music.data.kugou.KugouSigner
import com.concept.music.data.kugou.KugouTransport
import com.concept.music.data.kugou.MemoryStore
import com.concept.music.data.kugou.MusicApiRepository
import com.concept.music.data.kugou.groupSearchSongsWithInlineVersions
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.KugouCommentEmojiParser
import com.concept.music.data.model.LocalAudioQualityTier
import com.concept.music.data.model.LocalAudioTrack
import com.concept.music.data.model.LocalMusicQueryEngine
import com.concept.music.data.model.LocalSortOption
import com.concept.music.data.model.QuotedReplyHop
import com.concept.music.data.model.Song
import com.concept.music.data.model.SongComment
import com.concept.music.data.recommendation.ListenTimeSlot
import com.concept.music.data.recommendation.PersonalRecommendationEngine
import com.concept.music.data.recommendation.RecommendationMode
import com.concept.music.data.recommendation.RecommendationPreferenceRepository
import com.concept.music.data.recommendation.SongTagMeta
import com.concept.music.data.recommendation.StructuredListeningPreference
import com.concept.music.data.recommendation.TasteProfileSummary
import com.concept.music.data.recommendation.TasteScoringSnapshot
import com.concept.music.data.repository.LocalPlaylistRepository
import com.concept.music.service.AudioEffectManager
import com.concept.music.service.ConceptMasteringAudioProcessor
import com.concept.music.service.EffectPreset
import com.concept.music.service.LocalAudioMetadataParser
import com.concept.music.service.ReverbMode
import com.concept.music.ui.comment.buildFloorClusterTree
import com.concept.music.ui.comment.isLevel1DirectReply
import com.concept.music.ui.theme.readableOnDarkSurface
import com.concept.music.ui.theme.toCoverColorRoles
import com.google.gson.JsonObject
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.DeflaterOutputStream
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * 核心热路径可复现 JVM 微基准测试套件：
 * 用于客观量化优化前后关键子系统的真实耗时与吞吐提升倍率。
 */
class PerformanceHotPathBenchmarkTest {

    private inline fun measureMs(warmup: Int = 2, runs: Int = 5, block: () -> Any?): Double {
        var sink: Any? = null
        repeat(warmup) { sink = block() }
        val times = LongArray(runs)
        for (i in 0 until runs) {
            val t0 = System.nanoTime()
            sink = block()
            times[i] = System.nanoTime() - t0
        }
        times.sort()
        if (sink == Unit && times[0] < 0) println(sink)
        // 取中位数避免单次 GC 抖动干扰
        return times[runs / 2] / 1_000_000.0
    }

    @Test
    fun runAllHotPathBenchmarks() {
        val sb = StringBuilder("\n========== BREEZEMUSIC HOT-PATH BENCHMARK REPORT ==========\n")

        // 1. LocalMusicQueryEngine.splitArtistNames + groupByArtists + sortTracks
        val localTracks = (0 until 1000).map { i ->
            val artistsRaw = when (i % 6) {
                0 -> "周杰伦 / 费玉清"
                1 -> "AC/DC"
                2 -> "陈奕迅 feat. 王菲"
                3 -> "林俊杰、蔡卓妍"
                4 -> "Earth, Wind & Fire & Bruno Mars"
                else -> "邓紫棋"
            }
            LocalAudioTrack(
                id = "tr_$i",
                uri = "content://media/audio/$i",
                fileName = "01. 曲目_$i.flac",
                folderId = "f_${i % 10}",
                folderName = "文件夹_${i % 10}",
                title = "曲目_${(i * 37) % 1000}_${if (i % 2 == 0) "晴天" else "夜曲"}",
                artist = artistsRaw,
                artists = emptyList(),
                album = "专辑_${i % 40}",
                format = if (i % 3 == 0) "FLAC" else "MP3",
                qualityTier = if (i % 3 == 0) LocalAudioQualityTier.HI_RES else LocalAudioQualityTier.LOSSY,
                sampleRateHz = if (i % 3 == 0) 96000 else 44100,
                bitDepth = if (i % 3 == 0) 24 else 16,
                durationMs = 180_000L + (i % 90) * 1000L,
                fileSizeBytes = 10_000_000L + i * 50_000L,
                addedOrder = i.toLong()
            )
        }
        val tSplitArtists = measureMs {
            var count = 0
            for (t in localTracks) {
                count += LocalMusicQueryEngine.splitArtistNames(t.artist).size
            }
            count
        }
        val tGroupArtists = measureMs {
            LocalMusicQueryEngine.groupByArtists(localTracks, sortOption = LocalSortOption.FILE_SIZE)
        }
        val tSortTracks = measureMs {
            LocalMusicQueryEngine.sortTracks(localTracks, LocalSortOption.TITLE)
        }
        sb.append(String.format("1a. LocalMusic.splitArtistNames (1000 tracks)     : %8.3f ms\n", tSplitArtists))
        sb.append(String.format("1b. LocalMusic.groupByArtists+FILE_SIZE (1000)    : %8.3f ms\n", tGroupArtists))
        sb.append(String.format("1c. LocalMusic.sortTracks TITLE (1000 tracks)     : %8.3f ms\n", tSortTracks))

        // 2. KugouCommentEmojiParser.formatContent (5000 comments)
        val commentsRaw = (0 until 5000).map { i ->
            when (i % 5) {
                0 -> "这首歌的编曲太治愈了，单曲循环一整天都不腻！"
                1 -> "前奏一响起直接泪目[大哭][爱心][玫瑰]"
                2 -> "[em]e400001[/em] 听完心情都变好了 [微笑][点赞]"
                3 -> "确实很好听//@乐友A:副歌部分太惊艳了//@乐友B:同意楼上"
                else -> "晚上戴耳机听无损版细节满满，低频弹性特别舒服"
            }
        }
        val tEmoji = measureMs {
            var len = 0
            for (c in commentsRaw) len += KugouCommentEmojiParser.formatContent(c).length
            len
        }
        sb.append(String.format("2.  CommentEmojiParser.formatContent (5000)       : %8.3f ms\n", tEmoji))

        // 3. CommentTreeEngine.buildFloorClusterTree + isLevel1DirectReply (300 replies)
        val rootComment = SongComment(
            id = "root_1", userId = "u0", userName = "楼主", userAvatar = "",
            content = "这首歌绝对是华语乐坛天花板级别的作品！", timeFormatted = "1小时前"
        )
        val floorReplies = (1..300).map { i ->
            val parentIdx = if (i <= 10) 0 else (i - 1)
            val useId = i % 3 == 0
            val useQuote = i % 3 == 1 && i > 10
            SongComment(
                id = "rep_$i",
                userId = "u_$i",
                userName = "用户_${i % 60}",
                userAvatar = "",
                content = "第 $i 条深度讨论评论内容非常精彩 [微笑]",
                timeFormatted = "${i}分钟前",
                parentId = if (useId && parentIdx > 0) "rep_$parentIdx" else "root_1",
                rootId = "root_1",
                replyTargetCommentId = if (useId && parentIdx > 0) "rep_$parentIdx" else null,
                replyUserName = if (parentIdx > 0) "用户_${parentIdx % 60}" else "楼主",
                replyQuotedContent = if (useQuote) "第 $parentIdx 条深度讨论评论内容非常精彩 [微笑]" else null,
                replyChainHops = if (i % 15 == 0 && parentIdx > 2) listOf(
                    QuotedReplyHop("用户_${parentIdx % 60}", "第 $parentIdx 条深度讨论评论内容非常精彩")
                ) else emptyList()
            )
        }
        val tCommentTree = measureMs {
            val tree = buildFloorClusterTree(rootComment, floorReplies, maxInlineLevel = 4)
            var l1Count = 0
            for (r in floorReplies) if (isLevel1DirectReply(rootComment, r)) l1Count++
            tree.visualItems.size + l1Count
        }
        sb.append(String.format("3.  CommentTreeEngine.buildTree+L1 (300 replies)  : %8.3f ms\n", tCommentTree))

        // 4. KugouSigner (signature + decrypt + rsa)
        val signParams = mapOf(
            "appid" to "3116", "clientver" to "11440", "clienttime" to "1700000000",
            "mid" to "12345678901234567890", "uuid" to "abcdef0123456789", "dfid" to "dfid_sample_1234"
        )
        val encSample = KugouSigner.encrypt("""{"userid":123456,"token":"abcdef1234567890"}""", "0123456789abcdef")
        val tSigner = measureMs {
            var acc = 0
            repeat(2000) {
                acc += KugouSigner.signature(signParams, """{"page":$it,"pagesize":30}""").length
            }
            repeat(1000) {
                acc += KugouSigner.decrypt(encSample.ciphertext, encSample.key).length
            }
            repeat(30) {
                acc += KugouSigner.rsa("moc.uoguk.59::token_value_$it").length
            }
            acc
        }
        sb.append(String.format("4.  KugouSigner (2k sig + 1k dec + 30 rsa)        : %8.3f ms\n", tSigner))

        // 5. KrcDecoder (decodeKrc + parseKrcText + parseLrcText)
        val krcBodyBuilder = StringBuilder("[ti:基准测试歌曲]\n[ar:测试歌手]\n")
        val transRows = (0 until 60).joinToString(",") { """["第${it}句中文翻译内容"]""" }
        val langJson = """{"content":[{"type":1,"lyricContent":[$transRows]}]}"""
        krcBodyBuilder.append("[language:").append(Base64.getEncoder().encodeToString(langJson.toByteArray())).append("]\n")
        for (line in 0 until 60) {
            val start = 5000 + line * 3500
            krcBodyBuilder.append("[$start,3200]")
            for (w in 0 until 12) {
                krcBodyBuilder.append("<${w * 250},240,0>字${if (w == 3) "&apos;" else ""}")
            }
            krcBodyBuilder.append('\n')
        }
        val krcPlain = krcBodyBuilder.toString()
        val krcBase64 = encodeKrcBase64(krcPlain)
        val lrcPlain = (0 until 60).joinToString("\n") { line ->
            val sec = 5 + line * 3
            String.format("[%02d:%02d.50]这是第 %d 句普通双语测试歌词 // Translation line %d", sec / 60, sec % 60, line, line)
        }
        val tKrc = measureMs {
            var linesTotal = 0
            repeat(40) {
                val decoded = KrcDecoder.decodeKrc(krcBase64)
                val parsed = KrcDecoder.parseKrcText(decoded)
                val parsedLrc = KrcDecoder.parseLrcText(lrcPlain)
                linesTotal += parsed.lines.size + parsedLrc.lines.size + (if (parsed.hasTranslation) 1 else 0)
            }
            linesTotal
        }
        sb.append(String.format("5.  KrcDecoder (40x decode+parseKrc+parseLrc)     : %8.3f ms\n", tKrc))

        // 6. Search multi-version grouping (400 songs)
        val mockTransport = object : KugouTransport {
            override suspend fun call(
                path: String, session: KugouSession?, query: Map<String, String>, body: JsonObject?,
                host: String, method: String, web: Boolean, headers: Map<String, String>, device: DeviceIdentity?
            ) = ApiResponse(JsonObject())
        }
        val store = MemoryStore()
        val musicRepo = MusicApiRepository(mockTransport, AccountRepository(store, AuthRepository(mockTransport, store), mockTransport))
        val searchSongs = (0 until 400).map { i ->
            val group = i % 160
            val suffix = when (i % 5) {
                0 -> ""
                1 -> " (Live)"
                2 -> " (伴奏)"
                3 -> " (DJ版)"
                else -> " (重制版)"
            }
            Song(
                id = "s_$i",
                hash = i.toString().padStart(32, 'a'),
                title = "歌曲名_$group$suffix",
                artist = "歌手_${group % 40}",
                artistId = "${1000 + (group % 40)}",
                album = "专辑_$group",
                isOriginal = (i % 5 == 0)
            )
        }
        val tSearchGroup = measureMs {
            musicRepo.groupSearchSongsWithInlineVersions(searchSongs).size
        }
        sb.append(String.format("6.  SearchVersionGrouping (400 songs)             : %8.3f ms\n", tSearchGroup))

        // 7. CoverColorRolesEngine (500 calls)
        val paletteSeeds = (0 until 20).map { i ->
            Color(red = (0.15f + (i % 5) * 0.18f), green = (0.10f + ((i / 5) % 4) * 0.22f), blue = (0.20f + (i % 3) * 0.25f))
        }
        val tColorRoles = measureMs {
            var sum = 0f
            repeat(500) { idx ->
                val c = paletteSeeds[idx % paletteSeeds.size]
                val roles = c.toCoverColorRoles(isDark = (idx % 2 == 0))
                val r = c.readableOnDarkSurface()
                sum += roles.primary.red + r.blue
            }
            sum
        }
        sb.append(String.format("7.  CoverColorRolesEngine (500 calls)             : %8.3f ms\n", tColorRoles))

        // 8. ConceptMasteringAudioProcessor full DSP (48kHz stereo, 2 sec = 96,000 frames)
        val dspFrames = 96_000
        val pcmTemplate = ByteBuffer.allocateDirect(dspFrames * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until dspFrames) {
            val s = (sin(2.0 * PI * 440.0 * i / 48000.0) * 14000.0 + sin(2.0 * PI * 60.0 * i / 48000.0) * 6000.0).toInt().toShort()
            pcmTemplate.putShort(s)
            pcmTemplate.putShort(s)
        }
        pcmTemplate.flip()
        val prevTel = com.concept.music.service.AudioRhythmTelemetry.telemetrySamplingEnabled
        com.concept.music.service.AudioRhythmTelemetry.telemetrySamplingEnabled = false
        val tDsp: Double
        val tPeqEval: Double
        try {
            AudioEffectManager.resetForTest()
            AudioEffectManager.setPreset(EffectPreset.VIPER_SURROUND)
            AudioEffectManager.setBassBoostStrength(700)
            AudioEffectManager.setVocalClarityStrength(600)
            AudioEffectManager.setAnalogWarmthStrength(500)
            AudioEffectManager.setReverbMode(ReverbMode.LARGE_HALL)
            AudioEffectManager.setReverbWetMix(350)
            AudioEffectManager.setSurroundRotationSpeed(30)
            AudioEffectManager.setHighPassCutoffHz(30)
            AudioEffectManager.setLowPassCutoffHz(16000)

            val processor = ConceptMasteringAudioProcessor()
            processor.configure(AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
            processor.flush()

            // 分块模拟 ExoPlayer 2048-frame 音频块喂入
            val chunkBytes = 2048 * 4
            val chunks = Array((dspFrames * 4) / chunkBytes) { cIdx ->
                val bb = ByteBuffer.allocateDirect(chunkBytes).order(ByteOrder.LITTLE_ENDIAN)
                val dup = pcmTemplate.duplicate()
                dup.position(cIdx * chunkBytes)
                dup.limit((cIdx + 1) * chunkBytes)
                bb.put(dup)
                bb.flip()
                bb
            }
            tDsp = measureMs(warmup = 2, runs = 5) {
                var outBytes = 0
                for (ch in chunks) {
                    ch.rewind()
                    processor.queueInput(ch)
                    val out = processor.output
                    outBytes += out.remaining()
                    out.position(out.limit())
                }
                outBytes
            }

            // 9. AudioEffectManager.evaluatePeqMagnitudeDbAtFrequency (100 frames x 106 probes)
            val eqState = AudioEffectManager.state.value
            val probeFreqs = DoubleArray(106) { i -> 20.0 * Math.pow(1000.0, i / 105.0) }
            tPeqEval = measureMs(warmup = 2, runs = 5) {
                var sum = 0f
                repeat(100) {
                    for (f in probeFreqs) {
                        sum += AudioEffectManager.evaluatePeqMagnitudeDbAtFrequency(f, eqState, 48000.0)
                    }
                }
                sum
            }
        } finally {
            com.concept.music.service.AudioRhythmTelemetry.telemetrySamplingEnabled = prevTel
            AudioEffectManager.resetForTest()
            AudioEffectManager.setEnabled(false)
        }
        sb.append(String.format("8.  ConceptMasteringDSP Full (2s @ 48kHz stereo)  : %8.3f ms\n", tDsp))
        sb.append(String.format("9.  AudioEffectManager.evalPeqMag (100x106 pts)   : %8.3f ms\n", tPeqEval))

        // 10. LocalPlaylistRepository batch remove (1000 songs remove 300)
        val plSongs = (0 until 1000).map { i ->
            Song(id = "local_t_$i", hash = "local_t_$i", title = "本地曲_$i", artist = "歌手_${i % 50}", localUri = "content://local/$i")
        }
        val toRemove = plSongs.filterIndexed { idx, _ -> idx % 3 == 0 }
        val tLocalPlRemove = measureMs(warmup = 1, runs = 5) {
            val repo = LocalPlaylistRepository(context = null)
            val pl = repo.createLocalPlaylist("基准测试歌单", plSongs)
            repo.removeSongsFromLocalPlaylist(pl.id, toRemove)
        }
        sb.append(String.format("10. LocalPlaylist.removeSongs (1000 - 334)        : %8.3f ms\n", tLocalPlRemove))

        // 11. PersonalRecommendationEngine.rankAndSelectCandidates (500 candidates x 20)
        val recEngine = PersonalRecommendationEngine()
        val prefRepo = RecommendationPreferenceRepository(context = null)
        val pref = StructuredListeningPreference(
            inactiveSingers = (0 until 30).map { "屏蔽歌手_$it" }
        )
        val recCandidates = (0 until 500).map { i ->
            Song(
                id = "rec_$i",
                hash = i.toString().padStart(32, 'b'),
                title = "推荐歌_$i",
                artist = "歌手_${i % 35} / 合作_${(i + 7) % 50}",
                coverUrl = "https://img.example.com/${i % 25}.jpg"
            ) to PersonalRecommendationEngine.CandidateSource.PERSONAL_FM
        }
        val snapshot = TasteScoringSnapshot(
            userId = "u1",
            artistAffinity = (0 until 35).associate { "歌手_$it" to (it / 35.0) },
            languageAffinity = mapOf("L1" to 0.9, "L2" to 0.5),
            styleAffinity = mapOf("1" to 0.8, "9" to 0.6),
            currentSlot = ListenTimeSlot.EVENING,
            timeSlotEnabled = true,
            timeSlotDeltaByFeature = mapOf("lang:L1" to 0.05, "style:1" to 0.04),
            artistPenalty = mapOf("歌手_3" to 1.2),
            probeRejectStreaks = emptyMap(),
            cooldownSongKeys = emptySet(),
            recentlyPlayed7dKeys = emptySet(),
            familiarRediscoveryCandidates = recCandidates.take(40).map { it.first },
            topTasteSeeds = recCandidates.take(10).map { it.first },
            habitualTopArtistsLower = (0 until 10).map { "歌手_$it" }.toSet(),
            summary = TasteProfileSummary()
        )
        val metaStatic = SongTagMeta(languageCode = "L1", styleIds = setOf("1"))
        val tRec = measureMs(warmup = 2, runs = 5) {
            var total = 0
            repeat(20) {
                total += recEngine.rankAndSelectCandidates(
                    candidates = recCandidates,
                    metaResolver = { metaStatic },
                    mode = RecommendationMode.BALANCED,
                    size = 30,
                    preference = pref,
                    preferenceRepo = prefRepo,
                    snapshot = snapshot,
                    random = Random(42)
                ).size
            }
            total
        }
        sb.append(String.format("11. RecommendationEngine.rankSelect (20x500)      : %8.3f ms\n", tRec))

        // 12. LocalAudioMetadataParser MP3 (1MB ID3v2 APIC)
        val bigCover = ByteArray(1024 * 1024) { (it and 0xFF).toByte() }
        val mp3Sample = buildMp3WithApic(bigCover)
        val tMp3Parse = measureMs(warmup = 2, runs = 5) {
            var bytes = 0
            repeat(30) {
                val meta = LocalAudioMetadataParser.parseFromStream(
                    ByteArrayInputStream(mp3Sample),
                    "benchmark.mp3",
                    mp3Sample.size.toLong()
                )
                bytes += meta.coverBytes?.size ?: 0
            }
            bytes
        }
        sb.append(String.format("12. LocalAudioParser MP3 1MB APIC (30x)           : %8.3f ms\n", tMp3Parse))
        sb.append("===========================================================\n")

        println(sb.toString())
        assertTrue(tDsp >= 0.0)
    }

    private fun encodeKrcBase64(plain: String): String {
        val deflaterStream = ByteArrayOutputStream()
        DeflaterOutputStream(deflaterStream).use { it.write(plain.toByteArray(Charsets.UTF_8)) }
        val compressed = deflaterStream.toByteArray()
        val xorKey = intArrayOf(64, 71, 97, 119, 94, 50, 116, 71, 81, 54, 49, 45, 206, 210, 110, 105)
        val out = ByteArray(4 + compressed.size)
        out[0] = 'k'.code.toByte(); out[1] = 'r'.code.toByte(); out[2] = 'c'.code.toByte(); out[3] = '1'.code.toByte()
        for (i in compressed.indices) {
            out[i + 4] = ((compressed[i].toInt() and 0xFF) xor xorKey[i % xorKey.size]).toByte()
        }
        return Base64.getEncoder().encodeToString(out)
    }

    private fun buildMp3WithApic(cover: ByteArray): ByteArray {
        val frames = ByteArrayOutputStream()
        fun addTextFrame(id: String, text: String) {
            val payload = byteArrayOf(3) + text.toByteArray(Charsets.UTF_8)
            frames.write(id.toByteArray(Charsets.ISO_8859_1))
            frames.write((payload.size shr 24) and 0xFF)
            frames.write((payload.size shr 16) and 0xFF)
            frames.write((payload.size shr 8) and 0xFF)
            frames.write(payload.size and 0xFF)
            frames.write(0); frames.write(0)
            frames.write(payload)
        }
        addTextFrame("TIT2", "基准测试曲目")
        addTextFrame("TPE1", "周杰伦 / 费玉清")
        addTextFrame("TALB", "基准专辑")
        val apicPayload = ByteArrayOutputStream().apply {
            write(0)
            write("image/jpeg".toByteArray(Charsets.ISO_8859_1))
            write(0)
            write(3) // Front cover
            write(0)
            write(cover)
        }.toByteArray()
        frames.write("APIC".toByteArray(Charsets.ISO_8859_1))
        frames.write((apicPayload.size shr 24) and 0xFF)
        frames.write((apicPayload.size shr 16) and 0xFF)
        frames.write((apicPayload.size shr 8) and 0xFF)
        frames.write(apicPayload.size and 0xFF)
        frames.write(0); frames.write(0)
        frames.write(apicPayload)

        val body = frames.toByteArray()
        val sz = body.size
        val header = byteArrayOf(
            'I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(),
            3, 0, 0,
            ((sz shr 21) and 0x7F).toByte(),
            ((sz shr 14) and 0x7F).toByte(),
            ((sz shr 7) and 0x7F).toByte(),
            (sz and 0x7F).toByte()
        )
        val mpegFrame = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0xE0.toByte(), 0x00, 0, 0, 0, 0)
        return header + body + mpegFrame
    }
}
