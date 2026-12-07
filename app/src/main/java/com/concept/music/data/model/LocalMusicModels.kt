package com.concept.music.data.model

import androidx.compose.runtime.Immutable
import java.text.Collator
import java.util.Locale

/**
 * 「本地/云盘」独立双页中心的默认展示页偏好。
 * 优化后默认展示「本地音乐」，同时允许用户自由切换为默认展示「音乐云盘」。
 */
enum class LocalCloudDefaultTab(val key: String, val label: String) {
    LOCAL("local", "本地音乐"),
    CLOUD("cloud", "音乐云盘");

    companion object {
        fun fromKey(raw: String?): LocalCloudDefaultTab = when (raw?.lowercase(Locale.ROOT)) {
            "cloud" -> CLOUD
            else -> LOCAL
        }
    }
}

/**
 * 本地音频真实物理音质层级（严格互斥统计）：
 * - HI_RES：无损容器/编码且满足 位深 >= 24-bit 或 采样率 > 48kHz（主流播放器口径）
 * - LOSSLESS：其余 16-bit 无损格式（如 16-bit/44.1kHz、48kHz FLAC/WAV/ALAC）
 * - LOSSY：有损压缩格式（MP3 / AAC / OGG / OPUS / WMA 等）
 */
enum class LocalAudioQualityTier(val label: String) {
    HI_RES("Hi-Res"),
    LOSSLESS("无损"),
    LOSSY("有损")
}

/**
 * 本地音乐一级筛选维度
 */
enum class LocalPrimaryTab(val key: String, val label: String) {
    ALL_SONGS("all", "全部歌曲"),
    FOLDERS("folders", "文件夹"),
    ARTISTS("artists", "歌手"),
    ALBUMS("albums", "专辑")
}

/**
 * 本地音乐二级筛选 — 音质格式过滤（与主流播放器一致的筛选并集口径）
 */
enum class LocalQualityFilter(
    val key: String,
    val label: String,
    val shortHint: String
) {
    ALL("all", "全部格式", "展示全部本地曲目"),
    HI_RES("hi_res", "Hi-Res", "≥24bit 或 >48kHz 高解析无损"),
    FLAC_WAV("flac_wav", "FLAC/WAV", "全部 FLAC 与 WAV 无损（含 Hi-Res 级）"),
    MP3_AAC("mp3_aac", "MP3/AAC", "MP3、AAC 及 M4A(AAC) 有损格式")
}

/**
 * 本地音乐二级筛选 — 排序维度
 */
enum class LocalSortOption(
    val key: String,
    val label: String,
    val shortHint: String
) {
    DEFAULT("default", "默认", "按导入与文件夹扫描顺序"),
    TITLE("title", "歌名", "按歌曲名称自然顺序 A-Z"),
    ARTIST("artist", "歌手", "按歌手名称自然顺序 A-Z"),
    FILE_SIZE("file_size", "体积", "按文件体积从大到小"),
    DURATION("duration", "时长", "按曲目时长从长到短")
}

@Immutable
data class LocalMusicFolder(
    val id: String,
    val treeUri: String,
    val displayName: String,
    val relativePathLabel: String = "",
    val addedAtMs: Long = 0L,
    val lastScanAtMs: Long = 0L,
    val trackCount: Int = 0,
    val hiResCount: Int = 0,
    val losslessCount: Int = 0,
    val totalBytes: Long = 0L
) {
    @Suppress("USELESS_CAST", "USELESS_ELVIS", "SENSELESS_COMPARISON")
    fun sanitizeFromJson(): LocalMusicFolder = LocalMusicFolder(
        id = ((id as Any?) as? String) ?: "",
        treeUri = ((treeUri as Any?) as? String) ?: "",
        displayName = ((displayName as Any?) as? String) ?: "",
        relativePathLabel = ((relativePathLabel as Any?) as? String) ?: "",
        addedAtMs = addedAtMs,
        lastScanAtMs = lastScanAtMs,
        trackCount = trackCount.coerceAtLeast(0),
        hiResCount = hiResCount.coerceAtLeast(0),
        losslessCount = losslessCount.coerceAtLeast(0),
        totalBytes = totalBytes.coerceAtLeast(0L)
    )
}

@Immutable
data class LocalLyricFolder(
    val id: String,
    val treeUri: String,
    val displayName: String,
    val relativePathLabel: String = "",
    val lyricFileCount: Int = 0,
    val addedAtMs: Long = 0L
) {
    @Suppress("USELESS_CAST", "USELESS_ELVIS", "SENSELESS_COMPARISON")
    fun sanitizeFromJson(): LocalLyricFolder = LocalLyricFolder(
        id = ((id as Any?) as? String) ?: "",
        treeUri = ((treeUri as Any?) as? String) ?: "",
        displayName = ((displayName as Any?) as? String) ?: "",
        relativePathLabel = ((relativePathLabel as Any?) as? String) ?: "",
        lyricFileCount = lyricFileCount.coerceAtLeast(0),
        addedAtMs = addedAtMs
    )
}

