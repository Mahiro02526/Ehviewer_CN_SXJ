package com.hippo.ehviewer.enhancements.preview

/**
 * Bounded, deterministic in-memory cache and prefetch planner for E-Hentai preview pages.
 *
 * Avoids redundant network fetches when opening GalleryPreviewsScene (seeds page 0 from
 * GalleryDetail) and prefetches adjacent preview pages (+1 ahead, -1 behind) so scrolling
 * across thumbnail pagination boundaries feels continuous.
 */
class PreviewPagePrefetchCache<T>(
    private val maxCachedPages: Int = 8,
    private val maxConcurrentPrefetches: Int = 2
) {
    private val cache = LinkedHashMap<Int, T>(maxCachedPages + 2, 0.75f, true)
    private val inFlight = LinkedHashSet<Int>()

    @Synchronized
    fun get(page: Int): T? = cache[page]

    @Synchronized
    fun contains(page: Int): Boolean = page in cache

    @Synchronized
    fun put(page: Int, value: T) {
        if (page < 0) return
        inFlight.remove(page)
        cache[page] = value
        trimToSize()
    }

    @Synchronized
    fun invalidate(page: Int) {
        cache.remove(page)
        inFlight.remove(page)
    }

    @Synchronized
    fun clear() {
        cache.clear()
        inFlight.clear()
    }

    @Synchronized
    fun markInFlight(page: Int): Boolean {
        if (page < 0 || page in cache || page in inFlight) {
            return false
        }
        inFlight.add(page)
        return true
    }

    @Synchronized
    fun finishInFlight(page: Int) {
        inFlight.remove(page)
    }

    /**
     * Computes adjacent preview pages to prefetch given the current page, total preview pages,
     * and scroll direction (+1 forward, -1 backward).
     */
    @Synchronized
    fun computePagesToPrefetch(
        currentPage: Int,
        totalPreviewPages: Int,
        scrollDirection: Int = 1
    ): List<Int> {
        if (currentPage < 0 || totalPreviewPages <= 1) {
            return emptyList()
        }
        val slotsAvailable = (maxConcurrentPrefetches - inFlight.size).coerceAtLeast(0)
        if (slotsAvailable == 0) {
            return emptyList()
        }

        val candidates = if (scrollDirection >= 0) {
            listOf(currentPage + 1, currentPage - 1)
        } else {
            listOf(currentPage - 1, currentPage + 1)
        }

        val selected = ArrayList<Int>(slotsAvailable)
        for (candidate in candidates) {
            if (selected.size >= slotsAvailable) break
            if (candidate in 0 until totalPreviewPages &&
                candidate !in cache &&
                candidate !in inFlight
            ) {
                selected.add(candidate)
            }
        }
        return selected
    }

    private fun trimToSize() {
        val iterator = cache.entries.iterator()
        while (cache.size > maxCachedPages && iterator.hasNext()) {
            iterator.next()
            iterator.remove()
        }
    }
}
