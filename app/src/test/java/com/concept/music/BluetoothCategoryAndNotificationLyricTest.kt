package com.concept.music

import android.bluetooth.BluetoothClass
import android.content.SharedPreferences
import android.media.AudioDeviceInfo
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.LyricLine
import com.concept.music.data.model.LyricWord
import com.concept.music.data.model.Song
import com.concept.music.service.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.lang.reflect.Proxy

/**
 * 蓝牙设备四分类智能识别、零打扰分流、锁屏通知卡片实时歌词与 PlaybackService 路由/省电/去阻塞专项测试
 */
class BluetoothCategoryAndNotificationLyricTest {

    private class InMemorySharedPreferences : SharedPreferences {
        private val map = LinkedHashMap<String, Any?>()
        override fun getAll(): MutableMap<String, *> = LinkedHashMap(map)
        override fun getString(key: String?, defValue: String?): String? = (map[key] as? String) ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (map[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = (map[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (map[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (map[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (map[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = map.containsKey(key)
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val staged = LinkedHashMap<String, Any?>()
            private val removals = HashSet<String>()
            private var clearAll = false
            override fun putString(key: String?, value: String?) = apply { if (key != null) { removals.remove(key); staged[key] = value } }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) { removals.remove(key); staged[key] = values?.toSet() } }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) { removals.remove(key); staged[key] = value } }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) { removals.remove(key); staged[key] = value } }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) { removals.remove(key); staged[key] = value } }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) { removals.remove(key); staged[key] = value } }
            override fun remove(key: String?) = apply { if (key != null) { staged.remove(key); removals.add(key) } }
            override fun clear() = apply { clearAll = true; staged.clear(); removals.clear() }
            override fun commit(): Boolean {
                if (clearAll) map.clear()
                removals.forEach { map.remove(it) }
                staged.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
                return true
            }
            override fun apply() { commit() }
        }
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    @Before
    fun setUp() {
        AppPermissionManager.resetForTest()
        AudioEffectManager.resetForTest()
        CarSessionManager.resetForTest()
        CarSessionManager.isTabletFlavorOverrideForTest = false
        CarSessionManager.isCarFlavorOverrideForTest = false
        PlaybackService.audioFocusDuckGain = 1.0f
        PlaybackService.updateAudioFocusMode(AudioFocusMode.EXCLUSIVE)
        PlaybackService.updateSteeringWheelZeroLatency(false)
    }

    @After
    fun tearDown() {
        CarSessionManager.resetForTest()
        AudioEffectManager.resetForTest()
        PlaybackService.audioFocusDuckGain = 1.0f
        PlaybackService.updateAudioFocusMode(AudioFocusMode.EXCLUSIVE)
        PlaybackService.updateSteeringWheelZeroLatency(false)
        AppPermissionManager.resetForTest()
    }

