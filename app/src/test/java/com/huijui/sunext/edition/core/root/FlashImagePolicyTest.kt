package com.huijui.sunext.edition.core.root

import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FlashImagePolicyTest {
    @get:Rule val temporary = TemporaryFolder()
    private fun put(bytes: ByteArray, offset: Int, value: Long, order: ByteOrder = ByteOrder.LITTLE_ENDIAN) {
        ByteBuffer.wrap(bytes).order(order).putInt(offset, value.toInt())
    }
    private fun boot(version: Int = 4, kernel: Long = 4096, ramdisk: Long = 4096, signature: Long = 0): ByteArray =
        ByteArray(1584).also {
            "ANDROID!".toByteArray(Charsets.US_ASCII).copyInto(it)
            put(it, 8, kernel); put(it, 12, ramdisk)
            put(it, 20, if (version == 3) 1580 else 1584)
            put(it, 40, version.toLong()); put(it, 1580, signature)
        }
    private fun vendor(version: Int): ByteArray = ByteArray(if (version == 3) 2112 else 2128).also {
        "VNDRBOOT".toByteArray(Charsets.US_ASCII).copyInto(it)
        put(it, 8, version.toLong()); put(it, 12, 4096); put(it, 24, 4096)
        put(it, 2096, it.size.toLong()); put(it, 2100, 1024)
        if (version == 4) { put(it, 2112, 108); put(it, 2116, 1); put(it, 2120, 108) }
    }
    private fun dtbo(): ByteArray = ByteArray(32).also {
        put(it, 0, 0xd7b7ab1eL, ByteOrder.BIG_ENDIAN)
        for ((offset, value) in listOf(4 to 64L, 8 to 32L, 12 to 32L, 16 to 1L, 20 to 32L)) {
            put(it, offset, value, ByteOrder.BIG_ENDIAN)
        }
    }
    @Test fun bootV3AndV4RemainBootFromTheirOwnContents() {
        for (version in listOf(3, 4)) {
            assertEquals("boot", FlashImagePolicy.classify(boot(version), 12288))
            assertTrue(FlashImagePolicy.validPatchInput(boot(version), 12288))
        }
    }
    @Test fun ramdiskOnlyImageIsInitBootAndKernelOnlyImageIsNotPatchable() {
        assertEquals("init_boot", FlashImagePolicy.classify(boot(kernel = 0), 8192))
        assertTrue(FlashImagePolicy.validPatchInput(boot(kernel = 0), 8192))
        assertEquals("boot", FlashImagePolicy.classify(boot(ramdisk = 0), 8192))
        assertFalse(FlashImagePolicy.validPatchInput(boot(ramdisk = 0), 8192))
    }
    @Test fun emptyBodiesAndTruncatedHeadersOrPayloadsAreRejected() {
        assertNull(FlashImagePolicy.classify(boot(kernel = 0, ramdisk = 0), 8192))
        assertNull(FlashImagePolicy.classify(boot().copyOf(44), 12288))
        assertNull(FlashImagePolicy.classify(boot(), 12287))
        assertNull(FlashImagePolicy.classify(boot(kernel = 0xffffffffL), FlashImagePolicy.MAX_IMAGE_BYTES))
    }
    @Test fun v4SignatureMustFitInsideTheActualImage() {
        assertEquals("boot", FlashImagePolicy.classify(boot(signature = 4096), 16384))
        assertNull(FlashImagePolicy.classify(boot(signature = 4096), 16383))
    }
    @Test fun unsupportedBootVersionsAndHeaderSizesAreRejected() {
        assertNull(FlashImagePolicy.classify(boot(version = 5), 12288))
        val wrongSize = boot().also { put(it, 20, 44) }
        assertNull(FlashImagePolicy.classify(wrongSize, 12288))
        val wrongMagic = boot().also { it[0] = 0 }
        assertNull(FlashImagePolicy.classify(wrongMagic, 12288))
    }
    @Test fun vendorBootUsesItsOwnMagicAndSupportsBothHeaderVersions() {
        assertEquals("vendor_boot", FlashImagePolicy.classify(vendor(3), 12288))
        assertEquals("vendor_boot", FlashImagePolicy.classify(vendor(4), 16384))
        assertFalse(FlashImagePolicy.validPatchInput(vendor(4), 16384))
    }
    @Test fun malformedVendorPageHeaderAndTableAreRejected() {
        assertNull(FlashImagePolicy.classify(vendor(3).copyOf(2111), 12288))
        assertNull(FlashImagePolicy.classify(vendor(3).also { put(it, 12, 3000) }, 12288))
        assertNull(FlashImagePolicy.classify(vendor(4), 16383))
        assertNull(FlashImagePolicy.classify(vendor(4).also { put(it, 2116, 2) }, 16384))
        assertNull(FlashImagePolicy.classify(vendor(4).also { put(it, 2116, 0) }, 16384))
    }
    @Test fun vendorEntrySizesCannotOverflowTheBoundsComparison() {
        val forged = vendor(4).also { put(it, 2116, 0xffffffffL); put(it, 2120, 0xffffffffL) }
        assertNull(FlashImagePolicy.classify(forged, 16384))
    }
    @Test fun dtboRequiresNetworkByteOrderAndABoundedEntryTable() {
        assertEquals("dtbo", FlashImagePolicy.classify(dtbo(), 64))
        assertNull(FlashImagePolicy.classify(dtbo(), 63))
        assertNull(FlashImagePolicy.classify(dtbo().also { put(it, 0, 0xd7b7ab1eL) }, 64))
        assertNull(FlashImagePolicy.classify(dtbo().also { put(it, 20, 0, ByteOrder.BIG_ENDIAN) }, 64))
    }
    @Test fun fileInspectionChecksActualPayloadLengthAndPatchability() {
        val image = temporary.newFile("stock.img")
        RandomAccessFile(image, "rw").use { it.write(boot(kernel = 0)); it.setLength(8192) }
        assertEquals("init_boot", FlashImagePolicy.classify(image))
        assertTrue(FlashImagePolicy.validPatchInput(image))
        RandomAccessFile(image, "rw").use { it.setLength(8191) }
        assertNull(FlashImagePolicy.classify(image))
        assertFalse(FlashImagePolicy.validPatchInput(image))
    }
    @Test fun oversizedFilesAreRejectedBeforeReadingThem() {
        val image = temporary.newFile("large.img")
        RandomAccessFile(image, "rw").use { it.write(boot()); it.setLength(FlashImagePolicy.MAX_IMAGE_BYTES + 1) }
        assertNull(FlashImagePolicy.classify(image))
        assertFalse(FlashImagePolicy.validPatchInput(image))
    }
    private fun imageFile(name: String, header: ByteArray, size: Long) =
        temporary.newFile(name).also { image ->
            RandomAccessFile(image, "rw").use { it.write(header); it.setLength(size) }
        }

    @Test fun unsignedImagesMayReachTheCandidatePatcher() {
        for (version in listOf(3, 4)) {
            assertNull(FlashImagePolicy.patchRefusal(imageFile("unsigned-$version.img", boot(version), 12288)))
        }
    }

    @Test fun avbFooterRefusesPatchingEvenWithMalformedMetadata() {
        val image = imageFile("avb.img", boot(), 16384)
        RandomAccessFile(image, "rw").use {
            it.seek(it.length() - 64)
            it.write("AVBf".toByteArray(Charsets.US_ASCII))
            it.write(ByteArray(60) { 0xff.toByte() })
        }
        val before = image.readBytes()
        assertTrue(FlashImagePolicy.validPatchInput(image))
        assertTrue(FlashImagePolicy.patchRefusal(image)!!.contains("AVB"))
        assertArrayEquals(before, image.readBytes())
    }

    @Test fun bootV4SignatureRefusesPatchingWithoutBreakingClassification() {
        val image = imageFile("signed-v4.img", boot(signature = 4096), 16384)
        assertEquals("boot", FlashImagePolicy.classify(image))
        assertTrue(FlashImagePolicy.patchRefusal(image)!!.contains("v4"))
    }

    @Test fun shortUnreadableAndUnsupportedImagesCannotReachThePatcher() {
        val short = imageFile("short.img", boot(), 4096)
        assertNotNull(FlashImagePolicy.patchRefusal(short))
        val missing = java.io.File(temporary.root, "absent.img")
        assertNotNull(FlashImagePolicy.patchRefusal(missing))
        val vendor = imageFile("vendor.img", vendor(4), 16384)
        assertNotNull(FlashImagePolicy.patchRefusal(vendor))
    }

}
