/*
 * Copyright 2026 Jack (xuningjack@126.com)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.jack.safewebview.resource

import java.util.LinkedHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

data class CachedResource(
    val mimeType: String,
    val encoding: String,
    val data: ByteArray,
    val headers: Map<String, String> = emptyMap(),
    val createdAtMs: Long = System.currentTimeMillis()
) {
    val sizeBytes: Int
        get() = data.size
}

data class CacheStats(
    val assetHits: Long,
    val memoryHits: Long,
    val diskHits: Long,
    val networkMisses: Long,
    val currentMemoryBytes: Int,
    val entryCount: Int
) {
    val totalHits: Long
        get() = assetHits + memoryHits + diskHits

    val hitRate: Double
        get() {
            val total = totalHits + networkMisses
            return if (total == 0L) 0.0 else totalHits.toDouble() / total.toDouble()
        }
}

/**
 * Thread-safe byte-bounded LRU memory cache for static web sub-resources.
 */
class MemoryResourceCache(
    private val maxBytes: Int,
    private val maxSingleEntryBytes: Int = 1024 * 1024
) {
    private val lock = Any()
    private val map = LinkedHashMap<String, CachedResource>(32, 0.75f, true)
    private var usedBytes: Int = 0

    private val hits = AtomicLong(0L)
    private val misses = AtomicLong(0L)
    private val entries = AtomicInteger(0)

    fun get(key: String): CachedResource? {
        val value = synchronized(lock) { map[key] }
        if (value != null) {
            hits.incrementAndGet()
        } else {
            misses.incrementAndGet()
        }
        return value
    }

    fun put(key: String, resource: CachedResource): Boolean {
        val size = resource.sizeBytes
        if (maxBytes <= 0 || size <= 0 || size > maxSingleEntryBytes || size > maxBytes) {
            return false
        }
        synchronized(lock) {
            val existing = map.remove(key)
            if (existing != null) {
                usedBytes -= existing.sizeBytes
            }
            map[key] = resource
            usedBytes += size
            trimToSizeLocked()
            entries.set(map.size)
        }
        return true
    }

    fun clear() {
        synchronized(lock) {
            map.clear()
            usedBytes = 0
            entries.set(0)
        }
    }

    fun currentBytes(): Int = synchronized(lock) { usedBytes }
    fun entryCount(): Int = entries.get()
    fun hitCount(): Long = hits.get()
    fun missCount(): Long = misses.get()

    private fun trimToSizeLocked() {
        val iterator = map.entries.iterator()
        while (usedBytes > maxBytes && iterator.hasNext()) {
            val eldest = iterator.next()
            usedBytes -= eldest.value.sizeBytes
            iterator.remove()
        }
    }
}
