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


internal class RecallCandidateAggregator(expectedSize: Int = 128) {
    private class Entry(
        var song: Song,
        var source: PersonalRecommendationEngine.CandidateSource,
        var sourceRankRatio: Double,
        var hitChannelMask: Long,
        var songKey: String,
        val trackDedupeKey: String,
        var artistsLower: List<String>,
        var channelLanguageHint: String = "",
        var channelStyleHint: String = ""
    ) {
        val effectivePrior: Double
            get() = source.priorWeight * sourceRankRatio
    }

    private val cap = expectedSize.coerceAtLeast(16)
    private val entries = ArrayList<Entry>(cap)
    private val bySongKey = HashMap<String, Entry>(cap * 2)
    private val byVariantTrackKey = HashMap<String, Entry>(cap * 2)

    fun addChannel(
        songs: List<Song>,
        source: PersonalRecommendationEngine.CandidateSource,
        channelIndex: Int,
        channelLanguageHint: String = "",
        channelStyleHint: String = ""
    ) {
        if (songs.isEmpty()) return
        val channelBit = 1L shl (channelIndex and 63)
        val channelSize = songs.size
        for (localIdx in 0 until channelSize) {
            val song = songs[localIdx]
            if (song.title.isBlank() || song.title == "未知歌曲") continue
            val rankRatio = PersonalRecommendationEngine.computeSourceRankRatio(localIdx, channelSize)
            addOne(song, source, rankRatio, channelBit, channelLanguageHint, channelStyleHint)
        }
    }

    fun addOne(
        song: Song,
        source: PersonalRecommendationEngine.CandidateSource,
        sourceRankRatio: Double,
        channelBit: Long,
        channelLanguageHint: String = "",
        channelStyleHint: String = ""
    ) {
        val sk = PersonalTasteProfileRepository.normalizeSongKey(song)
        val artistsLower = PersonalTasteProfileRepository.splitNormalizedArtistsLower(song.artist)
        val tk = PersonalRecommendationEngine.normalizeTrackDedupeKey(song, artistsLower)
        val variantTk = if (tk.isNotEmpty()) "$tk#${PersonalRecommendationEngine.trackVariantBucket(song)}" else ""
        val prev = bySongKey[sk] ?: if (variantTk.isNotEmpty()) byVariantTrackKey[variantTk] else null
        if (prev == null) {
            val entry = Entry(
                song = song,
                source = source,
                sourceRankRatio = sourceRankRatio,
                hitChannelMask = channelBit,
                songKey = sk,
                trackDedupeKey = tk,
                artistsLower = artistsLower,
                channelLanguageHint = channelLanguageHint,
                channelStyleHint = channelStyleHint
            )
            entries.add(entry)
            bySongKey[sk] = entry
            if (variantTk.isNotEmpty()) byVariantTrackKey[variantTk] = entry
        } else {
            mergeIntoExisting(
                prev = prev,
                candidate = song,
                candidateSongKey = sk,
                candidateSource = source,
                candidateRankRatio = sourceRankRatio,
                candidateArtistsLower = artistsLower,
                channelBit = channelBit,
                channelLanguageHint = channelLanguageHint,
                channelStyleHint = channelStyleHint
            )
            bySongKey[sk] = prev
            if (variantTk.isNotEmpty()) byVariantTrackKey[variantTk] = prev
        }
    }

    private fun mergeIntoExisting(
        prev: Entry,
        candidate: Song,
        candidateSongKey: String,
        candidateSource: PersonalRecommendationEngine.CandidateSource,
        candidateRankRatio: Double,
        candidateArtistsLower: List<String>,
        channelBit: Long,
        channelLanguageHint: String,
        channelStyleHint: String
    ) {
        prev.hitChannelMask = prev.hitChannelMask or channelBit
        if (prev.channelLanguageHint.isEmpty() && channelLanguageHint.isNotEmpty()) {
            prev.channelLanguageHint = channelLanguageHint
        }
        if (prev.channelStyleHint.isEmpty() && channelStyleHint.isNotEmpty()) {
            prev.channelStyleHint = channelStyleHint
        }
        val prevPlayable = !PersonalRecommendationEngine.isUnplayableCandidate(prev.song)
        val candPlayable = !PersonalRecommendationEngine.isUnplayableCandidate(candidate)
        if (!prevPlayable && candPlayable) {
            prev.song = candidate
            prev.songKey = candidateSongKey
            prev.artistsLower = candidateArtistsLower
            if (prev.source != PersonalRecommendationEngine.CandidateSource.FAMILIAR_REDISCOVERY) {
                prev.source = candidateSource
                prev.sourceRankRatio = candidateRankRatio
            } else {
                prev.sourceRankRatio = maxOf(prev.sourceRankRatio, candidateRankRatio)
            }
            return
        }
        if (prevPlayable && !candPlayable) {
            if (candidateSource == PersonalRecommendationEngine.CandidateSource.FAMILIAR_REDISCOVERY) {
                prev.source = PersonalRecommendationEngine.CandidateSource.FAMILIAR_REDISCOVERY
                prev.sourceRankRatio = maxOf(prev.sourceRankRatio, candidateRankRatio)
            }
            return
        }
        if (candidateSource == PersonalRecommendationEngine.CandidateSource.FAMILIAR_REDISCOVERY &&
            prev.source != PersonalRecommendationEngine.CandidateSource.FAMILIAR_REDISCOVERY
        ) {
            prev.song = candidate
            prev.songKey = candidateSongKey
            prev.artistsLower = candidateArtistsLower
            prev.source = candidateSource
            prev.sourceRankRatio = candidateRankRatio
            return
        }
        if (prev.source == PersonalRecommendationEngine.CandidateSource.FAMILIAR_REDISCOVERY &&
            candidateSource != PersonalRecommendationEngine.CandidateSource.FAMILIAR_REDISCOVERY
        ) {
            return
        }
        val candEffectivePrior = candidateSource.priorWeight * candidateRankRatio
        if (candEffectivePrior > prev.effectivePrior) {
            prev.song = candidate
            prev.songKey = candidateSongKey
            prev.artistsLower = candidateArtistsLower
            prev.source = candidateSource
            prev.sourceRankRatio = candidateRankRatio
        }
    }

    fun build(): List<PersonalRecommendationEngine.RecallCandidate> {
        val out = ArrayList<PersonalRecommendationEngine.RecallCandidate>(entries.size)
        for (i in 0 until entries.size) {
            val e = entries[i]
            out.add(
                PersonalRecommendationEngine.RecallCandidate(
                    song = e.song,
                    source = e.source,
                    sourceRankRatio = e.sourceRankRatio,
                    channelHitCount = java.lang.Long.bitCount(e.hitChannelMask).coerceAtLeast(1),
                    trackDedupeKey = e.trackDedupeKey,
                    artistsLower = e.artistsLower,
                    channelLanguageHint = e.channelLanguageHint,
                    channelStyleHint = e.channelStyleHint,
                    songKey = e.songKey
                )
            )
        }
        return out
    }
}

