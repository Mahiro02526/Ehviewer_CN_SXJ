package com.hippo.ehviewer.enhancements

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager

/**
 * Isolated preferences for fork enhancements so upstream Settings.java remains untouched.
 */
object EnhancementSettings {

    private const val KEY_MODERN_WEBTOON_READER = "enh_modern_webtoon_reader"
    private const val KEY_MAX_CONCURRENT_GIFS = "enh_max_concurrent_gifs"

    private const val DEFAULT_MODERN_WEBTOON_READER = true
    private const val DEFAULT_MAX_CONCURRENT_GIFS = 4
    private const val MIN_CONCURRENT_GIFS = 1
    private const val MAX_CONCURRENT_GIFS = 8

    private fun prefs(context: Context): SharedPreferences =
        PreferenceManager.getDefaultSharedPreferences(context.applicationContext)

    @JvmStatic
    fun isModernWebtoonReaderEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_MODERN_WEBTOON_READER, DEFAULT_MODERN_WEBTOON_READER)

    @JvmStatic
    fun setModernWebtoonReaderEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_MODERN_WEBTOON_READER, enabled).apply()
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
}
