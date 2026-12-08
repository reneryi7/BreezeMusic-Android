package com.concept.music.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import com.concept.music.data.model.Song
import com.concept.music.service.ConceptMusicWidgetProvider
import com.concept.music.service.PlaybackCoordinator
import com.concept.music.service.PlaybackService
import com.concept.music.ui.theme.ThemeManager
import com.concept.music.ui.viewmodel.PlayMode
import com.concept.music.util.SecurityGuards
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

object BreezeWidgetActions {
    const val ACTION_TOGGLE_PLAY = "com.concept.music.ACTION_WIDGET_TOGGLE_PLAY"
    const val ACTION_NEXT = "com.concept.music.ACTION_WIDGET_NEXT"
    const val ACTION_PREV = "com.concept.music.ACTION_WIDGET_PREV"
    const val ACTION_TOGGLE_FAVORITE = "com.concept.music.ACTION_WIDGET_TOGGLE_FAVORITE"
    const val ACTION_CYCLE_PLAY_MODE = "com.concept.music.ACTION_WIDGET_CYCLE_PLAY_MODE"
    const val ACTION_OPEN_NOW_PLAYING = "com.concept.music.ACTION_WIDGET_OPEN_NOW_PLAYING"
    const val EXTRA_OPEN_NOW_PLAYING = "extra_widget_open_now_playing"
    const val ACTION_OPEN_WIDGET_STUDIO = "com.concept.music.ACTION_WIDGET_OPEN_STUDIO"
    const val EXTRA_OPEN_WIDGET_STUDIO = "extra_widget_open_studio"
    const val EXTRA_WIDGET_STUDIO_SIZE_CLASS = "extra_widget_studio_size_class"
    const val ACTION_WIDGET_PINNED = "com.concept.music.ACTION_WIDGET_PINNED"
    const val EXTRA_PINNED_SIZE_CLASS = "extra_widget_pinned_size_class"
}

/**
 * 微风音乐桌面小组件全局调度中枢：
 * - 管理 4 款独立尺寸卡片（4×2 / 4×1 / 2×2 / 4×4）的统一状态同步与两阶段秒绘（缓存/占位 0ms 直出 + 异步补封面）；
 * - 歌词换行走 AppWidgetManager.partiallyUpdateAppWidget 零闪烁轻量局部刷新，触发 4×4 原生 ViewFlipper 平滑滚动过渡；
 * - 无已添加小组件时 O(1) 短路零开销；熄屏期间挂起 IPC 推送，亮屏恢复时一次性补齐。
 */
object BreezeWidgetManager {
    private const val STATE_PREFS_NAME = "breeze_widget_playback_snapshot_v2"
    private const val WIDGET_IDS_CACHE_TTL_NS = 30_000_000_000L

    private data class CachedProviderWidgetIds(
        val allIds: Set<Int>,
        val hasNonSquareIds: Boolean,
        val targetsByProvider: List<Triple<BreezeWidgetSizeClass, Class<*>, IntArray>>,
        val fetchedNanoTime: Long
    )

    @Volatile
    private var cachedProviderWidgetIds: CachedProviderWidgetIds? = null

    private val widgetOptionsCache = ConcurrentHashMap<Int, Bundle>()
    private val lightweightFallbackWidgetIds = ConcurrentHashMap.newKeySet<Int>()

    @Volatile
    private var isAppFullscreenForeground: Boolean = false

    @Volatile
    private var pendingLyricRefreshOnBackground: Boolean = false

    fun invalidateWidgetIdsCache() {
        cachedProviderWidgetIds = null
    }

    fun clearOptionsCache() {
        widgetOptionsCache.clear()
    }

    /**
     * 同步宿主 App 是否处于非分屏全屏前台态：
     * 全屏前台期间桌面小组件完全被遮挡，挂起高频歌词换行 Binder IPC；退后台瞬间立即补推当前句。
     */
    fun setAppFullscreenForeground(context: Context, fullscreenForeground: Boolean) {
        val prev = isAppFullscreenForeground
        isAppFullscreenForeground = fullscreenForeground
        if (prev && !fullscreenForeground && pendingLyricRefreshOnBackground) {
            pendingLyricRefreshOnBackground = false
            val appCtx = context.applicationContext ?: context
            if (isScreenInteractive(appCtx) && hasActiveLyricWidget(appCtx)) {
                pushPartialLyricTransition(appCtx, cachedSnapshot.get())
            }
        }
    }

    private fun obtainWidgetOptions(manager: AppWidgetManager, appWidgetId: Int): Bundle? {
        widgetOptionsCache[appWidgetId]?.let { return it }
        return runCatching { manager.getAppWidgetOptions(appWidgetId) }.getOrNull()?.also { bundle ->
            widgetOptionsCache[appWidgetId] = Bundle(bundle)
        }
    }

