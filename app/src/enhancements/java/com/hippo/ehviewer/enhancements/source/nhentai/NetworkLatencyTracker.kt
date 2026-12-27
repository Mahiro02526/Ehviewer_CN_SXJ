package com.hippo.ehviewer.enhancements.source.nhentai

import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class ConnectionQuality {
    IDLE,
    EXCELLENT, // < 150 ms
    GOOD,      // 150..349 ms
    FAIR,      // 350..699 ms
    SLOW,      // >= 700 ms
    DEGRADED   // recent failures / unreachable
}

data class LatencySample(
    val timestampMs: Long,
    val host: String,
    val dnsMs: Long,
    val tcpMs: Long,
    val tlsMs: Long,
    val ttfbMs: Long,
    val totalMs: Long,
    val protocol: String,
    val reusedConnection: Boolean,
    val httpCode: Int,
    val bytesTransferred: Long,
    val success: Boolean,
    val error: String? = null
) {
    /** Effective connection-to-first-byte latency shown to the user. */
    val effectiveRttMs: Long
        get() = when {
            ttfbMs > 0L -> (dnsMs + tcpMs + tlsMs + ttfbMs).coerceAtLeast(1L)
            totalMs > 0L -> totalMs
            else -> 1L
        }
}

data class LatencySummary(
    val sampleCount: Int,
    val latestMs: Long,
    val minMs: Long,
    val p50Ms: Long,
    val p95Ms: Long,
    val avgMs: Long,
    val jitterMs: Long,
    val successRatePct: Int,
    val reuseRatePct: Int,
    val avgDnsMs: Long,
    val avgTcpMs: Long,
    val avgTlsMs: Long,
    val avgTtfbMs: Long,
    val quality: ConnectionQuality,
    val latestProtocol: String,
    val latestHost: String,
    val latestSample: LatencySample?
)

/**
 * Rolling real-time network latency & waterfall telemetry store.
 *
 * Pure JVM (zero Android dependencies) so percentile, jitter, and quality-grade calculations
 * are thoroughly unit-tested.
 */
class NetworkLatencyTracker(private val maxSamples: Int = 60) {

    interface Listener {
        fun onLatencyUpdated(sample: LatencySample, summary: LatencySummary)
    }

    private val lock = Any()
    private val samples = ArrayDeque<LatencySample>(maxSamples)
    private val listeners = CopyOnWriteArrayList<Listener>()

    fun addListener(listener: Listener) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun record(sample: LatencySample) {
        val summary = synchronized(lock) {
            if (samples.size >= maxSamples) {
                samples.removeFirst()
            }
            samples.addLast(sample)
            computeSummaryLocked()
        }
        for (l in listeners) {
            l.onLatencyUpdated(sample, summary)
        }
    }

    fun getRecentSamples(): List<LatencySample> = synchronized(lock) { samples.toList() }

    fun getSummary(): LatencySummary = synchronized(lock) { computeSummaryLocked() }

    fun clear() {
        synchronized(lock) {
            samples.clear()
        }
    }

    private fun computeSummaryLocked(): LatencySummary {
        if (samples.isEmpty()) {
            return LatencySummary(
                sampleCount = 0,
                latestMs = -1L,
                minMs = -1L,
                p50Ms = -1L,
                p95Ms = -1L,
                avgMs = -1L,
                jitterMs = 0L,
                successRatePct = 100,
                reuseRatePct = 0,
                avgDnsMs = 0L,
                avgTcpMs = 0L,
                avgTlsMs = 0L,
                avgTtfbMs = 0L,
                quality = ConnectionQuality.IDLE,
                latestProtocol = "",
                latestHost = "",
                latestSample = null
            )
        }

        val list = samples.toList()
        val latest = list.last()
        val okSamples = list.filter { it.success }
        val successRate = ((okSamples.size * 100.0) / list.size).roundToInt()
        val reusedCount = list.count { it.reusedConnection }
        val reuseRate = ((reusedCount * 100.0) / list.size).roundToInt()

        if (okSamples.isEmpty()) {
            return LatencySummary(
                sampleCount = list.size,
                latestMs = latest.effectiveRttMs,
                minMs = -1L,
                p50Ms = -1L,
                p95Ms = -1L,
                avgMs = -1L,
                jitterMs = 0L,
                successRatePct = 0,
                reuseRatePct = reuseRate,
                avgDnsMs = 0L,
                avgTcpMs = 0L,
                avgTlsMs = 0L,
                avgTtfbMs = 0L,
                quality = ConnectionQuality.DEGRADED,
                latestProtocol = latest.protocol,
                latestHost = latest.host,
                latestSample = latest
            )
        }

        val rtts = okSamples.map { it.effectiveRttMs }
        val sorted = rtts.sorted()
        val minMs = sorted.first()
        val p50Ms = percentile(sorted, 0.50)
        val p95Ms = percentile(sorted, 0.95)
        val avgMs = rtts.average().roundToLong()

        // Jitter = mean absolute consecutive RTT delta across successful samples
        val jitterMs = if (rtts.size >= 2) {
            var sumDiff = 0L
            for (i in 1 until rtts.size) {
                sumDiff += abs(rtts[i] - rtts[i - 1])
            }
            (sumDiff.toDouble() / (rtts.size - 1)).roundToLong()
        } else {
            0L
        }

        val avgDns = okSamples.map { it.dnsMs }.average().roundToLong()
        val avgTcp = okSamples.map { it.tcpMs }.average().roundToLong()
        val avgTls = okSamples.map { it.tlsMs }.average().roundToLong()
        val avgTtfb = okSamples.map { it.ttfbMs }.average().roundToLong()

        val recentTail = list.takeLast(5)
        val recentFailures = recentTail.count { !it.success }
        val quality = classifyQuality(
            latestSuccess = latest.success,
            recentFailureRatio = recentFailures.toDouble() / recentTail.size,
            referenceMs = p50Ms
        )

        return LatencySummary(
            sampleCount = list.size,
            latestMs = latest.effectiveRttMs,
            minMs = minMs,
            p50Ms = p50Ms,
            p95Ms = p95Ms,
            avgMs = avgMs,
            jitterMs = jitterMs,
            successRatePct = successRate,
            reuseRatePct = reuseRate,
            avgDnsMs = avgDns,
            avgTcpMs = avgTcp,
            avgTlsMs = avgTls,
            avgTtfbMs = avgTtfb,
            quality = quality,
            latestProtocol = latest.protocol,
            latestHost = latest.host,
            latestSample = latest
        )
    }