@Immutable
data class LocalAudioTrack(
    val id: String,
    val uri: String,
    val fileName: String,
    val folderId: String,
    val folderName: String,
    val title: String,
    val artist: String,
    val artists: List<String> = emptyList(),
    val album: String = "",
    val year: String = "",
    val format: String = "MP3",
    val qualityTier: LocalAudioQualityTier = LocalAudioQualityTier.LOSSY,
    val sampleRateHz: Int = 0,
    val bitDepth: Int = 0,
    val bitrateKbps: Int = 0,
    val durationMs: Long = 0L,
    val fileSizeBytes: Long = 0L,
    val lastModifiedMs: Long = 0L,
    val addedOrder: Long = 0L,
    val coverFilePath: String = "",
    val embeddedLyric: String = "",
    val sidecarLyricUri: String = "",
    val manualLyricUri: String = ""
) {
    val isHiRes: Boolean
        get() = qualityTier == LocalAudioQualityTier.HI_RES

    val isLossless: Boolean
        get() = qualityTier == LocalAudioQualityTier.HI_RES || qualityTier == LocalAudioQualityTier.LOSSLESS

    val effectiveLyricUri: String
        get() = manualLyricUri.ifBlank { sidecarLyricUri }

    val hasLocalLyric: Boolean
        get() = manualLyricUri.isNotBlank() || sidecarLyricUri.isNotBlank() || embeddedLyric.isNotBlank()

    val coverModelUrl: String
        get() = coverFilePath.trim().takeIf { it.isNotBlank() }?.let { path ->
            if (path.startsWith("file://") || path.startsWith("content://") || path.startsWith("http")) path
            else "file://$path"
        }.orEmpty()

    val technicalSpecLabel: String
        get() {
            val parts = mutableListOf<String>()
            if (sampleRateHz > 0) parts.add(LocalMusicQueryEngine.formatSampleRate(sampleRateHz))
            if (bitDepth > 0) parts.add("${bitDepth}bit")
            if (parts.isEmpty() && bitrateKbps > 0) parts.add("${bitrateKbps}kbps")
            return parts.joinToString(" / ")
        }

    val playerQualityCapsuleLabel: String
        get() {
            val fmt = format.uppercase(Locale.ROOT).ifBlank { "LOCAL" }
            val sr = if (sampleRateHz > 0) LocalMusicQueryEngine.formatSampleRateShort(sampleRateHz) else ""
            return when (qualityTier) {
                LocalAudioQualityTier.HI_RES -> {
                    when {
                        sr.isNotBlank() && bitDepth > 0 -> "Hi-Res $sr/${bitDepth}bit"
                        sr.isNotBlank() -> "Hi-Res $sr"
                        bitDepth > 0 -> "Hi-Res ${bitDepth}bit"
                        else -> "Hi-Res $fmt"
                    }
                }
                LocalAudioQualityTier.LOSSLESS -> {
                    when {
                        bitrateKbps > 0 -> "$fmt ${bitrateKbps}k"
                        sr.isNotBlank() && bitDepth > 0 -> "$fmt $sr/${bitDepth}bit"
                        else -> "$fmt 无损"
                    }
                }
                LocalAudioQualityTier.LOSSY -> {
                    if (bitrateKbps > 0) "$fmt ${bitrateKbps}k" else fmt
                }
            }
        }

    fun toSong(): Song {
        val nativeQuality = when (qualityTier) {
            LocalAudioQualityTier.HI_RES -> AudioQuality.HI_RES
            LocalAudioQualityTier.LOSSLESS -> AudioQuality.LOSSLESS
            LocalAudioQualityTier.LOSSY -> if (bitrateKbps >= 256) AudioQuality.HIGH else AudioQuality.STANDARD
        }
        val cleanId = if (id.startsWith("local_")) id else "local_$id"
        return Song(
            id = cleanId,
            hash = cleanId,
            title = title.ifBlank { stripKnownAudioFileExtension(fileName) },
            artist = artist.ifBlank { "未知歌手" },
            album = album,
            coverUrl = coverModelUrl,
            durationMs = durationMs,
            isVip = false,
            isFreePrivilege = true,
            isLossless = isLossless,
            playUrl = uri,
            quality = nativeQuality.apiValue,
            isHiRes = isHiRes,
            availableQualities = listOf(nativeQuality),
            actualPlayQuality = nativeQuality,
            bitrateKbps = bitrateKbps,
            fileSizeByte = fileSizeBytes,
            publishDate = year,
            addTimeSec = lastModifiedMs / 1000L,
            localUri = uri,
            localFolderId = folderId,
            localFolderName = folderName,
            localFormat = format.uppercase(Locale.ROOT),
            sampleRateHz = sampleRateHz,
            bitDepth = bitDepth,
            localLyricUri = effectiveLyricUri
        )
    }

    @Suppress("USELESS_CAST", "USELESS_ELVIS", "SENSELESS_COMPARISON")
    fun sanitizeFromJson(): LocalAudioTrack {
        val rawArtists = (artists as Any?) as? Iterable<*>
        val cleanArtists = rawArtists?.filterIsInstance<String>() ?: emptyList()
        return LocalAudioTrack(
            id = ((id as Any?) as? String) ?: "",
            uri = ((uri as Any?) as? String) ?: "",
            fileName = ((fileName as Any?) as? String) ?: "",
            folderId = ((folderId as Any?) as? String) ?: "",
            folderName = ((folderName as Any?) as? String) ?: "",
            title = ((title as Any?) as? String) ?: "",
            artist = ((artist as Any?) as? String) ?: "",
            artists = cleanArtists,
            album = ((album as Any?) as? String) ?: "",
            year = ((year as Any?) as? String) ?: "",
            format = ((format as Any?) as? String) ?: "MP3",
            qualityTier = ((qualityTier as Any?) as? LocalAudioQualityTier) ?: LocalAudioQualityTier.LOSSY,
            sampleRateHz = sampleRateHz,
            bitDepth = bitDepth,
            bitrateKbps = bitrateKbps,
            durationMs = durationMs,
            fileSizeBytes = fileSizeBytes,
            lastModifiedMs = lastModifiedMs,
            addedOrder = addedOrder,
            coverFilePath = ((coverFilePath as Any?) as? String) ?: "",
            embeddedLyric = ((embeddedLyric as Any?) as? String) ?: "",
            sidecarLyricUri = ((sidecarLyricUri as Any?) as? String) ?: "",
            manualLyricUri = ((manualLyricUri as Any?) as? String) ?: ""
        )
    }
}

