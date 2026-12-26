package com.concept.music.ui.theme

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Build
import android.os.PowerManager
import android.util.DisplayMetrics
import android.view.View
import android.view.Window
import androidx.core.content.ContextCompat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

enum class AppThemeMode(val label: String, val desc: String) {
    DARK_ABYSS_BLUE("幽邃微蓝", "深海暗夜基底，透出静谧微蓝光感"),
    LIGHT_WATERCOLOR("水彩浸润", "清透水彩晕染，纯白圆润悬浮卡片"),
    SYSTEM("跟随系统", "随系统日夜模式自动切换深浅主题");

    val subtitle: String get() = desc
}

object ThemeManager {
    private var prefs: SharedPreferences? = null
    private val _themeMode = MutableStateFlow(AppThemeMode.DARK_ABYSS_BLUE)
    val themeMode = _themeMode.asStateFlow()

    private val _dynamicColor = MutableStateFlow(false)
    val dynamicColor = _dynamicColor.asStateFlow()

    /**
     * 根据 App 内部主题偏好解析对应的系统级 SplashScreen 样式资源 ID：
     * - DARK_ABYSS_BLUE（幽邃微蓝）：强制使用 Theme.ConceptMusic.Dark（深色底 + 96dp 深色圆角图标，不受系统浅色模式影响）
     * - LIGHT_WATERCOLOR（水彩浸润）：强制使用 Theme.ConceptMusic.Light（浅色底 + 96dp 浅色圆角图标，不受系统暗色模式影响）
     * - SYSTEM（跟随系统）：使用 Theme.ConceptMusic.FollowSystem（随系统 values / values-night 自动切换）
     */
    fun resolveSplashThemeResId(mode: AppThemeMode = _themeMode.value): Int = when (mode) {
        AppThemeMode.DARK_ABYSS_BLUE -> com.concept.music.R.style.Theme_ConceptMusic_Dark
        AppThemeMode.LIGHT_WATERCOLOR -> com.concept.music.R.style.Theme_ConceptMusic_Light
        AppThemeMode.SYSTEM -> com.concept.music.R.style.Theme_ConceptMusic_FollowSystem
    }

    /**
     * 解析 Android 12+ (API 31+) UiModeManager.setApplicationNightMode 对应的系统持久化夜间模式常量
     */
    fun resolvePlatformNightMode(mode: AppThemeMode = _themeMode.value): Int = when (mode) {
        AppThemeMode.DARK_ABYSS_BLUE -> android.app.UiModeManager.MODE_NIGHT_YES
        AppThemeMode.LIGHT_WATERCOLOR -> android.app.UiModeManager.MODE_NIGHT_NO
        AppThemeMode.SYSTEM -> android.app.UiModeManager.MODE_NIGHT_AUTO
    }

    /**
     * 双重持久化同步系统级启动页主题与应用夜间模式：
     * 1. 通过 Activity.splashScreen.setSplashScreenTheme(themeResId) 将 Theme.ConceptMusic.Dark / Light / FollowSystem
     *    直接持久化至系统 PackageManager，使下次冷启动第 0ms 起无论手机处于浅色还是暗色模式均严格显示对应启动页；
     * 2. 通过 UiModeManager.setApplicationNightMode(platformNightMode) 在系统服务层持久化应用级 -night / notnight 资源限定符；
     * 3. 实时同步当前 Activity 的窗口背景 Drawable。
     */
    fun syncSystemSplashAndNightMode(
        context: Context?,
        mode: AppThemeMode = _themeMode.value,
        forcePersist: Boolean = false,
        skipSplashThemePersist: Boolean = false
    ) {
        if (context == null) return
        val activity = runCatching { context.findActivity() }.getOrNull()
        val splashThemeResId = resolveSplashThemeResId(mode)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (activity != null && !skipSplashThemePersist) {
                runCatching {
                    activity.splashScreen.setSplashScreenTheme(splashThemeResId)
                }
            }
            val targetPlatformMode = resolvePlatformNightMode(mode)
            val sp = prefs
            val lastSyncedPlatformMode = sp?.getInt("synced_platform_night_mode", -99) ?: -99
            if (forcePersist || lastSyncedPlatformMode != targetPlatformMode) {
                runCatching {
                    val appCtx = context.applicationContext ?: context
                    val uiModeManager = appCtx.getSystemService(Context.UI_MODE_SERVICE) as? android.app.UiModeManager
                    uiModeManager?.setApplicationNightMode(targetPlatformMode)
                    sp?.edit()?.putInt("synced_platform_night_mode", targetPlatformMode)?.apply()
                }
            }
        }

