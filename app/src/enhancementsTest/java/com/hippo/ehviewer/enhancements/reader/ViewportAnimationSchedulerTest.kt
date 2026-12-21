package com.hippo.ehviewer.enhancements.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewportAnimationSchedulerTest {

    private class FakeAnimationHandle : AnimationHandle {
        override var isRunning: Boolean = false
            private set
        var startCount = 0
        var stopCount = 0

        override fun start() {
            if (!isRunning) {
                isRunning = true
                startCount++
            }
        }

        override fun stop() {
            if (isRunning) {
                isRunning = false
                stopCount++
            }
        }
    }

    @Test
    fun startsOnlyViewportVisibleItemsUpToConcurrencyCapPrioritizingCenter() {
        val scheduler = ViewportAnimationScheduler<Int>(maxConcurrent = 3)
        val handles = (0..5).associateWith { FakeAnimationHandle() }
        handles.forEach { (k, h) -> scheduler.register(k, h) }

        // Viewport 0..1000 (center = 500)
        scheduler.updateViewport(
            viewportTop = 0,
            viewportBottom = 1000,
            visibleItems = listOf(
                VisibleAnimatedItem(0, -300, -10),   // completely above viewport
                VisibleAnimatedItem(1, 0, 200),      // center 100 (dist 400)
                VisibleAnimatedItem(2, 200, 450),    // center 325 (dist 175) -> #2
                VisibleAnimatedItem(3, 450, 650),    // center 550 (dist 50)  -> #1
                VisibleAnimatedItem(4, 650, 900),    // center 775 (dist 275) -> #3
                VisibleAnimatedItem(5, 900, 1200)    // center 1050 (dist 550)
            )
        )

        assertEquals(setOf(2, 3, 4), scheduler.activeKeys())
        assertFalse(handles[0]!!.isRunning)
        assertFalse(handles[1]!!.isRunning)
        assertTrue(handles[2]!!.isRunning)
        assertTrue(handles[3]!!.isRunning)
        assertTrue(handles[4]!!.isRunning)
        assertFalse(handles[5]!!.isRunning)
    }

    @Test
    fun unregisterStopsAnimationAndPromotesNextVisibleItem() {
        val scheduler = ViewportAnimationScheduler<Int>(maxConcurrent = 2)
        val h1 = FakeAnimationHandle()
        val h2 = FakeAnimationHandle()
        val h3 = FakeAnimationHandle()
        scheduler.register(1, h1)
        scheduler.register(2, h2)
        scheduler.register(3, h3)

        scheduler.updateViewport(
            0, 1000,
            listOf(
                VisibleAnimatedItem(1, 400, 600), // center 500 (dist 0)
                VisibleAnimatedItem(2, 600, 800), // center 700 (dist 200)
                VisibleAnimatedItem(3, 0, 200)    // center 100 (dist 400)
            )
        )
        assertEquals(setOf(1, 2), scheduler.activeKeys())

        scheduler.unregister(1, h1)
        assertFalse(h1.isRunning)
        assertEquals(setOf(2, 3), scheduler.activeKeys())
    }

    @Test
    fun hostPauseStopsAllAndResumeRestoresSelectedVisibleAnimations() {
        val scheduler = ViewportAnimationScheduler<Int>(maxConcurrent = 4)
        val h1 = FakeAnimationHandle()
        val h2 = FakeAnimationHandle()
        scheduler.register(1, h1)
        scheduler.register(2, h2)

        scheduler.updateViewport(
            0, 1000,
            listOf(
                VisibleAnimatedItem(1, 100, 400),
                VisibleAnimatedItem(2, 450, 850)
            )
        )
        assertEquals(setOf(1, 2), scheduler.activeKeys())

        scheduler.onHostPause()
        assertEquals(emptySet<Int>(), scheduler.activeKeys())

        scheduler.onHostResume()
        assertEquals(setOf(1, 2), scheduler.activeKeys())
    }

    @Test
    fun reRegisteringSameKeyStopsPreviousHandle() {
        val scheduler = ViewportAnimationScheduler<Int>(maxConcurrent = 2)
        val oldHandle = FakeAnimationHandle()
        val newHandle = FakeAnimationHandle()

        scheduler.register(10, oldHandle)
        scheduler.updateViewport(0, 1000, listOf(VisibleAnimatedItem(10, 200, 700)))
        assertTrue(oldHandle.isRunning)

        scheduler.register(10, newHandle)
        assertFalse(oldHandle.isRunning)
        assertTrue(newHandle.isRunning)
    }

    @Test
    fun cachedViewHolderDetachedOffScreenResumesWhenScrolledBackIntoView() {
        val scheduler = ViewportAnimationScheduler<Int>(maxConcurrent = 4)
        val gif0 = FakeAnimationHandle()
        val gif1 = FakeAnimationHandle()

        // Both GIFs load and enter viewport
        scheduler.register(0, gif0)
        scheduler.register(1, gif1)
        scheduler.updateViewport(
            0, 1000,
            listOf(
                VisibleAnimatedItem(0, 0, 500),
                VisibleAnimatedItem(1, 500, 1000)
            )
        )
        assertEquals(setOf(0, 1), scheduler.activeKeys())

        // Scroll down: GIF 0 detaches into RecyclerView mCachedViews without unbinding
        scheduler.onViewDetached(0, gif0)
        scheduler.updateViewport(
            0, 1000,
            listOf(VisibleAnimatedItem(1, 0, 600))
        )
        assertFalse(gif0.isRunning)
        assertTrue(gif1.isRunning)

        // Scroll back up: cached ViewHolder re-attaches without calling onBindViewHolder
        scheduler.register(0, gif0)
        scheduler.updateViewport(
            0, 1000,
            listOf(
                VisibleAnimatedItem(0, 0, 500),
                VisibleAnimatedItem(1, 500, 1000)
            )
        )
        assertTrue("Scrolled-back cached GIF must resume playing", gif0.isRunning)
        assertTrue(gif1.isRunning)
        assertEquals(2, gif0.startCount)
    }

    @Test
    fun loadingSecondGifOnScreenDoesNotFreezeFirstVisibleGif() {
        val scheduler = ViewportAnimationScheduler<Int>(maxConcurrent = 4)
        val gif0 = FakeAnimationHandle()
        val gif1 = FakeAnimationHandle()

        // First GIF loads and plays
        scheduler.register(0, gif0)
        scheduler.updateViewport(0, 1000, listOf(VisibleAnimatedItem(0, 0, 480)))
        assertEquals(setOf(0), scheduler.activeKeys())

        // Second GIF finishes loading in the same viewport
        scheduler.register(1, gif1)
        scheduler.updateViewport(
            0, 1000,
            listOf(
                VisibleAnimatedItem(0, 0, 480),
                VisibleAnimatedItem(1, 500, 980)
            )
        )
        assertEquals(setOf(0, 1), scheduler.activeKeys())
        assertEquals(1, gif0.startCount) // Did not unnecessarily restart
        assertEquals(1, gif1.startCount)
    }
}
