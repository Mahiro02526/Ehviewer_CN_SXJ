package com.hippo.ehviewer.enhancements.source.nhentai

import android.content.Context
import com.alibaba.fastjson.JSON
import com.alibaba.fastjson.JSONArray
import com.alibaba.fastjson.JSONObject
import java.io.File
import java.io.FileOutputStream

enum class NhentaiDownloadStatus {
    QUEUED,
    DOWNLOADING,
    COMPLETED,
    FAILED,
    CANCELLED;

    companion object {
        fun fromString(raw: String?): NhentaiDownloadStatus =
            values().firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: FAILED
    }
}

data class NhentaiFavoriteEntry(
    val id: Long,
    val mediaId: String,
    val title: String,
    val thumbUrl: String,
    val languageCode: String?,
    val numPages: Int,
    val addedAtMs: Long
)

data class NhentaiHistoryEntry(
    val id: Long,
    val mediaId: String,
    val title: String,
    val thumbUrl: String,
    val languageCode: String?,
    val numPages: Int,
    val lastPage: Int, // 0-based
    val lastReadAtMs: Long
)

data class NhentaiDownloadEntry(
    val id: Long,
    val mediaId: String,
    val title: String,
    val thumbUrl: String,
    val languageCode: String?,
    val localDirUri: String,
    val totalPages: Int,
    val downloadedPages: Int,
    val status: NhentaiDownloadStatus,
    val error: String? = null,
    val createdAtMs: Long,
    val updatedAtMs: Long
)

/**
 * Isolated local persistence for nhentai Favorites, Reading History, and Offline Downloads.
 *
 * Stored separately from E-Hentai's `gid`-keyed SQLite tables so overlapping numeric gallery IDs
 * can never collide or corrupt EH data.
 */
class NhentaiLibraryStore(private val storeFile: File) {

    private val lock = Any()
    private val favorites = LinkedHashMap<Long, NhentaiFavoriteEntry>()
    private val history = LinkedHashMap<Long, NhentaiHistoryEntry>()
    private val downloads = LinkedHashMap<Long, NhentaiDownloadEntry>()

    init {
        loadLocked()
    }

    // --- Favorites ---

    fun isFavorite(id: Long): Boolean = synchronized(lock) { favorites.containsKey(id) }

    fun getFavorites(): List<NhentaiFavoriteEntry> = synchronized(lock) {
        favorites.values.sortedByDescending { it.addedAtMs }
    }

    fun toggleFavorite(detail: NhentaiGalleryDetail, nowMs: Long = System.currentTimeMillis()): Boolean =
        synchronized(lock) {
            if (favorites.containsKey(detail.id)) {
                favorites.remove(detail.id)
                persistLocked()
                false
            } else {
                favorites[detail.id] = NhentaiFavoriteEntry(
                    id = detail.id,
                    mediaId = detail.mediaId,
                    title = detail.displayTitle,
                    thumbUrl = detail.thumbUrl.ifBlank { detail.coverUrl },
                    languageCode = detail.languageCode,
                    numPages = detail.numPages,
                    addedAtMs = nowMs
                )
                persistLocked()
                true
            }
        }

    fun removeFavorite(id: Long) = synchronized(lock) {
        if (favorites.remove(id) != null) {
            persistLocked()
        }
    }

    // --- History ---

    fun getHistory(): List<NhentaiHistoryEntry> = synchronized(lock) {
        history.values.sortedByDescending { it.lastReadAtMs }
    }

    fun getHistoryEntry(id: Long): NhentaiHistoryEntry? = synchronized(lock) { history[id] }

