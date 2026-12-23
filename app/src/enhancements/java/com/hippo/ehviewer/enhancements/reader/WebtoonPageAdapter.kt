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
 * RecyclerView Adapter for the Vertical/Webtoon Modern Reader.
 *
 * Key properties:
 * - Animated GIF/WebP pages render directly through ImageView + RenderThread AnimatedImageDrawable,
 *   scheduled by [animationScheduler].
 * - Giant static vertical strips (> 4096px in either dimension) render through
 *   SubsamplingScaleImageView + BitmapTileRegionDecoder to eliminate Canvas max-texture crashes.
 * - Normal static pages render directly through ImageView for minimal latency.
 * - Caches page aspect ratios across eviction so scrolling back never causes layout jumps.
 */
class WebtoonPageAdapter(
    private val animationScheduler: ViewportAnimationScheduler<Int>,
    private val onRetryPage: (Int) -> Unit,
    private val onNeedPageData: (Int) -> Unit,
    private val onAnimationBound: () -> Unit = {},
    private val shouldDeferNotifications: () -> Boolean = { false }
) : RecyclerView.Adapter<WebtoonPageAdapter.PageViewHolder>() {

    companion object {
        private const val MAX_SINGLE_DRAW_PX = 4096
        private const val PAYLOAD_PROGRESS = "progress"
    }

    sealed class PageState {
        object Idle : PageState()
        data class Loading(val percent: Float = -1f) : PageState()
        data class Ready(val wrapper: ImageWrapper) : PageState()
        data class Error(val message: String) : PageState()
    }

    private var pageCount: Int = 0
    private var pageIntervalPx: Int = 0
    private var containerWidthPx: Int = 0

    private val pageStates = SparseArray<PageState>()
    private val cachedAspectRatios = SparseArray<Float>() // height / width
    private var attachedRecyclerView: RecyclerView? = null

    init {
        setHasStableIds(true)
    }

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
                if (attachedRecyclerView === rv && position in 0 until pageCount) {
                    if (payload === PAYLOAD_PROGRESS && pageStates.get(position) !is PageState.Loading) {
                        return@post
                    }
                    safeNotifyItemChanged(position, payload)
                }
            }
            return
        }
        if (position !in 0 until pageCount) return
        if (payload != null) {
            notifyItemChanged(position, payload)
        } else {
            notifyItemChanged(position)
        }
    }

    private fun safeNotifyItemRangeChanged(start: Int, count: Int) {
        val rv = attachedRecyclerView
        if (isUnsafeToNotify(rv)) {
            rv?.post {
                if (attachedRecyclerView === rv && pageCount > 0) {
                    safeNotifyItemRangeChanged(0, pageCount)
                }
            }
            return
        }
        if (start >= 0 && count > 0 && start + count <= pageCount) {
            notifyItemRangeChanged(start, count)
        }
    }

    override fun getItemId(position: Int): Long = position.toLong()

    override fun getItemCount(): Int = pageCount

    fun setContainerWidth(widthPx: Int) {
        if (widthPx > 0 && widthPx != containerWidthPx) {
            containerWidthPx = widthPx
            if (pageCount > 0) {
                safeNotifyItemRangeChanged(0, pageCount)
            }
        }
    }

    fun setPageInterval(intervalPx: Int) {
        if (intervalPx != pageIntervalPx) {
            pageIntervalPx = intervalPx.coerceAtLeast(0)
            if (pageCount > 0) {
                safeNotifyItemRangeChanged(0, pageCount)
            }
        }
    }

    fun updatePageCount(newCount: Int) {
        val safeCount = newCount.coerceAtLeast(0)
        if (safeCount == pageCount) return
        if (safeCount < pageCount) {
            for (i in safeCount until pageCount) {
                releaseStateAt(i)
            }
        }
        pageCount = safeCount
        safeNotifyDataSetChanged()
    }

    fun setPageWait(index: Int) {
        if (index < 0 || index >= pageCount) return
        val current = pageStates.get(index)
        if (current is PageState.Ready) return
        val alreadyIndeterminateLoading =
            current == null || current is PageState.Idle ||
                (current is PageState.Loading && current.percent < 0f)
        pageStates.put(index, PageState.Loading(-1f))
        if (!alreadyIndeterminateLoading) {
            safeNotifyItemChanged(index, PAYLOAD_PROGRESS)
        }
    }

    fun setPagePercent(index: Int, percent: Float) {
        if (index < 0 || index >= pageCount) return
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
            safeNotifyItemChanged(index, PAYLOAD_PROGRESS)
        }
    }

    fun setPageReady(index: Int, wrapper: ImageWrapper) {
        if (index < 0 || index >= pageCount) {
            discardUnowned(wrapper)
            return
        }
        val obtained = wrapper.obtain()
        if (!obtained) return
        releaseStateAt(index)
        if (wrapper.width > 0 && wrapper.height > 0) {
            cachedAspectRatios.put(index, wrapper.height.toFloat() / wrapper.width.toFloat())
        }
        pageStates.put(index, PageState.Ready(wrapper))
        safeNotifyItemChanged(index)
    }

    fun setPageError(index: Int, errorMessage: String) {
        if (index < 0 || index >= pageCount) return
        releaseStateAt(index)
        pageStates.put(index, PageState.Error(errorMessage))
        safeNotifyItemChanged(index)
    }

    fun evictPages(indices: List<Int>) {
        for (index in indices) {
            val state = pageStates.get(index)
            if (state is PageState.Ready) {
                animationScheduler.unregister(index)
                releaseStateAt(index)
                safeNotifyItemChanged(index)
            }
        }
    }

    fun clearPageState(index: Int) {
        animationScheduler.unregister(index)
        releaseStateAt(index)
        if (index in 0 until pageCount) {
            safeNotifyItemChanged(index)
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
    }

    private fun releaseStateAt(index: Int) {
        val prev = pageStates.get(index)
        if (prev is PageState.Ready) {
            prev.wrapper.release()
        }
        pageStates.remove(index)
    }

    private fun discardUnowned(wrapper: ImageWrapper) {
        // Animated ImageWrappers are not stored in GalleryProvider.ImageCache, so their refcount
        // starts at 0. Calling obtain() + release() ensures native resources recycle cleanly.
        if (wrapper.obtain()) {
            wrapper.release()
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PageViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.enh_item_webtoon_page, parent, false)
        return PageViewHolder(view)
    }

    override fun onBindViewHolder(holder: PageViewHolder, position: Int) {
        val state = pageStates.get(position) ?: PageState.Idle
        holder.bind(position, state)
        if (state is PageState.Idle) {
            onNeedPageData(position)
        }
    }

    override fun onBindViewHolder(
        holder: PageViewHolder,
        position: Int,
        payloads: MutableList<Any>
    ) {
        if (payloads.contains(PAYLOAD_PROGRESS)) {
            val state = pageStates.get(position)
            if (state is PageState.Loading) {
                holder.updateProgress(position, state.percent)
                return
            }
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    override fun onViewRecycled(holder: PageViewHolder) {
        super.onViewRecycled(holder)
        holder.unbind()
    }

    inner class PageViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {

        private val imageView: ImageView = itemView.findViewById(R.id.enh_page_image)
        private val tiledView: SubsamplingScaleImageView = itemView.findViewById(R.id.enh_page_tiled_image)
        private val loadingGroup: View = itemView.findViewById(R.id.enh_page_loading_group)
        private val loadingIndexText: TextView = itemView.findViewById(R.id.enh_page_index_text)
        private val progressBar: ProgressBar = itemView.findViewById(R.id.enh_page_progress)
        private val errorGroup: View = itemView.findViewById(R.id.enh_page_error_group)
        private val errorIndexText: TextView = itemView.findViewById(R.id.enh_page_error_index)
        private val errorMessageText: TextView = itemView.findViewById(R.id.enh_page_error_text)
        private val retryButton: Button = itemView.findViewById(R.id.enh_page_retry_button)

        var boundPageIndex: Int = RecyclerView.NO_POSITION
            private set

        private var heldWrapper: ImageWrapper? = null
        private var registeredAnimHandle: AnimationHandle? = null

        init {
            tiledView.isZoomEnabled = false
            tiledView.isPanEnabled = false
            tiledView.isQuickScaleEnabled = false
            tiledView.orientation = SubsamplingScaleImageView.ORIENTATION_0
            tiledView.setMinimumScaleType(SubsamplingScaleImageView.SCALE_TYPE_CENTER_CROP)
        }

        fun bind(position: Int, state: PageState) {
            unbind()
            boundPageIndex = position

            val effectiveWidth = if (containerWidthPx > 0) {
                containerWidthPx
            } else {
                itemView.resources.displayMetrics.widthPixels.coerceAtLeast(1)
            }
            val minPlaceholderHeight = itemView.resources
                .getDimensionPixelOffset(R.dimen.gallery_page_min_height)
                .coerceAtLeast((effectiveWidth * 0.65f).roundToInt())

            val bottomMargin = if (position < pageCount - 1) pageIntervalPx else 0
            val ratio = cachedAspectRatios.get(position)
            val targetHeight = when {
                state is PageState.Ready && state.wrapper.width > 0 && state.wrapper.height > 0 -> {
                    (effectiveWidth.toFloat() * state.wrapper.height / state.wrapper.width)
                        .roundToInt()
                        .coerceAtLeast(1)
                }
                ratio != null && ratio > 0f -> {
                    (effectiveWidth * ratio).roundToInt().coerceAtLeast(minPlaceholderHeight)
                }
                else -> minPlaceholderHeight
            }

            val lp = (itemView.layoutParams as? RecyclerView.LayoutParams)
                ?: RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, targetHeight)
            if (lp.height != targetHeight || lp.bottomMargin != bottomMargin) {
                lp.width = ViewGroup.LayoutParams.MATCH_PARENT
                lp.height = targetHeight
                lp.bottomMargin = bottomMargin
                itemView.layoutParams = lp
            }

            when (state) {
                is PageState.Idle -> showLoading(position, -1f)
                is PageState.Loading -> showLoading(position, state.percent)
                is PageState.Error -> showError(position, state.message)
                is PageState.Ready -> showReady(position, state.wrapper)
            }
        }

        fun updateProgress(position: Int, percent: Float) {
            if (boundPageIndex != position) return
            loadingGroup.visibility = View.VISIBLE
            errorGroup.visibility = View.GONE
            loadingIndexText.text = (position + 1).toString()
            if (percent >= 0f) {
                progressBar.isIndeterminate = false
                progressBar.max = 100
                progressBar.progress = (percent * 100f).roundToInt().coerceIn(0, 100)
            } else {
                progressBar.isIndeterminate = true
            }
        }

        private fun showLoading(position: Int, percent: Float) {
            imageView.visibility = View.GONE
            tiledView.visibility = View.GONE
            errorGroup.visibility = View.GONE
            loadingGroup.visibility = View.VISIBLE
            loadingIndexText.text = (position + 1).toString()
            if (percent >= 0f) {
                progressBar.isIndeterminate = false
                progressBar.max = 100
                progressBar.progress = (percent * 100f).roundToInt().coerceIn(0, 100)
            } else {
                progressBar.isIndeterminate = true
            }
        }

        private fun showError(position: Int, message: String) {
            imageView.visibility = View.GONE
            tiledView.visibility = View.GONE
            loadingGroup.visibility = View.GONE
            errorGroup.visibility = View.VISIBLE
            errorIndexText.text = (position + 1).toString()
            errorMessageText.text = message
            retryButton.setOnClickListener {
                onRetryPage(position)
            }
        }

        private fun showReady(position: Int, wrapper: ImageWrapper) {
            if (!wrapper.obtain()) {
                showLoading(position, -1f)
                onNeedPageData(position)
                return
            }
            heldWrapper = wrapper

            val drawable = wrapper.peekDrawable()
            if (drawable == null) {
                wrapper.release()
                heldWrapper = null
                showLoading(position, -1f)
                onNeedPageData(position)
                return
            }

            loadingGroup.visibility = View.GONE
            errorGroup.visibility = View.GONE

            val isAnimated = wrapper.animated == true || drawable is Animatable
            if (isAnimated) {
                tiledView.visibility = View.GONE
                imageView.visibility = View.VISIBLE
                imageView.scaleType = ImageView.ScaleType.FIT_XY
                imageView.setImageDrawable(drawable)

                if (drawable is Animatable) {
                    val handle = DrawableAnimationHandle(
                        animatable = drawable,
                        hostView = imageView,
                        drawable = drawable,
                        playCountProvider = { animationScheduler.playbackCount }
                    )
                    registeredAnimHandle = handle
                    animationScheduler.register(position, handle)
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
                tiledView.setImage(ImageSource.uri(Uri.parse("memory://ehviewer/page/$position")))
            } else {
                tiledView.visibility = View.GONE
                imageView.visibility = View.VISIBLE
                imageView.scaleType = ImageView.ScaleType.FIT_XY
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
}
