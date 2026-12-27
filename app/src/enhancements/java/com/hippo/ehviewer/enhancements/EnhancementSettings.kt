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

    const val TAP_ZONE_STANDARD = 0
    const val TAP_ZONE_SWIPE_ONLY = 1
    const val TAP_ZONE_ONE_HANDED = 2
    const val TAP_ZONE_REVERSED = 3

    private const val KEY_MODERN_READER = "enh_modern_webtoon_reader"
    private const val KEY_MAX_CONCURRENT_GIFS = "enh_max_concurrent_gifs"
    const val KEY_GIF_PLAYBACK_COUNT = "enh_gif_playback_count"
    private const val KEY_DUAL_PAGE_MODE = "enh_dual_page_mode"
    private const val KEY_DUAL_PAGE_COVER_OFFSET = "enh_dual_page_cover_offset"
    const val KEY_DYNAMIC_COLOR = "enh_dynamic_color"
    const val KEY_PREVIEW_COLUMNS = "enh_preview_columns"
    const val KEY_PREVIEW_SHARPEN = "enh_preview_sharpen"
    const val KEY_PREVIEW_LARGE_MODE = "enh_preview_large_mode"
    const val KEY_TAP_ZONE_MODE = "enh_tap_zone_mode"
    const val KEY_WEBTOON_AUTOSCROLL_SPEED = "enh_webtoon_autoscroll_speed"
    const val KEY_READER_PRELOAD_AHEAD = "enh_reader_preload_ahead"
    const val KEY_IMAGE_SAVE_LOCATION_URI = "enh_image_save_location_uri"
    const val KEY_IMAGE_SAVE_LOCATION_LABEL = "enh_image_save_location_label"
    const val KEY_NHENTAI_USER_AGENT = "enh_nhentai_user_agent"
    const val KEY_NHENTAI_PINNED_IMAGE_HOST = "enh_nhentai_pinned_image_host"
    const val KEY_NHENTAI_PINNED_THUMB_HOST = "enh_nhentai_pinned_thumb_host"
    const val KEY_NHENTAI_DNS_MODE = "enh_nhentai_dns_mode"

    const val NHENTAI_DNS_SYSTEM = 0
    const val NHENTAI_DNS_CLOUDFLARE_DOH = 1
    const val NHENTAI_DNS_GOOGLE_DOH = 2

    private const val DEFAULT_MODERN_READER = true
    private const val DEFAULT_MAX_CONCURRENT_GIFS = 4
    private const val MIN_CONCURRENT_GIFS = 1
    private const val MAX_CONCURRENT_GIFS = 8
    const val GIF_PLAYBACK_INFINITE = 0
    const val MAX_GIF_PLAYBACK_COUNT = 10
    private const val DEFAULT_GIF_PLAYBACK_COUNT = GIF_PLAYBACK_INFINITE
    private const val DEFAULT_DUAL_PAGE_MODE = DUAL_PAGE_OFF
    private const val DEFAULT_DUAL_PAGE_COVER_OFFSET = true
    private const val DEFAULT_DYNAMIC_COLOR = false
    const val PREVIEW_COLUMNS_AUTO = 0
    private const val MIN_PREVIEW_COLUMNS = 2
    private const val MAX_PREVIEW_COLUMNS = 5
    private const val DEFAULT_PREVIEW_SHARPEN = true
    private const val DEFAULT_PREVIEW_LARGE_MODE = false
    private const val DEFAULT_TAP_ZONE_MODE = TAP_ZONE_STANDARD
    const val DEFAULT_WEBTOON_AUTOSCROLL_SPEED_INDEX = 2 // 1.0x
    const val MIN_READER_PRELOAD_AHEAD = 1
    const val MAX_READER_PRELOAD_AHEAD = 12
    const val DEFAULT_READER_PRELOAD_AHEAD = 5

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

    /**
     * Manual GIF playback count: 0 = loop infinitely, 1..10 = play N times per viewport visit.
     * Stored as String so Settings ListPreference and in-reader SeekBar stay synced.
     */
    @JvmStatic
    fun getGifPlaybackCount(context: Context): Int {
        val raw = try {
            prefs(context).getString(KEY_GIF_PLAYBACK_COUNT, DEFAULT_GIF_PLAYBACK_COUNT.toString())
        } catch (_: ClassCastException) {
            prefs(context).getInt(KEY_GIF_PLAYBACK_COUNT, DEFAULT_GIF_PLAYBACK_COUNT).toString()
        }
        return (raw?.toIntOrNull() ?: DEFAULT_GIF_PLAYBACK_COUNT)
            .coerceIn(GIF_PLAYBACK_INFINITE, MAX_GIF_PLAYBACK_COUNT)
    }

    @JvmStatic
    fun setGifPlaybackCount(context: Context, count: Int) {
        val sanitized = count.coerceIn(GIF_PLAYBACK_INFINITE, MAX_GIF_PLAYBACK_COUNT)
        prefs(context).edit().putString(KEY_GIF_PLAYBACK_COUNT, sanitized.toString()).apply()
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

    /**
     * Returns 0 for Auto, or fixed column count in 2..5.
     * Stored as String so PreferenceScreen ListPreference and in-scene dialogs stay in sync.
     */
    @JvmStatic
    fun getPreviewColumnCount(context: Context): Int {
        val raw = try {
            prefs(context).getString(KEY_PREVIEW_COLUMNS, "0")
        } catch (_: ClassCastException) {
            prefs(context).getInt(KEY_PREVIEW_COLUMNS, PREVIEW_COLUMNS_AUTO).toString()
        }
        val parsed = raw?.toIntOrNull() ?: PREVIEW_COLUMNS_AUTO
        return if (parsed in MIN_PREVIEW_COLUMNS..MAX_PREVIEW_COLUMNS) parsed else PREVIEW_COLUMNS_AUTO
    }

    @JvmStatic
    fun setPreviewColumnCount(context: Context, columns: Int) {
        val sanitized = if (columns in MIN_PREVIEW_COLUMNS..MAX_PREVIEW_COLUMNS) {
            columns
        } else {
            PREVIEW_COLUMNS_AUTO
        }
        prefs(context).edit().putString(KEY_PREVIEW_COLUMNS, sanitized.toString()).apply()
    }

    @JvmStatic
    fun isPreviewSharpenEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PREVIEW_SHARPEN, DEFAULT_PREVIEW_SHARPEN)

    @JvmStatic
    fun setPreviewSharpenEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_PREVIEW_SHARPEN, enabled).apply()
    }

    @JvmStatic
    fun isPreviewLargeModePreferred(context: Context): Boolean =
        prefs(context).getBoolean(KEY_PREVIEW_LARGE_MODE, DEFAULT_PREVIEW_LARGE_MODE)

    @JvmStatic
    fun setPreviewLargeModePreferred(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_PREVIEW_LARGE_MODE, enabled).apply()
    }

    /**
     * Stored as String so PreferenceScreen ListPreference and in-reader Spinner stay in sync.
     */
    @JvmStatic
    fun getTapZoneMode(context: Context): Int {
        val raw = try {
            prefs(context).getString(KEY_TAP_ZONE_MODE, DEFAULT_TAP_ZONE_MODE.toString())
        } catch (_: ClassCastException) {
            prefs(context).getInt(KEY_TAP_ZONE_MODE, DEFAULT_TAP_ZONE_MODE).toString()
        }
        return (raw?.toIntOrNull() ?: DEFAULT_TAP_ZONE_MODE)
            .coerceIn(TAP_ZONE_STANDARD, TAP_ZONE_REVERSED)
    }

    @JvmStatic
    fun setTapZoneMode(context: Context, mode: Int) {
        val sanitized = mode.coerceIn(TAP_ZONE_STANDARD, TAP_ZONE_REVERSED)
        prefs(context).edit().putString(KEY_TAP_ZONE_MODE, sanitized.toString()).apply()
    }

    @JvmStatic
    fun getWebtoonAutoScrollSpeedIndex(context: Context): Int =
        prefs(context)
            .getInt(KEY_WEBTOON_AUTOSCROLL_SPEED, DEFAULT_WEBTOON_AUTOSCROLL_SPEED_INDEX)
            .coerceIn(0, 7)

    @JvmStatic
    fun setWebtoonAutoScrollSpeedIndex(context: Context, index: Int) {
        prefs(context).edit().putInt(KEY_WEBTOON_AUTOSCROLL_SPEED, index.coerceIn(0, 7)).apply()
    }

    /**
     * Number of pages to preload ahead in the reader (1..12, default 5).
     * Stored as String so PreferenceScreen ListPreference and in-reader SeekBar stay synced.
     */
    @JvmStatic
    fun getReaderPreloadAhead(context: Context): Int {
        val raw = try {
            prefs(context).getString(KEY_READER_PRELOAD_AHEAD, null)
        } catch (_: ClassCastException) {
            prefs(context).getInt(KEY_READER_PRELOAD_AHEAD, DEFAULT_READER_PRELOAD_AHEAD).toString()
        }
        val fallback = try {
            com.hippo.ehviewer.Settings.getPreloadImage()
        } catch (_: Throwable) {
            DEFAULT_READER_PRELOAD_AHEAD
        }
        val parsed = raw?.toIntOrNull() ?: fallback
        return parsed.coerceIn(MIN_READER_PRELOAD_AHEAD, MAX_READER_PRELOAD_AHEAD)
    }

    @JvmStatic
    fun setReaderPreloadAhead(context: Context, pages: Int) {
        val sanitized = pages.coerceIn(MIN_READER_PRELOAD_AHEAD, MAX_READER_PRELOAD_AHEAD)
        prefs(context).edit().putString(KEY_READER_PRELOAD_AHEAD, sanitized.toString()).apply()
        try {
            com.hippo.ehviewer.Settings.putPreloadImage(sanitized)
        } catch (_: Throwable) {
            // Safe in pure unit tests where Settings singleton may not be initialized
        }
    }

    /**
     * Custom SAF tree URI (or file URI) for saving individual images from the reader.
     * Null/blank means default public Gallery (`Pictures/KomaFlow/` via MediaStore).
     */
    @JvmStatic
    fun getImageSaveLocationUri(context: Context): String? =
        prefs(context).getString(KEY_IMAGE_SAVE_LOCATION_URI, null)?.takeIf { it.isNotBlank() }

    @JvmStatic
    fun getImageSaveLocationLabel(context: Context): String? =
        prefs(context).getString(KEY_IMAGE_SAVE_LOCATION_LABEL, null)?.takeIf { it.isNotBlank() }

    @JvmStatic
    fun setImageSaveLocation(context: Context, uriString: String?, displayLabel: String?) {
        val editor = prefs(context).edit()
        if (uriString.isNullOrBlank()) {
            editor.remove(KEY_IMAGE_SAVE_LOCATION_URI)
            editor.remove(KEY_IMAGE_SAVE_LOCATION_LABEL)
        } else {
            editor.putString(KEY_IMAGE_SAVE_LOCATION_URI, uriString.trim())
            if (displayLabel.isNullOrBlank()) {
                editor.remove(KEY_IMAGE_SAVE_LOCATION_LABEL)
            } else {
                editor.putString(KEY_IMAGE_SAVE_LOCATION_LABEL, displayLabel.trim())
            }
        }
        editor.apply()
    }

    @JvmStatic
    fun clearImageSaveLocation(context: Context) {
        setImageSaveLocation(context, null, null)
    }

    /**
     * Persisted WebView User-Agent used for nhentai.net so OkHttp matches Cloudflare session cookies.
     */
    @JvmStatic
    fun getNhentaiUserAgent(context: Context): String? =
        prefs(context).getString(KEY_NHENTAI_USER_AGENT, null)?.takeIf { it.isNotBlank() }

    @JvmStatic
    fun setNhentaiUserAgent(context: Context, userAgent: String?) {
        val editor = prefs(context).edit()
        if (userAgent.isNullOrBlank()) {
            editor.remove(KEY_NHENTAI_USER_AGENT)
        } else {
            editor.putString(KEY_NHENTAI_USER_AGENT, userAgent.trim())
        }
        editor.apply()
    }

    @JvmStatic
    fun getNhentaiPinnedImageHost(context: Context): String? =
        prefs(context).getString(KEY_NHENTAI_PINNED_IMAGE_HOST, null)?.takeIf { it.isNotBlank() }

    @JvmStatic
    fun setNhentaiPinnedImageHost(context: Context, host: String?) {
        val editor = prefs(context).edit()
        if (host.isNullOrBlank()) editor.remove(KEY_NHENTAI_PINNED_IMAGE_HOST)
        else editor.putString(KEY_NHENTAI_PINNED_IMAGE_HOST, host.trim())
        editor.apply()
    }

    @JvmStatic
    fun getNhentaiPinnedThumbHost(context: Context): String? =
        prefs(context).getString(KEY_NHENTAI_PINNED_THUMB_HOST, null)?.takeIf { it.isNotBlank() }

    @JvmStatic
    fun setNhentaiPinnedThumbHost(context: Context, host: String?) {
        val editor = prefs(context).edit()
        if (host.isNullOrBlank()) editor.remove(KEY_NHENTAI_PINNED_THUMB_HOST)
        else editor.putString(KEY_NHENTAI_PINNED_THUMB_HOST, host.trim())
        editor.apply()
    }

    @JvmStatic
    fun getNhentaiDnsMode(context: Context): Int =
        prefs(context).getInt(KEY_NHENTAI_DNS_MODE, NHENTAI_DNS_CLOUDFLARE_DOH)
            .coerceIn(NHENTAI_DNS_SYSTEM, NHENTAI_DNS_GOOGLE_DOH)

    @JvmStatic
    fun setNhentaiDnsMode(context: Context, mode: Int) {
        prefs(context).edit()
            .putInt(KEY_NHENTAI_DNS_MODE, mode.coerceIn(NHENTAI_DNS_SYSTEM, NHENTAI_DNS_GOOGLE_DOH))
            .apply()
    }
}
