package com.huijui.sunext.edition.core.root

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BootImageAssemblerTest {
    @get:Rule val temporary = TemporaryFolder()

    private data class Fixture(val stock: File, val patched: File, val output: File, val payload: ByteArray)

    private fun fixture(): Fixture {
        val directory = temporary.newFolder()
        val stock = File(directory, "stock.img")
        val patched = File(directory, "patched.img")
        val bytes = ByteArray(16 * 1024)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        buffer.position(4096)
        buffer.put("AVB0".toByteArray(Charsets.US_ASCII))
        buffer.putInt(1)
        buffer.putInt(0)
        buffer.position(bytes.size - 64)
        buffer.put("AVBf".toByteArray(Charsets.US_ASCII))
        buffer.putInt(1)
        buffer.putInt(0)
        buffer.putLong(4096L)
        buffer.putLong(4096L)
        buffer.putLong(256L)
        stock.writeBytes(bytes)
        val payload = ByteArray(5000) { ((it * 37 + 11) and 255).toByte() }
        "ANDROID!".toByteArray(Charsets.US_ASCII).copyInto(payload)
        patched.writeBytes(payload)
        return Fixture(stock, patched, File(directory, "assembled.img"), payload)
    }

    @Test fun relocatedVbmetaPreservesTheEntirePatchedPayloadAndWritesFooterAtTheEnd() {
        val input = fixture()
        val originalVbmeta = input.stock.readBytes().copyOfRange(4096, 4096 + 256)
        val result = BootImageAssembler.assemble(input.stock, input.patched, input.output)
        assertTrue(result.message, result.ok)
        val actual = input.output.readBytes()
        assertEquals(16 * 1024, actual.size)
        assertArrayEquals(input.payload, actual.copyOfRange(0, input.payload.size))
        assertEquals("ANDROID!", String(actual, 0, 8, Charsets.US_ASCII))
        assertArrayEquals(originalVbmeta, actual.copyOfRange(8192, 8192 + 256))
        val footerAt = actual.size - 64
        assertEquals("AVBf", String(actual, footerAt, 4, Charsets.US_ASCII))
        val footer = ByteBuffer.wrap(actual).order(ByteOrder.BIG_ENDIAN)
        assertEquals(1, footer.getInt(footerAt + 4))
        assertEquals(0, footer.getInt(footerAt + 8))
        assertEquals(5000L, footer.getLong(footerAt + 12))
        assertEquals(8192L, footer.getLong(footerAt + 20))
        assertEquals(256L, footer.getLong(footerAt + 28))
    }

    @Test fun signedOrAuthenticatedOrAuxiliaryVbmetaIsRejectedWithoutWritingOutput() {
        for (field in listOf("algorithm", "authentication", "auxiliary")) {
            val input = fixture()
            val bytes = input.stock.readBytes()
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            when (field) {
                "algorithm" -> buffer.putInt(4096 + 28, 1)
                "authentication" -> buffer.putLong(4096 + 12, 64L)
                "auxiliary" -> buffer.putLong(4096 + 20, 64L)
            }
            input.stock.writeBytes(bytes)
            val result = BootImageAssembler.assemble(input.stock, input.patched, input.output)
            assertFalse("$field: ${result.message}", result.ok)
            assertFalse("$field must not create an output", input.output.exists())
        }
    }

    @Test fun overflowingOutOfBoundsOverlappingAndShortVbmetaRangesAreRejected() {
        val invalidRanges = listOf(
            Long.MAX_VALUE to 256L,
            4096L to Long.MAX_VALUE,
            (16 * 1024 - 64 - 128).toLong() to 256L,
            4096L to 255L,
            4096L to 3L,
            0L to 256L,
            4096L to 0L,
            -1L to 256L
        )
        for ((offset, size) in invalidRanges) {
            val input = fixture()
            val bytes = input.stock.readBytes()
            val footerAt = bytes.size - 64
            val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
            buffer.putLong(footerAt + 20, offset)
            buffer.putLong(footerAt + 28, size)
            input.stock.writeBytes(bytes)
            val result = BootImageAssembler.assemble(input.stock, input.patched, input.output)
            assertFalse("offset=$offset size=$size: ${result.message}", result.ok)
            assertFalse("Invalid range must not create an output", input.output.exists())
        }
    }

    @Test fun imagesWithoutAnAvbFooterAreWrittenExactlyAsPatched() {
        val input = fixture()
        val bytes = input.stock.readBytes()
        bytes.fill(0, bytes.size - 64, bytes.size)
        input.stock.writeBytes(bytes)
        val result = BootImageAssembler.assemble(input.stock, input.patched, input.output)
        assertTrue(result.message, result.ok)
        assertArrayEquals(input.payload, input.output.readBytes())
    }
}
