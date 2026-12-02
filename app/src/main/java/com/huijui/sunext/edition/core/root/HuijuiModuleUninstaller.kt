package com.huijui.sunext.edition.core.root

/** All removal requests share the validated manager backend and built-in protection. */
object HuijuiModuleUninstaller {
    suspend fun uninstallModule(moduleId: String): Boolean {
        if (!BuiltinCoreContract.isManageableModuleId(moduleId)) return false
        return ModuleManager.uninstallModule(moduleId)
    }
}
