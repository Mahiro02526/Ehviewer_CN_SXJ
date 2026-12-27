package com.hippo.ehviewer.enhancements.source.nhentai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.ImageView
import com.hippo.ehviewer.Settings
import com.hippo.unifile.UniFile
import java.io.File
import java.io.FileInputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Isolated offline downloader for nhentai.net galleries.
 *
 * Writes sequentially numbered pages (`0001.jpg`, `0002.png`, ...) + `nhentai_meta.json`
 * into `<DownloadLocation>/KomaFlow_nhentai/<id> - <title>/` (with automatic fallback to
 * app external files dir), keeping nhentai offline storage cleanly separated from EH's
 * `gid`-keyed SQLite database while remaining auto-discoverable by Scan & Sync Folders.
 */
class NhentaiDownloadManager private constructor(context: Context) {

    interface Listener {
        fun onDownloadUpdated(entry: NhentaiDownloadEntry)
        fun onDownloadRemoved(galleryId: Long)
    }

    private val appContext: Context = context.applicationContext
    private val store: NhentaiLibraryStore = NhentaiLibraryStore.getInstance(appContext)
    private val client: NhentaiClient = NhentaiClient(appContext)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val galleryExecutor: ExecutorService = Executors.newFixedThreadPool(2)
    private val activeJobs = ConcurrentHashMap<Long, ActiveJob>()
    private val listeners = CopyOnWriteArrayList<Listener>()

    private class ActiveJob(
        val cancelled: AtomicBoolean = AtomicBoolean(false),
        @Volatile var future: Future<*>? = null
    )

    fun addListener(listener: Listener) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun getDownload(galleryId: Long): NhentaiDownloadEntry? = store.getDownload(galleryId)

    fun getDownloads(): List<NhentaiDownloadEntry> = store.getDownloads()

    fun isDownloading(galleryId: Long): Boolean = activeJobs.containsKey(galleryId)

    fun enqueueDownload(detail: NhentaiGalleryDetail) {
        if (detail.pages.isEmpty()) return
        if (activeJobs.containsKey(detail.id)) return

        val now = System.currentTimeMillis()
        val targetDir = resolveOrCreateGalleryDir(detail)
        if (targetDir == null) {
            val failed = NhentaiDownloadEntry(
                id = detail.id,
                mediaId = detail.mediaId,
                title = detail.displayTitle,
                thumbUrl = detail.thumbUrl.ifBlank { detail.coverUrl },
                languageCode = detail.languageCode,
                localDirUri = "",
                totalPages = detail.numPages,
                downloadedPages = 0,
                status = NhentaiDownloadStatus.FAILED,
                error = "Unable to create download directory",
                createdAtMs = store.getDownload(detail.id)?.createdAtMs ?: now,
                updatedAtMs = now
            )
            store.upsertDownload(failed)
            notifyUpdated(failed)
            return
        }

        // Write metadata JSON so this gallery is 100% browsable and readable offline
        writeMetadataFile(targetDir, detail)

        val initialEntry = NhentaiDownloadEntry(
            id = detail.id,
            mediaId = detail.mediaId,
            title = detail.displayTitle,
            thumbUrl = detail.thumbUrl.ifBlank { detail.coverUrl },
            languageCode = detail.languageCode,
            localDirUri = targetDir.uri.toString(),
            totalPages = detail.numPages,
            downloadedPages = countExistingPages(targetDir, detail.numPages),
            status = NhentaiDownloadStatus.QUEUED,
            error = null,
            createdAtMs = store.getDownload(detail.id)?.createdAtMs ?: now,
            updatedAtMs = now
        )
        store.upsertDownload(initialEntry)
        notifyUpdated(initialEntry)

        val job = ActiveJob()
        activeJobs[detail.id] = job
        job.future = galleryExecutor.submit {
            runDownloadJob(detail, targetDir, initialEntry, job)
        }
    }

    fun cancelDownload(galleryId: Long) {
        val job = activeJobs.remove(galleryId)
        if (job != null) {
            job.cancelled.set(true)
            job.future?.cancel(true)
        }
        val existing = store.getDownload(galleryId) ?: return
        if (existing.status == NhentaiDownloadStatus.QUEUED || existing.status == NhentaiDownloadStatus.DOWNLOADING) {
            val updated = existing.copy(
                status = NhentaiDownloadStatus.CANCELLED,
                updatedAtMs = System.currentTimeMillis()
            )
            store.upsertDownload(updated)
            notifyUpdated(updated)
        }
    }

