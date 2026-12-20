package com.hippo.ehviewer.enhancements.reader

/**
 * Pure layout planner mapping logical page indices (0..totalPages-1) into single or
 * dual-page spreads for horizontal paged reading (LTR and RTL).
 *
 * Handles:
 * - Standalone cover page (page 0 alone when [coverOffset] is true).
 * - Wide landscape double-page art ([widePageIndices] always render solo).
 * - Proper visual left/right slot ordering for both LTR and Japanese RTL manga reading.
 */
object SpreadLayoutPlanner {

    data class SpreadItem(
        val primaryIndex: Int,
        val secondaryIndex: Int? = null
    ) {
        val isDual: Boolean get() = secondaryIndex != null

        fun containsPage(pageIndex: Int): Boolean =
            pageIndex == primaryIndex || pageIndex == secondaryIndex

        fun pageIndices(): List<Int> =
            if (secondaryIndex != null) listOf(primaryIndex, secondaryIndex) else listOf(primaryIndex)
    }

    @JvmStatic
    fun buildSpreads(
        totalPages: Int,
        dualPageEnabled: Boolean,
        coverOffset: Boolean,
        widePageIndices: Set<Int> = emptySet()
    ): List<SpreadItem> {
        if (totalPages <= 0) return emptyList()

        if (!dualPageEnabled) {
            return List(totalPages) { SpreadItem(it, null) }
        }

        val result = ArrayList<SpreadItem>((totalPages + 1) / 2 + 1)
        var i = 0

        if (coverOffset && totalPages > 0) {
            result.add(SpreadItem(0, null))
            i = 1
        }

        while (i < totalPages) {
            if (i in widePageIndices) {
                result.add(SpreadItem(i, null))
                i += 1
                continue
            }

            val next = i + 1
            if (next < totalPages && next !in widePageIndices) {
                result.add(SpreadItem(i, next))
                i += 2
            } else {
                result.add(SpreadItem(i, null))
                i += 1
            }
        }
        return result
    }

    @JvmStatic
    fun spreadPositionForPage(spreads: List<SpreadItem>, pageIndex: Int): Int {
        if (spreads.isEmpty()) return 0
        val clamped = pageIndex.coerceAtLeast(0)
        // Binary search since primaryIndex is strictly increasing.
        var low = 0
        var high = spreads.lastIndex
        while (low <= high) {
            val mid = (low + high) ushr 1
            val item = spreads[mid]
            when {
                item.containsPage(clamped) -> return mid
                clamped < item.primaryIndex -> high = mid - 1
                else -> low = mid + 1
            }
        }
        return low.coerceIn(0, spreads.lastIndex)
    }

    /**
     * Returns (leftSlotPageIndex, rightSlotPageIndex) for rendering a spread horizontally.
     * - Single-page spread: (primaryIndex, null)
     * - Dual-page LTR: (primaryIndex, secondaryIndex)
     * - Dual-page RTL (manga): (secondaryIndex, primaryIndex) so earlier page sits on the right
     */
    @JvmStatic
    fun visualSlots(spread: SpreadItem, isRtl: Boolean): Pair<Int?, Int?> {
        val secondary = spread.secondaryIndex ?: return spread.primaryIndex to null
        return if (isRtl) {
            secondary to spread.primaryIndex
        } else {
            spread.primaryIndex to secondary
        }
    }
}
