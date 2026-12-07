package com.concept.music.data.recommendation

import com.concept.music.data.kugou.LocalBlacklistFilter
import com.concept.music.data.kugou.MusicApiRepository
import com.concept.music.data.kugou.fetchYouthSingleCardRecommend
import com.concept.music.data.kugou.fetchYouthTagCardRecommend
import com.concept.music.data.kugou.isAccompanimentSong
import com.concept.music.data.kugou.isCoverOrRemixSong
import com.concept.music.data.kugou.isLiveVersionSong
import com.concept.music.data.kugou.suspendRunCatching
import com.concept.music.data.model.Song
import com.concept.music.data.model.stripKnownAudioFileExtension
import com.concept.music.data.repository.LocalListenStatsRepository
import com.concept.music.data.repository.SongIdentityIndex
import com.concept.music.data.repository.isSameMusicTrack
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.EnumSet
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * 端云混合「猜你喜欢」核心推荐引擎（并附带每日推荐离线/兼容硬屏蔽过滤工具）：
 * 1. 模式感知多路云端召回（官方私人 FM + 续播上下文锚点 + 协同过滤 + 概念版 AI/单卡/曲风盲盒 + 画像驱动风格推荐 + 本地久违熟歌池 + 常听歌手遗珠）；
 * 2. 通道内局部排名归一化、多路共识加权与同曲异版去重，并批量补全真实语种/形态/流派（优先命中磁盘缓存 SongTagMetadataCache）；
 * 3. 统一硬约束与可播性过滤（song_lang == 0 + 云端/本地黑名单 + 无版权/不可播拦截 + 72h 展示冷却 / 7d 近期播放 / 30d 秒切冷却）；
 * 4. 综合精排打分（通道局部先验 + 多路共识加权 + 时间衰减长期亲和 + 语种/内容软权重 + 4 时段 ±10% 微调 - 秒切惩罚）；
 * 5. 三模式精准分桶 + 尝鲜受控破圈探针（10%~15%，上限 2 首，随连续拒绝 0.45^streak 收敛）+ 轻量歌手/封面/曲风/来源 MMR 多样性交错重排。
 */
class PersonalRecommendationEngine {

    private val batchCursor = AtomicInteger(0)

    private val discoveryStyleTagGroups = listOf(
        "9",   // 独立 / Indie
        "14",  // 爵士 / Jazz
        "12",  // 民谣 / Folk
        "11",  // R&B / Soul
        "15",  // 电子 / Electronic
        "13",  // 摇滚 / Post-Rock
        "26",  // 纯音乐 / 氛围器乐
        "19"   // 复古 / City Pop / 世界音乐
    )

    internal enum class CandidateSource(val priorWeight: Double) {
        PERSONAL_FM(1.00),
        AI_CF_SEED(0.95),
        YOUTH_PERSONAL(0.92),
        CONCEPT_AI(0.88),
        SINGLE_CARD(0.84),
        YOUTH_DISCOVERY(0.90),
        YOUTH_TAG_BLIND_BOX(0.92),
        STYLE_REC(0.82),
        ARTIST_DEEP_CUT(0.86),
        FAMILIAR_REDISCOVERY(0.96)
    }

    internal data class RecallCandidate(
        val song: Song,
        val source: CandidateSource,
        val sourceRankRatio: Double = 1.0,
        val channelHitCount: Int = 1,
        val trackDedupeKey: String = "",
        val artistsLower: List<String>? = null
    )

    internal data class ScoredCandidate(
        val song: Song,
        val songKey: String,
        val meta: SongTagMeta,
        val source: CandidateSource,
        val score: Double,
        val isFamiliarRediscovery: Boolean,
        val isReducedLanguageProbe: Boolean,
        val isHabitualArtist: Boolean,
        val artistsLower: List<String> = emptyList(),
        val trackDedupeKey: String = ""
    )

