package com.hippo.ehviewer.enhancements.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuotaCircuitBreakerTest {

    @Test
    fun opensOn509AndExpiresAfterCooldown() {
        var now = 1_000L
        val breaker = QuotaCircuitBreaker(cooldownMs = 60_000L, clockMs = { now })

        assertFalse(breaker.isOpen())
        assertEquals(0L, breaker.remainingCooldownMs())

        breaker.record509()
        assertTrue(breaker.isOpen())
        assertEquals(60_000L, breaker.remainingCooldownMs())

        now += 30_000L
        assertTrue(breaker.isOpen())
        assertEquals(30_000L, breaker.remainingCooldownMs())

        now += 30_000L
        assertFalse(breaker.isOpen())
        assertEquals(0L, breaker.remainingCooldownMs())
    }

    @Test
    fun manualRetryImmediatelyResetsOpenBreaker() {
        var now = 5_000L
        val breaker = QuotaCircuitBreaker(cooldownMs = 60_000L, clockMs = { now })

        breaker.record509()
        assertTrue(breaker.isOpen())

        breaker.resetOnManualRetry()
        assertFalse(breaker.isOpen())
        assertEquals(0L, breaker.remainingCooldownMs())
    }
}
