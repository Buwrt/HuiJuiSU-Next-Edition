package com.huijui.sunext.edition.core.root

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.UUID

/** Prepares an unverified candidate image only. This class never writes a block device. */
object DirectInstaller {
    private const val INIT_PROTOCOL = "HUI_BOOT_INIT_PROTOCOL=1"
    private val operationMutex = Mutex()
    @Volatile var lastOutputUri: Uri? = null
        private set
    @Volatile var lastOutputFile: File? = null
        private set

    suspend fun installActiveSlot(context: Context, onProgress: (String) -> Unit): Boolean =
        prepare(context, null, onProgress) != null

    suspend fun patchImage(context: Context, stockImageUri: Uri, onProgress: (String) -> Unit): File? =
        prepare(context, stockImageUri, onProgress)

    private data class Exported(val uri: Uri?, val file: File?, val label: String)

    private suspend fun prepare(context: Context, inputUri: Uri?, log: (String) -> Unit): File? =
        operationMutex.withLock {
            lastOutputUri = null
            lastOutputFile = null
            var local: File? = null
            var remote: String? = null
            var candidate: File? = null
            var exported: Exported? = null
            var complete = false
            try {
                val result = withContext(Dispatchers.IO) {
                    val tool = File(context.applicationInfo.nativeLibraryDir, "libhsud_cli.so")
                    check(tool.isFile && tool.canExecute()) { "离线镜像工具未安装到原生库目录，请重新构建应用" }
                    val token = UUID.randomUUID().toString().replace("-", "")
                    val work = Files.createTempDirectory(context.cacheDir.toPath(), "hui-patch-").toFile()
                    local = work
                    val stock = File(work, "stock.img")
                    if (inputUri != null) {
                        log("正在读取本地镜像，离线处理使用应用自身权限。")
                        val source = context.contentResolver.openInputStream(inputUri) ?: error("无法读取所选镜像")
                        source.use { input -> stock.outputStream().use { copyBounded(input, it) } }
                    } else {
                        val root = InstallIo.run("id -u", 5_000)
                        check(root.ok && root.output.trim() == "0") { "未取得已验证的 Root 权限，无法读取当前槽位" }
                        val layout = PartitionDetector.detect()
                        check(layout.error == null) { layout.error ?: "分区检测失败" }
                        val slot = layout.slot ?: error("无法确认当前槽位")
                        val names = partitionCandidates(slot) ?: error("无效槽位：$slot")
                        val partition = InstallIo.pickPartition(names, layout)
                            ?: error("当前槽位的 init_boot/boot 分区不存在、存在歧义或无法安全读取")
                        val entry = layout.entries.firstOrNull { it.path == partition }
                            ?: error("分区检测结果缺少设备来源")
                        val size = InstallIo.partitionSize(partition)
                        check(size in 1..FlashImagePolicy.MAX_IMAGE_BYTES && size == entry.sizeBytes) {
                            "当前分区容量未知、在检测后发生变化或超过 256 MiB 限制"
                        }
                        val staging = "/data/adb/huijui/patch-$token"
                        remote = staging
                        checked("mkdir -p ${q(staging)} && chmod 0700 ${q(staging)}")
                        log("正在只读提取 $partition，当前槽位：${slot.ifEmpty { "非 A/B" }}")
                        checked("test -b ${q(partition)} && test \"${'$'}(readlink -f ${q(partition)})\" = ${q(entry.canonicalPath)} && " +
                            "dd if=${q(partition)} of=${q("$staging/stock.img")} bs=4096", 120_000)
                        checked("cp ${q("$staging/stock.img")} ${q(stock.absolutePath)} && chown ${context.applicationInfo.uid}:${context.applicationInfo.uid} ${q(stock.absolutePath)} && chmod 0600 ${q(stock.absolutePath)}")
                        check(stock.length() == size) { "提取的镜像长度与分区容量不一致" }
                    }
                    FlashImagePolicy.patchRefusal(stock)?.let { error(it) }
                    val release = KernelVersionMatcher.currentKernelRelease()
                    val pick = when (val selection = InstallIo.resolveKo(context, release)) {
                        is InstallIo.KoPick.Missing -> error(selection.reason)
                        is InstallIo.KoPick.Ok -> selection.also {
                            check(it.compatible) { it.warning ?: "内核模块与运行内核不兼容" }
                        }
                    }
                    val init = File(work, "huijuiinit")
                    context.assets.open("exploit/huijuiinit").use { source -> init.outputStream().use { copyBounded(source, it) } }
                    check(init.length() in 64..16L * 1024 * 1024) { "启动负载大小无效" }
                    val initBytes = init.readBytes()
                    check(isArm64Executable(initBytes) && String(initBytes, Charsets.ISO_8859_1).contains(INIT_PROTOCOL)) {
                        "内置启动引擎不符合 HUI 协议 1，已停止修补"
                    }
                    val module = File(work, "hui_all.ko")
                    val moduleSource = pick.localPath?.let { File(it).inputStream() } ?: context.assets.open("exploit/${pick.assetName}")
                    moduleSource.use { source -> module.outputStream().use { copyBounded(source, it) } }
                    check(module.length() in 64..64L * 1024 * 1024) { "模块负载大小无效" }
                    val metadata = HuiModuleMetadata.read(module.readBytes())
                    check(metadata?.protocol == "1" && metadata.moduleName == "hui_all" &&
                        metadata.targetKmi == pick.branch && InstallIo.isCompatible(metadata.vermagic, release)) {
                        "暂存模块的协议、KMI 或 vermagic 复核失败"
                    }
                    log("模块按运行内核 $release 校验；所选镜像须与当前设备固件一致。")
                    log("正在离线生成 ${pick.branch} 的 HUI 候选镜像，并复核原始 init、kernel 和 ramdisk 项目。")
                    val patched = OfflineImagePatcher.patch(tool, stock, work, init, module, log)
                    val destination = File(context.cacheDir, "hui_candidate_${pick.branch}_${token.take(8)}.img")
                    candidate = destination
                    check(patched.renameTo(destination)) { "无法保存已核验的候选镜像" }
                    currentCoroutineContext().ensureActive()
                    exported = exportOutput(context, destination)
                    currentCoroutineContext().ensureActive()
                    log("已导出候选镜像：${exported!!.label}")
                    log("候选文件已通过离线完整性检查；固件一致性、设备启动和模块加载尚未验证。HUI LKM 不代表应用 Root 授权。")
                    exported!!.file ?: destination
                }
                // Also covers prompt cancellation while returning from the IO dispatcher.
                currentCoroutineContext().ensureActive()
                lastOutputUri = exported?.uri
                lastOutputFile = result
                complete = true
                result
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                log("修补已停止：${failure.message ?: "未知错误"}")
                null
            } finally {
                withContext(NonCancellable + Dispatchers.IO) {
                    if (!complete) {
                        exported?.uri?.let { uri -> runCatching { context.contentResolver.delete(uri, null, null) } }
                        exported?.file?.delete()
                        candidate?.delete()
                        lastOutputUri = null
                        lastOutputFile = null
                    } else if (exported?.file != null) candidate?.delete()
                    remote?.let { staging -> runCatching { InstallIo.run("rm -rf ${q(staging)}", 5_000) } }
                    local?.let { work -> runCatching { work.deleteRecursively() } }
                }
            }
        }

