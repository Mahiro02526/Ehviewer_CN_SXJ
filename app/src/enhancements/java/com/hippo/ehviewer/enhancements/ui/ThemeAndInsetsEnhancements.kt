package com.hippo.ehviewer.enhancements.ui

import android.app.Activity
import android.graphics.Color
import android.os.Build
import android.view.View
import android.view.WindowManager
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.color.DynamicColors
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.enhancements.EnhancementSettings
import com.hippo.ehviewer.ui.MainActivity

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

        // Android 15+ (targetSdk 35) enforces edge-to-edge globally. MainActivity's EhDrawerLayout
        // already uses fitsSystemWindows="true"; apply safe system-bar insets to other non-fullscreen
        // activities (Settings, Filter, MyTags, UConfig, etc.) so toolbars never overlap the status bar.
        if (Build.VERSION.SDK_INT >= 35 && activity !is MainActivity) {
            val contentRoot: View? = activity.findViewById(android.R.id.content)
            if (contentRoot != null) {
                ViewCompat.setOnApplyWindowInsetsListener(contentRoot) { v, windowInsets ->
                    val bars = windowInsets.getInsets(
                        WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
                    )
                    v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                    windowInsets
                }
                ViewCompat.requestApplyInsets(contentRoot)
            }
        }
    }
}
