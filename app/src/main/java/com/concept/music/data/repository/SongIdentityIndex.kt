package com.concept.music.data.repository

import com.concept.music.data.model.Song
import java.util.Locale

/**
 * O(1) 零临时集合分配的歌曲身份哈希索引器：
 * - 将跨音质、跨来源曲目去重 (`deduplicateAndMergeSongs`) 从 O(N²) 降为 O(N)；
 * - 将 UI 层高频「是否我喜欢」查询 (`isSongLiked`) 从每次重组线性扫描 O(N) 降为 O(1)。
 */
class SongIdentityIndex private constructor(
    private val idSet: HashSet<String>,
    private val audioIdSet: HashSet<Long>,
    private val albumAudioIdSet: HashSet<Long>,
    private val hash32Set: HashSet<String>,
    private val titleOnlySet: HashSet<String>,
    private val titleArtistCandidates: HashMap<String, MutableList<String>>
) {
    private val hasIds = idSet.isNotEmpty()
    private val hasAudioIds = audioIdSet.isNotEmpty()
    private val hasAlbumAudioIds = albumAudioIdSet.isNotEmpty()
    private val hasHash32 = hash32Set.isNotEmpty()
    private val hasTitleArtist = titleArtistCandidates.isNotEmpty()

    val isEmpty: Boolean
        get() = !hasIds && !hasAudioIds && !hasAlbumAudioIds && !hasHash32 && !hasTitleArtist

    fun contains(song: Song?): Boolean {
        if (song == null || isEmpty) return false
        if (hasIds && song.id.isNotEmpty() && lowercaseFast(song.id) in idSet) return true
        if (hasAudioIds && song.audioId > 0L && song.audioId in audioIdSet) return true
        if (hasAlbumAudioIds && song.albumAudioId > 0L && song.albumAudioId in albumAudioIdSet) return true
        if (hasHash32 && (
                matchesValidHash32(song.hash) ||
                    matchesValidHash32(song.hash128) ||
                    matchesValidHash32(song.hash320) ||
                    matchesValidHash32(song.hashFlac) ||
                    matchesValidHash32(song.hashHiRes)
                )
        ) {
            return true
        }
        if (hasTitleArtist && song.title.isNotEmpty() && song.artist.isNotEmpty()) {
            val normTitle = trimLowercaseFast(song.title)
            if (normTitle.isNotEmpty() && normTitle in titleOnlySet) {
                val normArtist = trimLowercaseFast(song.artist)
                if (normArtist.isNotEmpty()) {
                    val albums = titleArtistCandidates["$normTitle\u0000$normArtist"]
                    if (albums != null) {
                        val normAlbum = trimLowercaseFast(song.album)
                        if (normAlbum.isEmpty() || albums.any { it.isEmpty() || it == normAlbum }) {
                            return true
                        }
                    }
                }
            }
        }
        return false
    }

    private fun matchesValidHash32(rawHash: String): Boolean {
        val len = rawHash.length
        if (len < 32) return false
        val trimmed = if (len == 32 && rawHash[0] > ' ' && rawHash[31] > ' ') rawHash else rawHash.trim()
        return trimmed.length == 32 && lowercaseFast(trimmed) in hash32Set
    }

    companion object {
        private fun lowercaseFast(s: String): String {
            for (i in 0 until s.length) {
                if (s[i] in 'A'..'Z') return s.lowercase(Locale.ROOT)
            }
            return s
        }

        private fun trimLowercaseFast(s: String): String {
            val len = s.length
            if (len == 0) return ""
            val trimmed = if (s[0] > ' ' && s[len - 1] > ' ') s else s.trim()
            return if (trimmed.isEmpty()) "" else lowercaseFast(trimmed)
        }

        val EMPTY = SongIdentityIndex(
            idSet = HashSet(0),
            audioIdSet = HashSet(0),
            albumAudioIdSet = HashSet(0),
            hash32Set = HashSet(0),
            titleOnlySet = HashSet(0),
            titleArtistCandidates = HashMap(0)
        )

        fun fromSongs(songs: List<Song>): SongIdentityIndex {
            if (songs.isEmpty()) return EMPTY
            val cap = (songs.size * 4 / 3).coerceAtLeast(16)
            val idSet = HashSet<String>(cap)
            val audioIdSet = HashSet<Long>(16)
            val albumAudioIdSet = HashSet<Long>(16)
            val hash32Set = HashSet<String>(16)
            val titleOnlySet = HashSet<String>(cap)
            val titleArtistMap = HashMap<String, MutableList<String>>(cap)

            fun recordHash32(raw: String) {
                if (raw.length < 32) return
                val t = if (raw.length == 32 && raw[0] > ' ' && raw[31] > ' ') raw else raw.trim()
                if (t.length == 32) hash32Set.add(lowercaseFast(t))
            }

            for (i in 0 until songs.size) {
                val s = songs[i]
                if (s.id.isNotEmpty()) idSet.add(lowercaseFast(s.id))
                if (s.audioId > 0L) audioIdSet.add(s.audioId)
                if (s.albumAudioId > 0L) albumAudioIdSet.add(s.albumAudioId)
                recordHash32(s.hash)
                recordHash32(s.hash128)
                recordHash32(s.hash320)
                recordHash32(s.hashFlac)
                recordHash32(s.hashHiRes)

                val normTitle = trimLowercaseFast(s.title)
                val normArtist = trimLowercaseFast(s.artist)
                if (normTitle.isNotEmpty() && normArtist.isNotEmpty()) {
                    titleOnlySet.add(normTitle)
                    val key = "$normTitle\u0000$normArtist"
                    val normAlbum = trimLowercaseFast(s.album)
                    val bucket = titleArtistMap.getOrPut(key) { ArrayList(2) }
                    if (normAlbum !in bucket) bucket.add(normAlbum)
                }
            }
            return SongIdentityIndex(idSet, audioIdSet, albumAudioIdSet, hash32Set, titleOnlySet, titleArtistMap)
        }

        /**
         * 基于多维倒排桶的 O(N) 保序歌曲去重与最高音质合并算法（与逐对 `isSameMusicTrack` 语义完全等价）。
         */
        fun deduplicateAndMergeFast(
            songs: List<Song>,
            merge: (existing: Song, candidate: Song) -> Song = ::mergeTrackHigherQuality
        ): List<Song> {
            if (songs.size <= 1) return songs
            val result = ArrayList<Song>(songs.size)
            val cap = (songs.size * 4 / 3).coerceAtLeast(16)
            val byId = HashMap<String, Int>(cap)
            val byAudioId = HashMap<Long, Int>(cap)
            val byAlbumAudioId = HashMap<Long, Int>(cap)
            val byHash32 = HashMap<String, Int>(cap * 2)
            val byTitleArtist = HashMap<String, MutableList<Int>>(cap)

            fun findHashIndex(raw: String): Int {
                val t = raw.trim()
                if (t.length != 32) return -1
                return byHash32[t.lowercase(Locale.ROOT)] ?: -1
            }

            fun registerHash32(raw: String, idx: Int) {
                val t = raw.trim()
                if (t.length == 32) byHash32.putIfAbsent(t.lowercase(Locale.ROOT), idx)
            }

            fun registerAt(idx: Int, s: Song) {
                if (s.id.isNotBlank()) byId.putIfAbsent(s.id.lowercase(Locale.ROOT), idx)
                if (s.audioId > 0L) byAudioId.putIfAbsent(s.audioId, idx)
                if (s.albumAudioId > 0L) byAlbumAudioId.putIfAbsent(s.albumAudioId, idx)
                registerHash32(s.hash, idx)
                registerHash32(s.hash128, idx)
                registerHash32(s.hash320, idx)
                registerHash32(s.hashFlac, idx)
                registerHash32(s.hashHiRes, idx)
                val normTitle = s.title.trim().lowercase(Locale.ROOT)
                val normArtist = s.artist.trim().lowercase(Locale.ROOT)
                if (normTitle.isNotEmpty() && normArtist.isNotEmpty()) {
                    val bucket = byTitleArtist.getOrPut("$normTitle\u0000$normArtist") { ArrayList(2) }
                    if (idx !in bucket) bucket.add(idx)
                }
            }

            for (candidate in songs) {
                var matchedIdx = -1
                if (candidate.id.isNotBlank()) {
                    matchedIdx = byId[candidate.id.lowercase(Locale.ROOT)] ?: -1
                }
                if (matchedIdx < 0 && candidate.audioId > 0L) {
                    matchedIdx = byAudioId[candidate.audioId] ?: -1
                }
                if (matchedIdx < 0 && candidate.albumAudioId > 0L) {
                    matchedIdx = byAlbumAudioId[candidate.albumAudioId] ?: -1
                }
                if (matchedIdx < 0) {
                    matchedIdx = findHashIndex(candidate.hash)
                        .takeIf { it >= 0 } ?: findHashIndex(candidate.hash128)
                        .takeIf { it >= 0 } ?: findHashIndex(candidate.hash320)
                        .takeIf { it >= 0 } ?: findHashIndex(candidate.hashFlac)
                        .takeIf { it >= 0 } ?: findHashIndex(candidate.hashHiRes)
                }
                if (matchedIdx < 0) {
                    val normTitle = candidate.title.trim().lowercase(Locale.ROOT)
                    val normArtist = candidate.artist.trim().lowercase(Locale.ROOT)
                    if (normTitle.isNotEmpty() && normArtist.isNotEmpty()) {
                        val bucket = byTitleArtist["$normTitle\u0000$normArtist"]
                        if (bucket != null) {
                            val candAlbum = candidate.album.trim().lowercase(Locale.ROOT)
                            for (candidateSlot in bucket) {
                                val existAlbum = result[candidateSlot].album.trim().lowercase(Locale.ROOT)
                                if (candAlbum.isEmpty() || existAlbum.isEmpty() || candAlbum == existAlbum) {
                                    matchedIdx = candidateSlot
                                    break
                                }
                            }
                        }
                    }
                }

                if (matchedIdx >= 0) {
                    val merged = merge(result[matchedIdx], candidate)
                    result[matchedIdx] = merged
                    registerAt(matchedIdx, merged)
                } else {
                    val newIdx = result.size
                    result.add(candidate)
                    registerAt(newIdx, candidate)
                }
            }
            return result
        }
    }
}
