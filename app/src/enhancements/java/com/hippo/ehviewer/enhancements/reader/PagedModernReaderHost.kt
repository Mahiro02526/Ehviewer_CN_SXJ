package com.hippo.ehviewer.enhancements.reader

import android.content.ComponentCallbacks2
import android.content.Context
import android.view.InputDevice
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import com.hippo.android.resource.AttrResources
import com.hippo.ehviewer.R
import com.hippo.ehviewer.enhancements.EnhancementSettings
import com.hippo.ehviewer.gallery.GalleryProvider2
import com.hippo.lib.glgallery.GalleryProvider
import com.hippo.lib.glgallery.GalleryView
import com.hippo.lib.glview.image.ImageWrapper
import com.hippo.lib.image.Image

/**
 * Isolated Modern Paged Reader supporting LTR, RTL (Manga), and Dual-Page Spreads
 * with native RenderThread AnimatedImageDrawable (including side-by-side dual GIFs).
 */
class PagedModernReaderHost(
    private val context: Context,
    private val container: FrameLayout,
    private val provider: GalleryProvider2,
    @GalleryView.LayoutMode initialLayoutMode: Int,
    private val startPage: Int,
    private val initialPagerIntervalPx: Int,
    initialDualPageEnabled: Boolean,
    initialCoverOffset: Boolean,
    private val callbacks: WebtoonModernReaderHost.Callbacks
) : ReaderHost, GalleryProvider.Listener {

    private var currentLayoutMode: Int =
        if (initialLayoutMode == GalleryView.LAYOUT_LEFT_TO_RIGHT) {
            GalleryView.LAYOUT_LEFT_TO_RIGHT
        } else {
            GalleryView.LAYOUT_RIGHT_TO_LEFT
        }

    private var dualPageEnabled: Boolean = initialDualPageEnabled
    private var coverOffset: Boolean = initialCoverOffset

    private val rootView: View
    private val recyclerView: RecyclerView
    private val statusText: TextView
    private val layoutManager: LinearLayoutManager
    private val snapHelper = PagerSnapHelper()
    private val adapter: PagedPageAdapter
    private val animationScheduler: ViewportAnimationScheduler<Int>
    private val prefetchPlanner = DirectionalPrefetchPlanner(
        prefetchAhead = EnhancementSettings.getReaderPreloadAhead(context),
        prefetchBehind = 1,
        maxConcurrentRequests = EnhancementSettings.getReaderPreloadAhead(context).coerceIn(4, 6),
        retainRadiusNormal = (EnhancementSettings.getReaderPreloadAhead(context) + 2).coerceAtLeast(6),
        retainRadiusLowMemory = 2
    )
    private var lastReportedFailedCount: Int = 0
    private val mainLooperGLRoot: MainLooperGLRoot

    private val inFlightPages = HashSet<Int>()
    private val decodingPages = HashSet<Int>()
    private var totalPages: Int = 0
    private var currentIndex: Int = startPage.coerceAtLeast(0)
    private var hasAppliedInitialScroll: Boolean = false
    private var scrollDirection: Int = 1
    private var destroyed: Boolean = false
    private var inRecyclerCallback: Boolean = false
    private var prefetchScheduled: Boolean = false
    private val prefetchRunnable = Runnable {
        prefetchScheduled = false
        if (!destroyed) {
            runPrefetchAndEviction(lowMemory = false)
        }
    }

    private val isRtl: Boolean
        get() = currentLayoutMode == GalleryView.LAYOUT_RIGHT_TO_LEFT

    init {
        Image.acquireHardwareAnimatedDecoding()

        animationScheduler = ViewportAnimationScheduler(
            maxConcurrent = EnhancementSettings.getMaxConcurrentGifAnimations(context),
            playbackCount = EnhancementSettings.getGifPlaybackCount(context)
        )

        rootView = LayoutInflater.from(context)
            .inflate(R.layout.enh_view_paged_reader, container, false)
        rootView.setBackgroundColor(AttrResources.getAttrColor(context, android.R.attr.colorBackground))
        container.removeAllViews()
        container.addView(
            rootView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        container.visibility = View.VISIBLE

        recyclerView = rootView.findViewById(R.id.enh_paged_recycler)
        statusText = rootView.findViewById(R.id.enh_paged_status_text)

        layoutManager = LinearLayoutManager(context, RecyclerView.HORIZONTAL, isRtl).apply {
            isItemPrefetchEnabled = true
            initialPrefetchItemCount = 2
        }
        recyclerView.layoutManager = layoutManager
        recyclerView.itemAnimator = null
        recyclerView.setHasFixedSize(true)
        recyclerView.setItemViewCacheSize(2)
        snapHelper.attachToRecyclerView(recyclerView)

        adapter = PagedPageAdapter(
            animationScheduler = animationScheduler,
            onRetryPage = ::retryPage,
            onNeedPageData = ::requestPageIfNeeded,
            onWidePageDetected = { rebuildSpreadsPreservingCurrentPage() },
            gestureCallbacks = object : PagedPageAdapter.SpreadGestureCallbacks {
                override fun onTapLeftArea() = pageLeft()
                override fun onTapRightArea() = pageRight()
                override fun onTapNextPage() = stepSpread(+1)
                override fun onTapPrevPage() = stepSpread(-1)
                override fun onTapMenuArea() = callbacks.onTapMenuArea()
                override fun onTapSliderArea() = callbacks.onTapSliderArea()
                override fun onLongPressPage(pageIndex: Int) = callbacks.onLongPressPage(pageIndex)
            },
            onAnimationBound = {
                if (!destroyed) {
                    recyclerView.post { refreshViewportAnimations() }
                }
            },
            shouldDeferNotifications = { inRecyclerCallback }
        ).apply {
            isRtl = this@PagedModernReaderHost.isRtl
            dualPageEnabled = this@PagedModernReaderHost.dualPageEnabled
            pagerIntervalPx = initialPagerIntervalPx
        }
        recyclerView.adapter = adapter

        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                inRecyclerCallback = true
                try {
                    if (dx != 0) {
                        val forwardDelta = if (isRtl) -dx else dx
                        scrollDirection = if (forwardDelta > 0) 1 else -1
                        for (i in 0 until rv.childCount) {
                            val child = rv.getChildAt(i) ?: continue
                            val holder = rv.getChildViewHolder(child) as? PagedPageAdapter.SpreadViewHolder
                            holder?.zoomContainer?.onParentScrolled()
                        }
                    }
                    refreshViewportAnimations()
                } finally {
                    inRecyclerCallback = false
                }
            }

            override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                    for (i in 0 until rv.childCount) {
                        val child = rv.getChildAt(i) ?: continue
                        val holder = rv.getChildViewHolder(child) as? PagedPageAdapter.SpreadViewHolder
                        holder?.zoomContainer?.onParentScrolled()
                    }
                } else if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    updateSnappedSpreadIndex()
                    refreshViewportAnimations()
                    schedulePrefetchAndEviction()
                }
            }
        })

        recyclerView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            // Defer out of View.layout() while isInLayout() is true so RecyclerView pending updates stay clean.
            recyclerView.post {
                if (destroyed) return@post
                refreshViewportAnimations()
                runPrefetchAndEviction(lowMemory = false)
            }
        }

        recyclerView.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
            override fun onChildViewAttachedToWindow(view: View) {
                inRecyclerCallback = true
                try {
                    val holder = recyclerView.getChildViewHolder(view) as? PagedPageAdapter.SpreadViewHolder
                    holder?.onAttachedToViewport()
                    refreshViewportAnimations()
                    recyclerView.post { refreshViewportAnimations() }
                } finally {
                    inRecyclerCallback = false
                }
            }

            override fun onChildViewDetachedFromWindow(view: View) {
                inRecyclerCallback = true
                try {
                    val holder = recyclerView.getChildViewHolder(view) as? PagedPageAdapter.SpreadViewHolder
                    holder?.onDetachedFromViewport()
                    refreshViewportAnimations()
                } finally {
                    inRecyclerCallback = false
                }
            }
        })

        mainLooperGLRoot = MainLooperGLRoot(
            context = context,
            widthProvider = { recyclerView.width.coerceAtLeast(1) },
            heightProvider = { recyclerView.height.coerceAtLeast(1) }
        )

        provider.setListener(this)
        provider.setGLRoot(mainLooperGLRoot)
        syncProviderState()
    }

    override fun getLayoutMode(): Int = currentLayoutMode

    override fun onResume() {
        if (!destroyed) {
            animationScheduler.onHostResume()
            refreshViewportAnimations()
        }
    }

    override fun onPause() {
        animationScheduler.onHostPause()
    }

    override fun onTrimMemory(level: Int) {
        if (destroyed) return
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            runPrefetchAndEviction(lowMemory = true)
        }
    }

    override fun onDestroy() {
        if (destroyed) return
        destroyed = true
        prefetchScheduled = false
        recyclerView.removeCallbacks(prefetchRunnable)
        Image.releaseHardwareAnimatedDecoding()
        animationScheduler.clear()
        for (idx in inFlightPages.toList()) {
            provider.cancelRequest(idx)
        }
        inFlightPages.clear()
        decodingPages.clear()
        provider.setListener(null)
        provider.setGLRoot(null)
        mainLooperGLRoot.destroy()
        adapter.releaseAll()
        recyclerView.adapter = null
        container.removeAllViews()
        container.visibility = View.GONE
    }

    override fun setCurrentPage(index: Int) {
        if (destroyed || totalPages <= 0) return
        val targetPage = index.coerceIn(0, totalPages - 1)
        currentIndex = targetPage
        val spreadPos = SpreadLayoutPlanner.spreadPositionForPage(adapter.getSpreads(), targetPage)
        layoutManager.scrollToPositionWithOffset(spreadPos, 0)
        callbacks.onUpdateCurrentIndex(targetPage)
        recyclerView.post {
            refreshViewportAnimations()
            runPrefetchAndEviction(lowMemory = false)
        }
    }

    override fun refreshPage(index: Int) {
        if (destroyed || index !in 0 until totalPages) return
        retryPage(index)
    }

    override fun pageLeft() {
        if (isRtl) stepSpread(+1) else stepSpread(-1)
    }

    override fun pageRight() {
        if (isRtl) stepSpread(-1) else stepSpread(+1)
    }

    override fun setLayoutMode(@GalleryView.LayoutMode layoutMode: Int) {
        if (layoutMode == GalleryView.LAYOUT_TOP_TO_BOTTOM) {
            callbacks.onRequestEngineSwitch(layoutMode)
            return
        }
        if (layoutMode != currentLayoutMode) {
            currentLayoutMode = layoutMode
            layoutManager.reverseLayout = isRtl
            adapter.isRtl = isRtl
            val spreadPos = SpreadLayoutPlanner.spreadPositionForPage(adapter.getSpreads(), currentIndex)
            layoutManager.scrollToPositionWithOffset(spreadPos, 0)
            recyclerView.post { refreshViewportAnimations() }
        }
    }

    override fun setScaleMode(@GalleryView.ScaleMode scaleMode: Int) {
        for (i in 0 until recyclerView.childCount) {
            val child = recyclerView.getChildAt(i) ?: continue
            val holder = recyclerView.getChildViewHolder(child) as? PagedPageAdapter.SpreadViewHolder
            holder?.zoomContainer?.resetZoom()
        }
    }

    override fun setStartPosition(@GalleryView.StartPosition startPosition: Int) = Unit

    override fun setPageInterval(pagerIntervalPx: Int, scrollIntervalPx: Int) {
        adapter.pagerIntervalPx = pagerIntervalPx
    }

    override fun setMaxConcurrentGifAnimations(maxConcurrent: Int) {
        animationScheduler.maxConcurrent = maxConcurrent
        refreshViewportAnimations()
    }

    override fun setGifPlaybackCount(playCount: Int) {
        animationScheduler.playbackCount = playCount
        refreshViewportAnimations()
    }

    override fun isPageAnimated(index: Int): Boolean =
        animationScheduler.hasRegisteredAnimation(index)

    override fun replayPageAnimation(index: Int): Boolean {
        val replayed = animationScheduler.replayKey(index)
        if (replayed) {
            refreshViewportAnimations()
        }
        return replayed
    }

    override fun setDualPageConfig(dualPageEnabled: Boolean, coverOffset: Boolean) {
        if (this.dualPageEnabled != dualPageEnabled || this.coverOffset != coverOffset) {
            this.dualPageEnabled = dualPageEnabled
            this.coverOffset = coverOffset
            adapter.dualPageEnabled = dualPageEnabled
            rebuildSpreadsPreservingCurrentPage()
        }
    }

    override fun setPreloadAhead(pages: Int) {
        prefetchPlanner.updatePreloadAhead(pages)
        runPrefetchAndEviction(lowMemory = false)
    }

    override fun getFailedPageCount(): Int = adapter.failedPageIndices().size

    override fun retryAllFailedPages(): Int {
        if (destroyed || totalPages <= 0) return 0
        val failed = adapter.failedPageIndices().sorted()
        if (failed.isEmpty()) return 0
        for (idx in failed) {
            retryPage(idx)
        }
        notifyFailedCountIfChanged()
        return failed.size
    }

    override fun toggleSmoothAutoScroll(): Boolean = false

    override fun isSmoothAutoScrollActive(): Boolean = false

    override fun stopSmoothAutoScroll() = Unit

    override fun onGenericMotion(event: MotionEvent): Boolean {
        if (destroyed) return false
        if (event.isFromSource(InputDevice.SOURCE_CLASS_POINTER) &&
            event.action == MotionEvent.ACTION_SCROLL
        ) {
            val vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
            if (vScroll == 0f) return false
            if (isRtl) {
                if (vScroll > 0f) pageLeft() else pageRight()
            } else {
                if (vScroll < 0f) pageLeft() else pageRight()
            }
            return true
        }
        return false
    }

    override fun isModernEngine(): Boolean = true

    override fun isVerticalEngine(): Boolean = false

    // --- GalleryProvider.Listener ---

    override fun onDataChanged() {
        if (destroyed) return
        syncProviderState()
    }

    override fun onDataChanged(index: Int) {
        if (destroyed) return
        inFlightPages.remove(index)
        if (adapter.isPageLoaded(index)) {
            adapter.clearPageState(index)
        }
        if (isNearCurrentPage(index)) {
            decodingPages.add(index)
            provider.requestSingle(index)
        } else {
            decodingPages.remove(index)
        }
        runPrefetchAndEviction(lowMemory = false)
    }

    override fun onPageWait(index: Int) {
        if (destroyed) return
        adapter.setPageWait(index)
    }

    override fun onPagePercent(index: Int, percent: Float) {
        if (destroyed) return
        adapter.setPagePercent(index, percent)
    }

    override fun onPageSucceed(index: Int, image: ImageWrapper?) {
        if (image == null) return
        inFlightPages.remove(index)
        decodingPages.remove(index)
        if (destroyed) {
            if (image.obtain()) image.release()
            return
        }
        adapter.setPageReady(index, image, totalPages)
        notifyFailedCountIfChanged()
        runPrefetchAndEviction(lowMemory = false)
        recyclerView.post {
            refreshViewportAnimations()
        }
    }

    override fun onPageFailed(index: Int, error: String?) {
        if (destroyed) return
        inFlightPages.remove(index)
        decodingPages.remove(index)
        val message = error?.takeIf { it.isNotBlank() } ?: context.getString(R.string.error_unknown)
        adapter.setPageError(index, message)
        notifyFailedCountIfChanged()
        runPrefetchAndEviction(lowMemory = false)
    }

    // --- Internal orchestration ---

    private fun syncProviderState() {
        val size = provider.size()
        when {
            size == GalleryProvider.STATE_WAIT -> {
                statusText.visibility = View.VISIBLE
                statusText.text = context.getString(R.string.enh_reader_loading_gallery)
            }
            size == GalleryProvider.STATE_ERROR -> {
                statusText.visibility = View.VISIBLE
                statusText.text = provider.error ?: context.getString(R.string.error_unknown)
                callbacks.onUpdateSize(0)
            }
            size == 0 -> {
                statusText.visibility = View.VISIBLE
                statusText.text = context.getString(R.string.error_empty)
                totalPages = 0
                adapter.updateSpreads(emptyList())
                callbacks.onUpdateSize(0)
            }
            size > 0 -> {
                statusText.visibility = View.GONE
                totalPages = size
                val spreads = SpreadLayoutPlanner.buildSpreads(
                    totalPages = size,
                    dualPageEnabled = dualPageEnabled,
                    coverOffset = coverOffset,
                    widePageIndices = adapter.getWidePageIndices()
                )
                adapter.updateSpreads(spreads)
                callbacks.onUpdateSize(size)

                if (!hasAppliedInitialScroll) {
                    hasAppliedInitialScroll = true
                    val safeStart = startPage.coerceIn(0, size - 1)
                    currentIndex = safeStart
                    val spreadPos = SpreadLayoutPlanner.spreadPositionForPage(spreads, safeStart)
                    layoutManager.scrollToPositionWithOffset(spreadPos, 0)
                    callbacks.onUpdateCurrentIndex(safeStart)
                }

                recyclerView.post {
                    updateSnappedSpreadIndex()
                    refreshViewportAnimations()
                    runPrefetchAndEviction(lowMemory = false)
                }
            }
        }
    }

    private fun rebuildSpreadsPreservingCurrentPage() {
        if (destroyed || totalPages <= 0) return
        val spreads = SpreadLayoutPlanner.buildSpreads(
            totalPages = totalPages,
            dualPageEnabled = dualPageEnabled,
            coverOffset = coverOffset,
            widePageIndices = adapter.getWidePageIndices()
        )
        adapter.updateSpreads(spreads)
        val spreadPos = SpreadLayoutPlanner.spreadPositionForPage(spreads, currentIndex)
        layoutManager.scrollToPositionWithOffset(spreadPos, 0)
        recyclerView.post {
            refreshViewportAnimations()
            runPrefetchAndEviction(lowMemory = false)
        }
    }

    private fun stepSpread(delta: Int) {
        if (destroyed || adapter.itemCount <= 0) return
        val currentSpread = currentSnappedSpreadPosition()
        val targetSpread = currentSpread + delta
        if (targetSpread < 0) return
        if (targetSpread >= adapter.itemCount) {
            callbacks.onAutoTransferDone()
            return
        }
        scrollDirection = if (delta >= 0) 1 else -1
        recyclerView.smoothScrollToPosition(targetSpread)
        val targetItem = adapter.getSpreadAt(targetSpread)
        if (targetItem != null && targetItem.primaryIndex != currentIndex) {
            currentIndex = targetItem.primaryIndex
            callbacks.onUpdateCurrentIndex(currentIndex)
        }
    }

    private fun currentSnappedSpreadPosition(): Int {
        val snapView = snapHelper.findSnapView(layoutManager)
        if (snapView != null) {
            val pos = recyclerView.getChildAdapterPosition(snapView)
            if (pos != RecyclerView.NO_POSITION) return pos
        }
        val first = layoutManager.findFirstVisibleItemPosition()
        return if (first != RecyclerView.NO_POSITION) first else 0
    }

    private fun updateSnappedSpreadIndex() {
        if (destroyed || adapter.itemCount <= 0) return
        val spreadPos = currentSnappedSpreadPosition()
        val spread = adapter.getSpreadAt(spreadPos) ?: return
        if (spread.primaryIndex != currentIndex) {
            currentIndex = spread.primaryIndex
            callbacks.onUpdateCurrentIndex(currentIndex)
        }
    }

    private fun requestPageIfNeeded(index: Int) {
        if (destroyed || index !in 0 until totalPages) return
        if (adapter.isPageLoaded(index) || index in inFlightPages || index in decodingPages) return
        inFlightPages.add(index)
        adapter.setPageWait(index)
        provider.requestSingle(index)
    }

    private fun retryPage(index: Int) {
        if (destroyed || index !in 0 until totalPages) return
        adapter.clearPageState(index)
        decodingPages.remove(index)
        inFlightPages.add(index)
        adapter.setPageWait(index)
        provider.removeCache(index)
        provider.forceRequest(index)
        notifyFailedCountIfChanged()
    }

    private fun notifyFailedCountIfChanged() {
        val count = adapter.failedPageIndices().size
        if (count != lastReportedFailedCount) {
            lastReportedFailedCount = count
            callbacks.onFailedPagesCountChanged(count)
        }
    }

    private fun schedulePrefetchAndEviction() {
        if (destroyed || prefetchScheduled) return
        prefetchScheduled = true
        recyclerView.post(prefetchRunnable)
    }

    private fun runPrefetchAndEviction(lowMemory: Boolean) {
        if (destroyed || totalPages <= 0 || adapter.itemCount <= 0) return
        val firstSpread = layoutManager.findFirstVisibleItemPosition()
        val lastSpread = layoutManager.findLastVisibleItemPosition()
        if (firstSpread == RecyclerView.NO_POSITION || lastSpread == RecyclerView.NO_POSITION) return

        var minPage = Int.MAX_VALUE
        var maxPage = Int.MIN_VALUE
        for (pos in firstSpread..lastSpread) {
            val spread = adapter.getSpreadAt(pos) ?: continue
            for (p in spread.pageIndices()) {
                if (p < minPage) minPage = p
                if (p > maxPage) maxPage = p
            }
        }
        if (minPage > maxPage) return

        val alreadyLoadedOrDecoding = HashSet<Int>(adapter.loadedPageIndices()).apply {
            addAll(decodingPages)
        }
        val plan = prefetchPlanner.computePlan(
            totalPages = totalPages,
            firstVisible = minPage,
            lastVisible = maxPage,
            scrollDirection = scrollDirection,
            loadedPages = alreadyLoadedOrDecoding,
            inFlightPages = inFlightPages,
            failedPages = adapter.failedPageIndices(),
            lowMemory = lowMemory
        )

        if (plan.pagesToEvict.isNotEmpty()) {
            decodingPages.removeAll(plan.pagesToEvict.toSet())
            adapter.evictPages(plan.pagesToEvict)
        }
        for (cancelIdx in plan.pagesToCancel) {
            inFlightPages.remove(cancelIdx)
            provider.cancelRequest(cancelIdx)
        }
        for (reqIdx in plan.pagesToRequest) {
            requestPageIfNeeded(reqIdx)
        }
    }

    private fun refreshViewportAnimations() {
        if (destroyed || recyclerView.width <= 0) return
        val visibleItems = ArrayList<VisibleAnimatedItem<Int>>()
        for (i in 0 until recyclerView.childCount) {
            val child = recyclerView.getChildAt(i) ?: continue
            val holder = recyclerView.getChildViewHolder(child) as? PagedPageAdapter.SpreadViewHolder
                ?: continue
            // Horizontal bounds along the scroll axis feed seamlessly into ViewportAnimationScheduler.
            for (pageIdx in holder.boundPageIndices()) {
                visibleItems.add(VisibleAnimatedItem(pageIdx, child.left, child.right))
            }
        }
        animationScheduler.updateViewport(
            viewportTop = 0,
            viewportBottom = recyclerView.width,
            visibleItems = visibleItems
        )
    }

    private fun isNearCurrentPage(index: Int): Boolean {
        val ahead = prefetchPlanner.currentPreloadAhead().coerceAtLeast(3)
        return index in (currentIndex - 2)..(currentIndex + ahead + 2)
    }
}
