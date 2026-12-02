package com.huijui.sunext.edition.core.root

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest

/** Bounded newc rewriting. Existing entry metadata and bytes are retained, never extracted. */
internal object OfflineRamdisk {
    private const val MAX_BYTES = 256L * 1024 * 1024
    private const val MAX_ENTRIES = 65_536
    private const val MAX_NAME_BYTES = 4096L
    private const val REGULAR = 0x8000L
    private const val SYMLINK = 0xa000L

    data class Entry(
        val name: String,
        val magic: String,
        val fields: List<Long>,
        val offset: Long,
        val sha256: String,
        val linkTarget: String? = null
    ) {
        val size: Long get() = fields[6]
        val mode: Long get() = fields[1]
        // namesize is the only field that changes when init becomes init.real.
        fun equivalent(other: Entry): Boolean = magic == other.magic && sha256 == other.sha256 &&
            fields.filterIndexed { index, _ -> index != 11 } ==
            other.fields.filterIndexed { index, _ -> index != 11 }
    }

    data class Archive(val entries: Map<String, Entry>, val trailer: Entry)

    fun read(file: File, checkpoint: () -> Unit = {}): Archive {
        check(file.isFile && file.length() in 110..MAX_BYTES) { "ramdisk 为空或超过 256 MiB 限制" }
        return RandomAccessFile(file, "r").use { input ->
            val entries = linkedMapOf<String, Entry>()
            val buffer = ByteArray(64 * 1024)
            while (input.filePointer < input.length()) {
                checkpoint()
                check(input.length() - input.filePointer >= 110) { "CPIO 文件头不完整" }
                val header = ByteArray(110).also { input.readFully(it) }
                val magic = String(header, 0, 6, Charsets.US_ASCII)
                check(magic == "070701" || magic == "070702") { "只支持完整的 newc CPIO ramdisk" }
                val fields = (0 until 13).map { index ->
                    val text = String(header, 6 + index * 8, 8, Charsets.US_ASCII)
                    check(text.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) { "CPIO 数值字段无效" }
                    text.toLong(16)
                }
                val nameSize = fields[11]
                check(nameSize in 1..MAX_NAME_BYTES && nameSize <= input.length() - input.filePointer) { "CPIO 名称长度无效" }
                val nameBytes = ByteArray(nameSize.toInt()).also { input.readFully(it) }
                check(nameBytes.last() == 0.toByte() && nameBytes.dropLast(1).none { it == 0.toByte() }) { "CPIO 名称未正确终止" }
                val name = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(nameBytes, 0, nameBytes.size - 1)).toString()
                val offset = align(input.filePointer)
                val size = fields[6]
                check(offset <= input.length() && size <= input.length() - offset) { "CPIO 内容超出文件边界" }
                val initLink = (fields[1] and 0xf000L) == SYMLINK && name == "init"
                check(!initLink || size in 1..MAX_NAME_BYTES) { "原始 init 符号链接目标长度无效" }
                val linkBytes = if (initLink) ByteArray(size.toInt()) else null
                val end = align(offset + size)
                check(end <= input.length()) { "CPIO 对齐边界不完整" }
                input.seek(offset)
                val hash = MessageDigest.getInstance("SHA-256")
                var checksum = 0L
                var remaining = size
                while (remaining > 0) {
                    checkpoint()
                    val count = minOf(buffer.size.toLong(), remaining).toInt()
                    input.readFully(buffer, 0, count)
                    linkBytes?.let { buffer.copyInto(it, (size - remaining).toInt(), 0, count) }
                    hash.update(buffer, 0, count)
                    if (magic == "070702") for (index in 0 until count) checksum = (checksum + (buffer[index].toInt() and 255)) and 0xffffffffL
                    remaining -= count
                }
                check(if (magic == "070702") checksum == fields[12] else fields[12] == 0L) { "CPIO 校验字段不一致" }
                val target = linkBytes?.let { bytes ->
                    Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
                }
                val entry = Entry(name, magic, fields, offset, hex(hash.digest()), target)
                input.seek(end)
                if (name == "TRAILER!!!") {
                    check(size == 0L) { "CPIO 结束项包含异常数据" }
                    while (input.filePointer < input.length()) {
                        checkpoint()
                        val count = minOf(buffer.size.toLong(), input.length() - input.filePointer).toInt()
                        input.readFully(buffer, 0, count)
                        check((0 until count).all { buffer[it] == 0.toByte() }) { "不支持拼接或带额外数据的 CPIO" }
                    }
                    return@use Archive(entries, entry)
                }
                check(validName(name)) { "CPIO 路径不受支持" }
                check(entries.size < MAX_ENTRIES && entries.put(name, entry) == null) { "CPIO 项目过多或名称重复" }
            }
            error("CPIO 缺少结束项")
        }
    }

    fun requireClean(archive: Archive) {
        val init = archive.entries["init"] ?: error("ramdisk 缺少原始 init，不能创建启动候选镜像")
        check((init.mode and 0xf000L) in setOf(REGULAR, SYMLINK) && init.size > 0 && init.fields[4] == 1L &&
            ((init.mode and 0xf000L) == SYMLINK || init.mode and 0x49L != 0L)) {
            "原始 init 必须是独立的普通文件或符号链接"
        }
        if ((init.mode and 0xf000L) == SYMLINK) {
            val target = init.linkTarget.orEmpty()
            check(target !in setOf("init", "/init", "init.real", "/init.real", ".", "/.") && validName(target.removePrefix("/"))) {
                "原始 init 符号链接目标无效或指向自身"
            }
        }
        val markers = setOf("init.real", "hui_all.ko", "huijui_phantom.ko", "kernelsu.ko", "init.magisk.rc", "magisk", ".magisk", ".backup")
        check(archive.entries.keys.none { name -> name in markers || name.startsWith(".backup/") || name.startsWith(".magisk/") }) {
            "镜像包含现有修补标记或 init 备份；请使用干净的原厂镜像"
        }
    }

    fun rewrite(source: File, output: File, archive: Archive, init: File, module: File, checkpoint: () -> Unit = {}) {
        requireClean(archive)
        check(source.canonicalFile != output.canonicalFile && !output.exists()) { "ramdisk 输出必须是独立的新文件" }
        check(init.isFile && module.isFile && init.length() in 1..MAX_BYTES && module.length() in 1..MAX_BYTES) { "启动负载无效" }
        val nextInode = (archive.entries.values.maxOfOrNull { it.fields[0] } ?: 0) + 1
        check(nextInode <= 0xfffffffdL) { "CPIO inode 空间不足" }
        try {
            RandomAccessFile(source, "r").use { input ->
                RandomAccessFile(output, "rw").use { out ->
                    for (entry in archive.entries.values) {
                        checkpoint()
                        writeEntry(out, if (entry.name == "init") "init.real" else entry.name, entry.magic, entry.fields) {
                            input.seek(entry.offset)
                            copy(input, out, entry.size, checkpoint)
                        }
                    }
                    for ((index, payload) in listOf("init" to init, "hui_all.ko" to module).withIndex()) {
                        val (name, file) = payload
                        val fields = listOf<Long>(nextInode + index, REGULAR or (if (name == "init") 0x1e8L else 0x1a4L),
                            0, 0, 1, 0, file.length(), 0, 0, 0, 0, 0, 0)
                        writeEntry(out, name, "070701", fields) {
                            RandomAccessFile(file, "r").use { copy(it, out, it.length(), checkpoint) }
                        }
                    }
                    writeEntry(out, "TRAILER!!!", archive.trailer.magic, archive.trailer.fields) {}
                    check(out.length() <= MAX_BYTES) { "修补后的 ramdisk 超过 256 MiB 限制" }
                    out.fd.sync()
                }
            }
        } catch (failure: Throwable) {
            output.delete()
            throw failure
        }
    }

    fun verify(before: Archive, after: Archive, init: File, module: File) {
        check(after.entries.keys == before.entries.keys + setOf("init.real", "hui_all.ko")) { "候选 ramdisk 项目不一致" }
        for ((name, entry) in before.entries) {
            check(entry.equivalent(after.entries[if (name == "init") "init.real" else name] ?: error("候选 ramdisk 缺少 $name"))) {
                "候选 ramdisk 改变了原始项目：$name"
            }
        }
        for ((name, file, mode) in listOf(Triple("init", init, REGULAR or 0x1e8L), Triple("hui_all.ko", module, REGULAR or 0x1a4L))) {
            val entry = after.entries.getValue(name)
            check(entry.mode == mode && entry.fields[2] == 0L && entry.fields[3] == 0L && entry.fields[4] == 1L &&
                entry.size == file.length() && entry.sha256 == digest(file)) { "候选 ramdisk 负载校验失败：$name" }
        }
    }

    fun digest(file: File, checkpoint: () -> Unit = {}): String {
        val hash = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                checkpoint()
                val count = input.read(buffer)
                if (count < 0) break
                hash.update(buffer, 0, count)
            }
        }
        return hex(hash.digest())
    }

    private fun validName(name: String): Boolean = name == "." ||
        (name.isNotEmpty() && !name.startsWith('/') && name.none { it.code < 32 || it == '\\' } &&
            name.split('/').none { it.isEmpty() || it == "." || it == ".." })

    private fun writeEntry(output: RandomAccessFile, name: String, magic: String, fields: List<Long>, content: () -> Unit) {
        val bytes = name.toByteArray(Charsets.UTF_8) + byteArrayOf(0)
        val updated = fields.toMutableList().also { it[11] = bytes.size.toLong() }
        output.write((magic + updated.joinToString("") { it.toString(16).padStart(8, '0') }).toByteArray(Charsets.US_ASCII))
        output.write(bytes)
        pad(output)
        content()
        pad(output)
    }

    private fun copy(input: RandomAccessFile, output: RandomAccessFile, size: Long, checkpoint: () -> Unit) {
        val buffer = ByteArray(64 * 1024)
        var remaining = size
        while (remaining > 0) {
            checkpoint()
            val count = minOf(buffer.size.toLong(), remaining).toInt()
            input.readFully(buffer, 0, count)
            output.write(buffer, 0, count)
            remaining -= count
            check(output.filePointer <= MAX_BYTES) { "修补后的 ramdisk 超过 256 MiB 限制" }
        }
    }

    private fun pad(output: RandomAccessFile) { repeat((align(output.filePointer) - output.filePointer).toInt()) { output.write(0) } }
    private fun align(value: Long): Long = (value + 3) and -4L
    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
}
