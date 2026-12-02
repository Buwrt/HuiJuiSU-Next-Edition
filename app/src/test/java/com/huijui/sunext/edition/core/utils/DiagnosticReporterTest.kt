package com.huijui.sunext.edition.core.utils

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.*
import org.junit.Test

class DiagnosticReporterTest {
    @Test fun optionalReadFailureRemainsInspectable() = runBlocking {
        val failure = IllegalStateException("read failed")
        val result = diagnosticAttempt<String> { throw failure }
        assertSame(failure, result.exceptionOrNull())
        assertEquals("fallback", result.getOrDefault("fallback"))
    }

    @Test fun cancellingReportDoesNotContinueToAnotherDiagnosticSection() = runBlocking {
        var continued = false
        val result = withTimeoutOrNull(25L) {
            diagnosticAttempt { awaitCancellation() }
            continued = true
            "completed"
        }
        assertNull(result)
        assertFalse(continued)
    }

    @Test fun explicitCallerCancellationIsNeverTurnedIntoAReadFailure() = runBlocking {
        val cancellation = CancellationException("report closed")
        try {
            diagnosticAttempt<String> { throw cancellation }
            fail("Cancellation was swallowed")
        } catch (actual: CancellationException) {
            assertSame(cancellation, actual)
        }
    }
}