    companion object {
        private const val CONSENSUS_WEIGHT_STEP = 0.18
        private const val CONSENSUS_MAX_EXTRA_HITS = 3

        private val PRECISION_SOURCES: Set<CandidateSource> = EnumSet.of(
            CandidateSource.AI_CF_SEED,
            CandidateSource.PERSONAL_FM,
            CandidateSource.YOUTH_PERSONAL,
            CandidateSource.ARTIST_DEEP_CUT
        )

        private val ASCII_VERSION_DASH_KEYWORDS = arrayOf(
            "live", "remix", "remaster", "remastered", "version", "ver",
            "edit", "acoustic", "instrumental", "karaoke", "dj", "cover",
            "ost", "radio", "demo", "unplugged", "mono", "stereo", "mix"
        )

        private val CJK_VERSION_DASH_KEYWORDS = arrayOf(
            "伴奏", "现场", "重制", "精选", "纯音乐", "翻唱", "合唱",
            "原声", "主题曲", "插曲", "片尾曲", "片头曲", "版"
        )

        /**
         * 通道内局部相对排名归一化：避免后合并通道受前序通道总长度压制。
         */
        internal fun computeSourceRankRatio(localIdx: Int, channelSize: Int): Double =
            (1.0 - (localIdx.toDouble() / (channelSize.coerceAtLeast(1) * 1.4))).coerceIn(0.30, 1.0)

        /**
         * 判定候选曲目是否明显无版权或不可播（本地音频不受在线 hash 约束）。
         */
        internal fun isUnplayableCandidate(song: Song): Boolean {
            if (song.copyrightUnavailable) return true
            if (song.isLocalSong) return false
            val hasAnyHash = song.hash.isNotBlank() ||
                song.hash128.isNotBlank() ||
                song.mp3Hash128.isNotBlank() ||
                song.hash320.isNotBlank() ||
                song.hashFlac.isNotBlank() ||
                song.hashHiRes.isNotBlank()
            return !hasAnyHash && song.playUrl.isBlank()
        }

        private fun isAsciiWordChar(c: Char): Boolean =
            c in 'a'..'z' || c in '0'..'9' || c == '_'

        private fun containsAsciiWordLower(s: String, wordLower: String): Boolean {
            val wLen = wordLower.length
            val sLen = s.length
            if (sLen < wLen) return false
            var idx = s.indexOf(wordLower)
            while (idx >= 0) {
                val leftOk = idx == 0 || !isAsciiWordChar(s[idx - 1])
                val rightOk = idx + wLen == sLen || !isAsciiWordChar(s[idx + wLen])
                if (leftOk && rightOk) return true
                idx = s.indexOf(wordLower, idx + 1)
            }
            return false
        }

        private fun looksLikeVersionSuffix(suffixLower: String): Boolean {
            for (kw in CJK_VERSION_DASH_KEYWORDS) {
                if (suffixLower.contains(kw)) return true
            }
            for (kw in ASCII_VERSION_DASH_KEYWORDS) {
                if (containsAsciiWordLower(suffixLower, kw)) return true
            }
            return false
        }

        private fun stripBracketSegmentsAndCollapse(input: String, dropBrackets: Boolean): String {
            val len = input.length
            val sb = StringBuilder(len)
            var i = 0
            var prevSpace = true
            while (i < len) {
                val c = input[i]
                if (dropBrackets && (c == '(' || c == '（' || c == '[' || c == '【')) {
                    var closeIdx = -1
                    var depth = 1
                    var j = i + 1
                    while (j < len) {
                        val cj = input[j]
                        if (cj == '(' || cj == '（' || cj == '[' || cj == '【') {
                            depth++
                        } else if (cj == ')' || cj == '）' || cj == ']' || cj == '】') {
                            depth--
                            if (depth == 0) {
                                closeIdx = j
                                break
                            }
                        }
                        j++
                    }
                    if (closeIdx >= 0) {
                        i = closeIdx + 1
                        continue
                    }
                }
                if (c == '《' || c == '》') {
                    i++
                    continue
                }
                if (c <= ' ' || c == '\u3000') {
                    if (!prevSpace) {
                        sb.append(' ')
                        prevSpace = true
                    }
                } else {
                    val lower = if (c in 'A'..'Z') (c.code + 32).toChar() else c.lowercaseChar()
                    sb.append(lower)
                    prevSpace = false
                }
                i++
            }
            if (sb.isNotEmpty() && sb[sb.length - 1] == ' ') {
                sb.setLength(sb.length - 1)
            }
            return sb.toString()
        }

        private fun trimVersionDashSuffix(normalizedLower: String): String {
            val sepIdx = maxOf(normalizedLower.lastIndexOf(" - "), normalizedLower.lastIndexOf(" — "))
            if (sepIdx <= 0) return normalizedLower
            val suffix = normalizedLower.substring(sepIdx + 3).trim()
            if (suffix.isEmpty()) return normalizedLower
            if (looksLikeVersionSuffix(suffix)) {
                val head = normalizedLower.substring(0, sepIdx).trim()
                if (head.isNotEmpty()) return head
            }
            return normalizedLower
        }

        /**
         * 规范化曲目标题用于同曲异版去重（剥除括号版本注记与尾部版本修饰，保留核心歌名与数字编号）。
         */
        internal fun normalizeTrackTitleForDedupe(rawTitle: String): String {
            val len = rawTitle.length
            if (len == 0) return ""
            var simple = true
            if (rawTitle[0] <= ' ' || rawTitle[len - 1] <= ' ') {
                simple = false
            } else {
                var prevSpace = false
                for (i in 0 until len) {
                    val c = rawTitle[i]
                    if (c == '(' || c == '（' || c == '[' || c == '【' || c == '《' || c == '》' ||
                        c == '-' || c == '—' || c == '.' || c in 'A'..'Z' ||
                        c == '\t' || c == '\n' || c == '\r' || c == '\u3000'
                    ) {
                        simple = false
                        break
                    }
                    if (c == ' ') {
                        if (prevSpace) {
                            simple = false
                            break
                        }
                        prevSpace = true
                    } else {
                        prevSpace = false
                    }
                }
            }
            if (simple) return rawTitle

            val baseInput = if (rawTitle.indexOf('.') >= 0) stripKnownAudioFileExtension(rawTitle) else rawTitle
            val stripped = stripBracketSegmentsAndCollapse(baseInput, dropBrackets = true)
            val candidate = if (stripped.isNotEmpty()) {
                stripped
            } else {
                stripBracketSegmentsAndCollapse(baseInput, dropBrackets = false)
            }
            return trimVersionDashSuffix(candidate)
        }

        /**
         * 规范化「标题 + 主歌手」去重键（对齐 SongIdentityIndex / isSameMusicTrack 思路，准确拦截精选集/多哈希重复收录版）。
         */
        internal fun normalizeTrackDedupeKey(song: Song, artistsLower: List<String>? = null): String {
            val normTitle = normalizeTrackTitleForDedupe(song.title)
            if (normTitle.isEmpty()) return ""
            val resolvedArtists = artistsLower ?: PersonalTasteProfileRepository.splitNormalizedArtistsLower(song.artist)
            val primaryArtist = resolvedArtists.firstOrNull().orEmpty()
            if (primaryArtist.isEmpty()) return ""
            return "$normTitle\u0000$primaryArtist"
        }

        private fun trackVariantBucket(song: Song): Int {
            var mask = 0
            if (isLiveVersionSong(song)) mask = mask or 1
            if (isCoverOrRemixSong(song)) mask = mask or 2
            if (isAccompanimentSong(song)) mask = mask or 4
            return mask
        }

        /**
         * enrich 后二次安全过滤：严格剔除硬屏蔽与无版权/不可播条目，支持从安全备选补位；
         * 过滤后为空时严格返回空列表，绝不对已拉黑、明确屏蔽（weight == 0）或无版权不可播曲目兜底放行。
         */
        internal fun filterSafePlayableSongs(
            enriched: List<Song>,
            backupEnriched: List<Song> = emptyList(),
            targetSize: Int = enriched.size,
            isHardBlockedFn: (Song) -> Boolean = { false }
        ): List<Song> {
            if (enriched.isEmpty() && backupEnriched.isEmpty()) return emptyList()
            val cap = targetSize.coerceAtLeast(1)
            val result = ArrayList<Song>(minOf(cap, enriched.size + backupEnriched.size))
            val seenSongKeys = HashSet<String>(cap * 2)
            val seenTrackKeys = HashSet<String>(cap * 2)

            fun tryAdd(song: Song) {
                if (result.size >= cap) return
                if (isUnplayableCandidate(song) || isHardBlockedFn(song)) return
                val sk = PersonalTasteProfileRepository.normalizeSongKey(song)
                if (sk in seenSongKeys) return
                val tk = normalizeTrackDedupeKey(song)
                if (tk.isNotEmpty() && tk in seenTrackKeys) return
                if (result.any { isSameMusicTrack(it, song) }) return
                seenSongKeys.add(sk)
                if (tk.isNotEmpty()) seenTrackKeys.add(tk)
                result.add(song)
            }

            for (song in enriched) {
                tryAdd(song)
            }
            if (result.size < cap && backupEnriched.isNotEmpty()) {
                for (song in backupEnriched) {
                    if (result.size >= cap) break
                    tryAdd(song)
                }
            }
            return result
        }
    }

    private class RecallCandidateAggregator(expectedSize: Int = 128) {
        private class Entry(
            var song: Song,
            var source: CandidateSource,
            var sourceRankRatio: Double,
            var hitChannelMask: Int,
            val trackDedupeKey: String,
            var artistsLower: List<String>
        ) {
            val effectivePrior: Double
                get() = source.priorWeight * sourceRankRatio
        }

        private val cap = expectedSize.coerceAtLeast(16)
        private val entries = ArrayList<Entry>(cap)
        private val bySongKey = HashMap<String, Entry>(cap * 2)
        private val byVariantTrackKey = HashMap<String, Entry>(cap * 2)

        fun addChannel(songs: List<Song>, source: CandidateSource, channelIndex: Int) {
            if (songs.isEmpty()) return
            val channelBit = 1 shl (channelIndex and 31)
            val channelSize = songs.size
            for (localIdx in 0 until channelSize) {
                val song = songs[localIdx]
                if (song.title.isBlank() || song.title == "未知歌曲") continue
                val rankRatio = computeSourceRankRatio(localIdx, channelSize)
                addOne(song, source, rankRatio, channelBit)
            }
        }

        fun addOne(song: Song, source: CandidateSource, sourceRankRatio: Double, channelBit: Int) {
            val sk = PersonalTasteProfileRepository.normalizeSongKey(song)
            val artistsLower = PersonalTasteProfileRepository.splitNormalizedArtistsLower(song.artist)
            val tk = normalizeTrackDedupeKey(song, artistsLower)
            val variantTk = if (tk.isNotEmpty()) "$tk#${trackVariantBucket(song)}" else ""
            val prev = bySongKey[sk] ?: if (variantTk.isNotEmpty()) byVariantTrackKey[variantTk] else null
            if (prev == null) {
                val entry = Entry(
                    song = song,
                    source = source,
                    sourceRankRatio = sourceRankRatio,
                    hitChannelMask = channelBit,
                    trackDedupeKey = tk,
                    artistsLower = artistsLower
                )
                entries.add(entry)
                bySongKey[sk] = entry
                if (variantTk.isNotEmpty()) byVariantTrackKey[variantTk] = entry
            } else {
                mergeIntoExisting(prev, song, source, sourceRankRatio, artistsLower, channelBit)
                bySongKey[sk] = prev
                if (variantTk.isNotEmpty()) byVariantTrackKey[variantTk] = prev
            }
        }

