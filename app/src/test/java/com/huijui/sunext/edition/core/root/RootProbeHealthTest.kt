package com.huijui.sunext.edition.core.root

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.*
import org.junit.Test

class RootProbeHealthTest {
    @Test fun initialAndCheckingStatesNeverClaimConfirmedRoot() {
        val initial = RootProbeHealth()
        assertFalse(initial.isVerified)
        assertNull(initial.checkedAtElapsedMs)
        val checking = initial.record(RootProbeOutcome.CHECKING, 10L, "checking")
        assertFalse(checking.isVerified)
        assertNull(checking.checkedAtElapsedMs)
        assertNull(checking.lastConfirmedAtElapsedMs)
    }

    @Test fun verifiedObservationSetsBothMonotonicTimestamps() {
        val verified = RootProbeHealth().record(RootProbeOutcome.VERIFIED, 100L, "ok")
        assertTrue(verified.isVerified)
        assertEquals(100L, verified.checkedAtElapsedMs)
        assertEquals(100L, verified.lastConfirmedAtElapsedMs)
    }

    @Test fun timeoutRetainsHistoryWithoutClaimingCurrentRoot() {
        val verified = RootProbeHealth().record(RootProbeOutcome.VERIFIED, 100L, "ok")
        val timedOut = verified.record(RootProbeOutcome.INCOMPLETE, 200L, "timeout")
        assertFalse(timedOut.isVerified)
        assertEquals(200L, timedOut.checkedAtElapsedMs)
        assertEquals(100L, timedOut.lastConfirmedAtElapsedMs)
        val again = timedOut.record(RootProbeOutcome.INCOMPLETE, 300L, "timeout")
        assertEquals(100L, again.lastConfirmedAtElapsedMs)
    }

    @Test fun checkingAgainDoesNotFalsifyLastCompletedAttemptTime() {
        val previous = RootProbeHealth().record(RootProbeOutcome.VERIFIED, 100L, "ok")
        val checking = previous.record(RootProbeOutcome.CHECKING, 200L, "checking")
        assertFalse(checking.isVerified)
        assertEquals(100L, checking.checkedAtElapsedMs)
        assertEquals(100L, checking.lastConfirmedAtElapsedMs)
    }

    @Test fun failedDeniedLockedAndCancelledAttemptsInvalidateConfirmation() {
        val previous = RootProbeHealth().record(RootProbeOutcome.VERIFIED, 100L, "ok")
        for (outcome in listOf(RootProbeOutcome.FAILED, RootProbeOutcome.NOT_GRANTED,
            RootProbeOutcome.LOCKED, RootProbeOutcome.CANCELLED)) {
            val next = previous.record(outcome, 200L, "not verified")
            assertFalse(outcome.name, next.isVerified)
            assertEquals(100L, next.lastConfirmedAtElapsedMs)
        }
    }

    @Test fun successfulRetryReplacesPreviousConfirmationTime() {
        val previous = RootProbeHealth().record(RootProbeOutcome.VERIFIED, 100L, "ok")
            .record(RootProbeOutcome.INCOMPLETE, 200L, "timeout")
        val retried = previous.record(RootProbeOutcome.VERIFIED, 300L, "ok again")
        assertTrue(retried.isVerified)
        assertEquals(300L, retried.lastConfirmedAtElapsedMs)
    }

    @Test fun firstNegativeAfterWorkingRootIsUnconfirmedAndSecondConfirmsAbsence() {
        val first = rootStatusAfterNegative(hadVerifiedRoot = true, consecutiveFailures = 1)
        assertEquals(HuiRootStatus.Unknown, first)
        assertFalse(first.isWorking)
        assertEquals(HuiRootStatus.NotRooted, rootStatusAfterNegative(true, 2))
    }

    @Test fun initialCompleteNegativeDoesNotPretendToBeChecking() {
        assertEquals(HuiRootStatus.NotRooted, rootStatusAfterNegative(false, 1))
    }

    @Test fun optionalProviderFailureReturnsUnknownFallback() = runBlocking {
        val result = rootProbeOrFallback(RootManager.UNKNOWN) { throw IllegalStateException("query failed") }
        assertEquals(RootManager.UNKNOWN, result)
    }

    @Test fun optionalProviderLookupPreservesCallerCancellation() = runBlocking {
        val cancellation = CancellationException("screen closed")
        try {
            rootProbeOrFallback(RootManager.UNKNOWN) { throw cancellation }
            fail("Cancellation was swallowed")
        } catch (actual: CancellationException) {
            assertSame(cancellation, actual)
        }
    }

    @Test fun providerFallbackCannotSwallowItsDeadline() = runBlocking {
        var fellBack = false
        val result = withTimeoutOrNull(25L) {
            rootProbeOrFallback("unknown") { awaitCancellation() }.also { fellBack = true }
        }
        assertNull(result)
        assertFalse(fellBack)
    }
}
