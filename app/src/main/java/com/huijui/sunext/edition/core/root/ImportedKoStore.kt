package com.huijui.sunext.edition.core.root

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest

/** App-private, user-selected HUI kernel module for exact vendor builds. Never auto-loads. */
object ImportedKoStore {
    private const val MAX_BYTES = 32 * 1024 * 1024
    private val mutex = Mutex()
    data class Result(val ok: Boolean, val message: String)
    data class Imported(val file: File, val metadata: HuiModuleMetadata.Info, val sha256: String)

    private fun selected(context: Context) = File(context.filesDir, "hui-kernel/selected.ko")

    fun current(context: Context): Imported? = synchronized(this) {
        val file = selected(context)
        runCatching {
            if (!file.isFile || file.length() !in 64..MAX_BYTES.toLong()) return@synchronized null
            val bytes = AtomicFile(file).openRead().use { it.readBytes() }
            val metadata = HuiModuleMetadata.read(bytes) ?: return@synchronized null
            if (!validIdentity(metadata)) return@synchronized null
            Imported(file, metadata, digest(bytes))
        }.getOrNull()
    }

    suspend fun importModule(context: Context, uri: Uri): Result = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                check(KernelVersionMatcher.currentArchitecture() == "arm64") { "当前只提供 arm64 HUI 模块支持" }
                val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                    ByteArrayOutputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            check(output.size().toLong() + count <= MAX_BYTES) { "模块超过 32 MiB 大小限制" }
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    }
                } ?: error("无法读取所选模块")
                val info = HuiModuleMetadata.read(bytes) ?: error("需要有效的 arm64 ELF 可重定位内核模块和 .modinfo")
                check(validIdentity(info)) { "需要 HUI 协议 1 的 hui_all 模块，不接受改名或未标识的旧二进制" }
                val release = KernelVersionMatcher.currentKernelRelease()
                check(HuiModuleMetadata.isCompatible(info.vermagic, release)) {
                    "目标 ${info.vermagic.substringBefore(' ')} 与当前内核 $release 不一致"
                }
                val branch = KernelVersionMatcher.getCurrentGkiInfo()?.branch
                check(branch == null || info.targetKmi == branch) { "模块 KMI 标识 ${info.targetKmi ?: "缺失"} 与 $branch 不符" }
                synchronized(this@ImportedKoStore) {
                    val destination = selected(context)
                    check(destination.parentFile?.isDirectory == true || destination.parentFile?.mkdirs() == true)
                    val atomic = AtomicFile(destination)
                    val stream = atomic.startWrite()
                    try {
                        stream.write(bytes)
                        atomic.finishWrite(stream)
                    } catch (failure: Exception) {
                        atomic.failWrite(stream)
                        throw failure
                    }
                }
                Result(true, "已保存设备专用 HUI 模块，尚未加载。目标：${info.vermagic}\nSHA-256：${digest(bytes)}\n加载时仍由内核验证签名和符号版本。")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Result(false, failure.message ?: "模块导入失败")
            }
        }
    }

    suspend fun clear(context: Context): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock { synchronized(this@ImportedKoStore) {
            val file = selected(context)
            AtomicFile(file).delete()
            !file.exists()
        } }
    }

    internal fun validIdentity(info: HuiModuleMetadata.Info) = info.protocol == "1" && info.moduleName == "hui_all"

    private fun digest(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it.toInt() and 255) }
}
