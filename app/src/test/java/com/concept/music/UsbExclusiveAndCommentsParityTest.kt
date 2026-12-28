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
}
