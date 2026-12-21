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
 * Per-spread pinch-to-zoom and double-tap zoom container for the Horizontal Paged Modern Reader.
 *
 * - At 1.0x: horizontal drags flow unimpeded to the parent horizontal RecyclerView + PagerSnapHelper.
 * - At >1.0x: captures panning within zoomed bounds and cleanly releases parent interception
 *   at the horizontal left/right edge so continuing to drag turns the page naturally.
 */
class PagedZoomContainer @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    interface GestureListener {
        fun onTapLeftArea()
        fun onTapRightArea()
        fun onTapNextPage()
        fun onTapPrevPage()
        fun onTapMenuArea()
        fun onTapSliderArea()
        fun onLongPressAt(normalizedX: Float)
    }

    companion object {
        private const val MIN_SCALE = 1.0f
        private const val MAX_SCALE = 3.5f
        private const val DOUBLE_TAP_SCALE = 2.2f
        private const val ZOOM_ANIM_MS = 200L
        private const val EDGE_EPSILON_PX = 2f
    }

    var gestureListener: GestureListener? = null
    var contentChild: View? = null

    private var currentScale = MIN_SCALE
    private var translateX = 0f
    private var translateY = 0f

    private var isScaling = false
    private var isPanning = false
    private var lastTouchX = 0f
    private var lastTouchY = 0f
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
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val prev = currentScale
                val next = (currentScale * detector.scaleFactor).coerceIn(MIN_SCALE, MAX_SCALE)
                if (next != prev) {
                    val ratio = next / prev
                    val fx = detector.focusX - width / 2f
                    val fy = detector.focusY - height / 2f
                    translateX = (translateX - fx) * ratio + fx
                    translateY = (translateY - fy) * ratio + fy
                    currentScale = next
                    applyTransform()
                }
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                isScaling = false
                if (currentScale < 1.04f) {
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
                val target = if (currentScale > 1.15f) MIN_SCALE else DOUBLE_TAP_SCALE
                animateZoomTo(target, e.x, e.y)
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                if (touchGuard.canTriggerLongPress(
                        isScaling = isScaling,
                        isPanning = isPanning,
                        parentCurrentlyScrolling = isParentRecyclerScrolling()
                    )
                ) {
                    val w = width.coerceAtLeast(1).toFloat()
                    gestureListener?.onLongPressAt((e.x / w).coerceIn(0f, 1f))
                }
            }
        }
    )

    fun onParentScrolled() {
        touchGuard.onScrollObserved()
        cancelGestureDetector()
    }

    private fun isParentRecyclerScrolling(): Boolean {
        val rv = parent as? RecyclerView ?: return false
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
        val actionMasked = ev.actionMasked
        scaleDetector.onTouchEvent(ev)

        if (isScaling || ev.pointerCount > 1) {
            touchGuard.onMultiTouch()
            cancelGestureDetector(ev)
            parent?.requestDisallowInterceptTouchEvent(true)
            return true
        }

        when (actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val hitButton = isTouchingRetryButton(ev.x, ev.y)
                touchGuard.onDown(
                    x = ev.x,
                    y = ev.y,
                    parentScrolling = isParentRecyclerScrolling(),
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
            }
            MotionEvent.ACTION_CANCEL -> {
                touchGuard.onCancel()
                cancelGestureDetector(ev)
            }
        }

        if (touchGuard.shouldFeedGestureDetector()) {
            gestureDetector.onTouchEvent(ev)
        }

        if (currentScale > 1.01f) {
            when (actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastTouchX = ev.x
                    lastTouchY = ev.y
                    isPanning = false
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.x - lastTouchX
                    val dy = ev.y - lastTouchY
                    if (!isPanning && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        isPanning = true
                        cancelGestureDetector(ev)
                    }
                    if (isPanning) {
                        val maxTx = maxTranslateX()
                        val atLeftEdgeDraggingRight = dx > 0f && translateX >= maxTx - EDGE_EPSILON_PX
                        val atRightEdgeDraggingLeft = dx < 0f && translateX <= -maxTx + EDGE_EPSILON_PX
                        val mostlyHorizontal = abs(dx) > abs(dy) * 1.25f

                        if (mostlyHorizontal && (atLeftEdgeDraggingRight || atRightEdgeDraggingLeft)) {
                            // Release interception at edge so parent horizontal RecyclerView can turn page.
                            parent?.requestDisallowInterceptTouchEvent(false)
                            return super.dispatchTouchEvent(ev)
                        }

                        parent?.requestDisallowInterceptTouchEvent(true)
                        translateX += dx
                        translateY += dy
                        applyTransform()
                        lastTouchX = ev.x
                        lastTouchY = ev.y
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isPanning = false
                    parent?.requestDisallowInterceptTouchEvent(false)
                }
            }
        } else if (actionMasked == MotionEvent.ACTION_DOWN) {
            parent?.requestDisallowInterceptTouchEvent(false)
        }

        val handledByChild = super.dispatchTouchEvent(ev)
        // Crucial: return true on single-touch streams not handled by child buttons so parent
        // RecyclerView registers this view as mFirstTouchTarget and delivers ACTION_CANCEL
        // immediately when a horizontal swipe is intercepted (preventing orphaned long-presses).
        return handledByChild || !touchGuard.isSuppressedByChildControl()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        return true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        applyTransform()
    }

    private fun maxTranslateX(): Float = (width * (currentScale - 1f)) / 2f

    private fun maxTranslateY(): Float = (height * (currentScale - 1f)) / 2f

    private fun applyTransform() {
        val child = contentChild ?: (if (childCount > 0) getChildAt(0) else null) ?: return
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

    private fun isTouchingRetryButton(x: Float, y: Float): Boolean {
        val ids = intArrayOf(
            com.hippo.ehviewer.R.id.enh_slot_left_retry,
            com.hippo.ehviewer.R.id.enh_slot_right_retry
        )
        val locContainer = IntArray(2)
        val locBtn = IntArray(2)
        getLocationOnScreen(locContainer)
        for (id in ids) {
            val btn = findViewById<View?>(id) ?: continue
            if (btn.visibility != View.VISIBLE || !btn.isShown) continue
            btn.getLocationOnScreen(locBtn)
            val left = (locBtn[0] - locContainer[0]).toFloat()
            val top = (locBtn[1] - locContainer[1]).toFloat()
            if (x >= left && x <= left + btn.width && y >= top && y <= top + btn.height) {
                return true
            }
        }
        return false
    }
}
