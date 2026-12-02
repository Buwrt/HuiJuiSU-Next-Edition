package com.huijui.sunext.edition.core.root

/** A snapshot carries its provider so an old screen cannot write to a newly selected backend. */
data class InstalledModule(
    val id: String,
    val name: String,
    val version: String,
    val author: String,
    val description: String,
    val isEnabled: Boolean,
    val updateAvailable: Boolean = false,
    val removePending: Boolean = false,
    val webUiPath: String? = null,
    val sourceManager: RootManager? = null
)

internal enum class ModuleAction(val label: String) {
    ENABLE("启用"), DISABLE("停用"), UNINSTALL("卸载")
}

internal data class ModuleOperationResult(val success: Boolean, val message: String)
internal data class ModuleInventory(val manager: RootManager, val modules: List<InstalledModule>)

/** Pure, bounded module paths and backend operations, shared by the UI and shell adapter. */
internal object ModuleManagementPolicy {
    const val COMPLETE = "@@HUI_SCAN_COMPLETE"
    private const val MODULE_ROOT = "/data/adb/modules"
    val knownRoots = listOf("/data/adb/huijuisu/modules", MODULE_ROOT, "/data/adb/ksu/modules", "/data/adb/ap/modules")

    fun canManage(manager: RootManager): Boolean = ModuleInstallBackend.forManager(manager) != null

    fun roots(manager: RootManager): List<String> = when {
        canManage(manager) -> listOf(MODULE_ROOT)
        manager == RootManager.HUIJUI || manager == RootManager.HUIJUI_ULTRA -> knownRoots
        else -> emptyList()
    }

    fun quote(value: String): String = "'" + value.replace("'", "'\"'\"'") + "'"

    fun validPath(path: String, id: String): Boolean =
        BuiltinCoreContract.isManageableModuleId(id) && knownRoots.any { path == "$it/$id" }

    fun scanCommand(manager: RootManager): String {
        val roots = roots(manager)
        require(roots.isNotEmpty()) { "Root 提供者未确认，无法读取模块列表" }
        val quotedRoots = roots.joinToString(" ") { quote(it) }
        return """
            for root in $quotedRoots; do
              [ -d "${'$'}root" ] || continue
              [ -r "${'$'}root" ] && [ -x "${'$'}root" ] || exit 1
              for module in "${'$'}root"/*; do
                [ -d "${'$'}module" ] && [ ! -L "${'$'}module" ] && [ -f "${'$'}module/module.prop" ] || continue
                id=${'$'}{module##*/}
                case "${'$'}id" in ''|*[!a-zA-Z0-9_.-]*|.*) continue ;; esac
                printf '\n@@HUI_PATH=%s\n' "${'$'}module"
                cat "${'$'}module/module.prop" || exit 1
                printf '\n@@HUI_DISABLED='; if [ -f "${'$'}module/disable" ]; then echo 1; else echo 0; fi
                printf '@@HUI_REMOVE='; if [ -f "${'$'}module/remove" ]; then echo 1; else echo 0; fi
                if [ -f "${'$'}module/webroot/index.html" ] && [ ! -L "${'$'}module/webroot" ]; then
                  printf '@@HUI_WEB=%s/webroot/index.html\n' "${'$'}module"
                fi
                echo '@@HUI_END'
              done
            done
            echo '$COMPLETE'
        """.trimIndent()
    }

    fun parseSnapshot(lines: List<String>, manager: RootManager? = null): List<InstalledModule> {
        require(lines.lastOrNull { it.isNotBlank() } == COMPLETE) { "模块列表未完整读回，请重新刷新" }
        val modules = mutableListOf<InstalledModule>()
        var path: String? = null
        var properties = mutableMapOf<String, String>()
        for (line in lines) {
            when {
                line.startsWith("@@HUI_PATH=") -> {
                    require(path == null) { "模块列表条目不完整，请重新刷新" }
                    path = line.substringAfter('=')
                    properties = mutableMapOf()
                }
                line == "@@HUI_END" -> {
                    val modulePath = path
                    val id = modulePath?.substringAfterLast('/')
                    if (modulePath != null && id != null && validPath(modulePath, id)) {
                        require(properties["@@HUI_DISABLED"] in setOf("0", "1") &&
                            properties["@@HUI_REMOVE"] in setOf("0", "1")) { "模块状态未完整读回，请重新刷新" }
                        modules += InstalledModule(
                            id = id,
                            name = properties["name"]?.ifBlank { id } ?: id,
                            version = properties["version"] ?: "unknown",
                            author = properties["author"] ?: "unknown",
                            description = properties["description"] ?: "",
                            isEnabled = properties["@@HUI_DISABLED"] == "0",
                            removePending = properties["@@HUI_REMOVE"] == "1",
                            webUiPath = properties["@@HUI_WEB"]?.takeIf { it == "$modulePath/webroot/index.html" },
                            sourceManager = manager
                        )
                    }
                    path = null
                    properties = mutableMapOf()
                }
                path != null && !line.trimStart().startsWith('#') && '=' in line ->
                    properties[line.substringBefore('=').trim()] = line.substringAfter('=').trim()
            }
        }
        require(path == null) { "模块列表条目不完整，请重新刷新" }
        return modules.distinctBy { it.id }
    }

    fun command(manager: RootManager, id: String, action: ModuleAction): String? {
        if (!BuiltinCoreContract.isManageableModuleId(id)) return null
        val backend = ModuleInstallBackend.forManager(manager) ?: return null
        val path = "$MODULE_ROOT/$id"
        val directory = quote(path)
        val flag = quote("$path/" + if (action == ModuleAction.UNINSTALL) "remove" else "disable")
        val pendingGuard = if (action == ModuleAction.UNINSTALL) "" else
            " && test ! -e ${quote("$path/remove")} && test ! -L ${quote("$path/remove")}"
        val guard = "test -d $directory && test ! -L $directory && " +
            "test \"${'$'}(readlink -f $directory)\" = $directory && " +
            "test -f ${quote("$path/module.prop")} && test ! -L $flag" + pendingGuard
        val verb = when (action) {
            ModuleAction.ENABLE -> "enable"
            ModuleAction.DISABLE -> "disable"
            ModuleAction.UNINSTALL -> "uninstall"
        }
        val mutation = when (backend) {
            ModuleInstallBackend.KERNELSU -> "ksud module $verb ${quote(id)}"
            ModuleInstallBackend.APATCH -> "apd module $verb ${quote(id)}"
            ModuleInstallBackend.MAGISK -> if (action == ModuleAction.ENABLE) "rm -f $flag" else "touch $flag"
        }
        val verify = if (action == ModuleAction.ENABLE) "test ! -e $flag && test ! -L $flag" else "test -f $flag && test ! -L $flag"
        // Native KSU/APatch commands maintain their own bookkeeping; never retry by manual writes.
        return "$guard && $mutation && $verify"
    }
}
