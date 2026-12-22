package com.hippo.ehviewer.enhancements.download

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.hippo.ehviewer.EhApplication
import com.hippo.ehviewer.EhDB
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.client.EhUtils
import com.hippo.ehviewer.dao.DownloadInfo
import com.hippo.ehviewer.download.DownloadManager
import com.hippo.ehviewer.gallery.A7ZipArchive
import com.hippo.ehviewer.spider.SpiderDen
import com.hippo.ehviewer.spider.SpiderInfo
import com.hippo.ehviewer.spider.SpiderQueen
import com.hippo.unifile.UniFile
import com.hippo.util.NaturalComparator
import java.io.File
import java.nio.charset.StandardCharsets

/**
 * Mihon-inspired Folder Scanner & Library Synchronizer for KomaFlow.
 *
 * Scans either KomaFlow's configured Download Location or any user-picked external folder
 * (via Android SAF) and indexes:
 * 1. Existing EhViewer download folders (`<gid>-<title>/` or containing `.ehviewer`)
 *    directly into DownloadManager without copying or renaming files.
 * 2. Plain local / Mihon-style image folders (including `cover.jpg` + `details.json`, up to
 *    2 directory levels deep so both `Manga/01.jpg` and `Series/Chapter1/01.jpg` work) via
 *    zero-copy `local-dir:` links.
 * 3. Local manga archives (`.cbz`, `.zip`, `.cbr`, `.rar`, `.cb7`, `.7z`) via zero-copy
 *    `local-archive:` links.
 *
 * Optionally prunes stale database rows whose underlying folders/archives no longer exist on disk
 * (never deleting user files).
 */
object FolderSyncManager {

    private const val TAG = "FolderSyncManager"
    private const val MAX_SCAN_DEPTH = 2
    private const val LOCAL_UPLOADER = "Local Folder"
    private const val LOCAL_ARCHIVE_UPLOADER = "Local Archive"
    private const val LOCAL_TOKEN = "local"
    private const val LOCAL_THUMB = "local"

    data class SyncProgress(
        val scannedItems: Int,
        val discoveredEntries: Int,
        val currentName: String
    )

    data class SyncResult(
        val addedCount: Int,
        val updatedCount: Int,
        val skippedCount: Int,
        val removedMissingCount: Int,
        val missingCount: Int,
        val scannedFolders: Int,
        val errorMessage: String? = null
    )

    private sealed class RootOrigin {
        data class FileSystem(val rootFile: File) : RootOrigin()
        data class SafTree(val rootTreeUri: String) : RootOrigin()
    }

    /**
     * Scans the current configured Download Location (`Settings.getDownloadLocation()`).
     */
    @JvmStatic
    fun scanDownloadLocation(
        context: Context,
        removeMissingEntries: Boolean = false,
        onProgress: ((SyncProgress) -> Unit)? = null
    ): SyncResult {
        val downloadDir = Settings.getDownloadLocation()
        if (downloadDir == null || !downloadDir.exists() || !downloadDir.isDirectory) {
            return SyncResult(
                addedCount = 0,
                updatedCount = 0,
                skippedCount = 0,
                removedMissingCount = 0,
                missingCount = 0,
                scannedFolders = 0,
                errorMessage = "Download location is not accessible"
            )
        }
        return scanRoot(
            context = context,
            rootDir = downloadDir,
            isDownloadLocation = true,
            explicitSafTreeUri = if (downloadDir.uri.scheme == "content") downloadDir.uri.toString() else null,
            removeMissingEntries = removeMissingEntries,
            onProgress = onProgress
        )
    }

    /**
     * Scans a user-picked SAF tree URI (from `ACTION_OPEN_DOCUMENT_TREE`).
     */
    @JvmStatic
    fun scanCustomTreeUri(
        context: Context,
        treeUri: Uri,
        removeMissingEntries: Boolean = false,
        onProgress: ((SyncProgress) -> Unit)? = null
    ): SyncResult {
        val rootDir = UniFile.fromTreeUri(context, treeUri)
        if (rootDir == null || !rootDir.exists() || !rootDir.isDirectory) {
            return SyncResult(
                addedCount = 0,
                updatedCount = 0,
                skippedCount = 0,
                removedMissingCount = 0,
                missingCount = 0,
                scannedFolders = 0,
                errorMessage = "Selected folder is not accessible"
            )
        }
        return scanRoot(
            context = context,
            rootDir = rootDir,
            isDownloadLocation = false,
            explicitSafTreeUri = treeUri.toString(),
            removeMissingEntries = removeMissingEntries,
            onProgress = onProgress
        )
    }

