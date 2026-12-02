package com.huijui.sunext.edition.core.root

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.util.concurrent.CancellationException
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class ModuleInstallArchiveTest {
    private val cache = Files.createTempDirectory("hypriv-module-test-").toFile()
    private val marker = File(cache, "existing-module-marker").apply { writeText("keep") }

    @After fun cleanup() { cache.deleteRecursively() }

    private fun archive(vararg entries: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().use { output ->
        ZipOutputStream(output).use { zip ->
            for ((name, bytes) in entries) {
                val entry = ZipEntry(name).apply {
                    method = ZipEntry.STORED
                    size = bytes.size.toLong()
                    compressedSize = size
                    crc = CRC32().apply { update(bytes) }.value
                }
                zip.putNextEntry(entry)
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        output.toByteArray()
    }

    private fun prop(text: String = "id=valid.module\nname=Test\n") = "module.prop" to text.toByteArray()
    private fun payload(name: String = "system/example", value: String = "payload") = name to value.toByteArray()

    private fun prepare(bytes: ByteArray, limits: ModuleInstallArchive.Limits = ModuleInstallArchive.Limits(),
        checkCancelled: () -> Unit = {}) =
        ModuleInstallArchive.prepare(ByteArrayInputStream(bytes), cache, limits, checkCancelled)

    private fun rejected(block: () -> Unit) {
        try { block(); fail("Expected rejected archive") }
        catch (expected: Exception) { assertFalse(expected is CancellationException) }
        assertEquals("keep", marker.readText())
        assertEquals(listOf(marker.name), cache.listFiles().orEmpty().map { it.name }.sorted())
    }

    @Test fun validArchiveIsCopiedOnceAndUniquePreparationsDoNotClobberEachOther() {
        val input = archive(prop(), payload())
        val one = prepare(input)
        val two = prepare(input)
        assertNotEquals(one.file, two.file)
        assertArrayEquals(input, one.file.readBytes())
        assertArrayEquals(input, two.file.readBytes())
        assertEquals("valid.module", one.inspection.moduleId)
        assertEquals(2, one.inspection.entries)
        assertEquals("keep", marker.readText())
    }

    @Test fun emptyOrUnreadableInputLeavesExistingFilesUntouched() {
        rejected { prepare(byteArrayOf()) }
        val broken = object : InputStream() {
            var reads = 0
            override fun read(): Int = throw IOException("provider failed")
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (reads++ > 0) throw IOException("provider failed mid-copy")
                buffer[offset] = 0x50
                return 1
            }
        }
        rejected { ModuleInstallArchive.prepare(broken, cache) }
    }

    @Test fun compressedInputAndExpandedContentHaveIndependentBounds() {
        val bytes = archive(prop(), payload(value = "x".repeat(100)))
        rejected { prepare(bytes, ModuleInstallArchive.Limits(archiveBytes = bytes.size - 1L)) }
        rejected { prepare(bytes, ModuleInstallArchive.Limits(expandedBytes = 40)) }
    }

    @Test fun entryCountAndPropertySizeAreBounded() {
        rejected { prepare(archive(prop(), payload()), ModuleInstallArchive.Limits(entries = 1)) }
        rejected { prepare(archive(prop("id=valid\nname=" + "x".repeat(200))), ModuleInstallArchive.Limits(modulePropBytes = 64)) }
    }

    @Test fun missingAmbiguousReservedAndInvalidModuleIdsAreRejected() {
        rejected { prepare(archive(payload())) }
        for (text in listOf("name=Missing\n", "id=one\nid=two\n", "id=../escape\n", "id=hui_core\n", "id=hui_core_v2plus\n")) {
            rejected { prepare(archive(prop(text))) }
        }
    }

    @Test fun traversalAbsoluteAndAmbiguousPathsAreRejectedWithoutExtraction() {
        for (name in listOf("../escape", "/absolute", "system/../escape", "system//file", "C:/drive/file", "system\\..\\escape", "system/./file")) {
            rejected { prepare(archive(prop(), payload(name))) }
        }
    }

    @Test fun duplicateAndFileDirectoryConflictsAreRejected() {
        rejected { prepare(archive(prop(), "system/" to byteArrayOf(), payload("system"))) }
        rejected { prepare(archive(prop(), payload("system"), payload("system/file"))) }
        val bytes = archive(prop(), payload("a.txt"), payload("b.txt"))
        // Equal-length renaming preserves offsets while creating two central-directory records for one path.
        val old = "b.txt".toByteArray()
        val replacement = "a.txt".toByteArray()
        for (at in 0..bytes.size - old.size) {
            if (old.indices.all { bytes[at + it] == old[it] }) replacement.copyInto(bytes, at)
        }
        rejected { prepare(bytes) }
    }

    @Test fun corruptionAndTruncatedCentralDirectoryCannotBeInstalled() {
        val value = "unique-module-payload"
        val corrupt = archive(prop(), payload(value = value))
        val needle = value.toByteArray()
        val at = (0..corrupt.size - needle.size).first { start -> needle.indices.all { corrupt[start + it] == needle[it] } }
        corrupt[at] = (corrupt[at].toInt() xor 1).toByte()
        rejected { prepare(corrupt) }
        val valid = archive(prop(), payload())
        rejected { prepare(valid.copyOf(valid.size - 10)) }
    }

    @Test fun cancellationDuringCopyOrValidationPropagatesAndCleansItsTemporaryFile() {
        val bytes = archive(prop(), payload())
        for (cancelAt in listOf(1, 4)) {
            val cancelled = CancellationException("cancelled")
            var calls = 0
            try {
                prepare(bytes, checkCancelled = { if (++calls == cancelAt) throw cancelled })
                fail("Cancellation should propagate")
            } catch (actual: CancellationException) { assertSame(cancelled, actual) }
            assertEquals(listOf(marker.name), cache.listFiles().orEmpty().map { it.name }.sorted())
            assertEquals("keep", marker.readText())
        }
    }

    @Test fun unknownAndUnverifiedHuiBackendsCannotSelectAnInstaller() {
        for (manager in listOf(RootManager.UNKNOWN, RootManager.NONE, RootManager.SHIZUKU, RootManager.HUIJUI, RootManager.HUIJUI_ULTRA)) {
            assertNull(ModuleInstallBackend.forManager(manager))
        }
        assertEquals(ModuleInstallBackend.KERNELSU, ModuleInstallBackend.forManager(RootManager.KERNELSU_NEXT))
        assertEquals(ModuleInstallBackend.APATCH, ModuleInstallBackend.forManager(RootManager.APATCH))
    }

    @Test fun backendPathArgumentCannotAddShellCommands() {
        val unexpected = File(cache, "unexpected-write")
        val path = "/cache/file'; touch ${unexpected.absolutePath}; echo '.zip"
        val command = ModuleInstallBackend.MAGISK.command(path)
        val output = ProcessBuilder("sh", "-c", "magisk() { printf '%s\\n' \"${'$'}#\" \"${'$'}1\" \"${'$'}2\"; }; " + command)
            .redirectErrorStream(true).start()
        val lines = output.inputStream.bufferedReader().readLines()
        assertEquals(0, output.waitFor())
        assertEquals(listOf("2", "--install-module", path), lines)
        assertFalse(unexpected.exists())
    }
}
