package com.hippo.ehviewer.enhancements.reader

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import com.hippo.ehviewer.enhancements.EnhancementSettings
import com.hippo.unifile.UniFile
import java.io.IOException
import java.net.URLDecoder
import java.util.Locale

/**
 * Android 10–15 Scoped-Storage–safe image saver and original-image URL/response helpers.
 *
 * Writes saved images directly to public `Pictures/KomaFlow/` via [MediaStore.Images.Media]
 * (requiring zero storage permissions on API 29+ and immediately visible in system Gallery/Photos),
 * instead of hiding files in private `Android/data/` with deprecated `ACTION_MEDIA_SCANNER_SCAN_FILE`.
 */
object GalleryMediaSaver {

    const val PUBLIC_SUBDIR = "KomaFlow"

    enum class OriginHtmlError {
        NONE,
        INSUFFICIENT_GP,
        QUOTA_509,
        LOGIN_REQUIRED,
        GENERIC_HTML
    }

    data class SavedMediaResult(
        val success: Boolean,
        val displayPath: String?,
        val contentUri: Uri?,
        val error: String? = null
    )

    @JvmStatic
    fun appendSkipHathKey(url: String, skipHathKey: String?): String {
        if (skipHathKey.isNullOrBlank()) return url
        return if (url.contains("?")) {
            "$url&nl=$skipHathKey"
        } else {
            "$url?nl=$skipHathKey"
        }
    }

    @JvmStatic
    fun isValidOriginImageContentType(contentType: String?): Boolean {
        if (contentType.isNullOrBlank()) return true
        val mime = contentType.substringBefore(';').trim().lowercase(Locale.ROOT)
        if (mime.startsWith("image/")) return true
        if (mime == "application/octet-stream" || mime == "binary/octet-stream") return true
        return false
    }

    @JvmStatic
    fun detectOriginHtmlError(htmlSnippet: String?): OriginHtmlError {
        if (htmlSnippet.isNullOrBlank()) return OriginHtmlError.GENERIC_HTML
        val lower = htmlSnippet.lowercase(Locale.ROOT)
        return when {
            lower.contains("insufficient gp") ||
                lower.contains("requires gp") ||
                lower.contains("not enough gp") ||
                lower.contains("download cost") -> OriginHtmlError.INSUFFICIENT_GP
            lower.contains("509") ||
                lower.contains("image viewing limit") ||
                lower.contains("bandwidth limit") ||
                lower.contains("temporarily banned") -> OriginHtmlError.QUOTA_509
            lower.contains("logged in") ||
                lower.contains("must be logged") ||
                lower.contains("sign in") -> OriginHtmlError.LOGIN_REQUIRED
            else -> OriginHtmlError.GENERIC_HTML
        }
    }

