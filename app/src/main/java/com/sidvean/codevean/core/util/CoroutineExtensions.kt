package com.sidvean.codevean.core.util

import kotlinx.coroutines.CancellationException

/**
 * Cancellation-safe replacement for [runCatching] inside `suspend` functions.
 * Always rethrows [CancellationException] so structured concurrency cancellation
 * is never swallowed or converted into a failed [Result].
 */
inline fun <T> suspendRunCatching(block: () -> T): Result<T> {
    return try {
        Result.success(block())
    } catch (c: CancellationException) {
        throw c
    } catch (t: Throwable) {
        Result.failure(t)
    }
}
