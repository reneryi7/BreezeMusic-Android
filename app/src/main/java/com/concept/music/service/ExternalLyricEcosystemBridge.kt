package com.concept.music.service

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ExternalLyricEcosystemState(
    val notificationLiveLyricEnabled: Boolean = true
)

/**
 * 锁屏 / 流体云实时歌词偏好状态中心：
 * 允许连接蓝牙手表/耳机且希望保持原歌名的用户一键开关 `MediaMetadata.title` 实时歌词覆写。
 */
object ExternalLyricEcosystemBridge {

    private const val PREFS_NAME = "concept_lyric_ecosystem_prefs"
    private const val KEY_NOTIF_LIVE_LYRIC = "notification_live_lyric_enabled"
    private const val LEGACY_KEY_FLYME_TICKER = "flyme_status_bar_lyric_enabled"
    private const val LEGACY_KEY_SUPER_LYRIC = "super_lyric_enabled"

    @Volatile
    private var initialized = false
    private var prefs: SharedPreferences? = null

    private val _state = MutableStateFlow(ExternalLyricEcosystemState())
    val state: StateFlow<ExternalLyricEcosystemState> = _state.asStateFlow()

    val isNotificationLiveLyricEnabled: Boolean
        get() = _state.value.notificationLiveLyricEnabled

    fun init(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val appCtx = context.applicationContext
            val sp = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = sp
            if (sp.contains(LEGACY_KEY_FLYME_TICKER) || sp.contains(LEGACY_KEY_SUPER_LYRIC)) {
                sp.edit()
                    .remove(LEGACY_KEY_FLYME_TICKER)
                    .remove(LEGACY_KEY_SUPER_LYRIC)
                    .apply()
            }
            val notifEnabled = sp.getBoolean(KEY_NOTIF_LIVE_LYRIC, true)
            _state.value = ExternalLyricEcosystemState(
                notificationLiveLyricEnabled = notifEnabled
            )
            initialized = true
        }
    }

    fun setNotificationLiveLyricEnabled(context: Context, enabled: Boolean) {
        init(context)
        prefs?.edit()?.putBoolean(KEY_NOTIF_LIVE_LYRIC, enabled)?.apply()
        _state.value = ExternalLyricEcosystemState(notificationLiveLyricEnabled = enabled)
        PlaybackService.notifyLiveLyricSettingChanged()
    }
}
