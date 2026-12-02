package com.huijui.sunext.edition.core.root

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Read actual ELF .modinfo; file names alone are not compatibility evidence. */
object HuiModuleMetadata {
    data class Info(val vermagic: String, val moduleName: String, val protocol: String?, val targetKmi: String? = null)

    fun read(bytes: ByteArray): Info? = runCatching {
        require(bytes.size >= 64 && bytes[0] == 0x7f.toByte() &&
            bytes[1] == 69.toByte() && bytes[2] == 76.toByte() && bytes[3] == 70.toByte())
        require(bytes[4] == 2.toByte() && bytes[5] == 1.toByte()) // ELF64, little endian
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        fun u16(offset: Int) = buffer.getShort(offset).toInt() and 0xffff
        require(u16(16) == 1 && u16(18) == 183) // ET_REL, EM_AARCH64
        val start = buffer.getLong(40)
        val entrySize = u16(58)
        val count = u16(60)
        val namesIndex = u16(62)
        require(start >= 64 && entrySize >= 64 && count > 0 && namesIndex in 0 until count)
        require(start <= bytes.size.toLong() - count.toLong() * entrySize)
        fun section(index: Int) = (start + index.toLong() * entrySize).toInt()
        fun dataRange(header: Int): IntRange {
            val offset = buffer.getLong(header + 24)
            val size = buffer.getLong(header + 32)
            require(offset >= 0 && size >= 0 && offset <= bytes.size && size <= bytes.size - offset)
            return offset.toInt() until (offset + size).toInt()
        }
        val names = dataRange(section(namesIndex))
        fun sectionName(header: Int): String {
            val nameOffset = buffer.getInt(header)
            require(nameOffset >= 0 && nameOffset < names.count())
            val at = names.first + nameOffset
            val end = (at..names.last).firstOrNull { bytes[it] == 0.toByte() }
                ?: error("Unterminated section name")
            return String(bytes, at, end - at, Charsets.US_ASCII)
        }
        val modinfo = (0 until count).map(::section).first { sectionName(it) == ".modinfo" }
        val range = dataRange(modinfo)
        require(!range.isEmpty())
        val fields = String(bytes, range.first, range.count(), Charsets.ISO_8859_1)
            .split('\u0000').filter { '=' in it }.associate {
                it.substringBefore('=') to it.substringAfter('=')
            }
        val vermagic = fields["vermagic"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: error("Missing vermagic")
        val name = fields["name"]?.takeIf { it.matches(Regex("[A-Za-z0-9_]+")) }
            ?: error("Missing module name")
        Info(vermagic, name, fields["hui_protocol"], fields["hui_target_kmi"])
    }.getOrNull()

    fun isCompatible(vermagic: String?, release: String): Boolean {
        if (vermagic.isNullOrBlank() || release.isBlank()) return false
        return vermagic.substringBefore(' ') == release.trim()
    }
}
