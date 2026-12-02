package com.huijui.sunext.edition.core.root

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * 刷写 / 注入链路共用的底层工具。
 *
 * 为什么要单独抽一层：
 *   改造前 `DirectInstaller` / `OtaInstaller` / `HuijuiFlashManager` 各自实现了一份
 *   `ProcessBuilder("su","-c",...).start()`（直装里 20+ 次、OTA 里 20+ 次），
 *   每一条命令都新起一个 su 进程，慢、且**丢掉退出码** —— 只能靠 grep 报错文本判断成败。
 *   现在统一走 `HuijuiShell`（有独立超时的命令），每条命令都能拿到真实 exit code。
 *
 * 这里不做任何业务判断，只提供可靠的原语。
 */
object InstallIo {

    data class Result(val ok: Boolean, val output: String)

    private const val DEFAULT_TIMEOUT = 120_000L
    private const val WRITE_TIMEOUT = 10 * 60_000L

    // ── 基础执行 ────────────────────────────────────────────────────

    suspend fun run(command: String, timeoutMs: Long = DEFAULT_TIMEOUT): Result {
        val r = HuijuiShell.exec(command, useCache = false, timeoutMs = timeoutMs)
        return Result(r.isSuccess, (r.out + r.err).joinToString("\n").trim())
    }

    suspend fun exists(path: String): Boolean =
        run("test -e ${quote(path)}").ok

    suspend fun size(path: String): Long = firstLong(
        run("stat -c %s ${quote(path)} 2>/dev/null || echo 0")
    )

    /** 分区真实字节数。老 toybox 没有 blockdev 时退回 /sys 读扇区数。 */
    suspend fun partitionSize(device: String): Long {
        val byBlockdev = firstLong(run("blockdev --getsize64 ${quote(device)} 2>/dev/null || echo 0"))
        if (byBlockdev > 0L) return byBlockdev
        val node = run("readlink -f ${quote(device)} 2>/dev/null || printf '%s\n' ${quote(device)}").output.lineSequence()
            .firstOrNull()?.substringAfterLast('/').orEmpty()
        if (!node.matches(Regex("[A-Za-z0-9_.-]+"))) return 0L
        val sectors = firstLong(run("cat /sys/class/block/$node/size 2>/dev/null || echo 0"))
        return if (sectors in 1..Long.MAX_VALUE / 512L) sectors * 512L else 0L
    }

    suspend fun currentSlot(): String = PartitionDetector.detect().let { layout ->
        layout.slot.takeIf { layout.error == null } ?: "unknown"
    }

    /** A/B 设备的另一槽；非 A/B 返回 null。 */
    suspend fun otherSlot(): String? = when (val s = currentSlot()) {
        "_a" -> "_b"
        "_b" -> "_a"
        else -> null
    }

    /** Resolve exact active-slot names from one fresh device inventory. */
    suspend fun pickPartition(names: List<String>): String? = pickPartition(names, PartitionDetector.detect())

    internal fun pickPartition(names: List<String>, layout: PartitionLayout.Snapshot): String? {
        val slot = layout.slot ?: return null
        if (layout.error != null) return null
        for (name in names) {
            val base = PartitionLayout.baseName(name)
            if (!PartitionLayout.matchesDevice(base, slot, "/dev/block/by-name/$name")) return null
            val entry = layout.resolve(base, slot).entry
            if (entry != null) return entry.path.takeIf { it.isNotBlank() && entry.name == name && !entry.logical }
            // A present but ambiguous/unusable preferred target must never fall
            // through to a different partition such as boot instead of init_boot.
            if (layout.entries.any { it.name == name }) return null
        }
        return null
    }

    private fun firstLong(r: Result): Long =
        r.output.lineSequence().mapNotNull { it.trim().toLongOrNull() }.firstOrNull() ?: 0L

    // ── 写入与校验 ──────────────────────────────────────────────────

    /**
     * 把镜像写进分区。
     *
     * 相对旧代码补的四件事：
     *   1. `conv=fsync` + 末尾 `sync` —— 旧代码写完直接提示"成功了快去重启"，
     *      数据还在 page cache 里，一重启就是半截镜像 → 变砖。
     *   2. 检查 dd 的退出码 —— 旧代码用 `> /dev/null 2>&1` 把一切错误吞掉了。
     *   3. 写入前先核对容量，镜像大于分区直接拒绝。
     *   4. 写后按**完整长度**回读校验 —— 旧 OTA 只比对了 1 个 4KB 块，
     *      基本等于没校验（写坏中段照样报"校验通过"）。
     */
    suspend fun writeImage(imagePath: String, device: String): Result = withContext(Dispatchers.IO) {
        PartitionOperationCoordinator.mutex.withLock { writeImageLocked(imagePath, device) }
    }

