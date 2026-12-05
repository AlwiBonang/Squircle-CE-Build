/*
 * Copyright Squircle CE contributors.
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

package com.blacksquircle.ui.feature.editor.ui.editor.completion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DirectoryCacheTest {

    private var now = 0L
    private val cache = DirectoryCache(maxDirectories = 2, clock = { now })
    private var loads = 0

    private fun get(key: String, ttl: Long = 1000, stamp: Long? = null, result: List<PathEntry>? = listOf(PathEntry("a", false))) =
        cache.get(key, ttl, { stamp }) { loads++; result }

    @Test
    fun `second read is served from the cache`() {
        get("/a")
        get("/a")
        assertEquals(1, loads)
    }

    @Test
    fun `entries expire after the ttl`() {
        get("/a")
        now = 999
        get("/a")
        assertEquals(1, loads)
        now = 1000
        get("/a")
        assertEquals(2, loads)
    }

    @Test
    fun `a changed directory stamp forces a reload`() {
        get("/a", stamp = 5)
        get("/a", stamp = 5)
        assertEquals(1, loads)
        get("/a", stamp = 6)
        assertEquals(2, loads)
    }

    @Test
    fun `missing directories are rechecked quickly`() {
        assertNull(get("/nope", ttl = 60_000, result = null))
        now = 1_000
        get("/nope", ttl = 60_000, result = null)
        assertEquals(1, loads)
        now = 2_000
        get("/nope", ttl = 60_000, result = null)
        assertEquals(2, loads)
    }

    @Test
    fun `explorer changes drop everything`() {
        cache.sync(1)
        get("/a")
        cache.sync(1)
        get("/a")
        assertEquals(1, loads)
        cache.sync(2)
        get("/a")
        assertEquals(2, loads)
    }

    @Test
    fun `least recently used directory is evicted`() {
        get("/a")
        get("/b")
        get("/a")
        get("/c")
        assertEquals(3, loads)
        get("/a")
        assertEquals(3, loads)
        get("/b")
        assertEquals(4, loads)
    }
}
