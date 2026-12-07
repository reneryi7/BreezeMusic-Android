package com.concept.music.data.repository

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Immutable
import com.concept.music.data.kugou.KugouSigner
import com.concept.music.data.model.Song
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@Immutable
data class RecognizedSongRecord(
    val song: Song,
    val confidencePercent: Int = 0,
    val recognizedAtMs: Long = System.currentTimeMillis()
) {
    @Suppress("USELESS_CAST", "USELESS_ELVIS", "SENSELESS_COMPARISON")
    fun sanitizeFromJson(): RecognizedSongRecord = RecognizedSongRecord(
        song = ((song as Any?) as? Song)?.sanitizeFromJson() ?: Song(id = "", title = "", artist = ""),
        confidencePercent = confidencePercent.coerceIn(0, 100),
        recognizedAtMs = recognizedAtMs
    )
}

/**
 * 听歌识曲本地历史记录仓库（上限 20 条，单线程串行 IO 落盘，零云端上传）
 */
class RecognizeHistoryRepository(context: Context? = null) {
    companion object {
        private const val PREFS_NAME = "audio_recognize_history"
        private const val KEY_RECORDS = "records_v1"
        private const val MAX_RECORDS = 20
    }

    private val appCtx: Context? = try { context?.applicationContext } catch (_: Exception) { null }
    private val prefs: SharedPreferences? by lazy {
        try {
            appCtx?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        } catch (_: Exception) {
            null
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    private var memoryCache = mutableListOf<RecognizedSongRecord>()
    private var loadedFromDisk = false

    private val _records = MutableStateFlow<List<RecognizedSongRecord>>(emptyList())
    val records: StateFlow<List<RecognizedSongRecord>> = _records.asStateFlow()

    @Synchronized
    fun get(): List<RecognizedSongRecord> {
        if (loadedFromDisk) return memoryCache.toList()
        val loaded = runCatching {
            val sp = prefs ?: return@runCatching emptyList()
            val json = sp.getString(KEY_RECORDS, "[]") ?: "[]"
            if (json.isBlank() || json == "[]") {
                emptyList()
            } else {
                val listType = object : TypeToken<List<RecognizedSongRecord?>>() {}.type
                KugouSigner.gson.fromJson<List<RecognizedSongRecord?>>(json, listType)
                    ?.filterNotNull()
                    ?.map { it.sanitizeFromJson() }
                    ?.filter { it.song.title.isNotBlank() }
                    .orEmpty()
            }
        }.getOrDefault(emptyList())
        memoryCache = loaded.take(MAX_RECORDS).toMutableList()
        loadedFromDisk = true
        _records.value = memoryCache.toList()
        return memoryCache.toList()
    }

    @Synchronized
    fun addRecord(song: Song, confidencePercent: Int, timestampMs: Long = System.currentTimeMillis()) {
        if (!loadedFromDisk) get()
        val key = dedupKey(song)
        memoryCache.removeAll { dedupKey(it.song) == key }
        memoryCache.add(0, RecognizedSongRecord(song = song, confidencePercent = confidencePercent, recognizedAtMs = timestampMs))
        if (memoryCache.size > MAX_RECORDS) {
            memoryCache = memoryCache.take(MAX_RECORDS).toMutableList()
        }
        val snapshot = memoryCache.toList()
        _records.value = snapshot
        persistAsync(snapshot)
    }

    @Synchronized
    fun removeRecord(target: RecognizedSongRecord) {
        if (!loadedFromDisk) get()
        val key = dedupKey(target.song)
        memoryCache.removeAll { dedupKey(it.song) == key && it.recognizedAtMs == target.recognizedAtMs }
        val snapshot = memoryCache.toList()
        _records.value = snapshot
        persistAsync(snapshot)
    }

    @Synchronized
    fun clear() {
        memoryCache.clear()
        loadedFromDisk = true
        _records.value = emptyList()
        ioScope.launch {
            runCatching {
                prefs?.edit()?.remove(KEY_RECORDS)?.apply()
            }
        }
    }

    private fun dedupKey(song: Song): String {
        val h = song.hash.trim().lowercase()
        if (h.isNotBlank()) return "h:$h"
        return "t:${song.title.trim().lowercase()}|${song.artist.trim().lowercase()}"
    }

    private fun persistAsync(snapshot: List<RecognizedSongRecord>) {
        ioScope.launch {
            runCatching {
                prefs?.edit()?.putString(KEY_RECORDS, KugouSigner.gson.toJson(snapshot))?.apply()
            }
        }
    }
}
