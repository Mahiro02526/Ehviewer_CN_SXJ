package com.hippo.ehviewer.enhancements.reader

import android.content.Context
import android.graphics.Matrix
import android.os.Handler
import android.os.Looper
import com.hippo.lib.glview.anim.CanvasAnimation
import com.hippo.lib.glview.view.GLRoot
import com.hippo.lib.glview.view.GLView
import com.hippo.lib.glview.view.OrientationSource

/**
 * Lightweight GLRoot adapter that dispatches GalleryProvider's OnGLIdleListener notifications
 * onto Android's main Looper without initializing an EGL context.
 *
 * This lets the Modern Reader reuse EhGalleryProvider, DirGalleryProvider, and
 * ArchiveGalleryProvider with zero changes to upstream GalleryProvider code.
 */
class MainLooperGLRoot(
    private val context: Context,
    private val widthProvider: () -> Int,
    private val heightProvider: () -> Int
) : GLRoot {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val identityMatrix = Matrix()

    @Volatile
    private var destroyed = false

    fun destroy() {
        destroyed = true
        mainHandler.removeCallbacksAndMessages(null)
    }

    override fun addOnGLIdleListener(listener: GLRoot.OnGLIdleListener?) {
        if (listener == null || destroyed) {
            return
        }
        mainHandler.post {
            // Even if destroyed, run onGLIdle when not destroyed; if destroyed, GalleryProvider
            // already detached its listener or the adapter ignores post-destroy events.
            if (!destroyed) {
                listener.onGLIdle(null, false)
            }
        }
    }

    override fun registerLaunchedAnimation(animation: CanvasAnimation?) = Unit
    override fun requestRenderForced() = Unit
    override fun requestRender() = Unit
    override fun requestLayoutContentPane() = Unit
    override fun lockRenderThread() = Unit
    override fun unlockRenderThread() = Unit
    override fun setContentPane(content: GLView?) = Unit
    override fun setOrientationSource(source: OrientationSource?) = Unit
    override fun getDisplayRotation(): Int = 0
    override fun getCompensation(): Int = 0
    override fun getCompensationMatrix(): Matrix = identityMatrix
    override fun freeze() = Unit
    override fun unfreeze() = Unit
    override fun setLightsOutMode(enabled: Boolean) = Unit
    override fun getContext(): Context = context
    override fun getWidth(): Int = widthProvider()
    override fun getHeight(): Int = heightProvider()
}
