package com.hippo.ehviewer.enhancements.download

import android.content.Context
import android.net.Uri
import com.alibaba.fastjson.JSON
import com.hippo.unifile.UniFile
import java.io.File
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale

/**
 * Pure metadata parsing, URI encoding, and deterministic ID utilities for Mihon-inspired
 * Scan & Sync Folders. Zero Android UI dependencies so all rules are directly unit-testable.
 */
object FolderSyncMetadataParser {

    const val LOCAL_DIR_PREFIX = "local-dir:"
    const val LOCAL_ARCHIVE_PREFIX = "local-archive:"

    private const val MODE_FILE = "file:"
    private const val MODE_SAF = "saf:"

    /**
     * Local GIDs live in [900_000_000_000L, 999_000_000_000L) so they never collide with
     * real E-Hentai gallery IDs (~1..10_000_000) and stay positive for DB/bookmark checks.
     */
    const val LOCAL_GID_BASE = 900_000_000_000L
    const val LOCAL_GID_SPAN = 99_000_000_000L

    private val EH_DIR_REGEX = Regex("^(\\d{1,12})-(.+)$")

    private val IMAGE_EXTENSIONS = setOf(
        ".jpg", ".jpeg", ".png", ".gif", ".webp", ".bmp", ".avif", ".heic", ".heif"
    )

    private val ARCHIVE_EXTENSIONS = setOf(
        ".cbz", ".zip", ".cbr", ".rar", ".cb7", ".7z"
    )

    private val COVER_CANDIDATE_NAMES = listOf(
        ".thumb",
        "cover.jpg", "cover.jpeg", "cover.png", "cover.webp",
        "thumb.jpg", "thumb.jpeg", "thumb.png", "thumb.webp",
        "folder.jpg", "folder.png"
    )

    data class ParsedEhDirName(
        val gid: Long,
        val title: String
    )

    /**
     * Mihon-compatible `details.json` metadata subset.
     * Supports standard Tachiyomi/Mihon fields: title, author, artist, description, genre.
     */
    data class MihonDetails(
        val title: String?,
        val author: String?,
        val artist: String?,
        val description: String?,
        val genres: List<String>
    ) {
        val displayCreator: String?
            get() = artist?.takeIf { it.isNotBlank() } ?: author?.takeIf { it.isNotBlank() }
    }

    sealed class DecodedSyncUri {
        data class DirectFile(val path: String) : DecodedSyncUri()
        data class SafTreeChild(val rootTreeUri: String, val relativeSegments: List<String>) : DecodedSyncUri()
    }

    @JvmStatic
    fun isSyncedLocalDir(archiveUri: String?): Boolean =
        archiveUri != null && archiveUri.startsWith(LOCAL_DIR_PREFIX)

    @JvmStatic
    fun isSyncedLocalArchive(archiveUri: String?): Boolean =
        archiveUri != null && archiveUri.startsWith(LOCAL_ARCHIVE_PREFIX)

    @JvmStatic
    fun isSyncedLocalEntry(archiveUri: String?): Boolean =
        isSyncedLocalDir(archiveUri) || isSyncedLocalArchive(archiveUri)

    @JvmStatic
    fun parseEhDirName(dirName: String?): ParsedEhDirName? {
        if (dirName.isNullOrBlank()) return null
        val match = EH_DIR_REGEX.matchEntire(dirName.trim()) ?: return null
        val gid = match.groupValues[1].toLongOrNull() ?: return null
        if (gid <= 0L) return null
        val title = match.groupValues[2].trim()
        if (title.isEmpty()) return null
        return ParsedEhDirName(gid = gid, title = title)
    }