    fun recordHistory(
        detail: NhentaiGalleryDetail,
        lastPage: Int,
        nowMs: Long = System.currentTimeMillis()
    ) = synchronized(lock) {
        val safePage = lastPage.coerceIn(0, (detail.numPages - 1).coerceAtLeast(0))
        history[detail.id] = NhentaiHistoryEntry(
            id = detail.id,
            mediaId = detail.mediaId,
            title = detail.displayTitle,
            thumbUrl = detail.thumbUrl.ifBlank { detail.coverUrl },
            languageCode = detail.languageCode,
            numPages = detail.numPages,
            lastPage = safePage,
            lastReadAtMs = nowMs
        )
        if (history.size > MAX_HISTORY_ITEMS) {
            val toDrop = history.values
                .sortedByDescending { it.lastReadAtMs }
                .drop(MAX_HISTORY_ITEMS)
            for (entry in toDrop) {
                history.remove(entry.id)
            }
        }
        persistLocked()
    }

    fun removeHistory(id: Long) = synchronized(lock) {
        if (history.remove(id) != null) {
            persistLocked()
        }
    }

    fun clearHistory() = synchronized(lock) {
        if (history.isNotEmpty()) {
            history.clear()
            persistLocked()
        }
    }

    // --- Downloads ---

    fun getDownloads(): List<NhentaiDownloadEntry> = synchronized(lock) {
        downloads.values.sortedByDescending { it.updatedAtMs }
    }

    fun getDownload(id: Long): NhentaiDownloadEntry? = synchronized(lock) { downloads[id] }

    fun upsertDownload(entry: NhentaiDownloadEntry) = synchronized(lock) {
        downloads[entry.id] = entry
        persistLocked()
    }

    fun removeDownload(id: Long) = synchronized(lock) {
        if (downloads.remove(id) != null) {
            persistLocked()
        }
    }

    private fun loadLocked() {
        if (!storeFile.exists() || storeFile.length() <= 0L) return
        try {
            val raw = storeFile.readText(Charsets.UTF_8)
            val root = JSON.parseObject(raw) ?: return

            root.getJSONArray("favorites")?.let { arr ->
                for (i in 0 until arr.size) {
                    val o = arr.getJSONObject(i) ?: continue
                    val id = o.getLongValue("id")
                    if (id <= 0L) continue
                    favorites[id] = NhentaiFavoriteEntry(
                        id = id,
                        mediaId = o.getString("media_id").orEmpty(),
                        title = o.getString("title").orEmpty().ifBlank { "#$id" },
                        thumbUrl = o.getString("thumb_url").orEmpty(),
                        languageCode = o.getString("language_code")?.takeIf { it.isNotBlank() },
                        numPages = o.getIntValue("num_pages"),
                        addedAtMs = o.getLongValue("added_at")
                    )
                }
            }

            root.getJSONArray("history")?.let { arr ->
                for (i in 0 until arr.size) {
                    val o = arr.getJSONObject(i) ?: continue
                    val id = o.getLongValue("id")
                    if (id <= 0L) continue
                    history[id] = NhentaiHistoryEntry(
                        id = id,
                        mediaId = o.getString("media_id").orEmpty(),
                        title = o.getString("title").orEmpty().ifBlank { "#$id" },
                        thumbUrl = o.getString("thumb_url").orEmpty(),
                        languageCode = o.getString("language_code")?.takeIf { it.isNotBlank() },
                        numPages = o.getIntValue("num_pages"),
                        lastPage = o.getIntValue("last_page").coerceAtLeast(0),
                        lastReadAtMs = o.getLongValue("last_read_at")
                    )
                }
            }

            root.getJSONArray("downloads")?.let { arr ->
                for (i in 0 until arr.size) {
                    val o = arr.getJSONObject(i) ?: continue
                    val id = o.getLongValue("id")
                    if (id <= 0L) continue
                    var status = NhentaiDownloadStatus.fromString(o.getString("status"))
                    // Interrupted downloads from a prior app kill become FAILED so user can cleanly retry
                    if (status == NhentaiDownloadStatus.DOWNLOADING || status == NhentaiDownloadStatus.QUEUED) {
                        status = NhentaiDownloadStatus.FAILED
                    }
                    downloads[id] = NhentaiDownloadEntry(
                        id = id,
                        mediaId = o.getString("media_id").orEmpty(),
                        title = o.getString("title").orEmpty().ifBlank { "#$id" },
                        thumbUrl = o.getString("thumb_url").orEmpty(),
                        languageCode = o.getString("language_code")?.takeIf { it.isNotBlank() },
                        localDirUri = o.getString("local_dir_uri").orEmpty(),
                        totalPages = o.getIntValue("total_pages"),
                        downloadedPages = o.getIntValue("downloaded_pages"),
                        status = status,
                        error = o.getString("error")?.takeIf { it.isNotBlank() },
                        createdAtMs = o.getLongValue("created_at"),
                        updatedAtMs = o.getLongValue("updated_at")
                    )
                }
            }
        } catch (_: Throwable) {
            // Corrupt store file: start empty without crashing
        }
    }

