package com.hippo.ehviewer.enhancements.reader

import android.graphics.drawable.Animatable
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.view.View
import android.widget.ImageView
import kotlin.math.abs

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
}

/**
 * Android Drawable adapter wrapping [AnimatedImageDrawable] / [Animatable] bound to a host [View].
 *
 * Prevents two common Android 9–15 RecyclerView GIF freezing bugs:
 * 1. Starting an AnimatedImageDrawable before its ImageView is attached to the window
 *    (which can leave RenderThread without a live frame pump even though isRunning == true).
 * 2. Skipping restart after a cached ViewHolder detaches and re-attaches without rebinding.
 */
class DrawableAnimationHandle(
    private val animatable: Animatable,
    private val hostView: View? = null,
    private val drawable: Drawable? = animatable as? Drawable
) : AnimationHandle {

    private var runningWhileAttached: Boolean = false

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
            animatable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
        }

        if (!runningWhileAttached || !animatable.isRunning) {
            // Force a clean stop -> start cycle when re-entering the viewport so RenderThread
            // always resumes pumping frames even if isRunning was left stale after detach.
            if (animatable.isRunning) {
                animatable.stop()
            }
            animatable.start()
            runningWhileAttached = true
            view?.invalidate()
        }
    }

    override fun stop() {
        runningWhileAttached = false
        if (animatable.isRunning) {
            animatable.stop()
        }
        drawable?.setVisible(false, false)
    }

    override fun onDetachedFromWindow() {
        runningWhileAttached = false
        if (animatable.isRunning) {
            animatable.stop()
        }
        drawable?.setVisible(false, false)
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
 */
class ViewportAnimationScheduler<K>(
    maxConcurrent: Int = 4
) {
    var maxConcurrent: Int = maxConcurrent.coerceAtLeast(1)
        set(value) {
            field = value.coerceAtLeast(1)
            reconcile()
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
