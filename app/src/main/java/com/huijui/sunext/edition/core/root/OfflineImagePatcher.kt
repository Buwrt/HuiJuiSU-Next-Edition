package com.huijui.sunext.edition.core.root

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** File-only preparation under the app UID. No shell, device access, or privilege request. */
internal object OfflineImagePatcher {
    suspend fun patch(tool: File, stock: File, directory: File, init: File, module: File, log: (String) -> Unit): File {
        check(tool.isFile && tool.canExecute()) { "离线镜像工具未安装到原生库目录，请重新构建应用" }
        FlashImagePolicy.patchRefusal(stock)?.let { error(it) }
        val coroutine = currentCoroutineContext()
        val checkpoint = { coroutine.ensureActive() }
        val originalHash = OfflineRamdisk.digest(stock, checkpoint)
        requireZeroTail(stock, checkpoint)
        val format = packedFormat(stock)
        val unpack = File(directory, "unpack").also { check(it.mkdir()) }
        run(tool, unpack, listOf("unpack", "-h", stock.absolutePath), log)
        preservePackedKernel(stock, unpack, checkpoint)
        val ramdisk = File(unpack, "ramdisk.cpio")
        val before = OfflineRamdisk.read(ramdisk, checkpoint)
        OfflineRamdisk.requireClean(before)
        val rewritten = File(unpack, "ramdisk-rewritten.cpio")
        OfflineRamdisk.rewrite(ramdisk, rewritten, before, init, module, checkpoint)
        check(ramdisk.delete() && rewritten.renameTo(ramdisk)) { "无法替换临时 ramdisk" }
        val candidate = File(directory, "candidate.img")
        run(tool, unpack, listOf("repack", stock.absolutePath, candidate.absolutePath), log)
        FlashImagePolicy.patchRefusal(candidate)?.let { error("候选镜像无效：$it") }
        requireZeroTail(candidate, checkpoint)
        verifyEnvelope(stock, candidate, checkpoint)
        check(packedFormat(candidate) == format) { "候选镜像改变了 ramdisk 压缩格式" }
        val verify = File(directory, "verify").also { check(it.mkdir()) }
        run(tool, verify, listOf("unpack", "-h", candidate.absolutePath), log)
        OfflineRamdisk.verify(before, OfflineRamdisk.read(File(verify, "ramdisk.cpio"), checkpoint), init, module)
        check(OfflineRamdisk.digest(stock, checkpoint) == originalHash) { "源镜像校验值发生变化，已停止导出" }
        check(OfflineRamdisk.digest(candidate, checkpoint) != originalHash) { "候选镜像未发生修补" }
        checkpoint()
        return candidate
    }

    private suspend fun run(tool: File, directory: File, arguments: List<String>, log: (String) -> Unit) {
        val result = BoundedProcessRunner.run(
            listOf(tool.absolutePath) + arguments, timeoutMs = 120_000, mergeError = true,
            maxOutputBytes = 64 * 1024, maxLines = 512,
            launcher = { command, merge ->
                ProcessBuilder(command).directory(directory).redirectErrorStream(merge).apply {
                    environment().remove("PATCHVBMETAFLAG")
                    environment().remove("KEEPVERITY")
                    environment().remove("KEEPFORCEENCRYPT")
                }.start()
            }
        )
        if (result.stdout.isNotBlank()) log(result.stdout.takeLast(4_000))
        check(result.success) { result.diagnostic ?: "离线镜像工具退出失败（${result.exitCode}）" }
    }

    private fun packedFormat(file: File): String = RandomAccessFile(file, "r").use { input ->
        val header = ByteArray(44).also { input.readFully(it) }
        val kernel = unsigned(header, 8)
        val ramdisk = unsigned(header, 12)
        check(ramdisk >= 6) { "镜像 ramdisk 过短" }
        input.seek(4096 + ((kernel + 4095) / 4096 * 4096))
        val magic = ByteArray(6).also { input.readFully(it) }
        val hex = magic.joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
        when {
            hex.startsWith("303730373031") || hex.startsWith("303730373032") -> "newc"
            hex.startsWith("1f8b") -> "gzip"
            hex.startsWith("02214c18") -> "lz4_legacy"
            else -> error("暂不支持此 ramdisk 压缩格式；已停止修补")
        }
    }

    private fun requireZeroTail(file: File, checkpoint: () -> Unit) {
        RandomAccessFile(file, "r").use { input ->
            val header = ByteArray(44).also { input.readFully(it) }
            val end = 4096 + ((unsigned(header, 8) + 4095) / 4096 * 4096) +
                ((unsigned(header, 12) + 4095) / 4096 * 4096)
            check(end <= input.length()) { "镜像内容边界不完整" }
            input.seek(end)
            val buffer = ByteArray(64 * 1024)
            while (input.filePointer < input.length()) {
                checkpoint()
                val count = minOf(buffer.size.toLong(), input.length() - input.filePointer).toInt()
                input.readFully(buffer, 0, count)
                check((0 until count).all { buffer[it] == 0.toByte() }) { "镜像包含不受支持的尾部数据，已停止修补" }
            }
        }
    }

    private fun preservePackedKernel(stock: File, unpack: File, checkpoint: () -> Unit) {
        RandomAccessFile(stock, "r").use { source ->
            val header = ByteArray(44).also { source.readFully(it) }
            var remaining = unsigned(header, 8)
            if (remaining == 0L) return
            source.seek(4096)
            File(unpack, "kernel").outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (remaining > 0) {
                    checkpoint()
                    val count = minOf(buffer.size.toLong(), remaining).toInt()
                    source.readFully(buffer, 0, count)
                    output.write(buffer, 0, count)
                    remaining -= count
                }
                output.fd.sync()
            }
            // A detected appended DTB is already contained in the original packed bytes.
            val splitDtb = File(unpack, "kernel_dtb")
            check(!splitDtb.exists() || splitDtb.delete()) { "无法清理临时分离的 kernel DTB" }
        }
    }

    private fun verifyEnvelope(stock: File, candidate: File, checkpoint: () -> Unit) {
        RandomAccessFile(stock, "r").use { source ->
            RandomAccessFile(candidate, "r").use { output ->
                val original = ByteArray(1584).also { source.readFully(it) }
                val changed = ByteArray(1584).also { output.readFully(it) }
                val headerSize = unsigned(original, 20).toInt()
                check((0 until headerSize).all { it in 12..15 || original[it] == changed[it] }) {
                    "候选镜像改变了 ramdisk 大小以外的启动头字段"
                }
                val kernel = unsigned(original, 8)
                source.seek(4096)
                output.seek(4096)
                val a = ByteArray(64 * 1024)
                val b = ByteArray(a.size)
                var remaining = kernel
                while (remaining > 0) {
                    checkpoint()
                    val count = minOf(a.size.toLong(), remaining).toInt()
                    source.readFully(a, 0, count)
                    output.readFully(b, 0, count)
                    check((0 until count).all { a[it] == b[it] }) { "候选镜像改变了原始 kernel 字节" }
                    remaining -= count
                }
            }
        }
    }

    private fun unsigned(bytes: ByteArray, offset: Int): Long =
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(offset).toLong() and 0xffffffffL
}
