package com.huijui.sunext.edition.core.root

import org.junit.Assert.*
import org.junit.Test

class RootEngineVerifierTest {
    private val legacyProbe = HuijuiKernel.Probe(alive = true, version = 0x10001, error = 0)
    private val noLegacyProbe = HuijuiKernel.Probe(alive = false, version = 0, error = -38)
    private val rootOutput = "uid=0(root) gid=0(root) groups=0(root)\n"

    private fun observation(
        probe: HuijuiKernel.Probe = legacyProbe,
        moduleLoaded: Boolean = true,
        ok: Boolean = true,
        code: Int = 0,
        output: String = rootOutput,
        complete: Boolean = true,
        inProcess: Boolean = false,
        helper: Boolean = false
    ) = RootEngineVerifier.evaluateObservation(probe, moduleLoaded,
        RootExec.Result(ok, code, output, outputComplete = complete, usedInProcessRoot = inProcess, usedHuiHelper = helper))

    @Test fun legacyHandshakeDoesNotReplaceAWorkingChildCommand() {
        val status = observation(ok = false, code = 1, output = "permission denied", inProcess = true)
        assertFalse(status.isWorking)
        assertTrue(status.kernelAlive)
        assertTrue(status.observationComplete)
        assertFalse(status.rootInProcess)
    }

    @Test fun parentCredentialsDoNotProveChildCredentialsWereRetained() {
        val status = observation(output = "uid=10234(u0_a234) gid=10234(u0_a234)", inProcess = true)
        assertFalse(status.isWorking)
        assertFalse(status.rootInProcess)
    }

    @Test fun borrowedSuSuccessDoesNotBecomeNativeWhenLegacyPingIsAlive() {
        val status = observation(inProcess = false)
        assertTrue(status.isWorking)
        assertEquals("COMPAT", status.mode)
        assertTrue(status.suAvailable)
        assertFalse(status.rootInProcess)
    }

    @Test fun inProcessRootWithLegacyProbeDoesNotEstablishHuiNative() {
        val status = observation(inProcess = true)
        assertTrue(status.isWorking)
        assertEquals("COMPAT", status.mode)
        assertTrue(status.rootInProcess)
        assertFalse(status.huiRootVerified)
        assertFalse(status.suAvailable)
    }

    @Test fun incompleteRootLookingOutputIsNotPositiveOrNegativeAuthorizationEvidence() {
        val status = observation(complete = false, inProcess = true)
        assertFalse(status.isWorking)
        assertFalse(status.observationComplete)
        assertFalse(status.rootInProcess)
        assertEquals("UNKNOWN", status.mode)
    }

    @Test fun timeoutLaunchFailureAndReadFailureAreIncompleteObservations() {
        for (code in listOf(-1, -2, -3)) {
            val status = observation(ok = false, code = code)
            assertFalse(status.isWorking)
            assertFalse(status.observationComplete)
        }
    }

    @Test fun missingSuBinaryIsACompleteNegativeObservation() {
        val status = RootEngineVerifier.evaluateObservation(
            noLegacyProbe,
            moduleLoaded = false,
            RootExec.Result(
                ok = false,
                code = -2,
                out = "启动命令失败：su 不存在",
                outputComplete = false,
                launchFailed = true
            )
        )
        assertFalse(status.isWorking)
        assertTrue(status.observationComplete)
        assertEquals("NONE", status.mode)
    }

    @Test fun loadedStatusModuleAloneDoesNotGrantRoot() {
        val status = observation(probe = noLegacyProbe, output = "uid=10234(u0_a234)")
        assertTrue(status.huiModuleLoaded)
        assertFalse(status.isWorking)
        assertFalse(status.rootInProcess)
    }

    @Test fun warningsContainingUidZeroDoNotReplaceTheActualNonRootIdLine() {
        val status = observation(output = "warning: requested uid=0\nuid=10234(u0_a234)")
        assertFalse(status.isWorking)
    }

    @Test fun conflictingIdRecordsCannotReportWorkingRoot() {
        val status = observation(output = rootOutput + "uid=10234(u0_a234) gid=10234(u0_a234)\n")
        assertFalse(status.isWorking)
        assertFalse(status.rootInProcess)
        assertFalse(status.observationComplete)
    }

    @Test fun successfulMalformedIdIsUnconfirmedRatherThanRevokedRoot() {
        for (output in listOf("", "OK", "uid=0", "uid=0(root) suffix")) {
            val status = observation(output = output)
            assertFalse(status.isWorking)
            assertFalse(status.observationComplete)
            assertEquals("UNKNOWN", status.mode)
        }
    }

