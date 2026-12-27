package com.hippo.ehviewer.enhancements.source.nhentai

import android.content.Context
import android.graphics.ImageDecoder
import android.os.Build
import com.hippo.ehviewer.GetText
import com.hippo.ehviewer.R
import com.hippo.ehviewer.gallery.GalleryProvider2
import com.hippo.lib.glgallery.GalleryProvider
import com.hippo.lib.image.Image
import com.hippo.unifile.UniFile
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * [GalleryProvider2] adapter for nhentai.net galleries.
 *
 * Plugs directly into KomaFlow's Modern Vertical & Paged Readers with concurrent CDN fetching,
 * bounded per-gallery disk cache, animated GIF/WebP support, and individual image saving
 * (which honors the user's configured custom image save location).
 */
class NhentaiGalleryProvider(
    context: Context,
    private val detail: NhentaiGalleryDetail,
    private val initialPage: Int = 0
) : GalleryProvider2() {

    private val appContext: Context = context.applicationContext
    private val client = NhentaiClient(appContext)
    private val libraryStore = NhentaiLibraryStore.getInstance(appContext)
    private val downloadManager = NhentaiDownloadManager.getInstance(appContext)
    private val cacheDir: File = File(File(appContext.cacheDir, "nhentai_pages"), detail.id.toString()).apply {
        mkdirs()
    }
    private val executor: ExecutorService = Executors.newFixedThreadPool(4)
    private val activeTasks = ConcurrentHashMap<Int, Future<*>>()
    @Volatile
    private var stopped = false
    @Volatile
    private var lastReadPage = initialPage.coerceIn(0, (detail.pages.size - 1).coerceAtLeast(0))

    override fun start() {
        super.start()
        stopped = false
        if (detail.pages.isNotEmpty()) {
            libraryStore.recordHistory(detail, lastReadPage)
        }
        notifyDataChanged()
    }

    override fun stop() {
        stopped = true
        for (future in activeTasks.values) {
            future.cancel(true)
        }
        activeTasks.clear()
        executor.shutdownNow()
        super.stop()
    }

    override fun size(): Int = if (detail.pages.isEmpty()) GalleryProvider.STATE_ERROR else detail.pages.size

    override fun getError(): String? = if (detail.pages.isEmpty()) GetText.getString(R.string.error_empty) else null

    override fun getStartPage(): Int = lastReadPage

    override fun putStartPage(page: Int) {
        if (page in detail.pages.indices) {
            lastReadPage = page
            libraryStore.recordHistory(detail, page)
        }
    }

    override fun getImageFilename(index: Int): String =
        String.format(Locale.US, "nh-%d-%04d", detail.id, index + 1)

    override fun onRequest(index: Int) {
        enqueuePageLoad(index, forceRefresh = false)
    }

    override fun onRequestSingle(index: Int) {
        enqueuePageLoad(index, forceRefresh = false)
    }

    override fun onForceRequest(index: Int) {
        enqueuePageLoad(index, forceRefresh = true)
    }

    override fun onCancelRequest(index: Int) {
        activeTasks.remove(index)?.cancel(true)
    }

    override fun save(index: Int, file: UniFile): Boolean {
        val localOffline = downloadManager.findLocalPageUniFile(detail.id, index)
        if (localOffline != null) {
            return try {
                localOffline.openInputStream().use { input ->
                    file.openOutputStream().use { out ->
                        input.copyTo(out)
                        out.flush()
                    }
                }
                true
            } catch (_: IOException) {
                false
            }
        }
        val cached = ensureCachedPageFile(index) ?: return false
        return try {
            FileInputStream(cached).use { input ->
                file.openOutputStream().use { out ->
                    val buf = ByteArray(32 * 1024)
                    var read: Int
                    while (input.read(buf).also { read = it } != -1) {
                        out.write(buf, 0, read)
                    }
                    out.flush()
                }
            }
            true
        } catch (_: IOException) {
            false
        }
    }

    override fun save(index: Int, dir: UniFile, filename: String): UniFile? {
        val localOffline = downloadManager.findLocalPageUniFile(detail.id, index)
        val ext = if (localOffline != null) {
            localOffline.name?.substringAfterLast('.', "")?.ifBlank { null }
                ?: detail.pages.getOrNull(index)?.extension ?: "jpg"
        } else {
            val cached = ensureCachedPageFile(index) ?: return null
            cached.extension.ifBlank { detail.pages.getOrNull(index)?.extension ?: "jpg" }
        }
        val dest = dir.subFile("$filename.$ext") ?: return null
        return if (save(index, dest)) dest else null
    }

    private fun enqueuePageLoad(index: Int, forceRefresh: Boolean) {
        if (stopped || index !in detail.pages.indices) {
            notifyPageFailed(index, GetText.getString(R.string.error_out_of_range))
            return
        }
        if (forceRefresh) {
            activeTasks.remove(index)?.cancel(true)
            findCachedFile(index)?.delete()
        } else if (activeTasks.containsKey(index)) {
            return
        }

        notifyPageWait(index)
        val future = executor.submit {
            try {
                // Offline-first: decode directly from downloaded local gallery folder if present
                if (!forceRefresh) {
                    val offlineFile = downloadManager.findLocalPageUniFile(detail.id, index)
                    if (offlineFile != null) {
                        val offlineImage = decodeUniFile(offlineFile)
                        if (stopped || Thread.currentThread().isInterrupted) {
                            offlineImage?.recycle()
                            return@submit
                        }
                        if (offlineImage != null) {
                            notifyPageSucceed(index, offlineImage)
                            return@submit
                        }
                    }
                }

                val file = ensureCachedPageFile(index, reportProgress = true)
                if (stopped || Thread.currentThread().isInterrupted) return@submit
                if (file == null || !file.exists() || file.length() <= 0L) {
                    notifyPageFailed(index, GetText.getString(R.string.error_reading_failed))
                    return@submit
                }
                val image = FileInputStream(file).use { fis ->
                    Image.decode(fis, false)
                }
                if (stopped || Thread.currentThread().isInterrupted) {
                    image?.recycle()
                    return@submit
                }
                if (image != null) {
                    notifyPageSucceed(index, image)
                } else {
                    file.delete()
                    notifyPageFailed(index, GetText.getString(R.string.error_decoding_failed))
                }
            } catch (cf: NhentaiCloudflareException) {
                if (!stopped) {
                    notifyPageFailed(index, appContext.getString(R.string.enh_nhentai_cloudflare_required))
                }
            } catch (e: Throwable) {
                if (!stopped && !Thread.currentThread().isInterrupted) {
                    notifyPageFailed(index, e.message ?: GetText.getString(R.string.error_reading_failed))
                }
            } finally {
                activeTasks.remove(index)
            }
        }
        activeTasks[index] = future
    }

    private fun decodeUniFile(uniFile: UniFile): Image? {
        return try {
            uniFile.openInputStream().use { input ->
                if (input is FileInputStream) {
                    Image.decode(input, false)
                } else {
                    val bytes = input.readBytes()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        val src = ImageDecoder.createSource(ByteBuffer.wrap(bytes))
                        Image.decode(ImageDecoder.decodeDrawable(src), false)
                    } else {
                        val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        if (bmp != null) Image.create(bmp) else null
                    }
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun findCachedFile(index: Int): File? {
        val prefix = String.format(Locale.US, "p_%04d.", index + 1)
        return cacheDir.listFiles()?.firstOrNull { it.isFile && it.name.startsWith(prefix) && it.length() > 0L }
    }

    private fun ensureCachedPageFile(index: Int, reportProgress: Boolean = false): File? {
        if (index !in detail.pages.indices) return null
        findCachedFile(index)?.let { return it }

        val spec = detail.pages[index]
        val candidates = NhentaiParser.buildPageImageCandidates(detail.mediaId, spec)
        val (bytes, ext) = client.downloadImageBytes(
            candidateUrls = candidates,
            onProgress = if (reportProgress) { p -> if (!stopped) notifyPagePercent(index, p) } else null
        )
        val safeExt = ext.takeIf { it in setOf("jpg", "jpeg", "png", "gif", "webp") } ?: spec.extension
        val tmp = File(cacheDir, String.format(Locale.US, "p_%04d.%s.tmp", index + 1, safeExt))
        val target = File(cacheDir, String.format(Locale.US, "p_%04d.%s", index + 1, safeExt))
        FileOutputStream(tmp).use { it.write(bytes) }
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            tmp.delete()
        }
        return target
    }
}
