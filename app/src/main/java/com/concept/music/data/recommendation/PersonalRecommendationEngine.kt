package com.concept.music.data.recommendation

import com.concept.music.data.kugou.LocalBlacklistFilter
import com.concept.music.data.kugou.MusicApiRepository
import com.concept.music.data.kugou.fetchUserListenRank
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
import com.concept.music.util.BoundedLruCache
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withPermit
import java.util.EnumSet
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt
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

    internal val batchCursor = AtomicInteger(0)
    internal val reasonBySongKey = BoundedLruCache<String, String>(320)

    fun reasonForSong(song: Song): String =
        reasonBySongKey[PersonalTasteProfileRepository.normalizeSongKey(song)].orEmpty()

    fun snapshotReasonsFor(songs: List<Song>): Map<String, String> {
        if (songs.isEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>(songs.size)
        for (s in songs) {
            val key = PersonalTasteProfileRepository.normalizeSongKey(s)
            val reason = reasonBySongKey[key]
            if (!reason.isNullOrBlank()) {
                out[key] = reason
            }
        }
        return out
    }

    // 酷狗官方实测 everyday_style_recommend 字母前缀 tag_info ID（platform=lite 实测校验）
    internal val discoveryStyleTagGroups = listOf(
        "S11", // 摇滚
        "S6",  // 爵士
        "S5",  // 民谣
        "S7",  // R&B
        "S3",  // 电子
        "S10", // ACG
        "S2",  // 国风
        "S20", // 纯音乐
        "S12", // 古典乐
        "S8",  // 乡村
        "S9"   // DJ（屏蔽 DJ 时自动剔除）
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
        FAMILIAR_REDISCOVERY(0.96),
        TARGETED_LANG_REC(0.92),
        RELATED_SEED_DIFFUSION(0.91)
    }

    internal data class RecallCandidate(
        val song: Song,
        val source: CandidateSource,
        val sourceRankRatio: Double = 1.0,
        val channelHitCount: Int = 1,
        val trackDedupeKey: String = "",
        val artistsLower: List<String>? = null,
        val channelLanguageHint: String = "",
        val channelStyleHint: String = "",
        val songKey: String = ""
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
        val trackDedupeKey: String = "",
        val isBoostedLanguage: Boolean = false,
        val matchedExplicitStyleIds: Set<String> = emptySet(),
        val banditBonus: Double = 0.0,
        val channelHitCount: Int = 1,
        val reasonLabel: String = "",
        val isCollected: Boolean = false,
        val isUnfamiliarLanguage: Boolean = false,
        val isUnfamiliarStyle: Boolean = false,
        val langAff: Double = 0.0
    )

    companion object {
        internal const val CONSENSUS_WEIGHT_STEP = 0.18
        internal const val CONSENSUS_MAX_EXTRA_HITS = 3
        internal const val EXPLICIT_STYLE_PRIMARY_BOOST = 0.55
        internal const val EXPLICIT_STYLE_EXTRA_BOOST = 0.12
        const val DISCOVERY_BOOSTED_QUOTA_RATIO = 0.50
        const val BALANCED_BOOSTED_QUOTA_RATIO = 0.30
        const val FAMILIAR_BOOSTED_QUOTA_RATIO = 0.20
        // 已收藏歌曲总占比上限（覆盖本地熟歌池与云端通道返回的全部已收藏曲目）
        const val FAMILIAR_COLLECTED_QUOTA_RATIO = 0.20
        const val BALANCED_COLLECTED_QUOTA_RATIO = 0.10
        // 尝鲜模式在无显式「加大」语种时的不常听语种与不常听曲风保底占比
        const val DISCOVERY_UNFAMILIAR_LANG_QUOTA_RATIO = 0.35
        const val DISCOVERY_UNFAMILIAR_STYLE_FLOOR_RATIO = 0.20

        internal val EVERYDAY_TAG_TO_STYLE_ID: Map<String, String> = mapOf(
            "S11" to StylePrefTag.ROCK.id,
            "S6" to StylePrefTag.JAZZ.id,
            "S5" to StylePrefTag.FOLK.id,
            "S7" to StylePrefTag.RNB.id,
            "S3" to StylePrefTag.ELECTRONIC.id,
            "S10" to StylePrefTag.ACG.id,
            "S2" to StylePrefTag.GUOFENG.id,
            "S20" to StylePrefTag.PURE_MUSIC.id,
            "S12" to StylePrefTag.CLASSICAL.id,
            "S8" to StylePrefTag.COUNTRY.id,
            "S9" to StylePrefTag.DJ.id
        )

        internal fun resolveDiscoveryExploreLanguageCodes(
    preference: StructuredListeningPreference,
    snapshot: TasteScoringSnapshot,
    batchIdx: Int,
    maxCount: Int = 2,
    excludeCodes: Set<String> = emptySet()
): List<String> =
            resolveDiscoveryExploreLanguageCodesHelper(preference, snapshot, batchIdx, maxCount, excludeCodes)

        internal fun collectUnfamiliarLanguageSet(
    preference: StructuredListeningPreference,
    snapshot: TasteScoringSnapshot
): Set<String> =
            collectUnfamiliarLanguageSetHelper(preference, snapshot)

        internal fun sampleGamma(shape: Double, random: Random): Double =
            sampleGammaHelper(shape, random)

        internal fun sampleBeta(alpha: Double, beta: Double, random: Random = Random.Default): Double =
            sampleBetaHelper(alpha, beta, random)

        internal fun allocateBoostedLanguageQuotas(
    boostedLangCodes: List<String>,
    availableByLang: Map<String, Int>,
    totalQuota: Int,
    mode: RecommendationMode,
    preference: StructuredListeningPreference,
    snapshot: TasteScoringSnapshot,
    sampledLangBandit: Map<String, Double> = emptyMap()
): Map<String, Int> =
            allocateBoostedLanguageQuotasHelper(boostedLangCodes, availableByLang, totalQuota, mode, preference, snapshot, sampledLangBandit)

        internal fun buildReasonLabel(
    mode: RecommendationMode,
    meta: SongTagMeta,
    source: CandidateSource,
    isFamiliarRediscovery: Boolean,
    isReducedLanguageProbe: Boolean,
    isBoostedLanguage: Boolean,
    isHabitualArtist: Boolean,
    matchedExplicitStyleIds: Set<String>,
    langAff: Double,
    banditBonus: Double,
    channelHitCount: Int
): String =
            buildReasonLabelHelper(mode, meta, source, isFamiliarRediscovery, isReducedLanguageProbe, isBoostedLanguage, isHabitualArtist, matchedExplicitStyleIds, langAff, banditBonus, channelHitCount)

        internal fun isShortSnippetTrack(song: Song): Boolean =
            isShortSnippetTrackHelper(song)

        internal fun computeSourceRankRatio(localIdx: Int, channelSize: Int): Double =
            computeSourceRankRatioHelper(localIdx, channelSize)

        internal fun isUnplayableCandidate(song: Song): Boolean =
            isUnplayableCandidateHelper(song)

        internal fun normalizeTrackTitleForDedupe(rawTitle: String): String =
            normalizeTrackTitleForDedupeHelper(rawTitle)

        internal fun normalizeTrackDedupeKey(song: Song, artistsLower: List<String>? = null): String =
            normalizeTrackDedupeKeyHelper(song, artistsLower)

        internal fun trackVariantBucket(song: Song): Int =
            trackVariantBucketHelper(song)

        internal fun filterSafePlayableSongs(
            enriched: List<Song>,
            backupEnriched: List<Song> = emptyList(),
            targetSize: Int = enriched.size,
            isHardBlockedFn: (Song) -> Boolean = { false },
            hardExcludeSongKeys: Set<String> = emptySet(),
            hardExcludeTrackKeys: Set<String> = emptySet()
        ): List<Song> = filterSafePlayableSongsHelper(
            enriched, backupEnriched, targetSize, isHardBlockedFn, hardExcludeSongKeys, hardExcludeTrackKeys
        )
    }

    internal fun propagateEnrichedReasons(before: List<Song>, after: List<Song>) {
        if (before.isEmpty() || after.isEmpty()) return
        val byId = HashMap<String, String>(before.size * 2)
        val byAudioId = HashMap<Long, String>(before.size * 2)
        val byHash = HashMap<String, String>(before.size * 2)
        val byTrackKey = HashMap<String, String>(before.size * 2)
        fun forEachHashLower(s: Song, action: (String) -> Unit) {
            if (s.hash.isNotBlank()) action(s.hash.trim().lowercase(Locale.ROOT))
            if (s.hashHiRes.isNotBlank()) action(s.hashHiRes.trim().lowercase(Locale.ROOT))
            if (s.hashFlac.isNotBlank()) action(s.hashFlac.trim().lowercase(Locale.ROOT))
            if (s.hash320.isNotBlank()) action(s.hash320.trim().lowercase(Locale.ROOT))
            if (s.hash128.isNotBlank()) action(s.hash128.trim().lowercase(Locale.ROOT))
        }
        for (s in before) {
            val r = reasonBySongKey[PersonalTasteProfileRepository.normalizeSongKey(s)] ?: continue
            if (r.isBlank()) continue
            if (s.id.isNotBlank()) byId[s.id] = r
            if (s.albumAudioId > 0L) byAudioId[s.albumAudioId] = r
            if (s.audioId > 0L) byAudioId[s.audioId] = r
            forEachHashLower(s) { h -> byHash[h] = r }
            val tk = normalizeTrackDedupeKey(s)
            if (tk.isNotEmpty()) byTrackKey[tk] = r
        }
        if (byId.isEmpty() && byAudioId.isEmpty() && byHash.isEmpty() && byTrackKey.isEmpty()) return
        for (s in after) {
            val newKey = PersonalTasteProfileRepository.normalizeSongKey(s)
            if (!reasonBySongKey[newKey].isNullOrBlank()) continue
            var matched: String? = (if (s.id.isNotBlank()) byId[s.id] else null)
                ?: (if (s.albumAudioId > 0L) byAudioId[s.albumAudioId] else null)
                ?: (if (s.audioId > 0L) byAudioId[s.audioId] else null)
            if (matched == null) {
                forEachHashLower(s) { h -> if (matched == null) matched = byHash[h] }
            }
            if (matched == null) {
                val tk = normalizeTrackDedupeKey(s)
                if (tk.isNotEmpty()) matched = byTrackKey[tk]
            }
            if (!matched.isNullOrBlank()) {
                reasonBySongKey[newKey] = matched!!
            }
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

    internal data class TargetedChannelOutput(
        val langCode: String,
        val styleHint: String,
        val songs: List<Song>
    )

    /**
     * 为用户显式「加大（weight > 50）」的语种动态轮换并发挂载 2 路官方轻量定向召回：
     * 轮换池涵盖：官方精选语种电台 (`fmSongs`)、官方风格日推 (`everyday_style_recommend` 字母 ID)、
     * 官方类目精选歌单 (`top_playlist withsong=1` 零二次请求)、官方语种榜单 (`rankSongs`)。
     */
    internal suspend fun recallTargetedLanguageBatch(
        langCode: String,
        mode: RecommendationMode,
        batchIdx: Int,
        enabledStyleIds: Set<String>,
        musicRepo: MusicApiRepository
    ): List<TargetedChannelOutput> = coroutineScope {
        val tag = SongLangTag.fromCode(langCode) ?: return@coroutineScope emptyList()
        val acgEnabled = StylePrefTag.ACG.id in enabledStyleIds
        val slots = ArrayList<suspend () -> TargetedChannelOutput>(4)

        // 通道 A：官方纯净语种电台（熟悉模式优先经典台；日语 + ACG 偏好融入二次元电台）
        val fmChannels = buildList {
            if (mode == RecommendationMode.FAMILIAR) {
                val classics = tag.curatedFmChannelIds.filter { it.endsWith("_classic") }
                addAll(classics)
                addAll(tag.curatedFmChannelIds.filterNot { it in classics })
            } else {
                addAll(tag.curatedFmChannelIds)
            }
            if (tag == SongLangTag.JAPANESE && acgEnabled && "anime_hot" !in this) {
                add("anime_hot")
            }
        }
        if (fmChannels.isNotEmpty()) {
            val ch = fmChannels[batchIdx % fmChannels.size]
            val styleHint = if (ch == "acg" || ch == "anime_hot") StylePrefTag.ACG.id else ""
            slots.add {
                val songs = suspendRunCatching {
                    musicRepo.fmSongs(channelId = ch, size = 26, forceNextBatch = true)
                }.getOrDefault(emptyList())
                TargetedChannelOutput(langCode, styleHint, songs)
            }
        }

        // 通道 B：官方风格日推（实测字母前缀 S17/L3、S16/L4、S10 等）
        val styleTags = buildList {
            if (mode == RecommendationMode.FAMILIAR && tag.everydayTagIds.size > 1) {
                add(tag.everydayTagIds[1])
                add(tag.everydayTagIds[0])
            } else {
                addAll(tag.everydayTagIds)
            }
            if (tag == SongLangTag.JAPANESE && acgEnabled) {
                add(StylePrefTag.ACG.everydayTagId)
            }
        }
        if (styleTags.isNotEmpty()) {
            val tagArg = styleTags[batchIdx % styleTags.size]
            val styleHint = if (tagArg == StylePrefTag.ACG.everydayTagId) StylePrefTag.ACG.id else ""
            slots.add {
                val songs = suspendRunCatching {
                    musicRepo.recallEverydayStyleSongs(tagArg)
                }.getOrDefault(emptyList())
                TargetedChannelOutput(langCode, styleHint, songs)
            }
        }

        // 通道 C：官方类目精选歌单（withsong=1 内嵌曲目零二次请求，每次刷新推进页码防重）
        if (tag.playlistCategoryId > 0) {
            val page = (batchIdx % 6) + 1
            slots.add {
                val songs = suspendRunCatching {
                    musicRepo.recallOfficialCategoryPlaylistSongs(tag.playlistCategoryId, page = page)
                }.getOrDefault(emptyList())
                TargetedChannelOutput(langCode, "", songs.take(36))
            }
        }

        // 通道 D：官方语种热榜 / 新歌榜 / 公信榜 / Melon 榜 / ACG 榜（深入 1..4 页提升连续刷新不重样深度）
        if (tag.officialRankIds.isNotEmpty()) {
            val rankId = tag.officialRankIds[batchIdx % tag.officialRankIds.size]
            val page = ((batchIdx / tag.officialRankIds.size.coerceAtLeast(1)) % 4) + 1
            val styleHint = if (rankId == 33162) StylePrefTag.ACG.id else ""
            slots.add {
                val songs = suspendRunCatching {
                    musicRepo.rankSongs(rankId = rankId, page = page, pageSize = 30)
                }.getOrDefault(emptyList())
                TargetedChannelOutput(langCode, styleHint, songs)
            }
        }

        if (slots.isEmpty()) return@coroutineScope emptyList()
        val chosenIndices = if (slots.size <= 2) {
            slots.indices.toList()
        } else {
            val first = batchIdx % slots.size
            val second = (batchIdx + 1) % slots.size
            listOf(first, second)
        }
        chosenIndices.map { idx -> async { slots[idx]() } }.awaitAll()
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
        extraExcludeTrackKeys: Set<String> = emptySet(),
        sessionExcludeKeys: Set<String> = emptySet(),
        sessionExcludeTrackKeys: Set<String> = emptySet(),
        contextAnchorSong: Song? = null,
        markShownImmediately: Boolean = true,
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

        // 若本地长期画像尚为空且用户未主动执行过「重置口味记录」（换机/新号冷启动），补充拉取云端最近播放 + 听歌排行作为种子底色；
        // 若用户已主动重置，严禁重新引入重置前的旧云端历史种子。
        val effectiveSeeds = when {
            snapshot.topTasteSeeds.isNotEmpty() -> snapshot.topTasteSeeds
            snapshot.isTasteResetClean -> emptyList()
            else -> {
                val recentDef = async {
                    suspendRunCatching { musicRepo.latestListenSongs(pageSize = 30) }.getOrDefault(emptyList())
                }
                val rankDef = async {
                    suspendRunCatching { musicRepo.fetchUserListenRank(type = 0).map { it.song }.take(20) }
                        .getOrDefault(emptyList())
                }
                (rankDef.await() + recentDef.await()).distinctBy {
                    PersonalTasteProfileRepository.normalizeSongKey(it)
                }
            }
        }
        val rotatedSeeds = if (effectiveSeeds.isNotEmpty()) {
            val offset = (batchIdx * 7) % effectiveSeeds.size
            (effectiveSeeds.drop(offset) + effectiveSeeds.take(offset)).take(12)
        } else emptyList()

        // 优先挑选低历史亲和的「加大」语种（最多并发 4 个语种，防止极端全开时请求风暴）
        val boostedLangCodes = preference.boostedLanguageCodes()
            .sortedBy { snapshot.languageAffinity[it] ?: 0.0 }
            .take(4)

        // 尝鲜模式自动补充「不常听的未屏蔽/未降权人声语种」定向探索通道，即使未手动加大语种也能带来跨语种新鲜感
        val discoveryAutoExploreLangs = if (mode == RecommendationMode.DISCOVERY) {
            val extraCount = when {
                boostedLangCodes.isEmpty() -> 2
                boostedLangCodes.size <= 3 -> 1
                else -> 0
            }
            resolveDiscoveryExploreLanguageCodes(
                preference = preference,
                snapshot = snapshot,
                batchIdx = batchIdx,
                maxCount = extraCount,
                excludeCodes = boostedLangCodes.toSet()
            )
        } else {
            emptyList()
        }
        val recallLangCodes = (boostedLangCodes + discoveryAutoExploreLangs).distinct()

        // 跨语种相似扩散种子（即使在尝鲜模式下，也允许基于用户仅有的少听/加大语种红心或完播曲做 1-hop 相似扩散）
        val boostedUserSeeds = buildList {
            if (boostedLangCodes.isNotEmpty() && snapshot.boostedLanguageSeeds.isNotEmpty()) {
                var round = 0
                while (size < 6 && round < 6) {
                    var addedAny = false
                    for (code in boostedLangCodes) {
                        val list = snapshot.boostedLanguageSeeds[code].orEmpty()
                        if (round < list.size) {
                            add(list[round])
                            addedAny = true
                            if (size >= 6) break
                        }
                    }
                    if (!addedAny) break
                    round++
                }
            }
        }

        // 1. 模式感知多路并发召回（通过 Semaphore(4) 温和限流，确保为起播 /v6/priv_url 保留 gateway.kugou.com 8 并发池的快速槽位）
        val recallLimiter = kotlinx.coroutines.sync.Semaphore(permits = 4)
        val pfmAnchor = resolvePersonalFmPrimaryAnchor(mode, contextAnchorSong, rotatedSeeds)
        val pfmDef1 = async {
            recallLimiter.withPermit {
                suspendRunCatching {
                    musicRepo.recallPersonalFmStream(
                        mode = mode,
                        anchorSong = pfmAnchor,
                        batchIdx = batchIdx,
                        subIdx = 0
                    )
                }.getOrDefault(emptyList())
            }
        }
        val pfmDef2 = async {
            recallLimiter.withPermit {
                suspendRunCatching {
                    musicRepo.recallPersonalFmStream(
                        mode = mode,
                        anchorSong = if (mode == RecommendationMode.DISCOVERY) null else rotatedSeeds.getOrNull(3),
                        batchIdx = batchIdx,
                        subIdx = 1
                    )
                }.getOrDefault(emptyList())
            }
        }
        val cfDef = async {
            if (mode == RecommendationMode.DISCOVERY || rotatedSeeds.isEmpty()) return@async emptyList<Song>()
            recallLimiter.withPermit {
                suspendRunCatching { musicRepo.recallAiSeedRecommend(rotatedSeeds) }.getOrDefault(emptyList())
            }
        }
        val relatedDiffusionDef = async {
            if (boostedUserSeeds.isEmpty()) return@async emptyList<Song>()
            recallLimiter.withPermit {
                suspendRunCatching { musicRepo.recallAiSeedRecommend(boostedUserSeeds) }.getOrDefault(emptyList())
            }
        }
        val conceptAiDef = async {
            val page = if (mode == RecommendationMode.DISCOVERY) ((batchIdx % 10) + 1) else ((batchIdx % 8) + 1)
            recallLimiter.withPermit {
                suspendRunCatching { musicRepo.recallConceptAiSongs(page = page) }.getOrDefault(emptyList())
            }
        }
        val youthCardDef = async {
            val cardId = when (mode) {
                RecommendationMode.FAMILIAR -> if (batchIdx % 2 == 0) 3001 else 3014
                RecommendationMode.DISCOVERY -> if (batchIdx % 2 == 0) 3004 else 3005
                RecommendationMode.BALANCED -> when (batchIdx % 3) {
                    0 -> 3001
                    1 -> 3004
                    else -> 3005
                }
            }
            recallLimiter.withPermit {
                suspendRunCatching { musicRepo.fetchYouthSingleCardRecommend(cardId = cardId, pageSize = 30) }.getOrDefault(emptyList())
            }
        }
        val youthBlindBoxDef = async {
            if (mode == RecommendationMode.FAMILIAR) return@async emptyList<Song>()
            recallLimiter.withPermit {
                suspendRunCatching { musicRepo.fetchYouthTagCardRecommend() }.getOrDefault(emptyList())
            }
        }
        val legacySingleCardDef = async {
            val cardId = when (mode) {
                RecommendationMode.FAMILIAR -> "1"
                RecommendationMode.DISCOVERY -> "4" // 小众宝藏佳作（对齐 top_card.js）
                RecommendationMode.BALANCED -> ((batchIdx % 3) + 1).toString()
            }
            recallLimiter.withPermit {
                suspendRunCatching {
                    musicRepo.recallLegacySingleCard(
                        cardId = cardId,
                        seedSongs = if (mode == RecommendationMode.DISCOVERY) emptyList() else rotatedSeeds.take(6)
                    )
                }.getOrDefault(emptyList())
            }
        }
        val primaryStyleTagArg = resolveEverydayStyleTagArg(mode, preference, snapshot, batchIdx)
        val styleDef = async {
            recallLimiter.withPermit {
                suspendRunCatching { musicRepo.recallEverydayStyleSongs(primaryStyleTagArg) }.getOrDefault(emptyList())
            }
        }
        // 尝鲜模式额外挂载 1 路不常听曲风探索通道（避开高频舒适区，附带 styleHint 便于精排识别新鲜流派）
        val discoveryExtraStylePair = if (mode == RecommendationMode.DISCOVERY) {
            resolveDiscoveryUnfamiliarStyleArg(preference, snapshot, batchIdx, primaryStyleTagArg)
        } else null
        val discoveryExtraStyleDef = async {
            val tagArg = discoveryExtraStylePair?.first ?: return@async emptyList<Song>()
            recallLimiter.withPermit {
                suspendRunCatching { musicRepo.recallEverydayStyleSongs(tagArg) }.getOrDefault(emptyList())
            }
        }
        val artistDeepCutDef = async {
            if (mode == RecommendationMode.DISCOVERY) return@async emptyList<Song>()
            recallLimiter.withPermit {
                recallArtistDeepCuts(rotatedSeeds, batchIdx, musicRepo)
            }
        }
        val targetedLangDefs = recallLangCodes.mapIndexed { langIdx, langCode ->
            async {
                recallLimiter.withPermit {
                    recallTargetedLanguageBatch(
                        langCode = langCode,
                        mode = mode,
                        batchIdx = batchIdx + langIdx,
                        enabledStyleIds = preference.enabledStyleIds,
                        musicRepo = musicRepo
                    )
                }
            }
        }

        // 2. 分通道局部相对排名归一化 + 多路共识累计 + 同曲异版去重
        val aggregator = RecallCandidateAggregator(expectedSize = 300)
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
        val primaryStyleHint = primaryStyleTagArg.split(",")
            .firstOrNull()?.let { EVERYDAY_TAG_TO_STYLE_ID[it.trim()] }.orEmpty()
        aggregator.addChannel(styleDef.await(), CandidateSource.STYLE_REC, channelIndex = 7, channelStyleHint = primaryStyleHint)
        aggregator.addChannel(artistDeepCutDef.await(), CandidateSource.ARTIST_DEEP_CUT, channelIndex = 8)

        // 本地久违熟歌池（仅熟悉 / 平衡模式注入，且受重置水位线与收藏总占比严格约束）
        if (mode != RecommendationMode.DISCOVERY && snapshot.familiarRediscoveryCandidates.isNotEmpty()) {
            aggregator.addChannel(
                snapshot.familiarRediscoveryCandidates,
                CandidateSource.FAMILIAR_REDISCOVERY,
                channelIndex = 9
            )
        }

        var nextChannelIdx = 10
        val extraStyleSongs = discoveryExtraStyleDef.await()
        if (extraStyleSongs.isNotEmpty()) {
            aggregator.addChannel(
                songs = extraStyleSongs,
                source = CandidateSource.STYLE_REC,
                channelIndex = nextChannelIdx++,
                channelStyleHint = discoveryExtraStylePair?.second.orEmpty()
            )
        }
        val singleBoostedHint = if (boostedLangCodes.size == 1) boostedLangCodes.first() else ""
        val relatedFromUser = relatedDiffusionDef.await()
        if (relatedFromUser.isNotEmpty()) {
            aggregator.addChannel(
                songs = relatedFromUser,
                source = CandidateSource.RELATED_SEED_DIFFUSION,
                channelIndex = nextChannelIdx++,
                channelLanguageHint = singleBoostedHint
            )
        }

        val targetedOutputs = targetedLangDefs.awaitAll().flatten()
        val targetedSeedPool = ArrayList<Song>(8)
        var totalTargetedCount = 0
        for (out in targetedOutputs) {
            if (out.songs.isEmpty()) continue
            totalTargetedCount += out.songs.size
            aggregator.addChannel(
                songs = out.songs,
                source = CandidateSource.TARGETED_LANG_REC,
                channelIndex = nextChannelIdx++,
                channelLanguageHint = out.langCode,
                channelStyleHint = out.styleHint
            )
            if (targetedSeedPool.size < 8) {
                out.songs.firstOrNull { it.albumAudioId > 0L || it.audioId > 0L }?.let(targetedSeedPool::add)
                out.songs.getOrNull(3)?.takeIf { it.albumAudioId > 0L || it.audioId > 0L }?.let(targetedSeedPool::add)
            }
        }

        // 若用户尚无任何加大语种历史种子且定向召回偏少，则以高热定向曲目做一次轻量 1-hop 相似扩散补厚候选池
        if (mode == RecommendationMode.DISCOVERY &&
            boostedUserSeeds.isEmpty() &&
            boostedLangCodes.isNotEmpty() &&
            totalTargetedCount in 1..44 &&
            targetedSeedPool.size >= 2
        ) {
            val expanded = suspendRunCatching {
                musicRepo.recallAiSeedRecommend(targetedSeedPool.take(5))
            }.getOrDefault(emptyList())
            if (expanded.isNotEmpty()) {
                aggregator.addChannel(
                    songs = expanded,
                    source = CandidateSource.RELATED_SEED_DIFFUSION,
                    channelIndex = nextChannelIdx++,
                    channelLanguageHint = singleBoostedHint
                )
            }
        }

        // 连续多次「换一批」导致未展示新歌不足 targetSize 时，自动推进一轮轻量深度翻页补拉，保障每次刷新 0 重样且满批
        val preCheckStrictKeys = HashSet<String>(
            (extraExcludeKeys.size + sessionExcludeKeys.size + snapshot.cooldownSongKeys.size) * 2
        ).apply {
            addAll(extraExcludeKeys)
            addAll(sessionExcludeKeys)
            addAll(snapshot.cooldownSongKeys)
        }
        val preCheckStrictTrackKeys = HashSet<String>((extraExcludeTrackKeys.size + sessionExcludeTrackKeys.size) * 2).apply {
            addAll(extraExcludeTrackKeys)
            addAll(sessionExcludeTrackKeys)
        }
        val initialBuilt = aggregator.build()
        val unshownCount = initialBuilt.count { rc ->
            if (isUnplayableCandidate(rc.song)) return@count false
            val sk = PersonalTasteProfileRepository.normalizeSongKey(rc.song)
            val tk = rc.trackDedupeKey.ifEmpty { normalizeTrackDedupeKey(rc.song, rc.artistsLower) }
            val isExcluded = sk in preCheckStrictKeys || (tk.isNotEmpty() && tk in preCheckStrictTrackKeys)
            val isCollectedInDiscovery = mode == RecommendationMode.DISCOVERY && (
                rc.song.isFavorite || sk in snapshot.collectedSongKeys ||
                    (tk.isNotEmpty() && tk in snapshot.collectedTrackKeys)
                )
            !isExcluded && !isCollectedInDiscovery
        }
        val dedupedCandidates = if (unshownCount < targetSize + 6 && isAccountUnchanged()) {
            val deepIdx = batchIdx + 1
            val fallbackLang = recallLangCodes.firstOrNull()
                ?: resolveDiscoveryExploreLanguageCodes(preference, snapshot, deepIdx, maxCount = 1).firstOrNull()
                ?: SongLangTag.languageTags.firstOrNull { preference.weightFor(it) > 0 }?.code
            val extraPfmDef = async {
                suspendRunCatching {
                    musicRepo.recallPersonalFmStream(
                        mode = mode,
                        anchorSong = if (mode == RecommendationMode.DISCOVERY) null else rotatedSeeds.getOrNull(5),
                        batchIdx = deepIdx,
                        subIdx = 2
                    )
                }.getOrDefault(emptyList())
            }
            val extraAiDef = async {
                val deepPage = ((deepIdx + 3) % 12) + 1
                suspendRunCatching { musicRepo.recallConceptAiSongs(page = deepPage) }.getOrDefault(emptyList())
            }
            val extraLangDef = async {
                if (fallbackLang.isNullOrBlank()) emptyList()
                else recallTargetedLanguageBatch(fallbackLang, mode, deepIdx + 2, preference.enabledStyleIds, musicRepo)
            }
            val extraAltStyleTag = resolveEverydayStyleTagArg(mode, preference, snapshot, deepIdx + 2)
            val extraAltStyleDef = async {
                if (extraAltStyleTag.isBlank()) emptyList()
                else suspendRunCatching { musicRepo.recallEverydayStyleSongs(extraAltStyleTag) }.getOrDefault(emptyList())
            }
            aggregator.addChannel(extraPfmDef.await(), CandidateSource.PERSONAL_FM, channelIndex = nextChannelIdx++)
            aggregator.addChannel(extraAiDef.await(), CandidateSource.CONCEPT_AI, channelIndex = nextChannelIdx++)
            aggregator.addChannel(extraAltStyleDef.await(), CandidateSource.STYLE_REC, channelIndex = nextChannelIdx++)
            for (out in extraLangDef.await()) {
                if (out.songs.isNotEmpty()) {
                    aggregator.addChannel(
                        songs = out.songs,
                        source = CandidateSource.TARGETED_LANG_REC,
                        channelIndex = nextChannelIdx++,
                        channelLanguageHint = out.langCode,
                        channelStyleHint = out.styleHint
                    )
                }
            }
            aggregator.build()
        } else {
            initialBuilt
        }

        currentCoroutineContext().ensureActive()
        if (!isAccountUnchanged()) return@coroutineScope emptyList()
        val uniqueSongs = ArrayList<Song>(dedupedCandidates.size)
        val channelLanguageHints = HashMap<String, String>()
        val channelStyleHints = HashMap<String, String>()
        val prioritySongKeys = HashSet<String>()
        for (rc in dedupedCandidates) {
            uniqueSongs.add(rc.song)
            val pk = tagCache.songPrimaryKey(rc.song)
            if (rc.channelLanguageHint.isNotEmpty()) {
                channelLanguageHints[pk] = rc.channelLanguageHint
            }
            if (rc.channelStyleHint.isNotEmpty()) {
                channelStyleHints[pk] = rc.channelStyleHint
            }
            if (rc.source == CandidateSource.TARGETED_LANG_REC || rc.source == CandidateSource.RELATED_SEED_DIFFUSION) {
                prioritySongKeys.add(pk)
            }
        }

        val metaByPrimaryKey = tagCache.enrichAndResolveBatch(
            songs = uniqueSongs,
            musicRepo = musicRepo,
            channelLanguageHints = channelLanguageHints,
            prioritySongKeys = prioritySongKeys
        )
        val metaResolver: (Song) -> SongTagMeta = { s ->
            val pk = tagCache.songPrimaryKey(s)
            val base = metaByPrimaryKey[pk] ?: tagCache.resolveFast(s, channelLanguageHint = channelLanguageHints[pk].orEmpty())
            val styleHint = channelStyleHints[pk]
            if (!styleHint.isNullOrEmpty() && styleHint !in base.styleIds) {
                base.copy(styleIds = base.styleIds + styleHint)
            } else {
                base
            }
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
            extraExcludeTrackKeys = extraExcludeTrackKeys,
            sessionExcludeKeys = sessionExcludeKeys,
            sessionExcludeTrackKeys = sessionExcludeTrackKeys,
            random = random
        )

        val enriched = suspendRunCatching { musicRepo.enrichSongsPrivilegeLite(selected) }.getOrDefault(selected)
        propagateEnrichedReasons(selected, enriched)
        val isHardBlockedCheck: (Song) -> Boolean = { song ->
            preferenceRepo.isHardBlocked(song, metaResolver(song), preference)
        }

        // 二次安全核查硬屏蔽、刷新防重并过滤无版权/不可播条目；若数量不足 targetSize，则从剩余安全候选补位，绝不对黑名单/屏蔽/无版权兜底放行
        val safePrimary = filterSafePlayableSongs(
            enriched = enriched,
            backupEnriched = emptyList(),
            targetSize = targetSize,
            isHardBlockedFn = isHardBlockedCheck,
            hardExcludeSongKeys = extraExcludeKeys,
            hardExcludeTrackKeys = extraExcludeTrackKeys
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
                    extraExcludeTrackKeys = extraExcludeTrackKeys + usedTrackKeys,
                    sessionExcludeKeys = sessionExcludeKeys,
                    sessionExcludeTrackKeys = sessionExcludeTrackKeys,
                    random = random
                )
            } else {
                emptyList()
            }
            val backupEnriched = if (backupSelected.isNotEmpty()) {
                currentCoroutineContext().ensureActive()
                if (!isAccountUnchanged()) return@coroutineScope emptyList()
                suspendRunCatching { musicRepo.enrichSongsPrivilegeLite(backupSelected) }.getOrDefault(backupSelected)
                    .also { propagateEnrichedReasons(backupSelected, it) }
            } else {
                emptyList()
            }
            filterSafePlayableSongs(
                enriched = enriched,
                backupEnriched = backupEnriched,
                targetSize = targetSize,
                isHardBlockedFn = isHardBlockedCheck,
                hardExcludeSongKeys = extraExcludeKeys,
                hardExcludeTrackKeys = extraExcludeTrackKeys
            )
        }

        if (!isAccountUnchanged()) return@coroutineScope emptyList()
        if (markShownImmediately && finalSafe.isNotEmpty()) {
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
            aggregator.addOne(song, source, rankRatio, 1L shl ord)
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
        extraExcludeTrackKeys: Set<String> = emptySet(),
        sessionExcludeKeys: Set<String> = emptySet(),
        sessionExcludeTrackKeys: Set<String> = emptySet(),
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
        val hasCollectedKeys = snapshot.collectedSongKeys.isNotEmpty()
        val hasCollectedTrackKeys = snapshot.collectedTrackKeys.isNotEmpty()
        val reducedLangCodes = preference.reducedLanguageCodes()
        val boostedLangCodes = preference.boostedLanguageCodes()
        val boostedLangSet = if (boostedLangCodes.isEmpty()) emptySet() else boostedLangCodes.toHashSet()
        val hasBoostedLangs = boostedLangSet.isNotEmpty()
        val unfamiliarLangSet = if (mode == RecommendationMode.DISCOVERY) {
            collectUnfamiliarLanguageSet(preference, snapshot)
        } else {
            emptySet()
        }
        val hasUnfamiliarLangs = unfamiliarLangSet.isNotEmpty()
        val enabledStyles = preference.enabledStyleIds
        val hasEnabledStyles = enabledStyles.isNotEmpty()

        // 每批次对每个语种/曲风臂执行一次 Beta 折扣汤普森采样（理论严格且 O(|arms|) 零热循环开销）
        val sampledLangBandit = if (snapshot.banditArmParams.isEmpty()) {
            emptyMap()
        } else {
            HashMap<String, Double>(8).apply {
                for ((fk, pair) in snapshot.banditArmParams) {
                    if (fk.startsWith("lang:")) {
                        put(fk.substring(5), sampleBeta(pair.first, pair.second, random))
                    }
                }
            }
        }
        val sampledStyleBandit = if (snapshot.banditArmParams.isEmpty()) {
            emptyMap()
        } else {
            HashMap<String, Double>(16).apply {
                for ((fk, pair) in snapshot.banditArmParams) {
                    if (fk.startsWith("style:")) {
                        put(fk.substring(6), sampleBeta(pair.first, pair.second, random))
                    }
                }
            }
        }
        val hasLangBandit = sampledLangBandit.isNotEmpty()
        val hasStyleBandit = sampledStyleBandit.isNotEmpty()
        val banditScale = when (mode) {
            RecommendationMode.DISCOVERY -> 0.42
            RecommendationMode.BALANCED -> 0.24
            RecommendationMode.FAMILIAR -> 0.10
        }

        val inactiveSingersLower = if (preference.inactiveSingers.isEmpty()) {
            emptySet()
        } else {
            preference.inactiveSingers.map { it.lowercase(Locale.ROOT) }.toHashSet()
        }
        val hasMultiArtistInactive = inactiveSingersLower.any { s ->
            s.indexOf('/') >= 0 || s.indexOf('、') >= 0 || s.indexOf(',') >= 0 || s.indexOf('&') >= 0 || s.indexOf('，') >= 0
        }
        val strictExcludedKeys = HashSet<String>(
            (snapshot.cooldownSongKeys.size + snapshot.recentlyPlayed7dKeys.size + extraExcludeKeys.size + sessionExcludeKeys.size) * 2
        ).apply {
            addAll(snapshot.cooldownSongKeys)
            addAll(snapshot.recentlyPlayed7dKeys)
            addAll(extraExcludeKeys)
            addAll(sessionExcludeKeys)
        }
        val hasHardTrackExclude = extraExcludeTrackKeys.isNotEmpty()
        val hasSessionTrackExclude = sessionExcludeTrackKeys.isNotEmpty()
        val hasSessionKeyExclude = sessionExcludeKeys.isNotEmpty()

        val scoredStrict = ArrayList<ScoredCandidate>(candidates.size)
        val scoredRelaxedCooldown = ArrayList<ScoredCandidate>()
        val scoredRelaxedSession = ArrayList<ScoredCandidate>()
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
            if (preferenceRepo.isHardBlockedFast(song, meta, preference, inactiveSingersLower, artistsLower, hasMultiArtistInactive)) {
                continue
            }

            val sk = rc.songKey.ifEmpty { PersonalTasteProfileRepository.normalizeSongKey(song) }
            val trackDedupeKey = rc.trackDedupeKey.ifEmpty { normalizeTrackDedupeKey(song, artistsLower) }
            // 硬性防重排除（如上一批已展示曲目）：无论 hash 是否一致，同曲一律绝不放行
            if (sk in extraExcludeKeys || (hasHardTrackExclude && trackDedupeKey.isNotEmpty() && trackDedupeKey in extraExcludeTrackKeys)) {
                continue
            }
            val isFamiliar = source == CandidateSource.FAMILIAR_REDISCOVERY || (hasFamiliarSet && sk in familiarKeySet)
            val isCollected = isFamiliar ||
                song.isFavorite ||
                (hasCollectedKeys && sk in snapshot.collectedSongKeys) ||
                (hasCollectedTrackKeys && trackDedupeKey.isNotEmpty() && trackDedupeKey in snapshot.collectedTrackKeys)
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
            val rawConsensus = CONSENSUS_WEIGHT_STEP * (rc.channelHitCount - 1).coerceIn(0, CONSENSUS_MAX_EXTRA_HITS)

            val langCode = meta.languageCode
            val langAff = if (langCode.isNotEmpty()) (snapshot.languageAffinity[langCode] ?: 0.0) else 0.0
            val isBoostedLang = hasBoostedLangs && langCode.isNotEmpty() && langCode in boostedLangSet
            // 消除跨语种多路共识偏置：存在加大语种时，尝鲜模式下对非加大语种的同质化多路共识适度折减；
            // 无加大语种或同语种内部比较时完整保留 0.18 * (hits - 1) 契约
            val consensusBoost = if (mode == RecommendationMode.DISCOVERY && hasBoostedLangs && !isBoostedLang) {
                rawConsensus * 0.50
            } else {
                rawConsensus
            }

            var styleAff = 0.0
            var matchedExplicitStyles: Set<String> = emptySet()
            if (meta.styleIds.isNotEmpty()) {
                if (snapshot.styleAffinity.isNotEmpty()) {
                    for (sid in meta.styleIds) {
                        val sAff = snapshot.styleAffinity[sid]
                        if (sAff != null && sAff > styleAff) styleAff = sAff
                    }
                }
                if (hasEnabledStyles) {
                    var matchedList: LinkedHashSet<String>? = null
                    for (sid in meta.styleIds) {
                        if (sid in enabledStyles) {
                            val set = matchedList ?: LinkedHashSet<String>(2).also { matchedList = it }
                            set.add(sid)
                        }
                    }
                    if (matchedList != null) matchedExplicitStyles = matchedList!!
                }
            }
            val tasteScore = 0.55 * artistAff + 0.25 * langAff + 0.20 * styleAff

            // 连续语种软权重 + 少听加大语种逆亲和增益（避免高亲和主导语种在同为 100 时碾压日/韩语）
            val langWeight = if (langCode.isNotEmpty()) preference.weightForCode(langCode) else 50
            val langMod = when {
                langWeight > 50 -> {
                    val boostFactor = ((langWeight - 50) / 50.0).coerceIn(0.0, 1.0)
                    val minorityBoost = (1.0 - langAff).coerceIn(0.0, 1.0) * 0.55
                    (0.85 + minorityBoost) * boostFactor
                }
                langWeight in 1..49 -> {
                    val reduceFactor = ((50 - langWeight) / 50.0).coerceIn(0.0, 1.0)
                    if (mode == RecommendationMode.DISCOVERY) {
                        -0.25 * (0.5 + reduceFactor)
                    } else {
                        -2.80 * (0.5 + reduceFactor)
                    }
                }
                else -> 0.0
            }

            // 独立显式曲风加成（不再被老用户历史 maxV ≈ 200 稀释至 0.0056）
            val styleMod = when (matchedExplicitStyles.size) {
                0 -> 0.0
                1 -> EXPLICIT_STYLE_PRIMARY_BOOST
                else -> EXPLICIT_STYLE_PRIMARY_BOOST + EXPLICIT_STYLE_EXTRA_BOOST
            }

            // 折扣汤普森采样 Beta 探索增益
            var banditBonus = 0.0
            if (hasLangBandit || hasStyleBandit) {
                var drawSum = 0.0
                var drawCnt = 0
                if (hasLangBandit && langCode.isNotEmpty()) {
                    sampledLangBandit[langCode]?.let { drawSum += (it - 0.5); drawCnt++ }
                }
                if (hasStyleBandit && meta.styleIds.isNotEmpty()) {
                    var bestStyleCentered = 0.0
                    var hasBest = false
                    for (sid in meta.styleIds) {
                        val d = sampledStyleBandit[sid]
                        if (d != null) {
                            val centered = d - 0.5
                            if (!hasBest || kotlin.math.abs(centered) > kotlin.math.abs(bestStyleCentered)) {
                                bestStyleCentered = centered
                                hasBest = true
                            }
                        }
                    }
                    if (hasBest) {
                        drawSum += bestStyleCentered * 0.85
                        drawCnt++
                    }
                }
                if (drawCnt > 0) {
                    banditBonus = (drawSum / drawCnt) * banditScale
                }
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
                if (hasLangSlotDeltas && langCode.isNotEmpty()) {
                    langSlotDeltas!![langCode]?.let { deltaSum += it; deltaCount++ }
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
            val snippetPenalty = if (isShortSnippetTrack(song)) 1.85 else 0.0
            val jitter = (random.nextDouble() - 0.5) * 0.14
            // 尝鲜模式去除习惯语种/习惯曲风回音室，双向奖励不常听语种与不常听曲风的新鲜感
            val isUnfamiliarLang = mode == RecommendationMode.DISCOVERY &&
                hasUnfamiliarLangs &&
                !isBoostedLang &&
                langWeight >= 50 &&
                langCode.isNotEmpty() &&
                langCode in unfamiliarLangSet
            val isUnfamiliarStyle = mode == RecommendationMode.DISCOVERY &&
                meta.styleIds.isNotEmpty() &&
                styleAff < 0.40
            val discoveryLangNovelty = if (langWeight >= 50 &&
                langCode.isNotEmpty() &&
                langCode != SongLangTag.INSTRUMENTAL.code &&
                snapshot.languageAffinity.isNotEmpty()
            ) {
                (1.0 - langAff).coerceIn(0.0, 1.0) * 0.48
            } else {
                0.0
            }
            val discoveryStyleNovelty = if (meta.styleIds.isNotEmpty() &&
                styleAff < 0.45 &&
                snapshot.styleAffinity.isNotEmpty()
            ) {
                (1.0 - styleAff).coerceIn(0.0, 1.0) * 0.36
            } else {
                0.0
            }
            val effectiveStyleMod = if (mode == RecommendationMode.DISCOVERY) styleMod * 0.72 else styleMod

            val totalScore = when (mode) {
                RecommendationMode.FAMILIAR ->
                    0.90 * cloudScore + consensusBoost + 1.45 * tasteScore + langMod + styleMod + contentMod + slotDelta + banditBonus - skipPenalty - snippetPenalty + jitter
                RecommendationMode.BALANCED ->
                    1.05 * cloudScore + consensusBoost + 1.10 * tasteScore + langMod + styleMod + contentMod + slotDelta + banditBonus - skipPenalty - snippetPenalty + jitter
                RecommendationMode.DISCOVERY ->
                    1.12 * cloudScore + consensusBoost + discoveryLangNovelty + discoveryStyleNovelty + langMod + effectiveStyleMod + contentMod + slotDelta + banditBonus - skipPenalty - snippetPenalty + jitter
            }

            // 延迟生成推荐理由：仅对最终入选的 ~20 首曲目构造标签，避免对全部 500 候选执行冗余字符串构建（结果 100% 等价）
            val sc = ScoredCandidate(
                song = song,
                songKey = sk,
                meta = meta,
                source = source,
                score = totalScore,
                isFamiliarRediscovery = isCollected,
                isReducedLanguageProbe = isReducedProbe,
                isHabitualArtist = isHabitual,
                artistsLower = artistsLower,
                trackDedupeKey = trackDedupeKey,
                isBoostedLanguage = isBoostedLang,
                matchedExplicitStyleIds = matchedExplicitStyles,
                banditBonus = banditBonus,
                channelHitCount = rc.channelHitCount,
                reasonLabel = "",
                isCollected = isCollected,
                isUnfamiliarLanguage = isUnfamiliarLang,
                isUnfamiliarStyle = isUnfamiliarStyle,
                langAff = langAff
            )

            val inSessionHistory = (hasSessionKeyExclude && sk in sessionExcludeKeys) ||
                (hasSessionTrackExclude && trackDedupeKey.isNotEmpty() && trackDedupeKey in sessionExcludeTrackKeys)
            if ((!hasStrictExcluded || sk !in strictExcludedKeys) && !inSessionHistory) {
                scoredStrict.add(sc)
            } else if (!inSessionHistory) {
                // 二级保底：仅放宽历史冷却（仍严格排除上一批与本会话已推曲目、100% 遵守硬屏蔽）
                scoredRelaxedCooldown.add(sc)
            } else {
                // 三级保底：仅在连续多次刷新彻底耗尽候选池时放宽更早的会话记录（仍 100% 排除上一批 extraExcludeKeys / extraExcludeTrackKeys 与硬屏蔽）
                scoredRelaxedSession.add(sc)
            }
        }

        val primaryPickedScored = assembleByModeQuotas(
            pool = scoredStrict,
            mode = mode,
            targetSize = size,
            preference = preference,
            snapshot = snapshot,
            sampledLangBandit = sampledLangBandit,
            random = random
        )
        fun resolveLazyReasonLabel(sc: ScoredCandidate): String {
            if (sc.reasonLabel.isNotBlank()) return sc.reasonLabel
            return buildReasonLabel(
                mode = mode,
                meta = sc.meta,
                source = sc.source,
                isFamiliarRediscovery = sc.isFamiliarRediscovery,
                isReducedLanguageProbe = sc.isReducedLanguageProbe,
                isBoostedLanguage = sc.isBoostedLanguage,
                isHabitualArtist = sc.isHabitualArtist,
                matchedExplicitStyleIds = sc.matchedExplicitStyleIds,
                langAff = sc.langAff,
                banditBonus = sc.banditBonus,
                channelHitCount = sc.channelHitCount
            )
        }
        for (sc in primaryPickedScored) {
            val label = resolveLazyReasonLabel(sc)
            if (label.isNotBlank()) {
                reasonBySongKey[sc.songKey] = label
            }
        }
        val primaryPicked = ArrayList<Song>(primaryPickedScored.size).apply {
            for (sc in primaryPickedScored) add(sc.song)
        }

        if (primaryPicked.size >= size) {
            return primaryPicked.take(size)
        }

        // 极端小样本保底：先放宽旧冷却、最后才放宽更早的会话记录；始终绝不放宽硬屏蔽、上一批防重与同曲异版去重，并继续约束已收藏占比
        val maxCollectedTotal = when (mode) {
            RecommendationMode.DISCOVERY -> 0
            RecommendationMode.BALANCED -> (size * BALANCED_COLLECTED_QUOTA_RATIO).roundToInt().coerceIn(0, 2)
            RecommendationMode.FAMILIAR -> (size * FAMILIAR_COLLECTED_QUOTA_RATIO).roundToInt().coerceIn(if (size >= 5) 1 else 0, maxOf(1, (size * 0.20).roundToInt()))
        }
        var pickedCollectedCount = primaryPickedScored.count { it.isCollected }

        val alreadyKeys = HashSet<String>(primaryPicked.size * 2)
        val alreadyTrackKeys = HashSet<String>(primaryPicked.size * 2)
        for (s in primaryPicked) {
            alreadyKeys.add(PersonalTasteProfileRepository.normalizeSongKey(s))
            val tk = normalizeTrackDedupeKey(s)
            if (tk.isNotEmpty()) alreadyTrackKeys.add(tk)
        }

        val merged = ArrayList<Song>(size)
        merged.addAll(primaryPicked)
        val mergedIndex = SongIdentityIndex.fromSongs(primaryPicked)

        fun appendFromRelaxed(sourcePool: List<ScoredCandidate>, allowCollectedOverCap: Boolean) {
            if (merged.size >= size || sourcePool.isEmpty()) return
            val filtered = sourcePool
                .filterNot {
                    it.songKey in alreadyKeys || (it.trackDedupeKey.isNotEmpty() && it.trackDedupeKey in alreadyTrackKeys)
                }
                .filter { cand ->
                    when (mode) {
                        RecommendationMode.DISCOVERY -> !cand.isCollected && !cand.isReducedLanguageProbe
                        else -> !cand.isReducedLanguageProbe && (allowCollectedOverCap || !cand.isCollected || pickedCollectedCount < maxCollectedTotal)
                    }
                }
                .sortedWith(compareBy<ScoredCandidate> { it.isCollected }.thenByDescending { it.score })
            for (cand in filtered) {
                if (merged.size >= size) break
                if (cand.isCollected && !allowCollectedOverCap && pickedCollectedCount >= maxCollectedTotal) continue
                if (cand.trackDedupeKey.isNotEmpty() && cand.trackDedupeKey in alreadyTrackKeys) continue
                if (!mergedIndex.contains(cand.song) && merged.none { isSameMusicTrack(it, cand.song) }) {
                    merged.add(cand.song)
                    if (cand.isCollected) pickedCollectedCount++
                    val label = resolveLazyReasonLabel(cand)
                    if (label.isNotBlank()) {
                        reasonBySongKey[cand.songKey] = label
                    }
                    alreadyKeys.add(cand.songKey)
                    if (cand.trackDedupeKey.isNotEmpty()) alreadyTrackKeys.add(cand.trackDedupeKey)
                }
            }
        }

        appendFromRelaxed(scoredRelaxedCooldown, allowCollectedOverCap = false)
        appendFromRelaxed(scoredRelaxedSession, allowCollectedOverCap = false)
        if (mode != RecommendationMode.DISCOVERY && merged.size < size) {
            appendFromRelaxed(scoredRelaxedCooldown, allowCollectedOverCap = true)
            appendFromRelaxed(scoredRelaxedSession, allowCollectedOverCap = true)
        }
        return merged.take(size)
    }

    internal fun enforceDiversitySpacing(
        candidates: List<ScoredCandidate>,
        minGap: Int
    ): List<Song> = enforceDiversitySpacingImpl(candidates, minGap)

    internal fun enforceMmrDiversitySpacing(
        candidates: List<ScoredCandidate>,
        minGap: Int,
        mode: RecommendationMode = RecommendationMode.BALANCED
    ): List<ScoredCandidate> = enforceMmrDiversitySpacingImpl(candidates, minGap, mode)

    internal fun resolveEverydayStyleTagArg(
        mode: RecommendationMode,
        preference: StructuredListeningPreference,
        snapshot: TasteScoringSnapshot,
        batchIdx: Int
    ): String = resolveEverydayStyleTagArgImpl(mode, preference, snapshot, batchIdx)

    internal fun resolveDiscoveryUnfamiliarStyleArg(
        preference: StructuredListeningPreference,
        snapshot: TasteScoringSnapshot,
        batchIdx: Int,
        primaryTagArg: String
    ): Pair<String, String>? = resolveDiscoveryUnfamiliarStyleArgImpl(preference, snapshot, batchIdx, primaryTagArg)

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