    /** Caller holds the partition-operation mutex. A started write is verified before cancellation resumes. */
    internal suspend fun writeImageLocked(imagePath: String, device: String, expectedCanonical: String? = null): Result = withContext(Dispatchers.IO) {
        val layout = PartitionDetector.detect()
        val slot = layout.slot
        if (layout.error != null || slot == null || !PartitionBackupPolicy.flashDeviceForSlot(device, slot)) {
            return@withContext Result(false, "目标设备节点与当前槽位不匹配，已拒绝写入")
        }
        val partition = PartitionLayout.baseName(device.substringAfterLast('/'))
        val target = layout.resolve(partition, slot).entry
        if (target == null || target.logical || target.readOnly != false ||
            (expectedCanonical != null && expectedCanonical != target.canonicalPath) || layout.entries.none {
            it.path == device && it.canonicalPath == target.canonicalPath && !it.logical
        }) return@withContext Result(false, "目标设备与实时分区检测结果不一致、存在歧义或只读，已拒绝写入")
        if (!PartitionBackupPolicy.flashDevice(device) ||
            !run("test -b ${quote(device)} && " + PartitionBackupPolicy.fileGuard(imagePath)).ok)
            return@withContext Result(false, "镜像必须是普通文件，目标必须是明确的启动分区块设备")
        val imgSize = size(imagePath)
        if (imgSize !in 1..FlashImagePolicy.MAX_IMAGE_BYTES) return@withContext Result(false, "镜像为空或超过大小限制：$imagePath")

        val partSize = partitionSize(device)
        if (partSize <= 0L || partSize != target.sizeBytes) return@withContext Result(false, "无法读取分区容量，或容量在检测后发生变化：$device")
        if (imgSize > partSize) {
            return@withContext Result(
                false,
                "镜像 ${mb(imgSize)}MB 超出分区 ${mb(partSize)}MB，已拒绝写入"
            )
        }

        // 写之前先确认分区不是只读 —— 有些机型/ROM 会把 boot 分区 mark 成 ro，
        // 这时 dd 会以 EROFS 失败，但报错信息里看不出是"只读"。
        val ro = run("blockdev --getro ${quote(device)} 2>/dev/null").output.trim()
        if (ro == "1") {
            return@withContext Result(
                false,
                "分区处于只读状态（$device），已停止写入。请通过设备支持的恢复流程处理。"
            )
        }

        val srcHash = sha256File(imagePath) ?: return@withContext Result(false, "无法计算源镜像校验值，未写入")
        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) {
            // A failed/partial write is returned to the caller for rollback; do not blindly retry it.
            val written = run("test \"${'$'}(readlink -f ${quote(device)})\" = ${quote(target.canonicalPath)} && " +
                "dd if=${quote(imagePath)} of=${quote(device)} bs=4096 conv=fsync && sync", WRITE_TIMEOUT)
            if (!written.ok) return@withContext Result(false, "写入或同步失败：${written.output.takeLast(600)}")
            val dstHash = deviceDigest(device, imgSize, "sha256sum", 64)
                ?: return@withContext Result(false, "无法完整回读分区校验值")
            if (srcHash != dstHash) Result(false, "回读校验不一致（源 $srcHash / 分区 $dstHash）")
            else Result(true, "已写入并完成全长 SHA-256 校验：${mb(imgSize)}MB → $device")
        }
    }

    suspend fun sha256File(path: String): String? = fileDigest(path, "sha256sum", 64)
    suspend fun md5File(path: String): String? = fileDigest(path, "md5sum", 32)
    private suspend fun fileDigest(path: String, program: String, digits: Int): String? {
        val result = run(PartitionBackupPolicy.fileGuard(path) + " && $program ${quote(path)}")
        return result.output.substringBefore(' ').trim().takeIf { result.ok && Regex("[a-f0-9]{$digits}").matches(it) }
    }

    suspend fun md5Device(device: String, bytes: Long): String? {
        return deviceDigest(device, bytes, "md5sum", 32)
    }

    private suspend fun deviceDigest(device: String, bytes: Long, program: String, digits: Int): String? {
        if (bytes !in 1..FlashImagePolicy.MAX_IMAGE_BYTES) return null
        val temporary = PartitionBackupPolicy.DIRECTORY + "/.readback-" + UUID.randomUUID().toString()
        return try {
            val result = run(PartitionBackupPolicy.directoryGuard() + " && umask 077 && " +
                "head -c $bytes ${quote(device)} > ${quote(temporary)} && " +
                "test \"${'$'}(stat -c %s ${quote(temporary)})\" = $bytes && $program ${quote(temporary)}", WRITE_TIMEOUT)
            result.output.substringBefore(' ').trim().takeIf { result.ok && Regex("[a-f0-9]{$digits}").matches(it) }
        } finally {
            withContext(NonCancellable) { run("rm -f ${quote(temporary)}", 5_000) }
        }
    }

    // ── assets 投递 ─────────────────────────────────────────────────

    /** 把 assets 里的可执行文件落到目标路径并赋权。 */
    suspend fun stageAsset(
        context: Context,
        assetPath: String,
        remotePath: String,
        mode: String = "0755"
    ): Boolean = withContext(Dispatchers.IO) {
        if (mode !in setOf("0600", "0644", "0700", "0755")) return@withContext false
        // A unique file prevents simultaneous patch/load operations overwriting each other.
        val local = runCatching { File.createTempFile("hui-stage-", ".bin", context.cacheDir) }
            .getOrNull() ?: return@withContext false
        try {
            val copied = runCatching {
                context.assets.open(assetPath).use { input ->
                    local.outputStream().use { output -> input.copyTo(output) }
                }
                true
            }.getOrDefault(false)
            if (!copied) return@withContext false
            run("cp ${quote(local.absolutePath)} ${quote(remotePath)} && chmod $mode ${quote(remotePath)}").ok
        } finally {
            local.delete()
        }
    }

    // ── 内核模块选择 ────────────────────────────────────────────────

    sealed interface KoPick {
        data class Ok(
            val assetName: String,
            val branch: String,
            val vermagic: String?,
            val compatible: Boolean,
            val warning: String?,
            val localPath: String? = null
        ) : KoPick

        data class Missing(val reason: String) : KoPick
    }

    fun readModuleMetadata(context: Context, assetPath: String): HuiModuleMetadata.Info? =
        runCatching { context.assets.open(assetPath).use { HuiModuleMetadata.read(it.readBytes()) } }.getOrNull()

    fun readVermagic(context: Context, assetPath: String): String? =
        readModuleMetadata(context, assetPath)?.vermagic

    /** Conservative preflight: kernel signature/CRC checks remain authoritative at insmod. */
    fun isCompatible(vermagic: String?, kernelRelease: String): Boolean =
        HuiModuleMetadata.isCompatible(vermagic, kernelRelease)

    fun availableKos(context: Context): List<String> =
        runCatching { context.assets.list("exploit")?.filter { name ->
            KernelVersionMatcher.supportedBranches().any { KernelVersionMatcher.assetName(it) == name }
        }?.sorted() }.getOrNull() ?: emptyList()

    suspend fun resolveKo(context: Context, kernelRelease: String): KoPick = withContext(Dispatchers.IO) {
        if (KernelVersionMatcher.currentArchitecture() != "arm64") {
            return@withContext KoPick.Missing("HUI LKM 仅提供 arm64 模块，当前架构：${KernelVersionMatcher.currentArchitecture()}")
        }
        val imported = ImportedKoStore.current(context)
        if (imported != null && isCompatible(imported.metadata.vermagic, kernelRelease)) {
            val currentBranch = KernelVersionMatcher.matchKmi(kernelRelease, "arm64")?.branch
            if (currentBranch == null || imported.metadata.targetKmi == currentBranch) {
                return@withContext KoPick.Ok(imported.file.name,
                    imported.metadata.targetKmi ?: "device-specific", imported.metadata.vermagic,
                    true, null, imported.file.absolutePath)
            }
        }
        val all = availableKos(context)
        val branch = KernelVersionMatcher.matchKmi(kernelRelease, "arm64")?.branch
        val expected = branch?.let(KernelVersionMatcher::assetName)
        // A vendor release can omit the android marker. In that case only an exact
        // vermagic match can select an asset; Android SDK level is never a fallback.
        val candidates = if (expected != null) all.filter { it == expected } else all.filter {
            isCompatible(readVermagic(context, "exploit/$it"), kernelRelease)
        }
        if (candidates.size != 1) return@withContext KoPick.Missing(
            "没有唯一匹配的 HUI 模块（内核 $kernelRelease；KMI ${branch ?: "未知"}）。" +
                "需要使用此设备内核的源码、配置和 Module.symvers 构建。可用：${all.joinToString().ifEmpty { "无" }}"
        )
        val name = candidates.single()
        val metadata = readModuleMetadata(context, "exploit/$name")
        val trusted = metadata?.protocol == "1" && metadata.moduleName == "hui_all" &&
            metadata.targetKmi == (branch ?: name.removePrefix("hui_").removeSuffix(".ko").replace('_', '-'))
        val compatible = trusted && isCompatible(metadata?.vermagic, kernelRelease)
        val warning = when {
            metadata == null -> "模块不是有效的 arm64 ELF 内核模块，或缺少 .modinfo"
            !trusted -> "此模块来自未验证的旧构建，缺少 HUI 协议标识；请重新构建"
            !compatible -> "模块目标 ${metadata.vermagic.substringBefore(' ')} 与运行内核 $kernelRelease 不一致；已阻止加载，请重新编译匹配模块"
            else -> null
        }
        KoPick.Ok(name, branch ?: name.removePrefix("hui_").removeSuffix(".ko").replace('_', '-'),
            metadata?.vermagic, compatible, warning)
    }

    fun quote(value: String): String = "'" + value.replace("'", "'\"'\"'") + "'"

    fun mb(bytes: Long): Long = bytes / 1024L / 1024L
}