        private fun mergeIntoExisting(
            prev: Entry,
            candidate: Song,
            candidateSource: CandidateSource,
            candidateRankRatio: Double,
            candidateArtistsLower: List<String>,
            channelBit: Int
        ) {
            prev.hitChannelMask = prev.hitChannelMask or channelBit
            val prevPlayable = !isUnplayableCandidate(prev.song)
            val candPlayable = !isUnplayableCandidate(candidate)
            if (!prevPlayable && candPlayable) {
                prev.song = candidate
                prev.artistsLower = candidateArtistsLower
                if (prev.source != CandidateSource.FAMILIAR_REDISCOVERY) {
                    prev.source = candidateSource
                    prev.sourceRankRatio = candidateRankRatio
                } else {
                    prev.sourceRankRatio = maxOf(prev.sourceRankRatio, candidateRankRatio)
                }
                return
            }
            if (prevPlayable && !candPlayable) {
                if (candidateSource == CandidateSource.FAMILIAR_REDISCOVERY) {
                    prev.source = CandidateSource.FAMILIAR_REDISCOVERY
                    prev.sourceRankRatio = maxOf(prev.sourceRankRatio, candidateRankRatio)
                }
                return
            }
            if (candidateSource == CandidateSource.FAMILIAR_REDISCOVERY &&
                prev.source != CandidateSource.FAMILIAR_REDISCOVERY
            ) {
                prev.song = candidate
                prev.artistsLower = candidateArtistsLower
                prev.source = candidateSource
                prev.sourceRankRatio = candidateRankRatio
                return
            }
            if (prev.source == CandidateSource.FAMILIAR_REDISCOVERY &&
                candidateSource != CandidateSource.FAMILIAR_REDISCOVERY
            ) {
                return
            }
            val candEffectivePrior = candidateSource.priorWeight * candidateRankRatio
            if (candEffectivePrior > prev.effectivePrior) {
                prev.song = candidate
                prev.artistsLower = candidateArtistsLower
                prev.source = candidateSource
                prev.sourceRankRatio = candidateRankRatio
            }
        }

        fun build(): List<RecallCandidate> {
            val out = ArrayList<RecallCandidate>(entries.size)
            for (i in 0 until entries.size) {
                val e = entries[i]
                out.add(
                    RecallCandidate(
                        song = e.song,
                        source = e.source,
                        sourceRankRatio = e.sourceRankRatio,
                        channelHitCount = Integer.bitCount(e.hitChannelMask).coerceAtLeast(1),
                        trackDedupeKey = e.trackDedupeKey,
                        artistsLower = e.artistsLower
                    )
                )
            }
            return out
        }
    }

    internal fun resolvePersonalFmPrimaryAnchor(
        mode: RecommendationMode,
        contextAnchorSong: Song?,
        rotatedSeeds: List<Song>
    ): Song? {
        if (mode == RecommendationMode.DISCOVERY) return null
        if (contextAnchorSong != null && !LocalBlacklistFilter.isBlocked(contextAnchorSong)) {
            return contextAnchorSong
        }
        return rotatedSeeds.firstOrNull()
    }

