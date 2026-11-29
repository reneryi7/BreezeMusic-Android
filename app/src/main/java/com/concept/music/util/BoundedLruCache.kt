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

    private val backingMap: MutableMap<K, V> = Collections.synchronizedMap(
        object : LinkedHashMap<K, V>(minOf(maxEntries, 64), 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean {
                return size > maxEntries
            }
        }
    )

    val size: Int
        get() = synchronized(backingMap) { backingMap.size }

    fun isEmpty(): Boolean = synchronized(backingMap) { backingMap.isEmpty() }

    operator fun get(key: K): V? = synchronized(backingMap) { backingMap[key] }

    operator fun set(key: K, value: V) {
        synchronized(backingMap) {
            backingMap[key] = value
        }
    }

    fun put(key: K, value: V): V? = synchronized(backingMap) { backingMap.put(key, value) }

    fun getOrPut(key: K, defaultValue: () -> V): V {
        synchronized(backingMap) {
            backingMap[key]?.let { return it }
        }
        val computed = defaultValue()
        synchronized(backingMap) {
            backingMap[key]?.let { return it }
            backingMap[key] = computed
            return computed
        }
    }

    fun containsKey(key: K): Boolean = synchronized(backingMap) { backingMap.containsKey(key) }

    fun remove(key: K): V? = synchronized(backingMap) { backingMap.remove(key) }

    fun removeIf(predicate: (K, V) -> Boolean) {
        synchronized(backingMap) {
            val iter = backingMap.entries.iterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                if (predicate(entry.key, entry.value)) {
                    iter.remove()
                }
            }
        }
    }

    fun trimToSize(targetSize: Int) {
        val safeTarget = targetSize.coerceAtLeast(0)
        synchronized(backingMap) {
            val iter = backingMap.entries.iterator()
            while (backingMap.size > safeTarget && iter.hasNext()) {
                iter.next()
                iter.remove()
            }
        }
    }

    fun clear() {
        synchronized(backingMap) {
            backingMap.clear()
        }
    }

    fun asSynchronizedMutableMap(): MutableMap<K, V> = backingMap
}

/**
 * 线程安全的有界 LRU 去重集合（例如已曝光歌曲 Hash 滑动窗口，自动淘汰最早记录防止无限增长）。
 */
class BoundedLruSet<E>(val maxEntries: Int) {
    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
    }

    private val backingSet: MutableSet<E> = Collections.newSetFromMap(
        Collections.synchronizedMap(
            object : LinkedHashMap<E, Boolean>(minOf(maxEntries, 64), 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<E, Boolean>?): Boolean {
                    return size > maxEntries
                }
            }
        )
    )

    val size: Int
        get() = synchronized(backingSet) { backingSet.size }

    fun add(element: E): Boolean = synchronized(backingSet) { backingSet.add(element) }

    fun addAll(elements: Iterable<E>) {
        synchronized(backingSet) {
            for (e in elements) {
                backingSet.add(e)
            }
        }
    }

    operator fun contains(element: E): Boolean = synchronized(backingSet) { backingSet.contains(element) }

    fun clear() {
        synchronized(backingSet) {
            backingSet.clear()
        }
    }

    fun snapshotList(maxTailCount: Int = maxEntries): List<E> = synchronized(backingSet) {
        backingSet.toList().takeLast(maxTailCount)
    }

    fun toList(): List<E> = synchronized(backingSet) {
        backingSet.toList()
    }

    fun trimToSize(targetSize: Int) {
        val safeTarget = targetSize.coerceAtLeast(0)
        synchronized(backingSet) {
            val iter = backingSet.iterator()
            while (backingSet.size > safeTarget && iter.hasNext()) {
                iter.next()
                iter.remove()
            }
        }
    }

    fun asSynchronizedMutableSet(): MutableSet<E> = backingSet
}