    private fun scanRoot(
        context: Context,
        rootDir: UniFile,
        isDownloadLocation: Boolean,
        explicitSafTreeUri: String?,
        removeMissingEntries: Boolean,
        onProgress: ((SyncProgress) -> Unit)?
    ): SyncResult {
        val downloadManager = EhApplication.getDownloadManager(context)
        val origin: RootOrigin = when {
            rootDir.uri.scheme == "file" && rootDir.uri.path != null ->
                RootOrigin.FileSystem(File(rootDir.uri.path!!))
            explicitSafTreeUri != null ->
                RootOrigin.SafTree(explicitSafTreeUri)
            else ->
                RootOrigin.SafTree(rootDir.uri.toString())
        }

        val existingByArchiveUri = HashMap<String, DownloadInfo>()
        for (info in downloadManager.allDownloadInfoList) {
            if (!info.archiveUri.isNullOrBlank()) {
                existingByArchiveUri[info.archiveUri] = info
            }
        }

        val toAdd = ArrayList<DownloadInfo>()
        var updatedCount = 0
        var skippedCount = 0
        var scannedCount = 0

        val children = rootDir.listFiles() ?: emptyArray()

        // First check if the picked root folder itself directly contains images (e.g. user picked a single manga folder)
        val rootDirectImages = children.count { !it.isDirectory && FolderSyncMetadataParser.isImageFilename(it.name) }
        if (!isDownloadLocation && rootDirectImages > 0) {
            scannedCount++
            onProgress?.invoke(SyncProgress(scannedCount, toAdd.size, rootDir.name ?: "Folder"))
            val result = inspectFolderCandidate(
                folder = rootDir,
                origin = origin,
                relativeSegments = emptyList(),
                isDirectChildOfDownloadLocation = false,
                parentSeriesDetails = null,
                parentSeriesName = null,
                downloadManager = downloadManager,
                existingByArchiveUri = existingByArchiveUri,
                toAdd = toAdd
            )
            when (result) {
                CandidateOutcome.UPDATED -> updatedCount++
                CandidateOutcome.SKIPPED -> skippedCount++
                else -> Unit
            }
        }

        val sortedChildren = children.sortedWith { a, b ->
            NaturalComparator().compare(a.name ?: "", b.name ?: "")
        }

        for (child in sortedChildren) {
            val childName = child.name ?: continue
            if (childName.startsWith(".")) continue

            if (!child.isDirectory) {
                if (FolderSyncMetadataParser.isArchiveFilename(childName)) {
                    scannedCount++
                    onProgress?.invoke(SyncProgress(scannedCount, toAdd.size, childName))
                    val outcome = inspectArchiveCandidate(
                        archiveFile = child,
                        origin = origin,
                        relativeSegments = listOf(childName),
                        parentSeriesName = null,
                        downloadManager = downloadManager,
                        existingByArchiveUri = existingByArchiveUri,
                        toAdd = toAdd
                    )
                    when (outcome) {
                        CandidateOutcome.UPDATED -> updatedCount++
                        CandidateOutcome.SKIPPED -> skippedCount++
                        else -> Unit
                    }
                }
                continue
            }

            scannedCount++
            onProgress?.invoke(SyncProgress(scannedCount, toAdd.size, childName))

            val directOutcome = inspectFolderCandidate(
                folder = child,
                origin = origin,
                relativeSegments = listOf(childName),
                isDirectChildOfDownloadLocation = isDownloadLocation,
                parentSeriesDetails = null,
                parentSeriesName = null,
                downloadManager = downloadManager,
                existingByArchiveUri = existingByArchiveUri,
                toAdd = toAdd
            )

            when (directOutcome) {
                CandidateOutcome.ADDED -> continue
                CandidateOutcome.UPDATED -> {
                    updatedCount++
                    continue
                }
                CandidateOutcome.SKIPPED -> {
                    skippedCount++
                    continue
                }
                CandidateOutcome.NOT_A_GALLERY -> {
                    // Could be a Mihon-style Series folder containing Chapter subfolders or .cbz files!
                    if (MAX_SCAN_DEPTH >= 2) {
                        val seriesDetails = readMihonDetails(child)
                        val seriesTitle = seriesDetails?.title ?: childName
                        val subChildren = (child.listFiles() ?: emptyArray()).sortedWith { a, b ->
                            NaturalComparator().compare(a.name ?: "", b.name ?: "")
                        }
                        for (sub in subChildren) {
                            val subName = sub.name ?: continue
                            if (subName.startsWith(".")) continue
                            scannedCount++
                            onProgress?.invoke(SyncProgress(scannedCount, toAdd.size, "$seriesTitle / $subName"))

                            val subOutcome = if (sub.isDirectory) {
                                inspectFolderCandidate(
                                    folder = sub,
                                    origin = origin,
                                    relativeSegments = listOf(childName, subName),
                                    isDirectChildOfDownloadLocation = false,
                                    parentSeriesDetails = seriesDetails,
                                    parentSeriesName = seriesTitle,
                                    downloadManager = downloadManager,
                                    existingByArchiveUri = existingByArchiveUri,
                                    toAdd = toAdd
                                )
                            } else if (FolderSyncMetadataParser.isArchiveFilename(subName)) {
                                inspectArchiveCandidate(
                                    archiveFile = sub,
                                    origin = origin,
                                    relativeSegments = listOf(childName, subName),
                                    parentSeriesName = seriesTitle,
                                    downloadManager = downloadManager,
                                    existingByArchiveUri = existingByArchiveUri,
                                    toAdd = toAdd
                                )
                            } else {
                                CandidateOutcome.NOT_A_GALLERY
                            }

                            when (subOutcome) {
                                CandidateOutcome.UPDATED -> updatedCount++
                                CandidateOutcome.SKIPPED -> skippedCount++
                                else -> Unit
                            }
                        }
                    }
                }
            }
        }

        if (toAdd.isNotEmpty()) {
            downloadManager.addDownload(toAdd)
        }

        // Check for missing entries (DB rows pointing to deleted/moved folders on disk)
        var missingCount = 0
        var removedMissingCount = 0
        if (isDownloadLocation || removeMissingEntries) {
            val missingGids = findMissingEntryGids(context, downloadManager, isDownloadLocation)
            missingCount = missingGids.size
            if (removeMissingEntries && missingGids.isNotEmpty()) {
                for (gid in missingGids) {
                    downloadManager.deleteDownload(gid)
                    EhDB.removeDownloadDirname(gid)
                    removedMissingCount++
                }
            }
        }

        return SyncResult(
            addedCount = toAdd.size,
            updatedCount = updatedCount,
            skippedCount = skippedCount,
            removedMissingCount = removedMissingCount,
            missingCount = missingCount,
            scannedFolders = scannedCount
        )
    }

