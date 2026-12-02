package com.huijui.sunext.edition.core.root

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class QuickActionProviderTest {
    private val clean get() = QuickActionProvider.PRESET_ACTIONS.first { it.id == "clean_background" }

    @Test fun failedResultContainingDoneCannotBecomeSuccess() = runBlocking {
        val result = QuickActionProvider.execute(clean) { HuijuiShell.CommandResult(false, listOf("done"), listOf("timed out")) }
        assertTrue(result.isFailure)
    }

    @Test fun presetPreservesFailureExitAndDoesNotStopSystemUi() = runBlocking {
        assumeTrue(File("/bin/sh").canExecute())
        val dir = Files.createTempDirectory("hypriv-quick-action-").toFile()
        try {
            val log = File(dir, "calls")
            val am = File(dir, "am")
            am.writeText("#!/bin/sh\nprintf '%s\\n' \"\$*\" >> '" + log.absolutePath + "'\nexit 7\n")
            assertTrue(am.setExecutable(true))
            val result = QuickActionProvider.execute(clean) { command ->
                val process = BoundedProcessRunner.run(listOf("/bin/sh", "-c", "PATH='" + dir.absolutePath + "':\"\$PATH\" " + command), 2_000)
                HuijuiShell.CommandResult(process.success, process.stdout.lines(), process.stderr.lines())
            }
            assertTrue(result.isFailure)
            assertEquals(listOf("kill-all"), log.readLines())
            am.writeText("#!/bin/sh\nprintf '%s\\n' \"\$*\" >> '" + log.absolutePath + "'\nexit 0\n")
            log.writeText("")
            val success = QuickActionProvider.execute(clean) { command ->
                val process = BoundedProcessRunner.run(listOf("/bin/sh", "-c", "PATH='" + dir.absolutePath + "':\"\$PATH\" " + command), 2_000)
                HuijuiShell.CommandResult(process.success, process.stdout.lines(), process.stderr.lines())
            }
            assertTrue(success.isSuccess)
            assertEquals(listOf("kill-all"), log.readLines())
        } finally { dir.deleteRecursively() }
    }

    @Test fun alteredPresetIsRejectedBeforeAnyShellCall() = runBlocking {
        var called = false
        val result = QuickActionProvider.execute(clean.copy(command = "unexpected")) {
            called = true
            HuijuiShell.CommandResult(true, emptyList(), emptyList())
        }
        assertTrue(result.isFailure)
        assertFalse(called)
    }

    @Test fun cancellationRemainsCancellation() = runBlocking {
        try {
            QuickActionProvider.execute(clean) { throw CancellationException("leave screen") }
            fail("Cancellation was swallowed")
        } catch (_: CancellationException) { }
    }
}
