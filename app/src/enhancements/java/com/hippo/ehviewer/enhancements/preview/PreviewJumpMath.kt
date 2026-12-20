package com.hippo.ehviewer.enhancements.preview

import kotlin.math.ceil
import kotlin.math.max

/**
 * Pure, deterministic pagination math bridging 1-based image numbers and
 * 0-based E-Hentai preview grid pages.
 */
object PreviewJumpMath {

    const val DEFAULT_PREVIEW_PER_PAGE = 20

    data class JumpTarget(
        val imageNumberOneBased: Int,
        val imageIndexZeroBased: Int,
        val previewPageZeroBased: Int,
        val offsetInPreviewPage: Int
    )

    @JvmStatic
    fun resolveTotalImages(
        galleryPages: Int,
        previewPages: Int,
        previewPerPage: Int,
        loadedItemCount: Int
    ): Int {
        if (galleryPages > 0) {
            return galleryPages
        }
        val estimated = if (previewPages > 0 && previewPerPage > 0) {
            previewPages * previewPerPage
        } else {
            0
        }
        return max(loadedItemCount.coerceAtLeast(0), estimated)
    }

    @JvmStatic
    fun resolvePreviewPerPage(
        observedPerPage: Int,
        totalImages: Int,
        previewPages: Int
    ): Int {
        if (observedPerPage > 0) {
            return observedPerPage
        }
        if (previewPages > 1 && totalImages > 0) {
            return ceil(totalImages.toDouble() / previewPages.toDouble()).toInt().coerceAtLeast(1)
        }
        if (previewPages == 1 && totalImages > 0) {
            return totalImages
        }
        return DEFAULT_PREVIEW_PER_PAGE
    }

    @JvmStatic
    fun parseImageNumber(rawInput: String?, totalImages: Int): Int? {
        if (totalImages <= 0 || rawInput.isNullOrBlank()) {
            return null
        }
        val value = rawInput.trim().toIntOrNull() ?: return null
        return if (value in 1..totalImages) value else null
    }

    @JvmStatic
    fun mapImageToPreviewPage(
        imageNumberOneBased: Int,
        totalImages: Int,
        previewPages: Int,
        previewPerPage: Int
    ): JumpTarget {
        val safeTotal = totalImages.coerceAtLeast(1)
        val clampedImage = imageNumberOneBased.coerceIn(1, safeTotal)
        val zeroBased = clampedImage - 1
        val safePerPage = previewPerPage.coerceAtLeast(1)

        val rawPreviewPage = zeroBased / safePerPage
        val clampedPreviewPage = if (previewPages > 0) {
            rawPreviewPage.coerceIn(0, previewPages - 1)
        } else {
            rawPreviewPage.coerceAtLeast(0)
        }
        val offset = (zeroBased - clampedPreviewPage * safePerPage).coerceAtLeast(0)

        return JumpTarget(
            imageNumberOneBased = clampedImage,
            imageIndexZeroBased = zeroBased,
            previewPageZeroBased = clampedPreviewPage,
            offsetInPreviewPage = offset
        )
    }
}
