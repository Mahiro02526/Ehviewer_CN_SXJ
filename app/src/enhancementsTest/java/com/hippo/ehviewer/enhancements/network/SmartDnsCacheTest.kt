package com.hippo.ehviewer.enhancements.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.Inet4Address
import java.net.InetAddress

class SmartDnsCacheTest {

    @Test
    fun ordersIpv4BeforeIpv6AndDeduplicates() {
        val v6 = InetAddress.getByName("2a00:7c80:0:123::3a85")
        val v4a = InetAddress.getByName("185.132.132.79")
        val v4b = InetAddress.getByName("62.112.8.152")

        val ordered = SmartDnsCache.orderIpv4First(listOf(v6, v4a, v6, v4b, v4a))
        assertEquals(listOf(v4a, v4b, v6), ordered)
        assertTrue(ordered[0] is Inet4Address)
        assertTrue(ordered[1] is Inet4Address)
    }

    @Test
    fun returnsDefensiveCopiesAndExpiresAfterTtl() {
        var now = 10_000L
        val cache = SmartDnsCache(ttlMs = 30_000L, clockMs = { now })
        val v4 = InetAddress.getByName("104.20.18.168")
        val v6 = InetAddress.getByName("2a00:7c80:0:123::3a85")

        cache.put("ehgt.org", listOf(v6, v4))
        val first = cache.get("ehgt.org")
        assertNotNull(first)
        assertEquals(listOf(v4, v6), first)

        // Mutating the returned list must not corrupt cached entry
        (first as MutableList).clear()
        assertEquals(listOf(v4, v6), cache.get("ehgt.org"))

        // Advance past TTL -> expires
        now += 30_000L
        assertNull(cache.get("ehgt.org"))
    }
}
