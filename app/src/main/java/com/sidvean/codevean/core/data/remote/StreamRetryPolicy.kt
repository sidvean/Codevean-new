package com.sidvean.codevean.core.data.remote

import java.io.IOException
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.random.Random

/**
 * Tracks per-agent-run retry budgets to prevent thundering-herd retry amplification
 * against the Azure Copilot Bridge and upstream AI providers.
 */
class RunRetryBudget(
    val maxTotalRetries: Int = StreamRetryPolicy.MAX_GLOBAL_RETRIES
) {
    var totalRetriesUsed: Int = 0
        private set
    var http429RetriesUsed: Int = 0
        private set
    var http503RetriesUsed: Int = 0
        private set
    var transientNoBytesRetriesUsed: Int = 0
        private set

    fun canRetryGlobal(): Boolean = totalRetriesUsed < maxTotalRetries

    internal fun record429Retry() {
        http429RetriesUsed++
        totalRetriesUsed++
    }

    internal fun record503Retry() {
        http503RetriesUsed++
        totalRetriesUsed++
    }

    internal fun recordTransientNoBytesRetry() {
        transientNoBytesRetriesUsed++
        totalRetriesUsed++
    }
}

data class StreamRetryDecision(
    val shouldRetry: Boolean,
    val delayMs: Long = 0L,
    val reason: String = ""
)

/**
 * Locked anti-thundering-herd retry matrix for AI streaming rounds:
 * - Global cap: max `3` retries per entire agent run.
 * - HTTP `503`: `0` retries if response body indicates bridge capacity / queue full;
 *   otherwise max `1` retry after `5s + rand(0..5s)`.
 * - HTTP `504`: `0` retries.
 * - HTTP `502` or `IOException` / `NetworkUnavailable`: max `1` retry after `1.5s..2s`
 *   ONLY when `0` SSE bytes/output were received.
 * - HTTP `429`: max `2` retries honoring `Retry-After` clamped to `[2s, 30s]`
 *   (fallback `3s -> 9s` with `±50%` jitter).
 */
object StreamRetryPolicy {

    const val MAX_GLOBAL_RETRIES: Int = 3
    const val MAX_HTTP_429_RETRIES: Int = 2
    const val MAX_HTTP_503_RETRIES: Int = 1
    const val MAX_TRANSIENT_NO_BYTES_RETRIES: Int = 1

    const val MIN_RETRY_AFTER_MS: Long = 2_000L
    const val MAX_RETRY_AFTER_MS: Long = 30_000L
    const val HTTP_503_BASE_DELAY_MS: Long = 5_000L
    const val HTTP_503_MAX_JITTER_MS: Long = 5_000L
    const val HTTP_502_IO_BASE_DELAY_MS: Long = 1_500L
    const val HTTP_502_IO_MAX_JITTER_MS: Long = 500L

    private val BRIDGE_CAPACITY_REGEX = Regex(
        """(?i)(bridge\s+capacity|queue\s+(?:is\s+)?full|at\s+capacity|capacity\s+reached|too\s+many\s+concurrent|service\s+overloaded|overloaded|bridge\s+busy|server\s+busy)"""
    )

    fun isBridgeCapacityError(detail: String?): Boolean {
        if (detail.isNullOrBlank()) return false
        return BRIDGE_CAPACITY_REGEX.containsMatchIn(detail)
    }

    /**
     * Parses an HTTP `Retry-After` header (delta-seconds or RFC 1123 HTTP-date)
     * and clamps it to `[2_000L, 30_000L]` milliseconds.
     */
    fun parseRetryAfterHeaderMs(rawHeader: String?, nowEpochMs: Long = System.currentTimeMillis()): Long? {
        val trimmed = rawHeader?.trim().orEmpty()
        if (trimmed.isEmpty()) return null

        trimmed.toLongOrNull()?.let { seconds ->
            if (seconds < 0L) return MIN_RETRY_AFTER_MS
            val ms = if (seconds > Long.MAX_VALUE / 1_000L) MAX_RETRY_AFTER_MS else seconds * 1_000L
            return ms.coerceIn(MIN_RETRY_AFTER_MS, MAX_RETRY_AFTER_MS)
        }
        trimmed.toDoubleOrNull()?.let { secondsDouble ->
            val ms = (secondsDouble.coerceAtLeast(0.0) * 1_000.0).toLong()
            return ms.coerceIn(MIN_RETRY_AFTER_MS, MAX_RETRY_AFTER_MS)
        }
        return runCatching {
            val targetMs = ZonedDateTime.parse(trimmed, DateTimeFormatter.RFC_1123_DATE_TIME)
                .toInstant()
                .toEpochMilli()
            (targetMs - nowEpochMs).coerceIn(MIN_RETRY_AFTER_MS, MAX_RETRY_AFTER_MS)
        }.getOrNull()
    }

