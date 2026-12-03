package com.huijui.sunext.edition.core.root

import android.content.Context
import java.io.File

/**
 * Root 痕迹收敛执行器。
 *
 * 与 APatch / FolkPatch 的「隐藏」相比，本实现的差异（也是能做得更全的地方）：
 *  · 覆盖 11 类检测点，不止 su 与包名：KernelPatch 残留、KPM、修补产物、
 *    其它 root 方案残留、挂载点 / 系统属性特征、日志与 ANR、定向应用缓存；
 *  · **全部可逆**：任何被收敛的文件都 mv 到固定备份目录并写 manifest，
 *    绝不 rm；一键恢复原样，包括 pm hide 的桌面图标；
 *  · 隐藏名单下发到 /data/local/tmp/huijui_hide_targets，供后续可选的
 *    内核隐藏 KPM 消费，形成 App 层 → 内核层的扩展点；
 *  · 每项可单独开关，执行过程逐行日志可见，失败项明确列出。
 *
 * ⚠️ 边界（UI 必须原样展示，不能夸大）：
 *  kpimg 是上游 KernelPatch 的预编译二进制，syscall 45、内核里的
 *  /data/adb/apd、KPM hook 都在内核态。App 层清理**改不了内核特征**，
 *  能改善的是「用户态能探测到的痕迹」。要做到内核级隐藏必须自编补丁
 *  或加载隐藏 KPM，并按设备内核版本逐台验收。
 *
 * 脚本主体放在 assets/hide 目录下的清理/恢复脚本里，用占位符注入开关与名单，
 * 避免把 shell 变量写法混进 Kotlin 字符串模板导致编译期插值错误。
 * 注意：Kotlin 注释可嵌套，注释正文中不要写出「斜杠+星号」字面量。
 */
object RootTraceCleaner {

    private const val ASSET_CLEAN = "hide/clean.sh"
    private const val ASSET_RESTORE = "hide/restore.sh"

    private fun asset(context: Context, name: String): String =
        context.assets.open(name).use { it.readBytes().toString(Charsets.UTF_8) }

    /** 包名只允许安全字符，防止把用户输入拼进 shell 脚本造成注入。 */
    private fun safePkgs(targets: Set<String>): List<String> = targets
        .map { it.replace(Regex("""[^A-Za-z0-9_.-]"""), "") }
        .filter { it.isNotEmpty() && it.length <= 128 }
        .distinct()

    fun buildCleanScript(context: Context): String {
        val enabled = HideConfig.enabledKeys(context)
        val pkgs = safePkgs(HideConfig.targets(context))
        return asset(context, ASSET_CLEAN)
            .replace("__ENABLED__", enabled.joinToString(" "))
            .replace("__TARGETS__", pkgs.joinToString(" "))
            .replace("__TARGET_COUNT__", pkgs.size.toString())
    }

    fun buildRestoreScript(context: Context): String = asset(context, ASSET_RESTORE)

    private fun writeScript(context: Context, name: String, body: String): File {
        val dir = File(context.filesDir, "hide").apply { mkdirs() }
        val f = File(dir, name)
        f.writeText(body)
        f.setReadable(true, false)
        return f
    }

    /** 逐行回传日志；emit 由 UI 层负责切主线程。返回是否整体执行成功。 */
    suspend fun clean(context: Context, emit: suspend (String) -> Unit): Boolean {
        val enabled = HideConfig.enabledKeys(context)
        val count = safePkgs(HideConfig.targets(context)).size
        val f = writeScript(context, "huijui_hide_clean.sh", buildCleanScript(context))
        emit("── 开始隐藏与痕迹清理（${enabled.size}/${HideConfig.OPTIONS.size} 项，隐藏名单 $count 个）──")
        emit("边界：App 层收敛用户态痕迹；内核 syscall 45 / kpimg 特征需隐藏 KPM 才能处理")
        val r = RootExec.run("sh '${f.absolutePath}'", 120)
        val lines = r.out.lineSequence().filter { it.isNotBlank() }.toList().takeLast(140)
        for (line in lines) emit(line)
        emit(if (r.ok) "✔ 清理结束，所有收敛项均可一键恢复" else "✘ 执行未完成（code=${r.code}），可点一键恢复还原")
        return r.ok
    }

    suspend fun restore(context: Context, emit: suspend (String) -> Unit): Boolean {
        val f = writeScript(context, "huijui_hide_restore.sh", buildRestoreScript(context))
        emit("── 一键恢复 ──")
        val r = RootExec.run("sh '${f.absolutePath}'", 90)
        val lines = r.out.lineSequence().filter { it.isNotBlank() }.toList().takeLast(140)
        for (line in lines) emit(line)
        emit(if (r.ok) "✔ 恢复结束" else "✘ 恢复未完成（code=${r.code}）")
        return r.ok
    }
}
