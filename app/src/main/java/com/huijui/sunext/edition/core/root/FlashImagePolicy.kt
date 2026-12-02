package com.huijui.sunext.edition.core.root

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Inspect bounded headers before choosing a write target. Device partition presence is not image identity. */
internal object FlashImagePolicy {
    const val MAX_IMAGE_BYTES = 256L * 1024 * 1024
    private const val PAGE = 4096L
    private const val HEADER_BYTES = 4096

    /** Read only the header; the full file length is checked before interpreting any sizes. */
    private fun headerOf(file: File): ByteArray? = runCatching {
        if (!file.isFile || file.length() !in 32..MAX_IMAGE_BYTES) return@runCatching null
        ByteArray(minOf(file.length(), HEADER_BYTES.toLong()).toInt()).also { header ->
            RandomAccessFile(file, "r").use { it.readFully(header) }
        }
    }.getOrNull()

    fun classify(file: File): String? = headerOf(file)?.let { classify(it, file.length()) }

    fun validPatchInput(file: File): Boolean =
        headerOf(file)?.let { validPatchInput(it, file.length()) } == true

    /**
     * Structural recognition is separate from the engine's patching capability.
     * No current engine rebuilds AVB descriptors or a boot v4 signature.
     * Check before invoking either the native engine or a compatibility tool.
     */
    fun patchRefusal(file: File): String? = try {
        val header = headerOf(file)
        if (header == null || !validPatchInput(header, file.length())) {
            "只接受结构有效且包含 ramdisk 的 Android boot/init_boot v3 或 v4 镜像"
        } else if (u32(header, 40) == 4L && u32(header, 1580) != 0L) {
            "镜像包含 boot v4 签名；当前修补引擎不支持重建和签名，已停止修补"
        } else {
            val footer = ByteArray(4)
            RandomAccessFile(file, "r").use {
                it.seek(it.length() - 64)
                it.readFully(footer)
            }
            if (String(footer, Charsets.US_ASCII) == "AVBf") {
                "镜像包含 AVB 元数据；当前修补引擎不支持重建和签名，已停止修补"
            } else null
        }
    } catch (_: Exception) {
        "无法核验镜像的签名元数据，已停止修补"
    }

    private fun align(value: Long, page: Long) = (value + page - 1) / page * page
    private fun u32(bytes: ByteArray, at: Int, order: ByteOrder = ByteOrder.LITTLE_ENDIAN): Long =
        ByteBuffer.wrap(bytes).order(order).getInt(at).toLong() and 0xffffffffL

    fun bootPartition(header: ByteArray, length: Long): String? {
        if (header.size < 44 || length !in PAGE..MAX_IMAGE_BYTES ||
            String(header, 0, 8, Charsets.US_ASCII) != "ANDROID!") return null
        val version = u32(header, 40)
        val headerSize = if (version == 3L) 1580L else if (version == 4L) 1584L else return null
        if (header.size < headerSize || u32(header, 20) != headerSize) return null
        val kernel = u32(header, 8)
        val ramdisk = u32(header, 12)
        if (kernel == 0L && ramdisk == 0L) return null
        val signature = if (version == 4L) u32(header, 1580) else 0L
        val end = PAGE + align(kernel, PAGE) + align(ramdisk, PAGE) + signature
        if (end > length) return null
        return if (kernel > 0L) "boot" else "init_boot"
    }

    fun validPatchInput(header: ByteArray, length: Long): Boolean =
        bootPartition(header, length) != null && u32(header, 12) > 0L

    fun classify(header: ByteArray, length: Long): String? {
        if (header.size < 32 || length !in 32..MAX_IMAGE_BYTES) return null
        bootPartition(header, length)?.let { return it }
        if (String(header, 0, 8, Charsets.US_ASCII) == "VNDRBOOT") {
            val version = u32(header, 8)
            val size = if (version == 3L) 2112L else if (version == 4L) 2128L else return null
            if (header.size < size) return null
            val page = u32(header, 12)
            if (page !in 2048..65536 || page and (page - 1) != 0L || u32(header, 2096) != size) return null
            val ramdisk = u32(header, 24)
            val dtb = u32(header, 2100)
            val table = if (version == 4L) u32(header, 2112) else 0L
            val config = if (version == 4L) u32(header, 2124) else 0L
            val end = align(size, page) + align(ramdisk, page) + align(dtb, page) + align(table, page) + align(config, page)
            if (ramdisk == 0L || end > length) return null
            if (version == 4L) {
                val entries = u32(header, 2116)
                val entrySize = u32(header, 2120)
                // Divide before comparing so malformed 32-bit sizes cannot overflow Long.
                if (entries > 0L && (entrySize < 108L || entries > table / entrySize)) return null
                if (entries == 0L && table != 0L) return null
            }
            return "vendor_boot"
        }
        if (u32(header, 0, ByteOrder.BIG_ENDIAN) == 0xd7b7ab1eL) {
            val total = u32(header, 4, ByteOrder.BIG_ENDIAN)
            val size = u32(header, 8, ByteOrder.BIG_ENDIAN)
            val entrySize = u32(header, 12, ByteOrder.BIG_ENDIAN)
            val entries = u32(header, 16, ByteOrder.BIG_ENDIAN)
            val offset = u32(header, 20, ByteOrder.BIG_ENDIAN)
            val version = u32(header, 28, ByteOrder.BIG_ENDIAN)
            if (total !in 32..length || size !in 32..total || entrySize < 32 || entries == 0L ||
                offset < size || offset > total || entries > (total - offset) / entrySize || version > 1) return null
            return "dtbo"
        }
        return null
    }
}
