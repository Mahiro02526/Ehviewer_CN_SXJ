package com.hippo.ehviewer.enhancements.ui

import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback

/**
 * Bridges Android 13+ Predictive Back (OnBackInvokedCallback / OnBackPressedDispatcher)
 * cleanly to Activities that coordinate custom DrawerLayout / SceneFragment backstacks.
 */
object PredictiveBackBridge {

    @JvmStatic
    fun register(activity: ComponentActivity, onBack: () -> Unit): OnBackPressedCallback {
        val callback = object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                onBack()
            }
        }
        activity.onBackPressedDispatcher.addCallback(activity, callback)
        return callback
    }
}