@Immutable
data class LocalLibrarySummary(
    val totalCount: Int = 0,
    val hiResCount: Int = 0,
    val losslessCount: Int = 0,
    val lossyCount: Int = 0,
    val totalBytes: Long = 0L,
    val folderCount: Int = 0,
    val lyricFolderCount: Int = 0
)

@Immutable
data class LocalScanProgress(
    val isScanning: Boolean = false,
    val currentFolderName: String = "",
    val scannedFiles: Int = 0,
    val importedTracks: Int = 0,
    val message: String = ""
)

@Immutable
data class LocalArtistGroup(
    val name: String,
    val normalizedKey: String,
    val tracks: List<LocalAudioTrack>,
    val coverModelUrl: String,
    val hiResCount: Int,
    val losslessCount: Int
)

@Immutable
data class LocalAlbumGroup(
    val name: String,
    val artistSummary: String,
    val normalizedKey: String,
    val tracks: List<LocalAudioTrack>,
    val coverModelUrl: String,
    val hiResCount: Int,
    val losslessCount: Int
)

/**
 * 本地曲库纯函数查询、统计、分组、筛选与排序引擎（零 Android 依赖，可完整单元测试）。
 */
object LocalMusicQueryEngine {

    /** 已知含分隔符的著名组合/乐队名，防止在多歌手拆分时被误拆 */
    private val PROTECTED_BAND_NAMES = listOf(
        "AC/DC",
        "Simon & Garfunkel",
        "Brooks & Dunn",
        "Earth, Wind & Fire",
        "Florence + The Machine",
        "Hall & Oates",
        "Daryl Hall & John Oates",
        "Above & Beyond",
        "Crosby, Stills & Nash",
        "Crosby, Stills, Nash & Young",
        "Tom Petty & The Heartbreakers",
        "Bob Marley & The Wailers",
        "Mumford & Sons",
        "Tegan and Sara",
        "Belle and Sebastian",
        "Of Monsters and Men",
        "Guns N' Roses",
        "Echo & The Bunnymen",
        "Kool & The Gang",
        "Ike & Tina Turner",
        "Nick Cave & The Bad Seeds",
        "Huey Lewis & The News",
        "Tears for Fears",
        "B.B. King",
        "S.H.E",
        "F.I.R.",
        "TFBOYS",
        "YOASOBI",
        "m-flo",
        "B'z",
        "A/B",
        "P!nk",
        "ATB",
        "R&B"
    )

    // 按首字母 a..z 分桶的保护乐队表（长度降序），彻底消灭 34 路 NFA 正则
    private val PROTECTED_BANDS_BY_FIRST_LETTER: Array<Array<String>?> = run {
        val buckets = Array<MutableList<String>?>(26) { null }
        for (band in PROTECTED_BAND_NAMES.sortedByDescending { it.length }) {
            val idx = band[0].lowercaseChar().code - 'a'.code
            if (idx in 0 until 26) {
                (buckets[idx] ?: ArrayList<String>(4).also { buckets[idx] = it }).add(band)
            }
        }
        Array(26) { i -> buckets[i]?.toTypedArray() }
    }

    private val CHINA_COLLATOR_TL: ThreadLocal<Collator> = ThreadLocal.withInitial {
        Collator.getInstance(Locale.CHINA).apply {
            strength = Collator.PRIMARY
        }
    }

    private fun chinaCollator(): Collator = CHINA_COLLATOR_TL.get()!!

    private fun hasAnyCollabHint(s: String): Boolean {
        for (i in 0 until s.length) {
            when (s[i]) {
                '、', '；', ';', '/', '&', ',', '，', '＆', '\\', '|',
                '(', ')', '[', ']', '（', '）', '【', '】', ' ', '\t', '×' -> return true
            }
        }
        return false
    }

    private fun isPunctCollabSep(ch: Char): Boolean = when (ch) {
        '、', '；', ';', '/', '&', ',', '，', '＆', '\\', '|' -> true
        else -> false
    }

    private fun isBoundaryNonLetter(s: String, idx: Int): Boolean {
        if (idx < 0 || idx >= s.length) return true
        return !Character.isLetter(s[idx])
    }

    private fun matchProtectedBandAt(s: String, pos: Int, end: Int): String? {
        if (pos >= end) return null
        val c0 = s[pos]
        val idx = when (c0) {
            in 'A'..'Z' -> c0.code - 'A'.code
            in 'a'..'z' -> c0.code - 'a'.code
            else -> return null
        }
        val candidates = PROTECTED_BANDS_BY_FIRST_LETTER[idx] ?: return null
        if (!isBoundaryNonLetter(s, pos - 1)) return null
        val avail = end - pos
        for (k in candidates.indices) {
            val band = candidates[k]
            val bLen = band.length
            if (bLen <= avail && s.regionMatches(pos, band, 0, bLen, ignoreCase = true)) {
                if (isBoundaryNonLetter(s, pos + bLen)) {
                    return band
                }
            }
        }
        return null
    }

