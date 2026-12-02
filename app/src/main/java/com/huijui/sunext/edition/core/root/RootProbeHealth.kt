package com.huijui.sunext.edition.core.root

import kotlinx.coroutines.CancellationException

/** Result of the latest attempt, separate from the last confirmed Root observation. */
enum class RootProbeOutcome {
    NEVER_CHECKED, CHECKING, VERIFIED, NOT_GRANTED, INCOMPLETE, FAILED, LOCKED, CANCELLED
}

/** All timestamps are monotonic elapsed time, never wall-clock dates. */
data class RootProbeHealth(
    val outcome: RootProbeOutcome = RootProbeOutcome.NEVER_CHECKED,
    val checkedAtElapsedMs: Long? = null,
    val lastConfirmedAtElapsedMs: Long? = null,
    val detail: String = "尚未检查 Root"
) {
    val isVerified: Boolean get() = outcome == RootProbeOutcome.VERIFIED

    internal fun record(outcome: RootProbeOutcome, nowElapsedMs: Long, detail: String): RootProbeHealth = copy(
        outcome = outcome,
        checkedAtElapsedMs = if (outcome == RootProbeOutcome.CHECKING) checkedAtElapsedMs else nowElapsedMs,
        lastConfirmedAtElapsedMs = if (outcome == RootProbeOutcome.VERIFIED) nowElapsedMs else lastConfirmedAtElapsedMs,
        detail = detail
    )
}

/** Optional provider identification may fail; caller cancellation is never a provider failure. */
internal suspend fun <T> rootProbeOrFallback(fallback: T, block: suspend () -> T): T = try {
    block()
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    fallback
}

/** A single negative after working Root is unconfirmed, never stale Working. */
internal fun rootStatusAfterNegative(hadVerifiedRoot: Boolean, consecutiveFailures: Int): HuiRootStatus {
    require(consecutiveFailures > 0)
    return if (!hadVerifiedRoot || consecutiveFailures >= 2) HuiRootStatus.NotRooted else HuiRootStatus.Unknown
}
