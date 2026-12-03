package com.huijui.sunext.edition.core.root

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.File

/**
 * 内核级 Root 的落地入口：把 kpimg 注入原厂启动镜像里的 kernel。
 *
 * 用户路径：
 *  1. 选择原厂 boot.img（或少数设备的 init_boot.img）；
 *  2. 本类在 App 私有目录调用 kptools 完成「解包 → 校验 KALLSYMS → 注入 kpimg → 重打包」；
 *  3. 导出 new-boot.img，用户用 fastboot 刷回 boot/init_boot 分区；
 *  4. 重启后 KernelPatch 在线，SuperKey 生效，即可加载 KPM。
 *
 * 注意：修补过程本身不需要 Root；直接刷回分区（flash）需要已获得 Root。
 * 内核二进制 kpimg / kptools 不入库，由 CI 从 KernelPatch 官方 Release 拉取；
 * kptools 同时打包为 jniLibs/arm64-v8a/libkptools.so，以绕开 Android 10+ 的 W^X 限制。
 */
internal object KernelPatchBootPatcher {

    enum class BootTarget(val label: String) {
        BOOT("boot"),
        INIT_BOOT("init_boot")
    }

    data class PatchResult(
        val ok: Boolean,
        val message: String,
        val patched: File? = null,
        val log: String = "",
        /** 一键独立化时导出的原厂镜像备份，供刷失败 / 无法启动时恢复。 */
        val backup: File? = null,
        /** 分区头部与产物校验一致，确认镜像真的落盘。 */
        val writeVerified: Boolean = false
    )

    private val ASSETS = listOf(
        "kptools", "kpimg",
        "boot_patch.sh", "boot_unpatch.sh", "boot_extract.sh", "util_functions.sh"
    )

    private val WORK_ARTIFACTS = listOf(
        "kernel", "kernel.ori", "kernel.unpatched", "kernel_dtb",
        "ramdisk.cpio", "new-boot.img", "ori.img", "unpack", "verify",
        "kallsyms.info", "stock-backup.img"
    )

    /**
     * 选定 kptools 可执行文件，并把绝对路径写进 dir/kptools.path 供脚本读取。
     *
     * Android 10+ (targetSdk>=29) 有 W^X 限制：普通 app 域不能 execve 自己
     * filesDir 里的 ELF，哪怕 chmod +x 也会被 SELinux 拒绝（Permission denied）。
     * root shell 域不受限，所以「修补并安装」能解包、而不需要 Root 的
     * 「选择要修补的镜像」在第一步就 EACCES。
     *
     * 从 jniLibs 解压到 nativeLibraryDir 的 lib*.so 是系统允许的例外；构建时
     * 已把同一份 kptools 打包为 libkptools.so（useLegacyPackaging=true 保证解压）。
     * 这里优先用它，写路径文件而不是靠环境变量，普通进程与 root shell 都能读到。
     */
    private fun resolveKptools(context: Context, dir: File, log: (String) -> Unit): File {
        val nativeDir = runCatching { context.applicationInfo.nativeLibraryDir }
            .getOrNull().orEmpty()
        val nativeBin = if (nativeDir.isNotEmpty()) File(nativeDir, "libkptools.so") else null
        val chosen = if (nativeBin != null && nativeBin.isFile && nativeBin.length() > 0L) {
            // 少数 ROM 解压出来的 native lib 不带 x 位，尽量补一次（失败也不致命）。
            nativeBin.setExecutable(true, true)
            log("kptools 使用 nativeLibraryDir：${nativeBin.absolutePath}（可执行=${nativeBin.canExecute()}）")
            nativeBin
        } else {
            val fallback = File(dir, "kptools")
            fallback.setExecutable(true, true)
            log("APK 缺少 lib/arm64-v8a/libkptools.so，回退 filesDir/kptools；" +
                "此副本在 Android 10+ 普通权限下会被拒绝执行")
            fallback
        }
        runCatching { File(dir, "kptools.path").writeText(chosen.absolutePath) }
            .onFailure { log("kptools.path 写入失败：${it.message}") }
        return chosen
    }