        if (activity != null) {
            runCatching {
                val darkNow = isDarkTheme(activity)
                val windowBgRes = if (darkNow) {
                    com.concept.music.R.drawable.bg_splash_window_dark
                } else {
                    com.concept.music.R.drawable.bg_splash_window_light
                }
                activity.window.setBackgroundDrawableResource(windowBgRes)
            }
        }
    }

    fun isDarkTheme(context: Context): Boolean {
        init(context)
        return when (_themeMode.value) {
            AppThemeMode.DARK_ABYSS_BLUE -> true
            AppThemeMode.LIGHT_WATERCOLOR -> false
            AppThemeMode.SYSTEM -> {
                val nightFlags = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
                nightFlags == android.content.res.Configuration.UI_MODE_NIGHT_YES
            }
        }
    }

    fun init(context: Context) {
        if (prefs != null) return
        val appCtx = context.applicationContext ?: context
        val p = appCtx.getSharedPreferences("concept_theme_prefs", Context.MODE_PRIVATE)
        prefs = p
        val defaultMode = if (com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
            AppThemeMode.SYSTEM
        } else {
            AppThemeMode.DARK_ABYSS_BLUE
        }
        val savedMode = p.getString("theme_mode", defaultMode.name) ?: defaultMode.name
        val resolvedMode = runCatching { AppThemeMode.valueOf(savedMode) }.getOrDefault(defaultMode)
        _themeMode.value = resolvedMode
        _dynamicColor.value = p.getBoolean("dynamic_color", false)
        syncSystemSplashAndNightMode(context, resolvedMode, forcePersist = false)
    }

    fun setThemeMode(mode: AppThemeMode) {
        _themeMode.value = mode
        prefs?.edit()?.putString("theme_mode", mode.name)?.apply()
    }

    fun setThemeMode(context: Context, mode: AppThemeMode) {
        init(context)
        _themeMode.value = mode
        prefs?.edit()?.putString("theme_mode", mode.name)?.apply()
        syncSystemSplashAndNightMode(context, mode, forcePersist = true)
        runCatching { com.concept.music.widget.BreezeWidgetManager.onAppThemeChanged(context) }
    }
}

val LocalIsDarkTheme = androidx.compose.runtime.staticCompositionLocalOf { true }

/**
 * 全局系统「移除动画 / 减弱动态效果」感知（读取 `Settings.Global.ANIMATOR_DURATION_SCALE == 0f` 并随前后台切换实时刷新）
 */
val LocalReducedMotionEnabled = androidx.compose.runtime.staticCompositionLocalOf { false }

// 全局共享单份屏幕可见性与省电模式监听，避免全站子组件重复注册系统 BroadcastReceiver 与 ViewTreeObserver
private val LocalSharedScreenActiveAndVisible = compositionLocalOf<Boolean?> { null }
private val LocalSharedPowerSaveMode = compositionLocalOf<Boolean?> { null }

private val themeSystemMonitorScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

@Composable
fun rememberIsReducedMotionEnabled(): Boolean {
    val context = LocalContext.current
    val appCtx = remember(context) { context.applicationContext ?: context }
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    fun queryReduced(): Boolean = runCatching {
        android.provider.Settings.Global.getFloat(
            appCtx.contentResolver,
            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ) == 0f
    }.getOrDefault(false)

    // 首帧默认 false，避免在首帧组合阶段执行 Settings.Global ContentProvider 同步 Binder IPC；
    // 立即在后台 IO 异步回填，并在每次 ON_RESUME 时异步刷新。
    var reduced by androidx.compose.runtime.remember(appCtx) {
        androidx.compose.runtime.mutableStateOf(false)
    }
    LaunchedEffect(appCtx) {
        val latest = withContext(Dispatchers.IO) { queryReduced() }
        if (reduced != latest) reduced = latest
    }
    DisposableEffect(lifecycle, appCtx) {
        val alive = java.util.concurrent.atomic.AtomicBoolean(true)
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                themeSystemMonitorScope.launch {
                    val latest = queryReduced()
                    if (alive.get()) {
                        withContext(Dispatchers.Main.immediate) {
                            if (alive.get() && reduced != latest) reduced = latest
                        }
                    }
                }
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            alive.set(false)
            lifecycle.removeObserver(observer)
        }
    }
    return reduced
}

/**
 * 零重组滚动感知顶栏分隔容器（全站二级页统一标杆）：
 * - 全程保持与舞台背景一致，绝不对顶栏底色做额外加深或独立色块覆盖，避免深浅主题与搜索页出现顶栏色差断层；
 * - 非重叠布局（Scaffold / Column 顶栏）下保持完全透明无缝融入舞台背景，滚动离顶后仅在绘制阶段柔和浮现 0.6dp 极细分隔线；
 * - 当列表内容会穿过顶栏下方（[matchStageBackdrop] = true，如沉浸式歌单/专辑详情单栏）时，
 *   按完整舞台尺寸裁切叠加同源 `ConceptStageBackground` 顶部切片，实现无色差、无加深的自然遮罩。
 */
@Composable
fun ConceptScrollAwareTopBarContainer(
    isScrolled: Boolean,
    modifier: Modifier = Modifier,
    scrolledDividerColor: Color? = null,
    matchStageBackdrop: Boolean = false,
    showScrolledDivider: Boolean = true,
    content: @Composable () -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val baseBgArgb = MaterialTheme.colorScheme.background.toArgb()
    val stageMetrics = LocalConceptStageBackgroundMetrics.current
    val dividerColor = scrolledDividerColor ?: if (isDark) {
        Color.White.copy(alpha = 0.08f)
    } else {
        ConceptPrimary.copy(alpha = 0.08f)
    }
    val progressState = animateFloatAsState(
        targetValue = if (isScrolled) 1f else 0f,
        animationSpec = tween(durationMillis = 180, easing = ConceptMotion.EmphasizedDecelerate),
        label = "scrollAwareTopBarAlpha"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .drawWithCache {
                val dividerH = 0.6.dp.toPx()
                onDrawBehind {
                    val p = progressState.value.coerceIn(0f, 1f)
                    if (p > 0.005f) {
                        if (matchStageBackdrop) {
                            drawSeamlessConceptStageTopSlice(
                                stageMetrics = stageMetrics,
                                isDark = isDark,
                                baseBgArgb = baseBgArgb,
                                alpha = p
                            )
                        }
                        if (showScrolledDivider) {
                            drawRect(
                                color = dividerColor.copy(alpha = dividerColor.alpha * p),
                                topLeft = Offset(0f, size.height - dividerH),
                                size = Size(size.width, dividerH)
                            )
                        }
                    }
                }
            }
    ) {
        content()
    }
}

