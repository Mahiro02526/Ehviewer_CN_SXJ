package com.hippo.ehviewer.enhancements.reader

import android.view.MotionEvent
import android.view.View
import com.hippo.lib.glgallery.GalleryView
import com.hippo.lib.glview.view.GLRootView

/**
 * Thin adapter wrapping SXJ's existing GLRootView + GalleryView so legacy GL rendering
 * stays untouched behind the ReaderHost seam.
 */
class LegacyGlReaderHost(
    private val glRootView: GLRootView,
    private val galleryView: GalleryView,
    private val onGenericMotionHandler: (MotionEvent) -> Boolean,
    private val onRequestModernEngineSwitch: () -> Unit,
    private val isModernWebtoonEnabled: () -> Boolean,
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

    override fun pageLeft() {
        galleryView.pageLeft()
    }

    override fun pageRight() {
        galleryView.pageRight()
    }

    override fun setLayoutMode(@GalleryView.LayoutMode layoutMode: Int) {
        if (layoutMode == GalleryView.LAYOUT_TOP_TO_BOTTOM && isModernWebtoonEnabled()) {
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

    override fun onGenericMotion(event: MotionEvent): Boolean = onGenericMotionHandler(event)

    override fun isModernWebtoonEngine(): Boolean = false

    fun show() {
        glRootView.visibility = View.VISIBLE
    }
}