    @Test
    fun `蓝牙硬件类别码与LE Audio路由四分类精准识别且彻底移除HANDSFREE误判`() {
        // 1. 高危误判修复：AUDIO_VIDEO_HANDSFREE 绝不再被判定为车机
        val genericHandsfree = CarSessionManager.classifyBluetoothDevice(
            displayName = "BT-8820",
            bluetoothDeviceClass = BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE
        )
        assertEquals(
            "AUDIO_VIDEO_HANDSFREE 通用蓝牙外设必须归类为普通外设，严禁误判车机",
            BluetoothDeviceCategory.UNKNOWN_PERIPHERAL,
            genericHandsfree.category
        )

        val earbudHandsfree = CarSessionManager.classifyBluetoothDevice(
            displayName = "HUAWEI FreeBuds Pro 3",
            bluetoothDeviceClass = BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE
        )
        assertEquals(BluetoothDeviceCategory.HEADPHONE, earbudHandsfree.category)

        // 2. 精确车机硬件码仅采信 AUDIO_VIDEO_CAR_AUDIO 与 TYPE_BUS
        assertEquals(
            BluetoothDeviceCategory.CAR_HEAD_UNIT,
            CarSessionManager.classifyBluetoothDevice(
                displayName = "BT-8820",
                bluetoothDeviceClass = BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO
            ).category
        )
        assertEquals(
            BluetoothDeviceCategory.CAR_HEAD_UNIT,
            CarSessionManager.classifyBluetoothDevice(
                displayName = "Bus Sink",
                audioDeviceType = AudioDeviceInfo.TYPE_BUS
            ).category
        )

        // 3. 耳机 / 音箱 / 手表硬件码与 LE Audio 路由精准识别
        assertEquals(
            BluetoothDeviceCategory.HEADPHONE,
            CarSessionManager.classifyBluetoothDevice(
                displayName = "Generic-01",
                bluetoothDeviceClass = BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES
            ).category
        )
        assertEquals(
            BluetoothDeviceCategory.HEADPHONE,
            CarSessionManager.classifyBluetoothDevice(
                displayName = "Generic-02",
                bluetoothDeviceClass = BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET
            ).category
        )
        assertEquals(
            BluetoothDeviceCategory.HEADPHONE,
            CarSessionManager.classifyBluetoothDevice(
                displayName = "LE-Audio-01",
                audioDeviceType = AudioDeviceInfo.TYPE_BLE_HEADSET
            ).category
        )
        assertEquals(
            BluetoothDeviceCategory.SPEAKER,
            CarSessionManager.classifyBluetoothDevice(
                displayName = "Generic-03",
                bluetoothDeviceClass = BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER
            ).category
        )
        assertEquals(
            BluetoothDeviceCategory.SPEAKER,
            CarSessionManager.classifyBluetoothDevice(
                displayName = "Generic-04",
                bluetoothDeviceClass = BluetoothClass.Device.AUDIO_VIDEO_PORTABLE_AUDIO
            ).category
        )
        assertEquals(
            BluetoothDeviceCategory.SPEAKER,
            CarSessionManager.classifyBluetoothDevice(
                displayName = "LE-Audio-02",
                audioDeviceType = AudioDeviceInfo.TYPE_BLE_SPEAKER
            ).category
        )
        assertEquals(
            BluetoothDeviceCategory.WATCH_WEARABLE,
            CarSessionManager.classifyBluetoothDevice(
                displayName = "Generic-05",
                bluetoothDeviceClass = BluetoothClass.Device.WEARABLE_WRIST_WATCH
            ).category
        )
    }

    @Test
    fun `耳机音箱手表词库排除与收紧后车机词库精准识别验证`() {
        val speakers = listOf(
            "JBL Flip 6",
            "Harman Kardon Aura Studio 4",
            "B&O Beosound A1",
            "Sonos Roam 2",
            "Marshall Emberton II",
            "HomePod mini",
            "HUAWEI Sound X",
            "HUAWEI Sound Joy",
            "小爱音箱 Mini",
            "小度智能音箱",
            "天猫精灵方糖",
            "Bose SoundLink Flex",
            "漫步者音箱 R1280",
            "Desktop Speaker"
        )
        speakers.forEach { name ->
            val res = CarSessionManager.classifyBluetoothDevice(name)
            assertEquals("音箱「$name」应识别为 SPEAKER 而非车机", BluetoothDeviceCategory.SPEAKER, res.category)
        }

        val headphones = listOf(
            "AirPods Pro",
            "HUAWEI FreeBuds Pro 3",
            "Marshall Major IV",
            "B&O Beoplay EX",
            "JBL Tune Buds",
            "OPPO Enco X3",
            "车载蓝牙耳机"
        )
        headphones.forEach { name ->
            val res = CarSessionManager.classifyBluetoothDevice(name)
            assertEquals("耳机「$name」应识别为 HEADPHONE", BluetoothDeviceCategory.HEADPHONE, res.category)
        }

        val watches = listOf(
            "Apple Watch Ultra",
            "HUAWEI WATCH GT 4",
            "Xiaomi Watch S3",
            "小米手环 9",
            "OPPO Watch X"
        )
        watches.forEach { name ->
            val res = CarSessionManager.classifyBluetoothDevice(name)
            assertEquals("穿戴设备「$name」应识别为 WATCH_WEARABLE", BluetoothDeviceCategory.WATCH_WEARABLE, res.category)
        }

        val cars = listOf(
            "HUAWEI Car",
            "HUAWEI HiCar",
            "Ford SYNC 3",
            "BMW MINI",
            "MINI Cooper",
            "Audi A6L",
            "BYD DiLink",
            "Tesla Model Y",
            "Xiaomi SU7",
            "理想 L7",
            "车载音响"
        )
        cars.forEach { name ->
            val res = CarSessionManager.classifyBluetoothDevice(name)
            assertEquals("车机「$name」应识别为 CAR_HEAD_UNIT", BluetoothDeviceCategory.CAR_HEAD_UNIT, res.category)
        }

        // 收紧泛化词后不再误伤：单独 huawei / mini / handsfree / hands-free / sync / audio(防audi子串) / nokia(防kia子串)
        val unknownPeripherals = listOf(
            "HUAWEI BT-99",
            "Mini Pro",
            "HandsFree-200",
            "Hands-Free Kit",
            "Sync Audio",
            "BT Audio",
            "Nokia 3310",
            "Coral Box",
            "M10"
        )
        unknownPeripherals.forEach { name ->
            val res = CarSessionManager.classifyBluetoothDevice(name)
            assertEquals(
                "泛化或未知蓝牙「$name」必须安全落入 UNKNOWN_PERIPHERAL，绝不误判为车机",
                BluetoothDeviceCategory.UNKNOWN_PERIPHERAL,
                res.category
            )
        }
    }

