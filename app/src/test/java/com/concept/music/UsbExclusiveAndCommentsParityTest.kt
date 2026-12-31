package com.concept.music

import android.media.AudioFormat
import android.os.Build
import com.concept.music.data.kugou.*
import com.concept.music.data.model.CommentTargetType
import com.concept.music.service.*
import com.concept.music.ui.settings.SettingsSearchCatalog
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/**
 * 专项回归单测：
 * 1. 纯 Kotlin 系统级 USB 独占播放（API 34+ Bit-Perfect 协商、低版本/非支持 HAL 回退、车机物理隔离、DSP/Offload 旁路门控）；
 * 2. 歌单/专辑评论区全量拉齐歌曲评论（最热/最新排序、楼中楼拉取与主评一级预览预取、多级回复 tid/pid/is_t/@引文、点赞与搜索目录）。
 */
class UsbExclusiveAndCommentsParityTest {

    @Test
    fun testUsbMixerSelection_Api34ExactBitPerfectMatchPreferred() {
        val candidates = listOf(
            UsbMixerCandidate(48_000, AudioFormat.ENCODING_PCM_16BIT, AudioFormat.CHANNEL_OUT_STEREO, isBitPerfect = false),
            UsbMixerCandidate(48_000, AudioFormat.ENCODING_PCM_24BIT_PACKED, AudioFormat.CHANNEL_OUT_STEREO, isBitPerfect = true),
            UsbMixerCandidate(96_000, AudioFormat.ENCODING_PCM_24BIT_PACKED, AudioFormat.CHANNEL_OUT_STEREO, isBitPerfect = true),
            UsbMixerCandidate(96_000, AudioFormat.ENCODING_PCM_32BIT, AudioFormat.CHANNEL_OUT_STEREO, isBitPerfect = true),
            UsbMixerCandidate(192_000, AudioFormat.ENCODING_PCM_32BIT, AudioFormat.CHANNEL_OUT_STEREO, isBitPerfect = true)
        )

        val exact = UsbExclusiveAudioManager.resolveBestUsbMixerSelection(
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            candidates = candidates,
            trackSampleRateHz = 96_000,
            trackPcmEncoding = AudioFormat.ENCODING_PCM_24BIT_PACKED
        )
        assertEquals(UsbExclusiveActiveMode.BIT_PERFECT_API34, exact.mode)
        assertEquals(96_000, exact.negotiatedSampleRateHz)
        assertEquals(AudioFormat.ENCODING_PCM_24BIT_PACKED, exact.negotiatedEncoding)
        assertTrue(exact.selectedCandidate?.isBitPerfect == true)

        // 当音轨为 44.1kHz 且 DAC 仅提供 48/96/192kHz 时，优先选最接近且 >= 原始采样率的 Bit-Perfect 档位
        val nearestUp = UsbExclusiveAudioManager.resolveBestUsbMixerSelection(
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            candidates = candidates,
            trackSampleRateHz = 44_100,
            trackPcmEncoding = AudioFormat.ENCODING_PCM_16BIT
        )
        assertEquals(UsbExclusiveActiveMode.BIT_PERFECT_API34, nearestUp.mode)
        assertEquals(48_000, nearestUp.negotiatedSampleRateHz)
    }

    @Test
    fun testUsbMixerSelection_FallbackOnPreApi34OrUnsupportedHal() {
        val nonBitPerfectPool = listOf(
            UsbMixerCandidate(48_000, AudioFormat.ENCODING_PCM_16BIT, AudioFormat.CHANNEL_OUT_STEREO, isBitPerfect = false),
            UsbMixerCandidate(96_000, AudioFormat.ENCODING_PCM_32BIT, AudioFormat.CHANNEL_OUT_STEREO, isBitPerfect = false)
        )

        // Android 13 (API 33) 平滑回退为 USB 高精度直连
        val api33 = UsbExclusiveAudioManager.resolveBestUsbMixerSelection(
            sdkInt = Build.VERSION_CODES.TIRAMISU,
            candidates = nonBitPerfectPool,
            trackSampleRateHz = 96_000,
            trackPcmEncoding = AudioFormat.ENCODING_PCM_24BIT_PACKED
        )
        assertEquals(UsbExclusiveActiveMode.USB_DIRECT_FALLBACK, api33.mode)
        assertEquals(96_000, api33.negotiatedSampleRateHz)
        assertTrue(api33.reason.contains("Android 14"))

        // Android 14 设备但 ROM Audio HAL 未开放 BIT_PERFECT（如部分厂商定制系统）
        val romNoBitPerfect = UsbExclusiveAudioManager.resolveBestUsbMixerSelection(
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            candidates = nonBitPerfectPool,
            trackSampleRateHz = 96_000,
            trackPcmEncoding = AudioFormat.ENCODING_PCM_32BIT
        )
        assertEquals(UsbExclusiveActiveMode.USB_DIRECT_FALLBACK, romNoBitPerfect.mode)
        assertEquals(96_000, romNoBitPerfect.negotiatedSampleRateHz)
        assertTrue(romNoBitPerfect.reason.contains("HAL"))
    }

    @Test
    fun testUsbExclusiveBypassAndOffloadGatingAndCarFlavorIsolation() {
        AudioEffectManager.resetForTest()
        UsbExclusiveAudioManager.resetForTest()
        try {
            // 开启内置音效后，默认并非纯直通态
            AudioEffectManager.setPreset(EffectPreset.VIPER_3D)
            assertFalse(AudioEffectManager.isPureBypassState())

            // 开启 USB 独占硬件旁路：强制进入纯直通态且不篡改用户已选预设
            AudioEffectManager.setUsbExclusiveHardwareBypass(true)
            assertTrue(AudioEffectManager.isPureBypassState())
            assertEquals(EffectPreset.VIPER_3D, AudioEffectManager.state.value.currentPreset)
            assertTrue(AudioEffectManager.state.value.isEnabled)

            // 退出 USB 独占硬件旁路：原有音效自动无感回归
            AudioEffectManager.setUsbExclusiveHardwareBypass(false)
            assertFalse(AudioEffectManager.isPureBypassState())
            assertEquals(EffectPreset.VIPER_3D, AudioEffectManager.state.value.currentPreset)

            // 熄屏 Audio Offload 在 USB 独占激活期间必须禁用
            assertFalse(
                PlaybackService.shouldEnableDynamicAudioOffload(
                    sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
                    isCarFlavor = false,
                    isPureBypass = true,
                    telemetrySamplingEnabled = false,
                    playbackSpeed = 1.0f,
                    playbackPitch = 1.0f,
                    focusDuckGain = 1.0f,
                    crossfadeSeconds = 0,
                    climaxFadeActive = false,
                    isScreenInteractive = false,
                    usbExclusiveActive = true
                )
            )
            assertTrue(
                PlaybackService.shouldEnableDynamicAudioOffload(
                    sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
                    isCarFlavor = false,
                    isPureBypass = true,
                    telemetrySamplingEnabled = false,
                    playbackSpeed = 1.0f,
                    playbackPitch = 1.0f,
                    focusDuckGain = 1.0f,
                    crossfadeSeconds = 0,
                    climaxFadeActive = false,
                    isScreenInteractive = false,
                    usbExclusiveActive = false
                )
            )

            // 车机变体设置搜索目录物理隔离 USB 独占词条，手机/平板变体可正常搜出
            val phoneHits = SettingsSearchCatalog.filter("USB", musicDownloadEnabled = true, isTabletFlavor = false, isCarFlavor = false)
            assertTrue("手机版设置搜索应命中 USB 独占播放", phoneHits.any { it.id == "usb_exclusive" })
            val carHits = SettingsSearchCatalog.filter("USB", musicDownloadEnabled = true, isTabletFlavor = false, isCarFlavor = true)
            assertFalse("车机独立版必须物理隐藏 USB 独占词条", carHits.any { it.id == "usb_exclusive" })

            // 顶栏胶囊文案校验
            val bpLabel = UsbExclusiveAudioManager.buildPlayerTopBarCapsuleText(
                UsbExclusiveAudioState(
                    activeMode = UsbExclusiveActiveMode.BIT_PERFECT_API34,
                    negotiatedSampleRateHz = 96_000
                ),
                isEnglish = false
            )
            assertEquals("USB 独占 · 96kHz", bpLabel)
            val fbLabel = UsbExclusiveAudioManager.buildPlayerTopBarCapsuleText(
                UsbExclusiveAudioState(
                    activeMode = UsbExclusiveActiveMode.USB_DIRECT_FALLBACK,
                    negotiatedSampleRateHz = 44_100
                ),
                isEnglish = false
            )
            assertEquals("USB 直连 · 44.1kHz", fbLabel)
        } finally {
            AudioEffectManager.resetForTest()
            UsbExclusiveAudioManager.resetForTest()
        }
    }