/**
 * 感知当前宿主 Activity 是否处于前台可见状态 (`Lifecycle.State.STARTED` 及以上)：
 * 当用户切至后台或锁屏熄屏 (`ON_STOP`) 时自动返回 `false`，挂起所有 UI 层的 120Hz VSYNC 帧循环、
 * 唱针旋转、流光着色器、进度采样与硬件方向传感器，实现后台 0 UI 功耗。
 */
@Composable
fun rememberIsLifecycleStarted(): Boolean {
    val lifecycle = androidx.compose.ui.platform.LocalLifecycleOwner.current.lifecycle
    var isStarted by androidx.compose.runtime.remember(lifecycle) {
        androidx.compose.runtime.mutableStateOf(
            lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
        )
    }
    DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, _ ->
            isStarted = lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return isStarted
}

/**
 * 综合感知「Activity 前台 STARTED + 窗口可见性 VISIBLE + 屏幕亮屏交互 (PowerManager.isInteractive)」：
 * 当切至后台、多任务遮挡、锁屏或熄屏瞬间立即返回 `false`，彻底阻断所有动态背景与逐字流光帧循环。
 */
@Composable
fun rememberIsScreenActiveAndVisible(): Boolean {
    val shared = LocalSharedScreenActiveAndVisible.current
    if (shared != null) return shared
    return rememberIsScreenActiveAndVisibleStandalone()
}

@Composable
private fun rememberSharedPowerAndScreenState(): Pair<Boolean, Boolean> {
    val isLifecycleStarted = rememberIsLifecycleStarted()
    val context = LocalContext.current
    val appCtx = remember(context) { context.applicationContext ?: context }
    val view = LocalView.current

    var isWindowVisible by remember(view) {
        androidx.compose.runtime.mutableStateOf(view.windowVisibility == View.VISIBLE)
    }
    // 首帧合理默认值：当前 Activity 正在组合首帧时屏幕必处于可交互亮屏状态，彻底消除首帧 4 次 PowerManager + 2 次 registerReceiver 同步 Binder IPC
    var isScreenInteractive by remember(appCtx) {
        androidx.compose.runtime.mutableStateOf(true)
    }
    var isPowerSave by remember(appCtx) {
        androidx.compose.runtime.mutableStateOf(false)
    }

    DisposableEffect(view) {
        isWindowVisible = view.windowVisibility == View.VISIBLE
        val attachListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                isWindowVisible = v.windowVisibility == View.VISIBLE
            }
            override fun onViewDetachedFromWindow(v: View) {
                isWindowVisible = false
            }
        }
        val focusListener = android.view.ViewTreeObserver.OnWindowFocusChangeListener {
            isWindowVisible = view.windowVisibility == View.VISIBLE
        }
        view.addOnAttachStateChangeListener(attachListener)
        runCatching { view.viewTreeObserver.addOnWindowFocusChangeListener(focusListener) }
        onDispose {
            view.removeOnAttachStateChangeListener(attachListener)
            runCatching {
                if (view.viewTreeObserver.isAlive) {
                    view.viewTreeObserver.removeOnWindowFocusChangeListener(focusListener)
                }
            }
        }
    }

    DisposableEffect(appCtx) {
        val regLock = Any()
        var disposed = false
        var registered = false
        var cachedPm: PowerManager? = null
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_OFF -> isScreenInteractive = false
                    Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> isScreenInteractive = true
                    PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> {
                        val pm = cachedPm ?: (appCtx.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.also { cachedPm = it }
                        isPowerSave = runCatching { pm?.isPowerSaveMode == true }.getOrDefault(false)
                    }
                }
            }
        }
        val regJob = themeSystemMonitorScope.launch {
            val pm = runCatching { appCtx.getSystemService(Context.POWER_SERVICE) as? PowerManager }.getOrNull()
            cachedPm = pm
            val interactiveNow = runCatching { pm?.isInteractive != false }.getOrDefault(true)
            val powerSaveNow = runCatching { pm?.isPowerSaveMode == true }.getOrDefault(false)
            val stillAlive = synchronized(regLock) { !disposed }
            if (!stillAlive) return@launch
            if (isScreenInteractive != interactiveNow || isPowerSave != powerSaveNow) {
                withContext(Dispatchers.Main.immediate) {
                    if (synchronized(regLock) { !disposed }) {
                        isScreenInteractive = interactiveNow
                        isPowerSave = powerSaveNow
                    }
                }
            }
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            }
            val ok = runCatching {
                ContextCompat.registerReceiver(appCtx, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
                true
            }.getOrDefault(false)
            if (ok) {
                val mustUnregisterImmediately = synchronized(regLock) {
                    if (disposed) true else {
                        registered = true
                        false
                    }
                }
                if (mustUnregisterImmediately) {
                    runCatching { appCtx.unregisterReceiver(receiver) }
                }
            }
        }
        onDispose {
            regJob.cancel()
            val shouldUnregister = synchronized(regLock) {
                disposed = true
                if (registered) {
                    registered = false
                    true
                } else {
                    false
                }
            }
            if (shouldUnregister) {
                themeSystemMonitorScope.launch {
                    runCatching { appCtx.unregisterReceiver(receiver) }
                }
            }
        }
    }

    return (isLifecycleStarted && isWindowVisible && isScreenInteractive) to isPowerSave
}

