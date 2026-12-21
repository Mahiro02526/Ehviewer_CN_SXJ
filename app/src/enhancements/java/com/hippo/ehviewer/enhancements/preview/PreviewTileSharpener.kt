package com.hippo.ehviewer.enhancements.preview

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import com.hippo.ehviewer.enhancements.EnhancementSettings

/**
 * Fast, halo-free 3x3 unsharp-mask clarity filter for small preview thumbnails (e.g. 100x144 or 200x300).
 *
 * Noticeably sharpens manga linework and preview text when displayed in larger 2-column grids
 * with zero extra network requests (~1 ms for a 200x300 tile).
 */
object PreviewTileSharpener {

    private const val MAX_SHARPEN_PIXELS = 360_000
    private const val DEFAULT_AMOUNT = 0.45f

    @JvmStatic
    fun sharpenBitmapIfEnabled(context: Context?, source: Bitmap): Bitmap {
        if (context == null || !EnhancementSettings.isPreviewSharpenEnabled(context)) {
            return source
        }
        val w = source.width
        val h = source.height
        if (source.isRecycled || w < 3 || h < 3 || w.toLong() * h.toLong() > MAX_SHARPEN_PIXELS) {
            return source
        }
        return try {
            val readable = if (source.config == Bitmap.Config.HARDWARE) {
                source.copy(Bitmap.Config.ARGB_8888, false) ?: return source
            } else {
                source
            }
            val pixels = IntArray(w * h)
            readable.getPixels(pixels, 0, w, 0, 0, w, h)
            if (readable !== source) {
                readable.recycle()
            }
            val sharpened = sharpenArgbPixels(pixels, w, h, DEFAULT_AMOUNT)
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            out.setPixels(sharpened, 0, w, 0, 0, w, h)
            out
        } catch (_: Throwable) {
            source
        }
    }

    @JvmStatic
    fun wrapCrispTileDrawable(context: Context?, tile: Bitmap): BitmapDrawable {
        val finalBitmap = sharpenBitmapIfEnabled(context, tile)
        if (finalBitmap !== tile && !tile.isRecycled) {
            tile.recycle()
        }
        val drawable = BitmapDrawable(context?.resources, finalBitmap)
        drawable.isFilterBitmap = true
        return drawable
    }

    @JvmStatic
    fun maybeSharpenPreviewDrawable(context: Context?, drawable: Drawable): Drawable {
        if (context == null || !EnhancementSettings.isPreviewSharpenEnabled(context)) {
            return drawable
        }
        val bmpDrawable = drawable as? BitmapDrawable ?: return drawable
        val src = bmpDrawable.bitmap ?: return drawable
        val w = src.width
        val h = src.height
        if (src.isRecycled || w < 3 || h < 3 || w.toLong() * h.toLong() > MAX_SHARPEN_PIXELS) {
            return drawable
        }
        val sharpened = sharpenBitmapIfEnabled(context, src)
        if (sharpened === src) return drawable
        return BitmapDrawable(context.resources, sharpened).apply {
            isFilterBitmap = true
        }
    }

    /**
     * Pure JVM-testable 4-neighbor unsharp mask:
     * out = clamp(center + amount * (center - avg(up, down, left, right)))
     */
    @JvmStatic
    fun sharpenArgbPixels(
        src: IntArray,
        width: Int,
        height: Int,
        amount: Float = DEFAULT_AMOUNT
    ): IntArray {
        if (width < 3 || height < 3 || src.size < width * height || amount <= 0f) {
            return src.copyOf()
        }
        val dst = src.copyOf()
        val fixedScale = (amount * 256f).toInt()

        for (y in 1 until height - 1) {
            val rowOffset = y * width
            for (x in 1 until width - 1) {
                val idx = rowOffset + x
                val c = src[idx]
                val u = src[idx - width]
                val d = src[idx + width]
                val l = src[idx - 1]
                val r = src[idx + 1]

                val a = (c ushr 24) and 0xFF
                val cr = (c ushr 16) and 0xFF
                val cg = (c ushr 8) and 0xFF
                val cb = c and 0xFF

                val avgR = (((u ushr 16) and 0xFF) + ((d ushr 16) and 0xFF) + ((l ushr 16) and 0xFF) + ((r ushr 16) and 0xFF)) shr 2
                val avgG = (((u ushr 8) and 0xFF) + ((d ushr 8) and 0xFF) + ((l ushr 8) and 0xFF) + ((r ushr 8) and 0xFF)) shr 2
                val avgB = ((u and 0xFF) + (d and 0xFF) + (l and 0xFF) + (r and 0xFF)) shr 2

                val nr = (cr + (((cr - avgR) * fixedScale) shr 8)).coerceIn(0, 255)
                val ng = (cg + (((cg - avgG) * fixedScale) shr 8)).coerceIn(0, 255)
                val nb = (cb + (((cb - avgB) * fixedScale) shr 8)).coerceIn(0, 255)

                dst[idx] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
            }
        }
        return dst
    }
}
