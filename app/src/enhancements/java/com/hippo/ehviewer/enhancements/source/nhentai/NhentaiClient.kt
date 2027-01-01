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
import okhttp3.Cache
import okhttp3.ConnectionPool
import okhttp3.ConnectionSpec
import okhttp3.Dispatcher
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.dnsoverhttps.DnsOverHttps
import java.io.File
import java.io.IOException
import java.lang.ref.WeakReference
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Optimized HTTP/2 connection stack, nhentai API v2 client, adaptive multi-CDN router,
 * persistent thumbnail disk+memory cache with request deduplication, live node prober,
 * and telemetry tracker for nhentai.net.
 */
class NhentaiClient(context: Context) {

    private val appContext: Context = context.applicationContext
    private val httpClient: OkHttpClient = getSharedHttpClient(appContext)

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

    private fun buildRequest(url: String, accept: String, headOnly: Boolean = false): Request {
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
        if (headOnly) {
            builder.head()
        }
        return builder.build()
    }

    @Throws(IOException::class)
    fun fetchList(
        query: String?,
        sort: NhentaiSort,
        page: Int,
        bypassCache: Boolean = false
    ): NhentaiListResult {
        val safePage = page.coerceAtLeast(1)
        val trimmedQuery = query?.trim().orEmpty()
        val effectiveQuery = NhentaiParser.composeSearchQuery(trimmedQuery, sort)
        val cacheKey = "${effectiveQuery.lowercase()}|${sort.name}|$safePage"
        val now = System.currentTimeMillis()
        if (!bypassCache) {
            listApiCache[cacheKey]?.let { entry ->
                if (now - entry.cachedAtMs <= LIST_CACHE_TTL_MS) {
                    return entry.value
                }
            }
        }

        // Hit official nhentai API v2 FIRST (API v1 returns 403 deprecated), with HTML fallback only if needed.
        val candidates: List<Pair<String, Boolean>> = if (trimmedQuery.isEmpty() && sort == NhentaiSort.RECENT) {
            listOf(
                "${NhentaiParser.BASE_URL}/api/v2/galleries?page=$safePage&per_page=25" to true,
                "${NhentaiParser.BASE_URL}/?page=$safePage" to false
            )
        } else {
            val encoded = URLEncoder.encode(effectiveQuery, "UTF-8")
            val sortParam = "&sort=${sort.apiValue}"
            val htmlSortParam = if (sort == NhentaiSort.RECENT) "" else sortParam
            listOf(
                "${NhentaiParser.BASE_URL}/api/v2/search?query=$encoded$sortParam&page=$safePage" to true,
                "${NhentaiParser.BASE_URL}/search/?q=$encoded$htmlSortParam&page=$safePage" to false
            )
        }

        var lastError: IOException? = null
        for ((url, expectJson) in candidates) {
            try {
                val body = executeTextRequest(
                    url = url,
                    accept = if (expectJson) "application/json, text/plain, */*" else "text/html,application/xhtml+xml,*/*;q=0.9"
                )
                var parsed = if (expectJson && (body.trimStart().startsWith("{") || body.trimStart().startsWith("["))) {
                    NhentaiParser.parseGalleryListJson(body, safePage)
                } else {
                    NhentaiParser.parseGalleryListHtml(body, safePage)
                }
                if (sort.sortByFavoritesLocally && parsed.galleries.size > 1) {
                    parsed = parsed.copy(
                        galleries = parsed.galleries.sortedByDescending { it.numFavorites }
                    )
                }
                listApiCache[cacheKey] = TimedCacheEntry(parsed, System.currentTimeMillis())
                return parsed
            } catch (cf: NhentaiCloudflareException) {
                throw cf
            } catch (e: IOException) {
                lastError = e
            }
        }
        throw lastError ?: IOException("Failed to load nhentai gallery list")
    }

