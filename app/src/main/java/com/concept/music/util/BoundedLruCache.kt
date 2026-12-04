package com.concept.music.util

import java.util.Collections

/**
 * 线程安全的轻量级有界 LRU 内存缓存容器：
 * - 基于访问顺序 (`accessOrder = true`) 的 `LinkedHashMap` 与同步锁包装，杜绝长期运行下的无界堆内存膨胀；
 * - 提供与 `MutableMap` / `ConcurrentHashMap` 兼容的常用读写与按条件淘汰辅助接口。
 */
class BoundedLruCache<K, V>(val maxEntries: Int) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
    }

    private val lock = Any()
    private val backingMap: LinkedHashMap<K, V> =
        object : LinkedHashMap<K, V>(minOf(maxEntries, 64), 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean {
                return size > maxEntries
            }
        }

    val size: Int
        get() = synchronized(lock) { backingMap.size }

    fun isEmpty(): Boolean = synchronized(lock) { backingMap.isEmpty() }

    operator fun get(key: K): V? = synchronized(lock) { backingMap[key] }

    operator fun set(key: K, value: V) {
        synchronized(lock) {
            backingMap[key] = value
        }
    }

    fun put(key: K, value: V): V? = synchronized(lock) { backingMap.put(key, value) }

    fun getOrPut(key: K, defaultValue: () -> V): V {
        synchronized(lock) {
            backingMap[key]?.let { return it }
        }
        val computed = defaultValue()
        synchronized(lock) {
            backingMap[key]?.let { return it }
            backingMap[key] = computed
            return computed
        }
    }

    fun containsKey(key: K): Boolean = synchronized(lock) { backingMap.containsKey(key) }

    fun remove(key: K): V? = synchronized(lock) { backingMap.remove(key) }

    fun trimToSize(targetSize: Int) {
        val safeTarget = targetSize.coerceAtLeast(0)
        synchronized(lock) {
            val iter = backingMap.entries.iterator()
            while (backingMap.size > safeTarget && iter.hasNext()) {
                iter.next()
                iter.remove()
            }
        }
    }

    fun clear() {
        synchronized(lock) {
            backingMap.clear()
        }
    }
}

/**
 * 线程安全的有界 LRU 去重集合（例如已曝光歌曲 Hash 滑动窗口，自动淘汰最早记录防止无限增长）。
 */
class BoundedLruSet<E>(val maxEntries: Int) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
    }

    private val lock = Any()
    private val backingSet: MutableSet<E> = Collections.newSetFromMap(
        object : LinkedHashMap<E, Boolean>(minOf(maxEntries, 64), 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<E, Boolean>?): Boolean {
                return size > maxEntries
            }
        }
    )

    val size: Int
        get() = synchronized(lock) { backingSet.size }

    fun add(element: E): Boolean = synchronized(lock) { backingSet.add(element) }

    fun addAll(elements: Iterable<E>) {
        synchronized(lock) {
            for (e in elements) {
                backingSet.add(e)
            }
        }
    }

    operator fun contains(element: E): Boolean = synchronized(lock) { backingSet.contains(element) }

    fun clear() {
        synchronized(lock) {
            backingSet.clear()
        }
    }

    fun toList(): List<E> = synchronized(lock) {
        backingSet.toList()
    }

    fun trimToSize(targetSize: Int) {
        val safeTarget = targetSize.coerceAtLeast(0)
        synchronized(lock) {
            val iter = backingSet.iterator()
            while (backingSet.size > safeTarget && iter.hasNext()) {
                iter.next()
                iter.remove()
            }
        }
    }
}