@Composable
private fun rememberIsScreenActiveAndVisibleStandalone(): Boolean =
    rememberSharedPowerAndScreenState().first

/**
 * 实时感知系统「省电模式 (Power Save Mode)」，供动态背景在省电模式下从常态原生满帧（120 FPS）自动降档至 24 FPS。
 */
@Composable
fun rememberIsPowerSaveMode(): Boolean {
    val shared = LocalSharedPowerSaveMode.current
    if (shared != null) return shared
    return rememberIsPowerSaveModeStandalone()
}

@Composable
private fun rememberIsPowerSaveModeStandalone(): Boolean =
    rememberSharedPowerAndScreenState().second

/**
 * 便捷获取当前概念版主题是否处于深色状态
 */
@Composable
fun isConceptDarkTheme(): Boolean = LocalIsDarkTheme.current

// 全局圆润饱满几何形状系统
val ConceptShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(16.dp),
    medium = RoundedCornerShape(22.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

private val DarkColorScheme = darkColorScheme(
    primary = ConceptPrimary,
    onPrimary = Color.White,
    primaryContainer = Color(0xFF16325B),
    onPrimaryContainer = ConceptPrimaryContainer,
    secondary = ConceptCyanAccent,
    secondaryContainer = Color(0xFF172D3E),
    onSecondaryContainer = ConceptSecondaryContainer,
    background = ConceptBackgroundDark,
    surface = ConceptSurfaceDark,
    surfaceVariant = ConceptSurfaceVariantDark,
    surfaceContainerLowest = Color(0xFF080C14),
    surfaceContainerLow = Color(0xFF111826),
    surfaceContainer = ConceptCardDark,
    surfaceContainerHigh = ConceptElevatedCardDark,
    surfaceContainerHighest = Color(0xFF24314A),
    onBackground = TextPrimaryDark,
    onSurface = TextPrimaryDark,
    onSurfaceVariant = TextSecondaryDark,
    outline = Color(0xFF2D3B55),
    outlineVariant = Color(0xFF1F2B40)
)

private val LightColorScheme = lightColorScheme(
    primary = ConceptPrimaryLight,
    onPrimary = Color.White,
    primaryContainer = ConceptPrimaryContainer,
    onPrimaryContainer = ConceptOnPrimaryContainer,
    secondary = ConceptSecondary,
    secondaryContainer = ConceptSecondaryContainer,
    onSecondaryContainer = Color(0xFF0A2E4D),
    background = ConceptBackgroundLight,
    surface = ConceptSurfaceLight,
    surfaceVariant = ConceptSurfaceVariantLight,
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8FBFF),
    surfaceContainer = Color(0xF7FFFFFF),
    surfaceContainerHigh = ConceptElevatedCardLight,
    surfaceContainerHighest = Color(0xFFDCE8F8),
    onBackground = TextPrimaryLight,
    onSurface = TextPrimaryLight,
    onSurfaceVariant = TextSecondaryLight,
    outline = Color(0xFFCBD8EA),
    outlineVariant = Color(0xFFDCE6F4)
)

/**
 * 沉浸式无边框悬浮卡片背景色：
 * - 深色模式：深海微蓝悬浮块 (#141C2B)
 * - 浅色模式：高透纯白圆润悬浮块 (#F7FFFFFF)
 */
@Composable
fun conceptFloatingCardColor(): Color {
    return if (LocalIsDarkTheme.current) ConceptCardDark else Color(0xF7FFFFFF)
}

/**
 * 次级胶囊/内嵌容器背景色：
 * - 深色模式：#1C263B
 * - 浅色模式：#E8F1FC
 */
@Composable
fun conceptElevatedSurfaceColor(): Color {
    return if (LocalIsDarkTheme.current) ConceptElevatedCardDark else ConceptElevatedCardLight
}

/**
 * 浅色模式 WCAG AA 高对比度语义青色（深色保持清透 ConceptCyanAccent，浅色降至深青 #00796B，确保文字/标签对比度 >= 4.5:1）
 */
@Composable
fun conceptCyanAccentColor(): Color {
    return if (LocalIsDarkTheme.current) ConceptCyanAccent else Color(0xFF00796B)
}

/**
 * 浅色模式 WCAG AA 高对比度语义琥珀金色（深色保持 VipGold，浅色降至深金 #B87900）
 */
@Composable
fun conceptGoldAccentColor(): Color {
    return if (LocalIsDarkTheme.current) VipGold else Color(0xFFB87900)
}

/**
 * 底部抽屉与弹窗容器背景色
 */