    @JvmStatic
    fun resolveMimeType(filename: String?): String {
        val ext = filename?.substringAfterLast('.', "")?.lowercase(Locale.ROOT).orEmpty()
        return when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "bmp" -> "image/bmp"
            "avif" -> "image/avif"
            else -> {
                val fromSystem = if (ext.isNotEmpty()) {
                    MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
                } else {
                    null
                }
                fromSystem?.takeIf { it.startsWith("image/") } ?: "image/jpeg"
            }
        }
    }

    /**
     * Formats a SAF tree URI or file URI into a clean human-readable folder path.
     * Example: `content://com.android.externalstorage.documents/tree/primary%3APictures%2FMyManga`
     * -> `Pictures/MyManga`.
     */
    @JvmStatic
    fun formatTreeUriDisplayPath(uriString: String?): String {
        if (uriString.isNullOrBlank()) return "Pictures/$PUBLIC_SUBDIR"
        val decoded = try {
            URLDecoder.decode(uriString, "UTF-8")
        } catch (_: Throwable) {
            uriString
        }
        if (decoded.startsWith("file://")) {
            return decoded.removePrefix("file://").trimEnd('/').ifBlank { "/" }
        }
        val treeSegment = decoded.substringAfter("/tree/", "")
        if (treeSegment.isNotBlank()) {
            val cleaned = treeSegment.substringBefore("/document/").trimEnd('/')
            return when {
                cleaned.startsWith("primary:", ignoreCase = true) ->
                    cleaned.substringAfter(':').ifBlank { "Internal Storage" }
                cleaned.contains(':') -> {
                    val vol = cleaned.substringBefore(':')
                    val rel = cleaned.substringAfter(':')
                    if (rel.isBlank()) vol else "$vol/$rel"
                }
                else -> cleaned
            }
        }
        return decoded
    }

    /**
     * Saves [sourceFile] to the user's configured custom image save directory (if set in Settings),
     * or otherwise publishes directly to public `Pictures/KomaFlow/<displayName>` via MediaStore on API 29+.
     */
    @JvmStatic
    fun saveFileToPublicGallery(
        context: Context,
        sourceFile: UniFile,
        displayName: String
    ): SavedMediaResult {
        val safeName = displayName.ifBlank { "komaflow_${System.currentTimeMillis()}.jpg" }
        val customUriStr = try {
            EnhancementSettings.getImageSaveLocationUri(context)
        } catch (_: Throwable) {
            null
        }
        if (!customUriStr.isNullOrBlank()) {
            val customLabel = EnhancementSettings.getImageSaveLocationLabel(context)
                ?: formatTreeUriDisplayPath(customUriStr)
            return saveFileToCustomDirectory(context, customUriStr, customLabel, sourceFile, safeName)
        }

        val mimeType = resolveMimeType(safeName)
        val resolver = context.contentResolver

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relativePath = Environment.DIRECTORY_PICTURES + "/" + PUBLIC_SUBDIR
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, safeName)
                put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                put(MediaStore.Images.Media.RELATIVE_PATH, relativePath)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            var insertedUri: Uri? = null
            try {
                insertedUri = resolver.insert(collection, values)
                    ?: return SavedMediaResult(false, null, null, "MediaStore insert returned null")
                resolver.openOutputStream(insertedUri)?.use { out ->
                    sourceFile.openInputStream().use { input ->
                        val buffer = ByteArray(32 * 1024)
                        var read: Int
                        while (input.read(buffer).also { read = it } != -1) {
                            out.write(buffer, 0, read)
                        }
                        out.flush()
                    }
                } ?: throw IOException("Failed to open MediaStore output stream")

                val publishValues = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(insertedUri, publishValues, null, null)
                return SavedMediaResult(
                    success = true,
                    displayPath = "$relativePath/$safeName",
                    contentUri = insertedUri
                )
            } catch (e: Throwable) {
                if (insertedUri != null) {
                    try {
                        resolver.delete(insertedUri, null, null)
                    } catch (_: Throwable) {
                    }
                }
                return SavedMediaResult(false, null, null, e.message ?: e.javaClass.simpleName)
            }
        }

        return SavedMediaResult(
            success = true,
            displayPath = sourceFile.uri.toString(),
            contentUri = sourceFile.uri
        )
    }

    private fun saveFileToCustomDirectory(
        context: Context,
        dirUriString: String,
        folderLabel: String,
        sourceFile: UniFile,
        safeName: String
    ): SavedMediaResult {
        val dirUri = try {
            Uri.parse(dirUriString)
        } catch (e: Throwable) {
            return SavedMediaResult(false, null, null, "Invalid custom image save path")
        }
        val targetDir = if ("file".equals(dirUri.scheme, ignoreCase = true)) {
            UniFile.fromUri(context, dirUri)
        } else {
            UniFile.fromTreeUri(context, dirUri) ?: UniFile.fromUri(context, dirUri)
        }
        if (targetDir == null || !targetDir.exists() || !targetDir.isDirectory || !targetDir.canWrite()) {
            return SavedMediaResult(
                success = false,
                displayPath = null,
                contentUri = null,
                error = "Custom image save folder is unavailable. Please re-select it in Download settings."
            )
        }
        return try {
            val existing = targetDir.findFile(safeName)
            val destFile = if (existing != null && existing.isFile) {
                existing
            } else {
                targetDir.createFile(safeName)
            } ?: return SavedMediaResult(
                false,
                null,
                null,
                "Unable to create $safeName in custom image save folder"
            )
            destFile.openOutputStream().use { out ->
                sourceFile.openInputStream().use { input ->
                    val buffer = ByteArray(32 * 1024)
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        out.write(buffer, 0, read)
                    }
                    out.flush()
                }
            }
            val cleanFolder = folderLabel.trimEnd('/')
            SavedMediaResult(
                success = true,
                displayPath = "$cleanFolder/$safeName",
                contentUri = destFile.uri
            )
        } catch (e: Throwable) {
            SavedMediaResult(false, null, null, e.message ?: e.javaClass.simpleName)
        }
    }
}
