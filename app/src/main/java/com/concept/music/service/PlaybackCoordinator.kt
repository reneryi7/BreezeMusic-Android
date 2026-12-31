package com.concept.music.service

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import com.concept.music.data.kugou.KugouSigner
import com.concept.music.data.kugou.suspendRunCatching
import com.concept.music.data.model.AudioQuality
import com.concept.music.data.model.Song
import com.concept.music.data.vip.VipManager
import com.concept.music.ui.viewmodel.PlayMode
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/**
 * Application/Service 级常驻后台播放与持久化协调器：
 * 1. 解耦 `MainActivity` / `MusicPlayerViewModel` 生命周期与后台播放控制；
 * 2. 当 `MainActivity` 在后台被回收或桌面微件冷启动唤醒服务时，接管播放/暂停与上下首切歌；
 * 3. 提供独立于 `viewModelScope` 的单线程串行 IO 协程池，保障大队列序列化不阻塞主线程且退出时落盘不中断。
 */
object PlaybackCoordinator {
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val persistDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val ioScope = CoroutineScope(SupervisorJob() + persistDispatcher)

    private const val QUEUE_STORAGE_DIR_NAME = "playback_queues"
    private val SAFE_SCOPE_FILE_KEY_REGEX = Regex("[^a-zA-Z0-9_\\-]")

    /**
     * 短期内刚解析过的酷狗防盗链 URL 安全复用窗口（15 分钟）：
     * 配合 SimpleCache 已落盘的流头与断点窗口，支持热重启/短暂切出重进时零网络等待秒起播。
     */
    internal const val FRESH_RESOLVED_URL_MAX_AGE_MS = 15L * 60L * 1000L

    /**
     * 无版权/下架曲目连续自动跳播上限，防止整队列均不可播时陷入无限循环。
     */
    internal const val MAX_CONSECUTIVE_UNAVAILABLE_SKIPS = 10

    /**
     * 精准识别「无版权 / 已下架 / 暂无可用播放链接 / 403/404/410」错误（供前台 ViewModel 与后台协调器共用）：
     * 严格排除离线隔离与网络超时/断连等非版权故障，防止断网时误跳过整个播放队列。
     */
    internal fun isCopyrightOrUnavailablePlaybackError(
        song: Song?,
        throwable: Throwable? = null,
        errorMessage: String? = throwable?.message
    ): Boolean {
        val msg = errorMessage.orEmpty()
        val causeMsg = throwable?.cause?.message.orEmpty()
        val combined = if (causeMsg.isNotBlank() && !msg.contains(causeMsg)) "$msg $causeMsg" else msg
        val lower = combined.lowercase()

        val hasExplicitCopyrightSignal =
            combined.contains("暂无播放版权") ||
                combined.contains("暂无版权") ||
                combined.contains("无版权") ||
                combined.contains("无播放版权") ||
                combined.contains("版权限制") ||
                combined.contains("已下架") ||
                combined.contains("版权")

        if (hasExplicitCopyrightSignal) return true

        if (throwable is PlaybackException) {
            when (throwable.errorCode) {
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> return false
                PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> return true
                PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> {
                    val badHttpCode = lower.contains("403") || lower.contains("404") || lower.contains("410")
                    if (badHttpCode) return true
                }
            }
        }

        val isTransientNetworkOrOfflineError =
            combined.contains("已关闭「网络访问") ||
                combined.contains("离线隔离") ||
                lower.contains("unable to resolve host") ||
                lower.contains("unknownhostexception") ||
                lower.contains("failed to connect") ||
                lower.contains("connectexception") ||
                lower.contains("sockettimeout") ||
                lower.contains("timeout") ||
                lower.contains("connection reset") ||
                lower.contains("network is unreachable") ||
                combined.contains("网络异常") ||
                combined.contains("网络连接") ||
                combined.contains("请求超时")
        if (isTransientNetworkOrOfflineError) {
            return false
        }

        if (song?.copyrightUnavailable == true) return true

        return combined.contains("暂未获取到播放链接") ||
            combined.contains("无法获取歌曲播放地址") ||
            combined.contains("无法获取播放地址") ||
            combined.contains("无播放链接") ||
            combined.contains("暂无播放源") ||
            combined.contains("无可播放") ||
            combined.contains("音频资源不存在") ||
            combined.contains("本地音频文件路径已失效") ||
            lower.contains("http 403") ||
            lower.contains("http 404") ||
            lower.contains("http 410") ||
            lower.contains("response code: 403") ||
            lower.contains("response code: 404") ||
            lower.contains("response code: 410")
    }

    /**
     * 统一的持久化曲目恢复清洗规则（供 Application 并发预热、ViewModel 恢复与后台协调器共用）：
     * 确保伪 Hi-Res 降级后的有效音质列表与 Hash 在全链路 100% 一致，杜绝预热与正式起播 Cache Key 错位双发请求。
     */
    fun sanitizePersistedStartupSong(rawSong: Song, alreadySanitized: Boolean = false): Song {
        val s = if (alreadySanitized) rawSong else rawSong.sanitizeFromJson()
        if (!s.isHiRes || s.isCloudSong || s.isLocalSong) return s
        val realHiRes = s.hashHiRes.isNotBlank() &&
            !s.hashHiRes.equals(s.hash320, ignoreCase = true) &&
            !s.hashHiRes.equals(s.hash128, ignoreCase = true)
        if (realHiRes) return s
        val flacFallback = s.hashFlac.ifBlank { s.hashHiRes }
        val cleanedQualities = s.effectiveQualities.filter { it != AudioQuality.HI_RES }.let { q ->
            if (flacFallback.isNotBlank() && AudioQuality.LOSSLESS !in q) q + AudioQuality.LOSSLESS else q
        }.ifEmpty { listOf(AudioQuality.STANDARD) }
        return s.copy(
            hashHiRes = "",
            hashFlac = flacFallback,
            isHiRes = false,
            isLossless = flacFallback.isNotBlank() || (s.isLossless && !s.isHiRes),
            availableQualities = cleanedQualities
        )
    }

