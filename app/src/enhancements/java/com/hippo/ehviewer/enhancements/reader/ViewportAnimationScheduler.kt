package com.hippo.ehviewer.enhancements.reader

import android.graphics.drawable.Animatable
import android.graphics.drawable.Animatable2
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.ImageView
import kotlin.math.abs

/**
 * Pure mapping between user-facing total GIF play counts and Android's
 * [AnimatedImageDrawable.setRepeatCount] convention.
 *
 * Android counts *repeats* after the first play:
 * - `repeatCount = REPEAT_INFINITE (-1)` -> loop forever
 * - `repeatCount = 0` -> play 1 time
 * - `repeatCount = N - 1` -> play N times total
 */
object GifRepeatPolicy {
    const val PLAY_INFINITE = 0
    const val ANDROID_REPEAT_INFINITE = -1

    @JvmStatic
    fun toAndroidRepeatCount(playCount: Int): Int {
        return if (playCount <= PLAY_INFINITE) {
            ANDROID_REPEAT_INFINITE
        } else {
            (playCount - 1).coerceAtLeast(0)
        }
    }
}

/**
 * Pure, framework-independent handle representing a controllable animation.
 */
interface AnimationHandle {
    fun start()
    fun stop()
    val isRunning: Boolean
    fun onDetachedFromWindow() {
        stop()
    }
    fun onPlaybackCountChanged(playCount: Int) {}
    fun replay() {
        stop()
        start()
    }
}

/**
 * Android Drawable adapter wrapping [AnimatedImageDrawable] / [Animatable] bound to a host [View].
 *
 * Prevents two common Android 9–15 RecyclerView GIF freezing bugs while also supporting
 * user-configurable finite playback counts:
 * 1. Starting an AnimatedImageDrawable before its ImageView is attached to the window
 *    (which can leave RenderThread without a live frame pump even though isRunning == true).
 * 2. Skipping restart after a cached ViewHolder detaches and re-attaches without rebinding.
 * 3. Respecting finite playback counts: once a GIF completes its N plays inside the current
 *    viewport visit, tiny scroll updates will NOT restart it until it leaves & re-enters the
 *    viewport, the user changes playback count, or the user explicitly triggers Replay.
 */
class DrawableAnimationHandle(
    private val animatable: Animatable,
    private val hostView: View? = null,
    private val drawable: Drawable? = animatable as? Drawable,
    private val playCountProvider: () -> Int = { GifRepeatPolicy.PLAY_INFINITE }
) : AnimationHandle {

    private var runningWhileAttached: Boolean = false
    private var completedInCurrentVisit: Boolean = false
    private var stoppingProgrammatically: Boolean = false
    private var callbackRegistered: Boolean = false
    private var appliedPlayCount: Int = Int.MIN_VALUE

    private val completionCallback = object : Animatable2.AnimationCallback() {
        override fun onAnimationEnd(drawable: Drawable?) {
            if (stoppingProgrammatically) {
                return
            }
            runningWhileAttached = false
            if (playCountProvider() > GifRepeatPolicy.PLAY_INFINITE) {
                completedInCurrentVisit = true
            }
        }
    }

    override val isRunning: Boolean
        get() {
            val attached = hostView?.isAttachedToWindow ?: true
            return runningWhileAttached && attached && animatable.isRunning
        }

    override fun start() {
        val view = hostView
        if (view != null && !view.isAttachedToWindow) {
            // Defer until onChildViewAttachedToWindow triggers a viewport refresh.
            runningWhileAttached = false
            return
        }

        val desiredPlayCount = playCountProvider()
        val playCountChanged = appliedPlayCount != desiredPlayCount

        // Guard against RenderThread -> MainLooper race: if a finite-play GIF was started in this
        // viewport visit and isRunning already flipped to false before onAnimationEnd arrived,
        // treat it as completed rather than restarting it!
        if (!playCountChanged && desiredPlayCount > GifRepeatPolicy.PLAY_INFINITE) {
            if (completedInCurrentVisit) {
                return
            }
            if (runningWhileAttached && !animatable.isRunning) {
                completedInCurrentVisit = true
                runningWhileAttached = false
                return
            }
        }

        // Fast-path: already running on the attached view with the exact desired playback count.
        if (!playCountChanged && runningWhileAttached && animatable.isRunning) {
            return
        }

        val targetDrawable = drawable
        if (view is ImageView && targetDrawable != null) {
            if (view.drawable !== targetDrawable) {
                view.setImageDrawable(targetDrawable)
            }
            if (targetDrawable.callback !== view) {
                targetDrawable.callback = view
            }
        }
        targetDrawable?.setVisible(true, false)

        if (animatable is AnimatedImageDrawable) {
            if (!callbackRegistered) {
                animatable.registerAnimationCallback(completionCallback)
                callbackRegistered = true
            }
            val androidRepeat = GifRepeatPolicy.toAndroidRepeatCount(desiredPlayCount)
            if (animatable.repeatCount != androidRepeat) {
                animatable.repeatCount = androidRepeat
            }
        }
        appliedPlayCount = desiredPlayCount

        // Force a clean stop -> start cycle when entering the viewport or changing play count
        // so RenderThread always resumes pumping frames from frame 0.
        if (animatable.isRunning) {
            stopAnimatableProgrammatically()
        }
        completedInCurrentVisit = false
        animatable.start()
        runningWhileAttached = true
        view?.invalidate()
    }

    override fun stop() {
        runningWhileAttached = false
        completedInCurrentVisit = false
        if (animatable.isRunning) {
            stopAnimatableProgrammatically()
        }
        drawable?.setVisible(false, false)
    }

    override fun onDetachedFromWindow() {
        runningWhileAttached = false
        completedInCurrentVisit = false
        if (animatable.isRunning) {
            stopAnimatableProgrammatically()
        }
        drawable?.setVisible(false, false)
    }

    override fun onPlaybackCountChanged(playCount: Int) {
        completedInCurrentVisit = false
        appliedPlayCount = Int.MIN_VALUE
        if (animatable is AnimatedImageDrawable) {
            animatable.repeatCount = GifRepeatPolicy.toAndroidRepeatCount(playCount)
        }
        if (runningWhileAttached && animatable.isRunning) {
            stopAnimatableProgrammatically()
            runningWhileAttached = false
        }
    }

    override fun replay() {
        completedInCurrentVisit = false
        appliedPlayCount = Int.MIN_VALUE
        if (animatable.isRunning) {
            stopAnimatableProgrammatically()
        }
        runningWhileAttached = false
        start()
    }

    private fun stopAnimatableProgrammatically() {
        stoppingProgrammatically = true
        try {
            animatable.stop()
        } finally {
            stoppingProgrammatically = false
        }
    }
}

