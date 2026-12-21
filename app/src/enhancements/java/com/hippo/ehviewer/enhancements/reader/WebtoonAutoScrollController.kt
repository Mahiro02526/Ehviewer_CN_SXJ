package com.hippo.ehviewer.enhancements.reader

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
import androidx.recyclerview.widget.RecyclerView
import com.hippo.ehviewer.enhancements.EnhancementSettings

/**
 * Vsync-aligned continuous smooth auto-scroll controller for the Vertical/Webtoon Modern Reader.
 *
 * - Uses [Choreographer] with fractional pixel accumulation so slow speeds remain silky on 60–120 Hz screens.
 * - Pauses instantaneously while the user holds/drags the screen or zooms in, then resumes smoothly.
 * - Stops cleanly upon reaching the end of the gallery or when the host pauses/destroys.
 */
class WebtoonAutoScrollController(
    private val context: Context,
    private val recyclerView: RecyclerView,
    private val isZoomedProvider: () -> Boolean,
    private val onStateChanged: (active: Boolean, playing: Boolean, speedLabel: String) -> Unit,
    private val onReachedEnd: () -> Unit
) {

    companion object {
        private const val BASE_DP_PER_SEC = 140f
        private const val MAX_FRAME_DELTA_NS = 50_000_000L // Cap frame dt at 50ms to prevent jumps after pauses
        private const val TOUCH_RESUME_DELAY_MS = 350L

        val SPEED_MULTIPLIERS = floatArrayOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 2.5f, 3.0f)
        val SPEED_LABELS = arrayOf("0.5×", "0.75×", "1.0×", "1.25×", "1.5×", "2.0×", "2.5×", "3.0×")

        fun speedLabelForIndex(index: Int): String =
            SPEED_LABELS[index.coerceIn(0, SPEED_LABELS.lastIndex)]

        fun dpPerSecForIndex(index: Int): Float =
            BASE_DP_PER_SEC * SPEED_MULTIPLIERS[index.coerceIn(0, SPEED_MULTIPLIERS.lastIndex)]

        /**
         * Pure frame-step pixel calculation for deterministic unit testing.
         */
        fun computeStepPixels(deltaNanos: Long, speedIndex: Int, density: Float): Float {
            if (deltaNanos <= 0L || density <= 0f) return 0f
            val clampedNs = deltaNanos.coerceAtMost(MAX_FRAME_DELTA_NS)
            val seconds = clampedNs / 1_000_000_000.0f
            return dpPerSecForIndex(speedIndex) * density * seconds
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val density = context.resources.displayMetrics.density

    private var speedIndex: Int = EnhancementSettings.getWebtoonAutoScrollSpeedIndex(context)
    private var active: Boolean = false
    private var userPaused: Boolean = false
    private var hostPaused: Boolean = false
    private var userTouchHeld: Boolean = false
    private var waitingResumeAfterTouch: Boolean = false
    private var frameScheduled: Boolean = false
    private var lastFrameNanos: Long = 0L
    private var pixelAccumulator: Float = 0f

    private val resumeAfterTouchRunnable = Runnable {
        waitingResumeAfterTouch = false
        maybeScheduleNextFrame()
    }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            frameScheduled = false
            if (!shouldScrollNow()) {
                lastFrameNanos = 0L
                return
            }

            if (!recyclerView.canScrollVertically(1)) {
                stop()
                onReachedEnd()
                return
            }

            if (lastFrameNanos != 0L) {
                val deltaNs = frameTimeNanos - lastFrameNanos
                pixelAccumulator += computeStepPixels(deltaNs, speedIndex, density)
                val wholePx = pixelAccumulator.toInt()
                if (wholePx > 0) {
                    pixelAccumulator -= wholePx
                    recyclerView.scrollBy(0, wholePx)
                }
            }
            lastFrameNanos = frameTimeNanos

            if (!recyclerView.canScrollVertically(1)) {
                stop()
                onReachedEnd()
                return
            }

            maybeScheduleNextFrame()
        }
    }

    fun isActive(): Boolean = active

    fun isPlaying(): Boolean = active && !userPaused

    fun currentSpeedLabel(): String = speedLabelForIndex(speedIndex)

    fun start() {
        active = true
        userPaused = false
        lastFrameNanos = 0L
        pixelAccumulator = 0f
        notifyState()
        maybeScheduleNextFrame()
    }

    fun stop() {
        val wasActive = active
        active = false
        userPaused = false
        waitingResumeAfterTouch = false
        handler.removeCallbacks(resumeAfterTouchRunnable)
        cancelFrame()
        if (wasActive) {
            notifyState()
        }
    }

    fun toggleStartStop(): Boolean {
        if (active) {
            stop()
        } else {
            start()
        }
        return active
    }

    fun togglePauseResume() {
        if (!active) {
            start()
            return
        }
        userPaused = !userPaused
        lastFrameNanos = 0L
        pixelAccumulator = 0f
        if (userPaused) {
            cancelFrame()
        } else {
            maybeScheduleNextFrame()
        }
        notifyState()
    }

    fun adjustSpeed(deltaStep: Int) {
        val next = (speedIndex + deltaStep).coerceIn(0, SPEED_MULTIPLIERS.lastIndex)
        if (next != speedIndex) {
            speedIndex = next
            EnhancementSettings.setWebtoonAutoScrollSpeedIndex(context, speedIndex)
            notifyState()
        }
    }

    fun onUserTouchActive(touching: Boolean) {
        if (!active) return
        userTouchHeld = touching
        if (touching) {
            waitingResumeAfterTouch = false
            handler.removeCallbacks(resumeAfterTouchRunnable)
            cancelFrame()
        } else {
            waitingResumeAfterTouch = true
            handler.removeCallbacks(resumeAfterTouchRunnable)
            handler.postDelayed(resumeAfterTouchRunnable, TOUCH_RESUME_DELAY_MS)
        }
    }

    fun onRecyclerScrollStateChanged(newState: Int) {
        if (!active) return
        if (newState == RecyclerView.SCROLL_STATE_IDLE && !userTouchHeld && !waitingResumeAfterTouch) {
            maybeScheduleNextFrame()
        } else if (newState == RecyclerView.SCROLL_STATE_DRAGGING || newState == RecyclerView.SCROLL_STATE_SETTLING) {
            cancelFrame()
        }
    }

    fun onHostPause() {
        hostPaused = true
        handler.removeCallbacks(resumeAfterTouchRunnable)
        cancelFrame()
    }

    fun onHostResume() {
        hostPaused = false
        if (active && !userPaused && !userTouchHeld) {
            maybeScheduleNextFrame()
        }
    }

    fun destroy() {
        active = false
        handler.removeCallbacksAndMessages(null)
        cancelFrame()
    }

    private fun shouldScrollNow(): Boolean {
        if (!active || userPaused || hostPaused || userTouchHeld || waitingResumeAfterTouch) {
            return false
        }
        if (isZoomedProvider()) {
            return false
        }
        if (recyclerView.scrollState != RecyclerView.SCROLL_STATE_IDLE) {
            return false
        }
        return true
    }

    private fun maybeScheduleNextFrame() {
        if (frameScheduled || !shouldScrollNow()) return
        frameScheduled = true
        lastFrameNanos = 0L
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun cancelFrame() {
        if (frameScheduled) {
            Choreographer.getInstance().removeFrameCallback(frameCallback)
            frameScheduled = false
        }
        lastFrameNanos = 0L
    }

    private fun notifyState() {
        onStateChanged(active, isPlaying(), currentSpeedLabel())
    }
}