    private fun matchCollabWordAfterSpace(s: String, pos: Int, end: Int): Int {
        if (pos >= end) return -1
        val c0 = s[pos].lowercaseChar()
        var wordEnd = -1
        when (c0) {
            'f' -> {
                if (pos + 9 <= end && s.regionMatches(pos, "featuring", 0, 9, ignoreCase = true)) {
                    wordEnd = pos + 9
                } else if (pos + 4 <= end && s.regionMatches(pos, "feat", 0, 4, ignoreCase = true)) {
                    wordEnd = if (pos + 4 < end && s[pos + 4] == '.') pos + 5 else pos + 4
                } else if (pos + 2 <= end && (s[pos + 1] == 't' || s[pos + 1] == 'T')) {
                    wordEnd = if (pos + 2 < end && s[pos + 2] == '.') pos + 3 else pos + 2
                }
            }
            'w' -> {
                if (pos + 4 <= end && s.regionMatches(pos, "with", 0, 4, ignoreCase = true)) {
                    wordEnd = pos + 4
                }
            }
            'v' -> {
                if (pos + 2 <= end && (s[pos + 1] == 's' || s[pos + 1] == 'S')) {
                    wordEnd = if (pos + 2 < end && s[pos + 2] == '.') pos + 3 else pos + 2
                }
            }
            'x', '×' -> {
                wordEnd = pos + 1
            }
        }
        if (wordEnd < 0 || wordEnd >= end) return -1
        if (!s[wordEnd].isWhitespace()) return -1
        while (wordEnd < end && s[wordEnd].isWhitespace()) wordEnd++
        return wordEnd
    }

    private fun matchParenFeatAt(s: String, openPos: Int, end: Int): IntArray? {
        val openCh = s[openPos]
        if (openCh != '(' && openCh != '[' && openCh != '（' && openCh != '【') return null
        var p = openPos + 1
        while (p < end && s[p].isWhitespace()) p++
        var wordEnd = -1
        if (p + 9 <= end && s.regionMatches(p, "featuring", 0, 9, ignoreCase = true)) {
            wordEnd = p + 9
        } else if (p + 4 <= end && s.regionMatches(p, "feat", 0, 4, ignoreCase = true)) {
            wordEnd = if (p + 4 < end && s[p + 4] == '.') p + 5 else p + 4
        } else if (p + 2 <= end && (s[p] == 'f' || s[p] == 'F') && (s[p + 1] == 't' || s[p + 1] == 'T')) {
            wordEnd = if (p + 2 < end && s[p + 2] == '.') p + 3 else p + 2
        }
        if (wordEnd < 0 || wordEnd >= end || !s[wordEnd].isWhitespace()) return null
        while (wordEnd < end && s[wordEnd].isWhitespace()) wordEnd++
        var closePos = wordEnd
        while (closePos < end) {
            val ch = s[closePos]
            if (ch == ')' || ch == ']' || ch == '）' || ch == '】') {
                return if (closePos > wordEnd) intArrayOf(wordEnd, closePos, closePos + 1) else null
            }
            closePos++
        }
        return null
    }

    private fun collapseWhitespaceLower(raw: String): String {
        val len = raw.length
        var start = 0
        while (start < len && raw[start].isWhitespace()) start++
        var end = len
        while (end > start && raw[end - 1].isWhitespace()) end--
        if (start >= end) return ""

        // 快速路径：无连续空白且无需转换空白字符时直接 lowercase
        var needRebuild = false
        var prevWs = false
        for (i in start until end) {
            val ch = raw[i]
            if (ch.isWhitespace()) {
                if (prevWs || ch != ' ') {
                    needRebuild = true
                    break
                }
                prevWs = true
            } else {
                prevWs = false
            }
        }
        if (!needRebuild) {
            val slice = if (start == 0 && end == len) raw else raw.substring(start, end)
            return slice.lowercase(Locale.ROOT)
        }
        val sb = StringBuilder(end - start)
        prevWs = false
        for (i in start until end) {
            val ch = raw[i]
            if (ch.isWhitespace()) {
                if (!prevWs) {
                    sb.append(' ')
                    prevWs = true
                }
            } else {
                sb.append(ch.lowercaseChar())
                prevWs = false
            }
        }
        return sb.toString()
    }

    private fun trimArtistEdgeChars(raw: String, start: Int, end: Int): String {
        var s = start
        var e = end
        while (s < e) {
            val ch = raw[s]
            if (ch == ' ' || ch == '-' || ch == '_' || ch == '·' || ch == '(' || ch == ')' || ch == '（' || ch == '）' || ch == '\t') s++ else break
        }
        while (e > s) {
            val ch = raw[e - 1]
            if (ch == ' ' || ch == '-' || ch == '_' || ch == '·' || ch == '(' || ch == ')' || ch == '（' || ch == '）' || ch == '\t') e-- else break
        }
        if (s >= e) return ""
        return if (s == 0 && e == raw.length) raw else raw.substring(s, e)
    }

