package com.huijui.sunext.edition.core.root

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class BoundedProcessRunnerTest {
    private fun shell(command: String): List<String> {
        assumeTrue("Real process tests run in the Linux build environment", File("/bin/sh").canExecute())
        return listOf("/bin/sh", "-c", command)
    }

    @Test fun capturesFinalOutputAndRealExitCodeFromBothPipes() = runBlocking {
        val result = BoundedProcessRunner.run(shell("printf 'stdout\\n'; printf 'stderr\\n' >&2; exit 7"), 2_000)
        assertEquals(7, result.exitCode)
        assertEquals("stdout\n", result.stdout)
        assertEquals("stderr\n", result.stderr)
        assertTrue(result.outputComplete)
        assertFalse(result.success)
    }

    @Test fun drainsFinalOutputThatArrivesBetweenTheReadAndExitCheck() = runBlocking {
        val trailingOutput = object : ByteArrayInputStream("uid=2000(shell)\n".toByteArray()) {
            private var firstCheck = true
            override fun available(): Int {
                if (firstCheck) { firstCheck = false; return 0 }
                return super.available()
            }
        }
        val result = BoundedProcessRunner.run(listOf("test"), 1_000,
            launcher = { _, _ -> FinishedProcess(trailingOutput) })
        assertTrue(result.success)
        assertEquals("uid=2000(shell)\n", result.stdout)
    }

    @Test fun explicitStdinEofLetsNoninteractiveReaderFinish() = runBlocking {
        val result = BoundedProcessRunner.run(shell("cat; printf eof"), 2_000)
        assertTrue(result.success)
        assertEquals("eof", result.stdout)
    }

    @Test fun keepsUtf8AcrossReadBoundariesAndFlushesLastPartialLine() = runBlocking {
        val lines = mutableListOf<String>()
        val result = BoundedProcessRunner.run(shell("printf '雪'; sleep 0.02; printf '花\\n最后'"), 2_000,
            onLine = { value, _ -> lines.add(value) })
        assertTrue(result.success)
        assertEquals("雪花\n最后", result.stdout)
        assertEquals(listOf("雪花", "最后"), lines)
    }

    @Test fun drainsNoisyStdoutAndStderrWithoutPipeDeadlock() = runBlocking {
        val result = BoundedProcessRunner.run(shell("i=0; while [ \"\$i\" -lt 4000 ]; do printf 'out-%s\\n' \"\$i\"; printf 'err-%s\\n' \"\$i\" >&2; i=\$((i+1)); done"), 5_000)
        assertTrue(result.diagnostic, result.success)
        assertTrue(result.stdout.endsWith("out-3999\n"))
        assertTrue(result.stderr.endsWith("err-3999\n"))
    }

    @Test fun oversizeOutputIsBoundedAndNeverReportedAsSuccess() = runBlocking {
        val result = BoundedProcessRunner.run(shell("i=0; while [ \"\$i\" -lt 8000 ]; do printf 'x'; i=\$((i+1)); done"), 5_000,
            maxOutputBytes = 1024, maxLineBytes = 16_384)
        assertEquals(0, result.exitCode)
        assertEquals(1024, result.stdout.length)
        assertTrue(result.truncated)
        assertFalse(result.outputComplete)
        assertFalse(result.success)
    }

    @Test fun multiMegabyteSingleLineIsDrainedWithBoundedCaptureAndCallbacks() = runBlocking {
        val lines = mutableListOf<String>()
        val result = BoundedProcessRunner.run(shell("head -c 2097152 /dev/zero"), 5_000,
            maxOutputBytes = 1024, maxLineBytes = 64, onLine = { value, _ -> lines.add(value) })
        assertEquals(0, result.exitCode)
        assertEquals(1024, result.stdout.toByteArray(Charsets.UTF_8).size)
        assertTrue(result.truncated)
        assertFalse(result.success)
        assertEquals(1, lines.size)
        assertTrue(lines.single().length < 128)
    }

    @Test fun giantLineAndExcessLineCountCannotGrowCallbacksWithoutBound() = runBlocking {
        val lines = mutableListOf<String>()
        val result = BoundedProcessRunner.run(shell("printf '1234567890123456\\na\\nb\\nc\\n'"), 2_000,
            maxLineBytes = 8, maxLines = 2, onLine = { value, _ -> lines.add(value) })
        assertTrue(result.truncated)
        assertFalse(result.success)
        assertEquals(2, lines.size)
        assertTrue(lines.first().startsWith("12345678"))
    }

    @Test fun timeoutKillsTheCommandAndDoesNotProduceAuthorizationEvidence() = runBlocking {
        val result = BoundedProcessRunner.run(shell("printf 'uid=0(root)\\n'; exec sleep 5"), 100)
        assertTrue(result.timedOut)
        assertFalse(result.outputComplete)
        assertFalse(result.success)
        assertTrue(result.durationMs < 3_000)
    }

    @Test fun inheritedPipeFromExitedParentStillRespectsTheDeadline() = runBlocking {
        // An exited launcher can leave stdout open in a long-running child.
        val inheritedPipe = object : InputStream() {
            override fun read(): Int = 'x'.code
            override fun available(): Int = 8192
        }
        val result = BoundedProcessRunner.run(listOf("test"), 50,
            launcher = { _, _ -> FinishedProcess(inheritedPipe) })
        assertTrue(result.timedOut)
        assertFalse(result.outputComplete)
        assertFalse(result.success)
        assertTrue(result.durationMs < 2_000)
    }

    @Test fun cancellingOneCommandTerminatesItsProcessAndPropagatesCancellation() = runBlocking {
        val started = CompletableDeferred<Process>()
        val command = launch {
            BoundedProcessRunner.run(shell("exec sleep 30"), 31_000,
                launcher = { argv, merge ->
                    ProcessBuilder(argv).redirectErrorStream(merge).start().also { started.complete(it) }
                })
        }
        val process = withTimeout(2_000) { started.await() }
        command.cancelAndJoin()
        withTimeout(2_000) {
            while (process.isAlive) delay(10)
        }
        assertTrue(command.isCancelled)
    }

    @Test fun successfulExitWithReadFailureIsNotACompleteResult() = runBlocking {
        var closed = false
        val brokenInput = object : InputStream() {
            override fun read(): Int = throw IOException("unreadable pipe")
            override fun available(): Int = throw IOException("unreadable pipe")
            override fun close() { closed = true }
        }
        val result = BoundedProcessRunner.run(listOf("test"), 1_000,
            launcher = { _, _ -> FinishedProcess(brokenInput) })
        assertEquals(0, result.exitCode)
        assertFalse(result.success)
        assertFalse(result.outputComplete)
        assertNotNull(result.error)
        assertTrue(closed)
    }

    @Test fun launchFailureAndCallbackFailureAreExplicitlyIncomplete() = runBlocking {
        val failedLaunch = BoundedProcessRunner.run(listOf("missing"), 1_000,
            launcher = { _, _ -> throw IOException("not found") })
        assertNull(failedLaunch.exitCode)
        assertFalse(failedLaunch.outputComplete)
        val callbackFailure = BoundedProcessRunner.run(shell("echo hello"), 2_000,
            onLine = { _, _ -> throw IllegalStateException("log unavailable") })
        assertFalse(callbackFailure.success)
        assertFalse(callbackFailure.outputComplete)
    }

    @Test fun cancellingAWaitDoesNotKillAnUnrelatedCommand() = runBlocking {
        val slow = launch { BoundedProcessRunner.run(shell("exec sleep 30"), 31_000) }
        val quick = async { BoundedProcessRunner.run(shell("printf independent"), 2_000) }
        slow.cancelAndJoin()
        val result = quick.await()
        assertTrue(result.success)
        assertEquals("independent", result.stdout)
    }

    private class FinishedProcess(private val input: InputStream) : Process() {
        override fun getOutputStream(): OutputStream = ByteArrayOutputStream()
        override fun getInputStream(): InputStream = input
        override fun getErrorStream(): InputStream = ByteArrayInputStream(ByteArray(0))
        override fun waitFor(): Int = 0
        override fun exitValue(): Int = 0
        override fun destroy() {}
        override fun isAlive(): Boolean = false
    }
}
