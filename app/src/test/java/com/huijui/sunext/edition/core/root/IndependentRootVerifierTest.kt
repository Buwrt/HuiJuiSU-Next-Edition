package com.huijui.sunext.edition.core.root

import org.junit.Assert.*
import org.junit.Test

/**
 * 锁定「真正独立」的分级判定：防止把外部内核包装成独立管理器，
 * 也防止因为装了上游 APatch 的 apd 就宣称系统层已经自主。
 */
class IndependentRootVerifierTest {

    private fun fullEvidence() = IndependentRootVerifier.Evidence(
        mode = KernelPatchMode.MANAGER,
        kernelPatchVersion = 999L,  // 仅表示「版本码已回读且非零」
        uid = 0,
        commandOk = true,
        suListReadable = true,
        kernelSuPath = "/system/bin/su",
        systemPatchInstalled = true
    )

    @Test fun managerWithRealRootIsLevelOneIndependent() {
        val r = IndependentRootVerifier.classify(fullEvidence())
        assertEquals(IndependentRootVerifier.Verdict.KERNEL_MANAGER, r.verdict)
        assertTrue(r.level1)
        assertTrue(r.blockers.isEmpty())
        assertTrue(r.headline.contains("已独立生效"))
    }

    @Test fun installingUpstreamApdNeverMakesLevelTwoTrue() {
        val r = IndependentRootVerifier.classify(fullEvidence().copy(systemPatchInstalled = true))
        assertFalse("apd 来自 APatch Release，不能算系统层自主", r.level2)
        assertFalse("kpimg 来自 KernelPatch Release，不能算内核实现自主", r.level3)
        assertTrue(r.higherLevelGaps.any { it.startsWith("L2") })
        assertTrue(r.higherLevelGaps.any { it.startsWith("L3") })
    }

    @Test fun companionIsNeverReportedAsIndependentManager() {
        val r = IndependentRootVerifier.classify(fullEvidence().copy(mode = KernelPatchMode.COMPANION))
        assertEquals(IndependentRootVerifier.Verdict.EXTERNAL_KERNEL, r.verdict)
        assertFalse(r.level1)
        assertTrue(r.blockers.any { it.contains("不是本应用刷入") })
    }

    @Test fun offlineStaysOffline() {
        val r = IndependentRootVerifier.classify(fullEvidence().copy(mode = KernelPatchMode.OFFLINE))
        assertEquals(IndependentRootVerifier.Verdict.OFFLINE, r.verdict)
        assertFalse(r.level1)
    }

    @Test fun certifiedKernelWithoutUidZeroIsNotProvenRoot() {
        val r = IndependentRootVerifier.classify(fullEvidence().copy(uid = 10123))
        assertEquals(IndependentRootVerifier.Verdict.ROOT_NOT_PROVEN, r.verdict)
        assertFalse(r.level1)
        assertTrue(r.blockers.any { it.contains("uid") })
    }

    @Test fun failedIdCommandCannotEstablishRoot() {
        val r = IndependentRootVerifier.classify(fullEvidence().copy(commandOk = false, uid = 0))
        assertEquals(IndependentRootVerifier.Verdict.ROOT_NOT_PROVEN, r.verdict)
        assertFalse(r.level1)
    }

    @Test fun missingKernelEvidenceBlocksLevelOne() {
        val r = IndependentRootVerifier.classify(
            fullEvidence().copy(kernelPatchVersion = 0L, suListReadable = false, kernelSuPath = "")
        )
        assertEquals(IndependentRootVerifier.Verdict.ROOT_NOT_PROVEN, r.verdict)
        assertEquals(3, r.blockers.size)
    }

    @Test fun flagsAreExplicitlyOffByDefault() {
        assertFalse(IndependentRootVerifier.SYSTEM_LAYER_OWNED)
        assertFalse(IndependentRootVerifier.KERNEL_IMPLEMENTATION_OWNED)
    }
}
