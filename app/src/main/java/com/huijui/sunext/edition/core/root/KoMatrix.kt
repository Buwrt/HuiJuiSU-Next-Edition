package com.huijui.sunext.edition.core.root

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object KoMatrix {

    data class Entry(
        val assetName: String,
        val branch: String,
        val sizeBytes: Long,
        val vermagic: String?,
        val matched: Boolean,
        val compatible: Boolean = false,
        val warning: String? = null,
        val available: Boolean = true
    )

    data class Snapshot(
        val kernelRelease: String,
        val currentBranch: String?,
        val entries: List<Entry>
    ) {
        val matchedEntry: Entry? get() = entries.firstOrNull { it.matched }
    }

    suspend fun snapshot(context: Context): Snapshot = withContext(Dispatchers.IO) {
        val release = KernelVersionMatcher.currentKernelRelease()
        val architecture = KernelVersionMatcher.currentArchitecture()
        val currentBranch = KernelVersionMatcher.matchKmi(release, architecture)?.branch

        val assets = InstallIo.availableKos(context).toSet()
        val entries = KernelVersionMatcher.supportedBranches().map { branch ->
            val name = KernelVersionMatcher.assetName(branch)
            if (name !in assets) return@map Entry(
                assetName = name, branch = branch, sizeBytes = 0L, vermagic = null,
                matched = false, compatible = false, available = false,
                warning = "尚无通过验证的内置构建；这是目标分支，不代表已支持"
            )

            val metadata = InstallIo.readModuleMetadata(context, "exploit/$name")
            val compatible = architecture == "arm64" && metadata?.protocol == "1" && metadata.moduleName == "hui_all" && metadata.targetKmi == branch && InstallIo.isCompatible(metadata.vermagic, release)
            Entry(
                assetName = name,
                branch = branch,
                sizeBytes = assetSize(context, "exploit/$name"),
                vermagic = metadata?.vermagic,
                matched = compatible && (currentBranch == null || branch == currentBranch),
                compatible = compatible,
                warning = if (compatible) null else "需按设备实际内核重新构建；文件名不能证明兼容"
            )
        }

        val imported = ImportedKoStore.current(context)
        val localEntry = imported?.let {
            val compatible = architecture == "arm64" && InstallIo.isCompatible(it.metadata.vermagic, release) &&
                (currentBranch == null || it.metadata.targetKmi == currentBranch)
            Entry("设备专用：${it.file.name}", it.metadata.targetKmi ?: "device-specific", it.file.length(),
                it.metadata.vermagic, compatible, compatible,
                if (compatible) null else "导入模块与当前内核不匹配")
        }
        Snapshot(release, currentBranch, listOfNotNull(localEntry) + entries)
    }

    private fun assetSize(context: Context, path: String): Long = runCatching {
        context.assets.openFd(path).use { it.length }
    }.getOrElse {
        runCatching {
            context.assets.open(path).use { input ->
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                }
                total
            }
        }.getOrDefault(0L)
    }
}
