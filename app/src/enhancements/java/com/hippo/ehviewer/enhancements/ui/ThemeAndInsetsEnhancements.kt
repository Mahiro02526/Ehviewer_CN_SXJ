package com.hippo.ehviewer.enhancements.ui

import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.view.WindowManager
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.color.DynamicColors
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.enhancements.EnhancementSettings

/**
 * Centralized Material You Dynamic Color (Android 12+), true OLED pure-black enforcement,
 * and modern edge-to-edge / system-bar luminance controller.
 */
object ThemeAndInsetsEnhancements {

    @JvmStatic
    fun isDynamicColorSupported(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && DynamicColors.isDynamicColorAvailable()

    /**
     * Call immediately after Activity.setTheme(...) and before super.onCreate(...).
     */
    @JvmStatic
    fun applyDynamicColorIfEnabled(activity: Activity) {
        if (isDynamicColorSupported() && EnhancementSettings.isDynamicColorEnabled(activity)) {
            DynamicColors.applyToActivityIfAvailable(activity)
        }
    }

    /**
     * Call in Activity.onCreate after setContentView (or window init) to enforce clean
     * system-bar contrast, modern gesture-nav translucency, and true OLED pure black.
     */
    @JvmStatic
    fun applySystemBarsPolish(
        activity: Activity,
        theme: Int,
        isFullscreenGallery: Boolean
    ) {
        val window = activity.window ?: return
        val decorView = window.decorView
        val insetsController = WindowCompat.getInsetsController(window, decorView)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = false
        }

        if (isFullscreenGallery) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            insetsController.isAppearanceLightStatusBars = false
            insetsController.isAppearanceLightNavigationBars = false
            if (theme == Settings.THEME_BLACK) {
                decorView.setBackgroundColor(Color.BLACK)
            }
            return
        }

        when (theme) {
            Settings.THEME_BLACK -> {
                decorView.setBackgroundColor(Color.BLACK)
                window.statusBarColor = Color.BLACK
                window.navigationBarColor = Color.BLACK
                insetsController.isAppearanceLightStatusBars = false
                insetsController.isAppearanceLightNavigationBars = false
            }
            Settings.THEME_DARK -> {
                insetsController.isAppearanceLightStatusBars = false
                insetsController.isAppearanceLightNavigationBars = false
            }
            else -> {
                // Light theme: ensure dark icons on light navigation bar
                insetsController.isAppearanceLightNavigationBars = true
            }
        }
    }
}
