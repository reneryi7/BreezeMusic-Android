package com.concept.music.data.repository

import android.content.Context
import android.content.SharedPreferences
import com.concept.music.data.kugou.KugouSigner
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 搜索历史记录持久化存储仓库
 * - 线程安全读写并返回不可变快照；
 * - 惰性初始化 SharedPreferences，避免冷启动在主线程抢占磁盘 IO；
 * - 使用单线程串行 IO 调度器保序落盘。
 */
class SearchHistoryRepository(context: Context? = null) {
    companion object {
        const val MAX_HISTORY_ITEMS = 50
    }

    private val appCtx: Context? = try { context?.applicationContext } catch (_: Exception) { null }
    private val prefs: SharedPreferences? by lazy {
        try {
            appCtx?.getSharedPreferences("search_history", Context.MODE_PRIVATE)
        } catch (_: Exception) {
            null
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    private var memoryCache = mutableListOf<String>()
    private var loadedFromDisk = false

    private fun sanitizeAndTrim(raw: Iterable<*>?): MutableList<String> {
        if (raw == null) return mutableListOf()
        val cleaned = LinkedHashSet<String>(MAX_HISTORY_ITEMS)
        for (item in raw) {
            val text = (item as? String)?.trim().orEmpty()
            if (text.isNotEmpty()) {
                cleaned.add(text)
                if (cleaned.size >= MAX_HISTORY_ITEMS) break
            }
        }
        return cleaned.toMutableList()
    }

    @Synchronized
    fun get(): List<String> {
        if (loadedFromDisk) return memoryCache.toList()
        try {
            val sp = prefs ?: return memoryCache.toList()
            val json = sp.getString("history_keywords", "[]") ?: "[]"
            val parsed: List<String?>? = if (json.isBlank() || json == "[]") {
                emptyList()
            } else {
                KugouSigner.gson.fromJson(json, object : TypeToken<List<String?>>() {}.type)
            }
            memoryCache = sanitizeAndTrim(parsed)
        } catch (_: Throwable) {
            memoryCache = mutableListOf()
        } finally {
            // 即使磁盘 JSON 损坏解析失败也标记已加载，避免每次 get() 重复读盘报错
            loadedFromDisk = true
        }
        return memoryCache.toList()
    }

    @Synchronized
    fun save(items: List<String>) {
        val cleaned = sanitizeAndTrim(items)
        memoryCache = cleaned
        loadedFromDisk = true
        val snapshot = cleaned.toList()
        ioScope.launch {
            runCatching {
                prefs?.edit()?.putString("history_keywords", KugouSigner.gson.toJson(snapshot))?.apply()
            }
        }
    }

    @Synchronized
    fun clear() {
        memoryCache.clear()
        loadedFromDisk = true
        ioScope.launch {
            runCatching {
                prefs?.edit()?.remove("history_keywords")?.apply()
            }
        }
    }
}