    @Test
    fun `零打扰分流与手动标记车机或改回普通外设永久记忆验证`() {
        val fakePrefs = InMemorySharedPreferences()
        CarSessionManager.initWithSharedPreferencesForTest(fakePrefs)

        AudioEffectManager.setBassBoostStrength(280)
        PlaybackService.updateAudioFocusMode(AudioFocusMode.EXCLUSIVE)

        // 1. 耳机 / 音箱 / 手表 / 未知杂牌蓝牙均安全走普通外设：零弹窗、不切车载、保留原音质与线控焦点
        val nonCarSinks = listOf(
            ConnectedBluetoothAudioSink("MAC|01:02:03:04:05:01", "AirPods Pro", "01:02:03:04:05:01"),
            ConnectedBluetoothAudioSink("MAC|01:02:03:04:05:02", "JBL Flip 6", "01:02:03:04:05:02"),
            ConnectedBluetoothAudioSink("MAC|01:02:03:04:05:03", "HUAWEI WATCH GT 4", "01:02:03:04:05:03"),
            ConnectedBluetoothAudioSink(
                deviceKey = "MAC|01:02:03:04:05:04",
                displayName = "M10-BT",
                macAddress = "01:02:03:04:05:04",
                bluetoothDeviceClass = BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE
            )
        )
        for (sink in nonCarSinks) {
            CarSessionManager.onBluetoothSinksUpdated(null, listOf(sink), newlyAddedBluetooth = true)
            assertFalse("非车机设备「${sink.displayName}」绝不可激活车载模式", CarSessionManager.state.value.isCarModeActive)
            assertNull("非车机/未知设备「${sink.displayName}」绝不可弹出询问窗", CarSessionManager.state.value.pendingPromptCandidate)
            assertEquals(AudioFocusMode.EXCLUSIVE, PlaybackService.currentAudioFocusMode)
            assertFalse(PlaybackService.headsetButtonController.bypassMultiClickDelay)
            assertEquals(280, AudioEffectManager.state.value.bassBoostStrength)
        }

        // 2. 未知杂牌蓝牙手动一键标记为车机 -> 立即激活并永久记忆
        val customCarSink = nonCarSinks.last()
        CarSessionManager.setDeviceClassification(
            context = null,
            deviceKey = customCarSink.deviceKey,
            displayName = customCarSink.displayName,
            macAddress = customCarSink.macAddress,
            classification = CarDeviceClassification.CONFIRMED_CAR
        )
        assertTrue(CarSessionManager.state.value.isCarModeActive)
        assertEquals(CarConnectionSource.CONFIRMED_BLUETOOTH, CarSessionManager.state.value.activeConnectionSource)

        // 重启后重连该已标记设备仍自动进入车载模式
        CarSessionManager.onBluetoothSinksUpdated(null, emptyList(), newlyAddedBluetooth = false)
        CarSessionManager.initWithSharedPreferencesForTest(fakePrefs)
        CarSessionManager.onBluetoothSinksUpdated(null, listOf(customCarSink), newlyAddedBluetooth = true)
        assertTrue("手动标记为车机后应永久记忆，重启重连自动生效", CarSessionManager.state.value.isCarModeActive)

        // 3. 自动识别的明确车机 -> 连接自动响应，且支持一键改回普通外设并永久记忆
        val bydSink = ConnectedBluetoothAudioSink("MAC|AA:BB:CC:DD:EE:01", "BYD DiLink", "AA:BB:CC:DD:EE:01")
        CarSessionManager.onBluetoothSinksUpdated(null, listOf(bydSink), newlyAddedBluetooth = true)
        assertTrue("明确车机 BYD DiLink 应自动激活车载模式", CarSessionManager.state.value.isCarModeActive)
        assertNull(CarSessionManager.state.value.pendingPromptCandidate)

        // 用户一键改回普通外设 -> 立即退出车载并永久记住
        CarSessionManager.setDeviceClassification(
            context = null,
            deviceKey = bydSink.deviceKey,
            displayName = bydSink.displayName,
            macAddress = bydSink.macAddress,
            classification = CarDeviceClassification.IGNORED_NON_CAR
        )
        assertFalse("改回普通外设后应立即退出车载模式", CarSessionManager.state.value.isCarModeActive)
        assertEquals(AudioFocusMode.EXCLUSIVE, PlaybackService.currentAudioFocusMode)

        CarSessionManager.onBluetoothSinksUpdated(null, emptyList(), newlyAddedBluetooth = false)
        CarSessionManager.initWithSharedPreferencesForTest(fakePrefs)
        CarSessionManager.onBluetoothSinksUpdated(null, listOf(bydSink), newlyAddedBluetooth = true)
        assertFalse("改回普通外设的决定应永久记忆，重启重连不再自动切车载", CarSessionManager.state.value.isCarModeActive)
    }

