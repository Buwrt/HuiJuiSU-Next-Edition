package com.huijui.sunext.edition.core.utils

import com.huijui.sunext.edition.core.root.HuiEngine
import com.huijui.sunext.edition.core.root.HuiRootStatus
import com.huijui.sunext.edition.core.root.RootManager
import org.junit.Assert.*
import org.junit.Test

class SystemGuardianTest {
    private val working = HuiRootStatus.Working(
        HuiEngine.BORROWED, RootManager.MAGISK, "Root command verified"
    )

    private fun notices(vararg observations: HuiRootStatus): List<RootAvailabilityNotice> {
        var lossNotified = false
        return observations.mapNotNull { status ->
            rootAvailabilityNotice(status, lossNotified)?.also {
                lossNotified = it == RootAvailabilityNotice.LOST
            }
        }
    }

    @Test fun incompleteProbeBetweenSuccessfulChecksDoesNotReportLossOrRecovery() {
        // Timeouts, cancelled checks and failed reads are published as Unknown.
        assertTrue(notices(working, HuiRootStatus.Unknown, HuiRootStatus.Unknown, working).isEmpty())
    }

    @Test fun onlyConfirmedLossAndRecoveryNotifyOnceAcrossUnconfirmedChecks() {
        assertEquals(
            listOf(RootAvailabilityNotice.LOST, RootAvailabilityNotice.RESTORED),
            notices(
                working,
                HuiRootStatus.NotRooted,
                HuiRootStatus.Unknown,
                HuiRootStatus.NotRooted,
                working,
                working
            )
        )
    }

    @Test fun unknownAndLockedResultsPreserveEitherPriorNotificationState() {
        for (notified in listOf(false, true)) {
            assertNull(rootAvailabilityNotice(HuiRootStatus.Unknown, notified))
            assertNull(rootAvailabilityNotice(HuiRootStatus.Locked(1_000L), notified))
        }
    }

    @Test fun alreadyMissingRootIsReportedOnceWithoutAnInitialRecoveryNotice() {
        assertTrue(notices(working, working).isEmpty())
        assertEquals(
            listOf(RootAvailabilityNotice.LOST),
            notices(HuiRootStatus.Unknown, HuiRootStatus.NotRooted, HuiRootStatus.NotRooted)
        )
    }
}