    /**
     * Evaluates whether [error] should be retried and, if so, consumes a slot from [budget]
     * and returns the jittered delay in milliseconds.
     */
    fun evaluateAndConsume(
        error: Throwable,
        hasReceivedAnyOutput: Boolean,
        budget: RunRetryBudget,
        random: Random = Random.Default
    ): StreamRetryDecision {
        if (!budget.canRetryGlobal()) {
            return StreamRetryDecision(shouldRetry = false, reason = "global_retry_cap_reached")
        }

        return when (error) {
            is GeminiApiException.RateLimited -> {
                if (budget.http429RetriesUsed >= MAX_HTTP_429_RETRIES) {
                    StreamRetryDecision(shouldRetry = false, reason = "http_429_retry_cap_reached")
                } else {
                    val delayMs = error.retryAfterMs?.coerceIn(MIN_RETRY_AFTER_MS, MAX_RETRY_AFTER_MS)
                        ?: run {
                            val base = if (budget.http429RetriesUsed == 0) 3_000L else 9_000L
                            val jitterFactor = 0.5 + random.nextDouble() // [0.5, 1.5) == ±50%
                            (base * jitterFactor).toLong().coerceIn(MIN_RETRY_AFTER_MS, MAX_RETRY_AFTER_MS)
                        }
                    budget.record429Retry()
                    StreamRetryDecision(shouldRetry = true, delayMs = delayMs, reason = "http_429")
                }
            }

            is GeminiApiException.ServerError -> when (error.httpCode) {
                504 -> StreamRetryDecision(shouldRetry = false, reason = "http_504_no_retry")
                503 -> {
                    if (error.isBridgeCapacity || isBridgeCapacityError(error.detail)) {
                        StreamRetryDecision(shouldRetry = false, reason = "http_503_bridge_capacity_no_retry")
                    } else if (budget.http503RetriesUsed >= MAX_HTTP_503_RETRIES) {
                        StreamRetryDecision(shouldRetry = false, reason = "http_503_retry_cap_reached")
                    } else {
                        val jitter = random.nextLong(0L, HTTP_503_MAX_JITTER_MS + 1L)
                        budget.record503Retry()
                        StreamRetryDecision(
                            shouldRetry = true,
                            delayMs = HTTP_503_BASE_DELAY_MS + jitter,
                            reason = "http_503"
                        )
                    }
                }
                502 -> evaluateNoBytesTransient(hasReceivedAnyOutput, budget, random, "http_502")
                else -> StreamRetryDecision(shouldRetry = false, reason = "http_${error.httpCode}_non_retryable")
            }

            is GeminiApiException.NetworkUnavailable,
            is IOException -> evaluateNoBytesTransient(hasReceivedAnyOutput, budget, random, "io_exception")

            else -> StreamRetryDecision(shouldRetry = false, reason = "non_retryable_error")
        }
    }

    private fun evaluateNoBytesTransient(
        hasReceivedAnyOutput: Boolean,
        budget: RunRetryBudget,
        random: Random,
        reason: String
    ): StreamRetryDecision {
        if (hasReceivedAnyOutput) {
            return StreamRetryDecision(shouldRetry = false, reason = "${reason}_bytes_already_received")
        }
        if (budget.transientNoBytesRetriesUsed >= MAX_TRANSIENT_NO_BYTES_RETRIES) {
            return StreamRetryDecision(shouldRetry = false, reason = "${reason}_retry_cap_reached")
        }
        val jitter = random.nextLong(0L, HTTP_502_IO_MAX_JITTER_MS + 1L)
        budget.recordTransientNoBytesRetry()
        return StreamRetryDecision(
            shouldRetry = true,
            delayMs = HTTP_502_IO_BASE_DELAY_MS + jitter,
            reason = reason
        )
    }
}