    @Test fun aRootedChildWithoutLegacyKernelEvidenceIsNotHuiNative() {
        val status = observation(probe = noLegacyProbe, moduleLoaded = false, inProcess = true)
        assertTrue(status.isWorking)
        assertEquals("COMPAT", status.mode)
        assertFalse(status.kernelAlive)
        assertTrue(status.rootInProcess)
    }

    @Test fun helperSuccessRequiresTheActualHuiIdentityAndBoundManager() {
        val info = HuijuiKernel.BackendInfo(3, 10123, 123L, 1, true, 0)
        val status = observation(probe = HuijuiKernel.Probe(true, 2L shl 16, 0, info), helper = true)
        assertTrue(status.isWorking)
        assertTrue(status.huiRootVerified)
        assertEquals("HUI", status.mode)
        assertFalse(status.rootInProcess)
        assertFalse(status.suAvailable)
        assertFalse(observation(helper = true).huiRootVerified)
    }

    @Test fun unsupportedAndroidConfinementDoesNotBecomeCompatibilitySuccess() {
        val info = HuijuiKernel.BackendInfo(15, 10123, 123L, 1, true, 1)
        val status = observation(probe = HuijuiKernel.Probe(true, 2L shl 16, 0, info),
            helper = true, ok = false, code = 125, output = "HUI_ROOT_ERROR errno=95 detail=unsupported")
        assertFalse(status.isWorking)
        assertFalse(status.huiRootVerified)
        assertFalse(status.suAvailable)
        assertEquals("NONE", status.mode)
        assertTrue(status.message.contains("Android"))
    }

    @Test fun failedExitCannotBeOverriddenByUidZeroInItsOutput() {
        val status = observation(ok = false, code = 7)
        assertFalse(status.isWorking)
        assertTrue(status.observationComplete)
    }

    @Test fun linuxHelperUidZeroCannotEstablishUnsupportedAndroidRoot() {
        val states = listOf(
            HuijuiKernel.BackendInfo(7, 10123, 123L, 1, true, 0),
            HuijuiKernel.BackendInfo(11, 10123, 123L, 1, true, 0),
            HuijuiKernel.BackendInfo(15, 10123, 123L, 1, true, 0),
            HuijuiKernel.BackendInfo(3, 10123, 123L, 1, true, 1),
            HuijuiKernel.BackendInfo(3, 10123, 123L, 1, true, 2),
            HuijuiKernel.BackendInfo(3, 10123, 123L, 1, true, 3),
            HuijuiKernel.BackendInfo(3, 10123, 123L, 0, false, 0)
        )
        for (info in states) {
            val status = observation(probe = HuijuiKernel.Probe(true, 2L shl 16, 0, info), helper = true)
            assertFalse("flags=" + info.stateFlags + " mask=" + info.confinementMask, status.isWorking)
            assertFalse(status.huiRootVerified)
            assertFalse(status.suAvailable)
            assertEquals("NONE", status.mode)
        }
    }

    @Test fun missingNativeIdentityCannotRelabelHelperOutputAsCompatibilityRoot() {
        for (probe in listOf(legacyProbe, noLegacyProbe)) {
            val status = observation(probe = probe, helper = true)
            assertFalse(status.isWorking)
            assertFalse(status.huiRootVerified)
            assertFalse(status.suAvailable)
            assertEquals("NONE", status.mode)
        }
    }

    @Test fun compatibilityEvidenceRemainsCompatibilityBesideADevelopmentModule() {
        val info = HuijuiKernel.BackendInfo(15, 10123, 123L, 1, true, 0)
        val status = observation(probe = HuijuiKernel.Probe(true, 2L shl 16, 0, info), helper = false)
        assertTrue(status.isWorking)
        assertFalse(status.huiRootVerified)
        assertTrue(status.suAvailable)
        assertEquals("COMPAT", status.mode)
    }

    @Test fun refusalDiagnosticIsPreservedWithoutInventingAHelperInstallationError() {
        val info = HuijuiKernel.BackendInfo(3, 10123, 123L, 1, true, 0)
        val reason = "HUI 后端当前不可用"
        val result = RootExec.Result(false, 125, reason, usedHuiHelper = true, huiRefusalReason = reason)
        val status = RootEngineVerifier.evaluateObservation(HuijuiKernel.Probe(true, 2L shl 16, 0, info), true, result)
        assertEquals(reason, status.message)
        assertFalse(status.isWorking)
        assertEquals("NONE", status.mode)
    }
}
