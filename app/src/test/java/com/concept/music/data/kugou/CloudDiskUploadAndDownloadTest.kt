package com.concept.music.data.kugou


import com.concept.music.readModuleSourceText
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.CloudDiskQueryEngine
import com.concept.music.data.model.CloudDiskSortOption
import com.concept.music.data.model.CloudSongItem
import com.concept.music.data.model.CloudUploadStage
import com.concept.music.data.model.Song
import com.concept.music.service.AudioMetadataEmbedder
import com.concept.music.service.AudioTagMetadata
import com.concept.music.service.LocalAudioMetadataParser
import com.concept.music.service.MusicDownloadManager
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest

/**
 * 音乐云盘翻新专项回归与协议全链路单元测试：
 * 1. 6 步流式分片上传协议（曲库匹配 -> upload/auth -> initiate -> 1MB 分片上传 -> complete -> AES+RSA add_files）；
 * 2. 秒传分支（upload_id 为空 + status==1）及 initiate 错误码拦截；
 * 3. 上传主机安全白名单与 HTTPS 强制升级校验；
 * 4. 批量云端删除自动按 30 条分批与部分失败精准上报；
 * 5. 三层云盘解析（ssl=1 -> ssl=0 -> 曲库通道补位）与大文件 ~10MB 截断探测；
 * 6. 云盘下载原始 hash/kvId 保护、扩展名推断与 WAV/M4A/APE/MP3 封面保留；
 * 7. 云盘筛选排序引擎与无框沉浸式 UI / 页内多选入口回归守护。
 */
class CloudDiskUploadAndDownloadTest {

