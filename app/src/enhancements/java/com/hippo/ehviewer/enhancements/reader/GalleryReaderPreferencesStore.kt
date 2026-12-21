package com.hippo.ehviewer.enhancements.reader

import android.content.Context
import android.content.SharedPreferences
import com.hippo.lib.glgallery.GalleryView

/**
 * Isolated persistent store for per-gallery reading mode overrides and in-reader page bookmarks.
 *
 * Uses a dedicated SharedPreferences file ("enh_gallery_reader_prefs") with bounded LRU caps
 * and lightweight string encoding (no external JSON dependency required for unit tests).
 */
object GalleryReaderPreferencesStore {

    private const val PREF_FILE = "enh_gallery_reader_prefs"
    private const val KEY_GALLERY_DIRECTIONS = "gallery_directions_v1"
    private const val KEY_GALLERY_BOOKMARKS = "gallery_bookmarks_v1"

    private const val MAX_GALLERIES = 500
    private const val MAX_BOOKMARKS_PER_GALLERY = 200

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREF_FILE, Context.MODE_PRIVATE)

    // --- Per-Gallery Reading Direction Override ---

    @JvmStatic
    fun getEffectiveReadingDirection(context: Context, gid: Long, globalDefault: Int): Int {
        if (gid <= 0L) return globalDefault
        val map = parseDirectionMap(prefs(context).getString(KEY_GALLERY_DIRECTIONS, null))
        val override = map[gid] ?: return globalDefault
        return GalleryView.sanitizeLayoutMode(override)
    }

    @JvmStatic
    fun hasGalleryReadingDirectionOverride(context: Context, gid: Long): Boolean {
        if (gid <= 0L) return false
        val map = parseDirectionMap(prefs(context).getString(KEY_GALLERY_DIRECTIONS, null))
        return map.containsKey(gid)
    }

    @JvmStatic
    fun setGalleryReadingDirectionOverride(context: Context, gid: Long, layoutMode: Int) {
        if (gid <= 0L) return
        val sanitized = GalleryView.sanitizeLayoutMode(layoutMode)
        val map = parseDirectionMap(prefs(context).getString(KEY_GALLERY_DIRECTIONS, null))
        map.remove(gid)
        map[gid] = sanitized
        trimLru(map, MAX_GALLERIES)
        prefs(context).edit().putString(KEY_GALLERY_DIRECTIONS, serializeDirectionMap(map)).apply()
    }

    @JvmStatic
    fun clearGalleryReadingDirectionOverride(context: Context, gid: Long) {
        if (gid <= 0L) return
        val map = parseDirectionMap(prefs(context).getString(KEY_GALLERY_DIRECTIONS, null))
        if (map.remove(gid) != null) {
            prefs(context).edit().putString(KEY_GALLERY_DIRECTIONS, serializeDirectionMap(map)).apply()
        }
    }

    // --- Per-Gallery Page Bookmarks (0-based indices) ---

    @JvmStatic
    fun getBookmarks(context: Context, gid: Long): List<Int> {
        if (gid <= 0L) return emptyList()
        val map = parseBookmarkMap(prefs(context).getString(KEY_GALLERY_BOOKMARKS, null))
        return map[gid]?.toList() ?: emptyList()
    }

    @JvmStatic
    fun isBookmarked(context: Context, gid: Long, pageIndexZeroBased: Int): Boolean {
        if (gid <= 0L || pageIndexZeroBased < 0) return false
        return getBookmarks(context, gid).contains(pageIndexZeroBased)
    }

    /**
     * Toggles a bookmark for [pageIndexZeroBased]. Returns true if now bookmarked, false if removed.
     */
    @JvmStatic
    fun toggleBookmark(context: Context, gid: Long, pageIndexZeroBased: Int): Boolean {
        if (gid <= 0L || pageIndexZeroBased < 0) return false
        val map = parseBookmarkMap(prefs(context).getString(KEY_GALLERY_BOOKMARKS, null))
        val existing = map.remove(gid) ?: emptyList()
        val (updated, added) = toggleBookmarkInList(existing, pageIndexZeroBased, MAX_BOOKMARKS_PER_GALLERY)
        if (updated.isNotEmpty()) {
            map[gid] = updated
            trimLru(map, MAX_GALLERIES)
        }
        prefs(context).edit().putString(KEY_GALLERY_BOOKMARKS, serializeBookmarkMap(map)).apply()
        return added
    }

    @JvmStatic
    fun clearBookmarks(context: Context, gid: Long) {
        if (gid <= 0L) return
        val map = parseBookmarkMap(prefs(context).getString(KEY_GALLERY_BOOKMARKS, null))
        if (map.remove(gid) != null) {
            prefs(context).edit().putString(KEY_GALLERY_BOOKMARKS, serializeBookmarkMap(map)).apply()
        }
    }

    // --- Pure Serialization & Data Logic (Unit-Testable) ---

    internal fun parseDirectionMap(raw: String?): LinkedHashMap<Long, Int> {
        val result = LinkedHashMap<Long, Int>()
        if (raw.isNullOrBlank()) return result
        for (entry in raw.split(';')) {
            if (entry.isBlank()) continue
            val parts = entry.split(':')
            if (parts.size != 2) continue
            val gid = parts[0].toLongOrNull() ?: continue
            val mode = parts[1].toIntOrNull() ?: continue
            if (gid > 0L) {
                result[gid] = mode
            }
        }
        return result
    }

    internal fun serializeDirectionMap(map: Map<Long, Int>): String {
        if (map.isEmpty()) return ""
        return map.entries.joinToString(";") { "${it.key}:${it.value}" }
    }

    internal fun parseBookmarkMap(raw: String?): LinkedHashMap<Long, List<Int>> {
        val result = LinkedHashMap<Long, List<Int>>()
        if (raw.isNullOrBlank()) return result
        for (entry in raw.split(';')) {
            if (entry.isBlank()) continue
            val parts = entry.split(':')
            if (parts.size != 2) continue
            val gid = parts[0].toLongOrNull() ?: continue
            if (gid <= 0L) continue
            val pages = parts[1]
                .split(',')
                .mapNotNull { it.toIntOrNull() }
                .filter { it >= 0 }
                .distinct()
                .sorted()
            if (pages.isNotEmpty()) {
                result[gid] = pages
            }
        }
        return result
    }

    internal fun serializeBookmarkMap(map: Map<Long, List<Int>>): String {
        if (map.isEmpty()) return ""
        return map.entries
            .filter { it.value.isNotEmpty() }
            .joinToString(";") { (gid, pages) ->
                "$gid:${pages.distinct().sorted().joinToString(",")}"
            }
    }

    internal fun toggleBookmarkInList(
        existing: List<Int>,
        pageIndex: Int,
        maxPerGallery: Int = MAX_BOOKMARKS_PER_GALLERY
    ): Pair<List<Int>, Boolean> {
        val mutable = existing.filter { it >= 0 }.toMutableSet()
        return if (mutable.remove(pageIndex)) {
            mutable.sorted() to false
        } else {
            mutable.add(pageIndex)
            val sorted = mutable.sorted()
            val capped = if (sorted.size > maxPerGallery) {
                sorted.takeLast(maxPerGallery)
            } else {
                sorted
            }
            capped to true
        }
    }

    internal fun <V> trimLru(map: LinkedHashMap<Long, V>, maxEntries: Int) {
        while (map.size > maxEntries) {
            val oldestKey = map.keys.firstOrNull() ?: break
            map.remove(oldestKey)
        }
    }
}
