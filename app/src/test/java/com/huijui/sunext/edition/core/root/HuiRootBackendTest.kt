package com.huijui.sunext.edition.core.root

import org.junit.Assert.*
import org.junit.Test

class HuiRootBackendTest {
    private fun probe(flags: Int = 3, uid: Int = 10123, epoch: Long = 7L, allowed: Boolean = true, confinement: Int = 0) =
        HuijuiKernel.Probe(true, 2L shl 16, 0,
            HuijuiKernel.BackendInfo(flags, uid, epoch, 1, allowed, confinement))

    @Test fun freshHelperExecutesOneCommandWithTheManagerEpoch() {
        val route = HuiRootBackend.choose(probe(), 10123, "/data/app/pkg/lib/arm64/libhui_su.so", "id; printf '%s' x")
        assertTrue(route is HuiRootBackend.Route.Helper)
        assertEquals(listOf("/data/app/pkg/lib/arm64/libhui_su.so", "--exec", "7", "--",
            "/system/bin/sh", "-c", "id; printf '%s' x"), (route as HuiRootBackend.Route.Helper).argv)
    }

    @Test fun revokedSelfPolicyRefusesWithoutBorrowedSu() {
        assertTrue(HuiRootBackend.choose(probe(allowed = false), 10123, "/lib/libhui_su.so", "id")
            is HuiRootBackend.Route.Refused)
    }

    @Test fun aMissingHelperRefusesTheSelectedHuiRoute() {
        for (path in listOf(null, "", "relative/helper")) {
            assertTrue(HuiRootBackend.choose(probe(), 10123, path, "id") is HuiRootBackend.Route.Refused)
        }
    }

    @Test fun missingIdentityOrDifferentManagerCannotSelectHui() {
        assertEquals(HuiRootBackend.Route.Compatibility, HuiRootBackend.choose(
            HuijuiKernel.Probe(true, 0x10001, 0), 10123, "/lib/libhui_su.so", "id"))
        assertEquals(HuiRootBackend.Route.Compatibility, HuiRootBackend.choose(
            probe(flags = 13), 10123, "/lib/libhui_su.so", "id"))
        assertEquals(HuiRootBackend.Route.Compatibility, HuiRootBackend.choose(
            probe(), 110123, "/lib/libhui_su.so", "id"))
    }

    @Test fun epochKeepsAllUnsignedBitsWithoutTruncation() {
        val route = HuiRootBackend.choose(probe(epoch = -1L), 10123, "/lib/libhui_su.so", "id") as HuiRootBackend.Route.Helper
        assertEquals("18446744073709551615", route.argv[2])
    }

    @Test fun snapshotValidationRejectsInvalidAbiOrIdentityState() {
        val valid = longArrayOf(0, 2, 15, 10123, 7, 1, 128, 1, 0)
        assertTrue(HuijuiKernel.decodeSnapshot(valid).alive)
        for ((field, value) in listOf(1 to 1L, 2 to 16L, 3 to 9999L, 4 to 0L,
            5 to 129L, 6 to 127L, 7 to -1L, 8 to 4L)) {
            val invalid = valid.copyOf(); invalid[field] = value
            assertFalse("field=$field", HuijuiKernel.decodeSnapshot(invalid).alive)
        }
        assertFalse(HuijuiKernel.decodeSnapshot(longArrayOf(0)).alive)
        val offline = HuijuiKernel.decodeSnapshot(longArrayOf(-13, 0, 0, 0, 0, 0, 0, -1, 0))
        assertFalse(offline.alive)
        assertEquals(-13L, offline.error)
    }

    @Test fun unboundBackendCanBeOnlineWithoutAuthorizingTheManager() {
        val state = HuijuiKernel.decodeSnapshot(longArrayOf(0, 2, 12, 0, 0, 0, 128, -1, 0))
        assertTrue(state.alive)
        assertFalse(state.info!!.bound)
        assertEquals(HuiRootBackend.Route.Compatibility,
            HuiRootBackend.choose(state, 10123, "/lib/libhui_su.so", "id"))
    }

    @Test fun developmentAndUnsupportedAndroidBackendsAreRefusedBeforeExec() {
        for (flags in listOf(7, 11, 15)) {
            val state = probe(flags = flags)
            assertTrue(HuiRootBackend.choose(state, 10123, "/lib/libhui_su.so", "id") is HuiRootBackend.Route.Refused)
            assertTrue(HuiRootBackend.refusalReason(state)!!.contains("Android"))
        }
    }

    @Test fun inheritedSeccompAndNoNewPrivsAreRefusedBeforeExec() {
        for (mask in 1..3) {
            val route = HuiRootBackend.choose(probe(confinement = mask), 10123, "/lib/libhui_su.so", "id")
            assertTrue(route is HuiRootBackend.Route.Refused)
            assertTrue((route as HuiRootBackend.Route.Refused).reason.contains("seccomp"))
        }
    }

    @Test fun refusingHuiRetainsItsReasonWithoutCheckingCompatibilityCredentials() {
        val reason = "HUI 尚未授予 Root"
        val command = RootExec.commandFor("id", HuiRootBackend.Route.Refused(reason)) {
            fail("A refused HUI route cannot select a compatibility shell")
            false
        }
        assertEquals(reason, command.refusalReason)
        assertTrue(command.argv.isEmpty())
        assertTrue(command.huiHelper)
        assertFalse(command.inProcess)
    }

    @Test fun chosenHelperRetainsExactArgvWithoutCheckingCompatibilityCredentials() {
        val argv = listOf("/lib/libhui_su.so", "--exec", "7", "--", "/system/bin/sh", "-c", "id")
        val command = RootExec.commandFor("id", HuiRootBackend.Route.Helper(argv)) {
            fail("A selected HUI helper cannot select a compatibility shell")
            false
        }
        assertEquals(argv, command.argv)
        assertNull(command.refusalReason)
        assertTrue(command.huiHelper)
        assertFalse(command.inProcess)
    }

    @Test fun compatibilitySuRemainsAnExplicitlyDifferentRoute() {
        val command = RootExec.commandFor("id", HuiRootBackend.Route.Compatibility) { false }
        assertEquals(listOf("su", "-c", "id"), command.argv)
        assertFalse(command.huiHelper)
        assertNull(command.refusalReason)
    }

    @Test fun impossibleSelfPolicySnapshotCannotEstablishIdentity() {
        val nonManagerWithSelfPolicy = longArrayOf(0, 2, 13, 10123, 7, 1, 128, 1, 0)
        assertFalse(HuijuiKernel.decodeSnapshot(nonManagerWithSelfPolicy).alive)
        val allowedWithNoPolicy = longArrayOf(0, 2, 15, 10123, 7, 0, 128, 1, 0)
        assertFalse(HuijuiKernel.decodeSnapshot(allowedWithNoPolicy).alive)
    }

    @Test fun unsupportedFlagIsReportedEvenWithoutTheDevelopmentFlag() {
        val state = probe(flags = 11)
        assertTrue(state.info!!.androidConfinementUnsupported)
        assertFalse(state.info!!.development)
        assertTrue(state.explain.contains("Android"))
    }
}