    /**
     * 零正则单遍多歌手合唱拆分引擎：
     * - 26 桶首字母受保护乐队名保护（如 AC/DC、Earth, Wind & Fire 等），绝不误拆；
     * - 支持 `、`、`/`、`&`、`,`、`，`、`;`、`feat.`、`ft.`、`with`、`vs.`、`×`、`(feat. ...)` 等全部合唱写法；
     * - 零正则、零中间字符串替换，按忽略大小写去重。
     */
    fun splitArtistNames(rawArtist: String): List<String> {
        val trimmed = rawArtist.trim()
        if (trimmed.isBlank()) return listOf("未知歌手")

        // 零正则快路径：单一歌手且不含任何分隔符或括号时直接返回
        if (!hasAnyCollabHint(trimmed)) {
            val cleaned = trimArtistEdgeChars(trimmed, 0, trimmed.length)
            return if (cleaned.isNotEmpty()) listOf(cleaned) else listOf(trimmed)
        }

        // 整串恰好是受保护乐队名时 O(1) 直接返回规范名
        val exactBand = matchProtectedBandAt(trimmed, 0, trimmed.length)
        if (exactBand != null && exactBand.length == trimmed.length) {
            return listOf(exactBand)
        }

        val result = ArrayList<String>(4)
        var firstKey: String? = null
        var seenKeys: HashSet<String>? = null

        fun addCleaned(name: String) {
            if (name.isEmpty()) return
            val key = normalizeArtistKey(name)
            if (key.isEmpty()) return
            if (firstKey == null) {
                firstKey = key
                result.add(name)
            } else if (seenKeys == null) {
                if (key != firstKey) {
                    seenKeys = HashSet<String>(6).apply {
                        add(firstKey!!)
                        add(key)
                    }
                    result.add(name)
                }
            } else if (seenKeys!!.add(key)) {
                result.add(name)
            }
        }

        fun scanRange(src: String, start: Int, end: Int) {
            var segStart = start
            var i = start

            fun flushSegment(segEnd: Int) {
                if (segEnd <= segStart) return
                val cleaned = trimArtistEdgeChars(src, segStart, segEnd)
                if (cleaned.isNotEmpty()) addCleaned(cleaned)
            }

            while (i < end) {
                if (i == segStart) {
                    while (i < end && src[i].isWhitespace()) i++
                    segStart = i
                    if (i >= end) break
                    val band = matchProtectedBandAt(src, i, end)
                    if (band != null) {
                        val afterBand = i + band.length
                        var nextNonWs = afterBand
                        while (nextNonWs < end && src[nextNonWs].isWhitespace()) nextNonWs++
                        if (nextNonWs >= end || isPunctCollabSep(src[nextNonWs]) ||
                            (nextNonWs > afterBand && matchCollabWordAfterSpace(src, nextNonWs, end) >= 0) ||
                            matchParenFeatAt(src, nextNonWs, end) != null
                        ) {
                            addCleaned(band)
                            i = nextNonWs
                            if (i < end && isPunctCollabSep(src[i])) {
                                while (i < end && isPunctCollabSep(src[i])) i++
                            } else if (i < end && nextNonWs > afterBand) {
                                val afterWord = matchCollabWordAfterSpace(src, i, end)
                                if (afterWord >= 0) i = afterWord
                            }
                            segStart = i
                            continue
                        }
                        i = afterBand
                        continue
                    }
                }

                val ch = src[i]
                if (isPunctCollabSep(ch)) {
                    flushSegment(i)
                    while (i < end && isPunctCollabSep(src[i])) i++
                    segStart = i
                    continue
                }

                if (ch == '(' || ch == '[' || ch == '（' || ch == '【') {
                    val paren = matchParenFeatAt(src, i, end)
                    if (paren != null) {
                        flushSegment(i)
                        scanRange(src, paren[0], paren[1])
                        i = paren[2]
                        segStart = i
                        continue
                    }
                }

                if (ch.isWhitespace()) {
                    var next = i + 1
                    while (next < end && src[next].isWhitespace()) next++
                    if (next < end) {
                        val afterWord = matchCollabWordAfterSpace(src, next, end)
                        if (afterWord >= 0) {
                            flushSegment(i)
                            i = afterWord
                            segStart = i
                            continue
                        }
                    }
                    i = next
                    continue
                }
                i++
            }
            flushSegment(end)
        }

        scanRange(trimmed, 0, trimmed.length)
        return if (result.isEmpty()) listOf(trimmed) else result
    }

    fun normalizeArtistKey(name: String): String = collapseWhitespaceLower(name)

    fun normalizeAlbumKey(name: String): String {
        val clean = name.trim()
        return if (clean.isEmpty()) "未知专辑" else collapseWhitespaceLower(clean)
    }

    /**
     * 二级音质筛选判定（遵循主流播放器筛选并集口径）：
     * - `FLAC_WAV` 命中全部 FLAC/WAV（含 Hi-Res 级 FLAC/WAV）
     * - `HI_RES` 仅命中 Hi-Res
     * - `MP3_AAC` 命中 MP3、AAC、M4A(AAC)
     */
    fun matchesQualityFilter(track: LocalAudioTrack, filter: LocalQualityFilter): Boolean {
        return when (filter) {
            LocalQualityFilter.ALL -> true
            LocalQualityFilter.HI_RES -> track.qualityTier == LocalAudioQualityTier.HI_RES
            LocalQualityFilter.FLAC_WAV ->
                track.format.equals("FLAC", ignoreCase = true) || track.format.equals("WAV", ignoreCase = true)
            LocalQualityFilter.MP3_AAC ->
                track.format.equals("MP3", ignoreCase = true) ||
                    track.format.equals("AAC", ignoreCase = true) ||
                    (track.format.equals("M4A", ignoreCase = true) && track.qualityTier == LocalAudioQualityTier.LOSSY)
        }
    }

    fun countByQualityFilter(tracks: List<LocalAudioTrack>, filter: LocalQualityFilter): Int {
        return tracks.count { matchesQualityFilter(it, filter) }
    }

