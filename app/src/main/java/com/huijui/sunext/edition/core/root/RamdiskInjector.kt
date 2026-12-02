package com.huijui.sunext.edition.core.root

import android.content.Context

object RamdiskInjector {

    // 打包进 ramdisk 的核心文件
    private val TOOL_ASSETS = listOf(
        "exploit/huijuiinit" to "huijuiinit",
        "exploit/huijuisud" to "huijuisud",
        "exploit/force_insmod" to "force_insmod",
        "exploit/ksud" to "ksud"
    )

    suspend fun stageAll(context: Context, remoteDir: String, koAssetName: String): String? {
        for ((asset, name) in TOOL_ASSETS) {
            if (!InstallIo.stageAsset(context, asset, "$remoteDir/$name", "0755")) {
                return "缺少或无法写入 $asset"
            }
        }
        // 把对应的内核模块也拷进去
        if (!InstallIo.stageAsset(context, "exploit/$koAssetName", "$remoteDir/hui_all.ko", "0644")) {
            return "缺少内核模块 $koAssetName"
        }
        return null
    }

    /**
     * 直接调用老版本的 ksud 进行修补！
     * 这是最稳的，因为它自带 rust 底层逻辑，完美处理 AVB 页脚。
     */
    fun buildScript(
        remoteDir: String,
        stockName: String,
        outputName: String,
        patchFstab: Boolean
    ): String = buildString {
        appendLine("#!/system/bin/sh")
        appendLine("set -e")
        appendLine("exec 2>&1")
        appendLine("cd $remoteDir")
        
        appendLine("echo '[-] 正在使用底层 ksud 引擎修补镜像...'")
        
        // 核心命令：直接把我们的 init 和 ko 塞进去！
        // 注意：ksud 会自动处理 AVB 页脚
        appendLine("./ksud boot-patch \\")
        appendLine("  -i ./huijuiinit \\")
        appendLine("  -m ./hui_all.ko \\")
        appendLine("  -b ./$stockName \\")
        appendLine("  -o ./$outputName")
        
        appendLine("[ -s $outputName ] || { echo 'FAIL: 修补失败，输出为空'; exit 11; }")
        appendLine("echo PATCH_OK")
    }
}
