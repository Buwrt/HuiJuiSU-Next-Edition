package com.huijui.sunext.edition.core.root

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.CRC32
import java.util.zip.ZipFile

/** Validate a private copy before handing it to a backend; never extract or execute package content. */
internal object ModuleInstallArchive {
    data class Limits(
        val archiveBytes: Long = 256L * 1024 * 1024,
        val expandedBytes: Long = 512L * 1024 * 1024,
        val entries: Int = 4096,
        val modulePropBytes: Int = 64 * 1024
    ) {
        init {
            require(archiveBytes > 0 && expandedBytes > 0 && entries > 0 && modulePropBytes > 0)
        }
    }

    data class Inspection(val moduleId: String, val entries: Int, val expandedBytes: Long)
    data class Prepared(val file: File, val inspection: Inspection)

    /** Caller owns input. Any copy, validation or cancellation failure removes only this unique file. */
    fun prepare(
        input: InputStream,
        cacheDir: File,
        limits: Limits = Limits(),
        checkCancelled: () -> Unit = {}
    ): Prepared {
        val target = File.createTempFile("hypriv-module-", ".zip", cacheDir)
        try {
            target.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                var copied = 0L
                while (true) {
                    checkCancelled()
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count == 0) continue
                    require(count.toLong() <= limits.archiveBytes - copied) { "模块安装包超过压缩大小上限" }
                    output.write(buffer, 0, count)
                    copied += count
                }
                require(copied > 0L) { "模块安装包为空" }
                output.fd.sync()
            }
            val inspection = inspect(target, limits, checkCancelled)
            checkCancelled()
            return Prepared(target, inspection)
        } catch (failure: Throwable) {
            target.delete()
            throw failure
        }
    }

    fun inspect(file: File, limits: Limits = Limits(), checkCancelled: () -> Unit = {}): Inspection {
        require(file.length() in 1..limits.archiveBytes) { "模块安装包为空或超过压缩大小上限" }
        var expanded = 0L
        var count = 0
        var moduleProp: ByteArray? = null
        val paths = mutableMapOf<String, Boolean>()
        ZipFile(file).use { archive ->
            val entries = archive.entries()
            val buffer = ByteArray(64 * 1024)
            while (entries.hasMoreElements()) {
                checkCancelled()
                val entry = entries.nextElement()
                require(++count <= limits.entries) { "模块文件数量超过上限" }
                val name = entry.name
                val path = safePath(name)
                require(paths.put(path, entry.isDirectory) == null) { "模块包含重复或冲突的路径" }
                require(entry.size >= 0 && entry.crc >= 0) { "模块归档条目元数据不完整" }
                require(entry.size <= limits.expandedBytes - expanded) { "模块解压内容超过大小上限" }
                if (entry.isDirectory) {
                    require(entry.size == 0L) { "模块目录条目包含数据" }
                    continue
                }
                val properties = if (path == "module.prop") ByteArrayOutputStream() else null
                val checksum = CRC32()
                var entryBytes = 0L
                archive.getInputStream(entry).use { stream ->
                    while (true) {
                        checkCancelled()
                        val size = stream.read(buffer)
                        if (size < 0) break
                        if (size == 0) continue
                        require(size.toLong() <= limits.expandedBytes - expanded) { "模块解压内容超过大小上限" }
                        expanded += size
                        entryBytes += size
                        checksum.update(buffer, 0, size)
                        if (properties != null) {
                            require(entryBytes <= limits.modulePropBytes) { "module.prop 超过大小上限" }
                            properties.write(buffer, 0, size)
                        }
                    }
                }
                require(entryBytes == entry.size && checksum.value == entry.crc) { "模块归档内容损坏或校验失败" }
                if (properties != null) moduleProp = properties.toByteArray()
            }
        }
        require(count > 0) { "模块归档没有文件" }
        for (path in paths.keys) {
            var parent = path.substringBeforeLast('/', "")
            while (parent.isNotEmpty()) {
                require(paths[parent] != false) { "模块文件与目录路径冲突" }
                parent = parent.substringBeforeLast('/', "")
            }
        }
        val properties = moduleProp ?: error("缺少根目录 module.prop，不是合法模块")
        val ids = properties.toString(Charsets.UTF_8).removePrefix("\uFEFF").lineSequence()
            .map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith('#') }
            .filter { '=' in it && it.substringBefore('=').trim() == "id" }
            .map { it.substringAfter('=').trim() }.toList()
        require(ids.size == 1 && BuiltinCoreContract.isManageableModuleId(ids.single())) {
            "module.prop 缺少唯一有效 id，或与内置核心保留 id 冲突"
        }
        return Inspection(ids.single(), count, expanded)
    }

    private fun safePath(name: String): String {
        require(name.isNotEmpty() && name.length <= 4096 && !name.startsWith('/') && '\\' !in name &&
            name.none { it < ' ' || it == '\u007f' } && !Regex("^[A-Za-z]:").containsMatchIn(name)) {
            "模块包含非法路径"
        }
        val path = name.removeSuffix("/")
        require(path.isNotEmpty() && path.split('/').none { it.isEmpty() || it == "." || it == ".." }) {
            "模块包含非法路径"
        }
        return path
    }
}

/** Fixed backend commands only; an installed UI or an unknown provider cannot select a write target. */
internal enum class ModuleInstallBackend(val label: String, private val executable: String, private val arguments: String) {
    KERNELSU("KernelSU", "ksud", "module install"),
    MAGISK("Magisk", "magisk", "--install-module"),
    APATCH("APatch", "apd", "module install");

    fun command(zipPath: String): String = "$executable $arguments ${moduleInstallQuote(zipPath)} 2>&1"

    companion object {
        fun forManager(manager: RootManager): ModuleInstallBackend? = when (manager) {
            RootManager.KERNELSU, RootManager.KERNELSU_NEXT, RootManager.SUKISU_ULTRA,
            RootManager.BAKASU, RootManager.YUKISU, RootManager.KOWSU, RootManager.RKSU,
            RootManager.MKSU, RootManager.WILDKSU -> KERNELSU
            RootManager.MAGISK, RootManager.MAGISK_WEAVEMASK, RootManager.MAGISK_KITSUNE,
            RootManager.MAGISK_ALPHA, RootManager.MAGISK_DELTA -> MAGISK
            RootManager.APATCH, RootManager.ASTER, RootManager.FOLKPATCH -> APATCH
            else -> null
        }
    }
}

private fun moduleInstallQuote(value: String): String = "'" + value.replace("'", "'\"'\"'") + "'"