    /** 把 assets/kp 下的工具与脚本释放到 filesDir/kp，并定位可执行的 kptools。 */
    fun prepare(context: Context, log: (String) -> Unit = {}): File? {
        val dir = File(context.filesDir, "kp").apply { mkdirs() }
        // 「使用本地补丁文件(KPimg)」把用户选的文件存成 kpimg.custom；
        // 这里优先释放它，否则 prepare() 每轮都会用 assets 里的内置 kpimg 覆盖，
        // 用户在安装页选的自定义 KPimg 会静默失效。
        val customKpimg = File(dir, "kpimg.custom")
        for (name in ASSETS) {
            val out = File(dir, name)
            if (name == "kpimg" && customKpimg.isFile && customKpimg.length() > 0L) {
                runCatching { customKpimg.copyTo(out, overwrite = true) }
                    .onFailure { log("本地 KPimg 释放失败：${it.message}") }
                log("已启用本地自定义 KPimg（${customKpimg.length()} 字节）")
                continue
            }
            runCatching {
                context.assets.open("kp/$name").use { input ->
                    out.outputStream().use { input.copyTo(it) }
                }
            }.onFailure {
                log("缺少内核资产 kp/$name，请先运行 kernel/tools/fetch_kernelpatch.py")
            }
        }
        val kptools = resolveKptools(context, dir, log)
        val kpimg = File(dir, "kpimg")
        if (!kptools.isFile || !kpimg.isFile) {
            log("kpimg / kptools 未就绪，已停止修补（不会产出半成品镜像）")
            return null
        }
        if (!kptools.canExecute() && !kptools.setExecutable(true, true)) {
            log("kptools 无法设置可执行权限：${kptools.absolutePath}")
            return null
        }
        for (name in listOf("boot_patch.sh", "boot_unpatch.sh", "boot_extract.sh")) {
            File(dir, name).setExecutable(true, true)
        }
        return dir
    }

    /** 清理上一轮修补残留，避免上游脚本因 kernel 已存在而跳过解包。 */
    private fun clean(dir: File) {
        WORK_ARTIFACTS.forEach { name ->
            val f = File(dir, name)
            if (f.isDirectory) f.deleteRecursively() else f.delete()
        }
        File(dir, "work").deleteRecursively()
    }

    /**
     * 修补一份原厂镜像，产出 new-boot.img（不刷写）。
     * 首次安装走这条：把产物交给用户用 fastboot 刷入。
     */
    fun patch(
        context: Context,
        superKey: String,
        stock: File,
        target: BootTarget,
        log: (String) -> Unit = {}
    ): PatchResult {
        SuperKeyVault.validate(superKey)?.let { return PatchResult(false, it) }
        if (!stock.isFile || stock.length() < 4096) {
            return PatchResult(false, "原厂镜像无效或过小")
        }
        val dir = prepare(context, log)
            ?: return PatchResult(false, "内核资产缺失，无法修补")
        clean(dir)

        val work = File(dir, "work").apply { mkdirs() }
        val image = File(work, "stock.img")
        stock.copyTo(image, overwrite = true)

        val argv = listOf(
            "sh", File(dir, "boot_patch.sh").absolutePath,
            superKey, image.absolutePath, "false"
        )
        // BoundedProcessRunner.run 是 suspend 函数；修补本身是耗时 IO，
        // 这里在 IO 调度器上开一个局部协程作用域，保持 patch() 为普通函数，
        // 便于 UI 层从后台线程直接调用。
        val result = runBlocking(Dispatchers.IO) {
            BoundedProcessRunner.run(
                argv, timeoutMs = 180_000, mergeError = true,
                maxOutputBytes = 64 * 1024, maxLines = 512,
                launcher = { command, merge ->
                    ProcessBuilder(command)
                        .directory(dir)
                        .redirectErrorStream(merge)
                        .apply {
                            environment().remove("PATCHVBMETAFLAG")
                            environment().remove("KEEPVERITY")
                            environment().remove("KEEPFORCEENCRYPT")
                        }
                        .start()
                }
            )
        }
        val output = listOfNotNull(
            result.stdout.takeIf { it.isNotBlank() },
            result.diagnostic
        ).joinToString("\n")
        log(output)

        val patched = File(dir, "new-boot.img")
        if (!result.success || !patched.isFile || patched.length() == 0L) {
            return PatchResult(false, "内核修补失败：${result.diagnostic ?: "退出码 ${result.exitCode}"}", log = output)
        }
        // kptools 重打包产物可能不带读位：stat 可见长度，open 读却 EACCES。
        // 脚本已 chmod 兜底；这里再复制到 App 自己创建的 cacheDir 副本，
        // 导出统一从副本读，彻底绕开脚本工作目录里文件的权限不确定性。
        runCatching {
            patched.setReadable(true, false)
            patched.setWritable(true, false)
        }
        val export = File(context.cacheDir, "HuiJuiSU-patched-${target.label}.img")
        val copied = runCatching {
            patched.inputStream().use { input ->
                export.outputStream().use { out -> input.copyTo(out) }
            }
            export.setReadable(true, false)
            export
        }.getOrElse {
            log("产物读取失败：${it.message}")
            null
        }
        if (copied == null || !copied.isFile || copied.length() == 0L) {
            return PatchResult(
                false,
                "修补已完成但产物无法读取（${patched.absolutePath}），请重新选择镜像再试",
                log = output
            )
        }
        return PatchResult(
            ok = true,
            message = "已生成 ${target.label} 修补镜像（${copied.length() / 1024} KB），请用 fastboot 刷入",
            patched = copied,
            log = output
        )
    }

