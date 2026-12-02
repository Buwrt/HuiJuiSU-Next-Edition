package com.huijui.sunext.edition.core.root

import org.junit.Assert.*
import org.junit.Test

class ManagerDataRegressionTest {
    private fun evidence(
        modules: String = "", packages: String = "", processes: String = "", dirs: String = ""
    ) = mapOf("ID" to "uid=0(root) gid=0(root)", "MOD" to modules, "PKG" to packages, "PS" to processes, "DIR" to dirs)

    @Test fun installedHuiManagerDoesNotOverrideRunningMagisk() {
        val snapshot = evidence(
            packages = "package:com.huijui.sunext.ultra\npackage:com.topjohnwu.magisk",
            processes = "root 100 1 0 0 magiskd"
        )
        assertEquals(RootManager.MAGISK, RootManagerDetector.classify(snapshot))
    }

    @Test fun installedPackagesAloneDoNotProveProvider() {
        assertEquals(RootManager.UNKNOWN, RootManagerDetector.classify(evidence(packages = "package:me.weishu.kernelsu")))
    }

    @Test fun orphanedBackendDirectoryDoesNotRoutePolicyWrites() {
        for (directory in listOf("/data/adb/magisk", "/data/adb/ksu", "/data/adb/apd")) {
            assertEquals(RootManager.UNKNOWN, RootManagerDetector.classify(evidence(dirs = directory)))
        }
    }

    @Test fun conflictingIdentityOrUidTextInWarningCannotEstablishProvider() {
        for (identity in listOf("warning: uid=0", "uid=0(root) gid=0(root)\nuid=10234 gid=10234")) {
            assertEquals(RootManager.UNKNOWN, RootManagerDetector.classify(
                evidence(processes = "root 100 1 0 0 magiskd") + ("ID" to identity)))
        }
    }

    @Test fun exactPackageMatchingRejectsPrefixImpersonation() {
        val snapshot = evidence(modules = "kernelsu 400 0 - Live 0", packages = "package:com.sukisu.ultra.fake")
        assertEquals(RootManager.KERNELSU, RootManagerDetector.classify(snapshot))
    }

    @Test fun runtimeFamilyRefinesToVariant() {
        val snapshot = evidence(modules = "kernelsu 400 0 - Live 0", packages = "package:com.rifsxd.ksunext")
        assertEquals(RootManager.KERNELSU_NEXT, RootManagerDetector.classify(snapshot))
    }

    @Test fun mixedProvidersDoNotSelectAnArbitraryWriteBackend() {
        val snapshot = evidence(modules = "kernelsu 400 0 - Live 0", processes = "root 100 1 0 0 magiskd")
        assertEquals(RootManager.UNKNOWN, RootManagerDetector.classify(snapshot))
    }

    @Test fun shizukuInstallationIsNotAnExplanationForRoot() {
        assertEquals(RootManager.UNKNOWN, RootManagerDetector.classify(evidence(packages = "package:moe.shizuku.privileged.api")))
    }

    @Test fun moduleDirectoryControlsActionsAndWebUiMustBeInsideItsWebroot() {
        val modules = ModuleManager.parseSnapshot(listOf(
            "@@HUI_PATH=/data/adb/modules/demo", "id=../../other", "name=Demo", "description=contains=a=b",
            "@@HUI_DISABLED=1", "@@HUI_REMOVE=0", "@@HUI_WEB=/data/adb/modules/demo/webroot/index.html", "@@HUI_END",
            "@@HUI_PATH=/data/adb/modules/../escape", "name=Unsafe", "@@HUI_END", ModuleManagementPolicy.COMPLETE
        ))
        assertEquals(1, modules.size)
        assertEquals("demo", modules.single().id)
        assertFalse(modules.single().isEnabled)
        assertEquals("contains=a=b", modules.single().description)
        assertEquals("/data/adb/modules/demo/webroot/index.html", modules.single().webUiPath)
    }

    @Test fun webUiOutsideModuleIsRejectedAndIncompleteSnapshotsFailClosed() {
        val completed = listOf(
            "@@HUI_PATH=/data/adb/modules/demo", "@@HUI_WEB=/data/adb/secret/index.html",
            "@@HUI_DISABLED=0", "@@HUI_REMOVE=0", "@@HUI_END"
        )
        val modules = ModuleManager.parseSnapshot(completed + ModuleManagementPolicy.COMPLETE)
        assertEquals(1, modules.size)
        assertNull(modules.single().webUiPath)
        assertThrows(IllegalArgumentException::class.java) {
            ModuleManager.parseSnapshot(completed + listOf(
                "@@HUI_PATH=/data/adb/modules/incomplete", "name=Partial", ModuleManagementPolicy.COMPLETE
            ))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ModuleManager.parseSnapshot(completed)
        }
    }

    @Test fun activeSlotNeverGuessesA() {
        assertEquals(listOf("init_boot", "boot"), DirectInstaller.partitionCandidates(""))
        assertEquals(listOf("init_boot_b", "boot_b"), DirectInstaller.partitionCandidates("_b"))
        assertNull(DirectInstaller.partitionCandidates("_c"))
        assertNull(DirectInstaller.partitionCandidates("; reboot"))
    }

    private fun bootHeader(version: Int, kernelSize: Int, ramdiskSize: Int): ByteArray {
        val headerSize = if (version == 3) 1580 else 1584
        val bytes = ByteArray(headerSize)
        "ANDROID!".toByteArray(Charsets.US_ASCII).copyInto(bytes)
        java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply {
            putInt(8, kernelSize)
            putInt(12, ramdiskSize)
            putInt(20, headerSize)
            putInt(40, version)
        }
        return bytes
    }

    @Test fun bootHeaderRejectsInvalidUnsupportedAndOversizedImages() {
        val bytes = bootHeader(version = 4, kernelSize = 0, ramdiskSize = 4096)
        assertTrue(DirectInstaller.validBootHeader(bytes, 8192))
        assertFalse(DirectInstaller.validBootHeader(bytes, 1024))
        assertFalse(DirectInstaller.validBootHeader(bytes, 300L * 1024 * 1024))
        java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(40, 2)
        assertFalse(DirectInstaller.validBootHeader(bytes, 8192))
    }

    @Test fun v3AndV4RamdiskImagesRequireCompleteHeadersAndPayloads() {
        for (version in listOf(3, 4)) {
            val bytes = bootHeader(version, kernelSize = 4096, ramdiskSize = 4096)
            assertTrue("v$version ramdisk image", DirectInstaller.validBootHeader(bytes, 12288))
            assertFalse("v$version truncated header", DirectInstaller.validBootHeader(bytes.copyOf(44), 12288))
            assertFalse("v$version truncated payload", DirectInstaller.validBootHeader(bytes, 8192))
        }
    }

    @Test fun emptyAndKernelOnlyImagesCannotBePatched() {
        for (version in listOf(3, 4)) {
            assertFalse("v$version empty image", DirectInstaller.validBootHeader(
                bootHeader(version, kernelSize = 0, ramdiskSize = 0), 8192))
            assertFalse("v$version missing ramdisk", DirectInstaller.validBootHeader(
                bootHeader(version, kernelSize = 4096, ramdiskSize = 0), 8192))
        }
    }

    @Test fun v4SignatureMustFitInsideTheImage() {
        val bytes = bootHeader(version = 4, kernelSize = 4096, ramdiskSize = 4096)
        java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(1580, 2048)
        assertTrue(DirectInstaller.validBootHeader(bytes, 14336))
        assertFalse(DirectInstaller.validBootHeader(bytes, 12288))
    }
}