    /**
     * 完整端云混合推荐入口（面向「猜你喜欢」刷新、切换模式与无限续播）
     */
    suspend fun recommendPersonalFm(
        userId: String?,
        mode: RecommendationMode,
        size: Int = 20,
        musicRepo: MusicApiRepository,
        preferenceRepo: RecommendationPreferenceRepository,
        tasteProfileRepo: PersonalTasteProfileRepository,
        tagCache: SongTagMetadataCache,
        listenStats: LocalListenStatsRepository,
        likedSongs: List<Song>,
        recentHistory: List<Song>,
        extraExcludeKeys: Set<String> = emptySet(),
        contextAnchorSong: Song? = null,
        nowMs: Long = System.currentTimeMillis(),
        random: Random = Random.Default
    ): List<Song> = coroutineScope {
        val targetSize = size.coerceIn(1, 40)
        val batchIdx = batchCursor.getAndIncrement() and Int.MAX_VALUE
        val initialAccountCtx = musicRepo.accounts.context()
        val initialAccountId = musicRepo.accounts.state.value.currentId
        fun isAccountUnchanged(): Boolean {
            return if (initialAccountCtx != null) {
                musicRepo.accounts.isCurrent(initialAccountCtx)
            } else {
                musicRepo.accounts.state.value.currentId == initialAccountId &&
                    musicRepo.accounts.context() == null
            }
        }
        val preference = preferenceRepo.currentPreference(userId)

        val snapshot = tasteProfileRepo.buildScoringSnapshot(
            userId = userId,
            listenStats = listenStats,
            likedSongs = likedSongs,
            recentHistory = recentHistory,
            tagCache = tagCache,
            preference = preference,
            nowMs = nowMs
        )

        // 若本地长期画像尚为空（冷启动新号/首次迁移），补充拉取一次云端最近播放作为种子底色
        val effectiveSeeds = if (snapshot.topTasteSeeds.isNotEmpty()) {
            snapshot.topTasteSeeds
        } else {
            suspendRunCatching { musicRepo.latestListenSongs(pageSize = 30) }.getOrDefault(emptyList())
        }
        val rotatedSeeds = if (effectiveSeeds.isNotEmpty()) {
            val offset = (batchIdx * 7) % effectiveSeeds.size
            (effectiveSeeds.drop(offset) + effectiveSeeds.take(offset)).take(12)
        } else emptyList()

        // 1. 模式感知多路并发召回（非尝鲜模式优先将未拉黑的续播上下文锚点注入 pfmDef1，pfmDef2 维持全局口味锚定）
        val pfmAnchor = resolvePersonalFmPrimaryAnchor(mode, contextAnchorSong, rotatedSeeds)
        val pfmDef1 = async {
            suspendRunCatching {
                musicRepo.recallPersonalFmStream(
                    mode = mode,
                    anchorSong = pfmAnchor,
                    batchIdx = batchIdx,
                    subIdx = 0
                )
            }.getOrDefault(emptyList())
        }
        val pfmDef2 = async {
            suspendRunCatching {
                musicRepo.recallPersonalFmStream(
                    mode = mode,
                    anchorSong = if (mode == RecommendationMode.DISCOVERY) null else rotatedSeeds.getOrNull(3),
                    batchIdx = batchIdx,
                    subIdx = 1
                )
            }.getOrDefault(emptyList())
        }
        val cfDef = async {
            if (mode == RecommendationMode.DISCOVERY || rotatedSeeds.isEmpty()) return@async emptyList<Song>()
            suspendRunCatching { musicRepo.recallAiSeedRecommend(rotatedSeeds) }.getOrDefault(emptyList())
        }
        val conceptAiDef = async {
            val page = if (mode == RecommendationMode.DISCOVERY) ((batchIdx % 6) + 3) else ((batchIdx % 5) + 1)
            suspendRunCatching { musicRepo.recallConceptAiSongs(page = page) }.getOrDefault(emptyList())
        }
        val youthCardDef = async {
            val cardId = when (mode) {
                RecommendationMode.FAMILIAR -> if (batchIdx % 2 == 0) 3001 else 3014
                RecommendationMode.DISCOVERY -> if (batchIdx % 2 == 0) 3004 else 3005
                RecommendationMode.BALANCED -> if (batchIdx % 2 == 0) 3001 else 3004
            }
            suspendRunCatching { musicRepo.fetchYouthSingleCardRecommend(cardId = cardId, pageSize = 30) }.getOrDefault(emptyList())
        }
        val youthBlindBoxDef = async {
            if (mode == RecommendationMode.FAMILIAR) return@async emptyList<Song>()
            suspendRunCatching { musicRepo.fetchYouthTagCardRecommend() }.getOrDefault(emptyList())
        }
        val legacySingleCardDef = async {
            val cardId = when (mode) {
                RecommendationMode.FAMILIAR -> "1"
                RecommendationMode.DISCOVERY -> "3"
                RecommendationMode.BALANCED -> ((batchIdx % 2) + 1).toString()
            }
            suspendRunCatching {
                musicRepo.recallLegacySingleCard(
                    cardId = cardId,
                    seedSongs = if (mode == RecommendationMode.DISCOVERY) emptyList() else rotatedSeeds.take(6)
                )
            }.getOrDefault(emptyList())
        }
        val styleDef = async {
            val tagArg = resolveEverydayStyleTagArg(mode, preference, snapshot, batchIdx)
            suspendRunCatching { musicRepo.recallEverydayStyleSongs(tagArg) }.getOrDefault(emptyList())
        }
        val artistDeepCutDef = async {
            if (mode == RecommendationMode.DISCOVERY) return@async emptyList<Song>()
            recallArtistDeepCuts(rotatedSeeds, batchIdx, musicRepo)
        }

        // 2. 分通道局部相对排名归一化 + 多路共识累计 + 同曲异版去重，并批量补全真实语种/流派元数据
        val aggregator = RecallCandidateAggregator(expectedSize = 180)
        aggregator.addChannel(pfmDef1.await(), CandidateSource.PERSONAL_FM, channelIndex = 0)
        aggregator.addChannel(pfmDef2.await(), CandidateSource.PERSONAL_FM, channelIndex = 1)
        aggregator.addChannel(cfDef.await(), CandidateSource.AI_CF_SEED, channelIndex = 2)
        val youthCardSrc = if (mode == RecommendationMode.DISCOVERY) {
            CandidateSource.YOUTH_DISCOVERY
        } else {
            CandidateSource.YOUTH_PERSONAL
        }
        aggregator.addChannel(youthCardDef.await(), youthCardSrc, channelIndex = 3)
        aggregator.addChannel(youthBlindBoxDef.await(), CandidateSource.YOUTH_TAG_BLIND_BOX, channelIndex = 4)
        aggregator.addChannel(conceptAiDef.await(), CandidateSource.CONCEPT_AI, channelIndex = 5)
        aggregator.addChannel(legacySingleCardDef.await(), CandidateSource.SINGLE_CARD, channelIndex = 6)
        aggregator.addChannel(styleDef.await(), CandidateSource.STYLE_REC, channelIndex = 7)
        aggregator.addChannel(artistDeepCutDef.await(), CandidateSource.ARTIST_DEEP_CUT, channelIndex = 8)

        // 本地久违熟歌池（仅熟悉 / 平衡模式注入）
        if (mode != RecommendationMode.DISCOVERY) {
            aggregator.addChannel(
                snapshot.familiarRediscoveryCandidates,
                CandidateSource.FAMILIAR_REDISCOVERY,
                channelIndex = 9
            )
        }

        currentCoroutineContext().ensureActive()
        if (!isAccountUnchanged()) return@coroutineScope emptyList()
        val dedupedCandidates = aggregator.build()
        val uniqueSongs = dedupedCandidates.map { it.song }
        val metaByPrimaryKey = tagCache.enrichAndResolveBatch(uniqueSongs, musicRepo)
        val metaResolver: (Song) -> SongTagMeta = { s ->
            metaByPrimaryKey[tagCache.songPrimaryKey(s)] ?: tagCache.resolveFast(s)
        }

        // 3. 精排、硬约束拦截、分桶配比与轻量 MMR 多样性重排
        currentCoroutineContext().ensureActive()
        if (!isAccountUnchanged()) return@coroutineScope emptyList()
        val selected = rankAndSelectRecallCandidates(
            candidates = dedupedCandidates,
            metaResolver = metaResolver,
            mode = mode,
            size = targetSize,
            preference = preference,
            preferenceRepo = preferenceRepo,
            snapshot = snapshot,
            extraExcludeKeys = extraExcludeKeys,
            random = random
        )

        val enriched = suspendRunCatching { musicRepo.enrichSongsPrivilegeLite(selected) }.getOrDefault(selected)
        val isHardBlockedCheck: (Song) -> Boolean = { song ->
            preferenceRepo.isHardBlocked(song, metaResolver(song), preference)
        }

        // 二次安全核查硬屏蔽并过滤无版权/不可播条目；若数量不足 targetSize，则从剩余安全候选补位，绝不对黑名单/屏蔽/无版权兜底放行
        val safePrimary = filterSafePlayableSongs(
            enriched = enriched,
            backupEnriched = emptyList(),
            targetSize = targetSize,
            isHardBlockedFn = isHardBlockedCheck
        )
        val finalSafe = if (safePrimary.size >= targetSize) {
            safePrimary
        } else {
            val usedSongKeys = HashSet<String>((selected.size + enriched.size) * 2)
            val usedTrackKeys = HashSet<String>((selected.size + enriched.size) * 2)
            fun markUsed(s: Song) {
                usedSongKeys.add(PersonalTasteProfileRepository.normalizeSongKey(s))
                val tk = normalizeTrackDedupeKey(s)
                if (tk.isNotEmpty()) usedTrackKeys.add(tk)
            }
            selected.forEach(::markUsed)
            enriched.forEach(::markUsed)

            val remainingCandidates = dedupedCandidates.filterNot { rc ->
                val sk = PersonalTasteProfileRepository.normalizeSongKey(rc.song)
                val tk = rc.trackDedupeKey.ifEmpty { normalizeTrackDedupeKey(rc.song, rc.artistsLower) }
                sk in usedSongKeys || (tk.isNotEmpty() && tk in usedTrackKeys)
            }
            val deficit = targetSize - safePrimary.size
            val backupSelected = if (remainingCandidates.isNotEmpty() && deficit > 0) {
                rankAndSelectRecallCandidates(
                    candidates = remainingCandidates,
                    metaResolver = metaResolver,
                    mode = mode,
                    size = (deficit + 6).coerceAtMost(remainingCandidates.size),
                    preference = preference,
                    preferenceRepo = preferenceRepo,
                    snapshot = snapshot,
                    extraExcludeKeys = extraExcludeKeys + usedSongKeys,
                    random = random
                )
            } else {
                emptyList()
            }
            val backupEnriched = if (backupSelected.isNotEmpty()) {
                currentCoroutineContext().ensureActive()
                if (!isAccountUnchanged()) return@coroutineScope emptyList()
                suspendRunCatching { musicRepo.enrichSongsPrivilegeLite(backupSelected) }.getOrDefault(backupSelected)
            } else {
                emptyList()
            }
            filterSafePlayableSongs(
                enriched = enriched,
                backupEnriched = backupEnriched,
                targetSize = targetSize,
                isHardBlockedFn = isHardBlockedCheck
            )
        }

        if (!isAccountUnchanged()) return@coroutineScope emptyList()
        if (finalSafe.isNotEmpty()) {
            tasteProfileRepo.markRecommendedShown(userId, finalSafe, nowMs = nowMs)
        }
        finalSafe
    }

    /**
     * 纯函数化核心打分、硬过滤、分桶配比与多样性重排（对外与单测/基准测试 100% 向后兼容入口）：
     * 默认按 CandidateSource 通道自动计算局部相对排名、多路共识次数与同曲异版去重，与生产路径共用同一核心算法。
     */
    internal fun rankAndSelectCandidates(
        candidates: List<Pair<Song, CandidateSource>>,
        metaResolver: (Song) -> SongTagMeta,
        mode: RecommendationMode,
        size: Int,
        preference: StructuredListeningPreference,
        preferenceRepo: RecommendationPreferenceRepository,
        snapshot: TasteScoringSnapshot,
        extraExcludeKeys: Set<String> = emptySet(),
        random: Random = Random.Default
    ): List<Song> {
        if (candidates.isEmpty() || size <= 0) return emptyList()
        val sourceCount = CandidateSource.entries.size
        val channelTotals = IntArray(sourceCount)
        for (i in 0 until candidates.size) {
            val song = candidates[i].first
            if (song.title.isBlank() || song.title == "未知歌曲") continue
            channelTotals[candidates[i].second.ordinal]++
        }
        val channelCursors = IntArray(sourceCount)
        val aggregator = RecallCandidateAggregator(expectedSize = candidates.size)
        for (i in 0 until candidates.size) {
            val (song, source) = candidates[i]
            if (song.title.isBlank() || song.title == "未知歌曲") continue
            val ord = source.ordinal
            val localIdx = channelCursors[ord]++
            val rankRatio = computeSourceRankRatio(localIdx, channelTotals[ord])
            aggregator.addOne(song, source, rankRatio, 1 shl ord)
        }
        return rankAndSelectRecallCandidates(
            candidates = aggregator.build(),
            metaResolver = metaResolver,
            mode = mode,
            size = size,
            preference = preference,
            preferenceRepo = preferenceRepo,
            snapshot = snapshot,
            extraExcludeKeys = extraExcludeKeys,
            random = random
        )
    }

