package com.huijui.sunext.edition.core.utils

import com.huijui.sunext.edition.core.root.RootAuditProvider
import org.junit.Assert.*
import org.junit.Test

class RootAuditNotificationTest {
    private fun entry(
        packageName: String = "com.example.one",
        timestamp: Long = 100L,
        granted: Boolean? = true
    ) = RootAuditProvider.AuditEntry(
        timestamp, packageName, packageName, 10_001, granted, "Magisk", "request:$timestamp:$granted"
    )

    private fun report(
        latest: RootAuditProvider.AuditEntry? = entry(),
        count: Int = 10,
        older: RootAuditProvider.AuditEntry? = null
    ) = RootAuditProvider.AuditReport(
        listOfNotNull(latest, older), "Magisk", count, "logcat", true
    )

    @Test fun fullWindowWithSameCountStillUpdatesForNewRequester() {
        val previous = report()
        val next = report(entry(packageName = "com.example.two", timestamp = 200L))
        assertEquals(previous.totalRequests, next.totalRequests)
        assertTrue(shouldUpdateAuditNotification(previous, next))
    }

    @Test fun newRequestFromSameAppAndChangedGrantDecisionBothUpdate() {
        val previous = report()
        assertTrue(shouldUpdateAuditNotification(previous, report(entry(timestamp = 200L))))
        assertTrue(shouldUpdateAuditNotification(previous, report(entry(granted = false))))
    }

    @Test fun identicalLatestRequestDoesNotRewriteNotificationForOlderLogChanges() {
        val previous = report(older = entry("com.example.old", 10L))
        val next = report(older = entry("com.example.other", 20L))
        assertFalse(shouldUpdateAuditNotification(previous, next))
        assertFalse(shouldUpdateAuditNotification(previous, previous))
    }

    @Test fun initialEmptyReportAndCountChangesArePublished() {
        assertTrue(shouldUpdateAuditNotification(null, report(latest = null, count = 0)))
        assertTrue(shouldUpdateAuditNotification(report(), report(count = 9)))
        assertTrue(shouldUpdateAuditNotification(report(), report(latest = null, count = 0)))
    }
}
