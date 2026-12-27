package com.hippo.ehviewer.enhancements.source.nhentai

import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToLong

data class HostHealthSnapshot(
    val host: String,
    val ewmaMs: Long, // -1 if unmeasured
    val lastMs: Long, // -1 if unmeasured
    val successCount: Int,
    val failureCount: Int,
    val consecutiveFailures: Int,
    val quarantinedUntilMs: Long,
    val lastHttpCode: Int = 0
) {
    fun isQuarantined(nowMs: Long): Boolean = quarantinedUntilMs > nowMs

    fun successRatePct(): Int {
        val total = successCount + failureCount
        return if (total <= 0) 100 else ((successCount * 100.0) / total).roundToLong().toInt()
    }
}

/**
 * Adaptive EWMA latency ranker with exponential circuit-breaker quarantine for nhentai CDN shards.
 *
 * Pure JVM (zero Android dependencies) so all routing and quarantine transitions are unit-tested.
 */
class CdnHostRanker(
    private val ewmaAlpha: Double = 0.35,
    private val baseQuarantineMs: Long = 15_000L,
    private val maxQuarantineMs: Long = 60_000L
) {
    private val lock = Any()
    private val stats = HashMap<String, MutableHostStat>()

    @Volatile
    var pinnedImageHost: String? = null

    @Volatile
    var pinnedThumbHost: String? = null

    private class MutableHostStat(
        var ewmaMs: Double = -1.0,
        var lastMs: Long = -1L,
        var successCount: Int = 0,
        var failureCount: Int = 0,
        var consecutiveFailures: Int = 0,
        var quarantinedUntilMs: Long = 0L,
        var lastHttpCode: Int = 0
    )

    fun recordSuccess(host: String, latencyMs: Long, httpCode: Int = 200) {
        val key = host.lowercase(Locale.ROOT)
        val clamped = latencyMs.coerceAtLeast(1L)
        synchronized(lock) {
            val s = stats.getOrPut(key) { MutableHostStat() }
            s.ewmaMs = if (s.ewmaMs < 0.0) {
                clamped.toDouble()
            } else {
                ewmaAlpha * clamped + (1.0 - ewmaAlpha) * s.ewmaMs
            }
            s.lastMs = clamped
            s.successCount++
            s.consecutiveFailures = 0
            s.quarantinedUntilMs = 0L
            s.lastHttpCode = httpCode
        }
    }

    fun recordFailure(host: String, nowMs: Long = System.currentTimeMillis(), httpCode: Int = 0) {
        val key = host.lowercase(Locale.ROOT)
        synchronized(lock) {
            val s = stats.getOrPut(key) { MutableHostStat() }
            s.failureCount++
            s.consecutiveFailures++
            s.lastHttpCode = httpCode
            if (s.consecutiveFailures >= 2) {
                val shift = (s.consecutiveFailures - 2).coerceAtMost(4)
                val duration = min(maxQuarantineMs, baseQuarantineMs shl shift)
                s.quarantinedUntilMs = nowMs + duration
            }
        }
    }

    fun getSnapshot(host: String): HostHealthSnapshot {
        val key = host.lowercase(Locale.ROOT)
        synchronized(lock) {
            val s = stats[key]
            return if (s == null) {
                HostHealthSnapshot(key, -1L, -1L, 0, 0, 0, 0L, 0)
            } else {
                HostHealthSnapshot(
                    host = key,
                    ewmaMs = if (s.ewmaMs < 0.0) -1L else s.ewmaMs.roundToLong(),
                    lastMs = s.lastMs,
                    successCount = s.successCount,
                    failureCount = s.failureCount,
                    consecutiveFailures = s.consecutiveFailures,
                    quarantinedUntilMs = s.quarantinedUntilMs,
                    lastHttpCode = s.lastHttpCode
                )
            }
        }
    }

    fun getSnapshots(hosts: List<String>): List<HostHealthSnapshot> = hosts.map { getSnapshot(it) }

    fun rankHosts(
        hosts: List<String>,
        nowMs: Long = System.currentTimeMillis(),
        pinnedHost: String? = null
    ): List<String> {
        val normalizedPin = pinnedHost?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        val snapMap = synchronized(lock) {
            hosts.associateWith { getSnapshot(it) }
        }
        val indexed = hosts.mapIndexed { idx, h -> idx to h }
        return indexed.sortedWith(
            compareBy<Pair<Int, String>>(
                // Tier 0: pinned healthy host; Tier 1: healthy measured; Tier 2: healthy unmeasured; Tier 3: quarantined
                { (_, host) ->
                    val snap = snapMap[host]!!
                    val quarantined = snap.isQuarantined(nowMs)
                    when {
                        normalizedPin != null && host.equals(normalizedPin, ignoreCase = true) && !quarantined -> 0
                        !quarantined && snap.ewmaMs > 0L -> 1
                        !quarantined -> 2
                        else -> 3
                    }
                },
                // Within healthy measured tier, sort by lowest EWMA latency
                { (_, host) ->
                    val snap = snapMap[host]!!
                    if (snap.ewmaMs > 0L) snap.ewmaMs else Long.MAX_VALUE
                },
                // Stable tie-breaker by original host order
                { (idx, _) -> idx }
            )
        ).map { it.second }
    }

    /**
     * Reorders candidate CDN URLs so fastest healthy hosts are attempted first, while preserving
     * extension fallback order (same-path URLs grouped together by extension priority).
     */
    fun reorderCandidateUrls(
        urls: List<String>,
        isThumb: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): List<String> {
        if (urls.size <= 1) return urls
        val defaultHosts = if (isThumb) NhentaiParser.THUMB_CDN_HOSTS else NhentaiParser.IMAGE_CDN_HOSTS
        val pinned = if (isThumb) pinnedThumbHost else pinnedImageHost
        val rankedHosts = rankHosts(defaultHosts, nowMs, pinned)
        val hostPriority = rankedHosts.withIndex().associate { (i, h) -> h.lowercase(Locale.ROOT) to i }

        // Group by path (e.g. /galleries/123/1.webp vs /galleries/123/1.jpg) preserving first-seen path order
        val byPath = LinkedHashMap<String, MutableList<String>>()
        for (url in urls) {
            val path = extractPath(url)
            byPath.getOrPut(path) { ArrayList() }.add(url)
        }

        val result = ArrayList<String>(urls.size)
        for ((_, group) in byPath) {
            if (group.size <= 1) {
                result.addAll(group)
            } else {
                result.addAll(
                    group.sortedBy { u ->
                        val h = extractHost(u)
                        hostPriority[h] ?: Int.MAX_VALUE
                    }
                )
            }
        }
        return result
    }

    fun reset() {
        synchronized(lock) {
            stats.clear()
        }
    }

    private fun extractHost(url: String): String {
        val noScheme = url.substringAfter("://", url)
        return noScheme.substringBefore('/').substringBefore(':').lowercase(Locale.ROOT)
    }

    private fun extractPath(url: String): String {
        val noScheme = url.substringAfter("://", url)
        val idx = noScheme.indexOf('/')
        return if (idx >= 0) noScheme.substring(idx) else ""
    }
}
