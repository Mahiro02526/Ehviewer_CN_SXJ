package com.hippo.ehviewer.enhancements.preview

import android.content.Context
import android.view.View
import androidx.appcompat.widget.Toolbar
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.hippo.ehviewer.R
import com.hippo.ehviewer.client.data.GalleryDetail
import com.hippo.ehviewer.client.data.GalleryPreview

/**
 * Facade for minimal-diff Gallery Detail & Preview UX hooks.
 */
object PreviewEnhancements {

    @JvmStatic
    fun formatDetailPreviewLabel(context: Context, gd: GalleryDetail): String {
        val total = gd.pages
        if (total <= 0) {
            return if (gd.previewPages == 1) {
                context.getString(R.string.no_more_previews)
            } else {
                context.getString(R.string.more_previews)
            }
        }
        return if (gd.previewPages == 1) {
            context.getString(R.string.enh_preview_detail_total_single, total)
        } else {
            context.getString(R.string.enh_preview_detail_total_more, total)
        }
    }

    @JvmStatic
    fun updatePreviewHeader(
        sceneRootView: View?,
        context: Context?,
        recyclerView: RecyclerView?,
        items: List<GalleryPreview>?,
        totalImages: Int
    ) {
        if (sceneRootView == null || context == null) return
        val toolbar = sceneRootView.findViewById<Toolbar?>(R.id.toolbar) ?: return

        if (totalImages > 0) {
            toolbar.title = context.getString(R.string.enh_preview_title_with_total, totalImages)
        } else {
            toolbar.setTitle(R.string.gallery_previews)
        }

        val range = resolveVisibleImageRange(recyclerView, items)
        if (range != null && totalImages > 0) {
            toolbar.subtitle = context.getString(
                R.string.enh_preview_subtitle_range,
                range.first,
                range.second,
                totalImages
            )
        } else if (totalImages > 0) {
            toolbar.subtitle = context.getString(R.string.enh_preview_subtitle_total, totalImages)
        } else {
            toolbar.subtitle = null
        }
    }

    @JvmStatic
    fun getTopVisibleImageOneBased(
        recyclerView: RecyclerView?,
        items: List<GalleryPreview>?
    ): Int {
        val range = resolveVisibleImageRange(recyclerView, items)
        return range?.first ?: 1
    }

    @JvmStatic
    fun getVisibleImageRange(
        recyclerView: RecyclerView?,
        items: List<GalleryPreview>?
    ): IntArray? {
        val range = resolveVisibleImageRange(recyclerView, items) ?: return null
        return intArrayOf(range.first, range.second)
    }

    private fun resolveVisibleImageRange(
        recyclerView: RecyclerView?,
        items: List<GalleryPreview>?
    ): Pair<Int, Int>? {
        if (recyclerView == null || items.isNullOrEmpty()) return null
        val lm = recyclerView.layoutManager as? LinearLayoutManager ?: return null
        val firstPos = lm.findFirstVisibleItemPosition()
        val lastPos = lm.findLastVisibleItemPosition()
        if (firstPos == RecyclerView.NO_POSITION || lastPos == RecyclerView.NO_POSITION) {
            return null
        }
        val firstPreview = items.getOrNull(firstPos.coerceIn(0, items.lastIndex)) ?: return null
        val lastPreview = items.getOrNull(lastPos.coerceIn(0, items.lastIndex)) ?: return null
        val startImg = (firstPreview.position + 1).coerceAtLeast(1)
        val endImg = (lastPreview.position + 1).coerceAtLeast(startImg)
        return startImg to endImg
    }
}
