package com.huijui.sunext.edition.core.root

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * 「系统补丁」= Android Patch / APD（Android Patch Daemon）。
 *
 * 这一层与「内核补丁」是两回事，必须分开说清：
 *  · 内核补丁：kpimg 注入 boot 内核镜像，刷入重启后提供 SuperCall（syscall 45）、
 *    内核级 su 与 KPM 能力；
 *  · 系统补丁：把 APK 里的 libapd.so 释放到 /data/adb/apd，配合
 *    magiskpolicy / resetprop / busybox，提供 /system/bin/su 兼容入口、
 *    APM 系统模块与 magisk 兼容层。它跑在用户态，靠内核补丁给的 Root 安装。
 *
 * APatch / FolkPatch 首页都有「系统补丁 未安装 / 安装」卡片，状态靠比对
 * APK 内置 apd 与 /data/adb/apd 的 SHA256 判定（NEED_UPDATE / INSTALLED）。
 * 本项目此前只做了内核补丁与管理 UI，没有打进 apd 二进制，也没有这层状态机，
 * 所以首页看不到这块。这里补齐，且**绝不伪造成功**：安装后必须回读
 * 内核落盘的 apd 与内置 apd 摘要一致才算 INSTALLED。
 *
 * ⚠️ 边界（UI 必须原样展示）：
 *  /data/adb/apd 与 /data/adb/ap/ 是设备级共享路径，apd 二进制内部路径硬编码，
 *  APatch / FolkPatch / 本应用三者会互相覆盖，做不到像内核补丁那样靠 hj1.*
 *  专属 SuperKey 隔离。内核补丁的隔离仍然有效。
 *
 * apd / magiskpolicy / resetprop / busybox 二进制不由本仓库编译：
 * CI 从 bmax121/APatch 官方 Release 的 APK 中提取，不入库、不修改二进制。
 * 提取失败时本包仍可构建，但状态为 UNAVAILABLE，安装按钮明确说明原因。
 */
object SystemPatchManager {

    const val APD_PATH = "/data/adb/apd"
    private const val AP_FOLDER = "/data/adb/ap/"
    private const val BIN_FOLDER = AP_FOLDER + "bin/"
    private const val LEGACY_SU_PATH = "/system/bin/su"

    enum class State { UNAVAILABLE, NOT_INSTALLED, NEED_UPDATE, INSTALLED, INSTALLING }

    data class Status(
        val state: State,
        val bundledHash: String = "",
        val installedHash: String = "",
        val managerVersion: String = "",
        val kernelPatchVersion: Long = 0L,
        val suPath: String = "",
        val detail: String = ""
    )

    private fun bundledApd(context: Context): File? =
        runCatching {
            File(context.applicationInfo.nativeLibraryDir, "libapd.so")
                .takeIf { it.isFile && it.length() > 0L }
        }.getOrNull()

    private fun sha256(file: File): String = runCatching {
        MessageDigest.getInstance("SHA-256")
            .digest(file.readBytes())
            .joinToString("") { "%02x".format(it) }
    }.getOrDefault("")

