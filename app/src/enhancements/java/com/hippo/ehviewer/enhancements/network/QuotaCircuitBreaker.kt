package com.hippo.ehviewer.enhancements.network

import java.util.concurrent.atomic.AtomicLong

/**
 * Lightweight gallery-wide circuit breaker for E-Hentai 509 (Image Limit Exceeded) responses.
 *
 * When one worker receives a 509, background preloads are immediately paused during the
 * cooldown window so remaining workers do not hammer E-Hentai with doomed requests.
 * Explicit user-initiated manual retries immediately reset the breaker.
 */
class QuotaCircuitBreaker(
    private val cooldownMs: Long = DEFAULT_COOLDOWN_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    companion object {
        const val DEFAULT_COOLDOWN_MS = 60_000L
    }

    private val openUntilMs = AtomicLong(0L)

    fun record509() {
        openUntilMs.set(clockMs() + cooldownMs)
    }

    fun isOpen(): Boolean = clockMs() < openUntilMs.get()

    fun remainingCooldownMs(): Long = (openUntilMs.get() - clockMs()).coerceAtLeast(0L)

    fun resetOnManualRetry() {
        openUntilMs.set(0L)
    }
}