/**
 * Describes a currently visible animated item's position along the scroll axis relative to the viewport.
 */
data class VisibleAnimatedItem<K>(
    val key: K,
    val itemTop: Int,
    val itemBottom: Int
)

/**
 * Viewport-aware scheduler for concurrent GIF/WebP animations in vertical/webtoon & paged readers.
 *
 * Guarantees:
 * - Only animations overlapping the active viewport run.
 * - At most [maxConcurrent] animations run simultaneously, prioritizing those closest to
 *   the viewport center.
 * - Off-screen or detached items are immediately frozen to save RenderThread & memory bandwidth.
 * - Re-attached cached items cleanly re-register and resume the moment they scroll back into view.
 * - Host lifecycle pause/resume halts and cleanly restores active animations.
 * - Supports configurable finite playback counts (`0` = infinite, `1..N` = play N times per visit)
 *   plus on-demand [replayKey].
 */
class ViewportAnimationScheduler<K>(
    maxConcurrent: Int = 4,
    playbackCount: Int = GifRepeatPolicy.PLAY_INFINITE
) {
    var maxConcurrent: Int = maxConcurrent.coerceAtLeast(1)
        set(value) {
            field = value.coerceAtLeast(1)
            reconcile()
        }

    var playbackCount: Int = playbackCount.coerceAtLeast(GifRepeatPolicy.PLAY_INFINITE)
        set(value) {
            val sanitized = value.coerceAtLeast(GifRepeatPolicy.PLAY_INFINITE)
            if (field != sanitized) {
                field = sanitized
                for (handle in registered.values) {
                    handle.onPlaybackCountChanged(sanitized)
                }
                reconcile()
            }
        }

    private val registered = LinkedHashMap<K, AnimationHandle>()
    private var lastViewportTop: Int = 0
    private var lastViewportBottom: Int = 0
    private var lastVisibleItems: List<VisibleAnimatedItem<K>> = emptyList()
    private var hostPaused: Boolean = false

    fun register(key: K, handle: AnimationHandle) {
        val existing = registered.put(key, handle)
        if (existing != null && existing !== handle) {
            existing.stop()
        }
        reconcile()
    }

    /**
     * Freezes a key immediately when its ViewHolder detaches from the window, without losing
     * track of the bound handle in case RecyclerView re-attaches it from mCachedViews.
     */
    fun onViewDetached(key: K, handle: AnimationHandle? = null) {
        val existing = registered[key] ?: return
        if (handle == null || existing === handle) {
            existing.onDetachedFromWindow()
        }
    }

    fun unregister(key: K, handle: AnimationHandle? = null) {
        val existing = registered[key] ?: return
        if (handle == null || existing === handle) {
            registered.remove(key)
            existing.stop()
            reconcile()
        }
    }

    fun hasRegisteredAnimation(key: K): Boolean = key in registered

    /**
     * Explicitly replays a registered animation from frame 0 (useful when finite playback count
     * has finished and the user wants to watch it again).
     */
    fun replayKey(key: K): Boolean {
        val handle = registered[key] ?: return false
        if (hostPaused) return false
        handle.replay()
        reconcile()
        return true
    }

    fun updateViewport(
        viewportTop: Int,
        viewportBottom: Int,
        visibleItems: List<VisibleAnimatedItem<K>>
    ) {
        lastViewportTop = viewportTop
        lastViewportBottom = viewportBottom
        lastVisibleItems = visibleItems
        reconcile()
    }

    fun onHostPause() {
        hostPaused = true
        for (handle in registered.values) {
            handle.stop()
        }
    }

    fun onHostResume() {
        hostPaused = false
        reconcile()
    }

    fun clear() {
        for (handle in registered.values) {
            handle.stop()
        }
        registered.clear()
        lastVisibleItems = emptyList()
    }

    fun activeKeys(): Set<K> =
        registered.filterValues { it.isRunning }.keys

    private fun reconcile() {
        if (hostPaused) {
            for (handle in registered.values) {
                handle.stop()
            }
            return
        }

        val viewportCenter = (lastViewportTop + lastViewportBottom) / 2.0
        val desiredKeys = lastVisibleItems
            .asSequence()
            .filter { item ->
                item.key in registered &&
                    item.itemBottom > lastViewportTop &&
                    item.itemTop < lastViewportBottom
            }
            .sortedBy { item ->
                val itemCenter = (item.itemTop + item.itemBottom) / 2.0
                abs(itemCenter - viewportCenter)
            }
            .take(maxConcurrent)
            .map { it.key }
            .toSet()

        // Stop non-selected animations first to free RenderThread budget before starting new ones.
        for ((key, handle) in registered) {
            if (key !in desiredKeys) {
                handle.stop()
            }
        }
        for (key in desiredKeys) {
            registered[key]?.start()
        }
    }
}
