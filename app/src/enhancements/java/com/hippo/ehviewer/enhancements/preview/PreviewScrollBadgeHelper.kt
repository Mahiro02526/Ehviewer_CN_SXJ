package com.hippo.ehviewer.enhancements.preview

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.hippo.android.resource.AttrResources
import com.hippo.ehviewer.R

/**
 * Floating live image-index pill (`#147 / 320`) anchored inside GalleryPreviewsScene's
 * ContentLayout. Appears smoothly while scrolling and opens the direct jump dialog on tap.
 */
class PreviewScrollBadgeHelper(
    private val context: Context,
    private val parent: FrameLayout,
    private val onBadgeClick: () -> Unit
) {
    companion object {
        private const val AUTO_HIDE_DELAY_MS = 1400L
        private const val FADE_DURATION_MS = 180L
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val badgeView: TextView
    private var attached = false

    private val hideRunnable = Runnable {
        if (!attached) return@Runnable
        badgeView.animate()
            .alpha(0f)
            .setDuration(FADE_DURATION_MS)
            .withEndAction {
                if (attached) {
                    badgeView.visibility = View.GONE
                }
            }
            .start()
    }

    init {
        val density = context.resources.displayMetrics.density
        val padH = (14 * density).toInt()
        val padV = (7 * density).toInt()
        val marginBottom = (20 * density).toInt()
        val marginEnd = (16 * density).toInt()

        val accent = AttrResources.getAttrColor(context, R.attr.widgetColorThemeAccent)
        val bgColor = ColorUtils.setAlphaComponent(
            if (accent != 0) accent else Color.DKGRAY,
            232
        )
        val background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 20f * density
            setColor(bgColor)
        }

        badgeView = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(padH, padV, padH, padV)
            this.background = background
            elevation = 6f * density
            visibility = View.GONE
            alpha = 0f
            isClickable = true
            isFocusable = true
            setOnClickListener {
                mainHandler.removeCallbacks(hideRunnable)
                onBadgeClick()
            }
        }

        val lp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.END
        ).apply {
            rightMargin = marginEnd
            bottomMargin = marginBottom
        }
        parent.addView(badgeView, lp)
        attached = true
    }

    fun showRange(firstImageOneBased: Int, lastImageOneBased: Int, totalImages: Int) {
        if (!attached || totalImages <= 0 || firstImageOneBased <= 0) return
        val label = if (lastImageOneBased > firstImageOneBased) {
            "#$firstImageOneBased–$lastImageOneBased / $totalImages"
        } else {
            "#$firstImageOneBased / $totalImages"
        }
        badgeView.text = label

        mainHandler.removeCallbacks(hideRunnable)
        if (badgeView.visibility != View.VISIBLE || badgeView.alpha < 0.99f) {
            badgeView.visibility = View.VISIBLE
            badgeView.animate().cancel()
            badgeView.animate()
                .alpha(1f)
                .setDuration(FADE_DURATION_MS)
                .start()
        }
        mainHandler.postDelayed(hideRunnable, AUTO_HIDE_DELAY_MS)
    }

    fun destroy() {
        attached = false
        mainHandler.removeCallbacks(hideRunnable)
        badgeView.animate().cancel()
        badgeView.setOnClickListener(null)
        parent.removeView(badgeView)
    }
}
