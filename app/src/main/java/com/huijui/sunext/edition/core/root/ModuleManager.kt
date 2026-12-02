package com.huijui.sunext.edition.core.root

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.nio.file.Files

object ModuleManager {
    private val mutationMutex = kotlinx.coroutines.sync.Mutex()
    private fun quote(value: String) = ModuleManagementPolicy.quote(value)
    private fun validModulePath(path: String, id: String) = ModuleManagementPolicy.validPath(path, id)

    /** Read failures stay failures; an empty result means a complete, successful snapshot. */
    suspend fun scanModules(): List<InstalledModule> = readModules().modules

    internal suspend fun readModules(): ModuleInventory = withContext(Dispatchers.IO) {
        val manager = RootManagerDetector.detect(forceRefresh = true)
        val result = HuijuiShell.exec(ModuleManagementPolicy.scanCommand(manager), timeoutMs = 12_000)
        check(result.isSuccess) { "无法读取模块列表，请检查 Root 授权后重试" }
        ModuleInventory(manager, ModuleManagementPolicy.parseSnapshot(result.out, manager))
    }

    internal fun parseSnapshot(lines: List<String>): List<InstalledModule> = ModuleManagementPolicy.parseSnapshot(lines)

    suspend fun toggleModule(moduleId: String, enable: Boolean): Boolean =
        manageModule(moduleId, if (enable) ModuleAction.ENABLE else ModuleAction.DISABLE).success

    suspend fun uninstallModule(moduleId: String): Boolean = manageModule(moduleId, ModuleAction.UNINSTALL).success

    internal suspend fun manageModule(
        moduleId: String,
        action: ModuleAction,
        expectedManager: RootManager? = null
    ): ModuleOperationResult = mutationMutex.withLock {
        withContext(Dispatchers.IO) {
            val manager = RootManagerDetector.detect(forceRefresh = true)
            if (expectedManager != null && manager != expectedManager) {
                return@withContext ModuleOperationResult(false, "Root 提供者已变化，请刷新模块列表后重试")
            }
            val command = ModuleManagementPolicy.command(manager, moduleId, action)
                ?: return@withContext ModuleOperationResult(false, "当前后端尚无可验证的模块管理协议，或此模块不允许修改")
            val result = HuijuiShell.exec(command, timeoutMs = 15_000)
            if (result.isSuccess) {
                ModuleOperationResult(true, if (action == ModuleAction.UNINSTALL)
                    "已确认标记为待卸载，重启后生效" else "已确认${action.label}状态；运行中的模块通常需重启后生效")
            } else {
                ModuleOperationResult(false, "${action.label}未能完成并回读确认；请刷新列表或在原管理器确认，勿连续重试")
            }
        }
    }

    /**
     * WebView cannot read /data/adb. Stage this module's webroot only, with no symlinks,
     * special files, root bridge, or arbitrary source path. Resource limits protect the cache.
     */
    suspend fun prepareWebUi(context: Context, htmlPath: String): String? = withContext(Dispatchers.IO) {
        val suffix = "/webroot/index.html"
        if (!htmlPath.endsWith(suffix)) return@withContext null
        val modulePath = htmlPath.removeSuffix(suffix)
        val id = modulePath.substringAfterLast('/')
        if (!validModulePath(modulePath, id)) return@withContext null
        val source = "$modulePath/webroot"
        val destination = File(context.cacheDir, "module-webui/$id")
        val cacheRoot = context.cacheDir.canonicalFile
        if (!destination.canonicalPath.startsWith(cacheRoot.path + File.separator)) return@withContext null
        if (destination.exists() && !destination.deleteRecursively()) return@withContext null
        if (!destination.mkdirs()) return@withContext null
        val src = quote(source)
        val dest = quote(destination.absolutePath)
        val uid = context.applicationInfo.uid
        val command = """
            test -d $src && test ! -L ${quote(modulePath)} && test ! -L $src &&
            test "${'$'}(readlink -f $src)" = $src &&
            test -z "${'$'}(find $src ! -type f ! -type d -print -quit)" &&
            size=${'$'}(du -sk $src | cut -f1) && test "${'$'}size" -le 32768 &&
            count=${'$'}(find $src -type f | wc -l) && test "${'$'}count" -le 2048 &&
            cp -RP $src/. $dest/ && chown -R $uid:$uid $dest && chmod -R u+rwX,go-rwx $dest
        """.trimIndent().replace("\n", " ")
        val copied = RootExec.run(command)
        val index = File(destination, "index.html")
        val safe = copied.ok && runCatching {
            Files.walk(destination.toPath()).use { paths -> paths.noneMatch { Files.isSymbolicLink(it) } }
        }.getOrDefault(false) && index.isFile && index.canRead()
        if (safe) index.absolutePath else {
            destination.deleteRecursively()
            null
        }
    }

    /** Installation is handled by ModuleInstallDialog and its manager-specific installer. */
    suspend fun installModule(zipPath: String): Boolean = false
}
