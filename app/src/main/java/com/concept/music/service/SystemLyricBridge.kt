package com.concept.music.service

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.Toast
import com.concept.music.data.model.LyricData
import com.concept.music.data.model.LyricLine
import com.concept.music.data.model.Song
import androidx.compose.ui.graphics.toArgb
import com.concept.music.ui.components.coverPaletteMemoryCache
import com.concept.music.ui.components.extractCoverMeshColors
import com.concept.music.ui.theme.readableOnDarkSurface
import com.concept.music.ui.viewmodel.LyricHighlightTheme
import com.concept.music.ui.viewmodel.PlayMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 桌面悬浮歌词与桌面小组件歌词同步桥接器（全新无框常驻 + 毛玻璃固定锚点 + App 内双向同步架构）：
 * 1. 启动后常驻态仅显示带柔光立体阴影的歌词，无任何背景框；
 * 2. 横向自适应铺满屏幕宽度，锁定水平偏移 `X = 0`，仅允许上下拖动调节高度；
 * 3. 歌词区恒定保留三行空间，短句两行插空垂直居中，长句自然折为三行；
 * 4. 点击歌词唤醒毛玻璃背景框与上方 7 个圆润无框控制按钮，歌词本身垂直坐标零位移；
 * 5. 点击设置按钮平滑向下延展，提供「歌词颜色」与「歌词字号」两项设置，并与 App 内设置双向实时同步。
 */
object SystemLyricBridge {
    private var appContext: Context? = null
    @Volatile
    private var prefs: SharedPreferences? = null
    @Volatile
    private var isInitialized: Boolean = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastLineIndex: Int = -1
    private var lastSongId: String = ""

    @Volatile
    private var screenStateReceiverRegistered: Boolean = false
    @Volatile
    private var screenStateReceiver: android.content.BroadcastReceiver? = null
    @Volatile
    private var externalScreenMonitorActive: Boolean = false
    @Volatile
    internal var isScreenInteractiveCached: Boolean = true
        private set

    internal fun setExternalScreenMonitorActive(context: Context?, active: Boolean) {
        synchronized(this) {
            externalScreenMonitorActive = active
            if (active && screenStateReceiverRegistered && screenStateReceiver != null) {
                val ctx = context?.applicationContext ?: appContext
                if (ctx != null) {
                    runCatching { ctx.unregisterReceiver(screenStateReceiver) }
                }
                screenStateReceiver = null
                screenStateReceiverRegistered = false
            }
        }
    }

    @Volatile
    internal var onScreenInteractiveChangedCallback: ((Boolean) -> Unit)? = null

    private inline fun runOnMainDirectOrPost(crossinline action: () -> Unit) {
        val mainLooper = Looper.getMainLooper()
        if (mainLooper != null && Looper.myLooper() == mainLooper) {
            action()
        } else {
            mainHandler.post { action() }
        }
    }

    internal fun onScreenInteractiveStateChanged(interactive: Boolean) {
        val prev = isScreenInteractiveCached
        isScreenInteractiveCached = interactive
        if (interactive) {
            val st = _state.value
            if (st.floatingCapsuleEnabled) {
                if (overlayView == null && currentSongSnapshot != null) {
                    syncSystemOverlayWindow()
                }
                refreshDynamicCoverColorsIfNeeded(currentSongSnapshot)
            }
        } else {
            val v = overlayView
            if (v != null) {
                runOnMainDirectOrPost { v.cancelScheduledFrameTick() }
            }
        }
        if (prev != interactive) {
            onScreenInteractiveChangedCallback?.invoke(interactive)
        }
    }