    fun sortTracks(tracks: List<LocalAudioTrack>, sortOption: LocalSortOption): List<LocalAudioTrack> {
        val n = tracks.size
        if (n <= 1) return tracks
        return when (sortOption) {
            LocalSortOption.DEFAULT -> tracks.sortedBy { it.addedOrder }
            LocalSortOption.TITLE -> {
                val collator = chinaCollator()
                val keys = Array(n) { collator.getCollationKey(tracks[it].title) }
                val order = Array(n) { it }
                order.sortWith { ia, ib ->
                    val cmp = keys[ia].compareTo(keys[ib])
                    if (cmp != 0) cmp else tracks[ia].addedOrder.compareTo(tracks[ib].addedOrder)
                }
                List(n) { tracks[order[it]] }
            }
            LocalSortOption.ARTIST -> {
                val collator = chinaCollator()
                val artistKeys = Array(n) { i ->
                    val t = tracks[i]
                    val primary = t.artists.firstOrNull().orEmpty().ifBlank { t.artist }
                    collator.getCollationKey(primary)
                }
                val titleKeys = Array(n) { collator.getCollationKey(tracks[it].title) }
                val order = Array(n) { it }
                order.sortWith { ia, ib ->
                    val cmp = artistKeys[ia].compareTo(artistKeys[ib])
                    if (cmp != 0) cmp else titleKeys[ia].compareTo(titleKeys[ib])
                }
                List(n) { tracks[order[it]] }
            }
            LocalSortOption.FILE_SIZE -> {
                val collator = chinaCollator()
                val titleKeys = arrayOfNulls<java.text.CollationKey>(n)
                val order = Array(n) { it }
                order.sortWith { ia, ib ->
                    val cmp = tracks[ib].fileSizeBytes.compareTo(tracks[ia].fileSizeBytes)
                    if (cmp != 0) cmp else {
                        val ka = titleKeys[ia] ?: collator.getCollationKey(tracks[ia].title).also { titleKeys[ia] = it }
                        val kb = titleKeys[ib] ?: collator.getCollationKey(tracks[ib].title).also { titleKeys[ib] = it }
                        ka.compareTo(kb)
                    }
                }
                List(n) { tracks[order[it]] }
            }
            LocalSortOption.DURATION -> {
                val collator = chinaCollator()
                val titleKeys = arrayOfNulls<java.text.CollationKey>(n)
                val order = Array(n) { it }
                order.sortWith { ia, ib ->
                    val cmp = tracks[ib].durationMs.compareTo(tracks[ia].durationMs)
                    if (cmp != 0) cmp else {
                        val ka = titleKeys[ia] ?: collator.getCollationKey(tracks[ia].title).also { titleKeys[ia] = it }
                        val kb = titleKeys[ib] ?: collator.getCollationKey(tracks[ib].title).also { titleKeys[ib] = it }
                        ka.compareTo(kb)
                    }
                }
                List(n) { tracks[order[it]] }
            }
        }
    }

    fun filterAndSortTracks(
        tracks: List<LocalAudioTrack>,
        folderId: String? = null,
        qualityFilter: LocalQualityFilter = LocalQualityFilter.ALL,
        sortOption: LocalSortOption = LocalSortOption.DEFAULT,
        searchQuery: String = ""
    ): List<LocalAudioTrack> {
        val hasFolder = !folderId.isNullOrBlank()
        val hasQuality = qualityFilter != LocalQualityFilter.ALL
        val q = searchQuery.trim()
        val hasSearch = q.isNotEmpty()
        val filtered = if (!hasFolder && !hasQuality && !hasSearch) {
            tracks
        } else {
            tracks.filter { track ->
                val folderMatch = !hasFolder || track.folderId == folderId
                val qualityMatch = !hasQuality || matchesQualityFilter(track, qualityFilter)
                val searchMatch = !hasSearch ||
                    track.title.contains(q, ignoreCase = true) ||
                    track.artist.contains(q, ignoreCase = true) ||
                    track.artists.any { it.contains(q, ignoreCase = true) } ||
                    track.album.contains(q, ignoreCase = true) ||
                    track.fileName.contains(q, ignoreCase = true) ||
                    track.folderName.contains(q, ignoreCase = true)
                folderMatch && qualityMatch && searchMatch
            }
        }
        return sortTracks(filtered, sortOption)
    }

