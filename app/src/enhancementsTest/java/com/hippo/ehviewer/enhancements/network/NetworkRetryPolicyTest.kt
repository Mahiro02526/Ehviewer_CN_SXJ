package com.hippo.ehviewer.enhancements.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkRetryPolicyTest {

    @Test
    fun classifiesRetryableAndNonRetryableHttpCodes() {
        assertTrue(NetworkRetryPolicy.isNonRetryableHttpCode(400))
        assertTrue(NetworkRetryPolicy.isNonRetryableHttpCode(401))
        assertTrue(NetworkRetryPolicy.isNonRetryableHttpCode(410))
        assertTrue(NetworkRetryPolicy.isNonRetryableHttpCode(451))

        assertFalse(NetworkRetryPolicy.isNonRetryableHttpCode(403))
        assertFalse(NetworkRetryPolicy.isNonRetryableHttpCode(404))
        assertFalse(NetworkRetryPolicy.isNonRetryableHttpCode(503))

        assertEquals(1, NetworkRetryPolicy.maxAttemptsForCode(410))
        assertEquals(NetworkRetryPolicy.MAX_ATTEMPTS_STALE_LINK, NetworkRetryPolicy.maxAttemptsForCode(404))
        assertEquals(2, NetworkRetryPolicy.maxAttemptsForCode(429))
        assertEquals(NetworkRetryPolicy.MAX_ATTEMPTS_TRANSIENT, NetworkRetryPolicy.maxAttemptsForCode(502))
    }

    @Test
    fun backoffGrowsExponentiallyAndCapsAtFourSeconds() {
        assertEquals(300L, NetworkRetryPolicy.backoffDelayMs(0, 0))
        assertEquals(600L, NetworkRetryPolicy.backoffDelayMs(1, 0))
        assertEquals(1_200L, NetworkRetryPolicy.backoffDelayMs(2, 0))
        assertEquals(2_400L, NetworkRetryPolicy.backoffDelayMs(3, 0))
        assertEquals(4_000L, NetworkRetryPolicy.backoffDelayMs(4, 0))
        assertEquals(4_000L, NetworkRetryPolicy.backoffDelayMs(10, 0))

        // Rate-limited 429 backs off more aggressively
        assertEquals(2_000L, NetworkRetryPolicy.backoffDelayMs(0, 429))
        assertEquals(4_000L, NetworkRetryPolicy.backoffDelayMs(1, 429))
    }
}
