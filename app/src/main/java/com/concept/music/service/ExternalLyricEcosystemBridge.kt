package com.concept.music.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import com.concept.music.BuildConfig
import com.concept.music.R
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.Song
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

data class ExternalLyricEcosystemState(
    val notificationLiveLyricEnabled: Boolean = true,
    val flymeStatusBarLyricEnabled: Boolean = false,
    val superLyricEnabled: Boolean = true,
    val isFlymeRom: Boolean = false,
    val isSuperLyricSdkAvailable: Boolean = false
)

/**
 * 跨厂商状态栏 / 灵动岛 / 开源实况歌词生态统一桥接中心：
 * 1. **锁屏 / 流体云实时歌词独立开关**（`notificationLiveLyricEnabled`，默认开启）：
 *    允许连接普通蓝牙手表/耳机且希望保持原歌名的用户一键关闭 `MediaMetadata.title` 歌词覆写；
 * 2. **魅族 Flyme 状态栏歌词**（零白名单、零依赖行业事实标准）：
 *    仅在 Flyme 机型自动默认开启或用户主动开启后发送 `FLAG_ALWAYS_SHOW_TICKER (0x01000000)` +
 *    `FLAG_ONLY_UPDATE_TICKER (0x02000000)`，暂停/停播/关闭时立即取消通知，避免干扰非 Flyme 无障碍播报；
 * 3. **SuperLyric API 逐字歌词发布适配**（GPL-3.0 协议兼容）：
 *    面向 `com.github.HChenX:SuperLyricApi` 的反射安全适配器（因项目当前工具链为 Kotlin 1.9.24 + minSdk 26，
 *    保持零破坏性接入；检测到运行环境存在 `com.hchenx.superlyric.api.SuperLyric` 时自动以全量 KRC 逐字文档
 *    `publish(doc)` 推送，未安装时零开销静默跳过），并同步提供 `SuperLyric` 兼容的文档快照模型供扩展与单测验证。
 */
object ExternalLyricEcosystemBridge {

    private const val PREFS_NAME = "concept_lyric_ecosystem_prefs"
    private const val KEY_NOTIF_LIVE_LYRIC = "notification_live_lyric_enabled"
    private const val KEY_FLYME_TICKER = "flyme_status_bar_lyric_enabled"
    private const val KEY_SUPER_LYRIC = "super_lyric_enabled"

    internal const val FLAG_ALWAYS_SHOW_TICKER = 0x01000000
    internal const val FLAG_ONLY_UPDATE_TICKER = 0x02000000
    private const val FLYME_CHANNEL_ID = "breeze_flyme_status_lyric_channel"
    private const val FLYME_NOTIFICATION_ID = 1009

    @Volatile
    private var initialized = false
    private var prefs: SharedPreferences? = null
    @Volatile
    private var flymeChannelCreated = false
    @Volatile
    private var lastFlymeTickerText: String = ""
    @Volatile
    private var lastSuperLyricTrackKey: String = ""

    private val _state = MutableStateFlow(ExternalLyricEcosystemState())
    val state: StateFlow<ExternalLyricEcosystemState> = _state.asStateFlow()

    val isNotificationLiveLyricEnabled: Boolean
        get() = _state.value.notificationLiveLyricEnabled

    val isFlymeStatusBarLyricEnabled: Boolean
        get() = _state.value.flymeStatusBarLyricEnabled

    val isSuperLyricEnabled: Boolean
        get() = _state.value.superLyricEnabled

    fun isMeizuOrFlymeRom(
        manufacturer: String = Build.MANUFACTURER.orEmpty(),
        brand: String = Build.BRAND.orEmpty(),
        display: String = Build.DISPLAY.orEmpty()
    ): Boolean {
        val m = manufacturer.lowercase(Locale.US)
        val b = brand.lowercase(Locale.US)
        val d = display.lowercase(Locale.US)
        return m.contains("meizu") || b.contains("meizu") || d.contains("flyme")
    }