    private fun managerVersion(context: Context): String = runCatching {
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT >= 33) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0)).versionName
        } else {
            pm.getPackageInfo(context.packageName, 0).versionName
        }.orEmpty()
    }.getOrDefault("")

    /** 读取 /data/adb/apd 的摘要；无 Root / 不存在时返回空串。 */
    private suspend fun installedHash(): String = withContext(Dispatchers.IO) {
        val r = RootExec.run("sha256sum $APD_PATH 2>/dev/null || true", 15)
        if (!r.ok) return@withContext ""
        val line = r.out.lineSequence().firstOrNull { it.contains(APD_PATH) || it.trim().matches(Regex("[0-9a-f]{64}.*")) }
        line?.trim()?.substringBefore(' ')?.takeIf { it.length == 64 } ?: ""
    }

    /**
     * 读取真实状态。需要 Root 才能读 /data/adb；无 Root 时按 NOT_INSTALLED 处理，
     * 并在 detail 里说明，不假装已安装。
     */
    suspend fun status(context: Context): Status = withContext(Dispatchers.IO) {
        val bundled = bundledApd(context)
        val bHash = bundled?.let { sha256(it) }.orEmpty()
        val kpVer = try { KernelPatchBackend.kernelPatchVersion() } catch (_: Exception) { 0L }
        val su = try { KernelPatchBackend.suPath() } catch (_: Exception) { "" }
        val mgr = managerVersion(context)
        if (bundled == null || bHash.isEmpty()) {
            return@withContext Status(
                State.UNAVAILABLE, managerVersion = mgr, kernelPatchVersion = kpVer,
                suPath = su,
                detail = "本 APK 未包含 APD 二进制（CI 未能从 APatch 官方 Release 提取）。" +
                    "系统补丁不可用，但内核补丁与 SuperCall 不受影响。"
            )
        }
        val iHash = installedHash()
        val state = when {
            iHash.isEmpty() -> State.NOT_INSTALLED
            iHash == bHash -> State.INSTALLED
            else -> State.NEED_UPDATE
        }
        Status(
            state = state,
            bundledHash = bHash,
            installedHash = iHash,
            managerVersion = mgr,
            kernelPatchVersion = kpVer,
            suPath = su,
            detail = when (state) {
                State.NOT_INSTALLED -> "未安装 · 点「安装」把 APD 释放到 /data/adb/apd"
                State.INSTALLED -> "已安装 · 内置与落盘 APD 摘要一致"
                State.NEED_UPDATE -> "已安装但版本不一致 · 点「更新」覆盖"
                else -> ""
            }
        )
    }

    /** 把 nativeLibraryDir 里的可选工具一起释放；缺失的逐项说明，不阻断主流程。 */
    private fun optionalTools(context: Context): List<Pair<String, String>> {
        val dir = runCatching { context.applicationInfo.nativeLibraryDir }.getOrNull().orEmpty()
        if (dir.isEmpty()) return emptyList()
        return listOf(
            "libmagiskpolicy.so" to "magiskpolicy",
            "libresetprop.so" to "resetprop",
            "libbusybox.so" to "busybox"
        ).mapNotNull { (lib, name) ->
            val f = File(dir, lib)
            if (f.isFile && f.length() > 0L) lib to name else null
        }
    }

    suspend fun install(context: Context, emit: suspend (String) -> Unit): Boolean = withContext(Dispatchers.IO) {
        val bundled = bundledApd(context)
        if (bundled == null) {
            emit("本 APK 未包含 APD 二进制，无法安装系统补丁")
            return@withContext false
        }
        val bHash = sha256(bundled)
        if (!RootExec.ensureRoot()) {
            emit("当前没有可用 Root：系统补丁要写入 /data/adb，请先修补并刷入 boot、重启")
            return@withContext false
        }
        emit("── 安装系统补丁（APD）──")
        emit("内置 APD：${bundled.absolutePath}（${bundled.length()} 字节，sha256 ${bHash.take(16)}…）")

        val natives = bundled.parentFile?.absolutePath.orEmpty()
        val tools = optionalTools(context)
        val toolCmds = tools.joinToString(" && ") { (lib, name) ->
            "cp -f '$natives/$lib' '$BIN_FOLDER$name' && chmod 755 '$BIN_FOLDER$name'"
        }
        // 主链全部用 &&：任何一步失败 RootExec 都会返回非 0，绝不因末尾
        // 「|| true」把失败吞掉，也不靠命令返回值假装落盘成功。
        val cmd = buildString {
            append("mkdir -p '$BIN_FOLDER' '${AP_FOLDER}log' && ")
            append("cp -f '$natives/libapd.so' '$APD_PATH' && chmod 755 '$APD_PATH' && ")
            append("ln -sf '$APD_PATH' '${BIN_FOLDER}apd' && ")
            if (toolCmds.isNotEmpty()) append("$toolCmds && ")
            append("echo '${managerVersion(context)}' > '${AP_FOLDER}version' && ")
            append("sha256sum '$APD_PATH'")
        }
        val r = RootExec.run(cmd, 90)
        // Sequence 没有 takeLast；且 suspend emit 不能在 forEach 的普通 lambda 里调用
        val lines = r.out.lineSequence().filter { it.isNotBlank() }.toList().takeLast(30)
        for (line in lines) emit(line)
        if (!r.ok) {
            emit("✘ 安装命令未完成（code=${r.code}），请查看上方输出")
            return@withContext false
        }
        // su_path 与 restorecon 是补充配置：失败不致命，单独跑并如实记录
        val extra = RootExec.run(
            "([ -s '${AP_FOLDER}su_path' ] || echo '$LEGACY_SU_PATH' > '${AP_FOLDER}su_path') && " +
                "(restorecon '$APD_PATH' 2>/dev/null || true) && echo config-ok", 20
        )
        emit(if (extra.ok) "补充配置完成（su_path / restorecon）" else "补充配置未完成，不影响 APD 主体：${extra.out.takeLast(200)}")
        if (tools.isEmpty()) {
            emit("本包未附带 magiskpolicy / resetprop / busybox，系统补丁主体仍可用；" +
                "这几个是可选增强工具，缺了不会伪装成已装")
        } else {
            emit("附带工具：${tools.joinToString("、") { it.second }}")
        }
        emit("未执行 sepolicy live 补丁（magiskpolicy --magisk --live）：避免改动系统 SELinux 策略带来风险")

        // 必须回读：命令返回 0 不代表内容落盘
        val after = installedHash()
        val ok = after == bHash
        emit(if (ok) "✔ 系统补丁已安装并通过回读校验（APD 摘要一致）"
             else "✘ 回读校验失败：落盘摘要 ${after.take(16)}… 与内置不一致，请勿当作已安装")
        emit("⚠️ /data/adb/apd 是设备级共享路径：APatch / FolkPatch 再点安装会覆盖回去；" +
            "内核补丁仍由本应用 hj1.* 专属密钥隔离，系统补丁做不到这一点")
        return@withContext ok
    }

    /** 卸载本应用释放的 APD；共享的 su_path / package_config 保留，避免破坏其它管理器。 */
    suspend fun uninstall(context: Context, emit: suspend (String) -> Unit): Boolean = withContext(Dispatchers.IO) {
        if (!RootExec.ensureRoot()) {
            emit("当前没有可用 Root，无法卸载系统补丁")
            return@withContext false
        }
        emit("── 卸载系统补丁（APD）──")
        val cmd = "rm -f '$APD_PATH' '${BIN_FOLDER}apd' '${BIN_FOLDER}magiskpolicy' " +
            "'${BIN_FOLDER}resetprop' '${BIN_FOLDER}busybox' '${AP_FOLDER}version' && " +
            "test ! -e '$APD_PATH' && echo removed"
        val r = RootExec.run(cmd, 30)
        val lines = r.out.lineSequence().filter { it.isNotBlank() }.toList().takeLast(10)
        for (line in lines) emit(line)
        val ok = r.ok && r.out.contains("removed")
        emit(if (ok) "✔ APD 已移除；/data/adb/ap/su_path 等共享配置保留未动"
             else "✘ 卸载未完成（code=${r.code}），请查看上方输出")
        return@withContext ok
    }
}
