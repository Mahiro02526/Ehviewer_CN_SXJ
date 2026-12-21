package com.hippo.ehviewer.enhancements.reader

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderTouchGuardTest {

    @Test
    fun horizontalSwipeCancelledByRecycler_neverTriggersLongPressOrTap() {
        val guard = ReaderTouchGuard(touchSlopPx = 24f)
        guard.onDown(x = 800f, y = 1000f, parentScrolling = false, hitInteractiveChild = false)
        assertTrue(guard.shouldFeedGestureDetector())

        // Parent horizontal RecyclerView intercepts swipe and delivers ACTION_CANCEL
        guard.onCancel()

        assertFalse(guard.shouldFeedGestureDetector())
        assertFalse(guard.canTriggerLongPress(isScaling = false, isPanning = false, parentCurrentlyScrolling = false))
        assertFalse(guard.canTriggerSingleTap(isScaling = false, isPanning = false))
    }

    @Test
    fun verticalSwipeBeyondSlop_cancelsImmediatelyAndNeverTriggersTapOnUp() {
        val guard = ReaderTouchGuard(touchSlopPx = 24f)
        guard.onDown(x = 500f, y = 400f, parentScrolling = false, hitInteractiveChild = false)

        // Small jitter stays within slop
        assertFalse(guard.onMove(x = 502f, y = 410f))
        // Top-to-bottom drag exceeds touch slop
        assertTrue(guard.onMove(x = 504f, y = 440f))
        assertFalse(guard.shouldFeedGestureDetector())

        guard.onUp()
        assertFalse(guard.canTriggerSingleTap(isScaling = false, isPanning = false))
        assertFalse(guard.canTriggerLongPress(isScaling = false, isPanning = false, parentCurrentlyScrolling = false))
    }

    @Test
    fun shortScrollOrCatchingFling_neverRegistersAccidentalTap() {
        // Case A: catching an active fling (parentScrolling == true on ACTION_DOWN)
        val catchFling = ReaderTouchGuard(touchSlopPx = 24f)
        catchFling.onDown(x = 500f, y = 900f, parentScrolling = true, hitInteractiveChild = false)
        catchFling.onUp()
        assertFalse(catchFling.canTriggerSingleTap(isScaling = false, isPanning = false))

        // Case B: RecyclerView scrolled even 1px during gesture
        val microScroll = ReaderTouchGuard(touchSlopPx = 24f)
        microScroll.onDown(x = 500f, y = 900f, parentScrolling = false, hitInteractiveChild = false)
        microScroll.onScrollObserved()
        microScroll.onUp()
        assertFalse(microScroll.canTriggerSingleTap(isScaling = false, isPanning = false))
    }

    @Test
    fun multiTouchPinchAndChildButton_suppressReaderTapAndLongPress() {
        val pinch = ReaderTouchGuard(touchSlopPx = 24f)
        pinch.onDown(x = 400f, y = 600f, parentScrolling = false, hitInteractiveChild = false)
        pinch.onMultiTouch()
        pinch.onUp()
        assertFalse(pinch.canTriggerSingleTap(isScaling = false, isPanning = false))
        assertFalse(pinch.canTriggerLongPress(isScaling = false, isPanning = false, parentCurrentlyScrolling = false))

        val retryBtn = ReaderTouchGuard(touchSlopPx = 24f)
        retryBtn.onDown(x = 500f, y = 1200f, parentScrolling = false, hitInteractiveChild = true)
        assertTrue(retryBtn.isSuppressedByChildControl())
        assertFalse(retryBtn.shouldFeedGestureDetector())
        retryBtn.onUp()
        assertFalse(retryBtn.canTriggerSingleTap(isScaling = false, isPanning = false))
    }

    @Test
    fun intentionalStationaryTapAndLongPress_areAllowed() {
        val tap = ReaderTouchGuard(touchSlopPx = 24f)
        tap.onDown(x = 540f, y = 1200f, parentScrolling = false, hitInteractiveChild = false)
        assertFalse(tap.onMove(x = 544f, y = 1203f))
        tap.onUp()
        assertTrue(tap.canTriggerSingleTap(isScaling = false, isPanning = false))

        val longPress = ReaderTouchGuard(touchSlopPx = 24f)
        longPress.onDown(x = 540f, y = 1200f, parentScrolling = false, hitInteractiveChild = false)
        assertFalse(longPress.onMove(x = 542f, y = 1202f))
        assertTrue(longPress.canTriggerLongPress(isScaling = false, isPanning = false, parentCurrentlyScrolling = false))
        // Once finger lifts, long press can no longer fire
        longPress.onUp()
        assertFalse(longPress.canTriggerLongPress(isScaling = false, isPanning = false, parentCurrentlyScrolling = false))
    }
}
