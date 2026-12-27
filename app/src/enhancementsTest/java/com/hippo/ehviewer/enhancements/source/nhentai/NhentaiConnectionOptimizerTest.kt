package com.hippo.ehviewer.enhancements.source.nhentai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NhentaiConnectionOptimizerTest {

    @Test
    fun cdnHostRanker_ranksFastestFirstAndQuarantinesFailingHosts() {
        val ranker = CdnHostRanker(baseQuarantineMs = 15_000L, maxQuarantineMs = 60_000L)
        val hosts = listOf("i1.nhentai.net", "i2.nhentai.net", "i3.nhentai.net", "i5.nhentai.net")

        ranker.recordSuccess("i1.nhentai.net", 260L)
        ranker.recordSuccess("i3.nhentai.net", 55L)
        ranker.recordSuccess("i5.nhentai.net", 120L)

        // Two consecutive failures quarantine i1 for 15s
        ranker.recordFailure("i1.nhentai.net", nowMs = 1000L, httpCode = 502)
        ranker.recordFailure("i1.nhentai.net", nowMs = 1100L, httpCode = 502)

        assertTrue(ranker.getSnapshot("i1.nhentai.net").isQuarantined(nowMs = 5000L))
        assertFalse(ranker.getSnapshot("i1.nhentai.net").isQuarantined(nowMs = 20_000L))

        val ranked = ranker.rankHosts(hosts, nowMs = 5000L)
        assertEquals(
            listOf("i3.nhentai.net", "i5.nhentai.net", "i2.nhentai.net", "i1.nhentai.net"),
            ranked
        )
    }

    @Test
    fun cdnHostRanker_pinnedHostTakesPriorityUnlessQuarantined() {
        val ranker = CdnHostRanker()
        val hosts = listOf("i1.nhentai.net", "i2.nhentai.net", "i3.nhentai.net")
        ranker.recordSuccess("i1.nhentai.net", 40L)
        ranker.recordSuccess("i2.nhentai.net", 180L)

        val pinnedOrder = ranker.rankHosts(hosts, nowMs = 1000L, pinnedHost = "i2.nhentai.net")
        assertEquals("i2.nhentai.net", pinnedOrder.first())

        // If pinned host fails repeatedly, quarantine overrides pin so requests still succeed
        ranker.recordFailure("i2.nhentai.net", nowMs = 2000L)
        ranker.recordFailure("i2.nhentai.net", nowMs = 2100L)
        val fallbackOrder = ranker.rankHosts(hosts, nowMs = 3000L, pinnedHost = "i2.nhentai.net")
        assertEquals("i1.nhentai.net", fallbackOrder.first())
    }

    @Test
    fun cdnHostRanker_reordersCandidateUrlsWhilePreservingExtensionFallbackOrder() {
        val ranker = CdnHostRanker()
        ranker.recordSuccess("i1.nhentai.net", 400L)
        ranker.recordSuccess("i4.nhentai.net", 45L)

        val urls = listOf(
            "https://i1.nhentai.net/galleries/99/1.webp",
            "https://i2.nhentai.net/galleries/99/1.webp",
            "https://i4.nhentai.net/galleries/99/1.webp",
            "https://i1.nhentai.net/galleries/99/1.jpg"
        )
        val reordered = ranker.reorderCandidateUrls(urls, isThumb = false)
        assertEquals("https://i4.nhentai.net/galleries/99/1.webp", reordered[0])
        assertEquals("https://i1.nhentai.net/galleries/99/1.jpg", reordered.last())
    }

    @Test
    fun defaultProbePathForHost_matchesNginxRoutes() {
        assertEquals("/favicon.ico", NhentaiParser.defaultProbePathForHost("nhentai.net"))
        assertEquals("/galleries/0/1.jpg", NhentaiParser.defaultProbePathForHost("i2.nhentai.net"))
        assertEquals("/galleries/0/thumb.jpg", NhentaiParser.defaultProbePathForHost("t3.nhentai.net"))
    }

    @Test
    fun networkLatencyTracker_computesPercentilesJitterReuseAndQuality() {
        val tracker = NetworkLatencyTracker(maxSamples = 10)
        assertEquals(ConnectionQuality.IDLE, tracker.getSummary().quality)

        val rtts = listOf(80L, 100L, 120L, 90L, 110L)
        rtts.forEachIndexed { i, ttfb ->
            tracker.record(
                LatencySample(
                    timestampMs = 1000L + i * 100L,
                    host = "i3.nhentai.net",
                    dnsMs = if (i == 0) 15L else 0L,
                    tcpMs = if (i == 0) 20L else 0L,
                    tlsMs = if (i == 0) 25L else 0L,
                    ttfbMs = ttfb,
                    totalMs = ttfb + (if (i == 0) 60L else 0L),
                    protocol = "h2",
                    reusedConnection = i > 0,
                    httpCode = 200,
                    bytesTransferred = 50_000L,
                    success = true
                )
            )
        }

        val summary = tracker.getSummary()
        assertEquals(5, summary.sampleCount)
        assertEquals(ConnectionQuality.EXCELLENT, summary.quality)
        assertEquals(80, summary.reuseRatePct)
        assertEquals(100, summary.successRatePct)
        assertEquals(90L, summary.minMs)
        assertEquals(110L, summary.p50Ms)
        assertEquals(140L, summary.p95Ms)
        assertTrue(summary.jitterMs > 0L)

        val report = NetworkLatencyTracker.formatDiagnosticsReport(
            summary = summary,
            originSnapshot = HostHealthSnapshot("nhentai.net", 120L, 120L, 1, 0, 0, 0L, 200),
            imageSnapshots = emptyList(),
            thumbSnapshots = emptyList(),
            pinnedImageHost = "i3.nhentai.net",
            pinnedThumbHost = null
        )
        assertTrue(report.contains("EXCELLENT"))
        assertTrue(report.contains("i3.nhentai.net"))
        assertTrue(report.contains("p50=110ms"))
    }
}
