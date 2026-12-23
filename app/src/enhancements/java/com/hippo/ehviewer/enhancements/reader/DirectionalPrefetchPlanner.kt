package com.hippo.ehviewer.enhancements.reader

/**
 * Pure, deterministic planner for directional rate-limit-aware prefetching and bounded
 * memory window eviction in the Vertical/Webtoon Modern Reader.
 */
class DirectionalPrefetchPlanner(
    private var prefetchAhead: Int = 3,
    private val prefetchBehind: Int = 1,
    private var maxConcurrentRequests: Int = 3,
    private var retainRadiusNormal: Int = 5,
    private val retainRadiusLowMemory: Int = 1
) {

    fun updatePreloadAhead(pages: Int) {
        val clamped = pages.coerceIn(1, 12)
        prefetchAhead = clamped
        retainRadiusNormal = (clamped + 2).coerceAtLeast(5)
        maxConcurrentRequests = clamped.coerceIn(4, 6)
    }

    fun currentPreloadAhead(): Int = prefetchAhead

    fun currentRetainRadius(): Int = retainRadiusNormal

    data class Plan(
        val pagesToRequest: List<Int>,
        val pagesToCancel: List<Int>,
        val pagesToEvict: List<Int>
    )

    /**
     * Computes pages to request, cancel, and evict given the current viewport state.
     *
     * @param totalPages Total gallery page count.
     * @param firstVisible First visible adapter position (inclusive).
     * @param lastVisible Last visible adapter position (inclusive).
     * @param scrollDirection +1 when scrolling downward (forward), -1 when scrolling upward.
     * @param loadedPages Set of page indices currently decoded and retained in memory.
     * @param inFlightPages Set of page indices currently requested from GalleryProvider.
     * @param failedPages Set of page indices currently in ERROR state (manual retry required).
     * @param lowMemory Whether memory trim is active.
     */
    fun computePlan(
        totalPages: Int,
        firstVisible: Int,
        lastVisible: Int,
        scrollDirection: Int,
        loadedPages: Set<Int>,
        inFlightPages: Set<Int>,
        failedPages: Set<Int>,
        lowMemory: Boolean = false
    ): Plan {
        if (totalPages <= 0 || firstVisible < 0 || lastVisible < firstVisible) {
            return Plan(emptyList(), emptyList(), emptyList())
        }

        val clampedFirst = firstVisible.coerceIn(0, totalPages - 1)
        val clampedLast = lastVisible.coerceIn(clampedFirst, totalPages - 1)
        val retainRadius = if (lowMemory) retainRadiusLowMemory else retainRadiusNormal

        val retainStart = (clampedFirst - retainRadius).coerceAtLeast(0)
        val retainEnd = (clampedLast + retainRadius).coerceAtMost(totalPages - 1)

        // 1. Evict decoded pages outside retention window to keep GIF/bitmap memory bounded.
        val pagesToEvict = loadedPages
            .filter { it < retainStart || it > retainEnd }
            .sorted()

        // 2. Build priority-ordered desired request window: visible pages first, then directional ahead, then behind.
        val forward = scrollDirection >= 0
        val desiredOrder = LinkedHashSet<Int>()

        // Visible pages always get highest priority.
        if (forward) {
            for (i in clampedFirst..clampedLast) desiredOrder.add(i)
        } else {
            for (i in clampedLast downTo clampedFirst) desiredOrder.add(i)
        }

        if (!lowMemory) {
            if (forward) {
                for (offset in 1..prefetchAhead) {
                    val idx = clampedLast + offset
                    if (idx < totalPages) desiredOrder.add(idx)
                }
                for (offset in 1..prefetchBehind) {
                    val idx = clampedFirst - offset
                    if (idx >= 0) desiredOrder.add(idx)
                }
            } else {
                for (offset in 1..prefetchAhead) {
                    val idx = clampedFirst - offset
                    if (idx >= 0) desiredOrder.add(idx)
                }
                for (offset in 1..prefetchBehind) {
                    val idx = clampedLast + offset
                    if (idx < totalPages) desiredOrder.add(idx)
                }
            }
        }

        // 3. Cancel in-flight requests outside retention window (prevents wasting E-Hentai quota after fast flings).
        val cancelWindowStart = (clampedFirst - retainRadius).coerceAtLeast(0)
        val cancelWindowEnd = (clampedLast + retainRadius).coerceAtMost(totalPages - 1)
        val pagesToCancel = inFlightPages
            .filter { it !in desiredOrder && (it < cancelWindowStart || it > cancelWindowEnd) }
            .sorted()

        val activeInFlightCount = (inFlightPages - pagesToCancel.toSet()).size
        val remainingSlots = (maxConcurrentRequests - activeInFlightCount).coerceAtLeast(0)

        // 4. Always allow visible unloaded pages (bypass cap only if needed to avoid blank screen),
        //    and throttle background prefetch strictly to maxConcurrentRequests.
        val pagesToRequest = ArrayList<Int>()
        var slotsLeft = remainingSlots
        for (idx in desiredOrder) {
            if (idx in loadedPages || idx in inFlightPages || idx in failedPages) {
                continue
            }
            val isVisible = idx in clampedFirst..clampedLast
            if (isVisible) {
                pagesToRequest.add(idx)
                if (slotsLeft > 0) slotsLeft--
            } else if (slotsLeft > 0) {
                pagesToRequest.add(idx)
                slotsLeft--
            }
        }

        return Plan(
            pagesToRequest = pagesToRequest,
            pagesToCancel = pagesToCancel,
            pagesToEvict = pagesToEvict
        )
    }
}