@Composable
fun conceptSheetContainerColor(): Color {
    return if (LocalIsDarkTheme.current) Color(0xFF111826) else Color(0xFFF8FBFF)
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * 当全屏深色沉浸式层（如全屏播放页）覆盖在浅色主题之上时，动态同步系统状态栏与导航栏图标为浅色亮字，
 * 关闭后自动恢复当前主题对应的状态栏图标明暗度。
 * 按 [Window] 实例通过 `WeakHashMap<Window, Int>` 隔离引用计数，杜绝多窗口或配置重建交叉污染与内存泄漏。
 */
private val forceDarkBarsLock = Any()
private val forceDarkBarsOverlayCountByWindow = java.util.WeakHashMap<Window, Int>()

internal fun acquireForceDarkBarsForWindow(window: Window?): Int {
    if (window == null) return 0
    return synchronized(forceDarkBarsLock) {
        val next = (forceDarkBarsOverlayCountByWindow[window] ?: 0) + 1
        forceDarkBarsOverlayCountByWindow[window] = next
        next
    }
}

internal fun releaseForceDarkBarsForWindow(window: Window?): Int {
    if (window == null) return 0
    return synchronized(forceDarkBarsLock) {
        val next = ((forceDarkBarsOverlayCountByWindow[window] ?: 0) - 1).coerceAtLeast(0)
        if (next == 0) {
            forceDarkBarsOverlayCountByWindow.remove(window)
        } else {
            forceDarkBarsOverlayCountByWindow[window] = next
        }
        next
    }
}

internal fun getForceDarkBarsCountForWindow(window: Window?): Int {
    if (window == null) return 0
    return synchronized(forceDarkBarsLock) {
        forceDarkBarsOverlayCountByWindow[window] ?: 0
    }
}

@Composable
fun SystemBarAppearanceEffect(forceDarkBars: Boolean) {
    val context = LocalContext.current
    val view = LocalView.current
    val isDarkTheme = LocalIsDarkTheme.current
    if (!view.isInEditMode) {
        DisposableEffect(forceDarkBars, isDarkTheme, context, view) {
            val window = context.findActivity()?.window
            val countNow = if (forceDarkBars) {
                acquireForceDarkBarsForWindow(window)
            } else {
                getForceDarkBarsCountForWindow(window)
            }
            val controller = window?.let { WindowCompat.getInsetsController(it, view) }
            val effectiveDark = countNow > 0 || forceDarkBars || isDarkTheme
            controller?.isAppearanceLightStatusBars = !effectiveDark
            controller?.isAppearanceLightNavigationBars = !effectiveDark
            onDispose {
                val remaining = if (forceDarkBars) {
                    releaseForceDarkBarsForWindow(window)
                } else {
                    getForceDarkBarsCountForWindow(window)
                }
                val stillDark = remaining > 0 || isDarkTheme
                controller?.isAppearanceLightStatusBars = !stillDark
                controller?.isAppearanceLightNavigationBars = !stillDark
            }
        }
    }
}

internal const val PHONE_REFERENCE_SHORT_SIDE_DP = 416.8f
internal const val PHONE_MIN_FONT_SCALE = 0.90f
internal const val PHONE_MAX_FONT_SCALE = 1.15f
private const val PHONE_MIN_DENSITY_SCALE_RATIO = 0.65f

/**
 * 手机版 416.8dp 黄金视觉比例自适应密度计算（仅 phone 变体生效，严禁影响 tablet / car）：
 * - 以实机 PGFM10（1240×2772 @ 476dpi → 416.8dp）为手机端统一视觉基准；
 * - 当手机物理短边折算逻辑宽度 < 416.8dp（如系统默认 560dpi = 354.3dp）时，将 density 平滑映射为 `shortSidePx / 416.8f`，
 *   使「默认缩放」与「小一档」呈现一致的最佳视觉比例，且横竖屏统一基于物理短边像素换算；
 * - 当处于分屏/自由窗等多窗口模式（`isInMultiWindowMode = true`）时直接跳过密度缩放，根治上下分屏坍缩至 0.65×；
 * - 当逻辑短边宽度 >= 416.8dp（小一档或更小）时保持原生 1.0x 密度完全不变；
 * - 对 fontScale 温和钳制在 0.90f..1.15f，兼顾缩放一致性与系统大字体可读性。
 */
internal fun computeAdaptivePhoneDensity(
    baseDensity: Density,
    shortSidePx: Int,
    isPhoneFlavor: Boolean,
    isInMultiWindowMode: Boolean = false
): Density {
    if (!isPhoneFlavor || isInMultiWindowMode || shortSidePx <= 0 || baseDensity.density <= 0f) {
        return baseDensity
    }
    val clampedFontScale = baseDensity.fontScale.coerceIn(PHONE_MIN_FONT_SCALE, PHONE_MAX_FONT_SCALE)
    val logicalShortSideDp = shortSidePx / baseDensity.density
    val targetDensity = if (logicalShortSideDp < PHONE_REFERENCE_SHORT_SIDE_DP) {
        (shortSidePx / PHONE_REFERENCE_SHORT_SIDE_DP)
            .coerceAtLeast(baseDensity.density * PHONE_MIN_DENSITY_SCALE_RATIO)
    } else {
        baseDensity.density
    }
    return Density(density = targetDensity, fontScale = clampedFontScale)
}

internal fun resolveWindowShortSidePx(
    context: Context,
    configuration: Configuration,
    baseDensity: Density,
    isInEditMode: Boolean = false
): Int {
    if (!isInEditMode) {
        val activity = runCatching { context.findActivity() }.getOrNull()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && activity != null) {
            // 使用 maximumWindowMetrics（物理屏幕最大边界而非分屏裁剪后的当前窗口），防止分屏高度误作短边
            val bounds = runCatching { activity.windowManager.maximumWindowMetrics.bounds }.getOrNull()
            if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
                return minOf(bounds.width(), bounds.height())
            }
        } else if (activity != null) {
            val realMetrics = DisplayMetrics()
            val gotReal = runCatching {
                @Suppress("DEPRECATION")
                activity.windowManager.defaultDisplay?.getRealMetrics(realMetrics)
                realMetrics.widthPixels > 0 && realMetrics.heightPixels > 0
            }.getOrDefault(false)
            if (gotReal) {
                return minOf(realMetrics.widthPixels, realMetrics.heightPixels)
            }
        }
        val dm = runCatching { context.resources.displayMetrics }.getOrNull()
        if (dm != null && dm.widthPixels > 0 && dm.heightPixels > 0) {
            return minOf(dm.widthPixels, dm.heightPixels)
        }
    }
    val cfgShortDp = minOf(configuration.screenWidthDp, configuration.screenHeightDp)
    return if (cfgShortDp > 0 && baseDensity.density > 0f) {
        (cfgShortDp * baseDensity.density).roundToInt()
    } else {
        0
    }
}