    @Test
    fun `车载AVRCP路由校验严格排除投屏预览与非车机路由并正确选择通知卡片歌词模式`() {
        val bmwSink = ConnectedBluetoothAudioSink("MAC|11:22:33:44:55:AA", "BMW 530Li", "11:22:33:44:55:AA")
        val airPodsSink = ConnectedBluetoothAudioSink("MAC|11:22:33:44:55:BB", "AirPods Pro", "11:22:33:44:55:BB")

        val confirmedBtState = CarInterconnectState(
            isCarModeActive = true,
            activeConnectionSource = CarConnectionSource.CONFIRMED_BLUETOOTH,
            carBluetoothLyricEnabled = true,
            currentBluetoothSinks = listOf(bmwSink, airPodsSink)
        )
        val projectionState = confirmedBtState.copy(activeConnectionSource = CarConnectionSource.PROJECTION_HOST)
        val previewState = confirmedBtState.copy(activeConnectionSource = CarConnectionSource.MANUAL_PREVIEW)
        val everydayState = CarInterconnectState(isCarModeActive = false, activeConnectionSource = CarConnectionSource.NONE)

        // 1. 仅真实车载蓝牙路由激活 CAR_BLUETOOTH_AVRCP，投屏与预览严格排除
        assertTrue(
            PlaybackService.shouldEnableCarAvrcpLyric(
                isStandaloneCarFlavor = false,
                isPhoneCarFeatureSupported = true,
                carState = confirmedBtState,
                hasNotificationMediaPermission = true,
                isRoutedToCarBluetooth = true
            )
        )
        assertFalse(
            "媒体输出切到非车机路由时不得推送车载 AVRCP 歌词",
            PlaybackService.shouldEnableCarAvrcpLyric(
                isStandaloneCarFlavor = false,
                isPhoneCarFeatureSupported = true,
                carState = confirmedBtState,
                hasNotificationMediaPermission = true,
                isRoutedToCarBluetooth = false
            )
        )
        assertFalse(
            "PROJECTION_HOST 车联投屏不得误推 AVRCP 歌词",
            PlaybackService.shouldEnableCarAvrcpLyric(
                isStandaloneCarFlavor = false,
                isPhoneCarFeatureSupported = true,
                carState = projectionState,
                hasNotificationMediaPermission = true,
                isRoutedToCarBluetooth = true
            )
        )
        assertFalse(
            "MANUAL_PREVIEW 手动预览不得误推 AVRCP 歌词",
            PlaybackService.shouldEnableCarAvrcpLyric(
                isStandaloneCarFlavor = false,
                isPhoneCarFeatureSupported = true,
                carState = previewState,
                hasNotificationMediaPermission = true,
                isRoutedToCarBluetooth = true
            )
        )

        // 2. 媒体输出路由精确匹配校验：同连 BMW + AirPods 时路由到 AirPods 或手机扬声器返回 false
        assertFalse(
            PlaybackService.isRoutedDeviceMatchingActiveCar(
                routedDeviceType = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER,
                routedProductName = "Speaker",
                routedAddress = "",
                carState = confirmedBtState
            )
        )
        assertFalse(
            PlaybackService.isRoutedDeviceMatchingActiveCar(
                routedDeviceType = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                routedProductName = "AirPods Pro",
                routedAddress = "11:22:33:44:55:BB",
                carState = confirmedBtState
            )
        )
        assertTrue(
            PlaybackService.isRoutedDeviceMatchingActiveCar(
                routedDeviceType = AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                routedProductName = "BMW 530Li",
                routedAddress = "11:22:33:44:55:AA",
                carState = confirmedBtState
            )
        )

        // 3. 实时歌词元数据模式分流（免开关、与媒体通知权限绑定、排除独立车机与投屏宿主）
        assertEquals(
            LiveLyricMetadataMode.NOTIFICATION_CARD,
            PlaybackService.resolveLiveLyricMetadataMode(
                isStandaloneCarFlavor = false,
                isPhoneCarFeatureSupported = true,
                carState = everydayState,
                hasNotificationMediaPermission = true,
                isRoutedToCarBluetooth = false
            )
        )
        assertEquals(
            LiveLyricMetadataMode.NOTIFICATION_CARD,
            PlaybackService.resolveLiveLyricMetadataMode(
                isStandaloneCarFlavor = false,
                isPhoneCarFeatureSupported = false, // tablet
                carState = everydayState,
                hasNotificationMediaPermission = true,
                isRoutedToCarBluetooth = false
            )
        )
        assertEquals(
            LiveLyricMetadataMode.NONE,
            PlaybackService.resolveLiveLyricMetadataMode(
                isStandaloneCarFlavor = false,
                isPhoneCarFeatureSupported = true,
                carState = everydayState,
                hasNotificationMediaPermission = false,
                isRoutedToCarBluetooth = false
            )
        )
        assertEquals(
            LiveLyricMetadataMode.NONE,
            PlaybackService.resolveLiveLyricMetadataMode(
                isStandaloneCarFlavor = true,
                isPhoneCarFeatureSupported = true,
                carState = CarInterconnectState(
                    isCarModeActive = true,
                    activeConnectionSource = CarConnectionSource.STANDALONE_CAR_UNIT,
                    carBluetoothLyricEnabled = false
                ),
                hasNotificationMediaPermission = true,
                isRoutedToCarBluetooth = false
            )
        )
        assertEquals(
            LiveLyricMetadataMode.NONE,
            PlaybackService.resolveLiveLyricMetadataMode(
                isStandaloneCarFlavor = false,
                isPhoneCarFeatureSupported = true,
                carState = projectionState,
                hasNotificationMediaPermission = true,
                isRoutedToCarBluetooth = false
            )
        )
        assertEquals(
            LiveLyricMetadataMode.CAR_BLUETOOTH_AVRCP,
            PlaybackService.resolveLiveLyricMetadataMode(
                isStandaloneCarFlavor = false,
                isPhoneCarFeatureSupported = true,
                carState = confirmedBtState,
                hasNotificationMediaPermission = true,
                isRoutedToCarBluetooth = true
            )
        )
    }

