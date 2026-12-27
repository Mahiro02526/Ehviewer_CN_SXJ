package com.hippo.ehviewer.enhancements.source.nhentai

import okhttp3.Call
import okhttp3.Connection
import okhttp3.EventListener
import okhttp3.Handshake
import okhttp3.Protocol
import okhttp3.Response
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

/**
 * OkHttp 3.14 [EventListener] that captures real per-request DNS, TCP, TLS, TTFB, socket reuse,
 * and protocol waterfall timings and feeds both [NetworkLatencyTracker] and [CdnHostRanker].
 */
class NhentaiOkHttpEventListener(
    private val tracker: NetworkLatencyTracker,
    private val ranker: CdnHostRanker
) : EventListener() {

    private var callStartNs: Long = 0L
    private var dnsStartNs: Long = 0L
    private var dnsEndNs: Long = 0L
    private var connectStartNs: Long = 0L
    private var connectEndNs: Long = 0L
    private var tlsStartNs: Long = 0L
    private var tlsEndNs: Long = 0L
    private var reqStartNs: Long = 0L
    private var respHeadersStartNs: Long = 0L

    private var didConnect: Boolean = false
    private var protocolName: String = ""
    private var httpCode: Int = 0
    private var bytesTransferred: Long = 0L

    override fun callStart(call: Call) {
        callStartNs = System.nanoTime()
    }

    override fun dnsStart(call: Call, domainName: String) {
        dnsStartNs = System.nanoTime()
    }

    override fun dnsEnd(call: Call, domainName: String, inetAddressList: List<InetAddress>) {
        dnsEndNs = System.nanoTime()
    }

    override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
        didConnect = true
        connectStartNs = System.nanoTime()
    }

    override fun secureConnectStart(call: Call) {
        tlsStartNs = System.nanoTime()
    }

    override fun secureConnectEnd(call: Call, handshake: Handshake?) {
        tlsEndNs = System.nanoTime()
    }

    override fun connectEnd(
        call: Call,
        inetSocketAddress: InetSocketAddress,
        proxy: Proxy,
        protocol: Protocol?
    ) {
        connectEndNs = System.nanoTime()
        if (protocol != null) {
            protocolName = protocol.toString()
        }
    }

    override fun connectionAcquired(call: Call, connection: Connection) {
        val proto = connection.protocol()
        if (protocolName.isBlank()) {
            protocolName = proto.toString()
        }
    }

    override fun requestHeadersStart(call: Call) {
        if (reqStartNs == 0L) {
            reqStartNs = System.nanoTime()
        }
    }

    override fun responseHeadersStart(call: Call) {
        if (respHeadersStartNs == 0L) {
            respHeadersStartNs = System.nanoTime()
        }
    }

    override fun responseHeadersEnd(call: Call, response: Response) {
        httpCode = response.code()
        protocolName = response.protocol().toString()
    }

    override fun responseBodyEnd(call: Call, byteCount: Long) {
        bytesTransferred = byteCount
    }

    override fun callEnd(call: Call) {
        val isHeadProbe = "HEAD".equals(call.request().method(), ignoreCase = true)
        // For lightweight HEAD probes against CDN roots (/), 403/404 confirms live edge TLS + HTTP RTT
        val ok = if (isHeadProbe) httpCode in 200..499 else httpCode in 200..399
        emit(call, success = ok, error = null)
    }

    override fun callFailed(call: Call, ioe: IOException) {
        emit(call, success = false, error = ioe.message ?: ioe.javaClass.simpleName)
    }

    private fun emit(call: Call, success: Boolean, error: String?) {
        val endNs = System.nanoTime()
        val host = call.request().url().host()
        val totalMs = if (callStartNs > 0L) nanosToMs(endNs - callStartNs).coerceAtLeast(1L) else 0L
        val dnsMs = if (dnsStartNs > 0L && dnsEndNs >= dnsStartNs) nanosToMs(dnsEndNs - dnsStartNs) else 0L
        val tlsMs = if (tlsStartNs > 0L && tlsEndNs >= tlsStartNs) nanosToMs(tlsEndNs - tlsStartNs) else 0L
        val tcpMs = when {
            connectStartNs > 0L && tlsStartNs >= connectStartNs -> nanosToMs(tlsStartNs - connectStartNs)
            connectStartNs > 0L && connectEndNs >= connectStartNs -> nanosToMs(connectEndNs - connectStartNs)
            else -> 0L
        }
        val ttfbMs = if (reqStartNs > 0L && respHeadersStartNs >= reqStartNs) {
            nanosToMs(respHeadersStartNs - reqStartNs)
        } else {
            0L
        }

        val sample = LatencySample(
            timestampMs = System.currentTimeMillis(),
            host = host,
            dnsMs = dnsMs,
            tcpMs = tcpMs,
            tlsMs = tlsMs,
            ttfbMs = ttfbMs,
            totalMs = totalMs,
            protocol = protocolName.ifBlank { "http/1.1" },
            reusedConnection = !didConnect && success,
            httpCode = httpCode,
            bytesTransferred = bytesTransferred,
            success = success,
            error = error
        )
        tracker.record(sample)

        // Update adaptive CDN host ranker (treat 404 on a specific shard/ext as neutral vs network/5xx error)
        if (success) {
            ranker.recordSuccess(host, sample.effectiveRttMs, httpCode)
        } else if (httpCode == 0 || httpCode >= 500 || httpCode == 429) {
            ranker.recordFailure(host, sample.timestampMs, httpCode)
        }
    }

    private fun nanosToMs(nanos: Long): Long =
        TimeUnit.NANOSECONDS.toMillis(nanos.coerceAtLeast(0L))

    class Factory(
        private val tracker: NetworkLatencyTracker,
        private val ranker: CdnHostRanker
    ) : EventListener.Factory {
        override fun create(call: Call): EventListener = NhentaiOkHttpEventListener(tracker, ranker)
    }
}
