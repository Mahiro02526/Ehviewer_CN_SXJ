package com.hippo.ehviewer.enhancements.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpreadLayoutPlannerTest {

    @Test
    fun singlePageModeMapsOneToOne() {
        val spreads = SpreadLayoutPlanner.buildSpreads(
            totalPages = 4,
            dualPageEnabled = false,
            coverOffset = true
        )
        assertEquals(4, spreads.size)
        assertEquals(SpreadLayoutPlanner.SpreadItem(0, null), spreads[0])
        assertEquals(SpreadLayoutPlanner.SpreadItem(3, null), spreads[3])
        assertFalse(spreads[1].isDual)
    }

    @Test
    fun dualPageWithCoverOffsetKeepsCoverSoloAndPairsRemaining() {
        val spreads = SpreadLayoutPlanner.buildSpreads(
            totalPages = 6,
            dualPageEnabled = true,
            coverOffset = true
        )
        // [0], [1,2], [3,4], [5]
        assertEquals(
            listOf(
                SpreadLayoutPlanner.SpreadItem(0, null),
                SpreadLayoutPlanner.SpreadItem(1, 2),
                SpreadLayoutPlanner.SpreadItem(3, 4),
                SpreadLayoutPlanner.SpreadItem(5, null)
            ),
            spreads
        )
        assertTrue(spreads[1].isDual)
        assertEquals(0, SpreadLayoutPlanner.spreadPositionForPage(spreads, 0))
        assertEquals(1, SpreadLayoutPlanner.spreadPositionForPage(spreads, 1))
        assertEquals(1, SpreadLayoutPlanner.spreadPositionForPage(spreads, 2))
        assertEquals(2, SpreadLayoutPlanner.spreadPositionForPage(spreads, 4))
        assertEquals(3, SpreadLayoutPlanner.spreadPositionForPage(spreads, 5))
    }

    @Test
    fun dualPageWithoutCoverOffsetPairsFromPageZero() {
        val spreads = SpreadLayoutPlanner.buildSpreads(
            totalPages = 5,
            dualPageEnabled = true,
            coverOffset = false
        )
        assertEquals(
            listOf(
                SpreadLayoutPlanner.SpreadItem(0, 1),
                SpreadLayoutPlanner.SpreadItem(2, 3),
                SpreadLayoutPlanner.SpreadItem(4, null)
            ),
            spreads
        )
    }

    @Test
    fun wideLandscapePagesRenderSoloWithoutBreakingPairing() {
        val spreads = SpreadLayoutPlanner.buildSpreads(
            totalPages = 6,
            dualPageEnabled = true,
            coverOffset = true,
            widePageIndices = setOf(2)
        )
        // Page 0 solo (cover), page 1 solo (cannot pair with wide page 2), page 2 solo (wide), [3,4], [5]
        assertEquals(
            listOf(
                SpreadLayoutPlanner.SpreadItem(0, null),
                SpreadLayoutPlanner.SpreadItem(1, null),
                SpreadLayoutPlanner.SpreadItem(2, null),
                SpreadLayoutPlanner.SpreadItem(3, 4),
                SpreadLayoutPlanner.SpreadItem(5, null)
            ),
            spreads
        )
        assertEquals(2, SpreadLayoutPlanner.spreadPositionForPage(spreads, 2))
        assertEquals(3, SpreadLayoutPlanner.spreadPositionForPage(spreads, 4))
    }

    @Test
    fun visualSlotsHonorLtrAndRtlMangaReadingOrder() {
        val dual = SpreadLayoutPlanner.SpreadItem(1, 2)
        assertEquals(1 to 2, SpreadLayoutPlanner.visualSlots(dual, isRtl = false))
        assertEquals(2 to 1, SpreadLayoutPlanner.visualSlots(dual, isRtl = true))

        val solo = SpreadLayoutPlanner.SpreadItem(0, null)
        assertEquals(0 to null, SpreadLayoutPlanner.visualSlots(solo, isRtl = false))
        assertEquals(0 to null, SpreadLayoutPlanner.visualSlots(solo, isRtl = true))
    }
}
