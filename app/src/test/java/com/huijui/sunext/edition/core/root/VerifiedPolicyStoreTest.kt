package com.huijui.sunext.edition.core.root

import org.junit.Assert.*
import org.junit.Test

class VerifiedPolicyStoreTest {
    private val working = HuiRootStatus.Working(HuiEngine.BORROWED, RootManager.MAGISK, "verified")
    private val health = RootProbeHealth(RootProbeOutcome.VERIFIED)
    private val confirmed = RootPolicyState.Confirmed(RootManager.MAGISK, setOf("com.example.app"))

    private fun readyStore(onPublished: (RootPolicyState) -> Unit = {}): VerifiedPolicyStore =
        VerifiedPolicyStore(onPublished).also { store ->
            store.updateRoot(working, health)
            store.complete(store.beginRead()!!, confirmed)
        }

    @Test fun initialOrUnconfirmedRootCannotReadOrWriteAConfirmedPolicySnapshot() {
        val store = VerifiedPolicyStore()
        assertNull(store.beginRead())
        assertNull(store.beginRead(requireConfirmed = true))
        assertFalse(store.state.value.canManage)
        assertTrue(store.state.value.confirmedPackages.isEmpty())
    }

    @Test fun checkingHidesTheSnapshotAndSuccessfulSameProviderCheckRestoresIt() {
        val store = readyStore()
        store.updateRoot(working, health.copy(outcome = RootProbeOutcome.CHECKING))
        assertEquals(RootPolicyState.Loading, store.state.value)
        assertTrue(store.state.value.confirmedPackages.isEmpty())
        store.updateRoot(working, health)
        assertEquals(confirmed, store.state.value)
    }

    @Test fun failedOrInvalidatedRootCannotReviveOldGrantsOnSuccessfulRetry() {
        for (outcome in listOf(RootProbeOutcome.INCOMPLETE, RootProbeOutcome.FAILED,
            RootProbeOutcome.CANCELLED, RootProbeOutcome.NOT_GRANTED, RootProbeOutcome.LOCKED)) {
            val store = readyStore()
            store.updateRoot(HuiRootStatus.Unknown, health.copy(outcome = outcome))
            assertTrue(store.state.value.confirmedPackages.isEmpty())
            store.updateRoot(working, health)
            assertFalse(store.state.value.canManage)
            assertNull(store.beginRead(requireConfirmed = true))
        }
    }

    @Test fun staleInflightReadCannotReplaceNewEnvironmentOrClaimWriteSuccess() {
        val store = readyStore()
        val oldLease = store.beginRead()!!
        store.updateRoot(HuiRootStatus.Unknown, health.copy(outcome = RootProbeOutcome.INCOMPLETE))
        store.updateRoot(working, health)
        val fresh = confirmed.copy(packages = setOf("com.example.new"))
        store.complete(store.beginRead()!!, fresh)
        val obsolete = store.complete(oldLease, confirmed)
        assertFalse(obsolete.canManage)
        assertEquals(fresh, store.state.value)
    }

    @Test fun providerChangesInvalidatePriorSnapshotAndUnexpectedReadProviderIsRejected() {
        val store = readyStore()
        store.updateRoot(working.copy(manager = RootManager.MAGISK_ALPHA), health)
        assertFalse(store.state.value.canManage)
        val lease = store.beginRead()!!
        assertFalse(store.complete(lease, confirmed).canManage)
        assertTrue(store.state.value.confirmedPackages.isEmpty())
    }

    @Test fun writeRequiresAConfirmedSnapshotAndCompatibilityProjectionSharesInvalidation() {
        var projected = emptySet<String>()
        val store = readyStore { projected = it.confirmedPackages }
        assertEquals(confirmed.packages, projected)
        val lease = store.beginRead(requireConfirmed = true)!!
        assertTrue(projected.isEmpty())
        store.complete(lease, confirmed)
        assertEquals(confirmed.packages, projected)
        store.updateRoot(HuiRootStatus.Unknown, health.copy(outcome = RootProbeOutcome.FAILED))
        assertTrue(projected.isEmpty())
        assertNull(store.beginRead(requireConfirmed = true))
    }
}