internal fun buildAdaptivePhoneConfiguration(
    baseConfiguration: Configuration,
    baseDensity: Density,
    adaptiveDensity: Density,
    isPhoneFlavor: Boolean
): Configuration {
    if (!isPhoneFlavor || adaptiveDensity.density <= 0f || baseDensity.density <= 0f) {
        return baseConfiguration
    }
    val densityChanged = abs(adaptiveDensity.density - baseDensity.density) > 0.0005f
    val fontScaleChanged = abs(adaptiveDensity.fontScale - baseDensity.fontScale) > 0.0005f
    if (!densityChanged && !fontScaleChanged) {
        return baseConfiguration
    }
    val invScale = baseDensity.density / adaptiveDensity.density
    return Configuration(baseConfiguration).apply {
        if (densityChanged) {
            if (screenWidthDp > 0) screenWidthDp = (screenWidthDp * invScale).roundToInt()
            if (screenHeightDp > 0) screenHeightDp = (screenHeightDp * invScale).roundToInt()
            if (smallestScreenWidthDp > 0) smallestScreenWidthDp = (smallestScreenWidthDp * invScale).roundToInt()
            densityDpi = (adaptiveDensity.density * 160f).roundToInt()
        }
        fontScale = adaptiveDensity.fontScale
    }
}