    private fun ensureScreenStateMonitorRegistered(context: Context) {
        if (externalScreenMonitorActive || screenStateReceiverRegistered || screenStateReceiver != null) return
        synchronized(this) {
            if (externalScreenMonitorActive || screenStateReceiverRegistered || screenStateReceiver != null) return
            val ctx = context.applicationContext ?: context
            isScreenInteractiveCached = runCatching {
                val pm = ctx.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                pm?.isInteractive ?: true
            }.getOrDefault(true)
            runCatching {
                val filter = android.content.IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_SCREEN_OFF)
                }
                val receiver = object : android.content.BroadcastReceiver() {
                    override fun onReceive(c: Context?, intent: Intent?) {
                        when (intent?.action) {
                            Intent.ACTION_SCREEN_ON -> onScreenInteractiveStateChanged(true)
                            Intent.ACTION_SCREEN_OFF -> onScreenInteractiveStateChanged(false)
                        }
                    }
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ctx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    ctx.registerReceiver(receiver, filter)
                }
                screenStateReceiver = receiver
                screenStateReceiverRegistered = true
            }
        }
    }

    @Volatile
    internal var currentSongSnapshot: Song? = null
    @Volatile
    internal var currentLyricSnapshot: LyricData = LyricData()
    @Volatile
    internal var currentLineIndexSnapshot: Int = -1
    @Volatile
    internal var currentPositionMsSnapshot: Long = 0L
    @Volatile
    internal var lastPositionSyncRealtimeMs: Long = 0L
    @Volatile
    internal var isPlayingSnapshot: Boolean = false
    @Volatile
    internal var playbackSpeedSnapshot: Float = 1.0f
    @Volatile
    internal var playModeSnapshot: PlayMode = PlayMode.REPEAT_ALL

    // 播放与双向设置同步回调
    var onTogglePlayCallback: (() -> Unit)? = null
    var onPreviousCallback: (() -> Unit)? = null
    var onNextCallback: (() -> Unit)? = null
    var onCyclePlayModeCallback: (() -> Unit)? = null
    var onDesktopColorChangedCallback: ((LyricHighlightTheme) -> Unit)? = null
    var onDesktopFontSizeChangedCallback: ((Float) -> Unit)? = null
    var onDesktopLyricNotificationStateChanged: (() -> Unit)? = null

    private var windowManager: WindowManager? = null
    @Volatile
    private var overlayView: NativeDesktopLyricView? = null
    private var overlayParams: WindowManager.LayoutParams? = null

    private const val COVER_EXTRACT_FAIL_COOLDOWN_MS = 60_000L
    private val coverExtractScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var coverExtractJob: Job? = null
    @Volatile
    private var lastExtractedCoverUrl: String = ""
    @Volatile
    private var inFlightCoverUrl: String = ""
    @Volatile
    private var failedCoverUrl: String = ""
    @Volatile
    private var failedCoverAtMs: Long = 0L
    @Volatile
    private var dynamicCoverAccentEnabledSnapshot: Boolean = true
    @Volatile
    private var lastKnownCoverPalette: com.concept.music.ui.components.CoverExtractedPalette? = null

    private val _state = MutableStateFlow(SystemLyricState())
    val state = _state.asStateFlow()

    fun initAsync(context: Context, onReady: (() -> Unit)? = null) {
        val ctx = context.applicationContext ?: context
        if (isInitialized && screenStateReceiverRegistered) {
            appContext = ctx
            onReady?.invoke()
            return
        }
        coverExtractScope.launch {
            runCatching { init(ctx) }
            onReady?.invoke()
        }
    }

    fun init(context: Context) {
        val ctx = context.applicationContext ?: context
        appContext = ctx
        if (isInitialized && screenStateReceiverRegistered) return
        ensureScreenStateMonitorRegistered(ctx)
        if (isInitialized) return
        synchronized(this) {
            if (isInitialized) return
            val p = ctx.getSharedPreferences("concept_system_lyric", Context.MODE_PRIVATE)
            prefs = p
            val (manualOffset, effectiveOffset) = computePersistedBackgroundEffectiveOffset(ctx)
            manualLyricOffsetMsSnapshot = manualOffset
            lyricOffsetMsSnapshot = effectiveOffset
            // 仅在持久化键不存在（新用户）时默认封面随动；老用户既有保存值（如 ICE_BLUE）严格保留绝不强迁
            val savedSchemeName = p.getString("desktop_color_scheme", null)
            val playerPrefs = ctx.getSharedPreferences("concept_player_prefs", Context.MODE_PRIVATE)
            dynamicCoverAccentEnabledSnapshot = playerPrefs.getBoolean("dynamic_cover_accent_enabled", true)
            val modeName = p.getString("desktop_line_mode", DesktopLyricLineMode.DUAL_BILINGUAL.name)
                ?: DesktopLyricLineMode.DUAL_BILINGUAL.name

            val persistedEnabled = p.getBoolean("floating_capsule_enabled", false)
            val initialEnabled = persistedEnabled &&
                AppPermissionManager.isPermissionEnabled(AppPermissionType.SYSTEM_OVERLAY) &&
                canDrawSystemOverlays(ctx)
            val initialLocked = initialEnabled && p.getBoolean("floating_capsule_locked", false)

            _state.update { cur ->
                cur.copy(
                    floatingCapsuleEnabled = initialEnabled,
                    floatingCapsuleLocked = initialLocked,
                    systemOverlayActive = false,
                    desktopColorScheme = DesktopLyricColorScheme.fromPersistedName(savedSchemeName),
                    desktopLineMode = runCatching { DesktopLyricLineMode.valueOf(modeName) }
                        .getOrDefault(DesktopLyricLineMode.DUAL_BILINGUAL),
                    desktopFontSize = p.getFloat("desktop_font_size", 20f).coerceIn(15f, 26f),
                    desktopWidthFraction = 1.0f,
                    desktopBgAlpha = p.getFloat("desktop_bg_alpha", 0.68f).coerceIn(0f, 0.96f),
                    desktopAlignment = p.getInt("desktop_alignment", 0).coerceIn(0, 1),
                    desktopShowTranslation = p.getBoolean("desktop_show_translation", true),
                    savedOffsetX = 0f,
                    savedOffsetY = p.getFloat("desktop_offset_y", 140f)
                )
            }
            if (persistedEnabled && !initialEnabled) {
                p.edit()
                    .putBoolean("floating_capsule_enabled", false)
                    .putBoolean("floating_capsule_locked", false)
                    .apply()
            }
            isInitialized = true
        }
        syncSystemOverlayWindow()
    }

    fun canDrawSystemOverlays(context: Context? = appContext): Boolean {
        val ctx = context ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching { Settings.canDrawOverlays(ctx) }.getOrDefault(false)
        } else {
            true
        }
    }

    fun requestOverlayPermissionIfNeeded(context: Context): Boolean {
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.SYSTEM_OVERLAY)) {
            Toast.makeText(
                context,
                "已在权限管理中关闭「跨应用全局悬浮窗（桌面歌词）」权限，请先在设置-权限管理中开启",
                Toast.LENGTH_SHORT
            ).show()
            return false
        }
        if (canDrawSystemOverlays(context)) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${context.packageName}")
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                Toast.makeText(
                    context,
                    "请开启「显示在其他应用上层」权限，即可在桌面与任意应用上方常驻显示桌面歌词",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        return false
    }

    fun toggleDesktopLyricWithPermissionCheck(context: Context) {
        init(context)
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.SYSTEM_OVERLAY)) {
            setFloatingCapsuleEnabled(false)
            Toast.makeText(
                context,
                "已在权限管理中关闭「跨应用全局悬浮窗（桌面歌词）」权限，请先前往设置-权限管理开启",
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        // 若当前桌面歌词已开启且处于锁定态，在 App 内点击桌面歌词按钮优先为其解锁，再点则关闭
        if (_state.value.floatingCapsuleEnabled && _state.value.floatingCapsuleLocked) {
            setFloatingCapsuleLocked(false)
            Toast.makeText(context, "桌面歌词已解锁", Toast.LENGTH_SHORT).show()
            return
        }
        val nextEnabled = !_state.value.floatingCapsuleEnabled
        if (nextEnabled) {
            PlaybackCoordinator.ensureDesktopLyricSongSnapshot(context)
            if (!canDrawSystemOverlays(context)) {
                requestOverlayPermissionIfNeeded(context)
                return
            }
        }
        setFloatingCapsuleEnabled(nextEnabled)
        val msg = if (nextEnabled) "已开启桌面歌词" else "已关闭桌面歌词"
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }

    /**
     * 供系统媒体通知栏、锁屏卡片、控制中心与 OPPO ColorOS 流体云（Fluid Cloud）/ 灵动岛统一调用的
     * 「桌面歌词 / 解锁」合并动作（右下角槽位）：
     * - 当桌面歌词已开启且已锁定：仅执行解锁（按钮图标自动恢复为桌面歌词样式）；
     * - 其余未锁定状态（未开启或已开启未锁定）：执行桌面歌词常规开关切换。
     */
    fun handleNotificationDesktopLyricOrUnlock(context: Context) {
        init(context)
        val cur = _state.value
        if (cur.floatingCapsuleEnabled && cur.floatingCapsuleLocked) {
            setFloatingCapsuleLocked(false)
            Toast.makeText(context, "桌面歌词已解锁", Toast.LENGTH_SHORT).show()
            return
        }
        handleNotificationToggleDesktopLyric(context)
    }

    /**
     * 供系统媒体通知栏与 OPPO ColorOS 流体云（Fluid Cloud）/ 灵动岛直接调用的「桌面歌词开关」动作：
     * 支持 App 置于后台时一键快捷开启或关闭桌面歌词。
     */
    fun handleNotificationToggleDesktopLyric(context: Context) {
        init(context)
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.SYSTEM_OVERLAY)) {
            setFloatingCapsuleEnabled(false)
            Toast.makeText(
                context,
                "已在权限管理中关闭「全局悬浮窗（桌面歌词）」权限，请先在设置中开启",
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        val nextEnabled = !_state.value.floatingCapsuleEnabled
        if (nextEnabled) {
            PlaybackCoordinator.ensureDesktopLyricSongSnapshot(context)
            if (!canDrawSystemOverlays(context)) {
                requestOverlayPermissionIfNeeded(context)
                return
            }
            setFloatingCapsuleLocked(false)
            setFloatingCapsuleEnabled(true)
            Toast.makeText(context, "已开启桌面歌词", Toast.LENGTH_SHORT).show()
        } else {
            setFloatingCapsuleEnabled(false)
            Toast.makeText(context, "已关闭桌面歌词", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * 供系统媒体通知栏与 OPPO ColorOS 流体云（Fluid Cloud）/ 灵动岛直接调用的「桌面歌词锁定/解锁」动作：
     * - 若桌面歌词已锁定，点击立即解锁；
     * - 若桌面歌词未锁定，点击立即锁定并开启触摸穿透（屏幕上不留任何锁定图标，完全由通知栏/流体云控制解锁）；
     * - 若桌面歌词尚未开启，点击则直接开启并锁定桌面歌词。
     */
    fun handleNotificationToggleLock(context: Context) {
        init(context)
        if (!AppPermissionManager.isPermissionEnabled(AppPermissionType.SYSTEM_OVERLAY)) {
            Toast.makeText(
                context,
                "已在权限管理中关闭「全局悬浮窗（桌面歌词）」权限，请先在设置中开启",
                Toast.LENGTH_SHORT
            ).show()
            return
        }
        val cur = _state.value
        if (!cur.floatingCapsuleEnabled) {
            PlaybackCoordinator.ensureDesktopLyricSongSnapshot(context)
            if (!canDrawSystemOverlays(context)) {
                requestOverlayPermissionIfNeeded(context)
                return
            }
            setFloatingCapsuleEnabled(true)
            setFloatingCapsuleLocked(true)
            Toast.makeText(context, "已开启并锁定桌面歌词，可在通知栏或流体云中解锁", Toast.LENGTH_SHORT).show()
        } else if (cur.floatingCapsuleLocked) {
            setFloatingCapsuleLocked(false)
            Toast.makeText(context, "桌面歌词已解锁", Toast.LENGTH_SHORT).show()
        } else {
            setFloatingCapsuleLocked(true)
            Toast.makeText(context, "桌面歌词已锁定，可在通知栏或流体云中解锁", Toast.LENGTH_SHORT).show()
        }
    }

    /**
     * 当 App 处于后台时由 `PlaybackService` 定时推送实时播放进度，确保后台开启桌面歌词时逐字动效与换行持续运行
     */
    internal fun isScreenInteractive(context: Context? = appContext): Boolean {
        val ctx = context ?: return isScreenInteractiveCached
        if (!externalScreenMonitorActive && !screenStateReceiverRegistered) {
            ensureScreenStateMonitorRegistered(ctx)
        }
        return isScreenInteractiveCached
    }

    @Volatile
    var manualLyricOffsetMsSnapshot: Long = 0L

    @Volatile
    var lyricOffsetMsSnapshot: Long = 0L

    internal fun computePersistedBackgroundEffectiveOffset(context: Context): Pair<Long, Long> {
        val playerPrefs = context.getSharedPreferences("concept_player_prefs", Context.MODE_PRIVATE)
        val manualOffset = playerPrefs.getLong("lyric_offset_ms", 0L).coerceIn(-10_000L, 10_000L)
        val hwAllowed = AppPermissionManager.isPermissionEnabled(AppPermissionType.AUDIO_HARDWARE)
        val car = CarSessionManager.state.value
        val isCarActive = CarSessionManager.isPhoneCarFeatureSupported() && car.isCarModeActive
        val btEnabled = playerPrefs.getBoolean("bluetooth_lyric_offset_enabled", false)
        val btOffset = playerPrefs.getLong("bluetooth_lyric_offset_ms", -200L).coerceIn(-5_000L, 5_000L)
        val deviceOffset = when {
            !hwAllowed -> 0L
            isCarActive -> car.carLyricOffsetMs.coerceIn(
                CarSessionManager.CAR_LYRIC_OFFSET_MIN_MS,
                CarSessionManager.CAR_LYRIC_OFFSET_MAX_MS
            )
            btEnabled && PlaybackService.isBluetoothAudioOutputConnected -> btOffset
            else -> 0L
        }
        val effective = (manualOffset + deviceOffset).coerceIn(-10_000L, 10_000L)
        return manualOffset to effective
    }

    fun refreshBackgroundEffectiveOffset(context: Context? = appContext) {
        val ctx = context ?: return
        if (PlaybackCoordinator.onTogglePlayDelegate != null) return
        val (manual, effective) = computePersistedBackgroundEffectiveOffset(ctx)
        manualLyricOffsetMsSnapshot = manual
        lyricOffsetMsSnapshot = effective
    }

    fun onEffectiveLyricOffsetUpdated(rawPositionMs: Long) {
        val adjusted = (rawPositionMs + lyricOffsetMsSnapshot).coerceAtLeast(0L)
        currentPositionMsSnapshot = adjusted
        lastPositionSyncRealtimeMs = runCatching { android.os.SystemClock.elapsedRealtime() }.getOrDefault(0L)
        val lyric = currentLyricSnapshot
        if (lyric.lines.isNotEmpty()) {
            val idx = lyric.getLineIndexAt(adjusted)
            if (idx >= 0) {
                currentLineIndexSnapshot = idx
            }
        }
        if (_state.value.floatingCapsuleEnabled && isScreenInteractive()) {
            mainHandler.post {
                overlayView?.onPlaybackUpdated()
            }
        }
    }

    fun syncProgressFromService(positionMs: Long, isPlaying: Boolean) {
        currentPositionMsSnapshot = (positionMs + lyricOffsetMsSnapshot).coerceAtLeast(0L)
        lastPositionSyncRealtimeMs = android.os.SystemClock.elapsedRealtime()
        val playStateChanged = isPlayingSnapshot != isPlaying
        isPlayingSnapshot = isPlaying
        val lyric = currentLyricSnapshot
        if (lyric.lines.isNotEmpty()) {
            val idx = lyric.getLineIndexAt(currentPositionMsSnapshot)
            if (idx >= 0) {
                currentLineIndexSnapshot = idx
            }
        }
        val st = _state.value
        if (!st.floatingCapsuleEnabled || !isScreenInteractive()) return
        // 仅在悬浮窗已挂载或关键播放态切换时刷新，彻底消除无权限时每 160ms 高频跨进程 canDrawOverlays() Binder IPC
        val mountedView = overlayView
        if (mountedView != null) {
            runOnMainDirectOrPost {
                if (currentSongSnapshot == null) {
                    syncSystemOverlayWindow()
                } else {
                    overlayView?.onPlaybackUpdated()
                }
            }
        } else if (playStateChanged && isPlaying && currentSongSnapshot != null) {
            runOnMainDirectOrPost {
                syncSystemOverlayWindow()
            }
        }
    }

    fun onHostResumed(context: Context) {
        appContext = context.applicationContext
        if (_state.value.floatingCapsuleEnabled || overlayView != null || _state.value.systemOverlayActive) {
            syncSystemOverlayWindow()
        }
    }

    fun updatePlaybackSnapshot(
        song: Song?,
        lyricData: LyricData,
        currentLyricIndex: Int,
        currentPositionMs: Long,
        isPlaying: Boolean,
        playMode: PlayMode = playModeSnapshot,
        onTogglePlay: (() -> Unit)? = null,
        onPrevious: (() -> Unit)? = null,
        onNext: (() -> Unit)? = null,
        onCyclePlayMode: (() -> Unit)? = null
    ) {
        val songChanged = currentSongSnapshot?.id != song?.id || currentSongSnapshot?.coverUrl != song?.coverUrl
        currentSongSnapshot = song
        currentLyricSnapshot = lyricData
        currentLineIndexSnapshot = currentLyricIndex
        currentPositionMsSnapshot = currentPositionMs
        lastPositionSyncRealtimeMs = android.os.SystemClock.elapsedRealtime()
        isPlayingSnapshot = isPlaying
        playModeSnapshot = playMode
        if (onTogglePlay != null) onTogglePlayCallback = onTogglePlay
        if (onPrevious != null) onPreviousCallback = onPrevious
        if (onNext != null) onNextCallback = onNext
        if (onCyclePlayMode != null) onCyclePlayModeCallback = onCyclePlayMode

        val st = _state.value
        if (st.floatingCapsuleEnabled) {
            if (isScreenInteractive()) {
                if (st.desktopColorScheme == DesktopLyricColorScheme.DYNAMIC_COVER &&
                    (songChanged || lastExtractedCoverUrl != song?.coverUrl?.trim().orEmpty())
                ) {
                    refreshDynamicCoverColorsIfNeeded(song)
                }
                val mounted = overlayView != null
                if (mounted || songChanged || song == null) {
                    runOnMainDirectOrPost {
                        if (song == null || (songChanged && overlayView == null)) {
                            syncSystemOverlayWindow()
                        }
                        overlayView?.onPlaybackUpdated()
                    }
                }
            }
        } else if (overlayView != null || st.systemOverlayActive) {
            syncSystemOverlayWindow()
        }
    }

    /**
     * 联动 App 内「智能动态取色」总开关：关闭时封面随动立即优雅回落经典冰蓝，开启时立即重算当前封面 OKLCH 高可读色。
     */
    fun setDynamicCoverAccentEnabled(enabled: Boolean) {
        if (dynamicCoverAccentEnabledSnapshot == enabled) return
        dynamicCoverAccentEnabledSnapshot = enabled
        val curUrl = currentSongSnapshot?.coverUrl?.trim().orEmpty()
        if (!enabled) {
            applyResolvedDynamicColors(
                resolved = resolveDesktopLyricOklabColors(palette = null, dynamicCoverAccentEnabled = false),
                coverUrl = null
            )
        } else {
            val cached = lastKnownCoverPalette?.takeIf { lastExtractedCoverUrl == curUrl && curUrl.isNotBlank() }
            if (cached != null) {
                applyResolvedDynamicColors(
                    resolved = resolveDesktopLyricOklabColors(palette = cached, dynamicCoverAccentEnabled = true),
                    coverUrl = curUrl
                )
            } else {
                refreshDynamicCoverColorsIfNeeded(currentSongSnapshot)
            }
        }
    }

    /**
     * 由 `NowPlayingSheet`（严格携带封面 URL 快照校验）或后台提取器推送最新 `CoverExtractedPalette`，
     * 统一经 `resolveDesktopLyricOklabColors` 校准为桌面高饱和中亮悬浮色与 HUD 底韵，
     * 绝不接受与当前歌曲封面 URL 失配的旧色板，彻底根除 `lastExtractedCoverUrl` 缓存投毒。
     */
    internal fun updateDynamicCoverPalette(
        palette: com.concept.music.ui.components.CoverExtractedPalette?,
        coverUrl: String?,
        dynamicCoverAccentEnabled: Boolean = dynamicCoverAccentEnabledSnapshot
    ) {
        dynamicCoverAccentEnabledSnapshot = dynamicCoverAccentEnabled
        val trimmedUrl = coverUrl?.trim().orEmpty()
        val currentUrl = currentSongSnapshot?.coverUrl?.trim().orEmpty()
        // 严格防投毒守卫：若传入了有效 URL 但已不再匹配当前歌曲，直接丢弃绝不污染 lastExtractedCoverUrl
        if (trimmedUrl.isNotEmpty() && currentUrl.isNotEmpty() && trimmedUrl != currentUrl) {
            return
        }
        if (palette != null && trimmedUrl.isNotEmpty()) {
            lastKnownCoverPalette = palette
            lastExtractedCoverUrl = trimmedUrl
        } else if (trimmedUrl.isEmpty()) {
            lastKnownCoverPalette = null
            lastExtractedCoverUrl = ""
        }
        val resolved = resolveDesktopLyricOklabColors(
            palette = palette,
            dynamicCoverAccentEnabled = dynamicCoverAccentEnabled
        )
        applyResolvedDynamicColors(resolved = resolved, coverUrl = trimmedUrl.takeIf { palette != null && it.isNotEmpty() })
    }

    private fun applyResolvedDynamicColors(
        resolved: DesktopLyricDynamicColors,
        coverUrl: String?
    ) {
        if (!coverUrl.isNullOrBlank()) {
            lastExtractedCoverUrl = coverUrl
        }
        var changed = false
        _state.update { cur ->
            if (cur.dynamicCoverPrimaryHex != resolved.playedStartHex ||
                cur.dynamicCoverSecondaryHex != resolved.playedEndHex ||
                cur.dynamicCoverUnplayedHex != resolved.unplayedHex ||
                abs(cur.dynamicCoverUnplayedAlpha - resolved.unplayedAlpha) > 0.005f ||
                cur.dynamicCoverHudTopHex != resolved.hudTopHex ||
                cur.dynamicCoverHudBottomHex != resolved.hudBottomHex ||
                cur.dynamicCoverIsMonochrome != resolved.isMonochrome
            ) {
                changed = true
                cur.copy(
                    dynamicCoverPrimaryHex = resolved.playedStartHex,
                    dynamicCoverSecondaryHex = resolved.playedEndHex,
                    dynamicCoverUnplayedHex = resolved.unplayedHex,
                    dynamicCoverUnplayedAlpha = resolved.unplayedAlpha,
                    dynamicCoverHudTopHex = resolved.hudTopHex,
                    dynamicCoverHudBottomHex = resolved.hudBottomHex,
                    dynamicCoverIsMonochrome = resolved.isMonochrome
                )
            } else {
                cur
            }
        }
        if (changed && overlayView != null) {
            runOnMainDirectOrPost {
                overlayView?.postInvalidateOnAnimation()
            }
        }
    }

    /**
     * 兼容保留直接十六进制色值入口（测试或外部轻量调用）。
     */
    fun updateDynamicCoverColors(
        primaryHex: Long,
        secondaryHex: Long,
        coverUrl: String? = null
    ) {
        val normPrimary = (primaryHex and 0x00FFFFFFL) or 0xFF000000L
        val normSecondary = (secondaryHex and 0x00FFFFFFL) or 0xFF000000L
        if (!coverUrl.isNullOrBlank()) {
            lastExtractedCoverUrl = coverUrl
        }
        var changed = false
        _state.update { cur ->
            if (cur.dynamicCoverPrimaryHex != normPrimary || cur.dynamicCoverSecondaryHex != normSecondary) {
                changed = true
                cur.copy(
                    dynamicCoverPrimaryHex = normPrimary,
                    dynamicCoverSecondaryHex = normSecondary
                )
            } else {
                cur
            }
        }
        if (changed && overlayView != null) {
            runOnMainDirectOrPost {
                overlayView?.postInvalidateOnAnimation()
            }
        }
    }

    private fun refreshDynamicCoverColorsIfNeeded(song: Song?) {
        val coverUrl = song?.coverUrl?.trim().orEmpty()
        if (!dynamicCoverAccentEnabledSnapshot) {
            applyResolvedDynamicColors(
                resolved = resolveDesktopLyricOklabColors(palette = null, dynamicCoverAccentEnabled = false),
                coverUrl = null
            )
            return
        }
        if (coverUrl.isBlank()) {
            inFlightCoverUrl = ""
            failedCoverUrl = ""
            failedCoverAtMs = 0L
            coverExtractJob?.cancel()
            coverExtractJob = null
            if (lastExtractedCoverUrl.isNotEmpty() || lastKnownCoverPalette != null) {
                lastExtractedCoverUrl = ""
                lastKnownCoverPalette = null
                applyResolvedDynamicColors(
                    resolved = resolveDesktopLyricOklabColors(palette = null, dynamicCoverAccentEnabled = true),
                    coverUrl = null
                )
            }
            return
        }
        val st = _state.value
        if (!st.floatingCapsuleEnabled ||
            !isScreenInteractive() ||
            st.desktopColorScheme != DesktopLyricColorScheme.DYNAMIC_COVER
        ) {
            return
        }
        if (coverUrl == lastExtractedCoverUrl || coverUrl == inFlightCoverUrl) return
        if (coverUrl == failedCoverUrl &&
            (System.currentTimeMillis() - failedCoverAtMs) in 0L..COVER_EXTRACT_FAIL_COOLDOWN_MS
        ) {
            return
        }
        // 1. 优先命中内存调色板缓存，0ms 同步通过 OKLCH 高饱和中亮引擎校准
        val normalizedThumb = com.concept.music.ui.components.normalizeKugouThumbUrl(coverUrl, "150").ifBlank { coverUrl }
        val cachedPalette = coverPaletteMemoryCache[normalizedThumb] ?: coverPaletteMemoryCache[coverUrl]
        cachedPalette?.let { cached ->
            failedCoverUrl = ""
            failedCoverAtMs = 0L
            updateDynamicCoverPalette(cached, coverUrl = coverUrl, dynamicCoverAccentEnabled = dynamicCoverAccentEnabledSnapshot)
            return
        }
        val ctx = appContext ?: return
        coverExtractJob?.cancel()
        inFlightCoverUrl = coverUrl
        coverExtractJob = coverExtractScope.launch {
            var completedNormally = false
            val extractedPalette: com.concept.music.ui.components.CoverExtractedPalette? = try {
                extractCoverMeshColors(ctx, coverUrl).also {
                    completedNormally = true
                }
            } finally {
                if (inFlightCoverUrl == coverUrl) {
                    inFlightCoverUrl = ""
                }
            }
            if (extractedPalette == null) {
                if (completedNormally) {
                    failedCoverUrl = coverUrl
                    failedCoverAtMs = System.currentTimeMillis()
                }
                return@launch
            }
            if (failedCoverUrl == coverUrl) {
                failedCoverUrl = ""
                failedCoverAtMs = 0L
            }
            if (currentSongSnapshot?.coverUrl?.trim() == coverUrl) {
                updateDynamicCoverPalette(
                    palette = extractedPalette,
                    coverUrl = coverUrl,
                    dynamicCoverAccentEnabled = dynamicCoverAccentEnabledSnapshot
                )
            }
        }
    }

    /**
     * 当 App 内修改了歌词高亮配色、字号、译文显示或播放模式时，单向同步至桌面歌词（不触发反向回环）
     */
    fun syncFromAppSettings(
        highlightTheme: LyricHighlightTheme? = null,
        inAppLyricFontSize: Float? = null,
        appLyricFontSize: Float? = null,
        showTranslation: Boolean? = null,
        playMode: PlayMode? = null
    ) {
        if (playMode != null) {
            playModeSnapshot = playMode
        }
        val mappedScheme = highlightTheme?.let { DesktopLyricColorScheme.fromHighlightTheme(it) }
        val effectiveFontSize = inAppLyricFontSize ?: appLyricFontSize
        val mappedSize = effectiveFontSize?.let { (it - 4f).coerceIn(15f, 26f) }

        var schemeToSave: DesktopLyricColorScheme? = null
        var sizeToSave: Float? = null
        var transToSave: Boolean? = null

        _state.update { cur ->
            var next = cur
            if (mappedScheme != null && next.desktopColorScheme != mappedScheme) {
                next = next.copy(desktopColorScheme = mappedScheme)
                schemeToSave = mappedScheme
            } else {
                schemeToSave = null
            }
            if (mappedSize != null && abs(next.desktopFontSize - mappedSize) >= 0.4f) {
                next = next.copy(desktopFontSize = mappedSize)
                sizeToSave = mappedSize
            } else {
                sizeToSave = null
            }
            if (showTranslation != null && next.desktopShowTranslation != showTranslation) {
                next = next.copy(desktopShowTranslation = showTranslation)
                transToSave = showTranslation
            } else {
                transToSave = null
            }
            next
        }
        if (schemeToSave != null || sizeToSave != null || transToSave != null) {
            prefs?.edit()?.apply {
                schemeToSave?.let { putString("desktop_color_scheme", it.name) }
                sizeToSave?.let { putFloat("desktop_font_size", it) }
                transToSave?.let { putBoolean("desktop_show_translation", it) }
            }?.apply()
        }
        refreshDynamicCoverColorsIfNeeded(currentSongSnapshot)
        if (overlayView != null) {
            runOnMainDirectOrPost {
                overlayView?.requestLayout()
                overlayView?.invalidate()
            }
        }
    }

    fun setFloatingCapsuleEnabled(enabled: Boolean) {
        val ctx = appContext
        val hasSystemOverlayPerm = ctx == null || canDrawSystemOverlays(ctx)
        val effectiveEnabled = enabled &&
            AppPermissionManager.isPermissionEnabled(AppPermissionType.SYSTEM_OVERLAY) &&
            hasSystemOverlayPerm
        var savedEnabled = effectiveEnabled
        var savedLocked = false
        // 关闭桌面歌词时自动重置锁定状态，避免下次开启时仍处于不可点击的锁定穿透态
        _state.update { cur ->
            val nextLocked = if (!effectiveEnabled) false else cur.floatingCapsuleLocked
            savedEnabled = effectiveEnabled
            savedLocked = nextLocked
            cur.copy(
                floatingCapsuleEnabled = effectiveEnabled,
                floatingCapsuleLocked = nextLocked
            )
        }
        prefs?.edit()
            ?.putBoolean("floating_capsule_enabled", savedEnabled)
            ?.putBoolean("floating_capsule_locked", savedLocked)
            ?.apply()
        syncSystemOverlayWindow()
        if (savedEnabled) {
            refreshDynamicCoverColorsIfNeeded(currentSongSnapshot)
        }
        onDesktopLyricNotificationStateChanged?.invoke()
        PlaybackService.refreshMediaNotificationCustomLayout()
    }

    fun setFloatingCapsuleLocked(locked: Boolean) {
        _state.update { it.copy(floatingCapsuleLocked = locked) }
        prefs?.edit()?.putBoolean("floating_capsule_locked", locked)?.apply()
        mainHandler.post {
            if (locked) {
                overlayView?.collapseHudOnLock()
            }
            applyOverlayLockFlags()
            overlayView?.invalidate()
        }
        onDesktopLyricNotificationStateChanged?.invoke()
        PlaybackService.refreshMediaNotificationCustomLayout()
    }

    fun setDesktopColorScheme(scheme: DesktopLyricColorScheme, syncToApp: Boolean = true) {
        _state.update { it.copy(desktopColorScheme = scheme) }
        prefs?.edit()?.putString("desktop_color_scheme", scheme.name)?.apply()
        if (syncToApp) {
            onDesktopColorChangedCallback?.invoke(scheme.toHighlightTheme())
        }
        if (scheme == DesktopLyricColorScheme.DYNAMIC_COVER) {
            refreshDynamicCoverColorsIfNeeded(currentSongSnapshot)
        }
        if (overlayView != null) {
            runOnMainDirectOrPost { overlayView?.invalidate() }
        }
    }

    fun setDesktopFontSize(sizeSp: Float, syncToApp: Boolean = true) {
        val clamped = sizeSp.coerceIn(15f, 26f)
        _state.update { it.copy(desktopFontSize = clamped) }
        prefs?.edit()?.putFloat("desktop_font_size", clamped)?.apply()
        if (syncToApp) {
            onDesktopFontSizeChangedCallback?.invoke((clamped + 4f).coerceIn(18f, 34f))
        }
        mainHandler.post {
            overlayView?.requestLayout()
            overlayView?.invalidate()
        }
    }

    @Deprecated("桌面歌词现已采用自适应全宽/平板半宽布局，宽度比例持久化键已废弃")
    fun setDesktopWidthFraction(context: Context, fraction: Float) = setDesktopWidthFraction(fraction)

    @Deprecated("桌面歌词现已采用自适应全宽/平板半宽布局，宽度比例持久化键已废弃")
    fun setDesktopWidthFraction(@Suppress("UNUSED_PARAMETER") fraction: Float) {
        // 兼容保留旧签名：不再写入废弃的 desktop_width_fraction 持久化键或篡改恒定全宽比例 1.0f
        mainHandler.post {
            updateSystemWindowWidth()
            overlayView?.requestLayout()
            overlayView?.invalidate()
        }
    }

    fun saveDesktopPosition(offsetX: Float, offsetY: Float) {
        // 水平方向始终锁定为 0f（全宽居中），仅持久化垂直高度 Y
        _state.update { it.copy(savedOffsetX = 0f, savedOffsetY = offsetY) }
        prefs?.edit()
            ?.putFloat("desktop_offset_x", 0f)
            ?.putFloat("desktop_offset_y", offsetY)
            ?.apply()
    }

    fun onLyricLineUpdated(
        context: Context,
        song: Song?,
        lineIndex: Int,
        line: LyricLine?,
        isPlaying: Boolean
    ) {
        if (song == null || !isPlaying || line == null || line.text.isBlank()) {
            return
        }
        if (song.id == lastSongId && lineIndex == lastLineIndex) {
            return
        }
        lastSongId = song.id
        lastLineIndex = lineIndex

        val cleanText = line.text.trim()
        val lines = currentLyricSnapshot.lines
        val prevText = lines.getOrNull(lineIndex - 1)?.text?.trim().orEmpty()
        val nextText = lines.getOrNull(lineIndex + 1)?.text?.trim().orEmpty()
        val translationText = line.translation?.trim().orEmpty()
        ConceptMusicWidgetUpdater.updateLyricLine(
            context = context,
            songTitle = song.title,
            artist = song.artist,
            prevLyricLine = prevText,
            lyricLine = cleanText,
            nextLyricLine = nextText,
            isPlaying = isPlaying,
            lyricTranslation = translationText
        )
    }

    // =========================================================================
    // 桌面歌词系统级悬浮窗生命周期管理（全屏满宽 + 锁定 X=0 + 毛玻璃模糊）
    // =========================================================================

    private fun syncSystemOverlayWindow() {
        val ctx = appContext ?: return
        mainHandler.post {
            val st = _state.value
            val canOverlay = canDrawSystemOverlays(ctx)
            val shouldShow = st.floatingCapsuleEnabled && canOverlay && currentSongSnapshot != null
            if (!shouldShow) {
                removeSystemOverlayViews()
                if (st.floatingCapsuleEnabled && !canOverlay) {
                    _state.update {
                        it.copy(
                            floatingCapsuleEnabled = false,
                            floatingCapsuleLocked = false,
                            systemOverlayActive = false
                        )
                    }
                    prefs?.edit()
                        ?.putBoolean("floating_capsule_enabled", false)
                        ?.putBoolean("floating_capsule_locked", false)
                        ?.apply()
                    onDesktopLyricNotificationStateChanged?.invoke()
                    PlaybackService.refreshMediaNotificationCustomLayout()
                } else if (st.systemOverlayActive) {
                    _state.update { it.copy(systemOverlayActive = false) }
                }
                return@post
            }

            if (overlayView != null) {
                if (!_state.value.systemOverlayActive) {
                    _state.update { it.copy(systemOverlayActive = true) }
                }
                applyOverlayLockFlags()
                overlayView?.invalidate()
                return@post
            }

            runCatching {
                val wm = (ctx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager) ?: return@runCatching
                windowManager = wm
                val dm = ctx.resources.displayMetrics
                val rawScreenW = dm.widthPixels.coerceAtLeast(720)
                // 平板版桌面歌词不再横向占满整屏，缩短为屏幕一半长度 (50%) 并水平居中
                val screenW = if (com.concept.music.BuildConfig.IS_TABLET_FLAVOR) {
                    (rawScreenW * 0.5f).roundToInt().coerceAtLeast(360)
                } else {
                    rawScreenW
                }
                val screenH = dm.heightPixels.coerceAtLeast(1280)

                val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                } else {
                    @Suppress("DEPRECATION")
                    WindowManager.LayoutParams.TYPE_PHONE
                }

                val baseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

                val effectiveFlags = if (st.floatingCapsuleLocked) {
                    baseFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                } else {
                    baseFlags
                }

                val initialY = st.savedOffsetY.roundToInt().coerceIn(48, (screenH - 260).coerceAtLeast(100))

                // 横向自适应占满屏幕宽度，X 恒定为 0，禁止左右偏移
                val lp = WindowManager.LayoutParams(
                    screenW,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    windowType,
                    effectiveFlags,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    x = 0
                    y = initialY
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }

                val view = NativeDesktopLyricView(
                    context = ctx,
                    onVerticalDragDelta = { dy, isFinished ->
                        val curLp = overlayParams ?: return@NativeDesktopLyricView
                        val curView = overlayView ?: return@NativeDesktopLyricView
                        val liveDm = ctx.resources.displayMetrics
                        val rawLiveW = liveDm.widthPixels.coerceAtLeast(720)
                        val liveW = if (com.concept.music.BuildConfig.IS_TABLET_FLAVOR) {
                            (rawLiveW * 0.5f).roundToInt().coerceAtLeast(360)
                        } else {
                            rawLiveW
                        }
                        val liveH = liveDm.heightPixels.coerceAtLeast(720)
                        curLp.width = liveW
                        curLp.x = 0
                        curLp.y = (curLp.y + dy).roundToInt().coerceIn(32, (liveH - viewHeightOrDefault()).coerceAtLeast(80))
                        if (safeUpdateOverlayLayout(wm, curView, curLp) && isFinished) {
                            saveDesktopPosition(0f, curLp.y.toFloat())
                        }
                    },
                    onRequestWindowLayoutUpdate = {
                        val curLp = overlayParams
                        val curView = overlayView
                        if (curLp != null && curView != null) {
                            safeUpdateOverlayLayout(wm, curView, curLp)
                        }
                    }
                )

                wm.addView(view, lp)
                overlayView = view
                overlayParams = lp
                _state.update { it.copy(systemOverlayActive = true) }
                applyOverlayLockFlags()
            }.onFailure {
                removeSystemOverlayViews()
                _state.update { it.copy(systemOverlayActive = false) }
            }
        }
    }

    private fun safeUpdateOverlayLayout(
        wm: WindowManager,
        view: NativeDesktopLyricView,
        lp: WindowManager.LayoutParams
    ): Boolean {
        return runCatching {
            wm.updateViewLayout(view, lp)
            true
        }.getOrElse {
            removeSystemOverlayViews()
            val ctx = appContext
            val lostOverlayPerm = ctx != null && !canDrawSystemOverlays(ctx)
            _state.update { cur ->
                if (lostOverlayPerm) {
                    cur.copy(
                        floatingCapsuleEnabled = false,
                        floatingCapsuleLocked = false,
                        systemOverlayActive = false
                    )
                } else {
                    cur.copy(systemOverlayActive = false)
                }
            }
            if (lostOverlayPerm) {
                prefs?.edit()
                    ?.putBoolean("floating_capsule_enabled", false)
                    ?.putBoolean("floating_capsule_locked", false)
                    ?.apply()
                onDesktopLyricNotificationStateChanged?.invoke()
                PlaybackService.refreshMediaNotificationCustomLayout()
            }
            false
        }
    }

    private fun viewHeightOrDefault(): Int = overlayView?.height?.takeIf { it > 0 } ?: 220

    private fun updateSystemWindowWidth() {
        val ctx = appContext ?: return
        val wm = windowManager ?: return
        val view = overlayView ?: return
        val lp = overlayParams ?: return
        val rawScreenW = ctx.resources.displayMetrics.widthPixels.coerceAtLeast(720)
        val screenW = if (com.concept.music.BuildConfig.IS_TABLET_FLAVOR) {
            (rawScreenW * 0.5f).roundToInt().coerceAtLeast(360)
        } else {
            rawScreenW
        }
        lp.width = screenW
        lp.x = 0
        safeUpdateOverlayLayout(wm, view, lp)
    }

    private fun applyOverlayLockFlags() {
        val wm = windowManager ?: return
        val view = overlayView ?: return
        val lp = overlayParams ?: return
        val locked = _state.value.floatingCapsuleLocked

        val baseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED

        // 锁定态直接挂载 FLAG_NOT_TOUCHABLE 全穿透，仅当窗口 Flags 实际发生变化时才执行跨进程 WindowManager IPC 更新
        val targetFlags = if (locked) {
            baseFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        } else {
            baseFlags
        }
        if (lp.flags != targetFlags) {
            lp.flags = targetFlags
            safeUpdateOverlayLayout(wm, view, lp)
        }
    }

    /** 应用定时退出时移除桌面悬浮歌词窗口，不篡改用户已保存的桌面歌词偏好开关。 */
    fun detachOverlayForAppExit() {
        val removeTask = Runnable { removeSystemOverlayViews() }
        val looper = runCatching { Looper.getMainLooper() }.getOrNull()
        if (looper == null || Looper.myLooper() == looper) {
            removeTask.run()
        } else {
            Handler(looper).post(removeTask)
        }
    }

    private fun removeSystemOverlayViews() {
        val wm = windowManager
        overlayView?.let { v ->
            runCatching { wm?.removeViewImmediate(v) }
        }
        overlayView = null
        overlayParams = null
    }
}
