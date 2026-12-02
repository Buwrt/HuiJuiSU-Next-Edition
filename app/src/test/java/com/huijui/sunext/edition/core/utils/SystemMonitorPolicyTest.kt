package com.huijui.sunext.edition.core.utils

import org.junit.Assert.*
import org.junit.Test

class SystemMonitorPolicyTest {
    @Test fun disabledOptInNeverRunsAfterStickyRestartOrScreenOn() {
        for (interactive in listOf(false, true)) {
            for (battery in listOf(5, 15, 16, 100, Int.MIN_VALUE)) {
                assertEquals(SystemMonitorState.DISABLED, systemMonitorState(false, interactive, battery))
            }
        }
    }

    @Test fun restartWhileScreenIsOffPausesUntilItBecomesInteractive() {
        assertEquals(SystemMonitorState.SCREEN_OFF, systemMonitorState(true, false, 80))
        assertEquals(SystemMonitorState.ACTIVE, systemMonitorState(true, true, 80))
    }

    @Test fun screenOnCannotBypassLowBatteryPauseAndRecoveryNeedsNoNewOptIn() {
        for (battery in listOf(0, 1, 14, 15)) {
            assertEquals(SystemMonitorState.LOW_BATTERY, systemMonitorState(true, true, battery))
        }
        // The same enabled setting resumes after battery recovery.
        assertEquals(SystemMonitorState.ACTIVE, systemMonitorState(true, true, 16))
        assertEquals(SystemMonitorState.SCREEN_OFF, systemMonitorState(true, false, 16))
    }

    @Test fun unknownBatteryCapacityIsNotMisreportedAsZeroCharge() {
        assertEquals(SystemMonitorState.ACTIVE, systemMonitorState(true, true, Int.MIN_VALUE))
        assertEquals(SystemMonitorState.ACTIVE, systemMonitorState(true, true, -1))
        assertEquals(SystemMonitorState.SCREEN_OFF, systemMonitorState(true, false, Int.MIN_VALUE))
    }
}
