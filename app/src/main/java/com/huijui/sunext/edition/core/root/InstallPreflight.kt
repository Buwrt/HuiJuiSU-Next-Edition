package com.huijui.sunext.edition.core.root

import android.content.Context
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object InstallPreflight {

    data class Result(
        val androidRelease: String,
        val apiLevel: Int,
        val kernelRelease: String,
        val kmiBranch: String?,
        val koAsset: String?,
        val koVermagic: String?,
        val koCompatible: Boolean,
        val partitionName: String,
        val slot: String,
        val canProceed: Boolean,
        val blocking: String?
    )

    suspend fun check(context: Context): Result = withContext(Dispatchers.IO) {
        val release = KernelVersionMatcher.currentKernelRelease()
        val info = KernelVersionMatcher.getCurrentGkiInfo()
        val androidRelease = Build.VERSION.RELEASE
        val apiLevel = Build.VERSION.SDK_INT
        val pick = InstallIo.resolveKo(context, release)
        val ko = pick as? InstallIo.KoPick.Ok
        val identity = InstallIo.run("id -u", 20_000)
        val isRoot = identity.ok && identity.output.lineSequence().any { it.trim() == "0" }
        val layout = PartitionDetector.detect()
        val slot = layout.slot ?: "unknown"
        val validSlot = layout.error == null && slot in listOf("", "_a", "_b")
        val device = if (isRoot && validSlot) InstallIo.pickPartition(
            listOf("init_boot$slot", "boot$slot").distinct(), layout
        ) else null
        val partitionName = device?.substringAfterLast('/').orEmpty()
        val blockingMsg = when {
            pick is InstallIo.KoPick.Missing -> pick.reason
            ko?.compatible != true -> ko?.warning ?: "模块不兼容"
            !isRoot -> "缺少 Root 授权"
            !validSlot -> layout.error ?: "无法识别槽位：$slot"
            device == null -> "当前槽位的 boot / init_boot 分区不存在或检测结果有歧义"
            else -> null
        }

        Result(
            androidRelease = androidRelease,
            apiLevel = apiLevel,
            kernelRelease = release,
            kmiBranch = info?.branch,
            koAsset = ko?.assetName,
            koVermagic = ko?.vermagic,
            koCompatible = ko?.compatible == true,
            partitionName = partitionName,
            slot = slot,
            canProceed = blockingMsg == null,
            blocking = blockingMsg
        )
    }
}
