package com.huijui.sunext.edition.core.utils

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.io.Writer
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Bounded application-private log IO. Call on IO, except while handling a fatal crash. */
internal object DiagnosticLogStorage {
    const val MAX_BYTES = 256 * 1024
    private val lock = Any()

    fun readTail(file: File, maxBytes: Int = MAX_BYTES): String = synchronized(lock) {
        require(maxBytes in 1..MAX_BYTES)
        if (!file.isFile) return@synchronized ""
        RandomAccessFile(file, "r").use { input ->
            val count = minOf(input.length(), maxBytes.toLong()).toInt()
            val bytes = ByteArray(count)
            input.seek(input.length() - count)
            input.readFully(bytes)
            decodeTail(bytes, count)
        }
    }

    fun append(file: File, entry: String, maxBytes: Int = MAX_BYTES) = synchronized(lock) {
        require(maxBytes in 1..MAX_BYTES)
        val incoming = DiagnosticRedactor.redact(entry).toByteArray(Charsets.UTF_8)
        val recent = decodeTail(incoming, maxBytes).toByteArray(Charsets.UTF_8)
        val previous = if (recent.size < maxBytes) {
            val sanitized = DiagnosticRedactor.redact(readTail(file)).toByteArray(Charsets.UTF_8)
            decodeTail(sanitized, maxBytes - recent.size).toByteArray(Charsets.UTF_8)
        } else byteArrayOf()
        val contents = previous + recent
        val parent = file.absoluteFile.parentFile ?: error("缺少日志目录")
        check(parent.isDirectory || parent.mkdirs()) { "无法创建日志目录" }
        val temporary = File.createTempFile("hui-crash-", ".tmp", parent)
        try {
            FileOutputStream(temporary).use { output ->
                output.write(contents)
                output.fd.sync()
            }
            try {
                Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            temporary.delete()
        }
    }

    fun clear(file: File): Boolean = synchronized(lock) { !file.exists() || file.delete() }

    private fun decodeTail(bytes: ByteArray, maxBytes: Int): String {
        var start = (bytes.size - maxBytes).coerceAtLeast(0)
        // Do not decode a tail starting halfway through a multi-byte UTF-8 character.
        while (start < bytes.size && (bytes[start].toInt() and 0xC0) == 0x80) start++
        return String(bytes, start, bytes.size - start, Charsets.UTF_8)
    }
}

/** Avoid building a second unbounded copy of an exception message during a crash. */
internal class BoundedDiagnosticWriter(private val maxChars: Int) : Writer() {
    private val text = StringBuilder()
    private var truncated = false

    init { require(maxChars > 0) }

    override fun write(chars: CharArray, offset: Int, length: Int) {
        val remaining = (maxChars - text.length).coerceAtLeast(0)
        text.append(chars, offset, minOf(remaining, length))
        if (length > remaining) truncated = true
    }

    override fun flush() = Unit
    override fun close() = Unit
    override fun toString(): String {
        val safe = if (text.isNotEmpty() && text.last().isHighSurrogate()) text.substring(0, text.length - 1) else text.toString()
        return safe + if (truncated) "\n[崩溃内容已截断]\n" else ""
    }
}