    companion object {
        fun percentile(sortedValues: List<Long>, fraction: Double): Long {
            if (sortedValues.isEmpty()) return -1L
            val idx = ((sortedValues.size - 1) * fraction).roundToInt()
                .coerceIn(0, sortedValues.lastIndex)
            return sortedValues[idx]
        }

        fun classifyQuality(
            latestSuccess: Boolean,
            recentFailureRatio: Double,
            referenceMs: Long
        ): ConnectionQuality {
            if (!latestSuccess && recentFailureRatio >= 0.4) return ConnectionQuality.DEGRADED
            if (referenceMs < 0L) return ConnectionQuality.IDLE
            return when {
                referenceMs < 150L -> ConnectionQuality.EXCELLENT
                referenceMs < 350L -> ConnectionQuality.GOOD
                referenceMs < 700L -> ConnectionQuality.FAIR
                else -> ConnectionQuality.SLOW
            }
        }

        fun formatDiagnosticsReport(
            summary: LatencySummary,
            originSnapshot: HostHealthSnapshot,
            imageSnapshots: List<HostHealthSnapshot>,
            thumbSnapshots: List<HostHealthSnapshot>,
            pinnedImageHost: String?,
            pinnedThumbHost: String?
        ): String {
            val sb = StringBuilder()
            sb.appendLine("KomaFlow nhentai Connection Diagnostics")
            sb.appendLine("Quality: ${summary.quality.name} | Protocol: ${summary.latestProtocol.ifBlank { "n/a" }}")
            sb.appendLine(
                "Latency: latest=${summary.latestMs}ms, p50=${summary.p50Ms}ms, p95=${summary.p95Ms}ms, jitter=${summary.jitterMs}ms"
            )
            sb.appendLine(
                "Avg Breakdown: DNS=${summary.avgDnsMs}ms | TCP=${summary.avgTcpMs}ms | TLS=${summary.avgTlsMs}ms | TTFB=${summary.avgTtfbMs}ms"
            )
            sb.appendLine(
                "Reliability: success=${summary.successRatePct}%, H2/socket reuse=${summary.reuseRatePct}% (${summary.sampleCount} samples)"
            )
            sb.appendLine("Origin (${originSnapshot.host}): ewma=${originSnapshot.ewmaMs}ms, ok=${originSnapshot.successCount}, fail=${originSnapshot.failureCount}")
            sb.appendLine("Pinned Image CDN: ${pinnedImageHost ?: "Auto Fastest"} | Pinned Thumb CDN: ${pinnedThumbHost ?: "Auto Fastest"}")
            sb.appendLine("Image CDN Shards:")
            for (h in imageSnapshots) {
                sb.appendLine("  - ${h.host}: ewma=${h.ewmaMs}ms last=${h.lastMs}ms ok=${h.successCount} fail=${h.failureCount}")
            }
            sb.appendLine("Thumb CDN Shards:")
            for (h in thumbSnapshots) {
                sb.appendLine("  - ${h.host}: ewma=${h.ewmaMs}ms last=${h.lastMs}ms ok=${h.successCount} fail=${h.failureCount}")
            }
            return sb.toString().trim()
        }
    }
}
