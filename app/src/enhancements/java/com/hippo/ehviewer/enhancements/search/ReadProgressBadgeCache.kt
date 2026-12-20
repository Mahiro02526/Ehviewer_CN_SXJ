package com.hippo.ehviewer.enhancements.search

import android.content.Context
import android.os.Handler
import android.view.View
import android.widget.TextView
import com.hippo.ehviewer.R
import com.hippo.ehviewer.client.data.GalleryInfo
import com.hippo.ehviewer.spider.SpiderQueen
import java.util.concurrent.ExecutorService

/**
 * Thread-safe LRU cache and ViewHolder-safe binder for gallery card read progress badges.
 *
 * Eliminates:
 * 1. Stale RecyclerView ViewHolder races where fast scrolling stamps one gallery's read
 *    progress onto a recycled card belonging to another gallery.
 * 2. Redundant disk reads of SpiderInfo on every scroll pass.
 */
object ReadProgressBadgeCache {

    private const val MAX_CACHE_ENTRIES = 512

    private val cache = object : LinkedHashMap<Long, Int>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Int>?): Boolean {
            return size > MAX_CACHE_ENTRIES
        }
    }

    @JvmStatic
    @Synchronized
    fun get(gid: Long): Int? = cache[gid]

    @JvmStatic
    @Synchronized
    fun update(gid: Long, startPageZeroBased: Int) {
        if (gid > 0) {
            cache[gid] = startPageZeroBased.coerceAtLeast(0)
        }
    }

    @JvmStatic
    @Synchronized
    fun clear() {
        cache.clear()
    }

    /**
     * Pure badge formatter:
     * - Finished (`startPage >= totalPages - 1` and `totalPages > 1` or `startPage > 0`): `"✓ 320P"`
     * - In-progress (`startPage > 0`): `"42/320P"`
     * - Unread (`startPage <= 0`): `"320P"`
     */
    @JvmStatic
    fun formatProgressBadge(startPageZeroBased: Int, totalPages: Int): String {
        if (totalPages <= 0) return ""
        return when {
            startPageZeroBased > 0 && startPageZeroBased >= totalPages - 1 -> "✓ ${totalPages}P"
            startPageZeroBased > 0 -> "${startPageZeroBased + 1}/${totalPages}P"
            else -> "${totalPages}P"
        }
    }

    @JvmStatic
    fun bindAsync(
        context: Context,
        pagesView: TextView,
        galleryInfo: GalleryInfo,
        showReadProgress: Boolean,
        executor: ExecutorService,
        mainHandler: Handler
    ) {
        val gid = galleryInfo.gid
        val totalPages = galleryInfo.pages
        pagesView.setTag(R.id.enh_tag_progress_gid, gid)
        pagesView.visibility = View.VISIBLE

        if (!showReadProgress) {
            pagesView.text = "${totalPages}P"
            return
        }

        val cached = get(gid)
        if (cached != null) {
            pagesView.text = formatProgressBadge(cached, totalPages)
            return
        }

        pagesView.text = "${totalPages}P"
        val appContext = context.applicationContext
        executor.submit {
            val startPage = try {
                SpiderQueen.findStartPage(appContext, galleryInfo)
            } catch (_: Throwable) {
                0
            }
            update(gid, startPage)
            mainHandler.post {
                val boundGid = pagesView.getTag(R.id.enh_tag_progress_gid) as? Long
                if (boundGid == gid) {
                    pagesView.text = formatProgressBadge(startPage, totalPages)
                }
            }
        }
    }
}
