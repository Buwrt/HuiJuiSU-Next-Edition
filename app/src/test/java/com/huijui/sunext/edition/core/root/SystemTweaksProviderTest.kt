package com.huijui.sunext.edition.core.root

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class SystemTweaksProviderTest {
    private fun tempDir(): File {
        assumeTrue(File("/bin/sh").canExecute())
        return Files.createTempDirectory("hypriv hosts ' test-").toFile()
    }
    private fun run(command: String, extraPath: File? = null): Int {
        val builder = ProcessBuilder("/bin/sh", "-c", command).redirectErrorStream(true)
        if (extraPath != null) builder.environment()["PATH"] = extraPath.absolutePath + ":" + builder.environment()["PATH"]
        val process = builder.start()
        if (!process.waitFor(5, TimeUnit.SECONDS)) { process.destroyForcibly(); fail("Shell test exceeded deadline") }
        return process.exitValue()
    }

    @Test fun applyWritesRealLinesPreservesBackupAndRestoresOriginal() {
        val dir = tempDir()
        try {
            val hosts = File(dir, "hosts").apply { writeText("127.0.0.1 localhost\n10.0.0.1 private.example\n") }
            val original = hosts.readText()
            val backup = File(dir, "state/hosts.bak")
            val marker = File(dir, "state/active")
            fun command(restore: Boolean) = SystemTweaksProvider.hostsCommand(restore,
                hosts.absolutePath, backup.absolutePath, marker.absolutePath)
            assertEquals(0, run(command(false)))
            assertEquals(original, backup.readText())
            assertFalse(hosts.readText().contains("\\n"))
            val status = SystemTweaksProvider.parseHostsStatus(HuijuiShell.CommandResult(true, hosts.readLines(), emptyList()))
            assertTrue(status.isEnabled)
            assertEquals(status.adBlockDomainCount + 2, status.currentEntries)
            assertEquals(0, run(command(false)))
            assertEquals(original, backup.readText())
            assertEquals(0, run(command(true)))
            assertEquals(original, hosts.readText())
            assertFalse(marker.exists())
        } finally { dir.deleteRecursively() }
    }

    @Test fun failedBackupPreparationCannotModifyHosts() {
        val dir = tempDir()
        try {
            val hosts = File(dir, "hosts").apply { writeText("original\n") }
            val blocked = File(dir, "blocked").apply { writeText("not a directory") }
            val code = run(SystemTweaksProvider.hostsCommand(false, hosts.absolutePath,
                File(blocked, "backup").absolutePath, File(dir, "active").absolutePath))
            assertNotEquals(0, code)
            assertEquals("original\n", hosts.readText())
        } finally { dir.deleteRecursively() }
    }

    @Test fun emptyBackupCannotBeUsedForApplyOrRestore() {
        val dir = tempDir()
        try {
            val hosts = File(dir, "hosts").apply { writeText("original\n") }
            val backup = File(dir, "backup").apply { writeText("") }
            for (restore in listOf(false, true)) {
                assertNotEquals(0, run(SystemTweaksProvider.hostsCommand(restore,
                    hosts.absolutePath, backup.absolutePath, File(dir, "active").absolutePath)))
                assertEquals("original\n", hosts.readText())
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun symlinkDestinationIsRefusedWithoutChangingItsTarget() {
        val dir = tempDir()
        try {
            val target = File(dir, "original").apply { writeText("original\n") }
            val hosts = File(dir, "hosts")
            Files.createSymbolicLink(hosts.toPath(), target.toPath())
            assertNotEquals(0, run(SystemTweaksProvider.hostsCommand(false,
                hosts.absolutePath, File(dir, "backup").absolutePath, File(dir, "active").absolutePath)))
            assertEquals("original\n", target.readText())
        } finally { dir.deleteRecursively() }
    }

    @Test fun failedAtomicRenameKeepsOriginalAndCleansStagingFiles() {
        val dir = tempDir()
        try {
            val hosts = File(dir, "hosts").apply { writeText("original\n") }
            val backup = File(dir, "backup").apply { writeText("original\n") }
            val marker = File(dir, "active")
            val bin = File(dir, "bin").apply { mkdir() }
            val mv = File(bin, "mv").apply { writeText("#!/bin/sh\nexit 1\n") }
            assertTrue(mv.setExecutable(true))
            assertNotEquals(0, run(SystemTweaksProvider.hostsCommand(false,
                hosts.absolutePath, backup.absolutePath, marker.absolutePath), bin))
            assertEquals("original\n", hosts.readText())
            assertFalse(marker.exists())
            assertTrue(dir.listFiles()!!.none { it.name.startsWith(".hypriv-hosts.") })
        } finally { dir.deleteRecursively() }
    }

    @Test fun nonRegularBackupPathsCannotReplaceHosts() {
        for (kind in listOf("directory", "symlink", "dangling-symlink")) {
            val dir = tempDir()
            try {
                val hosts = File(dir, "hosts").apply { writeText("original\n") }
                val backup = File(dir, "backup")
                when (kind) {
                    "directory" -> { backup.mkdir(); File(backup, "unrelated").writeText("keep") }
                    "symlink" -> {
                        val target = File(dir, "linked-backup").apply { writeText("other original\n") }
                        Files.createSymbolicLink(backup.toPath(), target.toPath())
                    }
                    else -> Files.createSymbolicLink(backup.toPath(), File(dir, "missing").toPath())
                }
                for (restore in listOf(false, true)) {
                    assertNotEquals(kind, 0, run(SystemTweaksProvider.hostsCommand(restore,
                        hosts.absolutePath, backup.absolutePath, File(dir, "active").absolutePath)))
                    assertEquals("original\n", hosts.readText())
                }
            } finally { dir.deleteRecursively() }
        }
    }

    @Test fun incompleteHostsReadIsNeverReportedAsEnabled() {
        val status = SystemTweaksProvider.parseHostsStatus(HuijuiShell.CommandResult(false,
            listOf("# Hypriv adblock hosts"), listOf("output incomplete")))
        assertFalse(status.available)
        assertFalse(status.isEnabled)
    }
}