    fun deleteDownload(galleryId: Long, deleteFiles: Boolean) {
        cancelDownload(galleryId)
        val existing = store.getDownload(galleryId)
        if (deleteFiles && existing != null && existing.localDirUri.isNotBlank()) {
            galleryExecutor.execute {
                try {
                    resolveUniDir(existing.localDirUri)?.delete()
                } catch (_: Throwable) {
                }
            }
        }
        store.removeDownload(galleryId)
        mainHandler.post {
            for (l in listeners) {
                l.onDownloadRemoved(galleryId)
            }
        }
    }

    /**
     * Loads full [NhentaiGalleryDetail] from an offline download folder (`nhentai_meta.json`),
     * enabling 100% offline detail viewing and reading without network access.
     */
    fun loadOfflineDetail(galleryId: Long): NhentaiGalleryDetail? {
        val entry = store.getDownload(galleryId) ?: return null
        val dir = resolveUniDir(entry.localDirUri) ?: return null
        val metaFile = dir.findFile(NhentaiLibraryStore.META_FILENAME) ?: return null
        return try {
            val json = metaFile.openInputStream().use { it.readBytes().toString(Charsets.UTF_8) }
            NhentaiParser.deserializeDetail(json)
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Returns the locally downloaded page [UniFile] if it already exists on disk.
     */
    fun findLocalPageUniFile(galleryId: Long, pageIndexZeroBased: Int): UniFile? {
        val entry = store.getDownload(galleryId) ?: return null
        if (entry.localDirUri.isBlank()) return null
        val dir = resolveUniDir(entry.localDirUri) ?: return null
        val prefix = NhentaiLibraryStore.pageFilenamePrefix(pageIndexZeroBased)
        val exts = arrayOf("jpg", "jpeg", "png", "webp", "gif")
        for (ext in exts) {
            val candidate = dir.findFile(prefix + ext)
            if (candidate != null && candidate.isFile && candidate.length() > 0L) {
                return candidate
            }
        }
        return null
    }

    fun loadOfflineCoverInto(entry: NhentaiDownloadEntry, imageView: ImageView) {
        val tag = "offline_cover_${entry.id}"
        imageView.tag = tag
        imageView.setImageDrawable(null)
        galleryExecutor.execute {
            val localFile = findLocalPageUniFile(entry.id, 0)
            if (localFile != null) {
                try {
                    val bytes = localFile.openInputStream().use { it.readBytes() }
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    var sample = 1
                    while (opts.outWidth / sample > 480 || opts.outHeight / sample > 720) {
                        sample *= 2
                    }
                    val bmp: Bitmap? = BitmapFactory.decodeByteArray(
                        bytes,
                        0,
                        bytes.size,
                        BitmapFactory.Options().apply { inSampleSize = sample }
                    )
                    if (bmp != null) {
                        mainHandler.post {
                            if (imageView.tag == tag) {
                                imageView.setImageBitmap(bmp)
                            }
                        }
                        return@execute
                    }
                } catch (_: Throwable) {
                }
            }
            // Fallback to online thumbnail if page 1 isn't downloaded yet
            if (entry.thumbUrl.isNotBlank()) {
                mainHandler.post {
                    if (imageView.tag == tag) {
                        NhentaiClient.loadThumb(client, imageView, entry.thumbUrl)
                    }
                }
            }
        }
    }

    private fun runDownloadJob(
        detail: NhentaiGalleryDetail,
        targetDir: UniFile,
        initialEntry: NhentaiDownloadEntry,
        job: ActiveJob
    ) {
        val pagePool = Executors.newFixedThreadPool(3)
        val completedCount = AtomicInteger(0)
        val firstError = AtomicReference<String?>(null)
        var currentEntry = initialEntry.copy(
            status = NhentaiDownloadStatus.DOWNLOADING,
            updatedAtMs = System.currentTimeMillis()
        )
        store.upsertDownload(currentEntry)
        notifyUpdated(currentEntry)

        val readerCacheDir = File(File(appContext.cacheDir, "nhentai_pages"), detail.id.toString())

        try {
            val futures = ArrayList<Future<*>>(detail.pages.size)
            for (index in detail.pages.indices) {
                futures.add(pagePool.submit {
                    if (job.cancelled.get() || Thread.currentThread().isInterrupted) return@submit
                    val existingLocal = findExistingPageInDir(targetDir, index)
                    if (existingLocal != null) {
                        val done = completedCount.incrementAndGet()
                        updateProgress(currentEntry, done)
                        return@submit
                    }

                    // Reuse already-cached reader page if available to save bandwidth
                    val readerCached = findReaderCachedFile(readerCacheDir, index)
                    if (readerCached != null && readerCached.length() > 0L) {
                        val ext = readerCached.extension.ifBlank { detail.pages[index].extension }
                        val destName = String.format(Locale.US, "%04d.%s", index + 1, ext)
                        val dest = targetDir.createFile(destName)
                        if (dest != null) {
                            try {
                                FileInputStream(readerCached).use { input ->
                                    dest.openOutputStream().use { out ->
                                        input.copyTo(out)
                                        out.flush()
                                    }
                                }
                                val done = completedCount.incrementAndGet()
                                updateProgress(currentEntry, done)
                                return@submit
                            } catch (_: Throwable) {
                                dest.delete()
                            }
                        }
                    }

                    try {
                        val spec = detail.pages[index]
                        val candidates = NhentaiParser.buildPageImageCandidates(detail.mediaId, spec)
                        val (bytes, ext) = client.downloadImageBytes(candidates)
                        if (job.cancelled.get() || Thread.currentThread().isInterrupted) return@submit
                        val safeExt = ext.takeIf { it in setOf("jpg", "jpeg", "png", "gif", "webp") } ?: spec.extension
                        val destName = String.format(Locale.US, "%04d.%s", index + 1, safeExt)
                        val dest = targetDir.findFile(destName) ?: targetDir.createFile(destName)
                            ?: throw java.io.IOException("Failed to create $destName")
                        dest.openOutputStream().use { out ->
                            out.write(bytes)
                            out.flush()
                        }
                        val done = completedCount.incrementAndGet()
                        updateProgress(currentEntry, done)
                    } catch (cf: NhentaiCloudflareException) {
                        firstError.compareAndSet(null, cf.message ?: "Cloudflare verification required")
                        job.cancelled.set(true)
                    } catch (e: Throwable) {
                        firstError.compareAndSet(null, e.message ?: "Download failed on page ${index + 1}")
                    }
                })
            }

            for (f in futures) {
                try {
                    f.get()
                } catch (_: Throwable) {
                }
            }

            val finalDone = completedCount.get()
            val finalEntry = when {
                job.cancelled.get() && firstError.get() == null -> currentEntry.copy(
                    downloadedPages = finalDone,
                    status = NhentaiDownloadStatus.CANCELLED,
                    updatedAtMs = System.currentTimeMillis()
                )
                finalDone >= detail.numPages && firstError.get() == null -> currentEntry.copy(
                    downloadedPages = detail.numPages,
                    status = NhentaiDownloadStatus.COMPLETED,
                    error = null,
                    updatedAtMs = System.currentTimeMillis()
                )
                else -> currentEntry.copy(
                    downloadedPages = finalDone,
                    status = NhentaiDownloadStatus.FAILED,
                    error = firstError.get() ?: "Incomplete download ($finalDone/${detail.numPages})",
                    updatedAtMs = System.currentTimeMillis()
                )
            }
            store.upsertDownload(finalEntry)
            notifyUpdated(finalEntry)
        } finally {
            pagePool.shutdownNow()
            activeJobs.remove(detail.id)
        }
    }

    private fun updateProgress(base: NhentaiDownloadEntry, donePages: Int) {
        val updated = base.copy(
            downloadedPages = donePages,
            status = NhentaiDownloadStatus.DOWNLOADING,
            updatedAtMs = System.currentTimeMillis()
        )
        store.upsertDownload(updated)
        notifyUpdated(updated)
    }

    private fun notifyUpdated(entry: NhentaiDownloadEntry) {
        mainHandler.post {
            for (l in listeners) {
                l.onDownloadUpdated(entry)
            }
        }
    }

    private fun resolveOrCreateGalleryDir(detail: NhentaiGalleryDetail): UniFile? {
        // Reuse existing directory if retrying
        store.getDownload(detail.id)?.localDirUri?.takeIf { it.isNotBlank() }?.let { uriStr ->
            val existing = resolveUniDir(uriStr)
            if (existing != null && existing.exists() && existing.isDirectory && existing.canWrite()) {
                return existing
            }
        }

        val folderName = NhentaiLibraryStore.sanitizeFolderName(detail.id, detail.displayTitle)
        val ehDownloadRoot = try {
            Settings.getDownloadLocation()
        } catch (_: Throwable) {
            null
        }
        if (ehDownloadRoot != null && ehDownloadRoot.exists() && ehDownloadRoot.isDirectory && ehDownloadRoot.canWrite()) {
            val nhRoot = ehDownloadRoot.findFile(NhentaiLibraryStore.OFFLINE_ROOT_SUBDIR)
                ?: ehDownloadRoot.createDirectory(NhentaiLibraryStore.OFFLINE_ROOT_SUBDIR)
            if (nhRoot != null && nhRoot.isDirectory) {
                val galleryDir = nhRoot.findFile(folderName) ?: nhRoot.createDirectory(folderName)
                if (galleryDir != null && galleryDir.isDirectory && galleryDir.canWrite()) {
                    return galleryDir
                }
            }
        }

        // Fallback to app-specific external files dir (always writable on Android 10-15)
        val fallbackBase = appContext.getExternalFilesDir(NhentaiLibraryStore.OFFLINE_ROOT_SUBDIR)
            ?: File(appContext.filesDir, NhentaiLibraryStore.OFFLINE_ROOT_SUBDIR)
        val fallbackDir = File(fallbackBase, folderName).apply { mkdirs() }
        return if (fallbackDir.isDirectory) UniFile.fromFile(fallbackDir) else null
    }

    private fun resolveUniDir(uriString: String): UniFile? {
        if (uriString.isBlank()) return null
        val uri = try {
            Uri.parse(uriString)
        } catch (_: Throwable) {
            return null
        }
        return if ("file".equals(uri.scheme, ignoreCase = true)) {
            UniFile.fromUri(appContext, uri)
        } else {
            UniFile.fromTreeUri(appContext, uri) ?: UniFile.fromUri(appContext, uri)
        }
    }

    private fun writeMetadataFile(dir: UniFile, detail: NhentaiGalleryDetail) {
        try {
            val json = NhentaiParser.serializeDetail(detail)
            val meta = dir.findFile(NhentaiLibraryStore.META_FILENAME)
                ?: dir.createFile(NhentaiLibraryStore.META_FILENAME)
                ?: return
            meta.openOutputStream().use { out ->
                out.write(json.toByteArray(Charsets.UTF_8))
                out.flush()
            }
        } catch (_: Throwable) {
        }
    }

    private fun countExistingPages(dir: UniFile, totalPages: Int): Int {
        var count = 0
        for (i in 0 until totalPages) {
            if (findExistingPageInDir(dir, i) != null) count++
        }
        return count
    }

    private fun findExistingPageInDir(dir: UniFile, pageIndexZeroBased: Int): UniFile? {
        val prefix = NhentaiLibraryStore.pageFilenamePrefix(pageIndexZeroBased)
        val exts = arrayOf("jpg", "jpeg", "png", "webp", "gif")
        for (ext in exts) {
            val f = dir.findFile(prefix + ext)
            if (f != null && f.isFile && f.length() > 0L) return f
        }
        return null
    }

    private fun findReaderCachedFile(readerCacheDir: File, index: Int): File? {
        if (!readerCacheDir.isDirectory) return null
        val prefix = String.format(Locale.US, "p_%04d.", index + 1)
        return readerCacheDir.listFiles()?.firstOrNull { it.isFile && it.name.startsWith(prefix) && it.length() > 0L }
    }

    companion object {
        @Volatile
        private var instance: NhentaiDownloadManager? = null

        @JvmStatic
        fun getInstance(context: Context): NhentaiDownloadManager {
            return instance ?: synchronized(this) {
                instance ?: NhentaiDownloadManager(context.applicationContext).also { instance = it }
            }
        }
    }
}
