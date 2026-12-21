package com.hippo.ehviewer.enhancements.reader

import kotlin.math.hypot

/**
 * Pure, unit-testable touch state machine that prevents accidental taps and long-presses
 * during swipes, flings, overscroll pulls, pinch-zooms, and button clicks in Modern Readers.
 */
class ReaderTouchGuard(
    private val touchSlopPx: Float
) {
    private var downX = 0f
    private var downY = 0f
    private var pointerDown = false
    private var movedBeyondSlop = false
    private var wasScrollingOnDown = false
    private var scrolledDuringGesture = false
    private var multiTouchOccurred = false
    private var suppressedByChildControl = false
    private var cancelled = false

    fun onDown(
        x: Float,
        y: Float,
        parentScrolling: Boolean,
        hitInteractiveChild: Boolean
    ) {
        downX = x
        downY = y
        pointerDown = true
        movedBeyondSlop = false
        wasScrollingOnDown = parentScrolling
        scrolledDuringGesture = false
        multiTouchOccurred = false
        suppressedByChildControl = hitInteractiveChild
        cancelled = false
    }

    /**
     * Records pointer motion and returns true at the exact moment this gesture transitions
     * into a drag (exceeding touch slop) so callers can cancel GestureDetector immediately.
     */
    fun onMove(x: Float, y: Float): Boolean {
        if (!pointerDown || movedBeyondSlop) return false
        val dist = hypot((x - downX).toDouble(), (y - downY).toDouble()).toFloat()
        if (dist > touchSlopPx) {
            movedBeyondSlop = true
            return true
        }
        return false
    }

    fun onMultiTouch() {
        multiTouchOccurred = true
        movedBeyondSlop = true
    }

    fun onScrollObserved() {
        if (pointerDown) {
            scrolledDuringGesture = true
            movedBeyondSlop = true
        }
    }

    fun onUp() {
        pointerDown = false
    }

    fun onCancel() {
        pointerDown = false
        cancelled = true
        movedBeyondSlop = true
    }

    fun isSuppressedByChildControl(): Boolean = suppressedByChildControl

    fun shouldFeedGestureDetector(): Boolean {
        return !suppressedByChildControl && !multiTouchOccurred && !cancelled && !movedBeyondSlop
    }

    fun canTriggerSingleTap(isScaling: Boolean, isPanning: Boolean): Boolean {
        return !cancelled &&
            !suppressedByChildControl &&
            !multiTouchOccurred &&
            !movedBeyondSlop &&
            !wasScrollingOnDown &&
            !scrolledDuringGesture &&
            !isScaling &&
            !isPanning
    }

    fun canTriggerLongPress(
        isScaling: Boolean,
        isPanning: Boolean,
        parentCurrentlyScrolling: Boolean
    ): Boolean {
        return pointerDown &&
            !cancelled &&
            !suppressedByChildControl &&
            !multiTouchOccurred &&
            !movedBeyondSlop &&
            !wasScrollingOnDown &&
            !scrolledDuringGesture &&
            !parentCurrentlyScrolling &&
            !isScaling &&
            !isPanning
    }
}
