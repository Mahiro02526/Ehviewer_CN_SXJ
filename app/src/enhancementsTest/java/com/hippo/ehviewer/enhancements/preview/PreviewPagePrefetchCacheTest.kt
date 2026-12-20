package com.hippo.ehviewer.enhancements.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewPagePrefetchCacheTest {

    @Test
    fun computePagesToPrefetch_prioritizesDirectionAndRespectsBounds() {
        val cache = PreviewPagePrefetchCache<String>(maxCachedPages = 8, maxConcurrentPrefetches = 2)
        cache.put(2, "page-2")

        // Scrolling forward from page 2 -> +1 (page 3) first, then -1 (page 1)
        assertEquals(listOf(3, 1), cache.computePagesToPrefetch(2, totalPreviewPages = 5, scrollDirection = 1))

        // Scrolling backward from page 2 -> -1 (page 1) first, then +1 (page 3)
        assertEquals(listOf(1, 3), cache.computePagesToPrefetch(2, totalPreviewPages = 5, scrollDirection = -1))

        // At page 0 -> only page 1
        assertEquals(listOf(1), cache.computePagesToPrefetch(0, totalPreviewPages = 5, scrollDirection = 1))

        // Single-page gallery -> nothing to prefetch
        assertTrue(cache.computePagesToPrefetch(0, totalPreviewPages = 1, scrollDirection = 1).isEmpty())
    }

    @Test
    fun markInFlightDeduplicatesAndRespectsConcurrencyCap() {
        val cache = PreviewPagePrefetchCache<String>(maxCachedPages = 8, maxConcurrentPrefetches = 2)
        assertTrue(cache.markInFlight(1))
        assertFalse(cache.markInFlight(1)) // duplicate

        // 1 in-flight -> only 1 slot left -> picks page 3 (ahead) and skips page 1 (in-flight)
        assertEquals(listOf(3), cache.computePagesToPrefetch(2, totalPreviewPages = 5, scrollDirection = 1))

        assertTrue(cache.markInFlight(3))
        // Cap reached (2 in-flight) -> 0 slots
        assertTrue(cache.computePagesToPrefetch(4, totalPreviewPages = 10, scrollDirection = 1).isEmpty())

        // Completing page 1 frees slot and populates cache
        cache.put(1, "page-1")
        assertEquals("page-1", cache.get(1))
        assertFalse(cache.markInFlight(1)) // already cached
    }

    @Test
    fun lruEvictionAndExplicitInvalidateWorkCorrectly() {
        val cache = PreviewPagePrefetchCache<String>(maxCachedPages = 3, maxConcurrentPrefetches = 2)
        cache.put(0, "p0")
        cache.put(1, "p1")
        cache.put(2, "p2")
        // Touch page 0 so page 1 becomes least recently used
        assertEquals("p0", cache.get(0))

        cache.put(3, "p3")
        assertNull(cache.get(1))
        assertEquals("p0", cache.get(0))
        assertEquals("p2", cache.get(2))
        assertEquals("p3", cache.get(3))

        cache.invalidate(2)
        assertNull(cache.get(2))
        assertTrue(cache.markInFlight(2))
    }
}
