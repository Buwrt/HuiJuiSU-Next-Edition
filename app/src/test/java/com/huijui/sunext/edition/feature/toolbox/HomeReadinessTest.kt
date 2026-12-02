package com.huijui.sunext.edition.feature.toolbox

import com.huijui.sunext.edition.core.root.*
import org.junit.Assert.*
import org.junit.Test

class HomeReadinessTest {
    private val working = HuiRootStatus.Working(HuiEngine.BORROWED, RootManager.MAGISK, "verified")
    private val health = RootProbeHealth(RootProbeOutcome.VERIFIED, 1_000L, 1_000L, "verified")
    private val policy = RootPolicyState.Confirmed(RootManager.MAGISK, setOf("example.app"))
    @Test fun freshRootAndMatchingPolicyExposeOnlyConfirmedCount() {
        val result = assessHomeReadiness(working, health, policy, 2_000L)
        assertTrue(result.rootReady)
        assertEquals(1, result.grantedCount)
        assertEquals(HomeNextStep.MODULES, result.nextStep)
    }
    @Test fun expiredSuccessCannotKeepGrantsOrReadyActions() {
        val result = assessHomeReadiness(working, health, policy, 31_001L)
        assertFalse(result.rootReady)
        assertNull(result.grantedCount)
        assertEquals(HomeNextStep.CHECK_ROOT, result.nextStep)
        assertEquals("上次检查已过期", result.title)
    }
    @Test fun changedBackendDoesNotExposeOldGrantCount() {
        assertNull(assessHomeReadiness(working, health, RootPolicyState.Confirmed(RootManager.KERNELSU, setOf("old.app")), 2_000L).grantedCount)
    }
    @Test fun incompleteCheckKeepsLocalToolsAndRequestsVerification() {
        val result = assessHomeReadiness(HuiRootStatus.Unknown, health.copy(outcome=RootProbeOutcome.INCOMPLETE), policy, 2_000L)
        assertFalse(result.rootReady)
        assertNull(result.grantedCount)
        assertTrue(result.detail.contains("无需 Root"))
    }
    @Test fun checkingDoesNotDisplayCachedRootAsReady() {
        val result = assessHomeReadiness(working, health.copy(outcome=RootProbeOutcome.CHECKING), policy, 2_000L)
        assertFalse(result.rootReady)
        assertNull(result.grantedCount)
    }
    @Test fun lockedEnvironmentDirectsToDiagnostics() {
        assertEquals(HomeNextStep.DIAGNOSTICS, assessHomeReadiness(HuiRootStatus.Locked(9_000L), health.copy(outcome=RootProbeOutcome.LOCKED), policy, 2_000L).nextStep)
    }
    @Test fun knownHuiCommandDoesNotClaimModuleInstallerExists() {
        val result = assessHomeReadiness(HuiRootStatus.Working(HuiEngine.HUI_NATIVE, RootManager.HUIJUI, "native command"), health, policy, 2_000L)
        assertTrue(result.rootReady)
        assertNull(result.grantedCount)
        assertEquals("HUI 安装协议尚未接入", result.moduleLabel)
        assertEquals(HomeNextStep.CHECK_ROOT, result.nextStep)
    }
    @Test fun aClockBeforeTheObservationCannotMakeItFresh() {
        assertFalse(assessHomeReadiness(working, health, policy, 999L).rootReady)
    }
}
