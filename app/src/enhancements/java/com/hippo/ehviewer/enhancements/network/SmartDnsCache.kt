package com.hippo.ehviewer.enhancements.network

import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap

/**
 * Thread-safe in-memory TTL DNS cache with IPv4-first ordering and defensive copies.
 *
 * Solves two problems in upstream EhHosts:
 * 1. Eliminates in-place Collections.shuffle() mutations on shared static lists (thread-safety bug).
 * 2. Prevents random IPv6 selection ahead of IPv4 (avoiding 10s connect timeouts on IPv4-only
 *    networks) and stabilizes IP affinity so HTTP/2 connections coalesce cleanly.
 */
class SmartDnsCache(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    companion object {
        const val DEFAULT_TTL_MS = 5 * 60 * 1000L // 5 minutes
        const val DEFAULT_MAX_ENTRIES = 256

        /**
         * Returns a new list with IPv4 addresses placed ahead of IPv6 addresses,
         * preserving relative order within each address family and deduplicating entries.
         */
        @JvmStatic
        fun orderIpv4First(addresses: List<InetAddress>): List<InetAddress> {
            if (addresses.isEmpty()) return emptyList()
            val v4 = ArrayList<InetAddress>(addresses.size)
            val v6 = ArrayList<InetAddress>()
            val seen = HashSet<InetAddress>(addresses.size)
            for (addr in addresses) {
                if (!seen.add(addr)) continue
                if (addr is Inet4Address) {
                    v4.add(addr)
                } else {
                    v6.add(addr)
                }
            }
            v4.addAll(v6)
            return v4
        }
    }

    private data class Entry(
        val addresses: List<InetAddress>,
        val expiresAtMs: Long
    )

    private val cache = ConcurrentHashMap<String, Entry>()

    fun get(hostname: String): List<InetAddress>? {
        val entry = cache[hostname] ?: return null
        if (clockMs() >= entry.expiresAtMs) {
            cache.remove(hostname, entry)
            return null
        }
        return ArrayList(entry.addresses)
    }

    fun put(hostname: String, addresses: List<InetAddress>): List<InetAddress> {
        val ordered = orderIpv4First(addresses)
        if (ordered.isEmpty()) return emptyList()
        if (cache.size >= maxEntries) {
            evictExpiredOrTrim()
        }
        cache[hostname] = Entry(ordered, clockMs() + ttlMs)
        return ArrayList(ordered)
    }

    fun invalidate(hostname: String) {
        cache.remove(hostname)
    }

    fun clear() {
        cache.clear()
    }

    fun size(): Int = cache.size

    private fun evictExpiredOrTrim() {
        val now = clockMs()
        val iter = cache.entries.iterator()
        while (iter.hasNext()) {
            if (now >= iter.next().value.expiresAtMs) {
                iter.remove()
            }
        }
        if (cache.size >= maxEntries) {
            val trimIter = cache.keys.iterator()
            var removed = 0
            val targetRemove = (maxEntries / 4).coerceAtLeast(1)
            while (trimIter.hasNext() && removed < targetRemove) {
                trimIter.next()
                trimIter.remove()
                removed++
            }
        }
    }
}
