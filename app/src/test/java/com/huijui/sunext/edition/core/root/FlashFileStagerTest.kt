package com.huijui.sunext.edition.core.root

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FlashFileStagerTest {
    private val directory = Files.createTempDirectory("hui-flash-stage-test-").toFile()

    @After fun cleanUp() { directory.deleteRecursively() }

    @Test fun shellArgumentsEscapeEmbeddedSingleQuotes() {
        val expected = listOf("'", "a", "'", 34.toChar().toString(), "'", 34.toChar().toString(), "'", "b", "'").joinToString("")
        assertEquals(expected, InstallIo.quote("a'b"))
    }

    @Test fun everyStagedImageGetsAUniqueAppOwnedName() {
        val first = FlashFileStager.create(directory)
        val second = FlashFileStager.create(directory)

        assertNotEquals(first.name, second.name)
        assertTrue(first.parentFile == directory)
        assertTrue(second.parentFile == directory)
    }
    @Test fun boundedCopyAcceptsAnExactLimit() {
        val bytes = ByteArray(16) { it.toByte() }
        val output = ByteArrayOutputStream()
        assertEquals(16L, FlashFileStager.copyBounded(ByteArrayInputStream(bytes), output, 16))
        org.junit.Assert.assertArrayEquals(bytes, output.toByteArray())
    }

    @Test fun boundedCopyRejectsOverflowWithoutWritingPastTheLimit() {
        val output = ByteArrayOutputStream()
        try {
            FlashFileStager.copyBounded(ByteArrayInputStream(ByteArray(17)), output, 16)
            org.junit.Assert.fail("An oversized stream must not be accepted")
        } catch (_: IllegalStateException) {
            assertTrue(output.size() <= 16)
        }
    }
}