    /**
     * 按歌手聚合（同一歌手合并为一项；多歌手合唱自动拆分归入每一位歌手）。
     */
    fun groupByArtists(
        tracks: List<LocalAudioTrack>,
        qualityFilter: LocalQualityFilter = LocalQualityFilter.ALL,
        sortOption: LocalSortOption = LocalSortOption.DEFAULT,
        searchQuery: String = ""
    ): List<LocalArtistGroup> {
        val filteredTracks = filterAndSortTracks(
            tracks = tracks,
            folderId = null,
            qualityFilter = qualityFilter,
            sortOption = sortOption,
            searchQuery = ""
        )
        if (filteredTracks.isEmpty()) return emptyList()

        class ArtistBucketAcc(val key: String) {
            val list = ArrayList<LocalAudioTrack>()
            val displayFreq = HashMap<String, Int>(2)
            var cover = ""
            var hiResCount = 0
            var losslessCount = 0
            var totalBytes = 0L
            var totalDurationMs = 0L
        }

        val buckets = LinkedHashMap<String, ArtistBucketAcc>(minOf(filteredTracks.size, 256))
        val addedInTrack = HashSet<String>(4)

        for (track in filteredTracks) {
            val resolvedArtists = track.artists.ifEmpty { splitArtistNames(track.artist) }
            addedInTrack.clear()
            for (artistName in resolvedArtists) {
                val key = normalizeArtistKey(artistName)
                if (key.isEmpty() || !addedInTrack.add(key)) continue
                val acc = buckets.getOrPut(key) { ArtistBucketAcc(key) }
                acc.list.add(track)
                acc.displayFreq[artistName] = (acc.displayFreq[artistName] ?: 0) + 1
                if (acc.cover.isEmpty()) {
                    val c = track.coverModelUrl
                    if (c.isNotEmpty()) acc.cover = c
                }
                when (track.qualityTier) {
                    LocalAudioQualityTier.HI_RES -> acc.hiResCount++
                    LocalAudioQualityTier.LOSSLESS -> acc.losslessCount++
                    LocalAudioQualityTier.LOSSY -> Unit
                }
                acc.totalBytes += track.fileSizeBytes
                acc.totalDurationMs += track.durationMs
            }
        }

        val q = searchQuery.trim()
        val hasQuery = q.isNotEmpty()
        val collator = chinaCollator()

        class GroupSortEntry(
            val group: LocalArtistGroup,
            val totalBytes: Long,
            val totalDurationMs: Long,
            var nameKey: java.text.CollationKey? = null
        )

        val entries = ArrayList<GroupSortEntry>(buckets.size)
        for (acc in buckets.values) {
            var bestName = acc.list[0].artist
            var bestCount = -1
            for ((name, cnt) in acc.displayFreq) {
                if (cnt > bestCount) {
                    bestCount = cnt
                    bestName = name
                }
            }
            if (hasQuery &&
                !bestName.contains(q, ignoreCase = true) &&
                acc.list.none { it.title.contains(q, ignoreCase = true) }
            ) {
                continue
            }
            entries.add(
                GroupSortEntry(
                    group = LocalArtistGroup(
                        name = bestName,
                        normalizedKey = acc.key,
                        tracks = acc.list,
                        coverModelUrl = acc.cover,
                        hiResCount = acc.hiResCount,
                        losslessCount = acc.losslessCount
                    ),
                    totalBytes = acc.totalBytes,
                    totalDurationMs = acc.totalDurationMs
                )
            )
        }

        if (entries.size > 1) {
            when (sortOption) {
                LocalSortOption.ARTIST, LocalSortOption.TITLE -> {
                    for (e in entries) e.nameKey = collator.getCollationKey(e.group.name)
                    entries.sortWith { a, b -> a.nameKey!!.compareTo(b.nameKey!!) }
                }
                LocalSortOption.FILE_SIZE -> {
                    entries.sortWith { a, b -> b.totalBytes.compareTo(a.totalBytes) }
                }
                LocalSortOption.DURATION -> {
                    entries.sortWith { a, b -> b.totalDurationMs.compareTo(a.totalDurationMs) }
                }
                LocalSortOption.DEFAULT -> {
                    entries.sortWith { a, b ->
                        val cntCmp = b.group.tracks.size.compareTo(a.group.tracks.size)
                        if (cntCmp != 0) cntCmp else {
                            val ka = a.nameKey ?: collator.getCollationKey(a.group.name).also { a.nameKey = it }
                            val kb = b.nameKey ?: collator.getCollationKey(b.group.name).also { b.nameKey = it }
                            ka.compareTo(kb)
                        }
                    }
                }
            }
        }
        return entries.map { it.group }
    }

