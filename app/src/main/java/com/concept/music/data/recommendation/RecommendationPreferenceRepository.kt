package com.concept.music.data.recommendation

import android.content.Context
import com.concept.music.data.kugou.KugouSigner
import com.concept.music.data.kugou.LocalBlacklistFilter
import com.concept.music.data.kugou.MusicApiRepository
import com.concept.music.data.kugou.editContentBlacklist
import com.concept.music.data.kugou.fetchContentBlacklist
import com.concept.music.data.kugou.fetchUserListeningPreference
import com.concept.music.data.kugou.sendPersonalFmFeedback
import com.concept.music.data.kugou.suspendRunCatching
import com.concept.music.data.kugou.updateUserListeningPreference
import com.concept.music.data.model.BlacklistEntry
import com.concept.music.data.model.Song
import com.concept.music.util.AtomicFilePersistence
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

internal data class PersistedPreferenceRecord(
    val version: Int = 1,
    val modeCode: Int = 0,
    val songLangWeights: Map<String, Int> = emptyMap(),
    val enabledStyleIds: List<String> = emptyList(),
    val extraStyleEntries: Map<String, Int> = emptyMap(),
    val langRaw: String = "",
    val gender: String = "",
    val age: String = "",
    val inactiveSingers: List<String> = emptyList(),
    val blacklistedSongs: List<BlacklistEntry> = emptyList(),
    val blacklistedSingers: List<BlacklistEntry> = emptyList(),
    val syncedFromCloudAtMs: Long = 0L
) {
    @Suppress("USELESS_CAST", "USELESS_ELVIS", "SENSELESS_COMPARISON")
    fun sanitizeFromJson(): PersistedPreferenceRecord {
        fun cleanIntMap(raw: Any?): Map<String, Int> {
            val map = raw as? Map<*, *> ?: return emptyMap()
            val out = LinkedHashMap<String, Int>(map.size)
            for ((k, v) in map) {
                val key = k as? String ?: continue
                val num = (v as? Number)?.toInt() ?: continue
                if (key.isNotBlank()) out[key] = num
            }
            return out
        }
        return PersistedPreferenceRecord(
            version = version.coerceAtLeast(1),
            modeCode = modeCode,
            songLangWeights = cleanIntMap(songLangWeights as Any?),
            enabledStyleIds = ((enabledStyleIds as Any?) as? Iterable<*>)?.filterIsInstance<String>() ?: emptyList(),
            extraStyleEntries = cleanIntMap(extraStyleEntries as Any?),
            langRaw = ((langRaw as Any?) as? String) ?: "",
            gender = ((gender as Any?) as? String) ?: "",
            age = ((age as Any?) as? String) ?: "",
            inactiveSingers = ((inactiveSingers as Any?) as? Iterable<*>)?.filterIsInstance<String>() ?: emptyList(),
            blacklistedSongs = ((blacklistedSongs as Any?) as? Iterable<*>)?.filterIsInstance<BlacklistEntry>()?.map { it.sanitizeFromJson() } ?: emptyList(),
            blacklistedSingers = ((blacklistedSingers as Any?) as? Iterable<*>)?.filterIsInstance<BlacklistEntry>()?.map { it.sanitizeFromJson() } ?: emptyList(),
            syncedFromCloudAtMs = syncedFromCloudAtMs
        )
    }
}

/**
 * 推荐偏好与内容屏蔽统一仓库（按账号 userId 隔离持久化 + 酷狗云端双向同步）：
 * - 冷启动 0ms 从磁盘水合上次同步的 mode / song_lang / style / 黑名单，彻底消除冷启动模式竞态；
 * - 统一承载官方互斥校验（语种不可全部屏蔽；加大 DJ 时不可同时屏蔽翻唱）；
 * - 提供唯一的硬约束判定 [isHardBlocked]，同时服务于「猜你喜欢」与「今日每日推荐」；
 * - 修复「少推该歌手」时直接覆盖云端 inactive_singerlist 的问题，改为读取后去重追加/移除。
 */
