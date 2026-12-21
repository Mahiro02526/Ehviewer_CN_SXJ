package com.hippo.ehviewer.enhancements.network

import okhttp3.MediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPOutputStream

class BrotliInterceptorTest {

    private fun baseRequest() = Request.Builder().url("https://e-hentai.org/").build()

    @Test
    fun uncompressesGzipAndStripsEncodingHeaders() {
        val plain = "<html><body>Hello KomaFlow Gzip</body></html>"
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { it.write(plain.toByteArray(Charsets.UTF_8)) }
        val gzBytes = baos.toByteArray()

        val response = Response.Builder()
            .request(baseRequest())
            .protocol(Protocol.HTTP_2)
            .code(200)
            .message("OK")
            .header("Content-Encoding", "gzip")
            .header("Content-Length", gzBytes.size.toString())
            .body(ResponseBody.create(MediaType.parse("text/html"), gzBytes))
            .build()

        val decoded = BrotliInterceptor.uncompressIfNeeded(response)
        assertNull(decoded.header("Content-Encoding"))
        assertNull(decoded.header("Content-Length"))
        assertEquals(plain, decoded.body()!!.string())
    }

    @Test
    fun uncompressesBrotliPayloadCleanly() {
        // Pre-encoded valid Brotli bytes for "Hello Brotli!" (RFC 7932 stream)
        val brotliBytes = byteArrayOf(
            0x0b, 0x06, 0x80.toByte(), 0x48, 0x65, 0x6c, 0x6c, 0x6f, 0x20,
            0x42, 0x72, 0x6f, 0x74, 0x6c, 0x69, 0x21, 0x03
        )

        val response = Response.Builder()
            .request(baseRequest())
            .protocol(Protocol.HTTP_2)
            .code(200)
            .message("OK")
            .header("Content-Encoding", "br")
            .header("Content-Length", brotliBytes.size.toString())
            .body(ResponseBody.create(MediaType.parse("text/html"), brotliBytes))
            .build()

        val decoded = BrotliInterceptor.uncompressIfNeeded(response)
        assertNull(decoded.header("Content-Encoding"))
        assertNull(decoded.header("Content-Length"))
        assertEquals("Hello Brotli!", decoded.body()!!.string())
    }

    @Test
    fun passesThroughUncompressedResponsesUntouched() {
        val plain = "plain-body"
        val response = Response.Builder()
            .request(baseRequest())
            .protocol(Protocol.HTTP_2)
            .code(200)
            .message("OK")
            .header("Content-Length", plain.length.toString())
            .body(ResponseBody.create(MediaType.parse("text/plain"), plain))
            .build()

        val result = BrotliInterceptor.uncompressIfNeeded(response)
        assertEquals(plain.length.toString(), result.header("Content-Length"))
        assertEquals(plain, result.body()!!.string())
    }
}
