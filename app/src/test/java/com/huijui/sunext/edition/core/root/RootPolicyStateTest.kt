package com.huijui.sunext.edition.core.root

import org.junit.Assert.*
import org.junit.Test

class RootPolicyStateTest {
    @Test fun onlyConfirmedStateExposesGrantsAndEnablesManagement() {
        val confirmed = RootPolicyState.Confirmed(RootManager.MAGISK, setOf("com.example.app"))
        assertEquals(setOf("com.example.app"), confirmed.confirmedPackages)
        assertTrue(confirmed.canManage)
        for (state in listOf(RootPolicyState.Loading, RootPolicyState.Unsupported("unsupported"), RootPolicyState.Failed("failed"))) {
            assertTrue(state.confirmedPackages.isEmpty())
            assertFalse(state.canManage)
        }
    }

    @Test fun confirmedEmptySetIsDistinctFromUnsupportedOrFailed() {
        val empty = RootPolicyState.Confirmed(RootManager.MAGISK, emptySet())
        assertTrue(empty.canManage)
        assertFalse(RootPolicyState.Unsupported("use original manager").canManage)
        assertFalse(RootPolicyState.Failed("retry").canManage)
    }

    @Test fun parsesDistinctUidRowsAndValidEmptyResult() {
        assertEquals(setOf(10001, 10002), parseGrantedUidRows("uid=10001\nuid=10002\nuid=10001\n"))
        assertEquals(emptySet<Int>(), parseGrantedUidRows("\n"))
    }

    @Test fun rejectsMalformedOrPartialPolicyOutput() {
        assertNull(parseGrantedUidRows("uid=10001\nerror: denied"))
        assertNull(parseGrantedUidRows("uid=-1"))
        assertNull(parseGrantedUidRows("uid=9999999999999999"))
        assertNull(parseGrantedUidRows("uid=10001|policy=2"))
    }
    @Test fun grantResultMustMatchTheFinalBackendSnapshot() {
        val state = RootPolicyState.Confirmed(RootManager.MAGISK, setOf("com.example.granted"))
        assertTrue(state.confirmsGrant("com.example.granted", true))
        assertFalse(state.confirmsGrant("com.example.granted", false))
        assertTrue(state.confirmsGrant("com.example.revoked", false))
        assertFalse(state.confirmsGrant("com.example.revoked", true))
    }

    @Test fun unconfirmedResultsNeverConfirmEvenARevocationRequest() {
        for (state in listOf(RootPolicyState.Loading, RootPolicyState.Unsupported("unsupported"),
            RootPolicyState.Failed("failed"))) {
            assertFalse(state.confirmsGrant("com.example.app", true))
            assertFalse(state.confirmsGrant("com.example.app", false))
        }
    }

    @Test fun grantConfirmationUsesTheRequestedPackageRatherThanAnyGrantedApp() {
        val state = RootPolicyState.Confirmed(RootManager.MAGISK, setOf("com.example.other"))
        assertFalse(state.confirmsGrant("com.example.requested", true))
        assertTrue(state.confirmsGrant("com.example.requested", false))
    }

    @Test fun oldConfirmedSnapshotIsHiddenWhenRootIsUnconfirmedOrProviderChanges() {
        val confirmed = RootPolicyState.Confirmed(RootManager.MAGISK, setOf("com.example.app"))
        val working = HuiRootStatus.Working(HuiEngine.BORROWED, RootManager.MAGISK, "test")
        val health = RootProbeHealth(RootProbeOutcome.VERIFIED)
        assertEquals(confirmed, confirmed.forVerifiedRoot(working, health))
        for (outcome in listOf(RootProbeOutcome.CHECKING, RootProbeOutcome.INCOMPLETE, RootProbeOutcome.FAILED, RootProbeOutcome.CANCELLED)) {
            val visible = confirmed.forVerifiedRoot(working, health.copy(outcome = outcome))
            assertTrue(visible.confirmedPackages.isEmpty())
            assertFalse(visible.canManage)
        }
        val changed = working.copy(manager = RootManager.KERNELSU)
        assertFalse(confirmed.forVerifiedRoot(changed, health).canManage)
        assertFalse(confirmed.forVerifiedRoot(HuiRootStatus.Unknown, health).canManage)
    }

}
