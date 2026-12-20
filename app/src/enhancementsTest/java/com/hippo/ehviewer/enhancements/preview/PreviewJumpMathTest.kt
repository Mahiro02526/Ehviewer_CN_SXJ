package com.hippo.ehviewer.enhancements.preview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PreviewJumpMathTest {

    @Test
    fun resolveTotalImages_prefersGalleryPagesWhenPositive() {
        assertEquals(320, PreviewJumpMath.resolveTotalImages(320, 16, 20, 20))
        assertEquals(18, PreviewJumpMath.resolveTotalImages(18, 1, 20, 18))
    }

    @Test
    fun resolveTotalImages_fallsBackToPreviewEstimateOrLoadedCount() {
        assertEquals(160, PreviewJumpMath.resolveTotalImages(0, 8, 20, 20))
        assertEquals(45, PreviewJumpMath.resolveTotalImages(0, 0, 20, 45))
        assertEquals(0, PreviewJumpMath.resolveTotalImages(-1, 0, 0, 0))
    }

    @Test
    fun resolvePreviewPerPage_usesObservedThenComputedThenDefault() {
        assertEquals(40, PreviewJumpMath.resolvePreviewPerPage(40, 320, 8))
        assertEquals(20, PreviewJumpMath.resolvePreviewPerPage(0, 100, 5))
        assertEquals(21, PreviewJumpMath.resolvePreviewPerPage(0, 101, 5))
        assertEquals(12, PreviewJumpMath.resolvePreviewPerPage(0, 12, 1))
        assertEquals(20, PreviewJumpMath.resolvePreviewPerPage(0, 0, 0))
    }

    @Test
    fun parseImageNumber_validatesRangeAndWhitespace() {
        assertEquals(1, PreviewJumpMath.parseImageNumber("1", 320))
        assertEquals(147, PreviewJumpMath.parseImageNumber("  147 ", 320))
        assertEquals(320, PreviewJumpMath.parseImageNumber("320", 320))

        assertNull(PreviewJumpMath.parseImageNumber("0", 320))
        assertNull(PreviewJumpMath.parseImageNumber("-5", 320))
        assertNull(PreviewJumpMath.parseImageNumber("321", 320))
        assertNull(PreviewJumpMath.parseImageNumber("abc", 320))
        assertNull(PreviewJumpMath.parseImageNumber("   ", 320))
        assertNull(PreviewJumpMath.parseImageNumber(null, 320))
    }

    @Test
    fun mapImageToPreviewPage_mapsExactBoundariesFor20And40PerPage() {
        // 20-per-page boundaries
        val img20 = PreviewJumpMath.mapImageToPreviewPage(20, 320, 16, 20)
        assertEquals(20, img20.imageNumberOneBased)
        assertEquals(19, img20.imageIndexZeroBased)
        assertEquals(0, img20.previewPageZeroBased)
        assertEquals(19, img20.offsetInPreviewPage)

        val img21 = PreviewJumpMath.mapImageToPreviewPage(21, 320, 16, 20)
        assertEquals(21, img21.imageNumberOneBased)
        assertEquals(20, img21.imageIndexZeroBased)
        assertEquals(1, img21.previewPageZeroBased)
        assertEquals(0, img21.offsetInPreviewPage)

        val img147 = PreviewJumpMath.mapImageToPreviewPage(147, 320, 16, 20)
        assertEquals(7, img147.previewPageZeroBased) // 1-based page 8
        assertEquals(6, img147.offsetInPreviewPage)

        // 40-per-page boundaries
        val img41of40 = PreviewJumpMath.mapImageToPreviewPage(41, 200, 5, 40)
        assertEquals(1, img41of40.previewPageZeroBased)
        assertEquals(0, img41of40.offsetInPreviewPage)
    }

    @Test
    fun mapImageToPreviewPage_clampsOutOfBoundsAndSinglePageGalleries() {
        val single = PreviewJumpMath.mapImageToPreviewPage(1, 1, 1, 20)
        assertEquals(1, single.imageNumberOneBased)
        assertEquals(0, single.previewPageZeroBased)
        assertEquals(0, single.offsetInPreviewPage)

        val clampedHigh = PreviewJumpMath.mapImageToPreviewPage(999, 50, 3, 20)
        assertEquals(50, clampedHigh.imageNumberOneBased)
        assertEquals(49, clampedHigh.imageIndexZeroBased)
        assertEquals(2, clampedHigh.previewPageZeroBased)
        assertEquals(9, clampedHigh.offsetInPreviewPage)

        val clampedLow = PreviewJumpMath.mapImageToPreviewPage(-3, 50, 3, 20)
        assertEquals(1, clampedLow.imageNumberOneBased)
        assertEquals(0, clampedLow.previewPageZeroBased)
    }
}