    /**
     * 精排核心统一入口：消费已归一化局部排名与多路共识次数的 RecallCandidate 列表。
     */
    internal fun rankAndSelectRecallCandidates(
        candidates: List<RecallCandidate>,
        metaResolver: (Song) -> SongTagMeta,
        mode: RecommendationMode,
        size: Int,
        preference: StructuredListeningPreference,
        preferenceRepo: RecommendationPreferenceRepository,
        snapshot: TasteScoringSnapshot,
        extraExcludeKeys: Set<String> = emptySet(),
        random: Random = Random.Default
    ): List<Song> {
        if (candidates.isEmpty() || size <= 0) return emptyList()
        val familiarKeySet = if (snapshot.familiarRediscoveryCandidates.isEmpty()) {
            emptySet()
        } else {
            HashSet<String>(snapshot.familiarRediscoveryCandidates.size * 2).apply {
                for (s in snapshot.familiarRediscoveryCandidates) {
                    add(PersonalTasteProfileRepository.normalizeSongKey(s))
                }
            }
        }
        val reducedLangCodes = preference.reducedLanguageCodes()
        val inactiveSingersLower = if (preference.inactiveSingers.isEmpty()) {
            emptySet()
        } else {
            preference.inactiveSingers.map { it.lowercase(Locale.ROOT) }.toHashSet()
        }
        val strictExcludedKeys = HashSet<String>(
            (snapshot.cooldownSongKeys.size + snapshot.recentlyPlayed7dKeys.size + extraExcludeKeys.size) * 2
        ).apply {
            addAll(snapshot.cooldownSongKeys)
            addAll(snapshot.recentlyPlayed7dKeys)
            addAll(extraExcludeKeys)
        }

        val scoredStrict = ArrayList<ScoredCandidate>(candidates.size)
        val scoredRelaxedCooldown = ArrayList<ScoredCandidate>()
        val timeSlotEnabled = snapshot.timeSlotEnabled && snapshot.timeSlotDeltaByFeature.isNotEmpty()
        // 预剥离 "lang:" / "style:" 前缀，消除精排热循环中数万次临时字符串拼接
        var langSlotDeltas: HashMap<String, Double>? = null
        var styleSlotDeltas: HashMap<String, Double>? = null
        if (timeSlotEnabled) {
            for ((k, v) in snapshot.timeSlotDeltaByFeature) {
                when {
                    k.startsWith("lang:") -> {
                        val map = langSlotDeltas ?: HashMap<String, Double>(8).also { langSlotDeltas = it }
                        map[k.substring(5)] = v
                    }
                    k.startsWith("style:") -> {
                        val map = styleSlotDeltas ?: HashMap<String, Double>(16).also { styleSlotDeltas = it }
                        map[k.substring(6)] = v
                    }
                }
            }
        }
        val hasLangSlotDeltas = langSlotDeltas != null
        val hasStyleSlotDeltas = styleSlotDeltas != null
        val hasArtistAffinity = snapshot.artistAffinity.isNotEmpty()
        val hasArtistPenalty = snapshot.artistPenalty.isNotEmpty()
        val hasHabitual = snapshot.habitualTopArtistsLower.isNotEmpty()
        val hasReducedLang = reducedLangCodes.isNotEmpty()
        val hasFamiliarSet = familiarKeySet.isNotEmpty()
        val hasStrictExcluded = strictExcludedKeys.isNotEmpty()

        for (idx in 0 until candidates.size) {
            val rc = candidates[idx]
            val song = rc.song
            val source = rc.source
            if (isUnplayableCandidate(song)) continue

            val meta = metaResolver(song)
            // 仅拆分一次歌手列表并同时复用于硬屏蔽、去重与打分，消除重复字符串切分
            val artistsLower = rc.artistsLower ?: PersonalTasteProfileRepository.splitNormalizedArtistsLower(song.artist)

            // 硬约束（绝对底线：权重=0 语种/内容形态 + 歌曲/歌手黑名单），任何模式绝不突破
            if (preferenceRepo.isHardBlockedFast(song, meta, preference, inactiveSingersLower, artistsLower)) {
                continue
            }

            val sk = PersonalTasteProfileRepository.normalizeSongKey(song)
            val trackDedupeKey = rc.trackDedupeKey.ifEmpty { normalizeTrackDedupeKey(song, artistsLower) }
            val isFamiliar = source == CandidateSource.FAMILIAR_REDISCOVERY || (hasFamiliarSet && sk in familiarKeySet)
            val isReducedProbe = hasReducedLang && meta.languageCode.isNotEmpty() && meta.languageCode in reducedLangCodes
            var isHabitual = false
            var artistAff = 0.0
            var maxArtistPenalty = 0.0
            for (i in 0 until artistsLower.size) {
                val a = artistsLower[i]
                if (hasHabitual && !isHabitual && a in snapshot.habitualTopArtistsLower) isHabitual = true
                if (hasArtistAffinity) {
                    val aff = snapshot.artistAffinity[a]
                    if (aff != null && aff > artistAff) artistAff = aff
                }
                if (hasArtistPenalty) {
                    val pen = snapshot.artistPenalty[a]
                    if (pen != null && pen > maxArtistPenalty) maxArtistPenalty = pen
                }
            }

            val rankPrior = rc.sourceRankRatio.coerceIn(0.30, 1.0)
            val cloudScore = source.priorWeight * rankPrior
            val consensusBoost = CONSENSUS_WEIGHT_STEP * (rc.channelHitCount - 1).coerceIn(0, CONSENSUS_MAX_EXTRA_HITS)

            val langAff = if (meta.languageCode.isNotEmpty()) (snapshot.languageAffinity[meta.languageCode] ?: 0.0) else 0.0
            var styleAff = 0.0
            if (meta.styleIds.isNotEmpty() && snapshot.styleAffinity.isNotEmpty()) {
                for (sid in meta.styleIds) {
                    val sAff = snapshot.styleAffinity[sid]
                    if (sAff != null && sAff > styleAff) styleAff = sAff
                }
            }
            val tasteScore = 0.55 * artistAff + 0.25 * langAff + 0.20 * styleAff

            val langWeight = if (meta.languageCode.isNotEmpty()) preference.weightForCode(meta.languageCode) else 50
            val langMod = when {
                langWeight > 50 -> 0.85
                langWeight in 1..49 -> if (mode == RecommendationMode.DISCOVERY) -0.25 else -2.80
                else -> 0.0
            }

            var contentMod = 0.0
            if (meta.contentFlags.isNotEmpty()) {
                for (flag in meta.contentFlags) {
                    val fw = preference.weightForCode(flag)
                    if (fw in 1..49) contentMod -= 1.60
                    else if (fw > 50) contentMod += 0.45
                }
            }

            // 4 时段轻度精排微调（严格封顶 ±0.10，零字符串拼接分配）
            var slotDelta = 0.0
            if (hasLangSlotDeltas || hasStyleSlotDeltas) {
                var deltaSum = 0.0
                var deltaCount = 0
                if (hasLangSlotDeltas && meta.languageCode.isNotEmpty()) {
                    langSlotDeltas!![meta.languageCode]?.let { deltaSum += it; deltaCount++ }
                }
                if (hasStyleSlotDeltas && meta.styleIds.isNotEmpty()) {
                    val sMap = styleSlotDeltas!!
                    for (sid in meta.styleIds) {
                        sMap[sid]?.let { deltaSum += it; deltaCount++ }
                    }
                }
                if (deltaCount > 0) {
                    slotDelta = (deltaSum / deltaCount).coerceIn(
                        -PersonalTasteProfileRepository.TIME_SLOT_MAX_DELTA,
                        PersonalTasteProfileRepository.TIME_SLOT_MAX_DELTA
                    )
                }
            }

            val skipPenalty = maxArtistPenalty * 0.45
            val jitter = (random.nextDouble() - 0.5) * 0.14

            val totalScore = when (mode) {
                RecommendationMode.FAMILIAR ->
                    0.90 * cloudScore + consensusBoost + 1.45 * tasteScore + langMod + contentMod + slotDelta - skipPenalty + jitter
                RecommendationMode.BALANCED ->
                    1.05 * cloudScore + consensusBoost + 1.10 * tasteScore + langMod + contentMod + slotDelta - skipPenalty + jitter
                RecommendationMode.DISCOVERY ->
                    1.15 * cloudScore + consensusBoost + 0.40 * (0.3 * langAff + 0.7 * styleAff) + langMod + contentMod + slotDelta - skipPenalty + jitter
            }

            val sc = ScoredCandidate(
                song = song,
                songKey = sk,
                meta = meta,
                source = source,
                score = totalScore,
                isFamiliarRediscovery = isFamiliar,
                isReducedLanguageProbe = isReducedProbe,
                isHabitualArtist = isHabitual,
                artistsLower = artistsLower,
                trackDedupeKey = trackDedupeKey
            )

            if (!hasStrictExcluded || sk !in strictExcludedKeys) {
                scoredStrict.add(sc)
            } else if (sk !in extraExcludeKeys) {
                // 仅在极端小样本账号冷却池耗尽时作为二级保底（仍 100% 遵守硬屏蔽！）
                scoredRelaxedCooldown.add(sc)
            }
        }

        val primaryPicked = assembleByModeQuotas(
            pool = scoredStrict,
            mode = mode,
            targetSize = size,
            snapshot = snapshot,
            random = random
        )

        if (primaryPicked.size >= size) {
            return primaryPicked.take(size)
        }

        // 极端小样本保底：仅放宽冷却去重，绝不放宽硬屏蔽与同曲异版去重，尝鲜仍尽量避开熟歌与常听歌手
        val alreadyKeys = HashSet<String>(primaryPicked.size * 2)
        val alreadyTrackKeys = HashSet<String>(primaryPicked.size * 2)
        for (s in primaryPicked) {
            alreadyKeys.add(PersonalTasteProfileRepository.normalizeSongKey(s))
            val tk = normalizeTrackDedupeKey(s)
            if (tk.isNotEmpty()) alreadyTrackKeys.add(tk)
        }
        val extraPool = scoredRelaxedCooldown.filterNot {
            it.songKey in alreadyKeys || (it.trackDedupeKey.isNotEmpty() && it.trackDedupeKey in alreadyTrackKeys)
        }
            .filter { cand ->
                when (mode) {
                    RecommendationMode.DISCOVERY -> !cand.isFamiliarRediscovery && !cand.isReducedLanguageProbe
                    else -> !cand.isReducedLanguageProbe
                }
            }
            .sortedByDescending { it.score }

        val merged = ArrayList<Song>(size)
        merged.addAll(primaryPicked)
        val mergedIndex = SongIdentityIndex.fromSongs(primaryPicked)
        for (cand in extraPool) {
            if (merged.size >= size) break
            if (cand.trackDedupeKey.isNotEmpty() && cand.trackDedupeKey in alreadyTrackKeys) continue
            if (!mergedIndex.contains(cand.song) && merged.none { isSameMusicTrack(it, cand.song) }) {
                merged.add(cand.song)
                alreadyKeys.add(cand.songKey)
                if (cand.trackDedupeKey.isNotEmpty()) alreadyTrackKeys.add(cand.trackDedupeKey)
            }
        }
        return merged.take(size)
    }

