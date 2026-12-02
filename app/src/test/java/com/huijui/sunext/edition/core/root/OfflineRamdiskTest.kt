package com.huijui.sunext.edition.core.root

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OfflineRamdiskTest {
    @get:Rule val temporary = TemporaryFolder()

    private data class FixtureEntry(
        val name: String,
        val data: ByteArray = byteArrayOf(),
        val mode: Long = 0x81e8L,
        val inode: Long = 17,
        val links: Long = 1,
        val device: Long = 0,
        val crc: Boolean = false
    )

    private fun cpio(entries: List<FixtureEntry>): ByteArray {
        val output = ByteArrayOutputStream()
        for (entry in entries + FixtureEntry("TRAILER!!!", mode = 0)) {
            val name = entry.name.toByteArray(Charsets.UTF_8) + byteArrayOf(0)
            val checksum = if (entry.crc) entry.data.sumOf { it.toInt() and 255 }.toLong() else 0L
            val fields = listOf(entry.inode, entry.mode, 1000L, 1001L, entry.links, 1730000000L,
                entry.data.size.toLong(), 0L, 1L, entry.device, 7L, name.size.toLong(), checksum)
            output.write(((if (entry.crc) "070702" else "070701") + fields.joinToString("") {
                it.toString(16).padStart(8, '0')
            }).toByteArray(Charsets.US_ASCII))
            output.write(name)
            while (output.size() % 4 != 0) output.write(0)
            output.write(entry.data)
            while (output.size() % 4 != 0) output.write(0)
        }
        return output.toByteArray()
    }

    private fun file(name: String, bytes: ByteArray): File = temporary.newFile(name).also { it.writeBytes(bytes) }
    private fun init(symlink: Boolean = false, links: Long = 1, mode: Long = if (symlink) 0xa1ffL else 0x81e8L) =
        FixtureEntry("init", (if (symlink) "/system/bin/init" else "stock-init").toByteArray(), mode = mode, links = links)

    private fun patch(source: File): File {
        val output = File(temporary.root, "rewritten-${System.nanoTime()}.cpio")
        val wrapper = file("wrapper-${System.nanoTime()}", "wrapper-payload".toByteArray())
        val module = file("module-${System.nanoTime()}", "module-payload".toByteArray())
        val before = OfflineRamdisk.read(source)
        OfflineRamdisk.rewrite(source, output, before, wrapper, module)
        OfflineRamdisk.verify(before, OfflineRamdisk.read(output), wrapper, module)
        return output
    }

    @Test fun regularInitAndAllUnrelatedMetadataAndContentArePreserved() {
        val bytes = cpio(listOf(init(), FixtureEntry("fstab.device", "avb,fileencryption=aes\n".toByteArray(), mode = 0x81a0),
            FixtureEntry("sepolicy", byteArrayOf(0, 1, 0xff.toByte())), FixtureEntry("dev/console", mode = 0x2180, device = 5),
            FixtureEntry("hard-a", "data".toByteArray(), inode = 99, links = 2),
            FixtureEntry("hard-b", inode = 99, links = 2), FixtureEntry(".", mode = 0x41ed)))
        val source = file("stock.cpio", bytes)
        val after = OfflineRamdisk.read(patch(source))
        assertArrayEquals(bytes, source.readBytes())
        assertEquals(1730000000L, after.entries.getValue("init.real").fields[5])
        assertEquals(5L, after.entries.getValue("dev/console").fields[9])
        assertEquals(2L, after.entries.getValue("hard-b").fields[4])
        assertEquals(0x81e8L, after.entries.getValue("init").mode)
        assertEquals(0x81a4L, after.entries.getValue("hui_all.ko").mode)
    }

    @Test fun symlinkInitAndCrcArchivesRetainTheirExactBackup() {
        val source = file("symlink.cpio", cpio(listOf(init(symlink = true), FixtureEntry("sepolicy", byteArrayOf(0, -1, 37), crc = true))))
        val after = OfflineRamdisk.read(patch(source))
        assertEquals(0xa1ffL, after.entries.getValue("init.real").mode)
        assertEquals("070702", after.entries.getValue("sepolicy").magic)
    }

    @Test fun nonExecutableHardlinkedEmptyAndMissingInitAreRejected() {
        val inputs = listOf(listOf(init(mode = 0x81a4)), listOf(init(links = 2)),
            listOf(FixtureEntry("init")), listOf(FixtureEntry("fstab", byteArrayOf(1))))
        for ((index, entries) in inputs.withIndex()) {
            val archive = OfflineRamdisk.read(file("bad-init-$index", cpio(entries)))
            assertThrows(IllegalStateException::class.java) { OfflineRamdisk.requireClean(archive) }
        }
    }

    @Test fun knownPatchMarkersAreRejectedBeforeAnyRewrite() {
        for ((index, marker) in listOf("init.real", "hui_all.ko", "kernelsu.ko", ".backup/.magisk", "init.magisk.rc").withIndex()) {
            val archive = OfflineRamdisk.read(file("patched-$index", cpio(listOf(init(), FixtureEntry(marker)))))
            assertThrows(IllegalStateException::class.java) { OfflineRamdisk.requireClean(archive) }
        }
    }

    @Test fun selfReferentialAndMalformedInitSymlinksAreRejected() {
        for ((index, target) in listOf("/init", "init.real", "../init", "/", ".", "/system/\u0000init").withIndex()) {
            val entry = FixtureEntry("init", target.toByteArray(), mode = 0xa1ffL)
            val archive = OfflineRamdisk.read(file("bad-link-$index", cpio(listOf(entry))))
            assertThrows(IllegalStateException::class.java) { OfflineRamdisk.requireClean(archive) }
        }
    }

    @Test fun duplicateNamesAndNonCanonicalPathsAreRejected() {
        val inputs = listOf(listOf(init(), init()), listOf(init(), FixtureEntry("../outside")),
            listOf(init(), FixtureEntry("/absolute")), listOf(init(), FixtureEntry("dir//file")),
            listOf(init(), FixtureEntry("dir/./file")), listOf(init(), FixtureEntry("line\nbreak")))
        for ((index, entries) in inputs.withIndex()) {
            assertThrows(IllegalStateException::class.java) { OfflineRamdisk.read(file("bad-name-$index", cpio(entries))) }
        }
    }

    @Test fun forgedSizeAndMalformedHeaderFailBeforeContentAllocation() {
        val original = cpio(listOf(init()))
        val badSize = original.copyOf().also { "ffffffff".toByteArray().copyInto(it, 6 + 6 * 8) }
        val badHex = original.copyOf().also { it[6] = 'g'.code.toByte() }
        val missingTerminator = original.copyOf().also { it[114] = 'x'.code.toByte() }
        for ((index, bytes) in listOf(badSize, badHex, missingTerminator).withIndex()) {
            assertThrows(IllegalStateException::class.java) { OfflineRamdisk.read(file("malformed-$index", bytes)) }
        }
    }

    @Test fun truncatedHeadersPayloadsAndMissingTrailersAreRejected() {
        val original = cpio(listOf(init()))
        for ((index, length) in listOf(109, 110, 115, 122, original.size - 1, original.size - 116).withIndex()) {
            assertThrows(IllegalStateException::class.java) { OfflineRamdisk.read(file("truncated-$index", original.copyOf(length))) }
        }
    }

    @Test fun zeroPaddingIsAllowedButConcatenatedArchivesAndGarbageAreRejected() {
        val original = cpio(listOf(init()))
        assertEquals(1, OfflineRamdisk.read(file("padded", original + ByteArray(512))).entries.size)
        for ((index, bytes) in listOf(original + byteArrayOf(1), original + original).withIndex()) {
            assertThrows(IllegalStateException::class.java) { OfflineRamdisk.read(file("tail-$index", bytes)) }
        }
    }

    @Test fun crcContentCorruptionIsRejected() {
        val bytes = cpio(listOf(init().copy(crc = true)))
        bytes[116] = (bytes[116].toInt() xor 1).toByte()
        assertThrows(IllegalStateException::class.java) { OfflineRamdisk.read(file("bad-crc", bytes)) }
    }

    @Test fun rewriteCannotOverwriteSourceAndCancelledOutputIsRemoved() {
        val source = file("input", cpio(listOf(init())))
        val before = source.readBytes()
        val archive = OfflineRamdisk.read(source)
        val payload = file("payload", byteArrayOf(1))
        assertThrows(IllegalStateException::class.java) { OfflineRamdisk.rewrite(source, source, archive, payload, payload) }
        val output = File(temporary.root, "cancelled")
        assertThrows(CancellationException::class.java) {
            OfflineRamdisk.rewrite(source, output, archive, payload, payload) { throw CancellationException("cancel") }
        }
        assertFalse(output.exists())
        assertArrayEquals(before, source.readBytes())
    }

    @Test fun oversizedSparseInputIsRejectedBeforeReading() {
        val source = temporary.newFile("oversized")
        RandomAccessFile(source, "rw").use { it.setLength(256L * 1024 * 1024 + 1) }
        assertThrows(IllegalStateException::class.java) { OfflineRamdisk.read(source) }
    }

    @Test fun independentVerificationRejectsUnrelatedContentTampering() {
        val source = file("source", cpio(listOf(init(), FixtureEntry("sepolicy", "policy".toByteArray()))))
        val wrapper = file("wrapper", byteArrayOf(3))
        val module = file("module", byteArrayOf(4))
        val before = OfflineRamdisk.read(source)
        val output = File(temporary.root, "candidate")
        OfflineRamdisk.rewrite(source, output, before, wrapper, module)
        val policy = OfflineRamdisk.read(output).entries.getValue("sepolicy")
        RandomAccessFile(output, "rw").use { it.seek(policy.offset); it.write('X'.code) }
        assertThrows(IllegalStateException::class.java) { OfflineRamdisk.verify(before, OfflineRamdisk.read(output), wrapper, module) }
    }
}
