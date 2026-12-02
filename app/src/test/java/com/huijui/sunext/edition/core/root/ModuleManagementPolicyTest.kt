package com.huijui.sunext.edition.core.root

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class ModuleManagementPolicyTest {
    private val temporary = Files.createTempDirectory("hypriv-module-management-").toFile()
    @After fun cleanup() { temporary.deleteRecursively() }

    private fun rejected(block: () -> Unit) {
        try { block(); fail("Expected incomplete snapshot to fail") }
        catch (_: IllegalArgumentException) { }
    }

    private fun snapshot(vararg body: String): List<String> = listOf(
        "@@HUI_PATH=/data/adb/modules/example.mod", "name=Example", "version=1.0", "author=Tester",
        *body, "@@HUI_END", ModuleManagementPolicy.COMPLETE
    )

    @Test fun emptyListRequiresSuccessfulCompletionAndIncompleteStatesAreRejected() {
        assertTrue(ModuleManagementPolicy.parseSnapshot(listOf(ModuleManagementPolicy.COMPLETE)).isEmpty())
        rejected { ModuleManagementPolicy.parseSnapshot(emptyList()) }
        rejected { ModuleManagementPolicy.parseSnapshot(listOf("@@HUI_PATH=/data/adb/modules/test", ModuleManagementPolicy.COMPLETE)) }
        rejected { ModuleManagementPolicy.parseSnapshot(snapshot("@@HUI_DISABLED=0")) }
        rejected { ModuleManagementPolicy.parseSnapshot(snapshot("@@HUI_DISABLED=maybe", "@@HUI_REMOVE=0")) }
    }

    @Test fun confirmedFlagsAndSourceArePreservedInTheSnapshot() {
        val module = ModuleManagementPolicy.parseSnapshot(snapshot("@@HUI_DISABLED=1", "@@HUI_REMOVE=1",
            "@@HUI_WEB=/data/adb/modules/example.mod/webroot/index.html"), RootManager.MAGISK).single()
        assertEquals("Example", module.name)
        assertFalse(module.isEnabled)
        assertTrue(module.removePending)
        assertEquals(RootManager.MAGISK, module.sourceManager)
        assertEquals("/data/adb/modules/example.mod/webroot/index.html", module.webUiPath)
        val enabled = ModuleManagementPolicy.parseSnapshot(snapshot("@@HUI_DISABLED=0", "@@HUI_REMOVE=0",
            "@@HUI_WEB=/other/module/webroot/index.html")).single()
        assertTrue(enabled.isEnabled)
        assertNull(enabled.webUiPath)
    }

    @Test fun reservedIdsAndOutOfScopePathsNeverBecomeManageableRows() {
        for (path in listOf("/data/adb/modules/hui_core", "/data/adb/modules/hui_core_v2plus", "/tmp/other", "/data/adb/modules/../other")) {
            val lines = listOf("@@HUI_PATH=$path", "@@HUI_DISABLED=0", "@@HUI_REMOVE=0", "@@HUI_END", ModuleManagementPolicy.COMPLETE)
            assertTrue(ModuleManagementPolicy.parseSnapshot(lines).isEmpty())
        }
    }

    @Test fun unsupportedProvidersAndInvalidIdsHaveNoMutationCommand() {
        for (manager in listOf(RootManager.UNKNOWN, RootManager.NONE, RootManager.SHIZUKU, RootManager.HUIJUI, RootManager.HUIJUI_ULTRA)) {
            assertFalse(ModuleManagementPolicy.canManage(manager))
            assertNull(ModuleManagementPolicy.command(manager, "example", ModuleAction.ENABLE))
        }
        for (id in listOf("hui_core", "hui_core_v2plus", "../escape", "a;touch /tmp/oops", "")) {
            assertNull(ModuleManagementPolicy.command(RootManager.KERNELSU, id, ModuleAction.DISABLE))
        }
        assertEquals(listOf("/data/adb/modules"), ModuleManagementPolicy.roots(RootManager.KERNELSU_NEXT))
        assertTrue(ModuleManagementPolicy.roots(RootManager.UNKNOWN).isEmpty())
    }

    private fun setupModule(): File = File(temporary, "modules/example.mod").apply {
        mkdirs()
        File(this, "module.prop").writeText("id=example.mod\nname=Example\n")
    }

    private fun shell(command: String): Int {
        assumeTrue(File("/bin/sh").canExecute())
        val process = ProcessBuilder("/bin/sh", "-c", command).redirectErrorStream(true)
        process.environment()["MODULE_TEST_ROOT"] = File(temporary, "modules").absolutePath
        val running = process.start()
        running.inputStream.bufferedReader().readText()
        return running.waitFor()
    }

    private fun command(manager: RootManager, action: ModuleAction): String =
        ModuleManagementPolicy.command(manager, "example.mod", action)!!
            .replace("/data/adb/modules", File(temporary, "modules").absolutePath)

    @Test fun kernelBackendRunsItsNativeCommandAndRequiresTheReadBackState() {
        val module = setupModule()
        val native = """
            ksud() {
              [ "${'$'}1" = module ] && [ "${'$'}3" = example.mod ] || return 9
              echo "${'$'}2" >> "${'$'}MODULE_TEST_ROOT/calls"
              case "${'$'}2" in
                disable) touch "${'$'}MODULE_TEST_ROOT/${'$'}3/disable" ;;
                enable) rm -f "${'$'}MODULE_TEST_ROOT/${'$'}3/disable" ;;
                uninstall) touch "${'$'}MODULE_TEST_ROOT/${'$'}3/remove" ;;
                *) return 8 ;;
              esac
            }
        """.trimIndent()
        assertEquals(0, shell(native + "\n" + command(RootManager.KERNELSU_NEXT, ModuleAction.DISABLE)))
        assertTrue(File(module, "disable").isFile)
        assertEquals(0, shell(native + "\n" + command(RootManager.KERNELSU_NEXT, ModuleAction.ENABLE)))
        assertFalse(File(module, "disable").exists())
        assertEquals(0, shell(native + "\n" + command(RootManager.KERNELSU_NEXT, ModuleAction.UNINSTALL)))
        assertTrue(File(module, "remove").isFile)
        assertEquals(listOf("disable", "enable", "uninstall"), File(temporary, "modules/calls").readLines())
        assertNotEquals(0, shell(native + "\n" + command(RootManager.KERNELSU_NEXT, ModuleAction.ENABLE)))
        assertEquals(3, File(temporary, "modules/calls").readLines().size)
    }

    @Test fun successfulNoOpAndFailedNativeCommandsCannotReportConfirmedSuccessOrFallBack() {
        val module = setupModule()
        assertNotEquals(0, shell("ksud() { return 0; }; " + command(RootManager.KERNELSU, ModuleAction.DISABLE)))
        assertFalse(File(module, "disable").exists())
        assertEquals(17, shell("ksud() { return 17; }; " + command(RootManager.KERNELSU, ModuleAction.DISABLE)))
        assertFalse(File(module, "disable").exists())
        assertEquals(18, shell("apd() { return 18; }; " + command(RootManager.APATCH, ModuleAction.UNINSTALL)))
        assertFalse(File(module, "remove").exists())
    }

    @Test fun magiskFlagsAreVerifiedAndSymlinkTargetsAreRejectedBeforeMutation() {
        val module = setupModule()
        assertEquals(0, shell(command(RootManager.MAGISK, ModuleAction.DISABLE)))
        assertTrue(File(module, "disable").isFile)
        assertEquals(0, shell(command(RootManager.MAGISK, ModuleAction.ENABLE)))
        assertFalse(File(module, "disable").exists())
        assumeTrue(File("/bin/sh").canExecute())
        val outside = File(temporary, "untouched").apply { writeText("keep") }
        Files.createSymbolicLink(File(module, "disable").toPath(), outside.toPath())
        assertNotEquals(0, shell(command(RootManager.MAGISK, ModuleAction.DISABLE)))
        assertEquals("keep", outside.readText())
    }

    @Test fun scanCompletionIsEmittedOnlyAfterReadableModuleProperties() {
        val module = setupModule()
        val scan = ModuleManagementPolicy.scanCommand(RootManager.MAGISK)
            .replace("/data/adb/modules", File(temporary, "modules").absolutePath)
        assertEquals(0, shell(scan))
        assertNotEquals(0, shell("cat() { return 29; }; " + scan))
    }
}