    private enum class CandidateOutcome {
        ADDED,
        UPDATED,
        SKIPPED,
        NOT_A_GALLERY
    }

    private fun inspectFolderCandidate(
        folder: UniFile,
        origin: RootOrigin,
        relativeSegments: List<String>,
        isDirectChildOfDownloadLocation: Boolean,
        parentSeriesDetails: FolderSyncMetadataParser.MihonDetails?,
        parentSeriesName: String?,
        downloadManager: DownloadManager,
        existingByArchiveUri: MutableMap<String, DownloadInfo>,
        toAdd: MutableList<DownloadInfo>
    ): CandidateOutcome {
        val folderName = folder.name ?: return CandidateOutcome.NOT_A_GALLERY
        val files = folder.listFiles() ?: return CandidateOutcome.NOT_A_GALLERY
        val imageFiles = files.filter { !it.isDirectory && FolderSyncMetadataParser.isImageFilename(it.name) }

        val ehFile = files.firstOrNull { !it.isDirectory && it.name == SpiderQueen.SPIDER_INFO_FILENAME }
        val spiderInfo = ehFile?.let { readSpiderInfoSafely(it) }
        val parsedEhName = FolderSyncMetadataParser.parseEhDirName(folderName)

        val hasEhMetadata = spiderInfo != null && spiderInfo.gid > 0L
        val hasEhNaming = parsedEhName != null

        // Require at least 1 image (or a valid .ehviewer file inside DownloadLocation)
        if (imageFiles.isEmpty() && !(isDirectChildOfDownloadLocation && hasEhMetadata)) {
            return CandidateOutcome.NOT_A_GALLERY
        }

        // Case A: Native EhViewer download folder inside KomaFlow's Download Location
        if (isDirectChildOfDownloadLocation && (hasEhMetadata || hasEhNaming)) {
            val gid = when {
                hasEhMetadata -> spiderInfo!!.gid
                else -> parsedEhName!!.gid
            }
            val token = spiderInfo?.token?.takeIf { it.isNotBlank() } ?: LOCAL_TOKEN
            val pageCount = maxOf(imageFiles.size, spiderInfo?.pages ?: 0)
            val title = parsedEhName?.title ?: folderName

            val existing = downloadManager.getDownloadInfo(gid)
            if (existing != null) {
                var changed = false
                if (EhDB.getDownloadDirname(gid) != folderName) {
                    EhDB.putDownloadDirname(gid, folderName)
                    changed = true
                }
                if (existing.pages < pageCount) {
                    existing.pages = pageCount
                    EhDB.putDownloadInfo(existing)
                    changed = true
                }
                return if (changed) CandidateOutcome.UPDATED else CandidateOutcome.SKIPPED
            }

            // Register directory mapping before adding so SpiderDen finds it immediately
            EhDB.putDownloadDirname(gid, folderName)

            val info = DownloadInfo().apply {
                this.gid = gid
                this.token = token
                this.title = title
                this.titleJpn = title
                this.thumb = LOCAL_THUMB
                this.category = EhUtils.UNKNOWN
                this.posted = ""
                this.uploader = LOCAL_UPLOADER
                this.rating = 0f
                this.pages = pageCount
                this.state = if (imageFiles.isNotEmpty()) DownloadInfo.STATE_FINISH else DownloadInfo.STATE_NONE
                this.time = folder.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()
                this.label = null
                // If filenames are NOT standard 8-digit EhViewer indices (00000001.jpg), open via local-dir!
                val hasStandardIndexedImage = SpiderDen.findImageFile(folder, 0) != null
                if (!hasStandardIndexedImage && imageFiles.isNotEmpty()) {
                    this.archiveUri = encodeSyncUriForOrigin(origin, isArchive = false, relativeSegments = relativeSegments)
                }
            }
            toAdd.add(info)
            if (!info.archiveUri.isNullOrBlank()) {
                existingByArchiveUri[info.archiveUri] = info
            }
            return CandidateOutcome.ADDED
        }

        // Case B: Plain local / Mihon-style folder (either in DownloadLocation or Custom SAF Folder)
        val syncUri = encodeSyncUriForOrigin(origin, isArchive = false, relativeSegments = relativeSegments)
        val localDetails = readMihonDetails(folder) ?: parentSeriesDetails
        val displayTitle = when {
            parentSeriesName != null -> "$parentSeriesName - ${localDetails?.title?.takeIf { it != parentSeriesName } ?: folderName}"
            localDetails?.title != null -> localDetails.title
            parsedEhName != null -> parsedEhName.title
            else -> folderName
        }

        val existingByUri = existingByArchiveUri[syncUri]
        val localGid = FolderSyncMetadataParser.deterministicLocalGid(syncUri)
        val existingByGid = existingByUri ?: downloadManager.getDownloadInfo(localGid)
        if (existingByGid != null) {
            var changed = false
            if (existingByGid.pages != imageFiles.size) {
                existingByGid.pages = imageFiles.size
                changed = true
            }
            if (existingByGid.archiveUri != syncUri) {
                existingByGid.archiveUri = syncUri
                changed = true
            }
            if (changed) {
                EhDB.putDownloadInfo(existingByGid)
                return CandidateOutcome.UPDATED
            }
            return CandidateOutcome.SKIPPED
        }

        val info = DownloadInfo().apply {
            this.gid = localGid
            this.token = LOCAL_TOKEN
            this.title = displayTitle
            this.titleJpn = displayTitle
            this.thumb = LOCAL_THUMB
            this.category = EhUtils.UNKNOWN
            this.posted = ""
            this.uploader = localDetails?.displayCreator ?: LOCAL_UPLOADER
            this.rating = 5.0f
            this.pages = imageFiles.size
            this.state = DownloadInfo.STATE_FINISH
            this.time = folder.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()
            this.label = null
            this.archiveUri = syncUri
        }
        toAdd.add(info)
        existingByArchiveUri[syncUri] = info
        return CandidateOutcome.ADDED
    }