    private fun md5Bytes(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("MD5").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun createRepoWithTransport(transport: KugouTransport): MusicApiRepository {
        val store = MemoryStore()
        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        store.saveSession(KugouSession("888888", "mock_cloud_token"))
        return MusicApiRepository(transport, accounts)
    }

    @Test
    fun bssVerifyCodeAndSafeUploadHostValidation() {
        val expected = KugouSigner.md5("${KugouSigner.APP_ID}musicclound8ae10344e9738dcb")
        assertEquals(expected, KugouSigner.bssVerifyCode())
        assertEquals(32, KugouSigner.bssVerifyCode().length)

        // HTTP kugou 上传主机自动升级 HTTPS
        assertEquals(
            "https://bssulbig.kugou.com",
            resolveSafeCloudUploadBaseUrl("http://bssulbig.kugou.com/")
        )
        assertEquals(
            "https://up.bss.kugou.com",
            resolveSafeCloudUploadBaseUrl("up.bss.kugou.com")
        )

        // 拒绝外部域名、私网 IP、回环地址和内嵌凭据 URL
        listOf(
            "https://evil.example.com",
            "https://kugou.com.evil.com",
            "http://127.0.0.1:8080",
            "http://192.168.1.5",
            "https://user:pass@bssulbig.kugou.com"
        ).forEach { bad ->
            try {
                resolveSafeCloudUploadBaseUrl(bad, allowLoopbackForTest = false)
                fail("Expected SecurityException for untrusted host: $bad")
            } catch (_: SecurityException) {
                // expected
            }
        }
    }

    @Test
    fun uploadUserCloudTrackFullSixStepChunkedFlow() = runTest {
        // 构造 2.3 MB 测试数据 -> 严格切为 3 个分片 (1MB + 1MB + 0.3MB)
        val totalBytes = 2 * 1024 * 1024 + 300 * 1024
        val audioBytes = ByteArray(totalBytes) { i -> ((i * 31 + 17) and 0xFF).toByte() }
        val expectedMd5 = md5Bytes(audioBytes)

        val uploadedPartSizes = mutableListOf<Int>()
        val uploadedPartNumbers = mutableListOf<Int>()
        val reconstructedStream = java.io.ByteArrayOutputStream()
        var sawMatchRequest = false
        var sawAuthRequest = false
        var sawInitRequest = false
        var sawCompleteRequest = false
        var sawAddFilesRequest = false
        val observedStages = mutableListOf<CloudUploadStage>()

        val transport = object : KugouTransport {
            override suspend fun call(
                path: String,
                session: KugouSession?,
                query: Map<String, String>,
                body: JsonObject?,
                host: String,
                method: String,
                web: Boolean,
                headers: Map<String, String>,
                device: DeviceIdentity?
            ): ApiResponse = ApiResponse(JsonParser.parseString("""{"status":1}""").asJsonObject)

            override suspend fun callAdvanced(
                path: String,
                session: KugouSession?,
                query: Map<String, String>,
                body: JsonObject?,
                host: String,
                method: String,
                web: Boolean,
                headers: Map<String, String>,
                device: DeviceIdentity?,
                sign: Boolean,
                includeDefaultParams: Boolean
            ): ApiResponse {
                return when (path) {
                    "/v2/album_audio/audio" -> {
                        sawMatchRequest = true
                        assertEquals("kmr.service.kugou.com", headers["x-router"])
                        assertEquals("https://gateway.kugou.com", host)
                        ApiResponse(
                            JsonParser.parseString(
                                """{"status":1,"data":[[{"hash":"$expectedMd5","audio_id":1001,"album_audio_id":2002,"audio_name":"青花瓷","author_name":"周杰伦","album_name":"我很忙","timelength":239000}]]}"""
                            ).asJsonObject
                        )
                    }
                    "/bsstrackercdngz/v1/upload/auth" -> {
                        sawAuthRequest = true
                        assertEquals("musicclound", query["bucket"])
                        assertEquals(expectedMd5, query["filename"])
                        assertEquals(KugouSigner.bssVerifyCode(), query["buVerifyCode"])
                        assertTrue(!query["signature"].isNullOrBlank())
                        ApiResponse(
                            JsonParser.parseString(
                                """{"status":1,"data":{"authorization":"bss_auth_token_ok"}}"""
                            ).asJsonObject
                        )
                    }
                    else -> ApiResponse(JsonParser.parseString("""{"status":1}""").asJsonObject)
                }
            }

            override suspend fun requestBinaryBytes(
                path: String,
                session: KugouSession?,
                query: Map<String, String>,
                rawBodyBytes: ByteArray?,
                host: String,
                method: String,
                headers: Map<String, String>,
                sign: Boolean,
                includeDefaultParams: Boolean,
                device: DeviceIdentity?
            ): ByteArray {
                return when (path) {
                    "/v2/multipart/initiate/music" -> {
                        sawInitRequest = true
                        assertEquals("https://bssulbig.kugou.com", host)
                        assertEquals(expectedMd5, query["filename"])
                        assertEquals("flac", query["extendname"])
                        assertEquals("1", query["ssl"])
                        assertEquals("bss_auth_token_ok", query["authorization"])
                        // 故意返回 http:// 节点，验证协议层自动安全升级为 https://
                        """{"status":1,"err_code":0,"data":{"upload_id":"up_id_999","external_host":"http://up.bss.kugou.com","x-bss-filename":"$expectedMd5"}}""".toByteArray()
                    }
                    "/v3/multipart/upload" -> {
                        assertEquals("https://up.bss.kugou.com", host)
                        assertEquals("up_id_999", query["upload_id"])
                        val partNumber = query["partnumber"]?.toInt() ?: -1
                        uploadedPartNumbers += partNumber
                        val bytes = rawBodyBytes ?: ByteArray(0)
                        uploadedPartSizes += bytes.size
                        reconstructedStream.write(bytes)
                        """{"status":1,"err_code":0,"data":{"partnumber":$partNumber}}""".toByteArray()
                    }
                    "/v3/multipart/complete" -> {
                        sawCompleteRequest = true
                        assertEquals("https://up.bss.kugou.com", host)
                        assertEquals("up_id_999", query["upload_id"])
                        assertEquals("3", query["partnumber"])
                        assertEquals(expectedMd5, query["md5"])
                        """{"status":1,"err_code":0,"data":{"x-bss-filename":"$expectedMd5"}}""".toByteArray()
                    }
                    "/v1/add_files" -> {
                        sawAddFilesRequest = true
                        assertEquals("https://mcloudservice.kugou.com", host)
                        assertNotNull(query["p"])
                        assertTrue((rawBodyBytes?.size ?: 0) > 0)
                        """{"status":1,"errcode":0,"data":{"list":[{"kv_id":778899,"hash":"$expectedMd5"}]}}""".toByteArray()
                    }
                    else -> """{"status":1}""".toByteArray()
                }
            }
        }

        val repo = createRepoWithTransport(transport)
        val result = repo.uploadUserCloudTrack(
            openStream = { ByteArrayInputStream(audioBytes) },
            fileName = "周杰伦 - 青花瓷.flac",
            extName = "flac",
            title = "青花瓷",
            artist = "周杰伦",
            fileSizeBytes = totalBytes.toLong(),
            durationMs = 239_000L,
            bitrateKbps = 980,
            autoMatch = true,
            onProgress = { stage, _, _, _, _ -> observedStages += stage }
        )

        assertTrue(sawMatchRequest)
        assertTrue(sawAuthRequest)
        assertTrue(sawInitRequest)
        assertTrue(sawCompleteRequest)
        assertTrue(sawAddFilesRequest)
        assertEquals(listOf(1, 2, 3), uploadedPartNumbers)
        assertEquals(listOf(1024 * 1024, 1024 * 1024, 300 * 1024), uploadedPartSizes)
        assertEquals(expectedMd5, md5Bytes(reconstructedStream.toByteArray()))
        assertFalse(result.instantUpload)
        assertTrue(result.matchedOfficial)
        assertEquals(1001L, result.audioId)
        assertEquals(2002L, result.albumAudioId)
        assertEquals(expectedMd5, result.hash)
        assertEquals(778899L, result.kvId)
        assertTrue(observedStages.contains(CloudUploadStage.UPLOADING))
        assertTrue(observedStages.contains(CloudUploadStage.COMPLETED))
    }

    @Test
    fun uploadUserCloudTrackInstantUploadAndErrorRejection() = runTest {
        val sampleBytes = "instant-upload-sample-audio-payload".toByteArray()
        val expectedMd5 = md5Bytes(sampleBytes)
        var chunkUploadCalls = 0
        var completeCalls = 0

        val instantTransport = object : KugouTransport {
            override suspend fun call(
                path: String,
                session: KugouSession?,
                query: Map<String, String>,
                body: JsonObject?,
                host: String,
                method: String,
                web: Boolean,
                headers: Map<String, String>,
                device: DeviceIdentity?
            ): ApiResponse = ApiResponse(JsonParser.parseString("""{"status":1,"data":[]}""").asJsonObject)

            override suspend fun callAdvanced(
                path: String,
                session: KugouSession?,
                query: Map<String, String>,
                body: JsonObject?,
                host: String,
                method: String,
                web: Boolean,
                headers: Map<String, String>,
                device: DeviceIdentity?,
                sign: Boolean,
                includeDefaultParams: Boolean
            ): ApiResponse = ApiResponse(
                JsonParser.parseString(
                    """{"status":1,"data":{"authorization":"instant_auth_token"}}"""
                ).asJsonObject
            )

            override suspend fun requestBinaryBytes(
                path: String,
                session: KugouSession?,
                query: Map<String, String>,
                rawBodyBytes: ByteArray?,
                host: String,
                method: String,
                headers: Map<String, String>,
                sign: Boolean,
                includeDefaultParams: Boolean,
                device: DeviceIdentity?
            ): ByteArray {
                return when (path) {
                    "/v2/multipart/initiate/music" ->
                        // 秒传命中：status=1, err_code=0, upload_id 为空
                        """{"status":1,"err_code":0,"data":{"upload_id":"","x-bss-filename":"$expectedMd5"}}""".toByteArray()
                    "/v3/multipart/upload" -> {
                        chunkUploadCalls++
                        """{"status":1}""".toByteArray()
                    }
                    "/v3/multipart/complete" -> {
                        completeCalls++
                        """{"status":1}""".toByteArray()
                    }
                    "/v1/add_files" ->
                        """{"status":1,"errcode":0,"data":{"list":[{"kv_id":55123}]}}""".toByteArray()
                    else -> """{"status":1}""".toByteArray()
                }
            }
        }

        val repo = createRepoWithTransport(instantTransport)
        val result = repo.uploadUserCloudTrack(
            openStream = { ByteArrayInputStream(sampleBytes) },
            fileName = "instant.mp3",
            extName = "mp3",
            title = "Instant Track",
            artist = "Tester",
            autoMatch = false,
            preComputedMd5AndSize = expectedMd5 to sampleBytes.size.toLong()
        )
        assertTrue(result.instantUpload)
        assertEquals(0, chunkUploadCalls)
        assertEquals(0, completeCalls)
        assertEquals(55123L, result.kvId)

        // 当 initiate 返回错误状态时，即便 upload_id 为空也绝不能误判为秒传
        val failingInitTransport = object : KugouTransport {
            override suspend fun call(
                path: String,
                session: KugouSession?,
                query: Map<String, String>,
                body: JsonObject?,
                host: String,
                method: String,
                web: Boolean,
                headers: Map<String, String>,
                device: DeviceIdentity?
            ): ApiResponse = ApiResponse(JsonParser.parseString("""{"status":1}""").asJsonObject)

            override suspend fun callAdvanced(
                path: String,
                session: KugouSession?,
                query: Map<String, String>,
                body: JsonObject?,
                host: String,
                method: String,
                web: Boolean,
                headers: Map<String, String>,
                device: DeviceIdentity?,
                sign: Boolean,
                includeDefaultParams: Boolean
            ): ApiResponse = ApiResponse(
                JsonParser.parseString(
                    """{"status":1,"data":{"authorization":"fail_auth_token"}}"""
                ).asJsonObject
            )

            override suspend fun requestBinaryBytes(
                path: String,
                session: KugouSession?,
                query: Map<String, String>,
                rawBodyBytes: ByteArray?,
                host: String,
                method: String,
                headers: Map<String, String>,
                sign: Boolean,
                includeDefaultParams: Boolean,
                device: DeviceIdentity?
            ): ByteArray = """{"status":0,"err_code":40012,"errmsg":"invalid upload token","data":{}}""".toByteArray()
        }
        val failingRepo = createRepoWithTransport(failingInitTransport)
        try {
            failingRepo.uploadUserCloudTrack(
                openStream = { ByteArrayInputStream(sampleBytes) },
                fileName = "fail.mp3",
                extName = "mp3",
                title = "Fail Track",
                artist = "Tester",
                autoMatch = false
            )
            fail("Expected IOException when initiate returns error status")
        } catch (_: IOException) {
            // expected
        }
    }

    @Test
    fun deleteUserCloudSongsBatchChunksOverThirtyAndTracksPartialFailures() = runTest {
        var delCallCount = 0
        val transport = object : KugouTransport {
            override suspend fun call(
                path: String,
                session: KugouSession?,
                query: Map<String, String>,
                body: JsonObject?,
                host: String,
                method: String,
                web: Boolean,
                headers: Map<String, String>,
                device: DeviceIdentity?
            ): ApiResponse = ApiResponse(JsonParser.parseString("""{"status":1}""").asJsonObject)

            override suspend fun requestBinaryBytes(
                path: String,
                session: KugouSession?,
                query: Map<String, String>,
                rawBodyBytes: ByteArray?,
                host: String,
                method: String,
                headers: Map<String, String>,
                sign: Boolean,
                includeDefaultParams: Boolean,
                device: DeviceIdentity?
            ): ByteArray {
                assertEquals("/v1/del_files", path)
                assertEquals("https://mcloudservice.kugou.com", host)
                delCallCount++
                // 第 1 批（30 首）成功，第 2 批（5 首）模拟服务端失败（连续两次 uid 形式均失败）
                return if (delCallCount == 1) {
                    """{"status":1,"errcode":0}""".toByteArray()
                } else {
                    """{"status":0,"errcode":500,"errmsg":"batch failed"}""".toByteArray()
                }
            }
        }

        val repo = createRepoWithTransport(transport)
        val items = (1L..35L).map { idx ->
            CloudSongItem(
                kvId = idx,
                hash = "hash_$idx",
                name = "Artist - Track $idx.mp3",
                title = "Track $idx",
                artist = "Artist"
            )
        }

        val result = repo.deleteUserCloudSongsBatchDetailed(items, batchSize = 30)
        assertEquals(30, result.deletedKvIds.size)
        assertEquals(5, result.failedKvIds.size)
        assertFalse(result.allSucceeded)
        assertTrue(result.deletedKvIds.isNotEmpty())
        assertTrue(delCallCount >= 2)
    }

    @Test
    fun resolveUserCloudPlaybackFallsBackAcrossThreeTiersAndDetectsLargeFileTruncation() = runTest {
        val cloudSong = Song(
            id = "cloud_901",
            title = "无损珍藏",
            artist = "林俊杰",
            hash = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            albumAudioId = 776655L,
            audioId = 887766L,
            cloudKvId = 901L,
            cloudExtName = "flac",
            fileSizeByte = 38L * 1024L * 1024L,
            actualPlayQuality = AudioQuality.LOSSLESS
        )

        var sawSsl1 = false
        var sawSsl0 = false
        var sawCatalogUrl = false

        val transport = object : KugouTransport {
            override suspend fun call(
                path: String,
                session: KugouSession?,
                query: Map<String, String>,
                body: JsonObject?,
                host: String,
                method: String,
                web: Boolean,
                headers: Map<String, String>,
                device: DeviceIdentity?
            ): ApiResponse {
                return when (path) {
                    "/bsstrackercdngz/v2/query_musicclound_url" -> {
                        if (query["ssl"] == "1") {
                            sawSsl1 = true
                            // 模拟 >10MB 云盘直链被服务端截断为 9.8MB
                            ApiResponse(
                                JsonParser.parseString(
                                    """{"status":1,"data":{"url":["https://fs.android.kugou.com/truncated.flac"],"fileSize":10200000,"bitRate":900,"extName":"flac"}}"""
                                ).asJsonObject
                            )
                        } else {
                            sawSsl0 = true
                            ApiResponse(JsonParser.parseString("""{"status":0}""").asJsonObject)
                        }
                    }
                    "/v2/get_res_privilege/lite" -> {
                        ApiResponse(
                            JsonParser.parseString(
                                """{"status":1,"data":[{"hash":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","relate_goods":[{"hash":"cccccccccccccccccccccccccccccccc","level":5,"quality":"flac","info":{"filesize":39500000,"bitrate":950}}]}]}"""
                            ).asJsonObject
                        )
                    }
                    "/v6/priv_url", "/v5/url" -> {
                        sawCatalogUrl = true
                        ApiResponse(
                            JsonParser.parseString(
                                """{"status":1,"url":["https://fs.android.kugou.com/full_catalog_39mb.flac"],"fileSize":39500000,"bitRate":950,"extName":"flac"}"""
                            ).asJsonObject
                        )
                    }
                    else -> ApiResponse(JsonParser.parseString("""{"status":1}""").asJsonObject)
                }
            }
        }

        val repo = createRepoWithTransport(transport)
        val resolved = repo.resolveUserCloudPlayback(
            song = cloudSong,
            preferredQuality = AudioQuality.LOSSLESS,
            allowCatalogFallback = true
        )

        assertTrue(sawSsl1)
        assertTrue(sawCatalogUrl)
        assertFalse(sawSsl0) // ssl=1 返回了有效但疑似截断的直链，直接尝试曲库大文件补位
        assertTrue(resolved.url.contains("full_catalog_39mb.flac"))
        assertEquals(39_500_000L, resolved.fileSizeByte)
    }

    @Test
    fun downloadManagerPreservesCloudOriginalHashAndDeducesCloudExtension() {
        val cloudSong = Song(
            id = "cloud_12345",
            title = "测试云盘音频",
            artist = "歌手A",
            album = "我的音乐云盘",
            hash = "11112222333344445555666677778888",
            cloudKvId = 12345L,
            cloudExtName = "wav",
            fileSizeByte = 42_000_000L,
            actualPlayQuality = AudioQuality.LOSSLESS
        )
        val catalogPrivilegeHint = Song(
            id = "catalog_999",
            title = "测试云盘音频",
            artist = "歌手A",
            album = "官方专辑名",
            albumId = "alb_777",
            coverUrl = "https://img.kugou.com/cover.jpg",
            publishDate = "2024-05-01",
            hash = "99998888777766665555444433332222",
            albumAudioId = 556677L,
            audioId = 112233L
        )

        val merged = MusicDownloadManager.mergeSongMetadataForDownload(
            initialSong = cloudSong,
            privilegeHint = catalogPrivilegeHint,
            resolvedAlbumName = "官方专辑名",
            resolvedAlbumId = "alb_777"
        )

        // 云盘原始 hash、kvId、扩展名、文件体积必须原样锁定，严禁被曲库 primaryHash 覆盖
        assertEquals("11112222333344445555666677778888", merged.hash)
        assertEquals(12345L, merged.cloudKvId)
        assertEquals("wav", merged.cloudExtName)
        assertEquals(42_000_000L, merged.fileSizeByte)
        assertTrue(merged.isCloudSong)
        // 缺失的专辑、封面、发行日期、曲库 ID 应被安全补全
        assertEquals("官方专辑名", merged.album)
        assertEquals("https://img.kugou.com/cover.jpg", merged.coverUrl)
        assertEquals("2024-05-01", merged.publishDate)
        assertEquals(556677L, merged.albumAudioId)

        // 无后缀下载直链时，按 cloudExtName 推断真实容器后缀
        assertEquals(
            ".wav",
            MusicDownloadManager.deduceAudioFileExtension(
                url = "https://bssdlbig.kugou.com/download?key=abc",
                actualQuality = AudioQuality.LOSSLESS,
                preferredExt = merged.cloudExtName
            )
        )
        assertTrue(MusicDownloadManager.songDownloadDedupeKey(merged).startsWith("cloud:12345:"))
    }

    @Test
    fun audioMetadataEmbedderDetectsCloudContainersAndPreservesOriginalMp3Cover() {
        val tempDir = Files.createTempDirectory("cloud_embed_test").toFile()
        try {
            val wavFile = File(tempDir, "sample.bin").apply {
                writeBytes(
                    byteArrayOf(
                        'R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte(),
                        0x24, 0x00, 0x00, 0x00,
                        'W'.code.toByte(), 'A'.code.toByte(), 'V'.code.toByte(), 'E'.code.toByte()
                    )
                )
            }
            val m4aFile = File(tempDir, "track.bin").apply {
                writeBytes(
                    byteArrayOf(
                        0x00, 0x00, 0x00, 0x18,
                        'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(),
                        'M'.code.toByte(), '4'.code.toByte(), 'A'.code.toByte(), ' '.code.toByte()
                    )
                )
            }
            val apeFile = File(tempDir, "lossless.bin").apply {
                writeBytes(
                    byteArrayOf(
                        'M'.code.toByte(), 'A'.code.toByte(), 'C'.code.toByte(), ' '.code.toByte(),
                        0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00
                    )
                )
            }

            assertEquals(AudioMetadataEmbedder.AudioContainerFormat.WAV, AudioMetadataEmbedder.detectFormat(wavFile))
            assertEquals(AudioMetadataEmbedder.AudioContainerFormat.M4A, AudioMetadataEmbedder.detectFormat(m4aFile))
            assertEquals(AudioMetadataEmbedder.AudioContainerFormat.APE, AudioMetadataEmbedder.detectFormat(apeFile))

            // 构造一份带原始内嵌封面的 MP3，再次内嵌不含新封面的标签时，必须保留原封面而非擦除
            val fakeJpegCover = byteArrayOf(
                0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(),
                0x00, 0x10, 'J'.code.toByte(), 'F'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(),
                0x00, 0x01, 0x01, 0x00, 0xFF.toByte(), 0xD9.toByte()
            )
            val mp3File = File(tempDir, "cloud_origin.mp3").apply {
                // MPEG audio frame sync payload
                writeBytes(byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x64.toByte(), 0x00, 0x00, 0x00, 0x00))
            }
            assertTrue(
                AudioMetadataEmbedder.embedMetadata(
                    mp3File,
                    AudioTagMetadata(
                        title = "Old Title",
                        artist = "Old Artist",
                        coverBytes = fakeJpegCover,
                        coverMimeType = "image/jpeg"
                    )
                )
            )
            // 第二次内嵌不传 coverBytes（模拟云盘自传冷门歌曲未拉到在线封面）
            assertTrue(
                AudioMetadataEmbedder.embedMetadata(
                    mp3File,
                    AudioTagMetadata(
                        title = "Updated Title",
                        artist = "Updated Artist",
                        coverBytes = null
                    )
                )
            )
            val reparsed = mp3File.inputStream().use {
                LocalAudioMetadataParser.parseFromStream(it, mp3File.name, mp3File.length())
            }
            assertEquals("Updated Title", reparsed.title)
            assertNotNull("原有内嵌封面不应被擦除", reparsed.coverBytes)
            assertArrayEquals(fakeJpegCover, reparsed.coverBytes)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun cloudDiskQueryEngineFiltersAndSortsDeterministically() {
        val items = listOf(
            CloudSongItem(kvId = 1, hash = "h1", name = "Zed - Bravo.mp3", title = "Bravo", artist = "Zed", fileSize = 5_000_000L, extName = "mp3"),
            CloudSongItem(kvId = 2, hash = "h2", name = "Amy - Alpha.flac", title = "Alpha", artist = "Amy", fileSize = 35_000_000L, extName = "flac"),
            CloudSongItem(kvId = 3, hash = "h3", name = "Bob - Charlie.wav", title = "Charlie", artist = "Bob", fileSize = 12_000_000L, extName = "wav")
        )

        assertEquals(listOf(1L, 2L, 3L), CloudDiskQueryEngine.filterAndSort(items, "", CloudDiskSortOption.LATEST).map { it.kvId })
        assertEquals(listOf(2L, 3L, 1L), CloudDiskQueryEngine.filterAndSort(items, "", CloudDiskSortOption.FILE_SIZE).map { it.kvId })
        assertEquals(listOf(2L, 1L, 3L), CloudDiskQueryEngine.filterAndSort(items, "", CloudDiskSortOption.TITLE).map { it.kvId })
        assertEquals(listOf(2L, 3L, 1L), CloudDiskQueryEngine.filterAndSort(items, "", CloudDiskSortOption.ARTIST).map { it.kvId })
        assertEquals(listOf(2L), CloudDiskQueryEngine.filterAndSort(items, "flac", CloudDiskSortOption.LATEST).map { it.kvId })
    }

    @Test
    fun cloudDiskUiRegressionGuardsEnforceImmersiveFramelessRowsAndInPageMultiSelect() {
        val componentsFile = resolveMainSource("ui/library/CloudDiskComponents.kt")
        val screenFile = resolveMainSource("ui/library/CloudDiskScreen.kt")
        val dualCenterFile = resolveMainSource("ui/library/LocalAndCloudMusicScreen.kt")

        val componentsSrc = componentsFile.readModuleSourceText()
        val screenSrc = screenFile.readModuleSourceText()
        val dualSrc = dualCenterFile.readModuleSourceText()

        // 1. 歌曲列表项已全面重构为无框沉浸式 CloudSongRow，不再使用旧版套框 CloudSongRowCard / RoundedCornerShape(18.dp) 卡片
        assertTrue(componentsSrc.contains("internal fun CloudSongRow("))
        assertFalse("CloudDiskComponents 不应残留旧版套框 CloudSongRowCard", componentsSrc.contains("CloudSongRowCard"))
        assertFalse("CloudDiskComponents 不应使用硬描边 BorderStroke", componentsSrc.contains("BorderStroke"))
        assertFalse("CloudDiskComponents 不应使用 .border(", componentsSrc.contains(".border("))

        // 2. 批量多选入口已移至页内工具栏，不再藏在双页中心右上角更多菜单内
        assertFalse("右上角更多菜单不应再包含「批量管理云盘曲目」", dualSrc.contains("批量管理云盘曲目"))
        assertTrue("云盘页内工具栏应包含多选按钮入口", componentsSrc.contains("CloudDiskActionToolbar"))
        assertTrue("多选操作条应采用底部悬浮圆角 Dock 避让 MiniPlayerBar", componentsSrc.contains("padding(horizontal = 16.dp, vertical = 90.dp)"))

        // 3. 权限门控下载入口（单曲 + 批量）与双源本地上传入口完整存在
        assertTrue(componentsSrc.contains("permissionState.musicDownloadEnabled"))
        assertTrue(componentsSrc.contains("SongDownloadDialog("))
        assertTrue(componentsSrc.contains("BatchSongDownloadDialog("))
        assertTrue(componentsSrc.contains("LocalTracksCloudUploadPickerSheet("))
        assertTrue(componentsSrc.contains("OpenMultipleDocuments()"))

        // 4. 独立云盘页同步保持回归契约
        assertTrue(screenSrc.contains("CloudSongRow("))
        assertFalse(screenSrc.contains("CloudQualityFilter"))
        assertFalse(screenSrc.contains("播放全部 ("))

        // 5. 上传选择器独立全屏 Dialog 防遮挡 + 上传明细 4 首固定窗口滑动 + 封面 URL 校验回归契约
        val uploadCompSrc = resolveMainSource("ui/library/CloudDiskUploadComponents.kt").readModuleSourceText()
        assertTrue("本地曲库上传选择器应使用独立透明 Dialog 浮于 MiniPlayerBar 之上", uploadCompSrc.contains("Dialog(") && uploadCompSrc.contains("setDimAmount(0f)"))
        assertTrue("上传队列展开窗口应限定为 4 首高度并支持窗口内滑动", uploadCompSrc.contains("maxFourRowsViewportHeight = 252.dp") && uploadCompSrc.contains("if (tasks.size <= 4)"))
        assertFalse("上传队列不应再硬截断 take(6) 导致其余记录无法查看", uploadCompSrc.contains("tasks.take(6)"))

        val cloudApiSrc = resolveMainSource("data/kugou/KugouCloudDiskApi.kt").readModuleSourceText()
        assertTrue("云盘上传应持久化内嵌封面并校验合法封面 URL", cloudApiSrc.contains("object CloudUploadedCoverStore") && cloudApiSrc.contains("fun isValidCloudCoverUrl("))
        assertFalse("fillMissingCloudDiskCovers 不得再把 resolveSongAlbumMeta 的 albumId 当封面 URL", cloudApiSrc.contains("val (metaAlbum, metaCover) = suspendRunCatching"))
        assertTrue(isValidCloudCoverUrl("https://imge.kugou.com/stdmusic/150/abc.jpg"))
        assertTrue(isValidCloudCoverUrl("file:///data/user/0/com.concept.music/files/cloud_uploaded_covers/abc.jpg"))
        assertFalse("纯数字 albumId 不得被当作合法封面 URL", isValidCloudCoverUrl("12345678"))
    }

    private fun resolveMainSource(relativeUnderConceptMusic: String): File {
        val candidates = listOf(
            File("app/src/main/java/com/concept/music/$relativeUnderConceptMusic"),
            File("src/main/java/com/concept/music/$relativeUnderConceptMusic")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Cannot locate source file: $relativeUnderConceptMusic (cwd=${File(".").absolutePath})")
    }
}
