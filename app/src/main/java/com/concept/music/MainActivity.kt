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

class MainActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(
            com.concept.music.ui.theme.PhoneDisplayScalePolicy.wrapPhoneActivityContext(newBase)
        )
    }

    companion object {
        const val ACTION_OPEN_AUDIO_RECOGNIZE = "com.concept.music.action.AUDIO_RECOGNIZE"
        internal val incomingSharedTextFlow = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
        internal val openNowPlayingRequestFlow = kotlinx.coroutines.flow.MutableStateFlow(0L)
        internal val openWidgetStudioRequestFlow = kotlinx.coroutines.flow.MutableStateFlow<Pair<Long, String?>?>(null)
        internal val openAudioRecognizeRequestFlow = kotlinx.coroutines.flow.MutableStateFlow(0L)
        internal val incomingVoiceSearchFlow = kotlinx.coroutines.flow.MutableStateFlow<Pair<String, Bundle?>?>(null)
        private val setRequestedFrameRateMethod: java.lang.reflect.Method? by lazy {
            if (android.os.Build.VERSION.SDK_INT >= 35) {
                runCatching {
                    android.view.View::class.java.getMethod(
                        "setRequestedFrameRate",
                        Float::class.javaPrimitiveType
                    )
                }.getOrNull()
            } else null
        }
    }

    private fun handleIncomingAudioRecognizeIntent(intent: android.content.Intent?) {
        if (intent == null || BuildConfig.IS_CAR_FLAVOR) return
        if (intent.action == ACTION_OPEN_AUDIO_RECOGNIZE) {
            openAudioRecognizeRequestFlow.value = System.nanoTime()
            runCatching { intent.action = android.content.Intent.ACTION_MAIN }
        }
    }

    private fun handleIncomingVoiceSearchIntent(intent: android.content.Intent?) {
        if (intent == null) return
        if (intent.action != android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) return
        val rawQuery = intent.getStringExtra(android.app.SearchManager.QUERY).orEmpty().trim()
        val extrasCopy = intent.extras?.let { Bundle(it) }
        incomingVoiceSearchFlow.value = rawQuery to extrasCopy
    }

    private fun handleIncomingWidgetIntent(intent: android.content.Intent?) {
        if (intent == null) return
        val wantsNowPlaying = runCatching {
            intent.getBooleanExtra(com.concept.music.service.ConceptMusicWidgetUpdater.EXTRA_OPEN_NOW_PLAYING, false)
        }.getOrDefault(false)
        if (wantsNowPlaying && com.concept.music.util.SecurityGuards.verifyInternalIntent(this, intent)) {
            openNowPlayingRequestFlow.value = System.nanoTime()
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
            openWidgetStudioRequestFlow.value = System.nanoTime() to sizeName
            runCatching {
                intent.removeExtra(com.concept.music.widget.BreezeWidgetActions.EXTRA_OPEN_WIDGET_STUDIO)
                intent.removeExtra(com.concept.music.widget.BreezeWidgetActions.EXTRA_WIDGET_STUDIO_SIZE_CLASS)
            }
        }
    }

    private fun handleIncomingShareIntent(intent: android.content.Intent?) {
        if (intent == null) return
        val textCandidate = runCatching {
            when (intent.action) {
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
            incomingSharedTextFlow.value = textCandidate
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

    override fun onCreate(savedInstanceState: Bundle?) {
        // 读取 App 内部独立主题设置（车机包默认跟随车灯日夜，手机/平板默认幽邃微蓝）
        val isAppDark = com.concept.music.ui.theme.ThemeManager.isDarkTheme(this)
        val activeThemeMode = com.concept.music.ui.theme.ThemeManager.themeMode.value
        setTheme(if (isAppDark) R.style.Theme_ConceptMusic_Dark else R.style.Theme_ConceptMusic_Light)

        // 针对 ColorOS / HyperOS / OriginOS / OneUI 及原生 Android 12+：
        // 通过 SplashScreen.setSplashScreenTheme + UiModeManager.setApplicationNightMode 双重持久化启动页主题，
        // 确保幽邃微蓝(深色)与水彩浸润(浅色)两套启动页颜色与 App 主题 100% 统一，不受手机系统暗色模式影响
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
        com.concept.music.ui.theme.ThemeManager.syncSystemSplashAndNightMode(this, activeThemeMode)
        com.concept.music.ui.theme.PhoneDisplayScalePolicy.enforceOnActivityResources(this)
        super.onCreate(savedInstanceState)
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
        val windowBgRes = if (isAppDark) R.drawable.bg_splash_window_dark else R.drawable.bg_splash_window_light
        runCatching { window.setBackgroundDrawableResource(windowBgRes) }
        requestHighRefreshRateDisplayMode()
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

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        val effectiveConfig = com.concept.music.ui.theme.PhoneDisplayScalePolicy.enforceOnActivityResources(this, newConfig)
        newConfig.setTo(effectiveConfig)
        super.onConfigurationChanged(newConfig)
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

    override fun onResume() {
        super.onResume()
        requestHighRefreshRateDisplayMode()
        if (BuildConfig.IS_CAR_FLAVOR) {
            com.concept.music.ui.theme.CarPerformanceManager.refreshHardwareAndThermal(this)
        } else {
            SystemLyricBridge.onHostResumed(this)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            requestHighRefreshRateDisplayMode()
        }
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (com.concept.music.service.PlaybackService.handleHeadsetKeyEvent(applicationContext, event)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /**
     * 主动申请屏幕支持的最高物理刷新率档位（120Hz / 144Hz），
     * 并在 Android 15+ (API 35+) 显式声明高刷新率投票，防止系统 ARR / OEM LTPO 误将应用降档至 60Hz。
     */
    private fun requestHighRefreshRateDisplayMode() {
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
            if (bestMode != null && bestMode.refreshRate >= 90f) {
                val params = window.attributes
                if (params.preferredDisplayModeId != bestMode.modeId || params.preferredRefreshRate != bestMode.refreshRate) {
                    params.preferredDisplayModeId = bestMode.modeId
                    params.preferredRefreshRate = bestMode.refreshRate
                    window.attributes = params
                }
                applyHighFrameRateVoteIfSupported(bestMode.refreshRate)
            }
        }
    }

    private fun applyHighFrameRateVoteIfSupported(targetRefreshRate: Float) {
        val method = setRequestedFrameRateMethod ?: return
        runCatching {
            method.invoke(window.decorView, targetRefreshRate)
        }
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
