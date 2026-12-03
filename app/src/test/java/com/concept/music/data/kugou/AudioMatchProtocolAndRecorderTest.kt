package com.concept.music.data.kugou

import com.concept.music.data.model.Song
import com.concept.music.data.repository.RecognizeHistoryRepository
import com.concept.music.service.AudioRecognitionRecorder
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class AudioMatchProtocolAndRecorderTest {

    @Test
    fun `二进制PCM签名严格按原始字节计算MD5而不被UTF8二次转码破坏`() {
        val params = mapOf(
            "appid" to "3116",
            "area_code" to "1",
            "clienttime" to "1760000000",
            "clientver" to "11440",
            "dfid" to "-",
            "fpid" to "1760000000123",
            "include_unpublish" to "1",
            "mid" to "1234567890",
            "multi_result" to "1",
            "useid" to "0",
            "uuid" to "-"
        )
        // 构造包含 0x80..0xFF 高位字节的真实 16-bit PCM 负振幅字节序列
        val rawPcm = byteArrayOf(
            0x00, 0x80.toByte(), 0xFF.toByte(), 0xFE.toByte(),
            0x9A.toByte(), 0xC1.toByte(), 0x7F, 0x01
        )

        val actual = KugouSigner.signatureBytes(params, rawPcm, web = false)

        val salt = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
        val ordered = params.toSortedMap().entries.joinToString("") { "${it.key}=${it.value}" }
        val expectedDigest = MessageDigest.getInstance("MD5").apply {
            update(salt.toByteArray(Charsets.UTF_8))
            update(ordered.toByteArray(Charsets.UTF_8))
            update(rawPcm)
            update(salt.toByteArray(Charsets.UTF_8))
        }.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }

        assertEquals(expectedDigest, actual)

        // 旧逻辑 ISO_8859_1 -> UTF_8 会篡改高位字节，签名必然不同
        val brokenLegacy = KugouSigner.signature(params, String(rawPcm, Charsets.ISO_8859_1), web = false)
        assertNotEquals("真二进制签名必须修复旧 ISO_8859_1->UTF_8 篡改缺陷", brokenLegacy, actual)
    }

    @Test
    fun `DirectKugouTransport二进制识曲请求完整透传PCM体、协议头与真二进制签名`() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"error_code":0,"status":1,"pcm_second":"3","server_time":12,"data":{}}""")
        )
        server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)
        try {
            val fixedClock = Clock.fixed(Instant.ofEpochSecond(1760000123L), ZoneOffset.UTC)
            val device = DeviceIdentity(guid = "guid_test", mid = "987654321", dev = "DEV", dfid = "-")
            val transport = DirectKugouTransport(
                identity = { device },
                client = OkHttpClient.Builder().proxy(java.net.Proxy.NO_PROXY).build(),
                clock = fixedClock
            )
            val pcm = ByteArray(16_000) { idx -> ((idx * 37) and 0xFF).toByte() }
            val respBytes = transport.requestBinaryBytes(
                path = "/fingerprint.service/v1/music_trackid_mulit",
                session = null,
                query = mapOf(
                    "fpid" to "1760000123456",
                    "area_code" to "1",
                    "include_unpublish" to "1",
                    "useid" to "0",
                    "multi_result" to "1"
                ),
                rawBodyBytes = pcm,
                host = "http://127.0.0.1:${server.port}",
                method = "POST",
                headers = mapOf(
                    "Content-Type" to "application/octet-stream",
                    "User-Agent" to "KuGou/11490 (Android)"
                ),
                sign = true,
                includeDefaultParams = true
            )

            val recorded = server.takeRequest()
            assertEquals("POST", recorded.method)
            assertEquals("/fingerprint.service/v1/music_trackid_mulit", recorded.requestUrl?.encodedPath)
            assertEquals("3116", recorded.requestUrl?.queryParameter("appid"))
            assertEquals("11440", recorded.requestUrl?.queryParameter("clientver"))
            assertEquals("1760000123456", recorded.requestUrl?.queryParameter("fpid"))
            assertEquals("0", recorded.requestUrl?.queryParameter("useid"))
            assertEquals("1", recorded.requestUrl?.queryParameter("multi_result"))
            assertEquals("KuGou/11490 (Android)", recorded.getHeader("User-Agent"))
            assertTrue(recorded.getHeader("Content-Type").orEmpty().startsWith("application/octet-stream"))

            val sentBody = recorded.body.readByteArray()
            assertArrayEquals("PCM 二进制字节流必须原样无损传输", pcm, sentBody)

            val allQueryParams = linkedMapOf<String, String>()
            val url = recorded.requestUrl!!
            for (name in url.queryParameterNames) {
                if (name != "signature") {
                    allQueryParams[name] = url.queryParameter(name).orEmpty()
                }
            }
            val expectedSig = KugouSigner.signatureBytes(allQueryParams, pcm, web = false)
            assertEquals(expectedSig, url.queryParameter("signature"))
            assertTrue(String(respBytes, Charsets.UTF_8).contains(""""status":1"""))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `识曲响应解析兼容空对象未命中与多候选数组排序去重`() {
        val dummyTransport = object : KugouTransport {
            override suspend fun call(
                path: String,
                session: KugouSession?,
                query: Map<String, String>,
                body: com.google.gson.JsonObject?,
                host: String,
                method: String,
                web: Boolean,
                headers: Map<String, String>,
                device: DeviceIdentity?
            ): ApiResponse = ApiResponse(com.google.gson.JsonObject(), null, 200)
        }
        val repo = MusicApiRepository(
            transport = dummyTransport,
            accounts = AccountRepository(InMemorySessionStore(), AuthRepository(dummyTransport, InMemorySessionStore()), dummyTransport)
        )

        // 1. 未匹配时服务端返回 "data": {} 空对象
        val emptyResp = repo.parseAudioMatchResponseJson(
            """{"error_code":0,"data":{},"process":{},"pcm_second":"3","status":1,"server_time":3}"""
        )
        assertTrue(emptyResp.candidates.isEmpty())
        assertEquals(3, emptyResp.pcmSeconds)
        assertEquals(3, emptyResp.serverTimeMs)

        // 2. 匹配成功返回多候选数组，按置信度降序并保留 album[0]、suffix、timelength_128、cover
        val matchedJson = """
            {
              "status": 1,
              "error_code": 0,
              "server_time": 18,
              "pcm_second": "6",
              "data": [
                {
                  "songname": "晴天",
                  "songNameSuffix": "Live",
                  "singername": "周杰伦",
                  "hash_128": "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
                  "timelength_128": 269000,
                  "dist": "0.74",
                  "union_cover": "https://imgessl.kugou.com/stdmusic/{size}/live.jpg",
                  "album": [{"albumname": "地表最强演唱会", "albumid": "1002"}]
                },
                {
                  "songname": "晴天",
                  "singername": "周杰伦",
                  "hash_128": "BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB",
                  "timelength_128": 269000,
                  "dist": "0.96",
                  "union_cover": "https://imgessl.kugou.com/stdmusic/{size}/yehuimei.jpg",
                  "album": [{"albumname": "叶惠美", "albumid": "1001"}]
                }
              ]
            }
        """.trimIndent()

        val matched = repo.parseAudioMatchResponseJson(matchedJson)
        assertEquals(2, matched.candidates.size)
        assertEquals(18, matched.serverTimeMs)
        assertEquals(6, matched.pcmSeconds)

        // 最高置信度排首位
        val first = matched.candidates[0]
        assertEquals(96, first.confidencePercent)
        assertEquals("晴天", first.song.title)
        assertEquals("周杰伦", first.song.artist)
        assertEquals("叶惠美", first.song.album)
        assertEquals("1001", first.song.albumId)
        assertEquals(269_000L, first.song.durationMs)
        assertEquals("BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB", first.song.hash128)
        assertTrue(first.song.coverUrl.contains("400"))

        val second = matched.candidates[1]
        assertEquals(74, second.confidencePercent)
        assertEquals("晴天 (Live)", second.song.title)
        assertEquals("Live", second.versionSuffix)
    }

    @Test
    fun `端侧PCM降采样与RMS音频能量计算准确无越界`() {
        // 8000Hz 原生直通 Little-Endian 验证
        val directSamples = shortArrayOf(0x0123.toShort(), (-1).toShort())
        val directBytes = AudioRecognitionRecorder.downsampleMono16BitTo8kHzBytes(directSamples, 2, 8_000)
        assertArrayEquals(byteArrayOf(0x23, 0x01, 0xFF.toByte(), 0xFF.toByte()), directBytes)

        // 16000Hz -> 8000Hz 2:1 盒式均值降采样验证
        val rate16k = shortArrayOf(1000, 3000, -2000, -4000)
        val down8k = AudioRecognitionRecorder.downsampleMono16BitTo8kHzBytes(rate16k, 4, 16_000)
        assertEquals(4, down8k.size)
        val s0 = (down8k[0].toInt() and 0xFF) or (down8k[1].toInt() shl 8)
        val s1 = (down8k[2].toInt() and 0xFF) or (down8k[3].toInt() shl 8)
        assertEquals(2000, s0)
        assertEquals(-3000, s1)

        // 能量归一化：纯静音为 0f，高响度信号接近 1f
        val silence = ShortArray(400) { 0 }
        val loud = ShortArray(400) { 24_000 }
        assertEquals(0f, AudioRecognitionRecorder.computeNormalizedEnergy(silence, 400), 0.001f)
        assertTrue(AudioRecognitionRecorder.computeNormalizedEnergy(loud, 400) > 0.85f)

        // 音源优先级：VOICE_RECOGNITION 优先于 MIC，避免激进通话降噪与 AGC 破坏音乐声纹
        assertEquals(
            android.media.MediaRecorder.AudioSource.VOICE_RECOGNITION,
            AudioRecognitionRecorder.CANDIDATE_AUDIO_SOURCES.first()
        )
    }

    @Test
    fun `线上PCM声纹模式精准过滤单音假阳性与零命中关联项并还原真实置信度排序`() {
        val dummyTransport = object : KugouTransport {
            override suspend fun call(
                path: String,
                session: KugouSession?,
                query: Map<String, String>,
                body: com.google.gson.JsonObject?,
                host: String,
                method: String,
                web: Boolean,
                headers: Map<String, String>,
                device: DeviceIdentity?
            ): ApiResponse = ApiResponse(com.google.gson.JsonObject(), null, 200)
        }
        val repo = MusicApiRepository(
            transport = dummyTransport,
            accounts = AccountRepository(InMemorySessionStore(), AuthRepository(dummyTransport, InMemorySessionStore()), dummyTransport)
        )

        // 1. 周期性单音/蜂鸣杂音导致的低碰撞假阳性 + 零声纹 related 凑数项必须全部拦截
        val falsePositiveJson = """
            {
              "status": 1,
              "error_code": 0,
              "pcm_second": "4",
              "server_time": 120,
              "data": [
                {
                  "songname": "美丽的草原我的家",
                  "songNameSuffix": "老年人dj慢摇",
                  "singername": "DJ阿三",
                  "hash_128": "B686E4B381294436579E39C670E13DA8",
                  "dist": "0.000",
                  "similary": "0.000",
                  "FpHit": 9,
                  "PeakHit": 11,
                  "PeakCount": 70,
                  "hit": 20,
                  "source": "origin"
                },
                {
                  "songname": "美丽的草原我的家",
                  "singername": "王思雨",
                  "hash_128": "FA425BF670B63CCFEF2054D235E9EF8C",
                  "FpHit": 0,
                  "PeakHit": 0,
                  "PeakCount": 0,
                  "hit": 0,
                  "source": "related"
                }
              ]
            }
        """.trimIndent()
        val filteredFalsePositive = repo.parseAudioMatchResponseJson(falsePositiveJson)
        assertTrue("低碰撞单音假阳性与零声纹关联项必须被过滤为空列表", filteredFalsePositive.candidates.isEmpty())

        // 2. 线上真实歌曲 PCM 声纹命中（dist="0.000"，依赖 FpHit/PeakHit/hit 还原高置信度并剔除附带 0 分项）
        val realOnlineAcousticJson = """
            {
              "status": 1,
              "error_code": 0,
              "pcm_second": "4",
              "server_time": 95,
              "data": [
                {
                  "songname": "晴天",
                  "singername": "翻唱歌手",
                  "hash_128": "11111111111111111111111111111111",
                  "dist": "0.000",
                  "similary": "0.000",
                  "FpHit": 41,
                  "PeakHit": 88,
                  "PeakCount": 270,
                  "hit": 129,
                  "source": "origin"
                },
                {
                  "songname": "晴天",
                  "singername": "周杰伦",
                  "hash_128": "22222222222222222222222222222222",
                  "dist": "0.000",
                  "similary": "0.000",
                  "FpHit": 115,
                  "PeakHit": 111,
                  "PeakCount": 270,
                  "hit": 226,
                  "source": "recommend"
                },
                {
                  "songname": "晴天",
                  "singername": "关联零分版",
                  "hash_128": "33333333333333333333333333333333",
                  "FpHit": 0,
                  "PeakHit": 0,
                  "hit": 0,
                  "source": "related"
                }
              ]
            }
        """.trimIndent()
        val realMatched = repo.parseAudioMatchResponseJson(realOnlineAcousticJson)
        assertEquals(2, realMatched.candidates.size)
        val best = realMatched.candidates[0]
        assertEquals("周杰伦", best.song.artist)
        assertTrue(
            "清晰真歌置信度应高于流式提前截断线",
            best.confidencePercent >= com.concept.music.ui.viewmodel.AudioRecognizeViewModel.PROGRESSIVE_EARLY_STOP_CONFIDENCE
        )
        assertTrue(best.confidencePercent > realMatched.candidates[1].confidencePercent)

        // 3. 强噪声远场 3.6s 临界真歌（FpHit=12, PeakHit=33, hit=45）：保留为有效候选供最终揭晓，但低于中途提前截断线以便继续录满更稳片段
        val noisyShortClipConfidence = computeAcousticHitConfidence(fpHit = 12, peakHit = 33, totalHit = 45)
        assertTrue(noisyShortClipConfidence in 50 until com.concept.music.ui.viewmodel.AudioRecognizeViewModel.PROGRESSIVE_EARLY_STOP_CONFIDENCE)
    }

    @Test
    fun `识曲历史仓库支持去重置顶、20条上限与单条移除清空`() {
        val repo = RecognizeHistoryRepository(null)
        for (i in 1..25) {
            repo.addRecord(
                song = Song(id = "s_$i", hash = "HASH_$i", title = "Song $i", artist = "Artist $i"),
                confidencePercent = 90,
                timestampMs = 1_000L + i
            )
        }
        val list = repo.get()
        assertEquals(20, list.size)
        assertEquals("Song 25", list.first().song.title)

        // 重复识出旧歌应去重并置顶
        repo.addRecord(
            song = Song(id = "s_10", hash = "HASH_10", title = "Song 10", artist = "Artist 10"),
            confidencePercent = 98,
            timestampMs = 9_999L
        )
        val afterDedup = repo.get()
        assertEquals(20, afterDedup.size)
        assertEquals("Song 10", afterDedup.first().song.title)
        assertEquals(98, afterDedup.first().confidencePercent)

        repo.removeRecord(afterDedup.first())
        assertEquals(19, repo.get().size)

        repo.clear()
        assertTrue(repo.get().isEmpty())
    }

    private class InMemorySessionStore : SessionStore {
        private var dev = DeviceIdentity("00000000-0000-0000-0000-000000000000", "0", "Android")
        override fun device(): DeviceIdentity = dev
        override fun saveDfid(dfid: String) { dev = dev.copy(dfid = dfid) }
        override fun accounts(): List<SavedAccount> = emptyList()
        override fun saveAccounts(accounts: List<SavedAccount>) {}
        override fun activeId(): String? = null
        override fun setActive(id: String?) {}
        override fun session(id: String): KugouSession? = null
        override fun saveSession(session: KugouSession) {}
        override fun removeSession(id: String) {}
    }
}
