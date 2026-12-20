package com.hippo.ehviewer.enhancements

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import androidx.preference.PreferenceManager

/**
 * Isolated preferences for fork enhancements so upstream Settings.java remains untouched.
 */
object EnhancementSettings {

    const val DUAL_PAGE_OFF = 0
    const val DUAL_PAGE_AUTO_LANDSCAPE = 1
    const val DUAL_PAGE_ALWAYS = 2

    private const val KEY_MODERN_READER = "enh_modern_webtoon_reader"
    private const val KEY_MAX_CONCURRENT_GIFS = "enh_max_concurrent_gifs"
    private const val KEY_DUAL_PAGE_MODE = "enh_dual_page_mode"
    private const val KEY_DUAL_PAGE_COVER_OFFSET = "enh_dual_page_cover_offset"
    const val KEY_DYNAMIC_COLOR = "enh_dynamic_color"

    private const val DEFAULT_MODERN_READER = true
    private const val DEFAULT_MAX_CONCURRENT_GIFS = 4
    private const val MIN_CONCURRENT_GIFS = 1
    private const val MAX_CONCURRENT_GIFS = 8
    private const val DEFAULT_DUAL_PAGE_MODE = DUAL_PAGE_OFF
    private const val DEFAULT_DUAL_PAGE_COVER_OFFSET = true
    private const val DEFAULT_DYNAMIC_COLOR = false

    private fun prefs(context: Context): SharedPreferences =
        PreferenceManager.getDefaultSharedPreferences(context.applicationContext)

    @JvmStatic
    fun isModernReaderEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_MODERN_READER, DEFAULT_MODERN_READER)

    @JvmStatic
    fun setModernReaderEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_MODERN_READER, enabled).apply()
    }

    @JvmStatic
    fun isModernWebtoonReaderEnabled(context: Context): Boolean =
        isModernReaderEnabled(context)

    @JvmStatic
    fun setModernWebtoonReaderEnabled(context: Context, enabled: Boolean) {
        setModernReaderEnabled(context, enabled)
    }

    @JvmStatic
    fun getMaxConcurrentGifAnimations(context: Context): Int =
        prefs(context)
            .getInt(KEY_MAX_CONCURRENT_GIFS, DEFAULT_MAX_CONCURRENT_GIFS)
            .coerceIn(MIN_CONCURRENT_GIFS, MAX_CONCURRENT_GIFS)

    @JvmStatic
    fun setMaxConcurrentGifAnimations(context: Context, count: Int) {
        prefs(context)
            .edit()
            .putInt(KEY_MAX_CONCURRENT_GIFS, count.coerceIn(MIN_CONCURRENT_GIFS, MAX_CONCURRENT_GIFS))
            .apply()
    }

    @JvmStatic
    fun getDualPageMode(context: Context): Int =
        prefs(context)
            .getInt(KEY_DUAL_PAGE_MODE, DEFAULT_DUAL_PAGE_MODE)
            .coerceIn(DUAL_PAGE_OFF, DUAL_PAGE_ALWAYS)

    @JvmStatic
    fun setDualPageMode(context: Context, mode: Int) {
        prefs(context)
            .edit()
            .putInt(KEY_DUAL_PAGE_MODE, mode.coerceIn(DUAL_PAGE_OFF, DUAL_PAGE_ALWAYS))
            .apply()
    }

    @JvmStatic
    fun isDualPageActiveForOrientation(context: Context): Boolean {
        return when (getDualPageMode(context)) {
            DUAL_PAGE_ALWAYS -> true
            DUAL_PAGE_AUTO_LANDSCAPE ->
                context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            else -> false
        }
    }

    @JvmStatic
    fun isDualPageCoverOffset(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DUAL_PAGE_COVER_OFFSET, DEFAULT_DUAL_PAGE_COVER_OFFSET)

    @JvmStatic
    fun setDualPageCoverOffset(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_DUAL_PAGE_COVER_OFFSET, enabled).apply()
    }

    @JvmStatic
    fun isDynamicColorEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DYNAMIC_COLOR, DEFAULT_DYNAMIC_COLOR)

    @JvmStatic
    fun setDynamicColorEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_DYNAMIC_COLOR, enabled).apply()
    }
}
