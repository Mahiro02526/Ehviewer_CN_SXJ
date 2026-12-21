package com.hippo.ehviewer.enhancements.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewTileSharpenerTest {

    @Test
    fun sharpenArgbPixels_preservesFlatRegionsAndAlpha() {
        val color = (0xCC shl 24) or (120 shl 16) or (80 shl 8) or 200
        val pixels = IntArray(25) { color }
        val out = PreviewTileSharpener.sharpenArgbPixels(pixels, 5, 5, amount = 0.5f)
        for (p in out) {
            assertEquals(color, p)
        }
    }

    @Test
    fun sharpenArgbPixels_increasesEdgeContrastAndClampsSafely() {
        // 3x3 image with dark neighbors (100) and brighter center (180)
        val dark = (0xFF shl 24) or (100 shl 16) or (100 shl 8) or 100
        val bright = (0xFF shl 24) or (180 shl 16) or (180 shl 8) or 180
        val pixels = IntArray(9) { dark }
        pixels[4] = bright

        val out = PreviewTileSharpener.sharpenArgbPixels(pixels, 3, 3, amount = 0.5f)
        val outCenterR = (out[4] ushr 16) and 0xFF
        // Center should become crisper (> 180) and clamped <= 255
        assertTrue("Expected sharpened center > 180, got $outCenterR", outCenterR in 210..230)
        assertEquals(0xFF, (out[4] ushr 24) and 0xFF)
    }

    @Test
    fun sharpenArgbPixels_clampsExtremeWhiteAndBlack() {
        val black = (0xFF shl 24)
        val white = (0xFF shl 24) or 0xFFFFFF
        val pixels = IntArray(9) { black }
        pixels[4] = white
        val out = PreviewTileSharpener.sharpenArgbPixels(pixels, 3, 3, amount = 1.0f)
        assertEquals(white, out[4])
    }
}