    private fun assembleByModeQuotas(
        pool: List<ScoredCandidate>,
        mode: RecommendationMode,
        targetSize: Int,
        snapshot: TasteScoringSnapshot,
        random: Random
    ): List<Song> {
        if (pool.isEmpty()) return emptyList()

        // 单遍降序排序后再单遍分桶（避免原先对同一池做 4 次独立过滤 + 4 次独立排序）
        val sortedPool = pool.sortedByDescending { it.score }
        val familiarBucket = ArrayList<ScoredCandidate>()
        val precisionBucket = ArrayList<ScoredCandidate>(sortedPool.size)
        val freshBucket = ArrayList<ScoredCandidate>(sortedPool.size)
        val discoveryStrictFreshBucket = ArrayList<ScoredCandidate>(sortedPool.size)
        val probeBucket = ArrayList<ScoredCandidate>()

        for (i in 0 until sortedPool.size) {
            val c = sortedPool[i]
            if (c.isReducedLanguageProbe) {
                if (!c.isFamiliarRediscovery && !c.isHabitualArtist) {
                    probeBucket.add(c)
                }
            } else if (c.isFamiliarRediscovery) {
                familiarBucket.add(c)
            } else {
                freshBucket.add(c)
                if (!c.isHabitualArtist) {
                    discoveryStrictFreshBucket.add(c)
                }
                if (c.source in PRECISION_SOURCES || c.isHabitualArtist) {
                    precisionBucket.add(c)
                }
            }
        }

        val chosenKeys = HashSet<String>(targetSize * 2)
        val chosenTrackKeys = HashSet<String>(targetSize * 2)
        val artistCount = HashMap<String, Int>(targetSize * 2)
        val maxPerArtist = if (mode == RecommendationMode.DISCOVERY) 1 else 2

        fun canTakeArtist(cand: ScoredCandidate, relaxArtistCap: Boolean): Boolean {
            val artists = cand.artistsLower
            if (artists.isEmpty()) return true
            val limit = if (relaxArtistCap) maxPerArtist + 1 else maxPerArtist
            for (i in 0 until artists.size) {
                if ((artistCount[artists[i]] ?: 0) >= limit) return false
            }
            return true
        }

        fun markTaken(cand: ScoredCandidate) {
            chosenKeys.add(cand.songKey)
            if (cand.trackDedupeKey.isNotEmpty()) {
                chosenTrackKeys.add(cand.trackDedupeKey)
            }
            val artists = cand.artistsLower
            for (i in 0 until artists.size) {
                val a = artists[i]
                artistCount[a] = (artistCount[a] ?: 0) + 1
            }
        }

        fun pickFrom(
            candidates: List<ScoredCandidate>,
            quota: Int,
            relaxArtistCap: Boolean = false
        ): List<ScoredCandidate> {
            if (quota <= 0 || candidates.isEmpty()) return emptyList()
            val picked = ArrayList<ScoredCandidate>(quota)
            for (i in 0 until candidates.size) {
                if (picked.size >= quota) break
                val c = candidates[i]
                if (c.songKey in chosenKeys) continue
                if (c.trackDedupeKey.isNotEmpty() && c.trackDedupeKey in chosenTrackKeys) continue
                if (!canTakeArtist(c, relaxArtistCap)) continue
                markTaken(c)
                picked.add(c)
            }
            return picked
        }

        return when (mode) {
            RecommendationMode.FAMILIAR -> {
                val qFam = (targetSize * 0.35).roundToInt().coerceAtLeast(1)
                val qExp = (targetSize * 0.05).roundToInt().coerceAtMost(1)
                val qPrec = (targetSize - qFam - qExp).coerceAtLeast(1)

                val famList = pickFrom(familiarBucket, qFam)
                val precList = pickFrom(precisionBucket, qPrec)
                val expList = pickFrom(freshBucket.filterNot { it.isHabitualArtist }, qExp)
                val combined = interleaveWithSpacing(
                    primary = precList,
                    secondary = famList,
                    tertiary = expList,
                    minArtistGap = 3
                ).toMutableList()

                if (combined.size < targetSize) {
                    val remaining = targetSize - combined.size
                    val fill = pickFrom(precisionBucket + familiarBucket + freshBucket, remaining, relaxArtistCap = true)
                    combined.addAll(fill.map { it.song })
                }
                combined.take(targetSize)
            }

            RecommendationMode.BALANCED -> {
                val qFam = (targetSize * 0.18).roundToInt().coerceIn(0, 4)
                val qExp = (targetSize * 0.18).roundToInt().coerceIn(1, 4)
                val qPrec = (targetSize - qFam - qExp).coerceAtLeast(1)

                val famList = pickFrom(familiarBucket, qFam)
                val precList = pickFrom(precisionBucket, qPrec)
                val expList = pickFrom(discoveryStrictFreshBucket.ifEmpty { freshBucket }, qExp)
                val combined = interleaveWithSpacing(
                    primary = precList,
                    secondary = famList,
                    tertiary = expList,
                    minArtistGap = 4
                ).toMutableList()

                if (combined.size < targetSize) {
                    val remaining = targetSize - combined.size
                    val fill = pickFrom(freshBucket + familiarBucket, remaining, relaxArtistCap = true)
                    combined.addAll(fill.map { it.song })
                }
                combined.take(targetSize)
            }

            RecommendationMode.DISCOVERY -> {
                // 尝鲜模式：0% 熟歌 & 避开常听歌手；85%~90% 偏好/默认语种内新流派探索 + 10%~15%（最多 1~2 首）可收敛降权语种探针
                val maxProbeSlots = ceil(targetSize * 0.10).toInt().coerceIn(0, 2)
                val eligibleProbes = probeBucket.filter { cand ->
                    val streak = snapshot.probeRejectStreaks[cand.meta.languageCode] ?: 0
                    if (streak >= 3) {
                        false
                    } else {
                        val mult = PersonalTasteProfileRepository.computeProbeMultiplier(streak)
                        random.nextDouble() <= mult
                    }
                }
                val probeList = pickFrom(eligibleProbes, maxProbeSlots)
                val freshQuota = (targetSize - probeList.size).coerceAtLeast(1)
                val mainFresh = pickFrom(discoveryStrictFreshBucket, freshQuota)

                // 把受控探针自然穿插到中后段（而非首曲突兀出现）
                val ordered = ArrayList<ScoredCandidate>(mainFresh)
                probeList.forEachIndexed { idx, probe ->
                    val insertPos = ((ordered.size / (probeList.size + 1)) * (idx + 1) + 2)
                        .coerceIn(0, ordered.size)
                    ordered.add(insertPos, probe)
                }

                val diversified = enforceDiversitySpacing(ordered, minGap = 5).toMutableList()
                if (diversified.size < targetSize) {
                    val fill = pickFrom(discoveryStrictFreshBucket, targetSize - diversified.size, relaxArtistCap = false)
                    diversified.addAll(fill.map { it.song })
                }
                if (diversified.size < targetSize) {
                    val fallbackNonFam = pickFrom(freshBucket, targetSize - diversified.size, relaxArtistCap = true)
                    diversified.addAll(fallbackNonFam.map { it.song })
                }
                diversified.take(targetSize)
            }
        }
    }