open class RecommendationPreferenceRepository(
    private val context: Context?,
    private val customStoreDir: File? = null
) {
    private val storeDir: File? by lazy {
        customStoreDir ?: runCatching {
            context?.applicationContext?.filesDir?.resolve("recommendation_prefs")?.apply {
                if (!exists()) mkdirs()
            }
        }.getOrNull()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    private val recordLock = Any()
    private val memoryRecords = ConcurrentHashMap<String, PersistedPreferenceRecord>()

    private val _uiState = MutableStateFlow(RecommendationPreferenceUiState())
    val uiState: StateFlow<RecommendationPreferenceUiState> = _uiState.asStateFlow()

    @Volatile
    private var activeUserId: String? = null

    private fun userKey(userId: String?): String =
        "pref_${userId?.trim()?.takeIf { it.isNotBlank() } ?: "guest"}"

    companion object {
        private val SAFE_FILE_KEY_REGEX = Regex("[^a-zA-Z0-9_.-]")
    }

    private fun fileFor(key: String): File? {
        val dir = storeDir ?: return null
        if (!dir.exists()) runCatching { dir.mkdirs() }
        val safe = key.replace(SAFE_FILE_KEY_REGEX, "_")
        return File(dir, "$safe.json")
    }

    private fun loadRecordLocked(userId: String?): PersistedPreferenceRecord {
        val key = userKey(userId)
        memoryRecords[key]?.let { return it }
        val f = fileFor(key)
        val loaded = if (f != null && f.exists()) {
            try {
                val parsed = f.bufferedReader(Charsets.UTF_8).use { reader ->
                    KugouSigner.gson.fromJson(reader, PersistedPreferenceRecord::class.java)
                }
                if (parsed == null) {
                    AtomicFilePersistence.backupCorruptFileIfNeeded(f)
                    PersistedPreferenceRecord()
                } else {
                    parsed
                }
            } catch (_: Throwable) {
                AtomicFilePersistence.backupCorruptFileIfNeeded(f)
                PersistedPreferenceRecord()
            }
        } else {
            PersistedPreferenceRecord()
        }
        memoryRecords[key] = loaded
        return loaded
    }

    private fun saveRecordLocked(userId: String?, record: PersistedPreferenceRecord, isLoggedIn: Boolean? = null) {
        val key = userKey(userId)
        memoryRecords[key] = record
        val json = KugouSigner.gson.toJson(record)
        persistJsonAsync(key, json)
        if (activeUserId == userId) {
            publishStateLocked(userId, record, isLoggedIn = isLoggedIn ?: _uiState.value.isLoggedIn)
        }
    }

    private fun persistJsonAsync(key: String, json: String) {
        val f = fileFor(key) ?: return
        ioScope.launch {
            runCatching {
                AtomicFilePersistence.writeJsonAtomically(f) { writer ->
                    writer.write(json)
                }
            }
        }
    }

    private fun PersistedPreferenceRecord.toStructured(): StructuredListeningPreference =
        StructuredListeningPreference(
            mode = RecommendationMode.fromCode(modeCode),
            songLangWeights = songLangWeights,
            enabledStyleIds = enabledStyleIds.toSet(),
            extraStyleEntries = extraStyleEntries,
            langRaw = langRaw,
            gender = gender,
            age = age,
            inactiveSingers = inactiveSingers,
            syncedFromCloudAtMs = syncedFromCloudAtMs
        )

    private fun publishStateLocked(
        userId: String?,
        record: PersistedPreferenceRecord,
        isLoggedIn: Boolean,
        isSyncing: Boolean = _uiState.value.isSyncing
    ) {
        LocalBlacklistFilter.syncFromEntries(record.blacklistedSongs, record.blacklistedSingers)
        _uiState.value = RecommendationPreferenceUiState(
            userId = userId,
            preference = record.toStructured(),
            blacklistedSongs = record.blacklistedSongs,
            blacklistedSingers = record.blacklistedSingers,
            isSyncing = isSyncing,
            isLoggedIn = isLoggedIn
        )
    }

    /**
     * 切换账号或冷启动时立即从本地磁盘水合偏好与黑名单（0ms 同步返回，无网络阻塞）
     */
    fun activateUser(userId: String?, isLoggedIn: Boolean): StructuredListeningPreference = synchronized(recordLock) {
        activeUserId = userId
        val rec = loadRecordLocked(userId)
        publishStateLocked(userId, rec, isLoggedIn = isLoggedIn, isSyncing = false)
        rec.toStructured()
    }

    fun currentPreference(userId: String? = activeUserId): StructuredListeningPreference = synchronized(recordLock) {
        loadRecordLocked(userId).toStructured()
    }

    /**
     * 从酷狗云端同步官方听歌偏好（mode / song_lang / style / inactive_singerlist）与内容黑名单（歌曲 + 歌手）。
     * 返回 Pair(是否同步成功, 关键配置是否相比本地快照发生变化)。
     */
    suspend fun syncFromCloud(
        userId: String?,
        musicRepo: MusicApiRepository
    ): Pair<Boolean, Boolean> {
        if (userId.isNullOrBlank()) return false to false
        val accountCtx = musicRepo.accounts.context()
        if (accountCtx == null || accountCtx.session.userId != userId) {
            return false to false
        }
        fun isStillTargetAccount(): Boolean =
            musicRepo.accounts.isCurrent(accountCtx) &&
                (activeUserId == null || activeUserId == userId)

        synchronized(recordLock) {
            if (activeUserId == userId) {
                _uiState.value = _uiState.value.copy(isSyncing = true, isLoggedIn = true)
            }
        }
        return try {
            suspend fun fetchAllBlacklist(label: String): List<BlacklistEntry>? {
                val pageSize = 500
                val collected = mutableListOf<BlacklistEntry>()
                val seenKeys = HashSet<String>()
                var completedNormally = false
                for (page in 1..20) {
                    currentCoroutineContext().ensureActive()
                    if (!isStillTargetAccount()) return null
                    val batchResult = suspendRunCatching {
                        musicRepo.fetchContentBlacklist(
                            label = label,
                            page = page,
                            pageSize = pageSize,
                            expectedContext = accountCtx
                        )
                    }
                    // 任一分页失败或异常中断即整体放弃覆写，绝不用前序截断分页覆写本地全量黑名单
                    if (batchResult.isFailure) return null
                    val batch = batchResult.getOrNull() ?: return null
                    if (batch.isEmpty()) {
                        completedNormally = true
                        break
                    }
                    var added = 0
                    for (entry in batch) {
                        if (seenKeys.add(entry.key)) {
                            collected.add(entry)
                            added++
                        }
                    }
                    if (added == 0 || batch.size < pageSize) {
                        completedNormally = true
                        break
                    }
                }
                return if (completedNormally) collected else null
            }

            val (cloudPref, cloudSongs, cloudSingers) = coroutineScope {
                val pDef = async {
                    suspendRunCatching {
                        musicRepo.fetchUserListeningPreference(expectedContext = accountCtx)
                    }.getOrNull()
                }
                val sDef = async { fetchAllBlacklist("song") }
                val aDef = async { fetchAllBlacklist("singer") }
                Triple(pDef.await(), sDef.await(), aDef.await())
            }
            if (!isStillTargetAccount()) {
                return false to false
            }
            if (cloudPref == null && cloudSongs == null && cloudSingers == null) {
                return false to false
            }
            val parsedCloud = cloudPref?.let { StructuredListeningPreference.fromRaw(it) }
            synchronized(recordLock) {
                if (!isStillTargetAccount()) {
                    return false to false
                }
                val beforeRec = loadRecordLocked(userId)
                val mergedSongs = cloudSongs ?: beforeRec.blacklistedSongs
                val mergedSingers = cloudSingers ?: beforeRec.blacklistedSingers
                val nextRec = PersistedPreferenceRecord(
                    version = 1,
                    modeCode = parsedCloud?.mode?.code ?: beforeRec.modeCode,
                    songLangWeights = parsedCloud?.songLangWeights ?: beforeRec.songLangWeights,
                    enabledStyleIds = parsedCloud?.enabledStyleIds?.toList() ?: beforeRec.enabledStyleIds,
                    extraStyleEntries = parsedCloud?.extraStyleEntries ?: beforeRec.extraStyleEntries,
                    langRaw = parsedCloud?.langRaw ?: beforeRec.langRaw,
                    gender = parsedCloud?.gender ?: beforeRec.gender,
                    age = parsedCloud?.age ?: beforeRec.age,
                    inactiveSingers = parsedCloud?.inactiveSingers ?: beforeRec.inactiveSingers,
                    blacklistedSongs = mergedSongs,
                    blacklistedSingers = mergedSingers,
                    syncedFromCloudAtMs = System.currentTimeMillis()
                )
                val changed = nextRec.modeCode != beforeRec.modeCode ||
                    nextRec.songLangWeights != beforeRec.songLangWeights ||
                    nextRec.enabledStyleIds != beforeRec.enabledStyleIds ||
                    nextRec.inactiveSingers != beforeRec.inactiveSingers ||
                    nextRec.blacklistedSongs.map { it.key.lowercase(Locale.ROOT) }.toSet() !=
                        beforeRec.blacklistedSongs.map { it.key.lowercase(Locale.ROOT) }.toSet() ||
                    nextRec.blacklistedSingers.map { it.key }.toSet() !=
                        beforeRec.blacklistedSingers.map { it.key }.toSet()
                if (changed || beforeRec.syncedFromCloudAtMs <= 0L) {
                    saveRecordLocked(userId, nextRec, isLoggedIn = true)
                }
                true to changed
            }
        } finally {
            synchronized(recordLock) {
                if (activeUserId == userId && _uiState.value.userId == userId) {
                    _uiState.value = _uiState.value.copy(isSyncing = false)
                }
            }
        }
    }

    /**
     * 更新推荐模式（0 平衡 / 1 熟悉 / 2 尝鲜），立即落盘并在已登录时双向同步云端
     */
    suspend fun updateMode(
        userId: String?,
        mode: RecommendationMode,
        musicRepo: MusicApiRepository?,
        isLoggedIn: Boolean
    ): Boolean {
        val accountCtx = if (isLoggedIn && musicRepo != null) {
            musicRepo.accounts.context()?.takeIf { userId.isNullOrBlank() || it.session.userId == userId }
        } else null
        synchronized(recordLock) {
            val prev = loadRecordLocked(userId)
            val updated = prev.copy(modeCode = mode.code)
            saveRecordLocked(userId, updated, isLoggedIn = isLoggedIn)
        }
        if (!isLoggedIn || musicRepo == null) return true
        if (accountCtx == null || !musicRepo.accounts.isCurrent(accountCtx)) return false
        val prefOk = suspendRunCatching {
            musicRepo.updateUserListeningPreference(mode = mode.code, expectedContext = accountCtx)
        }.getOrDefault(false)
        if (musicRepo.accounts.isCurrent(accountCtx)) {
            suspendRunCatching {
                musicRepo.sendPersonalFmFeedback(
                    action = "change_song_pool",
                    song = null,
                    songPoolId = mode.code,
                    expectedContext = accountCtx
                )
            }
        }
        return prefOk
    }

    /**
     * 更新单个官方 song_lang 强度权重，内置官方互斥校验，本地生效后同步云端
     */
    suspend fun updateSongLangWeight(
        userId: String?,
        tag: SongLangTag,
        weight: Int,
        musicRepo: MusicApiRepository?,
        isLoggedIn: Boolean
    ): PreferenceValidationResult {
        val accountCtx = if (isLoggedIn && musicRepo != null) {
            musicRepo.accounts.context()?.takeIf { userId.isNullOrBlank() || it.session.userId == userId }
        } else null
        val updated: PersistedPreferenceRecord = synchronized(recordLock) {
            val prev = loadRecordLocked(userId)
            val nextWeights = LinkedHashMap(prev.songLangWeights)
            nextWeights[tag.code] = weight.coerceIn(0, 100)
            val validation = StructuredListeningPreference.validateSongLangWeights(nextWeights)
            if (!validation.valid) return validation
            val nextLangRaw = if (tag.cloudLangId.isNotBlank()) {
                prev.copy(songLangWeights = nextWeights).toStructured().toCloudLangJson()
            } else {
                prev.langRaw
            }
            val nextRec = prev.copy(songLangWeights = nextWeights, langRaw = nextLangRaw)
            saveRecordLocked(userId, nextRec, isLoggedIn = isLoggedIn)
            nextRec
        }

        if (isLoggedIn && musicRepo != null) {
            if (accountCtx == null || !musicRepo.accounts.isCurrent(accountCtx)) {
                return PreferenceValidationResult(true, "已本机生效，当前账号状态已变更", cloudSynced = false)
            }
            val structured = updated.toStructured()
            val songLangPayload = structured.toSongLangJson()
            val langPayload = if (tag.cloudLangId.isNotBlank()) {
                structured.toCloudLangJson().takeIf { it.isNotBlank() }
            } else {
                null
            }
            val synced = suspendRunCatching {
                musicRepo.updateUserListeningPreference(
                    langRaw = langPayload,
                    songLangRaw = songLangPayload,
                    expectedContext = accountCtx
                )
            }.getOrDefault(false)
            if (synced && musicRepo.accounts.isCurrent(accountCtx)) {
                suspendRunCatching {
                    musicRepo.sendPersonalFmFeedback(
                        action = "update_recommend_source",
                        song = null,
                        songPoolId = updated.modeCode,
                        expectedContext = accountCtx
                    )
                }
            }
            return PreferenceValidationResult(
                valid = true,
                message = if (synced) "" else "已本机生效，云端同步失败（将稍后重试）",
                cloudSynced = synced
            )
        }
        return PreferenceValidationResult(true, cloudSynced = true)
    }

    /**
     * 切换官方基础曲风偏好（style JSON 字符串），本地立即生效并同步云端
     */
    suspend fun toggleStyleTag(
        userId: String?,
        styleTag: StylePrefTag,
        musicRepo: MusicApiRepository?,
        isLoggedIn: Boolean
    ): Boolean {
        val accountCtx = if (isLoggedIn && musicRepo != null) {
            musicRepo.accounts.context()?.takeIf { userId.isNullOrBlank() || it.session.userId == userId }
        } else null
        val updated: PersistedPreferenceRecord = synchronized(recordLock) {
            val prev = loadRecordLocked(userId)
            val nextEnabled = prev.enabledStyleIds.toMutableSet()
            if (styleTag.id in nextEnabled) {
                nextEnabled.remove(styleTag.id)
            } else {
                nextEnabled.add(styleTag.id)
            }
            val nextExtra = LinkedHashMap(prev.extraStyleEntries)
            if (styleTag.id in nextEnabled) {
                nextExtra[styleTag.id] = 100
            } else {
                nextExtra.remove(styleTag.id)
            }
            val nextRec = prev.copy(
                enabledStyleIds = nextEnabled.toList(),
                extraStyleEntries = nextExtra
            )
            saveRecordLocked(userId, nextRec, isLoggedIn = isLoggedIn)
            nextRec
        }
        if (!isLoggedIn || musicRepo == null) return true
        if (accountCtx == null || !musicRepo.accounts.isCurrent(accountCtx)) return false
        val stylePayload = updated.toStructured().toStyleJson()
        val synced = suspendRunCatching {
            musicRepo.updateUserListeningPreference(
                styleRaw = stylePayload,
                expectedContext = accountCtx
            )
        }.getOrDefault(false)
        if (synced && musicRepo.accounts.isCurrent(accountCtx)) {
            suspendRunCatching {
                musicRepo.sendPersonalFmFeedback(
                    action = "update_recommend_source",
                    song = null,
                    songPoolId = updated.modeCode,
                    expectedContext = accountCtx
                )
            }
        }
        return synced
    }

    /**
     * 将单曲加入屏蔽黑名单（本地立即生效 + 云端 KG-TID=474 同步）
     */
    suspend fun addBlockedSong(
        userId: String?,
        song: Song,
        musicRepo: MusicApiRepository?,
        isLoggedIn: Boolean,
        moduleId: Int = 474
    ): Boolean {
        val songKey = song.hash.ifBlank { song.mixSongId }.trim().lowercase(Locale.ROOT)
        if (songKey.isBlank()) return false
        val accountCtx = if (isLoggedIn && musicRepo != null) {
            musicRepo.accounts.context()?.takeIf { userId.isNullOrBlank() || it.session.userId == userId }
        } else null
        val entry = BlacklistEntry(
            key = songKey,
            name = "${song.artist} - ${song.title}",
            label = "song",
            mixSongId = song.mixSongId,
            addedAtSec = System.currentTimeMillis() / 1000L
        )
        synchronized(recordLock) {
            val prev = loadRecordLocked(userId)
            val merged = (listOf(entry) + prev.blacklistedSongs).distinctBy { it.key.lowercase(Locale.ROOT) }
            saveRecordLocked(userId, prev.copy(blacklistedSongs = merged), isLoggedIn = isLoggedIn)
            if (activeUserId == userId) {
                LocalBlacklistFilter.addSong(song)
            }
        }

        if (!isLoggedIn || musicRepo == null) return true
        if (accountCtx == null || !musicRepo.accounts.isCurrent(accountCtx)) return false
        return suspendRunCatching {
            musicRepo.editContentBlacklist(
                label = "song",
                key = songKey,
                name = entry.name,
                mixSongId = song.mixSongId,
                isDelete = false,
                moduleId = moduleId,
                expectedContext = accountCtx
            )
        }.getOrDefault(false)
    }

    /**
     * 将歌手加入屏蔽黑名单（本地立即生效 + 云端黑名单 + 安全追加合并 inactive_singerlist + personal_recommend black_singer）
     */
    suspend fun addBlockedArtist(
        userId: String?,
        artistId: String,
        artistName: String,
        sampleSong: Song?,
        musicRepo: MusicApiRepository?,
        isLoggedIn: Boolean,
        moduleId: Int = 474
    ): Boolean {
        val primaryName = artistName.split("、", "/", ",", "&").firstOrNull()?.trim().orEmpty().ifBlank { artistName.trim() }
        val cleanKey = artistId.trim().takeIf { it.isNotBlank() && it != "0" } ?: primaryName
        if (cleanKey.isBlank()) return false
        val accountCtx = if (isLoggedIn && musicRepo != null) {
            musicRepo.accounts.context()?.takeIf { userId.isNullOrBlank() || it.session.userId == userId }
        } else null

        val entry = BlacklistEntry(
            key = cleanKey,
            name = primaryName.ifBlank { cleanKey },
            label = "singer",
            addedAtSec = System.currentTimeMillis() / 1000L
        )
        val updated: PersistedPreferenceRecord = synchronized(recordLock) {
            val prev = loadRecordLocked(userId)
            val mergedSingers = (listOf(entry) + prev.blacklistedSingers).distinctBy { it.key }
            val mergedInactive = (prev.inactiveSingers + listOfNotNull(primaryName.takeIf { it.isNotBlank() }))
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
            val nextRec = prev.copy(
                blacklistedSingers = mergedSingers,
                inactiveSingers = mergedInactive
            )
            saveRecordLocked(userId, nextRec, isLoggedIn = isLoggedIn)
            if (activeUserId == userId) {
                LocalBlacklistFilter.addArtist(artistId = cleanKey, artistName = primaryName)
            }
            nextRec
        }

        if (!isLoggedIn || musicRepo == null) return true
        if (accountCtx == null || !musicRepo.accounts.isCurrent(accountCtx)) return false
        val ok = suspendRunCatching {
            musicRepo.editContentBlacklist(
                label = "singer",
                key = cleanKey,
                name = entry.name,
                isDelete = false,
                moduleId = moduleId,
                expectedContext = accountCtx
            )
        }.getOrDefault(false)
        // 追加合并已有 inactive_singerlist，不再覆盖历史数据
        if (musicRepo.accounts.isCurrent(accountCtx)) {
            suspendRunCatching {
                musicRepo.updateUserListeningPreference(
                    inactiveSingerList = updated.toStructured().toInactiveSingerListString(),
                    expectedContext = accountCtx
                )
            }
        }
        if (sampleSong != null && musicRepo.accounts.isCurrent(accountCtx)) {
            suspendRunCatching {
                musicRepo.sendPersonalFmFeedback(
                    action = "black_singer",
                    song = sampleSong,
                    songPoolId = updated.modeCode,
                    expectedContext = accountCtx
                )
            }
        }
        return ok
    }

    /**
     * 从屏蔽名单移除歌曲或歌手（双向同步云端黑名单与 inactive_singerlist）
     */
    suspend fun removeBlacklistEntry(
        userId: String?,
        entry: BlacklistEntry,
        sampleSong: Song? = null,
        musicRepo: MusicApiRepository?,
        isLoggedIn: Boolean,
        moduleId: Int = 474
    ): Boolean {
        val accountCtx = if (isLoggedIn && musicRepo != null) {
            musicRepo.accounts.context()?.takeIf { userId.isNullOrBlank() || it.session.userId == userId }
        } else null
        val updated: PersistedPreferenceRecord = synchronized(recordLock) {
            val prev = loadRecordLocked(userId)
            val nextRec = if (entry.label == "singer") {
                val nextSingers = prev.blacklistedSingers.filterNot {
                    it.key == entry.key || it.name.equals(entry.name, ignoreCase = true)
                }
                val nextInactive = prev.inactiveSingers.filterNot {
                    it.equals(entry.name, ignoreCase = true) || it.equals(entry.key, ignoreCase = true)
                }
                prev.copy(blacklistedSingers = nextSingers, inactiveSingers = nextInactive)
            } else {
                val nextSongs = prev.blacklistedSongs.filterNot {
                    it.key.equals(entry.key, ignoreCase = true)
                }
                prev.copy(blacklistedSongs = nextSongs)
            }
            saveRecordLocked(userId, nextRec, isLoggedIn = isLoggedIn)
            nextRec
        }

        if (!isLoggedIn || musicRepo == null) return true
        if (accountCtx == null || !musicRepo.accounts.isCurrent(accountCtx)) return false
        val ok = suspendRunCatching {
            musicRepo.editContentBlacklist(
                label = entry.label,
                key = entry.key,
                name = entry.name,
                mixSongId = entry.mixSongId,
                isDelete = true,
                moduleId = moduleId,
                expectedContext = accountCtx
            )
        }.getOrDefault(false)

        if (!musicRepo.accounts.isCurrent(accountCtx)) return ok
        if (entry.label == "singer") {
            suspendRunCatching {
                musicRepo.updateUserListeningPreference(
                    inactiveSingerList = updated.toStructured().toInactiveSingerListString(),
                    expectedContext = accountCtx
                )
            }
            if (sampleSong != null && musicRepo.accounts.isCurrent(accountCtx)) {
                suspendRunCatching {
                    musicRepo.sendPersonalFmFeedback(
                        action = "cancel_black_singer",
                        song = sampleSong,
                        songPoolId = updated.modeCode,
                        expectedContext = accountCtx
                    )
                }
            }
        } else if (sampleSong != null) {
            suspendRunCatching {
                musicRepo.sendPersonalFmFeedback(
                    action = "cancel_garbage",
                    song = sampleSong,
                    songPoolId = updated.modeCode,
                    expectedContext = accountCtx
                )
            }
        }
        return ok
    }

    /**
     * 唯一硬约束判定（主要服务于「猜你喜欢」全模式）：
     * 1. 命中歌曲或歌手黑名单（含 inactive_singerlist）；
     * 2. 命中 song_lang 权重 = 0 的内容形态（DJ / 翻唱 / Live / AI / 纯音乐）；
     * 3. 命中 song_lang 权重 = 0 的语种（云端权威语种 100% 严拦；本地字符集推断仅对高确定性的日语假名 / 韩语谚文 / 纯音乐严拦，避免误杀华语歌手的英文标题或粤语汉字曲目）。
     */
    fun isHardBlocked(
        song: Song,
        meta: SongTagMeta,
        preference: StructuredListeningPreference = currentPreference()
    ): Boolean {
        val inactiveLower = if (preference.inactiveSingers.isEmpty()) {
            emptySet()
        } else {
            preference.inactiveSingers.map { it.lowercase(Locale.ROOT) }.toHashSet()
        }
        return isHardBlockedFast(song, meta, preference, inactiveLower)
    }

    internal fun isHardBlockedFast(
        song: Song,
        meta: SongTagMeta,
        preference: StructuredListeningPreference,
        inactiveLower: Set<String>,
        precomputedArtistsLower: List<String>? = null,
        checkRawMultiArtist: Boolean = true
    ): Boolean {
        if (LocalBlacklistFilter.isBlocked(song)) return true
        if (inactiveLower.isNotEmpty() && song.artist.isNotBlank()) {
            if (precomputedArtistsLower != null) {
                if (checkRawMultiArtist && precomputedArtistsLower.size > 1 && song.artist.trim().lowercase(Locale.ROOT) in inactiveLower) {
                    return true
                }
                for (i in 0 until precomputedArtistsLower.size) {
                    if (precomputedArtistsLower[i] in inactiveLower) return true
                }
            } else {
                val rawArtist = song.artist.trim()
                if (rawArtist.lowercase(Locale.ROOT) in inactiveLower) return true
                val artists = PersonalTasteProfileRepository.splitNormalizedArtistsLower(rawArtist)
                for (i in 0 until artists.size) {
                    if (artists[i] in inactiveLower) return true
                }
            }
        }
        // 内容形态硬屏蔽（S9 DJ / T1 翻唱 / N2 现场 / S28 AI / L6 纯音乐）
        for (flag in meta.contentFlags) {
            if (preference.weightForCode(flag) <= 0) return true
        }
        // 语种硬屏蔽（L1~L6）
        val lang = meta.languageCode
        if (lang.isNotEmpty() && preference.weightForCode(lang) <= 0) {
            if (!meta.isInferredLanguage) {
                return true
            }
            // 未命中云端权威语种时，仅对高确定性非歧义特征（日语假名 L3 / 韩语谚文 L4 / 纯音乐 L6）执行硬拦截，
            // 避免因华语歌手英文艺名/英文标题或国粤同形汉字导致误杀
            if (lang == SongLangTag.JAPANESE.code ||
                lang == SongLangTag.KOREAN.code ||
                lang == SongLangTag.INSTRUMENTAL.code
            ) {
                return true
            }
        }
        return false
    }
}
