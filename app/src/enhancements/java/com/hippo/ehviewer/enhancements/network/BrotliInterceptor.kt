package com.hippo.ehviewer.enhancements.network

import okhttp3.Interceptor
import okhttp3.Response
import okhttp3.ResponseBody
import okio.GzipSource
import okio.buffer
import okio.source
import org.brotli.dec.BrotliInputStream
import java.io.IOException

/**
 * Transparent Brotli + Gzip decompression interceptor compatible with OkHttp 3.14.x.
 *
 * - Advertises "Accept-Encoding: br, gzip" when the caller didn't set Accept-Encoding manually.
 * - Transparently decodes both "Content-Encoding: br" (Google pure-Java Brotli decoder)
 *   and "Content-Encoding: gzip" (Okio GzipSource) because setting Accept-Encoding in an
 *   application interceptor disables OkHttp's internal BridgeInterceptor transparentGzip.
 * - Cuts Cloudflare / E-Hentai HTML & JSON payload size by ~20–30% beyond gzip.
 */
object BrotliInterceptor : Interceptor {

    @Throws(IOException::class)
    override fun intercept(chain: Interceptor.Chain): Response {
        val originalRequest = chain.request()
        if (originalRequest.header("Accept-Encoding") != null) {
            return chain.proceed(originalRequest)
        }

        val compressedRequest = originalRequest.newBuilder()
            .header("Accept-Encoding", "br, gzip")
            .build()

        val response = chain.proceed(compressedRequest)
        return uncompressIfNeeded(response)
    }

    @JvmStatic
    @Throws(IOException::class)
    internal fun uncompressIfNeeded(response: Response): Response {
        val body = response.body() ?: return response
        val encoding = response.header("Content-Encoding") ?: return response

        val decodedSource = when {
            encoding.equals("br", ignoreCase = true) ->
                BrotliInputStream(body.byteStream()).source().buffer()
            encoding.equals("gzip", ignoreCase = true) ->
                GzipSource(body.source()).buffer()
            else -> return response
        }

        val strippedHeaders = response.headers().newBuilder()
            .removeAll("Content-Encoding")
            .removeAll("Content-Length")
            .build()

        return response.newBuilder()
            .headers(strippedHeaders)
            .body(ResponseBody.create(body.contentType(), -1L, decodedSource))
            .build()
    }
}