    private fun inspectArchiveCandidate(
        archiveFile: UniFile,
        origin: RootOrigin,
        relativeSegments: List<String>,
        parentSeriesName: String?,
        downloadManager: DownloadManager,
        existingByArchiveUri: MutableMap<String, DownloadInfo>,
        toAdd: MutableList<DownloadInfo>
    ): CandidateOutcome {
        val fileName = archiveFile.name ?: return CandidateOutcome.NOT_A_GALLERY
        val syncUri = encodeSyncUriForOrigin(origin, isArchive = true, relativeSegments = relativeSegments)
        val existing = existingByArchiveUri[syncUri]
        val localGid = FolderSyncMetadataParser.deterministicLocalGid(syncUri)
        if (existing != null || downloadManager.containDownloadInfo(localGid)) {
            return CandidateOutcome.SKIPPED
        }

        val baseTitle = FolderSyncMetadataParser.stripArchiveExtension(fileName)
        val displayTitle = if (parentSeriesName != null) "$parentSeriesName - $baseTitle" else baseTitle

        val info = DownloadInfo().apply {
            this.gid = localGid
            this.token = LOCAL_TOKEN
            this.title = displayTitle
            this.titleJpn = displayTitle
            this.thumb = LOCAL_THUMB
            this.category = EhUtils.UNKNOWN
            this.posted = ""
            this.uploader = LOCAL_ARCHIVE_UPLOADER
            this.rating = 5.0f
            this.pages = 0
            this.state = DownloadInfo.STATE_FINISH
            this.time = archiveFile.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()
            this.label = null
            this.archiveUri = syncUri
        }
        toAdd.add(info)
        existingByArchiveUri[syncUri] = info
        return CandidateOutcome.ADDED
    }

