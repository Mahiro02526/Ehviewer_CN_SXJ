package com.hippo.ehviewer.enhancements.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WebtoonAutoScrollControllerTest {

    @Test
    fun computeStepPixelsScalesWithSpeedAndDensity() {
        val oneFrameAt60HzNs = 16_666_667L
        val step1x = WebtoonAutoScrollController.computeStepPixels(oneFrameAt60HzNs, speedIndex = 2, density = 3.0f)
        val step2x = WebtoonAutoScrollController.computeStepPixels(oneFrameAt60HzNs, speedIndex = 5, density = 3.0f)

        // 1.0x = 140 dp/s * 3.0 density = 420 px/s -> ~7.0 px per 16.67ms frame
        assertEquals(7.0f, step1x, 0.1f)
        // 2.0x = 280 dp/s * 3.0 density = 840 px/s -> ~14.0 px per 16.67ms frame
        assertEquals(14.0f, step2x, 0.2f)
        assertTrue(step2x > step1x)
    }

    @Test
    fun computeStepPixelsClampsHugeFrameGapsAndRejectsNonPositiveDeltas() {
        assertEquals(0f, WebtoonAutoScrollController.computeStepPixels(0L, 2, 3.0f), 0.0001f)
        assertEquals(0f, WebtoonAutoScrollController.computeStepPixels(-1000L, 2, 3.0f), 0.0001f)

        val stepAt50Ms = WebtoonAutoScrollController.computeStepPixels(50_000_000L, 2, 2.0f)
        val stepAt5Sec = WebtoonAutoScrollController.computeStepPixels(5_000_000_000L, 2, 2.0f)
        assertEquals(stepAt50Ms, stepAt5Sec, 0.0001f)
    }

    @Test
    fun speedLabelsClampOutOfBoundsIndicesSafely() {
        assertEquals("0.5×", WebtoonAutoScrollController.speedLabelForIndex(-10))
        assertEquals("1.0×", WebtoonAutoScrollController.speedLabelForIndex(2))
        assertEquals("3.0×", WebtoonAutoScrollController.speedLabelForIndex(99))
    }
}