    @Test
    fun `锁屏通知卡片实时歌词元数据双轨与暂停无歌词纯音乐回显及黑屏省电调度验证`() {
        val song = Song(id = "song_qt", title = "晴天", artist = "周杰伦")
        val lyric = LyricData(
            isKrc = true,
            lines = listOf(
                LyricLine(0L, 2_000L, "作词：周杰伦"),
                LyricLine(
                    startTimeMs = 10_000L,
                    durationMs = 3_000L,
                    text = "故事的小黄花",
                    words = listOf(LyricWord(10_000L, 3_000L, "故事的小黄花"))
                ),
                LyricLine(
                    startTimeMs = 20_000L,
                    durationMs = 3_000L,
                    text = "从出生那年就飘着",
                    words = listOf(LyricWord(20_000L, 3_000L, "从出生那年就飘着"))
                )
            )
        )

        // 1. 亮屏播放命中唱词：title & displayTitle = 实时歌词（兼容 ColorOS 16 / Android 16 锁屏卡片优先读 METADATA_KEY_TITLE），
        //    artist & subtitle = "歌名 - 歌手"
        val playingSnap = CarAvrcpLyricFormatter.formatNotificationCardSnapshot(
            song = song,
            lyricData = lyric,
            adjustedPositionMs = 11_000L,
            isPlaying = true
        )
        assertEquals("故事的小黄花", playingSnap.notificationTitle)
        assertEquals("故事的小黄花", playingSnap.avrTitle)
        assertEquals("晴天 - 周杰伦", playingSnap.notificationArtist)
        assertEquals("晴天 - 周杰伦", playingSnap.avrArtist)

        // 2. 暂停或熄屏（isPlaying = false）时平滑回显原歌名与原歌手
        val pausedSnap = CarAvrcpLyricFormatter.formatNotificationCardSnapshot(
            song = song,
            lyricData = lyric,
            adjustedPositionMs = 11_000L,
            isPlaying = false
        )
        assertEquals("晴天", pausedSnap.notificationTitle)
        assertEquals("周杰伦", pausedSnap.notificationArtist)
        assertEquals("晴天", pausedSnap.avrTitle)
        assertEquals("周杰伦", pausedSnap.avrArtist)

        // 3. 前奏制作行、长间奏 (>=5s，不触发车机专属音符呼吸)、无歌词、纯音乐占位行均回显原歌名与原歌手
        val introSnap = CarAvrcpLyricFormatter.formatNotificationCardSnapshot(song, lyric, 1_500L, isPlaying = true)
        assertEquals("晴天", introSnap.avrTitle)
        assertEquals("晴天", introSnap.notificationTitle)
        assertEquals("周杰伦", introSnap.notificationArtist)

        val interludeSnap = CarAvrcpLyricFormatter.formatNotificationCardSnapshot(song, lyric, 15_500L, isPlaying = true)
        assertEquals("非车机通知卡片长间奏必须回显原歌名而非车机专属呼吸音符", "晴天", interludeSnap.avrTitle)
        assertEquals("晴天", interludeSnap.notificationTitle)
        assertEquals("周杰伦", interludeSnap.notificationArtist)

        val noLyricSnap = CarAvrcpLyricFormatter.formatNotificationCardSnapshot(song, LyricData.Empty, 11_000L, isPlaying = true)
        assertEquals("晴天", noLyricSnap.notificationTitle)
        assertEquals("周杰伦", noLyricSnap.notificationArtist)

        val instrumentalLyric = LyricData(lines = listOf(LyricLine(0L, 0L, "此歌曲为没有填词的纯音乐，请您欣赏")))
        val instrumentalSnap = CarAvrcpLyricFormatter.formatNotificationCardSnapshot(song, instrumentalLyric, 5_000L, isPlaying = true)
        assertEquals("晴天", instrumentalSnap.notificationTitle)
        assertEquals("周杰伦", instrumentalSnap.notificationArtist)

        // 4. CarLyricForwardingPlayer 即使 title/artist 不变、仅 displayTitle 换行也必须向监听方推送更新
        val baseMeta = MediaMetadata.Builder().setTitle("晴天").setArtist("周杰伦").build()
        val fakePlayer = Proxy.newProxyInstance(
            Player::class.java.classLoader,
            arrayOf(Player::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "getMediaMetadata" -> baseMeta
                "getAvailableCommands" -> Player.Commands.EMPTY
                else -> when (method.returnType) {
                    Boolean::class.javaPrimitiveType -> false
                    Int::class.javaPrimitiveType -> 0
                    Long::class.javaPrimitiveType -> 0L
                    Float::class.javaPrimitiveType -> 0f
                    else -> null
                }
            }
        } as Player

        var curPosMs = 11_000L
        var playingFlag = true
        var nowElapsedMs = 1_000L
        val forwarding = CarLyricForwardingPlayer(
            exoPlayer = fakePlayer,
            isCarBluetoothLyricActiveProvider = { true },
            buildAvrcpSnapshotProvider = {
                CarAvrcpLyricFormatter.formatNotificationCardSnapshot(song, lyric, curPosMs, playingFlag)
            },
            onEmptyPlayFallback = { false },
            onSkipPrevious = { false },
            onSkipNext = { false },
            nowElapsedRealtimeProvider = { nowElapsedMs }
        )

        val pushedDisplayTitles = mutableListOf<String>()
        val pushedTitles = mutableListOf<String>()
        val pushedArtists = mutableListOf<String>()
        forwarding.addListener(object : Player.Listener {
            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                pushedDisplayTitles.add(mediaMetadata.displayTitle?.toString().orEmpty())
                pushedTitles.add(mediaMetadata.title?.toString().orEmpty())
                pushedArtists.add(mediaMetadata.artist?.toString().orEmpty())
            }
        })