    private fun encodeSyncUriForOrigin(
        origin: RootOrigin,
        isArchive: Boolean,
        relativeSegments: List<String>
    ): String {
        return when (origin) {
            is RootOrigin.FileSystem -> {
                var target = origin.rootFile
                for (segment in relativeSegments) {
                    target = File(target, segment)
                }
                FolderSyncMetadataParser.encodeFileSyncUri(isArchive, target.absolutePath)
            }
            is RootOrigin.SafTree -> {
                FolderSyncMetadataParser.encodeSafSyncUri(isArchive, origin.rootTreeUri, relativeSegments)
            }
        }
    }

    private fun readSpiderInfoSafely(file: UniFile): SpiderInfo? {
        return try {
            SpiderInfo.readHeader(file) ?: SpiderInfo.readCborHeader(file)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse .ehviewer header: ${file.uri}", e)
            null
        }
    }

    private fun readMihonDetails(folder: UniFile): FolderSyncMetadataParser.MihonDetails? {
        val detailsFile = folder.findFile("details.json") ?: return null
        if (detailsFile.isDirectory) return null
        return try {
            detailsFile.openInputStream().use { input ->
                val raw = input.readBytes().toString(StandardCharsets.UTF_8)
                FolderSyncMetadataParser.parseMihonDetailsJson(raw)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to read details.json in ${folder.name}", e)
            null
        }
    }

    private fun findMissingEntryGids(
        context: Context,
        downloadManager: DownloadManager,
        checkNativeDownloads: Boolean
    ): List<Long> {
        val missing = ArrayList<Long>()
        val snapshot = ArrayList(downloadManager.allDownloadInfoList)
        for (info in snapshot) {
            val rawUri = info.archiveUri
            if (FolderSyncMetadataParser.isSyncedLocalEntry(rawUri)) {
                val resolved = FolderSyncMetadataParser.resolveSyncUniFile(context, rawUri)
                if (resolved == null || !resolved.exists()) {
                    missing.add(info.gid)
                }
            } else if (checkNativeDownloads && rawUri.isNullOrBlank() && info.state == DownloadInfo.STATE_FINISH) {
                val dir = SpiderDen.getExistingGalleryDownloadDir(info)
                if (dir == null || !dir.exists() || !dir.isDirectory) {
                    missing.add(info.gid)
                }
            }
        }
        return missing
    }

    /**
     * Decodes a scaled cover thumbnail for a synced `local-dir:` or `local-archive:` entry.
     * Prefers Mihon `cover.jpg` / `.thumb` / first natural-sorted image.
     */
    @JvmStatic
    fun decodeSyncedThumbnail(context: Context, info: DownloadInfo): Bitmap? {
        val rawUri = info.archiveUri ?: return null
        val target = FolderSyncMetadataParser.resolveSyncUniFile(context, rawUri) ?: return null

        if (FolderSyncMetadataParser.isSyncedLocalDir(rawUri)) {
            if (!target.isDirectory) return null
            val files = target.listFiles() ?: return null
            val sortedNames = files
                .filter { !it.isDirectory && !it.name.isNullOrBlank() }
                .map { it.name!! }
                .sortedWith(NaturalComparator())
            val coverName = FolderSyncMetadataParser.pickCoverFilename(sortedNames) ?: return null
            val coverFile = files.firstOrNull { it.name == coverName } ?: return null
            return decodeSampledBitmap(coverFile)
        }

        if (FolderSyncMetadataParser.isSyncedLocalArchive(rawUri)) {
            return decodeArchiveCoverBitmap(target)
        }

        return null
    }

    private fun decodeSampledBitmap(file: UniFile): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            file.openInputStream().use { BitmapFactory.decodeStream(it, null, bounds) }
            val targetSize = 180
            var sampleSize = 1
            if (bounds.outHeight > targetSize || bounds.outWidth > targetSize) {
                val halfH = bounds.outHeight / 2
                val halfW = bounds.outWidth / 2
                while ((halfH / sampleSize) >= targetSize && (halfW / sampleSize) >= targetSize) {
                    sampleSize *= 2
                }
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            file.openInputStream().use { BitmapFactory.decodeStream(it, null, decodeOpts) }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to decode thumbnail from ${file.uri}", e)
            null
        }
    }

    private fun decodeArchiveCoverBitmap(archiveFile: UniFile): Bitmap? {
        var uraf: com.hippo.unifile.UniRandomAccessFile? = null
        var archive: A7ZipArchive? = null
        return try {
            uraf = archiveFile.createRandomAccessFile("r")
            archive = A7ZipArchive.create(uraf)
            val entries = archive.archiveEntries
                .filter { entry -> FolderSyncMetadataParser.isImageFilename(entry.path.substringAfterLast('/')) }
                .sortedWith { a, b -> NaturalComparator().compare(a.path, b.path) }
            val first = entries.firstOrNull() ?: return null
            val baos = java.io.ByteArrayOutputStream()
            first.extract(baos)
            val rawBytes = baos.toByteArray()
            if (rawBytes.isEmpty()) return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
            var sampleSize = 1
            val targetSize = 180
            while ((bounds.outHeight / 2) / sampleSize >= targetSize &&
                (bounds.outWidth / 2) / sampleSize >= targetSize
            ) {
                sampleSize *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, opts)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to decode archive cover from ${archiveFile.uri}", e)
            null
        } finally {
            try { archive?.close() } catch (_: Throwable) {}
            try { uraf?.close() } catch (_: Throwable) {}
        }
    }
}
