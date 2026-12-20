package com.hippo.ehviewer.enhancements.reader

import android.graphics.drawable.Animatable
import android.graphics.drawable.AnimatedImageDrawable
import kotlin.math.abs

/**
 * Pure, framework-independent handle representing a controllable animation.
 */
interface AnimationHandle {
    fun start()
    fun stop()
    val isRunning: Boolean
}

/**
 * Android Drawable adapter wrapping AnimatedImageDrawable / Animatable.
 */
class DrawableAnimationHandle(
    private val animatable: Animatable
) : AnimationHandle {

    override val isRunning: Boolean
        get() = animatable.isRunning

    override fun start() {
        if (animatable is AnimatedImageDrawable) {
            animatable.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
        }
        if (!animatable.isRunning) {
            animatable.start()
        }
    }

    override fun stop() {
        if (animatable.isRunning) {
            animatable.stop()
        }
    }
}

/**
 * Describes a currently visible animated item's vertical position relative to the viewport.
 */
data class VisibleAnimatedItem<K>(
    val key: K,
    val itemTop: Int,
    val itemBottom: Int
)

/**
 * Viewport-aware scheduler for concurrent GIF/WebP animations in vertical/webtoon scroll.
 *
 * Guarantees:
 * - Only animations overlapping the active viewport run.
 * - At most [maxConcurrent] animations run simultaneously, prioritizing those closest to
 *   the viewport vertical center.
 * - Off-screen or detached items are immediately stopped to save RenderThread & memory bandwidth.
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