    private fun interleaveWithSpacing(
        primary: List<ScoredCandidate>,
        secondary: List<ScoredCandidate>,
        tertiary: List<ScoredCandidate>,
        minArtistGap: Int
    ): List<Song> {
        val mixed = ArrayList<ScoredCandidate>(primary.size + secondary.size + tertiary.size)
        val pQueue = ArrayDeque(primary)
        val sQueue = ArrayDeque(secondary)
        val tQueue = ArrayDeque(tertiary)
        var step = 0
        while (pQueue.isNotEmpty() || sQueue.isNotEmpty() || tQueue.isNotEmpty()) {
            when (step % 4) {
                0, 2 -> {
                    pQueue.removeFirstOrNull()?.let(mixed::add)
                        ?: sQueue.removeFirstOrNull()?.let(mixed::add)
                        ?: tQueue.removeFirstOrNull()?.let(mixed::add)
                }
                1 -> {
                    sQueue.removeFirstOrNull()?.let(mixed::add)
                        ?: pQueue.removeFirstOrNull()?.let(mixed::add)
                        ?: tQueue.removeFirstOrNull()?.let(mixed::add)
                }
                else -> {
                    tQueue.removeFirstOrNull()?.let(mixed::add)
                        ?: pQueue.removeFirstOrNull()?.let(mixed::add)
                        ?: sQueue.removeFirstOrNull()?.let(mixed::add)
                }
            }
            step++
        }
        return enforceDiversitySpacing(mixed, minGap = minArtistGap)
    }

    /**
     * 轻量 MMR 多样性交错重排：
     * 优先级阶梯：
     * 0. 无歌手冲突 + 无封面冲突 + 不与上一首共享同一 styleIds + 异召回源；
     * 1. 无歌手冲突 + 无封面冲突 + 不与上一首共享同一 styleIds（允许同源）；
     * 2. 无歌手冲突 + 无封面冲突（允许同曲风，优先异源）；
     * 3. 仅无歌手冲突；
     * 4. 队首兜底。
     */
    internal fun enforceDiversitySpacing(
        candidates: List<ScoredCandidate>,
        minGap: Int
    ): List<Song> {
        if (candidates.size <= 2) return candidates.map { it.song }
        val remaining = ArrayList<ScoredCandidate>(candidates)
        val result = ArrayList<ScoredCandidate>(candidates.size)
        val recentArtistCounts = HashMap<String, Int>(minGap.coerceAtLeast(1) * 3)

        fun hasArtistConflict(cand: ScoredCandidate): Boolean {
            val artists = cand.artistsLower
            for (i in 0 until artists.size) {
                if ((recentArtistCounts[artists[i]] ?: 0) > 0) return true
            }
            return false
        }

        fun sharesAnyStyle(a: Set<String>, b: Set<String>): Boolean {
            if (a.isEmpty() || b.isEmpty()) return false
            val small = if (a.size <= b.size) a else b
            val large = if (a.size <= b.size) b else a
            for (sid in small) {
                if (sid in large) return true
            }
            return false
        }

        while (remaining.isNotEmpty()) {
            val prev = if (result.isNotEmpty()) result[result.size - 1] else null
            val prevCover = prev?.song?.coverUrl.orEmpty()
            val prevStyles = prev?.meta?.styleIds ?: emptySet()
            val prevSource = prev?.source

            var tier0BestIdx = -1
            var tier1AllowSameSrcIdx = -1
            var tier2AllowSameStyleDiffSrcIdx = -1
            var tier2AllowSameStyleIdx = -1
            var tier3ArtistOnlyIdx = -1

            for (i in 0 until remaining.size) {
                val cand = remaining[i]
                if (hasArtistConflict(cand)) continue
                if (tier3ArtistOnlyIdx < 0) tier3ArtistOnlyIdx = i

                val coverOk = prevCover.isBlank() || cand.song.coverUrl != prevCover
                if (!coverOk) continue

                if (tier2AllowSameStyleIdx < 0) tier2AllowSameStyleIdx = i
                val diffSource = prevSource == null || cand.source != prevSource
                if (diffSource && tier2AllowSameStyleDiffSrcIdx < 0) {
                    tier2AllowSameStyleDiffSrcIdx = i
                }

                val diffStyle = !sharesAnyStyle(cand.meta.styleIds, prevStyles)
                if (diffStyle) {
                    if (tier1AllowSameSrcIdx < 0) tier1AllowSameSrcIdx = i
                    if (diffSource) {
                        tier0BestIdx = i
                        break
                    }
                }
            }

            val chosenIdx = when {
                tier0BestIdx >= 0 -> tier0BestIdx
                tier1AllowSameSrcIdx >= 0 -> tier1AllowSameSrcIdx
                tier2AllowSameStyleDiffSrcIdx >= 0 -> tier2AllowSameStyleDiffSrcIdx
                tier2AllowSameStyleIdx >= 0 -> tier2AllowSameStyleIdx
                tier3ArtistOnlyIdx >= 0 -> tier3ArtistOnlyIdx
                else -> 0
            }
            val picked = remaining.removeAt(chosenIdx)
            result.add(picked)
            for (a in picked.artistsLower) {
                recentArtistCounts[a] = (recentArtistCounts[a] ?: 0) + 1
            }
            if (minGap > 0 && result.size > minGap) {
                val expired = result[result.size - 1 - minGap]
                for (a in expired.artistsLower) {
                    val nextCnt = (recentArtistCounts[a] ?: 0) - 1
                    if (nextCnt <= 0) recentArtistCounts.remove(a) else recentArtistCounts[a] = nextCnt
                }
            }
        }
        return ArrayList<Song>(result.size).apply {
            for (i in 0 until result.size) add(result[i].song)
        }
    }

