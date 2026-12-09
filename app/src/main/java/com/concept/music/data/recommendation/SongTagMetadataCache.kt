package com.concept.music.data.recommendation

import android.content.Context
import com.concept.music.data.kugou.FastModelTypeAdapters
import com.concept.music.data.kugou.KugouSigner
import com.concept.music.data.kugou.MusicApiRepository
import com.concept.music.data.kugou.batchFetchSongLanguageAndTags
import com.concept.music.data.kugou.isAccompanimentSong
import com.concept.music.data.kugou.isCoverOrRemixSong
import com.concept.music.data.kugou.isLiveVersionSong
import com.concept.music.data.kugou.suspendRunCatching
import com.concept.music.data.model.Song
import com.concept.music.util.AtomicFilePersistence
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.Collections
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

/**
 * 曲目真实语种、内容形态（DJ / 翻唱 / 现场 Live / AI 歌曲 / 纯音乐）与风格标签本地持久化缓存。
 * 优先复用酷狗 `/kmr/v2/albums` 与 `/kmr/v2/audio` 返回的权威 `language` 与 `tags`，并持久化至磁盘实现 0ms 复用。
 */
class SongTagMetadataCache(
    private val context: Context?,
    private val customCacheFile: File? = null
) {
    companion object {
        private const val MAX_CACHE_ENTRIES = 5_000
        private val djOnlyRegex = Regex(
            "(?:\\bdj\\b|\\bremix\\b|慢摇|串烧|蹦迪|车载电音|重低音dj|夜店|电音版)",
            RegexOption.IGNORE_CASE
        )
        private val coverOnlyRegex = Regex(
            "(?:翻唱|\\bcover\\b|女声版|男声版|童声版|烟嗓|0\\.[6-9]x|1\\.[1-5]x|加速版|慢速版|降调|升调|喊麦)",
            RegexOption.IGNORE_CASE
        )
        private val aiSongRegex = Regex(
            "(?:\\bai\\s*翻唱|\\bai\\s*演唱|\\bai\\s*生成|\\bai\\s*版|\\bai\\s*歌手|虚拟\\s*ai|ai作词|ai作曲|\\(ai\\)|（ai）|【ai】)",
            RegexOption.IGNORE_CASE
        )
        private val instrumentalRegex = Regex(
            "(?:纯音乐|轻音乐|钢琴曲|钢琴版|大提琴|古筝|笛子|小提琴|器乐|\\binstrumental\\b|\\bpiano\\s*ver|\\bost\\s*score|bgm)",
            RegexOption.IGNORE_CASE
        )
        private val cantoneseMarkerRegex = Regex(
            "(?:粤语|粤版|港乐|广东话|\\bcantonese\\b)",
            RegexOption.IGNORE_CASE
        )
        private val explicitMandarinVersionRegex = Regex(
            "(?:\\bchinese\\s*ver(?:sion)?\\b|\\bmandarin\\s*ver(?:sion)?\\b|中文版|国语版|普通话版|华语版)",
            RegexOption.IGNORE_CASE
        )
        private val explicitCantoneseVersionRegex = Regex(
            "(?:\\bcantonese\\s*ver(?:sion)?\\b|粤语版|粤版|广东版)",
            RegexOption.IGNORE_CASE
        )
        private val explicitEnglishVersionRegex = Regex(
            "(?:\\benglish\\s*ver(?:sion)?\\b|\\beng\\s*ver(?:sion)?\\b|英文版|英语版)",
            RegexOption.IGNORE_CASE
        )
        private val explicitJapaneseVersionRegex = Regex(
            "(?:\\bjapanese\\s*ver(?:sion)?\\b|\\bjpn?\\s*ver(?:sion)?\\b|日语版|日文版)",
            RegexOption.IGNORE_CASE
        )
        private val explicitKoreanVersionRegex = Regex(
            "(?:\\bkorean\\s*ver(?:sion)?\\b|\\bkor\\s*ver(?:sion)?\\b|\\bkr\\s*ver(?:sion)?\\b|韩语版|韩文版)",
            RegexOption.IGNORE_CASE
        )

        /**
         * 识别单曲标题/版本标签中显式声明的语种版本（如 `Trap (Chinese Ver.)` / `日语版`），
         * 防止跨语种翻唱/特供版被来源频道先验 `channelLanguageHint` 误归类。
         */
        fun detectExplicitVersionLanguage(song: Song): String {
            val text = "${song.title} ${song.versionTag}".trim()
            if (text.isBlank()) return ""
            return when {
                explicitMandarinVersionRegex.containsMatchIn(text) -> SongLangTag.MANDARIN.code
                explicitCantoneseVersionRegex.containsMatchIn(text) -> SongLangTag.CANTONESE.code
                explicitJapaneseVersionRegex.containsMatchIn(text) -> SongLangTag.JAPANESE.code
                explicitKoreanVersionRegex.containsMatchIn(text) -> SongLangTag.KOREAN.code
                explicitEnglishVersionRegex.containsMatchIn(text) -> SongLangTag.ENGLISH.code
                else -> ""
            }
        }

        private fun hasJapaneseKana(text: String): Boolean = text.any { ch ->
            ch.code in 0x3040..0x309F || ch.code in 0x30A0..0x30FF || ch.code in 0x31F0..0x31FF
        }

        private fun hasKoreanHangul(text: String): Boolean = text.any { ch ->
            ch.code in 0xAC00..0xD7AF || ch.code in 0x1100..0x11FF || ch.code in 0x3130..0x318F
        }

        internal fun resolveWithFallbackAndHint(
            song: Song,
            flags: Set<String>,
            channelLanguageHint: String = ""
        ): Pair<String, Boolean> {
            if (SongLangTag.INSTRUMENTAL.code in flags) {
                return SongLangTag.INSTRUMENTAL.code to false
            }
            val explicitVerLang = detectExplicitVersionLanguage(song)
            if (explicitVerLang.isNotBlank()) {
                return explicitVerLang to false
            }
            val text = "${song.title} ${song.artist} ${song.album}".trim()
            if (cantoneseMarkerRegex.containsMatchIn(text)) {
                return SongLangTag.CANTONESE.code to false
            }
            val hint = channelLanguageHint.trim().uppercase(Locale.ROOT)
            val titleHasKana = hasJapaneseKana(song.title)
            val titleHasHangul = hasKoreanHangul(song.title)
            if (titleHasKana) return SongLangTag.JAPANESE.code to true
            if (titleHasHangul) return SongLangTag.KOREAN.code to true
            if (hint.isNotBlank() && SongLangTag.fromCode(hint)?.isLanguage == true) {
                // 来源先验仅在不与显式版本声明、纯音乐或假名/谚文冲突时生效，解决英文/纯汉字标题日韩歌误判
                return hint to true
            }
            return inferLanguageConservatively(song, flags)
        }

        fun mapRawLanguageToCode(rawLanguage: String?): String {
            val clean = rawLanguage?.trim()?.lowercase(Locale.ROOT).orEmpty()
            if (clean.isBlank()) return ""
            return when {
                clean.contains("纯音乐") || clean.contains("轻音乐") || clean.contains("器乐") || clean.contains("instrumental") ->
                    SongLangTag.INSTRUMENTAL.code
                clean.contains("粤") || clean.contains("canton") || clean.contains("广东") ->
                    SongLangTag.CANTONESE.code
                clean.contains("国") || clean.contains("普通话") || clean.contains("华语") ||
                    clean.contains("中文") || clean.contains("mandarin") || clean.contains("chinese") ||
                    clean.contains("闽南") || clean.contains("台语") ->
                    SongLangTag.MANDARIN.code
                clean.contains("日") || clean.contains("japan") || clean == "jp" ->
                    SongLangTag.JAPANESE.code
                clean.contains("韩") || clean.contains("korea") || clean == "kr" ->
                    SongLangTag.KOREAN.code
                clean.contains("英") || clean.contains("欧美") || clean.contains("english") ||
                    clean == "en" || clean.contains("美") || clean.contains("欧") ->
                    SongLangTag.ENGLISH.code
                else -> ""
            }
        }

        fun detectContentFlags(
            song: Song,
            rawLanguage: String = "",
            rawTags: Collection<String> = emptyList()
        ): Set<String> {
            // 仅基于单曲标题与版本标签判定内容形态，避免专辑名（如巡演合辑/钢琴精选）误杀正常录音室曲目
            val trackText = "${song.title} ${song.versionTag}".trim()
            val normalizedTags = rawTags.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }
            val flags = LinkedHashSet<String>()
            if (isLiveVersionSong(song) || normalizedTags.any { it == "现场" || it == "live" || it == "现场版" }) {
                flags.add(SongLangTag.LIVE.code)
            }
            val isDjMatch = djOnlyRegex.containsMatchIn(trackText)
            if (isDjMatch || normalizedTags.any { it == "dj" || it == "dj舞曲" || it == "车载dj" }) {
                flags.add(SongLangTag.DJ.code)
            }
            if (coverOnlyRegex.containsMatchIn(trackText) ||
                (isCoverOrRemixSong(song) && !isDjMatch) ||
                normalizedTags.any { it == "翻唱" || it == "cover" }
            ) {
                flags.add(SongLangTag.COVER.code)
            }
            if (aiSongRegex.containsMatchIn(trackText) ||
                normalizedTags.any { it == "ai歌曲" || it == "ai翻唱" } ||
                (song.artist.contains("AI", ignoreCase = false) && song.artist.length <= 14 &&
                    (song.artist.startsWith("AI") || song.artist.contains("AI孙燕姿") || song.artist.contains("AI歌手")))
            ) {
                flags.add(SongLangTag.AI_SONG.code)
            }
            val langCode = mapRawLanguageToCode(rawLanguage)
            if (langCode == SongLangTag.INSTRUMENTAL.code ||
                isAccompanimentSong(song) ||
                instrumentalRegex.containsMatchIn(trackText) ||
                normalizedTags.any { it == "纯音乐" || it == "轻音乐" || it == "器乐" || it == "伴奏" }
            ) {
                flags.add(SongLangTag.INSTRUMENTAL.code)
            }
            return flags
        }

        fun inferLanguageConservatively(song: Song, contentFlags: Set<String>): Pair<String, Boolean> {
            if (SongLangTag.INSTRUMENTAL.code in contentFlags) {
                return SongLangTag.INSTRUMENTAL.code to false
            }
            val text = "${song.title} ${song.artist} ${song.album}".trim()
            if (cantoneseMarkerRegex.containsMatchIn(text)) {
                return SongLangTag.CANTONESE.code to false
            }
            val hasKana = text.any { ch ->
                ch.code in 0x3040..0x309F || ch.code in 0x30A0..0x30FF || ch.code in 0x31F0..0x31FF
            }
            if (hasKana) return SongLangTag.JAPANESE.code to true
            val hasHangul = text.any { ch ->
                ch.code in 0xAC00..0xD7AF || ch.code in 0x1100..0x11FF || ch.code in 0x3130..0x318F
            }
            if (hasHangul) return SongLangTag.KOREAN.code to true

            var hanCount = 0
            var latinCount = 0
            for (ch in song.title) {
                when {
                    ch.code in 0x4E00..0x9FFF -> hanCount++
                    ch in 'a'..'z' || ch in 'A'..'Z' -> latinCount++
                }
            }
            val artistHasHan = song.artist.any { it.code in 0x4E00..0x9FFF }
            return when {
                hanCount > 0 -> SongLangTag.MANDARIN.code to true
                latinCount >= 3 && !artistHasHan -> SongLangTag.ENGLISH.code to true
                artistHasHan -> SongLangTag.MANDARIN.code to true
                else -> "" to true
            }
        }
    }

    // 持久化至 filesDir/recommendation/，避免「一键清理缓存」误删 5000 首歌曲语种/风格标签索引导致重启后推荐命中率归零
    private val cacheFile: File? by lazy {
        customCacheFile ?: runCatching {
            context?.applicationContext?.filesDir?.resolve("recommendation")?.resolve("song_tag_meta_cache_v1.json")
        }.getOrNull()
    }
    private val legacyCacheFile: File? by lazy {
        if (customCacheFile != null) null
        else runCatching {
            context?.applicationContext?.cacheDir?.resolve("song_tag_meta_cache_v1.json")
        }.getOrNull()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val persistLock = Any()
    private var persistDebounceJob: Job? = null
    private val clearGeneration = AtomicLong(0L)

    private val lruMap: MutableMap<String, SongTagMeta> = Collections.synchronizedMap(
        object : LinkedHashMap<String, SongTagMeta>(256, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, SongTagMeta>?): Boolean =
                size > MAX_CACHE_ENTRIES
        }
    )
    // 会话级已查云端仍无语种的曲目键集合（不落盘，重启清空；避免同会话重复请求空结果，同时绝不阻断旧缓存假命中的首次纠偏）
    private val sessionCloudEmptyLangKeys = com.concept.music.util.BoundedLruSet<String>(2_000)

    @Volatile
    private var loadedFromDisk = false

    /**
     * 仅在无在途防抖写盘时释放内存 LRU 标签索引（绝不删除磁盘文件，下次访问按需懒加载）。
     */
    fun trimMemoryCaches() {
        synchronized(persistLock) {
            if (persistDebounceJob?.isActive == true) return
            lruMap.clear()
            loadedFromDisk = false
        }
    }

    private fun ensureLoaded() {
        if (loadedFromDisk) return
        synchronized<Unit>(this) {
            if (loadedFromDisk) return
            try {
                val primary = cacheFile ?: return
                val legacy = legacyCacheFile
                val source = when {
                    primary.exists() -> primary
                    legacy != null && legacy.exists() -> legacy
                    else -> return
                }
                try {
                    var parsedEntries = 0
                    var validRoot = false
                    source.bufferedReader(Charsets.UTF_8, 32 * 1024).use { buffered ->
                        val jr = JsonReader(buffered)
                        when (jr.peek()) {
                            JsonToken.BEGIN_OBJECT -> {
                                validRoot = true
                                jr.beginObject()
                                synchronized(lruMap) {
                                    while (jr.hasNext()) {
                                        val k = jr.nextName()
                                        if (parsedEntries >= MAX_CACHE_ENTRIES) {
                                            jr.skipValue()
                                            continue
                                        }
                                        val v = FastModelTypeAdapters.songTagMetaAdapter.read(jr)
                                        if (k.isNotBlank() && v != null) {
                                            lruMap[k] = v
                                            parsedEntries++
                                        }
                                    }
                                }
                                jr.endObject()
                            }
                            JsonToken.NULL -> {
                                jr.nextNull()
                            }
                            else -> {
                                jr.skipValue()
                            }
                        }
                    }
                    if (!validRoot) {
                        AtomicFilePersistence.backupCorruptFileIfNeeded(source)
                    } else if (parsedEntries > 0 && source == legacy && !primary.exists()) {
                        persistAsync(immediate = false)
                    }
                    Unit
                } catch (_: Throwable) {
                    AtomicFilePersistence.backupCorruptFileIfNeeded(source)
                    Unit
                }
            } finally {
                // 必须在锁内磁盘水合完成后再发布 loadedFromDisk = true，杜绝 DCL 竞态读空覆写磁盘缓存
                loadedFromDisk = true
            }
        }
    }

    private fun persistAsync(immediate: Boolean = false) {
        val f = cacheFile ?: return
        synchronized(persistLock) {
            val scheduledGen = clearGeneration.get()
            persistDebounceJob?.cancel()
            persistDebounceJob = ioScope.launch {
                if (!immediate) delay(1_800L)
                if (clearGeneration.get() != scheduledGen) return@launch
                val snapshot: Map<String, SongTagMeta> = synchronized(lruMap) { LinkedHashMap(lruMap) }
                if (clearGeneration.get() != scheduledGen) return@launch
                suspendRunCatching {
                    AtomicFilePersistence.writeJsonAtomically(f, syncToDisk = false) { writer ->
                        KugouSigner.gson.toJson(snapshot, writer)
                    }
                    legacyCacheFile?.let { old -> if (old.exists()) runCatching { old.delete() } }
                }
            }
        }
    }

    internal fun trackCacheKeys(song: Song): List<String> = buildList {
        val cleanHash = song.hash.trim().lowercase(Locale.ROOT)
        if (cleanHash.isNotBlank()) add("h:$cleanHash")
        if (song.albumAudioId > 0L) add("aa:${song.albumAudioId}")
    }

    internal fun albumLangCacheKey(song: Song): String? {
        val aid = song.albumId.trim()
        return if (aid.isNotBlank() && aid != "0") "alb:$aid" else null
    }

    fun prewarmDiskCacheAsync() {
        if (loadedFromDisk || cacheFile == null) return
        ioScope.launch {
            suspendRunCatching { ensureLoaded() }
        }
    }

    fun peek(song: Song, loadDiskIfNeeded: Boolean = true): SongTagMeta? {
        if (loadDiskIfNeeded) {
            ensureLoaded()
        } else if (!loadedFromDisk) {
            return null
        }
        synchronized(lruMap) {
            for (key in trackCacheKeys(song)) {
                lruMap[key]?.let { return it }
            }
            // 仅从专辑级键复用纯语种字段，绝不继承同专辑其他曲目的单曲 contentFlags（防 Live/伴奏跨曲污染）
            albumLangCacheKey(song)?.let { albKey ->
                lruMap[albKey]?.let { albMeta ->
                    return albMeta.copy(contentFlags = emptySet(), styleIds = emptySet())
                }
            }
        }
        return null
    }

    fun put(song: Song, meta: SongTagMeta, persist: Boolean = true) {
        ensureLoaded()
        val trackKeys = trackCacheKeys(song)
        val albKey = albumLangCacheKey(song)
        if (trackKeys.isEmpty() && albKey == null) return
        synchronized(lruMap) {
            trackKeys.forEach { k -> lruMap[k] = meta }
            // 专辑级键仅缓存已确认的权威语种（不含单曲专属的 contentFlags/styleIds），根治同专辑串染误杀
            if (albKey != null && !meta.isInferredLanguage && meta.languageCode.isNotBlank() &&
                meta.languageCode != SongLangTag.INSTRUMENTAL.code
            ) {
                lruMap[albKey] = SongTagMeta(
                    languageCode = meta.languageCode,
                    isInferredLanguage = false,
                    contentFlags = emptySet(),
                    styleIds = emptySet(),
                    rawLanguage = meta.rawLanguage,
                    updatedAtMs = meta.updatedAtMs
                )
            }
        }
        if (persist) persistAsync()
    }

    /**
     * 快速本地解析（不发起网络请求）：
     * 优先命中已确认缓存 → 消费随曲下发的 `song.language`（零网络）→ 显式版本标注 / 来源频道先验 → 保守字符集推断。
     * 冷启动首屏热路径可传 `loadDiskIfNeeded = false`，避免在首帧水合阶段同步阻塞解析 700KB+ 磁盘标签索引。
     */
    fun resolveFast(
        song: Song,
        loadDiskIfNeeded: Boolean = true,
        channelLanguageHint: String = ""
    ): SongTagMeta {
        val cached = peek(song, loadDiskIfNeeded = loadDiskIfNeeded)
        val embeddedRawLang = song.language.trim()
        val embeddedLangCode = mapRawLanguageToCode(embeddedRawLang)
        if (cached != null && cached.hasConfirmedLanguage()) {
            val localFlags = detectContentFlags(song, cached.rawLanguage.ifBlank { embeddedRawLang })
            return if (localFlags.all { it in cached.contentFlags }) cached
            else cached.copy(contentFlags = cached.contentFlags + localFlags)
        }
        val effectiveRawLang = embeddedRawLang.ifBlank { cached?.rawLanguage.orEmpty() }
        val flags = (cached?.contentFlags.orEmpty()) + detectContentFlags(song, effectiveRawLang)
        val styles = (cached?.styleIds.orEmpty()) +
            StylePrefTag.matchExplicitTrackStyleHints(song.title, song.album, song.versionTag)
        if (embeddedLangCode.isNotBlank()) {
            val finalLang = if (SongLangTag.INSTRUMENTAL.code in flags) SongLangTag.INSTRUMENTAL.code else embeddedLangCode
            return SongTagMeta(
                languageCode = finalLang,
                isInferredLanguage = false,
                contentFlags = flags,
                styleIds = styles,
                rawLanguage = embeddedRawLang,
                updatedAtMs = System.currentTimeMillis()
            )
        }
        val (resolvedLang, inferred) = resolveWithFallbackAndHint(song, flags, channelLanguageHint)
        val finalLang = resolvedLang.ifBlank { cached?.languageCode.orEmpty() }
        return SongTagMeta(
            languageCode = finalLang,
            isInferredLanguage = inferred,
            contentFlags = flags,
            styleIds = styles,
            rawLanguage = effectiveRawLang,
            updatedAtMs = cached?.updatedAtMs?.takeIf { it > 0L } ?: System.currentTimeMillis()
        )
    }

    /**
     * 批量补全候选曲目的真实语种与流派标签：
     * 1. 仅在缓存拥有**已确认权威语种**（`hasConfirmedLanguage()`）时跳过云端查询，彻底修复 `styleIds.isNotEmpty()` 假命中锁死推断值的缺陷；
     * 2. 零网络优先消费随曲下发的 `song.language` 与全站共享 `musicRepo.albumLanguageCache`；
     * 3. 优先保障 `prioritySongKeys`（定向语种召回与相似扩散曲目）排在批量查询前列，避免截断；
     * 4. 云端无结果时依次回退：显式版本标注（如 `Chinese Ver.`）→ 假名/谚文 → 来源频道先验 `channelLanguageHints` → 保守字符集推断。
     */
    suspend fun enrichAndResolveBatch(
        songs: List<Song>,
        musicRepo: MusicApiRepository,
        channelLanguageHints: Map<String, String> = emptyMap(),
        prioritySongKeys: Set<String> = emptySet()
    ): Map<String, SongTagMeta> {
        ensureLoaded()
        if (songs.isEmpty()) return emptyMap()

        val result = LinkedHashMap<String, SongTagMeta>(songs.size)
        val needCloudFetch = mutableListOf<Song>()
        val cachedFallbackByKey = HashMap<String, SongTagMeta>()
        val now = System.currentTimeMillis()
        var cacheMutated = false

        for (song in songs) {
            val songKey = songPrimaryKey(song)
            val hint = channelLanguageHints[songKey].orEmpty()
            val cached = peek(song)
            if (cached != null && cached.hasConfirmedLanguage()) {
                val mergedFlags = cached.contentFlags + detectContentFlags(song, cached.rawLanguage)
                result[songKey] = if (mergedFlags.size == cached.contentFlags.size) cached
                else cached.copy(contentFlags = mergedFlags)
                continue
            }

            // 优先零网络消费随曲下发 trans_param.language 或共享 albumLanguageCache
            val sharedRawLang = song.language.trim().ifBlank {
                val aid = song.albumId.trim()
                val fromAlb = if (aid.isNotBlank() && aid != "0") musicRepo.albumLanguageCache[aid].orEmpty() else ""
                fromAlb.ifBlank {
                    if (song.albumAudioId > 0L) musicRepo.albumLanguageCache["aaid_${song.albumAudioId}"].orEmpty() else ""
                }
            }
            val sharedLangCode = mapRawLanguageToCode(sharedRawLang)
            if (sharedLangCode.isNotBlank()) {
                val flags = (cached?.contentFlags.orEmpty()) + detectContentFlags(song, sharedRawLang)
                val finalLang = if (SongLangTag.INSTRUMENTAL.code in flags) SongLangTag.INSTRUMENTAL.code else sharedLangCode
                val styles = (cached?.styleIds.orEmpty()) +
                    StylePrefTag.matchExplicitTrackStyleHints(song.title, song.album, song.versionTag)
                val meta = SongTagMeta(
                    languageCode = finalLang,
                    isInferredLanguage = false,
                    contentFlags = flags,
                    styleIds = styles,
                    rawLanguage = sharedRawLang,
                    updatedAtMs = now
                )
                result[songKey] = meta
                put(song, meta, persist = false)
                cacheMutated = true
                continue
            }

            // 同会话内已确认云端返回空语种的曲目不再重复发起请求，但仍实时套用本轮 channelLanguageHint
            if (sessionCloudEmptyLangKeys.contains(songKey)) {
                val flags = (cached?.contentFlags.orEmpty()) + detectContentFlags(song, cached?.rawLanguage.orEmpty())
                val (fallbackLang, isInferred) = resolveWithFallbackAndHint(song, flags, hint)
                val styles = (cached?.styleIds.orEmpty()) +
                    StylePrefTag.matchExplicitTrackStyleHints(song.title, song.album, song.versionTag)
                result[songKey] = SongTagMeta(
                    languageCode = fallbackLang.ifBlank { cached?.languageCode.orEmpty() },
                    isInferredLanguage = isInferred,
                    contentFlags = flags,
                    styleIds = styles,
                    rawLanguage = cached?.rawLanguage.orEmpty(),
                    updatedAtMs = cached?.updatedAtMs ?: now
                )
                continue
            }

            if (cached != null) cachedFallbackByKey[songKey] = cached
            needCloudFetch.add(song)
        }

        if (needCloudFetch.isNotEmpty()) {
            val orderedFetch = if (prioritySongKeys.isEmpty()) {
                needCloudFetch
            } else {
                val prioritized = ArrayList<Song>(needCloudFetch.size)
                val regular = ArrayList<Song>(needCloudFetch.size)
                for (s in needCloudFetch) {
                    if (songPrimaryKey(s) in prioritySongKeys) prioritized.add(s) else regular.add(s)
                }
                prioritized.addAll(regular)
                prioritized
            }
            val cloudMap = suspendRunCatching {
                musicRepo.batchFetchSongLanguageAndTags(orderedFetch)
            }.getOrDefault(emptyMap())
            val cloudResponded = cloudMap.isNotEmpty()

            for (song in orderedFetch) {
                val songKey = songPrimaryKey(song)
                val cached = cachedFallbackByKey[songKey]
                val hint = channelLanguageHints[songKey].orEmpty()
                val cloudInfo = cloudMap[songKey]
                    ?: cloudMap["aa:${song.albumAudioId}"]
                    ?: cloudMap["alb:${song.albumId.trim()}"]
                val rawLang = cloudInfo?.first.orEmpty()
                val rawTags = cloudInfo?.second.orEmpty()
                val flags = (cached?.contentFlags.orEmpty()) + detectContentFlags(song, rawLang, rawTags)
                val mappedCloudLang = mapRawLanguageToCode(rawLang)
                val explicitVerLang = detectExplicitVersionLanguage(song)
                val (finalLang, isInferred) = when {
                    explicitVerLang.isNotBlank() && mappedCloudLang.isBlank() -> explicitVerLang to false
                    mappedCloudLang.isNotBlank() -> {
                        val lang = if (SongLangTag.INSTRUMENTAL.code in flags) SongLangTag.INSTRUMENTAL.code else mappedCloudLang
                        lang to false
                    }
                    else -> {
                        if (cloudResponded) sessionCloudEmptyLangKeys.add(songKey)
                        resolveWithFallbackAndHint(song, flags, hint)
                    }
                }
                val styleIds = (cached?.styleIds.orEmpty()) +
                    StylePrefTag.matchLabelsFromRawTags(rawTags) +
                    StylePrefTag.matchExplicitTrackStyleHints(song.title, song.album, song.versionTag)
                val meta = SongTagMeta(
                    languageCode = finalLang,
                    isInferredLanguage = isInferred,
                    contentFlags = flags,
                    styleIds = styleIds,
                    rawLanguage = rawLang.ifBlank { cached?.rawLanguage.orEmpty() },
                    updatedAtMs = now
                )
                result[songKey] = meta
                // 仅持久化权威确认语种或含有效曲风/形态的条目；不将仅靠 channelLanguageHint 得到的临时推断锁死为权威语种
                if (!isInferred || styleIds.isNotEmpty() || flags.isNotEmpty()) {
                    val toPersist = if (isInferred && hint.isNotBlank() && finalLang == hint.uppercase(Locale.ROOT)) {
                        meta.copy(isInferredLanguage = true)
                    } else {
                        meta
                    }
                    put(song, toPersist, persist = false)
                    cacheMutated = true
                }
            }
        }
        if (cacheMutated) persistAsync()

        return result
    }

    fun clear() {
        synchronized(this) {
            clearGeneration.incrementAndGet()
            loadedFromDisk = true
            synchronized(lruMap) { lruMap.clear() }
            sessionCloudEmptyLangKeys.clear()
            synchronized(persistLock) {
                persistDebounceJob?.cancel()
                persistDebounceJob = null
            }
        }
        ioScope.launch {
            cacheFile?.let { f ->
                suspendRunCatching { if (f.exists()) f.delete() }
            }
            legacyCacheFile?.let { f ->
                suspendRunCatching { if (f.exists()) f.delete() }
            }
        }
    }

    fun songPrimaryKey(song: Song): String =
        song.hash.ifBlank { song.id }.trim().lowercase(Locale.ROOT)
}
