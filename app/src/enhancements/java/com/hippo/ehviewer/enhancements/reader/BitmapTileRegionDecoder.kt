package com.hippo.ehviewer.enhancements.reader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Point
import android.graphics.Rect
import android.net.Uri
import com.davemorrissey.labs.subscaleview.decoder.ImageRegionDecoder
import kotlin.math.max

/**
 * In-memory ImageRegionDecoder for SubsamplingScaleImageView backed by a decoded Bitmap.
 *
 * Allows arbitrarily tall static webtoon strips (e.g. 1080 x 25000) to render safely as
 * small GPU tiles without hitting Canvas.getMaximumBitmapHeight() limits and without
 * requiring extra disk I/O or changes to SpiderQueen / GalleryProvider2.
 *
 * The source Bitmap's lifecycle remains owned by ImageWrapper and is NOT recycled here.
 */
class BitmapTileRegionDecoder(
    private val sourceBitmap: Bitmap
) : ImageRegionDecoder {

    private val lock = Any()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    @Volatile
    private var ready = false

    override fun init(context: Context, uri: Uri): Point {
        synchronized(lock) {
            if (sourceBitmap.isRecycled) {
                throw IllegalStateException("Source bitmap was already recycled")
            }
            ready = true
            return Point(sourceBitmap.width, sourceBitmap.height)
        }
    }

    override fun decodeRegion(sRect: Rect, sampleSize: Int): Bitmap {
        synchronized(lock) {
            if (!ready || sourceBitmap.isRecycled) {
                throw IllegalStateException("BitmapTileRegionDecoder is not ready or bitmap recycled")
            }
            val safeSample = max(1, sampleSize)
            val clamped = Rect(
                sRect.left.coerceIn(0, sourceBitmap.width),
                sRect.top.coerceIn(0, sourceBitmap.height),
                sRect.right.coerceIn(0, sourceBitmap.width),
                sRect.bottom.coerceIn(0, sourceBitmap.height)
            )
            val regionWidth = max(1, clamped.width())
            val regionHeight = max(1, clamped.height())
            val outWidth = max(1, regionWidth / safeSample)
            val outHeight = max(1, regionHeight / safeSample)

            val tile = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(tile)
            val dst = Rect(0, 0, outWidth, outHeight)
            canvas.drawBitmap(sourceBitmap, clamped, dst, paint)
            return tile
        }
    }

    override fun isReady(): Boolean = ready && !sourceBitmap.isRecycled

    override fun recycle() {
        synchronized(lock) {
            ready = false
        }
    }
}
