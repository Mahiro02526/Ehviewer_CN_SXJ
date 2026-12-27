package com.hippo.ehviewer.enhancements.source.nhentai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.widget.ImageView
import com.hippo.ehviewer.EhApplication
import com.hippo.ehviewer.enhancements.EnhancementSettings
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * HTTP client & thumbnail loader for nhentai.net.
 *
 * Uses Android's WebView CookieManager + matching persisted WebView User-Agent so that
 * once the user completes any Cloudflare verification inside [NhentaiWebViewActivity],
 * native OkHttp API and CDN requests succeed seamlessly.
 */
class NhentaiClient(context: Context) {

    private val appContext: Context = context.applicationContext
    private val httpClient: OkHttpClient = EhApplication.getOkHttpClient(appContext)
        .newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    fun resolveUserAgent(): String {
        val persisted = EnhancementSettings.getNhentaiUserAgent(appContext)
        if (!persisted.isNullOrBlank()) return persisted
        return try {
            WebSettings.getDefaultUserAgent(appContext)
        } catch (_: Throwable) {
            "Mozilla/5.0 (Linux; Android 15; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        }
    }

    private fun readCookies(url: String): String? {
        return try {
            CookieManager.getInstance().getCookie(url)
                ?: CookieManager.getInstance().getCookie(NhentaiParser.BASE_URL)
        } catch (_: Throwable) {
            null
        }
    }

    private fun buildRequest(url: String, accept: String): Request {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", resolveUserAgent())
            .header("Accept", accept)
            .header("Accept-Language", "en-US,en;q=0.9")
            .header("Referer", "${NhentaiParser.BASE_URL}/")
        val cookie = readCookies(url)
        if (!cookie.isNullOrBlank()) {
            builder.header("Cookie", cookie)
        }
        return builder.build()
    }

    @Throws(IOException::class)
    fun fetchList(query: String?, sort: NhentaiSort, page: Int): NhentaiListResult {
        val safePage = page.coerceAtLeast(1)
        val trimmedQuery = query?.trim().orEmpty()

        val candidates: List<Pair<String, Boolean>> = if (trimmedQuery.isEmpty()) {
            when (sort) {
                NhentaiSort.RECENT -> listOf(
                    "${NhentaiParser.BASE_URL}/api/galleries/all?page=$safePage" to true,
                    "${NhentaiParser.BASE_URL}/api/v2/galleries?page=$safePage" to true,
                    "${NhentaiParser.BASE_URL}/?page=$safePage" to false
                )
                else -> listOf(
                    "${NhentaiParser.BASE_URL}/api/galleries/search?query=*&sort=${sort.apiValue}&page=$safePage" to true,
                    "${NhentaiParser.BASE_URL}/api/v2/galleries/search?query=*&sort=${sort.apiValue}&page=$safePage" to true,
                    "${NhentaiParser.BASE_URL}/search/?q=*&sort=${sort.apiValue}&page=$safePage" to false
                )
            }
        } else {
            val encoded = URLEncoder.encode(trimmedQuery, "UTF-8")
            val sortParam = if (sort == NhentaiSort.RECENT) "" else "&sort=${sort.apiValue}"
            listOf(
                "${NhentaiParser.BASE_URL}/api/galleries/search?query=$encoded$sortParam&page=$safePage" to true,
                "${NhentaiParser.BASE_URL}/api/v2/galleries/search?query=$encoded$sortParam&page=$safePage" to true,
                "${NhentaiParser.BASE_URL}/search/?q=$encoded$sortParam&page=$safePage" to false
            )
        }

        var lastError: IOException? = null
        for ((url, expectJson) in candidates) {
            try {
                val body = executeTextRequest(
                    url = url,
                    accept = if (expectJson) "application/json, text/plain, */*" else "text/html,application/xhtml+xml,*/*;q=0.9"
                )
                return if (expectJson && body.trimStart().startsWith("{")) {
                    NhentaiParser.parseGalleryListJson(body, safePage)
                } else {
                    NhentaiParser.parseGalleryListHtml(body, safePage)
                }
            } catch (cf: NhentaiCloudflareException) {
                throw cf
            } catch (e: IOException) {
                lastError = e
            }
        }
        throw lastError ?: IOException("Failed to load nhentai gallery list")
    }

    @Throws(IOException::class)
    fun fetchDetail(galleryId: Long): NhentaiGalleryDetail {
        val candidates = listOf(
            "${NhentaiParser.BASE_URL}/api/gallery/$galleryId" to true,
            "${NhentaiParser.BASE_URL}/api/v2/galleries/$galleryId" to true,
            "${NhentaiParser.BASE_URL}/g/$galleryId/" to false
        )

        var lastError: IOException? = null
        for ((url, expectJson) in candidates) {
            try {
                val body = executeTextRequest(
                    url = url,
                    accept = if (expectJson) "application/json, text/plain, */*" else "text/html,application/xhtml+xml,*/*;q=0.9"
                )
                if (expectJson && body.trimStart().startsWith("{")) {
                    return NhentaiParser.parseGalleryDetailJson(body)
                } else {
                    val parsed = NhentaiParser.parseGalleryDetailHtml(body)
                    if (parsed != null) return parsed
                }
            } catch (cf: NhentaiCloudflareException) {
                throw cf
            } catch (e: IOException) {
                lastError = e
            }
        }
        throw lastError ?: IOException("Gallery #$galleryId not found")
    }

    @Throws(IOException::class)
    fun downloadImageBytes(candidateUrls: List<String>, onProgress: ((Float) -> Unit)? = null): Pair<ByteArray, String> {
        var lastError: IOException? = null
        for (url in candidateUrls) {
            val request = buildRequest(url, "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
            try {
                httpClient.newCall(request).execute().use { response ->
                    val statusCode = response.code()
                    if (statusCode == 403 || statusCode == 503) {
                        val cfHeader = response.header("cf-mitigated")
                        val peek = response.peekBody(2048).string()
                        if (NhentaiParser.isCloudflareChallenge(statusCode, cfHeader, peek)) {
                            throw NhentaiCloudflareException(url, statusCode)
                        }
                    }
                    if (!response.isSuccessful) {
                        lastError = IOException("HTTP $statusCode for $url")
                        return@use
                    }
                    val contentType = response.header("Content-Type").orEmpty().lowercase()
                    if (contentType.contains("text/html")) {
                        val peek = response.peekBody(2048).string()
                        if (NhentaiParser.isCloudflareChallenge(403, response.header("cf-mitigated"), peek)) {
                            throw NhentaiCloudflareException(url, 403)
                        }
                        lastError = IOException("Unexpected HTML response for image $url")
                        return@use
                    }
                    val body = response.body() ?: throw IOException("Empty response body")
                    val total = body.contentLength()
                    val bytes = if (onProgress != null && total > 0L) {
                        val out = java.io.ByteArrayOutputStream(total.toInt().coerceAtMost(2 * 1024 * 1024))
                        val buf = ByteArray(16 * 1024)
                        var readTotal = 0L
                        var n: Int
                        body.byteStream().use { input ->
                            while (input.read(buf).also { n = it } != -1) {
                                out.write(buf, 0, n)
                                readTotal += n
                                onProgress((readTotal.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                            }
                        }
                        out.toByteArray()
                    } else {
                        body.bytes()
                    }
                    if (bytes.isEmpty()) {
                        lastError = IOException("Empty image bytes from $url")
                        return@use
                    }
                    val ext = url.substringAfterLast('.', "jpg").substringBefore('?').lowercase()
                    return bytes to ext
                }
            } catch (cf: NhentaiCloudflareException) {
                throw cf
            } catch (e: IOException) {
                lastError = e
            }
        }
        throw lastError ?: IOException("Failed to download image from nhentai CDN")
    }

    @Throws(IOException::class)
    private fun executeTextRequest(url: String, accept: String): String {
        val request = buildRequest(url, accept)
        httpClient.newCall(request).execute().use { response: Response ->
            val code = response.code()
            val cfHeader = response.header("cf-mitigated")
            val body = response.body()?.string().orEmpty()
            if (NhentaiParser.isCloudflareChallenge(code, cfHeader, body.take(4096))) {
                throw NhentaiCloudflareException(url, code)
            }
            if (!response.isSuccessful) {
                throw IOException("HTTP $code for $url")
            }
            return body
        }
    }

    companion object {
        private val mainHandler = Handler(Looper.getMainLooper())
        private val thumbExecutor = Executors.newFixedThreadPool(4)
        private val thumbMemoryCache: LruCache<String, Bitmap> = object : LruCache<String, Bitmap>(
            (Runtime.getRuntime().maxMemory() / 1024L / 16L).toInt().coerceIn(4096, 24576)
        ) {
            override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
        }

        fun loadThumb(client: NhentaiClient, imageView: ImageView, thumbUrl: String) {
            imageView.tag = thumbUrl
            if (thumbUrl.isBlank()) {
                imageView.setImageDrawable(null)
                return
            }
            val cached = thumbMemoryCache.get(thumbUrl)
            if (cached != null && !cached.isRecycled) {
                imageView.setImageBitmap(cached)
                return
            }
            imageView.setImageDrawable(null)
            thumbExecutor.execute {
                try {
                    val candidates = NhentaiParser.buildThumbCandidates(thumbUrl)
                    val (bytes, _) = client.downloadImageBytes(candidates)
                    val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    var sample = 1
                    while (opts.outWidth / sample > 640 || opts.outHeight / sample > 960) {
                        sample *= 2
                    }
                    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
                    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
                    if (bmp != null) {
                        thumbMemoryCache.put(thumbUrl, bmp)
                        mainHandler.post {
                            if (imageView.tag == thumbUrl) {
                                imageView.setImageBitmap(bmp)
                            }
                        }
                    }
                } catch (_: Throwable) {
                    // Best-effort thumbnail; leave placeholder
                }
            }
        }
    }
}
