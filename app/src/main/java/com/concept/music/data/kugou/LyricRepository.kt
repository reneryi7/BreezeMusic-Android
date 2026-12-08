package com.concept.music.data.kugou

import com.concept.music.data.model.LyricData
import com.concept.music.data.model.Song
import com.concept.music.util.AtomicFilePersistence
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Base64
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class LyricRepository(
    private val transport: KugouTransport,
    private val device: () -> DeviceIdentity = { DeviceIdentity("00000000-0000-0000-0000-000000000000", "0", "Android") },
    private val diskCacheDir: File? = null
) {

    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val inFlightLyrics = ConcurrentHashMap<String, Deferred<LyricData>>()
    private val diskIoLock = Any()
    private val diskCacheEpoch = AtomicLong(0L)

    private val cache = object : LinkedHashMap<String, LyricData>(80, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, LyricData>?): Boolean {
            return size > 80
        }
    }

    /**
     * 仅释放内存中的逐字歌词对象（不删磁盘缓存），可选保留当前正在播放的曲目键以保证零卡顿。
     */
    fun trimMemoryCaches(keepCacheKey: String? = null) {
        synchronized(cache) {
            if (keepCacheKey.isNullOrBlank()) {
                cache.clear()
            } else {
                val kept = cache[keepCacheKey]
                cache.clear()
                if (kept != null) {
                    cache[keepCacheKey] = kept
                }
            }
        }
    }

    private fun safeDiskFileFor(cacheKey: String): File? {
        val dir = diskCacheDir ?: return null
        if (cacheKey.isBlank()) return null
        val safe = buildString(cacheKey.length) {
            for (ch in cacheKey) {
                if (ch.isLetterOrDigit() || ch == '_' || ch == '-') append(ch) else append('_')
            }
        }.take(96)
        if (safe.isBlank()) return null
        return File(dir, "$safe.json")
    }

    private fun readDiskLyric(cacheKey: String): LyricData? {
        val file = safeDiskFileFor(cacheKey) ?: return null
        return synchronized(diskIoLock) {
            if (!file.exists() || file.length() <= 2L) return@synchronized null
            runCatching {
                file.bufferedReader(Charsets.UTF_8).use { reader ->
                    KugouSigner.gson.fromJson(reader, LyricData::class.java)
                }?.takeIf { it.lines.isNotEmpty() }?.also {
                    // 仅当文件 mtime 距今超过 24 小时才刷新，避免每次切歌命中本地歌词都写闪存 inode
                    val nowMs = System.currentTimeMillis()
                    if (nowMs - file.lastModified() > 24L * 3600_000L) {
                        runCatching { file.setLastModified(nowMs) }
                    }
                }
            }.getOrNull()
        }
    }

    private fun writeDiskLyricAsync(cacheKey: String, data: LyricData) {
        val dir = diskCacheDir ?: return
        if (cacheKey.isBlank() || data.lines.isEmpty()) return
        val writeEpoch = diskCacheEpoch.get()
        repoScope.launch {
            suspendRunCatching {
                synchronized(diskIoLock) {
                    if (diskCacheEpoch.get() != writeEpoch) return@synchronized
                    if (!dir.exists()) dir.mkdirs()
                    val target = safeDiskFileFor(cacheKey) ?: return@synchronized
                    // 通过 AtomicFilePersistence 使用唯一临时文件名（含线程 ID / 纳秒时间戳 / 序号）原子落盘，
                    // 并与 clearCache/invalidateSongCache 串行互斥；歌词缓存位于 cacheDir 可重建，关闭 fsync 消除切歌磁盘阻塞
                    AtomicFilePersistence.writeJsonAtomically(target, syncToDisk = false) { writer ->
                        KugouSigner.gson.toJson(data, writer)
                    }
                    val files = dir.listFiles()?.filter { it.isFile && it.name.endsWith(".json") }
                    if (files != null && files.size > 220) {
                        files.sortedBy { it.lastModified() }.take(files.size - 180).forEach { runCatching { it.delete() } }
                    }
                }
            }
        }
    }

    internal fun putCacheForTest(key: String, data: LyricData) {
        synchronized(cache) {
            cache[key] = data
        }
    }

    fun cachedEntryCount(): Int = synchronized(cache) { cache.size }

    fun clearCache() {
        diskCacheEpoch.incrementAndGet()
        synchronized(cache) {
            cache.clear()
        }
        diskCacheDir?.let { dir ->
            repoScope.launch {
                suspendRunCatching {
                    synchronized(diskIoLock) {
                        dir.listFiles()?.forEach { if (it.isFile) runCatching { it.delete() } }
                    }
                }
            }
        }
    }

    fun invalidateSongCache(songId: String) {
        if (songId.isBlank()) return
        val stripped = songId.removePrefix("local_")
        diskCacheEpoch.incrementAndGet()
        synchronized(cache) {
            cache.remove(songId)
            cache.remove(stripped)
            cache.remove("local_$stripped")
        }
        if (diskCacheDir != null) {
            repoScope.launch {
                suspendRunCatching {
                    synchronized(diskIoLock) {
                        listOf(songId, stripped, "local_$stripped").distinct().forEach { key ->
                            runCatching { safeDiskFileFor(key)?.takeIf { it.exists() }?.delete() }
                        }
                    }
                }
            }
        }
    }

    private fun isPredominantlyChinese(data: LyricData?): Boolean {
        if (data == null || data.lines.isEmpty()) return false
        var totalLetters = 0
        var cjkCount = 0
        var kanaHangulCount = 0
        for (line in data.lines) {
            for (ch in line.text) {
                if (ch.isWhitespace()) continue
                if (ch in '\u3040'..'\u30ff' || ch in '\uac00'..'\ud7af') {
                    kanaHangulCount++
                    totalLetters++
                } else if (ch in '\u4e00'..'\u9fff') {
                    cjkCount++
                    totalLetters++
                } else if (ch.isLetter()) {
                    totalLetters++
                }
            }
        }
        if (totalLetters == 0 || kanaHangulCount > 0) return false
        return cjkCount.toFloat() / totalLetters.toFloat() >= 0.60f
    }

    suspend fun getLyric(song: Song): LyricData {
        val cacheKey = song.id.ifBlank { song.hash }
        if (cacheKey.isNotBlank()) {
            synchronized(cache) {
                cache[cacheKey]?.takeIf { it.lines.isNotEmpty() }?.let { return it }
            }
            val deferred = inFlightLyrics.computeIfAbsent(cacheKey) {
                repoScope.async(start = CoroutineStart.LAZY) {
                    loadLyricInternal(song, cacheKey)
                }.also { created ->
                    created.invokeOnCompletion {
                        inFlightLyrics.remove(cacheKey, created)
                    }
                }
            }
            deferred.start()
            return deferred.await()
        }
        return loadLyricInternal(song, cacheKey)
    }

    private suspend fun loadLyricInternal(song: Song, cacheKey: String): LyricData {
        return withContext(Dispatchers.IO) {
            // 本地歌曲 5 级歌词管线：
            // 1. 单曲手动绑定独立歌词 -> 2. 同目录同名 .lrc/.krc -> 3. 已导入独立歌词目录 -> 4. 音频内嵌歌词 -> 5. (可选) 有网自动匹配酷狗 KRC 逐字歌词
            if (song.isLocalSong) {
                val localResolved = suspendRunCatching {
                    com.concept.music.data.vip.VipManager.localMusic.resolveLocalLyric(song)
                }.getOrNull()
                if (localResolved != null && localResolved.lyricData.lines.isNotEmpty()) {
                    if (cacheKey.isNotBlank()) synchronized(cache) { cache[cacheKey] = localResolved.lyricData }
                    return@withContext localResolved.lyricData
                }
                val allowOnlineFallback = com.concept.music.data.vip.VipManager.localMusic.onlineLyricFallbackEnabled.value &&
                    com.concept.music.service.AppPermissionManager.isPermissionEnabled(
                        com.concept.music.service.AppPermissionType.NETWORK_ACCESS
                    )
                if (!allowOnlineFallback) {
                    return@withContext LyricData()
                }
            }

            // 磁盘 LRU 歌词缓存（跨重启/回听 0 网络秒出逐字与双语歌词）
            if (!song.isLocalSong && cacheKey.isNotBlank()) {
                readDiskLyric(cacheKey)?.let { cachedDisk ->
                    synchronized(cache) { cache[cacheKey] = cachedDisk }
                    return@withContext cachedDisk
                }
            }

            val candidates = searchLyricCandidates(song)
            if (candidates.isEmpty()) {
                return@withContext LyricData()
            }

            fun scoreLyricData(data: LyricData?): Int {
                if (data == null || data.lines.isEmpty()) return 0
                var s = 10
                if (data.isKrc) s += 5
                if (data.hasTranslation) s += 20
                if (data.hasPhonetic) s += 20
                return s
            }

            // 1. 尝试首个最佳候选
            val firstCandidate = candidates.first()
            var bestData = downloadLyric(firstCandidate.id, firstCandidate.accesskey, fmt = "krc")
            var bestScore = scoreLyricData(bestData)

            // 2. 若首个候选为外语/粤语歌且缺少翻译或音译注音，扩大候选搜索范围择优挑选含官方翻译与注音的 KRC；
            //    对纯中文歌曲（中文占比 >= 60% 且无假名/韩文）直接采纳首个有效 KRC，避免无意义串行下载 6 次
            val maxCandidatesToCheck = 6
            val needExtraLayers = bestData == null ||
                (!isPredominantlyChinese(bestData) && (!bestData.hasTranslation || !bestData.hasPhonetic))
            if (needExtraLayers && candidates.size > 1) {
                // 分批并发拉取候选 KRC（先 2 路，命中完整翻译+音译即早停，否则再拉剩余最多 3 路），削减冗余外语歌词流量与 RTT
                val altCandidates = candidates.subList(1, candidates.size.coerceAtMost(maxCandidatesToCheck))
                fun absorbAltBatch(batch: List<LyricData?>): Boolean {
                    for (altData in batch) {
                        if (altData == null) continue
                        val altScore = scoreLyricData(altData)
                        if (altScore > bestScore) {
                            bestData = altData
                            bestScore = altScore
                            if (altData.hasTranslation && altData.hasPhonetic) return true
                        } else if (bestData != null && altData.lines.size == bestData!!.lines.size) {
                            val currentBest = bestData!!
                            val needTrans = !currentBest.hasTranslation && altData.hasTranslation
                            val needPhonetic = !currentBest.hasPhonetic && altData.hasPhonetic
                            if (needTrans || needPhonetic) {
                                val mergedLines = currentBest.lines.mapIndexed { idx, line ->
                                    val other = altData.lines.getOrNull(idx)
                                    line.copy(
                                        translation = line.translation ?: other?.translation,
                                        phonetic = line.phonetic ?: other?.phonetic
                                    )
                                }
                                bestData = currentBest.copy(lines = mergedLines)
                                bestScore = scoreLyricData(bestData)
                                if (bestData!!.hasTranslation && bestData!!.hasPhonetic) return true
                            }
                        }
                    }
                    return false
                }
                val firstBatch = altCandidates.take(2)
                val firstResults = kotlinx.coroutines.coroutineScope {
                    firstBatch.map { alt ->
                        async { downloadLyric(alt.id, alt.accesskey, fmt = "krc") }
                    }.map { it.await() }
                }
                val satisfiedEarly = absorbAltBatch(firstResults)
                if (!satisfiedEarly && altCandidates.size > 2) {
                    val secondBatch = altCandidates.drop(2)
                    val secondResults = kotlinx.coroutines.coroutineScope {
                        secondBatch.map { alt ->
                            async { downloadLyric(alt.id, alt.accesskey, fmt = "krc") }
                        }.map { it.await() }
                    }
                    absorbAltBatch(secondResults)
                }
            }

            val finalBestData = bestData
            if (finalBestData != null && finalBestData.lines.isNotEmpty()) {
                if (cacheKey.isNotBlank()) {
                    synchronized(cache) { cache[cacheKey] = finalBestData }
                    if (!song.isLocalSong) writeDiskLyricAsync(cacheKey, finalBestData)
                }
                return@withContext finalBestData
            }

            // 3. KRC 不可用时降级 LRC（仅非空歌词才写入 LRU 缓存，杜绝网络抖动或取消协程导致空歌词永久投毒）
            val lrcData = downloadLyric(firstCandidate.id, firstCandidate.accesskey, fmt = "lrc")
            val finalData = lrcData ?: LyricData()
            if (cacheKey.isNotBlank() && finalData.lines.isNotEmpty()) {
                synchronized(cache) { cache[cacheKey] = finalData }
                if (!song.isLocalSong) writeDiskLyricAsync(cacheKey, finalData)
            }
            finalData
        }
    }

    /**
     * 获取用于内嵌音频标签或独立保存 `.lrc` 文件的标准 LRC 格式歌词文本（对齐 lisalee23042605/kgmusicbot 的 get_lyrics 逻辑）：
     * 1. 优先通过酷狗歌词候选下载官方 `fmt=lrc` 标准时间轴文本；
     * 2. 若官方 `fmt=lrc` 为空，自动将已解析的 KRC/LRC `LyricData` 格式化为标准 `[mm:ss.xx]` LRC 文本（支持双语对照导出）。
     */
    suspend fun getLrcTextForExport(song: Song, includeTranslation: Boolean = true): String = withContext(Dispatchers.IO) {
        val candidates = suspendRunCatching { searchLyricCandidates(song) }.getOrDefault(emptyList())
        if (candidates.isNotEmpty()) {
            val first = candidates.first()
            val rawLrc = downloadRawLrcString(first.id, first.accesskey, song.hash)
            if (rawLrc.isNotBlank() && !includeTranslation) {
                return@withContext rawLrc.trim()
            }
            val parsedData = suspendRunCatching { getLyric(song) }.getOrNull()
            if (parsedData != null && parsedData.lines.isNotEmpty()) {
                if (includeTranslation && parsedData.hasTranslation) {
                    return@withContext formatLyricDataAsLrc(song, parsedData, includeTranslation = true)
                }
                if (rawLrc.isNotBlank()) {
                    return@withContext rawLrc.trim()
                }
                return@withContext formatLyricDataAsLrc(song, parsedData, includeTranslation = false)
            }
            if (rawLrc.isNotBlank()) {
                return@withContext rawLrc.trim()
            }
        }
        val fallbackData = suspendRunCatching { getLyric(song) }.getOrNull()
        if (fallbackData != null && fallbackData.lines.isNotEmpty()) {
            return@withContext formatLyricDataAsLrc(song, fallbackData, includeTranslation = includeTranslation)
        }
        ""
    }

    internal fun formatLyricDataAsLrc(
        song: Song,
        lyricData: LyricData,
        includeTranslation: Boolean = true
    ): String {
        if (lyricData.lines.isEmpty()) return ""
        if (!lyricData.isKrc && lyricData.rawText.isNotBlank() && (!includeTranslation || !lyricData.hasTranslation)) {
            return lyricData.rawText.trim()
        }
        val sb = StringBuilder()
        if (song.title.isNotBlank()) sb.append("[ti:").append(song.title).append("]\n")
        if (song.artist.isNotBlank()) sb.append("[ar:").append(song.artist).append("]\n")
        if (song.album.isNotBlank()) sb.append("[al:").append(song.album).append("]\n")
        sb.append("[by:BreezeMusic]\n")

        for (line in lyricData.lines) {
            val totalMs = line.startTimeMs.coerceAtLeast(0L)
            val min = totalMs / 60_000L
            val sec = (totalMs % 60_000L) / 1000L
            val cs = (totalMs % 1000L) / 10L
            val tag = String.format(Locale.US, "[%02d:%02d.%02d]", min, sec, cs)
            sb.append(tag).append(line.text).append('\n')
            val trans = line.translation?.trim().orEmpty()
            if (includeTranslation && trans.isNotBlank() && trans != "//") {
                sb.append(tag).append(trans).append('\n')
            }
        }
        return sb.toString().trim()
    }

    private suspend fun downloadRawLrcString(id: String, accesskey: String, hash: String = ""): String {
        val query = buildMap {
            put("ver", "1")
            put("client", "pc")
            put("id", id)
            put("accesskey", accesskey)
            put("fmt", "lrc")
            put("charset", "utf8")
            if (hash.isNotBlank()) put("hash", hash.lowercase())
        }
        return try {
            val response = transport.callAdvanced(
                path = "/download",
                host = "https://lyrics.kugou.com",
                query = query,
                sign = false,
                includeDefaultParams = false
            )
            val content = response.body.text("content") ?: response.data.text("content") ?: return ""
            suspendRunCatching { String(Base64.getMimeDecoder().decode(content.trim()), Charsets.UTF_8) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: content
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            ""
        }
    }

    private suspend fun searchLyricCandidates(song: Song): List<LyricCandidate> {
        val d = device()
        val clientTime = System.currentTimeMillis() / 1000
        val effectiveHash = if (song.isLocalSong || song.hash.startsWith("local_")) "" else song.hash.lowercase()
        val effectiveKeyword = if (song.isLocalSong && song.artist.isNotBlank() && song.artist != "未知歌手") {
            "${song.artist} - ${song.title}"
        } else {
            song.title
        }
        val query = linkedMapOf(
            "album_audio_id" to song.albumAudioId.toString(),
            "appid" to "3116",
            "clientver" to "11440",
            "duration" to song.durationMs.toString(),
            "hash" to effectiveHash,
            "keyword" to effectiveKeyword,
            "lrctxt" to "1",
            "man" to "yes",
            "clienttime" to clientTime.toString(),
            "mid" to d.mid,
            "dfid" to d.dfid
        )
        val salt = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
        val sortedParams = query.toSortedMap().entries.joinToString("") { "${it.key}=${it.value}" }
        val signature = KugouSigner.md5("$salt$sortedParams$salt")
        query["signature"] = signature

        val primary = try {
            val response = transport.callAdvanced(
                path = "/v1/search",
                host = "https://lyrics.kugou.com",
                query = query,
                headers = mapOf(
                    "dfid" to d.dfid,
                    "mid" to d.mid,
                    "clienttime" to clientTime.toString()
                ),
                sign = false,
                includeDefaultParams = false
            )
            val candidates = response.data.objects("candidates").ifEmpty { response.body.objects("candidates") }
            candidates.mapNotNull {
                val id = it.text("id") ?: return@mapNotNull null
                val accesskey = it.text("accesskey") ?: return@mapNotNull null
                LyricCandidate(id, accesskey)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            emptyList()
        }
        if (primary.isNotEmpty()) return primary

        // 备用通道：对齐 kgmusicbot 的 krcs.kugou.com/search 接口（仅限具酷狗真实 Hash 的在线曲目）
        if (effectiveHash.isNotBlank()) {
            return try {
                val krcsResp = transport.callAdvanced(
                    path = "/search",
                    host = "https://krcs.kugou.com",
                    query = mapOf(
                        "ver" to "1",
                        "man" to "yes",
                        "client" to "mobi",
                        "hash" to song.hash.lowercase(),
                        "duration" to song.durationMs.toString(),
                        "album_audio_id" to song.albumAudioId.toString(),
                        "clienttime" to System.currentTimeMillis().toString()
                    ),
                    sign = false,
                    includeDefaultParams = false
                )
                val candidates = krcsResp.data.objects("candidates").ifEmpty { krcsResp.body.objects("candidates") }
                candidates.mapNotNull {
                    val id = it.text("id") ?: return@mapNotNull null
                    val accesskey = it.text("accesskey") ?: return@mapNotNull null
                    LyricCandidate(id, accesskey)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                emptyList()
            }
        }
        return emptyList()
    }

    private suspend fun downloadLyric(id: String, accesskey: String, fmt: String): LyricData? {
        val query = mapOf(
            "ver" to "1",
            "client" to "android",
            "id" to id,
            "accesskey" to accesskey,
            "fmt" to fmt,
            "charset" to "utf8"
        )
        return try {
            val response = transport.callAdvanced(
                path = "/download",
                host = "https://lyrics.kugou.com",
                query = query,
                sign = false,
                includeDefaultParams = false
            )
            val content = response.body.text("content") ?: response.data.text("content") ?: return null
            if (fmt == "krc") {
                val parsed = KrcDecoder.parseAuto(content, isBase64Krc = true)
                if (parsed.lines.isNotEmpty()) return parsed
            }
            val raw = suspendRunCatching { String(Base64.getMimeDecoder().decode(content), Charsets.UTF_8) }.getOrNull() ?: content
            KrcDecoder.parseLrcText(raw)
        } catch (c: CancellationException) {
            throw c
        } catch (_: Exception) {
            null
        }
    }

    private data class LyricCandidate(val id: String, val accesskey: String)
}
