package com.hippo.ehviewer.enhancements.reader

import android.graphics.drawable.Animatable
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.util.SparseArray
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.davemorrissey.labs.subscaleview.ImageSource
import com.davemorrissey.labs.subscaleview.SubsamplingScaleImageView
import com.hippo.ehviewer.R
import com.hippo.lib.glview.image.ImageWrapper
import kotlin.math.roundToInt

/**
 * Horizontal RecyclerView adapter for the Modern Paged Reader (LTR, RTL, and Dual-Page Spread).
 *
 * Supports dual side-by-side RenderThread AnimatedImageDrawable GIFs, tiled decoding for
 * oversized static pages (>4096px), per-page inline Retry, and per-spread pinch/double-tap zoom.
 */
class PagedPageAdapter(
    private val animationScheduler: ViewportAnimationScheduler<Int>,
    private val onRetryPage: (Int) -> Unit,
    private val onNeedPageData: (Int) -> Unit,
    private val onWidePageDetected: (Int) -> Unit,
    private val gestureCallbacks: SpreadGestureCallbacks,
    private val onAnimationBound: () -> Unit = {},
    private val shouldDeferNotifications: () -> Boolean = { false }
) : RecyclerView.Adapter<PagedPageAdapter.SpreadViewHolder>() {

    interface SpreadGestureCallbacks {
        fun onTapLeftArea()
        fun onTapRightArea()
        fun onTapNextPage()
        fun onTapPrevPage()
        fun onTapMenuArea()
        fun onTapSliderArea()
        fun onLongPressPage(pageIndex: Int)
    }

    companion object {
        private const val MAX_SINGLE_DRAW_PX = 4096
        private const val WIDE_ASPECT_THRESHOLD = 1.15f
        private const val PAYLOAD_PROGRESS = "progress"
    }

    sealed class PageState {
        object Idle : PageState()
        data class Loading(val percent: Float = -1f) : PageState()
        data class Ready(val wrapper: ImageWrapper) : PageState()
        data class Error(val message: String) : PageState()
    }

    private var spreads: List<SpreadLayoutPlanner.SpreadItem> = emptyList()
    private val pageStates = SparseArray<PageState>()
    private val widePages = HashSet<Int>()
    private var attachedRecyclerView: RecyclerView? = null

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        super.onAttachedToRecyclerView(recyclerView)
        attachedRecyclerView = recyclerView
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        if (attachedRecyclerView === recyclerView) {
            attachedRecyclerView = null
        }
        super.onDetachedFromRecyclerView(recyclerView)
    }

    var isRtl: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                safeNotifyDataSetChanged()
            }
        }

    var dualPageEnabled: Boolean = false
    var pagerIntervalPx: Int = 0
        set(value) {
            val safe = value.coerceAtLeast(0)
            if (field != safe) {
                field = safe
                safeNotifyDataSetChanged()
            }
        }

    override fun getItemCount(): Int = spreads.size

    fun getSpreads(): List<SpreadLayoutPlanner.SpreadItem> = spreads

    fun getWidePageIndices(): Set<Int> = widePages

    fun updateSpreads(newSpreads: List<SpreadLayoutPlanner.SpreadItem>) {
        spreads = newSpreads
        safeNotifyDataSetChanged()
    }

    fun getSpreadAt(position: Int): SpreadLayoutPlanner.SpreadItem? = spreads.getOrNull(position)

    fun setPageWait(index: Int) {
        val current = pageStates.get(index)
        if (current is PageState.Ready) return
        val alreadyIndeterminateLoading =
            current == null || current is PageState.Idle ||
                (current is PageState.Loading && current.percent < 0f)
        pageStates.put(index, PageState.Loading(-1f))
        if (!alreadyIndeterminateLoading) {
            notifySpreadContaining(index, PAYLOAD_PROGRESS)
        }
    }

    fun setPagePercent(index: Int, percent: Float) {
        val current = pageStates.get(index)
        if (current is PageState.Ready) return
        val clamped = percent.coerceIn(0f, 1f)
        val newStep = (clamped * 100f).roundToInt()
        val prevStep = if (current is PageState.Loading && current.percent >= 0f) {
            (current.percent * 100f).roundToInt()
        } else {
            -1
        }
        pageStates.put(index, PageState.Loading(clamped))
        if (newStep != prevStep) {
            notifySpreadContaining(index, PAYLOAD_PROGRESS)
        }
    }

    fun setPageReady(index: Int, wrapper: ImageWrapper, totalPages: Int) {
        if (index !in 0 until totalPages) {
            discardUnowned(wrapper)
            return
        }
        if (!wrapper.obtain()) return
        releaseStateAt(index)
        pageStates.put(index, PageState.Ready(wrapper))

        val isWide = wrapper.height > 0 &&
            wrapper.width.toFloat() / wrapper.height.toFloat() >= WIDE_ASPECT_THRESHOLD
        if (isWide && widePages.add(index) && dualPageEnabled) {
            onWidePageDetected(index)
            return
        }
        notifySpreadContaining(index, null)
    }

    fun setPageError(index: Int, message: String) {
        releaseStateAt(index)
        pageStates.put(index, PageState.Error(message))
        notifySpreadContaining(index, null)
    }

    fun clearPageState(index: Int) {
        animationScheduler.unregister(index)
        releaseStateAt(index)
        notifySpreadContaining(index, null)
    }

    fun evictPages(indices: List<Int>) {
        for (index in indices) {
            val state = pageStates.get(index)
            if (state is PageState.Ready) {
                animationScheduler.unregister(index)
                releaseStateAt(index)
                notifySpreadContaining(index, null)
            }
        }
    }

    fun loadedPageIndices(): Set<Int> {
        val result = HashSet<Int>()
        for (i in 0 until pageStates.size()) {
            if (pageStates.valueAt(i) is PageState.Ready) {
                result.add(pageStates.keyAt(i))
            }
        }
        return result
    }

    fun failedPageIndices(): Set<Int> {
        val result = HashSet<Int>()
        for (i in 0 until pageStates.size()) {
            if (pageStates.valueAt(i) is PageState.Error) {
                result.add(pageStates.keyAt(i))
            }
        }
        return result
    }

    fun isPageLoaded(index: Int): Boolean = pageStates.get(index) is PageState.Ready

    fun releaseAll() {
        animationScheduler.clear()
        for (i in 0 until pageStates.size()) {
            val state = pageStates.valueAt(i)
            if (state is PageState.Ready) {
                state.wrapper.release()
            }
        }
        pageStates.clear()
        widePages.clear()
    }

    private fun releaseStateAt(index: Int) {
        val prev = pageStates.get(index)
        if (prev is PageState.Ready) {
            prev.wrapper.release()
        }
        pageStates.remove(index)
    }

    private fun discardUnowned(wrapper: ImageWrapper) {
        if (wrapper.obtain()) {
            wrapper.release()
        }
    }

    private fun isUnsafeToNotify(rv: RecyclerView?): Boolean =
        rv != null && (rv.isComputingLayout || rv.isInLayout || shouldDeferNotifications())

    private fun safeNotifyDataSetChanged() {
        val rv = attachedRecyclerView
        if (isUnsafeToNotify(rv)) {
            rv?.post {
                if (attachedRecyclerView === rv) {
                    safeNotifyDataSetChanged()
                }
            }
            return
        }
        notifyDataSetChanged()
    }

    private fun safeNotifyItemChanged(position: Int, payload: Any? = null) {
        val rv = attachedRecyclerView
        if (isUnsafeToNotify(rv)) {
            rv?.post {
                if (attachedRecyclerView === rv && position in 0 until itemCount) {
                    if (payload === PAYLOAD_PROGRESS) {
                        val spread = spreads.getOrNull(position)
                        val anyLoading = spread?.pageIndices()?.any { pageStates.get(it) is PageState.Loading } == true
                        if (!anyLoading) return@post
                    }
                    safeNotifyItemChanged(position, payload)
                }
            }
            return
        }
        if (position !in 0 until itemCount) return
        if (payload != null) {
            notifyItemChanged(position, payload)
        } else {
            notifyItemChanged(position)
        }
    }

    private fun notifySpreadContaining(pageIndex: Int, payload: Any?) {
        if (spreads.isEmpty()) return
        val spreadPos = SpreadLayoutPlanner.spreadPositionForPage(spreads, pageIndex)
        if (spreadPos in spreads.indices && spreads[spreadPos].containsPage(pageIndex)) {
            safeNotifyItemChanged(spreadPos, payload)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): SpreadViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.enh_item_paged_spread, parent, false)
        return SpreadViewHolder(view)
    }

    override fun onBindViewHolder(holder: SpreadViewHolder, position: Int) {
        val spread = spreads.getOrNull(position) ?: return
        holder.bind(spread)
    }

    override fun onBindViewHolder(
        holder: SpreadViewHolder,
        position: Int,
        payloads: MutableList<Any>
    ) {
        if (payloads.contains(PAYLOAD_PROGRESS)) {
            val spread = spreads.getOrNull(position) ?: return
            holder.updateProgressOnly(spread)
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    override fun onViewRecycled(holder: SpreadViewHolder) {
        super.onViewRecycled(holder)
        holder.unbind()
    }

    private inner class SlotBinder(
        val container: View,
        val imageView: ImageView,
        val tiledView: SubsamplingScaleImageView,
        val loadingGroup: View,
        val indexText: TextView,
        val progressBar: ProgressBar,
        val errorGroup: View,
        val errorIndexText: TextView,
        val errorText: TextView,
        val retryButton: Button
    ) {
        var boundPageIndex: Int = RecyclerView.NO_POSITION
            private set
        private var heldWrapper: ImageWrapper? = null
        private var registeredAnimHandle: AnimationHandle? = null

        init {
            tiledView.isZoomEnabled = false
            tiledView.isPanEnabled = false
            tiledView.isQuickScaleEnabled = false
            tiledView.orientation = SubsamplingScaleImageView.ORIENTATION_0
            tiledView.setMinimumScaleType(SubsamplingScaleImageView.SCALE_TYPE_CENTER_INSIDE)
        }

        fun bind(pageIndex: Int?) {
            unbind()
            if (pageIndex == null) {
                container.visibility = View.GONE
                return
            }
            container.visibility = View.VISIBLE
            boundPageIndex = pageIndex

            val state = pageStates.get(pageIndex) ?: PageState.Idle
            when (state) {
                is PageState.Idle -> {
                    showLoading(pageIndex, -1f)
                    onNeedPageData(pageIndex)
                }
                is PageState.Loading -> showLoading(pageIndex, state.percent)
                is PageState.Error -> showError(pageIndex, state.message)
                is PageState.Ready -> showReady(pageIndex, state.wrapper)
            }
        }

        fun updateProgressIfLoading(pageIndex: Int?) {
            if (pageIndex == null || pageIndex != boundPageIndex) return
            val state = pageStates.get(pageIndex)
            if (state is PageState.Loading) {
                showLoading(pageIndex, state.percent)
            }
        }

        private fun showLoading(pageIndex: Int, percent: Float) {
            imageView.visibility = View.GONE
            tiledView.visibility = View.GONE
            errorGroup.visibility = View.GONE
            loadingGroup.visibility = View.VISIBLE
            indexText.text = (pageIndex + 1).toString()
            if (percent >= 0f) {
                progressBar.isIndeterminate = false
                progressBar.max = 100
                progressBar.progress = (percent * 100f).roundToInt().coerceIn(0, 100)
            } else {
                progressBar.isIndeterminate = true
            }
        }

        private fun showError(pageIndex: Int, message: String) {
            imageView.visibility = View.GONE
            tiledView.visibility = View.GONE
            loadingGroup.visibility = View.GONE
            errorGroup.visibility = View.VISIBLE
            errorIndexText.text = (pageIndex + 1).toString()
            errorText.text = message
            retryButton.setOnClickListener { onRetryPage(pageIndex) }
        }

        private fun showReady(pageIndex: Int, wrapper: ImageWrapper) {
            if (!wrapper.obtain()) {
                showLoading(pageIndex, -1f)
                onNeedPageData(pageIndex)
                return
            }
            heldWrapper = wrapper

            val drawable = wrapper.peekDrawable()
            if (drawable == null) {
                wrapper.release()
                heldWrapper = null
                showLoading(pageIndex, -1f)
                onNeedPageData(pageIndex)
                return
            }

            loadingGroup.visibility = View.GONE
            errorGroup.visibility = View.GONE

            val isAnimated = wrapper.animated == true || drawable is Animatable
            if (isAnimated) {
                tiledView.visibility = View.GONE
                imageView.visibility = View.VISIBLE
                imageView.scaleType = ImageView.ScaleType.FIT_CENTER
                imageView.setImageDrawable(drawable)
                if (drawable is Animatable) {
                    val handle = DrawableAnimationHandle(
                        animatable = drawable,
                        hostView = imageView,
                        drawable = drawable,
                        playCountProvider = { animationScheduler.playbackCount }
                    )
                    registeredAnimHandle = handle
                    animationScheduler.register(pageIndex, handle)
                    onAnimationBound()
                }
                return
            }

            val bitmap = (drawable as? BitmapDrawable)?.bitmap
            val needsTiling = bitmap != null &&
                !bitmap.isRecycled &&
                (bitmap.width > MAX_SINGLE_DRAW_PX || bitmap.height > MAX_SINGLE_DRAW_PX)

            if (needsTiling && bitmap != null) {
                imageView.visibility = View.GONE
                tiledView.visibility = View.VISIBLE
                tiledView.setRegionDecoderFactory { BitmapTileRegionDecoder(bitmap) }
                tiledView.setImage(ImageSource.uri(Uri.parse("memory://ehviewer/paged/$pageIndex")))
            } else {
                tiledView.visibility = View.GONE
                imageView.visibility = View.VISIBLE
                imageView.scaleType = ImageView.ScaleType.FIT_CENTER
                imageView.setImageDrawable(drawable)
            }
        }

        fun onAttachedToViewport() {
            val anim = registeredAnimHandle
            if (anim != null && boundPageIndex != RecyclerView.NO_POSITION) {
                animationScheduler.register(boundPageIndex, anim)
            }
        }

        fun onDetachedFromViewport() {
            val anim = registeredAnimHandle
            if (anim != null && boundPageIndex != RecyclerView.NO_POSITION) {
                animationScheduler.onViewDetached(boundPageIndex, anim)
            }
        }

        fun unbind() {
            val anim = registeredAnimHandle
            if (anim != null && boundPageIndex != RecyclerView.NO_POSITION) {
                animationScheduler.unregister(boundPageIndex, anim)
            }
            registeredAnimHandle = null
            imageView.setImageDrawable(null)
            tiledView.recycle()
            retryButton.setOnClickListener(null)

            heldWrapper?.release()
            heldWrapper = null
            boundPageIndex = RecyclerView.NO_POSITION
        }
    }

    inner class SpreadViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {

        val zoomContainer: PagedZoomContainer = itemView.findViewById(R.id.enh_paged_zoom_container)
        private val spreadContent: View = itemView.findViewById(R.id.enh_spread_content)

        private val leftSlot = SlotBinder(
            container = itemView.findViewById(R.id.enh_slot_left),
            imageView = itemView.findViewById(R.id.enh_slot_left_image),
            tiledView = itemView.findViewById(R.id.enh_slot_left_tiled),
            loadingGroup = itemView.findViewById(R.id.enh_slot_left_loading),
            indexText = itemView.findViewById(R.id.enh_slot_left_index),
            progressBar = itemView.findViewById(R.id.enh_slot_left_progress),
            errorGroup = itemView.findViewById(R.id.enh_slot_left_error),
            errorIndexText = itemView.findViewById(R.id.enh_slot_left_error_index),
            errorText = itemView.findViewById(R.id.enh_slot_left_error_text),
            retryButton = itemView.findViewById(R.id.enh_slot_left_retry)
        )

        private val rightSlot = SlotBinder(
            container = itemView.findViewById(R.id.enh_slot_right),
            imageView = itemView.findViewById(R.id.enh_slot_right_image),
            tiledView = itemView.findViewById(R.id.enh_slot_right_tiled),
            loadingGroup = itemView.findViewById(R.id.enh_slot_right_loading),
            indexText = itemView.findViewById(R.id.enh_slot_right_index),
            progressBar = itemView.findViewById(R.id.enh_slot_right_progress),
            errorGroup = itemView.findViewById(R.id.enh_slot_right_error),
            errorIndexText = itemView.findViewById(R.id.enh_slot_right_error_index),
            errorText = itemView.findViewById(R.id.enh_slot_right_error_text),
            retryButton = itemView.findViewById(R.id.enh_slot_right_retry)
        )

        private var boundLeftPage: Int? = null
        private var boundRightPage: Int? = null

        init {
            zoomContainer.contentChild = spreadContent
            zoomContainer.gestureListener = object : PagedZoomContainer.GestureListener {
                override fun onTapLeftArea() = gestureCallbacks.onTapLeftArea()
                override fun onTapRightArea() = gestureCallbacks.onTapRightArea()
                override fun onTapNextPage() = gestureCallbacks.onTapNextPage()
                override fun onTapPrevPage() = gestureCallbacks.onTapPrevPage()
                override fun onTapMenuArea() = gestureCallbacks.onTapMenuArea()
                override fun onTapSliderArea() = gestureCallbacks.onTapSliderArea()
                override fun onLongPressAt(normalizedX: Float) {
                    val targetPage = when {
                        boundRightPage != null && normalizedX >= 0.5f -> boundRightPage
                        boundLeftPage != null -> boundLeftPage
                        else -> boundRightPage
                    }
                    if (targetPage != null) {
                        gestureCallbacks.onLongPressPage(targetPage)
                    }
                }
            }
        }

        fun bind(spread: SpreadLayoutPlanner.SpreadItem) {
            zoomContainer.resetZoom()
            val halfPad = pagerIntervalPx / 2
            spreadContent.setPadding(halfPad, 0, halfPad, 0)

            val (leftPage, rightPage) = SpreadLayoutPlanner.visualSlots(spread, isRtl)
            boundLeftPage = leftPage
            boundRightPage = rightPage
            leftSlot.bind(leftPage)
            rightSlot.bind(rightPage)
        }

        fun updateProgressOnly(spread: SpreadLayoutPlanner.SpreadItem) {
            val (leftPage, rightPage) = SpreadLayoutPlanner.visualSlots(spread, isRtl)
            leftSlot.updateProgressIfLoading(leftPage)
            rightSlot.updateProgressIfLoading(rightPage)
        }

        fun onAttachedToViewport() {
            leftSlot.onAttachedToViewport()
            rightSlot.onAttachedToViewport()
        }

        fun onDetachedFromViewport() {
            leftSlot.onDetachedFromViewport()
            rightSlot.onDetachedFromViewport()
        }

        fun boundPageIndices(): List<Int> {
            val list = ArrayList<Int>(2)
            if (leftSlot.boundPageIndex != RecyclerView.NO_POSITION) list.add(leftSlot.boundPageIndex)
            if (rightSlot.boundPageIndex != RecyclerView.NO_POSITION) list.add(rightSlot.boundPageIndex)
            return list
        }

        fun unbind() {
            zoomContainer.resetZoom()
            leftSlot.unbind()
            rightSlot.unbind()
            boundLeftPage = null
            boundRightPage = null
        }
    }
}
