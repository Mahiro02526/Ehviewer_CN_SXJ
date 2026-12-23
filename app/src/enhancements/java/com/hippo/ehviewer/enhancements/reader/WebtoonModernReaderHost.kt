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
import androidx.recyclerview.widget.RecyclerView
import com.hippo.android.resource.AttrResources
import com.hippo.ehviewer.R
import com.hippo.ehviewer.enhancements.EnhancementSettings
import com.hippo.ehviewer.gallery.GalleryProvider2
import com.hippo.lib.glgallery.GalleryProvider
import com.hippo.lib.glgallery.GalleryView
import com.hippo.lib.glview.image.ImageWrapper
import com.hippo.lib.image.Image
import kotlin.math.abs

/**
 * Isolated Vertical/Webtoon Modern Reader implementation.
 *
 * Uses Android's native View + RenderThread AnimatedImageDrawable pipeline so multiple
 * GIF/WebP animations visible simultaneously play smoothly without GL texture re-uploads.
 */
class WebtoonModernReaderHost(
    private val context: Context,
    private val container: FrameLayout,
    private val provider: GalleryProvider2,
    private val startPage: Int,
    private val initialScrollIntervalPx: Int,
    private val callbacks: Callbacks
) : ReaderHost, GalleryProvider.Listener {

    interface Callbacks {
        fun onUpdateSize(size: Int)
        fun onUpdateCurrentIndex(index: Int)
        fun onTapSliderArea()
        fun onTapMenuArea()
        fun onLongPressPage(index: Int)
        fun onAutoTransferDone()
        fun onRequestEngineSwitch(@GalleryView.LayoutMode newLayoutMode: Int)
        fun onFailedPagesCountChanged(failedCount: Int)
        fun onSmoothAutoScrollStateChanged(active: Boolean)
    }

    private val rootView: View
    private val zoomContainer: WebtoonZoomContainer
    private val recyclerView: RecyclerView
    private val statusText: TextView
    private val autoScrollPill: View
    private val autoScrollPlayPauseBtn: TextView
    private val autoScrollSlowerBtn: TextView
    private val autoScrollSpeedLabel: TextView
    private val autoScrollFasterBtn: TextView
    private val autoScrollStopBtn: TextView
    private val autoScrollController: WebtoonAutoScrollController
    private val layoutManager: LinearLayoutManager
    private val adapter: WebtoonPageAdapter
    private val animationScheduler: ViewportAnimationScheduler<Int>
    private val prefetchPlanner = DirectionalPrefetchPlanner(
        prefetchAhead = EnhancementSettings.getReaderPreloadAhead(context),
        prefetchBehind = 1,
        maxConcurrentRequests = EnhancementSettings.getReaderPreloadAhead(context).coerceIn(4, 6),
        retainRadiusNormal = (EnhancementSettings.getReaderPreloadAhead(context) + 2).coerceAtLeast(5),
        retainRadiusLowMemory = 1
    )
    private val mainLooperGLRoot: MainLooperGLRoot

    private val inFlightPages = HashSet<Int>()
    private val decodingPages = HashSet<Int>()
    private var totalPages: Int = 0
    private var currentIndex: Int = startPage.coerceAtLeast(0)
    private var hasAppliedInitialScroll: Boolean = false
    private var scrollDirection: Int = 1
    private var destroyed: Boolean = false
    private var lastReportedFailedCount: Int = 0
    private var inRecyclerCallback: Boolean = false
    private var prefetchScheduled: Boolean = false
    private val prefetchRunnable = Runnable {
        prefetchScheduled = false
        if (!destroyed) {
            runPrefetchAndEviction(lowMemory = false)
        }
    }

    init {
        Image.acquireHardwareAnimatedDecoding()

        animationScheduler = ViewportAnimationScheduler(
            maxConcurrent = EnhancementSettings.getMaxConcurrentGifAnimations(context),
            playbackCount = EnhancementSettings.getGifPlaybackCount(context)
        )

        rootView = LayoutInflater.from(context)
            .inflate(R.layout.enh_view_webtoon_reader, container, false)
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

        zoomContainer = rootView.findViewById(R.id.enh_webtoon_zoom_container)
        recyclerView = rootView.findViewById(R.id.enh_webtoon_recycler)
        statusText = rootView.findViewById(R.id.enh_webtoon_status_text)
        autoScrollPill = rootView.findViewById(R.id.enh_autoscroll_pill)
        autoScrollPlayPauseBtn = rootView.findViewById(R.id.enh_autoscroll_play_pause)
        autoScrollSlowerBtn = rootView.findViewById(R.id.enh_autoscroll_slower)
        autoScrollSpeedLabel = rootView.findViewById(R.id.enh_autoscroll_speed_label)
        autoScrollFasterBtn = rootView.findViewById(R.id.enh_autoscroll_faster)
        autoScrollStopBtn = rootView.findViewById(R.id.enh_autoscroll_stop)

        autoScrollController = WebtoonAutoScrollController(
            context = context,
            recyclerView = recyclerView,
            isZoomedProvider = { zoomContainer.isZoomed() },
            onStateChanged = { active, playing, speedLabel ->
                autoScrollPill.visibility = if (active) View.VISIBLE else View.GONE
                autoScrollPill.alpha = if (playing) 0.78f else 1.0f
                autoScrollPlayPauseBtn.text = if (playing) "⏸" else "▶"
                autoScrollPlayPauseBtn.contentDescription = context.getString(
                    if (playing) R.string.enh_autoscroll_pause else R.string.enh_autoscroll_play
                )
                autoScrollSpeedLabel.text = speedLabel
                callbacks.onSmoothAutoScrollStateChanged(active)
            },
            onReachedEnd = {
                android.widget.Toast.makeText(
                    context,
                    R.string.enh_autoscroll_reached_end,
                    android.widget.Toast.LENGTH_SHORT
                ).show()
                callbacks.onAutoTransferDone()
            }
        )
        autoScrollPlayPauseBtn.setOnClickListener { autoScrollController.togglePauseResume() }
        autoScrollSlowerBtn.setOnClickListener { autoScrollController.adjustSpeed(-1) }
        autoScrollFasterBtn.setOnClickListener { autoScrollController.adjustSpeed(+1) }
        autoScrollStopBtn.setOnClickListener { autoScrollController.stop() }

        layoutManager = LinearLayoutManager(context, RecyclerView.VERTICAL, false).apply {
            isItemPrefetchEnabled = true
            initialPrefetchItemCount = 3
        }
        recyclerView.layoutManager = layoutManager
        recyclerView.itemAnimator = null
        recyclerView.setHasFixedSize(true)
        recyclerView.setItemViewCacheSize(4)

        adapter = WebtoonPageAdapter(
            animationScheduler = animationScheduler,
            onRetryPage = ::retryPage,
            onNeedPageData = ::requestPageIfNeeded,
            onAnimationBound = {
                if (!destroyed) {
                    recyclerView.post { refreshViewportAnimations() }
                }
            },
            shouldDeferNotifications = { inRecyclerCallback }
        )
        adapter.setPageInterval(initialScrollIntervalPx)
        recyclerView.adapter = adapter

        zoomContainer.targetRecyclerView = recyclerView
        zoomContainer.onUserTouchActiveListener = { touching ->
            autoScrollController.onUserTouchActive(touching)
        }
        zoomContainer.gestureListener = object : WebtoonZoomContainer.GestureListener {
            override fun onTapMenuArea() = callbacks.onTapMenuArea()
            override fun onTapSliderArea() = callbacks.onTapSliderArea()
            override fun onTapLeftArea() = pageLeft()
            override fun onTapRightArea() = pageRight()
            override fun onTapNextPage() = pageRight()
            override fun onTapPrevPage() = pageLeft()
            override fun onLongPressAt(x: Float, y: Float) {
                val idx = findPageIndexAt(x, y)
                if (idx in 0 until totalPages) {
                    callbacks.onLongPressPage(idx)
                }
            }
        }

        recyclerView.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            val newWidth = right - left
            val oldWidth = oldRight - oldLeft
            val widthChanged = newWidth > 0 && newWidth != oldWidth
            // Never notify adapter or run prefetch synchronously inside View.layout() while isInLayout() is true.
            recyclerView.post {
                if (destroyed) return@post
                if (widthChanged) {
                    adapter.setContainerWidth(newWidth)
                }
                refreshViewportAnimations()
                runPrefetchAndEviction(lowMemory = false)
            }
        }

        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                inRecyclerCallback = true
                try {
                    if (dy != 0) {
                        scrollDirection = if (dy > 0) 1 else -1
                        zoomContainer.onRecyclerScrolled()
                    }
                    updateCurrentVisibleIndex()
                    refreshViewportAnimations()
                    // Defer prefetch/eviction out of dispatchOnScrolled() (which RecyclerView also
                    // invokes inside dispatchLayoutStep3 while mInterceptRequestLayoutDepth > 0).
                    schedulePrefetchAndEviction()
                } finally {
                    inRecyclerCallback = false
                }
            }

            override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
                autoScrollController.onRecyclerScrollStateChanged(newState)
                if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
                    zoomContainer.onRecyclerScrolled()
                } else if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                    refreshViewportAnimations()
                    schedulePrefetchAndEviction()
                }
            }
        })

        recyclerView.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
            override fun onChildViewAttachedToWindow(view: View) {
                inRecyclerCallback = true
                try {
                    val holder = recyclerView.getChildViewHolder(view) as? WebtoonPageAdapter.PageViewHolder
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
                    val holder = recyclerView.getChildViewHolder(view) as? WebtoonPageAdapter.PageViewHolder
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

        // Sync initial provider state (for local/archive/cached galleries that already know size()).
        syncProviderState()
    }

    override fun getLayoutMode(): Int = GalleryView.LAYOUT_TOP_TO_BOTTOM

    override fun onResume() {
        if (!destroyed) {
            animationScheduler.onHostResume()
            autoScrollController.onHostResume()
            refreshViewportAnimations()
        }
    }

    override fun onPause() {
        animationScheduler.onHostPause()
        autoScrollController.onHostPause()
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
        autoScrollController.destroy()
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
        val target = index.coerceIn(0, totalPages - 1)
        currentIndex = target
        zoomContainer.resetZoom()
        layoutManager.scrollToPositionWithOffset(target, 0)
        callbacks.onUpdateCurrentIndex(target)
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
        if (destroyed || totalPages <= 0) return
        val step = (recyclerView.height * 0.85f).toInt().coerceAtLeast(1)
        if (!recyclerView.canScrollVertically(-1)) {
            return
        }
        scrollDirection = -1
        recyclerView.smoothScrollBy(0, -step)
    }

    override fun pageRight() {
        if (destroyed || totalPages <= 0) return
        val step = (recyclerView.height * 0.85f).toInt().coerceAtLeast(1)
        if (!recyclerView.canScrollVertically(1)) {
            callbacks.onAutoTransferDone()
            return
        }
        scrollDirection = 1
        recyclerView.smoothScrollBy(0, step)
    }

    override fun setLayoutMode(@GalleryView.LayoutMode layoutMode: Int) {
        if (layoutMode != GalleryView.LAYOUT_TOP_TO_BOTTOM) {
            callbacks.onRequestEngineSwitch(layoutMode)
        }
    }

    override fun setScaleMode(@GalleryView.ScaleMode scaleMode: Int) {
        // Webtoon vertical mode fits width natively; reset zoom on scale preference update.
        zoomContainer.resetZoom()
    }

    override fun setStartPosition(@GalleryView.StartPosition startPosition: Int) = Unit

    override fun setPageInterval(pagerIntervalPx: Int, scrollIntervalPx: Int) {
        adapter.setPageInterval(scrollIntervalPx)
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

    override fun setDualPageConfig(dualPageEnabled: Boolean, coverOffset: Boolean) = Unit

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

    override fun toggleSmoothAutoScroll(): Boolean =
        if (destroyed) false else autoScrollController.toggleStartStop()

    override fun isSmoothAutoScrollActive(): Boolean = autoScrollController.isActive()

    override fun stopSmoothAutoScroll() {
        autoScrollController.stop()
    }

    override fun onGenericMotion(event: MotionEvent): Boolean {
        if (destroyed) return false
        if (event.isFromSource(InputDevice.SOURCE_CLASS_POINTER) &&
            event.action == MotionEvent.ACTION_SCROLL
        ) {
            val vScroll = event.getAxisValue(MotionEvent.AXIS_VSCROLL)
            if (vScroll == 0f) return false
            val delta = (-vScroll * recyclerView.height * 0.25f).toInt()
            recyclerView.scrollBy(0, delta)
            return true
        }
        return false
    }

    override fun isModernEngine(): Boolean = true

    override fun isVerticalEngine(): Boolean = true

    // --- GalleryProvider.Listener callbacks (dispatched on MainLooper via MainLooperGLRoot) ---

    override fun onDataChanged() {
        if (destroyed) return
        syncProviderState()
    }

    override fun onDataChanged(index: Int) {
        if (destroyed) return
        // Network download finished (or page invalidated): free the network concurrency slot immediately.
        inFlightPages.remove(index)
        if (adapter.isPageLoaded(index)) {
            adapter.clearPageState(index)
        }
        if (isNearViewport(index)) {
            // Immediately dispatch to SpiderDecoder without wiping loading progress or flashing a rebind.
            decodingPages.add(index)
            provider.requestSingle(index)
        } else {
            decodingPages.remove(index)
        }
        // Immediately refill SpiderWorker queue in parallel with local decoding so workers never stall while idle.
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
            if (image.obtain()) {
                image.release()
            }
            return
        }
        adapter.setPageReady(index, image)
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
                adapter.updatePageCount(0)
                callbacks.onUpdateSize(0)
            }
            size > 0 -> {
                statusText.visibility = View.GONE
                totalPages = size
                adapter.updatePageCount(size)
                callbacks.onUpdateSize(size)

                if (!hasAppliedInitialScroll) {
                    hasAppliedInitialScroll = true
                    val safeStart = startPage.coerceIn(0, size - 1)
                    currentIndex = safeStart
                    layoutManager.scrollToPositionWithOffset(safeStart, 0)
                    callbacks.onUpdateCurrentIndex(safeStart)
                }

                recyclerView.post {
                    updateCurrentVisibleIndex()
                    refreshViewportAnimations()
                    runPrefetchAndEviction(lowMemory = false)
                }
            }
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
        if (destroyed || totalPages <= 0) return
        val first = layoutManager.findFirstVisibleItemPosition()
        val last = layoutManager.findLastVisibleItemPosition()
        if (first == RecyclerView.NO_POSITION || last == RecyclerView.NO_POSITION) return

        val alreadyLoadedOrDecoding = HashSet<Int>(adapter.loadedPageIndices()).apply {
            addAll(decodingPages)
        }
        val plan = prefetchPlanner.computePlan(
            totalPages = totalPages,
            firstVisible = first,
            lastVisible = last,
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
        if (destroyed || recyclerView.height <= 0) return
        val visibleItems = ArrayList<VisibleAnimatedItem<Int>>()
        for (i in 0 until recyclerView.childCount) {
            val child = recyclerView.getChildAt(i) ?: continue
            val holder = recyclerView.getChildViewHolder(child) as? WebtoonPageAdapter.PageViewHolder
                ?: continue
            val idx = holder.boundPageIndex
            if (idx != RecyclerView.NO_POSITION) {
                visibleItems.add(VisibleAnimatedItem(idx, child.top, child.bottom))
            }
        }
        animationScheduler.updateViewport(
            viewportTop = 0,
            viewportBottom = recyclerView.height,
            visibleItems = visibleItems
        )
    }

    private fun updateCurrentVisibleIndex() {
        if (destroyed || totalPages <= 0 || recyclerView.childCount == 0) return
        val viewportCenter = recyclerView.height / 2f
        var bestIndex = currentIndex
        var bestDistance = Float.MAX_VALUE

        for (i in 0 until recyclerView.childCount) {
            val child = recyclerView.getChildAt(i) ?: continue
            val pos = recyclerView.getChildAdapterPosition(child)
            if (pos == RecyclerView.NO_POSITION) continue
            val childCenter = (child.top + child.bottom) / 2f
            val dist = abs(childCenter - viewportCenter)
            if (dist < bestDistance) {
                bestDistance = dist
                bestIndex = pos
            }
        }

        if (bestIndex != currentIndex && bestIndex in 0 until totalPages) {
            currentIndex = bestIndex
            callbacks.onUpdateCurrentIndex(bestIndex)
        }
    }

    private fun isNearViewport(index: Int): Boolean {
        val first = layoutManager.findFirstVisibleItemPosition()
        val last = layoutManager.findLastVisibleItemPosition()
        if (first == RecyclerView.NO_POSITION || last == RecyclerView.NO_POSITION) return true
        val ahead = prefetchPlanner.currentPreloadAhead().coerceAtLeast(3)
        return index in (first - 2)..(last + ahead + 1)
    }

    private fun findPageIndexAt(x: Float, y: Float): Int {
        val localX = (x - recyclerView.pivotX - recyclerView.translationX) /
            recyclerView.scaleX.coerceAtLeast(0.01f) + recyclerView.pivotX
        val localY = (y - recyclerView.pivotY - recyclerView.translationY) /
            recyclerView.scaleY.coerceAtLeast(0.01f) + recyclerView.pivotY
        val child = recyclerView.findChildViewUnder(localX, localY)
        val pos = if (child != null) recyclerView.getChildAdapterPosition(child) else RecyclerView.NO_POSITION
        return if (pos != RecyclerView.NO_POSITION) pos else currentIndex
    }
}