    /**
     * 判断当前是否明确处于蜂窝移动网络（且未连接 Wi-Fi / 以太网）。
     * 用于「仅 Wi-Fi 无损」音质降级与移动网络下抑制非必要的下一首预缓存流量消耗。
     */
    fun isOnMeteredCellular(context: Context?): Boolean {
        if (context == null) return false
        return runCatching {
            val appCtx = context.applicationContext ?: context
            val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
                ?: return@runCatching false
            val net = cm.activeNetwork ?: return@runCatching false
            val caps = cm.getNetworkCapabilities(net) ?: return@runCatching false
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) &&
                !caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) &&
                !caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
        }.getOrDefault(false)
    }

    /**
     * 统一的网络感知有效音质解析（仅在明确处于蜂窝移动网络且未连接 Wi-Fi/以太网时按开关将无损降级为 320K）：
     * 规避 VPN 隧道或冷启动瞬态 activeNetwork 为空导致的音质误降级与预热失配。
     */
    fun resolveStartupNetworkAwareQuality(
        context: Context?,
        preferred: AudioQuality,
        wifiOnlyLossless: Boolean
    ): AudioQuality {
        if (!wifiOnlyLossless || preferred <= AudioQuality.HIGH || context == null) {
            return preferred
        }
        return if (isOnMeteredCellular(context)) AudioQuality.HIGH else preferred
    }

    private fun resolveQueueStorageDir(context: Context?): java.io.File? {
        if (context == null) return null
        return runCatching {
            val base = context.applicationContext?.filesDir ?: context.filesDir ?: return@runCatching null
            java.io.File(base, QUEUE_STORAGE_DIR_NAME).apply {
                if (!exists()) mkdirs()
            }
        }.getOrNull()
    }

    private fun queueFileForScope(dir: java.io.File, prefix: String, userScopeKey: String): java.io.File {
        val safeScope = userScopeKey.ifBlank { "guest" }.replace(SAFE_SCOPE_FILE_KEY_REGEX, "_")
        return java.io.File(dir, "${prefix}_${safeScope}.json")
    }

    private fun writeTextAtomically(target: java.io.File, content: String) {
        val tmp = java.io.File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (!tmp.renameTo(target)) {
            target.writeText(content, Charsets.UTF_8)
            runCatching { tmp.delete() }
        }
    }

    /**
     * 主线程 O(1) 轻量检测是否存在待恢复的队列或历史队列（仅检查文件长度或旧版遗留 Prefs 键，零大文本读取开销）
     */
    fun hasPersistedQueueOrRecent(
        context: Context?,
        prefs: SharedPreferences,
        userId: String?
    ): Boolean {
        val scopeKey = userId ?: "guest"
        val dir = resolveQueueStorageDir(context)
        if (dir != null) {
            val qFile = queueFileForScope(dir, "queue", scopeKey)
            val rFile = queueFileForScope(dir, "recent_queues", scopeKey)
            if ((qFile.exists() && qFile.length() > 2L) || (rFile.exists() && rFile.length() > 2L)) {
                return true
            }
        }
        if (prefs.contains("saved_queue_json_$scopeKey") || prefs.contains("saved_recent_queues_json_$scopeKey")) {
            return true
        }
        return userId == null && (prefs.contains("saved_queue_json") || prefs.contains("saved_recent_queues_json"))
    }

    /**
     * 从独立队列文件读取当前队列 JSON；若升级后首次启动仅旧版 SharedPreferences 含有数据，
     * 自动无缝回退读取并异步迁移至独立文件、清理 SharedPreferences 巨型键。
     */
    fun readPersistedQueueJson(
        context: Context?,
        prefs: SharedPreferences,
        userId: String?
    ): String? {
        val scopeKey = userId ?: "guest"
        val dir = resolveQueueStorageDir(context)
        if (dir != null) {
            val qFile = queueFileForScope(dir, "queue", scopeKey)
            if (qFile.exists()) {
                val text = runCatching { qFile.readText(Charsets.UTF_8) }.getOrNull()
                if (!text.isNullOrBlank()) return text
            }
        }
        val legacy = prefs.getString("saved_queue_json_$scopeKey", null)
            ?: if (userId == null) prefs.getString("saved_queue_json", null) else null
        if (!legacy.isNullOrBlank() && dir != null) {
            ioScope.launch {
                runCatching {
                    writeTextAtomically(queueFileForScope(dir, "queue", scopeKey), legacy)
                    prefs.edit()
                        .remove("saved_queue_json_$scopeKey")
                        .apply { if (userId == null) remove("saved_queue_json") }
                        .apply()
                }
            }
        }
        return legacy
    }

    /**
     * 从独立文件读取最近 5 组历史队列 JSON（支持旧版 SharedPreferences 自动平滑迁移瘦身）
     */
    fun readPersistedRecentQueuesJson(
        context: Context?,
        prefs: SharedPreferences,
        userId: String?
    ): String? {
        val scopeKey = userId ?: "guest"
        val dir = resolveQueueStorageDir(context)
        if (dir != null) {
            val rFile = queueFileForScope(dir, "recent_queues", scopeKey)
            if (rFile.exists()) {
                val text = runCatching { rFile.readText(Charsets.UTF_8) }.getOrNull()
                if (!text.isNullOrBlank()) return text
            }
        }
        val legacy = prefs.getString("saved_recent_queues_json_$scopeKey", null)
            ?: if (userId == null) prefs.getString("saved_recent_queues_json", null) else null
        if (!legacy.isNullOrBlank() && dir != null) {
            ioScope.launch {
                runCatching {
                    writeTextAtomically(queueFileForScope(dir, "recent_queues", scopeKey), legacy)
                    prefs.edit()
                        .remove("saved_recent_queues_json_$scopeKey")
                        .apply { if (userId == null) remove("saved_recent_queues_json") }
                        .apply()
                }
            }
        }
        return legacy
    }

    /**
     * 在单线程持久化 IO 协程内将大体积队列 JSON 写入独立文件（仅在无 filesDir 的纯 JVM 测试环境中回退至 SharedPreferences），
     * 并主动剥离 concept_player_prefs 中的巨型 JSON 字段，根治 awaitLoadedLocked 主线程卡顿与每 5 秒进度保存写放大。
     */
    fun writePersistedQueuePayloadsInIo(
        context: Context?,
        editor: SharedPreferences.Editor,
        userScopeKey: String,
        queueJson: String?,
        recentJson: String? = null
    ) {
        val dir = resolveQueueStorageDir(context)
        if (dir != null) {
            if (queueJson != null) {
                runCatching { writeTextAtomically(queueFileForScope(dir, "queue", userScopeKey), queueJson) }
            }
            if (recentJson != null) {
                runCatching { writeTextAtomically(queueFileForScope(dir, "recent_queues", userScopeKey), recentJson) }
            }
            editor.remove("saved_queue_json_$userScopeKey")
            editor.remove("saved_recent_queues_json_$userScopeKey")
            editor.remove("saved_queue_json")
            editor.remove("saved_recent_queues_json")
        } else {
            if (queueJson != null) {
                editor.putString("saved_queue_json_$userScopeKey", queueJson)
                if (userScopeKey == "guest") editor.putString("saved_queue_json", queueJson) else editor.remove("saved_queue_json")
            }
            if (recentJson != null) {
                editor.putString("saved_recent_queues_json_$userScopeKey", recentJson)
                if (userScopeKey == "guest") editor.putString("saved_recent_queues_json", recentJson) else editor.remove("saved_recent_queues_json")
            }
        }
    }

    @Volatile
    var onTogglePlayDelegate: (() -> Boolean)? = null

    @Volatile
    var onExplicitPlayDelegate: (() -> Boolean)? = null

    @Volatile
    var onExplicitPauseDelegate: (() -> Boolean)? = null

    @Volatile
    var onResumePlayDelegate: (() -> Boolean)? = null

    @Volatile
    var onSkipToPreviousDelegate: (() -> Boolean)? = null

    @Volatile
    var onSkipToNextDelegate: (() -> Boolean)? = null

    @Volatile
    var currentSongFavoriteSnapshot: Boolean = false

    @Volatile
    var onToggleFavoriteDelegate: ((desiredFavorite: Boolean?) -> Unit)? = null

    fun updateCurrentSongFavoriteState(isFavorite: Boolean) {
        if (currentSongFavoriteSnapshot == isFavorite) return
        currentSongFavoriteSnapshot = isFavorite
        PlaybackService.refreshMediaNotificationCustomLayout()
        PlaybackService.notifyFavoriteMetadataUpdated()
    }

    /**
     * 供系统媒体通知栏、锁屏卡片、控制中心、ColorOS 流体云/各家灵动岛及桌面小组件统一调用的收藏切换入口：
     * - App 前台存活时委托至 `LibraryViewModel.toggleFavorite`，实现播放页红心/歌单/小组件/通知栏全端零延迟联动；
     * - App 纯后台（Activity 已销毁）时自动回退至后台直连云端「我喜欢」歌单同步通道。
     */
    fun handleToggleFavoriteFromMediaControl(context: Context, desiredFavorite: Boolean? = null) {
        val delegate = onToggleFavoriteDelegate
        if (delegate != null) {
            mainScope.launch(Dispatchers.Main.immediate) {
                runCatching { delegate(desiredFavorite) }
            }
            return
        }
        handleToggleFavoriteFromWidget(context, desiredFavorite)
    }

    @Volatile
    var onExternalCarSongSelectedDelegate: ((resolvedSong: Song, queue: List<Song>, index: Int, isPersonalFm: Boolean) -> Unit)? = null

    fun adoptCarSelectedSongInBackground(
        context: Context,
        resolvedSong: Song,
        queue: List<Song>,
        isPersonalFm: Boolean
    ) {
        val appCtx = context.applicationContext
        val idx = queue.indexOfFirst { it.id == resolvedSong.id }.coerceAtLeast(0)
        val prefs = appCtx.getSharedPreferences("concept_player_prefs", Context.MODE_PRIVATE)
        val modeName = prefs.getString("play_mode", PlayMode.REPEAT_ALL.name) ?: PlayMode.REPEAT_ALL.name
        val playMode = runCatching { PlayMode.valueOf(modeName) }.getOrDefault(PlayMode.REPEAT_ALL)
        syncQueueSnapshot(queue, idx, playMode.name)
        if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
            ListenStatsCoordinator.registerSongs(queue)
            ListenStatsCoordinator.prepareMediaItemLoad(resolvedSong, preserveSession = false)
        }

        val delegate = onExternalCarSongSelectedDelegate
        if (delegate != null) {
            mainScope.launch {
                delegate(resolvedSong, queue, idx, isPersonalFm)
            }
            return
        }

        // 若前台 ViewModel 未挂载（如手机锁屏状态下直接从车机大屏选歌点播），由后台协调器独立拉取歌词与持久化队列
        val userScopeKey = runCatching { VipManager.accounts.state.value.currentId ?: "guest" }.getOrDefault("guest")
        persistAsync(prefs) {
            val cleanQueue = queue.map { s -> if (s.isLocalSong) s else s.copy(playUrl = "") }
            val qJson = KugouSigner.gson.toJson(cleanQueue)
            val cleanCur = if (resolvedSong.isLocalSong) resolvedSong else resolvedSong.copy(playUrl = "")
            putString("saved_current_song_json_$userScopeKey", KugouSigner.gson.toJson(cleanCur))
            writePersistedQueuePayloadsInIo(appCtx, this, userScopeKey, queueJson = qJson)
            putInt("saved_current_index_$userScopeKey", idx)
            putLong("saved_position_ms_$userScopeKey", 0L)
            putBoolean("saved_is_personal_fm_$userScopeKey", isPersonalFm)
            putString("saved_queue_source_key_$userScopeKey", if (isPersonalFm) "personal_fm" else "")
            putInt("saved_current_index", idx)
            putLong("saved_position_ms", 0L)
        }
        val next1 = if (queue.size > 1) queue[(idx + 1) % queue.size].takeIf { it.id != resolvedSong.id } else null
        val next2 = if (queue.size > 2) queue[(idx + 2) % queue.size].takeIf { it.id != resolvedSong.id && it.id != next1?.id } else null
        val likedList = runCatching { VipManager.discoverCache.getLikedSongs(userScopeKey.takeIf { it != "guest" }) }.getOrDefault(emptyList())
        val isLikedNow = likedList.any { com.concept.music.data.repository.isSameMusicTrack(it, resolvedSong) } || resolvedSong.isFavorite
        ConceptMusicWidgetUpdater.updateFromSong(
            context = appCtx,
            song = resolvedSong,
            nextSong1 = next1,
            nextSong2 = next2,
            isPlaying = true,
            isFavorite = isLikedNow,
            playMode = playMode,
            positionMs = 0L,
            durationMs = resolvedSong.durationMs,
            clearLyrics = true
        )
        SystemLyricBridge.updatePlaybackSnapshot(
            song = resolvedSong,
            lyricData = com.concept.music.data.model.LyricData.Empty,
            currentLyricIndex = -1,
            currentPositionMs = 0L,
            isPlaying = true,
            playMode = playMode
        )
        PlaybackService.notifyCarAvrcpLyricDataUpdated()
        mainScope.launch {
            val fetchedLyric = withContext(Dispatchers.IO) {
                suspendRunCatching { VipManager.lyric.getLyric(resolvedSong) }.getOrNull()
            } ?: com.concept.music.data.model.LyricData.Empty
            SystemLyricBridge.updatePlaybackSnapshot(
                song = resolvedSong,
                lyricData = fetchedLyric,
                currentLyricIndex = if (fetchedLyric.lines.isNotEmpty()) fetchedLyric.getLineIndexAt(0L) else -1,
                currentPositionMs = 0L,
                isPlaying = true,
                playMode = playMode
            )
            PlaybackService.notifyCarAvrcpLyricDataUpdated()
        }
    }

    @Volatile
    private var cachedQueue: List<Song> = emptyList()

    @Volatile
    private var cachedIndex: Int = 0

    @Volatile
    private var cachedPlayModeName: String = PlayMode.REPEAT_ALL.name

    @Volatile
    private var bgResolveJob: Job? = null

    @Volatile
    private var bgPreloadJob: Job? = null

    @Volatile
    private var bgLyricSnapshotJob: Job? = null

    fun cancelBackgroundResolve() {
        bgResolveJob?.cancel()
        bgResolveJob = null
        bgPreloadJob?.cancel()
        bgPreloadJob = null
    }

    fun syncQueueSnapshot(queue: List<Song>, currentIndex: Int, playModeName: String) {
        cachedQueue = queue
        cachedIndex = currentIndex
        cachedPlayModeName = playModeName
    }

    private data class BackgroundQueueContext(
        val prefs: SharedPreferences,
        val userScopeKey: String,
        val queue: List<Song>,
        val baseIndex: Int,
        val playMode: PlayMode,
        val effectiveQuality: AudioQuality,
        val savedSpeed: Float,
        val savedPitch: Float,
        val savedPositionMs: Long
    )

    private fun hasAnyPersistedQueueQuickCheck(context: Context): Boolean {
        if (cachedQueue.isNotEmpty()) return true
        val dir = resolveQueueStorageDir(context)
        if (dir != null) {
            val hasQueueFile = runCatching {
                dir.listFiles()?.any { f ->
                    f.isFile && f.name.startsWith("queue_") && f.name.endsWith(".json") && f.length() > 2L
                } == true
            }.getOrDefault(false)
            if (hasQueueFile) return true
        }
        val prefs = runCatching {
            context.applicationContext.getSharedPreferences("concept_player_prefs", Context.MODE_PRIVATE)
        }.getOrNull() ?: return false
        val currentUid = runCatching { VipManager.accounts.state.value.currentId }.getOrNull()
        val scopeKey = currentUid ?: "guest"
        return prefs.contains("saved_queue_json_$scopeKey") ||
            prefs.contains("saved_queue_json") ||
            prefs.contains("saved_current_song_json_$scopeKey")
    }

    private suspend fun loadBackgroundQueueContextInIo(appCtx: Context): BackgroundQueueContext? =
        withContext(Dispatchers.IO) {
            runCatching { VipManager.initialize(appCtx) }
            val prefs = appCtx.getSharedPreferences("concept_player_prefs", Context.MODE_PRIVATE)
            val userScopeKey = runCatching { VipManager.accounts.state.value.currentId ?: "guest" }
                .getOrDefault("guest")
            val activeUid = userScopeKey.takeIf { it != "guest" }
            val memoryQueue = cachedQueue
            val queue: List<Song> = if (memoryQueue.isNotEmpty()) {
                memoryQueue
            } else {
                val queueJson = readPersistedQueueJson(appCtx, prefs, activeUid)
                val parsedQueue = if (queueJson.isNullOrBlank()) {
                    emptyList()
                } else {
                    runCatching {
                        val type = object : TypeToken<List<Song>>() {}.type
                        KugouSigner.gson.fromJson<List<Song>>(queueJson, type)
                            ?.map { sanitizePersistedStartupSong(it) }
                            .orEmpty()
                    }.getOrDefault(emptyList())
                }
                parsedQueue.ifEmpty {
                    val singleJson = prefs.getString("saved_current_song_json_$userScopeKey", null)
                    if (singleJson.isNullOrBlank()) {
                        emptyList()
                    } else {
                        runCatching {
                            KugouSigner.gson.fromJson(singleJson, Song::class.java)
                                ?.let { listOf(sanitizePersistedStartupSong(it)) }
                                .orEmpty()
                        }.getOrDefault(emptyList())
                    }
                }
            }
            if (queue.isEmpty()) return@withContext null

            val baseIndex = if (memoryQueue.isNotEmpty()) {
                cachedIndex
            } else {
                prefs.getInt("saved_current_index_$userScopeKey", prefs.getInt("saved_current_index", 0))
            }.coerceIn(0, queue.lastIndex)

            val modeName = if (memoryQueue.isNotEmpty()) {
                cachedPlayModeName
            } else {
                prefs.getString("play_mode", PlayMode.REPEAT_ALL.name) ?: PlayMode.REPEAT_ALL.name
            }
            val playMode = runCatching { PlayMode.valueOf(modeName) }.getOrDefault(PlayMode.REPEAT_ALL)

            val savedQuality = runCatching {
                AudioQuality.valueOf(
                    prefs.getString("preferred_quality_v2", AudioQuality.HIGH.name) ?: AudioQuality.HIGH.name
                )
            }.getOrDefault(AudioQuality.HIGH)
            val wifiOnlyLossless = prefs.getBoolean("wifi_only_lossless", false)
            val effectiveQuality = resolveStartupNetworkAwareQuality(
                context = appCtx,
                preferred = savedQuality,
                wifiOnlyLossless = wifiOnlyLossless
            )
            val savedSpeed = prefs.getFloat("playback_speed", 1.0f).coerceIn(0.5f, 2.0f)
            val savedPitch = prefs.getFloat("playback_pitch", 1.0f).coerceIn(0.5f, 2.0f)
            val savedPositionMs = prefs.getLong(
                "saved_position_ms_$userScopeKey",
                prefs.getLong("saved_position_ms", 0L)
            ).coerceAtLeast(0L)

            BackgroundQueueContext(
                prefs = prefs,
                userScopeKey = userScopeKey,
                queue = queue,
                baseIndex = baseIndex,
                playMode = playMode,
                effectiveQuality = effectiveQuality,
                savedSpeed = savedSpeed,
                savedPitch = savedPitch,
                savedPositionMs = savedPositionMs
            )
        }

    /**
     * 当 App 在后台通过系统通知栏或 OPPO 流体云快捷开启桌面歌词时，
     * 确保 `SystemLyricBridge` 已持有当前播放曲目与歌词快照（队列读取与 Gson 反序列化全程在 Dispatchers.IO 执行）。
     */
    fun ensureDesktopLyricSongSnapshot(context: Context) {
        if (SystemLyricBridge.currentSongSnapshot != null && SystemLyricBridge.currentLyricSnapshot.lines.isNotEmpty()) {
            return
        }
        val appCtx = context.applicationContext
        bgLyricSnapshotJob?.cancel()
        bgLyricSnapshotJob = mainScope.launch {
            val loaded = loadBackgroundQueueContextInIo(appCtx) ?: return@launch
            val targetSong = loaded.queue.getOrNull(loaded.baseIndex) ?: return@launch

            if (SystemLyricBridge.currentSongSnapshot == null) {
                SystemLyricBridge.updatePlaybackSnapshot(
                    song = targetSong,
                    lyricData = SystemLyricBridge.currentLyricSnapshot,
                    currentLyricIndex = SystemLyricBridge.currentLineIndexSnapshot,
                    currentPositionMs = loaded.savedPositionMs,
                    isPlaying = SystemLyricBridge.isPlayingSnapshot
                )
            }
            if (SystemLyricBridge.currentLyricSnapshot.lines.isEmpty()) {
                val fetchedLyric = withContext(Dispatchers.IO) {
                    suspendRunCatching { VipManager.lyric.getLyric(targetSong) }.getOrNull()
                }
                if (fetchedLyric != null &&
                    fetchedLyric.lines.isNotEmpty() &&
                    (SystemLyricBridge.currentSongSnapshot == null ||
                        SystemLyricBridge.currentSongSnapshot?.id == targetSong.id)
                ) {
                    val lineIdx = fetchedLyric.getLineIndexAt(SystemLyricBridge.currentPositionMsSnapshot).coerceAtLeast(0)
                    SystemLyricBridge.updatePlaybackSnapshot(
                        song = targetSong,
                        lyricData = fetchedLyric,
                        currentLyricIndex = lineIdx,
                        currentPositionMs = SystemLyricBridge.currentPositionMsSnapshot,
                        isPlaying = SystemLyricBridge.isPlayingSnapshot
                    )
                }
            }
        }
    }

    fun persistAsync(prefs: SharedPreferences, block: SharedPreferences.Editor.() -> Unit): Job {
        return ioScope.launch {
            runCatching {
                val editor = prefs.edit()
                editor.block()
                editor.apply()
            }
        }
    }

    fun handleTogglePlay(context: Context, player: Player?): Boolean {
        onTogglePlayDelegate?.let { delegate ->
            if (delegate()) return true
        }
        val activePlayer = player ?: return false
        if (activePlayer.mediaItemCount > 0) {
            val targetPlay = !activePlayer.isPlaying
            if (targetPlay) {
                if (activePlayer.playbackState == Player.STATE_ENDED) {
                    activePlayer.seekTo(0L)
                } else if (activePlayer.playbackState == Player.STATE_IDLE) {
                    activePlayer.prepare()
                }
                activePlayer.play()
            } else {
                activePlayer.pause()
            }
            AmbientSoundManager.onMusicPlayStateChanged(targetPlay)
            ConceptMusicWidgetUpdater.updateState(context.applicationContext, isPlaying = targetPlay)
            return true
        }
        return playFromBackgroundQueue(context, activePlayer, offsetDelta = 0)
    }

    /**
     * 当插入有线耳机或连接蓝牙耳机时触发自动开始播放（仅在当前未播放时启动，绝不误暂停正在播放的音乐）
     */
    fun handleResumeOnHeadsetConnected(context: Context, player: Player?): Boolean {
        if (player?.isPlaying == true) return false
        onResumePlayDelegate?.let { delegate ->
            if (delegate()) return true
        }
        val activePlayer = player ?: return false
        if (activePlayer.isPlaying) return false
        if (activePlayer.mediaItemCount > 0) {
            if (activePlayer.playbackState == Player.STATE_ENDED) {
                activePlayer.seekTo(0L)
            } else if (activePlayer.playbackState == Player.STATE_IDLE) {
                activePlayer.prepare()
            }
            AmbientSoundManager.prepareForAppMusicPlayback()
            activePlayer.play()
            AmbientSoundManager.onMusicPlayStateChanged(true)
            ConceptMusicWidgetUpdater.updateState(context.applicationContext, isPlaying = true)
            return true
        }
        return playFromBackgroundQueue(context, activePlayer, offsetDelta = 0)
    }

    fun handleExplicitPlay(context: Context, player: Player?): Boolean {
        onExplicitPlayDelegate?.let { delegate ->
            if (delegate()) return true
        }
        if (player?.isPlaying == true) return true
        return handleResumeOnHeadsetConnected(context, player)
    }

    fun handleExplicitPause(context: Context, player: Player?): Boolean {
        onExplicitPauseDelegate?.let { delegate ->
            if (delegate()) return true
        }
        val activePlayer = player ?: return false
        if (!activePlayer.isPlaying && !activePlayer.playWhenReady) return true
        activePlayer.pause()
        AmbientSoundManager.onMusicPlayStateChanged(false)
        ConceptMusicWidgetUpdater.updateState(context.applicationContext, isPlaying = false)
        return true
    }

    fun handleSkipToPrevious(context: Context, player: Player?): Boolean {
        onSkipToPreviousDelegate?.let { delegate ->
            if (delegate()) return true
        }
        val activePlayer = player ?: return false
        return playFromBackgroundQueue(context, activePlayer, offsetDelta = -1)
    }

    fun handleSkipToNext(context: Context, player: Player?): Boolean {
        onSkipToNextDelegate?.let { delegate ->
            if (delegate()) return true
        }
        val activePlayer = player ?: return false
        return playFromBackgroundQueue(context, activePlayer, offsetDelta = 1)
    }

    private fun playFromBackgroundQueue(
        context: Context,
        player: Player,
        offsetDelta: Int
    ): Boolean {
        val appCtx = context.applicationContext
        if (!hasAnyPersistedQueueQuickCheck(appCtx)) return false

        bgResolveJob?.cancel()
        bgResolveJob = mainScope.launch {
            val bgCtx = loadBackgroundQueueContextInIo(appCtx)
            if (bgCtx == null || bgCtx.queue.isEmpty()) {
                if (isActive && player === PlaybackService.activePlayerOrNull()) {
                    runCatching { player.pause() }
                }
                if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
                    AmbientSoundManager.onMusicPlayStateChanged(false)
                }
                ConceptMusicWidgetUpdater.updateState(appCtx, isPlaying = false)
                return@launch
            }

            val queue = bgCtx.queue
            val baseIndex = bgCtx.baseIndex
            val playMode = bgCtx.playMode
            val initialTargetIdx = when {
                offsetDelta == 0 -> baseIndex
                playMode == PlayMode.SHUFFLE && queue.size > 1 -> {
                    var r = Random.nextInt(queue.size)
                    if (r == baseIndex) r = (baseIndex + 1) % queue.size
                    r
                }
                offsetDelta > 0 -> (baseIndex + 1) % queue.size
                else -> if (baseIndex - 1 < 0) queue.lastIndex else baseIndex - 1
            }
            if (initialTargetIdx !in queue.indices) return@launch
            syncQueueSnapshot(queue, initialTargetIdx, playMode.name)

            // offsetDelta == 0（车机点火/耳机插拔后台恢复续播当前曲目）时保留熄火前的毫秒级断点进度，切歌时归零
            val initialResumePosMs = if (offsetDelta == 0) bgCtx.savedPositionMs else 0L
            val stepDirection = if (offsetDelta < 0) -1 else 1

            resolveAndStartBackgroundTrack(
                appCtx = appCtx,
                player = player,
                bgCtx = bgCtx,
                initialTargetIdx = initialTargetIdx,
                initialResumePosMs = initialResumePosMs,
                stepDirection = stepDirection,
                resetSavedPositionIfSameIndex = offsetDelta != 0,
                preserveSessionForInitial = false
            )
        }
        return true
    }

    /**
     * 纯后台（ViewModel 已脱离）播放报错自愈兜底：
     * 1. 先在 IO 线程剔除可能损坏的音频分片缓存并清除该曲目内存过期 URL；
     * 2. `!forceSkipToNext` 时优先重新解析当前曲目全新防盗链 URL 并断点续播（保持听歌会话不重复计次）；
     * 3. 当前曲目刷新失败/确认无版权，或 `forceSkipToNext == true` 时自动跳播下一首可播曲目，彻底杜绝纯后台停播卡死。
     */
    internal fun recoverFromBackgroundPlaybackError(
        context: Context,
        player: Player,
        failedMediaId: String?,
        failedCacheKey: String?,
        resumePositionMs: Long = 0L,
        forceSkipToNext: Boolean = false
    ): Boolean {
        val appCtx = context.applicationContext
        bgResolveJob?.cancel()
        bgResolveJob = mainScope.launch {
            if (!failedCacheKey.isNullOrBlank()) {
                AudioCacheManager.evictCacheKey(appCtx, failedCacheKey)
            }
            val bgCtx = loadBackgroundQueueContextInIo(appCtx)
            if (bgCtx == null || bgCtx.queue.isEmpty()) {
                if (isActive && player === PlaybackService.activePlayerOrNull()) {
                    runCatching { player.pause() }
                }
                if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
                    AmbientSoundManager.onMusicPlayStateChanged(false)
                }
                ConceptMusicWidgetUpdater.updateState(appCtx, isPlaying = false)
                return@launch
            }

            val queue = bgCtx.queue
            val matchedIdx = if (!failedMediaId.isNullOrBlank()) {
                queue.indexOfFirst { it.id == failedMediaId }
            } else {
                -1
            }
            val curIdx = if (matchedIdx in queue.indices) matchedIdx else bgCtx.baseIndex
            queue.getOrNull(curIdx)?.let { failedSong ->
                withContext(Dispatchers.IO) {
                    runCatching { VipManager.music.clearSongPlaybackCache(failedSong) }
                }
            }

            if (forceSkipToNext && queue.size <= 1) {
                if (isActive && player === PlaybackService.activePlayerOrNull()) {
                    runCatching { player.pause() }
                }
                if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
                    AmbientSoundManager.onMusicPlayStateChanged(false)
                }
                ConceptMusicWidgetUpdater.updateState(appCtx, isPlaying = false)
                return@launch
            }

            val initialTargetIdx = if (forceSkipToNext) {
                if (bgCtx.playMode == PlayMode.SHUFFLE && queue.size > 1) {
                    var r = Random.nextInt(queue.size)
                    if (r == curIdx) r = (curIdx + 1) % queue.size
                    r
                } else {
                    (curIdx + 1) % queue.size
                }
            } else {
                curIdx
            }
            val initialResumePosMs = if (forceSkipToNext) 0L else resumePositionMs.coerceAtLeast(0L)
            syncQueueSnapshot(queue, initialTargetIdx, bgCtx.playMode.name)

            resolveAndStartBackgroundTrack(
                appCtx = appCtx,
                player = player,
                bgCtx = bgCtx,
                initialTargetIdx = initialTargetIdx,
                initialResumePosMs = initialResumePosMs,
                stepDirection = 1,
                resetSavedPositionIfSameIndex = forceSkipToNext,
                preserveSessionForInitial = !forceSkipToNext
            )
        }
        return true
    }

    private suspend fun kotlinx.coroutines.CoroutineScope.resolveAndStartBackgroundTrack(
        appCtx: Context,
        player: Player,
        bgCtx: BackgroundQueueContext,
        initialTargetIdx: Int,
        initialResumePosMs: Long,
        stepDirection: Int,
        resetSavedPositionIfSameIndex: Boolean,
        preserveSessionForInitial: Boolean
    ) {
        val queue = bgCtx.queue
        val playMode = bgCtx.playMode
        val prefs = bgCtx.prefs
        val userScopeKey = bgCtx.userScopeKey
        val effectiveQuality = bgCtx.effectiveQuality
        val maxAttempts = minOf(queue.size, MAX_CONSECUTIVE_UNAVAILABLE_SKIPS).coerceAtLeast(1)

        var attemptIdx = initialTargetIdx
        var attempts = 0
        val visited = HashSet<Int>(maxAttempts * 2)
        var resolvedSong: Song? = null
        var resolvedIdx = initialTargetIdx
        var resolvedPlayback: com.concept.music.data.kugou.PlaybackResult? = null
        var resolvedResumePosMs = initialResumePosMs

        while (isActive && attempts < maxAttempts && visited.add(attemptIdx)) {
            attempts++
            val candidate = queue[attemptIdx]
            val wantAccForCandidate = accompanyModeEnabledSnapshot && !candidate.isLocalSong && !candidate.isCloudSong
            val attemptOutcome = withContext(Dispatchers.IO) {
                suspendRunCatching {
                    val reqQ = if (effectiveQuality in candidate.effectiveQualities) {
                        effectiveQuality
                    } else {
                        candidate.highestQuality
                    }
                    if (wantAccForCandidate) {
                        suspendRunCatching {
                            VipManager.music.resolvePlayback(candidate, reqQ, useAccompaniment = true)
                        }.getOrNull()?.takeIf {
                            it.url.isNotBlank() &&
                                it.accompanySourceType != com.concept.music.data.kugou.AccompanySourceType.NONE
                        } ?: VipManager.music.resolvePlayback(candidate, reqQ, useAccompaniment = false)
                    } else {
                        VipManager.music.resolvePlayback(candidate, reqQ, useAccompaniment = false)
                    }
                }
            }
            val result = attemptOutcome.getOrNull()
            if (result != null && result.url.isNotBlank()) {
                resolvedSong = candidate
                resolvedIdx = attemptIdx
                resolvedPlayback = result
                break
            }
            val err = attemptOutcome.exceptionOrNull()
            val shouldAutoSkip = (result != null && result.url.isBlank()) ||
                isCopyrightOrUnavailablePlaybackError(candidate, err, err?.message)
            if (!shouldAutoSkip || queue.size <= 1) {
                break
            }
            attemptIdx = if (stepDirection > 0) {
                (attemptIdx + 1) % queue.size
            } else {
                if (attemptIdx - 1 < 0) queue.lastIndex else attemptIdx - 1
            }
            resolvedResumePosMs = 0L
        }

        if (!isActive || player !== PlaybackService.activePlayerOrNull()) return

        val targetSong = resolvedSong
        val playbackResult = resolvedPlayback
        if (targetSong == null || playbackResult == null || playbackResult.url.isBlank()) {
            runCatching { player.pause() }
            if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
                AmbientSoundManager.onMusicPlayStateChanged(false)
            }
            ConceptMusicWidgetUpdater.updateState(appCtx, isPlaying = false)
            return
        }

        val targetIdx = resolvedIdx
        val resumePositionMs = resolvedResumePosMs
        syncQueueSnapshot(queue, targetIdx, playMode.name)
        persistAsync(prefs) {
            putInt("saved_current_index_$userScopeKey", targetIdx)
            putInt("saved_current_index", targetIdx)
            if (resetSavedPositionIfSameIndex || targetIdx != initialTargetIdx) {
                putLong("saved_position_ms_$userScopeKey", 0L)
                putLong("saved_position_ms", 0L)
            }
        }

        val resolvedHash = playbackResult.resolvedHash.ifBlank {
            targetSong.hashForQuality(playbackResult.actualQuality).ifBlank { targetSong.hash }
        }
        val isAccStream = playbackResult.accompanySourceType != com.concept.music.data.kugou.AccompanySourceType.NONE
        if (accompanyModeEnabledSnapshot && !isAccStream) {
            accompanyModeEnabledSnapshot = false
        }
        val cacheKey = AudioCacheManager.buildCacheKey(
            hash = resolvedHash,
            qualityApiValue = playbackResult.actualQuality.apiValue,
            isFreePart = playbackResult.isFreePart,
            isAccompaniment = isAccStream
        )
        val isLikedNow = withContext(Dispatchers.IO) {
            val likedList = runCatching {
                VipManager.discoverCache.getLikedSongs(userScopeKey.takeIf { it != "guest" })
            }.getOrDefault(emptyList())
            likedList.any { com.concept.music.data.repository.isSameMusicTrack(it, targetSong) } || targetSong.isFavorite
        }
        val itemExtras = android.os.Bundle().apply {
            if (playbackResult.isMultiTrackMkv) {
                putBoolean(EXTRA_IS_MULTITRACK_ACCOMPANY, true)
            }
            if (isAccStream) {
                putString(EXTRA_ACCOMPANY_SOURCE_TYPE, playbackResult.accompanySourceType.name)
            }
        }

        val item = MediaItem.Builder()
            .setMediaId(targetSong.id)
            .setUri(playbackResult.url)
            .setCustomCacheKey(cacheKey)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(targetSong.title)
                    .setArtist(targetSong.artist)
                    .setAlbumTitle(targetSong.album)
                    .setArtworkUri(targetSong.coverUrl.takeIf { it.isNotBlank() }?.let(Uri::parse))
                    .setUserRating(androidx.media3.common.HeartRating(isLikedNow))
                    .setExtras(itemExtras)
                    .build()
            )
            .build()

        if (!isActive || player !== PlaybackService.activePlayerOrNull()) return

        if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
            ListenStatsCoordinator.registerSongs(queue)
            ListenStatsCoordinator.prepareMediaItemLoad(
                targetSong,
                preserveSession = preserveSessionForInitial && targetIdx == initialTargetIdx
            )
        }
        val appliedToPlayer = runCatching {
            if (player !== PlaybackService.activePlayerOrNull()) return@runCatching false
            if (resumePositionMs > 0L) {
                player.setMediaItem(item, resumePositionMs)
            } else {
                player.setMediaItem(item)
            }
            player.playbackParameters = androidx.media3.common.PlaybackParameters(bgCtx.savedSpeed, bgCtx.savedPitch)
            player.repeatMode = if (playMode == PlayMode.REPEAT_ONE) {
                Player.REPEAT_MODE_ONE
            } else {
                Player.REPEAT_MODE_OFF
            }
            if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
                AmbientSoundManager.prepareForAppMusicPlayback()
            }
            AudioEffectManager.requestAntiPopFadeIn(durationMs = 80)
            player.prepare()
            player.play()
            true
        }.getOrDefault(false)
        if (!appliedToPlayer) return

        // 异步同步云端播放历史（排除云盘与本地音频文件），确保跨设备继续播放队列及时更新
        if (!targetSong.isCloudSong && !targetSong.isLocalSong) {
            mainScope.launch(Dispatchers.IO) {
                runCatching { VipManager.music.uploadPlayHistory(targetSong) }
            }
        }
        if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
            AmbientSoundManager.onMusicPlayStateChanged(true)
        }
        val next1 = if (queue.size > 1) queue[(targetIdx + 1) % queue.size].takeIf { it.id != targetSong.id } else null
        val next2 = if (queue.size > 2) queue[(targetIdx + 2) % queue.size].takeIf { it.id != targetSong.id && it.id != next1?.id } else null
        ConceptMusicWidgetUpdater.updateFromSong(
            context = appCtx,
            song = targetSong,
            nextSong1 = next1,
            nextSong2 = next2,
            isPlaying = true,
            isFavorite = isLikedNow,
            playMode = playMode,
            positionMs = resumePositionMs,
            durationMs = targetSong.durationMs,
            clearLyrics = true
        )
        SystemLyricBridge.updatePlaybackSnapshot(
            song = targetSong,
            lyricData = com.concept.music.data.model.LyricData.Empty,
            currentLyricIndex = -1,
            currentPositionMs = resumePositionMs,
            isPlaying = true,
            playMode = playMode
        )
        PlaybackService.notifyCarAvrcpLyricDataUpdated()
        val fetchedLyric = withContext(Dispatchers.IO) {
            suspendRunCatching { VipManager.lyric.getLyric(targetSong) }.getOrNull()
        } ?: com.concept.music.data.model.LyricData.Empty
        if (!isActive || player !== PlaybackService.activePlayerOrNull()) return
        val liveState = runCatching {
            if (player !== PlaybackService.activePlayerOrNull()) return@runCatching null
            val pos = (player.currentPosition + SystemLyricBridge.lyricOffsetMsSnapshot).coerceAtLeast(0L)
            pos to player.isPlaying
        }.getOrNull() ?: return
        val (livePos, isPlayingNow) = liveState
        val lineIdx = if (fetchedLyric.lines.isNotEmpty()) fetchedLyric.getLineIndexAt(livePos) else -1
        SystemLyricBridge.updatePlaybackSnapshot(
            song = targetSong,
            lyricData = fetchedLyric,
            currentLyricIndex = lineIdx,
            currentPositionMs = livePos,
            isPlaying = isPlayingNow,
            playMode = playMode
        )
        PlaybackService.notifyCarAvrcpLyricDataUpdated()
    }

    /**
     * 纯后台（ViewModel 已脱离）交叉淡入淡出自动预载下一曲兜底：
     * 距当前曲目交叉起点前 7 秒在后台 IO 解析下一曲流媒体地址并追加至播放器队列，
     * 使熄屏/退后台状态下的双轨等功率交叉混音同样 100% 稳定触发。
     */
    @Volatile
    internal var accompanyModeEnabledSnapshot: Boolean = false

    internal const val EXTRA_IS_MULTITRACK_ACCOMPANY = "breeze_multitrack_accompany"
    internal const val EXTRA_ACCOMPANY_SOURCE_TYPE = "breeze_accompany_source_type"

    internal fun preloadNextSongInBackground(
        context: Context,
        player: Player,
        expectedCurrentMediaId: String?
    ) {
        if (onSkipToNextDelegate != null) return
        val appCtx = context.applicationContext
        if (!hasAnyPersistedQueueQuickCheck(appCtx)) return
        bgPreloadJob?.cancel()
        bgPreloadJob = mainScope.launch {
            val bgCtx = loadBackgroundQueueContextInIo(appCtx) ?: return@launch
            val queue = bgCtx.queue
            if (queue.size <= 1 || bgCtx.playMode == PlayMode.REPEAT_ONE) return@launch
            val matchedIdx = if (!expectedCurrentMediaId.isNullOrBlank()) {
                queue.indexOfFirst { it.id == expectedCurrentMediaId }
            } else -1
            val curIdx = if (matchedIdx in queue.indices) matchedIdx else bgCtx.baseIndex
            val nextIdx = when (bgCtx.playMode) {
                PlayMode.SHUFFLE -> {
                    var r = Random.nextInt(queue.size)
                    if (r == curIdx) r = (curIdx + 1) % queue.size
                    r
                }
                else -> (curIdx + 1) % queue.size
            }
            if (nextIdx !in queue.indices || nextIdx == curIdx) return@launch
            val nextSong = queue[nextIdx]
            val targetQuality = if (bgCtx.effectiveQuality in nextSong.effectiveQualities) {
                bgCtx.effectiveQuality
            } else {
                nextSong.highestQuality
            }
            val wantAccompany = accompanyModeEnabledSnapshot && !nextSong.isLocalSong && !nextSong.isCloudSong
            val playbackResult = withContext(Dispatchers.IO) {
                val accRes = if (wantAccompany) {
                    suspendRunCatching {
                        VipManager.music.resolvePlayback(nextSong, targetQuality, useAccompaniment = true)
                    }.getOrNull()
                } else null
                accRes ?: suspendRunCatching {
                    VipManager.music.resolvePlayback(nextSong, targetQuality, useAccompaniment = false)
                }.getOrNull()
            } ?: return@launch
            if (!isActive || playbackResult.url.isBlank()) return@launch
            if (player !== PlaybackService.activePlayerOrNull()) return@launch
            if (expectedCurrentMediaId != null && player.currentMediaItem?.mediaId != expectedCurrentMediaId) return@launch
            if (player.currentMediaItemIndex + 1 < player.mediaItemCount) return@launch

            val resolvedHash = playbackResult.resolvedHash.ifBlank {
                nextSong.hashForQuality(playbackResult.actualQuality).ifBlank { nextSong.hash }
            }
            val isAccStream = playbackResult.accompanySourceType != com.concept.music.data.kugou.AccompanySourceType.NONE
            val cacheKey = AudioCacheManager.buildCacheKey(
                hash = resolvedHash,
                qualityApiValue = playbackResult.actualQuality.apiValue,
                isFreePart = playbackResult.isFreePart,
                isAccompaniment = isAccStream
            )
            val isLikedNow = withContext(Dispatchers.IO) {
                val likedList = runCatching {
                    VipManager.discoverCache.getLikedSongs(bgCtx.userScopeKey.takeIf { it != "guest" })
                }.getOrDefault(emptyList())
                likedList.any { com.concept.music.data.repository.isSameMusicTrack(it, nextSong) } || nextSong.isFavorite
            }
            if (!isActive || player !== PlaybackService.activePlayerOrNull()) return@launch
            if (expectedCurrentMediaId != null && player.currentMediaItem?.mediaId != expectedCurrentMediaId) return@launch
            if (player.currentMediaItemIndex + 1 < player.mediaItemCount) return@launch

            val metaExtras = android.os.Bundle().apply {
                if (playbackResult.isMultiTrackMkv) {
                    putBoolean(EXTRA_IS_MULTITRACK_ACCOMPANY, true)
                }
                if (playbackResult.accompanySourceType != com.concept.music.data.kugou.AccompanySourceType.NONE) {
                    putString(EXTRA_ACCOMPANY_SOURCE_TYPE, playbackResult.accompanySourceType.name)
                }
            }
            val nextItem = MediaItem.Builder()
                .setMediaId(nextSong.id)
                .setUri(playbackResult.url)
                .setCustomCacheKey(cacheKey)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(nextSong.title)
                        .setExtras(metaExtras)
                        .setArtist(nextSong.artist)
                        .setAlbumTitle(nextSong.album)
                        .setArtworkUri(nextSong.coverUrl.takeIf { it.isNotBlank() }?.let(Uri::parse))
                        .setUserRating(androidx.media3.common.HeartRating(isLikedNow))
                        .build()
                )
                .build()
            if (!com.concept.music.BuildConfig.IS_CAR_FLAVOR) {
                ListenStatsCoordinator.registerSong(nextSong)
            }
            runCatching { player.addMediaItem(nextItem) }
        }
    }

    /**
     * 后台桌面小组件 / 系统媒体通知栏红心喜欢/取消喜欢兜底通道（当 App UI 未在前台时直接与云端「我喜欢」歌单同步）
     */
    fun handleToggleFavoriteFromWidget(context: Context, desiredFavorite: Boolean? = null) {
        val appCtx = context.applicationContext
        mainScope.launch(Dispatchers.IO) {
            runCatching {
                VipManager.initialize(appCtx)
                val targetSong = SystemLyricBridge.currentSongSnapshot
                    ?: cachedQueue.getOrNull(cachedIndex)
                    ?: return@launch
                val uid = VipManager.accounts.state.value.currentId
                if (uid.isNullOrBlank() || VipManager.accounts.state.value.auth != com.concept.music.data.kugou.AuthState.READY) {
                    withContext(Dispatchers.Main) {
                        android.widget.Toast.makeText(appCtx, "请先登录酷狗账号", android.widget.Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }
                val likedPl = VipManager.music.userPlaylists().firstOrNull { it.isLiked } ?: return@launch
                if (likedPl.listId <= 0L) return@launch
                val cachedLiked = VipManager.discoverCache.getLikedSongs(uid)
                val currentlyLiked = cachedLiked.any { com.concept.music.data.repository.isSameMusicTrack(it, targetSong) }
                if (desiredFavorite != null && currentlyLiked == desiredFavorite) {
                    updateCurrentSongFavoriteState(currentlyLiked)
                    ConceptMusicWidgetUpdater.updateState(appCtx, isFavorite = currentlyLiked)
                    return@launch
                }
                if (currentlyLiked) {
                    val matched = cachedLiked.firstOrNull { com.concept.music.data.repository.isSameMusicTrack(it, targetSong) } ?: targetSong
                    val ok = runCatching { VipManager.music.removeSongFromPlaylist(likedPl.listId, matched) }.getOrDefault(false)
                    if (ok) {
                        val updated = cachedLiked.filterNot { com.concept.music.data.repository.isSameMusicTrack(it, targetSong) }
                        VipManager.discoverCache.saveLikedSongs(uid, updated)
                        ConceptMusicWidgetUpdater.updateState(appCtx, isFavorite = false)
                        updateCurrentSongFavoriteState(false)
                        withContext(Dispatchers.Main) {
                            android.widget.Toast.makeText(appCtx, "已从「我喜欢的音乐」中移除", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                } else {
                    val ok = runCatching { VipManager.music.addSongToPlaylist(likedPl.listId, targetSong) }.getOrDefault(false)
                    if (ok) {
                        val added = targetSong.copy(isFavorite = true)
                        VipManager.discoverCache.saveLikedSongs(uid, listOf(added) + cachedLiked)
                        ConceptMusicWidgetUpdater.updateState(appCtx, isFavorite = true)
                        updateCurrentSongFavoriteState(true)
                        withContext(Dispatchers.Main) {
                            android.widget.Toast.makeText(appCtx, "已添加到「我喜欢的音乐」", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
    }

    /**
     * 后台桌面小组件切换播放模式兜底通道（4×4 沉浸台）
     */
    fun handleCyclePlayModeFromWidget(context: Context, player: Player?) {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences("concept_player_prefs", Context.MODE_PRIVATE)
        val curMode = runCatching {
            PlayMode.valueOf(prefs.getString("play_mode", cachedPlayModeName) ?: cachedPlayModeName)
        }.getOrDefault(PlayMode.REPEAT_ALL)
        val nextMode = when (curMode) {
            PlayMode.REPEAT_ALL -> PlayMode.REPEAT_ONE
            PlayMode.REPEAT_ONE -> PlayMode.SHUFFLE
            PlayMode.SHUFFLE -> PlayMode.REPEAT_ALL
        }
        cachedPlayModeName = nextMode.name
        persistAsync(prefs) {
            putString("play_mode", nextMode.name)
        }
        mainScope.launch(Dispatchers.Main) {
            player?.repeatMode = if (nextMode == PlayMode.REPEAT_ONE) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        }
        SystemLyricBridge.syncFromAppSettings(playMode = nextMode)
        ConceptMusicWidgetUpdater.updateState(appCtx, playMode = nextMode)
    }
}
