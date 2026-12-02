package com.huijui.sunext.edition.core.root

import org.junit.Assert.*
import org.junit.Test

class RootMigrationPlanTest {
    private fun working(manager: RootManager, engine: HuiEngine = HuiEngine.BORROWED) =
        HuiRootStatus.Working(engine, manager, "test")
    private val verified = RootProbeHealth(RootProbeOutcome.VERIFIED, 100L, 100L, "uid=0 confirmed")

    @Test fun neverCheckedDoesNotTrustRememberedProvider() {
        val plan = RootMigrationPlan.assess(working(RootManager.MAGISK), RootProbeHealth(), 200L)
        assertFalse(plan.rootCommandsReady)
        assertFalse(plan.policyAdapterAvailable)
        assertEquals(RootManager.UNKNOWN, plan.provider)
    }

    @Test fun timedOutObservationCannotBorrowHistoricalConfirmation() {
        val timeout = verified.copy(outcome = RootProbeOutcome.INCOMPLETE, checkedAtElapsedMs = 200L)
        val plan = RootMigrationPlan.assess(working(RootManager.MAGISK), timeout, 200L)
        assertFalse(plan.rootCommandsReady)
        assertFalse(plan.policyAdapterAvailable)
    }

    @Test fun kernelSuCommandAccessDoesNotClaimPolicyMigration() {
        val plan = RootMigrationPlan.assess(working(RootManager.KERNELSU), verified, 200L)
        assertTrue(plan.rootCommandsReady)
        assertFalse(plan.policyAdapterAvailable)
        assertFalse(plan.nativeCommandChannel)
    }

    @Test fun apatchCommandAccessDoesNotClaimIndependentAuthorization() {
        val plan = RootMigrationPlan.assess(working(RootManager.APATCH), verified, 200L)
        assertTrue(plan.rootCommandsReady)
        assertFalse(plan.policyAdapterAvailable)
        assertFalse(plan.nativeCommandChannel)
    }

    @Test fun magiskAdapterRequiresConfirmedCommandAccess() {
        val plan = RootMigrationPlan.assess(working(RootManager.MAGISK), verified, 200L)
        assertTrue(plan.rootCommandsReady)
        assertTrue(plan.policyAdapterAvailable)
        assertFalse(plan.nativeCommandChannel)
    }

    @Test fun unknownProviderDoesNotSelectPolicyWriteTarget() {
        val plan = RootMigrationPlan.assess(working(RootManager.UNKNOWN), verified, 200L)
        assertTrue(plan.rootCommandsReady)
        assertFalse(plan.policyAdapterAvailable)
    }

    @Test fun nativeCommandChannelDoesNotImplyPolicyAdapter() {
        val plan = RootMigrationPlan.assess(working(RootManager.HUIJUI, HuiEngine.HUI_NATIVE), verified, 200L)
        assertTrue(plan.rootCommandsReady)
        assertTrue(plan.nativeCommandChannel)
        assertFalse(plan.policyAdapterAvailable)
    }

    @Test fun checkingInvalidatesTransferReadiness() {
        val plan = RootMigrationPlan.assess(working(RootManager.MAGISK), verified.copy(outcome = RootProbeOutcome.CHECKING), 200L)
        assertFalse(plan.rootCommandsReady)
        assertFalse(plan.policyAdapterAvailable)
    }

    @Test fun expiredOrFutureObservationIsNotReadyForMigration() {
        val state = working(RootManager.MAGISK)
        assertFalse(RootMigrationPlan.assess(state, verified, 30_101L).rootCommandsReady)
        assertFalse(RootMigrationPlan.assess(state, verified, 99L).rootCommandsReady)
        assertTrue(RootMigrationPlan.assess(state, verified, 30_100L).rootCommandsReady)
    }
}
