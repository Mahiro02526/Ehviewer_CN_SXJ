package com.hippo.ehviewer.enhancements.preview

import android.util.Pair
import com.hippo.ehviewer.client.EhClient
import com.hippo.ehviewer.client.EhRequest
import com.hippo.ehviewer.client.EhUrl
import com.hippo.ehviewer.client.data.GalleryDetail
import com.hippo.ehviewer.client.data.GalleryInfo
import com.hippo.ehviewer.client.data.PreviewSet

/**
 * Coordinates silent background prefetching of adjacent E-Hentai preview pages (+1 / -1)
 * using EhClient, plus instant page-0 seeding from GalleryDetail.
 */
class PreviewPrefetchCoordinator(
    private val client: EhClient?,
    private val galleryInfo: GalleryInfo?
) {
    private val cache = PreviewPagePrefetchCache<Pair<PreviewSet, Int>>(
        maxCachedPages = 8,
        maxConcurrentPrefetches = 2
    )
    private val activeRequests = HashMap<Int, EhRequest>()

    @Volatile
    private var destroyed = false

    init {
        if (galleryInfo is GalleryDetail) {
            val detailPreviewSet = galleryInfo.previewSet
            if (detailPreviewSet != null && detailPreviewSet.size() > 0 && galleryInfo.previewPages > 0) {
                cache.put(0, Pair(detailPreviewSet, galleryInfo.previewPages))
            }
        }
    }

    fun getCachedPage(page: Int): Pair<PreviewSet, Int>? = cache.get(page)

    fun putLoadedPage(page: Int, result: Pair<PreviewSet, Int>) {
        if (page >= 0) {
            cache.put(page, result)
        }
    }

    fun invalidatePage(page: Int) {
        cache.invalidate(page)
    }

    fun clearCache() {
        cancelPrefetches()
        cache.clear()
    }

    fun prefetchAround(currentPage: Int, totalPreviewPages: Int, scrollDirection: Int) {
        val ehClient = client ?: return
        val info = galleryInfo ?: return
        if (destroyed || totalPreviewPages <= 1) return

        val pagesToFetch = cache.computePagesToPrefetch(
            currentPage = currentPage,
            totalPreviewPages = totalPreviewPages,
            scrollDirection = scrollDirection
        )
        for (targetPage in pagesToFetch) {
            if (!cache.markInFlight(targetPage)) continue
            val url = EhUrl.getGalleryDetailUrl(info.gid, info.token, targetPage, false)
            val request = EhRequest()
                .setMethod(EhClient.METHOD_GET_PREVIEW_SET)
                .setArgs(url)
                .setCallback(object : EhClient.Callback<Pair<PreviewSet, Int>> {
                    override fun onSuccess(result: Pair<PreviewSet, Int>?) {
                        synchronized(activeRequests) {
                            activeRequests.remove(targetPage)
                        }
                        if (!destroyed && result != null && result.first != null) {
                            cache.put(targetPage, result)
                        } else {
                            cache.finishInFlight(targetPage)
                        }
                    }

                    override fun onFailure(e: Exception?) {
                        synchronized(activeRequests) {
                            activeRequests.remove(targetPage)
                        }
                        cache.finishInFlight(targetPage)
                    }

                    override fun onCancel() {
                        synchronized(activeRequests) {
                            activeRequests.remove(targetPage)
                        }
                        cache.finishInFlight(targetPage)
                    }
                })

            synchronized(activeRequests) {
                if (destroyed) {
                    cache.finishInFlight(targetPage)
                    return
                }
                activeRequests[targetPage] = request
            }
            ehClient.execute(request)
        }
    }

    fun cancelPrefetches() {
        val pending: List<EhRequest>
        synchronized(activeRequests) {
            pending = activeRequests.values.toList()
            activeRequests.clear()
        }
        for (req in pending) {
            req.cancel()
        }
    }

    fun destroy() {
        destroyed = true
        cancelPrefetches()
        cache.clear()
    }
}