    private fun obtainProviderWidgetIds(context: Context, forceRefresh: Boolean = false): CachedProviderWidgetIds {
        val nowNs = System.nanoTime()
        if (!forceRefresh) {
            cachedProviderWidgetIds?.let { cached ->
                if (nowNs - cached.fetchedNanoTime in 0L..WIDGET_IDS_CACHE_TTL_NS) {
                    return cached
                }
            }
        }
        return runCatching {
            val appCtx = context.applicationContext
            val manager = AppWidgetManager.getInstance(appCtx)
            var nonSquare = false
            val targets = ArrayList<Triple<BreezeWidgetSizeClass, Class<*>, IntArray>>(providerSpecs.size)
            val all = buildSet {
                providerSpecs.forEach { (sizeClass, cls) ->
                    val ids = manager.getAppWidgetIds(ComponentName(appCtx, cls))
                    if (ids != null && ids.isNotEmpty()) {
                        targets.add(Triple(sizeClass, cls, ids))
                        ids.forEach { add(it) }
                        if (sizeClass != BreezeWidgetSizeClass.SQUARE_2X2) {
                            nonSquare = true
                        }
                    }
                }
            }
            CachedProviderWidgetIds(
                allIds = all,
                hasNonSquareIds = nonSquare,
                targetsByProvider = targets,
                fetchedNanoTime = nowNs
            ).also { cachedProviderWidgetIds = it }
        }.getOrElse {
            CachedProviderWidgetIds(
                allIds = emptySet(),
                hasNonSquareIds = false,
                targetsByProvider = emptyList(),
                fetchedNanoTime = nowNs
            )
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var snapshotLoaded = false

    private val cachedSnapshot = AtomicReference(BreezeWidgetPlaybackSnapshot())

    @Volatile
    private var pendingRefreshWhileScreenOff = false

    @Volatile
    private var scheduledRefreshJob: Job? = null

    @Volatile
    private var lyricFlipJob: Job? = null

    private val stageFlipperSlots = ConcurrentHashMap<Int, Int>()

    internal fun currentStageFlipperSlot(appWidgetId: Int): Int =
        (stageFlipperSlots[appWidgetId] ?: 0) and 1

    internal fun nextStageFlipperSlot(appWidgetId: Int): Int =
        (stageFlipperSlots.compute(appWidgetId) { _, cur -> ((cur ?: 0) + 1) and 1 } ?: 0) and 1

    internal fun onWidgetsDeleted(context: Context, appWidgetIds: IntArray) {
        appWidgetIds.forEach { id ->
            stageFlipperSlots.remove(id)
            widgetOptionsCache.remove(id)
            lightweightFallbackWidgetIds.remove(id)
        }
        BreezeWidgetConfigureActivity.clearConfiguredWidgetIds(context, appWidgetIds)
        BreezeWidgetPrefs.clearWidgetConfigs(context, appWidgetIds)
        invalidateWidgetIdsCache()
    }

    internal fun onProviderDisabled(sizeClass: BreezeWidgetSizeClass) {
        if (sizeClass == BreezeWidgetSizeClass.STAGE_4X4) {
            stageFlipperSlots.clear()
        }
        widgetOptionsCache.clear()
        invalidateWidgetIdsCache()
    }

    internal fun launchInWidgetScope(block: suspend () -> Unit): Job =
        scope.launch { block() }

    private val _widgetPinnedEvents = MutableSharedFlow<BreezeWidgetSizeClass>(extraBufferCapacity = 4)
    val widgetPinnedEvents: SharedFlow<BreezeWidgetSizeClass> = _widgetPinnedEvents.asSharedFlow()

    private val pinConfirmLock = Any()

    @Volatile
    private var pendingPinBaselineCount: Int = -1

    @Volatile
    private var pendingPinBaselineIds: Set<Int>? = null

    @Volatile
    private var pendingPinTimestampMs: Long = 0L

    @Volatile
    private var lastPinnedEmitElapsedMs: Long = 0L

    @Volatile
    var onWidgetCommand: ((String) -> Unit)? = null

    @Volatile
    var onToggleFavoriteCommand: (() -> Unit)? = null

    @Volatile
    var onCyclePlayModeCommand: (() -> Unit)? = null

    internal val providerSpecs: List<Pair<BreezeWidgetSizeClass, Class<*>>>
        get() = if (com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
            listOf(BreezeWidgetSizeClass.CARD_4X2 to ConceptMusicWidgetProvider::class.java)
        } else {
            listOf(
                BreezeWidgetSizeClass.CARD_4X2 to ConceptMusicWidgetProvider::class.java,
                BreezeWidgetSizeClass.CAPSULE_4X1 to BreezeCompactWidgetProvider::class.java,
                BreezeWidgetSizeClass.SQUARE_2X2 to BreezeSquareWidgetProvider::class.java,
                BreezeWidgetSizeClass.STAGE_4X4 to BreezeStageWidgetProvider::class.java
            )
        }

    fun providerClassFor(sizeClass: BreezeWidgetSizeClass): Class<*> {
        return providerSpecs.firstOrNull { it.first == sizeClass }?.second
            ?: ConceptMusicWidgetProvider::class.java
    }

    fun snapshotActiveWidgetIds(context: Context): Set<Int> {
        return obtainProviderWidgetIds(context, forceRefresh = true).allIds
    }

    fun countActiveWidgets(context: Context): Int = obtainProviderWidgetIds(context, forceRefresh = false).allIds.size

    fun hasAnyActiveWidgets(context: Context): Boolean =
        obtainProviderWidgetIds(context, forceRefresh = false).allIds.isNotEmpty()

    /**
     * 判断当前桌面是否存在需要实时歌词同步的小组件（4×4 / 4×2 / 4×1 且配置已开启歌词显示）：
     * 基于内存活跃组件 ID 缓存判定，消除播放期高频同步跨进程 Binder IPC。
     */
    fun hasActiveLyricWidget(context: Context): Boolean {
        val appCtx = context.applicationContext
        BreezeWidgetPrefs.init(appCtx)
        if (!BreezeWidgetPrefs.config.value.showLyric) return false
        return obtainProviderWidgetIds(appCtx, forceRefresh = false).hasNonSquareIds
    }

    /**
     * 全厂商适配的一键添加入口：
     * 使用前台 Activity 上下文 + extras = null（避免大 Bitmap RemoteViews 导致 ColorOS 桌面跨进程异步丢弃）发起请求，
     * 并记录添加前小组件基线数量，确保即使系统丢弃 successCallback 或走极简直通通道也能准确感知落地。
     */
    fun requestPinWidgetAdapted(
        context: Context,
        sizeClass: BreezeWidgetSizeClass,
        strategy: WidgetPinStrategy = WidgetPinStrategy.STANDARD_CLEAN
    ): WidgetPinAttemptResult {
        val result = BreezeWidgetPinAdapter.requestPinWidgetAdapted(
            context = context,
            sizeClass = sizeClass,
            previewRemoteViews = null,
            strategy = strategy
        )
        if (result.requestAccepted) {
            synchronized(pinConfirmLock) {
                val now = SystemClock.elapsedRealtime()
                if (pendingPinBaselineIds == null || (now - pendingPinTimestampMs) > 45_000L) {
                    pendingPinBaselineCount = result.beforeWidgetCount
                    pendingPinBaselineIds = result.beforeWidgetIds
                }
                pendingPinTimestampMs = now
            }
        }
        return result
    }

    internal fun onWidgetPinnedConfirmed(
        context: Context,
        sizeClass: BreezeWidgetSizeClass,
        pinnedWidgetId: Int = AppWidgetManager.INVALID_APPWIDGET_ID
    ) {
        invalidateWidgetIdsCache()
        emitWidgetPinnedOnce(sizeClass)
        val appCtx = context.applicationContext
        if (pinnedWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID) {
            requestUpdateSingle(
                context = appCtx,
                sizeClass = sizeClass,
                providerClass = providerClassFor(sizeClass),
                appWidgetId = pinnedWidgetId
            )
        } else {
            requestRefreshAll(appCtx)
        }
        PlaybackService.refreshWidgetLyricTickerIfActive()
    }

    /**
     * 当桌面完成绑定触发 Provider.onEnabled / onUpdate 时，若处于近期一键添加窗口且桌面实例 ID 集合出现新增，
     * 立即通知工坊页面添加成功（兼容 successCallback = null 极简通道以及不回调 PendingIntent 的华为/荣耀/小米 ROM）。
     */
    internal fun onProviderWidgetsUpdated(context: Context, sizeClass: BreezeWidgetSizeClass) {
        invalidateWidgetIdsCache()
        val shouldCheck = synchronized(pinConfirmLock) {
            (pendingPinBaselineIds != null || pendingPinBaselineCount >= 0) &&
                (SystemClock.elapsedRealtime() - pendingPinTimestampMs) <= 60_000L
        }
        if (!shouldCheck) return
        val nowIds = snapshotActiveWidgetIds(context)
        val detectedAdded = synchronized(pinConfirmLock) {
            val baseIds = pendingPinBaselineIds
            val hasNewId = if (baseIds != null) {
                nowIds.any { it !in baseIds }
            } else {
                pendingPinBaselineCount >= 0 && nowIds.size > pendingPinBaselineCount
            }
            if (hasNewId) {
                pendingPinBaselineCount = -1
                pendingPinBaselineIds = null
                pendingPinTimestampMs = 0L
                true
            } else {
                false
            }
        }
        if (detectedAdded) {
            emitWidgetPinnedOnce(sizeClass)
        }
    }

    private fun emitWidgetPinnedOnce(sizeClass: BreezeWidgetSizeClass) {
        val shouldEmit = synchronized(pinConfirmLock) {
            pendingPinBaselineCount = -1
            pendingPinBaselineIds = null
            pendingPinTimestampMs = 0L
            val now = SystemClock.elapsedRealtime()
            if (now - lastPinnedEmitElapsedMs < 1_800L) {
                false
            } else {
                lastPinnedEmitElapsedMs = now
                true
            }
        }
        if (shouldEmit) {
            _widgetPinnedEvents.tryEmit(sizeClass)
        }
    }

    private fun ensureSnapshotLoaded(context: Context) {
        if (snapshotLoaded) return
        synchronized(this) {
            if (snapshotLoaded) return
            snapshotLoaded = true
            runCatching {
                val sp = context.getSharedPreferences(STATE_PREFS_NAME, Context.MODE_PRIVATE)
                val savedTitle = sp.getString("title", "")?.trim().orEmpty()
                if (savedTitle.isNotEmpty()) {
                    val restored = BreezeWidgetPlaybackSnapshot(
                        songId = sp.getString("song_id", "").orEmpty(),
                        title = savedTitle,
                        artist = sp.getString("artist", "").orEmpty().ifBlank { BreezeWidgetPlaybackSnapshot.DEFAULT_IDLE_SUBTITLE },
                        album = sp.getString("album", "").orEmpty(),
                        coverUrl = sp.getString("cover_url", "").orEmpty(),
                        nextCoverUrl1 = sp.getString("next_cover_1", "").orEmpty(),
                        nextCoverUrl2 = sp.getString("next_cover_2", "").orEmpty(),
                        qualityBadge = sp.getString("quality_badge", "").orEmpty(),
                        isPlaying = false,
                        isFavorite = sp.getBoolean("is_favorite", false),
                        playMode = runCatching {
                            PlayMode.valueOf(sp.getString("play_mode", PlayMode.REPEAT_ALL.name) ?: PlayMode.REPEAT_ALL.name)
                        }.getOrDefault(PlayMode.REPEAT_ALL),
                        prevLyric = sp.getString("prev_lyric", "").orEmpty(),
                        currentLyric = sp.getString("current_lyric", "").orEmpty(),
                        nextLyric = sp.getString("next_lyric", "").orEmpty(),
                        positionMs = sp.getLong("position_ms", 0L).coerceAtLeast(0L),
                        durationMs = sp.getLong("duration_ms", 0L).coerceAtLeast(0L),
                        isLocalSong = sp.getBoolean("is_local", false),
                        localUri = sp.getString("local_uri", "").orEmpty()
                    )
                    cachedSnapshot.updateAndGet { current ->
                        if (current.hasActiveSong) current else restored
                    }
                }
            }
        }
    }

    private fun persistSnapshot(context: Context, snap: BreezeWidgetPlaybackSnapshot) {
        runCatching {
            context.applicationContext.getSharedPreferences(STATE_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString("song_id", snap.songId)
                .putString("title", snap.title)
                .putString("artist", snap.artist)
                .putString("album", snap.album)
                .putString("cover_url", snap.coverUrl)
                .putString("next_cover_1", snap.nextCoverUrl1)
                .putString("next_cover_2", snap.nextCoverUrl2)
                .putString("quality_badge", snap.qualityBadge)
                .putBoolean("is_favorite", snap.isFavorite)
                .putString("play_mode", snap.playMode.name)
                .putString("prev_lyric", snap.prevLyric)
                .putString("current_lyric", snap.currentLyric)
                .putString("next_lyric", snap.nextLyric)
                .putLong("position_ms", snap.positionMs)
                .putLong("duration_ms", snap.durationMs)
                .putBoolean("is_local", snap.isLocalSong)
                .putString("local_uri", snap.localUri)
                .apply()
        }
    }

    fun updateFromSong(
        context: Context,
        song: Song?,
        nextSong1: Song? = null,
        nextSong2: Song? = null,
        isPlaying: Boolean? = null,
        isFavorite: Boolean? = null,
        playMode: PlayMode? = null,
        positionMs: Long? = null,
        durationMs: Long? = null,
        clearLyrics: Boolean = false
    ) {
        val appCtx = context.applicationContext
        val hasWidgets = hasAnyActiveWidgets(appCtx)
        if (hasWidgets) {
            ensureSnapshotLoaded(appCtx)
        }
        var prev = cachedSnapshot.get()
        val next = cachedSnapshot.updateAndGet { current ->
            prev = current
            if (song == null) {
                BreezeWidgetPlaybackSnapshot(
                    isPlaying = false,
                    playMode = playMode ?: current.playMode
                )
            } else {
                val songChanged = song.id != current.songId
                val resolvedPrevLyric = if (clearLyrics || songChanged) "" else current.prevLyric
                val resolvedCurLyric = if (clearLyrics || songChanged) "" else current.currentLyric
                val resolvedNextLyric = if (clearLyrics || songChanged) "" else current.nextLyric
                val resolvedFav = isFavorite ?: if (songChanged) song.isFavorite else current.isFavorite
                val resolvedPos = positionMs ?: if (songChanged) 0L else current.positionMs
                val resolvedDur = (durationMs ?: song.durationMs).takeIf { it > 0L }
                    ?: if (songChanged) 0L else current.durationMs
                BreezeWidgetPlaybackSnapshot.fromSong(
                    song = song,
                    nextSong1 = nextSong1,
                    nextSong2 = nextSong2,
                    isPlaying = isPlaying ?: current.isPlaying,
                    isFavorite = resolvedFav,
                    playMode = playMode ?: current.playMode,
                    prevLyric = resolvedPrevLyric,
                    currentLyric = resolvedCurLyric,
                    nextLyric = resolvedNextLyric,
                    positionMs = resolvedPos,
                    durationMs = resolvedDur
                )
            }
        }
        if (next == prev) return
        if (!hasWidgets) return
        scope.launch { persistSnapshot(appCtx, next) }
        scheduleRefreshAll(appCtx, debounceMs = 40L)
    }

    fun updatePartialState(
        context: Context,
        songTitle: String? = null,
        artist: String? = null,
        prevLyric: String? = null,
        currentLyric: String? = null,
        nextLyric: String? = null,
        lyricTranslation: String? = null,
        isPlaying: Boolean? = null,
        isFavorite: Boolean? = null,
        playMode: PlayMode? = null
    ) {
        val appCtx = context.applicationContext
        val hasWidgets = hasAnyActiveWidgets(appCtx)
        if (hasWidgets) {
            ensureSnapshotLoaded(appCtx)
        }
        var prev = cachedSnapshot.get()
        val next = cachedSnapshot.updateAndGet { current ->
            prev = current
            current.copy(
                title = songTitle?.let { it.ifBlank { BreezeWidgetPlaybackSnapshot.DEFAULT_IDLE_TITLE } } ?: current.title,
                artist = artist?.let { it.ifBlank { BreezeWidgetPlaybackSnapshot.DEFAULT_IDLE_SUBTITLE } } ?: current.artist,
                prevLyric = prevLyric ?: current.prevLyric,
                currentLyric = currentLyric ?: current.currentLyric,
                nextLyric = nextLyric ?: current.nextLyric,
                lyricTranslation = lyricTranslation ?: current.lyricTranslation,
                isPlaying = isPlaying ?: current.isPlaying,
                isFavorite = isFavorite ?: current.isFavorite,
                playMode = playMode ?: current.playMode
            )
        }
        if (next == prev) return

        val playChanged = next.isPlaying != prev.isPlaying
        val favChanged = next.isFavorite != prev.isFavorite
        val modeChanged = next.playMode != prev.playMode
        val textChanged = next.title != prev.title || next.artist != prev.artist
        val lyricsChanged = next.prevLyric != prev.prevLyric ||
            next.currentLyric != prev.currentLyric ||
            next.nextLyric != prev.nextLyric ||
            next.lyricTranslation != prev.lyricTranslation
        val lyricPresenceChanged = (prev.currentLyric.isBlank() != next.currentLyric.isBlank()) && next.hasActiveSong
        val onlyLyricsChanged = !textChanged && !playChanged && !favChanged && !modeChanged && lyricsChanged && !lyricPresenceChanged
        val onlyControlsChanged = !textChanged && !lyricsChanged && (playChanged || favChanged || modeChanged)

        if (!hasWidgets) return
        if (onlyLyricsChanged) {
            // 句间歌词高频滚动仅更新内存快照并执行轻量局部推送，免除每 2~3 秒全量重写 SharedPreferences XML 的磁盘 IO
            pushPartialLyricTransition(appCtx, next)
        } else if (onlyControlsChanged) {
            scope.launch { persistSnapshot(appCtx, next) }
            pushPartialControlsUpdate(
                appCtx = appCtx,
                snap = next,
                playChanged = playChanged,
                favChanged = favChanged,
                modeChanged = modeChanged
            )
        } else {
            scope.launch { persistSnapshot(appCtx, next) }
            scheduleRefreshAll(appCtx, debounceMs = 60L)
        }
    }

    /**
     * 歌词换行专属极速局部推送通道：
     * 仅更新歌词槽并切换 4×4 ViewFlipper 触发丝滑上推滚动动画，不重建背景与封面，彻底杜绝闪烁与卡顿。
     */
    fun updateLyricLine(
        context: Context,
        songTitle: String?,
        artist: String?,
        prevLyric: String,
        currentLyric: String,
        nextLyric: String,
        isPlaying: Boolean,
        lyricTranslation: String = ""
    ) {
        updatePartialState(
            context = context,
            songTitle = songTitle,
            artist = artist,
            prevLyric = prevLyric,
            currentLyric = currentLyric,
            nextLyric = nextLyric,
            lyricTranslation = lyricTranslation,
            isPlaying = isPlaying
        )
    }

    private fun pushPartialControlsUpdate(
        appCtx: Context,
        snap: BreezeWidgetPlaybackSnapshot,
        playChanged: Boolean,
        favChanged: Boolean,
        modeChanged: Boolean
    ) {
        if (!isScreenInteractive(appCtx)) {
            pendingRefreshWhileScreenOff = true
            return
        }
        val cachedIds = obtainProviderWidgetIds(appCtx, forceRefresh = false)
        if (cachedIds.targetsByProvider.isEmpty()) return
        scope.launch {
            val allOk = runCatching {
                BreezeWidgetPrefs.init(appCtx)
                val isAppDark = ThemeManager.isDarkTheme(appCtx)
                val isSystemDark = isSystemNightMode(appCtx)
                val (cachedArt, _) = BreezeWidgetArtPipeline.peekCachedArtwork(snap, needStackedNextCovers = false)
                val manager = AppWidgetManager.getInstance(appCtx)
                cachedIds.targetsByProvider.forEach { (sizeClass, _, ids) ->
                    ids.forEach { id ->
                        val widgetConfig = BreezeWidgetPrefs.configForWidget(appCtx, id)
                        val palette = resolveBreezeWidgetPalette(
                            config = widgetConfig,
                            isAppDark = isAppDark,
                            coverSeedColor = cachedArt.extractedPalette?.dominantAccent,
                            coverSecondaryColor = cachedArt.extractedPalette?.secondaryAccent,
                            coverTertiaryColor = cachedArt.extractedPalette?.tertiaryAccent,
                            isSystemDark = isSystemDark
                        )
                        val deltaViews = BreezeWidgetRemoteViewsBuilder.buildPartialControlsUpdate(
                            context = appCtx,
                            sizeClass = sizeClass,
                            config = widgetConfig,
                            snapshot = snap,
                            palette = palette,
                            artwork = if (playChanged) cachedArt else null,
                            playChanged = playChanged,
                            favChanged = favChanged,
                            modeChanged = modeChanged,
                            omitBackgroundBitmap = id in lightweightFallbackWidgetIds
                        )
                        if (deltaViews != null) {
                            manager.partiallyUpdateAppWidget(id, deltaViews)
                        }
                    }
                }
                true
            }.getOrDefault(false)
            if (!allOk) {
                scheduleRefreshAll(appCtx, debounceMs = 40L)
            }
        }
    }

    private fun pushPartialLyricTransition(
        appCtx: Context,
        snap: BreezeWidgetPlaybackSnapshot
    ) {
        if (!isScreenInteractive(appCtx)) {
            pendingRefreshWhileScreenOff = true
            return
        }
        if (isAppFullscreenForeground) {
            pendingLyricRefreshOnBackground = true
            return
        }
        if (!hasActiveLyricWidget(appCtx)) return
        val cachedTargets = obtainProviderWidgetIds(appCtx, forceRefresh = false).targetsByProvider
        if (cachedTargets.isEmpty()) return
        lyricFlipJob?.cancel()
        lyricFlipJob = scope.launch {
            runCatching {
                BreezeWidgetPrefs.init(appCtx)
                val config = BreezeWidgetPrefs.config.value
                if (!config.showLyric) return@launch
                val isAppDark = ThemeManager.isDarkTheme(appCtx)
                val isSystemDark = isSystemNightMode(appCtx)
                val (cachedArt, _) = BreezeWidgetArtPipeline.peekCachedArtwork(snap, needStackedNextCovers = false)
                val palette = resolveBreezeWidgetPalette(
                    config = config,
                    isAppDark = isAppDark,
                    coverSeedColor = cachedArt.extractedPalette?.dominantAccent,
                    coverSecondaryColor = cachedArt.extractedPalette?.secondaryAccent,
                    coverTertiaryColor = cachedArt.extractedPalette?.tertiaryAccent,
                    isSystemDark = isSystemDark
                )
                val manager = AppWidgetManager.getInstance(appCtx)
                cachedTargets.forEach { (sizeClass, _, ids) ->
                    if (sizeClass == BreezeWidgetSizeClass.SQUARE_2X2) return@forEach
                    ids.forEach { id ->
                        runCatching {
                            val options = obtainWidgetOptions(manager, id)
                            val nextSlot = if (sizeClass == BreezeWidgetSizeClass.STAGE_4X4) {
                                nextStageFlipperSlot(id)
                            } else {
                                0
                            }
                            val widgetConfig = BreezeWidgetPrefs.configForWidget(appCtx, id)
                            if (widgetConfig.showLyric) {
                                val widgetPalette = if (widgetConfig == config) {
                                    palette
                                } else {
                                    resolveBreezeWidgetPalette(
                                        config = widgetConfig,
                                        isAppDark = isAppDark,
                                        coverSeedColor = cachedArt.extractedPalette?.dominantAccent,
                                        coverSecondaryColor = cachedArt.extractedPalette?.secondaryAccent,
                                        coverTertiaryColor = cachedArt.extractedPalette?.tertiaryAccent,
                                        isSystemDark = isSystemDark
                                    )
                                }
                                val deltaViews = BreezeWidgetRemoteViewsBuilder.buildPartialLyricUpdate(
                                    context = appCtx,
                                    sizeClass = sizeClass,
                                    config = widgetConfig,
                                    snapshot = snap,
                                    palette = widgetPalette,
                                    widgetOptions = options,
                                    targetStageSlotIndex = nextSlot,
                                    omitBackgroundBitmap = id in lightweightFallbackWidgetIds
                                )
                                if (deltaViews != null) {
                                    manager.partiallyUpdateAppWidget(id, deltaViews)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * 仅同步内存播放位置快照，零定时 IPC 全卡重绘：
     * 新版桌面小组件全面去除阶梯跳变进度条与外环（showProgressBar == false），短路高频 `copy()` 堆分配，
     * 仅在 `isPlaying` 或有效 `durationMs` 发生真实变更时更新内存快照。
     */
    fun updateProgressThrottled(
        context: Context,
        positionMs: Long,
        durationMs: Long,
        isPlaying: Boolean
    ) {
        val cur = cachedSnapshot.get()
        val clampedDur = durationMs.coerceAtLeast(0L)
        val durChanged = clampedDur > 0L && clampedDur != cur.durationMs
        if (cur.isPlaying == isPlaying && !durChanged) return
        val appCtx = context.applicationContext
        if (!hasAnyActiveWidgets(appCtx)) return
        ensureSnapshotLoaded(appCtx)
        val clampedPos = positionMs.coerceAtLeast(0L)
        cachedSnapshot.updateAndGet { prev ->
            val nextDur = if (clampedDur > 0L) clampedDur else prev.durationMs
            if (prev.isPlaying == isPlaying && prev.durationMs == nextDur) {
                prev
            } else {
                prev.copy(
                    positionMs = clampedPos,
                    durationMs = nextDur,
                    isPlaying = isPlaying
                )
            }
        }
    }

    fun onAppThemeChanged(context: Context) {
        val appCtx = context.applicationContext
        syncGeneratedPickerPreviews(appCtx, userInitiated = false)
        if (!hasAnyActiveWidgets(appCtx)) return
        scheduleRefreshAll(appCtx, debounceMs = 20L, bypassScreenCheck = true)
    }

    fun onConfigChanged(context: Context) {
        val appCtx = context.applicationContext
        syncGeneratedPickerPreviews(appCtx, userInitiated = true)
        if (!hasAnyActiveWidgets(appCtx)) return
        scheduleRefreshAll(appCtx, debounceMs = 20L, bypassScreenCheck = true)
        PlaybackService.refreshWidgetLyricTickerIfActive()
    }

    /**
     * 向 Android 15/16 系统小组件选择器低频推送当前定制风格的实时动态预览（Generated Previews），
     * 即使桌面尚未放置任何小组件，用户手动打开系统插件/小组件选择器时也能直接看到自己刚配好的主题风格。
     */
    fun syncGeneratedPickerPreviews(context: Context, userInitiated: Boolean = false) {
        if (!BreezeWidgetPreviewPublisher.isSupportedOnDevice()) return
        val appCtx = context.applicationContext
        scope.launch {
            runCatching {
                ensureSnapshotLoaded(appCtx)
                BreezeWidgetPrefs.init(appCtx)
                val config = BreezeWidgetPrefs.config.value
                val snap = cachedSnapshot.get()
                val isAppDark = ThemeManager.isDarkTheme(appCtx)
                val isSystemDark = isSystemNightMode(appCtx)
                val (cachedArt, _) = BreezeWidgetArtPipeline.peekCachedArtwork(
                    snap,
                    needStackedNextCovers = config.style == BreezeWidgetStyle.WATERCOLOR_GALLERY
                )
                BreezeWidgetPreviewPublisher.publishIfEligible(
                    context = appCtx,
                    config = config,
                    snapshot = snap,
                    isAppDark = isAppDark,
                    isSystemDark = isSystemDark,
                    artwork = cachedArt,
                    userInitiated = userInitiated
                )
            }
        }
    }

    internal fun isSystemNightMode(context: Context): Boolean {
        return runCatching {
            (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        }.getOrDefault(false)
    }

    fun onScreenInteractiveResumed(context: Context) {
        val appCtx = context.applicationContext
        if (!pendingRefreshWhileScreenOff) return
        pendingRefreshWhileScreenOff = false
        if (!hasAnyActiveWidgets(appCtx)) return
        scheduleRefreshAll(appCtx, debounceMs = 50L, bypassScreenCheck = true)
    }

    fun requestRefreshAll(context: Context) {
        val appCtx = context.applicationContext
        if (!hasAnyActiveWidgets(appCtx)) return
        scheduleRefreshAll(appCtx, debounceMs = 20L, bypassScreenCheck = true)
    }

    /**
     * 尊重熄屏挂起机制的后台刷新入口（熄屏时仅置位 `pendingRefreshWhileScreenOff`，待亮屏合并补刷）。
     */
    fun requestRefreshRespectingScreen(context: Context) {
        val appCtx = context.applicationContext
        if (!hasAnyActiveWidgets(appCtx)) return
        scheduleRefreshAll(appCtx, debounceMs = 120L, bypassScreenCheck = false)
    }

    fun requestUpdateProvider(
        context: Context,
        sizeClass: BreezeWidgetSizeClass,
        providerClass: Class<*>,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        val appCtx = context.applicationContext
        scope.launch {
            updateProviderNow(appCtx, sizeClass, providerClass, appWidgetIds)
        }
    }

    internal suspend fun updateProviderNow(
        context: Context,
        sizeClass: BreezeWidgetSizeClass,
        providerClass: Class<*>,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        val appCtx = context.applicationContext
        renderAndPushWidgets(appCtx, listOf(Triple(sizeClass, providerClass, appWidgetIds)), coalesceArtworkMs = 0L)
        PlaybackService.refreshWidgetLyricTickerIfActive()
    }

    fun requestUpdateSingle(
        context: Context,
        sizeClass: BreezeWidgetSizeClass,
        providerClass: Class<*>,
        appWidgetId: Int,
        options: Bundle? = null
    ) {
        val appCtx = context.applicationContext
        scope.launch {
            updateSingleNow(appCtx, sizeClass, providerClass, appWidgetId, options)
        }
    }

    internal suspend fun updateSingleNow(
        context: Context,
        sizeClass: BreezeWidgetSizeClass,
        providerClass: Class<*>,
        appWidgetId: Int,
        options: Bundle? = null
    ) {
        if (options != null) {
            widgetOptionsCache[appWidgetId] = Bundle(options)
        }
        renderAndPushSingleWidget(context.applicationContext, sizeClass, providerClass, appWidgetId, options)
    }

    internal fun needsBackgroundAsyncDispatch(action: String): Boolean = when (action) {
        BreezeWidgetActions.ACTION_TOGGLE_FAVORITE -> onToggleFavoriteCommand == null
        BreezeWidgetActions.ACTION_CYCLE_PLAY_MODE -> onCyclePlayModeCommand == null
        else -> false
    }

    internal suspend fun dispatchLightweightCommandNow(context: Context, action: String) {
        val appCtx = context.applicationContext
        when (action) {
            BreezeWidgetActions.ACTION_TOGGLE_FAVORITE -> {
                runCatching {
                    PlaybackCoordinator.handleToggleFavoriteFromMediaControl(appCtx)
                }
                refreshAllWidgetsNow(appCtx)
            }
            BreezeWidgetActions.ACTION_CYCLE_PLAY_MODE -> {
                runCatching {
                    PlaybackCoordinator.handleCyclePlayModeFromWidget(appCtx, PlaybackService.activePlayerOrNull())
                }
                refreshAllWidgetsNow(appCtx)
            }
        }
    }

    private suspend fun refreshAllWidgetsNow(appCtx: Context) {
        val manager = runCatching { AppWidgetManager.getInstance(appCtx) }.getOrNull() ?: return
        val targets = providerSpecs.mapNotNull { (sizeClass, cls) ->
            val ids = runCatching {
                manager.getAppWidgetIds(ComponentName(appCtx, cls))
            }.getOrNull()
            if (ids != null && ids.isNotEmpty()) Triple(sizeClass, cls, ids) else null
        }
        if (targets.isNotEmpty()) {
            renderAndPushWidgets(appCtx, targets)
        }
    }

    fun dispatchCommand(context: Context, action: String) {
        val appCtx = context.applicationContext
        when (action) {
            BreezeWidgetActions.ACTION_TOGGLE_FAVORITE -> {
                val favHandler = onToggleFavoriteCommand
                if (favHandler != null) {
                    favHandler()
                    return
                }
                // 轻量非起播操作：直接在后台协程通过 PlaybackCoordinator 处理并回刷小组件，无需无谓拉起前台服务
                scope.launch {
                    runCatching {
                        PlaybackCoordinator.handleToggleFavoriteFromMediaControl(appCtx)
                    }
                    requestRefreshAll(appCtx)
                }
                return
            }
            BreezeWidgetActions.ACTION_CYCLE_PLAY_MODE -> {
                val modeHandler = onCyclePlayModeCommand
                if (modeHandler != null) {
                    modeHandler()
                    return
                }
                // 轻量非起播操作：直接切换并持久化播放模式、同步存活播放器 repeatMode 并回刷小组件
                scope.launch {
                    runCatching {
                        PlaybackCoordinator.handleCyclePlayModeFromWidget(appCtx, PlaybackService.activePlayerOrNull())
                    }
                    requestRefreshAll(appCtx)
                }
                return
            }
        }

        val handler = onWidgetCommand
        if (handler != null) {
            handler(action)
            return
        }
        val handledByService = when (action) {
            BreezeWidgetActions.ACTION_TOGGLE_PLAY -> PlaybackService.toggleActivePlayerPlayPause()
            BreezeWidgetActions.ACTION_NEXT -> PlaybackService.onSkipToNextIntercepted?.invoke() == true
            BreezeWidgetActions.ACTION_PREV -> PlaybackService.onSkipToPreviousIntercepted?.invoke() == true
            else -> false
        }
        if (!handledByService) {
            forwardToPlaybackService(appCtx, action)
        }
    }

    private fun forwardToPlaybackService(appCtx: Context, action: String) {
        runCatching {
            val serviceIntent = Intent(appCtx, PlaybackService::class.java).apply {
                this.action = action
                SecurityGuards.signInternalIntent(appCtx, this)
            }
            try {
                appCtx.startService(serviceIntent)
            } catch (_: IllegalStateException) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    serviceIntent.putExtra(PlaybackService.EXTRA_STARTED_AS_FGS, true)
                    appCtx.startForegroundService(serviceIntent)
                } else {
                    null
                }
            }
        }
    }

    private fun scheduleRefreshAll(
        appCtx: Context,
        debounceMs: Long,
        bypassScreenCheck: Boolean = false
    ) {
        if (!bypassScreenCheck && !isScreenInteractive(appCtx)) {
            pendingRefreshWhileScreenOff = true
            return
        }
        if (!hasAnyActiveWidgets(appCtx)) return
        scheduledRefreshJob?.cancel()
        scheduledRefreshJob = scope.launch {
            if (debounceMs > 0L) delay(debounceMs)
            val targets = obtainProviderWidgetIds(appCtx, forceRefresh = false).targetsByProvider
            if (targets.isEmpty()) return@launch
            renderAndPushWidgets(appCtx, targets, coalesceArtworkMs = 120L)
        }
    }

    /**
     * 两阶段秒绘推送（带 120ms 切歌封面短合并窗口）：
     * - 首次添加/系统 onUpdate（`coalesceArtworkMs = 0L`）：保持 0ms 瞬推占位 + 异步补图，杜绝 ColorOS 添加卡顿；
     * - 常规切歌刷新（`coalesceArtworkMs = 120L`）：先给 120ms 短窗口等待磁盘/Coil 缓存命中，命中时合并为**单次**全量 IPC 推送；
     *   超时未命中再立即推占位图并等待真实封面异步补齐。
     */
    private suspend fun renderAndPushWidgets(
        appCtx: Context,
        targets: List<Triple<BreezeWidgetSizeClass, Class<*>, IntArray>>,
        coalesceArtworkMs: Long = 120L
    ) {
        runCatching {
            ensureSnapshotLoaded(appCtx)
            BreezeWidgetPrefs.init(appCtx)
            val config = BreezeWidgetPrefs.config.value
            val snap = cachedSnapshot.get()
            val isAppDark = ThemeManager.isDarkTheme(appCtx)
            val needStacked = config.style == BreezeWidgetStyle.WATERCOLOR_GALLERY ||
                targets.any { (_, _, ids) ->
                    ids.any { id -> BreezeWidgetPrefs.configForWidget(appCtx, id).style == BreezeWidgetStyle.WATERCOLOR_GALLERY }
                }
            val manager = AppWidgetManager.getInstance(appCtx)

            val (cachedArt, fullyReady) = BreezeWidgetArtPipeline.peekCachedArtwork(snap, needStacked)
            if (fullyReady) {
                pushTargetsWithArtwork(appCtx, manager, targets, config, snap, isAppDark, cachedArt)
                return@runCatching
            }

            if (coalesceArtworkMs > 0L) {
                coroutineScope {
                    val artDeferred = async {
                        BreezeWidgetArtPipeline.loadArtwork(
                            context = appCtx,
                            snapshot = snap,
                            needStackedNextCovers = needStacked
                        )
                    }
                    val quickArt = kotlinx.coroutines.withTimeoutOrNull(coalesceArtworkMs) {
                        artDeferred.await()
                    }
                    if (quickArt != null) {
                        val latestSnap = cachedSnapshot.get()
                        if (latestSnap.songId == snap.songId && latestSnap.coverUrl == snap.coverUrl) {
                            pushTargetsWithArtwork(appCtx, manager, targets, config, latestSnap, isAppDark, quickArt)
                        }
                        return@coroutineScope
                    }
                    pushTargetsWithArtwork(appCtx, manager, targets, config, snap, isAppDark, cachedArt)
                    val loadedArtwork = artDeferred.await()
                    if (loadedArtwork.primaryCover != null || loadedArtwork.nextCover1 != null || loadedArtwork.nextCover2 != null) {
                        val latestSnap = cachedSnapshot.get()
                        if (latestSnap.songId == snap.songId && latestSnap.coverUrl == snap.coverUrl) {
                            pushTargetsWithArtwork(
                                appCtx, manager, targets, config, latestSnap, isAppDark, loadedArtwork
                            )
                        }
                    }
                }
                return@runCatching
            }

            pushTargetsWithArtwork(appCtx, manager, targets, config, snap, isAppDark, cachedArt)

            val loadedArtwork = BreezeWidgetArtPipeline.loadArtwork(
                context = appCtx,
                snapshot = snap,
                needStackedNextCovers = needStacked
            )
            if (loadedArtwork.primaryCover != null || loadedArtwork.nextCover1 != null || loadedArtwork.nextCover2 != null) {
                val latestSnap = cachedSnapshot.get()
                if (latestSnap.songId == snap.songId && latestSnap.coverUrl == snap.coverUrl) {
                    pushTargetsWithArtwork(
                        appCtx, manager, targets, config, latestSnap, isAppDark, loadedArtwork
                    )
                }
            }
        }
    }

    private fun pushTargetsWithArtwork(
        appCtx: Context,
        manager: AppWidgetManager,
        targets: List<Triple<BreezeWidgetSizeClass, Class<*>, IntArray>>,
        config: BreezeWidgetConfig,
        snap: BreezeWidgetPlaybackSnapshot,
        isAppDark: Boolean,
        artwork: WidgetLoadedArtwork
    ) {
        val isSystemDark = isSystemNightMode(appCtx)
        val palette = resolveBreezeWidgetPalette(
            config = config,
            isAppDark = isAppDark,
            coverSeedColor = artwork.extractedPalette?.dominantAccent,
            coverSecondaryColor = artwork.extractedPalette?.secondaryAccent,
            coverTertiaryColor = artwork.extractedPalette?.tertiaryAccent,
            isSystemDark = isSystemDark
        )
        targets.forEach { (sizeClass, cls, ids) ->
            ids.forEach { id ->
                val options = obtainWidgetOptions(manager, id)
                val widgetConfig = BreezeWidgetPrefs.configForWidget(appCtx, id)
                val widgetPalette = if (widgetConfig == config) {
                    palette
                } else {
                    resolveBreezeWidgetPalette(
                        config = widgetConfig,
                        isAppDark = isAppDark,
                        coverSeedColor = artwork.extractedPalette?.dominantAccent,
                        coverSecondaryColor = artwork.extractedPalette?.secondaryAccent,
                        coverTertiaryColor = artwork.extractedPalette?.tertiaryAccent,
                        isSystemDark = isSystemDark
                    )
                }
                pushSingleWidgetWithFallback(
                    appCtx = appCtx,
                    manager = manager,
                    sizeClass = sizeClass,
                    providerClass = cls,
                    appWidgetId = id,
                    config = widgetConfig,
                    snap = snap,
                    palette = widgetPalette,
                    artwork = artwork,
                    options = options
                )
            }
        }
    }

    private fun pushSingleWidgetWithFallback(
        appCtx: Context,
        manager: AppWidgetManager,
        sizeClass: BreezeWidgetSizeClass,
        providerClass: Class<*>,
        appWidgetId: Int,
        config: BreezeWidgetConfig,
        snap: BreezeWidgetPlaybackSnapshot,
        palette: BreezeWidgetPalette,
        artwork: WidgetLoadedArtwork,
        options: Bundle?
    ) {
        val stageSlot = if (sizeClass == BreezeWidgetSizeClass.STAGE_4X4) {
            currentStageFlipperSlot(appWidgetId)
        } else {
            0
        }
        val primaryPush = runCatching {
            val remoteViews = BreezeWidgetRemoteViewsBuilder.build(
                context = appCtx,
                sizeClass = sizeClass,
                providerClass = providerClass,
                appWidgetId = appWidgetId,
                config = config,
                snapshot = snap,
                palette = palette,
                artwork = artwork,
                widgetOptions = options,
                stageLyricSlotIndex = stageSlot
            )
            manager.updateAppWidget(appWidgetId, remoteViews)
            lightweightFallbackWidgetIds.remove(appWidgetId)
        }
        if (primaryPush.isFailure) {
            lightweightFallbackWidgetIds.add(appWidgetId)
            // 捕获 TransactionTooLargeException 或 OEM Binder 内存限制，自动降级为无背景大图轻量版本，绝不中断其余小组件刷新
            runCatching {
                val fallbackViews = BreezeWidgetRemoteViewsBuilder.buildLightweightFallback(
                    context = appCtx,
                    sizeClass = sizeClass,
                    providerClass = providerClass,
                    appWidgetId = appWidgetId,
                    config = config,
                    snapshot = snap,
                    palette = palette,
                    artwork = artwork,
                    widgetOptions = options,
                    stageLyricSlotIndex = stageSlot
                )
                manager.updateAppWidget(appWidgetId, fallbackViews)
            }
        }
    }

    private suspend fun renderAndPushSingleWidget(
        appCtx: Context,
        sizeClass: BreezeWidgetSizeClass,
        providerClass: Class<*>,
        appWidgetId: Int,
        options: Bundle?
    ) {
        runCatching {
            ensureSnapshotLoaded(appCtx)
            BreezeWidgetPrefs.init(appCtx)
            val config = BreezeWidgetPrefs.configForWidget(appCtx, appWidgetId)
            val snap = cachedSnapshot.get()
            val isAppDark = ThemeManager.isDarkTheme(appCtx)
            val needStacked = config.style == BreezeWidgetStyle.WATERCOLOR_GALLERY
            val manager = AppWidgetManager.getInstance(appCtx)
            val resolvedOptions = options ?: runCatching { manager.getAppWidgetOptions(appWidgetId) }.getOrNull()

            val isSystemDark = isSystemNightMode(appCtx)
            fun pushOnce(art: WidgetLoadedArtwork, activeSnap: BreezeWidgetPlaybackSnapshot) {
                val palette = resolveBreezeWidgetPalette(
                    config = config,
                    isAppDark = isAppDark,
                    coverSeedColor = art.extractedPalette?.dominantAccent,
                    coverSecondaryColor = art.extractedPalette?.secondaryAccent,
                    coverTertiaryColor = art.extractedPalette?.tertiaryAccent,
                    isSystemDark = isSystemDark
                )
                pushSingleWidgetWithFallback(
                    appCtx = appCtx,
                    manager = manager,
                    sizeClass = sizeClass,
                    providerClass = providerClass,
                    appWidgetId = appWidgetId,
                    config = config,
                    snap = activeSnap,
                    palette = palette,
                    artwork = art,
                    options = resolvedOptions
                )
            }

            val (cachedArt, fullyReady) = BreezeWidgetArtPipeline.peekCachedArtwork(snap, needStacked)
            pushOnce(cachedArt, snap)

            if (!fullyReady) {
                val loadedArtwork = BreezeWidgetArtPipeline.loadArtwork(
                    context = appCtx,
                    snapshot = snap,
                    needStackedNextCovers = needStacked
                )
                if (loadedArtwork.primaryCover != null || loadedArtwork.nextCover1 != null || loadedArtwork.nextCover2 != null) {
                    val latestSnap = cachedSnapshot.get()
                    if (latestSnap.songId == snap.songId && latestSnap.coverUrl == snap.coverUrl) {
                        pushOnce(loadedArtwork, latestSnap)
                    }
                }
            }
        }
    }

    private fun isScreenInteractive(context: Context): Boolean {
        return com.concept.music.service.SystemLyricBridge.isScreenInteractive(context)
    }
}