@Composable
fun ConceptMusicTheme(
    darkThemeOverride: Boolean? = null,
    dynamicColorOverride: Boolean? = null,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    ThemeManager.init(context)
    com.concept.music.util.AppLanguageManager.init(context)
    val isEnglishUi by com.concept.music.util.AppLanguageManager.isEnglishUiFlow.collectAsState()
    val mode by ThemeManager.themeMode.collectAsState()
    val dynColor by ThemeManager.dynamicColor.collectAsState()

    val sysDark = isSystemInDarkTheme()
    val isDark = darkThemeOverride ?: when (mode) {
        AppThemeMode.DARK_ABYSS_BLUE -> true
        AppThemeMode.LIGHT_WATERCOLOR -> false
        AppThemeMode.SYSTEM -> sysDark
    }
    val useDynamic = dynamicColorOverride ?: dynColor

    val colorScheme = when {
        useDynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        isDark -> DarkColorScheme
        else -> LightColorScheme
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = context.findActivity()?.window ?: return@SideEffect
            WindowCompat.setDecorFitsSystemWindows(window, false)
            val insetsController = WindowCompat.getInsetsController(window, view)
            val effectiveDark = isDark || getForceDarkBarsCountForWindow(window) > 0
            insetsController.isAppearanceLightStatusBars = !effectiveDark
            insetsController.isAppearanceLightNavigationBars = !effectiveDark
        }
    }

    val baseDensity = LocalDensity.current
    val baseConfiguration = LocalConfiguration.current
    val isPhoneFlavor = !com.concept.music.BuildConfig.IS_TABLET_FLAVOR &&
        !com.concept.music.BuildConfig.IS_CAR_FLAVOR
    val isInMultiWindowMode = remember(baseConfiguration, context, view.isInEditMode) {
        if (view.isInEditMode) {
            false
        } else {
            runCatching { context.findActivity()?.isInMultiWindowMode == true }.getOrDefault(false)
        }
    }
    val shortSidePx = remember(baseConfiguration, baseDensity, context, view.isInEditMode) {
        resolveWindowShortSidePx(
            context = context,
            configuration = baseConfiguration,
            baseDensity = baseDensity,
            isInEditMode = view.isInEditMode
        )
    }
    val adaptiveDensity = remember(baseDensity, shortSidePx, isPhoneFlavor, isInMultiWindowMode) {
        computeAdaptivePhoneDensity(
            baseDensity = baseDensity,
            shortSidePx = shortSidePx,
            isPhoneFlavor = isPhoneFlavor,
            isInMultiWindowMode = isInMultiWindowMode
        )
    }
    val effectiveConfiguration = remember(baseConfiguration, baseDensity, adaptiveDensity, isPhoneFlavor) {
        buildAdaptivePhoneConfiguration(
            baseConfiguration = baseConfiguration,
            baseDensity = baseDensity,
            adaptiveDensity = adaptiveDensity,
            isPhoneFlavor = isPhoneFlavor
        )
    }

    val reducedMotionEnabled = rememberIsReducedMotionEnabled()
    val (sharedScreenActive, sharedPowerSave) = rememberSharedPowerAndScreenState()
    if (!view.isInEditMode && Build.VERSION.SDK_INT >= 35) {
        // 将 Android 15/16 显式帧率票直接绑定至当前绘制中的 AndroidComposeView (LocalView.current)：
        // 动效/滚动绘制期直接绕过 FrameRateCategoryRate {normal=60, high=90} 封顶并零 requestLayout() 稳锁满帧 120Hz，
        // 界面静止无重绘后 100ms/750ms 由系统 ViewRootImpl 自动清除并放行 LTPO 省电。
        LaunchedEffect(view, sharedScreenActive, sharedPowerSave) {
            DisplayRefreshRateVoting.registerActiveComposeView(view)
            var peakHz = DisplayRefreshRateVoting.currentPeakRefreshRateHz()
            if (peakHz < 60f) {
                peakHz = runCatching {
                    val d = view.display ?: context.findActivity()?.display
                    val cur = d?.mode
                    val modes = d?.supportedModes.orEmpty()
                    modes.filter {
                        cur == null || (it.physicalWidth == cur.physicalWidth && it.physicalHeight == cur.physicalHeight)
                    }.maxOfOrNull { it.refreshRate }
                        ?: modes.maxOfOrNull { it.refreshRate }
                        ?: 0f
                }.getOrDefault(0f)
                if (peakHz >= 60f) {
                    DisplayRefreshRateVoting.updatePeakRefreshRateHz(peakHz)
                }
            }
            val targetRate = DisplayRefreshRateVoting.resolveViewRequestedFrameRate(
                enableHighRefresh = sharedScreenActive && !sharedPowerSave,
                bestRefreshRate = peakHz
            )
            DisplayRefreshRateVoting.applyViewRequestedFrameRate(view, targetRate)
        }
    }
    val hostLifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    CompositionLocalProvider(
        androidx.lifecycle.compose.LocalLifecycleOwner provides hostLifecycleOwner,
        LocalDensity provides adaptiveDensity,
        LocalConfiguration provides effectiveConfiguration
    ) {
        val adaptiveInfo = currentConceptAdaptiveInfo()
        CompositionLocalProvider(
            LocalIsDarkTheme provides isDark,
            com.concept.music.util.LocalIsEnglishUi provides isEnglishUi,
            LocalReducedMotionEnabled provides reducedMotionEnabled,
            LocalSharedScreenActiveAndVisible provides sharedScreenActive,
            LocalSharedPowerSaveMode provides sharedPowerSave,
            LocalConceptAdaptiveInfo provides adaptiveInfo,
            androidx.compose.material3.LocalContentColor provides colorScheme.onSurface
        ) {
            MaterialTheme(
                colorScheme = colorScheme,
                typography = Typography,
                shapes = ConceptShapes
            ) {
                CompositionLocalProvider(
                    androidx.compose.material3.LocalContentColor provides colorScheme.onSurface,
                    content = content
                )
            }
        }
    }
}

private val conceptStageBgCache = java.util.concurrent.ConcurrentHashMap<Long, ImageBitmap>()

private fun getOrBakeConceptStageBg(
    isDark: Boolean,
    baseBgArgb: Int,
    isLandscape: Boolean
): ImageBitmap {
    val key = ((baseBgArgb.toLong() and 0xFFFFFFFFL) shl 2) or
        (if (isDark) 2L else 0L) or
        (if (isLandscape) 1L else 0L)
    conceptStageBgCache[key]?.let { return it }
    if (conceptStageBgCache.size > 8) {
        conceptStageBgCache.clear()
    }
    val bmpW = if (isLandscape) 128 else 64
    val bmpH = if (isLandscape) 64 else 128
    val w = bmpW.toFloat()
    val h = bmpH.toFloat()
    val bitmap = android.graphics.Bitmap.createBitmap(bmpW, bmpH, android.graphics.Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    canvas.drawColor(baseBgArgb)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or android.graphics.Paint.DITHER_FLAG)
    if (isDark) {
        paint.shader = android.graphics.RadialGradient(
            w * 0.22f,
            h * 0.10f,
            (w * 0.90f).coerceAtLeast(1f),
            intArrayOf(AbyssalBlueGlowPrimary.copy(alpha = 0.50f).toArgb(), 0x00000000),
            null,
            android.graphics.Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, paint)

        paint.shader = android.graphics.RadialGradient(
            w * 0.82f,
            h * 0.78f,
            (w * 1.05f).coerceAtLeast(1f),
            intArrayOf(AbyssalBlueGlowSecondary.copy(alpha = 0.42f).toArgb(), 0x00000000),
            null,
            android.graphics.Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, paint)
    } else {
        paint.shader = android.graphics.RadialGradient(
            w * 0.18f,
            h * 0.10f,
            (w * 0.90f).coerceAtLeast(1f),
            intArrayOf(WatercolorBlueWash.copy(alpha = 0.28f).toArgb(), 0x00000000),
            null,
            android.graphics.Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, paint)

        paint.shader = android.graphics.RadialGradient(
            w * 0.88f,
            h * 0.36f,
            (w * 0.80f).coerceAtLeast(1f),
            intArrayOf(WatercolorLavenderAccent.copy(alpha = 0.22f).toArgb(), 0x00000000),
            null,
            android.graphics.Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, paint)

        paint.shader = android.graphics.RadialGradient(
            w * 0.32f,
            h * 0.78f,
            (w * 1.04f).coerceAtLeast(1f),
            intArrayOf(
                WatercolorCyanWash.copy(alpha = 0.24f).toArgb(),
                WatercolorPeachAccent.copy(alpha = 0.16f).toArgb(),
                0x00000000
            ),
            floatArrayOf(0f, 0.5f, 1f),
            android.graphics.Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, w, h, paint)
    }
    val finalBitmap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        runCatching { bitmap.copy(android.graphics.Bitmap.Config.HARDWARE, false) }
            .getOrNull()
            ?.also { bitmap.recycle() }
            ?: bitmap
    } else {
        bitmap
    }
    val img = finalBitmap.asImageBitmap()
    conceptStageBgCache[key] = img
    return img
}