    @Throws(IOException::class)
    fun fetchDetail(galleryId: Long, bypassCache: Boolean = false): NhentaiGalleryDetail {
        val now = System.currentTimeMillis()
        if (!bypassCache) {
            detailApiCache[galleryId]?.let { entry ->
                if (now - entry.cachedAtMs <= DETAIL_CACHE_TTL_MS) {
                    return entry.value
                }
            }
        }

        // Single-roundtrip API v2 detail + initial comments (?include=comments), with HTML fallback
        val candidates = listOf(
            "${NhentaiParser.BASE_URL}/api/v2/galleries/$galleryId?include=comments" to true,
            "${NhentaiParser.BASE_URL}/g/$galleryId/" to false
        )

        var lastError: IOException? = null
        for ((url, expectJson) in candidates) {
            try {
                val body = executeTextRequest(
                    url = url,
                    accept = if (expectJson) "application/json, text/plain, */*" else "text/html,application/xhtml+xml,*/*;q=0.9"
                )
                val parsed = if (expectJson && body.trimStart().startsWith("{")) {
                    NhentaiParser.parseGalleryDetailJson(body)
                } else {
                    NhentaiParser.parseGalleryDetailHtml(body)
                }
                if (parsed != null) {
                    detailApiCache[galleryId] = TimedCacheEntry(parsed, System.currentTimeMillis())
                    return parsed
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
    fun fetchComments(galleryId: Long, page: Int = 1, perPage: Int = 50): NhentaiCommentsResult {
        val safePage = page.coerceAtLeast(1)
        val safePerPage = perPage.coerceIn(1, 50)
        val url = "${NhentaiParser.BASE_URL}/api/v2/galleries/$galleryId/comments?page=$safePage&per_page=$safePerPage"
        val body = executeTextRequest(url = url, accept = "application/json, text/plain, */*")
        return NhentaiParser.parseCommentsJson(body, safePage)
    }

    @Throws(IOException::class)
    fun downloadImageBytes(
        candidateUrls: List<String>,
        isThumb: Boolean = false,
        onProgress: ((Float) -> Unit)? = null
    ): Pair<ByteArray, String> {
        val orderedCandidates = hostRanker.reorderCandidateUrls(candidateUrls, isThumb = isThumb)
        var lastError: IOException? = null
        for (url in orderedCandidates) {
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

    /**
     * Pre-warms DNS and TLS/HTTP2 sockets for origin + fastest image/thumb CDN shards in background.
     */
    fun prewarmConnections() {
        val now = System.currentTimeMillis()
        if (now - lastPrewarmMs < PREWARM_COOLDOWN_MS) return
        lastPrewarmMs = now
        val targets = listOf(
            "nhentai.net",
            hostRanker.rankHosts(NhentaiParser.IMAGE_CDN_HOSTS, now, hostRanker.pinnedImageHost).first(),
            hostRanker.rankHosts(NhentaiParser.THUMB_CDN_HOSTS, now, hostRanker.pinnedThumbHost).first()
        )
        for (host in targets) {
            probeExecutor.execute {
                try {
                    probeHost(host, defaultProbePathForHost(host))
                } catch (_: Throwable) {
                }
            }
        }
    }

    /**
     * Performs a lightweight HEAD latency probe against a single host (origin or CDN shard).
     * Uses nginx-accepted gallery paths so CDN edge returns clean HTTP/2 404 instead of 444 RST_STREAM.
     * Never attempts to solve or bypass Cloudflare challenges; simply measures honest RTT/TLS/TTFB.
     */
    fun probeHost(host: String, path: String = defaultProbePathForHost(host)): Pair<Long, Int> {
        val url = "https://$host$path"
        val startNs = System.nanoTime()
        val request = buildRequest(url, "*/*", headOnly = true)
        return try {
            httpClient.newCall(request).execute().use { resp ->
                val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNs).coerceAtLeast(1L)
                val code = resp.code()
                if (code in 200..499) {
                    hostRanker.recordSuccess(host, elapsedMs, code)
                } else {
                    hostRanker.recordFailure(host, System.currentTimeMillis(), code)
                }
                elapsedMs to code
            }
        } catch (_: Throwable) {
            hostRanker.recordFailure(host, System.currentTimeMillis(), 0)
            -1L to 0
        }
    }

    /**
     * Concurrently races origin + all Image CDN + all Thumb CDN shards to find the fastest route.
     */
    fun raceAllNodes(onNodeCompleted: (host: String, rttMs: Long, httpCode: Int) -> Unit, onAllDone: () -> Unit) {
        val allHosts = buildList {
            add("nhentai.net")
            addAll(NhentaiParser.IMAGE_CDN_HOSTS)
            addAll(NhentaiParser.THUMB_CDN_HOSTS)
        }
        val remaining = java.util.concurrent.atomic.AtomicInteger(allHosts.size)
        for (host in allHosts) {
            probeExecutor.execute {
                val (rtt, code) = probeHost(host, defaultProbePathForHost(host))
                mainHandler.post {
                    onNodeCompleted(host, rtt, code)
                    if (remaining.decrementAndGet() == 0) {
                        onAllDone()
                    }
                }
            }
        }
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

    private data class TimedCacheEntry<T>(val value: T, val cachedAtMs: Long)

    companion object {
        private const val LIST_CACHE_TTL_MS = 60_000L
        private const val DETAIL_CACHE_TTL_MS = 10 * 60_000L
        private const val PREWARM_COOLDOWN_MS = 90_000L
        private const val THUMB_DISK_CACHE_MAX_BYTES = 40L * 1024L * 1024L

        private val mainHandler = Handler(Looper.getMainLooper())
        private val thumbExecutor = Executors.newFixedThreadPool(10)
        private val probeExecutor = Executors.newFixedThreadPool(6)

        val latencyTracker = NetworkLatencyTracker(maxSamples = 60)
        val hostRanker = CdnHostRanker()
        private val dnsCache = SmartNhentaiDns()

        private val listApiCache = ConcurrentHashMap<String, TimedCacheEntry<NhentaiListResult>>()
        private val detailApiCache = ConcurrentHashMap<Long, TimedCacheEntry<NhentaiGalleryDetail>>()
        private val inFlightThumbTargets =
            ConcurrentHashMap<String, CopyOnWriteArrayList<WeakReference<ImageView>>>()

        @Volatile
        private var sharedHttpClient: OkHttpClient? = null
        @Volatile
        private var thumbDiskCacheDir: File? = null
        @Volatile
        private var lastPrewarmMs: Long = 0L
        @Volatile
        private var lastDiskTrimMs: Long = 0L

        private val thumbMemoryCache: LruCache<String, Bitmap> = object : LruCache<String, Bitmap>(
            (Runtime.getRuntime().maxMemory() / 1024L / 12L).toInt().coerceIn(8192, 40960)
        ) {
            override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount / 1024
        }

        private fun getSharedHttpClient(appContext: Context): OkHttpClient {
            return sharedHttpClient ?: synchronized(this) {
                sharedHttpClient ?: run {
                    hostRanker.pinnedImageHost = EnhancementSettings.getNhentaiPinnedImageHost(appContext)
                    hostRanker.pinnedThumbHost = EnhancementSettings.getNhentaiPinnedThumbHost(appContext)
                    dnsCache.configure(appContext, EnhancementSettings.getNhentaiDnsMode(appContext))
                    thumbDiskCacheDir = File(appContext.cacheDir, "nhentai_thumb_cache").apply { mkdirs() }

                    val dispatcher = Dispatcher().apply {
                        maxRequests = 48
                        maxRequestsPerHost = 12
                    }
                    val cacheDir = File(appContext.cacheDir, "nhentai_http_cache")
                    val diskCache = Cache(cacheDir, 12L * 1024L * 1024L)
                    OkHttpClient.Builder()
                        .dispatcher(dispatcher)
                        .connectionPool(ConnectionPool(16, 5, TimeUnit.MINUTES))
                        .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
                        .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.CLEARTEXT))
                        .dns(dnsCache)
                        .proxySelector(EhApplication.getEhProxySelector(appContext))
                        .cache(diskCache)
                        .eventListenerFactory(NhentaiOkHttpEventListener.Factory(latencyTracker, hostRanker))
                        .connectTimeout(8, TimeUnit.SECONDS)
                        .readTimeout(12, TimeUnit.SECONDS)
                        .writeTimeout(10, TimeUnit.SECONDS)
                        .retryOnConnectionFailure(true)
                        .followRedirects(true)
                        .followSslRedirects(true)
                        .build()
                }.also { sharedHttpClient = it }
            }
        }

        private class SmartNhentaiDns(private val ttlMs: Long = 5 * 60_000L) : Dns {
            private data class DnsEntry(val addresses: List<InetAddress>, val cachedAtMs: Long)
            private val cache = ConcurrentHashMap<String, DnsEntry>()
            @Volatile private var mode: Int = EnhancementSettings.NHENTAI_DNS_CLOUDFLARE_DOH
            @Volatile private var dohClient: DnsOverHttps? = null
            @Volatile private var dohBackoffUntilMs: Long = 0L

            fun configure(context: Context, dnsMode: Int) {
                mode = dnsMode
                dohBackoffUntilMs = 0L
                cache.clear()
                dohClient = buildDohResolver(context, dnsMode)
            }

            private fun buildDohResolver(context: Context, dnsMode: Int): DnsOverHttps? {
                if (dnsMode == EnhancementSettings.NHENTAI_DNS_SYSTEM) return null
                return try {
                    val bootstrap = OkHttpClient.Builder()
                        .connectTimeout(3, TimeUnit.SECONDS)
                        .readTimeout(3, TimeUnit.SECONDS)
                        .proxySelector(EhApplication.getEhProxySelector(context))
                        .build()
                    when (dnsMode) {
                        EnhancementSettings.NHENTAI_DNS_GOOGLE_DOH -> DnsOverHttps.Builder()
                            .client(bootstrap)
                            .url(HttpUrl.get("https://dns.google/dns-query"))
                            .bootstrapDnsHosts(
                                InetAddress.getByName("8.8.8.8"),
                                InetAddress.getByName("8.8.4.4")
                            )
                            .includeIPv6(false)
                            .build()
                        else -> DnsOverHttps.Builder()
                            .client(bootstrap)
                            .url(HttpUrl.get("https://cloudflare-dns.com/dns-query"))
                            .bootstrapDnsHosts(
                                InetAddress.getByName("1.1.1.1"),
                                InetAddress.getByName("1.0.0.1")
                            )
                            .includeIPv6(false)
                            .build()
                    }
                } catch (_: Throwable) {
                    null
                }
            }

            override fun lookup(hostname: String): List<InetAddress> {
                val now = System.currentTimeMillis()
                cache[hostname]?.let { entry ->
                    if (now - entry.cachedAtMs <= ttlMs && entry.addresses.isNotEmpty()) {
                        return entry.addresses
                    }
                }

                val doh = dohClient
                val resolved = if (doh != null && mode != EnhancementSettings.NHENTAI_DNS_SYSTEM && now >= dohBackoffUntilMs) {
                    try {
                        doh.lookup(hostname).takeIf { it.isNotEmpty() }
                            ?: throw java.net.UnknownHostException("Empty DoH answer for $hostname")
                    } catch (uhe: java.net.UnknownHostException) {
                        if (uhe.cause == null) {
                            throw uhe
                        }
                        dohBackoffUntilMs = now + 60_000L
                        Dns.SYSTEM.lookup(hostname)
                    } catch (_: Throwable) {
                        dohBackoffUntilMs = now + 60_000L
                        Dns.SYSTEM.lookup(hostname)
                    }
                } else {
                    Dns.SYSTEM.lookup(hostname)
                }

                val ordered = resolved.sortedBy { if (it is Inet4Address) 0 else 1 }
                if (ordered.isNotEmpty()) {
                    cache[hostname] = DnsEntry(ordered, now)
                }
                return ordered
            }

            fun clear() {
                dohBackoffUntilMs = 0L
                cache.clear()
            }
        }

        fun defaultProbePathForHost(host: String): String = NhentaiParser.defaultProbePathForHost(host)

        fun setDnsMode(context: Context, mode: Int) {
            EnhancementSettings.setNhentaiDnsMode(context, mode)
            dnsCache.configure(context.applicationContext, mode)
            hostRanker.reset()
            try {
                sharedHttpClient?.connectionPool()?.evictAll()
            } catch (_: Throwable) {
            }
        }

        fun clearAllCachesAndStats() {
            listApiCache.clear()
            detailApiCache.clear()
            thumbMemoryCache.evictAll()
            hostRanker.reset()
            latencyTracker.clear()
            dnsCache.clear()
            lastPrewarmMs = 0L
            try {
                sharedHttpClient?.cache()?.evictAll()
                sharedHttpClient?.connectionPool()?.evictAll()
                thumbDiskCacheDir?.listFiles()?.forEach { it.delete() }
            } catch (_: Throwable) {
            }
        }

        fun setPinnedImageHost(context: Context, host: String?) {
            hostRanker.pinnedImageHost = host
            EnhancementSettings.setNhentaiPinnedImageHost(context, host)
        }

        fun setPinnedThumbHost(context: Context, host: String?) {
            hostRanker.pinnedThumbHost = host
            EnhancementSettings.setNhentaiPinnedThumbHost(context, host)
        }

        /**
         * Loads a gallery/page thumbnail with:
         * - Instant L1 memory cache hit
         * - Fast L2 local disk cache (40 MB LRU)
         * - Per-URL in-flight deduplication across recycled ImageViews
         * - Stale-view cancellation before hitting network
         * - Automatic multi-CDN + extension fallback (`.webp` / `.jpg` / `.png`)
         */
        fun loadThumb(client: NhentaiClient, imageView: ImageView, thumbUrl: String) {
            loadCachedImage(
                client = client,
                imageView = imageView,
                imageUrl = thumbUrl,
                isThumb = true,
                maxWidth = 640,
                maxHeight = 960
            )
        }

        /**
         * Loads a comment poster avatar from `i*.nhentai.net/avatars/...` using the same cache/dedup pipeline.
         */
        fun loadAvatar(client: NhentaiClient, imageView: ImageView, avatarUrl: String) {
            loadCachedImage(
                client = client,
                imageView = imageView,
                imageUrl = avatarUrl,
                isThumb = false,
                maxWidth = 160,
                maxHeight = 160
            )
        }

        private fun loadCachedImage(
            client: NhentaiClient,
            imageView: ImageView,
            imageUrl: String,
            isThumb: Boolean,
            maxWidth: Int,
            maxHeight: Int
        ) {
            imageView.tag = imageUrl
            if (imageUrl.isBlank()) {
                imageView.setImageDrawable(null)
                return
            }
            val cached = thumbMemoryCache.get(imageUrl)
            if (cached != null && !cached.isRecycled) {
                imageView.setImageBitmap(cached)
                return
            }
            imageView.setImageDrawable(null)

            val newList = CopyOnWriteArrayList<WeakReference<ImageView>>()
            val existing = inFlightThumbTargets.putIfAbsent(imageUrl, newList)
            val targets = existing ?: newList
            targets.add(WeakReference(imageView))
            if (existing != null) {
                // Already in flight — this ImageView will receive the decoded bitmap when it finishes
                return
            }

            thumbExecutor.execute {
                try {
                    // Check if at least one bound ImageView still wants this URL before starting network I/O
                    if (!hasActiveTarget(targets, imageUrl)) return@execute

                    val bytes = readDiskThumb(imageUrl) ?: run {
                        val candidates = if (isThumb) {
                            NhentaiParser.buildThumbCandidates(imageUrl)
                        } else {
                            NhentaiParser.buildAvatarCandidates(imageUrl)
                        }
                        val (downloaded, _) = client.downloadImageBytes(candidates, isThumb = isThumb)
                        writeDiskThumb(imageUrl, downloaded)
                        downloaded
                    }

                    val bmp = decodeSampledBitmap(bytes, maxWidth, maxHeight) ?: return@execute
                    thumbMemoryCache.put(imageUrl, bmp)
                    mainHandler.post {
                        for (ref in targets) {
                            val iv = ref.get() ?: continue
                            if (iv.tag == imageUrl) {
                                iv.setImageBitmap(bmp)
                            }
                        }
                    }
                } catch (_: Throwable) {
                    // Best-effort image load; leave placeholder cleanly
                } finally {
                    inFlightThumbTargets.remove(imageUrl)
                }
            }
        }

        private fun hasActiveTarget(
            targets: CopyOnWriteArrayList<WeakReference<ImageView>>,
            url: String
        ): Boolean {
            for (ref in targets) {
                val iv = ref.get()
                if (iv != null && iv.tag == url) return true
            }
            return false
        }

        private fun decodeSampledBitmap(bytes: ByteArray, maxW: Int, maxH: Int): Bitmap? {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
            var sample = 1
            while (opts.outWidth / sample > maxW || opts.outHeight / sample > maxH) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
        }

        private fun diskCacheFile(url: String): File? {
            val dir = thumbDiskCacheDir ?: return null
            val key = sha256Short(url)
            return File(dir, "$key.img")
        }

        private fun readDiskThumb(url: String): ByteArray? {
            return try {
                val f = diskCacheFile(url) ?: return null
                if (!f.isFile || f.length() <= 0L) return null
                f.setLastModified(System.currentTimeMillis())
                f.readBytes()
            } catch (_: Throwable) {
                null
            }
        }

        private fun writeDiskThumb(url: String, bytes: ByteArray) {
            try {
                val dir = thumbDiskCacheDir ?: return
                if (!dir.exists()) dir.mkdirs()
                val f = diskCacheFile(url) ?: return
                val tmp = File(dir, "${f.name}.tmp")
                tmp.writeBytes(bytes)
                tmp.renameTo(f)
                maybeTrimDiskCache(dir)
            } catch (_: Throwable) {
            }
        }

        private fun maybeTrimDiskCache(dir: File) {
            val now = System.currentTimeMillis()
            if (now - lastDiskTrimMs < 30_000L) return
            lastDiskTrimMs = now
            val files = dir.listFiles() ?: return
            var total = 0L
            for (f in files) total += f.length()
            if (total <= THUMB_DISK_CACHE_MAX_BYTES) return
            val sorted = files.sortedBy { it.lastModified() }
            val target = (THUMB_DISK_CACHE_MAX_BYTES * 3L) / 4L
            for (f in sorted) {
                if (total <= target) break
                val len = f.length()
                if (f.delete()) total -= len
            }
        }

        private fun sha256Short(input: String): String {
            val md = MessageDigest.getInstance("SHA-256")
            val digest = md.digest(input.toByteArray(Charsets.UTF_8))
            val sb = StringBuilder(32)
            for (i in 0 until 16) {
                sb.append(String.format("%02x", digest[i]))
            }
            return sb.toString()
        }
    }
}
