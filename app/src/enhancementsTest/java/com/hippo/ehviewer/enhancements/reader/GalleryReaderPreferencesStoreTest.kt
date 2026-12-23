package com.hippo.ehviewer.enhancements.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryReaderPreferencesStoreTest {

    @Test
    fun directionMapSerializesParsesAndEvictsOldestLru() {
        val map = LinkedHashMap<Long, Int>()
        map[101L] = 0
        map[202L] = 1
        map[303L] = 2

        GalleryReaderPreferencesStore.trimLru(map, maxEntries = 2)
        assertFalse(map.containsKey(101L))
        assertEquals(mapOf(202L to 1, 303L to 2), map)

        val encoded = GalleryReaderPreferencesStore.serializeDirectionMap(map)
        val decoded = GalleryReaderPreferencesStore.parseDirectionMap(encoded)
        assertEquals(map, decoded)
    }

    @Test
    fun bookmarksToggleMaintainsSortedUniquePagesAndRoundTrips() {
        val (afterAdd1, added1) = GalleryReaderPreferencesStore.toggleBookmarkInList(emptyList(), 18)
        assertTrue(added1)
        assertEquals(listOf(18), afterAdd1)

        val (afterAdd2, added2) = GalleryReaderPreferencesStore.toggleBookmarkInList(afterAdd1, 4)
        assertTrue(added2)
        assertEquals(listOf(4, 18), afterAdd2)

        val (afterRemove, added3) = GalleryReaderPreferencesStore.toggleBookmarkInList(afterAdd2, 18)
        assertFalse(added3)
        assertEquals(listOf(4), afterRemove)

        val raw = GalleryReaderPreferencesStore.serializeBookmarkMap(mapOf(999L to listOf(12, 2, 12, 7)))
        val parsed = GalleryReaderPreferencesStore.parseBookmarkMap(raw)
        assertEquals(listOf(2, 7, 12), parsed[999L])
    }

    @Test
    fun malformedStorageStringsAreIgnoredSafely() {
        assertTrue(GalleryReaderPreferencesStore.parseDirectionMap("bad:entry;::;notanumber:1;-5:2").isEmpty())
        val parsed = GalleryReaderPreferencesStore.parseBookmarkMap("junk;123:5,abc,-1,2;456:")
        assertEquals(mapOf(123L to listOf(2, 5)), parsed)
    }

    @Test
    fun preloadAheadUpdateExpandsPrefetchAndRetentionWindow() {
        val planner = DirectionalPrefetchPlanner(prefetchAhead = 3, prefetchBehind = 1, maxConcurrentRequests = 3)
        planner.updatePreloadAhead(8)
        assertEquals(8, planner.currentPreloadAhead())

        val plan = planner.computePlan(
            totalPages = 30,
            firstVisible = 5,
            lastVisible = 5,
            scrollDirection = 1,
            loadedPages = setOf(5),
            inFlightPages = emptySet(),
            failedPages = emptySet(),
            lowMemory = false
        )
        // With preloadAhead=8 -> maxConcurrentRequests = 8.coerceIn(4, 6) = 6 pages queued immediately ahead
        assertEquals(listOf(6, 7, 8, 9, 10, 11), plan.pagesToRequest)
    }
}