    /**
     * 按专辑聚合（同一专辑合并为一项，空专辑归入「未知专辑」）。
     */
    fun groupByAlbums(
        tracks: List<LocalAudioTrack>,
        qualityFilter: LocalQualityFilter = LocalQualityFilter.ALL,
        sortOption: LocalSortOption = LocalSortOption.DEFAULT,
        searchQuery: String = ""
    ): List<LocalAlbumGroup> {
        val filteredTracks = filterAndSortTracks(
            tracks = tracks,
            folderId = null,
            qualityFilter = qualityFilter,
            sortOption = sortOption,
            searchQuery = ""
        )
        if (filteredTracks.isEmpty()) return emptyList()

        class AlbumBucketAcc(val key: String, val displayName: String) {
            val list = ArrayList<LocalAudioTrack>()
            val distinctArtists = LinkedHashSet<String>(4)
            var cover = ""
            var hiResCount = 0
            var losslessCount = 0
            var totalBytes = 0L
            var totalDurationMs = 0L
        }

        val buckets = LinkedHashMap<String, AlbumBucketAcc>(minOf(filteredTracks.size, 256))
        for (track in filteredTracks) {
            val albumName = track.album.trim().ifBlank { "未知专辑" }
            val key = normalizeAlbumKey(albumName)
            val acc = buckets.getOrPut(key) { AlbumBucketAcc(key, albumName) }
            acc.list.add(track)
            val resolvedArtists = track.artists.ifEmpty { splitArtistNames(track.artist) }
            for (a in resolvedArtists) acc.distinctArtists.add(a)
            if (acc.cover.isEmpty()) {
                val c = track.coverModelUrl
                if (c.isNotEmpty()) acc.cover = c
            }
            when (track.qualityTier) {
                LocalAudioQualityTier.HI_RES -> acc.hiResCount++
                LocalAudioQualityTier.LOSSLESS -> acc.losslessCount++
                LocalAudioQualityTier.LOSSY -> Unit
            }
            acc.totalBytes += track.fileSizeBytes
            acc.totalDurationMs += track.durationMs
        }

        val q = searchQuery.trim()
        val hasQuery = q.isNotEmpty()
        val collator = chinaCollator()

        class AlbumSortEntry(
            val group: LocalAlbumGroup,
            val isUnknown: Boolean,
            val totalBytes: Long,
            val totalDurationMs: Long,
            var primaryKey: java.text.CollationKey? = null
        )

        val entries = ArrayList<AlbumSortEntry>(buckets.size)
        for (acc in buckets.values) {
            val artistSummary = when (acc.distinctArtists.size) {
                0 -> "未知歌手"
                1 -> acc.distinctArtists.first()
                2 -> {
                    val it = acc.distinctArtists.iterator()
                    "${it.next()} / ${it.next()}"
                }
                else -> {
                    val it = acc.distinctArtists.iterator()
                    "${it.next()} / ${it.next()} 等 ${acc.distinctArtists.size} 位歌手"
                }
            }
            if (hasQuery &&
                !acc.displayName.contains(q, ignoreCase = true) &&
                !artistSummary.contains(q, ignoreCase = true) &&
                acc.list.none { it.title.contains(q, ignoreCase = true) }
            ) {
                continue
            }
            entries.add(
                AlbumSortEntry(
                    group = LocalAlbumGroup(
                        name = acc.displayName,
                        artistSummary = artistSummary,
                        normalizedKey = acc.key,
                        tracks = acc.list,
                        coverModelUrl = acc.cover,
                        hiResCount = acc.hiResCount,
                        losslessCount = acc.losslessCount
                    ),
                    isUnknown = acc.displayName == "未知专辑",
                    totalBytes = acc.totalBytes,
                    totalDurationMs = acc.totalDurationMs
                )
            )
        }

        if (entries.size > 1) {
            when (sortOption) {
                LocalSortOption.TITLE -> {
                    for (e in entries) e.primaryKey = collator.getCollationKey(e.group.name)
                    entries.sortWith { a, b ->
                        if (a.isUnknown != b.isUnknown) return@sortWith if (a.isUnknown) 1 else -1
                        a.primaryKey!!.compareTo(b.primaryKey!!)
                    }
                }
                LocalSortOption.ARTIST -> {
                    for (e in entries) e.primaryKey = collator.getCollationKey(e.group.artistSummary)
                    entries.sortWith { a, b ->
                        if (a.isUnknown != b.isUnknown) return@sortWith if (a.isUnknown) 1 else -1
                        a.primaryKey!!.compareTo(b.primaryKey!!)
                    }
                }
                LocalSortOption.FILE_SIZE -> {
                    entries.sortWith { a, b ->
                        if (a.isUnknown != b.isUnknown) return@sortWith if (a.isUnknown) 1 else -1
                        b.totalBytes.compareTo(a.totalBytes)
                    }
                }
                LocalSortOption.DURATION -> {
                    entries.sortWith { a, b ->
                        if (a.isUnknown != b.isUnknown) return@sortWith if (a.isUnknown) 1 else -1
                        b.totalDurationMs.compareTo(a.totalDurationMs)
                    }
                }
                LocalSortOption.DEFAULT -> {
                    entries.sortWith { a, b ->
                        if (a.isUnknown != b.isUnknown) return@sortWith if (a.isUnknown) 1 else -1
                        val cntCmp = b.group.tracks.size.compareTo(a.group.tracks.size)
                        if (cntCmp != 0) cntCmp else {
                            val ka = a.primaryKey ?: collator.getCollationKey(a.group.name).also { a.primaryKey = it }
                            val kb = b.primaryKey ?: collator.getCollationKey(b.group.name).also { b.primaryKey = it }
                            ka.compareTo(kb)
                        }
                    }
                }
            }
        }
        return entries.map { it.group }
    }

    /**
     * 汇总本地曲库统计（Hi-Res 与 无损 严格互斥，避免重复计数）。
     */
    fun summarize(
        tracks: List<LocalAudioTrack>,
        folders: List<LocalMusicFolder>,
        lyricFolders: List<LocalLyricFolder>
    ): LocalLibrarySummary {
        var hiRes = 0
        var lossless = 0
        var lossy = 0
        var bytes = 0L
        for (t in tracks) {
            bytes += t.fileSizeBytes.coerceAtLeast(0L)
            when (t.qualityTier) {
                LocalAudioQualityTier.HI_RES -> hiRes++
                LocalAudioQualityTier.LOSSLESS -> lossless++
                LocalAudioQualityTier.LOSSY -> lossy++
            }
        }
        return LocalLibrarySummary(
            totalCount = tracks.size,
            hiResCount = hiRes,
            losslessCount = lossless,
            lossyCount = lossy,
            totalBytes = bytes,
            folderCount = folders.size,
            lyricFolderCount = lyricFolders.size
        )
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 MB"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
            else -> String.format(Locale.US, "%.0f KB", (bytes / kb).coerceAtLeast(1.0))
        }
    }

    fun formatSampleRate(sampleRateHz: Int): String {
        if (sampleRateHz <= 0) return ""
        val khz = sampleRateHz / 1000.0
        return if (sampleRateHz % 1000 == 0) {
            "${sampleRateHz / 1000}kHz"
        } else {
            String.format(Locale.US, "%.1fkHz", khz)
        }
    }

    fun formatSampleRateShort(sampleRateHz: Int): String {
        if (sampleRateHz <= 0) return ""
        val khz = sampleRateHz / 1000.0
        return if (sampleRateHz % 1000 == 0) {
            "${sampleRateHz / 1000}k"
        } else {
            String.format(Locale.US, "%.1fk", khz)
        }
    }
}
