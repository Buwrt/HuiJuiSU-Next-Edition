package com.huijui.sunext.edition.core.root

import org.junit.Assert.*
import org.junit.Test

class RootAuditProviderTest {
    @Test fun unrelatedPackageLogIsNotAnAuditEvent() {
        assertNull(RootAuditProvider.parseLogLine("11-27 10:00:00.000 123 123 I PackageManager: com.example.app updated", "Magisk"))
    }

    @Test fun grantEventParsesPackageUidAndTimestamp() {
        val event = RootAuditProvider.parseLogLine(
            "11-27 10:00:00.123 123 123 I su: granted root to uid 10123 (com.example.app)",
            "Magisk"
        )
        requireNotNull(event)
        assertEquals("com.example.app", event.packageName)
        assertEquals(10123, event.uid)
        assertEquals(true, event.granted)
        assertTrue(event.timestamp > 0)
    }

    @Test fun denialKeywordsTakePrecedence() {
        val event = RootAuditProvider.parseLogLine(
            "11-27 10:00:01.000 123 123 W superuser: request denied for com.example.app",
            "KSU"
        )
        requireNotNull(event)
        assertEquals(false, event.granted)
    }

    @Test fun requestWithoutAnExplicitDecisionStaysPending() {
        val event = RootAuditProvider.parseLogLine(
            "11-27 10:00:02.000 123 123 I su: request from uid 10123 (com.example.app)",
            "Magisk"
        )
        requireNotNull(event)
        assertNull(event.granted)
    }

    @Test fun denialWinsWhenBothDecisionWordsAppear() {
        val event = RootAuditProvider.parseLogLine(
            "11-27 10:00:03.000 123 123 W superuser: grant request denied for com.example.app",
            "KSU"
        )
        requireNotNull(event)
        assertEquals(false, event.granted)
    }

    @Test fun explicitNotGrantedIsDenied() {
        val event = RootAuditProvider.parseLogLine(
            "11-27 10:00:04.000 123 123 W superuser: app request not granted to com.example.app",
            "KSU"
        )
        requireNotNull(event)
        assertEquals(false, event.granted)
    }

    @Test fun malformedOrBlankLinesAreIgnored() {
        assertNull(RootAuditProvider.parseLogLine("", "Magisk"))
        assertNull(RootAuditProvider.parseLogLine("root grant with no package", "Magisk"))
    }

    @Test fun aGrantRequestIsNotAnAuthorizationDecision() {
        val entry = RootAuditProvider.parseLogLine(
            "11-27 10:00:05.000 123 123 I su: grant request from uid 10123 (com.example.app)", "Magisk"
        )
        requireNotNull(entry)
        assertNull(entry.granted)
    }

    @Test fun explicitDecisionStillWinsWithinAGrantRequestEvent() {
        for ((decision, expected) in listOf("granted" to true, "denied" to false)) {
            val entry = RootAuditProvider.parseLogLine(
                "11-27 10:00:06.000 123 123 I su: grant request $decision for uid 10123 (com.example.app)", "Magisk"
            )
            requireNotNull(entry)
            assertEquals(expected, entry.granted)
        }
    }

    @Test fun questionAboutAnAllowDecisionStaysPending() {
        val entry = RootAuditProvider.parseLogLine(
            "11-27 10:00:07.000 123 123 I superuser: root access allowed? pkg=com.example.app uid=10123", "KSU"
        )
        requireNotNull(entry)
        assertNull(entry.granted)
    }

    @Test fun packageWordsDoNotInventAGrantOrDenial() {
        for (suffix in listOf("grant", "granted", "allow", "allowed", "deny", "denied", "rejected")) {
            val entry = RootAuditProvider.parseLogLine(
                "11-27 10:00:08.000 123 123 I su: request from uid 10123 (com.example.$suffix)", "Magisk"
            )
            requireNotNull(entry)
            assertNull("package suffix $suffix must not be an outcome", entry.granted)
        }
    }

    @Test fun aPackageNamedLogTagDoesNotReplaceTheRequestingPackage() {
        val entry = RootAuditProvider.parseLogLine(
            "11-27 10:00:09.000 123 123 I com.topjohnwu.magisk: su: granted root to uid 10123 (com.example.app)", "Magisk"
        )
        requireNotNull(entry)
        assertEquals("com.example.app", entry.packageName)
        assertEquals(true, entry.granted)
    }

    @Test fun terseBackendGrantAndDenyEventsRemainDecisions() {
        for ((verb, expected) in listOf("grant" to true, "allow" to true, "deny" to false, "reject" to false)) {
            val entry = RootAuditProvider.parseLogLine(
                "11-27 10:00:10.000 123 123 I huijui: $verb uid=10123 pkg=com.example.app", "HUI"
            )
            requireNotNull(entry)
            assertEquals(expected, entry.granted)
        }
    }

    @Test fun rootAndSuRequestNounsAreNotCompactBackendDecisions() {
        for (verb in listOf("grant", "allow", "deny", "reject", "refuse")) {
            for (kind in listOf("root", "su")) {
                val entry = RootAuditProvider.parseLogLine(
                    "11-27 10:00:11.000 123 123 I su: $verb $kind request from uid 10123 (com.example.app)", "Magisk"
                )
                requireNotNull(entry)
                assertNull("$verb $kind request has no explicit outcome", entry.granted)
            }
        }
    }

    @Test fun compactDecisionsCanNameRootBeforeAnExplicitUidTarget() {
        for ((verb, expected) in listOf("grant" to true, "deny" to false)) {
            val entry = RootAuditProvider.parseLogLine(
                "11-27 10:00:12.000 123 123 I huijui: $verb root to uid=10123 pkg=com.example.app", "HUI"
            )
            requireNotNull(entry)
            assertEquals(expected, entry.granted)
        }
    }
}
