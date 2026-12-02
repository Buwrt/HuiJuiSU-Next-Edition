package com.huijui.sunext.edition.core

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.EOFException
import java.net.ProtocolException

class HuiDaemonProtocolTest {
    private fun parse(header: String, body: String = "") =
        HuiDaemonProtocol.readResult(ByteArrayInputStream((header + "\n" + body).toByteArray()))

    @Test fun requestUsesUtf8ByteLengthAndExplicitVersion() {
        assertEquals("HUI/1 EXEC 100 7\néchoé", HuiDaemonProtocol.request("échoé", 100).toString(Charsets.UTF_8))
    }

    @Test fun rejectsEmptyNulOversizeAndInvalidTimeoutBeforeSending() {
        for (command in listOf("", " ", "echo\u0000false", "你".repeat(1366))) {
            try { HuiDaemonProtocol.request(command, 100); fail("accepted invalid command") }
            catch (_: IllegalArgumentException) { }
        }
        for (timeout in listOf(0, -1, 30_001, Int.MAX_VALUE)) {
            try { HuiDaemonProtocol.request("true", timeout); fail("accepted invalid timeout") }
            catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun preservesStdoutStderrAndActualNonzeroExit() {
        val result = parse("HUI/1 RESULT 7 0 0 0 2 3", "OKbad")
        assertEquals(7, result.exitCode)
        assertEquals("OK", result.stdout)
        assertEquals("bad", result.stderr)
        assertFalse(result.success)
    }

    @Test fun emptySuccessfulCommandNeedsNoMagicText() {
        val result = parse("HUI/1 RESULT 0 0 0 0 0 0")
        assertTrue(result.success)
        assertEquals("", result.stdout)
    }

    @Test fun timeoutTruncationAndErrorCannotReportSuccess() {
        for (header in listOf("HUI/1 RESULT 0 1 0 0 0 0", "HUI/1 RESULT 0 0 1 0 0 0", "HUI/1 RESULT 0 0 0 4 0 0", "HUI/1 RESULT -1 0 0 1 0 0")) {
            assertFalse(parse(header).success)
        }
    }

    @Test fun rejectsUnknownVersionOversizeInvalidFlagsAndExitCode() {
        for (header in listOf("OK", "HUI/2 RESULT 0 0 0 0 0 0", "HUI/1 RESULT 256 0 0 0 0 0", "HUI/1 RESULT 0 2 0 0 0 0", "HUI/1 RESULT 0 0 0 0 65537 0", "HUI/1 RESULT 0 0 0 0 0 65537")) {
            try { parse(header); fail("accepted invalid response: $header") }
            catch (_: ProtocolException) { }
        }
    }

    @Test fun rejectsPartialHeaderAndPartialBody() {
        for (response in listOf("HUI/1", "HUI/1 RESULT 0 0 0 0 4 0\nabc")) {
            try { HuiDaemonProtocol.readResult(ByteArrayInputStream(response.toByteArray())); fail("accepted partial response") }
            catch (_: EOFException) { }
        }
    }

    @Test fun rejectsTrailingDataAndHeaderOverflow() {
        for (response in listOf("HUI/1 RESULT 0 0 0 0 0 0\nextra", "X".repeat(128) + "\n")) {
            try { HuiDaemonProtocol.readResult(ByteArrayInputStream(response.toByteArray())); fail("accepted invalid framing") }
            catch (_: ProtocolException) { }
        }
    }

    @Test fun checksDeadlineDuringHeaderBodyAndEofRead() {
        var checks = 0
        val response = "HUI/1 RESULT 0 0 0 0 1 1\nab"
        val result = HuiDaemonProtocol.readResult(ByteArrayInputStream(response.toByteArray())) { checks++ }
        assertTrue(result.success)
        assertTrue(checks > 4)
    }
}