    private fun detectSuperLyricApiPresent(): Boolean {
        return runCatching {
            Class.forName("com.hchenx.superlyric.api.SuperLyric")
            true
        }.getOrDefault(false)
    }

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val appCtx = context.applicationContext
            val sp = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = sp
            val flyme = isMeizuOrFlymeRom()
            val notifEnabled = sp.getBoolean(KEY_NOTIF_LIVE_LYRIC, true)
            val flymeEnabled = sp.getBoolean(KEY_FLYME_TICKER, flyme && !BuildConfig.IS_CAR_FLAVOR)
            val superEnabled = sp.getBoolean(KEY_SUPER_LYRIC, !BuildConfig.IS_CAR_FLAVOR)
            _state.value = ExternalLyricEcosystemState(
                notificationLiveLyricEnabled = notifEnabled,
                flymeStatusBarLyricEnabled = flymeEnabled && !BuildConfig.IS_CAR_FLAVOR,
                superLyricEnabled = superEnabled && !BuildConfig.IS_CAR_FLAVOR,
                isFlymeRom = flyme,
                isSuperLyricSdkAvailable = detectSuperLyricApiPresent()
            )
            initialized = true
        }
    }

    fun setNotificationLiveLyricEnabled(context: Context, enabled: Boolean) {
        init(context)
        prefs?.edit()?.putBoolean(KEY_NOTIF_LIVE_LYRIC, enabled)?.apply()
        _state.value = _state.value.copy(notificationLiveLyricEnabled = enabled)
        PlaybackService.notifyLiveLyricSettingChanged()
    }

    fun setFlymeStatusBarLyricEnabled(context: Context, enabled: Boolean) {
        init(context)
        val effective = enabled && !BuildConfig.IS_CAR_FLAVOR
        prefs?.edit()?.putBoolean(KEY_FLYME_TICKER, effective)?.apply()
        _state.value = _state.value.copy(flymeStatusBarLyricEnabled = effective)
        if (!effective) {
            clearFlymeTickerLyric(context)
        } else {
            PlaybackService.notifyLiveLyricSettingChanged()
        }
    }

    fun setSuperLyricEnabled(context: Context, enabled: Boolean) {
        init(context)
        val effective = enabled && !BuildConfig.IS_CAR_FLAVOR
        prefs?.edit()?.putBoolean(KEY_SUPER_LYRIC, effective)?.apply()
        _state.value = _state.value.copy(superLyricEnabled = effective)
        if (!effective) {
            clearSuperLyric()
        } else {
            PlaybackService.notifyLiveLyricSettingChanged()
        }
    }

    /** 构建符合魅族 Flyme 状态栏歌词规范的 Notification 对象 */
    internal fun buildFlymeTickerNotification(
        context: Context,
        lyricText: String,
        songTitle: String
    ): Notification {
        val extras = Bundle().apply {
            putInt("ticker_icon", R.drawable.ic_notif_breeze_small)
            putBoolean("ticker_icon_switch", true)
        }
        val n = NotificationCompat.Builder(context, FLYME_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_breeze_small)
            .setContentTitle(songTitle.ifBlank { "微风音乐" })
            .setContentText(lyricText)
            .setTicker(lyricText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addExtras(extras)
            .build()
        n.flags = n.flags or FLAG_ALWAYS_SHOW_TICKER or FLAG_ONLY_UPDATE_TICKER
        return n
    }

    fun publishFlymeTickerLyric(
        context: Context,
        lyricText: String,
        songTitle: String,
        isPlaying: Boolean
    ) {
        if (BuildConfig.IS_CAR_FLAVOR) return
        init(context)
        if (!_state.value.flymeStatusBarLyricEnabled) return
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.NOTIFICATION_MEDIA)) {
            clearFlymeTickerLyric(context)
            return
        }
        val clean = lyricText.trim()
        if (!isPlaying || clean.isBlank()) {
            clearFlymeTickerLyric(context)
            return
        }
        if (clean == lastFlymeTickerText) return
        lastFlymeTickerText = clean

        runCatching {
            val nm = context.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !flymeChannelCreated) {
                val ch = NotificationChannel(
                    FLYME_CHANNEL_ID,
                    "状态栏实时歌词（Flyme）",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "仅在开启魅族 Flyme 状态栏歌词时输出静默歌词滚动"
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                }
                nm.createNotificationChannel(ch)
                flymeChannelCreated = true
            }
            nm.notify(FLYME_NOTIFICATION_ID, buildFlymeTickerNotification(context.applicationContext, clean, songTitle))
        }
    }

    fun clearFlymeTickerLyric(context: Context) {
        if (lastFlymeTickerText.isEmpty()) return
        lastFlymeTickerText = ""
        runCatching {
            val nm = context.applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(FLYME_NOTIFICATION_ID)
        }
    }

    /** 结构化全量逐字歌词文档快照（字段与 `HChenX/SuperLyricApi` `Lyric / Line / Word` 模型 1:1 对齐） */
    data class SuperLyricWordPayload(val text: String, val startMs: Long, val endMs: Long)
    data class SuperLyricLinePayload(
        val text: String,
        val startMs: Long,
        val endMs: Long,
        val words: List<SuperLyricWordPayload>,
        val translation: String?,
        val phonetic: String?
    )
    data class SuperLyricDocPayload(
        val lyricId: String,
        val title: String,
        val artist: String,
        val album: String,
        val durationMs: Long,
        val lines: List<SuperLyricLinePayload>
    )

    internal fun buildSuperLyricDocPayload(
        song: Song,
        lyricData: LyricData,
        durationMs: Long
    ): SuperLyricDocPayload {
        val lines = lyricData.lines.mapIndexed { idx, line ->
            val nextStart = lyricData.lines.getOrNull(idx + 1)?.startTimeMs ?: durationMs.coerceAtLeast(line.startTimeMs)
            val endMs = line.effectiveEndTimeMs.takeIf { it > line.startTimeMs } ?: nextStart.coerceAtLeast(line.startTimeMs)
            val wordPayloads = line.words.map { w ->
                val ws = w.startTimeMs.coerceAtLeast(0L)
                val we = ws + w.durationMs.coerceAtLeast(0L)
                SuperLyricWordPayload(w.text, ws, we)
            }
            SuperLyricLinePayload(
                text = line.text,
                startMs = line.startTimeMs.coerceAtLeast(0L),
                endMs = endMs,
                words = wordPayloads,
                translation = line.translation?.takeIf { it.isNotBlank() },
                phonetic = line.phonetic?.takeIf { it.isNotBlank() }
            )
        }
        return SuperLyricDocPayload(
            lyricId = song.hash.ifBlank { song.id },
            title = song.title,
            artist = song.artist,
            album = song.album,
            durationMs = durationMs.coerceAtLeast(song.durationMs),
            lines = lines
        )
    }

    /**
     * 向 `SuperLyricApi`（若运行期存在）发布完整 KRC 逐字歌词文档（每曲仅发布一次，零逐帧 IPC）。
     */
    fun publishSuperLyricTrack(
        context: Context,
        song: Song?,
        lyricData: LyricData,
        durationMs: Long
    ) {
        if (BuildConfig.IS_CAR_FLAVOR) return
        init(context)
        val st = _state.value
        if (!st.superLyricEnabled || song == null || lyricData.lines.isEmpty()) {
            if (song == null) clearSuperLyric()
            return
        }
        val trackKey = "${song.id}|${song.hash}|${lyricData.lines.size}|${lyricData.isKrc}"
        if (trackKey == lastSuperLyricTrackKey) return
        lastSuperLyricTrackKey = trackKey

        if (!st.isSuperLyricSdkAvailable) return
        val payload = buildSuperLyricDocPayload(song, lyricData, durationMs)
        runCatching {
            val wordCls = Class.forName("com.hchenx.superlyric.api.model.Word")
            val lineCls = Class.forName("com.hchenx.superlyric.api.model.Line")
            val lyricCls = Class.forName("com.hchenx.superlyric.api.model.Lyric")
            val superCls = Class.forName("com.hchenx.superlyric.api.SuperLyric")

            val wordCtor = wordCls.getConstructor(String::class.java, Long::class.javaPrimitiveType, Long::class.javaPrimitiveType)
            val lineCtor = lineCls.getConstructor(
                String::class.java,
                Long::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
                List::class.java,
                String::class.java,
                String::class.java
            )
            val lyricCtor = lyricCls.getConstructor(
                String::class.java,
                String::class.java,
                String::class.java,
                String::class.java,
                Long::class.javaPrimitiveType,
                List::class.java
            )
            val mappedLines = payload.lines.map { lp ->
                val mappedWords = lp.words.map { wp -> wordCtor.newInstance(wp.text, wp.startMs, wp.endMs) }
                lineCtor.newInstance(lp.text, lp.startMs, lp.endMs, mappedWords, lp.translation, lp.phonetic)
            }
            val doc = lyricCtor.newInstance(
                payload.lyricId,
                payload.title,
                payload.artist,
                payload.album,
                payload.durationMs,
                mappedLines
            )
            val instance = superCls.getField("INSTANCE").get(null)
            val publisher = superCls.getMethod("publisher").invoke(instance)
            publisher?.javaClass?.getMethod("publish", lyricCls)?.invoke(publisher, doc)
        }
    }

    fun clearSuperLyric() {
        if (lastSuperLyricTrackKey.isEmpty()) return
        lastSuperLyricTrackKey = ""
        if (!_state.value.isSuperLyricSdkAvailable) return
        runCatching {
            val superCls = Class.forName("com.hchenx.superlyric.api.SuperLyric")
            val instance = superCls.getField("INSTANCE").get(null)
            val publisher = superCls.getMethod("publisher").invoke(instance)
            publisher?.javaClass?.getMethod("clear")?.invoke(publisher)
        }
    }
}