/**
 * 在后台 IO 线程预烘焙当前主题的全局舞台渐变 Hardware Bitmap，使 Activity 首帧绘制 `ConceptStageBackground` 0ms 命中缓存。
 */
internal fun prewarmConceptStageBackground(context: Context) {
    if (ThemeManager.dynamicColor.value && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return
    val isDark = ThemeManager.isDarkTheme(context)
    val baseBgArgb = (if (isDark) ConceptBackgroundDark else ConceptBackgroundLight).toArgb()
    val isLandscape = runCatching {
        context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
    }.getOrDefault(com.concept.music.BuildConfig.IS_CAR_FLAVOR)
    getOrBakeConceptStageBg(
        isDark = isDark,
        baseBgArgb = baseBgArgb,
        isLandscape = isLandscape
    )
}

internal class ConceptStageBackgroundMetrics(
    var widthPx: Int = 0,
    var heightPx: Int = 0,
    var isDark: Boolean = true,
    var baseBgArgb: Int = 0,
    var bakedBg: ImageBitmap? = null
)

internal val LocalConceptStageBackgroundMetrics =
    androidx.compose.runtime.staticCompositionLocalOf<ConceptStageBackgroundMetrics?> { null }

/**
 * 按宿主 `ConceptStageBackground` 的完整尺寸在顶栏局部区域裁切绘制同源背景切片：
 * 与下方舞台画布逐像素对齐，既能完整遮挡滚过顶栏后方的列表内容，又彻底消除深浅主题顶栏加深色块。
 */
internal fun DrawScope.drawSeamlessConceptStageTopSlice(
    stageMetrics: ConceptStageBackgroundMetrics?,
    isDark: Boolean,
    baseBgArgb: Int,
    alpha: Float
) {
    val clampedAlpha = alpha.coerceIn(0f, 1f)
    if (clampedAlpha <= 0.005f) return
    val hostW = (stageMetrics?.widthPx?.takeIf { it > 0 } ?: size.width.roundToInt()).coerceAtLeast(1)
    val hostH = (stageMetrics?.heightPx?.takeIf { it > 0 } ?: (size.width * 2f).roundToInt())
        .coerceAtLeast(size.height.roundToInt().coerceAtLeast(1))
    val matchedBg = stageMetrics?.takeIf {
        it.isDark == isDark && it.baseBgArgb == baseBgArgb
    }?.bakedBg
    val bakedBg = matchedBg ?: getOrBakeConceptStageBg(
        isDark = isDark,
        baseBgArgb = baseBgArgb,
        isLandscape = hostW > hostH
    )
    clipRect {
        drawImage(
            image = bakedBg,
            dstSize = IntSize(hostW, hostH),
            alpha = clampedAlpha,
            filterQuality = FilterQuality.Medium
        )
    }
}

/**
 * 全局氛围画布容器（预烘焙 128×256 不可变 GPU Hardware Bitmap + 标准 SrcOver 零批处理打断双线性采样）
 */
@Composable
fun ConceptStageBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit
) {
    val isDark = LocalIsDarkTheme.current
    val baseBg = MaterialTheme.colorScheme.background
    val baseBgArgb = baseBg.toArgb()
    val stageMetrics = remember { ConceptStageBackgroundMetrics() }
    CompositionLocalProvider(LocalConceptStageBackgroundMetrics provides stageMetrics) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .drawWithCache {
                    val dstW = size.width.roundToInt().coerceAtLeast(1)
                    val dstH = size.height.roundToInt().coerceAtLeast(1)
                    val bakedBg = getOrBakeConceptStageBg(
                        isDark = isDark,
                        baseBgArgb = baseBgArgb,
                        isLandscape = dstW > dstH
                    )
                    val dstSize = IntSize(dstW, dstH)
                    stageMetrics.widthPx = dstW
                    stageMetrics.heightPx = dstH
                    stageMetrics.isDark = isDark
                    stageMetrics.baseBgArgb = baseBgArgb
                    stageMetrics.bakedBg = bakedBg
                    onDrawBehind {
                        drawImage(
                            image = bakedBg,
                            dstSize = dstSize,
                            filterQuality = FilterQuality.Medium
                        )
                    }
                },
            content = content
        )
    }
}