    /**
     * 已经取得 Root 时，直接把补丁刷回块设备（用于更新/重装）。
     * blockDev 必须是 /dev/block/... 下的真实分区路径。
     */
    suspend fun flash(
        context: Context,
        superKey: String,
        blockDev: String,
        target: BootTarget,
        log: (String) -> Unit = {}
    ): PatchResult {
        SuperKeyVault.validate(superKey)?.let { return PatchResult(false, it) }
        if (!blockDev.startsWith("/dev/block/")) {
            return PatchResult(false, "非法分区路径：$blockDev")
        }
        val dir = prepare(context, log)
            ?: return PatchResult(false, "内核资产缺失，无法刷写")
        clean(dir)

        val cmd = "cd '${dir.absolutePath}' && sh '${dir.absolutePath}/boot_patch.sh' " +
            "'$superKey' '$blockDev' true"
        val result = RootExec.run(cmd, 180L)
        log(result.out)
        // 脚本会在 flash 分支做「刷前备份 + 写后头部摘要校验」，只有
        // WRITE_VERIFIED=1 才算真的写进分区。dd 返回 0 但内容没落盘
        // （只读分区 / AVB 回滚 / 缓存）时会明确 abort，不能当成成功。
        val verified = result.out.contains("WRITE_VERIFIED=1")
        if (!result.ok || !verified) {
            val why = if (result.ok) "脚本未通过写后校验，可能刷错分区或分区只读" else "退出码 ${result.code}"
            return PatchResult(
                false,
                "刷写未确认生效（$why），请勿重启；用日志里的 STOCK_BACKUP 恢复原厂 boot",
                log = result.out
            )
        }
        val backup = runCatching {
            val src = File(dir, "stock-backup.img")
            if (!src.isFile || src.length() == 0L) return@runCatching null
            val out = File(context.cacheDir, "HuiJuiSU-stock-backup-${target.label}.img")
            src.inputStream().use { i -> out.outputStream().use { o -> i.copyTo(o) } }
            out.setReadable(true, false)
            out.takeIf { it.isFile && it.length() > 0L }
        }.getOrNull()
        return PatchResult(
            ok = true,
            message = "已刷回 ${target.label} 分区并通过写后校验；必须重启后才会生效",
            log = result.out,
            backup = backup,
            writeVerified = true
        )
    }

    /** 定位当前启动分区，返回 "路径|boot|init_boot" 或 null。 */
    suspend fun resolveBootTarget(context: Context): String? {
        val dir = prepare(context) ?: return null
        val result = HuijuiShell.exec(
            "cd '${dir.absolutePath}' && sh '${dir.absolutePath}/boot_extract.sh' false",
            useCache = false, timeoutMs = 15_000
        )
        if (!result.isSuccess) return null
        val path = result.out.firstOrNull { it.startsWith("BOOTIMAGE=") }
            ?.removePrefix("BOOTIMAGE=")?.trim().orEmpty()
        val kind = result.out.firstOrNull { it.startsWith("BOOTIMAGE_KIND=") }
            ?.removePrefix("BOOTIMAGE_KIND=")?.trim().orEmpty()
        if (path.isEmpty() || !path.startsWith("/dev/")) return null
        return "$path|${kind.ifEmpty { "boot" }}"
    }
}