        // 第一句歌词推送
        assertEquals(0L, forwarding.pushAvrcpMetadataIfChanged(force = false))
        // 切到第二句歌词（title 与 displayTitle 同步更新为 "从出生那年就飘着"）
        curPosMs = 21_000L
        nowElapsedMs = 2_000L
        assertEquals(0L, forwarding.pushAvrcpMetadataIfChanged(force = false))
        // 暂停/熄屏回显原歌名与原歌手
        playingFlag = false
        nowElapsedMs = 3_000L
        assertEquals(0L, forwarding.pushAvrcpMetadataIfChanged(force = false))

        assertEquals(listOf("故事的小黄花", "从出生那年就飘着", "晴天"), pushedDisplayTitles)
        assertEquals(listOf("故事的小黄花", "从出生那年就飘着", "晴天"), pushedTitles)
        assertEquals(listOf("晴天 - 周杰伦", "晴天 - 周杰伦", "周杰伦"), pushedArtists)

        // 5. 锁屏亮屏即时响应 + 黑屏零耗电调度判定
        assertTrue(PlaybackService.shouldRunLiveLyricTicker(true, LiveLyricMetadataMode.NOTIFICATION_CARD, isScreenInteractive = true))
        assertFalse("黑屏且非车载蓝牙激活时必须立即暂停 ticker 零唤醒省电", PlaybackService.shouldRunLiveLyricTicker(true, LiveLyricMetadataMode.NOTIFICATION_CARD, isScreenInteractive = false))
        assertTrue("车载蓝牙模式即使手机黑屏也需持续向中控推送歌词", PlaybackService.shouldRunLiveLyricTicker(true, LiveLyricMetadataMode.CAR_BLUETOOTH_AVRCP, isScreenInteractive = false))
        assertFalse(PlaybackService.shouldRunLiveLyricTicker(false, LiveLyricMetadataMode.NOTIFICATION_CARD, isScreenInteractive = true))
    }

    @Test
    fun `PlaybackService去主线程锁阻塞与车机设置零弹窗及大白话静态回归校验`() {
        var root = File(System.getProperty("user.dir") ?: ".").canonicalFile
        repeat(4) {
            if (!File(root, "app/src/main").exists()) {
                root = root.parentFile ?: root
            }
        }
        val carManagerCode = File(root, "app/src/main/java/com/concept/music/service/CarSessionManager.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse(
            "CarSessionManager 必须彻底移除 BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE 车机判定",
            carManagerCode.contains("BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE")
        )

        val playbackCode = File(root, "app/src/main/java/com/concept/music/service/PlaybackService.kt").readModuleSourceText(Charsets.UTF_8)
        assertTrue("PlaybackService 应通过后台 IO 协程协调初始化避免主线程锁阻塞", playbackCode.contains("serviceIoScope.launch"))
        assertTrue("PlaybackService 应监听 ACTION_SCREEN_ON 点亮锁屏瞬间补推歌词", playbackCode.contains("ACTION_SCREEN_ON"))
        assertFalse("PlaybackService 应解除旧版 stableNotificationProvider 强制覆写通知标题的拦截", playbackCode.contains("stableNotificationProvider"))

        val overlaysCode = File(root, "app/src/main/java/com/concept/music/ui/components/CarModeOverlays.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("CarModeOverlays 不再展示旧版未知蓝牙弹窗询问文案", overlaysCode.contains("检测到车载蓝牙"))
        assertFalse("CarModeOverlays 不应残留 64-bit / 1.85kHz 极客术语", overlaysCode.contains("64-bit") || overlaysCode.contains("1.85kHz"))

        val settingsCode = File(root, "app/src/main/java/com/concept/music/ui/settings/SettingsCarInterconnectScreen.kt").readModuleSourceText(Charsets.UTF_8)
        assertFalse("SettingsCarInterconnectScreen 不应残留 64-bit 术语", settingsCode.contains("64-bit"))
        assertFalse("SettingsCarInterconnectScreen 不应残留 AVRCP 术语", settingsCode.contains("AVRCP"))
        assertFalse("SettingsCarInterconnectScreen 不应残留 1.85kHz 术语", settingsCode.contains("1.85kHz"))
        assertTrue("设置页应提供一键标记为车机入口", settingsCode.contains("标记为车机"))
        assertTrue("设置页应提供一键改回普通外设入口", settingsCode.contains("改回普通外设"))
    }
}
