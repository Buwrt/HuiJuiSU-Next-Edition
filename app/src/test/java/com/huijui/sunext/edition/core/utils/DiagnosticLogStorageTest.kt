package com.huijui.sunext.edition.core.utils

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class DiagnosticLogStorageTest {
    private val directory = Files.createTempDirectory("hui-local-log-test-").toFile()
    private val log = File(directory, "hui_crash.log")

    @After fun removeTemporaryDirectory() { directory.deleteRecursively() }

    @Test fun tailReadIsBoundedForLargeLegacyLogs() {
        log.writeText("a".repeat(2 * 1024 * 1024) + "latest-record")
        val recent = DiagnosticLogStorage.readTail(log, 1024)
        assertEquals(1024, recent.toByteArray(Charsets.UTF_8).size)
        assertTrue(recent.endsWith("latest-record"))
        assertTrue(log.length() > 1024)
    }

    @Test fun appendRotatesLegacyLogsAndKeepsNewestRecord() {
        log.writeText("older-record\n".repeat(2000))
        DiagnosticLogStorage.append(log, "newest-record\n", maxBytes = 1024)
        assertTrue(log.length() <= 1024)
        assertTrue(log.readText().endsWith("newest-record\n"))
    }

    @Test fun appendMasksNewAndRetainedSecrets() {
        log.writeText("password=old-secret\n")
        DiagnosticLogStorage.append(log, "token=new-secret\n")
        val saved = log.readText()
        assertFalse(saved.contains("old-secret"))
        assertFalse(saved.contains("new-secret"))
    }

    @Test fun utf8TailDoesNotSplitCharacters() {
        DiagnosticLogStorage.append(log, "你好🙂".repeat(1000), maxBytes = 1024)
        assertTrue(log.length() <= 1024)
        val recent = DiagnosticLogStorage.readTail(log, 503)
        assertFalse(recent.contains('\uFFFD'))
        assertTrue(recent.endsWith("你好🙂"))
    }

    @Test fun failedReplacementPreservesExistingContentAndRemovesTemporaryFile() {
        assertTrue(log.mkdir())
        val existing = File(log, "keep.txt").apply { writeText("keep") }
        var failed = false
        try { DiagnosticLogStorage.append(log, "new-record") } catch (_: Exception) { failed = true }
        assertTrue(failed)
        assertEquals("keep", existing.readText())
        assertTrue(directory.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    @Test fun clearOnlyRemovesTheRequestedLocalFile() {
        log.writeText("crash")
        val neighbor = File(directory, "settings.json").apply { writeText("keep") }
        assertTrue(DiagnosticLogStorage.clear(log))
        assertFalse(log.exists())
        assertEquals("keep", neighbor.readText())
        assertTrue(DiagnosticLogStorage.clear(log))
    }

    @Test fun writerBoundsLargeExceptionsWithoutAnIsolatedSurrogate() {
        val writer = BoundedDiagnosticWriter(4)
        writer.write("abc🙂" + "z".repeat(10000))
        val result = writer.toString()
        assertTrue(result.startsWith("abc\n"))
        assertTrue(result.contains("已截断"))
        assertTrue(result.length < 40)
        assertFalse(result.any { it.isSurrogate() })
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnboundedReadRequests() {
        DiagnosticLogStorage.readTail(log, Int.MAX_VALUE)
    }
}
