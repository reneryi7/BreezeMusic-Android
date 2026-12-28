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


internal fun PersonalRecommendationEngine.assembleByModeQuotas(
    pool: List<PersonalRecommendationEngine.ScoredCandidate>,
    mode: RecommendationMode,
    targetSize: Int,
    preference: StructuredListeningPreference,
    snapshot: TasteScoringSnapshot,
    sampledLangBandit: Map<String, Double>,
    random: Random
): List<PersonalRecommendationEngine.ScoredCandidate> {
    if (pool.isEmpty()) return emptyList()

    // 单遍降序排序后再单遍分桶（含「加大语种」专属分桶）
    val sortedPool = pool.sortedByDescending { it.score }
    val boostedLangCodes = preference.boostedLanguageCodes()
    val hasBoostedLangs = boostedLangCodes.isNotEmpty()
    val familiarBucket = ArrayList<PersonalRecommendationEngine.ScoredCandidate>()
    val familiarBoostedBucket = ArrayList<PersonalRecommendationEngine.ScoredCandidate>()
    val precisionBucket = ArrayList<PersonalRecommendationEngine.ScoredCandidate>(sortedPool.size)
    val freshBucket = ArrayList<PersonalRecommendationEngine.ScoredCandidate>(sortedPool.size)
    val discoveryStrictFreshBucket = ArrayList<PersonalRecommendationEngine.ScoredCandidate>(sortedPool.size)
    val probeBucket = ArrayList<PersonalRecommendationEngine.ScoredCandidate>()
    val boostedFreshByLang = if (hasBoostedLangs) HashMap<String, ArrayList<PersonalRecommendationEngine.ScoredCandidate>>(boostedLangCodes.size * 2) else null
    val boostedStrictByLang = if (hasBoostedLangs) HashMap<String, ArrayList<PersonalRecommendationEngine.ScoredCandidate>>(boostedLangCodes.size * 2) else null
    val boostedPrecisionByLang = if (hasBoostedLangs) HashMap<String, ArrayList<PersonalRecommendationEngine.ScoredCandidate>>(boostedLangCodes.size * 2) else null

    for (i in 0 until sortedPool.size) {
        val c = sortedPool[i]
        if (c.isReducedLanguageProbe) {
            if (!c.isCollected && !c.isFamiliarRediscovery && !c.isHabitualArtist) {
                probeBucket.add(c)
            }
        } else if (c.isCollected || c.isFamiliarRediscovery) {
            // 所有已收藏歌曲（含云端通道返回的红心曲目）统一归入 familiarBucket 受严格占比上限管控，绝不漏入未收藏桶
            familiarBucket.add(c)
            if (c.isBoostedLanguage) familiarBoostedBucket.add(c)
        } else {
            freshBucket.add(c)
            if (c.isBoostedLanguage && boostedFreshByLang != null) {
                boostedFreshByLang.getOrPut(c.meta.languageCode) { ArrayList() }.add(c)
            }
            if (!c.isHabitualArtist) {
                discoveryStrictFreshBucket.add(c)
                if (c.isBoostedLanguage && boostedStrictByLang != null) {
                    boostedStrictByLang.getOrPut(c.meta.languageCode) { ArrayList() }.add(c)
                }
            }
            if (c.source in PRECISION_SOURCES || c.isHabitualArtist) {
                precisionBucket.add(c)
                if (c.isBoostedLanguage && boostedPrecisionByLang != null) {
                    boostedPrecisionByLang.getOrPut(c.meta.languageCode) { ArrayList() }.add(c)
                }
            }
        }
    }

    val chosenKeys = HashSet<String>(targetSize * 2)
    val chosenTrackKeys = HashSet<String>(targetSize * 2)
    val artistCount = HashMap<String, Int>(targetSize * 2)
    val maxPerArtist = if (mode == RecommendationMode.DISCOVERY) 1 else 2

    fun canTakeArtist(cand: PersonalRecommendationEngine.ScoredCandidate, relaxArtistCap: Boolean): Boolean {
        val artists = cand.artistsLower
        if (artists.isEmpty()) return true
        val limit = if (relaxArtistCap) maxPerArtist + 1 else maxPerArtist
        for (i in 0 until artists.size) {
            if ((artistCount[artists[i]] ?: 0) >= limit) return false
        }
        return true
    }

    fun markTaken(cand: PersonalRecommendationEngine.ScoredCandidate) {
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
        candidates: List<PersonalRecommendationEngine.ScoredCandidate>,
        quota: Int,
        relaxArtistCap: Boolean = false
    ): List<PersonalRecommendationEngine.ScoredCandidate> {
        if (quota <= 0 || candidates.isEmpty()) return emptyList()
        val picked = ArrayList<PersonalRecommendationEngine.ScoredCandidate>(quota)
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

    fun pickBoostedAcrossLanguages(
        primaryByLang: Map<String, List<PersonalRecommendationEngine.ScoredCandidate>>?,
        fallbackByLang: Map<String, List<PersonalRecommendationEngine.ScoredCandidate>>?,
        totalBoostedQuota: Int,
        alreadyPickedByLang: Map<String, Int> = emptyMap()
    ): List<PersonalRecommendationEngine.ScoredCandidate> {
        if (!hasBoostedLangs || totalBoostedQuota <= 0 || (primaryByLang == null && fallbackByLang == null)) {
            return emptyList()
        }
        val available = HashMap<String, Int>(boostedLangCodes.size * 2)
        for (code in boostedLangCodes) {
            val pSize = primaryByLang?.get(code)?.size ?: 0
            val fSize = fallbackByLang?.get(code)?.size ?: 0
            val totalAvail = maxOf(pSize, fSize)
            val already = alreadyPickedByLang[code] ?: 0
            available[code] = (totalAvail - already).coerceAtLeast(0)
        }
        val quotas = PersonalRecommendationEngine.allocateBoostedLanguageQuotas(
            boostedLangCodes = boostedLangCodes,
            availableByLang = available,
            totalQuota = totalBoostedQuota,
            mode = mode,
            preference = preference,
            snapshot = snapshot,
            sampledLangBandit = sampledLangBandit
        )
        if (quotas.isEmpty()) return emptyList()
        val collected = ArrayList<PersonalRecommendationEngine.ScoredCandidate>(totalBoostedQuota)
        var shortfall = 0
        for ((code, q) in quotas) {
            val primaryPicked = pickFrom(primaryByLang?.get(code).orEmpty(), q, relaxArtistCap = false)
            collected.addAll(primaryPicked)
            var rem = q - primaryPicked.size
            if (rem > 0 && fallbackByLang != null) {
                val secondaryPicked = pickFrom(fallbackByLang[code].orEmpty(), rem, relaxArtistCap = false)
                collected.addAll(secondaryPicked)
                rem -= secondaryPicked.size
            }
            if (rem > 0) shortfall += rem
        }
        // 若某个加大语种因单批歌手去重未能吃满配额，将缺口优先调剂给其他仍有余量的加大语种
        if (shortfall > 0) {
            for (code in quotas.keys) {
                if (shortfall <= 0) break
                val extra = pickFrom(primaryByLang?.get(code).orEmpty(), shortfall, relaxArtistCap = false)
                collected.addAll(extra)
                shortfall -= extra.size
                if (shortfall > 0 && fallbackByLang != null) {
                    val extra2 = pickFrom(fallbackByLang[code].orEmpty(), shortfall, relaxArtistCap = false)
                    collected.addAll(extra2)
                    shortfall -= extra2.size
                }
            }
        }
        return collected
    }

    return when (mode) {
        RecommendationMode.FAMILIAR -> {
            // 熟悉模式：已收藏歌曲占比收敛至 ≤20%（20 首中最多 4 首），至少 80% 推送贴近口味的未收藏歌曲
            val qFam = (targetSize * PersonalRecommendationEngine.FAMILIAR_COLLECTED_QUOTA_RATIO).roundToInt()
                .coerceIn(if (targetSize >= 5) 1 else 0, maxOf(1, (targetSize * PersonalRecommendationEngine.FAMILIAR_COLLECTED_QUOTA_RATIO).roundToInt()))
            val qExp = (targetSize * 0.10).roundToInt().coerceIn(0, 2)
            val qBoostTarget = if (hasBoostedLangs) {
                (targetSize * PersonalRecommendationEngine.FAMILIAR_BOOSTED_QUOTA_RATIO).roundToInt().coerceIn(0, targetSize)
            } else 0

            val famBoosted = if (qBoostTarget > 0) pickFrom(familiarBoostedBucket, minOf(qFam, qBoostTarget)) else emptyList()
            val famRegular = pickFrom(familiarBucket, (qFam - famBoosted.size).coerceAtLeast(0))
            val famList = famBoosted + famRegular

            val alreadyBoostedByLang = HashMap<String, Int>()
            famBoosted.forEach { c ->
                val lc = c.meta.languageCode
                alreadyBoostedByLang[lc] = (alreadyBoostedByLang[lc] ?: 0) + 1
            }
            val remBoostQuota = (qBoostTarget - famBoosted.size).coerceAtLeast(0)
                .coerceAtMost((targetSize - famList.size).coerceAtLeast(0))
            val boostedExtra = pickBoostedAcrossLanguages(
                primaryByLang = boostedPrecisionByLang,
                fallbackByLang = boostedFreshByLang,
                totalBoostedQuota = remBoostQuota,
                alreadyPickedByLang = alreadyBoostedByLang
            )

            val remForPrecAndExp = (targetSize - famList.size - boostedExtra.size).coerceAtLeast(0)
            val effExp = qExp.coerceAtMost(remForPrecAndExp)
            val effPrec = (remForPrecAndExp - effExp).coerceAtLeast(0)
            val precList = boostedExtra + pickFrom(precisionBucket, effPrec)
            val expList = pickFrom(discoveryStrictFreshBucket.ifEmpty { freshBucket }, effExp)

            val combined = interleaveWithSpacing(
                primary = precList,
                secondary = famList,
                tertiary = expList,
                minArtistGap = 3,
                mode = mode
            ).toMutableList()

            // 补位严格优先未收藏曲目，不轻易突破已收藏占比上限
            if (combined.size < targetSize) {
                val fillUncollected = pickFrom(precisionBucket + freshBucket, targetSize - combined.size, relaxArtistCap = true)
                combined.addAll(fillUncollected)
            }
            if (combined.size < targetSize) {
                val fillFamiliar = pickFrom(familiarBucket, targetSize - combined.size, relaxArtistCap = true)
                combined.addAll(fillFamiliar)
            }
            combined.take(targetSize)
        }

        RecommendationMode.BALANCED -> {
            // 平衡模式：已收藏歌曲占比收敛至 ≤10%（20 首中最多 2 首），至少 90% 推送未收藏歌曲
            val qFam = (targetSize * PersonalRecommendationEngine.BALANCED_COLLECTED_QUOTA_RATIO).roundToInt().coerceIn(0, 2)
            val qExp = (targetSize * 0.25).roundToInt().coerceIn(1, 5)
            val qBoostTarget = if (hasBoostedLangs) {
                (targetSize * PersonalRecommendationEngine.BALANCED_BOOSTED_QUOTA_RATIO).roundToInt().coerceIn(0, targetSize)
            } else 0

            val famBoosted = if (qBoostTarget > 0) pickFrom(familiarBoostedBucket, minOf(qFam, qBoostTarget)) else emptyList()
            val famRegular = pickFrom(familiarBucket, (qFam - famBoosted.size).coerceAtLeast(0))
            val famList = famBoosted + famRegular

            val alreadyBoostedByLang = HashMap<String, Int>()
            famBoosted.forEach { c ->
                val lc = c.meta.languageCode
                alreadyBoostedByLang[lc] = (alreadyBoostedByLang[lc] ?: 0) + 1
            }
            val remBoostQuota = (qBoostTarget - famBoosted.size).coerceAtLeast(0)
                .coerceAtMost((targetSize - famList.size).coerceAtLeast(0))
            val boostedExtra = pickBoostedAcrossLanguages(
                primaryByLang = boostedFreshByLang,
                fallbackByLang = null,
                totalBoostedQuota = remBoostQuota,
                alreadyPickedByLang = alreadyBoostedByLang
            )

            val remSlots = (targetSize - famList.size - boostedExtra.size).coerceAtLeast(0)
            val effExp = qExp.coerceAtMost(remSlots)
            val effPrec = (remSlots - effExp).coerceAtLeast(0)
            val precList = pickFrom(precisionBucket, effPrec) + boostedExtra
            val expList = pickFrom(discoveryStrictFreshBucket.ifEmpty { freshBucket }, effExp)

            val combined = interleaveWithSpacing(
                primary = precList,
                secondary = famList,
                tertiary = expList,
                minArtistGap = 4,
                mode = mode
            ).toMutableList()

            // 补位严格优先未收藏曲目，不让收藏歌曲挤占新歌空间
            if (combined.size < targetSize) {
                val fillUncollected = pickFrom(freshBucket, targetSize - combined.size, relaxArtistCap = true)
                combined.addAll(fillUncollected)
            }
            if (combined.size < targetSize) {
                val fillFamiliar = pickFrom(familiarBucket, targetSize - combined.size, relaxArtistCap = true)
                combined.addAll(fillFamiliar)
            }
            combined.take(targetSize)
        }

        RecommendationMode.DISCOVERY -> {
            // 尝鲜模式：0% 已收藏 & 避开常听歌手；
            // - 有显式「加大」语种时：加大语种总保底 50%，其余席位兼顾不常听语种与不常听曲风；
            // - 无显式「加大」语种时：约 35% 均衡分配给不常听人声语种 + 约 20% 覆盖多种不常听曲风，带来真正的新鲜感；
            // - 降权语种受控破圈探针最多 1~2 首（随连续拒绝 0.45^streak 收敛且每 7 天自然回暖）。
            val maxProbeSlots = if (targetSize >= 4) ceil(targetSize * 0.10).toInt().coerceIn(0, 2) else 0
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
            val nonProbeBudget = (targetSize - probeList.size).coerceAtLeast(1)

            val boostedTarget = if (hasBoostedLangs) {
                (targetSize * PersonalRecommendationEngine.DISCOVERY_BOOSTED_QUOTA_RATIO).roundToInt().coerceIn(1, nonProbeBudget)
            } else 0
            val boostedPicked = pickBoostedAcrossLanguages(
                primaryByLang = boostedStrictByLang,
                fallbackByLang = boostedFreshByLang,
                totalBoostedQuota = boostedTarget
            )

            val otherFreshQuota = (nonProbeBudget - boostedPicked.size).coerceAtLeast(0)
            val otherFresh = if (hasBoostedLangs && otherFreshQuota > 0) {
                val defaultVocalLangCount = SongLangTag.languageTags.count {
                    it != SongLangTag.INSTRUMENTAL && preference.weightFor(it) == PreferenceIntensity.DEFAULT.weight
                }
                val targetDefaultFloor = when {
                    defaultVocalLangCount == 0 -> minOf(2, otherFreshQuota)
                    defaultVocalLangCount == 1 -> (targetSize * 0.20).roundToInt().coerceAtMost(otherFreshQuota)
                    else -> (targetSize * 0.30).roundToInt().coerceAtMost(otherFreshQuota)
                }
                val nonBoostedVocal = discoveryStrictFreshBucket.filter {
                    !it.isBoostedLanguage && it.meta.languageCode != SongLangTag.INSTRUMENTAL.code
                }
                val nonBoostedInst = discoveryStrictFreshBucket.filter {
                    !it.isBoostedLanguage && it.meta.languageCode == SongLangTag.INSTRUMENTAL.code
                }
                // 在非加大默认语种席位中优先穿插不常听语种与不常听曲风
                val prioritizedNonBoostedVocal = nonBoostedVocal.sortedWith(
                    compareByDescending<PersonalRecommendationEngine.ScoredCandidate> { it.isUnfamiliarLanguage }
                        .thenByDescending { it.isUnfamiliarStyle }
                        .thenByDescending { it.score }
                )
                val vocalDefaultPicked = pickFrom(prioritizedNonBoostedVocal, targetDefaultFloor)
                val instCap = minOf(2, (targetDefaultFloor - vocalDefaultPicked.size).coerceAtLeast(0))
                val instDefaultPicked = pickFrom(nonBoostedInst, instCap)
                val defaultPicked = vocalDefaultPicked + instDefaultPicked
                val openPicked = pickFrom(discoveryStrictFreshBucket, (otherFreshQuota - defaultPicked.size).coerceAtLeast(0))
                defaultPicked + openPicked
            } else if (otherFreshQuota > 0) {
                val selectedExplore = ArrayList<PersonalRecommendationEngine.ScoredCandidate>(otherFreshQuota)
                // 1) 均衡抽取不常听人声语种（按可用语种轮转，避免单一语种垄断）
                val unfamiliarByLang = LinkedHashMap<String, ArrayList<PersonalRecommendationEngine.ScoredCandidate>>()
                for (c in discoveryStrictFreshBucket) {
                    if (c.isUnfamiliarLanguage && c.meta.languageCode.isNotEmpty()) {
                        unfamiliarByLang.getOrPut(c.meta.languageCode) { ArrayList() }.add(c)
                    }
                }
                if (unfamiliarByLang.isNotEmpty() && snapshot.languageAffinity.isNotEmpty()) {
                    val langQuota = (otherFreshQuota * PersonalRecommendationEngine.DISCOVERY_UNFAMILIAR_LANG_QUOTA_RATIO)
                        .roundToInt()
                        .coerceIn(1, otherFreshQuota)
                    val langOrder = unfamiliarByLang.keys.sortedBy { snapshot.languageAffinity[it] ?: 0.0 }
                    var roundProgressed = true
                    while (selectedExplore.size < langQuota && roundProgressed) {
                        roundProgressed = false
                        for (lc in langOrder) {
                            if (selectedExplore.size >= langQuota) break
                            val one = pickFrom(unfamiliarByLang[lc].orEmpty(), 1)
                            if (one.isNotEmpty()) {
                                selectedExplore.addAll(one)
                                roundProgressed = true
                            }
                        }
                    }
                }
                // 2) 轮转抽取不同「不常听曲风」曲目，拓宽流派跨度
                val styleRemBudget = (otherFreshQuota - selectedExplore.size).coerceAtLeast(0)
                if (styleRemBudget > 0) {
                    val styleQuota = (otherFreshQuota * PersonalRecommendationEngine.DISCOVERY_UNFAMILIAR_STYLE_FLOOR_RATIO)
                        .roundToInt()
                        .coerceAtMost(styleRemBudget)
                    val unfamiliarByStyle = LinkedHashMap<String, ArrayList<PersonalRecommendationEngine.ScoredCandidate>>()
                    for (c in discoveryStrictFreshBucket) {
                        if (c.isUnfamiliarStyle && c.meta.languageCode != SongLangTag.INSTRUMENTAL.code) {
                            val primarySid = c.meta.styleIds.minByOrNull { snapshot.styleAffinity[it] ?: 0.0 } ?: continue
                            unfamiliarByStyle.getOrPut(primarySid) { ArrayList() }.add(c)
                        }
                    }
                    if (unfamiliarByStyle.isNotEmpty() && styleQuota > 0) {
                        val styleOrder = unfamiliarByStyle.keys.sortedBy { snapshot.styleAffinity[it] ?: 0.0 }
                        var styleAdded = 0
                        var progressed = true
                        while (styleAdded < styleQuota && progressed) {
                            progressed = false
                            for (sid in styleOrder) {
                                if (styleAdded >= styleQuota) break
                                val one = pickFrom(unfamiliarByStyle[sid].orEmpty(), 1)
                                if (one.isNotEmpty()) {
                                    selectedExplore.addAll(one)
                                    styleAdded += one.size
                                    progressed = true
                                }
                            }
                        }
                    }
                }
                // 3) 补足剩余尝鲜席位（限制纯音乐 ≤ 2 首，避免挤压人声新歌）
                val vocalRest = (otherFreshQuota - selectedExplore.size).coerceAtLeast(0)
                if (vocalRest > 0) {
                    val vocalPool = discoveryStrictFreshBucket.filter { it.meta.languageCode != SongLangTag.INSTRUMENTAL.code }
                    selectedExplore.addAll(pickFrom(vocalPool, vocalRest))
                }
                val tailRest = (otherFreshQuota - selectedExplore.size).coerceAtLeast(0)
                if (tailRest > 0) {
                    val alreadyInst = selectedExplore.count { it.meta.languageCode == SongLangTag.INSTRUMENTAL.code }
                    val instCap = (2 - alreadyInst).coerceAtLeast(0).coerceAtMost(tailRest)
                    if (instCap > 0) {
                        val instPool = discoveryStrictFreshBucket.filter { it.meta.languageCode == SongLangTag.INSTRUMENTAL.code }
                        selectedExplore.addAll(pickFrom(instPool, instCap))
                    }
                }
                selectedExplore
            } else {
                emptyList()
            }

            val ordered = ArrayList<PersonalRecommendationEngine.ScoredCandidate>(boostedPicked.size + otherFresh.size + probeList.size)
            ordered.addAll(boostedPicked)
            ordered.addAll(otherFresh)
            ordered.sortByDescending { it.score }
            // 把受控降权探针自然穿插到中后段（不突兀置于首曲）
            probeList.forEachIndexed { idx, probe ->
                val insertPos = ((ordered.size / (probeList.size + 1)) * (idx + 1) + 2)
                    .coerceIn(0, ordered.size)
                ordered.add(insertPos, probe)
            }

            val diversified = enforceMmrDiversitySpacing(ordered, minGap = 5, mode = mode).toMutableList()
            if (diversified.size < targetSize) {
                val fill = pickFrom(discoveryStrictFreshBucket, targetSize - diversified.size, relaxArtistCap = false)
                diversified.addAll(fill)
            }
            if (diversified.size < targetSize) {
                val fallbackNonFam = pickFrom(freshBucket, targetSize - diversified.size, relaxArtistCap = true)
                diversified.addAll(fallbackNonFam)
            }
            diversified.take(targetSize)
        }
    }
}

internal fun PersonalRecommendationEngine.interleaveWithSpacing(
    primary: List<PersonalRecommendationEngine.ScoredCandidate>,
    secondary: List<PersonalRecommendationEngine.ScoredCandidate>,
    tertiary: List<PersonalRecommendationEngine.ScoredCandidate>,
    minArtistGap: Int,
    mode: RecommendationMode
): List<PersonalRecommendationEngine.ScoredCandidate> {
    val mixed = ArrayList<PersonalRecommendationEngine.ScoredCandidate>(primary.size + secondary.size + tertiary.size)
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
    return enforceMmrDiversitySpacing(mixed, minGap = minArtistGap, mode = mode)
}

/**
 * 四维 MMR（最大边际相关性）多样性交错重排（向后兼容旧签名）：
 * 联合约束 **歌手间隔、封面/专辑、语种连播长度、曲风 Jaccard 距离与召回来源**，
 * 避免同语种/同流派/同来源连续扎堆，同时保持高分好歌靠前呈现。
 */
internal fun PersonalRecommendationEngine.enforceDiversitySpacingImpl(
    candidates: List<PersonalRecommendationEngine.ScoredCandidate>,
    minGap: Int
): List<Song> {
    val ordered = enforceMmrDiversitySpacing(candidates, minGap = minGap, mode = RecommendationMode.DISCOVERY)
    return ArrayList<Song>(ordered.size).apply {
        for (i in 0 until ordered.size) add(ordered[i].song)
    }
}

internal fun PersonalRecommendationEngine.enforceMmrDiversitySpacingImpl(
    candidates: List<PersonalRecommendationEngine.ScoredCandidate>,
    minGap: Int,
    mode: RecommendationMode = RecommendationMode.BALANCED
): List<PersonalRecommendationEngine.ScoredCandidate> {
    if (candidates.size <= 2) return candidates
    val remaining = ArrayList<PersonalRecommendationEngine.ScoredCandidate>(candidates)
    val result = ArrayList<PersonalRecommendationEngine.ScoredCandidate>(candidates.size)
    val recentArtistCounts = HashMap<String, Int>(minGap.coerceAtLeast(1) * 3)

    var minScore = Double.POSITIVE_INFINITY
    var maxScore = Double.NEGATIVE_INFINITY
    for (i in 0 until remaining.size) {
        val s = remaining[i].score
        if (s < minScore) minScore = s
        if (s > maxScore) maxScore = s
    }
    val scoreSpan = (maxScore - minScore).takeIf { it > 1e-6 } ?: 1.0
    val lambda = when (mode) {
        RecommendationMode.DISCOVERY -> 0.58
        RecommendationMode.BALANCED -> 0.68
        RecommendationMode.FAMILIAR -> 0.74
    }

    fun hasArtistConflict(cand: PersonalRecommendationEngine.ScoredCandidate): Boolean {
        val artists = cand.artistsLower
        for (i in 0 until artists.size) {
            if ((recentArtistCounts[artists[i]] ?: 0) > 0) return true
        }
        return false
    }

    fun styleJaccard(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val small = if (a.size <= b.size) a else b
        val large = if (a.size <= b.size) b else a
        var inter = 0
        for (sid in small) {
            if (sid in large) inter++
        }
        if (inter == 0) return 0.0
        val union = a.size + b.size - inter
        return if (union > 0) inter.toDouble() / union.toDouble() else 0.0
    }

    var currentLangStreak = 0
    var currentLangCode = ""

    while (remaining.isNotEmpty()) {
        val chosenIdx = if (result.isEmpty()) {
            // 首曲选择最高分且非降权探针的曲目，兼顾首印象品质
            var bestIdx = 0
            var bestScore = Double.NEGATIVE_INFINITY
            var foundNonProbe = false
            for (i in 0 until remaining.size) {
                val c = remaining[i]
                val nonProbe = !c.isReducedLanguageProbe
                if (nonProbe && !foundNonProbe) {
                    foundNonProbe = true
                    bestIdx = i
                    bestScore = c.score
                } else if (nonProbe == foundNonProbe && c.score > bestScore) {
                    bestIdx = i
                    bestScore = c.score
                }
            }
            bestIdx
        } else {
            val prev = result[result.size - 1]
            val prev2 = if (result.size >= 2) result[result.size - 2] else null
            val prevCover = prev.song.coverUrl
            val prevAlbum = prev.song.album
            val prevStyles = prev.meta.styleIds
            val prev2Styles = prev2?.meta?.styleIds ?: emptySet()
            val prevSource = prev.source
            val prev2Source = prev2?.source

            var bestNoArtistIdx = -1
            var bestNoArtistMmr = Double.NEGATIVE_INFINITY
            var bestFallbackIdx = 0
            var bestFallbackMmr = Double.NEGATIVE_INFINITY

            for (i in 0 until remaining.size) {
                val cand = remaining[i]
                val normRel = ((cand.score - minScore) / scoreSpan).coerceIn(0.0, 1.0)
                val artistConflict = hasArtistConflict(cand)

                var penalty = 0.0
                // 1. 封面 / 专辑维
                if (prevCover.isNotBlank() && cand.song.coverUrl == prevCover) {
                    penalty += 0.85
                } else if (prevAlbum.isNotBlank() && cand.song.album == prevAlbum) {
                    penalty += 0.35
                }
                // 2. 曲风 Jaccard 维（相邻强打散 + 隔首轻衰减）
                val sim1 = styleJaccard(cand.meta.styleIds, prevStyles)
                if (sim1 > 0.0) {
                    penalty += 0.82 * sim1
                } else if (prev2Styles.isNotEmpty()) {
                    val sim2 = styleJaccard(cand.meta.styleIds, prev2Styles)
                    if (sim2 > 0.0) penalty += 0.14 * sim2
                }
                // 3. 语种连播维（多语种并存时自然交错，杜绝 3 首以上连续同语种扎堆）
                val candLang = cand.meta.languageCode
                if (candLang.isNotEmpty() && candLang == currentLangCode) {
                    penalty += when {
                        currentLangStreak >= 2 -> 1.10
                        mode == RecommendationMode.DISCOVERY -> 0.56
                        else -> 0.36
                    }
                }
                // 4. 召回来源维（避免连续同盲盒/同单卡扎堆）
                if (cand.source == prevSource) {
                    penalty += if (prev2Source == cand.source) 0.36 else 0.22
                }
                // 轻度避免降权探针出现在第 2 首（result.size == 1）
                if (cand.isReducedLanguageProbe && result.size < 2) {
                    penalty += 0.65
                }

                val mmr = lambda * normRel - penalty
                if (!artistConflict) {
                    if (mmr > bestNoArtistMmr) {
                        bestNoArtistMmr = mmr
                        bestNoArtistIdx = i
                    }
                } else if (mmr > bestFallbackMmr) {
                    bestFallbackMmr = mmr
                    bestFallbackIdx = i
                }
            }
            if (bestNoArtistIdx >= 0) bestNoArtistIdx else bestFallbackIdx
        }

        val picked = remaining.removeAt(chosenIdx)
        result.add(picked)
        val pickedLang = picked.meta.languageCode
        if (pickedLang.isNotEmpty() && pickedLang == currentLangCode) {
            currentLangStreak++
        } else {
            currentLangCode = pickedLang
            currentLangStreak = if (pickedLang.isNotEmpty()) 1 else 0
        }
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
    return result
}

internal fun PersonalRecommendationEngine.resolveEverydayStyleTagArgImpl(
    mode: RecommendationMode,
    preference: StructuredListeningPreference,
    snapshot: TasteScoringSnapshot,
    batchIdx: Int
): String {
    val pureMusicBlocked = preference.weightFor(SongLangTag.INSTRUMENTAL) <= 0
    val djBlocked = preference.weightFor(SongLangTag.DJ) <= 0
    fun isBlockedGroup(tagId: String): Boolean =
        (tagId == "S20" && pureMusicBlocked) || (tagId == "S9" && djBlocked)

    val safeBatch = batchIdx.coerceAtLeast(0)
    val userStyleTags = preference.enabledStyleIds
        .mapNotNull { StylePrefTag.fromId(it)?.everydayTagId?.takeIf { id -> id.isNotBlank() } }
        .filterNot(::isBlockedGroup)
        .distinct()
    val boostedLangTags = preference.boostedLanguageCodes()
        .flatMap { code -> SongLangTag.fromCode(code)?.everydayTagIds.orEmpty() }
        .filterNot(::isBlockedGroup)
        .distinct()

    if (mode == RecommendationMode.DISCOVERY) {
        val allowedGroups = discoveryStyleTagGroups
            .filterNot(::isBlockedGroup)
            .ifEmpty { listOf("S11", "S6", "S5", "S7") }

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

        // 尝鲜模式下不再无视用户显式勾选的曲风与加大语种：混搭 1 个显式偏好标签 + 1 个异质探索标签
        if (userStyleTags.isNotEmpty()) {
            val explicitTag = userStyleTags[safeBatch % userStyleTags.size]
            val explorePool = if (boostedLangTags.isNotEmpty() && safeBatch % 2 == 0) {
                boostedLangTags
            } else {
                effectiveGroups
            }
            val partner = explorePool.firstOrNull { it != explicitTag }
                ?: effectiveGroups[safeBatch % effectiveGroups.size]
            return if (partner == explicitTag) explicitTag else "$explicitTag,$partner"
        }
        if (boostedLangTags.isNotEmpty()) {
            val langTag = boostedLangTags[safeBatch % boostedLangTags.size]
            val exploreTag = effectiveGroups[safeBatch % effectiveGroups.size]
            return if (exploreTag == langTag) langTag else "$langTag,$exploreTag"
        }

        val g1 = effectiveGroups[safeBatch % effectiveGroups.size]
        val g2 = effectiveGroups[(safeBatch + 2) % effectiveGroups.size]
        return if (g1 == g2) g1 else "$g1,$g2"
    }

    if (userStyleTags.isNotEmpty()) {
        val first = userStyleTags[safeBatch % userStyleTags.size]
        if (userStyleTags.size == 1) return first
        val second = userStyleTags[(safeBatch + 1) % userStyleTags.size]
        return if (first == second) first else "$first,$second"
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
    if (affinityStyleTags.isNotEmpty()) {
        return affinityStyleTags.joinToString(",")
    }
    return boostedLangTags.take(2).joinToString(",")
}

/**
 * 为尝鲜模式生成独立的第二路「不常听曲风」探索标签参数（与主风格通道错开），
 * 返回 `Pair(tagids, primaryStylePrefId)` 以便为召回结果注入准确的 `channelStyleHint`。
 */
internal fun PersonalRecommendationEngine.resolveDiscoveryUnfamiliarStyleArgImpl(
    preference: StructuredListeningPreference,
    snapshot: TasteScoringSnapshot,
    batchIdx: Int,
    primaryTagArg: String
): Pair<String, String>? {
    val pureMusicBlocked = preference.weightFor(SongLangTag.INSTRUMENTAL) <= 0
    val djBlocked = preference.weightFor(SongLangTag.DJ) <= 0
    val usedPrimary = primaryTagArg.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    val allowed = discoveryStyleTagGroups.filterNot { id ->
        (id == "S20" && pureMusicBlocked) || (id == "S9" && djBlocked) || id == "S20"
    }
    if (allowed.isEmpty()) return null
    val habitualTop = snapshot.styleAffinity.entries
        .asSequence()
        .filter { it.value >= 0.45 }
        .sortedByDescending { it.value }
        .mapNotNull { StylePrefTag.fromId(it.key)?.everydayTagId }
        .toSet()
    val unfamiliar = allowed.filter { it !in habitualTop && it !in usedPrimary }
        .ifEmpty { allowed.filter { it !in usedPrimary } }
        .ifEmpty { allowed }
    val safeBatch = batchIdx.coerceAtLeast(0)
    val pickedTag = unfamiliar[(safeBatch * 3 + 1) % unfamiliar.size]
    val styleId = PersonalRecommendationEngine.EVERYDAY_TAG_TO_STYLE_ID[pickedTag].orEmpty()
    return pickedTag to styleId
}

internal suspend fun PersonalRecommendationEngine.recallArtistDeepCuts(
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
    val deepPage = (safeBatch % 5) + 2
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