    @JvmStatic
    fun parseMihonDetailsJson(rawJson: String?): MihonDetails? {
        if (rawJson.isNullOrBlank()) return null
        return try {
            val obj = JSON.parseObject(rawJson) ?: return null
            val title = obj.getString("title")?.trim()?.takeIf { it.isNotEmpty() }
            val author = obj.getString("author")?.trim()?.takeIf { it.isNotEmpty() }
            val artist = obj.getString("artist")?.trim()?.takeIf { it.isNotEmpty() }
            val description = obj.getString("description")?.trim()?.takeIf { it.isNotEmpty() }
            val genres = mutableListOf<String>()
            val genreArray = obj.getJSONArray("genre")
            if (genreArray != null) {
                for (i in 0 until genreArray.size) {
                    val g = genreArray.getString(i)?.trim()
                    if (!g.isNullOrEmpty()) genres.add(g)
                }
            }
            if (title == null && author == null && artist == null && description == null && genres.isEmpty()) {
                null
            } else {
                MihonDetails(title, author, artist, description, genres)
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Generates a deterministic positive GID in [LOCAL_GID_BASE, LOCAL_GID_BASE + LOCAL_GID_SPAN)
     * from a stable identity string (such as canonical sync URI) so repeated folder scans never
     * create duplicate DownloadInfo entries.
     */
    @JvmStatic
    fun deterministicLocalGid(stableKey: String): Long {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(stableKey.toByteArray(StandardCharsets.UTF_8))
        var acc = 0L
        for (i in 0 until 8) {
            acc = (acc shl 8) or (digest[i].toLong() and 0xFFL)
        }
        val nonNegative = acc and Long.MAX_VALUE
        return LOCAL_GID_BASE + (nonNegative % LOCAL_GID_SPAN)
    }

    @JvmStatic
    fun isLocalGid(gid: Long): Boolean =
        gid >= LOCAL_GID_BASE && gid < (LOCAL_GID_BASE + LOCAL_GID_SPAN)

    @JvmStatic
    fun isImageFilename(name: String?): Boolean {
        if (name.isNullOrBlank() || name.startsWith(".")) return false
        val lower = name.lowercase(Locale.ROOT)
        return IMAGE_EXTENSIONS.any { lower.endsWith(it) }
    }

    @JvmStatic
    fun isArchiveFilename(name: String?): Boolean {
        if (name.isNullOrBlank() || name.startsWith(".")) return false
        val lower = name.lowercase(Locale.ROOT)
        return ARCHIVE_EXTENSIONS.any { lower.endsWith(it) }
    }

    @JvmStatic
    fun stripArchiveExtension(filename: String): String {
        val dot = filename.lastIndexOf('.')
        return if (dot > 0) filename.substring(0, dot).trim() else filename.trim()
    }

    /**
     * Picks the best cover candidate filename from a list of filenames inside a folder.
     * Prefers Mihon/EhViewer cover markers (`.thumb`, `cover.jpg`, `thumb.jpg`, etc.),
     * falling back to the first natural-order image file.
     */
    @JvmStatic
    fun pickCoverFilename(filenames: List<String>): String? {
        if (filenames.isEmpty()) return null
        val lowerMap = LinkedHashMap<String, String>(filenames.size)
        for (name in filenames) {
            lowerMap.putIfAbsent(name.lowercase(Locale.ROOT), name)
        }
        for (candidate in COVER_CANDIDATE_NAMES) {
            val match = lowerMap[candidate]
            if (match != null) return match
        }
        return filenames.firstOrNull { isImageFilename(it) }
    }

    @JvmStatic
    fun encodeFileSyncUri(isArchive: Boolean, absolutePath: String): String {
        val prefix = if (isArchive) LOCAL_ARCHIVE_PREFIX else LOCAL_DIR_PREFIX
        return prefix + MODE_FILE + urlEncode(absolutePath)
    }

    @JvmStatic
    fun encodeSafSyncUri(
        isArchive: Boolean,
        rootTreeUri: String,
        relativeSegments: List<String>
    ): String {
        val prefix = if (isArchive) LOCAL_ARCHIVE_PREFIX else LOCAL_DIR_PREFIX
        val encodedRoot = urlEncode(rootTreeUri)
        val encodedRel = relativeSegments
            .filter { it.isNotEmpty() }
            .joinToString("/") { urlEncode(it) }
        return "$prefix$MODE_SAF$encodedRoot|$encodedRel"
    }

    @JvmStatic
    fun decodeSyncUri(raw: String?): DecodedSyncUri? {
        if (raw.isNullOrBlank()) return null
        val body = when {
            raw.startsWith(LOCAL_DIR_PREFIX) -> raw.substring(LOCAL_DIR_PREFIX.length)
            raw.startsWith(LOCAL_ARCHIVE_PREFIX) -> raw.substring(LOCAL_ARCHIVE_PREFIX.length)
            else -> return null
        }
        return when {
            body.startsWith(MODE_FILE) -> {
                val path = urlDecode(body.substring(MODE_FILE.length))
                if (path.isBlank()) null else DecodedSyncUri.DirectFile(path)
            }
            body.startsWith(MODE_SAF) -> {
                val payload = body.substring(MODE_SAF.length)
                val sep = payload.indexOf('|')
                if (sep <= 0) return null
                val root = urlDecode(payload.substring(0, sep))
                val relPart = payload.substring(sep + 1)
                val segments = if (relPart.isEmpty()) {
                    emptyList()
                } else {
                    relPart.split('/').filter { it.isNotEmpty() }.map { urlDecode(it) }
                }
                if (root.isBlank()) null else DecodedSyncUri.SafTreeChild(root, segments)
            }
            else -> null
        }
    }

    /**
     * Resolves an encoded `local-dir:` or `local-archive:` URI back into a live [UniFile].
     * Safely walks SAF child segments from the persisted root tree URI so Android's
     * `prepareTreeUri` never loses the child document path.
     */
    @JvmStatic
    fun resolveSyncUniFile(context: Context, raw: String?): UniFile? {
        return when (val decoded = decodeSyncUri(raw)) {
            is DecodedSyncUri.DirectFile -> {
                val file = File(decoded.path)
                if (file.exists()) UniFile.fromFile(file) else null
            }
            is DecodedSyncUri.SafTreeChild -> {
                val rootUri = Uri.parse(decoded.rootTreeUri)
                var current = UniFile.fromTreeUri(context, rootUri) ?: return null
                for (segment in decoded.relativeSegments) {
                    current = current.findFile(segment) ?: return null
                }
                if (current.exists()) current else null
            }
            null -> null
        }
    }

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())

    private fun urlDecode(value: String): String =
        try {
            URLDecoder.decode(value, StandardCharsets.UTF_8.name())
        } catch (_: Exception) {
            value
        }
}