    private fun persistLocked() {
        try {
            storeFile.parentFile?.mkdirs()
            val root = JSONObject()

            val favArr = JSONArray()
            for (f in favorites.values) {
                val o = JSONObject()
                o["id"] = f.id
                o["media_id"] = f.mediaId
                o["title"] = f.title
                o["thumb_url"] = f.thumbUrl
                if (f.languageCode != null) o["language_code"] = f.languageCode
                o["num_pages"] = f.numPages
                o["added_at"] = f.addedAtMs
                favArr.add(o)
            }
            root["favorites"] = favArr

            val histArr = JSONArray()
            for (h in history.values) {
                val o = JSONObject()
                o["id"] = h.id
                o["media_id"] = h.mediaId
                o["title"] = h.title
                o["thumb_url"] = h.thumbUrl
                if (h.languageCode != null) o["language_code"] = h.languageCode
                o["num_pages"] = h.numPages
                o["last_page"] = h.lastPage
                o["last_read_at"] = h.lastReadAtMs
                histArr.add(o)
            }
            root["history"] = histArr

            val dlArr = JSONArray()
            for (d in downloads.values) {
                val o = JSONObject()
                o["id"] = d.id
                o["media_id"] = d.mediaId
                o["title"] = d.title
                o["thumb_url"] = d.thumbUrl
                if (d.languageCode != null) o["language_code"] = d.languageCode
                o["local_dir_uri"] = d.localDirUri
                o["total_pages"] = d.totalPages
                o["downloaded_pages"] = d.downloadedPages
                o["status"] = d.status.name
                if (d.error != null) o["error"] = d.error
                o["created_at"] = d.createdAtMs
                o["updated_at"] = d.updatedAtMs
                dlArr.add(o)
            }
            root["downloads"] = dlArr

            val tmp = File(storeFile.parentFile, "${storeFile.name}.tmp")
            FileOutputStream(tmp).use { fos ->
                fos.write(root.toJSONString().toByteArray(Charsets.UTF_8))
                fos.flush()
            }
            if (!tmp.renameTo(storeFile)) {
                storeFile.writeBytes(tmp.readBytes())
                tmp.delete()
            }
        } catch (_: Throwable) {
            // Best-effort atomic persistence
        }
    }

    companion object {
        private const val MAX_HISTORY_ITEMS = 500
        private const val STORE_FILENAME = "nhentai_library.json"
        const val OFFLINE_ROOT_SUBDIR = "KomaFlow_nhentai"
        const val META_FILENAME = "nhentai_meta.json"

        @Volatile
        private var instance: NhentaiLibraryStore? = null

        @JvmStatic
        fun getInstance(context: Context): NhentaiLibraryStore {
            return instance ?: synchronized(this) {
                instance ?: NhentaiLibraryStore(
                    File(context.applicationContext.filesDir, STORE_FILENAME)
                ).also { instance = it }
            }
        }

        @JvmStatic
        fun sanitizeFolderName(id: Long, title: String): String {
            val cleaned = title
                .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
                .trim('.')
                .take(64)
                .trim()
            return if (cleaned.isNotEmpty()) "$id - $cleaned" else "nh-$id"
        }

        @JvmStatic
        fun pageFilenamePrefix(pageIndexZeroBased: Int): String =
            String.format(java.util.Locale.US, "%04d.", pageIndexZeroBased + 1)
    }
}
