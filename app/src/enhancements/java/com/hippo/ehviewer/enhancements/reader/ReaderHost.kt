package com.hippo.ehviewer.enhancements.reader

import android.view.MotionEvent
import com.hippo.lib.glgallery.GalleryView

/**
 * Narrow seam abstracting a reader engine inside GalleryActivity so the legacy OpenGL
 * GalleryView and the new Modern Reader can coexist with minimal upstream diff.
 */
interface ReaderHost {

    @GalleryView.LayoutMode
    fun getLayoutMode(): Int

    fun onResume()

    fun onPause()

    fun onTrimMemory(level: Int)

    fun onDestroy()

    fun setCurrentPage(index: Int)

    fun pageLeft()

    fun pageRight()

    fun setLayoutMode(@GalleryView.LayoutMode layoutMode: Int)

    fun setScaleMode(@GalleryView.ScaleMode scaleMode: Int)

    fun setStartPosition(@GalleryView.StartPosition startPosition: Int)

    fun setPageInterval(pagerIntervalPx: Int, scrollIntervalPx: Int)

    fun onGenericMotion(event: MotionEvent): Boolean

    fun isModernWebtoonEngine(): Boolean
}
