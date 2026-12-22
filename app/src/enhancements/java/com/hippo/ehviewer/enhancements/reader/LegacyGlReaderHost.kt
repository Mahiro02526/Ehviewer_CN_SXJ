package com.hippo.ehviewer.enhancements.reader

import android.view.MotionEvent
import android.view.View
import com.hippo.lib.glgallery.GalleryView
import com.hippo.lib.glview.view.GLRootView

/**
 * Thin adapter wrapping SXJ's existing GLRootView + GalleryView so legacy GL rendering
 * stays untouched behind the ReaderHost seam as an opt-out fallback.
 */
class LegacyGlReaderHost(
    private val glRootView: GLRootView,
    private val galleryView: GalleryView,
    private val onGenericMotionHandler: (MotionEvent) -> Boolean,
    private val onRequestModernEngineSwitch: () -> Unit,
    private val isModernEngineEnabled: () -> Boolean,
    private val onCleanup: () -> Unit
) : ReaderHost {

    override fun getLayoutMode(): Int = galleryView.layoutMode

    override fun onResume() {
        glRootView.onResume()
    }

    override fun onPause() {
        glRootView.onPause()
    }

    override fun onTrimMemory(level: Int) = Unit

    override fun onDestroy() {
        onCleanup()
    }

    override fun setCurrentPage(index: Int) {
        galleryView.setCurrentPage(index)
    }

    override fun refreshPage(index: Int) = Unit

    override fun pageLeft() {
        galleryView.pageLeft()
    }

    override fun pageRight() {
        galleryView.pageRight()
    }

    override fun setLayoutMode(@GalleryView.LayoutMode layoutMode: Int) {
        if (isModernEngineEnabled()) {
            onRequestModernEngineSwitch()
            return
        }
        galleryView.layoutMode = layoutMode
    }

    override fun setScaleMode(@GalleryView.ScaleMode scaleMode: Int) {
        galleryView.setScaleMode(scaleMode)
    }

    override fun setStartPosition(@GalleryView.StartPosition startPosition: Int) {
        galleryView.setStartPosition(startPosition)
    }

    override fun setPageInterval(pagerIntervalPx: Int, scrollIntervalPx: Int) {
        galleryView.setPagerInterval(pagerIntervalPx)
        galleryView.setScrollInterval(scrollIntervalPx)
    }

    override fun setMaxConcurrentGifAnimations(maxConcurrent: Int) = Unit

    override fun setGifPlaybackCount(playCount: Int) = Unit

    override fun isPageAnimated(index: Int): Boolean = false

    override fun replayPageAnimation(index: Int): Boolean = false

    override fun setDualPageConfig(dualPageEnabled: Boolean, coverOffset: Boolean) = Unit

    override fun setPreloadAhead(pages: Int) = Unit

    override fun getFailedPageCount(): Int = 0

    override fun retryAllFailedPages(): Int = 0

    override fun toggleSmoothAutoScroll(): Boolean = false

    override fun isSmoothAutoScrollActive(): Boolean = false

    override fun stopSmoothAutoScroll() = Unit

    override fun onGenericMotion(event: MotionEvent): Boolean = onGenericMotionHandler(event)

    override fun isModernEngine(): Boolean = false

    override fun isVerticalEngine(): Boolean = galleryView.layoutMode == GalleryView.LAYOUT_TOP_TO_BOTTOM

    fun show() {
        glRootView.visibility = View.VISIBLE
    }
}
