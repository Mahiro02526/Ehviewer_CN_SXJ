package com.hippo.ehviewer.enhancements.network

/**
 * Pure retry & backoff policy for image fetches to prevent tight 5x retry storms
 * that waste E-Hentai page HTML quota and H@H node requests.
 */
object NetworkRetryPolicy {

    const val MAX_ATTEMPTS_TRANSIENT = 4
    const val MAX_ATTEMPTS_STALE_LINK = 3 // Initial + 2 H@H ?nl= failovers

    /**
     * Returns true if an HTTP status code should never be retried automatically.
     */
    @JvmStatic
    fun isNonRetryableHttpCode(code: Int): Boolean = when (code) {
        400, 401, 410, 451 -> true
        else -> false
    }

    /**
     * Returns the maximum number of total attempts allowed for a given failure HTTP status
     * (pass 0 for non-HTTP socket/IO failures).
     */
    @JvmStatic
    fun maxAttemptsForCode(httpCode: Int): Int = when {
        isNonRetryableHttpCode(httpCode) -> 1
        httpCode == 403 || httpCode == 404 -> MAX_ATTEMPTS_STALE_LINK
        httpCode == 429 -> 2
        else -> MAX_ATTEMPTS_TRANSIENT
    }

    /**
     * Computes capped exponential backoff delay in milliseconds before retry [attemptIndex] (0-based).
     */
    @JvmStatic
    fun backoffDelayMs(attemptIndex: Int, httpCode: Int = 0): Long {
        if (attemptIndex < 0) return 0L
        val base = if (httpCode == 429) 2_000L else 300L
        val shift = attemptIndex.coerceAtMost(4)
        return (base shl shift).coerceAtMost(4_000L)
    }
}
