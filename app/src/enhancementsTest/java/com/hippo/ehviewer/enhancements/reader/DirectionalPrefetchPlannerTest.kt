package com.hippo.ehviewer.enhancements.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectionalPrefetchPlannerTest {

    private val planner = DirectionalPrefetchPlanner(
        prefetchAhead = 3,
        prefetchBehind = 1,
        maxConcurrentRequests = 3,
        retainRadiusNormal = 5,
        retainRadiusLowMemory = 1
    )

    @Test
    fun downwardScrollPrioritizesVisibleThenAheadRespectingConcurrencyCap() {
        val plan = planner.computePlan(
            totalPages = 50,
            firstVisible = 10,
            lastVisible = 11,
            scrollDirection = 1,
            loadedPages = setOf(10),
            inFlightPages = setOf(11),
            failedPages = emptySet(),
            lowMemory = false
        )

        // 1 in-flight (11), cap = 3 -> 2 background prefetch slots ahead (12, 13)
        assertEquals(listOf(12, 13), plan.pagesToRequest)
        assertTrue(plan.pagesToCancel.isEmpty())
        assertTrue(plan.pagesToEvict.isEmpty())
    }

    @Test
    fun upwardScrollPrefetchesBehindCurrentTopFirst() {
        val plan = planner.computePlan(
            totalPages = 50,
            firstVisible = 20,
            lastVisible = 21,
            scrollDirection = -1,
            loadedPages = setOf(20, 21),
            inFlightPages = emptySet(),
            failedPages = emptySet(),
            lowMemory = false
        )

        assertEquals(listOf(19, 18, 17), plan.pagesToRequest)
    }

    @Test
    fun fastFlingCancelsStaleInFlightAndEvictsOutOfWindowLoadedPages() {
        val plan = planner.computePlan(
            totalPages = 100,
            firstVisible = 40,
            lastVisible = 41,
            scrollDirection = 1,
            loadedPages = setOf(5, 10, 35, 40, 41, 46, 60),
            inFlightPages = setOf(12, 13, 42),
            failedPages = setOf(43),
            lowMemory = false
        )

        // Retain window: [35..46] -> evict 5, 10, 60
        assertEquals(listOf(5, 10, 60), plan.pagesToEvict)
        // Cancel stale in-flight 12, 13 (keep 42)
        assertEquals(listOf(12, 13), plan.pagesToCancel)
        // Failed page 43 must not be auto-retried; remaining 2 slots request 44 (ahead) and 39 (behind)
        assertEquals(listOf(44, 39), plan.pagesToRequest)
    }

    @Test
    fun lowMemoryTightensRetentionWindowAndSkipsBackgroundPrefetch() {
        val plan = planner.computePlan(
            totalPages = 50,
            firstVisible = 10,
            lastVisible = 11,
            scrollDirection = 1,
            loadedPages = setOf(8, 9, 10, 11, 12, 13),
            inFlightPages = emptySet(),
            failedPages = emptySet(),
            lowMemory = true
        )

        // Low-memory retain window: [9..12] -> evict 8 and 13
        assertEquals(listOf(8, 13), plan.pagesToEvict)
        assertTrue(plan.pagesToRequest.isEmpty())
    }

    @Test
    fun visibleUnloadedPagesAreNeverStarvedEvenWhenInFlightCapIsFull() {
        val plan = planner.computePlan(
            totalPages = 50,
            firstVisible = 10,
            lastVisible = 11,
            scrollDirection = 1,
            loadedPages = emptySet(),
            inFlightPages = setOf(12, 13, 14),
            failedPages = emptySet(),
            lowMemory = false
        )

        assertEquals(listOf(10, 11), plan.pagesToRequest)
    }
}
