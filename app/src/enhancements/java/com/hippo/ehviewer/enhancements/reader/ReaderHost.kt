package com.hippo.ehviewer.enhancements.reader

import android.view.MotionEvent
import com.hippo.lib.glgallery.GalleryView

/**
 * Narrow seam abstracting a reader engine inside GalleryActivity so the legacy OpenGL
 * GalleryView and the unified Modern Reader (Vertical/Webtoon + LTR/RTL/Dual-Page)
 * coexist with minimal upstream diff.
 */
interface ReaderHost {

    @GalleryView.LayoutMode
    fun getLayoutMode(): Int

    fun onResume()

    fun onPause()

    fun onTrimMemory(level: Int)

    fun onDestroy()

    fun setCurrentPage(index: Int)

    fun refreshPage(index: Int)

    fun pageLeft()

    fun pageRight()

    fun setLayoutMode(@GalleryView.LayoutMode layoutMode: Int)

    fun setScaleMode(@GalleryView.ScaleMode scaleMode: Int)

    fun setStartPosition(@GalleryView.StartPosition startPosition: Int)

    fun setPageInterval(pagerIntervalPx: Int, scrollIntervalPx: Int)

    fun setMaxConcurrentGifAnimations(maxConcurrent: Int)

    fun setGifPlaybackCount(playCount: Int)

    fun isPageAnimated(index: Int): Boolean

    fun replayPageAnimation(index: Int): Boolean

    fun setDualPageConfig(dualPageEnabled: Boolean, coverOffset: Boolean)

    fun setPreloadAhead(pages: Int)

    fun getFailedPageCount(): Int

    fun retryAllFailedPages(): Int

    fun toggleSmoothAutoScroll(): Boolean

    fun isSmoothAutoScrollActive(): Boolean

    fun stopSmoothAutoScroll()

    fun onGenericMotion(event: MotionEvent): Boolean

    fun isModernEngine(): Boolean

    fun isVerticalEngine(): Boolean
}
