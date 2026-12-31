package com.concept.music

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import com.concept.music.service.SystemLyricBridge
import com.concept.music.ui.navigation.MainAppScaffold
import com.concept.music.ui.theme.ConceptMusicTheme
import com.concept.music.ui.viewmodel.HomeViewModel
import com.concept.music.ui.viewmodel.LibraryViewModel
import com.concept.music.ui.viewmodel.MusicPlayerViewModel
import com.concept.music.ui.viewmodel.SearchViewModel
import java.util.concurrent.atomic.AtomicLong

internal data class IncomingSharedTextEvent(
    val text: String,
    val eventId: Long = System.nanoTime()
)

/**
 * 车机语音点歌事件载体（保留 `first` / `second` 字段名与 `Pair<String, Bundle?>` 100% 源码兼容，
 * 同时通过单调递增 `eventId` 杜绝相同语音词二次触发被 `StateFlow` 吞掉）。
 */
internal data class IncomingVoiceSearchEvent(
    val first: String,
    val second: Bundle?,
    val eventId: Long = System.nanoTime()
) {
    val query: String get() = first
    val extras: Bundle? get() = second
}

class MainActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.concept.music.util.AppLanguageManager.wrapActivityBaseContext(newBase))
    }

    companion object {
        const val ACTION_OPEN_AUDIO_RECOGNIZE = "com.concept.music.action.AUDIO_RECOGNIZE"
        private val intentEventIdSeq = AtomicLong(0L)

        internal fun nextIntentEventId(): Long {
            val now = System.nanoTime()
            return intentEventIdSeq.updateAndGet { prev -> if (now > prev) now else prev + 1L }
        }

        internal val incomingSharedTextFlow = kotlinx.coroutines.flow.MutableStateFlow<IncomingSharedTextEvent?>(null)
        internal val openNowPlayingRequestFlow = kotlinx.coroutines.flow.MutableStateFlow(0L)
        internal val openWidgetStudioRequestFlow = kotlinx.coroutines.flow.MutableStateFlow<Pair<Long, String?>?>(null)
        internal val openAudioRecognizeRequestFlow = kotlinx.coroutines.flow.MutableStateFlow(0L)
        internal val incomingVoiceSearchFlow = kotlinx.coroutines.flow.MutableStateFlow<IncomingVoiceSearchEvent?>(null)

        private val activeActivityRefs = java.util.concurrent.CopyOnWriteArrayList<java.lang.ref.WeakReference<MainActivity>>()

        internal fun finishAndRemoveAllTasksForExit() {
            val snapshot = activeActivityRefs.toList()
            for (ref in snapshot) {
                val act = ref.get()
                if (act == null || act.isDestroyed) {
                    activeActivityRefs.remove(ref)
                    continue
                }
                act.runOnUiThread {
                    if (!act.isFinishing && !act.isDestroyed) {
                        runCatching { act.finishAndRemoveTask() }
                            .onFailure { runCatching { act.finishAffinity() } }
                    }
                }
            }
        }
    }

    private fun handleIncomingAudioRecognizeIntent(intent: android.content.Intent?) {
        if (intent == null || BuildConfig.IS_CAR_FLAVOR) return
        if (intent.action == ACTION_OPEN_AUDIO_RECOGNIZE) {
            openAudioRecognizeRequestFlow.value = nextIntentEventId()
            runCatching { intent.action = android.content.Intent.ACTION_MAIN }
        }
    }

    private fun handleIncomingVoiceSearchIntent(intent: android.content.Intent?) {
        if (intent == null) return
        if (intent.action != android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) return
        val rawQuery = runCatching {
            intent.getStringExtra(android.app.SearchManager.QUERY)
        }.getOrNull().orEmpty().trim()
        val extrasCopy = runCatching { intent.extras?.let { Bundle(it) } }.getOrNull()
        incomingVoiceSearchFlow.value = IncomingVoiceSearchEvent(
            first = rawQuery,
            second = extrasCopy,
            eventId = nextIntentEventId()
        )
        runCatching {
            intent.action = android.content.Intent.ACTION_MAIN
            intent.removeExtra(android.app.SearchManager.QUERY)
            intent.removeExtra(android.provider.MediaStore.EXTRA_MEDIA_FOCUS)
            intent.removeExtra(android.provider.MediaStore.EXTRA_MEDIA_TITLE)
            intent.removeExtra(android.provider.MediaStore.EXTRA_MEDIA_ARTIST)
            intent.removeExtra(android.provider.MediaStore.EXTRA_MEDIA_ALBUM)
        }
    }

    private fun handleIncomingWidgetIntent(intent: android.content.Intent?) {
        if (intent == null) return
        val wantsNowPlaying = runCatching {
            intent.getBooleanExtra(com.concept.music.service.ConceptMusicWidgetUpdater.EXTRA_OPEN_NOW_PLAYING, false)
        }.getOrDefault(false)
        if (wantsNowPlaying && com.concept.music.util.SecurityGuards.verifyInternalIntent(this, intent)) {
            openNowPlayingRequestFlow.value = nextIntentEventId()
            runCatching {
                intent.removeExtra(com.concept.music.service.ConceptMusicWidgetUpdater.EXTRA_OPEN_NOW_PLAYING)
            }
        }
        val wantsWidgetStudio = runCatching {
            intent.getBooleanExtra(com.concept.music.widget.BreezeWidgetActions.EXTRA_OPEN_WIDGET_STUDIO, false)
        }.getOrDefault(false)
        if (wantsWidgetStudio && !BuildConfig.IS_CAR_FLAVOR &&
            com.concept.music.util.SecurityGuards.verifyInternalIntent(this, intent)
        ) {
            val sizeName = runCatching {
                intent.getStringExtra(com.concept.music.widget.BreezeWidgetActions.EXTRA_WIDGET_STUDIO_SIZE_CLASS)
            }.getOrNull()
            openWidgetStudioRequestFlow.value = nextIntentEventId() to sizeName
            runCatching {
                intent.removeExtra(com.concept.music.widget.BreezeWidgetActions.EXTRA_OPEN_WIDGET_STUDIO)
                intent.removeExtra(com.concept.music.widget.BreezeWidgetActions.EXTRA_WIDGET_STUDIO_SIZE_CLASS)
            }
        }
    }

    private fun handleIncomingShareIntent(intent: android.content.Intent?) {
        if (intent == null) return
        val action = intent.action
        if (action != android.content.Intent.ACTION_SEND && action != android.content.Intent.ACTION_VIEW) return
        val textCandidate = runCatching {
            when (action) {
                android.content.Intent.ACTION_SEND -> intent.getStringExtra(android.content.Intent.EXTRA_TEXT)
                android.content.Intent.ACTION_VIEW -> intent.dataString
                else -> null
            }
        }.getOrNull()
            ?.trim()
            ?.take(com.concept.music.util.SecurityGuards.MAX_CLIPBOARD_TEXT_CHARS)
        if (!textCandidate.isNullOrBlank() &&
            com.concept.music.data.share.KugouShareLinkParser.containsKugouShareSignal(textCandidate)
        ) {
            incomingSharedTextFlow.value = IncomingSharedTextEvent(
                text = textCandidate,
                eventId = nextIntentEventId()
            )
            runCatching {
                intent.action = android.content.Intent.ACTION_MAIN
                intent.removeExtra(android.content.Intent.EXTRA_TEXT)
                if (action == android.content.Intent.ACTION_VIEW) {
                    intent.data = null
                }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingWidgetIntent(intent)
        handleIncomingVoiceSearchIntent(intent)
        if (!BuildConfig.IS_CAR_FLAVOR) {
            handleIncomingShareIntent(intent)
            handleIncomingAudioRecognizeIntent(intent)
        }
    }

    private val refreshRateHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    private var usbHardwareVolumeToast: android.widget.Toast? = null
    private var lastUsbVolumeToastAtMs: Long = 0L
    private var isPointerDownForRefresh: Boolean = false
    private var hasInteractionBoostForRefresh: Boolean = false
    private var isPowerSaveModeCached: Boolean = false
    private var lastAppliedHighRefreshVote: Boolean? = null
    private var lastAppliedComposeViewVoteRate: Float = Float.NEGATIVE_INFINITY
    private var cachedBestModeId: Int = 0
    private var cachedBestRefreshRateHz: Float = 0f
    private var cachedSupportsHighRefresh: Boolean = false
    private var powerSaveReceiverRegistered: Boolean = false
    private val deferredWindowBoostRunnable = Runnable {
        applyDynamicRefreshRateVote()
    }
    private val idleRefreshReleaseRunnable = Runnable {
        hasInteractionBoostForRefresh = false
        applyDynamicRefreshRateVote()
        // 当 12s 无交互且无连续高刷动效租约（如首页静置仅迷你条 30fps 旋转）时，同步释放 AndroidComposeView
        // 的显式 120f 投票为 Float.NaN (CATEGORY_DEFAULT)，避免 30fps 重绘反复续命 ViewRootImpl 100ms 计时器锁死 120Hz 耗电；
        // 一旦手指 ACTION_DOWN 或进入全屏播放页即零布局开销异步秒恢复 120f。
        if (!com.concept.music.ui.theme.DisplayRefreshRateVoting.shouldVoteHighRefreshRate(
                isPointerDown = isPointerDownForRefresh,
                hasInteractionBoost = false,
                continuousMotionLeases = com.concept.music.ui.theme.DisplayRefreshRateVoting.currentLeaseCount(),
                isPowerSaveMode = isPowerSaveModeCached
            )
        ) {
            syncComposeViewFrameRateVote(isForeground = false)
        }
    }
    private val powerSaveModeReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: android.content.Intent?) {
            refreshPowerSaveModeCache()
            applyDynamicRefreshRateVote()
            syncComposeViewFrameRateVote(isForeground = lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))
        }
    }

    private fun refreshPowerSaveModeCache() {
        isPowerSaveModeCached = runCatching {
            val pm = getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager
            pm?.isPowerSaveMode ?: false
        }.getOrDefault(false)
    }

    private fun refreshDisplayModeCache() {
        runCatching {
            val currentDisplay = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                display
            } else {
                @Suppress("DEPRECATION")
                windowManager.defaultDisplay
            } ?: return
            val modes = currentDisplay.supportedModes
            val currentMode = currentDisplay.mode
            val bestMode = modes
                .filter { it.physicalWidth == currentMode.physicalWidth && it.physicalHeight == currentMode.physicalHeight }
                .maxByOrNull { it.refreshRate }
                ?: modes.maxByOrNull { it.refreshRate }
                ?: return
            cachedBestModeId = bestMode.modeId
            cachedBestRefreshRateHz = bestMode.refreshRate
            cachedSupportsHighRefresh = !(modes.size <= 1 && bestMode.refreshRate <= 65f)
            com.concept.music.ui.theme.DisplayRefreshRateVoting.updatePeakRefreshRateHz(bestMode.refreshRate)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        com.concept.music.util.AppLanguageManager.syncFromSystemOrPrefs(this)
        // 读取 App 内部独立主题设置（车机包默认跟随车灯日夜，手机/平板默认幽邃微蓝）
        val isAppDark = com.concept.music.ui.theme.ThemeManager.isDarkTheme(this)
        val activeThemeMode = com.concept.music.ui.theme.ThemeManager.themeMode.value
        setTheme(if (isAppDark) R.style.Theme_ConceptMusic_Dark else R.style.Theme_ConceptMusic_Light)

        // 针对 ColorOS / HyperOS / OriginOS / OneUI 及原生 Android 12+：
        // 在 MainActivity 单次持久化 SplashScreen 主题并跳过 syncSystemSplashAndNightMode 的重复 IPC
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            runCatching {
                splashScreen.setSplashScreenTheme(
                    com.concept.music.ui.theme.ThemeManager.resolveSplashThemeResId(activeThemeMode)
                )
                val targetSplashBgColor = getColor(
                    if (isAppDark) R.color.concept_window_bg_dark else R.color.concept_window_bg_light
                )
                splashScreen.setOnExitAnimationListener { splashScreenView ->
                    runCatching { splashScreenView.setBackgroundColor(targetSplashBgColor) }
                    runCatching { splashScreenView.iconView?.alpha = 0f }
                    runCatching { splashScreenView.remove() }
                }
            }
        }
        com.concept.music.ui.theme.ThemeManager.syncSystemSplashAndNightMode(
            context = this,
            mode = activeThemeMode,
            skipSplashThemePersist = true
        )
        super.onCreate(savedInstanceState)
        activeActivityRefs.removeAll { it.get() == null || it.get() === this }
        activeActivityRefs.add(java.lang.ref.WeakReference(this))
        handleIncomingWidgetIntent(intent)
        handleIncomingVoiceSearchIntent(intent)
        if (!BuildConfig.IS_CAR_FLAVOR) {
            handleIncomingShareIntent(intent)
            handleIncomingAudioRecognizeIntent(intent)
        }
        // 严格区分手机版 (phone)、平板版 (tablet) 与车机独立版 (car)：
        // - 平板版与车机独立版：放开全方向自由旋转与分屏多窗口自适应（兼容比亚迪 DiLink 旋转屏与高德/百度 1/3 分屏）
        // - 手机版：主界面及常规页面严格锁定竖屏，仅在播放页进入横屏时切换
        if (!BuildConfig.IS_TABLET_FLAVOR && !BuildConfig.IS_CAR_FLAVOR) {
            runCatching { requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        } else {
            runCatching { requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
        }
        refreshPowerSaveModeCache()
        refreshDisplayModeCache()
        boostHighRefreshForInteraction(com.concept.music.ui.theme.DisplayRefreshRateVoting.INTERACTION_HOLD_MS)
        if (isAppDark) {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
                navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
            )
        } else {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
                navigationBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
            )
        }

        setContent {
            ConceptMusicTheme {
                // 通过 Gradle Flavor SourceSet 路由：phone/tablet 挂载 MainContent()，car 挂载 CarCockpitRoot()
                AppRootEntry()
            }
        }
    }

    override fun onMultiWindowModeChanged(
        isInMultiWindowMode: Boolean,
        newConfig: android.content.res.Configuration
    ) {
        super.onMultiWindowModeChanged(isInMultiWindowMode, newConfig)
        com.concept.music.widget.BreezeWidgetManager.setAppFullscreenForeground(
            applicationContext,
            !isInMultiWindowMode && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
        )
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        com.concept.music.util.AppLanguageManager.syncFromSystemOrPrefs(this)
        refreshDisplayModeCache()
        com.concept.music.widget.BreezeWidgetManager.onAppThemeChanged(this)
        if (BuildConfig.IS_CAR_FLAVOR) {
            val isDarkNow = com.concept.music.ui.theme.ThemeManager.isDarkTheme(this)
            if (isDarkNow) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
                    navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                )
            } else {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
                    navigationBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        refreshPowerSaveModeCache()
        if (!powerSaveReceiverRegistered) {
            runCatching {
                androidx.core.content.ContextCompat.registerReceiver(
                    this,
                    powerSaveModeReceiver,
                    android.content.IntentFilter(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                    androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
                )
                powerSaveReceiverRegistered = true
            }
        }
        com.concept.music.ui.theme.DisplayRefreshRateVoting.onMotionLeaseEdgeChanged = { hasActive ->
            refreshRateHandler.post {
                if (!hasActive) {
                    // 动效刚刚停止（如暂停播放）后短暂延续 450ms 以覆盖收敛弹簧尾帧，再放行 LTPO 降频
                    boostHighRefreshForInteraction(450L)
                } else {
                    syncComposeViewFrameRateVote(isForeground = true)
                    applyDynamicRefreshRateVote()
                }
            }
        }
        com.concept.music.ui.theme.DisplayRefreshRateVoting.onTransientMotionPulse = { holdMs ->
            refreshRateHandler.post { boostHighRefreshForInteraction(holdMs) }
        }
    }

    override fun onResume() {
        super.onResume()
        com.concept.music.util.AppLanguageManager.syncFromSystemOrPrefs(this)
        refreshPowerSaveModeCache()
        refreshDisplayModeCache()
        boostHighRefreshForInteraction(com.concept.music.ui.theme.DisplayRefreshRateVoting.INTERACTION_HOLD_MS)
        syncComposeViewFrameRateVote(isForeground = true)
        if (BuildConfig.IS_CAR_FLAVOR) {
            com.concept.music.ui.theme.CarPerformanceManager.refreshHardwareAndThermal(this)
        } else {
            SystemLyricBridge.onHostResumed(this)
        }
    }

    override fun onPause() {
        super.onPause()
        isPointerDownForRefresh = false
        hasInteractionBoostForRefresh = false
        refreshRateHandler.removeCallbacks(idleRefreshReleaseRunnable)
        refreshRateHandler.removeCallbacks(deferredWindowBoostRunnable)
        applyDynamicRefreshRateVote(forceRelease = true)
        syncComposeViewFrameRateVote(isForeground = false)
    }

    override fun onStop() {
        super.onStop()
        com.concept.music.ui.theme.DisplayRefreshRateVoting.onMotionLeaseEdgeChanged = null
        com.concept.music.ui.theme.DisplayRefreshRateVoting.onTransientMotionPulse = null
        if (powerSaveReceiverRegistered) {
            runCatching { unregisterReceiver(powerSaveModeReceiver) }
            powerSaveReceiverRegistered = false
        }
    }

    override fun onDestroy() {
        activeActivityRefs.removeAll { it.get() == null || it.get() === this }
        refreshRateHandler.removeCallbacks(idleRefreshReleaseRunnable)
        refreshRateHandler.removeCallbacks(deferredWindowBoostRunnable)
        usbHardwareVolumeToast?.cancel()
        usbHardwareVolumeToast = null
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            refreshPowerSaveModeCache()
            refreshDisplayModeCache()
            boostHighRefreshForInteraction(com.concept.music.ui.theme.DisplayRefreshRateVoting.INTERACTION_HOLD_MS)
            syncComposeViewFrameRateVote(isForeground = true)
        } else {
            isPointerDownForRefresh = false
            hasInteractionBoostForRefresh = false
            refreshRateHandler.removeCallbacks(idleRefreshReleaseRunnable)
            refreshRateHandler.removeCallbacks(deferredWindowBoostRunnable)
            applyDynamicRefreshRateVote(forceRelease = true)
            syncComposeViewFrameRateVote(isForeground = false)
        }
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent?): Boolean {
        if (ev != null) {
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN,
                android.view.MotionEvent.ACTION_POINTER_DOWN,
                android.view.MotionEvent.ACTION_MOVE -> {
                    com.concept.music.ui.theme.DisplayRefreshRateVoting.markActiveInteractionWindow()
                    if (!isPointerDownForRefresh) {
                        isPointerDownForRefresh = true
                        hasInteractionBoostForRefresh = true
                        refreshRateHandler.removeCallbacks(idleRefreshReleaseRunnable)
                        // 禁止在 ACTION_DOWN 同步调用 window.attributes = params（会触发 DecorView.requestLayout + WMS relayoutAsync）；
                        // 改为零布局开销的 AndroidComposeView 异步帧率投票，并在下帧无阻塞补齐窗口级投票。
                        syncComposeViewFrameRateVote(isForeground = true)
                        if (lastAppliedHighRefreshVote != true && !isPowerSaveModeCached) {
                            refreshRateHandler.removeCallbacks(deferredWindowBoostRunnable)
                            refreshRateHandler.post(deferredWindowBoostRunnable)
                        }
                    }
                }
                android.view.MotionEvent.ACTION_UP,
                android.view.MotionEvent.ACTION_CANCEL -> {
                    isPointerDownForRefresh = false
                    boostHighRefreshForInteraction(com.concept.music.ui.theme.DisplayRefreshRateVoting.INTERACTION_HOLD_MS)
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent?): Boolean {
        if (ev != null && (
                ev.actionMasked == android.view.MotionEvent.ACTION_SCROLL ||
                    ev.actionMasked == android.view.MotionEvent.ACTION_HOVER_MOVE
                )
        ) {
            boostHighRefreshForInteraction(com.concept.music.ui.theme.DisplayRefreshRateVoting.INTERACTION_HOLD_MS)
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (com.concept.music.service.PlaybackService.handleHeadsetKeyEvent(applicationContext, event)) {
            return true
        }
        // 用户态 USB DAC 硬件独占生效且 DAC 支持硬件音量（非 0 dB 满幅锁定）时，
        // 将手机物理音量键平滑路由至 DAC 硬件 Feature Unit 音量控制；常规听歌态 0 拦截
        if (!BuildConfig.IS_CAR_FLAVOR &&
            (event.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP ||
                event.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN)
        ) {
            val usbState = com.concept.music.service.UsbExclusiveAudioManager.state.value
            if (usbState.isUserSpaceHardwareExclusiveActive &&
                usbState.hardwareVolumeSupported &&
                !usbState.volumeFixedFullScale
            ) {
                if (event.action == android.view.KeyEvent.ACTION_DOWN) {
                    val delta = if (event.keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP) 0.05f else -0.05f
                    val result = com.concept.music.service.UsbExclusiveAudioManager.adjustHardwareVolumeByStep(delta)
                    if (result != null) {
                        val (pct, dbLabel) = result
                        val pctInt = (pct * 100f).toInt().coerceIn(0, 100)
                        val isEn = com.concept.music.util.AppLanguageManager.isEnglishUiNow
                        val isSoftVol = usbState.isSoftwareVolumeFallback ||
                            usbState.hardwareVolumeMode == com.concept.music.service.usb.UsbHardwareVolumeMode.FIXED_0DB_SOFTWARE_VOL
                        val msg = if (isEn) {
                            if (isSoftVol) "USB DAC Volume (Soft) $pctInt% ($dbLabel)" else "USB DAC Volume $pctInt% ($dbLabel)"
                        } else {
                            if (isSoftVol) "USB DAC 高精音量 $pctInt% ($dbLabel)" else "USB DAC 硬件音量 $pctInt% ($dbLabel)"
                        }
                        val nowMs = android.os.SystemClock.elapsedRealtime()
                        if (nowMs - lastUsbVolumeToastAtMs >= 120L || pctInt == 0 || pctInt == 100) {
                            lastUsbVolumeToastAtMs = nowMs
                            runCatching {
                                usbHardwareVolumeToast?.cancel()
                                usbHardwareVolumeToast = android.widget.Toast.makeText(
                                    applicationContext,
                                    msg,
                                    android.widget.Toast.LENGTH_SHORT
                                ).also { it.show() }
                            }
                        }
                    }
                }
                return true
            }
        }
        if (event.action == android.view.KeyEvent.ACTION_DOWN) {
            boostHighRefreshForInteraction(com.concept.music.ui.theme.DisplayRefreshRateVoting.INTERACTION_HOLD_MS)
        }
        return super.dispatchKeyEvent(event)
    }

    private fun boostHighRefreshForInteraction(holdMs: Long) {
        com.concept.music.ui.theme.DisplayRefreshRateVoting.markActiveInteractionWindow(holdMs)
        hasInteractionBoostForRefresh = true
        refreshRateHandler.removeCallbacks(idleRefreshReleaseRunnable)
        syncComposeViewFrameRateVote(isForeground = true)
        if (lastAppliedHighRefreshVote != true) {
            applyDynamicRefreshRateVote()
        }
        val windowHoldMs = maxOf(
            holdMs,
            com.concept.music.ui.theme.DisplayRefreshRateVoting.WINDOW_IDLE_RELEASE_MS
        )
        refreshRateHandler.postDelayed(idleRefreshReleaseRunnable, windowHoldMs)
    }

    /**
     * 动态刷新率投票（协同 LTPO 可变刷新率与 Android 15/16 dVRR）：
     * - 窗口级 `preferredRefreshRate`：前台活跃期（12s 窗口）稳定维持最高刷新率，杜绝 1.8s 短定时器引发的
     *   首滑 60Hz 爬坡掉帧与 `ACTION_DOWN` 同步 `DecorView.requestLayout()` 阻塞；
     * - 静止超时（12s）、退后台、失焦或系统省电模式：释放窗口级高刷投票（`preferredRefreshRate = 0f`），
     *   放行硬件 LTPO 自动降频省电；
     * - API 35+ (Android 15/16)：显式 `120f` 票绑定到真实重绘的 `AndroidComposeView`（而非不传递子树的 `DecorView`），
     *   绘制期零 `requestLayout()` 稳锁 120Hz、静止 100ms/750ms 后由 `ViewRootImpl` 自动清除放行 LTPO。
     */
    private fun applyDynamicRefreshRateVote(forceRelease: Boolean = false) {
        val wantHigh = !forceRelease && com.concept.music.ui.theme.DisplayRefreshRateVoting.shouldVoteHighRefreshRate(
            isPointerDown = isPointerDownForRefresh,
            hasInteractionBoost = hasInteractionBoostForRefresh,
            continuousMotionLeases = com.concept.music.ui.theme.DisplayRefreshRateVoting.currentLeaseCount(),
            isPowerSaveMode = isPowerSaveModeCached
        )
        if (lastAppliedHighRefreshVote == wantHigh) return
        runCatching {
            if (cachedBestRefreshRateHz < 60f) {
                refreshDisplayModeCache()
            }
            if (!cachedSupportsHighRefresh || cachedBestRefreshRateHz < 60f) {
                lastAppliedHighRefreshVote = false
                return
            }
            val (targetModeId, targetRate) = com.concept.music.ui.theme.DisplayRefreshRateVoting.resolveWindowRefreshParams(
                wantHighRefresh = wantHigh,
                bestModeId = cachedBestModeId,
                bestRefreshRate = cachedBestRefreshRateHz,
                sdkInt = android.os.Build.VERSION.SDK_INT
            )
            val params = window.attributes
            if (params.preferredDisplayModeId != targetModeId || params.preferredRefreshRate != targetRate) {
                params.preferredDisplayModeId = targetModeId
                params.preferredRefreshRate = targetRate
                window.attributes = params
            }
            lastAppliedHighRefreshVote = wantHigh
        }
    }

    /**
     * 通过 [com.concept.music.ui.theme.DisplayRefreshRateVoting.applyViewRequestedFrameRate] 在 Android 15+ (API 35+)
     * 向真实承载绘制的 `AndroidComposeView` 调用 `View.setRequestedFrameRate(float)` 投出显式满帧票（释放时传 `Float.NaN`）。
     */
    private fun syncComposeViewFrameRateVote(isForeground: Boolean) {
        if (android.os.Build.VERSION.SDK_INT < 35) return
        if (cachedBestRefreshRateHz < 60f) {
            refreshDisplayModeCache()
        }
        val targetRate = com.concept.music.ui.theme.DisplayRefreshRateVoting.resolveViewRequestedFrameRate(
            enableHighRefresh = isForeground && cachedSupportsHighRefresh && !isPowerSaveModeCached,
            bestRefreshRate = cachedBestRefreshRateHz
        )
        val sameAsLast = (targetRate.isNaN() && lastAppliedComposeViewVoteRate.isNaN()) ||
            targetRate == lastAppliedComposeViewVoteRate
        if (sameAsLast) return
        val contentRoot = runCatching {
            findViewById<android.view.ViewGroup>(android.R.id.content)?.getChildAt(0)
        }.getOrNull()
        val activeComposeView = com.concept.music.ui.theme.DisplayRefreshRateVoting.activeComposeView()
        val primaryTarget = activeComposeView ?: contentRoot ?: return
        com.concept.music.ui.theme.DisplayRefreshRateVoting.applyViewRequestedFrameRate(primaryTarget, targetRate)
        if (contentRoot != null && contentRoot !== primaryTarget) {
            com.concept.music.ui.theme.DisplayRefreshRateVoting.applyViewRequestedFrameRate(contentRoot, targetRate)
        }
        lastAppliedComposeViewVoteRate = targetRate
    }
}

@Composable
fun MainContent(
    musicPlayerViewModel: MusicPlayerViewModel = viewModel(),
    homeViewModel: HomeViewModel = viewModel(),
    libraryViewModel: LibraryViewModel = viewModel(),
    searchViewModel: SearchViewModel = viewModel()
) {
    MainAppScaffold(
        musicPlayerViewModel = musicPlayerViewModel,
        homeViewModel = homeViewModel,
        libraryViewModel = libraryViewModel,
        searchViewModel = searchViewModel
    )
}