    internal fun resolveEverydayStyleTagArg(
        mode: RecommendationMode,
        preference: StructuredListeningPreference,
        snapshot: TasteScoringSnapshot,
        batchIdx: Int
    ): String {
        val pureMusicBlocked = preference.weightFor(SongLangTag.INSTRUMENTAL) <= 0
        val djBlocked = preference.weightFor(SongLangTag.DJ) <= 0
        fun isBlockedGroup(tagId: String): Boolean =
            (tagId == "26" && pureMusicBlocked) || (tagId == "15" && djBlocked)

        if (mode == RecommendationMode.DISCOVERY) {
            val allowedGroups = discoveryStyleTagGroups
                .filterNot(::isBlockedGroup)
                .ifEmpty { listOf("9", "14", "12", "11") }

            val effectiveGroups = if (snapshot.styleAffinity.isNotEmpty() && allowedGroups.size > 3) {
                val topHabitualGroups = snapshot.styleAffinity.entries
                    .asSequence()
                    .filter { it.value > 0.0 }
                    .sortedByDescending { it.value }
                    .mapNotNull { (styleId, _) ->
                        StylePrefTag.fromId(styleId)?.everydayTagId?.takeIf { it.isNotBlank() && it in allowedGroups }
                    }
                    .distinct()
                    .take(2)
                    .toList()
                val filtered = allowedGroups.toMutableList()
                for (habitGroup in topHabitualGroups) {
                    if (filtered.size <= 3) break
                    filtered.remove(habitGroup)
                }
                filtered
            } else {
                allowedGroups
            }

            val safeBatch = batchIdx.coerceAtLeast(0)
            val g1 = effectiveGroups[safeBatch % effectiveGroups.size]
            val g2 = effectiveGroups[(safeBatch + 2) % effectiveGroups.size]
            return if (g1 == g2) g1 else "$g1,$g2"
        }

        val userStyleTags = preference.enabledStyleIds
            .mapNotNull { StylePrefTag.fromId(it)?.everydayTagId?.takeIf { id -> id.isNotBlank() } }
            .filterNot(::isBlockedGroup)
            .distinct()
        if (userStyleTags.isNotEmpty()) {
            return userStyleTags.take(2).joinToString(",")
        }

        val affinityStyleTags = snapshot.styleAffinity.entries
            .asSequence()
            .filter { it.value > 0.0 }
            .sortedByDescending { it.value }
            .mapNotNull { (styleId, _) ->
                StylePrefTag.fromId(styleId)?.everydayTagId?.takeIf { id -> id.isNotBlank() }
            }
            .filterNot(::isBlockedGroup)
            .distinct()
            .take(2)
            .toList()
        return affinityStyleTags.joinToString(",")
    }

    private suspend fun recallArtistDeepCuts(
        seeds: List<Song>,
        batchIdx: Int,
        musicRepo: MusicApiRepository
    ): List<Song> = coroutineScope {
        currentCoroutineContext().ensureActive()
        val artistIdByLower = LinkedHashMap<String, Pair<String, String>>()
        for (s in seeds) {
            val splitNames = PersonalTasteProfileRepository.splitNormalizedArtists(s.artist)
            val primaryArtistId = s.artistId.trim()
                .takeIf { it.isNotBlank() && it != "0" && !it.contains(",") }
                .orEmpty()
            splitNames.forEachIndexed { idx, name ->
                val lower = name.lowercase(Locale.ROOT)
                // 合唱曲目仅首位主歌手可绑定 s.artistId，合作歌手一律不套用主歌手 ID 而走名称精确检索
                val resolvedId = if (idx == 0) primaryArtistId else ""
                val prev = artistIdByLower[lower]
                if (prev == null || (prev.second.isEmpty() && resolvedId.isNotEmpty())) {
                    artistIdByLower[lower] = name to resolvedId
                }
            }
        }
        val artists = artistIdByLower.values.toList()
        if (artists.isEmpty()) return@coroutineScope emptyList()
        val safeBatch = batchIdx and Int.MAX_VALUE
        val chosen = (0 until minOf(3, artists.size)).map { i ->
            artists[(safeBatch * 3 + i) % artists.size]
        }
        val deepPage = (safeBatch % 3) + 2
        val lists = chosen.map { (name, artistId) ->
            async {
                currentCoroutineContext().ensureActive()
                val byId = if (artistId.isNotBlank() && artistId != "0") {
                    suspendRunCatching {
                        musicRepo.artistSongs(artistId, sort = if (safeBatch % 2 == 0) "new" else "hot", page = deepPage, pageSize = 15)
                    }.getOrDefault(emptyList())
                } else emptyList()
                if (byId.isNotEmpty()) {
                    byId
                } else {
                    currentCoroutineContext().ensureActive()
                    val searched = suspendRunCatching {
                        musicRepo.searchSongs(name, page = deepPage, pageSize = 15).songs
                    }.getOrDefault(emptyList())
                    val nameLower = name.lowercase(Locale.ROOT)
                    val exactMatches = searched.filter { song ->
                        PersonalTasteProfileRepository.splitNormalizedArtistsLower(song.artist).any { it == nameLower }
                    }
                    exactMatches.ifEmpty {
                        searched.filter { song ->
                            PersonalTasteProfileRepository.splitNormalizedArtistsLower(song.artist).any {
                                it.contains(nameLower) || nameLower.contains(it)
                            }
                        }
                    }
                }
            }
        }.map { it.await() }
        val merged = mutableListOf<Song>()
        val maxLen = lists.maxOfOrNull { it.size } ?: 0
        for (i in 0 until maxLen) {
            for (l in lists) if (i < l.size) merged.add(l[i])
        }
        merged
    }

    /**
     * 每日推荐硬屏蔽离线/兼容过滤工具：
     * - 线上「今日每日推荐」采用原貌完整展示策略（`HomeViewModel` 不执行端侧删歌，保持与云端及桌面端一致的完整推荐体验）；
     * - 本方法仅作离线工具与既有兼容能力保留：严格剔除权重 = 0（屏蔽）的语种/内容形态、黑名单歌曲/歌手以及无版权不可播条目，
     *   绝不改写历史日推快照，且全部命中拦截时严格返回空列表（绝不兜底放行）。
     */
    suspend fun filterDailyRecommendHardBlocked(
        songs: List<Song>,
        userId: String?,
        musicRepo: MusicApiRepository?,
        preferenceRepo: RecommendationPreferenceRepository,
        tagCache: SongTagMetadataCache
    ): List<Song> {
        if (songs.isEmpty()) return songs
        val playableSongs = songs.filterNot(::isUnplayableCandidate)
        if (playableSongs.isEmpty()) return emptyList()
        val pref = preferenceRepo.currentPreference(userId)
        val hasAnyHardBlock = pref.blockedCodes().isNotEmpty() ||
            pref.inactiveSingers.isNotEmpty() ||
            preferenceRepo.uiState.value.totalBlacklistCount > 0 ||
            LocalBlacklistFilter.hasAnyEntries()
        if (!hasAnyHardBlock) return playableSongs

        val metaMap = if (musicRepo != null) {
            suspendRunCatching {
                tagCache.enrichAndResolveBatch(playableSongs, musicRepo)
            }.getOrDefault(emptyMap())
        } else {
            emptyMap()
        }

        return playableSongs.filterNot { song ->
            val meta = metaMap[tagCache.songPrimaryKey(song)] ?: tagCache.resolveFast(song)
            preferenceRepo.isHardBlocked(song, meta, pref)
        }
    }
}
