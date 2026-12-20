package com.hippo.ehviewer.enhancements.download

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.hippo.ehviewer.AppConfig
import com.hippo.ehviewer.EhApplication
import com.hippo.ehviewer.Settings
import com.hippo.ehviewer.spider.SpiderDen
import com.hippo.unifile.UniFile
import com.hippo.util.IoThreadPoolExecutor
import java.io.File
import java.util.Locale

/**
 * Asynchronous storage & cache breakdown inspector with safe cache-clearing helpers.
 * Uses BeerBelly / SimpleDiskCache APIs for journaled caches and never touches user downloads.
 */
object StorageInspector {

    data class Snapshot(
        val readImageCacheBytes: Long,
        val thumbCacheBytes: Long,
        val httpCacheBytes: Long,
        val tempAndSharedBytes: Long,
        val downloadsBytes: Long
    ) {
        val totalClearableCacheBytes: Long
            get() = readImageCacheBytes + thumbCacheBytes + httpCacheBytes + tempAndSharedBytes
    }

    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }

    @JvmStatic
    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe < 1024L -> "$safe B"
            safe < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
            safe < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", safe / (1024.0 * 1024.0))
            else -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
        }
    }

    @JvmStatic
    fun measureDirectoryBytes(dir: File?): Long {
        if (dir == null || !dir.exists()) return 0L
        if (dir.isFile) return dir.length()
        val stack = ArrayDeque<File>()
        stack.add(dir)
        var total = 0L
        while (stack.isNotEmpty()) {
            val current = stack.removeLast()
            val children = current.listFiles() ?: continue
            for (child in children) {
                if (child.isFile) {
                    total += child.length()
                } else if (child.isDirectory) {
                    stack.add(child)
                }
            }
        }
        return total
    }

    @JvmStatic
    fun deleteDirectoryContents(dir: File?): Long {
        if (dir == null || !dir.isDirectory) return 0L
        var freed = 0L
        val children = dir.listFiles() ?: return 0L
        for (child in children) {
            if (child.isDirectory) {
                freed += deleteDirectoryContents(child)
                child.delete()
            } else if (child.isFile) {
                val len = child.length()
                if (child.delete()) {
                    freed += len
                }
            }
        }
        return freed
    }

    private fun measureUniFileBytes(root: UniFile?): Long {
        if (root == null || !root.exists()) return 0L
        if (root.isFile) return root.length().coerceAtLeast(0L)
        val stack = ArrayDeque<UniFile>()
        stack.add(root)
        var total = 0L
        while (stack.isNotEmpty()) {
            val current = stack.removeLast()
            val children = current.listFiles() ?: continue
            for (child in children) {
                if (child.isFile) {
                    total += child.length().coerceAtLeast(0L)
                } else if (child.isDirectory) {
                    stack.add(child)
                }
            }
        }
        return total
    }

    @JvmStatic
    fun scanAsync(context: Context, onComplete: (Snapshot) -> Unit) {
        val appContext = context.applicationContext
        IoThreadPoolExecutor.instance.execute {
            val cacheDir = appContext.cacheDir
            val readCache = measureDirectoryBytes(File(cacheDir, "image")) +
                measureDirectoryBytes(File(cacheDir, "spider_info"))
            val thumbCache = measureDirectoryBytes(File(cacheDir, "thumb"))
            val httpCache = measureDirectoryBytes(File(cacheDir, "http_cache"))
            val tempShared = measureDirectoryBytes(File(cacheDir, "temp")) +
                measureDirectoryBytes(File(cacheDir, "shared-pages")) +
                measureDirectoryBytes(File(cacheDir, "archiver")) +
                measureDirectoryBytes(AppConfig.getExternalTempDir())

            val downloadLocation = Settings.getDownloadLocation()
            val downloadsBytes = try {
                measureUniFileBytes(downloadLocation)
            } catch (_: Throwable) {
                0L
            }

            val snapshot = Snapshot(
                readImageCacheBytes = readCache,
                thumbCacheBytes = thumbCache,
                httpCacheBytes = httpCache,
                tempAndSharedBytes = tempShared,
                downloadsBytes = downloadsBytes
            )
            mainHandler.post { onComplete(snapshot) }
        }
    }

    @JvmStatic
    fun clearTempAndSharedAsync(context: Context, onDone: () -> Unit) {
        val appContext = context.applicationContext
        IoThreadPoolExecutor.instance.execute {
            val cacheDir = appContext.cacheDir
            deleteDirectoryContents(File(cacheDir, "temp"))
            deleteDirectoryContents(File(cacheDir, "shared-pages"))
            deleteDirectoryContents(File(cacheDir, "archiver"))
            deleteDirectoryContents(AppConfig.getExternalTempDir())
            mainHandler.post(onDone)
        }
    }

    @JvmStatic
    fun clearReadAndThumbCacheAsync(context: Context, onDone: () -> Unit) {
        val appContext = context.applicationContext
        IoThreadPoolExecutor.instance.execute {
            try {
                SpiderDen.clearImageCache()
            } catch (_: Throwable) {
            }
            try {
                EhApplication.getConaco(appContext).beerBelly.clearDisk()
            } catch (_: Throwable) {
            }
            mainHandler.post(onDone)
        }
    }
}