    internal fun partitionCandidates(slot: String): List<String>? = when (slot) {
        "", "_a", "_b" -> listOf("init_boot$slot", "boot$slot")
        else -> null
    }

    internal fun validBootHeader(bytes: ByteArray, length: Long): Boolean =
        FlashImagePolicy.validPatchInput(bytes, length)

    private fun isArm64Executable(bytes: ByteArray): Boolean = bytes.size >= 64 &&
        bytes[0] == 0x7f.toByte() && bytes[1] == 'E'.code.toByte() && bytes[2] == 'L'.code.toByte() &&
        bytes[3] == 'F'.code.toByte() && bytes[4] == 2.toByte() && bytes[5] == 1.toByte() &&
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getShort(18).toInt() == 183

    private suspend fun checked(command: String, timeoutMs: Long = 30_000) {
        val result = InstallIo.run(command, timeoutMs)
        check(result.ok) { result.output.takeLast(600).ifBlank { "底层命令失败" } }
    }

    private fun q(value: String) = InstallIo.quote(value)

    private suspend fun copyBounded(input: InputStream, output: OutputStream) {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            check(total <= FlashImagePolicy.MAX_IMAGE_BYTES) { "文件超过 256 MiB 限制" }
            output.write(buffer, 0, count)
        }
        currentCoroutineContext().ensureActive()
    }

    private suspend fun exportOutput(context: Context, file: File): Exported {
        if (Build.VERSION.SDK_INT >= 29) return exportDownloads(context, file)
        run {
            val directory = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                ?.let { File(it, "HuiJuiSU") } ?: error("应用下载目录不可用")
            check(directory.isDirectory || directory.mkdirs()) { "无法创建应用下载目录" }
            val temporary = File.createTempFile("hui-export-", ".tmp", directory)
            val destination = File(directory, file.name)
            try {
                file.inputStream().use { input -> temporary.outputStream().use { output -> copyBounded(input, output); output.fd.sync() } }
                currentCoroutineContext().ensureActive()
                check(!destination.exists() && temporary.renameTo(destination)) { "无法保存候选镜像到应用下载目录" }
                return Exported(null, destination, destination.absolutePath)
            } finally {
                temporary.delete()
            }
        }
    }

    @androidx.annotation.RequiresApi(29)
    private suspend fun exportDownloads(context: Context, file: File): Exported {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/HuiJuiSU")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("无法创建下载输出项")
        var published = false
        try {
            val stream = resolver.openOutputStream(uri) ?: error("无法打开下载输出流")
            stream.use { output -> file.inputStream().use { input -> copyBounded(input, output) } }
            currentCoroutineContext().ensureActive()
            check(resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) == 1) {
                "无法完成下载输出项"
            }
            published = true
            return Exported(uri, null, "Download/HuiJuiSU/${file.name}")
        } finally {
            if (!published) runCatching { resolver.delete(uri, null, null) }
        }
    }
}
