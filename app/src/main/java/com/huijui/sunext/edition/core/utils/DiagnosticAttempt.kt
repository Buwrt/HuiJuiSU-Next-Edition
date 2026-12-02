package com.huijui.sunext.edition.core.utils

import kotlinx.coroutines.CancellationException

/** Optional diagnostics may fail, but closing their caller must stop subsequent work. */
internal suspend fun <T> diagnosticAttempt(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    Result.failure(failure)
}
