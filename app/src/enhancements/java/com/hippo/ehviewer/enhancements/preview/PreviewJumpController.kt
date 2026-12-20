package com.hippo.ehviewer.enhancements.preview

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.view.View
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.hippo.ehviewer.client.data.GalleryDetail
import com.hippo.ehviewer.client.data.GalleryInfo
import com.hippo.ehviewer.client.data.GalleryPreview
import kotlin.math.abs

/**
 * Stateful controller for GalleryPreviewsScene that tracks preview pagination density,
 * pending image-number jumps, exact thumbnail scrolling, and highlight feedback.
 */
class PreviewJumpController(
    galleryInfo: GalleryInfo?
) {
    private var observedPerPage: Int = 0
    private var pendingTargetImageIndex: Int? = null
    private var highlightedImageIndex: Int? = null

    init {
        if (galleryInfo is GalleryDetail) {
            val detailPreviewSet = galleryInfo.previewSet
            if (detailPreviewSet != null && detailPreviewSet.size() > 0) {
                // Only treat previewSet.size() as full-page density if there are multiple preview pages
                // or if total images matches the set size.
                if (galleryInfo.previewPages > 1 || galleryInfo.pages == detailPreviewSet.size()) {
                    observedPerPage = detailPreviewSet.size()
                }
            }
        }
    }

    fun recordLoadedPage(pageSize: Int, totalPreviewPages: Int, isLastPage: Boolean) {
        if (pageSize <= 0) return
        if (!isLastPage || totalPreviewPages <= 1 || observedPerPage <= 0) {
            observedPerPage = maxOf(observedPerPage, pageSize)
        }
    }

    fun getPreviewPerPage(totalImages: Int, totalPreviewPages: Int): Int {
        return PreviewJumpMath.resolvePreviewPerPage(
            observedPerPage = observedPerPage,
            totalImages = totalImages,
            previewPages = totalPreviewPages
        )
    }

    fun setPendingTargetImageIndex(imageIndexZeroBased: Int) {
        pendingTargetImageIndex = imageIndexZeroBased.coerceAtLeast(0)
    }

    fun clearPendingTarget() {
        pendingTargetImageIndex = null
    }

    fun consumeAndScrollIfPending(
        recyclerView: RecyclerView?,
        items: List<GalleryPreview>?
    ): Boolean {
        val targetIndex = pendingTargetImageIndex ?: return false
        if (recyclerView == null || items.isNullOrEmpty()) {
            return false
        }

        val adapterPos = findAdapterPosition(items, targetIndex)
        if (adapterPos < 0) {
            return false
        }

        pendingTargetImageIndex = null
        highlightedImageIndex = targetIndex
        scrollAndHighlight(recyclerView, adapterPos)
        return true
    }

    fun tryJumpWithinLoadedItems(
        recyclerView: RecyclerView?,
        items: List<GalleryPreview>?,
        targetImageIndexZeroBased: Int
    ): Boolean {
        if (recyclerView == null || items.isNullOrEmpty()) return false
        val exactPos = items.indexOfFirst { it.position == targetImageIndexZeroBased }
        if (exactPos < 0) return false

        pendingTargetImageIndex = null
        highlightedImageIndex = targetImageIndexZeroBased
        scrollAndHighlight(recyclerView, exactPos)
        return true
    }

    private fun findAdapterPosition(items: List<GalleryPreview>, targetImageIndex: Int): Int {
        val exact = items.indexOfFirst { it.position == targetImageIndex }
        if (exact >= 0) return exact

        var bestPos = -1
        var bestDist = Int.MAX_VALUE
        for (i in items.indices) {
            val dist = abs(items[i].position - targetImageIndex)
            if (dist < bestDist) {
                bestDist = dist
                bestPos = i
            }
        }
        return bestPos
    }

    private fun scrollAndHighlight(recyclerView: RecyclerView, adapterPosition: Int) {
        recyclerView.stopScroll()
        when (val lm = recyclerView.layoutManager) {
            is GridLayoutManager -> lm.scrollToPositionWithOffset(adapterPosition, 0)
            is LinearLayoutManager -> lm.scrollToPositionWithOffset(adapterPosition, 0)
            else -> recyclerView.scrollToPosition(adapterPosition)
        }

        recyclerView.post {
            val holder = recyclerView.findViewHolderForAdapterPosition(adapterPosition)
            if (holder != null) {
                pulseView(holder.itemView)
            } else {
                recyclerView.postDelayed({
                    recyclerView.findViewHolderForAdapterPosition(adapterPosition)?.itemView?.let {
                        pulseView(it)
                    }
                }, 120L)
            }
        }
    }

    private fun pulseView(view: View) {
        val scaleX = ObjectAnimator.ofFloat(view, View.SCALE_X, 1f, 1.07f, 1f)
        val scaleY = ObjectAnimator.ofFloat(view, View.SCALE_Y, 1f, 1.07f, 1f)
        val alpha = ObjectAnimator.ofFloat(view, View.ALPHA, 1f, 0.55f, 1f, 0.65f, 1f)
        AnimatorSet().apply {
            duration = 520L
            playTogether(scaleX, scaleY, alpha)
            start()
        }
    }
}
