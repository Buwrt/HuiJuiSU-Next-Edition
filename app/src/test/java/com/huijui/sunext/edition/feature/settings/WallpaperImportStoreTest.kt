package com.huijui.sunext.edition.feature.settings

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WallpaperImportStoreTest {
    @get:Rule val temporary = TemporaryFolder()

    private fun directory() = temporary.newFolder()
    private fun stage(directory: File, data: ByteArray = byteArrayOf(1, 2, 3), validate: (File) -> Unit = {}) =
        WallpaperFileTransaction.stage(directory, WallpaperMediaKind.IMAGE,
            openSource = { ByteArrayInputStream(data) }, validate = validate)

    @Test fun missingSourceDoesNotReportSuccessOrTouchOldWallpaper() {
        val directory = directory()
        val old = File(directory, "custom_bg.jpg").apply { writeText("old image") }
        assertThrows(IOException::class.java) {
            WallpaperFileTransaction.stage(directory, WallpaperMediaKind.IMAGE, openSource = { null }, validate = {})
        }
        assertEquals("old image", old.readText())
        assertEquals(listOf("custom_bg.jpg"), directory.listFiles()!!.map { it.name })
    }

    @Test fun readFailureCleansPartialImportAndPreservesOldWallpaper() {
        val directory = directory()
        val old = stage(directory)
        val failing = object : InputStream() {
            var reads = 0
            override fun read(): Int = if (reads++ < 5) 7 else throw IOException("injected read failure")
        }
        assertThrows(IOException::class.java) {
            WallpaperFileTransaction.stage(directory, WallpaperMediaKind.IMAGE, openSource = { failing }, validate = {})
        }
        assertArrayEquals(byteArrayOf(1, 2, 3), old.readBytes())
        assertEquals(setOf(old.name), directory.listFiles()!!.map { it.name }.toSet())
    }

    @Test fun oversizeImportsAreRejectedAndDoNotLeavePartialFiles() {
        val directory = directory()
        val tooLarge = object : InputStream() {
            var remaining = WallpaperMediaKind.IMAGE.maxBytes + 1
            override fun read(): Int = if (remaining-- > 0) 1 else -1
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (remaining <= 0) return -1
                val count = minOf(length.toLong(), remaining).toInt()
                buffer.fill(1, offset, offset + count)
                remaining -= count
                return count
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            WallpaperFileTransaction.stage(directory, WallpaperMediaKind.IMAGE, openSource = { tooLarge }, validate = {})
        }
        assertTrue(directory.listFiles()!!.isEmpty())
    }

    @Test fun emptyOrUndecodableImportsAreNeverPublished() {
        val directory = directory()
        assertThrows(IllegalArgumentException::class.java) { stage(directory, byteArrayOf()) }
        assertThrows(IllegalArgumentException::class.java) {
            stage(directory) { throw IllegalArgumentException("injected invalid media") }
        }
        assertTrue(directory.listFiles()!!.isEmpty())
    }

    @Test fun newFilesHaveDifferentPathsAndNeverOverwritePreviousSelection() {
        val directory = directory()
        val first = stage(directory, byteArrayOf(1))
        val second = stage(directory, byteArrayOf(2))
        assertNotEquals(first.absolutePath, second.absolutePath)
        assertArrayEquals(byteArrayOf(1), first.readBytes())
        assertArrayEquals(byteArrayOf(2), second.readBytes())
        assertTrue(WallpaperFileTransaction.isOwned(directory, first))
        assertTrue(WallpaperFileTransaction.isOwned(directory, second))
    }

    @Test fun cancellationPropagatesAndCleansUnpublishedImport() {
        val directory = directory()
        val old = stage(directory)
        var checks = 0
        assertThrows(CancellationException::class.java) {
            WallpaperFileTransaction.stage(directory, WallpaperMediaKind.IMAGE,
                openSource = { ByteArrayInputStream(byteArrayOf(1, 2, 3)) },
                checkActive = { if (++checks > 2) throw CancellationException("injected cancellation") }, validate = {})
        }
        assertEquals(setOf(old.name), directory.listFiles()!!.map { it.name }.toSet())
    }

    @Test fun appResetCleanupRemovesOnlyGeneratedWallpaperFiles() {
        val directory = directory()
        val image = stage(directory)
        val notes = File(directory, "notes.txt").apply { writeText("preserve") }
        val nested = File(directory, "documents").apply { mkdir() }
        val nestedFile = File(nested, "image_12345678-1234-1234-1234-123456789abc.img").apply { writeText("preserve") }
        WallpaperFileTransaction.cleanUnused(directory, emptySet())
        assertFalse(image.exists())
        assertTrue(notes.exists())
        assertTrue(nestedFile.exists())
    }

    @Test fun cleanupKeepsCurrentAndPreviousSelectionAndIgnoresOtherFiles() {
        val directory = directory()
        val obsolete = stage(directory)
        val previous = stage(directory)
        val current = stage(directory)
        val unrelated = File(directory, "user-notes.txt").apply { writeText("keep") }
        val legacy = File(directory, "custom_bg.jpg").apply { writeText("keep") }
        val outside = temporary.newFile("outside.img").apply { writeText("outside") }
        WallpaperFileTransaction.cleanUnused(directory, setOf(previous.absolutePath, current.absolutePath))
        assertFalse(obsolete.exists())
        assertTrue(previous.exists())
        assertTrue(current.exists())
        assertTrue(unrelated.exists())
        assertTrue(legacy.exists())
        assertFalse(WallpaperFileTransaction.isOwned(directory, outside))
    }
}