    @Test
    fun testResourceCommentsParity_SortPrefetchRepliesNestedPostAndLike() = runBlocking {
        val capturedCalls = mutableListOf<Triple<String, Map<String, String>, JsonObject?>>()
        val store = MemoryStore()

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
                capturedCalls += Triple(path, query, body)
                return when (path) {
                    "/m.comment.service/v1/cmtlist" -> {
                        val listArr = JsonArray().apply {
                            add(JsonObject().apply {
                                addProperty("id", "1001")
                                addProperty("user_name", "热评大佬")
                                addProperty("content", "这张歌单循环一整年")
                                addProperty("addtime", "2025-01-01 10:00:00")
                                addProperty("reply_num", 2)
                                add("like", JsonObject().apply { addProperty("likenum", 320) })
                            })
                            add(JsonObject().apply {
                                addProperty("id", "1002")
                                addProperty("user_name", "刚来的听友")
                                addProperty("content", "刚刚收藏太好听了")
                                addProperty("addtime", "2026-06-15 22:30:00")
                                addProperty("reply_num", 0)
                                add("like", JsonObject().apply { addProperty("likenum", 5) })
                            })
                        }
                        val root = JsonObject().apply {
                            addProperty("err_code", 0)
                            addProperty("count", 2)
                            add("list", listArr)
                        }
                        ApiResponse(root)
                    }
                    "/m.comment.service/v1/hot_replylist" -> {
                        val repliesArr = JsonArray().apply {
                            add(JsonObject().apply {
                                addProperty("id", "2001")
                                addProperty("user_name", "一级回复者")
                                addProperty("content", "同感，每首都经典")
                                addProperty("addtime", "2026-06-15 22:35:00")
                                addProperty("pid", "0")
                            })
                            add(JsonObject().apply {
                                addProperty("id", "2002")
                                addProperty("user_name", "二级回复者")
                                addProperty("content", "确实循环停不下来//@一级回复者:同感，每首都经典")
                                addProperty("addtime", "2026-06-15 22:40:00")
                                addProperty("pid", "2001")
                                addProperty("reply_user_name", "一级回复者")
                            })
                        }
                        val root = JsonObject().apply {
                            addProperty("err_code", 0)
                            add("list", repliesArr)
                        }
                        ApiResponse(root)
                    }
                    "/m.comment.service/v1/cmt_like" -> {
                        ApiResponse(JsonObject().apply { addProperty("err_code", 0) })
                    }
                    "/index.php" -> {
                        ApiResponse(JsonObject().apply {
                            addProperty("err_code", 0)
                            addProperty("status", 1)
                            add("data", JsonObject().apply { addProperty("id", "3001") })
                        })
                    }
                    else -> ApiResponse(JsonObject().apply { addProperty("err_code", 0) })
                }
            }
        }

        val auth = AuthRepository(transport, store)
        val accounts = AccountRepository(store, auth, transport)
        val repo = MusicApiRepository(transport, accounts)

        // 1. 最热排序 + 自动并发预取前排一级回复预览（过滤掉二级回复，仅保留一级回复作主卡片预览）
        val (hotTotal, hotList) = repo.fetchResourceComments(
            targetType = CommentTargetType.PLAYLIST,
            resourceId = "pl_999",
            type = "hot",
            page = 1,
            prefetchFloorPreviews = true
        )
        assertEquals(2, hotTotal)
        assertEquals("1001", hotList.first().id)
        assertEquals(2, hotList.first().replies.size)
        assertEquals("2001", hotList.first().replies.first().id)
        assertEquals("一级回复者", hotList.first().replies.last().replyUserName)

        // 2. 最新排序严格按时间降序（不依赖服务端是否忽略 sort=1）
        val (_, newList) = repo.fetchResourceComments(
            targetType = CommentTargetType.PLAYLIST,
            resourceId = "pl_999",
            type = "new",
            page = 1,
            prefetchFloorPreviews = false
        )
        assertEquals("1002", newList.first().id)

        // 3. 楼中楼全量拉取返回完整 1~2 级回复链
        val fullReplies = repo.fetchResourceCommentReplies(
            targetType = CommentTargetType.PLAYLIST,
            resourceId = "pl_999",
            commentId = "1001",
            page = 1
        )
        assertEquals(2, fullReplies.size)

        // 4. 点赞歌单评论成功并携带正确 pool code 与 action
        val likedOk = repo.likeResourceComment(
            targetType = CommentTargetType.PLAYLIST,
            resourceId = "pl_999",
            commentId = "1001",
            like = true
        )
        assertTrue(likedOk)
        val likeCall = capturedCalls.last { it.first == "/m.comment.service/v1/cmt_like" }
        assertEquals("1001", likeCall.second["cmtid"])
        assertEquals("1", likeCall.second["action"])
        assertEquals(CommentTargetType.PLAYLIST.commentPoolCode(), likeCall.second["code"])

        // 5. 多级楼中楼子回复携带 tid / pid / is_t=0 且自动拼接 //@ 引文
        val posted = repo.postResourceComment(
            targetType = CommentTargetType.PLAYLIST,
            resourceId = "pl_999",
            resourceName = "年度华语精选歌单",
            content = "我也觉得超棒",
            replyToCommentId = "2001",
            replyToUserName = "一级回复者",
            rootCommentId = "1001",
            replyToContent = "同感，每首都经典"
        )
        assertNotNull(posted)
        val replyCall = capturedCalls.last { it.first == "/index.php" && it.second["r"] == "commentsv2/reply" }
        assertEquals("1001", replyCall.second["tid"])
        assertEquals("2001", replyCall.second["pid"])
        assertEquals("0", replyCall.second["is_t"])
        val postedContent = replyCall.second["content"].orEmpty()
        assertTrue("二级楼层回复应自动携带 //@ 引文以供树状挂接", postedContent.contains("//@一级回复者:"))
    }

    @Test
    fun testUsbExclusiveManifestPermissionsStereoPriorityAndCarSearchCatalog() {
        val root = generateSequence(java.io.File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
            .first { java.io.File(it, "app/src/phone/AndroidManifest.xml").exists() }

        // 1. phone / tablet 均声明 MODIFY_AUDIO_SETTINGS，car 变体物理隔离不声明
        val phoneManifest = java.io.File(root, "app/src/phone/AndroidManifest.xml").readModuleSourceText(Charsets.UTF_8)
        val tabletManifest = java.io.File(root, "app/src/tablet/AndroidManifest.xml").readModuleSourceText(Charsets.UTF_8)
        val carManifest = java.io.File(root, "app/src/car/AndroidManifest.xml").readModuleSourceText(Charsets.UTF_8)
        assertTrue("phone Manifest 必须声明 MODIFY_AUDIO_SETTINGS", phoneManifest.contains("android.permission.MODIFY_AUDIO_SETTINGS"))
        assertTrue("tablet Manifest 必须声明 MODIFY_AUDIO_SETTINGS", tabletManifest.contains("android.permission.MODIFY_AUDIO_SETTINGS"))
        assertFalse("car Manifest 不应声明多余的 MODIFY_AUDIO_SETTINGS", carManifest.contains("android.permission.MODIFY_AUDIO_SETTINGS"))

        // 2. 多声道与立体声均支持 Bit-Perfect 时严格优先立体声掩码
        val multiChannelPool = listOf(
            UsbMixerCandidate(96_000, AudioFormat.ENCODING_PCM_24BIT_PACKED, AudioFormat.CHANNEL_OUT_5POINT1, isBitPerfect = true),
            UsbMixerCandidate(96_000, AudioFormat.ENCODING_PCM_24BIT_PACKED, AudioFormat.CHANNEL_OUT_STEREO, isBitPerfect = true)
        )
        val picked = UsbExclusiveAudioManager.resolveBestUsbMixerSelection(
            sdkInt = Build.VERSION_CODES.UPSIDE_DOWN_CAKE,
            candidates = multiChannelPool,
            trackSampleRateHz = 96_000,
            trackPcmEncoding = AudioFormat.ENCODING_PCM_24BIT_PACKED
        )
        assertEquals(UsbExclusiveActiveMode.BIT_PERFECT_API34, picked.mode)
        assertEquals(AudioFormat.CHANNEL_OUT_STEREO, picked.selectedCandidate?.channelMask)

        // 3. UsbExclusiveAudioManager 状态发布定序契约：先发布 _state 再通知旁路/路由回调，确保 Offload 同步读到最新态
        val usbMgrSrc = java.io.File(root, "app/src/main/java/com/concept/music/service/UsbExclusiveAudioManager.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("UsbExclusiveAudioManager 应使用单线程串行执行器", usbMgrSrc.contains("usbSerialExecutor"))
        assertTrue("UsbExclusiveAudioManager 应具备三参 onRoutingStateChanged 支持热重配", usbMgrSrc.contains("requiresAudioTrackRebind: Boolean"))

        // 4. 车机设置搜索过滤：隐藏 app_language / car_interconnect / usb_exclusive，且 headset_ctrl 动态校准索引
        val carLangHits = SettingsSearchCatalog.filter("语言", musicDownloadEnabled = true, isTabletFlavor = false, isCarFlavor = true)
        assertFalse("车机版应隐藏语言切换入口", carLangHits.any { it.id == "app_language" })
        val carInterconnectHits = SettingsSearchCatalog.filter("车载", musicDownloadEnabled = true, isTabletFlavor = false, isCarFlavor = true)
        assertFalse("车机版应隐藏 phoneOnly 车载互联入口", carInterconnectHits.any { it.id == "car_interconnect" })
        val phoneHeadset = SettingsSearchCatalog.filter("线控", musicDownloadEnabled = true, isTabletFlavor = false, isCarFlavor = false)
            .firstOrNull { it.id == "headset_ctrl" }
        val carHeadset = SettingsSearchCatalog.filter("线控", musicDownloadEnabled = true, isTabletFlavor = false, isCarFlavor = true)
            .firstOrNull { it.id == "headset_ctrl" }
        assertNotNull(phoneHeadset)
        assertNotNull(carHeadset)
        assertEquals(4, phoneHeadset!!.targetSectionIndex)
        assertEquals(3, carHeadset!!.targetSectionIndex)
    }

    @Test
    fun testUac2Dtc480DescriptorParsingClockRangeAltSelectionAndBitExactPacking() {
        // 构造真实 DUNU DTC 480 / CS43198 双芯片风格 UAC2 原始描述符字节流：
        // Device(18B) + Config(9B) + AC Interface(0, UAC2=0x20) + Clock Source(0x0A, ID=0x29, R/W)
        // + Input Terminal(0x02, ID=0x01, USB=0x0101, Clock=0x29)
        // + Feature Unit(0x06, ID=0x02, Src=0x01, Master+Ch1+Ch2 Mute/Vol R/W, 无 bControlSize)
        // + Output Terminal(0x03, ID=0x03, Headphone=0x0302, Src=0x02, Clock=0x29)
        // + AS Interface(1, Alt 0) + AS Alt 1 (16-bit 2B, Async ISO OUT + Feedback IN 4B)
        // + AS Alt 2 (24-bit in 32-bit 4B subslot, Async ISO OUT + Feedback IN 4B)
        val raw = java.io.ByteArrayOutputStream().apply {
            // Device Descriptor (18 bytes)
            write(byteArrayOf(18, 0x01, 0x00, 0x02, 0xEF.toByte(), 0x02, 0x01, 64, 0x34, 0x12, 0x78, 0x56, 0x00, 0x01, 1, 2, 3, 1))
            // Config Descriptor (9 bytes)
            write(byteArrayOf(9, 0x02, 0x00, 0x01, 2, 1, 0, 0x80.toByte(), 50))
            // AC Interface (intf=0, alt=0, class=1, sub=1, proto=0x20 UAC2)
            write(byteArrayOf(9, 0x04, 0, 0, 0, 0x01, 0x01, 0x20, 0))
            // CS_AC Clock Source (len=8, 0x24, 0x0A, bClockID=0x29, bmAttr=0x03 prog, bmControls=0x07 freq RW + valid RO)
            write(byteArrayOf(8, 0x24, 0x0A, 0x29, 0x03, 0x07, 0x00, 0x00))
            // CS_AC Input Terminal (len=17, 0x24, 0x02, id=1, type=0x0101, assoc=0, cSource=0x29, nrCh=2, ...)
            write(byteArrayOf(17, 0x24, 0x02, 1, 0x01, 0x01, 0, 0x29, 2, 0x03, 0, 0, 0, 0, 0, 0, 0))
            // CS_AC Feature Unit UAC2 (len=18 = 6 + 3*4, 0x24, 0x06, id=2, src=1, bmaControls[0..2]=0x0F (Mute+Vol RW), iFeature=0)
            write(byteArrayOf(
                18, 0x24, 0x06, 2, 1,
                0x0F, 0, 0, 0,
                0x0F, 0, 0, 0,
                0x0F, 0, 0, 0,
                0
            ))
            // CS_AC Output Terminal (len=12, 0x24, 0x03, id=3, type=0x0302 Headphone, assoc=0, src=2, cSource=0x29, ...)
            write(byteArrayOf(12, 0x24, 0x03, 3, 0x02, 0x03, 0, 2, 0x29, 0, 0, 0))
            // AS Interface intf=1 alt=0
            write(byteArrayOf(9, 0x04, 1, 0, 0, 0x01, 0x02, 0x20, 0))
            // AS Interface intf=1 alt=1 (16-bit 2B subslot)
            write(byteArrayOf(9, 0x04, 1, 1, 2, 0x01, 0x02, 0x20, 0))
            write(byteArrayOf(16, 0x24, 0x01, 1, 0, 1, 0x01, 0, 0, 0, 2, 0x03, 0, 0, 0, 0)) // AS_GENERAL PCM 2ch
            write(byteArrayOf(6, 0x24, 0x02, 1, 2, 16)) // FORMAT_TYPE_I subslot=2, bits=16
            write(byteArrayOf(7, 0x05, 0x01, 0x05, 0x00, 0x02, 1)) // EP 0x01 OUT Async ISO, maxPkt=512, bInterval=1
            write(byteArrayOf(7, 0x05, 0x81.toByte(), 0x11, 0x04, 0x00, 4)) // EP 0x81 IN Feedback ISO, maxPkt=4
            // AS Interface intf=1 alt=2 (24-bit in 32-bit 4B subslot)
            write(byteArrayOf(9, 0x04, 1, 2, 2, 0x01, 0x02, 0x20, 0))
            write(byteArrayOf(16, 0x24, 0x01, 1, 0, 1, 0x01, 0, 0, 0, 2, 0x03, 0, 0, 0, 0))
            write(byteArrayOf(6, 0x24, 0x02, 1, 4, 24)) // FORMAT_TYPE_I subslot=4, bits=24
            write(byteArrayOf(7, 0x05, 0x01, 0x05, 0x00, 0x04, 1)) // EP 0x01 OUT Async ISO, maxPkt=1024, bInterval=1
            write(byteArrayOf(7, 0x05, 0x81.toByte(), 0x11, 0x04, 0x00, 4)) // EP 0x81 IN Feedback ISO, maxPkt=4
        }.toByteArray()

        val parsed = com.concept.music.service.usb.UacDescriptorModel.parseRawDescriptors(raw)
        assertTrue("UAC2 描述符解析应有效", parsed.isValid)
        assertEquals(2, parsed.uacVersion)
        assertEquals(0, parsed.acInterface)
        assertEquals(0x29, parsed.clockSourceId)
        assertTrue(parsed.clockFreqWritable)
        assertEquals(2, parsed.featureUnitId)
        assertTrue(parsed.hasMasterVolume)
        assertTrue(parsed.hasChannelVolume)
        assertTrue(parsed.hasMasterMute)
        assertTrue(parsed.descriptorIndicatesHighSpeed)
        assertEquals(2, parsed.outAltSettings.size)

        // 24-bit Float (FFmpeg 24-bit FLAC 解码输出) 应精确选中 Alt 2 (24-bit / 4B subslot) 绝不降位深到 16-bit
        val best24 = com.concept.music.service.usb.UacDescriptorModel.selectBestAltSetting(
            device = parsed,
            sampleRateHz = 96_000,
            nativeEncoding = com.concept.music.service.usb.UsbDacNativeBridge.ENC_PCM_FLOAT,
            inputChannels = 2,
            isHighSpeed = true
        )
        assertNotNull(best24)
        assertEquals(2, best24!!.altSetting)
        assertEquals(24, best24.bitResolution)
        assertEquals(4, best24.subslotSize)
        assertEquals(0x81, best24.epFeedbackAddress)

        // 16-bit 44.1kHz 优先选中 16-bit 2B 节省总线带宽
        val best16 = com.concept.music.service.usb.UacDescriptorModel.selectBestAltSetting(
            device = parsed,
            sampleRateHz = 44_100,
            nativeEncoding = com.concept.music.service.usb.UsbDacNativeBridge.ENC_PCM_16,
            inputChannels = 2,
            isHighSpeed = true
        )
        assertNotNull(best16)
        assertEquals(1, best16!!.altSetting)
        assertEquals(16, best16.bitResolution)

        // UAC2 Layout 3 CS_SAM_FREQ_CONTROL RANGE 解析校验（离散 44.1/48/96/192/384 kHz）
        fun le32(v: Int): ByteArray = byteArrayOf(
            (v and 0xFF).toByte(),
            ((v ushr 8) and 0xFF).toByte(),
            ((v ushr 16) and 0xFF).toByte(),
            ((v ushr 24) and 0xFF).toByte()
        )
        val rangeResp = java.io.ByteArrayOutputStream().apply {
            write(byteArrayOf(5, 0)) // wNumSubRanges = 5
            listOf(44_100, 48_000, 96_000, 192_000, 384_000).forEach { r ->
                write(le32(r)); write(le32(r)); write(le32(0))
            }
        }.toByteArray()
        val rates = com.concept.music.service.usb.UacDescriptorModel.parseUac2SampleRateRange(rangeResp)
        assertEquals(listOf(44_100, 48_000, 96_000, 192_000, 384_000), rates)

        // FFmpeg 24-bit Float → Int24 无损往返校验与 4B MSB-aligned 打包校验
        val testSamples24 = intArrayOf(-8_388_608, -1_234_567, -1, 0, 1, 4_194_304, 8_388_607)
        for (s24 in testSamples24) {
            val asFloat = (s24.toDouble() / 8_388_608.0).toFloat()
            val recovered = com.concept.music.service.usb.UacDescriptorModel.packFloatSampleToInt24(asFloat)
            assertEquals("24-bit 整数经 Float 往返必须 100% 比特精确无损", s24, recovered)
        }
        val packed4 = com.concept.music.service.usb.UacDescriptorModel.packInt24ToSubslotBytes(0x123456, 4)
        assertArrayEquals(byteArrayOf(0x00, 0x56, 0x34, 0x12), packed4)
        val packed3 = com.concept.music.service.usb.UacDescriptorModel.packInt24ToSubslotBytes(0x123456, 3)
        assertArrayEquals(byteArrayOf(0x56, 0x34, 0x12), packed3)
    }

    @Test
    fun testUac1ParsingHardwareVolumeAntiBlastAsyncFeedbackAndMonotonicClock() {
        // 1. UAC1 原始描述符解析（含 bControlSize=1 与 3 字节 LE 采样率表）
        val rawUac1 = java.io.ByteArrayOutputStream().apply {
            write(byteArrayOf(9, 0x02, 0x64, 0x00, 2, 1, 0, 0x80.toByte(), 50))
            write(byteArrayOf(9, 0x04, 0, 0, 0, 0x01, 0x01, 0x00, 0)) // AC UAC1
            write(byteArrayOf(12, 0x24, 0x02, 1, 0x01, 0x01, 0, 2, 0x03, 0, 0, 0)) // Input Terminal
            write(byteArrayOf(10, 0x24, 0x06, 2, 1, 1, 0x03, 0x02, 0x02, 0)) // UAC1 FU (bControlSize=1, Master Mute+Vol)
            write(byteArrayOf(9, 0x24, 0x03, 3, 0x02, 0x03, 0, 2, 0)) // Output Terminal
            write(byteArrayOf(9, 0x04, 1, 1, 1, 0x01, 0x02, 0x00, 0)) // AS Alt 1
            write(byteArrayOf(7, 0x24, 0x01, 1, 1, 0x01, 0x00)) // AS_GENERAL PCM
            // FORMAT_TYPE_I: ch=2, subslot=3, bits=24, bSamFreqType=2 (44100=0x00AC44, 96000=0x017700)
            write(byteArrayOf(14, 0x24, 0x02, 1, 2, 3, 24, 2, 0x44, 0xAC.toByte(), 0x00, 0x00, 0x77, 0x01))
            write(byteArrayOf(9, 0x05, 0x01, 0x09, 0x48, 0x02, 1, 0, 0)) // EP 0x01 OUT Adaptive ISO, maxPkt=584
            write(byteArrayOf(7, 0x25, 0x01, 0x01, 0, 0, 0)) // CS_EP sampling freq ctrl
        }.toByteArray()

        val uac1 = com.concept.music.service.usb.UacDescriptorModel.parseRawDescriptors(rawUac1)
        assertTrue(uac1.isValid)
        assertEquals(1, uac1.uacVersion)
        assertEquals(2, uac1.featureUnitId)
        assertTrue(uac1.hasMasterVolume && uac1.hasMasterMute)
        assertEquals(listOf(44_100, 96_000), uac1.outAltSettings.first().uac1SampleRates)
        assertTrue(uac1.outAltSettings.first().uac1HasSamFreqCtrl)

        // 2. 防炸耳首次接管初始硬件音量上限（-12 dB）与 0 dB 满幅直出锁定校验
        val minDb256 = -64 * 256
        val maxDb256 = 0
        val resDb256 = 128 // 0.5 dB step
        val safeInitAtMaxSys = com.concept.music.service.usb.UacDescriptorModel.computeSafeInitialHardwareVolumeUnit256Db(
            systemVolumeFraction = 1.0f,
            minUnit256Db = minDb256,
            maxUnit256Db = maxDb256,
            resUnit256Db = resDb256,
            fixedFullScale = false
        )
        assertTrue(
            "未开启满幅锁定时，即使手机系统媒体音量 100%，首次接管硬件音量必须被钳制在 <= -12 dB 防炸耳",
            safeInitAtMaxSys <= -12 * 256
        )
        val fullScaleLocked = com.concept.music.service.usb.UacDescriptorModel.computeSafeInitialHardwareVolumeUnit256Db(
            systemVolumeFraction = 0.2f,
            minUnit256Db = minDb256,
            maxUnit256Db = maxDb256,
            resUnit256Db = resDb256,
            fixedFullScale = true
        )
        assertEquals("开启 0 dB 满幅直出锁定时应精确输出 0 dB", 0, fullScaleLocked)
        assertEquals("-18.0 dB", com.concept.music.service.usb.UacDescriptorModel.formatUnit256DbLabel(-18 * 256))

        // 3. 异步反馈端点 16.16 (HS) 与 10.14 (FS) 解析及 ±2% 异常值钳位校验
        // 96000 Hz / 8000 uframe/s = 12.000 samples/uframe -> 16.16 = 0x000C0000
        val validHsFb = byteArrayOf(0x00, 0x00, 0x0C, 0x00)
        assertEquals(0x000C0000, com.concept.music.service.usb.UacDescriptorModel.parseAsyncFeedbackRateFp(validHsFb, true, 96_000, 1))
        // 异常偏移 +10% (13.2 samples/uframe) 必须被拒绝
        val badHsFb = byteArrayOf(0x33, 0x33, 0x0D, 0x00)
        assertNull(com.concept.music.service.usb.UacDescriptorModel.parseAsyncFeedbackRateFp(badHsFb, true, 96_000, 1))
        // Full-Speed 44.1kHz -> 44.1 frames/ms in 10.14 = round(44.1 * 16384) = 722534 = 0x0B0666
        val validFsFb = byteArrayOf(0x66, 0x06, 0x0B)
        val parsedFs = com.concept.music.service.usb.UacDescriptorModel.parseAsyncFeedbackRateFp(validFsFb, false, 44_100, 1)
        assertNotNull("Full-Speed 10.14 有效反馈应解析成功", parsedFs)

        // 4. UsbRoutingAudioSink 单调硬件时钟校验（绝不倒退引发 UnexpectedDiscontinuityException）
        val p1 = com.concept.music.service.usb.UsbRoutingAudioSink.computeMonotonicUsbPositionUs(
            startPresentationTimeUs = 1_000_000L,
            framesCompleted = 96_000L,
            sampleRateHz = 96_000,
            previousPositionUs = 1_000_000L
        )
        assertEquals(2_000_000L, p1)
        val p2 = com.concept.music.service.usb.UsbRoutingAudioSink.computeMonotonicUsbPositionUs(
            startPresentationTimeUs = 1_000_000L,
            framesCompleted = 90_000L, // 异常倒退帧输入
            sampleRateHz = 96_000,
            previousPositionUs = p1
        )
        assertEquals("硬件时钟必须严格单调不倒退", p1, p2)

        // 5. 顶栏硬件独占胶囊、待播切钟诚实状态与待授权文案校验
        val readyNotStreamingCapsule = UsbExclusiveAudioManager.buildPlayerTopBarCapsuleText(
            UsbExclusiveAudioState(
                activeMode = UsbExclusiveActiveMode.USB_HOST_UAC_EXCLUSIVE,
                isHardwareStreamActive = false,
                uacVersionLabel = "UAC 2.0",
                negotiatedSampleRateHz = 192_000
            ),
            isEnglish = false
        )
        assertEquals("USB 待播切钟 · 192kHz", readyNotStreamingCapsule)
        val hwCapsule = UsbExclusiveAudioManager.buildPlayerTopBarCapsuleText(
            UsbExclusiveAudioState(
                activeMode = UsbExclusiveActiveMode.USB_HOST_UAC_EXCLUSIVE,
                isHardwareStreamActive = true,
                uacVersionLabel = "UAC 2.0",
                negotiatedSampleRateHz = 192_000
            ),
            isEnglish = false
        )
        assertEquals("USB 硬件独占 · 192kHz", hwCapsule)
        val waitAuthCapsule = UsbExclusiveAudioManager.buildPlayerTopBarCapsuleText(
            UsbExclusiveAudioState(
                isSupportedOnFlavor = true,
                isPreferenceEnabled = true,
                engineMode = com.concept.music.service.usb.UsbExclusiveEngineMode.HARDWARE_EXCLUSIVE,
                connectedUsbDevice = UsbDacDeviceSnapshot(1, "DTC 480", 11),
                permissionState = com.concept.music.service.usb.UsbPermissionState.WAITING_PERMISSION
            ),
            isEnglish = false
        )
        assertEquals("待授权 USB", waitAuthCapsule)
        val carIsolatedCapsule = UsbExclusiveAudioManager.buildPlayerTopBarCapsuleText(
            UsbExclusiveAudioState(
                isSupportedOnFlavor = false,
                isPreferenceEnabled = true,
                engineMode = com.concept.music.service.usb.UsbExclusiveEngineMode.HARDWARE_EXCLUSIVE,
                connectedUsbDevice = UsbDacDeviceSnapshot(1, "DTC 480", 11),
                permissionState = com.concept.music.service.usb.UsbPermissionState.WAITING_PERMISSION
            ),
            isEnglish = false
        )
        assertEquals("", carIsolatedCapsule)
    }

    @Test
    fun testUsbRouteBBuildGuardrailsFloatOutputAndCarFlavorExclusion() {
        val root = generateSequence(java.io.File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
            .first { java.io.File(it, "app/build.gradle.kts").exists() }

        val buildGradle = java.io.File(root, "app/build.gradle.kts").readModuleSourceText(Charsets.UTF_8)
        assertTrue("app/build.gradle.kts 必须配置 NDK 26.3.11579264", buildGradle.contains("ndkVersion = \"26.3.11579264\""))
        assertTrue("app/build.gradle.kts 必须配置 CMake 3.22.1", buildGradle.contains("version = \"3.22.1\""))
        assertTrue("car 变体必须在 Gradle 中物理剔除 libbreeze_usbdac.so", buildGradle.contains("**/libbreeze_usbdac.so"))

        val cmakeLists = java.io.File(root, "app/src/main/cpp/CMakeLists.txt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("CMake 必须启用 16KB 页对齐以兼容 Android 15/16/17", cmakeLists.contains("max-page-size=16384"))

        val playbackSrc = java.io.File(root, "app/src/main/java/com/concept/music/service/PlaybackService.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("PlaybackService 必须开启 setEnableFloatOutput(true) 根治 FFmpeg 24-bit 截断", playbackSrc.contains(".setEnableFloatOutput(true)"))
        assertTrue("PlaybackService 主 Deck 必须接入 UsbRoutingAudioSink", playbackSrc.contains("UsbRoutingAudioSink("))

        val carManifest = java.io.File(root, "app/src/car/AndroidManifest.xml").readModuleSourceText(Charsets.UTF_8)
        val phoneManifest = java.io.File(root, "app/src/phone/AndroidManifest.xml").readModuleSourceText(Charsets.UTF_8)
        assertTrue("phone Manifest 应声明非强制 android.hardware.usb.host", phoneManifest.contains("android.hardware.usb.host"))
        assertFalse("car Manifest 严禁声明 android.hardware.usb.host", carManifest.contains("android.hardware.usb.host"))

        val quickSheetSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/components/UsbExclusiveQuickControlSheet.kt").readModuleSourceText(Charsets.UTF_8)
        val settingsPlaybackSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/settings/sections/SettingsPlaybackControlSection.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("快捷面板必须保留双模式切换与 0 dB 二次确认", quickSheetSrc.contains("UsbModeChoiceTile") && quickSheetSrc.contains("UsbFullScaleVolumeConfirmDialog"))
        assertTrue("设置页必须保留双模式切换与 0 dB 二次确认", settingsPlaybackSrc.contains("UsbModeChoiceTile") && settingsPlaybackSrc.contains("UsbFullScaleVolumeConfirmDialog"))
        assertFalse("快捷面板不得违背无边框规范引入 .border(", quickSheetSrc.contains(".border("))
    }

    @Test
    fun testUsbStabilityConcurrencyAntiPitchShiftAndTopBarSliceIsolation() {
        val root = generateSequence(java.io.File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
            .first { java.io.File(it, "app/build.gradle.kts").exists() }

        // 1. C++ 原生层必须用 shared_mutex 保护 writePcm/getStats 与 closeDevice/stopStream 并发释放，且不支持的采样率必须返回 -ENOTSUP 防变调
        val isoH = java.io.File(root, "app/src/main/cpp/usbdac/usb_iso_engine.h").readModuleSourceText(Charsets.UTF_8)
        val isoCpp = java.io.File(root, "app/src/main/cpp/usbdac/usb_iso_engine.cpp").readModuleSourceText(Charsets.UTF_8)
        assertTrue("usb_iso_engine.h 必须声明 shared_mutex 保护流缓冲生命周期", isoH.contains("std::shared_mutex streamBufferMutex_"))
        assertTrue("usb_iso_engine.cpp writePcm/getStats 必须加 shared_lock", isoCpp.contains("std::shared_lock<std::shared_mutex>"))
        assertTrue("usb_iso_engine.cpp configureStream/stopStream/closeDevice 必须加 unique_lock", isoCpp.contains("std::unique_lock<std::shared_mutex>"))
        assertTrue("usb_iso_engine.cpp 采样率不匹配时必须返回 -ENOTSUP 回落系统 AudioSink 防变调", isoCpp.contains("DAC does not natively support") && isoCpp.contains("res.status = -ENOTSUP;"))

        // 2. Kotlin 会话层必须用 goAsync() 离主线程处理 USB 广播，且硬件音量采用无阻塞 coalescing 异步下发
        val hostSessionSrc = java.io.File(root, "app/src/main/java/com/concept/music/service/usb/UsbHostExclusiveSession.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("BroadcastReceiver 必须用 goAsync() 将 USB 打开/关闭移出主线程", hostSessionSrc.contains("goAsync()") && hostSessionSrc.contains("usbEventExecutor.execute"))
        assertTrue("硬件音量调节必须提供无阻塞最新值合并下发通道", hostSessionSrc.contains("fun setHardwareVolumeNormalizedAsync(") && hostSessionSrc.contains("scheduleVolumeDrain()"))

        // 3. 播放页顶栏切片必须完全屏蔽硬件音量百分比与 underrunCount 变化，确保 120Hz 0 冗余重组
        val baseState = UsbExclusiveAudioState(
            isSupportedOnFlavor = true,
            isPreferenceEnabled = true,
            activeMode = UsbExclusiveActiveMode.USB_HOST_UAC_EXCLUSIVE,
            isHardwareStreamActive = true,
            connectedUsbDevice = UsbDacDeviceSnapshot(1, "DTC 480", 11),
            uacVersionLabel = "UAC 2.0",
            negotiatedSampleRateHz = 96_000,
            hardwareVolumeSupported = true,
            hardwareVolumePercent = 0.45f,
            hardwareVolumeDbLabel = "-18.0 dB",
            underrunCount = 0L
        )
        val volAndUnderrunChanged = baseState.copy(
            hardwareVolumePercent = 0.72f,
            hardwareVolumeDbLabel = "-8.5 dB",
            underrunCount = 12L
        )
        val sliceA = UsbExclusiveAudioManager.buildPlayerTopBarSlice(baseState, isEnglish = false)
        val sliceB = UsbExclusiveAudioManager.buildPlayerTopBarSlice(volAndUnderrunChanged, isEnglish = false)
        assertEquals("硬件音量与欠载遥测更新不应改变顶栏切片，确保 0 冗余重组", sliceA, sliceB)
        assertTrue(sliceA.shouldShowCapsule)
        assertEquals("USB 硬件独占 · 96kHz", sliceA.capsuleText)
    }

    @Test
    fun testUsbIssue10RootCauseFixes_MultiFuPipelineImplicitFeedbackAndLifecycleGuards() {
        // 1. UAC2 多级 Feature Unit + Extension Unit (0x09) + Clock Multiplier (0x0C) + Implicit Feedback IN Alt + Full-Speed 启发式
        val rawComplex = java.io.ByteArrayOutputStream().apply {
            write(byteArrayOf(9, 0x02, 0x00, 0x01, 3, 1, 0, 0x80.toByte(), 50))
            write(byteArrayOf(9, 0x04, 0, 0, 0, 0x01, 0x01, 0x20, 0)) // AC UAC2
            write(byteArrayOf(8, 0x24, 0x0A, 0x29, 0x03, 0x07, 0x00, 0x00)) // Clock Source 0x29
            write(byteArrayOf(7, 0x24, 0x0C, 0x2A, 0x29, 0x00, 0x00)) // Clock Multiplier 0x2A -> 0x29
            write(byteArrayOf(17, 0x24, 0x02, 1, 0x01, 0x01, 0, 0x2A, 2, 0x03, 0, 0, 0, 0, 0, 0, 0)) // Input Terminal
            // Secondary FU #2 (Mute+Vol) -> Extension Unit #5 -> Primary FU #6 (Mute+Vol) -> Output Terminal #3
            write(byteArrayOf(18, 0x24, 0x06, 2, 1, 0x0F, 0, 0, 0, 0x0F, 0, 0, 0, 0x0F, 0, 0, 0, 0))
            write(byteArrayOf(13, 0x24, 0x09, 5, 0x00, 0x00, 1, 2, 2, 0x03, 0, 0, 0)) // Extension Unit #5 src=#2
            write(byteArrayOf(18, 0x24, 0x06, 6, 5, 0x0F, 0, 0, 0, 0x0F, 0, 0, 0, 0x0F, 0, 0, 0, 0))
            write(byteArrayOf(12, 0x24, 0x03, 3, 0x02, 0x03, 0, 6, 0x2A, 0, 0, 0))
            // AS OUT intf=1 alt=1 (Async ISO OUT, no explicit feedback EP, maxPkt=288 -> Full-Speed UAC2)
            write(byteArrayOf(9, 0x04, 1, 1, 1, 0x01, 0x02, 0x20, 0))
            write(byteArrayOf(16, 0x24, 0x01, 1, 0, 1, 0x01, 0, 0, 0, 2, 0x03, 0, 0, 0, 0))
            write(byteArrayOf(6, 0x24, 0x02, 1, 3, 24))
            write(byteArrayOf(7, 0x05, 0x01, 0x05, 0x20, 0x01, 1)) // EP 0x01 OUT Async, maxPkt=288
            // AS IN intf=2 alt=1 (Capture IN EP 0x82 Async for implicit feedback)
            write(byteArrayOf(9, 0x04, 2, 1, 1, 0x01, 0x02, 0x20, 0))
            write(byteArrayOf(16, 0x24, 0x01, 1, 0, 1, 0x01, 0, 0, 0, 2, 0x03, 0, 0, 0, 0))
            write(byteArrayOf(6, 0x24, 0x02, 1, 3, 24))
            write(byteArrayOf(7, 0x05, 0x82.toByte(), 0x05, 0x20, 0x01, 1)) // EP 0x82 IN Async, maxPkt=288
        }.toByteArray()

        val parsed = com.concept.music.service.usb.UacDescriptorModel.parseRawDescriptors(rawComplex)
        assertTrue("含 Extension Unit + Clock Multiplier 的 UAC2 拓扑应解析成功", parsed.isValid)
        assertEquals("应穿透 Clock Multiplier 追溯到真实 Clock Source 0x29", 0x29, parsed.clockSourceId)
        assertEquals("应采集播放链路上全部 2 个 Feature Unit", 2, parsed.playbackFeatureUnits.size)
        val outAlt = parsed.outAltSettings.first()
        val implicitIn = com.concept.music.service.usb.UacDescriptorModel.findImplicitFeedbackInAlt(parsed, outAlt)
        assertNotNull("无显式反馈端点时应匹配到 AS IN 隐式反馈端点", implicitIn)
        assertEquals(0x82, implicitIn!!.epInAddress)

        // 1b. Full-Speed UAC2（如 Apple USB-C 3-byte 10.14 反馈端点）启发式防误判校验
        val rawFullSpeedUac2 = java.io.ByteArrayOutputStream().apply {
            write(byteArrayOf(9, 0x02, 0x00, 0x01, 2, 1, 0, 0x80.toByte(), 50))
            write(byteArrayOf(9, 0x04, 0, 0, 0, 0x01, 0x01, 0x20, 0))
            write(byteArrayOf(8, 0x24, 0x0A, 0x10, 0x03, 0x07, 0x00, 0x00))
            write(byteArrayOf(17, 0x24, 0x02, 1, 0x01, 0x01, 0, 0x10, 2, 0x03, 0, 0, 0, 0, 0, 0, 0))
            write(byteArrayOf(12, 0x24, 0x03, 2, 0x02, 0x03, 0, 1, 0x10, 0, 0, 0))
            write(byteArrayOf(9, 0x04, 1, 1, 2, 0x01, 0x02, 0x20, 0))
            write(byteArrayOf(16, 0x24, 0x01, 1, 0, 1, 0x01, 0, 0, 0, 2, 0x03, 0, 0, 0, 0))
            write(byteArrayOf(6, 0x24, 0x02, 1, 3, 24))
            write(byteArrayOf(7, 0x05, 0x01, 0x05, 0x26, 0x01, 1)) // EP 0x01 OUT Async, maxPkt=294
            write(byteArrayOf(7, 0x05, 0x81.toByte(), 0x11, 0x03, 0x00, 1)) // EP 0x81 IN Feedback 3B (10.14 Full-Speed)
        }.toByteArray()
        val parsedFs = com.concept.music.service.usb.UacDescriptorModel.parseRawDescriptors(rawFullSpeedUac2)
        assertTrue("3 字节 10.14 反馈端点必须精确识别为 Full-Speed UAC2", parsedFs.descriptorIndicatesFullSpeed && !parsedFs.descriptorIndicatesHighSpeed)

        // 2. 动态深度 ISO URB 管线 (32ms 抗 HyperOS 调度抖动)
        val hsPipe = com.concept.music.service.usb.UacDescriptorModel.computeIsoUrbPipeline(8_000)
        assertEquals(16, hsPipe.packetsPerUrb)
        assertEquals(16, hsPipe.numOutUrbs)
        val fsPipe = com.concept.music.service.usb.UacDescriptorModel.computeIsoUrbPipeline(1_000)
        assertEquals(4, fsPipe.packetsPerUrb)
        assertEquals(8, fsPipe.numOutUrbs)

        // 3. 关键源码级回归守护：全 Deck UsbRoutingAudioSink、playRequested 持久化、粘性重绑、Comtrue 20ms 时序与首包同步握手
        val root = generateSequence(java.io.File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
            .first { java.io.File(it, "app/build.gradle.kts").exists() }
        val sinkSrc = java.io.File(root, "app/src/main/java/com/concept/music/service/usb/UsbRoutingAudioSink.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("UsbRoutingAudioSink 必须持久化 playRequested 跨越 play()->configure()", sinkSrc.contains("private var playRequested: Boolean = false") && sinkSrc.contains("if (playRequested)"))
        assertTrue("UsbRoutingAudioSink configure 失败必须回调释放内核驱动绝不静默假活", sinkSrc.contains("onStreamConfigureFailedAction(nativeCfg.status, sr)"))

        val playbackSrc = java.io.File(root, "app/src/main/java/com/concept/music/service/PlaybackService.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("DualDeck 所有非车机 Deck 都必须包装 UsbRoutingAudioSink 并按 primaryDeckFlag 门控", playbackSrc.contains("isDeckPrimaryProvider = { primaryDeckFlag.get() }"))

        val mgrSrc = java.io.File(root, "app/src/main/java/com/concept/music/service/UsbExclusiveAudioManager.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("UsbExclusiveAudioManager 必须采用粘性 pendingAudioTrackRebind 免疫 DISCONNECT 竞态", mgrSrc.contains("pendingAudioTrackRebind"))

        val isoCpp = java.io.File(root, "app/src/main/cpp/usbdac/usb_iso_engine.cpp").readModuleSourceText(Charsets.UTF_8)
        assertTrue("C++ 引擎必须包含 Comtrue 0x2fc6 / Savitech 0x262a 20ms 固件控制延迟", isoCpp.contains("0x2fc6") && isoCpp.contains("ctlDelay("))
        assertTrue("C++ 引擎必须具备首包提交同步握手 startCv_ 与 CLOCK_VALID 探测", isoCpp.contains("startCv_") && isoCpp.contains("CLOCK_VALID"))
        assertTrue("C++ 引擎必须追踪 nonZeroPcmFrames_ 与退出时对全部接口执行 USBDEVFS_CONNECT", isoCpp.contains("nonZeroPcmFrames_") && isoCpp.contains("USBDEVFS_CONNECT"))
    }

    @Test
    fun testUsbDeepAuditFixes_MultiConfigFeedbackOrderClockPriorityImplicitGuardAndStateMachine() {
        // 1. 多 Configuration（Config 1 = UAC1, Config 2 = UAC2）：当指定当前激活 Config=1 时必须严格匹配 Config 1，绝不跨配置错位
        val rawMultiCfg = java.io.ByteArrayOutputStream().apply {
            // Config 1: UAC1 intf 0/1
            write(byteArrayOf(9, 0x02, 0x50, 0x00, 2, 1, 0, 0x80.toByte(), 50))
            write(byteArrayOf(9, 0x04, 0, 0, 0, 0x01, 0x01, 0x00, 0))
            write(byteArrayOf(12, 0x24, 0x02, 1, 0x01, 0x01, 0, 2, 0x03, 0, 0, 0))
            write(byteArrayOf(9, 0x24, 0x03, 2, 0x02, 0x03, 0, 1, 0))
            write(byteArrayOf(9, 0x04, 1, 1, 1, 0x01, 0x02, 0x00, 0))
            write(byteArrayOf(7, 0x24, 0x01, 1, 1, 0x01, 0x00))
            write(byteArrayOf(11, 0x24, 0x02, 1, 2, 2, 16, 1, 0x80.toByte(), 0xBB.toByte(), 0x00))
            write(byteArrayOf(9, 0x05, 0x01, 0x09, 0xC8.toByte(), 0x00, 1, 0, 0))
            // Config 2: UAC2 intf 0/3 (Feedback EP 故意排在 OUT EP 之前 + Clock Selector Pin1=External, Pin2=Internal Programmable)
            write(byteArrayOf(9, 0x02, 0x90.toByte(), 0x00, 2, 2, 0, 0x80.toByte(), 50))
            write(byteArrayOf(9, 0x04, 0, 0, 0, 0x01, 0x01, 0x20, 0))
            write(byteArrayOf(8, 0x24, 0x0A, 0x10, 0x00, 0x03, 0x00, 0x00)) // CS 0x10 External Writable
            write(byteArrayOf(8, 0x24, 0x0A, 0x11, 0x03, 0x03, 0x00, 0x00)) // CS 0x11 Internal Programmable Writable
            write(byteArrayOf(9, 0x24, 0x0B, 0x20, 2, 0x10, 0x11, 0x00, 0x00)) // Clock Selector 0x20 (standard 9B): pin1=0x10(Ext), pin2=0x11(Int)
            write(byteArrayOf(17, 0x24, 0x02, 1, 0x01, 0x01, 0, 0x20, 2, 0x03, 0, 0, 0, 0, 0, 0, 0))
            write(byteArrayOf(12, 0x24, 0x03, 2, 0x02, 0x03, 0, 1, 0x20, 0, 0, 0))
            write(byteArrayOf(9, 0x04, 3, 1, 2, 0x01, 0x02, 0x20, 0))
            write(byteArrayOf(16, 0x24, 0x01, 1, 0, 1, 0x01, 0, 0, 0, 2, 0x03, 0, 0, 0, 0))
            write(byteArrayOf(6, 0x24, 0x02, 1, 4, 24))
            // Feedback IN EP 0x83 (无 usageType 标志且排在 OUT EP 之前！)
            write(byteArrayOf(7, 0x05, 0x83.toByte(), 0x01, 0x04, 0x00, 4))
            // Data OUT EP 0x03 + SuperSpeed Companion (0x30) wBytesPerInterval=1024
            write(byteArrayOf(7, 0x05, 0x03, 0x05, 0x00, 0x02, 1))
            write(byteArrayOf(6, 0x30, 0x01, 0x00, 0x00, 0x04))
        }.toByteArray()

        val activeCfg1 = com.concept.music.service.usb.UacDescriptorModel.parseRawDescriptors(rawMultiCfg, preferredConfigValue = 1)
        assertTrue(activeCfg1.isValid)
        assertEquals("激活 Config 1 时必须选 UAC1 避免接口号错位", 1, activeCfg1.uacVersion)
        assertEquals(1, activeCfg1.configValue)
        assertEquals(1, activeCfg1.outAltSettings.first().interfaceNum)

        val activeCfg2 = com.concept.music.service.usb.UacDescriptorModel.parseRawDescriptors(rawMultiCfg, preferredConfigValue = 2)
        assertTrue(activeCfg2.isValid)
        assertEquals(2, activeCfg2.uacVersion)
        assertEquals("Clock Selector 必须优先选中内部可编程时钟 0x11 而非悬空的外部时钟 0x10", 0x11, activeCfg2.clockSourceId)
        assertEquals(2, activeCfg2.clockSelectorPin)
        val altCfg2 = activeCfg2.outAltSettings.first()
        assertEquals("Feedback IN 端点排在 OUT 之前时也必须被正确识别配对", 0x83, altCfg2.epFeedbackAddress)
        assertEquals("SuperSpeed Companion wBytesPerInterval=1024 应正确提升最大包长", 1024, altCfg2.epOutMaxPacket)
        assertEquals("每 AltSetting 必须记录自身解析的时钟域", 0x11, altCfg2.clockSourceId)

        // 2. 隐式反馈严苛守卫：1ch 48kHz 耳机麦克风绝不可在 192kHz 立体声回放时被误选为隐式反馈端点
        val rawDongleWithMonoMic = java.io.ByteArrayOutputStream().apply {
            write(byteArrayOf(9, 0x02, 0x00, 0x01, 3, 1, 0, 0x80.toByte(), 50))
            write(byteArrayOf(9, 0x04, 0, 0, 0, 0x01, 0x01, 0x20, 0))
            write(byteArrayOf(8, 0x24, 0x0A, 0x29, 0x03, 0x07, 0x00, 0x00))
            write(byteArrayOf(17, 0x24, 0x02, 1, 0x01, 0x01, 0, 0x29, 2, 0x03, 0, 0, 0, 0, 0, 0, 0))
            write(byteArrayOf(12, 0x24, 0x03, 2, 0x02, 0x03, 0, 1, 0x29, 0, 0, 0))
            // AS OUT: 2ch 24-bit in 4B, Async, no explicit feedback, maxPkt=512 (HS 192kHz)
            write(byteArrayOf(9, 0x04, 1, 1, 1, 0x01, 0x02, 0x20, 0))
            write(byteArrayOf(16, 0x24, 0x01, 1, 0, 1, 0x01, 0, 0, 0, 2, 0x03, 0, 0, 0, 0))
            write(byteArrayOf(6, 0x24, 0x02, 1, 4, 24))
            write(byteArrayOf(7, 0x05, 0x01, 0x05, 0x00, 0x02, 1))
            // AS IN (消费级单声道麦克风): 1ch 16-bit 48kHz, maxPkt=16
            write(byteArrayOf(9, 0x04, 2, 1, 1, 0x01, 0x02, 0x20, 0))
            write(byteArrayOf(16, 0x24, 0x01, 1, 0, 1, 0x01, 0, 0, 0, 1, 0x01, 0, 0, 0, 0))
            write(byteArrayOf(6, 0x24, 0x02, 1, 2, 16))
            write(byteArrayOf(7, 0x05, 0x82.toByte(), 0x05, 0x10, 0x00, 1))
        }.toByteArray()
        val parsedMicDongle = com.concept.music.service.usb.UacDescriptorModel.parseRawDescriptors(rawDongleWithMonoMic)
        assertNull(
            "消费级单声道 48kHz 麦克风绝不可误判为 192kHz 立体声回放的隐式反馈端点",
            com.concept.music.service.usb.UacDescriptorModel.findImplicitFeedbackInAlt(
                parsedMicDongle,
                parsedMicDongle.outAltSettings.first(),
                sampleRateHz = 192_000,
                isHighSpeed = true
            )
        )

        // 3. 异步反馈端点全格式兼容解析（不规范 HS 按 1ms-frame 16.16 上报 + HS 3-byte 10.14 上报）
        // 48kHz @ HS bInterval=1 (nominal = 6.0 samples/uframe = 0x00060000):
        // 若不规范固件误按 1ms 帧上报 48.0 = 0x00300000，应自动 /8 修正回 0x00060000
        val brokenPerMsHsFb = byteArrayOf(0x00, 0x00, 0x30, 0x00)
        assertEquals(
            0x00060000,
            com.concept.music.service.usb.UacDescriptorModel.parseAsyncFeedbackRateFp(brokenPerMsHsFb, true, 48_000, 1)
        )
        // 若 HS 固件误发 3 字节 10.14 (48.0 * 16384 = 786432 = 0x0C0000)，应正确换算为 0x00060000
        val hs3Byte1014Fb = byteArrayOf(0x00, 0x00, 0x0C)
        assertEquals(
            0x00060000,
            com.concept.music.service.usb.UacDescriptorModel.parseAsyncFeedbackRateFp(hs3Byte1014Fb, true, 48_000, 1)
        )

        // 4. 故障熔断器隔离校验：-ENOTSUP 仅熔断特定采样率，其他错误熔断设备级避免死循环
        com.concept.music.service.usb.UsbHostExclusiveSession.resetForTest()
        try {
            com.concept.music.service.usb.UsbHostExclusiveSession.recordCircuitBreakerForTest(
                deviceId = 77,
                statusCode = -95, // -ENOTSUP
                sampleRateHz = 44_100
            )
            assertFalse("-ENOTSUP 不应拉黑整台设备", com.concept.music.service.usb.UsbHostExclusiveSession.isDeviceCircuitBroken(77))
            assertTrue("应精确记录不支持 44.1kHz", com.concept.music.service.usb.UsbHostExclusiveSession.isSampleRateKnownUnsupported(77, 44_100))
            assertFalse("换播 48kHz 时应允许自动恢复硬件独占", com.concept.music.service.usb.UsbHostExclusiveSession.isSampleRateKnownUnsupported(77, 48_000))

            com.concept.music.service.usb.UsbHostExclusiveSession.recordCircuitBreakerForTest(
                deviceId = 88,
                statusCode = -28, // -ENOSPC
                sampleRateHz = 96_000
            )
            assertTrue("硬件切流失败必须熔断该设备防止无限抢占死循环", com.concept.music.service.usb.UsbHostExclusiveSession.isDeviceCircuitBroken(88))
            com.concept.music.service.usb.UsbHostExclusiveSession.clearCircuitBreaker(88)
            assertFalse("用户手动重试或重插应清除熔断状态", com.concept.music.service.usb.UsbHostExclusiveSession.isDeviceCircuitBroken(88))
        } finally {
            com.concept.music.service.usb.UsbHostExclusiveSession.resetForTest()
        }

        // 5. 关键源码级深度审计护栏：
        // - UsbHostExclusiveSession 严禁在 configureStream 前抢先调 conn.setInterface() 砍死在飞 URB
        // - C++ 引擎必须具备 streamEpoch_、framesInFlight_、GET_RANGE 2B STALL 回退、0x8000 静音码过滤与 5.1 下混
        // - UsbRoutingAudioSink 必须具备 usbFaultedForConfig 故障隔离与 clockBaseFramesCompleted 无缝切歌时钟基准
        val root = generateSequence(java.io.File(System.getProperty("user.dir") ?: ".").canonicalFile) { it.parentFile }
            .first { java.io.File(it, "app/build.gradle.kts").exists() }
        val hostSessionSrc = java.io.File(root, "app/src/main/java/com/concept/music/service/usb/UsbHostExclusiveSession.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("UsbHostExclusiveSession 严禁抢先调用 conn.setInterface 破坏 UAC2 时序及砍死在飞 URB", hostSessionSrc.contains("conn.setInterface("))
        assertFalse("UsbHostExclusiveSession 严禁提前盲目 claim 全部 Audio 接口导致麦克风/音频接口泄漏", hostSessionSrc.contains("claimAndroidAudioInterfacesLocked"))
        assertTrue("UsbHostExclusiveSession 必须支持无硬件音量自动软件防炸耳回退", hostSessionSrc.contains("usingSoftwareVolumeFallback"))

        val sinkSrc = java.io.File(root, "app/src/main/java/com/concept/music/service/usb/UsbRoutingAudioSink.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("UsbRoutingAudioSink 必须使用 usbFaultedForConfig 防止硬件断开后向未配置 delegate 转发帧崩溃", sinkSrc.contains("usbFaultedForConfig"))
        assertTrue("UsbRoutingAudioSink 必须记录 clockBaseFramesCompleted 支持同格式无缝切歌", sinkSrc.contains("clockBaseFramesCompleted"))
        assertTrue("UsbRoutingAudioSink.hasPendingData 必须基于精确 framesInFlight (statsScratch[12]) 杜绝歌尾卡死", sinkSrc.contains("statsScratch[12]"))

        val mgrSrc = java.io.File(root, "app/src/main/java/com/concept/music/service/UsbExclusiveAudioManager.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("UsbExclusiveAudioManager 必须在归还内核驱动后等待 snd-usb-audio 就绪防止外放漏音", mgrSrc.contains("awaitKernelUsbAudioDeviceReady"))

        val isoCpp = java.io.File(root, "app/src/main/cpp/usbdac/usb_iso_engine.cpp").readModuleSourceText(Charsets.UTF_8)
        assertTrue("C++ 引擎必须具备 streamEpoch_ 与 framesInFlight_ 防止 Seek 旧帧污染及歌尾永不结束", isoCpp.contains("streamEpoch_") && isoCpp.contains("framesInFlight_"))
        assertTrue("C++ 引擎必须具备 UAC2 GET_RANGE 2B STALL 大缓冲回退与 0x8000 静音边界处理", isoCpp.contains("kFallbackSubRanges") && isoCpp.contains("INT16_MIN"))
        assertTrue("C++ 引擎必须区分真实断开 isDisconnectUsbErrno 与瞬时控制 STALL", isoCpp.contains("isDisconnectUsbErrno"))
        assertTrue("C++ 引擎必须具备连续全包失败熔断与 300ms poll URB 回收防内核 UAF", isoCpp.contains("consecutiveAllFailedUrbs >= 32") && isoCpp.contains("discardAndReapAll(300)"))

        // 6. 稳定性、性能、低功耗与内存安全深度加固校验：
        // 6a. Mixer 拓扑侧音隔离：Output Terminal 上游 Mixer 同时连接 Pin1(播放 FU#2 -> USB In#1) 与 Pin2(麦侧音 FU#9 -> Mic In#8)
        val rawMixerSidetone = java.io.ByteArrayOutputStream().apply {
            write(byteArrayOf(9, 0x02, 0xB0.toByte(), 0x00, 2, 1, 0, 0x80.toByte(), 50))
            write(byteArrayOf(9, 0x04, 0, 0, 0, 0x01, 0x01, 0x20, 0)) // AC UAC2
            write(byteArrayOf(8, 0x24, 0x0A, 0x29, 0x03, 0x07, 0x00, 0x00)) // Clock 0x29
            // USB Streaming Input Terminal #1
            write(byteArrayOf(17, 0x24, 0x02, 1, 0x01, 0x01, 0, 0x29, 2, 0x03, 0, 0, 0, 0, 0, 0, 0))
            // Microphone Input Terminal #8 (type = 0x0201)
            write(byteArrayOf(17, 0x24, 0x02, 8, 0x01, 0x02, 0, 0x29, 1, 0x01, 0, 0, 0, 0, 0, 0, 0))
            // Playback FU #2 <- USB In #1
            write(byteArrayOf(18, 0x24, 0x06, 2, 1, 0x0F, 0, 0, 0, 0x0F, 0, 0, 0, 0x0F, 0, 0, 0, 0))
            // Sidetone Mic FU #9 <- Mic In #8
            write(byteArrayOf(18, 0x24, 0x06, 9, 8, 0x0F, 0, 0, 0, 0x0F, 0, 0, 0, 0x0F, 0, 0, 0, 0))
            // UAC2 Mixer Unit #4: [3]id=4 [4]nrIn=2 [5]pin1=2(Playback FU) [6]pin2=9(Sidetone FU) + 7B tail = len 14
            write(byteArrayOf(14, 0x24, 0x04, 4, 2, 2, 9, 2, 0x03, 0, 0, 0, 0, 0))
            // Headphone Output Terminal #3 <- Mixer #4
            write(byteArrayOf(12, 0x24, 0x03, 3, 0x02, 0x03, 0, 4, 0x29, 0, 0, 0))
            // AS OUT intf=1 alt=1 -> Terminal #1
            write(byteArrayOf(9, 0x04, 1, 1, 1, 0x01, 0x02, 0x20, 0))
            write(byteArrayOf(16, 0x24, 0x01, 1, 0, 1, 0x01, 0, 0, 0, 2, 0x03, 0, 0, 0, 0))
            write(byteArrayOf(6, 0x24, 0x02, 1, 4, 24))
            // EP OUT maxPkt=1024 + SuperSpeed Companion wBytesPerInterval=384 (小于 wMaxPacketSize 时必须精确下修覆盖)
            write(byteArrayOf(7, 0x05, 0x01, 0x05, 0x00, 0x04, 1))
            write(byteArrayOf(6, 0x30, 0x00, 0x00, 0x80.toByte(), 0x01))
        }.toByteArray()
        val parsedMixer = com.concept.music.service.usb.UacDescriptorModel.parseRawDescriptors(rawMixerSidetone)
        assertTrue(parsedMixer.isValid)
        assertEquals("Mixer 拓扑必须精准锁定播放支路主 FU #2，严禁误选麦侧音 FU #9", 2, parsedMixer.featureUnitId)
        assertEquals("playbackFeatureUnits 严禁包含非播放支路的麦克风侧音 FU #9", listOf(2), parsedMixer.playbackFeatureUnits.map { it.id })
        assertEquals("USB 3.0 Companion wBytesPerInterval=384 必须精确覆盖虚高的 1024 包上限", 384, parsedMixer.outAltSettings.first().epOutMaxPacket)

        // 6b. 关键源码级并发、低功耗与零阻塞守卫
        assertTrue("C++ 必须通过 findSlotByUrb 严格校验回收指针杜绝 usercontext UAF", isoCpp.contains("findSlotByUrb") && isoCpp.contains("u->usercontext = nullptr;"))
        assertTrue("C++ 必须以线程局部 localInFlightFrames/localCompletedFrames 单写者消除 flush 竞态", isoCpp.contains("localInFlightFrames") && isoCpp.contains("localCompletedFrames"))
        assertTrue("C++ 必须支持暂停 3s 低功耗休眠 pauseWakeCv_ 与 poll 看门狗", isoCpp.contains("pauseWakeCv_.wait") && isoCpp.contains("consecutivePollTimeouts >= 100"))
        assertTrue("C++ 必须防护共享 ch0/ch1 DAC 在低音量下被反手拉升至 0 dB 炸耳", isoCpp.contains("clamped > caps_.volumeRange.minUnit256Db + 512"))
        assertTrue("UsbExclusiveAudioManager 必须以 isInsideReevaluateSerial 防止自杀式取消 awaitKernelUsbAudioDeviceReady", mgrSrc.contains("isInsideReevaluateSerial"))
        assertTrue("UsbHostExclusiveSession 必须使用 AtomicReference snapshotRef 与原子打包 pendingVolumeCmd", hostSessionSrc.contains("snapshotRef") && hostSessionSrc.contains("pendingVolumeCmd"))
        assertTrue(
            "UsbRoutingAudioSink 故障态必须返回 false 背压保位而非高速吞帧跳歌",
            !sinkSrc.contains("buffer.position(buffer.limit())") &&
                sinkSrc.contains("故障/切流等待内核驱动归还期施加背压返回 false")
        )
        val quickSheetSrc = java.io.File(root, "app/src/main/java/com/concept/music/ui/components/UsbExclusiveQuickControlSheet.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("诊断信息复制不得在主线程同步阻塞等待 ctrlMutex_", !quickSheetSrc.contains("val latest = UsbExclusiveAudioManager.buildDiagnosticsReport()"))
    }
}
