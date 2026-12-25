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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryResourceCacheTest {

    @Test
    fun evictsLeastRecentlyUsedEntriesWithinByteBudget() {
        val cache = MemoryResourceCache(maxBytes = 100, maxSingleEntryBytes = 60)

        assertTrue(cache.put("a.js", CachedResource("application/javascript", "utf-8", ByteArray(40))))
        assertTrue(cache.put("b.css", CachedResource("text/css", "utf-8", ByteArray(40))))
        assertEquals(80, cache.currentBytes())

        // Touch a.js so b.css becomes LRU
        assertNotNull(cache.get("a.js"))
        assertEquals(1L, cache.hitCount())

        // Inserting 40 bytes pushes total to 120 -> must evict b.css
        assertTrue(cache.put("c.js", CachedResource("application/javascript", "utf-8", ByteArray(40))))
        assertEquals(80, cache.currentBytes())
        assertNull(cache.get("b.css"))
        assertNotNull(cache.get("a.js"))
        assertNotNull(cache.get("c.js"))
        assertEquals(1L, cache.missCount())
    }

    @Test
    fun rejectsOversizedSingleResource() {
        val cache = MemoryResourceCache(maxBytes = 1024, maxSingleEntryBytes = 256)
        assertFalse(cache.put("huge.png", CachedResource("image/png", "utf-8", ByteArray(300))))
        assertEquals(0, cache.entryCount())
        assertEquals(0, cache.currentBytes())
    }
}
