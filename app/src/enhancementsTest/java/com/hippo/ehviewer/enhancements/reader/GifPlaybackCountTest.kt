package com.hippo.ehviewer.enhancements.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GifPlaybackCountTest {

    private class FiniteFakeHandle(
        private val playCountProvider: () -> Int
    ) : AnimationHandle {
        override var isRunning: Boolean = false
            private set

        var startCount: Int = 0
            private set
        var stopCount: Int = 0
            private set
        var lastAppliedRepeatCount: Int = Int.MIN_VALUE
            private set
        private var completedInVisit: Boolean = false

        override fun start() {
            val plays = playCountProvider()
            val targetRepeat = GifRepeatPolicy.toAndroidRepeatCount(plays)
            if (completedInVisit && targetRepeat == lastAppliedRepeatCount && plays > 0) {
                return
            }
            lastAppliedRepeatCount = targetRepeat
            if (!isRunning) {
                isRunning = true
                startCount++
            }
        }

        override fun stop() {
            completedInVisit = false
            if (isRunning) {
                isRunning = false
                stopCount++
            }
        }

        override fun onPlaybackCountChanged(playCount: Int) {
            completedInVisit = false
            lastAppliedRepeatCount = GifRepeatPolicy.toAndroidRepeatCount(playCount)
            if (isRunning) {
                isRunning = false
                stopCount++
            }
        }

        override fun replay() {
            completedInVisit = false
            if (isRunning) {
                isRunning = false
                stopCount++
            }
            start()
        }

        fun simulateNaturalCompletion() {
            isRunning = false
            if (playCountProvider() > 0) {
                completedInVisit = true
            }
        }
    }

    @Test
    fun repeatPolicy_mapsUserPlayCountToAndroidRepeatCount() {
        assertEquals(GifRepeatPolicy.ANDROID_REPEAT_INFINITE, GifRepeatPolicy.toAndroidRepeatCount(0))
        assertEquals(GifRepeatPolicy.ANDROID_REPEAT_INFINITE, GifRepeatPolicy.toAndroidRepeatCount(-3))
        assertEquals(0, GifRepeatPolicy.toAndroidRepeatCount(1))
        assertEquals(1, GifRepeatPolicy.toAndroidRepeatCount(2))
        assertEquals(2, GifRepeatPolicy.toAndroidRepeatCount(3))
        assertEquals(9, GifRepeatPolicy.toAndroidRepeatCount(10))
    }

    @Test
    fun finitePlayCount_doesNotRestartOnSmallScrollAfterCompletionUntilLeftAndReturned() {
        val scheduler = ViewportAnimationScheduler<Int>(maxConcurrent = 4, playbackCount = 2)
        val handle = FiniteFakeHandle { scheduler.playbackCount }
        scheduler.register(0, handle)

        // Enters viewport -> starts playing with Android repeatCount = 1 (2 plays total)
        scheduler.updateViewport(0, 1000, listOf(VisibleAnimatedItem(0, 100, 600)))
        assertTrue(handle.isRunning)
        assertEquals(1, handle.startCount)
        assertEquals(1, handle.lastAppliedRepeatCount)

        // Finishes its 2 plays naturally
        handle.simulateNaturalCompletion()
        assertFalse(handle.isRunning)

        // Small scroll while still inside viewport -> must NOT restart!
        scheduler.updateViewport(50, 1050, listOf(VisibleAnimatedItem(0, 100, 600)))
        assertFalse(handle.isRunning)
        assertEquals(1, handle.startCount)

        // Scrolls completely out of viewport -> stop resets completion flag
        scheduler.updateViewport(1200, 2200, emptyList())
        assertFalse(handle.isRunning)

        // Scrolls back into viewport -> plays fresh 2 times!
        scheduler.updateViewport(0, 1000, listOf(VisibleAnimatedItem(0, 100, 600)))
        assertTrue(handle.isRunning)
        assertEquals(2, handle.startCount)
    }

    @Test
    fun replayKey_restartsCompletedFiniteGifOnDemand() {
        val scheduler = ViewportAnimationScheduler<Int>(maxConcurrent = 4, playbackCount = 1)
        val handle = FiniteFakeHandle { scheduler.playbackCount }
        scheduler.register(5, handle)
        scheduler.updateViewport(0, 1000, listOf(VisibleAnimatedItem(5, 100, 500)))
        assertTrue(handle.isRunning)

        handle.simulateNaturalCompletion()
        assertFalse(handle.isRunning)

        assertTrue(scheduler.hasRegisteredAnimation(5))
        assertTrue(scheduler.replayKey(5))
        assertTrue(handle.isRunning)
        assertEquals(2, handle.startCount)
    }

    @Test
    fun changingPlaybackCount_updatesLiveAndRestartsVisibleHandles() {
        val scheduler = ViewportAnimationScheduler<Int>(maxConcurrent = 4, playbackCount = 1)
        val handle = FiniteFakeHandle { scheduler.playbackCount }
        scheduler.register(3, handle)
        scheduler.updateViewport(0, 1000, listOf(VisibleAnimatedItem(3, 100, 500)))
        handle.simulateNaturalCompletion()
        assertFalse(handle.isRunning)

        // User changes playback count from 1x to 5x -> restarts immediately with repeatCount = 4
        scheduler.playbackCount = 5
        assertTrue(handle.isRunning)
        assertEquals(4, handle.lastAppliedRepeatCount)

        // User changes playback count back to Infinite (0) -> repeatCount = -1
        scheduler.playbackCount = 0
        assertTrue(handle.isRunning)
        assertEquals(GifRepeatPolicy.ANDROID_REPEAT_INFINITE, handle.lastAppliedRepeatCount)
    }

    @Test
    fun drawableAnimationHandle_doesNotRestartWhenAnimatableStopsBeforeCallbackArrives() {
        var running = false
        var startCalls = 0
        val fakeAnimatable = object : android.graphics.drawable.Animatable {
            override fun start() {
                running = true
                startCalls++
            }
            override fun stop() {
                running = false
            }
            override fun isRunning(): Boolean = running
        }

        val handle = DrawableAnimationHandle(
            animatable = fakeAnimatable,
            hostView = null,
            drawable = null,
            playCountProvider = { 1 }
        )

        // First entry into viewport -> starts once
        handle.start()
        assertTrue(running)
        assertEquals(1, startCalls)

        // Simulate RenderThread finishing the 1x GIF before onAnimationEnd callback executes
        running = false

        // Subsequent scroll reconcile calls start() -> MUST NOT restart!
        handle.start()
        assertFalse(running)
        assertEquals(1, startCalls)

        // Leaving viewport (stop) and re-entering (start) -> plays fresh 1x!
        handle.stop()
        handle.start()
        assertTrue(running)
        assertEquals(2, startCalls)
    }
}
