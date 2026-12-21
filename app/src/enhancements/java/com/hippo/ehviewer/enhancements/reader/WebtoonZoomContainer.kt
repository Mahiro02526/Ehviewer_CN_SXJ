package com.hippo.ehviewer.enhancements.reader

import android.animation.ValueAnimator
import android.content.Context
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.abs

/**
 * Container-level zoom & tap-zone wrapper for the Vertical/Webtoon RecyclerView.
 *
 * - At 1.0x scale: touches flow directly into RecyclerView for native vertical fling/scroll.
 * - Pinch-to-zoom (1.0x..3.0x) and double-tap zoom (1.0x <-> 2.0x) scale the entire strip
 *   smoothly via hardware RenderNode transforms with clamped horizontal panning.
 * - Matches EhViewer's familiar tap zones:
 *   left third -> pageUp, right third -> pageDown, top-center -> menu, bottom-center -> slider.
 */
class WebtoonZoomContainer @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    interface GestureListener {
        fun onTapMenuArea()
        fun onTapSliderArea()
        fun onTapLeftArea()
        fun onTapRightArea()
        fun onTapNextPage()
        fun onTapPrevPage()
        fun onLongPressAt(x: Float, y: Float)
    }

    companion object {
        private const val MIN_SCALE = 1.0f
        private const val MAX_SCALE = 3.0f
        private const val DOUBLE_TAP_SCALE = 2.0f
        private const val ZOOM_ANIM_MS = 200L
    }

    var gestureListener: GestureListener? = null
    var targetRecyclerView: RecyclerView? = null
    var onUserTouchActiveListener: ((Boolean) -> Unit)? = null

    private var currentScale = MIN_SCALE
    private var translateX = 0f
    private var translateY = 0f

    private var isScaling = false
    private var lastPanX = 0f
    private var lastPanY = 0f
    private var isPanning = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val touchGuard = ReaderTouchGuard(touchSlop.toFloat())

    private var zoomAnimator: ValueAnimator? = null

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                zoomAnimator?.cancel()
                isScaling = true
                touchGuard.onMultiTouch()
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val prevScale = currentScale
                val nextScale = (currentScale * detector.scaleFactor).coerceIn(MIN_SCALE, MAX_SCALE)
                if (nextScale != prevScale) {
                    val ratio = nextScale / prevScale
                    val focusX = detector.focusX - width / 2f
                    val focusY = detector.focusY - height / 2f
                    translateX = (translateX - focusX) * ratio + focusX
                    translateY = (translateY - focusY) * ratio + focusY
                    currentScale = nextScale
                    applyTransform()
                }
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                isScaling = false
                if (currentScale < 1.03f) {
                    animateZoomTo(MIN_SCALE, width / 2f, height / 2f)
                }
            }
        }
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (!touchGuard.canTriggerSingleTap(isScaling = isScaling, isPanning = isPanning)) {
                    return false
                }
                val listener = gestureListener ?: return false
                val w = width.coerceAtLeast(1).toFloat()
                val h = height.coerceAtLeast(1).toFloat()
                val nx = e.x / w
                val ny = e.y / h

                val mode = com.hippo.ehviewer.enhancements.EnhancementSettings.getTapZoneMode(context)
                when (ReaderTapZoneResolver.resolve(mode, nx, ny)) {
                    ReaderTapZoneResolver.Action.LEFT -> listener.onTapLeftArea()
                    ReaderTapZoneResolver.Action.RIGHT -> listener.onTapRightArea()
                    ReaderTapZoneResolver.Action.NEXT -> listener.onTapNextPage()
                    ReaderTapZoneResolver.Action.PREV -> listener.onTapPrevPage()
                    ReaderTapZoneResolver.Action.MENU -> listener.onTapMenuArea()
                    ReaderTapZoneResolver.Action.SLIDER -> listener.onTapSliderArea()
                    ReaderTapZoneResolver.Action.NONE -> return false
                }
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (!touchGuard.canTriggerSingleTap(isScaling = isScaling, isPanning = isPanning)) {
                    return false
                }
                val targetScale = if (currentScale > 1.15f) MIN_SCALE else DOUBLE_TAP_SCALE
                animateZoomTo(targetScale, e.x, e.y)
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                if (touchGuard.canTriggerLongPress(
                        isScaling = isScaling,
                        isPanning = isPanning,
                        parentCurrentlyScrolling = isTargetRecyclerScrolling()
                    )
                ) {
                    gestureListener?.onLongPressAt(e.x, e.y)
                }
            }
        }
    )

    fun onRecyclerScrolled() {
        touchGuard.onScrollObserved()
        cancelGestureDetector()
    }

    private fun isTargetRecyclerScrolling(): Boolean {
        val rv = targetRecyclerView ?: return false
        return rv.scrollState != RecyclerView.SCROLL_STATE_IDLE
    }

    private fun cancelGestureDetector(source: MotionEvent? = null) {
        val now = source?.eventTime ?: android.os.SystemClock.uptimeMillis()
        val cancel = if (source != null) {
            MotionEvent.obtain(source).apply { action = MotionEvent.ACTION_CANCEL }
        } else {
            MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        }
        gestureDetector.onTouchEvent(cancel)
        cancel.recycle()
    }

    fun resetZoom() {
        zoomAnimator?.cancel()
        currentScale = MIN_SCALE
        translateX = 0f
        translateY = 0f
        isScaling = false
        isPanning = false
        touchGuard.onCancel()
        cancelGestureDetector()
        applyTransform()
    }

    fun isZoomed(): Boolean = currentScale > 1.01f

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        // Let clickable interactive controls (like per-page Retry buttons) handle single taps cleanly
        // when not zoomed and using a single pointer.
        val actionMasked = ev.actionMasked

        scaleDetector.onTouchEvent(ev)

        if (isScaling || ev.pointerCount > 1) {
            touchGuard.onMultiTouch()
            cancelGestureDetector(ev)
            if (actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
                // Cancel any active RecyclerView drag cleanly when entering pinch-zoom.
                val cancel = MotionEvent.obtain(ev)
                cancel.action = MotionEvent.ACTION_CANCEL
                super.dispatchTouchEvent(cancel)
                cancel.recycle()
            }
            return true
        }

        when (actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                onUserTouchActiveListener?.invoke(true)
                val hitButton = isTouchingClickableButton(ev.x, ev.y)
                touchGuard.onDown(
                    x = ev.x,
                    y = ev.y,
                    parentScrolling = isTargetRecyclerScrolling(),
                    hitInteractiveChild = hitButton
                )
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                touchGuard.onMultiTouch()
                cancelGestureDetector(ev)
            }
            MotionEvent.ACTION_MOVE -> {
                if (touchGuard.onMove(ev.x, ev.y)) {
                    cancelGestureDetector(ev)
                }
            }
            MotionEvent.ACTION_UP -> {
                touchGuard.onUp()
                onUserTouchActiveListener?.invoke(false)
            }
            MotionEvent.ACTION_CANCEL -> {
                touchGuard.onCancel()
                cancelGestureDetector(ev)
                onUserTouchActiveListener?.invoke(false)
            }
        }

        // Feed single-finger gestures (double-tap, tap zones, long-press) only while eligible.
        if (touchGuard.shouldFeedGestureDetector()) {
            gestureDetector.onTouchEvent(ev)
        }

        // Handle zoomed horizontal panning alongside native vertical RecyclerView scrolling.
        if (currentScale > 1.01f) {
            when (actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastPanX = ev.x
                    lastPanY = ev.y
                    isPanning = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.x - lastPanX
                    val dy = ev.y - lastPanY
                    if (!isPanning && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        isPanning = true
                        cancelGestureDetector(ev)
                    }
                    if (isPanning) {
                        translateX += dx
                        // Apply vertical pan slack first, then forward remainder to RecyclerView scroll.
                        val maxTy = maxTranslateY()
                        val prevTy = translateY
                        val desiredTy = (translateY + dy).coerceIn(-maxTy, maxTy)
                        val consumedY = desiredTy - prevTy
                        translateY = desiredTy
                        applyTransform()

                        val remainingDy = dy - consumedY
                        if (abs(remainingDy) > 0.5f) {
                            targetRecyclerView?.scrollBy(0, (-remainingDy / currentScale).toInt())
                        }
                        lastPanX = ev.x
                        lastPanY = ev.y
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isPanning) {
                        isPanning = false
                        val cancel = MotionEvent.obtain(ev)
                        cancel.action = MotionEvent.ACTION_CANCEL
                        super.dispatchTouchEvent(cancel)
                        cancel.recycle()
                        return true
                    }
                }
            }
        }

        return super.dispatchTouchEvent(ev)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        applyTransform()
    }

    private fun maxTranslateX(): Float = (width * (currentScale - 1f)) / 2f

    private fun maxTranslateY(): Float = (height * (currentScale - 1f)) / 2f

    private fun applyTransform() {
        val child = targetRecyclerView ?: (if (childCount > 0) getChildAt(0) else null) ?: return
        val maxTx = maxTranslateX().coerceAtLeast(0f)
        val maxTy = maxTranslateY().coerceAtLeast(0f)
        translateX = translateX.coerceIn(-maxTx, maxTx)
        translateY = translateY.coerceIn(-maxTy, maxTy)

        child.pivotX = width / 2f
        child.pivotY = height / 2f
        child.scaleX = currentScale
        child.scaleY = currentScale
        child.translationX = translateX
        child.translationY = translateY
    }

    private fun animateZoomTo(targetScale: Float, focusX: Float, focusY: Float) {
        zoomAnimator?.cancel()
        val startScale = currentScale
        val startTx = translateX
        val startTy = translateY

        val endScale = targetScale.coerceIn(MIN_SCALE, MAX_SCALE)
        val endTx: Float
        val endTy: Float
        if (endScale <= 1.01f) {
            endTx = 0f
            endTy = 0f
        } else {
            val ratio = endScale / startScale
            val fx = focusX - width / 2f
            val fy = focusY - height / 2f
            val maxTx = (width * (endScale - 1f)) / 2f
            val maxTy = (height * (endScale - 1f)) / 2f
            endTx = ((startTx - fx) * ratio + fx).coerceIn(-maxTx, maxTx)
            endTy = ((startTy - fy) * ratio + fy).coerceIn(-maxTy, maxTy)
        }

        zoomAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = ZOOM_ANIM_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                currentScale = startScale + (endScale - startScale) * t
                translateX = startTx + (endTx - startTx) * t
                translateY = startTy + (endTy - startTy) * t
                applyTransform()
            }
            start()
        }
    }

    /**
     * Prevents single-tap reader zones from firing when the user clicks an interactive button
     * inside a page item (such as the per-page Retry button).
     */
    private fun isTouchingClickableButton(x: Float, y: Float): Boolean {
        val rv = targetRecyclerView ?: return false
        val localX = (x - rv.pivotX - rv.translationX) / rv.scaleX.coerceAtLeast(0.01f) + rv.pivotX
        val localY = (y - rv.pivotY - rv.translationY) / rv.scaleY.coerceAtLeast(0.01f) + rv.pivotY
        val child = rv.findChildViewUnder(localX, localY) ?: return false
        val retryBtn = child.findViewById<View?>(com.hippo.ehviewer.R.id.enh_page_retry_button)
            ?: return false
        if (retryBtn.visibility != View.VISIBLE) return false
        val locContainer = IntArray(2)
        val locBtn = IntArray(2)
        getLocationOnScreen(locContainer)
        retryBtn.getLocationOnScreen(locBtn)
        val left = (locBtn[0] - locContainer[0]).toFloat()
        val top = (locBtn[1] - locContainer[1]).toFloat()
        return x >= left && x <= left + retryBtn.width && y >= top && y <= top + retryBtn.height
    }
}
